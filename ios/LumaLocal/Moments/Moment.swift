import Foundation

/// 朋友圈可见范围。旧记录默认为公开。
enum MomentVisibility: String, Codable, Sendable, CaseIterable {
    case everyone, onlyMe, selected
}

/// 朋友圈动态（基础版）。新增字段一律带默认值或 Optional，moments.json 可平滑演进。
struct Moment: Codable, Identifiable, Hashable, Sendable {
    struct Comment: Codable, Identifiable, Hashable, Sendable {
        var id = UUID()
        let text: String
        var createdAt = Date()
        var authorPersonaID: Persona.ID?
        var androidRoleID: Int64?
    }

    var id: UUID
    var text: String
    var authorPersonaID: UUID?
    var identityID: UUID
    var image: ImageAttachment?
    var createdAt: Date
    var liked: Bool

    // 兼容架构文档 §3.2 里出现过的同义字段：带默认值，不破坏解码。
    var likes: Int
    var imageFilename: String?
    var comments: [Comment]?
    var images: [ImageAttachment]?
    var androidRoleID: Int64?
    var targetAndroidRoleID: Int64?
    var androidRoleLikes: [Int64]?
    var roleLikes: [Persona.ID]?
    var visibility: MomentVisibility?
    var visibleRoleIDs: [Persona.ID]?
    var mentionedRoleIDs: [Persona.ID]?
    var locationName: String?

    func isVisible(to roleID: Persona.ID) -> Bool {
        switch visibility ?? .everyone {
        case .everyone: return true
        case .onlyMe: return false
        case .selected: return visibleRoleIDs?.contains(roleID) == true
        }
    }

    var likeCount: Int {
        max(likes, (liked ? 1 : 0) + (roleLikes?.count ?? 0) + (androidRoleLikes?.count ?? 0))
    }

    var attachments: [ImageAttachment] {
        if let images, !images.isEmpty { return images }
        if let image { return [image] }
        if let imageFilename { return [ImageAttachment(id: id, filename: imageFilename)] }
        return []
    }

    init(
        id: UUID = UUID(),
        text: String,
        authorPersonaID: UUID? = nil,
        identityID: UUID = Identity.defaultID,
        image: ImageAttachment? = nil,
        createdAt: Date = Date(),
        liked: Bool = false,
        likes: Int = 0,
        imageFilename: String? = nil
    ) {
        self.id = id
        self.text = text
        self.authorPersonaID = authorPersonaID
        self.identityID = identityID
        self.image = image
        self.createdAt = createdAt
        self.liked = liked
        self.likes = likes
        self.imageFilename = imageFilename ?? image?.filename
    }
}

/// 朋友圈角色自动点赞策略（IOS-QA-22 §5）：防止无限刷赞，按开关与每条上限可控执行。
struct AutoRoleLikeSettings: Codable, Equatable, Sendable {
    var enabled: Bool = false
    var allowLikeUserMoments: Bool = true
    var allowRoleToRoleLikes: Bool = true
    var maxLikesPerPost: Int = 2
}

enum AutoRoleLikePolicy {
    static func clampedMaxLikes(_ count: Int) -> Int {
        min(max(count, 1), 6)
    }

    static func eligibleLikers(
        for moment: Moment,
        personas: [Persona],
        worlds: [StoryWorld],
        settings: AutoRoleLikeSettings
    ) -> [Persona.ID] {
        guard settings.enabled else { return [] }
        if moment.authorPersonaID == nil {
            guard settings.allowLikeUserMoments else { return [] }
        } else {
            guard settings.allowRoleToRoleLikes else { return [] }
        }
        let existing = Set(moment.roleLikes ?? [])
        let limit = clampedMaxLikes(settings.maxLikesPerPost)
        let remainingSlots = max(0, limit - existing.count)
        guard remainingSlots > 0 else { return [] }

        let authorWorld = moment.authorPersonaID.flatMap { authorID in
            worlds.first { $0.personaIDs.contains(authorID) }
        }
        let sortedCandidates = personas
            .filter { $0.id != moment.authorPersonaID && !existing.contains($0.id)
                      && moment.isVisible(to: $0.id) }
            .sorted { lhs, rhs in
                let lhsSameWorld = authorWorld?.personaIDs.contains(lhs.id) == true
                let rhsSameWorld = authorWorld?.personaIDs.contains(rhs.id) == true
                if lhsSameWorld != rhsSameWorld { return lhsSameWorld }
                return lhs.name < rhs.name
            }
        return Array(sortedCandidates.prefix(remainingSlots).map(\.id))
    }
}
