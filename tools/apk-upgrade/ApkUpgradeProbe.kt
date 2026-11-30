package com.yuanbao.ledger

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.CsvCategoryChoice
import com.yuanbao.ledger.data.repository.CsvImportRepository
import com.yuanbao.ledger.data.repository.CsvImportTarget
import com.yuanbao.ledger.data.repository.RoomAssetRepository
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.data.repository.RoomCategoryRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.data.repository.SharedPreferencesSettingsRepository
import com.yuanbao.ledger.domain.CsvCategory
import com.yuanbao.ledger.domain.CsvImportException
import com.yuanbao.ledger.domain.LedgerInput
import com.yuanbao.ledger.domain.ParsedBillCsv
import com.yuanbao.ledger.domain.TransactionInput
import com.yuanbao.ledger.domain.readTransactionCsv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth

// Copy into androidTest only in the two disposable build directories.
@RunWith(AndroidJUnit4::class)
class ApkUpgradeProbe {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun seedOldInstall() = withAppDatabase { app ->
        assertTrue(app.ledgers.observeLedgers().first().isEmpty())
        app.ledgers.ensureDefaultLedger()
        val travel = requireNotNull(app.ledgers.observeSelectedLedger().first()).id
        app.ledgers.updateLedger(travel, LedgerInput("覆盖验收外币账", "保留日元金额", 0xFF607D8BL, "JPY"))
        val selected = app.ledgers.createLedger(LedgerInput(LEDGER, "多账本覆盖安装", THEME, "CNY"))
        assertTrue(app.ledgers.selectLedger(selected))

        val expense = app.categories.addCategory(selected, TransactionType.EXPENSE, "验收支出", "other")
        val income = app.categories.addCategory(selected, TransactionType.INCOME, "停用收入类别", "other")
        val travelExpense = app.categories.addCategory(travel, TransactionType.EXPENSE, "外币支出", "other")
        val today = LocalDate.now()
        app.transactions.addTransaction(TransactionInput(selected, expense, TransactionType.EXPENSE, 12_345, OLD_NOTE, today))
        app.transactions.addTransaction(TransactionInput(selected, income, TransactionType.INCOME, 4_500_000,
            "跨年收入", LocalDate.of(2025, 12, 30)))
        app.transactions.addTransaction(TransactionInput(travel, travelExpense, TransactionType.EXPENSE, 987_600,
            "日元账单", LocalDate.of(2025, 12, 31)))
        app.categories.setCategoryEnabled(selected, TransactionType.INCOME, income, false)

        app.budgets.setMonthlyBudget(selected, YearMonth.from(today), 500_000)
        app.budgets.setCategoryBudget(selected, YearMonth.from(today), expense, 75_000)
        app.assets.addAsset(selected, "验收储蓄卡", AssetKind.ASSET, 23_456_789, AccountType.SAVINGS_CARD)
        app.assets.addAsset(selected, "验收信用卡", AssetKind.LIABILITY, 32_100, AccountType.CREDIT_CARD)
        app.assets.addAsset(travel, "旅费现金", AssetKind.ASSET, 200_000, AccountType.CASH)

        app.settings.setThemeColor(THEME)
        app.settings.setDefaultTransactionType(TransactionType.INCOME)
        app.importBills(app.selectedTarget(), oldCsv(), 2)
    }

    @Test fun rejectsPreviouslyImportedFile() = withAppDatabase { app ->
        val target = app.selectedTarget()
        assertEquals(LEDGER, target.ledger.name)
        assertEquals(THEME, app.settings.themeColor())
        assertEquals(TransactionType.INCOME, app.settings.defaultTransactionType())
        val file = oldCsv()
        val choices = app.choices(target, file)
        val review = app.importer.review(target, file, choices)
        assertTrue(review.alreadyImported)
        val error = runCatching {
            app.importer.commit(target, file, choices, review, skipDuplicates = false)
        }.exceptionOrNull()
        assertTrue(error is CsvImportException)
        assertEquals("此文件已导入该账本", error?.message)

        val travel = app.ledgers.observeLedgers().first().single { it.currencyCode == "JPY" }
        assertEquals(987_600L, app.transactions.getAllTransactions(travel.id).single().amountInFen)
        assertFalse(app.db.csvImportDao().hasBatch(travel.id, file.fingerprint))
    }

