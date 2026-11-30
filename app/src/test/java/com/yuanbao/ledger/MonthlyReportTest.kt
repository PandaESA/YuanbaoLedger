package com.yuanbao.ledger

import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.*
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class MonthlyReportTest {
    @Test fun overflowCategoriesKeepTheFullAmountInSixSlices() {
        val categories = (1L..8L).map { ReportCategory(it, "类别$it", "", it * 101) }
        val slices = reportCategorySlices(categories)
        assertEquals(6, slices.size)
        assertEquals(categories.sumOf { it.amountInFen }, slices.sumOf { it.amountInFen })
        assertEquals(listOf(8L, 7L, 6L, 5L, 4L, null), slices.map { it.categoryId })
        assertEquals("其他类别", slices.last().name)
        assertEquals(606L, slices.last().amountInFen)
    }

    @Test fun sixCategoriesNeedNoOtherSliceAndEmptyAmountsNeedNoArc() {
        val categories = (1L..6L).map { ReportCategory(it, "类别$it", "", it) }
        assertEquals(categories.reversed(), reportCategorySlices(categories))
        assertTrue(reportCategorySlices(emptyList()).isEmpty())
        assertTrue(reportCategorySlices(listOf(ReportCategory(1, "零", "", 0))).isEmpty())
    }

    @Test fun sameNamedCategoriesKeepTheirIdentityAndIncomeIsSeparate() {
        val rows = listOf(row(1, TransactionType.EXPENSE, 101, "2026-01-01"), row(2, TransactionType.EXPENSE, 202, "2026-01-02"), row(1, TransactionType.EXPENSE, 303, "2026-01-03"), row(3, TransactionType.INCOME, 999, "2026-01-01"))
        val categories = reportCategoryTotals(rows, TransactionType.EXPENSE)
        assertEquals(listOf(1L, 2L), categories.map { it.categoryId })
        assertEquals(listOf(404L, 202L), categories.map { it.amountInFen })
        assertEquals(999L, reportCategoryTotals(rows, TransactionType.INCOME).single().amountInFen)
    }

    @Test fun incomeComparisonCrossesYearsAndFillsMissingMonths() {
        val rows = listOf(row(1, TransactionType.INCOME, 101, "2025-08-31"), row(1, TransactionType.INCOME, 202, "2025-12-31"), row(1, TransactionType.INCOME, 303, "2026-01-01"), row(1, TransactionType.EXPENSE, 999, "2026-01-01"), row(1, TransactionType.INCOME, 888, "2025-07-31"))
        val months = reportMonthComparison(rows, YearMonth.of(2026, 1), TransactionType.INCOME)
        assertEquals(YearMonth.of(2025, 8), months.first().first)
        assertEquals(listOf(101L, 0L, 0L, 0L, 202L, 303L), months.map { it.second })
        assertEquals(999L, reportMonthComparison(rows, YearMonth.of(2026, 1), TransactionType.EXPENSE).last().second)
    }

    @Test fun expenseStatisticsAggregateDaysAndUseLeapMonthCalendarDays() {
        val rows = listOf(row(1, TransactionType.EXPENSE, 100, "2024-02-02"), row(2, TransactionType.EXPENSE, 200, "2024-02-02"),
            row(1, TransactionType.EXPENSE, 300, "2024-02-01"), row(3, TransactionType.INCOME, 9999, "2024-02-03"), row(1, TransactionType.EXPENSE, 9999, "2024-03-01"))
        val stats = reportExpenseStatistics(rows, YearMonth.of(2024, 2))
        assertEquals(600L, stats.totalInFen)
        assertEquals(21L, stats.dailyAverageInFen)
        assertEquals(LocalDate.parse("2024-02-01"), stats.highestDay)
        assertEquals(300L, stats.highestDayInFen)
        assertEquals(MonthlyExpenseStatistics(0, 0, null, 0), reportExpenseStatistics(emptyList(), YearMonth.of(2026, 1)))
    }

    @Test fun categoryChangesIncludeBothMonthsAndRankAbsoluteChangeAcrossYears() {
        val rows = listOf(row(1, TransactionType.EXPENSE, 500, "2025-12-31"), row(2, TransactionType.EXPENSE, 100, "2025-12-20"),
            row(2, TransactionType.EXPENSE, 900, "2026-01-01"), row(3, TransactionType.EXPENSE, 700, "2026-01-02"),
            row(4, TransactionType.EXPENSE, 50, "2026-01-03"), row(5, TransactionType.INCOME, 9999, "2026-01-03"), row(6, TransactionType.EXPENSE, 9999, "2025-11-01"))
        val changes = reportCategoryChanges(rows, YearMonth.of(2026, 1))
        assertEquals(listOf(2L, 3L, 1L), changes.map { it.categoryId })
        assertEquals(listOf(800L, 700L, -500L), changes.map { it.changeInFen })
        assertTrue(reportCategoryChanges(emptyList(), YearMonth.of(2026, 1)).isEmpty())
        assertTrue(reportCategoryChanges(listOf(row(1, TransactionType.EXPENSE, 100, "2025-12-31"), row(1, TransactionType.EXPENSE, 100, "2026-01-01")), YearMonth.of(2026, 1)).isEmpty())
    }

    @Test fun achievementsCountDistinctDaysAndDoNotBridgeGapsOrIncludeFuture() {
        fun day(date: String, count: Long) = TransactionDayCount(LocalDate.parse(date), count)
        val days = listOf(day("2025-12-31", 2), day("2026-01-01", 3), day("2026-01-01", 1), day("2025-12-29", 4), day("2026-01-02", 99))
        assertEquals(ReportAchievements(2, 3, 10), reportAchievements(days, LocalDate.parse("2026-01-01")))
        assertEquals(ReportAchievements(0, 1, 4), reportAchievements(days, LocalDate.parse("2025-12-30")))
        assertEquals(ReportAchievements(), reportAchievements(emptyList(), LocalDate.parse("2026-01-01")))
    }

    private fun row(category: Long, type: TransactionType, amount: Long, date: String) =
        TransactionDetail(amount, category, "同名类别", "", type, amount, "", LocalDate.parse(date))
}
