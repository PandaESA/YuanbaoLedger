package com.yuanbao.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.TransactionInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class TransactionMutationTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: RoomTransactionRepository
    private var ledger = 0L
    private var otherLedger = 0L
    private var expense = 0L
    private var income = 0L
    private val date = LocalDate.of(2026, 11, 15)

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        repo = RoomTransactionRepository(db, db.transactionDao())
        ledger = db.ledgerDao().insert(LedgerEntity(name = "本账本"))
        otherLedger = db.ledgerDao().insert(LedgerEntity(name = "其他账本"))
        expense = db.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "交通", type = TransactionType.EXPENSE, iconKey = "行", sortOrder = 1))
        income = db.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "工资", type = TransactionType.INCOME, iconKey = "薪", sortOrder = 1))
    }
    @After fun close() { db.close() }
    private fun input(category: Long = expense, type: TransactionType = TransactionType.EXPENSE,
                      amount: Long = 1234, note: String = "电单车充电", day: LocalDate = date, book: Long = ledger) =
        TransactionInput(book, category, type, amount, note, day)

    @Test fun updatePreservesIdentityAndCreationAndRefreshesAllAggregates() = runBlocking {
        val id = repo.addTransaction(input())
        val original = db.transactionDao().getOne(ledger, id)!!
        val nextDate = date.minusMonths(1)
        repo.updateTransaction(id, input(income, TransactionType.INCOME, 9223372036854775807L, " 修改备注 ", nextDate))
        val updated = db.transactionDao().getOne(ledger, id)!!
        assertEquals(original.id, updated.id)
        assertEquals(original.createdAt, updated.createdAt)
        assertTrue(updated.updatedAt >= original.updatedAt)
        assertEquals(1, repo.getAllTransactions(ledger).size)
        assertEquals("修改备注", repo.observeTransaction(ledger, id).first()!!.note)
        assertTrue(repo.observeTransactions(ledger, date.withDayOfMonth(1), date).first().isEmpty())
        val summary = repo.observeYearSummaries(ledger).first().single()
        assertEquals(Long.MAX_VALUE, summary.incomeInFen)
        assertEquals(0L, summary.expenseInFen)
        assertEquals(nextDate, repo.observeDayCounts(ledger, date).first().single().occurredAt)
        assertEquals(listOf("修改备注"), repo.observeMemoHistory(ledger, income).first())
    }

    @Test fun crossLedgerUpdateDeleteAndMismatchedCategoriesAreRejected() = runBlocking {
        val id = repo.addTransaction(input())
        assertNull(repo.observeTransaction(otherLedger, id).first())
        assertTrue(runCatching { repo.updateTransaction(id, input(book = otherLedger)) }.isFailure)
        assertTrue(runCatching { repo.deleteTransaction(otherLedger, id) }.isFailure)
        assertTrue(runCatching { repo.updateTransaction(id, input(income)) }.isFailure)
        assertTrue(runCatching { repo.updateTransaction(id, input(amount = 0)) }.isFailure)
        assertEquals(1234L, repo.observeTransaction(ledger, id).first()!!.amountInFen)
        assertTrue(repo.getAllTransactions(otherLedger).isEmpty())
    }

    @Test fun retainedDisabledCategoryCanBeEditedButCannotBeAssignedToAnotherBill() = runBlocking {
        val id = repo.addTransaction(input())
        db.categoryDao().setEnabled(ledger, TransactionType.EXPENSE, expense, false)
        repo.updateTransaction(id, input(amount = 4321, note = "保留停用类别"))
        assertEquals(4321L, repo.observeTransaction(ledger, id).first()!!.amountInFen)
        assertTrue(runCatching { repo.addTransaction(input()) }.isFailure)
        repo.deleteTransaction(ledger, id)
        assertNull(repo.observeTransaction(ledger, id).first())
        assertTrue(repo.observeYearSummaries(ledger).first().isEmpty())
        assertTrue(repo.observeDayCounts(ledger, date).first().isEmpty())
        assertTrue(repo.getAllTransactions(ledger).isEmpty())
    }

    @Test fun repeatedEditsKeepTenMemosInTheirCategoryAndLedger() = runBlocking {
        val id = repo.addTransaction(input(note = ""))
        repeat(12) { index ->
            repo.updateTransaction(id, input(note = "备注$index"))
            // Set distinct times without relying on wall-clock scheduling resolution.
            db.openHelper.writableDatabase.execSQL("UPDATE memo_history SET lastUsedAt = ? WHERE content = ?", arrayOf(index.toLong(), "备注$index"))
        }
        val history = repo.observeMemoHistory(ledger, expense).first()
        assertEquals(10, history.size)
        assertEquals("备注11", history.first())
        assertFalse(history.contains("备注0"))
        assertTrue(repo.observeMemoHistory(otherLedger, expense).first().isEmpty())
        assertTrue(repo.observeMemoHistory(ledger, income).first().isEmpty())
    }
}
