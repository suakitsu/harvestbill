package com.pocket.autoledger.ocr

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.parser.AlipayScreenParser
import com.pocket.autoledger.parser.BillCandidate
import com.pocket.autoledger.parser.EcommerceScreenParser
import com.pocket.autoledger.parser.ParserUtils
import com.pocket.autoledger.parser.WeChatScreenParser

/**
 * Universal offline OCR receipt/payment screen parser.
 * Works across ANY Chinese payment screen, mini-program, WebView, bank app, parking QR,
 * or gallery screenshot — even when Accessibility nodes are empty/obfuscated.
 */
object UniversalOcrBillParser {

    private val FEED_CUTOFF = listOf(
        "猜你喜欢", "为你推荐", "你可能还喜欢", "热卖推荐", "附近好店", "逛一逛", "精选推荐"
    )

    private val PAYMENT_CONTEXT_HINTS = listOf(
        "支付成功", "付款成功", "交易成功", "下单成功", "拼单成功", "收款成功",
        "已支付", "已付款", "实付", "实付款", "付款金额", "支付金额", "账单详情",
        "已存入零钱", "转账成功", "扣款成功", "缴费成功", "充值成功", "已完成"
    )

    private val PAID_AMOUNT_HINTS = listOf(
        "实付", "实付款", "已支付", "支付金额", "付款金额", "交易金额", "订单金额", "消费金额", "合计"
    )

    private val BANK_CARD_REGEX = Regex(
        """[\u4e00-\u9fa5]{2,8}银行(?:储蓄卡|信用卡|借记卡|贷记卡)?(?:[（(][0-9]{4}[)）]|尾号[0-9]{4})?"""
    )

    private val PAYMENT_METHODS = listOf(
        "京东白条", "美团月付", "抖音月付", "先用后付", "花呗", "余额宝", "零钱通", "零钱",
        "京东小金库", "数字人民币", "云闪付", "多多支付", "抖音支付", "美团支付"
    )

    private val NOISE_EXACT = setOf(
        "完成", "已完成", "返回", "关闭", "支付成功", "付款成功", "交易成功", "下单成功", "拼单成功",
        "缴费成功", "充值成功", "扣款成功", "收款成功", "转账成功", "已支付", "已付款",
        "账单详情", "查看订单", "订单详情", "返回首页", "返回商家",
        "实付", "实付款", "实付金额", "支付金额", "付款金额", "交易金额", "订单金额", "消费金额", "合计",
        "支付方式", "付款方式", "收款方", "商户", "商家", "商品说明", "商品", "¥", "￥",
        "微信支付", "支付宝", "京东支付", "美团支付", "抖音支付"
    )

    private val NOISE_CONTAINS = listOf(
        "优惠", "立减", "满减", "抵扣", "红包", "积分", "京豆", "抽奖", "广告",
        "单号", "订单号", "时间", "202", "客服", "发票", "评价", "分享", "立即", "查看"
    )

    fun parse(
        rawOcrLines: List<String>,
        sourcePackage: String = "",
        strictPaymentContext: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val lines = ParserUtils.cleanTexts(rawOcrLines)
        if (lines.isEmpty()) return null

        // 1. Try specialized parsers first for maximum precision
        if (sourcePackage == WeChatScreenParser.PACKAGE_NAME || lines.any { it.contains("微信支付") || it.contains("已存入零钱") }) {
            WeChatScreenParser.parse(lines, allowBillDetail = true, nowMs = nowMs)?.let {
                return it.copy(source = CaptureSource.OCR)
            }
        }
        if (sourcePackage == AlipayScreenParser.PACKAGE_NAME || lines.any { it.contains("支付宝") || it.contains("蚂蚁积分") || it.contains("花呗") }) {
            AlipayScreenParser.parse(lines, allowBillDetail = true, nowMs = nowMs)?.let {
                return it.copy(source = CaptureSource.OCR)
            }
        }
        if (EcommerceScreenParser.isSupportedPackage(sourcePackage)) {
            EcommerceScreenParser.parse(sourcePackage, lines, nowMs = nowMs)?.let {
                return it.copy(source = CaptureSource.OCR)
            }
        }

        // 2. Universal OCR fallback for arbitrary apps / mini-programs / gallery screenshots
        val cutoff = lines.indexOfFirst { l -> FEED_CUTOFF.any { l.contains(it) } }
        val header = if (cutoff > 0) lines.subList(0, cutoff) else lines.take(40)

        val joined = header.joinToString(" ")
        if (strictPaymentContext && PAYMENT_CONTEXT_HINTS.none { joined.contains(it) }) {
            return null
        }

        val amountCents = extractAmount(header) ?: return null
        val channel = detectChannel(sourcePackage, joined)
        val type = detectType(header, joined)
        val method = extractMethod(header)
        val merchant = extractMerchant(header, channel, method)

        return BillCandidate(
            amountCents = amountCents,
            type = type,
            merchant = merchant,
            channel = channel,
            paymentMethod = method,
            timestamp = nowMs,
            source = CaptureSource.OCR,
            rawSummary = header.take(10).joinToString(" | "),
            confidence = 82
        )
    }

    private fun extractAmount(lines: List<String>): Long? {
        for (i in lines.indices) {
            val l = lines[i]
            if (PAID_AMOUNT_HINTS.any { l.contains(it) } && !ParserUtils.isDiscountLine(l)) {
                ParserUtils.extractAmountCentsFromLine(l)?.let { return it }
                val next = lines.getOrNull(i + 1).orEmpty()
                ParserUtils.extractAmountCentsFromLine(next)?.let { return it }
            }
        }
        return ParserUtils.extractPrimaryAmountCents(lines)?.first
    }

    private fun detectChannel(pkg: String, joined: String): PaymentChannel {
        EcommerceScreenParser.SUPPORTED_PACKAGES[pkg]?.let { return it }
        return when {
            pkg == WeChatScreenParser.PACKAGE_NAME || joined.contains("微信") || joined.contains("零钱") -> PaymentChannel.WECHAT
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
        if (joined.contains("退款成功") || joined.contains("收款成功") || joined.contains("已存入零钱") || joined.contains("已到账")) {
            return TransactionType.INCOME
        }
        if (lines.any { it.startsWith("+") && ParserUtils.extractAmountCentsFromLine(it) != null }) {
            return TransactionType.INCOME
        }
        if (joined.contains("提现") || joined.contains("转入余额宝") || joined.contains("信用卡还款")) {
            return TransactionType.TRANSFER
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

    private fun extractMerchant(lines: List<String>, channel: PaymentChannel, method: String): String {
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
                }
            }
        }
        val candidate = lines.firstOrNull { isPlausibleMerchant(it, method) }
        return candidate ?: "${channel.shortLabel}识图账单"
    }

    private fun isPlausibleMerchant(text: String, method: String): Boolean {
        val t = text.trim()
        if (t.length < 2 || t.length > 36) return false
        if (NOISE_EXACT.contains(t) || t == method) return false
        if (BANK_CARD_REGEX.matches(t) || PAYMENT_METHODS.any { t == it }) return false
        if (ParserUtils.extractAmountCentsFromLine(t) != null) return false
        if (NOISE_CONTAINS.any { t.contains(it) }) return false
        if (t.all { it.isDigit() || it == '.' || it == '-' || it == ':' || it == ' ' }) return false
        return true
    }
}
