import Foundation
import SwiftData

struct SharedSyncResult {
    let bookId: String
    let bookName: String
    let peerFilesRead: Int
    let peerFilesFailed: Int
    let insertedCount: Int
    let updatedCount: Int
    let deletedCount: Int
    let uploadedCount: Int

    func summaryText() -> String {
        var changes: [String] = []
        if insertedCount > 0 { changes.append("新增 \(insertedCount) 笔") }
        if updatedCount > 0 { changes.append("更新 \(updatedCount) 笔") }
        if deletedCount > 0 { changes.append("删除 \(deletedCount) 笔") }
        var text = changes.isEmpty
            ? "已同步最新（共 \(uploadedCount) 笔）"
            : "同步完成：\(changes.joined(separator: "，"))"
        if peerFilesFailed > 0 {
            text += "（跳过 \(peerFilesFailed) 份损坏分片）"
        }
        return text
    }
}

@MainActor
final class SharedLedgerSyncManager {
    private let transport: WebDavSyncTransport
    private var isSyncingBooks = Set<String>()

    init(transport: WebDavSyncTransport = WebDavSyncTransport()) {
        self.transport = transport
    }

    func createSharedBook(
        name: String,
        nickname: String,
        webdavUrl: String,
        username: String,
        password: String,
        context: ModelContext
    ) async throws -> LedgerBook {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanName.isEmpty else {
            throw WebDavHttpError(statusCode: 0, message: "请输入共享账本名称")
        }
        let cleanNick = nickname.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedNick = cleanNick.isEmpty ? "我" : cleanNick
        let normalizedUrl = try WebDavSyncTransport.normalizeBaseUrl(webdavUrl)
        let config = WebDavConfig(baseUrl: normalizedUrl, username: username, password: password)
        let bookId = "bk_" + UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(16).lowercased()

        try await transport.ensureBookDirectory(config, bookId: bookId)

        let roomKey = SharedSyncCrypto.generateRoomKey()
        try KeychainStore.set(password, for: KeychainStore.webDavPasswordKey(bookId: bookId))
        try KeychainStore.set(roomKey, for: KeychainStore.roomKeyKey(bookId: bookId))

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let book = LedgerBook(
            bookId: bookId,
            name: cleanName,
            isShared: true,
            memberNickname: resolvedNick,
            syncTransport: LedgerBook.transportWebDav,
            webdavUrl: normalizedUrl,
            webdavUsername: username.trimmingCharacters(in: .whitespacesAndNewlines),
            lastSyncAtMs: nowMs,
            lastSyncStatus: "已创建并连接网盘",
            createdAtMs: nowMs,
            updatedAtMs: nowMs
        )
        context.insert(book)
        try context.save()
        return book
    }

