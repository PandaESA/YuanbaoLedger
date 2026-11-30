package com.yuanbao.ledger

import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.writeTransactionCsv
import java.io.StringWriter
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class TransactionCsvTest {
    @Test fun emptyLedgerStillExportsHeader() {
        assertEquals("日期,类型,类别,金额,备注\n", render(emptyList()))
    }
    @Test fun quotesCommaMultilineAndUnicodeWithoutChangingData() {
        val csv = render(listOf(row(1234L).copy(categoryName = "咖啡,\"店\"", note = "第一行\n\"第二行\" 元宝😀")))
        assertEquals("日期,类型,类别,金额,备注\n\"2024-12-31\",\"支出\",\"咖啡,\"\"店\"\"\",\"12.34\",\"第一行\n\"\"第二行\"\" 元宝😀\"", csv)
    }
    @Test fun amountsKeepEveryCentAndDecimalPointAcrossLocales() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val csv = render(listOf(row(Long.MAX_VALUE), row(Long.MIN_VALUE).copy(type = TransactionType.INCOME), row(1L)))
            assertTrue(csv.contains("\"92233720368547758.07\""))
            assertTrue(csv.contains("\"-92233720368547758.08\""))
            assertTrue(csv.contains("\"收入\""))
            assertTrue(csv.endsWith("\"0.01\",\"\""))
        } finally { Locale.setDefault(previous) }
    }
    private fun row(amount: Long) = TransactionDetail(1L, 1L, "餐饮", "", TransactionType.EXPENSE, amount, "", LocalDate.of(2024,12,31))
    private fun render(rows: List<TransactionDetail>) = StringWriter().also { writeTransactionCsv(rows, it) }.toString()
}
