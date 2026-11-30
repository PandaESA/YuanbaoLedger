package com.yuanbao.ledger.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

enum class TrendRange { WEEK, MONTH, YEAR }

data class TrendPoint(val label: String, val amountInFen: Long)

fun buildTrendSeries(
    transactions: List<TransactionDetail>,
    range: TrendRange,
    month: YearMonth,
    today: LocalDate = LocalDate.now()
): List<TrendPoint> {
    val start = when (range) {
        TrendRange.WEEK -> today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
        TrendRange.MONTH -> month.atDay(1)
        TrendRange.YEAR -> month.atDay(1).withDayOfYear(1)
    }
    val end = when (range) {
        TrendRange.WEEK -> start.plusDays(6)
        TrendRange.MONTH -> month.atEndOfMonth()
        TrendRange.YEAR -> month.withMonth(12).atEndOfMonth()
    }
    return buildPeriodTrend(range, start, end) { date ->
        val inBucket = if (range == TrendRange.YEAR) {
            val bucket = YearMonth.from(date)
            transactions.asSequence().filter { YearMonth.from(it.occurredAt) == bucket }
        } else {
            transactions.asSequence().filter { it.occurredAt == date }
        }
        inBucket.sumOf { it.amountInFen }
    }
}

internal fun buildPeriodTrend(range: TrendRange, start: LocalDate, end: LocalDate, amountAt: (LocalDate) -> Long): List<TrendPoint> {
    val dates = if (range == TrendRange.YEAR) (1..12).map { start.withMonth(it).withDayOfMonth(1) }
    else (0L..ChronoUnit.DAYS.between(start, end)).map(start::plusDays)
    return dates.map { date ->
        val label = when (range) {
            TrendRange.WEEK -> date.format(DateTimeFormatter.ofPattern("M/d"))
            TrendRange.MONTH -> date.dayOfMonth.toString()
            TrendRange.YEAR -> "${date.monthValue}月"
        }
        TrendPoint(label, amountAt(date))
    }
}
