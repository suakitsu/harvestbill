package com.pocket.autoledger.parser

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType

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
    // Matches ¥12.34, ￥1,234.50, -12.34, +12.34, 12.34元
    private val CURRENCY_AMOUNT_REGEX = Regex("""[¥￥]\s*([0-9]{1,7}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)""")
    private val SIGNED_AMOUNT_REGEX = Regex("""^[+-]\s*[¥￥]?\s*([0-9]{1,7}(?:,[0-9]{3})*\.[0-9]{1,2})$""")
    private val YUAN_AMOUNT_REGEX = Regex("""([0-9]{1,7}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)\s*元""")
    private val PURE_DECIMAL_REGEX = Regex("""^([0-9]{1,7}(?:,[0-9]{3})*\.[0-9]{2})$""")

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
        // Pass 1: Explicit currency-prefixed amounts (single or split across 2-4 nodes), skipping discount contexts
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
        if (cur.isEmpty() || !cur.all { it.isDigit() || it == ',' } || cur.length > 9) return null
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
        if (isDiscountLine(cur)) return true
        val prev = lines.getOrNull(index - 1)?.trim().orEmpty()
        if (prev.isNotEmpty() && isDiscountLine(prev)) return true
        // Also handle ["立减优惠", "-", "¥", "0.03"] where discount label is 2 nodes before
        val prev2 = lines.getOrNull(index - 2)?.trim().orEmpty()
        if (prev2.isNotEmpty() && isDiscountLine(prev2) && (prev == "-" || prev == "¥" || prev == "￥" || prev == "-¥" || prev == "-￥")) {
            return true
        }
        return false
    }

    fun isDiscountLine(text: String): Boolean {
        return text.contains("优惠") ||
            text.contains("立减") ||
            text.contains("满减") ||
            text.contains("抵扣") ||
            text.contains("减免") ||
            text.contains("折扣") ||
            text.contains("补贴") ||
            text.contains("返现") ||
            text.contains("立省") ||
            text.contains("已省") ||
            text.contains("共省") ||
            text.contains("代金券") ||
            text.contains("红包抵") ||
            text.contains("积分") ||
            text.contains("原价") ||
            text.contains("余额:") ||
            text.contains("余额：")
    }

    fun parsePlainDecimal(raw: String): Long? {
        val cleaned = raw.replace(",", "").trim()
        val value = cleaned.toDoubleOrNull() ?: return null
        if (value <= 0.0 || value > 10_000_000.0) return null
        return Math.round(value * 100.0)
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
