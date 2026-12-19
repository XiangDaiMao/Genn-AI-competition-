import SwiftUI
import UIKit
import QuartzCore

struct ChatScreen: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.locale) private var locale
    @Environment(\.dynamicTypeSize) private var dynamicType
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(AppLanguageStore.self) private var l10n
    @Environment(VoiceModelStore.self) private var voiceModels
    @Environment(ChatWallpaperStore.self) private var wallpaper
    let store: ChatStore
    let id: Conversation.ID
    let identity: Identity
    /// 由 `LumaTabs` 的 `navigationDestination` 传入，用于新建/切换会话。
    @Binding var path: [Conversation.ID]

    // P2-2 B7：草稿改为 `ChatStore` 内存态（切会话保留），不再用页面级 @State。
    @State private var attachments: [ImageAttachment] = []
    @State private var showingWhispers = false
    @State private var showingMessageSearch = false
    @State private var searchTargetMessageID: ChatMessage.ID?
    @State private var pendingSearchMessageID: ChatMessage.ID?
    @State private var showingScheduledMessages = false
    @State private var showingWallpaper = false
    @State private var showingContactCard = false
    @State private var callingAfterContactCard = false
    @State private var showingVoiceCall = false
    @State private var editingPersona: Persona?
    @State private var editingMessage: ChatMessage?
    /// 工具菜单「模型与设置」打开的 sheet 类型（角色绑定模型时走 `editingPersona`）。
    @State private var settingsSheet: ChatModelSettingsKind?
    @State private var showingLocationSheet = false
    @State private var showingThoughtLinkSheet = false
    @State private var showingSparkSheet = false
    @State private var showingRouteEvidence = false
    @State private var preparingModel = false
    @State private var modelPreparationError: String?
    @State private var preparationRetry = 0
    /// 「深度思考 · 已开启」只在开启后短暂提示，避免常驻遮挡消息。
    @State private var showsDeepThinkingBanner = false
    @State private var deepThinkingBannerTask: Task<Void, Never>?
    /// 敏感信息自动改走本地后的提示条，短暂显示后自动收起。
    @State private var privacyBannerTask: Task<Void, Never>?
    /// 正文流式输出的触感节流时间（约 9 次/秒，接近连续震动但不炸电池）。
    /// 用 CACurrentMediaTime 避免每个 token 都分配 Date 对象。
    @State private var lastStreamHapticAt: CFTimeInterval = 0

    private struct Preparation: Hashable {
        let model: LocalModel?
        let retry: Int
        let active: Bool
    }

    // P2-2 B6：贴底跟随状态。默认贴底，进入会话时 `defaultScrollAnchor(.bottom)` 已滚底。
    @State private var isAtBottom = true
    /// 底部锚点在全局坐标中的 maxY；`.infinity` 表示锚点当前不在布局中（离底部很远）。
    @State private var bottomAnchorMaxY: CGFloat = 0
    /// composer 顶边的全局 minY（即消息可视区底边）；`.infinity` 表示尚未测量。
    @State private var composerTopY: CGFloat = .infinity

    private let bottom: String = "conversation-bottom"
    /// 距可视底部 ~72pt 内视为贴底（对齐 Android `listState.canScrollForward` 的贴底判定）。
    private let bottomThreshold: CGFloat = 72

    init(store: ChatStore, id: Conversation.ID, identity: Identity,
         path: Binding<[Conversation.ID]>) {
        self.store = store
        self.id = id
        self.identity = identity
        self._path = path
    }

    var body: some View {
        if let conversation = store.visibleConversations.first(where: { $0.id == id }) {
            let persona = store.persona(for: conversation)
            let target = store.replyTarget(for: persona)
            let model = target.localModel
            let preparation = Preparation(model: model, retry: preparationRetry, active: scenePhase == .active)
            // 在 body 里显式读一次草稿：@Observable 只有被 body 读到才会触发刷新，
            // 这样欢迎页建议写入草稿后输入框立即更新。
            let _ = store.draft(for: id)
            let usesIMessageHeader = wallpaper.settings.avatarStyle != .wechat
            Group {
                if conversation.messages.isEmpty {
                    ChatWelcomeView { suggestion in
                        // 对齐 Android WelcomeContent.onSuggestion：只填入草稿，不发送。
                        store.setDraft(suggestion, for: id)
                    }
                } else {
                    messageList(conversation: conversation)
                }
            }
            // iMessage 大头像/极简模式下使用真正的悬浮 64pt 大头像 + 液态玻璃姓名胶囊顶栏；
            // 微信模式沿用原生简洁居中导航栏。
            .modifier(ChatContactPlacement {
                VStack(spacing: 6) {
                    if usesIMessageHeader {
                        iMessageFloatingHeader(persona: persona, target: target)
                    }
                    if store.deepThinking && showsDeepThinkingBanner {
                        deepThinkingBanner
                            .transition(.opacity.combined(with: .move(edge: .top)))
                    }
                    if let notice = store.privacyReroute, notice.conversationID == id {
                        privacyRerouteBanner(notice)
                            .transition(.opacity.combined(with: .move(edge: .top)))
                    }
                    if Edition.isCompetition,
                       store.edgeCloudSettings.enabled,
                       let evidence = store.latestRouteEvidence[id] {
                        Button {
                            showingRouteEvidence = true
                        } label: {
                            routeEvidenceBanner(evidence)
                        }
                        .buttonStyle(.plain)
                        .transition(.opacity.combined(with: .move(edge: .top)))
                    }
                    if store.generatingFor == id, let status = store.agentStatusText {
                        HStack(spacing: 6) {
                            ProgressView()
                                .controlSize(.mini)
                            Text(status)
                                .font(.caption2.weight(.medium))
                                .lineLimit(1)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .modifier(ChatControlSurface(interactive: false))
                        .accessibilityIdentifier("chat-agent-status-banner")
                    }
                    if Edition.thoughtLinkEnabled, let thought = store.thoughtLink(for: id) {
                        thoughtLinkBanner(thought)
                    }
                }
            })
            .modifier(ChatComposerPlacement {
                VStack(spacing: 0) {
                    if model != nil, let modelPreparationError, store.generatingFor != id {
                        HStack {
                            Text(modelPreparationError)
                                .font(.caption)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Button(l10n.t("重试")) { preparationRetry += 1 }
                        }
                        .padding(.horizontal)
                        .padding(.vertical, 6)
                        .background(.bar)
                    }
                    composer(target: target)
                }
            })
            .onPreferenceChange(ChatBottomAnchorMaxYKey.self) { maxY in
                bottomAnchorMaxY = maxY
                updateIsAtBottom()
            }
            .onPreferenceChange(ChatComposerTopKey.self) { topY in
                composerTopY = topY
                updateIsAtBottom()
            }
            .chatWallpaperBackground(wallpaper)
            .background {
                if usesIMessageHeader {
                    SwipeBackGestureEnabler()
                }
            }
            .modifier(SiriChatOnscreenContext(conversationID: id))
            .navigationTitle(persona.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar(usesIMessageHeader ? .hidden : .visible, for: .navigationBar)
            // D1：进入空会话时按需注入角色开场白（对齐 Android ChatViewModel.kt:205-219；
            // 每个会话只在内存里注入一次，重复进入 / 清空后再次进入都不会重复）。
            .task {
                store.enterConversation(id)
                attachments.append(contentsOf: store.takeSiriDraftImages(for: id))
                schedulePrivacyBannerDismissal()
            }
            .onChange(of: store.siriDraftImageRevision) { _, _ in
                attachments.append(contentsOf: store.takeSiriDraftImages(for: id))
            }
            .task(id: preparation) { await prepareModel(preparation) }
            .onChange(of: store.deepThinking, initial: true) { _, enabled in
                updateDeepThinkingBanner(enabled)
            }
            // 生成开始/结束/失败都给出触感，合上屏幕也能感知回复状态。
            .onChange(of: store.generatingFor) { oldValue, newValue in
                if oldValue != id, newValue == id {
                    LumaHaptics.impact(.medium)
                } else if oldValue == id, newValue == nil {
                    if store.error == nil {
                        LumaHaptics.impact(.soft)
                    } else {
                        LumaHaptics.error()
                    }
                }
            }
            .onChange(of: store.privacyReroute) { _, _ in
                schedulePrivacyBannerDismissal()
            }
            .onDisappear {
                deepThinkingBannerTask?.cancel()
                privacyBannerTask?.cancel()
            }
            .toolbar {
                if !usesIMessageHeader {
                    ToolbarItem(placement: .principal) {
                        contactName(persona)
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button(l10n.t("语音通话"), systemImage: "phone") {
                            showingVoiceCall = true
                        }
                        .tint(Color.primary)
                        .accessibilityIdentifier("chat-voice-call")
                        .accessibilityHint(l10n.t("开始语音通话"))
                    }
                    if #available(iOS 26.0, *) {
                        ToolbarSpacer(.fixed, placement: .topBarTrailing)
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        conversationOptions(persona: persona, target: target).tint(Color.primary)
                    }
                }
            }
            .sheet(isPresented: $showingWhispers) {
                WhispersScreen(store: store, persona: persona, identity: identity)
            }
            .sheet(isPresented: $showingMessageSearch, onDismiss: {
                // Scroll after SwiftUI finishes removing the search sheet,
                // otherwise the destination may be offscreen during dismissal.
                if let target = pendingSearchMessageID {
                    searchTargetMessageID = nil
                    searchTargetMessageID = target
                    pendingSearchMessageID = nil
                }
            }) {
                ChatMessageSearchSheet(messages: conversation.messages) { messageID in
                    pendingSearchMessageID = messageID
                    showingMessageSearch = false
                }
            }
            .sheet(isPresented: $showingScheduledMessages) {
                RoleScheduledMessagesSheet(store: store, persona: persona)
            }
            .sheet(isPresented: $showingWallpaper) {
                NavigationStack {
                    ChatWallpaperPicker(showsDoneButton: true)
                }
            }
            .sheet(isPresented: $showingRouteEvidence) {
                if let evidence = store.latestRouteEvidence[id] {
                    RouteEvidenceSheet(evidence: evidence)
                        .presentationDetents([.medium])
                }
            }
            .confirmationDialog(
                l10n.t("检测到敏感信息"),
                isPresented: Binding(
                    get: { store.pendingPrivacyApproval?.conversationID == id },
                    set: { if !$0 { store.cancelPendingPrivacyApproval() } }
                ),
                titleVisibility: .visible
            ) {
                Button(l10n.t("脱敏后本次上传")) {
                    store.approvePendingPrivacyUpload()
                }
                if store.pendingPrivacyApproval?.hasLocalFallback == true {
                    Button(l10n.t("改用本地模型")) {
                        store.useLocalForPendingPrivacy()
                    }
                }
                Button(l10n.t("取消"), role: .cancel) {
                    store.cancelPendingPrivacyApproval()
                }
            } message: {
                if let kinds = store.pendingPrivacyApproval?.kinds, !kinds.isEmpty {
                    Text(l10n.format("当前消息包含%@。选择「脱敏后本次上传」将先替换占位符，回复在本地还原。",
                                     kinds.map { l10n.t($0.title) }.joined(separator: l10n.resolved == .en ? ", " : "、")))
                } else {
                    Text(l10n.t("当前对话历史包含敏感信息。是否脱敏后本次上传？"))
                }
            }
            .sheet(isPresented: $showingContactCard, onDismiss: {
                if callingAfterContactCard {
                    callingAfterContactCard = false
                    showingVoiceCall = true
                }
            }) {
                ChatContactCard(
                    store: store,
                    persona: persona,
                    conversationID: id,
                    identity: identity,
                    onCall: {
                        callingAfterContactCard = true
                        showingContactCard = false
                    },
                    onNewConversation: {
                        guard let newID = store.createConversation(with: persona) else { return }
                        showingContactCard = false
                        path.append(newID)
                    },
                    onOpenHistory: { selected in
                        showingContactCard = false
                        if let selected { path = [selected] } else { path.removeAll() }
                    }
                )
            }
            .fullScreenCover(isPresented: $showingVoiceCall) {
                VoiceCallScreen(
                    store: store,
                    conversationID: id,
                    persona: persona,
                    autoStart: !VoiceTestSupport.hasAnyTestFlag
                )
                    .environment(voiceModels)
                    .environment(l10n)
            }
            .sheet(item: $editingPersona) { person in
                PersonaEditor(store: store, persona: person)
            }
            .sheet(item: $editingMessage) { message in
                ChatMessageEditSheet(originalText: message.text) { newText in
                    store.editOwnMessage(message.id, in: id, replacingWith: newText)
                }
            }
            .sheet(item: $settingsSheet) { kind in
                ChatModelSettingsSheet(store: store, kind: kind)
            }
            .sheet(isPresented: $showingLocationSheet) {
                LocationCardComposerSheet(
                    worldTitle: store.world(for: persona)?.title,
                    onSend: { name, note, associateWorld in
                        if store.sendLocationCard(
                            name: name,
                            note: note,
                            associateWorld: associateWorld,
                            in: id,
                            deepThinking: store.deepThinking
                        ) {
                            attachments = []
                            isAtBottom = true
                            showingLocationSheet = false
                        }
                    }
                )
            }
            .sheet(isPresented: $showingThoughtLinkSheet) {
                ThoughtLinkEditorSheet(
                    existing: store.thoughtLink(for: id),
                    defaultTurns: store.defaultThoughtLinkTurns,
                    onSave: { idea, turns in
                        if store.setThoughtLink(idea: idea, turns: turns, in: id) {
                            showingThoughtLinkSheet = false
                        }
                    },
                    onClear: {
                        if store.clearThoughtLink(in: id) {
                            showingThoughtLinkSheet = false
                        }
                    }
                )
            }
            .sheet(isPresented: $showingSparkSheet) {
                SparkComposerSheet(
                    sparkState: store.sparkState(for: id),
                    hasSparkedToday: store.hasSparkedToday(in: id),
                    previewStreak: store.previewNextSparkStreak(in: id),
                    defaultThoughtTurns: store.defaultThoughtLinkTurns,
                    onSend: { title, theme, emoji, thoughtPrompt, turns in
                        if store.sendSpark(
                            title: title,
                            theme: theme,
                            emoji: emoji,
                            thoughtPrompt: thoughtPrompt,
                            applyThoughtTurns: turns,
                            in: id,
                            deepThinking: store.deepThinking
                        ) {
                            attachments = []
                            isAtBottom = true
                            showingSparkSheet = false
                        }
                    }
                )
            }
        }
    }

    private var deepThinkingBanner: some View {
        Button {
            if store.generatingFor == nil {
                store.deepThinking = false
                LumaHaptics.selection()
            }
        } label: {
            HStack(spacing: 5) {
                Image(systemName: "brain")
                    .font(.caption2.weight(.semibold))
                Text(l10n.t("深度思考 · 已开启"))
                    .font(.caption2.weight(.medium))
            }
            .foregroundStyle(.primary)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .modifier(ChatControlSurface(interactive: true))
        }
        .buttonStyle(.plain)
        .disabled(store.generatingFor != nil)
        .accessibilityIdentifier("chat-deep-thinking-banner")
    }

    /// 开启深度思考时短暂显示 5 秒提示后淡出；关闭时立即收起。
    private func updateDeepThinkingBanner(_ enabled: Bool) {
        deepThinkingBannerTask?.cancel()
        guard enabled else {
            withAnimation(.easeInOut(duration: 0.2)) { showsDeepThinkingBanner = false }
            return
        }
        withAnimation(.easeOut(duration: 0.2)) { showsDeepThinkingBanner = true }
        deepThinkingBannerTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled else { return }
            withAnimation(.easeInOut(duration: 0.3)) { showsDeepThinkingBanner = false }
        }
    }

    /// 隐私提示条显示 7 秒后自动收起；切走再回来时重新计时，避免常驻。
    private func schedulePrivacyBannerDismissal() {
        privacyBannerTask?.cancel()
        guard let notice = store.privacyReroute, notice.conversationID == id else { return }
        privacyBannerTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(7))
            guard !Task.isCancelled else { return }
            withAnimation(.easeInOut(duration: 0.3)) { store.dismissPrivacyReroute() }
        }
    }

    /// 「敏感信息已自动改走本地」提示条：说明原因、不上云，可手动收起。
    private func privacyRerouteBanner(_ notice: ChatStore.PrivacyRerouteNotice) -> some View {
        let kinds = notice.kinds.map { l10n.t($0.title) }
            .joined(separator: l10n.resolved == .en ? ", " : "、")
        return HStack(spacing: 6) {
            Image(systemName: "lock.shield.fill")
                .font(.caption2.weight(.semibold))
            Text(kinds.isEmpty
                 ? l10n.t("已检测到敏感信息，本条已自动改用本地模型（未上传云端）")
                 : l10n.format("已检测到%@，本条已自动改用本地模型（未上传云端）", kinds))
                .font(.caption2.weight(.medium))
                .lineLimit(2)
                .multilineTextAlignment(.leading)
            Button {
                store.dismissPrivacyReroute()
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(l10n.t("关闭"))
        }
        .foregroundStyle(.primary)
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .modifier(ChatControlSurface(interactive: true))
        .accessibilityIdentifier("chat-privacy-local-banner")
    }

    private func routeEvidenceBanner(_ evidence: RouteEvidence) -> some View {
        let icon: String
        let tint: Color
        switch evidence.actual {
        case .local:
            icon = "cpu"
            tint = .green
        case .cloud:
            icon = "cloud"
            tint = .blue
        case .blocked:
            icon = "hand.raised.fill"
            tint = .orange
        }
        var parts: [String] = ["\(l10n.t("路由"))：\(l10n.t(evidence.actual.title))"]
        if let firstReason = evidence.plannedReasons.first {
            parts.append(l10n.t(firstReason.title))
        }
        if evidence.sensitiveRedacted > 0 {
            parts.append(l10n.format("已脱敏 %d 处", evidence.sensitiveRedacted))
        }
        if evidence.fallbackUsed {
            parts.append(l10n.t("已回退本地"))
        }
        return HStack(spacing: 6) {
            Image(systemName: icon)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(tint)
            Text(parts.joined(separator: " · "))
                .font(.caption2.weight(.medium))
                .lineLimit(1)
            Image(systemName: "chevron.right")
                .font(.system(size: 8, weight: .semibold))
                .foregroundStyle(.secondary)
        }
        .foregroundStyle(.primary)
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .modifier(ChatControlSurface(interactive: true))
        .accessibilityIdentifier("chat-route-evidence-banner")
    }

    /// 正文流式输出时的高频轻触：约 9 次/秒，视觉上接近持续震动。
    /// 思考链（`partialThinking`）不触发，只有正文增长才震。
    private func streamHapticTick(_ text: String) {
        guard scenePhase == .active,
              store.isGeneratingConversation(id),
              !text.isEmpty else { return }
        let now = CACurrentMediaTime()
        guard now - lastStreamHapticAt >= 0.11 else { return }
        lastStreamHapticAt = now
        LumaHaptics.streamTick()
    }

    private func thoughtLinkBanner(_ state: ThoughtLinkState) -> some View {
        HStack(spacing: 6) {
            Button {
                showingThoughtLinkSheet = true
            } label: {
                HStack(spacing: 5) {
                    Image(systemName: "brain.head.profile")
                        .font(.caption2.weight(.semibold))
                    Text(l10n.format("思维连接中 · 剩余 %d 轮", state.remainingTurns))
                        .font(.caption2.weight(.medium))
                        .lineLimit(1)
                }
                .foregroundStyle(.primary)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("thought-link-banner")

            Button {
                _ = store.clearThoughtLink(in: id)
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(l10n.t("退出连接"))
            .accessibilityIdentifier("thought-link-cancel")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .modifier(ChatControlSurface(interactive: true))
    }

    /// iOS 26/27 原生 iMessage 风格悬浮顶栏：
    /// 居中 64pt 圆形角色大头像 + 紧贴头像下沿的液态玻璃姓名胶囊，左右对称悬浮返回与通话/更多圆钮。
    private func iMessageFloatingHeader(persona: Persona, target: ChatStore.ReplyTarget) -> some View {
        ZStack(alignment: .top) {
            HStack(alignment: .top) {
                Button {
                    dismiss()
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: 44, height: 44)
                        .modifier(ChatControlSurface(interactive: true))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(l10n.t("返回"))

                Spacer(minLength: 12)

                HStack(spacing: 8) {
                    Button {
                        showingVoiceCall = true
                    } label: {
                        Image(systemName: "phone")
                            .font(.system(size: 17, weight: .medium))
                            .foregroundStyle(.primary)
                            .frame(width: 44, height: 44)
                            .modifier(ChatControlSurface(interactive: true))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(l10n.t("语音通话"))
                    .accessibilityIdentifier("chat-voice-call")
                    .accessibilityHint(l10n.t("开始语音通话"))

                    conversationOptions(persona: persona, target: target)
                        .labelStyle(.iconOnly)
                        .font(.system(size: 17, weight: .medium))
                        .foregroundStyle(.primary)
                        .frame(width: 44, height: 44)
                        .modifier(ChatControlSurface(interactive: true))
                }
            }
            .padding(.top, 4)

            // 居中 iMessage 标志性 64pt 大头像 + 重叠液态玻璃姓名胶囊
            Button {
                showingContactCard = true
            } label: {
                VStack(spacing: 0) {
                    PersonaAvatarView(
                        symbol: persona.avatarSymbol,
                        photo: persona.avatar,
                        size: 64,
                        name: persona.name
                    )
                    .shadow(color: .black.opacity(0.14), radius: 8, y: 3)
                    .accessibilityHidden(true)

                    HStack(spacing: 3) {
                        Text(persona.name)
                            .font(.system(size: 13, weight: .semibold))
                            .lineLimit(1)
                        Image(systemName: "chevron.right")
                            .font(.system(size: 8.5, weight: .bold))
                            .foregroundStyle(.secondary)
                    }
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 5)
                    .modifier(ChatControlSurface(interactive: true))
                    .padding(.top, -10)
                }
                .frame(maxWidth: 200)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(persona.name)
            .accessibilityHint(l10n.t("角色资料"))
            .accessibilityIdentifier("chat-persona-settings")
        }
        .padding(.horizontal, 16)
        .padding(.top, 2)
        .padding(.bottom, 6)
        .background(alignment: .top) {
            LinearGradient(
                colors: [
                    Color(uiColor: .systemBackground).opacity(wallpaper.settings.effectiveStyle == .classic ? 0.92 : 0.34),
                    Color(uiColor: .systemBackground).opacity(0)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea(edges: .top)
            .allowsHitTesting(false)
        }
    }

    private func contactName(_ persona: Persona) -> some View {
        let isWeChat = wallpaper.settings.avatarStyle == .wechat
        return Button {
            showingContactCard = true
        } label: {
            Group {
                if isWeChat {
                    HStack(spacing: 4) {
                        Text(persona.name)
                            .font(.system(size: 17, weight: .semibold))
                            .lineLimit(1)
                        Image(systemName: "chevron.right")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.secondary)
                    }
                } else {
                    HStack(spacing: 9) {
                        PersonaAvatarView(symbol: persona.avatarSymbol, photo: persona.avatar,
                                          size: 38, name: persona.name)
                            .shadow(color: .black.opacity(0.08), radius: 2.5, y: 1)
                            .accessibilityHidden(true)
                        HStack(spacing: 3) {
                            Text(persona.name)
                                .font(.system(size: 16, weight: .semibold))
                                .lineLimit(1)
                            Image(systemName: "chevron.right")
                                .font(.system(size: 9.5, weight: .semibold))
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .foregroundStyle(.primary)
            .frame(minWidth: 96, minHeight: 44, alignment: .center)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(persona.name)
        .accessibilityHint(l10n.t("角色资料"))
        .accessibilityIdentifier("chat-persona-settings")
    }

    // MARK: - 消息列表（P2-2 B4 / B6）

    /// 消息区：日期头 + 气泡 + 流式气泡 + 贴底跟随 + 回底按钮。
    private func messageList(conversation: Conversation) -> some View {
        let entries = ChatTimeline.entries(for: conversation.messages)
        let persona = store.persona(for: conversation)
        let avatarStyle = wallpaper.settings.avatarStyle
        let assistantAvatar = MessageBubble.AvatarInfo(
            symbol: persona.avatarSymbol, photo: persona.avatar, name: persona.name
        )
        let userAvatar = MessageBubble.AvatarInfo(
            symbol: identity.avatarSymbol, photo: identity.avatar, name: identity.name
        )
        return ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(spacing: 2) {
                    ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
                        if let header = entry.dateHeader {
                            messageDate(header, at: entry.message.createdAt)
                        }
                        MessageBubble(
                            message: entry.message,
                            isUser: entry.message.role == .user,
                            isGenerating: false,
                            canRegenerate: store.canRegenerate(entry.message.id, in: id),
                            endsGroup: index + 1 == entries.count || entries[index + 1].dateHeader != nil ||
                                entries[index + 1].message.role != entry.message.role,
                            floating: wallpaper.settings.usesFloatingBubbles,
                            showProviderThinking: store.showProviderThinking,
                            avatarStyle: avatarStyle,
                            assistantAvatar: assistantAvatar,
                            userAvatar: userAvatar,
                            onCopy: { UIPasteboard.general.string = entry.message.text },
                            onRegenerate: { _ = store.regenerateLast(in: id, deepThinking: store.deepThinking) },
                            onDelete: { _ = store.deleteMessage(entry.message.id, in: id) },
                            onEdit: store.canEditOwnMessage(entry.message.id, in: id)
                                ? { editingMessage = entry.message } : nil,
                            onReaction: { store.setTapback($0, on: entry.message.id, in: id) },
                            onTapAssistantAvatar: { showingContactCard = true }
                        )
                        .id(entry.message.id)
                        .modifier(SiriMessageOnscreenContext(
                            messageID: entry.message.id,
                            isEligible: entry.message.role == .user && entry.message.localOnly != true
                        ))
                        .accessibilityIdentifier(
                            entry.message.role == .assistant
                                && entry.message.id != conversation.messages.first?.id
                                ? "assistant-message" : "conversation-message"
                        )
                    }

                    if store.isGeneratingConversation(id) {
                        // 流式正文单独成 View：token 更新只重算这一行，
                        // 不再让整页 ChatScreen（含 ChatTimeline.entries）随之重算。
                        StreamingAssistantRow(
                            store: store,
                            id: id,
                            persona: persona,
                            avatarStyle: avatarStyle,
                            floating: wallpaper.settings.usesFloatingBubbles,
                            reduceTransparency: reduceTransparency,
                            assistantAvatar: assistantAvatar,
                            userAvatar: userAvatar,
                            onTapAvatar: { showingContactCard = true }
                        )
                    }

                    // 滚底锚点 + 贴底测量点：全局 maxY 与 composer 顶边比较得到可视距离。
                    Color.clear
                        .frame(height: 1)
                        .id(bottom)
                        .background(
                            GeometryReader { proxy in
                                Color.clear.preference(
                                    key: ChatBottomAnchorMaxYKey.self,
                                    value: proxy.frame(in: .global).maxY
                                )
                            }
                        )
                }
                .padding(.top, dynamicType.isAccessibilitySize ? 8 : 12)
                .padding(.bottom, 10)
            }
            .modifier(ChatScrollAnchors())
            .scrollDismissesKeyboard(.interactively)
            .overlay(alignment: .bottomTrailing) {
                if !isAtBottom {
                    scrollToBottomButton(scroll)
                }
            }
            .onChange(of: searchTargetMessageID) { _, target in
                guard let target else { return }
                withAnimation(.easeInOut(duration: 0.25)) {
                    scroll.scrollTo(target, anchor: .center)
                }
            }
            .onChange(of: conversation.messages.count) { _, _ in
                // 用户刚发送（最后一条是 user）总是滚底；其余（助手回复落库）仅在贴底时跟随。
                if conversation.messages.last?.role == .user || isAtBottom {
                    scrollToBottom(scroll)
                }
            }
            .onChange(of: store.partialReply) { _, text in
                streamHapticTick(text)
                // 流式文本只在用户贴底时跟随，上滑阅读历史时不打断。
                guard store.generatingFor == id, isAtBottom else { return }
                scrollToBottom(scroll)
            }
            .onChange(of: store.parallelCloudReply[id]) { _, text in
                streamHapticTick(text ?? "")
                guard store.isGeneratingConversation(id), isAtBottom else { return }
                scrollToBottom(scroll)
            }
        }
    }

    private func messageDate(_ day: String, at date: Date?) -> some View {
        let layout = dynamicType.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: 2)) : AnyLayout(HStackLayout(spacing: 4))
        return layout {
            Text(l10n.t(day)).fontWeight(.medium)
            if let date {
                Text(date.formatted(.dateTime.hour().minute().locale(locale)))
            }
        }
        .font(.system(size: 11))
        .foregroundStyle(.secondary)
        .padding(.horizontal, 10)
        .padding(.vertical, 3)
        .background {
            if wallpaper.settings.effectiveStyle == .photo {
                Capsule().fill(reduceTransparency
                    ? AnyShapeStyle(Color(uiColor: .systemBackground)) : AnyShapeStyle(.regularMaterial))
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 10)
        .padding(.bottom, 4)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
        .accessibilityIdentifier("message-date-header")
    }

    @ViewBuilder
    private func scrollToBottomButton(_ scroll: ScrollViewProxy) -> some View {
        Button {
            scrollToBottom(scroll, animated: true)
        } label: {
            Image(systemName: "arrow.down")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(.primary)
                .padding(10)
                .background(Circle().fill(reduceTransparency
                    ? AnyShapeStyle(Color(uiColor: .systemBackground)) : AnyShapeStyle(.regularMaterial)))
                .overlay(Circle().strokeBorder(Color.secondary.opacity(0.25), lineWidth: 0.5))
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(l10n.t("回到底部"))
        .accessibilityIdentifier("scroll-to-bottom")
        .padding(.trailing, 16)
        .padding(.bottom, 10)
        .transition(.opacity)
    }

    /// 滚动到消息底部。`animated` 只用于回底按钮的点击（对齐 Android `animateScrollToItem`）。
    private func scrollToBottom(_ scroll: ScrollViewProxy, animated: Bool = false) {
        if animated && !reduceMotion {
            withAnimation(.easeOut(duration: 0.2)) {
                scroll.scrollTo(bottom, anchor: .bottom)
            }
        } else {
            scroll.scrollTo(bottom, anchor: .bottom)
        }
        isAtBottom = true
    }

    /// 用「底部锚点 maxY - composer 顶边」判断是否贴底：差值在阈值内即视为贴底。
    /// `bottomAnchorMaxY == .infinity` 表示锚点未参与布局（离底部很远，LazyVStack 未实例化）。
    private func updateIsAtBottom() {
        guard composerTopY.isFinite else { return }
        let atBottom = bottomAnchorMaxY <= composerTopY + bottomThreshold
        if atBottom != isAtBottom { isAtBottom = atBottom }
    }

    // MARK: - Composer

    private func composer(target: ChatStore.ReplyTarget) -> some View {
        ChatComposer(
            draft: Binding(get: { store.draft(for: id) },
                           set: { store.setDraft($0, for: id) }),
            attachments: $attachments,
            isGenerating: store.isGeneratingConversation(id),
            sendLabel: sendLabel(for: target),
            quickReplies: store.quickReplies(for: id),
            quickRepliesLoading: store.isLoadingQuickReplies(for: id),
            quickRepliesEnabled: store.canUseQuickReplies(in: id),
            canManualReplyAssist: store.canManualTriggerReplyAssist(in: id),
            canRefreshQuickReplies: store.canUseQuickReplies(in: id),
            sparkEnabled: store.sparkEnabled,
            footer: composerFooter(target: target),
            onSend: { sendMessage() },
            onStop: { store.stop(in: id) },
            onQuickReply: { suggestion in
                _ = store.applyReplySuggestionToDraft(suggestion, in: id)
            },
            onRefreshQuickReplies: {
                store.requestReplyAssist(for: id, avoiding: store.quickReplies(for: id))
            },
            onDismissQuickReplies: {
                store.dismissQuickReplies(for: id)
            },
            onRequestReplyAssist: {
                store.requestReplyAssist(for: id)
            },
            onOpenLocation: { showingLocationSheet = true },
            onOpenThoughtLink: { showingThoughtLinkSheet = true },
            onOpenSpark: { showingSparkSheet = true }
        )
        .padding(.horizontal, 12)
        .padding(.top, 6)
        .padding(.bottom, 6)
        .background(
            GeometryReader { proxy in
                Color.clear.preference(
                    key: ChatComposerTopKey.self,
                    value: proxy.frame(in: .global).minY
                )
            }
        )
    }

    private func conversationOptions(persona: Persona, target: ChatStore.ReplyTarget) -> some View {
        let busy = store.generatingFor != nil || store.generatingStandalone
        let roleUsesDefault = (persona.preferredModelRef ?? "").isEmpty
        return Menu {
            Section(replySourceLabel(for: target)) {
                Menu {
                    Button(l10n.t("本地模型"), systemImage: "cpu") { store.selectReplySource(.local) }
                        .accessibilityIdentifier("reply-source-local")
                    if #available(iOS 26.0, *) {
                        Button(l10n.t("Apple 智能"), systemImage: "sparkles") { store.selectReplySource(.appleIntelligence) }
                            .accessibilityIdentifier("reply-source-apple-intelligence")
                    }
                    Button(l10n.t("云端模型"), systemImage: "cloud") { store.selectReplySource(.cloud) }
                } label: { Label(l10n.t("切换回复来源"), systemImage: "arrow.triangle.2.circlepath") }
                .accessibilityIdentifier("reply-source-menu")
                .disabled(busy || !roleUsesDefault)

                if roleUsesDefault, (!store.localModels.isEmpty || !store.visibleConnections.isEmpty) {
                    Menu {
                        if !store.visibleConnections.isEmpty {
                            Section(l10n.t("云端连接")) {
                                ForEach(store.visibleConnections) { connection in
                                    Button {
                                        store.selectConnection(connection.id)
                                        store.selectReplySource(.cloud)
                                    } label: {
                                        if store.activeConnection?.id == connection.id, store.replySource == .cloud {
                                            Label("\(connection.name) · \(connection.model)", systemImage: "checkmark")
                                        } else {
                                            Text("\(connection.name) · \(connection.model)")
                                        }
                                    }
                                    .disabled(!store.connectionIsUsable(connection.id))
                                }
                            }
                        }
                        if !store.localModels.isEmpty {
                            Section(l10n.t("本地模型")) {
                                ForEach(store.localModels) { model in
                                    Button {
                                        store.selectLocalModel(model.id)
                                        store.selectReplySource(.local)
                                    } label: {
                                        if store.activeLocalModel?.id == model.id, store.replySource == .local {
                                            Label(model.name, systemImage: "checkmark")
                                        } else { Text(model.name) }
                                    }
                                    .accessibilityIdentifier("composer-local-model-\(model.id.uuidString)")
                                }
                            }
                        }
                    } label: { Label(l10n.t("选择模型（云端 / 本地）"), systemImage: "square.stack.3d.up") }
                    .accessibilityIdentifier("composer-local-model-menu")
                    .disabled(busy)
                }
                Button(l10n.t("模型与设置"), systemImage: "slider.horizontal.3") {
                    openModelSettings(persona: persona, target: target)
                }
                .accessibilityIdentifier("composer-model-settings")
            }
            if case .appleIntelligence = target {
                // This reply source does not expose reasoning.
            } else {
                Toggle(l10n.t("深度思考"), systemImage: "brain", isOn: Binding(
                    get: { store.deepThinking },
                    set: { enabled in
                        LumaHaptics.selection()
                        store.deepThinking = enabled
                    }
                ))
                .accessibilityIdentifier("chat-deep-thinking")
                .disabled(busy)
            }
            Button(l10n.t("搜索聊天内容"), systemImage: "magnifyingglass") {
                showingMessageSearch = true
            }
            .accessibilityIdentifier("chat-search-messages")
            Menu {
                ForEach(ChatAvatarStyle.allCases) { style in
                    Button {
                        wallpaper.selectAvatarStyle(style)
                    } label: {
                        if wallpaper.settings.avatarStyle == style {
                            Label(l10n.t(style.title), systemImage: "checkmark")
                        } else {
                            Text(l10n.t(style.title))
                        }
                    }
                }
            } label: {
                Label(l10n.t("头像与气泡样式"), systemImage: "person.crop.square")
            }
            .accessibilityIdentifier("chat-avatar-style-menu")
            Button(l10n.t("聊天背景"), systemImage: "photo") { showingWallpaper = true }
                .accessibilityIdentifier("chat-wallpaper")
            // 竞赛版隐藏「悄悄话」入口（Edition.whispersEnabled），页面与数据保留。
            if Edition.whispersEnabled {
                Button(l10n.t("悄悄话"), systemImage: "envelope") { showingWhispers = true }
            }
            Button(l10n.t("定时消息"), systemImage: "clock") {
                showingScheduledMessages = true
            }
            .accessibilityIdentifier("chat-scheduled-messages")
        } label: {
            Label(l10n.t("会话选项"), systemImage: "ellipsis")
        }
        .accessibilityIdentifier("chat-options")
        .accessibilityValue(replySourceLabel(for: target))
    }

    /// 输入行下方只显示正在进行的操作。
    private func composerFooter(target: ChatStore.ReplyTarget) -> String? {
        if store.isGeneratingConversation(id) {
            if store.generatingFor == id && store.isStopping { return l10n.t("正在停止…") }
            if store.loadingLocalModel { return l10n.t("正在加载本地模型…") }
        }
        if target.localID != nil && preparingModel { return l10n.t("正在加载本地模型…") }
        return nil
    }

    private func prepareModel(_ preparation: Preparation) async {
        preparingModel = false
        modelPreparationError = nil
        guard preparation.active, let model = preparation.model, !Task.isCancelled else { return }
        preparingModel = true
        defer { if !Task.isCancelled { preparingModel = false } }
        do {
            try await store.prepareLocalModel(model)
        } catch {
            guard !Task.isCancelled else { return }
            modelPreparationError = ChatErrorText.friendlyLocal(error.localizedDescription)
        }
    }

    /// 工具菜单「模型与设置」的三层跳转（对齐 Android `ChatScreen.kt:226-233`
    /// 的 `openModelSettings`）：角色绑定了模型 → 角色设置；云端目标 → 云端连接；
    /// 否则打开本地模型页。
    private func openModelSettings(persona: Persona, target: ChatStore.ReplyTarget) {
        if persona.preferredModelRef?.isEmpty == false {
            editingPersona = persona
            return
        }
        switch target {
        case .cloud:
            settingsSheet = .connections
        case .local, .appleIntelligence, .unavailable:
            settingsSheet = .models
        }
    }

    /// Human readable name of the currently selected reply source.
    private func replySourceLabel(for target: ChatStore.ReplyTarget) -> String {
        switch target {
        case .local(let model): model?.name ?? l10n.t("本地模型不可用")
        case .cloud(let connection): connection?.name ?? l10n.t("云端连接不可用")
        case .appleIntelligence: l10n.t("Apple 智能")
        case .unavailable: l10n.t("角色专属模型不可用")
        }
    }

    /// Exact label used by the send button; asserted by the UI tests.
    private func sendLabel(for target: ChatStore.ReplyTarget) -> String {
        switch target {
        case .local: l10n.t("发送到本地模型")
        case .cloud: l10n.t("发送到云端")
        case .appleIntelligence, .unavailable: l10n.t("发送")
        }
    }

    /// Sends the trimmed draft together with any attached images.
    @MainActor
    private func sendMessage() {
        let trimmed = store.draft(for: id).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty || !attachments.isEmpty else { return }
        if store.send(trimmed, attachments: attachments, in: id, deepThinking: store.deepThinking) {
            store.clearDraft(for: id)
            attachments = []
            isAtBottom = true
        }
    }
}


/// Edit a local text message. Existing AI answers are deliberately not changed.
private struct ChatMessageSearchSheet: View {
    let messages: [ChatMessage]
    let onSelect: (ChatMessage.ID) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    private var matches: [ChatMessage] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return [] }
        return Array(messages.reversed().lazy.filter {
            $0.text.localizedCaseInsensitiveContains(term)
        }.prefix(100))
    }

    var body: some View {
        NavigationStack {
            List {
                if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    ContentUnavailableView("搜索聊天记录", systemImage: "magnifyingglass",
                                           description: Text("输入关键词，查找这段对话中的历史消息。"))
                } else if matches.isEmpty {
                    ContentUnavailableView.search(text: query)
                } else {
                    ForEach(matches) { message in
                        Button {
                            onSelect(message.id)
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(message.role == .user ? "我" : "角色")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Text(message.text)
                                    .foregroundStyle(.primary)
                                    .lineLimit(4)
                                if let date = message.createdAt {
                                    Text(date, format: .dateTime.year().month().day().hour().minute())
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .padding(.vertical, 4)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .searchable(text: $query, prompt: "搜索消息正文")
            .navigationTitle("搜索聊天内容")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

private struct ChatMessageEditSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var text: String
    @State private var saveFailed = false
    let onSave: @MainActor (String) -> Bool

    init(originalText: String, onSave: @escaping @MainActor (String) -> Bool) {
        _text = State(initialValue: originalText)
        self.onSave = onSave
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField("消息内容", text: $text, axis: .vertical)
                    .lineLimit(4...12)
                    .accessibilityIdentifier("edit-message-text")
                Text("修改只影响本地聊天记录，已生成的 AI 回复不会自动重算。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                if saveFailed {
                    Text("保存失败或消息正在生成。").foregroundStyle(.red)
                }
            }
            .navigationTitle("编辑消息")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        if onSave(text) { dismiss() }
                        else { saveFailed = true }
                    }
                    .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                              || text.count > 4000)
                    .accessibilityIdentifier("edit-message-save")
                }
            }
        }
    }
}


/// Manage durable scheduled messages for this role; server-side exact-time delivery is not implied.
private struct RoleScheduledMessagesSheet: View {
    let store: ChatStore
    let persona: Persona

    @Environment(\.dismiss) private var dismiss
    @State private var draft = ""
    @State private var deliveryAt = Date().addingTimeInterval(3600)
    @State private var error: String?

    private var relevant: [ScheduledRoleMessage] {
        store.scheduledRoleMessages.filter { $0.roleID == persona.id }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("安排发送") {
                    TextField("消息内容", text: $draft, axis: .vertical)
                        .lineLimit(2...5)
                    DatePicker("发送时间", selection: $deliveryAt,
                               in: Date().addingTimeInterval(10)...Date().addingTimeInterval(90 * 86400))
                    Button {
                        do {
                            _ = try store.scheduleRoleMessage(to: persona.id, text: draft, at: deliveryAt)
                            draft = ""
                            error = nil
                        } catch {
                            self.error = error.localizedDescription
                        }
                    } label: {
                        Label("加入定时队列", systemImage: "clock.badge.checkmark")
                    }
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                              || draft.count > 4000)
                    .accessibilityIdentifier("scheduled-message-add")
                    if let error {
                        Text(error).font(.caption).foregroundStyle(.red)
                    }
                }

                if relevant.isEmpty {
                    ContentUnavailableView("还没有定时消息", systemImage: "clock")
                } else {
                    Section("发送记录") {
                        ForEach(relevant) { item in
                            VStack(alignment: .leading, spacing: 6) {
                                Text(item.text).lineLimit(4)
                                Text(item.scheduledAt, format: .dateTime.year().month().day().hour().minute())
                                    .font(.caption)
                                HStack {
                                    Text(statusLabel(item.status))
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    if item.status == .pending {
                                        Button(role: .destructive) {
                                            _ = store.cancelScheduledRoleMessage(item.id)
                                        } label: {
                                            Label("取消", systemImage: "xmark.circle")
                                        }
                                        .buttonStyle(.borderless)
                                    } else if item.status == .failed {
                                        Button {
                                            _ = store.retryScheduledRoleMessage(item.id)
                                        } label: {
                                            Label("重新尝试", systemImage: "arrow.clockwise")
                                        }
                                        .buttonStyle(.borderless)
                                    }
                                }
                                if let failure = item.errorMessage, item.status == .failed {
                                    Text(failure).font(.caption2).foregroundStyle(.red)
                                }
                            }
                        }
                    }
                }

                Section {
                    Text("手机在运行时会自动处理到期消息；后台发送由 iOS 调度，不保证准点。关闭 App 时的系统提醒也不代表已经发送。")
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("发给\(persona.name)的定时消息")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }

    private func statusLabel(_ status: ScheduledRoleMessage.Status) -> String {
        switch status {
        case .pending: "等待发送"
        case .sending: "正在发送"
        case .sent: "已发送"
        case .cancelled: "已取消"
        case .failed: "发送失败"
        }
    }
}

private struct ChatContactPlacement<Bar: View>: ViewModifier {
    @Environment(\.dynamicTypeSize) private var dynamicType
    @ViewBuilder var bar: () -> Bar

    func body(content: Content) -> some View {
        // Use a compact inset instead of an overlay or full-width safeAreaBar.
        // It keeps the contact controls out of the message hit-testing area without a tall mask.
        content.safeAreaInset(edge: .top, spacing: 0, content: bar)
    }
}

private struct ChatComposerPlacement<Bar: View>: ViewModifier {
    @ViewBuilder var bar: () -> Bar

    func body(content: Content) -> some View {
        // Native iOS layout owns only the actual composer height. Avoid the broad
        // translucent fade added by safeAreaBar over the chat wallpaper.
        content.safeAreaInset(edge: .bottom, spacing: 0, content: bar)
    }
}

private struct ChatScrollAnchors: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content
                .defaultScrollAnchor(.bottom)
                .defaultScrollAnchor(.top, for: .alignment)
        } else {
            content.defaultScrollAnchor(.bottom)
        }
    }
}

// MARK: - P2-2 B5/B6 私有辅助类型

/// 消息底部锚点的全局 maxY。没有锚点参与布局时回退到 `.infinity`（视为远离底部）。
private struct ChatBottomAnchorMaxYKey: PreferenceKey {
    static let defaultValue: CGFloat = .infinity

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = min(value, nextValue())
    }
}

