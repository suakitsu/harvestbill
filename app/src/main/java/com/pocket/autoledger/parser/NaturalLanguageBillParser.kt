package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

data class ParsedNlBill(
    val amountCents: Long,
    val type: TransactionType,
    val merchant: String,
    val channel: PaymentChannel,
    val note: String,
    val timestamp: Long,
    val suggestedCategoryName: String? = null
)

/**
 * Pure-offline Chinese natural language parser for voice & chat bookkeeping.
 * Supports:
 * - Spoken Chinese numerals & colloquial RMB ("十八块五" -> 18.50, "两百三" -> 230, "18块5" -> 18.50)
 * - Multi-bill sentence splitting ("瑞幸拿铁18块5，打车35，同事还我饭钱60")
 * - Relative & calendar dates ("昨天", "前天", "大前天", "12月3日") inherited across clauses
 * - Direction (EXPENSE / INCOME / TRANSFER) & PaymentChannel detection
 * - Ledger question intent detection for offline Q&A fallback
 */
object NaturalLanguageBillParser {

    private val queryHints = listOf(
        "花了多少", "消费了多少", "支出了多少", "收入了多少", "赚了多少", "结余",
        "统计", "总结", "分析", "占比", "排行", "最大", "哪几笔", "一共花了",
        "账单情况", "省钱", "建议", "预算", "多少笔"
    )

    private val incomeHints = listOf(
        "收到", "收了", "收款", "入账", "赚了", "挣了", "发工资", "工资", "发薪",
        "奖金", "年终奖", "分红", "报销", "退款", "退回", "还我", "还了我",
        "转给我", "给我转", "转来", "卖了", "闲鱼卖", "收红包", "抢到红包",
        "抢红包", "抢了个红包", "领红包", "领了红包", "中奖", "兼职收入", "兼职赚", "回款", "利息", "返现"
    )

    private val transferHints = listOf(
        "还信用卡", "还花呗", "还白条", "还款", "提现", "理财", "买基金", "存钱",
        "转入余额宝", "转出余额宝", "内部转账", "自己转"
    )

    private val explicitExpenseHints = listOf(
        "发红包", "发了红包", "请客", "花了", "消费", "买了", "吃了", "喝了",
        "点了", "付了", "支付", "打车", "充话费", "交房租", "交水电", "点外卖"
    )

    private val channelPatterns: List<Pair<Regex, PaymentChannel>> = listOf(
        Regex("微信|零钱通|零钱") to PaymentChannel.WECHAT,
        Regex("支付宝|花呗|余额宝") to PaymentChannel.ALIPAY,
        Regex("QQ|qq|ＱＱ") to PaymentChannel.QQ,
        Regex("京东|白条") to PaymentChannel.JD,
        Regex("淘宝|天猫") to PaymentChannel.TAOBAO,
        Regex("美团") to PaymentChannel.MEITUAN,
        Regex("抖音") to PaymentChannel.DOUYIN,
        Regex("拼多多|多多") to PaymentChannel.PDD,
        Regex("云闪付") to PaymentChannel.UNIONPAY,
        Regex("银行卡|信用卡|借记卡|刷卡|招行|工行|建行|农行|中行|交行|平安银行|浦发|民生|广发") to PaymentChannel.BANK
    )

    // Matches colloquial digital amounts like "18块5毛", "18块05", "18.5元", "¥35", "99999999元"
    // Explicit unit/currency matches capture full digit tokens so >12-digit over-limit numbers are rejected rather than truncated!
    private val thousandsNumberRegex = Regex("""(?<!\d)(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?)(?!\d)""")
    private val digitalYuanJiaoFenRegex = Regex("""(?<!\d)(\d{1,12})[块元](\d)[毛角](\d)分?""")
    private val digitalYuanJiaoRegex = Regex("""(?<!\d)(\d{1,12})[块元](\d{1,2})[毛角]?""")
    private val plainAmountWithUnitRegex = Regex("""[¥￥]?\s*(?<![0-9.])(\d+(?:\.\d{1,2})?)(?![0-9.])\s*(?:块钱|元钱|块|元|rmb|RMB|CNY)""")
    private val currencyPrefixedRegex = Regex("""[¥￥]\s*(?<![0-9.])(\d+(?:\.\d{1,2})?)(?![0-9.])""")
    private val labeledNonAmountIdRegex = Regex("""(?:手机号?|电话|联系手机|日期|订单号|订单编号|交易单号|快递单号|运单号|单号|QQ号?|微信号|卡号|户号|账号)\s*[:：]?\s*[A-Za-z0-9_-]{6,32}""", RegexOption.IGNORE_CASE)
    private val phoneNumberRegex = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")
    private val compactDateRegex = Regex("""(?<!\d)(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])(?!\d)""")
    private val bareNumberRegex = Regex("""(?<![\d年月日号:.\-])(\d{1,7}(?:\.\d{1,2})?)(?![\d年月日号:.个杯份件次人天点分秒%折瓶盒袋包斤两箱支把张条双套台辆本米里楼层路排座岁度小时])""")

