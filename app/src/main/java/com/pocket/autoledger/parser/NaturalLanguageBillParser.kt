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
    private const val CN_DIGITS = "零〇一二两三四五六七八九十百千万亿"
    private val cnYuanJiaoFenRegex = Regex("([$CN_DIGITS]+)[块元]([一二两三四五六七八九])[毛角]([一二两三四五六七八九])分?")
    private val cnYuanJiaoRegex = Regex("([$CN_DIGITS]+)[块元](零?[$CN_DIGITS]+)[毛角]?")
    private val cnYuanOnlyRegex = Regex("([$CN_DIGITS]+)(?:块钱|元钱|块|元)")
    private val cnJiaoOnlyRegex = Regex("([一二两三四五六七八九])[毛角]")
    private val cnHalfYuanRegex = Regex("半块(?:钱)?")
    private val cnAfterVerbRegex = Regex("(花了|花|付了|付|买了|买|收了|收到|转了|转账|打车|吃了|喝了|给了|给|赚了|挣了|共|一共|共计|发了|工资|奖金|报销|退款|还我|还了我|红包|房租|水电|外卖|咖啡|奶茶|火锅|聚餐)\\s*([$CN_DIGITS]++)(?![0-9.${CN_DIGITS}个杯份件次人天月日号点分秒])")

    private val explicitDateRegex = Regex("""(?<!\d)(?:(\d+)年)?(\d+)月(\d+)[日号]""")
    private val question = Regex("""[?？]|多少|是否|是不是|有没有|哪几|了吗|了没|么[啊呢]?$|吗|请问|^(?:帮我算|查一下|看看)""")
    private val nonBill = Regex("""预算|计划|打算|准备|预计|将要|想要|想买|要买|明天|后天|取消|撤销|失败|待付|差点|(?:不|别)要记|不记|(?:还没|没有|没|尚未|未|不)(?:有)?(?:买|花|付|支付|消费|收|转|扣|记|打车|吃|喝)""")
    private val negativeMoney = Regex("""[-－−负]\s*(?:人民币|[¥￥])?\s*[0-9零〇一二两三四五六七八九十百千万亿]""")
    private val timePrefixNoiseRegex = Regex("(大前天|前天|昨天|昨晚|昨儿|今天|今晚|今早|上午|中午|下午|晚上|刚才|刚刚|\\d{1,2}月\\d{1,2}[日号]|\\d{1,2}[:：]\\d{2})")

    fun isLedgerQuestion(text: String): Boolean =
        question.containsMatchIn(text.trim()) || queryHints.any { it in text }

    fun parseBills(rawText: String, nowMillis: Long = System.currentTimeMillis()): List<ParsedNlBill> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty() || question.containsMatchIn(cleaned) ||
            nonBill.containsMatchIn(cleaned) || negativeMoney.containsMatchIn(cleaned)) return emptyList()
        if (queryHints.any { it != "一共花了" && it in cleaned }) return emptyList()

        val clauses = splitIntoBillClauses(cleaned)
        val results = mutableListOf<ParsedNlBill>()
        var inheritedTimestamp = nowMillis

        for (clause in clauses) {
            val clauseTs = extractTimestamp(clause, nowMillis)
            if (clauseTs == null && explicitDateRegex.containsMatchIn(clause)) continue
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

    private const val MONEY_DIGITS = "0-9零〇一二两三四五六七八九"
    private val unitMoney = Regex(
        "(?<![0-9.$CN_DIGITS])([0-9$CN_DIGITS]+(?:\\.[0-9]+)?(?:[万亿][0-9$CN_DIGITS]*)?)[块元]钱?" +
            "(?:([$MONEY_DIGITS])[角毛](?:([$MONEY_DIGITS])分?)?|([$MONEY_DIGITS])分|([$MONEY_DIGITS]{1,2})(?![个杯份件次人天月日号点分秒]))?"
    )
    private val smallMoney = Regex("(?<![0-9.$CN_DIGITS])([$MONEY_DIGITS])[角毛](?:([$MONEY_DIGITS])分?)?")
    private fun digit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        '〇' -> 0
        '两' -> 2
        else -> "零一二三四五六七八九".indexOf(c)
    }

    internal fun normalizeSpokenAmounts(input: String): String {
        var s = cnHalfYuanRegex.replace(input, "0.5元")
        s = unitMoney.replace(s) { m ->
            val raw = m.groupValues[1]
            val yuan = if (raw.all { it in '0'..'9' || it == '.' }) raw.toBigDecimalOrNull()
                else parseChineseNumber(raw)?.let { java.math.BigDecimal.valueOf(it) }
            if (yuan == null) return@replace "金额无效"
            val g = m.groupValues
            val cents = when {
                g[2].isNotEmpty() -> 10 * digit(g[2][0]) + (g[3].firstOrNull()?.let(::digit) ?: 0)
                g[4].isNotEmpty() -> digit(g[4][0])
                g[5].isNotEmpty() -> 10 * digit(g[5][0]) + (g[5].getOrNull(1)?.let(::digit) ?: 0)
                else -> 0
            }
            val total = yuan.add(java.math.BigDecimal.valueOf(cents.toLong(), 2)).stripTrailingZeros()
            if (total.scale() > 2) "金额无效" else "${total.toPlainString()}元"
        }
        s = smallMoney.replace(s) { m ->
            val j = digit(m.groupValues[1][0])
            val f = m.groupValues[2].firstOrNull()?.let(::digit) ?: 0
            "0.$j${f}元"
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
        // 不去掉“信用卡/花呗/余额宝”，它们也可能是转账的目标账户。
        val action = clause.replace(Regex("支付宝|微信支付|QQ支付|京东支付|美团支付|抖音支付|云闪付"), " ")
        return when {
            Regex("(?:给|向|为).{1,12}(?:发放?|支付)工资|发放员工工资").containsMatchIn(action) ->
                TransactionType.EXPENSE
            incomeHints.any { it in action } -> TransactionType.INCOME
            transferHints.any { it in action } -> TransactionType.TRANSFER
            explicitExpenseHints.any { it in action } -> TransactionType.EXPENSE
            "转账" in action || "转给" in action -> TransactionType.TRANSFER
            else -> TransactionType.EXPENSE
        }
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
            .replace(explicitDateRegex, " ")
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

        val m = explicitDateRegex.find(clause)
        val targetDate: LocalDate? = when {
            m != null -> {
                val y = m.groupValues[1]
                if (y.isNotEmpty() && (y.length != 4 || y == "0000")) return null
                val month = m.groupValues[2].toIntOrNull() ?: return null
                val day = m.groupValues[3].toIntOrNull() ?: return null
                runCatching {
                    val year = y.toIntOrNull() ?: today.year
                    val date = LocalDate.of(year, month, day)
                    if (y.isEmpty() && date.isAfter(today.plusDays(7))) {
                        LocalDate.of(year - 1, month, day)
                    } else date
                }.getOrNull()
            }
            clause.contains("大前天") -> today.minusDays(3)
            clause.contains("前天") -> today.minusDays(2)
            clause.contains("昨天") || clause.contains("昨晚") || clause.contains("昨儿") -> today.minusDays(1)
            clause.contains("今天") || clause.contains("今晚") || clause.contains("今早") -> today
            else -> null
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
        val text = raw.trim()
        if (text.isEmpty() || text.length > 64) return null

        fun parse(s: String, level: Int): Double? {
            if (s.isEmpty()) return null
            if (level > 0) {
                val symbol = if (level == 2) '亿' else '万'
                val scale = if (level == 2) 100000000.0 else 10000.0
                val i = s.indexOf(symbol)
                if (i < 0) return parse(s, level - 1)
                if (i == 0 || i != s.lastIndexOf(symbol)) return null
                val left = parse(s.substring(0, i), level - 1) ?: return null
                val right = s.substring(i + 1)
                val tail = when {
                    right.isEmpty() -> 0.0
                    right.length == 1 && digit(right[0]) >= 0 -> digit(right[0]) * scale / 10
                    else -> parse(right, level - 1) ?: return null
                }
                return left * scale + tail
            }

            s.toDoubleOrNull()?.let { return it.takeIf { n -> n.isFinite() && n >= 0 } }
            var total = 0.0
            var value = 0.0
            var count = 0
            var previous = 10000
            for (ch in s) {
                val d = digit(ch)
                if (d >= 0) {
                    value = value * 10 + d
                    count++
                    continue
                }
                val unit = when (ch) {
                    '十' -> 10
                    '百' -> 100
                    '千' -> 1000
                    else -> return null
                }
                if (unit >= previous || (count == 0 && unit != 10)) return null
                total += (if (count == 0) 1.0 else value) * unit
                previous = unit
                value = 0.0
                count = 0
            }
            val implied = count == 1 && previous in 100..1000
            return total + value * (if (implied) previous / 10 else 1)
        }
        return parse(text, 2)?.takeIf { it.isFinite() && it > 0 }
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
