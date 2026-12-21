package com.pocket.autoledger.sync

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object SharedSyncCrypto {

    private const val ENVELOPE_PREFIX = "HBENC1:"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val KEY_BYTES = 32
    const val MAX_DECOMPRESSED_BYTES = 16 * 1024 * 1024 // 16 MB zip-bomb / upload symmetry guard
    const val MAX_ENVELOPE_BYTES = 8 * 1024 * 1024      // 8 MB symmetric upload/download cap

    private val secureRandom = SecureRandom()

    fun generateRoomKey(): String {
        val bytes = ByteArray(KEY_BYTES)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun isValidRoomKey(keyBase64: String): Boolean {
        val decoded = runCatching { Base64.getUrlDecoder().decode(keyBase64.trim()) }.getOrNull()
            ?: return false
        return decoded.size == KEY_BYTES
    }

    fun encryptCompressed(plaintextUtf8: String, roomKeyBase64: String): String {
        val keyBytes = Base64.getUrlDecoder().decode(roomKeyBase64.trim())
        require(keyBytes.size == KEY_BYTES) { "共享账本密钥无效" }

        val plainBytes = plaintextUtf8.toByteArray(Charsets.UTF_8)
        require(plainBytes.size <= MAX_DECOMPRESSED_BYTES) { "账本数据超出单次同步上限（16 MB）" }

        val compressed = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { gz ->
                gz.write(plainBytes)
            }
            bos.toByteArray()
        }

        val iv = ByteArray(IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(compressed)

        val ivB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(iv)
        val ctB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(ciphertext)
        val envelope = "$ENVELOPE_PREFIX$ivB64:$ctB64"
        require(envelope.length <= MAX_ENVELOPE_BYTES) { "加密后的同步包超出 8 MB 上限" }
        return envelope
    }

    fun decryptCompressed(envelope: String, roomKeyBase64: String): String {
        val trimmed = envelope.trim()
        require(trimmed.startsWith(ENVELOPE_PREFIX)) { "同步密文格式不支持" }
        val payload = trimmed.removePrefix(ENVELOPE_PREFIX)
        val parts = payload.split(':', limit = 2)
        require(parts.size == 2) { "同步密文结构损坏" }

        val keyBytes = Base64.getUrlDecoder().decode(roomKeyBase64.trim())
        require(keyBytes.size == KEY_BYTES) { "共享账本密钥无效" }
        val iv = Base64.getUrlDecoder().decode(parts[0])
        require(iv.size == IV_BYTES) { "同步密文 IV 无效" }
        val ciphertext = Base64.getUrlDecoder().decode(parts[1])

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val compressed = cipher.doFinal(ciphertext)

        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
            val buf = ByteArray(8192)
            while (true) {
                val n = gz.read(buf)
                if (n < 0) break
                require(out.size() + n <= MAX_DECOMPRESSED_BYTES) { "同步数据超出大小上限" }
                out.write(buf, 0, n)
            }
        }
        return out.toString("UTF-8")
    }
}

data class SharedBookInvite(
    val bookId: String,
    val bookName: String,
    val transport: String,
    val webdavUrl: String,
    val webdavUsername: String,
    val webdavPassword: String,
    val roomKey: String
)

object SharedInviteCodec {

    private const val PREFIX = "harvestbill-share://v1/"
    private val EXTRACT_REGEX = Regex("""harvestbill-share://v1/([A-Za-z0-9_-]{16,})""")

    fun encode(invite: SharedBookInvite): String {
        val json = JSONObject()
            .put("v", 1)
            .put("id", invite.bookId)
            .put("n", invite.bookName)
            .put("t", invite.transport)
            .put("u", invite.webdavUrl)
            .put("a", invite.webdavUsername)
            .put("p", invite.webdavPassword)
            .put("k", invite.roomKey)
            .toString()
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(Charsets.UTF_8))
        return "$PREFIX$encoded"
    }

    fun formatShareMessage(invite: SharedBookInvite): String {
        val code = encode(invite)
        return "邀请你加入 HarvestBill 共享账本【${invite.bookName}】\n" +
            "复制整段内容，打开 HarvestBill → 顶部账本切换 →「口令加入」即可一起记账：\n" +
            code
    }

    fun decode(rawText: String): SharedBookInvite {
        val match = EXTRACT_REGEX.find(rawText.trim())
            ?: throw IllegalArgumentException("未识别到有效的 HarvestBill 共享账本口令")
        val b64 = match.groupValues[1]
        val jsonStr = runCatching {
            String(Base64.getUrlDecoder().decode(b64), Charsets.UTF_8)
        }.getOrElse {
            throw IllegalArgumentException("共享口令解码失败，请确认复制完整")
        }
        val obj = runCatching { JSONObject(jsonStr) }.getOrElse {
            throw IllegalArgumentException("共享口令格式损坏")
        }
        val version = obj.optInt("v", 0)
        require(version == 1) { "不支持的共享口令版本，请先更新 HarvestBill" }

        val bookId = obj.optString("id", "").trim()
        val bookName = obj.optString("n", "").trim()
        val transport = obj.optString("t", "WEBDAV").trim().uppercase()
        val url = obj.optString("u", "").trim()
        val user = obj.optString("a", "").trim()
        val pass = obj.optString("p", "").trim()
        val key = obj.optString("k", "").trim()

        require(bookId.isNotBlank() && bookId != "personal") { "共享口令缺少有效账本 ID" }
        require(bookName.isNotBlank()) { "共享口令缺少账本名称" }
        require(url.startsWith("https://", ignoreCase = true)) { "仅支持 HTTPS WebDAV 同步地址" }
        require(user.isNotBlank() && pass.isNotBlank()) { "共享口令缺少网盘凭据" }
        require(SharedSyncCrypto.isValidRoomKey(key)) { "共享口令加密密钥无效" }

        return SharedBookInvite(
            bookId = bookId,
            bookName = bookName,
            transport = transport,
            webdavUrl = url,
            webdavUsername = user,
            webdavPassword = pass,
            roomKey = key
        )
    }
}
