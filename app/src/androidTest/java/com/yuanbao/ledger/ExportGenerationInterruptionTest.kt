package com.yuanbao.ledger

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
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
import java.io.IOException
import java.io.OutputStream
import java.io.StringWriter
import java.io.Writer
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ExportGenerationInterruptionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val files = mutableListOf<File>()
    private val keys = mutableListOf<String>()
    private val releases = mutableListOf<() -> Unit>()
    private val rows = listOf(TransactionDetail(1,1,"餐饮","",TransactionType.EXPENSE,1234567890123456L,"生成, \"快照\"\n第二行",LocalDate.of(2026,1,1)))
    private val snapshot get() = reportSnapshotFromRows(YearMonth.of(2026,1),"生成验收","CNY",rows,rows,ReportAchievements(1,1,1),LocalDate.of(2026,1,1))
    private val ledger = Ledger(41,"生成验收","",0,"CNY",true)

    @Before fun ready() { compose.waitUntil(30_000) { compose.activity.isStartupComplete } }
    @After fun cleanup() {
        releases.forEach { it() }
        main { keys.forEach { compose.activity.viewModelStore.put(it,object:ViewModel(){}) } }
        files.forEach { it.delete() }
    }

    @Test fun interruptedCsvGenerationRemovesItsPartialSnapshot() = interrupted("csv",true)
    @Test fun interruptedPngGenerationRemovesItsPartialSnapshot() = interrupted("png",true)
    @Test fun interruptedStagedCsvIsCleanedAndCanBeRetried() = interrupted("csv",false)
    @Test fun interruptedStagedPngIsCleanedAndCanBeRetried() = interrupted("png",false)

    @Test fun csvRotationDuringQueryPreservesOneGenerationAndTheOriginalRows() {
        val gate=CountDownLatch(1);releases+={gate.countDown()}
        val repository=RowsRepository().apply { blocked=gate }
        val job=csv(repository)
        val staging=start(job)
        assertTrue(repository.entered.await(15,TimeUnit.SECONDS))
        assertTrue(job.generating());assertFalse(File(staging.path.removeSuffix(".part")).exists())
        val store=compose.activity.viewModelStore
        compose.activityRule.scenario.recreate()
        assertSame(store,compose.activity.viewModelStore)
        main {repository.data=emptyList();job.retry()}
        assertEquals(1,repository.calls.get());assertTrue(job.generating())
        gate.countDown();await {job.ready()}
        assertArrayEquals(csvBytes(),File(job.path()!!).readBytes())
        assertFalse(staging.exists());assertEquals(1,repository.calls.get())
    }

    @Test fun pngRotationDuringRenderingPreservesOneWriterAndItsBytes() {
        val entered=CountDownLatch(1);val gate=CountDownLatch(1);releases+={gate.countDown()}
        val calls=AtomicInteger()
        val job=png(renderer={report,output ->
            calls.incrementAndGet();MonthlyReportImage.write(report,output);entered.countDown()
            check(gate.await(15,TimeUnit.SECONDS)) {"Render gate timed out"}
        })
        val staging=start(job)
        assertTrue(entered.await(15,TimeUnit.SECONDS));val bytes=staging.readBytes()
        assertTrue(bytes.isNotEmpty());assertFalse(File(staging.path.removeSuffix(".part")).exists())
        val store=compose.activity.viewModelStore
        compose.activityRule.scenario.recreate();assertSame(store,compose.activity.viewModelStore)
        main {job.retry()};assertTrue(job.generating());assertEquals(1,calls.get())
        gate.countDown();await {job.ready()}
        val complete=File(job.path()!!)
        assertArrayEquals(bytes,complete.readBytes());assertFalse(staging.exists());assertPng(complete)
    }

    @Test fun csvQueryFailureCleansItsOperationAndAllowsRetry() {
        val repository=RowsRepository().apply {failures=1};val job=csv(repository)
        val staging=start(job);await {job.status()=="无法生成CSV，请重试"}
        assertFalse(staging.exists());assertFalse(File(staging.path.removeSuffix(".part")).exists())
        start(job);await {job.ready()}
        assertArrayEquals(csvBytes(),File(job.path()!!).readBytes());assertEquals(2,repository.calls.get())
    }

    @Test fun pngRenderFailureRemovesPartialOutputAndAllowsRetry() {
        val calls=AtomicInteger()
        val job=png(renderer={report,output ->
            if(calls.incrementAndGet()==1) {output.write(byteArrayOf(137.toByte(),80,78,71));throw IOException("Controlled render failure")}
            MonthlyReportImage.write(report,output)
        })
        val staging=start(job);await {job.status()=="无法导出报告图片，请重试"}
        assertFalse(staging.exists());assertFalse(File(staging.path.removeSuffix(".part")).exists())
        start(job);await {job.ready()};assertPng(File(job.path()!!));assertEquals(2,calls.get())
    }

    @Test fun completedCsvRestoresFromAnOlderPreparingCheckpointWithoutRequery() {
        val file=target("csv");ExportSnapshotFile.create(file) {it.write(csvBytes())}
        val repository=RowsRepository().apply {failures=1}
        val job=csv(repository,state("csv",ExportSnapshotFile.pending(file)))
        assertTrue(job.ready());assertEquals(file.absolutePath,job.path())
        assertArrayEquals(csvBytes(),file.readBytes());assertEquals(0,repository.calls.get())
    }
    @Test fun completedPngRestoresItsSaveActionWithoutRenderingAgain() = completedPng(false)
    @Test fun completedPngRestoresItsShareActionWithoutRenderingAgain() = completedPng(true)

    @Test fun restoredGenerationNeverDeletesFilesOutsideItsOwnCacheDirectory() {
        for(format in listOf("csv","png")) {
            val outside=File.createTempFile("generation-outside-",".$format.part",context.filesDir).also {it.writeText("KEEP");files+=it}
            val job=if(format=="csv") csv(handle=state(format,outside)) else png(handle=state(format,outside))
            assertEquals(interruptedMessage(format),job.status());assertEquals("KEEP",outside.readText())
        }
    }

    private fun interrupted(format:String,legacy:Boolean) {
        val file=target(format);file.parentFile!!.mkdirs()
        val partial=if(legacy) file else ExportSnapshotFile.pending(file)
        partial.writeBytes(byteArrayOf(1,2,3))
        val unrelated=target(format).also {it.writeText("KEEP")}
        val job=if(format=="csv") csv(handle=state(format,partial)) else png(handle=state(format,partial))
        assertFalse("Interrupted generation must remove its own partial snapshot",partial.exists())
        assertFalse(file.exists());assertEquals("KEEP",unrelated.readText())
        assertEquals(interruptedMessage(format),job.status())
        if(!legacy) {start(job);await {job.ready()};if(format=="png") assertPng(File(job.path()!!)) else assertArrayEquals(csvBytes(),File(job.path()!!).readBytes())}
    }
    private fun completedPng(share:Boolean) {
        val file=target("png");ExportSnapshotFile.create(file) {MonthlyReportImage.write(snapshot,it)}
        val bytes=file.readBytes();val calls=AtomicInteger()
        val job=png(handle=state("png",ExportSnapshotFile.pending(file),share),renderer={_,_ ->calls.incrementAndGet();error("Do not rerender a completed snapshot")})
        val vm=job.model as MonthlyReportExportViewModel
        assertEquals(if(share) ReportExportPhase.READY_SHARE else ReportExportPhase.READY_SAVE,vm.state.value.phase)
        assertEquals(share,vm.state.value.shareRequested);assertEquals("2026-01",vm.state.value.month)
        assertEquals(file.absolutePath,job.path());assertArrayEquals(bytes,file.readBytes());assertEquals(0,calls.get())
    }
    private data class Export(val model:ViewModel,val generating:()->Boolean,val ready:()->Boolean,val path:()->String?,val status:()->String?,val retry:()->Unit)
    private fun csv(repository:RowsRepository=RowsRepository(),handle:SavedStateHandle=SavedStateHandle()):Export {
        lateinit var result:Export
        main {
            val vm=CsvExportViewModel(context,handle,repository);register(vm)
            result=Export(vm,{vm.state.value.phase==CsvExportPhase.PREPARING},{vm.state.value.phase==CsvExportPhase.READY},{vm.state.value.path},{vm.state.value.status},{vm.prepare(ledger)})
        }
        return result
    }
    private fun png(handle:SavedStateHandle=SavedStateHandle(),renderer:(MonthlyReportSummary,OutputStream)->Unit=MonthlyReportImage::write):Export {
        lateinit var result:Export
        main {
            val vm=MonthlyReportExportViewModel(context.applicationContext as Application,handle,renderer);register(vm)
            result=Export(vm,{vm.state.value.phase==ReportExportPhase.GENERATING},{vm.state.value.phase in listOf(ReportExportPhase.READY_SAVE,ReportExportPhase.READY_SHARE)},{vm.state.value.path},{vm.state.value.status},{vm.prepare(snapshot.toSummary(),false)})
        }
        return result
    }
    private fun register(model:ViewModel) { val key="generation-test-${keys.size}";keys+=key;compose.activity.viewModelStore.put(key,model) }
    private fun start(job:Export):File {
        lateinit var path:String
        main {job.retry();path=job.path()!!}
        return File(path).also {files+=it;files+=File(path.removeSuffix(".part"))}
    }
    private fun target(format:String):File = ExportSnapshotFile.target(context,if(format=="csv") "csv_exports" else "monthly_reports","generation-test-",format).also {files+=it;files+=ExportSnapshotFile.pending(it)}
    private fun state(format:String,path:File,share:Boolean=false)=SavedStateHandle(mapOf((if(format=="csv") CsvExportViewModel.STATE_KEY else MonthlyReportExportViewModel.STATE_KEY) to Bundle().apply {
        putString("phase",if(format=="csv") "PREPARING" else "GENERATING");putString("path",path.absolutePath)
        putString("filename","generation.$format");putString("month","2026-01");putBoolean("shareRequested",share)
    }))
    private fun interruptedMessage(format:String)=if(format=="csv") "CSV生成已中断，请重新导出" else "图片生成已中断，请重新导出"
    private fun csvBytes()=StringWriter().also {writeTransactionCsv(rows,it)}.toString().toByteArray(Charsets.UTF_8)
    private fun assertPng(file:File) { val options=BitmapFactory.Options().apply {inJustDecodeBounds=true};BitmapFactory.decodeFile(file.path,options);assertEquals(1080,options.outWidth);assertTrue(options.outHeight>0) }
    private fun await(predicate:()->Boolean) {
        val end=SystemClock.uptimeMillis()+15_000
        while(!predicate() && SystemClock.uptimeMillis()<end) SystemClock.sleep(50)
        assertTrue("Timed out waiting for controlled generation",predicate())
    }
    private fun main(action:()->Unit)=InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
    private inner class RowsRepository:TransactionRepository {
        val calls=AtomicInteger();val entered=CountDownLatch(1)
        @Volatile var data=rows
        @Volatile var failures=0
        var blocked:CountDownLatch?=null
        override fun observeTransaction(ledgerId:Long,transactionId:Long):Nothing=error("unused")
        override suspend fun updateTransaction(transactionId:Long,input:TransactionInput):Nothing=error("unused")
        override suspend fun deleteTransaction(ledgerId:Long,transactionId:Long):Nothing=error("unused")
        override suspend fun getAllTransactions(ledgerId:Long):Nothing=error("unused")
        override fun writeCsvSnapshot(ledgerId: Long, currencyCode: String, output: Writer, checkActive: () -> Unit) {
            calls.incrementAndGet()
            val original=data.toList()
            entered.countDown()
            blocked?.let { check(it.await(15,TimeUnit.SECONDS)) { "CSV query gate timed out" } }
            if(failures>0) {failures--;throw IOException("Controlled query failure")}
            writeTransactionCsv(original, output, currencyCode)
        }
        override fun observeDayCounts(ledgerId:Long,end:LocalDate):Nothing=error("unused")
        override fun observeYearSummaries(ledgerId:Long):Nothing=error("unused")
        override fun observeTransactions(ledgerId:Long,start:LocalDate,end:LocalDate):Nothing=error("unused")
        override fun observeMemoHistory(ledgerId:Long,categoryId:Long):Nothing=error("unused")
        override suspend fun addTransaction(input:TransactionInput):Nothing=error("unused")
    }
}
