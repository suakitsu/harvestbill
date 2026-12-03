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
                if (db.categoryDao().count() == 0) {
                    db.categoryDao().insertAll(DefaultSeedData.defaultCategories())
                }
                if (db.merchantRuleDao().count() == 0) {
                    val categories = db.categoryDao().getAll()
                    db.merchantRuleDao().insertAllIgnore(DefaultSeedData.buildDefaultRules(categories))
                }
            }
        }
    }
}
