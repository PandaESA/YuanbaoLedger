package com.yuanbao.ledger

import android.content.ContentValues
import android.content.Context
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.domain.TRANSACTION_CSV_HEADER
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.time.LocalDate
import java.util.ArrayDeque

/** Select real UTF-8 Downloads documents through Android's document picker. */
class CsvImportUiTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val documents = mutableListOf<Uri>()
    private var ledger = 0L
    private var originalLedger: Long? = null
    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) = runBlocking {
            withAppDatabase { db ->
                RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao()).ensureDefaultLedger()
                db.withTransaction {
                    originalLedger = db.ledgerDao().getSelected()?.id
                    db.ledgerDao().clearSelection()
                    ledger = db.ledgerDao().insert(LedgerEntity(name = "CSV 导入验收", isSelected = true))
                }
            }
        }

        override fun finished(description: Description) = runBlocking {
            if (ledger == 0L) return@runBlocking
            withAppDatabase { db ->
                db.withTransaction {
                    val sqlite = db.openHelper.writableDatabase
                    sqlite.execSQL("DELETE FROM memo_history WHERE ledgerId = ?", arrayOf(ledger))
                    sqlite.execSQL("DELETE FROM ledgers WHERE id = ?", arrayOf(ledger))
                    originalLedger?.let { db.ledgerDao().select(it) }
                }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    private inline fun withAppDatabase(action: (AppDatabase) -> Unit) {
        val db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        try { action(db) } finally { db.close() }
    }

    @After fun deleteDocuments() {
        documents.forEach { context.contentResolver.delete(it, null, null) }
    }

    @Test fun guideInvalidFileRetryReviewAndRealBillsAcrossActivityRecreation() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val invalid = document("$TRANSACTION_CSV_HEADER\n2026-02-29,支出,餐饮,32.50,")
        val date = LocalDate.now().minusYears(2).withDayOfMonth(1)
        val memo = "CSV 导入验收 ${System.nanoTime()}"
        val valid = document("$TRANSACTION_CSV_HEADER\n$date,支出,外部餐费,32.50,$memo\n$date,收入,工资,101.01,工资备注")

        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        compose.onNodeWithContentDescription("我的").performClick()
        compose.onNodeWithText("设置", substring = false).performScrollTo().performClick()
        compose.onNodeWithContentDescription("设置列表").performScrollToNode(hasText("导入 CSV"))
        compose.onNodeWithText("导入 CSV").performClick()
        compose.onNodeWithText("CSV 导入规范").assertIsDisplayed()
        compose.onNodeWithText(TRANSACTION_CSV_HEADER, substring = true).assertExists()
        val content = compose.onNodeWithContentDescription("CSV 导入内容")
        content.performScrollToNode(hasText("查看可用类别"))
        compose.onNodeWithText("查看可用类别").performClick()
        content.performScrollToNode(hasText("支出类别"))
        compose.onNodeWithText("餐饮、", substring = true).assertExists()

        awaitEnabled("选择 CSV 文件")
        compose.onNodeWithText("选择 CSV 文件").performClick()
        selectDownload(invalid)
        awaitText("第 2 行 日期", substring = true)
        compose.onNodeWithText("确认导入").assertDoesNotExist()

        awaitEnabled("选择 CSV 文件")
        compose.onNodeWithText("选择 CSV 文件").performClick()
        awaitDocuments()
        val openingActivity = compose.activity
        instrumentation.runOnMainSync { openingActivity.recreate() }
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (!openingActivity.isDestroyed && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        check(openingActivity.isDestroyed)
        selectDownload(valid)
        awaitText("文件预览")
        compose.onNodeWithText("收入 CNY 101.01").assertExists()
        compose.onNodeWithText("支出 CNY 32.50").assertExists()
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
        content.performScrollToNode(hasText("请选择目标类别"))
        compose.onNodeWithText("请选择目标类别").performClick()
        compose.onNodeWithText("新建自定义类别「外部餐费」").performClick()
        awaitEnabled("确认导入")
        compose.onNodeWithText("确认导入").performClick()
        awaitText("导入完成")
        compose.onNodeWithText("2 笔账单").assertExists()
        compose.onNodeWithText("查看导入账单").performClick()
        awaitText(memo)
        compose.onNodeWithText(memo).assertIsDisplayed()

        compose.onNodeWithContentDescription("我的").performClick()
        compose.onNodeWithText("设置", substring = false).performScrollTo().performClick()
        compose.onNodeWithContentDescription("设置列表").performScrollToNode(hasText("导入 CSV"))
        compose.onNodeWithText("导入 CSV").performClick()
        awaitEnabled("选择 CSV 文件")
        compose.onNodeWithText("选择 CSV 文件").performClick()
        selectDownload(valid)
        content.performScrollToNode(hasText("此文件已导入该账本", substring = true))
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
    }

    @Test fun backupKeepsTheExistingTargetAndUsesItsFileCurrency() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val documentName = document("元宝记账CSV,v2\n账本,99,旅行来源,JPY,备份备注,FF115599\n" +
            "类别,101,支出,交通,行,false,true\n账单,2025-01-02,101,1200,地铁,100,101\n" +
            "资产账户,现金,ASSET,CASH,900,200\n资产快照,300,900,0\n")
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        compose.onNodeWithContentDescription("我的").performClick()
        compose.onNodeWithText("设置", substring = false).performScrollTo().performClick()
        compose.onNodeWithContentDescription("设置列表").performScrollToNode(hasText("导入 CSV"))
        compose.onNodeWithText("导入 CSV").performClick()
        awaitEnabled("选择 CSV 文件")
        compose.onNodeWithText("选择 CSV 文件").performClick()
        selectDownload(documentName)
        awaitText("来源账本 · 旅行来源（编号 99）")
        awaitText("恢复到 · CSV 导入验收")
        awaitText("导入币种 · 日元（JPY）")
        awaitEnabled("确认导入")
        compose.onNodeWithText("确认导入").performClick()
        awaitText("已恢复 1 个资产账户、1 条历史快照")
        compose.onNodeWithText("查看导入账单").performClick()
        awaitText("地铁")
        runBlocking {
            withAppDatabase { db ->
                val saved = db.csvImportDao().ledger(ledger)!!
                assertEquals("CSV 导入验收", saved.name)
                assertEquals("JPY", saved.currencyCode)
                assertEquals("备份备注", saved.note)
                assertEquals(0xFF115599L, saved.coverColor)
                assertEquals(300L, db.assetSnapshotDao().getForLedger(ledger).single().capturedAt)
            }
        }
    }

    private fun awaitText(label: String, substring: Boolean = false) {
        compose.waitUntil(25_000) {
            compose.onAllNodesWithText(label, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitEnabled(label: String) {
        compose.waitUntil(25_000) {
            compose.onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun document(content: String): String {
        val name = "ledger-import-${System.nanoTime()}.csv"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        documents += uri
        checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(content.toByteArray(Charsets.UTF_8)) }
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return name
    }

    private fun selectDownload(name: String) {
        awaitDocuments()
        if (findNative(800) { it.text?.toString() == name } == null) {
            val roots = checkNotNull(findNative(12_000) {
                it.contentDescription?.toString() in listOf("Show roots", "显示根目录")
            }) { "DocumentsUI did not expose storage locations" }
            click(roots)
            val downloads = checkNotNull(findNative(12_000) {
                it.text?.toString() in listOf("Downloads", "下载内容", "下载")
            }) { "Missing Downloads in DocumentsUI" }
            click(downloads)
        }
        val file = checkNotNull(findNative(15_000) { it.text?.toString() == name }) { "Missing $name in Downloads" }
        click(file)
    }

    private fun awaitDocuments() {
        checkNotNull(findNative(15_000) { it.packageName?.toString()?.endsWith("documentsui") == true }) {
            "DocumentsUI did not become active"
        }
    }

    private fun click(node: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        check(!bounds.isEmpty)
        instrumentation.uiAutomation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
    }

    private fun findNative(timeout: Long, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            val nodes = ArrayDeque<AccessibilityNodeInfo>()
            instrumentation.uiAutomation.rootInActiveWindow?.let { nodes.add(it) }
            while (nodes.isNotEmpty()) {
                val node = nodes.removeFirst()
                if (node.isVisibleToUser && predicate(node)) return node
                repeat(node.childCount) { node.getChild(it)?.let(nodes::add) }
            }
            SystemClock.sleep(100)
        }
        return null
    }
}
