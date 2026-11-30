package com.yuanbao.ledger.data.repository

import androidx.room.invalidationTrackerFlow
import androidx.room.withTransaction
import com.yuanbao.ledger.data.local.writeTransactionCsvSnapshot
import java.io.Writer
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetDao
import com.yuanbao.ledger.data.local.AssetEntity
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AssetSnapshotDao
import com.yuanbao.ledger.data.local.AssetSnapshotEntity
import com.yuanbao.ledger.data.local.BudgetEntity
import com.yuanbao.ledger.data.local.CategoryDao
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerDao
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.MemoHistoryEntity
import com.yuanbao.ledger.data.local.TransactionDao
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionRow
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.Category
import com.yuanbao.ledger.domain.CategoryRepository
import com.yuanbao.ledger.domain.BudgetRepository
import com.yuanbao.ledger.domain.BudgetOverview
import com.yuanbao.ledger.domain.BudgetState
import com.yuanbao.ledger.domain.CategoryBudget
import com.yuanbao.ledger.domain.Asset
import com.yuanbao.ledger.domain.AssetSnapshot
import com.yuanbao.ledger.domain.AssetRepository
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.LedgerRepository
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.TransactionInput
import com.yuanbao.ledger.domain.TransactionRepository
import com.yuanbao.ledger.domain.LEDGER_CURRENCIES
import com.yuanbao.ledger.domain.ledgerCurrency
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomLedgerRepository @Inject constructor(
    private val database: AppDatabase,
    private val ledgerDao: LedgerDao,
    private val categoryDao: CategoryDao
) : LedgerRepository {
    override fun observeSelectedLedger(): Flow<Ledger?> = ledgerDao.observeSelected().map { entity ->
        entity?.toDomain()
    }

    override fun observeLedgers(): Flow<List<Ledger>> = ledgerDao.observeAll().map { items -> items.map { it.toDomain() } }

    override fun observeHasAmounts(ledgerId: Long): Flow<Boolean> = ledgerDao.observeHasAmounts(ledgerId)

    override suspend fun ensureDefaultLedger() {
        database.withTransaction {
            ensureSelectedLedger()
            defaultCategories.groupBy { it.type }.forEach { (type, defaults) ->
                val existing = categoryDao.getGlobalForType(type)
                val existingNames = existing.mapTo(mutableSetOf()) { it.name }
                val nextOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
                val missing = defaults.filterNot { it.name in existingNames }.mapIndexed { index, category ->
                    category.copy(sortOrder = if (existing.isEmpty()) category.sortOrder else nextOrder + index)
                }
                if (missing.isNotEmpty()) categoryDao.insertAll(missing)
            }
        }
    }

    override suspend fun createLedger(input: LedgerInput): Long {
        require(input.name.isNotBlank()) { "账本名称不能为空" }
        require(input.currencyCode in LEDGER_CURRENCIES) { "请选择支持的账本币种" }
        return database.withTransaction {
            ledgerDao.insert(LedgerEntity(name = input.name.trim(), note = input.note.trim(), coverColor = input.coverColor, currencyCode = input.currencyCode))
        }
    }

    override suspend fun updateLedger(ledgerId: Long, input: LedgerInput) {
        require(input.name.isNotBlank()) { "账本名称不能为空" }
        database.withTransaction {
            val currentCode = ledgerDao.getCurrencyCode(ledgerId) ?: error("账本已不存在")
            if (input.currencyCode != currentCode) {
                require(input.currencyCode in LEDGER_CURRENCIES) { "请选择支持的账本币种" }
                check(!ledgerDao.hasAmounts(ledgerId)) { "已有金额记录，币种不可修改" }
            }
            ledgerDao.updateDetails(ledgerId, input.name.trim(), input.note.trim(), input.coverColor, input.currencyCode)
        }
    }

    override suspend fun deleteLedger(ledgerId: Long) {
        database.withTransaction {
            // A custom category cannot be deleted while its transactions still reference it.
            database.transactionDao().deleteForLedger(ledgerId)
            database.memoHistoryDao().deleteForLedger(ledgerId)
            check(ledgerDao.delete(ledgerId) == 1) { "账本已不存在" }
            ensureSelectedLedger()
        }
    }

    override suspend fun selectLedger(ledgerId: Long): Boolean = database.withTransaction {
        if (ledgerDao.getCurrencyCode(ledgerId) == null) return@withTransaction false
        ledgerDao.clearSelection()
        ledgerDao.select(ledgerId)
        true
    }

    private suspend fun ensureSelectedLedger() {
        if (ledgerDao.getSelected() != null) return
        val remaining = ledgerDao.firstLedgerId()
        if (remaining == null) ledgerDao.insert(LedgerEntity(name = "个人", isSelected = true))
        else ledgerDao.select(remaining)
    }

    private fun LedgerEntity.toDomain() = Ledger(id, name, note, coverColor, currencyCode, isSelected)

    private val defaultCategories = listOf(
        CategoryEntity(name = "餐饮", type = TransactionType.EXPENSE, iconKey = "餐", sortOrder = 1),
        CategoryEntity(name = "饮料", type = TransactionType.EXPENSE, iconKey = "饮", sortOrder = 2),
        CategoryEntity(name = "购物", type = TransactionType.EXPENSE, iconKey = "购", sortOrder = 3),
        CategoryEntity(name = "日用", type = TransactionType.EXPENSE, iconKey = "日", sortOrder = 4),
        CategoryEntity(name = "交通", type = TransactionType.EXPENSE, iconKey = "行", sortOrder = 5),
        CategoryEntity(name = "蔬菜", type = TransactionType.EXPENSE, iconKey = "菜", sortOrder = 6),
        CategoryEntity(name = "水果", type = TransactionType.EXPENSE, iconKey = "果", sortOrder = 7),
        CategoryEntity(name = "零食", type = TransactionType.EXPENSE, iconKey = "零", sortOrder = 8),
        CategoryEntity(name = "运动", type = TransactionType.EXPENSE, iconKey = "运", sortOrder = 9),
        CategoryEntity(name = "娱乐", type = TransactionType.EXPENSE, iconKey = "乐", sortOrder = 10),
        CategoryEntity(name = "通讯", type = TransactionType.EXPENSE, iconKey = "讯", sortOrder = 11),
        CategoryEntity(name = "服饰", type = TransactionType.EXPENSE, iconKey = "衣", sortOrder = 12),
        CategoryEntity(name = "美容", type = TransactionType.EXPENSE, iconKey = "美", sortOrder = 13),
        CategoryEntity(name = "住房", type = TransactionType.EXPENSE, iconKey = "住", sortOrder = 14),
        CategoryEntity(name = "居家", type = TransactionType.EXPENSE, iconKey = "居", sortOrder = 15),
        CategoryEntity(name = "孩子", type = TransactionType.EXPENSE, iconKey = "孩", sortOrder = 16),
        CategoryEntity(name = "长辈", type = TransactionType.EXPENSE, iconKey = "长", sortOrder = 17),
        CategoryEntity(name = "社交", type = TransactionType.EXPENSE, iconKey = "社", sortOrder = 18),
        CategoryEntity(name = "旅行", type = TransactionType.EXPENSE, iconKey = "旅", sortOrder = 19),
        CategoryEntity(name = "烟酒", type = TransactionType.EXPENSE, iconKey = "酒", sortOrder = 20),
        CategoryEntity(name = "数码", type = TransactionType.EXPENSE, iconKey = "数", sortOrder = 21),
        CategoryEntity(name = "汽车", type = TransactionType.EXPENSE, iconKey = "车", sortOrder = 22),
        CategoryEntity(name = "医疗", type = TransactionType.EXPENSE, iconKey = "医", sortOrder = 23),
        CategoryEntity(name = "书籍", type = TransactionType.EXPENSE, iconKey = "书", sortOrder = 24),
        CategoryEntity(name = "学习", type = TransactionType.EXPENSE, iconKey = "学", sortOrder = 25),
        CategoryEntity(name = "宠物", type = TransactionType.EXPENSE, iconKey = "宠", sortOrder = 26),
        CategoryEntity(name = "礼金", type = TransactionType.EXPENSE, iconKey = "礼", sortOrder = 27),
        CategoryEntity(name = "礼物", type = TransactionType.EXPENSE, iconKey = "礼", sortOrder = 28),
        CategoryEntity(name = "办公", type = TransactionType.EXPENSE, iconKey = "办", sortOrder = 29),
        CategoryEntity(name = "维修", type = TransactionType.EXPENSE, iconKey = "修", sortOrder = 30),
        CategoryEntity(name = "捐赠", type = TransactionType.EXPENSE, iconKey = "捐", sortOrder = 31),
        CategoryEntity(name = "彩票", type = TransactionType.EXPENSE, iconKey = "彩", sortOrder = 32),
        CategoryEntity(name = "亲友", type = TransactionType.EXPENSE, iconKey = "亲", sortOrder = 33),
        CategoryEntity(name = "快递", type = TransactionType.EXPENSE, iconKey = "递", sortOrder = 34),
        CategoryEntity(name = "花呗还款", type = TransactionType.EXPENSE, iconKey = "还", sortOrder = 35),
        CategoryEntity(name = "设置", type = TransactionType.EXPENSE, iconKey = "设", sortOrder = 36),
        CategoryEntity(name = "工资", type = TransactionType.INCOME, iconKey = "薪", sortOrder = 1),
        CategoryEntity(name = "兼职", type = TransactionType.INCOME, iconKey = "兼", sortOrder = 2),
        CategoryEntity(name = "理财", type = TransactionType.INCOME, iconKey = "财", sortOrder = 3),
        CategoryEntity(name = "礼金", type = TransactionType.INCOME, iconKey = "礼", sortOrder = 4),
        CategoryEntity(name = "其它", type = TransactionType.INCOME, iconKey = "其", sortOrder = 5),
        CategoryEntity(name = "设置", type = TransactionType.INCOME, iconKey = "设", sortOrder = 6)
    )
}

