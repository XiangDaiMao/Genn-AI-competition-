import Foundation
import Security

protocol ConnectionCredentials {
    func read(for id: UUID) throws -> String
    func save(_ key: String, for id: UUID) throws
}

struct CredentialStore: ConnectionCredentials {
    private let service = "com.luma.local.cloud"

    func read(for id: UUID) throws -> String {
        var query = item(for: id)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return "" }
        try check(status)
        guard let data = result as? Data, let key = String(data: data, encoding: .utf8) else {
            throw KeychainError()
        }
        return key
    }

    func save(_ key: String, for id: UUID) throws {
        let query = item(for: id)
        if key.isEmpty {
            let status = SecItemDelete(query as CFDictionary)
            if status != errSecItemNotFound { try check(status) }
            return
        }
        let changes = [kSecValueData as String: Data(key.utf8)]
        let status = SecItemUpdate(query as CFDictionary, changes as CFDictionary)
        if status == errSecItemNotFound {
            var attributes = query
            attributes[kSecValueData as String] = Data(key.utf8)
            attributes[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            try check(SecItemAdd(attributes as CFDictionary, nil))
        } else {
            try check(status)
        }
    }

    private func item(for id: UUID) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: id.uuidString
        ]
    }

    private func check(_ status: OSStatus) throws {
        if status != errSecSuccess { throw KeychainError() }
    }

    private struct KeychainError: LocalizedError {
        var errorDescription: String? { "无法访问设备上的 API 密钥。" }
    }
}
