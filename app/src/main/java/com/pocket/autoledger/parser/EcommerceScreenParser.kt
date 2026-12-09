package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType

/**
 * Semantic screen parser for in-app direct payments inside Chinese super-apps:
 * - 京东 / 京东金融 (京东支付、京东白条、小金库、银行卡快捷支付)
 * - 淘宝 / 天猫 (先用后付、淘宝快捷银行卡、花呗内嵌支付)
 * - 美团 / 美团外卖 (美团月付、美团极速支付、银行卡快捷支付)
 * - 抖音 / 抖音极速版 (抖音月付、抖音支付、银行卡快捷支付)
 * - 拼多多 (多多支付、先用后付、银行卡快捷支付)
 * - 云闪付 (银行卡扫码/快捷支付)
 */
object EcommerceScreenParser {

    val SUPPORTED_PACKAGES: Map<String, PaymentChannel> = mapOf(
        "com.jingdong.app.mall" to PaymentChannel.JD,
        "com.jd.jrapp" to PaymentChannel.JD,
        "com.taobao.taobao" to PaymentChannel.TAOBAO,
        "com.tmall.wireless" to PaymentChannel.TAOBAO,
        "com.sankuai.meituan" to PaymentChannel.MEITUAN,
        "com.sankuai.meituan.takeoutnew" to PaymentChannel.MEITUAN,
        "com.ss.android.ugc.aweme" to PaymentChannel.DOUYIN,
        "com.ss.android.ugc.aweme.lite" to PaymentChannel.DOUYIN,
        "com.ss.android.ugc.lifeservices" to PaymentChannel.DOUYIN, // 抖省省 (抖音生活服务团购)
        "com.lucky.luckyclient" to PaymentChannel.OTHER,           // 瑞幸咖啡 (内嵌抖音支付/月付等)
        "com.xunmeng.pinduoduo" to PaymentChannel.PDD,
        "com.unionpay" to PaymentChannel.UNIONPAY,
        "cn.gov.pbc.dcep" to PaymentChannel.BANK,
        "com.xingin.xhs" to PaymentChannel.OTHER,
        "com.wudaokou.hippo" to PaymentChannel.OTHER,
        "cn.samsclub.app" to PaymentChannel.OTHER,
        "me.ele" to PaymentChannel.OTHER,
        "com.sdu.didi.psnger" to PaymentChannel.OTHER,
        "com.autonavi.minimap" to PaymentChannel.OTHER,
        "ctrip.android.view" to PaymentChannel.OTHER,
        "com.MobileTicket" to PaymentChannel.OTHER
    )

    // Cut off node list before product recommendation feeds & post-payment promo cards
    // so ad/group-buy prices (e.g. Meituan "¥89 7折 半年售1.4万+") never pollute extraction
    private val FEED_CUTOFF_MARKERS = listOf(
        "猜你喜欢", "为你推荐", "你可能还喜欢", "热卖推荐", "看了又看",
        "附近好店", "逛一逛", "精选推荐", "好物推荐", "大家都在买",
        "查看权益", "成长值", "福利红包", "外卖福利", "半年售", "月售",
        "回头客", "人气榜", "热卖榜", "点评收录",
        "查额享优惠", "无门槛券", "免费领"
    )

    // Action buttons that terminate the order-summary header (paid amount always appears ABOVE these)
    private val HEADER_END_BUTTONS = setOf(
        "订单详情", "查看订单", "返回首页", "返回商家", "返回商户", "继续逛逛", "再买一单", "再来一单",
        "去使用", "查看券码", "查看团购券"
    )

    // Signals that a nearby price belongs to a group-buy/takeout/feed ad card rather than the user's paid order
    private val AD_PRICE_CONTEXT_MARKERS = listOf(
        "月售", "半年售", "已售", "热销", "团购价", "团购优惠", "闪购", "回头客",
        "人气榜", "热卖榜", "点评收录", "起送", "福利红包", "领券", "免费领", "立即领", "去领取", "km"
    )

