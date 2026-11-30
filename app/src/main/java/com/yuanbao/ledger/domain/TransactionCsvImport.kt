package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.TransactionType
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.math.BigInteger
import java.nio.charset.CharacterCodingException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException

internal data class CsvCategory(val type: TransactionType, val name: String, val sourceId: Long? = null)

internal data class CsvBill(
    val line: Int,
    val date: LocalDate,
    val category: CsvCategory,
    val amountInFen: Long,
    val note: String,
    val createdAt: Long? = null,
    val updatedAt: Long? = null
)

internal data class ParsedBillCsv(val fingerprint: String, val bills: List<CsvBill>, val backup: CsvLedgerBackup? = null)

internal data class CsvBillTotals(val count: Int, val income: BigInteger, val expense: BigInteger) {
    companion object {
        fun from(bills: List<CsvBill>): CsvBillTotals {
            var income = BigInteger.ZERO
            var expense = BigInteger.ZERO
            for (bill in bills) {
                val amount = BigInteger.valueOf(bill.amountInFen)
                when (bill.category.type) {
                    TransactionType.INCOME -> income += amount
                    TransactionType.EXPENSE -> expense += amount
                }
            }
            return CsvBillTotals(bills.size, income, expense)
        }
    }
}

internal class CsvImportException(message: String) : Exception(message)

private val csvDate = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
private const val MAX_BILLS = 100_000
private const val MAX_FIELD_LENGTH = 65_536

/** Parse the same five columns the exporter writes, including quoted newlines and quotes. */
internal fun readTransactionCsv(input: InputStream, checkCancelled: () -> Unit = {}): ParsedBillCsv {
    val digest = MessageDigest.getInstance("SHA-256")
    val bills = ArrayList<CsvBill>()
    var backup: CsvLedgerBackup? = null
    try {
        InputStreamReader(DigestInputStream(input, digest), Charsets.UTF_8.newDecoder()).buffered().use { reader ->
            val rows = CsvRows(reader)
            val header = rows.next()
            if (header?.fields?.firstOrNull() == LEDGER_BACKUP_MARKER) {
                if (header.fields != listOf(LEDGER_BACKUP_MARKER, LEDGER_BACKUP_VERSION)) header.invalid("不支持的账本备份版本")
                rows.maxColumns = 7
                backup = readLedgerBackup(rows, bills, checkCancelled)
                return@use
            }
            if (header?.fields != TRANSACTION_CSV_HEADER.split(',')) {
                throw CsvImportException("第 1 行表头应为「$TRANSACTION_CSV_HEADER」")
            }
            while (true) {
                checkCancelled()
                val row = rows.next() ?: break
                if (row.fields == listOf("")) continue
                if (bills.size == MAX_BILLS) throw CsvImportException("一次最多导入 10 万笔账单")
                bills += row.toBill()
            }
        }
    } catch (_: CharacterCodingException) {
        throw CsvImportException("文件编码无效，请另存为 UTF-8 CSV 后重试")
    }
    if (bills.isEmpty() && backup == null) throw CsvImportException("文件中没有可导入的账单")
    val hash = digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    return ParsedBillCsv(hash, bills, backup)
}

private fun readLedgerBackup(rows: CsvRows, bills: MutableList<CsvBill>, checkCancelled: () -> Unit): CsvLedgerBackup {
    val ledger = rows.next() ?: throw CsvImportException("账本备份缺少账本信息")
    ledger.requireFields(6)
    val info = CsvLedgerInfo(ledger.positiveId(1), ledger.nonBlank(2), ledger.fields[3], ledger.fields[4],
        ledger.fields[5].takeIf { it.matches(Regex("[0-9a-fA-F]{8}")) }?.toLong(16) ?: ledger.invalid("封面颜色无效"))
    if (ledger.fields[0] != "账本" || info.currency !in LEDGER_CURRENCIES) ledger.invalid("账本信息或币种无效")
    val categories = linkedMapOf<Long, CsvBackupCategory>()
    val assets = mutableListOf<CsvBackupAsset>()
    val history = mutableListOf<CsvBackupSnapshot>()
    val totals = mutableMapOf<AssetKind, Long>()
    while (true) {
        checkCancelled()
        val row = rows.next() ?: break
        val fields = row.fields
        when (fields[0]) {
            "" -> if (fields.size != 1) row.invalid("缺少记录类型")
            "类别" -> {
                row.requireFields(7)
                val id = row.positiveId(1)
                val type = TransactionType.entries.firstOrNull { it.csvLabel == fields[2] } ?: row.invalid("类别收支类型无效")
                val category = CsvBackupCategory(CsvCategory(type, row.nonBlank(3), id), row.nonBlank(4),
                    fields[5].toBooleanStrictOrNull() ?: row.invalid("自定义类别标记无效"),
                    fields[6].toBooleanStrictOrNull() ?: row.invalid("类别启用状态无效"))
                if (categories.put(id, category) != null) row.invalid("类别编号重复")
            }
            "账单" -> {
                row.requireFields(7)
                if (bills.size == MAX_BILLS) row.invalid("一次最多导入 10 万笔账单")
                val category = categories[row.positiveId(2)] ?: row.invalid("找不到账单对应的类别")
                val amount = row.money(3)
                if (amount == 0L) row.invalid("账单金额必须大于 0")
                bills += CsvBill(row.line, row.date(1), category.key, amount, fields[4], row.timestamp(5), row.timestamp(6))
            }
            "资产账户" -> {
                row.requireFields(6)
                val kind = AssetKind.entries.firstOrNull { it.name == fields[2] } ?: row.invalid("资产或负债类型无效")
                val type = AccountType.entries.firstOrNull { it.name == fields[3] } ?: row.invalid("账户类型无效")
                val amount = row.money(4)
                totals[kind] = try { Math.addExact(totals[kind] ?: 0, amount) }
                    catch (_: ArithmeticException) { row.invalid("账户余额合计超出可统计范围") }
                assets += CsvBackupAsset(row.nonBlank(1), kind, type, amount, row.timestamp(5))
            }
            "资产快照" -> {
                row.requireFields(4)
                history += CsvBackupSnapshot(row.timestamp(1), row.money(2), row.money(3))
            }
            else -> row.invalid("无法识别记录类型「${fields[0].take(40)}」")
        }
    }
    return CsvLedgerBackup(info, categories.values.toList(), assets, history)
}

