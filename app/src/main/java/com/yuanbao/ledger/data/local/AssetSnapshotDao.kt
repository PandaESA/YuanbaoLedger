package com.yuanbao.ledger.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AssetSnapshotDao {
    @Query("SELECT * FROM asset_snapshots WHERE ledgerId = :ledgerId ORDER BY capturedAt, id")
    fun observeForLedger(ledgerId: Long): Flow<List<AssetSnapshotEntity>>

    @Query("SELECT * FROM asset_snapshots WHERE ledgerId = :ledgerId ORDER BY capturedAt, id")
    suspend fun getForLedger(ledgerId: Long): List<AssetSnapshotEntity>

    @Query("DELETE FROM asset_snapshots WHERE ledgerId = :ledgerId")
    suspend fun deleteForLedger(ledgerId: Long)

    @Insert
    suspend fun insert(snapshot: AssetSnapshotEntity)
}
