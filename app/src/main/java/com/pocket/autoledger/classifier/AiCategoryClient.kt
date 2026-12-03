package com.pocket.autoledger.classifier

import com.pocket.autoledger.data.model.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * OpenAI-compatible AI merchant classifier client.
 * - Default provider: DeepSeek Official (2026 V4 family: deepseek-flash / deepseek-v4-pro at https://api.deepseek.com)
 * - Custom third-party provider: Any user-supplied Base URL + API Key + Model ID (no hardcoded third-party vendors)
 * - Supports dynamic model listing via GET /models
 */
class AiCategoryClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("请先填写 Base URL"))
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
                val request = Request.Builder()
                    .url(endpoint)
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .addHeader("Accept", "application/json")
                    .get()
                    .build()

                val attempt = runCatching {
                    client.newCall(request).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            lastError = "HTTP ${resp.code}: ${extractErrorMessage(body)}"
                            return@use null
                        }
                        parseModelIds(body)
                    }
                }.onFailure {
                    lastError = it.message ?: "网络请求异常"
                }.getOrNull()

                if (!attempt.isNullOrEmpty()) {
                    return@withContext Result.success(attempt)
                }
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
            .put("max_tokens", if (isReasoningModel) 512 else 32)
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
            val request = Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val matched = runCatching {
                client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val content = json.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        ?.trim()
                        .orEmpty()
                    candidateCategories.firstOrNull { content == it }
                        ?: candidateCategories.firstOrNull { content.contains(it) }
                }
            }.getOrNull()

            if (matched != null) return@withContext matched
        }
        null
    }

    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): Result<String> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) return@withContext Result.failure(IllegalArgumentException("请先填写 API Key"))
            val result = classifyMerchant(
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = model,
                merchant = "瑞幸咖啡",
                amountCents = 1800L,
                type = TransactionType.EXPENSE,
                candidateCategories = listOf("餐饮美食", "饮品零食", "交通出行", "日用购物")
            )
            if (result != null) {
                Result.success("连接成功！模型「${model.ifBlank { DEFAULT_MODEL }}」测试「瑞幸咖啡」→ $result")
            } else {
                Result.failure(RuntimeException("请求失败或模型未返回有效分类，请检查 Base URL、API Key 与 Model ID"))
            }
        }

    companion object {
        // 2026 DeepSeek Official OpenAI-compatible defaults (V4 family)
        const val DEEPSEEK_BASE_URL = "https://api.deepseek.com"
        const val DEFAULT_BASE_URL = DEEPSEEK_BASE_URL
        const val DEFAULT_MODEL = "deepseek-flash"
        val DEEPSEEK_RECOMMENDED_MODELS = listOf("deepseek-flash", "deepseek-v4-pro")

        fun normalizeBaseUrl(raw: String): String {
            var u = raw.trim().trimEnd('/')
            if (u.endsWith("/chat/completions")) {
                u = u.removeSuffix("/chat/completions").trimEnd('/')
            }
            if (u.endsWith("/models")) {
                u = u.removeSuffix("/models").trimEnd('/')
            }
            return u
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
