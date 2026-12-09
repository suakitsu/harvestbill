package com.pocket.autoledger.parser

import com.pocket.autoledger.classifier.AiCategoryClient
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                {"id": "deepseek-chat", "object": "model", "owned_by": "deepseek"},
                {"id": "deepseek-reasoner", "object": "model", "owned_by": "deepseek"}
              ]
            }
        """.trimIndent()
        val ids = AiCategoryClient.parseModelIds(deepSeekJson)
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), ids)
        assertEquals("deepseek-chat", AiCategoryClient.DEFAULT_MODEL)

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

    @Test
    fun qqWechatAlipaySentRedPackets_parsedAndChatGuarded() {
        // QQ Red Packet detail screen ("已领取0/1个，剩余0.02元") -> EXPENSE 2 cents
        val qqRedPacketNodes = listOf(
            "QQ红包",
            "红包记录",
            "示例用户发送的红包",
            "恭喜发财",
            "已领取0/1个，剩余0.02元"
        )
        val qqSent = QQScreenParser.parse(qqRedPacketNodes)
        assertNotNull(qqSent)
        assertEquals(2L, qqSent!!.amountCents)
        assertEquals(TransactionType.EXPENSE, qqSent.type)
        assertEquals(PaymentChannel.QQ, qqSent.channel)
        assertEquals("发QQ红包", qqSent.merchant)

        // QQ chat screen containing a red packet bubble must NOT false-trigger
        val qqChatNodes = listOf(
            "示例好友",
            "在线 >",
            "恭喜发财",
            "普通红包",
            "发送"
        )
        assertNull(QQScreenParser.parse(qqChatNodes))

        // WeChat Sent Red Packet detail -> EXPENSE
        val wcSent = WeChatScreenParser.parse(
            listOf(
                "示例用户的红包",
                "恭喜发财，大吉大利",
                "已领取0/1个，共10.00元"
            )
        )
        assertNotNull(wcSent)
        assertEquals(1000L, wcSent!!.amountCents)
        assertEquals(TransactionType.EXPENSE, wcSent.type)
        assertEquals("发微信红包", wcSent.merchant)

        // Alipay Sent Red Packet -> EXPENSE
        val aliSent = AlipayScreenParser.parse(
            listOf(
                "红包已发出",
                "1个红包共20.00元",
                "余额宝"
            )
        )
        assertNotNull(aliSent)
        assertEquals(2000L, aliSent!!.amountCents)
        assertEquals(TransactionType.EXPENSE, aliSent.type)
        assertEquals("发支付宝红包", aliSent.merchant)
    }

    @Test
    fun qqWechatAlipayReceiveMoneyAndGroupRedPackets_extractUserShareNotGroupTotal() {
        // 1. QQ Receive Group Red Packet: user got 0.88 out of 10.00 group total -> must record INCOME 88L (NOT 1000L!)
        val qqGroupRp = QQScreenParser.parse(
            listOf(
                "QQ红包",
                "红包记录",
                "示例好友发送的红包",
                "恭喜发财",
                "0.88元",
                "已存入余额，可直接消费",
                "已领取3/5个，共10.00元"
            )
        )
        assertNotNull(qqGroupRp)
        assertEquals(88L, qqGroupRp!!.amountCents)
        assertEquals(TransactionType.INCOME, qqGroupRp.type)
        assertEquals(PaymentChannel.QQ, qqGroupRp.channel)

        // 2. QQ Transfer Receive -> INCOME
        val qqReceiveTransfer = QQScreenParser.parse(
            listOf(
                "收款成功",
                "¥66.00",
                "已存入QQ钱包",
                "完成"
            )
        )
        assertNotNull(qqReceiveTransfer)
        assertEquals(6600L, qqReceiveTransfer!!.amountCents)
        assertEquals(TransactionType.INCOME, qqReceiveTransfer.type)

        // 3. WeChat Receive Group Red Packet: user got 1.28 out of 20.00 -> must record INCOME 128L (NOT 2000L!)
        val wcGroupRp = WeChatScreenParser.parse(
            listOf(
                "示例好友的红包",
                "恭喜发财，大吉大利",
                "1.28",
                "元",
                "已存入零钱，可直接消费",
                "已领取3/5个，共20.00元"
            )
        )
        assertNotNull(wcGroupRp)
        assertEquals(128L, wcGroupRp!!.amountCents)
        assertEquals(TransactionType.INCOME, wcGroupRp.type)
        assertEquals("示例好友的红包", wcGroupRp.merchant)

        // 4. WeChat Transfer / QR Receive -> INCOME
        val wcTransferIn = WeChatScreenParser.parse(
            listOf(
                "已收款",
                "¥150.00",
                "已存入零钱",
                "查看零钱",
                "转账时间"
            )
        )
        assertNotNull(wcTransferIn)
        assertEquals(15000L, wcTransferIn!!.amountCents)
        assertEquals(TransactionType.INCOME, wcTransferIn.type)

        // 5. Alipay Receive Group Red Packet: user got 2.56 out of 50.00 -> must record INCOME 256L (NOT 5000L!)
        val aliGroupRp = AlipayScreenParser.parse(
            listOf(
                "示例好友的红包",
                "恭喜发财",
                "2.56元",
                "已存入余额，可直接消费",
                "已领取2/5个，共50.00元"
            )
        )
        assertNotNull(aliGroupRp)
        assertEquals(256L, aliGroupRp!!.amountCents)
        assertEquals(TransactionType.INCOME, aliGroupRp.type)
        assertEquals("示例好友的红包", aliGroupRp.merchant)

        // 6. Alipay QR / Transfer Receive -> INCOME
        val aliReceive = AlipayScreenParser.parse(
            listOf(
                "收款成功",
                "¥88.50",
                "示例付款人",
                "完成"
            )
        )
        assertNotNull(aliReceive)
        assertEquals(8850L, aliReceive!!.amountCents)
        assertEquals(TransactionType.INCOME, aliReceive.type)

        // 7. Notifications: WeChat / Alipay / QQ receive notifications -> INCOME (and normal QQ chat ignored!)
        val wcNotif = NotificationBillParser.parse(
            packageName = WeChatScreenParser.PACKAGE_NAME,
            title = "微信收款助手",
            text = "二维码收款到账15.00元"
        )
        assertNotNull(wcNotif)
        assertEquals(1500L, wcNotif!!.amountCents)
        assertEquals(TransactionType.INCOME, wcNotif.type)

        val aliNotif = NotificationBillParser.parse(
            packageName = AlipayScreenParser.PACKAGE_NAME,
            title = "支付宝",
            text = "你收到一笔转账88.00元，已存入余额"
        )
        assertNotNull(aliNotif)
        assertEquals(8800L, aliNotif!!.amountCents)
        assertEquals(TransactionType.INCOME, aliNotif.type)

        val qqNotif = NotificationBillParser.parse(
            packageName = "com.tencent.mobileqq",
            title = "QQ钱包",
            text = "QQ红包到账1.88元，已存入余额"
        )
        assertNotNull(qqNotif)
        assertEquals(188L, qqNotif!!.amountCents)
        assertEquals(TransactionType.INCOME, qqNotif.type)
        assertEquals(PaymentChannel.QQ, qqNotif.channel)

        val qqNormalChatNotif = NotificationBillParser.parse(
            packageName = "com.tencent.mobileqq",
            title = "示例好友",
            text = "我刚转了50元给你"
        )
        assertNull(qqNormalChatNotif)
    }

    @Test
    fun redTeamEdgeCases_missedRedPacketsRefundsUnconfirmedTransferAndSplitYuan() {
        // 1. Missed / expired group red packets must NEVER be falsely recorded as sent expenses
        assertNull(
            QQScreenParser.parse(
                listOf("QQ红包", "红包记录", "示例好友发送的红包", "手慢了，红包派完了", "已领取5/5个，共10.00元")
            )
        )
        assertNull(
            WeChatScreenParser.parse(
                listOf("示例好友的红包", "恭喜发财，大吉大利", "手慢了，红包派完了", "已领取5/5个，共20.00元")
            )
        )
        assertNull(
            AlipayScreenParser.parse(
                listOf("示例好友的红包", "手慢了，红包派完了", "已领取5/5个，共50.00元")
            )
        )

        // 2. Pending unconfirmed WeChat incoming transfer ("待你收款") must NOT trigger before accepting
        assertNull(
            WeChatScreenParser.parse(
                listOf("待你收款", "¥200.00", "确认收款", "1天内未确认，将退还给对方")
            )
        )

        // 3. Refund notification mentioning BOTH "消费" and "退款" must be INCOME (not EXPENSE),
        //    and pending/failed refund notifications must be ignored!
        val refundNotif = NotificationBillParser.parse(
            packageName = WeChatScreenParser.PACKAGE_NAME,
            title = "微信支付",
            text = "你在瑞幸咖啡消费的18.50元已退款，已原路退回"
        )
        assertNotNull(refundNotif)
        assertEquals(1850L, refundNotif!!.amountCents)
        assertEquals(TransactionType.INCOME, refundNotif.type)

        assertNull(
            NotificationBillParser.parse(
                packageName = WeChatScreenParser.PACKAGE_NAME,
                title = "微信支付",
                text = "你在瑞幸咖啡申请退款18.50元，退款中"
            )
        )

        // 4. Split integer + "元" (["100", "元"]) and comma-formatted bank SMS amounts ("1,299.00元")
        val splitYuanRp = WeChatScreenParser.parse(
            listOf("示例好友的红包", "恭喜发财", "100", "元", "已存入零钱，可直接消费")
        )
        assertNotNull(splitYuanRp)
        assertEquals(10000L, splitYuanRp!!.amountCents)
        assertEquals(TransactionType.INCOME, splitYuanRp.type)

        val commaSms = NotificationBillParser.parse(
            packageName = "com.android.mms",
            title = "95555",
            text = "【招商银行】您尾号1234的储蓄卡消费人民币1,299.50元，可用余额5,200.00元。"
        )
        assertNotNull(commaSms)
        assertEquals(129950L, commaSms!!.amountCents)
        assertEquals(TransactionType.EXPENSE, commaSms.type)
    }

    @Test
    fun naturalLanguageMultiBillAndChineseNumerals_parsedAccurately() {
        // 1. Spoken Chinese numerals & colloquial RMB
        assertEquals(18.0, NaturalLanguageBillParser.parseChineseNumber("十八")!!, 0.001)
        assertEquals(230.0, NaturalLanguageBillParser.parseChineseNumber("两百三")!!, 0.001)
        assertEquals(203.0, NaturalLanguageBillParser.parseChineseNumber("两百零三")!!, 0.001)
        assertEquals(8500.0, NaturalLanguageBillParser.parseChineseNumber("八千五百")!!, 0.001)

        // 2. One sentence with 3 bills (expense + expense + income with WeChat channel)
        val multi = NaturalLanguageBillParser.parseBills(
            "中午瑞幸拿铁十八块五，下午打车去高铁站35，晚上微信收到同事还我饭钱60"
        )
        assertEquals(3, multi.size)
        assertEquals(1850L, multi[0].amountCents)
        assertEquals(TransactionType.EXPENSE, multi[0].type)
        assertTrue(multi[0].merchant.contains("瑞幸"))

        assertEquals(3500L, multi[1].amountCents)
        assertEquals(TransactionType.EXPENSE, multi[1].type)
        assertTrue(multi[1].merchant.contains("打车"))

        assertEquals(6000L, multi[2].amountCents)
        assertEquals(TransactionType.INCOME, multi[2].type)
        assertEquals(PaymentChannel.WECHAT, multi[2].channel)

        // 3. Relative date inheritance across clauses ("昨天...")
        val fixedNow = 1765000000000L
        val yesterdayBills = NaturalLanguageBillParser.parseBills("昨天中午吃拉面28，下午支付宝买奶茶16块5", fixedNow)
        assertEquals(2, yesterdayBills.size)
        assertEquals(2800L, yesterdayBills[0].amountCents)
        assertEquals(1650L, yesterdayBills[1].amountCents)
        assertEquals(PaymentChannel.ALIPAY, yesterdayBills[1].channel)
        assertTrue(yesterdayBills[0].timestamp < fixedNow - 12 * 3600_000L)
        assertTrue(yesterdayBills[1].timestamp < fixedNow - 12 * 3600_000L)
    }

    @Test
    fun naturalLanguageLedgerQuestionIntent_distinguishedFromBookkeeping() {
        assertTrue(NaturalLanguageBillParser.isLedgerQuestion("我这个月花了多少钱？"))
        assertTrue(NaturalLanguageBillParser.isLedgerQuestion("帮我分析一下本月消费占比"))
        assertFalse(NaturalLanguageBillParser.isLedgerQuestion("中午瑞幸拿铁18.5"))
        assertFalse(NaturalLanguageBillParser.isLedgerQuestion("发工资8500"))
    }

    @Test
    fun aiChatBookkeepingJsonParser_extractsMultipleBillsAndPlainReplies() {
        val rawFenced = """
            ```json
            {
              "reply": "好的，已经帮你拆成2笔账单，核对一下点确认入账就行：",
              "bills": [
                {"type":"EXPENSE","amount":186.0,"merchant":"海底捞火锅","category":"餐饮美食","channel":"WECHAT","note":"和朋友吃火锅","daysAgo":1},
                {"type":"INCOME","amount":93.0,"merchant":"朋友AA转回","category":"人情红包","channel":"WECHAT","note":"火锅AA","daysAgo":0}
              ]
            }
            ```
        """.trimIndent()
        val now = 1765000000000L
        val parsed = com.pocket.autoledger.classifier.AiCategoryClient.parseChatBookkeepingContent(rawFenced, now)
        assertEquals(2, parsed.bills.size)
        assertEquals(18600L, parsed.bills[0].amountCents)
        assertEquals(TransactionType.EXPENSE, parsed.bills[0].type)
        assertEquals("餐饮美食", parsed.bills[0].categoryName)
        assertTrue(parsed.bills[0].timestamp < now - 20 * 3600_000L)
        assertEquals(9300L, parsed.bills[1].amountCents)
        assertEquals(TransactionType.INCOME, parsed.bills[1].type)
        assertEquals(PaymentChannel.WECHAT, parsed.bills[1].channel)

        // Plain-text Q&A reply without JSON must degrade gracefully
        val qa = com.pocket.autoledger.classifier.AiCategoryClient.parseChatBookkeepingContent(
            "你本月目前共支出 1,280.00 元，其中餐饮占比最高（42%）。",
            now
        )
        assertTrue(qa.bills.isEmpty())
        assertTrue(qa.reply.contains("1,280.00"))
    }

    @Test
    fun naturalLanguageEdgeCases_measureWordsAndLeadingNoiseAndJiaoFen() {
        // 1. Leading date + polite prefix must be cleanly stripped
        val clean = NaturalLanguageBillParser.parseBills("今天帮我记一笔吃面条25")
        assertEquals(1, clean.size)
        assertEquals(2500L, clean[0].amountCents)
        assertEquals("吃面条", clean[0].merchant)

        // 2. Quantity-only sentence without price must NOT treat "3瓶" as ¥3.00
        assertTrue(NaturalLanguageBillParser.parseBills("买了3瓶可乐").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("2个人去吃饭").isEmpty())

        // 3. Spoken yuan+jiao+fen ("两块五毛五") and grabbed red packet ("抢了个红包12块8")
        val jiaoFen = NaturalLanguageBillParser.parseBills("买包子两块五毛五")
        assertEquals(1, jiaoFen.size)
        assertEquals(255L, jiaoFen[0].amountCents)

        val rp = NaturalLanguageBillParser.parseBills("微信抢了个红包12块8")
        assertEquals(1, rp.size)
        assertEquals(1280L, rp[0].amountCents)
        assertEquals(TransactionType.INCOME, rp[0].type)
        assertEquals(PaymentChannel.WECHAT, rp[0].channel)
    }

    @Test
    fun alipayTransferSuccessWithPromoRedPacketsAndAbcSms_recognizedCleanly() {
        // Real Alipay "转账成功" layout with "已领取" + "支付有礼" + "出行红包 0.1元" + "花呗立减红包 1.08元"
        val nodes = listOf(
            "回首页",
            "✓ 转账成功",
            "¥100.00",
            "收款方",
            "示例甜品铺(示例)",
            "付款方式",
            "农业银行储蓄卡(0000)",
            "去看看",
            "去看看",
            "已领取",
            "支付有礼",
            "出行红包",
            "满0.01元可用",
            "0.1元",
            "免费领",
            "2000g 芭芭农场肥料",
            "花呗立减红包",
            "1.08元",
            "话费券",
            "0.5元",
            "完成"
        )

        val a11y = AlipayScreenParser.parse(nodes)
        assertNotNull(a11y)
        assertEquals(10000L, a11y!!.amountCents)
        assertEquals(TransactionType.EXPENSE, a11y.type)
        assertEquals(PaymentChannel.ALIPAY, a11y.channel)
        assertEquals("示例甜品铺(示例)", a11y.merchant)
        assertEquals("农业银行储蓄卡(0000)", a11y.paymentMethod)

        val ocr = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
            rawOcrLines = nodes,
            sourcePackage = AlipayScreenParser.PACKAGE_NAME,
            strictPaymentContext = true
        )
        assertNotNull(ocr)
        assertEquals(10000L, ocr!!.amountCents)
        assertEquals(TransactionType.EXPENSE, ocr.type)
        assertEquals("示例甜品铺(示例)", ocr.merchant)

        // Alipay transfer push notification
        val alipayNotif = NotificationBillParser.parse(
            packageName = AlipayScreenParser.PACKAGE_NAME,
            title = "支付宝",
            text = "你已成功向示例甜品铺转账100.00元"
        )
        assertNotNull(alipayNotif)
        assertEquals(10000L, alipayNotif!!.amountCents)
        assertEquals(TransactionType.EXPENSE, alipayNotif.type)
        assertEquals("示例甜品铺", alipayNotif.merchant)

        // ABC Bank SMS with signed amount "人民币-100.00"
        val abcSms = NotificationBillParser.parse(
            packageName = "com.android.mms",
            title = "95599",
            text = "【中国农业银行】您尾号0000账户12月05日22:44完成支付宝交易人民币-100.00，余额5200.00。"
        )
        assertNotNull(abcSms)
        assertEquals(10000L, abcSms!!.amountCents)
        assertEquals(TransactionType.EXPENSE, abcSms.type)
    }

    @Test
    fun aiStreamingProtocol_hidesPartialDelimiterAndParsesBillsCleanly() {
        // 1. Trailing partial delimiter must be held back during SSE streaming so "<<<BILLS>>>" never flickers
        assertEquals("好的，已整理好", AiCategoryClient.stripTrailingDelimiterPrefix("好的，已整理好<<<BIL"))
        assertEquals("好的，已整理好", AiCategoryClient.stripTrailingDelimiterPrefix("好的，已整理好<"))
        assertEquals("正常回复内容", AiCategoryClient.stripTrailingDelimiterPrefix("正常回复内容"))

        // 2. Full streamed output with <<<BILLS>>> delimiter
        val streamed = """
            好的，已经帮你拆成 2 笔账单，核对一下点击确认入账即可。
            <<<BILLS>>>
            [{"type":"EXPENSE","amount":18.5,"merchant":"瑞幸拿铁","category":"饮品零食","channel":"WECHAT","note":"中午咖啡","daysAgo":0},{"type":"EXPENSE","amount":35,"merchant":"打车去高铁站","category":"交通出行","channel":"ALIPAY","note":"打车","daysAgo":0}]
        """.trimIndent()
        val parsed = AiCategoryClient.parseStreamedBookkeepingOutput(streamed, 1765000000000L)
        assertTrue(parsed.reply.contains("拆成 2 笔账单"))
        assertFalse(parsed.reply.contains("<<<BILLS>>>"))
        assertEquals(2, parsed.bills.size)
        assertEquals(1850L, parsed.bills[0].amountCents)
        assertEquals("瑞幸拿铁", parsed.bills[0].merchant)
        assertEquals(3500L, parsed.bills[1].amountCents)
        assertEquals(PaymentChannel.ALIPAY, parsed.bills[1].channel)
    }

    @Test
    fun doushengshengMonthlyPayAndVoucherOrderOcr_extracts1088Not20() {
        // 1. 抖省省 (com.ss.android.ugc.lifeservices) 抖音月付 payment success with discount
        val payNodes = listOf(
            "支付成功",
            "¥",
            "10",
            ".88",
            "立减优惠",
            "-¥0.02",
            "收款方",
            "瑞幸咖啡",
            "支付方式",
            "抖音月付"
        )
        val payResult = EcommerceScreenParser.parse("com.ss.android.ugc.lifeservices", payNodes)
        assertNotNull(payResult)
        assertEquals(1088L, payResult!!.amountCents)
        assertEquals(PaymentChannel.DOUYIN, payResult.channel)
        assertEquals("瑞幸咖啡", payResult.merchant)
        assertEquals("抖音月付", payResult.paymentMethod)

        // 2. 抖省省 "待使用" order detail screenshot OCR: must extract actual paid ¥10.88 (NOT original ¥20!)
        val orderOcrLines = listOf(
            "待使用",
            "客服",
            "请在2026.12.22(含)前到店消费",
            "【抖音支付立减】巴拿拿铁",
            "¥20",
            "周一至周日可用 · 随时退",
            "x1",
            "¥10.88 >",
            "方式1",
            "在线点 到店取",
            "立即点单，到店自取",
            "在线点单",
            "方式2",
            "自助使用",
            "查看详细步骤 >",
            "适用门店(35931家)",
            "全部门店 >",
            "瑞幸咖啡(示例门店)",
            "营业中 7:00-21:30",
            "爆款",
            "巴拿拿铁（大杯）",
            "1份",
            "¥20",
            "使用须知",
            "申请退款",
            "再来一单"
        )
        val ocrResult = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
            rawOcrLines = orderOcrLines,
            sourcePackage = "gallery.ocr",
            strictPaymentContext = false
        )
        assertNotNull(ocrResult)
        assertEquals(1088L, ocrResult!!.amountCents)
        assertEquals(PaymentChannel.DOUYIN, ocrResult.channel)
        assertEquals("瑞幸咖啡(示例门店)", ocrResult.merchant)

        // 3. Embedded Douyin Pay SDK inside Luckin app ("支付成功 ¥2.98 立减优惠 -¥0.02 抖音月付 免费领10元无门槛券 返回商户")
        val embeddedDouyinPayNodes = listOf(
            "支付成功",
            "¥2.98",
            "立减优惠",
            "-¥0.02",
            "收款方",
            "瑞幸咖啡",
            "支付方式",
            "抖音月付",
            "查额享优惠",
            "免费领10元无门槛券",
            "下一笔支付直接用",
            "领优惠",
            "返回商户",
            "抖音支付"
        )
        val embeddedResult = EcommerceScreenParser.parse("com.lucky.luckyclient", embeddedDouyinPayNodes)
        assertNotNull(embeddedResult)
        assertEquals(298L, embeddedResult!!.amountCents)
        assertEquals(PaymentChannel.DOUYIN, embeddedResult.channel)
        assertEquals("瑞幸咖啡", embeddedResult.merchant)
        assertEquals("抖音月付", embeddedResult.paymentMethod)
    }

    @Test
    fun stewardStreamingProtocol_hidesPartialDelimiterAndParsesAllActionKinds() {
        // 1. Trailing partial <<<ACTIONS>>> delimiter must be held back during SSE streaming
        assertEquals(
            "已经为你整理好方案",
            AiCategoryClient.stripTrailingDelimiterPrefix(
                "已经为你整理好方案<<<ACT",
                AiCategoryClient.ACTIONS_DELIMITER
            )
        )
        assertEquals(
            "纯文本分析",
            AiCategoryClient.stripTrailingDelimiterPrefix(
                "纯文本分析",
                AiCategoryClient.ACTIONS_DELIMITER
            )
        )

        // 2. Full Steward output with UPDATE_BILLS + DELETE_BILLS + EXPORT_BILLS + ADD_BILLS + PIN_BILLS
        val raw = """
            已帮你扫描完本月账单：找到 1 组重复扣款，并准备好了分类调整与 Excel 导出。
            <<<ACTIONS>>>
            [
              {"action":"UPDATE_BILLS","summary":"将 2 笔瑞幸归到饮品零食","ids":[11,12],"category":"饮品零食","note":"咖啡统一归类"},
              {"action":"DELETE_BILLS","summary":"删除 1 笔重复扣款","ids":[15]},
              {"action":"EXPORT_BILLS","summary":"导出本月 Excel 报表","format":"EXCEL","scope":"CURRENT_MONTH","title":"2026年12月账单"},
              {"action":"ADD_BILLS","summary":"补记 1 笔打车","bills":[{"type":"EXPENSE","amount":28.5,"merchant":"滴滴出行","category":"交通出行","channel":"WECHAT","note":"夜班打车","daysAgo":0}]},
              {"action":"PIN_BILLS","summary":"置顶房租账单","ids":[3],"pinned":true}
            ]
        """.trimIndent()

        val parsed = AiCategoryClient.parseStewardOutput(raw, 1765000000000L)
        assertTrue(parsed.reply.contains("扫描完本月账单"))
        assertFalse(parsed.reply.contains("<<<ACTIONS>>>"))
        assertEquals(5, parsed.actions.size)

        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.UPDATE_BILLS, parsed.actions[0].kind)
        assertEquals(listOf(11L, 12L), parsed.actions[0].targetIds)
        assertEquals("饮品零食", parsed.actions[0].newCategoryName)

        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.DELETE_BILLS, parsed.actions[1].kind)
        assertEquals(listOf(15L), parsed.actions[1].targetIds)

        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.EXPORT_BILLS, parsed.actions[2].kind)
        assertEquals(com.pocket.autoledger.export.ExportFormat.EXCEL, parsed.actions[2].exportFormat)
        assertEquals("CURRENT_MONTH", parsed.actions[2].exportScope)

        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.ADD_BILLS, parsed.actions[3].kind)
        assertEquals(1, parsed.actions[3].billsToAdd.size)
        assertEquals(2850L, parsed.actions[3].billsToAdd[0].amountCents)

        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.PIN_BILLS, parsed.actions[4].kind)
        assertEquals(listOf(3L), parsed.actions[4].targetIds)
        assertTrue(parsed.actions[4].pinned)

        // 3. Single bare JSON object (without outer [...]) after <<<ACTIONS>>> must also parse cleanly
        val singleObjRaw = """
            导出计划：将本月账单导出为 PDF 报表。
            <<<ACTIONS>>>
            {"action":"EXPORT_BILLS","summary":"导出本月 PDF 报表","format":"PDF","scope":"CURRENT_MONTH","title":"2026年12月账单"}
        """.trimIndent()
        val parsedSingle = AiCategoryClient.parseStewardOutput(singleObjRaw, 1765000000000L)
        assertEquals(1, parsedSingle.actions.size)
        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.EXPORT_BILLS, parsedSingle.actions[0].kind)
        assertEquals(com.pocket.autoledger.export.ExportFormat.PDF, parsedSingle.actions[0].exportFormat)
    }

    @Test
    fun assistantPayloadCodec_roundTripsBillsActionCardsAndExportedFiles() {
        val draft = com.pocket.autoledger.ui.AssistantBillDraft(
            id = "draft-1",
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            categoryId = 2L,
            categoryName = "饮品零食",
            merchant = "瑞幸咖啡",
            channel = PaymentChannel.WECHAT,
            note = "拿铁",
            timestamp = 1765000000000L,
            captureSource = com.pocket.autoledger.data.model.CaptureSource.AI_CHAT,
            saved = true,
            dismissed = false
        )
        val actionCard = com.pocket.autoledger.ui.AssistantActionCard(
            id = "act-1",
            kind = com.pocket.autoledger.classifier.StewardActionKind.EXPORT_BILLS,
            summary = "导出本月 PDF",
            status = com.pocket.autoledger.ui.AssistantActionStatus.EXECUTED,
            autoExecuted = true,
            targets = listOf(
                com.pocket.autoledger.ui.StewardTargetPreview(
                    id = 42L,
                    merchant = "瑞幸咖啡",
                    categoryName = "饮品零食",
                    amountCents = 1850L,
                    type = TransactionType.EXPENSE,
                    timestamp = 1765000000000L
                )
            ),
            exportFormat = com.pocket.autoledger.export.ExportFormat.PDF,
            exportScope = "CURRENT_MONTH",
            exportTitle = "本月账单",
            exportedFile = com.pocket.autoledger.export.GeneratedExportFile(
                format = com.pocket.autoledger.export.ExportFormat.PDF,
                title = "本月账单",
                filePath = "/cache/exports/test.pdf",
                fileName = "test.pdf",
                recordCount = 12,
                fileSizeBytes = 20480L
            )
        )

        val encoded = com.pocket.autoledger.ui.AssistantPayloadCodec.encode(
            bills = listOf(draft),
            actions = listOf(actionCard)
        )
        assertTrue(encoded.isNotBlank())

        val (decodedBills, decodedActions) = com.pocket.autoledger.ui.AssistantPayloadCodec.decode(encoded)
        assertEquals(1, decodedBills.size)
        assertEquals("瑞幸咖啡", decodedBills[0].merchant)
        assertEquals(1850L, decodedBills[0].amountCents)
        assertEquals(2L, decodedBills[0].categoryId)
        assertTrue(decodedBills[0].saved)
        assertFalse(decodedBills[0].dismissed)

        assertEquals(1, decodedActions.size)
        assertEquals("act-1", decodedActions[0].id)
        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.EXPORT_BILLS, decodedActions[0].kind)
        assertEquals(com.pocket.autoledger.ui.AssistantActionStatus.EXECUTED, decodedActions[0].status)
        assertEquals(1, decodedActions[0].targets.size)
        assertEquals(com.pocket.autoledger.export.ExportFormat.PDF, decodedActions[0].exportFormat)
        assertNotNull(decodedActions[0].exportedFile)
        assertEquals("test.pdf", decodedActions[0].exportedFile!!.fileName)
        assertEquals(12, decodedActions[0].exportedFile!!.recordCount)
    }

    @Test
    fun ledgerExportEngine_buildsValidOoxmlXlsxAndUtf8BomCsv() {
        val sampleTxs = listOf(
            com.pocket.autoledger.data.db.TransactionEntity(
                id = 1L,
                amountCents = 1850L,
                type = TransactionType.EXPENSE.name,
                categoryId = 2L,
                categoryName = "饮品零食",
                merchant = "A&B <Coffee> \"旗舰店\"",
                paymentChannel = PaymentChannel.WECHAT.name,
                paymentMethod = "零钱",
                note = "冰拿铁,少糖",
                timestamp = 1765000000000L,
                captureSource = "MANUAL"
            ),
            com.pocket.autoledger.data.db.TransactionEntity(
                id = 2L,
                amountCents = 850000L,
                type = TransactionType.INCOME.name,
                categoryId = 10L,
                categoryName = "工资薪酬",
                merchant = "月度薪资",
                paymentChannel = PaymentChannel.BANK.name,
                paymentMethod = "储蓄卡",
                note = "12月工资",
                timestamp = 1765003600000L,
                captureSource = "NOTIFICATION"
            )
        )

        // 1. Validate OOXML .xlsx zip entries and XML escaping
        val xlsxBytes = com.pocket.autoledger.export.LedgerExportEngine.buildXlsxBytes("测试账单", sampleTxs)
        assertTrue(xlsxBytes.size > 500)
        val entries = mutableMapOf<String, String>()
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(xlsxBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                entry = zis.nextEntry
            }
        }
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("xl/workbook.xml"))
        assertTrue(entries.containsKey("xl/styles.xml"))
        assertTrue(entries.containsKey("xl/worksheets/sheet1.xml"))
        assertTrue(entries.containsKey("xl/worksheets/sheet2.xml"))

        val sheet1 = entries.getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet1.contains("A&amp;B &lt;Coffee&gt; &quot;旗舰店&quot;"))
        assertTrue(sheet1.contains("18.50"))
        assertTrue(sheet1.contains("8500.00"))

        val sheet2 = entries.getValue("xl/worksheets/sheet2.xml")
        assertTrue(sheet2.contains("饮品零食"))
        assertTrue(sheet2.contains("工资薪酬"))

        // 2. Validate UTF-8 BOM CSV and comma/quote escaping
        val csvBytes = com.pocket.autoledger.export.LedgerExportEngine.buildCsvBytes(sampleTxs)
        assertEquals(0xEF.toByte(), csvBytes[0])
        assertEquals(0xBB.toByte(), csvBytes[1])
        assertEquals(0xBF.toByte(), csvBytes[2])
        val csvText = csvBytes.toString(Charsets.UTF_8)
        assertTrue(csvText.contains("\"A&B <Coffee> \"\"旗舰店\"\"\""))
        assertTrue(csvText.contains("\"冰拿铁,少糖\""))
    }

    @Test
    fun stewardProtocol_handlesFencedFallbackInvalidIdsAndMalformedJson() {
        // 1. Model forgot <<<ACTIONS>>> but appended a fenced json block with valid "action"
        val fencedOnly = """
            已找到 1 笔重复扣款，建议删除。
            ```json
            {"action":"DELETE_BILLS","summary":"删除重复扣款","targetIds":[42,42]}
            ```
        """.trimIndent()
        val parsed = AiCategoryClient.parseStewardOutput(fencedOnly, 1765000000000L)
        assertTrue(parsed.reply.contains("已找到 1 笔重复扣款"))
        assertFalse(parsed.reply.contains("```"))
        assertEquals(1, parsed.actions.size)
        assertEquals(com.pocket.autoledger.classifier.StewardActionKind.DELETE_BILLS, parsed.actions[0].kind)
        assertEquals(listOf(42L), parsed.actions[0].targetIds)

        // 1b. Batch containing negative/zero IDs must be strictly rejected as a whole
        val invalidIdsBatch = """
            建议删除
            ${AiCategoryClient.ACTIONS_DELIMITER}
            [{"action":"DELETE_BILLS","summary":"删除重复扣款","targetIds":[-5,0,42]}]
        """.trimIndent()
        assertTrue(AiCategoryClient.parseStewardOutput(invalidIdsBatch, 1765000000000L).actions.isEmpty())

        // 2. Malformed JSON after <<<ACTIONS>>> must never throw
        val malformed = "分析完毕。\n<<<ACTIONS>>>\n[{broken json"
        val parsedBad = AiCategoryClient.parseStewardOutput(malformed, 1765000000000L)
        assertEquals("分析完毕。", parsedBad.reply)
        assertTrue(parsedBad.actions.isEmpty())
    }

    @Test
    fun ledgerExportEngine_strictXmlValidationWithControlCharsAndEmptyAndLargeBatch() {
        val dbFactory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }

        fun assertAllXlsxXmlEntriesWellFormed(bytes: ByteArray) {
            var xmlCount = 0
            java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val data = zis.readBytes()
                    if (entry.name.endsWith(".xml") || entry.name.endsWith(".rels")) {
                        val doc = dbFactory.newDocumentBuilder().parse(java.io.ByteArrayInputStream(data))
                        assertNotNull("XML root missing for ${entry.name}", doc.documentElement)
                        xmlCount++
                    }
                    entry = zis.nextEntry
                }
            }
            assertEquals(7, xmlCount)
        }

        // 1. Empty list export must still produce strict valid OOXML .xlsx and BOM .csv
        val emptyXlsx = com.pocket.autoledger.export.LedgerExportEngine.buildXlsxBytes("空账单", emptyList())
        assertAllXlsxXmlEntriesWellFormed(emptyXlsx)
        val emptyCsv = com.pocket.autoledger.export.LedgerExportEngine.buildCsvBytes(emptyList())
        assertTrue(emptyCsv.size > 10)

        // 2. 120 bills + illegal XML 1.0 control chars (\u0000, \u000B, \u001F) + CR/LF
        val batch = (1..120).map { i ->
            com.pocket.autoledger.data.db.TransactionEntity(
                id = i.toLong(),
                amountCents = i * 105L,
                type = if (i % 5 == 0) TransactionType.INCOME.name else TransactionType.EXPENSE.name,
                categoryId = 1L,
                categoryName = "测试分类",
                merchant = "商户#$i\u0000\u000B\u001F\uFFFE\uFFFF<>&\"'",
                paymentChannel = PaymentChannel.WECHAT.name,
                paymentMethod = "零钱",
                note = "第一行\r\n第二行,含逗号",
                timestamp = 1765000000000L + i * 60_000L,
                captureSource = "MANUAL"
            )
        }
        val batchXlsx = com.pocket.autoledger.export.LedgerExportEngine.buildXlsxBytes("批量压测&<2026>", batch)
        assertAllXlsxXmlEntriesWellFormed(batchXlsx)

        val batchCsv = com.pocket.autoledger.export.LedgerExportEngine.buildCsvBytes(batch).toString(Charsets.UTF_8)
        assertTrue(batchCsv.contains("\"第一行\r\n第二行,含逗号\""))
    }

    @Test
    fun assistantPayloadCodec_resilientToCorruptedJsonAndAllStatuses() {
        val (emptyB, emptyA) = com.pocket.autoledger.ui.AssistantPayloadCodec.decode("{corrupted_json")
        assertTrue(emptyB.isEmpty())
        assertTrue(emptyA.isEmpty())
        // Unknown status must never default to actionable PENDING
        assertEquals(
            com.pocket.autoledger.ui.AssistantActionStatus.REJECTED,
            com.pocket.autoledger.ui.AssistantActionStatus.fromName("UNKNOWN_FUTURE_STATUS")
        )

        val card = com.pocket.autoledger.ui.AssistantActionCard(
            id = "c-all",
            kind = com.pocket.autoledger.classifier.StewardActionKind.UPDATE_BILLS,
            summary = "批量修改",
            status = com.pocket.autoledger.ui.AssistantActionStatus.UNDONE,
            newCategoryName = "饮品零食",
            newMerchant = "新商户",
            newNote = "新备注",
            newType = TransactionType.EXPENSE,
            newAmountCents = 2590L,
            billsToAdd = listOf(
                com.pocket.autoledger.ui.AssistantBillDraft(
                    id = "d-add",
                    amountCents = 990L,
                    type = TransactionType.EXPENSE,
                    categoryId = 3L,
                    categoryName = "日用百货",
                    merchant = "便利店",
                    channel = PaymentChannel.ALIPAY,
                    note = "矿泉水",
                    timestamp = 1765000000000L,
                    captureSource = com.pocket.autoledger.data.model.CaptureSource.AI_CHAT
                )
            )
        )
        val encoded = com.pocket.autoledger.ui.AssistantPayloadCodec.encode(emptyList(), listOf(card))
        val (_, decodedActions) = com.pocket.autoledger.ui.AssistantPayloadCodec.decode(encoded)
        assertEquals(1, decodedActions.size)
        assertEquals(com.pocket.autoledger.ui.AssistantActionStatus.UNDONE, decodedActions[0].status)
        assertEquals(2590L, decodedActions[0].newAmountCents)
        assertEquals(TransactionType.EXPENSE, decodedActions[0].newType)
        assertEquals(1, decodedActions[0].billsToAdd.size)
        assertEquals("便利店", decodedActions[0].billsToAdd[0].merchant)
    }

    @Test
    fun deduplicator_preservesDistinctMerchantsSameAmountWithin10sAndDedupsExactDuplicate() = runTest {
        val t0 = 1_765_000_000_000L

        // Helper mimicking real SQLite recent-rows lookup using referenceTimestamp
        suspend fun runPair(firstMerchant: String, firstOrder: String, secondMerchant: String, secondOrder: String, gapMs: Long) {
            val dedup = BillDeduplicator(windowMs = 20_000L)
            val savedDb = mutableListOf<com.pocket.autoledger.data.db.TransactionEntity>()

            val first = NotificationBillParser.parse(
                packageName = WeChatScreenParser.PACKAGE_NAME,
                title = "微信支付",
                text = "付款成功 ¥12.00，收款方：$firstMerchant，订单号：$firstOrder",
                nowMs = t0
            )!!
            val d1 = dedup.evaluate(
                candidate = first,
                findDbRecentList = { fp, win, refTs ->
                    savedDb.filter { it.fingerprint == fp && it.timestamp >= refTs - win }
                }
            )
            assertTrue("First bill must be accepted", d1 is DedupDecision.AcceptNew)
            val id1 = 1L
            savedDb += com.pocket.autoledger.data.db.TransactionEntity(
                id = id1,
                amountCents = first.amountCents,
                type = first.type.name,
                categoryId = 1L,
                categoryName = "日用百货",
                merchant = first.merchant,
                paymentChannel = first.channel.name,
                paymentMethod = first.paymentMethod,
                note = "",
                timestamp = first.timestamp,
                captureSource = first.source.name,
                rawSummary = first.rawSummary,
                fingerprint = first.fingerprint
            )
            dedup.markSaved(first, first.fingerprint, id1)

            val second = NotificationBillParser.parse(
                packageName = WeChatScreenParser.PACKAGE_NAME,
                title = "微信支付",
                text = "付款成功 ¥12.00，收款方：$secondMerchant，订单号：$secondOrder",
                nowMs = t0 + gapMs
            )!!
            val d2 = dedup.evaluate(
                candidate = second,
                findDbRecentList = { fp, win, refTs ->
                    savedDb.filter { it.fingerprint == fp && it.timestamp >= refTs - win }
                }
            )
            assertTrue("Distinct merchant '$secondMerchant' after '$firstMerchant' (${gapMs}ms) must be accepted, got $d2", d2 is DedupDecision.AcceptNew)
            val id2 = 2L
            savedDb += com.pocket.autoledger.data.db.TransactionEntity(
                id = id2,
                amountCents = second.amountCents,
                type = second.type.name,
                categoryId = 1L,
                categoryName = "日用百货",
                merchant = second.merchant,
                paymentChannel = second.channel.name,
                paymentMethod = second.paymentMethod,
                note = "",
                timestamp = second.timestamp,
                captureSource = second.source.name,
                rawSummary = second.rawSummary,
                fingerprint = second.fingerprint
            )
            dedup.markSaved(second, second.fingerprint, id2)

            // Redelivering the FIRST order must still be dropped as duplicate even after the second distinct order arrived!
            val redeliverFirst = first.copy(timestamp = t0 + gapMs + 2_000L)
            val d3 = dedup.evaluate(
                candidate = redeliverFirst,
                findDbRecentList = { fp, win, refTs ->
                    savedDb.filter { it.fingerprint == fp && it.timestamp >= refTs - win }
                }
            )
            assertTrue("Redelivered first order must be dropped, got $d3", d3 is DedupDecision.DropDuplicate)
            assertEquals(2, savedDb.size)
            assertEquals(2400L, savedDb.sumOf { it.amountCents })
        }

        // 1. 青禾书店 -> 星河超市 (10s apart & exact 20.000s boundary)
        runPair("青禾书店", "WX20261208001", "星河超市", "WX20261208002", 10_000L)
        runPair("青禾书店", "WX20261208001", "星河超市", "WX20261208002", 20_000L)
        // 2. Swapped order: 星河超市 -> 青禾书店 (10s apart)
        runPair("星河超市", "WX20261208002", "青禾书店", "WX20261208001", 10_000L)
        // 3. Same merchant, explicitly different order IDs (10s apart) -> both accepted
        runPair("青禾书店", "WX20261208001", "青禾书店", "WX20261208002", 10_000L)

        // 4. Different merchants WITHOUT order numbers (10s apart) -> still both accepted!
        val dedupNoOrder = BillDeduplicator(windowMs = 20_000L)
        val a = BillCandidate(1200L, TransactionType.EXPENSE, "青禾书店", PaymentChannel.WECHAT, timestamp = t0, source = CaptureSource.NOTIFICATION)
        val b = BillCandidate(1200L, TransactionType.EXPENSE, "星河超市", PaymentChannel.WECHAT, timestamp = t0 + 10_000L, source = CaptureSource.NOTIFICATION)
        assertTrue(dedupNoOrder.evaluate(a) is DedupDecision.AcceptNew)
        assertTrue(dedupNoOrder.evaluate(b) is DedupDecision.AcceptNew)

        // 5. Same merchant WITHOUT order numbers: 20.000s -> DropDuplicate, 20.001s -> AcceptNew
        val dedupBoundary = BillDeduplicator(windowMs = 20_000L)
        assertTrue(dedupBoundary.evaluate(a) is DedupDecision.AcceptNew)
        assertTrue(dedupBoundary.evaluate(a.copy(timestamp = t0 + 20_000L)) is DedupDecision.DropDuplicate)
        assertTrue(dedupBoundary.evaluate(a.copy(timestamp = t0 + 20_001L)) is DedupDecision.AcceptNew)

        // 6. Plain English "Order payment successful" must NOT manufacture a fake order token "payment"
        assertNull(BillDeduplicator.extractOrderToken("Order payment successful"))
        assertEquals("wx20261208001", BillDeduplicator.extractOrderToken("付款成功，订单号：WX20261208001"))

        // 7. Reverse-order delivery (t0 + 10s then t0) for same bill must STILL deduplicate!
        val dedupReverse = BillDeduplicator(windowMs = 20_000L)
        assertTrue(dedupReverse.evaluate(a.copy(timestamp = t0 + 10_000L)) is DedupDecision.AcceptNew)
        assertTrue(dedupReverse.evaluate(a.copy(timestamp = t0)) is DedupDecision.DropDuplicate)

        // 8. Ignoring order WX0001 at 青禾书店 must NOT suppress distinct order WX0002 at 青禾书店
        val dedupIgnore = BillDeduplicator(windowMs = 20_000L)
        val ord1 = a.copy(rawSummary = "付款12.00元 收款方:青禾书店 订单号:WX0001")
        val ord2 = a.copy(timestamp = t0 + 5_000L, rawSummary = "付款12.00元 收款方:青禾书店 订单号:WX0002")
        assertTrue(dedupIgnore.evaluate(ord1) is DedupDecision.AcceptNew)
        dedupIgnore.markIgnored(ord1)
        assertTrue(dedupIgnore.evaluate(ord1.copy(timestamp = t0 + 3_000L)) is DedupDecision.DropDuplicate)
        assertTrue(dedupIgnore.evaluate(ord2) is DedupDecision.AcceptNew)
    }

    @Test
    fun `dual partner audit hardening - cold cache order dedup, distinct branches, token filtering, priority, and rollback`() = runTest {
        val t0 = 1_765_000_000_000L

        // 1. Cold-cache (brand new BillDeduplicator instance) 22s redelivery of explicit order MUST drop via DB lookup!
        val firstOrd = BillCandidate(
            amountCents = 1200L,
            type = TransactionType.EXPENSE,
            merchant = "青禾书店",
            channel = PaymentChannel.WECHAT,
            timestamp = t0,
            source = CaptureSource.NOTIFICATION,
            rawSummary = "微信支付 12.00元 收款方:青禾书店 交易单号:WX20261208999"
        )
        val persistedRow = com.pocket.autoledger.data.db.TransactionEntity(
            id = 101L,
            amountCents = firstOrd.amountCents,
            type = firstOrd.type.name,
            categoryId = 1L,
            categoryName = "购物",
            merchant = firstOrd.merchant,
            paymentChannel = firstOrd.channel.name,
            paymentMethod = "零钱",
            timestamp = firstOrd.timestamp,
            captureSource = firstOrd.source.name,
            rawSummary = firstOrd.rawSummary,
            fingerprint = firstOrd.fingerprint
        )
        val coldDedup = BillDeduplicator(windowMs = 20_000L, repeatScreenWindowMs = 120_000L)
        val redeliverAt22s = firstOrd.copy(timestamp = t0 + 22_000L)
        val coldDecision = coldDedup.evaluate(
            candidate = redeliverAt22s,
            findDbRecentList = { fp, win, refTs ->
                // Simulate real symmetric SQL window: [refTs - win, refTs + win]
                listOf(persistedRow).filter {
                    it.fingerprint == fp && it.timestamp in (refTs - win)..(refTs + win)
                }
            }
        )
        assertTrue("Cold-cache 22s explicit-order redelivery must drop, got $coldDecision", coldDecision is DedupDecision.DropDuplicate)

        // 2. Distinct store branches with same amount within 10s must BOTH be accepted!
        val branchDedup = BillDeduplicator(windowMs = 20_000L)
        val branchA = BillCandidate(1200L, TransactionType.EXPENSE, "瑞幸咖啡(东门店)", PaymentChannel.WECHAT, timestamp = t0, source = CaptureSource.NOTIFICATION)
        val branchB = BillCandidate(1200L, TransactionType.EXPENSE, "瑞幸咖啡(西门店)", PaymentChannel.WECHAT, timestamp = t0 + 10_000L, source = CaptureSource.NOTIFICATION)
        assertTrue(branchDedup.evaluate(branchA) is DedupDecision.AcceptNew)
        assertTrue("Distinct branches must not merge", branchDedup.evaluate(branchB) is DedupDecision.AcceptNew)

        // 3. Order token extraction rejects dates, decimals (incl. long backtracking cases), short 4-digit tails, substring 'preorder id',
        //    preserves short alphanumeric IDs (AB123/AB124), and iterates past invalid first match
        assertNull(BillDeduplicator.extractOrderToken("订单号：2026-12-08"))
        assertNull(BillDeduplicator.extractOrderToken("单号:1234.56"))
        assertNull(BillDeduplicator.extractOrderToken("参考号:1234567.89"))
        assertNull(BillDeduplicator.extractOrderToken("参考号:1234567.01"))
        assertNull(BillDeduplicator.extractOrderToken("单号:1234"))
        assertNull(BillDeduplicator.extractOrderToken("preorder id: AB123456"))
        assertEquals("ab123", BillDeduplicator.extractOrderToken("订单号:AB123"))
        assertEquals("wx0001", BillDeduplicator.extractOrderToken("订单号:unknown 交易单号:WX0001"))
        assertEquals("202612080001", BillDeduplicator.extractOrderToken("交易号:202612080001"))
        assertEquals("abc12345", BillDeduplicator.extractOrderToken("银行参考号:ABC12345"))

        // 3.5. Short distinct alphanumeric orders (AB123 vs AB124) at same merchant within 10s must BOTH be accepted
        val shortOrdDedup = BillDeduplicator(windowMs = 20_000L)
        val short1 = BillCandidate(1200L, TransactionType.EXPENSE, "青禾书店", PaymentChannel.WECHAT, timestamp = t0, source = CaptureSource.NOTIFICATION, rawSummary = "付款12元 订单号:AB123")
        val short2 = BillCandidate(1200L, TransactionType.EXPENSE, "青禾书店", PaymentChannel.WECHAT, timestamp = t0 + 10_000L, source = CaptureSource.NOTIFICATION, rawSummary = "付款12元 订单号:AB124")
        assertTrue(shortOrdDedup.evaluate(short1) is DedupDecision.AcceptNew)
        assertTrue("Distinct short alphanumeric orders must both be kept", shortOrdDedup.evaluate(short2) is DedupDecision.AcceptNew)

        // 4. Exact explicit order match takes priority over a newer orderless entry when incoming merchant is generic!
        val priorityDedup = BillDeduplicator(windowMs = 20_000L)
        val entryA = BillCandidate(
            amountCents = 1200L,
            type = TransactionType.EXPENSE,
            merchant = "青禾书店",
            channel = PaymentChannel.WECHAT,
            paymentMethod = "",
            timestamp = t0,
            source = CaptureSource.NOTIFICATION,
            rawSummary = "付款12.00元 收款方:青禾书店 订单号:WX777888"
        )
        val entryB = BillCandidate(
            amountCents = 1200L,
            type = TransactionType.EXPENSE,
            merchant = "星河超市",
            channel = PaymentChannel.WECHAT,
            paymentMethod = "",
            timestamp = t0 + 2_000L,
            source = CaptureSource.NOTIFICATION,
            rawSummary = "付款12.00元 收款方:星河超市"
        )
        assertTrue(priorityDedup.evaluate(entryA) is DedupDecision.AcceptNew)
        priorityDedup.markSaved(entryA, entryA.fingerprint, 501L)
        assertTrue(priorityDedup.evaluate(entryB) is DedupDecision.AcceptNew)
        priorityDedup.markSaved(entryB, entryB.fingerprint, 502L)

        val genericWithOrderA = BillCandidate(
            amountCents = 1200L,
            type = TransactionType.EXPENSE,
            merchant = "微信支付",
            channel = PaymentChannel.WECHAT,
            paymentMethod = "招商银行储蓄卡(8888)",
            timestamp = t0 + 4_000L,
            source = CaptureSource.NOTIFICATION,
            rawSummary = "微信支付成功 订单号:WX777888"
        )
        val prioDecision = priorityDedup.evaluate(genericWithOrderA)
        assertTrue("Expected MergeIntoExisting for order A, got $prioDecision", prioDecision is DedupDecision.MergeIntoExisting)
        assertEquals(501L, (prioDecision as DedupDecision.MergeIntoExisting).existingTransactionId)

        // 5. Failed pre-insert save followed by releasePending MUST allow immediate retry as AcceptNew!
        val rollbackDedup = BillDeduplicator(windowMs = 20_000L)
        val screenBill = BillCandidate(
            amountCents = 2500L,
            type = TransactionType.EXPENSE,
            merchant = "全家便利店",
            channel = PaymentChannel.ALIPAY,
            timestamp = t0,
            source = CaptureSource.ACCESSIBILITY,
            rawSummary = "支付宝付款成功 25.00元 全家便利店"
        )
        assertTrue(rollbackDedup.evaluate(screenBill) is DedupDecision.AcceptNew)
        rollbackDedup.releasePending(screenBill)
        assertTrue(
            "Retry after releasePending must be accepted",
            rollbackDedup.evaluate(screenBill.copy(timestamp = t0 + 500L)) is DedupDecision.AcceptNew
        )
    }

    @Test
    fun doushengshengBankCardPayment_parsesScreenWechatBankAlertSmsAndCrossMerges() = runTest {
        val t0 = 1_765_000_000_000L

        // 1. 抖省省 bank-card payment result ("购买成功" + "团购实付" + short bank card + "去使用" + ad feed below)
        val dssBankNodes = listOf(
            "购买成功",
            "团购实付",
            "¥19.90",
            "收款方",
            "霸王茶姬(高新店)",
            "支付方式",
            "招行储蓄卡(1234)",
            "去使用",
            "查看订单",
            "¥89.00",
            "7折",
            "半年售1.4万+"
        )
        val screenCandidate = EcommerceScreenParser.parse("com.ss.android.ugc.lifeservices", dssBankNodes, nowMs = t0)
        assertNotNull("抖省省银行卡购买成功页应被识别", screenCandidate)
        assertEquals(1990L, screenCandidate!!.amountCents)
        assertEquals(PaymentChannel.DOUYIN, screenCandidate.channel)
        assertEquals("霸王茶姬(高新店)", screenCandidate.merchant)
        assertEquals("招行储蓄卡(1234)", screenCandidate.paymentMethod)

        // 2. WeChat Bank Official Account debit alert (e.g. 招商银行公众号提醒 武汉合众易宝/抖音支付)
        val wechatBankAlert = NotificationBillParser.parse(
            packageName = WeChatScreenParser.PACKAGE_NAME,
            title = "招商银行",
            text = "交易提醒：您尾号1234的储蓄卡在武汉合众易宝快捷支付人民币19.90元，可用余额5200.00元",
            nowMs = t0 + 2_000L
        )
        assertNotNull("微信公众号银行动账提醒应被识别", wechatBankAlert)
        assertEquals(1990L, wechatBankAlert!!.amountCents)
        assertEquals(PaymentChannel.DOUYIN, wechatBankAlert.channel)
        assertEquals("招商银行储蓄卡(1234)", wechatBankAlert.paymentMethod)

        // 3. Normal WeChat friend chat mentioning a bank must NEVER false-trigger!
        val normalFriendChat = NotificationBillParser.parse(
            packageName = WeChatScreenParser.PACKAGE_NAME,
            title = "张三",
            text = "我刚用招商银行转了19.90元给你",
            nowMs = t0 + 3_000L
        )
        assertNull("普通好友微信聊天不得误触发记账", normalFriendChat)

        // 4. Bank SMS without '元' suffix on Huawei/Honor/OPPO SMS package
        val bankSmsNoYuan = NotificationBillParser.parse(
            packageName = "com.huawei.mms",
            title = "95533",
            text = "您尾号5678的储蓄卡12月08日20:40快捷支付支出19.90，可用余额5200.00",
            nowMs = t0 + 4_000L
        )
        assertNotNull("无'元'后缀的银行快捷支付短信应被识别", bankSmsNoYuan)
        assertEquals(1990L, bankSmsNoYuan!!.amountCents)
        assertEquals(PaymentChannel.BANK, bankSmsNoYuan.channel)
        assertEquals("银行卡储蓄卡(5678)", bankSmsNoYuan.paymentMethod)

        // 5. Cross-source dedup: WeChat bank alert (武汉合众易宝) followed by 抖省省 screen (霸王茶姬) merges into ONE bill!
        val dedup = BillDeduplicator(windowMs = 20_000L)
        assertTrue(dedup.evaluate(wechatBankAlert.copy(timestamp = t0)) is DedupDecision.AcceptNew)
        dedup.markSaved(wechatBankAlert.copy(timestamp = t0), wechatBankAlert.fingerprint, 701L)
        val mergeDecision = dedup.evaluate(screenCandidate.copy(timestamp = t0 + 2_000L))
        assertTrue("Expected MergeIntoExisting, got $mergeDecision", mergeDecision is DedupDecision.MergeIntoExisting)
        assertEquals("霸王茶姬(高新店)", (mergeDecision as DedupDecision.MergeIntoExisting).betterMerchant)
    }

    @Test
    fun dynamicRuleEngineAndUnmatchedAiFallback_closedLoopVerification() {
        val t0 = 1_765_000_000_000L
        try {
            // 1. Load custom hot-updated JSON rule pack for a brand-new regional bank & brand-new niche app
            val customJson = """
                {
                  "version": 3,
                  "updatedAt": "2026-12-08",
                  "extraEcommercePackages": { "com.niche.coffee.app": "OTHER" },
                  "genericMerchantNames": ["某清算机构"],
                  "notificationRules": [
                    {
                      "id": "custom_rural_bank",
                      "name": "江南农商行扣款",
                      "packagePatterns": ["mms", "com.jnrcb.bank"],
                      "mustContainAny": ["江南农商行"],
                      "mustContainActionAny": ["支出", "消费", "扣款"],
                      "excludeAny": ["验证码", "失败"],
                      "type": "EXPENSE",
                      "channel": "BANK",
                      "defaultMerchant": "江南农商行消费",
                      "defaultMethod": "江南农商行储蓄卡",
                      "enabled": true
                    }
                  ],
                  "screenRules": [
                    {
                      "id": "custom_niche_coffee",
                      "name": "小众咖啡下单大成功",
                      "packageNames": ["com.niche.coffee.app"],
                      "triggerAny": ["下单大成功"],
                      "guardNone": ["确认订单", "立即支付"],
                      "cutoffMarkers": ["猜你喜欢", "查看订单"],
                      "amountHints": ["实付"],
                      "channel": "OTHER",
                      "defaultMerchant": "小众手冲咖啡",
                      "defaultMethod": "快捷银行卡",
                      "enabled": true
                    }
                  ]
                }
            """.trimIndent()

            val loadRes = DynamicRuleEngine.loadForTesting(customJson)
            assertTrue("Rule pack JSON should load cleanly", loadRes.isSuccess)
            assertEquals(3, loadRes.getOrThrow().version)
            assertTrue(EcommerceScreenParser.isSupportedPackage("com.niche.coffee.app"))
            assertTrue(com.pocket.autoledger.data.repository.LedgerRepository.isGenericMerchant("某清算机构"))

            // 1a. Dynamic notification rule matches brand-new regional bank without touching Kotlin code
            val bankBill = DynamicRuleEngine.matchNotification(
                packageName = "com.android.mms",
                title = "江南农商行",
                text = "您尾号9988卡12月08日快捷支出人民币32.50元，余额1000.00元",
                nowMs = t0
            )
            assertNotNull(bankBill)
            assertEquals(3250L, bankBill!!.amountCents)
            assertEquals(PaymentChannel.BANK, bankBill.channel)

            // 1b. Dynamic screen rule matches brand-new app & custom trigger phrase
            val nicheScreenBill = DynamicRuleEngine.matchScreen(
                packageName = "com.niche.coffee.app",
                rawTexts = listOf("下单大成功", "实付", "¥28.00", "收款方", "山野手冲馆", "招商银行储蓄卡(4321)", "查看订单", "¥99.00"),
                nowMs = t0
            )
            assertNotNull(nicheScreenBill)
            assertEquals(2800L, nicheScreenBill!!.amountCents)
            assertEquals("山野手冲馆", nicheScreenBill.merchant)
            assertEquals("招商银行储蓄卡(4321)", nicheScreenBill.paymentMethod)

            // 2. UnmatchedBillAiFallback pre-filter, privacy masking, rate limit, and JSON parsing
            val fallback = UnmatchedBillAiFallback(minCooldownMs = 10_000L, hashTtlMs = 300_000L)

            val goodPre = fallback.evaluatePreFilter(
                packageName = "com.unknown.wallet",
                rawText = "扣款提醒：您手机号138 1234 5678绑定的6222 0212 3456 7890储蓄卡在星尘烘焙坊快捷支付36.80元，余额500.00元",
                source = CaptureSource.NOTIFICATION
            )
            assertTrue("Real unmatched debit notification must qualify", goodPre.qualified)
            assertTrue("Score should be >= 75, got ${goodPre.score}", goodPre.score >= 75)
            assertFalse("Spaced phone must be masked", goodPre.sanitizedText.contains("138 1234 5678"))
            assertFalse("Spaced card number must be masked", goodPre.sanitizedText.contains("6222 0212 3456 7890"))
            assertTrue("Last 4 digits preserved", goodPre.sanitizedText.contains("7890"))

            // Reject OTP, promo, friend chat (even if friend mentions 尾号/抖音支付/快捷支付!), and checkout screen
            assertFalse(fallback.evaluatePreFilter("com.android.mms", "您的验证码884210，付款36.80元请勿泄露", CaptureSource.NOTIFICATION).qualified)
            assertFalse(
                fallback.evaluatePreFilter(
                    WeChatScreenParser.PACKAGE_NAME,
                    "老王 我刚用尾号1234在抖音支付快捷支付了36.80元",
                    CaptureSource.NOTIFICATION,
                    notificationTitle = "老王"
                ).qualified
            )
            assertNull(
                "WeChat friend chat mentioning 抖音支付/快捷支付 must NOT match dynamic rule",
                DynamicRuleEngine.matchNotification(
                    packageName = WeChatScreenParser.PACKAGE_NAME,
                    title = "老王",
                    text = "我刚用尾号1234在抖音支付快捷支付36.80元"
                )
            )
            assertFalse(fallback.evaluatePreFilter("com.ss.android.ugc.lifeservices", "确认订单 实付 ¥36.80 立即支付", CaptureSource.ACCESSIBILITY).qualified)

            // Rate limiter: atomic single-flight + cooldown + hash dedup
            assertTrue(fallback.tryAcquireSlot("com.unknown.wallet", goodPre.sanitizedText, monotonicNowMs = t0))
            assertFalse("Single-flight must block concurrent call", fallback.tryAcquireSlot("com.other.app", "消费12.00元", monotonicNowMs = t0 + 100L))
            fallback.releaseSlot()
            assertFalse("Same hash within TTL must block", fallback.tryAcquireSlot("com.unknown.wallet", goodPre.sanitizedText, monotonicNowMs = t0 + 15_000L))
            assertFalse("Different text within 10s cooldown must block", fallback.tryAcquireSlot("com.other.app", "扣款15.00元", monotonicNowMs = t0 + 5_000L))
            assertTrue("Different text after 10s cooldown must succeed", fallback.tryAcquireSlot("com.other.app", "扣款15.00元", monotonicNowMs = t0 + 11_000L))
            fallback.releaseSlot()

            // Strict AI JSON response parsing + amount grounding
            val parsedAi = UnmatchedBillAiFallback.parseAiBillJson(
                rawModelOutput = """```json
                    {"isBill":true,"amountYuan":36.80,"type":"EXPENSE","merchant":"星尘烘焙坊","channel":"BANK","paymentMethod":"储蓄卡(7890)","confidence":92}
                ```""",
                source = CaptureSource.NOTIFICATION,
                sanitizedText = goodPre.sanitizedText,
                nowMs = t0
            )
            assertNotNull(parsedAi)
            assertEquals(3680L, parsedAi!!.amountCents)
            assertEquals("星尘烘焙坊", parsedAi.merchant)
            assertEquals(PaymentChannel.BANK, parsedAi.channel)
            assertEquals("储蓄卡(7890)", parsedAi.paymentMethod)

            // Reject hallucinated amount (incl. card tail 7890 mistaken as amount!), blank WeChat title, non-bill, and low confidence
            assertNull(
                "Hallucinated amount not in text must be rejected",
                UnmatchedBillAiFallback.parseAiBillJson(
                    """{"isBill":true,"amountYuan":999.00,"type":"EXPENSE","merchant":"星尘烘焙坊","channel":"BANK","confidence":95}""",
                    CaptureSource.NOTIFICATION,
                    goodPre.sanitizedText
                )
            )
            assertNull(
                "Card tail digits (7890) must NOT ground a hallucinated amount",
                UnmatchedBillAiFallback.parseAiBillJson(
                    """{"isBill":true,"amountYuan":7890.00,"type":"EXPENSE","merchant":"星尘烘焙坊","channel":"BANK","confidence":95}""",
                    CaptureSource.NOTIFICATION,
                    "扣款提醒：您尾号7890储蓄卡在星尘烘焙坊快捷支付36.80元，余额500.00元"
                )
            )
            assertFalse(
                "WeChat notification with blank title must not trigger AI fallback",
                fallback.evaluatePreFilter(
                    WeChatScreenParser.PACKAGE_NAME,
                    "招商银行 快捷支付36.80元 尾号1234",
                    CaptureSource.NOTIFICATION,
                    notificationTitle = ""
                ).qualified
            )
            assertNull(UnmatchedBillAiFallback.parseAiBillJson("""{"isBill":false,"amountYuan":10.0,"confidence":99}""", CaptureSource.NOTIFICATION, "消费10.00元"))
            assertNull(UnmatchedBillAiFallback.parseAiBillJson("""{"isBill":true,"amountYuan":10.0,"confidence":45}""", CaptureSource.NOTIFICATION, "消费10.00元"))
        } finally {
            DynamicRuleEngine.resetForTesting()
        }
    }

    @Test
    fun adversarialRedTeam_blocksPhantomBillsFixesWrongAmountsAndCatchesMissedPayments() {
        val assetFile = java.io.File("src/main/assets/default_capture_rules.json")
        val assetJson = assetFile.readText(Charsets.UTF_8)
        try {
            DynamicRuleEngine.loadForTesting(assetJson).getOrThrow()
            val aiFallback = UnmatchedBillAiFallback()

            // === A. 非支付场景绝不误记（假阳性防护）===
            // 1. 微信公众号付款教程
            assertNull(WeChatScreenParser.parse(listOf("公众号", "扫码付款教程", "看到以下提示即为支付成功", "¥18.00")))
            // 2. QQ 群聊收起输入栏 / 围观他人红包
            assertNull(QQScreenParser.parse(listOf("周末拼饭群", "已收款", "¥32.00")))
            assertNull(QQScreenParser.parse(listOf("QQ红包", "小林发送的红包", "已领取1/5个，共10.00元")))
            // 3. 电商待付款 / 历史订单列表 / 取消订单 / 退款中 / 购券须知 / 猜你喜欢首行 / 直播间 / 支付帮助
            assertNull(EcommerceScreenParser.parse("com.jingdong.app.mall", listOf("下单成功", "待付款", "订单金额 ¥129.00", "立即支付 ¥129.00")))
            assertNull(EcommerceScreenParser.parse("com.taobao.taobao", listOf("全部订单", "交易成功", "南街茶店", "实付款 ¥28.00", "再买一单")))
            assertNull(EcommerceScreenParser.parse("com.xunmeng.pinduoduo", listOf("订单已取消", "订单进度", "下单成功", "订单金额 ¥39.90")))
            assertNull(EcommerceScreenParser.parse("com.sankuai.meituan", listOf("退款中", "退款进度", "支付成功", "原支付金额 ¥48.00")))
            assertNull(EcommerceScreenParser.parse("com.ss.android.ugc.lifeservices", listOf("团购券", "购券成功后可在订单中查看", "¥19.90", "立即购买")))
            assertNull(EcommerceScreenParser.parse("com.ss.android.ugc.aweme", listOf("猜你喜欢", "购买成功后自动发货", "¥9.90", "加入购物车")))
            assertNull(EcommerceScreenParser.parse("com.ss.android.ugc.aweme", listOf("直播间", "付款成功后请核对收货地址", "¥29.90", "立即购买")))
            assertNull(DynamicRuleEngine.matchScreen("com.ss.android.ugc.lifeservices", listOf("支付帮助", "如何确认支付成功？", "示例", "实付", "￥", "19.90")))
            assertNull(AlipayScreenParser.parse(listOf("转账记录", "转账成功", "¥88.00", "转账给：小林")))
            assertNull(WeChatScreenParser.parse(listOf("账单详情", "-¥68.00", "当前状态", "退款中", "商户全称", "便利店"), allowBillDetail = true))
            // 4. 通知栏营销返现 / 预授权冻结 / 转账失败 / 退款申请 / 数字人民币开通限额 / 微信群名仿冒
            val promoSms = Triple("com.android.mms", "95555", "【招商银行】抖音支付专享：单笔消费100.00元返20元。")
            assertTrue(NotificationBillParser.isExplicitlyRejected(promoSms.second, promoSms.third))
            assertNull(DynamicRuleEngine.matchNotification(promoSms.first, promoSms.second, promoSms.third))
            assertNull(NotificationBillParser.parse(promoSms.first, promoSms.second, promoSms.third))
            assertFalse(aiFallback.evaluatePreFilter(promoSms.first, "${promoSms.second} ${promoSms.third}", CaptureSource.NOTIFICATION, promoSms.second).qualified)

            assertNull(DynamicRuleEngine.matchNotification("cmb.pb", "预授权通知", "您尾号1234的信用卡通过抖音支付完成预授权，冻结人民币 100.00元。"))
            assertNull(DynamicRuleEngine.matchNotification("cn.gov.pbc.dcep", "数字人民币", "子钱包开通成功，单笔限额人民币 500.00元。"))
            assertNull(DynamicRuleEngine.matchNotification("cn.gov.pbc.dcep", "数字人民币", "预授权冻结成功，冻结金额人民币 200.00 元。"))
            assertNull(NotificationBillParser.parse("cmb.pb", "转账结果", "转账失败，交易金额19.90元。"))
            assertNull(NotificationBillParser.parse("cmb.pb", "退款申请已受理", "退款金额19.90元，款项将在3个工作日内退回。"))
            assertNull(NotificationBillParser.parse(WeChatScreenParser.PACKAGE_NAME, "微信支付拼单群", "小林：付款金额19.90元，大家先别付。"))
            assertFalse(aiFallback.evaluatePreFilter(WeChatScreenParser.PACKAGE_NAME, "银行拼单群 小林：今天消费19.90元，谁要一起拼单？", CaptureSource.NOTIFICATION, "银行拼单群").qualified)

            // === B. 金额、方向、商户、渠道零记错 ===
            // 1. 抖音支付退款 -> 必须判 INCOME（不能被动态支出规则抢走！）
            val dyRefund = DynamicRuleEngine.matchNotification("com.android.mms", "95555", "【招商银行】抖音支付退款成功，退款人民币 19.90元，已原路退回。")
                ?: NotificationBillParser.parse("com.android.mms", "95555", "【招商银行】抖音支付退款成功，退款人民币 19.90元，已原路退回。")
            assertNotNull(dyRefund)
            assertEquals(TransactionType.INCOME, dyRefund!!.type)
            assertEquals(1990L, dyRefund.amountCents)

            // 2. 抖音支付12月8日扣款 -> 必须取 19.90 而非月份 "12"！
            val dyDateDebit = DynamicRuleEngine.matchNotification("com.android.mms", "95555", "抖音支付12月8日交易提醒：您尾号1234的储蓄卡已扣款人民币 19.90元。")
            assertNotNull(dyDateDebit)
            assertEquals(1990L, dyDateDebit!!.amountCents)

            // 3. 原价 vs 实际扣款 -> 必须取 19.90
            val dyOrigVsActual = DynamicRuleEngine.matchNotification("com.android.mms", "95555", "抖音支付交易提醒：订单原价人民币 29.90 元，实际扣款人民币 19.90 元。")
            assertNotNull(dyOrigVsActual)
            assertEquals(1990L, dyOrigVsActual!!.amountCents)

            // 4. 数字人民币“可用余额为：”与“向春风书店支付19.90元”
            val dcepBal = DynamicRuleEngine.matchNotification("cn.gov.pbc.dcep", "交易提醒", "数字人民币支付成功。可用余额为：人民币 500.00元；实际扣款人民币 19.90元。")
            assertNotNull(dcepBal)
            assertEquals(1990L, dcepBal!!.amountCents)
            val dcepMerchant = DynamicRuleEngine.matchNotification("cn.gov.pbc.dcep", "数字人民币", "您已向春风书店支付19.90元，支付成功。")
            assertNotNull(dcepMerchant)
            assertEquals("春风书店", dcepMerchant!!.merchant)

            // 5. 提现到账 / 提现成功 / 余额宝转入 -> TRANSFER（不判反也不漏记）
            val withdrawDone = NotificationBillParser.parse("com.icbc", "账户通知", "本人钱包提现到账，入账人民币 80.00 元。")
            assertNotNull(withdrawDone)
            assertEquals(TransactionType.TRANSFER, withdrawDone!!.type)
            val withdrawSimple = NotificationBillParser.parse("com.icbc", "账户通知", "提现成功，金额人民币 80.00 元。")
            assertNotNull(withdrawSimple)
            assertEquals(TransactionType.TRANSFER, withdrawSimple!!.type)
            assertEquals(8000L, withdrawSimple.amountCents)

            // 6. 屏幕金额精度：实付拆分 / 实付优先订单总价 / 运费不抢实付 / 满100元减20元 / 4节点立减 / 红包不取群总额
            assertEquals(297L, EcommerceScreenParser.parse("com.ss.android.ugc.lifeservices", listOf("支付成功", "实付", "¥", "2", ".97"))?.amountCents)
            assertEquals(8000L, EcommerceScreenParser.parse("com.jingdong.app.mall", listOf("支付成功", "订单金额 ¥100.00", "立减 ¥20.00", "实付 ¥80.00"))?.amountCents)
            assertEquals(2800L, WeChatScreenParser.parse(listOf("支付成功", "实付", "28.00", "运费 ¥3.00", "收款方", "南街茶店", "完成"))?.amountCents)
            assertEquals(1800L, WeChatScreenParser.parse(listOf("支付成功", "满100元减20元", "18.00", "收款方：便利店", "完成"))?.amountCents)
            assertEquals(1200L, WeChatScreenParser.parse(listOf("支付成功", "立减优惠", "-", "¥", "0.03", "12.00", "收款方", "便利店", "完成"))?.amountCents)
            assertNull(WeChatScreenParser.parse(listOf("小陈的红包", "已存入零钱", "已领取3/5个，共20.00元")))
            assertEquals(1000L, QQScreenParser.parse(listOf("QQ红包", "我发送的红包", "已领取2/5个，剩余3.00元", "红包总额10.00元"))?.amountCents)
            assertEquals(TransactionType.EXPENSE, AlipayScreenParser.parse(listOf("支付成功", "¥18.00", "收款方", "南街茶店", "支付有礼", "去信用卡还款"))?.type)
            assertEquals(TransactionType.TRANSFER, AlipayScreenParser.parse(listOf("转账成功", "余额宝转入", "¥500.00", "完成"))?.type)
            assertEquals(TransactionType.INCOME, AlipayScreenParser.parse(listOf("账单详情", "+", "¥36.00", "收款成功", "对方账户", "小陈"), allowBillDetail = true)?.type)
            assertEquals(TransactionType.TRANSFER, AlipayScreenParser.parse(listOf("账单详情", "转入余额宝", "+¥100.00"), allowBillDetail = true)?.type)
            assertEquals(TransactionType.TRANSFER, WeChatScreenParser.parse(listOf("支付成功", "¥2000.00", "收款方", "招商银行", "信用卡还款", "完成"))?.type)
            assertEquals(PaymentChannel.WECHAT, EcommerceScreenParser.parse("com.lucky.luckyclient", listOf("支付成功", "实付 ¥12.00", "付款方式", "微信支付", "开通抖音支付享好礼"))?.channel)
            assertEquals("美团月付", EcommerceScreenParser.parse("com.sankuai.meituan", listOf("支付成功", "实付 ¥26.00", "支付方式", "美团月付", "招商银行", "绑卡享好礼"))?.paymentMethod)
            assertEquals("QQ支付", QQScreenParser.parse(listOf("支付成功", "收款方", "¥19.90", "完成"))?.merchant)

            // === C. 真实支付零漏记（假阴性修复）===
            // 1. 通知附带优惠券已使用 / 无需输入支付密码 / 不参加积分活动 / bigText 仅为免责声明
            assertEquals(1990L, NotificationBillParser.parse("com.android.mms", "95588", "尾号1234储蓄卡消费人民币 19.90 元，优惠券已使用。")?.amountCents)
            assertEquals(1990L, NotificationBillParser.parse("com.eg.android.AlipayGphone", "支付宝自动扣款通知", "免密代扣成功，扣款19.90元。本次无需输入支付密码。")?.amountCents)
            assertEquals(1990L, NotificationBillParser.parse("com.android.mms", "95555", "【招商银行】您尾号1234的储蓄卡消费19.90元，交易成功。本笔交易不参加积分活动。")?.amountCents)
            assertEquals(1990L, NotificationBillParser.parse("com.android.mms", "95588", "尾号1234储蓄卡消费人民币 19.90 元。", bigText = "温馨提示：如对此笔业务有疑问，请致电客服。")?.amountCents)

            // 2. 屏幕带单号 / 优惠后紧接实付 / 按钮在实付前 / 折扣明细 / 混合行 / 拆分“支付”+“成功” / 实付整数元 / 云闪付支付已完成 / QQ普通红包
            assertEquals(1600L, WeChatScreenParser.parse(listOf("支付成功", "收款方", "南街茶店", "¥16.00", "交易单号", "420000123456", "完成"))?.amountCents)
            assertEquals(1600L, AlipayScreenParser.parse(listOf("付款成功", "¥16.00", "收款方", "南街茶店", "订单号", "202505180123", "完成"))?.amountCents)
            assertEquals(1800L, WeChatScreenParser.parse(listOf("支付成功", "已优惠¥2.00", "¥18.00", "完成"))?.amountCents)
            assertEquals(2800L, EcommerceScreenParser.parse("com.sankuai.meituan", listOf("支付成功", "查看订单", "实付 ¥28.00", "支付方式", "美团月付"))?.amountCents)
            assertEquals(8000L, EcommerceScreenParser.parse("com.taobao.taobao", listOf("支付成功", "实付 ¥80.00", "折扣明细", "完成"))?.amountCents)
            assertEquals(1500L, EcommerceScreenParser.parse("com.ss.android.ugc.lifeservices", listOf("支付成功", "店铺：附近好店便利店", "实付 ¥15.00", "完成"))?.amountCents)
            assertEquals(2800L, EcommerceScreenParser.parse("com.ss.android.ugc.aweme", listOf("支付成功", "实付¥28.00，已立减¥2.00", "完成"))?.amountCents)
            assertEquals(3600L, EcommerceScreenParser.parse("com.unionpay", listOf("云闪付", "支付", "成功", "付款金额 ¥36.00", "付款方式", "招商银行储蓄卡(1234)", "完成"))?.amountCents)
            assertEquals(1200L, EcommerceScreenParser.parse("com.xunmeng.pinduoduo", listOf("支付成功", "实付：12", "商家：文具店", "查看订单"))?.amountCents)
            assertEquals(2680L, EcommerceScreenParser.parse("com.unionpay", listOf("支付已完成", "付款金额", "¥26.80", "付款方式", "招商银行储蓄卡(1234)", "收款方", "便利店", "完成"))?.amountCents)
            assertEquals(128L, QQScreenParser.parse(listOf("QQ红包", "普通红包", "小陈发送的红包", "1.28元", "已存入QQ钱包"))?.amountCents)
            assertEquals(1200L, QQScreenParser.parse(listOf("QQ钱包支付成功", "收款方", "南街茶店", "¥12.00", "完成"))?.amountCents)
        } finally {
            DynamicRuleEngine.resetForTesting()
        }
    }

    @Test
    fun fullFlowAudit_aiClientSafetyDynamicRulesAndCrossChannelDedup() = runTest {
        // 1. Bare domain normalization & invalid URL rejection
        assertEquals("https://api.example.com", AiCategoryClient.normalizeBaseUrl("api.example.com"))
        assertEquals("https://api.example.com/v1", AiCategoryClient.normalizeBaseUrl("api.example.com/v1/chat/completions"))
        assertEquals("http://localhost:8080", AiCategoryClient.normalizeBaseUrl("localhost:8080/"))
        assertEquals("", AiCategoryClient.normalizeBaseUrl("   "))

        // 2. Strict AI merchant classification matching (reject negated/ambiguous explanations)
        assertNull(AiCategoryClient.matchCandidateCategory("不是餐饮，应选交通", listOf("餐饮", "交通")))
        assertEquals("饮品零食", AiCategoryClient.matchCandidateCategory("「饮品零食」", listOf("餐饮美食", "饮品零食")))

        // 3. Strict SSE truncation & Steward action schema validation
        assertTrue(
            AiCategoryClient.parseStreamedBookkeepingOutputStrict(
                "已整理两笔\n${AiCategoryClient.BILLS_DELIMITER}\n[{\"amount\":18.5"
            ).isFailure
        )
        assertTrue(
            AiCategoryClient.parseStewardOutputStrict(
                "计划删除\n${AiCategoryClient.ACTIONS_DELIMITER}\n[{\"action\":\"DELETE_BILLS\",\"targetIds\":[12]"
            ).isFailure
        )
        val badSteward = AiCategoryClient.parseStewardOutput(
            "计划\n${AiCategoryClient.ACTIONS_DELIMITER}\n[" +
                """{"action":"DELETE_BILLS","targetIds":[12.9]},""" +
                """{"action":"PIN_BILLS","targetIds":[8],"pinned":"否"},""" +
                """{"action":"ADD_BILLS","bills":[{"type":"EXPENSE","amount":1e30,"merchant":"测试"}]},""" +
                """{"action":"UPDATE_BILLS","targetIds":[8],"newAmount":0.001},""" +
                """{"action":"EXPORT_BILLS","format":"CSV","scope":"LAST_30_DAYS"}""" +
                "]"
        )
        assertTrue("All malformed steward actions must be rejected", badSteward.actions.isEmpty())

        // 4. UnmatchedBillAiFallback: order-ID masking, strict explicit-paid grounding, scheduled-debit block, failure retry
        val sanitized = UnmatchedBillAiFallback.sanitizeForAi("支付成功，实付18.50元，订单号:AB12-CD34，手机138-8888-9999")
        assertFalse("Order ID must be masked before leaving device", sanitized.contains("AB12-CD34"))
        assertFalse("Phone must be masked before leaving device", sanitized.contains("8888-9999"))
        assertFalse(
            "Must NOT ground discount 20元 when explicit 实付80元 exists",
            UnmatchedBillAiFallback.isAmountGroundedInText(2000L, "支付成功，原价100元，优惠20元，实付80元")
        )
        assertTrue(
            "Must ground explicit 实付80元",
            UnmatchedBillAiFallback.isAmountGroundedInText(8000L, "支付成功，原价100元，优惠20元，实付80元")
        )
        assertFalse(
            "Must NOT match 12-digit prefix of 13-digit over-limit amount",
            UnmatchedBillAiFallback.isAmountGroundedInText(12345678901200L, "支付成功，实付￥1234567890123.90")
        )
        assertTrue(
            "Must support 8-digit amount like 99999999.99 (Issue #1)",
            UnmatchedBillAiFallback.isAmountGroundedInText(9_999_999_999L, "支付成功，实付￥99999999.99")
        )
        val fb = UnmatchedBillAiFallback(minCooldownMs = 10_000L)
        assertFalse(fb.evaluatePreFilter("cmb.pb", "明日将从银行卡扣款19.90元", CaptureSource.NOTIFICATION, "招商银行").qualified)
        assertFalse(fb.evaluatePreFilter(WeChatScreenParser.PACKAGE_NAME, "银行同事 银行卡扣款19.90元", CaptureSource.NOTIFICATION, "银行同事").qualified)
        assertTrue(fb.evaluatePreFilter("com.etc.assistant", "高速通行扣费成功，实际扣除23.50元，卡号6222 0210 0112 3456 789，剩余余额300.00元", CaptureSource.NOTIFICATION, "ETC助手").qualified)
        assertTrue(fb.evaluatePreFilter("com.xiaohongshu.mall", "退款申请已完成，退款19.90元已到账", CaptureSource.NOTIFICATION, "小红书商城").qualified)
        assertTrue(fb.tryAcquireSlot("pkg.a", "text", 1_000L))
        fb.releaseSlot("pkg.a", "text", keepDedup = false)
        assertTrue("Transient failure should allow retry after cooldown", fb.tryAcquireSlot("pkg.a", "text", 12_000L))
        fb.releaseSlot("pkg.a", "text", keepDedup = true)

        // 5. DynamicRuleEngine: schema validation, actual-paid boundary, income screen rules, built-in Douyin & DCEP rules
        val assetJson = java.io.File("src/main/assets/default_capture_rules.json").readText(Charsets.UTF_8)
        try {
            DynamicRuleEngine.loadForTesting(assetJson).getOrThrow()
            assertEquals(3850L, DynamicRuleEngine.matchNotification("com.android.mms", "招商银行", "您尾号8812的储蓄卡在合众易宝(抖音支付)快捷支付38.50元，余额1200.00元")?.amountCents)
            assertEquals(1990L, DynamicRuleEngine.matchNotification("cn.gov.pbc.dcep", "数字人民币", "您已向春风书店支付19.90元，当前可用余额为：人民币500.00元")?.amountCents)
            assertEquals(9500L, DynamicRuleEngine.matchNotification("com.android.mms", "95555", "合众易宝消费100元立减5元，实际扣款95元")?.amountCents)
            assertNull(DynamicRuleEngine.matchNotification("com.android.mms", "95555", "合众易宝扣款通知，实际扣款 1234567890123.90 元"))
            assertEquals(9_999_999_900L, DynamicRuleEngine.matchNotification("com.android.mms", "95555", "合众易宝扣款通知，实际扣款 99999999.00 元")?.amountCents)
            assertTrue(DynamicRuleEngine.parseRulePackJson("""{"error":"unavailable"}""", requireRulePackSchema = true).isFailure)
            assertTrue(DynamicRuleEngine.parseRulePackJson("""{"notificationRules":{}}""", requireRulePackSchema = true).isFailure)

            // Custom INCOME screen rule preserves TransactionType.INCOME
            DynamicRuleEngine.loadForTesting(
                """{"version":2,"screenRules":[{"id":"s_inc","name":"收款页","packageNames":["com.demo.pay"],"triggerAny":["收款成功"],"type":"INCOME","channel":"OTHER","defaultMerchant":"收款","enabled":true}]}"""
            ).getOrThrow()
            val incScreen = DynamicRuleEngine.matchScreen("com.demo.pay", listOf("收款成功", "实付 ¥12.00"))
            assertNotNull(incScreen)
            assertEquals(TransactionType.INCOME, incScreen!!.type)

            // 6. Cross-channel dedup: clearing-house merchant & cross-namespace order IDs merge cleanly
            val now = 1_765_200_000_000L
            val dssScreen = BillCandidate(
                amountCents = 3850L,
                type = TransactionType.EXPENSE,
                merchant = "蜜雪冰城(万达店)",
                channel = PaymentChannel.DOUYIN,
                paymentMethod = "抖音支付",
                timestamp = now,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = "抖省省 订单号：DY998877 实付38.50"
            )
            val bankSms = BillCandidate(
                amountCents = 3850L,
                type = TransactionType.EXPENSE,
                merchant = "合众易宝(抖音支付)",
                channel = PaymentChannel.BANK,
                paymentMethod = "招商银行储蓄卡(8812)",
                timestamp = now + 3_000L,
                source = CaptureSource.NOTIFICATION,
                rawSummary = "招商银行 银行参考号：BK112233 合众易宝快捷支付38.50元"
            )
            assertTrue(
                "Douyin screen + Bank clearing SMS with cross-namespace IDs must match as same bill",
                BillDeduplicator.isLikelySameBill(
                    existingChannel = dssScreen.channel,
                    existingType = dssScreen.type,
                    existingAmountCents = dssScreen.amountCents,
                    existingMerchant = dssScreen.merchant,
                    existingRawSummary = dssScreen.rawSummary,
                    incoming = bankSms
                )
            )
        } finally {
            DynamicRuleEngine.resetForTesting()
        }
    }

    @Test
    fun round2BlindSpotAudit_ocrExportDynamicRefundAndAiJsonNulls() = runTest {
        // 1. UniversalOcrBillParser: pending orders, tutorial articles, actual-paid priority, buyer "商家已收款", withdraw transfer, plain chat quote
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("下单成功", "待付款", "支付金额", "¥89.00", "立即支付"), strictPaymentContext = true))
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("公众号文章", "教你如何查看支付成功记录", "点击账单即可看到¥128.00", "点赞", "在看"), strictPaymentContext = true))
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("小林", "这个耳机卖 ¥299.00", "按住 说话"), strictPaymentContext = false))
        assertEquals(6800L, com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("支付成功", "订单金额", "¥100.00", "实付", "¥68.00"), strictPaymentContext = true)?.amountCents)
        assertEquals(6800L, com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("支付成功", "支付金额", "账户余额 ¥900.00", "实付", "¥68.00"), strictPaymentContext = true)?.amountCents)
        assertEquals(TransactionType.EXPENSE, com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("支付成功", "实付 ¥60.00", "收款方：青禾咖啡", "商家已收款"), strictPaymentContext = true)?.type)
        assertEquals(TransactionType.TRANSFER, com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("提现成功", "已到账", "交易金额", "¥200.00", "已完成"), strictPaymentContext = true)?.type)
        assertEquals(1800L, com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("退款成功", "¥18.00"), strictPaymentContext = true)?.amountCents)
        assertEquals(2600L, com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("商家收款凭证", "订单详情", "支付成功", "实付", "¥26.00"), strictPaymentContext = true)?.amountCents)

        // 2. LedgerExportEngine: CSV formula protection + OOXML _xHHHH_ escaping
        assertEquals("'=1+1", com.pocket.autoledger.export.LedgerExportEngine.csvEscape("=1+1"))
        assertEquals("'+8613800138000", com.pocket.autoledger.export.LedgerExportEngine.csvEscape("+8613800138000"))
        val xlsxBytes = com.pocket.autoledger.export.LedgerExportEngine.buildXlsxBytes(
            "测试",
            listOf(
                com.pocket.autoledger.data.db.TransactionEntity(
                    id = 1L,
                    amountCents = 1200L,
                    type = TransactionType.EXPENSE.name,
                    categoryId = 1L,
                    categoryName = "餐饮美食",
                    merchant = "青禾书店",
                    paymentChannel = PaymentChannel.WECHAT.name,
                    note = "批次_x0041_",
                    timestamp = 1_765_200_000_000L,
                    captureSource = CaptureSource.MANUAL.name
                )
            )
        )
        assertTrue(xlsxBytes.size > 100)
        // Verify sheet1.xml escaped _x0041_ to _x005F_x0041_
        var sheet1Xml = ""
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(xlsxBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "xl/worksheets/sheet1.xml") {
                    sheet1Xml = zis.readBytes().toString(Charsets.UTF_8)
                    break
                }
                entry = zis.nextEntry
            }
        }
        assertTrue("XLSX must escape _xHHHH_ literal sequence", sheet1Xml.contains("批次_x005F_x0041_"))

        // 3. AiCategoryClient: explicit JSON null must NOT become literal "null", empty suffix after delimiter fails strict check, malformed targetIds batch rejected
        val nullUpdate = AiCategoryClient.parseStewardOutput(
            "改备注\n${AiCategoryClient.ACTIONS_DELIMITER}\n" +
                """[{"action":"UPDATE_BILLS","targetIds":[12],"newCategory":null,"newMerchant":null,"newNote":"报销"}]"""
        )
        assertEquals(1, nullUpdate.actions.size)
        assertEquals("", nullUpdate.actions[0].newCategoryName)
        assertEquals("", nullUpdate.actions[0].newMerchant)
        assertEquals("报销", nullUpdate.actions[0].newNote)
        assertTrue(AiCategoryClient.parseStewardOutputStrict("已整理\n${AiCategoryClient.ACTIONS_DELIMITER}").isFailure)
        val partialBadIds = AiCategoryClient.parseStewardOutput(
            "删除两笔\n${AiCategoryClient.ACTIONS_DELIMITER}\n" +
                """[{"action":"DELETE_BILLS","targetIds":[12,"#15"]}]"""
        )
        assertTrue("Partially malformed targetIds batch must be rejected", partialBadIds.actions.isEmpty())

        // 4. UnmatchedBillAiFallback: reject COD "下单成功 货到付款", strip parenthesized balance, ground "支付金额"
        val fb = UnmatchedBillAiFallback()
        assertFalse(fb.evaluatePreFilter("com.shop", "下单成功，商户：某店，交易金额100.00元，货到付款", CaptureSource.NOTIFICATION, "订单通知").qualified)
        assertFalse(UnmatchedBillAiFallback.isAmountGroundedInText(60000L, "支付成功，商户：某店，支付金额80.00元，原价100.00元，账户余额（人民币）：600.00元"))
        assertFalse(UnmatchedBillAiFallback.isAmountGroundedInText(10000L, "支付成功，商户：某店，支付金额80.00元，原价100.00元，账户余额（人民币）：600.00元"))
        assertTrue(UnmatchedBillAiFallback.isAmountGroundedInText(8000L, "支付成功，商户：某店，支付金额80.00元，原价100.00元，账户余额（人民币）：600.00元"))

        // 5. DynamicRuleEngine: partial refund rule honors refund amount (not original 实付), bigText veto blocks text fallback, null section rejected
        try {
            DynamicRuleEngine.loadForTesting(
                """{"version":2,"notificationRules":[{"id":"refund","packagePatterns":["com.shop"],"mustContainAny":["退款成功"],"type":"INCOME","channel":"OTHER","amountRegex":"退款金额([0-9.]+)元","enabled":true},{"id":"pay","packagePatterns":["com.bank"],"mustContainAny":["交易提醒"],"type":"EXPENSE","channel":"BANK","enabled":true}]}"""
            ).getOrThrow()
            val partialRefund = DynamicRuleEngine.matchNotification("com.shop", "", "退款成功，原订单实付100.00元，本次退款金额20.00元")
            assertEquals(2000L, partialRefund?.amountCents)
            assertNull(DynamicRuleEngine.matchNotification("com.bank", "交易提醒", "消费¥80.00", "本次为预授权，冻结金额¥80.00"))
            assertTrue(DynamicRuleEngine.parseRulePackJson("""{"notificationRules":null}""", requireRulePackSchema = true).isFailure)
        } finally {
            DynamicRuleEngine.resetForTesting()
        }
    }

    @Test
    fun round3Convergence_thousandsCommaDeliveryVetoPartialRefundAndCrossSystemIds() = runTest {
        // 1. Ecommerce thousands-separator actual-paid ("实付¥3,299.00" MUST be 329900 cents, NEVER 300!)
        assertEquals(329900L, EcommerceScreenParser.parse("com.jingdong.app.mall", listOf("支付成功", "实付¥3,299.00", "查看订单"))?.amountCents)
        assertEquals(129900L, EcommerceScreenParser.parse("com.taobao.taobao", listOf("支付成功", "实付：1,299.00", "完成"))?.amountCents)

        // 2. Alipay closed/unpaid detail & WeChat payer-reopened transfer / old claimed red packet
        assertNull(AlipayScreenParser.parse(listOf("账单详情", "交易关闭", "¥28.00", "商品说明", "测试"), allowBillDetail = true))
        assertNull(WeChatScreenParser.parse(listOf("已收款", "¥50.00", "转账时间", "2026-12-08", "收款时间", "2026-12-08")))
        assertNull(WeChatScreenParser.parse(listOf("小林的红包", "已领取3/5个，共20.00元")))

        // 3. Notification: delivery progress veto, future auto-renew veto, "收款方" on payment stays EXPENSE, "收到消费退款" is INCOME
        assertNull(NotificationBillParser.parse("com.sankuai.meituan", "美团外卖", "骑手已取餐正在配送中，本单实付28.50元预计15分钟送达。"))
        assertNull(NotificationBillParser.parse("com.eg.android.AlipayGphone", "支付宝提醒", "自动续费提醒：将于明日自动扣款15.00元。"))
        assertEquals(TransactionType.EXPENSE, NotificationBillParser.parse("com.eg.android.AlipayGphone", "付款成功", "付款金额：18.00元，收款方：便利店")?.type)
        assertEquals(TransactionType.INCOME, NotificationBillParser.parse("com.android.mms", "95555", "您尾号1234的信用卡收到一笔消费退款人民币28.00元")?.type)

        // 4. UniversalOcrBillParser: reject unpaid checkout even in manual mode, reject bill detail in strict mode, bottom bubble direction
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("待付款", "订单金额 ¥59.90", "立即支付"), strictPaymentContext = false))
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("账单详情", "-¥26.00", "当前状态", "支付成功"), strictPaymentContext = true))
        val bottomTransfer = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
            listOf("小林", "¥30.00", "已收款", "微信转账", "¥80.00", "已被接收", "微信转账", "按住 说话"),
            strictPaymentContext = false
        )
        assertEquals(8000L, bottomTransfer?.amountCents)
        assertEquals(TransactionType.EXPENSE, bottomTransfer?.type)

        // 5. UnmatchedBillAiFallback: partial refund grounds refund amount (20.00), rejects original paid (100.00)
        val partialRefundText = "退款成功，本次退款 20.00 元，原订单实付 100.00 元，已原路退回"
        assertTrue(UnmatchedBillAiFallback.isAmountGroundedInText(2000L, partialRefundText))
        assertFalse(UnmatchedBillAiFallback.isAmountGroundedInText(10000L, partialRefundText))

        // 6. BillDeduplicator: Meituan 订单号 + WeChat 交易单号 cross-system merge; consecutive "今日第1笔/第2笔" stay separate
        val now = 1_765_200_000_000L
        val mtScreen = BillCandidate(2990L, TransactionType.EXPENSE, "南街茶店", PaymentChannel.MEITUAN, "微信支付", now, CaptureSource.ACCESSIBILITY, "订单号：MT123456")
        val wxNotif = BillCandidate(2990L, TransactionType.EXPENSE, "南街茶店", PaymentChannel.WECHAT, "零钱", now + 4_000L, CaptureSource.NOTIFICATION, "交易单号：WX987654")
        assertTrue(BillDeduplicator.isLikelySameBill(mtScreen.channel, mtScreen.type, mtScreen.amountCents, mtScreen.merchant, mtScreen.rawSummary, wxNotif))

        val stall1 = BillCandidate(500L, TransactionType.INCOME, "微信收款", PaymentChannel.WECHAT, "零钱", now, CaptureSource.NOTIFICATION, "微信收款到账5.00元，今日第1笔")
        val stall2 = BillCandidate(500L, TransactionType.INCOME, "微信收款", PaymentChannel.WECHAT, "零钱", now + 8_000L, CaptureSource.NOTIFICATION, "微信收款到账5.00元，今日第2笔")
        assertFalse(BillDeduplicator.isLikelySameBill(stall1.channel, stall1.type, stall1.amountCents, stall1.merchant, stall1.rawSummary, stall2))

        // 7. AiCategoryClient: historical backfill >365 days is NOT silently clamped to 365
        val backfill = AiCategoryClient.parseStreamedBookkeepingOutput(
            "已补记\n${AiCategoryClient.BILLS_DELIMITER}\n[{\"type\":\"EXPENSE\",\"amount\":3000,\"merchant\":\"房租\",\"category\":\"居家水电\",\"daysAgo\":516}]",
            nowMillis = now
        )
        assertEquals(1, backfill.bills.size)
        val deltaDays = (now - backfill.bills[0].timestamp) / (24L * 60 * 60 * 1000L)
        assertEquals(516L, deltaDays)
    }

    @Test
    fun issue1_twelveDigitAmountsAndHighAccuracyOcrPipeline() {
        // 1. Issue #1 Part 1: 8-digit ("99999999") to 12-digit ("999999999999.99") exact BigDecimal amounts
        assertEquals(9_999_999_900L, com.pocket.autoledger.data.model.MoneyFormat.parseYuanToCents("99999999"))
        assertEquals(9_999_999_999L, com.pocket.autoledger.data.model.MoneyFormat.parseYuanToCents("¥99,999,999.99"))
        assertEquals(99_999_999_999_999L, com.pocket.autoledger.data.model.MoneyFormat.parseYuanToCents("999999999999.99"))
        assertNull(com.pocket.autoledger.data.model.MoneyFormat.parseYuanToCents("1000000000000.00"))

        assertEquals(9_999_999_900L, ParserUtils.parsePlainDecimal("99,999,999"))
        assertEquals(9_999_999_999L, AiCategoryClient.parseStrictPositiveCents("99999999.99"))
        assertEquals(99_999_999_999_999L, AiCategoryClient.parseStrictPositiveCents("999999999999.99"))
        assertNull(AiCategoryClient.parseStrictPositiveCents("1000000000000"))

        val nlBigIncome = NaturalLanguageBillParser.parseBills("收到工程尾款99999999元")
        assertEquals(1, nlBigIncome.size)
        assertEquals(TransactionType.INCOME, nlBigIncome[0].type)
        assertEquals(9_999_999_900L, nlBigIncome[0].amountCents)

        val smsBigIncome = NotificationBillParser.parse("com.android.mms", "95555", "您尾号8812储蓄卡收到转账存入人民币99,999,999.00元。")
        assertEquals(TransactionType.INCOME, smsBigIncome?.type)
        assertEquals(9_999_999_900L, smsBigIncome?.amountCents)

        // 2. Issue #1 Part 2: Geometric Y-overlap row clustering + currency/label merging + tile dedup + OCR typo repair
        val boxes = listOf(
            com.pocket.autoledger.ocr.OcrLineBox("支付成功", 380, 100, 620, 150),
            com.pocket.autoledger.ocr.OcrLineBox("实付", 60, 210, 180, 250),
            com.pocket.autoledger.ocr.OcrLineBox("¥", 720, 214, 760, 254),
            com.pocket.autoledger.ocr.OcrLineBox("18", 765, 212, 830, 252),
            com.pocket.autoledger.ocr.OcrLineBox(".50", 832, 218, 900, 254),
            com.pocket.autoledger.ocr.OcrLineBox("收款方", 60, 290, 200, 326),
            com.pocket.autoledger.ocr.OcrLineBox("瑞幸咖啡", 680, 292, 900, 328)
        )
        val reconstructed = com.pocket.autoledger.ocr.OfflineOcrEngine.reconstructReadingOrderLines(boxes)
        assertEquals(listOf("支付成功", "实付 ¥18.50", "收款方 瑞幸咖啡"), reconstructed)

        val parsedFromBoxes = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(reconstructed, strictPaymentContext = true)
        assertNotNull(parsedFromBoxes)
        assertEquals(1850L, parsedFromBoxes!!.amountCents)
        assertEquals("瑞幸咖啡", parsedFromBoxes.merchant)

        // Overlapping vertical tile deduplication for tall screenshots
        val mergedTiles = mutableListOf("支付成功", "实付 ¥18.50", "收款方 瑞幸咖啡")
        com.pocket.autoledger.ocr.OfflineOcrEngine.appendDeduplicatedTileLines(
            mergedTiles,
            listOf("实付 ¥18.50", "收款方 瑞幸咖啡", "支付方式 微信零钱")
        )
        assertEquals(listOf("支付成功", "实付 ¥18.50", "收款方 瑞幸咖啡", "支付方式 微信零钱"), mergedTiles)

        // OCR post-correction: spaced decimal, decimal comma, confusable l/O, while keeping thousands comma & trailing status intact
        assertEquals("¥18.50", com.pocket.autoledger.ocr.UniversalOcrBillParser.normalizeOcrAmountLine("¥ 18 . 50"))
        assertEquals("¥18.50", com.pocket.autoledger.ocr.UniversalOcrBillParser.normalizeOcrAmountLine("¥18,50"))
        assertEquals("¥18.50", com.pocket.autoledger.ocr.UniversalOcrBillParser.normalizeOcrAmountLine("¥l8.50"))
        assertEquals("¥0.50", com.pocket.autoledger.ocr.UniversalOcrBillParser.normalizeOcrAmountLine("¥O.50"))
        assertEquals("¥1,299.00", com.pocket.autoledger.ocr.UniversalOcrBillParser.normalizeOcrAmountLine("¥1,299.00"))
        assertEquals("¥18.50 待付款", com.pocket.autoledger.ocr.UniversalOcrBillParser.normalizeOcrAmountLine("✓¥18.50 待付款"))
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("咖啡店", "实付", "✓¥18.50 待付款"), strictPaymentContext = false))
        assertTrue(com.pocket.autoledger.ocr.UniversalOcrBillParser.isExplicitlyRejected(listOf("确认订单", "合计 ¥18.00", "立即支付")))

        // Far-apart columns must NOT glue decimal fragment into left column amount
        val farCols = com.pocket.autoledger.ocr.OfflineOcrEngine.reconstructReadingOrderLines(
            listOf(
                com.pocket.autoledger.ocr.OcrLineBox("实付 ¥18", 32, 100, 164, 126),
                com.pocket.autoledger.ocr.OcrLineBox(".50", 870, 101, 918, 125)
            )
        )
        assertEquals(listOf("实付 ¥18 .50"), farCols)

        // Chat quote after real transfer must NEVER steal transfer marker or override amount/direction
        val chatWithLaterQuote = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
            listOf("小林", "¥100.00", "已收款", "微信转账", "下一单报价 ¥18.00", "按住 说话"),
            strictPaymentContext = false
        )
        assertEquals(10000L, chatWithLaterQuote?.amountCents)
        assertEquals(TransactionType.INCOME, chatWithLaterQuote?.type)

        // 12-digit regression guards: phone/date/order IDs never parsed as giant bills; thousands & >12-digit over-limit handled cleanly
        assertTrue(NaturalLanguageBillParser.parseBills("给朋友打电话13812345678聊了会儿天").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("日期：20261209去医院复查").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("订单号：123456789012").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("支付1234567890123元").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("支付¥1234567890123").isEmpty())
        val thousandsNl = NaturalLanguageBillParser.parseBills("采购支付123,456,789,012元")
        assertEquals(1, thousandsNl.size)
        assertEquals(12_345_678_901_200L, thousandsNl[0].amountCents)
        assertEquals(123_456_789_025L, ParserUtils.extractPrimaryAmountCents(listOf("实付", "1234567890", ".25", "订单金额 ¥2000000000.00"))?.first)

        // AI sanitizer preserves explicit big currency amounts, masks fullwidth-hyphen phone, and grounds paper receipt totals
        val bigSanitized = UnmatchedBillAiFallback.sanitizeForAi("支付成功 实付¥13812345678.90 联系手机：138－1234－5678")
        assertTrue("Big currency amount must NOT be masked as phone", bigSanitized.contains("¥13812345678.90"))
        assertTrue("Fullwidth-hyphen phone must be masked", bigSanitized.contains("138****5678") && !bigSanitized.contains("－1234－"))
        assertTrue(UnmatchedBillAiFallback.isAmountGroundedInText(1_381_234_567_890L, bigSanitized))
        assertTrue(UnmatchedBillAiFallback.isAmountGroundedInText(1930L, "永辉超市 | 合计应收 19.30 | 实收微信 19.30"))
        assertTrue(UnmatchedBillAiFallback.isAmountGroundedInText(10000L, "海底捞火锅 | 实付合计 100.00 | 已支付:支付宝"))
        assertFalse(UnmatchedBillAiFallback().evaluatePreFilter("gallery", "确认订单 立即支付 微信支付 消费金额¥199.00", CaptureSource.OCR).qualified)
    }

    @Test
    fun astraFullAuditPhase1And2_p0AndCoreP1RegressionSuite() = runTest {
        // 1. MoneyFormat strict lexical & exact BigDecimal formatting
        assertNull(com.pocket.autoledger.data.model.MoneyFormat.parseYuanToCents("1e-2"))
        assertNull(com.pocket.autoledger.data.model.MoneyFormat.parseYuanToCents("12-34"))
        assertNull(com.pocket.autoledger.data.model.MoneyFormat.parseYuanToCents("1,23"))
        assertEquals("999999999999.99", com.pocket.autoledger.data.model.MoneyFormat.centsToYuanString(99_999_999_999_999L))
        assertEquals("-92233720368547758.08", com.pocket.autoledger.data.model.MoneyFormat.centsToYuanString(Long.MIN_VALUE))

        // 2. ParserUtils strict amount token & zero actual-paid termination
        assertNull(ParserUtils.extractPrimaryAmountCents(listOf("实付￥1,23")))
        assertNull(ParserUtils.extractPrimaryAmountCents(listOf("￥", "1,23")))
        assertNull(ParserUtils.extractPrimaryAmountCents(listOf("￥", "2", ".975")))
        assertNull(ParserUtils.extractPrimaryAmountCents(listOf("实付￥0.00", "商品金额￥28.00")))
        assertEquals(1200L, ParserUtils.extractPrimaryAmountCents(listOf("当前余额￥800.00", "￥12.00"))?.first)

        // 3. NotificationBillParser: refund prioritizes refund amount over original paid; combined summary+bigText veto; DCEP request rejected
        val partialRefund = NotificationBillParser.parse(
            packageName = WeChatScreenParser.PACKAGE_NAME,
            title = "微信支付",
            text = "原订单实付100元",
            bigText = "原订单实付100元，本次退款20元已到账"
        )
        assertNotNull(partialRefund)
        assertEquals(TransactionType.INCOME, partialRefund!!.type)
        assertEquals(2000L, partialRefund.amountCents)

        assertNull(
            "bigText failure must veto summary even when summary looks like success",
            NotificationBillParser.parse(
                packageName = WeChatScreenParser.PACKAGE_NAME,
                title = "微信支付",
                text = "消费 ¥80.00",
                bigText = "交易失败，请更换银行卡重试"
            )
        )
        assertNull(NotificationBillParser.parse("cn.gov.pbc.dcep", "数字人民币", "数字人民币，请向商户付款20元"))
        assertNull(NotificationBillParser.parse("com.android.mms", "95555", "消费成功，实付1,23元"))
        assertNull(NotificationBillParser.parse("com.android.mms", "95555", "消费成功，实付1.2万元"))

        // 4. DynamicRuleEngine: ReDoS / group-count / empty-pack rejection & built-in rules
        val assetJson = java.io.File("src/main/assets/default_capture_rules.json").readText(Charsets.UTF_8)
        try {
            DynamicRuleEngine.loadForTesting(assetJson).getOrThrow()
            assertNull(DynamicRuleEngine.matchNotification("cn.gov.pbc.dcep", "数字人民币", "数字人民币，请向商户付款20元"))
            val bankWithPayee = DynamicRuleEngine.matchNotification(
                "com.android.mms",
                "95555",
                "合众易宝扣款20.00元，收款方：青禾便利店，可用额度3000.00元"
            )
            assertNotNull(bankWithPayee)
            assertEquals(2000L, bankWithPayee!!.amountCents)
            assertEquals(TransactionType.EXPENSE, bankWithPayee.type)

            assertTrue(DynamicRuleEngine.parseRulePackJson("""{"version":2,"notificationRules":[],"screenRules":[]}""", requireRulePackSchema = true).isFailure)
            assertTrue(
                DynamicRuleEngine.parseRulePackJson(
                    """{"version":2,"notificationRules":[{"id":"r_redos","name":"bad","packagePatterns":["com.x"],"mustContainAny":["消费"],"amountRegex":"(a|aa)+","channel":"OTHER","type":"EXPENSE"}]}""",
                    requireRulePackSchema = true
                ).isFailure
            )
            assertTrue(
                DynamicRuleEngine.parseRulePackJson(
                    """{"version":2,"notificationRules":[{"id":"r_nogroup","name":"bad","packagePatterns":["com.x"],"mustContainAny":["消费"],"amountRegex":"[0-9]+","channel":"OTHER","type":"EXPENSE"}]}""",
                    requireRulePackSchema = true
                ).isFailure
            )
        } finally {
            DynamicRuleEngine.resetForTesting()
        }

        // 5. Screen parsers: negative status veto, QQ red packet never falls back to group total, Ecommerce unpaid order rejected
        assertNull(WeChatScreenParser.parse(listOf("未支付成功", "¥20.00", "完成")))
        assertNull(AlipayScreenParser.parse(listOf("未支付成功", "¥20.00", "完成")))
        assertNull(QQScreenParser.parse(listOf("QQ红包", "已存入QQ钱包", "已领取3/5个，共20.00元")))
        assertNull(EcommerceScreenParser.parse("com.taobao.taobao", listOf("先用后付下单成功", "订单金额 ¥20.00", "查看订单")))

        // 6. AiCategoryClient: HTTPS-only remote URL, localhost.evil.com rejected, strict category match, allowedTargetIds whitelist, strict typeFilter
        assertEquals("", AiCategoryClient.normalizeBaseUrl("http://api.example.com"))
        assertEquals("", AiCategoryClient.normalizeBaseUrl("localhost.evil.com"))
        assertEquals("http://127.0.0.1:11434", AiCategoryClient.normalizeBaseUrl("127.0.0.1:11434"))
        assertNull(AiCategoryClient.matchCandidateCategory("餐饮不合适", listOf("餐饮", "交通")))
        val whitelistOut = AiCategoryClient.parseStewardOutputStrict(
            "删除\n${AiCategoryClient.ACTIONS_DELIMITER}\n" +
                """[{"action":"DELETE_BILLS","summary":"删两笔","targetIds":[12,15]}]""",
            nowMillis = 1_765_000_000_000L,
            allowedTargetIds = setOf(12L)
        )
        assertTrue(whitelistOut.isSuccess)
        assertTrue("Out-of-whitelist targetId must reject whole action", whitelistOut.getOrThrow().actions.isEmpty())
        val badExportFilter = AiCategoryClient.parseStewardOutputStrict(
            "导出\n${AiCategoryClient.ACTIONS_DELIMITER}\n" +
                """[{"action":"EXPORT_BILLS","summary":"导出","format":"EXCEL","typeFilter":false}]""",
            nowMillis = 1_765_000_000_000L
        )
        assertTrue(badExportFilter.isSuccess)
        assertTrue("Non-string typeFilter must reject export action instead of widening", badExportFilter.getOrThrow().actions.isEmpty())

        // 7. UnmatchedBillAiFallback: full-text masking before truncation (trailing dot phone + email + ID card), "已支付" accepted, direction verified
        val masked = UnmatchedBillAiFallback.sanitizeForAi("已支付50.00元 联系13812345678. 邮箱 test@example.com 身份证 11010119900101123X")
        assertFalse(masked.contains("13812345678"))
        assertFalse(masked.contains("test@example.com"))
        assertFalse(masked.contains("11010119900101123X"))
        assertTrue(UnmatchedBillAiFallback().evaluatePreFilter("com.bank.app", "尾号1234银行卡已支付50.00元", CaptureSource.NOTIFICATION, "银行通知").qualified)
        assertNull(
            "Refund text with model type=EXPENSE must be rejected",
            UnmatchedBillAiFallback.parseAiBillJson(
                """{"isBill":true,"amount":20.00,"type":"EXPENSE","merchant":"某店","confidence":90}""",
                source = CaptureSource.NOTIFICATION,
                sanitizedText = "退款成功，本次退款20.00元已到账"
            )
        )

        // 8. NaturalLanguageBillParser: questions/budgets/negatives/invalid dates/quantities rejected; 元角分 & 亿万 & channel isolation fixed
        assertTrue(NaturalLanguageBillParser.parseBills("我的预算是500元").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("昨天买咖啡20元了吗？").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("买了十二个苹果").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("花了-20元").isEmpty())
        assertTrue(NaturalLanguageBillParser.parseBills("2月30日打车20元").isEmpty())
        assertEquals(105L, NaturalLanguageBillParser.parseBills("买了糖1元5分").single().amountCents)
        assertEquals(55L, NaturalLanguageBillParser.parseBills("买了铅笔五毛五分").single().amountCents)
        assertEquals(3_000_000L, NaturalLanguageBillParser.parseBills("买设备3万元").single().amountCents)
        assertEquals(12_000_000_000L, NaturalLanguageBillParser.parseBills("项目回款一亿两千万元").single().amountCents)
        assertEquals(TransactionType.TRANSFER, NaturalLanguageBillParser.parseBills("用支付宝还信用卡500元").single().type)
        assertEquals(TransactionType.EXPENSE, NaturalLanguageBillParser.parseBills("给员工发工资5000元").single().type)

        // 9. UniversalOcrBillParser: recommendation "去支付" doesn't veto paid receipt; "已支付" doesn't steal amount label; "对方已收款" -> EXPENSE
        val ocrPaidWithRec = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
            listOf("支付成功", "实付 ¥18.00", "订单号：ORD2026120901", "猜你喜欢", "去支付"),
            strictPaymentContext = true
        )
        assertNotNull(ocrPaidWithRec)
        assertEquals(1800L, ocrPaidWithRec!!.amountCents)
        assertTrue(ocrPaidWithRec.rawSummary.contains("ORD2026120901"))
        val ocrPaidOrderVsActual = com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
            listOf("已支付", "订单金额 ¥100.00", "实付 ¥80.00"),
            strictPaymentContext = true
        )
        assertEquals(8000L, ocrPaidOrderVsActual?.amountCents)
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("请转账 ¥18.00"), strictPaymentContext = false))
        assertNull(com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(listOf("待确认收款", "¥18.00"), strictPaymentContext = false))
        assertEquals(
            TransactionType.EXPENSE,
            com.pocket.autoledger.ocr.UniversalOcrBillParser.parse(
                listOf("交易成功", "付款金额 ¥18.00", "对方已收款"),
                strictPaymentContext = true
            )?.type
        )

        // 10. BillDeduplicator: merge does NOT mutate cache before confirmMerged; invalidateByTxId allows re-insert after deletion
        var fakeMono = 1_000L
        val dedup = BillDeduplicator(windowMs = 20_000L, monotonicNowMs = { fakeMono })
        val c1 = BillCandidate(
            amountCents = 2500L,
            type = TransactionType.EXPENSE,
            merchant = "微信支付",
            channel = PaymentChannel.WECHAT,
            paymentMethod = "",
            timestamp = 1_765_000_000_000L,
            source = CaptureSource.NOTIFICATION,
            rawSummary = "订单号：WX999001"
        )
        assertEquals(DedupDecision.AcceptNew, dedup.evaluate(c1))
        dedup.markSaved(c1, c1.fingerprint, 77L)
        fakeMono += 2_000L
        val c2 = c1.copy(merchant = "星巴克", paymentMethod = "招商银行(1234)")
        val d2 = dedup.evaluate(c2)
        assertTrue(d2 is DedupDecision.MergeIntoExisting)
        // Without confirmMerged, deleting tx 77 and invalidating must allow fresh AcceptNew!
        dedup.invalidateByTxId(77L)
        assertEquals(DedupDecision.AcceptNew, dedup.evaluate(c2))

        // 11. Post-review regression guards: 实付金额, 午餐20元两份, 共3个红包总额100元, 对方已收款支出, bigText/text isolated direction
        assertEquals(2800L, ParserUtils.extractPrimaryAmountCents(listOf("支付成功", "实付金额：¥28.00"))?.first)
        assertEquals(2000L, NaturalLanguageBillParser.parseBills("午餐20元两份").single().amountCents)
        assertEquals(10000L, WeChatScreenParser.parse(listOf("我发送的红包", "共3个红包，红包总额100元"))?.amountCents)
        assertEquals(
            TransactionType.EXPENSE,
            EcommerceScreenParser.parse("com.unionpay", listOf("交易成功", "对方已收款", "实付¥80.00"))?.type
        )
        val isolatedBigText = NotificationBillParser.parse(
            packageName = "com.android.mms",
            title = "95555",
            text = "尾号1234消费20.00元",
            bigText = "您尾号1234储蓄卡工资收入到账5000.00元"
        )
        assertNotNull(isolatedBigText)
        assertEquals(TransactionType.INCOME, isolatedBigText!!.type)
        assertEquals(500000L, isolatedBigText.amountCents)
    }
}
