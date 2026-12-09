package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType

/**
 * Semantic anchor-based parser for WeChat (com.tencent.mm) payment screens.
 * Strictly guards against WeChat chat windows so historical transfer/red-packet bubbles
 * in chat conversations never cause false triggers or misread amounts.
 */
object WeChatScreenParser {

    const val PACKAGE_NAME = "com.tencent.mm"

    // Dedicated chat input bar / panel markers — if present, user is viewing a chat conversation, NOT a payment result page
    private val CHAT_WINDOW_EXACT_MARKERS = setOf(
        "发送", "表情"
    )
    private val CHAT_WINDOW_MARKERS = listOf(
        "按住 说话", "可按住 转文字", "切换到按住说话", "切换到键盘",
        "更多功能按钮", "语音输入", "聊天信息", "视频通话", "语音通话"
    )

    private val NOISE_EXACT = setOf(
        "完成", "返回", "返回首页", "再来一单", "再买一单", "关闭", "支付成功", "付款成功", "支付完成", "已支付", "交易成功",
        "返回商家", "查看详情", "开发票", "申请开发票", "支付有优惠", "微信支付有优惠",
        "摇一摇", "摇一摇有优惠", "点击领取优惠", "立即领取", "去领取", "领取",
        "已存入零钱", "零钱", "支付方式", "收款方", "订单状态", "订单尾号", "支付总额",
        "当前状态", "支付时间", "交易单号", "商户单号", "商品", "商户全称",
        "对订单有疑惑", "账单详情", "全部账单", "常见问题", "微信支付", "¥", "￥",
        "转账成功", "已收款", "已收钱", "待对方收款", "已转账", "转账", "微信转账",
        "已被接收", "恭喜发财，大吉大利", "查看零钱"
    )

    private val NOISE_CONTAINS = listOf(
        "优惠", "立减", "抽奖", "金币", "积分", "广告", "关注公众号", "订阅",
        "小程序", "服务通知", "电子发票", "扫码", "客服", "投诉", "单号", "时间",
        "202", "199", "订单", "实付", "原价", "手续费", "分期", "信用", "立即",
        "点击", "查看", "更多", "免费", "领券", "抵扣", "转文字", "说话"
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

        // Never auto-trigger inside a WeChat chat conversation window (prevents old bubbles & OCR icon misreads)
        val isChatWindow = lines.any { line ->
            line in CHAT_WINDOW_EXACT_MARKERS ||
                CHAT_WINDOW_MARKERS.any { marker -> line == marker || line.contains(marker) }
        }
        if (isChatWindow) return null

        // Reject tutorial / article pages ("公众号" / "教程" / "操作指南")
        if (lines.any { it == "公众号" || it.contains("教程") || it.contains("操作指南") }) return null

        val hasStandalonePaySuccess = lines.any {
            it == "支付成功" || it == "付款成功" || it == "支付完成" ||
                (it == "交易成功" && lines.contains("完成")) ||
                (it.endsWith("支付成功") && it.length <= 10)
        }

        // 1. Bill detail page (opt-in to prevent duplicate records while browsing history).
        //    Do NOT misclassify a live payment result page that merely displays a copyable "交易单号"!
        val isBillDetail = lines.any { it == "账单详情" || it == "当前状态" } ||
            (!hasStandalonePaySuccess && lines.any { it == "交易单号" || it == "商户单号" })
        if (isBillDetail) {
            if (!allowBillDetail) return null
            return parseBillDetail(lines, nowMs)
        }

        // 2. Payment success page: "支付成功" / "付款成功" / "支付完成" + amount + UI anchor
        if (hasStandalonePaySuccess) {
            return parsePaymentSuccess(lines, nowMs)
        }

        // 3. Dedicated transfer confirmation page (NOT chat bubble)
        val hasTransferSent = lines.any { it.contains("待对方收款") || it == "转账成功" || it == "已转账" }
        if (hasTransferSent) {
            val hasDedicatedAnchor = lines.any {
                it == "完成" || it.contains("转账时间") || it.contains("24小时") || it.contains("零钱")
            }
            if (!hasDedicatedAnchor) return null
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

        // 4. Dedicated receive / red-packet receipt page (requires receipt-page anchor, never chat bubble)
        val hasReceived = lines.any { it == "已收款" || it == "已收钱" || it == "收款成功" || it.contains("已存入零钱") }
        if (hasReceived) {
            val hasOwnDepositAnchor = lines.any {
                it.contains("已存入零钱") || it.contains("查看零钱") || it.contains("收钱时间") ||
                    it.contains("大吉大利") || it == "收款成功" || it == "已收钱"
            }
            // Note: payer reopening a transfer claimed by recipient shows "已收款" + "转账时间" + "收款时间" WITHOUT "已存入零钱"!
            if (!hasOwnDepositAnchor) return null
            val isRedPacket = lines.any { it.contains("红包") || it.contains("大吉大利") }
            // For group red packets ("1.28 / 元 / 已存入零钱 / 已领取3/5个，共20.00元"), cut before "已领取"
            val amountScope = if (isRedPacket) {
                val summaryIdx = lines.indexOfFirst { it.contains("已领取") || it.contains("个红包共") }
                val head = if (summaryIdx > 0) lines.subList(0, summaryIdx) else lines
                head.filterNot { it.contains("共") || it.contains("剩余") }
            } else {
                lines
            }
            val amountPair = if (isRedPacket) {
                // Never fall back to full screen on group red packets ("已领取3/5个，共20.00元" is group total, not your share!)
                ParserUtils.extractPrimaryAmountCents(amountScope) ?: return null
            } else {
                ParserUtils.extractPrimaryAmountCents(lines) ?: return null
            }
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
                confidence = 84
            )
        }

        // 5. Dedicated WeChat Red Packet sent detail screen (only when explicitly allowed or awaiting initial claim, never reopening old claimed group red packet)
        val missedRedPacketMarkers = listOf("手慢了", "派完了", "已抢完", "抢光了", "已过期", "超过24小时", "看看大家的手气")
        val isReopenedPartiallyClaimed = !allowBillDetail && lines.any { Regex("""已领取\s*[1-9]\d*/""").containsMatchIn(it) }
        val isSentRedPacket = !isReopenedPartiallyClaimed &&
            lines.any { it.contains("的红包") } &&
            lines.any { it.contains("已领取") || it.contains("等待对方领取") || it.contains("个红包共") } &&
            lines.none { it.contains("已存入零钱") || it.contains("查看零钱") } &&
            lines.none { l -> missedRedPacketMarkers.any { l.contains(it) } }
        if (isSentRedPacket) {
            val summaryRegex = Regex("""(?:共|剩余)\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.])\s*元?""")
            val amountCents = lines.firstNotNullOfOrNull { line ->
                summaryRegex.find(line)?.groupValues?.get(1)?.let { ParserUtils.parsePlainDecimal(it) }
            } ?: ParserUtils.extractPrimaryAmountCents(lines)?.first ?: return null
            return BillCandidate(
                amountCents = amountCents,
                type = TransactionType.EXPENSE,
                merchant = "发微信红包",
                channel = PaymentChannel.WECHAT,
                paymentMethod = "零钱",
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 84
            )
        }

        return null
    }

