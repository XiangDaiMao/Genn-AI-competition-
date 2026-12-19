import Foundation
import Observation
#if canImport(Network)
import Network
#endif
#if canImport(os)
import os
#endif
#if canImport(UserNotifications)
import UserNotifications
#endif

/// 角色专属模型的只读解析结果（对齐 Android `RoleModelSelector` 的状态展示）。
///
/// 不新增任何持久字段：`Persona.preferredModelRef` + `preferredModelSource`
/// 已经能表达「跟随全局 / 指定本地模型 / 指定云端连接」。这里只把
/// `replyTarget(for:)` 的信息补成 UI 可显示的状态，**失效时不自动回落**。
enum PersonaModelStatus: Equatable {
    /// 没有角色专属绑定，跟随全局回复来源（本地/云端）。
    case followsGlobal(ReplySource)
    case boundLocal(LocalModel?)
    case boundCloud(Connection?)
    /// 绑定存在但当前会员等级无法使用（附带连接名）。
    case locked(String)
    /// 原引用的模型/连接已删除，或 ref 本身非法（附带原始 ref）。
    case missing(String)
}

@MainActor @Observable
final class ChatStore {
    enum SiriChatPresentation: Equatable {
        case conversation(Conversation.ID)
        case chooseRole(String)
    }

    struct DownloadState {
        let attempt: UUID
        let model: CatalogModel
        let preferredSource: ModelDownloadSource
        var source: ModelDownloadSource?
        var received: Int64 = 0
        var verifying = false
        var cancelling = false
        var pausing = false
        var paused = false
    }

    enum ReplyTarget {
        case local(LocalModel?)
        case cloud(Connection?)
        case appleIntelligence
        case unavailable

        var localModel: LocalModel? {
            if case .local(let model) = self { return model }
            return nil
        }

        var localID: LocalModel.ID? { localModel?.id }

        var connectionID: Connection.ID? {
            if case .cloud(let connection) = self { return connection?.id }
            return nil
        }
    }

    /// 云端失败后的可恢复动作；`StoreError` 据此显示「改用本地」（对齐 Android snackbar 动作）。
    struct RecoveryAction: Equatable {
        let conversationID: Conversation.ID
    }

    /// 最近一次「检出敏感信息、自动改走本地」的提示；聊天页据此显示提示条。
    struct PrivacyRerouteNotice: Equatable {
        let conversationID: Conversation.ID
        let kinds: [SensitiveInfoKind]
        let modelName: String?
    }

    struct IncomingVoiceCallSession: Identifiable, Equatable {
        var id = UUID()
        let conversationID: Conversation.ID
        let persona: Persona
    }

    private var data = ChatData()
    private var library = ChatData()
    private(set) var generatingFor: Conversation.ID?
    private(set) var generatingGroupFor: GroupConversation.ID?
    private(set) var generatingGroupSpeakerID: Persona.ID?
    private(set) var partialGroupReply = ""
    private(set) var partialGroupThinking = ""
    private(set) var partialGroupThinkingProvider: DisplayedThinkingProvider?
    private(set) var generatingStandalone = false
    private(set) var partialReply = ""
    /// Independent cloud generation streams while local model remains single-task.
    private(set) var parallelCloudReply: [Conversation.ID: String] = [:]
    private(set) var parallelCloudThinking: [Conversation.ID: String] = [:]
    @ObservationIgnored private var parallelCloudTasks: [Conversation.ID: Task<Void, Never>] = [:]
    /// Prevent cancelled streams from appending into a newer run of the same conversation.
    @ObservationIgnored private var parallelCloudAttempts: [Conversation.ID: UUID] = [:]

    func isGeneratingConversation(_ id: Conversation.ID) -> Bool {
        generatingFor == id || parallelCloudTasks[id] != nil
    }

    func stop(in id: Conversation.ID) {
        if let task = parallelCloudTasks[id] { task.cancel() }
        else if generatingFor == id { stop() }
    }
    var siriChatPresentation: SiriChatPresentation?
    /// Siri can launch the existing in-app hands-free AI call UI for a chosen role.
    var siriVoiceCallPresentation: IncomingVoiceCallSession?
    /// Request to open an active-identity AI group chat after a Siri/App Intent workflow.
    var siriGroupPresentationID: GroupConversation.ID?
    /// AI 主动来电当前 UI 状态（响铃 / 预览 / 接听中 / 空闲）。
    private(set) var incomingCallState = IncomingCallUiState()
    /// AI 主动来电设置页的操作提示文案。
    var incomingCallNotice: String?
    /// 接听主动来电后拉起的实时语音通话会话。
    var activeIncomingVoiceCall: IncomingVoiceCallSession?
    /// 正在生成的、服务商授权展示的思考内容。
    private(set) var partialThinking = ""
    private(set) var partialThinkingProvider: DisplayedThinkingProvider?
    var showProviderThinking: Bool {
        didSet {
            preferences.set(showProviderThinking, forKey: "chat.showProviderThinking")
            if !showProviderThinking { partialThinking = "" }
        }
    }
    var showGenerationActivity: Bool {
        didSet {
            preferences.set(showGenerationActivity, forKey: "chat.showGenerationActivity")
            if !showGenerationActivity { generationActivity?.hide() }
        }
    }
    private(set) var loadingLocalModel = false
    // Android keeps this in the root chat view model for the lifetime of the app session.
    var deepThinking = false
    /// 用户点过「停止」、但生成任务还没收尾的过渡态（对齐 Android `ChatViewModel.isStopping`）。
    /// footer 显示「正在停止…」；`finish` / 取消复位时清零。
    private(set) var isStopping = false
    /// 最近一次聊天生成注入请求的 system 提示词（只读、不持久化）。
    /// 用于确认本地/云端请求都使用 `PromptComposer` 的统一结果（App 测试断言）。
    private(set) var lastGeneratedSystemPrompt: String?
    /// 最近一次聊天生成实际传给模型的消息（只读、不持久化）。
    /// 已按 E9 过滤历史、按 C3 注入本地图片占位；供 App 测试断言请求内容。
    private(set) var lastGeneratedMessages: [ChatMessage]?
    /// 云端请求失败后缓存一次恢复动作，供 UI 一键改用本地；任何新请求都会清掉。
    private(set) var recoveryAction: RecoveryAction?
    /// 最近一次因敏感信息自动改走本地的提示；显示后由 UI 调用 `dismissPrivacyReroute()` 收起。
    private(set) var privacyReroute: PrivacyRerouteNotice?
    /// 每个会话最近一次生成的结构化路由凭证（仅内存态，不含原文/密钥/映射）。
    private(set) var latestRouteEvidence: [Conversation.ID: RouteEvidence] = [:]
    /// 当前检测到的网络质量（由 `NWPathMonitor` 更新；仅用于端云协同路由参考）。
    private(set) var currentNetworkQuality: NetworkQuality = .unknown
    /// 智能体 / 多智能体运行时的轻量状态提示（例如「正在调用 calculator」）。
    private(set) var agentStatusText: String?
    /// 「每次询问」隐私策略触发的待确认请求（仅内存态，不含密钥）。
    struct PrivacyApprovalRequest: Identifiable, Equatable {
        let id = UUID()
        let conversationID: Conversation.ID
        let text: String
        let attachments: [ImageAttachment]
        let deepThinking: Bool
        let kinds: [SensitiveInfoKind]
        let hasLocalFallback: Bool
    }
    private(set) var pendingPrivacyApproval: PrivacyApprovalRequest?
    /// 实验指标快照（内存缓存，由 `experimentStore` 加载/刷新）。
    private(set) var experimentRecords: [GenerationRecord] = []
    private(set) var experimentPrices: [String: ProviderPrice] = [:]
    /// 对照实验运行状态。
    private(set) var runningBenchmark = false
    private(set) var benchmarkProgress: (done: Int, total: Int)?
    /// 上次未正常结束的本地模型加载提示（启动时仅消费一次）。
    private(set) var lastInterruptedLoad: InterruptedLoad?
    /// 快捷回复建议只属于生成它的会话；切换会话或开始新请求时清空。
    private(set) var quickReplies: [String] = []
    private(set) var quickRepliesLoading = false
    private(set) var quickRepliesConversationID: Conversation.ID?
    private(set) var importingModel = false
    private(set) var downloadState: DownloadState?
    var error: String?

    // 默认身份的文件同时保存共享角色、连接与模型配置。
    private let libraryFile: URL
    private var file: URL
    private let credentials: any ConnectionCredentials
    private let identities: IdentityStore?
    private let modelFiles: LocalModelFiles
    private let downloadDirectory: URL
    private let cloudChat: CloudChat
    private let localInference = LocalInference()
    private let liteRTInference = LiteRTInference()
    private let experimentStore: ExperimentStore
    private let loadGuard: LocalLoadGuard
    @ObservationIgnored private var idleUnloadTask: Task<Void, Never>?
    @ObservationIgnored private var benchmarkTask: Task<Void, Never>?
    @ObservationIgnored private var approvedPrivacyOnce = false
    private var canWrite = true
    private var canWriteLibrary = true
    @ObservationIgnored private var generation: Task<Void, Never>?
    @ObservationIgnored private var generationAttempt: UUID?
    @ObservationIgnored private var groupGenerationTask: Task<Void, Never>?
    @ObservationIgnored private var groupGenerationAttempt: UUID?
    @ObservationIgnored private let generationActivity: ChatGenerationActivity?
    @ObservationIgnored private let preferences: UserDefaults
    @ObservationIgnored private var identitySession = UUID()
    @ObservationIgnored private var lastAutoMomentAt: Date?
    @ObservationIgnored private var downloadTask: Task<Void, Never>?
    @ObservationIgnored private var pendingRegeneratedFrom: ChatMessage.ID?
    private struct PendingSparkTurn {
        let title: String
        let theme: String
        let emoji: String
        let thoughtPrompt: String?
    }

    @ObservationIgnored private var quickRepliesTask: Task<Void, Never>?
    @ObservationIgnored private var quickRepliesAttempt: UUID?
    @ObservationIgnored private var quickRepliesAnchorID: ChatMessage.ID?
    @ObservationIgnored private var quickRepliesDismissedAnchor: [Conversation.ID: ChatMessage.ID] = [:]
    @ObservationIgnored private var pendingSparkTurn: PendingSparkTurn?
    @ObservationIgnored private var memorySummaryTask: Task<Void, Never>?
    @ObservationIgnored private var memorySummaryRevision = UUID()
    @ObservationIgnored private var memorySummaryConversation: Conversation.ID?
    @ObservationIgnored private var lastMemorySummary: [Conversation.ID: Date] = [:]
    /// 已经由 `enterConversation` 处理过开场白的会话（内存态，对齐 Android `greetedConversations`）。
    /// 清空会话后再次进入不会重复开场；删除会话 / 切换身份时清理。
    @ObservationIgnored private var greetedConversationIDs: Set<Conversation.ID> = []
    @ObservationIgnored private let incomingAnswerGuard = IncomingCallAnswerGuard()
    @ObservationIgnored private var incomingRingingTimeoutTask: Task<Void, Never>?
    @ObservationIgnored private var incomingSchedulerTask: Task<Void, Never>?
    #if canImport(Network)
    @ObservationIgnored private var pathMonitor: NWPathMonitor?
    #endif

    init(
        file: URL? = nil,
        credentials: any ConnectionCredentials = CredentialStore(),
        identities: IdentityStore? = nil,
        cloudChat: CloudChat = CloudChat(),
        preferences: UserDefaults = .standard,
        generationActivity: ChatGenerationActivity? = nil
    ) {
        self.preferences = preferences
        self.generationActivity = generationActivity
        showProviderThinking = preferences.object(forKey: "chat.showProviderThinking") as? Bool ?? true
        showGenerationActivity = preferences.object(forKey: "chat.showGenerationActivity") as? Bool ?? true
        let file = file ?? identities?.dataFile(for: Identity.defaultID) ?? URL.applicationSupportDirectory
            .appending(path: "LumaLocal", directoryHint: .isDirectory)
            .appending(path: "chat.json")
        libraryFile = file
        self.file = file
        self.credentials = credentials
        self.identities = identities
        self.cloudChat = cloudChat
        let baseDir = file.deletingLastPathComponent()
        experimentStore = ExperimentStore(baseDirectory: baseDir)
        loadGuard = LocalLoadGuard(baseDirectory: baseDir)
        modelFiles = LocalModelFiles(directory: baseDir
            .appending(path: "Models", directoryHint: .isDirectory))
        downloadDirectory = file.deletingLastPathComponent().appending(path: "Downloads", directoryHint: .isDirectory)
        do {
            library = try Self.loadProfile(file, identityID: Identity.defaultID)
        } catch {
            canWriteLibrary = false
        }
        seedMissingPresets()
        if let identities {
            let migrated = migrateLibrary(from: identities)
            let active = identities.activeIdentityID
            useIdentity(active, dataFile: identities.dataFile(for: active))
            if !migrated, error == nil { error = "无法合并旧身份中的共享设置。请检查本机资料文件。" }
        } else {
            data = library
            canWrite = canWriteLibrary
            if !canWrite { error = "无法读取本机的聊天资料。请先恢复资料文件。" }
        }
        startNetworkMonitoring()
        if edgeCloudSettings.loadGuard {
            lastInterruptedLoad = loadGuard.takeInterrupted()
        }
        Task { @MainActor [weak self] in
            await self?.refreshExperimentRecords()
        }
    }

    private static func loadProfile(_ file: URL, identityID: Identity.ID) throws -> ChatData {
        var profile = try readSnapshot(file) ?? ChatData(personas: [])
        profile.identityID = identityID
        if identityID == Identity.defaultID && profile.personas.isEmpty { profile.personas = [.assistant] }
        return profile
    }

    private static func readSnapshot(_ file: URL) throws -> ChatData? {
        do {
            return try JSONDecoder().decode(ChatData.self, from: Data(contentsOf: file))
        } catch CocoaError.fileReadNoSuchFile {
            return nil
        }
    }

    private func migrateLibrary(from identities: IdentityStore) -> Bool {
        guard canWriteLibrary else { return false }
        var next = library
        var migrated = next.migratedIdentityIDs ?? []
        for identity in identities.identities where identity.id != Identity.defaultID && !migrated.contains(identity.id) {
            do {
                if let legacy = try Self.readSnapshot(identities.dataFile(for: identity.id)) {
                    next.personas = Self.merge(next.personas, legacy.personas)
                    next.connections = Self.merge(next.connections, legacy.connections)
                    next.localModels = Self.merge(next.localModels ?? [], legacy.localModels ?? [])
                    next.activeConnectionID = next.activeConnectionID ?? legacy.activeConnectionID
                    next.activeLocalModelID = next.activeLocalModelID ?? legacy.activeLocalModelID
                    next.replySource = next.replySource ?? legacy.replySource
                }
                migrated.append(identity.id)
            } catch {
                // Keep the source untouched and retry if the profile is recovered.
                continue
            }
        }
        guard migrated != (next.migratedIdentityIDs ?? []) else { return true }
        next.migratedIdentityIDs = migrated
        return persistLibrary(next)
    }

    private static func merge<Item: Identifiable>(_ current: [Item], _ legacy: [Item]) -> [Item] {
        var ids = Set(current.map(\.id))
        return current + legacy.filter { ids.insert($0.id).inserted }
    }

    // MARK: - 提示词预设播种（对齐 Android PromptPresetRepository.ensureDefaults）

    /// 载入 profile 时补齐缺失的内置预设（旧数据升级；Android `AppContainer` 启动时
    /// 也会调用 `ensureDefaults()`）。已有预设（含用户自建）保持原样。
    ///
    /// 只有 library 文件已经存在时才立刻落盘：全新资料沿用既有「首次保存才创建 chat.json」
    /// 的行为，种子先进内存，下一次任意共享配置写入时一起持久化。
    private func seedMissingPresets() {
        var next = library
        guard Self.appendMissingPresets(to: &next) else { return }
        library = next
        if canWriteLibrary, FileManager.default.fileExists(atPath: libraryFile.path) {
            _ = persistLibrary(next)
        }
    }

    /// 只追加缺失的内置预设，不覆盖已有内容（恢复默认由 `restoreDefaultPresets()` 负责）。
    private static func appendMissingPresets(to data: inout ChatData) -> Bool {
        var presets = data.presets ?? []
        let existing = Set(presets.map(\.id))
        let missing = PersonaPresets.builtins.filter { !existing.contains($0.id) }
        guard !missing.isEmpty else { return false }
        presets.append(contentsOf: missing)
        data.presets = presets
        return true
    }

    var activeConnection: Connection? {
        if let selected = library.connections.first(where: { $0.id == library.activeConnectionID }),
           connectionIsUsable(selected.id) { return selected }
        return library.connections.first
    }

    var membershipLevel: MembershipLevel { library.membership ?? .free }
    var canAddConnection: Bool { membershipLevel == .pro || library.connections.isEmpty }
    var autoMoments: Bool { library.autoMoments ?? false }
    var momentPrompt: String { library.momentPrompt ?? "" }
    var momentOneShotPrompt: String { library.momentOneShotPrompt ?? "" }

    func connectionIsUsable(_ id: Connection.ID) -> Bool {
        if membershipLevel == .pro { return library.connections.contains { $0.id == id } }
        return library.connections.first?.id == id
    }

    enum RedeemResult {
        case success(MembershipLevel), invalid, alreadyUsed, saveFailed
    }

    func redeem(_ code: String) -> RedeemResult {
        guard let digest = MembershipCodes.digest(of: code),
              let level = MembershipCodes.levels[digest] else { return .invalid }
        var next = library
        var used = next.redeemedCodeDigests ?? []
        guard used.insert(digest).inserted else { return .alreadyUsed }
        next.redeemedCodeDigests = used
        applyMembership(level, to: &next)
        return persistLibrary(next) ? .success(level) : .saveFailed
    }

    func setMembershipLevel(_ level: MembershipLevel) {
        var next = library
        applyMembership(level, to: &next)
        _ = persistLibrary(next)
    }

    private func applyMembership(_ level: MembershipLevel, to data: inout ChatData) {
        data.membership = level
        if level != .pro { data.activeConnectionID = data.connections.first?.id }
    }

    func setAutoMoments(_ enabled: Bool) {
        guard membershipLevel.allowsAutoMoments else { return }
        var next = library
        next.autoMoments = enabled
        _ = persistLibrary(next)
    }

    func saveMomentPrompts(defaultPrompt: String, oneShot: String) -> Bool {
        guard membershipLevel.allowsCustomMomentPrompt else { return false }
        var next = library
        next.momentPrompt = String(defaultPrompt.prefix(2_000))
        next.momentOneShotPrompt = String(oneShot.prefix(2_000))
        return persistLibrary(next)
    }

    var canAutoGenerateMoments: Bool {
        guard membershipLevel.allowsAutoMoments, autoMoments, replySource == .cloud,
              let connection = activeConnection, connection.endpoint != nil,
              !connection.model.isEmpty, let key = try? credentials.read(for: connection.id),
              !connection.requiresKey || !key.isEmpty else { return false }
        // 已知 QA echo/mock 验收服务不能用于自动朋友圈（对齐 Android isTestService 判定）。
        return !connection.isTestService
    }

    func beginAutomaticMoments() -> Bool {
        guard canAutoGenerateMoments, generatingFor == nil, !generatingStandalone, !visiblePersonas.isEmpty else { return false }
        let now = Date()
        if let lastAutoMomentAt, now.timeIntervalSince(lastAutoMomentAt) < 30 { return false }
        lastAutoMomentAt = now
        return true
    }

    var replySource: ReplySource {
        library.replySource ?? (activeConnection == nil ? .local : .cloud)
    }

    var localModels: [LocalModel] { library.localModels ?? [] }

    var activeLocalModel: LocalModel? {
        localModels.first { $0.id == library.activeLocalModelID }
    }

    // MARK: - 本地模型 Token 用量统计（IOS-QA-11）

    var localTokenStats: [LocalModelTokenStats] {
        library.localTokenStats ?? []
    }

    func tokenStats(for modelID: LocalModel.ID) -> LocalModelTokenStats? {
        localTokenStats.first { $0.modelID == modelID }
    }

    func localModelFileExists(_ model: LocalModel) -> Bool {
        FileManager.default.fileExists(atPath: modelFiles.url(for: model.id, format: model.fileFormat).path)
    }

    @discardableResult
    func recordLocalTokenUsage(
        _ sample: LocalTokenUsageSample,
        model: LocalModel,
        conversationID: Conversation.ID?,
        updateLastTurn: Bool = true
    ) -> Bool {
        guard sample.totalTokens > 0 else { return false }
        var next = library
        var stats = next.localTokenStats ?? []
        let title = conversationID.flatMap { id in
            data.conversations.first(where: { $0.id == id })?.title
        }
        LocalTokenStatsPolicy.record(
            sample,
            modelID: model.id,
            modelName: model.name,
            conversationID: conversationID,
            identityID: activeIdentityID,
            conversationTitle: title,
            into: &stats,
            updateLastTurn: updateLastTurn
        )
        next.localTokenStats = stats.isEmpty ? nil : stats
        return persistLibrary(next, reportError: false)
    }

    @discardableResult
    func resetLocalTokenStats(for modelID: LocalModel.ID) -> Bool {
        var next = library
        var stats = next.localTokenStats ?? []
        LocalTokenStatsPolicy.resetModel(modelID, in: &stats)
        next.localTokenStats = stats.isEmpty ? nil : stats
        return persistLibrary(next)
    }

    @discardableResult
    func resetLocalTokenStats(for modelID: LocalModel.ID, conversationID: Conversation.ID) -> Bool {
        var next = library
        var stats = next.localTokenStats ?? []
        LocalTokenStatsPolicy.resetConversation(conversationID, modelID: modelID, in: &stats)
        next.localTokenStats = stats.isEmpty ? nil : stats
        return persistLibrary(next)
    }

    @discardableResult
    func resetAllLocalTokenStats() -> Bool {
        var next = library
        next.localTokenStats = nil
        return persistLibrary(next)
    }

    // MARK: - 身份可见性

    var activeIdentityID: Identity.ID? {
        data.identityID ?? Identity.defaultID
    }

    var currentIdentity: Identity {
        identities?.activeIdentity ?? .default
    }

    var siriSenderName: String { identities?.activeIdentity.name ?? Identity.default.name }

    private func isVisible(identityID: UUID?) -> Bool {
        guard let identityID else { return true }
        return identityID == activeIdentityID
    }

    var visiblePersonas: [Persona] {
        library.personas.isEmpty ? [.assistant] : library.personas
    }

    var visibleConversations: [Conversation] {
        data.conversations.filter { isVisible(identityID: $0.identityID) }
            .sorted {
                let lhsPinned = $0.isPinned == true
                let rhsPinned = $1.isPinned == true
                if lhsPinned != rhsPinned { return lhsPinned }
                return $0.updatedAt > $1.updatedAt
            }
    }


    /// Explicit opt-in is required before the watch receives cloud credentials.
    func watchIndependentCloudConfiguration(for conversationID: Conversation.ID) -> [String: String]? {
        guard let conversation = visibleConversations.first(where: { $0.id == conversationID }),
              !personaIsDeleted(for: conversation) else { return nil }
        let persona = persona(for: conversation)
        guard case let .cloud(connection?) = replyTarget(for: persona),
              !connection.isTestService,
              let endpoint = connection.endpoint, endpoint.scheme == "https",
              let secret = key(for: connection), !secret.isEmpty else { return nil }
        let role = generationPersona(
            persona, identity: identities?.activeIdentity, deepThinking: false, cloud: true,
            thoughtLink: conversation.thoughtLink
        )
        return [
            "endpoint": endpoint.absoluteString,
            "model": connection.model,
            "systemPrompt": String(role.systemPrompt.prefix(12000)),
            "roleName": persona.name,
            "kind": connection.kind.rawValue,
            "key": secret
        ]
    }


    // MARK: - Watch <-> iPhone portable text turns

    /// The Watch receives only ordinary completed text, never private voice turns,
    /// model thinking, attachment bytes, errors or other identities' conversations.
    func exportWatchTextHistory(in conversationID: Conversation.ID) -> [WatchSyncedTurn]? {
        guard let conversation = visibleConversations.first(where: { $0.id == conversationID }) else {
            return nil
        }
        return conversation.messages.filter {
            $0.localOnly != true && $0.isError != true && $0.isComplete != false
                && ($0.attachments ?? []).isEmpty
                && $0.locationCard == nil && $0.sparkCard == nil
                && !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }.suffix(30).map {
            WatchSyncedTurn(id: $0.id, role: $0.role.rawValue,
                            text: String($0.text.prefix(2500)), createdAt: $0.createdAt ?? conversation.updatedAt)
        }
    }

    /// Merge Watch-generated turns without starting another AI completion.
    /// Returns acknowledged IDs (including repeats) only after persistence succeeds.
    @discardableResult
    func importWatchTextHistory(_ turns: [WatchSyncedTurn], in conversationID: Conversation.ID) -> [UUID] {
        guard turns.count <= 30, let index = conversationIndex(for: conversationID),
              !isGeneratingConversation(conversationID) else { return [] }
        let safe = turns.filter {
            ($0.role == "user" || $0.role == "assistant")
                && !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                && $0.text.count <= 2500
                && $0.createdAt > Date().addingTimeInterval(-365 * 86400)
                && $0.createdAt <= Date().addingTimeInterval(86400)
        }
        guard safe.count == turns.count, Set(safe.map(\.id)).count == safe.count else { return [] }
        var updated = data
        var known = Set(updated.conversations[index].messages.map(\.id))
        var didChange = false
        for turn in safe {
            guard known.insert(turn.id).inserted else { continue }
            var message = ChatMessage(role: turn.role == "assistant" ? .assistant : .user, text: turn.text)
            message.id = turn.id
            message.createdAt = turn.createdAt
            updated.conversations[index].messages.append(message)
            didChange = true
        }
        guard didChange else { return safe.map(\.id) }
        updated.conversations[index].messages.sort {
            ($0.createdAt ?? .distantPast) < ($1.createdAt ?? .distantPast)
        }
        updated.conversations[index].updatedAt = Date()
        guard persist(updated) else { return [] }
        return safe.map(\.id)
    }

    /// Message excerpts require separate opt-in; previously synced Watch inboxes stay metadata-only.
    func watchInboxSnapshot(enabled: Bool, includePreviews: Bool = false) -> WatchInboxSnapshot {
        guard enabled else { return .disabled }
        let conversations = visibleConversations.prefix(WatchInboxSnapshot.limit).map { conversation in
            let title = conversation.messages.first {
                $0.role == .user && $0.localOnly != true
                    && !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }.map { String($0.text.prefix(36)) }
            let previews: [WatchMessagePreview] = includePreviews
                ? conversation.messages.filter { message in
                    message.localOnly != true && message.isError != true &&
                        (message.role != .assistant || message.isComplete != false) &&
                        !message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                }.suffix(WatchInboxSnapshot.maxPreviewMessages).map { message in
                    WatchMessagePreview(
                        fromRole: message.role == .assistant,
                        text: String(message.text.trimmingCharacters(in: .whitespacesAndNewlines)
                            .prefix(WatchInboxSnapshot.maxPreviewCharacters)),
                        createdAt: message.createdAt
                    )
                } : []
            return WatchConversation(
                id: conversation.id, title: title,
                roleName: String(persona(for: conversation).name.prefix(48)),
                updatedAt: conversation.updatedAt, unread: conversation.isUnread == true,
                pinned: conversation.isPinned == true, previews: previews
            )
        }
        return WatchInboxSnapshot(enabled: true, conversations: conversations)
    }

    var visibleConnections: [Connection] {
        library.connections
    }

    private func conversationIndex(for id: Conversation.ID) -> Int? {
        data.conversations.firstIndex { $0.id == id && isVisible(identityID: $0.identityID) }
    }

    func setConversationPinned(_ id: Conversation.ID, pinned: Bool) {
        guard let index = conversationIndex(for: id),
              (data.conversations[index].isPinned == true) != pinned else { return }
        var next = data
        next.conversations[index].isPinned = pinned
        _ = persist(next)
    }

    func setConversationRead(_ id: Conversation.ID, read: Bool) {
        guard let index = conversationIndex(for: id),
              (data.conversations[index].isUnread == true) == read else { return }
        var next = data
        next.conversations[index].isUnread = !read
        _ = persist(next)
    }

    /// 切换会话文件。模型导入和下载使用共享配置，可跨身份继续。
    func useIdentity(_ id: Identity.ID, dataFile: URL) {
        siriChatPresentation = nil
        cancelMemorySummary()
        memorySummaryConversation = nil
        lastMemorySummary.removeAll()
        identitySession = UUID()
        generationActivity?.end(generationAttempt, phase: .stopped)
        generation?.cancel()
        generation = nil
        generationAttempt = nil
        generatingFor = nil
        for task in parallelCloudTasks.values { task.cancel() }
        parallelCloudTasks.removeAll()
        parallelCloudAttempts.removeAll()
        parallelCloudReply.removeAll()
        parallelCloudThinking.removeAll()
        groupGenerationTask?.cancel()
        groupGenerationTask = nil
        groupGenerationAttempt = nil
        generatingGroupFor = nil
        generatingGroupSpeakerID = nil
        partialGroupReply = ""
        partialGroupThinking = ""
        partialGroupThinkingProvider = nil
        loadingLocalModel = false
        partialReply = ""
        partialThinking = ""
        partialThinkingProvider = nil
        isStopping = false
        pendingRegeneratedFrom = nil
        error = nil
        recoveryAction = nil
        clearQuickReplies()
        quickRepliesDismissedAnchor.removeAll()
        pendingSparkTurn = nil
        // 草稿只属于当前身份的内存会话，切身份时全部作废（Android ViewModel 重建语义）。
        drafts.removeAll()
        siriDraftImages.removeAll()
        siriDraftImageRevision += 1
        // 开场白「已进入」集合同样是内存态：新身份的空会话重新按需注入（Android ViewModel 重建语义）。
        greetedConversationIDs.removeAll()

        file = dataFile
        do {
            if file == libraryFile {
                guard canWriteLibrary else { throw CocoaError(.fileReadCorruptFile) }
                data = library
            } else {
                data = try Self.loadProfile(dataFile, identityID: id)
            }
            canWrite = true
        } catch {
            data = ChatData(identityID: id)
            canWrite = false
            self.error = "无法读取本机的聊天资料。请先恢复资料文件。"
        }
    }

    // MARK: - 草稿（内存；对齐 Android ViewModel 的 draft 与 P2-2 B7）

    /// 会话草稿，按会话 ID 存放。Android 的草稿同样只存在 ViewModel 内存里，
    /// 进程重启即丢失，因此**不写入 chat.json**，也不新增持久化字段。
    /// 空串等价于没有草稿（`setDraft("", for:)` 即清除）。
    private var drafts: [Conversation.ID: String] = [:]
    private var siriDraftImages: [Conversation.ID: [ImageAttachment]] = [:]
    private(set) var siriDraftImageRevision = 0

    func takeSiriDraftImages(for conversationID: Conversation.ID) -> [ImageAttachment] {
        let images = siriDraftImages.removeValue(forKey: conversationID) ?? []
        return images
    }

    func draft(for id: Conversation.ID) -> String {
        drafts[id] ?? ""
    }

    func setDraft(_ text: String, for id: Conversation.ID) {
        if text.isEmpty {
            drafts[id] = nil
        } else {
            drafts[id] = text
        }
    }

    func clearDraft(for id: Conversation.ID) {
        drafts[id] = nil
    }

    // MARK: - 既有模型管理

