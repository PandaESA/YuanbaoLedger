package com.yuanbao.ledger

import android.database.Cursor
import android.os.Debug
import android.os.SystemClock.elapsedRealtimeNanos
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomBillReportRepository
import com.yuanbao.ledger.data.repository.RoomChartRepository
import com.yuanbao.ledger.data.repository.RoomDetailRepository
import com.yuanbao.ledger.data.repository.RoomAssetRepository
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.data.repository.RoomCategoryRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.data.repository.SharedPreferencesSettingsRepository
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.MonthlyExpenseStatistics
import com.yuanbao.ledger.domain.MonthlyReportSnapshot
import com.yuanbao.ledger.domain.ReportCategory
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.domain.ledgerCurrency
import com.yuanbao.ledger.domain.reportAchievements
import com.yuanbao.ledger.domain.reportCategoryChanges
import com.yuanbao.ledger.domain.reportCategoryTotals
import com.yuanbao.ledger.domain.reportExpenseStatistics
import com.yuanbao.ledger.domain.writeTransactionCsv
import com.yuanbao.ledger.ui.MonthlyReportImage
import com.yuanbao.ledger.ui.LedgerViewModel
import com.yuanbao.ledger.ui.MonthlyReportExportViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MonthlyDetailPagingPerformanceTest {
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val month = YearMonth.of(2026, 1)
    private val firstDay = month.atDay(1)
    private val lastDay = month.atEndOfMonth()
    private val ledger = Ledger(1, "月报性能夹具", "", 0, "CNY", false)
    private val size = 10_000
    private val pageSize = 256
    private val listTag = "monthly-detail-performance-list"
    private val preview = mutableStateOf<Preview?>(null)

    @Test fun measureProductionMonthNavigation() = runBlocking {
        val name = "monthly-navigation-${UUID.randomUUID()}.db"
        val output = context.filesDir.resolve("monthly-detail-navigation.json")
        check(!output.exists() || output.delete())
        val db = AppDatabase.builder(context, name).build()
        val models = ViewModelStore()
        val active = mutableStateOf(false)
        val samples = JSONArray()
        try {
            withContext(Dispatchers.IO) { seed(db) }
            val expected = readFull(db).snapshot.rows.let { it.first().note to it.last().note }
            val model = LedgerViewModel(RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao()),
                RoomCategoryRepository(db, db.categoryDao()), RoomTransactionRepository(db, db.transactionDao()),
                RoomBudgetRepository(db), RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao()),
                SharedPreferencesSettingsRepository(context), RoomBillReportRepository(db), RoomDetailRepository(db), RoomChartRepository(db))
            val export = MonthlyReportExportViewModel(context.applicationContext as android.app.Application, SavedStateHandle())
            compose.runOnIdle {
                models.put("ledger", model)
                models.put("export", export)
            }
            compose.setContent {
                MaterialTheme {
                    if (active.value) BillReportDialog(model, export, onDismiss = { active.value = false })
                }
            }
            val reportList = hasContentDescription("单月报告列表")
            val ledgerName = hasAnyAncestor(reportList) and hasText(ledger.name, substring = false)
            val readyAmount = hasAnyAncestor(reportList) and hasText(ledgerCurrency("CNY").format(1_199_837), substring = false)
            val firstNote = hasAnyAncestor(reportList) and hasText(expected.first, substring = false)
            val lastNote = hasAnyAncestor(reportList) and hasText(expected.second, substring = false)
            for (round in 0..6) {
                compose.runOnIdle { active.value = true }
                val annual = compose.onNodeWithContentDescription("查看2026年各月账单")
                compose.waitUntil(10_000) { annual.isDisplayed() }
                annual.performClick()
                val january = compose.onNodeWithContentDescription("查看2026年1月账单")
                compose.waitUntil(10_000) { january.isDisplayed() }
                val started = elapsedRealtimeNanos()
                january.performClick()
                compose.waitUntil(10_000) {
                    compose.onNode(ledgerName).isDisplayed() && compose.onAllNodes(readyAmount).fetchSemanticsNodes().isNotEmpty()
                }
                val ready = msSince(started)
                val report = compose.onNode(reportList)
                val headStart = elapsedRealtimeNanos()
                // Nine fixed sections plus the only income category precede the detail.
                report.performScrollToIndex(10)
                compose.waitUntil(10_000) { compose.onNode(firstNote).isDisplayed() }
                val head = msSince(headStart)
                val tailStart = elapsedRealtimeNanos()
                report.performScrollToIndex(10 + size - 1)
                compose.waitUntil(10_000) { compose.onNode(lastNote).isDisplayed() }
                val tail = msSince(tailStart)
                val backStart = elapsedRealtimeNanos()
                report.performScrollToIndex(10)
                compose.waitUntil(10_000) { compose.onNode(firstNote).isDisplayed() }
                val back = msSince(backStart)
                if (round > 0) samples.put(JSONObject().put("round", round).put("readyMs", ready)
                    .put("headMs", head).put("tailMs", tail).put("returnToHeadMs", back))
                compose.runOnIdle { active.value = false }
                compose.waitForIdle()
            }
        } finally {
            compose.runOnIdle { active.value = false; models.clear() }
            compose.waitForIdle()
            db.close()
            check(context.deleteDatabase(name))
            check(!context.getDatabasePath(name).exists())
        }
        output.writeText(JSONObject().put("fixtureRows", size).put("fixtureRemoved", true).put("samples", samples).toString(2))
    }

    @Test fun compareMonthlyDetail() = runBlocking {
        val name = "monthly-detail-${UUID.randomUUID()}.db"
        val output = context.filesDir.resolve("monthly-detail-paging.json")
        check(!output.exists() || output.delete())
        val db = AppDatabase.builder(context, name).build()
        val samples = JSONArray()
        val checks: JSONObject
        try {
            withContext(Dispatchers.IO) { seed(db) }
            compose.setContent {
                val state = preview.value
                if (state != null) {
                    key(state.trial) {
                        Column {
                            Text("支出 ${state.report.stats.totalInFen} / ${state.report.count} 笔")
                            LazyColumn(Modifier.weight(1f).testTag(listTag)) {
                                items(state.report.count) { index ->
                                    val row = state.report.snapshot.rows.getOrNull(index)
                                        ?: state.tail.getOrNull(index - (state.report.count - state.tail.size))
                                    val modifier = Modifier.fillMaxWidth().height(44.dp)
                                    if (row == null) {
                                        Text("正在加载", modifier)
                                    } else {
                                        Text("${row.occurredAt}  ${row.categoryName}  ${row.amountInFen}  ${row.note}",
                                            modifier.testTag(tag(row.id)), maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val ids = readFull(db).snapshot.rows.let { it.first().id to it.last().id }
            var trial = 0
            for (round in 0..6) {
                val order = if (round % 2 == 0) listOf(false, true) else listOf(true, false)
                for (paged in order) {
                    val result = measure(db, round, ++trial, paged, ids)
                    if (round > 0) samples.put(result)
                }
            }
            checks = withContext(Dispatchers.IO) { verify(db) }
        } finally {
            compose.runOnIdle { preview.value = null }
            db.close()
            check(context.deleteDatabase(name))
            check(!context.getDatabasePath(name).exists())
        }
        output.writeText(JSONObject().put("fixtureRows", size).put("pageSize", pageSize)
            .put("checks", checks).put("fixtureRemoved", true).put("samples", samples).toString(2))
    }

    private suspend fun measure(
        db: AppDatabase, round: Int, trial: Int, paged: Boolean, ids: Pair<Long, Long>
    ): JSONObject = coroutineScope {
        compose.runOnIdle { preview.value = null }
        compose.waitForIdle()
        val beforePss = Debug.getPss()
        val beforeHeap = heap()
        val peak = AtomicLong(beforeHeap)
        val sampler = launch(Dispatchers.Default) {
            while (isActive) {
                peak.accumulateAndGet(heap(), ::maxOf)
                delay(20)
            }
        }
        try {
            val start = elapsedRealtimeNanos()
            val report = if (paged) readPaged(db) else readFull(db)
            val readTime = msSince(start)
            assertEquals(size, report.count)
            compose.runOnIdle { preview.value = Preview(trial, report) }
            awaitRow(ids.first)
            val readyTime = msSince(start)
            val readyHeap = heap()
            val readyPss = Debug.getPss()

            val tailStart = elapsedRealtimeNanos()
            val tail = if (paged) withContext(Dispatchers.IO) {
                page(db, tail = true).map { it.detail }
            } else emptyList()
            val tailReadTime = msSince(tailStart)
            compose.runOnIdle { preview.value = Preview(trial, report, tail) }
            compose.onNodeWithTag(listTag).performScrollToIndex(size - 1)
            awaitRow(ids.second)
            val tailTime = msSince(tailStart)
            val tailHeap = heap()
            val tailPss = Debug.getPss()

            val headStart = elapsedRealtimeNanos()
            compose.onNodeWithTag(listTag).performScrollToIndex(0)
            awaitRow(ids.first)
            val headTime = msSince(headStart)
            JSONObject().put("round", round).put("method", if (paged) "keyset" else "full")
                .put("readyDetailRows", report.snapshot.rows.size)
                .put("tailDetailRows", report.snapshot.rows.size + tail.size)
                .put("readMs", readTime).put("readyMs", readyTime).put("tailReadMs", tailReadTime)
                .put("tailMs", tailTime).put("returnToHeadMs", headTime)
                .put("heapBeforeBytes", beforeHeap).put("heapReadyBytes", readyHeap)
                .put("heapTailBytes", tailHeap)
                .put("heapPeakBytes", maxOf(peak.get(), readyHeap, tailHeap, heap()))
                .put("pssBeforeKiB", beforePss).put("pssReadyKiB", readyPss).put("pssTailKiB", tailPss)
        } finally {
            sampler.cancelAndJoin()
        }
    }

    private fun awaitRow(id: Long) {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag(id)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tag(id)).assertIsDisplayed()
    }

    private suspend fun readFull(db: AppDatabase): Report = withContext(Dispatchers.Default) {
        val snapshot = RoomBillReportRepository(db).observeMonth(ledger, month, lastDay).first()
        val expenses = snapshot.rows.filter { it.type == TransactionType.EXPENSE }
        val daily = expenses.groupBy { it.occurredAt }.mapValues { (_, rows) -> rows.sumOf { it.amountInFen } }
        Report(snapshot, snapshot.rows.size, totals(snapshot.rows), daily,
            reportExpenseStatistics(snapshot.rows, month, ledger.currencyCode),
            expenses.sortedByDescending { it.amountInFen }.take(3))
    }

    private suspend fun readPaged(db: AppDatabase) = db.withTransaction {
        val dao = db.transactionDao()
        val categories = mutableMapOf<TransactionType, MutableList<ReportCategory>>()
        var count = 0
        query(db, """SELECT t.type, t.categoryId, c.name, c.iconKey, SUM(t.amountInFen), COUNT(*)
            $from WHERE $range GROUP BY t.type, t.categoryId, c.name, c.iconKey
            ORDER BY SUM(t.amountInFen) DESC, t.categoryId ASC""", rangeArgs).use {
            while (it.moveToNext()) {
                val type = TransactionType.valueOf(it.getString(0))
                categories.getOrPut(type, ::mutableListOf)
                    .add(ReportCategory(it.getLong(1), it.getString(2), it.getString(3), it.getLong(4)))
                count += it.getInt(5)
            }
        }
        val daily = query(db, """SELECT t.occurredAt, SUM(t.amountInFen) FROM transactions t
            WHERE $range AND t.type = 'EXPENSE' GROUP BY t.occurredAt ORDER BY t.occurredAt ASC""", rangeArgs).use {
            buildMap { while (it.moveToNext()) put(LocalDate.parse(it.getString(0)), it.getLong(1)) }
        }
        val top = rows(db, """$select WHERE $range AND t.type = 'EXPENSE'
            ORDER BY t.amountInFen DESC, $order LIMIT 3""", rangeArgs).map { it.detail }
        val previous = month.minusMonths(1)
        val monthTotals = dao.readMonthSummaries(ledger.id, month.minusMonths(5).atDay(1), lastDay)
        val changes = reportCategoryChanges(categories[TransactionType.EXPENSE].orEmpty(),
            dao.readReportExpenseCategories(ledger.id, previous.atDay(1), previous.atEndOfMonth()))
        val achievements = reportAchievements(dao.readReportDayCounts(ledger.id, lastDay), lastDay)
        val first = page(db).map { it.detail }
        val total = daily.values.sum()
        val highest = daily.entries.maxByOrNull { it.value }
        val stats = MonthlyExpenseStatistics(total,
            ledgerCurrency(ledger.currencyCode).average(total, month.lengthOfMonth().toLong()),
            highest?.key, highest?.value ?: 0)
        Report(MonthlyReportSnapshot(month, ledger.name, ledger.currencyCode, first,
            monthTotals, changes, achievements, lastDay), count,
            TransactionType.entries.associateWith { categories[it].orEmpty() }, daily, stats, top)
    }

    private fun totals(rows: List<TransactionDetail>) =
        TransactionType.entries.associateWith { reportCategoryTotals(rows, it) }

    private suspend fun verify(db: AppDatabase): JSONObject {
        val full = readFull(db)
        val paged = readPaged(db)
        assertEquals(size, full.count)
        val collected = mutableListOf<TransactionDetail>()
        var anchor: DetailKey? = null
        var pages = 0
        while (true) {
            val batch = page(db, anchor)
            if (batch.isEmpty()) break
            pages++
            collected += batch.map { it.detail }
            check(collected.size <= size)
            anchor = batch.last().key
        }
        val restored = paged.snapshot.copy(rows = collected)
        assertEquals(full, paged.copy(snapshot = restored))
        assertEquals(full.snapshot.rows.take(pageSize), paged.snapshot.rows)
        assertEquals(full.snapshot.rows.takeLast(pageSize), page(db, tail = true).map { it.detail })
        val tied = query(db, """SELECT COUNT(*) FROM transactions t WHERE $range
            AND occurredAt = ? AND createdAt = 1""", rangeArgs + listOf(lastDay.toString())).use {
            check(it.moveToFirst())
            it.getInt(0)
        }
        assertEquals(8_000, tied)
        assertEquals((1L..8_000L).toList(), collected.take(tied).map { it.id })
        assertEquals(size + 2L, restored.achievements.transactionCount)
        assertEquals(firstDay.minusDays(1), restored.month.minusMonths(1).atEndOfMonth())
        for (type in TransactionType.entries) {
            assertEquals(full.snapshot.comparison(type), restored.comparison(type))
        }
        val fullPng = png(full.snapshot)
        assertArrayEquals(fullPng, png(restored))
        val fullCsv = csv(full.snapshot)
        assertArrayEquals(fullCsv, csv(restored))
        fun plan(sql: String, args: List<Any>) = query(db, "EXPLAIN QUERY PLAN $sql", args).use {
            JSONArray().also { result -> while (it.moveToNext()) result.put(it.getString(3)) }
        }
        val seek = page(db).last().key
        return JSONObject().put("orderedRows", collected.size).put("tiedRows", tied).put("pages", pages)
            .put("incomeInFen", restored.comparison(TransactionType.INCOME).last().second)
            .put("expenseInFen", paged.stats.totalInFen).put("highestDay", paged.stats.highestDay.toString())
            .put("rankIds", JSONArray(paged.top.map { it.id })).put("achievementBills", restored.achievements.transactionCount)
            .put("pngBytes", fullPng.size).put("pngSha256", sha256(fullPng))
            .put("csvBytes", fullCsv.size).put("csvSha256", sha256(fullCsv))
            .put("sqliteVersion", query(db, "SELECT sqlite_version()", emptyList()).use {
                check(it.moveToFirst())
                it.getString(0)
            })
            .put("firstPlan", plan(firstSql, rangeArgs)).put("seekPlan", plan(seekSql, seekArgs(seek)))
            .put("tailPlan", plan(tailSql, rangeArgs))
    }

    private fun page(db: AppDatabase, anchor: DetailKey? = null, tail: Boolean = false): List<DetailRow> =
        when {
            tail -> rows(db, tailSql, rangeArgs).asReversed()
            anchor == null -> rows(db, firstSql, rangeArgs)
            else -> rows(db, seekSql, seekArgs(anchor))
        }

    private fun rows(db: AppDatabase, sql: String, args: List<Any>) = query(db, sql, args).use {
        buildList {
            while (it.moveToNext()) {
                val row = TransactionDetail(it.getLong(0), it.getLong(1), it.getString(6), it.getString(7),
                    TransactionType.valueOf(it.getString(2)), it.getLong(3), it.getString(4),
                    LocalDate.parse(it.getString(5)))
                add(DetailRow(row, DetailKey(it.getString(5), it.getLong(8), row.id)))
            }
        }
    }

    private fun query(db: AppDatabase, sql: String, args: List<Any>): Cursor =
        db.openHelper.writableDatabase.query(sql, args.toTypedArray())

    private suspend fun seed(db: AppDatabase) = db.withTransaction {
        val sqlite = db.openHelper.writableDatabase
        db.ledgerDao().insert(LedgerEntity(id = ledger.id, name = ledger.name, isSelected = true))
        db.ledgerDao().insert(LedgerEntity(id = 2, name = "另一账本"))
        for (category in 1..11) {
            sqlite.execSQL("""INSERT INTO categories
                (id, ledgerId, name, type, iconKey, sortOrder, isCustom, isEnabled)
                VALUES (?, ?, ?, ?, 'food', 0, 1, 1)""",
                arrayOf(category, if (category == 11) 2 else 1,
                    if (category in 1..2) "同名分类" else "分类 $category",
                    if (category == 9) "INCOME" else "EXPENSE"))
        }
        sqlite.compileStatement("""INSERT INTO transactions
            (id, ledgerId, categoryId, type, amountInFen, note, occurredAt, createdAt, updatedAt)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)""").use { insert ->
            for (id in 1..size + 3) {
                val category = when (id) {
                    size + 1 -> 10
                    size + 2 -> 9
                    size + 3 -> 11
                    else -> 1 + id % 9
                }
                val date = when (id) {
                    in 1..8_000, size + 3 -> lastDay
                    size + 1 -> firstDay.minusDays(1)
                    size + 2 -> month.minusMonths(5).atDay(2)
                    else -> month.atDay(1 + id % 30)
                }
                insert.bindLong(1, id.toLong())
                insert.bindLong(2, if (category == 11) 2 else 1)
                insert.bindLong(3, category.toLong())
                insert.bindString(4, if (category == 9) "INCOME" else "EXPENSE")
                insert.bindLong(5, if (category == 11) 9_999_999 else 100L + id % 71)
                insert.bindString(6, "样本 $id,\"备注\"\n" + "明细".repeat(128))
                insert.bindString(7, date.toString())
                insert.bindLong(8, if (id <= 8_000) 1 else (id % 17).toLong())
                check(insert.executeInsert() == id.toLong())
            }
        }
    }

    private val from = "FROM transactions t JOIN categories c ON c.id = t.categoryId"
    private val range = "t.ledgerId = ? AND t.occurredAt BETWEEN ? AND ?"
    private val rangeArgs = listOf(ledger.id, firstDay.toString(), lastDay.toString())
    private val select = """SELECT t.id AS bill, t.categoryId, t.type, t.amountInFen, t.note,
        t.occurredAt AS day, c.name, c.iconKey, t.createdAt AS creation $from"""
    private val order = "day DESC, creation DESC, bill ASC"
    private val firstSql = "$select WHERE $range ORDER BY $order LIMIT $pageSize"
    private val tailSql = "$select WHERE $range ORDER BY day ASC, creation ASC, bill DESC LIMIT $pageSize"
    private val seekSql = """
        $select WHERE t.ledgerId = ? AND t.occurredAt = ? AND t.createdAt = ? AND t.id > ?
        UNION ALL
        $select WHERE t.ledgerId = ? AND t.occurredAt = ? AND t.createdAt < ?
        UNION ALL
        $select WHERE t.ledgerId = ? AND t.occurredAt >= ? AND t.occurredAt < ?
        ORDER BY $order LIMIT $pageSize"""

    private fun seekArgs(key: DetailKey): List<Any> =
        listOf(ledger.id, key.day, key.created, key.id, ledger.id, key.day, key.created,
            ledger.id, firstDay.toString(), key.day)

    private fun png(snapshot: MonthlyReportSnapshot) =
        ByteArrayOutputStream().also { MonthlyReportImage.write(snapshot, it) }.toByteArray()

    private fun csv(snapshot: MonthlyReportSnapshot) =
        StringWriter().also { writeTransactionCsv(snapshot.rows, it, ledger.currencyCode) }.toString().toByteArray()

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun tag(id: Long) = "monthly-detail-performance-row-$id"
    private fun heap() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    private fun msSince(start: Long) = (elapsedRealtimeNanos() - start) / 1_000_000.0

    private data class DetailKey(val day: String, val created: Long, val id: Long)
    private data class DetailRow(val detail: TransactionDetail, val key: DetailKey)
    private data class Report(
        val snapshot: MonthlyReportSnapshot,
        val count: Int,
        val categories: Map<TransactionType, List<ReportCategory>>,
        val dailyExpense: Map<LocalDate, Long>,
        val stats: MonthlyExpenseStatistics,
        val top: List<TransactionDetail>
    )
    private data class Preview(val trial: Int, val report: Report, val tail: List<TransactionDetail> = emptyList())
}
