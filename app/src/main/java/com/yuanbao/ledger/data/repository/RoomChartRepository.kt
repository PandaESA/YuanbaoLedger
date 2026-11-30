package com.yuanbao.ledger.data.repository

import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.ChartBucketTotal
import com.yuanbao.ledger.data.local.TransactionCategoryFilter
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.local.chartBucketQuery
import com.yuanbao.ledger.domain.ReportCategory
import com.yuanbao.ledger.domain.TrendPoint
import com.yuanbao.ledger.domain.TrendRange
import com.yuanbao.ledger.domain.buildPeriodTrend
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

internal data class ChartScope(
    val ledgerId: Long, val type: TransactionType, val range: TrendRange, val start: LocalDate, val end: LocalDate
)

internal data class ChartOverview(val ranking: List<ReportCategory>, val trend: List<TrendPoint>) {
    val totalInFen = ranking.sumOf { it.amountInFen }
}

internal data class ChartCategoryWindow(
    val trend: List<TrendPoint>, val totalInFen: Long, val billCount: Int, val page: TransactionPage
)

class RoomChartRepository @Inject constructor(private val database: AppDatabase) {
    private val dao = database.transactionDao()

    internal fun observeOverview(scope: ChartScope): Flow<ChartOverview> =
        database.invalidationTrackerFlow("transactions", "categories").conflate()
            .map { readOverview(scope) }.distinctUntilChanged().flowOn(Dispatchers.Default)

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observeCategory(scope: ChartScope, categoryId: Long, visiblePages: Flow<IntRange>): Flow<ChartCategoryWindow> =
        database.invalidationTrackerFlow("transactions", "categories").conflate()
            .combine(visiblePages) { _, pages -> pages }
            .mapLatest { pages -> readCategory(scope, categoryId, pages) }
            .distinctUntilChanged().flowOn(Dispatchers.Default)

    internal suspend fun readOverview(scope: ChartScope): ChartOverview = database.withTransaction {
        val ranking = dao.readChartRanking(scope.ledgerId, scope.type, scope.start, scope.end)
            .map { ReportCategory(it.categoryId, it.name, it.iconKey, it.amountInFen) }
            .sortedWith(compareByDescending<ReportCategory> { it.amountInFen }.thenBy { it.categoryId })
        ChartOverview(ranking, scope.trend(readBuckets(scope)))
    }

    internal suspend fun readCategory(scope: ChartScope, categoryId: Long, pages: IntRange): ChartCategoryWindow = database.withTransaction {
        val buckets = readBuckets(scope, categoryId)
        val total = buckets.sumOf { it.billCount }
        // A write may move a row across pages. The summary, offset and rows share this snapshot.
        val page = dao.readTransactionPage(scope.ledgerId, scope.start, scope.end, total, pages,
            TransactionCategoryFilter(categoryId, scope.type))
        ChartCategoryWindow(scope.trend(buckets), buckets.sumOf { it.amountInFen }, total, page)
    }

    private suspend fun readBuckets(scope: ChartScope, categoryId: Long? = null) = dao.readChartBuckets(
        chartBucketQuery(scope.ledgerId, scope.type, scope.start, scope.end, scope.range == TrendRange.YEAR, categoryId)
    )

    private fun ChartScope.trend(buckets: List<ChartBucketTotal>): List<TrendPoint> {
        val amounts = buckets.associate { it.bucket to it.amountInFen }
        return buildPeriodTrend(range, start, end) { date ->
            val key = if (range == TrendRange.YEAR) YearMonth.from(date).toString() else date.toString()
            amounts[key] ?: 0
        }
    }
}
