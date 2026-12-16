import Foundation

/// 多角色群聊触发模式（IOS-QA-28）。
enum GroupReplyMode: String, Codable, CaseIterable, Hashable, Sendable {
    /// 全部成员按成员顺序依次轮流生成。
    case sequential
    /// 仅由被指定（或 @提及）的角色回复。
    case targeted

    var title: String {
        switch self {
        case .sequential: return "依次轮流"
        case .targeted: return "指定 @角色"
        }
    }
}

/// 多角色群聊中的单条消息。与角色虚拟手机「短信」严格分离。
struct GroupChatMessage: Codable, Identifiable, Equatable, Hashable, Sendable {
    enum SenderKind: String, Codable, Hashable, Sendable {
        case user
        case persona
    }

    var id = UUID()
    var senderKind: SenderKind
    var personaID: Persona.ID?
    var speakerName: String?
    var text: String
    var createdAt: Date = Date()
    var isComplete: Bool?
    var isError: Bool?
    var localOnly: Bool?
    var mentionedPersonaIDs: [Persona.ID]?
    var thinking: String?
    var thinkingProvider: DisplayedThinkingProvider?

    var failed: Bool { isError == true }
    var stoppedEarly: Bool { isComplete == false && isError != true }
}

/// 多角色 AI 群聊会话（IOS-QA-28），按身份隔离持久化。
struct GroupConversation: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var title: String
    var personaIDs: [Persona.ID]
    var replyMode: GroupReplyMode = .sequential
    var messages: [GroupChatMessage] = []
    var updatedAt: Date = Date()
    var identityID: UUID?
    var isPinned: Bool?

    var previewText: String {
        let lastVisible = messages.last { !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        guard let last = lastVisible else { return "新建群聊 · 准备就绪" }
        let body = last.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if last.senderKind == .user {
            return "我: \(body)"
        }
        let speaker = last.speakerName?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let speaker, !speaker.isEmpty {
            return "\(speaker): \(body)"
        }
        return body
    }
}

enum GroupChatPolicy {
    static let minimumMembers = 2
    static let maximumMembers = 8
    static let maxHistoryMessages = 20

    static func normalizedMemberIDs(_ ids: [Persona.ID], among available: [Persona]) -> [Persona.ID] {
        let validSet = Set(available.map(\.id))
        var seen = Set<Persona.ID>()
        var ordered: [Persona.ID] = []
        for id in ids where validSet.contains(id) && seen.insert(id).inserted {
            ordered.append(id)
            if ordered.count == maximumMembers { break }
        }
        return ordered
    }

    static func sanitizedTitle(_ raw: String, members: [Persona]) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty {
            return String(trimmed.prefix(40))
        }
        let names = members.prefix(3).map { $0.name.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if names.isEmpty { return "多角色群聊" }
        let joined = names.joined(separator: "、")
        let suffix = members.count > 3 ? "等 \(members.count) 人群聊" : "的群聊"
        return String((joined + suffix).prefix(40))
    }

    /// 解析文本中的 `@角色名`（按名称长度降序匹配，避免前缀碰撞）。
    static func mentionedMembers(in text: String, members: [Persona]) -> [Persona] {
        let sortedByLength = members.sorted { $0.name.count > $1.name.count }
        var matched: [Persona] = []
        var matchedIDs = Set<Persona.ID>()
        for member in sortedByLength {
            let name = member.name.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !name.isEmpty, text.contains("@\(name)") else { continue }
            if matchedIDs.insert(member.id).inserted {
                matched.append(member)
            }
        }
        // 恢复按群成员原始顺序，同时尊重文本里出现的顺序
        return matched.sorted { lhs, rhs in
            let li = text.range(of: "@\(lhs.name)")?.lowerBound ?? text.endIndex
            let ri = text.range(of: "@\(rhs.name)")?.lowerBound ?? text.endIndex
            return li < ri
        }
    }

    /// 按群聊回复模式、显式选中角色与 `@提及` 决定本轮需要发言的成员列表。
    static func resolvedSpeakers(
        text: String,
        mode: GroupReplyMode,
        explicitTargetID: Persona.ID?,
        members: [Persona]
    ) -> [Persona] {
        guard !members.isEmpty else { return [] }
        if mode == .targeted {
            if let explicitTargetID, let explicit = members.first(where: { $0.id == explicitTargetID }) {
                return [explicit]
            }
            let mentioned = mentionedMembers(in: text, members: members)
            if !mentioned.isEmpty { return mentioned }
            return [members[0]]
        }
        // sequential：全员按成员列表顺序依次轮流生成
        return members
    }

    static func speakerSystemPrompt(
        speaker: Persona,
        baseSystemPrompt: String,
        group: GroupConversation,
        members: [Persona],
        identityName: String
    ) -> String {
        let otherNames = members.filter { $0.id != speaker.id }.map(\.name).joined(separator: "、")
        let resolvedUser = identityName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? PromptComposer.userName : identityName
        let rules = """
        # 多角色群聊当前情境
        - 群聊名称：\(group.title)
        - 当前群成员：用户「\(resolvedUser)」、你（\(speaker.name)）\(otherNames.isEmpty ? "" : "、其它角色（\(otherNames)）")
        - 回复要求：当前只轮到你「\(speaker.name)」发言。请完全代入自己的人设与世界观关系自然接话，**绝对不要替其它角色代写台词，也不要在开头输出「[\(speaker.name)]：」之类标签**。
        """
        return baseSystemPrompt.isEmpty ? rules : "\(baseSystemPrompt)\n\n\(rules)"
    }

    /// 将群聊历史转换并隔离成当前发言角色的上下文：
    /// 只有该角色自己的消息作为 `.assistant`，用户和其它 AI 角色消息均作为带说话人标签的 `.user` 输入，防止多角色身份混淆。
    static func requestMessages(
        from history: [GroupChatMessage],
        speaker: Persona,
        members: [Persona],
        cloud: Bool,
        maxMessages: Int = maxHistoryMessages
    ) -> [ChatMessage] {
        let nameMap = Dictionary(uniqueKeysWithValues: members.map { ($0.id, $0.name) })
        let filtered = history.filter { message in
            if message.isError == true || message.isComplete == false { return false }
            if cloud && message.localOnly == true { return false }
            return !message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }.suffix(maxMessages)

        var converted: [ChatMessage] = []
        for msg in filtered {
            let trimmed = msg.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if msg.senderKind == .user {
                converted.append(ChatMessage(role: .user, text: "【用户】\(trimmed)", createdAt: msg.createdAt))
            } else if msg.personaID == speaker.id {
                converted.append(ChatMessage(role: .assistant, text: trimmed, createdAt: msg.createdAt))
            } else {
                let otherName = msg.personaID.flatMap { nameMap[$0] } ?? msg.speakerName ?? "群友"
                converted.append(ChatMessage(role: .user, text: "【\(otherName)】\(trimmed)", createdAt: msg.createdAt))
            }
        }
        // 确保结尾以 user 消息收口且不以 assistant 开头，保证本地/云端会话模板兼容
        while converted.first?.role == .assistant {
            converted.removeFirst()
        }
        if converted.last?.role != .user {
            converted.append(ChatMessage(role: .user, text: "请作为「\(speaker.name)」继续在群里自然回应。"))
        }
        return converted
    }
}
