package com.yuanbao.ledger.ui

import android.content.Context
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuanbao.ledger.data.repository.CsvCategoryChoice
import com.yuanbao.ledger.data.repository.CsvDestinationCategory
import com.yuanbao.ledger.data.repository.CsvImportRepository
import com.yuanbao.ledger.data.repository.CsvImportResult
import com.yuanbao.ledger.data.repository.CsvImportReview
import com.yuanbao.ledger.data.repository.CsvImportTarget
import com.yuanbao.ledger.data.repository.CsvReviewChanged
import com.yuanbao.ledger.domain.CsvBill
import com.yuanbao.ledger.domain.CsvBillTotals
import com.yuanbao.ledger.domain.CsvCategory
import com.yuanbao.ledger.domain.CsvImportException
import com.yuanbao.ledger.domain.CsvLedgerInfo
import com.yuanbao.ledger.domain.ParsedBillCsv
import com.yuanbao.ledger.domain.readTransactionCsv
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

private const val IMPORT_SESSION = "csvImportSession"
private const val RESELECT_CSV = "请核对目标账本并重新选择 CSV 文件。已导入的文件会提示重复。"

internal enum class CsvImportPhase(val label: String) {
    READING("正在读取并校验 CSV…"), CHECKING("正在核对账本和类别…"), WRITING("正在导入数据…")
}

internal data class CsvImportPreview(
    val totals: CsvBillTotals,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    val categoryCounts: Map<CsvCategory, Int>,
    val sample: List<CsvBill>,
    val ledger: CsvLedgerInfo?,
    val assetCount: Int,
    val snapshotCount: Int,
    val requiresLegacyRecovery: Boolean
)

internal data class CsvImportState(
    val target: CsvImportTarget? = null,
    val categories: List<CsvDestinationCategory> = emptyList(),
    val preview: CsvImportPreview? = null,
    val choices: Map<CsvCategory, CsvCategoryChoice> = emptyMap(),
    val review: CsvImportReview? = null,
    val duplicateSample: List<CsvBill> = emptyList(),
    val skipDuplicates: Boolean? = null,
    val replaceAssets: Boolean = false,
    val phase: CsvImportPhase? = null,
    val error: String? = null,
    val result: CsvImportResult? = null
) {
    val canImport: Boolean get() = phase == null && target != null && preview != null &&
        ((target as? CsvImportTarget.New)?.name?.isBlank() != true) &&
        (preview.ledger != null || choices.keys == preview.categoryCounts.keys) && review?.alreadyImported == false &&
        (!review.replacesAssets || replaceAssets) && (review.duplicateLines.isEmpty() || skipDuplicates != null)
}

