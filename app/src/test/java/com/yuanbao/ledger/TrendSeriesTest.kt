package com.yuanbao.ledger

import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.TrendRange
import com.yuanbao.ledger.domain.buildTrendSeries
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class TrendSeriesTest {
    @Test fun `month trend includes every day including days without transactions`() {
        val month = YearMonth.of(2024, 2)
        val series = buildTrendSeries(
            listOf(transaction(LocalDate.of(2024, 2, 1), 120), transaction(LocalDate.of(2024, 2, 29), 380)),
            TrendRange.MONTH,
            month
        )

        assertEquals(29, series.size)
        assertEquals("1", series.first().label)
        assertEquals(120L, series.first().amountInFen)
        assertEquals(0L, series[14].amountInFen)
        assertEquals(380L, series.last().amountInFen)
    }

    @Test fun `year trend groups transactions by month`() {
        val series = buildTrendSeries(
            listOf(
                transaction(LocalDate.of(2025, 1, 3), 100),
                transaction(LocalDate.of(2025, 1, 27), 250),
                transaction(LocalDate.of(2025, 12, 31), 400),
                transaction(LocalDate.of(2024, 12, 31), 900)
            ),
            TrendRange.YEAR,
            YearMonth.of(2025, 6)
        )

        assertEquals(12, series.size)
        assertEquals("1月", series.first().label)
        assertEquals(350L, series.first().amountInFen)
        assertEquals(0L, series[5].amountInFen)
        assertEquals(400L, series.last().amountInFen)
    }

    @Test fun `week trend covers Monday through Sunday with zero days`() {
        val series = buildTrendSeries(
            listOf(transaction(LocalDate.of(2025, 1, 6), 100), transaction(LocalDate.of(2025, 1, 12), 700)),
            TrendRange.WEEK,
            YearMonth.of(2025, 1),
            today = LocalDate.of(2025, 1, 8)
        )

        assertEquals(7, series.size)
        assertEquals("1/6", series.first().label)
        assertEquals(100L, series.first().amountInFen)
        assertEquals(0L, series[3].amountInFen)
        assertEquals("1/12", series.last().label)
        assertEquals(700L, series.last().amountInFen)
    }

    private fun transaction(date: LocalDate, amount: Long) = TransactionDetail(
        id = amount,
        categoryId = 1,
        categoryName = "餐饮",
        iconKey = "餐",
        type = TransactionType.EXPENSE,
        amountInFen = amount,
        note = "",
        occurredAt = date
    )
}
