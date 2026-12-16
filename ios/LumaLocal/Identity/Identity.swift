import Foundation

/// 身份模型：会话和朋友圈按身份隔离，角色和模型配置共用。
/// 新增资料字段为 Optional，兼容旧 identities.json。
struct Identity: Codable, Identifiable, Hashable, Sendable {
    /// 固定 UUID：默认身份沿用旧的 chat.json 路径，实现零迁移。
    static let defaultID: UUID = UUID(uuidString: "00000000-0000-0000-0000-000000000001")!

    var id: UUID
    var name: String
    var avatarSymbol: String
    var createdAt: Date
    var bio: String?
    var avatar: ImageAttachment?

    init(
        id: UUID = UUID(),
        name: String = "默认身份",
        avatarSymbol: String = "person.crop.circle.fill",
        createdAt: Date = Date()
    ) {
        self.id = id
        self.name = name
        self.avatarSymbol = avatarSymbol
        self.createdAt = createdAt
    }

    static var `default`: Identity { Identity(id: defaultID) }
}