    private val SUCCESS_TRIGGERS = listOf(
        "支付成功", "付款成功", "订单支付成功", "扣款成功",
        "支付完成", "付款完成", "支付已完成", "已支付", "已扣款", "交易成功"
    )

    private val NON_PAYMENT_PAGE_GUARDS = listOf(
        "确认订单", "提交订单", "立即支付", "去结算", "确认付款", "输入支付密码", "指纹支付",
        "待付款", "待支付", "去支付", "未支付成功", "支付未成功", "支付失败", "重新支付",
        "立即购买", "立即抢购", "加入购物车",
        "订单已取消", "退款中", "退款进度", "查看退款进度", "全部订单", "直播间", "支付帮助"
    )

    private val EXPLICIT_PAID_HINTS = listOf(
        "实付款", "实际支付", "实际扣款", "实付", "合计实付"
    )

    private val SECONDARY_AMOUNT_HINTS = listOf(
        "已支付", "支付金额", "付款金额", "消费金额", "订单金额"
    )

    private val AD_DISCOUNT_RATIO_REGEX = Regex("""[0-9](?:\.[0-9])?\s*折""")

    private val BANK_CARD_REGEX = Regex(
        """(?:[\u4e00-\u9fa5]{2,8}银行|(?:工行|农行|中行|建行|交行|招行|邮储|广发|浦发|兴业|中信|光大|民生|华夏|平安|银联)|银行卡)(?:储蓄卡|信用卡|借记卡|贷记卡)?(?:\s*[（(][0-9]{4}[)）]|\s*尾号[0-9]{4})?"""
    )

    private val CREDIT_METHODS = listOf(
        "京东白条", "白条", "京东小金库", "小金库", "京东支付",
        "美团月付", "美团极速支付", "美团支付",
        "抖音月付", "抖音支付", "放心借",
        "多多支付", "先用后付", "花呗", "余额宝", "云闪付"
    )

    private val NOISE_EXACT = setOf(
        "完成", "返回", "返回首页", "查看订单", "订单详情", "继续逛逛", "再买一单",
        "再来一单", "去使用", "查看券码", "查看团购券",
        "支付成功", "付款成功", "订单支付成功", "下单成功", "拼单成功",
        "购买成功", "团购成功", "购券成功", "抢购成功", "扣款成功", "支付完成", "付款完成",
        "支付方式", "付款方式", "收款方", "实付", "实付款", "订单金额", "分享给好友",
        "去评价", "申请发票", "联系客服", "¥", "￥"
    )

    private val NOISE_CONTAINS = listOf(
        "优惠", "立减", "返现", "京豆", "积分", "红包", "券", "抽奖", "免息", "分期",
        "开通", "升级", "广告", "立即", "查看", "返回", "订单号", "配送", "预计",
        "收货人", "地址", "送达", "好评", "客服", "售后", "满减", "抵扣", "202"
    )

    fun isSupportedPackage(packageName: String): Boolean =
        SUPPORTED_PACKAGES.containsKey(packageName) || packageName in DynamicRuleEngine.allScreenRulePackages()

    fun resolveChannelForPackage(packageName: String): PaymentChannel? =
        DynamicRuleEngine.extraEcommercePackages()[packageName] ?: SUPPORTED_PACKAGES[packageName]

