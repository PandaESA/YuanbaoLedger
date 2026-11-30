package com.yuanbao.ledger

import android.database.Cursor
import android.database.sqlite.SQLiteConstraintException
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.CsvImportBatch
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomAssetRepository
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.TransactionInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LegacyRoomMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @get:Rule
    val migrationHelper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @Test fun migrateV1ToV8() = verifyMigration(1)
    @Test fun migrateV2ToV8() = verifyMigration(2)
    @Test fun migrateV3ToV8() = verifyMigration(3)
    @Test fun migrateV4ToV8() = verifyMigration(4)
    @Test fun migrateV5ToV8() = verifyMigration(5)

    private fun verifyMigration(sourceVersion: Int) {
        runBlocking(Dispatchers.IO) {
            val name = "room-v$sourceVersion-${UUID.randomUUID()}.db"
            try {
                val legacyData = migrationHelper.createDatabase(name, sourceVersion).use { source ->
                    assertEquals(sourceVersion, source.version)
                    assertEquals(tablesForVersion(sourceVersion), userTables(source))
                    seedLegacyRows(source, sourceVersion)
                    userTables(source).associateWith { table ->
                        source.query("SELECT * FROM `$table` ORDER BY id").use { cursor ->
                            TableContents(cursor.columnNames.toList(), cursor.readRows())
                        }
                    }
                }

                val db = AppDatabase.builder(context, name).build()
                val billId: Long
                val cashId: Long
                try {
                    // Opening through the application's builder runs and validates the registered migrations.
                    val sqlite = db.openHelper.writableDatabase
                    assertEquals(8, sqlite.version)
                    assertEquals(tablesForVersion(8), userTables(sqlite))
                    assertEquals(listOf(listOf("ok")), rows(sqlite, "PRAGMA integrity_check"))
                    assertTrue(rows(sqlite, "PRAGMA foreign_key_check").isEmpty())
                    for ((table, original) in legacyData) {
                        val columns = original.columns.joinToString { "`$it`" }
                        assertEquals(table, original.rows, rows(sqlite, "SELECT $columns FROM `$table` ORDER BY id"))
                    }
                    verifyBackfills(sqlite, sourceVersion)
                    assertThrows(SQLiteConstraintException::class.java) {
                        sqlite.execSQL("UPDATE transactions SET ledgerId = 99 WHERE id = 20")
                    }
                    assertThrows(SQLiteConstraintException::class.java) {
                        sqlite.execSQL("DELETE FROM categories WHERE id = 7")
                    }

                    val transactions = RoomTransactionRepository(db, db.transactionDao())
                    assertEquals(listOf(20L), transactions.getAllTransactions(1).map { it.id })
                    assertEquals(listOf(30L), transactions.getAllTransactions(2).map { it.id })
                    billId = transactions.addTransaction(
                        TransactionInput(1, 8, TransactionType.INCOME, 75_099, "升级后记账", LocalDate.of(2026, 2, 1))
                    )
                    assertTrue(billId > 30)

                    RoomBudgetRepository(db).setMonthlyBudget(1, YearMonth.of(2026, 2), 91_000)
                    val assets = RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao())
                    cashId = assets.addAsset(1, "升级后现金", AssetKind.ASSET, 700, AccountType.CASH)
                    db.csvImportDao().insertBatch(CsvImportBatch(1, "migration-test-batch"))
                } finally {
                    db.close()
                }

                val reopened = AppDatabase.builder(context, name).build()
                try {
                    assertEquals(1L, reopened.ledgerDao().getSelected()?.id)
                    val transactions = RoomTransactionRepository(reopened, reopened.transactionDao())
                    val newBill = transactions.getAllTransactions(1).first()
                    assertEquals(billId, newBill.id)
                    assertEquals(75_099L, newBill.amountInFen)
                    assertEquals(LocalDate.of(2026, 2, 1), newBill.occurredAt)
                    assertEquals("升级后记账", newBill.note)
                    assertNull(reopened.transactionDao().getOne(2, billId))
                    assertEquals(listOf("升级后记账"), transactions.observeMemoHistory(1, 8).first())
                    val budget = RoomBudgetRepository(reopened)
                    assertEquals(91_000L, budget.observeMonthlyBudget(1, YearMonth.of(2026, 2)).first())
                    val assets = RoomAssetRepository(reopened, reopened.assetDao(), reopened.assetSnapshotDao())
                    val cash = assets.observeAssets(1).first().single { it.id == cashId }
                    assertEquals(AccountType.CASH, cash.accountType)
                    assertEquals(700L, cash.balanceInFen)
                    val currentSnapshot = assets.observeAssetHistory(1).first().last()
                    assertEquals(if (sourceVersion >= 3) 1_200L else 700L, currentSnapshot.totalAssetsInFen)
                    assertEquals(if (sourceVersion >= 3) 130L else 0L, currentSnapshot.totalLiabilitiesInFen)
                    assertTrue(reopened.csvImportDao().hasBatch(1, "migration-test-batch"))
                    assertFalse(reopened.csvImportDao().hasBatch(2, "migration-test-batch"))
                } finally {
                    reopened.close()
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
    }

    private fun seedLegacyRows(db: SupportSQLiteDatabase, version: Int) {
        db.execSQL("INSERT INTO ledgers VALUES (1,'日常','主要账本',4294967295,'CNY',1,1),(2,'旅行','日元账本',0,'JPY',0,2)")
        db.execSQL("INSERT INTO categories VALUES (7,1,'旧类别','EXPENSE','other',5,1,0),(8,NULL,'工资','INCOME','other',1,0,1)")
        db.execSQL("""INSERT INTO transactions VALUES
            (20,1,7,'EXPENSE',123456789012345,'第一行'||char(10)||'第二行','2025-12-31',10,11),
            (30,2,8,'INCOME',9900,'旅行收入','2026-01-01',12,13)""")
        db.execSQL("INSERT INTO memo_history VALUES (9,1,7,'旧备注',11),(10,2,8,'旅行收入',13)")
        if (version >= 2) {
            db.execSQL("INSERT INTO budgets (id, ledgerId, month, amountInFen) VALUES ('1-2026-01',1,'2026-01',90000)")
        }
        if (version >= 3) {
            db.execSQL("""INSERT INTO assets VALUES
                (41,1,'钱包','ASSET',500,1000),(42,1,'欠款','LIABILITY',100,1000),
                (43,1,'另一笔欠款','LIABILITY',30,2000),(44,2,'旅行金','ASSET',90000,1500)""")
        }
        if (version >= 4) {
            db.execSQL("INSERT INTO budgets VALUES ('1-2026-01-category-7',1,'2026-01',7,24000)")
        }
        if (version == 5) {
            db.execSQL("INSERT INTO asset_snapshots VALUES (51,1,900,25,5),(52,2,950,100,0)")
        }
    }

    private fun verifyBackfills(db: SupportSQLiteDatabase, sourceVersion: Int) {
        val budgetCategories = rows(db, "SELECT categoryId FROM budgets ORDER BY id")
        val expectedBudgetCategories = when (sourceVersion) {
            1 -> emptyList()
            2, 3 -> listOf(listOf(null))
            else -> listOf(listOf(null), listOf("7"))
        }
        assertEquals(expectedBudgetCategories, budgetCategories)

        val accountTypes = rows(db, "SELECT id, accountType FROM assets ORDER BY id")
        val expectedAccountTypes = if (sourceVersion < 3) emptyList() else listOf(
            listOf("41", "CUSTOM"), listOf("42", "DEBT"), listOf("43", "DEBT"), listOf("44", "CUSTOM")
        )
        assertEquals(expectedAccountTypes, accountTypes)

        val history = rows(db, """SELECT ledgerId, capturedAt, totalAssetsInFen, totalLiabilitiesInFen
            FROM asset_snapshots ORDER BY ledgerId, capturedAt""")
        val expectedHistory = when (sourceVersion) {
            3, 4 -> listOf(listOf("1", "1000", "500", "100"), listOf("1", "2000", "500", "130"),
                listOf("2", "1500", "90000", "0"))
            5 -> listOf(listOf("1", "900", "25", "5"), listOf("2", "950", "100", "0"))
            else -> emptyList()
        }
        assertEquals(expectedHistory, history)
        assertTrue(rows(db, "SELECT * FROM csv_import_batches").isEmpty())
    }

    private fun tablesForVersion(version: Int): Set<String> = buildSet {
        addAll(listOf("ledgers", "categories", "transactions", "memo_history"))
        if (version >= 2) add("budgets")
        if (version >= 3) add("assets")
        if (version >= 5) add("asset_snapshots")
        if (version >= 8) add("csv_import_batches")
    }

    private fun userTables(db: SupportSQLiteDatabase): Set<String> = rows(db, """SELECT name FROM sqlite_master
        WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata', 'room_master_table')""")
        .map { it.single()!! }.toSet()

    private fun rows(db: SupportSQLiteDatabase, sql: String): List<List<String?>> =
        db.query(sql).use { it.readRows() }

    private fun Cursor.readRows(): List<List<String?>> = buildList {
        while (moveToNext()) add(List(columnCount) { getString(it) })
    }

    private data class TableContents(val columns: List<String>, val rows: List<List<String?>>)
}
