package com.yuanbao.ledger

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Bundle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import java.io.File
import java.security.MessageDigest
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Populates a report before launching the Activity and retains exact ownership of test snapshots. */
internal class NativeReportFixture : TestWatcher() {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    internal val month = YearMonth.now()
    private val ledgerName = "PNG 原生验收 ${System.nanoTime()}"
    private val cache get() = File(context.cacheDir, "monthly_reports")
    private val snapshots = mutableSetOf<File>()
    private var originalLedger: Long? = null
    private var testLedger: Long? = null
    private var originalFlags: Int? = null

    override fun starting(description: Description) = runBlocking {
        withDatabase { database ->
            RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
            database.withTransaction {
                val ledgers = database.ledgerDao()
                originalLedger = checkNotNull(ledgers.getSelected()).id
                ledgers.clearSelection()
                val id = ledgers.insert(LedgerEntity(name = ledgerName, isSelected = true))
                testLedger = id
                for ((type, amount) in listOf(TransactionType.EXPENSE to 12_575L, TransactionType.INCOME to 40_000L)) {
                    val category = database.categoryDao().insert(CategoryEntity(ledgerId = id, type = type,
                        name = if (type == TransactionType.EXPENSE) "测试支出" else "测试收入",
                        iconKey = "账", sortOrder = 0, isCustom = true))
                    database.transactionDao().insert(TransactionEntity(ledgerId = id, categoryId = category,
                        type = type, amountInFen = amount, note = "PNG 原生验收", occurredAt = month.atDay(1)))
                }
            }
        }
        val service = automation.serviceInfo
        originalFlags = service.flags
        service.flags = service.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = service
    }

    override fun finished(description: Description) {
        try {
            snapshots.forEach { file -> assertTrue("Could not clean test snapshot", !file.exists() || file.delete()) }
        } finally {
            try {
                originalLedger?.let { original ->
                    runBlocking {
                        withDatabase { database ->
                            val ledgers = RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao())
                            assertTrue(ledgers.selectLedger(original))
                            testLedger?.let { ledgers.deleteLedger(it) }
                            assertEquals(original, database.ledgerDao().getSelected()?.id)
                        }
                    }
                }
            } finally {
                originalFlags?.let { flags -> automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags } }
            }
        }
    }

    fun openReport(compose: ComposeTestRule, action: String) {
        compose.onNodeWithContentDescription("发现", substring = false).performClick()
        compose.onNodeWithText("账单", substring = false).performClick()
        val report = hasContentDescription("单月报告列表")
        val ledger = hasAnyAncestor(report) and hasText(ledgerName, substring = false)
        compose.waitUntil(15_000) { compose.onNode(ledger).isDisplayed() }
        compose.onNode(report).performScrollToNode(hasText(action, substring = false))
        compose.onNodeWithText(action, substring = false).assertIsEnabled()
    }

    fun cachedFiles(): Set<File> = cache.listFiles().orEmpty().filter(File::isFile).toSet()

    fun claimSnapshot(before: Set<File>): File {
        val added = cachedFiles() - before
        snapshots.addAll(added.filter { it.name.startsWith("monthly-$month-") })
        assertEquals("Exactly one immutable snapshot must be generated", 1, added.size)
        return added.single().also {
            assertTrue(it.name.startsWith("monthly-$month-") && it.extension == "png" && it.length() > 0L)
        }
    }

    private suspend fun <T> withDatabase(action: suspend (AppDatabase) -> T): T {
        val database = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        return try { action(database) } finally { database.close() }
    }
}

internal fun pngSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun recordNativeReportEvidence(key: String, fields: JSONObject) {
    if (InstrumentationRegistry.getArguments().getString("reportNativeAudit") == "true") {
        InstrumentationRegistry.getInstrumentation().addResults(Bundle().apply { putString(key, fields.toString()) })
    }
}
