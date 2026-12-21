package com.pocket.autoledger.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "categories",
    indices = [Index(value = ["name", "type"], unique = true)]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val type: String,          // TransactionType.name
    val iconKey: String,
    val colorHex: Long,
    val sortOrder: Int = 0,
    val isSystem: Boolean = true
)

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["fingerprint", "timestamp"]),
        Index(value = ["bookId", "deletedAt", "timestamp"]),
        Index(value = ["syncUuid"])
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val amountCents: Long,
    val type: String,          // TransactionType.name
    val categoryId: Long,
    val categoryName: String,
    val merchant: String,
    val paymentChannel: String, // PaymentChannel.name
    val paymentMethod: String = "",
    val note: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val captureSource: String, // CaptureSource.name
    val rawSummary: String = "",
    val fingerprint: String = "",
    val isPinned: Boolean = false,
    val bookId: String = LedgerBookEntity.PERSONAL_BOOK_ID,
    val syncUuid: String = "",
    val memberName: String = "",
    val originDeviceId: String = "",
    val updatedAt: Long = timestamp,
    val deletedAt: Long = 0L
)

@Entity(
    tableName = "merchant_rules",
    indices = [Index(value = ["keyword", "matchMode", "transactionType"], unique = true)]
)
data class MerchantRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val keyword: String,
    val matchMode: String,       // RuleMatchMode.name
    val categoryId: Long,
    val categoryName: String,
    val transactionType: String, // TransactionType.name
    val priority: Int = 50,      // USER_LEARNED=100, AI_LEARNED=80, BUILTIN=50
    val source: String,          // RuleSource.name
    val hitCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "capture_logs",
    indices = [Index(value = ["timestamp"])]
)
data class CaptureLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    val source: String,
    val packageName: String,
    val status: String,
    val summary: String,
    val rawText: String
)

@Entity(
    tableName = "scheduled_bills",
    indices = [Index(value = ["enabled", "hour", "minute"])]
)
data class ScheduledBillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val amountCents: Long,
    val type: String,               // TransactionType.name
    val categoryId: Long,
    val categoryName: String,
    val paymentChannel: String,     // PaymentChannel.name
    val note: String = "",
    val frequency: String = "DAILY", // ScheduleFrequency.name: DAILY / INTERVAL / WEEKLY / MONTHLY
    val weekdaysMask: Int = 1,       // Bitmask for WEEKLY: bit 0=Mon .. bit 6=Sun
    val dayOfMonth: Int = 1,         // 1..31 for MONTHLY (clamped to month length on short months)
    val intervalDays: Int = 2,       // 1..365 for INTERVAL (every N days)
    val anchorDate: String = "",     // yyyy-MM-dd first occurrence for INTERVAL rhythm
    val hour: Int,                   // 0..23
    val minute: Int,                 // 0..59
    val enabled: Boolean = true,
    val nextTriggerDate: String,     // yyyy-MM-dd
    val lastExecutedDate: String = "", // yyyy-MM-dd
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "ledger_books",
    indices = [Index(value = ["bookId"], unique = true)]
)
data class LedgerBookEntity(
    @PrimaryKey val bookId: String,
    val name: String,
    val isShared: Boolean = false,
    val memberNickname: String = "",
    val syncTransport: String = TRANSPORT_NONE, // NONE | WEBDAV
    val webdavUrl: String = "",
    val webdavUsername: String = "",
    val encryptedPassword: String = "",
    val encryptedRoomKey: String = "",
    val lastSyncAt: Long = 0L,
    val lastSyncStatus: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val PERSONAL_BOOK_ID = "personal"
        const val TRANSPORT_NONE = "NONE"
        const val TRANSPORT_WEBDAV = "WEBDAV"

        fun personalDefault(): LedgerBookEntity = LedgerBookEntity(
            bookId = PERSONAL_BOOK_ID,
            name = "个人账本",
            isShared = false,
            memberNickname = "",
            syncTransport = TRANSPORT_NONE
        )
    }
}