/// composer 顶边的全局 minY，用作「消息可视区底边」。
///
/// `safeAreaInset` 只为 ScrollView 增加 content inset、不改变其 frame，
/// 直接用 ScrollView 底边会把 composer 的高度算成「已贴底」；
/// 用 composer 顶边比较才能得到真实的距底距离。
private struct ChatComposerTopKey: PreferenceKey {
    static let defaultValue: CGFloat = .infinity

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = min(value, nextValue())
    }
}

/// 「模型与设置」sheet 的两种落点（角色绑定模型时改走 `PersonaEditor`）。
private enum ChatModelSettingsKind: String, Identifiable {
    case models, connections

    var id: String { rawValue }
}

/// 「模型与设置」sheet 的私有包装：不新增 Swift 文件，直接在 ChatScreen.swift 内组合
/// 现有的 `LocalModelsScreen` / `ConnectionsScreen`，并补一个「完成」关闭按钮。
private struct ChatModelSettingsSheet: View {
    let store: ChatStore
    let kind: ChatModelSettingsKind

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        NavigationStack {
            content
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(l10n.t("完成")) { dismiss() }
                    }
                }
        }
    }

    @ViewBuilder
    private var content: some View {
        switch kind {
        case .models:
            LocalModelsScreen(store: store)
        case .connections:
            ConnectionsScreen(store: store)
        }
    }
}