@Singleton
class RoomCategoryRepository @Inject constructor(
    private val database: AppDatabase,
    private val dao: CategoryDao
) : CategoryRepository {
    override fun observeCategories(ledgerId: Long, type: TransactionType): Flow<List<Category>> =
        dao.observeForLedger(ledgerId, type).map { list -> list.map { it.toDomain() } }

    override fun observeManagedCategories(ledgerId: Long, type: TransactionType): Flow<List<Category>> =
        dao.observeManagedForLedger(ledgerId, type).map { list -> list.map { it.toDomain() } }

    override suspend fun addCategory(ledgerId: Long, type: TransactionType, name: String, iconKey: String): Long {
        require(name.isNotBlank()) { "类别名称不能为空" }
        require(iconKey.isNotBlank()) { "请选择类别图标" }
        return dao.insert(CategoryEntity(
            ledgerId = ledgerId,
            name = name.trim(),
            type = type,
            iconKey = iconKey,
            sortOrder = dao.nextSortOrder(ledgerId, type),
            isCustom = true
        ))
    }

    override suspend fun moveCategory(ledgerId: Long, type: TransactionType, categoryId: Long, offset: Int) {
        database.withTransaction {
            val categories = dao.getForLedger(ledgerId, type)
            val index = categories.indexOfFirst { it.id == categoryId }
            val reordered = moveItem(categories, index, offset)
            if (reordered == categories) return@withTransaction
            reordered.forEachIndexed { position, category ->
                dao.updateSortOrder(category.id, position + 1)
            }
        }
    }

    override suspend fun setCategoryEnabled(ledgerId: Long, type: TransactionType, categoryId: Long, enabled: Boolean) {
        check(dao.setEnabled(ledgerId, type, categoryId, enabled) == 1) { "类别不存在" }
    }
}

