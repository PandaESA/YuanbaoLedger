package com.yuanbao.ledger.data.repository

import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.DetailDayTypeTotal
import com.yuanbao.ledger.data.local.MONTH_DETAIL_MAX_PAGES
import com.yuanbao.ledger.data.local.MONTH_DETAIL_PAGE_SIZE
import com.yuanbao.ledger.data.local.TransactionDao
import com.yuanbao.ledger.data.local.TransactionCategoryFilter
import com.yuanbao.ledger.data.local.TransactionRow
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.local.transactionPageQuery
import com.yuanbao.ledger.domain.TransactionDetail
import java.time.LocalDate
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

internal data class DetailDay(val date: LocalDate, val incomeInFen: Long, val expenseInFen: Long, val billCount: Int)

internal data class DetailMonth(val days: List<DetailDay>) {
    val incomeInFen = days.sumOf { it.incomeInFen }
    val expenseInFen = days.sumOf { it.expenseInFen }
    val billCount = days.sumOf { it.billCount }
}

internal data class TransactionPage(val firstIndex: Int, val rows: List<TransactionDetail>) {
    fun rowAt(index: Int): TransactionDetail? = rows.getOrNull(index - firstIndex)
}

internal data class DetailMonthWindow(val summary: DetailMonth, val page: TransactionPage)

class RoomDetailRepository @Inject constructor(private val database: AppDatabase) {
    private val dao = database.transactionDao()

    internal fun observeSummary(ledgerId: Long, month: YearMonth): Flow<DetailMonth> =
        dao.observeDetailDays(ledgerId, month.atDay(1), month.atEndOfMonth())
            .map { it.toDetailMonth() }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observeWindow(ledgerId: Long, month: YearMonth, visiblePages: Flow<IntRange>): Flow<DetailMonthWindow> =
        database.invalidationTrackerFlow("transactions", "categories").conflate()
            .combine(visiblePages) { _, pages -> pages }
            .mapLatest { pages ->
                database.withTransaction {
                    val summary = dao.readDetailDays(ledgerId, month.atDay(1), month.atEndOfMonth()).toDetailMonth()
                    DetailMonthWindow(summary, dao.readMonthPage(ledgerId, month, summary.billCount, pages))
                }
            }.distinctUntilChanged().flowOn(Dispatchers.Default)

    private fun List<DetailDayTypeTotal>.toDetailMonth() = DetailMonth(groupBy { it.occurredAt }.map { (date, rows) ->
        DetailDay(date, rows.firstOrNull { it.type == TransactionType.INCOME }?.amountInFen ?: 0,
            rows.firstOrNull { it.type == TransactionType.EXPENSE }?.amountInFen ?: 0, rows.sumOf { it.billCount })
    })
}

/** The caller reads the total and the page in the same transaction. */
internal suspend fun TransactionDao.readMonthPage(
    ledgerId: Long, month: YearMonth, total: Int, pages: IntRange
): TransactionPage = readTransactionPage(ledgerId, month.atDay(1), month.atEndOfMonth(), total, pages)

internal suspend fun TransactionDao.readTransactionPage(
    ledgerId: Long, start: LocalDate, end: LocalDate, total: Int, pages: IntRange, category: TransactionCategoryFilter? = null
): TransactionPage {
    if (total == 0) return TransactionPage(0, emptyList())
    val lastPage = (total - 1) / MONTH_DETAIL_PAGE_SIZE
    val firstPage = pages.first.coerceIn(0, lastPage)
    val pageCount = (pages.last.coerceIn(firstPage, lastPage) - firstPage + 1).coerceAtMost(MONTH_DETAIL_MAX_PAGES)
    val firstIndex = firstPage * MONTH_DETAIL_PAGE_SIZE
    val limit = minOf(total - firstIndex, pageCount * MONTH_DETAIL_PAGE_SIZE)
    val fromEnd = firstIndex > 0 && firstIndex + limit == total
    // For a jump, locate just the preceding key in the covering index.
    val anchor = if (firstIndex == 0 || fromEnd) null else checkNotNull(
        if (category == null) readReportDetailAnchor(ledgerId, start, end, firstIndex - 1)
        else readChartDetailAnchor(ledgerId, category.type, category.id, start, end, firstIndex - 1)
    )
    val details = readReportDetailPage(transactionPageQuery(ledgerId, start, end, limit, anchor, fromEnd, category))
    val rows = (if (fromEnd) details.asReversed() else details).map(TransactionRow::toDomain)
    return TransactionPage(firstIndex, rows)
}
