package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType

/**
 * Semantic anchor-based parser for Alipay (com.eg.android.AlipayGphone) payment screens.
 * Key real-world detail:
 * - Scanning a small merchant/vendor personal QR code (e.g. "巷口甜品铺(示例商户)") shows
 *   "转账成功" or "余额宝(转出资金付款)". Money left your pocket -> EXPENSE, not internal TRANSFER!
 * - Only explicit self-account movements ("提现", "转入余额宝", "信用卡还款") are TRANSFER.
 */
object AlipayScreenParser {

    const val PACKAGE_NAME = "com.eg.android.AlipayGphone"

    private val INTERNAL_TRANSFER_HINTS = listOf(
        "提现", "转入余额宝", "余额宝转入", "余额宝转出到银行卡", "余额宝转出到余额",
        "转出到银行卡", "信用卡还款", "花呗还款", "借呗还款", "充值到余额"
    )

    private val PROMO_CUTOFF_HINTS = listOf(
        "支付有礼", "芭芭农场", "出行红包", "花呗立减红包", "免费领", "话费券", "蚂蚁庄园", "领积分"
    )

    private val NOISE_EXACT = setOf(
        "完成", "返回", "关闭", "回首页", "返回首页", "付款成功", "支付成功", "交易成功", "转账成功", "收款成功",
        "付款方式", "支付方式", "收款方", "商家", "商品说明", "创建时间", "订单号", "商家订单号",
        "账单详情", "查看账单", "领积分", "蚂蚁积分", "去看看", "立即使用", "评价", "已领取",
        "对订单有疑惑", "联系商家", "再来一单", "¥", "￥", "支付宝", "转账付款", "扫码付款", "支付有礼"
    )

    private val NOISE_CONTAINS = listOf(
        "优惠", "立减", "红包", "积分", "蚂蚁森林", "庄园", "能量", "抽奖", "广告",
        "花呗金", "消费券", "点击", "立即", "领取", "查看", "免费", "推荐",
        "订单号", "创建时间", "账单分类", "标签", "备注", "电子凭证", "202"
    )

    private val PAYMENT_METHOD_KEYWORDS = listOf(
        "花呗", "余额宝", "账户余额", "余额", "银行", "储蓄卡", "信用卡", "亲情卡", "网商银行"
    )

