package com.pocket.autoledger.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.room.withTransaction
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
        AiChatSessionEntity::class,
        AiChatMessageEntity::class,
        FarmProfileEntity::class,
        FarmPlotEntity::class,
        FarmInventoryEntity::class,
        FarmRewardLedgerEntity::class,
        FarmSavingRecordEntity::class,
        ScheduledBillEntity::class,
        LedgerBookEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class AutoLedgerDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun captureLogDao(): CaptureLogDao
    abstract fun aiChatDao(): AiChatDao
    abstract fun farmProfileDao(): FarmProfileDao
    abstract fun farmPlotDao(): FarmPlotDao
    abstract fun farmInventoryDao(): FarmInventoryDao
    abstract fun farmRewardLedgerDao(): FarmRewardLedgerDao
    abstract fun farmSavingRecordDao(): FarmSavingRecordDao
    abstract fun scheduledBillDao(): ScheduledBillDao
    abstract fun ledgerBookDao(): LedgerBookDao

    companion object {
        private fun ensureTransactionsIsPinned(db: SupportSQLiteDatabase) {
            val hasIsPinned = db.query("PRAGMA table_info(transactions)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                var found = false
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0 && cursor.getString(nameIdx) == "isPinned") {
                        found = true
                        break
                    }
                }
                found
            }
            if (!hasIsPinned) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
            }
        }

        private fun ensureAiChatTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ai_chat_sessions` (
                    `id` TEXT NOT NULL,
                    `mode` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    `messageCount` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_chat_sessions_updatedAt` ON `ai_chat_sessions` (`updatedAt`)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ai_chat_messages` (
                    `id` TEXT NOT NULL,
                    `sessionId` TEXT NOT NULL,
                    `isUser` INTEGER NOT NULL,
                    `text` TEXT NOT NULL,
                    `engineBadge` TEXT NOT NULL,
                    `payloadJson` TEXT NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`sessionId`) REFERENCES `ai_chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_chat_messages_sessionId_timestamp` ON `ai_chat_messages` (`sessionId`, `timestamp`)")
        }

        private fun ensureFarmTables(db: SupportSQLiteDatabase) {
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

        private fun ensureScheduledBillsTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `scheduled_bills` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `title` TEXT NOT NULL,
                    `amountCents` INTEGER NOT NULL,
                    `type` TEXT NOT NULL,
                    `categoryId` INTEGER NOT NULL,
                    `categoryName` TEXT NOT NULL,
                    `paymentChannel` TEXT NOT NULL,
                    `note` TEXT NOT NULL,
                    `frequency` TEXT NOT NULL,
                    `weekdaysMask` INTEGER NOT NULL,
                    `dayOfMonth` INTEGER NOT NULL,
                    `intervalDays` INTEGER NOT NULL,
                    `anchorDate` TEXT NOT NULL,
                    `hour` INTEGER NOT NULL,
                    `minute` INTEGER NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    `nextTriggerDate` TEXT NOT NULL,
                    `lastExecutedDate` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            val cols = mutableSetOf<String>()
            db.query("PRAGMA table_info(scheduled_bills)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0) cols += cursor.getString(nameIdx)
                }
            }
            if ("frequency" !in cols) {
                db.execSQL("ALTER TABLE scheduled_bills ADD COLUMN frequency TEXT NOT NULL DEFAULT 'DAILY'")
            }
            if ("weekdaysMask" !in cols) {
                db.execSQL("ALTER TABLE scheduled_bills ADD COLUMN weekdaysMask INTEGER NOT NULL DEFAULT 1")
            }
            if ("dayOfMonth" !in cols) {
                db.execSQL("ALTER TABLE scheduled_bills ADD COLUMN dayOfMonth INTEGER NOT NULL DEFAULT 1")
            }
            if ("intervalDays" !in cols) {
                db.execSQL("ALTER TABLE scheduled_bills ADD COLUMN intervalDays INTEGER NOT NULL DEFAULT 2")
            }
            if ("anchorDate" !in cols) {
                db.execSQL("ALTER TABLE scheduled_bills ADD COLUMN anchorDate TEXT NOT NULL DEFAULT ''")
            }
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_scheduled_bills_enabled_hour_minute` ON `scheduled_bills` (`enabled`, `hour`, `minute`)"
            )
        }

        private fun ensureLedgerBooksAndSyncColumns(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ledger_books` (
                    `bookId` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `isShared` INTEGER NOT NULL,
                    `memberNickname` TEXT NOT NULL,
                    `syncTransport` TEXT NOT NULL,
                    `webdavUrl` TEXT NOT NULL,
                    `webdavUsername` TEXT NOT NULL,
                    `encryptedPassword` TEXT NOT NULL,
                    `encryptedRoomKey` TEXT NOT NULL,
                    `lastSyncAt` INTEGER NOT NULL,
                    `lastSyncStatus` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`bookId`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ledger_books_bookId` ON `ledger_books` (`bookId`)")
            val nowMs = System.currentTimeMillis()
            db.execSQL(
                """
                INSERT OR IGNORE INTO `ledger_books`
                (`bookId`, `name`, `isShared`, `memberNickname`, `syncTransport`, `webdavUrl`, `webdavUsername`, `encryptedPassword`, `encryptedRoomKey`, `lastSyncAt`, `lastSyncStatus`, `createdAt`, `updatedAt`)
                VALUES ('personal', '个人账本', 0, '', 'NONE', '', '', '', '', 0, '', $nowMs, $nowMs)
                """.trimIndent()
            )

            val txCols = mutableSetOf<String>()
            db.query("PRAGMA table_info(transactions)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0) txCols += cursor.getString(nameIdx)
                }
            }
            if ("bookId" !in txCols) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN bookId TEXT NOT NULL DEFAULT 'personal'")
            }
            if ("syncUuid" !in txCols) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN syncUuid TEXT NOT NULL DEFAULT ''")
            }
            if ("memberName" !in txCols) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN memberName TEXT NOT NULL DEFAULT ''")
            }
            if ("originDeviceId" !in txCols) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN originDeviceId TEXT NOT NULL DEFAULT ''")
            }
            if ("updatedAt" !in txCols) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE transactions SET updatedAt = timestamp WHERE updatedAt = 0")
            }
            if ("deletedAt" !in txCols) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN deletedAt INTEGER NOT NULL DEFAULT 0")
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_bookId_deletedAt_timestamp` ON `transactions` (`bookId`, `deletedAt`, `timestamp`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_syncUuid` ON `transactions` (`syncUuid`)")
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureTransactionsIsPinned(db)
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureTransactionsIsPinned(db)
                ensureAiChatTables(db)
                ensureFarmTables(db)
            }
        }

        /**
         * Idempotent v3 -> v4 convergence migration:
         * - Upgrades main v3 installs (have ai_chat_*, missing farm_*) cleanly
         * - Upgrades feature/harvest-gaming v3 installs (have farm_*, missing ai_chat_*) cleanly
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureTransactionsIsPinned(db)
                ensureAiChatTables(db)
                ensureFarmTables(db)
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureTransactionsIsPinned(db)
                ensureAiChatTables(db)
                ensureFarmTables(db)
                ensureScheduledBillsTable(db)
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureTransactionsIsPinned(db)
                ensureAiChatTables(db)
                ensureFarmTables(db)
                ensureScheduledBillsTable(db)
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureTransactionsIsPinned(db)
                ensureAiChatTables(db)
                ensureFarmTables(db)
                ensureScheduledBillsTable(db)
                ensureLedgerBooksAndSyncColumns(db)
            }
        }

        @Volatile
        private var INSTANCE: AutoLedgerDatabase? = null
        private val seedMutex = Mutex()
        @Volatile
        private var seededCategoriesOnce = false

        fun getInstance(context: Context): AutoLedgerDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AutoLedgerDatabase::class.java,
                    "auto_ledger.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        suspend fun ensureSeeded(db: AutoLedgerDatabase) {
            seedMutex.withLock {
                if (db.ledgerBookDao().getById(LedgerBookEntity.PERSONAL_BOOK_ID) == null) {
                    db.ledgerBookDao().insertIgnore(
                        LedgerBookEntity(
                            bookId = LedgerBookEntity.PERSONAL_BOOK_ID,
                            name = "个人账本",
                            isShared = false
                        )
                    )
                }
                if (!seededCategoriesOnce || db.categoryDao().count() == 0) {
                    // Uses OnConflictStrategy.IGNORE on unique keys so newly added system categories
                    // and built-in rules (e.g. QQ红包) are seamlessly backfilled on upgrades without overwriting user data.
                    db.categoryDao().insertAll(DefaultSeedData.defaultCategories())
                    val categories = db.categoryDao().getAll()
                    db.merchantRuleDao().insertAllIgnore(DefaultSeedData.buildDefaultRules(categories))
                    seededCategoriesOnce = true
                }
                db.withTransaction {
                    if (db.farmProfileDao().getProfile() == null) {
                        db.farmProfileDao().insertIgnore(FarmProfileEntity(unlockedPlots = 4))
                    }
                    val plotCount = db.farmPlotDao().count()
                    if (plotCount == 0) {
                        val now = System.currentTimeMillis()
                        // 5x5 farm grid (25 plots); center 2x2 (indices 6, 7, 11, 12) unlocked by default
                        val starterPlots = List(25) { idx ->
                            when (idx) {
                                6 -> FarmPlotEntity(
                                    plotIndex = 6,
                                    cropId = "carrot",
                                    plantedAtMs = now - 4 * 3_600_000L,
                                    wateredAtMs = now - 2 * 3_600_000L,
                                    soilType = PlotSoilType.NORMAL.name,
                                    contractStatus = ContractStatus.NONE.name
                                )
                                7 -> FarmPlotEntity(
                                    plotIndex = 7,
                                    cropId = "strawberry",
                                    plantedAtMs = now - 3 * 3_600_000L,
                                    wateredAtMs = now - 3_600_000L,
                                    soilType = PlotSoilType.NORMAL.name,
                                    contractStatus = ContractStatus.ACTIVE.name
                                )
                                11 -> FarmPlotEntity(
                                    plotIndex = 11,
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
                    } else if (plotCount < 25) {
                        // Seamless atomic upgrade from legacy 3x3 (9 plots) to 5x5 (25 plots) with default 2x2 unlocked
                        db.farmPlotDao().insertAllIgnore(List(25) { idx -> FarmPlotEntity(plotIndex = idx) })
                        val existing = db.farmPlotDao().getAll().associateBy { it.plotIndex }
                        // Move legacy starter crops on (0,1,2) into the new default 2x2 center (6,7,11) if empty
                        listOf(0 to 6, 1 to 7, 2 to 11).forEach { (oldIdx, newIdx) ->
                            val oldPlot = existing[oldIdx]
                            val newPlot = existing[newIdx]
                            if (oldPlot != null && oldPlot.cropId != null && (newPlot == null || newPlot.cropId == null)) {
                                db.farmPlotDao().upsert(oldPlot.copy(plotIndex = newIdx))
                                db.farmPlotDao().upsert(FarmPlotEntity(plotIndex = oldIdx))
                            }
                        }
                        val profile = db.farmProfileDao().getProfile()
                        if (profile != null && profile.unlockedPlots == 9) {
                            db.farmProfileDao().update(profile.copy(unlockedPlots = 4))
                        }
                    }
                }
            }
        }
    }
}
