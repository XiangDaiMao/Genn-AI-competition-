import Foundation

enum AttachmentStoreError: LocalizedError, Sendable {
    case emptyData
    case writeFailed(String)

    var errorDescription: String? {
        switch self {
        case .emptyData: "图片数据为空，无法保存附件。"
        case .writeFailed(let detail): "无法保存图片附件：\(detail)"
        }
    }
}

/// 图片落盘服务。actor 隔离文件 IO；附件跨身份共享，模型只按 filename 引用。
actor AttachmentStore {
    static let shared = AttachmentStore()

    let directory: URL

    init(directory: URL? = nil) {
        self.directory = directory ?? URL.applicationSupportDirectory
            .appending(path: "LumaLocal", directoryHint: .isDirectory)
            .appending(path: "Attachments", directoryHint: .isDirectory)
    }

    /// 校验非空 → 生成 "<uuid>.<ext>" → 原子写入 → 返回只含文件名的模型。
    func save(imageData: Data, suggestedName: String) throws -> ImageAttachment {
        guard !imageData.isEmpty else { throw AttachmentStoreError.emptyData }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        } catch {
            throw AttachmentStoreError.writeFailed(error.localizedDescription)
        }
        let ext = ImageAttachment.normalizedExtension(for: imageData, suggestedName: suggestedName)
        let filename = "\(UUID().uuidString).\(ext)"
        do {
            var options: Data.WritingOptions = [.atomic]
            #if os(iOS)
            options.insert(.completeFileProtectionUnlessOpen)
            #endif
            try imageData.write(to: fileURL(filename: filename), options: options)
        } catch {
            throw AttachmentStoreError.writeFailed(error.localizedDescription)
        }
        return ImageAttachment(filename: filename)
    }

    /// 文件名为空或文件尚未落盘时返回 nil，便于 UI 显示占位图。
    func url(for attachment: ImageAttachment) -> URL? {
        guard !attachment.filename.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        let target = fileURL(filename: attachment.filename)
        return FileManager.default.fileExists(atPath: target.path) ? target : nil
    }

    /// 删除是尽力而为：文件不存在时静默返回，不抛出错误。
    func remove(_ attachment: ImageAttachment) {
        let target = fileURL(filename: attachment.filename)
        guard FileManager.default.fileExists(atPath: target.path) else { return }
        try? FileManager.default.removeItem(at: target)
    }

    /// 纯计算：URL 是 Sendable，nonisolated 可同步调用（参照 LocalModelFiles.url(for:)）。
    nonisolated func fileURL(filename: String) -> URL {
        directory.appending(path: ImageAttachment.sanitizedFilename(filename))
    }
}
