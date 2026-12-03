package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType

/**
 * Semantic anchor-based parser for WeChat (com.tencent.mm) payment screens.
 * Does NOT rely on obfuscated viewIds that break on every WeChat release.
 */
object WeChatScreenParser {

    const val PACKAGE_NAME = "com.tencent.mm"

    private val NOISE_EXACT = setOf(
        "完成", "返回", "关闭", "支付成功", "付款成功", "已支付", "交易成功",
        "返回商家", "查看详情", "开发票", "申请开发票", "支付有优惠", "微信支付有优惠",
        "摇一摇", "立即领取", "去领取", "已存入零钱", "零钱", "支付方式", "收款方",
        "当前状态", "支付时间", "交易单号", "商户单号", "商品", "商户全称",
        "对订单有疑惑", "账单详情", "全部账单", "常见问题", "微信支付", "¥", "￥",
        "转账成功", "已收款", "待对方收款", "已转账", "恭喜发财，大吉大利"
    )

    private val NOISE_CONTAINS = listOf(
        "优惠", "立减", "抽奖", "金币", "积分", "广告", "关注公众号", "订阅",
        "小程序", "服务通知", "电子发票", "扫码", "客服", "投诉", "单号", "时间",
        "202", "199", "订单", "实付", "原价", "手续费", "分期", "信用", "立即",
        "点击", "查看", "更多", "免费", "领券", "抵扣"
    )

    private val PAYMENT_METHOD_KEYWORDS = listOf(
        "零钱通", "零钱", "银行", "信用卡", "储蓄卡", "亲属卡", "分付", "微粒贷"
    )

    fun parse(
        rawTexts: List<String>,
        allowBillDetail: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val lines = ParserUtils.cleanTexts(rawTexts)
        if (lines.size < 2) return null

        // 1. Bill detail page (opt-in to prevent duplicate records while browsing history)
        val isBillDetail = lines.any { it == "当前状态" || it == "交易单号" || it == "商户单号" }
        if (isBillDetail) {
            if (!allowBillDetail) return null
            return parseBillDetail(lines, nowMs)
        }

        // 2. Payment success page: "支付成功" / "付款成功" + amount + typically "完成" button
        val hasPaySuccess = lines.any { it == "支付成功" || it == "付款成功" }
        if (hasPaySuccess) {
            return parsePaymentSuccess(lines, nowMs)
        }

        // 3. Transfer sent (paying small merchant/person via WeChat transfer counts as EXPENSE unless self-withdraw/repay)
        val hasTransferSent = lines.any { it.contains("待对方收款") || it == "转账成功" || it == "已转账" }
        if (hasTransferSent) {
            val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
            val target = extractMerchantNear(lines, amountPair.second) ?: "微信转账"
            val joined = lines.joinToString(" ")
            val isInternal = joined.contains("提现") || joined.contains("转入零钱通") || joined.contains("信用卡还款")
            return BillCandidate(
                amountCents = amountPair.first,
                type = if (isInternal) TransactionType.TRANSFER else TransactionType.EXPENSE,
                merchant = target,
                channel = PaymentChannel.WECHAT,
                paymentMethod = extractPaymentMethod(lines),
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 84
            )
        }

        val hasReceived = lines.any { it == "已收款" || it.contains("已存入零钱") }
        if (hasReceived) {
            val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
            val isRedPacket = lines.any { it.contains("红包") || it.contains("大吉大利") }
            val merchant = if (isRedPacket) {
                lines.firstOrNull { it.contains("的红包") } ?: "微信红包"
            } else {
                extractMerchantNear(lines, amountPair.second) ?: "微信收款"
            }
            return BillCandidate(
                amountCents = amountPair.first,
                type = TransactionType.INCOME,
                merchant = merchant,
                channel = PaymentChannel.WECHAT,
                paymentMethod = "零钱",
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 82
            )
        }

        return null
    }

