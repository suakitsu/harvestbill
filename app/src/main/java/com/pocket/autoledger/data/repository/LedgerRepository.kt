package com.pocket.autoledger.data.repository

import androidx.room.withTransaction
import com.pocket.autoledger.data.db.AiAssistantMode
import com.pocket.autoledger.data.db.AiChatMessageEntity
import com.pocket.autoledger.data.db.AiChatSessionEntity
import com.pocket.autoledger.data.db.AutoLedgerDatabase
import com.pocket.autoledger.data.db.CaptureLogEntity
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.CategoryTotal
import com.pocket.autoledger.data.db.LedgerBookEntity
import com.pocket.autoledger.data.db.MerchantRuleEntity
import com.pocket.autoledger.data.db.ScheduledBillEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.CaptureStatus
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.ScheduleFrequency
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.service.ScheduledBillPlanner
import com.pocket.autoledger.sync.SharedBookMergeEngine
import com.pocket.autoledger.sync.SyncTransactionRecord
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.util.Date
import java.util.Locale

data class ExecutedScheduledBill(
    val task: ScheduledBillEntity,
    val transaction: TransactionEntity
)

data class ScheduledExecutionReport(
    val executed: List<ExecutedScheduledBill>,
    val failedTaskIds: List<Long>,
    val hasMoreDue: Boolean
)

interface LedgerChangeListener {
    suspend fun onTransactionInserted(transaction: TransactionEntity)
    suspend fun onTransactionUpdated(previous: TransactionEntity?, updated: TransactionEntity)
    suspend fun onTransactionDeleted(transaction: TransactionEntity)
}

class LedgerRepository(private val db: AutoLedgerDatabase) {

    private val categoryDao = db.categoryDao()
    private val transactionDao = db.transactionDao()
    private val ruleDao = db.merchantRuleDao()
    private val logDao = db.captureLogDao()
    private val chatDao = db.aiChatDao()
    private val scheduledBillDao = db.scheduledBillDao()
    private val ledgerBookDao = db.ledgerBookDao()

    data class SyncMergeStats(val inserted: Int, val updated: Int, val deleted: Int)

    @Volatile
    var changeListener: LedgerChangeListener? = null

    @Volatile
    private var seeded = false

    suspend fun ensureInitialized() {
        if (seeded) return
        AutoLedgerDatabase.ensureSeeded(db)
        seeded = true
    }

    suspend fun <T> runInTransaction(block: suspend () -> T): T {
        ensureInitialized()
        return db.withTransaction(block)
    }

    fun observeCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    fun observeTransactionsInRange(startMs: Long, endMs: Long): Flow<List<TransactionEntity>> =
        transactionDao.observeInRange(startMs, endMs)

    fun observeTransactionsInRangeForBook(bookId: String, startMs: Long, endMs: Long): Flow<List<TransactionEntity>> =
        transactionDao.observeInRangeForBook(bookId, startMs, endMs)

    fun searchTransactions(query: String): Flow<List<TransactionEntity>> =
        transactionDao.search(query)

    fun searchTransactionsInBook(bookId: String, query: String): Flow<List<TransactionEntity>> =
        transactionDao.searchInBook(bookId, query)

    fun observeCategoryTotals(type: TransactionType, startMs: Long, endMs: Long): Flow<List<CategoryTotal>> =
        transactionDao.observeCategoryTotals(type.name, startMs, endMs)

    fun observeCategoryTotalsForBook(bookId: String, type: TransactionType, startMs: Long, endMs: Long): Flow<List<CategoryTotal>> =
        transactionDao.observeCategoryTotalsForBook(bookId, type.name, startMs, endMs)

    fun observeAllCategoryTotals(startMs: Long, endMs: Long): Flow<List<CategoryTotal>> =
        transactionDao.observeAllCategoryTotals(startMs, endMs)

    fun observeAllCategoryTotalsForBook(bookId: String, startMs: Long, endMs: Long): Flow<List<CategoryTotal>> =
        transactionDao.observeAllCategoryTotalsForBook(bookId, startMs, endMs)

    fun observeLedgerBooks(): Flow<List<LedgerBookEntity>> = ledgerBookDao.observeAll()

    suspend fun getLedgerBook(bookId: String): LedgerBookEntity? {
        ensureInitialized()
        return ledgerBookDao.getById(bookId)
    }

    suspend fun upsertLedgerBook(book: LedgerBookEntity) {
        ensureInitialized()
        ledgerBookDao.upsert(book)
    }

    suspend fun updateLedgerBookSyncStatus(bookId: String, syncAt: Long, status: String) {
        ledgerBookDao.updateSyncStatus(bookId, syncAt, status)
    }

    suspend fun deleteSharedBookLocally(bookId: String) {
        require(bookId != LedgerBookEntity.PERSONAL_BOOK_ID) { "默认个人账本不可删除" }
        db.withTransaction {
            transactionDao.deleteAllForBook(bookId)
            ledgerBookDao.deleteById(bookId)
        }
    }

    suspend fun hasUnsyncedChangesForBook(bookId: String): Boolean {
        val book = ledgerBookDao.getById(bookId) ?: return false
        if (!book.isShared) return false
        return transactionDao.countModifiedAfter(bookId, book.lastSyncAt) > 0
    }

    suspend fun getAllTransactionsForBookIncludingDeleted(bookId: String): List<TransactionEntity> =
        transactionDao.getAllForBookIncludingDeleted(bookId)

    suspend fun ensureBookSyncUuids(bookId: String, deviceId: String, defaultMemberName: String) {
        db.withTransaction {
            val rows = transactionDao.getAllForBookIncludingDeleted(bookId)
            val nowMs = System.currentTimeMillis()
            for (tx in rows) {
                if (tx.syncUuid.isBlank() || tx.originDeviceId.isBlank()) {
                    transactionDao.update(
                        tx.copy(
                            syncUuid = tx.syncUuid.ifBlank { UUID.randomUUID().toString() },
                            originDeviceId = tx.originDeviceId.ifBlank { deviceId },
                            memberName = tx.memberName.ifBlank { defaultMemberName },
                            updatedAt = maxOf(tx.updatedAt, nowMs)
                        )
                    )
                }
            }
        }
    }

