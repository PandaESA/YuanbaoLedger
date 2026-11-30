package com.yuanbao.ledger

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.*
import com.yuanbao.ledger.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CsvImportDataTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun checksTargetCurrencyBeforeReviewAndWrite() = runBlocking {
        withDatabase { db ->
            val fixture = fixture(db)
            val whole = CsvImportTarget.New("越南盾账本", "VND")
            val decimal = whole.copy(name = "港币账本", currency = "HKD")
            val fractional = csv("2026-11-01,支出,餐饮,12.50,")
            val options = optionsFor(fractional, fixture.importer.targetCategories(whole))
            val review = fixture.importer.review(decimal, fractional, options)
            assertEquals("第 2 行 金额 · 越南盾金额须为整数", runCatching {
                fixture.importer.review(whole, fractional, options)
            }.exceptionOrNull()?.message)
            assertTrue(runCatching { fixture.importer.commit(whole, fractional, options, review, false) }
                .exceptionOrNull() is CsvImportException)
            assertFalse(fixture.ledgers.observeLedgers().first().any { it.currencyCode == "VND" })

            val integer = csv("2026-11-01,支出,餐饮,123.00,")
            val result = fixture.importer.commit(whole, integer, options, fixture.importer.review(whole, integer, options), false)
            assertEquals("VND", db.ledgerDao().getCurrencyCode(result.ledgerId))
            assertEquals(12300L, fixture.transactions.getAllTransactions(result.ledgerId).single().amountInFen)
        }
    }

    @Test fun writesNormalBillsAndKeepsExistingBudgetAssetAndOtherLedgerScoped() = runBlocking {
        withDatabase { db ->
            val fixture = fixture(db)
            val target = fixture.selectedTarget()
            val id = target.ledger.id
            val other = fixture.ledgers.createLedger(LedgerInput("其他 USD 账本", currencyCode = "USD"))
            val budgets = RoomBudgetRepository(db)
            val assets = RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao())
            val month = YearMonth.of(2026, 1)
            val file = csv(
                "2025-12-31,支出,礼金,14.20,上年支出",
                "2026-01-01,收入,礼金,100.01,收入",
                "2026-01-02,支出,工作午餐,32.50,\"午餐, \"\"报销\"\"\n第二行\"",
                "2026-01-03,支出,工作午餐,11.00,便餐"
            )
            val options = fixture.importer.targetCategories(target)
            assertFalse(options.any { it.key.name == "设置" })
            val lunch = file.bills[2].category
            val choices = optionsFor(file, options) + (lunch to CsvCategoryChoice.Create)
            val expenseGift = options.single { it.key == file.bills.first().category }
            budgets.setMonthlyBudget(id, month, 10000)
            assets.addAsset(id, "现金", AssetKind.ASSET, 23456, AccountType.CASH)
            val result = fixture.importer.commit(target, file, choices, fixture.importer.review(target, file, choices), false)
            assertEquals(4, result.totals.count)
            val jan = fixture.transactions.observeTransactions(id, month.atDay(1), month.atEndOfMonth()).first()
            assertEquals(3, jan.size)
            val meals = reportCategoryTotals(jan, TransactionType.EXPENSE).single()
            assertEquals("工作午餐", meals.name)
            assertEquals(4350L, meals.amountInFen)
            assertEquals(listOf(YearBillSummary(2026, 10001, 4350), YearBillSummary(2025, 0, 1420)),
                fixture.transactions.observeYearSummaries(id).first())
            assertEquals(3250L, buildTrendSeries(jan.filter { it.type == TransactionType.EXPENSE }, TrendRange.MONTH, month)[1].amountInFen)
            assertEquals(4L, fixture.transactions.observeDayCounts(id, month.atEndOfMonth()).first().sumOf { it.transactionCount.toLong() })
            assertEquals(10000L, budgets.observeMonthlyBudget(id, month).first())
            budgets.setCategoryBudget(id, month, requireNotNull(meals.categoryId), 5000)
            val categories = fixture.categories.observeCategories(id, TransactionType.EXPENSE).first()
            assertEquals(4350L, calculateCategoryBudgets(budgets.observeCategoryBudgets(id, month).first(), categories, jan).single().spentInFen)
            assertEquals(23456L, assets.observeAssetHistory(id).first().single().totalAssetsInFen)
            val old = fixture.transactions.getAllTransactions(id).single { it.occurredAt.year == 2025 }
            assertEquals(expenseGift.id, old.categoryId)
            val importedNote = "午餐, \"报销\"\n第二行"
            assertTrue(jan.any { it.note == importedNote })
            assertEquals(listOf("便餐", importedNote), fixture.transactions.observeMemoHistory(id, meals.categoryId!!).first())
            assertTrue(fixture.transactions.getAllTransactions(other).isEmpty())
            assertFalse(fixture.categories.observeCategories(other, TransactionType.EXPENSE).first().any { it.name == "工作午餐" })
        }
    }

    @Test fun flagsOnlyExistingMultiplicityAndRejectsExactRepeatPerLedger() = runBlocking {
        withDatabase { db ->
            val fixture = fixture(db)
            val target = fixture.selectedTarget()
            val row = "2026-01-01,支出,餐饮,1,同日同额"
            val file = csv(row, row, "2026-01-01,支出,餐饮,1,另一个备注")
            val choices = optionsFor(file, fixture.importer.targetCategories(target))
            val category = (choices.getValue(file.bills.first().category) as CsvCategoryChoice.Existing).id
            db.transactionDao().insert(TransactionEntity(ledgerId = target.ledger.id, categoryId = category,
                type = TransactionType.EXPENSE, amountInFen = 100, note = "同日同额", occurredAt = LocalDate.of(2026, 1, 1)))
            val review = fixture.importer.review(target, file, choices)
            assertEquals(listOf(2), review.duplicateLines)
            val result = fixture.importer.commit(target, file, choices, review, true)
            assertEquals(1, result.skipped)
            assertEquals(2, result.totals.count)
            assertEquals(3, fixture.transactions.getAllTransactions(target.ledger.id).size)
            assertTrue(fixture.importer.review(target, file, choices).alreadyImported)
            expect<CsvImportException> { fixture.importer.commit(target, file, choices, review, false) }

            val new = CsvImportTarget.New("新账本", "USD")
            val imported = fixture.importer.commit(new, file, choices, fixture.importer.review(new, file, choices), false)
            assertEquals("USD", db.csvImportDao().ledger(imported.ledgerId)?.currencyCode)
            assertEquals(3, fixture.transactions.getAllTransactions(imported.ledgerId).size)
        }
    }

    @Test fun requiresReviewAgainWhenCategoryOrDuplicatesChange() = runBlocking {
        withDatabase { db ->
            val fixture = fixture(db)
            val target = fixture.selectedTarget()
            val file = csv("2026-01-01,支出,餐饮,1,")
            val category = fixture.importer.targetCategories(target).single { it.key == file.bills.single().category }
            val choices = mapOf(category.key to CsvCategoryChoice.Existing(category.id))
            val initial = fixture.importer.review(target, file, choices)
            val id = target.ledger.id
            db.transactionDao().insert(TransactionEntity(ledgerId = id, categoryId = category.id, type = category.key.type,
                amountInFen = 100, occurredAt = LocalDate.of(2026, 1, 1)))
            expect<CsvReviewChanged> { fixture.importer.commit(target, file, choices, initial, false) }
            val reviewed = fixture.importer.review(target, file, choices)
            fixture.categories.setCategoryEnabled(id, category.key.type, category.id, false)
            expect<CsvReviewChanged> { fixture.importer.commit(target, file, choices, reviewed, false) }
            assertEquals(1, fixture.transactions.getAllTransactions(id).size)
            assertFalse(db.csvImportDao().hasBatch(id, file.fingerprint))
        }
    }

    @Test fun failedWriteRollsBackNewLedgerCategoryBillsAndReceipt() = runBlocking {
        withDatabase { db ->
            val fixture = fixture(db)
            val file = csv("2026-01-01,支出,外部类别,1,首笔", "2026-01-02,支出,外部类别,3,写入失败")
            val choices = mapOf(file.bills.first().category to CsvCategoryChoice.Create)
            val target = CsvImportTarget.New("待迁移账本")
            val sqlite = db.openHelper.writableDatabase
            sqlite.execSQL("""CREATE TRIGGER fail_second_import BEFORE INSERT ON transactions
                WHEN NEW.note = '写入失败' BEGIN SELECT RAISE(ABORT, 'fixture'); END""")
            expect<SQLiteConstraintException> { fixture.importer.commit(target, file, choices, CsvImportReview(), false) }
            assertEquals(listOf("个人"), fixture.ledgers.observeLedgers().first().map { it.name })
            for (table in listOf("transactions", "csv_import_batches", "memo_history")) {
                sqlite.query("SELECT count(*) FROM $table").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            }
            sqlite.query("SELECT count(*) FROM categories WHERE name = '外部类别'").use {
                assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
            }
            sqlite.execSQL("DROP TRIGGER fail_second_import")
            assertEquals(2, fixture.importer.commit(target, file, choices, CsvImportReview(), false).totals.count)
        }
    }

    @Test fun rejectsOverflowInAffectedYearAndCrossYearWeek() = runBlocking {
        withDatabase { db ->
            val fixture = fixture(db)
            val target = fixture.selectedTarget()
            val id = target.ledger.id
            val file = csv("2026-01-01,支出,餐饮,0.01,")
            val choices = optionsFor(file, fixture.importer.targetCategories(target))
            val category = (choices.getValue(file.bills.first().category) as CsvCategoryChoice.Existing).id
            for (date in listOf(LocalDate.of(2026, 5, 1), LocalDate.of(2025, 12, 31))) {
                val bill = db.transactionDao().insert(TransactionEntity(ledgerId = id, categoryId = category,
                    type = TransactionType.EXPENSE, amountInFen = Long.MAX_VALUE, occurredAt = date))
                expect<CsvImportException> { fixture.importer.commit(target, file, choices, CsvImportReview(), false) }
                assertFalse(db.csvImportDao().hasBatch(id, file.fingerprint))
                db.transactionDao().delete(id, bill)
            }
            assertEquals(1, fixture.importer.commit(target, file, choices, CsvImportReview(), false).totals.count)
        }
    }

    @Test fun migratesV6AndV7AndPreservesExistingBills() {
        for (version in listOf(6, 7)) {
            val name = "csv-import-migration-$version"
            helper.createDatabase(name, version).use { db ->
                db.execSQL("INSERT INTO ledgers VALUES (1, '旧账本', '', 1, 'CNY', 1, 0)")
                db.execSQL("INSERT INTO categories VALUES (1, NULL, '餐饮', 'EXPENSE', '餐', 1, 0, 1)")
                db.execSQL("""INSERT INTO transactions (id, ledgerId, categoryId, type, amountInFen, note, occurredAt, createdAt, updatedAt)
                    VALUES (1, 1, 1, 'EXPENSE', 1234, '原始记录', '2025-12-31', 0, 0)""")
            }
            helper.runMigrationsAndValidate(name, 8, true, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8).use { db ->
                db.query("SELECT note, amountInFen FROM transactions").use {
                    assertTrue(it.moveToFirst()); assertEquals("原始记录", it.getString(0)); assertEquals(1234L, it.getLong(1))
                }
                db.execSQL("INSERT INTO csv_import_batches VALUES (1, 'hash')")
                assertThrows(SQLiteConstraintException::class.java) { db.execSQL("INSERT INTO csv_import_batches VALUES (1, 'hash')") }
            }
        }
    }

    private data class Fixture(val ledgers: RoomLedgerRepository, val categories: RoomCategoryRepository,
        val transactions: RoomTransactionRepository, val importer: CsvImportRepository) {
        suspend fun selectedTarget() = CsvImportTarget.Existing(ledgers.observeSelectedLedger().first()!!)
    }

    private inline fun withDatabase(action: (AppDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try { action(db) } finally { db.close() }
    }

    private suspend fun fixture(db: AppDatabase): Fixture {
        val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao()).also { it.ensureDefaultLedger() }
        val categories = RoomCategoryRepository(db, db.categoryDao())
        return Fixture(ledgers, categories, RoomTransactionRepository(db, db.transactionDao()), CsvImportRepository(db, ledgers, categories))
    }

    private fun csv(vararg rows: String) = readTransactionCsv((TRANSACTION_CSV_HEADER + "\n" + rows.joinToString("\n")).byteInputStream())

    private fun optionsFor(file: ParsedBillCsv, options: List<CsvDestinationCategory>): Map<CsvCategory, CsvCategoryChoice> =
        file.bills.mapNotNull { bill -> options.singleOrNull { it.key == bill.category }
            ?.let { bill.category to CsvCategoryChoice.Existing(it.id) } }.toMap()

    private suspend inline fun <reified T : Throwable> expect(crossinline action: suspend () -> Unit) {
        try { action() } catch (error: Throwable) {
            if (error is T) return
            throw error
        }
        fail("Expected ${T::class.java.simpleName}")
    }
}
