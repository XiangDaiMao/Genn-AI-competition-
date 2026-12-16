import Foundation

enum MomentBackup {
    enum Failure: LocalizedError {
        case noData, invalidData
        var errorDescription: String? {
            self == .noData ? "备份内没有可恢复的朋友圈动态。" : "朋友圈数据格式无效或存在重复记录。"
        }
    }

    struct Imported {
        let moments: [Moment]
        let savedImages: [ImageAttachment]
    }

    private struct Payload: Codable {
        let version: Int?
        let identityName: String?
        let exportedAt: Int64?
        let moments: [Post]
        let comments: [Comment]?
        let likes: [Like]?
    }

    private struct Post: Codable {
        let id: Int64
        let authorType: String?
        let roleId: Int64?
        let targetRoleId: Int64?
        let content: String?
        let createdAt: Int64?
        let images: [String]?
        let iosAuthorID: UUID?
    }

    private struct Comment: Codable {
        let id: Int64
        let momentId: Int64
        let authorType: String?
        let roleId: Int64?
        let content: String?
        let createdAt: Int64?
        let iosAuthorID: UUID?
    }

    private struct Like: Codable {
        let id: Int64
        let momentId: Int64
        let actorType: String?
        let roleId: Int64?
        let createdAt: Int64?
        var iosActorID: UUID?
    }

    static func makeArchive(moments: [Moment], identity: Identity, attachments: AttachmentStore = .shared) async throws -> Data {
        var entries: [String: Data] = [:]
        var imageMap: [String: String] = [:]
        var posts: [Post] = []
        var comments: [Comment] = []
        var likes: [Like] = []
        for (index, moment) in moments.enumerated() {
            try Task.checkCancellation()
            let id = Int64(index + 1)
            var images: [String] = []
            for attachment in moment.attachments {
                let reference = "file:///luma-backup/" + attachment.filename
                if imageMap[reference] == nil {
                    guard let url = await attachments.url(for: attachment) else { throw Failure.invalidData }
                    let name = "images/img_\(imageMap.count).jpg"
                    entries[name] = try Data(contentsOf: url, options: .mappedIfSafe)
                    imageMap[reference] = name
                }
                images.append(reference)
            }
            posts.append(Post(id: id, authorType: moment.authorPersonaID == nil ? "user" : "ai",
                              roleId: roleID(moment.authorPersonaID, android: moment.androidRoleID),
                              targetRoleId: moment.targetAndroidRoleID ?? 0, content: moment.text,
                              createdAt: milliseconds(moment.createdAt), images: images,
                              iosAuthorID: moment.authorPersonaID))
            for comment in moment.comments ?? [] {
                comments.append(Comment(id: Int64(comments.count + 1), momentId: id,
                                        authorType: comment.authorPersonaID == nil ? "user" : "ai",
                                        roleId: roleID(comment.authorPersonaID, android: comment.androidRoleID),
                                        content: comment.text, createdAt: milliseconds(comment.createdAt),
                                        iosAuthorID: comment.authorPersonaID))
            }
            if moment.liked {
                likes.append(Like(id: Int64(likes.count + 1), momentId: id, actorType: "user",
                                  roleId: 0, createdAt: milliseconds(moment.createdAt)))
            }
            for role in moment.androidRoleLikes ?? [] {
                likes.append(Like(id: Int64(likes.count + 1), momentId: id, actorType: "ai",
                                  roleId: role, createdAt: milliseconds(moment.createdAt)))
            }
            for role in moment.roleLikes ?? [] {
                likes.append(Like(id: Int64(likes.count + 1), momentId: id, actorType: "ai",
                                  roleId: roleID(role, android: nil), createdAt: milliseconds(moment.createdAt),
                                  iosActorID: role))
            }
        }
        let payload = Payload(version: 2, identityName: identity.name, exportedAt: milliseconds(Date()),
                              moments: posts, comments: comments, likes: likes)
        let encoder = JSONEncoder()
        entries["data.json"] = try encoder.encode(payload)
        entries["image_map.json"] = try encoder.encode(imageMap)
        return try PortableZip.pack(entries)
    }

