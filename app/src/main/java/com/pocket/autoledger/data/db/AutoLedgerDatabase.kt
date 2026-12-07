package com.pocket.autoledger.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Database(
    entities = [
        CategoryEntity::class,
        TransactionEntity::class,
        MerchantRuleEntity::class,
        CaptureLogEntity::class,
        AiChatSessionEntity::class,
        AiChatMessageEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AutoLedgerDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun captureLogDao(): CaptureLogDao
    abstract fun aiChatDao(): AiChatDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        suspend fun ensureSeeded(db: AutoLedgerDatabase) {
            seedMutex.withLock {
                if (!seededCategoriesOnce || db.categoryDao().count() == 0) {
                    // Uses OnConflictStrategy.IGNORE on unique keys so newly added system categories
                    // and built-in rules (e.g. QQ红包) are seamlessly backfilled on upgrades without overwriting user data.
                    db.categoryDao().insertAll(DefaultSeedData.defaultCategories())
                    val categories = db.categoryDao().getAll()
                    db.merchantRuleDao().insertAllIgnore(DefaultSeedData.buildDefaultRules(categories))
                    seededCategoriesOnce = true
                }
            }
        }
    }
}
