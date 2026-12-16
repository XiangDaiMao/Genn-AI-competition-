import Foundation
import Observation

/// 身份清单的持久化与当前身份切换。
/// 默认身份固定使用旧的 `LumaLocal/chat.json`，其它身份落在独立子目录。
@MainActor @Observable
final class IdentityStore {
    private struct Snapshot: Codable {
        var identities: [Identity]
        var activeIdentityID: UUID
    }

    private(set) var identities: [Identity] = [.default]
    private(set) var activeIdentityID: Identity.ID = Identity.defaultID
    var error: String?

    private let file: URL
    private var canWrite = true

    private let rootDirectory: URL

    var activeIdentity: Identity {
        identities.first { $0.id == activeIdentityID } ?? .default
    }

    init(file: URL? = nil) {
        self.file = file ?? URL.applicationSupportDirectory
            .appending(path: "LumaLocal", directoryHint: .isDirectory)
            .appending(path: "identities.json")
        rootDirectory = self.file.deletingLastPathComponent()
        do {
            let snapshot = try JSONDecoder().decode(Snapshot.self, from: Data(contentsOf: self.file))
            var list = snapshot.identities
            if !list.contains(where: { $0.id == Identity.defaultID }) { list.insert(.default, at: 0) }
            identities = list
            activeIdentityID = list.contains(where: { $0.id == snapshot.activeIdentityID })
                ? snapshot.activeIdentityID
                : (list.first?.id ?? Identity.defaultID)
        } catch CocoaError.fileReadNoSuchFile {
            identities = [.default]
            activeIdentityID = Identity.defaultID
        } catch {
            identities = [.default]
            activeIdentityID = Identity.defaultID
            canWrite = false
            self.error = "无法读取本机的身份资料。请先恢复资料文件。"
        }
    }

    @discardableResult
    func create(name: String, avatarSymbol: String) -> Bool {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSymbol = avatarSymbol.trimmingCharacters(in: .whitespacesAndNewlines)
        let identity = Identity(
            name: trimmedName.isEmpty ? "新身份" : String(trimmedName.prefix(32)),
            avatarSymbol: trimmedSymbol.isEmpty ? "person.crop.circle.fill" : trimmedSymbol
        )
        var next = identities
        next.append(identity)
        guard persist(Snapshot(identities: next, activeIdentityID: activeIdentityID)) else { return false }
        identities = next
        return true
    }

    @discardableResult
    func select(_ id: Identity.ID) -> Bool {
        guard identities.contains(where: { $0.id == id }) else { return false }
        if activeIdentityID == id { return true }
        guard persist(Snapshot(identities: identities, activeIdentityID: id)) else { return false }
        activeIdentityID = id
        return true
    }

    func updateProfile(_ profile: Identity) -> Bool {
        let trimmed = profile.name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let index = identities.firstIndex(where: { $0.id == profile.id }) else { return false }
        var next = identities
        next[index].name = String(trimmed.prefix(32))
        let bio = profile.bio?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        next[index].bio = bio.isEmpty ? nil : String(bio.prefix(500))
        next[index].avatar = profile.avatar
        guard persist(Snapshot(identities: next, activeIdentityID: activeIdentityID)) else { return false }
        identities = next
        return true
    }

    @discardableResult
    func upsertImported(_ imported: [Identity]) -> Int {
        guard !imported.isEmpty else { return 0 }
        let (merged, added) = FullBackup.mergeIdentities(identities, imported)
        guard merged != identities else { return 0 }
        guard persist(Snapshot(identities: merged, activeIdentityID: activeIdentityID)) else { return 0 }
        identities = merged
        return added
    }

    /// 至少保留 1 个身份；删除当前身份时切回默认身份，并移除其独立数据目录。
    func remove(_ id: Identity.ID) {
        guard id != Identity.defaultID,
              let index = identities.firstIndex(where: { $0.id == id }) else { return }
        var next = identities
        next.remove(at: index)
        var nextActive = activeIdentityID
        if activeIdentityID == id {
            nextActive = next.contains(where: { $0.id == Identity.defaultID })
                ? Identity.defaultID
                : (next.first?.id ?? Identity.defaultID)
        }
        guard persist(Snapshot(identities: next, activeIdentityID: nextActive)) else { return }
        identities = next
        activeIdentityID = nextActive
        let directory = dataFile(for: id).deletingLastPathComponent()
        try? FileManager.default.removeItem(at: directory)
    }

    /// 纯计算，不访问任何隔离状态：默认身份 → 旧 chat.json；其它 → 独立目录。
    nonisolated func dataFile(for id: Identity.ID) -> URL {
        if id == Identity.defaultID {
            return rootDirectory.appending(path: "chat.json")
        }
        return rootDirectory
            .appending(path: "Identities", directoryHint: .isDirectory)
            .appending(path: id.uuidString, directoryHint: .isDirectory)
            .appending(path: "chat.json")
    }

    private func persist(_ snapshot: Snapshot) -> Bool {
        guard canWrite else {
            error = "无法保存本机身份资料。"
            return false
        }
        do {
            try FileManager.default.createDirectory(
                at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            let encoded = try JSONEncoder().encode(snapshot)
            #if os(iOS)
            try encoded.write(to: file, options: [.atomic, .completeFileProtectionUnlessOpen])
            #else
            try encoded.write(to: file, options: .atomic)
            #endif
            return true
        } catch {
            self.error = "无法保存本机身份资料。"
            return false
        }
    }
}
