import Observation
import AVFAudio
import SwiftUI
import WatchConnectivity

@main
struct LumaWatchApp: App {
    @State private var inbox = WatchInbox()

    var body: some Scene {
        WindowGroup {
            NavigationStack {
                Group {
                    if let snapshot = inbox.snapshot {
                        if !snapshot.enabled {
                            ContentUnavailableView("同步已关闭", systemImage: "applewatch.slash",
                                                   description: Text("在 iPhone 的 Genn AI 设置中开启。"))
                        } else if snapshot.conversations.isEmpty {
                            ContentUnavailableView("暂无会话", systemImage: "bubble.left")
                        } else {
                            List {
                                Section {
                                    ForEach(snapshot.conversations) { conversation in
                                        NavigationLink(value: conversation) {
                                            WatchConversationRow(conversation: conversation)
                                        }
                                        .simultaneousGesture(TapGesture().onEnded { WatchHaptics.tap() })
                                        .accessibilityIdentifier("watch-conversation-\(conversation.id.uuidString)")
                                    }
                                } footer: {
                                    Text(inbox.statusText(for: snapshot))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .accessibilityIdentifier("watch-sync-status")
                                }
                            }
                            .navigationDestination(for: WatchConversation.self) { conversation in
                                WatchConversationDetail(conversation: conversation, inbox: inbox)
                            }
                        }
                    } else {
                        ContentUnavailableView {
                            Label("等待 iPhone 同步", systemImage: "iphone.and.arrow.right.inward")
                        } description: {
                            Text("打开 iPhone 上的 Genn AI 并开启会话同步。")
                        } actions: {
                            Button("立即同步") { inbox.refresh() }
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .scrollContentBackground(.hidden)
                .containerBackground(for: .navigation) { LumaBackdrop() }
                .navigationTitle("会话")
                .toolbar {
                    ToolbarItem(placement: .automatic) {
                        Button {
                            inbox.refresh()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                        }
                        .disabled(inbox.isRefreshing)
                        .accessibilityLabel("立即同步")
                    }
                }
            }
            .task { inbox.activate() }
        }
    }
}

/// Last good inbox, so the Watch still shows history when the iPhone is away or asleep.
private enum WatchInboxCache {
    private static let snapshotKey = "luma.watch-inbox-cache.v1"
    private static let stampKey = "luma.watch-inbox-cache-at.v1"

    static func load() -> (snapshot: WatchInboxSnapshot, at: Date)? {
        let defaults = UserDefaults.standard
        guard let data = defaults.data(forKey: snapshotKey),
              let snapshot = try? JSONDecoder().decode(WatchInboxSnapshot.self, from: data) else { return nil }
        let at = defaults.object(forKey: stampKey) as? Date ?? Date()
        return (snapshot, at)
    }

    static func save(_ snapshot: WatchInboxSnapshot, at date: Date = Date()) {
        let defaults = UserDefaults.standard
        guard let data = try? JSONEncoder().encode(snapshot) else { return }
        defaults.set(data, forKey: snapshotKey)
        defaults.set(date, forKey: stampKey)
    }
}

/// 细腻震动反馈层：
/// - 轻点/导航/开关 → `.click`（最轻，确认手指落点）
/// - 操作成功 → `.success`（轻快双击）
/// - 操作失败/被拒 → `.failure`（短促否定）
/// - 新消息送达 → `.notification`（中等单击）
/// -  destructive 删除 → `.warning`（略重提醒）
/// 刻意不使用 `.start` / `.stop` / `.retry` 等强震，避免日常交互被震感淹没。
/// 系统「触觉反馈」强度设置仍然生效；应用内再提供总开关。
enum WatchHaptics {
    static let enabledKey = "genn.watch.hapticsEnabled"

    static var isEnabled: Bool {
        UserDefaults.standard.object(forKey: enabledKey) as? Bool ?? true
    }

    private static func play(_ type: WKHapticType) {
        guard isEnabled else { return }
        WKInterfaceDevice.current().play(type)
    }

    static func tap() { play(.click) }
    static func success() { play(.success) }
    static func failure() { play(.failure) }
    static func incoming() { play(.notification) }
    static func destructive() { play(.failure) }
}

@MainActor @Observable
private final class WatchInbox: NSObject, WCSessionDelegate {
    private(set) var snapshot: WatchInboxSnapshot?
    private(set) var lastSyncedAt: Date?
    private(set) var isActivated = false
    private(set) var isSending = false
    private(set) var isProvisioning = false
    private(set) var independentCloudAllowed = false
    private(set) var profileRevision = 0
    var sendNotice: String?
    private let speech = AVSpeechSynthesizer()
    @ObservationIgnored private var queuedWhileOffline: Set<UUID> = []
    private(set) var syncNotice: String?
    private(set) var isRefreshing = false
    private(set) var isShowingCache = false

    func hasStandaloneProfile(for id: UUID) -> Bool {
        _ = profileRevision
        return WatchStandaloneStorage.profile(for: id) != nil && WatchStandaloneStorage.key(for: id) != nil
    }

    func localTurns(for id: UUID) -> [WatchStandaloneTurn] {
        _ = profileRevision
        return WatchStandaloneStorage.mergedTurns(for: id)
    }

    func removeStandaloneProfile(for id: UUID) {
        WatchStandaloneStorage.remove(id)
        profileRevision += 1
        WatchHaptics.destructive()
        sendNotice = "已清除这个会话在手表上的云端配置与独立聊天记录。"
    }

    func speak(_ text: String) {
        let utterance = AVSpeechUtterance(string: String(text.prefix(1400)))
        utterance.rate = 0.48
        utterance.voice = AVSpeechSynthesisVoice(language: Locale.current.language.languageCode?.identifier == "zh"
            ? "zh-CN" : "en-US")
        speech.stopSpeaking(at: .immediate)
        speech.speak(utterance)
    }

    func provisionStandalone(for conversationID: UUID) {
        guard independentCloudAllowed else {
            WatchHaptics.failure()
            sendNotice = "请先在 iPhone 的臻 AI 设置中开启独立云端授权。"
            return
        }
        let session = WCSession.default
        guard session.activationState == .activated, session.isReachable, !isProvisioning else {
            WatchHaptics.failure()
            sendNotice = "需要先连接配对 iPhone 导入一次云端配置。"
            return
        }
        WatchHaptics.tap()
        isProvisioning = true
        sendNotice = nil
        session.sendMessage(
            ["action": "provision-standalone", "conversationID": conversationID.uuidString],
            replyHandler: { reply in
                let ok = reply["ok"] as? Bool ?? false
                let notice = reply["notice"] as? String ?? "iPhone 没有返回云端配置。"
                let endpoint = reply["endpoint"] as? String
                let model = reply["model"] as? String
                let prompt = reply["systemPrompt"] as? String
                let role = reply["roleName"] as? String
                let kind = reply["kind"] as? String
                let secret = reply["key"] as? String
                Task { @MainActor in
                    self.isProvisioning = false
                    guard self.independentCloudAllowed, ok, let endpoint, let model,
                          let prompt, let role, let secret else {
                        WatchHaptics.failure()
                        self.sendNotice = notice
                        return
                    }
                    var profile = WatchStandaloneProfile(
                        conversationID: conversationID, endpoint: endpoint,
                        model: model, systemPrompt: prompt, roleName: role
                    )
                    profile.protocolKind = kind
                    if WatchStandaloneStorage.save(profile, key: secret) {
                        self.profileRevision += 1
                        WatchHaptics.success()
                        self.sendNotice = "已配置手表独立云端 AI；离开 iPhone 后可以直接请求。"
                        self.syncConversation(conversationID)
                    } else {
                        WatchHaptics.failure()
                        self.sendNotice = "手表钥匙串保存失败，无法启用独立模式。"
                    }
                }
            },
            errorHandler: { _ in
                Task { @MainActor in
                    self.isProvisioning = false
                    WatchHaptics.failure()
                    self.sendNotice = "配对 iPhone 连接失败，无法导入云端配置。"
                }
            }
        )
    }


    func send(_ text: String, to conversationID: UUID,
              standalone: Bool = false, speakReply: Bool = false) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= 2000 else {
            WatchHaptics.failure()
            sendNotice = "请输入 1～2000 字。"
            return
        }
        guard !isSending else { return }
        if standalone {
            sendIndependent(trimmed, to: conversationID, speakReply: speakReply)
            return
        }
        let session = WCSession.default
        guard session.activationState == .activated, session.isReachable else {
            WatchHaptics.failure()
            sendNotice = "暂时无法连接配对 iPhone，请在附近打开 iPhone 上的臻 AI。"
            return
        }
        guard !isSending else { return }
        WatchHaptics.tap()
        isSending = true
        sendNotice = nil
        session.sendMessage(
            ["action": "send-text", "conversationID": conversationID.uuidString, "text": trimmed],
            replyHandler: { reply in
                let notice = reply["notice"] as? String ?? "iPhone 已响应。"
                let ok = reply["ok"] as? Bool ?? false
                Task { @MainActor in
                    self.isSending = false
                    if ok { WatchHaptics.success() } else { WatchHaptics.failure() }
                    self.sendNotice = notice
                }
            }, errorHandler: { _ in
                Task { @MainActor in
                    self.isSending = false
                    WatchHaptics.failure()
                    self.sendNotice = "发送失败，请确认 iPhone 可连接后重试。"
                }
            }
        )
    }

    private func sendIndependent(_ text: String, to conversationID: UUID, speakReply: Bool) {
        guard independentCloudAllowed,
              let profile = WatchStandaloneStorage.profile(for: conversationID),
              let key = WatchStandaloneStorage.key(for: conversationID) else {
            WatchHaptics.failure()
            sendNotice = "独立云端模式未配置，请先连接 iPhone 导入。"
            return
        }
        WatchHaptics.tap()
        isSending = true
        sendNotice = nil
        let history = WatchStandaloneStorage.mergedTurns(for: conversationID)
        Task {
            do {
                let reply = try await WatchStandaloneAI.reply(
                    to: text, profile: profile, key: key, history: history
                )
                guard independentCloudAllowed,
                      WatchStandaloneStorage.profile(for: conversationID) != nil else {
                    isSending = false
                    return
                }
                WatchStandaloneStorage.append([
                    WatchStandaloneTurn(role: "user", text: text),
                    WatchStandaloneTurn(role: "assistant", text: reply)
                ], for: conversationID)
                profileRevision += 1
                isSending = false
                WatchHaptics.incoming()
                sendNotice = "手表已生成回复，正在尝试同步至 iPhone。"
                syncConversation(conversationID)
                if speakReply { speak(reply) }
            } catch {
                isSending = false
                WatchHaptics.failure()
                sendNotice = error.localizedDescription
            }
        }
    }


    /// Upload Watch-origin turns with UUID acknowledgments, then pull fresh iPhone turns.
    /// When not reachable, queue a background handoff; retries are safe on reconnect.
    func syncConversation(_ id: UUID) {
        guard independentCloudAllowed, hasStandaloneProfile(for: id), WCSession.isSupported() else { return }
        let session = WCSession.default
        guard session.activationState == .activated else { return }
        let pending = WatchStandaloneStorage.pendingTurns(for: id)
        if !session.isReachable {
            guard !pending.isEmpty, !queuedWhileOffline.contains(id),
                  let data = try? JSONEncoder().encode(pending) else { return }
            queuedWhileOffline.insert(id)
            session.transferUserInfo(["action": "sync-independent",
                                      "conversationID": id.uuidString, "turns": data])
            syncNotice = "等待与 iPhone 重新连接，手表记录已保留。"
            return
        }
        queuedWhileOffline.remove(id)
        guard let data = try? JSONEncoder().encode(pending) else { return }
        session.sendMessage([
            "action": pending.isEmpty ? "pull-history" : "sync-independent",
            "conversationID": id.uuidString,
            "turns": data
        ], replyHandler: { response in
            let ok = response["ok"] as? Bool ?? false
            let ids = (response["ids"] as? [String] ?? []).compactMap(UUID.init(uuidString:))
            let history = response["history"] as? Data
            let notice = response["notice"] as? String
            Task { @MainActor in
                guard self.independentCloudAllowed else { return }
                if ok {
                    WatchStandaloneStorage.acknowledge(ids, for: id)
                    if let history, let remote = try? JSONDecoder().decode([WatchSyncedTurn].self, from: history) {
                        WatchStandaloneStorage.importPhoneHistory(remote, for: id)
                    }
                    self.profileRevision += 1
                    WatchHaptics.success()
                    self.syncNotice = notice ?? "已同步"
                } else {
                    WatchHaptics.failure()
                    self.syncNotice = notice ?? "稍后自动重试同步"
                }
            }
        }, errorHandler: { _ in
            Task { @MainActor in
                WatchHaptics.failure()
                self.syncNotice = "iPhone 暂时不可连接，独立记录保留在手表。"
            }
        })
    }

    func activate() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        session.delegate = self
        session.activate()
        reload()
    }

    func statusText(for snapshot: WatchInboxSnapshot) -> String {
        let unreadCount = snapshot.conversations.filter(\.unread).count
        let pinnedCount = snapshot.conversations.filter(\.pinned).count
        var parts = ["已同步 \(snapshot.conversations.count) 个会话"]
        if unreadCount > 0 { parts.append("\(unreadCount) 条未读") }
        if pinnedCount > 0 { parts.append("\(pinnedCount) 个置顶") }
        if let lastSyncedAt {
            parts.append(isShowingCache ? "缓存于 \(lastSyncedAt.formatted(date: .omitted, time: .shortened))" : "刚同步")
        } else if !isActivated {
            parts.append("离线缓存")
        }
        return parts.joined(separator: " · ")
    }

    /// Ask the phone for a fresh snapshot; falls back to the cached copy when unreachable.
    func refresh() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        if session.activationState != .activated {
            activate()
            return
        }
        WatchHaptics.tap()
        guard session.isReachable else {
            reload()
            WatchHaptics.failure()
            syncNotice = "iPhone 不在连接范围内，显示上次同步的记录。"
            return
        }
        isRefreshing = true
        syncNotice = nil
        session.sendMessage(["action": "request-snapshot"], replyHandler: { reply in
            let data = reply["snapshot"] as? Data
            let decoded = data.flatMap { try? JSONDecoder().decode(WatchInboxSnapshot.self, from: $0) }
            Task { @MainActor in
                self.isRefreshing = false
                guard let decoded else {
                    WatchHaptics.failure()
                    self.syncNotice = reply["notice"] as? String ?? "iPhone 没有返回会话数据。"
                    return
                }
                self.apply(decoded)
                WatchHaptics.success()
                self.syncNotice = decoded.enabled ? "已同步 \(decoded.conversations.count) 个会话。" : "iPhone 上的同步开关是关闭状态。"
            }
        }, errorHandler: { _ in
            Task { @MainActor in
                self.isRefreshing = false
                self.reload()
                WatchHaptics.failure()
                self.syncNotice = "iPhone 暂时不可连接，显示上次同步的记录。"
            }
        })
    }

