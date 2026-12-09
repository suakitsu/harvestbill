package com.pocket.autoledger.classifier

import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.export.ExportFormat
import com.pocket.autoledger.parser.BillCandidate
import com.pocket.autoledger.parser.UnmatchedBillAiFallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Response
import okhttp3.ResponseBody
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

data class AiChatTurn(
    val role: String, // "user" or "assistant"
    val content: String
)

data class AiParsedBillItem(
    val type: TransactionType,
    val amountCents: Long,
    val merchant: String,
    val categoryName: String,
    val channel: PaymentChannel,
    val note: String,
    val timestamp: Long
)

data class AiChatBookkeepingResponse(
    val reply: String,
    val bills: List<AiParsedBillItem>
)

enum class StewardActionKind(val label: String, val isMutation: Boolean) {
    ADD_BILLS("新增账单", true),
    UPDATE_BILLS("修改账单", true),
    DELETE_BILLS("删除账单", true),
    PIN_BILLS("置顶操作", true),
    EXPORT_BILLS("导出账单", false);

    companion object {
        fun fromName(raw: String): StewardActionKind? =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
    }
}

data class AiStewardActionProposal(
    val kind: StewardActionKind,
    val summary: String,
    val targetIds: List<Long> = emptyList(),
    val billsToAdd: List<AiParsedBillItem> = emptyList(),
    val newCategoryName: String = "",
    val newMerchant: String = "",
    val newNote: String = "",
    val newType: TransactionType? = null,
    val newAmountCents: Long? = null,
    val pinned: Boolean = true,
    val exportFormat: ExportFormat = ExportFormat.EXCEL,
    val exportScope: String = "CURRENT_MONTH", // CURRENT_MONTH / LAST_MONTH / ALL
    val exportTitle: String = "",
    val exportCategoryFilter: String = "",
    val exportTypeFilter: String = ""
)

data class AiStewardResponse(
    val reply: String,
    val actions: List<AiStewardActionProposal>
)

/**
 * OpenAI-compatible AI merchant classifier client.
 * - Default provider: DeepSeek Official (2026 V4 family: deepseek-flash / deepseek-v4-pro at https://api.deepseek.com)
 * - Custom third-party provider: Any user-supplied Base URL + API Key + Model ID (no hardcoded third-party vendors)
 * - Supports dynamic model listing via GET /models
 */
class AiCategoryClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    private fun readBoundedString(body: ResponseBody?, maxBytes: Int): String {
        if (body == null) return ""
        if (body.contentLength() > maxBytes) throw IOException("响应超过大小限制")
        val input = body.byteStream()
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer, 0, minOf(buffer.size, maxBytes - output.size() + 1))
            if (n == -1) break
            if (n > maxBytes - output.size()) throw IOException("响应超过大小限制")
            output.write(buffer, 0, n)
        }
        return output.toString("UTF-8")
    }

    private fun Response.boundedBody(): String =
        readBoundedString(body, if (isSuccessful) 512 * 1024 else 64 * 1024)

    // 所有调用点都在 Dispatchers.IO；取消处理器覆盖 execute 和整个响应体消费期。
    private suspend fun <T> Call.consume(block: (Response) -> T): T =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            if (cont.isActive) {
                try {
                    val value = execute().use(block)
                    cont.resume(value)
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            }
        }

    private fun consumeEvents(body: ResponseBody, emit: (String) -> Unit): Boolean {
        val input = body.byteStream().buffered()
        val event = StringBuilder()
        var eventBytes = 0

        fun flush(): Boolean {
            if (event.isEmpty()) return false
            val data = event.toString()
            event.setLength(0)
            eventBytes = 0
            if (data == "[DONE]") return true
            emit(data)
            return false
        }

        fun looksCompleteJsonObject(s: String): Boolean {
            val t = s.trim()
            return t.startsWith("{") && t.endsWith("}")
        }

        var pendingByte = -2
        while (true) {
            val line = ByteArrayOutputStream()
            var eof = false
            while (true) {
                val b = if (pendingByte != -2) {
                    val v = pendingByte
                    pendingByte = -2
                    v
                } else {
                    input.read()
                }
                if (b == -1) {
                    eof = true
                    break
                }
                if (b == 10) break
                if (b == 13) {
                    val next = input.read()
                    if (next != 10 && next != -1) pendingByte = next
                    if (next == -1) eof = true
                    break
                }
                if (line.size() == 64 * 1024) throw IOException("流式响应单行过长")
                line.write(b)
            }
            val text = line.toString("UTF-8")
            if (text.isEmpty()) {
                if (flush()) return true
                if (eof) return false
            } else if (text.startsWith("data:")) {
                val data = text.substring(5).removePrefix(" ")
                if (data == "[DONE]") {
                    flush()
                    return true
                }
                if (event.isNotEmpty() && looksCompleteJsonObject(event.toString()) && data.trimStart().startsWith("{")) {
                    flush()
                }
                eventBytes += line.size() + 1
                if (eventBytes > 256 * 1024) throw IOException("流式事件过长")
                if (event.isNotEmpty()) event.append('\n')
                event.append(data)
                if (eof) return flush()
            } else if (eof) {
                return flush()
            }
        }
    }

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("请先填写有效的 Base URL"))
            }
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
            }

            val candidateEndpoints = buildList {
                add("$normalized/models")
                if (!normalized.endsWith("/v1")) {
                    add("$normalized/v1/models")
                }
            }

            var lastError = "无法获取模型列表"
            for (endpoint in candidateEndpoints) {
                var pathMiss = false
                val attempt = runCatching {
                    val request = Request.Builder()
                        .url(endpoint)
                        .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                        .addHeader("Accept", "application/json")
                        .get()
                        .build()
                    client.newCall(request).consume use@{ resp ->
                        pathMiss = resp.code == 404 || resp.code == 405
                        val body = resp.boundedBody()
                        if (!resp.isSuccessful) {
                            lastError = "HTTP ${resp.code}: ${extractErrorMessage(body)}"
                            return@use null
                        }
                        parseModelIds(body)
                    }
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    lastError = err.message ?: "网络请求异常"
                }.getOrNull()

                if (!attempt.isNullOrEmpty()) {
                    return@withContext Result.success(attempt)
                }
                if (!pathMiss) break
            }
            Result.failure(RuntimeException(lastError))
        }

    suspend fun classifyMerchant(
        baseUrl: String,
        apiKey: String,
        model: String,
        merchant: String,
        amountCents: Long,
        type: TransactionType,
        candidateCategories: List<String>
    ): String? = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl)
        if (apiKey.isBlank() || normalized.isBlank() || candidateCategories.isEmpty()) return@withContext null

        val modelId = model.trim().ifBlank { DEFAULT_MODEL }
        val amountBucket = when {
            amountCents < 2000 -> "20元以内"
            amountCents < 10000 -> "20~100元"
            amountCents < 50000 -> "100~500元"
            else -> "500元以上"
        }
        val prompt = buildString {
            append("你是手机记账分类助手。请从以下候选分类中为该笔交易选择最合适的一个，仅输出分类名称本身，不要任何解释或标点。\n")
            append("交易类型：").append(type.label).append('\n')
            append("商户名称：").append(merchant).append('\n')
            append("金额区间：").append(amountBucket).append('\n')
            append("候选分类：").append(candidateCategories.joinToString("、"))
        }

        val isReasoningModel = modelId.contains("reasoner", ignoreCase = true) ||
            modelId.contains("pro", ignoreCase = true) ||
            modelId.startsWith("o1", ignoreCase = true) ||
            modelId.startsWith("o3", ignoreCase = true) ||
            modelId.startsWith("o4", ignoreCase = true)

        val payload = JSONObject()
            .put("model", modelId)
            .put("max_tokens", 512)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", prompt)
                )
            )
        if (!isReasoningModel) {
            payload.put("temperature", 0.0)
        }

        val candidateEndpoints = buildList {
            add("$normalized/chat/completions")
            if (!normalized.endsWith("/v1")) {
                add("$normalized/v1/chat/completions")
            }
        }

        for (endpoint in candidateEndpoints) {
            var pathMiss = false
            var definitiveResponse = false
            val matched = runCatching {
                val request = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                client.newCall(request).consume use@{ resp ->
                    pathMiss = resp.code == 404 || resp.code == 405
                    if (!resp.isSuccessful) return@use null
                    val body = resp.boundedBody()
                    val json = JSONObject(body)
                    definitiveResponse = true
                    val content = (json.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.opt("content") as? String)
                        ?.trim()
                        .orEmpty()
                    matchCandidateCategory(content, candidateCategories)
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
            }.getOrNull()

            if (matched != null) return@withContext matched
            if (definitiveResponse) return@withContext null
            if (!pathMiss) break
        }
        null
    }

    /**
     * Lightweight structured bill extraction fallback for rare (<1%) suspected payment texts
     * that did not match local dynamic or built-in rules.
     * Receives ONLY the privacy-sanitized text — unmasked raw text never enters this client.
     */
    suspend fun extractStructuredBill(
        baseUrl: String,
        apiKey: String,
        model: String,
        source: CaptureSource,
        packageName: String,
        sanitizedText: String,
        nowMs: Long = System.currentTimeMillis()
    ): BillCandidate? = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl)
        if (apiKey.isBlank() || normalized.isBlank() || sanitizedText.isBlank()) return@withContext null

        val modelId = model.trim().ifBlank { DEFAULT_MODEL }
        val systemPrompt = """
            你是严谨的手机自动记账解析器。判断给定通知或页面文本是否代表一笔已经真实完成的支付/扣款/消费/收款/退款交易。
            严格规则：
            1. 验证码、广告促销、待付款/确认订单页、还款提醒、外卖/快递配送进度通知（如配送中/已取餐/已发货/已签收）、失败通知、普通朋友聊天必须返回 {"isBill":false}。
            2. 提取真实成交金额（严禁提取余额、原价、立减优惠金额或卡尾号）。
            3. 仅输出单行合法 JSON，不要 markdown 代码块或任何解释：
            {"isBill":true,"amountYuan":19.90,"type":"EXPENSE","merchant":"商户名","channel":"DOUYIN","paymentMethod":"招商银行储蓄卡(1234)","confidence":90}
            type 仅限 EXPENSE/INCOME/TRANSFER；channel 仅限 WECHAT/ALIPAY/QQ/JD/TAOBAO/MEITUAN/DOUYIN/PDD/UNIONPAY/BANK/OTHER。
        """.trimIndent()
        val userPrompt = "来源=${source.label}\n应用包名=$packageName\n文本=$sanitizedText"

        val isReasoningModel = modelId.contains("reasoner", ignoreCase = true) ||
            modelId.startsWith("o1", ignoreCase = true) ||
            modelId.startsWith("o3", ignoreCase = true) ||
            modelId.startsWith("o4", ignoreCase = true)
        val payload = JSONObject().apply {
            put("model", modelId)
            if (!isReasoningModel) {
                put("temperature", 0.0)
                put("max_tokens", 220)
            }
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt))
            )
        }

        val endpoints = buildList {
            add("$normalized/chat/completions")
            if (!normalized.endsWith("/v1")) {
                add("$normalized/v1/chat/completions")
            }
        }

        for (endpoint in endpoints) {
            var pathMiss = false
            var definitiveResponse = false
            val parsed = runCatching {
                val request = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                client.newCall(request).consume use@{ resp ->
                    pathMiss = resp.code == 404 || resp.code == 405
                    if (!resp.isSuccessful) return@use null
                    val body = resp.boundedBody()
                    val json = JSONObject(body)
                    definitiveResponse = true
                    val content = (json.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.opt("content") as? String)
                        .orEmpty()
                    if (content.isBlank()) return@use null
                    UnmatchedBillAiFallback.parseAiBillJson(
                        rawModelOutput = content,
                        source = source,
                        sanitizedText = sanitizedText,
                        nowMs = nowMs
                    )
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
            }.getOrNull()

            if (parsed != null) return@withContext parsed
            // Valid HTTP 200 JSON (e.g. {"isBill":false} or rejected by grounding) is terminal: never re-query backup endpoint
            if (definitiveResponse) return@withContext null
            if (!pathMiss) break
        }
        null
    }

    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): Result<String> =
        withContext(Dispatchers.IO) {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isBlank()) return@withContext Result.failure(IllegalArgumentException("请先填写 Base URL"))
            if (apiKey.isBlank()) return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))

            val modelId = model.trim().ifBlank { DEFAULT_MODEL }
            val candidateCategories = listOf("餐饮美食", "饮品零食", "交通出行", "日用购物")
            val prompt = "你是手机记账分类助手。请从以下候选分类中为「瑞幸咖啡（18元，支出）」选择最合适的一个，仅输出分类名称本身：${candidateCategories.joinToString("、")}"
            val isReasoningModel = modelId.contains("reasoner", ignoreCase = true) ||
                modelId.startsWith("o1", ignoreCase = true) ||
                modelId.startsWith("o3", ignoreCase = true) ||
                modelId.startsWith("o4", ignoreCase = true)

            val payload = JSONObject()
                .put("model", modelId)
                .put("max_tokens", 512)
                .put(
                    "messages",
                    JSONArray().put(
                        JSONObject().put("role", "user").put("content", prompt)
                    )
                )
            if (!isReasoningModel) payload.put("temperature", 0.0)

            val endpoints = buildList {
                add("$normalized/chat/completions")
                if (!normalized.endsWith("/v1")) add("$normalized/v1/chat/completions")
            }

            var lastError = "请求失败，请检查 Base URL、API Key 与 Model ID"
            for (endpoint in endpoints) {
                var pathMiss = false
                var definitiveResponse = false
                val outcome = runCatching {
                    val request = Request.Builder()
                        .url(endpoint)
                        .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                        .addHeader("Content-Type", "application/json")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    client.newCall(request).consume use@{ resp ->
                        pathMiss = resp.code == 404 || resp.code == 405
                        val body = resp.boundedBody()
                        if (!resp.isSuccessful) {
                            lastError = "HTTP ${resp.code}: ${extractErrorMessage(body)}"
                            return@use null
                        }
                        val json = JSONObject(body)
                        definitiveResponse = true
                        val content = (json.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.opt("content") as? String)
                            ?.trim()
                            .orEmpty()
                        val matched = matchCandidateCategory(content, candidateCategories)
                        if (matched != null) {
                            matched
                        } else {
                            lastError = if (content.isBlank()) "模型返回内容为空" else "接口已连通，但分类输出异常：${content.take(24)}"
                            null
                        }
                    }
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    lastError = err.message ?: "网络异常"
                }.getOrNull()

                if (outcome != null) {
                    return@withContext Result.success("连接成功！模型「$modelId」测试「瑞幸咖啡」→ $outcome")
                }
                if (definitiveResponse) break
                if (!pathMiss) break
            }
            Result.failure(RuntimeException(lastError))
        }

    /**
     * Real-time Server-Sent Events (SSE) streaming conversational AI bookkeeping & ledger Q&A.
     *
     * Protocol:
     * - Streams clean natural-language Chinese reply tokens directly via [onReplyUpdate] as they arrive
     *   (so the user watches the response flow word-by-word without seeing raw JSON braces!).
     * - If the user described bills to record, the model appends `<<<BILLS>>>` followed by a compact
     *   JSON array; [onParsingBills] notifies the UI while bills finish streaming, and the final
     *   [AiChatBookkeepingResponse] returns both the clean reply and structured bills.
     * - Also supports DeepSeek reasoning models (streams status during `reasoning_content` and live text
     *   once `content` begins) and backward-compatible JSON-only responses.
     */
    suspend fun streamChatBookkeeping(
        baseUrl: String,
        apiKey: String,
        model: String,
        userMessage: String,
        history: List<AiChatTurn>,
        expenseCategories: List<String>,
        incomeCategories: List<String>,
        transferCategories: List<String>,
        ledgerSnapshot: String,
        nowMillis: Long = System.currentTimeMillis(),
        onReasoningActive: () -> Unit = {},
        onReplyUpdate: (visibleReplySoFar: String) -> Unit = {},
        onParsingBills: () -> Unit = {}
    ): Result<AiChatBookkeepingResponse> = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl)
        if (normalized.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 AI Base URL"))
        }
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
        }

        val modelId = model.trim().ifBlank { DEFAULT_MODEL }
        val todayStr = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val taskContext = buildString {
            append("【角色与任务】你是 HarvestBill 手机记账 App 的智能记账助手（今天：").append(todayStr).append("）。\n")
            append("请严格根据用户最新一句话直接执行以下两种任务之一，不要反问是否要写文件：\n")
            append("1) 记账：若包含消费/收入/红包/AA/转账金额，先用1~2句自然简洁的中文回复（禁emoji），然后另起一行输出分隔符 ")
                .append(BILLS_DELIMITER).append(" ，紧接着输出合法 JSON 数组，例如：\n")
            append("好的，已为你整理好账单，核对无误点击确认入账即可。\n")
            append(BILLS_DELIMITER).append('\n')
            append("""[{"type":"EXPENSE","amount":18.5,"merchant":"瑞幸拿铁","category":"饮品零食","channel":"WECHAT","note":"中午咖啡","daysAgo":0}]""")
            append("\n字段约束：type=EXPENSE|INCOME|TRANSFER；amount=正数元；merchant=2~16字商户名；")
            append("category 必须严格选自下方列表；channel=WECHAT|ALIPAY|QQ|JD|TAOBAO|MEITUAN|DOUYIN|PDD|UNIONPAY|BANK|MANUAL；daysAgo=距今天数整数(0今天,1昨天)。\n")
            append("2) 问答/闲聊：若用户未提及要记的新账单（如打招呼或询问本月开销），仅结合下方账本摘要用简洁中文直接回复，不要输出 ")
                .append(BILLS_DELIMITER).append("。\n")
            append("【可选分类】支出：").append(expenseCategories.joinToString("、"))
            append("｜收入：").append(incomeCategories.joinToString("、"))
            append("｜其他：").append(transferCategories.joinToString("、")).append('\n')
            if (ledgerSnapshot.isNotBlank()) {
                append("【本地账本摘要】").append(ledgerSnapshot).append('\n')
            }
        }

        // Put compact role in system AND embed task context in the user turn so third-party
        // OpenAI-compatible relays that strip/override system prompts still execute reliably!
        val messages = JSONArray().put(
            JSONObject().put("role", "system").put("content", taskContext)
        )
        history.takeLast(6)
            .filter { it.content.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .forEach { turn ->
                messages.put(JSONObject().put("role", turn.role).put("content", turn.content))
            }
        val wrappedUserPrompt = buildString {
            append(taskContext)
            append("\n【用户最新输入】\n")
            append(userMessage)
        }
        messages.put(JSONObject().put("role", "user").put("content", wrappedUserPrompt))

        val isReasoningModel = modelId.contains("reasoner", ignoreCase = true) ||
            modelId.contains("pro", ignoreCase = true) ||
            modelId.startsWith("o1", ignoreCase = true) ||
            modelId.startsWith("o3", ignoreCase = true) ||
            modelId.startsWith("o4", ignoreCase = true)

        val payload = JSONObject()
            .put("model", modelId)
            .put("stream", true)
            .put("max_tokens", 2048)
            .put("messages", messages)
        if (!isReasoningModel) {
            payload.put("temperature", 0.2)
        }

        val streamClient = client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        val candidateEndpoints = buildList {
            add("$normalized/chat/completions")
            if (!normalized.endsWith("/v1")) {
                add("$normalized/v1/chat/completions")
            }
        }

        var lastError = "AI 流式请求失败"
        for (endpoint in candidateEndpoints) {
            var pathMiss = false
            currentCoroutineContext().ensureActive()
            var call: okhttp3.Call? = null
            val attempt = runCatching {
                val request = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "text/event-stream")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                call = streamClient.newCall(request)
                call!!.consume use@{ resp ->
                    pathMiss = resp.code == 404 || resp.code == 405
                    if (!resp.isSuccessful) {
                        val errBody = resp.boundedBody()
                        lastError = "HTTP ${resp.code}: ${extractErrorMessage(errBody)}"
                        return@use null
                    }

                    val body = resp.body ?: run {
                        lastError = "响应流为空"
                        return@use null
                    }
                    val contentType = resp.header("Content-Type").orEmpty()
                    val fullContent = StringBuilder()

                    // Handle rare OpenAI-compatible relays that ignore stream=true and return plain JSON
                    if (contentType.contains("application/json", ignoreCase = true) &&
                        !contentType.contains("event-stream", ignoreCase = true)
                    ) {
                        val rawJson = readBoundedString(body, 512 * 1024)
                        val choice0 = JSONObject(rawJson).optJSONArray("choices")?.optJSONObject(0)
                        val finishReason = (choice0?.opt("finish_reason") as? String)?.trim().orEmpty()
                        if (finishReason.isNotEmpty() && finishReason != "stop") {
                            lastError = "模型未完整输出：$finishReason"
                            return@use null
                        }
                        val content = (choice0?.optJSONObject("message")?.opt("content") as? String).orEmpty()
                        if (content.isBlank()) {
                            lastError = "模型返回内容为空"
                            return@use null
                        }
                        val parsed = parseStreamedBookkeepingOutputStrict(content, nowMillis).getOrElse { err ->
                            lastError = err.message ?: "账单结构解析失败"
                            return@use null
                        }
                        onReplyUpdate(parsed.reply)
                        return@use parsed
                    }

                    var notifiedBills = false
                    var notifiedReasoning = false
                    var lastEmittedVisible = ""
                    var lastUiFlushMs = 0L
                    var finishReason = ""
                    var contentBytes = 0

                    fun consumeSseData(dataPayload: String) {
                        val chunkObj = JSONObject(dataPayload)
                        val choice = chunkObj.optJSONArray("choices")?.optJSONObject(0) ?: return
                        val fr = choice.opt("finish_reason") as? String
                        if (!fr.isNullOrBlank()) finishReason = fr
                        val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return

                        val reasoningPiece = delta.opt("reasoning_content") as? String ?: ""
                        if (reasoningPiece.isNotEmpty() && fullContent.isEmpty() && !notifiedReasoning) {
                            notifiedReasoning = true
                            onReasoningActive()
                        }

                        val token = delta.opt("content") as? String ?: ""
                        if (token.isNotEmpty()) {
                            contentBytes += token.toByteArray(Charsets.UTF_8).size
                            if (contentBytes > 256 * 1024) throw IOException("流式累计文本过长")
                            fullContent.append(token)
                            if (notifiedBills) return
                            val rawSoFar = fullContent.toString()
                            val delimIdx = rawSoFar.indexOf(BILLS_DELIMITER)
                            if (delimIdx >= 0) {
                                val cleanReply = rawSoFar.substring(0, delimIdx).trim()
                                if (cleanReply != lastEmittedVisible) {
                                    lastEmittedVisible = cleanReply
                                    lastUiFlushMs = System.currentTimeMillis()
                                    onReplyUpdate(cleanReply)
                                }
                                notifiedBills = true
                                onParsingBills()
                            } else {
                                // Throttle Compose UI updates to ~18Hz (55ms) for buttery-smooth streaming with minimal CPU/heat
                                val nowMs = System.currentTimeMillis()
                                if (lastUiFlushMs == 0L || nowMs - lastUiFlushMs >= 55L) {
                                    val safeVisible = stripTrailingDelimiterPrefix(rawSoFar)
                                    if (!safeVisible.trimStart().startsWith("{") &&
                                        !safeVisible.trimStart().startsWith("```json", ignoreCase = true) &&
                                        safeVisible != lastEmittedVisible
                                    ) {
                                        lastEmittedVisible = safeVisible
                                        lastUiFlushMs = nowMs
                                        onReplyUpdate(safeVisible)
                                    }
                                }
                            }
                        }
                    }

                    val sawDone = consumeEvents(body, ::consumeSseData)
                    if (finishReason.isNotEmpty() && finishReason != "stop") {
                        throw IOException("模型未完整输出：$finishReason")
                    }
                    if (!sawDone && finishReason != "stop") {
                        throw IOException("流式响应未正常结束")
                    }

                    val finalRaw = fullContent.toString().trim()
                    if (finalRaw.isEmpty()) {
                        lastError = "模型返回内容为空"
                        return@use null
                    }
                    if (finishReason.equals("length", ignoreCase = true) && finalRaw.contains(BILLS_DELIMITER)) {
                        lastError = "AI 输出超长被截断，账单未完整解析，请重试"
                        return@use null
                    }
                    val parsed = parseStreamedBookkeepingOutputStrict(finalRaw, nowMillis).getOrElse { err ->
                        lastError = err.message ?: "账单结构不完整，请重试"
                        return@use null
                    }
                    if (parsed.reply != lastEmittedVisible) {
                        onReplyUpdate(parsed.reply)
                    }
                    parsed
                }
            }.onFailure { err ->
                call?.cancel()
                if (err is kotlinx.coroutines.CancellationException) throw err
                lastError = err.message ?: "网络异常"
            }.getOrNull()

            if (attempt != null) {
                return@withContext Result.success(attempt)
            }
            if (!pathMiss) break
        }
        Result.failure(RuntimeException(lastError))
    }

    /**
     * Real-time SSE streaming for "账单小管家" (Global Ledger Steward):
     * Analyzes bills, detects anomalies/duplicates, proposes audited CRUD actions (add/update/delete/pin),
     * and generates multi-format export requests (Excel / PDF / PNG Image / CSV).
     */
    suspend fun streamStewardChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        userMessage: String,
        history: List<AiChatTurn>,
        expenseCategories: List<String>,
        incomeCategories: List<String>,
        transferCategories: List<String>,
        detailedLedgerContext: String,
        nowMillis: Long = System.currentTimeMillis(),
        onReasoningActive: () -> Unit = {},
        onReplyUpdate: (visibleReplySoFar: String) -> Unit = {},
        onParsingActions: () -> Unit = {}
    ): Result<AiStewardResponse> = streamStewardChatImpl(
        baseUrl, apiKey, model, userMessage, history, expenseCategories, incomeCategories, transferCategories, detailedLedgerContext, null, nowMillis, onReasoningActive, onReplyUpdate, onParsingActions
    )

    suspend fun streamStewardChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        userMessage: String,
        history: List<AiChatTurn>,
        expenseCategories: List<String>,
        incomeCategories: List<String>,
        transferCategories: List<String>,
        detailedLedgerContext: String,
        allowedTargetIds: Set<Long>,
        nowMillis: Long = System.currentTimeMillis(),
        onReasoningActive: () -> Unit = {},
        onReplyUpdate: (visibleReplySoFar: String) -> Unit = {},
        onParsingActions: () -> Unit = {}
    ): Result<AiStewardResponse> = streamStewardChatImpl(
        baseUrl, apiKey, model, userMessage, history, expenseCategories, incomeCategories, transferCategories, detailedLedgerContext, allowedTargetIds.toSet(), nowMillis, onReasoningActive, onReplyUpdate, onParsingActions
    )

    private suspend fun streamStewardChatImpl(
        baseUrl: String,
        apiKey: String,
        model: String,
        userMessage: String,
        history: List<AiChatTurn>,
        expenseCategories: List<String>,
        incomeCategories: List<String>,
        transferCategories: List<String>,
        detailedLedgerContext: String,
        allowedTargetIds: Set<Long>?,
        nowMillis: Long = System.currentTimeMillis(),
        onReasoningActive: () -> Unit = {},
        onReplyUpdate: (visibleReplySoFar: String) -> Unit = {},
        onParsingActions: () -> Unit = {}
    ): Result<AiStewardResponse> = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl)
        if (normalized.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 AI Base URL"))
        }
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
        }

        val modelId = model.trim().ifBlank { DEFAULT_MODEL }
        val todayStr = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val taskContext = buildString {
            append("【角色与任务】你是 HarvestBill 的「账单小管家」（今天：").append(todayStr).append("），负责管理、分析、整理、增删改和导出用户的本地账本。\n")
            append("请严格根据用户最新一句话直接回复（禁 emoji，不要反问是否写代码或写文件）：\n")
            append("1) 若用户询问统计分析、消费建议、查重或闲聊，直接结合下方真实账单列表用清晰简洁的中文回答，不要输出 ").append(ACTIONS_DELIMITER).append("。\n")
            append("2) 若用户明确要求「新增、修改/改分类、删除、置顶或导出（Excel/PDF/图片/CSV）」，先用1~3句中文说明操作计划（提醒用户可审核执行），再另起一行输出分隔符 ")
                .append(ACTIONS_DELIMITER).append(" ，紧接着输出合法 JSON 数组 [...]（即使只有 1 项也请用外层方括号包裹）：\n")
            append("- 新增：{\"action\":\"ADD_BILLS\",\"summary\":\"新增1笔账单\",\"bills\":[{\"type\":\"EXPENSE\",\"amount\":18.5,\"merchant\":\"瑞幸\",\"category\":\"饮品零食\",\"channel\":\"WECHAT\",\"note\":\"\",\"daysAgo\":0}]}\n")
            append("- 修改/批量整理：{\"action\":\"UPDATE_BILLS\",\"summary\":\"将2笔账单改归饮品零食\",\"targetIds\":[12,15],\"newCategory\":\"饮品零食\",\"newMerchant\":\"\",\"newNote\":\"\",\"newType\":\"\",\"newAmount\":null}\n")
            append("- 删除（必须严格使用下方真实 #id，绝不编造 id）：{\"action\":\"DELETE_BILLS\",\"summary\":\"删除重复的瑞幸账单\",\"targetIds\":[15]}\n")
            append("- 置顶：{\"action\":\"PIN_BILLS\",\"summary\":\"置顶该笔账单\",\"targetIds\":[8],\"pinned\":true}\n")
            append("- 导出：{\"action\":\"EXPORT_BILLS\",\"summary\":\"导出本月 PDF 报表\",\"format\":\"PDF\",\"scope\":\"CURRENT_MONTH\",\"title\":\"2026年12月账单\",\"categoryFilter\":\"\",\"typeFilter\":\"\"}\n")
            append("  导出参数：format 仅限 EXCEL|PDF|IMAGE|CSV；scope 仅限 CURRENT_MONTH|LAST_MONTH|ALL；typeFilter 可选 EXPENSE|INCOME|TRANSFER 或空。\n")
            append("【可选分类】支出：").append(expenseCategories.joinToString("、"))
            append("｜收入：").append(incomeCategories.joinToString("、"))
            append("｜其他：").append(transferCategories.joinToString("、")).append('\n')
            if (detailedLedgerContext.isNotBlank()) {
                append("【用户真实账本与带 #id 流水】\n").append(detailedLedgerContext).append('\n')
            }
        }

        val messages = JSONArray().put(
            JSONObject().put("role", "system").put("content", taskContext)
        )
        history.takeLast(6)
            .filter { it.content.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .forEach { turn ->
                messages.put(JSONObject().put("role", turn.role).put("content", turn.content))
            }
        messages.put(
            JSONObject()
                .put("role", "user")
                .put("content", "$taskContext\n【用户最新指令】\n$userMessage")
        )

        val isReasoningModel = modelId.contains("reasoner", ignoreCase = true) ||
            modelId.contains("pro", ignoreCase = true) ||
            modelId.startsWith("o1", ignoreCase = true) ||
            modelId.startsWith("o3", ignoreCase = true) ||
            modelId.startsWith("o4", ignoreCase = true)

        val payload = JSONObject()
            .put("model", modelId)
            .put("stream", true)
            .put("max_tokens", 2400)
            .put("messages", messages)
        if (!isReasoningModel) {
            payload.put("temperature", 0.2)
        }

        val streamClient = client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        val candidateEndpoints = buildList {
            add("$normalized/chat/completions")
            if (!normalized.endsWith("/v1")) {
                add("$normalized/v1/chat/completions")
            }
        }

        var lastError = "AI 小管家请求失败"
        for (endpoint in candidateEndpoints) {
            var pathMiss = false
            currentCoroutineContext().ensureActive()
            var call: okhttp3.Call? = null
            val attempt = runCatching {
                val request = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "text/event-stream")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                call = streamClient.newCall(request)
                call!!.consume use@{ resp ->
                    pathMiss = resp.code == 404 || resp.code == 405
                    if (!resp.isSuccessful) {
                        val errBody = resp.boundedBody()
                        lastError = "HTTP ${resp.code}: ${extractErrorMessage(errBody)}"
                        return@use null
                    }
                    val body = resp.body ?: run {
                        lastError = "响应流为空"
                        return@use null
                    }
                    val contentType = resp.header("Content-Type").orEmpty()
                    val fullContent = StringBuilder()

                    if (contentType.contains("application/json", ignoreCase = true) &&
                        !contentType.contains("event-stream", ignoreCase = true)
                    ) {
                        val rawJson = readBoundedString(body, 512 * 1024)
                        val choice0 = JSONObject(rawJson).optJSONArray("choices")?.optJSONObject(0)
                        val finishReason = (choice0?.opt("finish_reason") as? String)?.trim().orEmpty()
                        if (finishReason.isNotEmpty() && finishReason != "stop") {
                            lastError = "模型未完整输出：$finishReason"
                            return@use null
                        }
                        val content = (choice0?.optJSONObject("message")?.opt("content") as? String).orEmpty()
                        if (content.isBlank()) {
                            lastError = "模型返回内容为空"
                            return@use null
                        }
                        val parsed = parseStewardOutputStrict(content, nowMillis, allowedTargetIds).getOrElse { err ->
                            lastError = err.message ?: "小管家操作提案解析失败"
                            return@use null
                        }
                        onReplyUpdate(parsed.reply)
                        return@use parsed
                    }

                    var notifiedActions = false
                    var notifiedReasoning = false
                    var lastEmittedVisible = ""
                    var lastUiFlushMs = 0L
                    var finishReason = ""
                    var contentBytes = 0

                    fun consumeSseData(dataPayload: String) {
                        val chunkObj = JSONObject(dataPayload)
                        val choice = chunkObj.optJSONArray("choices")?.optJSONObject(0) ?: return
                        val fr = choice.opt("finish_reason") as? String
                        if (!fr.isNullOrBlank()) finishReason = fr
                        val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return

                        val reasoningPiece = delta.opt("reasoning_content") as? String ?: ""
                        if (reasoningPiece.isNotEmpty() && fullContent.isEmpty() && !notifiedReasoning) {
                            notifiedReasoning = true
                            onReasoningActive()
                        }

                        val token = delta.opt("content") as? String ?: ""
                        if (token.isNotEmpty()) {
                            contentBytes += token.toByteArray(Charsets.UTF_8).size
                            if (contentBytes > 256 * 1024) throw IOException("流式累计文本过长")
                            fullContent.append(token)
                            if (notifiedActions) return
                            val rawSoFar = fullContent.toString()
                            val delimIdx = rawSoFar.indexOf(ACTIONS_DELIMITER)
                            if (delimIdx >= 0) {
                                val cleanReply = rawSoFar.substring(0, delimIdx).trim()
                                if (cleanReply != lastEmittedVisible) {
                                    lastEmittedVisible = cleanReply
                                    lastUiFlushMs = System.currentTimeMillis()
                                    onReplyUpdate(cleanReply)
                                }
                                notifiedActions = true
                                onParsingActions()
                            } else {
                                val nowMs = System.currentTimeMillis()
                                if (lastUiFlushMs == 0L || nowMs - lastUiFlushMs >= 55L) {
                                    val safeVisible = stripTrailingDelimiterPrefix(rawSoFar, ACTIONS_DELIMITER)
                                    if (!safeVisible.trimStart().startsWith("{") &&
                                        !safeVisible.trimStart().startsWith("[") &&
                                        !safeVisible.trimStart().startsWith("```json", ignoreCase = true) &&
                                        safeVisible != lastEmittedVisible
                                    ) {
                                        lastEmittedVisible = safeVisible
                                        lastUiFlushMs = nowMs
                                        onReplyUpdate(safeVisible)
                                    }
                                }
                            }
                        }
                    }

                    val sawDone = consumeEvents(body, ::consumeSseData)
                    if (finishReason.isNotEmpty() && finishReason != "stop") {
                        throw IOException("模型未完整输出：$finishReason")
                    }
                    if (!sawDone && finishReason != "stop") {
                        throw IOException("流式响应未正常结束")
                    }

                    val finalRaw = fullContent.toString().trim()
                    if (finalRaw.isEmpty()) {
                        lastError = "模型返回内容为空"
                        return@use null
                    }
                    if (finishReason.equals("length", ignoreCase = true) && finalRaw.contains(ACTIONS_DELIMITER)) {
                        lastError = "AI 输出超长被截断，操作提案不完整，请重试"
                        return@use null
                    }
                    val parsed = parseStewardOutputStrict(finalRaw, nowMillis, allowedTargetIds).getOrElse { err ->
                        lastError = err.message ?: "小管家操作提案结构不完整，请重试"
                        return@use null
                    }
                    if (parsed.reply != lastEmittedVisible) {
                        onReplyUpdate(parsed.reply)
                    }
                    parsed
                }
            }.onFailure { err ->
                call?.cancel()
                if (err is kotlinx.coroutines.CancellationException) throw err
                lastError = err.message ?: "网络异常"
            }.getOrNull()

            if (attempt != null) {
                return@withContext Result.success(attempt)
            }
            if (!pathMiss) break
        }
        Result.failure(RuntimeException(lastError))
    }

    /**
     * Conversational AI bookkeeping & ledger Q&A endpoint.
     * Parses multi-bill natural language (including complex context, AA splits, relative dates)
     * and answers questions based on the provided local monthly ledger snapshot.
     */
    suspend fun chatBookkeeping(
        baseUrl: String,
        apiKey: String,
        model: String,
        userMessage: String,
        history: List<AiChatTurn>,
        expenseCategories: List<String>,
        incomeCategories: List<String>,
        transferCategories: List<String>,
        ledgerSnapshot: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Result<AiChatBookkeepingResponse> = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl)
        if (normalized.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 AI Base URL"))
        }
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
        }

        val modelId = model.trim().ifBlank { DEFAULT_MODEL }
        val todayStr = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val systemPrompt = buildString {
            append("你是 HarvestBill 手机记账 App 的智能语音与对话记账助手。当前日期：").append(todayStr).append("。\n")
            append("你的职责有两个：\n")
            append("1. 记账提取：当用户描述一笔或多笔花销、收入、红包、AA退款或转账时，把每一笔精确拆分为结构化账单。\n")
            append("2. 账单问答：当用户询问本月花费、收入、分类占比、消费建议时，结合下方本地账本摘要给出简洁有用的中文回复。\n\n")
            append("【用户当前可用分类（必须严格从中选择）】\n")
            append("- 支出(EXPENSE)：").append(expenseCategories.joinToString("、")).append('\n')
            append("- 收入(INCOME)：").append(incomeCategories.joinToString("、")).append('\n')
            append("- 其他(TRANSFER)：").append(transferCategories.joinToString("、")).append("\n\n")
            if (ledgerSnapshot.isNotBlank()) {
                append("【当前账本摘要】\n").append(ledgerSnapshot).append("\n\n")
            }
            append("【输出格式要求（严格遵守）】\n")
            append("请只输出一个合法 JSON 对象，不要包含 Markdown 代码块之外的多余文字，不要使用 emoji：\n")
            append("""{"reply":"简短自然的中文回复","bills":[{"type":"EXPENSE","amount":18.5,"merchant":"瑞幸拿铁","category":"饮品零食","channel":"WECHAT","note":"简短备注","daysAgo":0}]}""")
            append("\n字段说明：\n")
            append("- type: 仅限 EXPENSE / INCOME / TRANSFER\n")
            append("- amount: 正数金额（单位：元，保留最多2位小数）\n")
            append("- merchant: 简洁商户或事项名称（2-16字）\n")
            append("- category: 必须完全匹配上方对应 type 的分类名\n")
            append("- channel: 仅限 WECHAT / ALIPAY / QQ / JD / TAOBAO / MEITUAN / DOUYIN / PDD / UNIONPAY / BANK / MANUAL（未提及时用 MANUAL）\n")
            append("- daysAgo: 整数，0=今天，1=昨天，2=前天，以此类推\n")
            append("- 如果用户只是提问或闲聊、没有要记的新账单，则 bills 为空数组 []。")
        }

        val messages = JSONArray().put(
            JSONObject().put("role", "system").put("content", systemPrompt)
        )
        history.takeLast(8).forEach { turn ->
            messages.put(JSONObject().put("role", turn.role).put("content", turn.content))
        }
        messages.put(JSONObject().put("role", "user").put("content", userMessage))

        val isReasoningModel = modelId.contains("reasoner", ignoreCase = true) ||
            modelId.contains("pro", ignoreCase = true) ||
            modelId.startsWith("o1", ignoreCase = true) ||
            modelId.startsWith("o3", ignoreCase = true) ||
            modelId.startsWith("o4", ignoreCase = true)

        val payload = JSONObject()
            .put("model", modelId)
            .put("max_tokens", if (isReasoningModel) 1536 else 900)
            .put("messages", messages)
        if (!isReasoningModel) {
            payload.put("temperature", 0.2)
        }

        val chatClient = client.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()

        val candidateEndpoints = buildList {
            add("$normalized/chat/completions")
            if (!normalized.endsWith("/v1")) {
                add("$normalized/v1/chat/completions")
            }
        }

        var lastError = "AI 请求失败"
        for (endpoint in candidateEndpoints) {
            var pathMiss = false
            val attempt = runCatching {
                val request = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                chatClient.newCall(request).consume use@{ resp ->
                    pathMiss = resp.code == 404 || resp.code == 405
                    val body = resp.boundedBody()
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code}: ${extractErrorMessage(body)}"
                        return@use null
                    }
                    val json = JSONObject(body)
                    val content = (json.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.opt("content") as? String)
                        ?.trim()
                        .orEmpty()
                    if (content.isBlank()) {
                        lastError = "模型返回内容为空"
                        return@use null
                    }
                    parseChatBookkeepingContent(content, nowMillis)
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
                lastError = err.message ?: "网络异常"
            }.getOrNull()

            if (attempt != null) {
                return@withContext Result.success(attempt)
            }
            if (!pathMiss) break
        }
        Result.failure(RuntimeException(lastError))
    }

    companion object {
        // DeepSeek Official OpenAI-compatible defaults
        const val DEEPSEEK_BASE_URL = "https://api.deepseek.com"
        const val DEFAULT_BASE_URL = DEEPSEEK_BASE_URL
        const val DEFAULT_MODEL = "deepseek-chat"
        const val BILLS_DELIMITER = "<<<BILLS>>>"
        const val ACTIONS_DELIMITER = "<<<ACTIONS>>>"
        val DEEPSEEK_RECOMMENDED_MODELS = listOf("deepseek-chat", "deepseek-reasoner")

        internal fun stripTrailingDelimiterPrefix(text: String, delimiter: String = BILLS_DELIMITER): String {
            val maxCheck = minOf(text.length, delimiter.length - 1)
            for (len in maxCheck downTo 1) {
                if (text.endsWith(delimiter.substring(0, len))) {
                    return text.dropLast(len)
                }
            }
            return text
        }

        internal fun parseStewardOutput(
            rawOutput: String,
            nowMillis: Long = System.currentTimeMillis(),
            allowedTargetIds: Set<Long>? = null
        ): AiStewardResponse {
            val delimIdx = rawOutput.indexOf(ACTIONS_DELIMITER)
            if (delimIdx >= 0) {
                val replyPart = rawOutput.substring(0, delimIdx).trim()
                val actionsRaw = rawOutput.substring(delimIdx + ACTIONS_DELIMITER.length)
                    .replace(Regex("```json\\s*", RegexOption.IGNORE_CASE), "")
                    .replace("```", "")
                    .trim()
                val actions = parseStewardActionsArray(actionsRaw, nowMillis, allowedTargetIds)
                val finalReply = replyPart.ifBlank {
                    if (actions.isNotEmpty()) {
                        "已整理好 ${actions.size} 项账单操作提案，请核对后决定是否执行。"
                    } else {
                        "已完成处理。"
                    }
                }
                return AiStewardResponse(reply = finalReply, actions = actions)
            }

            // Fallback: if model used <<<BILLS>>> instead of <<<ACTIONS>>>, wrap as ADD_BILLS cleanly
            if (rawOutput.contains(BILLS_DELIMITER)) {
                val bp = parseStreamedBookkeepingOutput(rawOutput, nowMillis)
                val wrapped = if (bp.bills.isNotEmpty()) {
                    listOf(
                        AiStewardActionProposal(
                            kind = StewardActionKind.ADD_BILLS,
                            summary = "新增 ${bp.bills.size} 笔账单",
                            billsToAdd = bp.bills
                        )
                    )
                } else emptyList()
                return AiStewardResponse(reply = bp.reply, actions = wrapped)
            }

            // Fallback: if model forgot <<<ACTIONS>>> but appended a fenced ```json block containing "action"
            val fencedRegex = Regex("```(?:json)?\\s*([\\[{][\\s\\S]*?[\\]}])\\s*```", RegexOption.IGNORE_CASE)
            val fencedMatch = fencedRegex.find(rawOutput)
            if (fencedMatch != null && fencedMatch.groupValues[1].contains("\"action\"")) {
                val actions = parseStewardActionsArray(fencedMatch.groupValues[1], nowMillis, allowedTargetIds)
                if (actions.isNotEmpty()) {
                    val replyClean = rawOutput.removeRange(fencedMatch.range).trim()
                        .ifBlank { "已整理好 ${actions.size} 项账单操作提案，请核对后决定是否执行。" }
                    return AiStewardResponse(reply = replyClean, actions = actions)
                }
            }

            return AiStewardResponse(reply = rawOutput.trim(), actions = emptyList())
        }

        internal fun parseStewardOutputStrict(
            rawOutput: String,
            nowMillis: Long = System.currentTimeMillis(),
            allowedTargetIds: Set<Long>? = null
        ): Result<AiStewardResponse> {
            val delimIdx = rawOutput.indexOf(ACTIONS_DELIMITER)
            if (delimIdx >= 0) {
                val actionsRaw = stripOuterCodeFence(rawOutput.substring(delimIdx + ACTIONS_DELIMITER.length))
                if (actionsRaw.isBlank() || parseStewardActionsJsonStrict(actionsRaw, nowMillis, allowedTargetIds) == null) {
                    return Result.failure(IllegalStateException("小管家操作 JSON 截断或格式异常，请重试"))
                }
            } else if (rawOutput.contains(BILLS_DELIMITER)) {
                parseStreamedBookkeepingOutputStrict(rawOutput, nowMillis).onFailure {
                    return Result.failure(it)
                }
            }
            return Result.success(parseStewardOutput(rawOutput, nowMillis, allowedTargetIds))
        }

        internal fun parseStreamedBookkeepingOutputStrict(
            rawOutput: String,
            nowMillis: Long = System.currentTimeMillis()
        ): Result<AiChatBookkeepingResponse> {
            val delimIdx = rawOutput.indexOf(BILLS_DELIMITER)
            if (delimIdx >= 0) {
                val billsRaw = stripOuterCodeFence(rawOutput.substring(delimIdx + BILLS_DELIMITER.length))
                if (wholeJson(billsRaw) !is JSONArray) {
                    return Result.failure(IllegalStateException("AI 账单列表被截断或格式异常，请重试"))
                }
            } else if (stripOuterCodeFence(rawOutput).startsWith("{")) {
                if (wholeJson(stripOuterCodeFence(rawOutput)) !is JSONObject) {
                    return Result.failure(IllegalStateException("AI 账单 JSON 截断，请重试"))
                }
            }
            return Result.success(parseStreamedBookkeepingOutput(rawOutput, nowMillis))
        }

        private fun stripOuterCodeFence(raw: String): String {
            var s = raw.trim()
            if (s.startsWith("```")) {
                val nl = s.indexOf('\n')
                s = if (nl >= 0) s.substring(nl + 1) else s.removePrefix("```")
                if (s.trimEnd().endsWith("```")) {
                    s = s.trimEnd().removeSuffix("```")
                }
            }
            return s.trim()
        }
        private fun wholeJson(raw: String): Any? = runCatching {
            val reader = org.json.JSONTokener(raw.trim())
            val value = reader.nextValue()
            value.takeIf { reader.nextClean() == 0.toChar() }
        }.getOrNull()
        private fun parseStewardActionsJsonStrict(raw: String, nowMillis: Long, allowedTargetIds: Set<Long>?): List<AiStewardActionProposal>? {
            val value = wholeJson(raw) ?: return null
            val arr = when (value) {
                is JSONObject -> JSONArray().put(value)
                is JSONArray -> value
                else -> return null
            }
            return parseStewardActionsFromArray(arr, nowMillis, allowedTargetIds)
        }

        private fun parseStewardActionsArray(raw: String, nowMillis: Long, allowedTargetIds: Set<Long>?): List<AiStewardActionProposal> {
            return parseStewardActionsJsonStrict(raw, nowMillis, allowedTargetIds) ?: emptyList()
        }

        private fun JSONObject.optNonNullString(key: String): String =
            (opt(key) as? String)?.trim().orEmpty()

        private fun parseStewardActionsFromArray(arr: JSONArray, nowMillis: Long, allowedTargetIds: Set<Long>?): List<AiStewardActionProposal> {
            val validScopes = setOf("CURRENT_MONTH", "LAST_MONTH", "ALL")
            val validTypes = setOf("", "EXPENSE", "INCOME", "TRANSFER")
            return runCatching {
                val out = mutableListOf<AiStewardActionProposal>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val kind = StewardActionKind.fromName(obj.optNonNullString("action")) ?: continue
                    val summary = obj.optNonNullString("summary").ifBlank { kind.label }
                    val stringKeys = listOf("summary", "newType", "type", "newCategory", "category",
                        "newMerchant", "merchant", "newNote", "note", "scope", "typeFilter",
                        "categoryFilter", "format", "title")
                    if (stringKeys.any { obj.has(it) && !obj.isNull(it) && obj.opt(it) !is String }) continue
                    if (obj.has("ids") && obj.has("targetIds")) continue
                    val idKey = if (obj.has("ids")) "ids" else "targetIds"
                    val ids = mutableListOf<Long>()
                    if (obj.has(idKey)) {
                        val array = obj.optJSONArray(idKey) ?: continue
                        for (j in 0 until array.length()) {
                            val id = parseStrictPositiveLong(array.opt(j)) ?: break
                            if (allowedTargetIds != null && id !in allowedTargetIds) break
                            ids += id
                        }
                        if (ids.size != array.length()) continue
                    }
                    if (kind == StewardActionKind.EXPORT_BILLS &&
                        obj.has("format") && obj.optNonNullString("format").uppercase() !in
                        setOf("EXCEL", "PDF", "IMAGE", "CSV")) continue
                    val bills = parseBillsFromJsonArray(obj.optJSONArray("bills"), nowMillis)
                    val newTypeRaw = obj.optNonNullString("newType").ifBlank { obj.optNonNullString("type") }
                    val newType = TransactionType.values().firstOrNull { it.name == newTypeRaw.uppercase() }
                    if (newTypeRaw.isNotEmpty() && newType == null) continue
                    val newAmountCents = if (obj.has("newAmount") && !obj.isNull("newAmount")) {
                        parseStrictPositiveCents(obj.opt("newAmount"))
                    } else null
                    if (!obj.isNull("newAmount") && newAmountCents == null) continue
                    val newCat = obj.optNonNullString("newCategory").ifBlank { obj.optNonNullString("category") }
                    val newMerchant = obj.optNonNullString("newMerchant").ifBlank { obj.optNonNullString("merchant") }
                    val newNote = obj.optNonNullString("newNote").ifBlank { obj.optNonNullString("note") }

                    // Strict per-action validity checks
                    when (kind) {
                        StewardActionKind.ADD_BILLS -> if (bills.isEmpty()) continue
                        StewardActionKind.DELETE_BILLS -> if (ids.isEmpty()) continue
                        StewardActionKind.UPDATE_BILLS -> {
                            if (ids.isEmpty()) continue
                            if (newCat.isBlank() && newMerchant.isBlank() && newNote.isBlank() && newType == null && newAmountCents == null) continue
                        }
                        StewardActionKind.PIN_BILLS -> {
                            if (ids.isEmpty()) continue
                            if (obj.opt("pinned") !is Boolean) continue
                        }
                        StewardActionKind.EXPORT_BILLS -> Unit
                    }

                    val rawScope = obj.optNonNullString("scope").uppercase().ifBlank { "CURRENT_MONTH" }
                    val rawTypeFilter = obj.optNonNullString("typeFilter").uppercase()
                    if (kind == StewardActionKind.EXPORT_BILLS && (rawScope !in validScopes || rawTypeFilter !in validTypes)) {
                        continue
                    }

                    out += AiStewardActionProposal(
                        kind = kind,
                        summary = summary,
                        targetIds = ids.distinct(),
                        billsToAdd = bills,
                        newCategoryName = newCat,
                        newMerchant = newMerchant,
                        newNote = newNote,
                        newType = newType,
                        newAmountCents = newAmountCents,
                        pinned = (obj.opt("pinned") as? Boolean) ?: true,
                        exportFormat = ExportFormat.fromName(obj.optNonNullString("format").ifBlank { "EXCEL" }),
                        exportScope = rawScope,
                        exportTitle = obj.optNonNullString("title"),
                        exportCategoryFilter = obj.optNonNullString("categoryFilter"),
                        exportTypeFilter = rawTypeFilter
                    )
                }
                out
            }.getOrDefault(emptyList())
        }

        internal fun parseStreamedBookkeepingOutput(
            rawOutput: String,
            nowMillis: Long = System.currentTimeMillis()
        ): AiChatBookkeepingResponse {
            val delimIdx = rawOutput.indexOf(BILLS_DELIMITER)
            if (delimIdx >= 0) {
                val replyPart = rawOutput.substring(0, delimIdx).trim()
                val billsRaw = rawOutput.substring(delimIdx + BILLS_DELIMITER.length)
                    .replace(Regex("```json\\s*", RegexOption.IGNORE_CASE), "")
                    .replace("```", "")
                    .trim()
                val bills = parseBillsJsonArray(billsRaw, nowMillis)
                val finalReply = replyPart.ifBlank {
                    if (bills.isNotEmpty()) {
                        "已为你整理好 ${bills.size} 笔账单，核对无误后点击「确认入账」即可。"
                    } else {
                        "已完成解析。"
                    }
                }
                return AiChatBookkeepingResponse(reply = finalReply, bills = bills)
            }
            // Backward-compatible fallback if a model outputs {"reply":..., "bills":[...]} JSON directly
            return parseChatBookkeepingContent(rawOutput, nowMillis)
        }

        private fun parseBillsJsonArray(raw: String, nowMillis: Long): List<AiParsedBillItem> {
            val start = raw.indexOf('[')
            val end = raw.lastIndexOf(']')
            if (start < 0 || end <= start) return emptyList()
            val arrStr = raw.substring(start, end + 1)
            return runCatching {
                val arr = JSONArray(arrStr)
                parseBillsFromJsonArray(arr, nowMillis)
            }.getOrDefault(emptyList())
        }

        private fun parseBillsFromJsonArray(billsArr: JSONArray?, nowMillis: Long): List<AiParsedBillItem> {
            if (billsArr == null) return emptyList()
            val bills = mutableListOf<AiParsedBillItem>()
            val zone = ZoneId.systemDefault()
            val nowZdt = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)

            for (i in 0 until billsArr.length()) {
                val item = billsArr.optJSONObject(i) ?: continue
                val amountCents = parseStrictPositiveCents(item.opt("amount")) ?: continue

                if (listOf("id", "targetId", "ids", "targetIds").any { item.has(it) }) continue
                if (listOf("merchant", "category", "note", "channel").any {
                        item.has(it) && !item.isNull(it) && item.opt(it) !is String
                    }) continue
                val type = TransactionType.values().firstOrNull {
                    it.name == item.optNonNullString("type").uppercase()
                } ?: continue
                val merchant = item.optNonNullString("merchant").ifBlank { type.label }.take(24)
                val categoryName = item.optNonNullString("category")
                val channel = if (!item.has("channel")) PaymentChannel.MANUAL else
                    PaymentChannel.values().firstOrNull {
                        it.name == item.optNonNullString("channel").uppercase()
                    } ?: continue
                val note = item.optNonNullString("note").take(48)
                val daysAgo = if (!item.has("daysAgo")) 0 else when (val d = item.opt("daysAgo")) {
                    is Int -> d.takeIf { it in 0..3650 } ?: continue
                    is Long -> d.takeIf { it in 0L..3650L }?.toInt() ?: continue
                    else -> continue
                }
                val ts = if (daysAgo == 0) {
                    nowMillis
                } else {
                    nowZdt.minusDays(daysAgo.toLong()).toInstant().toEpochMilli()
                }

                bills += AiParsedBillItem(
                    type = type,
                    amountCents = amountCents,
                    merchant = merchant,
                    categoryName = categoryName,
                    channel = channel,
                    note = note,
                    timestamp = ts
                )
            }
            return bills
        }

        internal fun matchCandidateCategory(rawContent: String, candidateCategories: List<String>): String? {
            val cleaned = rawContent.trim().trim('「', '」', '“', '”', '"', '\'', '`', '。', '.', '!', '！').trim()
            return candidateCategories.firstOrNull { it.isNotBlank() && it == cleaned }
        }

        internal fun parseStrictPositiveLong(raw: Any?): Long? {
            if (raw == null || raw === JSONObject.NULL) return null
            return when (raw) {
                is Int -> if (raw > 0) raw.toLong() else null
                is Long -> if (raw > 0L) raw else null
                is Number -> {
                    val bd = runCatching { BigDecimal(raw.toString()) }.getOrNull() ?: return null
                    if (bd.stripTrailingZeros().scale() > 0) return null
                    val v = runCatching { bd.longValueExact() }.getOrNull() ?: return null
                    if (v > 0L) v else null
                }
                is String -> {
                    val t = raw.trim()
                    if (!t.matches(Regex("""^[1-9]\d{0,17}$"""))) return null
                    t.toLongOrNull()?.takeIf { it > 0L }
                }
                else -> null
            }
        }

        internal fun parseStrictPositiveCents(raw: Any?): Long? {
            if (raw == null || raw === JSONObject.NULL) return null
            val str = when (raw) {
                is Number -> raw.toString()
                is String -> raw.trim()
                else -> return null
            }
            val bd = runCatching { BigDecimal(str) }.getOrNull() ?: return null
            if (bd.signum() <= 0 || bd > com.pocket.autoledger.data.model.MoneyFormat.MAX_YUAN) return null
            val scaled = bd.movePointRight(2)
            if (scaled.stripTrailingZeros().scale() > 0) return null
            val cents = runCatching { scaled.longValueExact() }.getOrNull() ?: return null
            return cents.takeIf { it in 1L..com.pocket.autoledger.data.model.MoneyFormat.MAX_AMOUNT_CENTS }
        }

        fun normalizeBaseUrl(raw: String): String {
            val s = raw.trim()
            if (s.isEmpty() || s.any { it <= ' ' || it == '\\' } ||
                '?' in s || '#' in s || s.startsWith('/')) return ""
            val explicit = "://" in s
            val candidate = if (explicit) s else "https://$s"
            val authority = candidate.substringAfter("://").substringBefore('/')
            if (authority.isEmpty() || '@' in authority || '%' in authority) return ""
            val url = candidate.toHttpUrlOrNull() ?: return ""
            val local = url.host in setOf("localhost", "127.0.0.1", "::1")
            if (!local && url.scheme != "https") return ""
            // 防止把 localhost 的伪装子域当成本地服务，包括省略协议的情况。
            if (url.host.startsWith("localhost.")) return ""
            val normalized = if (!explicit && local) {
                ("http://$s").toHttpUrlOrNull() ?: return ""
            } else url
            return normalized.toString().trimEnd('/')
                .removeSuffix("/chat/completions").removeSuffix("/models").trimEnd('/')
        }

        internal fun parseModelIds(jsonBody: String): List<String> {
            val trimmed = jsonBody.trim()
            if (trimmed.isEmpty()) return emptyList()
            val ids = linkedSetOf<String>()
            runCatching {
                if (trimmed.startsWith("{")) {
                    val obj = JSONObject(trimmed)
                    val arr = obj.optJSONArray("data") ?: obj.optJSONArray("models")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.opt(i)
                            when (item) {
                                is JSONObject -> {
                                    val id = item.optString("id").ifBlank { item.optString("name") }.trim()
                                    if (id.isNotEmpty()) ids += id
                                }
                                is String -> if (item.isNotBlank()) ids += item.trim()
                            }
                        }
                    }
                } else if (trimmed.startsWith("[")) {
                    val arr = JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        val item = arr.opt(i)
                        when (item) {
                            is JSONObject -> {
                                val id = item.optString("id").ifBlank { item.optString("name") }.trim()
                                if (id.isNotEmpty()) ids += id
                            }
                            is String -> if (item.isNotBlank()) ids += item.trim()
                        }
                    }
                }
            }
            return ids.toList().sorted()
        }

        internal fun parseChatBookkeepingContent(
            rawContent: String,
            nowMillis: Long = System.currentTimeMillis()
        ): AiChatBookkeepingResponse {
            val cleaned = rawContent
                .replace(Regex("```json\\s*", RegexOption.IGNORE_CASE), "")
                .replace("```", "")
                .trim()

            val jsonCandidate = extractFirstJsonObject(cleaned)
            if (jsonCandidate != null) {
                val parsed = runCatching {
                    val obj = JSONObject(jsonCandidate)
                    val reply = obj.optString("reply").trim()
                    val billsArr = obj.optJSONArray("bills")
                    val bills = parseBillsFromJsonArray(billsArr, nowMillis)

                    val finalReply = reply.ifBlank {
                        if (bills.isNotEmpty()) {
                            "已为你整理好 ${bills.size} 笔账单，核对无误后点击「确认入账」即可。"
                        } else {
                            "已收到，如需记账可以直接告诉我消费内容和金额。"
                        }
                    }
                    AiChatBookkeepingResponse(reply = finalReply, bills = bills)
                }.getOrNull()

                if (parsed != null) return parsed
            }

            return AiChatBookkeepingResponse(
                reply = cleaned.ifBlank { "已完成解析。" },
                bills = emptyList()
            )
        }

        private fun extractFirstJsonObject(text: String): String? {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return text.substring(start, end + 1)
        }

        private fun extractErrorMessage(body: String): String {
            return runCatching {
                val obj = JSONObject(body)
                obj.optJSONObject("error")?.optString("message")
                    ?: obj.optString("message")
                    ?: body.take(80)
            }.getOrDefault(body.take(80)).ifBlank { "未知错误" }
        }
    }
}