    private fun parsePaymentSuccess(lines: List<String>, nowMs: Long): BillCandidate? {
        // Avoid matching chat bubbles that happen to say "支付成功" without payment UI anchors
        val hasUiAnchor = lines.any {
            it == "完成" || it == "返回商家" || it == "支付方式" || it == "收款方" ||
                it.startsWith("¥") || it.startsWith("￥")
        }
        if (!hasUiAnchor) return null

        val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
        val merchant = extractLabeledValue(lines, listOf("收款方", "商户", "商家"))
            ?: extractMerchantNear(lines, amountPair.second)
            ?: "微信支付"
        val method = extractPaymentMethod(lines)

        return BillCandidate(
            amountCents = amountPair.first,
            type = TransactionType.EXPENSE,
            merchant = merchant,
            channel = PaymentChannel.WECHAT,
            paymentMethod = method,
            timestamp = nowMs,
            source = CaptureSource.ACCESSIBILITY,
            rawSummary = lines.take(10).joinToString(" | "),
            confidence = if (merchant != "微信支付") 92 else 75
        )
    }

    private fun parseBillDetail(lines: List<String>, nowMs: Long): BillCandidate? {
        val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
        val statusVal = extractLabeledValue(lines, listOf("当前状态")) ?: ""
        val isIncome = statusVal.contains("存入零钱") || statusVal.contains("已收钱") ||
            statusVal.contains("退款") || lines.any { it.startsWith("+") && ParserUtils.extractAmountCentsFromLine(it) == amountPair.first }
        val isTransfer = lines.any { it.contains("转账") } && !isIncome

        val type = when {
            isIncome -> TransactionType.INCOME
            isTransfer -> TransactionType.TRANSFER
            else -> TransactionType.EXPENSE
        }

        val merchant = extractLabeledValue(lines, listOf("商户全称", "商品", "收款方"))
            ?: extractMerchantNear(lines, amountPair.second)
            ?: "微信账单"
        val method = extractLabeledValue(lines, listOf("支付方式")) ?: extractPaymentMethod(lines)

        return BillCandidate(
            amountCents = amountPair.first,
            type = type,
            merchant = merchant,
            channel = PaymentChannel.WECHAT,
            paymentMethod = method,
            timestamp = nowMs,
            source = CaptureSource.ACCESSIBILITY,
            rawSummary = lines.take(12).joinToString(" | "),
            confidence = 95
        )
    }

    private fun extractLabeledValue(lines: List<String>, labels: List<String>): String? {
        for (i in lines.indices) {
            val line = lines[i]
            for (label in labels) {
                if (line == label || line == "$label:" || line == "$label：") {
                    if (i + 1 < lines.size) {
                        val next = lines[i + 1]
                        if (isPlausibleMerchant(next)) return next
                    }
                } else if (line.startsWith("$label:") || line.startsWith("$label：")) {
                    val value = line.substringAfter(':').substringAfter('：').trim()
                    if (isPlausibleMerchant(value)) return value
                }
            }
        }
        return null
    }

    private fun extractMerchantNear(lines: List<String>, amountIndex: Int): String? {
        // In WeChat pay success page, merchant name usually appears immediately before or after the amount
        val candidateIndices = listOf(
            amountIndex - 1,
            amountIndex - 2,
            amountIndex + 1,
            amountIndex + 2
        ).filter { it in lines.indices }

        for (idx in candidateIndices) {
            val text = lines[idx]
            if (isPlausibleMerchant(text) && !isPaymentMethodLine(text)) {
                return text
            }
        }
        return lines.firstOrNull { isPlausibleMerchant(it) && !isPaymentMethodLine(it) }
    }

    private fun extractPaymentMethod(lines: List<String>): String {
        val labeled = extractLabeledValue(lines, listOf("支付方式", "付款方式"))
        if (!labeled.isNullOrBlank()) return labeled
        return lines.firstOrNull { isPaymentMethodLine(it) } ?: ""
    }

    private fun isPaymentMethodLine(text: String): Boolean {
        if (text.length > 24) return false
        return PAYMENT_METHOD_KEYWORDS.any { text.contains(it) }
    }

    private fun isPlausibleMerchant(text: String): Boolean {
        val t = text.trim()
        if (t.length < 2 || t.length > 40) return false
        if (NOISE_EXACT.contains(t)) return false
        if (ParserUtils.extractAmountCentsFromLine(t) != null) return false
        if (NOISE_CONTAINS.any { t.contains(it) }) return false
        if (t.all { it.isDigit() || it == '.' || it == ':' || it == '-' || it == ' ' }) return false
        return true
    }
}
