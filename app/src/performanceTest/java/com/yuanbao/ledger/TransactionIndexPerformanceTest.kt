package com.yuanbao.ledger

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.ALL_TRANSACTIONS_SQL
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.local.TRANSACTIONS_IN_RANGE_SQL
import com.yuanbao.ledger.data.local.TRANSACTION_LEDGER_DATE_INDEX
import com.yuanbao.ledger.data.local.YEAR_SUMMARIES_SQL
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** Measurements on cloned Room fixtures, with no connection to the user's database. */
class TransactionIndexPerformanceTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val fixtureStart = LocalDate.of(2025, 1, 1)
    private val yearStart = LocalDate.of(2026, 1, 1)
    private val monthStart = LocalDate.of(2026, 11, 1)
    private val monthEnd = LocalDate.of(2026, 11, 30)
    private val yearEnd = LocalDate.of(2026, 12, 31)

    @Test fun compareTransactionIndexes() = runBlocking(Dispatchers.IO) {
        val prefix = "transaction-index-${UUID.randomUUID()}"
        val pairs = JSONArray()
        val result = JSONObject().put("api", Build.VERSION.SDK_INT).put("model", Build.MODEL)
            .put("buildType", BuildConfig.BUILD_TYPE).put("batchSize", BATCH_SIZE)
            .put("compositeIndex", TRANSACTION_LEDGER_DATE_INDEX).put("pairs", pairs)
        for (size in listOf(10_000, 50_000)) {
            repeat(3) { round ->
                val seedName = "$prefix-$size-$round-seed.db"
                val armNames = listOf("current", "candidate", "additive").associateWith { "$prefix-$size-$round-$it.db" }
                val names = listOf(seedName) + armNames.values
                try {
                    pairs.put(compare(size, round, seedName, armNames))
                    println("Compared $size rows, fixture ${round + 1}/3")
                } finally {
                    names.forEach(context::deleteDatabase)
                    check(names.none { context.getDatabasePath(it).exists() }) { "Could not remove all isolated fixture databases" }
                }
            }
        }
        result.put("fixturesRemoved", true)
        File(context.filesDir, "transaction-index-comparison.json").writeText(result.toString(2), Charsets.UTF_8)
    }

    private suspend fun compare(size: Int, round: Int, seedName: String, armNames: Map<String, String>): JSONObject {
        val source = context.getDatabasePath(seedName)
        val fixture = withDatabase(seedName) { db ->
            // Start all three arms with the same indexes as v6 while using the current DAO SQL.
            db.openHelper.writableDatabase.execSQL("DROP INDEX `$TRANSACTION_LEDGER_DATE_INDEX`")
            val fixture = seed(db, size, round)
            checkpoint(db, "TRUNCATE")
            fixture
        }
        armNames.values.forEach { source.copyTo(context.getDatabasePath(it)) }
        val arms = armNames.mapValues { (_, name) -> open(name) }
        val order = arms.keys.toList().let { it.drop(round) + it.take(round) }

        try {
            arms.values.forEach { db ->
                assertEquals("wal", scalarString(db, "PRAGMA journal_mode"))
                assertEquals("7", scalarString(db, "PRAGMA user_version"))
            }
            val changes = JSONObject()
            for (arm in order.filterNot { it == "current" }) {
                val db = arms.getValue(arm)
                val migrationMs = measured {
                    db.withTransaction {
                        val sqlite = db.openHelper.writableDatabase
                        AppDatabase.MIGRATION_6_7.migrate(sqlite)
                        if (arm == "candidate") sqlite.execSQL("DROP INDEX index_transactions_ledgerId")
                    }
                }.ms
                val walBytes = File(context.getDatabasePath(armNames.getValue(arm)).path + "-wal").length()
                changes.put(arm, JSONObject().put("ms", migrationMs).put("walBytes", walBytes))
            }
            val spaces = JSONObject()
            val plans = JSONObject()
            for ((arm, db) in arms) {
                spaces.put(arm, space(db, armNames.getValue(arm)))
                plans.put(arm, queryPlans(db, fixture.ledger))
            }
            val samples = JSONArray()
            for (key in listOf("all", "month", "year")) {
                check(hasSort(plans.getJSONObject("current").getJSONArray(key))) { "Expected current $key plan to sort" }
                val plan = plans.getJSONObject("candidate").getJSONArray(key)
                check(!hasSort(plan) && plan.toString().contains(TRANSACTION_LEDGER_DATE_INDEX)) { "Candidate $key plan: $plan" }
            }
            fun trialOrder(iteration: Int): List<String> {
                val offset = iteration % order.size
                return order.drop(offset) + order.take(offset)
            }
            suspend fun <T> read(name: String, query: suspend (RoomTransactionRepository) -> T, validate: (T) -> Unit = {}) {
                val warm = order.map { query(repository(arms.getValue(it))) }
                warm.drop(1).forEach { assertEquals(name, warm[0], it) }
                validate(warm[0])
                repeat(4) { iteration ->
                    for (arm in trialOrder(iteration)) {
                        val repo = repository(arms.getValue(arm))
                        val timed = measured { query(repo) }
                        samples.put(sample(name, arm, iteration, timed.ms))
                        assertEquals(name, warm[0], timed.result)
                    }
                }
            }

            val expected = fixture.rows.sortedWith(compareByDescending<TransactionEntity> { it.occurredAt }.thenByDescending { it.createdAt })
            read("all", { it.getAllTransactions(fixture.ledger) }) { actual ->
                assertEquals(expected.map { it.note }, actual.map { it.note })
                assertEquals(expected.sumOf { it.amountInFen }, actual.sumOf { it.amountInFen })
            }
            read("month", { it.observeTransactions(fixture.ledger, monthStart, monthEnd).first() }) { actual ->
                assertEquals(expected.filter { it.occurredAt in monthStart..monthEnd }.map { it.note }, actual.map { it.note })
            }
            read("year", { it.observeTransactions(fixture.ledger, yearStart, yearEnd).first() }) { actual ->
                assertEquals(expected.filter { it.occurredAt in yearStart..yearEnd }.map { it.note }, actual.map { it.note })
            }
            read("yearSummaries", { it.observeYearSummaries(fixture.ledger).first() }) { actual ->
                assertEquals(expected.groupBy { it.occurredAt.year }.mapValues { (_, rows) -> rows.sumOf { it.amountInFen } },
                    actual.associate { it.year to it.incomeInFen + it.expenseInFen })
            }
            read("dayCounts", { it.observeDayCounts(fixture.ledger, monthEnd).first() }) { actual ->
                assertEquals(expected.count { it.occurredAt <= monthEnd }.toLong(), actual.sumOf { it.transactionCount })
            }

            order.forEach { writes(arms.getValue(it), fixture, 0) { _, _ -> } }
            repeat(6) { iteration ->
                for (arm in trialOrder(iteration)) {
                    writes(arms.getValue(arm), fixture, iteration + 1) { phase, ms ->
                        samples.put(sample(phase, arm, iteration, ms))
                    }
                }
            }
            for (db in arms.values) {
                assertEquals(size.toString(), scalarString(db, "SELECT COUNT(*) FROM transactions WHERE ledgerId = ${fixture.ledger}"))
                assertEquals((size / 5).toString(), scalarString(db, "SELECT COUNT(*) FROM transactions WHERE ledgerId != ${fixture.ledger}"))
                assertEquals("ok", scalarString(db, "PRAGMA quick_check"))
                db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { check(!it.moveToFirst()) }
            }
            val current = arms.getValue("current")
            return JSONObject().put("rows", size).put("otherLedgerRows", size / 5).put("pair", round + 1)
                .put("initialOrder", JSONArray(order))
                .put("sqliteVersion", scalarString(current, "SELECT sqlite_version()"))
                .put("journalMode", "wal").put("sqliteSynchronous", scalarString(current, "PRAGMA synchronous"))
                .put("indexChanges", changes).put("spaces", spaces)
                .put("queryPlans", plans).put("samples", samples)
        } finally { arms.values.forEach { it.close() } }
    }

    private data class Fixture(val ledger: Long, val category: Long, val rows: List<TransactionEntity>)

    private suspend fun seed(db: AppDatabase, size: Int, round: Int): Fixture = db.withTransaction {
        val primary = db.ledgerDao().insert(LedgerEntity(name = "索引对照"))
        val other = db.ledgerDao().insert(LedgerEntity(name = "隔离账本"))
        suspend fun category(ledger: Long, type: TransactionType) = db.categoryDao().insert(
            CategoryEntity(ledgerId = ledger, name = "测试$type", type = type, iconKey = "账", sortOrder = 0)
        )
        val expense = category(primary, TransactionType.EXPENSE)
        val income = category(primary, TransactionType.INCOME)
        val otherCategory = category(other, TransactionType.EXPENSE)
        val rows = List(size) { index ->
            val isIncome = index % 4 == 0
            TransactionEntity(ledgerId = primary, categoryId = if (isIncome) income else expense,
                type = if (isIncome) TransactionType.INCOME else TransactionType.EXPENSE,
                amountInFen = 1L + index % 100_003, note = "对照-$index," + "账".repeat(64),
                occurredAt = fixtureStart.plusDays(((index.toLong() * 137 + round * 31) % 730)),
                createdAt = index.toLong(), updatedAt = index.toLong())
        }
        val dao = db.transactionDao()
        rows.forEachIndexed { index, row ->
            dao.insert(row)
            if (index % 5 == 0) dao.insert(row.copy(ledgerId = other, categoryId = otherCategory,
                type = TransactionType.EXPENSE, note = "其他账本-$index"))
        }
        Fixture(primary, expense, rows)
    }

    private suspend fun writes(db: AppDatabase, fixture: Fixture, round: Int, record: (String, Double) -> Unit) {
        val dao = db.transactionDao()
        val rows = List(BATCH_SIZE) { index ->
            TransactionEntity(ledgerId = fixture.ledger, categoryId = fixture.category, type = TransactionType.EXPENSE,
                amountInFen = 100L + index, note = "写入对照-$index", occurredAt = monthStart.plusDays((index % 28).toLong()),
                createdAt = 100_000L + round * BATCH_SIZE + index, updatedAt = 100_000L + round * BATCH_SIZE + index)
        }
        val inserted = measured { db.withTransaction { rows.map { dao.insert(it) } } }
        record("insertBatch", inserted.ms)
        val updated = measured {
            db.withTransaction {
                inserted.result.zip(rows).sumOf { (id, row) ->
                    dao.update(fixture.ledger, id, fixture.category, row.type, row.amountInFen + 1,
                        row.note, row.occurredAt.minusMonths(1), row.updatedAt + 1)
                }
            }
        }
        record("updateDateBatch", updated.ms)
        assertEquals(BATCH_SIZE, updated.result)
        val last = dao.getOne(fixture.ledger, inserted.result.last())!!
        assertEquals(rows.last().occurredAt.minusMonths(1), last.occurredAt)
        assertEquals(rows.last().amountInFen + 1, last.amountInFen)
        val deleted = measured { db.withTransaction { inserted.result.sumOf { dao.delete(fixture.ledger, it) } } }
        record("deleteBatch", deleted.ms)
        assertEquals(BATCH_SIZE, deleted.result)
    }

    private fun queryPlans(db: AppDatabase, ledger: Long): JSONObject {
        val days = """SELECT occurredAt, COUNT(*) AS transactionCount FROM transactions WHERE ledgerId = ? AND occurredAt <= ?
            GROUP BY occurredAt ORDER BY occurredAt DESC"""
        fun plan(sql: String, vararg values: Any) = JSONArray().also { lines ->
            db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql", values).use { cursor ->
                while (cursor.moveToNext()) lines.put(cursor.getString(3))
            }
        }
        return JSONObject().put("all", plan(ALL_TRANSACTIONS_SQL, ledger))
            .put("month", plan(TRANSACTIONS_IN_RANGE_SQL, ledger, monthStart.toString(), monthEnd.toString()))
            .put("year", plan(TRANSACTIONS_IN_RANGE_SQL, ledger, yearStart.toString(), yearEnd.toString()))
            .put("yearSummaries", plan(YEAR_SUMMARIES_SQL, ledger)).put("dayCounts", plan(days, ledger, monthEnd.toString()))
    }

    private fun space(db: AppDatabase, name: String): JSONObject {
        checkpoint(db, "TRUNCATE")
        val pages = scalarString(db, "PRAGMA page_count").toLong()
        val free = scalarString(db, "PRAGMA freelist_count").toLong()
        val pageSize = scalarString(db, "PRAGMA page_size").toLong()
        val file = context.getDatabasePath(name)
        assertEquals(pages * pageSize, file.length())
        return JSONObject().put("totalBytes", file.length()).put("usedPageBytes", (pages - free) * pageSize)
            .put("freePageBytes", free * pageSize).put("pageSize", pageSize)
    }

    private fun checkpoint(db: AppDatabase, mode: String) {
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint($mode)").use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == 0) { "Could not checkpoint the fixture" }
        }
    }

    private fun scalarString(db: AppDatabase, sql: String): String = db.openHelper.readableDatabase.query(sql).use {
        check(it.moveToFirst()); it.getString(0)
    }

    private fun open(name: String) = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()

    private suspend fun <T> withDatabase(name: String, operation: suspend (AppDatabase) -> T): T {
        val db = open(name)
        try { return operation(db) } finally { db.close() }
    }
    private fun repository(db: AppDatabase) = RoomTransactionRepository(db, db.transactionDao())
    private fun hasSort(plan: JSONArray) = plan.toString().contains("TEMP B-TREE FOR ORDER BY")
    private fun sample(phase: String, arm: String, repeat: Int, ms: Double) = JSONObject()
        .put("operation", phase).put("arm", arm).put("iteration", repeat).put("elapsedMs", ms)

    private data class Timed<T>(val result: T, val ms: Double)
    private suspend fun <T> measured(operation: suspend () -> T): Timed<T> {
        val start = SystemClock.elapsedRealtimeNanos()
        val result = operation()
        return Timed(result, (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
    }

    private companion object {
        const val BATCH_SIZE = 200
    }
}
