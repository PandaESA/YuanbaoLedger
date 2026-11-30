package com.yuanbao.ledger

import android.app.Application
import android.os.Process
import android.os.SystemClock.elapsedRealtimeNanos
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.*
import com.yuanbao.ledger.domain.*
import com.yuanbao.ledger.ui.LedgerViewModel
import java.io.StringWriter
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Runs only in the opt-in performance APK on a dedicated emulator. */
class DetailHomePerformanceTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.applicationContext as Application
    private val marker = context.filesDir.resolve("detail-home-fixture.json")
    private val audit = context.filesDir.resolve("detail-home-audit.json")
    private val month = YearMonth.now()
    private val monthSize = 10_000
    private val firstPageSize = 256
    private val home = hasContentDescription("首页明细列表", substring = false)

    @Test fun prepareHomeFixture() = runBlocking {
        check(!marker.exists()) { "Clean up the prior fixture before seeding again" }
        if (audit.exists()) check(audit.delete())
        withAppDatabase { db ->
            val ledgers = ledgerRepository(db)
            ledgers.ensureDefaultLedger()
            val previousId = checkNotNull(db.ledgerDao().getSelected()).id
            val before = db.businessFingerprint()
            val token = "首页性能-" + UUID.randomUUID().toString().take(8)
            try {
                val pair = db.withTransaction {
                    val a = seed(db, token, "A", "CNY", 0)
                    val b = seed(db, token, "B", "USD", 70)
                    check(ledgers.selectLedger(a.id))
                    a to b
                }
                marker.writeText(JSONObject().put("originalLedger", previousId).put("before", before)
                    .put("token", token).put("month", month.toString())
                    .put("a", pair.first.json()).put("b", pair.second.json()).toString())
            } catch (failure: Exception) {
                ledgers.selectLedger(previousId)
                db.ledgerDao().observeAll().first().filter { it.name.startsWith("$token-") }
                    .forEach { ledgers.deleteLedger(it.id) }
                throw failure
            }
        }
    }

    @Test fun removeHomeFixture() = runBlocking {
        check(marker.isFile) { "No prepared fixture to clean up" }
        val metadata = JSONObject(marker.readText())
        withAppDatabase { db ->
            val ledgers = ledgerRepository(db)
            val original = metadata.getLong("originalLedger")
            db.withTransaction {
                check(ledgers.selectLedger(original))
                val existing = db.ledgerDao().observeAll().first().associateBy { it.id }
                for (key in listOf("a", "b")) {
                    val fixture = metadata.getJSONObject(key)
                    val id = fixture.getLong("id")
                    existing[id]?.let {
                        check(it.name == fixture.getString("name"))
                        ledgers.deleteLedger(id)
                    }
                }
            }
            val after = db.businessFingerprint()
            val before = metadata.getString("before")
            val selected = db.ledgerDao().getSelected()?.id == original
            audit.writeText(JSONObject().put("beforeSha256", before).put("afterSha256", after)
                .put("eightBusinessTablesPreserved", before == after).put("selectionRestored", selected).toString(2))
            assertEquals(before, after)
            assertTrue(selected)
            check(marker.delete())
        }
    }

    @Test fun measureColdHomeAndSwitches() {
        val metadata = JSONObject(marker.readText())
        val seededMonth = YearMonth.parse(metadata.getString("month"))
        check(seededMonth == month)
        val a = Fixture(metadata.getJSONObject("a"))
        val b = Fixture(metadata.getJSONObject("b"))
        val args = InstrumentationRegistry.getArguments()
        val run = args.getString("homeRun", "0")!!.toInt()
        val output = context.filesDir.resolve("detail-home-navigation-$run.json")
        check(!output.exists() || output.delete())
        val previous = month.minusMonths(1)
        val currentA = homeExpectation(a, month)
        val previousA = homeExpectation(a, previous)
        val currentB = homeExpectation(b, month)
        val started = elapsedRealtimeNanos()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val navigation = try {
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            val startup = homeReady(started, currentA) { activity.isStartupComplete }
            val toPrevious = chooseMonth(month, previous)
            val previousReady = homeReady(toPrevious, previousA)
            val toCurrent = chooseMonth(previous, month)
            val currentReady = homeReady(toCurrent, currentA)
            val toUsd = chooseLedger(b)
            val usdReady = homeReady(toUsd, currentB)
            val toCny = chooseLedger(a)
            val cnyReady = homeReady(toCny, currentA)
            var recordVerified = false
            if (run == 6) {
                chooseLedger(b)
                recordInSelectedLedger(a, b)
                chooseLedger(a)
                homeReady(elapsedRealtimeNanos(), currentA)
                recordVerified = true
            }
            val scroll = measureDetailScroll(a)
            var positionRestored = false
            if (run == 6) {
                val last = a.specs(month).filter { YearMonth.from(it.day) == month }.maxWith(specOrder).note
                scenario.recreate()
                ui.waitUntil(15_000) { ui.onNode(hasAnyAncestor(home) and hasText(last, substring = false)).isDisplayed() }
                positionRestored = true
            }
            JSONObject().put("round", run).put("pid", Process.myPid())
                .put("startup", startup).put("denseToPreviousMonth", previousReady)
                .put("previousToDenseMonth", currentReady).put("cnyToUsd", usdReady)
                .put("usdToCny", cnyReady).put("immediateRecordVerified", recordVerified)
                .put("scroll", scroll).put("scrolledPositionRestored", positionRestored)
        } finally {
            scenario.close()
        }
        if (args.getString("homeWarmActivity") == "true") {
            val warmStarted = elapsedRealtimeNanos()
            ActivityScenario.launch(MainActivity::class.java).use { warm ->
                lateinit var activity: MainActivity
                warm.onActivity { activity = it }
                assertEquals(navigation.getInt("pid"), Process.myPid())
                navigation.put("warmActivityStartup", homeReady(warmStarted, currentA) { activity.isStartupComplete })
            }
        }
        output.writeText(navigation.toString(2))
    }

    private fun measureDetailScroll(fixture: Fixture): JSONObject {
        val bills = fixture.specs(month).filter { YearMonth.from(it.day) == month }
        val dayCount = bills.map { it.day }.distinct().size
        val last = bills.maxWith(specOrder).note
        val list = ui.onNode(home)
        fun jump(index: Int, match: SemanticsMatcher): Double {
            val started = elapsedRealtimeNanos()
            list.performScrollToIndex(index)
            ui.waitUntil(15_000) { ui.onNode(hasAnyAncestor(home) and match).isDisplayed() }
            return msSince(started)
        }
        // Two fixed sections and the first date heading precede the 8,000 tied bills.
        val firstBoundary = jump(3 + firstPageSize, hasText(fixture.billLabel(firstPageSize + 1), substring = true))
        val tail = jump(1 + dayCount + monthSize, hasText(last, substring = false))
        return JSONObject().put("secondPageMs", firstBoundary).put("tailMs", tail)
    }

    private fun chooseMonth(from: YearMonth, to: YearMonth): Long {
        ui.onNodeWithContentDescription("选择年月", substring = false).performClick()
        if (from.year != to.year) {
            ui.onNodeWithText(if (to.year > from.year) "下一年 ›" else "‹ 上一年", substring = false).performClick()
        }
        ui.onNodeWithText("${to.monthValue}月", substring = false).performClick()
        return elapsedRealtimeNanos().also { ui.onNodeWithText("确定", substring = false).performClick() }
    }

    private fun chooseLedger(target: Fixture): Long {
        ui.onNodeWithContentDescription("切换账本", substring = false).performClick()
        val selector = ui.onNodeWithText(target.name, substring = false)
        ui.waitUntil(15_000) { selector.isDisplayed() }
        selector.performScrollTo()
        val start = elapsedRealtimeNanos()
        selector.performClick()
        ui.waitUntil(15_000) { ui.onAllNodesWithText("添加账本", substring = false).fetchSemanticsNodes().isEmpty() }
        return start
    }

    private fun homeExpectation(fixture: Fixture, selected: YearMonth): HomeExpectation {
        val indices = if (selected == month) 1..monthSize else monthSize + 1..monthSize + 1
        val income = indices.filter(fixture::isIncome).sumOf(fixture::amount)
        val expense = indices.filterNot(fixture::isIncome).sumOf(fixture::amount)
        val currency = ledgerCurrency(fixture.currency)
        return HomeExpectation(fixture.name, fixture.billLabel(indices.first), currency.format(income),
            currency.format(expense))
    }

    private fun homeReady(started: Long, expected: HomeExpectation, splashComplete: (() -> Boolean)? = null): JSONObject {
        val inside = hasAnyAncestor(home)
        val title = ui.onNode(inside and hasText(expected.name, substring = false))
        val first = ui.onNode(inside and hasText(expected.firstBill, substring = true))
        val income = inside and hasText(expected.income, substring = false)
        val expense = inside and hasText(expected.expense, substring = false)
        var titleMs: Double? = null
        var totalsMs: Double? = null
        var firstMs: Double? = null
        var visibleMs: Double? = null
        try {
            ui.waitUntil(20_000) {
                if (titleMs == null && title.isDisplayed()) titleMs = msSince(started)
                if (totalsMs == null && titleMs != null && ui.onAllNodes(income).fetchSemanticsNodes().isNotEmpty() &&
                    ui.onAllNodes(expense).fetchSemanticsNodes().isNotEmpty()) totalsMs = msSince(started)
                if (firstMs == null && first.isDisplayed()) firstMs = msSince(started)
                if (visibleMs == null && splashComplete?.invoke() != false && totalsMs != null && firstMs != null) {
                    visibleMs = msSince(started)
                }
                visibleMs != null
            }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError("Home did not reach $expected (title=$titleMs totals=$totalsMs first=$firstMs)\n" +
                ui.onNode(home).printToString(maxDepth = 4), failure)
        }
        return JSONObject().put("ledgerNameMs", titleMs).put("totalsMs", totalsMs)
            .put("firstBillMs", firstMs).put("readyAndUncoveredMs", visibleMs)
    }

    private fun recordInSelectedLedger(a: Fixture, b: Fixture) {
        ui.onNodeWithContentDescription("记账", substring = false).performClick()
        ui.onNode(hasText("支出", substring = false) and hasClickAction()).performClick()
        val category = hasText(b.expenseName, substring = false) and hasAnyAncestor(hasContentDescription("记账类别列表"))
        ui.waitUntil(10_000) { ui.onAllNodes(category).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(category).performScrollTo().performClick()
        for (digit in "2.37") ui.onNodeWithText(digit.toString(), substring = false).performScrollTo().performClick()
        ui.onNodeWithContentDescription("保存账单").performScrollTo().performClick()
        ui.waitUntil(15_000) { ui.onAllNodesWithContentDescription("记账金额").fetchSemanticsNodes().isEmpty() }
        runBlocking(Dispatchers.IO) {
            withAppDatabase { db ->
                assertEquals("USD", db.ledgerDao().getSelected()?.currencyCode)
                val saved = db.transactionDao().readReportRows(b.id, month.atDay(1), month.atEndOfMonth())
                val untouched = db.transactionDao().readReportRows(a.id, month.atDay(1), month.atEndOfMonth())
                assertEquals(monthSize, untouched.size)
                assertEquals(monthSize + 1, saved.size)
                val row = saved.single { it.amountInFen == 237L }
                assertEquals(b.expenseName, row.categoryName)
                assertEquals(TransactionType.EXPENSE, row.type)
                assertEquals(LocalDate.now(), row.occurredAt)
            }
        }
    }

    @Test fun compareHomeReads() = runBlocking {
        val name = "detail-home-${UUID.randomUUID()}.db"
        val trace = ConcurrentLinkedQueue<Read>()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setQueryCallback(RoomDatabase.QueryCallback { sql, args ->
                if (sql.startsWith("SELECT")) trace += Read(sql, args.toList())
            }, Executor(Runnable::run)).build()
        val store = ViewModelStore()
        val result = JSONObject()
        try {
            val a = seed(db, "测试", "A", "CNY", 0)
            val b = seed(db, "测试", "B", "USD", 70)
            val ledgers = ledgerRepository(db)
            val transactions = RoomTransactionRepository(db, db.transactionDao())
            val details = RoomDetailRepository(db)
            val firstPage = MutableStateFlow(0..0)
            check(ledgers.selectLedger(a.id))
            lateinit var model: LedgerViewModel
            ui.runOnIdle {
                model = LedgerViewModel(ledgers, RoomCategoryRepository(db, db.categoryDao()), transactions,
                    RoomBudgetRepository(db), RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao()),
                    SharedPreferencesSettingsRepository(context), RoomBillReportRepository(db), details, RoomChartRepository(db))
                store.put("home", model)
            }
            val specs = a.specs(month)
            val expected = specs.filter { YearMonth.from(it.day) == month }.sortedWith(specOrder)
            val expectedDays = expected.groupBy { it.day }.mapValues { (_, rows) -> sumSpecs(rows) }
            val reads = JSONArray()
            for (round in 0..6) {
                val candidates = if (round % 2 == 0) listOf(false, true) else listOf(true, false)
                for (compact in candidates) {
                    val started = elapsedRealtimeNanos()
                    val selected = ledgers.observeSelectedLedger().first()
                    val ledgerMs = msSince(started)
                    assertEquals(a.id, selected?.id)
                    val sample = if (compact) {
                        val window = details.observeWindow(a.id, month, firstPage).first()
                        val readyMs = msSince(started)
                        assertEquals(expectedDays, indexedTotals(window.summary))
                        assertEquals(expected.take(firstPageSize).map { it.note }, window.page.rows.map { it.note })
                        JSONObject().put("readyMs", readyMs).put("detailRows", window.page.rows.size)
                    } else {
                        val rows = transactions.observeTransactions(a.id, month.atDay(1), month.atEndOfMonth()).first()
                        val readMs = msSince(started)
                        val days = withContext(Dispatchers.Main.immediate) {
                            rows.groupBy { it.occurredAt }.mapValues { (_, daily) -> sumRows(daily) }
                        }
                        val readyMs = msSince(started)
                        assertEquals(expectedDays, days)
                        assertEquals(expected.map { it.note }, rows.map { it.note })
                        JSONObject().put("readyMs", readyMs).put("readMs", readMs).put("detailRows", rows.size)
                    }
                    if (round > 0) reads.put(sample.put("round", round).put("method", if (compact) "summary-plus-page" else "full")
                        .put("ledgerMs", ledgerMs))
                }
            }
            val summarySamples = JSONArray()
            val metadataSamples = JSONArray()
            repeat(6) {
                val ledgerStarted = elapsedRealtimeNanos()
                assertEquals(a.id, ledgers.observeSelectedLedger().first()?.id)
                metadataSamples.put(msSince(ledgerStarted))
                val summaryStarted = elapsedRealtimeNanos()
                val summary = details.observeSummary(a.id, month).first()
                summarySamples.put(msSince(summaryStarted))
                assertEquals(expectedDays, indexedTotals(summary))
            }
            result.put("readSamples", reads).put("summaryOnlyMs", summarySamples).put("ledgerOnlyMs", metadataSamples)
            val scopes = JSONObject()
            trace.clear()
            assertEquals(a.id, withTimeout(15_000) { model.selectedLedger.first { it?.id == a.id } }?.id)
            assertTrue(trace.none { "FROM transactions" in it.sql })
            var state = model.observeHomeWindow(a.id, month, firstPage).first()
            assertEquals(expected.take(firstPageSize).map { it.note }, state.page.rows.map { it.note })
            assertEquals(monthSize, state.summary.billCount)
            scopes.put("initial", traceToJson(trace, a, month))
            trace.clear()
            val previous = month.minusMonths(1)
            ui.runOnIdle { model.selectMonth(previous.year, previous.monthValue) }
            state = model.observeHomeWindow(a.id, model.currentMonth.value, firstPage).first()
            assertEquals(previous.atDay(1), state.page.rows.single().occurredAt)
            scopes.put("monthChange", traceToJson(trace, a, previous))
            trace.clear()
            val switched = CompletableDeferred<String?>()
            ui.runOnIdle { model.selectLedger(b.id) { switched.complete(it) } }
            assertNull(withTimeout(15_000) { switched.await() })
            assertEquals(b.id, model.selectedLedger.value?.id)
            assertTrue("Selection must complete without any transaction read", trace.none { "FROM transactions" in it.sql })
            state = model.observeHomeWindow(b.id, model.currentMonth.value, firstPage).first()
            assertEquals(b.specs(month).single { it.day == previous.atDay(1) }.note, state.page.rows.single().note)
            // The scope must stay on the displayed month when the selected ledger changes.
            scopes.put("ledgerChange", traceToJson(trace, b, previous))
            result.put("queryScopes", scopes)
            val target = db.transactionDao().readReportRows(a.id, month.atDay(1), month.atEndOfMonth())
            val edited = target[255]
            val deleted = target[256]
            db.withTransaction {
                transactions.updateTransaction(edited.id, TransactionInput(a.id, edited.categoryId, edited.type,
                    edited.amountInFen + 7, edited.note, previous.atDay(2)))
                transactions.deleteTransaction(a.id, deleted.id)
            }
            val revised = expected.filter { it.note != edited.note && it.note != deleted.note }
            val revisedWindow = details.observeWindow(a.id, month, firstPage).first()
            assertEquals(revised.groupBy { it.day }.mapValues { (_, rows) -> sumSpecs(rows) }, indexedTotals(revisedWindow.summary))
            assertEquals(revised.take(firstPageSize).map { it.note }, revisedWindow.page.rows.map { it.note })
            assertEquals(revised.map { it.note }, db.transactionDao().readReportRows(a.id, month.atDay(1), month.atEndOfMonth()).map { it.note })
            assertTrue(db.transactionDao().readReportRows(a.id, previous.atDay(1), previous.atEndOfMonth()).any {
                it.id == edited.id && it.amountInFen == edited.amountInFen + 7 && it.occurredAt == previous.atDay(2)
            })
            assertEquals(monthSize, db.transactionDao().readReportRows(b.id, month.atDay(1), month.atEndOfMonth()).size)
            val allRows = transactions.getAllTransactions(a.id)
            val expectedExport = StringWriter().also { writeTransactionCsv(allRows, it, a.currency) }.toString()
            val fullExport = withContext(Dispatchers.IO) {
                StringWriter().also { transactions.writeCsvSnapshot(a.id, a.currency, it) {} }.toString()
            }
            assertTrue("CSV must include every row in its original stable order", expectedExport == fullExport)
            result.put("orderedRowsVerified", expected.size).put("tiedRowsVerified", expected.count { it.created == 1L && it.day == month.atEndOfMonth() })
                .put("dailyDays", expectedDays.size).put("editedAndDeletedVerified", true)
                .put("fullCsvRowsVerified", allRows.size).put("selectionWithoutDetailVerified", true)
        } finally {
            ui.runOnIdle { store.clear() }
            db.close()
            check(context.deleteDatabase(name))
        }
        context.filesDir.resolve("detail-home-reads.json").writeText(result.put("fixtureRemoved", true).toString(2))
    }

    private fun traceToJson(trace: Collection<Read>, fixture: Fixture, selectedMonth: YearMonth): JSONArray {
        val reads = trace.filter { "FROM transactions" in it.sql }
        assertTrue(reads.isNotEmpty())
        val expected = listOf(fixture.id, selectedMonth.atDay(1).toString(), selectedMonth.atEndOfMonth().toString())
        assertTrue(reads.any { it.args.take(3) == expected && "LIMIT ?" in it.sql })
        assertTrue("Every transaction query must be scoped to the displayed period", reads.all {
            it.args.take(3) == expected && ("LIMIT ?" in it.sql || "GROUP BY occurredAt, type" in it.sql)
        })
        return JSONArray().also { array ->
            trace.forEach { read ->
                // Store ledger roles and dates, independent of the underlying row IDs.
                array.put(JSONObject().put("sql", read.sql.trim().replace(Regex("\\s+"), " "))
                    .put("args", JSONArray(read.args.map { if (it == fixture.id) fixture.name else it })))
            }
        }
    }

    private fun indexedTotals(summary: DetailMonth) = summary.days.associate { day ->
        day.date to Totals(day.incomeInFen, day.expenseInFen, day.billCount)
    }

    private suspend fun seed(db: AppDatabase, token: String, role: String, currency: String, offset: Int): Fixture =
        db.withTransaction {
            val name = "$token-$role"
            val ledgerId = db.ledgerDao().insert(LedgerEntity(name = name, currencyCode = currency))
            val fixture = Fixture(ledgerId, name, currency, offset)
            val expenseId = db.categoryDao().insert(CategoryEntity(ledgerId = ledgerId, name = fixture.expenseName,
                type = TransactionType.EXPENSE, iconKey = "餐", sortOrder = 0, isCustom = true))
            val incomeId = db.categoryDao().insert(CategoryEntity(ledgerId = ledgerId, name = "$name-收入",
                type = TransactionType.INCOME, iconKey = "薪", sortOrder = 0, isCustom = true))
            db.openHelper.writableDatabase.compileStatement("""INSERT INTO transactions
                (ledgerId,categoryId,type,amountInFen,note,occurredAt,createdAt,updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?, 0)""").use { statement ->
                for (spec in fixture.specs(month)) {
                    statement.bindLong(1, ledgerId)
                    statement.bindLong(2, if (spec.type == TransactionType.INCOME) incomeId else expenseId)
                    statement.bindString(3, spec.type.name)
                    statement.bindLong(4, spec.amount)
                    statement.bindString(5, spec.note)
                    statement.bindString(6, spec.day.toString())
                    statement.bindLong(7, spec.created)
                    statement.executeInsert()
                }
            }
            fixture
        }

    private fun ledgerRepository(db: AppDatabase) = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())

    private suspend fun <T> withAppDatabase(block: suspend (AppDatabase) -> T): T {
        val db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        return try {
            block(db)
        } finally {
            db.close()
        }
    }

    private fun msSince(start: Long) = (elapsedRealtimeNanos() - start) / 1_000_000.0
    private fun sumSpecs(rows: List<Spec>) = Totals(rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amount },
        rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }, rows.size)
    private fun sumRows(rows: List<TransactionDetail>) = Totals(rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountInFen },
        rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }, rows.size)

    private data class Read(val sql: String, val args: List<Any?>)
    private data class HomeExpectation(val name: String, val firstBill: String, val income: String, val expense: String)
    private data class Totals(val income: Long, val expense: Long, val count: Int)
    private data class Spec(val index: Int, val day: LocalDate, val created: Long, val type: TransactionType, val amount: Long,
        val note: String)
    private val specOrder = compareByDescending<Spec> { it.day }.thenByDescending { it.created }.thenBy { it.index }

    private data class Fixture(val id: Long, val name: String, val currency: String, val offset: Int) {
        constructor(data: JSONObject) : this(data.getLong("id"), data.getString("name"), data.getString("currency"), data.getInt("offset"))
        val expenseName get() = "$name-支出"
        fun json() = JSONObject().put("id", id).put("name", name).put("currency", currency).put("offset", offset)
        fun isIncome(index: Int) = index % 9 == 0
        fun amount(index: Int) = 1_000L + index % 71 + offset
        fun billLabel(index: Int) = "$name-账单[$index]"
        fun specs(month: YearMonth) = (1..10_001).map { index ->
            val day = when (index) {
                in 1..8_000 -> month.atEndOfMonth()
                10_001 -> month.minusMonths(1).atDay(1)
                else -> month.atDay(1 + index % (month.lengthOfMonth() - 1))
            }
            val created = if (index <= 8_000) 1L else index % 17L
            val type = if (isIncome(index)) TransactionType.INCOME else TransactionType.EXPENSE
            val label = billLabel(index)
            Spec(index, day, created, type, amount(index), "$label,\"备注\"\n" + "明细".repeat(128))
        }
    }
}

internal suspend fun AppDatabase.businessFingerprint(): String = withContext(Dispatchers.IO) {
    val digest = MessageDigest.getInstance("SHA-256")
    for (table in listOf("ledgers", "categories", "transactions", "memo_history", "budgets",
        "assets", "asset_snapshots", "csv_import_batches")) {
        val order = if (table == "csv_import_batches") "ledgerId, fingerprint" else "id"
        openHelper.readableDatabase.query("SELECT * FROM $table ORDER BY $order").use { cursor ->
            digest.update(table.toByteArray())
            while (cursor.moveToNext()) repeat(cursor.columnCount) { index ->
                val value = if (cursor.isNull(index)) "<null>" else cursor.getString(index)
                val bytes = value.toByteArray()
                digest.update(bytes.size.toString().toByteArray())
                digest.update(0.toByte())
                digest.update(bytes)
            }
        }
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}
