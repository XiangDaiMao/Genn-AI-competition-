import Foundation

/// 单次本地推理产生或估算的 Token 统计样本（仅本机模型，不包含云端账单）。
struct LocalTokenUsageSample: Equatable, Hashable, Sendable {
    let inputTokens: Int
    let outputTokens: Int
    let isEstimated: Bool

    var totalTokens: Int { max(0, inputTokens) + max(0, outputTokens) }
}

/// Token 计数器的累计/单次快照；支持旧档 Optional 兼容。
struct TokenUsageCounters: Codable, Equatable, Hashable, Sendable {
    var inputTokens: Int = 0
    var outputTokens: Int = 0
    var isEstimated: Bool = false
    var updatedAt: Date?

    var totalTokens: Int { max(0, inputTokens) + max(0, outputTokens) }

    mutating func add(_ sample: LocalTokenUsageSample, at date: Date = Date()) {
        inputTokens = max(0, inputTokens) + max(0, sample.inputTokens)
        outputTokens = max(0, outputTokens) + max(0, sample.outputTokens)
        if sample.isEstimated { isEstimated = true }
        updatedAt = date
    }
}

/// 单个会话在指定本地模型下的 Token 消耗记录。
struct ConversationTokenUsage: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id: UUID { conversationID }
    var conversationID: UUID
    var identityID: UUID?
    var conversationTitle: String?
    var lastTurn: TokenUsageCounters?
    var cumulative: TokenUsageCounters

    init(
        conversationID: UUID,
        identityID: UUID? = nil,
        conversationTitle: String? = nil,
        lastTurn: TokenUsageCounters? = nil,
        cumulative: TokenUsageCounters = TokenUsageCounters()
    ) {
        self.conversationID = conversationID
        self.identityID = identityID
        self.conversationTitle = conversationTitle
        self.lastTurn = lastTurn
        self.cumulative = cumulative
    }
}

/// 按本地模型聚合的 Token 用量统计（含最近一次、累计及按会话明细）。
struct LocalModelTokenStats: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id: UUID { modelID }
    var modelID: UUID
    var modelName: String
    var lastTurn: TokenUsageCounters?
    var cumulative: TokenUsageCounters
    var conversations: [ConversationTokenUsage]?

    init(
        modelID: UUID,
        modelName: String,
        lastTurn: TokenUsageCounters? = nil,
        cumulative: TokenUsageCounters = TokenUsageCounters(),
        conversations: [ConversationTokenUsage]? = nil
    ) {
        self.modelID = modelID
        self.modelName = modelName
        self.lastTurn = lastTurn
        self.cumulative = cumulative
        self.conversations = conversations
    }

    /// 按身份隔离返回会话明细（兼容早期未写入 identityID 的条目）。
    func visibleConversations(for identityID: UUID?) -> [ConversationTokenUsage] {
        (conversations ?? [])
            .filter { entry in
                guard let identityID, let entryIdentity = entry.identityID else { return true }
                return entryIdentity == identityID
            }
            .sorted {
                let lhsDate = $0.cumulative.updatedAt ?? .distantPast
                let rhsDate = $1.cumulative.updatedAt ?? .distantPast
                if lhsDate != rhsDate { return lhsDate > rhsDate }
                return $0.conversationID.uuidString < $1.conversationID.uuidString
            }
    }
}

/// 当底层框架（例如部分 LiteRT-LM 后端或中途终止）未提供精确分词计数时的估算器。
/// 调用方使用本估算器产出样本时必须保持 `isEstimated == true`，绝不把估算值冒充精确分词结果。
enum LocalTokenEstimator {
    static func estimateTokens(for text: String) -> Int {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return 0 }
        var units = 0.0
        for scalar in trimmed.unicodeScalars {
            if scalar.properties.isIdeographic || (0x3000...0x9FFF).contains(scalar.value)
                || (0xAC00...0xD7AF).contains(scalar.value) {
                units += 1.15
            } else if CharacterSet.whitespacesAndNewlines.contains(scalar) {
                units += 0.15
            } else {
                units += 0.35
            }
        }
        return max(1, Int(ceil(units)))
    }

    static func estimateSample(inputText: String, outputText: String) -> LocalTokenUsageSample {
        LocalTokenUsageSample(
            inputTokens: estimateTokens(for: inputText),
            outputTokens: estimateTokens(for: outputText),
            isEstimated: true
        )
    }
}

