package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AssetKind
import java.io.InputStream
import java.io.Writer

internal const val LEDGER_BACKUP_MARKER = "元宝记账CSV"
internal const val LEDGER_BACKUP_VERSION = "v2"

internal object LedgerBackupLimits {
    const val BILLS = 100_000
    const val CHARACTERS = 8_000_000
    const val FIELD = 65_536
    const val LEGACY_BILLS = 125_000
    const val LEGACY_CHARACTERS = 12_000_000
    const val LEGACY_FIELD = 131_072
    const val LEGACY_OTHER_RECORDS = 10_000
}

internal fun backupExportError(reason: String) = CsvImportException(
    "无法导出账本备份：$reason。请保留原账本和已有备份，可另存五列账单 CSV 留档（仅含账单）。"
)

internal fun legacyBackupLimit(reason: String) = CsvImportException(
    "旧版 v2 备份超过恢复上限：$reason。请保留完整原文件；如果原账本仍可打开，请同时保留原账本。"
)

internal data class CsvLedgerInfo(val sourceId: Long, val name: String, val currency: String, val note: String, val coverColor: Long)
internal data class CsvBackupCategory(val key: CsvCategory, val icon: String, val custom: Boolean, val enabled: Boolean)
internal data class CsvBackupAsset(val name: String, val kind: AssetKind, val accountType: AccountType, val balance: Long, val createdAt: Long)
internal data class CsvBackupSnapshot(val capturedAt: Long, val assets: Long, val liabilities: Long)
internal data class CsvLedgerBackup(
    val info: CsvLedgerInfo,
    val categories: List<CsvBackupCategory>,
    val assets: List<CsvBackupAsset>,
    val snapshots: List<CsvBackupSnapshot>
)

internal fun writeLedgerBackupCsv(
    output: Writer,
    backup: CsvLedgerBackup,
    bills: List<CsvBill>,
    checkCancelled: () -> Unit = {}
) {
    if (bills.size > LedgerBackupLimits.BILLS) throw backupExportError("每份最多 10 万笔账单")
    var remaining = LedgerBackupLimits.CHARACTERS
    fun row(vararg fields: Any) {
        checkCancelled()
        val values = fields.map { field ->
            val value = field.toString()
            if (value.length > LedgerBackupLimits.FIELD) throw backupExportError("单个字段最多 65,536 个字符，请核对长备注或名称")
            value
        }
        // Each field adds two quotes and a separator (the last separator is LF).
        remaining -= values.sumOf { 3 + it.length + it.count { char -> char == '"' } }
        if (remaining < 0) throw backupExportError("CSV 最多 800 万个字符，账本内容过大")
        values.joinTo(output, separator = ",", postfix = "\n") { "\"${it.replace("\"", "\"\"")}\"" }
    }
    val info = backup.info
    val money = ledgerCurrency(info.currency)
    row(LEDGER_BACKUP_MARKER, LEDGER_BACKUP_VERSION)
    row("账本", info.sourceId, info.name, info.currency, info.note, info.coverColor.toString(16).padStart(8, '0').uppercase())
    backup.categories.forEach { category ->
        row("类别", requireNotNull(category.key.sourceId), category.key.type.csvLabel, category.key.name,
            category.icon, category.custom, category.enabled)
    }
    bills.forEach { bill ->
        row("账单", bill.date, requireNotNull(bill.category.sourceId), money.number(bill.amountInFen), bill.note,
            requireNotNull(bill.createdAt), requireNotNull(bill.updatedAt))
    }
    backup.assets.forEach { row("资产账户", it.name, it.kind, it.accountType, money.number(it.balance), it.createdAt) }
    backup.snapshots.forEach { row("资产快照", it.capturedAt, money.number(it.assets), money.number(it.liabilities)) }
}

internal fun validateLedgerBackupExport(input: InputStream, checkCancelled: () -> Unit) {
    try {
        val parsed = readTransactionCsv(input, allowLegacyBackup = false, checkCancelled = checkCancelled)
        if (parsed.backup == null) throw CsvImportException("文件缺少 v2 备份标识")
        CsvReportTotals(parsed.bills, checkCancelled)
    } catch (invalid: CsvImportException) {
        throw backupExportError(invalid.message.orEmpty())
    }
}
