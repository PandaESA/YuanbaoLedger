package com.yuanbao.ledger.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yuanbao.ledger.domain.MonthlyReportSummary
import java.io.File
import kotlinx.coroutines.CancellationException

/** Call outside lazy content, so results are registered even when the action row is off screen. */
@Composable
internal fun rememberMonthlyReportExport(model: MonthlyReportExportViewModel = viewModel()): MonthlyReportExportViewModel {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png"), model::documentSelected)
    LaunchedEffect(model, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.state.collect { state ->
                try {
                    when (state.phase) {
                        ReportExportPhase.READY_SAVE -> {
                            model.pickerOpened()
                            saveLauncher.launch(requireNotNull(state.filename))
                        }
                        ReportExportPhase.READY_SHARE -> {
                            context.startActivity(Intent.createChooser(MonthlyReportImage.shareIntent(context, File(requireNotNull(state.path))), "分享月账单"))
                            model.shareOpened()
                        }
                        else -> Unit
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { model.launchFailed(error) }
            }
        }
    }
    return model
}

@Composable
internal fun MonthlyReportActions(report: MonthlyReportSummary?, export: MonthlyReportExportViewModel = rememberMonthlyReportExport()) {
    val state by export.state.collectAsStateWithLifecycle()
    val enabled = report != null && state.phase == ReportExportPhase.IDLE
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { report?.let { export.prepare(it, false) } }, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text(when (state.phase) { ReportExportPhase.GENERATING -> "正在生成…"; ReportExportPhase.SAVING -> "正在保存…"; else -> "保存图片" })
            }
            OutlinedButton(onClick = { report?.let { export.prepare(it, true) } }, enabled = enabled, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), modifier = Modifier.weight(1f)) { Text("分享报告") }
        }
        state.status?.let { Text(it, modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall) }
        Text("导出分类与统计汇总图片；完整逐笔明细可从“我的 → 设置”导出 CSV。", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
}
