package com.pocket.autoledger.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.pocket.autoledger.farm.data.FarmInventoryDao
import com.pocket.autoledger.farm.data.FarmInventoryEntity
import com.pocket.autoledger.farm.data.FarmPlotDao
import com.pocket.autoledger.farm.data.FarmPlotEntity
import com.pocket.autoledger.farm.data.FarmProfileDao
import com.pocket.autoledger.farm.data.FarmProfileEntity
import com.pocket.autoledger.farm.data.FarmRewardLedgerDao
import com.pocket.autoledger.farm.data.FarmRewardLedgerEntity
import com.pocket.autoledger.farm.data.FarmSavingRecordDao
import com.pocket.autoledger.farm.data.FarmSavingRecordEntity
import com.pocket.autoledger.farm.model.ContractStatus
import com.pocket.autoledger.farm.model.PlotSoilType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Database(
    entities = [
        CategoryEntity::class,
        TransactionEntity::class,
        MerchantRuleEntity::class,
        CaptureLogEntity::class,
        FarmProfileEntity::class,
        FarmPlotEntity::class,
        FarmInventoryEntity::class,
        FarmRewardLedgerEntity::class,
        FarmSavingRecordEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AutoLedgerDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun captureLogDao(): CaptureLogDao
    abstract fun farmProfileDao(): FarmProfileDao
    abstract fun farmPlotDao(): FarmPlotDao
    abstract fun farmInventoryDao(): FarmInventoryDao
    abstract fun farmRewardLedgerDao(): FarmRewardLedgerDao
    abstract fun farmSavingRecordDao(): FarmSavingRecordDao

    companion object {
        @Volatile
        private var INSTANCE: AutoLedgerDatabase? = null
        private val seedMutex = Mutex()
        @Volatile
        private var seededCategoriesOnce = false

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `farm_profile` (
                        `id` INTEGER NOT NULL,
                        `coins` INTEGER NOT NULL,
                        `dew` INTEGER NOT NULL,
                        `dailyBudgetCents` INTEGER NOT NULL,
                        `excludedCategoriesCsv` TEXT NOT NULL,
                        `wishTitle` TEXT NOT NULL,
                        `wishGoalCents` INTEGER NOT NULL,
                        `savedTotalCents` INTEGER NOT NULL,
                        `weather` TEXT NOT NULL,
                        `weatherUntilMs` INTEGER NOT NULL,
                        `lastSettledDate` TEXT NOT NULL,
                        `lastZeroSpendDate` TEXT NOT NULL,
                        `totalHarvestCount` INTEGER NOT NULL,
                        `streakDays` INTEGER NOT NULL,
                        `unlockedPlots` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `farm_plots` (
                        `plotIndex` INTEGER NOT NULL,
                        `cropId` TEXT,
                        `plantedAtMs` INTEGER NOT NULL,
                        `growthBonusSeconds` INTEGER NOT NULL,
                        `wateredAtMs` INTEGER NOT NULL,
                        `soilType` TEXT NOT NULL,
                        `contractStatus` TEXT NOT NULL,
                        `contractSpentCents` INTEGER NOT NULL,
                        PRIMARY KEY(`plotIndex`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `farm_inventory` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `cropId` TEXT NOT NULL,
                        `isGolden` INTEGER NOT NULL,
                        `quantity` INTEGER NOT NULL,
                        `totalHarvested` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_farm_inventory_cropId_isGolden` ON `farm_inventory` (`cropId`, `isGolden`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `farm_reward_ledger` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `refKey` TEXT NOT NULL,
                        `dateKey` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `coinsDelta` INTEGER NOT NULL,
                        `dewDelta` INTEGER NOT NULL,
                        `savedCentsDelta` INTEGER NOT NULL,
                        `summary` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_farm_reward_ledger_refKey` ON `farm_reward_ledger` (`refKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_farm_reward_ledger_dateKey_kind` ON `farm_reward_ledger` (`dateKey`, `kind`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `farm_saving_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `dateKey` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `savedCents` INTEGER NOT NULL,
                        `coinsAwarded` INTEGER NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_farm_saving_records_createdAtMs` ON `farm_saving_records` (`createdAtMs`)"
                )
            }
        }

        fun getInstance(context: Context): AutoLedgerDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AutoLedgerDatabase::class.java,
                    "auto_ledger.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        suspend fun ensureSeeded(db: AutoLedgerDatabase) {
            seedMutex.withLock {
                if (!seededCategoriesOnce || db.categoryDao().count() == 0) {
                    // Uses OnConflictStrategy.IGNORE on unique(name, type) so newly added system categories
                    // are seamlessly backfilled on existing installations without overwriting user data.
                    db.categoryDao().insertAll(DefaultSeedData.defaultCategories())
                    seededCategoriesOnce = true
                }
                if (db.merchantRuleDao().count() == 0) {
                    val categories = db.categoryDao().getAll()
                    db.merchantRuleDao().insertAllIgnore(DefaultSeedData.buildDefaultRules(categories))
                }
                if (db.farmProfileDao().getProfile() == null) {
                    db.farmProfileDao().insertIgnore(FarmProfileEntity())
                }
                if (db.farmPlotDao().count() == 0) {
                    val now = System.currentTimeMillis()
                    val starterPlots = List(9) { idx ->
                        when (idx) {
                            // 1 starter mature carrot ready to harvest right away for instant delight
                            0 -> FarmPlotEntity(
                                plotIndex = 0,
                                cropId = "carrot",
                                plantedAtMs = now - 4 * 3_600_000L,
                                wateredAtMs = now - 2 * 3_600_000L,
                                soilType = PlotSoilType.NORMAL.name,
                                contractStatus = ContractStatus.NONE.name
                            )
                            // 1 starter active saving-contract strawberry growing nicely
                            1 -> FarmPlotEntity(
                                plotIndex = 1,
                                cropId = "strawberry",
                                plantedAtMs = now - 3 * 3_600_000L,
                                wateredAtMs = now - 3_600_000L,
                                soilType = PlotSoilType.NORMAL.name,
                                contractStatus = ContractStatus.ACTIVE.name
                            )
                            // 1 starter tall corn halfway grown
                            2 -> FarmPlotEntity(
                                plotIndex = 2,
                                cropId = "corn",
                                plantedAtMs = now - 4 * 3_600_000L,
                                wateredAtMs = now - 2 * 3_600_000L,
                                soilType = PlotSoilType.NORMAL.name,
                                contractStatus = ContractStatus.ACTIVE.name
                            )
                            else -> FarmPlotEntity(plotIndex = idx)
                        }
                    }
                    db.farmPlotDao().insertAllIgnore(starterPlots)
                }
            }
        }
    }
}
