import AppIntents
import CoreSpotlight
import CoreTransferable
import Foundation
import SwiftUI
import GeoToolbox
import LinkPresentation
import UniformTypeIdentifiers

enum SiriChatFailure: LocalizedError {
    case emptyMessage, roleMissing, busy, save, unsupported, groupNeedsMembers, groupMissing, emptySearch, historyMissing, replyTimedOut, replyUnavailable

    var errorDescription: String? {
        switch self {
        case .emptyMessage: "请告诉我要发送的消息。"
        case .roleMissing: "找不到这个 Genn AI 角色。"
        case .busy: "角色正在回复，请等这轮结束后再试。"
        case .save: "无法在当前身份中保存消息。"
        case .unsupported: "当前消息包含不支持的内容或操作，请修改后重试。"
        case .groupNeedsMembers: "创建群聊需要至少两位有效 AI 角色。"
        case .groupMissing: "当前身份中找不到这个群聊。"
        case .emptySearch: "请告诉我要搜索的聊天内容。"
        case .historyMissing: "没有找到符合搜索词的聊天记录。"
        case .replyTimedOut: "回复仍在生成，请到臻 AI 查看后续内容。"
        case .replyUnavailable: "本轮 AI 没有成功生成回复，请在臻 AI 查看错误信息。"
        }
    }
}

struct ShortcutRole: AppEntity, Hashable {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "角色"
    static let defaultQuery = ShortcutRoleLookup()

    let id: Persona.ID
    let name: String

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }

    struct ShortcutRoleLookup: EntityStringQuery {
        @Dependency private var store: ChatStore

        @MainActor
        func entities(for identifiers: [Persona.ID]) async throws -> [ShortcutRole] {
            let roles = store.visiblePersonas
            return identifiers.compactMap { id in
                roles.first { $0.id == id }.map { ShortcutRole(id: $0.id, name: $0.name) }
            }
        }

        @MainActor
        func entities(matching string: String) async throws -> [ShortcutRole] {
            matchingSiriRoles(string, in: store.visiblePersonas).map { ShortcutRole(id: $0.id, name: $0.name) }
        }

        @MainActor
        func suggestedEntities() async throws -> [ShortcutRole] {
            store.visiblePersonas.map { ShortcutRole(id: $0.id, name: $0.name) }
        }
    }
}

private func matchingSiriRoles(_ name: String, in roles: [Persona]) -> [Persona] {
    let query = name.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !query.isEmpty else { return [] }
    let exact = roles.filter { $0.name.localizedCaseInsensitiveCompare(query) == .orderedSame }
    return exact.isEmpty ? roles.filter { $0.name.localizedStandardContains(query) } : exact
}

struct SendRoleMessageShortcut: AppIntent {
    static let title: LocalizedStringResource = "给角色发消息"
    static let description = IntentDescription("向 Genn AI 中的一位角色发送文字。")
    static let openAppWhenRun = true

    @Parameter(title: "角色", requestValueDialog: "要发给哪位角色？")
    var role: ShortcutRole

    @Parameter(title: "消息", requestValueDialog: "你想说什么？")
    var text: String

    @Dependency private var store: ChatStore

    static var parameterSummary: some ParameterSummary {
        Summary("给 \(\.$role) 发送 \(\.$text)")
    }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        _ = try store.sendFromSiri(to: role.id, text: text)
        return .result(dialog: "消息已发给 \(role.name)。")
    }
}

/// Returns only saved matching messages from the active identity, never invented summaries.
struct SearchChatHistoryShortcut: AppIntent {
    static let title: LocalizedStringResource = "搜索臻 AI 聊天记录"
    static let description = IntentDescription("搜索当前身份下的角色聊天记录。")
    static let openAppWhenRun = false

    @Parameter(title: "搜索词", requestValueDialog: "想查找什么内容？")
    var query: String

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> {
        let keyword = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !keyword.isEmpty else { return .result(value: "请输入搜索词。") }
        var matches: [String] = []
        for conversation in store.visibleConversations {
            let roleName = store.persona(for: conversation).name
            for message in conversation.messages where message.text.localizedStandardContains(keyword) {
                let speaker = message.role == .user ? store.siriSenderName : roleName
                matches.append("\(speaker)：\(String(message.text.prefix(160)))")
            }
        }
        let results = matches.suffix(8)
        return .result(value: results.isEmpty ? "没有找到包含「\(keyword)」的聊天记录。"
                             : results.joined(separator: "\n"))
    }
}

