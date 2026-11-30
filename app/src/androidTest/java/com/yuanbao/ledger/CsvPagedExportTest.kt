package com.yuanbao.ledger

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.CSV_PAGE_SIZE
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.TransactionRepository
import com.yuanbao.ledger.domain.writeTransactionCsv
import com.yuanbao.ledger.ui.CsvExportPhase
import com.yuanbao.ledger.ui.CsvExportViewModel
import java.io.File
import java.io.FilterWriter
import java.io.IOException
import java.io.StringWriter
import java.io.Writer
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvPagedExportTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val day = LocalDate.of(2026, 11, 1)

    @Test fun exportKeepsOneSnapshotAcrossConcurrentEdits() = withFixture { db, ledger, other, category ->
        val repo = RoomTransactionRepository(db, db.transactionDao())
        val before = bytes(repo, ledger)
        val otherBefore = bytes(repo, other)
        val atBoundary = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val started = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val intercepted = intercept(repo, note(CSV_PAGE_SIZE)) {
                atBoundary.countDown()
                check(resume.await(15, TimeUnit.SECONDS)) { "Export was not released" }
            }
            withModel(intercepted) { vm ->
                val staging = start(vm, ledger)
                assertTrue(atBoundary.await(10, TimeUnit.SECONDS))
                assertTrue(staging.isFile)
                assertFalse(complete(staging).exists())
                val edit = executor.submit {
                    started.countDown()
                    runBlocking {
                        db.withTransaction {
                            val dbConnection = db.openHelper.writableDatabase
                            dbConnection.execSQL("UPDATE transactions SET occurredAt = ? WHERE ledgerId = ? AND note = ?",
                                arrayOf(day.minusDays(1).toString(), ledger.id, note(1)))
                            dbConnection.execSQL("UPDATE transactions SET occurredAt = ? WHERE ledgerId = ? AND note = ?",
                                arrayOf(day.plusDays(1).toString(), ledger.id, note(CSV_PAGE_SIZE + 1)))
                            dbConnection.execSQL("DELETE FROM transactions WHERE ledgerId = ? AND note = ?",
                                arrayOf(ledger.id, note(CSV_PAGE_SIZE + 2)))
                            db.transactionDao().insert(TransactionEntity(ledgerId = ledger.id, categoryId = category,
                                type = TransactionType.EXPENSE, amountInFen = 325, note = "新增",
                                occurredAt = day.minusDays(1)))
                            dbConnection.execSQL("UPDATE categories SET name = ? WHERE id = ?",
                                arrayOf("改名后的类别", category))
                        }
                    }
                }
                assertTrue(started.await(5, TimeUnit.SECONDS))
                if (Build.VERSION.SDK_INT >= 35) {
                    edit.get(5, TimeUnit.SECONDS)
                    assertEquals(CsvExportPhase.PREPARING, vm.state.value.phase)
                } else {
                    try {
                        edit.get(250, TimeUnit.MILLISECONDS)
                        error("The legacy writer must wait for the export transaction")
                    } catch (_: TimeoutException) {
                        // The fixed snapshot keeps the legacy writer out until the reader is done.
                    }
                }
                resume.countDown()
                await { vm.state.value.phase == CsvExportPhase.READY }
                edit.get(5, TimeUnit.SECONDS)
                assertArrayEquals(before, complete(staging).readBytes())
                assertArrayEquals(otherBefore, bytes(repo, other))
                assertFalse(staging.exists())
                val after = bytes(repo, ledger)
                assertNotEquals(before.decodeToString(), after.decodeToString())
                main { vm.pickerOpened(); vm.documentSelected(null) }
                val next = start(vm, ledger)
                await { vm.state.value.phase == CsvExportPhase.READY }
                assertArrayEquals(after, complete(next).readBytes())
                main { vm.pickerOpened(); vm.documentSelected(null) }
            }
        } finally {
            resume.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    @Test fun failureAfterFirstPageDiscardsStagingAndCanRetry() = withFixture { db, ledger, _, _ ->
        val repo = RoomTransactionRepository(db, db.transactionDao())
        var fail = true
        val intercepted = intercept(repo, note(CSV_PAGE_SIZE + 1)) {
            if (fail) {
                fail = false
                throw IOException("Controlled failure after first page")
            }
        }
        withModel(intercepted) { vm ->
            val failed = start(vm, ledger)
            await { vm.state.value.status == "无法生成CSV，请重试" }
            assertFalse(failed.exists())
            assertFalse(complete(failed).exists())
            assertEquals(CsvExportPhase.IDLE, vm.state.value.phase)
            val retry = start(vm, ledger)
            await { vm.state.value.phase == CsvExportPhase.READY }
            assertArrayEquals(bytes(repo, ledger), complete(retry).readBytes())
            assertFalse(retry.exists())
            main { vm.pickerOpened(); vm.documentSelected(null) }
        }
    }

    private fun intercept(repo: TransactionRepository, at: String, action: () -> Unit): TransactionRepository =
        object : TransactionRepository by repo {
            override fun writeCsvSnapshot(ledgerId: Long, currencyCode: String, output: Writer, checkActive: () -> Unit) {
                val writer = object : FilterWriter(output) {
                    override fun write(str: String, off: Int, len: Int) {
                        super.write(str, off, len)
                        if (len == at.length && str.regionMatches(off, at, 0, len)) action()
                    }
                }
                repo.writeCsvSnapshot(ledgerId, currencyCode, writer, checkActive)
            }
        }

    private fun withFixture(block: (AppDatabase, Ledger, Ledger, Long) -> Unit) {
        val name = "csv-paged-${UUID.randomUUID()}.db"
        val db = AppDatabase.builder(context, name).setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
        try {
            val (ledger, other, category) = runBlocking {
                db.withTransaction {
                    val id = db.ledgerDao().insert(LedgerEntity(name = "导出账本"))
                    val otherId = db.ledgerDao().insert(LedgerEntity(name = "隔离账本"))
                    val category = db.categoryDao().insert(CategoryEntity(ledgerId = id, name = "餐饮",
                        type = TransactionType.EXPENSE, iconKey = "", sortOrder = 0))
                    val otherCategory = db.categoryDao().insert(CategoryEntity(ledgerId = otherId, name = "隔离",
                        type = TransactionType.EXPENSE, iconKey = "", sortOrder = 0))
                    for (i in 1..(CSV_PAGE_SIZE + 7)) {
                        db.transactionDao().insert(TransactionEntity(ledgerId = id, categoryId = category,
                            type = TransactionType.EXPENSE, amountInFen = i.toLong(), note = note(i),
                            occurredAt = day, createdAt = 42, updatedAt = 42))
                    }
                    db.transactionDao().insert(TransactionEntity(ledgerId = id, categoryId = category,
                        type = TransactionType.EXPENSE, amountInFen = 100, note = "同日较早创建",
                        occurredAt = day, createdAt = 41, updatedAt = 41))
                    db.transactionDao().insert(TransactionEntity(ledgerId = otherId, categoryId = otherCategory,
                        type = TransactionType.EXPENSE, amountInFen = 999, note = "隔离数据", occurredAt = day))
                    Triple(Ledger(id, "导出账本", "", 0, "CNY", true),
                        Ledger(otherId, "隔离账本", "", 0, "CNY", false), category)
                }
            }
            block(db, ledger, other, category)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun bytes(repo: TransactionRepository, ledger: Ledger): ByteArray = runBlocking {
        val rows = repo.getAllTransactions(ledger.id)
        StringWriter().also { writeTransactionCsv(rows, it, ledger.currencyCode) }.toString().encodeToByteArray()
    }

    private fun withModel(repo: TransactionRepository, block: (CsvExportViewModel) -> Unit) {
        val store = ViewModelStore()
        lateinit var vm: CsvExportViewModel
        main {
            vm = CsvExportViewModel(context, SavedStateHandle(), repo)
            store.put("csv", vm)
        }
        try {
            block(vm)
        } finally {
            val path = vm.state.value.path
            main { store.clear() }
            if (path != null) {
                val file = File(path)
                file.delete()
                complete(file).delete()
            }
        }
    }

    private fun start(vm: CsvExportViewModel, ledger: Ledger): File {
        lateinit var staging: File
        main {
            vm.prepare(ledger)
            staging = File(requireNotNull(vm.state.value.path))
        }
        return staging
    }

    private fun complete(staging: File) = File(staging.path.removeSuffix(".part"))
    private fun note(index: Int) = "账单-$index"
    private fun main(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
    private fun await(predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (!predicate() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(25)
        assertTrue("CSV export did not reach the expected state", predicate())
    }
}
