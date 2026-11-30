package com.yuanbao.ledger

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.*
import com.yuanbao.ledger.domain.*
import com.yuanbao.ledger.ui.LedgerViewModel
import com.yuanbao.ledger.ui.MonthlyReportExportViewModel
import com.yuanbao.ledger.ui.MonthlyReportImage
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class BillReportLayersTest {
    @get:Rule val ui = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val store = ViewModelStore()
    private val reads = ConcurrentLinkedQueue<Read>()
    private lateinit var db: AppDatabase
    private lateinit var ledgers: RoomLedgerRepository
    private lateinit var model: LedgerViewModel
    private lateinit var export: MonthlyReportExportViewModel
    private lateinit var reports: RoomBillReportRepository
    private lateinit var first: Ledger
    private lateinit var second: Ledger
    private val january = YearMonth.of(2026, 1)

    @Before fun prepare() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setQueryCallback(RoomDatabase.QueryCallback { sql, args ->
                if (sql.startsWith("SELECT") && sql.contains("FROM transactions")) {
                    reads += Read(sql, args.toList())
                }
            }, Executor(Runnable::run)).build()
        ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
        reports = RoomBillReportRepository(db)
        runBlocking {
            db.withTransaction {
                val firstId = db.ledgerDao().insert(LedgerEntity(name = "本地账本", isSelected = true))
                val secondId = db.ledgerDao().insert(LedgerEntity(name = "美元账本", currencyCode = "USD"))
                val income = insertCategory(firstId, TransactionType.INCOME)
                val food = insertCategory(firstId, TransactionType.EXPENSE)
                val anotherFood = insertCategory(firstId, TransactionType.EXPENSE)
                val otherIncome = insertCategory(secondId, TransactionType.INCOME)
                val otherExpense = insertCategory(secondId, TransactionType.EXPENSE)
                insertBill(firstId, income, TransactionType.INCOME, "2026-01-02", 10_000)
                insertBill(firstId, food, TransactionType.EXPENSE, "2026-01-01", 2_000)
                insertBill(firstId, income, TransactionType.INCOME, "2025-12-31", 2_500)
                insertBill(firstId, anotherFood, TransactionType.EXPENSE, "2025-12-30", 9_000)
                insertBill(firstId, food, TransactionType.EXPENSE, "2025-10-02", 1_999)
                insertBill(firstId, food, TransactionType.EXPENSE, "2025-07-23", 3_000)
                insertBill(secondId, otherIncome, TransactionType.INCOME, "2026-01-02", 789)
                insertBill(secondId, otherExpense, TransactionType.EXPENSE, "2026-01-01", 500)
                first = Ledger(firstId, "本地账本", "", 0, "CNY", true)
                second = Ledger(secondId, "美元账本", "", 0, "USD", false)
            }
        }
        ui.runOnIdle {
            model = LedgerViewModel(ledgers, RoomCategoryRepository(db, db.categoryDao()),
                RoomTransactionRepository(db, db.transactionDao()), RoomBudgetRepository(db),
                RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao()),
                SharedPreferencesSettingsRepository(context), reports, RoomDetailRepository(db), RoomChartRepository(db))
            export = MonthlyReportExportViewModel(context, SavedStateHandle())
            store.put("report-test", model)
            store.put("export-test", export)
        }
    }

    @After fun cleanUp() {
        ui.runOnIdle { store.clear() }
        if (::db.isInitialized) db.close()
    }

    @Test fun annualMonthListAndDetailReadOnlyTheirOwnLayerAndLedger() {
        ui.setContent { MaterialTheme { BillReportDialog(model, export, onDismiss = {}) } }
        val years = "查看2026年各月账单"
        val januaryRow = "查看2026年1月账单"
        assertMoney(years, first, 10_000, 2_000)
        assertReads(first, "year totals")

        reads.clear()
        select(second)
        assertMoney(years, second, 789, 500)
        assertReads(second, "year totals")

        reads.clear()
        ui.onNodeWithContentDescription(years).performClick()
        assertMoney(januaryRow, second, 789, 500)
        assertReads(second, "month totals")
        assertReadBounds("month totals", "2026-01-01", "2026-12-31")

        reads.clear()
        select(first)
        assertMoney(januaryRow, first, 10_000, 2_000)
        assertReads(first, "month totals")
        ui.onNodeWithText(ledgerCurrency("USD").format(789), substring = false).assertDoesNotExist()

        reads.clear()
        ui.onNodeWithContentDescription(januaryRow).performClick()
        monthReportReady(first)
        assertReads(first, "page", "month totals", "category totals", "current categories", "expense days", "top expenses", "days")
        assertReadBounds("page", "2026-01-01", "2026-01-31")
        assertReadBounds("month totals", "2025-08-01", "2026-01-31")
        assertReadBounds("category totals", "2025-12-01", "2025-12-31")

        reads.clear()
        select(second)
        monthReportReady(second)
        assertReads(second, "page", "month totals", "category totals", "current categories", "expense days", "top expenses", "days")
        ui.onNodeWithText(first.name, substring = false).assertDoesNotExist()
    }

    @Test fun directMonthlyEntryReadsTheNewMonthWhenCrossingAYearBoundary() {
        ui.setContent { MaterialTheme { BillReportDialog(model, export, onDismiss = {}, initialMonth = january) } }
        monthReportReady(first)
        assertReads(first, "page", "month totals", "category totals", "current categories", "expense days", "top expenses", "days")
        reads.clear()
        ui.onNodeWithContentDescription("上一个月账单").performClick()
        monthReportReady(first)
        ui.onNodeWithText("2025年12月", substring = false).assertIsDisplayed()
        val expenseInReport = hasAnyAncestor(hasContentDescription("单月报告列表")) and hasText("¥90.00", substring = false)
        assertTrue(ui.onAllNodes(expenseInReport).fetchSemanticsNodes().isNotEmpty())
        assertReads(first, "page", "month totals", "category totals", "current categories", "expense days", "top expenses", "days")
        assertReadBounds("page", "2025-12-01", "2025-12-31")
        assertReadBounds("category totals", "2025-11-01", "2025-11-30")
        ui.onNodeWithText("返回发现", substring = false).assertIsDisplayed()
    }

    @Test fun monthlyAggregatesAndPngMatchTheFullRowsIncludingCrossYearChanges() = runBlocking {
        val asOf = january.atDay(2)
        val transactions = RoomTransactionRepository(db, db.transactionDao())
        val all = transactions.getAllTransactions(first.id)
        val expected = reportSnapshotFromRows(january, first.name, first.currencyCode,
            all.filter { YearMonth.from(it.occurredAt) == january }, all, ReportAchievements(4, 6, 6), asOf)
        val actual = reports.observeMonthWindow(first, january, asOf, MutableStateFlow(0..0)).first()
        assertEquals(expected.rows, actual.rows)
        assertEquals(expected.toSummary(), actual.summary.copy(monthTotals = expected.monthTotals))
        TransactionType.entries.forEach { assertEquals(expected.comparison(it), actual.summary.comparison(it)) }
        assertEquals(expected.rows.filter { it.type == TransactionType.EXPENSE }.sortedByDescending { it.amountInFen }.take(3),
            actual.topExpenses)
        assertEquals(-6_500L, actual.summary.previousBalanceInFen)
        assertEquals(2, actual.summary.categoryChanges.map { it.categoryId }.toSet().size)
        assertArrayEquals(png(expected), ByteArrayOutputStream().also { MonthlyReportImage.write(actual.summary, it) }.toByteArray())
    }

    @Test fun pagingRefreshesSummaryAndWindowTogetherAfterMovingAndDeletingRows() = runBlocking {
        val (category, ids) = seedDenseJanuary()
        val pages = MutableStateFlow(1..1)
        val windows = reports.observeMonthWindow(first, january, january.atEndOfMonth(), pages).produceIn(this)
        val transactions = RoomTransactionRepository(db, db.transactionDao())
        try {
            val original = withTimeout(10_000) { windows.receive() }
            assertEquals(532, original.totalBills)
            assertEquals(256, original.firstIndex)
            assertEquals(ids.subList(256, 512), original.rows.map { it.id })
            assertTrue(reads.any { "OFFSET" in it.sql })
            assertTrue(reads.any { "t.id >" in it.sql })
            val moved = ids[255]
            val deleted = ids[256]
            db.withTransaction {
                transactions.updateTransaction(moved,
                    TransactionInput(first.id, category, TransactionType.EXPENSE, 777, "跨页移动", january.atDay(1)))
                transactions.deleteTransaction(first.id, deleted)
            }
            val updated = withTimeout(10_000) { windows.receive() }
            val rows = transactions.getAllTransactions(first.id).filter { YearMonth.from(it.occurredAt) == january }
            assertEquals(531, updated.totalBills)
            assertEquals(rows.subList(256, 512), updated.rows)
            assertEquals(reportExpenseStatistics(rows, january), updated.summary.statistics)
            pages.value = 2..2
            val tail = withTimeout(10_000) { windows.receive() }
            assertEquals(512, tail.firstIndex)
            assertEquals(rows.drop(512), tail.rows)
            assertEquals(updated.summary, tail.summary)
            assertTrue(tail.rows.any { it.id == moved })
            assertTrue(tail.rows.none { it.id == deleted })
            assertTrue(reads.any { "t.createdAt ASC, t.id DESC" in it.sql })
        } finally {
            windows.cancel()
        }
    }

    @Test fun homeRefreshesDayTotalsAndSecondPageAfterCrossMonthEditAndDelete() = runBlocking {
        val (category, ids) = seedDenseJanuary()
        val service = RoomDetailRepository(db)
        val pages = MutableStateFlow(0..0)
        val windows = service.observeWindow(first.id, january, pages).produceIn(this)
        val transactions = RoomTransactionRepository(db, db.transactionDao())
        try {
            val initial = withTimeout(10_000) { windows.receive() }
            assertEquals(ids.take(256), initial.page.rows.map { it.id })
            assertEquals(532, initial.summary.billCount)
            assertEquals(55_000L, initial.summary.expenseInFen)
            assertEquals(530, initial.summary.days.first().billCount)
            pages.value = 1..1
            assertEquals(ids.subList(256, 512), withTimeout(10_000) { windows.receive() }.page.rows.map { it.id })
            db.withTransaction {
                transactions.updateTransaction(ids[255], TransactionInput(first.id, category, TransactionType.EXPENSE,
                    777, "转到上月", january.minusMonths(1).atEndOfMonth()))
                transactions.deleteTransaction(first.id, ids[256])
            }
            val updated = withTimeout(10_000) { windows.receive() }
            assertEquals(ids.subList(258, 514), updated.page.rows.map { it.id })
            assertEquals(530, updated.summary.billCount)
            assertEquals(54_800L, updated.summary.expenseInFen)
            assertEquals(528, updated.summary.days.first().billCount)
            val previous = service.observeSummary(first.id, january.minusMonths(1)).first()
            assertEquals(9_777L, previous.expenseInFen)
            assertEquals(1_289L, service.observeSummary(second.id, january).first().let { it.incomeInFen + it.expenseInFen })
        } finally {
            windows.cancel()
        }
    }

    @Test fun homeDayAndMonthAmountsKeepExactLongArithmetic() = runBlocking {
        val category = insertCategory(first.id, TransactionType.EXPENSE)
        val amount = Long.MAX_VALUE / 2 + 11
        repeat(2) { insertBill(first.id, category, TransactionType.EXPENSE, "2026-01-03", amount) }
        val summary = RoomDetailRepository(db).observeSummary(first.id, january).first()
        val expectedDay = listOf(amount, amount).sum()
        assertEquals(expectedDay, summary.days.first().expenseInFen)
        assertEquals(expectedDay + 2_000, summary.expenseInFen)
        assertEquals(10_000L, summary.incomeInFen)
    }

    @Test fun chartCategoryWindowRefreshesAfterCrossPeriodEditAndDelete() = runBlocking {
        val (category, ids) = seedDenseJanuary()
        val charts = RoomChartRepository(db)
        val scope = ChartScope(first.id, TransactionType.EXPENSE, TrendRange.MONTH, january.atDay(1), january.atEndOfMonth())
        val pages = MutableStateFlow(1..1)
        val windows = charts.observeCategory(scope, category, pages).produceIn(this)
        val transactions = RoomTransactionRepository(db, db.transactionDao())
        try {
            val overview = charts.readOverview(scope)
            assertEquals(55_000L, overview.totalInFen)
            assertEquals(2, overview.ranking.size)
            assertEquals(setOf("餐饮"), overview.ranking.map { it.name }.toSet())
            assertEquals(29, overview.trend.count { it.amountInFen == 0L })
            val initial = withTimeout(10_000) { windows.receive() }
            assertEquals(ids.subList(256, 512), initial.page.rows.map { it.id })
            assertEquals(53_000L, initial.totalInFen)
            db.withTransaction {
                transactions.updateTransaction(ids[255], TransactionInput(first.id, category, TransactionType.EXPENSE,
                    777, "转到上月", january.minusMonths(1).atEndOfMonth()))
                transactions.deleteTransaction(first.id, ids[256])
            }
            val revised = withTimeout(10_000) { windows.receive() }
            assertEquals(ids.subList(258, 514), revised.page.rows.map { it.id })
            assertEquals(528, revised.billCount)
            assertEquals(52_800L, revised.totalInFen)
            assertEquals(52_800L, revised.trend[2].amountInFen)
            assertEquals(54_800L, charts.readOverview(scope).totalInFen)
            pages.value = 2..2
            assertEquals(ids.drop(514), withTimeout(10_000) { windows.receive() }.page.rows.map { it.id })
            val previous = january.minusMonths(1)
            val moved = charts.readCategory(scope.copy(start = previous.atDay(1), end = previous.atEndOfMonth()), category, 0..0)
            assertEquals(ids[255], moved.page.rows.single().id)
            assertEquals(777L, moved.totalInFen)
            assertEquals(0, charts.readCategory(scope.copy(ledgerId = second.id), category, 0..0).billCount)
            assertEquals(0, charts.readCategory(scope.copy(type = TransactionType.INCOME), category, 0..0).billCount)
        } finally {
            windows.cancel()
        }
    }

    @Test fun monthListReturnAndSavedStateRestoreTheUnloadedTail() {
        runBlocking { seedDenseJanuary() }
        val restoration = StateRestorationTester(ui)
        restoration.setContent { MaterialTheme { BillReportDialog(model, export, onDismiss = {}) } }
        val yearRow = ui.onNodeWithContentDescription("查看2026年各月账单")
        val monthRow = ui.onNodeWithContentDescription("查看2026年1月账单")
        ui.waitUntil(10_000) { yearRow.isDisplayed() }
        yearRow.performClick()
        ui.waitUntil(10_000) { monthRow.isDisplayed() }
        monthRow.performClick()
        monthReportReady(first)
        val list = ui.onNodeWithContentDescription("单月报告列表")
        val tail = ui.onNodeWithText("密集账单 530", substring = true)
        tail.assertDoesNotExist()
        list.performScrollToIndex(10 + 529)
        ui.waitUntil(10_000) { tail.isDisplayed() }
        ui.onNodeWithText("返回月账单", substring = false).performClick()
        ui.waitUntil(10_000) { monthRow.isDisplayed() }
        monthRow.performClick()
        ui.waitUntil(10_000) { tail.isDisplayed() }
        restoration.emulateSavedInstanceStateRestore()
        ui.waitUntil(10_000) { tail.isDisplayed() }
    }

    private suspend fun seedDenseJanuary(): Pair<Long, List<Long>> = db.withTransaction {
        val category = insertCategory(first.id, TransactionType.EXPENSE)
        val ids = (1..530).map { index ->
            db.transactionDao().insert(TransactionEntity(ledgerId = first.id, categoryId = category,
                type = TransactionType.EXPENSE, amountInFen = 100,
                note = "密集账单 $index" + if (index > 510) "\n" + "需要跨多行显示的账单备注".repeat(30) else "",
                occurredAt = january.atDay(3), createdAt = 1))
        }
        category to ids
    }

    private fun png(report: MonthlyReportSnapshot) =
        ByteArrayOutputStream().also { MonthlyReportImage.write(report, it) }.toByteArray()

    private fun assertMoney(description: String, ledger: Ledger, income: Long, expense: Long) {
        val currency = ledgerCurrency(ledger.currencyCode)
        val target = hasContentDescription(description) and hasText(currency.format(income), substring = false) and
            hasText(currency.format(expense), substring = false)
        ui.waitUntil(10_000) { ui.onNode(target).isDisplayed() }
    }

    private fun monthReportReady(ledger: Ledger) {
        val report = hasAnyAncestor(hasContentDescription("单月报告列表")) and hasText(ledger.name, substring = false)
        ui.waitUntil(10_000) { ui.onNode(report).isDisplayed() }
    }

    private fun select(ledger: Ledger) = ui.runOnIdle { model.selectLedger(ledger.id) }

    private fun assertReads(ledger: Ledger, vararg names: String) {
        val captured = reads.toList()
        assertEquals(names.toSet(), captured.map { it.name }.toSet())
        assertTrue(captured.all { it.args.firstOrNull() == ledger.id })
    }

    private fun assertReadBounds(name: String, start: String, end: String) {
        val matches = reads.filter { it.name == name }
        assertTrue(matches.isNotEmpty())
        matches.forEach { assertEquals(listOf(start, end), it.args.drop(1).take(2)) }
    }

    private suspend fun insertCategory(ledger: Long, type: TransactionType): Long =
        db.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = if (type == TransactionType.INCOME) "工资" else "餐饮",
            type = type, iconKey = "", sortOrder = 0))

    private suspend fun insertBill(ledger: Long, category: Long, type: TransactionType, date: String, fen: Long) {
        db.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = category, type = type,
            amountInFen = fen, occurredAt = LocalDate.parse(date)))
    }

    private data class Read(val sql: String, val args: List<Any?>) {
        val name get() = when {
            " AS monthKey" in sql -> "month totals"
            " AS year" in sql -> "year totals"
            " AS transactionCount" in sql -> "days"
            " AS billCount" in sql -> "current categories"
            "GROUP BY t.categoryId" in sql -> "category totals"
            "GROUP BY occurredAt" in sql -> "expense days"
            "ORDER BY t.amountInFen" in sql -> "top expenses"
            "LIMIT ?" in sql -> "page"
            else -> "rows"
        }
    }
}