private struct ChatWelcomeView: View {
    var onSuggestion: (String) -> Void
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 7) {
                Text(l10n.t(ChatWelcome.title))
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .accessibilityIdentifier("chat-welcome-title")

                ForEach(Array(ChatWelcome.suggestions.enumerated()), id: \.offset) { index, suggestion in
                    Button {
                        onSuggestion(suggestion)
                    } label: {
                        Text(l10n.t(suggestion))
                            .font(.subheadline)
                            .multilineTextAlignment(.leading)
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .tint(Color.secondary)
                    .accessibilityIdentifier("chat-welcome-suggestion-\(index)")
                }
            }
            .frame(maxWidth: 475, alignment: .leading)
            .padding(.horizontal, 20)
            .padding(.vertical, 18)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .defaultScrollAnchor(.bottom)
        .scrollDismissesKeyboard(.interactively)
        .accessibilityIdentifier("chat-welcome")
    }
}

private struct ChatHistoryScreen: View {
    let store: ChatStore
    let currentID: Conversation.ID
    let onNavigate: (Conversation.ID?) -> Void

    @Environment(AppLanguageStore.self) private var l10n
    @State private var confirmingClearCurrent = false
    @State private var confirmingClearAll = false

    var body: some View {
        List {
            Section {
                ForEach(store.visibleConversations) { conversation in
                    Button {
                        onNavigate(conversation.id)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(conversation.title).lineLimit(1)
                                Text(conversation.relativeTimeText())
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if conversation.id == currentID { Image(systemName: "checkmark") }
                        }
                    }
                    .accessibilityIdentifier("history-conversation-\(conversation.id.uuidString)")
                    .swipeActions(allowsFullSwipe: false) {
                        Button(role: .destructive) {
                            if store.deleteConversation(conversation.id), conversation.id == currentID {
                                onNavigate(nil)
                            }
                        } label: {
                            Label(l10n.t("删除"), systemImage: "trash")
                        }
                    }
                }
            }
            Section {
                Button(l10n.t("清空当前对话"), role: .destructive) { confirmingClearCurrent = true }
                    .accessibilityIdentifier("history-clear-current")
                Button(l10n.t("删除全部记录"), role: .destructive) { confirmingClearAll = true }
                    .accessibilityIdentifier("history-delete-all")
            }
        }
        .navigationTitle(l10n.t("对话记录"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    ForEach(store.visiblePersonas) { persona in
                        Button(persona.name) {
                            if let id = store.createConversation(with: persona) { onNavigate(id) }
                        }
                    }
                } label: {
                    Label(l10n.t("新对话"), systemImage: "square.and.pencil")
                }
                .accessibilityIdentifier("history-new-conversation")
            }
        }
        .confirmationDialog(l10n.t("清空当前对话？"), isPresented: $confirmingClearCurrent,
                            titleVisibility: .visible) {
            Button(l10n.t("清空"), role: .destructive) { _ = store.clearConversation(currentID) }
        } message: {
            Text(l10n.t("当前对话的所有消息将被删除，且无法恢复。"))
        }
        .confirmationDialog(l10n.t("删除全部聊天记录？"), isPresented: $confirmingClearAll,
                            titleVisibility: .visible) {
            Button(l10n.t("删除全部"), role: .destructive) {
                if store.clearAllConversations() { onNavigate(nil) }
            }
        } message: {
            Text(l10n.t("所有会话与消息都会从这台设备上永久删除。"))
        }
    }
}