    fun parse(
        packageName: String,
        rawTexts: List<String>,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val channel = resolveChannelForPackage(packageName) ?: return null
        val cleaned = ParserUtils.cleanTexts(rawTexts)
        if (cleaned.size < 2) return null

        // Truncate right before "猜你喜欢 / 为你推荐" recommendation feeds (avoid matching labeled shop values like "店铺：附近好店便利店")
        val cutoffIndex = cleaned.indexOfFirst { line ->
            val isLabeledShop = line.startsWith("店铺：") || line.startsWith("店铺:") ||
                line.startsWith("商家：") || line.startsWith("商家:") ||
                line.startsWith("收款方：") || line.startsWith("收款方:")
            !isLabeledShop && FEED_CUTOFF_MARKERS.any { marker -> line == marker || (line.contains(marker) && line.length <= marker.length + 6) }
        }
        if (cutoffIndex == 0) return null
        val headerLines = if (cutoffIndex > 0) cleaned.subList(0, cutoffIndex) else cleaned.take(36)
        if (CaptureEvidence.negativeScreen(headerLines)) return null

        // Reject checkout, pending-payment, cancelled, refunding, order-list, and live-stream pages
        if (headerLines.any { line ->
                NON_PAYMENT_PAGE_GUARDS.any { guard ->
                    line == guard || line.startsWith("$guard ") || line.startsWith("${guard}¥") || line.startsWith("${guard}￥")
                }
            }
        ) {
            return null
        }

        // Ensure we are on a completed payment result screen (standalone status line or split ["支付","成功"], never help/instruction sentences!)
        val hasSplitPaySuccess = (0 until headerLines.size - 1).any { i ->
            (headerLines[i] == "支付" || headerLines[i] == "付款") && headerLines[i + 1] == "成功"
        }
        val hasDirectTrigger = headerLines.any { line ->
            SUCCESS_TRIGGERS.any { trigger ->
                line == trigger || (
                    line.contains(trigger) &&
                        line.length <= trigger.length + 6 &&
                        !line.contains("？") && !line.contains("?") &&
                        !line.contains("如何") && !line.contains("指南") &&
                        !line.contains("教程") && !line.contains("后")
                    )
            }
        }
        val orderResult = headerLines.any {
            it in setOf("下单成功", "先用后付下单成功", "先用后付成功", "已先用后付",
                "购买成功", "拼单成功", "团购成功", "购券成功", "抢购成功")
        }
        val hasPaidOrderPlaced = orderResult &&
            extractLabeledAmount(headerLines, EXPLICIT_PAID_HINTS) != null
        if (!hasDirectTrigger && !hasSplitPaySuccess && !hasPaidOrderPlaced) return null
        val hasOtherSideReceived = headerLines.any { it.contains("对方已收款") || it.contains("商家已收款") }
        val incoming = !hasOtherSideReceived && headerLines.any { it.contains("交易成功") } && headerLines.any { line ->
            listOf("我已收款", "收款成功", "收款金额", "转入", "已到账", "入账").any { line.contains(it) }
        }

        val amountCents = (if (incoming) {
            extractLabeledAmount(headerLines, listOf("收款金额", "转入金额", "入账金额", "到账金额"))
                ?: extractPaidAmount(headerLines)
        } else extractPaidAmount(headerLines)) ?: return null
        val paymentMethod = extractPaymentMethod(headerLines, channel)
        val effectiveChannel = resolveEffectiveChannel(channel, headerLines, paymentMethod)
        val merchant = extractMerchant(headerLines, effectiveChannel, paymentMethod)

        return BillCandidate(
            amountCents = amountCents,
            type = if (incoming) TransactionType.INCOME else TransactionType.EXPENSE,
            merchant = merchant,
            channel = effectiveChannel,
            paymentMethod = paymentMethod,
            timestamp = nowMs,
            source = CaptureSource.ACCESSIBILITY,
            rawSummary = headerLines.take(10).joinToString(" | "),
            confidence = if (paymentMethod.isNotBlank()) 90 else 80
        )
    }

