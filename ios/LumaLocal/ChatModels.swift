import Foundation

// 全部新增持久化字段一律 Optional：Swift 合成解码器对 Optional 使用 decodeIfPresent，
// 旧 chat.json 缺键返回 nil 而不抛错，因此不需要自定义 init(from:)，
// 也不会抑制现有代码大量依赖的 memberwise init。
//
// `Persona.avatar`（角色照片）同样是 Optional 且放在属性末尾：
// - 旧 chat.json 没有 `avatar` 键时解码为 nil，自动回退 SF Symbol；
// - 图片二进制只由 `AttachmentStore` 落盘，JSON 里只保存文件名元数据；
// - Swift 合成解码器会忽略旧版本不认识的 `avatar` 键，降级兼容无需 schemaVersion 升级。

// MARK: - 角色专属语音音色定制

enum VoiceGenderHint: String, Codable, Hashable, Sendable {
    case female
    case male
}

/// 角色通话音色预设：一键切换声线气质与音调/语速基线。
enum VoiceTimbrePreset: String, Codable, CaseIterable, Identifiable, Hashable, Sendable {
    case auto
    case gentleFemale
    case brightGirl
    case matureFemale
    case clearYouth
    case steadyMale
    case deepMale

    var id: String { rawValue }

    var title: String {
        switch self {
        case .auto: "默认自然"
        case .gentleFemale: "温柔女声"
        case .brightGirl: "清亮少女"
        case .matureFemale: "知性御姐"
        case .clearYouth: "清朗少年"
        case .steadyMale: "沉稳男声"
        case .deepMale: "低沉磁性"
        }
    }

    var subtitle: String {
        switch self {
        case .auto: "跟随系统优选清晰人声"
        case .gentleFemale: "柔和亲切，略偏暖调"
        case .brightGirl: "轻快活泼，高音清透"
        case .matureFemale: "从容低柔，气场沉静"
        case .clearYouth: "明亮清爽，自然干净"
        case .steadyMale: "厚实平稳，低音克制"
        case .deepMale: "缓慢低沉，富有磁性"
        }
    }

    var defaultRate: Double {
        switch self {
        case .auto: 1.00
        case .gentleFemale: 0.95
        case .brightGirl: 1.06
        case .matureFemale: 0.92
        case .clearYouth: 1.04
        case .steadyMale: 0.93
        case .deepMale: 0.88
        }
    }

    var defaultPitch: Double {
        switch self {
        case .auto: 1.00
        case .gentleFemale: 1.07
        case .brightGirl: 1.24
        case .matureFemale: 0.89
        case .clearYouth: 1.08
        case .steadyMale: 0.86
        case .deepMale: 0.74
        }
    }

    var genderHint: VoiceGenderHint? {
        switch self {
        case .auto: nil
        case .gentleFemale, .brightGirl, .matureFemale: .female
        case .clearYouth, .steadyMale, .deepMale: .male
        }
    }
}

/// 角色音色合成来源：本机离线调音 或 兼容 OpenAI `/v1/audio/speech` 的云端/自建克隆音色。
enum PersonaVoiceMode: String, Codable, CaseIterable, Identifiable, Hashable, Sendable {
    case onDevice
    case customAPI

    var id: String { rawValue }

    var title: String {
        switch self {
        case .onDevice: "本机定制声线"
        case .customAPI: "自定义高拟真音色"
        }
    }
}

/// 单个角色的专属语音通话音色档案（独立持久化在 Persona 内，互不串声）。
struct PersonaVoiceProfile: Codable, Hashable, Sendable {
    static let rateRange: ClosedRange<Double> = 0.70...1.40
    static let pitchRange: ClosedRange<Double> = 0.60...1.50

    var mode: PersonaVoiceMode = .onDevice
    var preset: VoiceTimbrePreset = .auto
    /// 指定系统声线 identifier；空串表示按预设气质自动挑选最匹配的高清声线。
    var voiceIdentifier: String = ""
    var speechRate: Double = 1.0
    var pitch: Double = 1.0
    /// 兼容 OpenAI `/v1/audio/speech` 的接口地址（如硅基流动 CosyVoice2、Fish Audio、自建服务等）。
    var customEndpoint: String = ""
    var customAPIKey: String = ""
    var customModel: String = ""
    var customVoice: String = ""
    var sampleLine: String = ""

