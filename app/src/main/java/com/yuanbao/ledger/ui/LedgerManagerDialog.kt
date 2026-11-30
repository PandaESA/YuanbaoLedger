package com.yuanbao.ledger.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuanbao.ledger.FullScreenPage
import com.yuanbao.ledger.ledgerTextButtonColors
import com.yuanbao.ledger.ledgerTextFieldColors
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.ledgerCurrency

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LedgerManagerDialog(viewModel: LedgerViewModel, onDismiss: () -> Unit) {
    val ledgers by viewModel.ledgers.collectAsStateWithLifecycle()
    val stackCurrency = LocalDensity.current.fontScale >= 2f
    var showEditor by remember { mutableStateOf(false) }
    var editedLedger by remember { mutableStateOf<Ledger?>(null) }
    var actionLedger by remember { mutableStateOf<Ledger?>(null) }
    var ledgerToDelete by remember { mutableStateOf<Ledger?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selectionError by remember { mutableStateOf<String?>(null) }

    if (showEditor) {
        LedgerEditor(viewModel, editedLedger, onBack = { showEditor = false })
        return
    }

    FullScreenPage(
        onDismissRequest = { if (!selecting) onDismiss() },
        title = { Text("账本") },
        text = {
            if (selecting) Text("正在切换账本…")
            selectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            ledgers.forEach { ledger ->
                key(ledger.id) {
                    Card(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .semantics { selected = ledger.isSelected }
                            .combinedClickable(
                                enabled = !selecting,
                                onClick = {
                                    selecting = true
                                    selectionError = null
                                    viewModel.selectLedger(ledger.id) { error ->
                                        selecting = false
                                        if (error == null) onDismiss() else selectionError = error
                                    }
                                },
                                onLongClickLabel = "账本操作",
                                onLongClick = { actionLedger = ledger }
                            ),
                        colors = CardDefaults.cardColors(containerColor =
                            if (ledger.isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        val currencyLabel = ledgerCurrency(ledger.currencyCode).label
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(28.dp).background(Color(ledger.coverColor), CircleShape))
                                Column(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp)) {
                                    Text(ledger.name, fontWeight = FontWeight.SemiBold)
                                    if (stackCurrency) {
                                        Text(currencyLabel, modifier = Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (ledger.note.isNotBlank()) Text(ledger.note, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            if (!stackCurrency) Text(currencyLabel, textAlign = TextAlign.End)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = !selecting, onClick = { editedLedger = null; showEditor = true }) { Text("添加账本") }
        },
        dismissButton = { Button(enabled = !selecting, onClick = onDismiss) { Text("关闭") } }
    )

    actionLedger?.let { ledger ->
        AlertDialog(
            onDismissRequest = { actionLedger = null },
            title = { Text(ledger.name) },
            dismissButton = {
                TextButton(onClick = {
                    actionLedger = null
                    ledgerToDelete = ledger
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            confirmButton = {
                TextButton(colors = ledgerTextButtonColors(), onClick = {
                    actionLedger = null
                    editedLedger = ledger
                    showEditor = true
                }) { Text("修改") }
            }
        )
    }
    ledgerToDelete?.let { ledger ->
        LedgerDeleteConfirmation(ledger, ledgers.size == 1, viewModel, onClose = { ledgerToDelete = null })
    }
}

@Composable
private fun LedgerEditor(viewModel: LedgerViewModel, ledger: Ledger?, onBack: () -> Unit) {
    val initial = LedgerInput(
        name = ledger?.name.orEmpty(),
        note = ledger?.note.orEmpty(),
        coverColor = ledger?.coverColor ?: 0xFFFFC107L,
        currencyCode = ledger?.currencyCode ?: "CNY"
    )
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var note by rememberSaveable { mutableStateOf(initial.note) }
    var currency by rememberSaveable { mutableStateOf(initial.currencyCode) }
    var coverColor by rememberSaveable { mutableStateOf(initial.coverColor) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val hasAmounts = if (ledger == null) false else {
        remember(ledger.id) { viewModel.observeLedgerHasAmounts(ledger.id) }
            .collectAsStateWithLifecycle<Boolean?>(initialValue = null).value
    }
    val canChangeCurrency = hasAmounts == false
    val back = { if (!saving) onBack() }

    FullScreenPage(
        onDismissRequest = back,
        title = { Text(if (ledger == null) "添加账本" else "修改账本") },
        text = {
            OutlinedTextField(name, { name = it }, label = { Text("账本名称") }, enabled = !saving, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = ledgerTextFieldColors())
            OutlinedTextField(note, { note = it }, label = { Text("备注（选填）") }, enabled = !saving, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = ledgerTextFieldColors())
            Text("货币单位", modifier = Modifier.padding(top = 10.dp))
            LedgerCurrencyPicker(if (canChangeCurrency) currency else initial.currencyCode, enabled = canChangeCurrency && !saving) { currency = it }
            if (hasAmounts == true) {
                Text("已有金额记录，币种不可修改", style = MaterialTheme.typography.bodySmall)
            }
            Text("封面颜色", modifier = Modifier.padding(top = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(0xFFFFC107L, 0xFF4CAF50L, 0xFF2196F3L, 0xFF9C27B0L, 0xFFFF7043L).forEach { color ->
                    Box(
                        Modifier.size(32.dp).background(Color(color), CircleShape)
                            .clickable(enabled = !saving) { coverColor = color },
                        contentAlignment = Alignment.Center
                    ) { if (coverColor == color) Text("✓", color = Color.White, fontWeight = FontWeight.Bold) }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        },
        confirmButton = {
            Button(enabled = !saving, onClick = {
                saving = true
                error = null
                viewModel.saveLedger(
                    ledger?.id,
                    LedgerInput(name, note, coverColor, if (canChangeCurrency) currency else initial.currencyCode)
                ) { result ->
                    saving = false
                    if (result == null) onBack() else error = result
                }
            }) { Text("保存") }
        },
        dismissButton = { Button(enabled = !saving, onClick = back) { Text("返回") } }
    )
}

@Composable
private fun LedgerDeleteConfirmation(ledger: Ledger, isLastLedger: Boolean, viewModel: LedgerViewModel, onClose: () -> Unit) {
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!deleting) onClose() },
        title = { Text("删除账本") },
        text = {
            Column {
                Text("确定删除「${ledger.name}」？该账本的账单、预算、资产和自定义类别等数据将一并删除。此操作无法恢复。")
                if (isLastLedger) Text("删除最后一个账本后，会自动新建一个空白的「个人」账本。", modifier = Modifier.padding(top = 8.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !deleting, onClick = {
                deleting = true
                error = null
                viewModel.deleteLedger(ledger.id) { result ->
                    deleting = false
                    if (result == null) onClose() else error = result
                }
            }) { Text(if (deleting) "正在删除…" else "确认删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !deleting, onClick = onClose, colors = ledgerTextButtonColors()) { Text("取消") } }
    )
}
