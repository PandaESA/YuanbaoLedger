package com.yuanbao.ledger.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

private const val LEDGER_HAS_AMOUNTS = """SELECT
    EXISTS(SELECT 1 FROM transactions WHERE ledgerId = :ledgerId) OR
    EXISTS(SELECT 1 FROM budgets WHERE ledgerId = :ledgerId) OR
    EXISTS(SELECT 1 FROM assets WHERE ledgerId = :ledgerId) OR
    EXISTS(SELECT 1 FROM asset_snapshots WHERE ledgerId = :ledgerId)"""

@Dao
interface LedgerDao {
    @Query("SELECT * FROM ledgers WHERE isSelected = 1 LIMIT 1")
    fun observeSelected(): Flow<LedgerEntity?>

    @Query("SELECT * FROM ledgers WHERE isSelected = 1 LIMIT 1")
    suspend fun getSelected(): LedgerEntity?

    @Query("SELECT currencyCode FROM ledgers WHERE id = :ledgerId")
    suspend fun getCurrencyCode(ledgerId: Long): String?

    @Query("SELECT id FROM ledgers ORDER BY createdAt ASC, id ASC LIMIT 1")
    suspend fun firstLedgerId(): Long?

    @Query("SELECT * FROM ledgers ORDER BY isSelected DESC, createdAt ASC, id ASC")
    fun observeAll(): Flow<List<LedgerEntity>>

    @Query(LEDGER_HAS_AMOUNTS)
    fun observeHasAmounts(ledgerId: Long): Flow<Boolean>

    @Query(LEDGER_HAS_AMOUNTS)
    suspend fun hasAmounts(ledgerId: Long): Boolean

    @Insert suspend fun insert(ledger: LedgerEntity): Long

    @Query("UPDATE ledgers SET name = :name, note = :note, coverColor = :coverColor, currencyCode = :currencyCode WHERE id = :ledgerId")
    suspend fun updateDetails(ledgerId: Long, name: String, note: String, coverColor: Long, currencyCode: String)

    @Query("DELETE FROM ledgers WHERE id = :ledgerId") suspend fun delete(ledgerId: Long): Int
    @Query("UPDATE ledgers SET isSelected = 0") suspend fun clearSelection()
    @Query("UPDATE ledgers SET isSelected = 1 WHERE id = :ledgerId") suspend fun select(ledgerId: Long)
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE type = :type AND isEnabled = 1 AND (ledgerId IS NULL OR ledgerId = :ledgerId) ORDER BY sortOrder")
    fun observeForLedger(ledgerId: Long, type: TransactionType): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE type = :type AND (ledgerId IS NULL OR ledgerId = :ledgerId) ORDER BY sortOrder")
    fun observeManagedForLedger(ledgerId: Long, type: TransactionType): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE type = :type AND ledgerId IS NULL ORDER BY sortOrder")
    suspend fun getGlobalForType(type: TransactionType): List<CategoryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAll(categories: List<CategoryEntity>)

    @Insert suspend fun insert(category: CategoryEntity): Long

    @Query("SELECT COALESCE(MAX(sortOrder), 0) + 1 FROM categories WHERE type = :type AND (ledgerId IS NULL OR ledgerId = :ledgerId)")
    suspend fun nextSortOrder(ledgerId: Long, type: TransactionType): Int

    @Query("SELECT * FROM categories WHERE type = :type AND isEnabled = 1 AND (ledgerId IS NULL OR ledgerId = :ledgerId) ORDER BY sortOrder")
    suspend fun getForLedger(ledgerId: Long, type: TransactionType): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE type = :type AND (ledgerId IS NULL OR ledgerId = :ledgerId) ORDER BY sortOrder")
    suspend fun getManagedForLedger(ledgerId: Long, type: TransactionType): List<CategoryEntity>

    @Query("UPDATE categories SET isEnabled = :enabled WHERE id = :categoryId AND type = :type AND (ledgerId IS NULL OR ledgerId = :ledgerId)")
    suspend fun setEnabled(ledgerId: Long, type: TransactionType, categoryId: Long, enabled: Boolean): Int

    @Query("UPDATE categories SET sortOrder = :sortOrder WHERE id = :categoryId")
    suspend fun updateSortOrder(categoryId: Long, sortOrder: Int)
}

data class TransactionRow(
    val id: Long, val categoryId: Long, val type: TransactionType, val amountInFen: Long,
    val note: String, val occurredAt: java.time.LocalDate,
    val categoryName: String, val iconKey: String
)

private const val TRANSACTION_DETAILS = """SELECT t.id, t.categoryId, t.type, t.amountInFen, t.note, t.occurredAt, c.name AS categoryName, c.iconKey
    FROM transactions t INNER JOIN categories c ON c.id = t.categoryId WHERE t.ledgerId = :ledgerId"""
