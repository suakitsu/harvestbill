package com.pocket.autoledger.farm.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface FarmProfileDao {
    @Query("SELECT * FROM farm_profile WHERE id = 1 LIMIT 1")
    fun observeProfile(): Flow<FarmProfileEntity?>

    @Query("SELECT * FROM farm_profile WHERE id = 1 LIMIT 1")
    suspend fun getProfile(): FarmProfileEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(profile: FarmProfileEntity)

    @Update
    suspend fun update(profile: FarmProfileEntity)
}

@Dao
interface FarmPlotDao {
    @Query("SELECT * FROM farm_plots ORDER BY plotIndex ASC")
    fun observeAll(): Flow<List<FarmPlotEntity>>

    @Query("SELECT * FROM farm_plots ORDER BY plotIndex ASC")
    suspend fun getAll(): List<FarmPlotEntity>

    @Query("SELECT * FROM farm_plots WHERE plotIndex = :plotIndex LIMIT 1")
    suspend fun getByIndex(plotIndex: Int): FarmPlotEntity?

    @Query("SELECT COUNT(*) FROM farm_plots")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(plots: List<FarmPlotEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plot: FarmPlotEntity)
}

@Dao
interface FarmInventoryDao {
    @Query("SELECT * FROM farm_inventory ORDER BY totalHarvested DESC, id ASC")
    fun observeAll(): Flow<List<FarmInventoryEntity>>

    @Query("SELECT * FROM farm_inventory WHERE cropId = :cropId AND isGolden = :isGolden LIMIT 1")
    suspend fun find(cropId: String, isGolden: Boolean): FarmInventoryEntity?

    @Query("SELECT * FROM farm_inventory WHERE quantity > 0")
    suspend fun getNonEmpty(): List<FarmInventoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: FarmInventoryEntity): Long

    @Query("UPDATE farm_inventory SET quantity = 0 WHERE quantity > 0")
    suspend fun clearQuantities()
}

@Dao
interface FarmRewardLedgerDao {
    @Query("SELECT * FROM farm_reward_ledger WHERE refKey = :refKey LIMIT 1")
    suspend fun findByRefKey(refKey: String): FarmRewardLedgerEntity?

    @Query("SELECT COUNT(*) FROM farm_reward_ledger WHERE dateKey = :dateKey AND kind = :kind")
    suspend fun countByDateAndKind(dateKey: String, kind: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entry: FarmRewardLedgerEntity): Long

    @Query("DELETE FROM farm_reward_ledger WHERE refKey = :refKey")
    suspend fun deleteByRefKey(refKey: String)

    @Query("SELECT * FROM farm_reward_ledger ORDER BY createdAtMs DESC LIMIT 30")
    fun observeRecent(): Flow<List<FarmRewardLedgerEntity>>
}

@Dao
interface FarmSavingRecordDao {
    @Query("SELECT * FROM farm_saving_records ORDER BY createdAtMs DESC LIMIT 40")
    fun observeRecent(): Flow<List<FarmSavingRecordEntity>>

    @Query("SELECT COUNT(*) FROM farm_saving_records WHERE dateKey = :dateKey AND kind = :kind")
    suspend fun countByDateAndKind(dateKey: String, kind: String): Int

    @Insert
    suspend fun insert(record: FarmSavingRecordEntity): Long
}
