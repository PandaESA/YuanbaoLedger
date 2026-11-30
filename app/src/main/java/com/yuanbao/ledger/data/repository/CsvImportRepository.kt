package com.yuanbao.ledger.data.repository

import androidx.room.withTransaction
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetEntity
import com.yuanbao.ledger.data.local.AssetSnapshotEntity
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.CsvExistingBill
import com.yuanbao.ledger.data.local.CsvImportBatch
import com.yuanbao.ledger.data.local.MemoHistoryEntity
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.CsvBill
import com.yuanbao.ledger.domain.CsvBillTotals
import com.yuanbao.ledger.domain.CsvCategory
import com.yuanbao.ledger.domain.CsvImportException
import com.yuanbao.ledger.domain.CsvLedgerBackup
import com.yuanbao.ledger.domain.LEDGER_CURRENCIES
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.ParsedBillCsv
import com.yuanbao.ledger.domain.csvLabel
import com.yuanbao.ledger.domain.ledgerCurrency
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters.previousOrSame
import javax.inject.Inject

internal sealed interface CsvImportTarget {
    val currency: String

    data class Existing(val id: Long, val name: String, override val currency: String) : CsvImportTarget {
        constructor(ledger: Ledger) : this(ledger.id, ledger.name, ledger.currencyCode)
    }

    data class New(val name: String = "", override val currency: String = "CNY") : CsvImportTarget
}

internal data class CsvDestinationCategory(val id: Long, val key: CsvCategory, val isCustom: Boolean, val isEnabled: Boolean)

internal sealed interface CsvCategoryChoice {
    data class Existing(val id: Long) : CsvCategoryChoice
    data object Create : CsvCategoryChoice
}

internal data class CsvImportReview(
    val duplicateLines: List<Int> = emptyList(), val alreadyImported: Boolean = false, val replacesAssets: Boolean = false
)

internal data class CsvImportResult(
    val ledgerId: Long,
    val currency: String,
    val latestDate: LocalDate,
    val totals: CsvBillTotals,
    val skipped: Int,
    val restoredAssets: Int? = null,
    val restoredSnapshots: Int = 0
)

internal class CsvReviewChanged : Exception("账本数据有变化，请重新核对类别和重复项")

