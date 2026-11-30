package com.yuanbao.ledger

import android.app.Application
import android.os.SystemClock.elapsedRealtimeNanos
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.*
import com.yuanbao.ledger.domain.*
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BudgetReadPerformanceTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val month = YearMonth.now()
    private val currentMonth = Period(month)
    private val currentYear = Period(month, annual = true)
    private val previousMonth = Period(month.minusMonths(1))
    private val previousYear = Period(month.minusYears(1), annual = true)
    private val dialog = hasAnyAncestor(isDialog())

    @Test fun compareBudgetReads() = runBlocking {
        val name = "budget-performance-${UUID.randomUUID()}.db"
        val reads = ConcurrentLinkedQueue<Read>()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setQueryCallback(RoomDatabase.QueryCallback { sql, args ->
                if (sql.startsWith("SELECT")) reads.add(Read(sql.trim().replace(Regex("\\s+"), " "), args.toList()))
            }, Executor(Runnable::run)).build()
        val data = JSONObject()
        try {
            val a = seed(db, "预算夹具甲", "CNY")
            val b = seed(db, "预算夹具乙", "JPY")
            val probe = Probe(db)
            val expectedByPeriod = listOf(currentMonth, currentYear).associateWith { probe.baseline(a.id, it).value }
            val samples = JSONArray()
            for (round in 0..6) {
                val periods = if (round % 2 == 0) listOf(currentMonth, currentYear) else listOf(currentYear, currentMonth)
                for (period in periods) {
                    val expected = expectedByPeriod.getValue(period)
                    val methods = if (round % 2 == 0) listOf(false, true) else listOf(true, false)
                    for (production in methods) {
                        val result = if (production) probe.production(a.id, period) else probe.baseline(a.id, period)
                        assertEquals(expected, result.value)
                        if (round > 0) samples.put(result.json(period, production).put("round", round))
                    }
                }
            }
            val checks = JSONArray()
            for (fixture in listOf(a, b)) {
                for (period in listOf(currentMonth, currentYear, previousMonth, previousYear)) {
                    val expected = probe.baseline(fixture.id, period).value
                    assertEquals(expected, probe.production(fixture.id, period).value)
                    checks.put(JSONObject().put("currency", fixture.currency).put("period", period.key)
                        .put("budgetSet", expected.total.amountInFen != null)
                        .put("spentFen", expected.total.spentInFen).put("categoryCount", expected.categories.size))
                }
            }
            val monthly = probe.production(a.id, currentMonth).value
            val annual = probe.production(a.id, currentYear).value
            assertTrue(monthly.total.spentInFen > checkNotNull(monthly.total.amountInFen))
            assertTrue(annual.total.spentInFen < checkNotNull(annual.total.amountInFen))
            assertNull(probe.production(a.id, previousMonth).value.total.amountInFen)
            assertTrue(probe.production(a.id, previousMonth).value.total.spentInFen > 0)
            assertEquals(2, monthly.categories.count { it.name == "同名预算" })
            assertEquals(2, monthly.categories.filter { it.name == "同名预算" }.map { it.spentInFen }.toSet().size)
            assertEquals(0L, monthly.categories.single { it.categoryId == a.categories[2] }.spentInFen)
            assertFalse(monthly.categories.any { it.categoryId == a.categories[3] })
            assertTrue(monthly.total.spentInFen > monthly.categories.sumOf { it.spentInFen })
            val yen = probe.production(b.id, currentMonth).value
            assertEquals(23L, checkNotNull(yen.total.amountInFen) % 100L)
            assertEquals(23L, yen.categories.first().amountInFen % 100L)
            assertTrue(ledgerCurrency("JPY").format(checkNotNull(yen.total.amountInFen)).endsWith(".23"))

            val flows = capturePeriodReads(probe, a, reads)
            val beforeOther = probe.production(b.id, currentYear).value
            val beforePrevious = probe.production(a.id, previousYear).value
            val (moved, deleted) = moveAndDelete(db, probe, a)
            val lost = moved.amountInFen + deleted.amountInFen
            assertEquals(monthly.total.spentInFen - lost, probe.production(a.id, currentMonth).value.total.spentInFen)
            assertEquals(annual.total.spentInFen - lost, probe.production(a.id, currentYear).value.total.spentInFen)
            assertEquals(beforePrevious.total.spentInFen + moved.amountInFen + 17,
                probe.production(a.id, previousYear).value.total.spentInFen)
            assertEquals(beforeOther, probe.production(b.id, currentYear).value)
            for (period in listOf(currentMonth, currentYear, previousYear)) {
                assertEquals(probe.baseline(a.id, period).value, probe.production(a.id, period).value)
            }
            val args = arrayOf(a.id, currentYear.start.toString(), currentYear.end.toString())
            val plan = withContext(Dispatchers.IO) {
                db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $BUDGET_EXPENSE_TOTALS_SQL", args).use { cursor ->
                    JSONArray().also { result -> while (cursor.moveToNext()) result.put(cursor.getString(3)) }
                }
            }
            data.put("backendSamples", samples).put("checks", checks).put("periodQueries", flows).put("queryPlan", plan)
                .put("crossYearEditAndDeleteVerified", true).put("unsetAndOverspentVerified", true)
        } finally {
            db.close()
            check(context.deleteDatabase(name))
        }
        write("budget-overview-backend.json", data.put("isolatedFixtureRemoved", true))
    }

    private suspend fun capturePeriodReads(probe: Probe, fixture: Fixture, reads: ConcurrentLinkedQueue<Read>): JSONArray =
        JSONArray(listOf(currentMonth, currentYear).map { period ->
            reads.clear()
            probe.production(fixture.id, period)
            val query = reads.single { "FROM transactions" in it.sql }
            assertTrue("GROUP BY categoryId" in query.sql)
            assertEquals(listOf(fixture.id, period.start.toString(), period.end.toString()), query.args)
            JSONObject().put("period", period.key).put("sql", query.sql)
                .put("args", JSONArray(listOf("预算夹具甲", period.start.toString(), period.end.toString())))
        })

    @Test fun measureProductionBudgetNavigation() {
        val db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
        val fixtures = mutableListOf<Long>()
        var original: Long? = null
        var before: String? = null
        var activity: ActivityScenario<MainActivity>? = null
        val result = JSONObject()
        try {
            val (a, b) = runBlocking {
                ledgers.ensureDefaultLedger()
                original = checkNotNull(db.ledgerDao().getSelected()).id
                before = db.businessFingerprint()
                val token = "预算性能-" + UUID.randomUUID().toString().take(8)
                val first = seed(db, "$token-A", "CNY").also { fixtures += it.id }
                val second = seed(db, "$token-B", "JPY").also { fixtures += it.id }
                check(ledgers.selectLedger(first.id))
                first to second
            }
            val probe = Probe(db)
            val expected = runBlocking {
                listOf(currentMonth, currentYear, previousMonth, previousYear).associateWith { probe.baseline(a.id, it).value }
            }
            val yen = runBlocking { probe.baseline(b.id, currentMonth).value }
            activity = ActivityScenario.launch(MainActivity::class.java)
            lateinit var launched: MainActivity
            activity.onActivity { launched = it }
            ui.waitUntil(30_000) { launched.isStartupComplete }
            ui.waitUntil(15_000) { ui.onNodeWithText(a.name, substring = false).isDisplayed() }
            val samples = JSONArray()
            for (round in 0..6) {
                fun measure(label: String, period: Period, click: SemanticsNodeInteraction) {
                    val start = elapsedRealtimeNanos()
                    click.performClick()
                    val observed = awaitBudget(start, period, expected.getValue(period), a.currency)
                    if (round > 0) samples.put(observed.put("round", round).put("action", label))
                }
                measure("openMonth", currentMonth, ui.onNodeWithText("预算", substring = false))
                measure("switchToYear", currentYear, ui.onNodeWithContentDescription("切换预算周期"))
                measure("previousYear", previousYear, ui.onNodeWithContentDescription("上一个预算周期"))
                measure("returnToYear", currentYear, ui.onNodeWithContentDescription("下一个预算周期"))
                measure("returnToMonthMode", currentMonth, ui.onNodeWithContentDescription("切换预算周期"))
                measure("previousMonth", previousMonth, ui.onNodeWithContentDescription("上一个预算周期"))
                measure("returnToMonth", currentMonth, ui.onNodeWithContentDescription("下一个预算周期"))
                ui.onNodeWithContentDescription("返回", substring = false).performClick()
            }
            val edited = runBlocking {
                moveAndDelete(db, probe, a)
                listOf(currentMonth, currentYear, previousYear).associateWith { probe.baseline(a.id, it).value }
            }
            ui.onNodeWithText("发现", substring = false).performClick()
            val discoverList = ui.onNodeWithContentDescription("发现列表")
            val discoverBudget = hasContentDescription("发现预算")
            discoverList.performScrollToNode(discoverBudget)
            val current = edited.getValue(currentMonth)
            val money = ledgerCurrency(a.currency)
            val overspend = current.total.spentInFen - checkNotNull(current.total.amountInFen)
            ui.waitUntil(15_000) {
                ui.onAllNodes(discoverBudget and hasText("超出预算") and hasText(money.format(overspend)) and
                    hasText(money.format(current.total.spentInFen))).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNode(discoverBudget).performClick()
            awaitBudget(elapsedRealtimeNanos(), currentMonth, current, a.currency)
            ui.onNodeWithContentDescription("切换预算周期").performClick()
            awaitBudget(elapsedRealtimeNanos(), currentYear, edited.getValue(currentYear), a.currency)
            ui.onNodeWithContentDescription("上一个预算周期").performClick()
            awaitBudget(elapsedRealtimeNanos(), previousYear, edited.getValue(previousYear), a.currency)
            ui.onNodeWithContentDescription("下一个预算周期").performClick()
            awaitBudget(elapsedRealtimeNanos(), currentYear, edited.getValue(currentYear), a.currency)
            ui.onNodeWithContentDescription("返回", substring = false).performClick()
            ui.onNodeWithText("明细", substring = false).performClick()

            ui.onNodeWithContentDescription("切换账本", substring = false).performClick()
            ui.waitUntil(10_000) { ui.onNodeWithText(b.name, substring = false).isDisplayed() }
            ui.onNodeWithText(b.name, substring = false).performScrollTo().performClick()
            ui.waitUntil(10_000) { ui.onAllNodesWithText("添加账本", substring = false).fetchSemanticsNodes().isEmpty() }
            ui.onNodeWithText("预算", substring = false).performClick()
            awaitBudget(elapsedRealtimeNanos(), currentMonth, yen, b.currency)
            val legacyCategory = yen.categories.first()
            val currency = ledgerCurrency(b.currency)
            ui.onNode(dialog and hasText("${currency.format(legacyCategory.spentInFen)} / ${currency.format(legacyCategory.amountInFen)}",
                substring = false)).performScrollTo().assertIsDisplayed()
            result.put("uiSamples", samples).put("yenLedgerAndCategoryVerified", true)
                .put("discoverAndBudgetAfterEditAndDeleteVerified", true)
        } finally {
            try {
                activity?.close()
                runBlocking {
                    original?.let { check(ledgers.selectLedger(it)) }
                    fixtures.forEach { ledgers.deleteLedger(it) }
                    val after = db.businessFingerprint()
                    result.put("businessTablesPreserved", before == after)
                    result.put("originalSelectionRestored", original == db.ledgerDao().getSelected()?.id)
                    assertEquals(before, after)
                    assertTrue(result.getBoolean("originalSelectionRestored"))
                }
            } finally {
                db.close()
            }
        }
        write("budget-overview-navigation.json", result)
    }

    private suspend fun moveAndDelete(db: AppDatabase, probe: Probe, fixture: Fixture): Pair<TransactionDetail, TransactionDetail> {
        val records = probe.transactions.observeTransactions(fixture.id, currentMonth.start, currentMonth.end).first()
            .filter { it.categoryId == fixture.categories.first() }
        val moved = records[255]
        val deleted = records[256]
        db.withTransaction {
            probe.transactions.updateTransaction(moved.id, TransactionInput(fixture.id, moved.categoryId, moved.type,
                moved.amountInFen + 17, moved.note, previousYear.start))
            probe.transactions.deleteTransaction(fixture.id, deleted.id)
        }
        return moved to deleted
    }

    private fun awaitBudget(start: Long, period: Period, expected: Snapshot, currency: String): JSONObject {
        val money = ledgerCurrency(currency)
        val total = expected.total.amountInFen
        val figures = setOf(money.format(expected.total.spentInFen), total?.let(money::format) ?: "—",
            total?.let { money.format(it - expected.total.spentInFen) } ?: "未设置")
        val categoryFigures = expected.categories.map { "${money.format(it.spentInFen)} / ${money.format(it.amountInFen)}" }
        fun present(text: String) =
            ui.onAllNodes(dialog and hasText(text, substring = false)).fetchSemanticsNodes().isNotEmpty()
        var opened: Double? = null
        var totalReady: Double? = null
        var categoriesReady: Double? = null
        ui.waitUntil(15_000) {
            if (present(period.caption) && present(if (period.annual) "年预算  ▾" else "月预算  ▾")) {
                if (opened == null) opened = msSince(start)
                if (totalReady == null && figures.all(::present)) totalReady = msSince(start)
                if (categoriesReady == null && categoryFigures.all(::present)) categoriesReady = msSince(start)
            }
            totalReady != null && categoriesReady != null
        }
        return JSONObject().put("period", period.key).put("shellMs", opened)
            .put("amountsMs", totalReady).put("categoryMs", categoriesReady)
            .put("readyMs", maxOf(checkNotNull(totalReady), checkNotNull(categoriesReady)))
    }

    private suspend fun seed(db: AppDatabase, name: String, currency: String): Fixture = db.withTransaction {
        val ledger = db.ledgerDao().insert(LedgerEntity(name = name, currencyCode = currency))
        val ids = listOf("同名预算", "同名预算", "无支出预算", "停用预算类别", "无额度支出", "收入夹具").mapIndexed { i, label ->
            db.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = label,
                type = if (i == 5) TransactionType.INCOME else TransactionType.EXPENSE,
                iconKey = "餐", sortOrder = i, isCustom = true, isEnabled = i != 3))
        }
        val other = if (month.monthValue == 1) month.plusMonths(1) else month.minusMonths(1)
        db.openHelper.writableDatabase.compileStatement("""INSERT INTO transactions
            (ledgerId,categoryId,type,amountInFen,note,occurredAt,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,0)""").use { insert ->
            for (i in 1..11_200) {
                val selected = when {
                    i <= 7_600 -> month
                    i <= 10_000 -> other
                    month.monthValue == 1 && i % 2 == 0 -> previousMonth.month
                    else -> month.minusYears(1)
                }
                val day = if (i <= 6_400) selected.atDay(1) else selected.atDay(1 + i % selected.lengthOfMonth())
                val category = when {
                    i % 5 == 0 -> 5
                    i % 11 == 0 -> 4
                    i % 11 == 1 -> 3
                    i % 3 == 0 -> 1
                    else -> 0
                }
                val amount = if (currency == "JPY") (90L + i % 89) * 100 + if (i % 31 == 0) 23 else 0
                else 1_000L + i % 89
                insert.bindLong(1, ledger)
                insert.bindLong(2, ids[category])
                insert.bindString(3, (if (category == 5) TransactionType.INCOME else TransactionType.EXPENSE).name)
                insert.bindLong(4, amount)
                insert.bindString(5, "$name-$i,\"预算备注\"\n" + "预算".repeat(64))
                insert.bindString(6, day.toString())
                insert.bindLong(7, if (i <= 6_400) 1 else i.toLong())
                insert.executeInsert()
            }
        }
        val legacy = if (currency == "JPY") 23L else 0L
        for ((period, total) in listOf(currentMonth to 500_000L, currentYear to 200_000_000L,
            previousMonth to null, previousYear to 180_000_000L)) {
            total?.let {
                db.budgetDao().upsert(BudgetEntity("$ledger-${period.key}", ledger, period.key, amountInFen = it + legacy))
            }
            for (index in 0..3) {
                db.budgetDao().upsert(BudgetEntity("$ledger-${period.key}-$index", ledger, period.key, ids[index],
                    amountInFen = (index + 1) * 25_000L + if (index == 0) legacy else 0L))
            }
        }
        Fixture(ledger, name, currency, ids)
    }

    private fun write(name: String, data: JSONObject) = context.filesDir.resolve(name).writeText(data.toString(2))
    private fun msSince(start: Long) = (elapsedRealtimeNanos() - start) / 1_000_000.0

    private data class Fixture(val id: Long, val name: String, val currency: String, val categories: List<Long>)
    private data class Snapshot(val total: BudgetState, val categories: List<CategoryBudget>)
    private data class Read(val sql: String, val args: List<Any?>)
    private data class Period(val month: YearMonth, val annual: Boolean = false) {
        val year get() = Year.of(month.year)
        val start: LocalDate get() = if (annual) year.atDay(1) else month.atDay(1)
        val end: LocalDate get() = if (annual) year.atMonth(12).atEndOfMonth() else month.atEndOfMonth()
        val key get() = if (annual) "$year-annual" else month.toString()
        val caption get() = if (annual) "${month.year}年" else month.format(DateTimeFormatter.ofPattern("yyyy年MM月"))
    }

    private data class Run(val value: Snapshot, val totalMs: Double, val categoriesMs: Double, val rows: Int) {
        fun json(period: Period, production: Boolean) = JSONObject()
            .put("scope", if (period.annual) "year" else "month")
            .put("method", if (production) "production" else "baseline")
            .put("amountsMs", totalMs).put("categoryMs", categoriesMs).put("readyMs", maxOf(totalMs, categoriesMs))
            .put("detailRows", rows)
    }

    private inner class Probe(private val db: AppDatabase) {
        val transactions = RoomTransactionRepository(db, db.transactionDao())
        val categories = RoomCategoryRepository(db, db.categoryDao())
        val budgets = RoomBudgetRepository(db)
        private val detail = RoomDetailRepository(db)

        private suspend fun limit(id: Long, period: Period) = if (period.annual)
            budgets.observeAnnualBudget(id, period.year).first() else budgets.observeMonthlyBudget(id, period.month).first()

        private suspend fun limits(id: Long, period: Period) = if (period.annual)
            budgets.observeAnnualCategoryBudgets(id, period.year).first() else budgets.observeCategoryBudgets(id, period.month).first()

        private suspend fun rows(id: Long, period: Period) = transactions.observeTransactions(id, period.start, period.end).first()

        suspend fun baseline(id: Long, period: Period): Run = coroutineScope {
            val started = elapsedRealtimeNanos()
            val total = async {
                val limit = limit(id, period)
                val records = if (period.annual) rows(id, period) else emptyList()
                val used = if (period.annual) withContext(Dispatchers.Main.immediate) {
                    records.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }
                } else detail.observeSummary(id, period.month).first().expenseInFen
                Triple(BudgetState(limit, used), msSince(started), records.size)
            }
            val category = async {
                val limits = limits(id, period)
                val available = categories.observeCategories(id, TransactionType.EXPENSE).first()
                val records = rows(id, period)
                val used = withContext(Dispatchers.Main.immediate) { calculateCategoryBudgets(limits, available, records) }
                Triple(used, msSince(started), records.size)
            }
            val (summary, amountsMs, totalRows) = total.await()
            val (categoryBudgets, categoryMs, categoryRows) = category.await()
            Run(Snapshot(summary, categoryBudgets), amountsMs, categoryMs, totalRows + categoryRows)
        }

        suspend fun production(id: Long, period: Period): Run {
            val started = elapsedRealtimeNanos()
            val overview = budgets.observeOverview(id, period.month, period.annual).first()
            val ready = msSince(started)
            return Run(Snapshot(overview.total, overview.categoryBudgets), ready, ready, 0)
        }
    }
}
