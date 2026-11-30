package com.yuanbao.ledger.ui

import android.app.Application
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.yuanbao.ledger.domain.MonthlyReportSummary
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ReportExportPhase { IDLE, GENERATING, READY_SAVE, READY_SHARE, PICKING, SAVING }

internal data class ReportExportState(
    val phase: ReportExportPhase = ReportExportPhase.IDLE,
    val path: String? = null,
    val filename: String? = null,
    val destination: String? = null,
    val status: String? = null,
    val month: String? = null,
    val feedbackPending: Boolean = false,
    val shareRequested: Boolean = false
)

/** Only small operation metadata is saved; the immutable PNG stays in the private cache. */
internal class MonthlyReportExportViewModel @JvmOverloads constructor(
    application: Application,
    private val savedState: SavedStateHandle,
    private val renderer: (MonthlyReportSummary, OutputStream) -> Unit = MonthlyReportImage::write
) : AndroidViewModel(application) {
    private val context get() = getApplication<Application>()
    private val restored = savedState.get<Bundle>(STATE_KEY)
    private val recoveredWrite = restored?.getString("path")?.let { ExportDocumentWriter.recovered(context, File(it)) }
    private val mutableState = MutableStateFlow(ReportExportState(
        phase = if (recoveredWrite?.result == ExportWriteResult.WRITING) ReportExportPhase.SAVING else ReportExportPhase.entries.firstOrNull { it.name == restored?.getString("phase") } ?: ReportExportPhase.IDLE,
        path = restored?.getString("path"), filename = restored?.getString("filename"),
        destination = recoveredWrite?.destination?.toString() ?: restored?.getString("destination"), status = restored?.getString("status"),
        month = restored?.getString("month"), feedbackPending = restored?.getBoolean("feedbackPending") ?: false,
        shareRequested = restored?.getBoolean("shareRequested") ?: false
    ))
    val state = mutableState.asStateFlow()

    init {
        if (recoveredWrite != null && recoveredWrite.result != ExportWriteResult.WRITING) {
            pendingFile()?.delete()
            finish(writeStatus(recoveredWrite.result))
        } else when {
            state.value.phase == ReportExportPhase.GENERATING -> {
                val complete = ExportSnapshotFile.recover(pendingFile())
                if (complete == null) finish("图片生成已中断，请重新导出")
                else update(state.value.copy(phase = if (state.value.shareRequested) ReportExportPhase.READY_SHARE else ReportExportPhase.READY_SAVE, path = complete.absolutePath))
            }
            state.value.phase == ReportExportPhase.SAVING -> copyToDestination()
            state.value.phase != ReportExportPhase.IDLE && pendingFile()?.isFile != true -> finish("临时报告已失效，请重新导出")
        }
    }

    fun prepare(report: MonthlyReportSummary, share: Boolean) {
        if (state.value.phase != ReportExportPhase.IDLE) return
        val file = ExportSnapshotFile.target(context, "monthly_reports", "monthly-${report.month}-", "png")
        update(ReportExportState(phase = ReportExportPhase.GENERATING, path = ExportSnapshotFile.pending(file).absolutePath, filename = "${report.month}-月账单.png", month = report.month.toString(), shareRequested = share))
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { ExportSnapshotFile.create(file) { renderer(report, it) } }
                update(state.value.copy(phase = if (share) ReportExportPhase.READY_SHARE else ReportExportPhase.READY_SAVE, path = file.absolutePath))
            } catch (cancelled: CancellationException) { ExportSnapshotFile.discard(file); throw cancelled }
            catch (error: Exception) { ExportSnapshotFile.discard(file); fail("无法导出报告图片，请重试", error) }
        }
    }

    fun feedbackVisible() { update(state.value.copy(feedbackPending = false)) }
    fun pickerOpened() { update(state.value.copy(phase = ReportExportPhase.PICKING)) }
    fun shareOpened() { finish(null) } // Keep the shared file until the existing cache expiry removes it.
    fun launchFailed(error: Exception) { pendingFile()?.delete(); fail("无法导出报告图片，请重试", error) }

    fun documentSelected(uri: Uri?) {
        if (state.value.phase != ReportExportPhase.PICKING) return
        if (uri == null) {
            pendingFile()?.delete()
            finish("已取消保存")
        } else if (pendingFile()?.isFile != true) {
            finish("临时报告已失效，请重新导出")
        } else {
            update(state.value.copy(phase = ReportExportPhase.SAVING, destination = uri.toString()))
            copyToDestination()
        }
    }

    private fun copyToDestination() {
        val file = pendingFile()
        val uri = state.value.destination?.let(Uri::parse)
        if (file == null || uri == null) { finish("临时报告已失效，请重新导出"); return }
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
                finish("报告图片已保存")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                discardSnapshot = (error as? ExportDocumentWriteException)?.snapshotMayBeDiscarded ?: false
                fail(if ((error as? ExportDocumentWriteException)?.partialDocumentMayRemain == true) writeStatus(ExportWriteResult.INCOMPLETE) else "保存失败，请重试", error)
            }
            finally { if (discardSnapshot) file.delete() }
        }
    }
    private fun writeStatus(result: ExportWriteResult): String = when (result) {
        ExportWriteResult.SUCCESS -> "报告图片已保存"
        ExportWriteResult.INCOMPLETE -> "保存失败，目标文件可能不完整，请重新导出"
        else -> "保存失败，请重试"
    }

    private fun pendingFile(): File? = state.value.path?.let { path ->
        val file = File(path)
        file.takeIf { it.canonicalFile.parentFile == File(context.cacheDir, "monthly_reports").canonicalFile }
    }

    private fun fail(message: String, error: Exception) {
        android.util.Log.e("MonthlyReport", message, error)
        finish(message)
    }
    private fun finish(status: String?) {
        update(state.value.copy(phase = ReportExportPhase.IDLE, path = null, destination = null, status = status, feedbackPending = status != null))
    }
    private fun update(value: ReportExportState) {
        savedState[STATE_KEY] = Bundle().apply {
            putString("phase", value.phase.name); putString("path", value.path); putString("filename", value.filename)
            putString("destination", value.destination); putString("status", value.status)
            putString("month", value.month); putBoolean("feedbackPending", value.feedbackPending); putBoolean("shareRequested", value.shareRequested)
        }
        mutableState.value = value
    }
    internal companion object { const val STATE_KEY = "monthly.report.export" }
}
