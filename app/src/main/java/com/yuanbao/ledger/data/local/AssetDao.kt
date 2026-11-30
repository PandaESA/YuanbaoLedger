package com.yuanbao.ledger.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AssetDao {
    @Query("SELECT * FROM assets WHERE ledgerId = :ledgerId ORDER BY kind, createdAt DESC")
    fun observeForLedger(ledgerId: Long): Flow<List<AssetEntity>>

    @Insert
    suspend fun insert(asset: AssetEntity): Long

    @Query("SELECT * FROM assets WHERE ledgerId = :ledgerId")
    suspend fun getForLedger(ledgerId: Long): List<AssetEntity>

    @Query("DELETE FROM assets WHERE ledgerId = :ledgerId")
    suspend fun deleteForLedger(ledgerId: Long)

    @Update
    suspend fun update(asset: AssetEntity)

    @Delete
    suspend fun delete(asset: AssetEntity)
}
