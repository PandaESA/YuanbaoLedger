package com.yuanbao.ledger

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class ChartAssetUiTest {
    @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()
    @org.junit.Before fun awaitStartup() {
        composeRule.waitUntil(15_000) { composeRule.activity.isStartupComplete }
    }
    private val seededCategoryIds = mutableListOf<Long>()

    @After fun removeChartFixtures() {
        if (seededCategoryIds.isEmpty()) return
        val database = Room.databaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java, "yuanbao-ledger.db").build()
        try { runBlocking { database.withTransaction {
            seededCategoryIds.forEach { id ->
                database.openHelper.writableDatabase.execSQL("DELETE FROM transactions WHERE categoryId = ?", arrayOf(id))
                database.openHelper.writableDatabase.execSQL("DELETE FROM categories WHERE id = ?", arrayOf(id))
            }
        } } } finally { database.close() }
    }

    @Test fun duplicateNamedCategoriesHaveSeparateRankingsAndDrilldown() {
        val database = Room.databaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java, "yuanbao-ledger.db").build()
        var first = 0L
        var second = 0L
        var income = 0L
        try { runBlocking {
            RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
            val ledger = database.ledgerDao().getSelected()!!.id
            database.withTransaction {
                first = database.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "同名图表分类", type = TransactionType.EXPENSE, iconKey = "餐", sortOrder = 100, isCustom = true))
                seededCategoryIds += first
                second = database.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "同名图表分类", type = TransactionType.EXPENSE, iconKey = "行", sortOrder = 101, isCustom = true))
                seededCategoryIds += second
                income = database.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "图表收入", type = TransactionType.INCOME, iconKey = "薪", sortOrder = 100, isCustom = true))
                seededCategoryIds += income
                listOf(Triple(first, 123L, "第一类别账单"), Triple(second, 456L, "第二类别账单"), Triple(income, 999L, "收入测试账单")).forEach { (category, amount, note) ->
                    database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = category, type = if (category == income) TransactionType.INCOME else TransactionType.EXPENSE, amountInFen = amount, note = note, occurredAt = LocalDate.now().withDayOfMonth(1)))
                }
            }
        } } finally { database.close() }
        composeRule.onNodeWithContentDescription("图表").performClick()
        composeRule.onNodeWithContentDescription("上一个图表周期").performClick()
        composeRule.onNodeWithContentDescription("下一个图表周期").performClick()
        val list = composeRule.onNodeWithContentDescription("收支图表列表")
        list.performScrollToNode(hasContentDescription("查看分类账单 $first"))
        composeRule.onNodeWithContentDescription("查看分类账单 $first").assertIsDisplayed()
        list.performScrollToNode(hasContentDescription("查看分类账单 $second"))
        composeRule.onNodeWithContentDescription("查看分类账单 $second").performClick()
        composeRule.onNodeWithText("总支出 ¥4.56", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("分类金额趋势 可长按图表")
            .performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        val today = LocalDate.now()
        composeRule.onNodeWithText("${today.year}年${today.monthValue}月1日：¥4.56").assertIsDisplayed()
        composeRule.onNodeWithText("${today.year}年${today.monthValue}月2日：¥0.00").assertIsDisplayed()
        composeRule.onNodeWithText("关闭图表数据").performClick()
        composeRule.onNodeWithContentDescription("分类账单列表").performScrollToNode(hasText("第二类别账单"))
        composeRule.onNodeWithText("第二类别账单", substring = false).assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("第一类别账单", substring = false).fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("返回图表", substring = false).performClick()
        list.performScrollToIndex(0)
        composeRule.onNodeWithContentDescription("图表周期 年").performClick()
        composeRule.onNodeWithContentDescription("图表周期 年").assertIsSelected()
        composeRule.onNodeWithContentDescription("上一个图表周期").performClick()
        composeRule.onNodeWithText("${LocalDate.now().year - 1}年", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("下一个图表周期").performClick()
        composeRule.onNodeWithContentDescription("切换图表收支类型").performClick()
        composeRule.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
        list.performScrollToNode(hasContentDescription("查看分类账单 $income"))
        composeRule.onNodeWithContentDescription("查看分类账单 $income").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithContentDescription("查看分类账单 $second").fetchSemanticsNodes().isEmpty())
        list.performScrollToIndex(0)
        composeRule.onNodeWithContentDescription("图表周期 周").performClick()
        composeRule.onNodeWithContentDescription("上一个图表周期").performClick()
        composeRule.onNodeWithContentDescription("下一个图表周期").performClick()
    }

    @Test fun accountChoicesValidatePrecisionAndDisplayNegativeNetWorth() {
        val suffix = System.currentTimeMillis()
        val debtName = "信用账户-$suffix"
        val cashName = "现金账户-$suffix"
        composeRule.onNodeWithText("资产管家", substring = false).performClick()
        composeRule.onNodeWithText("添加资产", substring = false).performClick()
        composeRule.onNodeWithText("添加账户", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("选择账户类型 信用卡").performClick()
        composeRule.onNodeWithContentDescription("账户属性 负债").assertIsSelected()
        composeRule.onNodeWithText("名称", substring = false).performTextClearance()
        composeRule.onNodeWithText("名称", substring = false).performTextInput(debtName)
        composeRule.onNodeWithText("金额", substring = false).performTextInput("250.001")
        hideKeyboard()
        composeRule.onNodeWithText("保存", substring = false).performClick()
        composeRule.onNodeWithText("请输入非负金额，最多两位小数", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("金额", substring = false).performTextClearance()
        composeRule.onNodeWithText("金额", substring = false).performTextInput("250.00")
        hideKeyboard()
        composeRule.onNodeWithText("保存", substring = false).performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText(debtName, substring = false).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithContentDescription("账户分组 CREDIT_CARD").assertExists()
        composeRule.onNodeWithContentDescription("资产页面列表").performScrollToNode(hasText("添加资产", substring = false))
        composeRule.onNodeWithText("添加资产", substring = false).performClick()
        composeRule.onNodeWithContentDescription("选择账户类型 现金").performClick()
        composeRule.onNodeWithContentDescription("账户属性 资产").assertIsSelected()
        composeRule.onNodeWithText("名称", substring = false).performTextClearance()
        composeRule.onNodeWithText("名称", substring = false).performTextInput(cashName)
        composeRule.onNodeWithText("金额", substring = false).performTextInput("100")
        hideKeyboard()
        composeRule.onNodeWithText("保存", substring = false).performClick()
        composeRule.onNodeWithContentDescription("资产页面 图表").performClick()
        composeRule.onNodeWithContentDescription("资产指标 净资产").performClick()
        composeRule.onNodeWithText("净资产走势图", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("资产页面列表").performScrollToNode(hasText("资产负债率", substring = false))
        composeRule.onNodeWithText("250.0%", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("净资产金额").assert(hasText("¥-150.00", substring = false)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("资产页面列表").performScrollToIndex(0)
        composeRule.onNodeWithContentDescription("资产周期 月").performClick()
        composeRule.onNodeWithContentDescription("上一个资产周期").performClick()
        composeRule.onNodeWithContentDescription("下一个资产周期").performClick()
        composeRule.onNodeWithContentDescription("资产周期 周").performClick()
        composeRule.onNodeWithContentDescription("上一个资产周期").performClick()
        composeRule.onNodeWithContentDescription("下一个资产周期").performClick()
        composeRule.onNodeWithContentDescription("资产页面 资产").performClick()
        listOf(cashName, debtName).forEach { name ->
            composeRule.onNodeWithContentDescription("资产页面列表").performScrollToNode(hasText(name, substring = false))
            composeRule.onNodeWithText(name, substring = false).performClick()
            composeRule.onNodeWithContentDescription("发起删除资产").performClick()
            composeRule.onNodeWithContentDescription("确认删除资产").performClick()
        }
        composeRule.onNodeWithContentDescription("资产页面 图表").performClick()
        composeRule.onNodeWithContentDescription("资产页面列表").performScrollToNode(hasText("资产负债率", substring = false))
        composeRule.onNodeWithText("不适用", substring = false).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("净资产金额").assert(hasText("¥0.00", substring = false)).assertIsDisplayed()
    }

    private fun hideKeyboard() {
        composeRule.onNodeWithText("金额", substring = false).performImeAction()
    }
}
