package com.pocket.autoledger.sync

import com.pocket.autoledger.data.db.LedgerBookEntity
import com.pocket.autoledger.data.prefs.LocalKeystoreCipher
import com.pocket.autoledger.data.prefs.SettingsStore
import com.pocket.autoledger.data.repository.LedgerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class SharedSyncResult(
    val bookId: String,
    val bookName: String,
    val peerFilesRead: Int,
    val peerFilesFailed: Int = 0,
    val insertedCount: Int,
    val updatedCount: Int,
    val deletedCount: Int,
    val uploadedCount: Int
) {
    fun summaryText(): String = buildString {
        val changes = mutableListOf<String>()
        if (insertedCount > 0) changes += "新增 $insertedCount 笔"
        if (updatedCount > 0) changes += "更新 $updatedCount 笔"
        if (deletedCount > 0) changes += "删除 $deletedCount 笔"
        if (changes.isEmpty()) {
            append("已同步最新（共 $uploadedCount 笔）")
        } else {
            append("同步完成：${changes.joinToString("，")}")
        }
        if (peerFilesFailed > 0) {
            append("（跳过 $peerFilesFailed 份损坏分片）")
        }
    }
}

class SharedLedgerSyncManager(
    private val repository: LedgerRepository,
    private val settingsStore: SettingsStore,
    private val transport: SharedSyncTransport = WebDavSyncTransport()
) {
    private val syncMutex = Mutex()

    private fun encryptSecret(plain: String): String {
        val clean = plain.trim()
        if (clean.isEmpty()) return ""
        return LocalKeystoreCipher.encrypt(clean)
    }

    private fun decryptSecret(encrypted: String): String {
        val clean = encrypted.trim()
        if (clean.isEmpty()) return ""
        return LocalKeystoreCipher.decrypt(clean)
    }

    suspend fun testWebDavConnection(url: String, username: String, password: String): Result<String> =
        transport.testConnection(WebDavConfig(url, username, password))

    suspend fun createSharedWebDavBook(
        bookName: String,
        memberNickname: String,
        webdavUrl: String,
        webdavUsername: String,
        webdavPassword: String
    ): LedgerBookEntity {
        val cleanName = bookName.trim()
        require(cleanName.isNotEmpty()) { "请输入共享账本名称" }
        val cleanNick = memberNickname.trim().ifBlank { "我" }
        val normalizedUrl = WebDavSyncTransport.normalizeBaseUrl(webdavUrl)
        val config = WebDavConfig(normalizedUrl, webdavUsername.trim(), webdavPassword.trim())

        val bookId = "bk_" + UUID.randomUUID().toString().replace("-", "").take(16)
        // Verify connectivity & create shared directory immediately before persisting
        transport.ensureBookDirectory(config, bookId)

        val roomKey = SharedSyncCrypto.generateRoomKey()
        val now = System.currentTimeMillis()
        val entity = LedgerBookEntity(
            bookId = bookId,
            name = cleanName,
            isShared = true,
            memberNickname = cleanNick,
            syncTransport = LedgerBookEntity.TRANSPORT_WEBDAV,
            webdavUrl = normalizedUrl,
            webdavUsername = config.username,
            encryptedPassword = encryptSecret(config.password),
            encryptedRoomKey = encryptSecret(roomKey),
            lastSyncAt = now,
            lastSyncStatus = "已创建并连接网盘",
            createdAt = now,
            updatedAt = now
        )
        repository.upsertLedgerBook(entity)
        return entity
    }

    suspend fun joinSharedBookByInvite(
        rawInviteText: String,
        memberNickname: String
    ): Pair<LedgerBookEntity, SharedSyncResult> {
        val invite = SharedInviteCodec.decode(rawInviteText)
        val cleanNick = memberNickname.trim().ifBlank { "成员" }
        val normalizedUrl = WebDavSyncTransport.normalizeBaseUrl(invite.webdavUrl)
        val config = WebDavConfig(normalizedUrl, invite.webdavUsername, invite.webdavPassword)
        transport.ensureBookDirectory(config, invite.bookId)

        val existing = repository.getLedgerBook(invite.bookId)
        if (existing != null) {
            val sameEndpoint = existing.isShared &&
                WebDavSyncTransport.isSameOrigin(existing.webdavUrl, normalizedUrl) &&
                existing.webdavUsername.equals(invite.webdavUsername, ignoreCase = true)
            val sameKey = runCatching { decryptSecret(existing.encryptedRoomKey) == invite.roomKey }.getOrDefault(false)
            require(sameEndpoint && sameKey) {
                "本地已存在同 ID 的共享账本且配置不同，为防数据覆盖已拒绝导入"
            }
        }
        val now = System.currentTimeMillis()
        val entity = LedgerBookEntity(
            bookId = invite.bookId,
            name = invite.bookName,
            isShared = true,
            memberNickname = cleanNick,
            syncTransport = LedgerBookEntity.TRANSPORT_WEBDAV,
            webdavUrl = normalizedUrl,
            webdavUsername = invite.webdavUsername,
            encryptedPassword = encryptSecret(invite.webdavPassword),
            encryptedRoomKey = encryptSecret(invite.roomKey),
            lastSyncAt = existing?.lastSyncAt ?: 0L,
            lastSyncStatus = "正在首次同步…",
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        repository.upsertLedgerBook(entity)
        val syncResult = syncSharedBook(entity.bookId)
        val updated = repository.getLedgerBook(entity.bookId) ?: entity
        return updated to syncResult
    }

    suspend fun updateSharedBookProfile(
        bookId: String,
        newName: String,
        newNickname: String,
        newWebdavUrl: String?,
        newUsername: String?,
        newPassword: String?
    ): LedgerBookEntity {
        val old = repository.getLedgerBook(bookId)
            ?: throw IllegalArgumentException("共享账本不存在")
        require(old.isShared) { "个人账本无需配置同步参数" }
        val cleanName = newName.trim().ifBlank { old.name }
        val cleanNick = newNickname.trim().ifBlank { old.memberNickname.ifBlank { "我" } }
        val resolvedUrl = newWebdavUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { WebDavSyncTransport.normalizeBaseUrl(it) }
            ?: old.webdavUrl
        val resolvedUser = newUsername?.trim()?.takeIf { it.isNotEmpty() } ?: old.webdavUsername
        val originChanged = !WebDavSyncTransport.isSameOrigin(old.webdavUrl, resolvedUrl)
        val userChanged = !old.webdavUsername.equals(resolvedUser, ignoreCase = true)
        if ((originChanged || userChanged) && newPassword.isNullOrBlank()) {
            throw IllegalArgumentException("更换 WebDAV 服务器地址或账号时，必须重新填写新应用密码")
        }
        val resolvedEncPass = if (!newPassword.isNullOrBlank()) {
            encryptSecret(newPassword)
        } else {
            old.encryptedPassword
        }
        // Verify new credentials before overwriting persisted config if server/user/password changed
        if (originChanged || userChanged || !newPassword.isNullOrBlank()) {
            val testPass = newPassword?.trim() ?: decryptSecret(old.encryptedPassword)
            transport.ensureBookDirectory(WebDavConfig(resolvedUrl, resolvedUser, testPass), bookId)
        }
        val updated = old.copy(
            name = cleanName,
            memberNickname = cleanNick,
            webdavUrl = resolvedUrl,
            webdavUsername = resolvedUser,
            encryptedPassword = resolvedEncPass,
            updatedAt = System.currentTimeMillis()
        )
        repository.upsertLedgerBook(updated)
        return updated
    }

    suspend fun buildInviteMessage(bookId: String): String {
        val book = repository.getLedgerBook(bookId)
            ?: throw IllegalArgumentException("共享账本不存在")
        require(book.isShared && book.syncTransport == LedgerBookEntity.TRANSPORT_WEBDAV) {
            "仅共享账本支持生成邀请口令"
        }
        val password = decryptSecret(book.encryptedPassword)
        val roomKey = decryptSecret(book.encryptedRoomKey)
        require(password.isNotBlank() && SharedSyncCrypto.isValidRoomKey(roomKey)) {
            "本机凭据不可用，请重新填写网盘应用密码"
        }
        val invite = SharedBookInvite(
            bookId = book.bookId,
            bookName = book.name,
            transport = book.syncTransport,
            webdavUrl = book.webdavUrl,
            webdavUsername = book.webdavUsername,
            webdavPassword = password,
            roomKey = roomKey
        )
        return SharedInviteCodec.formatShareMessage(invite)
    }

    suspend fun syncSharedBook(bookId: String): SharedSyncResult = syncMutex.withLock {
        val book = repository.getLedgerBook(bookId)
            ?: throw IllegalArgumentException("共享账本不存在")
        require(book.isShared && book.syncTransport == LedgerBookEntity.TRANSPORT_WEBDAV) {
            "当前账本未开启 WebDAV 共享同步"
        }
        val deviceId = settingsStore.getOrCreateDeviceId()
        val myFileName = "device_${deviceId}.hbenc"
        val password = runCatching { decryptSecret(book.encryptedPassword) }.getOrDefault("")
        val roomKey = runCatching { decryptSecret(book.encryptedRoomKey) }.getOrDefault("")
        require(password.isNotBlank() && SharedSyncCrypto.isValidRoomKey(roomKey)) {
            "无法解密本机同步密钥，请重新编辑该共享账本配置"
        }
        val config = WebDavConfig(book.webdavUrl, book.webdavUsername, password)

        try {
            // 1. Backfill any legacy local bills lacking syncUuid (skip redundant MKCOL round-trips on normal syncs!)
            repository.ensureBookSyncUuids(book.bookId, deviceId, book.memberNickname)

            // 2. Pull and merge ALL remote device snapshots INCLUDING our own remote snapshot
            //    (prevents overwriting newer cloud data after local restore / reinstall with same deviceId!)
            val remoteFiles = transport.listPeerFiles(config, book.bookId)
            var peerFilesRead = 0
            var peerFilesFailed = 0
            var ownRemoteFailed = false
            // Shards usually contain the same history. Retain only one winner per
            // UUID as each file arrives, before downloading the next snapshot.
            val incomingRecords = LinkedHashMap<String, SyncTransactionRecord>()
            for (fileName in remoteFiles) {
                val envelope = transport.downloadFile(config, book.bookId, fileName) ?: continue
                val parsed = runCatching {
                    val decrypted = SharedSyncCrypto.decryptCompressed(envelope, roomKey)
                    SharedBookMergeEngine.parseSnapshot(decrypted, book.bookId)
                }
                parsed.onSuccess { snapshot ->
                    SharedBookMergeEngine.mergeShard(incomingRecords, snapshot.records)
                    if (fileName != myFileName) peerFilesRead++
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    peerFilesFailed++
                    if (fileName == myFileName) ownRemoteFailed = true
                }
            }

            if (ownRemoteFailed) {
                throw IllegalStateException("本机远端快照解密失败，已中止覆盖上传以保护云端数据")
            }
            if (remoteFiles.isNotEmpty() && peerFilesRead == 0 && peerFilesFailed > 0 && incomingRecords.isEmpty()) {
                throw IllegalStateException("远端分片均无法解密，请核对共享密钥或邀请口令是否一致")
            }

            val mergeStats = if (incomingRecords.isNotEmpty()) {
                repository.mergeIncomingSyncRecords(book.bookId, incomingRecords)
            } else {
                LedgerRepository.SyncMergeStats(0, 0, 0)
            }

            // 3. Export merged local snapshot for this device and upload encrypted envelope.
            //    If the remote directory was removed externally (404/409), recreate it once and retry PUT.
            val nowMs = System.currentTimeMillis()
            val allLocal = repository.getAllTransactionsForBookIncludingDeleted(book.bookId)
            val syncRecords = allLocal.mapNotNull { SharedBookMergeEngine.toSyncRecord(it) }
            val snapshotJson = SharedBookMergeEngine.serializeSnapshot(
                bookId = book.bookId,
                deviceId = deviceId,
                exportedAt = nowMs,
                records = syncRecords
            )
            val encryptedEnvelope = SharedSyncCrypto.encryptCompressed(snapshotJson, roomKey)
            try {
                transport.uploadFile(config, book.bookId, myFileName, encryptedEnvelope)
            } catch (e: WebDavSyncTransport.WebDavHttpException) {
                if (e.statusCode == 404 || e.statusCode == 409) {
                    transport.ensureBookDirectory(config, book.bookId)
                    transport.uploadFile(config, book.bookId, myFileName, encryptedEnvelope)
                } else {
                    throw e
                }
            }

            val result = SharedSyncResult(
                bookId = book.bookId,
                bookName = book.name,
                peerFilesRead = peerFilesRead,
                peerFilesFailed = peerFilesFailed,
                insertedCount = mergeStats.inserted,
                updatedCount = mergeStats.updated,
                deletedCount = mergeStats.deleted,
                uploadedCount = syncRecords.count { it.deletedAt == 0L }
            )
            repository.updateLedgerBookSyncStatus(book.bookId, nowMs, result.summaryText())
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val errMsg = e.message?.take(80) ?: e.javaClass.simpleName
            runCatching {
                repository.updateLedgerBookSyncStatus(
                    book.bookId,
                    book.lastSyncAt,
                    "同步失败：$errMsg"
                )
            }
            throw e
        }
    }
}
