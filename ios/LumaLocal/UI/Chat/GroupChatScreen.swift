import SwiftUI
import QuartzCore

struct GroupChatScreen: View {
    let store: ChatStore
    let id: GroupConversation.ID

    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(AppLanguageStore.self) private var l10n
    @State private var draft = ""
    @State private var targetedPersonaID: Persona.ID?
    @State private var showingMembers = false
    @State private var showingSearch = false
    @State private var pendingSearchResult: GroupChatMessage.ID?
    @State private var scrollToSearchResult: GroupChatMessage.ID?
    /// 群聊正文流式输出的触感节流时间。
    @State private var lastStreamHapticAt: CFTimeInterval = 0
    @FocusState private var draftFocused: Bool

    var body: some View {
        if let group = store.groupConversation(for: id) {
            let members = store.groupMembers(for: group)
            let isGenerating = store.generatingGroupFor == id
            let activeSpeaker = members.first { $0.id == store.generatingGroupSpeakerID }

            VStack(spacing: 0) {
                modeHeader(group: group, members: members)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(.bar)

                Divider()

                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 12) {
                            if group.messages.isEmpty && !isGenerating {
                                VStack(spacing: 8) {
                                    Image(systemName: "person.3.fill")
                                        .font(.largeTitle)
                                        .foregroundStyle(.secondary)
                                    Text(l10n.t("多角色群聊已就绪"))
                                        .font(.headline)
                                    Text(l10n.t("发送一条消息，体验成员按顺序接话或 @指定角色 单独回应。"))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .multilineTextAlignment(.center)
                                        .padding(.horizontal, 24)
                                }
                                .padding(.vertical, 48)
                            }

                            ForEach(group.messages) { msg in
                                GroupMessageRow(
                                    message: msg,
                                    speaker: members.first { $0.id == msg.personaID }
                                        ?? store.visiblePersonas.first { $0.id == msg.personaID },
                                    showProviderThinking: store.showProviderThinking,
                                    onCopy: { UIPasteboard.general.string = msg.text },
                                    onDelete: { _ = store.deleteGroupMessage(msg.id, in: id) }
                                )
                                .id(msg.id)
                            }

                            if isGenerating, let speaker = activeSpeaker {
                                GroupStreamingBubble(
                                    speaker: speaker,
                                    partialReply: store.partialGroupReply,
                                    partialThinking: store.partialGroupThinking,
                                    provider: store.partialGroupThinkingProvider,
                                    showProviderThinking: store.showProviderThinking
                                )
                            }

                            Color.clear
                                .frame(height: 1)
                                .id("group-bottom")
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                    }
                    .onChange(of: scrollToSearchResult) { _, target in
                        guard let target else { return }
                        withAnimation(.easeInOut(duration: 0.25)) {
                            proxy.scrollTo(target, anchor: .center)
                        }
                    }
                    .onChange(of: group.messages.count) { _, _ in
                        withAnimation { proxy.scrollTo("group-bottom", anchor: .bottom) }
                    }
                    .onChange(of: store.partialGroupReply) { _, text in
                        streamHapticTick(text)
                        proxy.scrollTo("group-bottom", anchor: .bottom)
                    }
                }

                if let last = group.messages.last,
                   (last.failed || last.stoppedEarly),
                   !isGenerating {
                    HStack(spacing: 10) {
                        Label(
                            last.failed ? l10n.t("上一位角色回复失败") : l10n.t("群聊回复已暂停"),
                            systemImage: "exclamationmark.triangle"
                        )
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        Spacer()
                        Button(l10n.t("重试该角色")) {
                            _ = store.retryLastGroupTurn(in: id, deepThinking: store.deepThinking)
                        }
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        .accessibilityIdentifier("group-retry-last")
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)
                    .background(Color(uiColor: .secondarySystemBackground))
                }

                Divider()
                groupComposer(group: group, members: members, isGenerating: isGenerating)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(.bar)
            }
            .navigationTitle(group.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar(.hidden, for: .tabBar)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showingSearch = true
                    } label: {
                        Label("搜索群聊消息", systemImage: "magnifyingglass")
                    }
                    .accessibilityIdentifier("group-search-messages")
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showingMembers = true
                    } label: {
                        Label(l10n.t("成员管理"), systemImage: "person.3")
                    }
                    .accessibilityIdentifier("group-members-button")
                }
            }
            .sheet(isPresented: $showingMembers) {
                GroupMembersEditorSheet(store: store, group: group)
            }
            .sheet(isPresented: $showingSearch, onDismiss: {
                if let target = pendingSearchResult {
                    scrollToSearchResult = nil
                    scrollToSearchResult = target
                    pendingSearchResult = nil
                }
            }) {
                GroupMessageSearchSheet(messages: group.messages) { messageID in
                    pendingSearchResult = messageID
                    showingSearch = false
                }
            }
            // 群聊按成员逐个生成，每次开始/结束都给轻触感。
            .onChange(of: isGenerating) { _, generating in
                LumaHaptics.impact(generating ? .medium : .soft)
            }
        } else {
            ContentUnavailableView(
                l10n.t("群聊不存在"),
                systemImage: "bubble.left.and.exclamationmark.bubble.right"
            )
            .onAppear { dismiss() }
        }
    }

    /// 群聊正文流式输出时的高频轻触；思考链不触发。
    private func streamHapticTick(_ text: String) {
        guard scenePhase == .active,
              store.generatingGroupFor == id,
              !text.isEmpty else { return }
        let now = CACurrentMediaTime()
        guard now - lastStreamHapticAt >= 0.11 else { return }
        lastStreamHapticAt = now
        LumaHaptics.streamTick()
    }

    private func modeHeader(group: GroupConversation, members: [Persona]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Picker(l10n.t("回复模式"), selection: Binding(
                get: { group.replyMode },
                set: { _ = store.setGroupReplyMode($0, in: id) }
            )) {
                Text(l10n.t("依次轮流")).tag(GroupReplyMode.sequential)
                Text(l10n.t("指定 @角色")).tag(GroupReplyMode.targeted)
            }
            .pickerStyle(.segmented)
            .accessibilityIdentifier("group-mode-picker")

            if group.replyMode == .targeted, !members.isEmpty {
                let effectiveTargetID = members.contains(where: { $0.id == targetedPersonaID })
                    ? targetedPersonaID : members.first?.id
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        Text(l10n.t("指定发言："))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        ForEach(members) { member in
                            let selected = effectiveTargetID == member.id
                            Button {
                                targetedPersonaID = member.id
                            } label: {
                                HStack(spacing: 4) {
                                    PersonaAvatarView(symbol: member.avatarSymbol, photo: member.avatar, size: 18)
                                    Text("@\(member.name)")
                                        .font(.caption.weight(selected ? .semibold : .regular))
                                }
                            }
                            .buttonStyle(.borderedProminent)
                            .buttonBorderShape(.capsule)
                            .tint(selected ? .accentColor : Color(uiColor: .tertiarySystemFill))
                            .foregroundStyle(selected ? .white : .primary)
                            .controlSize(.small)
                        }
                    }
                }
            }
        }
    }

    private func groupComposer(group: GroupConversation, members: [Persona], isGenerating: Bool) -> some View {
        let trimmed = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        return VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .bottom, spacing: 8) {
                Menu {
                    ForEach(members) { member in
                        Button("@\(member.name)") {
                            targetedPersonaID = member.id
                            if !draft.contains("@\(member.name)") {
                                let sep = draft.isEmpty || draft.hasSuffix(" ") ? "" : " "
                                draft += "\(sep)@\(member.name) "
                            }
                            _ = store.setGroupReplyMode(.targeted, in: id)
                            draftFocused = true
                        }
                    }
                } label: {
                    Text("@")
                        .font(.headline.weight(.semibold))
                        .frame(width: 38, height: 38)
                        .modifier(ChatControlSurface(interactive: true))
                }
                .disabled(members.isEmpty || isGenerating)
                .accessibilityIdentifier("group-mention-menu")

                HStack(alignment: .bottom, spacing: 0) {
                    TextField(
                        l10n.t("对群聊说点什么…"),
                        text: $draft,
                        prompt: Text(l10n.t("对群聊说点什么…")).foregroundColor(Color(uiColor: .secondaryLabel)),
                        axis: .vertical
                    )
                    .focused($draftFocused)
                    .lineLimit(1...5)
                    .padding(.leading, 14)
                    .padding(.trailing, 8)
                    .padding(.vertical, 9)
                    .frame(minHeight: 44)
                    .accessibilityIdentifier("group-draft-field")

                    if isGenerating || !trimmed.isEmpty {
                        Button {
                            if isGenerating {
                                store.stop()
                                draftFocused = false
                            } else {
                                let chosenTarget: Persona.ID?
                                if group.replyMode == .targeted {
                                    chosenTarget = targetedPersonaID
                                } else {
                                    chosenTarget = nil
                                }
                                let sending = draft
                                if store.sendGroupMessage(
                                    sending,
                                    targetPersonaID: chosenTarget,
                                    in: id,
                                    deepThinking: store.deepThinking
                                ) {
                                    draft = ""
                                }
                            }
                        } label: {
                            Image(systemName: isGenerating ? "stop.fill" : "arrow.up")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(isGenerating ? Color(uiColor: .systemBackground) : .white)
                                .frame(width: 34, height: 34)
                                .background(isGenerating ? Color(uiColor: .label) : MessageBubbleStyle.outgoingColor,
                                            in: Circle())
                                .frame(width: 44, height: 44)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(isGenerating ? l10n.t("停止生成") : l10n.t("发送消息"))
                        .accessibilityIdentifier(isGenerating ? "group-stop-button" : "group-send-button")
                    }
                }
                .modifier(ChatControlSurface())
            }
            if isGenerating,
               let activeID = store.generatingGroupSpeakerID,
               let activeName = members.first(where: { $0.id == activeID })?.name {
                Text(store.isStopping ? l10n.t("正在停止…") : l10n.format("正在由「%@」接续回复…", activeName))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
    }
}


