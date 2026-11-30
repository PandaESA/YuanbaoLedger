package com.yuanbao.ledger

import android.content.Context
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ThemePageAudit

/** Repeatable page inventory; PNGs survive test-APK removal in the shared Pictures folder. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PageVisualAuditTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var database: AppDatabase
    private var ledger = 0L
    private var previousLedger: Long? = null
    private var catering = 0L
    private var cash = 0L
    private var oldDefault = TransactionType.EXPENSE
    private var oldTheme = 0L
    private val month = YearMonth.now()
    private val auditThemeName get() = InstrumentationRegistry.getArguments().getString("auditThemeName")
    private val auditThemeColor get() = InstrumentationRegistry.getArguments().getString("auditThemeColor")?.toLong(16)
    private var largeFixture = false
    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) = runBlocking {
            largeFixture = description.methodName == "longNamesAndLargeAmountsRemainReadable"
            database = AppDatabase.builder(context, "yuanbao-ledger.db").build()
            RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
            previousLedger = database.ledgerDao().getSelected()?.id
            val settings = SharedPreferencesSettingsRepository(context)
            oldDefault = settings.defaultTransactionType(); oldTheme = settings.themeColor()
            settings.setDefaultTransactionType(TransactionType.EXPENSE)
            if (auditThemeColor == null) settings.setThemeColor(0xFFFFD83D)
            else assertEquals("Saved theme after restarting the app", auditThemeColor, oldTheme)
            database.withTransaction {
                database.ledgerDao().clearSelection()
                ledger = database.ledgerDao().insert(LedgerEntity(name = "视觉验收账本", isSelected = true))
                val categories = database.categoryDao().getGlobalForType(TransactionType.EXPENSE)
                val names = listOf("餐饮", "通讯", "购物", "交通", "医疗", "饮料")
                val amounts = listOf(8000L, 9900L, 12887L, 3600L, 10000L, 20000L)
                catering = categories.first { it.name == "餐饮" }.id
                names.zip(amounts).forEachIndexed { index, (name, amount) ->
                    database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = categories.first { it.name == name }.id,
                        type = TransactionType.EXPENSE, amountInFen = amount, note = if (name == "购物") "这是一条较长的账单备注，用来检查换行和金额是否重叠" else "${name}日常消费", occurredAt = maxOf(LocalDate.now().minusDays((index % 2).toLong()), month.atDay(1))))
                }
                val income = database.categoryDao().getGlobalForType(TransactionType.INCOME).first().id
                database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = income, type = TransactionType.INCOME, amountInFen = 120000, note = "本月工资", occurredAt = month.atDay(1)))
                database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = income, type = TransactionType.INCOME, amountInFen = 19500, note = "额外收入", occurredAt = maxOf(LocalDate.now().minusDays(1), month.atDay(1))))
                database.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "日常生活中的超长自定义分类名称", type = TransactionType.EXPENSE, iconKey = "★", sortOrder = 200, isCustom = true))
                database.budgetDao().upsert(BudgetEntity("$ledger-$month", ledger, month.toString(), amountInFen = 120000))
                database.budgetDao().upsert(BudgetEntity("$ledger-${month.year}-annual", ledger, "${month.year}-annual", amountInFen = 1440000))
                database.budgetDao().upsert(BudgetEntity("$ledger-category", ledger, month.toString(), catering, 50000))
                cash = database.assetDao().insert(AssetEntity(ledgerId = ledger, name = "旅行现金", kind = AssetKind.ASSET, balanceInFen = 10000, accountType = AccountType.CASH))
                database.assetDao().insert(AssetEntity(ledgerId = ledger, name = "已重命名信用账户", kind = AssetKind.LIABILITY, balanceInFen = 25000, accountType = AccountType.CREDIT_CARD))
                database.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = ledger, capturedAt = System.currentTimeMillis(), totalAssetsInFen = 10000, totalLiabilitiesInFen = 25000))
            }
            if (largeFixture) {
                val amount = 1234567890123456L
                database.withTransaction {
                    database.openHelper.writableDatabase.execSQL("UPDATE ledgers SET name = ? WHERE id = ?", arrayOf("用于长名称验收的家庭旅行与日常生活共同账本", ledger))
                    val category = database.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "生活与旅行支出的超长分类名称", type = TransactionType.EXPENSE, iconKey = "★", sortOrder = 201, isCustom = true))
                    database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = category, type = TransactionType.EXPENSE, amountInFen = amount, note = "超大金额与长分类共同出现时，金额和文字均应能完整读取", occurredAt = LocalDate.now()))
                    database.openHelper.writableDatabase.execSQL("UPDATE assets SET name = ?, balanceInFen = ? WHERE id = ?", arrayOf("用于长期家庭共同规划的旅行备用现金账户", 2345678901234567L, cash))
                    database.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = ledger, capturedAt = System.currentTimeMillis(), totalAssetsInFen = 2345678901234567L, totalLiabilitiesInFen = 25000))
                    database.budgetDao().upsert(BudgetEntity("$ledger-$month", ledger, month.toString(), amountInFen = 3456789012345678L))
                }
            }
        }
        override fun finished(description: Description) {
            try { runBlocking { database.withTransaction {
                database.openHelper.writableDatabase.execSQL("DELETE FROM memo_history WHERE ledgerId = ?", arrayOf(ledger))
                database.openHelper.writableDatabase.execSQL("DELETE FROM ledgers WHERE id = ?", arrayOf(ledger))
                previousLedger?.let { database.openHelper.writableDatabase.execSQL("UPDATE ledgers SET isSelected = 1 WHERE id = ?", arrayOf(it)) }
            } } } finally {
                SharedPreferencesSettingsRepository(context).apply { setDefaultTransactionType(oldDefault); setThemeColor(oldTheme) }
                database.close()
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    private fun ready() {
        val getter = compose.activity.javaClass.methods.firstOrNull { it.name == "isStartupComplete" && it.parameterCount == 0 }
        compose.waitUntil(20_000) { getter?.invoke(compose.activity) != false }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(if (largeFixture) "用于长名称验收的家庭旅行与日常生活共同账本" else "视觉验收账本", substring = false).fetchSemanticsNodes().isNotEmpty() }
        auditThemeColor?.let { color ->
            val header = cd("切换账本").assertIsDisplayed().captureToImage().toPixelMap()
            assertEquals("Restored theme rendered in the header", color.toInt(), header[0, 0].toArgb())
            assertSelectedBottomTab("明细")
            assertRenderedTextContrast("明细")
        }
    }
    private fun tap(text: String, substring: Boolean = false) {
        val matcher = hasText(text, substring = substring) and hasClickAction()
        if (compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
            // Short windows may not compose a later LazyColumn item until it is scrolled into view.
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(matcher)
        }
        compose.waitForIdle()
        val nodes = compose.onAllNodes(matcher)
        val count = nodes.fetchSemanticsNodes().size
        assertTrue("Clickable text missing: $text", count > 0)
        clickVisible(nodes[count - 1])
    }
    private fun clickVisible(node: SemanticsNodeInteraction) {
        var parent = node.fetchSemanticsNode().parent
        var scrollable = false
        while (parent != null) { scrollable = scrollable || parent.config.contains(SemanticsActions.ScrollBy); parent = parent.parent }
        if (scrollable) node.performScrollTo()
        node.assertIsDisplayed().performClick()
    }
    private fun cd(description: String) = compose.onNodeWithContentDescription(description)
    private fun clickCd(description: String) = clickVisible(cd(description))
    private fun assertSelectedBottomTab(label: String) {
        if (auditThemeColor == null) return
        listOf("明细", "图表", "发现", "我的").forEach { tab ->
            if (tab == label) cd(tab).assertIsSelected() else cd(tab).assertIsNotSelected()
        }
    }
    private fun waitForCd(description: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }
    private fun waitForText(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
    private fun tapWhenEnabled(text: String) {
        val matcher = hasText(text) and hasClickAction() and isEnabled()
        compose.waitUntil(20_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        clickVisible(compose.onNode(matcher))
    }
    private fun assertRenderedTextContrast(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        val pixels = node.captureToImage().toPixelMap()
        val background = pixels[0, 0]
        assertTrue("Rendered text must contrast with its background: $text",
            (0 until pixels.height).any { y -> (0 until pixels.width).any { x ->
                pixels[x, y].contrastAgainst(background) >= 4.5f
            } })
    }
    private fun closeSettings() {
        tap("完成")
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("设置列表").fetchSemanticsNodes().isEmpty() }
    }
    private fun assertAmountFits(value: String) {
        val nodes = compose.onAllNodesWithText(value, substring = false, useUnmergedTree = true)
        assertTrue("Amount missing: $value", nodes.fetchSemanticsNodes().isNotEmpty())
        for (index in nodes.fetchSemanticsNodes().indices) {
            val layouts = mutableListOf<TextLayoutResult>()
            nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("Amount is clipped: $value", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
    }
    private fun back() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent 4").use { descriptor ->
            java.io.FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
        }
        compose.waitForIdle(); SystemClock.sleep(250)
    }
    private fun capture(name: String) {
        compose.waitForIdle(); SystemClock.sleep(400); compose.waitForIdle()
        val label = InstrumentationRegistry.getArguments().getString("auditLabel") ?: "default"
        VisualScreenshot.capture(context, label, name)
    }

    @ThemePageAudit
    @Test fun homeDiscoverAndSettingsShowRealLedgerData() {
        ready(); capture("01-home")
        compose.onNodeWithText("视觉验收账本", substring = false).assertIsDisplayed()
        if (auditThemeColor != null) assertRenderedTextContrast("这是一条较长的账单备注，用来检查换行和金额是否重叠")
        clickCd("发现")
        assertSelectedBottomTab("发现")
        compose.waitUntil(20_000) { compose.onAllNodes(hasContentDescription("发现账单") and hasText("¥1395.00")).fetchSemanticsNodes().isNotEmpty() }
        cd("发现账单").assert(hasText("¥1395.00") and hasText("¥643.87") and hasText("¥751.13"))
        cd("发现列表").performScrollToNode(hasContentDescription("发现预算"))
        cd("发现预算").assert(hasText("¥556.13") and hasText("46%"))
        capture("02-discover")
        cd("发现列表").performScrollToIndex(0)
        clickCd("发现账单"); waitForCd("单月报告列表")
        capture("03-discover-month-report"); tap("返回发现")
        cd("发现列表").performScrollToNode(hasContentDescription("发现预算")); capture("02a-discover-budget"); clickCd("发现预算")
        capture("04-month-budget"); back()
        cd("发现列表").performScrollToNode(hasContentDescription("发现资产")); capture("02b-discover-assets"); clickCd("发现资产")
        cd("资产页面列表").performScrollToNode(hasContentDescription("账户分组 CASH")); cd("账户分组 CASH").assertIsDisplayed(); capture("05-asset-types")
        cd("资产页面列表").performScrollToNode(hasText("已重命名信用账户", substring = false))
        compose.onNodeWithText("已重命名信用账户", substring = false).performScrollTo().assertIsDisplayed(); cd("账户分组 CREDIT_CARD").assertExists(); capture("05a-credit-card")
        clickCd("资产页面 图表"); capture("06-asset-graph")
        cd("资产页面列表").performScrollToNode(hasContentDescription("分类占比图")); cd("分类占比图").performScrollTo(); capture("06a-asset-distribution")
        clickCd("资产指标 净资产"); cd("资产页面列表").performScrollToNode(hasText("资产负债率", substring = false))
        compose.onNodeWithText("250.0%", substring = false).assertIsDisplayed(); capture("07-net-worth"); back(); back()
        clickCd("我的"); assertSelectedBottomTab("我的")
        val profile = hasAnyAncestor(hasContentDescription("我的列表"))
        val billCount = hasText("8") and profile
        compose.waitUntil(20_000) { compose.onAllNodes(billCount).fetchSemanticsNodes().isNotEmpty() }
        capture("08-profile")
        compose.onNode(hasText("记账总笔数") and profile).assertIsDisplayed(); compose.onNode(billCount).assertIsDisplayed()
        tap("设置"); capture("09-settings")
        tap("默认记账类型"); capture("10-default-type"); clickCd("默认类型 收入"); tap("保存"); closeSettings()
        clickCd("记账"); cd("记账类别列表").assertIsDisplayed(); tap("支出"); tap("取消")
        tap("设置"); tap("默认记账类型"); cd("默认类型 收入").assertIsSelected(); tap("取消")
        tap("个性装扮")
        if (auditThemeName != null) {
            cd("主题色 $auditThemeName").performScrollTo().assertIsDisplayed().assertIsSelected()
            capture("11-theme"); back()
        } else {
            capture("11-theme"); clickCd("主题色 蓝色"); capture("12-blue-theme"); tap("完成")
            tap("默认记账类型"); capture("12a-blue-default-type"); tap("取消"); closeSettings()
            clickCd("记账"); cd("记账类别列表").assertIsDisplayed(); tap("支出"); tap("餐饮"); capture("12b-blue-record"); tap("取消")
            tap("设置"); tap("个性装扮"); clickCd("主题色 元宝黄"); back()
        }
        cd("设置列表").performScrollToNode(hasText("数据导出", substring = false)); tap("数据导出"); SystemClock.sleep(800); capture("13-csv-picker"); back()
        compose.onNodeWithText("自动备份", substring = false).assertDoesNotExist()
        compose.onNodeWithText("OneDrive", substring = false).assertDoesNotExist()
        back()
        tap("账本管理"); capture("15-ledger-list"); tap("添加账本"); capture("16-ledger-form"); tap("返回"); back()
    }

    @ThemePageAudit
    @Test fun referencePagesRemainReachable() {
        ready(); clickCd("选择年月"); capture("17-month-picker"); tap("取消")
        tap("账单"); waitForCd("查看${month.year}年各月账单"); capture("18-year-bills")
        clickCd("查看${month.year}年各月账单"); waitForCd("查看${month.year}年${month.monthValue}月账单"); capture("19-month-bills")
        clickCd("查看${month.year}年${month.monthValue}月账单"); waitForCd("单月报告列表"); capture("20-month-report")
        listOf("支出类别", "支出排行", "支出趋势", "月支出对比", "月收入对比").forEachIndexed { index, text ->
            cd("单月报告列表").performScrollToNode(hasText(text, substring = false)); capture("20${'a' + index}-report-section")
        }
        cd("单月报告列表").performScrollToNode(hasText("记账成就", substring = false)); capture("21-report-achievements")
        if (auditThemeColor != null) {
            cd("单月报告列表").performScrollToNode(hasText("分享报告") and hasClickAction())
            compose.onNodeWithText("分享报告").performScrollTo().assertIsEnabled()
            assertRenderedTextContrast("分享报告")
            capture("21a-report-actions")
        }
        tap("返回月账单"); back()
        tap("预算"); waitForCd("切换预算周期"); clickCd("切换预算周期"); capture("22-annual-budget")
        clickCd("切换预算周期"); tapWhenEnabled("＋ 添加分类预算"); capture("23-category-budget"); back(); back()
        clickCd("图表"); assertSelectedBottomTab("图表"); capture("24-chart-month"); tap("分类占比"); cd("收支图表列表").performScrollToNode(hasContentDescription("分类占比图")); capture("25-chart-pie")
        cd("收支图表列表").performScrollToNode(hasContentDescription("查看分类账单 $catering")); clickCd("查看分类账单 $catering"); capture("26-category-detail"); tap("返回图表")
        cd("收支图表列表").performScrollToIndex(0); clickCd("图表周期 年"); capture("27-chart-year")
        clickCd("图表周期 周"); capture("28-chart-week"); clickCd("图表周期 月"); clickCd("切换图表收支类型"); capture("28a-chart-type-options"); tap("收入"); capture("29-chart-income")
        clickCd("记账"); tap("支出"); waitForText("餐饮"); capture("30-record-expense"); tap("收入"); waitForText("工资"); capture("31-record-income"); tap("支出"); waitForText("餐饮")
        cd("记账类别设置").performScrollTo(); clickCd("记账类别设置"); compose.onNodeWithText("类别设置", substring = false).assertIsDisplayed(); capture("31a-record-category-settings"); clickCd("返回")
        val recordCategories = hasContentDescription("记账类别列表")
        val meal = hasText("餐饮") and hasClickAction() and hasAnyAncestor(recordCategories)
        cd("记账类别列表").performScrollToNode(hasText("餐饮"))
        compose.onNode(meal).assertIsDisplayed().performClick()
        listOf("1", "2", ".", "3", "4").forEach { tap(it) }; capture("32-record-input")
        tap("点击填写备注"); compose.onNodeWithText("填写备注（选填）", substring = false).performTextInput("视觉验收备注")
        SystemClock.sleep(1_000)
        capture("33-memo"); clickCd("保存备注"); clickCd("选择记账日期"); capture("34-date-picker"); back(); tap("取消")
        clickCd("我的"); tap("设置"); tap("记账类别"); waitForText("餐饮"); capture("35-category-expense"); tap("收入"); waitForText("工资"); capture("36-category-income"); tap("支出"); tap("＋ 添加类别"); capture("37-category-form")
        if (auditThemeColor != null) {
            compose.onNode(hasText("类别名称") and hasSetTextAction()).performClick()
            capture("37a-category-focus")
            closeSoftKeyboard()
        }
        back(); back(); back()
        clickCd("明细"); tap("资产管家"); cd("资产页面列表").performScrollToNode(hasText("添加资产", substring = false)); tap("添加资产"); capture("38-account-choices")
        clickCd("选择账户类型 储蓄卡"); capture("39-account-form"); back()
        cd("资产页面列表").performScrollToNode(hasContentDescription("编辑账户 $cash")); clickCd("编辑账户 $cash"); capture("40-account-edit"); clickCd("修改账户类型"); capture("41-account-types"); back(); back()
        clickCd("资产页面 图表"); capture("42-assets"); clickCd("资产指标 负债"); capture("43-liabilities"); clickCd("资产指标 净资产"); capture("44-net-assets")
        clickCd("资产周期 月"); capture("45-asset-month"); clickCd("资产周期 周"); capture("46-asset-week")
    }

    @Test fun allBudgetInputsRejectPrecisionLossAndOverflow() {
        ready(); tap("预算")
        fun reject(field: String, value: String) {
            compose.onNode(hasText(field, substring = false) and hasSetTextAction()).performScrollTo().performTextClearance()
            compose.onNode(hasText(field, substring = false) and hasSetTextAction()).performTextInput(value)
            back(); tap("保存")
            compose.onNodeWithText("最多两位小数", substring = true).performScrollTo().assertIsDisplayed()
        }
        tap("编辑"); reject("月总预算", "1.234"); tap("取消")
        clickCd("切换预算周期"); tap("编辑"); reject("年总预算", "92233720368547758.08"); tap("取消")
        tap("＋ 添加分类预算"); reject("分类预算", "1e2"); back()
        clickCd("切换预算周期"); tap("＋ 添加分类预算"); reject("分类预算", "1.234")
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM budgets WHERE ledgerId = $ledger").use { it.moveToFirst(); assertEquals(3, it.getInt(0)) }
        database.openHelper.readableDatabase.query("SELECT amountInFen FROM budgets WHERE id = '$ledger-$month'").use { it.moveToFirst(); assertEquals(120000L, it.getLong(0)) }
        database.openHelper.readableDatabase.query("SELECT amountInFen FROM budgets WHERE id = '$ledger-${month.year}-annual'").use { it.moveToFirst(); assertEquals(1440000L, it.getLong(0)) }
    }

    @ThemePageAudit
    @Test fun transactionActionsAndImportRemainReachableInAuditTheme() {
        assumeTrue(auditThemeColor != null)
        ready()
        val target = hasText("这是一条较长的账单备注，用来检查换行和金额是否重叠") and hasClickAction()
        cd("首页明细列表").performScrollToNode(target)
        compose.onNode(target).performTouchInput { longClick() }
        capture("47-transaction-menu")
        tap("查看明细"); waitForCd("编辑账单"); capture("48-transaction-detail")
        clickCd("编辑账单"); waitForCd("记账金额"); capture("49-transaction-edit"); tap("取消")
        clickCd("删除账单"); capture("50-transaction-delete"); tap("取消"); clickCd("返回明细")
        clickCd("我的"); tap("设置")
        cd("设置列表").performScrollToNode(hasText("导入 CSV") and hasClickAction()); tap("导入 CSV")
        waitForCd("CSV 导入内容"); capture("51-csv-import")
        cd("CSV 导入内容").performScrollToNode(hasText("目标账本")); capture("52-csv-target")
        captureImportPreviews()
        clickCd("返回设置"); clickCd("返回我的")
        tap("账本管理")
        val selected = hasText("视觉验收账本") and hasClickAction() and hasAnyAncestor(isDialog())
        val selectedLedger = compose.onNode(selected).performScrollTo().assertIsSelected()
        selectedLedger.performTouchInput { longClick() }; capture("53-ledger-actions")
        tap("修改"); capture("54-ledger-edit"); back()
        compose.onNode(selected).performScrollTo().performTouchInput { longClick() }
        tap("删除"); capture("55-ledger-delete"); tap("取消")
    }

    private fun captureImportPreviews() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val token = InstrumentationRegistry.getArguments().getString("auditCsvToken") ?: return
        val automation = instrumentation.uiAutomation
        val originalFlags = automation.serviceInfo.flags
        val picker = NativeDocumentPicker(automation)
        val list = cd("CSV 导入内容")
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            tapWhenEnabled("选择 CSV 文件")
            picker.openImport("00-lf-$token-bills.csv")
            waitForText("文件预览"); capture("56-csv-preview")
            list.performScrollToNode(hasText("类别映射")); capture("57-csv-mapping")
            list.performScrollToNode(hasText("重新选择文件") and hasClickAction()); tapWhenEnabled("重新选择文件")
            picker.openImport("00-lf-$token-backup.csv")
            compose.waitUntil(20_000) {
                compose.onAllNodesWithText("来源账本 ·", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            capture("58-backup-preview")
            list.performScrollToNode(hasText("目标账本已有资产数据")); capture("59-backup-replacement")
            clickCd("确认替换资产账户与历史"); cd("确认替换资产账户与历史").assertIsOn()
            compose.onNodeWithText("确认导入").assertIsEnabled()
            capture("59a-backup-checked")
            list.performScrollToNode(hasText("查看导入规范")); compose.onNodeWithText("查看导入规范").performScrollTo()
            assertRenderedTextContrast("查看导入规范")
        } finally {
            picker.cancel()
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    @ThemePageAudit
    @Test fun longNamesAndLargeAmountsRemainReadable() {
        ready()
        capture("s01-home-large")
        cd("首页明细列表").performScrollToNode(hasText("超大金额与长分类共同出现时，金额和文字均应能完整读取", substring = false)); capture("s02-home-long-note")
        clickCd("发现"); capture("s03-discover-large")
        cd("发现列表").performScrollToNode(hasContentDescription("发现预算")); capture("s04-discover-budget-large")
        clickCd("发现预算"); tap("编辑")
        compose.onNode(hasSetTextAction() and hasText("月总预算", substring = false)).performScrollTo().assertIsDisplayed().assertTextContains("34567890123456.78")
        capture("s04a-budget-large-edit"); tap("保存")
        compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction() and hasText("月总预算", substring = false)).fetchSemanticsNodes().isEmpty() }; back()
        database.openHelper.readableDatabase.query("SELECT amountInFen FROM budgets WHERE id = '$ledger-$month'").use { it.moveToFirst(); assertEquals(3456789012345678L, it.getLong(0)) }
        cd("发现列表").performScrollToNode(hasContentDescription("发现资产")); clickCd("发现资产"); capture("s05-account-large")
        cd("资产页面列表").performScrollToNode(hasContentDescription("编辑账户 $cash")); capture("s06-account-long-name")
        assertAmountFits("¥23456789012345.67"); clickCd("编辑账户 $cash")
        compose.onNode(hasSetTextAction() and hasText("金额", substring = false)).assertTextContains("23456789012345.67"); capture("s06a-account-large-edit"); clickCd("返回")
        waitForCd("资产页面 图表"); clickCd("资产页面 图表"); capture("s07-asset-graph-large"); clickCd("资产指标 净资产")
        cd("资产页面列表").performScrollToNode(hasText("资产负债率", substring = false)); capture("s08-net-worth-large"); back(); back()
        clickCd("图表"); capture("s09-chart-large"); tap("分类占比"); cd("收支图表列表").performScrollToNode(hasContentDescription("分类占比图")); capture("s10-chart-legend-large")
        clickCd("明细"); cd("首页明细列表").performScrollToNode(hasText("账单", substring = false) and hasClickAction()); tap("账单"); capture("s11-year-bills-large")
        waitForCd("查看${month.year}年各月账单"); clickCd("查看${month.year}年各月账单"); waitForCd("查看${month.year}年${month.monthValue}月账单"); capture("s12-month-bills-large"); clickCd("查看${month.year}年${month.monthValue}月账单"); waitForCd("单月报告列表")
        listOf("支出类别", "支出趋势", "月支出对比").forEachIndexed { index, text -> cd("单月报告列表").performScrollToNode(hasText(text, substring = false)); capture("s1${index + 3}-report-large") }
        val fullMonthAmount = "月支出对比图 ${month.year}年${month.monthValue}月 完整金额"
        cd("单月报告列表").performScrollToNode(hasContentDescription(fullMonthAmount)); cd(fullMonthAmount).performScrollTo().assertIsDisplayed()
        assertAmountFits("¥12345678901878.43"); capture("s16-report-full-amount")
    }
}
