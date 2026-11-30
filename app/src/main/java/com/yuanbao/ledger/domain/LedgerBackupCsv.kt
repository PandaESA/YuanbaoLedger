package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AssetKind
import java.io.Writer
import java.time.LocalDate

internal const val LEDGER_BACKUP_MARKER = "元宝记账CSV"
internal const val LEDGER_BACKUP_VERSION = "v2"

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

internal fun writeLedgerBackupCsv(output: Writer, backup: CsvLedgerBackup, bills: List<CsvBill>) {
    fun row(vararg fields: Any) {
        fields.forEachIndexed { index, field ->
            if (index != 0) output.append(',')
            output.append('"').append(field.toString().replace("\"", "\"\"")).append('"')
        }
        output.append('\n')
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
