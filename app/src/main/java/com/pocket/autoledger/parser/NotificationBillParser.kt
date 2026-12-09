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
        "验证码", "校验码", "动态码", "动态密码", "修改密码", "重置密码", "密码错误", "请输入密码", "请输入支付密码",
        "登录提醒", "异地登录", "登录成功", "账号登录",
        "领优惠券", "优惠券到期", "发放优惠券", "免费领", "周末活动", "本周活动", "参加活动", "活动邀请", "活动通知",
        "签到", "提醒还款", "还款提醒", "账单已出", "最低还款", "提升额度", "临时额度", "额度调整", "抽奖", "邀请",
        "直播", "待支付", "待付款", "支付失败", "扣款失败", "转账失败", "交易失败", "消费失败", "付款失败", "余额不足", "取消订单",
        "退款失败", "申请退款", "退款申请", "退款中", "退款处理中", "预计退回",
        "预授权", "冻结", "解冻", "子钱包开通", "单笔限额",
        "明日将", "将于明日", "将于次日", "预计扣款", "即将扣款", "自动续费提醒",
        "配送中", "已取餐", "正在配送", "预计送达", "已送达", "已发货", "派送中", "已签收", "取件码"
    )

    private val PROMO_CONDITIONAL_REGEX = Regex(
        """(?:单笔|累计)?(?:消费|支付|满)\s*[0-9,.]+\s*元?\s*(?:即可|即享|返|减|立减|享|赠)"""
    )

    private val WECHAT_EXACT_OFFICIAL_TITLES = setOf(
        "微信支付", "微信收款", "微信收款助手", "服务通知"
    )

    private val INTERNAL_TRANSFER_HINTS = listOf(
        "提现", "转入余额宝", "转入零钱通", "信用卡还款", "花呗还款", "借呗还款", "余额宝转入"
    )

    private val ACTUAL_PAID_REGEX = CaptureEvidence.actual

    private val MERCHANT_PATTERNS = listOf(
        Regex("""(?:收款方|商户|商家|消费商户|对方)[:：\s]*([^\s,，。；;]{2,28})"""),
        Regex("""(?:在|于)([^\s,，。；;]{2,24}?)(?:消费|付款|支付|扣款|快捷支付)"""),
        Regex("""向([^\s,，。；;]{2,24}?)(?:付款|支付|转账)""")
    )

    private val BANK_NAME_TAIL_REGEX = Regex("""([\u4e00-\u9fa5]{2,6}银行)""")
    private val CARD_TAIL_REGEX = Regex("""(?:尾号|卡号后四位|末四位)[^0-9]{0,2}([0-9]{4})""")
    private val ACTION_AMOUNT_REGEX = Regex(
        """(?:支出|消费|扣款|扣除|支付|付款|快捷支付|网上支付|交易金额|金额|入账|收入|退款)[:：为]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*([0-9]{1,12}(?:,[0-9]{3})*\.[0-9]{1,2})(?![0-9.,]|\s*[万亿])""",
        RegexOption.IGNORE_CASE
    )

    fun isExplicitlyRejected(title: String, text: String, bigText: String = ""): Boolean {
        val body = listOf(title, text, bigText).joinToString("\n")
        // “消费撤销入账”是有资金证据的冲正，不是未完成的支付。
        val vetoText = body.replace("消费撤销入账", "")
        val hasExplicitPaid = CaptureEvidence.actual.containsMatchIn(body) && !CaptureEvidence.invalidPaid(body)
        return IGNORE_HINTS.any { body.contains(it) } || vetoText.contains("撤销") ||
            body.contains("失败") || CaptureEvidence.negativeScreen(listOf(body)) ||
            CaptureEvidence.invalidPaid(body) || (!hasExplicitPaid && PROMO_CONDITIONAL_REGEX.containsMatchIn(body))
    }

    fun isKnownBankOrSmsPackage(packageName: String): Boolean =
        packageName == "com.unionpay" ||
            packageName in SUPPORTED_BANK_PACKAGES ||
            packageName in DynamicRuleEngine.extraBankPackages() ||
            packageName in SMS_PACKAGES ||
            packageName in DynamicRuleEngine.extraSmsPackages()

    fun parse(
        packageName: String,
        title: String,
        text: String,
        bigText: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        if (isExplicitlyRejected(title, text, bigText)) return null
        val candidates = listOf(bigText.trim(), text.trim()).filter { it.isNotEmpty() }.distinct()
        for (body in candidates) {
            parseSingle(packageName, title, body, nowMs)?.let { return it }
        }
        return null
    }

    private fun parseSingle(
        packageName: String,
        title: String,
        primaryText: String,
        nowMs: Long
    ): BillCandidate? {
        val body = listOf(title, primaryText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (body.length < 4) return null

        // Strictly reject OTPs, promo thresholds, pre-auth/freeze, failed payments, pending refunds, and bill statements
        val hasExplicitPaid = CaptureEvidence.actual.containsMatchIn(body) && !CaptureEvidence.invalidPaid(body)
        if (IGNORE_HINTS.any { body.contains(it) } || (!hasExplicitPaid && PROMO_CONDITIONAL_REGEX.containsMatchIn(body))) {
            return null
        }

        val isSms = packageName in SMS_PACKAGES || packageName in DynamicRuleEngine.extraSmsPackages()
        var channel = when {
            packageName == WeChatScreenParser.PACKAGE_NAME -> PaymentChannel.WECHAT
            packageName == AlipayScreenParser.PACKAGE_NAME -> PaymentChannel.ALIPAY
            QQScreenParser.isSupportedPackage(packageName) -> PaymentChannel.QQ
            packageName in EcommerceScreenParser.SUPPORTED_PACKAGES ->
                EcommerceScreenParser.resolveChannelForPackage(packageName) ?: PaymentChannel.OTHER
            packageName == "com.unionpay" -> PaymentChannel.UNIONPAY
            packageName in SUPPORTED_BANK_PACKAGES ||
                packageName in DynamicRuleEngine.extraBankPackages() ||
                isLikelyBankAppPackage(packageName, body) -> PaymentChannel.BANK
            isSms -> resolveSmsChannel(title, body) ?: return null
            else -> return null
        }

        // For WeChat, accept ONLY exact official WeChat Pay/Collection titles OR official Bank Account titles (never group/friend chats!)
        if (channel == PaymentChannel.WECHAT && !isSms) {
            val cleanTitle = title.trim()
            if (cleanTitle.isEmpty() || cleanTitle.contains("群") || cleanTitle.contains("拼单")) return null
            val isWechatPayNotif = cleanTitle in WECHAT_EXACT_OFFICIAL_TITLES
            val isWechatBankOfficialAlert = !isWechatPayNotif &&
                WECHAT_BANK_OFFICIAL_TITLE_HINTS.any { cleanTitle.contains(it) } &&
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

        // For QQ, only accept QQ Wallet / Tenpay payment notifications, never normal friend/group chats
        if (channel == PaymentChannel.QQ && !isSms) {
            val cleanTitle = title.trim()
            if (cleanTitle.contains("群") || cleanTitle.contains("拼单")) return null
            val isQqPayNotif = cleanTitle == "QQ钱包" ||
                cleanTitle == "财付通" ||
                cleanTitle.contains("QQ钱包") ||
                cleanTitle.contains("财付通")
            if (!isQqPayNotif) return null
        }

        if (packageName == "cn.gov.pbc.dcep" && !CaptureEvidence.refundNotice(body) &&
            listOf("支付成功", "付款成功", "已扣款", "已支付", "消费成功").none { body.contains(it) } &&
            !Regex("""已向.{1,24}(?:支付|付款)""").containsMatchIn(body)
        ) return null
        val bodyForDirection = body.replace("收款方", "")
        val isIncome = INCOME_HINTS.any { bodyForDirection.contains(it) }
        val isExpense = EXPENSE_HINTS.any { body.contains(it) }
        val isInternalTransfer = INTERNAL_TRANSFER_HINTS.any { body.contains(it) } &&
            (body.contains("成功") || body.contains("到账") || body.contains("入账") || body.contains("完成") || body.contains("转入") || isExpense)
        val isRefund = CaptureEvidence.refundNotice(body)
        val isBankTransferIn = body.contains("转账存入") || body.contains("转入存入")
        if (!isIncome && !isExpense && !isInternalTransfer && !isRefund && !isBankTransferIn) return null
        val type = when {
            isRefund || isBankTransferIn -> TransactionType.INCOME
            isInternalTransfer -> TransactionType.TRANSFER
            isIncome && listOf("扣款", "消费", "支付成功", "付款成功").none { body.contains(it) } ->
                TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }

        // Strip balance mentions like "可用余额为：人民币5200.00元" or "余额为1234.56元"
        val sanitized = body
            .replace(Regex("""(?:可用余额|当前余额|账户余额|活期余额|剩余额度|可用额度|余额)(?:\s*为)?\s*[:：]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*[0-9,.]+\s*元?"""), "")
            .replace(Regex("""(?:人民币|RMB|CNY)\s*[+-]?\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.,]|\s*[万亿])"""), "¥$1")
        val amountCents = if (isRefund) {
            CaptureEvidence.refund(sanitized) ?: return null
        } else {
            val directed = when (type) {
                TransactionType.INCOME -> CaptureEvidence.income(sanitized)
                TransactionType.TRANSFER -> CaptureEvidence.transfer(sanitized)
                else -> ACTUAL_PAID_REGEX.find(sanitized)?.groupValues?.get(1)
                    ?.let { ParserUtils.parsePlainDecimal(it) }
            }
            directed ?: ParserUtils.extractAmountCentsFromLine(sanitized)
                ?: ACTION_AMOUNT_REGEX.find(sanitized)?.groupValues?.get(1)?.let { ParserUtils.parsePlainDecimal(it) }
                ?: return null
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
