package com.yuanbao.ledger.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.Query
import java.time.LocalDate

@Entity(
    tableName = "csv_import_batches",
    primaryKeys = ["ledgerId", "fingerprint"],
    foreignKeys = [ForeignKey(
        entity = LedgerEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"],
        onDelete = ForeignKey.CASCADE
    )]
)
internal data class CsvImportBatch(val ledgerId: Long, val fingerprint: String)

internal data class CsvExistingBill(
    val occurredAt: LocalDate,
    val type: TransactionType,
    val categoryId: Long,
    val amountInFen: Long,
    val note: String
)

internal data class CsvBackupBillSize(val billCount: Long, val noteBytes: Long, val largestNoteBytes: Long)

@Dao
internal interface CsvImportDao {
    @Query("SELECT * FROM ledgers WHERE id = :ledgerId")
    suspend fun ledger(ledgerId: Long): LedgerEntity?

    @Query("SELECT * FROM transactions WHERE ledgerId = :ledgerId ORDER BY occurredAt DESC, createdAt DESC, id ASC")
    suspend fun backupBills(ledgerId: Long): List<TransactionEntity>

    @Query("""SELECT COUNT(*) AS billCount, COALESCE(SUM(LENGTH(CAST(note AS BLOB))), 0) AS noteBytes,
        COALESCE(MAX(LENGTH(CAST(note AS BLOB))), 0) AS largestNoteBytes FROM transactions WHERE ledgerId = :ledgerId""")
    suspend fun backupBillSize(ledgerId: Long): CsvBackupBillSize

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE ledgerId = :ledgerId)")
    suspend fun hasBills(ledgerId: Long): Boolean

    @Query("""SELECT EXISTS(SELECT 1 FROM assets WHERE ledgerId = :ledgerId)
        OR EXISTS(SELECT 1 FROM asset_snapshots WHERE ledgerId = :ledgerId)""")
    suspend fun hasAssetData(ledgerId: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM csv_import_batches WHERE ledgerId = :ledgerId AND fingerprint = :fingerprint)")
    suspend fun hasBatch(ledgerId: Long, fingerprint: String): Boolean

    @Query("""SELECT occurredAt, type, categoryId, amountInFen, note FROM transactions
        WHERE ledgerId = :ledgerId AND occurredAt BETWEEN :start AND :end""")
    suspend fun existingBills(ledgerId: Long, start: LocalDate, end: LocalDate): List<CsvExistingBill>

    @Insert suspend fun insertBills(bills: List<TransactionEntity>)
    @Insert suspend fun insertBatch(batch: CsvImportBatch)
}