    private fun parsePaymentSuccess(lines: List<String>, nowMs: Long): BillCandidate? {
        val hasUiAnchor = lines.any {
            it == "完成" || it == "返回商家" || it == "支付方式" || it == "收款方" ||
                it == "支付总额" || it == "订单状态" || it == "摇一摇有优惠" ||
                it.startsWith("¥") || it.startsWith("￥")
        }
        if (!hasUiAnchor) return null

        val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
        val merchant = extractLabeledValue(lines, listOf("收款方", "商户", "商家"))
            ?: extractMerchantNear(lines, amountPair.second)
            ?: "微信支付"
        val method = extractPaymentMethod(lines)
        val isRepayment = lines.any { it == "信用卡还款" || it == "微粒贷还款" }

        return BillCandidate(
            amountCents = amountPair.first,
            type = if (isRepayment) TransactionType.TRANSFER else TransactionType.EXPENSE,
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
        val statusVal = extractLabeledValue(lines, listOf("当前状态")) ?: ""
        // Never record pending/in-progress refunds or closed/unpaid orders as completed bills
        if (statusVal.contains("退款中") || statusVal.contains("退款申请") || statusVal.contains("处理中") ||
            statusVal.contains("交易关闭") || statusVal.contains("已关闭") || statusVal.contains("未支付")
        ) {
            return null
        }
        val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
        val isIncome = statusVal.contains("存入零钱") || statusVal.contains("已收钱") ||
            statusVal.contains("已全额退款") || statusVal.contains("退款成功") || statusVal.contains("已退款") ||
            lines.any { it.startsWith("+") && ParserUtils.extractAmountCentsFromLine(it) == amountPair.first }
        val isInternal = lines.any { it.contains("提现") || it.contains("信用卡还款") } && !isIncome

        val type = when {
            isIncome -> TransactionType.INCOME
            isInternal -> TransactionType.TRANSFER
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
        val t = ParserUtils.stripOcrArtifacts(text)
        if (t.length < 2 || t.length > 40) return false
        if (NOISE_EXACT.contains(t)) return false
        if (ParserUtils.extractAmountCentsFromLine(t) != null) return false
        if (NOISE_CONTAINS.any { t.contains(it) }) return false
        if (t.all { it.isDigit() || it == '.' || it == ':' || it == '-' || it == ' ' }) return false
        return true
    }
}
