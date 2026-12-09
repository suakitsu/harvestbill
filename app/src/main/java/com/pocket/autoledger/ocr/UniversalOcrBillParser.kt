package com.pocket.autoledger.ocr

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.parser.AlipayScreenParser
import com.pocket.autoledger.parser.BillCandidate
import com.pocket.autoledger.parser.EcommerceScreenParser
import com.pocket.autoledger.parser.ParserUtils
import com.pocket.autoledger.parser.QQScreenParser
import com.pocket.autoledger.parser.WeChatScreenParser

/**
 * Universal offline OCR receipt/payment screen parser.
 * Hardened against common OCR visual artifacts (e.g. WeChat transfer checkmark circle
 * being misread as a leading "4" or "|" glued onto "¥150.00" or "转账").
 */
object UniversalOcrBillParser {

    private val FEED_CUTOFF = listOf(
        "猜你喜欢", "为你推荐", "你可能还喜欢", "热卖推荐", "附近好店", "逛一逛", "精选推荐",
        "查看权益", "成长值", "福利红包", "半年售", "月售", "回头客", "人气榜", "热卖榜", "点评收录",
        "支付有礼", "芭芭农场", "免费领", "出行红包", "花呗立减红包"
    )

    private val CHAT_WINDOW_MARKERS = listOf(
        "按住 说话", "可按住 转文字", "切换到按住说话", "切换到键盘",
        "更多功能按钮", "语音输入", "聊天信息", "视频通话", "语音通话"
    )

    private val DEDICATED_RECEIPT_ANCHORS = listOf(
        "支付成功", "付款成功", "交易成功", "拼单成功", "收款成功", "退款成功",
        "缴费成功", "充值成功", "扣款成功", "已存入零钱", "查看零钱",
        "账单详情", "交易单号", "订单号", "支付方式", "付款方式",
        "转账时间", "收钱时间", "实付", "实付款"
    )

    private val STRICT_SETTLEMENT_ANCHORS = listOf(
        "支付成功", "付款成功", "交易成功", "拼单成功", "收款成功", "退款成功",
        "已支付", "已付款", "已存入零钱", "转账成功", "扣款成功", "缴费成功", "充值成功",
        "提现成功", "购买成功", "团购成功", "购券成功", "支付已完成", "对方已收款", "我已收款"
    )

    private val ALWAYS_NON_PAYMENT_STATUS_GUARDS = listOf(
        "待付款", "待支付", "立即支付", "去支付", "去结算", "提交订单", "确认订单",
        "交易关闭", "等待付款", "订单已取消", "未支付成功", "请转账", "待确认收款"
    )

    private val STRICT_NON_PAYMENT_GUARDS = listOf(
        "加入购物车", "立即购买", "立即抢购", "退款中", "退款进度",
        "公众号", "公众号文章", "教程", "指南", "点赞", "在看", "关注作者", "阅读原文",
        "账单详情"
    )

    private val ACTUAL_PAID_LABELS = listOf(
        "实际支付", "实际扣款", "实付金额", "实付款", "实付"
    )

    private val SECONDARY_AMOUNT_LABELS = listOf(
        "支付金额", "付款金额", "交易金额", "订单金额", "消费金额", "合计"
    )

    private val NON_PAYMENT_NEXT_LINE_HINTS = listOf(
        "余额", "原价", "优惠", "立减", "满减", "抵扣", "红包", "额度", "运费", "积分"
    )

    private val CHAT_TRANSFER_PROOF_MARKERS = listOf(
        "微信转账", "转账", "已被接收", "已收款", "已收钱", "待确认收款", "微信红包", "已存入零钱"
    )

    private val BANK_CARD_REGEX = Regex(
        """[\u4e00-\u9fa5]{2,8}银行(?:储蓄卡|信用卡|借记卡|贷记卡)?(?:\s*[（(][0-9]{4}[)）]|\s*尾号[0-9]{4})?"""
    )

