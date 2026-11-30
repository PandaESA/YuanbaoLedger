package com.yuanbao.ledger

import android.app.Activity
import android.app.DatePickerDialog
import android.view.WindowManager
import android.widget.Toast
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.domain.Category
import com.yuanbao.ledger.domain.ledgerCurrency
import com.yuanbao.ledger.domain.STORED_AMOUNT_SCALE
import com.yuanbao.ledger.domain.Asset
import com.yuanbao.ledger.domain.buildAssetTrendSeries
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.ReportCategory
import com.yuanbao.ledger.domain.reportCategorySlices
import com.yuanbao.ledger.data.local.MONTH_DETAIL_PAGE_SIZE
import com.yuanbao.ledger.data.repository.DetailDay
import com.yuanbao.ledger.data.repository.ChartScope
import com.yuanbao.ledger.data.repository.MonthlyReportWindow
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.BudgetState
import com.yuanbao.ledger.domain.CategoryBudget
import com.yuanbao.ledger.domain.TrendRange
import com.yuanbao.ledger.domain.ringSliceAt
import com.yuanbao.ledger.ui.AboutPage
import com.yuanbao.ledger.ui.LedgerViewModel
import com.yuanbao.ledger.ui.NewRecordState
import com.yuanbao.ledger.ui.LedgerManagerDialog
import com.yuanbao.ledger.ui.ReferenceTabs
import com.yuanbao.ledger.ui.ReferenceTrendChart
import com.yuanbao.ledger.ui.MonthlyReportExportViewModel
import com.yuanbao.ledger.ui.rememberMonthlyReportExport
import com.yuanbao.ledger.ui.CsvExportAction
import com.yuanbao.ledger.ui.CsvExportViewModel
import com.yuanbao.ledger.ui.rememberCsvExport
import com.yuanbao.ledger.ui.CsvImportPage
import com.yuanbao.ledger.ui.CsvImportViewModel
import com.yuanbao.ledger.ui.rememberCsvImportPicker
import com.yuanbao.ledger.ui.MonthlyReportActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val ReportBackground = Color(0xFFF3F4F6)

private enum class Tab(val label: String) { DETAIL("明细"), CHART("图表"), DISCOVER("发现"), PROFILE("我的") }
private enum class ChartPeriod(val label: String) { WEEK("周"), MONTH("月"), YEAR("年") }
private enum class AssetMetric(val label: String) { ASSETS("资产"), LIABILITIES("负债"), NET_WORTH("净资产") }
private val LocalLedgerCurrency = compositionLocalOf { "CNY" }
private val LedgerInk = Color(0xFF292929)
private val LedgerCanvas = Color(0xFFF4F5F7)
internal val ThemeColors = listOf(
    "元宝黄" to 0xFFFFD83DL,
    "紫色" to 0xFF6750A4L,
    "蓝色" to 0xFF1565C0L,
    "绿色" to 0xFF2E7D32L,
    "橙色" to 0xFFE65100L,
    "粉色" to 0xFFAD1457L,
    "Baby Pink" to 0xFFF4C2C2L,
    "薄荷绿" to 0xFFB9E6D0L,
    "雾霾蓝" to 0xFFBDD7EEL,
    "薰衣草紫" to 0xFFD9CCFAL,
)

internal fun Color.contrastAgainst(background: Color): Float {
    val foregroundLuminance = luminance()
    val backgroundLuminance = background.luminance()
    return (maxOf(foregroundLuminance, backgroundLuminance) + 0.05f) /
        (minOf(foregroundLuminance, backgroundLuminance) + 0.05f)
}

internal fun themeForeground(color: Color): Color = when {
    Color.White.contrastAgainst(color) >= 4.5f -> Color.White
    LedgerInk.contrastAgainst(color) >= 4.5f -> LedgerInk
    else -> Color.Black
}

internal fun Color.mutedOn(background: Color, alpha: Float): Color {
    val muted = copy(alpha = alpha).compositeOver(background)
    return if (muted.contrastAgainst(background) >= 4.5f) muted else this
}

@Composable
internal fun ledgerTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LedgerInk, focusedLabelColor = LedgerInk, cursorColor = LedgerInk,
)

@Composable
internal fun ledgerTextButtonColors() = ButtonDefaults.textButtonColors(contentColor = LedgerInk)

@Composable
fun YuanbaoApp(viewModel: LedgerViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val view = LocalView.current
    var tab by rememberSaveable { mutableStateOf(Tab.DETAIL) }
    val newRecord by viewModel.newRecord.collectAsStateWithLifecycle()
    var actionTransactionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var actionLedgerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var transactionAction by rememberSaveable { mutableStateOf("详情") }
    var showLedgers by remember { mutableStateOf(false) }
    var showBudget by remember { mutableStateOf(false) }
    var showAssets by remember { mutableStateOf(false) }
    var showBills by rememberSaveable { mutableStateOf(false) }
    var showDiscoverBill by rememberSaveable { mutableStateOf(false) }
    var showCategorySettings by remember { mutableStateOf(false) }
    var showDefaultTypeSettings by remember { mutableStateOf(false) }
    var showThemeSettings by remember { mutableStateOf(false) }
    val themeColor by viewModel.themeColor.collectAsStateWithLifecycle()
    val activeLedger by viewModel.selectedLedger.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val reportExport = rememberMonthlyReportExport()
    val csvExport = rememberCsvExport()
    val csvImport: CsvImportViewModel = hiltViewModel()
    val chooseCsvFile = rememberCsvImportPicker(csvImport)
    val primaryColor = Color(themeColor)
    val onPrimaryColor = themeForeground(primaryColor)
    SideEffect {
        (context as? Activity)?.window?.let { window ->
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = onPrimaryColor != Color.White
                isAppearanceLightNavigationBars = true
            }
        }
    }
    MaterialTheme(colorScheme = lightColorScheme(
        primary = primaryColor,
        onPrimary = onPrimaryColor,
        primaryContainer = primaryColor,
        onPrimaryContainer = onPrimaryColor,
        secondary = Color(0xFF555555),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFF0F0F0),
        onSecondaryContainer = LedgerInk,
        background = Color.White,
        surface = Color.White,
        surfaceContainer = Color.White,
        surfaceContainerHigh = Color.White,
        onSurface = LedgerInk,
        surfaceVariant = Color(0xFFF1F1F1),
        onSurfaceVariant = Color(0xFF686868),
        outline = Color(0xFF6C6C6C)
    )) {
        CompositionLocalProvider(LocalLedgerCurrency provides (activeLedger?.currencyCode ?: "CNY")) {
            Scaffold(containerColor = primaryColor, contentColor = MaterialTheme.colorScheme.onSurface, bottomBar = {
                BottomBar(tab, onTab = { tab = it }, onRecord = viewModel::openNewRecord)
            }) { padding ->
            when (tab) {
                Tab.DETAIL -> DetailScreen(
                    Modifier.padding(padding),
                    viewModel,
                    activeLedger,
                    onManageLedgers = { showLedgers = true },
                    onManageBudget = { showBudget = true },
                    onManageAssets = { showAssets = true },
                    onManageCategories = { showCategorySettings = true },
                    onOpenBills = { showBills = true },
                    onTransactionAction = { ledgerId, row, action ->
                        actionLedgerId = ledgerId
                        actionTransactionId = row.id
                        transactionAction = action
                    }
                )
                Tab.PROFILE -> ProfileScreen(
                    modifier = Modifier.padding(padding),
                    viewModel = viewModel,
                    ledgerName = activeLedger?.name,
                    onManageLedgers = { showLedgers = true },
                    onManageCategories = { showCategorySettings = true },
                    onManageDefaultType = { showDefaultTypeSettings = true },
                    onManageTheme = { showThemeSettings = true },
                    csvExport = csvExport,
                    onExport = { csvExport.prepare(viewModel.selectedLedger.value) },
                    onExportBackup = { csvExport.prepare(viewModel.selectedLedger.value, includeBackup = true) },
                    csvImport = csvImport,
                    onChooseCsvFile = chooseCsvFile,
                    onViewImportedBills = { ledgerId, date ->
                        viewModel.selectMonth(date.year, date.monthValue)
                        viewModel.selectLedger(ledgerId)
                        tab = Tab.DETAIL
                    }
                )
                Tab.CHART -> ChartsScreen(Modifier.padding(padding), viewModel, activeLedger?.id)
                Tab.DISCOVER -> DiscoverScreen(
                    modifier = Modifier.padding(padding),
                    viewModel = viewModel,
                    ledgerId = activeLedger?.id,
                    budgetOpen = showBudget,
                    onOpenBills = { showDiscoverBill = true },
                    onManageBudget = { showBudget = true },
                    onManageAssets = { showAssets = true }
                )
                else -> PlaceholderScreen(Modifier.padding(padding), tab.label)
            }
            }
            if (newRecord.open) RecordDialog(
                viewModel, onDismiss = viewModel::closeNewRecord,
                onManageCategories = { showCategorySettings = true }, newRecord = newRecord
            )
            if (actionTransactionId != null && actionLedgerId != null) key(actionLedgerId, actionTransactionId) {
                TransactionActions(viewModel, actionLedgerId!!, actionTransactionId!!, transactionAction,
                    onDismiss = { actionTransactionId = null; actionLedgerId = null },
                    onManageCategories = { showCategorySettings = true })
            }
            if (showLedgers) LedgerManagerDialog(viewModel, onDismiss = { showLedgers = false })
            if (showBudget) BudgetDialog(viewModel, onDismiss = { showBudget = false })
            if (showAssets) AssetManagerDialog(viewModel, onDismiss = { showAssets = false })
            if (showBills) BillReportDialog(viewModel, reportExport, onDismiss = { showBills = false })
            if (showDiscoverBill) {
                val month by viewModel.currentMonth.collectAsStateWithLifecycle()
                BillReportDialog(viewModel, reportExport, onDismiss = { showDiscoverBill = false }, initialMonth = month)
            }
            if (showCategorySettings) CategoryManagerDialog(viewModel, onDismiss = { showCategorySettings = false })
            if (showDefaultTypeSettings) DefaultTypeDialog(viewModel, onDismiss = { showDefaultTypeSettings = false })
            if (showThemeSettings) ThemeDialog(viewModel, onDismiss = { showThemeSettings = false })
        }
    }
}

@Composable
private fun BottomBar(selected: Tab, onTab: (Tab) -> Unit, onRecord: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding()) {
        HorizontalDivider(color = Color(0xFFF0F0F0))
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BottomItem(Icons.AutoMirrored.Filled.List, Tab.DETAIL, selected, onTab)
            BottomItem(Icons.Outlined.BarChart, Tab.CHART, selected, onTab)
            Column(Modifier.weight(1f).semantics { contentDescription = "记账" }.clickable(role = Role.Button, onClick = onRecord), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(32.dp)) }
                Text("记账", modifier = Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelSmall)
            }
            BottomItem(Icons.Outlined.Explore, Tab.DISCOVER, selected, onTab)
            BottomItem(Icons.Outlined.PersonOutline, Tab.PROFILE, selected, onTab)
        }
    }
}

