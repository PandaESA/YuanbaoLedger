package com.yuanbao.ledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuanbao.ledger.FullScreenPage
import com.yuanbao.ledger.ledgerTextButtonColors
import com.yuanbao.ledger.ledgerTextFieldColors
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.CsvCategoryChoice
import com.yuanbao.ledger.data.repository.CsvDestinationCategory
import com.yuanbao.ledger.data.repository.CsvImportResult
import com.yuanbao.ledger.data.repository.CsvImportTarget
import com.yuanbao.ledger.domain.CsvBill
import com.yuanbao.ledger.domain.CsvBillTotals
import com.yuanbao.ledger.domain.CsvCategory
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.TRANSACTION_CSV_HEADER
import com.yuanbao.ledger.domain.csvLabel
import com.yuanbao.ledger.domain.ledgerCurrency
import com.yuanbao.ledger.domain.STORED_AMOUNT_SCALE
import java.math.BigDecimal

/** The system may recreate the activity while the picker is open. Keep the callback at the app root. */
@Composable
internal fun rememberCsvImportPicker(model: CsvImportViewModel): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), model::documentSelected)
    return {
        try { launcher.launch(arrayOf("*/*")) }
        catch (_: android.content.ActivityNotFoundException) { model.pickerFailed() }
        catch (_: SecurityException) { model.pickerFailed() }
    }
}

