import SwiftUI
#if canImport(UserNotifications)
import UserNotifications
#endif

struct IncomingCallSettingsScreen: View {
    @Bindable var store: ChatStore
    @State private var isRequestingAI = false
    @State private var notificationAuthStatus = "未检测"

    private var settings: IncomingCallSettings {
        store.incomingCallSettings
    }

    var body: some View {
        Form {
            if let notice = store.incomingCallNotice, !notice.isEmpty {
                Section {
                    HStack(spacing: 8) {
                        Image(systemName: "bell.badge.fill")
                            .foregroundStyle(.tint)
                        Text(notice)
                            .font(.subheadline)
                        Spacer()
                        Button("关闭") {
                            store.incomingCallNotice = nil
                        }
                        .font(.caption)
                    }
                }
            }

            Section {
                Toggle(
                    "启用 AI 主动来电",
                    isOn: Binding(
                        get: { settings.enabled },
                        set: { val in store.updateIncomingCallSettings { $0.enabled = val } }
                    )
                )
                .accessibilityIdentifier("incoming-enabled-toggle")

                Toggle(
                    "暂停全部来电",
                    isOn: Binding(
                        get: { settings.pausedAll },
                        set: { val in store.updateIncomingCallSettings { $0.pausedAll = val } }
                    )
                )
                .accessibilityIdentifier("incoming-paused-toggle")
            } header: {
                Text("功能开关")
            } footer: {
                Text("开启后，允许的角色可按固定时间或云端 AI 规划向你发起模拟语音来电。")
            }

            Section("来电模式") {
                Picker(
                    "模式",
                    selection: Binding(
                        get: { settings.mode },
                        set: { mode in store.updateIncomingCallSettings { $0.mode = mode } }
                    )
                ) {
                    ForEach(IncomingCallMode.allCases, id: \.self) { mode in
                        Text(mode.displayName).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("incoming-mode-picker")
            }

            Section {
                if store.visiblePersonas.isEmpty {
                    Text("请先创建至少一个角色")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(store.visiblePersonas) { persona in
                        let isAllowed = settings.allowedRoleIds.contains(persona.id)
                        Button {
                            store.updateIncomingCallSettings { s in
                                if s.allowedRoleIds.contains(persona.id) {
                                    s.allowedRoleIds.remove(persona.id)
                                } else {
                                    s.allowedRoleIds.insert(persona.id)
                                }
                            }
                        } label: {
                            HStack(spacing: 12) {
                                PersonaAvatarView(symbol: persona.avatarSymbol, photo: persona.avatar, size: 28)
                                Text(persona.name)
                                    .foregroundStyle(.primary)
                                Spacer()
                                Image(systemName: isAllowed ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(isAllowed ? Color.accentColor : Color.secondary)
                            }
                        }
                        .accessibilityIdentifier("incoming-role-\(persona.name)")
                    }
                }
            } header: {
                Text("允许来电的角色")
            } footer: {
                Text("仅被勾选的角色可以发起主动来电；取消勾选会自动取消该角色待执行的来电计划。")
            }

            if settings.mode == .fixed {
                Section("固定时间模式") {
                    Stepper(
                        value: Binding(
                            get: { settings.fixedHour },
                            set: { h in store.updateIncomingCallSettings { $0.fixedHour = max(0, min(23, h)) } }
                        ),
                        in: 0...23
                    ) {
                        HStack {
                            Text("固定小时")
                            Spacer()
                            Text(String(format: "%02d 时", settings.fixedHour))
                                .foregroundStyle(.secondary)
                        }
                    }

                    Stepper(
                        value: Binding(
                            get: { settings.fixedMinute },
                            set: { m in store.updateIncomingCallSettings { $0.fixedMinute = max(0, min(59, m)) } }
                        ),
                        in: 0...59,
                        step: 5
                    ) {
                        HStack {
                            Text("固定分钟")
                            Spacer()
                            Text(String(format: "%02d 分", settings.fixedMinute))
                                .foregroundStyle(.secondary)
                        }
                    }

                    Button {
                        _ = store.scheduleFixedIncomingCall()
                    } label: {
                        Label(
                            String(format: "保存并安排下一次固定来电（%02d:%02d）", settings.fixedHour, settings.fixedMinute),
                            systemImage: "calendar.badge.clock"
                        )
                    }
                    .accessibilityIdentifier("incoming-schedule-fixed-button")
                }
            }

            Section("时间与免打扰") {
                Stepper(
                    value: Binding(
                        get: { settings.allowedStartMinute },
                        set: { v in store.updateIncomingCallSettings { $0.allowedStartMinute = max(0, min(1439, v)) } }
                    ),
                    in: 0...1410,
                    step: 30
                ) {
                    HStack {
                        Text("允许来电开始")
                        Spacer()
                        Text(IncomingCallSettings.formatMinuteOfDay(settings.allowedStartMinute))
                            .foregroundStyle(.secondary)
                    }
                }

                Stepper(
                    value: Binding(
                        get: { settings.allowedEndMinute },
                        set: { v in store.updateIncomingCallSettings { $0.allowedEndMinute = max(0, min(1439, v)) } }
                    ),
                    in: 0...1410,
                    step: 30
                ) {
                    HStack {
                        Text("允许来电结束")
                        Spacer()
                        Text(IncomingCallSettings.formatMinuteOfDay(settings.allowedEndMinute))
                            .foregroundStyle(.secondary)
                    }
                }

                Stepper(
                    value: Binding(
                        get: { settings.quietStartMinute },
                        set: { v in store.updateIncomingCallSettings { $0.quietStartMinute = max(0, min(1439, v)) } }
                    ),
                    in: 0...1410,
                    step: 30
                ) {
                    HStack {
                        Text("免打扰开始")
                        Spacer()
                        Text(IncomingCallSettings.formatMinuteOfDay(settings.quietStartMinute))
                            .foregroundStyle(.secondary)
                    }
                }

                Stepper(
                    value: Binding(
                        get: { settings.quietEndMinute },
                        set: { v in store.updateIncomingCallSettings { $0.quietEndMinute = max(0, min(1439, v)) } }
                    ),
                    in: 0...1410,
                    step: 30
                ) {
                    HStack {
                        Text("免打扰结束")
                        Spacer()
                        Text(IncomingCallSettings.formatMinuteOfDay(settings.quietEndMinute))
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Section("AI 自动来电频率上限") {
                Stepper(
                    value: Binding(
                        get: { settings.maxPerDay },
                        set: { v in store.updateIncomingCallSettings { $0.maxPerDay = max(1, min(10, v)) } }
                    ),
                    in: 1...10
                ) {
                    HStack {
                        Text("每日上限")
                        Spacer()
                        Text("\(settings.maxPerDay) 次/天")
                            .foregroundStyle(.secondary)
                    }
                }

                Stepper(
                    value: Binding(
                        get: { settings.maxPerWeek },
                        set: { v in store.updateIncomingCallSettings { $0.maxPerWeek = max(1, min(30, v)) } }
                    ),
                    in: 1...30
                ) {
                    HStack {
                        Text("每周上限")
                        Spacer()
                        Text("\(settings.maxPerWeek) 次/周")
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Section {
                Toggle(
                    "允许云端模型规划来电时间",
                    isOn: Binding(
                        get: { settings.cloudDecisionEnabled },
                        set: { v in store.updateIncomingCallSettings { $0.cloudDecisionEnabled = v } }
                    )
                )
                .accessibilityIdentifier("incoming-cloud-toggle")

                Toggle(
                    "我已阅读并同意来电规划隐私说明",
                    isOn: Binding(
                        get: { settings.privacyAcknowledged },
                        set: { v in store.updateIncomingCallSettings { $0.privacyAcknowledged = v } }
                    )
                )
                .accessibilityIdentifier("incoming-privacy-toggle")

                TextField(
                    "给 AI 的近况备注（如：今晚 9 点后有空）",
                    text: Binding(
                        get: { settings.userNote },
                        set: { v in store.updateIncomingCallSettings { $0.userNote = v } }
                    )
                )
                .accessibilityIdentifier("incoming-user-note-field")

                Button {
                    guard !isRequestingAI else { return }
                    isRequestingAI = true
                    Task {
                        _ = await store.requestAIIncomingCallPlan()
                        isRequestingAI = false
                    }
                } label: {
                    HStack {
                        Label("让 AI 规划一次来电", systemImage: "sparkles")
                        if isRequestingAI {
                            Spacer()
                            ProgressView()
                        }
                    }
                }
                .disabled(isRequestingAI)
                .accessibilityIdentifier("incoming-request-ai-button")
            } header: {
                Text("云端 AI 与隐私")
            } footer: {
                Text("开启后仅发送所选角色名称、简介、时段规则与备注以生成 JSON 来电计划，不上传完整聊天隐私。")
            }

            Section {
                HStack {
                    Text("系统通知权限")
                    Spacer()
                    Text(notificationAuthStatus)
                        .foregroundStyle(.secondary)
                }
                Button("检测 / 请求通知权限") {
                    requestNotificationPermission()
                }
            } header: {
                Text("系统权限与降级")
            } footer: {
                Text("应用在前台时直接弹出全屏来电界面；在后台时通过本地定时通知提醒你点击接听。")
            }

            Section {
                if store.incomingCallPlans.isEmpty {
                    Text("暂无来电计划")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(store.incomingCallPlans.prefix(20)) { plan in
                        let roleName = store.visiblePersonas.first(where: { $0.id == plan.roleId })?.name ?? "已删除角色"
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text(roleName)
                                    .font(.headline)
                                Spacer()
                                Text(IncomingCallStatus.displayName(for: plan.status))
                                    .font(.caption.weight(.semibold))
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 3)
                                    .background(plan.isActive ? Color.accentColor.opacity(0.16) : Color.secondary.opacity(0.14))
                                    .clipShape(Capsule())
                            }
                            Text("计划时间：\(plan.scheduledDate.formatted(date: .abbreviated, time: .shortened))")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text("来源：\(IncomingCallSource.displayName(for: plan.source)) · 事由：\(plan.reason)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            if plan.isActive {
                                HStack(spacing: 12) {
                                    Button("立即响铃") {
                                        // Explicit user dialing bypasses unsolicited-call frequency caps.
                                        _ = store.arriveIncomingCall(planId: plan.planId, userInitiated: true)
                                    }
                                    .font(.caption.weight(.medium))
                                    .buttonStyle(.bordered)

                                    Button("取消计划", role: .destructive) {
                                        _ = store.cancelIncomingCallPlan(plan.planId)
                                    }
                                    .font(.caption.weight(.medium))
                                    .buttonStyle(.bordered)
                                }
                                .padding(.top, 2)
                            }
                        }
                        .padding(.vertical, 4)
                    }

                    if !store.activeIncomingCallPlans.isEmpty {
                        Button("取消全部待执行计划", role: .destructive) {
                            _ = store.clearAllIncomingCallPlans()
                        }
                        .accessibilityIdentifier("incoming-clear-plans-button")
                    }
                }
            } header: {
                Text("已安排的计划")
            }

            Section {
                Button {
                    store.previewIncomingCall()
                } label: {
                    Label("预览来电界面", systemImage: "phone.Wave.fill")
                }
                .accessibilityIdentifier("incoming-preview-button")
            } header: {
                Text("来电界面")
            } footer: {
                Text("预览仅展示全屏来电 UI，不会写入数据库、不会注册闹钟、也不会打开麦克风。")
            }
        }
        .navigationTitle("AI 主动来电")
        .onAppear {
            refreshNotificationStatus()
        }
    }

    private func refreshNotificationStatus() {
        #if canImport(UserNotifications) && os(iOS)
        Task { @MainActor in
            let settings = await UNUserNotificationCenter.current().notificationSettings()
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral: notificationAuthStatus = "已授权"
            case .denied: notificationAuthStatus = "已拒绝"
            case .notDetermined: notificationAuthStatus = "未请求"
            @unknown default: notificationAuthStatus = "未知"
            }
        }
        #endif
    }

    private func requestNotificationPermission() {
        #if canImport(UserNotifications) && os(iOS)
        Task { @MainActor in
            _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
            refreshNotificationStatus()
        }
        #endif
    }
}

struct IncomingCallOverlayView: View {
    @Bindable var store: ChatStore

    private var state: IncomingCallUiState {
        store.incomingCallState
    }

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    Color(red: 0.05, green: 0.07, blue: 0.14),
                    Color(red: 0.09, green: 0.15, blue: 0.27),
                    Color(red: 0.04, green: 0.05, blue: 0.10)
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            .ignoresSafeArea()

            VStack(spacing: 24) {
                VStack(spacing: 8) {
                    Text("Genn AI · AI 角色来电")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.white.opacity(0.72))

                    if state.isPreview {
                        Text("预览模式 · 不会开启麦克风或写入通话记录")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.yellow)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 4)
                            .background(.yellow.opacity(0.16), in: Capsule())
                            .accessibilityIdentifier("incoming-preview-badge")
                    }
                }
                .padding(.top, 14)

                Spacer()

                // Photos fill a single clean circular crop like iMessage / Telegram.
                // Keep the preview and the in-app fallback identical to the role avatar
                // used in chat; no oversized pulsing halos behind a small icon.
                Group {
                    if let roleID = state.roleId,
                       let role = store.visiblePersonas.first(where: { $0.id == roleID }) {
                        PersonaAvatarView(symbol: role.avatarSymbol, photo: role.avatar,
                                          size: 116, name: role.name)
                    } else {
                        PersonaAvatarView(symbol: state.avatarSymbol, size: 116,
                                          name: state.roleName)
                    }
                }
                .accessibilityLabel(state.roleName.isEmpty ? "AI 角色头像" : state.roleName)
                .padding(.bottom, 10)

                VStack(spacing: 10) {
                    Text(state.roleName.isEmpty ? "AI 角色" : state.roleName)
                        .font(.system(size: 30, weight: .bold))
                        .foregroundStyle(.white)
                        .accessibilityIdentifier("incoming-caller-name")

                    Text(state.reason.isEmpty ? "正在邀请你进行实时语音通话…" : state.reason)
                        .font(.body)
                        .foregroundStyle(.white.opacity(0.85))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 32)
                        .accessibilityIdentifier("incoming-call-reason")

                    if !state.source.isEmpty {
                        Text("来源：\(IncomingCallSource.displayName(for: state.source))")
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.55))
                    }
                }