/// Existing per-identity AI groups are exposed to Siri/Shortcuts as selectable entities.
struct ShortcutGroup: AppEntity, Hashable {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "AI 群聊"
    static let defaultQuery = ShortcutGroupLookup()

    let id: GroupConversation.ID
    let name: String

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }

    struct ShortcutGroupLookup: EntityStringQuery {
        @Dependency private var store: ChatStore

        @MainActor
        func entities(for identifiers: [GroupConversation.ID]) async throws -> [ShortcutGroup] {
            let groups = store.visibleGroupConversations
            return identifiers.compactMap { id in
                groups.first(where: { $0.id == id }).map { ShortcutGroup(id: $0.id, name: $0.title) }
            }
        }

        @MainActor
        func entities(matching string: String) async throws -> [ShortcutGroup] {
            let query = string.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !query.isEmpty else { return [] }
            let groups = store.visibleGroupConversations
            let exact = groups.filter { $0.title.localizedCaseInsensitiveCompare(query) == .orderedSame }
            let selected = exact.isEmpty
                ? groups.filter { $0.title.localizedStandardContains(query) }
                : exact
            return selected.map { ShortcutGroup(id: $0.id, name: $0.title) }
        }

        @MainActor
        func suggestedEntities() async throws -> [ShortcutGroup] {
            store.visibleGroupConversations.map { ShortcutGroup(id: $0.id, name: $0.title) }
        }
    }
}

/// Compound Siri operation: select AI members -> create group -> send first message
/// -> schedule replies -> open newly created group. Returns its entity for chaining.
struct CreateAndMessageAIGroupShortcut: AppIntent {
    static let title: LocalizedStringResource = "创建 AI 群聊并发送消息"
    static let description = IntentDescription("选择至少两位角色，新建群聊并让成员依次接话。")
    static let openAppWhenRun = true

    @Parameter(title: "参与角色", requestValueDialog: "选至少两位 AI 角色")
    var members: [ShortcutRole]

    @Parameter(title: "群聊名称")
    var groupTitle: String?

    @Parameter(title: "发送内容", requestValueDialog: "群聊开始时说什么？")
    var text: String

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<ShortcutGroup> & ProvidesDialog {
        let id = try store.createAndMessageGroupFromSiri(
            title: groupTitle ?? "", memberIDs: members.map(\.id), text: text
        )
        guard let group = store.groupConversation(for: id) else { throw SiriChatFailure.save }
        let entity = ShortcutGroup(id: id, name: group.title)
        return .result(value: entity, dialog: "已创建「\(group.title)」，消息已发送，成员开始回复。")
    }
}

/// The group input accepts a ShortcutGroup returned by the create action,
/// making "create -> send follow-up" an actual chained Shortcuts workflow.
struct SendAIGroupMessageShortcut: AppIntent {
    static let title: LocalizedStringResource = "给 AI 群聊发消息"
    static let description = IntentDescription("给现有多角色 AI 群聊发文字，可指定某位成员回答。")
    static let openAppWhenRun = true

    @Parameter(title: "AI 群聊", requestValueDialog: "发送到哪个群聊？")
    var group: ShortcutGroup

    @Parameter(title: "消息", requestValueDialog: "群聊里说什么？")
    var text: String

    @Parameter(title: "指定回复角色")
    var targetRole: ShortcutRole?

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        try store.sendGroupMessageFromSiri(text, groupID: group.id, targetRoleID: targetRole?.id)
        return .result(dialog: "消息已发送到「\(group.name)」。")
    }
}

/// Compound Siri operation: search both 1:1 and multi-role messages -> identify
/// newest matching thread -> open it. No cloud or fabricated summary.
struct FindAndOpenAIChatShortcut: AppIntent {
    static let title: LocalizedStringResource = "查找并打开 AI 聊天"
    static let description = IntentDescription("在本地查找角色或群聊消息，并打开最近的匹配会话。")
    static let openAppWhenRun = true

    @Parameter(title: "搜索词", requestValueDialog: "要查找哪段对话？")
    var query: String

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let match = try store.findAndOpenHistoryFromSiri(query)
        return .result(dialog: "已找到并打开：\(match)")
    }
}


enum SiriConversationAction: String, AppEnum {
    case pin, unpin, markRead, markUnread, editLastMessage, withdrawLastMessage
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "会话操作"
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [
        .pin: "置顶", .unpin: "取消置顶", .markRead: "标记已读", .markUnread: "标记未读",
        .editLastMessage: "编辑最新消息", .withdrawLastMessage: "撤回最新一轮"
    ]
    var displayText: String {
        switch self {
        case .pin: "置顶"
        case .unpin: "取消置顶"
        case .markRead: "标记为已读"
        case .markUnread: "标记为未读"
        case .editLastMessage: "编辑最新消息"
        case .withdrawLastMessage: "撤回最新一轮"
        }
    }
}

