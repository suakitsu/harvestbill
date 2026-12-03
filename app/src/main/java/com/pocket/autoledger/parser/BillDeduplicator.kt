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
 * 2. Both AccessibilityService and NotificationListenerService firing for the same payment
 * 3. Cross-channel bank-card fast pay: e.g. JD/Meituan/Douyin/Taobao/WeChat screen + Bank SMS/App alert within 15s
 */
class BillDeduplicator(
    private val windowMs: Long = 15_000L
) {
    private data class SeenEntry(
        val fingerprint: String,
        val channel: PaymentChannel,
        val type: TransactionType,
        val amountCents: Long,
        val timestamp: Long,
        val merchant: String,
        val paymentMethod: String,
        var savedTransactionId: Long? = null
    )

    private val mutex = Mutex()
    private val recentByFingerprint = LinkedHashMap<String, SeenEntry>()

    suspend fun evaluate(
        candidate: BillCandidate,
        findDbRecent: suspend (fingerprint: String, windowMs: Long) -> TransactionEntity?,
        findDbRecentCrossChannel: suspend (type: TransactionType, amountCents: Long, windowMs: Long) -> TransactionEntity? = { _, _, _ -> null }
    ): DedupDecision = mutex.withLock {
        val now = candidate.timestamp
        // Evict expired cache entries
        val iter = recentByFingerprint.entries.iterator()
        while (iter.hasNext()) {
            if (now - iter.next().value.timestamp > windowMs) {
                iter.remove()
            }
        }

        val fp = candidate.fingerprint
        // 1. Exact same-channel fingerprint match in memory
        val cached = recentByFingerprint[fp]
        if (cached != null) {
            return handleMatch(cached, candidate, "15秒窗口内已捕获相同金额与渠道")
        }

        // 2. Cross-channel bank-card fast-pay match in memory (e.g., JD + 招商银行短信)
        val crossCached = recentByFingerprint.values.firstOrNull { entry ->
            entry.type == candidate.type &&
                entry.amountCents == candidate.amountCents &&
                isCrossChannelPair(entry.channel, candidate.channel)
        }
        if (crossCached != null) {
            return handleMatch(crossCached, candidate, "跨渠道银行卡快捷支付自动合并去重")
        }

        // 3. DB fallback for exact fingerprint
        val dbRecent = findDbRecent(fp, windowMs)
        if (dbRecent != null) {
            val entry = registerFromDb(dbRecent)
            return handleMatch(entry, candidate, "数据库15秒内已有同指纹记录")
        }

        // 4. DB fallback for cross-channel bank card payment
        val dbCross = findDbRecentCrossChannel(candidate.type, candidate.amountCents, windowMs)
        if (dbCross != null && isCrossChannelPair(PaymentChannel.fromName(dbCross.paymentChannel), candidate.channel)) {
            val entry = registerFromDb(dbCross)
            return handleMatch(entry, candidate, "跨渠道银行卡动账自动合并去重")
        }

        recentByFingerprint[fp] = SeenEntry(
            fingerprint = fp,
            channel = candidate.channel,
            type = candidate.type,
            amountCents = candidate.amountCents,
            timestamp = now,
            merchant = candidate.merchant,
            paymentMethod = candidate.paymentMethod
        )
        return DedupDecision.AcceptNew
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
        val entry = SeenEntry(
            fingerprint = tx.fingerprint.ifBlank {
                BillCandidate.buildFingerprint(
                    PaymentChannel.fromName(tx.paymentChannel),
                    TransactionType.fromName(tx.type),
                    tx.amountCents
                )
            },
            channel = PaymentChannel.fromName(tx.paymentChannel),
            type = TransactionType.fromName(tx.type),
            amountCents = tx.amountCents,
            timestamp = tx.timestamp,
            merchant = tx.merchant,
            paymentMethod = tx.paymentMethod,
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