    private func apply(_ snapshot: WatchInboxSnapshot, at date: Date = Date(), announce: Bool = false) {
        // 手机主动推送且内容确有变化时给一次中等震动；手动刷新/冷启动缓存不重复打扰。
        if announce, let previous = self.snapshot, previous != snapshot, snapshot.enabled {
            WatchHaptics.incoming()
        }
        self.snapshot = snapshot
        self.lastSyncedAt = date
        self.isShowingCache = false
        WatchInboxCache.save(snapshot, at: date)
    }

    private func reload() {
        let session = WCSession.default
        isActivated = session.activationState == .activated
        let context = session.receivedApplicationContext
        // Do not erase credentials on first launch before a consent context exists.
        if let allowed = context["genn.watch-cloud-consent.v1"] as? Bool {
            if !allowed {
                WatchStandaloneStorage.removeAll()
                profileRevision += 1
            }
            independentCloudAllowed = allowed
        }
        if let data = context[WatchInboxSnapshot.contextKey] as? Data,
           let decoded = try? JSONDecoder().decode(WatchInboxSnapshot.self, from: data) {
            apply(decoded, announce: true)
            return
        }
        // No fresh context yet (cold start, phone off, or watch just installed):
        // keep showing the last known history instead of an empty state.
        if snapshot == nil, let cached = WatchInboxCache.load() {
            snapshot = cached.snapshot
            lastSyncedAt = cached.at
            isShowingCache = true
        }
    }

