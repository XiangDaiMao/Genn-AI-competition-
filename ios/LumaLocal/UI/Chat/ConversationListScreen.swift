import SwiftUI

struct ConversationListScreen: View {
    let store: ChatStore
    @Binding var path: [Conversation.ID]

    @Environment(AppLanguageStore.self) private var l10n
    @AppStorage(DivinationScreen.hidePreferenceKey) private var hideDivination = false
    @State private var query = ""
    @State private var settledQuery = ""
    @State private var personaFilter: Persona.ID?
    @State private var confirmingClearAll = false
    @State private var showingCreateGroup = false
    @Binding private var createdGroupID: GroupConversation.ID?

    init(store: ChatStore, path: Binding<[Conversation.ID]>,
         groupRoute: Binding<GroupConversation.ID?> = .constant(nil)) {
        self.store = store
        self._path = path
        self._createdGroupID = groupRoute
    }

    var body: some View {
        let conversations = filteredConversations
        let groups = filteredGroups
        let pinnedConversations = conversations.filter { $0.isPinned == true }
        let regularConversations = conversations.filter { $0.isPinned != true }
        let pinnedGroups = groups.filter { $0.isPinned == true }
        let regularGroups = groups.filter { $0.isPinned != true }
        List {
            Section {
                modelStatus
                    .listRowSeparator(.hidden)
                if store.visiblePersonas.count > 1 {
                    roleFilters
                        .listRowSeparator(.hidden)
                }
            }
            .listRowBackground(Color.clear)

            // 竞赛版隐藏多角色群聊入口（Edition.groupChatEnabled），群聊页面与数据保留。
            if Edition.groupChatEnabled, groups.isEmpty, query.isEmpty,
               store.visiblePersonas.count >= GroupChatPolicy.minimumMembers {
                Section(l10n.t("多角色群聊")) {
                    Button {
                        showingCreateGroup = true
                    } label: {
                        Label(l10n.t("新建群聊"), systemImage: "person.3.fill")
                            .foregroundStyle(Color.accentColor)
                    }
                    .accessibilityIdentifier("new-group-conversation-entry")
                }
            }

            if !pinnedGroups.isEmpty || !pinnedConversations.isEmpty {
                Section(l10n.t("置顶会话")) {
                    ForEach(pinnedGroups) { group in
                        groupEntry(group)
                    }
                    ForEach(pinnedConversations) { conversation in
                        conversationEntry(conversation)
                    }
                }
            }

            if !regularGroups.isEmpty {
                Section(l10n.t("多角色群聊")) {
                    ForEach(regularGroups) { group in
                        groupEntry(group)
                    }
                }
            }

            ForEach(regularConversations) { conversation in
                conversationEntry(conversation)
            }
            if conversations.isEmpty && groups.isEmpty {
                emptyState
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain)
        .safeAreaPadding(.bottom, 110)
        .scrollDismissesKeyboard(.interactively)
        .scrollContentBackground(.hidden)
        .background(Color(uiColor: .systemBackground))
        .navigationTitle(l10n.t("信息"))
        .navigationBarTitleDisplayMode(.large)
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: l10n.t("搜索聊天内容、标题或角色"))
        .task(id: query) {
            // Clear immediately, while nonempty keywords are debounced to
            // reduce repeated O(total message size) scans during typing.
            if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                settledQuery = ""
                return
            }
            do { try await Task.sleep(for: .milliseconds(180)) }
            catch { return }
            guard !Task.isCancelled else { return }
            settledQuery = query
        }
        .toolbar {
            if !hideDivination && Edition.divinationEnabled {
                ToolbarItem(placement: .topBarLeading) {
                    NavigationLink {
                        DivinationScreen()
                    } label: {
                        Label(l10n.t("占卜"), systemImage: "sparkle")
                    }
                    .accessibilityIdentifier("chat-home-divination")
                }
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                if Edition.groupChatEnabled && store.visiblePersonas.count >= GroupChatPolicy.minimumMembers {
                    Button {
                        showingCreateGroup = true
                    } label: {
                        Image(systemName: "person.3.fill")
                    }
                    .accessibilityLabel(l10n.t("新建群聊"))
                    .accessibilityIdentifier("new-group-conversation-quick")
                }
                Menu {
                    ForEach(store.visiblePersonas) { persona in
                        Button(persona.name) {
                            if let newID = store.createConversation(with: persona) {
                                path.append(newID)
                            }
                        }
                    }
                    if Edition.groupChatEnabled {
                        Divider()
                        Button(l10n.t("新建群聊"), systemImage: "person.3") {
                            showingCreateGroup = true
                        }
                        .disabled(store.visiblePersonas.count < GroupChatPolicy.minimumMembers)
                        .accessibilityIdentifier("new-group-conversation")
                    }
                    Divider()
                    Button(l10n.t("清空全部对话"), role: .destructive) {
                        confirmingClearAll = true
                    }
                    .accessibilityIdentifier("clear-all-conversations")
                } label: {
                    Label(l10n.t("新对话"), systemImage: "square.and.pencil")
                }
                .accessibilityIdentifier("new-conversation")
            }
        }
        .sheet(isPresented: $showingCreateGroup) {
            GroupChatCreateSheet(store: store) { createdID in
                createdGroupID = createdID
            }
        }
        .navigationDestination(item: $createdGroupID) { gid in
            GroupChatScreen(store: store, id: gid)
        }
        .confirmationDialog(l10n.t("删除全部聊天记录？"), isPresented: $confirmingClearAll,
                            titleVisibility: .visible) {
            Button(l10n.t("删除全部"), role: .destructive) {
                _ = store.clearAllConversations()
                path.removeAll()
            }
            Button(l10n.t("取消"), role: .cancel) {}
        } message: {
            Text(l10n.t("所有会话与消息都会从这台设备上永久删除。"))
        }
    }

    @ViewBuilder
    private func groupEntry(_ group: GroupConversation) -> some View {
        let members = store.groupMembers(for: group)
        NavigationLink {
            GroupChatScreen(store: store, id: group.id)
        } label: {
            GroupConversationRow(group: group, members: members)
        }
        .contextMenu {
            let pinned = group.isPinned == true
            Button {
                _ = store.setGroupPinned(group.id, pinned: !pinned)
            } label: {
                Label(l10n.t(pinned ? "取消置顶" : "置顶"), systemImage: pinned ? "pin.slash" : "pin")
            }
            Button(role: .destructive) {
                _ = store.deleteGroupConversation(group.id)
            } label: {
                Label(l10n.t("删除"), systemImage: "trash")
            }
        }
        .swipeActions(edge: .leading, allowsFullSwipe: false) {
            Button {
                _ = store.setGroupPinned(group.id, pinned: group.isPinned != true)
            } label: {
                Label(l10n.t(group.isPinned == true ? "取消置顶" : "置顶"),
                      systemImage: group.isPinned == true ? "pin.slash" : "pin.fill")
            }
            .tint(.orange)
            .accessibilityIdentifier("pin-group-\(group.id.uuidString)")
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                _ = store.deleteGroupConversation(group.id)
            } label: {
                Label(l10n.t("删除"), systemImage: "trash")
            }
        }
        .listRowBackground(Color.clear)
    }

    @ViewBuilder
    private func conversationEntry(_ conversation: Conversation) -> some View {
        let persona = store.persona(for: conversation)
        NavigationLink(value: conversation.id) {
            ConversationRow(conversation: conversation, persona: persona,
                            personaIsDeleted: store.personaIsDeleted(for: conversation))
        }
        .contextMenu {
            let pinned = conversation.isPinned == true
            let unread = conversation.isUnread == true
            Button {
                store.setConversationPinned(conversation.id, pinned: !pinned)
            } label: {
                Label(l10n.t(pinned ? "取消置顶" : "置顶"), systemImage: pinned ? "pin.slash" : "pin")
            }
            Button {
                store.setConversationRead(conversation.id, read: !unread)
            } label: {
                Label(l10n.t(unread ? "标记为已读" : "标记为未读"),
                      systemImage: unread ? "envelope.open" : "envelope.badge")
            }
            Button(role: .destructive) {
                _ = store.deleteConversation(conversation.id)
            } label: {
                Label(l10n.t("删除"), systemImage: "trash")
            }
        }
        .swipeActions(edge: .leading, allowsFullSwipe: false) {
            Button {
                store.setConversationPinned(conversation.id, pinned: conversation.isPinned != true)
            } label: {
                Label(l10n.t(conversation.isPinned == true ? "取消置顶" : "置顶"),
                      systemImage: conversation.isPinned == true ? "pin.slash" : "pin.fill")
            }
            .tint(.orange)
            .accessibilityIdentifier("pin-conversation-\(conversation.id.uuidString)")
            if conversation.isUnread == true {
                Button {
                    store.setConversationRead(conversation.id, read: true)
                } label: {
                    Label(l10n.t("标记为已读"), systemImage: "envelope.open")
                }
                .tint(.blue)
            }
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                _ = store.deleteConversation(conversation.id)
            } label: {
                Label(l10n.t("删除"), systemImage: "trash")
            }
            .accessibilityIdentifier("delete-conversation-\(conversation.id.uuidString)")
        }
        .listRowBackground(Color.clear)
    }

    private var modelStatus: some View {
        let name: String
        let symbol: String
        let available: Bool
        switch store.replyTarget(for: nil) {
        case .local(let model):
            name = model.map { "\(l10n.t("本地模型")) · \($0.name)" } ?? l10n.t("本地模型不可用")
            symbol = "cpu"
            available = model != nil
        case .cloud(let connection):
            name = connection.map { "\(l10n.t("云端")) · \($0.name)" } ?? l10n.t("云端连接不可用")
            symbol = "cloud"
            available = connection.map { store.connectionIsUsable($0.id) } == true
        case .appleIntelligence:
            name = l10n.t("Apple 智能")
            symbol = "sparkles"
            available = (try? AppleIntelligenceChat.checkAvailability()) != nil
        case .unavailable:
            name = l10n.t("角色专属模型不可用")
            symbol = "exclamationmark.circle"
            available = false
        }
        return Menu {
            Button(l10n.t("本地模型"), systemImage: "cpu") { store.selectReplySource(.local) }
            Button(l10n.t("云端模型"), systemImage: "cloud") { store.selectReplySource(.cloud) }
            if #available(iOS 26.0, *) {
                Button(l10n.t("Apple 智能"), systemImage: "sparkles") { store.selectReplySource(.appleIntelligence) }
            }
        } label: {
            HStack(spacing: 8) {
                Image(systemName: symbol)
                    .foregroundStyle(available ? Color.accentColor : Color.secondary)
                Text(name).foregroundStyle(Color.secondary)
                Spacer()
                Image(systemName: "chevron.down").foregroundStyle(.tertiary)
            }
            .font(.subheadline)
            .contentShape(Rectangle())
        }
        .accessibilityLabel(l10n.t("当前回复来源"))
        .accessibilityValue(name)
        .accessibilityIdentifier("home-reply-source")
        .disabled(store.generatingFor != nil || store.generatingStandalone)
    }

    private var roleFilters: some View {
        ScrollView(.horizontal) {
            HStack {
                filterButton(l10n.t("全部"), id: nil)
                ForEach(store.visiblePersonas) { persona in
                    filterButton(persona.name, id: persona.id)
                }
            }
        }
        .scrollIndicators(.hidden)
        .accessibilityIdentifier("conversation-filter")
    }

    private func filterButton(_ title: String, id: Persona.ID?) -> some View {
        let selected = id == activePersonaFilter
        return Button(title) { personaFilter = id }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
            .tint(selected ? Color.accentColor : .secondary)
            .accessibilityAddTraits(selected ? .isSelected : [])
    }

    @ViewBuilder
    private var emptyState: some View {
        if store.visibleConversations.isEmpty {
            ContentUnavailableView(
                l10n.t("还没有对话"), systemImage: "bubble.left",
                description: Text(l10n.t("点右上角选择角色，开启一段新对话。"))
            )
        } else {
            ContentUnavailableView(
                l10n.t("没有找到相关信息"), systemImage: "magnifyingglass",
                description: Text(l10n.t("试试其他关键词"))
            )
        }
    }

    /// 已删除角色的筛选回退到「全部」，避免筛选后列表永远为空。
    private var activePersonaFilter: Persona.ID? {
        guard let personaFilter,
              store.visiblePersonas.contains(where: { $0.id == personaFilter }) else { return nil }
        return personaFilter
    }

    private var filteredConversations: [Conversation] {
        let filter = activePersonaFilter
        return store.visibleConversations.filter { conversation in
            (filter == nil || conversation.personaID == filter)
                && ConversationSearch.matches(conversation,
                                              personaName: store.persona(for: conversation).name,
                                              query: settledQuery)
        }
    }

    private var filteredGroups: [GroupConversation] {
        // 竞赛版隐藏多角色群聊入口：已有群聊数据保留，但不在列表展示。
        guard Edition.groupChatEnabled else { return [] }
        let filter = activePersonaFilter
        let q = settledQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return store.visibleGroupConversations.filter { group in
            let matchesRole = filter == nil || (filter.map { group.personaIDs.contains($0) } ?? true)
            guard matchesRole else { return false }
            guard !q.isEmpty else { return true }
            let memberNames = store.groupMembers(for: group).map(\.name).joined(separator: " ")
            return group.title.localizedCaseInsensitiveContains(q)
                || group.previewText.localizedCaseInsensitiveContains(q)
                || memberNames.localizedCaseInsensitiveContains(q)
                || group.messages.contains(where: { $0.text.localizedCaseInsensitiveContains(q) })
                || memberNames.lowercased().contains(q)
        }
    }
}

