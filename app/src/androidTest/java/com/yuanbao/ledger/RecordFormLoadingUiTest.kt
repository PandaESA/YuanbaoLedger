package com.yuanbao.ledger

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.*
import com.yuanbao.ledger.domain.*
import com.yuanbao.ledger.ui.LedgerViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class RecordFormLoadingUiTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var db: AppDatabase
    private val store = ViewModelStore()

    @After fun cleanup() {
        rule.runOnIdle { store.clear() }
        if (::db.isInitialized) db.close()
    }

    @Test fun lateLedgerLoadsCategoriesAndExistingDraftKeepsItsLedger() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        val ledgerRepository = RoomLedgerRepository(db, db.ledgerDao(), db.categoryDao())
        val firstLedger = runBlocking {
            ledgerRepository.ensureDefaultLedger()
            ledgerRepository.observeSelectedLedger().first()!!
        }
        val secondId = runBlocking { db.ledgerDao().insert(LedgerEntity(name = "另一个账本")) }
        val selected = MutableStateFlow<Ledger?>(null)
        val delayedRepository = object : LedgerRepository by ledgerRepository {
            override fun observeSelectedLedger() = selected
            override suspend fun ensureDefaultLedger() = Unit
        }
        val settings = object : SettingsRepository {
            override fun defaultTransactionType() = TransactionType.EXPENSE
            override fun setDefaultTransactionType(type: TransactionType) = Unit
            override fun themeColor() = 0xFFFFDA42L
            override fun setThemeColor(color: Long) = Unit
        }
        lateinit var model: LedgerViewModel
        rule.runOnIdle {
            model = LedgerViewModel(delayedRepository, RoomCategoryRepository(db, db.categoryDao()),
                RoomTransactionRepository(db, db.transactionDao()), RoomBudgetRepository(db),
                RoomAssetRepository(db, db.assetDao(), db.assetSnapshotDao()), settings, RoomBillReportRepository(db),
                RoomDetailRepository(db), RoomChartRepository(db))
            store.put("record", model)
        }
        val dismissed = AtomicBoolean()
        rule.setContent {
            MaterialTheme { RecordDialog(model, onDismiss = { dismissed.set(true) }, onManageCategories = {}) }
        }
        rule.onNodeWithText("正在准备记账类别…", substring = false).assertIsDisplayed()
        selected.value = firstLedger
        rule.waitUntil(5_000) { model.selectedLedger.value?.id == firstLedger.id }
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("餐饮", substring = false) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("餐饮", substring = false) and hasClickAction()).performScrollTo().performClick()
        rule.onNodeWithText("1", substring = false).performScrollTo().performClick()
        selected.value = firstLedger.copy(id = secondId, name = "另一个账本")
        rule.waitUntil(5_000) { model.selectedLedger.value?.id == secondId }
        rule.onNodeWithContentDescription("保存账单").performScrollTo().performClick()
        rule.waitUntil(5_000) { dismissed.get() }
        runBlocking {
            assertEquals(100L, db.transactionDao().getAllForLedger(firstLedger.id).single().amountInFen)
            assertTrue(db.transactionDao().getAllForLedger(secondId).isEmpty())
        }
    }
}