/// 本地模型 Token 用量的纯逻辑读写、合并与重置策略。
enum LocalTokenStatsPolicy {
    static func record(
        _ sample: LocalTokenUsageSample,
        modelID: UUID,
        modelName: String,
        conversationID: UUID?,
        identityID: UUID?,
        conversationTitle: String?,
        into stats: inout [LocalModelTokenStats],
        updateLastTurn: Bool = true,
        at date: Date = Date()
    ) {
        guard sample.inputTokens > 0 || sample.outputTokens > 0 else { return }
        var turn = TokenUsageCounters()
        turn.add(sample, at: date)

        let index: Int
        if let existing = stats.firstIndex(where: { $0.modelID == modelID }) {
            index = existing
            if !modelName.isEmpty { stats[index].modelName = modelName }
        } else {
            stats.append(LocalModelTokenStats(modelID: modelID, modelName: modelName))
            index = stats.count - 1
        }

        if updateLastTurn {
            stats[index].lastTurn = turn
        }
        stats[index].cumulative.add(sample, at: date)

        guard let conversationID else { return }
        var list = stats[index].conversations ?? []
        let cleanTitle = conversationTitle?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let convIndex = list.firstIndex(where: { $0.conversationID == conversationID }) {
            if let cleanTitle, !cleanTitle.isEmpty {
                list[convIndex].conversationTitle = cleanTitle
            }
            if list[convIndex].identityID == nil {
                list[convIndex].identityID = identityID
            }
            if updateLastTurn {
                list[convIndex].lastTurn = turn
            }
            list[convIndex].cumulative.add(sample, at: date)
        } else {
            list.append(ConversationTokenUsage(
                conversationID: conversationID,
                identityID: identityID,
                conversationTitle: cleanTitle?.isEmpty == false ? cleanTitle : nil,
                lastTurn: updateLastTurn ? turn : nil,
                cumulative: turn
            ))
        }
        stats[index].conversations = list
    }

    static func resetModel(_ modelID: UUID, in stats: inout [LocalModelTokenStats]) {
        stats.removeAll { $0.modelID == modelID }
    }

    static func resetConversation(_ conversationID: UUID, modelID: UUID, in stats: inout [LocalModelTokenStats]) {
        guard let index = stats.firstIndex(where: { $0.modelID == modelID }),
              var conversations = stats[index].conversations else { return }
        conversations.removeAll { $0.conversationID == conversationID }
        stats[index].conversations = conversations.isEmpty ? nil : conversations
    }

    static func resetAll(in stats: inout [LocalModelTokenStats]) {
        stats.removeAll()
    }

    static func merge(_ current: [LocalModelTokenStats], _ incoming: [LocalModelTokenStats]) -> [LocalModelTokenStats] {
        var result = current
        for item in incoming {
            if let existingIndex = result.firstIndex(where: { $0.modelID == item.modelID }) {
                var merged = result[existingIndex]
                merged.cumulative.inputTokens += max(0, item.cumulative.inputTokens)
                merged.cumulative.outputTokens += max(0, item.cumulative.outputTokens)
                merged.cumulative.isEstimated = merged.cumulative.isEstimated || item.cumulative.isEstimated
                if let incomingDate = item.cumulative.updatedAt,
                   incomingDate > (merged.cumulative.updatedAt ?? .distantPast) {
                    merged.cumulative.updatedAt = incomingDate
                    if let last = item.lastTurn { merged.lastTurn = last }
                }
                var byConv = merged.conversations ?? []
                for conv in item.conversations ?? [] {
                    if let cIdx = byConv.firstIndex(where: { $0.conversationID == conv.conversationID }) {
                        byConv[cIdx].cumulative.inputTokens += max(0, conv.cumulative.inputTokens)
                        byConv[cIdx].cumulative.outputTokens += max(0, conv.cumulative.outputTokens)
                        byConv[cIdx].cumulative.isEstimated = byConv[cIdx].cumulative.isEstimated || conv.cumulative.isEstimated
                        if let incomingDate = conv.cumulative.updatedAt,
                           incomingDate > (byConv[cIdx].cumulative.updatedAt ?? .distantPast) {
                            byConv[cIdx].cumulative.updatedAt = incomingDate
                            if let last = conv.lastTurn { byConv[cIdx].lastTurn = last }
                        }
                    } else {
                        byConv.append(conv)
                    }
                }
                merged.conversations = byConv.isEmpty ? nil : byConv
                result[existingIndex] = merged
            } else {
                result.append(item)
            }
        }
        return result
    }
}
