package com.yuanbao.ledger.data.repository

import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.TransactionRow
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.MonthBillSummary
import com.yuanbao.ledger.domain.MonthlyReportSnapshot
import com.yuanbao.ledger.domain.MonthlyReportSummary
import com.yuanbao.ledger.domain.ReportCategory
import com.yuanbao.ledger.domain.TransactionDayCount
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.reportAchievements
import com.yuanbao.ledger.domain.reportCategoryChanges
import com.yuanbao.ledger.domain.reportCategoryTotals
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest

internal data class MonthlyReportWindow(
    val summary: MonthlyReportSummary,
    val topExpenses: List<TransactionDetail>,
    val totalBills: Int,
    val firstIndex: Int,
    val rows: List<TransactionDetail>
) {
    fun rowAt(index: Int) = rows.getOrNull(index - firstIndex)
}

class RoomBillReportRepository @Inject constructor(private val database: AppDatabase) {
    private val dao = database.transactionDao()

    fun observeYears(ledgerId: Long) = dao.observeYearSummaries(ledgerId).distinctUntilChanged()

    fun observeMonths(ledgerId: Long, year: Int) =
        dao.observeMonthSummaries(ledgerId, Year.of(year).atDay(1), YearMonth.of(year, 12).atEndOfMonth())
            .map { months -> months.filter { it.incomeInFen != 0L || it.expenseInFen != 0L } }
            .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observeMonthWindow(
        ledger: Ledger, month: YearMonth, achievementDate: LocalDate, visiblePages: Flow<IntRange>
    ): Flow<MonthlyReportWindow> =
        database.invalidationTrackerFlow("transactions", "categories").conflate()
            .combine(visiblePages) { _, pages -> pages }
            .mapLatest { pages ->
                // Refresh the summary and the entire resident window together. An edit can move a row
                // across pages, so anchors and rows from earlier transactions are never stitched in.
                database.withTransaction { readMonthWindow(ledger, month, achievementDate, pages) }
            }
            .distinctUntilChanged().flowOn(Dispatchers.Default)

    private suspend fun readMonthWindow(ledger: Ledger, month: YearMonth, asOf: LocalDate, pages: IntRange): MonthlyReportWindow {
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        val categories = dao.readReportCategories(ledger.id, start, end)
        val expenseCategories = categories.filter { it.type == TransactionType.EXPENSE }.map { it.category }
        val incomeCategories = categories.filter { it.type == TransactionType.INCOME }.map { it.category }
        val total = categories.sumOf { it.billCount }
        val previous = month.minusMonths(1)
        val summary = MonthlyReportSummary(month, ledger.name, ledger.currencyCode, expenseCategories, incomeCategories,
            dao.readReportExpenseDays(ledger.id, start, end).associate { it.occurredAt to it.amountInFen },
            dao.readMonthSummaries(ledger.id, month.minusMonths(5).atDay(1), end),
            reportCategoryChanges(expenseCategories, dao.readReportExpenseCategories(ledger.id, previous.atDay(1), previous.atEndOfMonth())),
            reportAchievements(dao.readReportDayCounts(ledger.id, asOf), asOf), asOf)
        val top = dao.readReportTopExpenses(ledger.id, start, end).map(TransactionRow::toDomain)
        val page = dao.readMonthPage(ledger.id, month, total, pages)
        return MonthlyReportWindow(summary, top, total, page.firstIndex, page.rows)
    }

    fun observeMonth(ledger: Ledger, month: YearMonth, achievementDate: LocalDate) =
        database.invalidationTrackerFlow("transactions", "categories").conflate().map {
            val previous = month.minusMonths(1)
            // Keep the visible detail, comparisons and export source in one database snapshot.
            val data = database.withTransaction {
                MonthRead(
                    dao.readReportRows(ledger.id, month.atDay(1), month.atEndOfMonth()),
                    dao.readMonthSummaries(ledger.id, month.minusMonths(5).atDay(1), month.atEndOfMonth()),
                    dao.readReportExpenseCategories(ledger.id, previous.atDay(1), previous.atEndOfMonth()),
                    dao.readReportDayCounts(ledger.id, achievementDate)
                )
            }
            val rows = data.rows.map(TransactionRow::toDomain)
            val currentCategories = reportCategoryTotals(rows, TransactionType.EXPENSE)
            MonthlyReportSnapshot(month, ledger.name, ledger.currencyCode, rows, data.totals,
                reportCategoryChanges(currentCategories, data.previousCategories),
                reportAchievements(data.days, achievementDate), achievementDate)
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    private data class MonthRead(
        val rows: List<TransactionRow>,
        val totals: List<MonthBillSummary>,
        val previousCategories: List<ReportCategory>,
        val days: List<TransactionDayCount>
    )
}