/// The reply is the actual saved model output; Siri may speak the dialog aloud.
struct AskRoleAndReadReplyShortcut: AppIntent {
    static let title: LocalizedStringResource = "询问 AI 角色并听取回复"
    static let description = IntentDescription("给臻 AI 角色发消息，等真实回复生成后由 Siri 朗读。")
    static let openAppWhenRun = true

    @Parameter(title: "角色")
    var role: ShortcutRole
    @Parameter(title: "问题")
    var question: String
    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        let reply = try await store.sendFromSiriAndWait(to: role.id, text: question)
        let spoken = String(reply.prefix(800))
        return .result(value: reply, dialog: "\(spoken)")
    }
}

/// Subsequent invocations use the last Siri-messaged role and the same persisted conversation.
struct ContinueLastAIChatShortcut: AppIntent {
    static let title: LocalizedStringResource = "继续与 AI 角色聊天"
    static let description = IntentDescription("沿用最近通过 Siri 联系的角色及其已有上下文。")
    static let openAppWhenRun = true

    @Parameter(title: "下一句话")
    var text: String
    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        guard let roleID = store.mostRecentSiriRoleID else { throw SiriChatFailure.historyMissing }
        let reply = try await store.sendFromSiriAndWait(to: roleID, text: text)
        return .result(value: reply, dialog: "\(String(reply.prefix(800)))")
    }
}

struct ManageRoleConversationShortcut: AppIntent {
    static let title: LocalizedStringResource = "管理 AI 角色会话"
    static let description = IntentDescription("管理角色会话：置顶、已读、编辑或撤回最近的本地文字消息。")
    static let openAppWhenRun = false

    @Parameter(title: "角色")
    var role: ShortcutRole
    @Parameter(title: "操作")
    var action: SiriConversationAction
    @Parameter(title: "编辑后的消息（编辑时填写）")
    var replacementText: String?
    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let summary: String
        switch action {
        case .editLastMessage:
            guard let replacementText,
                  !replacementText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                throw SiriChatFailure.emptyMessage
            }
            summary = try store.editLastRoleMessageFromSiri(role.id, newText: replacementText)
        case .withdrawLastMessage:
            summary = try store.withdrawLastRoleMessageFromSiri(role.id)
        case .pin, .unpin, .markRead, .markUnread:
            summary = try store.manageRoleConversationFromSiri(role.id, action: action)
        }
        return .result(dialog: "\(summary)")
    }
}

/// Explicitly supplied text, not hidden capture of another app's on-screen content.
struct AskAIAboutSharedTextShortcut: AppIntent {
    static let title: LocalizedStringResource = "让 AI 分析屏幕文字"
    static let description = IntentDescription("在快捷指令中明确传入文字，让指定角色分析并朗读回答。")
    static let openAppWhenRun = true

    @Parameter(title: "角色")
    var role: ShortcutRole
    @Parameter(title: "分享的文字")
    var sharedText: String
    @Parameter(title: "要问的问题")
    var question: String
    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        let content = sharedText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !content.isEmpty else { throw SiriChatFailure.emptyMessage }
        let text = "请结合下面我明确提供的屏幕文字回答问题。\n\n文字：\n\(String(content.prefix(6000)))\n\n问题：\(question)"
        let reply = try await store.sendFromSiriAndWait(to: role.id, text: text)
        return .result(value: reply, dialog: "\(String(reply.prefix(800)))")
    }
}


struct SummarizeRoleConversationShortcut: AppIntent {
    static let title: LocalizedStringResource = "总结 AI 角色聊天"
    static let description = IntentDescription("使用角色模型概括当前身份下已保存的聊天记录。")
    static let openAppWhenRun = true

    @Parameter(title: "角色")
    var role: ShortcutRole

    @Parameter(title: "总结重点（可选）")
    var focus: String?

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        let summary = try await store.summarizeRoleConversationFromSiri(role.id, focus: focus)
        return .result(value: summary, dialog: "\(String(summary.prefix(400)))")
    }
}


struct ScheduleRoleMessageShortcut: AppIntent {
    static let title: LocalizedStringResource = "定时给 AI 角色发消息"
    static let description = IntentDescription("保存一条定时消息；设备会尝试后台发送，系统不保证精准唤醒。")
    static let openAppWhenRun = false

    @Parameter(title: "角色")
    var role: ShortcutRole

    @Parameter(title: "消息")
    var text: String

