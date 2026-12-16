import SwiftUI

/// 应用内语言环境对象。
///
/// 对齐 Android `AppLanguage` 的行为，但用 SwiftUI 环境对象实现：
/// - 持久化在 UserDefaults 的 `ui_language`（与 Android 同名），重启保留；
/// - `set(_:)` 落盘后立即更新 `@Observable` 的 `selection`，全应用即时重绘，
///   不需要重启 App、不依赖系统语言、也不写 `AppleLanguages`；
/// - `.system` 只在用户选择「跟随系统」时读取系统首选语言，其余两态完全忽略系统。
///
/// 用法：App 根部 `.environment(language)`，页面里
/// `@Environment(AppLanguageStore.self) private var l10n`，然后 `l10n.t("对话")`。
@MainActor @Observable
final class AppLanguageStore {
    private let defaults: UserDefaults
    private let fixedPreferredLanguages: [String]?

    /// 用户选择的三态值。写操作统一走 ``set(_:)``，保证与磁盘一致。
    private(set) var selection: AppLanguage

    /// 实际生效的两态语言（`.system` 已解析）。
    var resolved: AppLanguage {
        L10n.resolved(selection, preferredLanguages: fixedPreferredLanguages ?? Locale.preferredLanguages)
    }

    /// - Parameter preferredLanguages: 仅用于测试注入；nil 表示实时读取系统首选语言。
    init(defaults: UserDefaults = .standard, preferredLanguages: [String]? = nil) {
        self.defaults = defaults
        self.fixedPreferredLanguages = preferredLanguages
        let raw = defaults.string(forKey: L10n.storageKey) ?? ""
        self.selection = AppLanguage(rawValue: raw) ?? .system
    }

    /// 切换语言：先落盘，再触发观察重绘。重复选择同一项不产生写入。
    func set(_ language: AppLanguage) {
        guard language != selection else { return }
        selection = language
        defaults.set(language.rawValue, forKey: L10n.storageKey)
    }

    /// 取本地化文案。
    func t(_ key: String) -> String {
        L10n.text(key, language: resolved)
    }

    /// 取带占位符的本地化文案（占位符沿用 `%@` / `%d` / `%lld`）。
    func format(_ key: String, _ arguments: CVarArg...) -> String {
        String(format: t(key), arguments: arguments)
    }

    /// 语言选项名（语言名本身不翻译）。
    func optionTitle(_ option: AppLanguage) -> String {
        L10n.optionTitle(option, language: resolved)
    }
}

/// 三段语言选择器，对齐 Android `SettingsScreen.LanguageCard` 的
/// 「跟随系统 / 简体中文 / English」顺序与高亮选中态。
///
/// 复用于外观面板与「我的」设置页；切换即时生效、不关闭当前页面。
struct LanguagePicker: View {
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(l10n.t("界面语言"))
                .font(.subheadline)
            HStack(spacing: 6) {
                ForEach(AppLanguage.allCases) { option in
                    Button {
                        l10n.set(option)
                    } label: {
                        Text(l10n.optionTitle(option))
                            .font(.subheadline)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .background(
                                l10n.selection == option
                                    ? Color.accentColor.opacity(0.18)
                                    : Color.secondary.opacity(0.08),
                                in: RoundedRectangle(cornerRadius: 9, style: .continuous)
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("language-option-\(option.rawValue)")
                    .accessibilityAddTraits(l10n.selection == option ? .isSelected : [])
                }
            }
            Text(l10n.t("语言设置会立即生效，并在重启后保留。"))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        // 显式声明为容器：SwiftUI 给 Stack 直接挂 accessibilityIdentifier 时
        // 会隐式合并子视图，导致三个选项按钮的 identifier 不再暴露给 XCUITest。
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("language-picker")
    }
}