    func joinSharedBookByInvite(
        rawInvite: String,
        nickname: String,
        context: ModelContext
    ) async throws -> (LedgerBook, SharedSyncResult) {
        let invite = try SharedInviteCodec.decode(rawInvite)
        let normalizedUrl = try WebDavSyncTransport.normalizeBaseUrl(invite.webdavUrl)
        let cleanNick = nickname.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedNick = cleanNick.isEmpty ? "成员" : cleanNick

        let targetBookId = invite.bookId
        let desc = FetchDescriptor<LedgerBook>(predicate: #Predicate { $0.bookId == targetBookId })
        if let existing = try context.fetch(desc).first {
            let sameEndpoint = existing.isShared &&
                WebDavSyncTransport.isSameOrigin(existing.webdavUrl, normalizedUrl) &&
                existing.webdavUsername.caseInsensitiveCompare(invite.webdavUsername) == .orderedSame
            let sameKey = (try? KeychainStore.get(KeychainStore.roomKeyKey(bookId: invite.bookId))) == invite.roomKey
            guard sameEndpoint && sameKey else {
                throw WebDavHttpError(statusCode: 0, message: "本地已存在同 ID 的共享账本且配置不同，为防覆盖已拒绝导入")
            }
            let result = try await syncBook(existing, context: context)
            return (existing, result)
        }

        let config = WebDavConfig(baseUrl: normalizedUrl, username: invite.webdavUsername, password: invite.webdavPassword)
        try await transport.ensureBookDirectory(config, bookId: invite.bookId)

        try KeychainStore.set(invite.webdavPassword, for: KeychainStore.webDavPasswordKey(bookId: invite.bookId))
        try KeychainStore.set(invite.roomKey, for: KeychainStore.roomKeyKey(bookId: invite.bookId))

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let book = LedgerBook(
            bookId: invite.bookId,
            name: invite.bookName,
            isShared: true,
            memberNickname: resolvedNick,
            syncTransport: LedgerBook.transportWebDav,
            webdavUrl: normalizedUrl,
            webdavUsername: invite.webdavUsername,
            lastSyncAtMs: 0,
            lastSyncStatus: "正在首次同步…",
            createdAtMs: nowMs,
            updatedAtMs: nowMs
        )
        context.insert(book)
        try context.save()
        let res = try await syncBook(book, context: context)
        return (book, res)
    }

    func updateBookProfile(
        book: LedgerBook,
        newName: String,
        newNickname: String,
        newUrl: String,
        newUsername: String,
        newPassword: String,
        context: ModelContext
    ) async throws {
        let normalizedUrl = try WebDavSyncTransport.normalizeBaseUrl(newUrl.isEmpty ? book.webdavUrl : newUrl)
        let resolvedUser = newUsername.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? book.webdavUsername
            : newUsername.trimmingCharacters(in: .whitespacesAndNewlines)
        let originChanged = !WebDavSyncTransport.isSameOrigin(book.webdavUrl, normalizedUrl)
        let userChanged = book.webdavUsername.caseInsensitiveCompare(resolvedUser) != .orderedSame
        let cleanPass = newPassword.trimmingCharacters(in: .whitespacesAndNewlines)
        if (originChanged || userChanged) && cleanPass.isEmpty {
            throw WebDavHttpError(statusCode: 0, message: "更换 WebDAV 地址或账号时必须重新填写应用密码")
        }
        if originChanged || userChanged || !cleanPass.isEmpty {
            let testPass = cleanPass.isEmpty ? ((try? KeychainStore.get(KeychainStore.webDavPasswordKey(bookId: book.bookId))) ?? "") : cleanPass
            try await transport.ensureBookDirectory(WebDavConfig(baseUrl: normalizedUrl, username: resolvedUser, password: testPass), bookId: book.bookId)
        }
        book.name = newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? book.name : newName.trimmingCharacters(in: .whitespacesAndNewlines)
        book.memberNickname = newNickname.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? book.memberNickname : newNickname.trimmingCharacters(in: .whitespacesAndNewlines)
        book.webdavUrl = normalizedUrl
        book.webdavUsername = resolvedUser
        if !cleanPass.isEmpty {
            try KeychainStore.set(cleanPass, for: KeychainStore.webDavPasswordKey(bookId: book.bookId))
        }
        book.updatedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        try context.save()
    }

    func buildInviteMessage(for book: LedgerBook) throws -> String {
        guard book.isShared,
              let password = try? KeychainStore.get(KeychainStore.webDavPasswordKey(bookId: book.bookId)),
              let roomKey = try? KeychainStore.get(KeychainStore.roomKeyKey(bookId: book.bookId)),
              SharedSyncCrypto.isValidRoomKey(roomKey) else {
            throw WebDavHttpError(statusCode: 0, message: "本机凭据不可用，请重新编辑该共享账本")
        }
        let invite = SharedBookInvite(
            bookId: book.bookId,
            bookName: book.name,
            transport: book.syncTransport,
            webdavUrl: book.webdavUrl,
            webdavUsername: book.webdavUsername,
            webdavPassword: password,
            roomKey: roomKey
        )
        return try SharedInviteCodec.formatShareMessage(invite)
    }

    func syncBook(_ book: LedgerBook, context: ModelContext) async throws -> SharedSyncResult {
        guard book.isShared else {
            throw WebDavHttpError(statusCode: 0, message: "当前为个人账本，无需云端同步")
        }
        guard !isSyncingBooks.contains(book.bookId) else {
            throw WebDavHttpError(statusCode: 0, message: "正在同步中，请稍候")
        }
        guard let password = try? KeychainStore.get(KeychainStore.webDavPasswordKey(bookId: book.bookId)),
              let roomKey = try? KeychainStore.get(KeychainStore.roomKeyKey(bookId: book.bookId)),
              SharedSyncCrypto.isValidRoomKey(roomKey) else {
            throw WebDavHttpError(statusCode: 0, message: "无法读取本机同步密钥，请重新编辑配置")
        }

        isSyncingBooks.insert(book.bookId)
        defer { isSyncingBooks.remove(book.bookId) }

        let deviceId = KeychainStore.getOrCreateDeviceId()
        let myFileName = "device_\(deviceId).hbenc"
        let config = WebDavConfig(baseUrl: book.webdavUrl, username: book.webdavUsername, password: password)

        do {
            // 1. Pull and decrypt ALL remote device shards (including own shard to protect against local restore)
            let remoteFiles = try await transport.listPeerFiles(config, bookId: book.bookId)
            var peerFilesRead = 0
            var peerFilesFailed = 0
            var ownRemoteFailed = false
            var incomingRecords: [SyncTransactionRecord] = []

            for fileName in remoteFiles {
                guard let envelope = try await transport.downloadFile(config, bookId: book.bookId, fileName: fileName) else {
                    continue
                }
                do {
                    let decrypted = try SharedSyncCrypto.decryptCompressed(envelope, roomKeyBase64: roomKey)
                    let snap = try SharedBookMergeEngine.parseSnapshot(decrypted, expectedBookId: book.bookId)
                    incomingRecords.append(contentsOf: snap.records)
                    if fileName != myFileName { peerFilesRead += 1 }
                } catch {
                    peerFilesFailed += 1
                    if fileName == myFileName { ownRemoteFailed = true }
                }
            }

            if ownRemoteFailed {
                throw WebDavHttpError(statusCode: 0, message: "本机远端快照解密失败，已中止覆盖上传以保护云端数据")
            }
            if !remoteFiles.isEmpty && peerFilesRead == 0 && peerFilesFailed > 0 && incomingRecords.isEmpty {
                throw WebDavHttpError(statusCode: 0, message: "远端分片均无法解密，请核对共享口令是否一致")
            }

            // 2. Deduplicate incoming records with strict total-order LWW comparator
            var bestByUuid: [String: SyncTransactionRecord] = [:]
            for rec in incomingRecords {
                if let prev = bestByUuid[rec.syncUuid] {
                    if SharedBookMergeEngine.compareSyncRecords(rec, prev) > 0 {
                        bestByUuid[rec.syncUuid] = rec
                    }
                } else {
                    bestByUuid[rec.syncUuid] = rec
                }
            }

            // 3. Merge into SwiftData
            let bookId = book.bookId
            let localDesc = FetchDescriptor<BillTransaction>(predicate: #Predicate { $0.bookId == bookId })
            let existingRows = try context.fetch(localDesc)
            // A legacy database can contain duplicate or blank sync UUIDs. The
            // uniqueKeys initializer traps on duplicates and would crash sync.
            var localByUuid = Dictionary(
                existingRows.map { ($0.syncUuid, $0) },
                uniquingKeysWith: { old, new in
                    max(old.updatedAtMs, old.deletedAtMs) >= max(new.updatedAtMs, new.deletedAtMs)
                        ? old : new
                }
            )

            var inserted = 0
            var updated = 0
            var deleted = 0

            for rec in bestByUuid.values {
                if let existing = localByUuid[rec.syncUuid] {
                    if SharedBookMergeEngine.shouldIncomingWin(local: existing, incoming: rec) {
                        let wasActive = existing.deletedAtMs == 0
                        existing.amountCents = rec.amountCents
                        existing.type = rec.type
                        existing.categoryName = rec.categoryName
                        existing.merchant = rec.merchant.isEmpty ? rec.categoryName : rec.merchant
                        existing.paymentChannel = rec.paymentChannel
                        existing.paymentMethod = rec.paymentMethod
                        existing.note = rec.note
                        existing.timestampMs = rec.timestamp
                        existing.captureSource = rec.captureSource
                        existing.isPinned = rec.isPinned
                        if !rec.memberName.isEmpty { existing.memberName = rec.memberName }
                        existing.originDeviceId = rec.originDeviceId
                        existing.updatedAtMs = max(rec.updatedAt, rec.deletedAt)
                        existing.deletedAtMs = rec.deletedAt
                        if wasActive && rec.deletedAt > 0 { deleted += 1 }
                        else if rec.deletedAt == 0 { updated += 1 }
                    }
                } else {
                    let row = BillTransaction(
                        syncUuid: rec.syncUuid,
                        bookId: book.bookId,
                        amountCents: rec.amountCents,
                        type: rec.type,
                        categoryName: rec.categoryName,
                        merchant: rec.merchant.isEmpty ? rec.categoryName : rec.merchant,
                        paymentChannel: rec.paymentChannel,
                        paymentMethod: rec.paymentMethod,
                        note: rec.note,
                        timestampMs: rec.timestamp,
                        captureSource: rec.captureSource,
                        isPinned: rec.isPinned,
                        memberName: rec.memberName,
                        originDeviceId: rec.originDeviceId,
                        updatedAtMs: max(rec.updatedAt, rec.deletedAt),
                        deletedAtMs: rec.deletedAt
                    )
                    context.insert(row)
                    localByUuid[row.syncUuid] = row
                    if rec.deletedAt == 0 { inserted += 1 }
                }
            }
            try context.save()

            // 4. Export merged local snapshot and upload encrypted envelope (retry once on 404/409)
            let mergedRows = try context.fetch(localDesc)
            let syncRecords = mergedRows.compactMap { SharedBookMergeEngine.toSyncRecord($0) }
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let json = try SharedBookMergeEngine.serializeSnapshot(
                bookId: book.bookId,
                deviceId: deviceId,
                exportedAt: nowMs,
                records: syncRecords
            )
            let envelope = try SharedSyncCrypto.encryptCompressed(json, roomKeyBase64: roomKey)
            do {
                try await transport.uploadFile(config, bookId: book.bookId, fileName: myFileName, content: envelope)
            } catch let err as WebDavHttpError where err.statusCode == 404 || err.statusCode == 409 {
                try await transport.ensureBookDirectory(config, bookId: book.bookId)
                try await transport.uploadFile(config, bookId: book.bookId, fileName: myFileName, content: envelope)
            }

            let res = SharedSyncResult(
                bookId: book.bookId,
                bookName: book.name,
                peerFilesRead: peerFilesRead,
                peerFilesFailed: peerFilesFailed,
                insertedCount: inserted,
                updatedCount: updated,
                deletedCount: deleted,
                uploadedCount: syncRecords.filter { $0.deletedAt == 0 }.count
            )
            book.lastSyncAtMs = nowMs
            book.lastSyncStatus = res.summaryText()
            try context.save()
            return res
        } catch {
            book.lastSyncStatus = "同步失败：\(error.localizedDescription.prefix(60))"
            try? context.save()
            throw error
        }
    }
}