    fun parse(
        rawTexts: List<String>,
        allowBillDetail: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val lines = ParserUtils.cleanTexts(rawTexts)
        if (lines.size < 2) return null

        // Reject historical transfer record list screen
        if (lines.any { it == "转账记录" || it == "全部账单" }) return null

        // Truncate bottom promo cards ("支付有礼" / "出行红包 0.1元" / "花呗立减红包 1.08元" / "话费券 0.5元")
        // FIRST so promo buttons like "去信用卡还款" never flip an EXPENSE into a TRANSFER!
        val promoCutoff = lines.indexOfFirst { l -> PROMO_CUTOFF_HINTS.any { l.contains(it) } }
        val coreLines = if (promoCutoff > 1) lines.subList(0, promoCutoff) else lines

        val hasLivePaySuccess = coreLines.any {
            (it == "付款成功" || it == "支付成功" || (it.contains("付款成功") || it.contains("支付成功")) && it.length <= 12) &&
                !it.contains("失败") && !it.contains("未成功")
        }

        // 1. Alipay Bill Detail page (do NOT misclassify a live payment result page that merely shows "订单号"!)
        val isBillDetail = lines.any { it == "账单详情" || it == "商品说明" } ||
            (!hasLivePaySuccess && lines.any { it == "订单号" })
        if (isBillDetail) {
            if (!allowBillDetail) return null
            return parseBillDetail(lines, nowMs)
        }

        val coreJoined = coreLines.joinToString(" ")
        val isInternalTransfer = INTERNAL_TRANSFER_HINTS.any { coreJoined.contains(it) }

        // 2. Payment Success page
        if (hasLivePaySuccess) {
            val hasAnchor = lines.any {
                it == "完成" || it == "回首页" || it == "付款方式" || it == "支付方式" || it == "查看账单" ||
                    it.startsWith("¥") || it.startsWith("￥") || it.endsWith("元")
            }
            if (!hasAnchor) return null
            val amountPair = ParserUtils.extractPrimaryAmountCents(coreLines) ?: return null
            val merchant = extractLabeledValue(coreLines, listOf("收款方", "付款给", "商户", "商家"))
                ?: extractMerchantNear(coreLines, amountPair.second)
                ?: "支付宝付款"
            val method = cleanPaymentMethod(extractPaymentMethod(coreLines))

            return BillCandidate(
                amountCents = amountPair.first,
                type = if (isInternalTransfer) TransactionType.TRANSFER else TransactionType.EXPENSE,
                merchant = merchant,
                channel = PaymentChannel.ALIPAY,
                paymentMethod = method,
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = coreLines.take(10).joinToString(" | "),
                confidence = if (merchant != "支付宝付款") 92 else 75
            )
        }

        // 3. Transfer Success (Personal QR code payment like street vendor / milk tea shop counts as EXPENSE;
        //    explicit self-account moves like "转入余额宝 + 转入成功" count as TRANSFER!)
        val hasTransfer = coreLines.any {
            (it.contains("转账成功") || it.contains("已转入对方账户") || (isInternalTransfer && it.contains("转入成功"))) &&
                !it.contains("失败") && !it.contains("未成功")
        }
        if (hasTransfer) {
            val amountPair = ParserUtils.extractPrimaryAmountCents(coreLines) ?: return null
            val target = extractLabeledValue(coreLines, listOf("收款方", "转账给", "付款给"))
                ?: extractMerchantNear(coreLines, amountPair.second)
                ?: "支付宝转账"
            val method = cleanPaymentMethod(extractPaymentMethod(coreLines))
            return BillCandidate(
                amountCents = amountPair.first,
                type = if (isInternalTransfer) TransactionType.TRANSFER else TransactionType.EXPENSE,
                merchant = target,
                channel = PaymentChannel.ALIPAY,
                paymentMethod = method,
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = coreLines.take(8).joinToString(" | "),
                confidence = 90
            )
        }

        // 4. Receive Success or Red Packet Received
        val joined = lines.joinToString(" ")
        val hasIncome = lines.any {
            it == "收款成功" || it == "已收款" || it == "收钱成功" ||
                (it.contains("已存入余额") && joined.contains("红包"))
        }
        if (hasIncome) {
            val isRedPacket = joined.contains("红包")
            val amountScope = if (isRedPacket) {
                val summaryIdx = lines.indexOfFirst { it.contains("已领取") || it.contains("个红包共") }
                val head = if (summaryIdx > 0) lines.subList(0, summaryIdx) else lines
                head.filterNot { it.contains("共") || it.contains("剩余") }
            } else {
                lines
            }
            val amountPair = if (isRedPacket) {
                ParserUtils.extractPrimaryAmountCents(amountScope) ?: return null
            } else {
                ParserUtils.extractPrimaryAmountCents(lines) ?: return null
            }
            val sender = if (isRedPacket) {
                lines.firstOrNull { it.contains("的红包") } ?: "支付宝红包收款"
            } else {
                extractMerchantNear(lines, amountPair.second) ?: "支付宝收款"
            }
            return BillCandidate(
                amountCents = amountPair.first,
                type = TransactionType.INCOME,
                merchant = sender,
                channel = PaymentChannel.ALIPAY,
                paymentMethod = "余额",
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 82
            )
        }

        // 5. Alipay Red Packet Sent ("红包已发出" / "发红包成功" / sent red packet detail "已领取0/1个，共xx元")
        // Strictly ignore promo "已领取" + "出行红包"/"花呗立减红包" buttons on payment/transfer screens!
        val missedRedPacketMarkers = listOf("手慢了", "派完了", "已抢完", "抢光了", "已过期", "超过24小时", "看看大家的手气")
        val hasPromoBanner = lines.any { it.contains("支付有礼") || it.contains("免费领") || it.contains("芭芭农场") }
        val isSentRedPacket = !hasPromoBanner && lines.any {
            it == "发红包成功" || it == "红包已发出" ||
                (joined.contains("红包") && ((it.contains("已领取") && it.contains("/")) || it.contains("个红包共")))
        } && lines.none { it.contains("已存入余额") } &&
            lines.none { l -> missedRedPacketMarkers.any { l.contains(it) } }
        if (isSentRedPacket) {
            val summaryRegex = Regex("""(?:共|剩余)\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.])\s*元?""")
            val amountCents = lines.firstNotNullOfOrNull { line ->
                summaryRegex.find(line)?.groupValues?.get(1)?.let { ParserUtils.parsePlainDecimal(it) }
            } ?: ParserUtils.extractPrimaryAmountCents(lines)?.first ?: return null
            return BillCandidate(
                amountCents = amountCents,
                type = TransactionType.EXPENSE,
                merchant = "发支付宝红包",
                channel = PaymentChannel.ALIPAY,
                paymentMethod = cleanPaymentMethod(extractPaymentMethod(lines)).ifBlank { "余额" },
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = lines.take(8).joinToString(" | "),
                confidence = 84
            )
        }

        return null
    }