private data class CsvRow(val line: Int, val fields: List<String>) {
    fun invalid(reason: String): Nothing = throw CsvImportException("第 $line 行 · $reason")
    fun requireFields(count: Int) { if (fields.size != count) invalid("「${fields[0]}」应有 $count 列") }
    fun nonBlank(index: Int) = fields[index].takeIf { it.isNotBlank() } ?: invalid("必填字段为空")
    fun positiveId(index: Int) = fields[index].toLongOrNull()?.takeIf { it > 0 } ?: invalid("编号无效")
    fun timestamp(index: Int) = fields[index].toLongOrNull()?.takeIf { it >= 0 } ?: invalid("时间戳无效")
    fun money(index: Int) = parseAccountAmount(fields[index]).takeUnless { ',' in fields[index] } ?: invalid("金额格式无效")
    fun date(index: Int): LocalDate {
        val value = fields[index]
        if (!csvDate.matches(value)) invalid("日期必须使用 yyyy-MM-dd 格式")
        return try { LocalDate.parse(value).takeIf { it.year > 0 } ?: invalid("年份必须大于 0000") }
        catch (_: DateTimeParseException) { invalid("请输入有效的日期") }
    }

    fun toBill(): CsvBill {
        fun invalid(field: String, reason: String): Nothing = throw CsvImportException("第 $line 行 $field · $reason")
        if (fields.size != 5) invalid("列数", "每笔账单必须有五列，空备注也要保留最后一列")
        val dateText = fields[0].trim()
        if (!csvDate.matches(dateText)) invalid("日期", "请使用 yyyy-MM-dd 格式")
        val date = try { LocalDate.parse(dateText) } catch (_: DateTimeParseException) {
            invalid("日期", "请输入有效的日期")
        }
        if (date.year == 0) invalid("日期", "年份必须大于 0000")
        val type = TransactionType.entries.firstOrNull { it.csvLabel == fields[1].trim() }
            ?: invalid("类型", "只能填写收入或支出")
        val name = fields[2].trim()
        if (name.isEmpty()) invalid("类别", "请填写类别名称")
        val amountText = fields[3].trim()
        val amount = parseAccountAmount(amountText).takeUnless { ',' in amountText }
        if (amount == null || amount <= 0) invalid("金额", "请输入大于 0 且最多两位小数的金额，例如 32.50")
        return CsvBill(line, date, CsvCategory(type, name), amount, fields[4])
    }
}

private class CsvRows(private val reader: Reader) {
    var maxColumns = 5
    private var character = reader.read().let { if (it == '\uFEFF'.code) reader.read() else it }
    private var physicalLine = 1
    private var consumed = 0

    fun next(): CsvRow? {
        if (character == -1) return null
        val startLine = physicalLine
        val fields = mutableListOf<String>()
        do {
            if (fields.isNotEmpty()) advance() // comma
            if (fields.size == maxColumns) {
                val limit = if (maxColumns == 5) "五" else maxColumns.toString()
                throw CsvImportException("第 $startLine 行列数超过${limit}列，请检查逗号和引号")
            }
            fields += readField(startLine)
        } while (character == ','.code)
        when (character) {
            '\r'.code -> {
                advance()
                if (character == '\n'.code) advance()
                physicalLine++
            }
            '\n'.code -> { advance(); physicalLine++ }
        }
        return CsvRow(startLine, fields)
    }

    private fun readField(startLine: Int): String = buildString {
        fun syntax(message: String): Nothing = throw CsvImportException("第 $startLine 行 CSV 格式错误 · $message")
        if (character == '"'.code) {
            advance()
            while (true) {
                when (character) {
                    -1 -> syntax("双引号未闭合")
                    '"'.code -> {
                        advance()
                        if (character != '"'.code) break
                        append('"')
                        advance()
                    }
                    '\r'.code -> {
                        append('\r')
                        advance()
                        if (character == '\n'.code) { append('\n'); advance() }
                        physicalLine++
                    }
                    '\n'.code -> { append('\n'); advance(); physicalLine++ }
                    else -> { append(character.toChar()); advance() }
                }
                if (length > MAX_FIELD_LENGTH) syntax("单个字段内容过长")
            }
            if (!atDelimiter()) syntax("结束引号后应为逗号、换行或文件结尾")
        } else {
            while (!atDelimiter()) {
                if (character == '"'.code) syntax("字段内的双引号必须转义")
                append(character.toChar())
                advance()
                if (length > MAX_FIELD_LENGTH) syntax("单个字段内容过长")
            }
        }
    }

    private fun atDelimiter(): Boolean = when (character) {
        -1, ','.code, '\n'.code, '\r'.code -> true
        else -> false
    }

    private fun advance() {
        if (++consumed > 8_000_000) throw CsvImportException("CSV 内容过大，请拆成多个文件导入")
        character = reader.read()
    }
}
