import Foundation

// 聊天外观的纯逻辑层（无 SwiftUI / UIKit 依赖），由 ios/scripts/verify.sh 离线覆盖。
// 聊天壁纸、消息回应、表情和照片布局。

// MARK: - 聊天背景

/// 聊天背景样式。原始值直接作为 UserDefaults 持久化值。
///
/// `luma` 是 Android `LumaBackdrop` 的同款渐变（默认值，与安卓端视觉一致）；
/// `classic` 使用系统纯色，`photo` 为用户自选照片。
enum ChatWallpaperStyle: String, Codable, CaseIterable, Identifiable, Sendable {
    case luma, classic, dusk, ocean, sunset, meadow, graphite, photo

    var id: String { rawValue }

    var title: String {
        switch self {
        case .luma: "Luma 晨光"
        case .classic: "经典纯色"
        case .dusk: "暮紫"
        case .ocean: "深海"
        case .sunset: "落日"
        case .meadow: "青草"
        case .graphite: "石墨"
        case .photo: "我的照片"
        }
    }

    /// 渐变预设（`classic` / `photo` 不在预设网格的渐变分组里）。
    static var gradientPresets: [ChatWallpaperStyle] {
        [.luma, .dusk, .ocean, .sunset, .meadow, .graphite]
    }
}

/// 聊天界面头像与气泡呈现风格。
///
/// - `wechat`：微信风格（双侧 44pt 圆角方头像置顶对齐 + 微信经典小尖角气泡 + 极简顶栏）
/// - `classic`：经典大头像（角色侧 42pt 饱满圆形大头像 + 圆润气泡 + 横向舒展顶栏大头像）
/// - `compact`：极简无头像（仅保留舒展顶栏大头像，消息区无侧边头像）
enum ChatAvatarStyle: String, Codable, CaseIterable, Identifiable, Sendable {
    case wechat
    case classic
    case compact

    var id: String { rawValue }

    var title: String {
        switch self {
        case .wechat: "微信风格"
        case .classic: "经典大头像"
        case .compact: "极简 iMessage"
        }
    }

    var subtitle: String {
        switch self {
        case .wechat: "双侧 44pt 圆角大方头像，经典微信气泡"
        case .classic: "顶栏 iMessage 悬浮大头像 + 侧边 42pt 圆形大头像"
        case .compact: "顶栏 iMessage 悬浮大头像，消息流纯净无侧边头像"
        }
    }
}

/// 聊天背景与头像外观设置（全局）。
struct ChatWallpaperSettings: Codable, Equatable, Sendable {
    /// UserDefaults key（JSON 编码）。
    static let storageKey = "luma.chatWallpaper"
    /// 自选照片的文件名（位于 Application Support/LumaLocal/Wallpaper/）。
    static let photoFilename = "chat-wallpaper.jpg"
    /// 照片压暗范围：完全不压暗会让白色气泡与文字对比度不足（HIG：保证可读性）。
    static let dimRange: ClosedRange<Double> = 0...0.7

    var style: ChatWallpaperStyle = .luma
    /// 仅对照片生效：0 = 原图，越大越暗。
    var photoDim: Double = 0.15
    /// 仅对照片生效：是否叠加柔化模糊，减少背景细节对文字的干扰。
    var photoBlur: Bool = false
    /// 是否已经保存过照片（切回渐变时保留照片，便于再次切换）。
    var hasPhoto: Bool = false
    /// 聊天头像与气泡样式（默认微信风格：大方角头像 + 微信气泡）。
    var avatarStyle: ChatAvatarStyle = .wechat

    init(style: ChatWallpaperStyle = .luma, photoDim: Double = 0.15,
         photoBlur: Bool = false, hasPhoto: Bool = false,
         avatarStyle: ChatAvatarStyle = .wechat) {
        self.style = style
        self.photoDim = Self.clampDim(photoDim)
        self.photoBlur = photoBlur
        self.hasPhoto = hasPhoto
        self.avatarStyle = avatarStyle
    }

