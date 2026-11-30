package com.yuanbao.ledger

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.time.YearMonth

class TransactionInteractionUiTest {
    private val rule = createAndroidComposeRule<MainActivity>()
    private lateinit var db: AppDatabase
    private var originalLedger = 0L
    private var ledger = 0L
    private var category = 0L
    private var incomeCategory = 0L
    private var transaction = 0L
    private val month = YearMonth.now()
    private val note = "电单车充电"

    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) { seed() }
        override fun finished(description: Description) { cleanup() }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(rule)

    private fun seed() {
        db = AppDatabase.builder(ApplicationProvider.getApplicationContext<Context>(), "yuanbao-ledger.db").build()
        runBlocking {
            RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao()).ensureDefaultLedger()
            db.withTransaction {
            originalLedger = db.ledgerDao().getSelected()!!.id
            db.ledgerDao().clearSelection()
            ledger = db.ledgerDao().insert(LedgerEntity(name = "账单交互测试", isSelected = true))
            category = db.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "交互支出", type = TransactionType.EXPENSE, iconKey = "行", sortOrder = -10, isCustom = true))
            incomeCategory = db.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "交互收入", type = TransactionType.INCOME, iconKey = "薪", sortOrder = -10, isCustom = true))
            transaction = db.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = category, type = TransactionType.EXPENSE, amountInFen = 1234, note = note, occurredAt = month.atDay(1)))
            db.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = category, type = TransactionType.EXPENSE, amountInFen = 5678, note = "月末支出", occurredAt = month.atEndOfMonth()))
        } }
    }
    @Before fun ready() {
        rule.waitUntil(30_000) { rule.activity.isStartupComplete }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("账单交互测试", substring = false).fetchSemanticsNodes().isNotEmpty() }
        val profile = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("captureProfile").orEmpty()
        if (profile.startsWith("landscape")) assertEquals(android.content.res.Configuration.ORIENTATION_LANDSCAPE, rule.activity.resources.configuration.orientation)
        if (profile.startsWith("small")) assertEquals(1.5f, rule.activity.resources.configuration.fontScale, 0.01f)
    }

    private fun cleanup() {
        if (!::db.isInitialized) return
        try { runBlocking { db.withTransaction {
            db.ledgerDao().clearSelection()
            db.ledgerDao().select(originalLedger)
            db.openHelper.writableDatabase.execSQL("DELETE FROM memo_history WHERE ledgerId = ?", arrayOf(ledger))
            db.openHelper.writableDatabase.execSQL("DELETE FROM transactions WHERE ledgerId = ?", arrayOf(ledger))
            db.openHelper.writableDatabase.execSQL("DELETE FROM ledgers WHERE id = ?", arrayOf(ledger))
        } } } finally { db.close() }
    }

    private fun openMenu() {
        rule.onNodeWithContentDescription("首页明细列表").performScrollToNode(hasContentDescription("账单 $transaction"))
        rule.onNodeWithContentDescription("账单 $transaction").performTouchInput { longClick() }
        listOf("删除", "修改", "查看明细").forEach { rule.onNodeWithText(it, substring = false).assertIsDisplayed() }
    }
    private fun screenshot(name: String) {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val arguments = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        if (arguments.getString("captureInteractions") == "true") {
            rule.waitForIdle()
            // Semantics can update before the native window animation/compositor frame.
            instrumentation.uiAutomation.waitForIdle(500, 5_000)
            android.os.SystemClock.sleep(500)
            VisualScreenshot.capture(rule.activity, "transaction-interactions-" + (arguments.getString("captureProfile") ?: "standard"), name)
        }
    }

    @Test fun menuDetailAndEditReuseFormAndRetainDraftAcrossRecreation() {
        openMenu()
        screenshot("01-long-press-menu")
        rule.onNodeWithText("查看明细", substring = false).performClick()
        rule.onNodeWithText("类型", substring = false).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("¥12.34", substring = false).performScrollTo().assertIsDisplayed()
        rule.onNode(hasText(note, substring = false) and hasAnyAncestor(isDialog())).performScrollTo().assertIsDisplayed()
        screenshot("02-transaction-detail")
        rule.onNodeWithContentDescription("编辑账单").performClick()
        rule.onNodeWithContentDescription("记账金额").assert(hasText("12.34", substring = false))
        rule.onNodeWithContentDescription("编辑记账备注").performScrollTo().assertIsDisplayed().assert(hasText(note, substring = false))
        rule.onNodeWithText("⌫", substring = false).performScrollTo().performClick()
        rule.onNodeWithText("5", substring = false).performScrollTo().performClick()
        rule.activityRule.scenario.recreate()
        rule.waitUntil(15_000) { rule.activity.isStartupComplete }
        rule.onNodeWithContentDescription("记账金额").assert(hasText("12.35", substring = false))
        screenshot("03-edit-prefilled")
        rule.onNodeWithText("取消", substring = false).performClick()
        rule.onNodeWithText("¥12.34", substring = false).performScrollTo().assertIsDisplayed()
        assertEquals(1234L, runBlocking { db.transactionDao().getOne(ledger, transaction)!!.amountInFen })
    }

    @Test fun editChangesTypeCategoryAmountDateAndMemoWithoutInserting() {
        openMenu()
        rule.onNodeWithText("修改", substring = false).performClick()
        rule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
        rule.onNode(hasText("交互收入", substring = false) and hasClickAction()).performScrollTo().performClick()
        repeat(5) { rule.onNodeWithText("⌫", substring = false).performScrollTo().performClick() }
        listOf("9", "8", ".", "7", "6").forEach { rule.onNodeWithText(it, substring = false).performScrollTo().performClick() }
        rule.onNodeWithContentDescription("编辑记账备注").performScrollTo().performClick()
        rule.onNodeWithText("填写备注（选填）", substring = false).performTextClearance()
        rule.onNodeWithText("填写备注（选填）", substring = false).performTextInput("修改后的收入备注")
        rule.onNodeWithContentDescription("保存备注").performClick()
        rule.onNodeWithContentDescription("选择记账日期").performScrollTo().performClick()
        val date = month.minusMonths(1).atEndOfMonth()
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.widget.DatePicker::class.java))
            .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
            .perform(object : androidx.test.espresso.ViewAction {
                override fun getConstraints(): org.hamcrest.Matcher<android.view.View> = androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.widget.DatePicker::class.java)
                override fun getDescription() = "Select the previous month's last day"
                override fun perform(controller: androidx.test.espresso.UiController, view: android.view.View) {
                    (view as android.widget.DatePicker).updateDate(date.year, date.monthValue - 1, date.dayOfMonth)
                    controller.loopMainThreadUntilIdle()
                }
            })
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(android.R.string.ok))
            .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(androidx.test.espresso.action.ViewActions.click())
        rule.onNodeWithContentDescription("保存账单").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("保存账单").fetchSemanticsNodes().isEmpty() }
        runBlocking {
            val saved = db.transactionDao().getOne(ledger, transaction)!!
            assertEquals(9876L, saved.amountInFen)
            assertEquals(incomeCategory, saved.categoryId)
            assertEquals(TransactionType.INCOME, saved.type)
            assertEquals(date, saved.occurredAt)
            assertEquals("修改后的收入备注", saved.note)
            assertEquals(2, db.transactionDao().getAllForLedger(ledger).size)
        }
        rule.onNodeWithContentDescription("首页明细列表").performScrollToIndex(0)
        rule.onNodeWithText("¥56.78", substring = false).assertIsDisplayed()
    }

    @Test fun deleteCanBeCancelledFromMenuAndConfirmedFromDetail() {
        openMenu()
        rule.onNodeWithText("删除", substring = false).performClick()
        rule.onNodeWithText("取消", substring = false).performClick()
        assertNotNull(runBlocking { db.transactionDao().getOne(ledger, transaction) })
        openMenu()
        rule.onNodeWithText("查看明细", substring = false).performClick()
        rule.onNodeWithContentDescription("删除账单").performClick()
        rule.onNodeWithContentDescription("确认删除账单").assertIsDisplayed()
        screenshot("04-delete-confirmation")
        rule.onNodeWithContentDescription("确认删除账单").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("返回明细").fetchSemanticsNodes().isEmpty() }
        assertNull(runBlocking { db.transactionDao().getOne(ledger, transaction) })
        rule.onNodeWithContentDescription("首页明细列表").performScrollToIndex(0)
        rule.onNodeWithText("¥56.78", substring = false).assertIsDisplayed()
    }

    @Test fun disabledOriginalCategoryRemainsSelectedAndSaveUpdatesSameBill() {
        runBlocking { db.categoryDao().setEnabled(ledger, TransactionType.EXPENSE, category, false) }
        openMenu()
        rule.onNodeWithText("修改", substring = false).performClick()
        rule.onNodeWithContentDescription("记账金额").assert(hasText("12.34", substring = false))
        rule.onNode(hasText("交互支出", substring = false) and hasClickAction() and hasAnyAncestor(hasContentDescription("记账类别列表"))).assertIsDisplayed()
        rule.onNodeWithText("⌫", substring = false).performScrollTo().performClick()
        rule.onNodeWithText("5", substring = false).performScrollTo().performClick()
        rule.onNodeWithContentDescription("保存账单").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("保存账单").fetchSemanticsNodes().isEmpty() }
        assertEquals(1235L, runBlocking { db.transactionDao().getOne(ledger, transaction)!!.amountInFen })
    }

    @Test fun chartLongPressAndDragShowExactDatesZeroAndLastPointAndResetOnPeriodChange() {
        rule.onNodeWithContentDescription("图表").performClick()
        val chart = rule.onNodeWithContentDescription("支出 金额趋势 可长按图表").performScrollTo()
        chart.performScrollTo().performTouchInput { longClick(Offset(0f, centerY)) }
        rule.onNodeWithContentDescription("支出 金额趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("${month.year}年${month.monthValue}月1日  ¥12.34", substring = false))
        screenshot("05-chart-first-point")
        chart.performScrollTo().performTouchInput {
            down(Offset(0f, centerY)); advanceEventTime(700)
            moveTo(Offset(width.toFloat() / (month.lengthOfMonth() - 1), centerY), 100)
            up()
        }
        rule.onNodeWithContentDescription("支出 金额趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("${month.year}年${month.monthValue}月2日  ¥0.00", substring = false))
        chart.performScrollTo().performTouchInput { longClick(Offset(width.toFloat() - 1f, centerY)) }
        rule.onNodeWithContentDescription("支出 金额趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("${month.year}年${month.monthValue}月${month.lengthOfMonth()}日  ¥56.78", substring = false))
        screenshot("06-chart-last-point")
        rule.onNodeWithContentDescription("图表周期 年").performScrollTo().performClick()
        rule.onNodeWithContentDescription("支出 金额趋势 数据提示").assertDoesNotExist()
        rule.onNodeWithContentDescription("支出 金额趋势 可长按图表").performScrollTo().performTouchInput { longClick(Offset(width.toFloat() - 1f, centerY)) }
        rule.onNodeWithContentDescription("支出 金额趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("${month.year}年12月", substring = true))
        rule.onNodeWithContentDescription("切换图表收支类型").performScrollTo().performClick()
        rule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
        rule.onNodeWithContentDescription("支出 金额趋势 数据提示").assertDoesNotExist()
        rule.onNodeWithContentDescription("收入 金额趋势 可长按图表").performScrollTo().performTouchInput { longClick() }
        rule.onNodeWithContentDescription("收入 金额趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("¥0.00", substring = true))
    }

    @Test fun pieAndCategoryTrendSupportLongPress() {
        rule.onNodeWithContentDescription("图表").performClick()
        rule.onNodeWithText("分类占比", substring = false).performScrollTo().performClick()
        rule.onNodeWithContentDescription("分类占比 可长按图表").performScrollTo().performTouchInput { longClick(Offset(width.toFloat() - 2f, centerY)) }
        rule.onNodeWithContentDescription("分类占比 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("交互支出  ¥69.12  100.0%", substring = false))
        screenshot("07-pie-selection")
        rule.onNodeWithContentDescription("图表周期 年").performScrollTo().performClick()
        rule.onNodeWithContentDescription("分类占比 数据提示").assertDoesNotExist()
        rule.onNodeWithContentDescription("图表周期 月").performScrollTo().performClick()
        rule.onNodeWithContentDescription("分类占比 数据提示").assertDoesNotExist()
        rule.onNodeWithContentDescription("收支图表列表").performScrollToNode(hasContentDescription("查看分类账单 $category"))
        rule.onNodeWithContentDescription("查看分类账单 $category").performClick()
        rule.onNodeWithContentDescription("分类金额趋势 可长按图表").performScrollTo().performTouchInput { longClick(Offset(0f, centerY)) }
        rule.onNodeWithContentDescription("分类金额趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("¥12.34", substring = true))
    }
    @Test fun assetChartShowsFullDatesAndResetsAfterChangingPeriod() {
        rule.onNodeWithText("资产管家", substring = false).performClick()
        rule.onNodeWithContentDescription("资产页面 图表").performClick()
        rule.onNodeWithContentDescription("资产周期 月").performScrollTo().performClick()
        rule.onNodeWithContentDescription("资产历史趋势 可长按图表").performScrollTo().performTouchInput { longClick(Offset(0f, centerY)) }
        rule.onNodeWithContentDescription("资产历史趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("${month.year}年${month.monthValue}月1日  ¥0.00", substring = false))
        screenshot("08-asset-date-readout")
        rule.onNodeWithContentDescription("资产周期 年").performScrollTo().performClick()
        rule.onNodeWithContentDescription("资产历史趋势 数据提示").assertDoesNotExist()
        rule.onNodeWithContentDescription("资产历史趋势 可长按图表").performScrollTo().performTouchInput { longClick(Offset(width.toFloat() - 1f, centerY)) }
        rule.onNodeWithContentDescription("资产历史趋势 数据提示").performScrollTo().assertIsDisplayed().assert(hasText("${month.year}年12月  ¥0.00", substring = false))
    }

}
