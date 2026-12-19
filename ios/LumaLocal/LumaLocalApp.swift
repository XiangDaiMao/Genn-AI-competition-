import SwiftUI
import PhotosUI
import AppIntents
import BackgroundTasks

@main
struct LumaLocalApp: App {
    private static let scheduledRefreshID = "com.luma.local.role-scheduled-send"

    private static func scheduleBackgroundRefresh(_ date: Date?) {
        guard let date else { return }
        let request = BGAppRefreshTaskRequest(identifier: scheduledRefreshID)
        request.earliestBeginDate = date
        try? BGTaskScheduler.shared.submit(request)
    }

    @Environment(\.scenePhase) private var scenePhase
    @State private var store: ChatStore
    @State private var identities: IdentityStore
    @State private var moments = MomentsStore()
    @State private var voiceModels = VoiceModelStore()
    @State private var theme = LumaTheme()
    @State private var wallpaper = ChatWallpaperStore()
    @State private var language = AppLanguageStore()
    @State private var watchSync = PhoneWatchSync()
    @AppStorage(PhoneWatchSync.preferenceKey) private var watchInboxEnabled = false
    @AppStorage("luma.watchPreviewEnabled") private var watchPreviewEnabled = false
    @AppStorage(PhoneWatchSync.cloudConsentKey) private var watchStandaloneCloudEnabled = false

    init() {
        let identities = IdentityStore()
        let store = ChatStore(identities: identities, generationActivity: ChatGenerationActivity())
        _identities = State(initialValue: identities)
        _store = State(initialValue: store)
        AppDependencyManager.shared.add(dependency: store)
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.scheduledRefreshID, using: nil) { bgTask in
            guard let refresh = bgTask as? BGAppRefreshTask else {
                bgTask.setTaskCompleted(success: false)
                return
            }
            let task = Task { @MainActor in
                store.deliverDueRoleMessages()
                Self.scheduleBackgroundRefresh(store.nextScheduledRoleMessageDate)
                refresh.setTaskCompleted(success: true)
            }
            refresh.expirationHandler = { task.cancel() }
        }
        LumaAppShortcuts.updateAppShortcutParameters()
        if ProcessInfo.processInfo.arguments.contains("-luma_seed_pasteboard_image") {
            let image = UIGraphicsImageRenderer(size: CGSize(width: 16, height: 16)).image { context in
                UIColor.systemBlue.setFill()
                context.fill(CGRect(x: 0, y: 0, width: 16, height: 16))
            }
            UIPasteboard.general.image = image
        }
    }

    var body: some Scene {
        let roles = store.visiblePersonas.map { ShortcutRole(id: $0.id, name: $0.name) }
        WindowGroup {
            LumaTabs(store: store, identities: identities, moments: moments)
                .environment(theme)
                .environment(wallpaper)
                .environment(language)
                // 让 SwiftUI 系统控件、日期与键盘建议跟随应用内语言即时更新。
                .environment(\.locale, Locale(identifier: language.resolved == .en ? "en" : "zh-Hans"))
                .environment(voiceModels)
                .task(id: roles) { await SiriRoleDiscovery.refresh(roles) }
                .task(id: scenePhase) {
                    guard scenePhase == .active else {
                        Self.scheduleBackgroundRefresh(store.nextScheduledRoleMessageDate)
                        return
                    }
                    while !Task.isCancelled {
                        store.deliverDueRoleMessages()
                        try? await Task.sleep(for: .seconds(5))
                    }
                }
                .preferredColorScheme(theme.colorScheme)
                .tint(theme.accentTint.color)
                .onChange(of: store.watchInboxSnapshot(enabled: watchInboxEnabled, includePreviews: watchPreviewEnabled), initial: true) { _, snapshot in
                    watchSync.bind(store)
                    watchSync.update(snapshot, cloudConsent: watchStandaloneCloudEnabled)
                }
                .onChange(of: watchStandaloneCloudEnabled) { _, enabled in
                    watchSync.bind(store)
                    watchSync.update(
                        store.watchInboxSnapshot(enabled: watchInboxEnabled, includePreviews: watchPreviewEnabled),
                        cloudConsent: enabled
                    )
                }
                .onChange(of: theme.appearance) { _, _ in theme.persist() }
                .onChange(of: theme.accentTint) { _, _ in theme.persist() }
                .onChange(of: scenePhase, initial: true) { _, phase in
                    if phase == .active {
                        store.handleSceneDidBecomeActive()
                        // Re-push the Watch inbox whenever the app comes back, so the
                        // Watch never waits for the next chat change to sync.
                        watchSync.bind(store)
                        watchSync.update(
                            store.watchInboxSnapshot(enabled: watchInboxEnabled, includePreviews: watchPreviewEnabled),
                            cloudConsent: watchStandaloneCloudEnabled
                        )
                        Task {
                            await store.reconcileGenerationActivities()
                            await VoiceCallLiveActivityCenter.shared.reconcileOrphans()
                        }
                    } else if phase == .background && store.generatingFor == nil &&
                                !VoiceCallKitCoordinator.shared.hasCall {
                        if store.edgeCloudSettings.enabled {
                            store.handleSceneDidEnterBackground()
                        } else {
                            // Keep the selected local reply model prepared during an active
                            // CallKit AI conversation, even while the phone is on the Home Screen.
                            Task { await store.discardPreparedModels() }
                        }
                    }
                }
                .alert(
                    language.t("上次本地模型加载未正常结束"),
                    isPresented: Binding(
                        get: { store.lastInterruptedLoad != nil },
                        set: { if !$0 { store.dismissInterruptedLoad() } }
                    )
                ) {
                    Button(language.t("知道了"), role: .cancel) { store.dismissInterruptedLoad() }
                } message: {
                    Text(language.t("检测到上次加载本地模型时进程被系统中止。你可以重试加载，或换用更小的模型。"))
                }
                .onReceive(NotificationCenter.default.publisher(for: UIApplication.didReceiveMemoryWarningNotification)) { _ in
                    if !VoiceCallKitCoordinator.shared.hasCall {
                        Task { await store.discardPreparedModels() }
                    }
                }
        }
    }
}

