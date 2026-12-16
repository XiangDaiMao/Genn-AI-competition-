import Foundation

/// 全量数据 ZIP 导入导出（兼容 Moments v2 ZIP 格式，不含任何 API 密钥）。
enum FullBackup {
    static let schema = "luma.full_backup"
    static let version = 1

    enum Failure: LocalizedError {
        case invalidData
        case unsupportedVersion
        case noData

        var errorDescription: String? {
            switch self {
            case .invalidData: "备份文件不含可识别的数据。"
            case .unsupportedVersion: "备份版本不受支持。"
            case .noData: "备份内没有可导入的数据。"
            }
        }
    }

    struct Manifest: Codable, Equatable, Sendable {
        let schema: String
        let version: Int
        let exportedAt: Date
        let activeIdentityID: UUID
        let containsSecrets: Bool
    }

    /// 跨身份共享的非敏感配置（API Key 仅保留在钥匙串，绝不写入备份）。
    struct SharedConfig: Codable, Equatable, Sendable {
        var personas: [Persona]
        var presets: [PromptPreset]?
        var connections: [Connection]
        var activeConnectionID: Connection.ID?
        var localModels: [LocalModel]?
        var activeLocalModelID: LocalModel.ID?
        var replySource: ReplySource?
        var localTokenStats: [LocalModelTokenStats]?
        var membership: MembershipLevel?
        var autoMoments: Bool?
        var momentPrompt: String?
        var momentOneShotPrompt: String?
        var incomingCallSettings: IncomingCallSettings?
        var incomingCallPlans: [IncomingCallPlan]?
        var replyAssistSettings: ReplyAssistSettings? = nil
        var sparkEnabled: Bool? = nil
        var sparkReminderEnabled: Bool? = nil
        var defaultThoughtLinkTurns: Int? = nil
        var virtualPhoneSettings: VirtualPhoneSettings? = nil
    }

    /// 单个身份作用域内的完整资料快照。
    struct IdentityProfile: Codable, Sendable {
        var identityID: UUID
        var conversations: [Conversation]
        var whispers: [Whisper]?
        var worlds: [StoryWorld]?
        var memories: [MemoryEntry]?
        var memorySummarySettings: MemorySummarySettings?
        var groupConversations: [GroupConversation]? = nil
        var virtualPhones: [VirtualPhoneBox]? = nil
    }

    struct Preferences: Codable, Equatable, Sendable {
        var language: String?
        var showProviderThinking: Bool?
        var showGenerationActivity: Bool?
    }

    struct ArchiveInput: Sendable {
        var identities: [Identity]
        var activeIdentityID: UUID
        var library: ChatData
        var profiles: [UUID: ChatData]
        var moments: [Moment]
        var preferences: Preferences?
    }

    struct Imported {
        enum Kind { case full, momentsOnly }

        let kind: Kind
        let identities: [Identity]
        let shared: SharedConfig?
        let profiles: [IdentityProfile]
        let moments: [Moment]
        let preferences: Preferences?
        let savedAttachments: [ImageAttachment]
        let targetIdentityID: UUID
    }

    struct ImportSummary: Equatable, Sendable {
        var importedIdentities: Int = 0
        var importedPersonas: Int = 0
        var importedConversations: Int = 0
        var importedWorlds: Int = 0
        var importedMemories: Int = 0
        var importedMoments: Int = 0
        var importedConnections: Int = 0
        var importedLocalModels: Int = 0
    }

    private static func personaWithoutSecrets(_ persona: Persona) -> Persona {
        var copy = persona
        copy.voiceProfile?.customAPIKey = ""
        return copy
    }

    // MARK: - 导出

    static func makeArchive(
        _ input: ArchiveInput,
        attachments: AttachmentStore = .shared,
        exportedAt: Date = Date()
    ) async throws -> Data {
        var entries: [String: Data] = [:]
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]

        let manifest = Manifest(
            schema: schema,
            version: version,
            exportedAt: exportedAt,
            activeIdentityID: input.activeIdentityID,
            containsSecrets: false
        )
        entries["backup_manifest.json"] = try encoder.encode(manifest)
        entries["identities.json"] = try encoder.encode(input.identities)