    /// 旧版本 / 损坏的数据回退到默认值，不抛错。
    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let raw = (try? container.decode(String.self, forKey: .style)) ?? ""
        style = ChatWallpaperStyle(rawValue: raw) ?? .luma
        photoDim = Self.clampDim((try? container.decode(Double.self, forKey: .photoDim)) ?? 0.15)
        photoBlur = (try? container.decode(Bool.self, forKey: .photoBlur)) ?? false
        hasPhoto = (try? container.decode(Bool.self, forKey: .hasPhoto)) ?? false
        let avatarRaw = (try? container.decodeIfPresent(String.self, forKey: .avatarStyle)) ?? ""
        avatarStyle = ChatAvatarStyle(rawValue: avatarRaw) ?? .wechat
        if style == .photo && !hasPhoto { style = .luma }
    }

    static func clampDim(_ value: Double) -> Double {
        guard value.isFinite else { return 0.15 }
        return min(max(value, dimRange.lowerBound), dimRange.upperBound)
    }

    /// 实际生效的样式：选了照片但照片缺失时回退 Luma 渐变，避免出现空白背景。
    var effectiveStyle: ChatWallpaperStyle {
        style == .photo && !hasPhoto ? .luma : style
    }

    /// 是否需要半透明「浮起」气泡（非纯色背景时，灰色气泡会和背景糊成一片）。
    var usesFloatingBubbles: Bool { effectiveStyle != .classic }

    static func decode(_ data: Data?) -> ChatWallpaperSettings {
        guard let data, let value = try? JSONDecoder().decode(ChatWallpaperSettings.self, from: data) else {
            return ChatWallpaperSettings()
        }
        return value
    }

    func encoded() -> Data? { try? JSONEncoder().encode(self) }
}

// MARK: - 回应（Tapback）

/// 回应的原始值持久化在消息中。
enum Tapback: String, Codable, CaseIterable, Identifiable, Sendable {
    case love, like, dislike, laugh, emphasize, question

    var id: String { rawValue }

    /// SF Symbol 名称（与「信息」App 的回应图标一致）。
    var symbol: String {
        switch self {
        case .love: "heart.fill"
        case .like: "hand.thumbsup.fill"
        case .dislike: "hand.thumbsdown.fill"
        case .laugh: "face.smiling.inverse"
        case .emphasize: "exclamationmark.2"
        case .question: "questionmark"
        }
    }

    /// VoiceOver 与菜单文案（简体中文源文案，英文在 L10n 表）。
    var title: String {
        switch self {
        case .love: "爱心"
        case .like: "点赞"
        case .dislike: "点踩"
        case .laugh: "哈哈"
        case .emphasize: "强调"
        case .question: "疑问"
        }
    }

    /// 再次点同一个回应 = 取消（与「信息」App 行为一致）。
    static func toggled(current: String?, selecting next: Tapback) -> String? {
        current == next.rawValue ? nil : next.rawValue
    }
}

// MARK: - 纯表情大字号

enum EmojiOnly {
    /// 「信息」App 规则：正文只有 1–3 个 emoji（忽略空白）时，去掉气泡并放大显示。
    static let maxCount = 3

    static func count(_ text: String) -> Int? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        var count = 0
        for character in trimmed where !character.isWhitespace {
            guard isEmoji(character) else { return nil }
            count += 1
            if count > maxCount { return nil }
        }
        return count == 0 ? nil : count
    }

    static func isEmoji(_ character: Character) -> Bool {
        let scalars = character.unicodeScalars
        guard let first = scalars.first else { return false }
        // 数字 / # / * 本身带 isEmoji 属性，只有组成键帽序列（含 U+20E3）时才算 emoji。
        if first.properties.isEmoji && !first.properties.isEmojiPresentation && scalars.count == 1 {
            return false
        }
        if scalars.contains(where: { $0.value == 0x20E3 }) { return true }
        return scalars.contains { $0.properties.isEmojiPresentation }
            || (first.properties.isEmoji && scalars.contains { $0.value == 0xFE0F })
    }
}

// MARK: - 照片堆叠

/// 多图消息的「照片堆叠」布局（iOS 17 起「信息」App 把多张照片叠成一摞）。
enum PhotoStackLayout {
    /// 堆叠最多露出的卡片数（再多也只画 3 张，其余用角标数字表示）。
    static let visibleCards = 3

    struct Card: Equatable, Sendable {
        let index: Int
        /// 旋转角（度）：顶层 0°，下面几层交替向两侧倾斜。
        let rotation: Double
        let offsetX: Double
        let offsetY: Double
    }

    /// 自下而上返回需要绘制的卡片（最后一个是顶层）。
    static func cards(count: Int, trailing: Bool) -> [Card] {
        let shown = min(max(count, 0), visibleCards)
        guard shown > 0 else { return [] }
        let side: Double = trailing ? -1 : 1
        return (0..<shown).reversed().map { depth in
            let alternate: Double = depth % 2 == 0 ? 1 : -1
            let rotation = depth == 0 ? 0 : side * alternate * Double(3 + depth * 2)
            return Card(index: depth, rotation: rotation,
                        offsetX: depth == 0 ? 0 : side * alternate * Double(depth * 6),
                        offsetY: depth == 0 ? 0 : -Double(depth * 4))
        }
    }

    /// 1 张：单图气泡；2–3 张：并排网格；4 张及以上：堆叠。
    enum Mode: Equatable, Sendable { case none, single, grid, stack }

    static func mode(for count: Int) -> Mode {
        switch count {
        case ..<1: .none
        case 1: .single
        case 2...3: .grid
        default: .stack
        }
    }
}
