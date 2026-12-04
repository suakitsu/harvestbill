package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType

/**
 * Semantic screen parser for QQ / TIM (com.tencent.mobileqq / com.tencent.tim)
 * Red Packet & QQ Wallet payment screens.
 * Strictly guards against QQ chat windows so chat bubbles never falsely trigger.
 */
object QQScreenParser {

    val SUPPORTED_PACKAGES = setOf(
        "com.tencent.mobileqq",
        "com.tencent.tim"
    )

    private val CHAT_WINDOW_EXACT_MARKERS = setOf(
        "发送", "普通红包", "语音", "图片", "拍摄", "表情"
    )

    private val CHAT_WINDOW_CONTAINS_MARKERS = listOf(
        "按住说话", "按住 说话", "在线 >", "语音通话", "视频通话"
    )

    private val RED_PACKET_AMOUNT_REGEX = Regex(
        """(?:剩余|共|总额|金额|¥|￥)\s*([0-9]{1,7}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)\s*元?"""
    )

    private val MISSED_RED_PACKET_MARKERS = listOf(
        "手慢了", "派完了", "已抢完", "抢光了", "已过期", "超过24小时", "已退回", "看看大家的手气"
    )

    private val NOISE_EXACT = setOf(
        "完成", "返回", "关闭", "QQ红包", "红包记录", "恭喜发财", "恭喜发财，大吉大利",
        "支付成功", "付款成功", "转账成功", "QQ钱包", "支付方式", "收款方", "¥", "￥"
    )

    fun isSupportedPackage(packageName: String): Boolean = packageName in SUPPORTED_PACKAGES

    fun parse(
        rawTexts: List<String>,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val lines = ParserUtils.cleanTexts(rawTexts)
        if (lines.size < 2) return null

        // Never auto-trigger inside a QQ chat conversation window
        // Note: "发送" must match EXACT button text so "xxx发送的红包" on the red-packet detail page is never misclassified!
        val isChatWindow = lines.any { line ->
            line in CHAT_WINDOW_EXACT_MARKERS ||
                CHAT_WINDOW_CONTAINS_MARKERS.any { marker -> line.contains(marker) }
        }
        if (isChatWindow) return null

        val joined = lines.joinToString(" ")

        // 1. Dedicated QQ Red Packet detail / sent / received screen
        val isRedPacketScreen = lines.any { it == "QQ红包" || it == "红包记录" } &&
            lines.any {
                it.contains("发送的红包") || it.contains("的红包") ||
                    it.contains("已领取") || it.contains("已存入") || it.contains("恭喜发财")
            }
        if (isRedPacketScreen) {
            val isReceived = joined.contains("已存入余额") ||
                joined.contains("已存入QQ钱包") ||
                joined.contains("存入余额") ||
                joined.contains("已存入零钱")

            // Reject missed/expired red packets ("手慢了，红包派完了" / "已过期") so viewing someone else's
            // empty group red packet is NEVER falsely recorded as a sent expense!
            if (!isReceived && MISSED_RED_PACKET_MARKERS.any { joined.contains(it) }) {
                return null
            }

            // Critical: for GROUP red packets you received ("0.88元 / 已存入余额 / 已领取3/5个，共10.00元"),
            // extract YOUR received share BEFORE "已领取"/"已存入", NEVER the group total "共10.00元"!
            val amountCents = if (isReceived) {
                extractReceivedRedPacketAmount(lines)
            } else {
                extractSentRedPacketAmount(lines)
            } ?: return null

            val senderLine = lines.firstOrNull { it.contains("发送的红包") || it.endsWith("的红包") }
            val merchant = if (isReceived) {
                senderLine ?: "QQ红包收款"
            } else {
                "发QQ红包"
            }

            return BillCandidate(
                amountCents = amountCents,
                type = if (isReceived) TransactionType.INCOME else TransactionType.EXPENSE,
                merchant = merchant,
                channel = PaymentChannel.QQ,
                paymentMethod = "QQ钱包",
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 86
            )
        }

        // 2. QQ Wallet receive / collection screen ("已收款" / "收款成功" + receipt anchor)
        val hasReceived = lines.any { it == "收款成功" || it == "已收款" || it.contains("已存入QQ钱包") }
        if (hasReceived) {
            val hasAnchor = lines.any {
                it == "完成" || it.contains("QQ钱包") || it.contains("已存入") || it.contains("查看余额") ||
                    it.startsWith("¥") || it.startsWith("￥")
            }
            if (!hasAnchor) return null
            val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
            val merchant = extractMerchant(lines) ?: "QQ收款"
            return BillCandidate(
                amountCents = amountPair.first,
                type = TransactionType.INCOME,
                merchant = merchant,
                channel = PaymentChannel.QQ,
                paymentMethod = "QQ钱包",
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 86
            )
        }

        // 3. QQ Wallet payment / transfer success screen
        val hasPaySuccess = lines.any { it == "支付成功" || it == "付款成功" || it == "转账成功" }
        if (hasPaySuccess) {
            val hasAnchor = lines.any {
                it == "完成" || it.contains("QQ钱包") || it == "收款方" || it == "支付方式" ||
                    it.startsWith("¥") || it.startsWith("￥")
            }
            if (!hasAnchor) return null
            val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
            val merchant = extractMerchant(lines) ?: "QQ支付"
            return BillCandidate(
                amountCents = amountPair.first,
                type = TransactionType.EXPENSE,
                merchant = merchant,
                channel = PaymentChannel.QQ,
                paymentMethod = "QQ钱包",
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 86
            )
        }

        return null
    }

    private fun extractReceivedRedPacketAmount(lines: List<String>): Long? {
        // Cut right before "已领取..." / "已存入..." so group totals like "已领取3/5个，共10.00元" never override your share
        val summaryIdx = lines.indexOfFirst { it.contains("已领取") || it.contains("个红包共") }
        val scope = if (summaryIdx > 0) lines.subList(0, summaryIdx) else lines
        val filtered = scope.filterNot { it.contains("共") || it.contains("剩余") }
        return ParserUtils.extractPrimaryAmountCents(filtered)?.first
            ?: ParserUtils.extractPrimaryAmountCents(scope)?.first
    }

    private fun extractSentRedPacketAmount(lines: List<String>): Long? {
        // Check explicit red-packet summary lines like "已领取0/1个，剩余0.02元" or "已领取1/1个，共10.00元"
        for (line in lines) {
            RED_PACKET_AMOUNT_REGEX.find(line)?.groupValues?.get(1)?.let { num ->
                ParserUtils.parsePlainDecimal(num)?.let { return it }
            }
        }
        return ParserUtils.extractPrimaryAmountCents(lines)?.first
    }

    private fun extractMerchant(lines: List<String>): String? {
        for (i in lines.indices) {
            val l = lines[i]
            if (l == "收款方" || l == "商户") {
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (next.length in 2..32 && next !in NOISE_EXACT) return next
            }
        }
        return lines.firstOrNull { line ->
            val t = ParserUtils.stripOcrArtifacts(line)
            t.length in 2..32 &&
                t !in NOISE_EXACT &&
                ParserUtils.extractAmountCentsFromLine(t) == null &&
                !t.contains("优惠") &&
                !t.contains("立减") &&
                !t.all { it.isDigit() || it == '.' || it == '-' || it == ':' }
        }
    }
}