    // Chinese numeral money expressions
    private const val CN_DIGITS = "零〇一二两三四五六七八九十百千万"
    private val cnYuanJiaoFenRegex = Regex("([$CN_DIGITS]+)[块元]([一二两三四五六七八九])[毛角]([一二两三四五六七八九])分?")
    private val cnYuanJiaoRegex = Regex("([$CN_DIGITS]+)[块元](零?[$CN_DIGITS]+)[毛角]?")
    private val cnYuanOnlyRegex = Regex("([$CN_DIGITS]+)(?:块钱|元钱|块|元)")
    private val cnJiaoOnlyRegex = Regex("([一二两三四五六七八九])[毛角]")
    private val cnHalfYuanRegex = Regex("半块(?:钱)?")
    private val cnAfterVerbRegex = Regex("(花了|花|付了|付|买了|买|收了|收到|转了|转账|打车|吃了|喝了|给了|给|赚了|挣了|共|一共|共计|发了|工资|奖金|报销|退款|还我|还了我|红包|房租|水电|外卖|咖啡|奶茶|火锅|聚餐)\\s*([$CN_DIGITS]{1,8})(?![个杯份件次人天月日号点分秒])")

    private val explicitDateRegex = Regex("(\\d{1,2})月(\\d{1,2})[日号]")
    private val timePrefixNoiseRegex = Regex("(大前天|前天|昨天|昨晚|昨儿|今天|今晚|今早|上午|中午|下午|晚上|刚才|刚刚|\\d{1,2}月\\d{1,2}[日号]|\\d{1,2}[:：]\\d{2})")

    fun isLedgerQuestion(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val hasQuestionTone = trimmed.contains("?") || trimmed.contains("？") ||
            trimmed.contains("多少") || trimmed.contains("哪") || trimmed.contains("吗") ||
            trimmed.startsWith("查") || trimmed.startsWith("帮我算") || trimmed.startsWith("看看")
        val hasQueryKeyword = queryHints.any { trimmed.contains(it) }
        // If it contains a concrete bill amount AND doesn't ask a question, treat as bookkeeping
        val hasAmount = parseBills(trimmed).isNotEmpty()
        return (hasQueryKeyword && !hasAmount) || (hasQuestionTone && hasQueryKeyword)
    }

    fun parseBills(rawText: String, nowMillis: Long = System.currentTimeMillis()): List<ParsedNlBill> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return emptyList()

        val clauses = splitIntoBillClauses(cleaned)
        val results = mutableListOf<ParsedNlBill>()
        var inheritedTimestamp = nowMillis

