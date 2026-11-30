package com.yuanbao.ledger

import android.database.sqlite.SQLiteConstraintException
import android.os.Build
import android.util.Log
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.ALL_TRANSACTIONS_SQL
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.TRANSACTIONS_IN_RANGE_SQL
import com.yuanbao.ledger.data.local.TRANSACTION_LEDGER_DATE_INDEX
import com.yuanbao.ledger.data.local.YEAR_SUMMARIES_SQL
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

class TransactionIndexMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val databaseNames = mutableListOf<String>()

    @get:Rule val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @After fun cleanUp() {
        databaseNames.forEach { context.deleteDatabase(it) }
    }

    @Test fun exportedSchemaMatchesFreshInstallAndKeepsAllBusinessRows() {
        val legacyName = databaseName()
        val before = helper.createDatabase(legacyName, 6).use { old ->
            seed(old)
            assertFalse(indexDefinitions(old).containsKey(TRANSACTION_LEDGER_DATE_INDEX))
            snapshot(old)
        }
        helper.runMigrationsAndValidate(legacyName, 7, true, AppDatabase.MIGRATION_6_7).use { migrated ->
            assertEquals(before, snapshot(migrated))
            assertIntegrity(migrated)
            val fresh = AppDatabase.builder(context, databaseName()).build()
            try {
                val freshSqlite = fresh.openHelper.writableDatabase
                assertTrue(freshSqlite.version >= 7)
                assertEquals(indexDefinitions(migrated), indexDefinitions(freshSqlite))
                assertEquals(listOf("ledgerId:ASC", "occurredAt:DESC", "createdAt:DESC"),
                    indexDefinitions(freshSqlite).getValue(TRANSACTION_LEDGER_DATE_INDEX))
                assertEquals(setOf("index_transactions_ledgerId", "index_transactions_categoryId",
                    "index_transactions_occurredAt", TRANSACTION_LEDGER_DATE_INDEX), indexDefinitions(freshSqlite).keys)
            } finally { fresh.close() }
        }
    }

    @Test fun productionOpenerMigratesV6AndKeepsTieOrderAndLedgerBoundaries() = runBlocking(Dispatchers.IO) {
        val legacyName = databaseName()
        val previousOrder = helper.createDatabase(legacyName, 6).use { old ->
            seed(old)
            strings(old, "SELECT id FROM transactions WHERE ledgerId=1 ORDER BY occurredAt DESC, createdAt DESC")
                .map(String::toLong)
        }
        val db = AppDatabase.builder(context, legacyName).build()
        try {
            val sqlite = db.openHelper.writableDatabase
            assertTrue(sqlite.version >= 7)
            assertEquals(listOf(30L, 10L, 20L, 1L), previousOrder)
            val repo = RoomTransactionRepository(db, db.transactionDao())
            assertEquals(previousOrder, repo.getAllTransactions(1).map { it.id })
            val day = LocalDate.of(2026, 1, 1)
            assertEquals(listOf(30L, 10L, 20L), repo.observeTransactions(1, day, day).first().map { it.id })
            assertEquals(listOf(40L), repo.getAllTransactions(2).map { it.id })
            assertNull(db.transactionDao().getOne(2, 20))
            assertEquals(0, db.transactionDao().delete(2, 20))
            assertEquals(listOf(2026, 2025), repo.observeYearSummaries(1).first().map { it.year })
            assertEquals(listOf(3L, 1L), repo.observeDayCounts(1, day).first().map { it.transactionCount })
            assertThrows(SQLiteConstraintException::class.java) {
                sqlite.execSQL("INSERT INTO transactions VALUES (99, 99, 8, 'EXPENSE', 1, '', '2026-01-01', 0, 0)")
            }
            assertThrows(SQLiteConstraintException::class.java) { sqlite.execSQL("DELETE FROM categories WHERE id=7") }
            sqlite.execSQL("DELETE FROM ledgers WHERE id=2")
            assertTrue(repo.getAllTransactions(2).isEmpty())
            assertEquals(previousOrder, repo.getAllTransactions(1).map { it.id })
            assertIntegrity(sqlite)
        } finally { db.close() }
    }

    @Test fun realDaoQueriesUseTheExpectedIndexesAfterUpgrade() {
        val legacyName = databaseName()
        helper.createDatabase(legacyName, 6).use(::seed)
        val db = AppDatabase.builder(context, legacyName).build()
        try {
            val sqlite = db.openHelper.readableDatabase
            val version = strings(sqlite, "SELECT sqlite_version()").single()
            val all = queryPlan(sqlite, ALL_TRANSACTIONS_SQL, 1L)
            val range = queryPlan(sqlite, TRANSACTIONS_IN_RANGE_SQL, 1L, "2026-01-01", "2026-01-31")
            val years = queryPlan(sqlite, YEAR_SUMMARIES_SQL, 1L)
            Log.i("LedgerIndexV7", "API ${Build.VERSION.SDK_INT}, SQLite $version; all=$all; range=$range; years=$years")
            for (detail in listOf(all, range)) {
                assertTrue(detail, detail.contains(TRANSACTION_LEDGER_DATE_INDEX))
                assertFalse(detail, detail.contains("TEMP B-TREE", ignoreCase = true))
            }
            assertTrue(years, Regex("\\bindex_transactions_ledgerId\\b").containsMatchIn(years))
        } finally { db.close() }
    }

    private fun databaseName() = "index-v7-${UUID.randomUUID()}.db".also { databaseNames += it }

    private fun seed(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT INTO ledgers VALUES (1,'个人','主账本',4294967295,'CNY',1,1),(2,'旅行','',0,'JPY',0,2)")
        db.execSQL("INSERT INTO categories VALUES (7,1,'停用餐饮','EXPENSE','other',2,1,0),(8,NULL,'工资','INCOME','other',1,0,1)")
        db.execSQL("""INSERT INTO transactions VALUES
            (20,1,7,'EXPENSE',123456789012345,'多行'||char(10)||'备注','2026-01-01',10,11),
            (10,1,7,'EXPENSE',450,'同一时间','2026-01-01',10,12),
            (30,1,8,'INCOME',500,'同日更晚','2026-01-01',12,12),
            (1,1,7,'EXPENSE',300,'跨年','2025-12-31',15,15),
            (40,2,8,'INCOME',9999,'另一个账本','2026-01-01',10,10)""")
        db.execSQL("INSERT INTO memo_history VALUES (1,1,7,'旧备注',15)")
        db.execSQL("INSERT INTO budgets VALUES ('monthly',1,'2026-01',7,90000)")
        db.execSQL("INSERT INTO assets VALUES (1,1,'信用卡','LIABILITY',430,13,'CREDIT_CARD')")
        db.execSQL("INSERT INTO asset_snapshots VALUES (1,1,13,900,430)")
    }

    private fun snapshot(db: SupportSQLiteDatabase): Map<String, List<List<String?>>> =
        listOf("ledgers", "categories", "transactions", "memo_history", "budgets", "assets", "asset_snapshots", "sqlite_sequence")
            .associateWith { table ->
                val order = if (table == "sqlite_sequence") "name" else "id"
                db.query("SELECT * FROM $table ORDER BY $order").use { cursor ->
                    buildList { while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it) }) }
                }
            }

    private fun indexDefinitions(db: SupportSQLiteDatabase): Map<String, List<String>> = db.query("PRAGMA index_list('transactions')").use { indexes ->
        buildMap {
            while (indexes.moveToNext()) {
                val name = indexes.getString(indexes.getColumnIndexOrThrow("name"))
                db.query("PRAGMA index_xinfo('$name')").use { columns ->
                    val key = columns.getColumnIndexOrThrow("key")
                    val column = columns.getColumnIndexOrThrow("name")
                    val desc = columns.getColumnIndexOrThrow("desc")
                    put(name, buildList {
                        while (columns.moveToNext()) if (columns.getInt(key) == 1) {
                            add("${columns.getString(column)}:${if (columns.getInt(desc) == 1) "DESC" else "ASC"}")
                        }
                    })
                }
            }
        }
    }

    private fun queryPlan(db: SupportSQLiteDatabase, sql: String, vararg bindings: Any): String =
        db.query("EXPLAIN QUERY PLAN $sql", bindings).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(3)) }.joinToString(" | ")
        }

    private fun strings(db: SupportSQLiteDatabase, sql: String): List<String> = db.query(sql).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    private fun assertIntegrity(db: SupportSQLiteDatabase) {
        assertEquals(listOf("ok"), strings(db, "PRAGMA integrity_check"))
        db.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
    }
}
