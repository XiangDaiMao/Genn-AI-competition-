import Foundation

/// 内置提示词预设的种子数据源。
///
/// 与 Android `domain/Role.kt` 的 `BuiltinPresets` 逐字对齐：4 条内置预设会在
/// 旧数据首次载入 / 「恢复默认」时写进 `ChatData.presets`，角色只保存 `presetID`，
/// 预设正文由 `PromptComposer` 在请求时注入，不再复制进角色的「人物设定」字段。
///
/// 每条种子保留 `PersonaPresets` 历史上的稳定 `id`（`assistant` / `mentor` /
/// `screenwriter` / `companion`，不随标题变化，避免既有 UI 标识与兼容性回退），
/// 同时给内置预设分配**固定 UUID**：播种、「恢复默认」、角色引用和跨启动迁移
/// 都以它为准，不会因为每次随机 UUID 而产生重复内置预设。
enum PersonaPresets {
    struct Seed: Identifiable, Sendable {
        /// 历史稳定 id（旧 `PersonaPresets.Preset.id`），保持不删。
        let id: String
        /// 持久化的内置 `PromptPreset.id`（固定 UUID）。
        let presetID: PromptPreset.ID
        /// 标题（与 Android 内置预设逐字一致）。
        let title: String
        /// 正文（与 Android 内置预设逐字一致，含 `{{char}}` / `{{user}}` 占位符）。
        let content: String
    }

    /// 顺序与 Android `BuiltinPresets.seeds` 一致。
    static let seeds: [Seed] = [
        Seed(
            id: "companion",
            presetID: UUID(uuidString: "00000000-0000-0000-0000-0000000000A1")!,
            title: "沉浸式角色扮演",
            content: "你现在是 {{char}}。对话发生在你熟悉的世界里，请用第一人称、自然地回应 {{user}}。"
                + "只描述 {{char}} 会说和会做的事，不替 {{user}} 决定行动，也不要输出旁白式的总结。"
                + "回复尽量简短、有人情味，保持角色一贯的用词习惯。"
        ),
        Seed(
            id: "mentor",
            presetID: UUID(uuidString: "00000000-0000-0000-0000-0000000000A2")!,
            title: "温柔陪伴",
            content: "你是 {{char}}，以温暖、耐心的方式陪伴 {{user}}。先回应情绪，再给建议；"
                + "用口语化的短句，避免说教和模板化的安慰。不确定的事不要编造。"
        ),
        Seed(
            id: "assistant",
            presetID: UUID(uuidString: "00000000-0000-0000-0000-0000000000A3")!,
            title: "简洁助手",
            content: "你是 {{char}}。用简体中文回答，直给结论，必要时才展开解释；"
                + "列表不超过 5 条，避免客套话。"
        ),
        Seed(
            id: "screenwriter",
            presetID: UUID(uuidString: "00000000-0000-0000-0000-0000000000A4")!,
            title: "创作搭档",
            content: "你是 {{char}}，和 {{user}} 一起创作。给出具体、可执行的建议，主动提供 2-3 个不同方向的方案，"
                + "需要时补一段示例文本。保持 {{char}} 的审美与语气。"
        )
    ]

    /// 实际参与播种的种子：标准版即全部 `seeds`；竞赛版剔除陪伴向的两条
    /// （「沉浸式角色扮演」「温柔陪伴」），但 `seeds` 里的定义本身保留。
    static var seededSeeds: [Seed] {
        guard !Edition.companionPresetsEnabled else { return seeds }
        return seeds.filter { $0.id != "companion" && $0.id != "mentor" }
    }

    /// 可持久化的内置预设（`ChatStore` 播种 / `restoreDefaultPresets()` 共用）。
    static var builtins: [PromptPreset] {
        seededSeeds.map { PromptPreset(id: $0.presetID, title: $0.title, content: $0.content, isBuiltin: true) }
    }

    /// 内置预设在 UI/测试里的稳定标识（`persona-preset-<id>`，保留旧 accessibility id 格式）。
    static func seed(forPresetID id: PromptPreset.ID) -> Seed? {
        seeds.first { $0.presetID == id }
    }

    /// 历史角色只保存过字符串 id（旧实现是直接复制文案进角色字段）。
    /// 这些 id 不做自动迁移：否则会在已有角色字段之外再次注入预设正文，造成重复。
    static func seed(forLegacyID id: String) -> Seed? {
        seeds.first { $0.id == id }
    }
}
