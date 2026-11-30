package com.yuanbao.ledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException

/** Register unconditionally at the app root so results survive lazy content and navigation recreation. */
@Composable
internal fun rememberCsvExport(model: CsvExportViewModel = hiltViewModel()): CsvExportViewModel {
    val owner = LocalLifecycleOwner.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv"), model::documentSelected)
    LaunchedEffect(model, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.state.collect { state ->
                if (state.phase == CsvExportPhase.READY) {
                    try { model.pickerOpened(); launcher.launch(requireNotNull(state.filename)) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { model.launchFailed(error) }
                }
            }
        }
    }
    return model
}

@Composable
internal fun CsvExportAction(model: CsvExportViewModel, onExport: () -> Unit, backup: Boolean = false) {
    val state by model.state.collectAsStateWithLifecycle()
    val enabled = state.phase == CsvExportPhase.IDLE
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onExport).padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.FileDownload, null, tint = MaterialTheme.colorScheme.onSurface)
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (backup) "导出账本备份 CSV" else "数据导出", style = MaterialTheme.typography.bodyLarge)
            val description = if (backup) "包括当前账本的设置、账单、资产账户和历史" else "导出当前账本全部账单（CSV）"
            Text(if (state.backup != backup) description else when (state.phase) {
                CsvExportPhase.PREPARING -> "正在生成CSV…"
                CsvExportPhase.READY, CsvExportPhase.PICKING -> "请选择保存位置…"
                CsvExportPhase.WRITING -> "正在保存…"
                CsvExportPhase.IDLE -> state.status ?: description
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.headlineSmall)
    }
}
