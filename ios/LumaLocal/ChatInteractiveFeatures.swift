import Foundation

// MARK: - 自定义地点卡片（IOS-QA-25）

/// 用户手动输入并发送的结构化地点卡片载荷；不伪造真实经纬度坐标。
struct LocationCardPayload: Codable, Equatable, Hashable, Sendable {
    var name: String
    var note: String?
    var worldTitle: String?
    var sourceLabel: String?
}

enum LocationCardPolicy {
    static let maxNameLength = 60
    static let maxNoteLength = 240

    static func sanitized(name: String, note: String?, worldTitle: String?) -> LocationCardPayload? {
        let cleanName = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(maxNameLength))
        guard !cleanName.isEmpty else { return nil }
        let cleanNote = note?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let cleanWorld = worldTitle?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return LocationCardPayload(
            name: cleanName,
            note: cleanNote.isEmpty ? nil : String(cleanNote.prefix(maxNoteLength)),
            worldTitle: cleanWorld.isEmpty ? nil : String(cleanWorld.prefix(50)),
            sourceLabel: "自定义位置"
        )
    }

    static func messageText(for payload: LocationCardPayload) -> String {
        var text = "[位置] \(payload.name)"
        if let world = payload.worldTitle, !world.isEmpty {
            text += "（世界观：\(world)）"
        }
        if let note = payload.note, !note.isEmpty {
            text += "：\(note)"
        }
        return text
    }

    static func promptGuidance(for payload: LocationCardPayload) -> String {
        var desc = "用户刚刚发送了一张位置卡片：地点「\(payload.name)」"
        if let world = payload.worldTitle, !world.isEmpty {
            desc += "（所属世界观：\(world)）"
        }
        if let note = payload.note, !note.isEmpty {
            desc += "，补充说明：\(note)"
        }
        desc += "。请结合你的角色设定与世界观自然回应（是否来过这里、此地的情况或接下来的剧情）；若地点属于虚构或未提供精确坐标，绝对不要编造真实经纬度或伪造现实地图精度。"
        return desc
    }
}

// MARK: - 思维连接 / 短期念头引导（IOS-QA-27）

/// 绑定在单个会话上的短期临时对话引导，按成功生成的回复轮次自动递减并到期失效。
struct ThoughtLinkState: Codable, Equatable, Hashable, Sendable {
    var idea: String
    var remainingTurns: Int
    var totalTurns: Int
    var updatedAt: Date = Date()

    var isActive: Bool {
        remainingTurns > 0 && !idea.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

enum ThoughtLinkPolicy {
    static let maxIdeaLength = 200
    static let minTurns = 1
    static let maxTurns = 10
    static let defaultTurns = 3

    static func clampedTurns(_ turns: Int) -> Int {
        min(max(turns, minTurns), maxTurns)
    }

    static func create(idea: String, turns: Int, now: Date = Date()) -> ThoughtLinkState? {
        let trimmed = String(idea.trimmingCharacters(in: .whitespacesAndNewlines).prefix(maxIdeaLength))
        guard !trimmed.isEmpty else { return nil }
        let clamped = clampedTurns(turns)
        return ThoughtLinkState(idea: trimmed, remainingTurns: clamped, totalTurns: clamped, updatedAt: now)
    }

    /// 仅在一次回复成功完成时扣减 1 轮；归零后返回 nil 自动失效。
    static func decrementAfterCompletedTurn(_ state: ThoughtLinkState?) -> ThoughtLinkState? {
        guard var current = state, current.isActive else { return nil }
        current.remainingTurns -= 1
        return current.remainingTurns > 0 ? current : nil
    }

    static func promptBlock(_ state: ThoughtLinkState?) -> String? {
        guard let state, state.isActive else { return nil }
        return """
        # 思维连接（临时短期引导，剩余 \(state.remainingTurns) 轮）
        用户为接下来的回复设定了一个短期念头线索：「\(state.idea)」
        请在不违背你的核心人设、世界观、用户最新明确表达与事实原则的前提下，自然地围绕该线索回应；不要机械复读原句，也不要将其当作对角色设定的永久修改。
        """
    }
}

// MARK: - 续火花与脑控续火花（IOS-QA-26）

struct SparkCardPayload: Codable, Equatable, Hashable, Sendable {
    var title: String
    var theme: String
    var emoji: String
    var streakDays: Int
    var thoughtPrompt: String?
    var isReplyCard: Bool?
}

struct SparkExchangeRecord: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var dayKey: String
    var title: String
    var theme: String
    var thoughtPrompt: String?
    var sentAt: Date
}

struct ConversationSparkState: Codable, Equatable, Hashable, Sendable {
    var streakDays: Int = 0
    var lastSparkDayKey: String?
    var totalSparks: Int = 0
    var history: [SparkExchangeRecord]?
}

enum SparkPolicy {
    static let defaultThemes: [(emoji: String, title: String, prompt: String)] = [
        ("✨", "今日心情火花", "分享一句今天的小心情或眼前瞬间"),
        ("🌙", "夜聊暗号", "交换一个今晚想聊的小话题"),
        ("☕️", "日常问候", "递上一杯热饮，问候对方此刻在做什么"),
        ("🎲", "随机默契", "用一句突发奇想开启今天的默契互动")
    ]