private struct WhispersScreen: View {
    let store: ChatStore
    let persona: Persona
    let identity: Identity
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var task: Task<Void, Never>?
    @State private var error: String?
    @State private var deleting: Whisper.ID?

    var body: some View {
        let whispers = store.whispers(for: persona.id, identityID: identity.id)
        NavigationStack {
            List {
                Section {
                    Text(l10n.t("只给当前身份看的角色私语"))
                    Button(task == nil ? l10n.t("让角色写一条") : l10n.t("角色正在写…")) { generate() }
                        .disabled(task != nil || store.generatingFor != nil || store.generatingStandalone)
                    if task != nil { Button(l10n.t("取消生成")) { task?.cancel() } }
                    if let error { Text(error).foregroundStyle(.secondary) }
                } header: {
                    Text(persona.name)
                }
                if whispers.isEmpty && task == nil { Text(l10n.t("还没有悄悄话。")) }
                ForEach(whispers) { whisper in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(whisper.text)
                            .textSelection(.enabled)
                            .accessibilityIdentifier("whisper-text")
                        Text(whisper.createdAt, format: .dateTime)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .swipeActions(allowsFullSwipe: false) {
                        Button(l10n.t("删除悄悄话"), role: .destructive) { deleting = whisper.id }
                    }
                }
            }
            .navigationTitle(l10n.t("悄悄话"))
            .toolbar { Button(l10n.t("完成")) { dismiss() } }
            .confirmationDialog(l10n.t("删除这条悄悄话？"), isPresented: Binding(
                get: { deleting != nil },
                set: { if !$0 { deleting = nil } }
            ), titleVisibility: .visible, presenting: deleting) { id in
                Button(l10n.t("删除"), role: .destructive) {
                    store.removeWhisper(id, for: persona.id, identityID: identity.id)
                }
            }
        }
        .onDisappear { task?.cancel() }
    }

