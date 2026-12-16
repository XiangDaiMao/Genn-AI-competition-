import Foundation

/// TA 的手机全局设置（随 library 持久化，Optional 向后兼容）。
struct VirtualPhoneSettings: Codable, Equatable, Sendable {
    var allowAutoSmsUpdate: Bool = false
    var autoSmsCooldownMinutes: Int = 60
    /// 记忆阁楼自动生成开关（Optional 向后兼容）。
    var allowAutoAtticUpdate: Bool?
}

// MARK: - 短信（IOS-QA-29：严格依赖世界观与角色关系，纯虚构且不触及真机短信）

struct VirtualSmsMessage: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var senderPersonaID: Persona.ID
    var senderName: String
    var text: String
    var createdAt: Date = Date()
    /// true 表示对方发给 TA；false 表示 TA 发给对方。
    var isIncoming: Bool
    var isManual: Bool?
    var writtenToMemory: Bool?
}

struct VirtualSmsThread: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var partnerPersonaID: Persona.ID
    var partnerName: String
    var worldID: StoryWorld.ID
    var messages: [VirtualSmsMessage] = []
    var updatedAt: Date = Date()

    var previewText: String {
        messages.last?.text.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }
}

// MARK: - 二手（IOS-QA-30：基于对话与经历生成虚构闲置物品及故事，无语境时保持干净空状态）

struct VirtualListing: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var title: String
    var priceText: String
    var condition: String
    var story: String
    var createdAt: Date = Date()
    var isManual: Bool?
}

// MARK: - 备忘录（IOS-QA-31：固定命名「备忘录」，随手记录清单/灵感/计划）

enum VirtualMemoCategory: String, Codable, CaseIterable, Hashable, Sendable {
    case checklist
    case inspiration
    case plan
    case misc

    var title: String {
        switch self {
        case .checklist: return "清单"
        case .inspiration: return "灵感"
        case .plan: return "计划"
        case .misc: return "随记"
        }
    }
}

struct VirtualMemo: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var title: String
    var body: String
    var category: VirtualMemoCategory = .misc
    var updatedAt: Date = Date()
    var isPinned: Bool?
    var isManual: Bool?
}

/// 角色自己的私人日记：与购物清单/计划等备忘录严格分开。
struct VirtualDiaryEntry: Codable, Identifiable, Equatable, Sendable {
    var id = UUID()
    var title: String
    var body: String
    var mood: String = "平静"
    var createdAt: Date = Date()
    var isManual: Bool? = nil
}

/// 故事世界中生成的虚构生理状态，不引用 iPhone/Watch/HealthKit 的真实心率。
struct VirtualHeartSample: Codable, Identifiable, Equatable, Sendable {
    var id = UUID()
    var bpm: Int
    var mood: String
    var note: String
    var recordedAt: Date = Date()
}

/// 可重复调用的角色小智能体：输出是故事内的建议/观察，不是系统自动化。
enum VirtualAgentTool: String, Codable, CaseIterable, Identifiable, Sendable {
    case schedule, mood, relationships
    var id: String { rawValue }
    var title: String {
        switch self {
        case .schedule: "日程助手"
        case .mood: "心情观察"
        case .relationships: "人际关系"
        }
    }
    var symbol: String {
        switch self {
        case .schedule: "calendar"
        case .mood: "face.smiling"
        case .relationships: "person.2"
        }
    }
    var instruction: String {
        switch self {
        case .schedule: "以角色本人第一人称安排接下来一天的具体日程，包括时间与行动，不要假装已创建现实日历事件。"
        case .mood: "观察角色此刻心情，结合其近期经历分析情绪变化，提出一项适合该角色的自我照顾建议。"
        case .relationships: "结合明确存在的世界观关系与互动，梳理角色眼中的重要人物及可能的后续交流；没有证据的关系不要编造为既定事实。"
        }
    }
}

struct VirtualAgentRecord: Codable, Identifiable, Equatable, Sendable {
    var id = UUID()
    var tool: VirtualAgentTool
    var text: String
    var createdAt: Date = Date()
}

