import Foundation

/// Portable text turn for explicit Watch <-> iPhone synchronization.
/// Keep the same UUID across devices so retries cannot duplicate a message.
struct WatchSyncedTurn: Codable, Identifiable, Sendable, Equatable {
    var id = UUID()
    let role: String
    let text: String
    var createdAt = Date()
}

/// A bounded, optional plain-text excerpt; no voice, attachments, or model thinking.
struct WatchMessagePreview: Codable, Equatable, Hashable, Sendable {
    let fromRole: Bool
    let text: String
    let createdAt: Date?
}

struct WatchConversation: Codable, Equatable, Hashable, Identifiable, Sendable {
    let id: UUID
    let title: String?
    let roleName: String
    let updatedAt: Date
    let unread: Bool
    let pinned: Bool
    let previews: [WatchMessagePreview]

    init(id: UUID, title: String?, roleName: String, updatedAt: Date, unread: Bool,
         pinned: Bool = false, previews: [WatchMessagePreview] = []) {
        self.id = id
        self.title = title
        self.roleName = roleName
        self.updatedAt = updatedAt
        self.unread = unread
        self.pinned = pinned
        self.previews = previews
    }

    private enum CodingKeys: String, CodingKey {
        case id, title, roleName, updatedAt, unread, pinned, previews
    }

    init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(UUID.self, forKey: .id)
        title = try container.decodeIfPresent(String.self, forKey: .title)
        roleName = try container.decode(String.self, forKey: .roleName)
        updatedAt = try container.decode(Date.self, forKey: .updatedAt)
        unread = try container.decode(Bool.self, forKey: .unread)
        pinned = try container.decodeIfPresent(Bool.self, forKey: .pinned) ?? false
        previews = try container.decodeIfPresent([WatchMessagePreview].self, forKey: .previews) ?? []
    }
}

struct WatchInboxSnapshot: Codable, Equatable, Sendable {
    static let contextKey = "luma.watch-inbox.v1"
    static let disabled = Self(enabled: false, conversations: [])
    static let limit = 20
    static let maxPreviewMessages = 6
    static let maxPreviewCharacters = 180

    let enabled: Bool
    let conversations: [WatchConversation]

    init(enabled: Bool, conversations: [WatchConversation]) {
        self.enabled = enabled
        self.conversations = enabled ? Array(conversations.prefix(Self.limit)) : []
    }
}