@Composable
private fun RowScope.BottomItem(icon: ImageVector, tab: Tab, selected: Tab, onTab: (Tab) -> Unit) {
    Column(Modifier.weight(1f).heightIn(min = 56.dp).semantics { contentDescription = tab.label; this.selected = tab == selected }.clickable { onTab(tab) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(32.dp).background(if (tab == selected) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (tab == selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.outline, modifier = Modifier.size(24.dp))
        }
        Text(tab.label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun FullScreenPage(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    icon: (@Composable () -> Unit)? = null,
    headerContent: (@Composable () -> Unit)? = null,
    footerContent: (@Composable RowScope.() -> Unit)? = null,
    bodyContent: (@Composable (Modifier) -> Unit)? = null,
    headerColor: Color = MaterialTheme.colorScheme.primary,
    headerContentColor: Color = MaterialTheme.colorScheme.onPrimary,
    backDescription: String = "返回"
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val dialogView = LocalView.current
        val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window
        val lightStatusBar = themeForeground(headerColor) != Color.White
        SideEffect {
            dialogWindow?.let { window ->
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
                if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                WindowCompat.setDecorFitsSystemWindows(window, false)
                WindowCompat.getInsetsController(window, dialogView).apply {
                    isAppearanceLightStatusBars = lightStatusBar
                    isAppearanceLightNavigationBars = true
                }
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().imePadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                Surface(color = headerColor, contentColor = headerContentColor) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onDismissRequest, modifier = Modifier.padding(end = 8.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backDescription)
                            }
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { title() }
                            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { icon?.invoke() }
                        }
                        headerContent?.let {
                            Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) { it() }
                        }
                    }
                }
                if (bodyContent != null) {
                    bodyContent(Modifier.weight(1f).fillMaxWidth())
                } else {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)
                    ) { text() }
                }
                HorizontalDivider(color = Color(0xFFF0F0F0))
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp),
                    horizontalArrangement = if (footerContent == null) Arrangement.End else Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (footerContent == null) {
                        dismissButton()
                        Spacer(Modifier.width(8.dp))
                        confirmButton()
                    } else {
                        footerContent.invoke(this)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun DetailScreen(
    modifier: Modifier,
    viewModel: LedgerViewModel,
    ledger: Ledger?,
    onManageLedgers: () -> Unit,
    onManageBudget: () -> Unit,
    onManageAssets: () -> Unit,
    onManageCategories: () -> Unit,
    onOpenBills: () -> Unit,
    onTransactionAction: (Long, TransactionDetail, String) -> Unit
) {
    val month by viewModel.currentMonth.collectAsStateWithLifecycle()
    var showMonthPicker by remember { mutableStateOf(false) }
    key(ledger?.id, month) {
        DetailHomeList(modifier, viewModel, ledger, month, { showMonthPicker = true }, onManageLedgers,
            onManageBudget, onManageAssets, onOpenBills, onTransactionAction)
    }
    if (showMonthPicker) {
        MonthPickerDialog(
            currentMonth = month,
            onSelect = { viewModel.selectMonth(it.year, it.monthValue); showMonthPicker = false },
            onDismiss = { showMonthPicker = false }
        )
    }
}

private data class DetailDayGroup(val day: DetailDay, val firstBill: Int, val headingIndex: Int)

private fun List<DetailDayGroup>.billIndex(itemIndex: Int): Int {
    val group = lastOrNull { it.headingIndex <= itemIndex } ?: return 0
    return group.firstBill + (itemIndex - group.headingIndex - 1).coerceIn(0, group.day.billCount - 1)
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun DetailHomeList(
    modifier: Modifier,
    viewModel: LedgerViewModel,
    ledger: Ledger?,
    month: YearMonth,
    onSelectMonth: () -> Unit,
    onManageLedgers: () -> Unit,
    onManageBudget: () -> Unit,
    onManageAssets: () -> Unit,
    onOpenBills: () -> Unit,
    onTransactionAction: (Long, TransactionDetail, String) -> Unit
) {
    val pages = remember { MutableStateFlow(0..0) }
    val window = if (ledger == null) null else {
        remember(viewModel, ledger.id, month) { viewModel.observeHomeWindow(ledger.id, month, pages) }
            .collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate).value
    }
    val groups = remember(window?.summary) {
        var firstBill = 0
        window?.summary?.days.orEmpty().mapIndexed { index, day ->
            // The summary and quick actions precede the date headings.
            DetailDayGroup(day, firstBill, 2 + index + firstBill).also { firstBill += day.billCount }
        }
    }
    val listState = rememberLazyListState()
    var shown by remember { mutableStateOf(false) }
    val needsRestoredPage = if (!shown && window != null && groups.isNotEmpty()) {
        val bill = groups.billIndex(listState.firstVisibleItemIndex)
        if (window.page.rowAt(bill) == null) {
            LaunchedEffect(bill) {
                val page = bill / MONTH_DETAIL_PAGE_SIZE
                pages.value = page..page
            }
            true
        } else false
    } else false
    val ready = window?.takeUnless { needsRestoredPage }
    val income = ready?.summary?.incomeInFen
    val expense = ready?.summary?.expenseInFen
    if (ready != null && !shown) SideEffect { shown = true }
    if (ready != null && groups.isNotEmpty()) {
        val tailIndex = 1 + groups.size + ready.summary.billCount
        val tailLoaded = ready.page.rowAt(ready.summary.billCount - 1) != null
        val latestTailLoaded by rememberUpdatedState(tailLoaded)
        var waitingAtEnd by remember { mutableStateOf(false) }
        LaunchedEffect(listState, groups, tailIndex) {
            snapshotFlow {
                val first = groups.billIndex(listState.firstVisibleItemIndex)
                val visibleEnd = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: listState.firstVisibleItemIndex
                val last = maxOf(first, groups.billIndex(visibleEnd + 8))
                val atEnd = visibleEnd >= tailIndex && !listState.canScrollForward
                (first / MONTH_DETAIL_PAGE_SIZE..last / MONTH_DETAIL_PAGE_SIZE) to atEnd
            }.collect { (requested, atEnd) ->
                if (!latestTailLoaded) waitingAtEnd = atEnd
                pages.value = requested
            }
        }
        LaunchedEffect(waitingAtEnd, tailLoaded, tailIndex) {
            if (waitingAtEnd && tailLoaded) {
                listState.scrollToItem(tailIndex)
                waitingAtEnd = false
            }
        }
    }
    // Keep the saved position until its page is ready to lay out.
    val renderedState = if (ready == null) rememberLazyListState() else listState
    LazyColumn(modifier.fillMaxSize().background(Color.White).semantics { contentDescription = "首页明细列表" }, state = renderedState) {
        item {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary)
                    .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 18.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onManageLedgers, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.AccountBalanceWallet, contentDescription = "切换账本", tint = MaterialTheme.colorScheme.onPrimary)
                    }
                    Text(
                        ledger?.name ?: "个人",
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = if (LocalDensity.current.fontScale >= 2f) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.size(44.dp))
                }
                Box(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    val compact = LocalDensity.current.fontScale > 1.2f || listOfNotNull(income, expense).any { formatMoney(it).length > 13 }
                    val date: @Composable () -> Unit = {
                        Column(Modifier.clickable(onClick = onSelectMonth).semantics { contentDescription = "选择年月" }) {
                            Text("${month.year}年", color = MaterialTheme.colorScheme.onPrimary.mutedOn(MaterialTheme.colorScheme.primary, 0.68f), style = MaterialTheme.typography.titleSmall)
                            Text("${month.monthValue}月  ▾", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (compact) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        date()
                        MetricGrid(listOf("收入" to (income?.let { formatMoney(it) } ?: "—"), "支出" to (expense?.let { formatMoney(it) } ?: "—")), MaterialTheme.colorScheme.onPrimary, columns = 2, background = MaterialTheme.colorScheme.primary)
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { date() }
                        AmountSummary("收入", income, MaterialTheme.colorScheme.onPrimary, Modifier.weight(1f))
                        AmountSummary("支出", expense, MaterialTheme.colorScheme.onPrimary, Modifier.weight(1f))
                    }
                }
            }
        }
        item {
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 6.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailQuickAction(Icons.AutoMirrored.Filled.ReceiptLong, "账单", onOpenBills)
                    DetailQuickAction(Icons.Default.AccountBalanceWallet, "预算", onManageBudget)
                    DetailQuickAction(Icons.Default.AccountBalance, "资产管家", onManageAssets)
                    DetailQuickAction(Icons.AutoMirrored.Filled.List, "账本", onManageLedgers)
                }
            }
        }
        if (ready == null || groups.isEmpty()) item {
            Text(
                if (ledger == null) "正在准备默认账本…" else if (ready == null) "正在加载账单…" else "这个月还没有账单，点击底部“记账”开始记录。",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
                color = MaterialTheme.colorScheme.outline
            )
        }
        if (ready != null && ledger != null) groups.forEach { (day, firstBill) ->
            item(key = day.date.toString()) {
                val totals = listOfNotNull(day.incomeInFen.takeIf { it > 0 }?.let { "收：${formatMoney(it)}" }, day.expenseInFen.takeIf { it > 0 }?.let { "支：${formatMoney(it)}" }).joinToString("   ")
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 16.dp, bottom = 8.dp)) {
                    Text(day.date.format(DateTimeFormatter.ofPattern("MM月dd日  EEEE", Locale.CHINA)), fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                    if (totals.isNotEmpty()) Text(totals, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 4.dp))
                }
            }
            items(day.billCount, key = { index ->
                ready.page.rowAt(firstBill + index)?.id ?: "detail-loading-${firstBill + index}"
            }) { index ->
                val row = ready.page.rowAt(firstBill + index)
                if (row == null) {
                    Box(Modifier.fillMaxWidth().height(88.dp).padding(horizontal = 18.dp, vertical = 36.dp).background(ReportBackground))
                } else {
                    var menu by remember { mutableStateOf(false) }
                    Box(Modifier.fillMaxWidth()) {
                        TransactionItem(row, Modifier
                            .background(if (menu) ReportBackground else Color.Transparent)
                            .semantics { contentDescription = "账单 ${row.id}" }
                            .combinedClickable(onClick = { onTransactionAction(ledger.id, row, "详情") }, onLongClickLabel = "账单操作",
                                onLongClick = { menu = true })
                            .padding(horizontal = 18.dp))
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.widthIn(min = 180.dp)) {
                            listOf("删除", "修改", "查看明细").forEach { action ->
                                DropdownMenuItem(text = { Text(action) }, onClick = {
                                    menu = false
                                    onTransactionAction(ledger.id, row, if (action == "查看明细") "详情" else action)
                                })
                            }
                        }
                    }
                }
                if (index < day.billCount - 1) HorizontalDivider(color = Color(0xFFF2F2F2), modifier = Modifier.padding(start = 70.dp))
            }
        }
    }
}

