package com.pocket.autoledger.data.model

import java.math.BigDecimal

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
    AI_CHAT("AI对话记账"),
    SCHEDULED("定时记账");

    companion object {
        fun fromName(name: String): CaptureSource =
            entries.firstOrNull { it.name == name } ?: MANUAL
    }
}

enum class ScheduleFrequency(val label: String) {
    DAILY("每天"),
    INTERVAL("每隔几天"),
    WEEKLY("每周"),
    MONTHLY("每月");

    companion object {
        fun fromNameOrNull(name: String?): ScheduleFrequency? {
            val normalized = name?.trim()?.uppercase(java.util.Locale.ROOT).orEmpty()
            return entries.firstOrNull { it.name == normalized }
        }

        fun fromName(name: String): ScheduleFrequency =
            fromNameOrNull(name) ?: DAILY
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
    val MAX_YUAN: BigDecimal = BigDecimal("999999999999.99")
    const val MAX_AMOUNT_CENTS: Long = 99_999_999_999_999L

    private val yuanPattern = Regex(
        """[+-]?[ \t]*(?:[¥￥]|(?i:RMB|CNY))?[ \t]*([0-9]+|[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,3}(?:，[0-9]{3})+)(\.[0-9]{1,2})?(?:[ \t]*元)?"""
    )

    fun centsToYuanString(cents: Long): String =
        BigDecimal.valueOf(cents, 2).toPlainString()

    fun centsToDisplay(cents: Long, type: TransactionType): String {
        val base = "¥${BigDecimal.valueOf(cents, 2).abs().toPlainString()}"
        return when (type) {
            TransactionType.EXPENSE -> "-$base"
            TransactionType.INCOME -> "+$base"
            TransactionType.TRANSFER -> base
        }
    }

    fun parseYuanToCents(raw: String): Long? {
        val trimmed = raw.trim()
        val match = yuanPattern.matchEntire(trimmed) ?: return null
        val integer = match.groupValues[1]
            .replace(",", "")
            .replace("，", "")
            .trimStart('0')
            .ifEmpty { "0" }
        if (integer.length > 12) return null

        val cents = runCatching {
            BigDecimal(integer + match.groupValues[2])
                .movePointRight(2)
                .longValueExact()
        }.getOrNull() ?: return null
        return cents.takeIf { it in 1L..MAX_AMOUNT_CENTS }
    }
}
