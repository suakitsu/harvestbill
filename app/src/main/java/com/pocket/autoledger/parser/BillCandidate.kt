package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import java.math.BigDecimal

data class BillCandidate(
    val amountCents: Long,
    val type: TransactionType,
    val merchant: String,
    val channel: PaymentChannel,
    val paymentMethod: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val source: CaptureSource,
    val rawSummary: String = "",
    val confidence: Int = 50
) {
    val fingerprint: String
        get() = buildFingerprint(channel, type, amountCents)

    companion object {
        fun buildFingerprint(channel: PaymentChannel, type: TransactionType, amountCents: Long): String {
            return "${channel.name}:${type.name}:$amountCents"
        }
    }
}

internal object ParserUtils {
    private val STRICT_NUMBER_REGEX = Regex(
        """(?:[0-9]{1,12}|[0-9]{1,3}(?:,[0-9]{3}){1,3})(?:\.[0-9]{1,2})?"""
    )
    private val CURRENCY_TOKEN_REGEX = Regex("""[¥￥]\s*([0-9.,]+)""")
    private val SIGNED_AMOUNT_REGEX = Regex("""^[+-]\s*[¥￥]?\s*([0-9.,]+\.[0-9]{1,2})$""")
    private val YUAN_TOKEN_REGEX = Regex("""(?<![0-9.,])([0-9.,]+)\s*元""")
    private val PURE_DECIMAL_REGEX = Regex("""^[0-9,]+\.[0-9]{2}$""")
    private val PAID_LABEL_REGEX = Regex("""实付金额|实付款|实际支付|实际扣款|实付""")
    private val PAID_VALUE_REGEX = Regex("""^[¥￥]?\s*([0-9.,]+)""")
    private val PROMO_THRESHOLD_REGEX = Regex("""满\s*[0-9,.]+\s*元?\s*减""")
    private val EXCLUDED_KEYWORDS = listOf("当前余额", "可用余额", "原支付")
    private val DISCOUNT_KEYWORDS = listOf(
        "优惠", "立减", "满减", "抵扣", "减免", "折扣", "补贴", "返现",
        "立省", "已省", "共省", "代金券", "红包抵", "积分", "原价",
        "运费", "配送费", "账户余额", "余额:", "余额："
    )
    private val SIGN_NODES = setOf("-", "+", "¥", "￥", "-¥", "-￥", "+¥", "+￥")
    private val STRIP_PREFIX_REGEX = Regex("""^[|丨¦¦Il/\\✓✔√○●◎◇◆□■\[\]()（）•·]+\s*""")
    private val STRIP_SUFFIX_REGEX = Regex("""\s*[|丨¦]\s*$""")

    fun parsePlainDecimal(raw: String): Long? {
        val token = raw.trim()
        if (!STRICT_NUMBER_REGEX.matches(token)) return null
        val value = runCatching { BigDecimal(token.replace(",", "")) }.getOrNull() ?: return null
        if (value.signum() <= 0 || value > MoneyFormat.MAX_YUAN) return null
        return runCatching { value.movePointRight(2).longValueExact() }.getOrNull()
            ?.takeIf { it in 1L..MoneyFormat.MAX_AMOUNT_CENTS }
    }

    private fun paidTail(line: String): String? {
        val label = PAID_LABEL_REGEX.find(line) ?: return null
        return line.substring(label.range.last + 1).trimStart()
            .removePrefix(":").removePrefix("：").trimStart()
    }

    private fun amountOnLine(line: String): Long? {
        val tail = paidTail(line)
        if (tail != null) {
            return PAID_VALUE_REGEX.find(tail)?.groupValues?.get(1)?.let(::parsePlainDecimal)
        }
        val token = CURRENCY_TOKEN_REGEX.find(line)?.groupValues?.get(1)
            ?: SIGNED_AMOUNT_REGEX.matchEntire(line)?.groupValues?.get(1)
            ?: YUAN_TOKEN_REGEX.find(line)?.groupValues?.get(1)
            ?: line.takeIf(PURE_DECIMAL_REGEX::matches)
        return token?.let(::parsePlainDecimal)
    }

    fun extractAmountCentsFromLine(line: String): Long? {
        if (EXCLUDED_KEYWORDS.any { line.contains(it) }) return null
        return amountOnLine(line.trim())
    }