@HiltViewModel
internal class CsvImportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CsvImportRepository,
    savedState: SavedStateHandle
) : ViewModel() {
    private val mutableState = MutableStateFlow(restoreSession(savedState[IMPORT_SESSION]))
    val state = mutableState.asStateFlow()
    private var file: ParsedBillCsv? = null

    init {
        savedState.setSavedStateProvider(IMPORT_SESSION) { saveSession(state.value) }
    }

    private fun saveSession(current: CsvImportState) = Bundle().apply {
        when (val target = current.target) {
            is CsvImportTarget.Existing -> {
                putLong("ledgerId", target.id)
                putString("name", target.name)
                putString("currency", target.currency)
            }
            is CsvImportTarget.New -> {
                putString("name", target.name)
                putString("currency", target.currency)
            }
            null -> Unit
        }
        // The parsed file, review, and approval can be rebuilt only by choosing the file again.
        putBoolean("reselect", current.phase == CsvImportPhase.READING || current.preview != null ||
            current.result != null || current.error == RESELECT_CSV)
    }

    private fun restoreSession(bundle: Bundle?): CsvImportState {
        val name = bundle?.getString("name") ?: return CsvImportState()
        val currency = bundle.getString("currency") ?: return CsvImportState()
        val target = if (bundle.containsKey("ledgerId")) CsvImportTarget.Existing(bundle.getLong("ledgerId"), name, currency)
            else CsvImportTarget.New(name, currency)
        return CsvImportState(target = target, error = RESELECT_CSV.takeIf { bundle.getBoolean("reselect") })
    }

    fun selectTarget(target: CsvImportTarget) {
        if (state.value.phase != null || (state.value.target == target && state.value.error == null)) return
        mutableState.update { it.copy(target = target.withBackup(it.preview?.ledger), categories = emptyList(), choices = emptyMap(), review = null,
            duplicateSample = emptyList(), skipDuplicates = null, replaceAssets = false, error = null) }
        start(CsvImportPhase.CHECKING) { loadChoices() }
    }

    fun updateNewTarget(name: String? = null, currency: String? = null) {
        val current = state.value
        val target = current.target as? CsvImportTarget.New ?: return
        if (current.phase != null) return
        val updated = target.copy(name = name ?: target.name, currency = current.preview?.ledger?.currency ?: currency ?: target.currency)
        mutableState.update { it.copy(target = updated) }
        if (updated.currency != target.currency) {
            mutableState.update { it.copy(review = null, duplicateSample = emptyList(), skipDuplicates = null) }
            start(CsvImportPhase.CHECKING) { updateReview() }
        }
    }

    fun documentSelected(uri: Uri?) {
        if (uri == null || state.value.phase != null) return
        file = null
        mutableState.update { it.copy(preview = null, choices = emptyMap(), review = null,
            duplicateSample = emptyList(), skipDuplicates = null, replaceAssets = false, result = null) }
        start(CsvImportPhase.READING) {
            val coroutine = currentCoroutineContext()
            val input = context.contentResolver.openInputStream(uri) ?: throw CsvImportException("无法打开文件，请重新选择")
            val parsed = readTransactionCsv(input, checkCancelled = coroutine::ensureActive)
            file = parsed
            val bills = parsed.bills
            val backup = parsed.backup
            val preview = CsvImportPreview(CsvBillTotals.from(bills), bills.minOfOrNull { it.date }, bills.maxOfOrNull { it.date },
                bills.groupingBy { it.category }.eachCount(), bills.take(5), backup?.info, backup?.assets?.size ?: 0,
                backup?.snapshots?.size ?: 0, parsed.requiresLegacyRecovery)
            mutableState.update { it.copy(preview = preview, target = it.target?.withBackup(backup?.info)) }
            loadChoices()
        }
    }

    fun pickerFailed() { mutableState.update { it.copy(error = "无法打开系统文件选择器") } }

    fun mapCategory(source: CsvCategory, choice: CsvCategoryChoice) {
        val current = state.value
        val keys = current.preview?.categoryCounts?.keys ?: return
        if (current.phase != null || current.review?.alreadyImported == true || source !in keys) return
        val choices = current.choices + (source to choice)
        if (choices == current.choices) return
        mutableState.update { it.copy(choices = choices, review = null, duplicateSample = emptyList(),
            skipDuplicates = null) }
        if (choices.keys == keys) start(CsvImportPhase.CHECKING) { updateReview() }
    }

    fun skipDuplicates(skip: Boolean) { mutableState.update { it.copy(skipDuplicates = skip) } }
    fun replaceAssets(replace: Boolean) { mutableState.update { it.copy(replaceAssets = replace) } }

    fun importBills() {
        val current = state.value
        val parsed = file ?: return
        if (!current.canImport) return
        start(CsvImportPhase.WRITING) {
            try {
                val result = repository.commit(requireNotNull(current.target), parsed, current.choices,
                    requireNotNull(current.review), current.skipDuplicates == true, current.replaceAssets)
                file = null
                mutableState.update { CsvImportState(target = current.target, result = result, phase = it.phase) }
            } catch (changed: CsvReviewChanged) {
                loadChoices(current.choices)
                mutableState.update { it.copy(error = changed.message) }
            }
        }
    }

    fun close(): Boolean {
        if (state.value.phase != null) return false
        file = null
        mutableState.value = CsvImportState()
        return true
    }

    private suspend fun loadChoices(previous: Map<CsvCategory, CsvCategoryChoice> = emptyMap()) {
        val target = state.value.target ?: return
        if (state.value.preview?.ledger != null) {
            mutableState.update { it.copy(categories = emptyList(), choices = emptyMap(), review = null,
                duplicateSample = emptyList(), skipDuplicates = null, replaceAssets = false) }
            updateReview()
            return
        }
        val catalog = repository.targetCategories(target)
        val options = catalog.filter { it.isEnabled }
        val byKey = catalog.groupBy { it.key }
        val byId = options.associateBy { it.id }
        val choices = state.value.preview?.categoryCounts.orEmpty().keys.mapNotNull { key ->
            val old = previous[key]
            val exact = byKey[key].orEmpty()
            val valid = when (old) {
                is CsvCategoryChoice.Existing -> old.takeIf { byId[it.id]?.key?.type == key.type }
                CsvCategoryChoice.Create -> old.takeIf { exact.none { it.isEnabled } }
                null -> null
            }
            val choice = valid ?: exact.singleOrNull()?.takeIf { it.isEnabled }?.let { CsvCategoryChoice.Existing(it.id) }
            choice?.let { key to it }
        }.toMap()
        mutableState.update { it.copy(categories = options, choices = choices, review = null,
            duplicateSample = emptyList(), skipDuplicates = null) }
        updateReview()
    }

    private fun CsvImportTarget.withBackup(info: CsvLedgerInfo?): CsvImportTarget =
        if (this is CsvImportTarget.New && info != null) copy(name = name.ifBlank { info.name }, currency = info.currency) else this

    private suspend fun updateReview() {
        val current = state.value
        val target = current.target ?: return
        val parsed = file ?: return
        val review = repository.review(target, parsed, current.choices)
        val sampleLines = review.duplicateLines.take(5).toHashSet()
        val sample = if (sampleLines.isEmpty()) emptyList() else parsed.bills.filter { it.line in sampleLines }
        mutableState.update { it.copy(review = review, duplicateSample = sample) }
    }

    private fun start(phase: CsvImportPhase, action: suspend () -> Unit) {
        mutableState.update { it.copy(phase = phase, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: CsvImportException) { mutableState.update { it.copy(error = error.message) } }
            catch (_: SQLiteFullException) {
                mutableState.update { it.copy(error = "存储空间不足，账本未写入本批数据。请释放空间后重试。") }
            }
            catch (_: Exception) {
                Log.e("CsvImport", "CSV import failed during $phase")
                mutableState.update { it.copy(error = when (phase) {
                    CsvImportPhase.READING -> "无法读取 CSV，请检查文件后重试"
                    CsvImportPhase.CHECKING -> "无法核对账本，请重新选择目标账本"
                    CsvImportPhase.WRITING -> "导入失败，账本未写入本批数据，可重新尝试"
                }) }
            } finally { mutableState.update { it.copy(phase = null) } }
        }
    }
}