    @Parameter(title: "发送时间")
    var date: Date

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let queued = try store.scheduleRoleMessage(to: role.id, text: text, at: date)
        return .result(dialog: "已为\(role.name)安排\(queued.scheduledAt.formatted())的消息。iOS 后台执行时间不保证精确。")
    }
}

struct CancelScheduledRoleMessageShortcut: AppIntent {
    static let title: LocalizedStringResource = "取消给角色的定时消息"
    static let description = IntentDescription("取消当前身份下某角色最新的一条待发送消息。")
    static let openAppWhenRun = false

    @Parameter(title: "角色")
    var role: ShortcutRole

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard store.cancelLatestScheduledRoleMessage(for: role.id) else {
            throw SiriChatFailure.historyMissing
        }
        return .result(dialog: "已取消发给\(role.name)的最新待发送消息。")
    }
}


/// Explicit screenshot received from the Shortcuts "Take Screenshot"/image input.
/// iOS does not permit us to silently inspect another application's pixels.
struct AnalyzeSharedScreenshotShortcut: AppIntent {
    static let title: LocalizedStringResource = "用 AI 分析截图"
    static let description = IntentDescription("将明确提供的截图交给臻 AI 的视觉模型分析并朗读回答。")
    static let openAppWhenRun = true

    @Parameter(title: "角色")
    var role: ShortcutRole

    @Parameter(title: "屏幕截图")
    var screenshot: IntentFile

    @Parameter(title: "问题")
    var question: String

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        let bytes = screenshot.data
        guard !bytes.isEmpty, bytes.count <= 12 * 1024 * 1024,
              let jpeg = AvatarImageProcessor.normalizedJPEG(from: bytes) else {
            throw SiriChatFailure.unsupported
        }
        let attachment = try await AttachmentStore.shared.save(
            imageData: jpeg, suggestedName: "shortcut-screenshot.jpg"
        )
        do {
            let prompt = question.trimmingCharacters(in: .whitespacesAndNewlines)
            let text = prompt.isEmpty ? "请分析我明确提供的这张截图，说明主要内容。" : prompt
            let reply = try await store.sendFromSiriAndWait(
                to: role.id, text: text, attachments: [attachment]
            )
            return .result(value: reply, dialog: "\(String(reply.prefix(800)))")
        } catch {
            // Keep the attachment when the send persisted; otherwise remove orphaned input.
            let referenced = store.visibleConversations.contains { thread in
                thread.messages.contains { message in
                    (message.attachments ?? []).contains { $0.id == attachment.id }
                }
            }
            if !referenced { await AttachmentStore.shared.remove(attachment) }
            throw error
        }
    }
}


/// Select a visible user-authored message via App Entity or a Shortcuts input.
@available(iOS 27.0, *)
struct SiriEditSelectedMessageShortcut: AppIntent {
    static let title: LocalizedStringResource = "编辑所选 AI 聊天消息"
    static let description = IntentDescription("修改当前身份下选定的一条已发送文字。")
    static let openAppWhenRun = false

    @Parameter(title: "消息")
    var message: SiriSentMessage

    @Parameter(title: "新文字")
    var newText: String

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard store.editOwnMessage(message.id, in: message.conversation.id,
                                   replacingWith: newText) else {
            throw SiriChatFailure.unsupported
        }
        return .result(dialog: "已更新选定的臻 AI 本地消息，旧回复保留不变。")
    }
}

@available(iOS 27.0, *)
struct SiriWithdrawSelectedMessageShortcut: AppIntent {
    static let title: LocalizedStringResource = "撤回所选 AI 聊天消息"
    static let description = IntentDescription("撤回所选会话中最后一条用户消息及其后续 AI 回复。")
    static let openAppWhenRun = false

    @Parameter(title: "消息")
    var message: SiriSentMessage

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard let thread = store.visibleConversations.first(where: { $0.id == message.conversation.id }),
              thread.messages.last(where: { $0.role == .user })?.id == message.id,
              store.withdrawLatestOwnMessage(in: thread.id) else {
            throw SiriChatFailure.unsupported
        }
        return .result(dialog: "已从臻 AI 本地记录撤回选定消息及其后续回复。")
    }
}


struct StartRoleVoiceCallShortcut: AppIntent {
    static let title: LocalizedStringResource = "与 AI 角色连续语音通话"
    static let description = IntentDescription("打开臻 AI 的连续语音通话界面，由应用管理后续多轮对话。")
    static let openAppWhenRun = true

