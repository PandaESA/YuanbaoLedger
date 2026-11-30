package com.yuanbao.ledger

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.BudgetOverview
import com.yuanbao.ledger.domain.BudgetState
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.TransactionInput
import java.time.Year
import java.time.YearMonth
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetOverviewDataTest {
    @Test
    fun monthStaysSubscribedThroughCrossYearEditAndCategoryAndBudgetChanges() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val month = YearMonth.of(2024, 12)
            val nextMonth = month.plusMonths(1)
            val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
            val ledger = ledgers.createLedger(LedgerInput("预算测试"))
            val otherLedger = ledgers.createLedger(LedgerInput("其他账本"))
            val categories = db.categoryDao()
            val first = categories.insert(CategoryEntity(ledgerId = ledger, name = "同名", iconKey = "餐", type = TransactionType.EXPENSE, sortOrder = 1))
            val second = categories.insert(CategoryEntity(ledgerId = ledger, name = "同名", iconKey = "餐", type = TransactionType.EXPENSE, sortOrder = 2))
            val unbudgeted = categories.insert(CategoryEntity(ledgerId = ledger, name = "无分类额度", iconKey = "餐", type = TransactionType.EXPENSE, sortOrder = 3))
            val otherCategory = categories.insert(CategoryEntity(ledgerId = otherLedger, name = "其他账本支出", iconKey = "餐", type = TransactionType.EXPENSE, sortOrder = 1))
            val transactions = RoomTransactionRepository(db, db.transactionDao())
            val budgets = RoomBudgetRepository(db)
            budgets.setCategoryBudget(ledger, month, first, 5_000)
            budgets.setCategoryBudget(ledger, month, second, 6_000)
            budgets.setAnnualBudget(ledger, Year.of(nextMonth.year), 8_000)
            val large = 3_000_000_000_000_000_123L
            val initial = TransactionInput(ledger, first, TransactionType.EXPENSE, large, "", month.atEndOfMonth())
            val moved = transactions.addTransaction(initial)
            val deleted = transactions.addTransaction(initial.copy(amountInFen = large + 1))
            transactions.addTransaction(initial.copy(categoryId = unbudgeted, amountInFen = 321))
            transactions.addTransaction(initial.copy(ledgerId = otherLedger, categoryId = otherCategory, amountInFen = 789))

            val states = Channel<BudgetOverview>(Channel.UNLIMITED)
            val observer = launch { budgets.observeOverview(ledger, month, annual = false).collect { states.send(it) } }
            suspend fun next() = withTimeout(10_000) { states.receive() }
            try {
                val started = next()
                assertEquals(BudgetState(null, large * 2 + 322), started.total)
                assertEquals(listOf(first to large * 2 + 1, second to 0L), started.categoryBudgets.map { it.categoryId to it.spentInFen })

                transactions.updateTransaction(moved, initial.copy(amountInFen = 1_234, occurredAt = nextMonth.atDay(1)))
                assertEquals(BudgetState(null, large + 322), next().total)
                transactions.deleteTransaction(ledger, deleted)
                assertEquals(BudgetState(null, 321L), next().total)

                budgets.setMonthlyBudget(ledger, month, 300)
                assertEquals(BudgetState(300L, 321L), next().total)
                categories.setEnabled(ledger, TransactionType.EXPENSE, first, false)
                val disabled = next()
                assertEquals(BudgetState(300L, 321L), disabled.total)
                assertEquals(listOf(second), disabled.categoryBudgets.map { it.categoryId })
                assertFalse(disabled.availableCategories.any { it.id == first })
                categories.setEnabled(ledger, TransactionType.EXPENSE, first, true)
                assertTrue(next().categoryBudgets.any { it.categoryId == first && it.spentInFen == 0L })

                val newYear = budgets.observeOverview(ledger, nextMonth, annual = true).first()
                assertEquals(BudgetState(8_000L, 1_234L), newYear.total)
                assertTrue(newYear.categoryBudgets.isEmpty())
                assertEquals(BudgetState(null, 789L), budgets.observeOverview(otherLedger, month, annual = false).first().total)
            } finally {
                observer.cancelAndJoin()
            }
        } finally {
            db.close()
        }
    }
}
