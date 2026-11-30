package com.yuanbao.ledger.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomBillReportRepository
import com.yuanbao.ledger.data.repository.RoomChartRepository
import com.yuanbao.ledger.data.repository.RoomDetailRepository
import com.yuanbao.ledger.data.repository.DetailMonth
import com.yuanbao.ledger.data.repository.ChartScope
import com.yuanbao.ledger.domain.Category
import com.yuanbao.ledger.domain.CategoryRepository
import com.yuanbao.ledger.domain.BudgetRepository
import com.yuanbao.ledger.domain.BudgetState
import com.yuanbao.ledger.domain.AssetRepository
import com.yuanbao.ledger.domain.AssetState
import com.yuanbao.ledger.domain.parseAccountAmount
import com.yuanbao.ledger.domain.SettingsRepository
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.LedgerRepository
import com.yuanbao.ledger.domain.TransactionInput
import com.yuanbao.ledger.domain.TransactionRepository
import com.yuanbao.ledger.domain.TransactionDayCount
import com.yuanbao.ledger.domain.ReportAchievements
import com.yuanbao.ledger.domain.reportAchievements
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class CategoryListState(val items: List<Category> = emptyList(), val isLoading: Boolean = true)
internal data class MonthlyOverview(val ledgerId: Long, val month: YearMonth, val summary: DetailMonth, val budget: BudgetState)
internal data class NewRecordState(val open: Boolean = false, val saving: Boolean = false, val error: String? = null)

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel @Inject constructor(
    private val ledgerRepository: LedgerRepository,
    private val categoryRepository: CategoryRepository,
    private val transactionRepository: TransactionRepository,
    private val budgetRepository: BudgetRepository,
    private val assetRepository: AssetRepository,
    private val settingsRepository: SettingsRepository,
    private val billReports: RoomBillReportRepository,
    private val details: RoomDetailRepository,
    private val charts: RoomChartRepository
) : ViewModel() {
    private val selectedMonth = MutableStateFlow(YearMonth.now())
    val currentMonth: StateFlow<YearMonth> = selectedMonth
    private val selectedWeekStart = MutableStateFlow(LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)))
    val currentWeekStart: StateFlow<LocalDate> = selectedWeekStart
    private val selectedType = MutableStateFlow(settingsRepository.defaultTransactionType())
    private val selectedDefaultType = MutableStateFlow(settingsRepository.defaultTransactionType())
    val defaultRecordType: StateFlow<TransactionType> = selectedDefaultType
    private val selectedThemeColor = MutableStateFlow(settingsRepository.themeColor())
    val themeColor: StateFlow<Long> = selectedThemeColor
    private val ledgerChanges = Mutex()
    internal val selectedLedger: StateFlow<Ledger?> = ledgerRepository.observeSelectedLedger()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    internal fun observeBillYears(ledgerId: Long) = billReports.observeYears(ledgerId)
    internal fun observeBillMonths(ledgerId: Long, year: Int) = billReports.observeMonths(ledgerId, year)
    internal fun observeBillMonth(ledger: Ledger, month: YearMonth, achievementDate: LocalDate, visiblePages: Flow<IntRange>) =
        billReports.observeMonthWindow(ledger, month, achievementDate, visiblePages)

    internal fun observeHomeWindow(ledgerId: Long, month: YearMonth, visiblePages: Flow<IntRange>) =
        details.observeWindow(ledgerId, month, visiblePages)

    internal fun observeChartOverview(scope: ChartScope) = charts.observeOverview(scope)

    internal fun observeChartCategory(scope: ChartScope, categoryId: Long, visiblePages: Flow<IntRange>) =
        charts.observeCategory(scope, categoryId, visiblePages)

    internal fun observeBudget(ledgerId: Long, month: YearMonth, annual: Boolean) =
        budgetRepository.observeOverview(ledgerId, month, annual)

    val recordType: StateFlow<TransactionType> = selectedType
    private val newRecordState = MutableStateFlow(NewRecordState())
    internal val newRecord: StateFlow<NewRecordState> = newRecordState
    val ledgers: StateFlow<List<Ledger>> = ledgerRepository.observeLedgers()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    internal val monthlyOverview: StateFlow<MonthlyOverview?> =
        combine(selectedLedger.map { it?.id }.distinctUntilChanged(), selectedMonth) { id, month -> id to month }
            .flatMapLatest { (id, month) ->
                if (id == null) flowOf(null)
                else combine(budgetRepository.observeMonthlyBudget(id, month), details.observeSummary(id, month)) { budget, summary ->
                    MonthlyOverview(id, month, summary, BudgetState(budget, summary.expenseInFen))
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)
    val assetState: StateFlow<AssetState> = selectedLedger.flatMapLatest { ledger ->
        if (ledger == null) kotlinx.coroutines.flow.flowOf(AssetState())
        else combine(
            assetRepository.observeAssets(ledger.id),
            assetRepository.observeAssetHistory(ledger.id)
        ) { assets, history -> AssetState(assets, history) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssetState())
    val categories: StateFlow<CategoryListState> = combine(selectedLedger.filterNotNull(), selectedType) { ledger, type -> ledger to type }
        .flatMapLatest { (ledger, type) ->
            categoryRepository.observeCategories(ledger.id, type)
                .map { CategoryListState(it, isLoading = false) }
                .onStart { emit(CategoryListState()) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CategoryListState())
    val managedCategories: StateFlow<CategoryListState> = combine(selectedLedger.filterNotNull(), selectedType) { ledger, type -> ledger to type }
        .flatMapLatest { (ledger, type) -> categoryRepository.observeManagedCategories(ledger.id, type) }
        .map { CategoryListState(it, isLoading = false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CategoryListState())

    init { viewModelScope.launch { ledgerRepository.ensureDefaultLedger() } }

    fun changeRecordType(type: TransactionType) { selectedType.value = type }

    internal fun openNewRecord() {
        if (!newRecordState.value.open) newRecordState.value = NewRecordState(open = true)
    }

    internal fun closeNewRecord() {
        if (!newRecordState.value.saving) newRecordState.value = NewRecordState()
    }

    internal fun clearNewRecordError() {
        val current = newRecordState.value
        if (current.error != null) newRecordState.value = current.copy(error = null)
    }

    internal fun submitNewRecord(category: Category, amount: String, note: String, date: LocalDate, ledgerId: Long?) {
        val current = newRecordState.value
        if (!current.open || current.saving) return
        newRecordState.value = NewRecordState(open = true, saving = true)
        save(category, amount, note, date, ledgerId) { error ->
            newRecordState.value = NewRecordState(open = error != null, error = error)
        }
    }

    fun changeMonth(offset: Long) { selectedMonth.value = selectedMonth.value.plusMonths(offset) }

    fun changeWeek(offset: Long) { selectedWeekStart.value = selectedWeekStart.value.plusWeeks(offset) }

    fun selectMonth(year: Int, month: Int) { selectedMonth.value = YearMonth.of(year, month) }

    fun observeReportAchievements(asOf: LocalDate): Flow<ReportAchievements?> = selectedLedger.flatMapLatest { ledger ->
        if (ledger == null) kotlinx.coroutines.flow.flowOf(null)
        else transactionRepository.observeDayCounts(ledger.id, asOf)
            .map<List<TransactionDayCount>, ReportAchievements?> { reportAchievements(it, asOf) }
    }

    fun observeMemoHistory(ledgerId: Long?, categoryId: Long?): Flow<List<String>> =
        if (ledgerId == null || categoryId == null) flowOf(emptyList())
        else transactionRepository.observeMemoHistory(ledgerId, categoryId)

    fun observeTransaction(ledgerId: Long, transactionId: Long) = transactionRepository.observeTransaction(ledgerId, transactionId)

    fun observeRecordCategories(ledgerId: Long, type: TransactionType, retainedCategoryId: Long?): Flow<CategoryListState> =
        categoryRepository.observeManagedCategories(ledgerId, type)
            .map { items -> CategoryListState(items.filter { it.isEnabled || it.id == retainedCategoryId }, isLoading = false) }
            .onStart { emit(CategoryListState()) }

    fun deleteTransaction(ledgerId: Long, transactionId: Long, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching { transactionRepository.deleteTransaction(ledgerId, transactionId) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "删除失败，请重试") }
        }
    }

    fun setDefaultTransactionType(type: TransactionType) {
        settingsRepository.setDefaultTransactionType(type)
        selectedDefaultType.value = type
        selectedType.value = type
    }

    fun setThemeColor(color: Long) {
        settingsRepository.setThemeColor(color)
        selectedThemeColor.value = color
    }

    fun addCategory(type: TransactionType, name: String, iconKey: String, onResult: (String?) -> Unit) {
        val ledger = selectedLedger.value
        if (ledger == null) {
            onResult("账本尚未准备完成")
            return
        }
        viewModelScope.launch {
            runCatching { categoryRepository.addCategory(ledger.id, type, name, iconKey) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "添加类别失败") }
        }
    }

    fun moveCategory(type: TransactionType, categoryId: Long, offset: Int) {
        val ledger = selectedLedger.value ?: return
        viewModelScope.launch { categoryRepository.moveCategory(ledger.id, type, categoryId, offset) }
    }

    fun setCategoryEnabled(type: TransactionType, categoryId: Long, enabled: Boolean) {
        val ledger = selectedLedger.value ?: return
        viewModelScope.launch { categoryRepository.setCategoryEnabled(ledger.id, type, categoryId, enabled) }
    }

    fun observeLedgerHasAmounts(ledgerId: Long) = ledgerRepository.observeHasAmounts(ledgerId)

    fun saveLedger(ledgerId: Long?, input: LedgerInput, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching {
                ledgerChanges.withLock {
                    if (ledgerId == null) ledgerRepository.createLedger(input)
                    else {
                        ledgerRepository.updateLedger(ledgerId, input)
                        selectedLedger.first { it?.id != ledgerId || it.currencyCode == input.currencyCode }
                    }
                }
            }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "保存账本失败") }
        }
    }

    fun deleteLedger(ledgerId: Long, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching {
                ledgerChanges.withLock {
                    ledgerRepository.deleteLedger(ledgerId)
                    selectedLedger.first { it?.id != ledgerId }
                }
            }
                .onSuccess { onResult(null) }
                .onFailure { onResult("删除账本失败，请重试") }
        }
    }

    fun selectLedger(ledgerId: Long, onResult: ((String?) -> Unit)? = null) {
        viewModelScope.launch {
            runCatching {
                ledgerChanges.withLock {
                    check(ledgerRepository.selectLedger(ledgerId)) { "账本已不存在" }
                    selectedLedger.first { it?.id == ledgerId }
                }
            }.onSuccess { onResult?.invoke(null) }
                .onFailure { onResult?.invoke(it.message ?: "切换账本失败") }
        }
    }

    fun setMonthlyBudget(amountText: String, onResult: (String?) -> Unit) {
        val amountInFen = parseAccountAmount(amountText)
        val ledger = selectedLedger.value
        val month = selectedMonth.value
        if (ledger == null || amountInFen == null || amountInFen <= 0) {
            onResult("请输入大于 0 的预算金额，最多两位小数")
            return
        }
        viewModelScope.launch {
            runCatching { budgetRepository.setMonthlyBudget(ledger.id, month, amountInFen) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "保存预算失败") }
        }
    }

    fun setAnnualBudget(amountText: String, onResult: (String?) -> Unit) {
        val amountInFen = parseAccountAmount(amountText)
        val ledger = selectedLedger.value
        val year = java.time.Year.of(selectedMonth.value.year)
        if (ledger == null || amountInFen == null || amountInFen <= 0) {
            onResult("请输入大于 0 的预算金额，最多两位小数")
            return
        }
        viewModelScope.launch {
            runCatching { budgetRepository.setAnnualBudget(ledger.id, year, amountInFen) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "保存预算失败") }
        }
    }

    fun setCategoryBudget(category: Category, amountText: String, onResult: (String?) -> Unit) {
        val amountInFen = parseAccountAmount(amountText)
        val ledger = selectedLedger.value
        val month = selectedMonth.value
        if (ledger == null || amountInFen == null || amountInFen <= 0) {
            onResult("请输入大于 0 的预算金额，最多两位小数")
            return
        }
        viewModelScope.launch {
            runCatching { budgetRepository.setCategoryBudget(ledger.id, month, category.id, amountInFen) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "保存分类预算失败") }
        }
    }

    fun setAnnualCategoryBudget(category: Category, amountText: String, onResult: (String?) -> Unit) {
        val amountInFen = parseAccountAmount(amountText)
        val ledger = selectedLedger.value
        val year = java.time.Year.of(currentMonth.value.year)
        if (ledger == null || amountInFen == null || amountInFen <= 0) {
            onResult("请输入大于 0 的年度分类预算，最多两位小数")
            return
        }
        viewModelScope.launch {
            runCatching { budgetRepository.setAnnualCategoryBudget(ledger.id, year, category.id, amountInFen) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "保存年度分类预算失败") }
        }
    }

    fun addAsset(name: String, kind: AssetKind, amountText: String, onResult: (String?) -> Unit, accountType: AccountType = AccountType.legacy(kind)) {
        val amountInFen = parseAccountAmount(amountText)
        val ledger = selectedLedger.value
        if (ledger == null || amountInFen == null || amountInFen < 0) {
            onResult("请输入非负金额，最多两位小数")
            return
        }
        viewModelScope.launch {
            runCatching { assetRepository.addAsset(ledger.id, name, kind, amountInFen, accountType) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "保存资产失败") }
        }
    }

    fun updateAsset(assetId: Long, name: String, kind: AssetKind, amountText: String, onResult: (String?) -> Unit, accountType: AccountType? = null) {
        val amountInFen = parseAccountAmount(amountText)
        val ledger = selectedLedger.value
        if (ledger == null || amountInFen == null || amountInFen < 0) {
            onResult("请输入非负金额，最多两位小数")
            return
        }
        viewModelScope.launch {
            runCatching { assetRepository.updateAsset(ledger.id, assetId, name, kind, amountInFen, accountType) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "更新资产失败") }
        }
    }

    fun deleteAsset(assetId: Long, onResult: (String?) -> Unit) {
        val ledger = selectedLedger.value
        if (ledger == null) {
            onResult("当前账本尚未准备好")
            return
        }
        viewModelScope.launch {
            runCatching { assetRepository.deleteAsset(ledger.id, assetId) }
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "删除资产失败") }
        }
    }

    fun save(category: Category, amountText: String, note: String, date: LocalDate,
             ledgerId: Long? = selectedLedger.value?.id, transactionId: Long? = null, onResult: (String?) -> Unit) {
        val amountInFen = parseAccountAmount(amountText)
        if (ledgerId == null || amountInFen == null || amountInFen <= 0) {
            onResult("请输入大于 0 的金额，最多两位小数且不能超出范围")
            return
        }
        viewModelScope.launch {
            runCatching {
                val input = TransactionInput(ledgerId, category.id, category.type, amountInFen, note, date)
                if (transactionId == null) transactionRepository.addTransaction(input)
                else transactionRepository.updateTransaction(transactionId, input)
            }.onSuccess { onResult(null) }.onFailure { onResult(it.message ?: "保存失败") }
        }
    }
}