    private val PAYMENT_METHODS = listOf(
        "京东白条", "美团月付", "抖音月付", "先用后付", "花呗", "余额宝", "零钱通", "零钱",
        "京东小金库", "数字人民币", "云闪付", "多多支付", "抖音支付", "美团支付"
    )

    private val ORDER_BREAKDOWN_CUTOFF = listOf(
        "适用门店", "爆款", "套餐内容", "使用须知", "可用日期", "可用时间", "预约规则", "方式1", "在线点"
    )

    private val QUANTITY_LINE_REGEX = Regex("""^[xX×]\s*\d{1,3}$""")
    private val ARROW_AMOUNT_REGEX = Regex("""[¥￥]\s*[0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?\s*[>›»]$""")
    private val CURRENCY_SPACE = Regex("""([¥￥])\s+([0-9IlOo])""")
    private val DECIMAL_SPACE = Regex("""([0-9])\s*\.\s*([0-9]{1,2})(?![0-9])""")
    private val CONFUSABLE_NUMBER = Regex("""([¥￥])([0-9IlOo,.]+)""")
    private val DECIMAL_COMMA = Regex("""([¥￥][0-9]{1,12}),([0-9]{2})(?![0-9.])""")
    private val STRAY_PREFIX = Regex("""^[0-9A-Za-z✓✔√○●|丨\[\]()]{1,2}\s*([¥￥]\s*[0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.])""")
    private val NOISE_EXACT = setOf(
        "完成", "已完成", "返回", "关闭", "支付成功", "付款成功", "交易成功", "下单成功", "拼单成功",
        "缴费成功", "充值成功", "扣款成功", "收款成功", "转账成功", "已支付", "已付款",
        "已收款", "已收钱", "已被接收", "转账", "微信转账", "支付宝转账",
        "待使用", "待核销", "待发货", "待收货", "待评价", "已使用", "已核销", "客服",
        "账单详情", "查看订单", "订单详情", "返回首页", "回首页", "返回商家", "已领取", "支付有礼",
        "在线点单", "自助使用", "方式1", "方式2", "在线点 到店取", "立即点单，到店自取", "查看详细步骤",
        "全部门店", "爆款", "使用须知", "可用日期", "可用时间", "预约规则", "申请退款", "再来一单",
        "实付", "实付款", "实付金额", "支付金额", "付款金额", "交易金额", "订单金额", "消费金额", "合计",
        "支付方式", "付款方式", "收款方", "商户", "商家", "商品说明", "商品", "¥", "￥",
        "微信支付", "支付宝", "京东支付", "美团支付", "抖音支付", "按住 说话", "可按住 转文字"
    )

    private val NOISE_CONTAINS = listOf(
        "优惠", "立减", "满减", "抵扣", "红包", "积分", "京豆", "抽奖", "广告",
        "单号", "订单号", "时间", "202", "客服", "发票", "评价", "分享", "立即", "查看",
        "KB", "MB", ".pdf", ".doc", "转文字", "说话", "周一至周日", "随时退", "有效期",
        "适用门店", "全部门店", "营业中", "详细步骤", "在线点"
    )

    private val ORDER_ID = Regex(
        """(?:商户订单号|商家订单号|交易单号|交易号|订单编号|订单号|流水号)\s*[:：]?\s*([A-Za-z0-9][A-Za-z0-9_-]*)"""
    )

    private fun mainArea(lines: List<String>): List<String> {
        val result = ArrayList<String>()
        for (line in ParserUtils.cleanTexts(lines)) {
            val cut = line.indexOfAny(FEED_CUTOFF)
            val text = normalizeOcrAmountLine(if (cut < 0) line else line.substring(0, cut))
            if (text.isNotBlank()) result.add(text)
            if (cut >= 0) break
        }
        return result
    }

    private fun receiptDirection(text: String): TransactionType? = when {
        text.contains("对方已收款") || text.contains("商家已收款") ||
            text.contains("对方已收钱") -> TransactionType.EXPENSE
        text.contains("我已收款") || text.contains("我已收钱") -> TransactionType.INCOME
        else -> null
    }

