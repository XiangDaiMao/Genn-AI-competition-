import Foundation
import CryptoKit

/// 单个本地模型专属的推理配置（对齐 Android `domain/ModelSettings.kt`）。
///
/// 每个模型一套，互不覆盖；`LocalModel.generation == nil` 表示「未单独配置过」，
/// 此时 `effectiveGeneration` 按 Android `ModelSettings.defaultsFor` 生成默认值
/// （名称含 `e4b` 的模型温度更保守：0.65）。
struct LocalGenerationSettings: Codable, Hashable, Sendable {
    enum Backend: String, Codable, CaseIterable, Hashable, Sendable {
        case automatic, cpu, gpu

        var title: String {
            switch self {
            case .automatic: "自动"
            case .cpu: "CPU"
            case .gpu: "GPU"
            }
        }

        func attempts(supportsGPU: Bool) -> [Self] {
            self != .cpu && supportsGPU ? [.gpu, .cpu] : [.cpu]
        }
    }

    /// Android `LumaSettings.DEFAULT_SYSTEM_PROMPT`（英文 offline 默认文案）。
    static let defaultSystemPrompt = PromptComposer.androidDefaultSystemPrompt

    var temperature: Double = 0.8
    var topP: Double = 0.95
    var topK: Int = 40
    var maxTokens: Int = 1024
    var contextTokens: Int = 4096
    var systemPrompt: String = LocalGenerationSettings.defaultSystemPrompt
    var backend: Backend?

    var effectiveBackend: Backend { backend ?? .automatic }

    static let `default` = LocalGenerationSettings()

    /// 与 Android `ModelSettings.defaultsFor(modelId, modelName)` 对齐：
    /// E4B 使用更保守的温度，其余模型用默认值。
    static func defaults(for modelName: String) -> LocalGenerationSettings {
        var settings = LocalGenerationSettings()
        if modelName.range(of: "e4b", options: .caseInsensitive) != nil {
            settings.temperature = 0.65
        }
        return settings
    }

    /// 与 Android `ModelSettings.sanitized()` 完全一致的范围修正。
    func sanitized() -> LocalGenerationSettings {
        var settings = self
        settings.temperature = min(max(temperature, 0), 2)
        settings.topP = min(max(topP, 0.05), 1)
        settings.topK = min(max(topK, 1), 100)
        settings.maxTokens = min(max(maxTokens, 64), 8192)
        settings.contextTokens = min(max(contextTokens, 1024), 32768)
        if systemPrompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            settings.systemPrompt = Self.defaultSystemPrompt
        }
        return settings
    }
}

struct LocalModel: Codable, Identifiable, Hashable {
    enum Format: String, Codable, Hashable {
        case gguf, litertlm
    }

    let id: UUID
    let name: String
    let byteCount: Int64
    var catalogID: String?
    var format: Format?
    /// 该模型专属的推理参数（Optional：旧 profile 没有该字段时解码为 nil，
    /// 由 `effectiveGeneration` 回退到 Android 默认值）。
    var generation: LocalGenerationSettings?
    /// 保存已成功改用 CPU 的 LiteRT 模型，重新启动后仍避开失败的 GPU 路径。
    var requiresCPUFallback: Bool?

    var fileFormat: Format { format ?? .gguf }

    /// 推理实际使用的参数：已保存值（sanitize 后），或按模型名生成的默认值。
    var effectiveGeneration: LocalGenerationSettings {
        (generation ?? .defaults(for: name)).sanitized()
    }
}

enum ReplySource: String, Codable {
    case local, cloud, appleIntelligence
}

actor LocalModelFiles {
    let directory: URL

    init(directory: URL) {
        self.directory = directory
    }

    nonisolated func url(for id: LocalModel.ID, format: LocalModel.Format = .gguf) -> URL {
        directory.appending(path: "\(id.uuidString).\(format.rawValue)")
    }

    func importFile(_ source: URL) throws -> LocalModel {
        guard let format = LocalModel.Format(rawValue: source.pathExtension.lowercased()) else {
            throw ImportError.unsupportedFormat
        }
        let access = source.startAccessingSecurityScopedResource()
        defer { if access { source.stopAccessingSecurityScopedResource() } }

        let id = UUID()
        let destination = url(for: id, format: format)
        let staging = directory.appending(path: "\(id.uuidString).partial")
        let manager = FileManager.default
        try manager.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? manager.removeItem(at: staging) }

        let coordinator = NSFileCoordinator()
        var coordinationError: NSError?
        var result: Result<Int64, Error>?
        coordinator.coordinate(readingItemAt: source, options: [], error: &coordinationError) { readable in
            result = Result {
                let size = try Self.validate(readable, format: format)
                try manager.copyItem(at: readable, to: staging)
                return size
            }
        }
        if let coordinationError { throw coordinationError }
        guard let result else { throw ImportError.unavailable }
        let size = try result.get()
        try manager.moveItem(at: staging, to: destination)
        return LocalModel(id: id, name: source.deletingPathExtension().lastPathComponent,
                          byteCount: size, format: format)
    }

    func installDownload(_ file: URL, model: CatalogModel) throws -> LocalModel {
        let size = try Self.validate(file, format: model.format)
        guard size == model.byteCount else { throw ModelDownloadError.sizeMismatch }

        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        var hash = SHA256()
        while let chunk = try handle.read(upToCount: 1024 * 1024), !chunk.isEmpty {
            try Task.checkCancellation()
            hash.update(data: chunk)
        }
        let digest = hash.finalize().map { String(format: "%02x", $0) }.joined()
        guard digest == model.sha256 else { throw ModelDownloadError.checksumMismatch }
        try Task.checkCancellation()

        let id = UUID()
        let manager = FileManager.default
        try manager.createDirectory(at: directory, withIntermediateDirectories: true)
        try manager.moveItem(at: file, to: url(for: id, format: model.format))
        return LocalModel(id: id, name: model.name, byteCount: size, catalogID: model.id, format: model.format)
    }

    func remove(_ model: LocalModel) throws {
        try FileManager.default.removeItem(at: url(for: model.id, format: model.fileFormat))
    }

    private static func validate(_ url: URL, format: LocalModel.Format) throws -> Int64 {
        let info = try FileManager.default.attributesOfItem(atPath: url.path)
        guard info[.type] as? FileAttributeType == .typeRegular,
              let size = (info[.size] as? NSNumber)?.int64Value, size >= 24 else {
            throw ImportError.unsupportedFormat
        }
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        let header = try handle.read(upToCount: 8) ?? Data()
        if format == .litertlm {
            guard header == Data("LITERTLM".utf8) else { throw ImportError.unsupportedFormat }
            return size
        }
        guard header.count == 8,
              header.prefix(4).elementsEqual([0x47, 0x47, 0x55, 0x46]),
              header.suffix(3).allSatisfy({ $0 == 0 }), [2, 3].contains(header[4]) else {
            throw ImportError.invalidGGUF
        }
        return size
    }

    enum ImportError: LocalizedError {
        case invalidGGUF, unavailable, unsupportedFormat

        var errorDescription: String? {
            switch self {
            case .invalidGGUF: "请选择有效的 GGUF v2 或 v3 模型文件。"
            case .unsupportedFormat: "请选择完整的 GGUF 或 LiteRT-LM 模型文件。"
            case .unavailable: "无法读取所选文件。请在「文件」中确认它已下载。"
            }
        }
    }
}
