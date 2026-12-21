package com.pocket.autoledger.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

data class WebDavConfig(
    val baseUrl: String,
    val username: String,
    val password: String
)

interface SharedSyncTransport {
    suspend fun testConnection(config: WebDavConfig): Result<String>
    suspend fun ensureBookDirectory(config: WebDavConfig, bookId: String)
    suspend fun listPeerFiles(config: WebDavConfig, bookId: String): List<String>
    suspend fun downloadFile(config: WebDavConfig, bookId: String, fileName: String): String?
    suspend fun uploadFile(config: WebDavConfig, bookId: String, fileName: String, content: String)
}

class WebDavSyncTransport(
    private val client: OkHttpClient = defaultClient()
) : SharedSyncTransport {

    companion object {
        const val JIANGUOYUN_BASE_URL = "https://dav.jianguoyun.com/dav/"
        const val JIANGUOYUN_SIGNUP_URL = "https://www.jianguoyun.com/d/signup"
        const val JIANGUOYUN_DOWNLOAD_URL = "https://www.jianguoyun.com/s/downloads"
        const val JIANGUOYUN_SECURITY_GUIDE_URL = "https://www.jianguoyun.com/#/safety"
        private const val ROOT_FOLDER = "HarvestBill_Shared"
        private const val MAX_REMOTE_FILE_BYTES = SharedSyncCrypto.MAX_ENVELOPE_BYTES
        private const val MAX_PROPFIND_XML_BYTES = 2 * 1024 * 1024
        private val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
        private val TEXT_MEDIA = "text/plain; charset=utf-8".toMediaType()
        private val HREF_REGEX = Regex("""<(?:[A-Za-z0-9_-]+:)?href[^>]*>([^<]+)</(?:[A-Za-z0-9_-]+:)?href>""", RegexOption.IGNORE_CASE)
        private val SAFE_DEVICE_FILE_REGEX = Regex("""^device_[A-Za-z0-9_-]{4,64}\.hbenc$""")
        private val SAFE_BOOK_ID_REGEX = Regex("""^[A-Za-z0-9_-]{4,64}$""")

        private const val PROPFIND_BODY =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getlastmodified/></d:prop></d:propfind>"""

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        fun isSameOrigin(urlA: String, urlB: String): Boolean {
            val a = urlA.trim().toHttpUrlOrNull() ?: return false
            val b = urlB.trim().toHttpUrlOrNull() ?: return false
            return a.scheme.equals(b.scheme, ignoreCase = true) &&
                a.host.equals(b.host, ignoreCase = true) &&
                a.port == b.port
        }

        private fun readBodyBounded(body: ResponseBody, maxBytes: Int, limitError: String): ByteArray {
            val declared = body.contentLength()
            if (declared > maxBytes) throw IOException(limitError)
            val out = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IOException(limitError)
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        }

        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val withSlash = if (trimmed.endsWith("/")) trimmed else "$trimmed/"
            val uri = runCatching { URI(withSlash) }.getOrNull()
                ?: throw IllegalArgumentException("WebDAV 地址格式无效")
            require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
                "安全限制：WebDAV 地址必须以 https:// 开头"
            }
            return withSlash
        }

        internal fun extractDeviceFileNamesFromPropfindXml(xml: String): List<String> {
            val result = linkedSetOf<String>()
            HREF_REGEX.findAll(xml).forEach { match ->
                val rawHref = match.groupValues[1].trim().trimEnd('/')
                val decoded = runCatching { URLDecoder.decode(rawHref, "UTF-8") }.getOrDefault(rawHref)
                val baseName = decoded.substringAfterLast('/')
                if (SAFE_DEVICE_FILE_REGEX.matches(baseName)) {
                    result += baseName
                }
            }
            return result.toList()
        }
    }

    private fun validateConfig(config: WebDavConfig): WebDavConfig {
        val normalizedUrl = normalizeBaseUrl(config.baseUrl)
        require(config.username.isNotBlank()) { "请填写 WebDAV 账号（邮箱）" }
        require(config.password.isNotBlank()) { "请填写 WebDAV 应用密码" }
        return config.copy(
            baseUrl = normalizedUrl,
            username = config.username.trim(),
            password = config.password.trim()
        )
    }

    private fun authHeader(config: WebDavConfig): String =
        Credentials.basic(config.username, config.password, Charsets.UTF_8)

    internal class WebDavHttpException(val statusCode: Int, message: String) : IOException(message)

    private fun friendlyHttpError(code: Int, action: String): WebDavHttpException {
        val hint = when (code) {
            401 -> "账号或应用密码错误（坚果云请使用「安全选项」中生成的第三方应用密码，而非登录密码）"
            403 -> "网盘拒绝访问（403），请确认目录具备读写权限"
            404 -> "目标路径不存在（404），请检查 WebDAV 地址是否以 /dav/ 结尾"
            409 -> "上级目录尚未创建或路径冲突（409）"
            429, 503 -> "网盘访问过于频繁（$code），请稍后再试"
            else -> "$action 失败（HTTP $code）"
        }
        return WebDavHttpException(code, hint)
    }

    private fun rootDirUrl(config: WebDavConfig): String = "${config.baseUrl}$ROOT_FOLDER/"

    private fun bookDirUrl(config: WebDavConfig, bookId: String): String {
        require(SAFE_BOOK_ID_REGEX.matches(bookId)) { "共享账本 ID 格式无效" }
        return "${rootDirUrl(config)}$bookId/"
    }

    private fun fileUrl(config: WebDavConfig, bookId: String, fileName: String): String {
        require(SAFE_DEVICE_FILE_REGEX.matches(fileName)) { "同步文件名无效" }
        return "${bookDirUrl(config, bookId)}$fileName"
    }

    override suspend fun testConnection(config: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val valid = validateConfig(config)
            val req = Request.Builder()
                .url(valid.baseUrl)
                .header("Authorization", authHeader(valid))
                .header("Depth", "0")
                .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code in 200..299 || resp.code == 207) {
                    "连接成功，WebDAV 可正常读写"
                } else {
                    throw friendlyHttpError(resp.code, "连接测试")
                }
            }
        }
    }

    private fun verifyDirectoryExists(valid: WebDavConfig, url: String): Boolean {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(valid))
            .header("Depth", "0")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA))
            .build()
        return client.newCall(req).execute().use { resp ->
            resp.code in 200..299 || resp.code == 207
        }
    }

    private fun mkcolIfMissing(valid: WebDavConfig, url: String) {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(valid))
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .build()
        val code = client.newCall(req).execute().use { it.code }
        if (code in 200..299) return
        if (code == 405 || code == 301 || code == 302) {
            // Confirm target is actually an accessible WebDAV directory before treating as already-exists
            if (verifyDirectoryExists(valid, url)) return
        }
        throw friendlyHttpError(code, "创建同步目录")
    }

    override suspend fun ensureBookDirectory(config: WebDavConfig, bookId: String) = withContext(Dispatchers.IO) {
        val valid = validateConfig(config)
        mkcolIfMissing(valid, rootDirUrl(valid))
        mkcolIfMissing(valid, bookDirUrl(valid, bookId))
    }

    override suspend fun listPeerFiles(config: WebDavConfig, bookId: String): List<String> = withContext(Dispatchers.IO) {
        val valid = validateConfig(config)
        val req = Request.Builder()
            .url(bookDirUrl(valid, bookId))
            .header("Authorization", authHeader(valid))
            .header("Depth", "1")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA))
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 404) return@withContext emptyList()
            if (resp.code !in 200..299 && resp.code != 207) {
                throw friendlyHttpError(resp.code, "读取同步目录")
            }
            val body = resp.body ?: return@withContext emptyList()
            val xmlBytes = readBodyBounded(body, MAX_PROPFIND_XML_BYTES, "远端目录列表过大（超出 2 MB 上限）")
            extractDeviceFileNamesFromPropfindXml(String(xmlBytes, Charsets.UTF_8))
        }
    }

    override suspend fun downloadFile(config: WebDavConfig, bookId: String, fileName: String): String? =
        withContext(Dispatchers.IO) {
            val valid = validateConfig(config)
            val req = Request.Builder()
                .url(fileUrl(valid, bookId, fileName))
                .header("Authorization", authHeader(valid))
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@withContext null
                if (resp.code !in 200..299) {
                    throw friendlyHttpError(resp.code, "下载同步数据")
                }
                val body = resp.body ?: return@withContext null
                val bytes = readBodyBounded(body, MAX_REMOTE_FILE_BYTES, "远端同步文件超过 8 MB 上限")
                String(bytes, Charsets.UTF_8)
            }
        }

    override suspend fun uploadFile(config: WebDavConfig, bookId: String, fileName: String, content: String) =
        withContext(Dispatchers.IO) {
            val valid = validateConfig(config)
            val contentBytes = content.toByteArray(Charsets.UTF_8)
            require(contentBytes.size <= MAX_REMOTE_FILE_BYTES) { "同步数据超出 8 MB 上限，无法上传" }
            val req = Request.Builder()
                .url(fileUrl(valid, bookId, fileName))
                .header("Authorization", authHeader(valid))
                .put(contentBytes.toRequestBody(TEXT_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) {
                    throw friendlyHttpError(resp.code, "上传同步数据")
                }
            }
        }
}