@Composable
internal fun CsvImportPage(
    model: CsvImportViewModel,
    ledgers: List<Ledger>,
    onChooseFile: () -> Unit,
    onClose: () -> Unit,
    onViewBills: (CsvImportResult) -> Unit
) {
    val state by model.state.collectAsStateWithLifecycle()
    val selected = ledgers.firstOrNull { it.isSelected }
    val listState = rememberLazyListState()
    val result = state.result
    val preview = state.preview
    val source = preview?.ledger
    val idle = state.phase == null
    val currency = source?.currency ?: state.target?.currency.orEmpty()
    val duplicateCount = state.review?.duplicateLines?.size ?: 0
    val largeFont = LocalDensity.current.fontScale >= 2f
    var showGuide by rememberSaveable { mutableStateOf(false) }
    var showCategories by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selected, state.target, idle) {
        if (selected != null && state.target == null && idle) model.selectTarget(CsvImportTarget.Existing(selected))
    }
    LaunchedEffect(preview, result, state.error) {
        if (preview != null || result != null || state.error != null) listState.scrollToItem(0)
    }

    FullScreenPage(
        onDismissRequest = { if (model.close()) onClose() },
        title = { Text("导入 CSV", fontWeight = FontWeight.SemiBold) },
        text = {}, confirmButton = {}, dismissButton = {},
        backDescription = "返回设置",
        footerContent = {
            val action = when {
                result != null -> "查看导入账单" to { if (model.close()) onViewBills(result) }
                preview != null -> "确认导入" to model::importBills
                else -> "选择 CSV 文件" to onChooseFile
            }
            Button(onClick = action.second, enabled = idle && (result != null ||
                if (preview == null) state.target != null else state.canImport)) { Text(action.first) }
        },
        bodyContent = { modifier ->
            LazyColumn(modifier.semantics { contentDescription = "CSV 导入内容" }, state = listState,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.phase?.let { phase -> item { Text(phase.label) } }
                state.error?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
                if (result != null) {
                    item {
                        ImportSection("导入完成") {
                            CsvTotals(result.totals, result.currency)
                            result.restoredAssets?.let { Text("已恢复 $it 个资产账户、${result.restoredSnapshots} 条历史快照") }
                            if (result.skipped > 0) Text("已跳过 ${result.skipped} 笔可能重复的账单")
                        }
                    }
                } else {
                    if (preview != null) item {
                        ImportSection("文件预览") {
                            if (source != null) {
                                if (preview.requiresLegacyRecovery) {
                                    Text("旧版大备份可整份恢复，请选择新建账本或没有账单的账本。")
                                }
                                Text("来源账本 · ${source.name}（编号 ${source.sourceId}）")
                                val targetName = when (val target = state.target) {
                                    is CsvImportTarget.Existing -> target.name
                                    is CsvImportTarget.New -> target.name.ifBlank { "新建账本" }
                                    null -> "请选择账本"
                                }
                                Text("恢复到 · $targetName")
                                Text("导入币种 · ${ledgerCurrency(source.currency).label}")
                                Text("账本备注 · ${source.note.ifBlank { "空" }}")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("封面颜色")
                                    Box(Modifier.size(24.dp).background(Color(source.coverColor), MaterialTheme.shapes.small))
                                    Text("#${source.coverColor.toString(16).padStart(8, '0').uppercase()}")
                                }
                                Text("${preview.assetCount} 个资产账户、${preview.snapshotCount} 条历史快照")
                            }
                            if (preview.firstDate != null) Text("${preview.firstDate} 至 ${preview.lastDate}")
                            CsvTotals(preview.totals, currency)
                            preview.sample.forEach { CsvBillPreview(it, currency) }
                            val remaining = preview.totals.count - preview.sample.size
                            if (remaining > 0) Text("另有 $remaining 笔账单")
                            TextButton(onClick = onChooseFile, enabled = idle, colors = ledgerTextButtonColors()) { Text("重新选择文件") }
                        }
                    }
                    if (!largeFont && (preview == null || showGuide)) item { CsvImportGuide() }
                    item {
                        ImportSection("目标账本") {
                            CsvTargetInput(state.target, ledgers, idle, source != null, model)
                            Text(if (source == null) "CSV 金额按所选账本币种记入，请核对币种。"
                                else "确认后将备份的币种、备注和封面颜色应用到此目标账本。",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (largeFont && (preview == null || showGuide)) item { CsvImportGuide() }
                    if (state.review?.alreadyImported == true) item {
                        Text("此文件已导入该账本。可选择其他账本或文件。", color = MaterialTheme.colorScheme.error)
                    } else if (preview != null) {
                        val keys = preview.categoryCounts.keys.toList()
                        val options = state.categories.groupBy { it.key.type }
                        if (source == null) {
                            item {
                                val unresolved = keys.size - state.choices.size
                                Text("类别映射", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                if (unresolved > 0) Text("还有 $unresolved 个类别需要选择")
                            }
                            items(keys, key = { "${it.type}:${it.name}" }) { category ->
                                CsvMappingInput(category, preview.categoryCounts.getValue(category), options[category.type].orEmpty(),
                                    state.choices[category], idle) { model.mapCategory(category, it) }
                            }
                        }
                        if (state.review?.replacesAssets == true) item {
                            ImportSection("目标账本已有资产数据") {
                                Text("恢复会用文件中的资产账户和历史快照替换目标账本的资产数据。请核对文件后确认。")
                                Row {
                                    Checkbox(checked = state.replaceAssets, onCheckedChange = model::replaceAssets, enabled = idle,
                                        modifier = Modifier.semantics { contentDescription = "确认替换资产账户与历史" })
                                    Text("确认替换资产账户与历史", modifier = Modifier.padding(top = 12.dp))
                                }
                            }
                        }
                        if (duplicateCount > 0 && (source != null || keys.size == state.choices.size)) item {
                            ImportSection("发现 $duplicateCount 笔可能重复的账单") {
                                Text("以下账单在目标账本有相同的日期、类型、类别、金额和备注。")
                                state.duplicateSample.forEach { CsvBillPreview(it, currency) }
                                if (duplicateCount > state.duplicateSample.size) {
                                    Text("另有 ${duplicateCount - state.duplicateSample.size} 笔可能重复")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = state.skipDuplicates == false, onClick = { model.skipDuplicates(false) },
                                        enabled = idle, label = { Text("保留全部") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = state.skipDuplicates == true, onClick = { model.skipDuplicates(true) },
                                        enabled = idle, label = { Text("跳过这些账单") }, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    item {
                        if (preview != null) OutlinedButton(onClick = { showGuide = !showGuide },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                            Text(if (showGuide) "收起导入规范" else "查看导入规范")
                        }
                        OutlinedButton(onClick = { showCategories = !showCategories }, enabled = state.categories.isNotEmpty(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                            Text(if (showCategories) "收起可用类别" else "查看可用类别")
                        }
                    }
                    if (showCategories) items(TransactionType.entries) { type ->
                        val names = state.categories.filter { it.key.type == type }.map { it.key.name }.distinct()
                        if (names.isNotEmpty()) ImportSection("${type.csvLabel}类别") {
                            SelectionContainer { Text(names.joinToString("、")) }
                        }
                    }
                }
            }
        }
    )
}

@Composable
private fun CsvImportGuide() {
    ImportSection("CSV 导入规范") {
        Text("元宝记账导出的账本备份 CSV 可恢复账本设置、账单和资产历史。请先核对目标账本。")
        Text("用表格软件填写后另存为 CSV UTF-8（逗号分隔），或直接选择元宝记账导出的 CSV。每行一笔账单，第一行保留下列五个表头。")
        SelectionContainer {
            Text("$TRANSACTION_CSV_HEADER\n2026-11-01,支出,餐饮,32.50,午餐\n2026-11-05,收入,工资,6800.00,11月工资")
        }
        Text("日期填 yyyy-MM-dd，例如 2026-11-01。类型只能填「收入」或「支出」。")
        Text("类别填写对应收支类型下的名称，可在本页查看可用类别。需要确认的类别会在预览中标出。同一类型的同名类别如需分别统计，请先在表中区分名称。")
        Text("金额填大于 0 的数字。日元、韩元和越南盾填写整数，其他币种最多两位小数。使用英文小数点，去掉货币符号和千位分隔符。")
        Text("备注可留空，保留该列。手动编辑时，用双引号包住含英文逗号、双引号或换行的备注，并把其中的双引号写成两个。")
        Text("每个文件最多 10 万笔。此格式用于迁移收支账单。预算额度和资产余额在 App 中单独管理。",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CsvTargetInput(target: CsvImportTarget?, ledgers: List<Ledger>, enabled: Boolean, hasBackup: Boolean, model: CsvImportViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val largeFont = LocalDensity.current.fontScale >= 2f
    Box {
        OutlinedButton(
            onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
        ) {
            Text(when (target) {
                is CsvImportTarget.Existing -> "${target.name} · ${ledgerCurrency(target.currency).label}"
                is CsvImportTarget.New -> "新建账本"
                null -> "选择账本"
            }, maxLines = if (largeFont) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ledgers.forEach { ledger ->
                DropdownMenuItem(text = { Text("${ledger.name} · ${ledgerCurrency(ledger.currencyCode).label}") }, onClick = {
                    expanded = false
                    model.selectTarget(CsvImportTarget.Existing(ledger))
                })
            }
            DropdownMenuItem(text = { Text("新建账本") }, onClick = {
                expanded = false
                model.selectTarget(target as? CsvImportTarget.New ?: CsvImportTarget.New(currency = target?.currency ?: "CNY"))
            })
        }
    }
    if (target is CsvImportTarget.New) {
        OutlinedTextField(value = target.name, onValueChange = { model.updateNewTarget(name = it) },
            enabled = enabled, label = { Text("新账本名称") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = ledgerTextFieldColors())
        LedgerCurrencyPicker(target.currency, enabled && !hasBackup) { model.updateNewTarget(currency = it) }
    }
}

@Composable
private fun CsvMappingInput(source: CsvCategory, count: Int, targets: List<CsvDestinationCategory>,
                            choice: CsvCategoryChoice?, enabled: Boolean, onChoose: (CsvCategoryChoice) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val destination = targets.firstOrNull { it.id == (choice as? CsvCategoryChoice.Existing)?.id }
    val title = "${source.type.csvLabel}／${source.name} · $count 笔"
    val largeFont = LocalDensity.current.fontScale >= 2f
    ImportSection(title) {
        Box {
            OutlinedButton(
                onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
            ) {
                Text(when (choice) {
                    CsvCategoryChoice.Create -> "将新建自定义类别「${source.name}」"
                    is CsvCategoryChoice.Existing -> destination?.let { categoryLabel(it, targets) } ?: "请选择目标类别"
                    null -> "请选择目标类别"
                }, maxLines = if (largeFont) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                val hasExact = targets.any { it.key == source }
                if (!hasExact) DropdownMenuItem(text = { Text("新建自定义类别「${source.name}」") }, onClick = {
                    expanded = false
                    onChoose(CsvCategoryChoice.Create)
                })
                targets.forEach { item ->
                    DropdownMenuItem(text = { Text(categoryLabel(item, targets)) }, onClick = {
                        expanded = false
                        onChoose(CsvCategoryChoice.Existing(item.id))
                    })
                }
            }
        }
    }
}

private fun categoryLabel(category: CsvDestinationCategory, targets: List<CsvDestinationCategory>): String {
    val kind = if (category.isCustom) "自定义" else "内置"
    return if (targets.count { it.key == category.key && it.isCustom == category.isCustom } > 1) {
        "${category.key.name}（$kind #${category.id}）"
    } else "${category.key.name}（$kind）"
}

@Composable
private fun ImportSection(title: String, body: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            body()
        }
    }
}

@Composable
private fun CsvTotals(totals: CsvBillTotals, currency: String) {
    Text("${totals.count} 笔账单")
    val unit = ledgerCurrency(currency)
    Text("收入 $currency ${unit.number(BigDecimal(totals.income, STORED_AMOUNT_SCALE))}")
    Text("支出 $currency ${unit.number(BigDecimal(totals.expense, STORED_AMOUNT_SCALE))}")
}

@Composable
private fun CsvBillPreview(bill: CsvBill, currency: String) {
    val largeFont = LocalDensity.current.fontScale >= 2f
    val details = "第 ${bill.line} 行 · ${bill.date} · ${bill.category.type.csvLabel} · ${bill.category.name}"
    val amount = ledgerCurrency(currency).format(bill.amountInFen)
    val style = MaterialTheme.typography.bodySmall
    Text(if (largeFont) details else "$details · $amount", style = style)
    if (largeFont) Text(amount, style = style)
    if (bill.note.isNotBlank()) {
        val preview = bill.note.take(160)
        Text(if (largeFont && preview.length < bill.note.length) "$preview…" else preview, style = style,
            maxLines = if (largeFont) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
    }
}
