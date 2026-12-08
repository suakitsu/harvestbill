package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType

/**
 * Complementary notification parser for:
 * - WeChat / Alipay payment & auto-debit notifications
 * - JD / Meituan / Douyin / Taobao / PDD payment & credit notifications (白条/月付)
 * - 16+ Chinese bank apps + UnionPay
 * - System SMS notifications (e.g. Xiaomi HyperOS com.android.mms bank debit SMS, no READ_SMS needed!)
 */
object NotificationBillParser {

    private val SUPPORTED_BANK_PACKAGES = setOf(
        "com.unionpay",
        "com.unionpay.tsmservice",
        "cmb.pb",                     // 招商银行
        "com.cmbchina.ccd.pluto.cmbActivity", // 掌上生活
        "com.icbc",                   // 工商银行
        "com.icbc.elife",             // 工银e生活
        "com.chinamworld.main",       // 建设银行
        "com.ccb.longzhifu",          // 建行龙支付
        "com.android.bankabc",        // 农业银行
        "com.chinamworld.bocmbci",    // 中国银行
        "com.bankcomm.Bankcomm",      // 交通银行
        "com.bankcomm.maidanba",      // 买单吧
        "com.yitong.mbank.psbc",      // 邮储银行
        "com.pingan.paces.ccms",      // 平安口袋银行
        "com.ecitic.bank.mobile",     // 中信银行
        "com.citiccard.mobilebank",   // 动卡空间
        "com.cib.cibmb",              // 兴业银行
        "com.spdbccc.app",            // 浦大喜奔
        "cn.com.spdb.mobilebank.per", // 浦发银行
        "com.cgbchina.xpt",           // 广发发现精彩
        "cn.com.cmbc.newmbank",       // 民生银行
        "com.cebbank.mobile.cemb",    // 光大银行
        "com.hxb.mobile.client",      // 华夏银行
        "com.rytong.bankbj",          // 北京银行
        "cn.com.shbank.mper",         // 上海银行
        "com.czbank.mbank",           // 浙商银行
        "com.nanjingbank.mobile",     // 南京银行
        "cn.jsb.china",               // 江苏银行
        "com.nbbank",                 // 宁波银行
        "com.mybank.android.phone",   // 网商银行
        "com.webank.wemoney"          // 微众银行
    )

    private val SMS_PACKAGES = setOf(
        "com.android.mms",
        "com.miui.mms",
        "com.huawei.mms",
        "com.hihonor.mms",
        "com.oplus.mms",
        "com.coloros.mms",
        "com.samsung.android.messaging",
        "com.google.android.apps.messaging"
    )

    private val BANK_SMS_SENDER_HINTS = listOf(
        "银行", "信用卡", "储蓄卡", "借记卡", "银联", "云闪付", "网联",
        "白条", "美团月付", "抖音月付", "抖音支付", "合众易宝", "抖省省", "农商", "农信", "尾号",
        "95555", "95588", "95533", "95599", "95566", "95580", "95511", "95558", "95561",
        "95528", "95508", "95568", "95595", "95501", "95577", "95526", "95559", "95188"
    )

    private val WECHAT_BANK_OFFICIAL_TITLE_HINTS = listOf(
        "银行", "微银行", "掌上生活", "云闪付", "银联", "买单吧", "动卡空间", "信用卡中心", "农信"
    )

    private val WECHAT_BANK_OFFICIAL_BODY_HINTS = listOf(
        "尾号", "储蓄卡", "信用卡", "借记卡", "动账", "交易提醒", "支出提醒", "消费提醒",
        "入账提醒", "扣款通知", "快捷支付", "网上支付", "账户余额", "可用余额", "合众易宝", "抖音支付"
    )

    private val EXPENSE_HINTS = listOf(
        "支付", "付款", "消费", "支出", "扣款", "扣除", "扣费", "代扣", "交易成功", "花呗", "白条", "月付",
        "转出", "转账", "快捷支付", "快捷交易", "支取", "支付宝交易", "微信交易", "网上支付",
        "刷卡", "银联消费", "合众易宝", "抖音支付"
    )
    private val INCOME_HINTS = listOf(
        "收款", "到账", "收入", "入账", "退款", "原路退回", "转入", "存入零钱", "存入余额", "收到一笔", "工资", "代发"
    )
    private val IGNORE_HINTS = listOf(
        "验证码", "校验码", "动态码", "登录", "密码", "优惠券", "活动", "签到",
        "提醒还款", "还款提醒", "账单已出", "最低还款", "提升额度", "临时额度", "额度调整", "抽奖", "邀请",
        "直播", "待支付", "支付失败", "扣款失败", "余额不足", "取消订单", "退款失败", "申请退款", "退款中"
    )

    private val MERCHANT_PATTERNS = listOf(
        Regex("""(?:收款方|商户|商家|消费商户|对方)[:：\s]*([^\s,，。；;]{2,28})"""),
        Regex("""(?:在|于)([^\s,，。；;]{2,24}?)(?:消费|付款|支付|扣款|快捷支付)"""),
        Regex("""向([^\s,，。；;]{2,24}?)(?:付款|支付|转账)""")
    )

