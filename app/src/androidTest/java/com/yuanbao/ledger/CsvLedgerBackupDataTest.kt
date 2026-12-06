package com.yuanbao.ledger

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.*
import com.yuanbao.ledger.domain.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.StringWriter
import java.time.LocalDate

class CsvLedgerBackupDataTest {
    @Test fun roundTripKeepsSelectedLedgerNameAndRestoresExactSettingsAndHistory() = runBlocking {
        withDatabase { db, ledgers, importer ->
            val source = ledgers.createLedger(LedgerInput("旅行, 日本", "原始备注 \"一\"\n第二行", 0xFF1234ABL, "JPY"))
            val target = ledgers.createLedger(LedgerInput("用户选中的名字"))
            val other = ledgers.createLedger(LedgerInput("另一个账本"))
            val type = TransactionType.EXPENSE
            val first = db.categoryDao().insert(CategoryEntity(ledgerId = source, name = "同名", type = type, iconKey = "A",
                sortOrder = 100, isCustom = true, isEnabled = false))
            val second = db.categoryDao().insert(CategoryEntity(ledgerId = source, name = "同名", type = type, iconKey = "B",
                sortOrder = 101, isCustom = true))
            val date = LocalDate.of(2024, 2, 29)
            db.transactionDao().insert(TransactionEntity(ledgerId = source, categoryId = first, type = type,
                amountInFen = 12345, note = "午餐, \"报销\"\n备注", occurredAt = date, createdAt = 500, updatedAt = 600))
            db.transactionDao().insert(TransactionEntity(ledgerId = source, categoryId = second, type = type,
                amountInFen = 1, occurredAt = date, createdAt = 400, updatedAt = 400))
            db.assetDao().insert(AssetEntity(ledgerId = source, name = "信用卡", kind = AssetKind.LIABILITY,
                balanceInFen = 555, createdAt = 182, accountType = AccountType.CREDIT_CARD))
            db.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = source, capturedAt = 200, totalAssetsInFen = 900,
                totalLiabilitiesInFen = 555))
            val export = CsvLedgerBackupRepository(db).snapshot(source)
            assertTrue(export.filename().startsWith("旅行, 日本_JPY_账本${source}_"))
            val file = readTransactionCsv(StringWriter().also {
                writeLedgerBackupCsv(it, export.backup, export.bills)
            }.toString().byteInputStream())
            val destination = selectedTarget(db, target)
            val count = db.ledgerDao().firstLedgerId()
            val before = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM ledgers").use { it.moveToFirst(); it.getInt(0) }
            val result = importer.commit(destination, file, emptyMap(), importer.review(destination, file, emptyMap()), false)
            assertEquals(target, result.ledgerId)
            assertEquals("JPY", result.currency)
            assertEquals(count, db.ledgerDao().firstLedgerId())
            assertEquals(before, db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM ledgers").use { it.moveToFirst(); it.getInt(0) })
            val saved = db.csvImportDao().ledger(target)!!
            assertEquals("用户选中的名字", saved.name)
            assertEquals("JPY", saved.currencyCode)
            assertEquals(export.backup.info.note, saved.note)
            assertEquals(0xFF1234ABL, saved.coverColor)
            val imported = CsvLedgerBackupRepository(db).snapshot(target)
            assertEquals(listOf(12345L, 1L), imported.bills.map { it.amountInFen })
            assertEquals(listOf(500L, 400L), imported.bills.map { it.createdAt })
            assertEquals(600L, imported.bills.first().updatedAt!!)
            assertEquals(date, imported.bills.first().date)
            assertEquals(export.bills.first().note, imported.bills.first().note)
            assertEquals(2, imported.bills.map { it.category.sourceId }.distinct().size)
            assertEquals(mapOf("A" to false, "B" to true), imported.backup.categories.associate { it.icon to it.enabled })
            assertEquals(export.backup.assets, imported.backup.assets)
            assertEquals(export.backup.snapshots, imported.backup.snapshots)
            assertTrue(db.csvImportDao().backupBills(other).isEmpty())
            assertTrue(importer.review(destination, file, emptyMap()).alreadyImported)
        }
    }

    @Test fun backupUsesNewDraftNameAndSupportsSettingsOnly() = runBlocking {
        withDatabase { db, _, importer ->
            val ledgerNote = "  备份备注\n保留空白  "
            val file = readTransactionCsv("元宝记账CSV,v2\n账本,20,来源账本,HKD,\"$ledgerNote\",FF112233\n".byteInputStream())
            val draft = CsvImportTarget.New(name = "我填写的新账本")
            val result = importer.commit(draft, file, emptyMap(), importer.review(draft, file, emptyMap()), false)
            assertEquals("我填写的新账本", db.csvImportDao().ledger(result.ledgerId)?.name)
            assertEquals("HKD", db.csvImportDao().ledger(result.ledgerId)?.currencyCode)
            assertEquals(ledgerNote, db.csvImportDao().ledger(result.ledgerId)?.note)
            assertEquals(0, result.totals.count)
            db.openHelper.readableDatabase.query("SELECT count(*) FROM ledgers").use { it.moveToFirst(); assertEquals(2, it.getInt(0)) }
        }
    }

    @Test fun requiresAssetReplacementApprovalAndRollsBackOnSnapshotFailure() = runBlocking {
        withDatabase { db, ledgers, importer ->
            val id = ledgers.createLedger(LedgerInput("保留所选账本", note = "目标旧备注"))
            db.assetDao().insert(AssetEntity(ledgerId = id, name = "旧资产", kind = AssetKind.ASSET, balanceInFen = 350))
            val target = selectedTarget(db, id)
            expect<CsvImportException> { importer.review(target, file("USD"), emptyMap()) }
            val file = file("CNY", "资产账户,新资产,ASSET,CASH,8.00,120\n资产快照,120,8.00,0.00\n")
            val review = importer.review(target, file, emptyMap())
            assertTrue(review.replacesAssets)
            expect<CsvImportException> { importer.commit(target, file, emptyMap(), review, false) }
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER fail_restore BEFORE INSERT ON asset_snapshots BEGIN SELECT RAISE(ABORT, 'fixture'); END")
            expect<SQLiteConstraintException> { importer.commit(target, file, emptyMap(), review, false, replaceAssets = true) }
            assertEquals("目标旧备注", db.csvImportDao().ledger(id)?.note)
            assertEquals("旧资产", db.assetDao().getForLedger(id).single().name)
            assertFalse(db.csvImportDao().hasBatch(id, file.fingerprint))
            sql.execSQL("DROP TRIGGER fail_restore")
            val result = importer.commit(target, file, emptyMap(), review, false, replaceAssets = true)
            assertEquals(id, result.ledgerId)
            assertEquals("新资产", db.assetDao().getForLedger(id).single().name)
            assertEquals(120L, db.assetSnapshotDao().getForLedger(id).single().capturedAt)
        }
    }

    private suspend fun selectedTarget(db: AppDatabase, id: Long): CsvImportTarget.Existing {
        val ledger = db.csvImportDao().ledger(id)!!
        return CsvImportTarget.Existing(Ledger(id, ledger.name, ledger.note, ledger.coverColor, ledger.currencyCode, ledger.isSelected))
    }

    private fun file(currency: String, tail: String = "") = readTransactionCsv(
        ("元宝记账CSV,v2\n账本,20,来源账本,$currency,备份说明,FF112233\n" + tail).byteInputStream())

    private suspend fun withDatabase(action: suspend (AppDatabase, RoomLedgerRepository, CsvImportRepository) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao()).also { it.ensureDefaultLedger() }
            action(db, ledgers, CsvImportRepository(db, ledgers, RoomCategoryRepository(db, db.categoryDao())))
        } finally { db.close() }
    }

    private suspend inline fun <reified T : Throwable> expect(crossinline action: suspend () -> Unit) {
        try { action() } catch (error: Throwable) {
            if (error is T) return
            throw error
        }
        fail("Expected ${T::class.java.simpleName}")
    }
}