struct LumaTabs: View {
    private enum Tab {
        case chats, personas, moments, profile
    }

    @Bindable var store: ChatStore
    let identities: IdentityStore
    let moments: MomentsStore

    @Environment(AppLanguageStore.self) private var l10n
    @Environment(LumaTheme.self) private var theme
    @AppStorage(PhoneWatchSync.preferenceKey) private var watchInboxEnabled = false
    @AppStorage("luma.watchPreviewEnabled") private var watchPreviewEnabled = false
    @AppStorage(PhoneWatchSync.cloudConsentKey) private var watchStandaloneCloudEnabled = false
    @State private var selectedTab = Tab.chats

    /// 仅用户点击 Tab 时给触感；程序内跳转（Siri、来电）不震。
    private var tabSelection: Binding<Tab> {
        Binding(
            get: { selectedTab },
            set: { tab in
                guard tab != selectedTab else { return }
                LumaHaptics.selection()
                selectedTab = tab
            }
        )
    }
    @State private var chatPath: [Conversation.ID] = []
    @State private var groupRoute: GroupConversation.ID?
    /// 底部栏是否显示。退出聊天时延迟恢复，避免主页按钮提前盖在还在退场的聊天页上。
    @State private var tabBarVisible = true
    @State private var tabBarShowTask: Task<Void, Never>?
    @State private var callKit = VoiceCallKitCoordinator.shared
    @State private var incomingRegistrationPending = false
    @State private var showingIdentitySwitcher = false
    @State private var showingAppearancePicker = false
    @State private var siriDraft: SiriDraft?
    @AppStorage(DivinationScreen.hidePreferenceKey) private var hideDivination = false

    private struct SiriDraft: Identifiable {
        let id = UUID()
        let text: String
    }