    private func generate() {
        error = nil
        task = Task {
            defer { task = nil }
            do {
                try await store.generateWhisper(as: persona, identity: identity)
            } catch {
                if !Task.isCancelled { self.error = error.localizedDescription }
            }
        }
    }
}

private struct ChatContactCard: View {
    let store: ChatStore
    let persona: Persona
    let conversationID: Conversation.ID
    let identity: Identity
    let onCall: () -> Void
    let onNewConversation: () -> Void
    let onOpenHistory: (Conversation.ID?) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @Environment(ChatWallpaperStore.self) private var wallpaper
    @State private var showingEditor = false
    @State private var showingVirtualPhone = false
    @State private var showingVoiceCustomizer = false

    private var conversation: Conversation? {
        store.visibleConversations.first { $0.id == conversationID }
    }

    private var currentPersona: Persona {
        store.visiblePersonas.first { $0.id == persona.id } ?? persona
    }

    private var modelName: String {
        switch store.replyTarget(for: currentPersona) {
        case .local(let model): model?.name ?? l10n.t("本地模型不可用")
        case .cloud(let connection): connection?.name ?? l10n.t("云端连接不可用")
        case .appleIntelligence: l10n.t("Apple 智能")
        case .unavailable: l10n.t("角色专属模型不可用")
        }
    }

