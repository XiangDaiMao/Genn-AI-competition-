import AVFoundation
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import VisionKit

/// 「我的 → 导入世界观」专属页：
/// 支持相机扫码导入、相册识码导入、文件导入，以及将本机世界观（含关联角色与关系）生成可扫描的二维码分享。
struct WorldQRImportScreen: View {
    let store: ChatStore
    let identityID: Identity.ID

    @Environment(AppLanguageStore.self) private var l10n
    @State private var showingCameraScanner = false
    @State private var pickedPhoto: PhotosPickerItem?
    @State private var showingFileImporter = false
    @State private var collector = WorldQRTransfer.ChunkCollector()

    @State private var pendingWorldPayload: WorldQRTransfer.Payload?
    @State private var pendingLegacyWorldJSON: (data: Data, titles: [String], memoryCount: Int)?
    @State private var pendingLegacyRolesJSON: (data: Data, names: [String])?

    // 导出世界观二维码状态
    @State private var selectedWorldID: StoryWorld.ID?
    @State private var includeBoundPersonas = true
    @State private var qrStrings: [String] = []
    @State private var qrImages: [Data] = []
    @State private var currentQRIndex = 0
    @State private var autoSlideshow = true
    @State private var exportError: String?

    @State private var statusBanner: String?
    @State private var statusIsError = false
    @State private var showingResultAlert = false

    private var selectedWorld: StoryWorld? {
        guard let selectedWorldID else { return store.worlds.first }
        return store.worlds.first { $0.id == selectedWorldID } ?? store.worlds.first
    }

