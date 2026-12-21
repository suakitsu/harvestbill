package com.pocket.autoledger.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class CategoryTotal(
    val categoryId: Long,
    val categoryName: String,
    val type: String,
    val totalCents: Long,
    val count: Int
)

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY type ASC, sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE type = :type ORDER BY sortOrder ASC, id ASC")
    fun observeByType(type: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, id ASC")
    suspend fun getAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE type = :type ORDER BY sortOrder ASC, id ASC")
    suspend fun getByType(type: String): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE name = :name AND type = :type LIMIT 1")
    suspend fun findByNameAndType(name: String, type: String): CategoryEntity?

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Delete
    suspend fun delete(category: CategoryEntity)
}

@Dao
interface TransactionDao {
    @Query(
        """
        SELECT * FROM transactions
        WHERE deletedAt = 0 AND timestamp >= :startMs AND timestamp < :endMs
        ORDER BY isPinned DESC, timestamp DESC, id DESC
        """
    )
    fun observeInRange(startMs: Long, endMs: Long): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE bookId = :bookId AND deletedAt = 0 AND timestamp >= :startMs AND timestamp < :endMs
        ORDER BY isPinned DESC, timestamp DESC, id DESC
        """
    )
    fun observeInRangeForBook(bookId: String, startMs: Long, endMs: Long): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT t.* FROM transactions AS t
        CROSS JOIN (
            SELECT '%' || replace(replace(replace(:query, '\', '\\'), '%', '\%'), '_', '\_') || '%' AS pattern
        ) AS q
        WHERE t.deletedAt = 0
          AND (t.merchant LIKE q.pattern ESCAPE '\'
           OR t.categoryName LIKE q.pattern ESCAPE '\'
           OR t.note LIKE q.pattern ESCAPE '\'
           OR t.memberName LIKE q.pattern ESCAPE '\')
        ORDER BY t.isPinned DESC, t.timestamp DESC, t.id DESC
        LIMIT 200
        """
    )
    fun search(query: String): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT t.* FROM transactions AS t
        CROSS JOIN (
            SELECT '%' || replace(replace(replace(:query, '\', '\\'), '%', '\%'), '_', '\_') || '%' AS pattern
        ) AS q
        WHERE t.bookId = :bookId AND t.deletedAt = 0
          AND (t.merchant LIKE q.pattern ESCAPE '\'
           OR t.categoryName LIKE q.pattern ESCAPE '\'
           OR t.note LIKE q.pattern ESCAPE '\'
           OR t.memberName LIKE q.pattern ESCAPE '\')
        ORDER BY t.isPinned DESC, t.timestamp DESC, t.id DESC
        LIMIT 200
        """
    )
    fun searchInBook(bookId: String, query: String): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE deletedAt = 0 AND timestamp >= :startMs AND timestamp < :endMs
        ORDER BY timestamp DESC, id DESC
        """
    )
    suspend fun getInRange(startMs: Long, endMs: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE deletedAt = 0 ORDER BY timestamp DESC, id DESC")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE bookId = :bookId AND deletedAt = 0 ORDER BY timestamp DESC, id DESC")
    suspend fun getAllActiveForBook(bookId: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE bookId = :bookId ORDER BY updatedAt ASC, id ASC")
    suspend fun getAllForBookIncludingDeleted(bookId: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE bookId = :bookId AND syncUuid = :syncUuid LIMIT 1")
    suspend fun findByBookAndSyncUuid(bookId: String, syncUuid: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE deletedAt = 0 AND fingerprint = :fingerprint AND timestamp >= :sinceMs
        ORDER BY timestamp DESC
        LIMIT 1
        """
    )
    suspend fun findRecentByFingerprint(fingerprint: String, sinceMs: Long): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE deletedAt = 0 AND fingerprint = :fingerprint AND timestamp >= :minMs AND timestamp <= :maxMs
        ORDER BY timestamp DESC
        LIMIT 10
        """
    )
    suspend fun findRecentListByFingerprint(fingerprint: String, minMs: Long, maxMs: Long): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE deletedAt = 0 AND type = :type AND amountCents = :amountCents AND timestamp >= :sinceMs
        ORDER BY timestamp DESC
        LIMIT 1
        """
    )
    suspend fun findRecentByAmountAndType(type: String, amountCents: Long, sinceMs: Long): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE deletedAt = 0 AND type = :type AND amountCents = :amountCents AND timestamp >= :minMs AND timestamp <= :maxMs
        ORDER BY timestamp DESC
        LIMIT 10
        """
    )
    suspend fun findRecentListByAmountAndType(type: String, amountCents: Long, minMs: Long, maxMs: Long): List<TransactionEntity>

    @Query(
        """
        SELECT categoryId, categoryName, type, SUM(amountCents) AS totalCents, COUNT(*) AS count
        FROM transactions
        WHERE deletedAt = 0 AND type = :type AND timestamp >= :startMs AND timestamp < :endMs
        GROUP BY categoryId, categoryName, type
        ORDER BY totalCents DESC
        """
    )
    fun observeCategoryTotals(type: String, startMs: Long, endMs: Long): Flow<List<CategoryTotal>>

    @Query(
        """
        SELECT categoryId, categoryName, type, SUM(amountCents) AS totalCents, COUNT(*) AS count
        FROM transactions
        WHERE bookId = :bookId AND deletedAt = 0 AND type = :type AND timestamp >= :startMs AND timestamp < :endMs
        GROUP BY categoryId, categoryName, type
        ORDER BY totalCents DESC
        """
    )
    fun observeCategoryTotalsForBook(bookId: String, type: String, startMs: Long, endMs: Long): Flow<List<CategoryTotal>>

    @Query(
        """
        SELECT categoryId, categoryName, type, SUM(amountCents) AS totalCents, COUNT(*) AS count
        FROM transactions
        WHERE deletedAt = 0 AND timestamp >= :startMs AND timestamp < :endMs
        GROUP BY categoryId, categoryName, type
        ORDER BY totalCents DESC
        """
    )
    fun observeAllCategoryTotals(startMs: Long, endMs: Long): Flow<List<CategoryTotal>>

    @Query(
        """
        SELECT categoryId, categoryName, type, SUM(amountCents) AS totalCents, COUNT(*) AS count
        FROM transactions
        WHERE bookId = :bookId AND deletedAt = 0 AND timestamp >= :startMs AND timestamp < :endMs
        GROUP BY categoryId, categoryName, type
        ORDER BY totalCents DESC
        """
    )
    fun observeAllCategoryTotalsForBook(bookId: String, startMs: Long, endMs: Long): Flow<List<CategoryTotal>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity): Long

    @Query(
        """
        UPDATE transactions
        SET merchant = COALESCE(:merchant, merchant),
            paymentMethod = COALESCE(:paymentMethod, paymentMethod),
            paymentChannel = COALESCE(:paymentChannel, paymentChannel),
            categoryId = COALESCE(:categoryId, categoryId),
            categoryName = COALESCE(:categoryName, categoryName),
            rawSummary = COALESCE(:rawSummary, rawSummary)
        WHERE id = :id
        """
    )
    suspend fun mergeTransactionMetadata(
        id: Long,
        merchant: String?,
        paymentMethod: String?,
        paymentChannel: String?,
        categoryId: Long?,
        categoryName: String?,
        rawSummary: String?
    ): Int

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Query("UPDATE transactions SET isPinned = :pinned, updatedAt = MAX(updatedAt + 1, :updatedAt) WHERE id = :id AND deletedAt = 0")
    suspend fun setPinned(id: Long, pinned: Boolean, updatedAt: Long = System.currentTimeMillis()): Int

    @Query("UPDATE transactions SET deletedAt = :deletedAt, updatedAt = :deletedAt, originDeviceId = :deviceId WHERE id = :id AND deletedAt = 0")
    suspend fun markSoftDeleted(id: Long, deletedAt: Long, deviceId: String): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE bookId = :bookId AND MAX(updatedAt, deletedAt) > :sinceMs")
    suspend fun countModifiedAfter(bookId: String, sinceMs: Long): Int

    @Query("DELETE FROM transactions WHERE bookId = :bookId")
    suspend fun deleteAllForBook(bookId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE fingerprint = :fingerprint)")
    suspend fun existsByFingerprint(fingerprint: String): Boolean

    @Delete
    suspend fun delete(transaction: TransactionEntity)
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules ORDER BY priority DESC, hitCount DESC, updatedAt DESC")
    fun observeAll(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules WHERE transactionType = :type ORDER BY priority DESC, hitCount DESC")
    suspend fun getByType(type: String): List<MerchantRuleEntity>

    @Query("SELECT * FROM merchant_rules ORDER BY priority DESC, hitCount DESC")
    suspend fun getAll(): List<MerchantRuleEntity>

    @Query("SELECT COUNT(*) FROM merchant_rules")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(rules: List<MerchantRuleEntity>)

    @Query("UPDATE merchant_rules SET hitCount = hitCount + 1, updatedAt = :now WHERE id = :ruleId")
    suspend fun incrementHit(ruleId: Long, now: Long = System.currentTimeMillis())

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM merchant_rules
            WHERE source = :userSource
              AND (
                  (id = :id AND :id != 0)
                  OR (transactionType = :type AND keyword = :keyword COLLATE NOCASE)
              )
        )
        """
    )
    suspend fun hasProtectedUserRule(
        id: Long,
        type: String,
        keyword: String,
        userSource: String
    ): Boolean

    @Delete
    suspend fun delete(rule: MerchantRuleEntity)
}

@Dao
interface CaptureLogDao {
    @Query("SELECT * FROM capture_logs ORDER BY timestamp DESC, id DESC LIMIT 120")
    fun observeRecent(): Flow<List<CaptureLogEntity>>

    @Insert
    suspend fun insert(log: CaptureLogEntity): Long

    @Query("DELETE FROM capture_logs")
    suspend fun clearAll()

    @Query(
        """
        DELETE FROM capture_logs
        WHERE id NOT IN (SELECT id FROM capture_logs ORDER BY timestamp DESC LIMIT 200)
        """
    )
    suspend fun trimOld()
}

@Dao
interface ScheduledBillDao {
    @Query("SELECT * FROM scheduled_bills ORDER BY enabled DESC, hour ASC, minute ASC, id ASC")
    fun observeAll(): Flow<List<ScheduledBillEntity>>

    @Query("SELECT * FROM scheduled_bills ORDER BY hour ASC, minute ASC, id ASC")
    suspend fun getAll(): List<ScheduledBillEntity>

    @Query("SELECT * FROM scheduled_bills WHERE enabled = 1 ORDER BY hour ASC, minute ASC, id ASC")
    suspend fun getEnabled(): List<ScheduledBillEntity>

    @Query("SELECT * FROM scheduled_bills WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScheduledBillEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: ScheduledBillEntity): Long

    @Update
    suspend fun update(item: ScheduledBillEntity)

    @Delete
    suspend fun delete(item: ScheduledBillEntity)
}

@Dao
interface LedgerBookDao {
    @Query("SELECT * FROM ledger_books ORDER BY CASE WHEN bookId = 'personal' THEN 0 ELSE 1 END, createdAt ASC")
    fun observeAll(): Flow<List<LedgerBookEntity>>

    @Query("SELECT * FROM ledger_books ORDER BY CASE WHEN bookId = 'personal' THEN 0 ELSE 1 END, createdAt ASC")
    suspend fun getAll(): List<LedgerBookEntity>

    @Query("SELECT * FROM ledger_books WHERE bookId = :bookId LIMIT 1")
    suspend fun getById(bookId: String): LedgerBookEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(book: LedgerBookEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(book: LedgerBookEntity)

    @Update
    suspend fun update(book: LedgerBookEntity)

    @Query("UPDATE ledger_books SET lastSyncAt = :syncAt, lastSyncStatus = :status, updatedAt = :syncAt WHERE bookId = :bookId")
    suspend fun updateSyncStatus(bookId: String, syncAt: Long, status: String)

    @Query("DELETE FROM ledger_books WHERE bookId = :bookId AND bookId != 'personal'")
    suspend fun deleteById(bookId: String)
}