    private fun summaryWithOrder(summary: String, order: String?): String =
        if (order == null || summary.contains(order)) summary else "$summary | $order"
    fun isExplicitlyRejected(rawOcrLines: List<String>): Boolean {
        val rawCleaned = mainArea(rawOcrLines)
        return rejectedMainArea(rawCleaned)
    }

    private fun rejectedMainArea(rawCleaned: List<String>): Boolean {
        if (rawCleaned.isEmpty()) return false
        if (rawCleaned.any { l -> ALWAYS_NON_PAYMENT_STATUS_GUARDS.any { g -> l == g || l.contains(g) } }) {
            return true
        }
        val hasBuyButtons = rawCleaned.any { it.contains("加入购物车") } &&
            rawCleaned.any { it.contains("立即购买") || it.contains("立即抢购") }
        val hasAnySettlement = rawCleaned.any { l ->
            STRICT_SETTLEMENT_ANCHORS.any { l.contains(it) } || l.contains("实付")
        }
        return hasBuyButtons && !hasAnySettlement
    }

    fun parse(
        rawOcrLines: List<String>,
        sourcePackage: String = "",
        strictPaymentContext: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val rawCleaned = mainArea(rawOcrLines)
        if (rawCleaned.isEmpty()) return null

        // If auto-OCR fallback runs silently inside a WeChat chat screen, do NOT falsely trigger on old chat bubbles!
        val isChatScreenshot = rawCleaned.any { l -> CHAT_WINDOW_MARKERS.any { l.contains(it) } }
        if (strictPaymentContext && isChatScreenshot) return null

        // Even if the chat input bar is scrolled/hidden by keyboard, reject chat transfer bubbles during silent auto-OCR
        val looksLikeChatTransferBubbleOnly = rawCleaned.any { it == "已被接收" || it == "已收款" || it == "转账" } &&
            rawCleaned.none { l -> DEDICATED_RECEIPT_ANCHORS.any { l.contains(it) } }
        if (strictPaymentContext && looksLikeChatTransferBubbleOnly) return null

        if (rejectedMainArea(rawCleaned)) return null
        val fullMainText = rawCleaned.joinToString(" ")
        val order = ORDER_ID.find(fullMainText)?.let { "订单号：" + it.groupValues[1] }

        fun specialized(candidate: BillCandidate): BillCandidate = candidate.copy(
            source = CaptureSource.OCR,
            amountCents = actualPaidAmount(rawCleaned) ?: candidate.amountCents,
            type = receiptDirection(fullMainText) ?: candidate.type,
            rawSummary = summaryWithOrder(candidate.rawSummary, order)
        )
        // In silent auto-OCR strict mode, reject historical bill detail screens before dispatching specialized parsers
        if (strictPaymentContext && rawCleaned.take(4).any { it == "账单详情" || it == "交易详情" }) {
            return null
        }

        // 1. Try specialized parsers first (for non-chat dedicated screens)
        val allowDetail = !strictPaymentContext
        if (!isChatScreenshot) {
            if (sourcePackage == WeChatScreenParser.PACKAGE_NAME || rawCleaned.any { it.contains("微信支付") || it.contains("已存入零钱") }) {
                WeChatScreenParser.parse(rawCleaned, allowBillDetail = allowDetail, nowMs = nowMs)?.let {
                    return specialized(it)
                }
            }
            if (sourcePackage == AlipayScreenParser.PACKAGE_NAME || rawCleaned.any { it.contains("支付宝") || it.contains("蚂蚁积分") || it.contains("花呗") }) {
                AlipayScreenParser.parse(rawCleaned, allowBillDetail = allowDetail, nowMs = nowMs)?.let {
                    return specialized(it)
                }
            }
            if (QQScreenParser.isSupportedPackage(sourcePackage) || rawCleaned.any { it.contains("QQ红包") || it.contains("QQ钱包") }) {
                QQScreenParser.parse(rawCleaned, nowMs = nowMs)?.let {
                    return specialized(it)
                }
            }
            if (EcommerceScreenParser.isSupportedPackage(sourcePackage)) {
                EcommerceScreenParser.parse(sourcePackage, rawCleaned, nowMs = nowMs)?.let {
                    return specialized(it)
                }
            }
        }

        // 2. Universal OCR parser (including user-initiated gallery/manual OCR of chat transfer screenshots)
        val header = rawCleaned

        if (strictPaymentContext) {
            if (header.any { l -> STRICT_NON_PAYMENT_GUARDS.any { g -> l.contains(g) } }) {
                return null
            }
            val hasStandaloneSettlement = header.any { line ->
                STRICT_SETTLEMENT_ANCHORS.any { anchor ->
                    line == anchor || (
                        line.contains(anchor) &&
                            line.length <= anchor.length + 6 &&
                            !line.contains("？") && !line.contains("?") &&
                            !line.contains("如何") && !line.contains("怎么") &&
                            !line.contains("查看") && !line.contains("记录") &&
                            !line.contains("教程")
                        )
                }
            }
            if (!hasStandaloneSettlement) return null
        }

        // Manual chat-screenshot OCR must still contain an actual transfer/red-packet marker (never plain chat price quotes!)
        if (isChatScreenshot && header.none { l -> CHAT_TRANSFER_PROOF_MARKERS.any { l.contains(it) } }) {
            return null
        }

        val amountLines = if (strictPaymentContext && !isChatScreenshot) {
            val btnEnd = header.indexOfFirst { it == "查看订单" || it == "返回首页" || (it == "订单详情" && header.indexOf(it) > 2) }
            if (btnEnd > 0) header.subList(0, btnEnd) else header
        } else {
            header
        }

        val joined = header.joinToString(" ")

        // For chat screenshots (e.g. multiple bubbles), prefer the BOTTOM-MOST (most recent) ¥ amount
        // and evaluate direction ONLY on the lines belonging to that bottom bubble (never an older bubble above!)
        val bubbleResult = if (isChatScreenshot) extractLatestBubbleAmountWithIndex(header) else null
        val amountCents = if (isChatScreenshot) {
            bubbleResult?.first
        } else {
            extractAmount(amountLines)
        } ?: return null

        val channel = detectChannel(sourcePackage, joined, isChatScreenshot)
        val type = if (isChatScreenshot && bubbleResult != null) {
            val bubbleIdx = bubbleResult.second
            // WeChat transfer bubble layout is strictly top-to-bottom: amount -> status ("已收款"/"已被接收") -> "微信转账"
            val bubbleWindow = header.subList(bubbleIdx, minOf(header.size, bubbleIdx + 3))
            val bubbleJoined = bubbleWindow.joinToString(" ")
            receiptDirection(bubbleJoined) ?: when {
                bubbleJoined.contains("已被接收") || bubbleJoined.contains("对方已收钱") -> TransactionType.EXPENSE
                bubbleJoined.contains("已存入零钱") || bubbleJoined.contains("已收钱") || bubbleJoined.contains("已收款") -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }
        } else {
            detectType(header, joined)
        }
        val method = extractMethod(header)
        val merchant = extractMerchant(header, channel, method, isChatScreenshot)

        return BillCandidate(
            amountCents = amountCents,
            type = type,
            merchant = merchant,
            channel = channel,
            paymentMethod = method,
            timestamp = nowMs,
            source = CaptureSource.OCR,
            rawSummary = summaryWithOrder(header.take(10).joinToString(" | "), order),
            confidence = 82
        )
    }

