package com.pocket.autoledger.parser

import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.repository.LedgerRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

sealed interface DedupDecision {
    data object AcceptNew : DedupDecision
    data class MergeIntoExisting(
        val existingTransactionId: Long,
        val betterMerchant: String?,
        val betterPaymentMethod: String?
    ) : DedupDecision
    data class DropDuplicate(val reason: String) : DedupDecision
}

/**
 * Prevents duplicate entries caused by:
 * 1. Repeated TYPE_WINDOW_CONTENT_CHANGED events on the same payment screen
 * 2. Reopening the same chat window / transfer detail / receipt screen multiple times
 * 3. Both AccessibilityService and NotificationListenerService firing for the same payment
 * 4. Cross-channel bank-card fast pay: e.g. JD/Meituan/Douyin/Taobao/WeChat screen + Bank SMS/App alert within 20s
 * 5. Re-triggering a bill the user explicitly dismissed/ignored
 *
 * Crucially, two distinct real purchases with the same amount & channel within 20s (e.g. 青禾书店 ¥12
 * followed 10s later by 星河超市 ¥12, or two separate explicit order numbers) are BOTH preserved.
 */
class BillDeduplicator(
    private val windowMs: Long = 20_000L,
    private val repeatScreenWindowMs: Long = 120_000L,
    private val exactScreenCooldownMs: Long = 30 * 60 * 1000L,
    private val ignoredCooldownMs: Long = 5 * 60 * 1000L,
    private val monotonicNowMs: (() -> Long)? = null
) {
    private data class SeenEntry(
        val fingerprint: String,
        val screenSignature: String,
        val channel: PaymentChannel,
        val type: TransactionType,
        val amountCents: Long,
        val timestamp: Long,
        val merchant: String,
        val paymentMethod: String,
        val rawSummary: String,
        val source: CaptureSource,
        var savedTransactionId: Long? = null,
        var pendingCandidate: BillCandidate? = null
    )

    private data class ScreenStamp(
        val time: Long,
        val candidate: BillCandidate?,
        var txId: Long? = null
    )

    private val mutex = Mutex()
    private val recentEntries = ArrayList<SeenEntry>()
    private val recentScreenSignatures = LinkedHashMap<String, ScreenStamp>()
    private val ignoredKeys = LinkedHashMap<String, Long>()

    private fun clockNow(candidateTs: Long): Long = monotonicNowMs?.invoke() ?: candidateTs

    private fun buildScreenSignature(candidate: BillCandidate): String {
        val orderToken = extractOrderToken(candidate.rawSummary).orEmpty()
        val summaryHead = candidate.rawSummary.trim().take(160)
        return "${candidate.fingerprint}|${candidate.merchant.trim()}|$orderToken|$summaryHead"
    }

    private fun buildIgnoreKey(candidate: BillCandidate): String {
        val orderToken = extractOrderToken(candidate.rawSummary).orEmpty()
        return "${candidate.fingerprint}|${candidate.merchant.trim()}|$orderToken"
    }

    suspend fun evaluate(
        candidate: BillCandidate,
        findDbRecent: suspend (fingerprint: String, windowMs: Long) -> TransactionEntity? = { _, _ -> null },
        findDbRecentCrossChannel: suspend (type: TransactionType, amountCents: Long, windowMs: Long) -> TransactionEntity? = { _, _, _ -> null },
        findDbRecentList: (suspend (fingerprint: String, windowMs: Long, refTimestamp: Long) -> List<TransactionEntity>)? = null,
        findDbRecentCrossChannelList: (suspend (type: TransactionType, amountCents: Long, windowMs: Long, refTimestamp: Long) -> List<TransactionEntity>)? = null
    ): DedupDecision = evaluateForCapture(
        candidate = candidate,
        bypassShortCooldown = false,
        findDbRecentList = findDbRecentList ?: { fp, w, _ -> listOfNotNull(findDbRecent(fp, w)) },
        findDbRecentCrossChannelList = findDbRecentCrossChannelList ?: { t, a, w, _ ->
            listOfNotNull(findDbRecentCrossChannel(t, a, w))
        }
    )

    suspend fun evaluateForCapture(
        candidate: BillCandidate,
        bypassShortCooldown: Boolean,
        findDbRecentList: suspend (fingerprint: String, windowMs: Long, refTimestamp: Long) -> List<TransactionEntity>,
        findDbRecentCrossChannelList: suspend (type: TransactionType, amountCents: Long, windowMs: Long, refTimestamp: Long) -> List<TransactionEntity>
    ): DedupDecision = mutex.withLock {
        val now = clockNow(candidate.timestamp)
        val refTs = candidate.timestamp
        val maxKeepMs = maxOf(windowMs, repeatScreenWindowMs)
        // Evict expired cache entries safely (guard against negative delta on out-of-order timestamps)
        recentEntries.removeAll { now > it.timestamp && now - it.timestamp > maxKeepMs }
        recentScreenSignatures.entries.removeIf { now > it.value.time && now - it.value.time > exactScreenCooldownMs }
        ignoredKeys.entries.removeIf { now > it.value && now - it.value > ignoredCooldownMs }

        val fp = candidate.fingerprint
        val screenSig = buildScreenSignature(candidate)
        val ignoreKey = buildIgnoreKey(candidate)

        // 0. User explicitly ignored/dismissed this exact bill recently
        if (ignoredKeys.containsKey(ignoreKey)) {
            return DedupDecision.DropDuplicate("5分钟内已手动忽略该账单")
        }

        // 0.5. Exact same screen snapshot reopened
        if (!bypassShortCooldown &&
            candidate.source != CaptureSource.NOTIFICATION &&
            candidate.rawSummary.isNotBlank() &&
            recentScreenSignatures.containsKey(screenSig)
        ) {
            return DedupDecision.DropDuplicate("相同页面内容已识别过，跳过重复弹窗")
        }

        // 1. Same-channel fingerprint match in memory
        val sameChannelCandidates = recentEntries.filter { entry ->
            if (entry.fingerprint != fp) return@filter false
            val deltaMs = abs(now - entry.timestamp)
            val compatible = isLikelySameBill(
                existingChannel = entry.channel,
                existingType = entry.type,
                existingAmountCents = entry.amountCents,
                existingMerchant = entry.merchant,
                existingRawSummary = entry.rawSummary,
                incoming = candidate
            )
            if (!compatible) return@filter false
            val isSameExplicitOrder = hasSameExplicitOrder(entry.rawSummary, candidate.rawSummary)
            if (isSameExplicitOrder && deltaMs <= repeatScreenWindowMs) return@filter true
            if (entry.pendingCandidate != null && deltaMs <= windowMs) return@filter true
            if (bypassShortCooldown) return@filter false
            val isSameScreenRepeat = candidate.source != CaptureSource.NOTIFICATION &&
                entry.merchant.equals(candidate.merchant, ignoreCase = true)
            deltaMs <= windowMs || (isSameScreenRepeat && deltaMs <= repeatScreenWindowMs)
        }
        val sameChannelMatch = sameChannelCandidates.lastOrNull { hasSameExplicitOrder(it.rawSummary, candidate.rawSummary) }
            ?: sameChannelCandidates.lastOrNull()
        if (sameChannelMatch != null) {
            val deltaMs = abs(now - sameChannelMatch.timestamp)
            return handleMatch(
                sameChannelMatch,
                candidate,
                if (deltaMs <= windowMs) "20秒窗口内已捕获相同账单" else "2分钟内重复打开相同账单页面，自动防重"
            )
        }

        // 2. Cross-channel bank-card fast-pay match in memory
        if (!bypassShortCooldown) {
            val crossCandidates = recentEntries.filter { entry ->
                val deltaMs = abs(now - entry.timestamp)
                deltaMs <= windowMs &&
                    entry.type == candidate.type &&
                    entry.amountCents == candidate.amountCents &&
                    isCrossChannelPair(entry.channel, candidate.channel) &&
                    isLikelySameBill(
                        existingChannel = entry.channel,
                        existingType = entry.type,
                        existingAmountCents = entry.amountCents,
                        existingMerchant = entry.merchant,
                        existingRawSummary = entry.rawSummary,
                        incoming = candidate
                    )
            }
            val crossCached = crossCandidates.lastOrNull { hasSameExplicitOrder(it.rawSummary, candidate.rawSummary) }
                ?: crossCandidates.lastOrNull()
            if (crossCached != null) {
                return handleMatch(crossCached, candidate, "跨渠道银行卡快捷支付自动合并去重")
            }
        }

        // 3. DB fallback for exact fingerprint
        val incomingHasExplicitOrder = extractOrderToken(candidate.rawSummary) != null
        if (!bypassShortCooldown || incomingHasExplicitOrder) {
            val dbLookupWindow = if (candidate.source == CaptureSource.NOTIFICATION && !incomingHasExplicitOrder) {
                windowMs
            } else {
                repeatScreenWindowMs
            }
            val dbRecentRows = findDbRecentList(fp, dbLookupWindow, refTs)
            val matchedDbCandidates = dbRecentRows.filter { row ->
                val deltaMs = abs(refTs - row.timestamp)
                val compatible = isLikelySameBill(
                    existingChannel = PaymentChannel.fromName(row.paymentChannel),
                    existingType = TransactionType.fromName(row.type),
                    existingAmountCents = row.amountCents,
                    existingMerchant = row.merchant,
                    existingRawSummary = row.rawSummary,
                    incoming = candidate
                )
                if (!compatible) return@filter false
                val isSameExplicitOrder = hasSameExplicitOrder(row.rawSummary, candidate.rawSummary)
                if (isSameExplicitOrder && deltaMs <= repeatScreenWindowMs) return@filter true
                if (bypassShortCooldown) return@filter false
                val sameMerchant = row.merchant.equals(candidate.merchant, ignoreCase = true)
                deltaMs <= windowMs ||
                    (candidate.source != CaptureSource.NOTIFICATION && sameMerchant && deltaMs <= repeatScreenWindowMs)
            }
            val matchedDbSame = matchedDbCandidates.firstOrNull { hasSameExplicitOrder(it.rawSummary, candidate.rawSummary) }
                ?: matchedDbCandidates.firstOrNull()
            if (matchedDbSame != null) {
                val entry = entryFromDb(matchedDbSame, now)
                return handleMatch(entry, candidate, "数据库近期已有相同账单记录")
            }
        }

        // 4. DB fallback for cross-channel bank card payment
        if (!bypassShortCooldown || incomingHasExplicitOrder) {
            val dbCrossRows = findDbRecentCrossChannelList(candidate.type, candidate.amountCents, windowMs, refTs)
            val matchedDbCrossCandidates = dbCrossRows.filter { row ->
                val deltaMs = abs(refTs - row.timestamp)
                val rowChannel = PaymentChannel.fromName(row.paymentChannel)
                val isSameExplicitOrder = hasSameExplicitOrder(row.rawSummary, candidate.rawSummary)
                (isSameExplicitOrder || (!bypassShortCooldown && deltaMs <= windowMs)) &&
                    isCrossChannelPair(rowChannel, candidate.channel) &&
                    isLikelySameBill(
                        existingChannel = rowChannel,
                        existingType = TransactionType.fromName(row.type),
                        existingAmountCents = row.amountCents,
                        existingMerchant = row.merchant,
                        existingRawSummary = row.rawSummary,
                        incoming = candidate
                    )
            }
            val matchedDbCross = matchedDbCrossCandidates.firstOrNull { hasSameExplicitOrder(it.rawSummary, candidate.rawSummary) }
                ?: matchedDbCrossCandidates.firstOrNull()
            if (matchedDbCross != null) {
                val entry = entryFromDb(matchedDbCross, now)
                return handleMatch(entry, candidate, "跨渠道银行卡动账自动合并去重")
            }
        }

        appendRecentEntry(
            SeenEntry(
                fingerprint = fp,
                screenSignature = screenSig,
                channel = candidate.channel,
                type = candidate.type,
                amountCents = candidate.amountCents,
                timestamp = now,
                merchant = candidate.merchant,
                paymentMethod = candidate.paymentMethod,
                rawSummary = candidate.rawSummary,
                source = candidate.source,
                pendingCandidate = candidate
            )
        )
        if (candidate.source != CaptureSource.NOTIFICATION &&
            candidate.rawSummary.isNotBlank()
        ) {
            putScreenSignature(screenSig, ScreenStamp(now, candidate))
        }
        return DedupDecision.AcceptNew
    }

    private fun appendRecentEntry(entry: SeenEntry) {
        recentEntries += entry
        while (recentEntries.size > MAX_RECENT_ENTRIES) {
            var oldestIdx = 0
            var oldestTs = recentEntries[0].timestamp
            for (i in 1 until recentEntries.size) {
                if (recentEntries[i].timestamp < oldestTs) {
                    oldestTs = recentEntries[i].timestamp
                    oldestIdx = i
                }
            }
            recentEntries.removeAt(oldestIdx)
        }
    }

    private fun putScreenSignature(sig: String, stamp: ScreenStamp) {
        recentScreenSignatures.remove(sig)
        recentScreenSignatures[sig] = stamp
        while (recentScreenSignatures.size > MAX_SCREEN_SIGNATURES) {
            val oldestKey = recentScreenSignatures.keys.firstOrNull() ?: break
            recentScreenSignatures.remove(oldestKey)
        }
    }

    private fun putIgnoredKey(key: String, ts: Long) {
        ignoredKeys.remove(key)
        ignoredKeys[key] = ts
        while (ignoredKeys.size > MAX_IGNORED_KEYS) {
            val oldestKey = ignoredKeys.keys.firstOrNull() ?: break
            ignoredKeys.remove(oldestKey)
        }
    }

    suspend fun releasePending(candidate: BillCandidate) = mutex.withLock {
        val candOrder = extractOrderToken(candidate.rawSummary)
        // Match by exact candidate instance FIRST so releasing an older pending entry never deletes another pending bill
        val idx = recentEntries.indexOfLast { entry ->
            entry.savedTransactionId == null && entry.pendingCandidate === candidate
        }.takeIf { it >= 0 } ?: recentEntries.indexOfLast { entry ->
            entry.savedTransactionId == null &&
                entry.fingerprint == candidate.fingerprint &&
                entry.merchant == candidate.merchant &&
                extractOrderToken(entry.rawSummary) == candOrder
        }
        if (idx >= 0) {
            val removed = recentEntries.removeAt(idx)
            if (candidate.source != CaptureSource.NOTIFICATION) {
                val stamp = recentScreenSignatures[removed.screenSignature]
                if (stamp != null && stamp.txId == null) {
                    recentScreenSignatures.remove(removed.screenSignature)
                }
            }
        } else if (candidate.source != CaptureSource.NOTIFICATION) {
            val sig = buildScreenSignature(candidate)
            val stamp = recentScreenSignatures[sig]
            val heldBySaved = (stamp?.txId != null) ||
                recentEntries.any { it.savedTransactionId != null && it.screenSignature == sig }
            if (!heldBySaved) {
                recentScreenSignatures.remove(sig)
            }
        }
    }

    suspend fun markIgnored(candidate: BillCandidate) = mutex.withLock {
        val now = clockNow(candidate.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis())
        recentEntries.removeAll { it.savedTransactionId == null && it.pendingCandidate === candidate }
        putIgnoredKey(buildIgnoreKey(candidate), now)
        if (candidate.rawSummary.isNotBlank()) {
            putScreenSignature(buildScreenSignature(candidate), ScreenStamp(now, null))
        }
    }

    private fun handleMatch(
        existing: SeenEntry,
        incoming: BillCandidate,
        dropReason: String
    ): DedupDecision {
        val existingId = existing.savedTransactionId
        val betterMerchant = pickBetterMerchant(existing.merchant, incoming.merchant)
        val betterMethod = pickBetterMethod(existing.paymentMethod, incoming.paymentMethod)

        if (existingId != null && (betterMerchant != null || betterMethod != null)) {
            // Do NOT mutate cache optimistically before DB write succeeds!
            return DedupDecision.MergeIntoExisting(
                existingTransactionId = existingId,
                betterMerchant = betterMerchant,
                betterPaymentMethod = betterMethod
            )
        }
        return DedupDecision.DropDuplicate(dropReason)
    }

    suspend fun confirmMerged(
        existingId: Long,
        mergedMerchant: String?,
        mergedPaymentMethod: String?
    ) = mutex.withLock {
        for (i in recentEntries.indices) {
            val e = recentEntries[i]
            if (e.savedTransactionId == existingId) {
                recentEntries[i] = e.copy(
                    merchant = mergedMerchant ?: e.merchant,
                    paymentMethod = mergedPaymentMethod ?: e.paymentMethod
                )
            }
        }
    }

    suspend fun invalidateByTxId(txId: Long) = mutex.withLock {
        recentEntries.removeAll { it.savedTransactionId == txId }
        recentScreenSignatures.entries.removeIf { it.value.txId == txId }
    }

    private fun entryFromDb(tx: TransactionEntity, now: Long): SeenEntry {
        val fp = tx.fingerprint.ifBlank {
            BillCandidate.buildFingerprint(
                PaymentChannel.fromName(tx.paymentChannel),
                TransactionType.fromName(tx.type),
                tx.amountCents
            )
        }
        return SeenEntry(
            fingerprint = fp,
            screenSignature = "$fp|${tx.merchant.trim()}|${tx.rawSummary.trim().take(160)}",
            channel = PaymentChannel.fromName(tx.paymentChannel),
            type = TransactionType.fromName(tx.type),
            amountCents = tx.amountCents,
            timestamp = now,
            merchant = tx.merchant,
            paymentMethod = tx.paymentMethod,
            rawSummary = tx.rawSummary,
            source = runCatching { CaptureSource.valueOf(tx.captureSource) }
                .getOrDefault(CaptureSource.ACCESSIBILITY),
            savedTransactionId = tx.id
        )
    }

    private fun bindSaved(entry: SeenEntry, transactionId: Long) {
        val pending = entry.pendingCandidate
        entry.savedTransactionId = transactionId
        entry.pendingCandidate = null
        recentScreenSignatures[entry.screenSignature]?.let { stamp ->
            if (stamp.txId == null && (pending == null || stamp.candidate === pending)) {
                stamp.txId = transactionId
            }
        }
    }

    suspend fun markSaved(fingerprint: String, transactionId: Long) = mutex.withLock {
        val target = recentEntries.singleOrNull { it.fingerprint == fingerprint && it.savedTransactionId == null }
            ?: recentEntries.lastOrNull { it.fingerprint == fingerprint && it.savedTransactionId == null }
        if (target != null) bindSaved(target, transactionId)
    }

    suspend fun markSaved(candidate: BillCandidate, savedFingerprint: String, transactionId: Long) = mutex.withLock {
        val candOrder = extractOrderToken(candidate.rawSummary)
        val target = recentEntries.lastOrNull { entry ->
            entry.savedTransactionId == null && entry.pendingCandidate === candidate
        } ?: recentEntries.lastOrNull { entry ->
            entry.savedTransactionId == null &&
                (entry.fingerprint == candidate.fingerprint || entry.fingerprint == savedFingerprint) &&
                entry.merchant == candidate.merchant &&
                extractOrderToken(entry.rawSummary) == candOrder
        }
        if (target != null) {
            bindSaved(target, transactionId)
        } else {
            recentScreenSignatures[buildScreenSignature(candidate)]?.let { stamp ->
                if (stamp.txId == null && stamp.candidate === candidate) stamp.txId = transactionId
            }
        }
    }

    private fun pickBetterMerchant(existing: String, incoming: String): String? {
        if (incoming.isBlank() || incoming == existing) return null
        val existingGeneric = LedgerRepository.isGenericMerchant(existing)
        val incomingGeneric = LedgerRepository.isGenericMerchant(incoming)
        return when {
            existingGeneric && !incomingGeneric -> incoming
            !incomingGeneric && areMerchantsCompatible(existing, incoming) && incoming.length > existing.length + 2 -> incoming
            else -> null
        }
    }

    private fun pickBetterMethod(existing: String, incoming: String): String? {
        if (incoming.isBlank() || incoming == existing) return null
        val genericMethods = setOf("", "京东快捷支付", "淘宝快捷支付", "美团快捷支付", "抖音快捷支付", "多多支付", "银行卡")
        return when {
            existing in genericMethods -> incoming
            // Prefer exact bank card with tail number like 招商银行储蓄卡(1234) over generic label
            incoming.contains("(") && !existing.contains("(") -> incoming
            else -> null
        }
    }

    companion object {
        private const val MAX_RECENT_ENTRIES = 100
        private const val MAX_SCREEN_SIGNATURES = 120
        private const val MAX_IGNORED_KEYS = 100

        private val ORDER_ID_REGEX = Regex(
            """(订单号|订单编号|交易单号|交易号|商户单号|支付单号|银行参考号|参考号|流水号|单号|\border\s*(?:id|no\.?|number))\s*[:：#]?\s*([A-Za-z0-9_-]{4,64})(?![A-Za-z0-9_-]|\.\d)""",
            RegexOption.IGNORE_CASE
        )
        private val DATE_ONLY_REGEX = Regex("""^\d{4}[-/]\d{1,2}[-/]\d{1,2}$""")
        private val BRANCH_SUFFIX_REGEX = Regex("""[（(]([^()（）]{1,16})[)）]""")

        private val CLEARING_HOUSE_TOKENS = listOf(
            "合众易宝", "财付通", "网联", "银联商务", "支付宝(中国)", "支付宝（中国）",
            "抖音支付", "微信支付", "京东支付", "美团支付", "多多支付"
        )

        private val PLATFORM_GENERIC_MERCHANTS = setOf(
            "微信", "微信支付", "财付通",
            "支付宝", "支付宝收款", "支付宝付款",
            "qq", "qq钱包", "qq支付",
            "京东", "京东支付", "京东购物", "京东商城", "京东自营",
            "淘宝", "淘宝购物", "天猫",
            "美团", "美团消费", "美团外卖", "美团点评", "美团优选",
            "抖音", "抖音支付", "抖音消费", "抖音月付", "抖省省",
            "合众易宝", "武汉合众易宝", "武汉合众易宝科技有限公司",
            "拼多多", "拼多多购物", "多多支付",
            "云闪付", "云闪付消费", "银联", "银联商务", "网联",
            "银行", "银行卡", "银行卡交易", "银行卡消费"
        )

        private val RECEIPT_SEQ_REGEX = Regex("""(?:今日|本日)?第\s*(\d{1,5})\s*笔""")

        private fun extractNamespacedOrderToken(rawSummary: String): Pair<String, String>? {
            if (rawSummary.isBlank()) return null
            for (result in ORDER_ID_REGEX.findAll(rawSummary)) {
                val label = result.groupValues.getOrNull(1)?.trim()?.lowercase().orEmpty()
                val match = result.groupValues.getOrNull(2)?.trim() ?: continue
                if (match.length < 4 || !match.any { it.isDigit() }) continue
                if (match.all { it.isDigit() } && match.length < 6) continue
                if (DATE_ONLY_REGEX.matches(match)) continue
                val ns = when {
                    label.contains("银行参考") || label.contains("参考号") || label.contains("流水号") -> "BANK_REF"
                    label.contains("交易单号") || label.contains("交易号") || label.contains("支付单号") -> "WALLET_TX"
                    else -> "PLATFORM_ORDER"
                }
                return ns to match.lowercase()
            }
            return null
        }

        fun extractOrderToken(rawSummary: String): String? =
            extractNamespacedOrderToken(rawSummary)?.second

        fun hasSameExplicitOrder(rawA: String, rawB: String): Boolean {
            val a = extractOrderToken(rawA) ?: return false
            val b = extractOrderToken(rawB) ?: return false
            return a == b
        }

        fun isCrossChannelPair(a: PaymentChannel, b: PaymentChannel): Boolean {
            if (a == b) return true
            val bankSide = setOf(PaymentChannel.BANK, PaymentChannel.UNIONPAY)
            return (a in bankSide && b.isEcommerceOrWallet()) ||
                (b in bankSide && a.isEcommerceOrWallet()) ||
                (a in setOf(PaymentChannel.WECHAT, PaymentChannel.ALIPAY) && b in setOf(PaymentChannel.JD, PaymentChannel.TAOBAO, PaymentChannel.MEITUAN, PaymentChannel.DOUYIN, PaymentChannel.PDD)) ||
                (b in setOf(PaymentChannel.WECHAT, PaymentChannel.ALIPAY) && a in setOf(PaymentChannel.JD, PaymentChannel.TAOBAO, PaymentChannel.MEITUAN, PaymentChannel.DOUYIN, PaymentChannel.PDD))
        }

        fun areMerchantsCompatible(a: String, b: String): Boolean {
            val branchA = BRANCH_SUFFIX_REGEX.find(a)?.groupValues?.getOrNull(1)?.trim()?.lowercase()
            val branchB = BRANCH_SUFFIX_REGEX.find(b)?.groupValues?.getOrNull(1)?.trim()?.lowercase()
            if (!branchA.isNullOrBlank() && !branchB.isNullOrBlank() && branchA != branchB) {
                return false
            }
            val normA = LedgerRepository.normalizeMerchant(a).lowercase()
            val normB = LedgerRepository.normalizeMerchant(b).lowercase()
            if (normA.isBlank() || normB.isBlank()) return true
            if (normA == normB) return true
            return (normA.length >= 2 && normB.contains(normA)) ||
                (normB.length >= 2 && normA.contains(normB))
        }

        fun isGenericOrPlatformMerchant(
            merchant: String,
            channelA: PaymentChannel,
            channelB: PaymentChannel
        ): Boolean {
            val trimmed = merchant.trim()
            if (trimmed.length < 2 || LedgerRepository.isGenericMerchant(trimmed)) return true
            val norm = LedgerRepository.normalizeMerchant(trimmed).lowercase()
            if (norm in PLATFORM_GENERIC_MERCHANTS) return true
            if (DynamicRuleEngine.genericMerchantNames().any { it.equals(trimmed, ignoreCase = true) || it.equals(norm, ignoreCase = true) }) {
                return true
            }
            // Cross-channel notification often shows only the bank name, platform name, or clearing-house label like "合众易宝(抖音支付)"
            if (channelA != channelB) {
                if (CLEARING_HOUSE_TOKENS.any { norm.contains(it, ignoreCase = true) }) return true
                if (norm.endsWith("银行") || norm.endsWith("支付") || norm.endsWith("钱包")) return true
                if (norm == channelA.shortLabel.lowercase() || norm == channelB.shortLabel.lowercase() ||
                    norm == channelA.label.lowercase() || norm == channelB.label.lowercase()
                ) {
                    return true
                }
            }
            return false
        }

        /**
         * Determines whether two bill candidates with matching type & amount actually represent
         * the SAME real-world transaction (rather than two distinct purchases of the same amount).
         */
        fun isLikelySameBill(
            existingChannel: PaymentChannel,
            existingType: TransactionType,
            existingAmountCents: Long,
            existingMerchant: String,
            existingRawSummary: String,
            incoming: BillCandidate
        ): Boolean {
            if (existingType != incoming.type || existingAmountCents != incoming.amountCents) return false
            if (!isCrossChannelPair(existingChannel, incoming.channel)) return false

            // Distinct sequential receipt counters ("今日第1笔" vs "今日第2笔") are always distinct real transactions!
            val seqA = RECEIPT_SEQ_REGEX.find(existingRawSummary)?.groupValues?.getOrNull(1)
            val seqB = RECEIPT_SEQ_REGEX.find(incoming.rawSummary)?.groupValues?.getOrNull(1)
            if (seqA != null && seqB != null && seqA != seqB) return false

            val orderA = extractNamespacedOrderToken(existingRawSummary)
            val orderB = extractNamespacedOrderToken(incoming.rawSummary)
            if (orderA != null && orderB != null) {
                if (orderA.second == orderB.second) return true
                // Only reject as different bills when BOTH IDs share the same issuer namespace AND same channel
                // (e.g. two distinct Meituan 订单号s); cross-system IDs (Meituan 订单号 vs WeChat 交易单号 vs Bank 银行参考号)
                // belong to different systems for the SAME real payment!
                if (orderA.first == orderB.first && existingChannel == incoming.channel) return false
            }

            if (isGenericOrPlatformMerchant(existingMerchant, existingChannel, incoming.channel) ||
                isGenericOrPlatformMerchant(incoming.merchant, existingChannel, incoming.channel)
            ) {
                return true
            }

            return areMerchantsCompatible(existingMerchant, incoming.merchant)
        }
    }
}
