package com.yuanbao.ledger

import android.app.Application
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.compose.runtime.mutableStateOf
import com.yuanbao.ledger.ui.MonthlyReportExportViewModel
import com.yuanbao.ledger.ui.rememberMonthlyReportExport
import com.yuanbao.ledger.ui.ReportExportPhase
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.ReportAchievements
import com.yuanbao.ledger.domain.TransactionDetail
import com.yuanbao.ledger.ui.MonthlyReportActions
import com.yuanbao.ledger.ui.MonthlyReportImage
import com.yuanbao.ledger.domain.MonthlyReportSnapshot
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MonthlyReportExportTest {
    @get:Rule val composeRule = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val testFiles = mutableListOf<File>()
    private val modelStores = mutableListOf<ViewModelStore>()

    @After fun removeTestFiles() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync { modelStores.forEach { it.clear() } }
        testFiles.forEach { it.delete() }
    }

    @Test fun rendersFullPngAndSharesOnlyTheReportWithReadAccess() {
        val file = MonthlyReportImage.createFile(context, snapshot()).also { testFiles += it }
        assertPng(file)
        val intent = MonthlyReportImage.shareIntent(context, file)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("image/png", intent.type)
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("content", uri.scheme)
        assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        context.contentResolver.openInputStream(uri)!!.use { assertEquals(137, it.read()) }
        val provider = context.packageManager.resolveContentProvider("${context.packageName}.report-files", 0)!!
        assertFalse(provider.exported)
        val unrelated = File.createTempFile("unrelated-", ".txt", context.cacheDir).also { testFiles += it }
        try {
            FileProvider.getUriForFile(context, "${context.packageName}.report-files", unrelated)
            fail("Only the report cache subdirectory should be shared")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun saveButtonWritesTheGeneratedPngToTheChosenDocument() {
        val destination = destination()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.report-files", destination)
        val registry = showActions(Activity.RESULT_OK, uri)
        composeRule.onNodeWithText("保存图片").performClick()
        waitForStatus("报告图片已保存")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, registry.request!!.action)
        assertEquals("image/png", registry.request!!.type)
        assertEquals("2026-01-月账单.png", registry.request!!.getStringExtra(Intent.EXTRA_TITLE))
        assertPng(destination)
        composeRule.onNodeWithText("保存图片").assertIsEnabled()
    }

    @Test fun cancellingDocumentSelectionLeavesNoPartialFileAndAllowsRetry() {
        val destination = destination()
        showActions(Activity.RESULT_CANCELED, null)
        composeRule.onNodeWithText("保存图片").performClick()
        waitForStatus("已取消保存")
        assertEquals(0L, destination.length())
        composeRule.onNodeWithText("保存图片").assertIsEnabled()
    }

    @Test fun writeFailureIsReportedAndAllowsRetry() {
        showActions(Activity.RESULT_OK, Uri.parse("content://missing.report.provider/result.png"))
        composeRule.onNodeWithText("保存图片").performClick()
        waitForStatus("保存失败，请重试")
        assertTrue(composeRule.onAllNodesWithText("报告图片已保存").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("保存图片").assertIsEnabled()
    }

    @Test fun restoredPendingSaveWritesOriginalPngAfterDisplayedMonthChanges() {
        val target = destination()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.report-files", target)
        val handle = SavedStateHandle()
        val store = ViewModelStore().also { modelStores += it }
        val active = mutableStateOf<MonthlyReportExportViewModel?>(null)
        val report = mutableStateOf(snapshot())
        composeRule.runOnIdle {
            active.value = MonthlyReportExportViewModel(context.applicationContext as Application, handle)
            store.put("export", active.value!!)
        }
        val registry = ExportRegistry(context, Activity.RESULT_OK, uri, deferred = true)
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme { MonthlyReportActions(report.value.toSummary(), rememberMonthlyReportExport(active.value!!)) }
            }
        }
        composeRule.onNodeWithText("保存图片").performClick()
        composeRule.waitUntil(10_000) { registry.request != null }
        assertEquals(ReportExportPhase.PICKING, active.value!!.state.value.phase)
        val original = File(active.value!!.state.value.path!!).also { testFiles += it }
        val bytes = original.readBytes()
        val restored = SavedStateHandle(mapOf(MonthlyReportExportViewModel.STATE_KEY to Bundle(handle.get<Bundle>(MonthlyReportExportViewModel.STATE_KEY)!!)))
        composeRule.runOnIdle {
            store.clear()
            active.value = MonthlyReportExportViewModel(context.applicationContext as Application, restored)
            store.put("export", active.value!!)
            report.value = snapshot().copy(month = YearMonth.of(2025, 12))
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { registry.respond() }
        waitForStatus("报告图片已保存")
        assertArrayEquals(bytes, target.readBytes())
        assertFalse(original.exists())
        assertEquals("The pending picker must not be launched again after restoration", 1, registry.launchCount)
        composeRule.onNodeWithText("保存图片").assertIsEnabled()
    }

    @Test fun missingCachedPngAfterRestorationReportsRetryInsteadOfSuccess() {
        val missing = destination().also { it.delete() }
        val model = restoredModel("PICKING", missing.absolutePath)
        composeRule.setContent { MaterialTheme { MonthlyReportActions(snapshot().toSummary(), rememberMonthlyReportExport(model)) } }
        waitForStatus("临时报告已失效，请重新导出")
        composeRule.onNodeWithText("保存图片").assertIsEnabled()
        composeRule.runOnIdle { model.documentSelected(Uri.parse("content://missing.report.provider/should-not-write.png")) }
        assertEquals(ReportExportPhase.IDLE, model.state.value.phase)
        assertTrue(composeRule.onAllNodesWithText("报告图片已保存").fetchSemanticsNodes().isEmpty())
    }

    @Test fun interruptedGenerationAfterRestorationOffersRetry() {
        val model = restoredModel("GENERATING", null)
        composeRule.setContent { MaterialTheme { MonthlyReportActions(snapshot().toSummary(), rememberMonthlyReportExport(model)) } }
        waitForStatus("图片生成已中断，请重新导出")
        composeRule.onNodeWithText("保存图片").assertIsEnabled()
    }

    private fun restoredModel(phase: String, path: String?): MonthlyReportExportViewModel {
        val handle = SavedStateHandle(mapOf(MonthlyReportExportViewModel.STATE_KEY to Bundle().apply {
            putString("phase", phase); putString("path", path); putString("filename", "report.png")
        }))
        lateinit var model: MonthlyReportExportViewModel
        composeRule.runOnIdle {
            model = MonthlyReportExportViewModel(context.applicationContext as Application, handle)
            modelStores += ViewModelStore().apply { put("export", model) }
        }
        return model
    }

    private fun waitForStatus(text: String) {
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithText(text, substring = false).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun destination(): File {
        val directory = File(context.cacheDir, "monthly_reports").apply { mkdirs() }
        return File.createTempFile("test-destination-", ".png", directory).also { testFiles += it }
    }

    private fun assertPng(file: File) {
        assertArrayEquals(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10), file.inputStream().use { stream -> ByteArray(8).also { assertEquals(8, stream.read(it)) } })
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        assertEquals(1080, options.outWidth)
        assertTrue(options.outHeight > 2500)
    }

    private fun showActions(resultCode: Int, uri: Uri?): ExportRegistry {
        val registry = ExportRegistry(context, resultCode, uri)
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme { MonthlyReportActions(snapshot().toSummary()) }
            }
        }
        return registry
    }

    private class ExportRegistry(val context: Context, val resultCode: Int, val uri: Uri?, val deferred: Boolean = false) : ActivityResultRegistry() {
        var request: Intent? = null
        var launchCount = 0
        private var pendingCode = -1
        fun respond() { check(pendingCode >= 0); dispatchResult(pendingCode, resultCode, uri?.let { Intent().setData(it) }) }
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            request = contract.createIntent(context, input)
            pendingCode = requestCode
            launchCount++
            if (!deferred) respond()
        }
    }

    private fun snapshot(): MonthlyReportSnapshot {
        val date = LocalDate.of(2026, 1, 1)
        val rows = (1L..8L).map { TransactionDetail(it, it, "类别$it", "", TransactionType.EXPENSE, it * 101, "", date) } +
            TransactionDetail(9, 9, "工资", "", TransactionType.INCOME, 99900, "", date)
        val previous = TransactionDetail(10, 1, "类别1", "", TransactionType.EXPENSE, 10000, "", date.minusDays(1))
        return reportSnapshotFromRows(YearMonth.from(date), "测试账本", "USD", rows, rows + previous, ReportAchievements(2, 2, 10), date)
    }
}
