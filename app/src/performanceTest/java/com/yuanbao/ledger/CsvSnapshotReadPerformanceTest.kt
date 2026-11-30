package com.yuanbao.ledger

import android.content.Context
import android.database.Cursor
import android.database.CursorWrapper
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.CancellationSignal
import android.os.Debug
import android.os.SystemClock
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.ALL_TRANSACTIONS_SQL
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.FIRST_CSV_PAGE
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.NEXT_CSV_PAGE
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.TransactionCsvWriter
import com.yuanbao.ledger.domain.writeTransactionCsv
import com.yuanbao.ledger.ui.ExportSnapshotFile
import java.io.Closeable
import java.io.File
import java.io.Writer
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Export comparisons against Room v8 fixtures in separately named databases. */
class CsvSnapshotReadPerformanceTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val parallelWrites = Build.VERSION.SDK_INT >= 35
    private enum class Method { FULL_LIST, CURSOR, KEYSET }

    @Test fun compareReads() = runBlocking(Dispatchers.IO) {
        val datasets = JSONArray()
        for (size in listOf(10_000, 50_000)) {
            repeat(3) { round ->
                datasets.put(withFixture(size) { benchmark(it, size, round) })
                println("CSV $size rows, fixture ${round + 1}/3")
            }
        }
        writeResult("csv-read-performance.json", JSONObject().put("api", Build.VERSION.SDK_INT)
            .put("model", Build.MODEL).put("buildType", BuildConfig.BUILD_TYPE).put("pageSize", PAGE_SIZE)
            .put("samplePeriodMs", 20).put("datasets", datasets))
    }

    @Test fun concurrentEditsKeepOneSnapshot() = runBlocking(Dispatchers.IO) {
        val scenarios = JSONArray()
        scenarios.put(withFixture(10_000, probe = FullListProbe()) {
            verifyConcurrentWrite(it, Method.FULL_LIST, pinned = false)
        })
        for (method in listOf(Method.CURSOR, Method.KEYSET)) {
            for (pinned in listOf(true, false)) {
                scenarios.put(withFixture(10_000) { verifyConcurrentWrite(it, method, pinned) })
            }
        }
        writeResult("csv-read-concurrency.json", JSONObject().put("api", Build.VERSION.SDK_INT)
            .put("model", Build.MODEL).put("scenarios", scenarios))
    }

    @Test fun compareProductionOnDenseDay() = runBlocking(Dispatchers.IO) {
        val datasets = JSONArray()
        for (size in listOf(10_000, 50_000)) {
            datasets.put(withFixture(size, dense = true) { fixture ->
                val expected = fixture.oracle(TARGET, size, CURRENCY)
                val empty = fixture.oracle(EMPTY, 0, CURRENCY)
                fixture.exportProduction(EMPTY).useFile { assertEquals(empty, fingerprint(it)) }
                fixture.export(Method.FULL_LIST).useFile { assertEquals(expected, fingerprint(it)) }
                fixture.exportProduction().useFile { assertEquals(expected, fingerprint(it)) }
                val full = mutableListOf<Double>()
                val paged = mutableListOf<Double>()
                repeat(5) { round ->
                    for (usePages in if (round % 2 == 0) listOf(false, true) else listOf(true, false)) {
                        val start = SystemClock.elapsedRealtimeNanos()
                        val file = if (usePages) fixture.exportProduction() else fixture.export(Method.FULL_LIST)
                        val elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
                        file.useFile { assertEquals(expected, fingerprint(it)) }
                        (if (usePages) paged else full) += elapsed
                    }
                }
                JSONObject().put("rows", size).put("fingerprint", expected.json()).put("sqlite", fixture.sqliteVersion)
                    .put("fullListMs", JSONArray(full)).put("pagedMs", JSONArray(paged))
                    .put("fullListMedianMs", full.sorted()[2]).put("pagedMedianMs", paged.sorted()[2])
                    .put("queryPlans", fixture.productionPlans())
            })
        }
        writeResult("csv-paged-dense.json", JSONObject().put("api", Build.VERSION.SDK_INT)
            .put("model", Build.MODEL).put("datasets", datasets))
    }

    private suspend fun benchmark(fixture: Fixture, size: Int, round: Int): JSONObject {
        val expected = fixture.oracle(TARGET, size, CURRENCY)
        val other = fixture.oracle(OTHER, OTHER_ROWS, "JPY")
        val empty = fixture.oracle(EMPTY, 0, CURRENCY)
        val samples = JSONArray()
        val methods = Method.entries
        for (method in methods) {
            fixture.export(method).useFile { assertEquals(expected, fingerprint(it)) }
            fixture.export(method, ledger = OTHER, currency = "JPY").useFile { assertEquals(other, fingerprint(it)) }
            fixture.export(method, ledger = EMPTY).useFile { assertEquals(empty, fingerprint(it)) }
        }
        repeat(4) { iteration ->
            val offset = (round + iteration) % methods.size
            for (method in methods.drop(offset) + methods.take(offset)) {
                val before = memory()
                val sampler = HeapSampler(before.first, before.second)
                sampler.start()
                val started = SystemClock.elapsedRealtimeNanos()
                val file = try { fixture.export(method) } finally { sampler.stopSampling() }
                val elapsed = (sampler.stoppedAt - started) / 1e6
                file.useFile { assertEquals(expected, fingerprint(it)) }
                samples.put(JSONObject().put("method", method.name).put("iteration", iteration)
                    .put("elapsedMs", elapsed).put("managedBeforeBytes", before.first)
                    .put("nativeBeforeBytes", before.second).put("managedPeakBytes", sampler.managed.get())
                    .put("nativePeakBytes", sampler.native.get()).put("combinedHeapDeltaBytes", sampler.combined.get() - before.first - before.second))
            }
        }
        assertEquals(expected, fixture.exportFingerprint(Method.FULL_LIST))
        assertEquals(other, fixture.exportFingerprint(Method.FULL_LIST, OTHER, "JPY"))
        return JSONObject().put("rows", size).put("round", round + 1).put("samples", samples)
            .put("target", expected.json()).put("other", other.json()).put("empty", empty.json())
            .put("sqlite", fixture.sqliteVersion).put("queryPlans", fixture.queryPlans())
    }

    private suspend fun verifyConcurrentWrite(fixture: Fixture, method: Method, pinned: Boolean): JSONObject {
        val before = fixture.oracle(TARGET, 10_000, CURRENCY)
        val other = fixture.oracle(OTHER, OTHER_ROWS, "JPY")
        val executor = Executors.newSingleThreadExecutor()
        val submitted = CountDownLatch(1)
        var committedDuringRead = false
        var boundary = 0
        var refillCount = 0
        var writeElapsedMs = 0.0
        try {
            // Start the competing writer only after the first window/page is materialized.
            var pending: java.util.concurrent.Future<Double>? = null
            val exported = fixture.export(method, pinned = pinned) { windows, firstBatchRows ->
                if (pending == null) {
                    boundary = firstBatchRows
                    assertTrue("Fixture must span multiple windows/pages", boundary in 1 until 10_000)
                    pending = executor.submit<Double> {
                        submitted.countDown()
                        val started = SystemClock.elapsedRealtimeNanos()
                        fixture.applyConcurrentEdit()
                        (SystemClock.elapsedRealtimeNanos() - started) / 1e6
                    }
                    assertTrue(submitted.await(5, TimeUnit.SECONDS))
                    if (pinned && !parallelWrites) {
                        try {
                            pending!!.get(250, TimeUnit.MILLISECONDS)
                            error("Legacy writer committed before the export transaction released its lock")
                        } catch (_: TimeoutException) {
                            // The writer commits after endTransaction on API 26–34.
                        }
                    } else {
                        writeElapsedMs = pending!!.get(10, TimeUnit.SECONDS)
                        committedDuringRead = true
                    }
                }
                refillCount = windows
            }.useFile(::fingerprint)
            val totalWriteMs = checkNotNull(pending) { "$method never reached the concurrent-write checkpoint" }
                .get(10, TimeUnit.SECONDS)
            if (!committedDuringRead) writeElapsedMs = totalWriteMs
            assertTrue("Export did not read later windows/pages", refillCount > 1)
            val after = fixture.exportFingerprint(Method.FULL_LIST)
            assertNotEquals(before, after)
            assertEquals(other, fixture.exportFingerprint(Method.FULL_LIST, OTHER, "JPY"))
            if (pinned) assertEquals(before, exported)
            else {
                assertNotEquals("Unpinned negative control must observe later edits", before, exported)
                assertNotEquals("Unpinned output must mix versions, not just read the new version", after, exported)
            }
            assertEquals(after, fixture.exportFingerprint(method))
            return JSONObject().put("method", method.name).put("pinned", pinned)
                .put("sqlite", fixture.sqliteVersion).put("firstBatchRows", boundary).put("batches", refillCount)
                .put("writerCommittedDuringRead", committedDuringRead).put("writerElapsedMs", writeElapsedMs)
                .put("before", before.json()).put("exported", exported.json()).put("after", after.json())
                .put("other", other.json())
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    private suspend fun <T> withFixture(
        size: Int, probe: FullListProbe? = null, dense: Boolean = false, block: suspend (Fixture) -> T
    ): T {
        val name = "csv-read-${UUID.randomUUID()}"
        val directory = File(context.cacheDir, name)
        try {
            val builder = AppDatabase.builder(context, "$name.db")
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            if (probe != null) builder.openHelperFactory(probe)
            val db = builder.build()
            try {
                Fixture(db, directory, probe, dense).use { fixture ->
                    fixture.seed(size)
                    return block(fixture).also { fixture.checkIntegrity() }
                }
            } finally { db.close() }
        } finally {
            context.deleteDatabase("$name.db")
            assertTrue(directory.deleteRecursively())
            assertTrue(!context.getDatabasePath("$name.db").exists() && !directory.exists())
        }
    }

    private class Fixture(
        private val db: AppDatabase, private val directory: File, private val probe: FullListProbe?,
        private val dense: Boolean
    ) : Closeable {
        private val sqlite = db.openHelper.writableDatabase
        private val repo = RoomTransactionRepository(db, db.transactionDao())
        private val reader = if (Build.VERSION.SDK_INT >= 35) {
            SQLiteDatabase.openDatabase(checkNotNull(sqlite.path), null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
        } else null
        val sqliteVersion = scalar("SELECT sqlite_version()")

        suspend fun seed(size: Int) {
            for ((id, code) in listOf(TARGET to CURRENCY, OTHER to "JPY", EMPTY to CURRENCY)) {
                db.ledgerDao().insert(LedgerEntity(id = id, name = "CSV fixture $id", currencyCode = code))
            }
            sqlite.beginTransactionNonExclusive()
            try {
                for ((id, name) in listOf(1L to EXPENSE_NAME, 2L to INCOME_NAME, 3L to OTHER_NAME)) {
                    sqlite.execSQL("""INSERT INTO categories
                        (id, ledgerId, name, type, iconKey, sortOrder, isCustom, isEnabled)
                        VALUES (?, ?, ?, ?, '', 0, 1, 1)""",
                        arrayOf(id, if (id == 3L) OTHER else TARGET, name, if (id == 2L) "INCOME" else "EXPENSE"))
                }
                sqlite.compileStatement("""INSERT INTO transactions
                    (id, ledgerId, categoryId, type, amountInFen, note, occurredAt, createdAt, updatedAt)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)""").use { insert ->
                    for ((ledger, count) in listOf(TARGET to size, OTHER to OTHER_ROWS)) {
                        for (row in rows(ledger, count, dense)) {
                            insert.bindLong(1, row.id)
                            insert.bindLong(2, ledger)
                            insert.bindLong(3, row.categoryId)
                            insert.bindString(4, row.type.name)
                            insert.bindLong(5, row.amount)
                            insert.bindString(6, row.note)
                            insert.bindString(7, row.date.toString())
                            insert.bindLong(8, row.created)
                            insert.executeInsert()
                        }
                    }
                }
                sqlite.setTransactionSuccessful()
            } finally { sqlite.endTransaction() }
            assertEquals("wal", scalar("PRAGMA journal_mode"))
            assertEquals("8", scalar("PRAGMA user_version"))
        }

        fun oracle(ledger: Long, count: Int, currency: String): Fingerprint = newFile().also { file ->
            ExportSnapshotFile.create(file) { output ->
                val writer = output.bufferedWriter(Charsets.UTF_8)
                val csv = TransactionCsvWriter(writer, currency)
                rows(ledger, count, dense).sortedWith(compareByDescending<Row> { it.date }
                    .thenByDescending { it.created }.thenBy { it.id }).forEach {
                    csv.write(it.date.toString(), it.type, it.category, it.amount, it.note)
                }
                writer.flush()
            }
        }.useFile(::fingerprint)

        suspend fun exportFingerprint(method: Method, ledger: Long = TARGET, currency: String = CURRENCY) =
            export(method, ledger, currency).useFile(::fingerprint)

        fun exportProduction(ledgerId: Long = TARGET): File = ExportSnapshotFile.create(newFile()) { output ->
            val writer = output.bufferedWriter(Charsets.UTF_8)
            repo.writeCsvSnapshot(ledgerId, CURRENCY, writer) {}
            writer.flush()
        }

        suspend fun export(
            method: Method, ledger: Long = TARGET, currency: String = CURRENCY,
            pinned: Boolean = true, onBatch: (Int, Int) -> Unit = { _, _ -> }
        ): File {
            val full = if (method == Method.FULL_LIST) {
                probe?.onBatch = onBatch
                try { repo.getAllTransactions(ledger) } finally { probe?.onBatch = null }
            } else null
            return ExportSnapshotFile.create(newFile()) { output ->
                val writer = output.bufferedWriter(Charsets.UTF_8)
                if (full != null) writeTransactionCsv(full, writer, currency)
                else readSnapshot(pinned) { writeRows(method, ledger, currency, writer, onBatch) }
                writer.flush()
            }
        }

        private fun writeRows(method: Method, ledger: Long, currency: String, writer: Writer, onBatch: (Int, Int) -> Unit) {
            val csv = TransactionCsvWriter(writer, currency)
            if (method == Method.CURSOR) {
                (query(CSV_SELECT + FROM + ORDER, ledger) as SQLiteCursor).use { cursor ->
                    var lastWindow = -1
                    var batches = 0
                    while (cursor.moveToNext()) {
                        cursor.writeRow(csv)
                        val window = checkNotNull(cursor.window)
                        if (window.startPosition != lastWindow) {
                            lastWindow = window.startPosition
                            onBatch(++batches, window.numRows)
                        }
                    }
                }
                return
            }
            var key: Key? = null
            var batches = 0
            do {
                val after = key
                val page = if (after == null) query(PAGE_START, ledger)
                    else query(PAGE_AFTER, ledger, after.date, after.date, after.date, after.created, after.created, after.id)
                var count = 0
                page.use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.writeRow(csv)
                        count++
                    }
                    if (count > 0) {
                        check(cursor.moveToLast())
                        key = Key(cursor.getString(0), cursor.getLong(5), cursor.getLong(6))
                        onBatch(++batches, count)
                    }
                }
            } while (count == PAGE_SIZE)
        }

        private inline fun readSnapshot(pinned: Boolean, block: () -> Unit) {
            if (!pinned) return block()
            // A non-exclusive legacy transaction takes a writer lock; keep the entire read on this thread.
            if (Build.VERSION.SDK_INT >= 35) checkNotNull(reader).beginTransactionReadOnly()
            else sqlite.beginTransactionNonExclusive()
            try {
                block()
                if (reader != null) reader.setTransactionSuccessful() else sqlite.setTransactionSuccessful()
            } finally {
                if (reader != null) reader.endTransaction() else sqlite.endTransaction()
            }
        }

        fun applyConcurrentEdit() {
            sqlite.beginTransactionNonExclusive()
            try {
                sqlite.execSQL("UPDATE transactions SET occurredAt = '2023-01-01', note = 'moved behind cursor' WHERE id = 1")
                sqlite.execSQL("UPDATE transactions SET occurredAt = '2027-01-01', amountInFen = 123 WHERE id = 3500")
                sqlite.execSQL("DELETE FROM transactions WHERE id = 4000")
                sqlite.execSQL("""INSERT INTO transactions
                    (id, ledgerId, categoryId, type, amountInFen, note, occurredAt, createdAt, updatedAt)
                    VALUES (200000, 1, 1, 'EXPENSE', 333, 'added below cursor', '2025-12-01', 0, 0)""")
                sqlite.execSQL("UPDATE categories SET name = '并发修改后的分类' WHERE id = 1")
                sqlite.setTransactionSuccessful()
            } finally { sqlite.endTransaction() }
        }

        fun queryPlans() = JSONObject()
            .put("cursor", plan(CSV_SELECT + FROM + ORDER, TARGET))
            .put("firstPage", plan(PAGE_START, TARGET))
            .put("laterPage", plan(PAGE_AFTER, TARGET, "2026-12-31", "2026-12-31", "2026-12-31", 999, 512))

        fun productionPlans(): JSONObject {
            val day = tiedDate.toString()
            return JSONObject().put("firstPage", plan(FIRST_CSV_PAGE, TARGET))
                .put("laterPage", plan(NEXT_CSV_PAGE, TARGET, day, 999, 512, TARGET, day, 999, TARGET, day))
        }

        fun checkIntegrity() {
            assertEquals("ok", scalar("PRAGMA quick_check"))
            sqlite.query("PRAGMA foreign_key_check").use { assertTrue(!it.moveToFirst()) }
        }
        override fun close() { reader?.close() }

        private fun plan(sql: String, vararg args: Any): JSONArray =
            query("EXPLAIN QUERY PLAN $sql", *args).use { cursor ->
                JSONArray().apply { while (cursor.moveToNext()) put(cursor.getString(3)) }
            }
        private fun scalar(sql: String) = sqlite.query(sql).use { check(it.moveToFirst()); it.getString(0) }
        private fun query(sql: String, vararg args: Any): Cursor =
            reader?.rawQuery(sql, args.map(Any::toString).toTypedArray()) ?: sqlite.query(SimpleSQLiteQuery(sql, args))
        private fun newFile() = File(directory, "${UUID.randomUUID()}.csv")
    }

    /** Observe the existing Room cursor only for the concurrent baseline, leaving its SQL and mapper intact. */
    private class FullListProbe : SupportSQLiteOpenHelper.Factory {
        @Volatile var onBatch: ((Int, Int) -> Unit)? = null

        override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
            val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
            return object : SupportSQLiteOpenHelper by helper {
                override val writableDatabase get() = wrap(helper.writableDatabase)
                override val readableDatabase get() = wrap(helper.readableDatabase)
            }
        }

        private fun wrap(db: SupportSQLiteDatabase): SupportSQLiteDatabase = object : SupportSQLiteDatabase by db {
            override fun query(query: SupportSQLiteQuery) = observe(query, db.query(query))
            override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?) =
                observe(query, db.query(query, cancellationSignal))
        }

        private fun observe(query: SupportSQLiteQuery, cursor: Cursor): Cursor {
            val onWindow = onBatch ?: return cursor
            if (query.sql != ALL_TRANSACTIONS_SQL.replace(":ledgerId", "?")) return cursor
            val sqliteCursor = cursor as SQLiteCursor
            return object : CursorWrapper(sqliteCursor) {
                private var lastWindow = -1
                private var batches = 0
                override fun moveToNext(): Boolean {
                    if (!super.moveToNext()) return false
                    val window = checkNotNull(sqliteCursor.window)
                    if (window.startPosition != lastWindow) {
                        lastWindow = window.startPosition
                        onWindow(++batches, window.numRows)
                    }
                    return true
                }
            }
        }
    }

    private class HeapSampler(managedBefore: Long, nativeBefore: Long) : Thread("csv-heap-sampler") {
        val managed = AtomicLong(managedBefore)
        val native = AtomicLong(nativeBefore)
        val combined = AtomicLong(managedBefore + nativeBefore)
        var stoppedAt = 0L
            private set
        private fun capture() {
            val (heap, nativeHeap) = memory()
            managed.accumulateAndGet(heap, ::maxOf)
            native.accumulateAndGet(nativeHeap, ::maxOf)
            combined.accumulateAndGet(heap + nativeHeap, ::maxOf)
        }
        override fun run() {
            try {
                while (!isInterrupted) { capture(); sleep(20) }
            } catch (_: InterruptedException) {
                // The sample is complete.
            }
        }
        fun stopSampling() {
            stoppedAt = SystemClock.elapsedRealtimeNanos()
            capture()
            interrupt()
            join(2000)
        }
    }

    private data class Key(val date: String, val created: Long, val id: Long)
    private data class Row(
        val id: Long, val date: LocalDate, val created: Long, val categoryId: Long,
        val category: String, val type: TransactionType, val amount: Long, val note: String
    )
    private data class Fingerprint(val bytes: Long, val sha256: String) {
        fun json() = JSONObject().put("bytes", bytes).put("sha256", sha256)
    }

    companion object {
        private const val PAGE_SIZE = 512
        private const val TARGET = 1L
        private const val OTHER = 2L
        private const val EMPTY = 3L
        private const val OTHER_ROWS = 29
        private const val CURRENCY = "HKD"
        private const val EXPENSE_NAME = "餐饮,\"外出\""
        private const val INCOME_NAME = "工资"
        private const val OTHER_NAME = "其他账本专属"
        private const val CSV_SELECT = """SELECT t.occurredAt, t.type, c.name, t.amountInFen, t.note"""
        private const val FROM = " FROM transactions t JOIN categories c ON c.id = t.categoryId WHERE t.ledgerId = ?"
        private const val ORDER = " ORDER BY t.occurredAt DESC, t.createdAt DESC, t.id ASC"
        private const val PAGE_SELECT = CSV_SELECT + ", t.createdAt, t.id" + FROM
        private const val PAGE_START = PAGE_SELECT + ORDER + " LIMIT $PAGE_SIZE"
        // Mixed sort directions require a strict row-ID comparison in the opposite direction.
        private const val PAGE_AFTER = PAGE_SELECT + """ AND t.occurredAt <= ?
             AND (t.occurredAt < ? OR (t.occurredAt = ? AND (t.createdAt < ? OR (t.createdAt = ? AND t.id > ?))))""" +
            ORDER + " LIMIT $PAGE_SIZE"
        private val baseDate = LocalDate.of(2025, 1, 1)
        private val tiedDate = LocalDate.of(2026, 12, 31)
        private val longNote = "长备注 \"引号\",逗号\r\n🙂".repeat(34)

        private fun rows(ledger: Long, count: Int, allTied: Boolean) = (1..count).asSequence().map { i ->
            val dense = allTied || i <= 1_600
            val income = ledger == TARGET && i % 5 == 0
            val categoryId = when { ledger == OTHER -> 3L; income -> 2L; else -> 1L }
            val name = when (categoryId) { 1L -> EXPENSE_NAME; 2L -> INCOME_NAME; else -> OTHER_NAME }
            val amount = when { ledger == OTHER -> i * 100L; i == 2 -> Long.MAX_VALUE; else -> i * 103L }
            val note = when {
                i % 2 == 0 && i <= 1_600 || i % 31 == 0 -> "$ledger-$i $longNote"
                i % 7 == 0 -> ""
                else -> "$ledger-$i \"备注\",第一行\r\n第二行"
            }
            Row(if (ledger == OTHER) i + 100_000L else i.toLong(),
                if (dense) tiedDate else baseDate.plusDays(i * 17L % 720),
                if (dense) 999 else i % 7L, categoryId, name,
                if (income) TransactionType.INCOME else TransactionType.EXPENSE, amount, note)
        }
        private fun Cursor.writeRow(csv: TransactionCsvWriter) =
            csv.write(getString(0), TransactionType.valueOf(getString(1)), getString(2), getLong(3), getString(4))
        private fun memory(): Pair<Long, Long> {
            val runtime = Runtime.getRuntime()
            return (runtime.totalMemory() - runtime.freeMemory()) to Debug.getNativeHeapAllocatedSize()
        }
        private fun fingerprint(file: File): Fingerprint {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    digest.update(buffer, 0, count)
                }
            }
            return Fingerprint(file.length(), digest.digest().joinToString("") { "%02x".format(it) })
        }
        private inline fun <T> File.useFile(block: (File) -> T): T =
            try { block(this) } finally { ExportSnapshotFile.discard(this) }
    }

    private fun writeResult(name: String, result: JSONObject) =
        File(context.filesDir, name).writeText(result.toString(2), Charsets.UTF_8)
}