    /**
     * Fixes common ML Kit Chinese v2 OCR misreads on payment receipts:
     * - Checkmark / circle icons glued onto amounts ("4¥150.00", "✓ ¥150.00", "|转账")
     * - Spaces around decimal points ("¥ 18 . 50" -> "¥18.50")
     * - Decimal comma misread on 2-digit cents ("¥18,50" -> "¥18.50", preserving thousands "¥1,299.00")
     * - Confusable letters inside currency numbers ("¥l8.50" -> "¥18.50", "¥O.50" -> "¥0.50")
     */
    internal fun normalizeOcrAmountLine(line: String): String {
        var s = line.trim()
        // Fix spaced decimal dot around currency/digits: "¥ 18 . 50" -> "¥18.50"
        s = s.replace(CURRENCY_SPACE, "$1$2")
        s = s.replace(DECIMAL_SPACE, "$1.$2")
        // Fix letter-for-digit confusables immediately after ¥/￥ (e.g. "¥l8.50" -> "¥18.50", "¥O.50" -> "¥0.50")
        s = s.replace(CONFUSABLE_NUMBER) { m ->
            val fixedNum = m.groupValues[2]
                .replace('l', '1')
                .replace('I', '1')
                .replace('O', '0')
                .replace('o', '0')
            "${m.groupValues[1]}$fixedNum"
        }
        // Fix comma misread for decimal dot when followed by exactly 2 digits at end (e.g. "¥18,50" -> "¥18.50", NOT "¥1,299.00")
        s = s.replace(DECIMAL_COMMA, "$1.$2")
        // If there is a currency symbol preceded by 1-2 stray icon-misread chars (e.g. "4¥150.00", "✓¥150.00", "✓¥18.50 待付款")
        // Replace ONLY the matched icon+amount span so trailing status words like "待付款" are never discarded!
        STRAY_PREFIX.find(s)?.let { m ->
            return s.replaceRange(m.range, m.groupValues[1])
        }
        return ParserUtils.stripOcrArtifacts(s)
    }

