package com.yuanbao.ledger

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.*
import com.yuanbao.ledger.ui.CsvExportPhase
import com.yuanbao.ledger.ui.CsvExportViewModel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.Writer
import java.time.LocalDate

class CsvExportStateTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val files = mutableListOf<File>()
    private val stores = mutableListOf<ViewModelStore>()
    private val ledger = Ledger(41L, "测试账本", "", 0L, "CNY", true)
    private val repository = RowsRepository()

    @After fun cleanup() { main { stores.forEach { it.clear() } }; files.forEach { it.delete() } }

    @Test fun restoredSelectionWritesOriginalSnapshotWithoutRequeryOrDuplicatePreparation() {
        val handle = SavedStateHandle()
        val first = model(handle)
        main { first.prepare(ledger); first.prepare(ledger.copy(id = 42L, name = "另一本账本")) }
        val source = readyFile(first)
        val original = source.readBytes()
        main { first.pickerOpened() }
        val saved = snapshot(handle)
        main { stores.last().clear(); repository.rows = listOf(repository.rows.single().copy(note = "CHANGED_AFTER_PICKER")) }
        val restored = model(saved)
        assertEquals(CsvExportPhase.PICKING, restored.state.value.phase)
        val destination = destination()
        main { restored.documentSelected(destination.second) }
        waitPhase(restored, CsvExportPhase.IDLE)
        assertEquals("账单已导出", restored.state.value.status)
        assertArrayEquals(original, destination.first.readBytes())
        assertFalse(source.exists())
        assertEquals(1, repository.calls)
        assertEquals(41L, repository.requestedLedger)
    }

    @Test fun missingCachedSnapshotIsRetryableAndNeverReportsSuccess() {
        val handle = SavedStateHandle()
        val first = model(handle)
        main { first.prepare(ledger) }
        val source = readyFile(first)
        main { first.pickerOpened() }
        val saved = snapshot(handle)
        assertTrue(source.delete())
        val restored = model(saved)
        assertEquals(CsvExportPhase.IDLE, restored.state.value.phase)
        assertEquals("临时CSV已失效，请重新导出", restored.state.value.status)
        main { restored.documentSelected(Uri.parse("content://missing.csv.provider/never-written.csv")) }
        assertEquals("临时CSV已失效，请重新导出", restored.state.value.status)
        main { restored.prepare(ledger) }
        assertTrue(readyFile(restored).length() > 0)
    }

    @Test fun writeFailureRemovesSnapshotAndPermitsNewExport() {
        val model = model()
        main { model.prepare(ledger) }
        val source = readyFile(model)
        main { model.pickerOpened(); model.documentSelected(Uri.parse("content://missing.csv.provider/write-failure.csv")) }
        waitPhase(model, CsvExportPhase.IDLE)
        assertEquals("导出失败，请重试", model.state.value.status)
        assertFalse(source.exists())
        main { model.prepare(ledger) }
        assertTrue(readyFile(model).length() > 0)
        assertEquals(2, repository.calls)
    }

    @Test fun interruptedPreparationAfterRestoreDoesNotLeaveExportDisabled() {
        val saved = SavedStateHandle(mapOf(CsvExportViewModel.STATE_KEY to Bundle().apply { putString("phase", "PREPARING") }))
        val model = model(saved)
        assertEquals(CsvExportPhase.IDLE, model.state.value.phase)
        assertEquals("CSV生成已中断，请重新导出", model.state.value.status)
        main { model.prepare(ledger) }
        assertTrue(readyFile(model).length() > 0)
    }

    private fun model(handle: SavedStateHandle = SavedStateHandle()): CsvExportViewModel {
        lateinit var result: CsvExportViewModel
        main { result = CsvExportViewModel(context, handle, repository); stores += ViewModelStore().apply { put("csv", result) } }
        return result
    }
    private fun snapshot(handle: SavedStateHandle) = SavedStateHandle(mapOf(CsvExportViewModel.STATE_KEY to Bundle(handle.get<Bundle>(CsvExportViewModel.STATE_KEY)!!)))
    private fun readyFile(model: CsvExportViewModel): File {
        waitPhase(model, CsvExportPhase.READY)
        return File(model.state.value.path!!).also { files += it }
    }
    private fun destination(): Pair<File, Uri> {
        val directory = File(context.cacheDir, "monthly_reports").apply { mkdirs() }
        val file = File.createTempFile("test-csv-destination-", ".csv", directory).also { files += it }
        return file to FileProvider.getUriForFile(context, "${context.packageName}.report-files", file)
    }
    private fun waitPhase(model: CsvExportViewModel, phase: CsvExportPhase) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (model.state.value.phase != phase && SystemClock.uptimeMillis() < end) SystemClock.sleep(20)
        assertEquals(phase, model.state.value.phase)
    }
    private fun main(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private class RowsRepository : TransactionRepository {
        override fun observeTransaction(ledgerId: Long, transactionId: Long): Nothing = error("unused")
        override suspend fun updateTransaction(transactionId: Long, input: TransactionInput): Nothing = error("unused")
        override suspend fun deleteTransaction(ledgerId: Long, transactionId: Long): Nothing = error("unused")
        var calls = 0
        var requestedLedger = 0L
        var rows = listOf(TransactionDetail(1L, 2L, "餐饮", "", TransactionType.EXPENSE, 1234567890123456L, "中文,\"引号\"\n换行", LocalDate.of(2024,12,31)))
        override suspend fun getAllTransactions(ledgerId: Long): Nothing = error("unused")
        override fun writeCsvSnapshot(ledgerId: Long, currencyCode: String, output: Writer, checkActive: () -> Unit) {
            calls++
            requestedLedger = ledgerId
            writeTransactionCsv(rows, output, currencyCode)
        }
        override fun observeDayCounts(ledgerId: Long, end: LocalDate): Nothing = error("unused")
        override fun observeYearSummaries(ledgerId: Long): Nothing = error("unused")
        override fun observeTransactions(ledgerId: Long, start: LocalDate, end: LocalDate): Nothing = error("unused")
        override fun observeMemoHistory(ledgerId: Long, categoryId: Long): Nothing = error("unused")
        override suspend fun addTransaction(input: TransactionInput): Nothing = error("unused")
    }
}
