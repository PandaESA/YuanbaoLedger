package com.yuanbao.ledger

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.CsvImportBatch
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomAssetRepository
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.data.repository.RoomCategoryRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.TransactionInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth

class LedgerManagementDataTest {
    @Test fun updatesDetailsInPlaceAndProtectsCurrencyOnceAmountsExist() = runBlocking {
        withDatabase { db, ledgers ->
            val id = checkNotNull(db.ledgerDao().getSelected()).id
            val original = checkNotNull(db.csvImportDao().ledger(id))
            val input = LedgerInput(" 旅行 ", " 备注 ", 0xFF2196F3, "HKD")
            assertFalse(ledgers.observeHasAmounts(id).first())
            ledgers.updateLedger(id, input)
            assertEquals(original.copy(name = "旅行", note = "备注", coverColor = input.coverColor, currencyCode = "HKD"),
                db.ledgerDao().getSelected())

            val bills = RoomTransactionRepository(db, db.transactionDao())
            val category = db.categoryDao().getForLedger(id, TransactionType.EXPENSE).first()
            bills.addTransaction(TransactionInput(id, category.id, category.type, 1234, "午餐", month.atDay(1)))
            assertTrue(ledgers.observeHasAmounts(id).first())
            assertEquals("已有金额记录，币种不可修改", runCatching {
                ledgers.updateLedger(id, input.copy(name = "不应保存", currencyCode = "JPY"))
            }.exceptionOrNull()?.message)
            assertEquals("旅行", db.ledgerDao().getSelected()?.name)
            ledgers.updateLedger(id, input.copy(name = "香港旅行"))
            assertEquals("香港旅行", db.ledgerDao().getSelected()?.name)
            assertEquals("HKD", db.ledgerDao().getSelected()?.currencyCode)
            assertEquals(1234L, bills.getAllTransactions(id).single().amountInFen)
        }
    }

    @Test fun deletingActiveLedgerClearsOnlyItsDataAndSelectsAReplacement() = runBlocking {
        withDatabase { db, ledgers ->
            val first = checkNotNull(db.ledgerDao().getSelected()).id
            val target = ledgers.createLedger(LedgerInput("待删除"))
            val spare = ledgers.createLedger(LedgerInput("保留"))
            ledgers.selectLedger(target)
            val categories = RoomCategoryRepository(db, db.categoryDao())
            val bills = RoomTransactionRepository(db, db.transactionDao())
            val budgets = RoomBudgetRepository(db)
            val assets = RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao())
            val category = categories.addCategory(target, TransactionType.EXPENSE, "自定义类别", "餐")
            val global = db.categoryDao().getForLedger(first, TransactionType.EXPENSE).first().id
            bills.addTransaction(TransactionInput(target, category, TransactionType.EXPENSE, 1234, "待删除备注", month.atDay(1)))
            bills.addTransaction(TransactionInput(first, global, TransactionType.EXPENSE, 5678, "保留备注", month.atDay(1)))
            budgets.setCategoryBudget(target, month, category, 10000)
            assets.addAsset(target, "待删除余额", AssetKind.ASSET, 1230)
            db.csvImportDao().insertBatch(CsvImportBatch(target, "fixture-target"))
            db.csvImportDao().insertBatch(CsvImportBatch(first, "fixture-original"))

            ledgers.deleteLedger(target)
            assertNull(db.csvImportDao().ledger(target))
            assertEquals(first, db.ledgerDao().getSelected()?.id)
            assertTrue(bills.getAllTransactions(target).isEmpty())
            assertTrue(bills.observeMemoHistory(target, category).first().isEmpty())
            assertFalse(categories.observeManagedCategories(target, TransactionType.EXPENSE).first().any { it.id == category })
            assertTrue(budgets.observeCategoryBudgets(target, month).first().isEmpty())
            assertTrue(assets.observeAssets(target).first().isEmpty())
            assertTrue(assets.observeAssetHistory(target).first().isEmpty())
            assertFalse(db.csvImportDao().hasBatch(target, "fixture-target"))
            assertTrue(db.csvImportDao().hasBatch(first, "fixture-original"))
            assertEquals(5678L, bills.getAllTransactions(first).single().amountInFen)
            assertEquals(listOf("保留备注"), bills.observeMemoHistory(first, global).first())
            ledgers.selectLedger(target)
            ledgers.deleteLedger(spare)
            assertEquals(first, db.ledgerDao().getSelected()?.id)

            ledgers.deleteLedger(first)
            val replacement = ledgers.observeLedgers().first().single()
            assertEquals("个人", replacement.name)
            assertEquals("CNY", replacement.currencyCode)
            assertTrue(replacement.isSelected)
            assertTrue(bills.getAllTransactions(replacement.id).isEmpty())
        }
    }

    @Test fun aFailedDeletionRestoresTransactionsAndMemos() = runBlocking {
        withDatabase { db, ledgers ->
            val selected = checkNotNull(db.ledgerDao().getSelected()).id
            val category = db.categoryDao().getForLedger(selected, TransactionType.EXPENSE).first()
            val bills = RoomTransactionRepository(db, db.transactionDao())
            bills.addTransaction(TransactionInput(selected, category.id, category.type, 100, "保留", month.atDay(1)))
            db.openHelper.writableDatabase.execSQL("""
                CREATE TRIGGER reject_ledger_delete BEFORE DELETE ON ledgers
                BEGIN SELECT RAISE(ABORT, 'fixture delete failure'); END
            """.trimIndent())

            assertTrue(runCatching { ledgers.deleteLedger(selected) }.isFailure)
            assertEquals(selected, db.ledgerDao().getSelected()?.id)
            assertEquals(100L, bills.getAllTransactions(selected).single().amountInFen)
            assertEquals(listOf("保留"), bills.observeMemoHistory(selected, category.id).first())
        }
    }

    private val month = YearMonth.of(2026, 11)

    private suspend fun withDatabase(action: suspend (AppDatabase, RoomLedgerRepository) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
            ledgers.ensureDefaultLedger()
            action(db, ledgers)
        } finally {
            db.close()
        }
    }
}
