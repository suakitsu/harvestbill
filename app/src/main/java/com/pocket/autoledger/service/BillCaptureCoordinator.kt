package com.pocket.autoledger.service

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.classifier.BillClassifier
import com.pocket.autoledger.classifier.ClassificationResult
import com.pocket.autoledger.data.db.CategoryEntity
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.CaptureStatus
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.RecordMode
import com.pocket.autoledger.data.model.RuleSource
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.prefs.AppSettings
import com.pocket.autoledger.data.prefs.SettingsStore
import com.pocket.autoledger.data.repository.LedgerRepository
import com.pocket.autoledger.overlay.ConfirmOverlayManager
import com.pocket.autoledger.parser.AlipayScreenParser
import com.pocket.autoledger.parser.BillCandidate
import com.pocket.autoledger.parser.BillDeduplicator
import com.pocket.autoledger.parser.DedupDecision
import com.pocket.autoledger.parser.EcommerceScreenParser
import com.pocket.autoledger.parser.QQScreenParser
import com.pocket.autoledger.parser.UnmatchedBillAiFallback
import com.pocket.autoledger.parser.WeChatScreenParser
import com.pocket.autoledger.util.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class BillCaptureCoordinator(
    private val context: Context,
    private val repository: LedgerRepository,
    private val settingsStore: SettingsStore,
    private val classifier: BillClassifier,
    private val aiClient: AiCategoryClient? = null
) {
    private val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, error ->
        android.util.Log.e("BillCapture", "后台采集任务异常：${error.javaClass.simpleName}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val captureMutex = Mutex()
    private val deduplicator = BillDeduplicator(
        windowMs = 20_000L,
        repeatScreenWindowMs = 120_000L,
        monotonicNowMs = { SystemClock.elapsedRealtime() }
    )
    private val overlayManager = ConfirmOverlayManager(context)
    private val unmatchedAiFallback = UnmatchedBillAiFallback()
    @Volatile
    private var cachedSettings: AppSettings = AppSettings()
    @Volatile
    private var snapshotReady: Boolean = false

    private fun launchCapture(block: suspend CoroutineScope.() -> Unit) =
        scope.launch {
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                android.util.Log.e("BillCapture", "采集任务失败：${e.javaClass.simpleName}")
            }
        }

    init {
        launchCapture {
            settingsStore.settingsFlow.collectLatest {
                cachedSettings = it
                snapshotReady = true
            }
        }
    }

    internal fun allowsNotification(pkg: String): Boolean {
        // On cold start before DataStore emits its first snapshot, allow through to async processCandidate
        // which strictly re-reads live settingsStore.current() before persisting anything (never drop first payment!).
        if (!snapshotReady) return true
        val s = cachedSettings
        return s.autoLedgerEnabled && s.listenNotifications &&
            isSourcePackageAuthorized(s, CaptureSource.NOTIFICATION, pkg)
    }
    private val inFlightLock = Any()
    private val inFlightCandidates = ArrayList<BillCandidate>()

    private fun hasInFlightMatch(candidate: BillCandidate): Boolean = synchronized(inFlightLock) {
        inFlightCandidates.any { existing ->
            BillDeduplicator.isLikelySameBill(
                existingChannel = existing.channel,
                existingType = existing.type,
                existingAmountCents = existing.amountCents,
                existingMerchant = existing.merchant,
                existingRawSummary = existing.rawSummary,
                incoming = candidate
            )
        }
    }

    private fun addInFlight(candidate: BillCandidate) = synchronized(inFlightLock) {
        inFlightCandidates.add(candidate)
    }

    private fun removeInFlight(candidate: BillCandidate) = synchronized(inFlightLock) {
        val idx = inFlightCandidates.indexOfFirst { it === candidate }
        if (idx >= 0) inFlightCandidates.removeAt(idx)
    }

    fun onCandidateCaptured(
        candidate: BillCandidate,
        sourcePackage: String,
        bypassEnabledCheck: Boolean = false,
        bypassDedup: Boolean = false
    ) {
        launchCapture {
            processCandidate(candidate, sourcePackage, bypassEnabledCheck, bypassDedup)
        }
    }

    /**
     * Low-power closed-loop AI fallback for rare (<1%) suspected financial texts that did not match
     * either DynamicRuleEngine or built-in parsers.
     * Fast-exits in ~1ns via RAM-cached settings when disabled; enforces source-package authorization,
     * privacy masking (only sanitizedText leaves device), atomic single-flight cooldown, and amount grounding.
     */
    fun onUnmatchedTextCandidate(
        source: CaptureSource,
        sourcePackage: String,
        rawText: String,
        notificationTitle: String = "",
        nowMs: Long = System.currentTimeMillis()
    ) {
        val client = aiClient ?: return
        val fastSettings = cachedSettings
        if (!fastSettings.autoLedgerEnabled ||
            !fastSettings.aiEnabled ||
            !fastSettings.aiFallbackBillParseEnabled ||
            fastSettings.aiApiKey.isBlank()
        ) return
        if (!isSourcePackageAuthorized(fastSettings, source, sourcePackage)) return

        val pre = unmatchedAiFallback.evaluatePreFilter(
            packageName = sourcePackage,
            rawText = rawText,
            source = source,
            notificationTitle = notificationTitle
        )
        if (!pre.qualified) return

        scope.launch {
            val settings = settingsStore.current()
            if (!settings.autoLedgerEnabled ||
                !settings.aiEnabled ||
                !settings.aiFallbackBillParseEnabled ||
                settings.aiApiKey.isBlank()
            ) return@launch
            if (!isSourcePackageAuthorized(settings, source, sourcePackage)) return@launch

            val monoNow = SystemClock.elapsedRealtime()
            if (!unmatchedAiFallback.tryAcquireSlot(sourcePackage, pre.sanitizedText, monoNow)) {
                return@launch
            }
            var keepDedup = false
            try {
                val extracted = client.extractStructuredBill(
                    baseUrl = settings.aiBaseUrl,
                    apiKey = settings.aiApiKey,
                    model = settings.aiModel,
                    source = source,
                    packageName = sourcePackage,
                    sanitizedText = pre.sanitizedText,
                    nowMs = nowMs
                )
                keepDedup = true
                if (extracted != null) {
                    // Re-verify ALL live AI & source authorizations before feeding back into coordinator
                    val liveSettings = settingsStore.current()
                    if (!liveSettings.autoLedgerEnabled ||
                        !liveSettings.aiEnabled ||
                        !liveSettings.aiFallbackBillParseEnabled
                    ) return@launch
                    if (!isSourcePackageAuthorized(liveSettings, source, sourcePackage)) return@launch
                    processCandidate(
                        candidate = extracted,
                        sourcePackage = sourcePackage,
                        bypassEnabledCheck = false,
                        bypassDedup = false
                    )
                }
            } finally {
                unmatchedAiFallback.releaseSlot(sourcePackage, pre.sanitizedText, keepDedup = keepDedup)
            }
        }
    }

    private fun isSourcePackageAuthorized(
        settings: AppSettings,
        source: CaptureSource,
        sourcePackage: String
    ): Boolean {
        if (source == CaptureSource.NOTIFICATION && !settings.listenNotifications) return false
        return when {
            sourcePackage == WeChatScreenParser.PACKAGE_NAME -> settings.listenWechat
            sourcePackage == AlipayScreenParser.PACKAGE_NAME -> settings.listenAlipay
            QQScreenParser.isSupportedPackage(sourcePackage) -> settings.listenWechat || settings.listenEcommerce
            EcommerceScreenParser.isSupportedPackage(sourcePackage) &&
                (source == CaptureSource.ACCESSIBILITY || source == CaptureSource.OCR) -> settings.listenEcommerce
            else -> true
        }
    }

    suspend fun processCandidate(
        candidate: BillCandidate,
        sourcePackage: String,
        bypassEnabledCheck: Boolean = false,
        bypassDedup: Boolean = false
    ) {
        captureMutex.withLock {
            processCandidateLocked(candidate, sourcePackage, bypassEnabledCheck, bypassDedup)
        }
    }

    private suspend fun processCandidateLocked(
        candidate: BillCandidate,
        sourcePackage: String,
        bypassEnabledCheck: Boolean,
        bypassDedup: Boolean
    ) {
        repository.ensureInitialized()
        val settings = settingsStore.current()
        if (!bypassEnabledCheck) {
            if (!settings.autoLedgerEnabled) return
            if (!isSourcePackageAuthorized(settings, candidate.source, sourcePackage)) return
            if (candidate.channel == PaymentChannel.WECHAT && !settings.listenWechat) return
            if (candidate.channel == PaymentChannel.ALIPAY && !settings.listenAlipay) return
            if (candidate.channel in setOf(
                    PaymentChannel.JD, PaymentChannel.TAOBAO, PaymentChannel.MEITUAN,
                    PaymentChannel.DOUYIN, PaymentChannel.PDD, PaymentChannel.UNIONPAY
                ) && (candidate.source == CaptureSource.ACCESSIBILITY || candidate.source == CaptureSource.OCR) &&
                !settings.listenEcommerce
            ) return
            if (candidate.source == CaptureSource.NOTIFICATION && !settings.listenNotifications) return
            if (candidate.type == TransactionType.TRANSFER && !settings.recordTransfers) return
        }

        var acceptedByDedup = false
        // Always guard against concurrent active overlay or in-flight commit even on manual retry
        if (overlayManager.hasPendingMatch(candidate) || hasInFlightMatch(candidate)) {
            return
        }

        suspend fun runDedupEval(): DedupDecision = deduplicator.evaluateForCapture(
            candidate = candidate,
            bypassShortCooldown = bypassDedup,
            findDbRecentList = { fp, win, refTs -> repository.findRecentDuplicates(fp, win, refTs) },
            findDbRecentCrossChannelList = { type, amount, win, refTs ->
                repository.findRecentListByAmountAndType(type, amount, win, refTs)
            }
        )

        var decision = runDedupEval()
        if (decision is DedupDecision.MergeIntoExisting) {
            val existing = repository.getTransactionById(decision.existingTransactionId)
            if (existing != null) {
                val newMerchant = decision.betterMerchant ?: existing.merchant
                val newMethod = decision.betterPaymentMethod ?: existing.paymentMethod
                val reClassified = if (decision.betterMerchant != null) {
                    runCatching {
                        classifier.classify(
                            merchant = newMerchant,
                            rawSummary = candidate.rawSummary,
                            amountCents = existing.amountCents,
                            type = TransactionType.fromName(existing.type),
                            settings = settings
                        )
                    }.getOrNull()
                } else null

                val updated = repository.mergeTransactionMetadata(
                    id = existing.id,
                    merchant = decision.betterMerchant,
                    paymentMethod = decision.betterPaymentMethod,
                    categoryId = reClassified?.categoryId,
                    categoryName = reClassified?.categoryName
                )
                if (updated) {
                    deduplicator.confirmMerged(existing.id, decision.betterMerchant, decision.betterPaymentMethod)
                    repository.logCapture(
                        source = candidate.source.name,
                        packageName = sourcePackage,
                        status = CaptureStatus.MERGED,
                        summary = "合并补全：商户=$newMerchant / 方式=$newMethod",
                        rawText = candidate.rawSummary
                    )
                    return
                }
            }
            // Target row was deleted before merge: invalidate stale cache and re-evaluate once
            deduplicator.invalidateByTxId(decision.existingTransactionId)
            decision = runDedupEval()
        }

        when (decision) {
            is DedupDecision.DropDuplicate -> {
                repository.logCapture(
                    source = candidate.source.name,
                    packageName = sourcePackage,
                    status = CaptureStatus.IGNORED_DUPLICATE,
                    summary = "${candidate.channel.shortLabel} ${MoneyFormat.centsToDisplay(candidate.amountCents, candidate.type)} (${decision.reason})",
                    rawText = candidate.rawSummary
                )
                return
            }
            is DedupDecision.MergeIntoExisting -> return
            DedupDecision.AcceptNew -> {
                acceptedByDedup = true
            }
        }

        val canDrawOverlay = Settings.canDrawOverlays(context)
        if (settings.recordMode == RecordMode.FLOATING_CONFIRM && !canDrawOverlay) {
            // NEVER silently bypass user confirmation when user selected FLOATING_CONFIRM!
            if (acceptedByDedup) withContext(NonCancellable) { deduplicator.releasePending(candidate) }
            repository.logCapture(
                source = candidate.source.name,
                packageName = sourcePackage,
                status = CaptureStatus.UNMATCHED,
                summary = "悬浮窗未授权，已拦截静默直存：${candidate.channel.shortLabel} ${MoneyFormat.centsToDisplay(candidate.amountCents, candidate.type)}",
                rawText = candidate.rawSummary
            )
            NotificationHelper.showOverlayRequiredNotification(
                context = context,
                amountCents = candidate.amountCents,
                type = candidate.type,
                merchant = candidate.merchant,
                channel = candidate.channel
            )
            return
        }

        val classification = try {
            classifier.classify(
                merchant = candidate.merchant,
                rawSummary = candidate.rawSummary,
                amountCents = candidate.amountCents,
                type = candidate.type,
                settings = settings
            )
        } catch (t: Throwable) {
            if (t is CancellationException) {
                if (acceptedByDedup) withContext(NonCancellable) { deduplicator.releasePending(candidate) }
                throw t
            }
            val fallbackCat = runCatching { repository.getCategoriesByType(candidate.type).lastOrNull() }.getOrNull()
            ClassificationResult(
                categoryId = fallbackCat?.id ?: 0L,
                categoryName = fallbackCat?.name ?: candidate.type.label,
                matchedTier = com.pocket.autoledger.classifier.MatchTier.DEFAULT_FALLBACK
            )
        }

        if (settings.recordMode == RecordMode.FLOATING_CONFIRM && canDrawOverlay) {
            val allCategories = try {
                repository.getAllCategories()
            } catch (t: Throwable) {
                if (acceptedByDedup) withContext(NonCancellable) { deduplicator.releasePending(candidate) }
                if (t is CancellationException) throw t
                return
            }
            showFloatingConfirm(
                candidate = candidate,
                sourcePackage = sourcePackage,
                classification = classification,
                allCategories = allCategories,
                countdownSeconds = settings.overlayCountdownSeconds,
                acceptedByDedup = acceptedByDedup
            )
        } else {
            saveDirectly(
                candidate = candidate,
                finalType = candidate.type,
                sourcePackage = sourcePackage,
                categoryId = classification.categoryId,
                categoryName = classification.categoryName,
                note = "",
                amountCents = candidate.amountCents,
                merchant = candidate.merchant,
                classificationTag = classification.matchedTier.label,
                notifyUser = true,
                acceptedByDedup = acceptedByDedup
            )
        }
    }

    private fun showFloatingConfirm(
        candidate: BillCandidate,
        sourcePackage: String,
        classification: ClassificationResult,
        allCategories: List<CategoryEntity>,
        countdownSeconds: Int,
        acceptedByDedup: Boolean
    ) {
        val settled = AtomicBoolean(false)
        overlayManager.show(
            candidate = candidate,
            initialClassification = classification,
            allCategories = allCategories,
            countdownSeconds = countdownSeconds,
            onConfirm = { chosenType, chosenCat, editedAmountCents, editedMerchant, note, userChangedCategory ->
                if (!settled.compareAndSet(false, true)) return@show
                addInFlight(candidate)
                scope.launch {
                    try {
                        val saved = saveDirectly(
                            candidate = candidate,
                            finalType = chosenType,
                            sourcePackage = sourcePackage,
                            categoryId = chosenCat.id,
                            categoryName = chosenCat.name,
                            note = note,
                            amountCents = editedAmountCents,
                            merchant = editedMerchant,
                            classificationTag = if (userChangedCategory) "手动微调" else classification.matchedTier.label,
                            notifyUser = false,
                            acceptedByDedup = acceptedByDedup
                        )
                        if (saved && userChangedCategory && editedMerchant.isNotBlank()) {
                            runCatching {
                                repository.learnMerchantRule(
                                    merchant = editedMerchant,
                                    categoryId = chosenCat.id,
                                    categoryName = chosenCat.name,
                                    type = chosenType,
                                    source = RuleSource.USER_LEARNED
                                )
                            }
                        }
                    } finally {
                        removeInFlight(candidate)
                    }
                }
            },
            onIgnore = {
                if (!settled.compareAndSet(false, true)) return@show
                addInFlight(candidate)
                scope.launch {
                    try {
                        deduplicator.markIgnored(candidate)
                        repository.logCapture(
                            source = candidate.source.name,
                            packageName = sourcePackage,
                            status = CaptureStatus.IGNORED_USER,
                            summary = "用户忽略：${candidate.merchant} ${MoneyFormat.centsToDisplay(candidate.amountCents, candidate.type)}",
                            rawText = candidate.rawSummary
                        )
                    } finally {
                        removeInFlight(candidate)
                    }
                }
            }
        )
    }

    private suspend fun saveDirectly(
        candidate: BillCandidate,
        finalType: TransactionType,
        sourcePackage: String,
        categoryId: Long,
        categoryName: String,
        note: String,
        amountCents: Long,
        merchant: String,
        classificationTag: String,
        notifyUser: Boolean,
        acceptedByDedup: Boolean
    ): Boolean {
        val entity = TransactionEntity(
            amountCents = amountCents,
            type = finalType.name,
            categoryId = categoryId,
            categoryName = categoryName,
            merchant = merchant,
            paymentChannel = candidate.channel.name,
            paymentMethod = candidate.paymentMethod,
            note = note,
            timestamp = candidate.timestamp,
            captureSource = candidate.source.name,
            rawSummary = candidate.rawSummary,
            fingerprint = BillCandidate.buildFingerprint(candidate.channel, finalType, amountCents)
        )
        val newId = try {
            repository.insertTransaction(entity)
        } catch (t: Throwable) {
            if (acceptedByDedup) withContext(NonCancellable) { deduplicator.releasePending(candidate) }
            if (t is CancellationException) throw t
            return false
        }
        deduplicator.markSaved(candidate, entity.fingerprint, newId)

        runCatching {
            repository.logCapture(
                source = candidate.source.name,
                packageName = sourcePackage,
                status = CaptureStatus.RECORDED,
                summary = "${candidate.channel.shortLabel} ${MoneyFormat.centsToDisplay(amountCents, finalType)} · $merchant → $categoryName ($classificationTag)",
                rawText = candidate.rawSummary
            )
        }

        if (notifyUser) {
            runCatching {
                NotificationHelper.showSilentRecordedNotification(
                    context = context,
                    txId = newId,
                    amountCents = amountCents,
                    type = finalType,
                    categoryName = categoryName,
                    merchant = merchant,
                    channel = candidate.channel
                )
            }
        }
        return true
    }

    fun simulatePayment(channel: PaymentChannel) {
        val (sample, pkg) = when (channel) {
            PaymentChannel.WECHAT -> BillCandidate(
                amountCents = (1200..4800).random().toLong(),
                type = TransactionType.EXPENSE,
                merchant = listOf("瑞幸咖啡(软件园店)", "美团外卖", "老乡鸡餐厅", "滴滴出行", "全家便利店").random(),
                channel = PaymentChannel.WECHAT,
                paymentMethod = "零钱",
                timestamp = System.currentTimeMillis(),
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = "模拟测试 · 微信支付成功页",
                confidence = 95
            ) to "com.tencent.mm"

            PaymentChannel.ALIPAY -> BillCandidate(
                amountCents = (1500..8900).random().toLong(),
                type = TransactionType.EXPENSE,
                merchant = listOf("星巴克咖啡", "盒马鲜生", "霸王茶姬", "高德打车", "淘宝购物").random(),
                channel = PaymentChannel.ALIPAY,
                paymentMethod = "花呗",
                timestamp = System.currentTimeMillis(),
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = "模拟测试 · 支付宝付款成功页",
                confidence = 95
            ) to "com.eg.android.AlipayGphone"

            PaymentChannel.JD -> BillCandidate(
                amountCents = (3900..29900).random().toLong(),
                type = TransactionType.EXPENSE,
                merchant = listOf("京东自营超市", "京东数码旗舰店", "京东生鲜自营").random(),
                channel = PaymentChannel.JD,
                paymentMethod = listOf("京东白条", "招商银行储蓄卡(1234)").random(),
                timestamp = System.currentTimeMillis(),
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = "模拟测试 · 京东白条/快捷支付成功页",
                confidence = 92
            ) to "com.jingdong.app.mall"

            PaymentChannel.MEITUAN -> BillCandidate(
                amountCents = (1800..6500).random().toLong(),
                type = TransactionType.EXPENSE,
                merchant = listOf("美团外卖 · 袁记云饺", "美团优选", "肯德基宅急送").random(),
                channel = PaymentChannel.MEITUAN,
                paymentMethod = "美团月付",
                timestamp = System.currentTimeMillis(),
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = "模拟测试 · 美团月付支付成功页",
                confidence = 92
            ) to "com.sankuai.meituan"

            else -> BillCandidate(
                amountCents = 2990L,
                type = TransactionType.EXPENSE,
                merchant = "抖音精选旗舰店",
                channel = PaymentChannel.DOUYIN,
                paymentMethod = "抖音月付",
                timestamp = System.currentTimeMillis(),
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = "模拟测试 · 抖音月付支付成功页",
                confidence = 92
            ) to "com.ss.android.ugc.aweme"
        }
        onCandidateCaptured(candidate = sample, sourcePackage = pkg, bypassEnabledCheck = true)
    }
}
