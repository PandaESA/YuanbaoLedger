package com.yuanbao.ledger

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetEntity
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.BudgetEntity
import com.yuanbao.ledger.data.local.TransactionEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomAssetRepository
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.LEDGER_CURRENCIES
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.TransactionInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth

class LedgerCurrencyDataTest {
    @Test fun everyCurrencyPersistsWithItsAndroidPrecision() = runBlocking {
        withDatabase { db ->
            val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
            val transactions = RoomTransactionRepository(db, db.transactionDao())
            ledgers.ensureDefaultLedger()
            val day = LocalDate.of(2026, 11, 1)
            val whole = setOf("JPY", "KRW", "VND")
            LEDGER_CURRENCIES.values.forEach { currency ->
                val ledger = ledgers.createLedger(LedgerInput(currency.displayName, currencyCode = currency.code))
                val category = db.categoryDao().getForLedger(ledger, TransactionType.EXPENSE).first()
                val amount = if (currency.code in whole) 12300L else 12345L
                val input = TransactionInput(ledger, category.id, category.type, amount, "", day)
                assertEquals(if (currency.code in whole) 0 else 2, currency.fractionDigits)
                assertEquals(currency.code, db.ledgerDao().getCurrencyCode(ledger))
                transactions.addTransaction(input)
                assertEquals(amount, transactions.getAllTransactions(ledger).single().amountInFen)
                if (currency.code in whole) rejects(currency.precisionHint) { transactions.addTransaction(input.copy(amountInFen = 12345L)) }
            }
        }
    }

    @Test fun retainsLegacyYenAmountsAndRejectsNewFractionsInBudgetsAndAssets() = runBlocking {
        withDatabase { db ->
            val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
            val transactions = RoomTransactionRepository(db, db.transactionDao())
            val budgets = RoomBudgetRepository(db)
            val assets = RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao())
            ledgers.ensureDefaultLedger()
            val ledger = ledgers.createLedger(LedgerInput("旧日元账本", currencyCode = "JPY"))
            val category = db.categoryDao().getForLedger(ledger, TransactionType.EXPENSE).first()
            val month = YearMonth.of(2026, 11)
            val legacy = 12345L
            val day = month.atDay(1)
            val bill = db.transactionDao().insert(TransactionEntity(ledgerId = ledger, categoryId = category.id,
                type = category.type, amountInFen = legacy, note = "旧备注", occurredAt = day))
            val asset = db.assetDao().insert(AssetEntity(ledgerId = ledger, name = "旧账户", kind = AssetKind.ASSET, balanceInFen = legacy))
            db.budgetDao().upsert(BudgetEntity("$ledger-$month", ledger, month.toString(), amountInFen = legacy))

            val edit = TransactionInput(ledger, category.id, category.type, legacy, "更新备注", day)
            transactions.updateTransaction(bill, edit)
            assets.updateAsset(ledger, asset, "新账户名称", AssetKind.ASSET, legacy)
            budgets.setMonthlyBudget(ledger, month, legacy)
            val error = "日元金额须为整数"
            rejects(error) { transactions.updateTransaction(bill, edit.copy(amountInFen = legacy + 1)) }
            rejects(error) { assets.updateAsset(ledger, asset, "小数余额", AssetKind.ASSET, legacy + 1) }
            rejects(error) { assets.addAsset(ledger, "新增小数余额", AssetKind.ASSET, legacy) }
            rejects(error) { budgets.setMonthlyBudget(ledger, month, legacy + 1) }
            rejects(error) { budgets.setAnnualBudget(ledger, Year.of(month.year), legacy) }
            rejects(error) { budgets.setCategoryBudget(ledger, month, category.id, legacy) }
            rejects(error) { budgets.setAnnualCategoryBudget(ledger, Year.of(month.year), category.id, legacy) }

            val updated = transactions.getAllTransactions(ledger).single()
            assertEquals(legacy, updated.amountInFen)
            assertEquals("更新备注", updated.note)
            assertEquals(legacy, assets.observeAssets(ledger).first().single().balanceInFen)
            assertEquals(legacy, budgets.observeMonthlyBudget(ledger, month).first())
            budgets.setMonthlyBudget(ledger, month, 12500L)
            assets.updateAsset(ledger, asset, "新账户名称", AssetKind.ASSET, 12600L)
            assertEquals(12500L, budgets.observeMonthlyBudget(ledger, month).first())
            assertEquals(listOf(legacy, 12600L), assets.observeAssetHistory(ledger).first().map { it.totalAssetsInFen })
        }
    }

    private inline fun withDatabase(action: (AppDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            action(db)
        } finally {
            db.close()
        }
    }

    private suspend fun rejects(message: String, operation: suspend () -> Unit) {
        assertEquals(message, runCatching { operation() }.exceptionOrNull()?.message)
    }
}
