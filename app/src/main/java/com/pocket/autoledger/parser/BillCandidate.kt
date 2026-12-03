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
     * Handles split nodes like ["¥", "28.50"] as well as single nodes like ["¥28.50"].
     */
    fun extractPrimaryAmountCents(lines: List<String>): Pair<Long, Int>? {
        for (i in lines.indices) {
            val line = lines[i].trim()
            if ((line == "¥" || line == "￥") && i + 1 < lines.size) {
                val next = lines[i + 1].trim()
                val cents = parsePlainDecimal(next)
                if (cents != null) return cents to (i + 1)
            }
            // Prefer lines with explicit currency symbol or exact 2-decimal display
            if (line.contains("¥") || line.contains("￥")) {
                // Skip coupon/discount lines such as "已优惠¥2.00" or "立减¥1.50"
                if (isDiscountLine(line)) continue
                val cents = extractAmountCentsFromLine(line)
                if (cents != null) return cents to i
            }
        }
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (isDiscountLine(line)) continue
            val cents = extractAmountCentsFromLine(line)
            if (cents != null) return cents to i
        }
        return null
    }

    fun isDiscountLine(text: String): Boolean {
        return text.contains("优惠") ||
            text.contains("立减") ||
            text.contains("满减") ||
            text.contains("抵扣") ||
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
