package com.pocket.autoledger.parser

internal object CaptureEvidence {
    private val negative = Regex("未支付|未付款|未转账|支付未成功|付款未成功|支付失败|付款失败|交易失败|转账失败")

    fun negativeScreen(lines: List<String>): Boolean = lines.any(negative::containsMatchIn)

    private const val NUM = """(?:[0-9]{1,3}(?:,[0-9]{3}){1,3}|[0-9]{1,12})(?:\.[0-9]{1,2})?"""
    private const val END = """(?![0-9.,]|\s*[万亿])"""
    private const val PREFIX = """\s*[:：]?\s*(?:为\s*)?(?:人民币|RMB|CNY)?\s*[¥￥]?\s*"""

    private fun labeled(label: String) =
        Regex("(?:$label)$PREFIX($NUM)$END", RegexOption.IGNORE_CASE)

    val actual = labeled("实际扣款|实际支付|实付金额|实付款|实付|本次扣款|本次支出")

    // 通用金额提取器可能识别畸形数字的一部分；不能仅修正优先正则后继续回退。
    private val paidToken = Regex(
        """(?:实际扣款|实际支付|实付金额|实付款|实付|本次扣款|本次支出)""" +
            PREFIX + """([0-9][0-9.,]*)(\s*[万亿])?""", RegexOption.IGNORE_CASE
    )
    private val plain = Regex(NUM)
    fun invalidPaid(text: String): Boolean = paidToken.findAll(text).any {
        // 英文逗号也可以是金额与下一个字段之间的标点。
        val token = it.groupValues[1].trimEnd(',')
        !plain.matches(token) || it.groupValues[2].isNotEmpty()
    }

    private val refundMarker = Regex("退款|退回|退货|消费撤销")
    fun refundNotice(text: String) = refundMarker.containsMatchIn(text)

    private val specificRefund = labeled("本次退款(?:金额)?|退款金额")
    private val otherRefund = labeled(
        "退款(?:成功|到账|入账)?|(?:原路)?退回|已退回|退货入账|消费撤销入账"
    )
    private val trailingRefund = Regex(
        """(?<![0-9.,])($NUM)$END\s*元?\s*(?:已退款|已原路退回|退款成功|退款到账|已退回)"""
    )
    private val incomeAmount = labeled("转账存入|转入存入|存入|收款(?:金额)?|入账|到账|收入|转入")
    private val transferAmount = labeled("提现|转入余额宝|转入零钱通|信用卡还款|还款金额|转账金额")

    private fun amount(pattern: Regex, text: String): Long? =
        pattern.find(text)?.groupValues?.get(1)?.let { ParserUtils.parsePlainDecimal(it) }

    fun refund(text: String): Long? =
        amount(specificRefund, text) ?: amount(otherRefund, text) ?: amount(trailingRefund, text)
    fun income(text: String): Long? = amount(incomeAmount, text)
    fun transfer(text: String): Long? = amount(transferAmount, text)

    private val selfSent = listOf(
        "我发送的红包", "我发出的红包", "我发的红包", "我的红包", "红包已发出",
        "发红包成功", "等待对方领取"
    )
    private val zeroClaimedRegex = Regex("""已领取\s*0\s*/\s*[1-9]\d*""")
    private val zeroClaimedRemaining = Regex("""已领取\s*0\s*/\s*1\D{0,6}剩余\s*[¥￥]?\s*($NUM)$END""")
    fun sent(lines: List<String>): Boolean =
        lines.any { line -> selfSent.any { line.contains(it) } } ||
            (lines.any { zeroClaimedRegex.containsMatchIn(it) } &&
                lines.any { it.contains("发送的红包") || it.contains("的红包") || it.contains("红包") })

    private val explicitTotal = labeled("红包总额|红包金额")
    private val sharedTotalCurrency = Regex(
        """共\s*(?:[¥￥]\s*($NUM)$END|($NUM)$END\s*元)"""
    )
    private fun summary(line: String) = line.contains("已领取") || line.contains("个红包共") ||
        line.contains("总额") || line.contains("剩余") || line.contains("共")

    fun receivedAmount(lines: List<String>): Long? =
        ParserUtils.extractPrimaryAmountCents(lines.takeWhile { !summary(it) })?.first

    fun sentAmount(lines: List<String>): Long? {
        if (!sent(lines)) return null
        for (line in lines) {
            amount(explicitTotal, line)?.let { return it }
        }
        for (line in lines) {
            sharedTotalCurrency.find(line)?.let { m ->
                val raw = m.groupValues[1].ifBlank { m.groupValues[2] }
                ParserUtils.parsePlainDecimal(raw)?.let { return it }
            }
        }
        for (line in lines) {
            amount(zeroClaimedRemaining, line)?.let { return it }
        }
        return receivedAmount(lines)
    }
}
