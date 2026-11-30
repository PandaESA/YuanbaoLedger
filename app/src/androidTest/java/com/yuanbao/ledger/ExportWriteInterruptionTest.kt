package com.yuanbao.ledger

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.*
import com.yuanbao.ledger.ui.*
import java.io.File
import java.io.Writer
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ExportWriteInterruptionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val control = Uri.parse("content://com.yuanbao.ledger.test.export-control")
    private val files = mutableListOf<File>()
    private val rows = listOf(TransactionDetail(1,1,"餐饮","",TransactionType.EXPENSE,1234567890123456L,"慢写入,\"备注\"\n第二行",LocalDate.of(2026,1,1)))
    private val snapshot get() = reportSnapshotFromRows(YearMonth.of(2026,1),"写入验收","CNY",rows,rows,ReportAchievements(1,1,1),LocalDate.of(2026,1,1))

    @Before fun ready() { compose.waitUntil(30_000) { compose.activity.isStartupComplete }; call("reset") }
    @After fun cleanup() { call("release", extras=Bundle().apply { putBoolean("abort",true) }); call("reset"); files.forEach { it.delete() } }

    @Test fun csvRotationWhileWritingPreservesTheRunningCopy() = rotation("csv")
    @Test fun pngRotationWhileWritingPreservesTheRunningCopy() = rotation("png")
    @Test fun csvFailedWriteRemovesNewPartialDocumentAndAllowsRetry() = failure("csv",false)
    @Test fun pngFailedWriteRemovesNewPartialDocumentAndAllowsRetry() = failure("png",false)
    @Test fun csvProviderRefusingCleanupReportsIncompleteTarget() = failure("csv",true)
    @Test fun pngProviderRefusingCleanupReportsIncompleteTarget() = failure("png",true)

    @Test fun csvCompletedBackgroundWriteRestoresItsOutcome() = completed("csv")
    @Test fun pngCompletedBackgroundWriteRestoresItsOutcome() = completed("png")

    private fun completed(format: String) {
        val source=source(format);val job=model(format,source)
        val checkpoint=checkpoint(job,format)
        val document=document(format,"pause");val id=document.getString("id")!!
        main { job.write(Uri.parse(document.getString("uri"))) }
        await {state(id).getBoolean("blocked")};call("release",id)
        await {job.idle()};main {}
        assertTrue(job.success());assertFalse(source.exists())
        val restored=model(format,source,checkpoint)
        assertTrue("A completed background write must restore success instead of a missing-cache error",restored.success())
        assertEquals("Completed I/O must not run again",1,state(id).getInt("opens"))
    }
    private fun checkpoint(job:Export,format:String):SavedStateHandle {
        lateinit var result:SavedStateHandle
        main { val key=if(format=="csv") CsvExportViewModel.STATE_KEY else MonthlyReportExportViewModel.STATE_KEY
            result=SavedStateHandle(mapOf(key to Bundle(job.handle.get<Bundle>(key)!!))) }
        return result
    }

    private fun rotation(format: String) {
        val source = source(format); val expected = source.readBytes(); val job = model(format,source)
        val document = document(format,"pause"); val id = document.getString("id")!!
        main { job.write(Uri.parse(document.getString("uri"))) }
        await { state(id).getBoolean("blocked") }
        assertFalse(job.idle())
        assertTrue(state(id).getLong("size") in 1 until expected.size.toLong())
        val store = compose.activity.viewModelStore
        compose.activityRule.scenario.recreate()
        assertSame(store,compose.activity.viewModelStore)
        assertFalse(job.idle())
        call("release",id)
        await { job.idle() }; main {}
        assertTrue(job.success())
        assertEquals(hash(expected),state(id).getString("sha256"))
        assertEquals("Rotation must retain one writer",1,state(id).getInt("opens"))
        assertFalse(source.exists())
    }

    private fun failure(format: String, refusesDelete: Boolean) {
        val source = source(format); val job = model(format,source)
        val document = document(format,if(refusesDelete) "fail_no_delete" else "fail")
        val id = document.getString("id")!!
        val checkpoint = checkpoint(job,format)
        main { job.write(Uri.parse(document.getString("uri"))) }
        await { job.idle() }; main {}
        assertFalse(job.success())
        if(refusesDelete) {
            assertTrue(state(id).getBoolean("exists"))
            assertTrue(job.status().orEmpty().contains("目标文件可能不完整"))
        } else {
            assertTrue("Failed export must remove its newly created partial document",state(id).getBoolean("deleted"))
            assertFalse(state(id).getBoolean("exists"))
        }
        assertFalse(source.exists())
        val restored=model(format,source,checkpoint)
        assertEquals(job.status(),restored.status())
        assertTrue(restored.idle())
        main { restored.retry() }; await { restored.ready() }
        val retrySource = File(restored.path()!!).also { files += it }; val expected = retrySource.readBytes()
        val retryDocument = document(format,"normal")
        main { restored.picker(); restored.write(Uri.parse(retryDocument.getString("uri"))) }
        await { restored.idle() }; main {}
        assertTrue(restored.success())
        assertEquals(hash(expected),state(retryDocument.getString("id")!!).getString("sha256"))
        assertFalse(retrySource.exists())
    }

    private fun source(format: String): File {
        return if(format=="png") MonthlyReportImage.createFile(context,snapshot).also { files += it }
        else File.createTempFile("write-test-",".csv",File(context.cacheDir,"csv_exports").apply { mkdirs() }).also { file ->
            file.bufferedWriter(Charsets.UTF_8).use { writeTransactionCsv(rows,it) }; files += file
        }
    }
    private data class Export(val model: ViewModel,val write:(Uri)->Unit,val idle:()->Boolean,val success:()->Boolean,
        val status:()->String?,val retry:()->Unit,val ready:()->Boolean,val picker:()->Unit,val path:()->String?,val handle:SavedStateHandle)
    private fun model(format:String,source:File,saved:SavedStateHandle?=null):Export {
        lateinit var result:Export
        main {
            val key=if(format=="csv") CsvExportViewModel.STATE_KEY else MonthlyReportExportViewModel.STATE_KEY
            val handle=saved?:SavedStateHandle(mapOf(key to Bundle().apply {
                putString("phase","PICKING");putString("path",source.absolutePath);putString("filename","test.$format");putString("month","2026-01")
            }))
            if(format=="csv") {
                val vm=CsvExportViewModel(context,handle,RowsRepository(rows))
                result=Export(vm,vm::documentSelected,{vm.state.value.phase==CsvExportPhase.IDLE},{vm.state.value.status=="账单已导出"},
                    {vm.state.value.status},{vm.prepare(Ledger(1,"写入验收","",0,"CNY",true))},{vm.state.value.phase==CsvExportPhase.READY},vm::pickerOpened,{vm.state.value.path},handle)
            } else {
                val vm=MonthlyReportExportViewModel(context.applicationContext as Application,handle)
                result=Export(vm,vm::documentSelected,{vm.state.value.phase==ReportExportPhase.IDLE},{vm.state.value.status=="报告图片已保存"},
                    {vm.state.value.status},{vm.prepare(snapshot.toSummary(),false)},{vm.state.value.phase==ReportExportPhase.READY_SAVE},vm::pickerOpened,{vm.state.value.path},handle)
            }
            compose.activity.viewModelStore.put("write-interruption-$format",result.model)
        }
        return result
    }
    private fun document(format: String, mode: String) = call("create",mode,Bundle().apply {
        putString("name","write-test-$format");putString("mime",if(format=="png") "image/png" else "text/csv")
    })
    private fun state(id: String): JSONObject {
        val all=JSONObject(call("state").getString("json")!!).getJSONArray("documents")
        return (0 until all.length()).map {all.getJSONObject(it)}.single {it.getString("id")==id}
    }
    private fun call(method: String,arg: String?=null,extras: Bundle?=null) = context.contentResolver.call(control,method,arg,extras)!!
    private fun await(predicate: ()->Boolean) {
        val end=SystemClock.uptimeMillis()+15_000
        while(!predicate() && SystemClock.uptimeMillis()<end) SystemClock.sleep(50)
        assertTrue("Timed out waiting for controlled export write",predicate())
    }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it.toInt() and 255)}
    private fun main(action: ()->Unit)=InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
    private class RowsRepository(private val rows:List<TransactionDetail>):TransactionRepository {
        override fun observeTransaction(ledgerId:Long,transactionId:Long):Nothing=error("unused")
        override suspend fun updateTransaction(transactionId:Long,input:TransactionInput):Nothing=error("unused")
        override suspend fun deleteTransaction(ledgerId:Long,transactionId:Long):Nothing=error("unused")
        override suspend fun getAllTransactions(ledgerId:Long):Nothing=error("unused")
        override fun writeCsvSnapshot(ledgerId: Long, currencyCode: String, output: Writer, checkActive: () -> Unit) {
            writeTransactionCsv(rows, output, currencyCode)
        }
        override fun observeDayCounts(ledgerId:Long,end:LocalDate):Nothing=error("unused")
        override fun observeYearSummaries(ledgerId:Long):Nothing=error("unused")
        override fun observeTransactions(ledgerId:Long,start:LocalDate,end:LocalDate):Nothing=error("unused")
        override fun observeMemoHistory(ledgerId:Long,categoryId:Long):Nothing=error("unused")
        override suspend fun addTransaction(input:TransactionInput):Nothing=error("unused")
    }
}
