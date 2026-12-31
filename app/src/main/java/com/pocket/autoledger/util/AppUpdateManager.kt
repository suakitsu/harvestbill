package com.pocket.autoledger.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.pocket.autoledger.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val apkSha256: String?
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val currentVersion: String) : AppUpdateState
    data class UpdateAvailable(val release: AppReleaseInfo) : AppUpdateState
    data class Downloading(
        val release: AppReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
    }

    data class ReadyToInstall(
        val release: AppReleaseInfo,
        val apkPath: String
    ) : AppUpdateState

    data class Error(
        val message: String,
        val release: AppReleaseInfo? = null
    ) : AppUpdateState
}

enum class ApkInstallResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    FILE_INVALID
}

object AppUpdateManager {

    // Keep enough history to skip iOS-only, draft, and prerelease entries without
    // accidentally missing the newest Android APK release.
    const val RELEASES_API_URL = "https://api.github.com/repos/suakitsu/harvestbill/releases?per_page=30"
    const val RELEASES_PAGE_URL = "https://github.com/suakitsu/harvestbill/releases"
    private const val UPDATES_SUBDIR = "updates"
    private const val MAX_APK_BYTES = 150L * 1024L * 1024L
    private const val MAX_API_BYTES = 1024 * 1024
    private const val MAX_REDIRECTS = 5

    private val apiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /**
     * Compares two semantic version strings (with optional leading 'v'/'V' and '-prerelease').
     * Returns > 0 if [remote] is newer than [current], 0 if equal, < 0 if older.
     */
    fun compareVersions(remote: String, current: String): Int {
        val r = parseVersion(remote)
        val c = parseVersion(current)
        val maxLen = maxOf(r.numbers.size, c.numbers.size)
        for (i in 0 until maxLen) {
            val rv = r.numbers.getOrElse(i) { "0" }
            val cv = c.numbers.getOrElse(i) { "0" }
            val coreComparison = compareNumericIdentifiers(rv, cv)
            if (coreComparison != 0) return coreComparison
        }
        return when {
            r.prerelease == c.prerelease -> 0
            r.prerelease == null -> 1
            c.prerelease == null -> -1
            else -> comparePrerelease(r.prerelease, c.prerelease)
        }
    }

    private data class ParsedVersion(val numbers: List<String>, val prerelease: List<String>?)