internal class CsvImportRepository @Inject constructor(
    private val database: AppDatabase,
    private val ledgers: RoomLedgerRepository,
    private val categories: RoomCategoryRepository
) {
    private val dao get() = database.csvImportDao()

    suspend fun targetCategories(target: CsvImportTarget): List<CsvDestinationCategory> {
        val categoryDao = database.categoryDao()
        return TransactionType.entries.flatMap { type ->
            when (target) {
                is CsvImportTarget.Existing -> categoryDao.getManagedForLedger(target.id, type)
                is CsvImportTarget.New -> categoryDao.getGlobalForType(type)
            }.filter { it.isCustom || it.name != "设置" }.map {
                CsvDestinationCategory(it.id, CsvCategory(type, it.name), it.isCustom, it.isEnabled)
            }
        }
    }

    suspend fun review(
        target: CsvImportTarget,
        file: ParsedBillCsv,
        choices: Map<CsvCategory, CsvCategoryChoice>
    ): CsvImportReview = database.withTransaction {
        val ledgerId = (target as? CsvImportTarget.Existing)?.id
        if (ledgerId != null && dao.hasBatch(ledgerId, file.fingerprint)) return@withTransaction CsvImportReview(alreadyImported = true)
        validateTarget(file, target, ledgerId)
        if (ledgerId == null) return@withTransaction CsvImportReview()
        val resolved = file.backup?.let { backupChoices(ledgerId, it) } ?: choices
        val first = file.bills.minOfOrNull { it.date }
        val last = file.bills.maxOfOrNull { it.date }
        val existing = if (first == null || last == null) emptyList() else dao.existingBills(ledgerId, first, last)
        compareBills(file.bills, resolved, existing).copy(replacesAssets = needsAssetReplacement(ledgerId, file.backup))
    }

    suspend fun commit(
        target: CsvImportTarget,
        file: ParsedBillCsv,
        choices: Map<CsvCategory, CsvCategoryChoice>,
        reviewed: CsvImportReview,
        skipDuplicates: Boolean,
        replaceAssets: Boolean = false
    ): CsvImportResult = database.withTransaction {
        val targetId = (target as? CsvImportTarget.Existing)?.id
        if (targetId != null && dao.hasBatch(targetId, file.fingerprint)) throw CsvImportException("此文件已导入该账本")
        val current = validateTarget(file, target, targetId)
        val backup = file.backup
        val currency = backup?.info?.currency ?: target.currency
        val resolved = if (backup == null) {
            validateChoices(target, file, choices)
            choices
        } else {
            backupChoices(targetId, backup)
        }

        val firstDate = file.bills.minOfOrNull { it.date }
        val lastDate = file.bills.maxOfOrNull { it.date }
        val existing = if (targetId == null || firstDate == null || lastDate == null) emptyList() else dao.existingBills(
            targetId, firstDate.withDayOfYear(1).minusDays(6), lastDate.withDayOfYear(lastDate.lengthOfYear())
                .let { if (it.year == 9999) it else it.plusDays(6) }
        )
        val replacing = needsAssetReplacement(targetId, backup)
        if (compareBills(file.bills, resolved, existing).copy(replacesAssets = replacing) != reviewed) throw CsvReviewChanged()
        if (replacing && !replaceAssets) throw CsvImportException("请在导入页确认替换目标账本的资产账户和历史")
        val skipped = if (skipDuplicates) reviewed.duplicateLines.toHashSet() else emptySet()
        val included = file.bills.filterNot { it.line in skipped }
        validateReportTotals(included, existing)

        val ledgerId = targetId ?: createLedger(target as CsvImportTarget.New, backup)
        if (backup != null && current != null) {
            database.ledgerDao().updateDetails(ledgerId, current.name, backup.info.note, backup.info.coverColor, currency)
        }
        val neededCategories = included.mapTo(mutableSetOf()) { it.category }
        val originalCategories = backup?.categories.orEmpty().associateBy { it.key }
        val categoryIds = resolved.filterKeys { backup != null || it in neededCategories }.mapValues { (source, choice) ->
            when (choice) {
                is CsvCategoryChoice.Existing -> choice.id
                CsvCategoryChoice.Create -> {
                    val original = originalCategories[source]
                    if (original == null) categories.addCategory(ledgerId, source.type, source.name, "📝")
                    else database.categoryDao().insert(CategoryEntity(ledgerId = ledgerId, name = source.name,
                        type = source.type, iconKey = original.icon, sortOrder = database.categoryDao().nextSortOrder(ledgerId, source.type),
                        isCustom = true, isEnabled = original.enabled))
                }
            }
        }
        val now = System.currentTimeMillis()
        included.chunked(500).forEach { chunk ->
            dao.insertBills(chunk.map { bill ->
                TransactionEntity(ledgerId = ledgerId, categoryId = categoryIds.getValue(bill.category), type = bill.category.type,
                    amountInFen = bill.amountInFen, note = bill.note, occurredAt = bill.date,
                    createdAt = bill.createdAt ?: now, updatedAt = bill.updatedAt ?: now)
            })
        }
        rememberMemos(ledgerId, included, categoryIds, now)
        if (backup != null) restoreAssets(ledgerId, backup, replacing)
        dao.insertBatch(CsvImportBatch(ledgerId, file.fingerprint))
        CsvImportResult(ledgerId, currency, included.maxOfOrNull { it.date } ?: lastDate ?: LocalDate.now(),
            CsvBillTotals.from(included), skipped.size, backup?.assets?.size, backup?.snapshots?.size ?: 0)
    }

    private suspend fun validateTarget(file: ParsedBillCsv, target: CsvImportTarget, id: Long?): LedgerEntity? {
        val current = id?.let { dao.ledger(it) ?: throw CsvImportException("目标账本已不存在，请重新选择") }
        val backup = file.backup
        if (backup != null) {
            if (current != null && current.currencyCode != backup.info.currency && database.ledgerDao().hasAmounts(current.id)) {
                throw CsvImportException("备份币种为 ${backup.info.currency}，含金额的目标账本使用 ${current.currencyCode}。请选择同币种或空账本。")
            }
            return current
        }
        if (current != null && current.currencyCode != target.currency) throw CsvImportException("目标账本币种已变化，请重新选择")
        val currency = ledgerCurrency(target.currency)
        val invalid = file.bills.firstOrNull { !currency.accepts(it.amountInFen) }
        if (invalid != null) throw CsvImportException("第 ${invalid.line} 行 金额 · ${currency.precisionHint}")
        return current
    }

    private suspend fun validateChoices(target: CsvImportTarget, file: ParsedBillCsv, choices: Map<CsvCategory, CsvCategoryChoice>) {
        if (file.bills.mapTo(mutableSetOf()) { it.category } != choices.keys) throw CsvReviewChanged()
        val available = targetCategories(target).filter { it.isEnabled }
        val byId = available.associateBy { it.id }
        val keys = available.mapTo(mutableSetOf()) { it.key }
        choices.forEach { (source, choice) ->
            when (choice) {
                is CsvCategoryChoice.Existing -> if (byId[choice.id]?.key?.type != source.type) throw CsvReviewChanged()
                CsvCategoryChoice.Create -> if (source in keys) throw CsvReviewChanged()
            }
        }
    }

    private suspend fun backupChoices(ledgerId: Long?, backup: CsvLedgerBackup): Map<CsvCategory, CsvCategoryChoice> {
        val dao = database.categoryDao()
        val byName = TransactionType.entries.flatMap { type ->
            if (ledgerId == null) dao.getGlobalForType(type) else dao.getManagedForLedger(ledgerId, type)
        }.groupBy { it.type to it.name }
        val used = mutableSetOf<Long>()
        return backup.categories.associate { source ->
            val match = byName[source.key.type to source.key.name].orEmpty().firstOrNull {
                it.id !in used && it.isEnabled == source.enabled && it.iconKey == source.icon &&
                    (it.isCustom == source.custom || !source.custom && ledgerId != null && it.ledgerId == ledgerId)
            }
            source.key to if (match == null) CsvCategoryChoice.Create else CsvCategoryChoice.Existing(match.id).also { used += match.id }
        }
    }

    private suspend fun needsAssetReplacement(id: Long?, backup: CsvLedgerBackup?): Boolean =
        id != null && backup != null && dao.hasAssetData(id)

    private suspend fun restoreAssets(id: Long, backup: CsvLedgerBackup, replacing: Boolean) {
        val assets = database.assetDao()
        val snapshots = database.assetSnapshotDao()
        if (replacing) {
            assets.deleteForLedger(id)
            snapshots.deleteForLedger(id)
        }
        for (asset in backup.assets) assets.insert(AssetEntity(ledgerId = id, name = asset.name, kind = asset.kind,
            balanceInFen = asset.balance, createdAt = asset.createdAt, accountType = asset.accountType))
        for (snapshot in backup.snapshots) snapshots.insert(AssetSnapshotEntity(ledgerId = id,
            capturedAt = snapshot.capturedAt, totalAssetsInFen = snapshot.assets, totalLiabilitiesInFen = snapshot.liabilities))
    }

    private suspend fun createLedger(target: CsvImportTarget.New, backup: CsvLedgerBackup?): Long {
        val info = backup?.info
        val name = target.name.ifBlank { info?.name.orEmpty() }
        val code = info?.currency ?: target.currency
        if (name.isBlank() || code !in LEDGER_CURRENCIES) throw CsvImportException("请填写新账本名称并选择币种")
        return ledgers.createLedger(LedgerInput(name = name, note = info?.note.orEmpty(),
            coverColor = info?.coverColor ?: LedgerInput(name).coverColor, currencyCode = code))
    }

    private suspend fun rememberMemos(ledgerId: Long, bills: List<CsvBill>, categoryIds: Map<CsvCategory, Long>, now: Long) {
        val history = database.memoHistoryDao()
        val notesByCategory = mutableMapOf<Long, MutableSet<String>>()
        bills.sortedByDescending { it.date }.forEach { bill ->
            val note = bill.note.trim()
            if (note.isNotEmpty()) {
                val id = categoryIds.getValue(bill.category)
                val notes = notesByCategory.getOrPut(id) { linkedSetOf() }
                if (notes.size < 10) notes += note
            }
        }
        notesByCategory.forEach { (id, notes) ->
            notes.forEachIndexed { index, note -> history.insert(MemoHistoryEntity(ledgerId = ledgerId,
                categoryId = id, content = note, lastUsedAt = now - index)) }
            history.trim(ledgerId, id)
        }
    }
}

