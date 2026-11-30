package com.yuanbao.ledger.domain

import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.AccountType
import kotlinx.coroutines.flow.Flow
import java.io.Writer
import java.time.LocalDate
import java.time.YearMonth

interface LedgerRepository {
    fun observeSelectedLedger(): Flow<Ledger?>
    fun observeLedgers(): Flow<List<Ledger>>
    fun observeHasAmounts(ledgerId: Long): Flow<Boolean>
    suspend fun ensureDefaultLedger()
    suspend fun createLedger(input: LedgerInput): Long
    suspend fun updateLedger(ledgerId: Long, input: LedgerInput)
    suspend fun deleteLedger(ledgerId: Long)
    suspend fun selectLedger(ledgerId: Long): Boolean
}

interface CategoryRepository {
    fun observeCategories(ledgerId: Long, type: TransactionType): Flow<List<Category>>
    fun observeManagedCategories(ledgerId: Long, type: TransactionType): Flow<List<Category>>
    suspend fun addCategory(ledgerId: Long, type: TransactionType, name: String, iconKey: String): Long
    suspend fun moveCategory(ledgerId: Long, type: TransactionType, categoryId: Long, offset: Int)
    suspend fun setCategoryEnabled(ledgerId: Long, type: TransactionType, categoryId: Long, enabled: Boolean)
}

interface TransactionRepository {
    fun observeTransaction(ledgerId: Long, transactionId: Long): Flow<TransactionDetail?>
    fun observeDayCounts(ledgerId: Long, end: LocalDate): Flow<List<TransactionDayCount>>
    fun observeYearSummaries(ledgerId: Long): Flow<List<YearBillSummary>>
    fun observeTransactions(ledgerId: Long, start: LocalDate, end: LocalDate): Flow<List<TransactionDetail>>
    fun observeMemoHistory(ledgerId: Long, categoryId: Long): Flow<List<String>>
    suspend fun addTransaction(input: TransactionInput): Long
    suspend fun updateTransaction(transactionId: Long, input: TransactionInput)
    suspend fun deleteTransaction(ledgerId: Long, transactionId: Long)
    suspend fun getAllTransactions(ledgerId: Long): List<TransactionDetail>
    /** Writes one ledger snapshot on the caller's background thread without retaining the whole ledger. */
    fun writeCsvSnapshot(ledgerId: Long, currencyCode: String, output: Writer, checkActive: () -> Unit)
}

interface BudgetRepository {
    fun observeOverview(ledgerId: Long, month: YearMonth, annual: Boolean): Flow<BudgetOverview>
    fun observeMonthlyBudget(ledgerId: Long, month: java.time.YearMonth): Flow<Long?>
    suspend fun setMonthlyBudget(ledgerId: Long, month: java.time.YearMonth, amountInFen: Long)
    fun observeAnnualBudget(ledgerId: Long, year: java.time.Year): Flow<Long?>
    suspend fun setAnnualBudget(ledgerId: Long, year: java.time.Year, amountInFen: Long)
    fun observeCategoryBudgets(ledgerId: Long, month: java.time.YearMonth): Flow<List<Pair<Long, Long>>>
    suspend fun setCategoryBudget(ledgerId: Long, month: java.time.YearMonth, categoryId: Long, amountInFen: Long)
    fun observeAnnualCategoryBudgets(ledgerId: Long, year: java.time.Year): Flow<List<Pair<Long, Long>>>
    suspend fun setAnnualCategoryBudget(ledgerId: Long, year: java.time.Year, categoryId: Long, amountInFen: Long)
}

interface AssetRepository {
    fun observeAssets(ledgerId: Long): Flow<List<Asset>>
    fun observeAssetHistory(ledgerId: Long): Flow<List<AssetSnapshot>>
    suspend fun addAsset(ledgerId: Long, name: String, kind: AssetKind, balanceInFen: Long, accountType: AccountType = AccountType.legacy(kind)): Long
    suspend fun updateAsset(ledgerId: Long, assetId: Long, name: String, kind: AssetKind, balanceInFen: Long, accountType: AccountType? = null)
    suspend fun deleteAsset(ledgerId: Long, assetId: Long)
}

interface SettingsRepository {
    fun defaultTransactionType(): TransactionType
    fun setDefaultTransactionType(type: TransactionType)
    fun themeColor(): Long
    fun setThemeColor(color: Long)
}
