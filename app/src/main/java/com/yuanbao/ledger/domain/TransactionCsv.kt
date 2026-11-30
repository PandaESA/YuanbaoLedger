package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.TransactionType
import java.io.Writer

internal const val TRANSACTION_CSV_HEADER = "日期,类型,类别,金额,备注"
internal val TransactionType.csvLabel: String get() = if (this == TransactionType.EXPENSE) "支出" else "收入"

/** UTF-8 encoding is chosen by the caller. Write exact amounts using the ledger currency. */
fun writeTransactionCsv(rows: List<TransactionDetail>, output: Writer, currencyCode: String = "CNY") {
    val csv = TransactionCsvWriter(output, currencyCode)
    rows.forEach { row ->
        csv.write(row.occurredAt.toString(), row.type, row.categoryName, row.amountInFen, row.note)
    }
}

internal class TransactionCsvWriter(private val output: Writer, currencyCode: String) {
    private val currency = ledgerCurrency(currencyCode)
    private var hasRows = false

    init {
        output.append(TRANSACTION_CSV_HEADER).append('\n')
    }

    fun write(date: String, type: TransactionType, category: String, amountInFen: Long, note: String) {
        if (hasRows) output.append('\n')
        val cells = listOf(date, type.csvLabel, category, currency.number(amountInFen), note)
        cells.forEachIndexed { column, value ->
            if (column != 0) output.append(',')
            output.append('"').append(value.replace("\"", "\"\"")).append('"')
        }
        hasRows = true
    }
}