/// Chat history between a fictional role and the AI installed on their virtual phone.
struct VirtualPhoneAIExchange: Codable, Identifiable, Equatable, Sendable {
    var id = UUID()
    var question: String
    var answer: String
    var createdAt: Date = Date()
}

/// Private wish list belonging to exactly one identity / role phone.
struct VirtualWishItem: Codable, Identifiable, Equatable, Sendable {
    var id = UUID()
    var title: String
    var note: String = ""
    var isFulfilled: Bool = false
    var createdAt: Date = Date()
    var fulfilledAt: Date?
    var isGenerated: Bool = false
}

/// 记忆阁楼：角色把「用户说过、最让 TA 动心的一句话」收进阁楼。
/// quote 必须是用户真实说过的原话，note 是角色的心动注脚。
struct VirtualAtticMemory: Codable, Identifiable, Equatable, Sendable {
    var id = UUID()
    var quote: String
    var note: String
    var createdAt: Date = Date()
    var isManual: Bool = false
}

/// 通讯录联系人（纯视图模型，由世界观关系推导，不单独持久化）。
struct VirtualContact: Identifiable, Equatable, Sendable {
    var id: Persona.ID { personaID }
    var personaID: Persona.ID
    var name: String
    var relationLabel: String
    var note: String = ""
    var lastSmsPreview: String = ""
    var hasSmsThread: Bool = false
}

/// 虚拟手机应用目录：市场与桌面共用的稳定 key（对齐 Android VirtualPhoneAppCatalog）。
enum VirtualPhoneAppCatalog {
    static let sms = "sms"
    static let listings = "listings"
    static let memos = "memos"
    static let diary = "diary"
    static let wishes = "wishes"
    static let heart = "heart"
    static let agent = "agent"
    static let ai = "ai"
    static let contacts = "contacts"
    static let stocks = "stocks"
    static let attic = "attic"
    static let market = "market"

    /// 旧版本默认装机集合（不含市场，市场常驻）。
    static let legacyDefault: [String] = [sms, listings, memos, diary, wishes, heart, agent, ai]
    /// 新增、需去市场安装的应用。
    static let storeOnly: [String] = [contacts, stocks, attic]

    static func isInstalled(_ installedApps: [String]?, key: String) -> Bool {
        if key == market { return true }
        return (installedApps ?? legacyDefault).contains(key)
    }
}

/// 单个「身份 × 角色」名下的虚拟手机数据容器，隔离不同身份与不同角色的数据。
struct VirtualPhoneBox: Codable, Identifiable, Equatable, Sendable {
    var id = UUID()
    var identityID: UUID
    var personaID: UUID
    var smsThreads: [VirtualSmsThread] = []
    var listings: [VirtualListing] = []
    var memos: [VirtualMemo] = []
    // Optional additions allow legacy chat.json virtualPhone boxes to decode unchanged.
    var diary: [VirtualDiaryEntry]?
    var heartSamples: [VirtualHeartSample]?
    var agentRecords: [VirtualAgentRecord]?
    // Optional for decoding existing role-phone records unchanged.
    var aiExchanges: [VirtualPhoneAIExchange]?
    var wishes: [VirtualWishItem]?
    var atticMemories: [VirtualAtticMemory]?
    /// nil = 旧数据默认装机集合；非 nil = 用户在市场里安装/卸载后的实际集合。
    var installedApps: [String]?
    var lastSmsGeneratedAt: Date?
    var lastAtticGeneratedAt: Date?
}

enum VirtualPhoneSmsEligibility: Equatable, Sendable {
    case blockedMissingWorld
    case blockedMissingRelations(worldTitle: String)
    case ready(world: StoryWorld, relatedPartners: [Persona])
}

enum VirtualPhonePolicy {
    static let maxSmsPerBatch = 4
    static let maxListingsPerBatch = 3

