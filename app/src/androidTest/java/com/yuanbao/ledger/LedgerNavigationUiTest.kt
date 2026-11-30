package com.yuanbao.ledger

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.withTransaction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LedgerNavigationUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @org.junit.Before fun awaitStartup() {
        composeRule.waitUntil(15_000) { composeRule.activity.isStartupComplete }
    }

    @Test fun budgetPageOpensAsFullScreenAndReturnsToDetail() {
        composeRule.onNodeWithText("预算", substring = false).performClick()
        composeRule.onNodeWithText("剩余预算", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("明细", substring = false).assertIsDisplayed()
    }

    @Test fun detailMonthPickerSelectsPeriodAndDiscoverOpensThatBill() {
        val reportPeriod = "${java.time.Year.now().value - 1}年02月"
        composeRule.onNodeWithContentDescription("选择年月").performClick()
        composeRule.onNodeWithText("选择年月", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("‹ 上一年", substring = false).performClick()
        composeRule.onNodeWithText("2月", substring = false).performClick()
        composeRule.onNodeWithText("确定", substring = false).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("选择年月", substring = false).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithContentDescription("发现").performClick()
        composeRule.onNodeWithContentDescription("发现账单").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(reportPeriod, substring = false).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(reportPeriod, substring = false).assertIsDisplayed()
    }

    @Test fun annualBillPickerChangesYearWithoutKeyboardInput() {
        composeRule.onNodeWithText("账单", substring = false).performClick()
        composeRule.onNodeWithText("月账单", substring = false).performClick()
        val currentYear = java.time.Year.now().value
        composeRule.onNodeWithText("${currentYear}年 ▾", substring = false).performClick()
        composeRule.onNodeWithText("选择年份", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("‹ 上一年", substring = false).performClick()
        composeRule.onNodeWithText("确定", substring = false).performClick()
        composeRule.onNodeWithText("${currentYear - 1}年 ▾", substring = false).assertIsDisplayed()
    }

    @Test fun assetDeleteRequiresConfirmationAndCancelKeepsAsset() {
        val assetName = "测试资产-${System.currentTimeMillis()}"
        composeRule.onNodeWithText("资产管家", substring = false).performClick()
        composeRule.onNodeWithText("添加资产", substring = false).performClick()
        composeRule.onNodeWithContentDescription("选择账户类型 自定义资产").performScrollTo().performClick()
        composeRule.onNodeWithText("名称", substring = false).performTextInput(assetName)
        composeRule.onNodeWithText("金额", substring = false).performTextInput("100")
        composeRule.onNodeWithText("金额", substring = false).performImeAction()
        composeRule.onNodeWithText("保存", substring = false).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(assetName, substring = false).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(assetName, substring = false).performClick()
        composeRule.onNodeWithContentDescription("发起删除资产").performClick()
        composeRule.onNodeWithText("删除资产", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("取消", substring = false).performClick()
        composeRule.onNodeWithText("编辑资产", substring = false).assertIsDisplayed()

        composeRule.onNodeWithContentDescription("发起删除资产").performClick()
        composeRule.onNodeWithContentDescription("确认删除资产").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(assetName, substring = false).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun referenceCategoriesCanBeDisabledAndRestoredFromManager() {
        composeRule.onNodeWithContentDescription("我的").performClick()
        composeRule.onNodeWithText("设置", substring = false).performClick()
        composeRule.onNodeWithText("记账类别", substring = false).performClick()
        composeRule.onNodeWithText("餐饮", substring = false).assertIsDisplayed()

        composeRule.onNodeWithContentDescription("停用类别 餐饮").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("恢复类别 餐饮").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("恢复类别 餐饮").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("停用类别 餐饮").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("花呗还款", substring = false).assertExists()
    }

    @Test fun recordShowsEmptyStateWhenAllIncomeCategoriesAreDisabled() {
        val names = listOf("工资", "兼职", "理财", "礼金", "其它", "设置")
        val database = androidx.room.Room.databaseBuilder(
            androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(),
            com.yuanbao.ledger.data.local.AppDatabase::class.java, "yuanbao-ledger.db"
        ).build()
        val originalCategories = kotlinx.coroutines.runBlocking { database.categoryDao().getGlobalForType(com.yuanbao.ledger.data.local.TransactionType.INCOME) }
        val selectedLedger = kotlinx.coroutines.runBlocking { database.ledgerDao().getSelected()!!.id }
        try {
            composeRule.onNodeWithContentDescription("我的").performClick()
            composeRule.onNodeWithText("设置", substring = false).performClick()
            composeRule.onNodeWithText("记账类别", substring = false).performClick()
            composeRule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
            names.forEach { name ->
                composeRule.onNodeWithContentDescription("停用类别 $name").performScrollTo().performClick()
            }
            composeRule.onNodeWithContentDescription("返回").performClick()
            composeRule.onNodeWithContentDescription("返回我的").performClick()
            composeRule.onNodeWithContentDescription("记账").performClick()
            composeRule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText("暂无可用类别，请到类别设置恢复或添加类别。", substring = false).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("取消", substring = false).performClick()
            composeRule.onNodeWithContentDescription("我的").performClick()
            composeRule.onNodeWithText("设置", substring = false).performClick()
            composeRule.onNodeWithText("记账类别", substring = false).performClick()
            composeRule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
            // Switching type intentionally clears the old list while Room loads
            // the requested type; Compose idleness does not wait for that Flow.
            composeRule.waitUntil(timeoutMillis = 5_000) {
                names.all { name -> composeRule.onAllNodesWithContentDescription("恢复类别 $name").fetchSemanticsNodes().isNotEmpty() }
            }
            names.forEach { name ->
                composeRule.onNodeWithContentDescription("恢复类别 $name").performScrollTo().performClick()
                composeRule.waitUntil(timeoutMillis = 5_000) {
                    composeRule.onAllNodesWithContentDescription("停用类别 $name").fetchSemanticsNodes().isNotEmpty()
                }
            }
            composeRule.onNode(hasText("支出", substring = false) and hasClickAction()).performClick()
        } finally {
            try { kotlinx.coroutines.runBlocking { database.withTransaction {
                originalCategories.forEach { category -> database.categoryDao().setEnabled(selectedLedger, category.type, category.id, category.isEnabled) }
            } } } finally { database.close() }
        }
    }

    @Test fun incomeRecordKeepsSelectedDateAndMemoAndOffersMemoHistory() {
        val memo = "工资备注-${System.currentTimeMillis()}"
        val date = java.time.LocalDate.now().withDayOfMonth(1)
        fun assertSavedMemoVisible() {
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithContentDescription("保存备注").fetchSemanticsNodes().isEmpty() }
            val memoAction = composeRule.onNodeWithContentDescription("编辑记账备注").assert(hasText(memo, substring = false))
            memoAction.performScrollTo()
            composeRule.waitUntil(5_000) { runCatching { memoAction.assertIsDisplayed(); true }.getOrDefault(false) }
        }
        composeRule.onNodeWithContentDescription("记账").performClick()
        composeRule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("工资", substring = false) and hasClickAction() and hasAnyAncestor(hasContentDescription("记账类别列表"))).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("工资", substring = false) and hasClickAction() and hasAnyAncestor(hasContentDescription("记账类别列表"))).performClick()
        listOf("1", "2", ".", "3", "4").forEach { composeRule.onNodeWithText(it, substring = false).performClick() }
        composeRule.onNodeWithText("点击填写备注", substring = false).performClick()
        composeRule.onNodeWithText("填写备注（选填）", substring = false).performTextInput(memo)
        composeRule.onNodeWithContentDescription("保存备注").performClick()
        assertSavedMemoVisible()

        composeRule.onNodeWithContentDescription("选择记账日期").performClick()
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.widget.DatePicker::class.java))
            .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
            .perform(object : androidx.test.espresso.ViewAction {
                override fun getConstraints(): org.hamcrest.Matcher<android.view.View> = androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.widget.DatePicker::class.java)
                override fun getDescription() = "Select the first day of the current month"
                override fun perform(uiController: androidx.test.espresso.UiController, view: android.view.View) {
                    (view as android.widget.DatePicker).updateDate(date.year, date.monthValue - 1, date.dayOfMonth)
                    uiController.loopMainThreadUntilIdle()
                }
            })
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(android.R.string.ok))
            .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
            .perform(androidx.test.espresso.action.ViewActions.click())
        composeRule.onNodeWithText("完成", substring = false).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("选择记账日期").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(memo, substring = false))
        composeRule.onNodeWithText(memo, substring = false).assertIsDisplayed()
        composeRule.onAllNodesWithText("+¥12.34", substring = false)[0].assertIsDisplayed()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(date.format(java.time.format.DateTimeFormatter.ofPattern("MM月dd日")), substring = true))
        composeRule.onNodeWithText(date.format(java.time.format.DateTimeFormatter.ofPattern("MM月dd日")), substring = true).assertIsDisplayed()

        composeRule.onNodeWithContentDescription("记账").performClick()
        composeRule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
        composeRule.onNode(hasText("工资", substring = false) and hasClickAction() and hasAnyAncestor(hasContentDescription("记账类别列表"))).performClick()
        composeRule.onNodeWithText("点击填写备注", substring = false).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText(memo, substring = false) and hasClickAction() and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText(memo, substring = false) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        composeRule.onNodeWithContentDescription("保存备注").performClick()
        assertSavedMemoVisible()
        composeRule.onNode(hasText("支出", substring = false) and hasClickAction()).performClick()
        composeRule.onNodeWithText("取消", substring = false).performClick()
    }

    @Test fun changingBudgetPeriodClearsUnsavedDraft() {
        composeRule.onNodeWithText("预算", substring = false).performClick()
        composeRule.onNode(hasClickAction() and (hasText("设置", substring = false) or hasText("编辑", substring = false))).performClick()
        composeRule.onNodeWithText("月总预算", substring = false).performTextClearance()
        composeRule.onNodeWithText("月总预算", substring = false).performTextInput("800")
        composeRule.onNodeWithContentDescription("上一个预算周期").performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("800", substring = false).fetchSemanticsNodes().isEmpty() }
        composeRule.onNodeWithContentDescription("下一个预算周期").performClick()
        composeRule.onNodeWithContentDescription("返回").performClick()
    }

    @Test fun yearAndMonthReportsOpenLargeMonthTailAndIncomeComparison() {
        val month = java.time.YearMonth.now()
        val tailNote = "月账单尾部-${System.currentTimeMillis()}"
        val database = androidx.room.Room.databaseBuilder(
            androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(),
            com.yuanbao.ledger.data.local.AppDatabase::class.java, "yuanbao-ledger.db"
        ).build()
        try {
            kotlinx.coroutines.runBlocking {
                com.yuanbao.ledger.data.repository.RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
                val ledger = database.ledgerDao().getSelected()!!.id
                val categories = database.categoryDao().getGlobalForType(com.yuanbao.ledger.data.local.TransactionType.EXPENSE).take(8)
                val incomeCategory = database.categoryDao().getGlobalForType(com.yuanbao.ledger.data.local.TransactionType.INCOME).first().id
                database.withTransaction {
                    repeat(300) { index ->
                        database.transactionDao().insert(com.yuanbao.ledger.data.local.TransactionEntity(
                            ledgerId = ledger, categoryId = categories[index % categories.size].id, type = com.yuanbao.ledger.data.local.TransactionType.EXPENSE,
                            amountInFen = 100, note = if (index == 0) tailNote else "测试账单 $index", occurredAt = month.atDay(1), createdAt = index.toLong()
                        ))
                    }
                    database.transactionDao().insert(com.yuanbao.ledger.data.local.TransactionEntity(
                        ledgerId = ledger, categoryId = incomeCategory, type = com.yuanbao.ledger.data.local.TransactionType.INCOME,
                        amountInFen = 321, occurredAt = month.atDay(1)
                    ))
                }
            }
        } finally { database.close() }
        composeRule.onNodeWithText("账单", substring = false).performClick()
        composeRule.onNodeWithText("总结余", substring = false).assertIsDisplayed()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithContentDescription("查看${month.year}年各月账单").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithContentDescription("查看${month.year}年各月账单").performClick()
        composeRule.onNodeWithContentDescription("查看${month.year}年${month.monthValue}月账单").performClick()
        org.junit.Assert.assertTrue(composeRule.onAllNodesWithText(tailNote, substring = false).fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithContentDescription("单月报告列表").performScrollToNode(hasText("其他类别", substring = false))
        composeRule.onNodeWithText("其他类别", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("单月报告列表").performScrollToNode(hasText("单日支出最高", substring = false))
        composeRule.onNodeWithText("单日支出最高", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("单月报告列表").performScrollToNode(hasText("${month.monthValue}月对比${month.minusMonths(1).monthValue}月变化前三类", substring = false))
        composeRule.onNodeWithText("${month.monthValue}月对比${month.minusMonths(1).monthValue}月变化前三类", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("单月报告列表").performScrollToNode(hasText("月收入对比", substring = false))
        composeRule.onNodeWithText("月收入对比", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("单月报告列表").performScrollToNode(hasText("记账成就", substring = false))
        composeRule.onNodeWithText("记账成就", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("单月报告列表").performScrollToNode(hasText(tailNote, substring = false))
        composeRule.onNodeWithText(tailNote, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("返回月账单", substring = false).performClick()
        composeRule.onNodeWithText("月份", substring = false).assertIsDisplayed()
    }
}
