package com.yuanbao.ledger

import android.os.Bundle
import android.util.AtomicFile
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetEntity
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.AssetSnapshotEntity
import com.yuanbao.ledger.data.local.CSV_PAGE_SIZE
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.CsvImportRepository
import com.yuanbao.ledger.data.repository.CsvImportTarget
import com.yuanbao.ledger.data.repository.CsvLedgerBackupRepository
import com.yuanbao.ledger.data.repository.RoomCategoryRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.Ledger
import com.yuanbao.ledger.domain.readTransactionCsv
import com.yuanbao.ledger.domain.writeLedgerBackupCsv
import com.yuanbao.ledger.domain.writeTransactionCsv
import java.io.File
import java.io.StringWriter
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Prepares data independently of the app process that the host will terminate. */
class CsvProcessRestoreFixture {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val day = LocalDate.of(2026, 1, 1)

    @Test fun manageFixture() {
        val args = InstrumentationRegistry.getArguments()
        val action = args.getString("csvProcessFixture")
        assumeTrue(action in setOf("seed", "cleanup", "restore"))
        val tag = requireNotNull(args.getString("csvProcessTag"))
        require(tag.matches(Regex("[0-9]{8}-[0-9]{6}-[0-9]{6}")))
        val kind = args.getString("exportFixtureKind", "csv")
        require(kind in setOf("csv", "report", "compatibility", "backup"))
        val ledgerName = when (kind) {
            "report" -> "月报 PNG 进程恢复 $tag"
            "compatibility" -> "表格往返 ${tag.takeLast(6)}"
            "backup" -> "v2 备份进程恢复 $tag"
            else -> "CSV 进程恢复 $tag"
        }
        val otherName = "$ledgerName 隔离"
        val marker = AtomicFile(File(context.noBackupFilesDir, "$kind-process-$tag.txt"))
        val database = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        val result = try {
            runBlocking {
                when (action) {
                    "seed" -> seed(database, marker, ledgerName, otherName, kind)
                    "restore" -> {
                        check(kind == "backup")
                        val bytes = Base64.getDecoder().decode(requireNotNull(args.getString("savedBackupBase64")))
                        restoreBackup(database, bytes, ledgerName, otherName,
                            requireNotNull(args.getString("expectedBackupSha256")))
                    }
                    else -> cleanup(database, marker, setOf(ledgerName, otherName))
                }
            }
        } finally {
            database.close()
        }
        instrumentation.addResults(Bundle().apply { putString("csvProcessFixture", result.toString()) })
    }