@Composable
private fun TransactionActions(
    viewModel: LedgerViewModel, ledgerId: Long, transactionId: Long, initialAction: String,
    onDismiss: () -> Unit, onManageCategories: () -> Unit
) {
    var page by rememberSaveable { mutableStateOf(initialAction) }
    var returnToDetail by rememberSaveable { mutableStateOf(initialAction == "详情") }
    var confirmDelete by rememberSaveable { mutableStateOf(initialAction == "删除") }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val lookup by remember(ledgerId, transactionId) {
        viewModel.observeTransaction(ledgerId, transactionId).map { true to it }
    }.collectAsStateWithLifecycle(false to null)
    val row = lookup.second
    if (row == null) {
        FullScreenPage(onDismissRequest = onDismiss, title = { Text("账单明细") },
            text = { Text(if (lookup.first) "账单不存在或已删除" else "正在加载账单…") },
            confirmButton = {}, dismissButton = {}, backDescription = "返回明细")
        return
    }
    if (page == "修改") {
        RecordDialog(viewModel,
            onDismiss = { if (returnToDetail) page = "详情" else onDismiss() },
            onManageCategories = onManageCategories, initialTransaction = row, recordLedgerId = ledgerId)
    } else if (page == "详情") {
        FullScreenPage(
            onDismissRequest = onDismiss, title = {}, text = {
                listOf(
                    "类型" to if (row.type == TransactionType.EXPENSE) "支出" else "收入",
                    "金额" to formatMoney(row.amountInFen),
                    "日期" to row.occurredAt.format(DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", Locale.CHINA)),
                    "备注" to row.note.ifBlank { "无" }
                ).forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(label, modifier = Modifier.widthIn(min = 48.dp), color = MaterialTheme.colorScheme.outline)
                        Text(value, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    }
                    HorizontalDivider(color = Color(0xFFEEEEEE))
                }
            },
            headerContent = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(68.dp).background(ReportBackground, CircleShape), contentAlignment = Alignment.Center) {
                        CategorySymbol(row.categoryName, row.iconKey, Modifier.size(40.dp))
                    }
                    Text(row.categoryName, modifier = Modifier.padding(top = 10.dp), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            },
            confirmButton = {}, dismissButton = {}, backDescription = "返回明细",
            footerContent = {
                TextButton(onClick = { returnToDetail = true; page = "修改" }, modifier = Modifier.weight(1f).semantics { contentDescription = "编辑账单" }) { Text("编辑", color = LedgerInk) }
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.weight(1f).semantics { contentDescription = "删除账单" }) { Text("删除", color = LedgerInk) }
            }
        )
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { if (!deleting) { confirmDelete = false; if (page == "删除") onDismiss() } },
        title = { Text("删除账单") },
        text = { Column {
            Text("确定删除这笔${if (row.type == TransactionType.EXPENSE) "支出" else "收入"} ${formatMoney(row.amountInFen)}？删除后无法恢复。")
            deleteError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = !deleting, modifier = Modifier.semantics { contentDescription = "确认删除账单" }, onClick = {
            deleting = true
            viewModel.deleteTransaction(ledgerId, transactionId) { error ->
                deleting = false
                if (error == null) onDismiss() else deleteError = error
            }
        }) { Text(if (deleting) "正在删除…" else "删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(enabled = !deleting, onClick = { confirmDelete = false; if (page == "删除") onDismiss() }) { Text("取消", color = LedgerInk) } }
    )
}

@Composable
private fun MonthPickerDialog(currentMonth: YearMonth, onSelect: (YearMonth) -> Unit, onDismiss: () -> Unit) {
    var selectedYear by remember(currentMonth.year) { mutableStateOf(currentMonth.year) }
    var selectedMonth by remember(currentMonth) { mutableStateOf(currentMonth.monthValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择年月") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                YearSelectorRow(selectedYear) { selectedYear = it }
                Box(Modifier.fillMaxWidth()) {
                    val columns = if (LocalDensity.current.fontScale > 1.2f) 2 else 4
                    Column {
                        (1..12).toList().chunked(columns).forEach { rowMonths ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowMonths.forEach { monthNumber ->
                                    FilterChip(selected = selectedMonth == monthNumber, onClick = { selectedMonth = monthNumber }, label = { Text("${monthNumber}月", maxLines = 1) }, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSelect(YearMonth.of(selectedYear, selectedMonth))
            }) { Text("确定") }
        },
        dismissButton = { Button(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun YearSelectorRow(year: Int, onYearChange: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 300.dp || LocalDensity.current.fontScale > 1.2f
        val previous: @Composable () -> Unit = { TextButton(onClick = { onYearChange((year - 1).coerceAtLeast(1)) }, enabled = year > 1) { Text("‹ 上一年", color = LedgerInk, maxLines = 1) } }
        val next: @Composable () -> Unit = { TextButton(onClick = { onYearChange((year + 1).coerceAtMost(9999)) }, enabled = year < 9999) { Text("下一年 ›", color = LedgerInk, maxLines = 1) } }
        if (compact) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${year}年", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { previous(); next() }
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            previous(); Text("${year}年", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); next()
        }
    }
}

@Composable
private fun RowScope.DetailQuickAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clickable(onClick = onClick).padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(40.dp).background(Color(0xFFFFF5C4), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = LedgerInk, modifier = Modifier.size(23.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

@Composable
private fun ChartsScreen(modifier: Modifier, viewModel: LedgerViewModel, ledgerId: Long?) {
    val month by viewModel.currentMonth.collectAsStateWithLifecycle()
    val weekStart by viewModel.currentWeekStart.collectAsStateWithLifecycle()
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }
    var period by remember { mutableStateOf(ChartPeriod.MONTH) }
    var chooseType by remember { mutableStateOf(false) }
    var showPie by remember { mutableStateOf(false) }
    var selectedCategory by remember(ledgerId) { mutableStateOf<ReportCategory?>(null) }
    val range = when (period) { ChartPeriod.WEEK -> TrendRange.WEEK; ChartPeriod.MONTH -> TrendRange.MONTH; ChartPeriod.YEAR -> TrendRange.YEAR }
    val start = when (period) { ChartPeriod.WEEK -> weekStart; ChartPeriod.MONTH -> month.atDay(1); ChartPeriod.YEAR -> month.atDay(1).withDayOfYear(1) }
    val end = when (period) { ChartPeriod.WEEK -> weekStart.plusDays(6); ChartPeriod.MONTH -> month.atEndOfMonth(); ChartPeriod.YEAR -> month.atMonthEndOfYear() }
    val scope = ledgerId?.let { ChartScope(it, type, range, start, end) }
    val overview = if (scope == null) null else key(scope) {
        remember(viewModel, scope) { viewModel.observeChartOverview(scope) }
            .collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate).value
    }
    val ranking = overview?.ranking.orEmpty()
    val total = overview?.totalInFen ?: 0L
    val maximum = ranking.firstOrNull()?.amountInFen?.coerceAtLeast(1) ?: 1L
    val days = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1
    val typeLabel = if (type == TransactionType.EXPENSE) "支出" else "收入"
    LazyColumn(modifier.fillMaxSize().background(Color.White).semantics { contentDescription = "收支图表列表" }) {
        item {
            Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { chooseType = true }, modifier = Modifier.semantics { contentDescription = "切换图表收支类型" }) {
                            Text("$typeLabel ▾", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = chooseType, onDismissRequest = { chooseType = false }) {
                            listOf(TransactionType.EXPENSE to "支出", TransactionType.INCOME to "收入").forEach { (option, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { type = option; chooseType = false })
                            }
                        }
                    }
                    ReferenceTabs(ChartPeriod.entries.map { it.label }, period.ordinal, "图表周期", background = MaterialTheme.colorScheme.primary) { period = ChartPeriod.entries[it] }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                ChartRangeControls(period, month, weekStart, viewModel, "图表")
                ChartQuickPeriods(period, month, viewModel)
                HorizontalDivider(color = Color(0xFFEEEEEE))
                if (overview == null) {
                    Text("正在加载图表…", modifier = Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outline)
                } else {
                    Text("总$typeLabel：${formatMoney(total)}", modifier = Modifier.padding(top = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val currency = ledgerCurrency(LocalLedgerCurrency.current)
                    Text("日均：${currency.format(currency.average(total, days))}", modifier = Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    key(scope) {
                        ReferenceTrendChart(overview.trend, range, LocalLedgerCurrency.current, "$typeLabel 金额趋势",
                            chartDateLabels(range, start, overview.trend.size))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${typeLabel}排行榜", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { showPie = !showPie }) { Text(if (showPie) "收起饼图" else "分类占比", color = LedgerInk) }
                }
                if (showPie && overview != null) {
                    if (ranking.isEmpty()) Text("暂无类别数据", modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline)
                    else key(scope) { ExpenseCategoryBreakdown(reportCategorySlices(ranking), interactive = true) }
                }
                if (overview != null && ranking.isEmpty()) Text("当前周期暂无${typeLabel}记录。", modifier = Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.outline)
            }
        }
        items(ranking, key = { requireNotNull(it.categoryId) }) { category ->
            Row(Modifier.fillMaxWidth().semantics { contentDescription = "查看分类账单 ${category.categoryId}" }
                .clickable { selectedCategory = category }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(ReportBackground, CircleShape), contentAlignment = Alignment.Center) {
                    CategorySymbol(category.name, category.iconKey, Modifier.size(25.dp))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(category.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Text("${"%.1f".format(category.amountInFen.toDouble() * 100 / total.coerceAtLeast(1))}%", modifier = Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall)
                        if (formatMoney(category.amountInFen).length <= 13) Text(formatMoney(category.amountInFen), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (formatMoney(category.amountInFen).length > 13) MoneyText(formatMoney(category.amountInFen), Modifier.fillMaxWidth().padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(6.dp).background(ReportBackground, CircleShape)) {
                        Box(Modifier.fillMaxWidth((category.amountInFen.toFloat() / maximum).coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary, CircleShape))
                    }
                }
            }
            HorizontalDivider(Modifier.padding(start = 68.dp), color = Color(0xFFF1F1F1))
        }
    }
    val category = selectedCategory
    if (scope != null && category != null) {
        FullScreenPage(
            onDismissRequest = { selectedCategory = null }, title = { Text(category.name, fontWeight = FontWeight.SemiBold) },
            text = {}, confirmButton = {}, dismissButton = {},
            headerContent = { ReferenceTabs(ChartPeriod.entries.map { it.label }, period.ordinal, "分类周期", background = MaterialTheme.colorScheme.primary) { period = ChartPeriod.entries[it] } },
            footerContent = { Button(onClick = { selectedCategory = null }, modifier = Modifier.fillMaxWidth()) { Text("返回图表") } },
            bodyContent = { bodyModifier ->
                val categoryId = requireNotNull(category.categoryId)
                key(scope, categoryId) {
                    ChartCategoryList(bodyModifier, viewModel, scope, categoryId, period, month, weekStart, typeLabel)
                }
            }
        )
    }
}

@Composable
private fun ChartCategoryList(
    modifier: Modifier, viewModel: LedgerViewModel, scope: ChartScope, categoryId: Long,
    period: ChartPeriod, month: YearMonth, weekStart: LocalDate, typeLabel: String
) {
    val pages = remember { MutableStateFlow(0..0) }
    val window by remember(viewModel, scope, categoryId) { viewModel.observeChartCategory(scope, categoryId, pages) }
        .collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate)
    val current = window
    val listState = rememberLazyListState()
    if (current != null && current.billCount > 0) {
        WatchLinearTransactionPages(listState, 1, current.billCount, current.page.rowAt(current.billCount - 1) != null, pages)
    }
    LazyColumn(modifier.semantics { contentDescription = "分类账单列表" }, state = listState, contentPadding = PaddingValues(16.dp)) {
        item(key = "chart-category-header") {
            ChartRangeControls(period, month, weekStart, viewModel, "分类")
            if (current == null) {
                Text("正在加载分类账单…", modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline)
            } else {
                Text("总$typeLabel ${formatMoney(current.totalInFen)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                ReferenceTrendChart(current.trend, scope.range, LocalLedgerCurrency.current, "分类金额趋势",
                    chartDateLabels(scope.range, scope.start, current.trend.size))
                Text("账单明细（${current.billCount}笔）", modifier = Modifier.padding(top = 20.dp, bottom = 8.dp), fontWeight = FontWeight.Bold)
                if (current.billCount == 0) Text("当前周期暂无账单", color = MaterialTheme.colorScheme.outline)
            }
        }
        if (current != null) items(current.billCount, key = { index ->
            current.page.rowAt(index)?.id ?: "chart-category-loading-$index"
        }) { index ->
            val row = current.page.rowAt(index)
            if (row != null) MonthlyBillTransactionRow(row)
            else Box(Modifier.fillMaxWidth().height(64.dp).padding(vertical = 24.dp).background(ReportBackground))
        }
    }
}

private fun YearMonth.atMonthEndOfYear(): LocalDate = YearMonth.of(year, 12).atEndOfMonth()

private fun chartDateLabels(range: TrendRange, start: LocalDate, count: Int): List<String> =
    (0 until count).map { if (range == TrendRange.YEAR) "${start.year}年${it + 1}月" else start.plusDays(it.toLong()).format(DateTimeFormatter.ofPattern("yyyy年M月d日")) }

@Composable
private fun ChartRangeControls(period: ChartPeriod, month: YearMonth, weekStart: LocalDate, viewModel: LedgerViewModel, description: String) {
    val label = when (period) {
        ChartPeriod.WEEK -> "${weekStart.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))}—${weekStart.plusDays(6).format(DateTimeFormatter.ofPattern("M月d日"))}"
        ChartPeriod.MONTH -> month.format(DateTimeFormatter.ofPattern("yyyy年MM月"))
        ChartPeriod.YEAR -> "${month.year}年"
    }
    fun move(offset: Long) { if (period == ChartPeriod.WEEK) viewModel.changeWeek(offset) else viewModel.changeMonth(offset * if (period == ChartPeriod.YEAR) 12 else 1) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { move(-1) }, modifier = Modifier.semantics { contentDescription = "上一个${description}周期" }) { Text("‹") }
        Text(label, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
        IconButton(onClick = { move(1) }, modifier = Modifier.semantics { contentDescription = "下一个${description}周期" }) { Text("›") }
    }
}

@Composable
private fun ChartQuickPeriods(period: ChartPeriod, month: YearMonth, viewModel: LedgerViewModel) {
    val now = YearMonth.now()
    val choices = when (period) {
        ChartPeriod.MONTH -> (4 downTo 0).map { offset -> now.minusMonths(offset.toLong()) to when (offset) { 0 -> "本月"; 1 -> "上月"; else -> "${now.minusMonths(offset.toLong()).monthValue}月" } }
        ChartPeriod.YEAR -> listOf(now.minusYears(1) to "去年", now to "今年")
        ChartPeriod.WEEK -> emptyList()
    }
    if (choices.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
        choices.forEach { (date, label) ->
            val selected = if (period == ChartPeriod.YEAR) month.year == date.year else month == date
            Column(Modifier.weight(1f).clickable { viewModel.selectMonth(date.year, if (period == ChartPeriod.YEAR) month.monthValue else date.monthValue) }.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) LedgerInk else MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.width(24.dp).height(2.dp).background(if (selected) LedgerInk else Color.Transparent))
            }
        }
    }
}

@Composable
private fun MoneyText(value: String, modifier: Modifier = Modifier, color: Color = LedgerInk, style: TextStyle = MaterialTheme.typography.bodyLarge, fontWeight: FontWeight? = null, textAlign: TextAlign = TextAlign.Start, scrollable: Boolean = false) {
    BoxWithConstraints(modifier) {
        val font = style.fontSize.value
        val estimatedWidth = value.length * font * LocalDensity.current.fontScale * 0.65f
        val factor = (maxWidth.value / estimatedWidth.coerceAtLeast(1f)).coerceIn((12f / font).coerceAtMost(1f), 1f)
        val textModifier = Modifier.fillMaxWidth().then(
            if (scrollable) Modifier.horizontalScroll(rememberScrollState(), reverseScrolling = true) else Modifier
        )
        Text(value, modifier = textModifier, color = color, style = style.copy(fontSize = (font * factor).sp), fontWeight = fontWeight, textAlign = textAlign, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MetricGrid(values: List<Pair<String, String>>, color: Color = LedgerInk, valueFirst: Boolean = false, columns: Int = 3, background: Color = Color.White) {
    val labelColor = color.mutedOn(background, 0.65f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = if (values.any { it.second.length > 13 }) 1 else if (maxWidth < 330.dp || LocalDensity.current.fontScale > 1.2f) minOf(2, columns) else columns
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            values.chunked(count).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (label, value) ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (!valueFirst) Text(label, color = labelColor, style = MaterialTheme.typography.bodySmall)
                            MoneyText(value, Modifier.fillMaxWidth(), color = color, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            if (valueFirst) Text(label, color = labelColor, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun DiscoverScreen(modifier: Modifier, viewModel: LedgerViewModel, ledgerId: Long?, budgetOpen: Boolean, onOpenBills: () -> Unit, onManageBudget: () -> Unit, onManageAssets: () -> Unit) {
    val month by viewModel.currentMonth.collectAsStateWithLifecycle()
    val overviewFlow = remember(viewModel, budgetOpen) {
        if (budgetOpen) emptyFlow() else viewModel.monthlyOverview
    }
    val monthlyOverview by overviewFlow.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate)
    val overview = monthlyOverview?.takeIf { it.month == month && it.ledgerId == ledgerId }
    val budget = overview?.budget ?: BudgetState()
    val assets by viewModel.assetState.collectAsStateWithLifecycle()
    val income = overview?.summary?.incomeInFen ?: 0L
    val expense = overview?.summary?.expenseInFen ?: 0L
    LazyColumn(modifier.fillMaxSize().background(LedgerCanvas).semantics { contentDescription = "发现列表" }, contentPadding = PaddingValues(bottom = 16.dp)) {
        item { DashboardHeader("发现") }
        item {
            DiscoveryCard("账单", "发现账单", onOpenBills) {
                Text(month.format(DateTimeFormatter.ofPattern("yyyy年M月")), modifier = Modifier.padding(bottom = 14.dp), color = MaterialTheme.colorScheme.outline)
                MetricGrid(listOf("收入" to formatMoney(income), "支出" to formatMoney(expense), "结余" to formatMoney(income - expense)))
            }
        }
        item {
            DiscoveryCard("${month.monthValue}月总预算", "发现预算", onManageBudget) {
                val amount = budget.amountInFen
                val fraction = if (amount == null || amount <= 0) 0f else ((amount - budget.spentInFen).toDouble() / amount).toFloat().coerceIn(0f, 1f)
                val label = if (amount == null) "未设置" else "${(fraction * 100).toInt()}%"
                val figures: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BudgetValueLine(if (amount != null && budget.spentInFen > amount) "超出预算" else "剩余预算", amount?.let { formatMoney(kotlin.math.abs(it - budget.spentInFen)) } ?: "尚未设置", emphasize = true, error = amount != null && budget.spentInFen > amount)
                        HorizontalDivider(color = Color(0xFFF0F0F0))
                        BudgetValueLine("本月预算", amount?.let { formatMoney(it) } ?: "—")
                        BudgetValueLine("本月支出", formatMoney(budget.spentInFen))
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < 330.dp || LocalDensity.current.fontScale > 1.2f) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        BudgetRing(fraction, label)
                        Spacer(Modifier.height(16.dp))
                        figures()
                    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        BudgetRing(fraction, label)
                        Box(Modifier.weight(1f)) { figures() }
                    }
                }
            }
        }
        item { DiscoveryCard("资产管家", "发现资产", onManageAssets) { MetricGrid(listOf("净资产" to formatMoney(assets.netWorth), "资产" to formatMoney(assets.totalAssets), "负债" to formatMoney(assets.totalLiabilities))) } }
    }
}

@Composable
private fun DiscoveryCard(title: String, description: String, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics { contentDescription = description }.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            DashboardCardTitle(title, "")
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}


@Composable
private fun DashboardHeader(title: String) {
    Box(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary).padding(horizontal = 20.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(title, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DashboardCardTitle(title: String, trailing: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (trailing.isNotEmpty()) Text(trailing, color = MaterialTheme.colorScheme.outline)
        Text("›", modifier = Modifier.padding(start = 8.dp), color = Color(0xFFB7B7B7), style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun SummaryMetric(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodySmall)
        Text(value, color = LedgerInk, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun BudgetRing(progress: Float, centerText: String) {
    val ringColor = MaterialTheme.colorScheme.primary
    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            val width = 11.dp.toPx()
            drawArc(Color(0xFFF0F0F0), -90f, 360f, useCenter = false, style = Stroke(width, cap = StrokeCap.Round))
            if (progress > 0f) drawArc(
                ringColor,
                -90f,
                progress * 360f,
                useCenter = false,
                style = Stroke(width, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("剩余", color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodySmall)
            Text(centerText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable private fun AmountSummary(label: String, amount: Long?, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = color.mutedOn(MaterialTheme.colorScheme.primary, 0.7f), style = MaterialTheme.typography.titleSmall)
        Text(amount?.let { formatMoney(it) } ?: "—", color = color, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable private fun TransactionItem(item: TransactionDetail, modifier: Modifier = Modifier) {
    val amount = (if (item.type == TransactionType.EXPENSE) "−" else "+") + formatMoney(item.amountInFen)
    val amountColor = if (item.type == TransactionType.EXPENSE) LedgerInk else Color(0xFF16803C)
    BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        val compact = maxWidth < 330.dp || LocalDensity.current.fontScale > 1.2f || amount.length > 13
        val amountWidth = maxWidth * 0.4f
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).background(ReportBackground, CircleShape), contentAlignment = Alignment.Center) { CategorySymbol(item.categoryName, item.iconKey, Modifier.size(24.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(item.note.ifBlank { item.categoryName }, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (item.note.isNotBlank()) Text(item.categoryName, color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodySmall)
                }
                if (!compact) Text(amount, modifier = Modifier.widthIn(max = amountWidth), color = amountColor, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
            }
            if (compact) MoneyText(amount, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = amountColor, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordDialog(viewModel: LedgerViewModel, onDismiss: () -> Unit, onManageCategories: () -> Unit,
                         initialTransaction: TransactionDetail? = null, recordLedgerId: Long? = null,
                         newRecord: NewRecordState? = null) {
    val context = LocalContext.current
    val activeLedger by viewModel.selectedLedger.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val ledgers by viewModel.ledgers.collectAsStateWithLifecycle()
    var ledgerId by rememberSaveable { mutableStateOf(recordLedgerId ?: viewModel.selectedLedger.value?.id) }
    LaunchedEffect(activeLedger?.id) {
        if (ledgerId == null) ledgerId = activeLedger?.id
    }
    val currency = ledgerCurrency(activeLedger?.takeIf { it.id == ledgerId }?.currencyCode
        ?: ledgers.firstOrNull { it.id == ledgerId }?.currencyCode ?: LocalLedgerCurrency.current)
    var type by rememberSaveable { mutableStateOf(initialTransaction?.type ?: viewModel.recordType.value) }
    val categoryState by key(ledgerId, type, initialTransaction?.categoryId) {
        remember(ledgerId, type, initialTransaction?.categoryId) {
            if (ledgerId == null) kotlinx.coroutines.flow.flowOf(com.yuanbao.ledger.ui.CategoryListState())
            else viewModel.observeRecordCategories(ledgerId!!, type, initialTransaction?.categoryId)
        }.collectAsStateWithLifecycle(com.yuanbao.ledger.ui.CategoryListState())
    }
    val categories = categoryState.items.filterNot { it.name == "设置" && !it.isCustom }
    var categoryId by rememberSaveable(type) { mutableStateOf(initialTransaction?.takeIf { it.type == type }?.categoryId) }
    val category = if (categoryState.isLoading) null else categories.firstOrNull { it.id == categoryId && it.type == type }
    val memoHistory by remember(viewModel, ledgerId, category?.id) { viewModel.observeMemoHistory(ledgerId, category?.id) }
        .collectAsStateWithLifecycle(emptyList())
    var amount by rememberSaveable { mutableStateOf(initialTransaction?.let { currency.number(it.amountInFen) } ?: "") }
    var note by rememberSaveable { mutableStateOf(initialTransaction?.note ?: "") }
    var dateText by rememberSaveable { mutableStateOf((initialTransaction?.occurredAt ?: LocalDate.now()).toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    var savingLocally by remember { mutableStateOf(false) }
    val saving = newRecord?.saving ?: savingLocally
    var showMemoEditor by rememberSaveable { mutableStateOf(false) }
    fun openDatePicker() {
        val selected = runCatching { LocalDate.parse(dateText) }.getOrDefault(LocalDate.now())
        DatePickerDialog(
            context,
            { _, year, month, day -> dateText = LocalDate.of(year, month + 1, day).toString() },
            selected.year,
            selected.monthValue - 1,
            selected.dayOfMonth
        ).show()
    }
    fun appendKey(key: String) {
        if (saving) return
        when (key) {
            "DEL" -> if (amount.isNotEmpty()) amount = amount.dropLast(1)
            "+", "-" -> if (amount.isNotBlank() && amount.last() !in charArrayOf('+', '-')) amount += key
            else -> amount += key
        }
        error = null
        if (newRecord != null) viewModel.clearNewRecordError()
    }
    fun saveRecord() {
        if (saving) return
        val chosen = category ?: run { error = "请选择类别"; return }
        val date = runCatching { LocalDate.parse(dateText) }.getOrElse { error = "记账日期无效"; return }
        val calculatedAmount = calculateAmountExpression(amount) ?: run { error = "请输入有效金额或加减表达式"; return }
        if (newRecord != null) {
            error = null
            viewModel.submitNewRecord(chosen, calculatedAmount, note.trim(), date, ledgerId)
            return
        }
        savingLocally = true
        viewModel.save(chosen, calculatedAmount, note.trim(), date, ledgerId, initialTransaction?.id) { result ->
            savingLocally = false
            if (result == null) onDismiss() else error = result
        }
    }
    BackHandler(enabled = !showMemoEditor, onBack = { if (!saving) onDismiss() })
    val density = LocalDensity.current
    val largeFont = density.fontScale > 1.2f
    val tabHeight = maxOf(58.dp, with(density) { MaterialTheme.typography.titleLarge.lineHeight.toDp() } + 13.dp)
    val keyHeight = maxOf(55.dp, with(density) { MaterialTheme.typography.headlineSmall.lineHeight.toDp() })
    @Composable
    fun CategoryGrid(modifier: Modifier) {
        BoxWithConstraints(modifier) {
            val columns = (maxWidth.value / (82f * LocalDensity.current.fontScale.coerceAtLeast(1f))).toInt().coerceIn(2, 4)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).semantics { contentDescription = "记账类别列表" }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (categoryState.isLoading) {
                    Text("正在准备记账类别…", modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center)
                } else {
                    if (categories.isEmpty()) Text("暂无可用类别，请到类别设置恢复或添加类别。", modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center)
                    (categories + Category(-1, "设置", "⚙", type)).chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { item ->
                                RecordCategoryCell(item, category?.id == item.id, Modifier.weight(1f).semantics { if (item.id == -1L) contentDescription = "记账类别设置" }) {
                                    if (item.id == -1L) { viewModel.changeRecordType(type); onManageCategories() } else categoryId = item.id
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
    @Composable
    fun AmountInput(modifier: Modifier) {
        Column(modifier.background(Color.White)) {
            val value = amount.ifBlank { currency.number(0L) }
            val amountModifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                contentDescription = "记账金额"
                stateDescription = value
            }
            val amountStyle = MaterialTheme.typography.headlineLarge
            if (largeFont) {
                MoneyText(value, amountModifier.padding(horizontal = 22.dp, vertical = 8.dp), style = amountStyle, textAlign = TextAlign.End, scrollable = true)
            } else {
                Text(value, modifier = amountModifier.horizontalScroll(rememberScrollState(), reverseScrolling = true).padding(horizontal = 22.dp, vertical = 8.dp), textAlign = TextAlign.End, style = amountStyle, maxLines = 1)
            }
            (error ?: newRecord?.error)?.let { Text(it, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            val today = LocalDate.now()
            val date = runCatching { LocalDate.parse(dateText) }.getOrDefault(today)
            val dateLabel = if (date == today) "今天" else date.format(DateTimeFormatter.ofPattern("MM/dd"))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp).background(Color(0xFFF3F4F6), RoundedCornerShape(8.dp)).semantics { contentDescription = "编辑记账备注" }.clickable { showMemoEditor = true }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("备注：", fontWeight = FontWeight.SemiBold)
                Text(note.ifBlank { "点击填写备注" }, modifier = Modifier.weight(1f), color = if (note.isBlank()) MaterialTheme.colorScheme.outline else LedgerInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            listOf(listOf("7", "8", "9", "DATE"), listOf("4", "5", "6", "+"), listOf("1", "2", "3", "-"), listOf(".", "0", "DEL", "SAVE")).forEach { row ->
                Row(Modifier.fillMaxWidth().height(keyHeight)) {
                    for (key in row) {
                        if (key == "." && currency.fractionDigits == 0) {
                            Spacer(Modifier.weight(1f))
                            continue
                        }
                        RecordKey(
                            label = when (key) {
                                "DATE" -> dateLabel
                                "DEL" -> "⌫"
                                "SAVE" -> if (saving) "保存中…" else "完成"
                                "-" -> "−"
                                else -> key
                            },
                            emphasized = key == "SAVE",
                            compactLabel = key == "DATE" && largeFont,
                            accessibilityLabel = when (key) {
                                "DATE" -> "选择记账日期"
                                "SAVE" -> "保存账单"
                                else -> null
                            },
                        ) {
                            when (key) { "DATE" -> openDatePicker(); "SAVE" -> saveRecord(); else -> appendKey(key) }
                        }
                    }
                }
            }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Color.White).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary)) {
            Spacer(Modifier.statusBarsPadding())
            Row(Modifier.fillMaxWidth().height(tabHeight).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                RecordTypeTab("支出", type == TransactionType.EXPENSE) { if (!saving) { type = TransactionType.EXPENSE; viewModel.changeRecordType(type) } }
                RecordTypeTab("收入", type == TransactionType.INCOME) { if (!saving) { type = TransactionType.INCOME; viewModel.changeRecordType(type) } }
                TextButton(enabled = !saving, onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.onPrimary) }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight && category != null) {
                Row(Modifier.fillMaxSize()) {
                    CategoryGrid(Modifier.weight(1f).fillMaxHeight())
                    AmountInput(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                val inputHeight = maxHeight * 0.70f
                Column(Modifier.fillMaxSize()) {
                    CategoryGrid(Modifier.weight(1f).fillMaxWidth())
                    if (category != null) AmountInput(Modifier.fillMaxWidth().heightIn(max = inputHeight))
                    else Spacer(Modifier.navigationBarsPadding().height(12.dp))
                }
            }
        }
    }
    if (showMemoEditor) {
        val configuration = LocalConfiguration.current
        val landscape = configuration.screenWidthDp > configuration.screenHeightDp
        var memoDraft by rememberSaveable { mutableStateOf(note) }
        val focusRequester = remember { FocusRequester() }
        fun saveMemo() { note = memoDraft; showMemoEditor = false }
        ModalBottomSheet(
            onDismissRequest = { showMemoEditor = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = null,
            containerColor = Color.White,
            modifier = Modifier.imePadding()
        ) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).then(if (landscape) Modifier.statusBarsPadding() else Modifier).padding(horizontal = 20.dp, vertical = 12.dp)) {
                    if (!landscape) Text(amount.ifBlank { currency.number(0L) }, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End, style = MaterialTheme.typography.headlineLarge)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        memoDraft, { memoDraft = it }, label = { Text("填写备注（选填）") }, singleLine = true,
                        modifier = Modifier.weight(1f).focusRequester(focusRequester),
                        colors = ledgerTextFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveMemo() })
                    )
                    if (landscape) Button(onClick = { saveMemo() }, modifier = Modifier.semantics { contentDescription = "保存备注" }) { Text("完成") }
                    }
                    if (memoHistory.isNotEmpty()) {
                        Text("最近使用", modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                            items(memoHistory) { memo -> FilterChip(selected = memoDraft == memo, onClick = { memoDraft = memo }, label = { Text(memo) }) }
                        }
                    }
                    if (!landscape) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showMemoEditor = false }) { Text("取消", color = LedgerInk) }
                        Button(onClick = { saveMemo() }, modifier = Modifier.semantics { contentDescription = "保存备注" }) { Text("完成") }
                    }
                }
                LaunchedEffect(Unit) { focusRequester.requestFocus() }
        }
    }
}

@Composable
private fun RowScope.RecordTypeTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.weight(1f).fillMaxHeight().semantics { this.selected = selected; role = Role.Tab }.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        Spacer(Modifier.fillMaxWidth().height(if (selected) 3.dp else 1.dp).background(if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.15f)))
    }
}

@Composable
private fun RowScope.RecordCategoryCell(item: Category, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(48.dp).background(if (selected) MaterialTheme.colorScheme.primary else Color(0xFFF3F3F3), CircleShape), contentAlignment = Alignment.Center) {
            CategorySymbol(item.name, item.iconKey, Modifier.size(24.dp), if (selected) MaterialTheme.colorScheme.onPrimary else Color(0xFF5F5F5F))
        }
        Text(
            item.name, style = MaterialTheme.typography.bodySmall,
            maxLines = if (LocalDensity.current.fontScale >= 2f) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun CategorySymbol(name: String, fallbackKey: String, modifier: Modifier = Modifier, tint: Color = Color(0xFF5F5F5F)) {
    val image: ImageVector? = when (name) {
        "餐饮" -> Icons.Outlined.Restaurant
        "饮料" -> Icons.Outlined.LocalCafe
        "购物" -> Icons.Outlined.ShoppingBag
        "日用" -> Icons.Outlined.LocalMall
        "交通" -> Icons.Outlined.DirectionsBus
        "蔬菜" -> Icons.Outlined.Grass
        "水果" -> Icons.Outlined.LocalGroceryStore
        "零食" -> Icons.Outlined.BakeryDining
        "运动" -> Icons.AutoMirrored.Outlined.DirectionsBike
        "娱乐" -> Icons.Outlined.Mic
        "通讯" -> Icons.Outlined.PhoneInTalk
        "服饰" -> Icons.Outlined.Checkroom
        "美容" -> Icons.Outlined.Spa
        "住房", "居住" -> Icons.Outlined.OtherHouses
        "居家" -> Icons.Outlined.Chair
        "孩子" -> Icons.Outlined.ChildCare
        "长辈" -> Icons.Outlined.Elderly
        "社交" -> Icons.Outlined.People
        "旅行" -> Icons.Outlined.Flight
        "烟酒" -> Icons.Outlined.LocalBar
        "数码" -> Icons.Outlined.Devices
        "汽车" -> Icons.Outlined.DirectionsCar
        "医疗" -> Icons.Outlined.MedicalServices
        "书籍" -> Icons.AutoMirrored.Outlined.MenuBook
        "学习" -> Icons.Outlined.School
        "宠物" -> Icons.Outlined.Pets
        "礼金" -> Icons.Outlined.Payments
        "礼物" -> Icons.Outlined.CardGiftcard
        "办公" -> Icons.Outlined.BusinessCenter
        "维修" -> Icons.Outlined.Handyman
        "捐赠" -> Icons.Outlined.VolunteerActivism
        "彩票" -> Icons.Outlined.ConfirmationNumber
        "亲友" -> Icons.Outlined.FamilyRestroom
        "快递" -> Icons.Outlined.LocalShipping
        "花呗还款" -> Icons.AutoMirrored.Outlined.ReceiptLong
        "工资", "奖金" -> Icons.Outlined.Paid
        "兼职" -> Icons.Outlined.Schedule
        "理财" -> Icons.AutoMirrored.Outlined.TrendingUp
        "其它" -> Icons.Outlined.Money
        "设置" -> Icons.Outlined.SettingsSuggest
        else -> null
    }
    if (image == null) {
        // A custom glyph occupies the same fixed space as a vector icon.
        val density = LocalDensity.current
        val glyphStyle = MaterialTheme.typography.titleLarge.copy(
            fontSize = with(density) { 15.dp.toSp() },
            lineHeight = with(density) { 20.dp.toSp() }
        )
        Text(fallbackKey, modifier = modifier, style = glyphStyle, color = tint, textAlign = TextAlign.Center, maxLines = 1)
    } else {
        Icon(imageVector = image, contentDescription = null, modifier = modifier, tint = tint)
    }
}

@Composable
private fun RowScope.RecordKey(label: String, emphasized: Boolean, compactLabel: Boolean, accessibilityLabel: String? = null, onClick: () -> Unit) {
    Box(Modifier.weight(1f).fillMaxHeight().background(if (emphasized) MaterialTheme.colorScheme.primary else Color.White).clickable(onClick = onClick).semantics { if (accessibilityLabel != null) contentDescription = accessibilityLabel }, contentAlignment = Alignment.Center) {
        val style = when {
            emphasized -> MaterialTheme.typography.titleLarge
            compactLabel -> MaterialTheme.typography.labelLarge
            else -> MaterialTheme.typography.headlineSmall
        }
        Text(label, style = style, color = if (emphasized) MaterialTheme.colorScheme.onPrimary else LedgerInk, fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun ProfileScreen(
    modifier: Modifier, viewModel: LedgerViewModel, ledgerName: String?, onManageLedgers: () -> Unit, onManageCategories: () -> Unit,
    onManageDefaultType: () -> Unit, onManageTheme: () -> Unit, csvExport: CsvExportViewModel, onExport: () -> Unit,
    onExportBackup: () -> Unit,
    csvImport: CsvImportViewModel, onChooseCsvFile: () -> Unit, onViewImportedBills: (Long, LocalDate) -> Unit
) {
    val today = LocalDate.now()
    val achievements by remember(viewModel, today) { viewModel.observeReportAchievements(today) }.collectAsStateWithLifecycle(null)
    val largeFont = LocalDensity.current.fontScale > 1.2f
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    val settingsVisible = showSettings && !showImport && !showAbout
    val settingsListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val csvState by csvExport.state.collectAsStateWithLifecycle()
    LaunchedEffect(settingsVisible, csvState.feedbackPending) {
        if (settingsVisible && csvState.feedbackPending) {
            settingsListState.scrollToItem(1)
            csvExport.feedbackVisible()
        }
    }
    LazyColumn(modifier.fillMaxSize().background(LedgerCanvas).semantics { contentDescription = "我的列表" }) {
        item {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary).padding(20.dp)) {
                Text("我的", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(60.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.AccountBalanceWallet, null, tint = LedgerInk, modifier = Modifier.size(30.dp)) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            ledgerName ?: "个人",
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = if (largeFont) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("离线记账 · 数据保存在本机", color = MaterialTheme.colorScheme.onPrimary.mutedOn(MaterialTheme.colorScheme.primary, 0.72f), style = MaterialTheme.typography.bodySmall)
                    }
                }
                MetricGrid(listOf("连续记账" to (achievements?.streakDays?.toString() ?: "—"), "记账总天数" to (achievements?.recordedDays?.toString() ?: "—"), "记账总笔数" to (achievements?.transactionCount?.toString() ?: "—")), MaterialTheme.colorScheme.onPrimary, valueFirst = true, background = MaterialTheme.colorScheme.primary)
            }
        }
        item { Spacer(Modifier.height(16.dp)); ProfileActionGroup { ProfileActionRow(Icons.Outlined.AccountBalanceWallet, "账本管理", onManageLedgers) } }
        item { Spacer(Modifier.height(16.dp)); ProfileActionGroup { ProfileActionRow(Icons.Outlined.Settings, "设置") { showSettings = true } } }
        item { Spacer(Modifier.height(20.dp)) }
    }
    if (settingsVisible) FullScreenPage(backDescription = "返回我的", onDismissRequest = { showSettings = false }, title = { Text("设置", fontWeight = FontWeight.SemiBold) }, text = {}, confirmButton = {}, dismissButton = {},
        footerContent = { TextButton(onClick = { showSettings = false }) { Text("完成", color = LedgerInk) } },
        bodyContent = { body -> LazyColumn(body.semantics { contentDescription = "设置列表" }, state = settingsListState, contentPadding = PaddingValues(vertical = 16.dp)) {
            item { ProfileActionGroup {
                ProfileActionRow(Icons.Outlined.Category, "记账类别", onManageCategories)
                HorizontalDivider(Modifier.padding(start = 58.dp), color = ReportBackground)
                ProfileActionRow(Icons.Outlined.SwapVert, "默认记账类型", onManageDefaultType)
                HorizontalDivider(Modifier.padding(start = 58.dp), color = ReportBackground)
                ProfileActionRow(Icons.Outlined.Palette, "个性装扮", onManageTheme)
            } }
            item { Spacer(Modifier.height(16.dp)); ProfileActionGroup {
                CsvExportAction(csvExport, onExportBackup, backup = true)
                HorizontalDivider(Modifier.padding(start = 58.dp), color = ReportBackground)
                CsvExportAction(csvExport, onExport)
            } }
            item { Spacer(Modifier.height(16.dp)); ProfileActionGroup {
                ProfileActionRow(Icons.Outlined.FileUpload, "导入 CSV") { showImport = true }
            } }
            item { Spacer(Modifier.height(16.dp)); ProfileActionGroup {
                ProfileActionRow(Icons.Outlined.Info, "关于") { showAbout = true }
            } }
        } })
    if (showAbout) AboutPage(onClose = { showAbout = false })
    if (showImport) {
        val ledgers by viewModel.ledgers.collectAsStateWithLifecycle()
        CsvImportPage(csvImport, ledgers, onChooseCsvFile, onClose = { showImport = false }) { result ->
            showImport = false
            showSettings = false
            onViewImportedBills(result.ledgerId, result.latestDate)
        }
    }
}

@Composable
private fun ProfileStat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProfileActionGroup(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(content = content)
    }
}

@Composable
private fun ProfileActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = LedgerInk, modifier = Modifier.size(24.dp))
        Text(title, modifier = Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
        Text("›", color = Color(0xFFB7B7B7), style = MaterialTheme.typography.headlineSmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeDialog(viewModel: LedgerViewModel, onDismiss: () -> Unit) {
    val current by viewModel.themeColor.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("个性装扮") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(
                    Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = 3,
                ) {
                    ThemeColors.forEach { (label, colorValue) ->
                        val color = Color(colorValue)
                        val isSelected = current == colorValue
                        Column(
                            Modifier.width(68.dp)
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = { viewModel.setThemeColor(colorValue) },
                                )
                                .semantics { contentDescription = "主题色 $label" }
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier.size(40.dp).background(color, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Text("✓", Modifier.clearAndSetSemantics { }, color = themeForeground(color), fontWeight = FontWeight.Bold)
                                }
                            }
                            Text(
                                label,
                                Modifier.clearAndSetSemantics { },
                                color = LedgerInk,
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成", color = LedgerInk) } },
    )
}

@Composable
private fun DefaultTypeDialog(viewModel: LedgerViewModel, onDismiss: () -> Unit) {
    val currentType by viewModel.defaultRecordType.collectAsStateWithLifecycle()
    var selectedType by remember(currentType) { mutableStateOf(currentType) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("默认记账类型") },
        text = {
            ReferenceTabs(listOf("支出", "收入"), if (selectedType == TransactionType.EXPENSE) 0 else 1, "默认类型") { selectedType = if (it == 0) TransactionType.EXPENSE else TransactionType.INCOME }
        },
        confirmButton = { Button(onClick = { viewModel.setDefaultTransactionType(selectedType); onDismiss() }) { Text("保存") } },
        dismissButton = { Button(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun CategoryManagerDialog(viewModel: LedgerViewModel, onDismiss: () -> Unit) {
    val type by viewModel.recordType.collectAsStateWithLifecycle()
    val categoryState by viewModel.managedCategories.collectAsStateWithLifecycle()
    val categories = categoryState.items
    var isAdding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var iconKey by remember { mutableStateOf("✨") }
    var error by remember { mutableStateOf<String?>(null) }
    FullScreenPage(
        onDismissRequest = { if (isAdding) isAdding = false else onDismiss() },
        title = { Text(if (isAdding) "添加记账类别" else "类别设置", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                if (isAdding) {
                    OutlinedTextField(name, { name = it }, label = { Text("类别名称") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), colors = ledgerTextFieldColors())
                    Text("选择图标", modifier = Modifier.padding(top = 12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        items(listOf("✨", "☕", "🐾", "🏥", "📚", "🚗", "🎮", "🎁", "🏠", "💰")) { icon ->
                            FilterChip(selected = iconKey == icon, onClick = { iconKey = icon }, label = { Text(icon) })
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                } else if (categoryState.isLoading) {
                    Text("正在准备记账类别…", modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center)
                } else {
                    val dragThresholdPx = with(LocalDensity.current) { 48.dp.toPx() }
                    val activeCategories = categories.filter { it.isEnabled }
                    val disabledCategories = categories.filterNot { it.isEnabled }
                    activeCategories.forEach { category ->
                        val dragDistance = remember(category.id) { mutableStateOf(0f) }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 58.dp)
                                .pointerInput(category.id, type) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { dragDistance.value = 0f },
                                        onDragEnd = {
                                            val offset = (dragDistance.value / dragThresholdPx).roundToInt()
                                            if (offset != 0) viewModel.moveCategory(type, category.id, offset)
                                            dragDistance.value = 0f
                                        },
                                        onDragCancel = { dragDistance.value = 0f },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragDistance.value += amount.y
                                        }
                                    )
                                },
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { viewModel.setCategoryEnabled(type, category.id, false) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.RemoveCircle, contentDescription = "停用类别 ${category.name}", tint = Color(0xFFEF4444), modifier = Modifier.size(28.dp))
                            }
                            Box(
                                Modifier.size(40.dp).background(Color(0xFFF3F3F3), CircleShape),
                                contentAlignment = Alignment.Center
                            ) { CategorySymbol(category.name, category.iconKey, Modifier.size(22.dp)) }
                            Text(category.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                            Text("☰", color = Color(0xFFB8B8B8), style = MaterialTheme.typography.titleMedium)
                        }
                        HorizontalDivider(color = Color(0xFFF0F0F0))
                    }
                    if (disabledCategories.isNotEmpty()) {
                        Text("已停用类别", modifier = Modifier.padding(top = 18.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelLarge)
                        disabledCategories.forEach { category ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { viewModel.setCategoryEnabled(type, category.id, true) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Default.AddCircle, contentDescription = "恢复类别 ${category.name}", tint = Color(0xFF16803C), modifier = Modifier.size(28.dp))
                                }
                                Box(Modifier.size(40.dp).background(Color(0xFFF3F3F3), CircleShape), contentAlignment = Alignment.Center) {
                                    CategorySymbol(category.name, category.iconKey, Modifier.size(22.dp))
                                }
                                Text(category.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.outline)
                            }
                            HorizontalDivider(color = Color(0xFFF0F0F0))
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isAdding) Button(onClick = {
                viewModel.addCategory(type, name, iconKey) { result ->
                    if (result == null) { isAdding = false; name = ""; iconKey = "✨" } else error = result
                }
            }) { Text("保存") }
            else Button(onClick = { isAdding = true }) { Text("添加类别") }
        },
        dismissButton = { Button(onClick = if (isAdding) ({ isAdding = false }) else onDismiss) { Text(if (isAdding) "返回" else "关闭") } },
        headerContent = {
            if (!isAdding) {
                val primary = MaterialTheme.colorScheme.primary
                val track = Color(0x33292929).compositeOver(primary)
                val selectedColor = if (primary.luminance() > 0.5f) primary else Color.White
                val tabShape = RoundedCornerShape(5.dp)
                Row(
                    Modifier.fillMaxWidth().background(track, RoundedCornerShape(7.dp)).padding(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(TransactionType.EXPENSE to "支出", TransactionType.INCOME to "收入").forEach { (option, label) ->
                        val selected = type == option
                        Box(
                            Modifier.weight(1f).height(44.dp)
                                .background(if (selected) LedgerInk else Color.Transparent, tabShape)
                                .then(if (selected && LedgerInk.contrastAgainst(track) < 3f) Modifier.border(1.dp, selectedColor, tabShape) else Modifier)
                                .semantics { this.selected = selected; role = Role.Tab }
                                .clickable { viewModel.changeRecordType(option) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (selected) selectedColor else themeForeground(track), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        },
        footerContent = {
            if (isAdding) {
                TextButton(onClick = { isAdding = false; error = null }) { Text("取消", color = LedgerInk) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    viewModel.addCategory(type, name, iconKey) { result ->
                        if (result == null) { isAdding = false; name = ""; iconKey = "✨" } else error = result
                    }
                }) { Text("保存") }
            } else {
                Button(onClick = { isAdding = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("＋ 添加类别") }
            }
        }
    )
}

@Composable
private fun BudgetDialog(viewModel: LedgerViewModel, onDismiss: () -> Unit) {
    val month by viewModel.currentMonth.collectAsStateWithLifecycle()
    val activeLedger by viewModel.selectedLedger.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val ledgerId = activeLedger?.id
    val annualMode = remember { mutableStateOf(false) }
    val showAnnual = annualMode.value
    val overview = if (ledgerId != null) key(ledgerId, month, showAnnual) {
        remember(viewModel, ledgerId, month, showAnnual) { viewModel.observeBudget(ledgerId, month, showAnnual) }
            .collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate).value
    } else null
    val isLoading = overview == null
    val budget = overview?.total ?: BudgetState()
    val categories = overview?.availableCategories.orEmpty()
    val categoryBudgets = overview?.categoryBudgets.orEmpty()
    var categoryMode by remember(ledgerId) { mutableStateOf(false) }
    var isEditingTotal by remember(ledgerId, showAnnual, month) { mutableStateOf(false) }
    var selectedCategoryId by remember(ledgerId, showAnnual, month) { mutableStateOf<Long?>(null) }
    val selectedCategory = categories.firstOrNull { it.id == selectedCategoryId } ?: categories.firstOrNull()
    val currencyCode = LocalLedgerCurrency.current
    val amountKeyboard = currencyKeyboardType(currencyCode)
    var amount by remember(ledgerId, showAnnual, month, budget.amountInFen) { mutableStateOf(budget.amountInFen?.let { compactAmount(it) } ?: "") }
    var categoryAmount by remember(ledgerId, showAnnual, month) { mutableStateOf("") }
    var error by remember(ledgerId, showAnnual, month) { mutableStateOf<String?>(null) }
    val budgetAmount = budget.amountInFen
    val remaining = budget.amountInFen?.minus(budget.spentInFen)
    val showTotalEditor = !isLoading && (budget.amountInFen == null || isEditingTotal)
    val remainingRatio = budgetAmount?.takeIf { it > 0L }?.let {
        ((remaining ?: 0L).toFloat() / it.toFloat()).coerceIn(0f, 1f)
    } ?: 0f
    fun isCurrentBudget() = !isLoading && ledgerId == viewModel.selectedLedger.value?.id &&
        month == viewModel.currentMonth.value && showAnnual == annualMode.value

    fun saveTotalBudget() {
        if (!isCurrentBudget()) return
        val save = if (showAnnual) viewModel::setAnnualBudget else viewModel::setMonthlyBudget
        save(amount) { result ->
            if (result == null) { isEditingTotal = false; error = null } else error = result
        }
    }

    fun saveCategoryBudget() {
        if (!isCurrentBudget()) return
        val category = selectedCategory
        if (category == null) {
            error = "请选择类别"
            return
        }
        val save = if (showAnnual) viewModel::setAnnualCategoryBudget else viewModel::setCategoryBudget
        save(category, categoryAmount) { result ->
            if (result == null) { categoryAmount = ""; error = null } else error = result
        }
    }

    FullScreenPage(
        onDismissRequest = { if (categoryMode) categoryMode = false else onDismiss() },
        title = {
            Text(
                if (categoryMode) "分类预算" else "${if (showAnnual) "年" else "月"}预算  ▾",
                modifier = Modifier.semantics { contentDescription = "切换预算周期" }.clickable(enabled = !categoryMode) {
                    annualMode.value = !annualMode.value
                },
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column {
                val periodLabel = if (showAnnual) "${month.year}年" else month.format(DateTimeFormatter.ofPattern("yyyy年MM月"))
                val periodOffset = if (showAnnual) 12L else 1L
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.changeMonth(-periodOffset) }, modifier = Modifier.semantics { contentDescription = "上一个预算周期" }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
                    Text(periodLabel, color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { viewModel.changeMonth(periodOffset) }, modifier = Modifier.semantics { contentDescription = "下一个预算周期" }) { Text("›", style = MaterialTheme.typography.titleLarge) }
                }
                if (isLoading && categoryMode) {
                    Text("正在加载预算…", modifier = Modifier.padding(top = 8.dp))
                } else if (categoryMode) {
                    Text("为支出类别设置本${if (showAnnual) "年" else "月"}额度", modifier = Modifier.padding(top = 8.dp))
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        val chipWidth = maxWidth
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "预算类别列表" }
                        ) {
                            items(categories, key = { it.id }) { category ->
                                FilterChip(
                                    selected = selectedCategory?.id == category.id,
                                    onClick = { selectedCategoryId = category.id },
                                    label = { Text(category.name) },
                                    modifier = Modifier.widthIn(max = chipWidth)
                                )
                            }
                        }
                    }
                    OutlinedTextField(categoryAmount, { categoryAmount = it }, label = { Text("分类预算") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), keyboardOptions = KeyboardOptions(keyboardType = amountKeyboard), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = LedgerInk, focusedLabelColor = LedgerInk, cursorColor = LedgerInk))
                    categoryBudgets.forEach { item ->
                        CategoryBudgetUsage(item, editing = true, modifier = Modifier.padding(top = 14.dp))
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                } else {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${if (showAnnual) "${month.year}年" else "${month.monthValue}月"}总预算", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        if (!isLoading) {
                            TextButton(onClick = { isEditingTotal = true }) { Text(if (budget.amountInFen == null) "设置" else "编辑", color = LedgerInk) }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp)) {
                        val figures: @Composable () -> Unit = {
                            Column(Modifier.fillMaxWidth()) {
                                BudgetValueLine("剩余预算", if (isLoading) "正在加载预算…" else remaining?.let { formatMoney(it) } ?: "未设置", emphasize = true, error = (remaining ?: 0L) < 0L)
                                HorizontalDivider(color = Color(0xFFEAEAEA), modifier = Modifier.padding(vertical = 4.dp))
                                BudgetValueLine("本${if (showAnnual) "年" else "月"}预算", budget.amountInFen?.let { formatMoney(it) } ?: "—")
                                BudgetValueLine("本${if (showAnnual) "年" else "月"}支出", if (isLoading) "—" else formatMoney(budget.spentInFen))
                            }
                        }
                        if (maxWidth < 350.dp || LocalDensity.current.fontScale > 1.2f) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            BudgetRing(remainingRatio, if (budgetAmount == null) "—" else "${(remainingRatio * 100).roundToInt()}%")
                            Spacer(Modifier.height(16.dp)); figures()
                        } else Row(verticalAlignment = Alignment.CenterVertically) {
                            BudgetRing(remainingRatio, if (budgetAmount == null) "—" else "${(remainingRatio * 100).roundToInt()}%")
                            Box(Modifier.weight(1f).padding(start = 18.dp)) { figures() }
                        }
                    }
                    if (showTotalEditor) {
                        OutlinedTextField(amount, { amount = it }, label = { Text(if (showAnnual) "年总预算" else "月总预算") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = amountKeyboard), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = LedgerInk, focusedLabelColor = LedgerInk, cursorColor = LedgerInk))
                    }
                    if (!isLoading && categoryBudgets.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(280.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(76.dp), tint = Color(0xFFD0D2D3))
                                Text("未设置分类预算", style = MaterialTheme.typography.titleMedium, color = Color(0xFFB6B8BA), modifier = Modifier.padding(top = 12.dp))
                            }
                        }
                    } else {
                        categoryBudgets.forEach { item ->
                            CategoryBudgetUsage(item, editing = false, modifier = Modifier.padding(vertical = 12.dp))
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (categoryMode) saveCategoryBudget() else saveTotalBudget()
            }) { Text("保存") }
        },
        dismissButton = { Button(onClick = { if (categoryMode) categoryMode = false else if (budget.amountInFen != null) isEditingTotal = false else onDismiss() }) { Text(if (categoryMode || isEditingTotal) "返回" else "关闭") } },
        footerContent = {
            if (categoryMode) {
                TextButton(onClick = { categoryMode = false; error = null }) { Text("返回", color = LedgerInk) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { saveCategoryBudget() }, enabled = !isLoading) { Text("保存") }
            } else if (showTotalEditor) {
                TextButton(onClick = { if (budget.amountInFen == null) onDismiss() else isEditingTotal = false }) { Text("取消", color = LedgerInk) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { saveTotalBudget() }) { Text("保存") }
            } else if (!isLoading) {
                Button(onClick = { categoryMode = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("＋ 添加分类预算") }
            }
        }
    )
}

@Composable
private fun CategoryBudgetUsage(item: CategoryBudget, editing: Boolean, modifier: Modifier = Modifier) {
    val limit = formatMoney(item.amountInFen)
    val spent = formatMoney(item.spentInFen)
    val separate = LocalDensity.current.fontScale >= 2f || limit.length > 13 || spent.length > 13
    val ratio = if (item.amountInFen > 0) (item.spentInFen.toFloat() / item.amountInFen).coerceIn(0f, 1f) else 0f
    Column(modifier.fillMaxWidth()) {
        if (separate) {
            Text(item.name, fontWeight = FontWeight.Medium)
            BudgetValueLine("预算额度", limit)
            BudgetValueLine("已用", spent)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                if (editing) Text(limit, fontWeight = FontWeight.SemiBold) else Text("$spent / $limit")
            }
        }
        LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth().padding(top = 7.dp))
        if (editing && !separate) {
            Text("已用 $spent", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

@Composable
private fun BudgetValueLine(label: String, value: String, emphasize: Boolean = false, error: Boolean = false) {
    val valueColor = when { error -> MaterialTheme.colorScheme.error; emphasize -> LedgerInk; else -> MaterialTheme.colorScheme.onSurfaceVariant }
    if (value.length > 13) Column(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = if (emphasize) LedgerInk else MaterialTheme.colorScheme.outline)
        MoneyText(value, Modifier.fillMaxWidth(), color = valueColor, fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.End)
    } else Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 8.dp), color = if (emphasize) LedgerInk else MaterialTheme.colorScheme.outline)
        MoneyText(value, modifier = Modifier.weight(1.3f), textAlign = TextAlign.End, color = valueColor, fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Medium, style = if (emphasize) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun BillReportDialog(viewModel: LedgerViewModel, reportExport: MonthlyReportExportViewModel, onDismiss: () -> Unit, initialMonth: YearMonth? = null) {
    var showYear by rememberSaveable { mutableStateOf(initialMonth == null) }
    var showMonthDetail by rememberSaveable { mutableStateOf(initialMonth != null) }
    var showYearPicker by remember { mutableStateOf(false) }
    var selectedYear by rememberSaveable { mutableStateOf(initialMonth?.year ?: java.time.Year.now().value) }
    var selectedMonth by rememberSaveable(stateSaver = Saver<YearMonth, String>(save = { it.toString() }, restore = { YearMonth.parse(it) })) { mutableStateOf(initialMonth ?: YearMonth.now()) }
    val activeLedger by viewModel.selectedLedger.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val ledger = activeLedger
    val achievementDate = minOf(selectedMonth.atEndOfMonth(), LocalDate.now())
    val yearSummaries = if (ledger != null && showYear && !showMonthDetail) key(ledger.id) {
        remember(viewModel, ledger.id) { viewModel.observeBillYears(ledger.id) }
            .collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate).value
    } else null
    val monthlySummaries = if (ledger != null && !showYear && !showMonthDetail) key(ledger.id, selectedYear) {
        remember(viewModel, ledger.id, selectedYear) { viewModel.observeBillMonths(ledger.id, selectedYear) }
            .collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate).value
    } else null
    val reportListState = if (ledger != null) {
        rememberSaveable(ledger.id, selectedMonth.toString(), saver = LazyListState.Saver) { LazyListState() }
    } else null
    CompositionLocalProvider(LocalLedgerCurrency provides (ledger?.currencyCode ?: "CNY")) {
    FullScreenPage(
        onDismissRequest = { if (showMonthDetail && initialMonth == null) showMonthDetail = false else onDismiss() },
        title = { Text(if (showMonthDetail) "${selectedMonth.monthValue}月账单" else "账单", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                if (showYear && yearSummaries != null) {
                    val totalIncome = yearSummaries.sumOf { it.incomeInFen }
                    val totalExpense = yearSummaries.sumOf { it.expenseInFen }
                    ReportSummaryCard("总结余", totalIncome - totalExpense, "总收入", totalIncome, "总支出", totalExpense, Modifier.padding(top = 8.dp))
                    if (LocalDensity.current.fontScale <= 1.2f) Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 8.dp)) {
                        listOf("年份", "年收入", "年支出", "年结余").forEachIndexed { index, label -> Text(label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline, textAlign = if (index == 0) TextAlign.Start else TextAlign.End) }
                    }
                    if (yearSummaries.isEmpty()) Text("暂无年度账单。", modifier = Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.outline)
                    yearSummaries.forEach { summary ->
                        BillAmountRow("${summary.year}年", summary.incomeInFen, summary.expenseInFen, "查看${summary.year}年各月账单") { selectedYear = summary.year; selectedMonth = selectedMonth.withYear(summary.year); showYear = false }
                        HorizontalDivider(color = Color(0xFFEAEAEA))
                    }
                    Text("年账单按自然年（1.1–12.31）", modifier = Modifier.fillMaxWidth().padding(top = 20.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.outline)
                } else if (!showYear && monthlySummaries != null) {
                    val income = monthlySummaries.sumOf { it.incomeInFen }
                    val expense = monthlySummaries.sumOf { it.expenseInFen }
                    ReportSummaryCard(
                        title = "年结余",
                        balance = income - expense,
                        incomeLabel = "年收入",
                        income = income,
                        expenseLabel = "年支出",
                        expense = expense,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    if (LocalDensity.current.fontScale <= 1.2f) Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("月份", modifier = Modifier.weight(0.8f), color = MaterialTheme.colorScheme.outline)
                        Text("月收入", modifier = Modifier.weight(1.2f), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End)
                        Text("月支出", modifier = Modifier.weight(1.2f), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End)
                        Text("月结余", modifier = Modifier.weight(1.2f), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End)
                    }
                    HorizontalDivider(color = Color(0xFFEAEAEA))
                    if (monthlySummaries.isEmpty()) {
                        Text("该年暂无账单。", modifier = Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.outline)
                    }
                    monthlySummaries.forEach { summary ->
                        val month = summary.month
                        BillAmountRow("${month.monthValue}月", summary.incomeInFen, summary.expenseInFen, "查看${month.year}年${month.monthValue}月账单") { selectedMonth = month; showMonthDetail = true }
                        HorizontalDivider(color = Color(0xFFEAEAEA))
                    }
                    Text("点击月份查看完整月账单", modifier = Modifier.fillMaxWidth().padding(top = 20.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.outline)
                } else {
                    if (showYear) Text("总结余", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                    Text("正在加载账单…", modifier = Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.outline)
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("完成") } },
        dismissButton = { TextButton(onClick = onDismiss, colors = ledgerTextButtonColors()) { Text("返回") } },
        headerContent = {
            if (!showMonthDetail) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (showYear) Arrangement.Center else Arrangement.Start) {
                    if (!showYear) {
                        Text(
                            "${selectedYear}年 ▾",
                            modifier = Modifier.weight(1f).clickable { showYearPicker = true },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    val primary = MaterialTheme.colorScheme.primary
                    val track = Color(0x33292929).compositeOver(primary)
                    val selectedColor = if (primary.luminance() > 0.5f) primary else Color.White
                    val tabShape = RoundedCornerShape(5.dp)
                    Row(Modifier.weight(2f).background(track, RoundedCornerShape(7.dp)).padding(2.dp)) {
                        listOf(false to "月账单", true to "年账单").forEach { (isYear, label) ->
                            val selected = showYear == isYear
                            Box(
                                Modifier.weight(1f).height(42.dp)
                                    .background(if (selected) LedgerInk else Color.Transparent, tabShape)
                                    .then(if (selected && LedgerInk.contrastAgainst(track) < 3f) Modifier.border(1.dp, selectedColor, tabShape) else Modifier)
                                    .semantics { this.selected = selected; role = Role.Tab }
                                    .clickable { showYear = isYear },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = if (selected) selectedColor else themeForeground(track), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        },
        footerContent = {
            Button(onClick = { if (showMonthDetail && initialMonth == null) showMonthDetail = false else onDismiss() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (showMonthDetail && initialMonth != null) "返回发现" else if (showMonthDetail) "返回月账单" else "完成") }
        },
        bodyContent = if (showMonthDetail) { modifier ->
            key(ledger?.id, ledger?.name, ledger?.currencyCode, selectedMonth, achievementDate) {
                val pages = remember { MutableStateFlow(0..0) }
                val report = if (ledger != null) {
                    remember(viewModel, ledger, selectedMonth, achievementDate) {
                        viewModel.observeBillMonth(ledger, selectedMonth, achievementDate, pages)
                    }.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate).value
                } else null
                MonthlyBillReport(modifier, selectedMonth, report, reportListState, pages, reportExport) { offset ->
                    selectedMonth = selectedMonth.plusMonths(offset)
                    selectedYear = selectedMonth.year
                }
            }
        } else null,
        headerColor = if (showMonthDetail) ReportBackground else MaterialTheme.colorScheme.primary,
        headerContentColor = if (showMonthDetail) LedgerInk else MaterialTheme.colorScheme.onPrimary
    )
    }
    if (showYearPicker) {
        YearPickerDialog(
            year = selectedYear,
            onSelect = { selectedYear = it; selectedMonth = selectedMonth.withYear(it); showYearPicker = false },
            onDismiss = { showYearPicker = false }
        )
    }
}

@Composable
private fun MonthlyBillReport(
    modifier: Modifier,
    month: YearMonth,
    window: MonthlyReportWindow?,
    listState: LazyListState?,
    pages: MutableStateFlow<IntRange>,
    reportExport: MonthlyReportExportViewModel,
    onMonthChange: (Long) -> Unit
) {
    val reportModifier = modifier.background(ReportBackground).semantics { contentDescription = "单月报告列表" }
    if (window == null || listState == null) {
        MonthlyBillLoading(modifier, month, onMonthChange)
        return
    }
    val report = window.summary
    val incomeCategories = report.incomeCategories
    val exportIndex = 7 + incomeCategories.size
    val detailStart = exportIndex + 2
    var listShown by remember(listState) { mutableStateOf(false) }
    if (!listShown) {
        val restoredDetail = (listState.firstVisibleItemIndex - detailStart).coerceAtMost(window.totalBills - 1)
        if (restoredDetail >= 0 && window.rowAt(restoredDetail) == null) {
            // Preserve the saved pixel offset until its real row can be laid out.
            LaunchedEffect(restoredDetail) {
                val page = restoredDetail / MONTH_DETAIL_PAGE_SIZE
                pages.value = page..page
            }
            MonthlyBillLoading(modifier, month, onMonthChange)
            return
        }
        SideEffect { listShown = true }
    }
    val expenseCategories = remember(report.expenseCategories) { reportCategorySlices(report.expenseCategories) }
    val income = report.incomeInFen
    val expense = report.statistics.totalInFen
    val dailyExpenses = remember(report.dailyExpenses, month) {
        (1..month.lengthOfMonth()).map { it to (report.dailyExpenses[month.atDay(it)] ?: 0L) }
    }
    val expenseComparison = remember(report) { report.comparison(TransactionType.EXPENSE) }
    val incomeComparison = remember(report) { report.comparison(TransactionType.INCOME) }
    val statistics = report.statistics
    val categoryChanges = report.categoryChanges
    val exportState by reportExport.state.collectAsStateWithLifecycle()
    if (window.totalBills > 0) {
        WatchLinearTransactionPages(listState, detailStart, window.totalBills,
            window.rowAt(window.totalBills - 1) != null, pages)
    }
    LaunchedEffect(exportState.feedbackPending, month) {
        if (exportState.feedbackPending && exportState.month == month.toString()) {
            listState.scrollToItem(exportIndex)
            reportExport.feedbackVisible()
        }
    }
    LazyColumn(reportModifier, state = listState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item(key = "summary") {
            MonthBillNavigation(month, onMonthChange)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(28.dp).background(Color(0xFFE3E8EE), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF61758B))
                        }
                        Text(report.ledgerName, style = MaterialTheme.typography.labelLarge, color = Color(0xFF647184))
                    }
                    Text("${month.monthValue}月账单", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
                    Text("本月收支一览", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                }
                Image(painterResource(R.drawable.ic_monthly_report_ledger), contentDescription = null, modifier = Modifier.size(132.dp))
            }
            MonthlyReportSummary(income, expense, report.previousBalanceInFen)
        }
        item(key = "expense-categories") {
            ReportPanel("支出类别") {
                ExpenseCategoryBreakdown(expenseCategories)
                ReportSectionTitle("支出排行", Modifier.padding(top = 22.dp, bottom = 4.dp))
                if (window.topExpenses.isEmpty()) Text("暂无支出账单", color = MaterialTheme.colorScheme.outline)
                window.topExpenses.forEachIndexed { index, row -> MonthlyBillTransactionRow(row, rank = index + 1) }
            }
        }
        item(key = "expense-trend") {
            ReportPanel("支出趋势") {
                Box(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    MetricGrid(listOf("单日支出最高" to formatMoney(statistics.highestDayInFen), "日均支出" to formatMoney(statistics.dailyAverageInFen), "本月支出" to formatMoney(statistics.totalInFen)))
                }
                Text(statistics.highestDay?.let { "最高支出日：${it.format(DateTimeFormatter.ofPattern("MM月dd日"))}" } ?: "本月暂无支出", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                Text("日均按本月 ${month.lengthOfMonth()} 个自然日计算", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                DailyExpenseTrend(dailyExpenses)
            }
        }
        item(key = "expense-comparison") {
            ReportPanel("月支出对比") {
                MonthAmountComparison(expenseComparison, "月支出对比图")
                ReportSectionTitle("${month.monthValue}月对比${month.minusMonths(1).monthValue}月变化前三类", Modifier.padding(top = 22.dp, bottom = 4.dp))
                if (categoryChanges.isEmpty()) Text("分类支出无变化", modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline)
                categoryChanges.forEachIndexed { index, category ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${index + 1}", color = MaterialTheme.colorScheme.outline)
                        Box(Modifier.size(36.dp).background(ReportBackground, CircleShape), contentAlignment = Alignment.Center) {
                            CategorySymbol(category.name, category.iconKey, Modifier.size(23.dp))
                        }
                        Text(category.name, modifier = Modifier.weight(1f))
                        Text((if (category.changeInFen > 0) "↑ 上升 " else "↓ 下降 ") + formatMoney(kotlin.math.abs(category.changeInFen)), color = if (category.changeInFen > 0) Color(0xFFBF3F3F) else Color(0xFF248151), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item(key = "income-summary") {
            Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).padding(16.dp)) {
                ReportSectionTitle("收入")
                Text("总收入 ${formatMoney(income)}", modifier = Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (incomeCategories.isEmpty()) Text("暂无收入类别数据", color = MaterialTheme.colorScheme.outline)
            }
        }
        items(incomeCategories, key = { "income-category-${it.categoryId}" }) { category ->
            Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(ReportBackground, CircleShape), contentAlignment = Alignment.Center) {
                    CategorySymbol(category.name, category.iconKey, Modifier.size(24.dp))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${category.name}  ${"%.1f".format(if (income > 0) category.amountInFen.toDouble() * 100 / income else 0.0)}%", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(formatMoney(category.amountInFen), style = MaterialTheme.typography.bodySmall)
                    }
                    LinearProgressIndicator(progress = { if (income > 0) (category.amountInFen.toFloat() / income).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
            }
        }
        item(key = "income-comparison") {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).background(Color.White, RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)).padding(16.dp)) {
                ReportSectionTitle("月收入对比", Modifier.padding(top = 8.dp))
                MonthAmountComparison(incomeComparison, "月收入对比图")
            }
        }
        item(key = "achievements") {
            ReportPanel("记账成就") {
                val achievements = report.achievements
                Row(Modifier.fillMaxWidth().padding(vertical = 20.dp)) {
                    ReportMetric("连续记账", "${achievements.streakDays}天", valueFirst = true)
                    ReportMetric("有账单天数", "${achievements.recordedDays}天", valueFirst = true)
                    ReportMetric("账单总笔数", "${achievements.transactionCount}笔", valueFirst = true)
                }
                Text("当前账本 · 截至 ${report.achievementDate}\n连续天数以该日为终点，按账单日期统计", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        }
        item(key = "export") {
            ReportPanel("保存与分享") { MonthlyReportActions(report, reportExport) }
        }
        item(key = "transaction-heading") {
            Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).padding(16.dp)) {
                ReportSectionTitle("账单明细（${window.totalBills}笔）")
                if (window.totalBills == 0) Text("该月暂无账单。", color = MaterialTheme.colorScheme.outline)
            }
        }
        items(window.totalBills, key = { index ->
            window.rowAt(index)?.let { "transaction-${it.id}" } ?: "transaction-loading-$index"
        }) { index ->
            Box(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp)) {
                val row = window.rowAt(index)
                if (row != null) MonthlyBillTransactionRow(row)
                else Box(Modifier.fillMaxWidth().height(64.dp).padding(vertical = 24.dp).background(ReportBackground))
            }
        }
    }
}

@Composable
private fun WatchLinearTransactionPages(
    listState: LazyListState, detailStart: Int, billCount: Int, tailLoaded: Boolean, pages: MutableStateFlow<IntRange>
) {
    val tailIndex = detailStart + billCount - 1
    val latestTailLoaded by rememberUpdatedState(tailLoaded)
    var waitingAtEnd by remember(listState) { mutableStateOf(false) }
    LaunchedEffect(listState, detailStart, tailIndex) {
        snapshotFlow {
            val first = (listState.firstVisibleItemIndex - detailStart).coerceAtLeast(0)
            val visibleEnd = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: listState.firstVisibleItemIndex
            val last = maxOf(first, visibleEnd - detailStart + 8)
            val atEnd = visibleEnd >= tailIndex && !listState.canScrollForward
            (first / MONTH_DETAIL_PAGE_SIZE..last / MONTH_DETAIL_PAGE_SIZE) to atEnd
        }.collect { (requested, atEnd) ->
            if (!latestTailLoaded) waitingAtEnd = atEnd
            pages.value = requested
        }
    }
    LaunchedEffect(waitingAtEnd, tailLoaded, tailIndex) {
        if (waitingAtEnd && tailLoaded) {
            // Replacing placeholders with tall notes can move the last row out of view.
            listState.scrollToItem(tailIndex)
            waitingAtEnd = false
        }
    }
}

@Composable
private fun MonthlyBillLoading(modifier: Modifier, month: YearMonth, onMonthChange: (Long) -> Unit) {
    Column(modifier.background(ReportBackground).padding(horizontal = 16.dp, vertical = 8.dp)) {
        MonthBillNavigation(month, onMonthChange)
        Text("正在加载月账单…", modifier = Modifier.padding(vertical = 16.dp))
    }
}

@Composable
private fun MonthBillNavigation(month: YearMonth, onMonthChange: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMonthChange(-1) }, modifier = Modifier.semantics { contentDescription = "上一个月账单" }) { Text("‹") }
        Text(month.format(DateTimeFormatter.ofPattern("yyyy年MM月")), modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
        IconButton(onClick = { onMonthChange(1) }, modifier = Modifier.semantics { contentDescription = "下一个月账单" }) { Text("›") }
    }
}

@Composable
private fun ReportPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(bottom = 12.dp), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            ReportSectionTitle(title)
            content()
        }
    }
}

@Composable
private fun MonthlyReportSummary(income: Long, expense: Long, previousBalance: Long) {
    Card(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            if (listOf(income - expense, previousBalance).any { formatMoney(it).length > 13 }) MetricGrid(listOf("本月结余" to formatMoney(income - expense), "上月结余" to formatMoney(previousBalance)), columns = 2)
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("本月结余", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    Text(formatMoney(income - expense), modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text("上月结余", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    Text(formatMoney(previousBalance), modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineSmall, color = Color(0xFF737A84))
                }
            }
            val maximum = maxOf(income, expense, 1L).toFloat()
            val largeFont = LocalDensity.current.fontScale > 1.2f
            listOf("支出" to expense, "收入" to income).forEach { (label, amount) ->
                val formattedAmount = formatMoney(amount)
                if (largeFont || formattedAmount.length > 13) Column(Modifier.fillMaxWidth().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    MoneyText(formattedAmount, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                    Box(Modifier.fillMaxWidth().height(10.dp).background(ReportBackground, CircleShape)) { Box(Modifier.fillMaxWidth((amount / maximum).coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary, CircleShape)) }
                } else Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    Box(Modifier.weight(1f).height(10.dp).background(ReportBackground, CircleShape)) {
                        Box(Modifier.fillMaxWidth((amount / maximum).coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary, CircleShape))
                    }
                    MoneyText(formattedAmount, modifier = Modifier.width(88.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun RowScope.ReportMetric(label: String, value: String, valueFirst: Boolean = false) {
    Column(Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = if (valueFirst) Alignment.CenterHorizontally else Alignment.Start) {
        if (valueFirst) Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        if (!valueFirst) Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MonthlyBillTransactionRow(row: TransactionDetail, rank: Int? = null) {
    val amount = (if (row.type == TransactionType.EXPENSE) "−" else "+") + formatMoney(row.amountInFen)
    val amountColor = if (row.type == TransactionType.EXPENSE) MaterialTheme.colorScheme.onSurface else Color(0xFF2E9D61)
    val compact = amount.length > 13 || LocalDensity.current.fontScale > 1.2f
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (rank != null) Text("$rank", color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodySmall)
            Box(Modifier.size(36.dp).background(ReportBackground, CircleShape), contentAlignment = Alignment.Center) { CategorySymbol(row.categoryName, row.iconKey, Modifier.size(23.dp)) }
            Column(Modifier.weight(1f)) {
                Text(row.note.ifBlank { row.categoryName }, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                if (row.note.isNotBlank()) Text(row.categoryName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                Text(row.occurredAt.format(DateTimeFormatter.ofPattern("MM月dd日")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
            if (!compact) Text(amount, style = MaterialTheme.typography.bodyMedium, color = amountColor)
        }
        if (compact) MoneyText(amount, Modifier.fillMaxWidth().padding(top = 8.dp), color = amountColor, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
    if (rank == null) HorizontalDivider(color = Color(0xFFF0F0F0))
}

@Composable
private fun BillAmountRow(label: String, income: Long, expense: Long, description: String, onClick: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().semantics { contentDescription = description }.clickable(onClick = onClick).padding(vertical = 16.dp)) {
        val values = listOf("收入" to formatMoney(income), "支出" to formatMoney(expense), "结余" to formatMoney(income - expense))
        if (maxWidth < 350.dp || LocalDensity.current.fontScale > 1.2f || values.any { it.second.length > 13 }) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("$label  ›", fontWeight = FontWeight.SemiBold)
            MetricGrid(values, columns = 2)
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            values.forEach { (_, value) -> Text(value, Modifier.weight(1.2f), textAlign = TextAlign.End) }
        }
    }
}

@Composable
private fun ReportSummaryCard(
    title: String,
    balance: Long,
    incomeLabel: String,
    income: Long,
    expenseLabel: String,
    expense: Long,
    modifier: Modifier = Modifier,
    secondaryLabel: String? = null,
    secondaryValue: Long? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth().then(modifier),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 20.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleMedium)
            MoneyText(formatMoney(balance), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            if (secondaryLabel != null && secondaryValue != null) {
                Text("$secondaryLabel：${formatMoney(secondaryValue)}", color = MaterialTheme.colorScheme.onPrimary.mutedOn(MaterialTheme.colorScheme.primary, 0.72f), modifier = Modifier.padding(top = 4.dp))
            }
            Box(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                MetricGrid(listOf(incomeLabel to formatMoney(income), expenseLabel to formatMoney(expense)), MaterialTheme.colorScheme.onPrimary, columns = 2, background = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ReportSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier = modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun ExpenseCategoryBreakdown(categoryTotals: List<ReportCategory>, interactive: Boolean = false) {
    val colors = listOf(Color(0xFF7E78F2), Color(0xFF19B989), Color(0xFFFF8A1A), Color(0xFFFFDA42), Color(0xFF24B8E8), Color(0xFFF06991))
    val total = categoryTotals.sumOf { it.amountInFen }
    var selectedSlice by remember(categoryTotals) { mutableStateOf<Int?>(null) }
    if (categoryTotals.isEmpty()) {
        Text("暂无支出类别数据", modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.outline)
        return
    }
    Column(Modifier.fillMaxWidth()) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 16.dp).semantics { contentDescription = "分类占比图" }) {
        val compact = maxWidth < 330.dp || LocalDensity.current.fontScale > 1.2f || categoryTotals.any { it.name.length > 8 || formatMoney(it.amountInFen).length > 13 }
        val ring: @Composable () -> Unit = {
        Canvas(Modifier.size(108.dp).then(if (interactive) Modifier.semantics { contentDescription = "分类占比 可长按图表" }
            .pointerInput(categoryTotals) {
                fun select(point: Offset) { selectedSlice = ringSliceAt(point.x, point.y, size.width.toFloat(), 19.dp.toPx(), categoryTotals.map { it.amountInFen }) }
                detectDragGesturesAfterLongPress(onDragStart = { select(it) }, onDrag = { change, _ -> change.consume(); select(change.position) })
            } else Modifier)) {
            val strokeWidth = 19.dp.toPx()
            var start = -90f
            var drawnSweep = 0f
            categoryTotals.forEachIndexed { index, item ->
                val sweep = if (index == categoryTotals.lastIndex) 360f - drawnSweep else (360.0 * item.amountInFen / total).toFloat()
                drawArc(colors[index], start, sweep, false, topLeft = Offset(strokeWidth / 2, strokeWidth / 2), size = Size(size.width - strokeWidth, size.height - strokeWidth), style = Stroke(strokeWidth))
                start += sweep
                drawnSweep += sweep
            }
        }
        }
        if (compact) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            ring()
            categoryTotals.forEachIndexed { index, item ->
                Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(9.dp).background(colors[index], RoundedCornerShape(2.dp)))
                        Text(item.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${"%.1f".format(item.amountInFen.toDouble() * 100 / total)}%", modifier = Modifier.weight(0.6f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        MoneyText(formatMoney(item.amountInFen), Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                    }
                }
            }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ring()
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Text("类别", modifier = Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                Text("占比", modifier = Modifier.width(42.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                Text("金额", modifier = Modifier.width(72.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
            categoryTotals.forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(colors[index], RoundedCornerShape(2.dp)))
                    Text(item.name, modifier = Modifier.weight(1f).padding(start = 7.dp), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${"%.1f".format(item.amountInFen.toDouble() * 100 / total)}%", modifier = Modifier.width(42.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Text(formatMoney(item.amountInFen), modifier = Modifier.width(72.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall)
                }
            }
            }
        }
    }
    selectedSlice?.let { index ->
        val category = categoryTotals[index]
        Surface(color = LedgerInk, contentColor = Color.White, shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) { contentDescription = "分类占比 数据提示" }) {
            Text("${category.name}  ${formatMoney(category.amountInFen)}  ${"%.1f".format(category.amountInFen.toDouble() * 100 / total)}%", modifier = Modifier.padding(12.dp))
        }
    }
    }
}

@Composable
private fun DailyExpenseTrend(dailyExpenses: List<Pair<Int, Long>>) {
    val lineColor = Color(0xFFF0A443)
    val highest = dailyExpenses.maxOfOrNull { it.second }?.toFloat()?.coerceAtLeast(1f) ?: 1f
    Canvas(Modifier.fillMaxWidth().height(150.dp).padding(top = 16.dp).semantics { contentDescription = "每日支出趋势图" }) {
        val baseline = size.height - 5.dp.toPx()
        val plotHeight = baseline - 12.dp.toPx()
        val side = 4.dp.toPx()
        repeat(4) { index ->
            val y = baseline - plotHeight * index / 3f
            drawLine(Color(0xFFE9ECF0), Offset(side, y), Offset(size.width - side, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
        val points = dailyExpenses.mapIndexed { index, (_, amount) ->
            val x = if (dailyExpenses.size <= 1) side else side + (size.width - side * 2) * index / (dailyExpenses.size - 1)
            Offset(x, baseline - amount.toFloat() / highest * plotHeight)
        }
        if (points.isNotEmpty()) {
            val area = Path().apply {
                moveTo(points.first().x, baseline)
                points.forEach { lineTo(it.x, it.y) }
                lineTo(points.last().x, baseline)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(Color(0xFFFFE36C).copy(alpha = 0.8f), Color(0xFFFFE36C).copy(alpha = 0.12f))))
            val line = Path().apply { points.forEachIndexed { index, point -> if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) } }
            drawPath(line, lineColor, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
            points.forEach { point ->
                drawCircle(Color.White, 2.5.dp.toPx(), point)
                drawCircle(lineColor, 2.5.dp.toPx(), point, style = Stroke(1.dp.toPx()))
            }
        }
    }
    if (dailyExpenses.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            (0..4).map { ((dailyExpenses.size - 1) * it / 4f).roundToInt() }.distinct().forEach { index ->
                Text("${dailyExpenses[index].first}日", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun MonthAmountComparison(months: List<Pair<YearMonth, Long>>, label: String) {
    val barColor = MaterialTheme.colorScheme.primary
    val currency = ledgerCurrency(LocalLedgerCurrency.current)
    val maximum = months.maxOfOrNull { it.second }?.toFloat()?.coerceAtLeast(1f) ?: 1f
    val fullAmounts = months.map { currency.format(it.second) }
    val description = label + "。" + months.zip(fullAmounts).joinToString { (month, amount) -> "${month.first.monthValue}月 $amount" }
    Column(Modifier.fillMaxWidth().semantics { contentDescription = description }) {
        Text("金额（${currency.code}）", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Box(Modifier.fillMaxWidth().height(176.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val slot = size.width / months.size.coerceAtLeast(1)
                val baseline = 158.dp.toPx()
                val plotHeight = 120.dp.toPx()
                repeat(4) { index ->
                    val y = baseline - plotHeight * index / 3f
                    drawLine(Color(0xFFE9ECF0), Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                }
                months.forEachIndexed { index, (_, amount) ->
                    val height = amount.toFloat() / maximum * plotHeight
                    val barWidth = slot * 0.38f
                    drawRoundRect(barColor, Offset(slot * index + (slot - barWidth) / 2, baseline - height), Size(barWidth, height), CornerRadius(4.dp.toPx()))
                }
            }
            Row(Modifier.fillMaxSize()) {
                months.forEachIndexed { index, (_, amount) ->
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        val labelY = 158f - amount.toFloat() / maximum * 120f - 20f
                        Text(currency.number(amount),
                            modifier = Modifier.fillMaxWidth().offset(y = labelY.dp), textAlign = TextAlign.Center,
                            fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (index == months.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (index == months.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            months.forEachIndexed { index, (month, _) ->
                Text("${month.monthValue}月", modifier = Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (index == months.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (index == months.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
            }
        }
        if (LocalDensity.current.fontScale > 1.2f || fullAmounts.any { it.length > 9 }) Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            months.forEach { (month, amount) -> Row(Modifier.fillMaxWidth().semantics { contentDescription = "$label ${month.year}年${month.monthValue}月 完整金额" }, verticalAlignment = Alignment.CenterVertically) {
                Text("${month.monthValue}月", Modifier.weight(0.4f), style = MaterialTheme.typography.bodySmall)
                MoneyText(formatMoney(amount), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
            } }
        }
    }
}

@Composable
private fun YearPickerDialog(year: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    var selectedYear by remember(year) { mutableStateOf(year) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择年份") },
        text = { YearSelectorRow(selectedYear) { selectedYear = it } },
        confirmButton = {
            Button(onClick = { onSelect(selectedYear) }) { Text("确定") }
        },
        dismissButton = { Button(onClick = onDismiss) { Text("取消") } }
    )
}

private data class AccountTemplate(val type: AccountType, val name: String, val subtitle: String, val kind: AssetKind, val icon: ImageVector, val color: Color)

private val accountTemplates = listOf(
    AccountTemplate(AccountType.CASH, "现金", "", AssetKind.ASSET, Icons.Outlined.Payments, Color(0xFF08AF9C)),
    AccountTemplate(AccountType.SAVINGS_CARD, "储蓄卡", "", AssetKind.ASSET, Icons.Outlined.CreditCard, Color(0xFFFFB52B)),
    AccountTemplate(AccountType.CREDIT_CARD, "信用卡", "信用卡/花呗/白条", AssetKind.LIABILITY, Icons.Outlined.CreditCard, Color(0xFFFFB52B)),
    AccountTemplate(AccountType.VIRTUAL, "虚拟账户", "支付宝/微信", AssetKind.ASSET, Icons.Outlined.AccountBalanceWallet, Color(0xFFFFB52B)),
    AccountTemplate(AccountType.INVESTMENT, "投资账户", "股票/基金", AssetKind.ASSET, Icons.AutoMirrored.Outlined.TrendingUp, Color(0xFFFFB52B)),
    AccountTemplate(AccountType.DEBT, "负债", "贷款/借入", AssetKind.LIABILITY, Icons.Outlined.RemoveCircleOutline, Color(0xFFFA5572)),
    AccountTemplate(AccountType.RECEIVABLE, "债权", "应收/借出", AssetKind.ASSET, Icons.Outlined.PersonOutline, Color(0xFF279BEA)),
    AccountTemplate(AccountType.CUSTOM, "自定义资产", "", AssetKind.ASSET, Icons.Outlined.AccountBalance, Color(0xFF897DF5))
)

@Composable
private fun AssetManagerDialog(viewModel: LedgerViewModel, onDismiss: () -> Unit) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val state by viewModel.assetState.collectAsStateWithLifecycle()
    val month by viewModel.currentMonth.collectAsStateWithLifecycle()
    val weekStart by viewModel.currentWeekStart.collectAsStateWithLifecycle()
    var isAdding by remember { mutableStateOf(false) }
    var choosingAccount by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<AccountTemplate?>(null) }
    var showChart by remember { mutableStateOf(false) }
    var trendPeriod by remember { mutableStateOf(ChartPeriod.YEAR) }
    var selectedMetric by remember { mutableStateOf(AssetMetric.ASSETS) }
    var editingAsset by remember { mutableStateOf<Asset?>(null) }
    var deleteAssetId by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(AssetKind.ASSET) }
    var accountType by remember { mutableStateOf(AccountType.CUSTOM) }
    var choosingType by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun leaveEditor() { isAdding = false; choosingAccount = false; editingAsset = null; selectedTemplate = null; error = null }
    fun addAccount() { choosingAccount = true; isAdding = false; editingAsset = null; selectedTemplate = null; error = null }
    fun edit(asset: Asset) {
        editingAsset = asset; isAdding = true; choosingAccount = false; selectedTemplate = null
        name = asset.name; amount = compactAmount(asset.balanceInFen); kind = asset.kind; accountType = asset.accountType; error = null
    }
    fun save() {
        val onSaved: (String?) -> Unit = { result -> if (result == null) { leaveEditor(); name = ""; amount = "" } else error = result }
        val existing = editingAsset
        if (existing == null) viewModel.addAsset(name, kind, amount, onSaved, accountType) else viewModel.updateAsset(existing.id, name, kind, amount, onSaved, accountType)
    }
    FullScreenPage(
        onDismissRequest = { if (isAdding || choosingAccount) leaveEditor() else if (showChart) showChart = false else onDismiss() },
        title = { Text(when { choosingAccount -> "添加账户"; isAdding -> if (editingAsset == null) "添加资产" else "编辑资产"; showChart -> "图表"; else -> "资产管家" }, fontWeight = FontWeight.SemiBold) },
        text = {
            if (choosingAccount) {
                accountTemplates.forEach { template ->
                    Row(Modifier.fillMaxWidth().semantics { contentDescription = "选择账户类型 ${template.name}" }.clickable {
                        selectedTemplate = template; accountType = template.type; kind = template.kind; name = if (template.name == "自定义资产") "" else template.name
                        amount = ""; choosingAccount = false; isAdding = true; error = null
                    }.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(40.dp).background(template.color, CircleShape), contentAlignment = Alignment.Center) { Icon(template.icon, null, tint = Color.White, modifier = Modifier.size(25.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(template.name, fontWeight = FontWeight.Medium)
                            if (template.subtitle.isNotEmpty()) Text(template.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                        Text("›", color = MaterialTheme.colorScheme.outline)
                    }
                    HorizontalDivider(color = Color(0xFFF0F0F0))
                }
            } else if (isAdding) {
                selectedTemplate?.let { Text("${it.name} · 可自定义名称与余额", modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Box {
                    TextButton(onClick = { choosingType = true }, modifier = Modifier.semantics { contentDescription = "修改账户类型" }) { Text("账户类型：${accountType.label} ▾", color = LedgerInk) }
                    DropdownMenu(expanded = choosingType, onDismissRequest = { choosingType = false }) {
                        AccountType.entries.forEach { option -> DropdownMenuItem(text = { Text(option.label) }, onClick = { accountType = option; kind = option.defaultKind; choosingType = false }) }
                    }
                }
                ReferenceTabs(listOf("资产", "负债"), if (kind == AssetKind.ASSET) 0 else 1, "账户属性") { kind = if (it == 0) AssetKind.ASSET else AssetKind.LIABILITY }
                OutlinedTextField(name, { name = it; error = null }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 16.dp), colors = ledgerTextFieldColors())
                OutlinedTextField(amount, { amount = it; error = null }, label = { Text("金额") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = currencyKeyboardType(LocalLedgerCurrency.current), imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() }), modifier = Modifier.fillMaxWidth().padding(top = 12.dp), colors = ledgerTextFieldColors())
                val precisionHint = ledgerCurrency(LocalLedgerCurrency.current).precisionHint
                Text("填写非负余额，$precisionHint。负债会在净资产中扣除。", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                error?.let { Text(it, modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {}, dismissButton = {},
        headerColor = if (isAdding || choosingAccount) MaterialTheme.colorScheme.primary else Color.White,
        headerContentColor = if (isAdding || choosingAccount) MaterialTheme.colorScheme.onPrimary else LedgerInk,
        headerContent = if (showChart && !isAdding && !choosingAccount) ({ ReferenceTabs(AssetMetric.entries.map { it.label }, selectedMetric.ordinal, "资产指标", selectedTextColor = Color.White) { selectedMetric = AssetMetric.entries[it] } }) else null,
        footerContent = {
            when {
                choosingAccount -> TextButton(onClick = { leaveEditor() }) { Text("取消", color = LedgerInk) }
                isAdding -> {
                    TextButton(onClick = { if (editingAsset != null) deleteAssetId = editingAsset?.id else leaveEditor() }) {
                        Text(if (editingAsset != null) "删除" else "取消", color = if (editingAsset != null) MaterialTheme.colorScheme.error else LedgerInk,
                            modifier = if (editingAsset != null) Modifier.semantics { contentDescription = "发起删除资产" } else Modifier)
                    }
                    Spacer(Modifier.width(12.dp))
                    Button(onClick = { save() }) { Text("保存") }
                }
                else -> Row(Modifier.fillMaxWidth()) {
                    listOf(false to "资产", true to "图表").forEach { (chart, label) ->
                        Column(Modifier.weight(1f).semantics { contentDescription = "资产页面 $label" }.clickable { showChart = chart }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(32.dp).background(if (showChart == chart) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                                Icon(if (chart) Icons.Default.BarChart else Icons.Default.AccountBalanceWallet, null, tint = if (showChart == chart) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.outline, modifier = Modifier.size(22.dp))
                            }
                            Text(label, style = MaterialTheme.typography.labelSmall, color = if (showChart == chart) LedgerInk else MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        },
        bodyContent = if (!isAdding && !choosingAccount) ({ bodyModifier ->
            val range = when (trendPeriod) { ChartPeriod.WEEK -> TrendRange.WEEK; ChartPeriod.MONTH -> TrendRange.MONTH; ChartPeriod.YEAR -> TrendRange.YEAR }
            val history = remember(state.history, range, month, weekStart) { buildAssetTrendSeries(state.history, range, month, today = weekStart) }
            val metricAssets = state.assets.filter { if (selectedMetric == AssetMetric.LIABILITIES) it.kind == AssetKind.LIABILITY else it.kind == AssetKind.ASSET }.sortedByDescending { it.balanceInFen }
            val total = when (selectedMetric) { AssetMetric.ASSETS -> state.totalAssets; AssetMetric.LIABILITIES -> state.totalLiabilities; AssetMetric.NET_WORTH -> state.netWorth }
            LazyColumn(bodyModifier.semantics { contentDescription = "资产页面列表" }, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                if (!showChart) {
                    item {
                        ReportSummaryCard("净资产", state.netWorth, "资产", state.totalAssets, "负债", state.totalLiabilities)
                        if (state.assets.isEmpty()) AssetEmptyState("暂未添加资产或负债")
                    }
                    AccountType.entries.forEach { group ->
                        val groupAssets = state.assets.filter { it.accountType == group }
                        if (groupAssets.isNotEmpty()) {
                            item(key = "group-$group") {
                                val groupTotal = formatMoney(groupAssets.sumOf { if (it.kind == AssetKind.LIABILITY) -it.balanceInFen else it.balanceInFen })
                                Column(Modifier.fillMaxWidth().semantics { contentDescription = "账户分组 ${group.name}" }.padding(top = 22.dp, bottom = 6.dp)) {
                                    if (groupTotal.length > 13) {
                                        Text(group.label, fontWeight = FontWeight.Bold)
                                        MoneyText(groupTotal, Modifier.fillMaxWidth().padding(top = 6.dp), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End)
                                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(group.label, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                        Text(groupTotal, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            }
                            items(groupAssets, key = { "account-${it.id}" }) { asset -> AssetAccountRow(asset) { edit(asset) } }
                        }
                    }
                    item {
                        Card(Modifier.fillMaxWidth().padding(top = 20.dp).clickable { addAccount() }, colors = CardDefaults.cardColors(containerColor = ReportBackground)) {
                            Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Add, null); Text("添加资产", modifier = Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                } else {
                    item {
                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                            Column(Modifier.padding(16.dp)) {
                                ReportSectionTitle("${selectedMetric.label}走势图")
                                ReferenceTabs(ChartPeriod.entries.map { it.label }, trendPeriod.ordinal, "资产周期", selectedTextColor = Color.White) { trendPeriod = ChartPeriod.entries[it] }
                                ChartRangeControls(trendPeriod, month, weekStart, viewModel, "资产")
                                val points = history.map { point -> com.yuanbao.ledger.domain.TrendPoint(point.label, when (selectedMetric) { AssetMetric.ASSETS -> point.totalAssets; AssetMetric.LIABILITIES -> point.totalLiabilities; AssetMetric.NET_WORTH -> point.netWorth }) }
                                val firstDate = when (trendPeriod) { ChartPeriod.WEEK -> weekStart; ChartPeriod.MONTH -> month.atDay(1); ChartPeriod.YEAR -> month.atDay(1).withDayOfYear(1) }
                                ReferenceTrendChart(points, range, LocalLedgerCurrency.current, "${selectedMetric.label}历史趋势", chartDateLabels(range, firstDate, points.size))
                            }
                        }
                        ReportSectionTitle("当前${selectedMetric.label}状况", Modifier.padding(top = 24.dp, bottom = 10.dp))
                        if (selectedMetric == AssetMetric.NET_WORTH) NetAssetStatus(state) else AssetBalanceBreakdown(metricAssets, total, selectedMetric.label)
                        if (selectedMetric != AssetMetric.NET_WORTH) ReportSectionTitle("${selectedMetric.label}排行榜", Modifier.padding(top = 20.dp, bottom = 4.dp))
                        if (selectedMetric != AssetMetric.NET_WORTH && metricAssets.isEmpty()) AssetEmptyState("暂无账户数据")
                    }
                    if (selectedMetric != AssetMetric.NET_WORTH) items(metricAssets, key = { "rank-${it.id}" }) { asset -> AssetAccountRow(asset) { edit(asset) } }
                }
            }
        }) else null
    )
    deleteAssetId?.let { assetId ->
        AlertDialog(onDismissRequest = { deleteAssetId = null }, title = { Text("删除资产") }, text = { Text("删除后会记录新的资产历史快照。") },
            confirmButton = { Button(onClick = { viewModel.deleteAsset(assetId) { result -> if (result == null) { deleteAssetId = null; leaveEditor(); name = ""; amount = "" } else { deleteAssetId = null; error = result } } }) { Text("删除", modifier = Modifier.semantics { contentDescription = "确认删除资产" }) } },
            dismissButton = { TextButton(onClick = { deleteAssetId = null }, colors = ledgerTextButtonColors()) { Text("取消") } })
    }
}

@Composable
private fun AssetAccountRow(asset: Asset, onEdit: () -> Unit) {
    val amount = (if (asset.kind == AssetKind.LIABILITY) "−" else "") + formatMoney(asset.balanceInFen)
    Column(Modifier.fillMaxWidth().semantics { contentDescription = "编辑账户 ${asset.id}" }.clickable(onClick = onEdit).padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(ReportBackground, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                val template = accountTemplates.first { it.type == asset.accountType }
                Icon(template.icon, null, modifier = Modifier.size(24.dp), tint = template.color)
            }
            Text(asset.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
            if (amount.length <= 13 && LocalDensity.current.fontScale <= 1.2f) Text(amount, fontWeight = FontWeight.SemiBold)
        }
        if (amount.length > 13 || LocalDensity.current.fontScale > 1.2f) MoneyText(amount, Modifier.fillMaxWidth().padding(top = 8.dp), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
    }
    HorizontalDivider(Modifier.padding(start = 52.dp), color = Color(0xFFF0F0F0))
}

@Composable
private fun AssetEmptyState(message: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.AccountBalanceWallet, null, modifier = Modifier.size(56.dp), tint = Color(0xFFCDD0D4))
        Text(message, modifier = Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun AssetBalanceBreakdown(assets: List<Asset>, total: Long, title: String) {
    if (assets.none { it.balanceInFen > 0 }) {
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(12.dp)) { drawCircle(Color(0xFFE6E8EB), style = Stroke(18.dp.toPx())) }
                Text(formatMoney(total), style = MaterialTheme.typography.labelLarge)
            }
            Text("当前$title ${formatMoney(total)}\n暂无余额分布", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
    } else {
        Text("总$title ${formatMoney(total)}", fontWeight = FontWeight.SemiBold)
        val categories = reportCategorySlices(assets.map { ReportCategory(it.id, it.name, "", it.balanceInFen) }).map { if (it.categoryId == null) it.copy(name = "其他账户") else it }
        ExpenseCategoryBreakdown(categories)
    }
}

@Composable
private fun NetAssetStatus(state: com.yuanbao.ledger.domain.AssetState) {
    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp)) { MetricGrid(listOf("资产" to formatMoney(state.totalAssets), "负债" to formatMoney(state.totalLiabilities)), columns = 2) }
    Row(Modifier.fillMaxWidth().height(42.dp).background(ReportBackground, RoundedCornerShape(12.dp))) {
        if (state.totalAssets > 0) Box(Modifier.weight(state.totalAssets.toFloat()).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        if (state.totalLiabilities > 0) Box(Modifier.weight(state.totalLiabilities.toFloat()).fillMaxHeight().background(Color(0xFF454850)))
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("净资产", fontWeight = FontWeight.Bold)
        MoneyText(formatMoney(state.netWorth), Modifier.weight(1f).padding(start = 12.dp).semantics(mergeDescendants = true) { contentDescription = "净资产金额" }, textAlign = TextAlign.End, fontWeight = FontWeight.Bold, color = if (state.netWorth < 0) MaterialTheme.colorScheme.error else LedgerInk)
    }
    HorizontalDivider(color = Color(0xFFF0F0F0))
    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("资产负债率", fontWeight = FontWeight.Bold)
        Text(if (state.totalAssets > 0) "${"%.1f".format(state.totalLiabilities.toDouble() * 100 / state.totalAssets)}%" else "不适用", fontWeight = FontWeight.Bold)
    }
    Text("负债 ÷ 资产；资产为 0 时不计算比例。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
}

@Composable private fun PlaceholderScreen(modifier: Modifier, name: String) = Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("${name}功能将在后续版本实现") }

@Composable
private fun formatMoney(fen: Long): String = ledgerCurrency(LocalLedgerCurrency.current).format(fen)

private fun compactAmount(fen: Long): String = java.math.BigDecimal.valueOf(fen, STORED_AMOUNT_SCALE)
    .stripTrailingZeros().toPlainString()

private fun currencyKeyboardType(code: String): KeyboardType =
    if (ledgerCurrency(code).fractionDigits == 0) KeyboardType.Number else KeyboardType.Decimal

private fun calculateAmountExpression(input: String): String? {
    val expression = input.trim().replace(" ", "")
    if (expression.isEmpty()) return null
    var index = 0
    var sign = 1
    if (expression[0] == '+' || expression[0] == '-') {
        if (expression[0] == '-') sign = -1
        index++
    }
    var result = java.math.BigDecimal.ZERO
    var hasValue = false
    while (index < expression.length) {
        val start = index
        while (index < expression.length && (expression[index].isDigit() || expression[index] == '.')) index++
        if (start == index) return null
        val value = expression.substring(start, index).toBigDecimalOrNull() ?: return null
        result = if (sign > 0) result.add(value) else result.subtract(value)
        hasValue = true
        if (index == expression.length) break
        sign = when (expression[index++]) {
            '+' -> 1
            '-' -> -1
            else -> return null
        }
        if (index == expression.length) return null
    }
    return if (hasValue && result >= java.math.BigDecimal.ZERO) result.stripTrailingZeros().toPlainString() else null
}
