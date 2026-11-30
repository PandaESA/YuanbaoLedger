package com.yuanbao.ledger

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.domain.LEDGER_CURRENCIES
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LedgerCurrencyUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun selectsCurrenciesFromTheFullListAndRecordsWholeAndDecimalAmounts() {
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = System.nanoTime()
        val vietnam = "越南账本 $suffix"
        val hongKong = "香港账本 $suffix"
        val db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        try {
            val original = runBlocking { checkNotNull(db.ledgerDao().getSelected()).id }
            try {
                addAndSelect(vietnam, "越南盾（VND）", checkAllOptions = true)
                openExpenseKeypad()
                compose.onNodeWithText(".").assertDoesNotExist()
                compose.onNodeWithContentDescription("记账金额").assert(hasText("0"))
                enterAmount("120")
                compose.onNodeWithContentDescription("首页明细列表").performScrollToNode(hasText("−₫120"))
                compose.onNodeWithContentDescription("图表").performClick()
                awaitText("总支出：₫120")
                compose.onNodeWithContentDescription("明细").performClick()

                addAndSelect(hongKong, "港币（HKD）")
                openExpenseKeypad()
                compose.onNodeWithContentDescription("记账金额").assert(hasText("0.00"))
                enterAmount("12.34")
                compose.onNodeWithContentDescription("首页明细列表").performScrollToNode(hasText("−HK$12.34"))
                compose.onNodeWithText("−₫120").assertDoesNotExist()
                runBlocking {
                    val ledgers = db.ledgerDao().observeAll().first()
                    val vnd = ledgers.single { it.name == vietnam }
                    val hkd = ledgers.single { it.name == hongKong }
                    assertEquals("VND", vnd.currencyCode)
                    assertEquals("HKD", hkd.currencyCode)
                    assertEquals(12000L, db.transactionDao().getAllForLedger(vnd.id).single().amountInFen)
                    assertEquals(1234L, db.transactionDao().getAllForLedger(hkd.id).single().amountInFen)
                }
            } finally {
                runBlocking {
                    db.withTransaction {
                        db.ledgerDao().clearSelection()
                        db.ledgerDao().select(original)
                        val sqlite = db.openHelper.writableDatabase
                        db.ledgerDao().observeAll().first().filter { it.name in listOf(vietnam, hongKong) }.forEach { ledger ->
                            sqlite.execSQL("DELETE FROM transactions WHERE ledgerId = ?", arrayOf(ledger.id))
                            sqlite.execSQL("DELETE FROM ledgers WHERE id = ?", arrayOf(ledger.id))
                        }
                    }
                }
            }
        } finally {
            db.close()
        }
    }

    private fun addAndSelect(name: String, option: String, checkAllOptions: Boolean = false) {
        compose.onNodeWithContentDescription("切换账本").performClick()
        compose.onNodeWithText("添加账本").performClick()
        compose.onNodeWithText("币种 人民币（CNY）").performClick()
        if (checkAllOptions) {
            LEDGER_CURRENCIES.values.forEach { compose.onNodeWithText(it.label).assertExists() }
        }
        compose.onNodeWithText(option).performScrollTo().performClick()
        compose.onNodeWithText("币种 $option").assertIsDisplayed()
        compose.onNodeWithText("账本名称").performTextInput(name)
        compose.onNodeWithText("保存").performClick()
        awaitText(name)
        compose.onNodeWithText(name).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("添加账本").fetchSemanticsNodes().isEmpty() }
        awaitText(name)
    }

    private fun openExpenseKeypad() {
        compose.onNodeWithContentDescription("记账").performClick()
        compose.onNode(hasText("支出") and hasClickAction()).performClick()
        val category = hasText("餐饮") and hasAnyAncestor(hasContentDescription("记账类别列表"))
        compose.waitUntil(10_000) { compose.onAllNodes(category).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(category).performScrollTo().performClick()
    }

    private fun enterAmount(text: String) {
        text.forEach { compose.onNodeWithText(it.toString()).performScrollTo().performClick() }
        compose.onNodeWithContentDescription("记账金额")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text))
        compose.onNodeWithContentDescription("保存账单").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("记账金额").fetchSemanticsNodes().isEmpty() }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