    private suspend fun seed(
        db: AppDatabase, marker: AtomicFile, ledgerName: String, otherName: String, kind: String
    ): JSONObject {
        val report = kind == "report"
        val compatibility = kind == "compatibility"
        val backup = kind == "backup"
        val ledgers = db.ledgerDao()
        val fixtureDay = if (report) LocalDate.now().withDayOfMonth(1) else day
        val (originalId, fixtureId, otherId) = db.withTransaction {
            val existing = ledgers.observeAll().first()
            check(existing.none { it.name == ledgerName || it.name == otherName })
            val originalId = existing.single { it.isSelected }.id
            check(!marker.baseFile.exists())
            val state = marker.startWrite()
            try {
                state.write(originalId.toString().encodeToByteArray())
                marker.finishWrite(state)
            } catch (failure: Throwable) {
                marker.failWrite(state)
                throw failure
            }
            check(marker.readFully().decodeToString() == originalId.toString())
            ledgers.clearSelection()
            if (backup) return@withTransaction Triple(originalId, seedBackup(db, ledgerName, otherName), null)
            val fixtureId = ledgers.insert(LedgerEntity(name = ledgerName, isSelected = true))
            val otherId = ledgers.insert(LedgerEntity(name = otherName))
            val expenseName = when (kind) {
                "report" -> "月报支出"
                "compatibility" -> "表格差旅"
                else -> "跨页支出"
            }
            val incomeName = when (kind) {
                "report" -> "月报收入"
                "compatibility" -> "表格报销"
                else -> "跨页收入"
            }
            val expense = category(db, fixtureId, TransactionType.EXPENSE, expenseName)
            val income = category(db, fixtureId, TransactionType.INCOME, incomeName)
            val unrelated = category(db, otherId, TransactionType.EXPENSE, "隔离支出")
            if (report) {
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = expense,
                    type = TransactionType.EXPENSE, amountInFen = 12_575, note = "月报测试餐饮", occurredAt = fixtureDay))
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = expense,
                    type = TransactionType.EXPENSE, amountInFen = 2_425, note = "月报测试交通", occurredAt = fixtureDay))
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = income,
                    type = TransactionType.INCOME, amountInFen = 40_000, note = "月报测试收入", occurredAt = fixtureDay))
            } else if (compatibility) {
                category(db, otherId, TransactionType.EXPENSE, expenseName)
                category(db, otherId, TransactionType.INCOME, incomeName)
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = expense,
                    type = TransactionType.EXPENSE, amountInFen = 1_234_567_890_123_456L,
                    note = "差旅, \"往返\"\n第二行😀", occurredAt = LocalDate.of(2026, 11, 17)))
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = income,
                    type = TransactionType.INCOME, amountInFen = 3_050, note = "中文报销",
                    occurredAt = LocalDate.of(2024, 2, 29)))
            } else {
                for (index in 1..(CSV_PAGE_SIZE * 2 + 7)) {
                    val isIncome = index % 2 == 0
                    val type = if (isIncome) TransactionType.INCOME else TransactionType.EXPENSE
                    val category = if (isIncome) income else expense
                    val boundary = index == CSV_PAGE_SIZE + 1
                    val note = if (boundary) "账单-$index,\"跨页\"\n第二行😀" else "账单-$index"
                    val amount = if (boundary) 1_234_567_890_123_456L else index * 100L + 1
                    db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = category,
                        type = type, amountInFen = amount, note = note, occurredAt = day, createdAt = 42L, updatedAt = 42L))
                }
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = expense,
                    type = TransactionType.EXPENSE, amountInFen = 110, note = "同日较早创建", occurredAt = day,
                    createdAt = 41L, updatedAt = 41L))
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = income,
                    type = TransactionType.INCOME, amountInFen = 205, note = "跨年较早账单", occurredAt = day.minusDays(1)))
            }
            db.transactionDao().insert(TransactionEntity(ledgerId = otherId, categoryId = unrelated,
                type = TransactionType.EXPENSE, amountInFen = 999, note = "其他账本不得导出", occurredAt = fixtureDay))
            Triple(originalId, fixtureId, otherId)
        }
        val rows = RoomTransactionRepository(db, db.transactionDao()).getAllTransactions(fixtureId)
        val fixture = JSONObject().put("originalLedgerId", originalId).put("fixtureLedgerId", fixtureId)
            .put("rows", rows.size)
        if (backup) {
            val snapshot = CsvLedgerBackupRepository(db).snapshot(fixtureId)
            val writer = StringWriter()
            writeLedgerBackupCsv(writer, snapshot.backup, snapshot.bills)
            val bytes = writer.toString().encodeToByteArray()
            check(rows.size == 2)
            return fixture.put("bytes", bytes.size).put("sha256", sha256(bytes)).put("ledgerName", ledgerName)
                .put("categories", snapshot.backup.categories.size).put("assets", snapshot.backup.assets.size)
                .put("snapshots", snapshot.backup.snapshots.size)
        }
        if (report) {
            check(rows.size == 3 && rows.all { it.occurredAt == fixtureDay })
            return fixture.put("month", YearMonth.from(fixtureDay).toString()).put("ledgerName", ledgerName)
                .put("incomeInFen", rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountInFen })
                .put("expenseInFen", rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen })
        }
        // Use the ordinary full query as the reference for the app's paged export.
        check(rows.size == if (compatibility) 2 else CSV_PAGE_SIZE * 2 + 9)
        val writer = StringWriter()
        writeTransactionCsv(rows, writer, "CNY")
        val expected = writer.toString().encodeToByteArray()
        fixture.put("bytes", expected.size).put("sha256", sha256(expected))
        return if (compatibility) fixture.put("ledgerName", ledgerName)
            .put("targetLedgerId", requireNotNull(otherId)).put("targetLedgerName", otherName)
        else fixture.put("pageSize", CSV_PAGE_SIZE)
    }

    private suspend fun seedBackup(db: AppDatabase, name: String, targetName: String): Long {
        val source = db.ledgerDao().insert(LedgerEntity(name = name, note = "备份夹具, \"备注\"\n第二行",
            coverColor = 0xFF1234ABL, currencyCode = "JPY", isSelected = true))
        val target = db.ledgerDao().insert(LedgerEntity(name = targetName))
        val expense = db.categoryDao().insert(CategoryEntity(ledgerId = source, name = "自定义差旅",
            type = TransactionType.EXPENSE, iconKey = "A", sortOrder = 0, isCustom = true, isEnabled = false))
        val income = category(db, source, TransactionType.INCOME, "自定义报销")
        db.transactionDao().insert(TransactionEntity(ledgerId = source, categoryId = expense,
            type = TransactionType.EXPENSE, amountInFen = 12345, note = "车票, \"往返\"\n第二行",
            occurredAt = day, createdAt = 500, updatedAt = 600))
        db.transactionDao().insert(TransactionEntity(ledgerId = source, categoryId = income,
            type = TransactionType.INCOME, amountInFen = 5555, note = "报销",
            occurredAt = day.minusDays(1), createdAt = 300, updatedAt = 400))
        // An unused target-only category provides an isolation sentinel without changing its currency.
        category(db, target, TransactionType.EXPENSE, "目标账本专属")
        db.assetDao().insert(AssetEntity(ledgerId = source, name = "储蓄", kind = AssetKind.ASSET,
            balanceInFen = 900, createdAt = 101, accountType = AccountType.SAVINGS_CARD))
        db.assetDao().insert(AssetEntity(ledgerId = source, name = "信用卡", kind = AssetKind.LIABILITY,
            balanceInFen = 555, createdAt = 102, accountType = AccountType.CREDIT_CARD))
        db.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = source, capturedAt = 200,
            totalAssetsInFen = 700, totalLiabilitiesInFen = 100))
        db.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = source, capturedAt = 400,
            totalAssetsInFen = 900, totalLiabilitiesInFen = 555))
        return source
    }

    private suspend fun restoreBackup(
        db: AppDatabase, bytes: ByteArray, sourceName: String, targetName: String, expectedHash: String
    ): JSONObject {
        check(sha256(bytes) == expectedHash)
        val source = db.ledgerDao().observeAll().first().single { it.name == sourceName }
        val destination = db.ledgerDao().observeAll().first().single { it.name == targetName }
        val target = CsvImportTarget.Existing(Ledger(destination.id, targetName, destination.note,
            destination.coverColor, destination.currencyCode, destination.isSelected))
        val exports = CsvLedgerBackupRepository(db)
        val original = exports.snapshot(source.id)
        val input = readTransactionCsv(bytes.inputStream())
        check(input.backup == original.backup)
        check(input.bills.map { it.copy(line = 0) } == original.bills)
        val importer = CsvImportRepository(db, RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao()),
            RoomCategoryRepository(db, db.categoryDao()))
        val review = importer.review(target, input, emptyMap())
        check(!review.alreadyImported && !review.replacesAssets)
        val restored = importer.commit(target, input, emptyMap(), review, false)
        check(restored.ledgerId == destination.id)
        val actual = exports.snapshot(destination.id)
        check(actual.backup.info == original.backup.info.copy(sourceId = destination.id, name = targetName))
        check(actual.bills.map { it.copy(category = it.category.copy(sourceId = null)) } ==
            original.bills.map { it.copy(category = it.category.copy(sourceId = null)) })
        val categories = actual.backup.categories.associateBy { it.key.name }
        check("目标账本专属" in categories)
        original.backup.categories.forEach { category ->
            val saved = categories.getValue(category.key.name)
            check(saved.copy(key = saved.key.copy(sourceId = category.key.sourceId)) == category)
        }
        check(actual.backup.assets == original.backup.assets && actual.backup.snapshots == original.backup.snapshots)
        check(exports.snapshot(source.id) == original)
        check(importer.review(target, input, emptyMap()).alreadyImported)
        return JSONObject().put("sourceLedgerId", source.id).put("targetLedgerId", destination.id)
            .put("sha256", expectedHash).put("bills", actual.bills.size).put("assets", actual.backup.assets.size)
            .put("snapshots", actual.backup.snapshots.size).put("targetNamePreserved", true)
            .put("sourceUnchanged", true).put("recognizedAsImported", true)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private suspend fun category(db: AppDatabase, ledger: Long, type: TransactionType, name: String): Long =
        db.categoryDao().insert(CategoryEntity(ledgerId = ledger, type = type, name = name,
            iconKey = "账", sortOrder = 0, isCustom = true))

    private suspend fun cleanup(db: AppDatabase, marker: AtomicFile, fixtureNames: Set<String>): JSONObject {
        if (!marker.baseFile.exists()) return JSONObject().put("markerFound", false)
        val originalId = marker.readFully().decodeToString().toLong()
        val removed = db.withTransaction {
            val ledgers = db.ledgerDao()
            val existing = ledgers.observeAll().first()
            val original = existing.single { it.id == originalId }
            val owned = existing.filter { it.name in fixtureNames }
            check(original !in owned)
            val selected = existing.single { it.isSelected }
            check(selected.id == originalId || selected in owned)
            if (selected.id != originalId) {
                ledgers.clearSelection()
                ledgers.select(originalId)
            }
            for (ledger in owned) {
                db.transactionDao().deleteForLedger(ledger.id)
                db.openHelper.writableDatabase.execSQL("DELETE FROM memo_history WHERE ledgerId = ?", arrayOf(ledger.id))
                check(ledgers.delete(ledger.id) == 1)
            }
            check(ledgers.getSelected()?.id == originalId)
            check(ledgers.observeAll().first().none { it.name in fixtureNames })
            owned.size
        }
        marker.delete()
        return JSONObject().put("markerFound", true).put("restoredLedgerId", originalId).put("removedLedgers", removed)
    }
}