                Spacer()

                if state.isPreview {
                    VStack(spacing: 16) {
                        HStack(spacing: 56) {
                            Button {
                                store.dismissIncomingCallPreview()
                            } label: {
                                VStack(spacing: 8) {
                                    Image(systemName: "phone.down.fill")
                                        .font(.title2.weight(.bold))
                                        .foregroundStyle(.white)
                                        .frame(width: 68, height: 68)
                                        .background(Color.red, in: Circle())
                                    Text("拒接")
                                        .font(.subheadline)
                                        .foregroundStyle(.white.opacity(0.9))
                                }
                            }
                            .accessibilityIdentifier("incoming-reject-button")

                            Button {
                                store.dismissIncomingCallPreview()
                            } label: {
                                VStack(spacing: 8) {
                                    Image(systemName: "phone.fill")
                                        .font(.title2.weight(.bold))
                                        .foregroundStyle(.white)
                                        .frame(width: 68, height: 68)
                                        .background(Color.green, in: Circle())
                                    Text("接听")
                                        .font(.subheadline)
                                        .foregroundStyle(.white.opacity(0.9))
                                }
                            }
                            .accessibilityIdentifier("incoming-answer-button")
                        }

                        Button {
                            store.dismissIncomingCallPreview()
                        } label: {
                            Text("结束预览")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 24)
                                .padding(.vertical, 10)
                                .background(.white.opacity(0.18), in: Capsule())
                        }
                        .accessibilityIdentifier("incoming-end-preview-button")
                    }
                    .padding(.bottom, 44)
                } else {
                    HStack(spacing: 64) {
                        Button {
                            _ = store.rejectIncomingCall()
                        } label: {
                            VStack(spacing: 10) {
                                Image(systemName: "phone.down.fill")
                                    .font(.title2.weight(.bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 72, height: 72)
                                    .background(Color.red, in: Circle())
                                Text("拒接")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.white)
                            }
                        }
                        .accessibilityIdentifier("incoming-reject-button")

                        Button {
                            _ = store.answerIncomingCall()
                        } label: {
                            VStack(spacing: 10) {
                                Image(systemName: "phone.fill")
                                    .font(.title2.weight(.bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 72, height: 72)
                                    .background(Color.green, in: Circle())
                                Text("接听")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.white)
                            }
                        }
                        .accessibilityIdentifier("incoming-answer-button")
                    }
                    .padding(.bottom, 52)
                }
            }
        }
    }
}
