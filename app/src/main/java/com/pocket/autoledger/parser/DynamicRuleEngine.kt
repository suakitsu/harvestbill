package com.pocket.autoledger.parser

import android.content.Context
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class DynamicNotificationRule(
    val id: String,
    val name: String,
    val packagePatterns: List<String>,
    val titleKeywords: List<String>,
    val mustContainAny: List<String>,
    val mustContainActionAny: List<String>,
    val excludeAny: List<String>,
    val type: TransactionType,
    val channel: PaymentChannel,
    val amountRegex: Regex?,
    val merchantRegex: Regex?,
    val methodRegex: Regex?,
    val defaultMerchant: String,
    val defaultMethod: String,
    val enabled: Boolean,
    val rawAmountPattern: String = "",
    val rawMerchantPattern: String = "",
    val rawMethodPattern: String = ""
)

data class DynamicScreenRule(
    val id: String,
    val name: String,
    val packageNames: Set<String>,
    val triggerAny: List<String>,
    val guardNone: List<String>,
    val cutoffMarkers: List<String>,
    val amountHints: List<String>,
    val type: TransactionType = TransactionType.EXPENSE,
    val channel: PaymentChannel,
    val defaultMerchant: String,
    val defaultMethod: String,
    val enabled: Boolean
)

data class CaptureRulePack(
    val version: Int = 1,
    val updatedAt: String = "",
    val description: String = "",
    val extraEcommercePackages: Map<String, PaymentChannel> = emptyMap(),
    val extraSmsPackages: Set<String> = emptySet(),
    val extraBankPackages: Set<String> = emptySet(),
    val extraScreenAllowClasses: List<String> = emptyList(),
    val genericMerchantNames: Set<String> = emptySet(),
    val notificationRules: List<DynamicNotificationRule> = emptyList(),
    val screenRules: List<DynamicScreenRule> = emptyList()
) {
    // Rebuild the package index only when a new rule pack is published.
    internal val screenPackages = buildSet {
        addAll(extraEcommercePackages.keys)
        screenRules.filter { it.enabled }.forEach { addAll(it.packageNames) }
    }
    internal val notificationPackages = buildSet {
        addAll(extraSmsPackages)
        addAll(extraBankPackages)
        notificationRules.filter { it.enabled }.forEach { rule ->
            addAll(rule.packagePatterns.filter { '.' in it })
        }
    }
}

data class RuleEngineStatus(
    val version: Int = 1,
    val updatedAt: String = "内置默认",
    val sourceLabel: String = "内置规则库",
    val notificationRuleCount: Int = 0,
    val screenRuleCount: Int = 0,
    val extraPackageCount: Int = 0,
    val hasCustomOverlay: Boolean = false,
    val generation: Long = 0L
)

/**
 * Zero-overhead, hot-updatable externalized JSON rule engine.
 *
 * Layered storage (prevents cloud hot-updates from ever clobbering user custom rules):
 * 1. Built-in `assets/default_capture_rules.json`
 * 2. Remote/imported overlay `filesDir/remote_capture_rules.json`
 * 3. User custom overlay `filesDir/user_capture_rules.json` (highest priority)
 *
 * All disk mutations are serialized by [ioMutex] with atomic temp-file replacement,
 * while capture hot paths perform lock-free `@Volatile` reads with zero disk I/O.
 */
object DynamicRuleEngine {

    const val DEFAULT_RULE_FEED_URL =
        "https://raw.githubusercontent.com/suakitsu/harvestbill/main/app/src/main/assets/default_capture_rules.json"
    private const val OLD_RULE_FEED_URL =
        "https://raw.githubusercontent.com/suakitsu/harvestbill/main/auto-ledger/app/src/main/assets/default_capture_rules.json"

    internal fun resolveRuleFeedUrl(saved: String?): String {
        val url = saved.orEmpty().trim()
        return if (url.isEmpty() || url == OLD_RULE_FEED_URL) DEFAULT_RULE_FEED_URL else url
    }

    private const val ASSET_FILE = "default_capture_rules.json"
    private const val REMOTE_FILE = "remote_capture_rules.json"
    private const val USER_FILE = "user_capture_rules.json"
    private const val MAX_JSON_BYTES = 512 * 1024
    private const val MAX_REGEX_LENGTH = 256
    private const val MAX_MATCH_BODY_CHARS = 600

    private val ioMutex = Mutex()
    private val genCounter = AtomicLong(0L)

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    @Volatile
    private var activePack: CaptureRulePack = CaptureRulePack()

    @Volatile
    private var builtInPack: CaptureRulePack = CaptureRulePack()

    @Volatile
    private var remotePack: CaptureRulePack? = null

    @Volatile
    private var userPack: CaptureRulePack? = null

    private val _status = MutableStateFlow(RuleEngineStatus())
    val status: StateFlow<RuleEngineStatus> = _status.asStateFlow()

    fun currentGeneration(): Long = _status.value.generation
    fun currentPack(): CaptureRulePack = activePack