// Break timestamp ties by ascending row ID, matching the former ledger-index scan order.
private const val TRANSACTION_ORDER = " ORDER BY t.occurredAt DESC, t.createdAt DESC, t.id ASC"
internal const val ALL_TRANSACTIONS_SQL = TRANSACTION_DETAILS + TRANSACTION_ORDER
internal const val TRANSACTIONS_IN_RANGE_SQL =
    TRANSACTION_DETAILS + " AND t.occurredAt BETWEEN :start AND :end" + TRANSACTION_ORDER
internal const val YEAR_SUMMARIES_SQL = """SELECT CAST(substr(occurredAt, 1, 4) AS INTEGER) AS year,
    COALESCE(SUM(CASE WHEN type = 'INCOME' THEN amountInFen ELSE 0 END), 0) AS incomeInFen,
    COALESCE(SUM(CASE WHEN type = 'EXPENSE' THEN amountInFen ELSE 0 END), 0) AS expenseInFen
    FROM transactions WHERE ledgerId = :ledgerId
    GROUP BY substr(occurredAt, 1, 4) ORDER BY year DESC"""
internal const val MONTH_SUMMARIES_SQL = """SELECT substr(occurredAt, 1, length(occurredAt) - 3) AS monthKey,
    SUM(CASE WHEN type = 'INCOME' THEN amountInFen ELSE 0 END) AS incomeInFen,
    SUM(CASE WHEN type = 'EXPENSE' THEN amountInFen ELSE 0 END) AS expenseInFen
    FROM transactions WHERE ledgerId = :ledgerId AND occurredAt BETWEEN :start AND :end
    GROUP BY monthKey ORDER BY monthKey DESC"""
internal const val REPORT_EXPENSE_CATEGORIES_SQL = """SELECT t.categoryId, c.name, c.iconKey, SUM(t.amountInFen) AS amountInFen
    FROM transactions t INNER JOIN categories c ON c.id = t.categoryId
    WHERE t.ledgerId = :ledgerId AND t.type = 'EXPENSE' AND t.occurredAt BETWEEN :start AND :end
    GROUP BY t.categoryId, c.name, c.iconKey"""
internal const val REPORT_DAY_COUNTS_SQL = """SELECT occurredAt, COUNT(*) AS transactionCount
    FROM transactions WHERE ledgerId = :ledgerId AND occurredAt <= :end
    GROUP BY occurredAt ORDER BY occurredAt DESC"""

// Sum the two parts separately to preserve exact Long arithmetic even when a day's total exceeds Long.MAX_VALUE.
private const val DETAIL_DAY_TOTALS_SQL = """SELECT occurredAt, type, COUNT(*) AS billCount,
    SUM(amountInFen / $AMOUNT_SUM_WORD) AS high, SUM(amountInFen % $AMOUNT_SUM_WORD) AS low
    FROM transactions WHERE ledgerId = :ledgerId AND occurredAt BETWEEN :start AND :end
    GROUP BY occurredAt, type ORDER BY occurredAt DESC"""

data class DetailDayTypeTotal(
    val occurredAt: java.time.LocalDate, val type: TransactionType, val billCount: Int, val high: Long, val low: Long
) {
    val amountInFen: Long get() = high * AMOUNT_SUM_WORD + low
}

@Dao
interface TransactionDao {
    @Query("""SELECT t.id, t.categoryId, t.type, t.amountInFen, t.note, t.occurredAt, c.name AS categoryName, c.iconKey
        FROM transactions t INNER JOIN categories c ON c.id = t.categoryId
        WHERE t.ledgerId = :ledgerId AND t.id = :transactionId""")
    fun observeOne(ledgerId: Long, transactionId: Long): Flow<TransactionRow?>

    @Query("SELECT * FROM transactions WHERE ledgerId = :ledgerId AND id = :transactionId")
    suspend fun getOne(ledgerId: Long, transactionId: Long): TransactionEntity?

    @Query("""UPDATE transactions SET categoryId = :categoryId, type = :type, amountInFen = :amountInFen,
        note = :note, occurredAt = :date, updatedAt = :updatedAt
        WHERE ledgerId = :ledgerId AND id = :transactionId""")
    suspend fun update(ledgerId: Long, transactionId: Long, categoryId: Long, type: TransactionType,
                       amountInFen: Long, note: String, date: java.time.LocalDate, updatedAt: Long): Int

    @Query("DELETE FROM transactions WHERE ledgerId = :ledgerId AND id = :transactionId")
    suspend fun delete(ledgerId: Long, transactionId: Long): Int

    @Query("DELETE FROM transactions WHERE ledgerId = :ledgerId")
    suspend fun deleteForLedger(ledgerId: Long)

    @Query(REPORT_DAY_COUNTS_SQL)
    fun observeDayCounts(ledgerId: Long, end: java.time.LocalDate): Flow<List<com.yuanbao.ledger.domain.TransactionDayCount>>

    @Query(YEAR_SUMMARIES_SQL)
    fun observeYearSummaries(ledgerId: Long): Flow<List<com.yuanbao.ledger.domain.YearBillSummary>>

    @Query(TRANSACTIONS_IN_RANGE_SQL)
    fun observeInRange(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): Flow<List<TransactionRow>>

