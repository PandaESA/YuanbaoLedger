package com.yuanbao.ledger.data.local

import androidx.room.Embedded
import androidx.sqlite.db.SimpleSQLiteQuery
import com.yuanbao.ledger.domain.ReportCategory
import java.time.LocalDate

internal const val MONTH_DETAIL_PAGE_SIZE = 256
internal const val MONTH_DETAIL_MAX_PAGES = 2

data class ReportCategoryRow(
    val type: TransactionType,
    @Embedded val category: ReportCategory,
    val billCount: Int
)

data class ReportExpenseDay(val occurredAt: LocalDate, val amountInFen: Long)
data class ReportDetailKey(val occurredAt: LocalDate, val createdAt: Long, val id: Long)
internal data class TransactionCategoryFilter(val id: Long, val type: TransactionType)

internal const val REPORT_DETAIL_FROM =
    " FROM transactions t JOIN categories c ON c.id = t.categoryId WHERE t.ledgerId = "
internal const val REPORT_DETAIL_COLUMNS =
    "SELECT t.id AS id, t.categoryId, t.type, t.amountInFen, t.note, t.occurredAt, c.name AS categoryName, c.iconKey"
private const val REPORT_DETAIL_SELECT = REPORT_DETAIL_COLUMNS + ", t.createdAt" + REPORT_DETAIL_FROM
internal const val MONTH_DETAIL_ORDER = "occurredAt DESC, createdAt DESC, id ASC"

internal fun transactionPageQuery(
    ledgerId: Long, start: LocalDate, end: LocalDate, limit: Int, anchor: ReportDetailKey? = null,
    fromEnd: Boolean = false, category: TransactionCategoryFilter? = null
): SimpleSQLiteQuery {
    val select = if (category == null) "$REPORT_DETAIL_SELECT?"
        else "$REPORT_DETAIL_SELECT? AND t.type = ? AND t.categoryId = ?"
    val scope = if (category == null) listOf(ledgerId) else listOf(ledgerId, category.type.name, category.id)
    if (anchor == null) {
        val order = if (fromEnd) "t.occurredAt ASC, t.createdAt ASC, t.id DESC"
        else "t.occurredAt DESC, t.createdAt DESC, t.id ASC"
        return SimpleSQLiteQuery("$select AND t.occurredAt BETWEEN ? AND ? ORDER BY $order LIMIT ?",
            (scope + listOf(start.toString(), end.toString(), limit)).toTypedArray())
    }
    // Separate index ranges let the row ID break ties without rescanning the tied timestamp.
    return SimpleSQLiteQuery(
        """$select AND t.occurredAt = ? AND t.createdAt = ? AND t.id > ?
            UNION ALL $select AND t.occurredAt = ? AND t.createdAt < ?
            UNION ALL $select AND t.occurredAt >= ? AND t.occurredAt < ?
            ORDER BY $MONTH_DETAIL_ORDER LIMIT ?""",
        (scope + listOf(anchor.occurredAt.toString(), anchor.createdAt, anchor.id) +
            scope + listOf(anchor.occurredAt.toString(), anchor.createdAt) +
            scope + listOf(start.toString(), anchor.occurredAt.toString(), limit)).toTypedArray()
    )
}