        // 清除任何测试备注中可能存在的非必要文本，且绝不写入 API Key。
        let sanitizedConnections = input.library.connections.map { conn -> Connection in
            var copy = conn
            copy.lastTestMessage = nil
            return copy
        }
        let shared = SharedConfig(
            personas: input.library.personas.map(personaWithoutSecrets),
            presets: input.library.presets,
            connections: sanitizedConnections,
            activeConnectionID: input.library.activeConnectionID,
            localModels: input.library.localModels,
            activeLocalModelID: input.library.activeLocalModelID,
            replySource: input.library.replySource,
            localTokenStats: input.library.localTokenStats,
            membership: input.library.membership,
            autoMoments: input.library.autoMoments,
            momentPrompt: input.library.momentPrompt,
            momentOneShotPrompt: input.library.momentOneShotPrompt,
            incomingCallSettings: input.library.incomingCallSettings,
            incomingCallPlans: input.library.incomingCallPlans,
            replyAssistSettings: input.library.replyAssistSettings,
            sparkEnabled: input.library.sparkEnabled,
            sparkReminderEnabled: input.library.sparkReminderEnabled,
            defaultThoughtLinkTurns: input.library.defaultThoughtLinkTurns,
            virtualPhoneSettings: input.library.virtualPhoneSettings
        )
        entries["shared.json"] = try encoder.encode(shared)

        if let preferences = input.preferences {
            entries["preferences.json"] = try encoder.encode(preferences)
        }

        // 收集各身份的独立会话、悄悄话、世界观（含关系与群组）及记忆。
        var allAttachments: [ImageAttachment] = []
        allAttachments.append(contentsOf: input.identities.compactMap(\.avatar))
        allAttachments.append(contentsOf: input.library.personas.compactMap(\.avatar))

        for identity in input.identities {
            let chat = input.profiles[identity.id] ?? ChatData(identityID: identity.id)
            let profile = IdentityProfile(
                identityID: identity.id,
                conversations: chat.conversations,
                whispers: chat.whispers,
                worlds: chat.worlds,
                memories: chat.memories,
                memorySummarySettings: chat.memorySummarySettings,
                groupConversations: chat.groupConversations,
                virtualPhones: chat.virtualPhones
            )
            entries["profiles/\(identity.id.uuidString).json"] = try encoder.encode(profile)
            for conv in chat.conversations {
                for message in conv.messages {
                    if let items = message.attachments {
                        allAttachments.append(contentsOf: items)
                    }
                }
            }
        }

        entries["moments_all.json"] = try encoder.encode(input.moments)
        for moment in input.moments {
            allAttachments.append(contentsOf: moment.attachments)
        }

        var packedFilenames = Set<String>()
        for attachment in allAttachments {
            try Task.checkCancellation()
            let cleanName = ImageAttachment.sanitizedFilename(attachment.filename)
            guard packedFilenames.insert(cleanName).inserted else { continue }
            guard let url = await attachments.url(for: attachment),
                  let bytes = try? Data(contentsOf: url, options: .mappedIfSafe),
                  !bytes.isEmpty else { continue }
            entries["attachments/\(cleanName)"] = bytes
        }

        // 同时写入活跃身份的 Moments v2 兼容载荷（若存在动态），保证与朋友圈 ZIP v2 互认。
        let activeMoments = input.moments.filter { $0.identityID == input.activeIdentityID }
        let activeIdentity = input.identities.first { $0.id == input.activeIdentityID } ?? .default
        if !activeMoments.isEmpty,
           let compatArchive = try? await MomentBackup.makeArchive(
               moments: activeMoments, identity: activeIdentity, attachments: attachments
           ),
           let compatEntries = try? PortableZip.unpack(compatArchive) {
            for (key, value) in compatEntries where entries[key] == nil {
                entries[key] = value
            }
        }

