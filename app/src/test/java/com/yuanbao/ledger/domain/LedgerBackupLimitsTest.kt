package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.TransactionType
import java.io.StringWriter
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class LedgerBackupLimitsTest {
    private val category = CsvCategory(TransactionType.EXPENSE, "合成类目", 7)
    private val info = CsvLedgerInfo(42, "合成账本", "CNY", "备份备注", 0xffaabbccL)
    private val backup = CsvLedgerBackup(info, listOf(CsvBackupCategory(category, "food", true, true)), emptyList(), emptyList())
    private val bill = CsvBill(0, LocalDate.of(2025, 1, 1), category, 101, "", 12, 13)
    private val header = "元宝记账CSV,v2\n账本,42,合成账本,CNY,备份备注,FFAABBCC\n类别,7,支出,合成类目,food,true,true\n"

    @Test fun billLimitsAreInclusiveAndLegacyPreservesAllRows() {
        val standard = List(100_000) { bill }
        assertEquals(standard.size, readFresh(export(standard)).bills.size)
        assertRejected("10 万笔") { export(standard + bill) }
        val formerFiles = listOf(100_001, 125_000)
        for (count in formerFiles) {
            val parsed = read(header + "账单,2025-01-01,7,1.01,,12,13\n".repeat(count))
            assertTrue(parsed.requiresLegacyRecovery)
            assertEquals(backup, parsed.backup)
            assertTrue(parsed.bills.all { it.copy(line = 0) == bill })
            assertEquals(count, parsed.bills.size)
        }
        assertRejected("125,000 笔") { read(header + "账单,2025-01-01,7,1.01,,12,13\n".repeat(125_001)) }
    }

    @Test fun exactCharacterLimitIncludesEscapedQuotesAndUtf16Surrogates() {
        val escaped = bill.copy(note = "中文🙂,\"双引号\"\r\n最后一行")
        val overhead = export(listOf(bill)).length - export(emptyList()).length
        val remaining = 8_000_000 - export(listOf(escaped)).length
        val full = remaining / (65_536 + overhead)
        val notes = listOf(escaped) + List(full) { bill.copy(note = "x".repeat(65_536)) }
        val finalLength = remaining - full * (65_536 + overhead) - overhead
        val exact = notes + bill.copy(note = "y".repeat(finalLength))
        val csv = export(exact)
        assertEquals(8_000_000, csv.length)
        assertEquals(exact, readFresh(csv).bills.map { it.copy(line = 0) })
        assertFalse(read(csv).requiresLegacyRecovery)
        assertRejected("800 万") { export(exact.dropLast(1) + bill.copy(note = "y".repeat(finalLength + 1))) }
        assertRejected("800 万") { readFresh(csv + "\n") }
        assertTrue(read(csv + "\n").requiresLegacyRecovery)
        val tail = "资产快照,13,4.00,1.00\n"
        val snapshots = tail.repeat(9_000)
        val row = "账单,2025-01-01,7,1.01,${"X".repeat(65_536)},12,13\n"
        val rows = row.repeat((12_000_000 - header.length - snapshots.length) / row.length)
        val padded = header + rows + snapshots
        val legacy = padded + "\n".repeat(12_000_000 - padded.length)
        assertEquals(9_000, read(legacy).backup!!.snapshots.size)
        assertRejected("1,200 万") { read(legacy + "\n") }
    }

    @Test fun standardAndLegacyFieldLimitsKeepLongNotesIntact() {
        val atLimit = bill.copy(note = "y".repeat(65_536))
        assertEquals(atLimit.note, readFresh(export(listOf(atLimit))).bills.single().note)
        assertRejected("65,536") { export(listOf(atLimit.copy(note = atLimit.note + "y"))) }
        fun formerFile(note: String) = header + "账单,2025-01-01,7,1.01,$note,12,13\n"
        for (count in listOf(65_537, 131_072)) {
            val note = "x".repeat(count)
            val parsed = read(formerFile(note))
            assertTrue(parsed.requiresLegacyRecovery)
            assertEquals(note, parsed.bills.single().note)
        }
        assertRejected("131,072") { read(formerFile("x".repeat(131_073))) }
        assertRejected("10,000 条") { read(formerFile("x".repeat(65_537)) + "资产快照,13,4.00,1.00\n".repeat(10_001)) }
    }

    @Test fun oldThirtyThousandLongMemosReadOnlyThroughV2Recovery() {
        val memo = "x".repeat(300)
        val body = "账单,2025-01-01,7,1.01,$memo,12,13\n".repeat(30_000)
        assertRejected("800 万") { readFresh(header + body) }
        val parsed = read(header + body)
        assertTrue(parsed.requiresLegacyRecovery)
        assertEquals(backup, parsed.backup)
        assertEquals(30_000, parsed.bills.size)
        assertTrue(parsed.bills.all { it.copy(line = 0) == bill.copy(note = memo) })
        assertRejected("CSV 内容过大") {
            read(TRANSACTION_CSV_HEADER + "\n" + "2025-01-01,支出,合成类目,1.01,$memo\n".repeat(30_000))
        }
    }

    @Test fun exportedFileMustAlsoBeRestorableWithoutOverflowingReportSums() {
        val csv = export(listOf(bill.copy(amountInFen = Long.MAX_VALUE), bill))
        assertRejected("合计超出") { csv.byteInputStream().use { validateLedgerBackupExport(it) {} } }
    }

    private fun export(bills: List<CsvBill>) = StringWriter().also { writeLedgerBackupCsv(it, backup, bills) }.toString()
    private fun read(csv: String) = readTransactionCsv(csv.byteInputStream())
    private fun readFresh(csv: String) = readTransactionCsv(csv.byteInputStream(), allowLegacyBackup = false)
    private fun assertRejected(message: String, action: () -> Unit) {
        val error = assertThrows(CsvImportException::class.java) { action() }
        assertTrue(error.message, error.message.orEmpty().contains(message))
    }
}