    var body: some View {
        List {
            // MARK: 1. 扫码导入世界观主卡
            Section {
                VStack(spacing: 14) {
                    ZStack {
                        Circle()
                            .fill(Color.accentColor.opacity(0.14))
                            .frame(width: 68, height: 68)
                        Image(systemName: "qrcode.viewfinder")
                            .font(.system(size: 32, weight: .semibold))
                            .foregroundStyle(Color.accentColor)
                    }
                    .padding(.top, 4)

                    VStack(spacing: 4) {
                        Text(l10n.t("扫描二维码导入世界观"))
                            .font(.headline)
                        Text(l10n.t("对准另一台设备的世界观或角色二维码即可直接导入，自动合并世界设定、角色信息与人物关系。"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }

                    Button {
                        Task { await startCameraScanner() }
                    } label: {
                        Label(l10n.t("扫一扫导入世界观"), systemImage: "camera.viewfinder")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
                    .accessibilityIdentifier("world-qr-scan-button")

                    HStack(spacing: 10) {
                        PhotosPicker(selection: $pickedPhoto, matching: .images) {
                            Label(l10n.t("相册识码"), systemImage: "photo.on.rectangle")
                                .font(.subheadline.weight(.medium))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                                .background(Color(uiColor: .tertiarySystemFill), in: RoundedRectangle(cornerRadius: 12))
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("world-qr-photo-button")

                        Button {
                            showingFileImporter = true
                        } label: {
                            Label(l10n.t("从文件导入"), systemImage: "doc.badge.plus")
                                .font(.subheadline.weight(.medium))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                                .background(Color(uiColor: .tertiarySystemFill), in: RoundedRectangle(cornerRadius: 12))
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("world-qr-file-button")
                    }
                }
                .padding(.vertical, 6)
            }
            .listRowBackground(LumaListSurface())

            if let statusBanner {
                Section {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: statusIsError ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                            .foregroundStyle(statusIsError ? .orange : .green)
                        Text(statusBanner)
                            .font(.subheadline)
                            .foregroundStyle(statusIsError ? .primary : .secondary)
                    }
                }
                .listRowBackground(LumaListSurface())
            }

            // MARK: 2. 生成我的世界观二维码（分享给好友或另一台设备）
            Section {
                if store.worlds.isEmpty {
                    ContentUnavailableView(
                        l10n.t("暂无可分享的世界观"),
                        systemImage: "globe",
                        description: Text(l10n.t("先在「世界观」中创建一个世界观，即可在这里生成可供扫描的二维码名片。"))
                    )
                } else {
                    Picker(l10n.t("选择要分享的世界观"), selection: Binding(
                        get: { selectedWorldID ?? store.worlds.first?.id },
                        set: { selectedWorldID = $0 }
                    )) {
                        ForEach(store.worlds) { world in
                            Text(world.title).tag(world.id as StoryWorld.ID?)
                        }
                    }

                    Toggle(l10n.t("同时打包该世界观下的角色设定"), isOn: $includeBoundPersonas)

                    if let world = selectedWorld {
                        worldQRPreviewCard(world: world)
                    }
                }
            } header: {
                Text(l10n.t("生成我的世界观二维码"))
            } footer: {
                Text(l10n.t("采用高压缩率编码：常规世界观仅需 1 张二维码；超长设定自动拆分为多张动态轮播码，另一台手机扫一扫即可完整接收。"))
            }
            .listRowBackground(LumaListSurface())
        }
        .listStyle(.insetGrouped)
        .lumaListBackdrop()
        .navigationTitle(l10n.t("导入世界观"))
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier("world-qr-import-screen")
        .onAppear {
            if selectedWorldID == nil { selectedWorldID = store.worlds.first?.id }
            regenerateWorldQR()
        }
        .onChange(of: selectedWorldID) { _, _ in regenerateWorldQR() }
        .onChange(of: includeBoundPersonas) { _, _ in regenerateWorldQR() }
        .task(id: "\(qrImages.count)-\(autoSlideshow)") {
            guard qrImages.count > 1, autoSlideshow else { return }
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(1600))
                if !Task.isCancelled, qrImages.count > 1 {
                    currentQRIndex = (currentQRIndex + 1) % qrImages.count
                }
            }
        }
        .onChange(of: pickedPhoto) { _, item in
            guard let item else { return }
            Task {
                defer { pickedPhoto = nil }
                do {
                    guard let data = try await item.loadTransferable(type: Data.self),
                          data.count <= 20 * 1024 * 1024 else {
                        throw WorldQRTransfer.Failure.invalidQR
                    }
                    let texts = try await Task.detached(priority: .userInitiated) {
                        try GennQRCodeToolkit.detectQRStrings(in: data)
                    }.value
                    guard let first = texts.first else {
                        setStatus("照片中未识别到二维码，请换一张清晰截图重试。", isError: true)
                        return
                    }
                    handleScannedText(first)
                } catch {
                    setStatus(error.localizedDescription, isError: true)
                }
            }
        }
        .fileImporter(isPresented: $showingFileImporter, allowedContentTypes: [.json]) { result in
            switch result {
            case .success(let url):
                Task { await importFromJSONFile(url) }
            case .failure(let error):
                setStatus(error.localizedDescription, isError: true)
            }
        }
        .fullScreenCover(isPresented: $showingCameraScanner) {
            NavigationStack {
                ZStack(alignment: .bottom) {
                    GennQRCodeCameraScanner(continuous: true) { text in
                        handleScannedText(text, fromCamera: true)
                    } onFailure: { msg in
                        showingCameraScanner = false
                        setStatus(msg, isError: true)
                    }
                    .ignoresSafeArea(edges: .bottom)

                    // 扫码底部提示与分片进度胶囊
                    VStack(spacing: 10) {
                        if collector.isCollecting {
                            HStack(spacing: 8) {
                                ProgressView()
                                    .tint(.white)
                                Text("已识别 \(collector.receivedCount)/\(collector.total) 张分片，请继续对准屏幕二维码…")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white)
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(.black.opacity(0.78), in: Capsule())
                        } else {
                            Text("将世界观或角色二维码放入取景框内，自动扫描识别")
                                .font(.footnote.weight(.medium))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 9)
                                .background(.black.opacity(0.68), in: Capsule())
                        }
                    }
                    .padding(.bottom, 34)
                }
                .navigationTitle(l10n.t("扫描世界观二维码"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(l10n.t("取消")) {
                            collector.reset()
                            showingCameraScanner = false
                        }
                    }
                }
            }
        }
        .sheet(item: Binding(
            get: { pendingWorldPayload.map { PendingWorldPreview(payload: $0) } },
            set: { if $0 == nil { pendingWorldPayload = nil } }
        )) { item in
            worldImportPreviewSheet(payload: item.payload)
        }
        .confirmationDialog(
            l10n.t("确认导入扫描到的配置？"),
            isPresented: Binding(
                get: { pendingLegacyWorldJSON != nil || pendingLegacyRolesJSON != nil },
                set: {
                    if !$0 {
                        pendingLegacyWorldJSON = nil
                        pendingLegacyRolesJSON = nil
                    }
                }
            ),
            titleVisibility: .visible
        ) {
            if let wm = pendingLegacyWorldJSON {
                Button(l10n.t("确认导入世界观")) {
                    do {
                        let count = try store.importWorldMemoryBundle(wm.data, identityID: identityID)
                        setStatus("已成功导入世界观与记忆（新增/更新 \(count) 项）。", isError: false)
                    } catch {
                        setStatus(error.localizedDescription, isError: true)
                    }
                    pendingLegacyWorldJSON = nil
                }
            }
            if let roles = pendingLegacyRolesJSON {
                Button(l10n.t("确认导入角色")) {
                    do {
                        let count = try store.importRoles(roles.data)
                        setStatus("已成功导入 \(count) 位角色：\(roles.names.joined(separator: "、"))。", isError: false)
                    } catch {
                        setStatus(error.localizedDescription, isError: true)
                    }
                    pendingLegacyRolesJSON = nil
                }
            }
            Button(l10n.t("取消"), role: .cancel) {
                pendingLegacyWorldJSON = nil
                pendingLegacyRolesJSON = nil
            }
        } message: {
            if let wm = pendingLegacyWorldJSON {
                Text("包含世界观：\(wm.titles.joined(separator: "、"))（含 \(wm.memoryCount) 条记忆），将合并到当前身份下，不覆盖已有设定。")
            } else if let roles = pendingLegacyRolesJSON {
                Text("检测到角色二维码：\(roles.names.joined(separator: "、"))，确认后添加到你的角色列表。")
            }
        }
    }

    // MARK: - 世界观二维码展示名片

    @ViewBuilder
    private func worldQRPreviewCard(world: StoryWorld) -> some View {
        let boundCount = store.visiblePersonas.filter { world.personaIDs.contains($0.id) }.count
        let relationCount = world.relationships?.count ?? 0

        VStack(spacing: 12) {
            if let exportError {
                Text(exportError)
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else if !qrImages.isEmpty,
                      let png = qrImages[safe: currentQRIndex],
                      let uiImage = UIImage(data: png) {
                VStack(spacing: 10) {
                    Image(uiImage: uiImage)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: 256, maxHeight: 256)
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .shadow(color: .black.opacity(0.08), radius: 8, y: 3)

                    VStack(spacing: 3) {
                        Text(world.title)
                            .font(.headline)
                        Text(
                            includeBoundPersonas
                                ? "含 \(boundCount) 位角色 · \(relationCount) 条人物关系"
                                : "仅世界观设定 · \(relationCount) 条人物关系"
                        )
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }

                    if qrImages.count > 1 {
                        HStack(spacing: 12) {
                            Button {
                                autoSlideshow = false
                                currentQRIndex = (currentQRIndex - 1 + qrImages.count) % qrImages.count
                            } label: {
                                Image(systemName: "chevron.left.circle.fill")
                                    .font(.title3)
                            }
                            .buttonStyle(.plain)

                            Text("分片 \(currentQRIndex + 1) / \(qrImages.count)")
                                .font(.caption.monospacedDigit().weight(.semibold))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(Color.accentColor.opacity(0.14), in: Capsule())

                            Button {
                                autoSlideshow = false
                                currentQRIndex = (currentQRIndex + 1) % qrImages.count
                            } label: {
                                Image(systemName: "chevron.right.circle.fill")
                                    .font(.title3)
                            }
                            .buttonStyle(.plain)

                            Spacer()

                            Toggle("轮播", isOn: $autoSlideshow)
                                .labelsHidden()
                                .scaleEffect(0.85)
                            Text("自动轮播")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.top, 2)
                    }

                    ShareLink(
                        item: GennQRShareImage(data: png),
                        preview: SharePreview("\(world.title) · 世界观二维码", image: Image(uiImage: uiImage))
                    ) {
                        Label(
                            qrImages.count > 1
                                ? "分享当前分片二维码 (\(currentQRIndex + 1)/\(qrImages.count))"
                                : "保存或分享世界观二维码",
                            systemImage: "square.and.arrow.up"
                        )
                        .font(.subheadline.weight(.medium))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                    }
                    .buttonStyle(.bordered)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
            }
        }
    }

    // MARK: - 扫描确认详情页

    private struct PendingWorldPreview: Identifiable {
        let id = UUID()
        let payload: WorldQRTransfer.Payload
    }

    private func worldImportPreviewSheet(payload: WorldQRTransfer.Payload) -> some View {
        NavigationStack {
            List {
                Section(l10n.t("世界观概览")) {
                    LabeledContent(l10n.t("世界观名称"), value: payload.world.title)
                    if !payload.world.summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(l10n.t("世界设定"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                            Text(payload.world.summary)
                                .font(.subheadline)
                                .lineLimit(8)
                        }
                        .padding(.vertical, 2)
                    }
                    LabeledContent(l10n.t("包含角色"), value: "\(payload.personas.count) 位")
                    LabeledContent(l10n.t("人物关系"), value: "\(payload.world.relationships?.count ?? 0) 条")
                    LabeledContent(l10n.t("世界群组"), value: "\(payload.world.groups?.count ?? 0) 个")
                }

                if !payload.personas.isEmpty {
                    Section(l10n.t("附带角色设定")) {
                        ForEach(payload.personas) { persona in
                            VStack(alignment: .leading, spacing: 3) {
                                Text(persona.name).font(.headline)
                                let intro = [persona.personality, persona.background]
                                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                                    .first { !$0.isEmpty } ?? ""
                                if !intro.isEmpty {
                                    Text(intro)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(2)
                                }
                            }
                        }
                    }
                }

                Section {
                    Button {
                        do {
                            let summary = try store.importWorldQRPayload(payload, identityID: identityID)
                            pendingWorldPayload = nil
                            setStatus(
                                "已成功导入世界观「\(summary.worldTitle)」：新增 \(summary.importedPersonas) 位角色，关联 \(summary.linkedPersonas) 位角色、\(summary.relationshipCount) 条关系、\(summary.groupCount) 个群组。",
                                isError: false
                            )
                        } catch {
                            pendingWorldPayload = nil
                            setStatus("导入失败：\(error.localizedDescription)", isError: true)
                        }
                    } label: {
                        Text(l10n.t("确认导入世界观"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                    }
                    .buttonStyle(.borderedProminent)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
                } footer: {
                    Text(l10n.t("同名角色与世界观将智能合并，不会删除你现有的设定与聊天记录。"))
                }
            }
            .navigationTitle(l10n.t("确认导入世界观"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { pendingWorldPayload = nil }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    // MARK: - 逻辑处理

    @MainActor
    private func regenerateWorldQR() {
        qrStrings = []
        qrImages = []
        currentQRIndex = 0
        exportError = nil
        guard let world = selectedWorld else { return }
        do {
            let encoded = try WorldQRTransfer.encodeToQRStrings(
                world: world,
                personas: store.visiblePersonas,
                includePersonas: includeBoundPersonas
            )
            qrStrings = encoded
            qrImages = encoded.compactMap { GennQRCodeToolkit.renderPNG(from: $0, correctionLevel: "M", scale: 9) }
            if qrImages.count != encoded.count {
                exportError = "二维码图像生成失败，请稍后重试。"
            }
        } catch {
            exportError = error.localizedDescription
        }
    }

    @MainActor
    private func startCameraScanner() async {
        guard DataScannerViewController.isSupported else {
            setStatus("当前设备（或模拟器）不支持相机实时扫码，请点击「相册识码」或「从文件导入」。", isError: true)
            return
        }
        let permission = AVCaptureDevice.authorizationStatus(for: .video)
        if permission == .notDetermined {
            guard await AVCaptureDevice.requestAccess(for: .video) else {
                setStatus("未授权相机权限，可在系统设置开启或改用「相册识码」。", isError: true)
                return
            }
        } else if permission != .authorized {
            setStatus("请先在系统设置中开启相机权限，或使用「相册识码」。", isError: true)
            return
        }
        guard DataScannerViewController.isAvailable else {
            setStatus("相机暂时不可用，请稍后重试或改用「相册识码」。", isError: true)
            return
        }
        collector.reset()
        showingCameraScanner = true
    }

    @MainActor
    private func handleScannedText(_ text: String, fromCamera: Bool = false) {
        if ChatMigrationLink.parse(text) != nil {
            if fromCamera { showingCameraScanner = false }
            setStatus("检测到这是「聊天记录迁移二维码」，请前往「我的 → 聊天记录迁移与备份 → 扫码接收」。", isError: true)
            return
        }
        do {
            let decoded = try WorldQRTransfer.decodeScannedText(text, existingPersonas: store.visiblePersonas)
            switch decoded {
            case .worldBundle(let payload):
                collector.reset()
                if fromCamera { showingCameraScanner = false }
                pendingWorldPayload = payload
            case .part(let part):
                if let assembled = try collector.insert(part) {
                    if fromCamera { showingCameraScanner = false }
                    pendingWorldPayload = assembled
                } else if !fromCamera {
                    setStatus(
                        "已读取分片 \(collector.receivedCount)/\(collector.total)，请继续选择下一张二维码截图，或直接用相机扫一扫自动连续识别。",
                        isError: false
                    )
                }
            case .legacyWorldMemory(let data, let titles, let memoryCount):
                collector.reset()
                if fromCamera { showingCameraScanner = false }
                pendingLegacyWorldJSON = (data, titles, memoryCount)
            case .legacyRoles(let data, let names):
                collector.reset()
                if fromCamera { showingCameraScanner = false }
                pendingLegacyRolesJSON = (data, names)
            }
        } catch {
            if !fromCamera {
                setStatus(error.localizedDescription, isError: true)
            }
        }
    }

    @MainActor
    private func importFromJSONFile(_ url: URL) async {
        do {
            let data = try await Task.detached(priority: .userInitiated) {
                let access = url.startAccessingSecurityScopedResource()
                defer { if access { url.stopAccessingSecurityScopedResource() } }
                return try Data(contentsOf: url)
            }.value
            if let text = String(data: data, encoding: .utf8),
               let decoded = try? WorldQRTransfer.decodeScannedText(text, existingPersonas: store.visiblePersonas),
               case .worldBundle(let payload) = decoded {
                pendingWorldPayload = payload
                return
            }
            let count = try store.importWorldMemoryBundle(data, identityID: identityID)
            setStatus("已从文件导入世界观配置（新增/更新 \(count) 项）。", isError: false)
        } catch {
            setStatus("文件导入失败：\(error.localizedDescription)", isError: true)
        }
    }

    @MainActor
    private func setStatus(_ message: String, isError: Bool) {
        statusBanner = message
        statusIsError = isError
    }
}

private extension Array {
    subscript(safe index: Int) -> Element? {
        indices.contains(index) ? self[index] : nil
    }
}