    suspend fun mergeIncomingSyncRecords(
        bookId: String,
        incoming: List<SyncTransactionRecord>
    ): SyncMergeStats {
        ensureInitialized()
        if (incoming.isEmpty()) return SyncMergeStats(0, 0, 0)
        // Deduplicate multiple peer files in-memory first using unified strict total-order LWW comparator
        val bestByUuid = LinkedHashMap<String, SyncTransactionRecord>()
        for (rec in incoming) {
            val prev = bestByUuid[rec.syncUuid]
            if (prev == null || SharedBookMergeEngine.compareSyncRecords(rec, prev) > 0) {
                bestByUuid[rec.syncUuid] = rec
            }
        }

        return db.withTransaction {
            // Guard against concurrent deletion of the shared book (prevents orphan rows)
            if (ledgerBookDao.getById(bookId) == null) return@withTransaction SyncMergeStats(0, 0, 0)

            val allCats = categoryDao.getAll().toMutableList()
            val catByTypeAndName = allCats.associateBy { "${it.type}:${it.name}" }.toMutableMap()
            var inserted = 0
            var updated = 0
            var deleted = 0

            for (rec in bestByUuid.values) {
                val catKey = "${rec.type}:${rec.categoryName}"
                var cat = catByTypeAndName[catKey]
                if (cat == null && rec.categoryName.isNotBlank()) {
                    // Auto-create partner's custom category locally instead of corrupting it to a random category
                    val defaultColor = when (rec.type) {
                        TransactionType.INCOME.name -> 0xFF10B981L
                        TransactionType.TRANSFER.name -> 0xFF64748BL
                        else -> 0xFF2563EBL
                    }
                    categoryDao.insert(
                        CategoryEntity(
                            name = rec.categoryName,
                            type = rec.type,
                            iconKey = "more_horiz",
                            colorHex = defaultColor,
                            sortOrder = allCats.size + 10,
                            isSystem = false
                        )
                    )
                    val created = categoryDao.findByNameAndType(rec.categoryName, rec.type)
                    if (created != null) {
                        cat = created
                        allCats += created
                        catByTypeAndName[catKey] = created
                    }
                }
                val resolvedCat = cat
                    ?: allCats.lastOrNull { it.type == rec.type }
                    ?: allCats.first()

                val existing = transactionDao.findByBookAndSyncUuid(bookId, rec.syncUuid)
                if (existing == null) {
                    val entity = TransactionEntity(
                        amountCents = rec.amountCents,
                        type = rec.type,
                        categoryId = resolvedCat.id,
                        categoryName = resolvedCat.name,
                        merchant = rec.merchant.ifBlank { resolvedCat.name },
                        paymentChannel = rec.paymentChannel,
                        paymentMethod = rec.paymentMethod,
                        note = rec.note,
                        timestamp = rec.timestamp,
                        captureSource = rec.captureSource,
                        rawSummary = "sync:${rec.originDeviceId}",
                        fingerprint = "sync_${bookId}_${rec.syncUuid}",
                        isPinned = rec.isPinned,
                        bookId = bookId,
                        syncUuid = rec.syncUuid,
                        memberName = rec.memberName,
                        originDeviceId = rec.originDeviceId,
                        updatedAt = maxOf(rec.updatedAt, rec.deletedAt),
                        deletedAt = rec.deletedAt
                    )
                    validateTransaction(entity)
                    transactionDao.insert(entity)
                    if (rec.deletedAt == 0L) inserted++
                } else if (SharedBookMergeEngine.shouldIncomingWin(existing, rec)) {
                    val wasActive = existing.deletedAt == 0L
                    val merged = existing.copy(
                        amountCents = rec.amountCents,
                        type = rec.type,
                        categoryId = resolvedCat.id,
                        categoryName = resolvedCat.name,
                        merchant = rec.merchant.ifBlank { resolvedCat.name },
                        paymentChannel = rec.paymentChannel,
                        paymentMethod = rec.paymentMethod,
                        note = rec.note,
                        timestamp = rec.timestamp,
                        captureSource = rec.captureSource,
                        isPinned = rec.isPinned,
                        memberName = rec.memberName.ifBlank { existing.memberName },
                        originDeviceId = rec.originDeviceId,
                        updatedAt = maxOf(rec.updatedAt, rec.deletedAt),
                        deletedAt = rec.deletedAt
                    )
                    validateTransaction(merged)
                    transactionDao.update(merged)
                    if (wasActive && rec.deletedAt > 0L) {
                        deleted++
                    } else if (rec.deletedAt == 0L) {
                        updated++
                    }
                }
            }
            SyncMergeStats(inserted, updated, deleted)
        }
    }

    fun observeRules(): Flow<List<MerchantRuleEntity>> = ruleDao.observeAll()

    fun observeCaptureLogs(): Flow<List<CaptureLogEntity>> = logDao.observeRecent()

    fun observeScheduledBills(): Flow<List<ScheduledBillEntity>> = scheduledBillDao.observeAll()

    suspend fun getEnabledScheduledBills(): List<ScheduledBillEntity> {
        ensureInitialized()
        return scheduledBillDao.getEnabled()
    }

