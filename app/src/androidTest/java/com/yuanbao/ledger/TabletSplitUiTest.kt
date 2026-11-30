package com.yuanbao.ledger

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.accessibilityservice.AccessibilityServiceInfo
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
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

class TabletSplitUiTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val auditLabel get() = InstrumentationRegistry.getArguments().getString("tabletSplitAudit")
    private val ledgerName = "家庭旅行与日常支出的平板分屏验收账本"
    private val month = YearMonth.now()
    private val categoryName = "分屏测试餐费"
    private val memo = "分屏前已输入但尚未确认的备注"
    private val details = "首页明细列表"
    private val report = "单月报告列表"
    private val settings = "设置列表"
    private lateinit var db: AppDatabase
    private var ledger = 0L
    private var category = 0L
    private var originalLedger: Long? = null
    private var originalFlags: Int? = null
    private var splitTask: Int? = null
    private var originalTask = -1
    private var tabletBounds = Rect()
    private lateinit var caseName: String

    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) {
            if (auditLabel == null) return
            caseName = description.methodName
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
                    ledger = ledgers.insert(LedgerEntity(name = ledgerName, isSelected = true))
                    category = db.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = categoryName,
                        type = TransactionType.EXPENSE, iconKey = "旅", sortOrder = 200, isCustom = true))
                    fun bill(date: LocalDate, index: Int, note: String) = TransactionEntity(ledgerId = ledger,
                        categoryId = category, type = TransactionType.EXPENSE, amountInFen = 12_000L + index,
                        note = note, occurredAt = date, createdAt = 1L + index, updatedAt = 1L + index)
                    repeat(25) { index ->
                        db.transactionDao().insert(bill(month.atDay(1), index, "当前月分屏账单 $index"))
                    }
                    db.transactionDao().insert(bill(month.minusMonths(1).atDay(2), 1, "上月分屏账单"))
                }
            }
        }

        override fun finished(description: Description) {
            if (auditLabel == null) return
            try {
                splitTask?.let { shell("wm shell splitscreen exitSplitScreen $it") }
            } finally {
                try {
                    if (::db.isInitialized) runBlocking {
                        db.withTransaction {
                            if (ledger != 0L) {
                                db.memoHistoryDao().deleteForLedger(ledger)
                                db.ledgerDao().delete(ledger)
                            }
                            originalLedger?.let { db.ledgerDao().select(it) }
                        }
                        assertEquals(originalLedger, db.ledgerDao().getSelected()?.id)
                    }
                } finally {
                    if (::db.isInitialized) db.close()
                    originalFlags?.let { saved -> automation.serviceInfo = automation.serviceInfo.apply { flags = saved } }
                }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    @Test fun detailKeepsScrolledBillAndReturnsFromDetails() {
        ready()
        val anchor = "当前月分屏账单 8"
        val list = description(details)
        waitForVisible("当前月分屏账单 24")
        list.performScrollToIndex(19)
        waitForVisible(anchor)
        val saved = scrollPosition(details)
        capture("detail-tablet")
        enterSplit()
        waitForVisible(anchor)
        assertEquals(saved.toInt(), scrollPosition(details).toInt())
        capture("detail-split")
        button(anchor).performClick()
        description("返回明细").assertIsDisplayed().performClick()
        waitForVisible(anchor)
        exitSplit()
        waitForVisible(anchor)
        assertEquals(saved.toInt(), scrollPosition(details).toInt())
    }

    @Test fun recordKeepsUnconfirmedMemoAndAmountAcrossSplitAndResize() {
        ready()
        description("记账").assertIsDisplayed().performClick()
        button("支出").performClick()
        val categoryChoice = hasText(categoryName) and hasClickAction() and hasAnyAncestor(hasContentDescription("记账类别列表"))
        compose.waitUntil(15_000) { compose.onAllNodes(categoryChoice).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(categoryChoice).performScrollTo().performClick()
        for (key in listOf("1", "2", ".", "3", "4")) button(key).performScrollTo().performClick()
        description("记账金额").assert(hasText("12.34"))
        assertRecordLayout(sideBySide = true)
        description("编辑记账备注").performScrollTo().performClick()
        memoField().performTextInput(memo)
        awaitKeyboard()
        memoField().assertTextContains(memo)
        capture("record-tablet-keyboard")
        val split = enterSplit()
        waitForMemo()
        memoField().performScrollTo().performTouchInput { click() }.assertTextContains(memo)
        awaitKeyboard()
        description("保存备注").performScrollTo().assertIsDisplayed()
        capture("record-split-keyboard")
        shell("input keyevent KEYCODE_BACK")
        compose.waitUntil(15_000) { !keyboardVisible() }
        memoField().assertTextContains(memo)
        resizeSplit(split)
        waitForMemo()
        memoField().performScrollTo().performTouchInput { click() }.assertTextContains(memo)
        awaitKeyboard()
        val finishedMemo = "$memo，缩窄后继续编辑"
        memoField().performTextReplacement(finishedMemo)
        memoField().assertTextContains(finishedMemo)
        description("保存备注").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("保存备注").fetchSemanticsNodes().isEmpty() && !keyboardVisible() }
        description("记账金额").assert(hasText("12.34"))
        description("编辑记账备注").assert(hasText(finishedMemo))
        assertRecordLayout(sideBySide = false)
        capture("record-resized-draft")
        exitSplit()
        description("记账金额").assert(hasText("12.34"))
        description("编辑记账备注").assert(hasText(finishedMemo))
        assertRecordLayout(sideBySide = true)
        description("保存账单").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("保存账单").fetchSemanticsNodes().isEmpty() }
        val saved = runBlocking { RoomTransactionRepository(db, db.transactionDao()).getAllTransactions(ledger).single { it.note == finishedMemo } }
        assertEquals(1234L, saved.amountInFen)
        assertEquals(category, saved.categoryId)
    }

    @Test fun reportKeepsSelectedMonthAndScrollableSection() {
        ready()
        description("发现").assertIsDisplayed().performClick()
        description("发现列表").performScrollToNode(hasContentDescription("发现账单"))
        description("发现账单").performScrollTo().performClick()
        description("上一个月账单").performScrollTo().performClick()
        val list = description(report)
        list.performScrollToNode(hasText("上月分屏账单"))
        text("上月分屏账单").performScrollTo().assertIsDisplayed()
        list.performScrollToNode(hasText("保存与分享"))
        text("保存与分享").performScrollTo().assertIsDisplayed()
        val scroll = scrollPosition(report)
        assertTrue(scroll > 0f)
        enterSplit()
        waitForVisible("保存与分享")
        assertEquals(scroll.toInt(), scrollPosition(report).toInt())
        capture("report-split")
        list.performScrollToNode(hasText("上月分屏账单"))
        text("上月分屏账单").performScrollTo().assertIsDisplayed()
        button("返回发现").assertIsDisplayed().performClick()
        description("发现列表").assertIsDisplayed()
        exitSplit()
        description("发现列表").assertIsDisplayed()
    }

    @Test fun settingsKeepsNavigationAndAllowsFilePickerCancellation() {
        ready()
        description("我的").assertIsDisplayed().performClick()
        description("我的列表").performScrollToNode(hasText("设置") and hasClickAction())
        button("设置").performScrollTo().performClick()
        description(settings).assertIsDisplayed()
        capture("settings-tablet")
        val split = enterSplit()
        description(settings).assertIsDisplayed()
        resizeSplit(split)
        description(settings).performScrollToNode(hasText("数据导出"))
        button("数据导出").performScrollTo().assertIsDisplayed().performClick()
        val picker = NativeDocumentPicker(automation)
        picker.awaitOpen()
        picker.cancel()
        waitForVisible("已取消导出")
        button("数据导出").performScrollTo().assertIsDisplayed().assertIsEnabled()
        capture("settings-resized")
        button("完成").assertIsDisplayed().performClick()
        description("我的列表").assertIsDisplayed()
        exitSplit()
        description("我的列表").assertIsDisplayed()
    }

    private fun ready() {
        assumeTrue(auditLabel != null && Build.VERSION.SDK_INT == 37)
        checkNotNull(auditLabel).also { require(it.matches(Regex("[a-z0-9-]+"))) }
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        waitForVisible(ledgerName)
        originalTask = compose.activity.taskId
        tabletBounds = bounds()
        assertFalse(compose.activity.isInMultiWindowMode)
        assertEquals(1.5f, compose.activity.resources.configuration.fontScale, 0.01f)
        assertTrue(compose.activity.resources.configuration.smallestScreenWidthDp >= 600)
        assertTrue(tabletBounds.width() > tabletBounds.height())
        checkpoint("tablet")
    }

    private fun enterSplit(): Rect {
        splitTask = originalTask
        shell("am start -W -n com.yuanbao.ledger.test/com.yuanbao.ledger.SplitCompanionActivity")
        shell("wm shell splitscreen moveToSideStage $originalTask 0")
        compose.waitUntil(25_000) { compose.activity.isInMultiWindowMode && bounds().width() < tabletBounds.width() - 100 }
        assertEquals("App must keep the original task", originalTask, compose.activity.taskId)
        assertTrue("Companion must be paired visibly", visibleCompanion().size == 4)
        checkpoint("split")
        return bounds()
    }

    private fun resizeSplit(before: Rect) {
        val companion = visibleCompanion()
        check(companion.size == 4)
        val onLeft = before.left < companion[0]
        val divider = if (onLeft) (before.right + companion[0]) / 2 else (before.left + companion[2]) / 2
        val target = tabletBounds.left + tabletBounds.width() * (if (onLeft) 32 else 68) / 100
        shell("input swipe $divider ${tabletBounds.centerY()} $target ${tabletBounds.centerY()} 800")
        compose.waitUntil(20_000) { compose.activity.isInMultiWindowMode && bounds().width() < before.width() - 50 }
        assertEquals(originalTask, compose.activity.taskId)
        checkpoint("resized")
    }

    private fun exitSplit() {
        shell("wm shell splitscreen exitSplitScreen $originalTask")
        compose.waitUntil(25_000) { !compose.activity.isInMultiWindowMode && bounds().width() == tabletBounds.width() }
        splitTask = null
        assertEquals(originalTask, compose.activity.taskId)
        checkpoint("expanded")
    }

    private fun visibleCompanion(): List<Int> = Regex(
        """taskId=\d+: com\.yuanbao\.ledger\.test/\S+ bounds=\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)] [^\n]*visible=true"""
    ).find(shell("am stack list"))?.groupValues?.drop(1)?.map(String::toInt).orEmpty()

    private fun bounds(): Rect = Rect(compose.activity.windowManager.currentWindowMetrics.bounds)

    private fun checkpoint(state: String) {
        val screen = bounds()
        val config = compose.activity.resources.configuration
        val split = compose.activity.isInMultiWindowMode
        File(folder(), "$caseName.tsv").appendText(
            "$state\t${screen.left}\t${screen.top}\t${screen.right}\t${screen.bottom}\t${config.screenWidthDp}\t${config.smallestScreenWidthDp}\t$split\n")
    }

    private fun scrollPosition(label: String) =
        description(label).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun assertRecordLayout(sideBySide: Boolean) {
        val categories = description("记账类别列表").fetchSemanticsNode().boundsInRoot
        val amount = description("记账金额").fetchSemanticsNode().boundsInRoot
        assertTrue("Amount and categories should reflow with the task width",
            if (sideBySide) amount.left >= categories.right - 1f else amount.top >= categories.bottom - 1f)
    }

    private fun description(label: String) = compose.onNodeWithContentDescription(label)
    private fun text(label: String) = compose.onNodeWithText(label)
    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
    private fun memoField() = compose.onNode(hasSetTextAction() and hasText("填写备注（选填）"))
    private fun waitForMemo() = compose.waitUntil(20_000) { compose.onAllNodes(hasSetTextAction() and hasText("填写备注（选填）")).fetchSemanticsNodes().isNotEmpty() }
    private fun waitForVisible(label: String) = compose.waitUntil(20_000) {
        val matches = compose.onAllNodesWithText(label)
        matches.fetchSemanticsNodes().indices.any { matches[it].isDisplayed() }
    }
    private fun keyboardVisible() = automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    private fun awaitKeyboard() = compose.waitUntil(15_000) { keyboardVisible() }

    private fun capture(name: String) {
        compose.waitForIdle()
        automation.waitForIdle(300, 5_000)
        SystemClock.sleep(350)
        val bitmap = checkNotNull(automation.takeScreenshot())
        try {
            File(folder(), "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private fun folder() = File(context.filesDir, "tablet-split/$auditLabel").apply { mkdirs() }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }
}
