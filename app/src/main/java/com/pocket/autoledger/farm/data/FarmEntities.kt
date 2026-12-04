package com.pocket.autoledger.farm.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pocket.autoledger.farm.model.ContractStatus
import com.pocket.autoledger.farm.model.FarmWeather
import com.pocket.autoledger.farm.model.PlotSoilType

@Entity(tableName = "farm_profile")
data class FarmProfileEntity(
    @PrimaryKey val id: Long = 1L,
    val coins: Int = 120,
    val dew: Int = 5,
    val dailyBudgetCents: Long = 8_000L, // ¥80.00 default daily budget
    val excludedCategoriesCsv: String = "居家水电,医疗健康",
    val wishTitle: String = "攒一笔心愿基金",
    val wishGoalCents: Long = 300_000L, // ¥3,000.00 default wish goal
    val savedTotalCents: Long = 0L,
    val weather: String = FarmWeather.SUNNY.name,
    val weatherUntilMs: Long = 0L,
    val lastSettledDate: String = "",
    val lastZeroSpendDate: String = "",
    val totalHarvestCount: Int = 0,
    val streakDays: Int = 0,
    val unlockedPlots: Int = 9
) {
    fun excludedCategorySet(): Set<String> =
        excludedCategoriesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}

@Entity(tableName = "farm_plots")
data class FarmPlotEntity(
    @PrimaryKey val plotIndex: Int,
    val cropId: String? = null,
    val plantedAtMs: Long = 0L,
    val growthBonusSeconds: Long = 0L,
    val wateredAtMs: Long = 0L,
    val soilType: String = PlotSoilType.NORMAL.name,
    val contractStatus: String = ContractStatus.NONE.name,
    val contractSpentCents: Long = 0L
)

@Entity(
    tableName = "farm_inventory",
    indices = [Index(value = ["cropId", "isGolden"], unique = true)]
)
data class FarmInventoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val cropId: String,
    val isGolden: Boolean = false,
    val quantity: Int = 0,
    val totalHarvested: Int = 0
)

@Entity(
    tableName = "farm_reward_ledger",
    indices = [
        Index(value = ["refKey"], unique = true),
        Index(value = ["dateKey", "kind"])
    ]
)
data class FarmRewardLedgerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val refKey: String,
    val dateKey: String,
    val kind: String,
    val coinsDelta: Int = 0,
    val dewDelta: Int = 0,
    val savedCentsDelta: Long = 0L,
    val summary: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "farm_saving_records",
    indices = [Index(value = ["createdAtMs"])]
)
data class FarmSavingRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val dateKey: String,
    val kind: String, // WEED | BUDGET_SURPLUS | ZERO_SPEND | CONTRACT_BONUS
    val title: String,
    val savedCents: Long,
    val coinsAwarded: Int,
    val createdAtMs: Long = System.currentTimeMillis()
)
