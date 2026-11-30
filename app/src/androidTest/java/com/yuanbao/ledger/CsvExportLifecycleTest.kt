package com.yuanbao.ledger

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.readTransactionCsv
import com.yuanbao.ledger.domain.writeTransactionCsv
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.io.StringWriter
import java.time.LocalDate

/** Real DocumentsUI delivery, independent ledgers, and actual bytes in the chosen document. */
class CsvExportLifecycleTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val picker by lazy { NativeDocumentPicker(automation) }
    private lateinit var database: AppDatabase
    private var previous: Long? = null
    private var ledger = 0L
    private var otherLedger = 0L
    private var documentName = ""
    private var originalFlags = 0
    private var pendingSnapshot: File? = null
    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) = runBlocking {
            database = AppDatabase.builder(context, "yuanbao-ledger.db").build()
            RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
            previous = database.ledgerDao().getSelected()?.id
            database.withTransaction {
                database.ledgerDao().clearSelection()
                ledger = database.ledgerDao().insert(LedgerEntity(name = "CSV恢复验收", isSelected = true))
                otherLedger = database.ledgerDao().insert(LedgerEntity(name = "CSV隔离账本"))
                val expense = database.categoryDao().getGlobalForType(TransactionType.EXPENSE).first { it.name == "餐饮" }.id
                val income = database.categoryDao().getGlobalForType(TransactionType.INCOME).first { it.name == "工资" }.id
                database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = expense, type = TransactionType.EXPENSE,
                    amountInFen = 1234567890123456L, note = "出差, \"餐费\"\n第二行", occurredAt = LocalDate.of(2024,12,31)))
                database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = income, type = TransactionType.INCOME,
                    amountInFen = 10001L, note = "跨年收入", occurredAt = LocalDate.of(2025,1,1)))
                database.transactionDao().insert(TransactionEntity(ledgerId = otherLedger, categoryId = expense, type = TransactionType.EXPENSE,
                    amountInFen = 9999L, note = "MUST-NOT-EXPORT-OTHER-LEDGER", occurredAt = LocalDate.of(2025,1,1)))
            }
            originalFlags = automation.serviceInfo.flags
            automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        }
        override fun finished(description: Description) {
            try {
                pendingSnapshot?.delete()
                if (documentName.isNotEmpty()) picker.removeDownload(documentName)
                runBlocking { database.withTransaction {
                    database.openHelper.writableDatabase.execSQL("DELETE FROM ledgers WHERE id IN (?, ?)", arrayOf(ledger, otherLedger))
                    previous?.let { database.ledgerDao().select(it) }
                } }
            } finally {
                database.close()
                automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    @Test fun recreatedActivitySavesAllSelectedLedgerRowsToRealDocument() {
        val expected = runBlocking {
            val dao = database.transactionDao()
            val category = database.categoryDao().getGlobalForType(TransactionType.EXPENSE).first { it.name == "餐饮" }
            database.withTransaction {
                // Cross the page boundary with identical date and creation keys.
                repeat(CSV_PAGE_SIZE + 5) { i ->
                    dao.insert(TransactionEntity(ledgerId = ledger, categoryId = category.id,
                        type = TransactionType.EXPENSE, amountInFen = i + 100L, note = "同日 $i",
                        occurredAt = LocalDate.of(2025, 1, 1), createdAt = 1, updatedAt = 1))
                }
            }
            val rows = RoomTransactionRepository(database, dao).getAllTransactions(ledger)
            StringWriter().also { writeTransactionCsv(rows, it) }.toString()
        }
        openExport()
        documentName = "ledger-csv-recreate-${System.nanoTime()}.csv"
        picker.setFilename(documentName)
        picker.recreateCaller(compose.activity)
        picker.confirmSave()
        waitForStatus("账单已导出")
        val content = picker.readDownload(documentName).toString(Charsets.UTF_8)
        assertEquals(expected, content)
        assertTrue("CSV must contain its header after Activity recreation; the chosen document was empty", content.startsWith("日期,类型,类别,金额,备注\n"))
        assertTrue(content.contains("\"2024-12-31\",\"支出\",\"餐饮\",\"12345678901234.56\""))
        assertTrue(content.contains("\"2025-01-01\",\"收入\",\"工资\",\"100.01\""))
        assertTrue(content.contains("出差, \"\"餐费\"\"\n第二行"))
        assertFalse(content.contains("MUST-NOT-EXPORT-OTHER-LEDGER"))
        compose.onNodeWithText("数据导出").assertIsDisplayed().assertIsEnabled()
    }

    @Test fun recreatedActivityCancelsSelectionAndAllowsRetry() {
        openExport()
        picker.recreateCaller(compose.activity)
        picker.cancel()
        waitForStatus("已取消导出")
        compose.onNodeWithText("数据导出").assertIsDisplayed().assertIsEnabled()
        assertFalse("Cancellation must remove this export snapshot", pendingSnapshot!!.exists())
    }

    @Test fun backupIncludesSourceSettingsAndAssetsAfterFilePickerRecreation() {
        runBlocking {
            database.ledgerDao().updateDetails(ledger, "CSV恢复验收", "来源备注", 0xFF922455L, "CNY")
            database.assetDao().insert(AssetEntity(ledgerId = ledger, name = "备用金", kind = AssetKind.ASSET,
                balanceInFen = 34500, createdAt = 18, accountType = AccountType.CASH))
            database.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = ledger, capturedAt = 19,
                totalAssetsInFen = 34500, totalLiabilitiesInFen = 0))
        }
        openExport("导出账本备份 CSV")
        documentName = "ledger-csv-recreate-backup-${System.nanoTime()}.csv"
        val filename = picker.filename()
        assertTrue(filename, filename.startsWith("CSV恢复验收_CNY_账本${ledger}_"))
        picker.setFilename(documentName)
        picker.recreateCaller(compose.activity)
        picker.confirmSave()
        waitForStatus("账本备份已导出")
        val source = readTransactionCsv(picker.readDownload(documentName).inputStream())
        val backup = requireNotNull(source.backup)
        assertEquals(ledger, backup.info.sourceId)
        assertEquals("来源备注", backup.info.note)
        assertEquals(0xFF922455L, backup.info.coverColor)
        assertEquals(34500L, backup.assets.single().balance)
        assertEquals(19L, backup.snapshots.single().capturedAt)
        assertEquals(2, source.bills.size)
        assertFalse(source.bills.any { it.note == "MUST-NOT-EXPORT-OTHER-LEDGER" })
    }

    private fun openExport(action: String = "数据导出") {
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        compose.onNodeWithContentDescription("我的").performClick()
        compose.onNodeWithText("设置", substring = false).performScrollTo().performClick()
        compose.onNodeWithContentDescription("设置列表").performScrollToNode(hasText(action))
        val directory = File(context.cacheDir, "csv_exports")
        val before = directory.listFiles().orEmpty().map { it.name }.toSet()
        compose.onNodeWithText(action).performClick()
        picker.awaitOpen()
        pendingSnapshot = directory.listFiles().orEmpty().single { it.name !in before }
        picker.selectDownloads()
    }
    private fun waitForStatus(status: String) {
        compose.waitUntil(20_000) { runCatching { compose.onAllNodesWithText(status).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
        compose.onNodeWithContentDescription("设置列表").assertExists()
        compose.onNodeWithText(status).assertIsDisplayed()
    }
}