    @Parameter(title: "角色")
    var role: ShortcutRole

    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        _ = try store.startRoleVoiceCallFromSiri(role.id)
        return .result(dialog: "正在打开与\(role.name)的语音通话。")
    }
}

struct LumaAppShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: SummarizeRoleConversationShortcut(), phrases: [
            "用 \(.applicationName) 总结角色聊天",
            "Summarize a role chat with \(.applicationName)"
        ], shortTitle: "总结角色聊天", systemImageName: "text.alignleft")
        AppShortcut(intent: AskRoleAndReadReplyShortcut(), phrases: [
            "用 \(.applicationName) 问 AI 角色",
            "Ask an AI role with \(.applicationName)"
        ], shortTitle: "询问角色并朗读", systemImageName: "waveform")
        AppShortcut(intent: ContinueLastAIChatShortcut(), phrases: [
            "用 \(.applicationName) 继续 AI 对话",
            "Continue an AI chat with \(.applicationName)"
        ], shortTitle: "继续 AI 对话", systemImageName: "bubble.left.and.bubble.right")
        AppShortcut(intent: ManageRoleConversationShortcut(), phrases: [
            "用 \(.applicationName) 管理聊天",
            "Manage chats with \(.applicationName)"
        ], shortTitle: "管理聊天", systemImageName: "pin")
        AppShortcut(intent: StartRoleVoiceCallShortcut(), phrases: [
            "用 \(.applicationName) 和 AI 语音通话",
            "Start an AI voice call with \(.applicationName)"
        ], shortTitle: "AI 语音通话", systemImageName: "phone.arrow.up.right")
        AppShortcut(intent: SendRoleMessageShortcut(), phrases: [
            "用 \(.applicationName) 发消息",
            "用 \(.applicationName) 给 \(\.$role) 发消息",
            "Send a message with \(.applicationName)",
            "Send a message to \(\.$role) with \(.applicationName)"
        ], shortTitle: "给角色发消息", systemImageName: "paperplane")
        AppShortcut(intent: ScheduleRoleMessageShortcut(), phrases: [
            "用 \(.applicationName) 定时发消息",
            "Schedule a role message with \(.applicationName)"
        ], shortTitle: "定时发消息", systemImageName: "clock")
        AppShortcut(intent: CreateAndMessageAIGroupShortcut(), phrases: [
            "用 \(.applicationName) 创建 AI 群聊",
            "Create an AI group with \(.applicationName)"
        ], shortTitle: "创建 AI 群聊", systemImageName: "person.3")
        AppShortcut(intent: SendAIGroupMessageShortcut(), phrases: [
            "用 \(.applicationName) 给 AI 群聊发消息",
            "Send an AI group message with \(.applicationName)"
        ], shortTitle: "群聊发消息", systemImageName: "bubble.left.and.bubble.right")
        AppShortcut(intent: AnalyzeSharedScreenshotShortcut(), phrases: [
            "用 \(.applicationName) 分析截图",
            "Analyze a screenshot with \(.applicationName)"
        ], shortTitle: "分析截图", systemImageName: "photo.viewfinder")
    }
}

@MainActor
enum SiriRoleDiscovery {
    static func refresh(_ roles: [ShortcutRole]) async {
        LumaAppShortcuts.updateAppShortcutParameters()
        guard #available(iOS 27.0, *) else { return }
        let index = CSSearchableIndex.default()
        let key = "luma.siriIndexedRoles"
        let defaults = UserDefaults.standard
        let current = Set(roles.map(\.id))
        let previous = (defaults.stringArray(forKey: key) ?? []).compactMap(UUID.init(uuidString:))
        do {
            let removed = previous.filter { !current.contains($0) }
            if !removed.isEmpty {
                try await index.deleteAppEntities(identifiedBy: removed, ofType: SiriChatRole.self)
            }
            try Task.checkCancellation()
            if !roles.isEmpty {
                try await index.indexAppEntities(roles.map { SiriChatRole(id: $0.id, name: $0.name) })
            }
            defaults.set(current.map(\.uuidString), forKey: key)
        } catch {
            // App Shortcuts and direct entity lookup still work when Spotlight indexing is unavailable.
        }
    }
}

@available(iOS 27.0, *)
@AppEntity(schema: .messages.messagePerson)
struct SiriChatRole: IndexedEntity, Transferable {
    static let defaultQuery = SiriChatRoleLookup()

    var id: UUID
    var person: IntentPerson

    init(id: UUID, name: String, isMe: Bool = false) {
        self.id = id
        person = IntentPerson(identifier: .applicationDefined(id.uuidString),
                              name: .displayName(name), handle: nil, isMe: isMe)
    }

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(siriPersonName(person))") }

