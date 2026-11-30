package com.yuanbao.ledger

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import java.io.File
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

class FoldableUiTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val audit get() = InstrumentationRegistry.getArguments().getString("foldAudit")
    private val ledgerName = "折叠屏验收账本"
    private val categoryName = "折叠餐费"
    private val month = YearMonth.now()
    private lateinit var db: AppDatabase
    private var ledgerId = 0L
    private var categoryId = 0L
    private var originalLedger: Long? = null
    private var originalFlags: Int? = null
    private var taskId = -1
    private lateinit var caseName: String

    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) {
            val token = audit ?: return
            require(token.matches(Regex("fold-[0-9a-f]{8}")))
            caseName = description.methodName
            requestPosture("unfold")
            val service = automation.serviceInfo
            originalFlags = service.flags
            automation.serviceInfo = service.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
            runBlocking {
                RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao()).ensureDefaultLedger()
                db.withTransaction {
                    val ledgers = db.ledgerDao()
                    originalLedger = ledgers.getSelected()?.id
                    ledgers.clearSelection()
                    ledgerId = ledgers.insert(LedgerEntity(name = ledgerName, isSelected = true))
                    categoryId = db.categoryDao().insert(CategoryEntity(ledgerId = ledgerId, name = categoryName,
                        type = TransactionType.EXPENSE, iconKey = "旅", sortOrder = 200, isCustom = true))
                    repeat(25) { index ->
                        db.transactionDao().insert(TransactionEntity(ledgerId = ledgerId, categoryId = categoryId,
                            type = TransactionType.EXPENSE, amountInFen = 1_000L + index,
                            note = "当前月折叠账单 $index", occurredAt = month.atDay(1),
                            createdAt = 1L + index, updatedAt = 1L + index))
                    }
                    db.transactionDao().insert(TransactionEntity(ledgerId = ledgerId, categoryId = categoryId,
                        type = TransactionType.EXPENSE, amountInFen = 321L, note = "上月折叠账单",
                        occurredAt = month.minusMonths(1).atDay(2), createdAt = 1L, updatedAt = 1L))
                }
            }
        }

        override fun finished(description: Description) {
            try {
                if (::db.isInitialized) runBlocking {
                    db.withTransaction {
                        if (ledgerId != 0L) {
                            db.memoHistoryDao().deleteForLedger(ledgerId)
                            db.ledgerDao().delete(ledgerId)
                            originalLedger?.let { db.ledgerDao().select(it) }
                        }
                    }
                    assertEquals(originalLedger, db.ledgerDao().getSelected()?.id)
                }
            } finally {
                if (::db.isInitialized) db.close()
                originalFlags?.let { saved -> automation.serviceInfo = automation.serviceInfo.apply { flags = saved } }
            }
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    @Test fun detailKeepsScrolledBillAcrossDisplays() {
        ready()
        val list = "首页明细列表"
        val anchor = "当前月折叠账单 8"
        waitVisible("当前月折叠账单 24")
        description(list).performScrollToIndex(19)
        waitVisible(anchor)
        val position = scrollIndex(list)
        assertTrue(position > 0)
        capture("detail-inner")
        changeDisplay(folded = true)
        waitVisible(anchor)
        assertEquals(position, scrollIndex(list))
        capture("detail-outer")
        button(anchor).performClick()
        description("返回明细").assertIsDisplayed().performClick()
        waitVisible(anchor)
        changeDisplay(folded = false)
        waitVisible(anchor)
        assertEquals(position, scrollIndex(list))
    }

    @Test fun recordKeepsDraftAndSavesOnceAcrossDisplays() {
        ready()
        description("记账").assertIsDisplayed().performClick()
        button("支出").performClick()
        val choice = hasText(categoryName) and hasClickAction() and hasAnyAncestor(hasContentDescription("记账类别列表"))
        compose.waitUntil(15_000) { compose.onAllNodes(choice).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(choice).performScrollTo().performClick()
        for (key in listOf("1", "2", ".", "3", "4")) button(key).performScrollTo().performClick()
        assertRecordLayout(sideBySide = true)
        description("编辑记账备注").performScrollTo().performClick()
        val draft = "折叠前未确认的备注"
        memoField().performTextInput(draft)
        awaitKeyboard()
        capture("record-inner")

        changeDisplay(folded = true)
        focusMemo(draft)
        description("保存备注").performScrollTo().assertIsDisplayed()
        val finalMemo = "${draft}，在外屏补完"
        memoField().performTextReplacement(finalMemo)
        memoField().assertTextContains(finalMemo)
        capture("record-outer")
        description("保存备注").performScrollTo().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("保存备注").fetchSemanticsNodes().isEmpty() && !keyboardVisible() }
        assertRecordLayout(sideBySide = false)
        description("记账金额").assert(hasText("12.34"))
        description("编辑记账备注").assert(hasText(finalMemo))

        changeDisplay(folded = false)
        assertRecordLayout(sideBySide = true)
        description("记账金额").assert(hasText("12.34"))
        description("编辑记账备注").assert(hasText(finalMemo))
        description("保存账单").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("保存账单").fetchSemanticsNodes().isEmpty() }
        waitVisible(ledgerName)
        val saved = runBlocking {
            RoomTransactionRepository(db, db.transactionDao()).getAllTransactions(ledgerId).single { it.note == finalMemo }
        }
        assertEquals(1234L, saved.amountInFen)
        assertEquals(categoryId, saved.categoryId)
    }

    @Test fun reportKeepsMonthAndScrollAndSavesFromPicker() {
        ready()
        description("发现").assertIsDisplayed().performClick()
        description("发现列表").performScrollToNode(hasContentDescription("发现账单"))
        description("发现账单").performScrollTo().performClick()
        description("上一个月账单").performScrollTo().performClick()
        val list = "单月报告列表"
        val title = "${month.minusMonths(1).monthValue}月账单"
        description(list).performScrollToNode(hasText("保存与分享"))
        text("保存与分享").performScrollTo().assertIsDisplayed()
        val position = scrollIndex(list)
        assertTrue(position > 0)
        changeDisplay(folded = true)
        waitVisible("保存与分享")
        text(title).assertIsDisplayed()
        assertEquals(position, scrollIndex(list))
        capture("report-outer")
        description(list).performScrollToNode(hasText("上月折叠账单"))
        text("上月折叠账单").performScrollTo().assertIsDisplayed()
        description(list).performScrollToNode(hasText("保存图片") and hasClickAction())
        val cache = File(context.cacheDir, "monthly_reports")
        val oldSnapshots = cache.listFiles().orEmpty().toSet()
        button("保存图片").performScrollTo().assertIsEnabled().performClick()
        val picker = NativeDocumentPicker(automation)
        picker.awaitOpen()
        val filename = "ledger-png-recreate-${audit}.png"
        try {
            val suggestedName = "${month.minusMonths(1)}-月账单.png"
            assertEquals(suggestedName, picker.filename())
            val original = cache.listFiles().orEmpty()
                .single { it !in oldSnapshots && it.extension == "png" }.readBytes()
            requestPosture("unfold")
            picker.awaitOpen()
            assertEquals(suggestedName, picker.filename())
            capture("picker-inner")
            picker.selectDownloads()
            picker.setFilename(filename)
            picker.confirmSave()
            waitVisible("报告图片已保存")
            checkDisplay("after-picker", folded = false)
            text(title).assertIsDisplayed()
            val png = picker.readDownload(filename)
            assertArrayEquals(original, png)
            val bitmap = checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
            try {
                assertEquals(1080, bitmap.width)
                assertTrue(bitmap.height > 0)
            } finally { bitmap.recycle() }
            button("返回发现").assertIsDisplayed().performClick()
            description("发现列表").assertIsDisplayed()
        } finally {
            if (picker.isOpen()) picker.cancel()
            if (picker.downloadExists(filename)) picker.removeDownload(filename)
        }
    }

    @Test fun csvPickerCancelsOnOuterScreenAndReturnsToSettings() {
        ready()
        description("我的").assertIsDisplayed().performClick()
        description("我的列表").performScrollToNode(hasText("设置") and hasClickAction())
        button("设置").performScrollTo().performClick()
        description("设置列表").performScrollToNode(hasText("数据导出"))
        button("数据导出").performScrollTo().performClick()
        val picker = NativeDocumentPicker(automation)
        picker.awaitOpen()
        val filename = picker.filename()
        requestPosture("fold")
        picker.awaitOpen()
        assertEquals(filename, picker.filename())
        capture("picker-outer")
        picker.cancel()
        waitVisible("已取消导出")
        checkDisplay("after-picker", folded = true)
        button("数据导出").performScrollTo().assertIsEnabled()
        button("完成").assertIsDisplayed().performClick()
        description("我的列表").assertIsDisplayed()
        changeDisplay(folded = false)
        description("我的列表").assertIsDisplayed()
    }

    private fun ready() {
        assumeTrue(audit != null && Build.VERSION.SDK_INT == 37)
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        waitVisible(ledgerName)
        taskId = compose.activity.taskId
        checkDisplay("start", folded = false)
    }

    private fun changeDisplay(folded: Boolean) {
        val posture = if (folded) "fold" else "unfold"
        requestPosture(posture)
        checkDisplay(posture, folded)
    }

    private fun checkDisplay(checkpoint: String, folded: Boolean) {
        compose.waitUntil(25_000) {
            (compose.activity.resources.configuration.screenWidthDp < 500) == folded
        }
        compose.waitForIdle()
        val activity = compose.activity
        assertEquals(taskId, activity.taskId)
        assertFalse(activity.isInMultiWindowMode)
        val config = activity.resources.configuration
        val bounds = activity.windowManager.currentWindowMetrics.bounds
        assertEquals(!folded, bounds.width() > bounds.height())
        assertEquals(1.5f, config.fontScale, 0.01f)
        File(folder(), "$caseName.tsv").appendText(
            "$checkpoint\t${activity.display?.displayId}\t${bounds.width()}\t${bounds.height()}\t" +
                "${config.screenWidthDp}\t${config.screenHeightDp}\t${config.smallestScreenWidthDp}\n"
        )
    }

    private fun requestPosture(posture: String) {
        val token = "$caseName-${SystemClock.uptimeMillis()}"
        val command = File(folder(), "request")
        val pending = File(folder(), "request.tmp")
        pending.writeText("$token\t$posture\n")
        check(pending.renameTo(command))
        val response = File(folder(), "response")
        val deadline = SystemClock.uptimeMillis() + 45_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (response.exists() && response.readText().trim() == token) return
            SystemClock.sleep(100)
        }
        error("Host did not acknowledge $posture for $caseName")
    }

    private fun scrollIndex(label: String) =
        description(label).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value().toInt()

    private fun assertRecordLayout(sideBySide: Boolean) {
        val categories = description("记账类别列表").fetchSemanticsNode().boundsInRoot
        val amount = description("记账金额").fetchSemanticsNode().boundsInRoot
        assertTrue("Expected amount and categories to reflow after the screen change",
            if (sideBySide) amount.left >= categories.right - 1f else amount.top >= categories.bottom - 1f)
    }

    private fun description(label: String) = compose.onNodeWithContentDescription(label)
    private fun text(label: String) = compose.onNodeWithText(label)
    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
    private fun memoField() = compose.onNode(hasSetTextAction() and hasText("填写备注（选填）"))
    private fun waitVisible(label: String) = compose.waitUntil(20_000) {
        val matches = compose.onAllNodesWithText(label)
        matches.fetchSemanticsNodes().indices.any { matches[it].isDisplayed() }
    }

    private fun focusMemo(draft: String) {
        val matcher = hasSetTextAction() and hasText("填写备注（选填）")
        compose.waitUntil(20_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        memoField().performScrollTo().performTouchInput { click() }.assertTextContains(draft)
        awaitKeyboard()
    }

    private fun keyboardVisible() = automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    private fun awaitKeyboard() = compose.waitUntil(15_000) { keyboardVisible() }

    private fun capture(name: String) {
        automation.waitForIdle(300, 5_000)
        SystemClock.sleep(350)
        val bitmap = checkNotNull(automation.takeScreenshot())
        try {
            File(folder(), "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun folder() = File(context.filesDir, "fold-audit/$audit").apply { mkdirs() }
}
