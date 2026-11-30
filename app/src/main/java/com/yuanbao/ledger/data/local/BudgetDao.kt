package com.yuanbao.ledger.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

internal const val BUDGET_EXPENSE_TOTALS_SQL = """SELECT categoryId,
    SUM(amountInFen / $AMOUNT_SUM_WORD) AS high, SUM(amountInFen % $AMOUNT_SUM_WORD) AS low
    FROM transactions WHERE ledgerId = :ledgerId AND type = 'EXPENSE' AND occurredAt BETWEEN :start AND :end
    GROUP BY categoryId"""

data class BudgetCategorySpending(val categoryId: Long, val high: Long, val low: Long) {
    val amountInFen: Long get() = high * AMOUNT_SUM_WORD + low
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE ledgerId = :ledgerId AND month = :periodKey ORDER BY categoryId, rowid")
    suspend fun readPeriodLimits(ledgerId: Long, periodKey: String): List<BudgetEntity>

    @Query(BUDGET_EXPENSE_TOTALS_SQL)
    suspend fun readExpenseTotals(ledgerId: Long, start: LocalDate, end: LocalDate): List<BudgetCategorySpending>

    @Query("SELECT * FROM budgets WHERE ledgerId = :ledgerId AND month = :month AND categoryId IS NULL LIMIT 1")
    fun observeMonthlyBudget(ledgerId: Long, month: String): Flow<BudgetEntity?>

    @Query("SELECT * FROM budgets WHERE ledgerId = :ledgerId AND month = :month AND categoryId IS NOT NULL ORDER BY categoryId")
    fun observeCategoryBudgets(ledgerId: Long, month: String): Flow<List<BudgetEntity>>

    @Query("SELECT amountInFen FROM budgets WHERE id = :id")
    suspend fun getAmount(id: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity)
}
