import Foundation
import Security

/// A Watch-only OpenAI-compatible route. No credentials travel in snapshots or chat.json.
struct WatchStandaloneProfile: Codable, Sendable {
    let conversationID: UUID
    let endpoint: String
    let model: String
    let systemPrompt: String
    let roleName: String
    /// nil in older profiles means OpenAI-compatible Chat Completions.
    var protocolKind: String? = nil
}

/// Same transport type on both phone and watch; UUID survives all sync retries.
typealias WatchStandaloneTurn = WatchSyncedTurn

/// Private watchOS Keychain entry; never stored in UserDefaults or WatchConnectivity context.
enum WatchStandaloneStorage {
    private static let profilesKey = "genn.watch.standalone.profiles.v1"
    private static let keyService = "com.luma.local.watch.standalone"

    static func profiles() -> [WatchStandaloneProfile] {
        guard let data = UserDefaults.standard.data(forKey: profilesKey),
              let profiles = try? JSONDecoder().decode([WatchStandaloneProfile].self, from: data) else { return [] }
        return profiles
    }

    static func profile(for id: UUID) -> WatchStandaloneProfile? {
        profiles().first { $0.conversationID == id }
    }

    private static func keyQuery(for id: UUID) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keyService,
            kSecAttrAccount as String: id.uuidString
        ]
    }

    static func key(for id: UUID) -> String? {
        var query = keyQuery(for: id)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    static func save(_ profile: WatchStandaloneProfile, key: String) -> Bool {
        guard let data = key.data(using: .utf8), !data.isEmpty,
              let url = URL(string: profile.endpoint), url.scheme == "https",
              url.user == nil, url.password == nil, url.host != nil,
              !profile.model.isEmpty else { return false }
        var query = keyQuery(for: profile.conversationID)
        SecItemDelete(query as CFDictionary)
        query[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        query[kSecValueData as String] = data
        guard SecItemAdd(query as CFDictionary, nil) == errSecSuccess else { return false }
        var list = profiles()
        list.removeAll { $0.conversationID == profile.conversationID }
        list.append(profile)
        guard let bytes = try? JSONEncoder().encode(list) else {
            SecItemDelete(keyQuery(for: profile.conversationID) as CFDictionary)
            return false
        }
        UserDefaults.standard.set(bytes, forKey: profilesKey)
        return true
    }

    static func remove(_ id: UUID) {
        SecItemDelete(keyQuery(for: id) as CFDictionary)
        var list = profiles()
        list.removeAll { $0.conversationID == id }
        if let data = try? JSONEncoder().encode(list) {
            UserDefaults.standard.set(data, forKey: profilesKey)
        }
        UserDefaults.standard.removeObject(forKey: conversationHistoryKey(id))
        UserDefaults.standard.removeObject(forKey: phoneHistoryKey(id))
        UserDefaults.standard.removeObject(forKey: acknowledgedIDsKey(id))
    }

    /// When iPhone disables consent, delete both stored cloud keys and local content.
    static func removeAll() {
        for profile in profiles() {
            SecItemDelete(keyQuery(for: profile.conversationID) as CFDictionary)
            UserDefaults.standard.removeObject(forKey: conversationHistoryKey(profile.conversationID))
            UserDefaults.standard.removeObject(forKey: phoneHistoryKey(profile.conversationID))
            UserDefaults.standard.removeObject(forKey: acknowledgedIDsKey(profile.conversationID))
        }
        UserDefaults.standard.removeObject(forKey: profilesKey)
    }

    private static func conversationHistoryKey(_ id: UUID) -> String {
        "genn.watch.standalone.history.\(id.uuidString)"
    }

    private static func phoneHistoryKey(_ id: UUID) -> String {
        "genn.watch.standalone.phone-history.\(id.uuidString)"
    }

    private static func acknowledgedIDsKey(_ id: UUID) -> String {
        "genn.watch.standalone.synced-ids.\(id.uuidString)"
    }

    static func turns(for id: UUID) -> [WatchStandaloneTurn] {
        guard let data = UserDefaults.standard.data(forKey: conversationHistoryKey(id)),
              let turns = try? JSONDecoder().decode([WatchStandaloneTurn].self, from: data) else { return [] }
        return Array(turns.suffix(30))
    }


    /// Outbound watch turns are retained until iPhone explicitly acknowledges their UUIDs.
    static func pendingTurns(for id: UUID) -> [WatchStandaloneTurn] {
        let uploaded = Set(UserDefaults.standard.stringArray(forKey: acknowledgedIDsKey(id)) ?? [])
        return turns(for: id).filter { !uploaded.contains($0.id.uuidString) }
    }

    static func acknowledge(_ ids: [UUID], for id: UUID) {
        let already = UserDefaults.standard.stringArray(forKey: acknowledgedIDsKey(id)) ?? []
        let all = Set(already).union(ids.map(\.uuidString))
        UserDefaults.standard.set(Array(all), forKey: acknowledgedIDsKey(id))
    }

    /// Inbound iPhone turns stay separate from independently generated Watch turns.
    /// Only stored text and stable UUIDs cross the devices, never API credentials.
    static func importPhoneHistory(_ remote: [WatchSyncedTurn], for id: UUID) {
        guard remote.count <= 30, remote.allSatisfy({
            ($0.role == "user" || $0.role == "assistant") && $0.text.count <= 2500
        }), let bytes = try? JSONEncoder().encode(remote) else { return }
        UserDefaults.standard.set(bytes, forKey: phoneHistoryKey(id))
    }

    static func mergedTurns(for id: UUID) -> [WatchStandaloneTurn] {
        let phone: [WatchSyncedTurn]
        if let data = UserDefaults.standard.data(forKey: phoneHistoryKey(id)) {
            phone = (try? JSONDecoder().decode([WatchSyncedTurn].self, from: data)) ?? []
        } else {
            phone = []
        }
        var byID: [UUID: WatchSyncedTurn] = [:]
        for item in phone { byID[item.id] = item }
        for item in turns(for: id) { byID[item.id] = item }
        return Array(byID.values.sorted {
            if $0.createdAt == $1.createdAt { return $0.id.uuidString < $1.id.uuidString }
            return $0.createdAt < $1.createdAt
        }.suffix(30))
    }

    static func append(_ turns: [WatchStandaloneTurn], for id: UUID) {
        let retained = Array((self.turns(for: id) + turns).suffix(30))
        if let bytes = try? JSONEncoder().encode(retained) {
            UserDefaults.standard.set(bytes, forKey: conversationHistoryKey(id))
        }
    }
}

enum WatchStandaloneAIError: LocalizedError {
    case invalidEndpoint, invalidReply, authentication, invalidRequest, failed

    var errorDescription: String? {
        switch self {
        case .invalidEndpoint: "云端接口地址无效，须使用 HTTPS。"
        case .invalidReply: "模型没有返回可显示的回复。"
        case .authentication: "云端身份验证失败，请从 iPhone 重新导入配置。"
        case .invalidRequest: "模型拒绝本次请求，请检查模型与参数设置。"
        case .failed: "云端请求失败，请检查网络连接与模型配置。"
        }
    }
}

/// Direct HTTPS inference from watchOS. Uses a dedicated Watch Keychain key, not the phone's model engine.
enum WatchStandaloneAI {
    static func reply(to text: String, profile: WatchStandaloneProfile,
                      key: String, history: [WatchStandaloneTurn]) async throws -> String {
        guard let url = URL(string: profile.endpoint), url.scheme?.lowercased() == "https",
              url.user == nil, url.password == nil, url.host != nil else {
            throw WatchStandaloneAIError.invalidEndpoint
        }
        let clean = String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(2000))
        guard !clean.isEmpty else { throw WatchStandaloneAIError.invalidRequest }
        let anthropic = profile.protocolKind == "anthropic"
        var messages = history.suffix(16).compactMap { turn -> [String: String]? in
            guard turn.role == "user" || turn.role == "assistant" else { return nil }
            return ["role": turn.role, "content": String(turn.text.prefix(2500))]
        }
        messages.append(["role": "user", "content": clean])
        let payload: [String: Any]
        if anthropic {
            payload = [
                "model": profile.model,
                "system": String(profile.systemPrompt.prefix(12000)),
                "messages": messages,
                "max_tokens": 420,
                "stream": false
            ]
        } else {
            payload = [
                "model": profile.model,
                "messages": [["role": "system", "content": String(profile.systemPrompt.prefix(12000))]] + messages,
                "stream": false, "max_tokens": 420
            ]
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.timeoutInterval = 75
        if anthropic {
            request.setValue(key, forHTTPHeaderField: "x-api-key")
            request.setValue("2023-06-01", forHTTPHeaderField: "anthropic-version")
        } else {
            request.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        }
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: payload)
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw WatchStandaloneAIError.failed }
        if http.statusCode == 401 || http.statusCode == 403 { throw WatchStandaloneAIError.authentication }
        if (400...499).contains(http.statusCode) { throw WatchStandaloneAIError.invalidRequest }
        guard (200...299).contains(http.statusCode), data.count <= 2_000_000 else {
            throw WatchStandaloneAIError.failed
        }
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw WatchStandaloneAIError.invalidReply
        }
        let content: String
        if anthropic {
            guard let blocks = root["content"] as? [[String: Any]] else {
                throw WatchStandaloneAIError.invalidReply
            }
            content = blocks.filter { ($0["type"] as? String) == "text" }
                .compactMap { $0["text"] as? String }.joined(separator: "\n")
        } else {
            guard let first = (root["choices"] as? [[String: Any]])?.first,
                  let message = first["message"] as? [String: Any] else {
                throw WatchStandaloneAIError.invalidReply
            }
            if let simple = message["content"] as? String {
                content = simple
            } else if let blocks = message["content"] as? [[String: Any]] {
                content = blocks.compactMap { $0["text"] as? String }.joined(separator: "\n")
            } else {
                throw WatchStandaloneAIError.invalidReply
            }
        }
        let normalized = String(content.trimmingCharacters(in: .whitespacesAndNewlines).prefix(5000))
        guard !normalized.isEmpty else { throw WatchStandaloneAIError.invalidReply }
        return normalized
    }
}
