import SwiftUI
import UniformTypeIdentifiers

struct MomentBackupScreen: View {
    private enum BackupMode { case full, moments }
    private struct PendingImport: Identifiable {
        let id = UUID()
        let url: URL
        let mode: BackupMode
    }

    let moments: MomentsStore
    let store: ChatStore
    let identity: Identity

    @Environment(AppLanguageStore.self) private var l10n
    @State private var importMode: BackupMode = .moments
    @State private var importing = false
    @State private var exporting = false
    @State private var exportFilename = "luma_moments_backup"
    @State private var exportKind: BackupMode = .moments
    @State private var pendingImport: PendingImport?
    @State private var confirmingClear = false
    @State private var document: BackupDocument?
    @State private var task: Task<Void, Never>?
    @State private var status: String?

    var body: some View {
        Form {
            Section {
                Button(l10n.t("导出全量备份（ZIP）")) { exportFullBackup() }
                    .accessibilityIdentifier("export-full-backup")
                Button(l10n.t("从全量备份导入（按身份合并）")) {
                    importMode = .full
                    importing = true
                }
                .accessibilityIdentifier("import-full-backup")
            } header: {
                Text(l10n.t("全量数据导出"))
            } footer: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(l10n.t("备份包含聊天、角色、身份、世界观、云端连接配置与图片附件；API 密钥不会导出。"))
                    Text(l10n.t("导入会按身份合并数据，不会覆盖本机已有的 API 密钥。"))
                    Text(l10n.t("与朋友圈 ZIP v2 备份兼容互认"))
                }
            }

