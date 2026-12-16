import Foundation
import Observation

/// 朋友圈数据的持久化与按身份过滤。createdAt 降序；写入全部走原子持久化。
@MainActor @Observable
final class MomentsStore {
    private(set) var moments: [Moment] = []
    var error: String?

    private let file: URL
    private var canWrite = true

    private static let defaultFile: URL = URL.applicationSupportDirectory
        .appending(path: "LumaLocal", directoryHint: .isDirectory)
        .appending(path: "moments.json")

    init(file: URL? = nil) {
        self.file = file ?? Self.defaultFile
        do {
            let loaded = try JSONDecoder().decode([Moment].self, from: Data(contentsOf: self.file))
            moments = loaded.sorted { $0.createdAt > $1.createdAt }
        } catch CocoaError.fileReadNoSuchFile {
            moments = []
        } catch {
            moments = []
            canWrite = false
            self.error = "无法读取本机的朋友圈资料。请先恢复资料文件。"
        }
    }

    @discardableResult
    func publish(
        text: String,
        authorPersonaID: UUID?,
        identityID: UUID?,
        image: ImageAttachment? = nil,
        images: [ImageAttachment] = [],
        location: String? = nil,
        mentionedRoles: [Persona.ID] = [],
        visibility: MomentVisibility = .everyone,
        visibleRoles: [Persona.ID] = []
    ) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty || image != nil || !images.isEmpty else { return false }
        var moment = Moment(
            text: trimmed,
            authorPersonaID: authorPersonaID,
            identityID: identityID ?? Identity.defaultID,
            image: image
        )
        if !images.isEmpty { moment.images = Array(images.prefix(3)) }
        moment.visibility = visibility
        moment.visibleRoleIDs = visibility == .selected ? Array(Set(visibleRoles)) : nil
        moment.mentionedRoleIDs = Array(Set(mentionedRoles)).filter { moment.isVisible(to: $0) }
        moment.locationName = location?.trimmingCharacters(in: .whitespacesAndNewlines)
        if moment.locationName?.isEmpty == true { moment.locationName = nil }
        var next = moments
        next.append(moment)
        return persist(next.sorted { $0.createdAt > $1.createdAt })
    }

    func like(_ id: Moment.ID, identityID: Identity.ID?) {
        var next = moments
        guard let index = index(of: id, identityID: identityID) else { return }
        let wasLiked = next[index].liked
        let count = next[index].likeCount
        next[index].liked = !wasLiked
        next[index].likes = max(0, count + (wasLiked ? -1 : 1))
        _ = persist(next)
    }

    @discardableResult
    func setRoleLike(_ liked: Bool, roleID: Persona.ID, on id: Moment.ID, identityID: Identity.ID,
                     using chat: ChatStore) -> Bool {
        guard chat.activeIdentityID == identityID,
              chat.visiblePersonas.contains(where: { $0.id == roleID }),
              let index = index(of: id, identityID: identityID),
              moments[index].isVisible(to: roleID) else { return false }
        var roles = moments[index].roleLikes ?? []
        guard roles.contains(roleID) != liked else { return true }
        if liked { roles.append(roleID) } else { roles.removeAll { $0 == roleID } }
        var next = moments
        next[index].likes = max(0, next[index].likeCount + (liked ? 1 : -1))
        next[index].roleLikes = roles.isEmpty ? nil : roles
        return persist(next)
    }

    /// 依策略让角色对最新发布的动态适度自动点赞（受开关与单条上限控制）。
    @discardableResult
    func applyAutoRoleLikesOnLatestMoment(identityID: Identity.ID?, using chat: ChatStore) -> Int {
        let resolvedIdentity = identityID ?? Identity.defaultID
        guard chat.activeIdentityID == resolvedIdentity,
              let targetMoment = moments.first(where: { $0.identityID == resolvedIdentity }) else { return 0 }
        let likers = AutoRoleLikePolicy.eligibleLikers(
            for: targetMoment,
            personas: chat.visiblePersonas,
            worlds: chat.worlds,
            settings: chat.autoRoleLikeSettings
        )
        var added = 0
        for roleID in likers {
            if setRoleLike(true, roleID: roleID, on: targetMoment.id, identityID: resolvedIdentity, using: chat) {
                added += 1
            }
        }
        return added
    }

    func remove(_ id: Moment.ID, identityID: Identity.ID?) {
        var next = moments
        guard let index = index(of: id, identityID: identityID) else { return }
        next.remove(at: index)
        _ = persist(next)
    }

    @discardableResult
    func comment(_ text: String, on id: Moment.ID, identityID: Identity.ID?,
                 authorPersonaID: Persona.ID? = nil) -> Bool {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, let index = index(of: id, identityID: identityID),
              authorPersonaID.map({ moments[index].isVisible(to: $0) }) != false else { return false }
        var next = moments
        let comment = Moment.Comment(text: text, authorPersonaID: authorPersonaID)
        next[index].comments = (next[index].comments ?? []) + [comment]
        return persist(next)
    }

    func removeComment(_ commentID: Moment.Comment.ID, from id: Moment.ID, identityID: Identity.ID?) {
        guard let index = index(of: id, identityID: identityID),
              var comments = moments[index].comments,
              let commentIndex = comments.firstIndex(where: { $0.id == commentID && $0.authorPersonaID == nil }) else {
            return
        }
        comments.remove(at: commentIndex)
        var next = moments
        next[index].comments = comments
        _ = persist(next)
    }

    private func index(of id: Moment.ID, identityID: Identity.ID?) -> Int? {
        moments.firstIndex { $0.id == id && $0.identityID == (identityID ?? Identity.defaultID) }
    }

    /// identityID == nil 视为默认身份。
    func visible(for identityID: UUID?) -> [Moment] {
        let target = identityID ?? Identity.defaultID
        return moments.filter { $0.identityID == target }
    }

    func replaceFeed(_ restored: [Moment], for identityID: UUID) -> Bool {
        guard restored.allSatisfy({ $0.identityID == identityID }) else { return false }
        let others = moments.filter { $0.identityID != identityID }
        return persist((others + restored).sorted { $0.createdAt > $1.createdAt })
    }

    func merge(_ imported: [Moment]) -> Int? {
        let (merged, added) = FullBackup.mergeMoments(moments, imported)
        guard persist(merged) else { return nil }
        return added
    }

    func generate(as role: Persona, on momentID: Moment.ID? = nil, identity: Identity,
                  using chat: ChatStore, promptTemplate: String? = nil) async throws {
        guard canWrite else { throw GenerationFailure.save }
        let instruction: String
        if let momentID {
            guard let index = index(of: momentID, identityID: identity.id),
                  moments[index].isVisible(to: role.id) else { throw GenerationFailure.missing }
            let moment = moments[index]
            func author(_ id: Persona.ID?) -> String {
                guard let id else { return identity.name }
                return chat.visiblePersonas.first { $0.id == id }?.name ?? "某位朋友"
            }
            let previous = (moment.comments ?? []).map { "\(author($0.authorPersonaID))：\($0.text)" }.joined(separator: "\n")
            instruction = """
            你正在浏览本机朋友圈，看到一条动态：
            发布者：\(author(moment.authorPersonaID))
            内容：\(moment.text)
            已有评论：
            \(previous.isEmpty ? "（还没有人评论）" : previous)

            请以自己的身份和口吻写一条评论。只输出正文，不要署名、引号或解释。40 字以内，
            可以回应动态或已有评论，不要重复别人的话，也不要提及你是 AI。
            """
        } else if let template = promptTemplate, !template.isEmpty, chat.membershipLevel.allowsCustomMomentPrompt {
            instruction = template.replacingOccurrences(of: "{{role_name}}", with: role.name)
                .replacingOccurrences(of: "{{identity_name}}", with: identity.name)
        } else {
            instruction = """
            你现在要发布一条自己的朋友圈动态。只输出动态正文，不要标题、引号、解释、
            署名或「\(role.name)：」前缀。120 字以内，内容具体，符合你的身份和说话方式。
            使用自然的中文，避免模板式鸡汤，也不要提及你是 AI、模型或语言程序。
            """
        }

        let text = try await chat.generateStandalone(persona: role, instruction: instruction, identity: identity,
                                                     maximumTokens: momentID == nil ? 220 : 96)
        let saved: Bool
        if let momentID {
            guard index(of: momentID, identityID: identity.id) != nil else { throw GenerationFailure.missing }
            saved = comment(text, on: momentID, identityID: identity.id, authorPersonaID: role.id)
        } else {
            saved = publish(text: text, authorPersonaID: role.id, identityID: identity.id, image: nil)
            if saved {
                _ = applyAutoRoleLikesOnLatestMoment(identityID: identity.id, using: chat)
            }
        }
        guard saved else { throw GenerationFailure.save }
    }

    private enum GenerationFailure: LocalizedError {
        case missing, save

        var errorDescription: String? {
            switch self {
            case .missing: "动态不存在或属于另一个身份。"
            case .save: "无法保存生成的朋友圈内容。"
            }
        }
    }

    private func persist(_ next: [Moment]) -> Bool {
        guard canWrite else {
            error = "无法保存本机朋友圈资料。"
            return false
        }
        do {
            try FileManager.default.createDirectory(
                at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            let encoded = try JSONEncoder().encode(next)
            #if os(iOS)
            try encoded.write(to: file, options: [.atomic, .completeFileProtectionUnlessOpen])
            #else
            try encoded.write(to: file, options: .atomic)
            #endif
            moments = next
            return true
        } catch {
            self.error = "无法保存本机朋友圈资料。"
            return false
        }
    }
}
