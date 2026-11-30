package com.yuanbao.ledger

import android.app.Application
import android.os.SystemClock.elapsedRealtimeNanos
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.ChartOverview
import com.yuanbao.ledger.data.repository.ChartScope
import com.yuanbao.ledger.data.repository.RoomChartRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ChartReadPerformanceTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val month = YearMonth.now()
    private val week = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private val periods = listOf(
        Period(TrendRange.MONTH, month.atDay(1), month.atEndOfMonth(), "月"),
        Period(TrendRange.WEEK, week, week.plusDays(6), "周"),
        Period(TrendRange.YEAR, month.atDay(1).withDayOfYear(1), month.withMonth(12).atEndOfMonth(), "年")
    )
    private val categoryPageSize = 256
    private val chartList = hasContentDescription("收支图表列表")
    private val detailList = hasContentDescription("分类账单列表")

    @Test fun compareChartReads() = runBlocking {
        val databaseName = "chart-performance-${UUID.randomUUID()}.db"
        val db = AppDatabase.builder(context, databaseName).build()
        val data = JSONObject()
        try {
            val a = seed(db, "图表夹具甲", "CNY")
            val b = seed(db, "图表夹具乙", "JPY")
            val repo = RoomTransactionRepository(db, db.transactionDao())
            val charts = RoomChartRepository(db)
            val samples = JSONArray()
            for (round in 0..6) {
                val order = if (round % 2 == 0) periods else periods.reversed()
                for (period in order) {
                    val methods = if (round % 2 == 0) listOf(false, true) else listOf(true, false)
                    for (compact in methods) {
                        val result = measure(charts, repo, a, period, compact)
                        if (round > 0) samples.put(result.put("round", round))
                    }
                }
            }
            val checks = JSONArray()
            for (fixture in listOf(a, b)) {
                for (period in periods) {
                    for (type in TransactionType.entries) {
                        checks.put(verify(charts, repo, fixture, period, type))
                    }
                }
            }
            val currentWeek = periods.single { it.range == TrendRange.WEEK }
            val currentMonth = periods.single { it.range == TrendRange.MONTH }
            val original = full(repo, a, currentWeek).filter { it.type == TransactionType.EXPENSE && it.categoryId == a.categories.first() }
            val moved = original[categoryPageSize - 1]
            val deleted = original[categoryPageSize]
            val beforeOther = full(repo, b, currentMonth)
            val lastMonth = month.minusMonths(1)
            db.withTransaction {
                repo.updateTransaction(moved.id, TransactionInput(a.id, moved.categoryId, moved.type,
                    moved.amountInFen + 17, moved.note, lastMonth.atDay(1)))
                repo.deleteTransaction(a.id, deleted.id)
            }
            val revised = original.filter { it.id != moved.id && it.id != deleted.id }
            val after = charts.readCategory(currentWeek.scope(a, TransactionType.EXPENSE), moved.categoryId, 0..0)
            assertEquals(revised.take(categoryPageSize), after.page.rows)
            val previousMonth = Period(TrendRange.MONTH, lastMonth.atDay(1), lastMonth.atEndOfMonth(), "上月")
            assertTrue(full(repo, a, previousMonth).any { it.id == moved.id && it.amountInFen == moved.amountInFen + 17 })
            assertEquals(beforeOther, full(repo, b, currentMonth))
            verify(charts, repo, a, currentWeek, TransactionType.EXPENSE)
            verify(charts, repo, a, currentMonth, TransactionType.EXPENSE)
            verify(charts, repo, a, previousMonth, TransactionType.EXPENSE)
            data.put("backendSamples", samples).put("checks", checks)
                .put("crossMonthEditAndDeleteVerified", true).put("otherLedgerUnchanged", true)
        } finally {
            db.close()
            check(context.deleteDatabase(databaseName))
        }
        write("chart-read-backend.json", data.put("isolatedFixtureRemoved", true))
    }

    @Test fun measureProductionChartNavigation() {
        val db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
        val fixtureIds = mutableListOf<Long>()
        var original: Long? = null
        var before: String? = null
        var activity: ActivityScenario<MainActivity>? = null
        val result = JSONObject()
        try {
            val (a, b) = runBlocking {
                ledgers.ensureDefaultLedger()
                original = checkNotNull(db.ledgerDao().getSelected()).id
                before = db.businessFingerprint()
                val token = "图表性能-" + UUID.randomUUID().toString().take(8)
                val first = seed(db, "$token-A", "CNY").also { fixtureIds += it.id }
                val second = seed(db, "$token-B", "JPY").also { fixtureIds += it.id }
                check(ledgers.selectLedger(first.id))
                first to second
            }
            val repo = RoomTransactionRepository(db, db.transactionDao())
            val expected = runBlocking {
                periods.associateWith { expectation(repo, a, it, TransactionType.EXPENSE) }
            }
            val yen = runBlocking { expectation(repo, b, periods.first(), TransactionType.INCOME) }
            activity = ActivityScenario.launch(MainActivity::class.java)
            lateinit var launched: MainActivity
            activity.onActivity { launched = it }
            ui.waitUntil(30_000) { launched.isStartupComplete }
            val samples = JSONArray()
            for (round in 0..6) {
                val monthSample = elapsedRealtimeNanos()
                ui.onNodeWithContentDescription("图表", substring = false).performClick()
                val periodOrder = listOf(periods.first()) + if (round % 2 == 0) periods.drop(1) else periods.drop(1).reversed()
                for (period in periodOrder) {
                    val start = if (period.range == TrendRange.MONTH) monthSample else {
                        elapsedRealtimeNanos().also {
                            ui.onNodeWithContentDescription("图表周期 ${period.label}", substring = false).performClick()
                        }
                    }
                    val expectation = expected.getValue(period)
                    awaitChart(expectation)
                    val ready = msSince(start)
                    val category = measureCategory(expectation)
                    if (round > 0) samples.put(category.put("round", round).put("period", period.range.name).put("chartMs", ready))
                }
                ui.onNodeWithContentDescription("明细", substring = false).performClick()
            }
            ui.onNodeWithContentDescription("图表", substring = false).performClick()
            val monthly = expected.getValue(periods.first())
            awaitChart(monthly)
            val chart = ui.onNode(chartList)
            val category = hasContentDescription("查看分类账单 ${monthly.categoryId}")
            chart.performScrollToNode(category)
            ui.onNode(category).performClick()
            awaitCategory(monthly)
            ui.onNodeWithContentDescription("分类周期 周", substring = false).performClick()
            awaitCategory(expected.getValue(periods.single { it.range == TrendRange.WEEK }))
            ui.onNodeWithText("返回图表", substring = false).performClick()
            ui.onNodeWithContentDescription("明细", substring = false).performClick()
            ui.onNodeWithContentDescription("切换账本", substring = false).performClick()
            ui.waitUntil(10_000) { ui.onNodeWithText(b.name, substring = false).isDisplayed() }
            ui.onNodeWithText(b.name, substring = false).performScrollTo().performClick()
            ui.waitUntil(10_000) { ui.onAllNodesWithText("添加账本", substring = false).fetchSemanticsNodes().isEmpty() }
            ui.onNodeWithContentDescription("图表", substring = false).performClick()
            ui.onNodeWithContentDescription("切换图表收支类型").performClick()
            ui.onNode(hasText("收入", substring = false) and hasClickAction()).performClick()
            awaitChart(yen)
            measureCategory(yen)
            result.put("uiSamples", samples).put("ledgerAndIncomeSwitchVerified", true).put("categoryPeriodSwitchVerified", true)
        } finally {
            try {
                activity?.close()
                runBlocking {
                    original?.let { check(ledgers.selectLedger(it)) }
                    fixtureIds.forEach { ledgers.deleteLedger(it) }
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
        write("chart-read-navigation.json", result)
    }

    private suspend fun measure(charts: RoomChartRepository, repo: RoomTransactionRepository, fixture: Fixture, period: Period, compact: Boolean): JSONObject {
        val type = TransactionType.EXPENSE
        val scope = period.scope(fixture, type)
        val started = elapsedRealtimeNanos()
        val overview: ChartOverview
        val loaded: List<TransactionDetail>
        if (compact) {
            overview = charts.readOverview(scope)
            loaded = emptyList()
        } else {
            loaded = full(repo, fixture, period)
            overview = withContext(Dispatchers.Main.immediate) { summarize(loaded, period, type) }
        }
        val overviewMs = msSince(started)
        val category = requireNotNull(overview.ranking.first().categoryId)
        val drillStarted = elapsedRealtimeNanos()
        val (detailRows, categoryTrend, count) = if (compact) {
            val window = charts.readCategory(scope, category, 0..0)
            Triple(window.page.rows, window.trend, window.billCount)
        } else withContext(Dispatchers.Main.immediate) {
            val rows = loaded.filter { it.type == type && it.categoryId == category }.sortedByDescending { it.occurredAt }
            Triple(rows, buildTrendSeries(rows, period.range, period.month, week), rows.size)
        }
        val drillMs = msSince(drillStarted)
        val tailStarted = elapsedRealtimeNanos()
        val tail = if (compact) {
            val lastPage = (count - 1) / categoryPageSize
            charts.readCategory(scope, category, lastPage..lastPage).page.rows.last()
        } else detailRows.last()
        val tailMs = msSince(tailStarted)
        check(tail.categoryId == category)
        assertEquals(overview.ranking.first().amountInFen, categoryTrend.sumOf { it.amountInFen })
        return JSONObject().put("period", period.range.name).put("method", if (compact) "sql-paged" else "full")
            .put("chartMs", overviewMs).put("categoryMs", drillMs).put("tailMs", tailMs)
            .put("chartDetailRows", loaded.size).put("categoryDetailRows", detailRows.size)
    }

    private suspend fun verify(charts: RoomChartRepository, repo: RoomTransactionRepository, fixture: Fixture, period: Period, type: TransactionType): JSONObject {
        val rows = full(repo, fixture, period)
        val expected = summarize(rows, period, type)
        val scope = period.scope(fixture, type)
        assertEquals(expected, charts.readOverview(scope))
        for (rank in expected.ranking) {
            val category = requireNotNull(rank.categoryId)
            val categoryRows = rows.filter { it.type == type && it.categoryId == category }
            val trend = buildTrendSeries(categoryRows, period.range, period.month, week)
            for (offset in categoryRows.indices step categoryPageSize) {
                val page = offset / categoryPageSize
                val window = charts.readCategory(scope, category, page..page)
                assertEquals(categoryRows.size, window.billCount)
                assertEquals(trend, window.trend)
                assertEquals(offset, window.page.firstIndex)
                assertEquals(categoryRows.drop(offset).take(categoryPageSize), window.page.rows)
                assertEquals(rank.amountInFen, window.totalInFen)
            }
        }
        if (type == TransactionType.EXPENSE && period.label != "上月") {
            assertEquals(2, expected.ranking.size)
            assertEquals(1, expected.ranking.map { it.name }.toSet().size)
        }
        assertTrue("Fixture should exercise at least one empty bucket", expected.trend.any { it.amountInFen == 0L })
        return JSONObject().put("period", period.range.name).put("currency", fixture.currency).put("type", type.name)
            .put("rows", rows.size).put("categoryRows", rows.count { it.categoryId == expected.ranking.first().categoryId })
            .put("rankingGroups", expected.ranking.size).put("zeroBuckets", expected.trend.count { it.amountInFen == 0L })
            .put("fractionalStoredAmounts", rows.count { it.amountInFen % 100L != 0L })
    }

    private suspend fun expectation(repo: RoomTransactionRepository, fixture: Fixture, period: Period, type: TransactionType): Expected {
        val rows = full(repo, fixture, period)
        val chart = summarize(rows, period, type)
        val category = chart.ranking.first()
        val details = rows.filter { it.type == type && it.categoryId == category.categoryId }
        val money = ledgerCurrency(fixture.currency)
        val label = if (type == TransactionType.EXPENSE) "支出" else "收入"
        val count = ChronoUnit.DAYS.between(period.start, period.end) + 1
        return Expected(category.categoryId!!, "总$label：${money.format(chart.ranking.sumOf { it.amountInFen })}",
            "日均：${money.format(money.average(chart.ranking.sumOf { it.amountInFen }, count))}",
            "总$label ${money.format(category.amountInFen)}", details.size, details.first().note, details.last().note)
    }

    private fun awaitChart(expected: Expected) {
        val inside = hasAnyAncestor(chartList)
        ui.waitUntil(15_000) {
            ui.onNode(inside and hasText(expected.total, substring = false)).isDisplayed() &&
                ui.onNode(inside and hasText(expected.average, substring = false)).isDisplayed()
        }
    }

    private fun measureCategory(expected: Expected): JSONObject {
        val list = ui.onNode(chartList)
        val target = hasContentDescription("查看分类账单 ${expected.categoryId}")
        list.performScrollToNode(target)
        val start = elapsedRealtimeNanos()
        ui.onNode(target).performClick()
        awaitCategory(expected)
        val header = msSince(start)
        val inside = hasAnyAncestor(detailList)
        val details = ui.onNode(detailList)
        val headStarted = elapsedRealtimeNanos()
        details.performScrollToIndex(1)
        ui.waitUntil(15_000) { ui.onNode(inside and hasText(expected.first, substring = false)).isDisplayed() }
        val head = msSince(headStarted)
        val tailStarted = elapsedRealtimeNanos()
        details.performScrollToIndex(expected.count)
        ui.waitUntil(15_000) { ui.onNode(inside and hasText(expected.last, substring = false)).isDisplayed() }
        val tail = msSince(tailStarted)
        ui.onNodeWithText("返回图表", substring = false).performClick()
        list.performScrollToIndex(0)
        return JSONObject().put("categoryHeaderMs", header).put("firstRowMs", head).put("tailMs", tail).put("categoryRows", expected.count)
    }

    private fun awaitCategory(expected: Expected) {
        val inside = hasAnyAncestor(detailList)
        ui.waitUntil(15_000) {
            ui.onNode(inside and hasText(expected.categoryTotal, substring = false)).isDisplayed() &&
                ui.onAllNodes(inside and hasText("账单明细（${expected.count}笔）", substring = false)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private suspend fun full(repo: RoomTransactionRepository, fixture: Fixture, period: Period) =
        repo.observeTransactions(fixture.id, period.start, period.end).first()

    private fun summarize(rows: List<TransactionDetail>, period: Period, type: TransactionType) =
        ChartOverview(reportCategoryTotals(rows, type), buildTrendSeries(rows.filter { it.type == type }, period.range, period.month, week))

    private suspend fun seed(db: AppDatabase, name: String, currency: String): Fixture = db.withTransaction {
        val id = db.ledgerDao().insert(LedgerEntity(name = name, currencyCode = currency))
        val categories = (0..2).map { index ->
            db.categoryDao().insert(CategoryEntity(ledgerId = id, name = if (index == 2) "图表夹具收入" else "同名图表支出",
                type = if (index == 2) TransactionType.INCOME else TransactionType.EXPENSE,
                iconKey = listOf("餐", "行", "薪")[index], sortOrder = index, isCustom = true))
        }
        val denseDay = maxOf(week, month.atDay(1))
        val sparseDays = (1..month.lengthOfMonth()).map(month::atDay)
            .filter { it !in week..week.plusDays(6) && it.dayOfMonth % 4 == 1 }.ifEmpty { listOf(denseDay) }
        val otherMonths = (1..12).map(month::withMonth).filter { it != month && it.monthValue % 2 == 0 }
        db.openHelper.writableDatabase.compileStatement("""INSERT INTO transactions
            (ledgerId,categoryId,type,amountInFen,note,occurredAt,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,0)""").use { insert ->
            for (index in 1..10_000) {
                val type = if (index % 5 == 0) TransactionType.INCOME else TransactionType.EXPENSE
                val category = if (type == TransactionType.INCOME) 2 else if (index % 7 == 0) 1 else 0
                val date = when (index) {
                    in 1..6_400 -> denseDay
                    in 6_401..7_600 -> sparseDays[index % sparseDays.size]
                    else -> otherMonths[index % otherMonths.size].atDay(2 + index % 21)
                }
                val amount = if (currency == "JPY") (100L + index % 101) * 100 + if (index % 29 == 0) 23 else 0
                else 1_000L + index % 89
                insert.bindLong(1, id)
                insert.bindLong(2, categories[category])
                insert.bindString(3, type.name)
                insert.bindLong(4, amount)
                insert.bindString(5, "$name-第[$index]笔,\"备注\"\n" + "明细".repeat(72))
                insert.bindString(6, date.toString())
                insert.bindLong(7, if (index <= 6_400) 1 else index % 17L)
                insert.executeInsert()
            }
        }
        Fixture(id, name, currency, categories)
    }

    private fun write(filename: String, data: JSONObject) = context.filesDir.resolve(filename).writeText(data.toString(2))
    private fun msSince(start: Long) = (elapsedRealtimeNanos() - start) / 1_000_000.0

    private data class Fixture(val id: Long, val name: String, val currency: String, val categories: List<Long>)
    private data class Expected(val categoryId: Long, val total: String, val average: String, val categoryTotal: String,
                                val count: Int, val first: String, val last: String)
    private data class Period(val range: TrendRange, val start: LocalDate, val end: LocalDate, val label: String) {
        val month get() = YearMonth.from(start)

        fun scope(fixture: Fixture, type: TransactionType) = ChartScope(fixture.id, type, range, start, end)
    }
}