    private val BANK_NAME_TAIL_REGEX = Regex("""([\u4e00-\u9fa5]{2,6}银行)""")
    private val CARD_TAIL_REGEX = Regex("""(?:尾号|卡号后四位|末四位)[^0-9]{0,2}([0-9]{4})""")
    private val ACTION_AMOUNT_REGEX = Regex(
        """(?:支出|消费|扣款|扣除|支付|付款|快捷支付|网上支付|交易金额|金额|入账|收入|退款)[:：为]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*([0-9]{1,7}(?:,[0-9]{3})*\.[0-9]{1,2})""",
        RegexOption.IGNORE_CASE
    )

    fun parse(
        packageName: String,
        title: String,
        text: String,
        bigText: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val body = listOf(title, bigText.ifBlank { text })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (body.length < 4) return null

        // Strictly reject OTPs, promo pushes, failed payments, and bill statements
        if (IGNORE_HINTS.any { body.contains(it) }) return null

        val isSms = packageName in SMS_PACKAGES || packageName in DynamicRuleEngine.extraSmsPackages()
        var channel = when {
            packageName == WeChatScreenParser.PACKAGE_NAME -> PaymentChannel.WECHAT
            packageName == AlipayScreenParser.PACKAGE_NAME -> PaymentChannel.ALIPAY
            QQScreenParser.isSupportedPackage(packageName) -> PaymentChannel.QQ
            EcommerceScreenParser.isSupportedPackage(packageName) ->
                EcommerceScreenParser.resolveChannelForPackage(packageName) ?: PaymentChannel.OTHER
            packageName == "com.unionpay" -> PaymentChannel.UNIONPAY
            packageName in SUPPORTED_BANK_PACKAGES ||
                packageName in DynamicRuleEngine.extraBankPackages() ||
                isLikelyBankAppPackage(packageName, body) -> PaymentChannel.BANK
            isSms -> resolveSmsChannel(title, body) ?: return null
            else -> return null
        }

        // For WeChat, accept BOTH WeChat Pay alerts AND official bank-card debit alerts (e.g. 招商银行/建设银行公众号动账提醒),
        // while still strictly rejecting normal friend chat messages!
        if (channel == PaymentChannel.WECHAT && !isSms) {
            val isWechatPayNotif = title.contains("微信支付") ||
                title.contains("微信收款") ||
                body.contains("微信支付") ||
                body.contains("付款金额") ||
                body.contains("自动扣费") ||
                body.contains("收款到账") ||
                body.contains("二维码收款")
            val isWechatBankOfficialAlert = !isWechatPayNotif &&
                WECHAT_BANK_OFFICIAL_TITLE_HINTS.any { title.contains(it) } &&
                WECHAT_BANK_OFFICIAL_BODY_HINTS.any { body.contains(it) }
            if (!isWechatPayNotif && !isWechatBankOfficialAlert) return null
            if (isWechatBankOfficialAlert) {
                channel = resolveBankBodyChannel(body)
            }
        }

        // Upgrade BANK app notifications that explicitly name 抖音支付 / 合众易宝 / 抖省省 for clearer attribution
        if (channel == PaymentChannel.BANK && !isSms) {
            channel = resolveBankBodyChannel(body)
        }

        // For QQ, only accept QQ Wallet / Tenpay payment notifications, never normal friend chats
        if (channel == PaymentChannel.QQ && !isSms) {
            val isQqPayNotif = title.contains("QQ钱包") ||
                title.contains("财付通") ||
                body.contains("QQ钱包") ||
                body.contains("QQ红包") ||
                body.contains("财付通")
            if (!isQqPayNotif) return null
        }

        val isIncome = INCOME_HINTS.any { body.contains(it) }
        val isExpense = EXPENSE_HINTS.any { body.contains(it) }
        if (!isIncome && !isExpense) return null

        // Strip balance mentions like "可用余额5200.00元" or "余额为1234.56元"
        val sanitized = body
            .replace(Regex("""(?:可用余额|当前余额|账户余额|活期余额|剩余额度|可用额度|余额)[:：为]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*[0-9,.]+\s*元?"""), "")
            .replace(Regex("""(?:人民币|RMB|CNY)\s*[+-]?\s*([0-9]{1,7}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)"""), "¥$1")

        val amountCents = ParserUtils.extractAmountCentsFromLine(sanitized)
            ?: ACTION_AMOUNT_REGEX.find(sanitized)?.groupValues?.getOrNull(1)?.let { ParserUtils.parsePlainDecimal(it) }
            ?: return null

        val isRefund = body.contains("退款") || body.contains("原路退回") || body.contains("退货")
        val isInternalTransfer = body.contains("提现") || body.contains("转入余额宝") ||
            body.contains("转入零钱通") || body.contains("信用卡还款") || body.contains("花呗还款")

        val type = when {
            isRefund -> TransactionType.INCOME
            isIncome && !body.contains("扣款") && !body.contains("消费") && !body.contains("支付成功") ->
                TransactionType.INCOME
            isInternalTransfer && !isIncome -> TransactionType.TRANSFER
            else -> TransactionType.EXPENSE
        }

        val extractedMerchant = extractMerchant(body)
        val merchant = extractedMerchant ?: when (channel) {
            PaymentChannel.WECHAT -> if (type == TransactionType.INCOME) "微信收款" else "微信支付"
            PaymentChannel.ALIPAY -> if (type == TransactionType.INCOME) "支付宝收款" else "支付宝"
            PaymentChannel.JD -> if (body.contains("白条")) "京东白条消费" else "京东支付"
            PaymentChannel.MEITUAN -> if (body.contains("月付")) "美团月付消费" else "美团消费"
            PaymentChannel.DOUYIN -> when {
                body.contains("抖省省") -> "抖省省"
                body.contains("月付") -> "抖音月付消费"
                body.contains("合众易宝") || body.contains("抖音支付") -> "抖音支付"
                else -> "抖音消费"
            }
            PaymentChannel.TAOBAO -> "淘宝购物"
            PaymentChannel.PDD -> "拼多多购物"
            PaymentChannel.UNIONPAY -> "云闪付"
            PaymentChannel.BANK -> extractBankLabel(title, body).ifBlank { "银行卡交易" }
            else -> "通知记账"
        }

        val method = extractPaymentMethod(title, body, channel)

        return BillCandidate(
            amountCents = amountCents,
            type = type,
            merchant = merchant,
            channel = channel,
            paymentMethod = method,
            timestamp = nowMs,
            source = CaptureSource.NOTIFICATION,
            rawSummary = body.take(200),
            confidence = if (extractedMerchant != null) 85 else 68
        )
    }