    func selectReplySource(_ source: ReplySource) {
        clearQuickReplies()
        var next = library
        next.replySource = source
        _ = persistLibrary(next)
    }

    func selectLocalModel(_ id: LocalModel.ID) {
        guard localModels.contains(where: { $0.id == id }) else { return }
        clearQuickReplies()
        var next = library
        next.activeLocalModelID = id
        next.replySource = .local
        _ = persistLibrary(next)
    }

    func deleteLocalModel(_ id: LocalModel.ID) async {
        guard generatingFor == nil, !generatingStandalone, !importingModel, downloadState == nil,
              let model = localModels.first(where: { $0.id == id }) else { return }
        clearQuickReplies()
        await discardPreparedModels()
        guard generatingFor == nil, !generatingStandalone, !importingModel, downloadState == nil,
              localModels.contains(where: { $0.id == id }) else { return }
        let previous = library
        let remaining = localModels.filter { $0.id != id }
        var next = previous
        next.localModels = remaining
        if next.activeLocalModelID == id { next.activeLocalModelID = remaining.first?.id }
        guard persistLibrary(next) else { return }
        do {
            try FileManager.default.removeItem(at: modelFiles.url(for: id, format: model.fileFormat))
        } catch let error as CocoaError where error.code == .fileNoSuchFile || error.code == .fileReadNoSuchFile {
            // The model's file may already have been removed outside the app.
        } catch {
            _ = persistLibrary(previous)
            self.error = "无法删除模型文件。请稍后重试。"
        }
    }

    func unloadLocalModel() async {
        guard generatingFor == nil, !generatingStandalone else { return }
        var next = library
        next.activeLocalModelID = nil
        guard persistLibrary(next) else { return }
        clearQuickReplies()
        await discardPreparedModels()
    }

    @discardableResult
    func importLocalModel(_ url: URL) async -> Bool {
        guard canWriteLibrary, !importingModel, downloadState == nil else { return false }
        importingModel = true
        defer { importingModel = false }
        do {
            let model = try await modelFiles.importFile(url)
            return try await saveInstalledModel(model)
        } catch {
            self.error = error.localizedDescription
        }
        return false
    }

    func download(_ model: CatalogModel, preferredSource: ModelDownloadSource = .huggingFace) {
        guard canWriteLibrary, !importingModel, downloadState == nil else { return }
        if let existing = localModels.first(where: { $0.catalogID == model.id }) {
            selectLocalModel(existing.id)
            return
        }
        startDownload(model, preferredSource: preferredSource)
    }

    private func partialFile(for model: CatalogModel) -> URL {
        downloadDirectory.appending(path: model.sha256 + ".partial")
    }

    func savedDownloadBytes(for model: CatalogModel) -> Int64 {
        ModelDownloader.receivedBytes(at: partialFile(for: model))
    }

    private func startDownload(_ model: CatalogModel, preferredSource: ModelDownloadSource) {
        let attempt = UUID()
        let file = partialFile(for: model)
        error = nil
        downloadState = DownloadState(attempt: attempt, model: model, preferredSource: preferredSource,
                                      received: ModelDownloader.receivedBytes(at: file))
        downloadTask = Task {
            defer {
                downloadTask = nil
                if downloadState?.pausing == true && downloadState?.cancelling == false {
                    downloadState?.received = ModelDownloader.receivedBytes(at: file)
                    downloadState?.pausing = false
                    downloadState?.paused = true
                } else {
                    if downloadState?.cancelling == true { try? FileManager.default.removeItem(at: file) }
                    downloadState = nil
                }
            }
            var lastError: Error?
            for source in model.downloadSources(preferred: preferredSource) {
                guard !Task.isCancelled else { return }
                downloadState?.source = source
                for retryIndex in 0..<2 {
                    guard !Task.isCancelled else { return }
                    do {
                        try await ModelDownloader().fetch(model, from: source, into: file) { received in
                            Task { @MainActor in
                                guard self.downloadState?.attempt == attempt,
                                      self.downloadState?.source == source,
                                      self.downloadState?.paused == false else { return }
                                let previous = self.downloadState?.received ?? 0
                                if received < previous || received >= model.byteCount || received - previous >= 1024 * 1024 {
                                    self.downloadState?.received = received
                                }
                            }
                        }
                        downloadState?.verifying = true
                        let installed = try await modelFiles.installDownload(file, model: model)
                        _ = try await saveInstalledModel(installed)
                        return
                    } catch {
                        guard !Task.isCancelled else { return }
                        if downloadState?.verifying == true || ModelDownloader.shouldDiscardPartial(for: error) {
                            try? FileManager.default.removeItem(at: file)
                            downloadState?.verifying = false
                            downloadState?.received = 0
                        }
                        lastError = error
                        if retryIndex == 0 && (error as? URLError != nil || ModelDownloader.shouldDiscardPartial(for: error)) {
                            try? await Task.sleep(for: .milliseconds(800))
                            continue
                        }
                        break
                    }
                }
            }
            if let lastError { self.error = lastError.localizedDescription }
        }
    }

    func pauseDownload() {
        guard let state = downloadState, !state.verifying, !state.paused, !state.pausing, !state.cancelling else { return }
        downloadState?.pausing = true
        downloadTask?.cancel()
    }

    func resumeDownload() {
        guard let state = downloadState, state.paused, downloadTask == nil else { return }
        startDownload(state.model, preferredSource: state.preferredSource)
    }

    func cancelDownload() {
        guard let state = downloadState else { return }
        if state.paused {
            try? FileManager.default.removeItem(at: partialFile(for: state.model))
            downloadState = nil
            return
        }
        downloadState?.cancelling = true
        downloadTask?.cancel()
    }

    private func saveInstalledModel(_ model: LocalModel) async throws -> Bool {
        if !Task.isCancelled {
            var next = library
            next.localModels = [model] + localModels
            next.activeLocalModelID = model.id
            next.replySource = .local
            if persistLibrary(next) { return true }
        }
        try await modelFiles.remove(model)
        return false
    }

    var conversations: [Conversation] {
        visibleConversations
    }

    func persona(for conversation: Conversation) -> Persona {
        visiblePersonas.first { $0.id == conversation.personaID } ?? .assistant
    }

    /// 会话绑定的角色是否已被删除（D9）。
    ///
    /// - 会话与聊天记录保留（对齐 Android「角色被删除后聊天记录不做删除」）；
    /// - 内置 `.assistant` 的回退不算删除：它始终可以兜底展示；
    /// - 列表行据此显示「角色已删除」，而不是静默展示回退的 Luma 名字。
    func personaIsDeleted(for conversation: Conversation) -> Bool {
        if conversation.personaID == Persona.assistant.id { return false }
        return !visiblePersonas.contains { $0.id == conversation.personaID }
    }

    /// 只创建空会话，**不**插入开场白（D1）。
    ///
    /// Android 由 ChatViewModel 在「进入没有消息的会话」时才让角色主动开场
    /// （`ChatViewModel.kt:205-219`），因此开场白与快捷回复都移到 `enterConversation`。
    func createConversation(with persona: Persona) -> Conversation.ID? {
        let conversation = Conversation(personaID: persona.id, identityID: activeIdentityID)
        var next = data
        next.conversations.append(conversation)
        guard persist(next) else { return nil }
        return conversation.id
    }