private fun CategoryEntity.toDomain() = Category(id, name, iconKey, type, isEnabled, isCustom)

internal fun <T> moveItem(items: List<T>, fromIndex: Int, offset: Int): List<T> {
    if (fromIndex !in items.indices || offset == 0) return items
    val targetIndex = (fromIndex + offset).coerceIn(items.indices)
    if (targetIndex == fromIndex) return items
    return items.toMutableList().apply { add(targetIndex, removeAt(fromIndex)) }
}

@Singleton
class RoomTransactionRepository @Inject constructor(
    private val database: AppDatabase,
    private val transactionDao: TransactionDao
) : TransactionRepository {
    override fun observeTransaction(ledgerId: Long, transactionId: Long): Flow<TransactionDetail?> =
        transactionDao.observeOne(ledgerId, transactionId).map { it?.toDomain() }

    override fun observeDayCounts(ledgerId: Long, end: LocalDate) = transactionDao.observeDayCounts(ledgerId, end)

    override fun observeYearSummaries(ledgerId: Long) = transactionDao.observeYearSummaries(ledgerId)

    override fun observeTransactions(ledgerId: Long, start: LocalDate, end: LocalDate): Flow<List<TransactionDetail>> =
        transactionDao.observeInRange(ledgerId, start, end).map { rows -> rows.map(TransactionRow::toDomain) }

    override fun observeMemoHistory(ledgerId: Long, categoryId: Long): Flow<List<String>> =
        database.memoHistoryDao().observeRecent(ledgerId, categoryId)

    override suspend fun addTransaction(input: TransactionInput): Long = database.withTransaction {
        validateInput(input)
        val id = transactionDao.insert(TransactionEntity(
            ledgerId = input.ledgerId, categoryId = input.categoryId, type = input.type,
            amountInFen = input.amountInFen, note = input.note.trim(), occurredAt = input.occurredAt
        ))
        rememberMemo(input)
        id
    }

    override suspend fun updateTransaction(transactionId: Long, input: TransactionInput) {
        database.withTransaction {
            val existing = transactionDao.getOne(input.ledgerId, transactionId) ?: error("账单不存在或已删除")
            validateInput(input, existing)
            check(transactionDao.update(input.ledgerId, transactionId, input.categoryId, input.type,
                input.amountInFen, input.note.trim(), input.occurredAt, System.currentTimeMillis()) == 1)
            rememberMemo(input)
        }
    }

    override suspend fun deleteTransaction(ledgerId: Long, transactionId: Long) {
        check(transactionDao.delete(ledgerId, transactionId) == 1) { "账单不存在或已删除" }
    }

    private suspend fun validateInput(input: TransactionInput, existing: TransactionEntity? = null) {
        require(input.amountInFen > 0) { "金额必须大于 0" }
        database.validateCurrencyAmount(input.ledgerId, input.amountInFen, existing?.amountInFen)
        val category = database.categoryDao().getManagedForLedger(input.ledgerId, input.type)
            .firstOrNull { it.id == input.categoryId } ?: error("请选择当前账本的有效类别")
        require(category.isEnabled || category.id == existing?.categoryId) { "该类别已停用，请选择其他类别" }
    }

    private suspend fun rememberMemo(input: TransactionInput) {
        if (input.note.isNotBlank()) {
            database.memoHistoryDao().insert(MemoHistoryEntity(
                ledgerId = input.ledgerId, categoryId = input.categoryId, content = input.note.trim()
            ))
            database.memoHistoryDao().trim(input.ledgerId, input.categoryId)
        }
    }

    override suspend fun getAllTransactions(ledgerId: Long): List<TransactionDetail> =
        transactionDao.getAllForLedger(ledgerId).map(TransactionRow::toDomain)

    override fun writeCsvSnapshot(ledgerId: Long, currencyCode: String, output: Writer, checkActive: () -> Unit) {
        database.writeTransactionCsvSnapshot(ledgerId, currencyCode, output, checkActive)
    }
}

