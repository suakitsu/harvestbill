package com.pocket.autoledger.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.BuildConfig
import com.pocket.autoledger.classifier.AiChatTurn
import com.pocket.autoledger.classifier.AiStewardActionProposal
import com.pocket.autoledger.classifier.StewardActionKind
import com.pocket.autoledger.data.db.AiAssistantMode
import com.pocket.autoledger.data.db.AiChatMessageEntity
import com.pocket.autoledger.data.db.AiChatSessionEntity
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
import com.pocket.autoledger.data.prefs.AppSettings
import com.pocket.autoledger.export.ExportFormat
import com.pocket.autoledger.export.LedgerExportEngine
import com.pocket.autoledger.ocr.UniversalOcrBillParser
import com.pocket.autoledger.parser.DynamicRuleEngine
import com.pocket.autoledger.parser.NaturalLanguageBillParser
import com.pocket.autoledger.parser.RuleEngineStatus
import com.pocket.autoledger.service.AutoLedgerAccessibilityService
import com.pocket.autoledger.service.KeepAliveForegroundService
import com.pocket.autoledger.service.ScheduledBillPlanner
import com.pocket.autoledger.service.ScheduledBillScheduler
import com.pocket.autoledger.sync.AaSettlementSummary
import com.pocket.autoledger.sync.SharedBookMergeEngine
import com.pocket.autoledger.util.ApkInstallResult
import com.pocket.autoledger.util.AppReleaseInfo
import com.pocket.autoledger.util.AppUpdateManager
import com.pocket.autoledger.util.AppUpdateState
import com.pocket.autoledger.util.HyperOsHelper
import com.pocket.autoledger.util.PermissionHealth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first
import java.math.BigInteger

data class MonthSnapshot(
    val month: YearMonth,
    val transactions: List<TransactionEntity>,
    val summary: MonthlySummary,
    val bookId: String = LedgerBookEntity.PERSONAL_BOOK_ID
)
enum class BillTypeFilter(val label: String, val txType: TransactionType?) {
    ALL("全部", null),
    INCOME("收入", TransactionType.INCOME),
    EXPENSE("支出", TransactionType.EXPENSE),
    OTHER("其他", TransactionType.TRANSFER)
}

data class MonthlySummary(
    val expenseCents: Long = 0L,
    val incomeCents: Long = 0L,
    val otherCents: Long = 0L
) {
    val balanceCents: Long get() = incomeCents - expenseCents
    val totalAllCents: Long get() = expenseCents + incomeCents + otherCents
}

internal data class LedgerSection(
    val label: String,
    val subtotal: String,
    val entries: List<TransactionEntity>
)

internal data class LedgerSections(
    val snapshot: MonthSnapshot,
    val pinned: List<TransactionEntity> = emptyList(),
    val days: List<LedgerSection> = emptyList()
)

// null keeps the rows and total from the same month snapshot while the book changes.
// An empty list represents a search with no visible results.
internal fun resolveLedgerMatches(
    monthBookId: String,
    searchBookId: String,
    matches: List<TransactionEntity>?
): List<TransactionEntity>? = if (matches == null || monthBookId == searchBookId) matches else emptyList()

private val dayLabel = java.time.format.DateTimeFormatter.ofPattern("yyyy年MM月dd日 EEEE", Locale.CHINA)

// The database returns pinned rows first, then normal rows in descending time order.
// Include pinned amounts in the same day's subtotal without displaying a row twice.
internal fun groupLedgerEntries(
    snapshot: MonthSnapshot,
    matches: List<TransactionEntity>?,
    filter: BillTypeFilter,
    zone: ZoneId = ZoneId.systemDefault()
): LedgerSections {
    val type = filter.txType?.name
    val pinned = mutableListOf<TransactionEntity>()
    val totals = mutableMapOf<java.time.LocalDate, LongArray>()
    val days = linkedMapOf<java.time.LocalDate, MutableList<TransactionEntity>>()
    for (entry in matches ?: snapshot.transactions) {
        val visible = type == null || entry.type == type
        // Search totals include only the filtered matches, monthly totals include every type.
        if (!visible && matches != null) continue
        val day = java.time.Instant.ofEpochMilli(entry.timestamp).atZone(zone).toLocalDate()
        val sums = totals.getOrPut(day) { LongArray(3) }
        when (entry.type) {
            TransactionType.EXPENSE.name -> sums[0] += entry.amountCents
            TransactionType.INCOME.name -> sums[1] += entry.amountCents
            TransactionType.TRANSFER.name -> sums[2] += entry.amountCents
        }
        if (!visible) continue
        if (entry.isPinned) pinned += entry else days.getOrPut(day) { mutableListOf() }.add(entry)
    }
    return LedgerSections(snapshot, pinned, days.map { (day, entries) ->
        val (expense, income, other) = totals.getValue(day)
        val subtotal = buildList {
            if (expense > 0) add("支 ¥" + MoneyFormat.centsToYuanString(expense))
            if (income > 0) add("收 ¥" + MoneyFormat.centsToYuanString(income))
            if (other > 0) add("他 ¥" + MoneyFormat.centsToYuanString(other))
        }.joinToString(" · ")
        LedgerSection(day.format(dayLabel), subtotal, entries)
    })
}

data class AssistantBillDraft(
    val id: String = UUID.randomUUID().toString(),
    val amountCents: Long,
    val type: TransactionType,
    val categoryId: Long,
    val categoryName: String,
    val merchant: String,
    val channel: PaymentChannel,
    val note: String,
    val timestamp: Long,
    val captureSource: CaptureSource,
    val saved: Boolean = false,
    val dismissed: Boolean = false
)

data class AssistantMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val bills: List<AssistantBillDraft> = emptyList(),
    val actions: List<AssistantActionCard> = emptyList(),
    val engineBadge: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val statusHint: String? = null
)

private sealed class StewardUndoSnapshot {
    data class RestoredDeleted(val previousRows: List<TransactionEntity>) : StewardUndoSnapshot()
    data class RevertedUpdated(val previousRows: List<TransactionEntity>) : StewardUndoSnapshot()
    data class InsertedIds(val insertedIds: List<Long>) : StewardUndoSnapshot()
    data class Pinned(val previous: Map<Long, Boolean>) : StewardUndoSnapshot()
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AutoLedgerApp
    private val repository = app.repository
    private val settingsStore = app.settingsStore
    private val sharedSyncManager = app.sharedSyncManager

    private val _selectedMonth = MutableStateFlow(YearMonth.now())
    val selectedMonth: StateFlow<YearMonth> = _selectedMonth.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _ledgerFilter = MutableStateFlow(BillTypeFilter.ALL)
    val ledgerFilter: StateFlow<BillTypeFilter> = _ledgerFilter.asStateFlow()

    private val _statsFilter = MutableStateFlow(BillTypeFilter.ALL)
    val statsFilter: StateFlow<BillTypeFilter> = _statsFilter.asStateFlow()

    private val _permissionHealth = MutableStateFlow(HyperOsHelper.inspectHealth(application))
    val permissionHealth: StateFlow<PermissionHealth> = _permissionHealth.asStateFlow()

    private val _canScheduleExactAlarms = MutableStateFlow(ScheduledBillScheduler.canScheduleExactAlarms(application))
    val canScheduleExactAlarms: StateFlow<Boolean> = _canScheduleExactAlarms.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _fetchedModels = MutableStateFlow<List<String>>(emptyList())
    val fetchedModels: StateFlow<List<String>> = _fetchedModels.asStateFlow()

    private val _isFetchingModels = MutableStateFlow(false)
    val isFetchingModels: StateFlow<Boolean> = _isFetchingModels.asStateFlow()

    private val _assistantMessages = MutableStateFlow<List<AssistantMessage>>(emptyList())
    val assistantMessages: StateFlow<List<AssistantMessage>> = _assistantMessages.asStateFlow()

    private val _isAssistantThinking = MutableStateFlow(false)
    val isAssistantThinking: StateFlow<Boolean> = _isAssistantThinking.asStateFlow()

    private val _assistantBanner = MutableStateFlow<String?>(null)
    val assistantBanner: StateFlow<String?> = _assistantBanner.asStateFlow()

    private val _assistantMode = MutableStateFlow(AiAssistantMode.BOOKKEEPING)
    val assistantMode: StateFlow<AiAssistantMode> = _assistantMode.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _autoApproveSession = MutableStateFlow(false)
    val autoApproveSession: StateFlow<Boolean> = _autoApproveSession.asStateFlow()

