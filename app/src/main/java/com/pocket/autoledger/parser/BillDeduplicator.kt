package com.pocket.autoledger.parser

import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.data.repository.LedgerRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 */
class BillDeduplicator(
    private val windowMs: Long = 20_000L,
    private val repeatScreenWindowMs: Long = 120_000L,
    private val exactScreenCooldownMs: Long = 30 * 60 * 1000L,
    private val ignoredCooldownMs: Long = 5 * 60 * 1000L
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
        val source: com.pocket.autoledger.data.model.CaptureSource,
        var savedTransactionId: Long? = null
    )

    private val mutex = Mutex()
    private val recentByFingerprint = LinkedHashMap<String, SeenEntry>()
    private val recentScreenSignatures = LinkedHashMap<String, Long>()
    private val ignoredKeys = LinkedHashMap<String, Long>()

    private fun buildScreenSignature(candidate: BillCandidate): String {
        val summaryHead = candidate.rawSummary.trim().take(160)
        return "${candidate.fingerprint}|${candidate.merchant.trim()}|$summaryHead"
    }

    private fun buildIgnoreKey(candidate: BillCandidate): String =
        "${candidate.fingerprint}|${candidate.merchant.trim()}"

    suspend fun evaluate(
        candidate: BillCandidate,
        findDbRecent: suspend (fingerprint: String, windowMs: Long) -> TransactionEntity?,
        findDbRecentCrossChannel: suspend (type: TransactionType, amountCents: Long, windowMs: Long) -> TransactionEntity? = { _, _, _ -> null }
    ): DedupDecision = mutex.withLock {
        val now = candidate.timestamp
        val maxKeepMs = maxOf(windowMs, repeatScreenWindowMs)
        // Evict expired cache entries
        recentByFingerprint.entries.removeIf { now - it.value.timestamp > maxKeepMs }
        recentScreenSignatures.entries.removeIf { now - it.value > exactScreenCooldownMs }
        ignoredKeys.entries.removeIf { now - it.value > ignoredCooldownMs }

        val fp = candidate.fingerprint
        val screenSig = buildScreenSignature(candidate)
        val ignoreKey = buildIgnoreKey(candidate)

        // 0. User explicitly ignored/dismissed this exact bill recently
        if (ignoredKeys.containsKey(ignoreKey)) {
            return DedupDecision.DropDuplicate("5分钟内已手动忽略该账单")
        }

        // 0.5. Exact same screen snapshot reopened (e.g. reopening same chat / transfer / bill detail)
        if (candidate.source != com.pocket.autoledger.data.model.CaptureSource.NOTIFICATION &&
            candidate.rawSummary.isNotBlank() &&
            recentScreenSignatures.containsKey(screenSig)
        ) {
            return DedupDecision.DropDuplicate("相同页面内容已识别过，跳过重复弹窗")
        }

        // 1. Exact same-channel fingerprint match in memory
        val cached = recentByFingerprint[fp]
        if (cached != null) {
            val ageMs = now - cached.timestamp
            val isSameScreenRepeat = candidate.source != com.pocket.autoledger.data.model.CaptureSource.NOTIFICATION &&
                cached.merchant.equals(candidate.merchant, ignoreCase = true)
            if (ageMs <= windowMs || (isSameScreenRepeat && ageMs <= repeatScreenWindowMs)) {
                return handleMatch(
                    cached,
                    candidate,
                    if (ageMs <= windowMs) "20秒窗口内已捕获相同金额与渠道" else "2分钟内重复打开相同账单页面，自动防重"
                )
            }
        }

        // 2. Cross-channel bank-card fast-pay match in memory (e.g., JD + 招商银行短信)
        val crossCached = recentByFingerprint.values.firstOrNull { entry ->
            now - entry.timestamp <= windowMs &&
                entry.type == candidate.type &&
                entry.amountCents == candidate.amountCents &&
                isCrossChannelPair(entry.channel, candidate.channel)
        }
        if (crossCached != null) {
            return handleMatch(crossCached, candidate, "跨渠道银行卡快捷支付自动合并去重")
        }

        // 3. DB fallback for exact fingerprint (longer 2-minute window for repeated screen views with same merchant)
        val dbLookupWindow = if (candidate.source == com.pocket.autoledger.data.model.CaptureSource.NOTIFICATION) {
            windowMs
        } else {
            repeatScreenWindowMs
        }
        val dbRecent = findDbRecent(fp, dbLookupWindow)
        if (dbRecent != null) {
            val ageMs = now - dbRecent.timestamp
            val sameMerchant = dbRecent.merchant.equals(candidate.merchant, ignoreCase = true)
            if (ageMs <= windowMs || sameMerchant) {
                val entry = registerFromDb(dbRecent)
                return handleMatch(entry, candidate, "数据库近期已有相同账单记录")
            }
        }

        // 4. DB fallback for cross-channel bank card payment
        val dbCross = findDbRecentCrossChannel(candidate.type, candidate.amountCents, windowMs)
        if (dbCross != null && isCrossChannelPair(PaymentChannel.fromName(dbCross.paymentChannel), candidate.channel)) {
            val entry = registerFromDb(dbCross)
            return handleMatch(entry, candidate, "跨渠道银行卡动账自动合并去重")
        }

        recentByFingerprint[fp] = SeenEntry(
            fingerprint = fp,
            screenSignature = screenSig,
            channel = candidate.channel,
            type = candidate.type,
            amountCents = candidate.amountCents,
            timestamp = now,
            merchant = candidate.merchant,
            paymentMethod = candidate.paymentMethod,
            source = candidate.source
        )
        if (candidate.source != com.pocket.autoledger.data.model.CaptureSource.NOTIFICATION &&
            candidate.rawSummary.isNotBlank()
        ) {
            recentScreenSignatures[screenSig] = now
        }
        return DedupDecision.AcceptNew
    }

    suspend fun markIgnored(candidate: BillCandidate) = mutex.withLock {
        val now = System.currentTimeMillis()
        ignoredKeys[buildIgnoreKey(candidate)] = now
        if (candidate.rawSummary.isNotBlank()) {
            recentScreenSignatures[buildScreenSignature(candidate)] = now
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
            recentByFingerprint[existing.fingerprint] = existing.copy(
                merchant = betterMerchant ?: existing.merchant,
                paymentMethod = betterMethod ?: existing.paymentMethod
            )
            return DedupDecision.MergeIntoExisting(
                existingTransactionId = existingId,
                betterMerchant = betterMerchant,
                betterPaymentMethod = betterMethod
            )
        }
        return DedupDecision.DropDuplicate(dropReason)
    }

    private fun registerFromDb(tx: TransactionEntity): SeenEntry {
        val fp = tx.fingerprint.ifBlank {
            BillCandidate.buildFingerprint(
                PaymentChannel.fromName(tx.paymentChannel),
                TransactionType.fromName(tx.type),
                tx.amountCents
            )
        }
        val entry = SeenEntry(
            fingerprint = fp,
            screenSignature = "$fp|${tx.merchant.trim()}|${tx.rawSummary.trim().take(160)}",
            channel = PaymentChannel.fromName(tx.paymentChannel),
            type = TransactionType.fromName(tx.type),
            amountCents = tx.amountCents,
            timestamp = tx.timestamp,
            merchant = tx.merchant,
            paymentMethod = tx.paymentMethod,
            source = runCatching { com.pocket.autoledger.data.model.CaptureSource.valueOf(tx.captureSource) }
                .getOrDefault(com.pocket.autoledger.data.model.CaptureSource.ACCESSIBILITY),
            savedTransactionId = tx.id
        )
        recentByFingerprint[entry.fingerprint] = entry
        return entry
    }

    suspend fun markSaved(fingerprint: String, transactionId: Long) = mutex.withLock {
        recentByFingerprint[fingerprint]?.savedTransactionId = transactionId
    }

    private fun isCrossChannelPair(a: PaymentChannel, b: PaymentChannel): Boolean {
        if (a == b) return true
        val bankSide = setOf(PaymentChannel.BANK, PaymentChannel.UNIONPAY)
        // E.g. JD / Meituan / Taobao / Douyin / PDD / WeChat / Alipay paired with Bank SMS / UnionPay
        return (a in bankSide && b.isEcommerceOrWallet()) ||
            (b in bankSide && a.isEcommerceOrWallet()) ||
            // E.g. JD/Taobao/Meituan screen + WeChat/Alipay wallet notification for the same order
            (a in setOf(PaymentChannel.WECHAT, PaymentChannel.ALIPAY) && b in setOf(PaymentChannel.JD, PaymentChannel.TAOBAO, PaymentChannel.MEITUAN, PaymentChannel.DOUYIN, PaymentChannel.PDD)) ||
            (b in setOf(PaymentChannel.WECHAT, PaymentChannel.ALIPAY) && a in setOf(PaymentChannel.JD, PaymentChannel.TAOBAO, PaymentChannel.MEITUAN, PaymentChannel.DOUYIN, PaymentChannel.PDD))
    }

    private fun pickBetterMerchant(existing: String, incoming: String): String? {
        if (incoming.isBlank() || incoming == existing) return null
        val existingGeneric = LedgerRepository.isGenericMerchant(existing)
        val incomingGeneric = LedgerRepository.isGenericMerchant(incoming)
        return when {
            existingGeneric && !incomingGeneric -> incoming
            !incomingGeneric && incoming.length > existing.length + 2 -> incoming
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
}