internal fun TransactionRow.toDomain() =
    TransactionDetail(id, categoryId, categoryName, iconKey, type, amountInFen, note, occurredAt)

@Singleton
class RoomBudgetRepository @Inject constructor(private val database: AppDatabase) : BudgetRepository {
    private val dao get() = database.budgetDao()

    override fun observeOverview(ledgerId: Long, month: YearMonth, annual: Boolean): Flow<BudgetOverview> {
        val year = Year.of(month.year)
        val periodKey = if (annual) annualKey(year) else month.toString()
        val start = if (annual) year.atDay(1) else month.atDay(1)
        val end = if (annual) year.atMonth(12).atEndOfMonth() else month.atEndOfMonth()
        return database.invalidationTrackerFlow("budgets", "categories", "transactions").conflate()
            .map {
                database.withTransaction {
                    val limits = dao.readPeriodLimits(ledgerId, periodKey)
                    val available = database.categoryDao().getForLedger(ledgerId, TransactionType.EXPENSE)
                        .map { it.toDomain() }
                    val names = available.associateBy({ it.id }, { it.name })
                    val spent = dao.readExpenseTotals(ledgerId, start, end).associate { it.categoryId to it.amountInFen }
                    val categoryBudgets = limits.mapNotNull { limit ->
                        val categoryId = limit.categoryId ?: return@mapNotNull null
                        val name = names[categoryId] ?: return@mapNotNull null
                        CategoryBudget(categoryId, name, limit.amountInFen, spent[categoryId] ?: 0L)
                    }
                    BudgetOverview(
                        BudgetState(limits.firstOrNull { it.categoryId == null }?.amountInFen, spent.values.sum()),
                        categoryBudgets,
                        available
                    )
                }
            }.distinctUntilChanged()
    }

