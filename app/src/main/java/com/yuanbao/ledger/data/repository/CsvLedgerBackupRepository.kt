package com.yuanbao.ledger.data.repository

import androidx.room.withTransaction
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.CsvBackupAsset
import com.yuanbao.ledger.domain.CsvBackupCategory
import com.yuanbao.ledger.domain.CsvBackupSnapshot
import com.yuanbao.ledger.domain.CsvBill
import com.yuanbao.ledger.domain.CsvCategory
import com.yuanbao.ledger.domain.CsvImportException
import com.yuanbao.ledger.domain.CsvLedgerBackup
import com.yuanbao.ledger.domain.CsvLedgerInfo
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject

internal data class CsvBackupExport(val backup: CsvLedgerBackup, val bills: List<CsvBill>) {
    fun filename(): String {
        val info = backup.info
        val safeName = info.name.map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }.joinToString("")
            .take(48).trim(' ', '.').ifEmpty { "账本" }
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("uuuu-MM-dd_HHmmss", java.util.Locale.ROOT))
        return "${safeName}_${info.currency}_账本${info.sourceId}_$time.csv"
    }
}

internal class CsvLedgerBackupRepository @Inject constructor(private val database: AppDatabase) {
    suspend fun snapshot(ledgerId: Long): CsvBackupExport = database.withTransaction {
        val ledger = database.csvImportDao().ledger(ledgerId) ?: throw CsvImportException("所选账本已不存在")
        val bills = database.csvImportDao().backupBills(ledgerId)
        val used = bills.mapTo(mutableSetOf()) { it.categoryId }
        val categoryRows = TransactionType.entries.flatMap { database.categoryDao().getManagedForLedger(ledgerId, it) }
            .filter { it.ledgerId == ledgerId || it.id in used }
        val categories = categoryRows.map {
            CsvBackupCategory(CsvCategory(it.type, it.name, it.id), it.iconKey, it.isCustom, it.isEnabled)
        }
        val keys = categories.associateBy { it.key.sourceId }
        val assets = database.assetDao().getForLedger(ledgerId).sortedBy { it.id }.map {
            CsvBackupAsset(it.name, it.kind, it.accountType, it.balanceInFen, it.createdAt)
        }
        val snapshots = database.assetSnapshotDao().getForLedger(ledgerId).map {
            CsvBackupSnapshot(it.capturedAt, it.totalAssetsInFen, it.totalLiabilitiesInFen)
        }
        CsvBackupExport(CsvLedgerBackup(CsvLedgerInfo(ledgerId, ledger.name, ledger.currencyCode, ledger.note, ledger.coverColor),
            categories, assets, snapshots), bills.map { bill ->
            val category = keys[bill.categoryId]?.key ?: throw CsvImportException("账单引用的类别不属于此账本")
            check(category.type == bill.type) { "账单收支类型与类别不一致" }
            CsvBill(0, bill.occurredAt, category, bill.amountInFen, bill.note, bill.createdAt, bill.updatedAt)
        })
    }
}
