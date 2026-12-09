package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode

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
    // Matches ¥12.34, ￥1,234.50, -12.34, +12.34, 12.34元 (up to 12 integer digits = 9999亿, with trailing digit guard)
    private val CURRENCY_AMOUNT_REGEX = Regex("""[¥￥]\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.])""")
    private val SIGNED_AMOUNT_REGEX = Regex("""^[+-]\s*[¥￥]?\s*([0-9]{1,12}(?:,[0-9]{3})*\.[0-9]{1,2})$""")
    private val YUAN_AMOUNT_REGEX = Regex("""(?<![0-9.])([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)\s*元""")
    private val PURE_DECIMAL_REGEX = Regex("""^([0-9]{1,12}(?:,[0-9]{3})*\.[0-9]{2})$""")
    private val PROMO_THRESHOLD_REGEX = Regex("""满\s*[0-9,.]+\s*元?\s*减""")
    private val PAID_PREFIX_AMOUNT_REGEX = Regex(
        """(?:实付款|实际支付|实际扣款|实付)\s*[:：]?\s*[¥￥]?\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.])\s*元?"""
    )
    private val PAID_ONLY_LABELS = setOf("实付", "实付款", "实际支付", "实际扣款")
    private val NON_PRIMARY_AMOUNT_LABELS = setOf("运费", "配送费", "账户余额", "可用余额", "当前余额", "原价", "商品原价")

    fun extractAmountCentsFromLine(line: String): Long? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null

        CURRENCY_AMOUNT_REGEX.find(trimmed)?.groupValues?.get(1)?.let {
            return parsePlainDecimal(it)
        }
        SIGNED_AMOUNT_REGEX.find(trimmed)?.groupValues?.get(1)?.let {
            return parsePlainDecimal(it)
        }
        YUAN_AMOUNT_REGEX.find(trimmed)?.groupValues?.get(1)?.let {
            return parsePlainDecimal(it)
        }
        PURE_DECIMAL_REGEX.find(trimmed)?.groupValues?.get(1)?.let {
            return parsePlainDecimal(it)
        }
        return null
    }

    /**
     * Handles:
     * - Single nodes: ["¥2.97"] or ["2.97"]
     * - Split currency nodes: ["¥", "2.97"]
     * - Split big/small font nodes: ["¥", "2", ".97"], ["¥", "2", ".", "97"], ["2", ".97"]
     * Strictly skips both single-line discounts ("已优惠¥2.00") AND two-column discount rows
     * (e.g. ["立减优惠", "-¥0.03"] in Douyin/Alipay/WeChat/Meituan payment success pages).
     */
    fun extractPrimaryAmountCents(lines: List<String>): Pair<Long, Int>? {
        // Pass 0: Explicit paid-amount label ("实付¥28.00", "实付¥28.00，已立减¥2.00", or ["实付", "¥", "2", ".97"] / ["实付", "28.00"])
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("原支付")) continue
            PAID_PREFIX_AMOUNT_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { num ->
                parsePlainDecimal(num)?.let { return it to i }
            }
            val bareLabel = line.trimEnd(':', '：')
            if (bareLabel in PAID_ONLY_LABELS && i + 1 < lines.size) {
                extractAmountAt(lines, i + 1)?.let { return it }
            }
        }

        // Pass 1: Explicit currency-prefixed amounts (single or split across 2-4 nodes), skipping discount/freight/balance contexts
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (isDiscountContext(lines, i)) continue

            if (line == "¥" || line == "￥") {
                tryParseSplitNumberAfterCurrency(lines, i + 1)?.let { return it }
                continue
            }

            if (line.contains("¥") || line.contains("￥")) {
                val cents = extractAmountCentsFromLine(line)
                if (cents != null) return cents to i
            }
        }

        // Pass 2: Split integer + decimal without explicit currency node (e.g. ImageView ¥ + ["2", ".97"] or ["2", ".", "97"])
        for (i in lines.indices) {
            if (isDiscountContext(lines, i)) continue
            tryParseSplitIntegerDecimal(lines, i)?.let { return it }
        }

        // Pass 3: Plain decimal amounts (e.g. ImageView ¥ + ["2.97"]) OR split integer/decimal + "元" (["100", "元"])
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (isDiscountContext(lines, i)) continue
            val cents = extractAmountCentsFromLine(line)
            if (cents != null) return cents to i
            if (lines.getOrNull(i + 1)?.trim() == "元") {
                parsePlainDecimal(line)?.let { return it to i }
            }
        }
        return null
    }

    /**
     * Parses a single or split amount starting strictly at [startIdx] (e.g. after a "实付" label),
     * properly handling ["¥", "2", ".97"], ["¥", "2.97"], ["2", ".97"], ["28.00"], and integer ["12"].
     */
    fun extractAmountAt(lines: List<String>, startIdx: Int): Pair<Long, Int>? {
        if (startIdx !in lines.indices) return null
        val cur = lines[startIdx].trim()
        if (isDiscountLine(cur)) return null
        if (cur == "¥" || cur == "￥") {
            return tryParseSplitNumberAfterCurrency(lines, startIdx + 1)
        }
        tryParseSplitIntegerDecimal(lines, startIdx)?.let { return it }
        extractAmountCentsFromLine(cur)?.let { return it to startIdx }
        if (cur.all { it.isDigit() || it == ',' } && cur.isNotEmpty() && cur.count { it.isDigit() } in 1..12) {
            parsePlainDecimal(cur)?.let { return it to startIdx }
        }
        return null
    }

    private fun tryParseSplitNumberAfterCurrency(lines: List<String>, startIdx: Int): Pair<Long, Int>? {
        if (startIdx >= lines.size) return null
        val first = lines[startIdx].trim()
        // Case A: ["¥", "2.97"]
        parsePlainDecimal(first)?.let { cents ->
            // Check if followed by ".97" when first is pure integer like ["¥", "2", ".97"]
            val second = lines.getOrNull(startIdx + 1)?.trim().orEmpty()
            if (!first.contains('.') && second.startsWith(".") && second.length in 2..3) {
                parsePlainDecimal(first + second)?.let { return it to startIdx }
            }
            val third = lines.getOrNull(startIdx + 2)?.trim().orEmpty()
            if (!first.contains('.') && second == "." && third.all { it.isDigit() } && third.length in 1..2) {
                parsePlainDecimal("$first.$third")?.let { return it to startIdx }
            }
            return cents to startIdx
        }
        return null
    }

    private fun tryParseSplitIntegerDecimal(lines: List<String>, idx: Int): Pair<Long, Int>? {
        val cur = lines[idx].trim()
        val digitCount = cur.count { it.isDigit() }
        if (cur.isEmpty() || !cur.all { it.isDigit() || it == ',' } || digitCount !in 1..12) return null
        val next = lines.getOrNull(idx + 1)?.trim().orEmpty()
        if (next.startsWith(".") && next.length in 2..3 && next.drop(1).all { it.isDigit() }) {
            parsePlainDecimal(cur + next)?.let { return it to idx }
        }
        val third = lines.getOrNull(idx + 2)?.trim().orEmpty()
        if (next == "." && third.length in 1..2 && third.all { it.isDigit() }) {
            parsePlainDecimal("$cur.$third")?.let { return it to idx }
        }
        return null
    }

    fun isDiscountContext(lines: List<String>, index: Int): Boolean {
        val cur = lines.getOrNull(index)?.trim().orEmpty()
        // An explicit paid-amount line starts a new field and is never poisoned by a preceding discount row
        if (PAID_PREFIX_AMOUNT_REGEX.containsMatchIn(cur) && !cur.startsWith("原支付")) return false
        if (isDiscountLine(cur)) return true

        val prev = lines.getOrNull(index - 1)?.trim().orEmpty()
        // Only treat prev as a dangling label for `cur` if `prev` does NOT already contain its own self-contained amount!
        if (prev.isNotEmpty() && isDiscountLine(prev) && extractAmountCentsFromLine(prev) == null) return true

        // Handle 3-node ["立减优惠", "-", "¥0.03"] and 4-node ["立减优惠", "-", "¥", "0.03"] discount spans
        val isTokenSign = { s: String -> s == "-" || s == "¥" || s == "￥" || s == "-¥" || s == "-￥" }
        val prev2 = lines.getOrNull(index - 2)?.trim().orEmpty()
        if (prev2.isNotEmpty() && isDiscountLine(prev2) && extractAmountCentsFromLine(prev2) == null && isTokenSign(prev)) {
            return true
        }
        val prev3 = lines.getOrNull(index - 3)?.trim().orEmpty()
        if (prev3.isNotEmpty() && isDiscountLine(prev3) && extractAmountCentsFromLine(prev3) == null && isTokenSign(prev) && isTokenSign(prev2)) {
            return true
        }
        return false
    }

    fun isDiscountLine(text: String): Boolean {
        val t = text.trim()
        if (t.trimEnd(':', '：') in NON_PRIMARY_AMOUNT_LABELS) return true
        if (PROMO_THRESHOLD_REGEX.containsMatchIn(t)) return true
        return t.contains("优惠") ||
            t.contains("立减") ||
            t.contains("满减") ||
            t.contains("抵扣") ||
            t.contains("减免") ||
            t.contains("折扣") ||
            t.contains("补贴") ||
            t.contains("返现") ||
            t.contains("立省") ||
            t.contains("已省") ||
            t.contains("共省") ||
            t.contains("代金券") ||
            t.contains("红包抵") ||
            t.contains("积分") ||
            t.contains("原价") ||
            t.contains("运费") ||
            t.contains("配送费") ||
            t.contains("账户余额") ||
            t.contains("可用余额") ||
            t.contains("余额:") ||
            t.contains("余额：")
    }

    fun parsePlainDecimal(raw: String): Long? {
        val cleaned = raw.replace(",", "").trim()
        if (cleaned.isEmpty()) return null
        val bd = runCatching { BigDecimal(cleaned) }.getOrNull() ?: return null
        if (bd.signum() <= 0 || bd > MoneyFormat.MAX_YUAN) return null
        val cents = runCatching {
            bd.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        }.getOrNull() ?: return null
        return cents.takeIf { it in 1L..MoneyFormat.MAX_AMOUNT_CENTS }
    }

    fun cleanTexts(rawLines: List<String>): List<String> {
        return rawLines
            .flatMap { it.split('\n') }
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= 120 }
    }

    /**
     * Strips stray OCR icon artifacts like "|转账", "✓¥150.00", "○美团", "丨星巴克".
     */
    fun stripOcrArtifacts(raw: String): String {
        return raw.trim()
            .replace(Regex("""^[|丨¦¦Il/\\✓✔√○●◎◇◆□■\[\]()（）•·]+\s*"""), "")
            .replace(Regex("""\s*[|丨¦]\s*$"""), "")
            .trim()
    }
}