    private fun extractLatestBubbleAmountWithIndex(lines: List<String>): Pair<Long, Int>? {
        // Look ONLY downward from the ¥ line (amount -> status -> "微信转账") so a later plain-text quote
        // ("下一单报价 ¥18.00") can NEVER borrow the previous bubble's "微信转账" marker!
        for (i in lines.indices.reversed()) {
            val l = lines[i]
            if (ParserUtils.isDiscountLine(l)) continue
            if (l.contains("¥") || l.contains("￥")) {
                val downwardWindow = lines.subList(i, minOf(lines.size, i + 3))
                if (downwardWindow.any { w -> CHAT_TRANSFER_PROOF_MARKERS.any { w.contains(it) } }) {
                    ParserUtils.extractAmountCentsFromLine(l)?.let { return it to i }
                }
            }
        }
        return null
    }

    private fun actualPaidAmount(lines: List<String>): Long? {
        for ((index, line) in lines.withIndex()) {
            val label = ACTUAL_PAID_LABELS.firstOrNull { line.contains(it) } ?: continue
            val field = line.substringAfter(label)
            if (ParserUtils.isDiscountLine(label + field)) continue
            ParserUtils.extractAmountCentsFromLine(label + field)?.let { return it }
            val next = lines.getOrNull(index + 1) ?: continue
            if (SECONDARY_AMOUNT_LABELS.none { next.contains(it) } &&
                NON_PAYMENT_NEXT_LINE_HINTS.none { next.contains(it) }
            ) {
                ParserUtils.extractAmountCentsFromLine(next)?.let { return it }
            }
        }
        return null
    }

