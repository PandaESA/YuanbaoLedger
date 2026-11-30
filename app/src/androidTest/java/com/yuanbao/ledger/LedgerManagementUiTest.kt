package com.yuanbao.ledger

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.TransactionInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class LedgerManagementUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun longPressEditsLedgerAndRequiresConfirmationBeforeDeleting() {
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
        val bills = RoomTransactionRepository(db, db.transactionDao())
        val name = "账本操作验收 ${System.nanoTime()}"
        val replacementName = "$name 已修改"
        try {
            val original = runBlocking { checkNotNull(db.ledgerDao().getSelected()).id }
            val id = runBlocking { ledgers.createLedger(LedgerInput(name, "原备注", currencyCode = "HKD")) }
            try {
                runBlocking {
                    val expense = db.categoryDao().getForLedger(id, TransactionType.EXPENSE).first()
                    bills.addTransaction(TransactionInput(id, expense.id, expense.type, 1234, "保留至确认删除", LocalDate.now()))
                }
                compose.onNodeWithContentDescription("我的").performClick()
                compose.onNodeWithText("账本管理").performScrollTo().performClick()
                awaitText(name)
                openActions(name)
                compose.onNodeWithText("修改").performClick()
                compose.onNodeWithText("修改账本").assertIsDisplayed()
                awaitText("已有金额记录，币种不可修改")
                compose.onNodeWithText("币种 港币（HKD）").assertIsNotEnabled()
                compose.onNodeWithText("账本名称").performTextReplacement(replacementName)
                compose.onNodeWithText("备注（选填）").performTextReplacement("新备注")
                compose.onNodeWithText("保存").performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("修改账本").fetchSemanticsNodes().isEmpty() }
                awaitText(replacementName)
                runBlocking {
                    assertEquals("新备注", db.csvImportDao().ledger(id)?.note)
                    assertEquals(1234L, bills.getAllTransactions(id).single().amountInFen)
                }

                openDelete(replacementName)
                compose.onNodeWithText("取消").performClick()
                compose.onNodeWithText(replacementName).assertExists()
                assertNotNull(runBlocking { db.csvImportDao().ledger(id) })

                openDelete(replacementName)
                compose.onNodeWithText("确认删除").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText(replacementName).fetchSemanticsNodes().isEmpty()
                }
                assertNull(runBlocking { db.csvImportDao().ledger(id) })
                assertEquals(original, runBlocking { db.ledgerDao().getSelected()?.id })
            } finally {
                runBlocking {
                    if (db.csvImportDao().ledger(id) != null) ledgers.deleteLedger(id)
                }
            }
        } finally {
            db.close()
        }
    }

    private fun openActions(name: String) {
        compose.onNodeWithText(name).performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("修改").assertIsDisplayed()
        compose.onNodeWithText("删除").assertIsDisplayed()
    }

    private fun openDelete(name: String) {
        openActions(name)
        compose.onNodeWithText("删除").performClick()
        compose.onNodeWithText("删除账本").assertIsDisplayed()
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
