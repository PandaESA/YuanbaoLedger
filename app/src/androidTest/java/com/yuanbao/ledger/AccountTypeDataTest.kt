package com.yuanbao.ledger

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.*
import com.yuanbao.ledger.data.repository.RoomAssetRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AccountTypeDataTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun migrationKeepsNamesBalancesAndHistoryWithConservativeLegacyTypes() {
        val database = helper.createDatabase("account-type-migration", 5)
        database.execSQL("INSERT INTO ledgers VALUES (1, '个人', '', 4294967295, 'CNY', 1, 0)")
        database.execSQL("INSERT INTO assets VALUES (1, 1, '现金', 'ASSET', 123, 10), (2, 1, '已重命名信用卡', 'LIABILITY', 456, 20)")
        database.execSQL("INSERT INTO asset_snapshots VALUES (1, 1, 30, 123, 456)")
        database.close()
        helper.runMigrationsAndValidate("account-type-migration", 6, true, AppDatabase.MIGRATION_5_6).use { migrated ->
            migrated.query("SELECT name, balanceInFen, accountType FROM assets ORDER BY id").use { rows ->
                assertTrue(rows.moveToNext()); assertEquals("现金", rows.getString(0)); assertEquals(123L, rows.getLong(1)); assertEquals("CUSTOM", rows.getString(2))
                assertTrue(rows.moveToNext()); assertEquals("已重命名信用卡", rows.getString(0)); assertEquals(456L, rows.getLong(1)); assertEquals("DEBT", rows.getString(2))
            }
            migrated.query("SELECT totalAssetsInFen, totalLiabilitiesInFen FROM asset_snapshots").use { rows ->
                assertTrue(rows.moveToFirst()); assertEquals(123L, rows.getLong(0)); assertEquals(456L, rows.getLong(1))
            }
        }
    }

    @Test fun accountTypeSurvivesRenameAndBalancesRemainLedgerScoped() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            val ledger = database.ledgerDao().insert(LedgerEntity(name = "类型测试", isSelected = true))
            val other = database.ledgerDao().insert(LedgerEntity(name = "其他账本"))
            val repo = RoomAssetRepository(database, database.assetDao(), database.assetSnapshotDao())
            val id = repo.addAsset(ledger, "任意名称", AssetKind.LIABILITY, 25000, AccountType.CREDIT_CARD)
            repo.addAsset(other, "其他现金", AssetKind.ASSET, 10000, AccountType.CASH)
            repo.updateAsset(ledger, id, "改名后仍为信用卡", AssetKind.LIABILITY, 30000)
            val saved = repo.observeAssets(ledger).first().single()
            assertEquals(AccountType.CREDIT_CARD, saved.accountType)
            assertEquals("改名后仍为信用卡", saved.name)
            assertEquals(30000L, saved.balanceInFen)
            assertEquals(30000L, repo.observeAssetHistory(ledger).first().last().totalLiabilitiesInFen)
            assertEquals(AccountType.CASH, repo.observeAssets(other).first().single().accountType)
        } finally { database.close() }
    }
}
