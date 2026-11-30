package com.yuanbao.ledger

import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.MonthBillSummary
import com.yuanbao.ledger.domain.MonthlyReportSnapshot
import com.yuanbao.ledger.domain.ReportAchievements
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.reportCategoryChanges
import com.yuanbao.ledger.domain.reportMonthComparison
import java.time.LocalDate
import java.time.YearMonth

internal fun reportSnapshotFromRows(
    month: YearMonth, ledger: String, currency: String, rows: List<TransactionDetail>,
    comparison: List<TransactionDetail>, achievements: ReportAchievements, asOf: LocalDate
): MonthlyReportSnapshot {
    val income = reportMonthComparison(comparison, month, TransactionType.INCOME)
    val expense = reportMonthComparison(comparison, month, TransactionType.EXPENSE)
    val totals = income.zip(expense) { monthIncome, monthExpense ->
        MonthBillSummary(monthIncome.first.toString(), monthIncome.second, monthExpense.second)
    }
    return MonthlyReportSnapshot(month, ledger, currency, rows, totals,
        reportCategoryChanges(comparison, month), achievements, asOf)
}