    private fun parseBillDetail(lines: List<String>, nowMs: Long): BillCandidate? {
        // Reject closed / unpaid / pending-refund bill detail pages so cancelled orders are never recorded as expenses
        val invalidStatuses = listOf("交易关闭", "等待付款", "待付款", "已关闭", "退款中", "退款处理中")
        if (lines.any { line -> invalidStatuses.any { st -> line == st || line.startsWith("当前状态") && line.contains(st) } }) {
            return null
        }
        val amountPair = ParserUtils.extractPrimaryAmountCents(lines) ?: return null
        val amountLine = lines.getOrNull(amountPair.second).orEmpty()
        val prevLine = lines.getOrNull(amountPair.second - 1)?.trim().orEmpty()
        val joined = lines.joinToString(" ")
        val isInternalTransfer = INTERNAL_TRANSFER_HINTS.any { joined.contains(it) }
        val isIncome = !isInternalTransfer && (
            amountLine.startsWith("+") ||
                prevLine == "+" ||
                lines.any { it.contains("退款成功") || it.contains("收款成功") || it.contains("收益") }
            )

        val type = when {
            isInternalTransfer -> TransactionType.TRANSFER
            isIncome -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }
        val merchant = extractLabeledValue(lines, listOf("商品说明", "收款方", "对方账户"))
            ?: extractMerchantNear(lines, amountPair.second)
            ?: "支付宝账单"
        val method = cleanPaymentMethod(extractLabeledValue(lines, listOf("付款方式", "收款方式")) ?: extractPaymentMethod(lines))

        return BillCandidate(
            amountCents = amountPair.first,
            type = type,
            merchant = merchant,
            channel = PaymentChannel.ALIPAY,
            paymentMethod = method,
            timestamp = nowMs,
            source = CaptureSource.ACCESSIBILITY,
            rawSummary = lines.take(12).joinToString(" | "),
            confidence = 95
        )
    }

    private fun cleanPaymentMethod(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        // Strip verbose Alipay helper phrases such as "余额宝(转出资金付款)" -> "余额宝"
        return trimmed
            .replace(Regex("""[（(][^()（）]*(?:转出资金|付款|默认|优惠|扣款)[^()（）]*[)）]"""), "")
            .trim()
            .ifBlank { trimmed }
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
        val indices = listOf(amountIndex + 1, amountIndex - 1, amountIndex + 2, amountIndex - 2)
            .filter { it in lines.indices }
        for (idx in indices) {
            val text = lines[idx]
            if (isPlausibleMerchant(text) && !isPaymentMethodLine(text)) return text
        }
        return lines.firstOrNull { isPlausibleMerchant(it) && !isPaymentMethodLine(it) }
    }

    private fun extractPaymentMethod(lines: List<String>): String {
        val labeled = extractLabeledValue(lines, listOf("付款方式", "支付方式"))
        if (!labeled.isNullOrBlank()) return labeled
        return lines.firstOrNull { isPaymentMethodLine(it) } ?: ""
    }

    private fun isPaymentMethodLine(text: String): Boolean {
        if (text.length > 32) return false
        return PAYMENT_METHOD_KEYWORDS.any { text.contains(it) }
    }

    private fun isPlausibleMerchant(text: String): Boolean {
        val t = text.trim()
        if (t.length < 2 || t.length > 42) return false
        if (NOISE_EXACT.contains(t)) return false
        if (ParserUtils.extractAmountCentsFromLine(t) != null) return false
        if (NOISE_CONTAINS.any { t.contains(it) }) return false
        if (t.all { it.isDigit() || it == '.' || it == ':' || it == '-' || it == ' ' }) return false
        return true
    }
}