    @Query(DETAIL_DAY_TOTALS_SQL)
    fun observeDetailDays(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): Flow<List<DetailDayTypeTotal>>

    @Query(DETAIL_DAY_TOTALS_SQL)
    suspend fun readDetailDays(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): List<DetailDayTypeTotal>

    @Query(CHART_RANKING_SQL)
    suspend fun readChartRanking(
        ledgerId: Long, type: TransactionType, start: java.time.LocalDate, end: java.time.LocalDate
    ): List<ChartCategoryTotal>

    @RawQuery
    suspend fun readChartBuckets(query: SupportSQLiteQuery): List<ChartBucketTotal>

    @Query(MONTH_SUMMARIES_SQL)
    fun observeMonthSummaries(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): Flow<List<com.yuanbao.ledger.domain.MonthBillSummary>>

    @Query(MONTH_SUMMARIES_SQL)
    suspend fun readMonthSummaries(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): List<com.yuanbao.ledger.domain.MonthBillSummary>

    @Query(TRANSACTIONS_IN_RANGE_SQL)
    suspend fun readReportRows(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): List<TransactionRow>

    @Query("""SELECT t.type, t.categoryId, c.name, c.iconKey, SUM(t.amountInFen) AS amountInFen, COUNT(*) AS billCount
        FROM transactions t JOIN categories c ON c.id = t.categoryId
        WHERE t.ledgerId = :ledgerId AND t.occurredAt BETWEEN :start AND :end
        GROUP BY t.type, t.categoryId, c.name, c.iconKey ORDER BY amountInFen DESC, t.categoryId ASC""")
    suspend fun readReportCategories(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): List<ReportCategoryRow>

    @Query("""SELECT occurredAt, SUM(amountInFen) AS amountInFen FROM transactions
        WHERE ledgerId = :ledgerId AND occurredAt BETWEEN :start AND :end AND type = 'EXPENSE'
        GROUP BY occurredAt ORDER BY occurredAt ASC""")
    suspend fun readReportExpenseDays(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): List<ReportExpenseDay>

    @Query(REPORT_DETAIL_COLUMNS + REPORT_DETAIL_FROM + """:ledgerId AND t.occurredAt BETWEEN :start AND :end AND t.type = 'EXPENSE'
        ORDER BY t.amountInFen DESC, t.occurredAt DESC, t.createdAt DESC, t.id ASC LIMIT 3""")
    suspend fun readReportTopExpenses(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): List<TransactionRow>

    @Query("""SELECT occurredAt, createdAt, id FROM transactions
        WHERE ledgerId = :ledgerId AND occurredAt BETWEEN :start AND :end
        ORDER BY """ + MONTH_DETAIL_ORDER + " LIMIT 1 OFFSET :offset")
    suspend fun readReportDetailAnchor(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate, offset: Int): ReportDetailKey?

    @Query("""SELECT occurredAt, createdAt, id FROM transactions
        WHERE ledgerId = :ledgerId AND type = :type AND categoryId = :categoryId AND occurredAt BETWEEN :start AND :end
        ORDER BY """ + MONTH_DETAIL_ORDER + " LIMIT 1 OFFSET :offset")
    suspend fun readChartDetailAnchor(
        ledgerId: Long, type: TransactionType, categoryId: Long, start: java.time.LocalDate, end: java.time.LocalDate, offset: Int
    ): ReportDetailKey?

    @RawQuery
    suspend fun readReportDetailPage(query: SupportSQLiteQuery): List<TransactionRow>

    @Query(REPORT_EXPENSE_CATEGORIES_SQL)
    suspend fun readReportExpenseCategories(ledgerId: Long, start: java.time.LocalDate, end: java.time.LocalDate): List<com.yuanbao.ledger.domain.ReportCategory>

    @Query(REPORT_DAY_COUNTS_SQL)
    suspend fun readReportDayCounts(ledgerId: Long, end: java.time.LocalDate): List<com.yuanbao.ledger.domain.TransactionDayCount>

    @Query(ALL_TRANSACTIONS_SQL)
    suspend fun getAllForLedger(ledgerId: Long): List<TransactionRow>

    @Insert suspend fun insert(transaction: TransactionEntity): Long
}

@Dao
interface MemoHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(item: MemoHistoryEntity)
    @Query("SELECT content FROM memo_history WHERE ledgerId = :ledgerId AND categoryId = :categoryId ORDER BY lastUsedAt DESC LIMIT 10")
    fun observeRecent(ledgerId: Long, categoryId: Long): Flow<List<String>>
    @Query("DELETE FROM memo_history WHERE id IN (SELECT id FROM memo_history WHERE ledgerId = :ledgerId AND categoryId = :categoryId ORDER BY lastUsedAt DESC LIMIT -1 OFFSET 10)")
    suspend fun trim(ledgerId: Long, categoryId: Long)

    @Query("DELETE FROM memo_history WHERE ledgerId = :ledgerId")
    suspend fun deleteForLedger(ledgerId: Long)
}