    /// 短信前置校验：必须同时具备「所在世界观」及「至少一条涉及该角色的有效关系」。
    static func smsEligibility(
        for personaID: Persona.ID,
        world: StoryWorld?,
        personas: [Persona]
    ) -> VirtualPhoneSmsEligibility {
        guard let world else {
            return .blockedMissingWorld
        }
        let relations = StoryWorldPolicy.visibleRelationships(in: world, for: personaID)
        let personaMap = Dictionary(uniqueKeysWithValues: personas.map { ($0.id, $0) })
        var seen = Set<Persona.ID>()
        var partners: [Persona] = []
        for rel in relations {
            let otherID = rel.sourcePersonaID == personaID ? rel.targetPersonaID : rel.sourcePersonaID
            if otherID != personaID, let partner = personaMap[otherID], seen.insert(otherID).inserted {
                partners.append(partner)
            }
        }
        guard !partners.isEmpty else {
            return .blockedMissingRelations(worldTitle: world.title)
        }
        return .ready(world: world, relatedPartners: partners)
    }

    /// 校验二手市场是否有足够的对话 / 记忆语境；空白新角色绝不兜底编造内置假数据。
    static func hasListingContext(
        conversations: [Conversation],
        memories: [MemoryEntry],
        world: StoryWorld?
    ) -> Bool {
        let hasMessages = conversations.contains { conv in
            conv.messages.contains {
                $0.isError != true && !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }
        }
        if hasMessages || !memories.isEmpty { return true }
        if let world, !world.summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return true }
        return false
    }

    static func canAutoTriggerSms(
        settings: VirtualPhoneSettings,
        box: VirtualPhoneBox?,
        eligibility: VirtualPhoneSmsEligibility,
        now: Date = Date()
    ) -> Bool {
        guard settings.allowAutoSmsUpdate, case .ready = eligibility else { return false }
        if let last = box?.lastSmsGeneratedAt {
            let elapsed = now.timeIntervalSince(last)
            return elapsed >= TimeInterval(max(15, settings.autoSmsCooldownMinutes) * 60)
        }
        return true
    }

    // MARK: - 记忆阁楼

    static let maxAtticMemories = 60
    static let autoAtticCooldown: TimeInterval = 12 * 60 * 60
    static let autoAtticMinUserMessages = 3

    static func shouldAutoAttic(lastGeneratedAt: Date?, now: Date = Date(), userMessageCount: Int) -> Bool {
        guard userMessageCount >= autoAtticMinUserMessages else { return false }
        guard let last = lastGeneratedAt else { return true }
        return now.timeIntervalSince(last) >= autoAtticCooldown
    }

    /// userLines 只含用户真实说过的话；模型必须挑一句原话，不得改写或编造。
    static func atticPrompt(
        owner: Persona,
        worldTitle: String?,
        userLines: [String],
        existingQuotes: [String]
    ) -> String {
        let existing = existingQuotes.prefix(12).joined(separator: " / ")
        let lines = userLines.prefix(24).enumerated().map { "\($0.offset + 1). \($0.element.prefix(120))" }.joined(separator: "\n")
        return """
        你是虚构角色「\(owner.name)」。下面是用户真实对你说过的一些话。
        性格：\(owner.personality.prefix(120))
        世界观：\(worldTitle?.isEmpty == false ? worldTitle! : "未指定")
        请从中挑出「最让你动心、最想珍藏」的一句用户原话，收进你的记忆阁楼。
        已收藏（不要重复挑同一句）：\(existing.isEmpty ? "无" : existing)
        用户说过的话：
        \(lines)

        严格输出两行：
        QUOTE: 必须是上面某一句用户原话的完整摘录，不得改写或编造
        NOTE: 以「\(owner.name)」第一人称写一句为什么这句话让你动心，30～80 字，贴合人设
        """
    }

    static func parseAttic(_ raw: String, allowedQuotes: [String]) -> VirtualAtticMemory? {
        var quote = ""
        var note = ""
        for rawLine in raw.split(whereSeparator: \.isNewline) {
            let line = String(rawLine).trimmingCharacters(in: .whitespacesAndNewlines)
            let upper = line.uppercased()
            if upper.hasPrefix("QUOTE:") {
                quote = String(line.dropFirst(6)).trimmingCharacters(in: .whitespacesAndNewlines)
                    .trimmingCharacters(in: CharacterSet(charactersIn: "\"「」“”"))
            } else if upper.hasPrefix("NOTE:") {
                note = String(line.dropFirst(5)).trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        guard !quote.isEmpty, !note.isEmpty else { return nil }
        let normalized = quote.trimmingCharacters(in: .whitespacesAndNewlines)
        // 保真校验：挑出的话必须能在用户原话里找到，否则视为编造，拒收。
        let matched = allowedQuotes.contains { $0.trimmingCharacters(in: .whitespacesAndNewlines) == normalized || $0.contains(normalized) }
        guard matched else { return nil }
        return VirtualAtticMemory(quote: String(normalized.prefix(200)), note: String(note.prefix(160)), isManual: false)
    }

    static func smsPrompt(
        owner: Persona,
        partner: Persona,
        world: StoryWorld,
        worldPersonas: [Persona],
        memories: [MemoryEntry]
    ) -> String {
        let relations = StoryWorldPolicy.promptSections(for: world, personaID: owner.id, personas: worldPersonas)
        let memorySnippet = memories.suffix(4).map { $0.text.prefix(60) }.joined(separator: "；")
        return """
        请你虚构角色「\(owner.name)」与同世界观关系角色「\(partner.name)」之间的日常手机短信往来（纯虚构内容，与现实设备无关）。
        所属世界观：\(world.title)（\(world.summary.prefix(120))）
        世界观关系：\(relations.joined(separator: "；"))
        \(owner.name)设定：\(owner.personality.prefix(100))
        \(partner.name)设定：\(partner.personality.prefix(100))
        \(memorySnippet.isEmpty ? "" : "最近记忆线索：\(memorySnippet)")

        请生成 2～4 条贴合人设的简短短信对话，每条独立一行，严格按如下格式输出（不要加任何多余解释）：
        [OUT] \(owner.name)发送给对方的短信正文
        [IN] \(partner.name)回复给\(owner.name)的短信正文
        """
    }

    static func parseSmsExchange(
        _ raw: String,
        owner: Persona,
        partner: Persona
    ) -> [VirtualSmsMessage] {
        var result: [VirtualSmsMessage] = []
        for rawLine in raw.split(whereSeparator: \.isNewline) {
            let line = String(rawLine).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty else { continue }
            if line.hasPrefix("[IN]") || line.hasPrefix("[in]") {
                let text = line.dropFirst(4).trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                result.append(VirtualSmsMessage(
                    senderPersonaID: partner.id,
                    senderName: partner.name,
                    text: String(text.prefix(160)),
                    isIncoming: true,
                    isManual: false
                ))
            } else if line.hasPrefix("[OUT]") || line.hasPrefix("[out]") {
                let text = line.dropFirst(5).trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                result.append(VirtualSmsMessage(
                    senderPersonaID: owner.id,
                    senderName: owner.name,
                    text: String(text.prefix(160)),
                    isIncoming: false,
                    isManual: false
                ))
            } else if line.hasPrefix("\(partner.name):") || line.hasPrefix("\(partner.name)：") {
                let text = line.dropFirst(partner.name.count + 1).trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                result.append(VirtualSmsMessage(
                    senderPersonaID: partner.id,
                    senderName: partner.name,
                    text: String(text.prefix(160)),
                    isIncoming: true,
                    isManual: false
                ))
            } else if line.hasPrefix("\(owner.name):") || line.hasPrefix("\(owner.name)：") {
                let text = line.dropFirst(owner.name.count + 1).trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                result.append(VirtualSmsMessage(
                    senderPersonaID: owner.id,
                    senderName: owner.name,
                    text: String(text.prefix(160)),
                    isIncoming: false,
                    isManual: false
                ))
            }
            if result.count >= maxSmsPerBatch { break }
        }
        return result
    }

    static func listingsPrompt(
        owner: Persona,
        world: StoryWorld?,
        recentMessages: [ChatMessage],
        memories: [MemoryEntry]
    ) -> String {
        let chatLines = recentMessages.suffix(8).map { msg in
            let prefix = msg.role == .user ? "用户" : owner.name
            return "\(prefix): \(msg.text.prefix(80))"
        }.joined(separator: "\n")
        let memLines = memories.suffix(4).map { $0.text.prefix(60) }.joined(separator: "；")
        return """
        请以角色「\(owner.name)」的身份，在 TA 的个人虚拟「二手」页面上架 2 件符合最近经历与设定的虚构闲置物品（纯虚构故事展示，不含真实支付）。
        角色性格：\(owner.personality.prefix(100))
        \(world.map { "所在世界观：\($0.title)（\($0.summary.prefix(100))）" } ?? "")
        \(memLines.isEmpty ? "" : "相关记忆：\(memLines)")
        \(chatLines.isEmpty ? "" : "最近聊天：\n\(chatLines)")

        请按每条一行输出，使用 `|` 分隔四个字段（输出 1～3 行，不要额外说明）：
        物品名称 | 虚构标价（如 ¥45 或 换一杯热拿铁） | 成色 | 为什么出掉它的简短故事（30～80字）
        """
    }

    static func parseListings(_ raw: String) -> [VirtualListing] {
        var results: [VirtualListing] = []
        for rawLine in raw.split(whereSeparator: \.isNewline) {
            let line = QuickReplies.trimmingLeadingBullets(String(rawLine))
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty else { continue }
            let parts = line.split(separator: "|", omittingEmptySubsequences: false)
                .map { String($0).trimmingCharacters(in: .whitespacesAndNewlines) }
            guard parts.count >= 4 else { continue }
            let title = parts[0]
            let price = parts[1].isEmpty ? "面议 / 虚构交换" : parts[1]
            let cond = parts[2].isEmpty ? "九成新" : parts[2]
            let story = parts[3]
            guard !title.isEmpty, !story.isEmpty, !title.contains("物品名称") else { continue }
            results.append(VirtualListing(
                title: String(title.prefix(40)),
                priceText: String(price.prefix(24)),
                condition: String(cond.prefix(16)),
                story: String(story.prefix(200)),
                isManual: false
            ))
            if results.count >= maxListingsPerBatch { break }
        }
        return results
    }

    static func memoPrompt(
        owner: Persona,
        world: StoryWorld?,
        recentMessages: [ChatMessage],
        memories: [MemoryEntry]
    ) -> String {
        let chatLines = recentMessages.suffix(8).map { msg in
            let prefix = msg.role == .user ? "用户" : owner.name
            return "\(prefix): \(msg.text.prefix(80))"
        }.joined(separator: "\n")
        let memLines = memories.suffix(4).map { $0.text.prefix(60) }.joined(separator: "；")
        return """
        请以角色「\(owner.name)」的第一人称随手写一条手机「备忘录」（例如购物清单、突发灵感、待办或约会准备计划；不是长篇日记）。
        角色性格：\(owner.personality.prefix(100))
        \(world.map { "世界观：\($0.title)" } ?? "")
        \(memLines.isEmpty ? "" : "相关记忆：\(memLines)")
        \(chatLines.isEmpty ? "" : "近期对话：\n\(chatLines)")

        请严格输出两行（不要其它废话）：
        CATEGORY: checklist 或 inspiration 或 plan 或 misc
        TITLE: 一句简短标题
        BODY: 备忘录具体正文或分点清单
        """
    }

    static func diaryPrompt(owner: Persona, world: StoryWorld?, recentMessages: [ChatMessage],
                            memories: [MemoryEntry]) -> String {
        let dialogue = recentMessages.suffix(7).map {
            "\($0.role == .user ? "用户" : owner.name)：\(String($0.text.prefix(85)))"
        }.joined(separator: "\n")
        let recalled = memories.suffix(4).map { String($0.text.prefix(80)) }.joined(separator: "；")
        return """
        请以「\(owner.name)」本人第一人称写一段私人日记，不是备忘录、清单或聊天消息。
        性格：\(owner.personality.prefix(110))
        人物经历：\(owner.background.prefix(150))
        世界观：\(world?.title ?? "未指定")
        \(recalled.isEmpty ? "" : "明确记忆：" + recalled)
        \(dialogue.isEmpty ? "" : "近期真实对话：\n" + dialogue)
        保持与既有人设和事实一致，没有经历不要捏造为真实发生的事。
        严格按格式输出以下三项：
        TITLE: 十字以内的日记标题
        MOOD: 一到四个字的心情
        BODY: 第一人称日记正文，约 100～220 字
        """
    }

    static func parseDiary(_ raw: String) -> VirtualDiaryEntry? {
        var title = "", mood = "平静", body = ""
        var inBody = false
        for line in raw.components(separatedBy: .newlines) {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.uppercased().hasPrefix("TITLE:") {
                title = String(trimmed.dropFirst(6)).trimmingCharacters(in: .whitespacesAndNewlines)
                inBody = false
            } else if trimmed.uppercased().hasPrefix("MOOD:") {
                mood = String(trimmed.dropFirst(5)).trimmingCharacters(in: .whitespacesAndNewlines)
                inBody = false
            } else if trimmed.uppercased().hasPrefix("BODY:") {
                body = String(trimmed.dropFirst(5)).trimmingCharacters(in: .whitespacesAndNewlines)
                inBody = true
            } else if inBody && !trimmed.isEmpty {
                body += "\n" + trimmed
            }
        }
        guard !body.isEmpty else { return nil }
        return VirtualDiaryEntry(title: String((title.isEmpty ? "今日心事" : title).prefix(40)),
                                 body: String(body.prefix(1200)),
                                 mood: String((mood.isEmpty ? "平静" : mood).prefix(16)),
                                 isManual: false)
    }

    static func heartPrompt(owner: Persona, world: StoryWorld?, recentMessages: [ChatMessage]) -> String {
        let dialogue = recentMessages.suffix(4).map { String($0.text.prefix(100)) }.joined(separator: "；")
        return """
        请根据虚构角色「\(owner.name)」的性格和当前故事场景，创作一次虚拟心率状态。
        这是虚构剧情模拟，不是人的真实医学测量；不读取实际设备传感器。
        世界观：\(world?.title ?? "未指定")
        近期对话：\(dialogue)
        请选择与场景相符的模拟数值，范围 40～200 bpm。不要声称检测到真实生命体征。
        严格输出：
        BPM: 整数
        MOOD: 一到四个字的心情
        NOTE: 一句话说明此刻的剧情感受，不超过 80 字
        """
    }

    static func parseHeartSample(_ raw: String) -> VirtualHeartSample? {
        var bpm: Int?, mood = "", note = ""
        for line in raw.components(separatedBy: .newlines) {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.uppercased().hasPrefix("BPM:") {
                let value = trimmed.dropFirst(4).trimmingCharacters(in: .whitespacesAndNewlines)
                bpm = Int(value.split(separator: " ").first ?? "")
            } else if trimmed.uppercased().hasPrefix("MOOD:") {
                mood = trimmed.dropFirst(5).trimmingCharacters(in: .whitespacesAndNewlines)
            } else if trimmed.uppercased().hasPrefix("NOTE:") {
                note = trimmed.dropFirst(5).trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        guard let bpm, (40...200).contains(bpm), !note.isEmpty else { return nil }
        return VirtualHeartSample(bpm: bpm, mood: String((mood.isEmpty ? "平静" : mood).prefix(16)),
                                  note: String(note.prefix(160)))
    }

    static func agentPrompt(owner: Persona, tool: VirtualAgentTool, world: StoryWorld?,
                            recentMessages: [ChatMessage], memories: [MemoryEntry],
                            relatedPeople: [Persona]) -> String {
        let dialogue = recentMessages.suffix(6).map { String($0.text.prefix(100)) }.joined(separator: "；")
        let people = relatedPeople.map(\.name).joined(separator: "、")
        let recalled = memories.suffix(3).map { String($0.text.prefix(70)) }.joined(separator: "；")
        return """
        你是「\(owner.name)」虚拟手机上的「\(tool.title)」小智能体。
        角色背景：\(owner.background.prefix(120))
        世界：\(world?.title ?? "未指定")
        已知相关人物：\(people.isEmpty ? "无" : people)
        角色记忆：\(recalled)
        最近对话：\(dialogue)
        本次任务：\(tool.instruction)
        仅生成一段 100～250 字、有具体内容的中文文本，不需要标题，不修改真实设备，不冒充已执行任务。
        """
    }

    static func parseMemo(_ raw: String) -> VirtualMemo? {
        var category: VirtualMemoCategory = .misc
        var title = ""
        var bodyLines: [String] = []
        var inBody = false
        for rawLine in raw.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline) {
            let line = String(rawLine).trimmingCharacters(in: .whitespacesAndNewlines)
            if line.uppercased().hasPrefix("CATEGORY:") {
                let rawCat = line.dropFirst("CATEGORY:".count).trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                if let parsed = VirtualMemoCategory(rawValue: rawCat) {
                    category = parsed
                }
                inBody = false
            } else if line.uppercased().hasPrefix("TITLE:") {
                title = line.dropFirst("TITLE:".count).trimmingCharacters(in: .whitespacesAndNewlines)
                inBody = false
            } else if line.uppercased().hasPrefix("BODY:") {
                let first = line.dropFirst("BODY:".count).trimmingCharacters(in: .whitespacesAndNewlines)
                if !first.isEmpty { bodyLines.append(first) }
                inBody = true
            } else if inBody || !title.isEmpty {
                if !line.isEmpty { bodyLines.append(line) }
            }
        }
        let cleanTitle = title.isEmpty ? "随手备忘" : String(title.prefix(40))
        let cleanBody = bodyLines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanBody.isEmpty else { return nil }
        return VirtualMemo(
            title: cleanTitle,
            body: String(cleanBody.prefix(600)),
            category: category,
            isManual: false
        )
    }

    /// The phone's own assistant speaks TO the role, never impersonates the role.
    static func phoneAIPrompt(owner: Persona, world: StoryWorld?, memories: [MemoryEntry],
                              history: [VirtualPhoneAIExchange], question: String) -> String {
        let memoryContext = memories.suffix(3).map { String($0.text.prefix(75)) }.joined(separator: "；")
        let previous = history.suffix(5).map { exchange in
            "角色：\(exchange.question.prefix(200))\n手机 AI：\(exchange.answer.prefix(240))"
        }.joined(separator: "\n")
        return """
        你是虚构人物「\(owner.name)」手机里的 AI 助手，正在与 TA 对话，而不是扮演 TA。
        已知背景：\(owner.background.prefix(160))
        所属世界观：\(world?.title ?? "未指定")
        \(memoryContext.isEmpty ? "" : "与 TA 有关的已确认记忆：" + memoryContext)
        \(previous.isEmpty ? "" : "此前与你的问答：\n" + previous)
        TA 的最新问题：\(question.prefix(800))
        用自然、具体的中文直接回答 TA，适当考虑 TA 的人设与处境。不要声称已操作真实手机、
        更改日历、付款或访问第三方数据；没有明确资料的事情不要当作既定事实。
        """
    }

    static func wishPrompt(owner: Persona, world: StoryWorld?, memories: [MemoryEntry],
                           recentMessages: [ChatMessage], existing: [VirtualWishItem]) -> String {
        let memoryContext = memories.suffix(4).map { String($0.text.prefix(75)) }.joined(separator: "；")
        let dialogue = recentMessages.suffix(5).map { String($0.text.prefix(100)) }.joined(separator: "；")
        let titles = existing.prefix(20).map(\.title).joined(separator: "、")
        return """
        结合虚构人物「\(owner.name)」的背景、性格和明确经历，推测 TA 可能拥有的一项小心愿。
        背景：\(owner.background.prefix(150))
        性格：\(owner.personality.prefix(120))
        世界观：\(world?.title ?? "未指定")
        记忆：\(memoryContext)
        最近对话：\(dialogue)
        已有心愿（不要重复）：\(titles)
        这只是角色可能想做的事，不要声称 TA 已经实现愿望。
        仅输出：
        TITLE: 简短心愿标题
        NOTE: 一句话解释这项心愿与角色经历的关系
        """
    }

    static func parseWish(_ raw: String) -> VirtualWishItem? {
        var title = ""
        var note = ""
        for rawLine in raw.components(separatedBy: .newlines) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            let upper = line.uppercased()
            if upper.hasPrefix("TITLE:") {
                title = String(line.dropFirst(6)).trimmingCharacters(in: .whitespacesAndNewlines)
            } else if upper.hasPrefix("NOTE:") {
                note = String(line.dropFirst(5)).trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        guard !title.isEmpty, !note.isEmpty else { return nil }
        return VirtualWishItem(title: String(title.prefix(80)), note: String(note.prefix(300)),
                               isGenerated: true)
    }
}
