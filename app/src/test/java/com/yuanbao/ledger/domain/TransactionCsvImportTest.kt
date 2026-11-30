package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.TransactionType
import org.junit.Assert.*
import org.junit.Test
import java.io.StringWriter
import java.time.LocalDate

class TransactionCsvImportTest {
    @Test fun readsExistingExporterWithoutLosingMoneyOrNotes() {
        val date = LocalDate.of(2024, 2, 29)
        val note = "  午餐, \"报销\"\r\n第二行🙂  "
        val original = listOf(
            TransactionDetail(1, 1, "礼金", "礼", TransactionType.INCOME, 9_223_372_036_854_775_807L, note, date),
            TransactionDetail(2, 2, "礼金", "礼", TransactionType.EXPENSE, 1, "", date.plusDays(1))
        )
        val file = StringWriter().also { writeTransactionCsv(original, it) }.toString()
        val parsed = read(file)
        assertEquals(listOf(2, 4), parsed.bills.map { it.line })
        original.zip(parsed.bills).forEach { (expected, actual) ->
            assertEquals(expected.type, actual.category.type)
            assertEquals(expected.categoryName, actual.category.name)
            assertEquals(expected.amountInFen, actual.amountInFen)
            assertEquals(expected.note, actual.note)
            assertEquals(expected.occurredAt, actual.date)
        }
        assertEquals(parsed.fingerprint, read(file).fingerprint)
        assertNotEquals(parsed.fingerprint, read("\uFEFF$file").fingerprint)
    }

    @Test fun acceptsBomQuotedHeadersCrLfAndEmptyTrailingRemark() {
        val file = "\uFEFF\"日期\",\"类型\",\"类别\",\"金额\",\"备注\"\r\n\r\n2026-11-01,支出,餐饮,032.5,\r\n"
        val bill = read(file).bills.single()
        assertEquals(3, bill.line)
        assertEquals(3250L, bill.amountInFen)
        assertEquals("", bill.note)
    }

    @Test fun rejectsInvalidFieldsWithoutSkippingTheRecord() {
        val invalid = mapOf(
            "2026-02-29,支出,餐饮,1," to "日期", "2026-2-09,支出,餐饮,1," to "日期",
            "0000-01-01,支出,餐饮,1," to "日期", "2026-11-01,转账,餐饮,1," to "类型",
            "2026-11-01,支出,,1," to "类别", "2026-11-01,支出,餐饮,1" to "列数",
            "2026-11-01,支出,餐饮,1,空,多了一列" to "列数", "2026-11-01,支出,餐饮,1,\"未闭合" to "双引号"
        )
        invalid.forEach { (row, hint) -> assertTrue(failure("$TRANSACTION_CSV_HEADER\n$row").contains(hint)) }
        for (amount in listOf("-1", "0", "1.001", "1e2", "\"1,200\"", "\"1,20\"", "¥1", "92233720368547758.08")) {
            assertTrue(failure("$TRANSACTION_CSV_HEADER\n2026-11-01,支出,餐饮,$amount,").contains("第 2 行 金额"))
        }
    }

    @Test fun reportsPhysicalLineAfterQuotedNewlineAndRejectsOtherFormats() {
        val file = "$TRANSACTION_CSV_HEADER\n2026-11-01,支出,餐饮,1,\"前\r\n后\"\r\n2026-11-02,错误,餐饮,1,"
        assertTrue(failure(file).contains("第 4 行 类型"))
        assertTrue(failure("日期,类别,金额,备注\n").contains("第 1 行表头"))
        assertTrue(failure("$TRANSACTION_CSV_HEADER\n").contains("没有可导入"))
        val invalidUtf8 = "$TRANSACTION_CSV_HEADER\n2026-11-01,支出,餐饮,1,".toByteArray() + byteArrayOf(-1)
        val error = assertThrows(CsvImportException::class.java) { readTransactionCsv(invalidUtf8.inputStream()) }
        assertTrue(error.message.orEmpty().contains("UTF-8"))
    }

    private fun read(contents: String) = readTransactionCsv(contents.byteInputStream())
    private fun failure(contents: String): String = assertThrows(CsvImportException::class.java) { read(contents) }.message.orEmpty()
}