        for (clause in clauses) {
            val clauseTs = extractTimestamp(clause, nowMillis)
            if (clauseTs != null) {
                inheritedTimestamp = clauseTs
            }
            val parsed = parseSingleClause(clause, inheritedTimestamp)
            if (parsed != null) {
                results += parsed
            }
        }
        return results
    }

    private fun splitIntoBillClauses(text: String): List<String> {
        // Normalize thousands-separated numbers BEFORE splitting clauses on commas (e.g. "123,456,789,012元")
        val normalizedThousands = thousandsNumberRegex.replace(text) { m -> m.groupValues[1].replace(",", "") }
        // First split on strong sentence delimiters and Chinese conjunctions
        val rough = normalizedThousands
            .replace(Regex("(然后|还有|另外|顺便|接着|外加|以及)"), "\n")
            .replace(Regex("(?<=\\d|[块元毛角])\\s*(又|再)(?=花|买|吃|喝|点|付|打车|收|转|给|充|发)"), "\n$1")
            .split(Regex("[\\n。；;!！]+"))
            .flatMap { segment ->
                val subParts = segment.split(Regex("[,，、]+")).map { it.trim() }.filter { it.isNotEmpty() }
                if (subParts.size <= 1) {
                    subParts
                } else {
                    // Merge fragments that have NO amount into the adjacent fragment that has an amount
                    val merged = mutableListOf<String>()
                    var pendingPrefix = ""
                    for (part in subParts) {
                        val hasAmt = extractAmountCentsAndSpan(normalizeSpokenAmounts(part)) != null
                        if (hasAmt) {
                            val combined = if (pendingPrefix.isNotEmpty()) "$pendingPrefix $part" else part
                            merged += combined.trim()
                            pendingPrefix = ""
                        } else {
                            if (merged.isEmpty()) {
                                pendingPrefix = if (pendingPrefix.isEmpty()) part else "$pendingPrefix $part"
                            } else {
                                // Check if this fragment looks like a time/context prefix for the NEXT clause
                                if (extractTimestamp(part, System.currentTimeMillis()) != null || part.length <= 4) {
                                    pendingPrefix = if (pendingPrefix.isEmpty()) part else "$pendingPrefix $part"
                                } else {
                                    merged[merged.lastIndex] = "${merged.last()} $part"
                                }
                            }
                        }
                    }
                    if (pendingPrefix.isNotEmpty() && merged.isNotEmpty()) {
                        merged[merged.lastIndex] = "${merged.last()} $pendingPrefix"
                    } else if (pendingPrefix.isNotEmpty()) {
                        merged += pendingPrefix
                    }
                    merged
                }
            }
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        return rough
    }

    private fun parseSingleClause(clause: String, timestamp: Long): ParsedNlBill? {
        val normalized = normalizeSpokenAmounts(clause)
        val amountMatch = extractAmountCentsAndSpan(normalized) ?: return null
        val (amountCents, matchedText) = amountMatch
        if (amountCents <= 0L || amountCents > com.pocket.autoledger.data.model.MoneyFormat.MAX_AMOUNT_CENTS) return null

        val type = detectTransactionType(clause)
        val channel = detectChannel(clause)
        val merchant = extractMerchant(normalized, matchedText, type)

        return ParsedNlBill(
            amountCents = amountCents,
            type = type,
            merchant = merchant,
            channel = channel,
            note = clause.take(40),
            timestamp = timestamp
        )
    }

    internal fun normalizeSpokenAmounts(input: String): String {
        var s = input
        // 1. "半块" -> "0.5元"
        s = cnHalfYuanRegex.replace(s, "0.5元")

        // 1b. "两块五毛五" -> "2.55元"
        s = cnYuanJiaoFenRegex.replace(s) { m ->
            val yuan = parseChineseNumber(m.groupValues[1]) ?: return@replace m.value
            val jiao = parseChineseNumber(m.groupValues[2]) ?: return@replace m.value
            val fen = parseChineseNumber(m.groupValues[3]) ?: return@replace m.value
            "${formatCleanDecimal(yuan + jiao / 10.0 + fen / 100.0)}元"
        }

        // 2. "十八块五" / "一块零五" -> "18.5元" / "1.05元"
        s = cnYuanJiaoRegex.replace(s) { m ->
            val yuan = parseChineseNumber(m.groupValues[1]) ?: return@replace m.value
            val fracRaw = m.groupValues[2]
            val fracVal = parseChineseFraction(fracRaw) ?: return@replace m.value
            val total = yuan + fracVal
            "${formatCleanDecimal(total)}元"
        }

        // 3. "两百三块钱" / "三十五元" -> "230元" / "35元"
        s = cnYuanOnlyRegex.replace(s) { m ->
            val yuan = parseChineseNumber(m.groupValues[1]) ?: return@replace m.value
            "${formatCleanDecimal(yuan)}元"
        }

        // 4. "五毛" -> "0.5元"
        s = cnJiaoOnlyRegex.replace(s) { m ->
            val jiao = parseChineseNumber(m.groupValues[1]) ?: return@replace m.value
            "${formatCleanDecimal(jiao / 10.0)}元"
        }

        // 4b. "18块5毛5" -> "18.55元"
        s = digitalYuanJiaoFenRegex.replace(s) { m ->
            val yuan = m.groupValues[1].toLongOrNull() ?: return@replace m.value
            val jiao = m.groupValues[2].toLongOrNull() ?: 0L
            val fen = m.groupValues[3].toLongOrNull() ?: 0L
            "${formatCleanDecimal(yuan + (jiao * 10L + fen) / 100.0)}元"
        }

        // 5. "18块5" / "18块05" -> "18.5元" / "18.05元"
        s = digitalYuanJiaoRegex.replace(s) { m ->
            val yuan = m.groupValues[1].toLongOrNull() ?: return@replace m.value
            val fracStr = m.groupValues[2]
            val cents = if (fracStr.length == 1) {
                (fracStr.toLongOrNull() ?: 0L) * 10L
            } else {
                fracStr.toLongOrNull() ?: 0L
            }
            val total = yuan + cents / 100.0
            "${formatCleanDecimal(total)}元"
        }

        // 6. Spoken number directly after money verb without unit: "打车三十五", "花了两百三"
        s = cnAfterVerbRegex.replace(s) { m ->
            val verb = m.groupValues[1]
            val cnNum = m.groupValues[2]
            val value = parseChineseNumber(cnNum) ?: return@replace m.value
            "$verb${formatCleanDecimal(value)}元"
        }

        return s
    }

    private fun extractAmountCentsAndSpan(text: String): Pair<Long, String>? {
        val m1 = plainAmountWithUnitRegex.find(text)
        if (m1 != null) {
            val cents = ParserUtils.parsePlainDecimal(m1.groupValues[1]) ?: return null
            if (cents > 0L) return cents to m1.value
        }
        val m2 = currencyPrefixedRegex.find(text)
        if (m2 != null) {
            val cents = ParserUtils.parsePlainDecimal(m2.groupValues[1]) ?: return null
            if (cents > 0L) return cents to m2.value
        }
        // Strip labeled IDs, phone numbers, compact yyyyMMdd dates & clock times before looking for bare numbers
        val withoutNoise = text
            .replace(labeledNonAmountIdRegex, " ")
            .replace(phoneNumberRegex, " ")
            .replace(compactDateRegex, " ")
            .replace(explicitDateRegex, " ")
            .replace(Regex("\\d{4}年"), " ")
            .replace(Regex("\\d{1,2}[:：]\\d{2}"), " ")
        val bareMatches = bareNumberRegex.findAll(withoutNoise).toList()
        if (bareMatches.isNotEmpty()) {
            // Prefer the last bare number in a spoken clause ("瑞幸拿铁 18.5" / "2号线地铁 4")
            val chosen = bareMatches.last()
            val cents = ParserUtils.parsePlainDecimal(chosen.groupValues[1])
            if (cents != null && cents > 0L) return cents to chosen.value
        }
        return null
    }

    private fun detectTransactionType(clause: String): TransactionType {
        // Explicit income has high priority (e.g. "同事还我饭钱60", "收到红包20", "发工资8500")
        if (incomeHints.any { clause.contains(it) }) {
            return TransactionType.INCOME
        }
        if (explicitExpenseHints.any { clause.contains(it) }) {
            return TransactionType.EXPENSE
        }
        if (transferHints.any { clause.contains(it) }) {
            return TransactionType.TRANSFER
        }
        if (clause.contains("转账") || clause.contains("转给")) {
            return TransactionType.TRANSFER
        }
        return TransactionType.EXPENSE
    }

    private fun detectChannel(clause: String): PaymentChannel {
        for ((regex, channel) in channelPatterns) {
            if (regex.containsMatchIn(clause)) return channel
        }
        return PaymentChannel.MANUAL
    }

    private fun extractMerchant(normalizedClause: String, matchedAmountText: String, type: TransactionType): String {
        var text = normalizedClause
            .replace(matchedAmountText, " ")
            .replace(timePrefixNoiseRegex, " ")
            .replace(Regex("用?(微信支付|支付宝|QQ支付|京东支付|美团支付|抖音支付|云闪付|银行卡|信用卡|微信|花呗|白条|零钱)"), " ")
            .replace(Regex("[，,。；;！!？?、:：]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .replace(Regex("^(帮我|请帮我|麻烦|我想|我要|我|记一笔|记账|记个|记一下|消费了?|支出了?|收入了?|花了|花|付了|付|支付了?|用|在|给|又|再|\\s)+"), "")
            .replace(Regex("(花了|花|付了|付|用了|一共|共计|共|总共|消费了?|支付了?|收了|收到|转了|块钱|元钱|块|元|\\s)+$"), "")
            .replace(Regex("(花了|付了|一共|共计|总共|消费了|支付了)"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Strip trailing single filler particles
        text = text.trimEnd('了', '的', '呢', '吧', '啊', '呀').trim()

        if (text.isBlank()) {
            return when (type) {
                TransactionType.INCOME -> "语音收入"
                TransactionType.TRANSFER -> "语音转账"
                TransactionType.EXPENSE -> "语音支出"
            }
        }
        return text.take(22)
    }

    private fun extractTimestamp(clause: String, nowMillis: Long): Long? {
        val zone = ZoneId.systemDefault()
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val today = nowZdt.toLocalDate()

        val targetDate: LocalDate? = when {
            clause.contains("大前天") -> today.minusDays(3)
            clause.contains("前天") -> today.minusDays(2)
            clause.contains("昨天") || clause.contains("昨晚") || clause.contains("昨儿") -> today.minusDays(1)
            clause.contains("今天") || clause.contains("今晚") || clause.contains("今早") -> today
            else -> {
                val m = explicitDateRegex.find(clause)
                if (m != null) {
                    val month = m.groupValues[1].toIntOrNull()
                    val day = m.groupValues[2].toIntOrNull()
                    if (month != null && day != null && month in 1..12 && day in 1..31) {
                        runCatching {
                            var candidate = LocalDate.of(today.year, month, day)
                            if (candidate.isAfter(today.plusDays(7))) {
                                candidate = candidate.minusYears(1)
                            }
                            candidate
                        }.getOrNull()
                    } else null
                } else null
            }
        }

        if (targetDate == null) return null
        val hour = when {
            clause.contains("今早") || clause.contains("早上") || clause.contains("早餐") -> 8
            clause.contains("上午") -> 10
            clause.contains("中午") || clause.contains("午饭") || clause.contains("午餐") -> 12
            clause.contains("下午") -> 15
            clause.contains("昨晚") || clause.contains("今晚") || clause.contains("晚上") || clause.contains("晚饭") -> 19
            else -> nowZdt.hour
        }
        val minute = if (targetDate == today) nowZdt.minute else 0
        return targetDate.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * Converts Chinese spoken numbers like "十八" -> 18, "两百三" -> 230, "三千五百" -> 3500.
     */
    internal fun parseChineseNumber(raw: String): Double? {
        val s = raw.trim()
        if (s.isEmpty()) return null

        val digitMap = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2,
            '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        val unitMap = mapOf('十' to 10, '百' to 100, '千' to 1000, '万' to 10000)

        var total = 0.0
        var section = 0.0
        var currentDigit = -1
        var lastUnit = 0
        var sawZero = false

        for (ch in s) {
            val d = digitMap[ch]
            if (d != null) {
                if (d == 0) {
                    sawZero = true
                    currentDigit = 0
                } else {
                    currentDigit = d
                }
                continue
            }
            val u = unitMap[ch]
            if (u != null) {
                if (u == 10000) {
                    if (currentDigit > 0) {
                        section += currentDigit
                        currentDigit = -1
                    }
                    if (section == 0.0) section = 1.0
                    total += section * 10000.0
                    section = 0.0
                    lastUnit = 10000
                } else {
                    val multiplier = if (currentDigit <= 0) 1 else currentDigit
                    section += multiplier * u
                    currentDigit = -1
                    lastUnit = u
                    sawZero = false
                }
                continue
            }
            return null
        }

        if (currentDigit > 0) {
            // Colloquial shorthand: "两百三" -> 230, "三千五" -> 3500, "两万五" -> 25000 (unless "零" appeared: "两百零三" -> 203)
            val tailValue = if (!sawZero && lastUnit >= 100) {
                currentDigit * (lastUnit / 10.0)
            } else {
                currentDigit.toDouble()
            }
            section += tailValue
        }

        val result = total + section
        return if (result > 0.0) result else null
    }

    private fun parseChineseFraction(raw: String): Double? {
        val digitMap = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2,
            '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        val s = raw.trim()
        if (s.isEmpty()) return null
        // "零五" -> 0.05
        if (s.startsWith("零") && s.length == 2) {
            val fen = digitMap[s[1]] ?: return null
            return fen / 100.0
        }
        // "五" -> 0.50
        if (s.length == 1) {
            val jiao = digitMap[s[0]] ?: return null
            return jiao / 10.0
        }
        // "五五" -> 0.55
        if (s.length == 2) {
            val jiao = digitMap[s[0]] ?: return null
            val fen = digitMap[s[1]] ?: return null
            return jiao / 10.0 + fen / 100.0
        }
        return null
    }

    private fun formatCleanDecimal(value: Double): String {
        val cents = (value * 100.0).roundToLong()
        return if (cents % 100L == 0L) {
            (cents / 100L).toString()
        } else {
            String.format(java.util.Locale.US, "%.2f", cents / 100.0)
                .trimEnd('0')
                .trimEnd('.')
        }
    }
}
