package com.yuanbao.ledger

import android.app.Application
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.data.repository.RoomBillReportRepository
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.domain.*
import com.yuanbao.ledger.ui.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

private const val SESSION_PSS_INTERVAL_MS = 500L
private const val EXPORT_PSS_INTERVAL_MS = 50L

/** Compiled only with -PperformanceBaseline=true. Never discovered by ordinary builds. */
class LargeLedgerPerformanceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val args get() = InstrumentationRegistry.getArguments()
    private lateinit var db: AppDatabase
    private lateinit var repo: RoomTransactionRepository
    private lateinit var vm: LedgerViewModel
    private var originalLedger = 0L
    private val created = mutableListOf<Long>()
    private val files = mutableListOf<File>()
    private val measurements = JSONArray()
    private val datasets = JSONArray()
    private val month = YearMonth.now()
    private val runLabel get() = args.getString("baselineRun", "run1")!!
    private val repetitions get() = args.getString("baselineRepeats", "5")!!.toInt().also { require(it in 1..10) }

    @Test fun recordLargeLedgerBaseline() {
        check(Build.VERSION.SDK_INT >= 31) { "This measurement harness requires API 31+" }
        require(runLabel.matches(Regex("[a-zA-Z0-9_-]+")))
        ui.waitUntil(30_000) { ui.activity.isStartupComplete }
        main { vm = ViewModelProvider(ui.activity)[LedgerViewModel::class.java] }
        db = AppDatabase.builder(app, "yuanbao-ledger.db").build()
        repo = RoomTransactionRepository(db, db.transactionDao())
        originalLedger = io { requireNotNull(db.ledgerDao().getSelected()).id }
        val before = fingerprint()
        val result = JSONObject().put("run", runLabel).put("api", Build.VERSION.SDK_INT)
            .put("device", Build.MODEL).put("buildType", BuildConfig.BUILD_TYPE)
            .put("repetitions", repetitions).put("managedHeapSampleIntervalMs", 20)
            .put("harnessVersion", 2)
            .put("pssSampling", "before/after only, outside elapsed interval")
            .put("scope", "Debug instrumented process; warm app/DB; no cold-storage or physical-device claim")
            .put("measurements", measurements).put("datasets", datasets)
        var passed = false
        try {
            for ((size, dense) in listOf(1000 to false, 10000 to false, 50000 to false, 10000 to true)) {
                val fixture = seed(size, dense)
                datasets.put(fixture.description())
                dataMeasurements(fixture)
                csvMeasurements(fixture)
                if (size >= 10000) uiMeasurements(fixture)
                restoreSelection()
                remove(fixture.id)
            }
            result.put("queryPlans", queryPlans())
            passed = true
        } finally {
            try {
                restoreSelection()
                created.toList().forEach(::remove)
                files.forEach { it.delete() }
                val after = fingerprint()
                result.put("originalDataBefore", before).put("originalDataAfter", after)
                    .put("originalDataUnchanged", before == after)
                    .put("originalSelectionRestored", io { db.ledgerDao().getSelected()?.id } == originalLedger)
                assertEquals("Existing data must be preserved", before, after)
                result.put("passed", passed)
            } finally {
                File(app.filesDir, "performance-baseline").apply { mkdirs() }
                    .resolve("$runLabel.json").writeText(result.toString(2))
                db.close()
            }
        }
    }

    @Test fun measureCsvSnapshotReadiness() {
        ui.waitUntil(30_000) { ui.activity.isStartupComplete }
        val databaseName = "csv-snapshot-readiness-${UUID.randomUUID()}.db"
        db = AppDatabase.builder(app, databaseName).build()
        repo = RoomTransactionRepository(db, db.transactionDao())
        val fixture: Fixture
        try {
            fixture = seed(10_000, dense = false)
            csvMeasurements(fixture)
        } finally {
            try {
                for (file in files) check(!file.exists() || file.delete())
            } finally {
                db.close()
                check(app.deleteDatabase(databaseName))
            }
        }
        File(app.filesDir, "csv-snapshot-readiness.json").writeText(
            JSONObject().put("api", Build.VERSION.SDK_INT).put("fixture", fixture.description())
                .put("warmupsExcluded", 1).put("repetitions", repetitions)
                .put("measurements", measurements).put("contentVerified", true).put("fixtureRemoved", true)
                .toString(2)
        )
    }

    @Test fun measureRepeatedLedgerSession() {
        val rounds = args.getString("sessionRounds", "30")!!.toInt().also { require(it in 2..60) }
        val pauseMs = args.getString("sessionPauseMs", "10000")!!.toLong().also { require(it in 0..30000) }
        val idleMs = args.getString("sessionIdleMs", "60000")!!.toLong().also { require(it in 1000..120000) }
        require(runLabel.matches(Regex("[a-zA-Z0-9_-]+")))
        ui.waitUntil(30_000) { ui.activity.isStartupComplete }
        main { vm = ViewModelProvider(ui.activity)[LedgerViewModel::class.java] }
        db = AppDatabase.builder(app, "yuanbao-ledger.db").build()
        val exportBefore = exportFiles()
        val originalData = fingerprint()
        originalLedger = io { requireNotNull(db.ledgerDao().getSelected()).id }
        val recordedHashes = mutableMapOf<String, String>()
        val createdExports = mutableSetOf<File>()
        val pid = Process.myPid()
        val start = SystemClock.elapsedRealtime()
        val output = File(app.filesDir, "ledger-session-$runLabel.jsonl")

        output.bufferedWriter().use { writer ->
            fun record(event: String, fields: JSONObject) {
                writer.appendLine(fields.put("event", event).put("pid", Process.myPid())
                    .put("sinceStartMs", SystemClock.elapsedRealtime() - start).toString())
                writer.flush()
            }
            try {
                record("configuration", JSONObject().put("api", Build.VERSION.SDK_INT).put("model", Build.MODEL)
                    .put("buildType", BuildConfig.BUILD_TYPE).put("run", runLabel)
                    .put("rounds", rounds).put("pauseMs", pauseMs).put("idleMs", idleMs)
                    .put("heapIntervalMs", 20).put("pssIntervalMs", SESSION_PSS_INTERVAL_MS)
                    .put("originalExportCache", cacheTotals(exportBefore)))
                record("beforeFixture", memory())
                val fixture = seed(10_000, dense = true)
                val budgets = RoomBudgetRepository(db)
                val monthlyCap = fixture.expense + 100_000
                val annualCap = fixture.expense + 200_000
                val categoryCap = 500_000L
                io {
                    val category = db.categoryDao().getForLedger(fixture.id, TransactionType.EXPENSE)
                        .single { it.ledgerId == fixture.id && it.name == "基线类别0" }
                    budgets.setMonthlyBudget(fixture.id, month, monthlyCap)
                    budgets.setAnnualBudget(fixture.id, Year.of(month.year), annualCap)
                    budgets.setCategoryBudget(fixture.id, month, category.id, categoryCap)
                    budgets.setAnnualCategoryBudget(fixture.id, Year.of(month.year), category.id, categoryCap)
                }
                record("fixture", fixture.description())
                record("initialSelection", sessionPhase("openLedger") {
                    main { vm.selectLedger(fixture.id) }
                    ui.waitUntil(30_000) { vm.selectedLedger.value?.id == fixture.id }
                    waitForText(fixture.name)
                    waitForText(money(fixture.expense))
                })

                repeat(rounds) { round ->
                    check(Process.myPid() == pid)
                    val phases = JSONArray()
                    val roundStart = SystemClock.elapsedRealtimeNanos()
                    phases.put(sessionPhase("detail") { visitSessionDetail(fixture) })
                    phases.put(sessionPhase("chart") { visitSessionChart(fixture) })
                    phases.put(sessionPhase("budget") { visitSessionBudget(fixture, monthlyCap, annualCap, categoryCap) })
                    phases.put(sessionPhase("monthReport") { visitSessionReport(fixture) })
                    phases.put(sessionPhase("png") { trace ->
                        ui.onNodeWithContentDescription("单月报告列表").performScrollToIndex(9)
                        verifySessionExport("monthly_reports", "已取消保存", trace, recordedHashes, createdExports) {
                            ui.onNodeWithText("保存图片", substring = false).assertIsEnabled().performClick()
                        }
                        ui.onNodeWithText("返回月账单", substring = false).performClick()
                        ui.onNodeWithText("完成", substring = false).performClick()
                    })
                    phases.put(sessionPhase("csv") { trace ->
                        ui.onNodeWithContentDescription("我的", substring = false).performClick()
                        ui.onNodeWithText("设置", substring = false).performScrollTo().performClick()
                        ui.onNodeWithContentDescription("设置列表").performScrollToNode(hasText("数据导出", substring = false))
                        verifySessionExport("csv_exports", "已取消导出", trace, recordedHashes, createdExports,
                            csvFixture = fixture.takeIf { round == rounds - 1 }) {
                            ui.onNodeWithText("数据导出", substring = false).assertIsEnabled().performClick()
                        }
                        ui.onNodeWithText("完成", substring = false).performClick()
                        ui.onNodeWithContentDescription("明细", substring = false).performClick()
                        waitForText(fixture.name)
                    })
                    val workMs = (SystemClock.elapsedRealtimeNanos() - roundStart) / 1e6
                    assertEquals("Export cache after round ${round + 1}", exportBefore, exportFiles())
                    record("round", JSONObject().put("round", round + 1).put("workMs", workMs).put("phases", phases)
                        .put("returnedHome", memory()).put("cacheAfterCancel", cacheTotals(exportFiles())))
                    if (round + 1 < rounds) SystemClock.sleep(pauseMs)
                }
                var waited = 0L
                while (waited < idleMs) {
                    val step = minOf(15_000, idleMs - waited)
                    SystemClock.sleep(step)
                    waited += step
                    record("idleAtHome", memory().put("waitedMs", waited).put("exportCache", cacheTotals(exportFiles())))
                }
                assertEquals(exportBefore, exportFiles())
                assertEquals(2, recordedHashes.size)
                record("verified", JSONObject().put("sameProcess", Process.myPid() == pid)
                    .put("pngSha256", recordedHashes.getValue("monthly_reports"))
                    .put("csvSha256", recordedHashes.getValue("csv_exports")).put("csvRowsVerified", fixture.size))
            } finally {
                try {
                    if (onDocumentPicker()) cancelDocumentPicker()
                    restoreSelection()
                    created.toList().forEach(::remove)
                    val cacheIntact = exportBefore == exportFiles()
                    // If the test failed while a picker was open, discard only snapshots claimed by this test.
                    createdExports.filter { it.exists() }.forEach(ExportSnapshotFile::discard)
                    val dataAfter = fingerprint()
                    val selectionRestored = io { db.ledgerDao().getSelected()?.id == originalLedger }
                    record("cleanup", memory().put("originalDataBefore", originalData).put("originalDataAfter", dataAfter)
                        .put("originalDataPreserved", originalData == dataAfter).put("selectionRestored", selectionRestored)
                        .put("exportCacheRestoredByApp", cacheIntact).put("exportCache", cacheTotals(exportFiles())))
                    assertEquals(originalData, dataAfter)
                    assertTrue(selectionRestored)
                    assertTrue("The application must clean the snapshots without help from the test", cacheIntact)
                } finally {
                    db.close()
                }
            }
        }
    }

    @Test fun compareReportExportMemory() {
        val mode = args.getString("exportMemoryMode", "browse")!!
        val canvasCleanup = args.getString("exportMemoryCanvas", "recycle")!!
        require(mode in listOf("browse", "csv", "png") && runLabel.matches(Regex("[a-zA-Z0-9_-]+")))
        require(canvasCleanup == "recycle" || (canvasCleanup == "detach" && mode == "png"))
        val rounds = args.getString("exportMemoryRounds", "4")!!.toInt().also { require(it in 1..10) }
        val idleMs = args.getString("exportMemoryIdleMs", "30000")!!.toLong().also { require(it in 1000..60000) }
        val dwellMs = 1200L
        ui.waitUntil(30_000) { ui.activity.isStartupComplete }
        main { vm = ViewModelProvider(ui.activity)[LedgerViewModel::class.java] }
        db = AppDatabase.builder(app, "yuanbao-ledger.db").build()
        repo = RoomTransactionRepository(db, db.transactionDao())
        val before = fingerprint()
        val cache = exportFiles()
        originalLedger = io { requireNotNull(db.ledgerDao().getSelected()).id }
        val store = ViewModelStore()
        val points = ConcurrentLinkedQueue<JSONObject>()
        lateinit var png: MonthlyReportExportViewModel
        lateinit var csv: CsvExportViewModel
        val samples = JSONArray()
        val idle = JSONArray()
        val hashes = mutableSetOf<String>()
        val startedAt = SystemClock.elapsedRealtime()
        val trace = JSONObject().put("mode", mode).put("canvasCleanup", canvasCleanup).put("run", runLabel).put("pid", Process.myPid())
            .put("api", Build.VERSION.SDK_INT).put("model", Build.MODEL).put("buildType", BuildConfig.BUILD_TYPE)
            .put("heapIntervalMs", 20).put("pssIntervalMs", EXPORT_PSS_INTERVAL_MS).put("dwellMs", dwellMs)
            .put("idleDurationMs", idleMs).put("samples", samples).put("idle", idle).put("initialCache", cacheTotals(cache))
        try {
            val fixture = seed(10_000, dense = true, noteToken = "report-export-memory")
            trace.put("fixture", fixture.description())
            val ledger = Ledger(fixture.id, fixture.name, "", 0xFFFFC107, "CNY", true)
            main {
                png = MonthlyReportExportViewModel(app, SavedStateHandle()) { summary, output ->
                    MonthlyReportImage.write(summary, output, detachCanvas = canvasCleanup == "detach") { stage, bytes ->
                        val at = SystemClock.elapsedRealtimeNanos()
                        points.add(memory().put("stage", stage.name).put("bitmapBytes", bytes).put("atNs", at))
                    }
                }
                csv = CsvExportViewModel(app, SavedStateHandle(), repo)
                store.put("reportExport", png)
                store.put("csvExport", csv)
                vm.selectLedger(fixture.id)
            }
            ui.waitUntil(30_000) { vm.selectedLedger.value?.id == fixture.id }
            waitForText(fixture.name)
            waitForText(money(fixture.expense))
            val summary = io {
                RoomBillReportRepository(db).observeMonthWindow(
                    ledger, month, minOf(month.atEndOfMonth(), LocalDate.now()), flowOf(0..0)
                ).first().also {
                    assertEquals(fixture.size, it.totalBills)
                    assertEquals(fixture.income, it.summary.incomeInFen)
                    assertEquals(fixture.expense, it.summary.statistics.totalInFen)
                }.summary
            }
            trace.put("reportMonth", month.toString()).put("achievementDate", summary.achievementDate.toString())
                .put("beforeRounds", memory())

            repeat(rounds) { index ->
                val browse = sessionPhase("browseReport", EXPORT_PSS_INTERVAL_MS) {
                    visitSessionReport(fixture)
                    ui.onNodeWithContentDescription("单月报告列表").performScrollToIndex(9)
                }
                points.clear()
                val action = sessionPhase("action", EXPORT_PSS_INTERVAL_MS) { phase ->
                    val actionStarted = SystemClock.elapsedRealtimeNanos()
                    val file = when (mode) {
                        "png" -> readyPng(png, summary)
                        "csv" -> readyCsv(csv, ledger)
                        else -> null
                    }
                    if (file != null) {
                        val readyAt = SystemClock.elapsedRealtimeNanos()
                        try {
                            assertEquals(cache.keys + file, exportFiles().keys)
                            assertTrue(file.length() > 0L)
                            phase.put("snapshotReady", memory()).put("snapshotBytes", file.length())
                                .put("readyMs", (readyAt - actionStarted) / 1e6)
                            hashes.add(sha256(file))
                            if (mode == "png") {
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeFile(file.path, bounds)
                                assertEquals(1080, bounds.outWidth)
                                assertTrue(bounds.outHeight > 0)
                                phase.put("bitmapWidth", bounds.outWidth).put("bitmapHeight", bounds.outHeight)
                            }
                        } finally {
                            cancelComparisonExport(mode, png, csv)
                        }
                        assertEquals(cache, exportFiles())
                        phase.put("afterCancel", memory())
                    }
                    val elapsedMs = (SystemClock.elapsedRealtimeNanos() - actionStarted) / 1_000_000L
                    if (elapsedMs < dwellMs) SystemClock.sleep(dwellMs - elapsedMs)
                }
                if (mode == "png") {
                    val stages = points.toList()
                    assertEquals(MonthlyReportRenderStage.entries.map { it.name }, stages.map { it.getString("stage") })
                    action.put("renderer", JSONArray(stages))
                }
                ui.onNodeWithText("返回月账单", substring = false).performClick()
                ui.onNodeWithText("完成", substring = false).performClick()
                waitForText(fixture.name)
                assertEquals(cache, exportFiles())
                samples.put(JSONObject().put("round", index + 1).put("browse", browse).put("action", action)
                    .put("returnedHome", memory()).put("cacheAfter", cacheTotals(exportFiles())))
            }

            var waited = 0L
            while (waited < idleMs) {
                val step = minOf(5_000, idleMs - waited)
                SystemClock.sleep(step)
                waited += step
                idle.put(memory().put("waitedMs", waited))
            }
            when (mode) {
                "png" -> {
                    val bytes = ByteArrayOutputStream().apply { MonthlyReportImage.write(summary, this) }.toByteArray()
                    assertEquals(setOf(hex(MessageDigest.getInstance("SHA-256").digest(bytes))), hashes)
                    trace.put("matchesUnobservedPng", true)
                }
                "csv" -> {
                    val file = readyCsv(csv, ledger)
                    try {
                        assertEquals(setOf(sha256(file)), hashes)
                        validateCsv(file, fixture)
                    } finally {
                        cancelComparisonExport(mode, png, csv)
                    }
                    trace.put("csvRowsVerified", fixture.size)
                }
            }
            trace.put("snapshotSha256", hashes.singleOrNull()).put("verified", true)
        } finally {
            try {
                main { store.clear() }
                restoreSelection()
                created.toList().forEach(::remove)
                val preserved = before == fingerprint()
                val restored = io { db.ledgerDao().getSelected()?.id } == originalLedger
                val cached = cache == exportFiles()
                trace.put("cleanup", JSONObject().put("originalDataPreserved", preserved)
                    .put("originalSelectionRestored", restored).put("cacheRestored", cached)
                    .put("exportCache", cacheTotals(exportFiles())))
                assertTrue(preserved && restored && cached)
            } finally {
                trace.put("durationMs", SystemClock.elapsedRealtime() - startedAt)
                File(app.filesDir, "report-export-memory-$runLabel.json").writeText(trace.toString(2))
                db.close()
            }
        }
    }

    private fun readyPng(model: MonthlyReportExportViewModel, summary: MonthlyReportSummary): File {
        main { model.prepare(summary, share = false) }
        val ready = io {
            withTimeout(15_000) { model.state.first { it.phase == ReportExportPhase.READY_SAVE || it.status != null } }
        }
        return File(checkNotNull(ready.path) { ready.status.orEmpty() })
    }

    private fun readyCsv(model: CsvExportViewModel, ledger: Ledger): File {
        main { model.prepare(ledger) }
        val ready = io {
            withTimeout(15_000) { model.state.first { it.phase == CsvExportPhase.READY || it.status != null } }
        }
        return File(checkNotNull(ready.path) { ready.status.orEmpty() })
    }

    private fun cancelComparisonExport(mode: String, png: MonthlyReportExportViewModel, csv: CsvExportViewModel) = main {
        if (mode == "png") {
            png.pickerOpened()
            png.documentSelected(null)
            assertEquals("已取消保存", png.state.value.status)
        } else {
            csv.pickerOpened()
            csv.documentSelected(null)
            assertEquals("已取消导出", csv.state.value.status)
        }
    }

    private fun visitSessionDetail(fixture: Fixture) {
        val home = hasContentDescription("首页明细列表")
        val list = ui.onNode(home)
        val inside = hasAnyAncestor(home)
        list.performScrollToIndex(2 + fixture.size) // Two fixed sections and one date heading.
        ui.waitUntil(15_000) { ui.onNode(inside and fixtureNote(fixture, 0)).isDisplayed() }
        list.performScrollToIndex(0)
        waitForText(fixture.name)
        waitForText(money(fixture.expense))
    }

    private fun visitSessionChart(fixture: Fixture) {
        val currency = ledgerCurrency("CNY")
        ui.onNodeWithContentDescription("图表", substring = false).performClick()
        for ((label, days) in listOf("月" to month.lengthOfMonth(), "年" to Year.of(month.year).length())) {
            ui.onNodeWithContentDescription("图表周期 $label", substring = false).performClick()
            waitForText("总支出：${money(fixture.expense)}")
            waitForText("日均：${currency.format(currency.average(fixture.expense, days.toLong()))}")
        }
        ui.onNodeWithContentDescription("明细", substring = false).performClick()
    }

    private fun visitSessionBudget(fixture: Fixture, monthlyCap: Long, annualCap: Long, categoryCap: Long) {
        ui.onNodeWithText("预算", substring = false).performClick()
        val dialog = hasAnyAncestor(isDialog())
        for (cap in listOf(monthlyCap, annualCap)) {
            val figures = listOf(fixture.expense, cap, cap - fixture.expense).map(::money)
            ui.waitUntil(15_000) {
                figures.all { ui.onAllNodes(dialog and hasText(it, substring = false)).fetchSemanticsNodes().isNotEmpty() } &&
                    ui.onAllNodes(dialog and hasText(" / ${money(categoryCap)}", substring = true))
                        .fetchSemanticsNodes().size == 1
            }
            if (cap == monthlyCap) ui.onNodeWithContentDescription("切换预算周期").performClick()
        }
        ui.onNode(dialog and hasContentDescription("返回", substring = false)).performClick()
    }

    private fun visitSessionReport(fixture: Fixture) {
        ui.onNodeWithText("账单", substring = false).performClick()
        val year = ui.onNodeWithContentDescription("查看${month.year}年各月账单")
        ui.waitUntil(15_000) { year.isDisplayed() }
        year.performClick()
        val selectedMonth = ui.onNodeWithContentDescription("查看${month.year}年${month.monthValue}月账单")
        ui.waitUntil(15_000) { selectedMonth.isDisplayed() }
        selectedMonth.performClick()
        val report = hasContentDescription("单月报告列表")
        val inside = hasAnyAncestor(report)
        ui.waitUntil(15_000) { ui.onNode(inside and hasText(fixture.name, substring = false)).isDisplayed() }
        val amount = hasText(money(fixture.expense), substring = false)
        ui.onNode(report).performScrollToNode(amount)
        ui.onAllNodes(inside and amount).onFirst().assertIsDisplayed()
        // Nine fixed sections and the fixture's two income categories precede the rows.
        ui.onNode(report).performScrollToIndex(11 + fixture.size - 1)
        ui.waitUntil(15_000) { ui.onNode(inside and fixtureNote(fixture, 0)).isDisplayed() }
    }

    private fun fixtureNote(fixture: Fixture, index: Int) = hasText("${fixture.token}-row-$index,", substring = true)

    private fun waitForText(text: String) =
        ui.waitUntil(15_000) { ui.onAllNodesWithText(text, substring = false).fetchSemanticsNodes().isNotEmpty() }

    private fun verifySessionExport(
        directory: String, feedback: String, trace: JSONObject, recordedHashes: MutableMap<String, String>,
        owned: MutableSet<File>, csvFixture: Fixture? = null, click: () -> Unit
    ) {
        val before = exportFiles()
        val started = SystemClock.elapsedRealtimeNanos()
        click()
        await(::onDocumentPicker)
        trace.put("pickerReadyMs", (SystemClock.elapsedRealtimeNanos() - started) / 1e6)
        try {
            val new = (exportFiles().keys - before.keys).single()
            assertEquals(directory, new.parentFile?.name)
            owned.add(new)
            assertTrue(new.length() > 0 && !new.name.endsWith(".part"))
            trace.put("snapshotBytes", new.length()).put("cacheAtPicker", cacheTotals(exportFiles()))
            val hash = sha256(new)
            assertEquals(recordedHashes.getOrPut(directory) { hash }, hash)
            if (directory == "monthly_reports") {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(new.path, bounds)
                assertEquals(1080, bounds.outWidth)
                assertTrue(bounds.outHeight > 0)
            }
            if (csvFixture != null) {
                val verifiedAt = SystemClock.elapsedRealtimeNanos()
                validateCsv(new, csvFixture)
                trace.put("fullValidationMs", (SystemClock.elapsedRealtimeNanos() - verifiedAt) / 1e6)
            }
        } finally {
            cancelDocumentPicker()
        }
        waitForText(feedback)
        assertEquals("Snapshot must be cleaned after cancellation", before, exportFiles())
        owned.removeAll { !it.exists() }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        return hex(digest.digest())
    }

    private fun hex(digest: ByteArray) = digest.joinToString("") { "%02x".format(it) }

    private fun onDocumentPicker(): Boolean {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        return try { root.packageName?.toString()?.endsWith("documentsui") == true } finally { root.recycle() }
    }

    private fun cancelDocumentPicker() {
        repeat(3) {
            if (!onDocumentPicker()) return
            val command = instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK")
            ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            val deadline = SystemClock.uptimeMillis() + 800
            while (onDocumentPicker() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        }
        check(!onDocumentPicker()) { "Document picker did not close" }
    }

    private fun exportFiles(): Map<File, Long> = listOf("monthly_reports", "csv_exports")
        .flatMap { folder -> File(app.cacheDir, folder).listFiles().orEmpty().filter(File::isFile) }
        .associateWith(File::length)

    private fun cacheTotals(files: Map<File, Long>) =
        JSONObject().put("files", files.size).put("bytes", files.values.sum())

    private fun sessionPhase(
        name: String, pssIntervalMs: Long = SESSION_PSS_INTERVAL_MS, action: (JSONObject) -> Unit
    ): JSONObject {
        val before = memory()
        val sample = JSONObject().put("phase", name).put("before", before)
        val sampler = HeapSampler(samplePss = true, pssIntervalMs = pssIntervalMs)
        sampler.start()
        val started = SystemClock.elapsedRealtimeNanos()
        try {
            action(sample)
            sample.put("elapsedMs", (SystemClock.elapsedRealtimeNanos() - started) / 1e6)
        } finally {
            sampler.close()
        }
        val after = memory()
        return sample.put("after", after).put("heapSamples", sampler.samples.get())
            .put("pssSamplesDuring", sampler.pssSamples.get())
            .put("managedPeakBytes", maxOf(before.getLong("managedBytes"), sampler.managed.get(), after.getLong("managedBytes")))
            .put("nativePeakBytes", maxOf(before.getLong("nativeBytes"), sampler.native.get(), after.getLong("nativeBytes")))
            .put("pssPeakKiB", maxOf(before.getLong("pssKiB"), sampler.pss.get(), after.getLong("pssKiB")))
    }

    @Test fun compareAnnualReportReadiness() {
        ui.waitUntil(30_000) { ui.activity.isStartupComplete }
        main { vm = ViewModelProvider(ui.activity)[LedgerViewModel::class.java] }
        db = AppDatabase.builder(app, "yuanbao-ledger.db").build()
        repo = RoomTransactionRepository(db, db.transactionDao())
        originalLedger = io { requireNotNull(db.ledgerDao().getSelected()).id }
        val before = fingerprint()
        val report = JSONObject().put("api", Build.VERSION.SDK_INT).put("device", Build.MODEL)
            .put("buildType", BuildConfig.BUILD_TYPE).put("month", month.toString())
            .put("backendSamples", JSONArray()).put("uiSamples", JSONArray())
            .put("layerSamples", JSONArray())
        val reports = RoomBillReportRepository(db)
        try {
            repeat(6) { round ->
                // A distinct total makes it impossible to mistake a replayed summary for current data.
                val amountOffset = round.toLong() + 1
                val fixtures = listOf(seed(10_000, false, amountOffset), seed(50_000, false, amountOffset))
                for (f in if (round % 2 == 0) fixtures else fixtures.reversed()) {
                    val totals = expectedMonths(f)
                    annualQueries(f, totals, false)
                    annualQueries(f, totals, true)
                    for (alongsideDetails in if (round % 2 == 0) listOf(false, true) else listOf(true, false)) {
                        report.getJSONArray("backendSamples").put(annualQueries(f, totals, alongsideDetails).put("round", round))
                    }
                    // Let the previous collector stop before switching to the new fixture.
                    SystemClock.sleep(5_500)
                    main { vm.selectLedger(f.id) }
                    ui.waitUntil(30_000) { vm.selectedLedger.value?.id == f.id }
                    ui.onNodeWithText(f.name, substring = false).assertIsDisplayed()
                    report.getJSONArray("uiSamples").put(annualEntrance(f, totals, round, false))
                    ui.onNodeWithText("完成", substring = false).performClick()
                    report.getJSONArray("uiSamples").put(annualEntrance(f, totals, round, true))
                    if (round == 0) verifyMonthDrillDown(f, totals)
                    ui.onNodeWithText("完成", substring = false).performClick()
                    report.getJSONArray("layerSamples").put(measureLayerReads(reports, f, totals).put("round", round))
                }
                restoreSelection()
                fixtures.forEach { remove(it.id) }
            }
            report.put("passed", true)
        } finally {
            try {
                restoreSelection()
                created.toList().forEach(::remove)
                val after = fingerprint()
                report.put("originalDataUnchanged", before == after)
                    .put("originalSelectionRestored", io { db.ledgerDao().getSelected()?.id } == originalLedger)
                assertEquals(before, after)
                assertTrue(report.getBoolean("originalSelectionRestored"))
            } finally {
                db.close()
                File(app.filesDir, "annual-report-readiness.json").writeText(report.toString(2))
            }
        }
    }

    private data class Totals(var income: Long = 0, var expense: Long = 0, var count: Int = 0) {
        fun add(amount: Long, isIncome: Boolean) {
            if (isIncome) income += amount else expense += amount
            count++
        }
    }

    private fun expectedMonths(f: Fixture): Map<YearMonth, Totals> {
        val months = mutableMapOf<YearMonth, Totals>()
        repeat(f.size) { index ->
            val date = fixtureDate(index, f.dense)
            months.getOrPut(YearMonth.from(date)) { Totals() }
                .add(1000L + index.toLong() * 137 % 100000 + f.amountOffset, (index + index / 24) % 4 == 0)
        }
        assertEquals(f.size, months.values.sumOf { it.count })
        assertEquals(f.income, months.values.sumOf { it.income })
        assertEquals(f.expense, months.values.sumOf { it.expense })
        return months
    }

    private data class Timed<T>(val value: T, val ms: Double)

    private suspend fun <T> elapsed(block: suspend () -> T): Timed<T> {
        val start = SystemClock.elapsedRealtimeNanos()
        val value = block()
        return Timed(value, (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
    }

    private fun annualQueries(f: Fixture, months: Map<YearMonth, Totals>, alongsideDetails: Boolean): JSONObject {
        val result = JSONObject().put("rows", f.size).put("alongsideDetails", alongsideDetails)
        val year = month.year
        val expected = months.entries.groupBy { it.key.year }
            .map { (number, entries) -> YearBillSummary(number, entries.sumOf { it.value.income }, entries.sumOf { it.value.expense }) }
            .sortedByDescending { it.year }
        val summaries = io {
            coroutineScope {
                val summary = async(start = CoroutineStart.UNDISPATCHED) { elapsed { repo.observeYearSummaries(f.id).first() } }
                if (alongsideDetails) {
                    suspend fun readYear(number: Int) =
                        elapsed { repo.observeTransactions(f.id, LocalDate.of(number, 1, 1), LocalDate.of(number, 12, 31)).first() }
                    val current = async(start = CoroutineStart.UNDISPATCHED) { readYear(year) }
                    val previous = async(start = CoroutineStart.UNDISPATCHED) { readYear(year - 1) }
                    val achievements = async(start = CoroutineStart.UNDISPATCHED) {
                        elapsed { repo.observeDayCounts(f.id, minOf(month.atEndOfMonth(), LocalDate.now())).first() }
                    }
                    val now = current.await()
                    val prior = previous.await()
                    result.put("currentYearMs", now.ms).put("previousYearMs", prior.ms)
                        .put("currentYearRows", now.value.size).put("previousYearRows", prior.value.size)
                        .put("achievementDaysMs", achievements.await().ms)
                    assertEquals(months.filterKeys { it.year == year - 1 }.values.sumOf { it.count }, prior.value.size)
                    lateinit var monthly: Map<YearMonth, Totals>
                    main {
                        // Mirror the current report's eager month grouping on the UI thread.
                        val start = SystemClock.elapsedRealtimeNanos()
                        monthly = (1..12).associate { number ->
                            val key = YearMonth.of(year, number)
                            val rows = now.value.filter { YearMonth.from(it.occurredAt) == key }
                            key to Totals(rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountInFen },
                                rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }, rows.size)
                        }
                        result.put("monthlyGroupingMs", (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
                    }
                    assertEquals(months.filterKeys { it.year == year }, monthly.filterValues { it.count > 0 })
                }
                summary.await()
            }
        }
        assertEquals(expected, summaries.value)
        return result.put("yearSummaryMs", summaries.ms).put("summaryRows", summaries.value.size)
    }

    private fun annualEntrance(f: Fixture, months: Map<YearMonth, Totals>, round: Int, reopen: Boolean): JSONObject {
        val year = months.filterKeys { it.year == month.year }.values
        val row = hasContentDescription("查看${month.year}年各月账单") and
            hasText(money(year.sumOf { it.income }), substring = false) and
            hasText(money(year.sumOf { it.expense }), substring = false)
        val start = SystemClock.elapsedRealtimeNanos()
        ui.onNodeWithText("账单", substring = false).performClick()
        ui.waitUntil(30_000) { ui.onNodeWithText("总结余", substring = false).isDisplayed() }
        val shell = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
        ui.waitUntil(30_000) { ui.onNode(row).isDisplayed() }
        val data = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
        ui.onNodeWithText(money(f.income - f.expense), substring = false).assertIsDisplayed()
        return JSONObject().put("rows", f.size).put("round", round).put("reopen", reopen)
            .put("shellMs", shell).put("annualDataMs", data)
    }

    private fun measureLayerReads(reports: RoomBillReportRepository, f: Fixture, months: Map<YearMonth, Totals>): JSONObject = io {
        val ledger = Ledger(f.id, f.name, "", 0, "CNY", true)
        val list = elapsed { reports.observeMonths(f.id, month.year).first() }
        val detail = elapsed { reports.observeMonth(ledger, month, minOf(month.atEndOfMonth(), LocalDate.now())).first() }
        val expected = months.filterKeys { it.year == month.year }
        assertEquals(expected.mapValues { it.value.income to it.value.expense },
            list.value.associate { it.month to (it.incomeInFen to it.expenseInFen) })
        val current = months.getValue(month)
        assertEquals(current.count, detail.value.rows.size)
        assertEquals(current.income, detail.value.rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountInFen })
        assertEquals(current.expense, detail.value.rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen })
        assertTrue(detail.value.rows.all { it.note.startsWith(f.token) && YearMonth.from(it.occurredAt) == month })
        for (type in TransactionType.entries) {
            val expectedComparison = (5 downTo 0).map { offset ->
                val period = month.minusMonths(offset.toLong())
                val totals = months[period]
                period to ((if (type == TransactionType.INCOME) totals?.income else totals?.expense) ?: 0L)
            }
            assertEquals(expectedComparison, detail.value.comparison(type))
        }
        JSONObject().put("rows", f.size)
            .put("monthListMs", list.ms).put("monthListSummaryRows", list.value.size)
            .put("detailMs", detail.ms).put("detailRows", detail.value.rows.size)
            .put("comparisonSummaryRows", detail.value.monthTotals.size)
    }

    private fun verifyMonthDrillDown(f: Fixture, months: Map<YearMonth, Totals>) {
        ui.onNodeWithContentDescription("查看${month.year}年各月账单").performScrollTo().performClick()
        for ((key, totals) in months.filterKeys { it.year == month.year }) {
            val target = hasContentDescription("查看${key.year}年${key.monthValue}月账单") and
                hasText(money(totals.income), substring = false) and hasText(money(totals.expense), substring = false)
            ui.waitUntil(30_000) { ui.onAllNodes(target).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(target).performScrollTo().assertIsDisplayed()
        }
        val totals = months.getValue(month)
        ui.onNodeWithContentDescription("查看${month.year}年${month.monthValue}月账单").performScrollTo().performClick()
        val reportList = hasContentDescription("单月报告列表")
        val insideReport = hasAnyAncestor(reportList)
        ui.waitUntil(30_000) { ui.onNode(insideReport and hasText(f.name, substring = false)).isDisplayed() }
        val list = ui.onNode(reportList)
        for (amount in listOf(totals.income, totals.expense)) {
            val value = hasText(money(amount), substring = false)
            list.performScrollToNode(value)
            ui.onAllNodes(insideReport and value).onFirst().assertIsDisplayed()
        }
        list.performScrollToNode(hasText("账单明细（${totals.count}笔）", substring = false))
        ui.onNodeWithText("账单明细（${totals.count}笔）", substring = false).assertIsDisplayed()
        ui.onNodeWithText("返回月账单", substring = false).performClick()
    }

    private data class Fixture(val id: Long, val name: String, val size: Int, val dense: Boolean,
        val income: Long, val expense: Long, val token: String, val amountOffset: Long) {
        val label get() = if (dense) "dense-$size" else "spread-$size"
        fun description() = JSONObject().put("label", label).put("rows", size)
            .put("months", if (dense) 1 else 24).put("incomeFen", income).put("expenseFen", expense)
            .put("categories", 10).put("noteShape", "unique token, comma, quotes, newline and 64 repeated Chinese characters")
    }

    private fun seed(size: Int, dense: Boolean, amountOffset: Long = 0, noteToken: String? = null): Fixture = io {
        val token = noteToken ?: "PERF-$runLabel-${SystemClock.elapsedRealtimeNanos()}"
        val name = "性能基线 ${if (dense) "单月" else "跨年"} $size"
        var income = 0L; var expense = 0L
        val id = db.withTransaction {
            val id = db.ledgerDao().insert(LedgerEntity(name = name, isSelected = false))
            created += id
            val categories = (0..9).map { index -> db.categoryDao().insert(CategoryEntity(
                ledgerId = id, name = "基线类别$index", type = if (index >= 8) TransactionType.INCOME else TransactionType.EXPENSE,
                iconKey = "账", sortOrder = index, isCustom = true)) }
            val statement = db.openHelper.writableDatabase.compileStatement("""INSERT INTO transactions
                (ledgerId,categoryId,type,amountInFen,note,occurredAt,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?)""")
            try {
                repeat(size) { index ->
                    val isIncome = (index + index / 24) % 4 == 0
                    val category = if (isIncome) 8 + (index / 4) % 2 else (index / 4 + index % 4) % 8
                    val amount = 1000L + (index.toLong() * 137 % 100000) + amountOffset
                    if (isIncome) income += amount else expense += amount
                    val date = if (dense) month.atDay(1) else month.minusMonths(23L - index % 24).atDay(1 + index / 24 % 28)
                    statement.clearBindings()
                    statement.bindLong(1, id); statement.bindLong(2, categories[category])
                    statement.bindString(3, if (isIncome) "INCOME" else "EXPENSE"); statement.bindLong(4, amount)
                    statement.bindString(5, "$token-row-$index,\"备注\"\n" + "账".repeat(64))
                    statement.bindString(6, date.toString()); statement.bindLong(7, index.toLong()); statement.bindLong(8, index.toLong())
                    statement.executeInsert()
                }
            } finally { statement.close() }
            id
        }
        Fixture(id, name, size, dense, income, expense, token, amountOffset)
    }

    private fun dataMeasurements(f: Fixture) {
        fun all() = io { repo.getAllTransactions(f.id) }
        run {
            val expected = all()
            assertEquals(f.size, expected.size)
            assertTrue(expected.all { it.note.startsWith(f.token) })
            assertEquals(f.income, expected.filter { it.type == TransactionType.INCOME }.sumOf { it.amountInFen })
            assertEquals(f.expense, expected.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen })
        }
        val expectedYearCount = (0 until f.size).count { fixtureDate(it, f.dense).year >= month.year - 1 }
        // One explicit untimed warm-up per operation; all five subsequent samples are retained.
        fun repeatMetric(name: String, block: () -> Unit) { block(); repeat(repetitions) { sample(f, name, it, block = block) } }
        repeatMetric("query.all") { assertEquals(f.size, all().size) }
        repeatMetric("query.yearSummaries") {
            val summaries = io { repo.observeYearSummaries(f.id).first() }
            assertEquals(f.income, summaries.sumOf { it.incomeInFen }); assertEquals(f.expense, summaries.sumOf { it.expenseInFen })
        }
        repeatMetric("report.queryTwoYears") {
            val rows = reportRows(f.id)
            assertEquals(expectedYearCount, rows.size)
        }
        val comparison = reportRows(f.id)
        val current = comparison.filter { YearMonth.from(it.occurredAt) == month }
        repeatMetric("report.annualAndMonthlyCalculations") {
            val summaries = (1..12).map { number ->
                val rows = comparison.filter { it.occurredAt.year == month.year && it.occurredAt.monthValue == number }
                rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountInFen } to
                    rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }
            }
            assertEquals(comparison.filter { it.occurredAt.year == month.year && it.type == TransactionType.INCOME }.sumOf { it.amountInFen }, summaries.sumOf { it.first })
            val totals = reportCategoryTotals(current, TransactionType.EXPENSE)
            assertEquals(current.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }, reportCategorySlices(totals).sumOf { it.amountInFen })
            reportExpenseStatistics(current, month); reportCategoryChanges(comparison, month)
            reportMonthComparison(comparison, month, TransactionType.INCOME)
            reportMonthComparison(comparison, month, TransactionType.EXPENSE)
        }
        val expenses = comparison.filter { it.type == TransactionType.EXPENSE }
        repeatMetric("chart.monthAndYearSeries") {
            val monthly = buildTrendSeries(expenses, TrendRange.MONTH, month)
            val yearly = buildTrendSeries(expenses, TrendRange.YEAR, month)
            assertEquals(current.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }, monthly.sumOf { it.amountInFen })
            assertEquals(expenses.filter { it.occurredAt.year == month.year }.sumOf { it.amountInFen }, yearly.sumOf { it.amountInFen })
        }
        val achievementDate = minOf(month.atEndOfMonth(), LocalDate.now())
        val achievements = io { reportAchievements(repo.observeDayCounts(f.id, achievementDate).first(), achievementDate) }
        val snapshot = reportSnapshotFromRows(month, f.name, "CNY", current, comparison, achievements, achievementDate)
        fun png(iteration: Int?) {
            lateinit var file: File
            val render = { file = io { MonthlyReportImage.createFile(app, snapshot) }; Unit }
            if (iteration == null) render() else sample(f, "png.renderAndPublish", iteration, block = render)
            files += file
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds); assertEquals(1080, bounds.outWidth); assertTrue(bounds.outHeight > 2500)
            file.delete()
        }
        png(null); repeat(repetitions) { png(it) }
    }

    private fun csvMeasurements(f: Fixture) {
        val ledger = Ledger(f.id, f.name, "", 0xFFFFC107, "CNY", false)
        fun csv(iteration: Int?) {
            val store = ViewModelStore()
            lateinit var exporter: CsvExportViewModel
            try {
                main { exporter = CsvExportViewModel(app, SavedStateHandle(), repo); store.put("csv", exporter) }
                val generate = {
                    main { exporter.prepare(ledger) }
                    await { exporter.state.value.phase == CsvExportPhase.READY }
                }
                if (iteration == null) generate() else sample(f, "csv.actualSnapshotViewModel", iteration, block = generate)
                val file = File(requireNotNull(exporter.state.value.path)); files += file
                validateCsv(file, f)
                file.delete()
            } finally { main { store.clear() } }
        }
        csv(null); repeat(repetitions) { csv(it) }
    }

    private fun reportRows(id: Long): List<TransactionDetail> = io {
        repo.observeTransactions(id, month.atDay(1).withDayOfYear(1), YearMonth.of(month.year, 12).atEndOfMonth()).first() +
            repo.observeTransactions(id, month.minusYears(1).atDay(1).withDayOfYear(1), YearMonth.of(month.year - 1, 12).atEndOfMonth()).first()
    }

    private fun uiMeasurements(f: Fixture) {
        val rows = io { repo.observeTransactions(f.id, month.atDay(1), month.atEndOfMonth()).first() }
        val incomeCategories = reportCategoryTotals(rows, TransactionType.INCOME).size
        val monthExpense = money(rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen })
        val expectedYearExpense = io { repo.observeTransactions(f.id, month.atDay(1).withDayOfYear(1), YearMonth.of(month.year, 12).atEndOfMonth()).first() }
            .filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen }
        sample(f, "ui.selectLedgerAndHome", 0, frames = true) {
            main { vm.selectLedger(f.id) }
            ui.waitUntil(30_000) { vm.selectedLedger.value?.id == f.id }
            ui.waitUntil(30_000) {
                ui.onAllNodesWithText(monthExpense, substring = false).fetchSemanticsNodes().isNotEmpty()
            }
            ui.waitForIdle()
            ui.onNodeWithText(f.name, substring = false).assertIsDisplayed()
        }
        repeat(3) { iteration ->
            sample(f, "ui.annualReport", iteration, frames = true) {
                ui.onNodeWithText("账单", substring = false).performClick()
                ui.waitUntil(30_000) { ui.onAllNodesWithContentDescription("查看${month.year}年各月账单").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("总结余", substring = false).assertIsDisplayed()
            }
            sample(f, "ui.monthList", iteration, frames = true) {
                ui.onNodeWithContentDescription("查看${month.year}年各月账单").performScrollTo().performClick()
                ui.waitUntil(30_000) { ui.onAllNodesWithContentDescription("查看${month.year}年${month.monthValue}月账单").fetchSemanticsNodes().isNotEmpty() }
            }
            sample(f, "ui.monthReport", iteration, frames = true) {
                ui.onNodeWithContentDescription("查看${month.year}年${month.monthValue}月账单").performScrollTo().performClick()
                ui.onNodeWithContentDescription("单月报告列表").assertIsDisplayed()
                ui.waitForIdle()
            }
            val tail = rows.last().note
            assertTrue("Tail must not be composed on initial display", ui.onAllNodesWithText(tail, substring = false).fetchSemanticsNodes().isEmpty())
            // Nine fixed report items plus one lazy item per income category precede the rows.
            sample(f, "ui.monthTailJump", iteration, frames = true) {
                ui.onNodeWithContentDescription("单月报告列表").performScrollToIndex(9 + incomeCategories + rows.lastIndex)
                ui.onNodeWithText(tail, substring = false).assertIsDisplayed()
            }
            sample(f, "ui.monthScrollGestures", iteration, frames = true) {
                repeat(4) { ui.onNodeWithContentDescription("单月报告列表").performTouchInput { swipeDown(durationMillis = 250) } }
            }
            ui.onNodeWithText("返回月账单", substring = false).performClick()
            ui.onNodeWithText("完成", substring = false).performClick()
            sample(f, "ui.chartMonthly", iteration, frames = true) {
                ui.onNodeWithContentDescription("图表").performClick()
                ui.onNodeWithContentDescription("收支图表列表").assertIsDisplayed()
                ui.onNodeWithText("总支出：${money(rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen })}", substring = false).assertIsDisplayed()
            }
            sample(f, "ui.chartYearly", iteration, frames = true) {
                ui.onNode(hasText("年", substring = false) and hasClickAction()).performClick()
                ui.waitUntil(30_000) {
                    ui.onAllNodesWithText("总支出：${money(expectedYearExpense)}", substring = false).fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithText("总支出：${money(expectedYearExpense)}", substring = false).assertIsDisplayed()
            }
            ui.onNodeWithContentDescription("明细").performClick()
        }
    }

    private fun sample(f: Fixture, phase: String, iteration: Int, frames: Boolean = false, block: () -> Unit) {
        val before = memory()
        val sampler = HeapSampler()
        val recorder = if (frames) Frames() else null
        sampler.start()
        val start = SystemClock.elapsedRealtimeNanos()
        try { block() }
        finally {
            val elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            sampler.close()
            recorder?.close()
            val after = memory()
            measurements.put(JSONObject().put("dataset", f.label).put("phase", phase).put("iteration", iteration)
                .put("elapsedMs", elapsed).put("before", before).put("after", after)
                .put("sampledPeakManagedBytes", sampler.managed.get()).put("sampledPeakNativeBytes", sampler.native.get())
                .put("frames", recorder?.json() ?: JSONObject.NULL))
        }
    }

    private inner class Frames : AutoCloseable {
        private val thread = HandlerThread("baseline-frame-metrics").apply { start() }
        private val values = mutableListOf<Pair<Long, Long>>()
        private var droppedReports = 0
        private val windows = mutableSetOf<Window>()
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 1L) synchronized(values) {
                values += metrics.getMetric(FrameMetrics.TOTAL_DURATION) to metrics.getMetric(FrameMetrics.DEADLINE)
            }
            synchronized(values) { droppedReports += dropped }
        }
        init { attach() }
        // Navigation can create a distinct Compose Dialog window during the phase.
        private val polling = object : Runnable {
            override fun run() { attach(); if (thread.isAlive) Handler(thread.looper).postDelayed(this, 20) }
        }
        private fun attach() {
            main {
                fun visit(view: View) {
                    if (view is DialogWindowProvider) add(view.window)
                    if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
                }
                add(ui.activity.window)
                WindowInspector.getGlobalWindowViews().forEach(::visit)
            }
        }
        private fun add(window: Window) { if (windows.add(window)) window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
        init { Handler(thread.looper).post(polling) }
        override fun close() {
            Handler(thread.looper).removeCallbacksAndMessages(null)
            main { windows.forEach { it.removeOnFrameMetricsAvailableListener(listener) } }
            thread.quitSafely(); thread.join(2000)
        }
        fun json(): JSONObject = synchronized(values) {
            JSONObject().put("totalDurationMs", JSONArray(values.map { it.first / 1e6 }))
                .put("deadlineMs", JSONArray(values.map { it.second / 1e6 }))
                .put("missedDeadline", values.count { it.second > 0 && it.first >= it.second })
                .put("callbackReportsDropped", droppedReports).put("windowsObserved", windows.size)
                .put("scope", "instrumented window frames, first-draw frames excluded; not FPS")
        }
    }

    private class HeapSampler(
        private val samplePss: Boolean = false, private val pssIntervalMs: Long = SESSION_PSS_INTERVAL_MS
    ) : Thread("baseline-heap-sampler"), AutoCloseable {
        val managed = AtomicLong()
        val native = AtomicLong()
        val samples = AtomicLong()
        val pss = AtomicLong()
        val pssSamples = AtomicLong()
        private val active = AtomicBoolean(true)

        private fun capture() {
            val runtime = Runtime.getRuntime()
            managed.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), ::maxOf)
            native.accumulateAndGet(Debug.getNativeHeapAllocatedSize(), ::maxOf)
            samples.incrementAndGet()
        }

        override fun run() {
            val info = if (samplePss) Debug.MemoryInfo() else null
            var nextPss = 0L
            while (active.get()) {
                capture()
                val now = SystemClock.elapsedRealtime()
                if (info != null && now >= nextPss) {
                    Debug.getMemoryInfo(info)
                    pss.accumulateAndGet(info.totalPss.toLong(), ::maxOf)
                    pssSamples.incrementAndGet()
                    nextPss = now + pssIntervalMs
                }
                try { sleep(20) } catch (_: InterruptedException) { }
            }
        }

        override fun close() {
            active.set(false)
            interrupt()
            join(2000)
            check(!isAlive) { "Memory sampler did not stop" }
            capture()
        }
    }
    private fun memory(): JSONObject {
        val info = Debug.MemoryInfo(); Debug.getMemoryInfo(info)
        val runtime = Runtime.getRuntime()
        return JSONObject().put("pssKiB", info.totalPss).put("managedBytes", runtime.totalMemory() - runtime.freeMemory())
            .put("nativeBytes", Debug.getNativeHeapAllocatedSize()).put("maxHeapBytes", runtime.maxMemory())
    }
    private fun fixtureDate(index: Int, dense: Boolean) = if (dense) month.atDay(1)
        else month.minusMonths(23L - index % 24).atDay(1 + index / 24 % 28)

    /** Streaming validation runs after the elapsed/memory measurement, not inside export timing. */
    private fun validateCsv(file: File, f: Fixture) {
        val seen = java.util.BitSet(f.size)
        var records = 0; var income = 0L; var expense = 0L
        val fields = mutableListOf<String>(); val field = StringBuilder(); var quoted = false
        fun record() {
            fields += field.toString(); field.setLength(0)
            if (records == 0) assertEquals(listOf("日期", "类型", "类别", "金额", "备注"), fields)
            else {
                assertEquals(5, fields.size)
                assertTrue(fields[4].startsWith("${f.token}-row-"))
                val index = fields[4].removePrefix("${f.token}-row-").substringBefore(',').toInt()
                assertTrue(index in 0 until f.size); assertFalse(seen[index]); seen.set(index)
                val isIncome = (index + index / 24) % 4 == 0
                val category = if (isIncome) 8 + (index / 4) % 2 else (index / 4 + index % 4) % 8
                val amount = 1000L + index.toLong() * 137 % 100000
                assertEquals(fixtureDate(index, f.dense).toString(), fields[0])
                assertEquals(if (isIncome) "收入" else "支出", fields[1])
                assertEquals("基线类别$category", fields[2])
                assertEquals(BigDecimal.valueOf(amount, 2).toPlainString(), fields[3])
                assertEquals("${f.token}-row-$index,\"备注\"\n" + "账".repeat(64), fields[4])
                if (isIncome) income += amount else expense += amount
            }
            fields.clear(); records++
        }
        java.io.PushbackReader(file.bufferedReader(), 1).use { input ->
            while (true) {
                val value = input.read(); if (value == -1) break
                val char = value.toChar()
                if (quoted) {
                    if (char == '"') {
                        val next = input.read()
                        if (next == '"'.code) field.append('"')
                        else { quoted = false; if (next != -1) input.unread(next) }
                    } else field.append(char)
                } else when (char) {
                    '"' -> { assertTrue(field.isEmpty()); quoted = true }
                    ',' -> { fields += field.toString(); field.setLength(0) }
                    '\n' -> record()
                    else -> field.append(char)
                }
            }
        }
        assertFalse(quoted)
        if (fields.isNotEmpty() || field.isNotEmpty()) record()
        assertEquals(f.size + 1, records); assertEquals(f.size, seen.cardinality())
        assertEquals(f.income, income); assertEquals(f.expense, expense)
    }
    private fun fingerprint(): String = io { db.businessFingerprint() }
    private fun queryPlans(): JSONObject = io {
        val plans = JSONObject()
        val projection = "SELECT t.id,t.categoryId,t.type,t.amountInFen,t.note,t.occurredAt,c.name,c.iconKey FROM transactions t INNER JOIN categories c ON c.id=t.categoryId "
        val queries = mapOf(
            "allTransactions" to projection + "WHERE t.ledgerId=? ORDER BY t.occurredAt DESC,t.createdAt DESC",
            "rangeTransactions" to projection + "WHERE t.ledgerId=? AND t.occurredAt BETWEEN ? AND ? ORDER BY t.occurredAt DESC,t.createdAt DESC",
            "yearSummaries" to """SELECT CAST(substr(occurredAt,1,4) AS INTEGER) AS year,
                COALESCE(SUM(CASE WHEN type='INCOME' THEN amountInFen ELSE 0 END),0) AS incomeInFen,
                COALESCE(SUM(CASE WHEN type='EXPENSE' THEN amountInFen ELSE 0 END),0) AS expenseInFen
                FROM transactions WHERE ledgerId=? GROUP BY substr(occurredAt,1,4) ORDER BY year DESC""")
        for ((name, sql) in queries) {
            val bindings = if (name == "rangeTransactions") arrayOf<Any>(-1L, "2000-01-01", "2099-12-31") else arrayOf<Any>(-1L)
            val rows = JSONArray()
            db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql", bindings).use { cursor ->
                while (cursor.moveToNext()) rows.put(cursor.getString(3))
            }
            plans.put(name, rows)
        }
        plans
    }
    private fun restoreSelection() {
        main { vm.selectLedger(originalLedger) }
        await { io { db.ledgerDao().getSelected()?.id } == originalLedger }
        ui.waitUntil(30_000) { vm.selectedLedger.value?.id == originalLedger }
        ui.waitForIdle()
    }
    private fun remove(id: Long) = io {
        db.withTransaction {
            db.openHelper.writableDatabase.execSQL("DELETE FROM transactions WHERE ledgerId = ?", arrayOf(id))
            db.openHelper.writableDatabase.execSQL("DELETE FROM ledgers WHERE id = ?", arrayOf(id))
        }
        created.remove(id)
    }
    private fun await(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 60_000
        while (SystemClock.uptimeMillis() < end) { if (condition()) return; SystemClock.sleep(10) }
        error("Timed out waiting for the actual operation")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { block() }
    private fun money(amount: Long) = "¥" + BigDecimal.valueOf(amount, 2).toPlainString()
}