    @Test fun writesOnUpdatedInstall() = withAppDatabase { app ->
        val target = app.selectedTarget()
        assertEquals(LEDGER, target.ledger.name)
        val id = target.ledger.id
        val expense = app.categories.observeCategories(id, TransactionType.EXPENSE).first().single { it.name == "验收支出" }
        app.transactions.addTransaction(TransactionInput(id, expense.id, TransactionType.EXPENSE, 987, NEW_NOTE, LocalDate.now()))
        app.budgets.setMonthlyBudget(id, NEW_BUDGET_MONTH, 91_000)
        app.assets.addAsset(id, "升级后现金", AssetKind.ASSET, 700, AccountType.CASH)
        app.importBills(target, newCsv(), 1)
    }

    @Test fun readsNewWritesAfterReopen() = withAppDatabase { app ->
        val target = app.selectedTarget()
        assertEquals(LEDGER, target.ledger.name)
        val id = target.ledger.id
        val bills = app.transactions.getAllTransactions(id)
        val newBill = bills.single { it.note == NEW_NOTE }
        assertEquals(987L, newBill.amountInFen)
        assertEquals(12_345L, bills.single { it.note == OLD_NOTE }.amountInFen)
        assertEquals(333L, bills.single { it.note == "升级后导入" }.amountInFen)
        assertTrue(NEW_NOTE in app.transactions.observeMemoHistory(id, newBill.categoryId).first())
        assertEquals(91_000L, app.budgets.observeMonthlyBudget(id, NEW_BUDGET_MONTH).first())
        val account = app.assets.observeAssets(id).first().single { it.name == "升级后现金" }
        assertEquals(AccountType.CASH, account.accountType)
        assertEquals(700L, account.balanceInFen)
        val latest = app.assets.observeAssetHistory(id).first().last()
        assertEquals(23_457_489L, latest.totalAssetsInFen)
        assertEquals(32_100L, latest.totalLiabilitiesInFen)
        for (file in listOf(oldCsv(), newCsv())) {
            assertTrue(app.importer.review(target, file, app.choices(target, file)).alreadyImported)
        }
    }

    private fun withAppDatabase(action: suspend (App) -> Unit) = runBlocking(Dispatchers.IO) {
        val db = AppDatabase.builder(context, "yuanbao-ledger.db").build()
        try {
            assertEquals(8, db.openHelper.writableDatabase.version)
            action(App(db, SharedPreferencesSettingsRepository(context)))
        } finally {
            db.close()
        }
    }

    private class App(val db: AppDatabase, val settings: SharedPreferencesSettingsRepository) {
        val ledgers = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
        val categories = RoomCategoryRepository(db, db.categoryDao())
        val transactions = RoomTransactionRepository(db, db.transactionDao())
        val budgets = RoomBudgetRepository(db)
        val assets = RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao())
        val importer = CsvImportRepository(db, ledgers, categories)

        suspend fun selectedTarget() = CsvImportTarget.Existing(requireNotNull(ledgers.observeSelectedLedger().first()))

        suspend fun choices(target: CsvImportTarget.Existing, file: ParsedBillCsv): Map<CsvCategory, CsvCategoryChoice> {
            val existing = importer.targetCategories(target)
            return file.bills.map { it.category }.distinct().associateWith { category ->
                existing.singleOrNull { it.key == category && it.isEnabled }?.let { CsvCategoryChoice.Existing(it.id) }
                    ?: CsvCategoryChoice.Create
            }
        }

        suspend fun importBills(target: CsvImportTarget.Existing, file: ParsedBillCsv, expected: Int) {
            val choices = choices(target, file)
            val review = importer.review(target, file, choices)
            assertFalse(review.alreadyImported)
            assertEquals(expected, importer.commit(target, file, choices, review, skipDuplicates = false).totals.count)
        }
    }

    private fun oldCsv() = readTransactionCsv("""
        日期,类型,类别,金额,备注
        2025-12-31,支出,餐饮,12.34,旧版导入记录
        2026-01-01,支出,验收导入类别,56.78,"旧版备注, ""报销""
        第二行"
    """.trimIndent().byteInputStream())

    private fun newCsv() = readTransactionCsv("""
        日期,类型,类别,金额,备注
        2026-01-02,支出,餐饮,3.33,升级后导入
    """.trimIndent().byteInputStream())

    private companion object {
        const val LEDGER = "覆盖安装验收"
        const val OLD_NOTE = "覆盖安装保留账单"
        const val NEW_NOTE = "覆盖后新增账单"
        const val THEME = 0xFFF4C2C2L
        val NEW_BUDGET_MONTH: YearMonth = YearMonth.of(2032, 2)
    }
}
