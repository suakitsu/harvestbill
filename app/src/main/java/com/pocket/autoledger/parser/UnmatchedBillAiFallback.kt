package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToLong

data class PreFilterResult(
    val qualified: Boolean,
    val score: Int,
    val reason: String,
    val sanitizedText: String
)

/**
 * Low-power local pre-filter + privacy sanitizer + atomic single-flight rate limiter
 * for AI fallback bill parsing.
 *
 * Security & thermal invariants:
 * 1. Runs ONLY when user has explicitly enabled AI + AI fallback + configured an API key.
 * 2. Requires strong financial evidence (valid amount + completed transaction verb + financial
 *    anchor OR known financial/ecommerce package; score >= 75). Strictly rejects OTPs, promos,
 *    login alerts, pre-payment checkout screens, and normal WeChat/QQ friend chats (checked by title).
 * 3. Masks continuous AND spaced/hyphenated phone & card numbers BEFORE any text leaves the device;
 *    only the sanitized text is passed to the AI client and stored in rawSummary.
 * 4. Checks cooldown, content-hash dedup, and single-flight occupancy inside ONE atomic synchronized block.
 * 5. Grounds AI-extracted amounts back against the sanitized text to reject hallucinated numbers.
 */
class UnmatchedBillAiFallback(
    private val minCooldownMs: Long = 10_000L,
    private val hashTtlMs: Long = 5 * 60 * 1000L
) {
    private val lock = Any()
    private val recentHashes = LinkedHashMap<Pair<String, String>, Long>()
    private var lastDispatchedAtMs = 0L
    private var inFlight = false

    fun evaluatePreFilter(
        packageName: String,
        rawText: String,
        source: CaptureSource,
        notificationTitle: String = ""
    ): PreFilterResult {
        val full = maskFullText(rawText)
        val compact = evidenceWindow(full)
        if (compact.length < 6) {
            return PreFilterResult(false, 0, "文本过短", "")
        }

        val hasCompletedRefund = full.contains("退款成功") || full.contains("原路退回") ||
            (full.contains("退款") && full.contains("已到账"))
        val hitHardReject = HARD_REJECT_HINTS.any { hint ->
            if (!full.contains(hint, ignoreCase = true)) return@any false
            if (hasCompletedRefund && (hint == "退款申请" || hint == "申请退款")) return@any false
            true
        }
        val hasExplicitPaid = EXPLICIT_PAID_AMOUNT_REGEX.containsMatchIn(full)
        if (hitHardReject || (PROMO_CONDITIONAL_REGEX.containsMatchIn(full) && !hasExplicitPaid)) {
            return PreFilterResult(false, 0, "命中验证码/营销/未完成支付拦截词", "")
        }
        if ((source == CaptureSource.ACCESSIBILITY || source == CaptureSource.OCR) &&
            PRE_PAYMENT_SCREEN_GUARDS.any { full.contains(it) }
        ) {
            return PreFilterResult(false, 0, "处于待付款/输密页而非完成页", "")
        }

        val pkgLower = packageName.lowercase()
        val isChatApp = pkgLower == WeChatScreenParser.PACKAGE_NAME ||
            pkgLower == "com.tencent.mobileqq" || pkgLower == "com.tencent.tim"
        if (isChatApp && source == CaptureSource.NOTIFICATION) {
            val cleanTitle = notificationTitle.trim()
            if (cleanTitle.isBlank() || cleanTitle.contains("群") || cleanTitle.contains("拼单") ||
                cleanTitle.contains("同事") || cleanTitle.contains("同学") || cleanTitle.contains("好友")
            ) {
                return PreFilterResult(false, 0, "聊天应用群聊/好友或空标题通知不触发AI兜底", "")
            }
            val hasOfficialTitle = cleanTitle in WECHAT_EXACT_OFFICIAL_TITLES ||
                OFFICIAL_CHAT_SENDER_TITLES.any { cleanTitle.endsWith(it) || cleanTitle == it }
            if (!hasOfficialTitle) {
                return PreFilterResult(false, 0, "非官方金融发件人，拦截普通聊天消息", "")
            }
        }

        val withoutBalance = compact.replace(BALANCE_STRIP_REGEX, "")
        val hasAmount = ParserUtils.extractAmountCentsFromLine(withoutBalance) != null ||
            ACTION_DECIMAL_REGEX.containsMatchIn(withoutBalance)
        if (!hasAmount) {
            return PreFilterResult(false, 10, "未检测到有效交易金额", "")
        }

        val hasCompletedVerb = COMPLETED_TX_VERBS.any { compact.contains(it) }
        if (!hasCompletedVerb) {
            return PreFilterResult(false, 35, "缺少已完成的交易动作词", "")
        }

        var score = 60 // valid amount (+30) + completed transaction verb (+30)
        if (FINANCIAL_ANCHORS.any { compact.contains(it) }) {
            score += 25
        }
        if (isFinancialOrEcommercePackage(pkgLower)) {
            score += 15
        }

        val sanitized = compact
        return PreFilterResult(
            qualified = score >= 75,
            score = score.coerceAtMost(100),
            reason = if (score >= 75) "命中疑似未识别账单(score=$score)" else "金融特征不足(score=$score)",
            sanitizedText = sanitized
        )
    }

    /**
     * Atomically checks cooldown, content-key dedup, and single-flight occupancy inside a single
     * synchronized critical section so concurrent threads can never slip past cooldown.
     * Note: call [releaseSlot] with `recordDedup = true` when the AI returned a definitive response
     * so transient network failures can be retried after cooldown instead of being locked out for 5 minutes.
     */
    fun tryAcquireSlot(packageName: String, sanitizedText: String, monotonicNowMs: Long): Boolean {
        val sig = packageName to sanitizedText
        return synchronized(lock) {
            if (inFlight) return@synchronized false
            recentHashes.entries.removeIf { monotonicNowMs - it.value > hashTtlMs }
            if (recentHashes.containsKey(sig)) return@synchronized false
            if (lastDispatchedAtMs != 0L && monotonicNowMs - lastDispatchedAtMs < minCooldownMs) {
                return@synchronized false
            }
            inFlight = true
            recentHashes.remove(sig)
            recentHashes[sig] = monotonicNowMs
            while (recentHashes.size > MAX_HASH_CACHE) {
                val oldest = recentHashes.keys.firstOrNull() ?: break
                recentHashes.remove(oldest)
            }
            lastDispatchedAtMs = monotonicNowMs
            true
        }
    }

    fun releaseSlot(packageName: String = "", sanitizedText: String = "", keepDedup: Boolean = true) {
        synchronized(lock) {
            if (!keepDedup && packageName.isNotEmpty()) {
                recentHashes.remove(packageName to sanitizedText)
            }
            inFlight = false
        }
    }

    companion object {
        private const val MAX_HASH_CACHE = 80
        private const val MAX_AI_TEXT_CHARS = 360

        private val BALANCE_STRIP_REGEX = Regex(
            """(?:可用余额|当前余额|账户余额|活期余额|剩余额度|可用额度|余额)(?:\s*为)?(?:\s*[（(][^()（）]{1,12}[)）])?\s*[:：]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*[0-9,.]+\s*元?"""
        )

        private val PROMO_CONDITIONAL_REGEX = Regex(
            """(?:单笔|累计)?(?:消费|支付|满)\s*[0-9,.]+\s*元?\s*(?:即可|即享|返|减|立减|享|赠)"""
        )

        private val WECHAT_EXACT_OFFICIAL_TITLES = setOf(
            "微信支付", "微信收款", "微信收款助手", "服务通知", "QQ钱包", "财付通"
        )

        private val ACTION_DECIMAL_REGEX = Regex(
            """(?:支出|消费|扣款|扣除|支付|付款|快捷支付|网上支付|交易金额|实付|入账|收入|退款)[:：为]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*[0-9]{1,12}(?:,[0-9]{3})*\.[0-9]{1,2}(?![0-9.])""",
            RegexOption.IGNORE_CASE
        )

        private val PHONE_MASK_REGEX = Regex("""(?<![\d¥￥])(1[3-9]\d)[\s\-－—]?\d{4}[\s\-－—]?(\d{4})(?!\d|\.\d)""")
        private val LONG_CARD_MASK_REGEX = Regex("""(?<![\d¥￥])(?:\d[\s\-－—]?){8,15}(\d{4})(?!\d|\.\d)""")
        private val PROTECTED_CURRENCY_REGEX = Regex("""(?:[¥￥]\s*[0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|(?:人民币|RMB|CNY)\s*[0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?\s*元)""", RegexOption.IGNORE_CASE)
        private val CARD_TAIL_STRIP_REGEX = Regex("""(?:尾号|卡号后四位|末四位|[（(])\s*[0-9]{4}\s*[)）]?""")
        private val ORDER_TOKEN_STRIP_REGEX = Regex("""(?:订单号|订单编号|交易单号|交易号|商户单号|支付单号|流水号|单号|户号)\s*[:：#]?\s*[A-Za-z0-9_-]{4,64}""")
        private val REFUND_AMOUNT_REGEX = Regex(
            """(?:本次退款|退款金额|已原路退回|已退回|退回金额|到账金额)[:：为]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.*])|(?:[¥￥]\s*)?(?<![0-9.*])([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)\s*元?\s*已(?:原路)?退回""",
            RegexOption.IGNORE_CASE
        )
        private val EXPLICIT_PAID_AMOUNT_REGEX = Regex(
            """(?:实际支付|实际扣款|实付合计|实付金额|实付款|实付|实收微信|实收支付宝|实收现金|实收金额|实收|已支付|已付款|支付金额|扣款金额|到账金额|退款金额)[:：为]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.*])""",
            RegexOption.IGNORE_CASE
        )
        private val MONETARY_CANDIDATE_REGEX = Regex(
            """(?:[¥￥]\s*|人民币\s*|RMB\s*|CNY\s*|(?:实付合计|实付金额|实付款|实付|实收微信|实收支付宝|实收现金|实收金额|实收|合计应收|应付合计|总计|合计|实际支付|实际扣款|已支付|支付|付款|支出|消费|扣款|扣除|入账|收入|退款|到账金额|金额)[:：为]?\s*[¥￥]?\s*)([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.*])|(?<![0-9.*])([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)\s*元""",
            RegexOption.IGNORE_CASE
        )

        private val HARD_REJECT_HINTS = listOf(
            "验证码", "校验码", "动态码", "动态密码", "登录提醒", "异地登录", "修改密码", "重置密码", "密码错误",
            "领优惠券", "优惠券到期", "免费领", "抽奖", "邀请好友", "签到领", "周末活动", "本周活动", "参加活动",
            "还款提醒", "提醒还款", "账单已出", "最低还款", "提升额度", "临时额度",
            "待支付", "待付款", "支付失败", "扣款失败", "转账失败", "余额不足", "取消订单",
            "退款失败", "申请退款", "退款申请", "退款中", "退款处理中", "预计退回",
            "预授权", "冻结", "解冻", "子钱包开通", "单笔限额",
            "明日将", "将于明日", "将于次日", "将于", "预计扣款", "即将扣款", "拟于", "货到付款", "未付款",
            "配送中", "已取餐", "正在配送", "预计送达", "已送达", "已发货", "派送中", "已签收", "取件码"
        )

        private val PRE_PAYMENT_SCREEN_GUARDS = listOf(
            "确认订单", "提交订单", "立即支付", "去结算", "确认付款", "请输入支付密码", "请验证指纹", "验证指纹支付", "请验证面容"
        )

        private val COMPLETED_TX_VERBS = listOf(
            "已支付", "支付成功", "付款成功", "购买成功", "团购成功", "购券成功", "交易成功",
            "扣款成功", "扣费成功", "支付完成", "付款完成", "扣款", "扣费", "扣除", "消费", "支出", "快捷支付",
            "网上支付", "代扣", "自动扣费", "入账", "收款到账", "退款", "原路退回", "动账", "交易提醒"
        )

        private val FINANCIAL_ANCHORS = listOf(
            "尾号", "卡号", "银行", "储蓄卡", "信用卡", "借记卡", "收款方", "商户", "商家",
            "支付方式", "付款方式", "实付", "单号", "流水号", "户号", "银联", "云闪付", "网联",
            "合众易宝", "抖音支付", "微信支付", "支付宝", "花呗", "白条", "月付",
            "账户余额", "卡内余额", "剩余余额", "当前余额", "可用余额",
            "一卡通", "ETC", "电费", "水费", "燃气费", "自动代扣", "自动扣款", "缴费", "已到账", "原路退回"
        )

        private val OFFICIAL_CHAT_SENDER_TITLES = listOf(
            "微信支付", "微信收款", "服务通知", "银行", "微银行", "掌上生活", "云闪付", "银联", "信用卡中心", "农信", "买单吧", "动卡空间"
        )

        private fun isFinancialOrEcommercePackage(pkgLower: String): Boolean {
            return pkgLower.contains("mms") || pkgLower.contains("messaging") ||
                pkgLower.contains("bank") || pkgLower.contains("pay") ||
                pkgLower.contains("cmb") || pkgLower.contains("icbc") ||
                pkgLower.contains("ccb") || pkgLower.contains("boc") ||
                pkgLower.contains("abc") || pkgLower.contains("psbc") ||
                pkgLower.contains("lifeservices") || pkgLower.contains("aweme") ||
                pkgLower.contains("meituan") || pkgLower.contains("taobao") ||
                pkgLower.contains("jingdong") || pkgLower.contains("pinduoduo")
        }

        private val email = Regex("""[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+""")
        private val identity = Regex("""(?<!\d)\d{17}[\dXx](?!\d)""")

        private fun maskFullText(text: String): String {
            val clean = text.replace(email, "邮箱已脱敏")
                .replace(identity, "证件已脱敏")
                .replace(ORDER_TOKEN_STRIP_REGEX, "单号已脱敏")
                .replace(Regex("""\s+"""), " ").trim()
            fun mask(s: String) = s.replace(PHONE_MASK_REGEX, "$1****$2")
                .replace(LONG_CARD_MASK_REGEX, "****$1")
            // 分段保护金额，不使用能与用户原文碰撞的占位符。
            return buildString {
                var from = 0
                for (m in PROTECTED_CURRENCY_REGEX.findAll(clean)) {
                    append(mask(clean.substring(from, m.range.first)))
                    append(m.value)
                    from = m.range.last + 1
                }
                append(mask(clean.substring(from)))
            }
        }

        private fun evidenceWindow(text: String): String {
            if (text.length <= MAX_AI_TEXT_CHARS) return text
            val anchor = REFUND_AMOUNT_REGEX.find(text) ?: EXPLICIT_PAID_AMOUNT_REGEX.find(text)
                ?: MONETARY_CANDIDATE_REGEX.find(text)
            val center = anchor?.let { it.range.first + it.value.length / 2 } ?: 0
            var start = (center - MAX_AI_TEXT_CHARS / 2).coerceIn(0, text.length - MAX_AI_TEXT_CHARS)
            var end = start + MAX_AI_TEXT_CHARS
            // 边缘遇到另外一笔金额时宁可丢弃该数字，也不能生成一个新的短金额。
            fun numeric(c: Char) = c.isDigit() || c == '.' || c == ','
            if (start > 0 && numeric(text[start - 1])) {
                while (start < end && numeric(text[start])) start++
            }
            if (end < text.length && numeric(text[end])) {
                while (end > start && numeric(text[end - 1])) end--
            }
            return text.substring(start, end).trim()
        }

        fun sanitizeForAi(text: String): String = evidenceWindow(maskFullText(text))

        /**
         * Verifies that the AI-reported amount actually matches a real monetary candidate in the sanitized text
         * (explicitly stripping balances, card tails like 尾号1234, and order IDs to prevent LLM hallucinations).
         * If an explicit paid amount (实付/实际支付/实际扣款/到账金额) is present, ONLY that amount is accepted.
         */
        fun isAmountGroundedInText(amountCents: Long, sanitizedText: String): Boolean {
            if (sanitizedText.isBlank()) return false
            val cleaned = sanitizedText
                .replace(BALANCE_STRIP_REGEX, "")
                .replace(CARD_TAIL_STRIP_REGEX, "")
                .replace(ORDER_TOKEN_STRIP_REGEX, "")
            // For completed partial-refund notices ("原订单实付100.00元，本次退款20.00元"), ONLY ground against the refund amount!
            val isRefundNotice = cleaned.contains("退款成功") || cleaned.contains("原路退回") || cleaned.contains("本次退款")
            if (isRefundNotice) {
                val refundMatches = REFUND_AMOUNT_REGEX.findAll(cleaned)
                    .mapNotNull { m -> ParserUtils.parsePlainDecimal(m.groupValues[1].ifBlank { m.groupValues[2] }) }
                    .toList()
                if (refundMatches.isNotEmpty()) {
                    return refundMatches.any { abs(it - amountCents) == 0L }
                }
                // Never validate a partial refund against the original order's 实付 amount!
                if (cleaned.contains("原订单") || cleaned.contains("原实付")) return false
            }
            val explicitPaidMatches = EXPLICIT_PAID_AMOUNT_REGEX.findAll(cleaned)
                .mapNotNull { ParserUtils.parsePlainDecimal(it.groupValues[1]) }
                .toList()
            if (explicitPaidMatches.isNotEmpty()) {
                return explicitPaidMatches.any { abs(it - amountCents) == 0L }
            }
            for (match in MONETARY_CANDIDATE_REGEX.findAll(cleaned)) {
                val rawNum = match.groupValues[1].ifBlank { match.groupValues[2] }
                val parsed = ParserUtils.parsePlainDecimal(rawNum) ?: continue
                if (abs(parsed - amountCents) == 0L) return true
            }
            return false
        }

        /**
         * Parses strict structured JSON returned by an OpenAI-compatible model into a BillCandidate,
         * grounding the extracted amount against [sanitizedText] and keeping only sanitized summary.
         */
        fun parseAiBillJson(
            rawModelOutput: String,
            source: CaptureSource,
            sanitizedText: String,
            nowMs: Long = System.currentTimeMillis()
        ): BillCandidate? {
            val cleaned = rawModelOutput.trim()
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null

            val obj = runCatching { JSONObject(cleaned.substring(start, end + 1)) }.getOrNull() ?: return null
            if (!obj.optBoolean("isBill", false)) return null

            val confidence = obj.optInt("confidence", 0)
            if (confidence < 70) return null

            val rawAmt = obj.opt("amountYuan")
            val amountCents = rawAmt?.toString()?.let { ParserUtils.parsePlainDecimal(it) } ?: return null
            if (amountCents <= 0L) return null

            if (!isAmountGroundedInText(amountCents, sanitizedText)) {
                return null
            }

            val type = TransactionType.values().firstOrNull {
                it.name == (obj.opt("type") as? String)?.trim()?.uppercase()
            } ?: return null
            val refund = listOf("退款", "原路退回", "已退回").any { it in sanitizedText }
            val income = refund || listOf("收款到账", "实收", "收入到账").any { it in sanitizedText }
            val expense = listOf("已支付", "支付成功", "付款成功", "实际扣款", "扣款成功")
                .any { it in sanitizedText }
            if (income && type != TransactionType.INCOME) return null
            if (!income && expense && type != TransactionType.EXPENSE) return null
            val channel = PaymentChannel.fromName(obj.optString("channel", "OTHER").trim().uppercase())
            val merchant = obj.optString("merchant", "").trim().ifBlank { channel.label }.take(32)
            val paymentMethod = obj.optString("paymentMethod", "").trim().take(28)

            return BillCandidate(
                amountCents = amountCents,
                type = type,
                merchant = merchant,
                channel = channel,
                paymentMethod = paymentMethod,
                timestamp = nowMs,
                source = source,
                rawSummary = sanitizedText.take(200),
                confidence = confidence.coerceIn(70, 95)
            )
        }
    }
}