private data class CsvBillMatch(val date: LocalDate, val type: TransactionType, val id: Long, val amount: Long, val note: String)

private fun compareBills(
    bills: List<CsvBill>,
    choices: Map<CsvCategory, CsvCategoryChoice>,
    existing: List<CsvExistingBill>
): CsvImportReview {
    if (existing.isEmpty()) return CsvImportReview()
    val remaining = HashMap<CsvBillMatch, Int>()
    existing.forEach { bill ->
        val key = CsvBillMatch(bill.occurredAt, bill.type, bill.categoryId, bill.amountInFen, bill.note)
        remaining[key] = (remaining[key] ?: 0) + 1
    }
    val duplicateLines = bills.mapNotNull { bill ->
        val id = (choices[bill.category] as? CsvCategoryChoice.Existing)?.id ?: return@mapNotNull null
        val key = CsvBillMatch(bill.date, bill.category.type, id, bill.amountInFen, bill.note)
        val count = remaining[key] ?: return@mapNotNull null
        if (count == 1) remaining.remove(key) else remaining[key] = count - 1
        bill.line
    }
    return CsvImportReview(duplicateLines)
}

private fun validateReportTotals(bills: List<CsvBill>, existing: List<CsvExistingBill>) {
    val annual = mutableMapOf<Pair<Int, TransactionType>, Long>()
    val weekly = mutableMapOf<Pair<LocalDate, TransactionType>, Long>()
    val monday = previousOrSame(DayOfWeek.MONDAY)
    fun add(current: Long, amount: Long, period: String, type: TransactionType): Long =
        try { Math.addExact(current, amount) } catch (_: ArithmeticException) {
            throw CsvImportException("$period 的${type.csvLabel}合计超出账本可统计范围")
        }

    bills.forEach { bill ->
        val type = bill.category.type
        val year = bill.date.year to type
        val week = bill.date.with(monday) to type
        annual[year] = add(annual[year] ?: 0, bill.amountInFen, "${year.first} 年", type)
        weekly[week] = add(weekly[week] ?: 0, bill.amountInFen, "${week.first} 所在周", type)
    }
    existing.forEach { bill ->
        val year = bill.occurredAt.year to bill.type
        val week = bill.occurredAt.with(monday) to bill.type
        annual[year]?.let { annual[year] = add(it, bill.amountInFen, "${year.first} 年", bill.type) }
        weekly[week]?.let { weekly[week] = add(it, bill.amountInFen, "${week.first} 所在周", bill.type) }
    }
}