    static func readArchive(_ archive: Data, identityID: Identity.ID,
                            attachments: AttachmentStore = .shared) async throws -> Imported {
        let entries = try PortableZip.unpack(archive)
        guard let data = entries["data.json"] else { throw Failure.invalidData }
        let decoder = JSONDecoder()
        let payload = try decoder.decode(Payload.self, from: data)
        guard !payload.moments.isEmpty else { throw Failure.noData }
        if let version = payload.version, !(1...2).contains(version) { throw Failure.invalidData }
        guard Set(payload.moments.map(\.id)).count == payload.moments.count else { throw Failure.invalidData }
        let imageMap = try entries["image_map.json"].map { try decoder.decode([String: String].self, from: $0) } ?? [:]
        let comments = Dictionary(grouping: payload.comments ?? [], by: \.momentId)
        let likes = Dictionary(grouping: payload.likes ?? [], by: \.momentId)
        var saved: [String: ImageAttachment] = [:]
        var restored: [Moment] = []
        do {
            for post in payload.moments {
                try Task.checkCancellation()
                let role = post.authorType == "ai" ? post.roleId : nil
                let reactions = likes[post.id] ?? []
                let roleLikes = reactions.filter { $0.actorType == "ai" }
                let androidLikes = Set(roleLikes.filter { $0.iosActorID == nil }.compactMap(\.roleId)).sorted()
                let iOSLikes = Set(roleLikes.compactMap(\.iosActorID)).sorted { $0.uuidString < $1.uuidString }
                let userLiked = reactions.contains { ($0.actorType ?? "user") == "user" }
                var moment = Moment(text: post.content ?? "",
                                    authorPersonaID: author(post.authorType, post.iosAuthorID, role),
                                    identityID: identityID, createdAt: date(post.createdAt),
                                    liked: userLiked,
                                    likes: androidLikes.count + iOSLikes.count + (userLiked ? 1 : 0))
                moment.androidRoleID = role
                moment.targetAndroidRoleID = post.targetRoleId
                moment.androidRoleLikes = androidLikes.isEmpty ? nil : androidLikes
                moment.roleLikes = iOSLikes.isEmpty ? nil : iOSLikes
                moment.comments = (comments[post.id] ?? []).sorted { ($0.createdAt ?? 0) < ($1.createdAt ?? 0) }.map {
                    Moment.Comment(text: $0.content ?? "", createdAt: date($0.createdAt),
                                   authorPersonaID: author($0.authorType, $0.iosAuthorID, $0.roleId),
                                   androidRoleID: $0.authorType == "ai" ? $0.roleId : nil)
                }
                var pictures: [ImageAttachment] = []
                for reference in post.images ?? [] {
                    guard let name = imageMap[reference], let bytes = entries[name] else { continue }
                    if let previous = saved[name] {
                        pictures.append(previous)
                    } else {
                        let picture = try await attachments.save(imageData: bytes, suggestedName: name)
                        saved[name] = picture
                        pictures.append(picture)
                    }
                }
                moment.images = pictures.isEmpty ? nil : pictures
                restored.append(moment)
            }
        } catch {
            for picture in saved.values { await attachments.remove(picture) }
            throw error
        }
        return Imported(moments: restored, savedImages: Array(saved.values))
    }

    private static func roleID(_ author: UUID?, android: Int64?) -> Int64 {
        if let android { return android }
        guard let author else { return 0 }
        return Int64(author.uuidString.replacingOccurrences(of: "-", with: "").prefix(15), radix: 16) ?? 0
    }

    private static func author(_ type: String?, _ iosID: UUID?, _ role: Int64?) -> UUID? {
        guard type == "ai" else { return nil }
        if let iosID { return iosID }
        let encoded = String(format: "%016llX", UInt64(bitPattern: role ?? 0))
        let suffix = String(encoded.prefix(4)) + "-" + String(encoded.suffix(12))
        return UUID(uuidString: "4C554D41-414E-4452-" + suffix)
    }

    private static func milliseconds(_ date: Date) -> Int64 { Int64(date.timeIntervalSince1970 * 1_000) }
    private static func date(_ value: Int64?) -> Date {
        let seconds = Double(min(max(0, value ?? 0), 253_402_300_799_000)) / 1_000
        return Date(timeIntervalSince1970: seconds)
    }
}