            Section {
                Text(l10n.format("备份包含 %@ 的动态、图片、点赞和评论。", identity.name))
                Button(l10n.t("导出朋友圈 ZIP")) { exportMomentsBackup() }
                    .accessibilityIdentifier("export-moments-backup")
                Button(l10n.t("导入朋友圈 ZIP")) {
                    importMode = .moments
                    importing = true
                }
                .accessibilityIdentifier("import-moments-backup")
                Button(l10n.t("清除朋友圈数据"), role: .destructive) { confirmingClear = true }
            } header: {
                Text(l10n.t("朋友圈备份"))
            } footer: {
                Text(l10n.t("支持 Android 的朋友圈备份。导入会替换当前身份的朋友圈，其他身份的数据会保留。"))
            }
            if task != nil { ProgressView(l10n.t("正在处理…")) }
            if let status { Text(status).foregroundStyle(.secondary) }
        }
        .navigationTitle(l10n.t("备份与恢复"))
        .disabled(task != nil)
        .fileImporter(isPresented: $importing, allowedContentTypes: [.zip]) { result in
            switch result {
            case .success(let url): pendingImport = PendingImport(url: url, mode: importMode)
            case .failure(let error): status = error.localizedDescription
            }
        }
        .fileExporter(isPresented: $exporting, document: document, contentType: .zip,
                      defaultFilename: exportFilename) { result in
            switch result {
            case .success:
                status = exportKind == .full ? l10n.t("全量备份已保存。") : l10n.t("朋友圈备份已保存。")
            case .failure(let error):
                status = error.localizedDescription
            }
            document = nil
        }
        .confirmationDialog(
            pendingImport?.mode == .full ? l10n.t("导入此全量备份？") : l10n.t("替换当前身份的朋友圈？"),
            isPresented: Binding(
                get: { pendingImport != nil },
                set: { if !$0 { pendingImport = nil } }
            ),
            titleVisibility: .visible,
            presenting: pendingImport
        ) { item in
            if item.mode == .full {
                Button(l10n.t("合并并导入")) { importFullBackup(item.url) }
            } else {
                Button(l10n.t("替换并导入"), role: .destructive) { importMomentsBackup(item.url) }
            }
        } message: { item in
            if item.mode == .full {
                Text(l10n.t("按身份合并聊天、角色与朋友圈；当前身份以外的资料不会删除。"))
            } else {
                Text(l10n.format("此操作会替换「%@」现有的动态、点赞和评论。", identity.name))
            }
        }
        .alert(l10n.t("清除朋友圈数据？"), isPresented: $confirmingClear) {
            Button(l10n.t("全部清除"), role: .destructive) {
                guard store.activeIdentityID == identity.id else { return }
                status = moments.replaceFeed([], for: identity.id) ? l10n.t("已清除当前身份的朋友圈。") : moments.error
            }
            Button(l10n.t("取消"), role: .cancel) {}
        } message: {
            Text(l10n.format("将删除「%@」的动态、点赞和评论。", identity.name))
        }
        .onDisappear { task?.cancel() }
    }

    private func exportFullBackup() {
        status = nil
        task = Task {
            defer { task = nil }
            do {
                let data = try await store.exportFullBackup(moments: moments)
                try Task.checkCancellation()
                exportKind = .full
                exportFilename = "luma_full_backup"
                document = BackupDocument(data: data)
                exporting = true
            } catch {
                if !Task.isCancelled { status = l10n.t("导出失败：") + error.localizedDescription }
            }
        }
    }

    private func exportMomentsBackup() {
        let visible = moments.visible(for: identity.id)
        status = nil
        task = Task {
            defer { task = nil }
            do {
                let data = try await MomentBackup.makeArchive(moments: visible, identity: identity)
                try Task.checkCancellation()
                exportKind = .moments
                exportFilename = "luma_moments_backup"
                document = BackupDocument(data: data)
                exporting = true
            } catch {
                if !Task.isCancelled { status = error.localizedDescription }
            }
        }
    }

    private func importFullBackup(_ url: URL) {
        status = nil
        task = Task {
            defer { task = nil }
            do {
                let data = try await readZipBytes(url)
                try Task.checkCancellation()
                let summary = try await store.importFullBackup(data, moments: moments)
                if !Task.isCancelled {
                    status = l10n.t("全量备份已导入。") + " " + l10n.format(
                        "新增 %d 个身份、%d 个角色、%d 段对话、%d 个世界观、%d 条记忆、%d 条动态。",
                        summary.importedIdentities, summary.importedPersonas,
                        summary.importedConversations, summary.importedWorlds,
                        summary.importedMemories, summary.importedMoments
                    )
                }
            } catch {
                if !Task.isCancelled { status = l10n.t("导入失败：") + error.localizedDescription }
            }
        }
    }

    private func importMomentsBackup(_ url: URL) {
        status = nil
        task = Task {
            defer { task = nil }
            do {
                let data = try await readZipBytes(url)
                try Task.checkCancellation()
                let imported = try await MomentBackup.readArchive(data, identityID: identity.id)
                if !Task.isCancelled, store.activeIdentityID == identity.id,
                   moments.replaceFeed(imported.moments, for: identity.id) {
                    status = l10n.format("已恢复 %d 条朋友圈动态。", imported.moments.count)
                } else {
                    for image in imported.savedImages { await AttachmentStore.shared.remove(image) }
                    if !Task.isCancelled { status = moments.error ?? l10n.t("当前身份已切换。") }
                }
            } catch {
                if !Task.isCancelled { status = error.localizedDescription }
            }
        }
    }

    private func readZipBytes(_ url: URL) async throws -> Data {
        try await Task.detached {
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            let attributes = try FileManager.default.attributesOfItem(atPath: url.path)
            guard let size = (attributes[.size] as? NSNumber)?.intValue,
                  size <= PortableZip.maximumArchive else { throw PortableZip.Failure.tooLarge }
            return try Data(contentsOf: url)
        }.value
    }
}

private struct BackupDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.zip] }
    let data: Data

    init(data: Data) { self.data = data }

    init(configuration: ReadConfiguration) throws {
        guard let data = configuration.file.regularFileContents else { throw PortableZip.Failure.invalid }
        self.data = data
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}
