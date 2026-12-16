import SwiftUI
import UIKit

/// 外观模式：跟随系统 / 浅色 / 深色。
///
/// 原始值直接作为 UserDefaults 的持久化值，也让 ``LumaTabs`` 的入口
/// identifier 可以直接写成 ``"appearance-\(mode.rawValue)"``。
enum AppearanceMode: String, Codable, CaseIterable, Identifiable, Sendable {
    case system, light, dark

    var id: String { rawValue }

    var title: String {
        switch self {
        case .system: "跟随系统"
        case .light: "浅色"
        case .dark: "深色"
        }
    }
}

/// 强调色：4 种系统动态色，随深浅色自动适配（不是写死的 sRGB 定值）。
enum AccentTint: String, Codable, CaseIterable, Identifiable, Sendable {
    case blue, purple, teal, orange

    var id: String { rawValue }

    var title: String {
        switch self {
        case .blue: "海蓝"
        case .purple: "暮紫"
        case .teal: "青碧"
        case .orange: "暖橙"
        }
    }

    /// 纯 SwiftUI Color。使用系统动态色，深浅色模式下由系统给出不同色值。
    var color: Color {
        switch self {
        case .blue: .blue
        case .purple: .purple
        case .teal: .teal
        case .orange: .orange
        }
    }
}

/// 全局主题状态：外观模式 + 强调色，持久化到 UserDefaults。
///
/// 设计说明：``@Observable`` 宏对存储属性的 ``didSet`` 观察器支持在不同
/// Swift 版本存在差异，因此这里不依赖属性观察器，而由 ``persist()`` 显式写盘；
/// App 根部用 ``.onChange(of:)`` 在两个属性变化时调用它（效果等价于自动持久化，
/// 且在任何 Swift 6 工具链下都可编译）。
@MainActor @Observable
final class LumaTheme {
    /// UserDefaults key：外观模式（``"luma.appearance"``）。
    static let appearanceKey: String = "luma.appearance"
    /// UserDefaults key：强调色（``"luma.accentTint"``）。
    static let accentTintKey: String = "luma.accentTint"

    var appearance: AppearanceMode
    var accentTint: AccentTint

    /// ``.system`` → nil（跟随系统）；``.light`` / ``.dark`` → 对应 ColorScheme。
    var colorScheme: ColorScheme? {
        switch appearance {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }

    /// 读取持久化值；缺失或非法值回退到 ``.system`` / ``.blue``。
    init() {
        let defaults = UserDefaults.standard
        let appearanceRaw = defaults.string(forKey: Self.appearanceKey) ?? ""
        let accentRaw = defaults.string(forKey: Self.accentTintKey) ?? ""
        self.appearance = AppearanceMode(rawValue: appearanceRaw) ?? .system
        self.accentTint = AccentTint(rawValue: accentRaw) ?? .blue
    }

    /// 把当前外观与强调色写回 UserDefaults（由 App 根部 onChange 调用）。
    func persist() {
        let defaults = UserDefaults.standard
        defaults.set(appearance.rawValue, forKey: Self.appearanceKey)
        defaults.set(accentTint.rawValue, forKey: Self.accentTintKey)
    }
}

/// 全局触感反馈：复用生成器，避免每次点击都新建（首击更跟手）。
@MainActor
enum LumaHaptics {
    private static let light = UIImpactFeedbackGenerator(style: .light)
    private static let stream = UIImpactFeedbackGenerator(style: .light)
    private static let medium = UIImpactFeedbackGenerator(style: .medium)
    private static let rigid = UIImpactFeedbackGenerator(style: .rigid)
    private static let selectionGenerator = UISelectionFeedbackGenerator()
    private static let notification = UINotificationFeedbackGenerator()

    static func selection() {
        selectionGenerator.selectionChanged()
    }

    static func impact(_ style: UIImpactFeedbackGenerator.FeedbackStyle = .light) {
        let generator: UIImpactFeedbackGenerator = switch style {
        case .light, .soft: light
        case .medium, .heavy: medium
        case .rigid: rigid
        @unknown default: light
        }
        generator.impactOccurred()
    }

    /// 流式正文生成时的高频轻触；由调用方节流，避免每个 token 都震。
    static func streamTick() {
        stream.impactOccurred(intensity: 0.5)
    }

    static func success() {
        notification.notificationOccurred(.success)
    }

    static func warning() {
        notification.notificationOccurred(.warning)
    }

    static func error() {
        notification.notificationOccurred(.error)
    }
}