    private fun resolveSmsChannel(title: String, body: String): PaymentChannel? {
        val looksFinancial = BANK_SMS_SENDER_HINTS.any { title.contains(it) || body.contains(it) }
        if (!looksFinancial) return null
        return resolveBankBodyChannel(body)
    }

    private fun resolveBankBodyChannel(body: String): PaymentChannel = when {
        body.contains("京东白条") || body.contains("京东支付") -> PaymentChannel.JD
        body.contains("美团月付") || body.contains("美团支付") -> PaymentChannel.MEITUAN
        body.contains("抖音月付") || body.contains("抖音支付") || body.contains("合众易宝") || body.contains("抖省省") -> PaymentChannel.DOUYIN
        body.contains("云闪付") -> PaymentChannel.UNIONPAY
        else -> PaymentChannel.BANK
    }

    private fun isLikelyBankAppPackage(packageName: String, body: String): Boolean {
        val lower = packageName.lowercase()
        val hasBankPkgHint = lower.contains("bank") || lower.contains("ccb") || lower.contains("icbc") ||
            lower.contains("cmb") || lower.contains("boc") || lower.contains("abc") || lower.contains("psbc") ||
            lower.contains("spdb") || lower.contains("cib") || lower.contains("cebb") || lower.contains("cmbc") ||
            lower.contains("cgb") || lower.contains("unionpay")
        if (!hasBankPkgHint) return false
        return body.contains("尾号") || body.contains("储蓄卡") || body.contains("信用卡") ||
            body.contains("借记卡") || body.contains("快捷支付") || body.contains("动账")
    }

    private fun extractPaymentMethod(title: String, body: String, channel: PaymentChannel): String {
        val bankLabel = extractBankLabel(title, body)
        if (bankLabel.isNotBlank()) return bankLabel

        return when {
            body.contains("京东白条") || (channel == PaymentChannel.JD && body.contains("白条")) -> "京东白条"
            body.contains("美团月付") -> "美团月付"
            body.contains("抖音月付") -> "抖音月付"
            body.contains("先用后付") -> "先用后付"
            body.contains("花呗") -> "花呗"
            body.contains("余额宝") -> "余额宝"
            body.contains("零钱通") -> "零钱通"
            body.contains("零钱") -> "零钱"
            else -> ""
        }
    }

    private fun extractBankLabel(title: String, body: String): String {
        val bankName = BANK_NAME_TAIL_REGEX.find(body)?.groupValues?.getOrNull(1)
            ?: BANK_NAME_TAIL_REGEX.find(title)?.groupValues?.getOrNull(1)
            ?: ""
        val cardType = when {
            body.contains("信用卡") || body.contains("贷记卡") -> "信用卡"
            body.contains("储蓄卡") || body.contains("借记卡") -> "储蓄卡"
            else -> ""
        }
        val tail = CARD_TAIL_REGEX.find(body)?.groupValues?.getOrNull(1)
        if (bankName.isBlank() && tail == null) return ""
        return buildString {
            append(bankName.ifBlank { "银行卡" })
            append(cardType)
            if (tail != null) append("($tail)")
        }
    }

    private fun extractMerchant(body: String): String? {
        for (pattern in MERCHANT_PATTERNS) {
            val match = pattern.find(body)?.groupValues?.getOrNull(1)?.trim()
            if (!match.isNullOrBlank() && match.length >= 2) {
                return match.trimEnd('(', '（', '[')
            }
        }
        return null
    }
}