    static var transferRepresentation: some TransferRepresentation {
        IntentValueRepresentation(exporting: \.person)
    }

    struct SiriChatRoleLookup: EntityStringQuery, IntentValueQuery {
        @Dependency private var store: ChatStore

        @MainActor
        func entities(for identifiers: [UUID]) async throws -> [SiriChatRole] {
            let roles = store.visiblePersonas
            return identifiers.compactMap { id in
                roles.first { $0.id == id }.map { SiriChatRole(id: $0.id, name: $0.name) }
            }
        }

        @MainActor
        func entities(matching string: String) async throws -> [SiriChatRole] {
            matchingSiriRoles(string, in: store.visiblePersonas).map { SiriChatRole(id: $0.id, name: $0.name) }
        }

        @MainActor
        func suggestedEntities() async throws -> [SiriChatRole] {
            store.visiblePersonas.map { SiriChatRole(id: $0.id, name: $0.name) }
        }

        @MainActor
        func values(for input: [IntentPerson]) async throws -> [SiriChatRole] {
            let roles = store.visiblePersonas
            let matches = input.flatMap { person -> [Persona] in
                if case .applicationDefined(let value) = person.identifier,
                   let id = UUID(uuidString: value),
                   let role = roles.first(where: { $0.id == id }) {
                    return [role]
                }
                return matchingSiriRoles(siriPersonName(person), in: roles)
            }
            var seen = Set<Persona.ID>()
            return matches.filter { seen.insert($0.id).inserted }.map { SiriChatRole(id: $0.id, name: $0.name) }
        }
    }
}

private func siriPersonName(_ person: IntentPerson) -> String {
    switch person.name {
    case .displayName(let name): return name
    case .components(let parts): return PersonNameComponentsFormatter.localizedString(from: parts, style: .default)
    case .unknown: return ""
    @unknown default: return ""
    }
}

@available(iOS 27.0, *)
@UnionValue
enum RoleMessageDestination {
    case contact(SiriChatRole)
    case recipients([SiriChatRole])

    var roleID: UUID {
        get throws {
            switch self {
            case .contact(let role): return role.id
            case .recipients(let recipients):
                guard recipients.count == 1, let role = recipients.first else { throw SiriChatFailure.unsupported }
                return role.id
            }
        }
    }
}

@available(iOS 27.0, *)
@AppIntent(schema: .messages.sendMessage)
struct SiriSendRoleMessage {
    static let supportedModes: IntentModes = .foreground(.immediate)
    var destination: RoleMessageDestination
    var subject: AttributedString?
    var content: AttributedString?
    @Parameter(supportedContentTypes: [.image]) var attachments: [IntentFile]
    @Parameter(supportedContentTypes: [.audio]) var audioMessage: IntentFile?
    var locations: [PlaceDescriptor]
    var links: [URL]
    var scheduledDate: Date?
    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some ReturnsValue<[SiriSentMessage]> {
        guard subject == nil, locations.isEmpty, attachments.count <= 4 else {
            throw SiriChatFailure.unsupported
        }
        var text = roleMessageText(content, links: links)
        if let audioMessage {
            let transcript = try await SiriAudioTranscription.transcribe(
                audioMessage.data, filename: audioMessage.filename
            )
            text += (text.isEmpty ? "" : "\n") + "（语音附件转写）" + transcript
        }
        // Normalize iOS photo formats to JPEG before sending to cloud vision models.
        // Keep each image bounded; do not import a large untrusted file into a message.
        var staged: [ImageAttachment] = []
        do {
            for file in attachments {
                let bytes = file.data
                guard !bytes.isEmpty, bytes.count <= 12 * 1024 * 1024,
                      let jpeg = AvatarImageProcessor.normalizedJPEG(from: bytes) else {
                    throw SiriChatFailure.unsupported
                }
                let stored = try await AttachmentStore.shared.save(
                    imageData: jpeg, suggestedName: "siri-image.jpg"
                )
                staged.append(stored)
            }
            if let scheduledDate {
                _ = try store.scheduleRoleMessage(to: destination.roleID, text: text,
                                                   at: scheduledDate, attachments: staged)
                // A scheduled message has not yet been transmitted. Do not invent a sent entity.
                return .result(value: [])
            }
            let (id, message) = try store.sendFromSiri(to: destination.roleID, text: text,
                                                       attachments: staged)
            guard let conversation = store.visibleConversations.first(where: { $0.id == id }) else {
                throw SiriChatFailure.save
            }
            return .result(value: [SiriSentMessage(message: message, conversation: conversation, store: store)])
        } catch {
            // Staged images are not referenced by a message if the send failed.
            // Only remove them when no persisted Siri message contains their IDs.
            let referenced = Set(store.visibleConversations.flatMap {
                $0.messages.flatMap { $0.attachments ?? [] }.map(\.id)
            })
            for image in staged where !referenced.contains(image.id) {
                await AttachmentStore.shared.remove(image)
            }
            throw error
        }
    }
}

