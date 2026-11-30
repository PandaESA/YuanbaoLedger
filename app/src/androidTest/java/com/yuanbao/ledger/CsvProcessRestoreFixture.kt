package com.yuanbao.ledger

import android.os.Bundle
import android.util.AtomicFile
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.CSV_PAGE_SIZE
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.writeTransactionCsv
import java.io.File
import java.io.StringWriter
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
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
        assumeTrue(action == "seed" || action == "cleanup")
        val tag = requireNotNull(args.getString("csvProcessTag"))
        require(tag.matches(Regex("[0-9]{8}-[0-9]{6}-[0-9]{6}")))
        val kind = args.getString("exportFixtureKind", "csv")
        require(kind == "csv" || kind == "report")
        val report = kind == "report"
        val ledgerName = if (report) "月报 PNG 进程恢复 $tag" else "CSV 进程恢复 $tag"
        val otherName = "$ledgerName 隔离"
        val marker = AtomicFile(File(context.noBackupFilesDir, "$kind-process-$tag.txt"))
        val database = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        val result = try {
            runBlocking {
                if (action == "seed") seed(database, marker, ledgerName, otherName, report)
                else cleanup(database, marker, setOf(ledgerName, otherName))
            }
        } finally {
            database.close()
        }
        instrumentation.addResults(Bundle().apply { putString("csvProcessFixture", result.toString()) })
    }

    private suspend fun seed(
        db: AppDatabase, marker: AtomicFile, ledgerName: String, otherName: String, report: Boolean
    ): JSONObject {
        val ledgers = db.ledgerDao()
        val fixtureDay = if (report) LocalDate.now().withDayOfMonth(1) else day
        val (originalId, fixtureId) = db.withTransaction {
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
            val fixtureId = ledgers.insert(LedgerEntity(name = ledgerName, isSelected = true))
            val otherId = ledgers.insert(LedgerEntity(name = otherName))
            val expense = category(db, fixtureId, TransactionType.EXPENSE, if (report) "月报支出" else "跨页支出")
            val income = category(db, fixtureId, TransactionType.INCOME, if (report) "月报收入" else "跨页收入")
            val unrelated = category(db, otherId, TransactionType.EXPENSE, "隔离支出")
            if (report) {
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = expense,
                    type = TransactionType.EXPENSE, amountInFen = 12_575, note = "月报测试餐饮", occurredAt = fixtureDay))
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = expense,
                    type = TransactionType.EXPENSE, amountInFen = 2_425, note = "月报测试交通", occurredAt = fixtureDay))
                db.transactionDao().insert(TransactionEntity(ledgerId = fixtureId, categoryId = income,
                    type = TransactionType.INCOME, amountInFen = 40_000, note = "月报测试收入", occurredAt = fixtureDay))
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
            originalId to fixtureId
        }
        val rows = RoomTransactionRepository(db, db.transactionDao()).getAllTransactions(fixtureId)
        val fixture = JSONObject().put("originalLedgerId", originalId).put("fixtureLedgerId", fixtureId)
            .put("rows", rows.size)
        if (report) {
            check(rows.size == 3 && rows.all { it.occurredAt == fixtureDay })
            return fixture.put("month", YearMonth.from(fixtureDay).toString()).put("ledgerName", ledgerName)
                .put("incomeInFen", rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountInFen })
                .put("expenseInFen", rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountInFen })
        }
        // Use the ordinary full query as the reference for the app's paged export.
        check(rows.size == CSV_PAGE_SIZE * 2 + 9)
        val writer = StringWriter()
        writeTransactionCsv(rows, writer, "CNY")
        val expected = writer.toString().encodeToByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(expected).joinToString("") { "%02x".format(it) }
        return fixture.put("pageSize", CSV_PAGE_SIZE).put("bytes", expected.size).put("sha256", digest)
    }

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
