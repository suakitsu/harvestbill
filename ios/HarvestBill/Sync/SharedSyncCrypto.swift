import CryptoKit
import Foundation
import zlib

enum SyncCryptoError: LocalizedError {
    case invalidKey
    case invalidEnvelope
    case payloadTooLarge
    case compressionFailed
    case invalidInvite(String)

    var errorDescription: String? {
        switch self {
        case .invalidKey: return "共享账本密钥无效"
        case .invalidEnvelope: return "同步密文格式损坏"
        case .payloadTooLarge: return "同步数据超出大小上限"
        case .compressionFailed: return "同步数据压缩或解压失败"
        case .invalidInvite(let msg): return msg
        }
    }
}

enum Base64URL {
    static func encode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    static func decode(_ string: String) -> Data? {
        var b64 = string
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let rem = b64.count % 4
        if rem > 0 {
            b64 += String(repeating: "=", count: 4 - rem)
        }
        return Data(base64Encoded: b64)
    }
}

/// RFC 1952 GZIP codec using system libz (byte-compatible with Java GZIPOutputStream / GZIPInputStream).
enum GzipCodec {
    static let maxDecompressedBytes = 16 * 1024 * 1024

    static func compress(_ data: Data) throws -> Data {
        if data.isEmpty { return Data() }
        var stream = z_stream()
        let initStatus = deflateInit2_(
            &stream,
            Z_DEFAULT_COMPRESSION,
            Z_DEFLATED,
            MAX_WBITS + 16, // gzip header + trailer
            MAX_MEM_LEVEL,
            Z_DEFAULT_STRATEGY,
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initStatus == Z_OK else { throw SyncCryptoError.compressionFailed }
        defer { deflateEnd(&stream) }

        var output = Data(capacity: max(64, data.count / 2))
        let chunkSize = 16 * 1024
        let status: Int32 = data.withUnsafeBytes { rawIn in
            guard let inPtr = rawIn.bindMemory(to: Bytef.self).baseAddress else {
                return Z_DATA_ERROR
            }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: inPtr)
            stream.avail_in = uInt(data.count)

            var buffer = [UInt8](repeating: 0, count: chunkSize)
            var result: Int32 = Z_OK
            repeat {
                result = buffer.withUnsafeMutableBufferPointer { bufPtr in
                    stream.next_out = bufPtr.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return deflate(&stream, Z_FINISH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(contentsOf: buffer[0..<produced])
                }
            } while result == Z_OK
            return result
        }
        guard status == Z_STREAM_END else { throw SyncCryptoError.compressionFailed }
        return output
    }

    static func decompress(_ data: Data, maxBytes: Int = maxDecompressedBytes) throws -> Data {
        if data.isEmpty { return Data() }
        var stream = z_stream()
        let initStatus = inflateInit2_(
            &stream,
            MAX_WBITS + 32, // auto-detect gzip or zlib
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initStatus == Z_OK else { throw SyncCryptoError.compressionFailed }
        defer { inflateEnd(&stream) }

        var output = Data()
        let chunkSize = 16 * 1024
        var exceeded = false
        let status: Int32 = data.withUnsafeBytes { rawIn in
            guard let inPtr = rawIn.bindMemory(to: Bytef.self).baseAddress else {
                return Z_DATA_ERROR
            }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: inPtr)
            stream.avail_in = uInt(data.count)

            var buffer = [UInt8](repeating: 0, count: chunkSize)
            var result: Int32 = Z_OK
            repeat {
                result = buffer.withUnsafeMutableBufferPointer { bufPtr in
                    stream.next_out = bufPtr.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    if output.count + produced > maxBytes {
                        exceeded = true
                        return Z_BUF_ERROR
                    }
                    output.append(contentsOf: buffer[0..<produced])
                }
            } while result == Z_OK
            return result
        }
        if exceeded { throw SyncCryptoError.payloadTooLarge }
        guard status == Z_STREAM_END else { throw SyncCryptoError.compressionFailed }
        return output
    }
}

/// Byte-compatible with Android SharedSyncCrypto (HBENC1:<iv_b64url>:<ct_plus_tag_b64url>).
enum SharedSyncCrypto {
    static let envelopePrefix = "HBENC1:"
    static let keyByteCount = 32
    static let ivByteCount = 12
    static let maxEnvelopeBytes = 8 * 1024 * 1024
    static let maxDecompressedBytes = GzipCodec.maxDecompressedBytes

    static func generateRoomKey() -> String {
        let key = SymmetricKey(size: .bits256)
        return key.withUnsafeBytes { Base64URL.encode(Data($0)) }
    }

    static func isValidRoomKey(_ keyBase64: String) -> Bool {
        guard let raw = Base64URL.decode(keyBase64) else { return false }
        return raw.count == keyByteCount
    }

    static func encryptCompressed(_ plaintextUtf8: String, roomKeyBase64: String) throws -> String {
        guard let keyData = Base64URL.decode(roomKeyBase64), keyData.count == keyByteCount else {
            throw SyncCryptoError.invalidKey
        }
        let plainData = Data(plaintextUtf8.utf8)
        guard plainData.count <= maxDecompressedBytes else {
            throw SyncCryptoError.payloadTooLarge
        }
        let compressed = try GzipCodec.compress(plainData)
        let key = SymmetricKey(data: keyData)
        let nonce = AES.GCM.Nonce()
        let sealed = try AES.GCM.seal(compressed, using: key, nonce: nonce)
        var combined = Data(sealed.ciphertext)
        combined.append(sealed.tag)
        let ivB64 = Base64URL.encode(Data(nonce))
        let ctB64 = Base64URL.encode(combined)
        let envelope = "\(envelopePrefix)\(ivB64):\(ctB64)"
        guard envelope.utf8.count <= maxEnvelopeBytes else {
            throw SyncCryptoError.payloadTooLarge
        }
        return envelope
    }

