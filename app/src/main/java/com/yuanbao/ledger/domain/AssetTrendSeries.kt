package com.yuanbao.ledger.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class AssetTrendPoint(
    val label: String,
    val totalAssets: Long,
    val totalLiabilities: Long
) {
    val netWorth: Long get() = totalAssets - totalLiabilities
}

/** Returns the latest saved ledger balance at each day or month end. */
fun buildAssetTrendSeries(
    snapshots: List<AssetSnapshot>,
    range: TrendRange,
    month: YearMonth,
    today: LocalDate = LocalDate.now(),
    zoneId: ZoneId = ZoneId.systemDefault()
): List<AssetTrendPoint> {
    val buckets = when (range) {
        TrendRange.WEEK -> {
            val start = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            (0L..6L).map { start.plusDays(it) to start.plusDays(it).format(DateTimeFormatter.ofPattern("M/d")) }
        }
        TrendRange.MONTH -> (1..month.lengthOfMonth()).map { day ->
            val date = month.atDay(day)
            date to day.toString()
        }
        TrendRange.YEAR -> (1..12).map { monthNumber ->
            val endDate = YearMonth.of(month.year, monthNumber).atEndOfMonth()
            endDate to "${monthNumber}月"
        }
    }
    val orderedSnapshots = snapshots.sortedBy { it.capturedAt }
    return buckets.map { (date, label) ->
        val endOfDay = date.atTime(LocalTime.MAX).atZone(zoneId).toInstant().toEpochMilli()
        val snapshot = orderedSnapshots.lastOrNull { it.capturedAt <= endOfDay }
        AssetTrendPoint(label, snapshot?.totalAssetsInFen ?: 0L, snapshot?.totalLiabilitiesInFen ?: 0L)
    }
}
