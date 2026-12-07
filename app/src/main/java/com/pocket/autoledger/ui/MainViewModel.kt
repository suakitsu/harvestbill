package com.pocket.autoledger.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.classifier.AiChatTurn
import com.pocket.autoledger.data.db.CaptureLogEntity
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.CategoryTotal
import com.pocket.autoledger.data.db.MerchantRuleEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.CaptureStatus
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.prefs.AppSettings
import com.pocket.autoledger.ocr.UniversalOcrBillParser
import com.pocket.autoledger.parser.NaturalLanguageBillParser
import com.pocket.autoledger.service.AutoLedgerAccessibilityService
import com.pocket.autoledger.service.KeepAliveForegroundService
import com.pocket.autoledger.util.HyperOsHelper
import com.pocket.autoledger.util.PermissionHealth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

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
    val engineBadge: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val statusHint: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AutoLedgerApp
    private val repository = app.repository
    private val settingsStore = app.settingsStore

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

    private var assistantStreamJob: Job? = null

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val categories: StateFlow<List<CategoryEntity>> = repository.observeCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val rules: StateFlow<List<MerchantRuleEntity>> = repository.observeRules()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val captureLogs: StateFlow<List<CaptureLogEntity>> = repository.observeCaptureLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val monthlyTransactions: StateFlow<List<TransactionEntity>> = _selectedMonth
        .flatMapLatest { ym ->
            val (start, end) = monthRangeMillis(ym)
            repository.observeTransactionsInRange(start, end)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val baseTransactions: StateFlow<List<TransactionEntity>> = _searchQuery
        .flatMapLatest { raw ->
            val q = raw.trim()
            if (q.isEmpty()) monthlyTransactions else repository.searchTransactions(q)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val displayedTransactions: StateFlow<List<TransactionEntity>> = combine(
        baseTransactions,
        _ledgerFilter
    ) { list, filter ->
        val targetType = filter.txType?.name
        if (targetType == null) list else list.filter { it.type == targetType }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val monthlySummary: StateFlow<MonthlySummary> = monthlyTransactions
        .combine(_selectedMonth) { list, _ ->
            var expense = 0L
            var income = 0L
            var other = 0L
            list.forEach { tx ->
                when (TransactionType.fromName(tx.type)) {
                    TransactionType.EXPENSE -> expense += tx.amountCents
                    TransactionType.INCOME -> income += tx.amountCents
                    TransactionType.TRANSFER -> other += tx.amountCents
                }
            }
            MonthlySummary(expenseCents = expense, incomeCents = income, otherCents = other)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MonthlySummary())

    val categoryTotals: StateFlow<List<CategoryTotal>> = combine(_selectedMonth, _statsFilter) { ym, filter ->
        ym to filter
    }.flatMapLatest { (ym, filter) ->
        val (start, end) = monthRangeMillis(ym)
        val targetType = filter.txType
        if (targetType == null) {
            repository.observeAllCategoryTotals(start, end)
        } else {
            repository.observeCategoryTotals(targetType, start, end)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
        }
    }

    fun refreshPermissions() {
        viewModelScope.launch(Dispatchers.IO) {
            _permissionHealth.value = HyperOsHelper.inspectHealth(app)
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
        timestamp: Long
    ) {
        viewModelScope.launch {
            if (existingId == null || existingId == 0L) {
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
                        captureSource = CaptureSource.MANUAL.name
                    )
                )
                postToast("已保存记账")
            } else {
                val oldList = monthlyTransactions.value
                val old = oldList.firstOrNull { it.id == existingId }
                val updated = TransactionEntity(
                    id = existingId,
                    amountCents = amountCents,
                    type = type.name,
                    categoryId = category.id,
                    categoryName = category.name,
                    merchant = merchant.ifBlank { category.name },
                    paymentChannel = channel.name,
                    paymentMethod = paymentMethod,
                    note = note,
                    timestamp = timestamp,
                    captureSource = old?.captureSource ?: CaptureSource.MANUAL.name,
                    rawSummary = old?.rawSummary ?: "",
                    fingerprint = old?.fingerprint ?: "",
                    isPinned = old?.isPinned ?: false
                )
                repository.updateTransaction(updated, learnMerchant = true)
                postToast("已更新账单，并记住该商户分类")
            }
        }
    }

    fun togglePinTransaction(tx: TransactionEntity) {
        viewModelScope.launch {
            val nextPinned = !tx.isPinned
            repository.setTransactionPinned(tx.id, nextPinned)
            postToast(if (nextPinned) "已置顶该账单" else "已取消置顶")
        }
    }

    fun deleteTransaction(tx: TransactionEntity) {
        viewModelScope.launch {
            repository.deleteTransaction(tx)
            postToast("已删除账单")
        }
    }

    fun addCategory(name: String, type: TransactionType, iconKey: String, colorHex: Long) {
        viewModelScope.launch {
            val id = repository.addCategory(name, type, iconKey, colorHex)
            postToast(if (id > 0) "已添加分类「$name」" else "分类名称无效或已存在")
        }
    }

    fun deleteCategory(category: CategoryEntity) {
        viewModelScope.launch {
            repository.deleteCategory(category)
            postToast("已删除分类「${category.name}」")
        }
    }

    fun addRule(keyword: String, mode: RuleMatchMode, category: CategoryEntity) {
        viewModelScope.launch {
            repository.addCustomRule(keyword, mode, category)
            postToast("已添加规则：$keyword → ${category.name}")
        }
    }

    fun deleteRule(rule: MerchantRuleEntity) {
        viewModelScope.launch {
            repository.deleteRule(rule)
            postToast("已删除规则「${rule.keyword}」")
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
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

    fun recognizeScreenshotUri(uri: Uri) {
        viewModelScope.launch {
            postToast("正在离线 OCR 识别账单截图…")
            runCatching {
                val lines = app.ocrEngine.recognizeUri(app, uri)
                val candidate = UniversalOcrBillParser.parse(
                    rawOcrLines = lines,
                    sourcePackage = "gallery.ocr",
                    strictPaymentContext = false
                )
                if (candidate != null) {
                    app.coordinator.processCandidate(
                        candidate = candidate,
                        sourcePackage = "gallery.ocr",
                        bypassEnabledCheck = true
                    )
                    postToast("OCR 识图完成：${candidate.merchant} ¥${com.pocket.autoledger.data.model.MoneyFormat.centsToYuanString(candidate.amountCents)}")
                } else {
                    repository.logCapture(
                        source = CaptureSource.OCR.name,
                        packageName = "gallery.ocr",
                        status = CaptureStatus.UNMATCHED,
                        summary = "相册截图未识别到有效金额 (${lines.size}行)",
                        rawText = lines.joinToString("\n")
                    )
                    postToast("未在截图中识别到有效金额，原始文本已记入识别日志")
                }
            }.onFailure { err ->
                postToast("OCR 识图失败：${err.message}")
            }
        }
    }

    fun simulatePayment(channel: PaymentChannel) {
        app.coordinator.simulatePayment(channel)
        postToast("已触发一笔${channel.shortLabel}模拟付款")
    }

    fun clearLogs() {
        viewModelScope.launch {
            repository.clearLogs()
            postToast("已清空识别日志")
        }
    }

    fun fetchAiModels(baseUrl: String, apiKey: String, onSuccess: (List<String>) -> Unit = {}) {
        viewModelScope.launch {
            _isFetchingModels.value = true
            val result = app.aiClient.fetchModels(baseUrl, apiKey)
            _isFetchingModels.value = false
            result.fold(
                onSuccess = { models ->
                    _fetchedModels.value = models
                    postToast("已获取 ${models.size} 个可用模型，请点击选择")
                    onSuccess(models)
                },
                onFailure = { err ->
                    postToast("获取模型列表失败：${err.message}")
                }
            )
        }
    }

    fun testAiConnection(baseUrl: String, apiKey: String, model: String) {
        viewModelScope.launch {
            postToast("正在测试 AI 接口连接…")
            val result = app.aiClient.testConnection(baseUrl, apiKey, model)
            postToast(result.fold(onSuccess = { it }, onFailure = { it.message ?: "连接失败" }))
        }
    }

    suspend fun exportCsv(): String = repository.exportCsv()

    suspend fun exportJson(): String = repository.exportBackupJson()

    fun importJson(json: String) {
        viewModelScope.launch {
            runCatching { repository.importBackupJson(json) }
                .onSuccess { (txCount, ruleCount) ->
                    postToast("恢复成功：导入 $txCount 条账单、$ruleCount 条自定义规则")
                }
                .onFailure {
                    postToast("导入失败：文件格式不正确 (${it.message})")
                }
        }
    }

    fun clearAssistantChat() {
        assistantStreamJob?.cancel()
        assistantStreamJob = null
        _isAssistantThinking.value = false
        _assistantMessages.value = emptyList()
        _assistantBanner.value = null
    }

    fun stopAssistantStreaming() {
        assistantStreamJob?.cancel()
        assistantStreamJob = null
        _isAssistantThinking.value = false
        _assistantMessages.update { list ->
            list.mapNotNull { m ->
                if (!m.isStreaming) m
                else if (m.text.isBlank()) null
                else m.copy(isStreaming = false, statusHint = null)
            }
        }
    }

    fun consumeAssistantBanner() {
        _assistantBanner.value = null
    }

    fun dismissAssistantBillDraft(messageId: String, draftId: String) {
        _assistantMessages.update { messages ->
            messages.map { m ->
                if (m.id != messageId) m else m.copy(
                    bills = m.bills.map { d -> if (d.id == draftId && !d.saved) d.copy(dismissed = true) else d }
                )
            }
        }
    }

    fun sendAssistantMessage(rawInput: String, fromVoice: Boolean = false) {
        val text = rawInput.trim()
        if (text.isEmpty() || _isAssistantThinking.value) return

        val historyBefore = _assistantMessages.value
            .filter { !it.isStreaming && it.text.isNotBlank() }
            .map { msg ->
                AiChatTurn(
                    role = if (msg.isUser) "user" else "assistant",
                    content = msg.text
                )
            }

        _assistantMessages.update { list ->
            list + AssistantMessage(
                isUser = true,
                text = text,
                engineBadge = if (fromVoice) "语音" else null
            )
        }

        assistantStreamJob?.cancel()
        assistantStreamJob = viewModelScope.launch {
            _isAssistantThinking.value = true
            var streamingMsgId: String? = null
            try {
                val currentSettings = settingsStore.current()
                val allCats = repository.getAllCategories()
                val useAi = currentSettings.aiEnabled && currentSettings.aiApiKey.isNotBlank()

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
                            engineBadge = "AI 对话",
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
                        updateStreamingMessage(msgId) { cur ->
                            cur.copy(
                                text = response.reply,
                                bills = drafts,
                                isStreaming = false,
                                statusHint = null
                            )
                        }
                        return@launch
                    } else {
                        val errMsg = aiResult.exceptionOrNull()?.message.orEmpty()
                        val fallbackMsg = buildOfflineAssistantReply(
                            text = text,
                            fromVoice = fromVoice,
                            allCats = allCats,
                            settings = currentSettings,
                            fallbackNotice = "AI 暂未响应（${errMsg.take(36)}），已自动切回离线语义解析："
                        )
                        // Replace empty streaming placeholder cleanly with offline fallback
                        _assistantMessages.update { list ->
                            list.map { if (it.id == msgId) fallbackMsg else it }
                        }
                        return@launch
                    }
                }

                // Pure offline mode (works immediately without API key!)
                val offlineMsg = buildOfflineAssistantReply(
                    text = text,
                    fromVoice = fromVoice,
                    allCats = allCats,
                    settings = currentSettings,
                    fallbackNotice = null
                )
                _assistantMessages.update { it + offlineMsg }
            } catch (ce: CancellationException) {
                val id = streamingMsgId
                if (id != null) {
                    _assistantMessages.update { list ->
                        list.mapNotNull { m ->
                            if (m.id != id) m
                            else if (m.text.isBlank()) null
                            else m.copy(isStreaming = false, statusHint = null)
                        }
                    }
                }
                throw ce
            } finally {
                _isAssistantThinking.value = false
            }
        }
    }

    private fun updateStreamingMessage(msgId: String, transform: (AssistantMessage) -> AssistantMessage) {
        _assistantMessages.update { list ->
            list.map { if (it.id == msgId) transform(it) else it }
        }
    }

    fun confirmAssistantBillDraft(messageId: String, draftId: String) {
        val msg = _assistantMessages.value.firstOrNull { it.id == messageId } ?: return
        val draft = msg.bills.firstOrNull { it.id == draftId } ?: return
        if (draft.saved || draft.dismissed) return

        // Synchronous atomic lock BEFORE coroutine launch prevents double-tap duplicate inserts
        markDraftsSaved(messageId, setOf(draftId), saved = true)

        viewModelScope.launch {
            runCatching {
                repository.insertTransaction(
                    TransactionEntity(
                        amountCents = draft.amountCents,
                        type = draft.type.name,
                        categoryId = draft.categoryId,
                        categoryName = draft.categoryName,
                        merchant = draft.merchant.ifBlank { draft.categoryName },
                        paymentChannel = draft.channel.name,
                        paymentMethod = "",
                        note = draft.note,
                        timestamp = draft.timestamp,
                        captureSource = draft.captureSource.name
                    )
                )
            }.onSuccess {
                _assistantBanner.value = "已入账：${draft.merchant} ¥${MoneyFormat.centsToYuanString(draft.amountCents)}"
            }.onFailure { err ->
                markDraftsSaved(messageId, setOf(draftId), saved = false)
                _assistantBanner.value = "入账失败：${err.message ?: "请重试"}"
            }
        }
    }

    fun confirmAllAssistantBillDrafts(messageId: String) {
        val msg = _assistantMessages.value.firstOrNull { it.id == messageId } ?: return
        val unsaved = msg.bills.filter { !it.saved && !it.dismissed }
        if (unsaved.isEmpty()) return

        val targetIds = unsaved.map { it.id }.toSet()
        // Synchronous atomic lock BEFORE coroutine launch prevents double-tap batch duplicates
        markDraftsSaved(messageId, targetIds, saved = true)

        viewModelScope.launch {
            runCatching {
                unsaved.forEach { draft ->
                    repository.insertTransaction(
                        TransactionEntity(
                            amountCents = draft.amountCents,
                            type = draft.type.name,
                            categoryId = draft.categoryId,
                            categoryName = draft.categoryName,
                            merchant = draft.merchant.ifBlank { draft.categoryName },
                            paymentChannel = draft.channel.name,
                            paymentMethod = "",
                            note = draft.note,
                            timestamp = draft.timestamp,
                            captureSource = draft.captureSource.name
                        )
                    )
                }
            }.onSuccess {
                _assistantBanner.value = "已批量入账 ${unsaved.size} 笔账单"
            }.onFailure { err ->
                markDraftsSaved(messageId, targetIds, saved = false)
                _assistantBanner.value = "批量入账失败：${err.message ?: "请重试"}"
            }
        }
    }

    fun saveEditedAssistantDraft(
        messageId: String,
        draftId: String,
        amountCents: Long,
        type: TransactionType,
        category: CategoryEntity,
        merchant: String,
        channel: PaymentChannel,
        note: String,
        timestamp: Long
    ) {
        val msg = _assistantMessages.value.firstOrNull { it.id == messageId } ?: return
        val oldDraft = msg.bills.firstOrNull { it.id == draftId } ?: return
        if (oldDraft.saved || oldDraft.dismissed) return

        val cleanMerchant = merchant.ifBlank { category.name }
        // Synchronously update & lock draft so rapid re-entry can never double-save
        _assistantMessages.update { messages ->
            messages.map { m ->
                if (m.id != messageId) m else m.copy(
                    bills = m.bills.map { d ->
                        if (d.id != draftId) d else d.copy(
                            amountCents = amountCents,
                            type = type,
                            categoryId = category.id,
                            categoryName = category.name,
                            merchant = cleanMerchant,
                            channel = channel,
                            note = note,
                            timestamp = timestamp,
                            saved = true
                        )
                    }
                )
            }
        }

        viewModelScope.launch {
            runCatching {
                repository.insertTransaction(
                    TransactionEntity(
                        amountCents = amountCents,
                        type = type.name,
                        categoryId = category.id,
                        categoryName = category.name,
                        merchant = cleanMerchant,
                        paymentChannel = channel.name,
                        paymentMethod = "",
                        note = note,
                        timestamp = timestamp,
                        captureSource = oldDraft.captureSource.name
                    )
                )
                if (cleanMerchant.isNotBlank() && cleanMerchant != category.name) {
                    repository.learnMerchantRule(
                        merchant = cleanMerchant,
                        categoryId = category.id,
                        categoryName = category.name,
                        type = type,
                        source = RuleSource.USER_LEARNED
                    )
                }
            }.onSuccess {
                _assistantBanner.value = "已核对并入账：$cleanMerchant ¥${MoneyFormat.centsToYuanString(amountCents)}"
            }.onFailure { err ->
                markDraftsSaved(messageId, setOf(draftId), saved = false)
                _assistantBanner.value = "入账失败：${err.message ?: "请重试"}"
            }
        }
    }

    private fun markDraftsSaved(messageId: String, draftIds: Set<String>, saved: Boolean) {
        _assistantMessages.update { messages ->
            messages.map { m ->
                if (m.id != messageId) m else m.copy(
                    bills = m.bills.map { d -> if (d.id in draftIds) d.copy(saved = saved) else d }
                )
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
            val ym = _selectedMonth.value
            val summary = monthlySummary.value
            val txs = monthlyTransactions.value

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
                    val catTxs = txs.filter { it.categoryId == mentionedCat.id || it.categoryName == mentionedCat.name }
                    val catTotal = catTxs.sumOf { it.amountCents }
                    val pct = if (mentionedCat.type == TransactionType.EXPENSE.name && summary.expenseCents > 0) {
                        "（占总支出 ${catTotal * 100 / summary.expenseCents}%）"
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
                        val pct = if (summary.expenseCents > 0) (cents * 100 / summary.expenseCents) else 0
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

    private fun buildLocalLedgerSnapshot(): String {
        val ym = _selectedMonth.value
        val summary = monthlySummary.value
        val txs = monthlyTransactions.value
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