    override fun observeMonthlyBudget(ledgerId: Long, month: java.time.YearMonth): Flow<Long?> =
        dao.observeMonthlyBudget(ledgerId, month.toString()).map { it?.amountInFen }

    override suspend fun setMonthlyBudget(ledgerId: Long, month: java.time.YearMonth, amountInFen: Long) {
        saveBudget(BudgetEntity(id = "$ledgerId-${month}", ledgerId = ledgerId, month = month.toString(), amountInFen = amountInFen))
    }

    override fun observeAnnualBudget(ledgerId: Long, year: java.time.Year): Flow<Long?> =
        dao.observeMonthlyBudget(ledgerId, annualKey(year)).map { it?.amountInFen }

    override suspend fun setAnnualBudget(ledgerId: Long, year: java.time.Year, amountInFen: Long) {
        val key = annualKey(year)
        saveBudget(BudgetEntity(id = "$ledgerId-$key", ledgerId = ledgerId, month = key, amountInFen = amountInFen))
    }

    override fun observeCategoryBudgets(ledgerId: Long, month: java.time.YearMonth): Flow<List<Pair<Long, Long>>> =
        dao.observeCategoryBudgets(ledgerId, month.toString()).map { items ->
            items.mapNotNull { entity -> entity.categoryId?.let { it to entity.amountInFen } }
        }

    override suspend fun setCategoryBudget(ledgerId: Long, month: java.time.YearMonth, categoryId: Long, amountInFen: Long) {
        saveBudget(BudgetEntity(
            id = "$ledgerId-$month-category-$categoryId",
            ledgerId = ledgerId,
            month = month.toString(),
            categoryId = categoryId,
            amountInFen = amountInFen
        ))
    }

    override fun observeAnnualCategoryBudgets(ledgerId: Long, year: java.time.Year): Flow<List<Pair<Long, Long>>> =
        dao.observeCategoryBudgets(ledgerId, annualKey(year)).map { items ->
            items.mapNotNull { entity -> entity.categoryId?.let { it to entity.amountInFen } }
        }

