package com.yuanbao.ledger

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssetSnapshotMigrationTest {
    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java
    )

    @Test
    fun migrationBackfillsTimestampedBalancesPerLedger() {
        val oldDatabase = migrationHelper.createDatabase(DATABASE_NAME, 4)
        oldDatabase.execSQL(
            "INSERT INTO ledgers (id, name, note, coverColor, currencyCode, isSelected, createdAt) " +
                "VALUES (1, '个人', '', 4294967295, 'CNY', 1, 0), (2, '旅行', '', 4294967295, 'CNY', 0, 0)"
        )
        oldDatabase.execSQL(
            "INSERT INTO assets (id, ledgerId, name, kind, balanceInFen, createdAt) " +
                "VALUES (1, 1, '现金', 'ASSET', 500, 1000), " +
                "(2, 1, '欠款', 'LIABILITY', 100, 2000), " +
                "(3, 2, '存款', 'ASSET', 900, 1500)"
        )
        oldDatabase.close()

        val migratedDatabase = migrationHelper.runMigrationsAndValidate(
            DATABASE_NAME,
            5,
            true,
            AppDatabase.MIGRATION_4_5
        )
        try {
            assertEquals(
                listOf(Triple(1_000L, 500L, 0L), Triple(2_000L, 500L, 100L)),
                migratedDatabase.query(
                    "SELECT capturedAt, totalAssetsInFen, totalLiabilitiesInFen " +
                        "FROM asset_snapshots WHERE ledgerId = 1 ORDER BY capturedAt"
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add(Triple(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2)))
                        }
                    }
                }
            )
            assertEquals(
                listOf(Triple(1_500L, 900L, 0L)),
                migratedDatabase.query(
                    "SELECT capturedAt, totalAssetsInFen, totalLiabilitiesInFen " +
                        "FROM asset_snapshots WHERE ledgerId = 2 ORDER BY capturedAt"
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add(Triple(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2)))
                        }
                    }
                }
            )
        } finally {
            migratedDatabase.close()
        }
    }

    private companion object {
        const val DATABASE_NAME = "asset-snapshot-migration-test"
    }
}
