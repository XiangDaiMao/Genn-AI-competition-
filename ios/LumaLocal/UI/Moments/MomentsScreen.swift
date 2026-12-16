import SwiftUI
import Foundation

/// 当前身份的朋友圈时间线。
struct MomentsScreen: View {
    let moments: MomentsStore
    let store: ChatStore
    let identity: Identity
    @Environment(AppLanguageStore.self) private var l10n
    private enum Destination: Hashable { case backup }

    @State private var destination: Destination?
    @State private var commentingOn: Moment?
    @State private var deletingMomentID: Moment.ID?
    @State private var showingComposer = false

    private var visibleMoments: [Moment] {
        moments.visible(for: store.activeIdentityID)
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    Label(l10n.format("当前身份：%@", identity.name), systemImage: "person.crop.circle")
                        .font(.subheadline.weight(.semibold))
                    Text(l10n.t("仅保存在本机 · AI 角色内容为虚构"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .listRowBackground(LumaListSurface())

            if visibleMoments.isEmpty {
                ContentUnavailableView(l10n.t("还没有动态"), systemImage: "photo",
                                       description: Text(l10n.t("点 + 发表动态，或邀请角色发一条。")))
                    .listRowBackground(Color.clear)
            } else {
                posts
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaPadding(.bottom, 100)
        .lumaListBackdrop()
        .accessibilityIdentifier("moments-list")
        .navigationTitle(l10n.t("朋友圈"))
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Menu {
                    Button(l10n.t("备份与恢复"), systemImage: "archivebox") { destination = .backup }
                } label: {
                    Label(l10n.t("更多"), systemImage: "ellipsis")
                }
                .accessibilityIdentifier("moments-more")
                NavigationLink {
                    MomentGenerationScreen(moments: moments, store: store, identity: identity)
                } label: {
                    Label(l10n.t("角色发动态"), systemImage: "sparkles")
                }
                Button(l10n.t("发表动态"), systemImage: "plus") { showingComposer = true }
                    .accessibilityIdentifier("moments-compose")
            }
        }
        .navigationDestination(item: $destination) { page in
            switch page {
            case .backup: MomentBackupScreen(moments: moments, store: store, identity: identity)
            }
        }
        .sheet(isPresented: $showingComposer) {
            NavigationStack {
                MomentComposer(moments: moments, store: store) {
                    showingComposer = false
                } onCancel: {
                    showingComposer = false
                }
                .navigationTitle(l10n.t("发表动态"))
                .navigationBarTitleDisplayMode(.inline)
            }
            .presentationDetents([.large])
        }
        .sheet(item: $commentingOn) { moment in
            MomentComments(moments: moments, store: store, momentID: moment.id, identity: identity)
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
        }
        .confirmationDialog(l10n.t("删除这条动态？"), isPresented: Binding(
            get: { deletingMomentID != nil },
            set: { if !$0 { deletingMomentID = nil } }
        ), titleVisibility: .visible) {
            Button(l10n.t("删除动态"), role: .destructive) {
                guard let id = deletingMomentID else { return }
                moments.remove(id, identityID: store.activeIdentityID)
                deletingMomentID = nil
            }
        } message: {
            Text(l10n.t("删除后无法恢复。"))
        }
        .alert(l10n.t("朋友圈"), isPresented: Binding(
            get: { !showingComposer && moments.error != nil }, set: { if !$0 { moments.error = nil } }
        )) {
            Button(l10n.t("好"), role: .cancel) { moments.error = nil }
        } message: {
            Text(moments.error ?? "")
        }
    }

    private var posts: some View {
        ForEach(visibleMoments) { moment in
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    if moment.authorPersonaID == nil {
                        IdentityAvatarView(identity: identity, size: 32)
                    } else {
                        let role = moment.authorPersonaID.flatMap { id in
                            store.visiblePersonas.first { $0.id == id }
                        }
                        PersonaAvatarView(symbol: role?.avatarSymbol, photo: role?.avatar,
                                          size: 32, name: role?.name)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(authorName(for: moment))
                            .font(.subheadline)
                            .fontWeight(.medium)
                        Text(moment.createdAt.formatted(date: .abbreviated, time: .shortened))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                    Menu {
                        Button(role: .destructive) {
                            deletingMomentID = moment.id
                        } label: {
                            Label(l10n.t("删除动态"), systemImage: "trash")
                        }
                        .accessibilityIdentifier("moment-delete-\(moment.id.uuidString)")
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(l10n.t("更多操作"))
                    .accessibilityIdentifier("moment-actions-\(moment.id.uuidString)")
                }
                if let location = moment.locationName, !location.isEmpty {
                    Label(location, systemImage: "mappin")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                if let visibility = moment.visibility, visibility != .everyone {
                    Label(visibility == .onlyMe ? "仅自己可见" : "部分角色可见", systemImage: "lock")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                if let mentions = moment.mentionedRoleIDs, !mentions.isEmpty {
                    let names = store.visiblePersonas.filter { mentions.contains($0.id) }.map(\.name)
                    if !names.isEmpty {
                        Text("提醒：@" + names.joined(separator: " @"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Text(moment.text)
                    .font(.body)
                    .textSelection(.enabled)
                    .accessibilityIdentifier(moment.authorPersonaID == nil ? "user-moment-text" : "generated-moment-text")
                if !moment.attachments.isEmpty {
                    ScrollView(.horizontal) {
                        HStack {
                            ForEach(moment.attachments) { ImageAttachmentView(attachment: $0) }
                        }
                    }
                }
                // X-style compact engagement row. Destructive actions live only in
                // the post's trailing ••• menu, never beside reply/like actions.
                HStack(spacing: 24) {
                    Button {
                        commentingOn = moment
                    } label: {
                        HStack(spacing: 7) {
                            Image(systemName: "bubble")
                            if let count = moment.comments?.count, count > 0 {
                                Text("\(count)")
                                    .font(.caption)
                            }
                        }
                        .frame(minWidth: 54, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(l10n.format("评论 %d", moment.comments?.count ?? 0))
                    .accessibilityIdentifier("moment-comments")

                    Button {
                        moments.like(moment.id, identityID: store.activeIdentityID)
                    } label: {
                        HStack(spacing: 7) {
                            Image(systemName: likeSymbol(for: moment))
                            if moment.likeCount > 0 {
                                Text("\(moment.likeCount)")
                                    .font(.caption)
                            }
                        }
                        .frame(minWidth: 54, minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(moment.liked ? Color.pink : Color.secondary)
                    .accessibilityLabel("\(moment.likeCount) 个赞")
                    .accessibilityIdentifier("moment-like-\(moment.id.uuidString)")

                    Menu {
                        ForEach(store.visiblePersonas.filter { moment.isVisible(to: $0.id) }) { role in
                            let liked = moment.roleLikes?.contains(role.id) == true
                            Button {
                                moments.setRoleLike(!liked, roleID: role.id, on: moment.id,
                                                    identityID: identity.id, using: store)
                            } label: {
                                if liked { Label(role.name, systemImage: "checkmark") }
                                else { Text(role.name) }
                            }
                            .accessibilityIdentifier("moment-like-as-\(role.id.uuidString)")
                        }
                    } label: {
                        Image(systemName: "person.crop.circle")
                            .frame(minWidth: 44, minHeight: 42)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(l10n.t("角色点赞"))
                    .accessibilityIdentifier("moment-role-like")

                    Spacer(minLength: 0)
                }
                .font(.body)
                .foregroundStyle(.secondary)
                let likers = likerNames(for: moment)
                if !likers.isEmpty {
                    Label(likers.joined(separator: " · "), systemImage: "heart")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .accessibilityIdentifier("moment-likers")
                }
            }
            .padding(.vertical, 6)
            .listRowBackground(LumaListSurface())
        }
    }

    private func likerNames(for moment: Moment) -> [String] {
        let roles = (moment.roleLikes ?? []).map { roleID in
            store.visiblePersonas.first { $0.id == roleID }?.name ?? l10n.t("已删除角色")
        }
        let imported = Array(repeating: l10n.t("已删除角色"), count: moment.androidRoleLikes?.count ?? 0)
        return (moment.liked ? [identity.name] : []) + roles + imported
    }

    private func likeSymbol(for moment: Moment) -> String {
        moment.liked ? "heart.fill" : "heart"
    }

    private func authorName(for moment: Moment) -> String {
        authorName(moment.authorPersonaID)
    }

    private func authorName(_ authorID: Persona.ID?) -> String {
        guard let authorID else { return identity.name }
        return store.visiblePersonas.first { $0.id == authorID }?.name ?? "已删除角色"
    }

}

struct DivinationScreen: View {
    static let hidePreferenceKey = "luma.hideDivination"
    private static let positions = ["现状", "提醒", "行动"]
    @Environment(AppLanguageStore.self) private var l10n
    @State private var topic = ""
    @State private var drawnTopic = ""
    @State private var result: [ReadingCard] = []

    var body: some View {
        List {
            Section(l10n.t("三张牌")) {
                Text(l10n.t("在本机随机抽取三张塔罗牌，供娱乐和自我反思。"))
                    .foregroundStyle(.secondary)
                TextField(l10n.t("想聊的话题（可选）"), text: $topic)
                    .onChange(of: topic) { _, value in
                        if value.count > 80 { topic = String(value.prefix(80)) }
                    }
                Button(result.isEmpty ? l10n.t("抽三张牌") : l10n.t("重新抽牌")) {
                    drawnTopic = topic.trimmingCharacters(in: .whitespacesAndNewlines)
                    result = Array(ReadingCard.deck.shuffled().prefix(Self.positions.count))
                }
            }
            if !drawnTopic.isEmpty { Text(drawnTopic).font(.headline) }
            ForEach(result.indices, id: \.self) { index in
                Section(l10n.t(Self.positions[index])) {
                    Text(result[index].title).font(.headline)
                    Text(result[index].meaning).foregroundStyle(.secondary)
                }
            }
        }
        .navigationTitle(l10n.t("占卜"))
    }
}

private struct ReadingCard {
    let title: String
    let meaning: String

    init(_ title: String, _ meaning: String) {
        self.title = title
        self.meaning = meaning
    }

    // Same 22-card deck as Android's CompanionScreens.kt.
    static let deck: [ReadingCard] = [
        ReadingCard("愚者", "给新事物一点空间。可以先从代价最小的一步开始。"),
        ReadingCard("魔术师", "盘点已经掌握的资源，用手边的工具做一个小尝试。"),
        ReadingCard("女祭司", "把直觉写下来，再区分哪些是感受，哪些是已有事实。"),
        ReadingCard("皇后", "给需要照料的事情安排一点时间，也给自己留出余地。"),
        ReadingCard("皇帝", "确定一条清楚的边界，或给眼前的任务定一个顺序。"),
        ReadingCard("教皇", "向有经验的人了解做法，再选适合自己的部分。"),
        ReadingCard("恋人", "先想清自己最重视什么，再看哪个选择与它更一致。"),
        ReadingCard("战车", "方向比速度重要。把注意力收回到一件能完成的事上。"),
        ReadingCard("力量", "遇到阻力时，试试用耐心和具体的小行动来推进。"),
        ReadingCard("隐者", "留一点独处时间，把心里最难回答的那个问题写出来。"),
        ReadingCard("命运之轮", "区分你能影响的事和正在变化的外部条件。"),
        ReadingCard("正义", "在做决定前核对事实，也考虑每个选择的后果。"),
        ReadingCard("倒吊人", "暂时退一步，试着从另一个人的视角看眼前的问题。"),
        ReadingCard("死神", "想想哪个已经走完的阶段，可以让它有一个清楚的收尾。"),
        ReadingCard("节制", "找一个能长期坚持的节奏，把过满的日程减一项。"),
        ReadingCard("恶魔", "留意反复消耗你的习惯，先换一个更容易做到的动作。"),
        ReadingCard("高塔", "检查原先的假设。意外发生时，先处理最紧要的事。"),
        ReadingCard("星星", "把注意力放回仍有希望和可以逐步恢复的地方。"),
        ReadingCard("月亮", "给不确定的信息做个记号，等弄清楚再下结论。"),
        ReadingCard("太阳", "确认一件确实顺利的事，看看它成功用了什么方法。"),
        ReadingCard("审判", "回顾已经发生的变化，决定你愿意为哪一步负责。"),
        ReadingCard("世界", "为已经完成的事情画个句号，想好下一段从哪里开始。")
    ]
}

/// Compact, X-inspired post conversation: original post, reply stream and composer.
private struct MomentComments: View {
    let moments: MomentsStore
    let store: ChatStore
    let momentID: Moment.ID
    let identity: Identity
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    @State private var draft = ""
    @State private var deletingCommentID: Moment.Comment.ID?

    private var post: Moment? {
        moments.visible(for: identity.id).first { $0.id == momentID }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if let post {
                        VStack(alignment: .leading, spacing: 12) {
                            HStack(spacing: 10) {
                                if let roleID = post.authorPersonaID {
                                    let role = store.visiblePersonas.first { $0.id == roleID }
                                    PersonaAvatarView(symbol: role?.avatarSymbol, photo: role?.avatar,
                                                      size: 40, name: role?.name)
                                } else {
                                    IdentityAvatarView(identity: identity, size: 40)
                                }
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(authorName(for: post.authorPersonaID))
                                        .font(.subheadline.weight(.semibold))
                                    Text(post.createdAt.formatted(date: .abbreviated, time: .shortened))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer(minLength: 0)
                            }
                            Text(post.text)
                                .font(.body)
                                .textSelection(.enabled)
                            HStack(spacing: 6) {
                                Image(systemName: "bubble")
                                Text(l10n.format("评论 %d", post.comments?.count ?? 0))
                            }
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 18)
                        .padding(.top, 18)
                        .padding(.bottom, 16)

                        Divider()
                            .padding(.horizontal, 18)

                        if let replies = post.comments, !replies.isEmpty {
                            ForEach(replies) { comment in
                                HStack(alignment: .top, spacing: 12) {
                                    if let roleID = comment.authorPersonaID {
                                        let role = store.visiblePersonas.first { $0.id == roleID }
                                        PersonaAvatarView(symbol: role?.avatarSymbol, photo: role?.avatar,
                                                          size: 36, name: role?.name)
                                    } else {
                                        IdentityAvatarView(identity: identity, size: 36)
                                    }
                                    VStack(alignment: .leading, spacing: 6) {
                                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                                            Text(authorName(for: comment.authorPersonaID))
                                                .font(.subheadline.weight(.semibold))
                                                .lineLimit(1)
                                            Text(comment.createdAt, style: .relative)
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                            Spacer(minLength: 0)
                                            if comment.authorPersonaID == nil {
                                                Menu {
                                                    Button(role: .destructive) {
                                                        deletingCommentID = comment.id
                                                    } label: {
                                                        Label(l10n.t("删除评论"), systemImage: "trash")
                                                    }
                                                } label: {
                                                    Image(systemName: "ellipsis")
                                                        .foregroundStyle(.secondary)
                                                        .frame(width: 44, height: 44)
                                                        .contentShape(Rectangle())
                                                }
                                                .accessibilityLabel(l10n.t("更多操作"))
                                                .accessibilityIdentifier("moment-comment-actions-\(comment.id.uuidString)")
                                            }
                                        }
                                        Text(comment.text)
                                            .font(.body)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                            .textSelection(.enabled)
                                            .accessibilityIdentifier(
                                                comment.authorPersonaID == nil ? "user-comment-text" : "generated-comment-text"
                                            )
                                    }
                                }
                                .padding(.horizontal, 18)
                                .padding(.vertical, 14)
                                Divider()
                                    .padding(.leading, 66)
                            }
                        } else {
                            Text(l10n.t("还没有评论，来写第一条回复吧。"))
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 38)
                        }
                    } else {
                        ContentUnavailableView(l10n.t("动态已删除"), systemImage: "text.bubble")
                    }
                }
            }
            .background(Color(uiColor: .systemBackground))
            .navigationTitle(l10n.t("评论"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("完成")) { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    NavigationLink {
                        MomentGenerationScreen(moments: moments, store: store, identity: identity, momentID: momentID)
                    } label: {
                        Image(systemName: "sparkles")
                    }
                    .accessibilityLabel(l10n.t("角色评论"))
                }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                VStack(spacing: 6) {
                    if let error = moments.error {
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(.red)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    HStack(alignment: .bottom, spacing: 10) {
                        IdentityAvatarView(identity: identity, size: 32)
                        TextField(l10n.t("发布你的回复"), text: $draft, axis: .vertical)
                            .accessibilityIdentifier("moment-comment-draft")
                            .textFieldStyle(.plain)
                            .lineLimit(1...4)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 22))
                        Button {
                            if moments.comment(draft, on: momentID, identityID: identity.id) {
                                draft = ""
                            }
                        } label: {
                            Image(systemName: "arrow.up")
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(.white)
                                .frame(width: 44, height: 44)
                                .background(Color.accentColor, in: Circle())
                        }
                        .buttonStyle(.plain)
                        .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || post == nil)
                        .opacity(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0.45 : 1)
                        .accessibilityLabel(l10n.t("发送评论"))
                        .accessibilityIdentifier("moment-comment-send")
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .background(.bar)
            }
            .confirmationDialog(l10n.t("删除这条评论？"), isPresented: Binding(
                get: { deletingCommentID != nil },
                set: { if !$0 { deletingCommentID = nil } }
            ), titleVisibility: .visible) {
                Button(l10n.t("删除评论"), role: .destructive) {
                    guard let id = deletingCommentID else { return }
                    moments.removeComment(id, from: momentID, identityID: identity.id)
                    deletingCommentID = nil
                }
            } message: {
                Text(l10n.t("删除后无法恢复。"))
            }
        }
    }

    private func authorName(for authorID: Persona.ID?) -> String {
        guard let authorID else { return identity.name }
        return store.visiblePersonas.first { $0.id == authorID }?.name ?? l10n.t("已删除角色")
    }
}

private struct MomentGenerationScreen: View {
    let moments: MomentsStore
    let store: ChatStore
    let identity: Identity
    var momentID: Moment.ID?
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var selected = Set<Persona.ID>()
    @State private var task: Task<Void, Never>?
    @State private var status: String?

    private var selectableRoles: [Persona] {
        guard let momentID else { return store.visiblePersonas }
        guard let moment = moments.moments.first(where: {
            $0.id == momentID && $0.identityID == identity.id
        }) else { return [] }
        return store.visiblePersonas.filter { moment.isVisible(to: $0.id) }
    }

    var body: some View {
        List {
            if momentID == nil && store.membershipLevel.allowsCustomMomentPrompt {
                NavigationLink(l10n.t("自定义动态提示词")) {
                    MomentPromptEditor(store: store, defaultPrompt: store.momentPrompt,
                                       oneShot: store.momentOneShotPrompt)
                }
                .disabled(task != nil)
            }
            Section(momentID == nil ? l10n.t("选择要发布动态的角色") : l10n.t("选择要评论的角色")) {
                ForEach(selectableRoles) { role in
                    Button {
                        if momentID != nil {
                            selected = [role.id]
                        } else if !selected.insert(role.id).inserted {
                            selected.remove(role.id)
                        }
                    } label: {
                        HStack {
                            PersonaAvatarView(symbol: role.avatarSymbol, photo: role.avatar,
                                              size: 28, name: role.name)
                                .accessibilityHidden(true)
                            Text(role.name)
                            Spacer()
                            if selected.contains(role.id) { Image(systemName: "checkmark.circle.fill") }
                        }
                    }
                    .accessibilityLabel(role.name)
                    .accessibilityAddTraits(selected.contains(role.id) ? .isSelected : [])
                    .disabled(task != nil)
                }
            }
            if let status { Text(status).foregroundStyle(.secondary) }
        }
        .navigationTitle(momentID == nil ? l10n.t("角色发动态") : l10n.t("角色评论"))
        .safeAreaInset(edge: .bottom) {
            Group {
                if let task {
                    HStack {
                        ProgressView()
                        Button(l10n.t("取消生成")) { task.cancel() }
                    }
                } else {
                    Button(l10n.t("开始生成")) { generate() }
                        .buttonStyle(.borderedProminent)
                        .disabled(selected.isEmpty)
                }
            }
            .frame(maxWidth: .infinity)
            .padding()
            .background(.bar)
        }
        .task {
            if momentID == nil && task == nil && store.beginAutomaticMoments() {
                selected = Set(store.visiblePersonas.map(\.id))
                generate(automatic: true)
            }
        }
        .onDisappear { task?.cancel() }
    }

    private func generate(automatic: Bool = false) {
        let roles = store.visiblePersonas.filter { selected.contains($0.id) }
        let oneShot = store.momentOneShotPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
        let template = oneShot.isEmpty ? store.momentPrompt.trimmingCharacters(in: .whitespacesAndNewlines) : oneShot
        task = Task {
            defer { task = nil }
            var failures: [String] = []
            for (index, role) in roles.enumerated() {
                status = "正在生成 \(index + 1)/\(roles.count) · \(role.name)"
                do {
                    try Task.checkCancellation()
                    try await moments.generate(as: role, on: momentID, identity: identity, using: store,
                                               promptTemplate: template)
                    selected.remove(role.id)
                } catch is CancellationError {
                    status = "生成已取消。"
                    return
                } catch {
                    if Task.isCancelled {
                        status = "生成已取消。"
                        return
                    }
                    failures.append("\(role.name)：\(error.localizedDescription)")
                }
            }
            if failures.isEmpty {
                if automatic { status = "已生成 \(roles.count) 条角色动态。" }
                else { dismiss() }
            } else {
                status = failures.joined(separator: "\n")
            }
        }
    }
}

private struct MomentPromptEditor: View {
    let store: ChatStore
    @State var defaultPrompt: String
    @State var oneShot: String
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        Form {
            Section(l10n.t("默认提示词")) {
                TextField(l10n.t("留空使用默认提示"), text: $defaultPrompt, axis: .vertical).lineLimit(4...10)
            }
            Section(l10n.t("本次提示词")) {
                TextField(l10n.t("填写后优先使用"), text: $oneShot, axis: .vertical).lineLimit(4...10)
            }
            Text(l10n.t("可用 {{role_name}} 和 {{identity_name}}。"))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .navigationTitle(l10n.t("自定义动态提示词"))
        .toolbar {
            Button(l10n.t("保存")) {
                if store.saveMomentPrompts(defaultPrompt: defaultPrompt, oneShot: oneShot) { dismiss() }
            }
        }
        .modifier(StoreError(store: store))
    }
}