    /// 进入聊天时立刻隐藏底部栏；返回列表时等系统转场结束再恢复，
    /// 防止主页按钮在聊天页完全退出前透出。
    private func updateTabBar(for emptyPath: Bool) {
        tabBarShowTask?.cancel()
        guard emptyPath else {
            tabBarVisible = false
            return
        }
        tabBarShowTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(420))
            guard !Task.isCancelled else { return }
            tabBarVisible = true
        }
    }

    var body: some View {
        TabView(selection: tabSelection) {
            NavigationStack(path: $chatPath) {
                ConversationListScreen(store: store, path: $chatPath, groupRoute: $groupRoute)
                    .navigationDestination(for: Conversation.ID.self) { id in
                        ChatScreen(store: store, id: id, identity: identities.activeIdentity,
                                   path: $chatPath)
                    }
            }
            // A single stable TabView owner controls visibility during push/pop.
            // Avoid toggling the tab bar inside a transient destination view.
            .toolbar(tabBarVisible ? .visible : .hidden, for: .tabBar)
            // 返回时 `chatPath` 会在退场动画开始时就清空；若立刻显示底部栏，
            // 主页按钮会出现在尚未退出的聊天页上。这里等转场结束后再恢复。
            .onChange(of: chatPath.isEmpty, initial: true) { _, empty in
                updateTabBar(for: empty)
            }
            .tabItem { Label(l10n.t("信息"), systemImage: "bubble.left") }
            .tag(Tab.chats)

            NavigationStack {
                PersonasScreen(store: store)
            }
            .tabItem { Label(l10n.t(Edition.rolesTabTitle), systemImage: "person") }
            .tag(Tab.personas)

            // 竞赛版隐藏朋友圈入口；MomentsScreen 与数据保留（Edition.momentsEnabled）。
            if Edition.momentsEnabled {
                NavigationStack {
                    MomentsScreen(moments: moments, store: store, identity: identities.activeIdentity)
                        .id(store.activeIdentityID)
                }
                .tabItem { Label(l10n.t("朋友圈"), systemImage: "photo") }
                .tag(Tab.moments)
            }

            NavigationStack {
                profile
            }
            .tabItem { Label(l10n.t("我的"), systemImage: "person.crop.circle") }
            .tag(Tab.profile)
        }
        .modifier(StoreError(store: store))
        .onAppear {
            if ProcessInfo.processInfo.arguments.contains("-luma_open_latest_conversation"),
               chatPath.isEmpty,
               let first = store.visibleConversations.first {
                selectedTab = .chats
                chatPath = [first.id]
            }
        }
        .onOpenURL { url in
            guard let id = ChatGenerationAttributes.conversationID(from: url),
                  store.visibleConversations.contains(where: { $0.id == id }) else { return }
            siriDraft = nil
            groupRoute = nil
            selectedTab = .chats
            chatPath = [id]
        }
        .onChange(of: store.siriGroupPresentationID, initial: true) { _, requestedID in
            guard let requestedID, store.groupConversation(for: requestedID) != nil else { return }
            store.siriGroupPresentationID = nil
            siriDraft = nil
            chatPath.removeAll()
            selectedTab = .chats
            groupRoute = requestedID
        }
        .onChange(of: store.siriChatPresentation, initial: true) { _, presentation in
            guard let presentation else { return }
            store.siriChatPresentation = nil
            switch presentation {
            case .conversation(let id):
                siriDraft = nil
                groupRoute = nil
                selectedTab = .chats
                chatPath = [id]
            case .chooseRole(let text):
                siriDraft = SiriDraft(text: text)
            }
        }
        .sheet(item: $siriDraft) { draft in
            NavigationStack {
                List(store.visiblePersonas) { role in
                    Button(role.name) {
                        do { try store.draftFromSiri(to: role.id, text: draft.text) }
                        catch { siriDraft = nil; store.error = error.localizedDescription }
                    }
                }
                .navigationTitle(l10n.t("选择角色"))
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(l10n.t("取消")) { siriDraft = nil }
                    }
                }
            }
        }
        .sheet(isPresented: $showingIdentitySwitcher) {
            IdentitySwitcher(identities: identities) {
                let active = identities.activeIdentityID
                guard store.activeIdentityID != active else { return }
                chatPath.removeAll()
                groupRoute = nil
                store.useIdentity(active, dataFile: identities.dataFile(for: active))
            }
        }
        .sheet(isPresented: $showingAppearancePicker) {
            AppearancePicker()
        }
        .fullScreenCover(item: $store.siriVoiceCallPresentation) { session in
            VoiceCallScreen(
                store: store,
                conversationID: session.conversationID,
                persona: session.persona,
                autoStart: true
            )
        }
        .fullScreenCover(item: $store.activeIncomingVoiceCall) { session in
            VoiceCallScreen(
                store: store,
                conversationID: session.conversationID,
                persona: session.persona
            )
        }
        .onChange(of: store.incomingCallState, initial: true) { oldState, state in
            // Preview is always local; for actual incoming calls prefer the
            // system-owned UI. If the OS refuses CallKit, retain the in-app UI.
            if state.isRinging, !state.isPreview,
               !incomingRegistrationPending, !callKit.hasCall {
                let planID = state.planId
                incomingRegistrationPending = true
                Task { @MainActor in
                    defer { incomingRegistrationPending = false }
                    guard store.incomingCallState.isRinging,
                          store.incomingCallState.planId == planID else { return }
                    do {
                        try await callKit.reportIncoming(
                            planID: planID,
                            personaName: state.roleName.isEmpty ? "Genn AI" : state.roleName,
                            onAnswer: { [weak store] _ in
                                guard let store, store.incomingCallState.isRinging,
                                      store.incomingCallState.planId == planID,
                                      store.answerIncomingCall() else { return nil }
                                return store.activeIncomingVoiceCall?.conversationID
                            },
                            onReject: { [weak store] in
                                guard let store, store.incomingCallState.planId == planID else { return }
                                _ = store.rejectIncomingCall()
                            }
                        )
                        // The plan may have expired or been cancelled while
                        // reportNewIncomingCall was awaiting the system.
                        if !store.incomingCallState.isRinging ||
                            store.incomingCallState.planId != planID {
                            callKit.endIncomingRinging(planID: planID)
                        }
                    } catch {
                        store.incomingCallNotice = "系统来电界面不可用，已改用应用内来电：\(error.localizedDescription)"
                    }
                }
            } else if oldState.isRinging && !oldState.isPreview &&
                        (!state.isRinging || state.planId != oldState.planId) {
                callKit.endIncomingRinging(planID: oldState.planId)
            }
        }
        .onChange(of: callKit.endedSerial) { _, _ in
            // A lock-screen decline or hangup must also close a previously
            // presented in-app call sheet instead of leaving stale controls.
            if let session = store.activeIncomingVoiceCall,
               session.conversationID == callKit.endedConversationID {
                store.activeIncomingVoiceCall = nil
            }
        }
        .overlay {
            if store.incomingCallState.isRinging &&
               (store.incomingCallState.isPreview ||
                (!incomingRegistrationPending &&
                 !callKit.isRingingIncoming(planID: store.incomingCallState.planId))) {
                IncomingCallOverlayView(store: store)
                    .transition(.opacity)
                    .zIndex(999)
            }
        }
    }

    private var profile: some View {
        List {
            Section {
                Button {
                    showingIdentitySwitcher = true
                } label: {
                    HStack(spacing: 14) {
                        IdentityAvatarView(identity: identities.activeIdentity, size: 56)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(identities.activeIdentity.name).font(.headline)
                            Text(l10n.t("切换身份")).font(.subheadline).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(.primary)
                    .padding(.vertical, 4)
                }
                .accessibilityLabel(l10n.t("切换身份"))
                .accessibilityIdentifier("profile-identity")

                // 竞赛版隐藏会员中心入口（Edition.membershipEnabled），会员逻辑与数据保留。
                if Edition.membershipEnabled {
                    NavigationLink {
                        MembershipScreen(store: store)
                    } label: {
                        Label("\(l10n.t("会员中心")) · \(l10n.t(store.membershipLevel.title))", systemImage: "sparkle")
                    }
                }
            }
            .listRowBackground(LumaListSurface())

            Section {
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 18) {
                        ForEach(store.visiblePersonas) { persona in
                            Button {
                                if let id = store.createConversation(with: persona) {
                                    chatPath = [id]
                                    selectedTab = .chats
                                }
                            } label: {
                                VStack(spacing: 7) {
                                    PersonaAvatarView(symbol: persona.avatarSymbol, photo: persona.avatar, size: 48)
                                    Text(persona.name)
                                        .font(.subheadline)
                                        .lineLimit(2)
                                        .multilineTextAlignment(.center)
                                }
                                .frame(width: 80)
                                .padding(.vertical, 6)
                                .foregroundStyle(.primary)
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("profile-persona-\(persona.id)")
                        }
                    }
                }
                .scrollIndicators(.hidden)
            } header: {
                HStack {
                    Text(l10n.t("我的 AI 伙伴"))
                    Spacer()
                    Button(l10n.t("管理角色")) { selectedTab = .personas }
                }
            }
            .listRowBackground(LumaListSurface())

            Section {
                NavigationLink {
                    settings
                } label: {
                    Label(l10n.t("设置"), systemImage: "slider.horizontal.3")
                }
                .accessibilityIdentifier("profile-settings")

                // 竞赛版隐藏世界观与导入入口；「记忆」属于长期记忆能力，两版均保留。
                if Edition.storyWorldsEnabled {
                    NavigationLink {
                        StoryWorldsScreen(store: store, identityID: identities.activeIdentityID)
                            .id(identities.activeIdentityID)
                    } label: {
                        Label(l10n.t("世界观"), systemImage: "globe")
                    }
                    .accessibilityIdentifier("profile-worlds")

                    NavigationLink {
                        WorldQRImportScreen(store: store, identityID: identities.activeIdentityID)
                            .id(identities.activeIdentityID)
                    } label: {
                        Label(l10n.t("导入世界观"), systemImage: "qrcode.viewfinder")
                    }
                    .accessibilityIdentifier("profile-import-world")
                }

                NavigationLink {
                    ChatMigrationScreen(store: store, moments: moments, identity: identities.activeIdentity)
                        .id(identities.activeIdentityID)
                } label: {
                    Label(l10n.t("聊天记录迁移与备份"), systemImage: "arrow.left.arrow.right.circle")
                }
                .accessibilityIdentifier("profile-chat-migration")

                NavigationLink {
                    MemoryScreen(store: store, identity: identities.activeIdentity)
                        .id(identities.activeIdentityID)
                } label: {
                    Label(l10n.t("记忆"), systemImage: "brain.head.profile")
                }
                .accessibilityIdentifier("profile-memory")
            }
            .listRowBackground(LumaListSurface())
        }
        .listStyle(.insetGrouped)
        .lumaListBackdrop()
        .navigationTitle(l10n.t("我的"))
    }

    private var settings: some View {
        List {
            Section {
                Toggle(l10n.t("显示模型思考内容"), isOn: $store.showProviderThinking)
                    .accessibilityIdentifier("settings-provider-thinking")
                Toggle(l10n.t("在灵动岛和锁屏显示生成进度"), isOn: $store.showGenerationActivity)
                    .accessibilityIdentifier("settings-generation-activity")
            } header: {
                Text(l10n.t("聊天"))
            } footer: {
                Text(l10n.t("思考内容取决于模型服务商。灵动岛和锁屏只显示生成状态。"))
            }
            Section(l10n.t("语言 / Language")) {
                LanguagePicker()
                    .accessibilityIdentifier("settings-language")
            }
            Section(l10n.t("模型与设置")) {
                if Edition.isCompetition {
                    NavigationLink {
                        EdgeCloudSettingsScreen(store: store)
                    } label: {
                        Label(l10n.t("端云协同与隐私"), systemImage: "lock.shield")
                    }
                    .accessibilityIdentifier("settings-edge-cloud")
                }
                NavigationLink {
                    LocalModelsScreen(store: store)
                } label: {
                    Label(l10n.t("本地模型"), systemImage: "cpu")
                }
                .accessibilityIdentifier("settings-local-models")
                NavigationLink {
                    ConnectionsScreen(store: store)
                } label: {
                    Label(l10n.t("云端"), systemImage: "cloud")
                }
                .accessibilityIdentifier("settings-cloud")
            }
            Section {
                Button {
                    showingAppearancePicker = true
                } label: {
                    Label(l10n.t("外观"), systemImage: "circle.lefthalf.filled")
                }
                .accessibilityIdentifier("settings-appearance")
                NavigationLink {
                    VoiceModelsScreen()
                } label: {
                    Label(l10n.t("语音模型"), systemImage: "waveform")
                }
                // 竞赛版隐藏 AI 主动来电入口（Edition.incomingCallsEnabled）。
                if Edition.incomingCallsEnabled {
                    NavigationLink {
                        IncomingCallSettingsScreen(store: store)
                    } label: {
                        Label(l10n.t("AI 主动来电"), systemImage: "phone.badge.waveform")
                    }
                    .accessibilityIdentifier("settings-incoming-call")
                }
                NavigationLink {
                    ChatMigrationScreen(store: store, moments: moments, identity: identities.activeIdentity)
                } label: {
                    Label(l10n.t("聊天记录迁移与 iCloud 备份"), systemImage: "icloud.and.arrow.up")
                }
                .accessibilityIdentifier("settings-chat-migration")
                NavigationLink {
                    MomentBackupScreen(moments: moments, store: store, identity: identities.activeIdentity)
                } label: {
                    Label(l10n.t("备份与恢复"), systemImage: "archivebox")
                }
            }
            Section {
                // 竞赛版隐藏占卜入口及其设置开关（Edition.divinationEnabled）。
                if Edition.divinationEnabled {
                    Toggle(l10n.t("显示首页占卜入口"), isOn: Binding(
                        get: { !hideDivination },
                        set: { hideDivination = !$0 }
                    ))
                    .accessibilityIdentifier("settings-show-divination")
                }
                Toggle(l10n.t("启用「帮助我回复」"), isOn: Binding(
                    get: { store.replyAssistSettings.enabled },
                    set: { enabled in
                        var s = store.replyAssistSettings
                        s.enabled = enabled
                        _ = store.setReplyAssistSettings(s)
                    }
                ))
                .accessibilityIdentifier("settings-reply-assist-enabled")
                if store.replyAssistSettings.enabled {
                    Toggle(l10n.t("回复后自动推荐建议"), isOn: Binding(
                        get: { store.replyAssistSettings.autoSuggest },
                        set: { auto in
                            var s = store.replyAssistSettings
                            s.autoSuggest = auto
                            _ = store.setReplyAssistSettings(s)
                        }
                    ))
                    .accessibilityIdentifier("settings-reply-assist-auto")
                    if store.replyAssistSettings.autoSuggest {
                        Toggle(l10n.t("允许云端自动生成建议"), isOn: Binding(
                            get: { store.replyAssistSettings.allowCloudAuto },
                            set: { cloudAuto in
                                var s = store.replyAssistSettings
                                s.allowCloudAuto = cloudAuto
                                _ = store.setReplyAssistSettings(s)
                            }
                        ))
                        .accessibilityIdentifier("settings-reply-assist-cloud")
                    }
                }
                // 竞赛版隐藏「续火花」设置项（Edition.sparkEnabled）。
                if Edition.sparkEnabled {
                    Toggle(l10n.t("启用「续火花」互动"), isOn: Binding(
                        get: { store.sparkEnabled },
                        set: { _ = store.setSparkEnabled($0) }
                    ))
                    .accessibilityIdentifier("settings-spark-enabled")
                    if store.sparkEnabled {
                        Toggle(l10n.t("显示火花连续天数提醒"), isOn: Binding(
                            get: { store.sparkReminderEnabled },
                            set: { _ = store.setSparkReminderEnabled($0) }
                        ))
                        .accessibilityIdentifier("settings-spark-reminder")
                    }
                }
                // 竞赛版隐藏思维连接默认轮数设置（Edition.thoughtLinkEnabled）。
                if Edition.thoughtLinkEnabled {
                    Stepper(
                        l10n.format("思维连接默认轮数：%d 轮", store.defaultThoughtLinkTurns),
                        value: Binding(
                            get: { store.defaultThoughtLinkTurns },
                            set: { _ = store.setDefaultThoughtLinkTurns($0) }
                        ),
                        in: ThoughtLinkPolicy.minTurns...ThoughtLinkPolicy.maxTurns
                    )
                    .accessibilityIdentifier("settings-thought-link-turns")
                }
            } header: {
                Text(l10n.t("「帮助我回复」与互动"))
            } footer: {
                Text(l10n.t("点击建议只填入输入框供修改，不会自动发送；云端自动推荐关闭时仍可手动点按触发。"))
            }
            Section {
                Picker(l10n.t("当前身份"), selection: Binding(
                    get: { identities.activeIdentityID },
                    set: { nextID in
                        guard identities.activeIdentityID != nextID, identities.select(nextID) else { return }
                        chatPath.removeAll()
                        store.useIdentity(nextID, dataFile: identities.dataFile(for: nextID))
                    }
                )) {
                    ForEach(identities.identities) { identity in
                        Text(identity.name).tag(identity.id)
                    }
                }
                .accessibilityIdentifier("settings-default-identity")

                Picker(l10n.t("外观"), selection: Binding(
                    get: { theme.appearance },
                    set: { theme.appearance = $0 }
                )) {
                    ForEach(AppearanceMode.allCases) { mode in
                        Text(l10n.t(mode.title)).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("settings-appearance-segmented")

                // 竞赛版隐藏朋友圈角色自动点赞设置（Edition.momentsEnabled）。
                if Edition.momentsEnabled {
                    Toggle(l10n.t("启用角色自动点赞"), isOn: Binding(
                        get: { store.autoRoleLikeSettings.enabled },
                        set: { enabled in
                            var s = store.autoRoleLikeSettings
                            s.enabled = enabled
                            _ = store.setAutoRoleLikeSettings(s)
                        }
                    ))
                    .accessibilityIdentifier("settings-auto-role-likes")

                    if store.autoRoleLikeSettings.enabled {
                        Stepper(
                            l10n.format("单条最多点赞角色数：%d", store.autoRoleLikeSettings.maxLikesPerPost),
                            value: Binding(
                                get: { store.autoRoleLikeSettings.maxLikesPerPost },
                                set: { limit in
                                    var s = store.autoRoleLikeSettings
                                    s.maxLikesPerPost = limit
                                    _ = store.setAutoRoleLikeSettings(s)
                                }
                            ),
                            in: 1...6
                        )
                    }
                }
            } header: {
                Text(l10n.t("外观与身份"))
            } footer: {
                Text(l10n.t(Edition.momentsEnabled
                    ? "支持独立切换深浅外观、当前/默认身份及朋友圈角色自动点赞上限（1～6 个角色）。"
                    : "支持独立切换深浅外观与当前身份。"))
            }
            // 竞赛版 target 不内嵌 Apple Watch 配套端，隐藏手表同步设置。
            if UIDevice.current.userInterfaceIdiom == .phone && !Edition.isCompetition {
                Section {
                    Toggle(l10n.t("同步会话到 Apple Watch"), isOn: $watchInboxEnabled)
                        .accessibilityIdentifier("watch-inbox-enabled")
                    if watchInboxEnabled {
                        Toggle(l10n.t("同步最近文字预览到 Apple Watch"), isOn: $watchPreviewEnabled)
                            .accessibilityIdentifier("watch-message-previews-enabled")
                        Toggle(l10n.t("允许手表请求独立云端 AI 配置"), isOn: $watchStandaloneCloudEnabled)
                            .accessibilityIdentifier("watch-cloud-standalone-consent")
                    }
                } footer: {
                    Text(l10n.t("默认只同步当前身份会话信息。开启独立云端授权后，可从手表主动导入角色的云端配置；密钥只保存在手表钥匙串。关闭授权时会通知手表清除独立配置。"))
                }
            }
            Section(l10n.t("隐私")) {
                Text(l10n.t(ChatWelcome.privacyLocal))
                Text(l10n.t(ChatWelcome.privacyCloud))
            }
            .font(.footnote)
            .foregroundStyle(.secondary)
        }
        .navigationTitle(l10n.t("设置"))
    }
}

/// 身份切换面板（E1 私有类型，只调用 ``IdentityStore`` 的公开 API）。
private struct IdentitySwitcher: View {
    let identities: IdentityStore
    let onActiveChange: @MainActor () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var newName = ""
    @State private var editingProfile: Identity?

    init(identities: IdentityStore,
         onActiveChange: @escaping @MainActor () -> Void) {
        self.identities = identities
        self.onActiveChange = onActiveChange
    }

    var body: some View {
        NavigationStack {
            List {
                Section(l10n.t("切换身份")) {
                    ForEach(identities.identities) { identity in
                        Button {
                            if identities.select(identity.id) {
                                onActiveChange()
                                dismiss()
                            }
                        } label: {
                            HStack {
                                IdentityAvatarView(identity: identity, size: 28)
                                Text(identity.name)
                                Spacer()
                                if identity.id == identities.activeIdentityID {
                                    Image(systemName: "checkmark.circle.fill")
                                }
                            }
                        }
                        .accessibilityIdentifier("identity-\(identity.id.uuidString)")
                        .deleteDisabled(identity.id == Identity.defaultID)
                    }
                    .onDelete { offsets in
                        let ids = offsets.map { identities.identities[$0].id }
                        for id in ids { identities.remove(id) }
                        onActiveChange()
                    }
                }
                Section(l10n.t("新建身份")) {
                    TextField(l10n.t("身份名称"), text: $newName)
                    Button {
                        let name = newName.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !name.isEmpty else { return }
                        if identities.create(name: name,
                                             avatarSymbol: "person.crop.circle.fill") {
                            newName = ""
                        }
                    } label: {
                        Label(l10n.t("添加身份"), systemImage: "plus")
                    }
                    .accessibilityIdentifier("add-identity")
                    .disabled(newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .navigationTitle(l10n.t("身份"))
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(l10n.t("编辑身份资料"), systemImage: "person.crop.circle") {
                        editingProfile = identities.activeIdentity
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("完成")) { dismiss() }
                }
            }
        }
        .accessibilityIdentifier("identity-switcher")
        .sheet(item: $editingProfile) { profile in
            IdentityProfileEditor(identities: identities, profile: profile)
        }
        .alert(l10n.t("身份"), isPresented: Binding(
            get: { identities.error != nil },
            set: { if !$0 { identities.error = nil } }
        )) {
            Button(l10n.t("好"), role: .cancel) { identities.error = nil }
        } message: {
            Text(identities.error ?? "")
        }
    }
}

struct IdentityAvatarView: View {
    let identity: Identity
    let size: CGFloat

    var body: some View {
        if let photo = identity.avatar {
            ImageAttachmentView(attachment: photo, size: size, opensPreview: false)
                .clipShape(.circle)
                .accessibilityHidden(true)
        } else {
            PersonaAvatarView(symbol: identity.avatarSymbol, size: size)
                .accessibilityHidden(true)
        }
    }
}

private struct IdentityProfileEditor: View {
    let identities: IdentityStore
    @State var profile: Identity
    @State private var photo: PhotosPickerItem?
    @State private var task: Task<Void, Never>?
    @State private var error: String?
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        let photoLabel = photo == nil ? l10n.t("选择头像") : l10n.t("已选择新头像")
        NavigationStack {
            Form {
                TextField(l10n.t("身份昵称"), text: $profile.name)
                TextField(l10n.t("身份自述"), text: Binding(
                    get: { profile.bio ?? "" },
                    set: { profile.bio = $0 }
                ), axis: .vertical)
                HStack {
                    IdentityAvatarView(identity: profile, size: 48)
                    PhotosPicker(selection: $photo, matching: .images) {
                        Label(photoLabel, systemImage: "photo")
                    }
                }
                if profile.avatar != nil || photo != nil {
                    Button(l10n.t("移除头像"), role: .destructive) {
                        profile.avatar = nil
                        photo = nil
                    }
                }
                if let error { Text(error).foregroundStyle(.red) }
            }
            .disabled(task != nil)
            .navigationTitle(l10n.t("编辑身份资料"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(l10n.t("取消")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) { save() }
                        .disabled(task != nil || profile.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .onDisappear { task?.cancel() }
    }

    private func save() {
        error = nil
        guard let photo else {
            if identities.updateProfile(profile) { dismiss() }
            else { error = identities.error ?? l10n.t("无法保存身份资料。") }
            return
        }
        task = Task {
            defer { task = nil }
            guard let data = try? await photo.loadTransferable(type: Data.self),
                  let attachment = try? await AttachmentStore.shared.save(imageData: data, suggestedName: "avatar.jpg") else {
                if !Task.isCancelled { error = l10n.t("无法读取所选头像。") }
                return
            }
            var updated = profile
            updated.avatar = attachment
            if !Task.isCancelled && identities.updateProfile(updated) {
                dismiss()
            } else {
                await AttachmentStore.shared.remove(attachment)
                if !Task.isCancelled { error = identities.error ?? l10n.t("无法保存身份资料。") }
            }
        }
    }
}

/// 外观 / 强调色选择面板（E1 私有类型）。
private struct AppearancePicker: View {
    @Environment(LumaTheme.self) private var theme
    @Environment(AppLanguageStore.self) private var l10n
    @Environment(\.dismiss) private var dismiss
    @AppStorage(DivinationScreen.hidePreferenceKey) private var hideDivination = false

    var body: some View {
        NavigationStack {
            Form {
                Section(l10n.t("外观")) {
                    ForEach(AppearanceMode.allCases) { mode in
                        Button {
                            theme.appearance = mode
                        } label: {
                            HStack {
                                Label(l10n.t(mode.title), systemImage: symbol(for: mode))
                                Spacer()
                                if theme.appearance == mode {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                        .accessibilityIdentifier("appearance-\(mode.rawValue)")
                    }
                }
                Section(l10n.t("信息")) {
                    NavigationLink {
                        ChatWallpaperPicker()
                    } label: {
                        Label(l10n.t("聊天背景"), systemImage: "photo")
                    }
                    .accessibilityIdentifier("appearance-chat-wallpaper")
                    if Edition.divinationEnabled {
                        Toggle(l10n.t("隐藏首页占卜入口"), isOn: $hideDivination)
                            .accessibilityIdentifier("settings-hide-divination")
                    }
                }
                Section(l10n.t("强调色")) {
                    ForEach(AccentTint.allCases) { tint in
                        Button {
                            theme.accentTint = tint
                        } label: {
                            HStack {
                                Circle()
                                    .fill(tint.color)
                                    .frame(width: 18, height: 18)
                                Text(l10n.t(tint.title))
                                Spacer()
                                if theme.accentTint == tint {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                        .accessibilityIdentifier("accent-\(tint.rawValue)")
                    }
                }
            }
            .navigationTitle(l10n.t("外观"))
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("完成")) { dismiss() }
                }
            }
        }
        .accessibilityIdentifier("appearance-picker")
    }

    private func symbol(for mode: AppearanceMode) -> String {
        switch mode {
        case .system: "circle.lefthalf.filled"
        case .light: "sun.max.fill"
        case .dark: "moon.fill"
        }
    }
}

/// 全局错误提示。由 private 改为 internal，供 E2/E4 的页面复用
/// ``.modifier(StoreError(store:))``；实现与原 467 行版本逐字一致。
struct StoreError: ViewModifier {
    @Bindable var store: ChatStore
    @Environment(AppLanguageStore.self) private var l10n

    func body(content: Content) -> some View {
        content.alert("Genn AI", isPresented: Binding(
            get: { store.error != nil },
            set: { if !$0 { store.error = nil } }
        )) {
            // 云端失败时提供一键「改用本地」（对齐 Android snackbar 动作）。
            if let recovery = store.recoveryAction {
                Button(l10n.t("改用本地")) {
                    let conversationID = recovery.conversationID
                    store.error = nil
                    _ = store.recoverToLocal(for: conversationID)
                }
            }
            Button(l10n.t("好"), role: .cancel) {
                store.error = nil
                store.dismissRecovery()
            }
        } message: {
            Text(l10n.t(store.error ?? ""))
        }
    }
}