    suspend fun saveScheduledBill(
        existingId: Long?,
        title: String,
        amountCents: Long,
        type: TransactionType,
        category: CategoryEntity,
        channel: PaymentChannel,
        note: String,
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        intervalDays: Int,
        hour: Int,
        minute: Int,
        enabled: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ScheduledBillEntity {
        ensureInitialized()
        val cleanTitle = title.trim().ifBlank { category.name }
        require(amountCents in 1L..MoneyFormat.MAX_AMOUNT_CENTS) { "定时记账金额超出范围" }
        require(hour in 0..23 && minute in 0..59) { "定时时间无效" }
        val safeMask = ScheduledBillPlanner.sanitizeWeekdaysMask(weekdaysMask)
        val safeDay = ScheduledBillPlanner.sanitizeDayOfMonth(dayOfMonth)
        val safeInterval = ScheduledBillPlanner.sanitizeIntervalDays(intervalDays)
        val nowMs = now.toInstant().toEpochMilli()

        return if (existingId == null || existingId == 0L) {
            val nextDate = ScheduledBillPlanner.computeInitialNextTriggerDate(
                frequency = frequency,
                weekdaysMask = safeMask,
                dayOfMonth = safeDay,
                hour = hour,
                minute = minute,
                now = now,
                intervalDays = safeInterval
            ).toString()
            val entity = ScheduledBillEntity(
                title = cleanTitle,
                amountCents = amountCents,
                type = type.name,
                categoryId = category.id,
                categoryName = category.name,
                paymentChannel = channel.name,
                note = note.trim(),
                frequency = frequency.name,
                weekdaysMask = safeMask,
                dayOfMonth = safeDay,
                intervalDays = safeInterval,
                anchorDate = if (frequency == ScheduleFrequency.INTERVAL) nextDate else "",
                hour = hour,
                minute = minute,
                enabled = enabled,
                nextTriggerDate = nextDate,
                lastExecutedDate = "",
                createdAt = nowMs,
                updatedAt = nowMs
            )
            val newId = scheduledBillDao.insert(entity)
            entity.copy(id = newId)
        } else {
            db.withTransaction {
                val old = scheduledBillDao.getById(existingId)
                    ?: throw IllegalArgumentException("该定时任务已被删除")
                val scheduleChanged = ScheduledBillPlanner.isScheduleChanged(
                    old = old,
                    frequency = frequency,
                    weekdaysMask = safeMask,
                    dayOfMonth = safeDay,
                    intervalDays = safeInterval,
                    hour = hour,
                    minute = minute
                )
                val isInterval = frequency == ScheduleFrequency.INTERVAL
                val keptAnchor = if (isInterval && !scheduleChanged) {
                    ScheduledBillPlanner.parseDateOrNull(old.anchorDate)
                        ?: ScheduledBillPlanner.parseDateOrNull(old.nextTriggerDate)
                } else {
                    null
                }
                val parsedNext = ScheduledBillPlanner.parseDateOrNull(old.nextTriggerDate)
                val nextDate = when {
                    !enabled && !scheduleChanged -> old.nextTriggerDate
                    !old.enabled || scheduleChanged || parsedNext == null ->
                        ScheduledBillPlanner.computeInitialNextTriggerDate(
                            frequency = frequency,
                            weekdaysMask = safeMask,
                            dayOfMonth = safeDay,
                            hour = hour,
                            minute = minute,
                            now = now,
                            lastExecutedDate = old.lastExecutedDate,
                            intervalDays = safeInterval,
                            anchorDate = keptAnchor
                        ).toString()
                    else -> old.nextTriggerDate
                }
                val newAnchor = when {
                    !isInterval -> ""
                    keptAnchor != null -> keptAnchor.toString()
                    else -> nextDate
                }
                val updated = old.copy(
                    title = cleanTitle,
                    amountCents = amountCents,
                    type = type.name,
                    categoryId = category.id,
                    categoryName = category.name,
                    paymentChannel = channel.name,
                    note = note.trim(),
                    frequency = frequency.name,
                    weekdaysMask = safeMask,
                    dayOfMonth = safeDay,
                    intervalDays = safeInterval,
                    anchorDate = newAnchor,
                    hour = hour,
                    minute = minute,
                    enabled = enabled,
                    nextTriggerDate = nextDate,
                    updatedAt = nowMs
                )
                scheduledBillDao.update(updated)
                updated
            }
        }
    }

    suspend fun setScheduledBillEnabled(
        id: Long,
        enabled: Boolean,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ScheduledBillEntity? {
        ensureInitialized()
        return db.withTransaction {
            val old = scheduledBillDao.getById(id) ?: return@withTransaction null
            val rule = ScheduledBillPlanner.ruleOfOrNull(old) ?: ScheduledBillPlanner.ruleOf(old)
            val nextDate = if (enabled && !old.enabled) {
                ScheduledBillPlanner.computeInitialNextTriggerDate(
                    rule = rule,
                    hour = old.hour,
                    minute = old.minute,
                    now = now,
                    lastExecutedDate = old.lastExecutedDate
                ).toString()
            } else {
                old.nextTriggerDate
            }
            val anchor = if (rule.frequency == ScheduleFrequency.INTERVAL) {
                rule.anchorDate?.toString() ?: nextDate
            } else {
                old.anchorDate
            }
            val updated = old.copy(
                enabled = enabled,
                nextTriggerDate = nextDate,
                anchorDate = anchor,
                updatedAt = now.toInstant().toEpochMilli()
            )
            scheduledBillDao.update(updated)
            updated
        }
    }

    suspend fun deleteScheduledBill(item: ScheduledBillEntity) {
        scheduledBillDao.delete(item)
    }

    private suspend fun resolveScheduledCategory(task: ScheduledBillEntity): Pair<Long, String> {
        val allCats = categoryDao.getAll()
        val exact = allCats.firstOrNull { it.id == task.categoryId && it.type == task.type }
        if (exact != null) return exact.id to exact.name
        val byName = allCats.firstOrNull { it.name == task.categoryName && it.type == task.type }
        if (byName != null) return byName.id to byName.name
        val fallback = allCats.lastOrNull { it.type == task.type } ?: allCats.first()
        return fallback.id to fallback.name
    }

    suspend fun executeScheduledBillNow(
        id: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ExecutedScheduledBill? {
        ensureInitialized()
        val today = now.toLocalDate()
        val todayStr = today.toString()
        val nowMs = now.toInstant().toEpochMilli()
        val executed = db.withTransaction {
            val latest = scheduledBillDao.getById(id) ?: return@withTransaction null
            val (catId, catName) = resolveScheduledCategory(latest)
            val scheduleLabel = ScheduledBillPlanner.formatScheduleLabel(latest)
            val defaultFp = ScheduledBillPlanner.fingerprint(latest.id, today)
            val fp = if (transactionDao.existsByFingerprint(defaultFp)) {
                "scheduled_manual_${latest.id}_$nowMs"
            } else {
                defaultFp
            }
            val tx = TransactionEntity(
                amountCents = latest.amountCents,
                type = latest.type,
                categoryId = catId,
                categoryName = catName,
                merchant = latest.title.ifBlank { catName },
                paymentChannel = latest.paymentChannel,
                paymentMethod = "定时记账",
                note = latest.note.ifBlank { "定时记账 ($scheduleLabel)" },
                timestamp = nowMs,
                captureSource = CaptureSource.SCHEDULED.name,
                rawSummary = "scheduled:${latest.id}:$todayStr:manual",
                fingerprint = fp
            )
            validateTransaction(tx)
            val insertedId = transactionDao.insert(tx)
            val parsedNext = ScheduledBillPlanner.parseDateOrNull(latest.nextTriggerDate)
            val parsedLast = ScheduledBillPlanner.parseDateOrNull(latest.lastExecutedDate)
                ?.takeIf { !it.isAfter(today) }
            val hasHistoricalBacklog = parsedNext != null && parsedNext.isBefore(today)
            val updatedTask = if (hasHistoricalBacklog) {
                // Preserve auto catch-up cursor when older missed dates still exist;
                // today's default fingerprint prevents duplicating today when catch-up reaches it.
                latest.copy(updatedAt = nowMs)
            } else {
                val nextAfterToday = ScheduledBillPlanner.nextMatchingDateAfter(latest, today).toString()
                val newLast = if (parsedLast == null || parsedLast.isBefore(today)) todayStr else parsedLast.toString()
                val newNext = if (parsedNext == null || !parsedNext.isAfter(today)) nextAfterToday else parsedNext.toString()
                latest.copy(
                    lastExecutedDate = newLast,
                    nextTriggerDate = newNext,
                    updatedAt = nowMs
                )
            }
            scheduledBillDao.update(updatedTask)
            ExecutedScheduledBill(updatedTask, tx.copy(id = insertedId))
        } ?: return null

        notifyListener { it.onTransactionInserted(executed.transaction) }
        runCatching {
            logCapture(
                source = CaptureSource.SCHEDULED.name,
                packageName = "scheduled_bill",
                status = CaptureStatus.RECORDED,
                summary = "手动触发定时任务「${executed.task.title}」¥${MoneyFormat.centsToYuanString(executed.transaction.amountCents)}",
                rawText = "taskId=${executed.task.id}, date=$todayStr, manual=true"
            )
        }
        return executed
    }

    private sealed class DueStepOutcome {
        data object Done : DueStepOutcome()
        data object CursorAdvancedOnly : DueStepOutcome()
        data class Inserted(val item: ExecutedScheduledBill, val dateStr: String) : DueStepOutcome()
    }

    suspend fun executeDueScheduledBills(
        now: ZonedDateTime = ZonedDateTime.now(),
        maxTotalExecutions: Int = 60
    ): ScheduledExecutionReport {
        ensureInitialized()
        val enabledTasks = scheduledBillDao.getEnabled()
        if (enabledTasks.isEmpty()) {
            return ScheduledExecutionReport(emptyList(), emptyList(), hasMoreDue = false)
        }
        val nowMs = now.toInstant().toEpochMilli()
        val today = now.toLocalDate()
        val executedList = mutableListOf<ExecutedScheduledBill>()
        val failedTaskIds = mutableListOf<Long>()
        val globalCap = maxTotalExecutions.coerceAtLeast(1)
        var processedSteps = 0
        var hasMoreDue = false

        for (task in enabledTasks) {
            if (processedSteps >= globalCap) {
                if (ScheduledBillPlanner.firstDueDateOrNull(task, now) != null) {
                    hasMoreDue = true
                    break
                }
                continue
            }
            try {
                var taskSteps = 0
                while (taskSteps < ScheduledBillPlanner.DEFAULT_MAX_CATCH_UP_OCCURRENCES) {
                    if (processedSteps >= globalCap) {
                        val latestCheck = scheduledBillDao.getById(task.id)
                        if (latestCheck != null && ScheduledBillPlanner.firstDueDateOrNull(latestCheck, now) != null) {
                            hasMoreDue = true
                        }
                        break
                    }
                    // Always re-read latest entity and compute dueDate INSIDE Room transaction
                    // to eliminate stale-snapshot races with concurrent edits/pauses.
                    val outcome: DueStepOutcome = db.withTransaction {
                        val latest = scheduledBillDao.getById(task.id) ?: return@withTransaction DueStepOutcome.Done
                        if (!latest.enabled) return@withTransaction DueStepOutcome.Done
                        val rule = ScheduledBillPlanner.ruleOfOrNull(latest)
                            ?: return@withTransaction DueStepOutcome.Done
                        val dueDate = ScheduledBillPlanner.firstDueDateOrNull(latest, now)
                        if (dueDate == null) {
                            // Persist recovered nextTriggerDate if stored cursor was blank/corrupted
                            if (ScheduledBillPlanner.parseDateOrNull(latest.nextTriggerDate) == null) {
                                val recovered = ScheduledBillPlanner.recoverPersistedNextTriggerDate(latest, rule, now).toString()
                                scheduledBillDao.update(latest.copy(nextTriggerDate = recovered, updatedAt = nowMs))
                            }
                            return@withTransaction DueStepOutcome.Done
                        }

                        val dateStr = dueDate.toString()
                        val nextExpected = ScheduledBillPlanner.nextMatchingDateAfter(rule, dueDate).toString()
                        val parsedLast = ScheduledBillPlanner.parseDateOrNull(latest.lastExecutedDate)
                            ?.takeIf { !it.isAfter(today) }
                        if (parsedLast != null && !parsedLast.isBefore(dueDate)) {
                            val parsedNext = ScheduledBillPlanner.parseDateOrNull(latest.nextTriggerDate)
                            val expectedLocal = ScheduledBillPlanner.nextMatchingDateAfter(rule, dueDate)
                            if (parsedNext == null || parsedNext.isBefore(expectedLocal)) {
                                scheduledBillDao.update(latest.copy(nextTriggerDate = nextExpected, updatedAt = nowMs))
                            }
                            return@withTransaction DueStepOutcome.CursorAdvancedOnly
                        }

                        val fp = ScheduledBillPlanner.fingerprint(latest.id, dueDate)
                        val alreadyExists = transactionDao.existsByFingerprint(fp)
                        val updatedTask = latest.copy(
                            lastExecutedDate = dateStr,
                            nextTriggerDate = nextExpected,
                            updatedAt = nowMs
                        )
                        scheduledBillDao.update(updatedTask)
                        if (alreadyExists) {
                            return@withTransaction DueStepOutcome.CursorAdvancedOnly
                        }

                        val (catId, catName) = resolveScheduledCategory(latest)
                        val scheduleLabel = ScheduledBillPlanner.formatScheduleLabel(latest)
                        val triggerMs = ScheduledBillPlanner.triggerDateTime(
                            dueDate, latest.hour, latest.minute, now.zone
                        ).toInstant().toEpochMilli()
                        val tx = TransactionEntity(
                            amountCents = latest.amountCents,
                            type = latest.type,
                            categoryId = catId,
                            categoryName = catName,
                            merchant = latest.title.ifBlank { catName },
                            paymentChannel = latest.paymentChannel,
                            paymentMethod = "定时记账",
                            note = latest.note.ifBlank { "定时记账 ($scheduleLabel)" },
                            timestamp = triggerMs,
                            captureSource = CaptureSource.SCHEDULED.name,
                            rawSummary = "scheduled:${latest.id}:$dateStr",
                            fingerprint = fp
                        )
                        validateTransaction(tx)
                        val insertedId = transactionDao.insert(tx)
                        DueStepOutcome.Inserted(
                            ExecutedScheduledBill(updatedTask, tx.copy(id = insertedId)),
                            dateStr
                        )
                    }

                    when (outcome) {
                        DueStepOutcome.Done -> break
                        DueStepOutcome.CursorAdvancedOnly -> {
                            taskSteps++
                            processedSteps++
                        }
                        is DueStepOutcome.Inserted -> {
                            taskSteps++
                            processedSteps++
                            executedList += outcome.item
                            notifyListener { it.onTransactionInserted(outcome.item.transaction) }
                            runCatching {
                                logCapture(
                                    source = CaptureSource.SCHEDULED.name,
                                    packageName = "scheduled_bill",
                                    status = CaptureStatus.RECORDED,
                                    summary = "定时入账「${outcome.item.task.title}」¥${MoneyFormat.centsToYuanString(outcome.item.transaction.amountCents)} (${outcome.dateStr})",
                                    rawText = "taskId=${outcome.item.task.id}, date=${outcome.dateStr}, schedule=${ScheduledBillPlanner.formatScheduleLabel(outcome.item.task)}"
                                )
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                android.util.Log.e("LedgerRepository", "定时任务执行失败 taskId=${task.id}", e)
                failedTaskIds += task.id
            }
        }
        return ScheduledExecutionReport(
            executed = executedList,
            failedTaskIds = failedTaskIds,
            hasMoreDue = hasMoreDue
        )
    }

    fun observeChatSessions(): Flow<List<AiChatSessionEntity>> = chatDao.observeSessions()

    suspend fun getChatSession(sessionId: String): AiChatSessionEntity? = chatDao.getSession(sessionId)

    suspend fun getChatMessages(sessionId: String): List<AiChatMessageEntity> =
        chatDao.getMessagesForSession(sessionId)

    suspend fun upsertChatSession(session: AiChatSessionEntity) = chatDao.upsertSession(session)

    suspend fun upsertChatMessage(message: AiChatMessageEntity) = chatDao.upsertMessage(message)

    suspend fun updateChatSessionMode(sessionId: String, mode: AiAssistantMode) =
        chatDao.updateSessionMode(sessionId, mode.name, System.currentTimeMillis())

    suspend fun updateChatSessionMeta(sessionId: String, title: String, messageCount: Int) =
        chatDao.updateSessionMeta(sessionId, title, System.currentTimeMillis(), messageCount)

    suspend fun deleteChatSession(sessionId: String) = chatDao.deleteSession(sessionId)

    suspend fun deleteAllChatSessions() = chatDao.deleteAllSessions()

    suspend fun getAllTransactions(): List<TransactionEntity> = transactionDao.getAll()

    suspend fun findPotentialDuplicateTransactions(
        transactions: List<TransactionEntity>,
        windowMs: Long = 10 * 60_000L
    ): List<Pair<TransactionEntity, TransactionEntity>> = withContext(Dispatchers.Default) {
        // Bucket by (type, amountCents) first to avoid O(N^2) work on UI thread,
        // sort ascending by (timestamp, id) so Pair.first is ALWAYS the EARLIER kept record
        // and Pair.second is ALWAYS the LATER duplicate to delete!
        val pairs = mutableListOf<Pair<TransactionEntity, TransactionEntity>>()
        val grouped = transactions.groupBy { it.type to it.amountCents }
        for ((_, bucket) in grouped) {
            if (bucket.size < 2) continue
            val sorted = bucket.sortedWith(compareBy<TransactionEntity> { it.timestamp }.thenBy { it.id })
            val normalized = sorted.map { normalizeMerchant(it.merchant) }
            val markedDup = BooleanArray(sorted.size)
            for (i in sorted.indices) {
                if (markedDup[i]) continue
                val keep = sorted[i]
                val normA = normalized[i]
                if (normA.isBlank() || isGenericMerchant(normA)) continue
                for (j in (i + 1) until sorted.size) {
                    val dup = sorted[j]
                    if (dup.timestamp - keep.timestamp > windowMs) break
                    if (markedDup[j]) continue
                    val normB = normalized[j]
                    if (normB.isBlank() || isGenericMerchant(normB)) continue
                    // Do NOT flag two bills as duplicates if they have distinct explicit branch suffixes (e.g. 东门店 vs 西门店)
                    // or distinct explicit order tokens (e.g. A10001 vs B20002)!
                    val branchA = BRANCH_SUFFIX_REGEX.find(keep.merchant.trim())?.value?.lowercase()
                    val branchB = BRANCH_SUFFIX_REGEX.find(dup.merchant.trim())?.value?.lowercase()
                    if (!branchA.isNullOrBlank() && !branchB.isNullOrBlank() && branchA != branchB) continue
                    val orderA = com.pocket.autoledger.parser.BillDeduplicator.extractOrderToken(keep.rawSummary)
                    val orderB = com.pocket.autoledger.parser.BillDeduplicator.extractOrderToken(dup.rawSummary)
                    if (orderA != null && orderB != null && orderA != orderB) continue
                    val similarMerchant = normA.equals(normB, ignoreCase = true) ||
                        (normA.length >= 2 && normB.contains(normA, ignoreCase = true)) ||
                        (normB.length >= 2 && normA.contains(normB, ignoreCase = true))
                    if (similarMerchant) {
                        pairs += keep to dup
                        markedDup[j] = true
                    }
                }
            }
        }
        pairs
    }

    suspend fun getAllCategories(): List<CategoryEntity> {
        ensureInitialized()
        return categoryDao.getAll()
    }

    suspend fun getCategoriesByType(type: TransactionType): List<CategoryEntity> {
        ensureInitialized()
        return categoryDao.getByType(type.name)
    }

    suspend fun addCategory(name: String, type: TransactionType, iconKey: String, colorHex: Long): Long {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return -1L
        return categoryDao.insert(
            CategoryEntity(
                name = trimmed,
                type = type.name,
                iconKey = iconKey,
                colorHex = colorHex,
                sortOrder = 50,
                isSystem = false
            )
        )
    }

    suspend fun deleteCategory(category: CategoryEntity) {
        if (!category.isSystem) {
            categoryDao.delete(category)
        }
    }

    private fun validateTransaction(transaction: TransactionEntity) {
        require(transaction.amountCents in 1L..MoneyFormat.MAX_AMOUNT_CENTS) {
            "账单金额超出范围"
        }
        require(TransactionType.entries.any { it.name == transaction.type }) {
            "无效的账单类型：${transaction.type}"
        }
    }

    private suspend fun notifyListener(block: suspend (LedgerChangeListener) -> Unit) {
        val listener = changeListener ?: return
        try {
            block(listener)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            android.util.Log.w("LedgerRepository", "账单变更通知失败", e)
        }
    }

    suspend fun insertTransaction(transaction: TransactionEntity): Long {
        require(transaction.id == 0L) { "新增账单不能指定主键" }
        val nowMs = System.currentTimeMillis()
        val targetBookId = transaction.bookId.ifBlank { LedgerBookEntity.PERSONAL_BOOK_ID }
        val targetSyncUuid = transaction.syncUuid.ifBlank { UUID.randomUUID().toString() }
        val normalized = transaction.copy(
            bookId = targetBookId,
            syncUuid = targetSyncUuid,
            updatedAt = nowMs,
            deletedAt = 0L
        )
        validateTransaction(normalized)
        val insertedId = db.withTransaction {
            if (targetBookId != LedgerBookEntity.PERSONAL_BOOK_ID) {
                require(ledgerBookDao.getById(targetBookId) != null) { "目标共享账本已不存在" }
                val dup = transactionDao.findByBookAndSyncUuid(targetBookId, targetSyncUuid)
                if (dup != null) return@withTransaction dup.id
            }
            transactionDao.insert(normalized)
        }
        val persisted = normalized.copy(id = insertedId)
        notifyListener { it.onTransactionInserted(persisted) }
        return insertedId
    }

    suspend fun updateTransaction(
        transaction: TransactionEntity,
        learnMerchant: Boolean = true,
        actorDeviceId: String = ""
    ) {
        val nowMs = System.currentTimeMillis()
        validateTransaction(transaction)
        val change = db.withTransaction {
            val old = transactionDao.getById(transaction.id) ?: return@withTransaction null
            check(old.deletedAt == 0L) { "该账单已被删除，无法继续编辑" }
            // Preserve immutable sync identity (bookId / syncUuid / memberName / deletedAt) strictly from DB row
            val normalized = old.copy(
                amountCents = transaction.amountCents,
                type = transaction.type,
                categoryId = transaction.categoryId,
                categoryName = transaction.categoryName,
                merchant = transaction.merchant,
                paymentChannel = transaction.paymentChannel,
                paymentMethod = transaction.paymentMethod,
                note = transaction.note,
                timestamp = transaction.timestamp,
                isPinned = transaction.isPinned,
                bookId = old.bookId.ifBlank { LedgerBookEntity.PERSONAL_BOOK_ID },
                syncUuid = old.syncUuid.ifBlank { UUID.randomUUID().toString() },
                originDeviceId = actorDeviceId.ifBlank { old.originDeviceId },
                updatedAt = maxOf(nowMs, old.updatedAt + 1L),
                deletedAt = 0L
            )
            transactionDao.update(normalized)
            if (learnMerchant && normalized.merchant.isNotBlank()) {
                learnMerchantRule(
                    merchant = normalized.merchant,
                    categoryId = normalized.categoryId,
                    categoryName = normalized.categoryName,
                    type = TransactionType.valueOf(normalized.type),
                    source = RuleSource.USER_LEARNED
                )
            }
            old to normalized
        } ?: return
        notifyListener { it.onTransactionUpdated(change.first, change.second) }
    }

    suspend fun updateTransactionPinned(id: Long, isPinned: Boolean) {
        transactionDao.setPinned(id, isPinned)
    }

    suspend fun setTransactionPinned(id: Long, pinned: Boolean) {
        updateTransactionPinned(id, pinned)
    }

    suspend fun mergeTransactionMetadata(
        id: Long,
        merchant: String? = null,
        paymentMethod: String? = null,
        paymentChannel: String? = null,
        categoryId: Long? = null,
        categoryName: String? = null,
        rawSummary: String? = null
    ): Boolean {
        require((categoryId == null) == (categoryName == null)) {
            "分类编号和分类名称必须同时更新"
        }
        val change = db.withTransaction {
            val old = transactionDao.getById(id) ?: return@withTransaction null
            val rows = transactionDao.mergeTransactionMetadata(
                id = id,
                merchant = merchant,
                paymentMethod = paymentMethod,
                paymentChannel = paymentChannel,
                categoryId = categoryId,
                categoryName = categoryName,
                rawSummary = rawSummary
            )
            if (rows <= 0) return@withTransaction null
            val updated = transactionDao.getById(id) ?: return@withTransaction null
            old to updated
        } ?: return false
        if (change.first != change.second) {
            notifyListener { it.onTransactionUpdated(change.first, change.second) }
        }
        return true
    }

    suspend fun deleteTransaction(transaction: TransactionEntity, actorDeviceId: String = "") {
        val deletedRow = db.withTransaction {
            val persisted = transactionDao.getById(transaction.id) ?: return@withTransaction null
            if (persisted.deletedAt > 0L) return@withTransaction null
            if (persisted.bookId != LedgerBookEntity.PERSONAL_BOOK_ID) {
                val deletedAt = maxOf(System.currentTimeMillis(), persisted.updatedAt + 1L)
                val affected = transactionDao.markSoftDeleted(
                    id = persisted.id,
                    deletedAt = deletedAt,
                    deviceId = actorDeviceId.ifBlank { persisted.originDeviceId }
                )
                if (affected > 0) persisted else null
            } else {
                transactionDao.delete(persisted)
                persisted
            }
        } ?: return
        notifyListener { it.onTransactionDeleted(deletedRow) }
    }

    suspend fun getTransactionById(id: Long): TransactionEntity? = transactionDao.getById(id)

    suspend fun findRecentDuplicate(fingerprint: String, windowMs: Long = 15_000L): TransactionEntity? {
        if (fingerprint.isBlank()) return null
        val since = System.currentTimeMillis() - windowMs
        return transactionDao.findRecentByFingerprint(fingerprint, since)
    }

    suspend fun findRecentDuplicates(
        fingerprint: String,
        windowMs: Long = 20_000L,
        referenceTimestamp: Long = System.currentTimeMillis()
    ): List<TransactionEntity> {
        if (fingerprint.isBlank()) return emptyList()
        return transactionDao.findRecentListByFingerprint(
            fingerprint = fingerprint,
            minMs = referenceTimestamp - windowMs,
            maxMs = referenceTimestamp + windowMs
        )
    }

    suspend fun findRecentByAmountAndType(
        type: TransactionType,
        amountCents: Long,
        windowMs: Long = 15_000L
    ): TransactionEntity? {
        val since = System.currentTimeMillis() - windowMs
        return transactionDao.findRecentByAmountAndType(type.name, amountCents, since)
    }

    suspend fun findRecentListByAmountAndType(
        type: TransactionType,
        amountCents: Long,
        windowMs: Long = 20_000L,
        referenceTimestamp: Long = System.currentTimeMillis()
    ): List<TransactionEntity> {
        return transactionDao.findRecentListByAmountAndType(
            type = type.name,
            amountCents = amountCents,
            minMs = referenceTimestamp - windowMs,
            maxMs = referenceTimestamp + windowMs
        )
    }

    suspend fun getRulesForType(type: TransactionType): List<MerchantRuleEntity> {
        ensureInitialized()
        return ruleDao.getByType(type.name)
    }

    suspend fun recordRuleHit(ruleId: Long) {
        ruleDao.incrementHit(ruleId)
    }

    private fun validateRulePattern(keyword: String, mode: String) {
        require(keyword.isNotBlank()) { "规则关键词不能为空" }
        require(RuleMatchMode.entries.any { it.name == mode }) { "未知规则匹配模式" }
        if (mode != RuleMatchMode.REGEX.name) return
        require(keyword.length <= 256) { "正则规则过长" }

        val groups = ArrayList<Boolean>()
        var inClass = false
        var lastComplexGroup = false
        var i = 0
        while (i < keyword.length) {
            val c = keyword[i++]
            when {
                c == '\\' -> {
                    require(i < keyword.length) { "正则转义不完整" }
                    val escaped = keyword[i++]
                    require(escaped !in '1'..'9' && escaped !in "kQE") {
                        "不支持反向引用或引用块"
                    }
                    lastComplexGroup = false
                }
                inClass -> {
                    require(c != '[') { "不支持嵌套字符类" }
                    if (c == ']') inClass = false
                }
                c == '[' -> {
                    inClass = true
                    lastComplexGroup = false
                }
                c == '(' -> {
                    require(keyword.getOrNull(i) != '?') { "不支持扩展分组" }
                    groups.add(false)
                    lastComplexGroup = false
                }
                c == ')' -> {
                    require(groups.isNotEmpty()) { "正则括号不匹配" }
                    lastComplexGroup = groups.removeAt(groups.lastIndex)
                    if (lastComplexGroup && groups.isNotEmpty()) groups[groups.lastIndex] = true
                }
                c in "*+?{" -> {
                    require(!lastComplexGroup) { "不支持嵌套重复或重复分支组" }
                    if (groups.isNotEmpty()) groups[groups.lastIndex] = true
                    lastComplexGroup = false
                }
                else -> {
                    if (c == '|' && groups.isNotEmpty()) groups[groups.lastIndex] = true
                    lastComplexGroup = false
                }
            }
        }
        require(!inClass && groups.isEmpty()) { "正则分组或字符类不完整" }
        try {
            java.util.regex.Pattern.compile(keyword)
        } catch (e: java.util.regex.PatternSyntaxException) {
            throw IllegalArgumentException("正则表达式无效", e)
        }
    }

    suspend fun saveRule(rule: MerchantRuleEntity): Boolean {
        validateRulePattern(rule.keyword, rule.matchMode)
        require(TransactionType.entries.any { it.name == rule.transactionType }) {
            "未知规则交易类型"
        }
        require(RuleSource.entries.any { it.name == rule.source }) { "未知规则来源" }
        return db.withTransaction {
            if (rule.source == RuleSource.AI_LEARNED.name &&
                ruleDao.hasProtectedUserRule(
                    rule.id, rule.transactionType, rule.keyword, RuleSource.USER_LEARNED.name
                )
            ) {
                false
            } else {
                ruleDao.upsert(rule)
                true
            }
        }
    }

    suspend fun learnMerchantRule(
        merchant: String,
        categoryId: Long,
        categoryName: String,
        type: TransactionType,
        source: RuleSource = RuleSource.USER_LEARNED
    ) {
        val normalized = normalizeMerchant(merchant)
        if (normalized.length < 2 || isGenericMerchant(normalized)) return
        val priority = when (source) {
            RuleSource.USER_LEARNED -> 100
            RuleSource.AI_LEARNED -> 80
            RuleSource.BUILTIN -> 50
        }
        saveRule(
            MerchantRuleEntity(
                keyword = normalized,
                matchMode = RuleMatchMode.EXACT_MERCHANT.name,
                categoryId = categoryId,
                categoryName = categoryName,
                transactionType = type.name,
                priority = priority,
                source = source.name,
                hitCount = 1,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun addCustomRule(
        keyword: String,
        matchMode: RuleMatchMode,
        category: CategoryEntity
    ) {
        val clean = keyword.trim()
        if (clean.isEmpty()) return
        saveRule(
            MerchantRuleEntity(
                keyword = clean,
                matchMode = matchMode.name,
                categoryId = category.id,
                categoryName = category.name,
                transactionType = category.type,
                priority = 95,
                source = RuleSource.USER_LEARNED.name,
                hitCount = 0,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteRule(rule: MerchantRuleEntity) {
        ruleDao.delete(rule)
    }

    suspend fun logCapture(
        source: String,
        packageName: String,
        status: CaptureStatus,
        summary: String,
        rawText: String
    ) {
        logDao.insert(
            CaptureLogEntity(
                source = source,
                packageName = packageName,
                status = status.name,
                summary = summary,
                rawText = rawText.take(4000)
            )
        )
        logDao.trimOld()
    }

    suspend fun clearLogs() {
        logDao.clearAll()
    }

    suspend fun exportCsv(): String {
        val list = transactionDao.getAll()
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val sb = StringBuilder()
        // UTF-8 BOM for Microsoft Excel compatibility on Windows
        sb.append('\uFEFF')
        sb.appendLine("时间,类型,分类,金额(元),商户/对象,支付渠道,支付方式,来源,备注")
        for (tx in list) {
            val typeLabel = TransactionType.fromName(tx.type).label
            val channelLabel = PaymentChannel.fromName(tx.paymentChannel).label
            val cols = listOf(
                sdf.format(Date(tx.timestamp)),
                typeLabel,
                tx.categoryName,
                MoneyFormat.centsToYuanString(tx.amountCents),
                tx.merchant,
                channelLabel,
                tx.paymentMethod,
                tx.captureSource,
                tx.note
            )
            sb.appendLine(cols.joinToString(",") { escapeCsv(it) })
        }
        return sb.toString()
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        // Capture categories, rules, transactions, and scheduled bills inside ONE read transaction
        data class BackupSnapshot(
            val cats: List<CategoryEntity>,
            val rules: List<MerchantRuleEntity>,
            val txs: List<TransactionEntity>,
            val scheduled: List<ScheduledBillEntity>
        )
        val snap = db.withTransaction {
            BackupSnapshot(
                categoryDao.getAll(),
                ruleDao.getAll().filter { it.source != RuleSource.BUILTIN.name },
                transactionDao.getAll(),
                scheduledBillDao.getAll()
            )
        }
        val (cats, rules, txs, scheduled) = snap
        val root = JSONObject()
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())

        val catsArr = JSONArray()
        cats.forEach { c ->
            catsArr.put(
                JSONObject()
                    .put("name", c.name)
                    .put("type", c.type)
                    .put("iconKey", c.iconKey)
                    .put("colorHex", c.colorHex)
                    .put("sortOrder", c.sortOrder)
                    .put("isSystem", c.isSystem)
            )
        }
        root.put("categories", catsArr)

        val rulesArr = JSONArray()
        rules.forEach { r ->
            rulesArr.put(
                JSONObject()
                    .put("keyword", r.keyword)
                    .put("matchMode", r.matchMode)
                    .put("categoryName", r.categoryName)
                    .put("transactionType", r.transactionType)
                    .put("priority", r.priority)
                    .put("source", r.source)
                    .put("hitCount", r.hitCount)
            )
        }
        root.put("rules", rulesArr)

        val txArr = JSONArray()
        txs.forEach { t ->
            txArr.put(
                JSONObject()
                    .put("amountCents", t.amountCents)
                    .put("type", t.type)
                    .put("categoryName", t.categoryName)
                    .put("merchant", t.merchant)
                    .put("paymentChannel", t.paymentChannel)
                    .put("paymentMethod", t.paymentMethod)
                    .put("note", t.note)
                    .put("timestamp", t.timestamp)
                    .put("captureSource", t.captureSource)
                    .put("rawSummary", t.rawSummary)
                    .put("fingerprint", t.fingerprint)
                    .put("isPinned", t.isPinned)
            )
        }
        root.put("transactions", txArr)

        val scheduledArr = JSONArray()
        scheduled.forEach { s ->
            scheduledArr.put(
                JSONObject()
                    .put("title", s.title)
                    .put("amountCents", s.amountCents)
                    .put("type", s.type)
                    .put("categoryName", s.categoryName)
                    .put("paymentChannel", s.paymentChannel)
                    .put("note", s.note)
                    .put("frequency", s.frequency)
                    .put("weekdaysMask", s.weekdaysMask)
                    .put("dayOfMonth", s.dayOfMonth)
                    .put("intervalDays", s.intervalDays)
                    .put("anchorDate", s.anchorDate)
                    .put("hour", s.hour)
                    .put("minute", s.minute)
                    .put("enabled", s.enabled)
                    .put("nextTriggerDate", s.nextTriggerDate)
                    .put("lastExecutedDate", s.lastExecutedDate)
            )
        }
        root.put("scheduledBills", scheduledArr)

        root.toString(2)
    }

    suspend fun importBackupJson(jsonStr: String): Pair<Int, Int> = withContext(Dispatchers.IO) {
        ensureInitialized()
        val root = JSONObject(jsonStr.trim())
        if (!root.has("transactions") && !root.has("categories") && !root.has("rules")) {
            throw IllegalArgumentException("备份文件格式无效：缺少 categories/rules/transactions 字段")
        }
        val validTypes = TransactionType.entries.map { it.name }.toSet()

        val parsedCats = mutableListOf<CategoryEntity>()
        if (root.has("categories") && !root.isNull("categories")) {
            val catsArr = root.optJSONArray("categories")
                ?: throw IllegalArgumentException("categories 字段类型错误，应为数组")
            for (i in 0 until catsArr.length()) {
                val obj = catsArr.getJSONObject(i)
                val name = obj.getString("name").trim()
                val type = obj.getString("type").trim().uppercase()
                if (name.isBlank() || type !in validTypes) {
                    throw IllegalArgumentException("第 ${i + 1} 条分类数据无效")
                }
                parsedCats += CategoryEntity(
                    name = name,
                    type = type,
                    iconKey = obj.optString("iconKey", "more_horiz"),
                    colorHex = obj.optLong("colorHex", 0xFF546E7A),
                    sortOrder = obj.optInt("sortOrder", 50),
                    isSystem = obj.optBoolean("isSystem", false)
                )
            }
        }

        data class RawRule(
            val keyword: String,
            val matchMode: String,
            val catName: String,
            val type: String,
            val priority: Int,
            val source: String,
            val hitCount: Int
        )
        val parsedRules = mutableListOf<RawRule>()
        if (root.has("rules") && !root.isNull("rules")) {
            val rulesArr = root.optJSONArray("rules")
                ?: throw IllegalArgumentException("rules 字段类型错误，应为数组")
            for (i in 0 until rulesArr.length()) {
                val obj = rulesArr.getJSONObject(i)
                val type = obj.getString("transactionType").trim().uppercase()
                val keyword = obj.getString("keyword").trim()
                if (keyword.isBlank() || type !in validTypes) continue
                parsedRules += RawRule(
                    keyword = keyword,
                    matchMode = obj.optString("matchMode", RuleMatchMode.EXACT_MERCHANT.name),
                    catName = obj.getString("categoryName").trim(),
                    type = type,
                    priority = obj.optInt("priority", 95),
                    source = obj.optString("source", RuleSource.USER_LEARNED.name),
                    hitCount = obj.optInt("hitCount", 1)
                )
            }
        }

        data class RawTx(
            val amountCents: Long,
            val type: String,
            val catName: String,
            val merchant: String,
            val paymentChannel: String,
            val paymentMethod: String,
            val note: String,
            val timestamp: Long,
            val captureSource: String,
            val rawSummary: String,
            val fingerprint: String,
            val isPinned: Boolean
        )
        val parsedTxs = mutableListOf<RawTx>()
        if (root.has("transactions") && !root.isNull("transactions")) {
            val txArr = root.optJSONArray("transactions")
                ?: throw IllegalArgumentException("transactions 字段类型错误，应为数组")
            for (i in 0 until txArr.length()) {
                val obj = txArr.getJSONObject(i)
                val type = obj.getString("type").trim().uppercase()
                if (type !in validTypes) {
                    throw IllegalArgumentException("第 ${i + 1} 笔账单类型无效：$type")
                }
                if (!obj.has("amountCents") || obj.isNull("amountCents")) {
                    throw IllegalArgumentException("第 ${i + 1} 笔账单缺少金额字段")
                }
                val rawAmt = obj.opt("amountCents")
                val amountCents = when (rawAmt) {
                    is Int -> rawAmt.toLong()
                    is Long -> rawAmt
                    is Number -> {
                        val bd = runCatching { java.math.BigDecimal(rawAmt.toString()) }.getOrNull()
                            ?: throw IllegalArgumentException("第 ${i + 1} 笔账单金额格式无效")
                        if (bd.stripTrailingZeros().scale() > 0) {
                            throw IllegalArgumentException("第 ${i + 1} 笔账单金额分值必须为整数")
                        }
                        runCatching { bd.longValueExact() }.getOrElse {
                            throw IllegalArgumentException("第 ${i + 1} 笔账单金额超出范围")
                        }
                    }
                    else -> throw IllegalArgumentException("第 ${i + 1} 笔账单金额类型无效")
                }
                if (amountCents !in 1L..MoneyFormat.MAX_AMOUNT_CENTS) {
                    throw IllegalArgumentException("第 ${i + 1} 笔账单金额超出范围")
                }
                val ts = obj.optLong("timestamp", -1L)
                if (ts <= 0L) {
                    throw IllegalArgumentException("第 ${i + 1} 笔账单缺少有效时间戳")
                }
                parsedTxs += RawTx(
                    amountCents = amountCents,
                    type = type,
                    catName = obj.optString("categoryName", "").trim(),
                    merchant = obj.optString("merchant", ""),
                    paymentChannel = obj.optString("paymentChannel", PaymentChannel.OTHER.name),
                    paymentMethod = obj.optString("paymentMethod", ""),
                    note = obj.optString("note", ""),
                    timestamp = ts,
                    captureSource = obj.optString("captureSource", "MANUAL"),
                    rawSummary = obj.optString("rawSummary", ""),
                    fingerprint = obj.optString("fingerprint", ""),
                    isPinned = obj.optBoolean("isPinned", false)
                )
            }
        }

        data class RawScheduled(
            val title: String,
            val amountCents: Long,
            val type: String,
            val catName: String,
            val paymentChannel: String,
            val note: String,
            val frequency: String,
            val weekdaysMask: Int,
            val dayOfMonth: Int,
            val intervalDays: Int,
            val anchorDate: String,
            val hour: Int,
            val minute: Int,
            val enabled: Boolean,
            val nextTriggerDate: String,
            val lastExecutedDate: String
        )
        val parsedScheduled = mutableListOf<RawScheduled>()
        if (root.has("scheduledBills") && !root.isNull("scheduledBills")) {
            val sArr = root.optJSONArray("scheduledBills")
                ?: throw IllegalArgumentException("scheduledBills 字段类型错误，应为数组")
            for (i in 0 until sArr.length()) {
                val obj = sArr.getJSONObject(i)
                val type = obj.optString("type", "").trim().uppercase()
                val amt = obj.optLong("amountCents", -1L)
                val h = obj.optInt("hour", -1)
                val m = obj.optInt("minute", -1)
                val title = obj.optString("title", "").trim()
                if (type !in validTypes || amt !in 1L..MoneyFormat.MAX_AMOUNT_CENTS || h !in 0..23 || m !in 0..59) {
                    continue
                }
                val rawFreq = obj.optString("frequency", ScheduleFrequency.DAILY.name)
                val freq = ScheduleFrequency.fromNameOrNull(rawFreq) ?: continue
                parsedScheduled += RawScheduled(
                    title = title,
                    amountCents = amt,
                    type = type,
                    catName = obj.optString("categoryName", "").trim(),
                    paymentChannel = obj.optString("paymentChannel", PaymentChannel.OTHER.name),
                    note = obj.optString("note", "").trim(),
                    frequency = freq.name,
                    weekdaysMask = ScheduledBillPlanner.sanitizeWeekdaysMask(obj.optInt("weekdaysMask", 1)),
                    dayOfMonth = ScheduledBillPlanner.sanitizeDayOfMonth(obj.optInt("dayOfMonth", 1)),
                    intervalDays = ScheduledBillPlanner.sanitizeIntervalDays(obj.optInt("intervalDays", ScheduledBillPlanner.MIN_INTERVAL_DAYS)),
                    anchorDate = obj.optString("anchorDate", "").trim(),
                    hour = h,
                    minute = m,
                    enabled = obj.optBoolean("enabled", true),
                    nextTriggerDate = obj.optString("nextTriggerDate", "").trim(),
                    lastExecutedDate = obj.optString("lastExecutedDate", "").trim()
                )
            }
        }

        // Write atomically in ONE Room transaction so partial errors never leave half-imported data
        db.withTransaction {
            parsedCats.forEach { categoryDao.insert(it) }
            val allCats = categoryDao.getAll().associateBy { "${it.type}:${it.name}" }

            var importedRules = 0
            for (r in parsedRules) {
                val cat = allCats["${r.type}:${r.catName}"] ?: continue
                // Isolate incompatible legacy regex rules so old backups still restore all bills cleanly
                val saved = runCatching {
                    saveRule(
                        MerchantRuleEntity(
                            keyword = r.keyword,
                            matchMode = r.matchMode,
                            categoryId = cat.id,
                            categoryName = cat.name,
                            transactionType = r.type,
                            priority = r.priority,
                            source = r.source,
                            hitCount = r.hitCount
                        )
                    )
                }.getOrDefault(false)
                if (saved) importedRules++
            }

            data class TxDedupKey(
                val timestamp: Long,
                val type: String,
                val amountCents: Long,
                val merchant: String,
                val paymentChannel: String,
                val note: String
            )

            val existingCounts = HashMap<TxDedupKey, Int>()
            transactionDao.getAll().forEach { ex ->
                val key = TxDedupKey(ex.timestamp, ex.type, ex.amountCents, ex.merchant, ex.paymentChannel, ex.note)
                existingCounts[key] = (existingCounts[key] ?: 0) + 1
            }

            var importedTx = 0
            for (t in parsedTxs) {
                val key = TxDedupKey(t.timestamp, t.type, t.amountCents, t.merchant, t.paymentChannel, t.note)
                val existingRem = existingCounts[key] ?: 0
                if (existingRem > 0) {
                    existingCounts[key] = existingRem - 1
                    continue
                }
                val sameTypeFallback = allCats.values.lastOrNull { it.type == t.type }
                    ?: throw IllegalStateException("缺少类型 ${t.type} 的默认分类")
                val cat = allCats["${t.type}:${t.catName}"] ?: sameTypeFallback
                transactionDao.insert(
                    TransactionEntity(
                        amountCents = t.amountCents,
                        type = t.type,
                        categoryId = cat.id,
                        categoryName = cat.name,
                        merchant = t.merchant,
                        paymentChannel = t.paymentChannel,
                        paymentMethod = t.paymentMethod,
                        note = t.note,
                        timestamp = t.timestamp,
                        captureSource = t.captureSource,
                        rawSummary = t.rawSummary,
                        fingerprint = t.fingerprint,
                        isPinned = t.isPinned
                    )
                )
                importedTx++
            }

            if (parsedScheduled.isNotEmpty()) {
                data class SchedDedupKey(
                    val title: String,
                    val type: String,
                    val amountCents: Long,
                    val categoryName: String,
                    val note: String,
                    val frequency: String,
                    val weekdaysMask: Int,
                    val dayOfMonth: Int,
                    val intervalDays: Int,
                    val anchorDate: String,
                    val hour: Int,
                    val minute: Int,
                    val paymentChannel: String
                )
                val existingSchedCounts = HashMap<SchedDedupKey, Int>()
                scheduledBillDao.getAll().forEach {
                    val key = SchedDedupKey(
                        it.title, it.type, it.amountCents, it.categoryName, it.note,
                        it.frequency, it.weekdaysMask, it.dayOfMonth, it.intervalDays, it.anchorDate,
                        it.hour, it.minute, it.paymentChannel
                    )
                    existingSchedCounts[key] = (existingSchedCounts[key] ?: 0) + 1
                }
                val nowZoned = ZonedDateTime.now()
                val today = nowZoned.toLocalDate()
                val nowMs = nowZoned.toInstant().toEpochMilli()
                for (s in parsedScheduled) {
                    val sameTypeFallback = allCats.values.lastOrNull { it.type == s.type } ?: continue
                    val cat = allCats["${s.type}:${s.catName}"] ?: sameTypeFallback
                    val resolvedTitle = s.title.ifBlank { cat.name }
                    val freq = ScheduleFrequency.fromNameOrNull(s.frequency) ?: continue
                    val parsedAnchor = if (freq == ScheduleFrequency.INTERVAL) {
                        ScheduledBillPlanner.parseDateOrNull(s.anchorDate)
                    } else {
                        null
                    }
                    // Validate & normalize lastExecutedDate: reject malformed or future dates so schedule can never stall
                    val normalizedLast = ScheduledBillPlanner.parseDateOrNull(s.lastExecutedDate)
                        ?.takeIf { !it.isAfter(today) }
                        ?.toString()
                        .orEmpty()
                    val ruleForRestore = ScheduledBillPlanner.ruleOf(
                        frequency = freq,
                        weekdaysMask = s.weekdaysMask,
                        dayOfMonth = s.dayOfMonth,
                        intervalDays = s.intervalDays,
                        anchorDate = parsedAnchor
                    )
                    val parsedRestoredNext = ScheduledBillPlanner.parseDateOrNull(s.nextTriggerDate)
                    val parsedLastDate = ScheduledBillPlanner.parseDateOrNull(normalizedLast)
                    val restoredNextValid = parsedRestoredNext != null &&
                        ScheduledBillPlanner.matchesDate(ruleForRestore, parsedRestoredNext) &&
                        (parsedLastDate == null || parsedRestoredNext.isAfter(parsedLastDate))
                    val nextDate = if (restoredNextValid) {
                        parsedRestoredNext!!.toString()
                    } else {
                        ScheduledBillPlanner.computeInitialNextTriggerDate(
                            rule = ruleForRestore,
                            hour = s.hour,
                            minute = s.minute,
                            now = nowZoned,
                            lastExecutedDate = normalizedLast
                        ).toString()
                    }
                    val resolvedAnchor = when {
                        freq != ScheduleFrequency.INTERVAL -> ""
                        parsedAnchor != null -> parsedAnchor.toString()
                        else -> nextDate
                    }
                    val key = SchedDedupKey(
                        resolvedTitle, s.type, s.amountCents, cat.name, s.note,
                        s.frequency, s.weekdaysMask, s.dayOfMonth, s.intervalDays, resolvedAnchor,
                        s.hour, s.minute, s.paymentChannel
                    )
                    val remaining = existingSchedCounts[key] ?: 0
                    if (remaining > 0) {
                        existingSchedCounts[key] = remaining - 1
                        continue
                    }
                    scheduledBillDao.insert(
                        ScheduledBillEntity(
                            title = resolvedTitle,
                            amountCents = s.amountCents,
                            type = s.type,
                            categoryId = cat.id,
                            categoryName = cat.name,
                            paymentChannel = s.paymentChannel,
                            note = s.note,
                            frequency = s.frequency,
                            weekdaysMask = s.weekdaysMask,
                            dayOfMonth = s.dayOfMonth,
                            intervalDays = s.intervalDays,
                            anchorDate = resolvedAnchor,
                            hour = s.hour,
                            minute = s.minute,
                            enabled = s.enabled,
                            nextTriggerDate = nextDate,
                            lastExecutedDate = normalizedLast,
                            createdAt = nowMs,
                            updatedAt = nowMs
                        )
                    )
                }
            }
            importedTx to importedRules
        }
    }

    private fun escapeCsv(value: String): String {
        val flat = value.replace("\n", " ").replace("\r", " ")
        val trimmedStart = flat.trimStart()
        val formulaSafe = if (trimmedStart.isNotEmpty() && trimmedStart[0] in charArrayOf('=', '+', '-', '@')) {
            "'$flat"
        } else {
            flat
        }
        val escaped = formulaSafe.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    companion object {
        private val BRANCH_SUFFIX_REGEX = Regex("[（(][^()（）]{1,18}(店|分店|分公司|广场|中心|站|校区|门店)[)）]$")
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun normalizeMerchant(raw: String): String {
            return raw.trim()
                .replace(BRANCH_SUFFIX_REGEX, "")
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        }

        fun isGenericMerchant(merchant: String): Boolean {
            val generic = setOf(
                "微信支付", "支付宝", "京东支付", "京东购物", "京东白条消费",
                "淘宝购物", "美团消费", "美团月付消费", "抖音消费", "抖音月付消费",
                "抖音支付", "抖省省", "合众易宝", "武汉合众易宝", "武汉合众易宝科技有限公司",
                "拼多多购物", "云闪付", "云闪付消费", "银联商务", "网联", "银行卡交易",
                "收款方", "商户", "未知商户", "消费", "转账", "红包", "付款", "收款"
            )
            return merchant.isBlank() ||
                generic.contains(merchant) ||
                com.pocket.autoledger.parser.DynamicRuleEngine.genericMerchantNames().contains(merchant)
        }
    }
}