@available(iOS 27.0, *)
@AppIntent(schema: .messages.draftMessage)
struct SiriDraftRoleMessage {
    static let supportedModes: IntentModes = .foreground(.immediate)
    var destination: RoleMessageDestination?
    var subject: AttributedString?
    var content: AttributedString?
    @Parameter(supportedContentTypes: [.image]) var attachments: [IntentFile]
    @Parameter(supportedContentTypes: [.audio]) var audioMessage: IntentFile?
    var locations: [PlaceDescriptor]
    var links: [URL]
    var scheduledDate: Date?
    @Dependency private var store: ChatStore

    @MainActor
    func perform() async throws -> some IntentResult {
        guard subject == nil, locations.isEmpty, scheduledDate == nil,
              attachments.count <= 4 else { throw SiriChatFailure.unsupported }
        let selected = try destination?.roleID
        guard selected != nil || attachments.isEmpty else { throw SiriChatFailure.roleMissing }
        var staged: [ImageAttachment] = []
        do {
            for file in attachments {
                let bytes = file.data
                guard !bytes.isEmpty, bytes.count <= 12 * 1024 * 1024,
                      let jpeg = AvatarImageProcessor.normalizedJPEG(from: bytes) else {
                    throw SiriChatFailure.unsupported
                }
                staged.append(try await AttachmentStore.shared.save(
                    imageData: jpeg, suggestedName: "siri-draft-image.jpg"
                ))
            }
            var draftText = roleMessageText(content, links: links)
            if let audioMessage {
                let transcript = try await SiriAudioTranscription.transcribe(
                    audioMessage.data, filename: audioMessage.filename
                )
                draftText += (draftText.isEmpty ? "" : "\n") + "（语音附件转写）" + transcript
            }
            try store.draftFromSiri(to: selected, text: draftText, attachments: staged)
            return .result()
        } catch {
            for image in staged { await AttachmentStore.shared.remove(image) }
            throw error
        }
    }
}

@available(iOS 27.0, *)
private func roleMessageText(_ content: AttributedString?, links: [URL]) -> String {
    let text = content.map { String($0.characters) } ?? ""
    return ([text] + links.map(\.absoluteString).filter { !text.contains($0) })
        .filter { !$0.isEmpty }.joined(separator: "\n")
}

/// Makes the Genn AI conversation currently visible in our own app
/// discoverable as onscreen context to Apple Intelligence and Siri.
struct SiriChatOnscreenContext: ViewModifier {
    let conversationID: UUID

    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 27.0, *) {
            content.appEntityIdentifier(
                EntityIdentifier(for: SiriChatThread.self, identifier: conversationID)
            )
        } else {
            content
        }
    }
}


/// Per-bubble annotation: Siri can resolve "this message" on the Genn AI screen.
/// Only real, non-local user messages are discoverable.
struct SiriMessageOnscreenContext: ViewModifier {
    let messageID: UUID
    let isEligible: Bool

    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 27.0, *), isEligible {
            content.appEntityIdentifier(
                EntityIdentifier(for: SiriSentMessage.self, identifier: messageID)
            )
        } else {
            content
        }
    }
}

@available(iOS 27.0, *)
@AppEntity(schema: .messages.conversation)
struct SiriChatThread: AppEntity {
    static let defaultQuery = SiriChatThreadLookup()

    var id: UUID
    var recipients: [SiriChatRole]
    var displayName: String
    var previewText: AttributedString
    var conversationName: String?
    var isRead: Bool
    var attributes: Set<SiriThreadAttribute>
    var dateLastActive: Date?

    @MainActor
    init(_ conversation: Conversation, store: ChatStore) {
        let role = store.persona(for: conversation)
        id = conversation.id
        recipients = [SiriChatRole(id: role.id, name: role.name)]
        displayName = role.name
        let excerpt = conversation.messages.last {
            $0.localOnly != true && $0.isError != true &&
                !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }.map { String($0.text.prefix(160)) } ?? ""
        previewText = AttributedString(excerpt)
        conversationName = nil
        isRead = conversation.isUnread != true
        attributes = conversation.isPinned == true ? [.favorited] : []
        dateLastActive = conversation.updatedAt
    }

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(displayName)") }

