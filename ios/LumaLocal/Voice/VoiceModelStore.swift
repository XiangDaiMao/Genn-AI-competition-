import CryptoKit
import Foundation
import Observation

enum VoiceLanguage: String, CaseIterable, Identifiable {
    case mandarin = "zh-CN", english = "en-US"

    var id: Self { self }
    var title: String { self == .mandarin ? "普通话" : "英语" }
}

enum VoiceDownloadSource: String, CaseIterable, Identifiable {
    case official
    case customMirror

    var id: Self { self }
    var title: String {
        switch self {
        case .official: "官方源 (alphacephei.com)"
        case .customMirror: "自定义镜像 (HTTPS)"
        }
    }
}

@MainActor @Observable
final class VoiceModelStore {
    private(set) var englishInstalled: Bool
    private(set) var busy = false
    var message: String?
    var downloadSource: VoiceDownloadSource {
        didSet { preferences.set(downloadSource.rawValue, forKey: "voice.downloadSource") }
    }
    var customMirrorURLString: String {
        didSet { preferences.set(customMirrorURLString, forKey: "voice.customMirrorURL") }
    }

    private let directory: URL
    private let preferences: UserDefaults
    @ObservationIgnored private var transfer: Task<Void, Never>?

    static let modelName = "vosk-model-small-en-us-0.15"
    static let downloadURL = URL(string: "https://alphacephei.com/vosk/models/\(modelName).zip")!
    static let digest = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"

    init(directory: URL? = nil, preferences: UserDefaults = .standard) {
        self.directory = directory ?? URL.applicationSupportDirectory.appending(path: "LumaLocal/SpeechModels")
        self.preferences = preferences
        self.downloadSource = VoiceDownloadSource(
            rawValue: preferences.string(forKey: "voice.downloadSource") ?? ""
        ) ?? .official
        self.customMirrorURLString = preferences.string(forKey: "voice.customMirrorURL") ?? ""
        englishInstalled = Self.hasModel(self.directory.appending(path: Self.modelName))
    }

    var resolvedDownloadURL: URL? {
        switch downloadSource {
        case .official:
            return Self.downloadURL
        case .customMirror:
            let trimmed = customMirrorURLString.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let url = URL(string: trimmed), url.scheme == "https", url.host != nil else { return nil }
            return url
        }
    }

    var englishDirectory: URL { directory.appending(path: Self.modelName) }

    func install(from source: URL? = nil) {
        guard !busy, !englishInstalled else { return }
        if source == nil && resolvedDownloadURL == nil {
            message = "请先填写有效的 HTTPS 镜像地址，或切换官方源 / 导入离线 ZIP。"
            return
        }
        busy = true
        message = source == nil ? "正在下载英语语音模型…" : "正在导入英语语音模型…"
        let remoteURL = resolvedDownloadURL ?? Self.downloadURL
        transfer = Task {
            defer { busy = false; transfer = nil }
            do {
                let archive: Data
                if let source {
                    archive = try await Task.detached {
                        let access = source.startAccessingSecurityScopedResource()
                        defer { if access { source.stopAccessingSecurityScopedResource() } }
                        let attributes = try FileManager.default.attributesOfItem(atPath: source.path)
                        guard let size = (attributes[.size] as? NSNumber)?.intValue,
                              size <= PortableZip.maximumArchive else { throw PortableZip.Failure.tooLarge }
                        return try Data(contentsOf: source, options: .mappedIfSafe)
                    }.value
                } else {
                    let config = URLSessionConfiguration.ephemeral
                    config.timeoutIntervalForRequest = 30
                    config.timeoutIntervalForResource = 300
                    let session = URLSession(configuration: config)
                    defer { session.finishTasksAndInvalidate() }
                    let (url, response) = try await session.download(from: remoteURL)
                    defer { try? FileManager.default.removeItem(at: url) }
                    guard let http = response as? HTTPURLResponse, http.statusCode == 200,
                          http.url?.scheme == "https", ModelDownloader.receivedBytes(at: url) == 41_205_931 else {
                        throw ModelDownloadError.invalidResponse
                    }
                    archive = try Data(contentsOf: url)
                    let hash = SHA256.hash(data: archive).map { String(format: "%02x", $0) }.joined()
                    guard hash == Self.digest else { throw ModelDownloadError.checksumMismatch }
                }
                try Task.checkCancellation()
                message = "正在安装英语语音模型…"
                let destination = englishDirectory
                let installer = Task.detached { try Self.installArchive(archive, at: destination) }
                try await withTaskCancellationHandler {
                    try await installer.value
                } onCancel: { installer.cancel() }
                englishInstalled = true
                message = "英语语音模型已安装。"
            } catch {
                englishInstalled = Self.hasModel(englishDirectory)
                if Task.isCancelled {
                    message = "已取消安装。"
                } else if source == nil {
                    message = "\(error.localizedDescription)（如在大陆网络受限，可配置镜像链接或改用下方「导入英语模型 ZIP」）"
                } else {
                    message = error.localizedDescription
                }
            }
        }
    }

    func cancel() { transfer?.cancel() }

    func removeEnglish() {
        guard !busy, englishInstalled else { return }
        do {
            try FileManager.default.removeItem(at: englishDirectory)
            englishInstalled = false
            message = "英语语音模型已移除。"
        } catch {
            message = error.localizedDescription
        }
    }

    nonisolated static func installArchive(_ data: Data, at destination: URL) throws {
        let entries = try PortableZip.unpack(data) { _ in true }
        let marker = "am/final.mdl"
        let roots = entries.keys.filter { $0 == marker || $0.hasSuffix("/" + marker) }
        guard roots.count == 1, let root = roots.first else { throw PortableZip.Failure.invalid }
        let prefix = String(root.dropLast(marker.count))
        let manager = FileManager.default
        let staging = destination.deletingLastPathComponent().appending(path: ".voice-\(UUID().uuidString)")
        defer { try? manager.removeItem(at: staging) }
        for (path, bytes) in entries where path.hasPrefix(prefix) {
            try Task.checkCancellation()
            let components = path.dropFirst(prefix.count).split(separator: "/", omittingEmptySubsequences: false)
            guard components.count > 1, let category = components.first,
                  ["am", "conf", "graph", "ivector"].contains(category) else { continue }
            guard components.allSatisfy({ !$0.isEmpty && $0 != ".." && $0 != "." && !$0.contains("\\") }) else {
                throw PortableZip.Failure.invalid
            }
            let target = components.reduce(staging) { $0.appending(path: String($1)) }
            try manager.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
            try bytes.write(to: target)
        }
        guard hasModel(staging) else { throw PortableZip.Failure.invalid }
        try Task.checkCancellation()
        try manager.moveItem(at: staging, to: destination)
    }

    nonisolated private static func hasModel(_ directory: URL) -> Bool {
        let files = FileManager.default
        return files.fileExists(atPath: directory.appending(path: "am/final.mdl").path) &&
            files.fileExists(atPath: directory.appending(path: "conf/model.conf").path) &&
            files.fileExists(atPath: directory.appending(path: "graph/HCLr.fst").path) &&
            files.fileExists(atPath: directory.appending(path: "graph/Gr.fst").path)
    }
}