    nonisolated func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState,
                             error: Error?) {
        Task { @MainActor in self.reload() }
    }

    nonisolated func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        Task { @MainActor in self.reload() }
    }

    nonisolated func sessionReachabilityDidChange(_ session: WCSession) {
        let isReachable = session.isReachable
        Task { @MainActor in
            guard self.independentCloudAllowed, isReachable else { return }
            self.queuedWhileOffline.removeAll()
            for profile in WatchStandaloneStorage.profiles() {
                self.syncConversation(profile.conversationID)
            }
        }
    }
}

private struct WatchConversationRow: View {
    let conversation: WatchConversation

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 5) {
                if conversation.unread {
                    Image(systemName: "circle.fill")
                        .font(.system(size: 7))
                        .foregroundStyle(.tint)
                        .accessibilityLabel("未读")
                }
                Text(conversation.title ?? conversation.roleName)
                    .font(conversation.unread ? .headline : .body)
                    .lineLimit(2)
                Spacer(minLength: 2)
                if conversation.pinned {
                    Image(systemName: "pin.fill")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .accessibilityLabel("置顶")
                }
            }
            HStack(spacing: 6) {
                if conversation.title != nil {
                    Text(conversation.roleName)
                        .foregroundStyle(.secondary)
                        .font(.footnote)
                        .lineLimit(1)
                }
                Spacer(minLength: 2)
                Text(conversation.updatedAt, style: .relative)
                    .foregroundStyle(.secondary)
                    .font(.caption2)
            }
            if let latest = conversation.previews.last {
                Text(latest.text)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(.vertical, 3)
    }
}