    struct SiriChatThreadLookup: EntityQuery {
        @Dependency private var store: ChatStore

        @MainActor
        func entities(for identifiers: [UUID]) async throws -> [SiriChatThread] {
            let visible = store.visibleConversations.filter { !store.personaIsDeleted(for: $0) }
            return identifiers.compactMap { id in
                visible.first { $0.id == id }.map { SiriChatThread($0, store: store) }
            }
        }
    }
}

@available(iOS 27.0, *)
@AppEntity(schema: .messages.message)
struct SiriSentMessage: AppEntity {
    static let defaultQuery = SiriSentMessageLookup()

    var id: UUID
    var messageType: RoleMessageType
    var author: SiriChatRole
    var isRead: Bool
    var attributes: Set<RoleMessageAttribute>
    var conversation: SiriChatThread
    var date: Date
    var subject: AttributedString?
    var body: AttributedString?
    var attachments: [IntentFile]
    var audioMessage: IntentFile?
    var customAttachments: [RoleMessageAttachment]
    var locations: [PlaceDescriptor]
    var links: [LinkMetadata]
    var messageEffect: RoleMessageEffect?
    var reaction: RoleMessageReaction?
    var referencedMessage: SiriSentMessage?
    var notificationIdentifier: String?

    @MainActor
    init(message: ChatMessage, conversation: Conversation, store: ChatStore) {
        id = message.id
        author = SiriChatRole(id: store.activeIdentityID ?? Identity.defaultID, name: store.siriSenderName, isMe: true)
        self.conversation = SiriChatThread(conversation, store: store)
        date = message.createdAt ?? conversation.updatedAt
        body = AttributedString(message.text)
        messageType = .unspecified
        isRead = true
        attributes = []
        subject = nil
        attachments = (message.attachments ?? []).map { image in
            IntentFile(fileURL: AttachmentStore.shared.fileURL(filename: image.filename),
                       filename: image.filename,
                       type: UTType(filenameExtension: image.pathExtension) ?? .image)
        }
        audioMessage = nil
        customAttachments = []
        locations = []
        links = []
        messageEffect = nil
        reaction = nil
        referencedMessage = nil
        notificationIdentifier = nil
    }

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(body ?? "")", subtitle: "\(conversation.displayName)")
    }

    struct SiriSentMessageLookup: EntityQuery {
        @Dependency private var store: ChatStore

        @MainActor
        func entities(for identifiers: [UUID]) async throws -> [SiriSentMessage] {
            var result: [UUID: SiriSentMessage] = [:]
            let requested = Set(identifiers)
            for conversation in store.visibleConversations where !store.personaIsDeleted(for: conversation) {
                for message in conversation.messages where requested.contains(message.id) &&
                    message.role == .user && message.localOnly != true {
                    result[message.id] = SiriSentMessage(message: message, conversation: conversation, store: store)
                }
            }
            return identifiers.compactMap { result[$0] }
        }
    }
}

@available(iOS 27.0, *)
@AppEnum(schema: .messages.conversationAttribute)
enum SiriThreadAttribute: String, AppEnum {
    case favorited
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [.favorited: "置顶"]
}

@available(iOS 27.0, *)
@AppEnum(schema: .messages.messageType)
enum RoleMessageType: String, AppEnum {
    case unspecified
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [.unspecified: "文字"]
}

@available(iOS 27.0, *)
@AppEnum(schema: .messages.messageAttribute)
enum RoleMessageAttribute: String, AppEnum {
    case favorited
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [.favorited: "收藏"]
}

@available(iOS 27.0, *)
@AppEnum(schema: .messages.messageEffect)
enum RoleMessageEffect: String, AppEnum {
    case love
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [.love: "爱心"]
}

@available(iOS 27.0, *)
@AppEnum(schema: .messages.customReaction)
enum SiriCustomReaction: String, AppEnum {
    case sticker
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [.sticker: "贴纸"]
}

@available(iOS 27.0, *)
@UnionValue
enum RoleMessageReaction: Sendable {
    case customReaction(SiriCustomReaction)
}

@available(iOS 27.0, *)
@AppEntity(schema: .messages.customAttachment)
struct RoleMessageAttachment: AppEntity {
    static let defaultQuery = RoleMessageAttachmentLookup()
    var id: UUID
    var sourceName: AttributedString?
    var description: AttributedString?
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "附件") }

    struct RoleMessageAttachmentLookup: EntityQuery {
        func entities(for identifiers: [UUID]) async throws -> [RoleMessageAttachment] { [] }
    }
}