    fun extraEcommercePackages(): Map<String, PaymentChannel> = activePack.extraEcommercePackages
    fun allScreenRulePackages(): Set<String> = activePack.screenPackages
    fun allNotificationRulePackages(): Set<String> = activePack.notificationPackages
    fun extraSmsPackages(): Set<String> = activePack.extraSmsPackages
    fun extraBankPackages(): Set<String> = activePack.extraBankPackages
    fun extraScreenAllowClasses(): List<String> = activePack.extraScreenAllowClasses
    fun genericMerchantNames(): Set<String> = activePack.genericMerchantNames

    fun initialize(context: Context) {
        val assetJson = runCatching {
            context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()

        val parsedBuiltIn = assetJson?.let { parseRulePackJson(it).getOrNull() } ?: CaptureRulePack()
        builtInPack = parsedBuiltIn

        remotePack = readPackFile(File(context.filesDir, REMOTE_FILE))
        userPack = readPackFile(File(context.filesDir, USER_FILE))

        rebuildAndPublish()
    }

    /** Pure in-memory loader for JVM unit tests (no Android Context required). */
    fun loadForTesting(json: String): Result<RuleEngineStatus> {
        val parsed = parseRulePackJson(json)
        return parsed.map { pack ->
            builtInPack = pack
            remotePack = null
            userPack = null
            rebuildAndPublish()
        }
    }

    fun resetForTesting() {
        builtInPack = CaptureRulePack()
        remotePack = null
        userPack = null
        activePack = CaptureRulePack()
        _status.value = RuleEngineStatus()
    }

    suspend fun hotUpdateFromUrl(context: Context, url: String): Result<RuleEngineStatus> =
        withContext(Dispatchers.IO) {
            val trimmed = resolveRuleFeedUrl(url)
            if (!trimmed.startsWith("https://", ignoreCase = true)) {
                return@withContext Result.failure(IllegalArgumentException("规则热更新地址必须使用 HTTPS 协议"))
            }
            val startToken = mutationEpoch.incrementAndGet()
            val rawJson = runCatching {
                val request = Request.Builder()
                    .url(trimmed)
                    .addHeader("Accept", "application/json")
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val stream = resp.body?.byteStream() ?: throw IllegalStateException("规则响应为空")
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_JSON_BYTES) {
                            throw IllegalStateException("规则文件过大（超过 512KB 上限）")
                        }
                        out.write(buf, 0, n)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
            }.getOrElse { return@withContext Result.failure(it) }

            importRemoteOrJson(context, rawJson, targetUserLayer = false, expectedEpoch = startToken)
        }

    suspend fun importCustomJson(
        context: Context,
        rawJson: String
    ): Result<RuleEngineStatus> = withContext(Dispatchers.IO) {
        importRemoteOrJson(context, rawJson, targetUserLayer = true, expectedEpoch = null)
    }

