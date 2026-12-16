import AVFoundation
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import VisionKit

/// 微信风格「聊天记录迁移与备份」中心（接入 Apple iCloud 云盘与同 Wi-Fi 扫码迁移）。
struct ChatMigrationScreen: View {
    let store: ChatStore
    let moments: MomentsStore
    let identity: Identity

    @Environment(AppLanguageStore.self) private var l10n
    @State private var icloud = ICloudChatBackupManager()

    // 接收迁移（扫码 / 手动输入 / 文件）
    @State private var showingReceiveSheet = false
    @State private var showingMigrationPicker = false
    @State private var showingICloudSheet = false
    @State private var statusBanner: String?
    @State private var statusIsError = false

    private var totalMessageCount: Int {
        store.visibleConversations.reduce(0) { $0 + $1.messages.count }
    }

    var body: some View {
        List {
            // MARK: 微信风格顶部概览
            Section {
                HStack(spacing: 14) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(Color.green.opacity(0.16))
                            .frame(width: 54, height: 54)
                        Image(systemName: "arrow.left.arrow.right.circle.fill")
                            .font(.system(size: 28))
                            .foregroundStyle(.green)
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text(l10n.t("聊天记录迁移与备份"))
                            .font(.headline)
                        Text(l10n.format(
                            "当前身份「%@」共 %d 段对话、%d 条消息，全部采用非破坏性智能合并。",
                            identity.name, store.visibleConversations.count, totalMessageCount
                        ))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 4)
            }
            .listRowBackground(LumaListSurface())

            // MARK: 微信经典双入口：1. 迁移到另一台设备  2. 扫码接收 / 导入  3. iCloud 云盘备份
            Section {
                // 入口 1：迁移（仿微信勾选会话 -> 扫码直传 / AirDrop）
                Button {
                    showingMigrationPicker = true
                } label: {
                    migrationEntryRow(
                        icon: "iphone.and.arrow.forward",
                        tint: .green,
                        title: l10n.t("迁移聊天记录到另一台设备"),
                        subtitle: l10n.t("像微信一样勾选部分或全部聊天，同一 Wi-Fi 扫码秒传，或隔空投送迁移包")
                    )
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("chat-migrate-send")

                // 入口 2：扫码接收迁移 / 从文件导入
                Button {
                    showingReceiveSheet = true
                } label: {
                    migrationEntryRow(
                        icon: "qrcode.viewfinder",
                        tint: .blue,
                        title: l10n.t("扫码接收 / 导入聊天记录"),
                        subtitle: l10n.t("扫描旧设备迁移二维码（同 Wi-Fi 接收），或从文件 / 隔空投送导入并智能合并")
                    )
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("chat-migrate-receive")

                // 入口 3：Apple iCloud 云盘备份与恢复
                Button {
                    icloud.refreshConnectionState()
                    icloud.refreshSnapshots()
                    showingICloudSheet = true
                } label: {
                    migrationEntryRow(
                        icon: "icloud.and.arrow.up.fill",
                        tint: Color(red: 0.14, green: 0.56, blue: 0.98),
                        title: l10n.t("iCloud 云盘备份与恢复"),
                        subtitle: icloud.isFolderConnected
                            ? l10n.format("已连接「%@」· 一键云盘备份与按快照恢复", icloud.connectedFolderName ?? "iCloud 云盘")
                            : l10n.t("接入 Apple iCloud 云盘，备份聊天记录并在换机/重装后一键恢复")
                    )
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("chat-migrate-icloud")
            } header: {
                Text(l10n.t("选择迁移或备份方式"))
            } footer: {
                Text(l10n.t("全程端侧直连或存入你本人的 iCloud 云盘，绝不上传第三方服务器；API 密钥不会随聊天记录导出。"))
            }
            .listRowBackground(LumaListSurface())

            if let statusBanner {
                Section {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: statusIsError ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                            .foregroundStyle(statusIsError ? .orange : .green)
                        Text(statusBanner)
                            .font(.subheadline)
                    }
                }
                .listRowBackground(LumaListSurface())
            }

            // MARK: 高级全量备份与朋友圈 ZIP（保留原入口完全兼容）
            Section {
                NavigationLink {
                    MomentBackupScreen(moments: moments, store: store, identity: identity)
                } label: {
                    Label(l10n.t("全量备份与朋友圈 ZIP（高级）"), systemImage: "archivebox")
                }
                .accessibilityIdentifier("chat-migrate-legacy-full-backup")
            } header: {
                Text(l10n.t("全量与朋友圈数据"))
            }
            .listRowBackground(LumaListSurface())
        }
        .listStyle(.insetGrouped)
        .lumaListBackdrop()
        .navigationTitle(l10n.t("聊天记录迁移与备份"))
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier("chat-migration-screen")
        .sheet(isPresented: $showingMigrationPicker) {
            WeChatStyleConversationSelectorSheet(
                store: store,
                moments: moments,
                identity: identity,
                mode: .deviceMigration
            ) { message, isError in
                statusBanner = message
                statusIsError = isError
            }
        }
        .sheet(isPresented: $showingReceiveSheet) {
            ReceiveChatMigrationSheet(
                store: store,
                moments: moments,
                onFinished: { message, isError in
                    statusBanner = message
                    statusIsError = isError
                }
            )
        }
        .sheet(isPresented: $showingICloudSheet) {
            ICloudChatBackupSheet(
                store: store,
                moments: moments,
                identity: identity,
                icloud: icloud,
                onFinished: { message, isError in
                    statusBanner = message
                    statusIsError = isError
                }
            )
        }
    }

    private func migrationEntryRow(icon: String, tint: Color, title: String, subtitle: String) -> some View {
        HStack(spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(tint.opacity(0.16))
                    .frame(width: 44, height: 44)
                Image(systemName: icon)
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(tint)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 4)
            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
    }
}

// MARK: - 微信风格「选择要迁移的聊天记录」勾选页 + 二维码直传页

private struct WeChatStyleConversationSelectorSheet: View {
    enum Mode { case deviceMigration, icloudBackup }

