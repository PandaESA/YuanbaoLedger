package com.yuanbao.ledger.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [LedgerEntity::class, CategoryEntity::class, TransactionEntity::class, MemoHistoryEntity::class,
    BudgetEntity::class, AssetEntity::class, AssetSnapshotEntity::class, CsvImportBatch::class], version = 8)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ledgerDao(): LedgerDao
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun memoHistoryDao(): MemoHistoryDao
    abstract fun budgetDao(): BudgetDao
    abstract fun assetDao(): AssetDao
    abstract fun assetSnapshotDao(): AssetSnapshotDao
    internal abstract fun csvImportDao(): CsvImportDao

    companion object {
        internal fun builder(context: Context, name: String): RoomDatabase.Builder<AppDatabase> =
            Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8
            )

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `csv_import_batches` (
                        `ledgerId` INTEGER NOT NULL,
                        `fingerprint` TEXT NOT NULL,
                        PRIMARY KEY(`ledgerId`, `fingerprint`),
                        FOREIGN KEY(`ledgerId`) REFERENCES `ledgers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Keep the existing ledgerId index available for whole-ledger annual aggregation.
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `$TRANSACTION_LEDGER_DATE_INDEX` " +
                        "ON `transactions` (`ledgerId` ASC, `occurredAt` DESC, `createdAt` DESC)"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE assets ADD COLUMN accountType TEXT NOT NULL DEFAULT 'CUSTOM'")
                db.execSQL("UPDATE assets SET accountType = 'DEBT' WHERE kind = 'LIABILITY'")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `budgets` (
                        `id` TEXT NOT NULL,
                        `ledgerId` INTEGER NOT NULL,
                        `month` TEXT NOT NULL,
                        `amountInFen` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`ledgerId`) REFERENCES `ledgers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_budgets_ledgerId_month` ON `budgets` (`ledgerId`, `month`)")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `assets` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ledgerId` INTEGER NOT NULL,
                        `name` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `balanceInFen` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        FOREIGN KEY(`ledgerId`) REFERENCES `ledgers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_assets_ledgerId` ON `assets` (`ledgerId`)")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `budgets` ADD COLUMN `categoryId` INTEGER")
            }
        }
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `asset_snapshots` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ledgerId` INTEGER NOT NULL,
                        `capturedAt` INTEGER NOT NULL,
                        `totalAssetsInFen` INTEGER NOT NULL,
                        `totalLiabilitiesInFen` INTEGER NOT NULL,
                        FOREIGN KEY(`ledgerId`) REFERENCES `ledgers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_asset_snapshots_ledgerId_capturedAt` ON `asset_snapshots` (`ledgerId`, `capturedAt`)")
                db.execSQL("""
                    INSERT INTO `asset_snapshots` (`ledgerId`, `capturedAt`, `totalAssetsInFen`, `totalLiabilitiesInFen`)
                    SELECT DISTINCT a.`ledgerId`, a.`createdAt`,
                        COALESCE((SELECT SUM(b.`balanceInFen`) FROM `assets` b WHERE b.`ledgerId` = a.`ledgerId` AND b.`kind` = 'ASSET' AND b.`createdAt` <= a.`createdAt`), 0),
                        COALESCE((SELECT SUM(b.`balanceInFen`) FROM `assets` b WHERE b.`ledgerId` = a.`ledgerId` AND b.`kind` = 'LIABILITY' AND b.`createdAt` <= a.`createdAt`), 0)
                    FROM `assets` a
                """.trimIndent())
            }
        }
    }
}
