package com.pocket.autoledger.parser

import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillParserAndDedupTest {

    @Test
    fun wechatPaymentSuccess_splitCurrencyNodeAndDiscountNoise() {
        val nodes = listOf(
            "支付成功",
            "瑞幸咖啡(软件园店)",
            "¥",
            "18.50",
            "已优惠¥3.00",
            "支付方式",
            "零钱",
            "微信支付有优惠",
            "完成"
        )
        val result = WeChatScreenParser.parse(nodes)
        assertNotNull(result)
        assertEquals(1850L, result!!.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
        assertEquals("瑞幸咖啡(软件园店)", result.merchant)
        assertEquals("零钱", result.paymentMethod)
        assertEquals(PaymentChannel.WECHAT, result.channel)
    }

    @Test
    fun wechatChatBubbleSayingPaySuccess_shouldNotTrigger() {
        val nodes = listOf(
            "张三",
            "刚才支付成功了吗？",
            "支付成功",
            "发送"
        )
        assertNull(WeChatScreenParser.parse(nodes))
    }

    @Test
    fun wechatRedPacketIncome_parsedCorrectly() {
        val nodes = listOf(
            "小王的红包",
            "恭喜发财，大吉大利",
            "¥8.88",
            "已存入零钱，可直接消费"
        )
        val result = WeChatScreenParser.parse(nodes)
        assertNotNull(result)
        assertEquals(888L, result!!.amountCents)
        assertEquals(TransactionType.INCOME, result.type)
        assertEquals("小王的红包", result.merchant)
    }

    @Test
    fun wechatBillDetail_respectsOptInFlag() {
        val nodes = listOf(
            "账单详情",
            "老乡鸡(高新店)",
            "-32.00",
            "当前状态",
            "支付成功",
            "商户全称",
            "安徽老乡鸡餐饮有限公司",
            "支付方式",
            "招商银行信用卡(8899)",
            "交易单号",
            "420000123456"
        )
        assertNull(WeChatScreenParser.parse(nodes, allowBillDetail = false))
        val parsed = WeChatScreenParser.parse(nodes, allowBillDetail = true)
        assertNotNull(parsed)
        assertEquals(3200L, parsed!!.amountCents)
        assertEquals("安徽老乡鸡餐饮有限公司", parsed.merchant)
        assertEquals("招商银行信用卡(8899)", parsed.paymentMethod)
    }

    @Test
    fun alipayPaymentSuccess_extractsAmountMerchantAndHuabei() {
        val nodes = listOf(
            "完成",
            "付款成功",
            "¥45.80",
            "盒马鲜生",
            "付款方式",
            "花呗",
            "本次获得蚂蚁积分 45 分",
            "查看账单"
        )
        val result = AlipayScreenParser.parse(nodes)
        assertNotNull(result)
        assertEquals(4580L, result!!.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
        assertEquals("盒马鲜生", result.merchant)
        assertEquals("花呗", result.paymentMethod)
        assertEquals(PaymentChannel.ALIPAY, result.channel)
    }

    @Test
    fun alipayPersonalQrTransferPayment_countsAsExpenseAndCleansYuebaoMethod() {
        val nodes = listOf(
            "完成",
            "转账成功",
            "巷口甜品铺(示例商户)",
            "¥0.01",
            "付款方式",
            "余额宝(转出资金付款)"
        )
        val result = AlipayScreenParser.parse(nodes)
        assertNotNull(result)
        assertEquals(1L, result!!.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
        assertEquals("巷口甜品铺(示例商户)", result.merchant)
        assertEquals("余额宝", result.paymentMethod)
    }

    @Test
    fun jdBaitiaoPaymentSuccess_cutsOffRecommendationFeedPrices() {
        val nodes = listOf(
            "订单支付成功",
            "实付",
            "¥129.00",
            "支付方式：京东白条",
            "京东自营超市",
            "查看订单",
            "返回首页",
            "猜你喜欢",
            "苹果 AirPods 4",
            "¥999.00",
            "机械键盘",
            "¥299.00"
        )
        val result = EcommerceScreenParser.parse("com.jingdong.app.mall", nodes)
        assertNotNull(result)
        assertEquals(12900L, result!!.amountCents)
        assertEquals(PaymentChannel.JD, result.channel)
        assertEquals("京东白条", result.paymentMethod)
        assertEquals("京东自营超市", result.merchant)
    }

    @Test
    fun meituanYuefuAndDouyinYuefu_parsedCorrectly() {
        val meituanNodes = listOf(
            "支付成功",
            "¥26.50",
            "袁记云饺(高新店)",
            "支付方式",
            "美团月付",
            "查看订单",
            "附近好店",
            "¥88.00"
        )
        val mt = EcommerceScreenParser.parse("com.sankuai.meituan", meituanNodes)
        assertNotNull(mt)
        assertEquals(2650L, mt!!.amountCents)
        assertEquals(PaymentChannel.MEITUAN, mt.channel)
        assertEquals("美团月付", mt.paymentMethod)
        assertEquals("袁记云饺(高新店)", mt.merchant)

        val douyinNodes = listOf(
            "付款成功",
            "¥59.90",
            "抖音精选旗舰店",
            "抖音月付",
            "为你推荐",
            "¥199.00"
        )
        val dy = EcommerceScreenParser.parse("com.ss.android.ugc.aweme", douyinNodes)
        assertNotNull(dy)
        assertEquals(5990L, dy!!.amountCents)
        assertEquals(PaymentChannel.DOUYIN, dy.channel)
        assertEquals("抖音月付", dy.paymentMethod)
        assertEquals("抖音精选旗舰店", dy.merchant)
    }

    @Test
    fun ecommerceCheckoutScreen_mustNotTriggerBeforePayment() {
        val checkoutNodes = listOf(
            "确认订单",
            "京东自营超市",
            "实付款",
            "¥129.00",
            "支付成功", // e.g. promo banner mentioning text
            "提交订单"
        )
        assertNull(EcommerceScreenParser.parse("com.jingdong.app.mall", checkoutNodes))
    }

    @Test
    fun notificationWechatAutoDebit_parsedAndIgnoresChat() {
        val autoDebit = NotificationBillParser.parse(
            packageName = WeChatScreenParser.PACKAGE_NAME,
            title = "微信支付",
            text = "自动扣费成功，扣款金额19.90元，商户：美团单车"
        )
        assertNotNull(autoDebit)
        assertEquals(1990L, autoDebit!!.amountCents)
        assertEquals(TransactionType.EXPENSE, autoDebit.type)
        assertEquals("美团单车", autoDebit.merchant)

        val normalChat = NotificationBillParser.parse(
            packageName = WeChatScreenParser.PACKAGE_NAME,
            title = "李四",
            text = "我刚才支付了50元"
        )
        assertNull(normalChat)
    }

    @Test
    fun notificationXiaomiSmsBankDebit_parsedAndExtractsCardTail() {
        val sms = NotificationBillParser.parse(
            packageName = "com.android.mms",
            title = "95555",
            text = "【招商银行】您尾号1234的储蓄卡在京东支付快捷支付人民币129.00元，可用余额5200.00元。"
        )
        assertNotNull(sms)
        assertEquals(12900L, sms!!.amountCents)
        assertEquals(PaymentChannel.JD, sms.channel)
        assertEquals("招商银行储蓄卡(1234)", sms.paymentMethod)

        val bankOnlySms = NotificationBillParser.parse(
            packageName = "com.android.mms",
            title = "95533",
            text = "【中国建设银行】您尾号5678的信用卡消费RMB 68.50元，可用额度30000.00元。"
        )
        assertNotNull(bankOnlySms)
        assertEquals(6850L, bankOnlySms!!.amountCents)
        assertEquals(PaymentChannel.BANK, bankOnlySms.channel)
        assertEquals("中国建设银行信用卡(5678)", bankOnlySms.paymentMethod)

        val otpSms = NotificationBillParser.parse(
            packageName = "com.android.mms",
            title = "95555",
            text = "【招商银行】您的快捷支付验证码123456，金额129.00元，请勿泄露。"
        )
        assertNull(otpSms)
    }

    @Test
    fun deduplicator_mergesCrossChannelJdAndBankSmsIntoSingleBill() = runTest {
        val dedup = BillDeduplicator(windowMs = 15_000L)
        val now = 1_700_000_000_000L

        val fromJdScreen = BillCandidate(
            amountCents = 12900L,
            type = TransactionType.EXPENSE,
            merchant = "京东自营超市",
            channel = PaymentChannel.JD,
            paymentMethod = "京东快捷支付",
            timestamp = now,
            source = CaptureSource.ACCESSIBILITY
        )
        val d1 = dedup.evaluate(fromJdScreen, findDbRecent = { _, _ -> null })
        assertTrue(d1 is DedupDecision.AcceptNew)
        dedup.markSaved(fromJdScreen.fingerprint, 88L)

        // 2s later Bank SMS arrives with exact card tail number
        val fromBankSms = BillCandidate(
            amountCents = 12900L,
            type = TransactionType.EXPENSE,
            merchant = "京东支付",
            channel = PaymentChannel.BANK,
            paymentMethod = "招商银行储蓄卡(1234)",
            timestamp = now + 2000L,
            source = CaptureSource.NOTIFICATION
        )
        val d2 = dedup.evaluate(fromBankSms, findDbRecent = { _, _ -> null })
        assertTrue(d2 is DedupDecision.MergeIntoExisting)
        val merge = d2 as DedupDecision.MergeIntoExisting
        assertEquals(88L, merge.existingTransactionId)
        assertNull(merge.betterMerchant) // keeps richer "京东自营超市"
        assertEquals("招商银行储蓄卡(1234)", merge.betterPaymentMethod) // upgrades generic method to exact bank card!
    }

    @Test
    fun aiClient_parsesDeepSeek2026ModelsListAndNormalizesUrls() {
        val deepSeekJson = """
            {
              "object": "list",
              "data": [
                {"id": "deepseek-flash", "object": "model", "owned_by": "deepseek"},
                {"id": "deepseek-v4-pro", "object": "model", "owned_by": "deepseek"}
              ]
            }
        """.trimIndent()
        val ids = AiCategoryClient.parseModelIds(deepSeekJson)
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), ids)
        assertEquals("deepseek-flash", AiCategoryClient.DEFAULT_MODEL)

        assertEquals(
            "https://api.deepseek.com",
            AiCategoryClient.normalizeBaseUrl("https://api.deepseek.com/chat/completions")
        )
        assertEquals(
            "https://my-proxy.example.com/v1",
            AiCategoryClient.normalizeBaseUrl("https://my-proxy.example.com/v1/")
        )
    }

    @Test
    fun universalOcrParser_parsesObscureParkingMiniProgramScreenshot() {
        val ocrLines = listOf(
            "缴费成功",
            "万象城地下停车场",
            "实付金额",
            "¥12.00",
            "招商银行储蓄卡(1234)",
            "出场有效期15分钟"
        )
        val parsed = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(ocrLines)
        assertNotNull(parsed)
        assertEquals(1200L, parsed!!.amountCents)
        assertEquals("万象城地下停车场", parsed.merchant)
        assertEquals("招商银行储蓄卡(1234)", parsed.paymentMethod)
        assertEquals(CaptureSource.OCR, parsed.source)
    }

    @Test
    fun wechatChatWindowWithTransferBubbles_shouldNotFalseTrigger() {
        val chatNodes = listOf(
            "示例好友",
            "没毛病",
            "16:44",
            "¥150.00",
            "已被接收",
            "转账",
            "¥150.00",
            "已收款",
            "转账",
            "可按住 转文字"
        )
        assertNull(WeChatScreenParser.parse(chatNodes))
        assertNull(
            com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
                rawOcrLines = chatNodes,
                sourcePackage = WeChatScreenParser.PACKAGE_NAME,
                strictPaymentContext = true
            )
        )
    }

    @Test
    fun ocrArtifactsAndWechatChatScreenshot_cleanedAndExtractsLatestBubble() {
        assertEquals(
            "¥150.00",
            com.pocket.autoledger.ocr.UniversalOcrBillParser.normalizeOcrAmountLine("4¥150.00")
        )
        assertEquals("转账", ParserUtils.stripOcrArtifacts("|转账"))

        // User explicitly selects a WeChat chat screenshot from gallery (strictPaymentContext = false)
        // Contains icon-merged artifact "4¥150.00" and "|转账" from bubble border
        val ocrLines = listOf(
            "示例联系人",
            "16:44",
            "4¥150.00",
            "已被接收",
            "|转账",
            "4¥150.00",
            "已收款",
            "|转账",
            "可按住 转文字"
        )
        val parsed = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
            rawOcrLines = ocrLines,
            sourcePackage = "gallery.ocr",
            strictPaymentContext = false
        )
        assertNotNull(parsed)
        assertEquals(15000L, parsed!!.amountCents)
        assertEquals(TransactionType.INCOME, parsed.type)
        assertTrue(!parsed.merchant.contains("|"))
        assertEquals("示例联系人（微信转账）", parsed.merchant)
    }

    @Test
    fun deduplicator_blocksRepeatedChatOrReceiptReopenAndIgnoredBill() = runTest {
        val dedup = BillDeduplicator(
            windowMs = 20_000L,
            repeatScreenWindowMs = 120_000L,
            exactScreenCooldownMs = 30 * 60 * 1000L,
            ignoredCooldownMs = 5 * 60 * 1000L
        )
        val t0 = 1_700_000_000_000L

        val firstView = BillCandidate(
            amountCents = 15000L,
            type = TransactionType.INCOME,
            merchant = "示例好友",
            channel = PaymentChannel.WECHAT,
            paymentMethod = "零钱",
            timestamp = t0,
            source = CaptureSource.ACCESSIBILITY,
            rawSummary = "已收款 | ¥150.00 | 查看零钱"
        )
        assertTrue(dedup.evaluate(firstView, findDbRecent = { _, _ -> null }) is DedupDecision.AcceptNew)
        dedup.markSaved(firstView.fingerprint, 101L)

        // User reopens the same screen 45s later (even with slightly different timestamp/summary) -> must drop!
        val secondView = firstView.copy(
            timestamp = t0 + 45_000L,
            rawSummary = "已收款 | ¥150.00 | 查看零钱 | 16:46"
        )
        assertTrue(dedup.evaluate(secondView, findDbRecent = { _, _ -> null }) is DedupDecision.DropDuplicate)

        // User reopens the exact same screen 10 minutes later -> exact screen signature cooldown blocks it!
        val thirdView = firstView.copy(timestamp = t0 + 10 * 60 * 1000L)
        assertTrue(dedup.evaluate(thirdView, findDbRecent = { _, _ -> null }) is DedupDecision.DropDuplicate)

        // User explicitly ignores another bill -> must not re-pop on retry
        val ignoredBill = BillCandidate(
            amountCents = 2500L,
            type = TransactionType.EXPENSE,
            merchant = "瑞幸咖啡",
            channel = PaymentChannel.WECHAT,
            timestamp = System.currentTimeMillis(),
            source = CaptureSource.ACCESSIBILITY,
            rawSummary = "支付成功 | 瑞幸咖啡 | ¥25.00"
        )
        assertTrue(dedup.evaluate(ignoredBill, findDbRecent = { _, _ -> null }) is DedupDecision.AcceptNew)
        dedup.markIgnored(ignoredBill)
        val reTriggered = ignoredBill.copy(
            timestamp = System.currentTimeMillis() + 30_000L,
            rawSummary = "支付成功 | 瑞幸咖啡 | ¥25.00 | 刷新"
        )
        assertTrue(dedup.evaluate(reTriggered, findDbRecent = { _, _ -> null }) is DedupDecision.DropDuplicate)
    }

    @Test
    fun ocrStrictMode_blocksWechatTransferBubbleEvenWithoutVoiceBar() {
        val scrolledChatOcr = listOf(
            "示例好友",
            "16:44",
            "¥150.00",
            "已被接收",
            "转账",
            "¥150.00",
            "已收款",
            "转账"
        )
        assertNull(
            com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
                rawOcrLines = scrolledChatOcr,
                sourcePackage = WeChatScreenParser.PACKAGE_NAME,
                strictPaymentContext = true
            )
        )
    }

    @Test
    fun douyinPaySuccessWithTwoColumnDiscount_extractsActualPaidAmountNotDiscount() {
        // Case 1: ImageView ¥ icon (so "2.97" has no ¥) + two-column discount ["立减优惠", "-¥0.03"]
        val nodesNoCurrency = listOf(
            "支付成功",
            "2.97",
            "立减优惠",
            "-¥0.03",
            "收款方",
            "瑞幸咖啡",
            "支付方式",
            "农业银行储蓄卡 (0000)",
            "返回商户"
        )
        val r1 = EcommerceScreenParser.parse("com.ss.android.ugc.aweme", nodesNoCurrency)
        assertNotNull(r1)
        assertEquals(297L, r1!!.amountCents)
        assertEquals("瑞幸咖啡", r1.merchant)
        assertEquals(PaymentChannel.DOUYIN, r1.channel)

        // Case 2: Split big/small font nodes ["¥", "2", ".97"] + two-column discount ["立减优惠", "-¥0.03"]
        val nodesSplitFont = listOf(
            "支付成功",
            "¥",
            "2",
            ".97",
            "立减优惠",
            "-¥0.03",
            "收款方",
            "瑞幸咖啡",
            "支付方式",
            "农业银行储蓄卡 (0000)"
        )
        val r2 = EcommerceScreenParser.parse("com.ss.android.ugc.aweme", nodesSplitFont)
        assertNotNull(r2)
        assertEquals(297L, r2!!.amountCents)
        assertEquals("瑞幸咖啡", r2.merchant)

        // Case 3: Split without currency ["2", ".97"] + two-column discount ["立减优惠", "-¥0.03"]
        val nodesSplitNoYuan = listOf(
            "支付成功",
            "2",
            ".97",
            "立减优惠",
            "-¥0.03",
            "收款方",
            "瑞幸咖啡"
        )
        val r3 = EcommerceScreenParser.parse("com.ss.android.ugc.aweme", nodesSplitNoYuan)
        assertNotNull(r3)
        assertEquals(297L, r3!!.amountCents)
    }

    @Test
    fun meituanPostPaymentStatusPageWithGroupBuyFeed_mustNotGrabAdPrices() {
        val meituanFeedNodes = listOf(
            "首页",
            "支付成功",
            "预计 12:26-12:41 送达",
            "商家正在备餐",
            "订单详情",
            "黄金会员",
            "成长值+18",
            "查看权益",
            "美团外卖",
            "领22元福利红包",
            "领取",
            "团购",
            "9.0km",
            "示例鲜切牛肉自助火锅",
            "回头客1千+",
            "¥89",
            "7折",
            "半年售1.4万+",
            "闪购",
            "¥21.80",
            "月售1.9万+"
        )
        assertNull(EcommerceScreenParser.parse("com.sankuai.meituan", meituanFeedNodes))
        assertNull(
            com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
                rawOcrLines = meituanFeedNodes,
                sourcePackage = "com.sankuai.meituan",
                strictPaymentContext = true
            )
        )
    }

    @Test
    fun wechatMiniProgramAndH5PaySuccess_bothRecognizedCleanly() {
        // Native WeChat Pay success screen with "摇一摇有优惠" + "完成"
        val nativePayNodes = listOf(
            "支付成功",
            "杭州深度求索",
            "¥",
            "10.00",
            "摇一摇有优惠",
            "点击领取优惠",
            "领取",
            "完成"
        )
        val r1 = WeChatScreenParser.parse(nativePayNodes)
        assertNotNull(r1)
        assertEquals(1000L, r1!!.amountCents)
        assertEquals("杭州深度求索", r1.merchant)
        assertEquals(TransactionType.EXPENSE, r1.type)

        // WeChat H5 / WebView post-payment page ("支付完成" + "订单状态 支付成功" + "支付总额 ¥ 10.00")
        val h5PayNodes = listOf(
            "支付完成",
            "杭州深度求索",
            "订单状态",
            "支付成功",
            "订单尾号",
            "0000",
            "支付总额",
            "¥ 10.00"
        )
        val r2 = WeChatScreenParser.parse(h5PayNodes)
        assertNotNull(r2)
        assertEquals(1000L, r2!!.amountCents)
        assertEquals("杭州深度求索", r2.merchant)
        assertEquals(TransactionType.EXPENSE, r2.type)
    }
}