    init(
        mode: PersonaVoiceMode = .onDevice,
        preset: VoiceTimbrePreset = .auto,
        voiceIdentifier: String = "",
        speechRate: Double = 1.0,
        pitch: Double = 1.0,
        customEndpoint: String = "",
        customAPIKey: String = "",
        customModel: String = "",
        customVoice: String = "",
        sampleLine: String = ""
    ) {
        self.mode = mode
        self.preset = preset
        self.voiceIdentifier = voiceIdentifier.trimmingCharacters(in: .whitespacesAndNewlines)
        self.speechRate = Self.clampRate(speechRate)
        self.pitch = Self.clampPitch(pitch)
        self.customEndpoint = customEndpoint.trimmingCharacters(in: .whitespacesAndNewlines)
        self.customAPIKey = customAPIKey.trimmingCharacters(in: .whitespacesAndNewlines)
        self.customModel = customModel.trimmingCharacters(in: .whitespacesAndNewlines)
        self.customVoice = customVoice.trimmingCharacters(in: .whitespacesAndNewlines)
        self.sampleLine = sampleLine.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        mode = (try? c.decodeIfPresent(PersonaVoiceMode.self, forKey: .mode)) ?? .onDevice
        preset = (try? c.decodeIfPresent(VoiceTimbrePreset.self, forKey: .preset)) ?? .auto
        voiceIdentifier = ((try? c.decodeIfPresent(String.self, forKey: .voiceIdentifier)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        speechRate = Self.clampRate((try? c.decodeIfPresent(Double.self, forKey: .speechRate)) ?? preset.defaultRate)
        pitch = Self.clampPitch((try? c.decodeIfPresent(Double.self, forKey: .pitch)) ?? preset.defaultPitch)
        customEndpoint = ((try? c.decodeIfPresent(String.self, forKey: .customEndpoint)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        customAPIKey = ((try? c.decodeIfPresent(String.self, forKey: .customAPIKey)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        customModel = ((try? c.decodeIfPresent(String.self, forKey: .customModel)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        customVoice = ((try? c.decodeIfPresent(String.self, forKey: .customVoice)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        sampleLine = ((try? c.decodeIfPresent(String.self, forKey: .sampleLine)) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func clampRate(_ value: Double) -> Double {
        guard value.isFinite else { return 1.0 }
        return min(max(value, rateRange.lowerBound), rateRange.upperBound)
    }

    static func clampPitch(_ value: Double) -> Double {
        guard value.isFinite else { return 1.0 }
        return min(max(value, pitchRange.lowerBound), pitchRange.upperBound)
    }

    mutating func applyPreset(_ next: VoiceTimbrePreset) {
        preset = next
        speechRate = next.defaultRate
        pitch = next.defaultPitch
        voiceIdentifier = ""
    }

    /// 规范化后的 Speech API URL（支持直接填根地址或完整 `/v1/audio/speech`）。
    var resolvedSpeechURL: URL? {
        let raw = customEndpoint.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty, var url = URL(string: raw),
              let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http",
              let host = url.host, !host.isEmpty else { return nil }
        let path = url.path.lowercased()
        if !path.hasSuffix("/audio/speech") && !path.hasSuffix("/speech") && !path.hasSuffix("/tts") {
            if path.isEmpty || path == "/" {
                url.append(path: "v1/audio/speech")
            } else if path.hasSuffix("/v1") || path.hasSuffix("/v1/") {
                url.append(path: "audio/speech")
            }
        }
        return url
    }

    var isCustomAPIReady: Bool {
        mode == .customAPI && resolvedSpeechURL != nil && !customVoice.isEmpty
    }

    var isDefault: Bool {
        mode == .onDevice && preset == .auto && voiceIdentifier.isEmpty
            && abs(speechRate - 1.0) < 0.01 && abs(pitch - 1.0) < 0.01
    }

    func summaryLabel(resolvedVoiceName: String? = nil) -> String {
        if mode == .customAPI {
            if !customVoice.isEmpty {
                let shortVoice = customVoice.split(separator: ":").last.map(String.init) ?? customVoice
                return "自定义音色 · \(shortVoice)"
            }
            return "自定义音色（待配置）"
        }
        if let name = resolvedVoiceName, !name.isEmpty, !voiceIdentifier.isEmpty {
            return "\(name) · 音调 \(String(format: "%.2f", pitch))×"
        }
        if isDefault {
            return "默认自然"
        }
        return "\(preset.title) · 音调 \(String(format: "%.2f", pitch))×"
    }
}

struct Persona: Codable, Identifiable, Hashable, Sendable {
    var id = UUID()
    var name = ""
    var background = ""
    var personality = ""
    var languageStyle = ""
    var relationships = ""
    var worldview = ""
    var instructions = ""
    var memory = ""
    var greeting = ""

    var avatarSymbol: String?
    var bio: String?
    var presetID: String?
    var preferredModelRef: String?
    var preferredModelSource: ReplySource?
    var identityID: UUID?
    /// 角色照片（对齐 Android `roles.avatarUri`，但存 `AttachmentStore` 文件名而非路径）。
    /// nil = 没有照片，显示 `avatarSymbol` / 默认 SF Symbol。
    var avatar: ImageAttachment?
    /// 角色专属语音通话音色定制配置（Optional，旧 chat.json 缺键解码为 nil）。
    var voiceProfile: PersonaVoiceProfile?
    /// 生成时使用的系统提示词覆盖（**不持久化**，见 `CodingKeys`）。
    ///
    /// 由 `ChatStore.personaForGeneration` 用 `PromptComposer.system` 的结果填充，
    /// 让朋友圈/悄悄话等既有调用点拿到的 `systemPrompt` 与聊天请求完全一致；
    /// 不写入 `chat.json`，避免把「某个预设组合出来的成品」误存成角色字段。
    var systemPromptOverride: String?

    /// 内置 Luma 助手。
    ///
    /// `greeting` 为空对齐 Android `domain/Role.kt` 默认角色 `Role.greeting = ""`：
    /// 默认 Luma 不会自动开场，进入空会话时展示欢迎页（P2-2 `ChatWelcome`）。
    static let assistant = Persona(
        id: UUID(uuidString: "00000000-0000-0000-0000-000000000002")!,
        name: Edition.assistantName,
        instructions: Edition.assistantInstructions
    )

    /// 手工列出的持久字段：`systemPromptOverride` 只在内存里生效，
    /// 既不写入旧 chat.json，也不会从旧数据里读出来。
    private enum CodingKeys: String, CodingKey {
        case id, name, background, personality, languageStyle, relationships, worldview
        case instructions, memory, greeting
        case avatarSymbol, bio, presetID, preferredModelRef, preferredModelSource, identityID, avatar, voiceProfile
    }

    var systemPrompt: String {
        if let systemPromptOverride, !systemPromptOverride.isEmpty { return systemPromptOverride }
        let fields = [
            ("人物背景", background), ("性格", personality), ("语言风格", languageStyle),
            ("人物关系", relationships), ("世界观", worldview), ("补充设定", instructions),
            ("角色记忆", memory)
        ]
        let profile = fields.compactMap { label, value -> String? in
            let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
            return text.isEmpty ? nil : "\(label)：\(text)"
        }
        return (["当前角色是「\(name)」。请以该角色的口吻和立场回应。"] + profile + [
            "紧扣用户最新的问题。涉及真实世界的事实时，依据不足就说明不确定。"
        ]).joined(separator: "\n")
    }
}

/// 可复用的提示词预设（对齐 Android `domain/Role.kt` 的 `PromptPreset`）。
///
/// - 角色只保存 `Persona.presetID`（UUID 字符串），预设内容在请求时由
///   `PromptComposer` 注入，不再复制进角色字段。
/// - 内置预设使用 `PersonaPresets` 里的固定 UUID，保证播种、恢复默认与
///   角色引用在多次启动之间稳定。
/// - `isBuiltin` 只表示来源（用于 UI 标签与「恢复默认」），内置预设仍可编辑/删除
///   （Android 语义）；删除后下次启动会像 Android `ensureDefaults` 一样补回。
struct PromptPreset: Codable, Identifiable, Hashable, Sendable {
    var id = UUID()
    var title = ""
    var content = ""
    var isBuiltin = false
}

enum PortableProfileJSON {
    private struct Role: Codable {
        var name: String?
        var background: String?
        var personality: String?
        var languageStyle: String?
        var relationships: String?
        var worldview: String?
        var systemPrompt: String?
        var memory: String?
        var greeting: String?
        var bio: String?
        // Android expects an avatar URI, which points to an app-local file on the originating device.
        var avatarUri: String?

        init(_ persona: Persona) {
            name = persona.name
            background = persona.background
            personality = persona.personality
            languageStyle = persona.languageStyle
            relationships = persona.relationships
            worldview = persona.worldview
            systemPrompt = persona.instructions
            memory = persona.memory
            greeting = persona.greeting
            bio = persona.bio
            avatarUri = ""
        }

        var persona: Persona? {
            let name = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !name.isEmpty else { return nil }
            return Persona(name: String(name.prefix(48)), background: background ?? "",
                           personality: personality ?? "", languageStyle: languageStyle ?? "",
                           relationships: relationships ?? "", worldview: worldview ?? "",
                           instructions: systemPrompt ?? "", memory: memory ?? "",
                           greeting: greeting ?? "", bio: bio)
        }
    }

    private struct Preset: Codable {
        var title: String?
        var content: String?
        var isBuiltin: Bool?

        init(_ preset: PromptPreset) {
            title = preset.title
            content = preset.content
            isBuiltin = preset.isBuiltin
        }

        var preset: PromptPreset? {
            let title = (title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let content = content ?? ""
            guard !title.isEmpty || !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
            return PromptPreset(title: title.isEmpty ? "导入的预设" : String(title.prefix(48)), content: content)
        }
    }

    private struct RolesFile: Encodable {
        let schema = "luma.roles"
        let version = 1
        let roles: [Role]
    }

    private struct PresetsFile: Encodable {
        let schema = "luma.prompt_presets"
        let version = 1
        let presets: [Preset]
    }

    enum Failure: LocalizedError {
        case invalid
        var errorDescription: String? { "文件格式不正确，或没有可导入的内容。" }
    }

    static func exportRoles(_ roles: [Persona]) throws -> Data {
        try encode(RolesFile(roles: roles.map(Role.init)))
    }

    static func exportPresets(_ presets: [PromptPreset]) throws -> Data {
        try encode(PresetsFile(presets: presets.map(Preset.init)))
    }

    static func importRoles(_ data: Data) throws -> [Persona] {
        let roles = try decode(Role.self, from: data, key: "roles", schema: "luma.roles").compactMap(\.persona)
        guard !roles.isEmpty else { throw Failure.invalid }
        return roles
    }

    static func importPresets(_ data: Data) throws -> [PromptPreset] {
        let presets = try decode(Preset.self, from: data, key: "presets", schema: "luma.prompt_presets")
            .compactMap(\.preset)
        guard !presets.isEmpty else { throw Failure.invalid }
        return presets
    }

    private static func encode<T: Encodable>(_ value: T) throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
        return try encoder.encode(value)
    }

    private static func decode<T: Decodable>(_ type: T.Type, from data: Data, key: String, schema: String) throws -> [T] {
        let root = try JSONSerialization.jsonObject(with: data)
        if let object = root as? [String: Any] {
            if let declared = object["schema"] as? String, declared != schema { throw Failure.invalid }
            if let items = object[key] {
                guard let array = items as? [Any] else { throw Failure.invalid }
                return try JSONDecoder().decode([T].self, from: JSONSerialization.data(withJSONObject: array))
            }
            return [try JSONDecoder().decode(type, from: data)]
        }
        guard root is [Any] else { throw Failure.invalid }
        return try JSONDecoder().decode([T].self, from: data)
    }
}

struct ChatMessage: Codable, Identifiable, Hashable, Sendable {
    enum Role: String, Codable, Sendable { case user, assistant }

    var id = UUID()
    var role: Role
    var text: String

    var createdAt: Date?
    var thinking: String?
    var thinkingProvider: DisplayedThinkingProvider?
    var attachments: [ImageAttachment]?
    var regeneratedFrom: ChatMessage.ID?
    var localOnly: Bool?
    var sentFromSiri: Bool?
    /// Stable delivery key: a scheduled message is never appended twice after a crash.
    var scheduledMessageID: UUID?
    /// Date the user revised this locally; optional for existing chat.json records.
    var editedAt: Date?
    /// 请求失败后落库的错误气泡（对齐 Android `isError`）；Optional 保证旧 chat.json 可读。
    var isError: Bool?
    /// false 表示未完成（用户停止 / 失败但保留了半段）；nil 视为完整。
    var isComplete: Bool?
    /// 本机消息回应。旧聊天记录中此字段为空。
    var tapback: String?
    /// 自定义位置卡片（Optional 兼容旧 chat.json）。
    var locationCard: LocationCardPayload?
    /// 续火花互动卡片（Optional 兼容旧 chat.json）。
    var sparkCard: SparkCardPayload?
    /// 发送前本机隐私检查的结果（Optional 兼容旧 chat.json）。
    /// 存在即表示这条消息已按「敏感信息不出设备」处理，云端历史必须过滤。
    var localPrivacy: LocalPrivacyNote?

    var failed: Bool { isError == true }
    var stopped: Bool { isComplete == false }
}

/// 请求历史过滤（对齐 Android `ChatViewModel.kt:715-733` 的 `modelHistory(cloud)` + seed 过滤）。
///
/// 规则：
/// 1. 去掉正文空白的消息（Android `.filter { content.isNotBlank() }`）；
///    **例外**：最新一条 user 消息带附件时即使正文为空也保留——它是本轮云端图片请求的
///    载体（`ChatStore.send` 正常路径已补「[图片]」占位，这里兜住直接调用请求层的场景）；
/// 2. 保留全部 user 消息；assistant 只保留完整且非错误的消息
///    （未完成半段 / 错误气泡不进入历史，对应 Android seed 的 `isComplete && !isError`）；
/// 3. 云端请求去掉 `localOnly`（仅本机语音）消息；本地请求保留；
/// 4. 保持原顺序；过滤后开头的 assistant 由请求层既有的 `drop(while:)` 处理（不重复）。
enum ChatHistory {
    static func forRequest(_ messages: [ChatMessage], cloud: Bool) -> [ChatMessage] {
        let latestUser = messages.last { $0.role == .user }
        return messages.filter { message in
            if cloud && (message.localOnly == true || message.localPrivacy != nil) { return false }
            if message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                let keepsCurrentTurnImage = message.role == .user
                    && message.id == latestUser?.id
                    && !(message.attachments ?? []).isEmpty
                guard keepsCurrentTurnImage else { return false }
            }
            guard message.role == .assistant else { return true }
            return message.isComplete != false && message.isError != true
        }
    }
}

// MARK: - 发送前本机敏感信息检测（隐私策略）

/// 会触发「不上云」的敏感信息种类，顺序与严重度对齐 Android 竞赛版 `PrivacyGuard.SensitiveKind`。
enum SensitiveInfoKind: String, Codable, CaseIterable, Hashable, Sendable {
    case idCard, bankCard, apiKey, password, address, phone, email

    /// 中文源文案（界面通过 `l10n.t(title)` 取当前语言）。
    var title: String {
        switch self {
        case .idCard: "身份证号"
        case .bankCard: "银行卡号"
        case .apiKey: "API 密钥"
        case .password: "密码"
        case .address: "住址"
        case .phone: "手机号"
        case .email: "邮箱"
        }
    }

    var severity: Int {
        switch self {
        case .idCard, .bankCard, .apiKey, .password: 3
        case .address: 2
        case .phone, .email: 1
        }
    }
}

/// 一次本机检测的统计结果。
///
/// 只保留「命中哪些种类、各几处」，不保留原文片段，避免敏感值被额外复制或写入日志。
struct SensitiveInfoScan: Equatable, Sendable {
    var counts: [SensitiveInfoKind: Int] = [:]

    var total: Int { counts.values.reduce(0, +) }
    var hasSensitive: Bool { total > 0 }

    /// 按 `SensitiveInfoKind.allCases` 的固定顺序返回命中种类。
    var kinds: [SensitiveInfoKind] {
        SensitiveInfoKind.allCases.filter { counts[$0, default: 0] > 0 }
    }

    static let clean = SensitiveInfoScan()
}

/// 一条用户消息的隐私处理结果（Optional 持久化字段）。
struct LocalPrivacyNote: Codable, Hashable, Sendable {
    /// 命中的敏感信息种类。
    var kinds: [SensitiveInfoKind]
    /// 原路由是云端、本次自动改用本地模型时为 true。
    var rerouted: Bool = false
    /// 实际处理这条消息的本地模型名称。
    var localModelName: String?
}

/// 本机（端侧）敏感信息检测。
///
/// 设计取舍与 Android 竞赛版 `PrivacyGuard` 一致：
/// - 确定性正则 + 关键词，不联网、不向云端发送用于判定的内容，便于复现与测试；
/// - 只识别格式明确的高危形态，宁可漏报也不大面积误伤正常对话；
/// - 检测结果只用于选路，不做脱敏：命中后整条请求直接改走本地模型。
enum SensitiveInfoDetector {
    private struct Rule {
        let kind: SensitiveInfoKind
        let regex: NSRegularExpression
        let group: Int
    }

    private static let rules: [Rule] = {
        func make(_ kind: SensitiveInfoKind, _ pattern: String, group: Int = 0,
                  options: NSRegularExpression.Options = []) -> Rule? {
            guard let regex = try? NSRegularExpression(pattern: pattern, options: options) else { return nil }
            return Rule(kind: kind, regex: regex, group: group)
        }
        return [
            make(.idCard, #"(?<![0-9A-Za-z])[1-9]\d{5}(?:18|19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[\dXx](?![0-9A-Za-z])"#),
            make(.bankCard, #"(?<!\d)62\d{14,17}(?!\d)"#),
            make(.apiKey, #"\bsk-[A-Za-z0-9_-]{16,}\b|\bAKIA[0-9A-Z]{16}\b|\bghp_[A-Za-z0-9]{20,}\b|\bxai-[A-Za-z0-9]{20,}\b|\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{5,}"#),
            // 密码只命中「密码 / 口令 / password」后面的取值，保留句子其余部分供模型理解上下文。
            make(.password, #"(?:密码|口令|password|passwd|pwd)\s*[:：=是为]\s*([^\s，,。；;、]{4,})"#,
                 group: 1, options: [.caseInsensitive]),
            // 形如「…省XX市XX区XX路 88 号 3 单元」；省 / 自治区可省略（直辖市）。
            make(.address, #"(?:[\u4e00-\u9fa5]{2,8}(?:省|自治区))?[\u4e00-\u9fa5]{1,8}市[\u4e00-\u9fa5]{1,8}(?:区|县|旗)[\u4e00-\u9fa5]{1,12}(?:路|街|大道|巷|胡同)[\u4e00-\u9fa5A-Za-z0-9 ]{1,15}号(?:[\u4e00-\u9fa5A-Za-z0-9 ]{0,10}(?:小区|花园|公寓|栋|幢|单元|室|楼))?"#),
            make(.phone, #"(?<!\d)(?:\+?86[- ]?)?1[3-9]\d{9}(?!\d)"#),
            make(.email, #"(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}(?![A-Za-z])"#),
        ].compactMap { $0 }
    }()

    /// 扫描一段文本并返回保留后的命中区间与原文片段（供 `PrivacyGuard` 脱敏复用，不落盘）。
    static func matches(in text: String) -> [(kind: SensitiveInfoKind, range: NSRange, value: String)] {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        let ns = text as NSString
        var found: [(kind: SensitiveInfoKind, range: NSRange)] = []
        for rule in rules {
            var searchFrom = 0
            while searchFrom <= ns.length {
                let window = NSRange(location: searchFrom, length: ns.length - searchFrom)
                guard let match = rule.regex.firstMatch(in: text, options: [], range: window) else { break }
                let target = match.range(at: rule.group)
                if target.location != NSNotFound, target.length > 0 {
                    found.append((rule.kind, target))
                }
                let next = match.range.location + max(match.range.length, 1)
                if next <= searchFrom { break }
                searchFrom = next
            }
        }
        // 高严重度优先保留；与已保留区间重叠的低位命中丢弃，避免同一片段被重复计数或占位符嵌套。
        var kept: [(kind: SensitiveInfoKind, range: NSRange)] = []
        for candidate in found.sorted(by: {
            $0.kind.severity != $1.kind.severity
                ? $0.kind.severity > $1.kind.severity
                : $0.range.location < $1.range.location
        }) {
            if kept.allSatisfy({ NSIntersectionRange($0.range, candidate.range).length == 0 }) {
                kept.append(candidate)
            }
        }
        return kept
            .sorted { $0.range.location < $1.range.location }
            .map { ($0.kind, $0.range, ns.substring(with: $0.range)) }
    }

    /// 扫描一段文本；命中按出现位置排序，重叠的低严重度命中被丢弃（与 Android 一致）。
    static func scan(_ text: String) -> SensitiveInfoScan {
        let kept = matches(in: text)
        guard !kept.isEmpty else { return .clean }
        var counts: [SensitiveInfoKind: Int] = [:]
        for match in kept { counts[match.kind, default: 0] += 1 }
        return SensitiveInfoScan(counts: counts)
    }
}

/// 生成失败的用户可见文案（对齐 Android `ChatViewModel.friendlyError`
/// 与 `CloudChatClient.friendlyHttpError`）。
///
/// 纯逻辑、无平台依赖，放在这里让 `ios/scripts/verify.sh` 的离线逻辑测试覆盖。
enum ChatErrorText {
    /// API 密钥出现在错误响应体里时的替换文本（对齐 Android `redactKey`）。
    static let redaction = "[redacted]"

    /// 本地推理失败：把英文/底层错误归一成用户可读的中文。
    static func friendlyLocal(_ raw: String) -> String {
        let lower = raw.lowercased()
        if lower.contains("memory") || lower.contains("alloc") {
            return "内存不足，生成中断。请关闭其他应用或换用更小的模型。"
        }
        if lower.contains("token") || lower.contains("context") || lower.contains("kv cache") {
            return "上下文已超出模型的容量，请清空对话或缩短输入后重试。"
        }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "生成失败，请重试。" }
        return "生成失败：" + String(trimmed.prefix(200))
    }

    /// 云端 HTTP 失败：状态码 → Android 同款英文提示，附（脱敏后的）响应体摘要。
    static func friendlyHTTP(status: Int, body: String?, apiKey: String = "") -> String {
        let generic = httpGeneric(status)
        guard let summary = bodySummary(body, apiKey: apiKey) else { return generic }
        return "\(generic): \(summary)"
    }

    /// 状态码对应的固定提示（逐字对齐 Android `friendlyHttpError`）。
    static func httpGeneric(_ status: Int) -> String {
        switch status {
        case 401: return "API key invalid or unauthorized"
        case 403: return "Access to this model is forbidden"
        case 404: return "Endpoint or model not found"
        case 429: return "Rate limit or quota exceeded"
        case 300...399: return "Redirect refused; credentials will not be forwarded"
        case 500...599: return "Service error (\(status))"
        default: return "HTTP \(status)"
        }
    }

    /// 从响应体提取可展示摘要：优先 JSON 的 `error.message`，其次 `message` / `error` 字符串，
    /// 否则用纯文本；去掉换行与控制字符、截断 240 字、把调用方传入的 API key 替换为 `[redacted]`。
    static func bodySummary(_ body: String?, apiKey: String = "") -> String? {
        guard let body else { return nil }
        var summary = jsonMessage(body) ?? body
        summary = summary
            .replacingOccurrences(of: "\r", with: " ")
            .replacingOccurrences(of: "\n", with: " ")
            .components(separatedBy: .controlCharacters)
            .joined(separator: " ")
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if !key.isEmpty { summary = summary.replacingOccurrences(of: key, with: redaction) }
        summary = summary.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !summary.isEmpty else { return nil }
        return String(summary.prefix(240))
    }

    private static func jsonMessage(_ body: String) -> String? {
        guard let data = body.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        if let error = object["error"] as? [String: Any],
           let message = error["message"] as? String, !message.isEmpty { return message }
        if let message = object["message"] as? String, !message.isEmpty { return message }
        if let error = object["error"] as? String, !error.isEmpty { return error }
        return nil
    }
}

/// 本地模型图片消息策略（对齐 Android `ChatViewModel.kt:715-733`）。
///
/// - 云端多模态：请求层直接携带图片内容（`CloudChat` 现有逻辑），本策略不参与；
/// - LiteRT-LM：已有视觉能力，`supportsVision == true` 时原样直传；
/// - GGUF 等纯文本本地接口：允许挂附件（C3 不再拒绝），把「无法看图」的占位提示
///   注入到最新一条带附件的 user 消息正文前面，并保持幂等（重复应用不重复注入）。
///   正文为空的情况已在 `ChatStore.send` 里用「[图片]」占位，这里只负责注入前缀。
enum LocalImagePolicy {
    /// 逐字对齐 Android ChatViewModel 的本地图片占位提示。
    static let unsupportedPlaceholder =
        "（本地接口不支持读取图片。请明确说明无法看图，不要猜测图片中的任何内容）"

    /// 给带图片的正文加前缀；没有图片时原样返回，已注入过时不重复。
    static func promptText(_ text: String, hasImages: Bool) -> String {
        guard hasImages, !text.hasPrefix(unsupportedPlaceholder) else { return text }
        return unsupportedPlaceholder + "\n" + text
    }

    /// `supportsVision == true`（LiteRT）原样返回；否则只改最后一条带附件的 user 消息。
    static func applying(_ messages: [ChatMessage], supportsVision: Bool) -> [ChatMessage] {
        guard !supportsVision,
              let index = messages.lastIndex(where: {
                  $0.role == .user && !($0.attachments ?? []).isEmpty
              }) else { return messages }
        var updated = messages
        updated[index].text = promptText(updated[index].text,
                                         hasImages: !(updated[index].attachments ?? []).isEmpty)
        return updated
    }
}

/// 本地上下文窗口裁剪（对齐 Android `LiteRtLmEngineManager.trimSeedMessages`，P1-4）。
///
/// 纯逻辑、无平台依赖，放在 `ChatModels.swift` 里让 `ios/scripts/verify.sh`
/// 的离线逻辑测试可以直接覆盖；`LocalInference` / `LiteRTInference` 在套
/// chat template 或发请求前都会先调用它。
///
/// 规则（与 Android 一致）：
/// 1. 从最新一条往回累计估算字符数（`text.count + 8` 近似消息模板开销）；
/// 2. 预算 = `max(1024, maxContextTokens) * charsPerToken`，并扣除系统提示词预留；
/// 3. 至少保留最新一条（即使单条就超预算），保留的是连续后缀；
/// 4. 丢弃开头连续的 assistant，保证历史以 user 开头（避免模型以 assistant 开头续写）。
enum ContextWindow {
    /// Android 使用 1.6 字符/token 的粗略换算。
    static let defaultCharsPerToken = 1.6
    /// 每条消息的固定模板开销（对齐 Android `estimated = text.length + 8`）。
    static let messageOverhead = 8

    static func trim(_ messages: [ChatMessage], maxContextTokens: Int,
                     charsPerToken: Double = ContextWindow.defaultCharsPerToken,
                     reservedSystemChars: Int = 0) -> [ChatMessage] {
        guard !messages.isEmpty else { return [] }
        let perToken = charsPerToken > 0 ? charsPerToken : ContextWindow.defaultCharsPerToken
        let budget = max(0, Int(Double(max(1024, maxContextTokens)) * perToken)
                            - max(0, reservedSystemChars))
        var used = 0
        var keptReversed: [ChatMessage] = []
        for message in messages.reversed() {
            let estimated = message.text.count + ContextWindow.messageOverhead
            if !keptReversed.isEmpty && used + estimated > budget { break }
            keptReversed.append(message)
            used += estimated
        }
        return Array(keptReversed.reversed().drop(while: { $0.role == .assistant }))
    }
}

struct Conversation: Codable, Identifiable, Sendable {
    var id = UUID()
    var personaID: Persona.ID
    var messages: [ChatMessage] = []
    var updatedAt = Date()

    var identityID: UUID?
    var isPinned: Bool?
    var isUnread: Bool?
    /// 思维连接短期引导状态（按会话持久化，Optional 兼容旧 chat.json）。
    var thoughtLink: ThoughtLinkState?
    /// 续火花状态（按身份 × 角色 × 会话持久化，Optional 兼容旧 chat.json）。
    var sparkState: ConversationSparkState?

    var title: String {
        let first = messages.first { $0.role == .user }?.text ?? "新对话"
        return String(first.prefix(36))
    }
}

enum CloudProviderPreset: String, Codable, CaseIterable, Identifiable, Sendable {
    case openAI = "openai", anthropic, deepSeek = "deepseek", zhipu, moonshot, qwen, doubao
    case hunyuan, minimax
    case arkAgentPlan = "ark_agent_plan", arkCodingPlan = "ark_coding_plan", ernie, spark, custom

    var id: Self { self }

    var defaults: (name: String, baseURL: String, models: [String]) {
        let arkModels = ["doubao-seed-2.1-pro", "doubao-seed-2.1-lite", "doubao-seed-2.0-mini",
                         "doubao-seed-evolving", "deepseek-v4.1-flash", "deepseek-v4-pro",
                         "glm-5.3", "kimi-k3.1-pro", "ark-code-latest"]
        switch self {
        case .openAI: return ("OpenAI", "https://api.openai.com/v1", ["gpt-6-luna"])
        case .anthropic:
            return ("Anthropic (Claude)", "https://api.anthropic.com/v1",
                    ["claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"])
        case .deepSeek: return ("DeepSeek", "https://api.deepseek.com/v1", ["deepseek-flash", "deepseek-v4-pro"])
        case .zhipu:
            return ("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4",
                    ["glm-5.3", "glm-5.3-flash", "glm-5.2"])
        case .moonshot:
            return ("Kimi (月之暗面)", "https://api.moonshot.cn/v1",
                    ["kimi-k3", "kimi-k2.6", "kimi-k2.7-code-highspeed"])
        case .qwen:
            return ("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1",
                    ["qwen-plus", "qwen4-max", "qwen3.8-max", "qwen3.7-plus", "qwen3.8-flash", "qwen-flash"])
        case .hunyuan:
            return ("腾讯混元", "https://api.hunyuan.cloud.tencent.com/v1",
                    ["hunyuan-a13b", "hunyuan-turbo"])
        case .minimax:
            return ("MiniMax", "https://api.minimax.cn/v1",
                    ["MiniMax-M3", "MiniMax-M2.7", "MiniMax-M2.7-highspeed", "MiniMax-M2.5"])
        case .doubao: return ("豆包 (火山方舟)", "https://ark.cn-beijing.volces.com/api/v3", ["doubao-seed-2-1-pro-260915"])
        case .arkAgentPlan: return ("Ark Agent Plan", "https://ark.cn-beijing.volces.com/api/plan/v3", arkModels)
        case .arkCodingPlan:
            return ("Ark Coding Plan", "https://ark.cn-beijing.volces.com/api/coding/v3",
                    ["ark-code-latest"] + arkModels.dropLast())
        case .ernie: return ("文心一言 (千帆 v2)", "https://qianfan.baidubce.com/v2", ["ernie-4.0-8k-latest"])
        case .spark: return ("讯飞星火", "https://spark-api-open.xf-yun.com/v1", ["generalv3.5"])
        case .custom: return ("自定义", "", [])
        }
    }

    var hint: String? {
        switch self {
        case .spark: "密钥按 APIKey:APISecret 格式填写。"
        case .arkAgentPlan, .arkCodingPlan: "套餐与普通 API 的密钥和地址分别保存，请按服务商允许的用途使用。"
        default: nil
        }
    }
}

enum DisplayedThinkingProvider: String, Codable, Sendable {
    case deepSeek
    case claudeSummary
    case apiReasoning

    var title: String {
        switch self {
        case .deepSeek: "DeepSeek 思考过程"
        case .claudeSummary: "Claude 思考摘要"
        case .apiReasoning: "模型思考过程"
        }
    }
}

struct Connection: Codable, Identifiable, Hashable, Sendable {
    enum ProtocolKind: String, Codable, CaseIterable, Identifiable, Sendable {
        case chatCompletions, anthropic

        var id: Self { self }
        var title: String {
            switch self {
            case .chatCompletions: "OpenAI 兼容"
            case .anthropic: "Anthropic Messages"
            }
        }
    }

    var id = UUID()
    var name = ""
    var kind: ProtocolKind = .chatCompletions
    var baseURL = ""
    var model = ""
    var preset: CloudProviderPreset?

    var temperature: Double?
    var maxTokens: Int?
    var topP: Double?
    var lastTestMessage: String?
    // 保留旧版按身份保存的字段，连接现在由所有身份共享。
    var identityID: UUID?

    var requiresKey: Bool { kind == .anthropic || (preset ?? .custom) != .custom }

    var displayedThinkingProvider: DisplayedThinkingProvider? {
        let host = endpoint?.host?.lowercased()
        if kind == .chatCompletions, host == "api.deepseek.com",
           ["deepseek-reasoner", "deepseek-flash", "deepseek-v4-pro"].contains(model) {
            return .deepSeek
        }
        if kind == .anthropic, host == "api.anthropic.com" {
            let adaptive = ["claude-sonnet-4-6", "claude-opus-4-6", "claude-opus-4-7", "claude-opus-4-8",
                            "claude-sonnet-5", "claude-opus-5", "claude-fable-5", "claude-mythos-5"]
            if adaptive.contains(where: { model == $0 || model.hasPrefix($0 + "-") }) {
                return .claudeSummary
            }
        }
        // 兼容的云端网关也可能返回 reasoning_content / thinking_delta。
        // 只在服务端确实发送思考字段后展示；不会生成或推断未提供的内容。
        return .apiReasoning
    }

    var supportsThinkingSwitch: Bool {
        switch preset {
        case .deepSeek: ["deepseek-flash", "deepseek-v4-pro"].contains(model)
        case .doubao: model.hasPrefix("doubao-seed")
        case .arkAgentPlan, .arkCodingPlan: model.hasPrefix("doubao-seed") || model.hasPrefix("deepseek-")
        default: false
        }
    }

    var endpoint: URL? {
        guard var parts = URLComponents(string: baseURL.trimmingCharacters(in: .whitespacesAndNewlines)),
              parts.scheme?.lowercased() == "https",
              let host = parts.host, !host.isEmpty,
              parts.user == nil, parts.password == nil,
              parts.query == nil, parts.fragment == nil else { return nil }

        let suffix = kind == .anthropic ? "/messages" : "/chat/completions"
        let basePath = parts.percentEncodedPath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let root = basePath.isEmpty ? "" : "/" + basePath
        parts.percentEncodedPath = root.hasSuffix(suffix) ? root : root + suffix
        return parts.url
    }

    /// 已知的 QA echo 服务（mock 验收服务），永远不是真正的聊天模型
    /// （对齐 Android `CloudSettings.isTestService`）。
    ///
    /// 该服务只用于验收脚本回显请求，不能用于正常聊天；`ChatStore` 在解析云端目标、
    /// 自动朋友圈生成时都会拒绝它。`endpoint` 已做 HTTPS / 结构校验，这里复用其结果。
    var isTestService: Bool {
        guard let endpoint,
              ["10.0.2.2", "127.0.0.1", "localhost"].contains(endpoint.host?.lowercased() ?? ""),
              endpoint.port == 8099 else { return false }
        return model.hasPrefix("mock-")
    }
}

/// Queue item for future outgoing role messages.
struct ScheduledRoleMessage: Codable, Identifiable, Sendable {
    enum Status: String, Codable, Sendable { case pending, sending, sent, cancelled, failed }
    var id = UUID()
    var roleID: Persona.ID
    var text: String
    var scheduledAt: Date
    var createdAt = Date()
    var status: Status = .pending
    var sentConversationID: UUID?
    var errorMessage: String?
    var attachments: [ImageAttachment]?
    var lastAttemptAt: Date?
    var nextAttemptAt: Date?
    var retryCount: Int?
}

struct ChatData: Codable, Sendable {
    var personas: [Persona] = [.assistant]
    var conversations: [Conversation] = []
    var connections: [Connection] = []
    var activeConnectionID: Connection.ID?
    // Optional fields keep existing chat.json files readable.
    var localModels: [LocalModel]?
    var activeLocalModelID: LocalModel.ID?
    var replySource: ReplySource?

    var schemaVersion: Int?
    var identityID: UUID?
    var migratedIdentityIDs: [UUID]?
    var whispers: [Whisper]?
    var worlds: [StoryWorld]?
    var membership: MembershipLevel?
    var redeemedCodeDigests: Set<String>?
    var autoMoments: Bool?
    var momentPrompt: String?
    var momentOneShotPrompt: String?
    /// 提示词预设（共享配置，随 library 的 chat.json 持久化；Optional 兼容旧数据）。
    var presets: [PromptPreset]?
    /// 独立记忆条目（按身份的 chat.json 持久化；Optional 兼容旧数据）。
    /// 旧档没有 memories 键时解码为 nil，既有 `Persona.memory` 完全保留。
    var memories: [MemoryEntry]?
    var memorySummarySettings: MemorySummarySettings?
    /// AI 主动来电配置与计划表（随 library 的 chat.json 持久化；Optional 兼容旧数据）。
    var incomingCallSettings: IncomingCallSettings?
    var incomingCallPlans: [IncomingCallPlan]?
    /// 本地模型 Token 用量统计（随 library 的 chat.json 持久化；Optional 兼容旧数据）。
    var localTokenStats: [LocalModelTokenStats]?
    /// 批次 B：帮助我回复 / 续火花 / 思维连接默认轮数设置（Optional 兼容旧数据）。
    var replyAssistSettings: ReplyAssistSettings?
    var sparkEnabled: Bool?
    var sparkReminderEnabled: Bool?
    var defaultThoughtLinkTurns: Int?
    /// 批次 C：多角色 AI 群聊（IOS-QA-28，按身份持久化；Optional 兼容旧数据）。
    var groupConversations: [GroupConversation]?
    /// 批次 C2：TA 的手机（IOS-QA-29～31，按身份与角色隔离持久化；Optional 兼容旧数据）。
    var virtualPhones: [VirtualPhoneBox]?
    var virtualPhoneSettings: VirtualPhoneSettings?
    var scheduledRoleMessages: [ScheduledRoleMessage]?
    /// 批次 E：朋友圈角色自动点赞策略（IOS-QA-22 §5；Optional 兼容旧数据）。
    var autoRoleLikeSettings: AutoRoleLikeSettings?
    /// 竞赛版：端云协同与隐私策略设置（随 library 共享；Optional 兼容旧数据）。
    var edgeCloudSettings: EdgeCloudSettings?
}

enum MembershipLevel: String, Codable, CaseIterable, Identifiable, Sendable {
    case free, member, pro

    var id: Self { self }
    var title: String {
        switch self {
        case .free: "普通"
        case .member: "会员"
        case .pro: "PRO"
        }
    }

    var allowsAutoMoments: Bool { self != .free }
    var allowsCustomMomentPrompt: Bool { self == .pro }
    var allowsMemoryExport: Bool { self == .pro }
    var allowsEditingAutomaticMemory: Bool { self == .pro }
}

struct Whisper: Codable, Identifiable, Sendable {
    var id = UUID()
    let personaID: Persona.ID
    let text: String
    var createdAt = Date()
}

struct StoryWorld: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var title = ""
    var summary = ""
    var personaIDs: Set<Persona.ID> = []
    /// 世界观内角色之间的显式关系（Optional 兼容旧 chat.json）。
    var relationships: [WorldRelationship]?
    /// 世界观内角色群组与成员关系（Optional 兼容旧 chat.json）。
    var groups: [WorldGroup]?
}

/// Holds partial reasoning delimiters between streamed chunks.
///
/// `accept` 仍只返回「正文」，行为与逐字对齐 Android `AnswerTextFilter` 的版本一致；
/// 新增的 `thinking` 把标签内的推理原文累积下来，供 `ChatMessage.thinking` 保存与展示。
/// 云端结构化思考字段（`reasoning_content` / `thinking_delta`）由 `EventStream` 单独收集，
/// 两条来源在 `ChatStore` 里合并。
struct AnswerTextFilter {
    private static let tags = [
        "<think>": "</think>",
        "<thinking>": "</thinking>",
        "<reasoning>": "</reasoning>",
        "<|channel>thought": "<channel|>",
        "[THINK]": "[/THINK]"
    ]
    private var pending = ""
    private var closing: String?
    private let capturesThinking: Bool
    /// 目前累积到的思考过程原文（跨 chunk 保留）。
    private(set) var thinking = ""

    init(capturesThinking: Bool = true) {
        self.capturesThinking = capturesThinking
    }

    mutating func accept(_ chunk: String) -> String {
        var remaining = (pending + chunk)[...]
        pending = ""
        var answer = ""
        while !remaining.isEmpty {
            let candidates = closing.map { [$0] } ?? Array(Self.tags.keys)
            let marker = candidates.compactMap { tag in
                remaining.range(of: tag, options: .caseInsensitive).map { (tag, $0) }
            }.min { $0.1.lowerBound < $1.1.lowerBound }
            if let (tag, range) = marker {
                let before = String(remaining[..<range.lowerBound])
                if closing == nil {
                    answer += before
                    closing = Self.tags[tag]
                } else {
                    // 闭合标签之前的内容就是思考过程，不再丢弃。
                    if capturesThinking { thinking += before }
                    closing = nil
                }
                remaining = remaining[range.upperBound...]
            } else {
                let keep = candidates.map { tag in
                    (0..<tag.count).reversed().first { count in
                        count <= remaining.count &&
                            remaining.suffix(count).lowercased() == tag.prefix(count).lowercased()
                    } ?? 0
                }.max() ?? 0
                let emit = String(remaining.dropLast(keep))
                if closing == nil { answer += emit }
                else if capturesThinking { thinking += emit }
                pending = String(remaining.suffix(keep))
                break
            }
        }
        return answer
    }

    /// 收尾：未闭合的思考标签把剩余内容全部归入 thinking；正文尾部行为保持不变。
    /// 不清空 `thinking`，调用方读完再 `reset()`。
    mutating func finish() -> String {
        if closing != nil && capturesThinking {
            thinking += pending
        }
        let tail = closing == nil && pending.count == 1 ? pending : ""
        pending = ""
        closing = nil
        return tail
    }

    mutating func reset() { self = Self(capturesThinking: capturesThinking) }
}

/// 快捷回复的纯逻辑（对齐 Android `ChatViewModel.maybeGenerateQuickReplies` 与
/// `generateQuickReplies`）。放在 ChatModels 里是为了让 `ios/scripts/verify.sh`
/// 的离线逻辑测试能直接覆盖清洗与准入规则。
enum QuickReplies {
    /// Android 只在会话里「完成的、非错误 assistant 消息恰好 1 条」时才生成建议，
    /// 也就是开场白或首条 AI 回复之后；停止/失败产生的半段不计入。
    static func isEligible(_ messages: [ChatMessage]) -> Bool {
        let assistants = messages.filter {
            $0.role == .assistant && $0.isComplete != false && $0.isError != true
        }
        guard assistants.count == 1 else { return false }
        return !(assistants.first?.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
    }

    /// 先剔除未完成/错误 assistant 消息（Android `modelHistory` 的 isComplete && !isError），
    /// 再按来源过滤，最后取最近 6 条。
    static func history(_ messages: [ChatMessage], cloud: Bool) -> [ChatMessage] {
        var visible = messages.filter {
            $0.role == .user || ($0.isComplete != false && $0.isError != true)
        }
        if cloud { visible = visible.filter { $0.localOnly != true && $0.localPrivacy == nil } }
        return Array(visible.suffix(6))
    }

    /// 逐字对齐 Android ChatViewModel.kt:941-943 的 system 文本。
    static func systemPrompt(identityName: String, identityBio: String, personaName: String) -> String {
        let role = personaName.trimmingCharacters(in: .whitespacesAndNewlines)
        return "你是聊天的用户「\(identityName)」（\(identityBio)）。"
            + "根据角色（\(role.isEmpty ? "对方" : role)）最新的回复，给出 3 条用户接下来可以发送的消息。"
            + "要求：口语化、简短（不超过 25 个字）、贴合上下文与双方关系。"
            + "只输出 3 行，每行一条，不要编号、不要引号、不要任何解释。"
    }

    /// 逐行清洗模型输出，规则顺序与 Android `generateQuickReplies` 的尾部清洗一致。
    static func parse(_ raw: String) -> [String] {
        var results: [String] = []
        for rawLine in raw.split(whereSeparator: \.isNewline) {
            var line = String(rawLine).trimmingCharacters(in: .whitespacesAndNewlines)
            line = trimmingLeadingBullets(line)
            line = replacing(line, pattern: #"^[0-9０-９]+[.、．:：)]\s*"#)
            line = replacing(line, pattern: #"^\[[^\]]*\]\s*[:：]?\s*"#)
            line = replacing(line, pattern: #"^(选项|回复|用户)\s*[一二三0-9]?\s*[:：]?\s*"#)
            line = line.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty, !line.hasSuffix("："), !line.hasSuffix(":") else { continue }
            guard line.count <= 40, !results.contains(line) else { continue }
            results.append(line)
            if results.count == 3 { break }
        }
        return results
    }

    /// 与 Kotlin `trimStart('-', '*', '•')` 一致：只去行首的项目符号。
    static func trimmingLeadingBullets(_ text: String) -> String {
        var trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        while let first = trimmed.first, "-*•".contains(first) {
            trimmed.removeFirst()
        }
        return trimmed.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func replacing(_ text: String, pattern: String) -> String {
        text.replacingOccurrences(of: pattern, with: "", options: .regularExpression)
    }
}

/// 系统提示词统一构建（对齐 Android `domain/Role.kt` 的 `PromptComposer` 与
/// `ChatViewModel.runGeneration` 的拼接顺序）。
///
/// 固定顺序：
/// 系统规则 → 提示词预设 → 角色设定（人物背景/性格/语言风格/人物关系/世界观/角色补充设定）
/// → 角色记忆 → 当前对话的用户身份 → [云端] 回复原则 → 所属世界观 → 深度思考。
///
/// - 空字段 / 空块整段省略；预设里的 `{{char}}` / `{{user}}` 占位符先替换。
/// - `cloud == true` 时规则改用 Android `buildForCloud` 的回退文案，并在身份块之后、
///   世界观/深度思考之前追加 `# 回复原则`（顺序与 Android
///   `buildForCloud(...) + world + deepSuffix` 一致）。
/// - 深度思考与回复原则的文案与 Android `DEEP_THINKING_PROMPT` / `buildForCloud` 逐字一致。
///
/// 放在 `ChatModels.swift` 内：`ios/scripts/verify.sh` 的离线逻辑测试与 App 测试
/// 共用同一份纯逻辑，不新增 Swift 源文件。
enum PromptComposer {
    /// Android `PromptComposer.USER_NAME`：没有身份时 `{{user}}` 的占位名。
    static let userName = "用户"

    /// Android `PromptComposer.DEFAULT_RULES`：本地规则为空时的回退。
    /// 竞赛版按 `Edition` 切换为通用智能体助手（对齐 Android `COMPETITION_SYSTEM_PROMPT`）。
    static var defaultRules: String {
        Edition.isCompetition
            ? "You are Genn AI, a general-purpose AI assistant. Be accurate, concise and friendly."
            : "You are Luma, a helpful assistant running fully offline. Be accurate and friendly."
    }

    /// Android `LumaSettings.DEFAULT_SYSTEM_PROMPT`：被视为「未自定义」的旧默认规则。
    /// 竞赛版对齐 Android `COMPETITION_SYSTEM_PROMPT`。
    static var androidDefaultSystemPrompt: String {
        Edition.isCompetition
            ? "You are Genn AI, a general-purpose AI assistant. You may run on the user's device or through a " +
                "cloud model chosen by the app. Be accurate, concise and friendly; state uncertainty instead of " +
                "guessing. Reply in the same language as the user unless asked otherwise. " +
                "Use Markdown when it improves readability."
            : "You are Luma, a helpful AI assistant running fully offline on the user's phone. " +
                "Be accurate, concise and friendly. Reply in the same language as the user " +
                "unless asked otherwise. Use Markdown when it improves readability."
    }

    /// Android `PromptComposer.buildForCloud` 的云端回退规则（逐字一致；竞赛版为 Genn AI）。
    static var cloudFallbackRules: String {
        Edition.isCompetition
            ? "你是 Genn AI，一位通用型 AI 助手，准确、简洁、友好；不确定时如实说明。按用户当前使用的语言回复。"
            : "你是 Luma，一位准确、友好、简洁的 AI 助手。按用户当前使用的语言回复。"
    }

    /// Android `PromptComposer.buildForCloud` 追加的回复原则（逐字一致）。
    static let replyPrinciples = """
    # 回复原则
    紧扣用户最新的问题，不要无关续写或复读。涉及真实世界事实、用户经历或真实能力时，没有依据就明确说明不确定，不要编造。角色剧情可以虚构，但不要把虚构剧情当成真实事实。上下文若有乱码或复读，不要模仿这些异常回复。
    """

    /// Android `ChatViewModel.DEEP_THINKING_PROMPT`（逐字一致）。
    static let deepThinkingPrompt = """
    # 深度思考模式
    本次回答请先在心里进行逐步推理：仔细理解对方话语的表面意思与潜在情绪，权衡几种可能的回应方向后选择最合适的一种，再组织回答。回答本身保持自然、贴合角色，不要输出机械的分步推理清单或"思考过程"标签。
    """

    /// 支持 `{{char}}` / `{{user}}` 占位符，避免把角色名写死在预设里。
    /// 替换顺序与 Android 一致（先 `{{char}}` 再 `{{user}}`）。
    static func fill(_ content: String, persona: Persona?,
                     userName: String = PromptComposer.userName) -> String {
        let name = persona?.name ?? ""
        let character = name.isEmpty ? "角色" : name
        return content
            .replacingOccurrences(of: "{{char}}", with: character)
            .replacingOccurrences(of: "{{user}}", with: userName)
    }

    /// 构建一次生成要用的完整系统提示词。
    ///
    /// - Parameters:
    ///   - rules: 系统规则（对应 Android 的模型级/全局 system prompt）。传空串时使用 Android 默认规则；
    ///     云端模式下空串 / Android 旧默认 / `defaultRules` 都会回退成 `cloudFallbackRules`。
    ///   - preset: 角色绑定的提示词预设；`nil` 或内容为空时整块省略。
    ///   - world: 角色所属世界观；`nil` 或标题/简介都为空时整块省略。
    ///   - memories: 独立记忆条目；由 `MemoryScope.matching` 按身份 / 角色 / 世界观过滤后注入，
    ///     默认空数组让所有既有调用点保持原样。
    ///   - activeIdentityID: 当前身份，优先于 `identity?.id`（朋友圈等调用点可能不传身份）。
    static func system(
        rules: String,
        persona: Persona,
        preset: PromptPreset?,
        identity: Identity?,
        world: StoryWorld?,
        deepThinking: Bool,
        cloud: Bool,
        memories: [MemoryEntry] = [],
        activeIdentityID: UUID? = nil,
        worldPersonas: [Persona] = [],
        thoughtLink: ThoughtLinkState? = nil
    ) -> String {
        var blocks: [String] = [rulesBlock(rules, cloud: cloud)]

        if let preset {
            let content = preset.content.trimmingCharacters(in: .whitespacesAndNewlines)
            if !content.isEmpty {
                blocks.append("# 提示词预设（\(preset.title)）\n"
                              + fill(content, persona: persona, userName: identity?.name ?? userName))
            }
        }

        blocks.append(roleBlock(persona))

        let memory = persona.memory.trimmingCharacters(in: .whitespacesAndNewlines)
        if !memory.isEmpty { blocks.append("# 角色记忆\n" + memory) }

        // 独立记忆：先按身份 / 角色 / 世界观过滤，再注入；不匹配的整段省略。
        // 旧档的 Persona.memory 上面已经单独保留，不会被覆盖或重复。
        let scopeIdentity = activeIdentityID ?? identity?.id ?? Identity.defaultID
        let scoped = MemoryScope.matching(memories, identityID: scopeIdentity,
                                          personaID: persona.id, worldID: world?.id)
        if let block = MemoryPolicy.promptBlock(scoped) { blocks.append(block) }

        if let identity { blocks.append(identityBlock(identity)) }
        // Android：buildForCloud 在 identity 之后追加回复原则，再拼 world 与 deepSuffix。
        if cloud { blocks.append(replyPrinciples) }
        if let world, let block = worldBlock(world, personaID: persona.id, worldPersonas: worldPersonas) {
            blocks.append(block)
        }
        if let thoughtBlock = ThoughtLinkPolicy.promptBlock(thoughtLink) {
            blocks.append(thoughtBlock)
        }
        if deepThinking { blocks.append(deepThinkingPrompt) }

        return blocks.joined(separator: "\n\n")
    }

    // MARK: - 分段构建（空值一律省略）

    private static func rulesBlock(_ rules: String, cloud: Bool) -> String {
        let trimmed = rules.trimmingCharacters(in: .whitespacesAndNewlines)
        if cloud {
            // Android buildForCloud：空 / 旧默认 / DEFAULT_RULES 都换成云端回退规则。
            if trimmed.isEmpty || trimmed == androidDefaultSystemPrompt || trimmed == defaultRules {
                return cloudFallbackRules
            }
            return trimmed
        }
        return trimmed.isEmpty ? defaultRules : trimmed
    }

    private static func roleBlock(_ persona: Persona) -> String {
        var lines = [
            "# 角色设定",
            "你正在扮演「\(persona.name)」。始终以这个角色的身份、口吻和立场回答，不要跳出角色，也不要提及自己是模型或 AI。"
        ]
        appendField("人物背景", persona.background, to: &lines)
        appendField("性格", persona.personality, to: &lines)
        appendField("语言风格", persona.languageStyle, to: &lines)
        appendField("人物关系", persona.relationships, to: &lines)
        appendField("世界观", persona.worldview, to: &lines)
        let instructions = persona.instructions.trimmingCharacters(in: .whitespacesAndNewlines)
        if !instructions.isEmpty {
            lines.append("")
            lines.append("## 角色补充设定")
            lines.append(instructions)
        }
        return lines.joined(separator: "\n")
    }

    /// 与 Android `appendField` 一致：`- 标签：值`，多行字段压成单行。
    private static func appendField(_ label: String, _ value: String, to lines: inout [String]) {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        lines.append("- \(label)：\(trimmed.replacingOccurrences(of: "\n", with: " "))")
    }

    private static func identityBlock(_ identity: Identity) -> String {
        let bio = identity.bio?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return """
        # 当前对话的用户身份
        用户昵称：\(identity.name)
        用户自述：\(bio.isEmpty ? "未填写" : bio)
        这些只是当前对话的身份设定，不是服务商登录账号。仅依据当前身份和当前会话历史回答，不推测其他身份的经历。
        """
    }

    private static func worldBlock(_ world: StoryWorld, personaID: Persona.ID,
                                   worldPersonas: [Persona]) -> String? {
        let title = world.title.trimmingCharacters(in: .whitespacesAndNewlines)
        let summary = world.summary.trimmingCharacters(in: .whitespacesAndNewlines)
        let relationLines = StoryWorldPolicy.promptSections(
            for: world, personaID: personaID, personas: worldPersonas
        )
        guard !title.isEmpty || !summary.isEmpty || !relationLines.isEmpty else { return nil }
        var lines = ["# 所属世界观"]
        if !title.isEmpty { lines.append(title) }
        if !summary.isEmpty { lines.append(summary) }
        lines.append("把以上内容当作虚构剧情的共同背景。回答设定核对题时，以已给出的角色与世界观为准。地名、人名、数字和方位按原文回答；有正式写法时使用原文写法。没有依据就说明不确定。")
        lines.append(contentsOf: relationLines)
        return lines.joined(separator: "\n")
    }
}

// MARK: - 会话列表：预览 / 相对时间 / 搜索（对齐 Android HomeScreen + Formatters + ChatViewModel）

extension Conversation {
    /// 空会话的列表预览文案（Android `res/values/strings.xml` 的
    /// `convo_start_hint`：「轻点开始对话」，英文为 Tap to start chatting）。
    static let emptyPreviewHint = "轻点开始对话"

    /// 去掉助手消息里的思考标签（逐字对齐 Android `inference/AnswerTextFilter.kt`
    /// 的 `answerText`；纯逻辑版本，与流式过滤共用同一套标签）。
    static func answerText(_ raw: String) -> String {
        var filter = AnswerTextFilter()
        return filter.accept(raw) + filter.finish()
    }

    /// 最近一条「有正文」消息的原始预览，对应 Android `ConversationSummary.preview`：
    /// - DAO 只取 `content != ''` 的消息，所以空正文消息跳过（继续往前找）；
    /// - 该消息是助手消息时先经 `answerText` 去思考标签再 trim（Android `summaries`）；
    /// - 换行压成空格、去首尾空白后为空则返回 nil。
    var previewRawText: String? {
        guard let message = messages.last(where: { !$0.text.isEmpty }) else { return nil }
        var text = message.role == .assistant ? Conversation.answerText(message.text) : message.text
        text = text.replacingOccurrences(of: "\n", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? nil : text
    }

    /// 列表行的最后一条消息预览；空会话回退到「轻点开始对话」。
    var previewText: String {
        previewRawText ?? Conversation.emptyPreviewHint
    }

    /// 逐字对齐 Android `util/Formatters.kt` 的 `formatRelativeTime(timestamp, now)`：
    /// - 时间戳 <= 0（1970 之前）返回空串；
    /// - diff < 1 分钟「刚刚」、< 1 小时「N 分钟前」、< 24 小时「HH:mm」、
    ///   < 48 小时「昨天」、否则「MM-dd」。
    /// 注意「昨天」按 24~48 小时的差值判断（不是日历天），与 Android 完全一致。
    /// `calendar`/`locale` 可注入，便于单测固定时区与语言。
    func relativeTimeText(now: Date = Date(), calendar: Calendar = .current,
                          locale: Locale = .current) -> String {
        guard updatedAt.timeIntervalSince1970 > 0 else { return "" }
        let diffMilliseconds = Int(now.timeIntervalSince(updatedAt) * 1000)
        switch diffMilliseconds {
        case ..<60_000:
            return "刚刚"
        case ..<3_600_000:
            return "\(diffMilliseconds / 60_000) 分钟前"
        case ..<86_400_000:
            return Conversation.formatted(updatedAt, dateFormat: "HH:mm", calendar: calendar, locale: locale)
        case ..<172_800_000:
            return "昨天"
        default:
            return Conversation.formatted(updatedAt, dateFormat: "MM-dd", calendar: calendar, locale: locale)
        }
    }

    static func formatted(_ date: Date, dateFormat: String,
                          calendar: Calendar, locale: Locale) -> String {
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        formatter.locale = locale
        formatter.dateFormat = dateFormat
        return formatter.string(from: date)
    }
}

/// 会话列表搜索（对齐 Android `HomeScreen.kt:147-152` 的过滤逻辑）：
/// 标题 / 最后消息预览 / 角色名任一字段 case-insensitive 包含查询词即命中；
/// 查询词全为空白时视为不过滤。角色筛选（`roleFilter`）由 UI 侧单独做。
enum ConversationSearch {
    static func matches(_ conversation: Conversation, personaName: String?, query: String) -> Bool {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return true }
        // Check cheap metadata first. Scan full message bodies only while searching;
        // never copy all messages into an intermediate joined string.
        if matches(title: conversation.title, preview: conversation.previewRawText,
                   personaName: personaName, query: term) {
            return true
        }
        return conversation.messages.contains { $0.text.localizedCaseInsensitiveContains(term) }
    }

    static func matches(title: String, preview: String?, personaName: String?, query: String) -> Bool {
        if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return true }
        return [title, preview ?? "", personaName ?? ""].contains {
            $0.range(of: query, options: .caseInsensitive) != nil
        }
    }
}

/// 聊天消息按天分组插入日期头（对齐 Android `ChatScreen.kt:756-761` 的列表日期头，
/// 但按 P2 计划 A10 扩展成「跨天处插入分隔、同一天省略」）。
///
/// - 首条消息总是显示日期头（Android 列表顶部固定有一条日期头）；
/// - 同一天内的后续消息不显示；
/// - 文案：今天「今天」、昨天「昨天」（按日历天判断），更早用 Android 的
///   `SimpleDateFormat("EEE, MMM d")` 格式（如 `Sun, Nov 8` / `周日, 11月 8`）；
/// - `createdAt` 为 nil 的历史消息不显示日期头（也不影响后续比较）。
enum ChatTimeline {
    struct Entry: Identifiable {
        let message: ChatMessage
        let dateHeader: String?

        var id: ChatMessage.ID { message.id }
    }

    /// 是否需要在 `current` 前插入日期头；`previous == nil` 表示列表第一条消息。
    static func shouldShowDateHeader(previous: Date?, current: Date?,
                                     calendar: Calendar = .current) -> Bool {
        guard let current else { return false }
        guard let previous else { return true }
        return !calendar.isDate(previous, inSameDayAs: current)
    }

    /// 日期头文案：今天 / 昨天 / Android 同款 `EEE, MMM d`。
    static func dateHeaderText(for date: Date, now: Date = Date(),
                               calendar: Calendar = .current, locale: Locale = .current) -> String {
        if calendar.isDate(date, inSameDayAs: now) { return "今天" }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now),
           calendar.isDate(date, inSameDayAs: yesterday) {
            return "昨天"
        }
        return Conversation.formatted(date, dateFormat: "EEE, MMM d",
                                      calendar: calendar, locale: locale)
    }

    /// 给消息列表配对日期头；返回顺序与输入一致，`Entry.id` 即消息 id。
    static func entries(for messages: [ChatMessage], now: Date = Date(),
                        calendar: Calendar = .current, locale: Locale = .current) -> [Entry] {
        var previous: Date?
        return messages.map { message in
            let header = ChatTimeline.shouldShowDateHeader(previous: previous, current: message.createdAt,
                                                           calendar: calendar)
                ? message.createdAt.map {
                    ChatTimeline.dateHeaderText(for: $0, now: now, calendar: calendar, locale: locale)
                }
                : nil
            if let date = message.createdAt { previous = date }
            return Entry(message: message, dateHeader: header)
        }
    }
}

// MARK: - 空会话欢迎页（对齐 Android `ChatScreen.kt` WelcomeContent + strings.xml）

/// 空会话欢迎页的纯逻辑文案。
///
/// 全部字符串**逐字**取自 Android `app/src/main/res/values/strings.xml`
/// 的 `welcome_title` / `welcome_subtitle` / `welcome_suggest_1..3` /
/// `privacy_local` / `privacy_api`，防止多端文案漂移。
/// 只有 `conversation.messages.isEmpty` 时才展示；默认 Luma 没有开场白（D1），
/// 有开场白的角色会在进入空会话时由 `ChatStore.enterConversation` 注入后离开欢迎态。
enum ChatWelcome {
    static let title = "聊聊今天吧"
    static let subtitle = "一个想法，一件小事，或一句想说的话。"

    /// 三条建议（与 Android 的顺序一致）；点击后填入草稿而不是直接发送。
    static let suggestions = [
        "今天过得怎么样？",
        "我有一个想法，想听听你的意见",
        "陪我随便聊一会儿吧"
    ]

    /// 本地模式隐私说明（Android `privacy_local`）。
    static let privacyLocal = "本地模式 · 对话只保存在你的设备上\n也可在设置中接入自己的云端 API。"

    /// 云端 API 隐私说明（Android `privacy_api`）。
    static let privacyCloud = "您正在使用API方式接入大模型\n本app不收集任何数据，但您的数据可能会被模型提供商使用，请注意"

    /// 按当前回复目标选择隐私文案（对齐 Android `if (cloudActive) privacy_api else privacy_local`）。
    static func privacy(cloud: Bool) -> String {
        cloud ? privacyCloud : privacyLocal
    }
}


/// Splits role replies for display and speech while leaving stored text intact.
enum RoleReply {
    struct Segment {
        enum Kind { case action, dialogue, plain }
        let kind: Kind
        var text: String

        var spokenText: String {
            switch kind {
            case .action: ""
            case .dialogue: String(text.dropFirst().dropLast())
            case .plain: text
            }
        }
    }

    static func parse(_ raw: String) -> [Segment] {
        var segments: [Segment] = []
        var inFence = false

        func appendPlain(_ text: String) {
            guard !text.isEmpty else { return }
            if let last = segments.indices.last, segments[last].kind == .plain {
                segments[last].text += text
            } else {
                segments.append(Segment(kind: .plain, text: text))
            }
        }

        let markers: [Character: (Character, Segment.Kind)] = [
            "（": ("）", .action), "“": ("”", .dialogue), "「": ("」", .dialogue)
        ]
        // Character indices keep original newline characters, including CRLF.
        let line = raw
        var start = line.startIndex
        while start < line.endIndex {
            let newline = line[start...].firstIndex(where: \.isNewline) ?? line.endIndex
            let content = line[start..<newline]
            let fenceLine = content.trimmingCharacters(in: .whitespaces).hasPrefix("```")
            if fenceLine { inFence.toggle() }
            if fenceLine || inFence {
                appendPlain(String(content))
            } else {
                var plainStart = start
                var cursor = start
                while cursor < newline {
                    let next = line.index(after: cursor)
                    if let (closer, kind) = markers[line[cursor]],
                       let end = line[next..<newline].firstIndex(of: closer) {
                        appendPlain(String(line[plainStart..<cursor]))
                        let afterEnd = line.index(after: end)
                        segments.append(Segment(kind: kind, text: String(line[cursor..<afterEnd])))
                        cursor = afterEnd
                        plainStart = cursor
                    } else {
                        cursor = next
                    }
                }
                appendPlain(String(line[plainStart..<newline]))
            }
            guard newline < line.endIndex else { break }
            appendPlain(String(line[newline]))
            start = line.index(after: newline)
        }
        return segments
    }

    static func speechText(_ raw: String) -> String {
        let segments = parse(raw)
        guard segments.contains(where: { $0.kind != .plain }) else { return raw }
        return segments.map(\.spokenText).joined().trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