private struct WatchConversationDetail: View {
    let conversation: WatchConversation
    @Bindable var inbox: WatchInbox
    @State private var draft = ""
    @State private var standaloneMode = false
    @AppStorage("genn.watch.speakResponses") private var speakResponses = true
    @AppStorage(WatchHaptics.enabledKey) private var hapticsEnabled = true

    private var current: WatchConversation {
        inbox.snapshot?.conversations.first(where: { $0.id == conversation.id }) ?? conversation
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 6) {
                    Image(systemName: "person.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.tint)
                    Text(conversation.roleName)
                        .font(.headline)
                        .lineLimit(2)
                }

                VStack(alignment: .leading, spacing: 4) {
                    Text("会话主题")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    Text(conversation.title ?? "新对话（暂无公开标题）")
                        .font(.body)
                        .accessibilityIdentifier("watch-detail-title")
                }

                HStack(spacing: 6) {
                    Label(conversation.unread ? "未读" : "已读",
                          systemImage: conversation.unread ? "circle.fill" : "checkmark.circle")
                        .font(.caption2)
                        .foregroundStyle(conversation.unread ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
                    if conversation.pinned {
                        Label("已置顶", systemImage: "pin.fill")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                .accessibilityIdentifier("watch-detail-badges")

                VStack(alignment: .leading, spacing: 2) {
                    Text("最近更新")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    Text(conversation.updatedAt, format: .dateTime.month().day().hour().minute())
                        .font(.footnote)
                    Text(conversation.updatedAt, style: .relative)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }

                Divider()

                if current.previews.isEmpty {
                    Text("当前只显示会话信息。如需查看最近的文字消息，可在 iPhone 设置中开启消息预览同步。")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                } else {
                    Text("最近文字消息")
                        .font(.headline)
                    ForEach(current.previews.indices, id: \.self) { index in
                        let preview = current.previews[index]
                        VStack(alignment: .leading, spacing: 3) {
                            Text(preview.fromRole ? conversation.roleName : "我")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                            Text(preview.text)
                                .font(.body)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(8)
                        .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
                    }
                }
                if inbox.independentCloudAllowed {
                    VStack(alignment: .leading, spacing: 8) {
                        if inbox.hasStandaloneProfile(for: conversation.id) {
                            Toggle("手表独立云端", isOn: $standaloneMode)
                                .accessibilityIdentifier("watch-standalone-toggle")
                                .onChange(of: standaloneMode) { WatchHaptics.tap() }
                            Toggle("朗读 AI 回复", isOn: $speakResponses)
                                .accessibilityIdentifier("watch-speak-replies")
                                .onChange(of: speakResponses) { WatchHaptics.tap() }
                            Button(role: .destructive) {
                                inbox.removeStandaloneProfile(for: conversation.id)
                                standaloneMode = false
                            } label: {
                                Label("删除手表云端配置", systemImage: "trash")
                            }
                            .font(.caption)
                        } else {
                            Button {
                                inbox.provisionStandalone(for: conversation.id)
                            } label: {
                                Label(inbox.isProvisioning ? "正在导入配置…" : "从 iPhone 导入云端配置",
                                      systemImage: "icloud.and.arrow.down")
                            }
                            .disabled(inbox.isProvisioning)
                            .accessibilityIdentifier("watch-provision-cloud")
                        }
                        Button {
                            WatchHaptics.tap()
                            inbox.syncConversation(conversation.id)
                        } label: {
                            Label("同步两端文字记录", systemImage: "arrow.triangle.2.circlepath")
                        }
                        .disabled(!inbox.hasStandaloneProfile(for: conversation.id))
                        .accessibilityIdentifier("watch-sync-independent-history")
                        if let notice = inbox.syncNotice {
                            Text(notice).font(.caption2).foregroundStyle(.secondary)
                        }
                        Text("手表离线生成的回复会保留在本机，连接 iPhone 后按消息 ID 去重同步；仅同步文字，不含附件、语音或 API 密钥。")
                            .font(.caption2).foregroundStyle(.secondary)
                    }
                }

                if standaloneMode {
                    let turns = inbox.localTurns(for: conversation.id)
                    if !turns.isEmpty {
                        Text("手表独立对话").font(.headline)
                        ForEach(turns) { turn in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(turn.role == "user" ? "我" : conversation.roleName)
                                    .font(.caption2).foregroundStyle(.secondary)
                                Text(turn.text)
                                    .font(.body)
                                if turn.role == "assistant" {
                                    Button {
                                        WatchHaptics.tap()
                                        inbox.speak(turn.text)
                                    } label: {
                                        Label("朗读", systemImage: "speaker.wave.2")
                                            .font(.caption2)
                                    }
                                }
                            }
                            .padding(8)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    TextFieldLink(prompt: Text("向 AI 角色说一句话")) {
                        Label(inbox.isSending ? "正在等待回复" : "语音对话 · 说一句",
                              systemImage: "mic.fill")
                    } onSubmit: { recognized in
                        inbox.send(recognized, to: conversation.id,
                                   standalone: standaloneMode, speakReply: true)
                    }
                    .disabled(inbox.isSending || (standaloneMode && !inbox.hasStandaloneProfile(for: conversation.id)))
                    .accessibilityIdentifier("watch-voice-dictation-send")

                    TextField("输入或语音听写消息", text: $draft, axis: .vertical)
                        .lineLimit(1...4)
                        .accessibilityIdentifier("watch-message-draft")
                    Button {
                        let message = draft
                        draft = ""
                        inbox.send(message, to: conversation.id,
                                   standalone: standaloneMode, speakReply: speakResponses)
                    } label: {
                        Label(inbox.isSending ? "发送中" : "发送给角色", systemImage: "paperplane.fill")
                    }
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || inbox.isSending)
                    .accessibilityIdentifier("watch-send-message")
                    if let notice = inbox.sendNotice {
                        Text(notice).font(.caption2).foregroundStyle(.secondary)
                    }
                    Toggle("震动反馈", isOn: $hapticsEnabled)
                        .font(.caption)
                        .accessibilityIdentifier("watch-haptics-toggle")
                        .onChange(of: hapticsEnabled) { _, on in if on { WatchHaptics.tap() } }
                }
                Text(standaloneMode
                     ? "使用手表自身网络发送云端请求；语音输入使用 watchOS 系统听写，回复可自动朗读。"
                     : "普通模式由配对 iPhone 的模型处理；可使用手表系统听写输入文字。")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                Text(inbox.statusText(for: inbox.snapshot ?? .disabled))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 4)
        }
        .containerBackground(for: .navigation) { LumaBackdrop() }
        .navigationTitle(conversation.roleName)
        .onAppear {
            standaloneMode = inbox.hasStandaloneProfile(for: conversation.id)
            inbox.syncConversation(conversation.id)
        }
    }
}