private struct GroupMessageSearchSheet: View {
    let messages: [GroupChatMessage]
    let onSelect: (GroupChatMessage.ID) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    private var matches: [GroupChatMessage] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return [] }
        return Array(messages.reversed().lazy.filter {
            $0.text.localizedCaseInsensitiveContains(term)
                || ($0.speakerName?.localizedCaseInsensitiveContains(term) ?? false)
        }.prefix(100))
    }

    var body: some View {
        NavigationStack {
            List {
                if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    ContentUnavailableView("搜索群聊记录", systemImage: "magnifyingglass",
                                           description: Text("输入文字查找群聊中的历史消息。"))
                } else if matches.isEmpty {
                    ContentUnavailableView.search(text: query)
                } else {
                    ForEach(matches) { message in
                        Button {
                            onSelect(message.id)
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(message.senderKind == .user ? "我" : (message.speakerName ?? "角色"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Text(message.text)
                                    .lineLimit(4)
                                    .foregroundStyle(.primary)
                                Text(message.createdAt, format: .dateTime.year().month().day().hour().minute())
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .searchable(text: $query, prompt: "搜索群聊消息")
            .navigationTitle("搜索群聊消息")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

private struct GroupMessageRow: View {
    let message: GroupChatMessage
    let speaker: Persona?
    let showProviderThinking: Bool
    let onCopy: () -> Void
    let onDelete: () -> Void

    @Environment(AppLanguageStore.self) private var l10n
    @Environment(ChatWallpaperStore.self) private var wallpaper

    var body: some View {
        let isUser = message.senderKind == .user
        let isWeChat = wallpaper.settings.avatarStyle == .wechat
        HStack(alignment: .top, spacing: isWeChat ? 6 : 8) {
            if isUser {
                Spacer(minLength: 48)
            } else {
                PersonaAvatarView(
                    symbol: speaker?.avatarSymbol ?? "person.crop.circle",
                    photo: speaker?.avatar,
                    size: isWeChat ? 44 : 42,
                    name: speaker?.name ?? message.speakerName,
                    cornerRadius: isWeChat ? 7 : nil
                )
            }

            VStack(alignment: isUser ? .trailing : .leading, spacing: 4) {
                if !isUser {
                    Text(speaker?.name ?? message.speakerName ?? l10n.t("成员"))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }

                VStack(alignment: .leading, spacing: 6) {
                    if !isUser, showProviderThinking,
                       let provider = message.thinkingProvider,
                       let thinking = message.thinking, !thinking.isEmpty {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(l10n.t(provider.title))
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.secondary)
                            Text(thinking)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .padding(8)
                        .background(Color.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 8))
                    }

                    Text(message.text)
                        .font(.body)
                        .foregroundStyle(
                            isUser
                                ? (isWeChat ? MessageBubbleStyle.wechatOutgoingTextColor : .white)
                                : (message.failed ? Color.red : .primary)
                        )
                        .textSelection(.enabled)
                }
                .padding(.leading, isWeChat ? (isUser ? 12 : 18) : 12)
                .padding(.trailing, isWeChat ? (isUser ? 18 : 12) : 12)
                .padding(.vertical, isWeChat ? 9 : 8)
                .background {
                    if isWeChat {
                        WeChatBubbleShape(tailAtTrailingEdge: isUser)
                            .fill(
                                isUser
                                    ? AnyShapeStyle(MessageBubbleStyle.wechatOutgoingColor)
                                    : MessageBubbleStyle.wechatIncomingFill(floating: false)
                            )
                    } else {
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(
                                isUser
                                    ? AnyShapeStyle(MessageBubbleStyle.outgoingColor)
                                    : AnyShapeStyle(Color(uiColor: .secondarySystemGroupedBackground))
                            )
                    }
                }
                .contextMenu {
                    Button(l10n.t("复制"), systemImage: "doc.on.doc", action: onCopy)
                    Button(l10n.t("删除"), systemImage: "trash", role: .destructive, action: onDelete)
                }

                if message.stoppedEarly {
                    Text(l10n.t("已停止生成"))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }

            if !isUser {
                Spacer(minLength: 36)
            }
        }
    }
}

private struct GroupStreamingBubble: View {
    let speaker: Persona
    let partialReply: String
    let partialThinking: String
    let provider: DisplayedThinkingProvider?
    let showProviderThinking: Bool

    @Environment(ChatWallpaperStore.self) private var wallpaper

    var body: some View {
        let isWeChat = wallpaper.settings.avatarStyle == .wechat
        HStack(alignment: .top, spacing: isWeChat ? 6 : 8) {
            PersonaAvatarView(
                symbol: speaker.avatarSymbol,
                photo: speaker.avatar,
                size: isWeChat ? 44 : 42,
                name: speaker.name,
                cornerRadius: isWeChat ? 7 : nil
            )
            VStack(alignment: .leading, spacing: 4) {
                Text(speaker.name)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                VStack(alignment: .leading, spacing: 6) {
                    if showProviderThinking, !partialThinking.isEmpty {
                        Text(partialThinking)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    if partialReply.isEmpty {
                        ProgressView().controlSize(.small)
                    } else {
                        Text(partialReply)
                            .font(.body)
                    }
                }
                .padding(.leading, isWeChat ? 18 : 12)
                .padding(.trailing, 12)
                .padding(.vertical, 9)
                .background {
                    if isWeChat {
                        WeChatBubbleShape(tailAtTrailingEdge: false)
                            .fill(MessageBubbleStyle.wechatIncomingFill(floating: false))
                    } else {
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(Color(uiColor: .secondarySystemGroupedBackground))
                    }
                }
            }
            Spacer(minLength: 36)
        }
    }
}

struct GroupChatCreateSheet: View {
    let store: ChatStore
    let onCreated: (GroupConversation.ID) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var title = ""
    @State private var selectedIDs: [Persona.ID] = []

    var body: some View {
        let canCreate = selectedIDs.count >= GroupChatPolicy.minimumMembers
        NavigationStack {
            Form {
                Section(l10n.t("群聊信息")) {
                    TextField(l10n.t("群聊名称（留空自动生成）"), text: $title)
                        .accessibilityIdentifier("group-create-title")
                }

                Section {
                    ForEach(store.visiblePersonas) { persona in
                        let included = selectedIDs.contains(persona.id)
                        Button {
                            if included {
                                selectedIDs.removeAll { $0 == persona.id }
                            } else if selectedIDs.count < GroupChatPolicy.maximumMembers {
                                selectedIDs.append(persona.id)
                            }
                        } label: {
                            HStack(spacing: 10) {
                                PersonaAvatarView(symbol: persona.avatarSymbol, photo: persona.avatar, size: 34, name: persona.name)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(persona.name).foregroundStyle(.primary)
                                    Text(store.modelStatusText(for: persona))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Image(systemName: included ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(included ? Color.accentColor : Color.secondary)
                            }
                        }
                        .accessibilityIdentifier("group-member-toggle-\(persona.id.uuidString)")
                    }
                } header: {
                    Text(l10n.format("参与角色（已选 %d 位）", selectedIDs.count))
                } footer: {
                    Text(l10n.t("至少选择 2 位角色才可组建多角色群聊；依次轮流模式将按选择顺序发言。"))
                }
            }
            .navigationTitle(l10n.t("新建群聊"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("创建群聊")) {
                        if let createdID = store.createGroupConversation(title: title, personaIDs: selectedIDs) {
                            dismiss()
                            onCreated(createdID)
                        }
                    }
                    .disabled(!canCreate)
                    .accessibilityIdentifier("group-create-confirm")
                }
            }
        }
    }
}

private struct GroupMembersEditorSheet: View {
    let store: ChatStore
    let group: GroupConversation

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var title: String
    @State private var selectedIDs: [Persona.ID]

    init(store: ChatStore, group: GroupConversation) {
        self.store = store
        self.group = group
        _title = State(initialValue: group.title)
        _selectedIDs = State(initialValue: group.personaIDs)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(l10n.t("群聊信息")) {
                    TextField(l10n.t("群聊名称（留空自动生成）"), text: $title)
                }
                Section {
                    ForEach(store.visiblePersonas) { persona in
                        let included = selectedIDs.contains(persona.id)
                        Button {
                            if included {
                                if selectedIDs.count > GroupChatPolicy.minimumMembers {
                                    selectedIDs.removeAll { $0 == persona.id }
                                }
                            } else if selectedIDs.count < GroupChatPolicy.maximumMembers {
                                selectedIDs.append(persona.id)
                            }
                        } label: {
                            HStack(spacing: 10) {
                                PersonaAvatarView(symbol: persona.avatarSymbol, photo: persona.avatar, size: 32, name: persona.name)
                                Text(persona.name).foregroundStyle(.primary)
                                Spacer()
                                Image(systemName: included ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(included ? Color.accentColor : Color.secondary)
                            }
                        }
                    }
                } header: {
                    Text(l10n.format("参与角色（已选 %d 位）", selectedIDs.count))
                } footer: {
                    Text(l10n.t("至少保留 2 位角色。"))
                }
            }
            .navigationTitle(l10n.t("成员管理"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        if store.updateGroupMembers(selectedIDs, title: title, in: group.id) {
                            dismiss()
                        }
                    }
                    .disabled(selectedIDs.count < GroupChatPolicy.minimumMembers)
                }
            }
        }
    }
}