    let store: ChatStore
    let moments: MomentsStore
    let identity: Identity
    let mode: Mode
    var onPreparedICloudData: ((Data, Int) async -> Void)? = nil
    let onFinished: (String, Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    @State private var selectedIDs: Set<Conversation.ID> = []
    @State private var includeWorldsAndMemories = true
    @State private var includeMoments = false
    @State private var isPackaging = false
    @State private var errorText: String?

    // 迁移二维码广播页状态
    @State private var packagedData: Data?
    @State private var showingTransferQR = false

    private var conversations: [Conversation] {
        store.visibleConversations.sorted { $0.updatedAt > $1.updatedAt }
    }

    private var selectedMessageCount: Int {
        conversations
            .filter { selectedIDs.contains($0.id) }
            .reduce(0) { $0 + $1.messages.count }
    }

    private var allSelected: Bool {
        !conversations.isEmpty && selectedIDs.count == conversations.count
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if conversations.isEmpty {
                    ContentUnavailableView(
                        l10n.t("暂无可迁移的聊天记录"),
                        systemImage: "bubble.left.and.bubble.right",
                        description: Text(l10n.t("当前身份下还没有对话记录，开始聊天后再来迁移或备份吧。"))
                    )
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        Section {
                            Toggle(l10n.t("同时迁移关联的角色、世界观与记忆"), isOn: $includeWorldsAndMemories)
                            Toggle(l10n.t("同时包含当前身份的朋友圈动态"), isOn: $includeMoments)
                        } header: {
                            Text(l10n.t("附加内容"))
                        }

                        Section {
                            ForEach(conversations) { conv in
                                let isSelected = selectedIDs.contains(conv.id)
                                let persona = store.visiblePersonas.first { $0.id == conv.personaID }
                                Button {
                                    if isSelected { selectedIDs.remove(conv.id) }
                                    else { selectedIDs.insert(conv.id) }
                                } label: {
                                    HStack(spacing: 12) {
                                        Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                                            .font(.title3)
                                            .foregroundStyle(isSelected ? .green : .secondary)

                                        PersonaAvatarView(
                                            symbol: persona?.avatarSymbol,
                                            photo: persona?.avatar,
                                            size: 40
                                        )

                                        VStack(alignment: .leading, spacing: 3) {
                                            HStack {
                                                Text(conv.title.isEmpty ? (persona?.name ?? "对话") : conv.title)
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(.primary)
                                                    .lineLimit(1)
                                                Spacer()
                                                Text("\(conv.messages.count) 条消息")
                                                    .font(.caption2.monospacedDigit())
                                                    .foregroundStyle(.secondary)
                                            }
                                            Text(conv.previewText)
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                        } header: {
                            Text(l10n.format("选择聊天记录（共 %d 个会话）", conversations.count))
                        }

                        if let errorText {
                            Section {
                                Text(errorText)
                                    .font(.caption)
                                    .foregroundStyle(.red)
                            }
                        }
                    }

                    // 微信底部固定操作栏：全选 + 下一步
                    Divider()
                    HStack(spacing: 14) {
                        Button {
                            if allSelected {
                                selectedIDs.removeAll()
                            } else {
                                selectedIDs = Set(conversations.map(\.id))
                            }
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: allSelected ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(allSelected ? .green : .secondary)
                                Text(allSelected ? l10n.t("取消全选") : l10n.t("全选"))
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                            }
                        }
                        .buttonStyle(.plain)

                        Spacer()

                        VStack(alignment: .trailing, spacing: 1) {
                            Text("已选 \(selectedIDs.count) 个会话")
                                .font(.caption.weight(.semibold))
                            Text("\(selectedMessageCount) 条消息")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }

                        Button {
                            Task { await packageAndProceed() }
                        } label: {
                            if isPackaging {
                                ProgressView()
                                    .padding(.horizontal, 14)
                            } else {
                                Text(mode == .deviceMigration ? l10n.t("开始迁移") : l10n.t("备份到 iCloud"))
                                    .font(.subheadline.weight(.semibold))
                                    .padding(.horizontal, 8)
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(mode == .deviceMigration ? .green : .blue)
                        .disabled(selectedIDs.isEmpty || isPackaging)
                        .accessibilityIdentifier("chat-migrate-confirm-selection")
                    }
                    .padding(.horizontal, 18)
                    .padding(.vertical, 12)
                    .background(.ultraThinMaterial)
                }
            }
            .navigationTitle(mode == .deviceMigration ? l10n.t("选择要迁移的聊天") : l10n.t("选择要备份的聊天"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
            }
            .onAppear {
                if selectedIDs.isEmpty {
                    selectedIDs = Set(conversations.map(\.id))
                }
            }
            .navigationDestination(isPresented: $showingTransferQR) {
                if let packagedData {
                    WeChatStyleLANTransferView(
                        archiveData: packagedData,
                        conversationCount: selectedIDs.count,
                        messageCount: selectedMessageCount,
                        identityName: identity.name,
                        onDone: { message in
                            onFinished(message, false)
                            dismiss()
                        }
                    )
                }
            }
        }
    }

    @MainActor
    private func packageAndProceed() async {
        isPackaging = true
        errorText = nil
        defer { isPackaging = false }
        do {
            let data = try await store.exportSelectedChatBackup(
                conversationIDs: selectedIDs,
                includeWorldsAndMemories: includeWorldsAndMemories,
                includeMoments: includeMoments,
                moments: moments
            )
            if mode == .deviceMigration {
                packagedData = data
                showingTransferQR = true
            } else if let onPreparedICloudData {
                await onPreparedICloudData(data, selectedIDs.count)
                dismiss()
            }
        } catch {
            errorText = error.localizedDescription
        }
    }
}

// MARK: - 微信式「等待另一台设备扫描」局域网二维码直传页 + AirDrop 导出

private struct WeChatStyleLANTransferView: View {
    let archiveData: Data
    let conversationCount: Int
    let messageCount: Int
    let identityName: String
    let onDone: (String) -> Void

    @State private var server = LocalChatMigrationServer()
    @State private var qrPNG: Data?
    @State private var exportingFile = false
    @State private var exportDocument: MigrationZipDocument?

    private var formattedSize: String {
        ByteCountFormatter.string(fromByteCount: Int64(archiveData.count), countStyle: .file)
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                VStack(spacing: 6) {
                    Text("请使用另一台设备扫码接收")
                        .font(.title3.weight(.bold))
                    Text("两台手机需连接同一 Wi-Fi；在另一台设备的「我的 → 聊天记录迁移与备份 → 扫码接收」对准下方二维码即可。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding(.top, 8)

                // 二维码与传输状态卡片
                VStack(spacing: 14) {
                    switch server.state {
                    case .idle, .starting:
                        ProgressView("正在准备局域网加密通道…")
                            .frame(height: 240)

                    case .ready(let link):
                        if let qrPNG, let uiImage = UIImage(data: qrPNG) {
                            Image(uiImage: uiImage)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 248, height: 248)
                                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                        }
                        HStack(spacing: 6) {
                            Circle()
                                .fill(.green)
                                .frame(width: 8, height: 8)
                            Text("等待新设备扫描连接…")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.green)
                        }
                        VStack(spacing: 4) {
                            Text("共 \(conversationCount) 个会话 · \(messageCount) 条消息 · \(formattedSize)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text("局域网地址：\(link.host):\(link.port)  口令：\(link.token)")
                                .font(.caption2.monospaced())
                                .foregroundStyle(.tertiary)
                                .textSelection(.enabled)
                        }

                    case .transferring:
                        VStack(spacing: 12) {
                            ProgressView()
                                .controlSize(.large)
                            Text("新设备已连接，正在高速传输聊天记录…")
                                .font(.headline)
                            Text("请保持屏幕常亮并停留在当前页面")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .frame(height: 240)

                    case .completed:
                        VStack(spacing: 12) {
                            Image(systemName: "checkmark.circle.fill")
                                .font(.system(size: 56))
                                .foregroundStyle(.green)
                            Text("聊天记录已发送完成")
                                .font(.headline)
                            Text("另一台设备正在自动合并 \(conversationCount) 个会话。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Button("完成") {
                                onDone("已成功迁移 \(conversationCount) 个聊天会话（\(messageCount) 条消息）到另一台设备。")
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(.green)
                        }
                        .frame(height: 240)

                    case .failed(let message):
                        VStack(spacing: 10) {
                            Image(systemName: "wifi.exclamationmark")
                                .font(.system(size: 40))
                                .foregroundStyle(.orange)
                            Text(message)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                            Button("重试开启局域网扫码") {
                                server.start(archiveData: archiveData, conversationCount: conversationCount)
                            }
                            .buttonStyle(.bordered)
                        }
                        .padding()
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity)
                .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 24, style: .continuous))

                // 无共享 Wi-Fi 时的微信级备选方案：隔空投送 / 保存到 iCloud 或文件
                VStack(spacing: 10) {
                    Button {
                        exportDocument = MigrationZipDocument(data: archiveData)
                        exportingFile = true
                    } label: {
                        Label("导出迁移包到「文件 / iCloud 云盘」", systemImage: "folder.badge.plus")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.bordered)

                    ShareLink(
                        item: MigrationZipTransferable(data: archiveData, filename: "GennChat_\(identityName).zip"),
                        preview: SharePreview("Genn AI 聊天记录迁移包（\(conversationCount) 个会话）")
                    ) {
                        Label("隔空投送（AirDrop）或发送到微信", systemImage: "square.and.arrow.up")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(.green)
                }
            }
            .padding(20)
        }
        .background(Color(uiColor: .systemGroupedBackground))
        .navigationTitle("迁移聊天记录")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            server.start(archiveData: archiveData, conversationCount: conversationCount)
        }
        .onChange(of: server.state) { _, newState in
            if case .ready(let link) = newState {
                qrPNG = GennQRCodeToolkit.renderPNG(from: link.qrString, correctionLevel: "M", scale: 10)
            }
        }
        .onDisappear {
            server.stop()
        }
        .fileExporter(
            isPresented: $exportingFile,
            document: exportDocument,
            contentType: .zip,
            defaultFilename: "GennChat_Migration_\(conversationCount)chats"
        ) { result in
            switch result {
            case .success:
                onDone("聊天记录迁移包已保存（含 \(conversationCount) 个会话、\(messageCount) 条消息）。")
            case .failure:
                break
            }
            exportDocument = nil
        }
    }
}

// MARK: - 接收聊天记录迁移（扫码 / 粘贴局域网链接 / 从文件导入）

private struct ReceiveChatMigrationSheet: View {
    let store: ChatStore
    let moments: MomentsStore
    let onFinished: (String, Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var showingCameraScanner = false
    @State private var showingFileImporter = false
    @State private var manualLinkText = ""
    @State private var isTransferring = false
    @State private var progressNote = ""
    @State private var errorText: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Button {
                        Task { await openCameraScanner() }
                    } label: {
                        Label("扫一扫旧设备的迁移二维码（同 Wi-Fi）", systemImage: "camera.viewfinder")
                            .font(.subheadline.weight(.semibold))
                    }
                    .disabled(isTransferring)
                    .accessibilityIdentifier("chat-migrate-scan-receive")

                    Button {
                        showingFileImporter = true
                    } label: {
                        Label("从「文件 / iCloud 云盘」导入聊天备份包", systemImage: "doc.badge.arrow.up")
                    }
                    .disabled(isTransferring)
                    .accessibilityIdentifier("chat-migrate-file-receive")
                } header: {
                    Text("推荐导入方式")
                } footer: {
                    Text("导入采用微信式智能合并：同一会话内按消息去重追加，旧机与本机聊天记录自动融合，绝不覆盖丢失。")
                }

                Section {
                    TextField("粘贴迁移链接（genn://chat-migrate?...）", text: $manualLinkText)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button("连接局域网并接收") {
                        Task { await receiveFromLinkText(manualLinkText) }
                    }
                    .disabled(manualLinkText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isTransferring)
                } header: {
                    Text("手动输入局域网迁移地址（可选）")
                }

                if isTransferring {
                    Section {
                        HStack(spacing: 10) {
                            ProgressView()
                            Text(progressNote.isEmpty ? "正在接收并合并聊天记录…" : progressNote)
                                .font(.subheadline)
                        }
                    }
                }

                if let errorText {
                    Section {
                        Text(errorText)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle("接收 / 导入聊天记录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
            .fileImporter(isPresented: $showingFileImporter, allowedContentTypes: [.zip]) { result in
                switch result {
                case .success(let url):
                    Task { await importFromLocalFile(url) }
                case .failure(let error):
                    errorText = error.localizedDescription
                }
            }
            .fullScreenCover(isPresented: $showingCameraScanner) {
                NavigationStack {
                    GennQRCodeCameraScanner(continuous: false) { text in
                        showingCameraScanner = false
                        Task { await receiveFromLinkText(text) }
                    } onFailure: { msg in
                        showingCameraScanner = false
                        errorText = msg
                    }
                    .ignoresSafeArea(edges: .bottom)
                    .navigationTitle("扫描旧设备迁移二维码")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("取消") { showingCameraScanner = false }
                        }
                    }
                }
            }
        }
    }

    @MainActor
    private func openCameraScanner() async {
        guard DataScannerViewController.isSupported else {
            errorText = "当前设备暂不支持实时扫码，请使用「从文件 / iCloud 导入」或粘贴局域网链接。"
            return
        }
        let permission = AVCaptureDevice.authorizationStatus(for: .video)
        if permission == .notDetermined {
            guard await AVCaptureDevice.requestAccess(for: .video) else {
                errorText = "未授权相机权限，请在系统设置中开启或改用文件导入。"
                return
            }
        } else if permission != .authorized {
            errorText = "请先在系统设置中开启相机权限。"
            return
        }
        showingCameraScanner = true
    }

    @MainActor
    private func receiveFromLinkText(_ raw: String) async {
        guard let link = ChatMigrationLink.parse(raw) else {
            errorText = "未识别到有效的聊天记录迁移二维码或链接。"
            return
        }
        isTransferring = true
        errorText = nil
        progressNote = "正在通过 Wi-Fi 连接 \(link.host) 接收聊天记录…"
        defer { isTransferring = false }
        do {
            let zipData = try await LocalChatMigrationServer.downloadArchive(from: link)
            progressNote = "已收到数据包，正在智能合并聊天记录…"
            let summary = try await store.importFullBackup(zipData, moments: moments)
            let msg = formatImportSummary(summary, sourceLabel: "局域网扫码迁移")
            onFinished(msg, false)
            dismiss()
        } catch {
            errorText = error.localizedDescription
        }
    }

    @MainActor
    private func importFromLocalFile(_ url: URL) async {
        isTransferring = true
        errorText = nil
        progressNote = "正在读取备份包并智能合并…"
        defer { isTransferring = false }
        do {
            let zipData = try await Task.detached(priority: .userInitiated) {
                let access = url.startAccessingSecurityScopedResource()
                defer { if access { url.stopAccessingSecurityScopedResource() } }
                return try Data(contentsOf: url)
            }.value
            let summary = try await store.importFullBackup(zipData, moments: moments)
            let msg = formatImportSummary(summary, sourceLabel: "文件导入")
            onFinished(msg, false)
            dismiss()
        } catch {
            errorText = "导入失败：\(error.localizedDescription)"
        }
    }
}

// MARK: - Apple iCloud 云盘备份与恢复面板

private struct ICloudChatBackupSheet: View {
    let store: ChatStore
    let moments: MomentsStore
    let identity: Identity
    @Bindable var icloud: ICloudChatBackupManager
    let onFinished: (String, Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var showingFolderPicker = false
    @State private var showingSelectChatsToBackup = false
    @State private var showingDirectExport = false
    @State private var showingDirectImport = false
    @State private var exportDocument: MigrationZipDocument?
    @State private var isWorking = false
    @State private var workNote = ""
    @State private var localError: String?
    @State private var pendingRestoreSnapshot: ICloudBackupSnapshot?

    var body: some View {
        NavigationStack {
            List {
                // iCloud 连接状态卡
                Section {
                    HStack(spacing: 14) {
                        ZStack {
                            Circle()
                                .fill(Color.blue.opacity(0.16))
                                .frame(width: 48, height: 48)
                            Image(systemName: icloud.isFolderConnected ? "checkmark.icloud.fill" : "icloud.fill")
                                .font(.title2)
                                .foregroundStyle(.blue)
                        }
                        VStack(alignment: .leading, spacing: 3) {
                            Text(icloud.isFolderConnected ? "已接入 iCloud 云盘" : "未绑定 iCloud 云盘备份目录")
                                .font(.headline)
                            Text(
                                icloud.isFolderConnected
                                    ? "同步目录：\(icloud.connectedFolderName ?? "iCloud 云盘")"
                                    : "在下方选择你的 iCloud 云盘文件夹后，即可享受一键云端备份与多快照恢复"
                            )
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)

                    if !icloud.usesNativeUbiquityContainer {
                        Button {
                            showingFolderPicker = true
                        } label: {
                            Label(
                                icloud.isFolderConnected ? "更换 iCloud 云盘备份文件夹" : "绑定我的 iCloud 云盘文件夹（推荐）",
                                systemImage: "folder.badge.gearshape"
                            )
                        }
                        .accessibilityIdentifier("icloud-bind-folder")
                    }
                } header: {
                    Text("Apple iCloud 云盘连接")
                } footer: {
                    Text("绑定你在「iCloud 云盘」中任意文件夹（如新建「Genn AI 备份」），Apple 系统会自动加密同步到你的全部 iPhone / iPad / Mac。")
                }

                // 一键备份操作
                Section {
                    if icloud.isFolderConnected {
                        Button {
                            Task { await backupAllToConnectedICloud() }
                        } label: {
                            Label("一键备份全部聊天记录到 iCloud 云盘", systemImage: "icloud.and.arrow.up.fill")
                                .font(.subheadline.weight(.semibold))
                        }
                        .disabled(isWorking)
                        .accessibilityIdentifier("icloud-backup-all")

                        Button {
                            showingSelectChatsToBackup = true
                        } label: {
                            Label("像微信一样勾选部分会话备份到 iCloud", systemImage: "checklist")
                        }
                        .disabled(isWorking)
                    } else {
                        Button {
                            Task { await exportDirectlyToICloudPicker() }
                        } label: {
                            Label("立即保存备份到 iCloud 云盘（系统文件）", systemImage: "icloud.and.arrow.up")
                                .font(.subheadline.weight(.semibold))
                        }
                        .disabled(isWorking)
                    }

                    Button {
                        showingDirectImport = true
                    } label: {
                        Label("从 iCloud 云盘选择任意备份文件恢复", systemImage: "icloud.and.arrow.down")
                    }
                    .disabled(isWorking)
                } header: {
                    Text("备份与恢复操作")
                }

                if isWorking {
                    Section {
                        HStack(spacing: 10) {
                            ProgressView()
                            Text(workNote.isEmpty ? "正在同步 iCloud 云盘…" : workNote)
                                .font(.subheadline)
                        }
                    }
                }

                if let localError {
                    Section {
                        Text(localError).font(.caption).foregroundStyle(.red)
                    }
                }

                // iCloud 云盘历史快照列表
                if icloud.isFolderConnected {
                    Section {
                        if icloud.snapshots.isEmpty {
                            Text("该 iCloud 云盘文件夹里还没有 Genn AI 备份快照，点击上方「一键备份」即可生成第一份云端备份。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else {
                            ForEach(icloud.snapshots) { snapshot in
                                Button {
                                    pendingRestoreSnapshot = snapshot
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(snapshot.filename)
                                                .font(.subheadline.weight(.medium))
                                                .foregroundStyle(.primary)
                                                .lineLimit(1)
                                            Text("\(snapshot.modifiedAt.formatted(date: .abbreviated, time: .shortened)) · \(snapshot.formattedSize)")
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        Text("恢复")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(.blue)
                                    }
                                }
                                .buttonStyle(.plain)
                                .swipeActions(edge: .trailing) {
                                    Button("删除", role: .destructive) {
                                        icloud.deleteSnapshot(snapshot)
                                    }
                                }
                            }
                        }
                    } header: {
                        HStack {
                            Text("iCloud 云盘历史备份（\(icloud.snapshots.count)）")
                            Spacer()
                            Button("刷新") { icloud.refreshSnapshots() }
                                .font(.caption)
                        }
                    }
                }
            }
            .navigationTitle("iCloud 云盘备份")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .onAppear {
                icloud.refreshConnectionState()
                icloud.refreshSnapshots()
            }
            .fileImporter(isPresented: $showingFolderPicker, allowedContentTypes: [.folder]) { result in
                switch result {
                case .success(let url):
                    do {
                        try icloud.bindFolder(url)
                        localError = nil
                    } catch {
                        localError = "绑定目录失败：\(error.localizedDescription)"
                    }
                case .failure(let error):
                    localError = error.localizedDescription
                }
            }
            .fileImporter(isPresented: $showingDirectImport, allowedContentTypes: [.zip]) { result in
                switch result {
                case .success(let url):
                    Task { await restoreFromURL(url) }
                case .failure(let error):
                    localError = error.localizedDescription
                }
            }
            .fileExporter(
                isPresented: $showingDirectExport,
                document: exportDocument,
                contentType: .zip,
                defaultFilename: "GennChat_iCloud_\(identity.name)"
            ) { result in
                if case .success = result {
                    onFinished("聊天记录已保存到 iCloud 云盘 / 文件。", false)
                    dismiss()
                }
                exportDocument = nil
            }
            .sheet(isPresented: $showingSelectChatsToBackup) {
                WeChatStyleConversationSelectorSheet(
                    store: store,
                    moments: moments,
                    identity: identity,
                    mode: .icloudBackup,
                    onPreparedICloudData: { data, count in
                        await savePreparedDataToICloud(data: data, count: count)
                    },
                    onFinished: onFinished
                )
            }
            .confirmationDialog(
                "从 iCloud 云盘恢复此备份？",
                isPresented: Binding(
                    get: { pendingRestoreSnapshot != nil },
                    set: { if !$0 { pendingRestoreSnapshot = nil } }
                ),
                titleVisibility: .visible,
                presenting: pendingRestoreSnapshot
            ) { snap in
                Button("智能合并并恢复到本机") {
                    Task { await restoreSnapshot(snap) }
                }
                Button("取消", role: .cancel) { pendingRestoreSnapshot = nil }
            } message: { snap in
                Text("将从 iCloud 云盘读取「\(snap.filename)」（\(snap.formattedSize)）并按会话与消息去重合并，不会覆盖本机现有聊天记录。")
            }
        }
    }

    @MainActor
    private func backupAllToConnectedICloud() async {
        isWorking = true
        localError = nil
        workNote = "正在打包全部聊天记录并上传至 iCloud 云盘…"
        defer { isWorking = false }
        do {
            let data = try await store.exportFullBackup(moments: moments)
            let snap = try icloud.saveBackup(
                data: data,
                identityName: identity.name,
                conversationCount: store.visibleConversations.count
            )
            onFinished("已成功备份到 iCloud 云盘：\(snap.filename)（\(snap.formattedSize)）。", false)
        } catch {
            localError = "备份失败：\(error.localizedDescription)"
        }
    }

    @MainActor
    private func savePreparedDataToICloud(data: Data, count: Int) async {
        isWorking = true
        localError = nil
        workNote = "正在写入已选 \(count) 个会话到 iCloud 云盘…"
        defer { isWorking = false }
        do {
            let snap = try icloud.saveBackup(data: data, identityName: identity.name, conversationCount: count)
            onFinished("已将所选 \(count) 个会话备份到 iCloud 云盘：\(snap.filename)（\(snap.formattedSize)）。", false)
        } catch {
            localError = "写入 iCloud 失败：\(error.localizedDescription)"
        }
    }

    @MainActor
    private func exportDirectlyToICloudPicker() async {
        isWorking = true
        localError = nil
        workNote = "正在打包聊天记录…"
        defer { isWorking = false }
        do {
            let data = try await store.exportFullBackup(moments: moments)
            exportDocument = MigrationZipDocument(data: data)
            showingDirectExport = true
        } catch {
            localError = error.localizedDescription
        }
    }

    @MainActor
    private func restoreSnapshot(_ snapshot: ICloudBackupSnapshot) async {
        isWorking = true
        localError = nil
        workNote = "正在从 iCloud 云盘下载并智能合并…"
        defer { isWorking = false }
        do {
            let data = try await icloud.readSnapshot(snapshot)
            let summary = try await store.importFullBackup(data, moments: moments)
            onFinished(formatImportSummary(summary, sourceLabel: "iCloud 云盘恢复"), false)
            dismiss()
        } catch {
            localError = "恢复失败：\(error.localizedDescription)"
        }
    }

    @MainActor
    private func restoreFromURL(_ url: URL) async {
        isWorking = true
        localError = nil
        workNote = "正在读取 iCloud 备份文件并智能合并…"
        defer { isWorking = false }
        do {
            let data = try await Task.detached(priority: .userInitiated) {
                let access = url.startAccessingSecurityScopedResource()
                defer { if access { url.stopAccessingSecurityScopedResource() } }
                return try Data(contentsOf: url)
            }.value
            let summary = try await store.importFullBackup(data, moments: moments)
            onFinished(formatImportSummary(summary, sourceLabel: "iCloud 文件恢复"), false)
            dismiss()
        } catch {
            localError = "恢复失败：\(error.localizedDescription)"
        }
    }
}

// MARK: - 辅助文档与摘要格式化

private func formatImportSummary(_ summary: FullBackup.ImportSummary, sourceLabel: String) -> String {
    "\(sourceLabel)完成：新增 \(summary.importedConversations) 段对话、\(summary.importedPersonas) 位角色、\(summary.importedWorlds) 个世界观、\(summary.importedMemories) 条记忆、\(summary.importedMoments) 条动态（已有会话已自动按消息去重合并）。"
}

private struct MigrationZipDocument: FileDocument {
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

private struct MigrationZipTransferable: Transferable {
    let data: Data
    let filename: String

    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .zip) { $0.data }
            .suggestedFileName { $0.filename }
    }
}