    private fun resolveEffectiveChannel(
        baseChannel: PaymentChannel,
        lines: List<String>,
        paymentMethod: String
    ): PaymentChannel {
        if (baseChannel != PaymentChannel.OTHER) return baseChannel
        // Prioritize the explicitly resolved paymentMethod FIRST so bottom promo banners (e.g. "花呗分期可用" / "开通抖音支付享好礼") never override it!
        val methodChannel = when {
            paymentMethod.contains("抖音月付") || paymentMethod.contains("抖音支付") -> PaymentChannel.DOUYIN
            paymentMethod.contains("微信") -> PaymentChannel.WECHAT
            paymentMethod.contains("支付宝") || paymentMethod.contains("花呗") || paymentMethod.contains("余额宝") -> PaymentChannel.ALIPAY
            paymentMethod.contains("云闪付") -> PaymentChannel.UNIONPAY
            else -> null
        }
        if (methodChannel != null) return methodChannel

        val joined = lines.joinToString(" ")
        return when {
            joined.contains("抖音月付") || joined.contains("抖音支付") -> PaymentChannel.DOUYIN
            joined.contains("支付宝") || joined.contains("花呗") -> PaymentChannel.ALIPAY
            joined.contains("微信支付") -> PaymentChannel.WECHAT
            joined.contains("云闪付") -> PaymentChannel.UNIONPAY
            else -> baseChannel
        }
    }

    private fun extractPaidAmount(lines: List<String>): Long? {
        // 1. Always prioritize explicit paid-amount labels ("实付"/"实付款"/"实际支付") across the full pre-feed header
        //    even if an accessibility traversal placed action buttons ("查看订单") ahead of the summary!
        extractLabeledAmount(lines, EXPLICIT_PAID_HINTS)?.let { return it }

        // 2. For secondary labels ("订单金额"/"付款金额") & unlabeled fallback, restrict strictly BEFORE action buttons
        //    so ad cards below "订单详情" / "查看订单" can never leak in.
        val buttonEndIdx = lines.indexOfFirst { it in HEADER_END_BUTTONS }
        val amountScope = if (buttonEndIdx > 0) lines.subList(0, buttonEndIdx) else lines

        extractLabeledAmount(amountScope, SECONDARY_AMOUNT_HINTS)?.let { return it }

        // Filter out any ad/promo listing price lines (e.g. "领22元福利红包", "¥89 7折 半年售1.4万+")
        val safeScope = amountScope.filterIndexed { idx, line ->
            !isAdOrPromoPriceContext(amountScope, idx, line)
        }
        if (safeScope.isEmpty()) return null

        // 3. Fallback to primary non-discount currency amount in header section
        return ParserUtils.extractPrimaryAmountCents(safeScope)?.first
    }

    private fun extractLabeledAmount(lines: List<String>, hints: List<String>): Long? {
        for (i in lines.indices) {
            val line = lines[i]
            if (line.startsWith("原支付")) continue
            val matchedHint = hints.firstOrNull { line.contains(it) } ?: continue
            // Handle mixed line like "实付¥28.00，已立减¥2.00" WITHOUT cutting thousands-separator commas like "实付¥3,299.00"!
            val segment = line.substringAfter(matchedHint)
                .substringBefore("，")
                .substringBefore("已立减")
                .substringBefore("已优惠")
                .replace(Regex(",(?!\\d{3}(?:\\D|$))"), " ")
                .trim()
            if (segment.isNotEmpty() && !ParserUtils.isDiscountLine(segment)) {
                ParserUtils.extractAmountCentsFromLine(segment)?.let { return it }
                val bareNum = segment.trimStart(':', '：', ' ').substringBefore(' ')
                if (bareNum.matches(Regex("""(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\.[0-9]{1,2})?""")) &&
                    bareNum.substringBefore('.').count { it.isDigit() } <= 12) {
                    ParserUtils.parsePlainDecimal(bareNum)?.let { return it }
                }
            }
            if (i + 1 < lines.size) {
                ParserUtils.extractAmountAt(lines, i + 1)?.let { return it.first }
            }
        }
        return null
    }

    private fun isAdOrPromoPriceContext(lines: List<String>, index: Int, line: String): Boolean {
        if (EXPLICIT_PAID_HINTS.any { line.contains(it) }) return false
        if (AD_PRICE_CONTEXT_MARKERS.any { line.contains(it, ignoreCase = true) } || AD_DISCOUNT_RATIO_REGEX.containsMatchIn(line)) return true
        val next = lines.getOrNull(index + 1).orEmpty()
        if (AD_DISCOUNT_RATIO_REGEX.containsMatchIn(next) || next.contains("月售") || next.contains("半年售") || next.contains("已售")) {
            return true
        }
        return false
    }