    private suspend fun importRemoteOrJson(
        context: Context,
        rawJson: String,
        targetUserLayer: Boolean,
        expectedEpoch: Long?
    ): Result<RuleEngineStatus> = ioMutex.withLock {
        if (expectedEpoch != null && mutationEpoch.get() != expectedEpoch) {
            return@withLock Result.failure(IllegalStateException("规则已被其他操作更新或重置，已忽略过期热更新"))
        }
        val bytes = rawJson.trim().toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) {
            return@withLock Result.failure(IllegalArgumentException("规则 JSON 不能为空"))
        }
        if (bytes.size > MAX_JSON_BYTES) {
            return@withLock Result.failure(IllegalArgumentException("规则 JSON 超过 512KB 上限"))
        }
        val parsed = parseRulePackJson(rawJson, requireRulePackSchema = true).getOrElse {
            return@withLock Result.failure(it)
        }
        val targetFile = File(context.filesDir, if (targetUserLayer) USER_FILE else REMOTE_FILE)
        writeAtomically(context.filesDir, targetFile, rawJson.trim()).onFailure {
            return@withLock Result.failure(it)
        }
        if (targetUserLayer) {
            userPack = parsed
        } else {
            remotePack = parsed
        }
        Result.success(rebuildAndPublish())
    }

    suspend fun addSimpleCustomRule(
        context: Context,
        name: String,
        packagePattern: String,
        triggerKeyword: String,
        channel: PaymentChannel,
        type: TransactionType,
        isScreenRule: Boolean
    ): Result<RuleEngineStatus> = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        val cleanPkg = packagePattern.trim()
        val cleanTrigger = triggerKeyword.trim()
        if (cleanName.isBlank() || cleanPkg.isBlank() || cleanTrigger.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("规则名称、包名关键词和触发词不能为空"))
        }

        ioMutex.withLock {
            val userFile = File(context.filesDir, USER_FILE)
            val root = runCatching { readLayerText(userFile)?.let { JSONObject(it) } }
                .getOrElse { return@withLock Result.failure(it) }
            val json = root ?: JSONObject().apply {
                put("version", maxOf(builtInPack.version, remotePack?.version ?: 1, 2))
                put("updatedAt", "自定义")
                put("notificationRules", JSONArray())
                put("screenRules", JSONArray())
                put("extraEcommercePackages", JSONObject())
            }

            val id = "user_${System.currentTimeMillis()}"
            if (isScreenRule) {
                val arr = json.optJSONArray("screenRules") ?: JSONArray().also { json.put("screenRules", it) }
                arr.put(
                    JSONObject().apply {
                        put("id", id)
                        put("name", cleanName)
                        put("packageNames", JSONArray().put(cleanPkg))
                        put("triggerAny", JSONArray().put(cleanTrigger))
                        put("guardNone", JSONArray(listOf("确认订单", "提交订单", "立即支付", "输入支付密码")))
                        put("cutoffMarkers", JSONArray(listOf("猜你喜欢", "为你推荐", "订单详情", "查看订单")))
                        put("amountHints", JSONArray(listOf("实付", "实付款", "已支付", "支付金额", "付款金额")))
                        put("type", type.name)
                        put("channel", channel.name)
                        put("defaultMerchant", cleanName)
                        put("defaultMethod", channel.label)
                        put("enabled", true)
                    }
                )
            } else {
                val arr = json.optJSONArray("notificationRules") ?: JSONArray().also { json.put("notificationRules", it) }
                arr.put(
                    JSONObject().apply {
                        put("id", id)
                        put("name", cleanName)
                        put("packagePatterns", JSONArray().put(cleanPkg))
                        put("titleKeywords", JSONArray())
                        put("mustContainAny", JSONArray().put(cleanTrigger))
                        val debit = listOf("支付成功", "付款成功", "消费", "支出", "扣款", "已支付", "已付款")
                        val credit = listOf("已收款", "收款成功", "到账", "入账", "退款", "向您转账", "存入")
                        val move = listOf("提现", "转入余额宝", "转入零钱通", "信用卡还款", "花呗还款")
                        val actions = when (type) {
                            TransactionType.INCOME -> credit + "收款"
                            TransactionType.TRANSFER -> move + "转账成功"
                            else -> debit
                        }
                        val opposite = when (type) {
                            TransactionType.INCOME -> listOf("支出", "已扣款", "对方已收款") + move
                            TransactionType.TRANSFER -> listOf("退款", "向您转账", "消费成功")
                            else -> credit + move
                        }
                        put("mustContainActionAny", JSONArray(actions))
                        put("excludeAny", JSONArray(listOf("验证码", "校验码", "登录", "失败", "待支付", "待付款") + opposite))
                        put("type", type.name)
                        put("channel", channel.name)
                        put("defaultMerchant", cleanName)
                        put("defaultMethod", "")
                        put("enabled", true)
                    }
                )
            }

            val serialized = json.toString(2)
            if (serialized.toByteArray(Charsets.UTF_8).size > MAX_JSON_BYTES) {
                return@withLock Result.failure(IllegalStateException("本地自定义规则文件已达 512KB 上限"))
            }
            val parsed = parseRulePackJson(serialized, true).getOrElse {
                return@withLock Result.failure(it)
            }
            writeAtomically(context.filesDir, userFile, serialized).onFailure {
                return@withLock Result.failure(it)
            }
            userPack = parsed
            Result.success(rebuildAndPublish())
        }
    }

    suspend fun resetToBuiltIn(context: Context): Result<RuleEngineStatus> = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            mutationEpoch.incrementAndGet()
            val fRemote = File(context.filesDir, REMOTE_FILE)
            val fUser = File(context.filesDir, USER_FILE)
            val remoteCleared = deleteLayer(fRemote)
            val userCleared = deleteLayer(fUser)
            // Always synchronize memory with actual disk state so partial failure never causes memory/disk drift
            remotePack = readPackFile(fRemote)
            userPack = readPackFile(fUser)
            val status = rebuildAndPublish()
            if (!remoteCleared || !userCleared) {
                return@withLock Result.failure(IllegalStateException("部分本地规则文件删除失败"))
            }
            Result.success(status)
        }
    }

    suspend fun exportActiveJson(context: Context): String = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val fUser = File(context.filesDir, USER_FILE)
            readLayerText(fUser)?.let { return@withLock it }
            readLayerText(File(context.filesDir, REMOTE_FILE))?.let { return@withLock it }
            runCatching {
                context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrDefault("{}")
        }
    }

    /**
     * Evaluate dynamic notification rules against an incoming notification.
     * Strict validation: rules without packagePatterns or positive keywords are skipped;
     * WeChat notifications strictly verify official sender title (never body-only friend chat).
     */
    fun matchNotification(
        packageName: String,
        title: String,
        text: String,
        bigText: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val pack = activePack
        if (pack.notificationRules.isEmpty()) return null

        val candidateTexts = buildList {
            if (bigText.isNotBlank()) add(bigText.trim())
            val t = text.trim()
            if (t.isNotBlank() && (bigText.isBlank() || !bigText.contains(t))) add(t)
        }
        if (candidateTexts.isEmpty()) return null

        // Global non-transaction veto MUST evaluate the combined notification evidence (title + text + bigText)
        // so an expanded bigText revealing "预授权/冻结/退款处理中" cannot fall back to a shorter summary text!
        val combinedEvidence = listOf(title, text, bigText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (GLOBAL_NON_TX_HINTS.any { combinedEvidence.contains(it) } ||
            NotificationBillParser.isExplicitlyRejected(title, text, bigText)) return null

        for (rawText in candidateTexts) {
            matchNotificationSingle(pack, packageName, title, rawText, nowMs, combinedEvidence)?.let { return it }
        }
        return null
    }

    private fun matchNotificationSingle(
        pack: CaptureRulePack,
        packageName: String,
        title: String,
        primaryText: String,
        nowMs: Long,
        evidence: String
    ): BillCandidate? {
        val body = listOf(title, primaryText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .take(MAX_MATCH_BODY_CHARS)
        if (body.length < 4) return null

        // Globally block conditional promo thresholds ("单笔消费100元返20元") unless explicit actual-paid amount is present,
        // and block pre-auth/freeze/failed/pending notices
        val hasExplicitActualPaid = ACTUAL_PAID_NOTIF_REGEX.containsMatchIn(body)
        if ((!hasExplicitActualPaid && PROMO_CONDITIONAL_REGEX.containsMatchIn(body)) ||
            GLOBAL_NON_TX_HINTS.any { body.contains(it) }
        ) return null

        val pkgLower = packageName.lowercase()
        // For WeChat notifications, verify the notification TITLE itself is an official financial sender (reject group chats!)
        if (pkgLower == WeChatScreenParser.PACKAGE_NAME) {
            if (!isWechatOfficialFinanceTitle(title)) return null
        }

        val sanitizedBody = body
            .replace(BALANCE_STRIP_REGEX, "")
            .replace(RMB_NORMALIZE_REGEX, "¥$1")

        for (rule in pack.notificationRules) {
            if (!rule.enabled) continue
            if (rule.packagePatterns.isEmpty() || rule.mustContainAny.isEmpty()) continue
            if (rule.packagePatterns.none { pat -> pkgLower == pat || pkgLower.contains(pat) }) continue
            if (rule.titleKeywords.isNotEmpty() &&
                rule.titleKeywords.none { kw -> title.contains(kw, ignoreCase = true) }
            ) continue
            if (rule.mustContainAny.none { kw -> body.contains(kw, ignoreCase = true) }) continue
            if (rule.mustContainActionAny.isNotEmpty() &&
                rule.mustContainActionAny.none { kw -> body.contains(kw, ignoreCase = true) }
            ) continue
            if (rule.excludeAny.any { ex -> evidence.contains(ex, ignoreCase = true) }) continue
            val refund = CaptureEvidence.refundNotice(evidence)
            if (refund && rule.type != TransactionType.INCOME) continue

            // For EXPENSE rules, prefer explicit actual-paid / actual-debit amount when message lists both original & actual;
            // For INCOME/refund rules (e.g. "原订单实付100元，本次退款金额20元"), ALWAYS honor the rule's own amountRegex first!
            val explicitPaidCents = if (rule.type == TransactionType.EXPENSE) {
                ACTUAL_PAID_NOTIF_REGEX.find(sanitizedBody)?.groupValues?.getOrNull(1)
                    ?.let { ParserUtils.parsePlainDecimal(it) }
            } else null
            val amountCents = if (refund) {
                CaptureEvidence.refund(evidence) ?: continue
            } else explicitPaidCents ?: if (rule.rawAmountPattern.isNotBlank()) {
                val regex = rule.amountRegex ?: continue
                regex.find(sanitizedBody)?.groupValues?.getOrNull(1)?.let { ParserUtils.parsePlainDecimal(it) }
                    ?: continue
            } else {
                ParserUtils.extractAmountCentsFromLine(sanitizedBody) ?: continue
            }

            val merchant = rule.merchantRegex?.find(body)?.let { m ->
                (1 until m.groupValues.size).firstNotNullOfOrNull { g ->
                    m.groupValues[g].trim().takeIf { it.length in 2..30 }
                }
            }?.trimEnd('(', '（', '[') ?: rule.defaultMerchant.ifBlank { rule.name }

            val method = rule.methodRegex?.find(body)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it.length in 2..28 }
                ?: rule.defaultMethod

            return BillCandidate(
                amountCents = amountCents,
                type = rule.type,
                merchant = merchant,
                channel = rule.channel,
                paymentMethod = method,
                timestamp = nowMs,
                source = CaptureSource.NOTIFICATION,
                rawSummary = body.take(200),
                confidence = 86
            )
        }
        return null
    }

    private fun isWechatOfficialFinanceTitle(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty() || t.contains("群") || t.contains("拼单")) return false
        if (t in WECHAT_EXACT_OFFICIAL_TITLES) return true
        return WECHAT_BANK_OFFICIAL_TITLE_SUFFIXES.any { t.contains(it) }
    }

    /**
     * Evaluate dynamic screen rules against visible accessibility texts.
     */
    fun matchScreen(
        packageName: String,
        rawTexts: List<String>,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? {
        val pack = activePack
        if (pack.screenRules.isEmpty()) return null

        val cleaned = ParserUtils.cleanTexts(rawTexts)
        if (cleaned.size < 2) return null

        for (rule in pack.screenRules) {
            if (!rule.enabled) continue
            // Require explicit package scope and positive trigger words
            if (rule.packageNames.isEmpty() || rule.triggerAny.isEmpty()) continue
            if (packageName !in rule.packageNames) continue

            val cutoffIdx = if (rule.cutoffMarkers.isNotEmpty()) {
                cleaned.indexOfFirst { line -> rule.cutoffMarkers.any { m -> line == m || line.contains(m) } }
            } else -1
            if (cutoffIdx == 0) continue
            val header = if (cutoffIdx > 0) cleaned.subList(0, cutoffIdx) else cleaned.take(32)
            if (CaptureEvidence.negativeScreen(header)) continue

            if (rule.triggerAny.none { trig ->
                    header.any { line ->
                        line == trig || (
                            line.contains(trig) &&
                                line.length <= trig.length + 6 &&
                                !line.contains("？") && !line.contains("?") &&
                                !line.contains("如何") && !line.contains("指南") &&
                                !line.contains("教程") && !line.contains("后")
                            )
                    }
                }
            ) continue
            if (rule.guardNone.any { g -> header.any { it == g || it.contains(g) } }) continue
            if (SCREEN_NON_PAYMENT_STATUS_GUARDS.any { g -> header.any { it == g || it.contains(g) } }) continue

            var amountCents: Long? = null
            for (i in header.indices) {
                val line = header[i]
                if (rule.amountHints.any { line.contains(it) } && !ParserUtils.isDiscountLine(line)) {
                    amountCents = ParserUtils.extractAmountCentsFromLine(line)
                        ?: ParserUtils.extractAmountAt(header, i + 1)?.first
                    if (amountCents != null) break
                }
            }
            if (amountCents == null) {
                amountCents = ParserUtils.extractPrimaryAmountCents(header)?.first
            }
            if (amountCents == null) continue

            val bankMethod = header.firstNotNullOfOrNull { BANK_METHOD_REGEX.find(it)?.value }
            val labeledMethod = run {
                val idx = header.indexOfFirst { it == "支付方式" || it == "付款方式" }
                if (idx >= 0) header.getOrNull(idx + 1)?.takeIf { it.length in 2..26 } else null
            }
            val method = bankMethod ?: labeledMethod ?: rule.defaultMethod

            val labeledMerchant = run {
                val keys = listOf("收款方", "商家", "商户", "店铺", "门店")
                var found: String? = null
                for (i in header.indices) {
                    val line = header[i]
                    for (k in keys) {
                        if (line == k || line == "$k:" || line == "$k：") {
                            val cand = header.getOrNull(i + 1)?.trim().orEmpty()
                            if (cand.length in 2..32 && cand != method && ParserUtils.extractAmountCentsFromLine(cand) == null) {
                                found = cand
                                break
                            }
                        } else if (line.startsWith("$k:") || line.startsWith("$k：")) {
                            val cand = line.substringAfter(':').substringAfter('：').trim()
                            if (cand.length in 2..32 && cand != method && ParserUtils.extractAmountCentsFromLine(cand) == null) {
                                found = cand
                                break
                            }
                        }
                    }
                    if (found != null) break
                }
                found
            }

            return BillCandidate(
                amountCents = amountCents,
                type = rule.type,
                merchant = labeledMerchant ?: rule.defaultMerchant.ifBlank { rule.channel.label },
                channel = rule.channel,
                paymentMethod = method,
                timestamp = nowMs,
                source = CaptureSource.ACCESSIBILITY,
                rawSummary = header.take(10).joinToString(" | "),
                confidence = 88
            )
        }
        return null
    }

    private fun backup(file: File) = File(file.parentFile, file.name + ".bak")

    private fun readLayerText(file: File): String? {
        val copies = listOf(file, backup(file)).filter { it.exists() }
        if (copies.isEmpty()) return null
        for (copy in copies) {
            val value = runCatching {
                require(copy.length() in 1L..MAX_JSON_BYTES.toLong())
                copy.readText(Charsets.UTF_8).also { parseRulePackJson(it, true).getOrThrow() }
            }.getOrNull()
            if (value != null) return value
        }
        throw IllegalStateException("规则文件及其备份均不可读：${file.name}，请先导出原文件或显式重置")
    }

    private fun readPackFile(file: File): CaptureRulePack? =
        runCatching { readLayerText(file)?.let { parseRulePackJson(it, true).getOrThrow() } }.getOrNull()

    private fun deleteLayer(file: File): Boolean {
        val bak = backup(file)
        if (bak.exists() && !bak.delete()) return false
        return !file.exists() || file.delete()
    }

    private fun writeAtomically(dir: File, target: File, content: String): Result<Unit> = runCatching {
        // 添加和整包导入都不得默默覆盖损坏的用户层。
        if (target.name == USER_FILE) readLayerText(target)
        val tmp = File.createTempFile("rules_", ".tmp", dir)
        try {
            tmp.outputStream().use {
                it.write(content.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            // 同目录 Android/Linux rename 原子替换；失败时保留原文件和旧备份。
            check(tmp.renameTo(target)) { "无法原子提交规则文件：${target.name}" }
            backup(target).delete()
            Unit
        } finally {
            tmp.delete()
        }
    }

    private fun rebuildAndPublish(): RuleEngineStatus {
        val base = builtInPack
        val remote = remotePack
        val user = userPack

        val layers = listOfNotNull(user, remote, base) // priority: user > remote > built-in
        val notifById = LinkedHashMap<String, DynamicNotificationRule>()
        val screenById = LinkedHashMap<String, DynamicScreenRule>()
        for (layer in layers) {
            layer.notificationRules.forEach { if (!notifById.containsKey(it.id)) notifById[it.id] = it }
            layer.screenRules.forEach { if (!screenById.containsKey(it.id)) screenById[it.id] = it }
        }

        val ecom = LinkedHashMap<String, PaymentChannel>()
        val sms = LinkedHashSet<String>()
        val bank = LinkedHashSet<String>()
        val allowCls = LinkedHashSet<String>()
        val generic = LinkedHashSet<String>()
        // Merge additive maps from lowest -> highest priority so user overrides remote overrides base
        for (layer in listOfNotNull(base, remote, user)) {
            ecom.putAll(layer.extraEcommercePackages)
            sms.addAll(layer.extraSmsPackages)
            bank.addAll(layer.extraBankPackages)
            allowCls.addAll(layer.extraScreenAllowClasses)
            generic.addAll(layer.genericMerchantNames)
        }

        val merged = CaptureRulePack(
            version = maxOf(base.version, remote?.version ?: 1, user?.version ?: 1),
            updatedAt = user?.updatedAt?.ifBlank { null }
                ?: remote?.updatedAt?.ifBlank { null }
                ?: base.updatedAt,
            description = remote?.description?.ifBlank { null } ?: base.description,
            extraEcommercePackages = ecom,
            extraSmsPackages = sms,
            extraBankPackages = bank,
            extraScreenAllowClasses = allowCls.toList(),
            genericMerchantNames = generic,
            notificationRules = notifById.values.toList(),
            screenRules = screenById.values.toList()
        )
        activePack = merged
        val sourceLabel = when {
            user != null && remote != null -> "云端热更新 + 本地自定义"
            user != null -> "内置 + 本地自定义"
            remote != null -> "云端热更新规则"
            else -> "内置规则库"
        }
        val newStatus = RuleEngineStatus(
            version = merged.version,
            updatedAt = merged.updatedAt.ifBlank { "内置默认" },
            sourceLabel = sourceLabel,
            notificationRuleCount = merged.notificationRules.count { it.enabled },
            screenRuleCount = merged.screenRules.count { it.enabled },
            extraPackageCount = merged.extraEcommercePackages.size + merged.extraBankPackages.size,
            hasCustomOverlay = user != null || remote != null,
            generation = genCounter.incrementAndGet()
        )
        _status.value = newStatus
        return newStatus
    }

    fun parseRulePackJson(rawJson: String, requireRulePackSchema: Boolean = false): Result<CaptureRulePack> = runCatching {
        val obj = JSONObject(rawJson.trim())
        val knownSectionKeys = listOf(
            "notificationRules", "screenRules", "extraEcommercePackages",
            "extraSmsPackages", "extraBankPackages", "extraScreenAllowClasses", "genericMerchantNames"
        )
        if (requireRulePackSchema && knownSectionKeys.none { obj.has(it) }) {
            throw IllegalArgumentException("规则包格式无效：缺少规则字段")
        }
        val arrayKeys = listOf(
            "notificationRules", "screenRules", "extraSmsPackages",
            "extraBankPackages", "extraScreenAllowClasses", "genericMerchantNames"
        )
        for (k in arrayKeys) {
            if (obj.has(k) && (obj.isNull(k) || obj.optJSONArray(k) == null)) {
                throw IllegalArgumentException("规则包字段「$k」类型错误，应为 JSON 数组")
            }
        }
        if (obj.has("extraEcommercePackages") && (obj.isNull("extraEcommercePackages") || obj.optJSONObject("extraEcommercePackages") == null)) {
            throw IllegalArgumentException("规则包字段「extraEcommercePackages」类型错误，应为 JSON 对象")
        }
        val version = obj.optInt("version", 1).coerceAtLeast(1)
        val updatedAt = obj.optString("updatedAt", "").trim()
        val description = obj.optString("description", "").trim()

        val ecomMap = LinkedHashMap<String, PaymentChannel>()
        obj.optJSONObject("extraEcommercePackages")?.let { mapObj ->
            val keys = mapObj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val pkg = rawKey.trim()
                if (pkg.isNotBlank()) {
                    ecomMap[pkg] = PaymentChannel.fromName(mapObj.optString(rawKey, "OTHER"))
                }
            }
        }

        val smsPkgs = obj.optJSONArray("extraSmsPackages").toStringList().toSet()
        val bankPkgs = obj.optJSONArray("extraBankPackages").toStringList().toSet()
        val allowClasses = obj.optJSONArray("extraScreenAllowClasses").toStringList()
        val genericMerchants = obj.optJSONArray("genericMerchantNames").toStringList().toSet()

        val notifRules = buildList {
            val arr = obj.optJSONArray("notificationRules") ?: JSONArray()
            require(arr.length() <= 200) { "通知规则不能超过 200 条" }
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id", "notif_$i").trim().ifBlank { "notif_$i" }
                val name = item.optString("name", id).trim()
                val rawAmt = item.optString("amountRegex", "").trim()
                val rawMer = item.optString("merchantRegex", "").trim()
                val rawMet = item.optString("methodRegex", "").trim()
                val pkgPatterns = item.optJSONArray("packagePatterns").toStringList().map { it.lowercase() }
                val mustAny = item.optJSONArray("mustContainAny").toStringList()
                // Skip under-constrained rules at parse time so malformed rules never inflate enabled counts or shadow lower layers
                if (pkgPatterns.isEmpty() || mustAny.isEmpty()) continue
                // Validate that non-empty explicit regex actually compiles safely
                val compiledAmt = if (rawAmt.isNotBlank()) {
                    safeCompileRegex(rawAmt) ?: throw IllegalArgumentException("规则「$name」金额正则无效或过长")
                } else null
                require(compiledAmt == null || compiledAmt.toPattern().matcher("").groupCount() >= 1) {
                    "规则「$name」金额正则至少需要一个捕获组"
                }
                val compiledMer = if (rawMer.isNotBlank()) {
                    safeCompileRegex(rawMer) ?: throw IllegalArgumentException("规则「$name」商户正则无效或过长")
                } else null
                val compiledMet = if (rawMet.isNotBlank()) {
                    safeCompileRegex(rawMet) ?: throw IllegalArgumentException("规则「$name」方式正则无效或过长")
                } else null
                add(
                    DynamicNotificationRule(
                        id = id,
                        name = name,
                        packagePatterns = pkgPatterns,
                        titleKeywords = item.optJSONArray("titleKeywords").toStringList(),
                        mustContainAny = mustAny,
                        mustContainActionAny = item.optJSONArray("mustContainActionAny").toStringList(),
                        excludeAny = item.optJSONArray("excludeAny").toStringList(),
                        type = TransactionType.fromName(item.optString("type", "EXPENSE")),
                        channel = PaymentChannel.fromName(item.optString("channel", "OTHER")),
                        amountRegex = compiledAmt,
                        merchantRegex = compiledMer,
                        methodRegex = compiledMet,
                        defaultMerchant = item.optString("defaultMerchant", "").trim(),
                        defaultMethod = item.optString("defaultMethod", "").trim(),
                        enabled = item.optBoolean("enabled", true),
                        rawAmountPattern = rawAmt,
                        rawMerchantPattern = rawMer,
                        rawMethodPattern = rawMet
                    )
                )
            }
        }

        val screenRules = buildList {
            val arr = obj.optJSONArray("screenRules") ?: JSONArray()
            require(arr.length() <= 100) { "屏幕规则不能超过 100 条" }
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id", "screen_$i").trim().ifBlank { "screen_$i" }
                val name = item.optString("name", id).trim()
                val pkgs = item.optJSONArray("packageNames").toStringList().toSet()
                val triggers = item.optJSONArray("triggerAny").toStringList()
                if (pkgs.isEmpty() || triggers.isEmpty()) continue
                add(
                    DynamicScreenRule(
                        id = id,
                        name = name,
                        packageNames = pkgs,
                        triggerAny = triggers,
                        guardNone = item.optJSONArray("guardNone").toStringList(),
                        cutoffMarkers = item.optJSONArray("cutoffMarkers").toStringList(),
                        amountHints = item.optJSONArray("amountHints").toStringList(),
                        type = TransactionType.fromName(item.optString("type", "EXPENSE")),
                        channel = PaymentChannel.fromName(item.optString("channel", "OTHER")),
                        defaultMerchant = item.optString("defaultMerchant", "").trim(),
                        defaultMethod = item.optString("defaultMethod", "").trim(),
                        enabled = item.optBoolean("enabled", true)
                    )
                )
            }
        }

        if (requireRulePackSchema) {
            require(notifRules.isNotEmpty() || screenRules.isNotEmpty() || ecomMap.isNotEmpty() ||
                smsPkgs.isNotEmpty() || bankPkgs.isNotEmpty() || allowClasses.isNotEmpty() ||
                genericMerchants.isNotEmpty()) { "规则包没有有效内容，未覆盖旧规则" }
        }
        CaptureRulePack(
            version = version,
            updatedAt = updatedAt,
            description = description,
            extraEcommercePackages = ecomMap,
            extraSmsPackages = smsPkgs,
            extraBankPackages = bankPkgs,
            extraScreenAllowClasses = allowClasses,
            genericMerchantNames = genericMerchants,
            notificationRules = notifRules,
            screenRules = screenRules
        )
    }

    private fun safeCompileRegex(pattern: String): Regex? {
        if (pattern.isBlank() || pattern.length > MAX_REGEX_LENGTH) return null
        data class Group(var branch: Boolean = false, var variable: Boolean = false)
        val stack = mutableListOf(Group())
        var i = 0
        var inClass = false
        var closed: Group? = null
        while (i < pattern.length) {
            val c = pattern[i++]
            if (c == '\\') {
                val next = pattern.getOrNull(i++) ?: return null
                if (next in '1'..'9' || next == 'k' || next == 'Q') return null
                closed = null
                continue
            }
            if (inClass) {
                if (c == '[') return null
                if (c == ']') inClass = false
                continue
            }
            when (c) {
                '[' -> { inClass = true; closed = null }
                '(' -> {
                    if (pattern.getOrNull(i) == '?') {
                        if (pattern.getOrNull(i + 1) !in listOf(':', '=', '!')) return null
                        i += 2
                    }
                    stack.add(Group())
                    closed = null
                }
                ')' -> {
                    if (stack.size < 2) return null
                    val inner = stack.removeAt(stack.lastIndex)
                    val outer = stack.last()
                    outer.branch = outer.branch || inner.branch
                    outer.variable = outer.variable || inner.variable
                    closed = inner
                }
                '|' -> { stack.last().branch = true; closed = null }
                '*', '+', '?', '{' -> {
                    var repeated = c != '?'
                    var variable = true
                    if (c == '{') {
                        val end = pattern.indexOf('}', i)
                        if (end < i) return null
                        val range = pattern.substring(i, end).split(',')
                        if (range.size !in 1..2) return null
                        val min = range.first().toIntOrNull() ?: return null
                        val max = if (range.size == 1) min else if (range[1].isEmpty()) {
                            Int.MAX_VALUE
                        } else range[1].toIntOrNull() ?: return null
                        repeated = max > 1
                        variable = min != max
                        i = end + 1
                    }
                    if (repeated && closed?.let { it.branch || it.variable } == true) return null
                    stack.last().variable = stack.last().variable || variable
                    if (pattern.getOrNull(i) == '?' || pattern.getOrNull(i) == '+') i++
                    closed = null
                }
                else -> closed = null
            }
        }
        if (inClass || stack.size != 1) return null
        return runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val v = (opt(i) as? String)?.trim().orEmpty()
                if (v.isNotEmpty()) add(v)
            }
        }
    }


    private val WECHAT_EXACT_OFFICIAL_TITLES = setOf(
        "微信支付", "微信收款", "微信收款助手", "服务通知"
    )

    private val WECHAT_BANK_OFFICIAL_TITLE_SUFFIXES = listOf(
        "银行", "微银行", "掌上生活", "云闪付", "银联", "信用卡中心", "农信", "买单吧", "动卡空间"
    )

    private val GLOBAL_NON_TX_HINTS = listOf(
        "预授权", "冻结", "解冻", "待付款", "待支付", "支付失败", "扣款失败", "转账失败",
        "退款申请", "退款处理中", "预计退回", "子钱包开通", "单笔限额",
        "明日将", "将于明日", "将于次日", "预计扣款", "即将扣款", "自动续费提醒",
        "配送中", "已取餐", "正在配送", "预计送达", "已送达", "已发货", "派送中", "已签收", "取件码"
    )

    private val SCREEN_NON_PAYMENT_STATUS_GUARDS = listOf(
        "待付款", "去支付", "立即购买", "立即抢购", "加入购物车", "订单已取消", "退款中", "退款进度", "全部订单", "支付帮助"
    )

    private val PROMO_CONDITIONAL_REGEX = Regex(
        """(?:单笔|累计)?(?:消费|支付|满)\s*[0-9,.]+\s*元?\s*(?:即可|即享|返|减|立减|享|赠)"""
    )

    private val mutationEpoch = AtomicLong(0L)

    private val ACTUAL_PAID_NOTIF_REGEX = CaptureEvidence.actual

    private val BALANCE_STRIP_REGEX = Regex(
        """(?:可用余额|当前余额|账户余额|活期余额|剩余额度|可用额度|余额)(?:\s*为)?\s*[:：]?\s*(?:人民币|RMB|CNY)?\s*[¥￥]?\s*[0-9,.]+\s*元?"""
    )

    private val RMB_NORMALIZE_REGEX = Regex(
        """(?:人民币|RMB|CNY)\s*[+-]?\s*([0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?)(?![0-9.])"""
    )

    private val BANK_METHOD_REGEX = Regex(
        """(?:[\u4e00-\u9fa5]{2,8}银行|(?:工行|农行|中行|建行|交行|招行|邮储|广发|浦发|兴业|中信|光大|民生|华夏|平安|银联)|银行卡)(?:储蓄卡|信用卡|借记卡|贷记卡)?(?:\s*[（(][0-9]{4}[)）]|\s*尾号[0-9]{4})?"""
    )
}
