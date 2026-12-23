import Foundation
import Security

enum KeychainStoreError: LocalizedError {
    case status(OSStatus)
    case invalidData

    var errorDescription: String? {
        switch self {
        case .status(let code): return "钥匙串操作失败（\(code)）"
        case .invalidData: return "钥匙串数据格式错误"
        }
    }
}

enum KeychainStore {
    private static let service = "com.pocket.autoledger.ios.secrets.v1"

    static func set(_ value: String, for key: String) throws {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            try delete(key)
            return
        }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key
        ]
        let changes: [String: Any] = [
            kSecValueData as String: Data(trimmed.utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]
        let updateStatus = SecItemUpdate(query as CFDictionary, changes as CFDictionary)
        if updateStatus == errSecSuccess { return }
        guard updateStatus == errSecItemNotFound else {
            throw KeychainStoreError.status(updateStatus)
        }
        let attrs = query.merging(changes) { _, new in new }
        let addStatus = SecItemAdd(attrs as CFDictionary, nil)
        guard addStatus == errSecSuccess else {
            throw KeychainStoreError.status(addStatus)
        }
    }

    static func get(_ key: String) throws -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else {
            throw KeychainStoreError.status(status)
        }
        guard let data = item as? Data, let value = String(data: data, encoding: .utf8) else {
            throw KeychainStoreError.invalidData
        }
        return value
    }

    static func delete(_ key: String) throws {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key
        ]
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw KeychainStoreError.status(status)
        }
    }

    static func webDavPasswordKey(bookId: String) -> String { "webdav_pw_\(bookId)" }
    static func roomKeyKey(bookId: String) -> String { "room_key_\(bookId)" }

    static func getOrCreateDeviceId() -> String {
        let key = "sync_device_id_v1"
        if let existing = try? get(key), !existing.isEmpty {
            return existing
        }
        let udKey = "sync_device_id_fallback_v1"
        if let cached = UserDefaults.standard.string(forKey: udKey), !cached.isEmpty {
            try? set(cached, for: key)
            return cached
        }
        let hex = UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(12).lowercased()
        let deviceId = "ios_\(hex)"
        UserDefaults.standard.set(deviceId, forKey: udKey)
        try? set(deviceId, for: key)
        return deviceId
    }
}