    private var memoryCount: Int {
        MemoryScope.matching(store.memories, identityID: identity.id, personaID: currentPersona.id,
                             worldID: store.world(for: currentPersona)?.id).count
    }

    var body: some View {
        let isWeChat = wallpaper.settings.avatarStyle == .wechat
        NavigationStack {
            List {
                // iMessage Contact Info 顶部海报区：居中 112pt 大头像 + 粗体姓名 + 4 格圆角快捷功能栏
                Section {
                    VStack(spacing: 18) {
                        VStack(spacing: 10) {
                            PersonaAvatarView(
                                symbol: currentPersona.avatarSymbol,
                                photo: currentPersona.avatar,
                                size: 112,
                                name: currentPersona.name,
                                cornerRadius: isWeChat ? 22 : nil
                            )
                            .shadow(color: .black.opacity(0.14), radius: 12, y: 4)
                            .accessibilityHidden(true)

                            Text(currentPersona.name)
                                .font(.system(size: 28, weight: .bold))
                                .multilineTextAlignment(.center)

                            if let bio = currentPersona.bio, !bio.isEmpty {
                                Text(bio)
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .multilineTextAlignment(.center)
                                    .padding(.horizontal, 12)
                            }
                        }

                        // iMessage 标志性 4 格等宽圆角快捷操作卡片
                        HStack(spacing: 10) {
                            iMessageActionTile(l10n.t("信息"), symbol: "bubble.left.fill") { dismiss() }
                            iMessageActionTile(l10n.t("通话"), symbol: "phone.fill", perform: onCall)
                            // 竞赛版隐藏「TA 的手机」入口（Edition.virtualPhoneEnabled），页面与数据保留。
                            if Edition.virtualPhoneEnabled {
                                iMessageActionTile(l10n.t("手机"), symbol: "iphone") { showingVirtualPhone = true }
                                    .accessibilityIdentifier("contact-virtual-phone")
                            }
                            iMessageActionTile(l10n.t("音色"), symbol: "waveform") { showingVoiceCustomizer = true }
                                .accessibilityIdentifier("contact-voice-timbre")
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.top, 8)
                    .padding(.bottom, 6)
                    .listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
                    .listRowBackground(Color.clear)
                }

                // 外观与声音（与 iMessage 资料页「背景 / 照片」分组对齐）
                Section {
                    Picker(selection: Binding(
                        get: { wallpaper.settings.avatarStyle },
                        set: { wallpaper.selectAvatarStyle($0) }
                    )) {
                        ForEach(ChatAvatarStyle.allCases) { style in
                            Text(l10n.t(style.title)).tag(style)
                        }
                    } label: {
                        Label(l10n.t("头像与气泡样式"), systemImage: "person.crop.square")
                    }

                    Button {
                        showingVoiceCustomizer = true
                    } label: {
                        HStack {
                            Label(l10n.t("通话音色定制"), systemImage: "waveform")
                            Spacer()
                            Text((currentPersona.voiceProfile ?? PersonaVoiceProfile()).summaryLabel())
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                    }
                    .foregroundStyle(.primary)

                    if Edition.virtualPhoneEnabled {
                        Button {
                            showingVirtualPhone = true
                        } label: {
                            HStack {
                                Label(l10n.t("TA 的手机"), systemImage: "iphone")
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                        }
                        .foregroundStyle(.primary)
                    }
                }

                if let conversation {
                    Section {
                        Button(action: onNewConversation) {
                            Label(l10n.t("开始新对话"), systemImage: "square.and.pencil")
                        }
                        NavigationLink {
                            ChatHistoryScreen(store: store, currentID: conversationID, onNavigate: onOpenHistory)
                        } label: {
                            Label(l10n.t("历史对话"), systemImage: "clock.arrow.circlepath")
                        }
                        .accessibilityIdentifier("chat-history")

                        Toggle(l10n.t("置顶会话"), isOn: Binding(
                            get: { conversation.isPinned == true },
                            set: { store.setConversationPinned(conversationID, pinned: $0) }
                        ))
                        Toggle(l10n.t("标记为未读"), isOn: Binding(
                            get: { conversation.isUnread == true },
                            set: { store.setConversationRead(conversationID, read: !$0) }
                        ))
                    }
                }

                Section {
                    LabeledContent(l10n.t("当前回复模型"), value: modelName)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(l10n.t("当前回复模型"))
                        .accessibilityValue(modelName)
                        .accessibilityIdentifier("contact-reply-source")
                    LabeledContent(l10n.t("独立记忆"), value: memoryCount.formatted())
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("完成")) { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button(l10n.t("编辑角色")) { showingEditor = true }
                    .accessibilityIdentifier("contact-edit-role")
                }
            }
            .sheet(isPresented: $showingEditor) {
                PersonaEditor(store: store, persona: currentPersona)
            }
            .sheet(isPresented: $showingVoiceCustomizer) {
                PersonaVoiceCustomizerSheet(store: store, persona: currentPersona)
            }
            .fullScreenCover(isPresented: $showingVirtualPhone) {
                NavigationStack {
                    VirtualPhoneDesktopScreen(
                        store: store,
                        persona: currentPersona,
                        identity: identity,
                        onOpenGroupChats: {
                            showingVirtualPhone = false
                            dismiss()
                            onOpenHistory(nil)
                        }
                    )
                }
            }
        }
    }

    /// Apple iMessage Contact Info 标志性圆角矩形快捷卡片按钮。
    private func iMessageActionTile(_ title: String, symbol: String, perform: @escaping () -> Void) -> some View {
        Button(action: perform) {
            VStack(spacing: 6) {
                Image(systemName: symbol)
                    .font(.system(size: 20, weight: .medium))
                Text(title)
                    .font(.system(size: 11.5, weight: .medium))
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .frame(height: 66)
            .foregroundStyle(Color.accentColor)
            .background(
                Color(uiColor: .secondarySystemGroupedBackground),
                in: RoundedRectangle(cornerRadius: 16, style: .continuous)
            )
            .shadow(color: .black.opacity(0.04), radius: 4, y: 1)
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}

/// 隐藏导航栏时保持系统左边缘右滑返回手势可用。
private struct SwipeBackGestureEnabler: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> Controller { Controller() }
    func updateUIViewController(_ uiViewController: Controller, context: Context) {}

    final class Controller: UIViewController {
        override func didMove(toParent parent: UIViewController?) {
            super.didMove(toParent: parent)
            navigationController?.interactivePopGestureRecognizer?.isEnabled = true
            navigationController?.interactivePopGestureRecognizer?.delegate = nil
        }
    }
}

private struct LocationCardComposerSheet: View {
    let worldTitle: String?
    let onSend: (String, String, Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var name = ""
    @State private var note = ""
    @State private var associateWorld = true

    var body: some View {
        let trimmedWorld = associateWorld ? worldTitle : nil
        let preview = LocationCardPolicy.sanitized(
            name: name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? l10n.t("地名或场景位置") : name,
            note: note,
            worldTitle: trimmedWorld
        )
        NavigationStack {
            Form {
                Section {
                    TextField(l10n.t("例如：旧港区码头 / 图书馆三楼"), text: $name)
                        .accessibilityIdentifier("location-name-field")
                    TextField(l10n.t("例如：刚下过雨，路灯还没熄"), text: $note, axis: .vertical)
                        .lineLimit(2...4)
                        .accessibilityIdentifier("location-note-field")
                    if let worldTitle, !worldTitle.isEmpty {
                        Toggle(l10n.format("关联当前角色所在世界观（%@）", worldTitle), isOn: $associateWorld)
                    }
                } header: {
                    Text(l10n.t("地名或场景位置"))
                } footer: {
                    Text(l10n.t("填写真实地名或架空世界观地点，角色会结合设定自然回应，不会编造现实坐标。"))
                }

                if let preview {
                    Section(l10n.t("卡片预览")) {
                        HStack {
                            Spacer()
                            LocationBubbleCard(payload: preview, isUser: true)
                            Spacer()
                        }
                        .listRowBackground(Color.clear)
                    }
                }
            }
            .navigationTitle(l10n.t("发送位置卡片"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("发送位置")) {
                        onSend(name, note, associateWorld)
                    }
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("location-send-confirm")
                }
            }
        }
    }
}

private struct ThoughtLinkEditorSheet: View {
    let existing: ThoughtLinkState?
    let defaultTurns: Int
    let onSave: (String, Int) -> Void
    let onClear: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var idea: String
    @State private var turns: Int

    init(existing: ThoughtLinkState?, defaultTurns: Int,
         onSave: @escaping (String, Int) -> Void, onClear: @escaping () -> Void) {
        self.existing = existing
        self.defaultTurns = defaultTurns
        self.onSave = onSave
        self.onClear = onClear
        _idea = State(initialValue: existing?.idea ?? "")
        _turns = State(initialValue: existing?.remainingTurns ?? defaultTurns)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(l10n.t("例如：其实你一直有点紧张，但强装镇定"), text: $idea, axis: .vertical)
                        .lineLimit(2...5)
                        .accessibilityIdentifier("thought-link-idea-field")
                    Stepper(l10n.format("生效轮数：%d 轮", turns),
                            value: $turns,
                            in: ThoughtLinkPolicy.minTurns...ThoughtLinkPolicy.maxTurns)
                        .accessibilityIdentifier("thought-link-turns-stepper")
                } header: {
                    Text(l10n.t("临时念头引导（仅本会话）"))
                } footer: {
                    Text(l10n.t("每完成 1 轮文本回复自动减 1 轮，归零自动失效；不会永久修改角色或世界观设定。"))
                }

                if existing != nil {
                    Section {
                        Button(l10n.t("退出连接"), role: .destructive) {
                            onClear()
                        }
                        .accessibilityIdentifier("thought-link-clear-button")
                    }
                }
            }
            .navigationTitle(l10n.t("思维连接"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("启用引导")) {
                        onSave(idea, turns)
                    }
                    .disabled(idea.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("thought-link-save")
                }
            }
        }
    }
}

private struct SparkComposerSheet: View {
    let sparkState: ConversationSparkState
    let hasSparkedToday: Bool
    let previewStreak: Int
    let defaultThoughtTurns: Int
    let onSend: (String, String, String, String?, Int?) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var selectedThemeIndex = 0
    @State private var customTheme = ""
    @State private var thoughtPrompt = ""
    @State private var thoughtTurns = 1

    var body: some View {
        let preset = SparkPolicy.defaultThemes[selectedThemeIndex]
        let resolvedTheme = customTheme.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? preset.prompt : customTheme
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: 12) {
                        Text(preset.emoji)
                            .font(.largeTitle)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(l10n.format("连续第 %d 天 · 共 %d 次",
                                             hasSparkedToday ? max(1, sparkState.streakDays) : previewStreak,
                                             sparkState.totalSparks))
                                .font(.headline)
                            Text(hasSparkedToday ? l10n.t("今日已完成火花互动") : l10n.t("每日续火花"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)
                } footer: {
                    Text(l10n.t("火花按「身份 × 角色 × 会话」记录每日互动与连续天数，同日不重复累加。"))
                }

                Section(l10n.t("选择互动主题")) {
                    Picker(l10n.t("互动主题"), selection: $selectedThemeIndex) {
                        ForEach(Array(SparkPolicy.defaultThemes.enumerated()), id: \.offset) { idx, item in
                            Text("\(item.emoji) \(item.title)").tag(idx)
                        }
                    }
                    TextField(l10n.t("自定义主题（可选）"), text: $customTheme)
                }

                Section(l10n.t("脑控续火花（附带本轮念头）")) {
                    TextField(l10n.t("例如：今天突然想送她一束路边野花"), text: $thoughtPrompt, axis: .vertical)
                        .lineLimit(2...4)
                    if !thoughtPrompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Stepper(l10n.format("生效轮数：%d 轮", thoughtTurns),
                                value: $thoughtTurns,
                                in: 1...max(1, defaultThoughtTurns))
                    }
                }
            }
            .navigationTitle(l10n.t("每日续火花"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("发送火花")) {
                        let thought = thoughtPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
                        onSend(
                            preset.title,
                            resolvedTheme,
                            preset.emoji,
                            thought.isEmpty ? nil : thought,
                            thought.isEmpty ? nil : thoughtTurns
                        )
                    }
                    .accessibilityIdentifier("spark-send-confirm")
                }
            }
        }
    }
}