    static func decryptCompressed(_ envelope: String, roomKeyBase64: String) throws -> String {
        let trimmed = envelope.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.hasPrefix(envelopePrefix) else {
            throw SyncCryptoError.invalidEnvelope
        }
        let body = trimmed.dropFirst(envelopePrefix.count)
        let parts = body.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false)
        guard parts.count == 2 else {
            throw SyncCryptoError.invalidEnvelope
        }
        guard let keyData = Base64URL.decode(roomKeyBase64), keyData.count == keyByteCount else {
            throw SyncCryptoError.invalidKey
        }
        guard let ivData = Base64URL.decode(String(parts[0])), ivData.count == ivByteCount else {
            throw SyncCryptoError.invalidEnvelope
        }
        guard let combined = Base64URL.decode(String(parts[1])), combined.count >= 16 else {
            throw SyncCryptoError.invalidEnvelope
        }
        let ctLength = combined.count - 16
        let ciphertext = combined.prefix(ctLength)
        let tag = combined.suffix(16)
        let key = SymmetricKey(data: keyData)
        let nonce = try AES.GCM.Nonce(data: ivData)
        let sealedBox = try AES.GCM.SealedBox(nonce: nonce, ciphertext: ciphertext, tag: tag)
        let compressed = try AES.GCM.open(sealedBox, using: key)
        let plainData = try GzipCodec.decompress(compressed, maxBytes: maxDecompressedBytes)
        guard let text = String(data: plainData, encoding: .utf8) else {
            throw SyncCryptoError.invalidEnvelope
        }
        return text
    }
}

struct SharedBookInvite: Equatable {
    let bookId: String
    let bookName: String
    let transport: String
    let webdavUrl: String
    let webdavUsername: String
    let webdavPassword: String
    let roomKey: String
}

/// Byte-compatible with Android SharedInviteCodec (`harvestbill-share://v1/<base64url>`).
enum SharedInviteCodec {
    private static let prefix = "harvestbill-share://v1/"
    private static let extractRegex = try! NSRegularExpression(
        pattern: #"harvestbill-share://v1/([A-Za-z0-9_-]{16,})"#,
        options: []
    )

    static func encode(_ invite: SharedBookInvite) throws -> String {
        let dict: [String: Any] = [
            "v": 1,
            "id": invite.bookId,
            "n": invite.bookName,
            "t": invite.transport,
            "u": invite.webdavUrl,
            "a": invite.webdavUsername,
            "p": invite.webdavPassword,
            "k": invite.roomKey
        ]
        let data = try JSONSerialization.data(withJSONObject: dict, options: [])
        return "\(prefix)\(Base64URL.encode(data))"
    }

    static func formatShareMessage(_ invite: SharedBookInvite) throws -> String {
        let code = try encode(invite)
        return "邀请你加入 HarvestBill 共享账本【\(invite.bookName)】\n" +
            "复制整段内容，打开 HarvestBill -> 顶部账本切换 ->「口令加入」即可一起记账：\n" +
            code
    }

    static func decode(_ rawText: String) throws -> SharedBookInvite {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        let range = NSRange(trimmed.startIndex..<trimmed.endIndex, in: trimmed)
        guard let match = extractRegex.firstMatch(in: trimmed, options: [], range: range),
              let b64Range = Range(match.range(at: 1), in: trimmed) else {
            throw SyncCryptoError.invalidInvite("未识别到有效的 HarvestBill 共享账本口令")
        }
        guard let jsonData = Base64URL.decode(String(trimmed[b64Range])),
              let obj = (try? JSONSerialization.jsonObject(with: jsonData)) as? [String: Any] else {
            throw SyncCryptoError.invalidInvite("共享口令解码失败，请确认复制完整")
        }
        let version = (obj["v"] as? NSNumber)?.intValue ?? 0
        guard version == 1 else {
            throw SyncCryptoError.invalidInvite("不支持的共享口令版本，请先更新 HarvestBill")
        }
        let bookId = (obj["id"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let bookName = (obj["n"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let transport = (obj["t"] as? String ?? "WEBDAV").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let url = (obj["u"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let user = (obj["a"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let pass = (obj["p"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let key = (obj["k"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)

        guard !bookId.isEmpty && bookId != LedgerBook.personalBookId else {
            throw SyncCryptoError.invalidInvite("共享口令缺少有效账本 ID")
        }
        guard !bookName.isEmpty else {
            throw SyncCryptoError.invalidInvite("共享口令缺少账本名称")
        }
        guard url.lowercased().hasPrefix("https://") else {
            throw SyncCryptoError.invalidInvite("仅支持 HTTPS WebDAV 同步地址")
        }
        guard !user.isEmpty && !pass.isEmpty else {
            throw SyncCryptoError.invalidInvite("共享口令缺少网盘凭据")
        }
        guard SharedSyncCrypto.isValidRoomKey(key) else {
            throw SyncCryptoError.invalidInvite("共享口令加密密钥无效")
        }

        return SharedBookInvite(
            bookId: bookId,
            bookName: bookName,
            transport: transport,
            webdavUrl: url,
            webdavUsername: user,
            webdavPassword: pass,
            roomKey: key
        )
    }
}