    private fun extractPaymentMethod(lines: List<String>, channel: PaymentChannel): String {
        // 1. Check explicitly labeled "支付方式 / 付款方式" FIRST so bottom bank promo banners never override it!
        for (i in lines.indices) {
            val line = lines[i]
            if (line == "支付方式" || line == "付款方式") {
                val next = lines.getOrNull(i + 1).orEmpty()
                if (next.length in 2..26 && !NOISE_EXACT.contains(next)) return next
            } else if (line.startsWith("支付方式：") || line.startsWith("支付方式:") ||
                line.startsWith("付款方式：") || line.startsWith("付款方式:")
            ) {
                val v = line.substringAfter('：').substringAfter(':').trim()
                if (v.length in 2..26) return v
            }
        }
        // 2. Next check exact bank card match (e.g. 招商银行储蓄卡(1234))
        for (line in lines) {
            BANK_CARD_REGEX.find(line)?.value?.let { return it }
        }
        // 3. Next check known built-in credit/wallet methods (白条/月付/先用后付)
        for (line in lines) {
            CREDIT_METHODS.firstOrNull { line.contains(it) }?.let { return it }
        }
        return when (channel) {
            PaymentChannel.JD -> "京东快捷支付"
            PaymentChannel.TAOBAO -> "淘宝快捷支付"
            PaymentChannel.MEITUAN -> "美团快捷支付"
            PaymentChannel.DOUYIN -> "抖音快捷支付"
            PaymentChannel.PDD -> "多多支付"
            PaymentChannel.UNIONPAY -> "云闪付"
            else -> ""
        }
    }

    private fun extractMerchant(
        lines: List<String>,
        channel: PaymentChannel,
        paymentMethod: String
    ): String {
        val labeledKeys = listOf("收款方", "商家", "商户", "店铺", "门店", "商品")
        for (i in lines.indices) {
            val line = lines[i]
            for (k in labeledKeys) {
                if (line == k || line == "$k:" || line == "$k：") {
                    val next = lines.getOrNull(i + 1).orEmpty()
                    if (isPlausibleMerchant(next, paymentMethod)) return next
                } else if (line.startsWith("$k:") || line.startsWith("$k：")) {
                    val v = line.substringAfter(':').substringAfter('：').trim()
                    if (isPlausibleMerchant(v, paymentMethod)) return v
                }
            }
        }

        // Look for store/shop-looking name in header lines
        val shopLike = lines.firstOrNull { line ->
            isPlausibleMerchant(line, paymentMethod) &&
                (line.contains("店") || line.contains("自营") || line.contains("旗舰") ||
                    line.contains("餐厅") || line.contains("超市") || line.contains("外卖") ||
                    line.contains("咖啡") || line.contains("茶"))
        }
        if (shopLike != null) return shopLike

        return when (channel) {
            PaymentChannel.JD -> "京东购物"
            PaymentChannel.TAOBAO -> "淘宝购物"
            PaymentChannel.MEITUAN -> "美团消费"
            PaymentChannel.DOUYIN -> "抖音消费"
            PaymentChannel.PDD -> "拼多多购物"
            PaymentChannel.UNIONPAY -> "云闪付消费"
            else -> channel.label
        }
    }

    private fun isPlausibleMerchant(text: String, paymentMethod: String): Boolean {
        val t = text.trim()
        if (t.length < 2 || t.length > 36) return false
        if (NOISE_EXACT.contains(t)) return false
        if (t == paymentMethod || CREDIT_METHODS.any { t == it }) return false
        if (BANK_CARD_REGEX.matches(t)) return false
        if (ParserUtils.extractAmountCentsFromLine(t) != null) return false
        if (NOISE_CONTAINS.any { t.contains(it) }) return false
        if (t.all { it.isDigit() || it == '.' || it == '-' || it == ':' || it == ' ' }) return false
        return true
    }
}
