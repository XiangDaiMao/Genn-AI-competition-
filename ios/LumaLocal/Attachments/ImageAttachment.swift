import Foundation

/// 图片附件模型：**只存相对 AttachmentStore.directory 的文件名**，
/// 绝不存 Data / UIImage，避免把图片二进制写进 chat.json 或跨 actor 传递非 Sendable 类型。
struct ImageAttachment: Codable, Identifiable, Hashable, Sendable {
    var id: UUID
    var filename: String
    var createdAt: Date
    var width: Int?
    var height: Int?

    init(
        id: UUID = UUID(),
        filename: String,
        createdAt: Date = Date(),
        width: Int? = nil,
        height: Int? = nil
    ) {
        self.id = id
        self.filename = filename
        self.createdAt = createdAt
        self.width = width
        self.height = height
    }
}

extension ImageAttachment {
    /// 小写扩展名（不含点）。
    var pathExtension: String { (filename as NSString).pathExtension.lowercased() }

    /// 只取文件名，阻断 "../" 之类的路径穿越；空名回退为随机文件名。
    static func sanitizedFilename(_ filename: String) -> String {
        let base = (filename as NSString).lastPathComponent
        let trimmed = base.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "\(UUID().uuidString).jpg" : trimmed
    }

    /// 优先按 magic bytes 判断真实格式，其次按建议名，最后回退 jpg。
    static func normalizedExtension(for imageData: Data, suggestedName: String) -> String {
        if let ext = detectedExtension(for: imageData) { return ext }
        switch (suggestedName as NSString).pathExtension.lowercased() {
        case "jpg", "jpeg": return "jpg"
        case "png": return "png"
        case "heic", "heif": return "heic"
        case "gif": return "gif"
        case "webp": return "webp"
        default: return "jpg"
        }
    }

    static func detectedExtension(for imageData: Data) -> String? {
        let head = Array(imageData.prefix(12))
        if head.starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) { return "png" }
        if head.starts(with: [0xFF, 0xD8, 0xFF]) { return "jpg" }
        if head.count >= 3, head[0] == 0x47, head[1] == 0x49, head[2] == 0x46 { return "gif" }
        if head.count >= 12,
           head[0] == 0x52, head[1] == 0x49, head[2] == 0x46, head[3] == 0x46,
           head[8] == 0x57, head[9] == 0x45, head[10] == 0x42, head[11] == 0x50 { return "webp" }
        return nil
    }
}