    val assistantSessions: StateFlow<List<AiChatSessionEntity>> = repository.observeChatSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var assistantStreamJob: Job? = null
    private var sessionLoadJob: Job? = null
    private val undoSnapshots = mutableMapOf<String, StewardUndoSnapshot>()
    private val undoInFlight = mutableSetOf<String>()

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val categories: StateFlow<List<CategoryEntity>> = repository.observeCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val rules: StateFlow<List<MerchantRuleEntity>> = repository.observeRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val captureLogs: StateFlow<List<CaptureLogEntity>> = repository.observeCaptureLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val scheduledBills: StateFlow<List<ScheduledBillEntity>> = repository.observeScheduledBills()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val ledgerBooks: StateFlow<List<LedgerBookEntity>> = repository.observeLedgerBooks()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            listOf(LedgerBookEntity.personalDefault())
        )

    val activeBook: StateFlow<LedgerBookEntity> = combine(ledgerBooks, settings) { books, s ->
        books.firstOrNull { it.bookId == s.activeBookId }
            ?: books.firstOrNull { it.bookId == LedgerBookEntity.PERSONAL_BOOK_ID }
            ?: LedgerBookEntity.personalDefault()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LedgerBookEntity.personalDefault())

    val activeBookId: StateFlow<String> = activeBook
        .map { it.bookId }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LedgerBookEntity.PERSONAL_BOOK_ID)

    private val _syncingBookIds = MutableStateFlow<Set<String>>(emptySet())
    val syncingBookIds: StateFlow<Set<String>> = _syncingBookIds.asStateFlow()

    val isSyncingBook: StateFlow<Boolean> = combine(_syncingBookIds, activeBookId) { ids, active ->
        active in ids
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _isMutatingBook = MutableStateFlow(false)
    val isMutatingBook: StateFlow<Boolean> = _isMutatingBook.asStateFlow()

    private val _isTestingWebDav = MutableStateFlow(false)
    val isTestingWebDav: StateFlow<Boolean> = _isTestingWebDav.asStateFlow()

    private val autoSyncJobs = ConcurrentHashMap<String, Job>()
    private val pendingSyncBooks = ConcurrentHashMap.newKeySet<String>()

    private suspend fun currentActiveBook(): LedgerBookEntity {
        val desiredId = settingsStore.current().activeBookId
        return repository.getLedgerBook(desiredId)
            ?: repository.getLedgerBook(LedgerBookEntity.PERSONAL_BOOK_ID)
            ?: LedgerBookEntity.personalDefault()
    }

    val ruleEngineStatus: StateFlow<RuleEngineStatus> = DynamicRuleEngine.status
    private val _ruleUpdating = MutableStateFlow(false)
    val ruleUpdating: StateFlow<Boolean> = _ruleUpdating.asStateFlow()

    private val _appUpdateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val appUpdateState: StateFlow<AppUpdateState> = _appUpdateState.asStateFlow()
    private var appUpdateJob: Job? = null

    private fun snapshot(
        month: YearMonth,
        rows: List<TransactionEntity>,
        bookId: String = LedgerBookEntity.PERSONAL_BOOK_ID
    ): MonthSnapshot {
        var expense = 0L
        var income = 0L
        var other = 0L
        for (tx in rows) {
            when (TransactionType.fromName(tx.type)) {
                TransactionType.EXPENSE -> expense += tx.amountCents
                TransactionType.INCOME -> income += tx.amountCents
                TransactionType.TRANSFER -> other += tx.amountCents
            }
        }
        return MonthSnapshot(month, rows, MonthlySummary(expense, income, other), bookId)
    }

    val monthSnapshot: StateFlow<MonthSnapshot> = combine(_selectedMonth, activeBookId) { month, bookId ->
        month to bookId
    }.flatMapLatest { (month, bookId) ->
        val (start, end) = monthRangeMillis(month)
        repository.observeTransactionsInRangeForBook(bookId, start, end).map { snapshot(month, it, bookId) }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000),
            MonthSnapshot(_selectedMonth.value, emptyList(), MonthlySummary()))

    val monthlyTransactions: StateFlow<List<TransactionEntity>> = monthSnapshot
        .map { it.transactions }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeAaSettlement: StateFlow<AaSettlementSummary> = combine(monthSnapshot, activeBook) { snap, book ->
        if (book.isShared && snap.bookId == book.bookId) {
            SharedBookMergeEngine.computeAaSettlement(snap.transactions)
        } else {
            AaSettlementSummary()
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AaSettlementSummary())

    // 助手可在没有界面订阅时工作；不能把 StateFlow 的初始空列表当作查询结果。
    private suspend fun readMonthSnapshot(): MonthSnapshot {
        val month = _selectedMonth.value
        val book = currentActiveBook()
        val (start, end) = monthRangeMillis(month)
        return snapshot(month, repository.observeTransactionsInRangeForBook(book.bookId, start, end).first(), book.bookId)
    }

    private fun percent(part: Long, total: Long): BigInteger =
        if (total <= 0L) BigInteger.ZERO else
            BigInteger.valueOf(part).multiply(BigInteger.valueOf(100L))
                .divide(BigInteger.valueOf(total))
    private data class LedgerSearch(val bookId: String, val matches: List<TransactionEntity>?)

    @OptIn(FlowPreview::class)
    private val searchResults = combine(
        _searchQuery
            .map { it.trim() }
            .distinctUntilChanged()
            .debounce { q -> if (q.isEmpty()) 0L else 200L },
        activeBookId
    ) { q, bookId -> q to bookId }
        .flatMapLatest { (q, bookId) ->
            if (q.isEmpty()) kotlinx.coroutines.flow.flowOf(LedgerSearch(bookId, null))
            else repository.searchTransactionsInBook(bookId, q).map { LedgerSearch(bookId, it) }
        }

    internal val ledgerSections = combine(monthSnapshot, searchResults, _ledgerFilter) { month, search, filter ->
        val matches = resolveLedgerMatches(month.bookId, search.bookId, search.matches)
        groupLedgerEntries(month, matches, filter)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LedgerSections(monthSnapshot.value))

    val monthlySummary: StateFlow<MonthlySummary> = monthSnapshot.map { it.summary }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MonthlySummary())

    val categoryTotals: StateFlow<List<CategoryTotal>> = combine(_selectedMonth, _statsFilter, activeBookId) { ym, filter, bookId ->
        Triple(ym, filter, bookId)
    }.flatMapLatest { (ym, filter, bookId) ->
        val (start, end) = monthRangeMillis(ym)
        val targetType = filter.txType
        if (targetType == null) {
            repository.observeAllCategoryTotalsForBook(bookId, start, end)
        } else {
            repository.observeCategoryTotalsForBook(bookId, targetType, start, end)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
private fun launchChecked(
    context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
    block: suspend () -> Unit
): Job = viewModelScope.launch(context) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        postToast("操作失败：${e.localizedMessage ?: "请稍后重试"}")
    }
}
    init {
        launchChecked {
            repository.ensureInitialized()
        }
    }

    fun refreshPermissions() {
        launchChecked(Dispatchers.IO) {
            _permissionHealth.value = HyperOsHelper.inspectHealth(app)
            _canScheduleExactAlarms.value = ScheduledBillScheduler.canScheduleExactAlarms(app)
        }
    }

    fun syncScheduledBills() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ScheduledBillScheduler.runDueAndReschedule(app)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "同步定时记账失败", e)
            }
            _canScheduleExactAlarms.value = ScheduledBillScheduler.canScheduleExactAlarms(app)
        }
    }

    fun saveScheduledBill(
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
        enabled: Boolean
    ) {
        launchChecked(Dispatchers.IO) {
            val saved = repository.saveScheduledBill(
                existingId = existingId,
                title = title,
                amountCents = amountCents,
                type = type,
                category = category,
                channel = channel,
                note = note,
                frequency = frequency,
                weekdaysMask = weekdaysMask,
                dayOfMonth = dayOfMonth,
                intervalDays = intervalDays,
                hour = hour,
                minute = minute,
                enabled = enabled
            )
            ScheduledBillScheduler.rescheduleOnly(app)
            _canScheduleExactAlarms.value = ScheduledBillScheduler.canScheduleExactAlarms(app)
            val nextDesc = ScheduledBillPlanner.describeNextRun(saved)
            postToast(if (saved.enabled) "已保存定时记账，下次执行：$nextDesc" else "已保存定时记账（当前已暂停）")
        }
    }

    fun toggleScheduledBill(item: ScheduledBillEntity, enabled: Boolean) {
        launchChecked(Dispatchers.IO) {
            val updated = repository.setScheduledBillEnabled(item.id, enabled) ?: return@launchChecked
            ScheduledBillScheduler.rescheduleOnly(app)
            val nextDesc = ScheduledBillPlanner.describeNextRun(updated)
            postToast(if (updated.enabled) "已启用「${updated.title}」，下次：$nextDesc" else "已暂停「${updated.title}」")
        }
    }

    fun deleteScheduledBill(item: ScheduledBillEntity) {
        launchChecked(Dispatchers.IO) {
            repository.deleteScheduledBill(item)
            ScheduledBillScheduler.rescheduleOnly(app)
            postToast("已删除定时记账「${item.title}」")
        }
    }

    fun triggerScheduledBillNow(item: ScheduledBillEntity) {
        launchChecked(Dispatchers.IO) {
            val result = repository.executeScheduledBillNow(item.id)
            if (result != null) {
                ScheduledBillScheduler.rescheduleOnly(app)
                val nextDesc = ScheduledBillPlanner.describeNextRun(result.task)
                postToast("已立即入账「${result.task.title}」${MoneyFormat.centsToDisplay(result.transaction.amountCents, TransactionType.fromName(result.transaction.type))}，下次：$nextDesc")
            } else {
                postToast("该定时任务不存在")
            }
        }
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    fun postToast(msg: String) {
        _toastMessage.value = msg
    }

    fun prevMonth() {
        _selectedMonth.value = _selectedMonth.value.minusMonths(1)
    }

    fun nextMonth() {
        _selectedMonth.value = _selectedMonth.value.plusMonths(1)
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setLedgerFilter(filter: BillTypeFilter) {
        _ledgerFilter.value = filter
    }

    fun setStatsFilter(filter: BillTypeFilter) {
        _statsFilter.value = filter
    }

    fun saveTransaction(
        existingId: Long?,
        amountCents: Long,
        type: TransactionType,
        category: CategoryEntity,
        merchant: String,
        channel: PaymentChannel,
        paymentMethod: String,
        note: String,
        timestamp: Long,
        targetBookId: String? = null
    ) {
        launchChecked {
            val deviceId = settingsStore.getOrCreateDeviceId()
            if (existingId == null || existingId == 0L) {
                val book = if (!targetBookId.isNullOrBlank()) {
                    repository.getLedgerBook(targetBookId)
                        ?: run {
                            postToast("目标账本已不存在，请重新选择账本")
                            return@launchChecked
                        }
                } else {
                    currentActiveBook()
                }
                repository.insertTransaction(
                    TransactionEntity(
                        amountCents = amountCents,
                        type = type.name,
                        categoryId = category.id,
                        categoryName = category.name,
                        merchant = merchant.ifBlank { category.name },
                        paymentChannel = channel.name,
                        paymentMethod = paymentMethod,
                        note = note,
                        timestamp = timestamp,
                        captureSource = CaptureSource.MANUAL.name,
                        bookId = book.bookId,
                        memberName = if (book.isShared) book.memberNickname else "",
                        originDeviceId = deviceId
                    )
                )
                postToast(if (book.isShared) "已记入共享账本「${book.name}」" else "已保存记账")
                if (book.isShared) scheduleSharedBookAutoSync(book.bookId)
            } else {
                // Always load the authoritative entity from DB so editing a cross-month search result
                // never wipes captureSource, rawSummary, fingerprint, or isPinned!
                val old = repository.getTransactionById(existingId)
                if (old == null || old.deletedAt > 0L) {
                    postToast("该账单已被删除，无法更新")
                    return@launchChecked
                }
                val updated = old.copy(
                    amountCents = amountCents,
                    type = type.name,
                    categoryId = category.id,
                    categoryName = category.name,
                    merchant = merchant.ifBlank { category.name },
                    paymentChannel = channel.name,
                    paymentMethod = paymentMethod,
                    note = note,
                    timestamp = timestamp
                )
                repository.updateTransaction(updated, learnMerchant = true, actorDeviceId = deviceId)
                postToast("已更新账单，并记住该商户分类")
                if (old.bookId != LedgerBookEntity.PERSONAL_BOOK_ID) {
                    scheduleSharedBookAutoSync(old.bookId)
                }
            }
        }
    }

    fun togglePinTransaction(tx: TransactionEntity) {
        launchChecked {
            val nextPinned = !tx.isPinned
            repository.setTransactionPinned(tx.id, nextPinned)
            postToast(if (nextPinned) "已置顶该账单" else "已取消置顶")
            if (tx.bookId != LedgerBookEntity.PERSONAL_BOOK_ID) {
                scheduleSharedBookAutoSync(tx.bookId)
            }
        }
    }

    fun deleteTransaction(tx: TransactionEntity) {
        launchChecked {
            val deviceId = settingsStore.getOrCreateDeviceId()
            repository.deleteTransaction(tx, actorDeviceId = deviceId)
            postToast("已删除账单")
            if (tx.bookId != LedgerBookEntity.PERSONAL_BOOK_ID) {
                scheduleSharedBookAutoSync(tx.bookId)
            }
        }
    }

    // ==================== 多账本与共享 WebDAV 同步 ====================

    fun selectLedgerBook(bookId: String, onSelected: () -> Unit = {}) {
        launchChecked {
            val target = repository.getLedgerBook(bookId) ?: LedgerBookEntity.personalDefault()
            settingsStore.update { it.copy(activeBookId = target.bookId) }
            onSelected()
            if (target.isShared) {
                postToast("已切换至共享账本「${target.name}」")
                syncSharedBook(target.bookId, silent = true)
            } else {
                postToast("已切换至「${target.name}」")
            }
        }
    }

    fun testWebDavConnection(
        url: String,
        username: String,
        password: String,
        onResult: (Result<String>) -> Unit
    ) {
        if (!_isTestingWebDav.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = sharedSyncManager.testWebDavConnection(url, username, password)
                withContext(Dispatchers.Main) { onResult(res) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(Result.failure(e)) }
            } finally {
                _isTestingWebDav.value = false
            }
        }
    }

    fun createSharedWebDavBook(
        bookName: String,
        memberNickname: String,
        webdavUrl: String,
        webdavUsername: String,
        webdavPassword: String,
        onDone: (Result<LedgerBookEntity>) -> Unit
    ) {
        if (!_isMutatingBook.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val created = sharedSyncManager.createSharedWebDavBook(
                    bookName = bookName,
                    memberNickname = memberNickname,
                    webdavUrl = webdavUrl,
                    webdavUsername = webdavUsername,
                    webdavPassword = webdavPassword
                )
                settingsStore.update { it.copy(activeBookId = created.bookId) }
                postToast("已创建共享账本「${created.name}」，可复制口令邀请对方加入")
                withContext(Dispatchers.Main) { onDone(Result.success(created)) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                postToast("创建失败：${e.message ?: "请检查网盘地址与密码"}")
                withContext(Dispatchers.Main) { onDone(Result.failure(e)) }
            } finally {
                _isMutatingBook.value = false
            }
        }
    }

    fun joinSharedBookByInvite(
        rawInviteText: String,
        memberNickname: String,
        onDone: (Result<LedgerBookEntity>) -> Unit
    ) {
        if (!_isMutatingBook.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val (book, syncRes) = sharedSyncManager.joinSharedBookByInvite(rawInviteText, memberNickname)
                settingsStore.update { it.copy(activeBookId = book.bookId) }
                postToast("已加入「${book.name}」· ${syncRes.summaryText()}")
                withContext(Dispatchers.Main) { onDone(Result.success(book)) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                postToast("加入失败：${e.message ?: "口令无效或网络异常"}")
                withContext(Dispatchers.Main) { onDone(Result.failure(e)) }
            } finally {
                _isMutatingBook.value = false
            }
        }
    }

    fun updateSharedBookProfile(
        bookId: String,
        newName: String,
        newNickname: String,
        newWebdavUrl: String?,
        newUsername: String?,
        newPassword: String?,
        onDone: (Result<LedgerBookEntity>) -> Unit
    ) {
        if (!_isMutatingBook.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val updated = sharedSyncManager.updateSharedBookProfile(
                    bookId = bookId,
                    newName = newName,
                    newNickname = newNickname,
                    newWebdavUrl = newWebdavUrl,
                    newUsername = newUsername,
                    newPassword = newPassword
                )
                postToast("已保存「${updated.name}」配置")
                withContext(Dispatchers.Main) { onDone(Result.success(updated)) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                postToast("更新失败：${e.message ?: "请检查参数"}")
                withContext(Dispatchers.Main) { onDone(Result.failure(e)) }
            } finally {
                _isMutatingBook.value = false
            }
        }
    }

    fun checkBookHasUnsyncedChanges(bookId: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val dirty = runCatching {
                repository.hasUnsyncedChangesForBook(bookId) ||
                    bookId in _syncingBookIds.value ||
                    autoSyncJobs[bookId]?.isActive == true
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                true // Require confirmation when it is unsafe to assume all changes were synced.
            }
            withContext(Dispatchers.Main) { onResult(dirty) }
        }
    }

    fun syncThenDeleteSharedBook(bookId: String, onDone: (Result<Unit>) -> Unit) {
        if (!_isMutatingBook.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                autoSyncJobs.remove(bookId)?.cancel()
                pendingSyncBooks.remove(bookId)
                sharedSyncManager.syncSharedBook(bookId)
                val target = repository.getLedgerBook(bookId)
                repository.deleteSharedBookLocally(bookId, requireSynced = true)
                if (settingsStore.current().activeBookId == bookId) {
                    settingsStore.update { it.copy(activeBookId = LedgerBookEntity.PERSONAL_BOOK_ID) }
                }
                postToast("已同步最新改动并退出「${target?.name ?: "共享账本"}」")
                withContext(Dispatchers.Main) { onDone(Result.success(Unit)) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                postToast("同步失败，已保留本地数据：${e.message ?: "网络异常"}")
                withContext(Dispatchers.Main) { onDone(Result.failure(e)) }
            } finally {
                _isMutatingBook.value = false
            }
        }
    }

    fun deleteSharedBook(bookId: String) {
        launchChecked(Dispatchers.IO) {
            val target = repository.getLedgerBook(bookId) ?: return@launchChecked
            if (!target.isShared || target.bookId == LedgerBookEntity.PERSONAL_BOOK_ID) {
                postToast("个人账本不可删除")
                return@launchChecked
            }
            autoSyncJobs.remove(bookId)?.cancel()
            pendingSyncBooks.remove(bookId)
            if (settingsStore.current().activeBookId == bookId) {
                settingsStore.update { it.copy(activeBookId = LedgerBookEntity.PERSONAL_BOOK_ID) }
            }
            repository.deleteSharedBookLocally(bookId)
            postToast("已退出并移除本地共享账本「${target.name}」")
        }
    }

    fun buildSharedInviteMessage(bookId: String, onReady: (Result<String>) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { sharedSyncManager.buildInviteMessage(bookId) }
            res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            withContext(Dispatchers.Main) { onReady(res) }
        }
    }

    fun syncSharedBook(bookId: String? = null, silent: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val targetId = bookId ?: currentActiveBook().bookId
            val book = repository.getLedgerBook(targetId)
            if (book == null || !book.isShared) {
                if (!silent) postToast("当前为本地个人账本，无需云端同步")
                return@launch
            }
            // Per-book atomic coordinator: if already running, queue one follow-up pass instead of dropping!
            var acquired = false
            _syncingBookIds.update { current ->
                if (book.bookId in current) {
                    pendingSyncBooks.add(book.bookId)
                    current
                } else {
                    acquired = true
                    current + book.bookId
                }
            }
            if (!acquired) return@launch

            try {
                var currentSilent = silent
                while (true) {
                    pendingSyncBooks.remove(book.bookId)
                    try {
                        val res = sharedSyncManager.syncSharedBook(book.bookId)
                        if (!currentSilent || res.insertedCount > 0 || res.updatedCount > 0 || res.deletedCount > 0) {
                            postToast("「${res.bookName}」${res.summaryText()}")
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        if (!currentSilent) {
                            postToast("同步失败：${e.message ?: "网络异常"}")
                        }
                        break
                    }
                    if (!pendingSyncBooks.remove(book.bookId)) break
                    currentSilent = true
                }
            } finally {
                _syncingBookIds.update { it - book.bookId }
            }
        }
    }

    fun syncActiveSharedBookIfStale(minIntervalMs: Long = 20_000L) {
        launchChecked(Dispatchers.IO) {
            val book = currentActiveBook()
            if (!book.isShared || book.bookId in _syncingBookIds.value) return@launchChecked
            val elapsed = System.currentTimeMillis() - book.lastSyncAt
            if (elapsed >= minIntervalMs) {
                syncSharedBook(book.bookId, silent = true)
            }
        }
    }

    private fun scheduleSharedBookAutoSync(bookId: String) {
        if (bookId == LedgerBookEntity.PERSONAL_BOOK_ID) return
        autoSyncJobs[bookId]?.cancel()
        val job = viewModelScope.launch(Dispatchers.IO) {
            delay(1_600L)
            syncSharedBook(bookId, silent = true)
        }
        autoSyncJobs[bookId] = job
    }

    fun addCategory(name: String, type: TransactionType, iconKey: String, colorHex: Long) {
        launchChecked {
            val id = repository.addCategory(name, type, iconKey, colorHex)
            postToast(if (id > 0) "已添加分类「$name」" else "分类名称无效或已存在")
        }
    }

    fun deleteCategory(category: CategoryEntity) {
        launchChecked {
            repository.deleteCategory(category)
            postToast("已删除分类「${category.name}」")
        }
    }

    fun addRule(keyword: String, mode: RuleMatchMode, category: CategoryEntity) {
        launchChecked {
            repository.addCustomRule(keyword, mode, category)
            postToast("已添加规则：$keyword → ${category.name}")
        }
    }

    fun deleteRule(rule: MerchantRuleEntity) {
        launchChecked {
            repository.deleteRule(rule)
            postToast("已删除规则「${rule.keyword}」")
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        launchChecked {
            settingsStore.update(transform)
            val updated = settingsStore.current()
            KeepAliveForegroundService.syncState(
                app,
                updated.keepAliveNotification && updated.autoLedgerEnabled
            )
            app.debugOverlayManager.setVisible(updated.debugDumpOverlayEnabled)
            AutoLedgerAccessibilityService.refreshShakeSetting()
        }
    }

    /** Lightweight coordinate-only persistence for the floating AI orb (no service/overlay re-sync overhead). */
    fun saveFloatingOrbPosition(rightSide: Boolean, yFraction: Float) {
        launchChecked {
            settingsStore.update {
                it.copy(floatingOrbRightSide = rightSide, floatingOrbYFraction = yFraction)
            }
        }
    }

    fun hotUpdateCaptureRules(customUrl: String? = null, onResult: (Boolean) -> Unit = {}) {
        if (_ruleUpdating.value) return
        launchChecked {
            _ruleUpdating.value = true
            try {
                val targetUrl = customUrl?.trim()?.ifBlank { null }
                    ?: settingsStore.current().customRuleFeedUrl
                val result = DynamicRuleEngine.hotUpdateFromUrl(app, targetUrl)
                result.onSuccess { st ->
                    if (!customUrl.isNullOrBlank()) {
                        settingsStore.update { it.copy(customRuleFeedUrl = targetUrl) }
                    }
                    AutoLedgerAccessibilityService.refreshPackages()
                    postToast("规则库已热更新至 v${st.version}（通知 ${st.notificationRuleCount} 条 · 识屏 ${st.screenRuleCount} 条）")
                    onResult(true)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    postToast("规则热更新失败：${err.message ?: "网络异常"}")
                    onResult(false)
                }
            } finally {
                _ruleUpdating.value = false
            }
        }
    }

    fun importCaptureRulesJson(rawJson: String, onResult: (Boolean) -> Unit = {}) {
        if (_ruleUpdating.value) return
        launchChecked {
            _ruleUpdating.value = true
            try {
                val result = DynamicRuleEngine.importCustomJson(app, rawJson)
                result.onSuccess { st ->
                    AutoLedgerAccessibilityService.refreshPackages()
                    postToast("已导入自定义规则 v${st.version}（通知 ${st.notificationRuleCount} 条 · 识屏 ${st.screenRuleCount} 条）")
                    onResult(true)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    postToast("规则 JSON 格式无效：${err.message ?: "请检查语法"}")
                    onResult(false)
                }
            } finally {
                _ruleUpdating.value = false
            }
        }
    }

    fun addSimpleCaptureRule(
        name: String,
        packagePattern: String,
        triggerKeyword: String,
        channel: PaymentChannel,
        type: TransactionType,
        isScreenRule: Boolean,
        onResult: (Boolean) -> Unit = {}
    ) {
        if (_ruleUpdating.value) return
        launchChecked {
            _ruleUpdating.value = true
            try {
                val result = DynamicRuleEngine.addSimpleCustomRule(
                    context = app,
                    name = name,
                    packagePattern = packagePattern,
                    triggerKeyword = triggerKeyword,
                    channel = channel,
                    type = type,
                    isScreenRule = isScreenRule
                )
                result.onSuccess { st ->
                    AutoLedgerAccessibilityService.refreshPackages()
                    postToast("已新增规则「${name.trim()}」（当前共 ${st.notificationRuleCount + st.screenRuleCount} 条生效）")
                    onResult(true)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    postToast(err.message ?: "新增规则失败")
                    onResult(false)
                }
            } finally {
                _ruleUpdating.value = false
            }
        }
    }

    fun resetCaptureRules(onResult: (Boolean) -> Unit = {}) {
        if (_ruleUpdating.value) return
        launchChecked {
            _ruleUpdating.value = true
            try {
                DynamicRuleEngine.resetToBuiltIn(app).onSuccess { st ->
                    AutoLedgerAccessibilityService.refreshPackages()
                    postToast("已恢复内置默认规则库 v${st.version}")
                    onResult(true)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    postToast("恢复默认失败：${err.message ?: "文件占用"}")
                    onResult(false)
                }
            } finally {
                _ruleUpdating.value = false
            }
        }
    }

    fun exportCaptureRulesJsonAsync(onReady: (String) -> Unit) {
        launchChecked {
            val json = DynamicRuleEngine.exportActiveJson(app)
            onReady(json)
        }
    }

    fun checkForAppUpdate(onFoundNewVersion: () -> Unit = {}) {
        val current = _appUpdateState.value
        if (current is AppUpdateState.Checking || current is AppUpdateState.Downloading) return
        appUpdateJob?.cancel()
        appUpdateJob = launchChecked(Dispatchers.IO) {
            _appUpdateState.value = AppUpdateState.Checking
            AppUpdateManager.fetchLatestRelease().onSuccess { latest ->
                if (latest == null || AppUpdateManager.compareVersions(latest.versionName, BuildConfig.VERSION_NAME) <= 0) {
                    _appUpdateState.value = AppUpdateState.UpToDate(BuildConfig.VERSION_NAME)
                    postToast("当前已是最新版本 v${BuildConfig.VERSION_NAME}")
                } else {
                    val cached = AppUpdateManager.findCachedValidApk(app, latest)
                    _appUpdateState.value = if (cached != null) {
                        AppUpdateState.ReadyToInstall(latest, cached.absolutePath)
                    } else {
                        AppUpdateState.UpdateAvailable(latest)
                    }
                    withContext(Dispatchers.Main) { onFoundNewVersion() }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = err.message ?: "检查更新失败，请检查网络"
                _appUpdateState.value = AppUpdateState.Error(msg)
                postToast(msg)
            }
        }
    }

    fun downloadAppUpdate(release: AppReleaseInfo) {
        if (_appUpdateState.value is AppUpdateState.Downloading) return
        appUpdateJob?.cancel()
        appUpdateJob = viewModelScope.launch(Dispatchers.IO) {
            _appUpdateState.value = AppUpdateState.Downloading(release, 0L, release.apkSizeBytes)
            val result = try {
                AppUpdateManager.downloadApk(app, release) { downloaded, total ->
                    _appUpdateState.value = AppUpdateState.Downloading(release, downloaded, total)
                }
            } catch (ce: CancellationException) {
                _appUpdateState.value = AppUpdateState.UpdateAvailable(release)
                throw ce
            }
            result.onSuccess { apkFile ->
                _appUpdateState.value = AppUpdateState.ReadyToInstall(release, apkFile.absolutePath)
                withContext(Dispatchers.Main) {
                    installDownloadedAppUpdate()
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = err.message ?: "下载安装包失败"
                _appUpdateState.value = AppUpdateState.Error(msg, release)
                postToast(msg)
            }
        }
    }

    fun cancelAppUpdateDownload() {
        val current = _appUpdateState.value
        appUpdateJob?.cancel()
        appUpdateJob = null
        if (current is AppUpdateState.Downloading) {
            _appUpdateState.value = AppUpdateState.UpdateAvailable(current.release)
            postToast("已取消下载")
        }
    }

    fun installDownloadedAppUpdate() {
        val current = _appUpdateState.value
        if (current !is AppUpdateState.ReadyToInstall) return
        val file = File(current.apkPath)
        when (AppUpdateManager.launchApkInstaller(app, file)) {
            ApkInstallResult.LAUNCHED -> Unit
            ApkInstallResult.NEEDS_PERMISSION -> {
                val opened = AppUpdateManager.openInstallUnknownAppsSettings(app)
                postToast(
                    if (opened) "请允许「安装未知应用」后返回点击立即安装"
                    else "请在系统设置中允许安装未知应用后再试"
                )
            }
            ApkInstallResult.FILE_INVALID -> {
                _appUpdateState.value = AppUpdateState.UpdateAvailable(current.release)
                postToast("安装包缓存已失效，请重新下载")
            }
        }
    }

    private var galleryOcrJob: Job? = null

    fun recognizeScreenshotUri(uri: Uri) {
        if (galleryOcrJob?.isActive == true) {
            postToast("正在识别上一张图片，请稍后再试")
            return
        }
        galleryOcrJob = viewModelScope.launch(Dispatchers.Default) {
            postToast("正在离线 OCR 识别账单截图…")
            runCatching {
                val lines = app.ocrEngine.recognizeUri(app, uri)
                var candidate = UniversalOcrBillParser.parse(
                    rawOcrLines = lines,
                    sourcePackage = "gallery.ocr",
                    strictPaymentContext = false
                )
                var usedAiRescue = false
                val explicitlyRejected = candidate == null && UniversalOcrBillParser.isExplicitlyRejected(lines)
                if (candidate == null && !explicitlyRejected && lines.isNotEmpty()) {
                    val s = settingsStore.current()
                    if (s.aiEnabled && s.aiApiKey.isNotBlank()) {
                        postToast("本地规则未命中，正在使用脱敏 AI 语义识图兜底…")
                        val sanitized = com.pocket.autoledger.parser.UnmatchedBillAiFallback.sanitizeForAi(
                            lines.take(40).joinToString(" | ")
                        )
                        if (sanitized.isNotBlank()) {
                            candidate = app.aiClient.extractStructuredBill(
                                baseUrl = s.aiBaseUrl,
                                apiKey = s.aiApiKey,
                                model = s.aiModel,
                                source = CaptureSource.OCR,
                                packageName = "gallery.ocr",
                                sanitizedText = sanitized
                            )
                            usedAiRescue = candidate != null
                        }
                    }
                }
                if (candidate != null) {
                    app.coordinator.processCandidate(
                        candidate = candidate,
                        sourcePackage = "gallery.ocr",
                        bypassEnabledCheck = true
                    )
                    val tag = if (usedAiRescue) "AI 辅助识图完成" else "OCR 识图完成"
                    postToast("$tag：${candidate.merchant} ¥${com.pocket.autoledger.data.model.MoneyFormat.centsToYuanString(candidate.amountCents)}")
                } else {
                    repository.logCapture(
                        source = CaptureSource.OCR.name,
                        packageName = "gallery.ocr",
                        status = CaptureStatus.UNMATCHED,
                        summary = "相册截图未识别到有效金额 (${lines.size}行)",
                        rawText = com.pocket.autoledger.parser.UnmatchedBillAiFallback.sanitizeForAi(lines.joinToString("\n"))
                    )
                    postToast("未在截图中识别到有效金额，脱敏文本已记入识别日志")
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                postToast("OCR 识图失败：${err.message}")
            }
        }
    }

    fun simulatePayment(channel: PaymentChannel) {
        app.coordinator.simulatePayment(channel)
        postToast("已触发一笔${channel.shortLabel}模拟付款")
    }

    fun clearLogs() {
        launchChecked {
            repository.clearLogs()
            postToast("已清空识别日志")
        }
    }

    private var modelJob: Job? = null
    private var modelGeneration = 0L

    fun clearFetchedModels() {
        modelGeneration++
        modelJob?.cancel()
        _fetchedModels.value = emptyList()
        _isFetchingModels.value = false
    }

    fun fetchAiModels(baseUrl: String, apiKey: String, onSuccess: (List<String>) -> Unit = {}) {
        clearFetchedModels()
        val generation = modelGeneration
        _isFetchingModels.value = true
        modelJob = launchChecked {
            try {
                val models = app.aiClient.fetchModels(baseUrl, apiKey).getOrThrow().distinct()
                if (generation == modelGeneration) {
                    _fetchedModels.value = models
                    postToast("已获取 ${models.size} 个可用模型")
                    onSuccess(models)
                }
            } finally {
                if (generation == modelGeneration) _isFetchingModels.value = false
            }
        }
    }

    fun testAiConnection(baseUrl: String, apiKey: String, model: String) {
        launchChecked {
            postToast("正在测试 AI 接口连接…")
            val result = app.aiClient.testConnection(baseUrl, apiKey, model)
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            postToast(result.fold(onSuccess = { it }, onFailure = { it.message ?: "连接失败" }))
        }
    }

    suspend fun exportCsv(): String = repository.exportCsv()

    suspend fun exportJson(): String = repository.exportBackupJson()

    fun importJson(json: String) {
        launchChecked(Dispatchers.IO) {
            runCatching { repository.importBackupJson(json) }
                .onSuccess { (txCount, ruleCount) ->
                    try {
                        ScheduledBillScheduler.rescheduleOnly(app)
                        postToast("恢复成功：导入 $txCount 条账单、$ruleCount 条自定义规则")
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        android.util.Log.e("MainViewModel", "备份已恢复，但定时调度刷新失败", e)
                        postToast("数据已恢复（$txCount 条账单），但定时调度刷新失败，请重进设置页重试")
                    }
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    postToast("导入失败：${it.message ?: "无法恢复备份"}")
                }
        }
    }

    fun setAssistantMode(mode: AiAssistantMode) {
        if (_assistantMode.value == mode) return
        if (_isAssistantThinking.value) {
            stopAssistantStreaming()
        }
        _assistantMode.value = mode
        val sid = _activeSessionId.value
        if (sid != null) {
            launchChecked { repository.updateChatSessionMode(sid, mode) }
        }
    }

    fun setAutoApproveSession(enabled: Boolean) {
        _autoApproveSession.value = enabled
        _assistantBanner.value = if (enabled) {
            "本次对话已开启自动执行（仍保留一键撤销，批量删>3笔仍需确认）"
        } else {
            "已恢复为所有增删改操作逐笔二次审核"
        }
    }

    fun startNewAssistantSession(mode: AiAssistantMode = _assistantMode.value) {
        sessionLoadJob?.cancel()
        sessionLoadJob = null
        assistantStreamJob?.cancel()
        assistantStreamJob = null
        _isAssistantThinking.value = false
        _assistantMode.value = mode
        _activeSessionId.value = null
        _autoApproveSession.value = false
        _assistantMessages.value = emptyList()
        _assistantBanner.value = null
    }

    fun loadAssistantSession(sessionId: String) {
        sessionLoadJob?.cancel()
        assistantStreamJob?.cancel()
        assistantStreamJob = null
        _isAssistantThinking.value = false
        _autoApproveSession.value = false
        sessionLoadJob = launchChecked {
            val session = repository.getChatSession(sessionId) ?: return@launchChecked
            val rows = repository.getChatMessages(sessionId)
            val decoded = rows.map { row ->
                val (bills, rawActions) = AssistantPayloadCodec.decode(row.payloadJson)
                val actions = rawActions.map { a ->
                    a.copy(
                        canUndo = a.status == AssistantActionStatus.EXECUTED &&
                            undoSnapshots.containsKey(a.id)
                    )
                }
                AssistantMessage(
                    id = row.id,
                    isUser = row.isUser,
                    text = row.text,
                    bills = bills,
                    actions = actions,
                    engineBadge = row.engineBadge.ifBlank { null },
                    timestamp = row.timestamp
                )
            }
            _assistantMode.value = AiAssistantMode.fromName(session.mode)
            _activeSessionId.value = session.id
            _assistantMessages.value = decoded
            _assistantBanner.value = null
        }
    }

    fun deleteAssistantSession(sessionId: String) {
        if (_activeSessionId.value == sessionId) {
            startNewAssistantSession(_assistantMode.value)
        }
        launchChecked {
            repository.deleteChatSession(sessionId)
            _assistantBanner.value = "已删除该条历史对话"
        }
    }

    fun clearAllAssistantSessions() {
        startNewAssistantSession(_assistantMode.value)
        launchChecked {
            repository.deleteAllChatSessions()
            _assistantBanner.value = "已清空全部历史对话记录"
        }
    }

    fun clearAssistantChat() {
        startNewAssistantSession(_assistantMode.value)
    }

    fun stopAssistantStreaming() {
        assistantStreamJob?.cancel()
        assistantStreamJob = null
        _isAssistantThinking.value = false
        val sid = _activeSessionId.value
        var stoppedMsg: AssistantMessage? = null
        _assistantMessages.update { list ->
            list.mapNotNull { m ->
                if (!m.isStreaming) m
                else if (m.text.isBlank()) null
                else m.copy(isStreaming = false, statusHint = null).also { stoppedMsg = it }
            }
        }
        val toSave = stoppedMsg
        if (sid != null && toSave != null) {
            launchChecked { persistMessageToSession(sid, toSave) }
        }
    }

    fun consumeAssistantBanner() {
        _assistantBanner.value = null
    }

    fun dismissAssistantBillDraft(messageId: String, draftId: String) {
        changeDrafts(messageId, draftId, dismiss = true)
    }

    fun sendAssistantMessage(rawInput: String, fromVoice: Boolean = false) {
        val text = rawInput.trim()
        if (text.isEmpty() || _isAssistantThinking.value) return

        val mode = _assistantMode.value
        val sessionId = _activeSessionId.value ?: UUID.randomUUID().toString().also { _activeSessionId.value = it }

        val historyBefore = _assistantMessages.value
            .filter { !it.isStreaming && it.text.isNotBlank() }
            .map { msg ->
                AiChatTurn(
                    role = if (msg.isUser) "user" else "assistant",
                    content = msg.text
                )
            }

        val userMsg = AssistantMessage(
            isUser = true,
            text = text,
            engineBadge = if (fromVoice) "语音" else null
        )
        _assistantMessages.update { it + userMsg }

        // Claim busy state synchronously BEFORE launching coroutine so rapid taps cannot overlap turns
        _isAssistantThinking.value = true
        assistantStreamJob?.cancel()
        var currentJob: Job? = null
        currentJob = viewModelScope.launch {
            var streamingMsgId: String? = null
            try {
                ensureSessionAndPersist(sessionId, mode, userMsg)
                val currentSettings = settingsStore.current()
                val allCats = repository.getAllCategories()
                val useAi = currentSettings.aiEnabled && currentSettings.aiApiKey.isNotBlank()

                if (mode == AiAssistantMode.STEWARD) {
                    handleStewardTurn(
                        sessionId = sessionId,
                        text = text,
                        fromVoice = fromVoice,
                        historyBefore = historyBefore,
                        allCats = allCats,
                        settings = currentSettings,
                        useAi = useAi,
                        onStreamingCreated = { streamingMsgId = it }
                    )
                    return@launch
                }

                // BOOKKEEPING mode
                if (useAi) {
                    val expenseCats = allCats.filter { it.type == TransactionType.EXPENSE.name }.map { it.name }
                    val incomeCats = allCats.filter { it.type == TransactionType.INCOME.name }.map { it.name }
                    val transferCats = allCats.filter { it.type == TransactionType.TRANSFER.name }.map { it.name }
                    val snapshot = buildLocalLedgerSnapshot()

                    val msgId = UUID.randomUUID().toString()
                    streamingMsgId = msgId
                    _assistantMessages.update { list ->
                        list + AssistantMessage(
                            id = msgId,
                            isUser = false,
                            text = "",
                            engineBadge = "AI 记账",
                            isStreaming = true,
                            statusHint = "正在连接 AI…"
                        )
                    }

                    val aiResult = app.aiClient.streamChatBookkeeping(
                        baseUrl = currentSettings.aiBaseUrl,
                        apiKey = currentSettings.aiApiKey,
                        model = currentSettings.aiModel,
                        userMessage = text,
                        history = historyBefore,
                        expenseCategories = expenseCats,
                        incomeCategories = incomeCats,
                        transferCategories = transferCats,
                        ledgerSnapshot = snapshot,
                        onReasoningActive = {
                            updateStreamingMessage(msgId) { cur ->
                                if (cur.text.isBlank()) cur.copy(statusHint = "AI 正在深度思考…") else cur
                            }
                        },
                        onReplyUpdate = { visibleReply ->
                            updateStreamingMessage(msgId) { cur ->
                                cur.copy(text = visibleReply, statusHint = null)
                            }
                        },
                        onParsingBills = {
                            updateStreamingMessage(msgId) { cur ->
                                cur.copy(statusHint = "正在整理结构化账单卡片…")
                            }
                        }
                    )

                    aiResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                    val response = aiResult.getOrNull()
                    if (response != null) {
                        val drafts = response.bills.map { item ->
                            val resolvedCat = resolveCategory(
                                desiredName = item.categoryName,
                                type = item.type,
                                merchant = item.merchant,
                                note = item.note,
                                amountCents = item.amountCents,
                                allCats = allCats,
                                settings = currentSettings
                            )
                            AssistantBillDraft(
                                amountCents = item.amountCents,
                                type = item.type,
                                categoryId = resolvedCat.id,
                                categoryName = resolvedCat.name,
                                merchant = item.merchant,
                                channel = item.channel,
                                note = item.note,
                                timestamp = item.timestamp,
                                captureSource = if (fromVoice) CaptureSource.VOICE else CaptureSource.AI_CHAT
                            )
                        }
                        val finalMsg = AssistantMessage(
                            id = msgId,
                            isUser = false,
                            text = response.reply,
                            bills = drafts,
                            engineBadge = "AI 记账",
                            isStreaming = false,
                            statusHint = null
                        )
                        persistMessageToSession(sessionId, finalMsg)
                        updateStreamingMessage(msgId) { finalMsg }
                        return@launch
                    } else {
                        val errMsg = aiResult.exceptionOrNull()?.message.orEmpty()
                        val fallbackMsg = buildOfflineAssistantReply(
                            text = text,
                            fromVoice = fromVoice,
                            allCats = allCats,
                            settings = currentSettings,
                            fallbackNotice = "AI 暂未响应（${errMsg.take(36)}），已自动切回离线语义解析："
                        ).copy(id = msgId)
                        persistMessageToSession(sessionId, fallbackMsg)
                        updateStreamingMessage(msgId) { fallbackMsg }
                        return@launch
                    }
                }

                // Pure offline bookkeeping mode
                val offlineMsg = buildOfflineAssistantReply(
                    text = text,
                    fromVoice = fromVoice,
                    allCats = allCats,
                    settings = currentSettings,
                    fallbackNotice = null
                )
                persistMessageToSession(sessionId, offlineMsg)
                _assistantMessages.update { it + offlineMsg }
            } catch (ce: CancellationException) {
                val id = streamingMsgId
                if (id != null && _activeSessionId.value == sessionId) {
                    var kept: AssistantMessage? = null
                    _assistantMessages.update { list ->
                        list.mapNotNull { m ->
                            if (m.id != id) m
                            else if (m.text.isBlank()) null
                            else m.copy(isStreaming = false, statusHint = null).also { kept = it }
                        }
                    }
                    kept?.let { partial ->
                        withContext(NonCancellable) {
                            runCatching { persistMessageToSession(sessionId, partial) }
                        }
                    }
                }
                throw ce
            } catch (err: Throwable) {
                val id = streamingMsgId
                val errText = "处理请求时出现异常：${err.message?.take(60) ?: "请稍后重试"}"
                if (id != null) {
                    updateStreamingMessage(id) { cur ->
                        cur.copy(text = cur.text.ifBlank { errText }, isStreaming = false, statusHint = null)
                    }
                } else {
                    _assistantBanner.value = errText
                }
            } finally {
                if (assistantStreamJob === currentJob) {
                    _isAssistantThinking.value = false
                }
            }
        }
        assistantStreamJob = currentJob
    }

    private suspend fun handleStewardTurn(
        sessionId: String,
        text: String,
        fromVoice: Boolean,
        historyBefore: List<AiChatTurn>,
        allCats: List<CategoryEntity>,
        settings: AppSettings,
        useAi: Boolean,
        onStreamingCreated: (String) -> Unit
    ) {
        val allTxs = repository.getAllTransactions()
        val msgId = UUID.randomUUID().toString()

        if (useAi) {
            onStreamingCreated(msgId)
            val expenseCats = allCats.filter { it.type == TransactionType.EXPENSE.name }.map { it.name }
            val incomeCats = allCats.filter { it.type == TransactionType.INCOME.name }.map { it.name }
            val transferCats = allCats.filter { it.type == TransactionType.TRANSFER.name }.map { it.name }
            val (detailedContext, visibleRows) = withContext(Dispatchers.Default) {
                buildDetailedStewardContext(allTxs)
            }

            _assistantMessages.update { list ->
                list + AssistantMessage(
                    id = msgId,
                    isUser = false,
                    text = "",
                    engineBadge = "AI 小管家",
                    isStreaming = true,
                    statusHint = "小管家正在连接 AI…"
                )
            }

            val aiResult = app.aiClient.streamStewardChat(
                baseUrl = settings.aiBaseUrl,
                apiKey = settings.aiApiKey,
                model = settings.aiModel,
                userMessage = text,
                history = historyBefore,
                expenseCategories = expenseCats,
                incomeCategories = incomeCats,
                transferCategories = transferCats,
                detailedLedgerContext = detailedContext,
                onReasoningActive = {
                    updateStreamingMessage(msgId) { cur ->
                        if (cur.text.isBlank()) cur.copy(statusHint = "小管家正在深度分析账本…") else cur
                    }
                },
                onReplyUpdate = { visible ->
                    updateStreamingMessage(msgId) { cur -> cur.copy(text = visible, statusHint = null) }
                },
                onParsingActions = {
                    updateStreamingMessage(msgId) { cur -> cur.copy(statusHint = "正在生成审核操作卡片…") }
                }
            )

            aiResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val response = aiResult.getOrNull()
            if (response != null) {
                val resolvedCards = materializeStewardActionCards(
                    proposals = response.actions,
                    allTxs = allTxs,
                    visibleRows = visibleRows,
                    allCats = allCats,
                    settings = settings,
                    fromVoice = fromVoice
                )
                val finalMsg = AssistantMessage(
                    id = msgId,
                    isUser = false,
                    text = response.reply,
                    actions = resolvedCards,
                    engineBadge = "AI 小管家",
                    isStreaming = false,
                    statusHint = null
                )
                updateStreamingMessage(msgId) { finalMsg }
                persistMessageToSession(sessionId, finalMsg)
                return
            }

            // Graceful fallback to offline steward if AI fails
            val errMsg = aiResult.exceptionOrNull()?.message.orEmpty()
            val offlineSteward = buildOfflineStewardReply(
                msgId = msgId,
                text = text,
                allTxs = allTxs,
                allCats = allCats,
                settings = settings,
                fallbackNotice = "AI 暂未响应（${errMsg.take(36)}），已切回本地小管家："
            )
            persistMessageToSession(sessionId, offlineSteward)
            updateStreamingMessage(msgId) { offlineSteward }
            return
        }

        val offlineSteward = buildOfflineStewardReply(
            msgId = msgId,
            text = text,
            allTxs = allTxs,
            allCats = allCats,
            settings = settings,
            fallbackNotice = null
        )
        persistMessageToSession(sessionId, offlineSteward)
        _assistantMessages.update { it + offlineSteward }
    }

    private suspend fun materializeStewardActionCards(
        proposals: List<AiStewardActionProposal>,
        allTxs: List<TransactionEntity>,
        visibleRows: List<TransactionEntity>,
        allCats: List<CategoryEntity>,
        settings: AppSettings,
        fromVoice: Boolean
    ): List<AssistantActionCard> {
        val txById = visibleRows.associateBy { it.id }
        val result = mutableListOf<AssistantActionCard>()

        // Enforce >3 batch delete guard across the ENTIRE turn (prevents splitting 6 deletes into two 3-row cards)
        val totalTurnDeleteCount = proposals
            .filter { it.kind == StewardActionKind.DELETE_BILLS }
            .flatMap { it.targetIds }
            .distinct()
            .count { txById.containsKey(it) }
        val allowAutoDeleteThisTurn = totalTurnDeleteCount <= 3

        for (p in proposals) {
            when (p.kind) {
                StewardActionKind.EXPORT_BILLS -> {
                    val scopeTxs = filterTransactionsForExport(
                        allTxs = allTxs,
                        scope = p.exportScope,
                        categoryFilter = p.exportCategoryFilter,
                        typeFilter = p.exportTypeFilter
                    )
                    val title = p.exportTitle.ifBlank { defaultExportTitle(p.exportScope, p.exportCategoryFilter) }
                    val generated = withContext(Dispatchers.IO) {
                        LedgerExportEngine.exportToCache(app, p.exportFormat, title, scopeTxs)
                    }
                    result += AssistantActionCard(
                        kind = StewardActionKind.EXPORT_BILLS,
                        summary = p.summary.ifBlank { "已生成 $title（${p.exportFormat.label}）" },
                        status = AssistantActionStatus.EXECUTED,
                        exportFormat = p.exportFormat,
                        exportScope = p.exportScope,
                        exportTitle = title,
                        exportCategoryFilter = p.exportCategoryFilter,
                        exportTypeFilter = p.exportTypeFilter,
                        exportedFile = generated
                    )
                }

                StewardActionKind.ADD_BILLS -> {
                    if (p.billsToAdd.isEmpty()) continue
                    val drafts = p.billsToAdd.map { item ->
                        val cat = resolveCategory(
                            desiredName = item.categoryName,
                            type = item.type,
                            merchant = item.merchant,
                            note = item.note,
                            amountCents = item.amountCents,
                            allCats = allCats,
                            settings = settings
                        )
                        AssistantBillDraft(
                            amountCents = item.amountCents,
                            type = item.type,
                            categoryId = cat.id,
                            categoryName = cat.name,
                            merchant = item.merchant,
                            channel = item.channel,
                            note = item.note,
                            timestamp = item.timestamp,
                            captureSource = if (fromVoice) CaptureSource.VOICE else CaptureSource.AI_CHAT
                        )
                    }
                    val card = AssistantActionCard(
                        kind = StewardActionKind.ADD_BILLS,
                        summary = p.summary.ifBlank { "新增 ${drafts.size} 笔账单" },
                        billsToAdd = drafts
                    )
                    result += maybeAutoExecuteAction(card, allCats, allowAutoDeleteThisTurn)
                }

                StewardActionKind.UPDATE_BILLS,
                StewardActionKind.DELETE_BILLS,
                StewardActionKind.PIN_BILLS -> {
                    if (p.targetIds.any { it !in txById }) continue
                    val matched = p.targetIds.distinct().mapNotNull { txById[it] }
                    if (matched.isEmpty()) continue
                    val previews = matched.map { tx ->
                        StewardTargetPreview(
                            id = tx.id,
                            merchant = tx.merchant,
                            categoryName = tx.categoryName,
                            amountCents = tx.amountCents,
                            type = TransactionType.fromName(tx.type),
                            timestamp = tx.timestamp
                        )
                    }
                    val card = AssistantActionCard(
                        kind = p.kind,
                        summary = p.summary,
                        targets = previews,
                        newCategoryName = p.newCategoryName,
                        newMerchant = p.newMerchant,
                        newNote = p.newNote,
                        newType = p.newType,
                        newAmountCents = p.newAmountCents,
                        pinned = p.pinned
                    )
                    result += maybeAutoExecuteAction(card, allCats, allowAutoDeleteThisTurn)
                }
            }
        }
        return result
    }

    private suspend fun maybeAutoExecuteAction(
        card: AssistantActionCard,
        allCats: List<CategoryEntity>,
        allowAutoDeleteThisTurn: Boolean
    ): AssistantActionCard {
        val allowAuto = _autoApproveSession.value
        val isLargeBatchDelete = card.kind == StewardActionKind.DELETE_BILLS &&
            (!allowAutoDeleteThisTurn || card.targets.size > 3)
        if (!allowAuto || isLargeBatchDelete) return card

        val undo = executeActionInDb(card, allCats) ?: return card
        undoSnapshots[card.id] = undo
        _assistantBanner.value = "本次对话已自动执行：${card.summary}"
        return card.copy(
            status = AssistantActionStatus.EXECUTED,
            autoExecuted = true,
            canUndo = true
        )
    }

    fun approveStewardAction(
        messageId: String,
        actionId: String,
        enableAutoApproveForSession: Boolean = false
    ) {
        val msg = _assistantMessages.value.firstOrNull { it.id == messageId } ?: return
        val card = msg.actions.firstOrNull { it.id == actionId } ?: return
        if (card.status != AssistantActionStatus.PENDING) return

        if (enableAutoApproveForSession) {
            _autoApproveSession.value = true
        }
        // Synchronous atomic lock against double-tap
        updateActionCard(messageId, actionId) { it.copy(status = AssistantActionStatus.EXECUTED) }

        viewModelScope.launch {
            var affectedUndo: StewardUndoSnapshot? = null
            runCatching {
                val allCats = repository.getAllCategories()
                affectedUndo = executeActionInDb(card, allCats)
                if (affectedUndo != null) {
                    undoSnapshots[actionId] = affectedUndo!!
                }
            }.onSuccess {
                val wasNoOpMutation = affectedUndo == null && card.kind != StewardActionKind.EXPORT_BILLS
                if (wasNoOpMutation) {
                    updateActionCard(messageId, actionId) {
                        it.copy(status = AssistantActionStatus.REJECTED, canUndo = false)
                    }
                    persistMessageById(messageId)
                    _assistantBanner.value = "目标账单已不存在或已被手动移除"
                } else {
                    updateActionCard(messageId, actionId) {
                        it.copy(status = AssistantActionStatus.EXECUTED, canUndo = undoSnapshots.containsKey(actionId))
                    }
                    persistMessageById(messageId)
                    _assistantBanner.value = if (enableAutoApproveForSession) {
                        "已执行，并开启本次对话自动允许（可随时撤销）"
                    } else {
                        "已批准执行：${card.summary}"
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                updateActionCard(messageId, actionId) { it.copy(status = AssistantActionStatus.PENDING) }
                _assistantBanner.value = "执行失败：${err.message ?: "请重试"}"
            }
        }
    }

    fun rejectStewardAction(messageId: String, actionId: String) {
        val msg = _assistantMessages.value.firstOrNull { it.id == messageId } ?: return
        val card = msg.actions.firstOrNull { it.id == actionId } ?: return
        if (card.status != AssistantActionStatus.PENDING) return
        updateActionCard(messageId, actionId) { it.copy(status = AssistantActionStatus.REJECTED) }
        persistMessageById(messageId)
        _assistantBanner.value = "已取消该项操作"
    }

    fun undoStewardAction(messageId: String, actionId: String) {
        if (actionId in undoInFlight) return
        val snapshot = undoSnapshots[actionId] ?: run {
            _assistantBanner.value = "该操作已超过撤销范围"
            return
        }
        undoInFlight += actionId
        viewModelScope.launch {
            runCatching {
                repository.runInTransaction {
                    when (snapshot) {
                        is StewardUndoSnapshot.RestoredDeleted -> {
                            snapshot.previousRows.forEach { oldRow ->
                                repository.insertTransaction(oldRow)
                            }
                        }

                        is StewardUndoSnapshot.RevertedUpdated -> {
                            snapshot.previousRows.forEach { oldRow ->
                                repository.updateTransaction(oldRow, learnMerchant = false)
                            }
                        }
is StewardUndoSnapshot.Pinned -> snapshot.previous.forEach { (id, pinned) ->
    repository.setTransactionPinned(id, pinned)
}
                        is StewardUndoSnapshot.InsertedIds -> {
                            snapshot.insertedIds.forEach { id ->
                                repository.getTransactionById(id)?.let { repository.deleteTransaction(it) }
                            }
                        }
                    }
                }
            }.onSuccess {
                undoSnapshots.remove(actionId)
                undoInFlight.remove(actionId)
                updateActionCard(messageId, actionId) {
                    it.copy(status = AssistantActionStatus.UNDONE, canUndo = false)
                }
                persistMessageById(messageId)
                _assistantBanner.value = "已撤销刚才的账单操作"
            }.onFailure { err ->
                undoInFlight.remove(actionId)
                if (err is CancellationException) throw err
                _assistantBanner.value = "撤销失败：${err.message ?: "请重试"}"
            }
        }
    }

    fun triggerQuickStewardExport(format: ExportFormat, scope: String = "CURRENT_MONTH") {
        val label = when (scope) {
            "ALL" -> "导出全部账单为 ${format.label}"
            "LAST_MONTH" -> "导出上月账单为 ${format.label}"
            else -> "导出本月账单为 ${format.label}"
        }
        sendAssistantMessage(label, fromVoice = false)
    }

    fun shareExportedFile(messageId: String, actionId: String, filePath: String, format: ExportFormat) {
        launchChecked {
            val readyPath = ensureExportFileAvailable(messageId, actionId, filePath)
            if (readyPath == null) {
                _assistantBanner.value = "导出文件生成失败，请重试"
                return@launchChecked
            }
            val ok = LedgerExportEngine.shareExportFile(app, readyPath, format)
            if (!ok) _assistantBanner.value = "未找到可分享该文件的应用"
        }
    }

    fun prepareExportFileForSave(
        messageId: String,
        actionId: String,
        filePath: String,
        fileName: String,
        format: ExportFormat,
        onReadyForDocumentPicker: (readyPath: String, readyFileName: String) -> Unit
    ) {
        launchChecked {
            val readyPath = ensureExportFileAvailable(messageId, actionId, filePath)
            if (readyPath == null) {
                _assistantBanner.value = "导出文件生成失败，请重试"
                return@launchChecked
            }
            if (format == ExportFormat.IMAGE) {
                val ok = withContext(Dispatchers.IO) {
                    LedgerExportEngine.savePngToGallery(app, readyPath, File(readyPath).name)
                }
                _assistantBanner.value = if (ok) "账单长图已保存到相册 Pictures/HarvestBill" else "保存相册失败，可点「分享」发送"
            } else {
                onReadyForDocumentPicker(readyPath, File(readyPath).name.ifBlank { fileName })
            }
        }
    }
private fun exportCandidate(path: String): File {
    val root = File(app.cacheDir.canonicalFile, "exports")
    require(root.canonicalFile == root) { "导出目录无效" }
    val f = File(path).canonicalFile
    require(f.path.startsWith(root.path + File.separator)) { "文件不在导出目录内" }
    return f
}
    private suspend fun ensureExportFileAvailable(
        messageId: String,
        actionId: String,
        currentPath: String
    ): String? {
        if (currentPath.isNotBlank()) {
            val f = exportCandidate(currentPath)
            if (f.isFile) return f.path
        }
        val msg = _assistantMessages.value.firstOrNull { it.id == messageId } ?: return null
        val card = msg.actions.firstOrNull { it.id == actionId } ?: return null
        val allTxs = repository.getAllTransactions()
        val scopeTxs = filterTransactionsForExport(
            allTxs = allTxs,
            scope = card.exportScope,
            categoryFilter = card.exportCategoryFilter,
            typeFilter = card.exportTypeFilter
        )
        val title = card.exportTitle.ifBlank { defaultExportTitle(card.exportScope, card.exportCategoryFilter) }
        val regenerated = runCatching {
            withContext(Dispatchers.IO) {
                LedgerExportEngine.exportToCache(app, card.exportFormat, title, scopeTxs)
            }
        }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: return null
        val ready = exportCandidate(regenerated.filePath).takeIf { it.isFile } ?: return null
        updateActionCard(messageId, actionId) { it.copy(exportedFile = regenerated) }
        persistMessageById(messageId)
        return ready.path
    }

    fun saveExportedFileToUri(filePath: String, targetUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val src = exportCandidate(filePath)
                check(src.isFile) { "临时导出文件不存在，请重新导出" }
                app.contentResolver.openOutputStream(targetUri)?.use { out ->
                    src.inputStream().use { input -> input.copyTo(out) }
                } ?: error("无法写入目标文件")
            }.onSuccess {
                _assistantBanner.value = "文件保存成功"
            }.onFailure { err ->
                if (err is CancellationException) throw err
                                _assistantBanner.value = "保存失败：${err.message}"
            }
        }
    }

    fun saveExportedPngToGallery(filePath: String, fileName: String) {
        launchChecked(Dispatchers.IO) {
            val src = exportCandidate(filePath)
            check(src.isFile) { "导出文件不存在" }
            val ok = LedgerExportEngine.savePngToGallery(app, src.path, src.name)
            _assistantBanner.value = if (ok) "账单长图已保存到相册 Pictures/HarvestBill" else "保存相册失败，可点「分享」发送"
        }
    }

    private suspend fun executeActionInDb(
        card: AssistantActionCard,
        allCats: List<CategoryEntity>
    ): StewardUndoSnapshot? = repository.runInTransaction {
        when (card.kind) {
            StewardActionKind.ADD_BILLS -> {
                val book = currentActiveBook()
                val deviceId = settingsStore.getOrCreateDeviceId()
                val inserted = mutableListOf<Long>()
                card.billsToAdd.forEach { d ->
                    val newId = repository.insertTransaction(
                        TransactionEntity(
                            amountCents = d.amountCents,
                            type = d.type.name,
                            categoryId = d.categoryId,
                            categoryName = d.categoryName,
                            merchant = d.merchant.ifBlank { d.categoryName },
                            paymentChannel = d.channel.name,
                            paymentMethod = "",
                            note = d.note,
                            timestamp = d.timestamp,
                            captureSource = d.captureSource.name,
                            bookId = book.bookId,
                            memberName = if (book.isShared) book.memberNickname else "",
                            originDeviceId = deviceId
                        )
                    )
                    if (newId > 0L) inserted += newId
                }
                if (book.isShared && inserted.isNotEmpty()) {
                    scheduleSharedBookAutoSync(book.bookId)
                }
                StewardUndoSnapshot.InsertedIds(inserted)
            }

            StewardActionKind.DELETE_BILLS -> {
                val backup = mutableListOf<TransactionEntity>()
                card.targets.distinctBy { it.id }.forEach { t ->
                    val existing = repository.getTransactionById(t.id) ?: return@forEach
                    backup += existing
                    repository.deleteTransaction(existing)
                }
                if (backup.isEmpty()) null else StewardUndoSnapshot.RestoredDeleted(backup)
            }

            StewardActionKind.UPDATE_BILLS -> {
                val backup = mutableListOf<TransactionEntity>()
                card.targets.distinctBy { it.id }.forEach { t ->
                    val existing = repository.getTransactionById(t.id) ?: return@forEach
                    backup += existing
                    val targetType = card.newType ?: TransactionType.fromName(existing.type)
                    val typeChanged = targetType.name != existing.type
                    val sameTypeCats = allCats.filter { it.type == targetType.name }
                    val resolvedCat = when {
                        card.newCategoryName.isNotBlank() -> {
                            sameTypeCats.firstOrNull { it.name == card.newCategoryName }
                                ?: sameTypeCats.firstOrNull { it.name.contains(card.newCategoryName) }
                                ?: if (typeChanged) sameTypeCats.lastOrNull() else null
                        }
                        typeChanged -> sameTypeCats.lastOrNull()
                        else -> null
                    }
                    // Never persist a cross-type category mismatch when type changed
                    if (typeChanged && resolvedCat == null) return@forEach
                    val updated = existing.copy(
                        type = targetType.name,
                        categoryId = resolvedCat?.id ?: existing.categoryId,
                        categoryName = resolvedCat?.name ?: existing.categoryName,
                        merchant = card.newMerchant.ifBlank { existing.merchant },
                        note = if (card.newNote.isNotBlank()) card.newNote else existing.note,
                        amountCents = card.newAmountCents ?: existing.amountCents
                    )
                    repository.updateTransaction(updated, learnMerchant = false)
                }
                if (backup.isEmpty()) null else StewardUndoSnapshot.RevertedUpdated(backup)
            }

            StewardActionKind.PIN_BILLS -> {
                val backup = mutableListOf<TransactionEntity>()
                card.targets.distinctBy { it.id }.forEach { t ->
                    val existing = repository.getTransactionById(t.id) ?: return@forEach
                    backup += existing
                    repository.setTransactionPinned(existing.id, card.pinned)
                }
                if (backup.isEmpty()) null else StewardUndoSnapshot.Pinned(backup.associate { it.id to it.isPinned })
            }

            StewardActionKind.EXPORT_BILLS -> null
        }
    }

    private suspend fun buildOfflineStewardReply(
        msgId: String,
        text: String,
        allTxs: List<TransactionEntity>,
        allCats: List<CategoryEntity>,
        settings: AppSettings,
        fallbackNotice: String?
    ): AssistantMessage {
        // 1. Offline export intent ("导出Excel / 导出PDF / 导出图片 / 生成长图 / 导出CSV")
        val negatesExport = text.contains("不要导出") || text.contains("别导出") || text.contains("不用导出")
        val wantsExport = !negatesExport && (
            text.contains("导出") || text.contains("长图") ||
                text.contains("报表") || text.contains("pdf", ignoreCase = true) ||
                text.contains("excel", ignoreCase = true) || text.contains("xlsx", ignoreCase = true) ||
                text.contains("csv", ignoreCase = true) ||
                (text.contains("生成") && (text.contains("表") || text.contains("图") || text.contains("文件")))
            )
        if (wantsExport) {
            val format = when {
                text.contains("pdf", ignoreCase = true) -> ExportFormat.PDF
                text.contains("图") || text.contains("png", ignoreCase = true) -> ExportFormat.IMAGE
                text.contains("csv", ignoreCase = true) -> ExportFormat.CSV
                else -> ExportFormat.EXCEL
            }
            val scope = when {
                text.contains("全部") || text.contains("所有") -> "ALL"
                text.contains("上月") || text.contains("上个月") -> "LAST_MONTH"
                else -> "CURRENT_MONTH"
            }
            val typeFilter = when {
                text.contains("只导出收入") || text.contains("收入报表") || text.contains("收入账单") || text.contains("本月收入") -> TransactionType.INCOME.name
                text.contains("只导出支出") || text.contains("支出报表") || text.contains("支出账单") || text.contains("本月支出") -> TransactionType.EXPENSE.name
                text.contains("只导出转账") || text.contains("内部转账") -> TransactionType.TRANSFER.name
                else -> ""
            }
            val mentionedCat = allCats.firstOrNull { cat ->
                text.contains(cat.name) || (cat.name.length >= 2 && text.contains(cat.name.take(2)))
            }?.name.orEmpty()
            val scopeTxs = filterTransactionsForExport(allTxs, scope, mentionedCat, typeFilter)
            val title = defaultExportTitle(scope, mentionedCat)
            val generated = withContext(Dispatchers.IO) {
                LedgerExportEngine.exportToCache(app, format, title, scopeTxs)
            }
            val exportCard = AssistantActionCard(
                kind = StewardActionKind.EXPORT_BILLS,
                summary = "已离线生成「$title」（${format.label}，共 ${scopeTxs.size} 笔）",
                status = AssistantActionStatus.EXECUTED,
                exportFormat = format,
                exportScope = scope,
                exportTitle = title,
                exportCategoryFilter = mentionedCat,
                exportTypeFilter = typeFilter,
                exportedFile = generated
            )
            val reply = buildString {
                if (!fallbackNotice.isNullOrBlank()) append(fallbackNotice).append('\n')
                append("已经为你离线生成「$title」的 ${format.label}（共 ${scopeTxs.size} 笔账单），可直接点击下方卡片保存或分享。")
            }
            return AssistantMessage(
                id = msgId,
                isUser = false,
                text = reply,
                actions = listOf(exportCard),
                engineBadge = "本地小管家"
            )
        }

        // 2. Offline duplicate detection ("查重" / "重复")
        if (text.contains("重复") || text.contains("查重") || text.contains("整理")) {
            val monthTxs = filterTransactionsForExport(allTxs, "CURRENT_MONTH", "", "")
            val dupPairs = repository.findPotentialDuplicateTransactions(monthTxs)
            if (dupPairs.isEmpty()) {
                val reply = buildString {
                    if (!fallbackNotice.isNullOrBlank()) append(fallbackNotice).append('\n')
                    append("已巡检本月共 ${monthTxs.size} 笔账单，暂未发现 10 分钟内同金额同商户的疑似重复记录，账本很干净。")
                }
                return AssistantMessage(id = msgId, isUser = false, text = reply, engineBadge = "本地小管家")
            }
            val toDeletePreviews = dupPairs.map { (_, dup) ->
                StewardTargetPreview(
                    id = dup.id,
                    merchant = dup.merchant,
                    categoryName = dup.categoryName,
                    amountCents = dup.amountCents,
                    type = TransactionType.fromName(dup.type),
                    timestamp = dup.timestamp
                )
            }
            val delCard = AssistantActionCard(
                kind = StewardActionKind.DELETE_BILLS,
                summary = "清理 ${toDeletePreviews.size} 笔疑似重复账单（保留较早记录）",
                targets = toDeletePreviews
            )
            val reply = buildString {
                if (!fallbackNotice.isNullOrBlank()) append(fallbackNotice).append('\n')
                append("巡检发现 ${dupPairs.size} 组疑似重复账单，已为你列出待清理的重复项，请仔细核对后再决定是否批准删除：")
            }
            return AssistantMessage(
                id = msgId,
                isUser = false,
                text = reply,
                actions = listOf(delCard),
                engineBadge = "本地小管家"
            )
        }

        // 3. Fallback to rich offline stats/Q&A
        return buildOfflineAssistantReply(
            text = text,
            fromVoice = false,
            allCats = allCats,
            settings = settings,
            fallbackNotice = fallbackNotice
        ).copy(id = msgId, engineBadge = "本地小管家")
    }

    private fun filterTransactionsForExport(
        allTxs: List<TransactionEntity>,
        scope: String,
        categoryFilter: String,
        typeFilter: String
    ): List<TransactionEntity> {
        val base = when (scope) {
            "ALL" -> allTxs
            "LAST_MONTH" -> {
                val (s, e) = monthRangeMillis(_selectedMonth.value.minusMonths(1))
                allTxs.filter { it.timestamp in s until e }
            }
            else -> {
                val (s, e) = monthRangeMillis(_selectedMonth.value)
                allTxs.filter { it.timestamp in s until e }
            }
        }
        return base.filter { tx ->
            val catOk = categoryFilter.isBlank() || tx.categoryName.contains(categoryFilter)
            val typeOk = typeFilter.isBlank() || tx.type.equals(typeFilter, ignoreCase = true)
            catOk && typeOk
        }
    }

    private fun defaultExportTitle(scope: String, categoryFilter: String): String {
        val ym = when (scope) {
            "LAST_MONTH" -> _selectedMonth.value.minusMonths(1)
            else -> _selectedMonth.value
        }
        val base = when (scope) {
            "ALL" -> "全部账单"
            else -> "${ym.year}年${ym.monthValue}月账单"
        }
        return if (categoryFilter.isNotBlank()) "${base}_${categoryFilter}" else base
    }

    private fun buildDetailedStewardContext(allTxs: List<TransactionEntity>):
        Pair<String, List<TransactionEntity>> {
        val ym = _selectedMonth.value
        val (s, e) = monthRangeMillis(ym)
        val monthTxs = allTxs.filter { it.timestamp in s until e }
        val expense = monthTxs.filter { it.type == TransactionType.EXPENSE.name }.sumOf { it.amountCents }
        val income = monthTxs.filter { it.type == TransactionType.INCOME.name }.sumOf { it.amountCents }
        val other = monthTxs.filter { it.type == TransactionType.TRANSFER.name }.sumOf { it.amountCents }
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)

        val topCats = monthTxs
            .filter { it.type == TransactionType.EXPENSE.name }
            .groupBy { it.categoryName }
            .mapValues { (_, list) -> list.sumOf { it.amountCents } }
            .entries
            .sortedByDescending { it.value }
            .take(6)
            .joinToString("，") { "${it.key} ¥${MoneyFormat.centsToYuanString(it.value)}" }

        val targetList = monthTxs.take(50)
        return buildString {
            append("当前查看月份：${ym.year}年${ym.monthValue}月（共 ${monthTxs.size} 笔，全库共 ${allTxs.size} 笔）\n")
            append("本月支出 ¥${MoneyFormat.centsToYuanString(expense)}，收入 ¥${MoneyFormat.centsToYuanString(income)}，其他 ¥${MoneyFormat.centsToYuanString(other)}，结余 ¥${MoneyFormat.centsToYuanString(income - expense)}\n")
            if (topCats.isNotBlank()) append("主要支出分类：$topCats\n")
            append("账单流水（格式：[#id] 时间 类型 商户(分类) 金额 渠道 备注）：\n")
            targetList.forEach { tx ->
                val t = TransactionType.fromName(tx.type).label
                val c = PaymentChannel.fromName(tx.paymentChannel).shortLabel
                val pinTag = if (tx.isPinned) "[置顶]" else ""
                val noteTag = if (tx.note.isNotBlank() && tx.note != tx.merchant) " 备注:${tx.note.take(16)}" else ""
                append("[#${tx.id}] ${fmt.format(Date(tx.timestamp))} $t ${tx.merchant}(${tx.categoryName}) ¥${MoneyFormat.centsToYuanString(tx.amountCents)} $c$pinTag$noteTag\n")
            }
        } to targetList
    }

    private suspend fun ensureSessionAndPersist(
        sessionId: String,
        mode: AiAssistantMode,
        msg: AssistantMessage
    ) {
        val existing = repository.getChatSession(sessionId)
        val now = System.currentTimeMillis()
        if (existing == null) {
            val autoTitle = msg.text.replace("\n", " ").trim().take(18).ifBlank { mode.label }
            repository.upsertChatSession(
                AiChatSessionEntity(
                    id = sessionId,
                    mode = mode.name,
                    title = autoTitle,
                    createdAt = now,
                    updatedAt = now,
                    messageCount = 1
                )
            )
        }
        persistMessageToSession(sessionId, msg)
    }

    private suspend fun persistMessageToSession(sessionId: String, msg: AssistantMessage) {
        val existing = repository.getChatSession(sessionId) ?: return
        val payload = AssistantPayloadCodec.encode(msg.bills, msg.actions)
        repository.upsertChatMessage(
            AiChatMessageEntity(
                id = msg.id,
                sessionId = sessionId,
                isUser = msg.isUser,
                text = msg.text,
                engineBadge = msg.engineBadge.orEmpty(),
                payloadJson = payload,
                timestamp = msg.timestamp
            )
        )
        val title = existing.title.ifBlank { msg.text.take(18) }
        val count = _assistantMessages.value.size.coerceAtLeast(existing.messageCount)
        repository.updateChatSessionMeta(sessionId, title, count)
    }

    private fun persistMessageById(messageId: String) {
        val sid = _activeSessionId.value ?: return
        val msg = _assistantMessages.value.firstOrNull { it.id == messageId } ?: return
        launchChecked { persistMessageToSession(sid, msg) }
    }

    private fun updateActionCard(
        messageId: String,
        actionId: String,
        transform: (AssistantActionCard) -> AssistantActionCard
    ) {
        _assistantMessages.update { list ->
            list.map { m ->
                if (m.id != messageId) m else m.copy(
                    actions = m.actions.map { a -> if (a.id == actionId) transform(a) else a }
                )
            }
        }
    }

    private fun updateStreamingMessage(msgId: String, transform: (AssistantMessage) -> AssistantMessage) {
        _assistantMessages.update { list ->
            list.map { if (it.id == msgId) transform(it) else it }
        }
    }

    fun confirmAssistantBillDraft(messageId: String, draftId: String) {
        changeDrafts(messageId, draftId)
    }

    fun confirmAllAssistantBillDrafts(messageId: String) {
        changeDrafts(messageId, null)
    }

    // 保留原签名；新调用点用下面的重载。
    fun saveEditedAssistantDraft(
        messageId: String, draftId: String, amountCents: Long, type: TransactionType,
        category: CategoryEntity, merchant: String, channel: PaymentChannel,
        note: String, timestamp: Long
    ) = saveEditedAssistantDraft(messageId, draftId, amountCents, type, category,
        merchant, channel, note, timestamp, "")

    fun saveEditedAssistantDraft(
        messageId: String, draftId: String, amountCents: Long, type: TransactionType,
        category: CategoryEntity, merchant: String, channel: PaymentChannel,
        note: String, timestamp: Long, paymentMethod: String
    ) {
        changeDrafts(messageId, draftId, paymentMethod = paymentMethod, learn = true) {
            it.copy(amountCents = amountCents, type = type, categoryId = category.id,
                categoryName = category.name, merchant = merchant.ifBlank { category.name },
                channel = channel, note = note, timestamp = timestamp)
        }
    }

    private fun changeDrafts(
        messageId: String,
        draftId: String?,
        dismiss: Boolean = false,
        paymentMethod: String = "",
        learn: Boolean = false,
        edit: (AssistantBillDraft) -> AssistantBillDraft = { it }
    ) {
        val sid = _activeSessionId.value ?: return
        launchChecked {
            val book = currentActiveBook()
            val deviceId = settingsStore.getOrCreateDeviceId()
            val changed = repository.runInTransaction {
                val row = repository.getChatMessages(sid).firstOrNull { it.id == messageId }
                    ?: error("消息已不存在，请重新打开对话")
                val (bills, actions) = AssistantPayloadCodec.decode(row.payloadJson)
                val pending = bills.filter {
                    !it.saved && !it.dismissed && (draftId == null || it.id == draftId)
                }
                val updates = pending.map { old ->
                    val d = edit(old)
                    if (dismiss) d.copy(dismissed = true) else {
                        val id = repository.insertTransaction(TransactionEntity(
                            amountCents = d.amountCents, type = d.type.name,
                            categoryId = d.categoryId, categoryName = d.categoryName,
                            merchant = d.merchant.ifBlank { d.categoryName },
                            paymentChannel = d.channel.name, paymentMethod = paymentMethod,
                            note = d.note, timestamp = d.timestamp, captureSource = d.captureSource.name,
                            bookId = book.bookId,
                            memberName = if (book.isShared) book.memberNickname else "",
                            originDeviceId = deviceId
                        ))
                        check(id > 0L) { "账单未写入" }
                        d.copy(saved = true)
                    }
                }.associateBy { it.id }
                if (updates.isNotEmpty()) {
                    repository.upsertChatMessage(row.copy(payloadJson = AssistantPayloadCodec.encode(
                        bills.map { updates[it.id] ?: it }, actions
                    )))
                }
                updates
            }
            if (changed.isEmpty()) return@launchChecked
            if (!dismiss && book.isShared) {
                scheduleSharedBookAutoSync(book.bookId)
            }
            if (_activeSessionId.value == sid) {
                updateStreamingMessage(messageId) { m ->
                    m.copy(bills = m.bills.map { changed[it.id] ?: it })
                }
                _assistantBanner.value = if (dismiss) "已忽略草稿" else "已入账 ${changed.size} 笔"
            }
            if (learn) changed.values.forEach { d ->
                if (d.merchant.isNotBlank() && d.merchant != d.categoryName) {
                    runCatching {
                        repository.learnMerchantRule(merchant = d.merchant, categoryId = d.categoryId,
                            categoryName = d.categoryName, type = d.type, source = RuleSource.USER_LEARNED)
                    }.onFailure {
                        if (it is CancellationException) throw it
                        postToast("账单已保存，但未能记住商户分类")
                    }
                }
            }
        }
    }

    private suspend fun buildOfflineAssistantReply(
        text: String,
        fromVoice: Boolean,
        allCats: List<CategoryEntity>,
        settings: AppSettings,
        fallbackNotice: String?
    ): AssistantMessage {
        if (NaturalLanguageBillParser.isLedgerQuestion(text)) {
            val (ym, txs, summary) = readMonthSnapshot()

            // Check if the user asked about a specific category (e.g. "餐饮花了多少")
            val mentionedCat = allCats.firstOrNull { cat ->
                val shortKey = cat.name.take(2)
                text.contains(cat.name) || (shortKey.length == 2 && text.contains(shortKey))
            }

            val topExpenses = txs
                .filter { it.type == TransactionType.EXPENSE.name }
                .groupBy { it.categoryName }
                .mapValues { (_, items) -> items.sumOf { it.amountCents } }
                .entries
                .sortedByDescending { it.value }
                .take(4)

            val answer = buildString {
                if (!fallbackNotice.isNullOrBlank()) {
                    append(fallbackNotice).append('\n')
                }
                if (mentionedCat != null) {
                    val catTxs = txs.filter { it.type == mentionedCat.type &&
                        (it.categoryId == mentionedCat.id || it.categoryName == mentionedCat.name) }
                    val catTotal = catTxs.sumOf { it.amountCents }
                    val pct = if (mentionedCat.type == TransactionType.EXPENSE.name && summary.expenseCents > 0) {
                        "（占总支出 ${percent(catTotal, summary.expenseCents)}%）"
                    } else ""
                    append("${ym.year}年${ym.monthValue}月「${mentionedCat.name}」共 ${catTxs.size} 笔，合计 ¥${MoneyFormat.centsToYuanString(catTotal)}$pct。\n\n")
                }
                append("${ym.year}年${ym.monthValue}月本地账单汇总（共 ${txs.size} 笔）：\n")
                append("• 支出：¥${MoneyFormat.centsToYuanString(summary.expenseCents)}\n")
                append("• 收入：¥${MoneyFormat.centsToYuanString(summary.incomeCents)}\n")
                if (summary.otherCents > 0L) {
                    append("• 其他/转账：¥${MoneyFormat.centsToYuanString(summary.otherCents)}\n")
                }
                append("• 结余：¥${MoneyFormat.centsToYuanString(summary.balanceCents)}")
                if (topExpenses.isNotEmpty()) {
                    append("\n\n支出排名前列：")
                    topExpenses.forEach { (cat, cents) ->
                        val pct = percent(cents, summary.expenseCents)
                        append("\n- $cat：¥${MoneyFormat.centsToYuanString(cents)}（${pct}%）")
                    }
                }
                if (!settings.aiEnabled || settings.aiApiKey.isBlank()) {
                    append("\n\n提示：在「设置 → AI 智能分类」配置 API Key 后，还可进行深度消费分析与复杂语境对话。")
                }
            }
            return AssistantMessage(
                isUser = false,
                text = answer,
                engineBadge = "离线统计"
            )
        }

        val parsed = NaturalLanguageBillParser.parseBills(text)
        if (parsed.isEmpty()) {
            val hint = buildString {
                if (!fallbackNotice.isNullOrBlank()) append(fallbackNotice).append('\n')
                append("没有在刚才这句话里识别到明确金额。你可以这样说：\n")
                append("• 中午瑞幸拿铁18块5，下午打车35\n")
                append("• 昨天发工资8500\n")
                append("• 我这个月花了多少钱？")
            }
            return AssistantMessage(
                isUser = false,
                text = hint,
                engineBadge = "离线解析"
            )
        }

        val offlineSettings = settings.copy(aiEnabled = false)
        val drafts = parsed.map { item ->
            val cls = app.classifier.classify(
                merchant = item.merchant,
                rawSummary = item.note,
                amountCents = item.amountCents,
                type = item.type,
                settings = offlineSettings
            )
            AssistantBillDraft(
                amountCents = item.amountCents,
                type = item.type,
                categoryId = cls.categoryId,
                categoryName = cls.categoryName,
                merchant = item.merchant,
                channel = item.channel,
                note = item.note,
                timestamp = item.timestamp,
                captureSource = if (fromVoice) CaptureSource.VOICE else CaptureSource.MANUAL
            )
        }

        val replyText = buildString {
            if (!fallbackNotice.isNullOrBlank()) append(fallbackNotice).append('\n')
            if (drafts.size == 1) {
                append("已为你离线识别出 1 笔账单，核对无误后点击「确认入账」即可：")
            } else {
                append("已为你拆分识别出 ${drafts.size} 笔账单，可逐笔修改或一键全部入账：")
            }
        }
        return AssistantMessage(
            isUser = false,
            text = replyText,
            bills = drafts,
            engineBadge = "离线解析"
        )
    }

    private suspend fun resolveCategory(
        desiredName: String,
        type: TransactionType,
        merchant: String,
        note: String,
        amountCents: Long,
        allCats: List<CategoryEntity>,
        settings: AppSettings
    ): CategoryEntity {
        val byType = allCats.filter { it.type == type.name }
        if (desiredName.isNotBlank()) {
            byType.firstOrNull { it.name == desiredName }?.let { return it }
            byType.firstOrNull { it.name.contains(desiredName) || desiredName.contains(it.name) }?.let { return it }
        }
        val cls = app.classifier.classify(
            merchant = merchant,
            rawSummary = note,
            amountCents = amountCents,
            type = type,
            settings = settings.copy(aiEnabled = false)
        )
        return allCats.firstOrNull { it.id == cls.categoryId }
            ?: byType.firstOrNull()
            ?: allCats.first()
    }

    private suspend fun buildLocalLedgerSnapshot(): String {
        val (ym, txs, summary) = readMonthSnapshot()
        val topExpense = txs
            .filter { it.type == TransactionType.EXPENSE.name }
            .groupBy { it.categoryName }
            .mapValues { (_, items) -> items.sumOf { it.amountCents } }
            .entries
            .sortedByDescending { it.value }
            .take(5)
            .joinToString("，") { "${it.key} ¥${MoneyFormat.centsToYuanString(it.value)}" }
        val recent = txs.take(8).joinToString("；") { tx ->
            val sign = if (tx.type == TransactionType.INCOME.name) "+" else "-"
            "${tx.merchant}(${tx.categoryName}) ${sign}¥${MoneyFormat.centsToYuanString(tx.amountCents)}"
        }
        return buildString {
            append("${ym.year}年${ym.monthValue}月：共${txs.size}笔，")
            append("支出¥${MoneyFormat.centsToYuanString(summary.expenseCents)}，")
            append("收入¥${MoneyFormat.centsToYuanString(summary.incomeCents)}，")
            append("其他¥${MoneyFormat.centsToYuanString(summary.otherCents)}，")
            append("结余¥${MoneyFormat.centsToYuanString(summary.balanceCents)}。")
            if (topExpense.isNotBlank()) append("\n主要支出分类：$topExpense。")
            if (recent.isNotBlank()) append("\n最近账单：$recent。")
        }
    }

    private fun monthRangeMillis(ym: YearMonth): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        val start = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return start to end
    }
}