    private fun parseVersion(raw: String): ParsedVersion {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val dashIdx = cleaned.indexOf('-')
        val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val pre = if (dashIdx >= 0) {
            cleaned.substring(dashIdx + 1).trim().split('.').filter { it.isNotEmpty() }.ifEmpty { null }
        } else {
            null
        }
        val nums = core.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.trimStart('0').ifEmpty { "0" }
        }
        return ParsedVersion(nums.ifEmpty { listOf("0") }, pre)
    }

    private fun compareNumericIdentifiers(left: String, right: String): Int {
        val lengthComparison = left.length.compareTo(right.length)
        return if (lengthComparison != 0) lengthComparison else left.compareTo(right)
    }

    private fun comparePrerelease(left: List<String>, right: List<String>): Int {
        val maxLen = maxOf(left.size, right.size)
        for (i in 0 until maxLen) {
            val l = left.getOrNull(i)
            val r = right.getOrNull(i)
            if (l == null) return -1
            if (r == null) return 1

            val lNumeric = l.all { it.isDigit() }
            val rNumeric = r.all { it.isDigit() }
            when {
                lNumeric && rNumeric -> {
                    val comparison = compareNumericIdentifiers(
                        l.trimStart('0').ifEmpty { "0" },
                        r.trimStart('0').ifEmpty { "0" }
                    )
                    if (comparison != 0) return comparison
                }
                lNumeric != rNumeric -> return if (lNumeric) -1 else 1
                else -> {
                    val comparison = l.compareTo(r)
                    if (comparison != 0) return comparison
                }
            }
        }
        return 0
    }

    internal fun isAllowedDownloadUrl(url: String): Boolean {
        val parsed = url.trim().toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase(Locale.US)
        return host == "github.com" ||
            host == "api.github.com" ||
            host.endsWith(".githubusercontent.com")
    }

    internal fun parseLatestAndroidRelease(releasesJsonArray: String): AppReleaseInfo? {
        val array = JSONArray(releasesJsonArray)
        var best: AppReleaseInfo? = null
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue
            if (obj.optBoolean("prerelease", false)) continue

            val tagName = obj.optString("tag_name", "").trim()
            if (tagName.isEmpty()) continue
            val versionName = tagName.removePrefix("v").removePrefix("V").trim()
            if (versionName.isEmpty() || !versionName.first().isDigit()) continue

            val assets = obj.optJSONArray("assets") ?: continue
            val apkAsset = selectAndroidApkAsset(assets) ?: continue
            val downloadUrl = apkAsset.optString("browser_download_url", "").trim()
            if (!isAllowedDownloadUrl(downloadUrl)) continue

            val htmlRaw = obj.optString("html_url", "").trim()
            val htmlUrl = if (isAllowedDownloadUrl(htmlRaw)) htmlRaw else RELEASES_PAGE_URL
            val sha256 = extractSha256(apkAsset.optString("digest", ""))

            val candidate = AppReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                releaseTitle = obj.optString("name", tagName).trim().ifEmpty { tagName },
                releaseNotes = obj.optString("body", "").trim(),
                htmlUrl = htmlUrl,
                apkName = apkAsset.optString("name", "harvestbill.apk").trim().ifEmpty { "harvestbill.apk" },
                apkDownloadUrl = downloadUrl,
                apkSizeBytes = apkAsset.optLong("size", 0L).coerceAtLeast(0L),
                apkSha256 = sha256
            )
            if (best == null || compareVersions(candidate.versionName, best.versionName) > 0) {
                best = candidate
            }
        }
        return best
    }

    private fun selectAndroidApkAsset(assets: JSONArray): JSONObject? {
        var fallbackApk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "").trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (name.equals("harvestbill.apk", ignoreCase = true)) return asset
            if (fallbackApk == null) fallbackApk = asset
        }
        return fallbackApk
    }

    private fun extractSha256(digestField: String): String? {
        val trimmed = digestField.trim()
        if (!trimmed.startsWith("sha256:", ignoreCase = true)) return null
        val hex = trimmed.substringAfter(':').trim().lowercase(Locale.US)
        return if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) hex else null
    }

    suspend fun fetchLatestRelease(): Result<AppReleaseInfo?> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "HarvestBill/${BuildConfig.VERSION_NAME}")
                .get()
                .build()
            apiClient.newCall(request).execute().use { response ->
                when (response.code) {
                    in 200..299 -> {
                        val body = response.body ?: return@withContext Result.failure(IOException("响应内容为空"))
                        val bytes = body.byteStream().use { stream ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = stream.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_API_BYTES) throw IOException("版本信息体积异常")
                                out.write(buf, 0, n)
                            }
                            out.toByteArray()
                        }
                        val jsonText = bytes.toString(Charsets.UTF_8)
                        Result.success(parseLatestAndroidRelease(jsonText))
                    }
                    403, 429 -> Result.failure(IOException("GitHub 访问频次受限，请稍后重试或用浏览器打开"))
                    else -> Result.failure(IOException("检查更新失败（HTTP ${response.code}）"))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val msg = when {
                e is IOException -> "网络连接超时或无法访问 GitHub，请检查网络后重试"
                else -> "检查更新失败：${e.message ?: e.javaClass.simpleName}"
            }
            Result.failure(IOException(msg, e))
        }
    }

    fun updateCacheDir(context: Context): File = File(context.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }

    private fun targetApkFile(context: Context, release: AppReleaseInfo): File {
        val safeVer = release.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(updateCacheDir(context), "harvestbill_$safeVer.apk")
    }

    fun findCachedValidApk(context: Context, release: AppReleaseInfo): File? {
        if (release.apkSha256.isNullOrBlank()) return null
        val file = targetApkFile(context, release)
        if (!file.isFile || file.length() <= 0L) return null
        if (release.apkSizeBytes > 0L && file.length() != release.apkSizeBytes) return null
        val expectedSha = release.apkSha256
        if (!expectedSha.isNullOrBlank()) {
            val actual = computeFileSha256(file) ?: return null
            if (!actual.equals(expectedSha, ignoreCase = true)) {
                runCatching { file.delete() }
                return null
            }
        }
        if (!verifyApkPackageMatches(context, file)) {
            runCatching { file.delete() }
            return null
        }
        return file
    }

    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isAllowedDownloadUrl(release.apkDownloadUrl)) {
            return@withContext Result.failure(SecurityException("安装包下载地址不受信任"))
        }
        if (release.apkSha256.isNullOrBlank()) {
            return@withContext Result.failure(SecurityException("GitHub 未提供有效 SHA-256 摘要，无法安全安装"))
        }

        // Reuse already downloaded & verified APK if present
        findCachedValidApk(context, release)?.let { cached ->
            val len = cached.length()
            onProgress(len, len)
            return@withContext Result.success(cached)
        }

        val dir = updateCacheDir(context)
        val finalFile = targetApkFile(context, release)
        val tmpFile = File(dir, "${finalFile.name}.tmp")
        runCatching { tmpFile.delete() }

        try {
            var currentUrl = release.apkDownloadUrl
            var redirectCount = 0
            var completedFile: File? = null
            while (completedFile == null) {
                currentCoroutineContext().ensureActive()
                if (!isAllowedDownloadUrl(currentUrl)) {
                    throw SecurityException("下载跳转地址不受信任")
                }
                val request = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "HarvestBill/${BuildConfig.VERSION_NAME}")
                    .get()
                    .build()
                val call = downloadClient.newCall(request)
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) call.cancel()
                }
                try {
                call.execute().use { response ->
                    if (response.code in listOf(301, 302, 303, 307, 308)) {
                        val location = response.header("Location")?.trim()
                            ?: throw IOException("下载重定向缺少目标地址")
                        val resolved = response.request.url.resolve(location)?.toString()
                            ?: throw IOException("下载重定向地址无效")
                        if (++redirectCount > MAX_REDIRECTS) {
                            throw IOException("下载重定向次数过多")
                        }
                        currentUrl = resolved
                        return@use
                    }
                    if (!response.isSuccessful) {
                        throw IOException("下载安装包失败（HTTP ${response.code}）")
                    }
                    val body = response.body ?: throw IOException("安装包响应为空")
                    val contentLength = body.contentLength()
                    val expectedTotal = when {
                        contentLength > 0L -> contentLength
                        release.apkSizeBytes > 0L -> release.apkSizeBytes
                        else -> -1L
                    }
                    if (expectedTotal > MAX_APK_BYTES) {
                        throw IOException("安装包体积超过安全上限")
                    }

                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L
                    var lastReportMs = 0L
                    onProgress(0L, expectedTotal)

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read < 0) break
                                downloaded += read
                                if (downloaded > MAX_APK_BYTES) {
                                    throw IOException("安装包体积超过安全上限")
                                }
                                digest.update(buf, 0, read)
                                output.write(buf, 0, read)

                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 120L) {
                                    lastReportMs = now
                                    onProgress(downloaded, expectedTotal)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (downloaded <= 0L) {
                        throw IOException("下载文件为空")
                    }
                    if (release.apkSizeBytes > 0L && downloaded != release.apkSizeBytes) {
                        throw IOException("安装包大小校验不一致，请重试下载")
                    }
                    val expectedSha = release.apkSha256
                    if (!expectedSha.isNullOrBlank()) {
                        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                            throw SecurityException("安装包 SHA-256 校验未通过，已自动丢弃")
                        }
                    }
                    if (!verifyApkPackageMatches(context, tmpFile)) {
                        throw SecurityException("安装包校验异常或包名不匹配")
                    }

                    // Remove older cached APKs and move verified APK into place
                    dir.listFiles()?.forEach { old ->
                        if (old != tmpFile && old != finalFile) runCatching { old.delete() }
                    }
                    if (finalFile.exists()) finalFile.delete()
                    if (!tmpFile.renameTo(finalFile)) {
                        tmpFile.copyTo(finalFile, overwrite = true)
                        tmpFile.delete()
                    }
                    onProgress(downloaded, downloaded)
                    completedFile = finalFile
                }
                } finally {
                    cancelHandle?.dispose()
                }
            }
            Result.success(checkNotNull(completedFile))
        } catch (ce: CancellationException) {
            runCatching { tmpFile.delete() }
            throw ce
        } catch (e: Exception) {
            runCatching { tmpFile.delete() }
            currentCoroutineContext().ensureActive()
            val msg = when (e) {
                is SecurityException -> e.message ?: "安装包安全校验失败"
                is IOException -> e.message ?: "下载中断，请检查网络后重试"
                else -> "下载失败：${e.message ?: e.javaClass.simpleName}"
            }
            return@withContext Result.failure(IOException(msg, e))
        }
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallUnknownAppsSettings(context: Context): Boolean {
        return runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchApkInstaller(context: Context, apkFile: File): ApkInstallResult {
        if (!apkFile.isFile || apkFile.length() <= 0L || !verifyApkPackageMatches(context, apkFile)) {
            return ApkInstallResult.FILE_INVALID
        }
        if (!canInstallPackages(context)) {
            return ApkInstallResult.NEEDS_PERMISSION
        }
        return runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ApkInstallResult.LAUNCHED
        }.getOrDefault(ApkInstallResult.FILE_INVALID)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1.0) return String.format(Locale.CHINA, "%.1f MB", mb)
        val kb = bytes / 1024.0
        return String.format(Locale.CHINA, "%.0f KB", kb)
    }

    @Suppress("DEPRECATION")
    private fun verifyApkPackageMatches(context: Context, apkFile: File): Boolean {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        PackageManager.GET_SIGNING_CERTIFICATES
                    } else {
                        PackageManager.GET_SIGNATURES
                    }
                )
            }
            if (info == null || info.packageName != context.packageName) return@runCatching false

            val installedInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                pm.getPackageInfo(
                    context.packageName,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        PackageManager.GET_SIGNING_CERTIFICATES
                    } else {
                        PackageManager.GET_SIGNATURES
                    }
                )
            }
            signingCertificateDigests(installedInfo).intersect(signingCertificateDigests(info)).isNotEmpty()
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun signingCertificateDigests(info: android.content.pm.PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            buildSet {
                info.signingInfo?.apkContentsSigners?.forEach { add(it) }
                info.signingInfo?.signingCertificateHistory?.forEach { add(it) }
            }
        } else {
            info.signatures?.toSet().orEmpty()
        }
        return signatures.mapTo(linkedSetOf()) { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
        }
    }

    private fun computeFileSha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}
