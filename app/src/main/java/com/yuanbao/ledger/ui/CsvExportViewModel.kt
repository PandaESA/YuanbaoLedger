package com.yuanbao.ledger.ui

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuanbao.ledger.data.repository.CsvLedgerBackupRepository
import com.yuanbao.ledger.domain.CsvImportException
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.TransactionRepository
import com.yuanbao.ledger.domain.backupExportError
import com.yuanbao.ledger.domain.validateLedgerBackupExport
import com.yuanbao.ledger.domain.writeLedgerBackupCsv
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.charset.CharacterCodingException
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class CsvExportPhase { IDLE, PREPARING, READY, PICKING, WRITING }
internal data class CsvExportState(
    val phase: CsvExportPhase = CsvExportPhase.IDLE,
    val path: String? = null,
    val filename: String? = null,
    val destination: String? = null,
    val status: String? = null,
    val feedbackPending: Boolean = false,
    val backup: Boolean = false
)

/** A completed snapshot stays in private cache; saved state contains metadata, never CSV data. */
@HiltViewModel
internal class CsvExportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val savedState: SavedStateHandle,
    private val transactions: TransactionRepository,
    private val backups: CsvLedgerBackupRepository? = null
) : ViewModel() {
    private val restored = savedState.get<Bundle>(STATE_KEY)
    private val recoveredWrite = restored?.getString("path")?.let { ExportDocumentWriter.recovered(context, File(it)) }
    private val mutableState = MutableStateFlow(CsvExportState(
        phase = if (recoveredWrite?.result == ExportWriteResult.WRITING) CsvExportPhase.WRITING else CsvExportPhase.entries.firstOrNull { it.name == restored?.getString("phase") } ?: CsvExportPhase.IDLE,
        path = restored?.getString("path"), filename = restored?.getString("filename"),
        destination = recoveredWrite?.destination?.toString() ?: restored?.getString("destination"), status = restored?.getString("status"),
        feedbackPending = restored?.getBoolean("feedbackPending") ?: false, backup = restored?.getBoolean("backup") ?: false
    ))
    val state = mutableState.asStateFlow()

    init {
        if (recoveredWrite != null && recoveredWrite.result != ExportWriteResult.WRITING) {
            pendingFile()?.delete()
            finish(writeStatus(recoveredWrite.result))
        } else when {
            state.value.phase == CsvExportPhase.PREPARING -> {
                val complete = ExportSnapshotFile.recover(pendingFile())
                if (complete == null) finish("CSV生成已中断，请重新导出")
                else update(state.value.copy(phase = CsvExportPhase.READY, path = complete.absolutePath))
            }
            state.value.phase == CsvExportPhase.WRITING -> copyToDestination()
            state.value.phase != CsvExportPhase.IDLE && pendingFile()?.isFile != true -> finish("临时CSV已失效，请重新导出")
        }
    }

    fun prepare(ledger: Ledger?, includeBackup: Boolean = false) {
        if (state.value.phase != CsvExportPhase.IDLE) return
        if (ledger == null) { finish("账本尚未准备完成"); return }
        val file = ExportSnapshotFile.target(context, "csv_exports", "ledger-${ledger.id}-", "csv")
        update(CsvExportState(phase = CsvExportPhase.PREPARING, path = ExportSnapshotFile.pending(file).absolutePath,
            filename = "${ledger.name}-${LocalDate.now()}.csv", backup = includeBackup))
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val operation = currentCoroutineContext()
                    if (includeBackup) {
                        ExportSnapshotFile.create(file, validate = { partial ->
                            partial.inputStream().use { validateLedgerBackupExport(it, operation::ensureActive) }
                            operation.ensureActive()
                        }) { output ->
                            val backup = requireNotNull(backups).snapshot(ledger.id, forExport = true)
                            // Record the filename before publishing the validated snapshot.
                            withContext(Dispatchers.Main) { update(state.value.copy(filename = backup.filename())) }
                            val writer = OutputStreamWriter(output, Charsets.UTF_8.newEncoder()).buffered()
                            writeLedgerBackupCsv(writer, backup.backup, backup.bills, operation::ensureActive)
                            writer.flush()
                        }
                    } else ExportSnapshotFile.create(file) { output ->
                        val writer = output.bufferedWriter(Charsets.UTF_8)
                        transactions.writeCsvSnapshot(ledger.id, ledger.currencyCode, writer, operation::ensureActive)
                        operation.ensureActive()
                        writer.flush()
                    }
                }
                update(state.value.copy(phase = CsvExportPhase.READY, path = file.absolutePath))
            } catch (cancelled: CancellationException) { ExportSnapshotFile.discard(file); throw cancelled }
            catch (invalid: CsvImportException) { ExportSnapshotFile.discard(file); fail(invalid.message.orEmpty()) }
            catch (_: CharacterCodingException) { ExportSnapshotFile.discard(file); fail(backupExportError("文件包含无效字符，请核对账本内容").message.orEmpty()) }
            catch (_: IOException) {
                ExportSnapshotFile.discard(file)
                fail(if (includeBackup) "无法生成账本备份，请检查可用存储空间后重试" else "无法生成CSV，请重试")
            }
            catch (_: Exception) { ExportSnapshotFile.discard(file); fail("无法生成CSV，请重试") }
        }
    }

    fun pickerOpened() { update(state.value.copy(phase = CsvExportPhase.PICKING)) }
    fun feedbackVisible() { update(state.value.copy(feedbackPending = false)) }
    fun launchFailed() { pendingFile()?.delete(); fail("无法打开保存位置，请重试") }
    fun documentSelected(uri: Uri?) {
        if (state.value.phase != CsvExportPhase.PICKING) return
        if (uri == null) {
            pendingFile()?.delete()
            finish("已取消导出")
        } else if (pendingFile()?.isFile != true) {
            finish("临时CSV已失效，请重新导出")
        } else {
            update(state.value.copy(phase = CsvExportPhase.WRITING, destination = uri.toString()))
            copyToDestination()
        }
    }
    private fun copyToDestination() {
        val file = pendingFile()
        val uri = state.value.destination?.let(Uri::parse)
        if (file == null || uri == null) { finish("临时CSV已失效，请重新导出"); return }
        if (!file.isFile) {
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) { ExportDocumentWriter.abandonNewDocument(context, file, uri) }
                finish(writeStatus(result))
            }
            return
        }
        viewModelScope.launch {
            var discardSnapshot = false
            try {
                discardSnapshot = withContext(Dispatchers.IO) { ExportDocumentWriter.writeNewDocument(context, file, uri) }
                finish(writeStatus(ExportWriteResult.SUCCESS))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val writeError = error as? ExportDocumentWriteException
                discardSnapshot = writeError?.snapshotMayBeDiscarded ?: false
                fail(writeStatus(if (writeError?.partialDocumentMayRemain == true) ExportWriteResult.INCOMPLETE else ExportWriteResult.FAILED))
            }
            finally { if (discardSnapshot) file.delete() }
        }
    }
    private fun writeStatus(result: ExportWriteResult): String = when (result) {
        ExportWriteResult.SUCCESS -> if (state.value.backup) "账本备份已导出" else "账单已导出"
        ExportWriteResult.INCOMPLETE -> "导出失败，目标文件可能不完整，请重新导出"
        else -> if (state.value.backup) "导出失败，请检查保存位置的可用空间后重试" else "导出失败，请重试"
    }

    private fun pendingFile(): File? = state.value.path?.let { path ->
        File(path).takeIf { it.canonicalFile.parentFile == File(context.cacheDir, "csv_exports").canonicalFile }
    }
    private fun fail(message: String) {
        android.util.Log.e("CsvExport", message)
        finish(message)
    }
    private fun finish(status: String) {
        update(state.value.copy(phase = CsvExportPhase.IDLE, path = null, destination = null, status = status, feedbackPending = true))
    }
    private fun update(value: CsvExportState) {
        savedState[STATE_KEY] = Bundle().apply {
            putString("phase", value.phase.name); putString("path", value.path); putString("filename", value.filename)
            putString("destination", value.destination); putString("status", value.status); putBoolean("feedbackPending", value.feedbackPending)
            putBoolean("backup", value.backup)
        }
        mutableState.value = value
    }
    internal companion object { const val STATE_KEY = "csv.export" }
}