private struct GroupConversationRow: View {
    let group: GroupConversation
    let members: [Persona]
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        HStack(spacing: 12) {
            ZStack(alignment: .bottomTrailing) {
                PersonaAvatarView(
                    symbol: members.first?.avatarSymbol ?? "person.3",
                    photo: members.first?.avatar,
                    size: 44,
                    name: members.first?.name
                )
                if members.count > 1 {
                    PersonaAvatarView(
                        symbol: members[1].avatarSymbol,
                        photo: members[1].avatar,
                        size: 24,
                        name: members[1].name
                    )
                    .overlay(Circle().stroke(Color(uiColor: .systemBackground), lineWidth: 2))
                    .offset(x: 4, y: 4)
                }
            }
            .frame(width: 48, height: 48)

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    if group.isPinned == true {
                        Image(systemName: "pin.fill")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Text(group.title)
                        .font(.headline)
                        .lineLimit(1)
                    Text("\(members.count)")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Color.secondary.opacity(0.15), in: Capsule())
                    Spacer(minLength: 4)
                    Text(group.updatedAt.formatted(.relative(presentation: .numeric)))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Text(group.previewText)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
        }
    }
}

/// 单行会话：角色、最近活动时间与消息预览。
///
/// 角色名保持为独立 `Text`（XCUITest 用 `app.staticTexts[roleName]` 定位会话行）。
/// D9：角色已被删除时副标题显示「角色已删除」，不再静默展示回退的 Luma 名字；
/// 会话本身与聊天记录保留（对齐 Android「角色被删除后聊天记录不做删除」）。
private struct ConversationRow: View {
    let conversation: Conversation
    let persona: Persona
    let personaIsDeleted: Bool

    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        HStack(spacing: 12) {
            // 行首角色照片（40pt）：无照片/加载失败自动回退 SF Symbol。
            PersonaAvatarView(symbol: persona.avatarSymbol, photo: persona.avatar, size: 48, name: persona.name)
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    if conversation.isUnread == true {
                        Image(systemName: "circle.fill")
                            .font(.caption2)
                            .foregroundStyle(.blue)
                            .accessibilityLabel(l10n.t("未读"))
                    }
                    if conversation.isPinned == true {
                        Image(systemName: "pin.fill")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .accessibilityLabel(l10n.t("已置顶"))
                    }
                    Text(personaIsDeleted ? l10n.t("角色已删除") : persona.name)
                        .font(.headline)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    Text(conversation.relativeTimeText())
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                if !conversation.messages.isEmpty, conversation.title != conversation.previewText {
                    Text(conversation.title)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Text(conversation.previewText)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
        }
    }
}
