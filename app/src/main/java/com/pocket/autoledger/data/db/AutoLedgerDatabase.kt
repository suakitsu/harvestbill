package com.pocket.autoledger.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Database(
    entities = [
        CategoryEntity::class,
        TransactionEntity::class,
        MerchantRuleEntity::class,
        CaptureLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AutoLedgerDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun captureLogDao(): CaptureLogDao

    companion object {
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
                ).build().also { INSTANCE = it }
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
            }
        }
    }
}