    private fun extractAmount(lines: List<String>): Long? {
        actualPaidAmount(lines)?.let { return it }
        // 1b. Secondary amount labels ("支付金额", "付款金额", "交易金额", "订单金额", "合计")
        for (i in lines.indices) {
            val l = lines[i]
            if (SECONDARY_AMOUNT_LABELS.any { l.contains(it) } && !ParserUtils.isDiscountLine(l)) {
                ParserUtils.extractAmountCentsFromLine(l)?.let { return it }
                val next = lines.getOrNull(i + 1).orEmpty()
                if (NON_PAYMENT_NEXT_LINE_HINTS.none { next.contains(it) }) {
                    ParserUtils.extractAmountCentsFromLine(next)?.let { return it }
                }
            }
        }

        // 2. Order / voucher detail pages (Douyin / 抖省省 / Meituan "待使用"):
        //    Top-right shows original unit/tag price (e.g. "¥20") ABOVE quantity "x1",
        //    while the actual paid total (e.g. "¥10.88 >") sits BELOW "x1" and ABOVE breakdown sections ("爆款"/"适用门店").
        val breakdownCutoff = lines.indexOfFirst { l -> ORDER_BREAKDOWN_CUTOFF.any { l.contains(it) } }
        val orderHead = if (breakdownCutoff > 1) lines.subList(0, breakdownCutoff) else lines

        val qtyIdx = orderHead.indexOfFirst { QUANTITY_LINE_REGEX.matches(it.trim()) }
        if (qtyIdx >= 0 && qtyIdx + 1 < orderHead.size) {
            val afterQty = orderHead.subList(qtyIdx + 1, minOf(orderHead.size, qtyIdx + 6))
            ParserUtils.extractPrimaryAmountCents(afterQty)?.first?.let { return it }
        }

        // 3. Clickable breakdown-arrow price ("¥10.88 >") inside the order header beats plain original tag price ("¥20")
        for (i in orderHead.indices) {
            val l = orderHead[i].trim()
            if (ParserUtils.isDiscountContext(orderHead, i)) continue
            if (ARROW_AMOUNT_REGEX.containsMatchIn(l)) {
                ParserUtils.extractAmountCentsFromLine(l)?.let { return it }
            }
            if ((l == ">" || l == "›") && i > 0 && !ParserUtils.isDiscountContext(orderHead, i - 1)) {
                ParserUtils.extractPrimaryAmountCents(orderHead.subList(maxOf(0, i - 3), i))?.first?.let { return it }
            }
        }

        return ParserUtils.extractPrimaryAmountCents(orderHead)?.first
            ?: ParserUtils.extractPrimaryAmountCents(lines)?.first
    }

    private fun detectChannel(pkg: String, joined: String, isChatScreenshot: Boolean): PaymentChannel {
        EcommerceScreenParser.SUPPORTED_PACKAGES[pkg]?.let { return it }
        return when {
            pkg == WeChatScreenParser.PACKAGE_NAME || isChatScreenshot || joined.contains("微信") || joined.contains("零钱") -> PaymentChannel.WECHAT
            pkg == AlipayScreenParser.PACKAGE_NAME || joined.contains("支付宝") || joined.contains("花呗") || joined.contains("余额宝") -> PaymentChannel.ALIPAY
            joined.contains("京东") || joined.contains("白条") -> PaymentChannel.JD
            joined.contains("淘宝") || joined.contains("天猫") -> PaymentChannel.TAOBAO
            joined.contains("美团") -> PaymentChannel.MEITUAN
            joined.contains("抖音") -> PaymentChannel.DOUYIN
            joined.contains("拼多多") || joined.contains("多多支付") -> PaymentChannel.PDD
            joined.contains("云闪付") -> PaymentChannel.UNIONPAY
            joined.contains("数字人民币") -> PaymentChannel.BANK
            joined.contains("银行") -> PaymentChannel.BANK
            else -> PaymentChannel.OTHER
        }
    }

