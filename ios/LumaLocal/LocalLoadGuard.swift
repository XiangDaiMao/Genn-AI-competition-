import Foundation

// MARK: - 本地模型加载保护（对齐 Android `inference/LocalLoadGuard.kt`）

struct LoadGuardDecision: Equatable, Sendable {
    var allowed: Bool
    var requiredBytes: Int64
    var availableBytes: Int64
    var lowMemoryDevice: Bool

    var requiredMb: Int64 { requiredBytes >> 20 }
    var availableMb: Int64 { availableBytes >> 20 }

    var message: String? {
        if allowed { return nil }
        if lowMemoryDevice {
            return "系统正处于内存紧张状态，暂不加载本地模型，以免被系统杀掉。请关闭后台应用后重试。"
        }
        return "可用内存 \(availableMb)MB 低于加载所需约 \(requiredMb)MB，已阻止加载以避免闪退。可换用更小的模型。"
    }
}

enum LoadGuardPolicy {
    /// 与 `RouteEnvironment.requiredMemoryMb` 一致：权重 + 1/4 缓冲 + 512MB 余量。
    static func requiredBytes(modelBytes: Int64) -> Int64 {
        let clamped = max(0, modelBytes)
        return clamped + clamped / 4 + (512 << 20)
    }

    static func check(modelBytes: Int64, availableBytes: Int64, lowMemory: Bool) -> LoadGuardDecision {
        let required = requiredBytes(modelBytes: modelBytes)
        return LoadGuardDecision(
            allowed: !lowMemory && availableBytes >= required,
            requiredBytes: required,
            availableBytes: availableBytes,
            lowMemoryDevice: lowMemory
        )
    }
}

struct InterruptedLoad: Equatable, Sendable {
    var modelID: String
    var startedAtEpochMs: Int64
}

/// 进程级加载中断标记与闲置卸载策略：
/// 加载前写入标记，加载完成清除；若中途被系统终止，下次启动时通过 `takeInterrupted()` 提示一次。
final class LocalLoadGuard: @unchecked Sendable {
    private let markerURL: URL
    private let lock = NSLock()

    init(baseDirectory: URL) {
        self.markerURL = baseDirectory.appending(path: "local_model_load.marker")
    }

    func precheck(modelBytes: Int64, availableBytes: Int64, lowMemory: Bool = false) -> LoadGuardDecision {
        LoadGuardPolicy.check(modelBytes: modelBytes, availableBytes: availableBytes, lowMemory: lowMemory)
    }

    func beginLoad(modelID: String, startedAtEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000)) {
        lock.lock(); defer { lock.unlock() }
        let dir = markerURL.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let content = "\(modelID)\n\(startedAtEpochMs)\n"
        try? Data(content.utf8).write(to: markerURL, options: .atomic)
    }

    func endLoad() {
        lock.lock(); defer { lock.unlock() }
        try? FileManager.default.removeItem(at: markerURL)
    }

    func takeInterrupted() -> InterruptedLoad? {
        lock.lock(); defer { lock.unlock() }
        guard let raw = try? String(contentsOf: markerURL, encoding: .utf8) else { return nil }
        try? FileManager.default.removeItem(at: markerURL)
        let lines = raw.split(whereSeparator: \.isNewline).map(String.init)
        guard let id = lines.first?.trimmingCharacters(in: .whitespaces), !id.isEmpty else { return nil }
        let ts = lines.count > 1 ? (Int64(lines[1].trimmingCharacters(in: .whitespaces)) ?? 0) : 0
        return InterruptedLoad(modelID: id, startedAtEpochMs: ts)
    }

    /// 后台闲置阈值：10 分钟（与 Android 一致）。
    static let idleUnloadInterval: TimeInterval = 10 * 60
}