/// 流式生成中的助手气泡。
///
/// 单独成 View 后，正文每个 token 的更新只会让这一行重算，
/// 不会把整页 `ChatScreen`（包括 `ChatTimeline.entries` 的 O(n) 计算）一起刷新。
private struct StreamingAssistantRow: View {
    let store: ChatStore
    let id: Conversation.ID
    let persona: Persona
    let avatarStyle: ChatAvatarStyle
    let floating: Bool
    let reduceTransparency: Bool
    let assistantAvatar: MessageBubble.AvatarInfo?
    let userAvatar: MessageBubble.AvatarInfo?
    let onTapAvatar: () -> Void

    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        let activeText = store.generatingFor == id
            ? store.partialReply : (store.parallelCloudReply[id] ?? "")
        let activeThinking = store.generatingFor == id
            ? store.partialThinking : (store.parallelCloudThinking[id] ?? "")

        if activeText.isEmpty && activeThinking.isEmpty {
            HStack(alignment: avatarStyle == .wechat ? .top : .bottom, spacing: avatarStyle == .wechat ? 6 : 8) {
                if avatarStyle == .wechat || avatarStyle == .classic {
                    PersonaAvatarView(
                        symbol: persona.avatarSymbol,
                        photo: persona.avatar,
                        size: avatarStyle == .wechat ? 44 : 42,
                        name: persona.name,
                        cornerRadius: avatarStyle == .wechat ? 7 : nil
                    )
                }
                typingIndicator
                Spacer()
            }
            .padding(.horizontal, 12)
            .padding(.top, 2)
            .accessibilityLabel(l10n.t("等待模型回复"))
        } else {
            // 流式正文复用 MessageBubble（Markdown 渲染 + 生成指示）。
            MessageBubble(
                message: ChatMessage(role: .assistant, text: activeText,
                                     thinking: activeThinking,
                                     thinkingProvider: store.generatingFor == id
                                         ? (store.partialThinkingProvider
                                            ?? (activeThinking.isEmpty ? nil : .apiReasoning))
                                         : nil),
                isUser: false,
                isGenerating: true,
                canRegenerate: false,
                floating: floating,
                showProviderThinking: store.showProviderThinking,
                avatarStyle: avatarStyle,
                assistantAvatar: assistantAvatar,
                userAvatar: userAvatar,
                onTapAssistantAvatar: onTapAvatar
            )
        }
    }

    private var typingIndicator: some View {
        TimelineView(.animation(minimumInterval: 0.25)) { timeline in
            let step = Int(timeline.date.timeIntervalSinceReferenceDate * 3.2) % 3
            HStack(spacing: 5) {
                ForEach(0..<3, id: \.self) { index in
                    Circle()
                        .fill(Color.secondary.opacity(step == index ? 0.85 : 0.35))
                        .frame(width: 7.5, height: 7.5)
                        .scaleEffect(step == index ? 1.08 : 0.92)
                }
            }
            .padding(.leading, isWeChat ? 19 : 17)
            .padding(.trailing, 14)
            .padding(.vertical, 12)
            .frame(minHeight: isWeChat ? 44 : 0)
            .background {
                if isWeChat {
                    WeChatBubbleShape(tailAtTrailingEdge: false)
                        .fill(MessageBubbleStyle.wechatIncomingFill(floating: floating && !reduceTransparency))
                } else {
                    MessageBubbleShape(tailAtTrailingEdge: false, showsTail: true)
                        .fill(MessageBubbleStyle.incomingFill(floating: floating && !reduceTransparency))
                }
            }
        }
    }

    private var isWeChat: Bool { avatarStyle == .wechat }
}
