package com.yuanbao.ledger

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.data.repository.SharedPreferencesSettingsRepository
import com.yuanbao.ledger.domain.writeTransactionCsv
import java.io.File
import java.io.StringWriter
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class LargeFontFinance

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class LargeFontCore

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class LargeFontImport

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class LargeFontRemaining

class LargeFontUiTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val picker by lazy { NativeDocumentPicker(instrumentation.uiAutomation) }
    private val profile get() = InstrumentationRegistry.getArguments().getString("largeFontProfile")
    private val ledgerName = "家庭旅行与日常生活的长期共同记账账本"
    private val categoryName = "日常生活与旅行采购及交通住宿使用的自定义类别"
    private val billNote = "需要完整阅读的长期家庭旅游预算记录"
    private val amount = "¥12345678901234.56"
    private val amountInFen = 1_234_567_890_123_456L
    private val date = LocalDate.now()
    private val month = YearMonth.from(date)
    private val reportMonth = YearMonth.of(month.year - 1, 12)
    private val budgetLimit = 3_456_789_012_345_678L
    private val debtName = "家庭旅行长期使用的信用卡负债账户"
    private var debtId = 0L
    private val importToken = UUID.randomUUID().toString().take(8)
    private val activeImportTarget = "用于家庭旅行日常采购和年度结算的长期共享账本"
    private val backupSourceName = "家庭旅行和居家生活账单的原始长期备份账本"
    private val restoredLedgerName = "新建的家庭旅行历史账单恢复专用账本 $importToken"
    private val importMemo = "这是一段需要完整核对的导入账单备注，用于记录家庭旅行采购住宿交通费用和每笔付款的实际用途及保存后的核对情况。"
    private var importTargetId = 0L
    private var importPickerOpened = false
    private lateinit var database: AppDatabase
    private var ledger = 0L
    private var previous: Long? = null
    private var categoryId = 0L
    private var longBillId = 0L
    private var originalFlags: Int? = null
    private var document: String? = null
    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) {
            if (profile == null) return
            require(profile in setOf("portrait", "landscape"))
            lockProfileRotation()
            val service = instrumentation.uiAutomation.serviceInfo
            originalFlags = service.flags
            instrumentation.uiAutomation.serviceInfo = service.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            database = AppDatabase.builder(context, "yuanbao-ledger.db").build()
            runBlocking {
                RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
                database.withTransaction {
                    val ledgers = database.ledgerDao()
                    previous = ledgers.getSelected()?.id
                    ledgers.clearSelection()
                    ledger = ledgers.insert(LedgerEntity(name = ledgerName, isSelected = true))
                    categoryId = database.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = categoryName,
                        type = TransactionType.EXPENSE, iconKey = "旅", sortOrder = 200, isCustom = true))
                    val income = database.categoryDao().getGlobalForType(TransactionType.INCOME).first().id
                    val transactions = database.transactionDao()
                    longBillId = transactions.insert(TransactionEntity(ledgerId = ledger, categoryId = categoryId, type = TransactionType.EXPENSE,
                        amountInFen = amountInFen, note = billNote, occurredAt = date.withDayOfMonth(1), createdAt = 1, updatedAt = 1))
                    repeat(12) { index ->
                        transactions.insert(TransactionEntity(ledgerId = ledger, categoryId = income, type = TransactionType.INCOME,
                            amountInFen = 2500, note = "大字体收入 " + (index + 1), occurredAt = date, createdAt = (index + 2).toLong()))
                    }
                    val remaining = description.getAnnotation(LargeFontRemaining::class.java) != null
                    if (remaining) {
                        transactions.insert(TransactionEntity(ledgerId = ledger, categoryId = categoryId, type = TransactionType.EXPENSE,
                            amountInFen = amountInFen, note = "跨年家庭旅行住宿及交通支出", occurredAt = reportMonth.atDay(1), createdAt = 20))
                        transactions.insert(TransactionEntity(ledgerId = ledger, categoryId = income, type = TransactionType.INCOME,
                            amountInFen = 5000, note = "往年收入", occurredAt = reportMonth.minusMonths(2).atDay(1), createdAt = 21))
                    }
                    if (remaining || description.getAnnotation(LargeFontFinance::class.java) != null) {
                        val budgets = database.budgetDao()
                        budgets.upsert(BudgetEntity("$ledger-$month", ledger, month.toString(), amountInFen = budgetLimit))
                        budgets.upsert(BudgetEntity("$ledger-$month-$categoryId", ledger, month.toString(), categoryId, budgetLimit))
                        budgets.upsert(BudgetEntity("$ledger-${month.year}-annual", ledger, "${month.year}-annual", amountInFen = 500_000L))
                        val assets = database.assetDao()
                        assets.insert(AssetEntity(ledgerId = ledger, name = "测试现金", kind = AssetKind.ASSET, balanceInFen = 10_000))
                        debtId = assets.insert(AssetEntity(ledgerId = ledger, name = debtName, kind = AssetKind.LIABILITY,
                            balanceInFen = 1_234_567_890_123_456L, accountType = AccountType.CREDIT_CARD))
                        database.assetSnapshotDao().insert(AssetSnapshotEntity(
                            ledgerId = ledger, capturedAt = month.atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                            totalAssetsInFen = 10_000, totalLiabilitiesInFen = 1_234_567_890_123_456L
                        ))
                    }
                    if (description.getAnnotation(LargeFontImport::class.java) != null) {
                        importTargetId = ledgers.insert(LedgerEntity(name = activeImportTarget, note = "待导入的独立账本"))
                    }
                }
            }
        }

        override fun finished(description: Description) {
            if (profile == null) return
            try {
                document?.let { name ->
                    try { picker.cancel() } finally { picker.removeDownload(name) }
                }
                if (importPickerOpened) picker.cancel()
            } finally {
                try {
                    if (::database.isInitialized) {
                        runBlocking {
                            database.withTransaction {
                                val ledgers = database.ledgerDao()
                                val owned = ledgers.observeAll().first()
                                    .filter { it.id == ledger || it.id == importTargetId || it.name == restoredLedgerName }
                                owned.forEach {
                                    database.memoHistoryDao().deleteForLedger(it.id)
                                    ledgers.delete(it.id)
                                }
                                previous?.let { ledgers.select(it) }
                            }
                            assertEquals(previous, database.ledgerDao().getSelected()?.id)
                        }
                    }
                } finally {
                    if (::database.isInitialized) database.close()
                    originalFlags?.let { flags ->
                        instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo.apply { this.flags = flags }
                    }
                }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    @LargeFontCore
    @Test fun detailKeepsLongNameAndAmountReadable() {
        ready()
        val details = cd("首页明细列表")
        capture("details-header")
        assertFits(ledgerName)
        details.performScrollToNode(hasText(billNote))
        text(billNote).performScrollTo()
        assertFits(billNote)
        assertFits(categoryName)
        assertFits("−$amount")
        capture("details")
        text(billNote).performClick()
        cd("返回明细").assertIsDisplayed().performClick()
        details.assertIsDisplayed()
    }

    @LargeFontCore
    @Test fun recordingScrollsToLongCategoryAndSavesAmount() {
        ready()
        cd("记账").assertIsDisplayed().performClick()
        button("支出").performClick()
        waitForText(categoryName)
        text(categoryName).performScrollTo()
        capture("record-category")
        assertFits(categoryName)
        assertFits("旅")
        text(categoryName).performClick()
        listOf("1", "2", ".", "3", "4").forEach { digit -> button(digit).performScrollTo().performClick() }
        capture("record-amount")
        assertFits("12.34")
        cd("编辑记账备注").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("填写备注（选填）")).performTextInput("大字体保存验证")
        cd("保存备注").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("保存备注").fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(10_000) {
            instrumentation.uiAutomation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }
        cd("编辑记账备注").assert(hasText("大字体保存验证"))
        cd("保存账单").performScrollTo().assertIsDisplayed().assertIsEnabled()
        instrumentation.uiAutomation.waitForIdle(300, 5_000)
        assertFits("完成")
        capture("record-save")
        cd("保存账单").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("保存账单").fetchSemanticsNodes().isEmpty() }
        cd("首页明细列表").assertIsDisplayed()
        assertTrue("The saved bill must preserve the chosen category, exact amount, and memo", runBlocking {
            RoomTransactionRepository(database, database.transactionDao()).getAllTransactions(ledger)
                .any { it.categoryId == categoryId && it.amountInFen == 1234L && it.note == "大字体保存验证" }
        })
    }

    @LargeFontCore
    @Test fun monthlyReportKeepsAmountsAndExportReachable() {
        ready()
        cd("发现").assertIsDisplayed().performClick()
        val discover = cd("发现列表")
        discover.performScrollToNode(hasContentDescription("发现账单"))
        cd("发现账单").performScrollTo().performClick()
        val report = cd("单月报告列表")
        waitForText(ledgerName)
        assertFits(ledgerName)
        assertFits("¥300.00", maxLines = 1, under = hasContentDescription("单月报告列表"))
        capture("monthly-header")
        report.performScrollToNode(hasText(amount))
        compose.onAllNodesWithText(amount, useUnmergedTree = true).onFirst().performScrollTo()
        assertFits(amount)
        capture("monthly-summary")
        report.performScrollToNode(hasText("账单明细（13笔）"))
        report.performScrollToNode(hasText(billNote))
        compose.onAllNodesWithText(billNote, useUnmergedTree = true).onFirst().performScrollTo()
        assertFits(billNote)
        assertFits(categoryName)
        report.performScrollToNode(hasText("−$amount"))
        compose.onAllNodesWithText("−$amount", useUnmergedTree = true).onFirst().performScrollTo()
        assertFits("−$amount")
        capture("monthly-amount")
        report.performScrollToNode(hasText("保存图片"))
        button("保存图片").performScrollTo().assertIsEnabled()
        capture("monthly-actions")
        button("保存图片").performClick()
        picker.awaitOpen()
        picker.cancel()
        waitForText("已取消保存")
        button("返回发现").assertIsDisplayed().performClick()
        discover.assertIsDisplayed()
    }

    @LargeFontCore
    @Test fun settingsExportsExactCsvAndReturns() {
        ready()
        cd("我的").assertIsDisplayed().performClick()
        cd("我的列表").performScrollToNode(hasText("设置") and hasClickAction())
        button("设置").performScrollTo().performClick()
        cd("设置列表").performScrollToNode(hasText("数据导出") and hasClickAction())
        button("数据导出").performScrollTo().assertIsEnabled()
        capture("settings-export")
        assertFits("数据导出")
        button("数据导出").performClick()
        picker.awaitOpen()
        val name = "ledger-csv-recreate-font-" + System.nanoTime() + ".csv"
        document = name
        picker.selectDownloads()
        picker.setFilename(name)
        picker.confirmSave()
        waitForText("账单已导出")
        val expected = runBlocking {
            val rows = RoomTransactionRepository(database, database.transactionDao()).getAllTransactions(ledger)
            StringWriter().also { writeTransactionCsv(rows, it, "CNY") }.toString()
        }
        assertTrue(expected.contains("\"$categoryName\",\"12345678901234.56\",\"$billNote\""))
        assertArrayEquals(expected.encodeToByteArray(), picker.readDownload(name))
        button("数据导出").performScrollTo().assertIsEnabled()
        capture("settings-exported")
        button("完成").assertIsDisplayed().performClick()
        cd("我的列表").assertIsDisplayed()
    }

    @LargeFontFinance
    @Test fun budgetEditsExactAmountAndKeepsMonthAndYearSeparate() {
        ready()
        openFromDiscover("发现预算")
        val period = month.format(java.time.format.DateTimeFormatter.ofPattern("yyyy年MM月"))
        dialogText(period).performScrollTo().assertIsDisplayed()
        waitForText("编辑")
        button("编辑").performScrollTo().performClick()
        editAmount("月总预算", "34567890123456.78", "34567890123456.79")
        capture("budget-edit")
        button("保存").assertIsDisplayed().performClick()
        waitForText("¥34567890123456.79")
        dialogText("¥34567890123456.79").performScrollTo()
        assertFits("¥34567890123456.79", under = isDialog())
        button("＋ 添加分类预算").assertIsDisplayed().performClick()
        val picker = cd("预算类别列表")
        picker.performScrollTo().performScrollToNode(hasText(categoryName))
        button(categoryName).assertIsDisplayed().performClick().assertIsSelected()
        assertFits(categoryName, under = isDialog())
        dialogText("¥34567890123456.78").performScrollTo()
        assertFits("¥34567890123456.78", maxLines = 1, under = isDialog())
        capture("budget-category")
        editAmount("分类预算", "", "34567890123456.81")
        button("保存").assertIsDisplayed().performClick()
        compose.waitUntil(20_000) {
            runBlocking { database.budgetDao().readPeriodLimits(ledger, month.toString()).any {
                it.categoryId == categoryId && it.amountInFen == budgetLimit + 3
            } }
        }
        waitForText("¥34567890123456.81")
        dialogText("¥34567890123456.81").performScrollTo().assertIsDisplayed()
        button("返回").assertIsDisplayed().performClick()
        cd("上一个预算周期").performScrollTo().performClick()
        val previousPeriod = month.minusMonths(1).format(java.time.format.DateTimeFormatter.ofPattern("yyyy年MM月"))
        dialogText(previousPeriod).performScrollTo().assertIsDisplayed()
        cd("下一个预算周期").performScrollTo().performClick()
        waitForText("¥34567890123456.79")
        cd("切换预算周期").assertIsDisplayed().performClick()
        dialogText("${month.year}年").performScrollTo().assertIsDisplayed()
        waitForText("¥5000.00")
        dialogText("¥5000.00").performScrollTo()
        assertFits("¥5000.00", under = isDialog())
        capture("budget-annual")
        assertEquals(budgetLimit + 1, runBlocking {
            database.budgetDao().readPeriodLimits(ledger, month.toString()).single { it.categoryId == null }.amountInFen
        })
    }

    @LargeFontFinance
    @Test fun assetEditsBalanceAndReadsNegativeNetWorth() {
        ready()
        openFromDiscover("发现资产")
        val list = cd("资产页面列表")
        list.performScrollToNode(hasContentDescription("编辑账户 $debtId"))
        text(debtName).performScrollTo()
        assertFits(debtName, under = isDialog())
        cd("编辑账户 $debtId").performScrollTo().performClick()
        editAmount("金额", "12345678901234.56", "12345678901234.57")
        capture("asset-edit")
        button("保存").assertIsDisplayed().performClick()
        compose.waitUntil(20_000) {
            runBlocking { database.assetDao().getForLedger(ledger).any { it.id == debtId && it.balanceInFen == 1_234_567_890_123_457L } }
        }
        cd("资产页面 图表").assertIsDisplayed().performClick()
        cd("资产指标 净资产").assertIsDisplayed().performClick()
        list.performScrollToNode(hasContentDescription("净资产金额"))
        cd("净资产金额").performScrollTo().assert(hasText("¥-12345678901134.57"))
        capture("asset-net-worth")
        assertFits("¥-12345678901134.57", maxLines = 1, under = hasContentDescription("净资产金额"))
        list.performScrollToIndex(0)
        cd("资产周期 月").performScrollTo().performClick().assertIsSelected()
        val firstDayBalance = if (date.dayOfMonth == 1) "¥-12345678901134.57" else "¥-12345678901134.56"
        verifyReadout("净资产历史趋势", "${month.year}年${month.monthValue}月1日  $firstDayBalance")
        capture("asset-readout")
        cd("资产周期 年").performScrollTo().performClick().assertIsSelected()
        cd("净资产历史趋势 数据提示").assertDoesNotExist()
    }

    @LargeFontFinance
    @Test fun trendReadsFullDateAndAmountAcrossPeriodAndTypeChanges() {
        ready()
        cd("图表").assertIsDisplayed().performClick()
        val firstDay = "${month.year}年${month.monthValue}月1日"
        verifyReadout("支出 金额趋势", "$firstDay  $amount")
        capture("chart-readout")
        cd("图表周期 年").performScrollTo().performClick().assertIsSelected()
        cd("支出 金额趋势 数据提示").assertDoesNotExist()
        cd("上一个图表周期").performScrollTo().performClick()
        val previousYear = "${month.year - 1}年"
        text(previousYear).performScrollTo().assertIsDisplayed()
        cd("下一个图表周期").performScrollTo().performClick()
        cd("图表周期 月").performScrollTo().performClick().assertIsSelected()
        cd("切换图表收支类型").performScrollTo().performClick()
        button("收入").assertIsDisplayed().performClick()
        verifyReadout("收入 金额趋势", "$firstDay  ${if (date.dayOfMonth == 1) "¥300.00" else "¥0.00"}")
        capture("chart-income")
    }

    private fun openFromDiscover(description: String) {
        cd("发现").assertIsDisplayed().performClick()
        cd("发现列表").performScrollToNode(hasContentDescription(description))
        cd(description).performScrollTo().performClick()
    }

    private fun editAmount(label: String, expected: String, replacement: String) {
        val field = compose.onNode(hasSetTextAction() and hasText(label))
        field.performScrollTo().assertIsDisplayed().assertTextContains(expected)
        field.performSemanticsAction(SemanticsActions.SetText) { setText ->
            assertTrue("The amount field must accept edits", setText(AnnotatedString(replacement)))
        }
        field.assertIsDisplayed().assertTextContains(replacement)
    }

    private fun verifyReadout(description: String, expected: String) {
        val label = "$description 可长按图表"
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
        cd(label).performScrollTo().performTouchInput { longClick(Offset(2f, centerY)) }
        cd("$description 数据提示").performScrollTo().assertIsDisplayed().assert(hasText(expected))
        assertFits(expected)
    }

    @LargeFontImport
    @Test fun ordinaryCsvUsesTheChosenLedgerAndKeepsLongPreviewValues() {
        ready()
        enterImport()
        chooseImportTarget("$activeImportTarget · 人民币（CNY）")
        pickImportFile("bills")
        revealImport("支出 CNY 12345678901234.56")
        assertFits("支出 CNY 12345678901234.56")
        revealImport(amount)
        assertFits(amount, maxLines = 1, under = isDialog())
        revealImport(importMemo)
        capture("csv-bill-preview")
        assertFits(importMemo)
        button("确认导入").assertIsNotEnabled()
        revealImport("请选择目标类别")
        button("请选择目标类别").performClick()
        button("新建自定义类别「$categoryName」").performScrollTo().performClick()
        val mapping = "将新建自定义类别「$categoryName」"
        revealImport(mapping)
        assertFits(mapping)
        confirmImport()
        val saved = runBlocking {
            assertEquals(activeImportTarget, database.csvImportDao().ledger(importTargetId)?.name)
            assertEquals(13, RoomTransactionRepository(database, database.transactionDao()).getAllTransactions(ledger).size)
            RoomTransactionRepository(database, database.transactionDao()).getAllTransactions(importTargetId).single()
        }
        assertEquals(1_234_567_890_123_456L, saved.amountInFen)
        assertEquals(categoryName, saved.categoryName)
        assertEquals(importMemo, saved.note)
        viewImportedLedger(importTargetId, activeImportTarget)
    }

    @LargeFontImport
    @Test fun backupKeepsTheExistingTargetAndAsksBeforeReplacingAssets() {
        ready()
        runBlocking {
            database.assetDao().insert(AssetEntity(ledgerId = importTargetId, name = "原资产",
                kind = AssetKind.ASSET, balanceInFen = 100))
        }
        enterImport()
        chooseImportTarget("$activeImportTarget · 人民币（CNY）")
        pickImportFile("backup")
        revealImport("来源账本 · $backupSourceName（编号 99）")
        assertFits("来源账本 · $backupSourceName（编号 99）")
        revealImport("恢复到 · $activeImportTarget")
        assertFits("恢复到 · $activeImportTarget")
        capture("csv-backup-preview")
        revealImport(amount)
        assertFits(amount, maxLines = 1, under = isDialog())
        revealImport("目标账本已有资产数据")
        button("确认导入").assertIsNotEnabled()
        val consent = "确认替换资产账户与历史"
        cd("CSV 导入内容").performScrollToNode(hasContentDescription(consent))
        cd(consent).performScrollTo().assertIsDisplayed().performClick()
        capture("csv-restore-confirmation")
        confirmImport()
        assertRestoredBackup(importTargetId, activeImportTarget)
        viewImportedLedger(importTargetId, activeImportTarget)
    }

    @LargeFontImport
    @Test fun backupPrefillsTheNewLedgerAndCreatesTheEditedNameOnce() {
        ready()
        val idsBefore = runBlocking { database.ledgerDao().observeAll().first().map { it.id }.toSet() }
        enterImport()
        chooseImportTarget("新建账本")
        importField("新账本名称").performScrollTo().assertIsDisplayed()
        pickImportFile("backup")
        revealImport("恢复到 · $backupSourceName")
        assertFits("恢复到 · $backupSourceName")
        revealImport("新账本名称")
        val field = importField("新账本名称").performScrollTo().assertIsDisplayed()
        field.assertTextContains(backupSourceName)
        capture("csv-prefilled-ledger")
        replaceField(field, restoredLedgerName)
        revealImport("恢复到 · $restoredLedgerName")
        assertFits("恢复到 · $restoredLedgerName")
        confirmImport()
        val created = runBlocking { database.ledgerDao().observeAll().first().filter { it.id !in idsBefore }.single() }
        assertRestoredBackup(created.id, restoredLedgerName)
        viewImportedLedger(created.id, restoredLedgerName)
    }

    @LargeFontImport
    @Test fun ledgerManagerEditsAndSelectsTheSameLongNamedLedger() {
        ready()
        cd("我的").performClick()
        cd("我的列表").performScrollToNode(hasText("账本管理"))
        button("账本管理").performScrollTo().performClick()
        dialogText(activeImportTarget).performScrollTo().assertIsDisplayed()
        assertFits(activeImportTarget, maxLines = 3, under = isDialog())
        capture("ledger-manager")
        button(activeImportTarget).performScrollTo().performTouchInput { longClick() }
        button("修改").assertIsDisplayed().performClick()
        val field = importField("账本名称").performScrollTo().assertIsDisplayed()
        field.assertTextContains(activeImportTarget)
        replaceField(field, "$activeImportTarget 修改")
        replaceField(importField("备注（选填）").performScrollTo().assertIsDisplayed(), importMemo)
        capture("ledger-editor")
        button("保存").assertIsDisplayed().performClick()
        val updated = "$activeImportTarget 修改"
        waitForText(updated)
        dialogText(updated).performScrollTo()
        assertFits(updated, under = isDialog())
        dialogText(importMemo).performScrollTo()
        assertFits(importMemo, under = isDialog())
        button(updated).performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(20_000) { runBlocking { database.ledgerDao().getSelected()?.id == importTargetId } }
        val row = runBlocking { checkNotNull(database.csvImportDao().ledger(importTargetId)) }
        assertEquals(updated, row.name)
        assertEquals(importMemo, row.note)
    }

    private fun enterImport() {
        cd("我的").performClick()
        cd("我的列表").performScrollToNode(hasText("设置"))
        button("设置").performScrollTo().performClick()
        cd("设置列表").performScrollToNode(hasText("导入 CSV"))
        button("导入 CSV").performScrollTo().performClick()
    }

    private fun chooseImportTarget(label: String) {
        val current = "$ledgerName · 人民币（CNY）"
        revealImport(current)
        button(current).assertIsDisplayed().performClick()
        button(label).performScrollTo().assertIsDisplayed().performClick()
        revealImport(label)
        assertFits(label)
        capture("csv-target")
    }

    private fun pickImportFile(kind: String) {
        val token = requireNotNull(InstrumentationRegistry.getArguments().getString("largeFontImportToken"))
        importPickerOpened = true
        awaitEnabledButton("选择 CSV 文件").performClick()
        picker.openImport("00-lf-$token-$kind.csv")
        waitForText("文件预览")
    }

    private fun confirmImport() {
        awaitEnabledButton("确认导入").performClick()
        waitForText("导入完成")
        revealImport("导入完成")
        capture("csv-import-result")
    }

    private fun revealImport(label: String) {
        cd("CSV 导入内容").performScrollToNode(hasText(label))
        text(label).performScrollTo().assertIsDisplayed()
    }

    private fun awaitEnabledButton(label: String): SemanticsNodeInteraction {
        compose.waitUntil(25_000) {
            compose.onAllNodes(hasText(label) and hasClickAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        return button(label).assertIsDisplayed().assertIsEnabled()
    }

    private fun importField(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun replaceField(field: SemanticsNodeInteraction, value: String) {
        field.performSemanticsAction(SemanticsActions.SetText) { setText -> assertTrue(setText(AnnotatedString(value))) }
        field.assertTextContains(value)
    }

    private fun assertRestoredBackup(id: Long, name: String) = runBlocking {
        val saved = checkNotNull(database.csvImportDao().ledger(id))
        assertEquals(name, saved.name)
        assertEquals("CNY", saved.currencyCode)
        assertEquals("备份账本备注", saved.note)
        assertEquals(0xFF115599L, saved.coverColor)
        val row = RoomTransactionRepository(database, database.transactionDao()).getAllTransactions(id).single()
        assertEquals(1_234_567_890_123_456L, row.amountInFen)
        assertEquals(importMemo, row.note)
        assertEquals(categoryName, row.categoryName)
        assertEquals(12_345L, database.assetDao().getForLedger(id).single().balanceInFen)
        assertEquals(300L, database.assetSnapshotDao().getForLedger(id).single().capturedAt)
    }

    private fun viewImportedLedger(id: Long, name: String) {
        awaitEnabledButton("查看导入账单").performClick()
        waitForText(name)
        compose.waitUntil(20_000) { runBlocking { database.ledgerDao().getSelected()?.id == id } }
        cd("首页明细列表").performScrollToNode(hasText(importMemo))
        text(importMemo).performScrollTo().assertIsDisplayed()
    }

    @LargeFontRemaining
    @Test fun discoverAndProfileKeepLongValuesAndDestinationsReachable() {
        ready()
        cd("发现").performClick()
        val discover = cd("发现列表")
        val bills = hasContentDescription("发现账单")
        compose.waitUntil(20_000) { compose.onAllNodes(bills and hasText(amount)).fetchSemanticsNodes().isNotEmpty() }
        val expense = compose.onNode(hasText(amount) and hasAnyAncestor(bills), useUnmergedTree = true)
        expense.performScrollTo().assertIsDisplayed()
        assertFits(amount, maxLines = 1, under = bills)
        capture("discover-bills")
        cd("发现账单").performScrollTo().performClick()
        waitForDescription("单月报告列表")
        cd("单月报告列表").assertIsDisplayed()
        button("返回发现").assertIsDisplayed().performClick()

        val budget = hasContentDescription("发现预算")
        discover.performScrollToNode(budget)
        val budgetText = "¥34567890123456.78"
        compose.onNode(hasText(budgetText) and hasAnyAncestor(budget), useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertFits(budgetText, maxLines = 1, under = budget)
        cd("发现预算").performScrollTo().performClick()
        cd("切换预算周期").assertIsDisplayed()
        compose.onNode(hasContentDescription("返回") and hasClickAction()).performClick()

        val assets = hasContentDescription("发现资产")
        discover.performScrollToNode(assets)
        compose.onNode(hasText(amount) and hasAnyAncestor(assets), useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertFits(amount, maxLines = 1, under = assets)
        cd("发现资产").performScrollTo().performClick()
        cd("资产页面列表").assertIsDisplayed()
        compose.onNode(hasContentDescription("返回") and hasClickAction()).performClick()

        cd("我的").performClick()
        text(ledgerName).performScrollTo().assertIsDisplayed()
        assertFits(ledgerName)
        capture("profile")
        cd("我的列表").performScrollToNode(hasText("记账总笔数"))
        text("记账总笔数").performScrollTo().assertIsDisplayed()
        assertFits("记账总笔数")
        cd("我的列表").performScrollToNode(hasText("账本管理"))
        button("账本管理").performClick()
        dialogText(ledgerName).performScrollTo().assertIsDisplayed()
    }

    @LargeFontRemaining
    @Test fun longCategoriesCanBeAddedDisabledAndRestored() {
        ready()
        openProfileSetting("记账类别")
        dialogText("类别设置").assertIsDisplayed()
        assertFits("支出", under = isDialog())
        assertFits("收入", under = isDialog())
        assertFits("＋ 添加类别", under = isDialog())
        button("支出").performClick()
        waitForText(categoryName)
        dialogText(categoryName).performScrollTo().assertIsDisplayed()
        assertFits(categoryName, under = isDialog())
        capture("category-list")
        cd("停用类别 $categoryName").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("恢复类别 $categoryName").fetchSemanticsNodes().isNotEmpty() }
        dialogText("已停用类别").performScrollTo().assertIsDisplayed()
        cd("恢复类别 $categoryName").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("停用类别 $categoryName").fetchSemanticsNodes().isNotEmpty() }
        button("收入").performClick()
        waitForText("工资")
        dialogText("工资").performScrollTo().assertIsDisplayed()

        val added = "家庭聚会餐饮交通与节日旅行支出分类"
        button("支出").performClick()
        button("＋ 添加类别").assertIsDisplayed().performClick()
        replaceField(compose.onNode(hasSetTextAction() and hasText("类别名称")), added)
        dialogText("选择图标").performScrollTo().assertIsDisplayed()
        waitForText("☕")
        button("☕").performScrollTo().performClick()
        capture("category-add")
        button("保存").assertIsDisplayed().performClick()
        waitForText(added)
        dialogText(added).performScrollTo().assertIsDisplayed()
        assertFits(added, under = isDialog())
        val categories = runBlocking { database.categoryDao().getManagedForLedger(ledger, TransactionType.EXPENSE) }
        assertTrue(categories.single { it.id == categoryId }.isEnabled)
        assertEquals("☕", categories.single { it.name == added }.iconKey)
    }

    @LargeFontRemaining
    @Test fun themeAndDefaultTypeCanBeSelectedSavedAndCancelled() {
        ready()
        val settings = SharedPreferencesSettingsRepository(context)
        val originalTheme = settings.themeColor()
        val originalType = settings.defaultTransactionType()
        val otherType = if (originalType == TransactionType.EXPENSE) TransactionType.INCOME else TransactionType.EXPENSE
        val selectedLabel = if (otherType == TransactionType.INCOME) "收入" else "支出"
        val originalLabel = if (originalType == TransactionType.INCOME) "收入" else "支出"
        try {
            openProfileSetting("个性装扮")
            val theme = cd("主题色 薰衣草紫")
            theme.performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            assertEquals(0xFFD9CCFAL, settings.themeColor())
            capture("theme-picker")
            val picker = isDialog() and hasAnyDescendant(hasContentDescription("主题色 薰衣草紫"))
            compose.onNode(hasText("完成") and hasClickAction() and hasAnyAncestor(picker)).assertIsDisplayed().performClick()
            clickSetting("默认记账类型")
            cd("默认类型 $selectedLabel").assertIsDisplayed().performClick().assertIsSelected()
            button("取消").performClick()
            assertEquals(originalType, settings.defaultTransactionType())
            clickSetting("默认记账类型")
            cd("默认类型 $originalLabel").assertIsSelected()
            cd("默认类型 $selectedLabel").performClick().assertIsSelected()
            capture("default-type")
            button("保存").assertIsDisplayed().performClick()
            assertEquals(otherType, settings.defaultTransactionType())
            clickSetting("默认记账类型")
            cd("默认类型 $selectedLabel").assertIsSelected()
            button("取消").performClick()
            clickSetting("个性装扮")
            theme.performScrollTo().assertIsSelected()
        } finally {
            settings.setThemeColor(originalTheme)
            settings.setDefaultTransactionType(originalType)
        }
    }

    @LargeFontRemaining
    @Test fun longTransactionDetailsCanBeEditedAndDeletionCanBeCancelled() {
        ready()
        val details = cd("首页明细列表")
        details.performScrollToNode(hasContentDescription("账单 $longBillId"))
        cd("账单 $longBillId").performScrollTo().performTouchInput { longClick() }
        button("查看明细").assertIsDisplayed().performClick()
        waitForText(amount)
        dialogText(categoryName).assertIsDisplayed()
        assertFits(categoryName, under = isDialog())
        dialogText(amount).performScrollTo().assertIsDisplayed()
        assertFits(amount, maxLines = 1, under = isDialog())
        dialogText(billNote).performScrollTo().assertIsDisplayed()
        assertFits(billNote, under = isDialog())
        capture("transaction-detail")
        cd("编辑账单").assertIsDisplayed().performClick()
        waitForDescription("记账金额")
        cd("记账金额").assert(hasText("12345678901234.56"))
        button("⌫").performScrollTo().performClick()
        button("7").performScrollTo().performClick()
        cd("记账金额").assert(hasText("12345678901234.57"))
        val amountRegion = hasContentDescription("记账金额")
        val horizontalRange = SemanticsProperties.HorizontalScrollAxisRange
        val amountScroll = SemanticsMatcher.keyIsDefined(horizontalRange) and (amountRegion or hasAnyAncestor(amountRegion))
        compose.onNode(amountScroll, useUnmergedTree = true).assert(SemanticsMatcher("The full amount fits without horizontal scrolling") {
            it.config[horizontalRange].maxValue() == 0f
        })
        val dateKey = "选择记账日期"
        val dateLabel = if (date.dayOfMonth == 1) "今天" else date.withDayOfMonth(1).format(DateTimeFormatter.ofPattern("MM/dd"))
        cd(dateKey).performScrollTo().assertIsDisplayed()
        assertFits(dateLabel, maxLines = 1, under = hasContentDescription(dateKey))
        capture("transaction-edit")
        cd("保存账单").performScrollTo().assertIsEnabled().performClick()
        val modified = "¥12345678901234.57"
        waitForText(modified)
        dialogText(modified).performScrollTo().assertIsDisplayed()
        val saved = requireNotNull(runBlocking { database.transactionDao().getOne(ledger, longBillId) })
        assertEquals(amountInFen + 1, saved.amountInFen)
        assertEquals(billNote, saved.note)
        assertEquals(categoryId, saved.categoryId)

        cd("删除账单").assertIsDisplayed().performClick()
        val warning = "确定删除这笔支出 $modified？删除后无法恢复。"
        dialogText(warning).assertIsDisplayed()
        assertFits(warning, under = isDialog())
        capture("transaction-delete")
        button("取消").assertIsDisplayed().performClick()
        assertNotNull(runBlocking { database.transactionDao().getOne(ledger, longBillId) })
        cd("删除账单").assertIsDisplayed().performClick()
        cd("确认删除账单").assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("返回明细").fetchSemanticsNodes().isEmpty() }
        assertNull(runBlocking { database.transactionDao().getOne(ledger, longBillId) })
        details.assertIsDisplayed()
    }

    @LargeFontRemaining
    @Test fun annualAndMonthlyReportListsKeepAmountsAndNavigationReadable() {
        ready()
        cd("首页明细列表").performScrollToNode(hasText("账单") and hasClickAction())
        button("账单").performScrollTo().performClick()
        val yearDesc = "查看${reportMonth.year}年各月账单"
        val monthDesc = "查看${reportMonth.year}年${reportMonth.monthValue}月账单"
        val earlierMonthDesc = "查看${reportMonth.year}年${reportMonth.minusMonths(2).monthValue}月账单"
        waitForDescription(yearDesc)
        assertFits("年账单", under = isDialog())
        assertFits("月账单", under = isDialog())
        assertFits("完成", under = isDialog())
        assertReportAmount(yearDesc, amount)
        capture("annual-bills")
        cd(yearDesc).performScrollTo().assertIsDisplayed().performClick()
        waitForDescription(monthDesc)
        assertReportAmount(earlierMonthDesc, "¥50.00")
        assertReportAmount(monthDesc, amount)
        capture("monthly-bills")
        cd(monthDesc).performScrollTo().assertIsDisplayed().performClick()
        val report = cd("单月报告列表")
        waitForDescription("单月报告列表")
        report.assertIsDisplayed()
        val memo = "跨年家庭旅行住宿及交通支出"
        report.performScrollToNode(hasText(memo))
        dialogText(memo).performScrollTo().assertIsDisplayed()
        button("返回月账单").assertIsDisplayed().performClick()
        cd(monthDesc).performScrollTo().assertIsDisplayed()
        button("完成").assertIsDisplayed().performClick()
        cd("首页明细列表").assertIsDisplayed()
    }

    private fun assertReportAmount(rowDescription: String, value: String) {
        val row = hasContentDescription(rowDescription)
        compose.onAllNodes(hasText(value) and hasAnyAncestor(row), useUnmergedTree = true)[0]
            .performScrollTo().assertIsDisplayed()
        assertFits(value, maxLines = 1, under = row)
    }

    private fun openProfileSetting(label: String) {
        cd("我的").performClick()
        cd("我的列表").performScrollToNode(hasText("设置"))
        button("设置").performClick()
        clickSetting(label)
    }

    private fun clickSetting(label: String) {
        cd("设置列表").performScrollToNode(hasText(label))
        button(label).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun ready() {
        assumeTrue(profile != null)
        val expectedOrientation = if (profile == "landscape") Configuration.ORIENTATION_LANDSCAPE
            else Configuration.ORIENTATION_PORTRAIT
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        if (compose.activity.resources.configuration.orientation != expectedOrientation) lockProfileRotation()
        compose.waitUntil(15_000) { compose.activity.resources.configuration.orientation == expectedOrientation }
        val configuration = compose.activity.resources.configuration
        assertEquals(2f, configuration.fontScale, 0.01f)
        assertEquals(expectedOrientation, configuration.orientation)
        waitForText(ledgerName)
    }

    private fun lockProfileRotation() {
        val rotation = if (profile == "landscape") android.app.UiAutomation.ROTATION_FREEZE_90
            else android.app.UiAutomation.ROTATION_FREEZE_0
        check(instrumentation.uiAutomation.setRotation(rotation))
    }

    private fun cd(label: String) = compose.onNodeWithContentDescription(label)
    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
    private fun text(label: String) = compose.onNodeWithText(label)
    private fun dialogText(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(isDialog()), useUnmergedTree = true)
    private fun waitForText(label: String) =
        compose.waitUntil(20_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    private fun waitForDescription(label: String) =
        compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }

    private fun assertFits(label: String, maxLines: Int = Int.MAX_VALUE, under: SemanticsMatcher? = null) {
        val matcher = hasText(label)
        val nodes = compose.onAllNodes(
            if (under != null) matcher and hasAnyAncestor(under) else matcher,
            useUnmergedTree = true
        )
        val visible = nodes.fetchSemanticsNodes().indices.map { nodes[it] }.filter { it.isDisplayed() }
        assertTrue("Text is not visible: $label", visible.isNotEmpty())
        for (node in visible) {
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val metrics = layouts.map { layout ->
                "${layout.size}/${layout.multiParagraph.width}x${layout.multiParagraph.height}/${layout.lineCount} lines"
            }
            assertTrue("Text is clipped: $label ($metrics)", layouts.isNotEmpty() && layouts.none { layout ->
                layout.multiParagraph.height - layout.size.height > 1f ||
                    layout.multiParagraph.didExceedMaxLines ||
                    layout.lineCount > maxLines ||
                    (0 until layout.lineCount).any { line ->
                        // The paragraph itself can be wider than the drawn line.
                        layout.getLineRight(line) - layout.getLineLeft(line) - layout.size.width > 1f ||
                            layout.isLineEllipsized(line)
                    }
            })
        }
    }

    private fun capture(name: String) {
        val label = InstrumentationRegistry.getArguments().getString("largeFontCapture") ?: return
        require(label.matches(Regex("[a-zA-Z0-9_-]+")))
        compose.waitForIdle()
        instrumentation.uiAutomation.waitForIdle(300, 5_000)
        // The emulator compositor can still be drawing the previous frame after Compose is idle.
        SystemClock.sleep(350)
        val folder = File(context.filesDir, "large-font/$label").apply { mkdirs() }
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
