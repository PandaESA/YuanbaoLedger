package com.yuanbao.ledger

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.data.repository.CsvLedgerBackupRepository
import com.yuanbao.ledger.domain.CsvBillTotals
import com.yuanbao.ledger.domain.readTransactionCsv
import com.yuanbao.ledger.domain.writeTransactionCsv
import dagger.hilt.internal.GeneratedComponentManager
import javax.inject.Provider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.io.StringWriter
import java.time.LocalDate

/** Real DocumentsUI delivery, independent ledgers, and actual bytes in the chosen document. */
class CsvExportLifecycleTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val picker by lazy { NativeDocumentPicker(automation) }
    private lateinit var database: AppDatabase
    private var previous: Long? = null
    private var ledger = 0L
    private var otherLedger = 0L
    private var restoreLedger = 0L
    private var documentName = ""
    private var originalFlags = 0
    private var pendingSnapshot: File? = null
    private val fixture = object : TestWatcher() {
        override fun starting(description: Description) = runBlocking {
            database = AppDatabase.builder(context, "yuanbao-ledger.db").build()
            RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
            previous = database.ledgerDao().getSelected()?.id
            database.withTransaction {
                database.ledgerDao().clearSelection()
                ledger = database.ledgerDao().insert(LedgerEntity(name = "CSV恢复验收", isSelected = true))
                otherLedger = database.ledgerDao().insert(LedgerEntity(name = "CSV隔离账本"))
                restoreLedger = database.ledgerDao().insert(LedgerEntity(name = "CSV恢复目标"))
                val expense = database.categoryDao().getGlobalForType(TransactionType.EXPENSE).first { it.name == "餐饮" }.id
                val income = database.categoryDao().getGlobalForType(TransactionType.INCOME).first { it.name == "工资" }.id
                database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = expense, type = TransactionType.EXPENSE,
                    amountInFen = 1234567890123456L, note = "出差, \"餐费\"\n第二行", occurredAt = LocalDate.of(2024,12,31)))
                database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = income, type = TransactionType.INCOME,
                    amountInFen = 10001L, note = "跨年收入", occurredAt = LocalDate.of(2025,1,1)))
                database.transactionDao().insert(TransactionEntity(ledgerId = otherLedger, categoryId = expense, type = TransactionType.EXPENSE,
                    amountInFen = 9999L, note = "MUST-NOT-EXPORT-OTHER-LEDGER", occurredAt = LocalDate.of(2025,1,1)))
            }
            originalFlags = automation.serviceInfo.flags
            automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        }
        override fun finished(description: Description) {
            try {
                pendingSnapshot?.delete()
                if (documentName.isNotEmpty()) picker.removeDownload(documentName)
                runBlocking { database.withTransaction {
                    val sql = database.openHelper.writableDatabase
                    val ids = arrayOf(ledger, otherLedger, restoreLedger)
                    sql.execSQL("DELETE FROM memo_history WHERE ledgerId IN (?, ?, ?)", ids)
                    sql.execSQL("DELETE FROM ledgers WHERE id IN (?, ?, ?)", ids)
                    previous?.let { database.ledgerDao().select(it) }
                } }
            } finally {
                database.close()
                automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(fixture).around(compose)

    @Test fun recreatedActivitySavesAllSelectedLedgerRowsToRealDocument() {
        val expected = runBlocking {
            val dao = database.transactionDao()
            val category = database.categoryDao().getGlobalForType(TransactionType.EXPENSE).first { it.name == "餐饮" }
            database.withTransaction {
                // Cross the page boundary with identical date and creation keys.
                repeat(CSV_PAGE_SIZE + 5) { i ->
                    dao.insert(TransactionEntity(ledgerId = ledger, categoryId = category.id,
                        type = TransactionType.EXPENSE, amountInFen = i + 100L, note = "同日 $i",
                        occurredAt = LocalDate.of(2025, 1, 1), createdAt = 1, updatedAt = 1))
                }
            }
            val rows = RoomTransactionRepository(database, dao).getAllTransactions(ledger)
            StringWriter().also { writeTransactionCsv(rows, it) }.toString()
        }
        openExport()
        documentName = "ledger-csv-recreate-${System.nanoTime()}.csv"
        picker.setFilename(documentName)
        picker.recreateCaller(compose.activity)
        picker.confirmSave()
        waitForStatus("账单已导出")
        val content = picker.readDownload(documentName).toString(Charsets.UTF_8)
        assertEquals(expected, content)
        assertTrue("CSV must contain its header after Activity recreation; the chosen document was empty", content.startsWith("日期,类型,类别,金额,备注\n"))
        assertTrue(content.contains("\"2024-12-31\",\"支出\",\"餐饮\",\"12345678901234.56\""))
        assertTrue(content.contains("\"2025-01-01\",\"收入\",\"工资\",\"100.01\""))
        assertTrue(content.contains("出差, \"\"餐费\"\"\n第二行"))
        assertFalse(content.contains("MUST-NOT-EXPORT-OTHER-LEDGER"))
        compose.onNodeWithText("数据导出").assertIsDisplayed().assertIsEnabled()
    }

    @Test fun recreatedActivityCancelsSelectionAndAllowsRetry() {
        openExport()
        picker.recreateCaller(compose.activity)
        picker.cancel()
        waitForStatus("已取消导出")
        compose.onNodeWithText("数据导出").assertIsDisplayed().assertIsEnabled()
        assertFalse("Cancellation must remove this export snapshot", pendingSnapshot!!.exists())
    }

    @Test fun backupIncludesSourceSettingsAndAssetsAfterFilePickerRecreation() {
        runBlocking {
            database.ledgerDao().updateDetails(ledger, "CSV恢复验收", "来源备注", 0xFF922455L, "CNY")
            database.assetDao().insert(AssetEntity(ledgerId = ledger, name = "备用金", kind = AssetKind.ASSET,
                balanceInFen = 34500, createdAt = 18, accountType = AccountType.CASH))
            database.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = ledger, capturedAt = 19,
                totalAssetsInFen = 34500, totalLiabilitiesInFen = 0))
        }
        openExport("导出账本备份 CSV")
        documentName = "ledger-csv-recreate-backup-${System.nanoTime()}.csv"
        val filename = picker.filename()
        assertTrue(filename, filename.startsWith("CSV恢复验收_CNY_账本${ledger}_"))
        picker.setFilename(documentName)
        picker.recreateCaller(compose.activity)
        picker.confirmSave()
        waitForStatus("账本备份已导出")
        val source = readTransactionCsv(picker.readDownload(documentName).inputStream())
        val backup = requireNotNull(source.backup)
        assertEquals(ledger, backup.info.sourceId)
        assertEquals("来源备注", backup.info.note)
        assertEquals(0xFF922455L, backup.info.coverColor)
        assertEquals(34500L, backup.assets.single().balance)
        assertEquals(19L, backup.snapshots.single().capturedAt)
        assertEquals(2, source.bills.size)
        assertFalse(source.bills.any { it.note == "MUST-NOT-EXPORT-OTHER-LEDGER" })

        openImport(documentName)
        selectRestoreTarget()
        restore()
        runBlocking {
            val saved = CsvLedgerBackupRepository(database).snapshot(restoreLedger)
            assertEquals(CsvBillTotals.from(source.bills), CsvBillTotals.from(saved.bills))
            assertEquals(source.bills.map { it.copy(line = 0) }, saved.bills)
            assertEquals(backup.categories, saved.backup.categories)
            assertEquals(backup.info.note, saved.backup.info.note)
            assertEquals(backup.assets, saved.backup.assets)
            assertEquals(backup.snapshots, saved.backup.snapshots)
        }

        compose.onNodeWithContentDescription("返回设置").performClick()
        val existing = picker.readDownload(documentName)
        val cache = File(context.cacheDir, "csv_exports")
        val cachedBefore = cache.list().orEmpty().toSet()
        val note = "x".repeat(65_537)
        runBlocking {
            val original = database.csvImportDao().backupBills(ledger).first()
            database.transactionDao().insert(original.copy(id = 0, note = note))
        }
        clickSetting("导出账本备份 CSV")
        awaitText("单个字段最多 65,536 个字符", substring = true)
        assertFalse(picker.isOpen())
        assertEquals(cachedBefore, cache.list().orEmpty().toSet())
        assertArrayEquals(existing, picker.readDownload(documentName))
        runBlocking { assertTrue(database.csvImportDao().backupBills(ledger).any { it.note == note }) }
    }

    @Test fun legacyLongNotesRestoreFromOriginalFileAndRollBackOnSnapshotFailure() =
        restoreLegacy("00-lf-ba300000-backup.csv", 30_000, "x".repeat(300), interruptWrite = true)

    @Test fun legacyBillCountRestoresFromOriginalFileWithoutOmissions() =
        restoreLegacy("00-lf-ba100001-backup.csv", 100_001, "", interruptWrite = false)

    @Test fun backupRetriesAfterStorageFullDuringGenerationSaveAndRestore() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("storageFullFixture") == "true")
        assertEquals("YuanbaoV2Enospc_API28", shell("getprop ro.kernel.qemu.avd_name"))
        val snapshots = CsvLedgerBackupRepository(database)
        runBlocking {
            val category = database.categoryDao().insert(CategoryEntity(ledgerId = ledger, name = "限额测试分类",
                type = TransactionType.EXPENSE, iconKey = "📝", sortOrder = 100, isCustom = true))
            database.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = category,
                type = TransactionType.EXPENSE, amountInFen = 298, note = "带引号\",\n" + "x".repeat(16_384),
                occurredAt = LocalDate.of(2025, 1, 2), createdAt = 32, updatedAt = 33))
            val asset = AssetEntity(ledgerId = ledger, name = "备份现金", kind = AssetKind.ASSET,
                accountType = AccountType.CASH, balanceInFen = 4200, createdAt = 40)
            val history = AssetSnapshotEntity(ledgerId = ledger, capturedAt = 41,
                totalAssetsInFen = 4200, totalLiabilitiesInFen = 230)
            database.assetDao().insert(asset)
            database.assetSnapshotDao().insert(history)
            database.assetDao().insert(asset.copy(ledgerId = restoreLedger, name = "目标原资产", balanceInFen = 127))
            database.assetSnapshotDao().insert(history.copy(ledgerId = restoreLedger, totalAssetsInFen = 127))
            database.ledgerDao().updateDetails(restoreLedger, "CSV恢复目标", "目标原备注", 0xFF112211L, "CNY")
        }
        val source = runBlocking { snapshots.snapshot(ledger) }
        val oldTarget = runBlocking { snapshots.snapshot(restoreLedger) }

        openExport("导出账本备份 CSV")
        documentName = "ledger-csv-recreate-enospc-${System.nanoTime()}.csv"
        picker.setFilename(documentName)
        picker.confirmSave()
        waitForStatus("账本备份已导出")
        val saved = picker.readDownload(documentName)
        assertTrue(saved.size > 4_096)
        val parsed = readTransactionCsv(saved.inputStream(), allowLegacyBackup = false)
        assertEquals(CsvBillTotals.from(source.bills), CsvBillTotals.from(parsed.bills))
        assertEquals(source.backup, parsed.backup)

        val cache = File(context.cacheDir, "csv_exports")
        withLimitedBackupCache(cache) {
            clickSetting("导出账本备份 CSV")
            waitForStatus("无法生成账本备份，请检查可用存储空间后重试")
            compose.onNodeWithText("账本备份已导出").assertDoesNotExist()
            assertFalse(picker.isOpen())
            assertTrue(cache.list().orEmpty().isEmpty())
        }
        assertArrayEquals(saved, picker.readDownload(documentName))
        assertEquals(source, runBlocking { snapshots.snapshot(ledger) })

        val control = Uri.parse("content://com.yuanbao.ledger.test.export-control")
        val provider = context.contentResolver
        val modes = listOf("fail_enospc", "fail_enospc_no_delete", "normal")
        try {
            for (mode in modes) {
                provider.call(control, "arm", mode, null)
                val destination = "storage-full-$mode-${System.nanoTime()}.csv"
                clickSetting("导出账本备份 CSV")
                picker.awaitOpen()
                picker.selectRoot("Ledger test exports")
                picker.setFilename(destination)
                picker.confirmSave()
                val status = when (mode) {
                    "fail_enospc" -> "导出失败，请检查保存位置的可用空间后重试"
                    "fail_enospc_no_delete" -> "导出失败，目标文件可能不完整，请重新导出"
                    else -> "账本备份已导出"
                }
                waitForStatus(status)
                val docs = JSONObject(provider.call(control, "state", null, null)!!.getString("json")!!).getJSONArray("documents")
                val document = (0 until docs.length()).map { docs.getJSONObject(it) }.single { it.getString("name") == destination }
                assertTrue(document.getInt("writes") > 0)
                assertTrue(cache.list().orEmpty().isEmpty())
                if (mode == "fail_enospc") {
                    assertTrue(document.getBoolean("deleted"))
                    assertFalse(document.getBoolean("exists"))
                } else if (mode == "fail_enospc_no_delete") {
                    assertTrue(document.getBoolean("exists"))
                    assertTrue(document.getLong("size") in 1 until saved.size.toLong())
                } else {
                    assertArrayEquals(saved, provider.openInputStream(Uri.parse(document.getString("uri")))!!.use { it.readBytes() })
                }
                assertArrayEquals(saved, picker.readDownload(documentName))
            }
        } finally { provider.call(control, "reset", null, null) }

        openImport(documentName)
        selectRestoreTarget()
        val content = compose.onNodeWithContentDescription("CSV 导入内容")
        content.performScrollToNode(hasText("确认替换资产账户与历史"))
        compose.onNodeWithContentDescription("确认替换资产账户与历史").performClick()
        val appDatabase = applicationDatabase()
        val previousLimit = runBlocking {
            appDatabase.withTransaction {
                val sql = appDatabase.openHelper.writableDatabase
                sql.execSQL("CREATE TABLE storage_full_fixture (payload BLOB NOT NULL)")
                sql.execSQL("""CREATE TRIGGER storage_full_fixture_before_snapshot BEFORE INSERT ON asset_snapshots
                    WHEN NEW.ledgerId = $restoreLedger BEGIN INSERT INTO storage_full_fixture VALUES (zeroblob(1048576)); END""")
                val previous = sql.pragmaNumber("max_page_count")
                // Leave room for the bills and asset replacement, then exhaust the quota at the history insert.
                val pages = sql.pragmaNumber("page_count") + 131_072 / sql.pragmaNumber("page_size")
                assertEquals(pages, sql.pragmaNumber("max_page_count = $pages"))
                previous
            }
        }
        try {
            clickRestore()
            awaitText("存储空间不足，账本未写入本批数据。请释放空间后重试。")
            compose.onNodeWithText("导入完成").assertDoesNotExist()
            runBlocking {
                assertEquals(oldTarget, snapshots.snapshot(restoreLedger))
                assertEquals(source, snapshots.snapshot(ledger))
                assertFalse(database.csvImportDao().hasBatch(restoreLedger, parsed.fingerprint))
                database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM memo_history WHERE ledgerId = ?",
                    arrayOf(restoreLedger)).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
            }
        } finally {
            runBlocking {
                appDatabase.withTransaction {
                    val sql = appDatabase.openHelper.writableDatabase
                    assertEquals(previousLimit, sql.pragmaNumber("max_page_count = $previousLimit"))
                    sql.execSQL("DROP TRIGGER storage_full_fixture_before_snapshot")
                    sql.execSQL("DROP TABLE storage_full_fixture")
                }
            }
        }
        restore()
        runBlocking {
            val restored = snapshots.snapshot(restoreLedger)
            assertEquals(CsvBillTotals.from(source.bills), CsvBillTotals.from(restored.bills))
            assertEquals(source.bills.map { it.copy(category = it.category.copy(sourceId = null)) },
                restored.bills.map { it.copy(category = it.category.copy(sourceId = null)) })
            assertEquals(source.backup.assets, restored.backup.assets)
            assertEquals(source.backup.snapshots, restored.backup.snapshots)
            assertTrue(database.csvImportDao().hasBatch(restoreLedger, parsed.fingerprint))
            assertEquals(source, snapshots.snapshot(ledger))
        }
        assertArrayEquals(saved, picker.readDownload(documentName))
    }

    private fun SupportSQLiteDatabase.pragmaNumber(pragma: String) = query("PRAGMA $pragma").use {
        check(it.moveToFirst())
        it.getLong(0)
    }

    private fun applicationDatabase(): AppDatabase {
        // max_page_count is connection-local. Target the app's writer without adding a production test hook.
        val component = (context.applicationContext as GeneratedComponentManager<*>).generatedComponent()!!
        val field = component.javaClass.getDeclaredField("provideDatabaseProvider").apply { isAccessible = true }
        return (field.get(component) as Provider<*>).get() as AppDatabase
    }

    private fun withLimitedBackupCache(cache: File, action: () -> Unit) {
        val path = cache.canonicalPath
        assertEquals("/data/data/com.yuanbao.ledger/cache/csv_exports", path)
        assertEquals("Enforcing", shell("getenforce"))
        assertTrue(shell("su 0 cat /proc/self/mountinfo").lineSequence().none { " $path " in it })
        val label = shell("su 0 ls -Zd $path").substringBefore(' ')
        assertTrue(Regex("u:object_r:app_data_file:s0(?::c\\d+(?:,c\\d+)*)?").matches(label))
        val uid = Process.myUid()
        val options = "size=4096,uid=$uid,gid=$uid,mode=0700,fscontext=u:object_r:tmpfs:s0,context=\\\"$label\\\""
        val script = File.createTempFile("storage-quota-", ".sh", context.cacheDir)
        try {
            script.writeText("mount -t tmpfs -o \"$options\" yuanbao-enospc $path 2>&1 && echo mounted\n")
            assertEquals("mounted", shell("su 0 sh ${script.canonicalPath}"))
            try {
                val probe = File(cache, "fixture-quota-probe")
                val fd = Os.open(probe.path, OsConstants.O_CREAT or OsConstants.O_WRONLY or OsConstants.O_EXCL, 0x180)
                try {
                    assertEquals(4096, Os.write(fd, ByteArray(4096), 0, 4096))
                    assertEquals(OsConstants.ENOSPC, assertThrows(ErrnoException::class.java) {
                        Os.write(fd, byteArrayOf(1), 0, 1)
                    }.errno)
                } finally {
                    Os.close(fd)
                    assertTrue(probe.delete())
                }
                action()
            } finally {
                script.writeText("umount $path 2>&1 && echo unmounted\n")
                assertEquals("unmounted", shell("su 0 sh ${script.canonicalPath}"))
            }
        } finally {
            script.delete()
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.reader().readText().trim() }

    private fun restoreLegacy(name: String, count: Int, note: String, interruptWrite: Boolean) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("historicalV2") == "true")
        runBlocking {
            database.ledgerDao().updateDetails(restoreLedger, "CSV恢复目标", "原目标备注", 0xFF112233L, "CNY")
            database.assetDao().insert(AssetEntity(ledgerId = restoreLedger, name = "原目标资产", kind = AssetKind.ASSET, balanceInFen = 101))
            database.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = restoreLedger, capturedAt = 111,
                totalAssetsInFen = 101, totalLiabilitiesInFen = 0))
        }
        openSettings()
        openImport(name)
        awaitText("旧版大备份可整份恢复", substring = true)
        awaitText("旧版大备份请恢复到新建账本", substring = true)
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
        selectRestoreTarget()
        val content = compose.onNodeWithContentDescription("CSV 导入内容")
        content.performScrollToNode(hasText("确认替换资产账户与历史"))
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
        compose.onNodeWithContentDescription("确认替换资产账户与历史").performClick()
        if (interruptWrite) {
            val sql = database.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER fail_v2_ui BEFORE INSERT ON asset_snapshots BEGIN SELECT RAISE(ABORT, 'fixture'); END")
            try {
                clickRestore()
                awaitText("导入失败，账本未写入本批数据，可重新尝试", timeout = 120_000)
                runBlocking {
                    assertTrue(database.csvImportDao().backupBills(restoreLedger).isEmpty())
                    assertEquals("原目标备注", database.csvImportDao().ledger(restoreLedger)?.note)
                    assertEquals("原目标资产", database.assetDao().getForLedger(restoreLedger).single().name)
                    assertEquals(111L, database.assetSnapshotDao().getForLedger(restoreLedger).single().capturedAt)
                    assertTrue(database.categoryDao().getManagedForLedger(restoreLedger, TransactionType.EXPENSE)
                        .none { it.name == "Synthetic expense" })
                }
            } finally { sql.execSQL("DROP TRIGGER fail_v2_ui") }
        }
        restore()
        awaitText("$count 笔账单")
        runBlocking {
            val saved = CsvLedgerBackupRepository(database).snapshot(restoreLedger)
            assertEquals("No personal data", saved.backup.info.note)
            assertEquals(0xFFAABBCCL, saved.backup.info.coverColor)
            assertEquals(listOf("income" to false, "food" to true).toSet(),
                saved.backup.categories.map { it.icon to it.enabled }.toSet())
            val time = 1_733_100_000_000L
            assertEquals(listOf("Synthetic cash" to 123456L, "Synthetic card" to 1234L),
                saved.backup.assets.map { it.name to it.balance })
            assertEquals(setOf(Triple(time, 123456L, 1234L), Triple(time + 1, 124567L, 2345L)),
                saved.backup.snapshots.map { Triple(it.capturedAt, it.assets, it.liabilities) }.toSet())
            val seen = BooleanArray(count)
            for (bill in saved.bills) {
                val i = (requireNotNull(bill.createdAt) - time).toInt()
                check(i in seen.indices && !seen[i]) { "Unexpected bill index $i" }
                seen[i] = true
                assertEquals(LocalDate.of(2025, 1, 1).plusDays((i % 300).toLong()), bill.date)
                assertEquals(time + count + i, bill.updatedAt)
                assertEquals((i % 991 + 1).toLong(), bill.amountInFen)
                assertEquals(note, bill.note)
                assertEquals(if (i % 2 == 0) "Synthetic expense" else "Synthetic income", bill.category.name)
                assertEquals(if (i % 2 == 0) TransactionType.EXPENSE else TransactionType.INCOME, bill.category.type)
            }
            assertTrue(seen.all { it })
            val totals = CsvBillTotals.from(saved.bills)
            assertEquals((1 until count step 2).sumOf { (it % 991 + 1).toLong() }, totals.income.toLong())
            assertEquals((0 until count step 2).sumOf { (it % 991 + 1).toLong() }, totals.expense.toLong())
        }
        compose.onNodeWithContentDescription("返回设置").performClick()
        openImport(name)
        selectRestoreTarget()
        content.performScrollToNode(hasText("此文件已导入该账本", substring = true))
        compose.onNodeWithText("确认导入").assertIsNotEnabled()
    }

    private fun openExport(action: String = "数据导出") {
        openSettings()
        val directory = File(context.cacheDir, "csv_exports")
        val before = directory.listFiles().orEmpty().map { it.name }.toSet()
        clickSetting(action)
        picker.awaitOpen()
        pendingSnapshot = directory.listFiles().orEmpty().single { it.name !in before }
        picker.selectDownloads()
    }

    private fun openSettings() {
        compose.waitUntil(30_000) { compose.activity.isStartupComplete }
        compose.onNodeWithContentDescription("我的").performClick()
        compose.onNodeWithText("设置", substring = false).performScrollTo().performClick()
    }

    private fun clickSetting(action: String) {
        compose.onNodeWithContentDescription("设置列表").performScrollToNode(hasText(action))
        compose.onNodeWithText(action).performClick()
    }

    private fun openImport(name: String) {
        clickSetting("导入 CSV")
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("选择 CSV 文件") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("选择 CSV 文件").performClick()
        picker.openImport(name)
        awaitText("文件预览", timeout = 90_000)
    }

    private fun selectRestoreTarget() {
        val content = compose.onNodeWithContentDescription("CSV 导入内容")
        val selected = hasText("CSV恢复验收 · 人民币（CNY）")
        content.performScrollToNode(selected)
        compose.waitUntil(25_000) { compose.onAllNodes(selected and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(selected).performClick()
        compose.onNodeWithText("CSV恢复目标 · 人民币（CNY）").performClick()
    }

    private fun clickRestore() {
        compose.waitUntil(25_000) { compose.onAllNodes(hasText("确认导入") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("确认导入").performClick()
    }

    private fun restore() {
        clickRestore()
        awaitText("导入完成", timeout = 120_000)
    }

    private fun awaitText(label: String, substring: Boolean = false, timeout: Long = 25_000) {
        compose.waitUntil(timeout) { runCatching { compose.onAllNodesWithText(label, substring = substring).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
    }
    private fun waitForStatus(status: String) {
        compose.waitUntil(20_000) { runCatching { compose.onAllNodesWithText(status).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
        compose.onNodeWithContentDescription("设置列表").assertExists()
        compose.onNodeWithText(status).assertIsDisplayed()
    }
}