    static func dayKey(for date: Date, calendar: Calendar = .current) -> String {
        let comps = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", comps.year ?? 1970, comps.month ?? 1, comps.day ?? 1)
    }

    static func hasSparkedToday(
        _ state: ConversationSparkState?,
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> Bool {
        guard let last = state?.lastSparkDayKey else { return false }
        return last == dayKey(for: now, calendar: calendar)
    }

    /// 连续天数规则：同日不重复累加；连续次日 +1；断天重置为 1；系统时间回拨不异常倒扣或暴涨。
    static func previewNextStreak(
        from state: ConversationSparkState?,
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> Int {
        let current = max(0, state?.streakDays ?? 0)
        let today = dayKey(for: now, calendar: calendar)
        guard let last = state?.lastSparkDayKey, !last.isEmpty else {
            return 1
        }
        if last == today {
            return max(1, current)
        }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now),
           last == dayKey(for: yesterday, calendar: calendar) {
            return current + 1
        }
        if last > today {
            return max(1, current)
        }
        return 1
    }

    static func recordCompletedSpark(
        into state: ConversationSparkState?,
        title: String,
        theme: String,
        thoughtPrompt: String?,
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> ConversationSparkState {
        var next = state ?? ConversationSparkState()
        let today = dayKey(for: now, calendar: calendar)
        if next.lastSparkDayKey != today {
            next.streakDays = previewNextStreak(from: next, now: now, calendar: calendar)
            next.lastSparkDayKey = today
        }
        next.totalSparks += 1
        let cleanThought = thoughtPrompt?.trimmingCharacters(in: .whitespacesAndNewlines)
        let record = SparkExchangeRecord(
            dayKey: today,
            title: title,
            theme: theme,
            thoughtPrompt: cleanThought?.isEmpty == false ? cleanThought : nil,
            sentAt: now
        )
        next.history = Array(((next.history ?? []) + [record]).suffix(30))
        return next
    }

    static func userMessageText(title: String, theme: String, thoughtPrompt: String?, streakDays: Int) -> String {
        let cleanThought = thoughtPrompt?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if cleanThought.isEmpty {
            return "[火花 · 第\(streakDays)天] \(title)：\(theme)"
        }
        return "[脑控火花 · 第\(streakDays)天] \(title)（\(theme)）｜念头：\(cleanThought)"
    }
}

// MARK: - 上下文感知的「帮助我回复」（IOS-QA-24）

struct ReplyAssistSettings: Codable, Equatable, Sendable {
    var enabled: Bool = true
    var autoSuggest: Bool = true
    var allowCloudAuto: Bool = false
}

enum ReplyAssistPolicy {
    static let maxSuggestions = 4
    static let maxRecentMessages = 8

    static func isEligible(_ messages: [ChatMessage]) -> Bool {
        messages.contains {
            $0.role == .assistant && $0.isComplete != false && $0.isError != true
                && !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    static func shouldAutoTrigger(settings: ReplyAssistSettings, cloud: Bool) -> Bool {
        guard settings.enabled, settings.autoSuggest else { return false }
        return !cloud || settings.allowCloudAuto
    }

    static func history(_ messages: [ChatMessage], cloud: Bool) -> [ChatMessage] {
        var visible = messages.filter {
            $0.role == .user || ($0.isComplete != false && $0.isError != true)
        }
        if cloud { visible = visible.filter { $0.localOnly != true && $0.localPrivacy == nil } }
        return Array(visible.suffix(maxRecentMessages))
    }

    static func systemPrompt(
        identityName: String,
        identityBio: String,
        persona: Persona,
        world: StoryWorld?,
        worldPersonas: [Persona],
        memories: [MemoryEntry],
        activeIdentityID: UUID?,
        avoiding previous: [String] = []
    ) -> String {
        let roleName = persona.name.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedRole = roleName.isEmpty ? "对方" : roleName
        let resolvedIdentity = identityName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? PromptComposer.userName : identityName
        var lines = [
            "你是聊天的用户「\(resolvedIdentity)」（\(identityBio.isEmpty ? "普通用户" : identityBio)）。",
            "对方是角色「\(resolvedRole)」。请结合最近对话上下文、角色性格与已启用背景，为用户生成 4 条不同语气（如：温和关心、轻松玩笑、推进剧情、简短直白）的下一句回复建议。",
            "要求：自然口语化，每条不超过 28 个字，互不重复，不要替用户做过长独白。",
            "只输出 4 行，每行一条，不要编号、不要引号、不要语气标签、不要解释。"
        ]
        var contextNotes: [String] = []
        if !persona.personality.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            contextNotes.append("角色性格：\(persona.personality.prefix(120))")
        }
        if !persona.languageStyle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            contextNotes.append("说话风格：\(persona.languageStyle.prefix(120))")
        }
        if let world, !world.title.isEmpty {
            contextNotes.append("世界观：\(world.title)")
            let relLines = StoryWorldPolicy.promptSections(for: world, personaID: persona.id, personas: worldPersonas)
            if !relLines.isEmpty {
                contextNotes.append(relLines.prefix(5).joined(separator: "；"))
            }
        }
        let scopeIdentity = activeIdentityID ?? Identity.defaultID
        let scoped = MemoryScope.matching(memories, identityID: scopeIdentity,
                                          personaID: persona.id, worldID: world?.id)
        if !scoped.isEmpty {
            let summary = scoped.suffix(3).map { $0.text.prefix(60) }.joined(separator: "；")
            contextNotes.append("相关记忆：\(summary)")
        }
        if !contextNotes.isEmpty {
            lines.append("参考背景：\n" + contextNotes.joined(separator: "\n"))
        }
        let cleanedPrevious = previous.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        if !cleanedPrevious.isEmpty {
            lines.append("请换一组全新表达，避免与以下句子重复：\n" + cleanedPrevious.joined(separator: " / "))
        }
        return lines.joined(separator: "\n\n")
    }

    static func parse(_ raw: String, avoiding previous: [String] = []) -> [String] {
        let excluded = Set(previous.compactMap { cleanLine($0) })
        var results: [String] = []
        for rawLine in raw.split(whereSeparator: \.isNewline) {
            guard let line = cleanLine(String(rawLine)) else { continue }
            guard line.count <= 50, !results.contains(line), !excluded.contains(line) else { continue }
            results.append(line)
            if results.count == maxSuggestions { break }
        }
        return results
    }

    private static func cleanLine(_ rawLine: String) -> String? {
        var line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
        line = QuickReplies.trimmingLeadingBullets(line)
        line = line.replacingOccurrences(of: #"^[0-9０-９]+[.、．:：)]\s*"#, with: "", options: .regularExpression)
        line = line.replacingOccurrences(of: #"^\[[^\]]*\]\s*[:：]?\s*"#, with: "", options: .regularExpression)
        line = line.replacingOccurrences(
            of: #"^(选项|回复|用户|温和|玩笑|推进剧情|简洁|建议)\s*[一二三四0-9]?\s*[:：]?\s*"#,
            with: "",
            options: .regularExpression
        )
        if line.count >= 2 && ((line.hasPrefix("“") && line.hasSuffix("”"))
                               || (line.hasPrefix("\"") && line.hasSuffix("\""))
                               || (line.hasPrefix("「") && line.hasSuffix("」"))) {
            line = String(line.dropFirst().dropLast())
        }
        line = line.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !line.isEmpty, !line.hasSuffix("："), !line.hasSuffix(":") else { return nil }
        return line
    }
}