    override suspend fun setAnnualCategoryBudget(ledgerId: Long, year: java.time.Year, categoryId: Long, amountInFen: Long) {
        val key = annualKey(year)
        saveBudget(BudgetEntity(
            id = "$ledgerId-$key-category-$categoryId",
            ledgerId = ledgerId,
            month = key,
            categoryId = categoryId,
            amountInFen = amountInFen
        ))
    }

    private suspend fun saveBudget(budget: BudgetEntity) = database.withTransaction {
        require(budget.amountInFen > 0) { "预算金额必须大于 0" }
        database.validateCurrencyAmount(budget.ledgerId, budget.amountInFen, dao.getAmount(budget.id))
        dao.upsert(budget)
    }

    private fun annualKey(year: java.time.Year) = "${year}-annual"
}

@Singleton
class RoomAssetRepository @Inject constructor(
    private val database: AppDatabase,
    private val dao: AssetDao,
    private val snapshotDao: AssetSnapshotDao
) : AssetRepository {
    override fun observeAssets(ledgerId: Long): Flow<List<Asset>> = dao.observeForLedger(ledgerId).map { list ->
        list.map { Asset(it.id, it.name, it.kind, it.balanceInFen, it.createdAt, it.accountType) }
    }

    override fun observeAssetHistory(ledgerId: Long): Flow<List<AssetSnapshot>> =
        snapshotDao.observeForLedger(ledgerId).map { snapshots ->
            snapshots.map { AssetSnapshot(it.capturedAt, it.totalAssetsInFen, it.totalLiabilitiesInFen) }
        }

    override suspend fun addAsset(ledgerId: Long, name: String, kind: AssetKind, balanceInFen: Long, accountType: AccountType): Long {
        require(name.isNotBlank()) { "资产名称不能为空" }
        require(balanceInFen >= 0) { "金额不能小于 0" }
        return database.withTransaction {
            database.validateCurrencyAmount(ledgerId, balanceInFen)
            val id = dao.insert(AssetEntity(ledgerId = ledgerId, name = name.trim(), kind = kind, balanceInFen = balanceInFen, accountType = accountType))
            recordSnapshot(ledgerId)
            id
        }
    }

    override suspend fun updateAsset(ledgerId: Long, assetId: Long, name: String, kind: AssetKind, balanceInFen: Long, accountType: AccountType?) {
        require(name.isNotBlank()) { "资产名称不能为空" }
        require(balanceInFen >= 0) { "金额不能小于 0" }
        database.withTransaction {
            val existing = dao.getForLedger(ledgerId).firstOrNull { it.id == assetId }
                ?: error("资产记录不存在")
            database.validateCurrencyAmount(ledgerId, balanceInFen, existing.balanceInFen)
            dao.update(existing.copy(name = name.trim(), kind = kind, balanceInFen = balanceInFen, accountType = accountType ?: existing.accountType))
            recordSnapshot(ledgerId)
        }
    }

    override suspend fun deleteAsset(ledgerId: Long, assetId: Long) {
        database.withTransaction {
            val existing = dao.getForLedger(ledgerId).firstOrNull { it.id == assetId }
                ?: error("资产记录不存在")
            dao.delete(existing)
            recordSnapshot(ledgerId)
        }
    }

    private suspend fun recordSnapshot(ledgerId: Long) {
        val assets = dao.getForLedger(ledgerId)
        snapshotDao.insert(AssetSnapshotEntity(
            ledgerId = ledgerId,
            capturedAt = System.currentTimeMillis(),
            totalAssetsInFen = assets.filter { it.kind == AssetKind.ASSET }.sumOf { it.balanceInFen },
            totalLiabilitiesInFen = assets.filter { it.kind == AssetKind.LIABILITY }.sumOf { it.balanceInFen }
        ))
    }
}

private suspend fun AppDatabase.validateCurrencyAmount(ledgerId: Long, amount: Long, existing: Long? = null) {
    if (amount == existing) return
    val code = ledgerDao().getCurrencyCode(ledgerId) ?: error("账本已不存在")
    val currency = ledgerCurrency(code)
    require(currency.accepts(amount)) { currency.precisionHint }
}
