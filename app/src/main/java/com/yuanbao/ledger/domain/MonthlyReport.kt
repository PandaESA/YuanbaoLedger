package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.TransactionType
import java.time.YearMonth
import java.time.LocalDate

data class ReportCategory(val categoryId: Long?, val name: String, val iconKey: String, val amountInFen: Long)

data class MonthBillSummary(val monthKey: String, val incomeInFen: Long, val expenseInFen: Long) {
    val month: YearMonth get() = YearMonth.parse(monthKey)
    val balanceInFen: Long get() = incomeInFen - expenseInFen
}

data class MonthlyReportSnapshot(
    val month: YearMonth,
    val ledgerName: String,
    val currencyCode: String,
    val rows: List<TransactionDetail>,
    val monthTotals: List<MonthBillSummary>,
    val categoryChanges: List<ReportCategoryChange>,
    val achievements: ReportAchievements,
    val achievementDate: LocalDate
) {
    val previousBalanceInFen: Long
        get() = monthTotals.firstOrNull { it.month == month.minusMonths(1) }?.balanceInFen ?: 0L

    fun comparison(type: TransactionType): List<Pair<YearMonth, Long>> {
        return reportComparison(month, monthTotals, type)
    }

    internal fun toSummary() = MonthlyReportSummary(
        month, ledgerName, currencyCode, reportCategoryTotals(rows, TransactionType.EXPENSE),
        reportCategoryTotals(rows, TransactionType.INCOME), expenseTotalsByDay(rows),
        monthTotals, categoryChanges, achievements, achievementDate
    )
}

internal data class MonthlyReportSummary(
    val month: YearMonth,
    val ledgerName: String,
    val currencyCode: String,
    val expenseCategories: List<ReportCategory>,
    val incomeCategories: List<ReportCategory>,
    val dailyExpenses: Map<LocalDate, Long>,
    val monthTotals: List<MonthBillSummary>,
    val categoryChanges: List<ReportCategoryChange>,
    val achievements: ReportAchievements,
    val achievementDate: LocalDate
) {
    val incomeInFen = incomeCategories.sumOf { it.amountInFen }
    val statistics = reportExpenseStatistics(dailyExpenses, month, currencyCode)
    val previousBalanceInFen = monthTotals.firstOrNull { it.month == month.minusMonths(1) }?.balanceInFen ?: 0L

    fun comparison(type: TransactionType) = reportComparison(month, monthTotals, type)
}

private fun reportComparison(month: YearMonth, totals: List<MonthBillSummary>, type: TransactionType): List<Pair<YearMonth, Long>> {
    val byMonth = totals.associateBy { it.month }
    return (5 downTo 0).map { offset ->
        val period = month.minusMonths(offset.toLong())
        val total = byMonth[period]
        period to ((if (type == TransactionType.INCOME) total?.incomeInFen else total?.expenseInFen) ?: 0L)
    }
}

fun reportCategoryTotals(rows: List<TransactionDetail>, type: TransactionType): List<ReportCategory> =
    rows.filter { it.type == type }.groupBy { it.categoryId }.map { (id, items) ->
        ReportCategory(id, items.first().categoryName, items.first().iconKey, items.sumOf { it.amountInFen })
    }.sortedWith(compareByDescending<ReportCategory> { it.amountInFen }.thenBy { it.categoryId })

/** Keep the ring and legend bounded while preserving every category's amount. */
fun reportCategorySlices(categories: List<ReportCategory>, limit: Int = 6): List<ReportCategory> {
    require(limit >= 2)
    val sorted = categories.filter { it.amountInFen > 0 }.sortedByDescending { it.amountInFen }
    if (sorted.size <= limit) return sorted
    return sorted.take(limit - 1) + ReportCategory(null, "其他类别", "…", sorted.drop(limit - 1).sumOf { it.amountInFen })
}

fun reportMonthComparison(rows: List<TransactionDetail>, month: YearMonth, type: TransactionType): List<Pair<YearMonth, Long>> {
    val totals = rows.filter { it.type == type }.groupBy { YearMonth.from(it.occurredAt) }
        .mapValues { (_, items) -> items.sumOf { it.amountInFen } }
    return (5 downTo 0).map { month.minusMonths(it.toLong()) }.map { it to (totals[it] ?: 0L) }
}

data class MonthlyExpenseStatistics(val totalInFen: Long, val dailyAverageInFen: Long, val highestDay: LocalDate?, val highestDayInFen: Long)

fun reportExpenseStatistics(rows: List<TransactionDetail>, month: YearMonth, currencyCode: String = "CNY"): MonthlyExpenseStatistics {
    return reportExpenseStatistics(expenseTotalsByDay(rows.filter { YearMonth.from(it.occurredAt) == month }), month, currencyCode)
}

private fun expenseTotalsByDay(rows: List<TransactionDetail>) =
    rows.filter { it.type == TransactionType.EXPENSE }.groupBy { it.occurredAt }
        .mapValues { (_, items) -> items.sumOf { it.amountInFen } }

private fun reportExpenseStatistics(days: Map<LocalDate, Long>, month: YearMonth, currencyCode: String): MonthlyExpenseStatistics {
    val total = days.values.sum()
    val highest = days.entries.sortedBy { it.key }.maxByOrNull { it.value }
    val average = ledgerCurrency(currencyCode).average(total, month.lengthOfMonth().toLong())
    return MonthlyExpenseStatistics(total, average, highest?.key, highest?.value ?: 0L)
}

data class ReportCategoryChange(val categoryId: Long, val name: String, val iconKey: String, val changeInFen: Long)

/** Compare the union of category IDs so discontinued spending is also ranked. */
fun reportCategoryChanges(rows: List<TransactionDetail>, month: YearMonth): List<ReportCategoryChange> {
    val current = reportCategoryTotals(rows.filter { YearMonth.from(it.occurredAt) == month }, TransactionType.EXPENSE)
    val previous = reportCategoryTotals(rows.filter { YearMonth.from(it.occurredAt) == month.minusMonths(1) }, TransactionType.EXPENSE)
    return reportCategoryChanges(current, previous)
}

internal fun reportCategoryChanges(currentTotals: List<ReportCategory>, previousTotals: List<ReportCategory>): List<ReportCategoryChange> {
    val current = currentTotals.associateBy { it.categoryId }
    val previous = previousTotals.associateBy { it.categoryId }
    return (current.keys + previous.keys).map { id ->
        val category = current[id] ?: previous.getValue(id)
        ReportCategoryChange(requireNotNull(id), category.name, category.iconKey, (current[id]?.amountInFen ?: 0) - (previous[id]?.amountInFen ?: 0))
    }.filter { it.changeInFen != 0L }
        .sortedWith(compareByDescending<ReportCategoryChange> { kotlin.math.abs(it.changeInFen) }.thenBy { it.categoryId }).take(3)
}

data class TransactionDayCount(val occurredAt: LocalDate, val transactionCount: Long)
data class ReportAchievements(val streakDays: Int = 0, val recordedDays: Int = 0, val transactionCount: Long = 0)

fun reportAchievements(days: List<TransactionDayCount>, asOf: LocalDate): ReportAchievements {
    val counts = days.filter { !it.occurredAt.isAfter(asOf) && it.transactionCount > 0 }
        .groupBy { it.occurredAt }.mapValues { (_, items) -> items.sumOf { it.transactionCount } }
    var cursor = asOf
    var streak = 0
    while (counts.containsKey(cursor)) { streak++; cursor = cursor.minusDays(1) }
    return ReportAchievements(streak, counts.size, counts.values.sum())
}