    fun extractPrimaryAmountCents(lines: List<String>): Pair<Long, Int>? {
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (EXCLUDED_KEYWORDS.any { line.contains(it) }) continue
            val tail = paidTail(line) ?: continue
            // Explicit actual-paid label terminates search even on ¥0.00 / malformed value (never falls back to order price!)
            return when {
                tail.isEmpty() -> extractAmountAt(lines, i + 1)
                tail == "¥" || tail == "￥" -> splitNumber(lines, i + 1)
                else -> {
                    val match = PAID_VALUE_REGEX.find(tail) ?: return null
                    if (match.range.last == tail.lastIndex) {
                        readNumber(lines, i, match.groupValues[1])
                    } else {
                        parsePlainDecimal(match.groupValues[1])?.let { it to i }
                    }
                }
            }
        }

        for (i in lines.indices) {
            if (isDiscountContext(lines, i)) continue
            val s = lines[i].trim()
            if ('¥' in s || '￥' in s) extractAmountAt(lines, i)?.let { return it }
        }

        for (i in lines.indices) {
            if (isDiscountContext(lines, i)) continue
            if (lines.getOrNull(i + 1)?.trim()?.startsWith(".") == true) {
                splitNumber(lines, i)?.let { return it }
            }
        }

        for (i in lines.indices) {
            if (isDiscountContext(lines, i)) continue
            val s = lines[i].trim()
            if ('¥' in s || '￥' in s) continue
            extractAmountCentsFromLine(s)?.let { return it to i }
            if (lines.getOrNull(i + 1)?.trim() == "元") {
                parsePlainDecimal(s)?.let { return it to i }
            }
        }
        return null
    }

    private fun readNumber(lines: List<String>, i: Int, token: String): Pair<Long, Int>? {
        val next = lines.getOrNull(i + 1)?.trim().orEmpty()
        val full = when {
            next == "." -> {
                val fraction = lines.getOrNull(i + 2)?.trim() ?: return null
                if (fraction.length !in 1..2 || !fraction.all { it in '0'..'9' }) return null
                "$token.$fraction"
            }
            next.startsWith(".") -> token + next
            else -> token
        }
        return parsePlainDecimal(full)?.let { it to i }
    }

    private fun splitNumber(lines: List<String>, i: Int): Pair<Long, Int>? {
        val token = lines.getOrNull(i)?.trim() ?: return null
        return readNumber(lines, i, token)
    }

    fun extractAmountAt(lines: List<String>, startIdx: Int): Pair<Long, Int>? {
        val s = lines.getOrNull(startIdx)?.trim() ?: return null
        if (isDiscountContext(lines, startIdx)) return null
        if (s == "¥" || s == "￥") return splitNumber(lines, startIdx + 1)
        val match = CURRENCY_TOKEN_REGEX.find(s)
        if (match != null && match.range.last == s.lastIndex) {
            return readNumber(lines, startIdx, match.groupValues[1])
        }
        if (s.isNotEmpty() && s.all { it in '0'..'9' || it == ',' || it == '.' }) {
            return readNumber(lines, startIdx, s)
        }
        return extractAmountCentsFromLine(s)?.let { it to startIdx }
    }

    fun isDiscountContext(lines: List<String>, index: Int): Boolean {
        val cur = lines.getOrNull(index)?.trim() ?: return false
        if (EXCLUDED_KEYWORDS.any { cur.contains(it) }) return true
        if (PAID_LABEL_REGEX.containsMatchIn(cur)) return false
        if (isDiscountLine(cur)) return true
        var i = index - 1
        while (i >= 0 && lines[i].trim() in SIGN_NODES) i--
        val prev = lines.getOrNull(i)?.trim() ?: return false
        return isDiscountLine(prev) && amountOnLine(prev) == null
    }

    fun isDiscountLine(text: String): Boolean =
        EXCLUDED_KEYWORDS.any { text.contains(it) } ||
            DISCOUNT_KEYWORDS.any { text.contains(it) } ||
            PROMO_THRESHOLD_REGEX.containsMatchIn(text)

    fun cleanTexts(rawLines: List<String>): List<String> =
        rawLines.flatMap { it.split('\n') }
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= 120 }

    fun stripOcrArtifacts(raw: String): String =
        raw.trim()
            .replace(STRIP_PREFIX_REGEX, "")
            .replace(STRIP_SUFFIX_REGEX, "")
            .trim()
}