    /// Use the same model route and atomic message write as a send from the composer.
    func sendFromSiri(to roleID: Persona.ID, text: String,
                      attachments: [ImageAttachment] = [],
                      scheduledMessageID: UUID? = nil) throws -> (Conversation.ID, ChatMessage) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty || !attachments.isEmpty else { throw SiriChatFailure.emptyMessage }
        guard attachments.count <= 4 else { throw SiriChatFailure.unsupported }
        guard generatingFor == nil, generatingGroupFor == nil, !generatingStandalone else { throw SiriChatFailure.busy }
        guard let role = visiblePersonas.first(where: { $0.id == roleID }) else { throw SiriChatFailure.roleMissing }
        let configured = try resolveDestination(for: role, hasImages: !attachments.isEmpty)
        let adjusted = try privacyAdjustedDestination(configured, text: trimmed, persona: role)
        let destination = adjusted.destination
        let conversation = latestConversation(for: role)
            ?? Conversation(personaID: role.id, identityID: activeIdentityID)
        clearQuickReplies()
        recoveryAction = nil
        guard let message = startMessage(trimmed, attachments: attachments, in: conversation, destination: destination,
                                         localVoice: false, deepThinking: deepThinking, fromSiri: true,
                                         scheduledMessageID: scheduledMessageID,
                                         privacyNote: adjusted.note) else {
            throw SiriChatFailure.save
        }
        if adjusted.rerouted, let note = adjusted.note {
            privacyReroute = PrivacyRerouteNotice(conversationID: conversation.id, kinds: note.kinds,
                                                  modelName: note.localModelName)
        }
        siriChatPresentation = .conversation(conversation.id)
        return (conversation.id, message)
    }


    /// Siri and Watch use the normal selected-model generation pipeline.
    /// This waits for this specific user message, never returning a stale reply.
    func sendFromSiriAndWait(to roleID: Persona.ID, text: String,
                             attachments: [ImageAttachment] = [],
                             timeoutSeconds: TimeInterval = 55) async throws -> String {
        let (conversationID, sent) = try sendFromSiri(to: roleID, text: text, attachments: attachments)
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while generatingFor == conversationID {
            try Task.checkCancellation()
            if Date() >= deadline { throw SiriChatFailure.replyTimedOut }
            try await Task.sleep(for: .milliseconds(180))
        }
        guard let conversation = visibleConversations.first(where: { $0.id == conversationID }),
              let sentIndex = conversation.messages.firstIndex(where: { $0.id == sent.id }),
              let response = conversation.messages.dropFirst(sentIndex + 1).first(where: { $0.role == .assistant }),
              response.isError != true, response.isComplete != false,
              !response.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw SiriChatFailure.replyUnavailable
        }
        return response.text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var mostRecentSiriRoleID: Persona.ID? {
        visibleConversations
            .filter { conversation in conversation.messages.contains(where: { $0.sentFromSiri == true }) }
            .max(by: { $0.updatedAt < $1.updatedAt })?.personaID
    }


    @discardableResult
    func startRoleVoiceCallFromSiri(_ roleID: Persona.ID) throws -> Conversation.ID {
        guard let role = visiblePersonas.first(where: { $0.id == roleID }) else {
            throw SiriChatFailure.roleMissing
        }
        guard !generatingStandalone, generatingGroupFor == nil else { throw SiriChatFailure.busy }
        let conversationID: Conversation.ID
        if let existing = latestConversation(for: role) {
            conversationID = existing.id
        } else {
            guard let id = createConversation(with: role) else { throw SiriChatFailure.save }
            conversationID = id
        }
        siriVoiceCallPresentation = IncomingVoiceCallSession(
            conversationID: conversationID, persona: role
        )
        return conversationID
    }

    func manageRoleConversationFromSiri(_ roleID: Persona.ID, action: SiriConversationAction) throws -> String {
        guard let role = visiblePersonas.first(where: { $0.id == roleID }),
              let conversation = latestConversation(for: role) else { throw SiriChatFailure.historyMissing }
        switch action {
        case .pin: setConversationPinned(conversation.id, pinned: true)
        case .unpin: setConversationPinned(conversation.id, pinned: false)
        case .markRead: setConversationRead(conversation.id, read: true)
        case .markUnread: setConversationRead(conversation.id, read: false)
        case .editLastMessage, .withdrawLastMessage: throw SiriChatFailure.unsupported
        }
        return "\(role.name)的会话已\(action.displayText)"
    }

    func draftFromSiri(to roleID: Persona.ID?, text: String,
                       attachments: [ImageAttachment] = []) throws {
        guard attachments.count <= 4 else { throw SiriChatFailure.unsupported }
        if roleID == nil && !attachments.isEmpty { throw SiriChatFailure.roleMissing }
        guard let roleID else {
            siriChatPresentation = .chooseRole(text)
            return
        }
        guard let role = visiblePersonas.first(where: { $0.id == roleID }) else { throw SiriChatFailure.roleMissing }
        let latest = latestConversation(for: role)
        let conversationID: Conversation.ID
        if let latest, text.isEmpty || draft(for: latest.id).isEmpty || draft(for: latest.id) == text {
            conversationID = latest.id
        } else {
            guard let id = createConversation(with: role) else { throw SiriChatFailure.save }
            conversationID = id
        }
        if !text.isEmpty { setDraft(text, for: conversationID) }
        if !attachments.isEmpty {
            siriDraftImages[conversationID, default: []].append(contentsOf: attachments)
            siriDraftImageRevision += 1
        }
        siriChatPresentation = .conversation(conversationID)
    }

    private func latestConversation(for role: Persona) -> Conversation? {
        visibleConversations.filter { $0.personaID == role.id }.max { $0.updatedAt < $1.updatedAt }
    }

    /// 进入会话时按需注入角色开场白（对齐 Android `ChatViewModel.kt:205-219`）。
    ///
    /// 注入条件：会话属于当前身份、消息为空、角色未被删除、开场白非空白；
    /// 且同一会话在内存里只注入一次（清空会话后再次进入不重复，删除会话 / 切换身份时重置）。
    func enterConversation(_ id: Conversation.ID) {
        guard let index = conversationIndex(for: id) else { return }
        if memorySummaryConversation != id {
            cancelMemorySummary()
            memorySummaryConversation = id
        }
        setConversationRead(id, read: true)
        let conversation = data.conversations[index]
        guard conversation.messages.isEmpty, !personaIsDeleted(for: conversation) else { return }
        guard greetedConversationIDs.insert(id).inserted else { return }
        let greeting = persona(for: conversation).greeting
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !greeting.isEmpty else { return }
        var next = data
        next.conversations[index].messages.append(ChatMessage(role: .assistant, text: greeting))
        next.conversations[index].updatedAt = Date()
        guard persist(next) else { return }
        // Android 在插入开场白后立即准备快捷回复（ChatViewModel.kt:216-217）。
        maybeGenerateQuickReplies(for: id)
    }

    func savePersona(_ persona: Persona) -> Bool {
        var next = library
        let previous: Persona?
        if let index = next.personas.firstIndex(where: { $0.id == persona.id }) {
            previous = next.personas[index]
            next.personas[index] = persona
        } else {
            previous = nil
            next.personas.append(persona)
        }
        guard persistLibrary(next) else { return false }
        // 持久化成功后清理被替换 / 移除的旧照片；失败时保留旧文件，避免破坏现有角色。
        if let old = previous?.avatar, old.filename != persona.avatar?.filename {
            removeAvatarFile(old)
        }
        return true
    }

    func importRoles(_ data: Data) throws -> Int {
        let roles = try PortableProfileJSON.importRoles(data)
        var next = library
        next.personas.append(contentsOf: roles)
        guard persistLibrary(next) else { throw GenerationError(message: "无法保存导入的角色。") }
        return roles.count
    }

    func importPresets(_ data: Data) throws -> Int {
        let imported = try PortableProfileJSON.importPresets(data)
        var next = library
        next.presets = presets + imported
        guard persistLibrary(next) else { throw GenerationError(message: "无法保存导入的提示词预设。") }
        return imported.count
    }

    /// 角色照片与聊天附件共用 `AttachmentStore` 的目录；这里只做「已被替换/移除」的清理，
    /// 不做全目录 GC（无法区分聊天附件、身份头像与朋友圈图片）。
    private func removeAvatarFile(_ avatar: ImageAttachment) {
        let target = AttachmentStore.shared.fileURL(filename: avatar.filename)
        guard FileManager.default.fileExists(atPath: target.path) else { return }
        try? FileManager.default.removeItem(at: target)
    }

    func key(for connection: Connection) -> String? {
        do {
            return try credentials.read(for: connection.id)
        } catch {
            self.error = error.localizedDescription
            return nil
        }
    }

    func saveConnection(_ connection: Connection, key: String) -> Bool {
        guard canWriteLibrary else {
            error = "无法保存共享配置。"
            return false
        }
        let exists = library.connections.contains { $0.id == connection.id }
        guard exists ? connectionIsUsable(connection.id) : canAddConnection else {
            error = "当前等级只能使用一个 API 配置，PRO 可使用多个。"
            return false
        }
        guard !library.connections.contains(where: {
            $0.id != connection.id && $0.name.caseInsensitiveCompare(connection.name) == .orderedSame
        }) else {
            error = "配置名称已存在。"
            return false
        }
        do {
            // 只有确认旧值后才能修改密钥，否则保存失败时无法安全回滚。
            let previousKey = try credentials.read(for: connection.id)
            if key != previousKey { try credentials.save(key, for: connection.id) }
            var next = library
            if let index = next.connections.firstIndex(where: { $0.id == connection.id }) {
                next.connections[index] = connection
            } else {
                next.connections.append(connection)
            }
            if next.activeConnectionID == nil { next.activeConnectionID = connection.id }
            if persistLibrary(next) { return true }
            if key != previousKey { try credentials.save(previousKey, for: connection.id) }
            return false
        } catch {
            self.error = error.localizedDescription
            return false
        }
    }

    func selectConnection(_ id: Connection.ID) {
        guard connectionIsUsable(id) else { return }
        var next = library
        next.activeConnectionID = id
        _ = persistLibrary(next)
    }

    // MARK: - 新增：删除 / 参数 / 连接测试

    @discardableResult
    func deleteConversation(_ id: Conversation.ID) -> Bool {
        if quickRepliesConversationID == id { clearQuickReplies() }
        var next = data
        guard let index = conversationIndex(for: id) else { return false }
        if memorySummaryConversation == id { cancelMemorySummary() }
        if generatingFor == id { generation?.cancel() }
        parallelCloudTasks[id]?.cancel()
        parallelCloudTasks[id] = nil
        parallelCloudAttempts[id] = nil
        parallelCloudReply[id] = nil
        parallelCloudThinking[id] = nil
        next.conversations.remove(at: index)
        guard persist(next) else { return false }
        clearDraft(for: id)
        siriDraftImages[id] = nil
        greetedConversationIDs.remove(id)
        lastMemorySummary[id] = nil
        return true
    }

    /// 再次选择同一个回应会取消，不更新会话排序。
    @discardableResult
    func setTapback(_ tapback: Tapback, on messageID: ChatMessage.ID, in conversationID: Conversation.ID) -> Bool {
        guard let conversationIndex = conversationIndex(for: conversationID),
              let messageIndex = data.conversations[conversationIndex].messages.firstIndex(where: { $0.id == messageID }) else {
            return false
        }
        var next = data
        let current = next.conversations[conversationIndex].messages[messageIndex].tapback
        next.conversations[conversationIndex].messages[messageIndex].tapback =
            Tapback.toggled(current: current, selecting: tapback)
        return persist(next)
    }

    @discardableResult
    func deleteMessage(_ messageID: ChatMessage.ID, in conversationID: Conversation.ID) -> Bool {
        guard let conversationIndex = conversationIndex(for: conversationID),
              let messageIndex = data.conversations[conversationIndex].messages.firstIndex(where: { $0.id == messageID }) else {
            return false
        }
        var next = data
        next.conversations[conversationIndex].messages.remove(at: messageIndex)
        next.conversations[conversationIndex].updatedAt = Date()
        return persist(next)
    }


    // MARK: - Editing / withdrawing a locally stored user turn

    func canEditOwnMessage(_ messageID: ChatMessage.ID, in conversationID: Conversation.ID) -> Bool {
        guard !isGeneratingConversation(conversationID),
              let index = conversationIndex(for: conversationID),
              let message = data.conversations[index].messages.first(where: { $0.id == messageID }) else {
            return false
        }
        return message.role == .user && message.localOnly != true
            && (message.attachments ?? []).isEmpty
            && message.locationCard == nil && message.sparkCard == nil
    }

    @discardableResult
    func editOwnMessage(_ messageID: ChatMessage.ID, in conversationID: Conversation.ID,
                        replacingWith text: String) -> Bool {
        let cleaned = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty, cleaned.count <= 4000,
              canEditOwnMessage(messageID, in: conversationID),
              let index = conversationIndex(for: conversationID),
              let position = data.conversations[index].messages.firstIndex(where: { $0.id == messageID })
        else { return false }
        var next = data
        guard next.conversations[index].messages[position].text != cleaned else { return true }
        next.conversations[index].messages[position].text = cleaned
        next.conversations[index].messages[position].editedAt = Date()
        next.conversations[index].updatedAt = Date()
        if memorySummaryConversation == conversationID { cancelMemorySummary() }
        return persist(next)
    }

    /// Local withdrawal removes the latest user message and its following AI output.
    @discardableResult
    func withdrawLatestOwnMessage(in conversationID: Conversation.ID) -> Bool {
        guard !isGeneratingConversation(conversationID),
              let index = conversationIndex(for: conversationID),
              let position = data.conversations[index].messages.lastIndex(where: { $0.role == .user }),
              data.conversations[index].messages[position].localOnly != true else { return false }
        var next = data
        next.conversations[index].messages.removeSubrange(position...)
        next.conversations[index].updatedAt = Date()
        if memorySummaryConversation == conversationID { cancelMemorySummary() }
        if quickRepliesConversationID == conversationID { clearQuickReplies() }
        return persist(next)
    }

    func editLastRoleMessageFromSiri(_ roleID: Persona.ID, newText: String) throws -> String {
        guard let role = visiblePersonas.first(where: { $0.id == roleID }),
              let conversation = latestConversation(for: role),
              let sent = conversation.messages.last(where: { $0.role == .user })
        else { throw SiriChatFailure.historyMissing }
        guard editOwnMessage(sent.id, in: conversation.id, replacingWith: newText) else {
            throw SiriChatFailure.unsupported
        }
        return "已在臻 AI 本地修改发给\(role.name)的最新一条文字消息。原先的 AI 回复不会自动重算。"
    }

    func withdrawLastRoleMessageFromSiri(_ roleID: Persona.ID) throws -> String {
        guard let role = visiblePersonas.first(where: { $0.id == roleID }),
              let conversation = latestConversation(for: role) else { throw SiriChatFailure.historyMissing }
        guard withdrawLatestOwnMessage(in: conversation.id) else { throw SiriChatFailure.unsupported }
        return "已从臻 AI 本地聊天记录撤回发给\(role.name)的最新一轮消息及其 AI 回复。"
    }

    /// Summarize only real stored turns; cloud providers never receive local-only content.
    func summarizeRoleConversationFromSiri(_ roleID: Persona.ID, focus: String?) async throws -> String {
        guard let role = visiblePersonas.first(where: { $0.id == roleID }),
              let conversation = latestConversation(for: role) else { throw SiriChatFailure.historyMissing }
        let cloud: Bool
        if case .cloud = replyTarget(for: role) { cloud = true } else { cloud = false }
        let turns = ChatHistory.forRequest(conversation.messages, cloud: cloud)
            .filter { $0.isError != true && $0.localOnly != true && $0.localPrivacy == nil }
            .suffix(24)
        guard !turns.isEmpty else { throw SiriChatFailure.historyMissing }
        let transcript = turns.map { message in
            let speaker = message.role == .user ? siriSenderName : role.name
            return "\(speaker)：\(String(message.text.prefix(330)))"
        }.joined(separator: "\n")
        let scope = String((focus ?? "").trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
        let instruction = """
        请根据以下真实存储的聊天，准确概括重点，不要补充不存在的事实。
        \(scope.isEmpty ? "总结关键结论与待办事项。" : "本次总结重点：" + scope)
        简短列点，约 120～250 字；没有足够信息时直接说明。
        聊天记录：
        \(transcript)
        """
        return try await generateStandalone(persona: role, instruction: instruction, identity: currentIdentity,
                                            maximumTokens: 480, useRoleModel: true)
    }


    // MARK: - Siri scheduled outgoing messages

    var scheduledRoleMessages: [ScheduledRoleMessage] {
        (data.scheduledRoleMessages ?? []).sorted { $0.scheduledAt < $1.scheduledAt }
    }

    var nextScheduledRoleMessageDate: Date? {
        scheduledRoleMessages
            .filter { $0.status == .pending || $0.status == .sending }
            .map { $0.nextAttemptAt ?? $0.scheduledAt }
            .min()
    }

    func scheduleRoleMessage(to roleID: Persona.ID, text: String, at date: Date,
                             attachments: [ImageAttachment] = [],
                             scheduleReminder: Bool = true) throws -> ScheduledRoleMessage {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (!trimmed.isEmpty || !attachments.isEmpty), trimmed.count <= 4000,
              attachments.count <= 4,
              date > Date().addingTimeInterval(5), date < Date().addingTimeInterval(90 * 86400),
              (data.scheduledRoleMessages ?? []).filter({ $0.status == .pending }).count < 50 else {
            throw SiriChatFailure.unsupported
        }
        guard visiblePersonas.contains(where: { $0.id == roleID }) else { throw SiriChatFailure.roleMissing }
        var scheduled = ScheduledRoleMessage(roleID: roleID, text: trimmed, scheduledAt: date)
        scheduled.attachments = attachments.isEmpty ? nil : attachments
        var next = data
        next.scheduledRoleMessages = (next.scheduledRoleMessages ?? []) + [scheduled]
        guard persist(next) else { throw SiriChatFailure.save }
        if scheduleReminder {
            Task { await RoleMessageReminderCenter.schedule(scheduled) }
        }
        return scheduled
    }

    @discardableResult
    func cancelScheduledRoleMessage(_ id: UUID) -> Bool {
        guard let index = data.scheduledRoleMessages?.firstIndex(where: {
            $0.id == id && $0.status == .pending
        }) else { return false }
        var next = data
        next.scheduledRoleMessages?[index].status = .cancelled
        guard persist(next) else { return false }
        Task { await RoleMessageReminderCenter.cancel(id) }
        return true
    }

    @discardableResult
    func cancelLatestScheduledRoleMessage(for roleID: Persona.ID) -> Bool {
        guard let message = scheduledRoleMessages.reversed().first(where: {
            $0.roleID == roleID && $0.status == .pending
        }) else { return false }
        return cancelScheduledRoleMessage(message.id)
    }


    /// Requeue an explicitly failed scheduled message. It will be retried at the next tick.
    @discardableResult
    func retryScheduledRoleMessage(_ id: UUID) -> Bool {
        guard let index = data.scheduledRoleMessages?.firstIndex(where: {
            $0.id == id && $0.status == .failed
        }) else { return false }
        var next = data
        next.scheduledRoleMessages?[index].status = .pending
        next.scheduledRoleMessages?[index].errorMessage = nil
        next.scheduledRoleMessages?[index].nextAttemptAt = Date()
        return persist(next)
    }

    /// Recover stale in-flight requests. A stored message with a matching UUID is
    /// authoritative: it was already sent and must never be submitted again.
    func deliverDueRoleMessages(now: Date = Date()) {
        let due = scheduledRoleMessages.filter { item in
            (item.status == .pending || item.status == .sending)
                && item.scheduledAt <= now && (item.nextAttemptAt ?? .distantPast) <= now
        }
        for message in due {
            guard let index = data.scheduledRoleMessages?.firstIndex(where: { $0.id == message.id }) else {
                continue
            }

            if let delivered = visibleConversations.first(where: { conversation in
                conversation.messages.contains(where: { $0.scheduledMessageID == message.id })
            }) {
                var recovered = data
                recovered.scheduledRoleMessages?[index].status = .sent
                recovered.scheduledRoleMessages?[index].sentConversationID = delivered.id
                recovered.scheduledRoleMessages?[index].errorMessage = nil
                recovered.scheduledRoleMessages?[index].nextAttemptAt = nil
                if persist(recovered) {
                    Task { await RoleMessageReminderCenter.cancel(message.id) }
                }
                continue
            }

            // A stream may still be running on the same process. Do not start two sends.
            if message.status == .sending,
               let last = message.lastAttemptAt,
               now.timeIntervalSince(last) < 90 { continue }

            var next = data
            next.scheduledRoleMessages?[index].status = .sending
            next.scheduledRoleMessages?[index].lastAttemptAt = now
            next.scheduledRoleMessages?[index].nextAttemptAt = now.addingTimeInterval(90)
            next.scheduledRoleMessages?[index].retryCount = (message.retryCount ?? 0) + 1
            guard persist(next) else { continue }

            do {
                let (conversationID, _) = try sendFromSiri(
                    to: message.roleID, text: message.text,
                    attachments: message.attachments ?? [], scheduledMessageID: message.id
                )
                var completed = data
                if let position = completed.scheduledRoleMessages?.firstIndex(where: { $0.id == message.id }) {
                    completed.scheduledRoleMessages?[position].status = .sent
                    completed.scheduledRoleMessages?[position].sentConversationID = conversationID
                    completed.scheduledRoleMessages?[position].errorMessage = nil
                    completed.scheduledRoleMessages?[position].nextAttemptAt = nil
                    _ = persist(completed)
                }
                Task { await RoleMessageReminderCenter.cancel(message.id) }
            } catch {
                var failed = data
                guard let position = failed.scheduledRoleMessages?.firstIndex(where: { $0.id == message.id }) else {
                    continue
                }
                if case SiriChatFailure.busy = error {
                    failed.scheduledRoleMessages?[position].status = .pending
                    failed.scheduledRoleMessages?[position].nextAttemptAt = now.addingTimeInterval(20)
                } else {
                    failed.scheduledRoleMessages?[position].status = .failed
                    failed.scheduledRoleMessages?[position].nextAttemptAt = nil
                }
                failed.scheduledRoleMessages?[position].errorMessage = error.localizedDescription
                _ = persist(failed)
            }
        }
    }

    // MARK: - 清空会话（对齐 Android ChatViewModel.clearCurrentChat / clearAllChats）

    /// 清空单个会话的全部消息，保留会话骨架（对齐 Android `ChatRepository.clearConversation`：
    /// 删除消息并 touch `updatedAt`）。
    ///
    /// - 只接受当前身份可见的会话；其它身份 / 已删除的会话返回 false，避免跨身份清理。
    /// - 该会话正在生成时取消生成并复位状态，同时作废 `generationAttempt`，
    ///   确保 `finish` 不会在清空之后把半段回复重新落库。
    /// - 同时清掉属于该会话的快捷回复与云端恢复动作，避免残留建议指向已清空的对话。
    @discardableResult
    func clearConversation(_ id: Conversation.ID) -> Bool {
        guard let index = conversationIndex(for: id) else { return false }
        if memorySummaryConversation == id { cancelMemorySummary() }
        if generatingFor == id { cancelGenerationAndReset() }
        parallelCloudTasks[id]?.cancel()
        parallelCloudTasks[id] = nil
        parallelCloudAttempts[id] = nil
        parallelCloudReply[id] = nil
        parallelCloudThinking[id] = nil
        if quickRepliesConversationID == id { clearQuickReplies() }
        quickRepliesDismissedAnchor[id] = nil
        recoveryAction = nil
        var next = data
        next.conversations[index].messages.removeAll()
        next.conversations[index].thoughtLink = nil
        next.conversations[index].updatedAt = Date()
        guard persist(next) else { return false }
        clearDraft(for: id)
        return true
    }

    /// 清空当前身份的全部会话，其它身份的会话原样保留
    /// （对齐 Android `ChatRepository.deleteAll` 只删 `identityId = currentId` 的记录 + 停止生成）。
    @discardableResult
    func clearAllConversations() -> Bool {
        cancelMemorySummary()
        cancelGenerationAndReset()
        for task in parallelCloudTasks.values { task.cancel() }
        parallelCloudTasks.removeAll()
        parallelCloudAttempts.removeAll()
        parallelCloudReply.removeAll()
        parallelCloudThinking.removeAll()
        clearQuickReplies()
        quickRepliesDismissedAnchor.removeAll()
        let removedIDs = data.conversations
            .filter { isVisible(identityID: $0.identityID) }
            .map(\.id)
        var next = data
        next.conversations.removeAll { isVisible(identityID: $0.identityID) }
        guard persist(next) else { return false }
        lastMemorySummary.removeAll()
        for id in removedIDs {
            clearDraft(for: id)
            greetedConversationIDs.remove(id)
        }
        return true
    }

    /// 取消正在进行的生成并复位全部生成状态。
    ///
    /// `generationAttempt = nil` 是关键：正在运行的 `generate` 任务在收到取消后
    /// 会先校验 attempt，不匹配就直接返回，因此不会执行 `finish` 落消息。
    private func cancelGenerationAndReset() {
        generationActivity?.end(generationAttempt, phase: .stopped)
        generationAttempt = nil
        generation?.cancel()
        generation = nil
        generatingFor = nil
        groupGenerationAttempt = nil
        groupGenerationTask?.cancel()
        groupGenerationTask = nil
        generatingGroupFor = nil
        generatingGroupSpeakerID = nil
        partialGroupReply = ""
        partialGroupThinking = ""
        partialGroupThinkingProvider = nil
        loadingLocalModel = false
        partialReply = ""
        partialThinking = ""
        partialThinkingProvider = nil
        isStopping = false
        pendingRegeneratedFrom = nil
        pendingSparkTurn = nil
        recoveryAction = nil
        quickRepliesAttempt = nil
        quickRepliesAnchorID = nil
    }

    @discardableResult
    func deletePersona(_ id: Persona.ID) -> Bool {
        var next = library
        guard let index = next.personas.firstIndex(where: { $0.id == id }) else { return false }
        let removed = next.personas.remove(at: index)
        // 始终保留至少一个角色，保证新建对话菜单与 .assistant 兜底可用。
        if next.personas.isEmpty { next.personas = [.assistant] }
        if var settings = next.incomingCallSettings {
            settings.allowedRoleIds.remove(id)
            next.incomingCallSettings = settings
        }
        let nowMillis = Int64(Date().timeIntervalSince1970 * 1000.0)
        if var plans = next.incomingCallPlans {
            for idx in plans.indices where plans[idx].roleId == id && plans[idx].isActive {
                plans[idx].status = IncomingCallStatus.cancelled
                plans[idx].updatedAtMillis = nowMillis
            }
            next.incomingCallPlans = plans
        }
        guard persistLibrary(next) else { return false }
        if incomingCallState.roleId == id {
            incomingRingingTimeoutTask?.cancel()
            incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
        }
        // 持久化成功后删除该角色的照片文件；删除失败时回退 SF Symbol，不阻塞删除。
        if let avatar = removed.avatar { removeAvatarFile(avatar) }
        return true
    }

    // MARK: - 提示词预设（对齐 Android PromptPresetRepository）

    /// 只读预设列表。预设是共享配置（与角色/连接一样跨身份共用），
    /// 旧数据在 init 时已补齐内置种子。
    var presets: [PromptPreset] { library.presets ?? [] }

    /// 角色绑定的预设。`presetID` 不是 UUID（旧版本存过 `PersonaPresets` 的字符串 id）
    /// 或预设已被删除时返回 nil；**不**回退到其它预设。
    func preset(for persona: Persona?) -> PromptPreset? {
        guard let raw = persona?.presetID, let id = UUID(uuidString: raw) else { return nil }
        return presets.first { $0.id == id }
    }

    /// 新建 / 编辑预设。标题去首尾空白并截断 48 字（Android `save`），空标题拒绝。
    /// 内容的空值不在这里拦截：空内容预设会在 `PromptComposer` 里整块省略。
    @discardableResult
    func savePreset(_ preset: PromptPreset) -> Bool {
        var edited = preset
        edited.title = String(edited.title.trimmingCharacters(in: .whitespacesAndNewlines).prefix(48))
        guard !edited.title.isEmpty else {
            error = "预设名称不能为空。"
            return false
        }
        var next = library
        var list = next.presets ?? []
        if let index = list.firstIndex(where: { $0.id == edited.id }) {
            // 内置标记以落盘值为准，避免调用方在编辑内置预设时把它改成自建。
            edited.isBuiltin = list[index].isBuiltin
            list[index] = edited
        } else {
            edited.isBuiltin = false
            list.append(edited)
        }
        next.presets = list
        return persistLibrary(next)
    }

    /// 删除预设，并把所有引用它的角色 `presetID` 置 nil 后一起持久化。
    /// （Android 会留下悬空引用；这里按 iOS 侧要求清空，避免角色静默失去预设。）
    @discardableResult
    func deletePreset(_ id: PromptPreset.ID) -> Bool {
        var next = library
        guard var list = next.presets, list.contains(where: { $0.id == id }) else { return false }
        list.removeAll { $0.id == id }
        next.presets = list
        let reference = id.uuidString
        for index in next.personas.indices where next.personas[index].presetID == reference {
            next.personas[index].presetID = nil
        }
        return persistLibrary(next)
    }

    /// 恢复内置预设：补回缺失的 4 条，并把内置预设的标题/正文重置为 Android 默认文案；
    /// 用户自建预设和角色绑定都保持不变（对齐 Android `ensureDefaults`）。
    @discardableResult
    func restoreDefaultPresets() -> Bool {
        var next = library
        var list = next.presets ?? []
        for seed in PersonaPresets.builtins {
            if let index = list.firstIndex(where: { $0.id == seed.id }) {
                // 自建预设意外占用内置 UUID（理论不会发生）时保留用户内容。
                guard list[index].isBuiltin else { continue }
                list[index].title = seed.title
                list[index].content = seed.content
            } else {
                list.append(seed)
            }
        }
        next.presets = list
        return persistLibrary(next)
    }

    @discardableResult
    func deleteConnection(_ id: Connection.ID) -> Bool {
        var next = library
        guard let index = next.connections.firstIndex(where: { $0.id == id }) else { return false }
        next.connections.remove(at: index)
        if next.activeConnectionID == id { next.activeConnectionID = next.connections.first?.id }
        if next.connections.isEmpty && next.replySource == .cloud { next.replySource = .local }
        guard persistLibrary(next) else { return false }
        do {
            // 元数据落盘成功后才清钥匙串，避免留下无法读取的孤儿密钥。
            try credentials.save("", for: id)
        } catch {
            self.error = error.localizedDescription
        }
        return true
    }

    func saveParameters(_ parameters: GenerationParameters, for connectionID: Connection.ID) -> Bool {
        guard connectionIsUsable(connectionID) else { return false }
        var next = library
        guard let index = next.connections.firstIndex(where: { $0.id == connectionID }) else {
            error = "连接不存在或已被删除。"
            return false
        }
        next.connections[index].apply(parameters)
        return persistLibrary(next)
    }

    /// 保存单个本地模型的推理参数（对齐 Android `ModelSettings` 按模型隔离，互不覆盖）。
    ///
    /// 只写 `library.localModels` 里该模型的 `generation` 并落盘：不改变当前选中的
    /// 本地模型、回复来源或其它字段；非法值按 Android `sanitized()` 修正。
    @discardableResult
    func saveGenerationSettings(_ settings: LocalGenerationSettings, for id: LocalModel.ID) -> Bool {
        var next = library
        guard var models = next.localModels,
              let index = models.firstIndex(where: { $0.id == id }) else {
            error = "模型不存在或已被删除。"
            return false
        }
        models[index].generation = settings.sanitized()
        next.localModels = models
        return persistLibrary(next)
    }

    func testConnection(_ id: Connection.ID) async -> ConnectionTestResult {
        guard let connection = library.connections.first(where: { $0.id == id }) else {
            return .failure("连接不存在或已被删除。")
        }
        guard connectionIsUsable(id) else { return .failure("当前会员等级无法使用此配置。") }
        guard let key = key(for: connection) else {
            return .failure("无法读取该连接的 API 密钥。")
        }
        let result = await ConnectionTester().test(connection, key: key)
        var next = library
        if let index = next.connections.firstIndex(of: connection) {
            next.connections[index].lastTestMessage = result.message
            _ = persistLibrary(next)
        }
        return result
    }

    // MARK: - 发送与生成

    func send(_ text: String, in id: Conversation.ID) -> Bool {
        send(text, attachments: [], in: id)
    }

    func send(_ text: String, attachments: [ImageAttachment], in id: Conversation.ID,
              localVoice: Bool = false, deepThinking: Bool = false) -> Bool {
        guard generatingFor != id, parallelCloudTasks[id] == nil,
              generatingGroupFor == nil, !generatingStandalone,
              let index = conversationIndex(for: id) else {
            return false
        }
        clearQuickReplies()
        recoveryAction = nil
        privacyReroute = nil
        let persona = persona(for: data.conversations[index])
        let conversationHistory = data.conversations[index].messages
        var destination: GenerationDestination
        var privacyNote: LocalPrivacyNote?
        var privacyRerouted = false
        var routeDecision: RouteDecision?
        var routeScan: SensitiveInfoScan = .clean
        if localVoice {
            guard let model = voiceModel(for: persona) else {
                error = "请先选好语音通话使用的本地模型。"
                return false
            }
            destination = localDestination(model)
        } else {
            guard let configured = makeDestination(for: persona, hasImages: !attachments.isEmpty) else {
                offerLocalRecovery(for: id, persona: persona)
                return false
            }
            do {
                let adjusted = try privacyAdjustedDestination(
                    configured,
                    text: text,
                    persona: persona,
                    history: conversationHistory,
                    conversationID: id,
                    allowAskApprovalOnce: approvedPrivacyOnce
                )
                approvedPrivacyOnce = false
                destination = adjusted.destination
                privacyNote = adjusted.note
                privacyRerouted = adjusted.rerouted
                routeDecision = adjusted.decision
                routeScan = adjusted.scan
            } catch let approval as PrivacyApprovalNeededError {
                approvedPrivacyOnce = false
                pendingPrivacyApproval = PrivacyApprovalRequest(
                    conversationID: id,
                    text: text,
                    attachments: attachments,
                    deepThinking: deepThinking,
                    kinds: approval.kinds,
                    hasLocalFallback: privacyLocalModel(for: persona) != nil
                )
                return false
            } catch {
                approvedPrivacyOnce = false
                self.error = error.localizedDescription
                return false
            }
        }
        if privacyRerouted, let privacyNote {
            privacyReroute = PrivacyRerouteNotice(conversationID: id, kinds: privacyNote.kinds,
                                                  modelName: privacyNote.localModelName)
        }
        if generatingFor != nil {
            // Local model engines share prepared state; only cloud text can run concurrently.
            guard !localVoice, attachments.isEmpty,
                  case let .cloud(connection, key) = destination else {
                error = privacyRerouted
                    ? "检测到敏感信息，本条需要在本机处理；本地模型正忙，请稍后重试（不会上传云端）。"
                    : "当前本地模型或语音任务正在运行；云端文字对话可同时生成。"
                return false
            }
            return sendParallelCloud(text, conversationID: id, index: index,
                                     persona: persona, connection: connection, key: key,
                                     deepThinking: deepThinking)
        }
        return startMessage(text, attachments: attachments, in: data.conversations[index],
                            destination: destination, localVoice: localVoice,
                            deepThinking: deepThinking, privacyNote: privacyNote,
                            routeDecision: routeDecision, routeScan: routeScan) != nil
    }

    /// Each secondary cloud request owns its task, stream and saved reply.
    private func sendParallelCloud(_ text: String, conversationID id: Conversation.ID,
                                   index: Int, persona: Persona, connection: Connection,
                                   key: String, deepThinking: Bool) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        var message = ChatMessage(role: .user, text: trimmed)
        message.createdAt = Date()
        var next = data
        next.conversations[index].messages.append(message)
        next.conversations[index].updatedAt = Date()
        let conversation = next.conversations[index]
        guard persist(next) else { return false }
        clearDraft(for: id)
        let showThoughts = showProviderThinking
        let provider = connection.displayedThinkingProvider
        let capture = showThoughts && provider != nil && (provider != .claudeSummary || deepThinking)
        let role = generationPersona(persona, identity: identities?.activeIdentity,
                                     deepThinking: deepThinking, cloud: true,
                                     thoughtLink: conversation.thoughtLink)
        let system = role.systemPrompt
        let requestMessages = ChatHistory.forRequest(conversation.messages, cloud: true)
        let identityVersion = identitySession
        let attempt = UUID()
        parallelCloudAttempts[id] = attempt
        parallelCloudReply[id] = ""
        parallelCloudThinking[id] = ""
        let task = Task {
            let output = GeneratedText(capturesThinking: capture)
            var completed = false
            var cancelled = false
            var failure: String?
            do {
                try await cloudChat.stream(
                    connection: connection, key: key, persona: role, messages: requestMessages,
                    thinking: deepThinking, showProviderThinking: showThoughts,
                    onText: { chunk in
                        guard self.identitySession == identityVersion, self.parallelCloudAttempts[id] == attempt else { return }
                        self.parallelCloudReply[id, default: ""] += output.filter.accept(chunk)
                        if let tagged = output.takeTaggedThinking(), capture {
                            self.parallelCloudThinking[id, default: ""] += tagged
                        }
                    },
                    onThinking: { chunk in
                        guard self.identitySession == identityVersion, self.parallelCloudAttempts[id] == attempt, capture else { return }
                        self.parallelCloudThinking[id, default: ""] += chunk
                    },
                    systemPrompt: system
                )
                try Task.checkCancellation()
                completed = true
            } catch {
                cancelled = Task.isCancelled
                if !cancelled { failure = error.localizedDescription }
            }
            guard identitySession == identityVersion, parallelCloudAttempts[id] == attempt else { return }
            let replyText = (parallelCloudReply[id] ?? "") + output.filter.finish()
            let thinkingText = parallelCloudThinking[id]?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            parallelCloudTasks[id] = nil
            parallelCloudAttempts[id] = nil
            parallelCloudReply[id] = nil
            parallelCloudThinking[id] = nil
            guard let current = conversationIndex(for: id) else { return }
            var response = ChatMessage(role: .assistant,
                                       text: replyText.trimmingCharacters(in: .whitespacesAndNewlines))
            response.createdAt = Date()
            if capture, !thinkingText.isEmpty {
                response.thinking = thinkingText
                response.thinkingProvider = provider
            }
            if !completed || cancelled || failure != nil { response.isComplete = false }
            if response.text.isEmpty {
                response.text = failure ?? (cancelled ? "已停止生成。" : "模型没有生成可显示的正文。")
                response.isError = true
            }
            var updated = data
            updated.conversations[current].messages.append(response)
            updated.conversations[current].updatedAt = Date()
            _ = persist(updated)
            if let failure { self.error = failure }
        }
        parallelCloudTasks[id] = task
        return true
    }

    /// 发送自定义「位置卡片」消息（IOS-QA-25）：用户手动输入真实或架空地名，不伪造经纬度。
    @discardableResult
    func sendLocationCard(name: String, note: String? = nil, associateWorld: Bool = true,
                          in id: Conversation.ID, deepThinking: Bool = false) -> Bool {
        guard generatingFor == nil, generatingGroupFor == nil, !generatingStandalone,
              let index = conversationIndex(for: id) else {
            return false
        }
        let conversation = data.conversations[index]
        let persona = persona(for: conversation)
        let worldTitle = associateWorld ? world(for: persona)?.title : nil
        guard let payload = LocationCardPolicy.sanitized(name: name, note: note, worldTitle: worldTitle) else {
            error = "请先输入地点名称。"
            return false
        }
        clearQuickReplies()
        recoveryAction = nil
        privacyReroute = nil
        let messageText = LocationCardPolicy.messageText(for: payload)
        guard let configured = makeDestination(for: persona, hasImages: false) else {
            offerLocalRecovery(for: id, persona: persona)
            return false
        }
        let adjusted: (destination: GenerationDestination, note: LocalPrivacyNote?, rerouted: Bool, decision: RouteDecision?, scan: SensitiveInfoScan)
        do {
            adjusted = try privacyAdjustedDestination(configured, text: messageText, persona: persona,
                                                      history: conversation.messages, conversationID: id)
        } catch {
            self.error = error.localizedDescription
            return false
        }
        guard startMessage(messageText, attachments: [],
                           in: conversation, destination: adjusted.destination,
                           localVoice: false, deepThinking: deepThinking,
                           locationCard: payload,
                           privacyNote: adjusted.note,
                           routeDecision: adjusted.decision,
                           routeScan: adjusted.scan) != nil else { return false }
        if adjusted.rerouted, let note = adjusted.note {
            privacyReroute = PrivacyRerouteNotice(conversationID: id, kinds: note.kinds,
                                                  modelName: note.localModelName)
        }
        return true
    }

    /// 发起每日「续火花 / 脑控续火花」互动（IOS-QA-26）。
    @discardableResult
    func sendSpark(title: String, theme: String, emoji: String = "✨",
                   thoughtPrompt: String? = nil, applyThoughtTurns: Int? = nil,
                   in id: Conversation.ID, deepThinking: Bool = false) -> Bool {
        guard sparkEnabled, generatingFor == nil, generatingGroupFor == nil, !generatingStandalone,
              let index = conversationIndex(for: id) else {
            return false
        }
        let conversation = data.conversations[index]
        let persona = persona(for: conversation)
        clearQuickReplies()
        recoveryAction = nil
        privacyReroute = nil
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanTheme = theme.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedTitle = cleanTitle.isEmpty ? "续火花" : String(cleanTitle.prefix(32))
        let resolvedTheme = cleanTheme.isEmpty ? "今日默契互动" : String(cleanTheme.prefix(120))
        let cleanEmoji = emoji.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "✨" : emoji
        let cleanThought = thoughtPrompt?.trimmingCharacters(in: .whitespacesAndNewlines)
        let thoughtOverride: ThoughtLinkState?
        if let cleanThought, !cleanThought.isEmpty {
            thoughtOverride = ThoughtLinkPolicy.create(
                idea: cleanThought,
                turns: applyThoughtTurns ?? ThoughtLinkPolicy.minTurns
            )
        } else {
            thoughtOverride = nil
        }
        let previewStreak = SparkPolicy.previewNextStreak(from: conversation.sparkState)
        let userCard = SparkCardPayload(
            title: resolvedTitle,
            theme: resolvedTheme,
            emoji: cleanEmoji,
            streakDays: previewStreak,
            thoughtPrompt: cleanThought?.isEmpty == false ? cleanThought : nil,
            isReplyCard: false
        )
        let messageText = SparkPolicy.userMessageText(
            title: resolvedTitle,
            theme: resolvedTheme,
            thoughtPrompt: cleanThought,
            streakDays: previewStreak
        )
        let pending = PendingSparkTurn(
            title: resolvedTitle,
            theme: resolvedTheme,
            emoji: cleanEmoji,
            thoughtPrompt: cleanThought?.isEmpty == false ? cleanThought : nil
        )
        guard let configured = makeDestination(for: persona, hasImages: false) else {
            offerLocalRecovery(for: id, persona: persona)
            return false
        }
        let adjusted: (destination: GenerationDestination, note: LocalPrivacyNote?, rerouted: Bool, decision: RouteDecision?, scan: SensitiveInfoScan)
        do {
            adjusted = try privacyAdjustedDestination(configured, text: messageText, persona: persona,
                                                      history: conversation.messages, conversationID: id)
        } catch {
            self.error = error.localizedDescription
            return false
        }
        guard startMessage(messageText, attachments: [],
                           in: conversation, destination: adjusted.destination,
                           localVoice: false, deepThinking: deepThinking,
                           sparkCard: userCard, thoughtLinkOverride: thoughtOverride,
                           pendingSpark: pending, privacyNote: adjusted.note,
                           routeDecision: adjusted.decision,
                           routeScan: adjusted.scan) != nil else { return false }
        if adjusted.rerouted, let note = adjusted.note {
            privacyReroute = PrivacyRerouteNotice(conversationID: id, kinds: note.kinds,
                                                  modelName: note.localModelName)
        }
        return true
    }

    private func startMessage(_ text: String, attachments: [ImageAttachment], in existing: Conversation,
                              destination: GenerationDestination, localVoice: Bool,
                              deepThinking: Bool, fromSiri: Bool = false,
                              scheduledMessageID: UUID? = nil,
                              locationCard: LocationCardPayload? = nil,
                              sparkCard: SparkCardPayload? = nil,
                              thoughtLinkOverride: ThoughtLinkState? = nil,
                              pendingSpark: PendingSparkTurn? = nil,
                              privacyNote: LocalPrivacyNote? = nil,
                              routeDecision: RouteDecision? = nil,
                              routeScan: SensitiveInfoScan = .clean) -> ChatMessage? {
        var next = data
        var conversation = existing
        if let thoughtLinkOverride {
            conversation.thoughtLink = thoughtLinkOverride
        }
        // Android 在正文为空但有图片时用「[图片]」占位，保证历史与本地提示词都有内容。
        var message = ChatMessage(role: .user,
                                  text: text.isEmpty && !attachments.isEmpty ? "[图片]" : text)
        message.createdAt = Date()
        if localVoice { message.localOnly = true }
        if fromSiri { message.sentFromSiri = true }
        message.scheduledMessageID = scheduledMessageID
        message.localPrivacy = privacyNote
        if !attachments.isEmpty { message.attachments = attachments }
        if let locationCard { message.locationCard = locationCard }
        if let sparkCard { message.sparkCard = sparkCard }
        conversation.messages.append(message)
        conversation.updatedAt = Date()
        if let index = conversationIndex(for: existing.id) {
            next.conversations[index] = conversation
        } else {
            next.conversations.append(conversation)
        }
        guard persist(next) else { return nil }
        cancelMemorySummary()
        memorySummaryConversation = conversation.id
        let summary = memorySummaryRequest(for: conversation, message: message,
                                           text: text, persona: persona(for: conversation), destination: destination)
        // 发送成功即丢弃该会话草稿（Android 发送后 draft 清空）。
        if !fromSiri { clearDraft(for: conversation.id) }

        pendingRegeneratedFrom = nil
        pendingSparkTurn = pendingSpark
        generate(conversation: conversation, messages: conversation.messages, destination: destination,
                 deepThinking: deepThinking && !localVoice, localVoice: localVoice, summary: summary,
                 routeDecision: routeDecision, routeScan: routeScan)
        return message
    }

    /// 重新生成最后一条回复：删除末条 .assistant 消息、不新增 user 消息，
    /// 用剩余 messages 复用同一条生成路径；finish 会把新回复追加回去。
    @discardableResult
    func regenerateLast(in id: Conversation.ID, deepThinking: Bool = false) -> Bool {
        guard generatingFor == nil, parallelCloudTasks[id] == nil, !generatingStandalone,
              let index = conversationIndex(for: id),
              let last = data.conversations[index].messages.last,
              last.role == .assistant else { return false }
        clearQuickReplies()
        recoveryAction = nil
        privacyReroute = nil
        let previous = data.conversations[index].messages.dropLast().last
        let persona = persona(for: data.conversations[index])
        let localVoice = last.localOnly == true || previous?.localOnly == true
        var destination: GenerationDestination
        var privacyNote: LocalPrivacyNote?
        var privacyRerouted = false
        var routeDecision: RouteDecision?
        var routeScan: SensitiveInfoScan = .clean
        if localVoice {
            guard let model = voiceModel(for: persona) else {
                error = "请先选好语音通话使用的本地模型。"
                return false
            }
            destination = localDestination(model)
        } else {
            guard let configured = makeDestination(for: persona, hasImages: !(previous?.attachments ?? []).isEmpty)
            else {
                offerLocalRecovery(for: id, persona: persona)
                return false
            }
            do {
                let adjusted = try privacyAdjustedDestination(
                    configured,
                    text: previous?.text ?? "",
                    persona: persona,
                    // 已经标记为「仅本机」的历史消息，重新生成也不得出云。
                    requiresLocal: previous?.localPrivacy != nil,
                    history: Array(data.conversations[index].messages.dropLast(2)),
                    conversationID: id
                )
                destination = adjusted.destination
                privacyNote = adjusted.note
                privacyRerouted = adjusted.rerouted
                routeDecision = adjusted.decision
                routeScan = adjusted.scan
            } catch {
                self.error = error.localizedDescription
                return false
            }
        }
        var next = data
        next.conversations[index].messages.removeLast()
        if let previous, let privacyNote, previous.localPrivacy == nil,
           let position = next.conversations[index].messages.lastIndex(where: { $0.id == previous.id }) {
            next.conversations[index].messages[position].localPrivacy = privacyNote
        }
        next.conversations[index].updatedAt = Date()
        let conversation = next.conversations[index]
        guard persist(next) else { return false }
        if privacyRerouted, let privacyNote {
            privacyReroute = PrivacyRerouteNotice(conversationID: id, kinds: privacyNote.kinds,
                                                  modelName: privacyNote.localModelName)
        }

        cancelMemorySummary()
        pendingRegeneratedFrom = last.id
        pendingSparkTurn = nil
        generate(conversation: conversation, messages: conversation.messages, destination: destination,
                 deepThinking: deepThinking && !localVoice, localVoice: localVoice,
                 routeDecision: routeDecision, routeScan: routeScan)
        return true
    }

    /// 取消当前生成。`finish` 仍会执行，用户主动停止时已收到的半段回复会被保留。
    /// 停止到收尾之间 `isStopping == true`，footer 显示「正在停止…」（对齐 Android）。
    func stop() {
        if generatingGroupFor != nil {
            isStopping = true
            groupGenerationTask?.cancel()
            return
        }
        guard generatingFor != nil else { return }
        isStopping = true
        clearQuickReplies()
        generation?.cancel()
    }

    // MARK: - 云端失败 → 改用本地（对齐 Android「改用本地」降级）

    /// 记录一次「改用本地」恢复动作；仅当角色当前解析到云端来源时提供。
    private func offerLocalRecovery(for id: Conversation.ID, persona: Persona) {
        guard case .cloud = replyTarget(for: persona) else { return }
        recoveryAction = RecoveryAction(conversationID: id)
    }

    func dismissRecovery() {
        recoveryAction = nil
    }

    func dismissPrivacyReroute() {
        privacyReroute = nil
    }

    func dismissInterruptedLoad() {
        lastInterruptedLoad = nil
    }

    func approvePendingPrivacyUpload() {
        guard let req = pendingPrivacyApproval else { return }
        pendingPrivacyApproval = nil
        approvedPrivacyOnce = true
        _ = send(req.text, attachments: req.attachments, in: req.conversationID,
                 localVoice: false, deepThinking: req.deepThinking)
    }

    func useLocalForPendingPrivacy() {
        guard let req = pendingPrivacyApproval,
              let index = conversationIndex(for: req.conversationID) else {
            pendingPrivacyApproval = nil
            return
        }
        pendingPrivacyApproval = nil
        let role = persona(for: data.conversations[index])
        guard let model = privacyLocalModel(for: role) else {
            error = "本机没有可用的本地模型，请先导入模型。"
            return
        }
        let scan = SensitiveInfoDetector.scan(req.text)
        let note = LocalPrivacyNote(kinds: scan.kinds, rerouted: true, localModelName: model.name)
        let decision = RouteDecision(target: .local, reasons: [.userRequestedLocal], redactBeforeUpload: false, needsUserApproval: false, allowFallback: false)
        _ = startMessage(req.text, attachments: req.attachments, in: data.conversations[index],
                         destination: localDestination(model), localVoice: false,
                         deepThinking: req.deepThinking, privacyNote: note,
                         routeDecision: decision, routeScan: scan)
    }

    func cancelPendingPrivacyApproval() {
        pendingPrivacyApproval = nil
    }

    private struct PrivacyApprovalNeededError: Error {
        let kinds: [SensitiveInfoKind]
    }

    func handleSceneDidEnterBackground() {
        idleUnloadTask?.cancel()
        guard edgeCloudSettings.enabled, edgeCloudSettings.idleUnload else { return }
        idleUnloadTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(LocalLoadGuard.idleUnloadInterval))
            guard !Task.isCancelled, let self else { return }
            guard self.generatingFor == nil, !self.generatingStandalone, self.generatingGroupFor == nil else { return }
            await self.discardPreparedModels()
        }
    }

    func handleSceneDidBecomeActive() {
        idleUnloadTask?.cancel()
        idleUnloadTask = nil
    }

    func refreshExperimentRecords() async {
        experimentRecords = await experimentStore.allRecords()
        experimentPrices = await experimentStore.allPrices()
    }

    func clearExperimentRecords() async {
        await experimentStore.clear()
        experimentRecords = []
    }

    func setExperimentPrice(provider: String, inputPerMTok: Double?, outputPerMTok: Double?) async {
        if let inputPerMTok, let outputPerMTok, inputPerMTok >= 0, outputPerMTok >= 0 {
            await experimentStore.setPrice(provider: provider, price: ProviderPrice(inputPerMTok: inputPerMTok, outputPerMTok: outputPerMTok))
        } else {
            await experimentStore.setPrice(provider: provider, price: nil)
        }
        experimentPrices = await experimentStore.allPrices()
    }

    func exportExperimentCSVURL() async throws -> URL {
        try await experimentStore.exportCSVTempFile()
    }

    func stopBenchmark() {
        benchmarkTask?.cancel()
        benchmarkTask = nil
        runningBenchmark = false
        benchmarkProgress = nil
    }

    /// 运行 10 任务 × 3 路由分组（仅本地 / 仅云端 / 自动路由）对照实验，写入 JSONL 指标与新会话。
    func startBenchmarkExperiment() {
        guard !runningBenchmark, generatingFor == nil, !generatingStandalone else { return }
        let persona = visiblePersonas.first ?? .assistant
        guard let conversationID = createConversation(with: persona) else { return }
        guard let index = conversationIndex(for: conversationID) else { return }
        let total = ExperimentTasks.all.count * ExperimentTasks.defaultArms.count
        runningBenchmark = true
        benchmarkProgress = (0, total)
        benchmarkTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                self.runningBenchmark = false
                self.benchmarkProgress = nil
                self.benchmarkTask = nil
            }
            var done = 0
            for arm in ExperimentTasks.defaultArms {
                for task in ExperimentTasks.all {
                    if Task.isCancelled { return }
                    await self.runSingleBenchmarkTask(task, arm: arm, persona: persona, conversationID: conversationID)
                    done += 1
                    self.benchmarkProgress = (done, total)
                }
            }
            await self.refreshExperimentRecords()
            if let idx = self.conversationIndex(for: conversationID) {
                var next = self.data
                var summary = ChatMessage(role: .assistant, text: "对照实验已完成（共 \(done) 次生成），请在「设置 › 端云协同与隐私」查看统计或导出 CSV。")
                summary.createdAt = Date()
                next.conversations[idx].messages.append(summary)
                _ = self.persist(next)
            }
            _ = index
        }
    }

    private func runSingleBenchmarkTask(
        _ task: ExperimentTask,
        arm: RouteMode,
        persona: Persona,
        conversationID: Conversation.ID
    ) async {
        let localModel = privacyLocalModel(for: persona)
        let modelMb = localModel.map { modelFileSizeMb($0) } ?? 0
        let cloudConnection = activeConnection.flatMap { (!$0.isTestService && connectionIsUsable($0.id)) ? $0 : nil }
        let cloudKey = cloudConnection.flatMap { try? credentials.read(for: $0.id) } ?? ""
        let cloudReady = cloudConnection != nil && (!(cloudConnection?.requiresKey ?? true) || !cloudKey.isEmpty)
        let env = RouteEnvironment(
            network: currentNetworkQuality,
            availableMemoryMb: availableMemoryMb(fallbackFor: modelMb),
            localModelMb: modelMb,
            localModelReady: localModel != nil,
            cloudReady: cloudReady,
            costSensitive: edgeCloudSettings.costSensitive
        )
        let scan = PrivacyGuard.scan(task.prompt)
        let profile = TaskProfile(input: task.prompt)
        let decision = EdgeCloudRouter.decide(
            task: profile, env: env, mode: arm,
            policy: edgeCloudSettings.privacy, scan: scan,
            fallbackEnabled: edgeCloudSettings.fallbackEnabled
        )
        let price = cloudConnection.flatMap { experimentPrices[$0.preset?.rawValue ?? "custom"] }
        let meta = GenerationMeta(
            target: decision.target.rawValue,
            reasons: decision.reasons.map(\.rawValue),
            mode: arm.rawValue,
            privacyPolicy: edgeCloudSettings.privacy.rawValue,
            model: decision.useCloud ? (cloudConnection?.model ?? "") : (localModel?.name ?? ""),
            provider: decision.useCloud ? (cloudConnection?.preset?.rawValue ?? "custom") : "local",
            complexity: profile.complexity,
            inputChars: task.prompt.count,
            sensitiveFound: scan.total,
            agent: "none",
            taskId: task.id,
            arm: arm.rawValue,
            priceInCnyPerMTok: price?.inputPerMTok,
            priceOutCnyPerMTok: price?.outputPerMTok
        )
        let trace = GenerationTrace(meta: meta)
        if decision.isBlocked {
            await experimentStore.add(trace.finish(
                success: false,
                error: decision.reasons.map(\.title).joined(separator: "；"),
                input: task.prompt,
                requiredAny: task.requiredAny,
                targetOverride: RouteTarget.blocked.rawValue
            ))
            return
        }
        let userMsg = ChatMessage(role: .user, text: task.prompt)
        var promptText = task.prompt
        var placeholders: [String: String] = [:]
        if decision.useCloud && decision.redactBeforeUpload {
            let redacted = PrivacyGuard.redact(promptText)
            promptText = redacted.text
            placeholders = redacted.placeholders
            trace.sensitiveRedacted = redacted.redactedCount
        }
        let system = Edition.assistantInstructions
        let dest: GenerationDestination
        if decision.useCloud, let cloudConnection {
            dest = .cloud(cloudConnection, cloudKey)
            trace.cloudCharsSent = system.count + promptText.count
        } else if let localModel {
            dest = localDestination(localModel)
        } else {
            await experimentStore.add(trace.finish(success: false, error: "无可用模型", input: task.prompt, requiredAny: task.requiredAny))
            return
        }
        var requestMsg = userMsg
        requestMsg.text = promptText
        var output = ""
        do {
            try await stream(dest, persona: persona, messages: [requestMsg], deepThinking: false,
                             systemPrompt: system, showProviderThinking: false,
                             onReady: {}, onRetry: { output = "" }, onUsage: { _ in },
                             onThinking: { _ in }, onText: { chunk in
                trace.onText(chunk)
                output += chunk
            })
            if !placeholders.isEmpty {
                output = PrivacyGuard.restore(output, placeholders: placeholders)
            }
            let ok = !output.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            await experimentStore.add(trace.finish(success: ok, output: output, input: task.prompt, requiredAny: task.requiredAny))
        } catch {
            await experimentStore.add(trace.finish(success: false, error: error.localizedDescription, output: output, input: task.prompt, requiredAny: task.requiredAny))
        }
        _ = conversationID
    }

    var edgeCloudSettings: EdgeCloudSettings {
        library.edgeCloudSettings ?? .defaultForEdition
    }

    @discardableResult
    func setEdgeCloudSettings(_ settings: EdgeCloudSettings) -> Bool {
        var next = library
        next.edgeCloudSettings = settings
        return persistLibrary(next)
    }

    private func startNetworkMonitoring() {
        #if canImport(Network)
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] path in
            let quality: NetworkQuality
            switch path.status {
            case .satisfied:
                quality = path.isConstrained ? .poor : .good
            case .unsatisfied, .requiresConnection:
                quality = .offline
            @unknown default:
                quality = .unknown
            }
            Task { @MainActor [weak self] in
                self?.currentNetworkQuality = quality
            }
        }
        monitor.start(queue: DispatchQueue(label: "com.lumalocal.network-monitor"))
        pathMonitor = monitor
        #endif
    }

    /// 读取设备可用内存（MB）；模拟器/macOS 上 `os_proc_available_memory()` 返回 0 时给出保守默认值。
    private func availableMemoryMb(fallbackFor modelMb: Int64) -> Int64 {
        #if canImport(os) && os(iOS) && !targetEnvironment(simulator)
        let bytes = os_proc_available_memory()
        if bytes > 0 { return Int64(bytes / (1024 * 1024)) }
        #endif
        return max(6_144, modelMb + modelMb / 4 + 1_024)
    }

    private func modelFileSizeMb(_ model: LocalModel) -> Int64 {
        let url = modelFiles.url(for: model.id, format: model.fileFormat)
        let values = try? url.resourceValues(forKeys: [.fileSizeKey])
        let bytes = Int64(values?.fileSize ?? 0)
        return max(1, bytes / (1024 * 1024))
    }

    /// 供设置页预览当前环境快照（不发起请求、不加载权重）。
    func currentRouteEnvironment(for persona: Persona? = nil) -> RouteEnvironment {
        let targetPersona = persona ?? visiblePersonas.first ?? .assistant
        let localModel = privacyLocalModel(for: targetPersona)
        let modelMb = localModel.map { modelFileSizeMb($0) } ?? 0
        let cloudReady: Bool
        if let activeConnection, !activeConnection.isTestService, connectionIsUsable(activeConnection.id) {
            cloudReady = true
        } else {
            cloudReady = visibleConnections.contains { !$0.isTestService && connectionIsUsable($0.id) }
        }
        return RouteEnvironment(
            network: currentNetworkQuality,
            availableMemoryMb: availableMemoryMb(fallbackFor: modelMb),
            localModelMb: modelMb,
            localModelReady: localModel != nil,
            cloudReady: cloudReady,
            costSensitive: edgeCloudSettings.costSensitive
        )
    }

    /// 发送前的端云协同选路与本机隐私检查。
    ///
    /// - `edgeCloudSettings.enabled == false`（标准版默认）：沿用既有轻量敏感检测逻辑；
    /// - `edgeCloudSettings.enabled == true`（竞赛版默认）：走 `EdgeCloudRouter.decide(...)`，
    ///   支持本地优先、上传前脱敏（并本地还原）、每次询问安全拦截、禁止外传与失败回退。
    private func privacyAdjustedDestination(
        _ destination: GenerationDestination,
        text: String,
        persona: Persona,
        requiresLocal: Bool = false,
        history: [ChatMessage] = [],
        conversationID: Conversation.ID? = nil,
        allowAskApprovalOnce: Bool = false
    ) throws -> (
        destination: GenerationDestination,
        note: LocalPrivacyNote?,
        rerouted: Bool,
        decision: RouteDecision?,
        scan: SensitiveInfoScan
    ) {
        let settings = edgeCloudSettings
        let messageScan = SensitiveInfoDetector.scan(text)

        guard settings.enabled else {
            guard messageScan.hasSensitive || requiresLocal else {
                return (destination, nil, false, nil, .clean)
            }
            switch destination {
            case .cloud:
                guard let model = privacyLocalModel(for: persona) else {
                    throw GenerationError(message: "检测到敏感信息，但本机没有可用的本地模型；本条未发送，请先在「本地模型」导入模型。")
                }
                let note = LocalPrivacyNote(kinds: messageScan.kinds, rerouted: true, localModelName: model.name)
                return (localDestination(model), note, true, nil, messageScan)
            case .local(let model, _):
                return (destination,
                        LocalPrivacyNote(kinds: messageScan.kinds, rerouted: false, localModelName: model.name),
                        false, nil, messageScan)
            case .appleIntelligence:
                return (destination,
                        LocalPrivacyNote(kinds: messageScan.kinds, rerouted: false, localModelName: nil),
                        false, nil, messageScan)
            }
        }

        // 竞赛版：隐私扫描覆盖可能出云的全部文本（当前输入 + 未标记仅本机的历史消息）。
        let scannableHistory = history
            .filter { $0.localOnly != true && $0.localPrivacy == nil && $0.isError != true }
            .map(\.text)
        let scan = PrivacyGuard.scanAll(scannableHistory + [text])
        let configuredIsCloud: Bool
        if case .cloud = destination { configuredIsCloud = true } else { configuredIsCloud = false }
        let localModel = privacyLocalModel(for: persona)
        let modelMb = localModel.map { modelFileSizeMb($0) } ?? 0
        let hasCloudCandidate = configuredIsCloud || (activeConnection != nil && !(activeConnection?.isTestService ?? true))
        let env = RouteEnvironment(
            network: currentNetworkQuality,
            availableMemoryMb: availableMemoryMb(fallbackFor: modelMb),
            localModelMb: modelMb,
            localModelReady: localModel != nil,
            cloudReady: hasCloudCandidate,
            costSensitive: settings.costSensitive
        )
        let task = TaskProfile(
            input: text,
            userRequestedLocal: requiresLocal || (!configuredIsCloud && settings.mode == .auto),
            userRequestedCloud: false
        )
        let effectiveMode: RouteMode = requiresLocal ? .localOnly : settings.mode
        let decision = EdgeCloudRouter.decide(
            task: task,
            env: env,
            mode: effectiveMode,
            policy: settings.privacy,
            scan: scan,
            fallbackEnabled: settings.fallbackEnabled
        )

        if decision.isBlocked {
            if let conversationID {
                latestRouteEvidence[conversationID] = RouteEvidence.resolve(
                    planned: decision,
                    sensitiveFound: scan.total,
                    cloudAttempted: false,
                    cloudCharsSent: 0,
                    sensitiveRedacted: 0,
                    fallbackUsed: false
                )
            }
            let detail = decision.reasons.map(\.title).joined(separator: "；")
            throw GenerationError(message: "已由端云路由拦截：\(detail)。")
        }

        if decision.useCloud {
            if decision.needsUserApproval && !allowAskApprovalOnce {
                if let conversationID {
                    latestRouteEvidence[conversationID] = RouteEvidence.resolve(
                        planned: .blocked(.privacyNeedsApproval),
                        sensitiveFound: scan.total,
                        cloudAttempted: false,
                        cloudCharsSent: 0,
                        sensitiveRedacted: 0,
                        fallbackUsed: false
                    )
                }
                throw PrivacyApprovalNeededError(kinds: scan.kinds)
            }
            let resolvedCloud: GenerationDestination
            if case .cloud = destination {
                resolvedCloud = destination
            } else if let connection = activeConnection, !connection.isTestService, connectionIsUsable(connection.id),
                      let key = try? credentials.read(for: connection.id),
                      (!connection.requiresKey || !key.isEmpty) {
                resolvedCloud = .cloud(connection, key)
            } else if let fallbackLocal = localModel {
                let note = scan.hasSensitive ? LocalPrivacyNote(kinds: scan.kinds, rerouted: false, localModelName: fallbackLocal.name) : nil
                return (localDestination(fallbackLocal), note, false,
                        RouteDecision(target: .local, reasons: [.cloudNotConfigured], redactBeforeUpload: false, needsUserApproval: false, allowFallback: false),
                        scan)
            } else {
                throw GenerationError(message: "当前没有可用的云端或本地模型。")
            }
            return (resolvedCloud, nil, false, decision, scan)
        }

        guard let model = localModel else {
            throw GenerationError(message: "当前路由要求在本地处理，但本机没有可用的本地模型，请先导入模型。")
        }
        let rerouted = configuredIsCloud
        let note: LocalPrivacyNote? = (scan.hasSensitive || requiresLocal)
            ? LocalPrivacyNote(kinds: messageScan.hasSensitive ? messageScan.kinds : scan.kinds,
                               rerouted: rerouted && scan.hasSensitive,
                               localModelName: model.name)
            : nil
        return (localDestination(model), note, rerouted && scan.hasSensitive, decision, scan)
    }

    /// 隐私改道时可用的本地模型：优先角色/全局的本地选择，其次任一已安装且文件完好的模型。
    private func privacyLocalModel(for persona: Persona) -> LocalModel? {
        if case .local(let model) = replyTarget(for: persona), let model, localModelFileExists(model) {
            return model
        }
        if let active = activeLocalModel, localModelFileExists(active) { return active }
        return localModels.first(where: localModelFileExists)
    }

    /// 把会话角色改绑到本地模型；没有绑定则切换到全局本地来源。返回是否成功。
    @discardableResult
    func recoverToLocal(for id: Conversation.ID) -> Bool {
        guard let index = conversationIndex(for: id) else { return false }
        let persona = persona(for: data.conversations[index])
        guard let local = activeLocalModel ?? localModels.first else {
            recoveryAction = nil
            error = "尚无可用的本地模型，请先导入本地模型后再改用本地。"
            return false
        }
        if persona.preferredModelRef?.isEmpty == false {
            var updated = persona
            updated.preferredModelRef = local.id.uuidString
            updated.preferredModelSource = .local
            guard savePersona(updated) else { return false }
        } else if library.activeLocalModelID != local.id {
            selectLocalModel(local.id)
        }
        selectReplySource(.local)
        error = nil
        recoveryAction = nil
        return true
    }

    /// 重新生成入口只提供给「最后一条 assistant 消息」（对齐 Android 仅末条显示入口）。
    func canRegenerate(_ messageID: ChatMessage.ID, in id: Conversation.ID) -> Bool {
        guard let index = conversationIndex(for: id),
              let last = data.conversations[index].messages.last,
              last.role == .assistant else { return false }
        return last.id == messageID
    }

    func replyTarget(for persona: Persona?) -> ReplyTarget {
        guard let reference = persona?.preferredModelRef, !reference.isEmpty else {
            switch replySource {
            case .local: return .local(activeLocalModel)
            case .cloud: return .cloud(activeConnection)
            case .appleIntelligence: return .appleIntelligence
            }
        }
        guard let id = UUID(uuidString: reference) else { return .unavailable }
        let local = localModels.first { $0.id == id }
        let cloud = visibleConnections.first { $0.id == id }
        switch persona?.preferredModelSource {
        case .local: return .local(local)
        case .cloud: return .cloud(cloud)
        case .appleIntelligence: return .unavailable
        case nil:
            // 旧角色只保存 UUID，用原来的记录推断来源。
            if let local { return .local(local) }
            if let cloud { return .cloud(cloud) }
            return .unavailable
        }
    }

    func voiceModel(for persona: Persona) -> LocalModel? {
        if case .local(let model) = replyTarget(for: persona) { return model }
        return activeLocalModel
    }

    /// 只读解析角色专属模型状态：直接复用 `replyTarget(for:)`（发送路径的同一套解析，
    /// 失效时**不自动回落**到全局），再补上「会员锁定 / 原选择已删除」的区分供 UI 显示。
    func modelStatus(for persona: Persona?) -> PersonaModelStatus {
        let reference = persona?.preferredModelRef ?? ""
        guard !reference.isEmpty else { return .followsGlobal(replySource) }
        switch replyTarget(for: persona) {
        case .local(let model):
            guard let model else { return .missing(reference) }
            return .boundLocal(model)
        case .cloud(let connection):
            guard let connection else { return .missing(reference) }
            return connectionIsUsable(connection.id) ? .boundCloud(connection) : .locked(connection.name)
        case .appleIntelligence, .unavailable:
            return .missing(reference)
        }
    }

    /// 绑定状态文案：角色列表 caption 与编辑页状态行共用。
    func modelStatusText(for persona: Persona?) -> String {
        switch modelStatus(for: persona) {
        case .followsGlobal:
            return "跟随当前回复来源"
        case .boundLocal(let model):
            return model.map { "本地 · \($0.name)" } ?? "⚠️ 原选择已不可用"
        case .boundCloud(let connection):
            return connection.map { "云端 · \($0.name)" } ?? "⚠️ 原选择已不可用"
        case .locked:
            return "🔒 当前等级无法使用此配置"
        case .missing:
            return "⚠️ 原选择已不可用"
        }
    }

    private enum GenerationDestination {
        case local(LocalModel, URL)
        case cloud(Connection, String)
        case appleIntelligence

        var isCloud: Bool {
            if case .cloud = self { return true }
            return false
        }

        func matchesSummaryRoute(_ original: Self) -> Bool {
            switch (self, original) {
            case let (.local(model, url), .local(previous, previousURL)):
                return url == previousURL && model.effectiveGeneration == previous.effectiveGeneration
            case let (.cloud(connection, key), .cloud(previous, previousKey)):
                return connection == previous && key == previousKey
            case (.appleIntelligence, .appleIntelligence):
                return true
            default:
                return false
            }
        }
    }

    private func localDestination(_ model: LocalModel) -> GenerationDestination {
        .local(model, modelFiles.url(for: model.id, format: model.fileFormat))
    }

    func prepareLocalModel(_ model: LocalModel) async throws {
        guard generatingFor == nil, !generatingStandalone, !quickRepliesLoading, memorySummaryTask == nil else { return }
        let url = modelFiles.url(for: model.id, format: model.fileFormat)
        if edgeCloudSettings.loadGuard {
            let fileBytes = Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            let availBytes = availableMemoryMb(fallbackFor: max(1, fileBytes >> 20)) << 20
            let decision = loadGuard.precheck(modelBytes: fileBytes, availableBytes: availBytes)
            if !decision.allowed, let message = decision.message {
                throw GenerationError(message: message)
            }
            loadGuard.beginLoad(modelID: model.id.uuidString)
        }
        defer {
            if edgeCloudSettings.loadGuard {
                loadGuard.endLoad()
            }
        }
        if model.fileFormat == .litertlm {
            await localInference.discardPreparedModel()
            try await liteRTInference.prepare(url: url, settings: model.effectiveGeneration,
                                              skipGPU: model.requiresCPUFallback == true)
        } else {
            await liteRTInference.discardPreparedModel()
            try await localInference.prepare(modelURL: url)
        }
    }

    func discardPreparedModels() async {
        await localInference.discardPreparedModel()
        await liteRTInference.discardPreparedModel()
    }

    func checkLocalModel(_ model: LocalModel) async throws -> (reply: String, writing: String, vision: Bool) {
        guard generatingFor == nil, !generatingStandalone, !importingModel, downloadState == nil,
              localModels.contains(where: { $0.id == model.id }) else {
            throw GenerationError(message: "当前无法检查模型。请等待其他任务完成后重试。")
        }
        clearQuickReplies()
        cancelMemorySummary()
        generatingStandalone = true
        defer { generatingStandalone = false }
        func probe(_ prompt: String) async throws -> String {
            let output = GeneratedText()
            try await stream(
                localDestination(model), persona: .assistant,
                messages: [ChatMessage(role: .user, text: prompt)], maximumTokens: 64,
                onRetry: {
                    output.value = ""
                    output.filter = AnswerTextFilter()
                }, onText: { output.value += output.filter.accept($0) }
            )
            let text = (output.value + output.filter.finish()).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { throw GenerationError(message: "模型没有返回正文。") }
            return text
        }
        let reply = try await probe("请用一句话向我问好。")
        let writing = try await probe("请用两句话写一个关于月亮的小故事。")
        let vision = if model.fileFormat == .litertlm {
            await liteRTInference.supportsVision(at: modelFiles.url(for: model.id, format: model.fileFormat))
        } else { false }
        return (reply, writing, vision)
    }

    private struct GenerationError: LocalizedError {
        let message: String
        var errorDescription: String? { message }
    }

    private func makeDestination(for persona: Persona, hasImages: Bool) -> GenerationDestination? {
        do {
            return try resolveDestination(for: persona, hasImages: hasImages)
        } catch {
            self.error = error.localizedDescription
            return nil
        }
    }

    private func resolveDestination(for persona: Persona?, hasImages: Bool) throws -> GenerationDestination {
        let hasOverride = !(persona?.preferredModelRef ?? "").isEmpty
        switch replyTarget(for: persona) {
        case .local(let model):
            // C3：GGUF 等纯文本本地接口也允许挂附件；图片不会喂给模型，
            // generate 会按 LocalImagePolicy 注入「无法看图」的占位提示（LiteRT 直传）。
            guard let model else {
                throw GenerationError(message: hasOverride ? "角色的本地模型已不可用，请在角色设置中重新选择。" : "请先在「本地模型」导入模型文件。")
            }
            return localDestination(model)
        case .cloud(let connection):
            guard let connection else {
                throw GenerationError(message: hasOverride ? "角色的云端连接已不可用，请在角色设置中重新选择。" : "请先在「云端」添加模型连接。")
            }
            // E8：已知 QA echo/mock 验收服务只用于验收脚本，不能用于正常聊天（读取密钥前拒绝）。
            guard !connection.isTestService else {
                throw GenerationError(message: "云端请求失败：模拟服务不能用于正常聊天。")
            }
            guard connectionIsUsable(connection.id) else {
                throw GenerationError(message: "角色的云端配置受会员等级限制，请重新选择。")
            }
            let key = try credentials.read(for: connection.id)
            guard !connection.requiresKey || !key.isEmpty else {
                throw CloudChat.Failure.invalidConfiguration
            }
            return .cloud(connection, key)
        case .appleIntelligence:
            if hasImages {
                throw GenerationError(message: "Apple 智能回复仅支持文本。请移除图片或切换模型。")
            }
            try AppleIntelligenceChat.checkAvailability()
            return .appleIntelligence
        case .unavailable:
            throw GenerationError(message: "角色专属模型已不可用，请在角色设置中重新选择。")
        }
    }

    @MainActor
    private final class GeneratedText {
        var value = ""
        var filter: AnswerTextFilter
        private var deliveredTaggedThinking = 0

        init(capturesThinking: Bool = false) {
            filter = AnswerTextFilter(capturesThinking: capturesThinking)
        }

        func takeTaggedThinking() -> String? {
            let all = filter.thinking
            guard all.count > deliveredTaggedThinking else { return nil }
            let increment = String(all.dropFirst(deliveredTaggedThinking))
            deliveredTaggedThinking = all.count
            return increment
        }

        func reset() {
            filter.reset()
            deliveredTaggedThinking = 0
        }
    }

    func describeAvatar(_ image: ImageAttachment, for persona: Persona) async throws -> String {
        guard case .cloud = replyTarget(for: persona) else {
            throw GenerationError(message: "请先为角色选用支持图片的云端模型。")
        }
        let target = try resolveDestination(for: persona, hasImages: true)
        guard case .cloud(var connection, let key) = target else {
            throw GenerationError(message: "请先为角色选用支持图片的云端模型。")
        }
        connection.temperature = 0.6
        connection.topP = 0.9
        let instruction = "你是图片描述助手。用简体中文客观描述图片中的人物形象（外貌、气质、风格），150 字以内，不要猜测身份姓名。"
        let question = ChatMessage(role: .user, text: "请描述这张头像。", attachments: [image])
        let output = GeneratedText()
        try await CloudChat().stream(connection: connection, key: key, persona: persona,
                                     messages: [question], maximumTokens: 400, onText: {
            output.value += output.filter.accept($0)
        }, systemPrompt: instruction)
        try Task.checkCancellation()
        let result = (output.value + output.filter.finish()).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !result.isEmpty else {
            throw GenerationError(message: "模型没有返回描述，可能不支持读图。")
        }
        return result
    }

    /// Independent single-turn inference with no chat history or chat writes.
    func generateStandalone(
        persona: Persona, instruction: String, identity: Identity, maximumTokens: Int,
        useRoleModel: Bool = false
    ) async throws -> String {
        guard activeIdentityID == identity.id else { throw CancellationError() }
        guard generatingFor == nil, !generatingStandalone else {
            throw GenerationError(message: "模型正在生成，请稍后再试。")
        }
        // Android's Moments uses the global source while keeping the selected role's prompt.
        let destination = try resolveDestination(for: useRoleModel ? persona : nil, hasImages: false)
        cancelMemorySummary()
        let session = identitySession
        let output = GeneratedText()
        // Android 朋友圈/悄悄话同样走 PromptComposer（云端 buildForCloud、本地 build）+ 世界观，
        // 不追加深度思考；这里沿用同一构建器，保持 prompt 行为不回退。
        let cloud: Bool
        let localModel: LocalModel?
        switch destination {
        case .cloud:
            cloud = true
            localModel = nil
        case .local(let model, _):
            cloud = false
            localModel = model
        case .appleIntelligence:
            cloud = false
            localModel = nil
        }
        let role = generationPersona(persona, identity: identity, deepThinking: false, cloud: cloud,
                                     localModel: localModel)
        generatingStandalone = true
        defer { generatingStandalone = false }
        try await stream(destination, persona: role, messages: [ChatMessage(role: .user, text: instruction)],
                         maximumTokens: maximumTokens, systemPrompt: role.systemPrompt, onRetry: {
            output.value = ""
            output.filter = AnswerTextFilter()
        }, onUsage: { [weak self] sample in
            if let localModel {
                _ = self?.recordLocalTokenUsage(sample, model: localModel, conversationID: nil, updateLastTurn: false)
            }
        }) {
            output.value += output.filter.accept($0)
        }
        try Task.checkCancellation()
        guard identitySession == session else { throw CancellationError() }
        let text = Self.cleanStandaloneOutput(output.value + output.filter.finish())
        guard !text.isEmpty else { throw GenerationError(message: "模型没有生成可保存的正文。") }
        return text
    }

    private static func cleanStandaloneOutput(_ raw: String) -> String {
        var text = raw.replacingOccurrences(of: #"(?is)<(think|thinking|reasoning)>.*?(</\1>|\z)"#,
                                            with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("```") && text.hasSuffix("```") && text.count >= 6 {
            text = String(text.dropFirst(3).dropLast(3)).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if text.count > 1 && ((text.hasPrefix("「") && text.hasSuffix("」")) ||
                              (text.hasPrefix("\"") && text.hasSuffix("\""))) {
            text = String(text.dropFirst().dropLast()).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return String(text.prefix(400))
    }

    func whispers(for personaID: Persona.ID, identityID: Identity.ID) -> [Whisper] {
        guard activeIdentityID == identityID else { return [] }
        return (data.whispers ?? []).filter { $0.personaID == personaID }
            .sorted { $0.createdAt > $1.createdAt }
    }

    func generateWhisper(as persona: Persona, identity: Identity) async throws {
        guard canWrite else { throw GenerationError(message: "无法保存本机聊天资料。") }
        let instruction = """
        请用\(persona.name)的口吻，给\(identity.name)写一句只有对方能看见的悄悄话。
        自然、简短，直接写正文，不要加标题或旁白。
        """
        let text = try await generateStandalone(persona: persona, instruction: instruction,
                                                identity: identity, maximumTokens: 200, useRoleModel: true)
        var next = data
        next.whispers = (next.whispers ?? []) + [Whisper(personaID: persona.id, text: text)]
        guard persist(next) else { throw GenerationError(message: "无法保存悄悄话。") }
    }

    func removeWhisper(_ id: Whisper.ID, for personaID: Persona.ID, identityID: Identity.ID) {
        guard activeIdentityID == identityID,
              var whispers = data.whispers,
              let index = whispers.firstIndex(where: { $0.id == id && $0.personaID == personaID }) else { return }
        whispers.remove(at: index)
        var next = data
        next.whispers = whispers
        _ = persist(next)
    }

    var worlds: [StoryWorld] { data.worlds ?? [] }

    func saveWorld(_ world: StoryWorld, identityID: Identity.ID, editing: Bool) -> Bool {
        guard activeIdentityID == identityID else {
            error = "当前身份已切换，请重新进入世界观。"
            return false
        }
        let enteredTitle = world.title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard enteredTitle.count <= 50 else {
            error = "世界观名称最多 50 字；现有内容不会被截断。"
            return false
        }
        guard world.summary.count <= 64_000 else {
            error = "世界设定超过 64000 字，请精简后保存；现有内容不会被截断。"
            return false
        }
        let validIDs = Set(visiblePersonas.map(\.id))
        let updated = StoryWorldPolicy.sanitizedWorld(world, validPersonaIDs: validIDs)
        guard !updated.title.isEmpty else {
            error = "请填写世界观名称。"
            return false
        }
        var current = worlds
        let duplicate = current.contains {
            $0.id != updated.id && $0.title.trimmingCharacters(in: .whitespacesAndNewlines)
                .caseInsensitiveCompare(updated.title) == .orderedSame
        }
        guard !duplicate else {
            error = "当前身份已有同名世界观，请使用不同的名称。"
            return false
        }
        if let index = current.firstIndex(where: { $0.id == world.id }) {
            current[index] = updated
        } else {
            guard !editing else {
                error = "世界观已删除。"
                return false
            }
            current.append(updated)
        }
        for index in current.indices where current[index].id != updated.id {
            current[index].personaIDs.subtract(updated.personaIDs)
            current[index] = StoryWorldPolicy.sanitizedWorld(current[index], validPersonaIDs: validIDs)
        }
        return persistWorlds(current, identityID: identityID)
    }

    func removeWorld(_ id: StoryWorld.ID, identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID else { return false }
        return persistWorlds(worlds.filter { $0.id != id }, identityID: identityID)
    }

    @discardableResult
    func saveWorldRelationship(
        _ relationship: WorldRelationship,
        in worldID: StoryWorld.ID,
        identityID: Identity.ID
    ) -> Bool {
        guard activeIdentityID == identityID,
              var current = worlds.first(where: { $0.id == worldID }) else {
            error = "世界观不存在或已切换身份。"
            return false
        }
        let cleaned = StoryWorldPolicy.sanitizedRelationship(relationship)
        if let validationError = StoryWorldPolicy.validateRelationship(cleaned, in: current) {
            error = validationError.localizedDescription
            return false
        }
        var list = current.relationships ?? []
        if let idx = list.firstIndex(where: { $0.id == cleaned.id }) {
            list[idx] = cleaned
        } else {
            list.append(cleaned)
        }
        current.relationships = list
        return saveWorld(current, identityID: identityID, editing: true)
    }

    @discardableResult
    func deleteWorldRelationship(
        _ relationshipID: WorldRelationship.ID,
        in worldID: StoryWorld.ID,
        identityID: Identity.ID
    ) -> Bool {
        guard activeIdentityID == identityID,
              var current = worlds.first(where: { $0.id == worldID }) else { return false }
        var list = current.relationships ?? []
        let countBefore = list.count
        list.removeAll { $0.id == relationshipID }
        guard list.count != countBefore else { return false }
        current.relationships = list.isEmpty ? nil : list
        return saveWorld(current, identityID: identityID, editing: true)
    }

    @discardableResult
    func saveWorldGroup(
        _ group: WorldGroup,
        in worldID: StoryWorld.ID,
        identityID: Identity.ID
    ) -> Bool {
        guard activeIdentityID == identityID,
              var current = worlds.first(where: { $0.id == worldID }) else {
            error = "世界观不存在或已切换身份。"
            return false
        }
        let cleaned = StoryWorldPolicy.sanitizedGroup(group)
        if let validationError = StoryWorldPolicy.validateGroup(cleaned, in: current) {
            error = validationError.localizedDescription
            return false
        }
        var list = current.groups ?? []
        if let idx = list.firstIndex(where: { $0.id == cleaned.id }) {
            list[idx] = cleaned
        } else {
            list.append(cleaned)
        }
        current.groups = list
        return saveWorld(current, identityID: identityID, editing: true)
    }

    @discardableResult
    func deleteWorldGroup(
        _ groupID: WorldGroup.ID,
        in worldID: StoryWorld.ID,
        identityID: Identity.ID
    ) -> Bool {
        guard activeIdentityID == identityID,
              var current = worlds.first(where: { $0.id == worldID }) else { return false }
        var list = current.groups ?? []
        let countBefore = list.count
        list.removeAll { $0.id == groupID }
        guard list.count != countBefore else { return false }
        current.groups = list.isEmpty ? nil : list
        return saveWorld(current, identityID: identityID, editing: true)
    }

    private func persistWorlds(_ updated: [StoryWorld], identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID else { return false }
        var next = data
        next.worlds = updated
        // Never rebind memories just because a role moved to another world.
        // Old world-scoped memories remain stored and visible in memory management,
        // but MemoryScope will not inject them in a different storyline.
        // In particular, removing a world must not convert its memories to global ones.
        return persist(next)
    }

    /// 角色所属世界观（Android 每个角色最多绑定一个，这里取第一个匹配）。
    func world(for persona: Persona) -> StoryWorld? {
        worlds.first { $0.personaIDs.contains(persona.id) }
    }

    // MARK: - 独立记忆

    var memorySummarySettings: MemorySummarySettings {
        data.memorySummarySettings ?? MemorySummarySettings()
    }

    @discardableResult
    func setMemorySummarySettings(_ settings: MemorySummarySettings, identityID: Identity.ID) -> Bool {
        guard identityID == activeIdentityID else { return false }
        guard settings != memorySummarySettings else { return true }
        cancelMemorySummary()
        var next = data
        next.memorySummarySettings = settings
        return persist(next)
    }

    /// 当前身份可见的记忆。`data` 是身份自己的 chat.json，切换身份即换文件；
    /// 这里再按 identityID 过滤一次，防止旧档或迁移数据串档。
    var memories: [MemoryEntry] {
        let active = activeIdentityID ?? Identity.defaultID
        return (data.memories ?? []).filter { $0.identityID == active }
    }

    func exportMemory(identityID: Identity.ID) throws -> Data {
        guard activeIdentityID == identityID else {
            throw GenerationError(message: MemoryPolicy.Validation.foreignIdentity.message)
        }
        guard membershipLevel.allowsMemoryExport else {
            throw GenerationError(message: "导出世界观与记忆需要 PRO 会员。")
        }
        return try MemoryExport.encode(identityID: identityID, worlds: worlds, memories: memories,
                                       conversations: visibleConversations)
    }

    /// Standalone JSON round trip for the current identity. API credentials,
    /// conversations, other identities and on-disk attachments are excluded.
    func exportWorldMemoryBundle(identityID: Identity.ID) throws -> Data {
        guard membershipLevel.allowsMemoryExport else {
            throw GenerationError(message: "导出世界观与记忆需要 PRO 会员。")
        }
        guard activeIdentityID == identityID else {
            throw GenerationError(message: "当前身份已切换，无法导出。")
        }
        return try WorldMemoryTransfer.export(worlds: worlds, memories: memories,
                                             identityID: identityID, personas: visiblePersonas)
    }

    /// Merge in a single persistence transaction, preserving every existing
    /// world and memory ID. Never replace another identity's contents.
    func importWorldMemoryBundle(_ json: Data, identityID: Identity.ID) throws -> Int {
        guard activeIdentityID == identityID else {
            throw GenerationError(message: "当前身份已切换，无法导入。")
        }
        let roles = visiblePersonas
        let incoming = try WorldMemoryTransfer.read(json, personas: roles)
        let personaIDs = Set(roles.map(\.id))
        let names = Dictionary(grouping: roles) {
            $0.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        }
        // Match immutable IDs first; fall back to a unique matching name only.
        // An ambiguous or missing role stays unbound and the affected memory is
        // skipped, rather than leaking into a generic/worldwide prompt.
        func mappedRole(_ imported: UUID) -> UUID? {
            if personaIDs.contains(imported) { return imported }
            guard let hint = incoming.personaNames?[imported.uuidString] else { return nil }
            let key = hint.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            guard let matches = names[key], matches.count == 1 else { return nil }
            return matches[0].id
        }

        var mergedWorlds = worlds
        var worldIDMap: [UUID: UUID] = [:]
        var changedWorlds = 0
        for original in incoming.worlds {
            let normalizedTitle = original.title.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !normalizedTitle.isEmpty else {
                throw GenerationError(message: "导入文件包含没有名称的世界观。")
            }
            let identicalID = mergedWorlds.firstIndex { $0.id == original.id }
            let sameTitleIndices = mergedWorlds.indices.filter {
                mergedWorlds[$0].title.trimmingCharacters(in: .whitespacesAndNewlines)
                    .caseInsensitiveCompare(normalizedTitle) == .orderedSame
            }
            guard identicalID != nil || sameTitleIndices.count <= 1 else {
                throw GenerationError(message: "存在多个同名世界观「\(normalizedTitle)」，请先区分名称再导入。")
            }
            let existingIndex = identicalID ?? sameTitleIndices.first
            let existingWorld = existingIndex.map { mergedWorlds[$0] }
            let occupiedByOther = Set(mergedWorlds.enumerated().flatMap { idx, world in
                idx == existingIndex ? [] : Array(world.personaIDs)
            })
            let safe = StoryWorldPolicy.mergedImportedWorld(
                original, into: existingWorld, validPersonaIDs: personaIDs,
                occupiedByOtherWorlds: occupiedByOther, mappedRole: mappedRole
            )
            if let existingIndex {
                if mergedWorlds[existingIndex] != safe {
                    mergedWorlds[existingIndex] = safe
                    changedWorlds += 1
                }
            } else {
                mergedWorlds.append(safe)
                changedWorlds += 1
            }
            worldIDMap[original.id] = safe.id
        }

        var next = data
        var mergedMemories = next.memories ?? []
        var seenIDs = Set(mergedMemories.map(\.id))
        var seenScopes = Set(mergedMemories.map(MemoryPolicy.dedupeKey))
        var addedMemories = 0
        for original in incoming.memories {
            guard !seenIDs.contains(original.id) else { continue }
            var safe = original
            safe.identityID = identityID
            if let roleID = original.personaID {
                guard let replacement = mappedRole(roleID) else { continue }
                safe.personaID = replacement
            }
            if let worldID = original.worldID {
                guard let replacement = worldIDMap[worldID]
                    ?? mergedWorlds.first(where: { $0.id == worldID })?.id else { continue }
                safe.worldID = replacement
            }
            safe = MemoryPolicy.sanitized(safe, now: original.updatedAt)
            let scopeStatus = MemoryPolicy.validate(
                safe, identityID: identityID, personaIDs: personaIDs, worlds: mergedWorlds
            )
            // A role may already belong to a different world on this device.
            // Keep the old world-bound memory as archived data, never turn it
            // into a role-wide/global memory or inject it into the new world.
            guard scopeStatus == .valid || scopeStatus == .personaNotInWorld,
                  seenScopes.insert(MemoryPolicy.dedupeKey(safe)).inserted else { continue }
            seenIDs.insert(safe.id)
            mergedMemories.append(safe)
            addedMemories += 1
        }
        guard changedWorlds + addedMemories > 0 else { return 0 }
        next.worlds = mergedWorlds
        next.memories = mergedMemories
        guard persist(next) else {
            throw GenerationError(message: "世界观与记忆导入保存失败。")
        }
        return changedWorlds + addedMemories
    }

    /// 扫描世界观二维码导入：同时自动创建/复用到场的关联角色，并合并世界观设定、角色关系与群组。
    func importWorldQRPayload(
        _ payload: WorldQRTransfer.Payload,
        identityID: Identity.ID
    ) throws -> WorldQRTransfer.ImportSummary {
        guard activeIdentityID == identityID else {
            throw GenerationError(message: "当前身份已切换，无法导入世界观。")
        }
        let normalizedTitle = payload.world.title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !normalizedTitle.isEmpty else {
            throw GenerationError(message: "二维码中的世界观名称为空。")
        }

        // 1) 合并二维码中携带的角色配置（按 UUID 或唯一同名复用，不存在则新增）。
        var nextLibrary = library
        var importedRoleIDMap: [UUID: UUID] = [:]
        var importedPersonasCount = 0

        for incomingRole in payload.personas {
            let trimmedName = incomingRole.name.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmedName.isEmpty else { continue }
            if let existing = nextLibrary.personas.first(where: { $0.id == incomingRole.id }) {
                importedRoleIDMap[incomingRole.id] = existing.id
                continue
            }
            let sameNamed = nextLibrary.personas.filter {
                $0.name.trimmingCharacters(in: .whitespacesAndNewlines)
                    .caseInsensitiveCompare(trimmedName) == .orderedSame
            }
            if sameNamed.count == 1 {
                importedRoleIDMap[incomingRole.id] = sameNamed[0].id
                continue
            }
            var clean = incomingRole
            clean.name = trimmedName
            clean.avatar = nil
            clean.systemPromptOverride = nil
            clean.identityID = nil
            nextLibrary.personas.append(clean)
            importedRoleIDMap[incomingRole.id] = clean.id
            importedPersonasCount += 1
        }

        if importedPersonasCount > 0 {
            guard persistLibrary(nextLibrary) else {
                throw GenerationError(message: "无法保存世界观关联角色。")
            }
        }

        // 2) 合并世界观本体、成员、关系与群组。
        let currentRoles = visiblePersonas
        let validPersonaIDs = Set(currentRoles.map(\.id))
        func mappedRole(_ originalID: UUID) -> UUID? {
            if let mapped = importedRoleIDMap[originalID], validPersonaIDs.contains(mapped) {
                return mapped
            }
            if validPersonaIDs.contains(originalID) { return originalID }
            return nil
        }

        var mergedWorlds = worlds
        let identicalID = mergedWorlds.firstIndex { $0.id == payload.world.id }
        let sameTitleIndices = mergedWorlds.indices.filter {
            mergedWorlds[$0].title.trimmingCharacters(in: .whitespacesAndNewlines)
                .caseInsensitiveCompare(normalizedTitle) == .orderedSame
        }
        guard identicalID != nil || sameTitleIndices.count <= 1 else {
            throw GenerationError(message: "当前存在多个同名世界观「\(normalizedTitle)」，请先区分名称后再导入。")
        }
        let existingIndex = identicalID ?? sameTitleIndices.first
        let existingWorld = existingIndex.map { mergedWorlds[$0] }
        let occupiedByOther = Set(mergedWorlds.enumerated().flatMap { idx, world in
            idx == existingIndex ? [] : Array(world.personaIDs)
        })

        let merged = StoryWorldPolicy.mergedImportedWorld(
            payload.world,
            into: existingWorld,
            validPersonaIDs: validPersonaIDs,
            occupiedByOtherWorlds: occupiedByOther,
            mappedRole: mappedRole
        )

        if let existingIndex {
            mergedWorlds[existingIndex] = merged
        } else {
            mergedWorlds.append(merged)
        }

        var next = data
        next.worlds = mergedWorlds
        guard persist(next) else {
            throw GenerationError(message: "无法保存导入的世界观。")
        }

        return WorldQRTransfer.ImportSummary(
            worldTitle: merged.title,
            importedPersonas: importedPersonasCount,
            linkedPersonas: merged.personaIDs.count,
            relationshipCount: merged.relationships?.count ?? 0,
            groupCount: merged.groups?.count ?? 0
        )
    }

    func canEditMemory(_ entry: MemoryEntry) -> Bool {
        entry.identityID == activeIdentityID &&
            (entry.source == .manual || membershipLevel.allowsEditingAutomaticMemory)
    }

    /// 新增 / 编辑一条记忆。校验失败时把原因写入 `error`，供 UI 直接显示。
    ///
    /// - 归属：条目必须属于当前身份、绑定对象必须存在、角色必须属于所选世界观。
    /// - 去重：同一身份 + 同一角色 + 同一世界观 + 归一文本相同即拒绝重复写入。
    func saveMemory(_ entry: MemoryEntry, identityID: Identity.ID, editing: Bool) -> Bool {
        guard activeIdentityID == identityID else {
            error = MemoryPolicy.Validation.foreignIdentity.message
            return false
        }
        let draft = MemoryPolicy.sanitized(entry)
        let result = MemoryPolicy.validate(draft, identityID: identityID,
                                           personaIDs: Set(visiblePersonas.map(\.id)),
                                           worlds: worlds)
        guard result == .valid else {
            error = result.message
            return false
        }
        guard !MemoryPolicy.isDuplicate(draft, among: data.memories ?? []) else {
            error = "已存在相同作用域的记忆。"
            return false
        }
        var next = data
        var all = next.memories ?? []
        if let index = all.firstIndex(where: { $0.id == draft.id }) {
            guard canEditMemory(all[index]), all[index].source == draft.source else {
                error = "编辑或删除自动总结需要 PRO 会员。"
                return false
            }
            all[index] = draft
        } else {
            guard !editing else {
                error = "记忆已删除。"
                return false
            }
            all.append(draft)
        }
        next.memories = all
        return persist(next)
    }

    func removeMemory(_ id: MemoryEntry.ID, identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID,
              let entry = (data.memories ?? []).first(where: { $0.id == id && $0.identityID == identityID }) else {
            return false
        }
        guard canEditMemory(entry) else {
            error = "编辑或删除自动总结需要 PRO 会员。"
            return false
        }
        var next = data
        next.memories = (next.memories ?? []).filter { $0.id != id }
        return persist(next)
    }

    /// 给角色副本写入统一构建的系统提示词（不落盘，只用于本次生成）。
    ///
    /// 系统规则层：本地路径优先使用该模型设置里的 `systemPrompt`（未配置时等价于
    /// Android `LumaSettings.DEFAULT_SYSTEM_PROMPT`）；云端路径保持原有 Android 默认
    /// 规则文案，由 `PromptComposer` 按云端语义换成回退规则并追加回复原则。
    private func generationPersona(_ persona: Persona, identity: Identity?,
                                   deepThinking: Bool, cloud: Bool,
                                   localModel: LocalModel? = nil,
                                   thoughtLink: ThoughtLinkState? = nil) -> Persona {
        var role = persona
        let currentWorld = world(for: persona)
        role.systemPromptOverride = PromptComposer.system(
            rules: generationRules(for: persona, cloud: cloud, localModel: localModel),
            persona: persona,
            preset: preset(for: persona),
            identity: identity,
            world: currentWorld,
            deepThinking: deepThinking,
            cloud: cloud,
            memories: cloud ? memories.filter { $0.localOnly != true } : memories,
            activeIdentityID: activeIdentityID,
            worldPersonas: visiblePersonas,
            thoughtLink: thoughtLink
        )
        return role
    }

    /// 角色当前会走到的本地模型（角色绑定优先，否则全局选择）；云端/无模型时为 nil。
    private func resolvedLocalModel(for persona: Persona) -> LocalModel? {
        if case .local(let model) = replyTarget(for: persona) { return model }
        return nil
    }

    /// `PromptComposer` 的系统规则层（对齐 Android `PromptComposer.build` 的第一个参数
    /// `perModel.systemPrompt`）：本地取模型设置，云端保持 Android 默认规则。
    private func generationRules(for persona: Persona, cloud: Bool, localModel: LocalModel?) -> String {
        guard !cloud, let model = localModel ?? resolvedLocalModel(for: persona) else {
            return PromptComposer.androidDefaultSystemPrompt
        }
        return model.effectiveGeneration.systemPrompt
    }

    /// 兼容入口：朋友圈 / 悄悄话 / 既有测试通过它拿「带完整系统提示词的角色副本」。
    ///
    /// 不再手动把身份/世界观拼进 `instructions`（那是「二次拼接」），统一交给
    /// `PromptComposer`；云端标记按角色实际解析到的回复来源推断。
    func personaForGeneration(_ persona: Persona, identity: Identity?) -> Persona {
        let cloud: Bool
        if case .cloud = replyTarget(for: persona) { cloud = true } else { cloud = false }
        return generationPersona(persona, identity: identity, deepThinking: false, cloud: cloud)
    }

    /// `generate` 实际注入请求的 system 文本（与本地/云端 `stream` 共用同一份）。
    /// 抽成方法便于 App 测试直接断言注入内容，而不必真的跑完一次模型生成。
    ///
    /// - Parameter localModel: 本次生成解析到的本地模型（用它的 `systemPrompt` 作规则）；
    ///   传 nil 时按角色绑定/全局来源推断（旧调用点行为不变）。
    func generationSystemPrompt(persona: Persona, identity: Identity?,
                                deepThinking: Bool, cloud: Bool,
                                localModel: LocalModel? = nil,
                                thoughtLink: ThoughtLinkState? = nil) -> String {
        generationPersona(persona, identity: identity, deepThinking: deepThinking, cloud: cloud,
                          localModel: localModel, thoughtLink: thoughtLink).systemPrompt
    }

    private func stream(
        _ destination: GenerationDestination, persona: Persona, messages: [ChatMessage],
        maximumTokens: Int? = nil, deepThinking: Bool = false,
        systemPrompt: String? = nil, temperature: Double? = nil,
        recordBackendFallback: Bool = true,
        showProviderThinking: Bool = false,
        onReady: (@MainActor @Sendable () -> Void)? = nil,
        onRetry: @MainActor @Sendable () -> Void,
        onUsage: (@MainActor @Sendable (LocalTokenUsageSample) -> Void)? = nil,
        onThinking: @escaping @MainActor @Sendable (String) -> Void = { _ in },
        onText: @escaping @MainActor @Sendable (String) -> Void
    ) async throws {
        switch destination {
        case .local(let model, let url):
            // 每个本地模型使用自己的推理参数（互不覆盖）；显式 maximumTokens 仍优先。
            let generation = model.effectiveGeneration
            if model.fileFormat == .litertlm {
                await localInference.discardPreparedModel()
                let didFallback = try await liteRTInference.stream(
                    url: url, persona: persona, messages: messages, settings: generation,
                    skipGPU: model.requiresCPUFallback == true, maximumTokens: maximumTokens,
                    deepThinking: deepThinking, systemPrompt: systemPrompt, onReady: onReady,
                    onRetry: onRetry, onUsage: onUsage, onText: onText
                )
                if didFallback, recordBackendFallback,
                   var models = library.localModels,
                   let index = models.firstIndex(where: { $0.id == model.id }),
                   models[index].requiresCPUFallback != true {
                    models[index].requiresCPUFallback = true
                    var next = library
                    next.localModels = models
                    _ = persistLibrary(next)
                }
            } else {
                await liteRTInference.discardPreparedModel()
                try await localInference.stream(modelURL: url, persona: persona, messages: messages,
                                                settings: generation,
                                                maximumTokens: maximumTokens,
                                                systemPrompt: systemPrompt, onReady: onReady,
                                                onUsage: onUsage, onText: onText)
            }
        case .appleIntelligence:
            try await AppleIntelligenceChat.stream(
                messages: messages, instructions: systemPrompt ?? persona.systemPrompt,
                maximumTokens: maximumTokens, onText: onText
            )
        case .cloud(let connection, let key):
            try await cloudChat.stream(connection: connection, key: key, persona: persona, messages: messages,
                                         maximumTokens: maximumTokens, thinking: deepThinking,
                                         showProviderThinking: showProviderThinking, onText: onText,
                                         onThinking: onThinking,
                                         temperature: temperature, systemPrompt: systemPrompt)
        }
    }

    private func generate(
        conversation: Conversation,
        messages: [ChatMessage],
        destination: GenerationDestination,
        deepThinking: Bool,
        localVoice: Bool,
        summary: MemorySummaryRequest? = nil,
        routeDecision: RouteDecision? = nil,
        routeScan: SensitiveInfoScan = .clean
    ) {
        let id = conversation.id
        let role = persona(for: conversation)
        let isCloudDestination: Bool
        let localModel: LocalModel?
        let usesAppleIntelligence: Bool
        let provider: DisplayedThinkingProvider?
        switch destination {
        case .cloud(let connection, _):
            usesAppleIntelligence = false
            isCloudDestination = true
            localModel = nil
            let source = connection.displayedThinkingProvider
            provider = source == .claudeSummary && !deepThinking ? nil : source
        case .local(let model, _):
            usesAppleIntelligence = false
            isCloudDestination = false
            localModel = model
            provider = nil
        case .appleIntelligence:
            usesAppleIntelligence = true
            isCloudDestination = false
            localModel = nil
            provider = nil
        }
        // 统一由 PromptComposer 构建（系统规则→预设→角色→记忆→身份→世界观→深度思考→云端原则），
        // 本地规则用该模型设置里的 systemPrompt；本地/云端都通过 `stream(..., systemPrompt:)` 注入，
        // 不再在 persona 上二次拼接。
        let rawSystem = generationSystemPrompt(persona: role, identity: identities?.activeIdentity,
                                               deepThinking: deepThinking && !usesAppleIntelligence, cloud: isCloudDestination,
                                               localModel: localModel,
                                               thoughtLink: localVoice ? nil : conversation.thoughtLink)
        // E9：本地/云端都先过滤历史（空白正文 / 未完成半段 / 错误气泡 / 仅本机消息）。
        // 云端请求层 `CloudChat.makeRequest` 会再过滤一次，保持幂等。
        let filteredMessages = ChatHistory.forRequest(messages, cloud: isCloudDestination)
        // C3：纯文本本地模型（GGUF 等）把图片换成「无法看图」占位提示；LiteRT 视觉模型直传。
        let imageAdjustedMessages: [ChatMessage]
        if let localModel, localModel.fileFormat != .litertlm {
            imageAdjustedMessages = LocalImagePolicy.applying(filteredMessages, supportsVision: false)
        } else {
            imageAdjustedMessages = filteredMessages
        }
        // 位置卡片在发送请求时展开成结构化提示（不改动历史气泡原文，不编造经纬度）。
        let rawRequestMessages: [ChatMessage] = imageAdjustedMessages.map { msg in
            guard let loc = msg.locationCard else { return msg }
            var enriched = msg
            enriched.text = LocationCardPolicy.promptGuidance(for: loc)
            return enriched
        }

        // 出云脱敏：仅在端云协同决策要求脱敏且目标为云端时触发；映射表只留本机内存。
        let system: String
        let requestMessages: [ChatMessage]
        let redactionPlaceholders: [String: String]
        let cloudCharsSent: Int
        if isCloudDestination, let routeDecision, routeDecision.redactBeforeUpload {
            let batch = PrivacyGuard.redactAll([rawSystem] + rawRequestMessages.map(\.text))
            system = batch.texts[0]
            var redactedMsgs = rawRequestMessages
            for idx in redactedMsgs.indices {
                redactedMsgs[idx].text = batch.texts[idx + 1]
            }
            requestMessages = redactedMsgs
            redactionPlaceholders = batch.placeholders
            cloudCharsSent = batch.texts.reduce(0) { $0 + $1.count }
        } else {
            system = rawSystem
            requestMessages = rawRequestMessages
            redactionPlaceholders = [:]
            cloudCharsSent = isCloudDestination ? (rawSystem.count + rawRequestMessages.reduce(0) { $0 + $1.text.count }) : 0
        }

        if let routeDecision, !localVoice {
            latestRouteEvidence[id] = RouteEvidence.resolve(
                planned: routeDecision,
                sensitiveFound: routeScan.total,
                cloudAttempted: isCloudDestination,
                cloudCharsSent: cloudCharsSent,
                sensitiveRedacted: redactionPlaceholders.count,
                fallbackUsed: false
            )
        }

        // 决定是否启用云端原生智能体 / 多智能体协作。
        let activeAgentMode: String
        let cloudConnForAgent: (Connection, String)?
        if case let .cloud(conn, key) = destination,
           conn.kind == .chatCompletions,
           edgeCloudSettings.enabled,
           (edgeCloudSettings.agentMode || edgeCloudSettings.multiAgent) {
            activeAgentMode = edgeCloudSettings.multiAgent ? "crew" : "cloud_tools"
            cloudConnForAgent = (conn, key)
        } else {
            activeAgentMode = "none"
            cloudConnForAgent = nil
        }

        // 实验指标跟踪（不含任何对话原文）。
        let currentSettings = edgeCloudSettings
        let userInputForTrace = messages.last(where: { $0.role == .user })?.text ?? ""
        let trace: GenerationTrace?
        if currentSettings.metricsEnabled, !localVoice, let routeDecision {
            let modelLabel: String
            let providerLabel: String
            switch destination {
            case .cloud(let c, _):
                modelLabel = c.model
                providerLabel = c.preset?.rawValue ?? "custom"
            case .local(let m, _):
                modelLabel = m.name
                providerLabel = "local"
            case .appleIntelligence:
                modelLabel = "apple-intelligence"
                providerLabel = "apple"
            }
            let price: ProviderPrice? = {
                guard case let .cloud(c, _) = destination else { return nil }
                return experimentPrices[c.preset?.rawValue ?? "custom"]
            }()
            let created = GenerationTrace(meta: GenerationMeta(
                target: isCloudDestination ? "CLOUD" : "LOCAL",
                reasons: routeDecision.reasons.map(\.rawValue),
                mode: currentSettings.mode.rawValue,
                privacyPolicy: currentSettings.privacy.rawValue,
                model: modelLabel,
                provider: providerLabel,
                complexity: EdgeCloudRouter.estimateComplexity(input: userInputForTrace, needsTools: activeAgentMode != "none"),
                inputChars: userInputForTrace.count,
                sensitiveFound: routeScan.total,
                agent: activeAgentMode,
                priceInCnyPerMTok: price?.inputPerMTok,
                priceOutCnyPerMTok: price?.outputPerMTok
            ))
            created.cloudCharsSent = cloudCharsSent
            created.sensitiveRedacted = redactionPlaceholders.count
            trace = created
        } else {
            trace = nil
        }

        lastGeneratedSystemPrompt = system
        lastGeneratedMessages = requestMessages
        let attempt = UUID()
        generationAttempt = attempt
        generatingFor = id
        loadingLocalModel = localModel != nil
        partialReply = ""
        partialThinking = ""
        partialThinkingProvider = provider
        agentStatusText = nil
        isStopping = false
        if !localVoice {
            let language = AppLanguageStore(defaults: preferences).resolved
            generationActivity?.begin(attempt: attempt, conversation: id,
                                      phase: localModel == nil ? .generating : .preparing,
                                      chinese: language == .zh, visible: showGenerationActivity) { [weak self] in
                guard let self, self.generationAttempt == attempt else { return }
                self.generation?.cancel()
                let failure = self.partialReply.isEmpty
                    ? L10n.text("系统结束了本次后台生成，请回到聊天后重试。", language: language) : nil
                self.finish(id, localVoice: false, completed: false, stoppedByUser: true,
                            failure: failure, summary: nil)
            }
        }
        generation = Task {
            guard generationAttempt == attempt else { return }
            let output = GeneratedText(capturesThinking: showProviderThinking)
            var completed = false
            var stoppedByUser = false
            var failureText: String?
            var recordedUsage: LocalTokenUsageSample?
            var usedLocalModel = localModel
            var fellBackToLocal = false
            var activePlaceholders = redactionPlaceholders
            do {
                let makeOnText: ([String: String]) -> (@MainActor @Sendable (String) -> Void) = { placeholders in
                    { chunk in
                        guard self.generationAttempt == attempt else { return }
                        let appended = output.filter.accept(chunk)
                        if !appended.isEmpty {
                            self.partialReply += appended
                            if !placeholders.isEmpty {
                                self.partialReply = PrivacyGuard.restore(self.partialReply, placeholders: placeholders)
                            }
                        }
                        if let tagged = output.takeTaggedThinking(), self.showProviderThinking {
                            self.partialThinking += tagged
                            if !placeholders.isEmpty {
                                self.partialThinking = PrivacyGuard.restore(self.partialThinking, placeholders: placeholders)
                            }
                        }
                        if !self.partialReply.isEmpty {
                            self.generationActivity?.setPhase(.writing, attempt: attempt)
                            self.generationActivity?.setProgress(generatedCharacters: self.partialReply.count, attempt: attempt)
                        }
                    }
                }
                let makeOnThinking: ([String: String]) -> (@MainActor @Sendable (String) -> Void) = { placeholders in
                    { chunk in
                        guard self.generationAttempt == attempt, self.showProviderThinking, provider != nil else { return }
                        self.partialThinking += chunk
                        if !placeholders.isEmpty {
                            self.partialThinking = PrivacyGuard.restore(self.partialThinking, placeholders: placeholders)
                        }
                    }
                }
                do {
                    if let (agentConnection, agentKey) = cloudConnForAgent {
                        // 云端智能体 / 多智能体协作（仅 OpenAI 兼容端点；出云前已完成脱敏，回复在本地还原）。
                        let historyPairs: [(String, String)] = requestMessages.dropLast().map { ($0.role.rawValue, $0.text) }
                        let seedHistory: [SeedMessage] = requestMessages.dropLast().map { SeedMessage(role: $0.role.rawValue, content: $0.text) }
                        let userPrompt = requestMessages.last?.text ?? ""
                        let registry = ToolRegistry(tools: [
                            CalculatorTool(),
                            CurrentTimeTool(),
                            ConversationSearchTool { historyPairs }
                        ])
                        struct CloudBridgeLlm: AgentLlm {
                            let chat: CloudChat
                            let connection: Connection
                            let key: String
                            func round(_ input: AgentRound, onText: @Sendable (String) async -> Void) async throws -> AgentRoundResult {
                                let res = try await chat.completeAgentRound(connection: connection, key: key, round: input)
                                if !res.text.isEmpty && res.toolCalls.isEmpty {
                                    await onText(res.text)
                                }
                                return res
                            }
                        }
                        let llm = CloudBridgeLlm(chat: cloudChat, connection: agentConnection, key: agentKey)
                        let eventHandler: @Sendable (AgentEvent) async -> Void = { [weak self] event in
                            await MainActor.run {
                                guard let self, self.generationAttempt == attempt else { return }
                                switch event {
                                case .toolStarted(let name, _):
                                    self.agentStatusText = "正在调用 \(name)…"
                                case .toolFinished(let name, let ok, _):
                                    trace?.onTool(ok: ok)
                                    self.agentStatusText = ok ? "已完成 \(name)" : "\(name) 执行失败"
                                case .stageChanged(let label):
                                    self.agentStatusText = label
                                }
                            }
                        }
                        let emitAgentText: @MainActor @Sendable (String) -> Void = { text in
                            guard self.generationAttempt == attempt else { return }
                            trace?.onText(text)
                            makeOnText(redactionPlaceholders)(text)
                        }
                        if activeAgentMode == "crew" {
                            let crew = try await CrewOrchestrator(llm: llm, registry: registry, onEvent: eventHandler)
                                .run(task: userPrompt, history: seedHistory)
                            emitAgentText(crew.finalText)
                        } else {
                            let agentSystem = system + "\n\n" + AgentOrchestrator.systemPromptAddendum()
                            _ = try await AgentOrchestrator(llm: llm, registry: registry, onEvent: eventHandler)
                                .run(
                                    AgentRound(systemPrompt: agentSystem, history: seedHistory, userMessage: userPrompt, tools: [], transcript: [])
                                ) { text in
                                    await emitAgentText(text)
                                }
                        }
                        self.agentStatusText = nil
                    } else {
                        try await stream(destination, persona: role, messages: requestMessages, deepThinking: deepThinking,
                                         systemPrompt: system, showProviderThinking: showProviderThinking, onReady: {
                            guard self.generationAttempt == attempt else { return }
                            self.loadingLocalModel = false
                            self.generationActivity?.setPhase(.generating, attempt: attempt)
                        }, onRetry: {
                            guard self.generationAttempt == attempt else { return }
                            self.partialReply = ""
                            self.partialThinking = ""
                            output.reset()
                            self.generationActivity?.setPhase(.preparing, attempt: attempt)
                        }, onUsage: { sample in
                            guard self.generationAttempt == attempt else { return }
                            recordedUsage = sample
                        }, onThinking: makeOnThinking(redactionPlaceholders), onText: { chunk in
                            trace?.onText(chunk)
                            makeOnText(redactionPlaceholders)(chunk)
                        })
                    }
                } catch {
                    guard generationAttempt == attempt else { return }
                    // 云端失败且策略允许回退、尚未输出正文、本机有可用模型 → 自动改走本地模型。
                    if isCloudDestination,
                       !Task.isCancelled,
                       partialReply.isEmpty,
                       routeDecision?.allowFallback == true,
                       let fallbackModel = privacyLocalModel(for: role) {
                        fellBackToLocal = true
                        usedLocalModel = fallbackModel
                        activePlaceholders = [:]
                        trace?.fallbackUsed = true
                        agentStatusText = nil
                        output.reset()
                        partialReply = ""
                        partialThinking = ""
                        loadingLocalModel = true
                        generationActivity?.setPhase(.preparing, attempt: attempt)
                        if let routeDecision, !localVoice {
                            latestRouteEvidence[id] = RouteEvidence.resolve(
                                planned: routeDecision,
                                sensitiveFound: routeScan.total,
                                cloudAttempted: true,
                                cloudCharsSent: cloudCharsSent,
                                sensitiveRedacted: redactionPlaceholders.count,
                                fallbackUsed: true
                            )
                        }
                        let localSystem = generationSystemPrompt(
                            persona: role,
                            identity: identities?.activeIdentity,
                            deepThinking: deepThinking,
                            cloud: false,
                            localModel: fallbackModel,
                            thoughtLink: localVoice ? nil : conversation.thoughtLink
                        )
                        let localMsgs = fallbackModel.fileFormat != .litertlm
                            ? LocalImagePolicy.applying(ChatHistory.forRequest(messages, cloud: false), supportsVision: false)
                            : ChatHistory.forRequest(messages, cloud: false)
                        try await stream(localDestination(fallbackModel), persona: role, messages: localMsgs,
                                         deepThinking: deepThinking, systemPrompt: localSystem,
                                         showProviderThinking: showProviderThinking, onReady: {
                            guard self.generationAttempt == attempt else { return }
                            self.loadingLocalModel = false
                            self.generationActivity?.setPhase(.generating, attempt: attempt)
                        }, onRetry: {
                            guard self.generationAttempt == attempt else { return }
                            self.partialReply = ""
                            self.partialThinking = ""
                            output.reset()
                            self.generationActivity?.setPhase(.preparing, attempt: attempt)
                        }, onUsage: { sample in
                            guard self.generationAttempt == attempt else { return }
                            recordedUsage = sample
                        }, onThinking: makeOnThinking([:]), onText: { chunk in
                            trace?.onText(chunk)
                            makeOnText([:])(chunk)
                        })
                    } else {
                        throw error
                    }
                }
                try Task.checkCancellation()
                completed = true
            } catch {
                guard generationAttempt == attempt else { return }
                if Task.isCancelled {
                    stoppedByUser = true
                } else {
                    // E11：本地失败归一成用户可读文案；云端保持 `CloudChat.Failure` 的分类文案。
                    let message = (isCloudDestination && !fellBackToLocal) || usesAppleIntelligence
                        ? error.localizedDescription
                        : ChatErrorText.friendlyLocal(error.localizedDescription)
                    failureText = message
                    self.error = message
                    if isCloudDestination && !fellBackToLocal {
                        self.recoveryAction = RecoveryAction(conversationID: id)
                    }
                }
            }
            // 正常完成 / 用户停止 / 失败都会落一条消息：失败且有半段保留半段（标记未完成），
            // 空回复失败则落 Android 同款错误气泡，用户可对末条重新生成。
            guard generationAttempt == attempt else { return }
            partialReply += output.filter.finish()
            if !activePlaceholders.isEmpty {
                partialReply = PrivacyGuard.restore(partialReply, placeholders: activePlaceholders)
            }
            if let tagged = output.takeTaggedThinking(), showProviderThinking {
                partialThinking += tagged
                if !activePlaceholders.isEmpty {
                    partialThinking = PrivacyGuard.restore(partialThinking, placeholders: activePlaceholders)
                }
            }
            if completed && partialReply.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                failureText = "模型没有生成可显示的正文。"
                self.error = failureText
                completed = false
                if isCloudDestination && !fellBackToLocal {
                    self.recoveryAction = RecoveryAction(conversationID: id)
                }
            }
            agentStatusText = nil
            if let trace {
                let record = trace.finish(
                    success: completed,
                    error: failureText,
                    output: partialReply,
                    input: userInputForTrace,
                    targetOverride: fellBackToLocal ? "LOCAL" : nil
                )
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    await self.experimentStore.add(record)
                    await self.refreshExperimentRecords()
                }
            }
            finish(id, localVoice: localVoice, completed: completed,
                   stoppedByUser: stoppedByUser, failure: failureText, summary: summary,
                   localModel: usedLocalModel, localUsage: recordedUsage)
        }
    }

    private func finish(_ id: Conversation.ID, localVoice: Bool, completed: Bool,
                        stoppedByUser: Bool, failure: String?,
                        summary: MemorySummaryRequest?,
                        localModel: LocalModel? = nil,
                        localUsage: LocalTokenUsageSample? = nil) {
        let attempt = generationAttempt
        var outcome: ChatGenerationPhase = stoppedByUser ? .stopped : .failed
        defer { generationActivity?.end(attempt, phase: outcome) }
        let regeneratedFrom = pendingRegeneratedFrom
        let activeSpark = pendingSparkTurn
        let replyText = partialReply
        // 本地模型没有服务商标签，但同样会把 <think>/<|channel>thought 等
        // 标签内的思考链交给这里；统一回退到通用标题，避免思考内容被吃掉。
        let provider = showProviderThinking
            ? (partialThinkingProvider ?? .apiReasoning)
            : nil
        let savedThinking = partialThinking.trimmingCharacters(in: .whitespacesAndNewlines)
        // 先复位生成状态：快捷回复的准入检查要求 generatingFor == nil。
        partialReply = ""
        partialThinking = ""
        partialThinkingProvider = nil
        generatingFor = nil
        loadingLocalModel = false
        isStopping = false
        generation = nil
        generationAttempt = nil
        pendingRegeneratedFrom = nil
        pendingSparkTurn = nil
        if let localModel, let localUsage {
            _ = recordLocalTokenUsage(localUsage, model: localModel, conversationID: id, updateLastTurn: true)
        }
        guard let index = conversationIndex(for: id) else { return }
        // 本轮用户消息带隐私标记时，回复同样只是本机产物；标记后云端历史不会再带上它。
        let privacyTurn = data.conversations[index].messages.last { $0.role == .user }?.localPrivacy != nil
        var reply: ChatMessage?
        if !replyText.isEmpty {
            var message = ChatMessage(role: .assistant, text: replyText)
            message.createdAt = Date()
            message.regeneratedFrom = regeneratedFrom
            if let provider, !savedThinking.isEmpty {
                message.thinking = savedThinking
                message.thinkingProvider = provider
            }
            if localVoice { message.localOnly = true }
            if privacyTurn {
                message.localPrivacy = LocalPrivacyNote(kinds: [], rerouted: false,
                                                       localModelName: localModel?.name)
            }
            // 失败但保留了半段、或用户主动停止：标记未完成，UI 显示「已停止生成」。
            if !completed || stoppedByUser || failure != nil { message.isComplete = false }
            reply = message
        } else if let failure {
            // 与 Android 一致：空回复失败也落一条错误气泡，用户可对末条重新生成。
            var message = ChatMessage(role: .assistant, text: failure)
            message.createdAt = Date()
            message.regeneratedFrom = regeneratedFrom
            message.isError = true
            if localVoice { message.localOnly = true }
            if privacyTurn {
                message.localPrivacy = LocalPrivacyNote(kinds: [], rerouted: false,
                                                       localModelName: localModel?.name)
            }
            reply = message
        }
        guard var reply else { return }
        var next = data
        let turnSucceeded = completed && !stoppedByUser && failure == nil
        if turnSucceeded && !localVoice {
            next.conversations[index].thoughtLink = ThoughtLinkPolicy.decrementAfterCompletedTurn(
                next.conversations[index].thoughtLink
            )
            if let activeSpark {
                let updatedSpark = SparkPolicy.recordCompletedSpark(
                    into: next.conversations[index].sparkState,
                    title: activeSpark.title,
                    theme: activeSpark.theme,
                    thoughtPrompt: activeSpark.thoughtPrompt
                )
                next.conversations[index].sparkState = updatedSpark
                reply.sparkCard = SparkCardPayload(
                    title: activeSpark.title,
                    theme: activeSpark.theme,
                    emoji: activeSpark.emoji,
                    streakDays: updatedSpark.streakDays,
                    thoughtPrompt: activeSpark.thoughtPrompt,
                    isReplyCard: true
                )
            }
        }
        next.conversations[index].messages.append(reply)
        next.conversations[index].updatedAt = Date()
        guard persist(next), turnSucceeded else { return }
        outcome = .ready
        if !localVoice { maybeGenerateQuickReplies(for: id) }
        if let summary { startMemorySummary(summary, replyID: reply.id) }
    }

    func reconcileGenerationActivities() async {
        await generationActivity?.endOrphans()
    }

    // MARK: - 自动记忆总结

    private struct MemorySummaryRequest {
        let revision: UUID
        let identityID: Identity.ID
        let conversationID: Conversation.ID
        let personaID: Persona.ID
        let worldID: StoryWorld.ID?
        let userMessageID: ChatMessage.ID
        let text: String
        let localOnly: Bool
        let destination: GenerationDestination
    }

    private func cancelMemorySummary() {
        memorySummaryRevision = UUID()
        memorySummaryTask?.cancel()
        memorySummaryTask = nil
    }

    private func memorySummaryRequest(for conversation: Conversation, message: ChatMessage, text: String,
                                      persona: Persona, destination: GenerationDestination) -> MemorySummaryRequest? {
        guard let identityID = activeIdentityID, !personaIsDeleted(for: conversation),
              MemorySummaryPolicy.shouldSummarize(
                text, settings: memorySummarySettings, cloud: destination.isCloud, now: Date(),
                lastSummary: lastMemorySummary[conversation.id]
              ) else { return nil }
        return MemorySummaryRequest(revision: memorySummaryRevision, identityID: identityID,
                                    conversationID: conversation.id, personaID: persona.id,
                                    worldID: world(for: persona)?.id, userMessageID: message.id,
                                    text: text, localOnly: message.localOnly == true, destination: destination)
    }

    private func memorySummaryContext(_ request: MemorySummaryRequest, replyID: ChatMessage.ID)
        -> (persona: Persona, world: StoryWorld?, destination: GenerationDestination)? {
        guard !Task.isCancelled, request.revision == memorySummaryRevision,
              activeIdentityID == request.identityID, memorySummaryConversation == request.conversationID,
              generatingFor == nil, !generatingStandalone,
              let index = conversationIndex(for: request.conversationID),
              MemorySummaryPolicy.shouldSummarize(
                request.text, settings: memorySummarySettings, cloud: request.destination.isCloud,
                now: Date(), lastSummary: lastMemorySummary[request.conversationID]
              ) else { return nil }
        let conversation = data.conversations[index]
        let persona = persona(for: conversation)
        let world = world(for: persona)
        guard persona.id == request.personaID, !personaIsDeleted(for: conversation), world?.id == request.worldID,
              conversation.messages.suffix(2).map(\.id) == [request.userMessageID, replyID] else { return nil }
        let liveDestination = request.localOnly
            ? voiceModel(for: persona).map(localDestination)
            : try? resolveDestination(for: persona, hasImages: false)
        guard let liveDestination, liveDestination.matchesSummaryRoute(request.destination) else { return nil }
        return (persona, world, liveDestination)
    }

    private func startMemorySummary(_ request: MemorySummaryRequest, replyID: ChatMessage.ID) {
        guard request.revision == memorySummaryRevision else { return }
        memorySummaryTask = Task(priority: .utility) { [weak self] in
            await self?.summarizeMemory(request, replyID: replyID)
        }
    }

    private func summarizeMemory(_ request: MemorySummaryRequest, replyID: ChatMessage.ID) async {
        defer {
            if request.revision == memorySummaryRevision { memorySummaryTask = nil }
        }
        await quickRepliesTask?.value
        guard let context = memorySummaryContext(request, replyID: replyID) else { return }
        let output = GeneratedText()
        do {
            let prompt = MemorySummaryPolicy.instruction(request.text, world: context.world)
            try await stream(context.destination, persona: context.persona, messages: [
                ChatMessage(role: .user, text: prompt)
            ], maximumTokens: 200, systemPrompt: MemorySummaryPolicy.system, recordBackendFallback: false,
               onRetry: {
                   output.value = ""
                   output.filter = AnswerTextFilter()
               }, onText: { output.value += output.filter.accept($0) })
            guard let summary = MemorySummaryPolicy.parse(output.value + output.filter.finish()),
                  memorySummaryContext(request, replyID: replyID) != nil else { return }
            let entry = MemoryEntry(identityID: request.identityID, personaID: request.personaID,
                                    worldID: request.worldID, text: summary.text, source: .autoSummary,
                                    title: summary.title, sourceMessageID: request.userMessageID,
                                    sourceConversationID: request.conversationID,
                                    localOnly: request.localOnly ? true : nil)
            var next = data
            let existing = next.memories ?? []
            guard !MemoryPolicy.isDuplicate(entry, among: existing) else { return }
            next.memories = existing + [entry]
            if persist(next, reportError: false) { lastMemorySummary[request.conversationID] = entry.createdAt }
        } catch {
            // 总结是独立的后台任务，失败不影响已经保存的聊天。
        }
    }

    // MARK: - 快捷回复 / 上下文感知「帮助我回复」（IOS-QA-24）

    var replyAssistSettings: ReplyAssistSettings {
        library.replyAssistSettings ?? ReplyAssistSettings()
    }

    @discardableResult
    func setReplyAssistSettings(_ settings: ReplyAssistSettings) -> Bool {
        var next = library
        next.replyAssistSettings = settings
        guard persistLibrary(next) else { return false }
        if !settings.enabled {
            clearQuickReplies()
        }
        return true
    }

    /// 当前会话可用的快捷回复；会话不匹配或轮次锚点失效时返回空，避免切换会话或新回合后串台。
    func quickReplies(for id: Conversation.ID) -> [String] {
        guard quickRepliesConversationID == id,
              let index = conversationIndex(for: id),
              quickRepliesAnchorID == data.conversations[index].messages.last?.id else {
            return []
        }
        return quickReplies
    }

    func isLoadingQuickReplies(for id: Conversation.ID) -> Bool {
        quickRepliesConversationID == id && quickRepliesLoading
    }

    func isQuickRepliesDismissed(for id: Conversation.ID) -> Bool {
        guard let index = conversationIndex(for: id),
              let anchor = data.conversations[index].messages.last?.id else { return false }
        return quickRepliesDismissedAnchor[id] == anchor
    }

    /// 是否有资格触发或显示「帮助我回复」（会话空闲、有可用模型、存在完整非错误角色回复）。
    func canUseQuickReplies(in id: Conversation.ID) -> Bool {
        guard replyAssistSettings.enabled, generatingFor == nil, !generatingStandalone,
              let index = conversationIndex(for: id),
              ReplyAssistPolicy.isEligible(data.conversations[index].messages) else { return false }
        return (try? resolveDestination(for: persona(for: data.conversations[index]), hasImages: false)) != nil
    }

    func canManualTriggerReplyAssist(in id: Conversation.ID) -> Bool {
        canUseQuickReplies(in: id)
            && !isLoadingQuickReplies(for: id)
            && quickReplies(for: id).isEmpty
    }

    /// 点击建议仅填入输入框草稿供修改，**不自动发送**（IOS-QA-24）。
    @discardableResult
    func applyReplySuggestionToDraft(_ text: String, in id: Conversation.ID) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !quickReplies(for: id).isEmpty, !trimmed.isEmpty, conversationIndex(for: id) != nil else {
            return false
        }
        setDraft(trimmed, for: id)
        return true
    }

    /// 兼容旧签名：点击快捷回复只接受属于当前会话的建议并直接发送。
    @discardableResult
    func sendQuickReply(_ text: String, in id: Conversation.ID, deepThinking: Bool = false) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !quickReplies(for: id).isEmpty, !trimmed.isEmpty else { return false }
        clearQuickReplies()
        return send(trimmed, attachments: [], in: id, deepThinking: deepThinking)
    }

    func dismissQuickReplies(for id: Conversation.ID) {
        if let index = conversationIndex(for: id),
           let anchor = data.conversations[index].messages.last?.id {
            quickRepliesDismissedAnchor[id] = anchor
        }
        if quickRepliesConversationID == id {
            clearQuickReplies()
        }
    }

    func requestReplyAssist(for id: Conversation.ID, avoiding previous: [String] = []) {
        guard replyAssistSettings.enabled, generatingFor == nil, !generatingStandalone,
              let index = conversationIndex(for: id) else { return }
        let conversation = data.conversations[index]
        guard ReplyAssistPolicy.isEligible(conversation.messages) else {
            clearQuickReplies()
            return
        }
        let anchorID = conversation.messages.last?.id
        quickRepliesDismissedAnchor[id] = nil
        quickRepliesTask?.cancel()
        let attempt = UUID()
        quickRepliesAttempt = attempt
        quickRepliesConversationID = id
        quickRepliesAnchorID = anchorID
        quickReplies = []
        quickRepliesLoading = true
        let session = identitySession
        quickRepliesTask = Task { [weak self] in
            guard let self else { return }
            await self.generateQuickReplies(
                for: id,
                attempt: attempt,
                session: session,
                anchorID: anchorID,
                avoiding: previous
            )
        }
    }

    private func clearQuickReplies() {
        quickRepliesAttempt = nil
        quickRepliesTask?.cancel()
        quickRepliesTask = nil
        quickReplies = []
        quickRepliesLoading = false
        quickRepliesConversationID = nil
        quickRepliesAnchorID = nil
    }

    /// 在开场白插入后或回复完成后按设置自动触发上下文推荐；尊重自动推荐与云端隐私开关。
    private func maybeGenerateQuickReplies(for id: Conversation.ID) {
        guard replyAssistSettings.enabled, quickRepliesTask == nil, !generatingStandalone, generatingFor == nil else {
            return
        }
        guard let index = conversationIndex(for: id) else { return }
        let conversation = data.conversations[index]
        guard ReplyAssistPolicy.isEligible(conversation.messages) else {
            clearQuickReplies()
            return
        }
        let persona = persona(for: conversation)
        guard let destination = try? resolveDestination(for: persona, hasImages: false) else { return }
        let isCloud: Bool
        switch destination {
        case .cloud: isCloud = true
        case .local, .appleIntelligence: isCloud = false
        }
        guard ReplyAssistPolicy.shouldAutoTrigger(settings: replyAssistSettings, cloud: isCloud) else {
            return
        }
        let anchorID = conversation.messages.last?.id
        quickRepliesDismissedAnchor[id] = nil
        let attempt = UUID()
        quickRepliesAttempt = attempt
        quickRepliesConversationID = id
        quickRepliesAnchorID = anchorID
        quickReplies = []
        quickRepliesLoading = true
        let session = identitySession
        quickRepliesTask = Task { [weak self] in
            guard let self else { return }
            await self.generateQuickReplies(
                for: id,
                attempt: attempt,
                session: session,
                anchorID: anchorID,
                avoiding: []
            )
        }
    }

    /// 独立旁路生成：不写聊天记录，也不占用 `generatingFor`；失败一律静默。
    private func generateQuickReplies(
        for id: Conversation.ID,
        attempt: UUID,
        session: UUID,
        anchorID: ChatMessage.ID?,
        avoiding previous: [String]
    ) async {
        defer {
            if quickRepliesAttempt == attempt {
                quickRepliesLoading = false
                quickRepliesTask = nil
            }
        }
        do {
            guard let index = conversationIndex(for: id) else { return }
            let conversation = data.conversations[index]
            guard conversation.messages.last?.id == anchorID else { return }
            guard isVisible(identityID: conversation.identityID) else { return }
            let persona = persona(for: conversation)
            guard let destination = try? resolveDestination(for: persona, hasImages: false) else {
                // 模型或连接不可用时静默放弃，不影响聊天主流程。
                return
            }
            let isCloud: Bool
            switch destination {
            case .cloud: isCloud = true
            case .local, .appleIntelligence: isCloud = false
            }
            let identity = identities?.activeIdentity
            let currentWorld = world(for: persona)
            let system = ReplyAssistPolicy.systemPrompt(
                identityName: identity?.name ?? "用户",
                identityBio: identity?.bio ?? "",
                persona: persona,
                world: currentWorld,
                worldPersonas: visiblePersonas,
                memories: isCloud ? memories.filter { $0.localOnly != true } : memories,
                activeIdentityID: activeIdentityID,
                avoiding: previous
            )
            var messages = ReplyAssistPolicy.history(conversation.messages, cloud: isCloud)
            let promptText = previous.isEmpty
                ? "请结合最近对话生成 4 条不同语气的回复建议。"
                : "请换一组全新且不同于刚才的 4 条回复建议。"
            messages.append(ChatMessage(role: .user, text: promptText))
            let output = GeneratedText()
            try await stream(destination, persona: persona, messages: messages,
                             maximumTokens: isCloud ? 260 : 360, deepThinking: false,
                             systemPrompt: system, temperature: isCloud ? 0.9 : nil,
                             onRetry: { output.value = "" }) { chunk in
                output.value += chunk
            }
            try Task.checkCancellation()
            let suggestions = ReplyAssistPolicy.parse(output.value, avoiding: previous)
            guard quickRepliesAttempt == attempt,
                  identitySession == session,
                  let latest = data.conversations.first(where: { $0.id == id }),
                  isVisible(identityID: latest.identityID),
                  latest.messages.last?.id == anchorID else { return }
            quickReplies = suggestions
            if suggestions.isEmpty {
                quickRepliesConversationID = nil
                quickRepliesAnchorID = nil
            }
        } catch is CancellationError {
            // 用户发送新消息、切换会话/身份导致的取消：静默。
        } catch {
            if quickRepliesAttempt == attempt { quickReplies = [] }
        }
    }

    // MARK: - 思维连接与续火花（IOS-QA-26 / IOS-QA-27）

    var defaultThoughtLinkTurns: Int {
        ThoughtLinkPolicy.clampedTurns(library.defaultThoughtLinkTurns ?? ThoughtLinkPolicy.defaultTurns)
    }

    @discardableResult
    func setDefaultThoughtLinkTurns(_ turns: Int) -> Bool {
        var next = library
        next.defaultThoughtLinkTurns = ThoughtLinkPolicy.clampedTurns(turns)
        return persistLibrary(next)
    }

    func thoughtLink(for id: Conversation.ID) -> ThoughtLinkState? {
        guard let index = conversationIndex(for: id),
              let state = data.conversations[index].thoughtLink,
              state.isActive else { return nil }
        return state
    }

    @discardableResult
    func setThoughtLink(idea: String, turns: Int, in id: Conversation.ID) -> Bool {
        guard Edition.thoughtLinkEnabled else { return false }
        guard let index = conversationIndex(for: id) else { return false }
        guard let state = ThoughtLinkPolicy.create(idea: idea, turns: turns) else {
            error = "请先输入思维连接的引导念头。"
            return false
        }
        var next = data
        next.conversations[index].thoughtLink = state
        return persist(next)
    }

    @discardableResult
    func clearThoughtLink(in id: Conversation.ID) -> Bool {
        guard Edition.thoughtLinkEnabled else { return true }
        guard let index = conversationIndex(for: id) else { return false }
        guard data.conversations[index].thoughtLink != nil else { return true }
        var next = data
        next.conversations[index].thoughtLink = nil
        return persist(next)
    }

    /// 竞赛版恒为关闭（`Edition.sparkEnabled`），标准版沿用用户的持久化开关。
    var sparkEnabled: Bool {
        Edition.sparkEnabled && (library.sparkEnabled ?? true)
    }

    @discardableResult
    func setSparkEnabled(_ enabled: Bool) -> Bool {
        var next = library
        next.sparkEnabled = enabled
        return persistLibrary(next)
    }

    var sparkReminderEnabled: Bool {
        library.sparkReminderEnabled ?? true
    }

    @discardableResult
    func setSparkReminderEnabled(_ enabled: Bool) -> Bool {
        var next = library
        next.sparkReminderEnabled = enabled
        return persistLibrary(next)
    }

    func sparkState(for id: Conversation.ID) -> ConversationSparkState {
        guard let index = conversationIndex(for: id) else { return ConversationSparkState() }
        return data.conversations[index].sparkState ?? ConversationSparkState()
    }

    func hasSparkedToday(in id: Conversation.ID, now: Date = Date()) -> Bool {
        SparkPolicy.hasSparkedToday(sparkState(for: id), now: now)
    }

    func previewNextSparkStreak(in id: Conversation.ID, now: Date = Date()) -> Int {
        SparkPolicy.previewNextStreak(from: sparkState(for: id), now: now)
    }

    // MARK: - AI 主动来电（对齐 Android incoming/IncomingCallManager）

    var incomingCallSettings: IncomingCallSettings {
        library.incomingCallSettings ?? IncomingCallSettings()
    }

    var incomingCallPlans: [IncomingCallPlan] {
        (library.incomingCallPlans ?? []).sorted { $0.scheduledAtMillis > $1.scheduledAtMillis }
    }

    var activeIncomingCallPlans: [IncomingCallPlan] {
        (library.incomingCallPlans ?? [])
            .filter(\.isActive)
            .sorted { $0.scheduledAtMillis < $1.scheduledAtMillis }
    }

    @discardableResult
    func updateIncomingCallSettings(_ transform: (inout IncomingCallSettings) -> Void) -> Bool {
        var next = library
        var settings = next.incomingCallSettings ?? IncomingCallSettings()
        transform(&settings)
        if !settings.cloudDecisionEnabled || !settings.privacyAcknowledged {
            if settings.mode == .aiSmart && (!settings.cloudDecisionEnabled && !settings.privacyAcknowledged) {
                // Keep mode selection editable in UI; validation guards actual execution
            }
        }
        next.incomingCallSettings = settings

        let nowMillis = Int64(Date().timeIntervalSince1970 * 1000.0)
        if var plans = next.incomingCallPlans {
            for idx in plans.indices where plans[idx].isActive {
                let roleAllowed = settings.allowedRoleIds.contains(plans[idx].roleId)
                if !settings.effectivelyOn || !roleAllowed {
                    plans[idx].status = IncomingCallStatus.cancelled
                    plans[idx].updatedAtMillis = nowMillis
                    removeScheduledIncomingNotification(planId: plans[idx].planId)
                }
            }
            next.incomingCallPlans = plans
        }

        guard persistLibrary(next) else { return false }

        if !incomingCallState.isPreview && incomingCallState.isRinging {
            let roleAllowed = incomingCallState.roleId.map { settings.allowedRoleIds.contains($0) } ?? false
            if !settings.effectivelyOn || !roleAllowed {
                incomingRingingTimeoutTask?.cancel()
                incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
            }
        }
        refreshIncomingScheduler()
        return true
    }

    func incomingValidatorContext(
        for roleId: UUID,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0),
        timeZone: TimeZone = .current
    ) -> IncomingCallPlanValidator.Context {
        let settings = incomingCallSettings
        let roleExists = visiblePersonas.contains { $0.id == roleId }
        let plans = library.incomingCallPlans ?? []

        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let nowDate = Date(timeIntervalSince1970: TimeInterval(nowMillis) / 1000.0)
        let startOfDay = calendar.startOfDay(for: nowDate)
        let startOfDayMillis = Int64(startOfDay.timeIntervalSince1970 * 1000.0)
        let weekAgoMillis = nowMillis - 7 * 86_400_000

        let firedStatuses: Set<String> = [
            IncomingCallStatus.ringing,
            IncomingCallStatus.answered,
            IncomingCallStatus.rejected,
            IncomingCallStatus.missed
        ]
        let firedToday = plans.filter {
            firedStatuses.contains($0.status) && max($0.lastFiredAtMillis, $0.scheduledAtMillis) >= startOfDayMillis
        }.count
        let firedThisWeek = plans.filter {
            firedStatuses.contains($0.status) && max($0.lastFiredAtMillis, $0.scheduledAtMillis) >= weekAgoMillis
        }.count
        let pendingTimes = plans
            .filter { $0.status == IncomingCallStatus.pending }
            .map(\.scheduledAtMillis)
        let existingIds = Set(plans.map(\.planId))

        return IncomingCallPlanValidator.Context(
            settings: settings,
            nowMillis: nowMillis,
            timeZone: timeZone,
            roleExists: roleExists,
            firedToday: firedToday,
            firedThisWeek: firedThisWeek,
            pendingScheduledTimes: pendingTimes,
            existingPlanIds: existingIds
        )
    }

    @discardableResult
    func scheduleIncomingCallDecision(
        _ decision: IncomingCallDecision,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0),
        timeZone: TimeZone = .current
    ) -> IncomingCallPlanValidator.Result {
        if decision.cancelRequested {
            _ = cancelIncomingCallPlan(decision.planId, nowMillis: nowMillis)
            incomingCallNotice = "已取消来电计划"
            return .ok
        }
        guard let scheduledMillis = CloudCallPlanner.parseIsoToMillis(decision.scheduledAtIso, fallbackTimeZone: timeZone) else {
            let reason = "来电时间格式无效"
            incomingCallNotice = reason
            return .rejected(reason: reason)
        }

        // A completed/missed/rejected plan is history, not an occupied call slot.
        // Preserve the history while assigning a new unique ID for repeat scheduling.
        let archivedIDs = Set((library.incomingCallPlans ?? [])
            .filter { !$0.isActive }.map(\.planId))
        let planId = archivedIDs.contains(decision.planId)
            ? "\(decision.planId)-\(UUID().uuidString.prefix(8).lowercased())"
            : decision.planId
        let context = incomingValidatorContext(for: decision.roleId, nowMillis: nowMillis, timeZone: timeZone)
        let validation = IncomingCallPlanValidator.validate(
            planId: planId,
            roleId: decision.roleId,
            scheduledAtMillis: scheduledMillis,
            context: context,
            forFiring: false,
            enforceFrequencyLimits: false
        )
        guard case .ok = validation else {
            if case let .rejected(reason) = validation {
                incomingCallNotice = "未安排来电：\(reason)"
            }
            return validation
        }

        let role = visiblePersonas.first { $0.id == decision.roleId }
        let convId = role.flatMap { latestConversation(for: $0)?.id }
        let plan = IncomingCallPlan(
            planId: planId,
            roleId: decision.roleId,
            conversationId: convId,
            scheduledAtMillis: scheduledMillis,
            timezoneId: decision.timezoneId.isEmpty ? timeZone.identifier : decision.timezoneId,
            status: IncomingCallStatus.pending,
            reason: decision.reason.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "角色主动来电" : decision.reason,
            source: decision.source,
            createdAtMillis: nowMillis,
            updatedAtMillis: nowMillis,
            lastFiredAtMillis: 0
        )

        var next = library
        var plans = next.incomingCallPlans ?? []
        plans.removeAll { $0.planId == plan.planId }
        plans.append(plan)
        next.incomingCallPlans = plans
        guard persistLibrary(next) else {
            return .rejected(reason: "无法保存来电计划")
        }

        scheduleLocalIncomingNotification(for: plan, roleName: role?.name ?? "AI 角色")
        refreshIncomingScheduler()

        let df = DateFormatter()
        df.timeZone = timeZone
        df.dateFormat = "MM-dd HH:mm"
        let formatted = df.string(from: plan.scheduledDate)
        incomingCallNotice = "已安排来电：\(role?.name ?? "AI") · \(formatted)"
        return .ok
    }

    @discardableResult
    func scheduleFixedIncomingCall(
        now: Date = Date(),
        timeZone: TimeZone = .current
    ) -> IncomingCallPlanValidator.Result {
        let settings = incomingCallSettings
        guard let role = visiblePersonas.first(where: { settings.allowedRoleIds.contains($0.id) }) else {
            let reason = "请先勾选至少一个允许主动来电的角色"
            incomingCallNotice = reason
            return .rejected(reason: reason)
        }
        let nowMillis = Int64(now.timeIntervalSince1970 * 1000.0)
        let targetMillis = FixedTimeScheduleCalculator.nextOccurrenceMillis(
            nowMillis: nowMillis,
            hour: settings.fixedHour,
            minute: settings.fixedMinute,
            timeZone: timeZone
        )
        let isoFormatter = ISO8601DateFormatter()
        isoFormatter.timeZone = timeZone
        isoFormatter.formatOptions = [.withInternetDateTime]
        let targetIso = isoFormatter.string(from: Date(timeIntervalSince1970: TimeInterval(targetMillis) / 1000.0))
        // Keep fixed-time plans distinct across repeats even at the same clock time.
        let planId = "fixed-\(targetMillis)-\(role.id.uuidString.prefix(8).lowercased())-\(UUID().uuidString.prefix(8).lowercased())"
        let decision = IncomingCallDecision(
            planId: planId,
            roleId: role.id,
            scheduledAtIso: targetIso,
            timezoneId: timeZone.identifier,
            status: IncomingCallStatus.pending,
            reason: String(format: "固定时间来电（%02d:%02d）", settings.fixedHour, settings.fixedMinute),
            source: IncomingCallSource.userFixed
        )
        return scheduleIncomingCallDecision(decision, nowMillis: nowMillis, timeZone: timeZone)
    }

    func requestAIIncomingCallPlan(
        now: Date = Date(),
        timeZone: TimeZone = .current
    ) async -> IncomingCallPlanValidator.Result {
        let settings = incomingCallSettings
        guard settings.enabled else {
            let r = "主动来电已关闭"
            incomingCallNotice = r
            return .rejected(reason: r)
        }
        guard !settings.pausedAll else {
            let r = "已暂停全部主动来电"
            incomingCallNotice = r
            return .rejected(reason: r)
        }
        guard settings.mode == .aiSmart else {
            let r = "请先将来电模式切换为「AI 智能规划」"
            incomingCallNotice = r
            return .rejected(reason: r)
        }
        guard settings.cloudDecisionEnabled && settings.privacyAcknowledged else {
            let r = "请先开启云端 AI 决策并确认隐私说明"
            incomingCallNotice = r
            return .rejected(reason: r)
        }
        let allowedRoles = visiblePersonas.filter { settings.allowedRoleIds.contains($0.id) }
        guard let firstRole = allowedRoles.first else {
            let r = "请先勾选至少一个允许主动来电的角色"
            incomingCallNotice = r
            return .rejected(reason: r)
        }

        let candidates: [CloudCallPlanner.RoleCandidate] = allowedRoles.enumerated().map { idx, role in
            let latestConv = latestConversation(for: role)
            let lastMsg = latestConv?.messages.last(where: { $0.isComplete != false && $0.isError != true })?.text ?? ""
            return CloudCallPlanner.RoleCandidate(
                index: idx + 1,
                roleId: role.id,
                name: role.name,
                bio: [role.background, role.personality].filter { !$0.isEmpty }.joined(separator: "；"),
                recentSummary: lastMsg
            )
        }

        let nowMillis = Int64(now.timeIntervalSince1970 * 1000.0)
        do {
            let destination = try resolveDestination(for: firstRole, hasImages: false)
            let userPrompt = CloudCallPlanner.buildUserPrompt(
                settings: settings,
                candidates: candidates,
                now: now,
                timeZone: timeZone
            )
            let output = GeneratedText()
            try await stream(
                destination,
                persona: firstRole,
                messages: [ChatMessage(role: .user, text: userPrompt)],
                maximumTokens: 250,
                deepThinking: false,
                systemPrompt: CloudCallPlanner.systemPrompt,
                temperature: 0.4,
                onRetry: { output.value = "" }
            ) { chunk in
                output.value += chunk
            }
            if let parsed = CloudCallPlanner.parseDecision(
                raw: output.value,
                candidates: candidates,
                defaultRoleId: firstRole.id,
                timeZone: timeZone
            ) {
                return scheduleIncomingCallDecision(parsed.decision, nowMillis: nowMillis, timeZone: timeZone)
            } else {
                let r = "云端 AI 返回格式无法解析"
                incomingCallNotice = r
                return .rejected(reason: r)
            }
        } catch {
            let r = "AI 规划请求失败：\(error.localizedDescription)"
            incomingCallNotice = r
            return .rejected(reason: r)
        }
    }

    @discardableResult
    func cancelIncomingCallPlan(
        _ planId: String,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
    ) -> Bool {
        var next = library
        guard var plans = next.incomingCallPlans,
              let idx = plans.firstIndex(where: { $0.planId == planId }) else {
            return false
        }
        plans[idx].status = IncomingCallStatus.cancelled
        plans[idx].updatedAtMillis = nowMillis
        next.incomingCallPlans = plans
        guard persistLibrary(next) else { return false }
        removeScheduledIncomingNotification(planId: planId)
        if incomingCallState.planId == planId {
            incomingRingingTimeoutTask?.cancel()
            incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .cancel(planId: planId))
        }
        incomingCallNotice = "已取消来电计划"
        refreshIncomingScheduler()
        return true
    }

    @discardableResult
    func clearAllIncomingCallPlans(
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
    ) -> Bool {
        var next = library
        var plans = next.incomingCallPlans ?? []
        for idx in plans.indices where plans[idx].isActive {
            plans[idx].status = IncomingCallStatus.cancelled
            plans[idx].updatedAtMillis = nowMillis
            removeScheduledIncomingNotification(planId: plans[idx].planId)
        }
        next.incomingCallPlans = plans
        guard persistLibrary(next) else { return false }
        if !incomingCallState.isPreview && incomingCallState.isRinging {
            incomingRingingTimeoutTask?.cancel()
            incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
        }
        incomingCallNotice = "已清空全部待执行来电计划"
        refreshIncomingScheduler()
        return true
    }

    func previewIncomingCall(
        roleID: Persona.ID? = nil,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
    ) {
        let settings = incomingCallSettings
        let role = roleID.flatMap { id in visiblePersonas.first(where: { $0.id == id }) }
            ?? visiblePersonas.first(where: { settings.allowedRoleIds.contains($0.id) })
            ?? visiblePersonas.first
            ?? Persona.assistant
        let planId = "preview-\(nowMillis)"
        incomingRingingTimeoutTask?.cancel()
        incomingCallState = IncomingCallStateMachine.reduce(
            state: incomingCallState,
            event: .arrive(
                planId: planId,
                roleId: role.id,
                conversationId: latestConversation(for: role)?.id,
                roleName: role.name,
                avatarSymbol: role.avatarSymbol ?? "person.crop.circle.fill",
                reason: "来电界面预览",
                source: IncomingCallSource.localTest,
                isPreview: true,
                nowMillis: nowMillis
            )
        )
        startIncomingRingingTimeout(planId: planId)
    }

    func dismissIncomingCallPreview() {
        guard incomingCallState.isPreview else { return }
        incomingRingingTimeoutTask?.cancel()
        incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
    }

    @discardableResult
    func arriveIncomingCall(
        planId: String,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0),
        timeZone: TimeZone = .current,
        userInitiated: Bool = false
    ) -> Bool {
        var next = library
        guard var plans = next.incomingCallPlans,
              let idx = plans.firstIndex(where: { $0.planId == planId }) else {
            return false
        }
        let plan = plans[idx]
        guard plan.status == IncomingCallStatus.pending || plan.status == IncomingCallStatus.ringing else {
            return false
        }

        let context = incomingValidatorContext(for: plan.roleId, nowMillis: nowMillis, timeZone: timeZone)
        let check = IncomingCallPlanValidator.validate(
            planId: plan.planId,
            roleId: plan.roleId,
            scheduledAtMillis: plan.scheduledAtMillis,
            context: context,
            forFiring: true,
            enforceFrequencyLimits: !userInitiated && (
                plan.source == IncomingCallSource.aiCloud ||
                plan.source == IncomingCallSource.serverPush
            )
        )
        guard case .ok = check,
              let role = visiblePersonas.first(where: { $0.id == plan.roleId }) else {
            plans[idx].status = IncomingCallStatus.expired
            plans[idx].updatedAtMillis = nowMillis
            next.incomingCallPlans = plans
            _ = persistLibrary(next)
            return false
        }

        plans[idx].status = IncomingCallStatus.ringing
        plans[idx].lastFiredAtMillis = nowMillis
        plans[idx].updatedAtMillis = nowMillis
        next.incomingCallPlans = plans
        guard persistLibrary(next) else { return false }

        incomingRingingTimeoutTask?.cancel()
        incomingCallState = IncomingCallStateMachine.reduce(
            state: incomingCallState,
            event: .arrive(
                planId: plan.planId,
                roleId: role.id,
                conversationId: plan.conversationId ?? latestConversation(for: role)?.id,
                roleName: role.name,
                avatarSymbol: role.avatarSymbol ?? "person.crop.circle.fill",
                reason: plan.reason,
                source: plan.source,
                isPreview: false,
                nowMillis: nowMillis
            )
        )
        startIncomingRingingTimeout(planId: plan.planId)
        return true
    }

    @discardableResult
    func answerIncomingCall(
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0),
        micGranted: Bool = true
    ) -> Bool {
        if incomingCallState.isPreview {
            dismissIncomingCallPreview()
            return true
        }
        let planId = incomingCallState.planId
        guard !planId.isEmpty, incomingAnswerGuard.tryAcquire(planId: planId) else {
            return false
        }
        defer { incomingAnswerGuard.release(planId: planId) }

        var next = library
        let planIdx = next.incomingCallPlans?.firstIndex(where: { $0.planId == planId })
        let plan = planIdx.flatMap { next.incomingCallPlans?[$0] }

        if let ineligibility = IncomingCallAnswerEligibility.check(
            status: plan?.status,
            lastFiredAtMillis: plan?.lastFiredAtMillis ?? 0,
            nowMillis: nowMillis,
            effectivelyOn: incomingCallSettings.effectivelyOn
        ) {
            incomingCallNotice = ineligibility
            incomingRingingTimeoutTask?.cancel()
            incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
            return false
        }

        guard let idx = planIdx,
              var plans = next.incomingCallPlans,
              let role = visiblePersonas.first(where: { $0.id == plans[idx].roleId }) else {
            incomingRingingTimeoutTask?.cancel()
            incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
            return false
        }

        incomingRingingTimeoutTask?.cancel()
        incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .answer)

        let convId: Conversation.ID
        if let existingId = plans[idx].conversationId, conversationIndex(for: existingId) != nil {
            convId = existingId
        } else if let latest = latestConversation(for: role) {
            convId = latest.id
        } else if let created = createConversation(with: role) {
            convId = created
            next = library
            plans = next.incomingCallPlans ?? plans
        } else {
            incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
            return false
        }

        let resolved = IncomingCallAnswerRecorder.resolve(
            micGranted: micGranted,
            callStarted: micGranted,
            callStillActive: micGranted,
            planStillRinging: plans[idx].status == IncomingCallStatus.ringing
        )
        if let nextStatus = IncomingCallAnswerRecorder.nextStatus(
            currentStatus: plans[idx].status,
            resolved: resolved
        ) {
            plans[idx].status = nextStatus
            plans[idx].conversationId = convId
            plans[idx].updatedAtMillis = nowMillis
            next.incomingCallPlans = plans
            _ = persistLibrary(next)
        }

        removeScheduledIncomingNotification(planId: planId)
        incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)

        if resolved == IncomingCallStatus.answered {
            activeIncomingVoiceCall = IncomingVoiceCallSession(conversationID: convId, persona: role)
            return true
        } else {
            incomingCallNotice = "麦克风未授权，来电记为未接"
            return false
        }
    }

    @discardableResult
    func rejectIncomingCall(
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
    ) -> Bool {
        if incomingCallState.isPreview {
            dismissIncomingCallPreview()
            return true
        }
        let planId = incomingCallState.planId
        guard !planId.isEmpty else { return false }
        incomingRingingTimeoutTask?.cancel()

        var next = library
        if var plans = next.incomingCallPlans,
           let idx = plans.firstIndex(where: { $0.planId == planId }) {
            plans[idx].status = IncomingCallStatus.rejected
            plans[idx].updatedAtMillis = nowMillis
            next.incomingCallPlans = plans
            _ = persistLibrary(next)
        }
        removeScheduledIncomingNotification(planId: planId)
        incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .reject)
        incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
        return true
    }

    @discardableResult
    func timeoutIncomingCall(
        planId: String,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
    ) -> Bool {
        guard incomingCallState.planId == planId, incomingCallState.phase == .ringing else {
            return false
        }
        incomingRingingTimeoutTask?.cancel()
        if !incomingCallState.isPreview {
            var next = library
            if var plans = next.incomingCallPlans,
               let idx = plans.firstIndex(where: { $0.planId == planId && $0.status == IncomingCallStatus.ringing }) {
                plans[idx].status = IncomingCallStatus.missed
                plans[idx].updatedAtMillis = nowMillis
                next.incomingCallPlans = plans
                _ = persistLibrary(next)
            }
            removeScheduledIncomingNotification(planId: planId)
        }
        incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .timeout)
        incomingCallState = IncomingCallStateMachine.reduce(state: incomingCallState, event: .clear)
        return true
    }

    private func startIncomingRingingTimeout(planId: String) {
        incomingRingingTimeoutTask?.cancel()
        incomingRingingTimeoutTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(IncomingCallStateMachine.ringingTimeoutMs))
            guard !Task.isCancelled, let self else { return }
            _ = self.timeoutIncomingCall(planId: planId)
        }
    }

    private func refreshIncomingScheduler() {
        incomingSchedulerTask?.cancel()
        guard let nextPlan = activeIncomingCallPlans.first(where: { $0.status == IncomingCallStatus.pending }) else {
            return
        }
        let nowMillis = Int64(Date().timeIntervalSince1970 * 1000.0)
        let delayMs = max(100, nextPlan.scheduledAtMillis - nowMillis)
        let planId = nextPlan.planId
        incomingSchedulerTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(delayMs))
            guard !Task.isCancelled, let self else { return }
            _ = self.arriveIncomingCall(planId: planId)
            self.refreshIncomingScheduler()
        }
    }

    private func scheduleLocalIncomingNotification(for plan: IncomingCallPlan, roleName: String) {
        #if canImport(UserNotifications) && os(iOS)
        let planId = plan.planId
        let reason = plan.reason
        let scheduledAtMillis = plan.scheduledAtMillis
        Task {
            let center = UNUserNotificationCenter.current()
            guard (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) == true else {
                return
            }
            let content = UNMutableNotificationContent()
            content.title = "\(roleName) 正在来电"
            content.subtitle = "AI 角色来电 · 非运营商电话"
            content.body = reason.isEmpty ? "点击进入 Genn AI 接听角色语音通话" : reason
            content.sound = .default
            content.userInfo = ["incoming_plan_id": planId]

            let delaySeconds = max(1.0, (Double(scheduledAtMillis) / 1000.0) - Date().timeIntervalSince1970)
            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: delaySeconds, repeats: false)
            let request = UNNotificationRequest(
                identifier: "luma.incoming.\(planId)",
                content: content,
                trigger: trigger
            )
            try? await center.add(request)
        }
        #endif
    }

    private func removeScheduledIncomingNotification(planId: String) {
        #if canImport(UserNotifications) && os(iOS)
        UNUserNotificationCenter.current().removePendingNotificationRequests(
            withIdentifiers: ["luma.incoming.\(planId)"]
        )
        #endif
    }

    // MARK: - 全量数据 ZIP 备份与恢复（按身份合并，不含 API Key）

    func exportFullBackup(
        moments: MomentsStore,
        attachments: AttachmentStore = .shared
    ) async throws -> Data {
        let allIdentities = identities?.identities ?? [.default]
        let activeID = activeIdentityID ?? Identity.defaultID
        var profiles: [UUID: ChatData] = [:]
        for identity in allIdentities {
            if identity.id == activeID {
                profiles[identity.id] = data
            } else if identity.id == Identity.defaultID {
                profiles[identity.id] = library
            } else if let identities,
                      let loaded = try Self.readSnapshot(identities.dataFile(for: identity.id)) {
                profiles[identity.id] = loaded
            } else {
                profiles[identity.id] = ChatData(identityID: identity.id)
            }
        }
        let prefs = FullBackup.Preferences(
            language: preferences.string(forKey: L10n.storageKey),
            showProviderThinking: showProviderThinking,
            showGenerationActivity: showGenerationActivity
        )
        let input = FullBackup.ArchiveInput(
            identities: allIdentities,
            activeIdentityID: activeID,
            library: library,
            profiles: profiles,
            moments: moments.moments,
            preferences: prefs
        )
        return try await FullBackup.makeArchive(input, attachments: attachments)
    }

    /// 微信风格「按会话选择导出」：只打包当前身份下被勾选的聊天记录及关联角色，
    /// 保持与 `FullBackup` 完全相同的 ZIP 格式，目标设备导入时按会话与消息 ID 无损合并。
    func exportSelectedChatBackup(
        conversationIDs: Set<Conversation.ID>,
        includeWorldsAndMemories: Bool,
        includeMoments: Bool,
        moments: MomentsStore,
        attachments: AttachmentStore = .shared
    ) async throws -> Data {
        let activeID = activeIdentityID ?? Identity.defaultID
        let selectedConversations = visibleConversations.filter { conversationIDs.contains($0.id) }
        guard !selectedConversations.isEmpty else {
            throw GenerationError(message: "请至少选择一个要迁移或备份的聊天会话。")
        }

        let referencedPersonaIDs = Set(selectedConversations.compactMap(\.personaID))
        var filteredLibrary = ChatData(identityID: Identity.defaultID)
        filteredLibrary.personas = library.personas.filter {
            referencedPersonaIDs.contains($0.id) || includeWorldsAndMemories
        }

        var filteredProfile = ChatData(identityID: activeID)
        filteredProfile.conversations = selectedConversations
        if includeWorldsAndMemories {
            filteredProfile.worlds = worlds
            filteredProfile.memories = memories
            filteredProfile.groupConversations = data.groupConversations
            filteredProfile.virtualPhones = data.virtualPhones
        }

        let currentIdentity = identities?.identities.first { $0.id == activeID } ?? .default
        let selectedMoments = includeMoments ? moments.visible(for: activeID) : []
        let input = FullBackup.ArchiveInput(
            identities: [currentIdentity],
            activeIdentityID: activeID,
            library: filteredLibrary,
            profiles: [activeID: filteredProfile],
            moments: selectedMoments,
            preferences: nil
        )
        return try await FullBackup.makeArchive(input, attachments: attachments)
    }

    func importFullBackup(
        _ archive: Data,
        moments: MomentsStore,
        attachments: AttachmentStore = .shared
    ) async throws -> FullBackup.ImportSummary {
        let activeID = activeIdentityID ?? Identity.defaultID
        let imported = try await FullBackup.readArchive(
            archive, currentIdentityID: activeID, attachments: attachments
        )

        if imported.kind == .momentsOnly {
            guard let added = moments.merge(imported.moments) else {
                for image in imported.savedAttachments { await attachments.remove(image) }
                throw GenerationError(message: moments.error ?? "无法保存导入的朋友圈数据。")
            }
            return FullBackup.ImportSummary(importedMoments: added)
        }

        var summary = FullBackup.ImportSummary()
        do {
            if let identities {
                summary.importedIdentities = identities.upsertImported(imported.identities)
            }

            var nextLibrary = library
            if let shared = imported.shared {
                nextLibrary = FullBackup.mergeSharedLibrary(
                    current: nextLibrary, incoming: shared, summary: &summary
                )
            }
            let validPersonaIDs = Set(nextLibrary.personas.map(\.id))

            if let defaultProfile = imported.profiles.first(where: { $0.identityID == Identity.defaultID }) {
                nextLibrary = FullBackup.mergeIdentityProfile(
                    current: nextLibrary,
                    incoming: defaultProfile,
                    validPersonaIDs: validPersonaIDs,
                    summary: &summary
                )
            }

            guard persistLibrary(nextLibrary) else {
                throw GenerationError(message: error ?? "无法保存导入的共享配置。")
            }

            for profile in imported.profiles where profile.identityID != Identity.defaultID {
                if let identities {
                    let targetFile = identities.dataFile(for: profile.identityID)
                    let base: ChatData
                    if profile.identityID == activeID {
                        base = data
                    } else {
                        base = try Self.readSnapshot(targetFile) ?? ChatData(identityID: profile.identityID)
                    }
                    let merged = FullBackup.mergeIdentityProfile(
                        current: base,
                        incoming: profile,
                        validPersonaIDs: validPersonaIDs,
                        summary: &summary
                    )
                    try Self.write(merged, to: targetFile)
                    if profile.identityID == activeID {
                        data = merged
                        canWrite = true
                    }
                } else if profile.identityID == activeID {
                    let merged = FullBackup.mergeIdentityProfile(
                        current: data,
                        incoming: profile,
                        validPersonaIDs: validPersonaIDs,
                        summary: &summary
                    )
                    guard persist(merged) else {
                        throw GenerationError(message: error ?? "无法保存导入的会话数据。")
                    }
                }
            }

            if let addedMoments = moments.merge(imported.moments) {
                summary.importedMoments = addedMoments
            }
            return summary
        } catch {
            for image in imported.savedAttachments { await attachments.remove(image) }
            throw error
        }
    }

    // MARK: - 多角色 AI 群聊（IOS-QA-28）

    var visibleGroupConversations: [GroupConversation] {
        (data.groupConversations ?? [])
            .filter { isVisible(identityID: $0.identityID) }
            .sorted {
                let lhsPinned = $0.isPinned == true
                let rhsPinned = $1.isPinned == true
                if lhsPinned != rhsPinned { return lhsPinned }
                return $0.updatedAt > $1.updatedAt
            }
    }

    func groupConversation(for id: GroupConversation.ID) -> GroupConversation? {
        guard let idx = groupConversationIndex(for: id) else { return nil }
        return data.groupConversations?[idx]
    }

    func groupMembers(for group: GroupConversation) -> [Persona] {
        let map = Dictionary(uniqueKeysWithValues: visiblePersonas.map { ($0.id, $0) })
        return group.personaIDs.compactMap { map[$0] }
    }

    private func groupConversationIndex(for id: GroupConversation.ID) -> Int? {
        data.groupConversations?.firstIndex { $0.id == id && isVisible(identityID: $0.identityID) }
    }

    func createGroupConversation(title: String = "", personaIDs: [Persona.ID]) -> GroupConversation.ID? {
        let validIDs = GroupChatPolicy.normalizedMemberIDs(personaIDs, among: visiblePersonas)
        guard validIDs.count >= GroupChatPolicy.minimumMembers else {
            error = "请至少选择 2 个角色创建群聊。"
            return nil
        }
        let memberMap = Dictionary(uniqueKeysWithValues: visiblePersonas.map { ($0.id, $0) })
        let members = validIDs.compactMap { memberMap[$0] }
        let group = GroupConversation(
            title: GroupChatPolicy.sanitizedTitle(title, members: members),
            personaIDs: validIDs,
            replyMode: .sequential,
            messages: [],
            updatedAt: Date(),
            identityID: activeIdentityID
        )
        var next = data
        next.groupConversations = (next.groupConversations ?? []) + [group]
        guard persist(next) else { return nil }
        return group.id
    }

    @discardableResult
    func updateGroupMembers(_ personaIDs: [Persona.ID], title: String? = nil, in id: GroupConversation.ID) -> Bool {
        guard let idx = groupConversationIndex(for: id) else { return false }
        let validIDs = GroupChatPolicy.normalizedMemberIDs(personaIDs, among: visiblePersonas)
        guard validIDs.count >= GroupChatPolicy.minimumMembers else {
            error = "群聊至少保留 2 个有效角色。"
            return false
        }
        let memberMap = Dictionary(uniqueKeysWithValues: visiblePersonas.map { ($0.id, $0) })
        let members = validIDs.compactMap { memberMap[$0] }
        var next = data
        next.groupConversations?[idx].personaIDs = validIDs
        if let title {
            next.groupConversations?[idx].title = GroupChatPolicy.sanitizedTitle(title, members: members)
        }
        next.groupConversations?[idx].updatedAt = Date()
        return persist(next)
    }

    @discardableResult
    func setGroupReplyMode(_ mode: GroupReplyMode, in id: GroupConversation.ID) -> Bool {
        guard let idx = groupConversationIndex(for: id),
              var list = data.groupConversations else { return false }
        list[idx].replyMode = mode
        var next = data
        next.groupConversations = list
        return persist(next)
    }

    @discardableResult
    func setGroupPinned(_ id: GroupConversation.ID, pinned: Bool) -> Bool {
        guard let idx = groupConversationIndex(for: id),
              var list = data.groupConversations else { return false }
        list[idx].isPinned = pinned
        var next = data
        next.groupConversations = list
        return persist(next)
    }

    @discardableResult
    func deleteGroupConversation(_ id: GroupConversation.ID) -> Bool {
        guard groupConversationIndex(for: id) != nil else { return false }
        if generatingGroupFor == id {
            groupGenerationAttempt = nil
            groupGenerationTask?.cancel()
            groupGenerationTask = nil
            generatingGroupFor = nil
            generatingGroupSpeakerID = nil
            partialGroupReply = ""
            partialGroupThinking = ""
            partialGroupThinkingProvider = nil
            isStopping = false
        }
        var next = data
        next.groupConversations?.removeAll { $0.id == id && isVisible(identityID: $0.identityID) }
        return persist(next)
    }

    @discardableResult
    func deleteGroupMessage(_ messageID: GroupChatMessage.ID, in id: GroupConversation.ID) -> Bool {
        guard let idx = groupConversationIndex(for: id),
              var list = data.groupConversations else { return false }
        let before = list[idx].messages.count
        list[idx].messages.removeAll { $0.id == messageID }
        guard list[idx].messages.count != before else { return false }
        var next = data
        next.groupConversations = list
        return persist(next)
    }

    @discardableResult
    func sendGroupMessage(
        _ text: String,
        targetPersonaID: Persona.ID? = nil,
        in id: GroupConversation.ID,
        deepThinking: Bool = false
    ) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              generatingFor == nil,
              generatingGroupFor == nil,
              !generatingStandalone,
              let idx = groupConversationIndex(for: id),
              var list = data.groupConversations else {
            return false
        }
        let group = list[idx]
        let members = groupMembers(for: group)
        let speakers = GroupChatPolicy.resolvedSpeakers(
            text: trimmed,
            // A Siri intent can explicitly choose a single participant for one
            // turn without permanently changing this group's reply mode.
            mode: targetPersonaID == nil ? group.replyMode : .targeted,
            explicitTargetID: targetPersonaID,
            members: members
        )
        guard !speakers.isEmpty else {
            error = "群聊中暂无可发言的角色成员。"
            return false
        }

        let mentions = GroupChatPolicy.mentionedMembers(in: trimmed, members: members).map(\.id)
        let userMsg = GroupChatMessage(
            senderKind: .user,
            personaID: nil,
            speakerName: nil,
            text: trimmed,
            createdAt: Date(),
            mentionedPersonaIDs: mentions.isEmpty ? nil : mentions
        )
        list[idx].messages.append(userMsg)
        list[idx].updatedAt = Date()
        var next = data
        next.groupConversations = list
        guard persist(next) else { return false }

        startGroupTurns(for: id, speakers: speakers, deepThinking: deepThinking)
        return true
    }

    /// Siri workflow: validate -> create -> persist first message -> schedule all AI replies.
    /// Roll back the newly created empty group if message submission fails.
    func createAndMessageGroupFromSiri(title: String, memberIDs: [Persona.ID],
                                       text: String) throws -> GroupConversation.ID {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw SiriChatFailure.emptyMessage }
        guard generatingFor == nil, generatingGroupFor == nil, !generatingStandalone else {
            throw SiriChatFailure.busy
        }
        let validIDs = GroupChatPolicy.normalizedMemberIDs(memberIDs, among: visiblePersonas)
        guard validIDs.count >= GroupChatPolicy.minimumMembers else {
            throw SiriChatFailure.groupNeedsMembers
        }
        guard let id = createGroupConversation(title: title, personaIDs: validIDs) else {
            throw SiriChatFailure.save
        }
        guard sendGroupMessage(trimmed, in: id, deepThinking: deepThinking) else {
            _ = deleteGroupConversation(id)
            throw SiriChatFailure.save
        }
        siriGroupPresentationID = id
        return id
    }

    /// Siri workflow: resolve saved group -> validate optional member -> append text ->
    /// trigger the existing generation pipeline -> navigate to that group.
    func sendGroupMessageFromSiri(_ text: String, groupID: GroupConversation.ID,
                                  targetRoleID: Persona.ID? = nil) throws {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw SiriChatFailure.emptyMessage }
        guard let group = groupConversation(for: groupID) else { throw SiriChatFailure.groupMissing }
        if let targetRoleID, !group.personaIDs.contains(targetRoleID) {
            throw SiriChatFailure.roleMissing
        }
        guard generatingFor == nil, generatingGroupFor == nil, !generatingStandalone else {
            throw SiriChatFailure.busy
        }
        guard sendGroupMessage(trimmed, targetPersonaID: targetRoleID, in: groupID,
                               deepThinking: deepThinking) else {
            throw SiriChatFailure.save
        }
        siriGroupPresentationID = groupID
    }

    /// Siri workflow: search local saved messages and navigate to the newest match.
    /// Includes group chats. No data leaves the device for this search.
    func findAndOpenHistoryFromSiri(_ query: String) throws -> String {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw SiriChatFailure.emptySearch }
        var best: (date: Date, title: String, excerpt: String, conversationID: UUID?, groupID: UUID?)?
        for conversation in visibleConversations where !personaIsDeleted(for: conversation) {
            for message in conversation.messages where message.text.localizedStandardContains(trimmed) {
                let date = message.createdAt ?? conversation.updatedAt
                if best == nil || date > best!.date {
                    best = (date, persona(for: conversation).name, String(message.text.prefix(100)),
                            conversation.id, nil)
                }
            }
        }
        for group in visibleGroupConversations {
            for message in group.messages where message.text.localizedStandardContains(trimmed) {
                if best == nil || message.createdAt > best!.date {
                    best = (message.createdAt, group.title, String(message.text.prefix(100)), nil, group.id)
                }
            }
        }
        guard let best else { throw SiriChatFailure.historyMissing }
        if let id = best.conversationID {
            siriChatPresentation = .conversation(id)
        } else if let id = best.groupID {
            siriGroupPresentationID = id
        }
        return "\(best.title)：\(best.excerpt)"
    }

    @discardableResult
    func retryLastGroupTurn(in id: GroupConversation.ID, deepThinking: Bool = false) -> Bool {
        guard generatingFor == nil, generatingGroupFor == nil, !generatingStandalone,
              let idx = groupConversationIndex(for: id),
              var list = data.groupConversations,
              let last = list[idx].messages.last else { return false }
        let members = groupMembers(for: list[idx])
        guard !members.isEmpty else { return false }
        let retrySpeakers: [Persona]
        if last.senderKind == .persona, (last.failed || last.stoppedEarly) {
            if let speaker = last.personaID.flatMap({ pid in members.first(where: { $0.id == pid }) }) {
                retrySpeakers = [speaker]
            } else {
                retrySpeakers = [members[0]]
            }
            list[idx].messages.removeLast()
            var next = data
            next.groupConversations = list
            guard persist(next) else { return false }
        } else {
            retrySpeakers = [members[0]]
        }
        startGroupTurns(for: id, speakers: retrySpeakers, deepThinking: deepThinking)
        return true
    }

    private func startGroupTurns(
        for id: GroupConversation.ID,
        speakers: [Persona],
        deepThinking: Bool
    ) {
        let attempt = UUID()
        groupGenerationAttempt = attempt
        generatingGroupFor = id
        isStopping = false
        let session = identitySession
        groupGenerationTask = Task { [weak self] in
            guard let self else { return }
            await self.runGroupTurns(for: id, speakers: speakers, deepThinking: deepThinking,
                                     attempt: attempt, session: session)
        }
    }

    private func runGroupTurns(
        for id: GroupConversation.ID,
        speakers: [Persona],
        deepThinking: Bool,
        attempt: UUID,
        session: UUID
    ) async {
        defer {
            if groupGenerationAttempt == attempt {
                groupGenerationAttempt = nil
                groupGenerationTask = nil
                generatingGroupFor = nil
                generatingGroupSpeakerID = nil
                partialGroupReply = ""
                partialGroupThinking = ""
                partialGroupThinkingProvider = nil
                isStopping = false
            }
        }
        let identity = identities?.activeIdentity
        let identityName = identity?.name ?? PromptComposer.userName
        for speaker in speakers {
            guard groupGenerationAttempt == attempt, identitySession == session, !Task.isCancelled else {
                break
            }
            guard let idx = groupConversationIndex(for: id),
                  let group = data.groupConversations?[idx] else { break }
            let members = groupMembers(for: group)
            generatingGroupSpeakerID = speaker.id
            partialGroupReply = ""
            partialGroupThinking = ""
            partialGroupThinkingProvider = nil

            let destination: GenerationDestination
            do {
                destination = try resolveDestination(for: speaker, hasImages: false)
            } catch {
                appendGroupMessage(
                    GroupChatMessage(
                        senderKind: .persona,
                        personaID: speaker.id,
                        speakerName: speaker.name,
                        text: error.localizedDescription,
                        createdAt: Date(),
                        isError: true
                    ),
                    to: id
                )
                self.error = error.localizedDescription
                break
            }

            let isCloud: Bool
            let localModel: LocalModel?
            let provider: DisplayedThinkingProvider?
            switch destination {
            case .cloud(let connection, _):
                isCloud = true
                localModel = nil
                let source = connection.displayedThinkingProvider
                provider = source == .claudeSummary && !deepThinking ? nil : source
            case .local(let model, _):
                isCloud = false
                localModel = model
                provider = nil
            case .appleIntelligence:
                isCloud = false
                localModel = nil
                provider = nil
            }
            partialGroupThinkingProvider = provider

            let baseSystem = generationSystemPrompt(
                persona: speaker,
                identity: identity,
                deepThinking: deepThinking && localModel?.fileFormat != nil ? deepThinking : (deepThinking && isCloud),
                cloud: isCloud,
                localModel: localModel
            )
            let system = GroupChatPolicy.speakerSystemPrompt(
                speaker: speaker,
                baseSystemPrompt: baseSystem,
                group: group,
                members: members,
                identityName: identityName
            )
            let requestMessages = GroupChatPolicy.requestMessages(
                from: group.messages,
                speaker: speaker,
                members: members,
                cloud: isCloud
            )

            let output = GeneratedText(capturesThinking: showProviderThinking)
            var recordedUsage: LocalTokenUsageSample?
            var completed = false
            var cancelled = false
            var failureText: String?

            do {
                try await stream(
                    destination,
                    persona: speaker,
                    messages: requestMessages,
                    deepThinking: deepThinking && isCloud,
                    systemPrompt: system,
                    showProviderThinking: showProviderThinking,
                    onRetry: {
                        guard self.groupGenerationAttempt == attempt else { return }
                        self.partialGroupReply = ""
                        self.partialGroupThinking = ""
                        output.reset()
                    },
                    onUsage: { sample in
                        guard self.groupGenerationAttempt == attempt else { return }
                        recordedUsage = sample
                    },
                    onThinking: { chunk in
                        guard self.groupGenerationAttempt == attempt,
                              self.showProviderThinking, provider != nil else { return }
                        self.partialGroupThinking += chunk
                    },
                    onText: { chunk in
                        guard self.groupGenerationAttempt == attempt else { return }
                        self.partialGroupReply += output.filter.accept(chunk)
                        if let tagged = output.takeTaggedThinking(), self.showProviderThinking {
                            self.partialGroupThinking += tagged
                        }
                    }
                )
                try Task.checkCancellation()
                completed = true
            } catch {
                if Task.isCancelled {
                    cancelled = true
                } else {
                    failureText = isCloud ? error.localizedDescription : ChatErrorText.friendlyLocal(error.localizedDescription)
                    self.error = failureText
                }
            }

            guard groupGenerationAttempt == attempt, identitySession == session else { break }
            partialGroupReply += output.filter.finish()
            if let tagged = output.takeTaggedThinking(), showProviderThinking {
                partialGroupThinking += tagged
            }
            if let localModel, let recordedUsage {
                _ = recordLocalTokenUsage(recordedUsage, model: localModel, conversationID: nil, updateLastTurn: true)
            }

            let trimmedReply = partialGroupReply.trimmingCharacters(in: .whitespacesAndNewlines)
            let savedThinking = partialGroupThinking.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmedReply.isEmpty {
                var msg = GroupChatMessage(
                    senderKind: .persona,
                    personaID: speaker.id,
                    speakerName: speaker.name,
                    text: trimmedReply,
                    createdAt: Date()
                )
                if showProviderThinking, !savedThinking.isEmpty {
                    msg.thinking = savedThinking
                    msg.thinkingProvider = provider ?? .apiReasoning
                }
                if !completed || cancelled || failureText != nil {
                    msg.isComplete = false
                }
                appendGroupMessage(msg, to: id)
            } else if let failureText {
                appendGroupMessage(
                    GroupChatMessage(
                        senderKind: .persona,
                        personaID: speaker.id,
                        speakerName: speaker.name,
                        text: failureText,
                        createdAt: Date(),
                        isError: true
                    ),
                    to: id
                )
            }
            if !completed || cancelled || failureText != nil {
                break
            }
        }
    }

    private func appendGroupMessage(_ message: GroupChatMessage, to id: GroupConversation.ID) {
        guard let idx = groupConversationIndex(for: id),
              var list = data.groupConversations else { return }
        list[idx].messages.append(message)
        list[idx].updatedAt = Date()
        var next = data
        next.groupConversations = list
        _ = persist(next, reportError: false)
    }

    // MARK: - TA 的手机（IOS-QA-29～31：短信 / 二手 / 备忘录）

    var virtualPhoneSettings: VirtualPhoneSettings {
        library.virtualPhoneSettings ?? VirtualPhoneSettings()
    }

    @discardableResult
    func setVirtualPhoneSettings(_ settings: VirtualPhoneSettings) -> Bool {
        var next = library
        next.virtualPhoneSettings = settings
        return persistLibrary(next)
    }

    var autoRoleLikeSettings: AutoRoleLikeSettings {
        library.autoRoleLikeSettings ?? AutoRoleLikeSettings()
    }

    @discardableResult
    func setAutoRoleLikeSettings(_ settings: AutoRoleLikeSettings) -> Bool {
        var next = library
        var clamped = settings
        clamped.maxLikesPerPost = AutoRoleLikePolicy.clampedMaxLikes(settings.maxLikesPerPost)
        next.autoRoleLikeSettings = clamped
        return persistLibrary(next)
    }

    func virtualPhoneBox(for personaID: Persona.ID, identityID: Identity.ID) -> VirtualPhoneBox {
        guard activeIdentityID == identityID else {
            return VirtualPhoneBox(identityID: identityID, personaID: personaID)
        }
        return (data.virtualPhones ?? []).first {
            $0.identityID == identityID && $0.personaID == personaID
        } ?? VirtualPhoneBox(identityID: identityID, personaID: personaID)
    }

    private func updateVirtualPhoneBox(
        for personaID: Persona.ID,
        identityID: Identity.ID,
        transform: (inout VirtualPhoneBox) -> Void
    ) -> Bool {
        guard activeIdentityID == identityID else { return false }
        var next = data
        var boxes = next.virtualPhones ?? []
        if let idx = boxes.firstIndex(where: { $0.identityID == identityID && $0.personaID == personaID }) {
            transform(&boxes[idx])
        } else {
            var created = VirtualPhoneBox(identityID: identityID, personaID: personaID)
            transform(&created)
            boxes.append(created)
        }
        next.virtualPhones = boxes
        return persist(next)
    }

    func virtualPhoneSmsEligibility(for personaID: Persona.ID) -> VirtualPhoneSmsEligibility {
        let persona = visiblePersonas.first { $0.id == personaID }
        let matchedWorld = persona.flatMap { world(for: $0) }
        return VirtualPhonePolicy.smsEligibility(
            for: personaID,
            world: matchedWorld,
            personas: visiblePersonas
        )
    }

    func generateVirtualSms(
        owner: Persona,
        partner: Persona,
        world: StoryWorld,
        identity: Identity
    ) async throws {
        guard activeIdentityID == identity.id else { throw CancellationError() }
        guard generatingGroupFor == nil else {
            throw GenerationError(message: "群聊正在生成，请稍后再试。")
        }
        let eligibility = virtualPhoneSmsEligibility(for: owner.id)
        guard case .ready(let validWorld, let partners) = eligibility,
              validWorld.id == world.id,
              partners.contains(where: { $0.id == partner.id }) else {
            throw GenerationError(message: "请先在世界观中建立该角色与其它角色的关系后再生成短信。")
        }
        let isCloud: Bool
        if case .cloud = replyTarget(for: owner) { isCloud = true } else { isCloud = false }
        let matchingMemories = MemoryScope.matching(
            isCloud ? memories.filter { $0.localOnly != true } : memories,
            identityID: identity.id,
            personaID: owner.id,
            worldID: validWorld.id
        )
        let prompt = VirtualPhonePolicy.smsPrompt(
            owner: owner,
            partner: partner,
            world: validWorld,
            worldPersonas: visiblePersonas,
            memories: matchingMemories
        )
        let raw = try await generateStandalone(
            persona: owner, instruction: prompt, identity: identity,
            maximumTokens: 320, useRoleModel: true
        )
        let parsed = VirtualPhonePolicy.parseSmsExchange(raw, owner: owner, partner: partner)
        guard !parsed.isEmpty else {
            throw GenerationError(message: "模型没有生成可解析的虚构短信内容。")
        }
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            if let idx = box.smsThreads.firstIndex(where: { $0.partnerPersonaID == partner.id && $0.worldID == validWorld.id }) {
                box.smsThreads[idx].messages.append(contentsOf: parsed)
                box.smsThreads[idx].updatedAt = Date()
            } else {
                let thread = VirtualSmsThread(
                    partnerPersonaID: partner.id,
                    partnerName: partner.name,
                    worldID: validWorld.id,
                    messages: parsed,
                    updatedAt: Date()
                )
                box.smsThreads.insert(thread, at: 0)
            }
            box.lastSmsGeneratedAt = Date()
        }) else {
            throw GenerationError(message: "无法保存虚构短信。")
        }
    }

    @discardableResult
    func addManualVirtualSms(
        text: String,
        isIncoming: Bool,
        owner: Persona,
        partner: Persona,
        identityID: Identity.ID
    ) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              case .ready(let validWorld, _) = virtualPhoneSmsEligibility(for: owner.id) else { return false }
        let msg = VirtualSmsMessage(
            senderPersonaID: isIncoming ? partner.id : owner.id,
            senderName: isIncoming ? partner.name : owner.name,
            text: String(trimmed.prefix(200)),
            isIncoming: isIncoming,
            isManual: true
        )
        return updateVirtualPhoneBox(for: owner.id, identityID: identityID) { box in
            if let idx = box.smsThreads.firstIndex(where: { $0.partnerPersonaID == partner.id && $0.worldID == validWorld.id }) {
                box.smsThreads[idx].messages.append(msg)
                box.smsThreads[idx].updatedAt = Date()
            } else {
                box.smsThreads.insert(
                    VirtualSmsThread(
                        partnerPersonaID: partner.id,
                        partnerName: partner.name,
                        worldID: validWorld.id,
                        messages: [msg],
                        updatedAt: Date()
                    ),
                    at: 0
                )
            }
        }
    }

    @discardableResult
    func deleteVirtualSmsMessage(
        _ messageID: VirtualSmsMessage.ID,
        threadID: VirtualSmsThread.ID,
        for personaID: Persona.ID,
        identityID: Identity.ID
    ) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            guard let tIdx = box.smsThreads.firstIndex(where: { $0.id == threadID }) else { return }
            box.smsThreads[tIdx].messages.removeAll { $0.id == messageID }
            if box.smsThreads[tIdx].messages.isEmpty {
                box.smsThreads.remove(at: tIdx)
            }
        }
    }

    @discardableResult
    func writeSmsToMemory(
        _ message: VirtualSmsMessage,
        threadID: VirtualSmsThread.ID,
        for personaID: Persona.ID,
        identityID: Identity.ID,
        worldID: StoryWorld.ID
    ) -> Bool {
        guard activeIdentityID == identityID else { return false }
        let text = "【TA的手机短信】\(message.senderName)：\(message.text)"
        let entry = MemoryEntry(
            identityID: identityID,
            personaID: personaID,
            worldID: worldID,
            text: text,
            source: .manual,
            title: "虚拟短信"
        )
        let saved = saveMemory(entry, identityID: identityID, editing: false)
        if saved {
            _ = updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
                if let tIdx = box.smsThreads.firstIndex(where: { $0.id == threadID }),
                   let mIdx = box.smsThreads[tIdx].messages.firstIndex(where: { $0.id == message.id }) {
                    box.smsThreads[tIdx].messages[mIdx].writtenToMemory = true
                }
            }
        }
        return saved
    }

    func hasVirtualListingContext(for personaID: Persona.ID, identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID else { return false }
        let owner = visiblePersonas.first { $0.id == personaID }
        let roleConvs = visibleConversations.filter { $0.personaID == personaID }
        let matchedWorld = owner.flatMap { world(for: $0) }
        let roleMemories = MemoryScope.matching(memories, identityID: identityID, personaID: personaID, worldID: matchedWorld?.id)
        return VirtualPhonePolicy.hasListingContext(conversations: roleConvs, memories: roleMemories, world: matchedWorld)
    }

    func generateVirtualListings(owner: Persona, identity: Identity) async throws {
        guard activeIdentityID == identity.id else { throw CancellationError() }
        guard generatingGroupFor == nil else {
            throw GenerationError(message: "群聊正在生成，请稍后再试。")
        }
        guard hasVirtualListingContext(for: owner.id, identityID: identity.id) else {
            throw GenerationError(message: "暂无足够对话或经历语境，先和 TA 聊几句后再生成吧。")
        }
        let isCloud: Bool
        if case .cloud = replyTarget(for: owner) { isCloud = true } else { isCloud = false }
        let matchedWorld = world(for: owner)
        let recentMessages = visibleConversations
            .filter { $0.personaID == owner.id }
            .sorted { $0.updatedAt > $1.updatedAt }
            .first?.messages ?? []
        let filteredMessages = ChatHistory.forRequest(recentMessages, cloud: isCloud)
        let matchingMemories = MemoryScope.matching(
            isCloud ? memories.filter { $0.localOnly != true } : memories,
            identityID: identity.id,
            personaID: owner.id,
            worldID: matchedWorld?.id
        )
        let prompt = VirtualPhonePolicy.listingsPrompt(
            owner: owner,
            world: matchedWorld,
            recentMessages: filteredMessages,
            memories: matchingMemories
        )
        let raw = try await generateStandalone(
            persona: owner, instruction: prompt, identity: identity,
            maximumTokens: 320, useRoleModel: true
        )
        let items = VirtualPhonePolicy.parseListings(raw)
        guard !items.isEmpty else {
            throw GenerationError(message: "模型没有生成可解析的虚构闲置物品。")
        }
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            box.listings.insert(contentsOf: items, at: 0)
        }) else {
            throw GenerationError(message: "无法保存二手物品记录。")
        }
    }

    @discardableResult
    func addVirtualListing(_ item: VirtualListing, for personaID: Persona.ID, identityID: Identity.ID) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.listings.insert(item, at: 0)
        }
    }

    @discardableResult
    func deleteVirtualListing(_ id: VirtualListing.ID, for personaID: Persona.ID, identityID: Identity.ID) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.listings.removeAll { $0.id == id }
        }
    }

    func generateVirtualMemo(owner: Persona, identity: Identity) async throws {
        guard activeIdentityID == identity.id else { throw CancellationError() }
        guard generatingGroupFor == nil else {
            throw GenerationError(message: "群聊正在生成，请稍后再试。")
        }
        let isCloud: Bool
        if case .cloud = replyTarget(for: owner) { isCloud = true } else { isCloud = false }
        let matchedWorld = world(for: owner)
        let recentMessages = visibleConversations
            .filter { $0.personaID == owner.id }
            .sorted { $0.updatedAt > $1.updatedAt }
            .first?.messages ?? []
        let filteredMessages = ChatHistory.forRequest(recentMessages, cloud: isCloud)
        let matchingMemories = MemoryScope.matching(
            isCloud ? memories.filter { $0.localOnly != true } : memories,
            identityID: identity.id,
            personaID: owner.id,
            worldID: matchedWorld?.id
        )
        let prompt = VirtualPhonePolicy.memoPrompt(
            owner: owner,
            world: matchedWorld,
            recentMessages: filteredMessages,
            memories: matchingMemories
        )
        let raw = try await generateStandalone(
            persona: owner, instruction: prompt, identity: identity,
            maximumTokens: 320, useRoleModel: true
        )
        guard let memo = VirtualPhonePolicy.parseMemo(raw) else {
            throw GenerationError(message: "模型没有生成可解析的备忘录内容。")
        }
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            box.memos.insert(memo, at: 0)
        }) else {
            throw GenerationError(message: "无法保存备忘录。")
        }
    }

    @discardableResult
    func saveVirtualMemo(_ memo: VirtualMemo, for personaID: Persona.ID, identityID: Identity.ID) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            if let idx = box.memos.firstIndex(where: { $0.id == memo.id }) {
                box.memos[idx] = memo
            } else {
                box.memos.insert(memo, at: 0)
            }
        }
    }

    @discardableResult
    func deleteVirtualMemo(_ id: VirtualMemo.ID, for personaID: Persona.ID, identityID: Identity.ID) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.memos.removeAll { $0.id == id }
        }
    }


    // MARK: - 虚拟角色手机：日记、剧情心率与小智能体

    /// Share identity-, world- and cloud-privacy-scoped context with each virtual app.
    private func virtualPhoneGenerationContext(owner: Persona, identity: Identity)
        -> (world: StoryWorld?, messages: [ChatMessage], memories: [MemoryEntry], relatedPeople: [Persona]) {
        let world = world(for: owner)
        let cloud: Bool
        if case .cloud = replyTarget(for: owner) { cloud = true } else { cloud = false }
        let chat = visibleConversations.filter { $0.personaID == owner.id }
            .max(by: { $0.updatedAt < $1.updatedAt })?.messages ?? []
        let messages = ChatHistory.forRequest(chat, cloud: cloud)
        let scoped = MemoryScope.matching(
            cloud ? memories.filter { $0.localOnly != true } : memories,
            identityID: identity.id, personaID: owner.id, worldID: world?.id
        )
        let relations = world.map { StoryWorldPolicy.visibleRelationships(in: $0, for: owner.id) } ?? []
        let relatedIDs = Set(relations.flatMap { [$0.sourcePersonaID, $0.targetPersonaID] })
        let relatedPeople = visiblePersonas.filter { relatedIDs.contains($0.id) && $0.id != owner.id }
        return (world, messages, scoped, relatedPeople)
    }

    func generateVirtualDiary(owner: Persona, identity: Identity) async throws {
        guard activeIdentityID == identity.id, visiblePersonas.contains(where: { $0.id == owner.id }) else {
            throw CancellationError()
        }
        let context = virtualPhoneGenerationContext(owner: owner, identity: identity)
        let prompt = VirtualPhonePolicy.diaryPrompt(owner: owner, world: context.world,
                      recentMessages: context.messages, memories: context.memories)
        let raw = try await generateStandalone(persona: owner, instruction: prompt, identity: identity,
                                                maximumTokens: 520, useRoleModel: true)
        guard let entry = VirtualPhonePolicy.parseDiary(raw) else {
            throw GenerationError(message: "模型没有返回符合格式的日记。")
        }
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            box.diary = [entry] + (box.diary ?? [])
        }) else { throw GenerationError(message: "日记保存失败。") }
    }

    @discardableResult
    func saveVirtualDiary(_ entry: VirtualDiaryEntry, for personaID: Persona.ID,
                          identityID: Identity.ID) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            var entries = box.diary ?? []
            if let index = entries.firstIndex(where: { $0.id == entry.id }) { entries[index] = entry }
            else { entries.insert(entry, at: 0) }
            box.diary = entries
        }
    }

    @discardableResult
    func deleteVirtualDiary(_ id: VirtualDiaryEntry.ID, for personaID: Persona.ID,
                            identityID: Identity.ID) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.diary?.removeAll { $0.id == id }
        }
    }

    func generateVirtualHeartSample(owner: Persona, identity: Identity) async throws {
        guard activeIdentityID == identity.id, visiblePersonas.contains(where: { $0.id == owner.id }) else {
            throw CancellationError()
        }
        let context = virtualPhoneGenerationContext(owner: owner, identity: identity)
        let prompt = VirtualPhonePolicy.heartPrompt(owner: owner, world: context.world,
                                                     recentMessages: context.messages)
        let raw = try await generateStandalone(persona: owner, instruction: prompt, identity: identity,
                                                maximumTokens: 180, useRoleModel: true)
        guard let sample = VirtualPhonePolicy.parseHeartSample(raw) else {
            throw GenerationError(message: "模型没有返回有效的虚拟心率记录。")
        }
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            box.heartSamples = Array(([sample] + (box.heartSamples ?? [])).prefix(60))
        }) else { throw GenerationError(message: "虚拟心率记录保存失败。") }
    }

    func runVirtualAgent(_ tool: VirtualAgentTool, owner: Persona, identity: Identity) async throws {
        guard activeIdentityID == identity.id, visiblePersonas.contains(where: { $0.id == owner.id }) else {
            throw CancellationError()
        }
        let context = virtualPhoneGenerationContext(owner: owner, identity: identity)
        let prompt = VirtualPhonePolicy.agentPrompt(
            owner: owner, tool: tool, world: context.world,
            recentMessages: context.messages, memories: context.memories,
            relatedPeople: context.relatedPeople
        )
        let raw = try await generateStandalone(persona: owner, instruction: prompt, identity: identity,
                                                maximumTokens: 420, useRoleModel: true)
        let result = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !result.isEmpty else { throw GenerationError(message: "智能体没有返回内容。") }
        let record = VirtualAgentRecord(tool: tool, text: String(result.prefix(1200)))
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            box.agentRecords = Array(([record] + (box.agentRecords ?? [])).prefix(90))
        }) else { throw GenerationError(message: "智能体记录保存失败。") }
    }

    @discardableResult
    func deleteVirtualAgentRecord(_ id: VirtualAgentRecord.ID, for personaID: Persona.ID,
                                  identityID: Identity.ID) -> Bool {
        updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.agentRecords?.removeAll { $0.id == id }
        }
    }

    // MARK: - TA 的手机：独立 AI 问答和心愿清单

    func askVirtualPhoneAI(_ text: String, owner: Persona, identity: Identity) async throws {
        guard activeIdentityID == identity.id,
              visiblePersonas.contains(where: { $0.id == owner.id }) else { throw CancellationError() }
        let question = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !question.isEmpty, question.count <= 800 else {
            throw GenerationError(message: "请输入不超过 800 字的问题。")
        }
        guard generatingGroupFor == nil else {
            throw GenerationError(message: "群聊正在生成，请稍后再试。")
        }
        let context = virtualPhoneGenerationContext(owner: owner, identity: identity)
        let previous = virtualPhoneBox(for: owner.id, identityID: identity.id).aiExchanges ?? []
        let prompt = VirtualPhonePolicy.phoneAIPrompt(
            owner: owner, world: context.world, memories: context.memories,
            history: previous, question: question
        )
        let raw = try await generateStandalone(persona: owner, instruction: prompt,
                                                identity: identity, maximumTokens: 440, useRoleModel: true)
        guard activeIdentityID == identity.id,
              visiblePersonas.contains(where: { $0.id == owner.id }) else { throw CancellationError() }
        let answer = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !answer.isEmpty else { throw GenerationError(message: "手机 AI 没有返回回答。") }
        let exchange = VirtualPhoneAIExchange(question: question, answer: answer)
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            box.aiExchanges = Array(((box.aiExchanges ?? []) + [exchange]).suffix(60))
        }) else { throw GenerationError(message: "手机 AI 对话保存失败。") }
    }

    @discardableResult
    func deleteVirtualPhoneAIExchange(_ id: VirtualPhoneAIExchange.ID, for personaID: Persona.ID,
                                      identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID,
              visiblePersonas.contains(where: { $0.id == personaID }) else { return false }
        let existing = virtualPhoneBox(for: personaID, identityID: identityID).aiExchanges ?? []
        guard existing.contains(where: { $0.id == id }) else { return false }
        return updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.aiExchanges?.removeAll { $0.id == id }
        }
    }

    @discardableResult
    func addVirtualWish(title: String, note: String, for personaID: Persona.ID,
                        identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID,
              visiblePersonas.contains(where: { $0.id == personaID }) else { return false }
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.count <= 80 else { return false }
        let description = String(note.trimmingCharacters(in: .whitespacesAndNewlines).prefix(300))
        let existing = virtualPhoneBox(for: personaID, identityID: identityID).wishes ?? []
        guard !existing.contains(where: { $0.title.localizedCaseInsensitiveCompare(name) == .orderedSame }) else {
            return false
        }
        return updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.wishes = [VirtualWishItem(title: name, note: description)] + (box.wishes ?? [])
        }
    }

    @discardableResult
    func setVirtualWishFulfilled(_ id: VirtualWishItem.ID, fulfilled: Bool,
                                 for personaID: Persona.ID, identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID,
              visiblePersonas.contains(where: { $0.id == personaID }) else { return false }
        let existing = virtualPhoneBox(for: personaID, identityID: identityID).wishes ?? []
        guard existing.contains(where: { $0.id == id }) else { return false }
        return updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            guard let index = box.wishes?.firstIndex(where: { $0.id == id }) else { return }
            box.wishes?[index].isFulfilled = fulfilled
            box.wishes?[index].fulfilledAt = fulfilled ? Date() : nil
        }
    }

    @discardableResult
    func deleteVirtualWish(_ id: VirtualWishItem.ID, for personaID: Persona.ID,
                           identityID: Identity.ID) -> Bool {
        guard activeIdentityID == identityID,
              visiblePersonas.contains(where: { $0.id == personaID }) else { return false }
        let existing = virtualPhoneBox(for: personaID, identityID: identityID).wishes ?? []
        guard existing.contains(where: { $0.id == id }) else { return false }
        return updateVirtualPhoneBox(for: personaID, identityID: identityID) { box in
            box.wishes?.removeAll { $0.id == id }
        }
    }

    func generateVirtualWish(owner: Persona, identity: Identity) async throws {
        guard activeIdentityID == identity.id,
              visiblePersonas.contains(where: { $0.id == owner.id }) else { throw CancellationError() }
        guard generatingGroupFor == nil else {
            throw GenerationError(message: "群聊正在生成，请稍后再试。")
        }
        let context = virtualPhoneGenerationContext(owner: owner, identity: identity)
        let existing = virtualPhoneBox(for: owner.id, identityID: identity.id).wishes ?? []
        let prompt = VirtualPhonePolicy.wishPrompt(
            owner: owner, world: context.world, memories: context.memories,
            recentMessages: context.messages, existing: existing
        )
        let raw = try await generateStandalone(persona: owner, instruction: prompt,
                                                identity: identity, maximumTokens: 180, useRoleModel: true)
        guard activeIdentityID == identity.id,
              visiblePersonas.contains(where: { $0.id == owner.id }) else { throw CancellationError() }
        guard let wish = VirtualPhonePolicy.parseWish(raw) else {
            throw GenerationError(message: "模型没有生成有效的心愿清单条目。")
        }
        guard !existing.contains(where: {
            $0.title.localizedCaseInsensitiveCompare(wish.title) == .orderedSame
        }) else { throw GenerationError(message: "该心愿已经在清单中。") }
        guard updateVirtualPhoneBox(for: owner.id, identityID: identity.id, transform: { box in
            box.wishes = [wish] + (box.wishes ?? [])
        }) else { throw GenerationError(message: "心愿保存失败。") }
    }

    private func persist(_ next: ChatData, reportError: Bool = true) -> Bool {
        guard canWrite else {
            if reportError { error = "无法保存本机聊天资料。" }
            return false
        }
        if file == libraryFile { return persistLibrary(next, reportError: reportError) }
        do {
            try Self.write(next, to: file)
            data = next
            return true
        } catch {
            if reportError { self.error = "无法保存本机聊天资料。" }
            return false
        }
    }

    private func persistLibrary(_ next: ChatData, reportError: Bool = true) -> Bool {
        guard canWriteLibrary else {
            if reportError { error = "无法保存共享配置。" }
            return false
        }
        do {
            try Self.write(next, to: libraryFile)
            library = next
            if file == libraryFile { data = next }
            return true
        } catch {
            if reportError { self.error = "无法保存共享配置。" }
            return false
        }
    }

    private static func write(_ value: ChatData, to file: URL) throws {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        #if os(iOS)
        try JSONEncoder().encode(value).write(to: file, options: [.atomic, .completeFileProtectionUnlessOpen])
        #else
        try JSONEncoder().encode(value).write(to: file, options: .atomic)
        #endif
    }
}


/// The reminder is a fallback to open the app; notification delivery is not message transmission.
enum RoleMessageReminderCenter {
    static func schedule(_ message: ScheduledRoleMessage) async {
        let center = UNUserNotificationCenter.current()
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return }
        let content = UNMutableNotificationContent()
        content.title = "臻 AI 定时消息"
        content.body = "定时发送时间到了。打开臻 AI 可检查发送状态。"
        content.sound = .default
        let seconds = max(1, message.scheduledAt.timeIntervalSinceNow)
        let request = UNNotificationRequest(
            identifier: "genn-scheduled-\(message.id.uuidString)",
            content: content, trigger: UNTimeIntervalNotificationTrigger(timeInterval: seconds, repeats: false)
        )
        try? await center.add(request)
    }

    static func cancel(_ id: UUID) async {
        UNUserNotificationCenter.current().removePendingNotificationRequests(
            withIdentifiers: ["genn-scheduled-\(id.uuidString)"]
        )
    }
}
