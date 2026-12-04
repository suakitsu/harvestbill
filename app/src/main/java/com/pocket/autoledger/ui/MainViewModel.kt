package com.pocket.autoledger.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocket.autoledger.AutoLedgerApp
import com.pocket.autoledger.data.db.CaptureLogEntity
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.CategoryTotal
import com.pocket.autoledger.data.db.MerchantRuleEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.CaptureStatus
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.RuleMatchMode
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.prefs.AppSettings
import com.pocket.autoledger.ocr.UniversalOcrBillParser
import com.pocket.autoledger.service.AutoLedgerAccessibilityService
import com.pocket.autoledger.service.KeepAliveForegroundService
import com.pocket.autoledger.util.HyperOsHelper
import com.pocket.autoledger.util.PermissionHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.ZoneId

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

    private fun monthRangeMillis(ym: YearMonth): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        val start = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return start to end
    }
}
