package com.pocket.autoledger.data.model

import java.text.DecimalFormat
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.roundToLong

enum class TransactionType(val label: String) {
    EXPENSE("支出"),
    INCOME("收入"),
    TRANSFER("其他");

    companion object {
        fun fromName(name: String): TransactionType =
            entries.firstOrNull { it.name == name } ?: EXPENSE
    }
}

enum class PaymentChannel(val label: String, val shortLabel: String) {
    WECHAT("微信支付", "微信"),
    ALIPAY("支付宝", "支付宝"),
    QQ("QQ支付", "QQ"),
    JD("京东支付", "京东"),
    TAOBAO("淘宝支付", "淘宝"),
    MEITUAN("美团支付", "美团"),
    DOUYIN("抖音支付", "抖音"),
    PDD("拼多多支付", "拼多多"),
    UNIONPAY("云闪付", "云闪付"),
    BANK("银行卡", "银行"),
    MANUAL("手动记账", "手动"),
    OTHER("其他", "其他");

    fun isEcommerceOrWallet(): Boolean = this in setOf(WECHAT, ALIPAY, QQ, JD, TAOBAO, MEITUAN, DOUYIN, PDD)

    companion object {
        fun fromName(name: String): PaymentChannel =
            entries.firstOrNull { it.name == name } ?: OTHER
    }
}

enum class CaptureSource(val label: String) {
    MANUAL("手动录入"),
    ACCESSIBILITY("无障碍识别"),
    NOTIFICATION("通知栏识别"),
    OCR("离线OCR识图"),
    VOICE("语音记账"),
    AI_CHAT("AI对话记账");

    companion object {
        fun fromName(name: String): CaptureSource =
            entries.firstOrNull { it.name == name } ?: MANUAL
    }
}

enum class RecordMode(val label: String, val description: String) {
    FLOATING_CONFIRM("悬浮窗确认（推荐）", "付款后弹出轻浮层核对分类，倒计时结束自动入账"),
    SILENT_AUTO("静默自动入账", "后台直接分类写入账本，仅发送一条轻提示通知");

    companion object {
        fun fromName(name: String): RecordMode =
            entries.firstOrNull { it.name == name } ?: FLOATING_CONFIRM
    }
}

enum class RuleMatchMode(val label: String) {
    EXACT_MERCHANT("精确商户"),
    CONTAINS_KEYWORD("关键词包含"),
    REGEX("正则匹配");

    companion object {
        fun fromName(name: String): RuleMatchMode =
            entries.firstOrNull { it.name == name } ?: CONTAINS_KEYWORD
    }
}

enum class RuleSource(val label: String) {
    USER_LEARNED("手动学习"),
    AI_LEARNED("AI学习"),
    BUILTIN("内置词库");

    companion object {
        fun fromName(name: String): RuleSource =
            entries.firstOrNull { it.name == name } ?: BUILTIN
    }
}

enum class CaptureStatus(val label: String) {
    RECORDED("已记账"),
    MERGED("已合并补全"),
    IGNORED_DUPLICATE("重复已略过"),
    IGNORED_USER("用户忽略"),
    UNMATCHED("未匹配账单"),
    DEBUG_DUMP("节点抓包")
}

object MoneyFormat {
    private val plainFormat = DecimalFormat("0.00")

    fun centsToYuanString(cents: Long): String {
        val sign = if (cents < 0) "-" else ""
        val absCents = abs(cents)
        return "$sign${plainFormat.format(absCents / 100.0)}"
    }

    fun centsToDisplay(cents: Long, type: TransactionType): String {
        val base = "¥${centsToYuanString(abs(cents))}"
        return when (type) {
            TransactionType.EXPENSE -> "-$base"
            TransactionType.INCOME -> "+$base"
            TransactionType.TRANSFER -> base
        }
    }

    val MAX_YUAN: BigDecimal = BigDecimal("999999999999.99")
    const val MAX_AMOUNT_CENTS: Long = 99_999_999_999_999L

    fun parseYuanToCents(raw: String): Long? {
        val cleaned = raw
            .replace(",", "")
            .replace("，", "")
            .replace("¥", "")
            .replace("￥", "")
            .replace("元", "")
            .replace("RMB", "", ignoreCase = true)
            .replace("CNY", "", ignoreCase = true)
            .replace("+", "")
            .replace("-", "")
            .trim()
        if (cleaned.isEmpty()) return null
        val bd = runCatching { BigDecimal(cleaned) }.getOrNull() ?: return null
        if (bd.signum() <= 0 || bd > MAX_YUAN) return null
        val cents = runCatching {
            bd.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        }.getOrNull() ?: return null
        return cents.takeIf { it in 1L..MAX_AMOUNT_CENTS }
    }
}