        return try PortableZip.pack(entries)
    }

    // MARK: - 导入解析与附件还原

    static func readArchive(
        _ archive: Data,
        currentIdentityID: Identity.ID,
        attachments: AttachmentStore = .shared
    ) async throws -> Imported {
        let entries = try PortableZip.unpack(archive, include: isSafeZipEntry)
        let decoder = JSONDecoder()

        guard let manifestData = entries["backup_manifest.json"] else {
            // 无全量清单时，按朋友圈 v2 ZIP 兼容导入。
            guard entries["data.json"] != nil else { throw Failure.invalidData }
            let momentsImport = try await MomentBackup.readArchive(
                archive, identityID: currentIdentityID, attachments: attachments
            )
            return Imported(
                kind: .momentsOnly,
                identities: [],
                shared: nil,
                profiles: [],
                moments: momentsImport.moments,
                preferences: nil,
                savedAttachments: momentsImport.savedImages,
                targetIdentityID: currentIdentityID
            )
        }

        let manifest = try decoder.decode(Manifest.self, from: manifestData)
        guard manifest.schema == schema else { throw Failure.invalidData }
        guard manifest.version == version else { throw Failure.unsupportedVersion }

        var identities = try entries["identities.json"].map { try decoder.decode([Identity].self, from: $0) } ?? []
        var shared = try entries["shared.json"].map { try decoder.decode(SharedConfig.self, from: $0) }
        var profiles: [IdentityProfile] = []
        for (name, data) in entries where name.hasPrefix("profiles/") && name.hasSuffix(".json") {
            profiles.append(try decoder.decode(IdentityProfile.self, from: data))
        }
        var moments = try entries["moments_all.json"].map { try decoder.decode([Moment].self, from: $0) } ?? []
        let preferences = try entries["preferences.json"].map { try decoder.decode(Preferences.self, from: $0) }

        if identities.isEmpty && shared == nil && profiles.isEmpty && moments.isEmpty {
            throw Failure.noData
        }

        // 先还原附件并建立「旧文件名 -> 新落盘 ImageAttachment」映射；任意步骤失败自动回滚。
        var filenameMap: [String: ImageAttachment] = [:]
        var savedImages: [ImageAttachment] = []
        do {
            for (name, bytes) in entries.sorted(by: { $0.key < $1.key }) where name.hasPrefix("attachments/") {
                try Task.checkCancellation()
                let originalName = String(name.dropFirst("attachments/".count))
                guard !originalName.isEmpty, !bytes.isEmpty else { continue }
                let saved = try await attachments.save(imageData: bytes, suggestedName: originalName)
                filenameMap[ImageAttachment.sanitizedFilename(originalName)] = saved
                savedImages.append(saved)
            }
        } catch {
            for image in savedImages { await attachments.remove(image) }
            throw error
        }

        func remap(_ attachment: ImageAttachment?) -> ImageAttachment? {
            guard let attachment else { return nil }
            let key = ImageAttachment.sanitizedFilename(attachment.filename)
            return filenameMap[key] ?? attachment
        }

        identities = identities.map { identity in
            var copy = identity
            copy.avatar = remap(identity.avatar)
            return copy
        }

        if var s = shared {
            s.personas = s.personas.map { persona in
                var copy = personaWithoutSecrets(persona)
                copy.avatar = remap(persona.avatar)
                return copy
            }
            shared = s
        }

        profiles = profiles.map { profile in
            var copy = profile
            copy.conversations = profile.conversations.map { conv in
                var nextConv = conv
                nextConv.messages = conv.messages.map { msg in
                    var nextMsg = msg
                    if let items = msg.attachments {
                        nextMsg.attachments = items.compactMap { remap($0) }
                    }
                    return nextMsg
                }
                return nextConv
            }
            return copy
        }

        moments = moments.map { moment in
            var copy = moment
            copy.image = remap(moment.image)
            if let list = moment.images {
                copy.images = list.compactMap { remap($0) }
            }
            if let image = copy.image {
                copy.imageFilename = image.filename
            }
            return copy
        }

        return Imported(
            kind: .full,
            identities: identities,
            shared: shared,
            profiles: profiles,
            moments: moments,
            preferences: preferences,
            savedAttachments: savedImages,
            targetIdentityID: currentIdentityID
        )
    }

    private static func isSafeZipEntry(_ name: String) -> Bool {
        guard !name.isEmpty, !name.hasPrefix("/") else { return false }
        return !name.split(separator: "/").contains("..")
    }

    // MARK: - 按身份合并纯逻辑（不覆盖现有 API 密钥）

    static func mergeIdentities(_ current: [Identity], _ incoming: [Identity]) -> (merged: [Identity], added: Int) {
        var result = current
        var added = 0
        for item in incoming {
            if let idx = result.firstIndex(where: { $0.id == item.id }) {
                if (result[idx].bio?.isEmpty != false), let bio = item.bio, !bio.isEmpty {
                    result[idx].bio = bio
                }
                if result[idx].avatar == nil, let avatar = item.avatar {
                    result[idx].avatar = avatar
                }
            } else {
                result.append(item)
                added += 1
            }
        }
        if !result.contains(where: { $0.id == Identity.defaultID }) {
            result.insert(.default, at: 0)
        }
        return (result, added)
    }

    static func mergeSharedLibrary(
        current: ChatData,
        incoming: SharedConfig,
        summary: inout ImportSummary
    ) -> ChatData {
        var next = current

        // 1) 角色按 ID 合并
        let existingPersonaIDs = Set(next.personas.map(\.id))
        let newPersonas = incoming.personas.filter { !existingPersonaIDs.contains($0.id) }
        next.personas.append(contentsOf: newPersonas)
        summary.importedPersonas += newPersonas.count

        // 2) 提示词预设按 ID 合并
        var presets = next.presets ?? []
        let existingPresetIDs = Set(presets.map(\.id))
        for preset in incoming.presets ?? [] where !existingPresetIDs.contains(preset.id) {
            presets.append(preset)
        }
        next.presets = presets.isEmpty ? nil : presets

        // 3) 云端连接按 ID 合并（绝不触碰或覆盖现有钥匙串密钥）
        let existingConnIDs = Set(next.connections.map(\.id))
        let newConns = incoming.connections.filter { !existingConnIDs.contains($0.id) }.map { conn -> Connection in
            var copy = conn
            copy.lastTestMessage = nil
            return copy
        }
        next.connections.append(contentsOf: newConns)
        summary.importedConnections += newConns.count
        if next.activeConnectionID == nil {
            next.activeConnectionID = incoming.activeConnectionID
        }

        // 4) 本地模型非敏感配置与 Token 统计合并
        var models = next.localModels ?? []
        let existingModelIDs = Set(models.map(\.id))
        let newModels = (incoming.localModels ?? []).filter { !existingModelIDs.contains($0.id) }
        models.append(contentsOf: newModels)
        next.localModels = models.isEmpty ? nil : models
        summary.importedLocalModels += newModels.count
        if next.activeLocalModelID == nil {
            next.activeLocalModelID = incoming.activeLocalModelID
        }
        if next.replySource == nil {
            next.replySource = incoming.replySource
        }

        if let incomingStats = incoming.localTokenStats {
            let mergedStats = LocalTokenStatsPolicy.merge(next.localTokenStats ?? [], incomingStats)
            next.localTokenStats = mergedStats.isEmpty ? nil : mergedStats
        }

        // 5) 会员 / 朋友圈设置 / 主动来电（非敏感配置）
        if next.membership == nil { next.membership = incoming.membership }
        if next.autoMoments == nil { next.autoMoments = incoming.autoMoments }
        if (next.momentPrompt ?? "").isEmpty { next.momentPrompt = incoming.momentPrompt }
        if (next.momentOneShotPrompt ?? "").isEmpty { next.momentOneShotPrompt = incoming.momentOneShotPrompt }
        if next.incomingCallSettings == nil { next.incomingCallSettings = incoming.incomingCallSettings }
        if let incomingPlans = incoming.incomingCallPlans {
            var plans = next.incomingCallPlans ?? []
            let existingPlanIDs = Set(plans.map(\.planId))
            plans.append(contentsOf: incomingPlans.filter { !existingPlanIDs.contains($0.planId) })
            next.incomingCallPlans = plans.isEmpty ? nil : plans
        }
        if next.replyAssistSettings == nil { next.replyAssistSettings = incoming.replyAssistSettings }
        if next.sparkEnabled == nil { next.sparkEnabled = incoming.sparkEnabled }
        if next.sparkReminderEnabled == nil { next.sparkReminderEnabled = incoming.sparkReminderEnabled }
        if next.defaultThoughtLinkTurns == nil { next.defaultThoughtLinkTurns = incoming.defaultThoughtLinkTurns }
        if next.virtualPhoneSettings == nil { next.virtualPhoneSettings = incoming.virtualPhoneSettings }

        return next
    }

    static func mergeIdentityProfile(
        current: ChatData,
        incoming: IdentityProfile,
        validPersonaIDs: Set<Persona.ID>,
        summary: inout ImportSummary
    ) -> ChatData {
        var next = current
        next.identityID = incoming.identityID

        // 1) 会话按 ID 合并；同一会话内按消息 ID 补充缺失消息
        var conversations = next.conversations
        for incConv in incoming.conversations {
            if let idx = conversations.firstIndex(where: { $0.id == incConv.id }) {
                let existingMsgIDs = Set(conversations[idx].messages.map(\.id))
                let extra = incConv.messages.filter { !existingMsgIDs.contains($0.id) }
                if !extra.isEmpty {
                    conversations[idx].messages.append(contentsOf: extra)
                    conversations[idx].messages.sort {
                        ($0.createdAt ?? .distantPast) < ($1.createdAt ?? .distantPast)
                    }
                    conversations[idx].updatedAt = max(conversations[idx].updatedAt, incConv.updatedAt)
                }
            } else {
                var copy = incConv
                copy.identityID = incoming.identityID
                conversations.append(copy)
                summary.importedConversations += 1
            }
        }
        next.conversations = conversations

        // 2) 悄悄话按 ID 合并
        if let incWhispers = incoming.whispers {
            var whispers = next.whispers ?? []
            let existingIDs = Set(whispers.map(\.id))
            whispers.append(contentsOf: incWhispers.filter { !existingIDs.contains($0.id) })
            next.whispers = whispers.isEmpty ? nil : whispers
        }

        // 3) Preserve full world content, merge additively, and remap world-scoped
        // memories if a unique same-title world already exists on this device.
        var worldIDMap: [UUID: UUID] = [:]
        if let incWorlds = incoming.worlds {
            var worlds = next.worlds ?? []
            for incWorld in incWorlds {
                let title = incWorld.title.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !title.isEmpty, title.count <= 50,
                      incWorld.summary.count <= 64_000 else { continue }
                let idIndex = worlds.firstIndex(where: { $0.id == incWorld.id })
                let sameTitle = worlds.indices.filter {
                    worlds[$0].title.trimmingCharacters(in: .whitespacesAndNewlines)
                        .caseInsensitiveCompare(title) == .orderedSame
                }
                // An ambiguous name must not silently choose the wrong storyline.
                guard idIndex != nil || sameTitle.count <= 1 else { continue }
                let index = idIndex ?? sameTitle.first
                let existing = index.map { worlds[$0] }
                let reserved = Set(worlds.enumerated().flatMap { idx, world in
                    idx == index ? [] : Array(world.personaIDs)
                })
                let merged = StoryWorldPolicy.mergedImportedWorld(
                    incWorld, into: existing,
                    validPersonaIDs: validPersonaIDs,
                    occupiedByOtherWorlds: reserved,
                    mappedRole: { validPersonaIDs.contains($0) ? $0 : nil }
                )
                if let index {
                    worlds[index] = merged
                } else {
                    worlds.append(merged)
                    summary.importedWorlds += 1
                }
                worldIDMap[incWorld.id] = merged.id
            }
            next.worlds = worlds.isEmpty ? nil : worlds
        }

        // 4) 独立记忆按 ID 与去重键合并
        if let incMemories = incoming.memories {
            var memories = next.memories ?? []
            var existingIDs = Set(memories.map(\.id))
            var existingKeys = Set(memories.map(MemoryPolicy.dedupeKey))
            for entry in incMemories {
                var scoped = entry
                scoped.identityID = incoming.identityID
                if let worldID = scoped.worldID {
                    scoped.worldID = worldIDMap[worldID] ?? worldID
                }
                // Keep historical orphaned scopes intact: a role may have moved
                // or a world may have been deleted after the memory was written.
                // MemoryScope.matches prevents these records from becoming global.
                guard !scoped.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { continue }
                let key = MemoryPolicy.dedupeKey(scoped)
                if existingIDs.insert(scoped.id).inserted && existingKeys.insert(key).inserted {
                    memories.append(scoped)
                    summary.importedMemories += 1
                }
            }
            next.memories = memories.isEmpty ? nil : memories
        }

        if next.memorySummarySettings == nil {
            next.memorySummarySettings = incoming.memorySummarySettings
        }

        // 5) 多角色群聊（IOS-QA-28）按群 ID 与消息 ID 合并
        if let incGroups = incoming.groupConversations {
            var groups = next.groupConversations ?? []
            for incGroup in incGroups {
                if let idx = groups.firstIndex(where: { $0.id == incGroup.id }) {
                    let existingMsgIDs = Set(groups[idx].messages.map(\.id))
                    let extra = incGroup.messages.filter { !existingMsgIDs.contains($0.id) }
                    if !extra.isEmpty {
                        groups[idx].messages.append(contentsOf: extra)
                        groups[idx].messages.sort { $0.createdAt < $1.createdAt }
                        groups[idx].updatedAt = max(groups[idx].updatedAt, incGroup.updatedAt)
                    }
                } else {
                    var copy = incGroup
                    copy.identityID = incoming.identityID
                    groups.append(copy)
                }
            }
            next.groupConversations = groups.isEmpty ? nil : groups
        }

        // 6) TA 的手机虚拟手机数据（IOS-QA-29～31）按角色 ID 合并短信/二手/备忘录
        if let incPhones = incoming.virtualPhones {
            var phones = next.virtualPhones ?? []
            for incBox in incPhones {
                guard validPersonaIDs.contains(incBox.personaID) else { continue }
                if let idx = phones.firstIndex(where: {
                    $0.personaID == incBox.personaID && $0.identityID == incoming.identityID
                }) {
                    for incThread in incBox.smsThreads {
                        if let tIdx = phones[idx].smsThreads.firstIndex(where: { $0.id == incThread.id }) {
                            let existingSmsIDs = Set(phones[idx].smsThreads[tIdx].messages.map(\.id))
                            phones[idx].smsThreads[tIdx].messages.append(contentsOf: incThread.messages.filter { !existingSmsIDs.contains($0.id) })
                        } else {
                            phones[idx].smsThreads.append(incThread)
                        }
                    }
                    let existingListings = Set(phones[idx].listings.map(\.id))
                    phones[idx].listings.append(contentsOf: incBox.listings.filter { !existingListings.contains($0.id) })
                    let existingMemos = Set(phones[idx].memos.map(\.id))
                    phones[idx].memos.append(contentsOf: incBox.memos.filter { !existingMemos.contains($0.id) })
                    phones[idx].diary = mergeOptionalPhoneItems(phones[idx].diary, incBox.diary)
                    phones[idx].heartSamples = mergeOptionalPhoneItems(phones[idx].heartSamples, incBox.heartSamples)
                    phones[idx].agentRecords = mergeOptionalPhoneItems(phones[idx].agentRecords, incBox.agentRecords)
                    phones[idx].aiExchanges = mergeOptionalPhoneItems(phones[idx].aiExchanges, incBox.aiExchanges)
                    phones[idx].wishes = mergeOptionalPhoneItems(phones[idx].wishes, incBox.wishes)
                } else {
                    var copy = incBox
                    copy.identityID = incoming.identityID
                    phones.append(copy)
                }
            }
            next.virtualPhones = phones.isEmpty ? nil : phones
        }

        return next
    }

    private static func mergeOptionalPhoneItems<Item: Identifiable>(
        _ current: [Item]?, _ incoming: [Item]?
    ) -> [Item]? where Item.ID: Hashable {
        guard let incoming else { return current }
        var output = current ?? []
        var seen = Set(output.map(\.id))
        output.append(contentsOf: incoming.filter { seen.insert($0.id).inserted })
        return output
    }

    static func mergeMoments(_ current: [Moment], _ incoming: [Moment]) -> (merged: [Moment], added: Int) {
        var result = current
        var seen = Set(current.map { "\($0.identityID.uuidString)|\($0.id.uuidString)" })
        var added = 0
        for moment in incoming {
            let key = "\(moment.identityID.uuidString)|\(moment.id.uuidString)"
            if seen.insert(key).inserted {
                result.append(moment)
                added += 1
            }
        }
        return (result.sorted { $0.createdAt > $1.createdAt }, added)
    }
}
