package com.yuanbao.ledger.data.local

import androidx.sqlite.db.SimpleSQLiteQuery
import java.time.LocalDate

// Summing the two parts preserves the same exact Long arithmetic as summing ledger rows.
internal const val AMOUNT_SUM_WORD = 4_294_967_296L
private const val CHART_AMOUNT_SUM =
    "SUM(t.amountInFen / " + AMOUNT_SUM_WORD + ") AS high, SUM(t.amountInFen % " + AMOUNT_SUM_WORD + ") AS low"
private const val CHART_TRANSACTIONS = " FROM transactions t"
private const val CHART_SCOPE_START = " WHERE t.ledgerId = "

internal const val CHART_RANKING_SQL =
    "SELECT t.categoryId, c.name, c.iconKey, " + CHART_AMOUNT_SUM + CHART_TRANSACTIONS +
        " JOIN categories c ON c.id = t.categoryId" + CHART_SCOPE_START +
        ":ledgerId AND t.type = :type AND t.occurredAt BETWEEN :start AND :end" +
        " GROUP BY t.categoryId, c.name, c.iconKey"

data class ChartCategoryTotal(val categoryId: Long, val name: String, val iconKey: String, val high: Long, val low: Long) {
    val amountInFen: Long get() = high * AMOUNT_SUM_WORD + low
}

data class ChartBucketTotal(val bucket: String, val high: Long, val low: Long, val billCount: Int) {
    val amountInFen: Long get() = high * AMOUNT_SUM_WORD + low
}

internal fun chartBucketQuery(
    ledgerId: Long, type: TransactionType, start: LocalDate, end: LocalDate, monthlyBuckets: Boolean, categoryId: Long?
): SimpleSQLiteQuery {
    val bucket = if (monthlyBuckets) "substr(t.occurredAt, 1, length(t.occurredAt) - 3)" else "t.occurredAt"
    val filter = if (categoryId == null) "" else " AND t.categoryId = ?"
    val args = listOf(ledgerId, type.name, start.toString(), end.toString())
    return SimpleSQLiteQuery(
        "SELECT $bucket AS bucket, $CHART_AMOUNT_SUM, COUNT(*) AS billCount$CHART_TRANSACTIONS$CHART_SCOPE_START" +
            "? AND t.type = ? AND t.occurredAt BETWEEN ? AND ?$filter GROUP BY bucket",
        (if (categoryId == null) args else args + categoryId).toTypedArray()
    )
}