    private fun detectType(lines: List<String>, joined: String): TransactionType {
        // Explicit internal transfers MUST be checked BEFORE generic "已到账" (e.g. "提现成功 已到账")
        if (joined.contains("提现") || joined.contains("转入余额宝") || joined.contains("余额宝转入") ||
            joined.contains("零钱通转入") || joined.contains("信用卡还款")
        ) {
            return TransactionType.TRANSFER
        }
        receiptDirection(joined)?.let { return it }
        val isBuyerPaymentReceipt = joined.contains("支付成功") || joined.contains("付款成功") ||
            joined.contains("实付") || joined.contains("购买成功") || joined.contains("扣款成功")
        if (joined.contains("退款成功") || joined.contains("原路退回") || joined.contains("已存入零钱") ||
            (!isBuyerPaymentReceipt && (joined.contains("收款成功") || joined.contains("已收款") || joined.contains("已到账")))
        ) {
            return TransactionType.INCOME
        }
        if (lines.any { it.startsWith("+") && ParserUtils.extractAmountCentsFromLine(it) != null }) {
            return TransactionType.INCOME
        }
        return TransactionType.EXPENSE
    }

    private fun extractMethod(lines: List<String>): String {
        for (line in lines) {
            BANK_CARD_REGEX.find(line)?.value?.let { return it }
        }
        for (line in lines) {
            PAYMENT_METHODS.firstOrNull { line.contains(it) }?.let { return it }
        }
        return ""
    }

    private fun extractMerchant(
        lines: List<String>,
        channel: PaymentChannel,
        method: String,
        isChatScreenshot: Boolean
    ): String {
        if (isChatScreenshot) {
            // Top bar of WeChat chat usually holds the contact nickname
            val contact = lines.firstOrNull { isPlausibleMerchant(it, method) }
            if (contact != null) return "$contact（微信转账）"
            return "微信转账"
        }
        val labels = listOf("收款方", "商户全称", "商户", "商家", "店铺", "门店", "商品说明", "商品")
        for (i in lines.indices) {
            val l = lines[i]
            for (label in labels) {
                if (l == label || l == "$label:" || l == "$label：") {
                    val next = lines.getOrNull(i + 1).orEmpty()
                    if (isPlausibleMerchant(next, method)) return next
                } else if (l.startsWith("$label:") || l.startsWith("$label：")) {
                    val v = l.substringAfter(':').substringAfter('：').trim()
                    if (isPlausibleMerchant(v, method)) return v
                } else if (l.startsWith("$label ")) {
                    val v = l.removePrefix("$label").trim()
                    if (isPlausibleMerchant(v, method)) return v
                }
            }
        }
        // Group-buy / voucher order pages (Douyin / 抖省省 / Meituan): store name appears right under "适用门店(...)"
        val storeIdx = lines.indexOfFirst { it.startsWith("适用门店") }
        if (storeIdx >= 0) {
            for (j in (storeIdx + 1)..minOf(lines.lastIndex, storeIdx + 3)) {
                val storeCandidate = lines[j].trim()
                if (isPlausibleMerchant(storeCandidate, method)) {
                    return storeCandidate
                }
            }
        }
        // Fallback: strip leading promo bracket like "【抖音支付立减】巴拿拿铁" -> "巴拿拿铁"
        val cleanedPromoTitle = lines.firstNotNullOfOrNull { line ->
            if (line.startsWith("【") && line.contains("】")) {
                val stripped = line.substringAfter("】").trim()
                if (isPlausibleMerchant(stripped, method)) stripped else null
            } else null
        }
        val candidate = lines.firstOrNull { isPlausibleMerchant(it, method) } ?: cleanedPromoTitle
        return candidate ?: "${channel.shortLabel}识图账单"
    }

    private fun isPlausibleMerchant(text: String, method: String): Boolean {
        val t = ParserUtils.stripOcrArtifacts(text)
        if (t.length < 2 || t.length > 36) return false
        if (NOISE_EXACT.contains(t) || t == method) return false
        if (BANK_CARD_REGEX.matches(t) || PAYMENT_METHODS.any { t == it }) return false
        if (ParserUtils.extractAmountCentsFromLine(t) != null) return false
        if (NOISE_CONTAINS.any { t.contains(it) }) return false
        if (t.all { it.isDigit() || it == '.' || it == '-' || it == ':' || it == ' ' }) return false
        return true
    }
}
