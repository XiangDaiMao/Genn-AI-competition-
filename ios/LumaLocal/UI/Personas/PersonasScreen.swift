import SwiftUI
import UniformTypeIdentifiers
import CoreTransferable
import CoreImage.CIFilterBuiltins
import PhotosUI
import Vision
import VisionKit
import UIKit
import AVFoundation

/// 角色列表页。
///
/// 从原 `LumaLocalApp.swift` 的 `private struct PersonasScreen` 搬出（private → internal），
/// 逐字保留「角色」标题、「添加角色」按钮与 `sheet(item: $editor)` 结构；
/// 列表数据源改为 `store.visiblePersonas` 以支持身份隔离，并叠加头像与滑动删除。
struct PersonasScreen: View {
    let store: ChatStore
    @Environment(AppLanguageStore.self) private var l10n
    @Environment(ChatWallpaperStore.self) private var wallpaper
    @State var editor: Persona?
    @State private var showingRoleQR = false

    init(store: ChatStore) {
        self.store = store
        _editor = State(initialValue: nil)
    }

    var body: some View {
        let isWeChat = wallpaper.settings.avatarStyle == .wechat
        List(store.visiblePersonas) { persona in
            Button {
                editor = persona
            } label: {
                HStack(spacing: 14) {
                    PersonaAvatarView(
                        symbol: persona.avatarSymbol,
                        photo: persona.avatar,
                        size: 54,
                        name: persona.name,
                        cornerRadius: isWeChat ? 10 : nil
                    )
                    .shadow(color: .black.opacity(0.06), radius: 3, y: 1)
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(persona.name).font(.headline)
                            if let vp = persona.voiceProfile, !vp.isDefault {
                                Text(vp.summaryLabel())
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color(uiColor: .tertiarySystemFill), in: Capsule())
                                    .lineLimit(1)
                            }
                        }
                        Text(l10n.t(store.modelStatusText(for: persona)))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .accessibilityIdentifier("persona-model-caption")
                        let preview = (persona.bio ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            ? persona.instructions.trimmingCharacters(in: .whitespacesAndNewlines)
                            : (persona.bio ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                        if !preview.isEmpty {
                            Text(preview)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(2)
                        }
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.tertiary)
                        .accessibilityHidden(true)
                }
                .foregroundStyle(.primary)
                .padding(.vertical, 6)
            }
            .buttonStyle(.plain)
            .listRowBackground(LumaListSurface())
            .contextMenu {
                if let json = try? PortableProfileJSON.exportRoles([persona]) {
                    ShareLink(item: ProfileJSONDocument(data: json), preview: SharePreview(persona.name)) {
                        Label("分享角色 JSON", systemImage: "square.and.arrow.up")
                    }
                }
            }
            .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                Button("删除", role: .destructive) {
                    _ = store.deletePersona(persona.id)
                }
                .accessibilityIdentifier("delete-persona")
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaPadding(.bottom, 100)
        .lumaListBackdrop()
        .navigationTitle(l10n.t(Edition.rolesTabTitle))
        .toolbar {
            ProfileTransferMenu(
                filename: "luma-roles", importData: store.importRoles,
                exportData: { try PortableProfileJSON.exportRoles(store.visiblePersonas) }
            )
            Button("二维码", systemImage: "qrcode") { showingRoleQR = true }
                .accessibilityIdentifier("persona-qr-transfer")
            Button { editor = Persona() } label: {
                Label("添加角色", systemImage: "plus")
            }
        }
        .sheet(item: $editor) { persona in
            PersonaEditor(store: store, persona: persona)
        }
        .sheet(isPresented: $showingRoleQR) {
            RoleQRCodeTransferScreen(store: store)
        }
    }
}

struct ProfileTransferMenu: View {
    let filename: String
    let importData: (Data) throws -> Int
    let exportData: () throws -> Data
    var allowsPortableQR = false
    var validatePortableQR: ((Data) throws -> Void)? = nil
    @State private var importing = false
    @State private var showingPortableQR = false
    @State private var exporting = false
    @State private var document: ProfileJSONDocument?
    @State private var status: String?

    var body: some View {
        Menu {
            Button("导入 JSON", systemImage: "square.and.arrow.down") { importing = true }
            if allowsPortableQR, validatePortableQR != nil {
                Button("二维码导入／导出", systemImage: "qrcode") {
                    showingPortableQR = true
                }
            }
            Button("导出全部 JSON", systemImage: "square.and.arrow.up") {
                do {
                    document = ProfileJSONDocument(data: try exportData())
                    exporting = true
                } catch { status = error.localizedDescription }
            }
        } label: {
            Label("导入与导出", systemImage: "arrow.up.arrow.down")
        }
        .sheet(isPresented: $showingPortableQR) {
            if let validatePortableQR {
                PortableJSONQRCodeTransferScreen(
                    exportData: exportData, importData: importData,
                    validate: validatePortableQR
                )
            }
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.json]) { result in
            Task { await load(result) }
        }
        .fileExporter(isPresented: $exporting, document: document, contentType: .json,
                      defaultFilename: filename) { result in
            document = nil
            if case .failure(let error) = result { status = error.localizedDescription }
        }
        .alert("导入与导出", isPresented: Binding(
            get: { status != nil }, set: { if !$0 { status = nil } }
        )) {
            Button("好") { status = nil }
        } message: {
            Text(status ?? "")
        }
    }

    private func load(_ result: Result<URL, Error>) async {
        do {
            let url = try result.get()
            let data = try await Task.detached {
                let access = url.startAccessingSecurityScopedResource()
                defer { if access { url.stopAccessingSecurityScopedResource() } }
                let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize
                guard let size, size <= 16 * 1024 * 1024 else { throw PortableProfileJSON.Failure.invalid }
                return try Data(contentsOf: url)
            }.value
            status = "已导入 \(try importData(data)) 项。"
        } catch { status = error.localizedDescription }
    }
}

struct ProfileJSONDocument: FileDocument, Transferable {
    static var readableContentTypes: [UTType] { [.json] }
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .json) { $0.data }
    }
    let data: Data

    init(data: Data) { self.data = data }

    init(configuration: ReadConfiguration) throws {
        guard let data = configuration.file.regularFileContents else { throw PortableProfileJSON.Failure.invalid }
        self.data = data
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}


// MARK: - QR role transfer (single role, same luma.roles schema as JSON files)

private enum RoleQRCodeCodec {
    // Keep Core Image context on the UI actor (Swift 6 shared-state safety).
    @MainActor private static let context = CIContext()

    @MainActor
    static func makePNG(for persona: Persona) throws -> Data {
        try makePNG(from: PortableProfileJSON.exportRoles([persona]))
    }

    @MainActor
    static func makePNG(from json: Data) throws -> Data {
        // QR capacity is finite. Remove JSON whitespace, but do not truncate
        // role instructions: oversized roles must use the existing JSON export.
        let object = try JSONSerialization.jsonObject(with: json)
        let compact = try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])
        guard compact.count <= 1_800 else { throw Failure.tooLarge }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = compact
        filter.correctionLevel = "M"
        guard let output = filter.outputImage,
              let cgImage = context.createCGImage(
                output.transformed(by: CGAffineTransform(scaleX: 8, y: 8)),
                from: output.extent.applying(CGAffineTransform(scaleX: 8, y: 8))
              ),
              let png = UIImage(cgImage: cgImage).pngData() else {
            throw Failure.invalid
        }
        return png
    }

    static func decodedJSON(from text: String) throws -> Data {
        let data = Data(text.utf8)
        guard !data.isEmpty && data.count <= 8_192 else { throw Failure.invalid }
        let roles = try PortableProfileJSON.importRoles(data)
        guard roles.count == 1 else { throw Failure.invalid }
        return data
    }

    static func readImage(_ data: Data) throws -> String {
        let request = VNDetectBarcodesRequest()
        request.symbologies = [.qr]
        try VNImageRequestHandler(data: data, options: [:]).perform([request])
        guard let payload = request.results?.compactMap(\.payloadStringValue).first else {
            throw Failure.noCode
        }
        return payload
    }

    enum Failure: LocalizedError {
        case tooLarge, invalid, noCode
        var errorDescription: String? {
            switch self {
            case .tooLarge: "角色设定超过单张二维码容量，请使用 JSON 文件分享。"
            case .invalid: "二维码不是有效的角色配置包。"
            case .noCode: "图片中没有识别到二维码。"
            }
        }
    }
}

private struct RoleQRShareImage: Transferable {
    let data: Data
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .png) { $0.data }
    }
}

private struct RoleQRCodeTransferScreen: View {
    let store: ChatStore
    @Environment(\.dismiss) private var dismiss
    @State private var selectedRoleID: Persona.ID?
    @State private var qrPNG: Data?
    @State private var showingScanner = false
    @State private var photo: PhotosPickerItem?
    @State private var pendingImport: Data?
    // Present the import confirmation only after the scanner sheet is gone.
    @State private var scannedPayload: String?
    @State private var status: String?

    private var rolePicker: some View {
        Picker("角色", selection: $selectedRoleID) {
            Text("选择角色").tag(nil as UUID?)
            ForEach(store.visiblePersonas, id: \.id) { persona in
                Text(persona.name).tag(persona.id as UUID?)
            }
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    rolePicker
                    if let qrPNG, let image = UIImage(data: qrPNG) {
                        Image(uiImage: image)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(maxWidth: 270)
                            .frame(maxWidth: .infinity)
                            .accessibilityLabel("角色配置二维码")
                        ShareLink(item: RoleQRShareImage(data: qrPNG),
                                  preview: SharePreview("角色配置二维码")) {
                            Label("分享二维码图片", systemImage: "square.and.arrow.up")
                        }
                    }
                } header: {
                    Text("生成角色二维码")
                } footer: {
                    Text("二维码采用与角色 JSON 相同的配置格式。设定较长的角色请使用「导出全部 JSON」。")
                }
                Section {
                    Button {
                        Task { await startCameraScanner() }
                    } label: {
                        Label("扫描二维码", systemImage: "camera.viewfinder")
                    }
                    .disabled(!DataScannerViewController.isSupported)
                    PhotosPicker(selection: $photo, matching: .images) {
                        Label("从照片读取二维码", systemImage: "photo.on.rectangle")
                    }
                } header: {
                    Text("导入角色二维码")
                } footer: {
                    Text("导入前会验证内容并请求确认；已有角色不会被删除。")
                }
                if let status {
                    Section { Text(status).foregroundStyle(.secondary) }
                }
            }
            .navigationTitle("角色二维码")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .onAppear {
                if selectedRoleID == nil { selectedRoleID = store.visiblePersonas.first?.id }
                updateQRCode()
            }
            .onChange(of: selectedRoleID) { _, _ in updateQRCode() }
            .onChange(of: photo) { _, item in
                guard let item else { return }
                Task {
                    do {
                        guard let data = try await item.loadTransferable(type: Data.self),
                              data.count <= 16 * 1024 * 1024 else {
                            throw RoleQRCodeCodec.Failure.invalid
                        }
                        let text = try await Task.detached(priority: .userInitiated) {
                            try RoleQRCodeCodec.readImage(data)
                        }.value
                        try receive(text)
                    } catch {
                        status = error.localizedDescription
                    }
                    photo = nil
                }
            }
            .sheet(isPresented: $showingScanner, onDismiss: {
                guard let payload = scannedPayload else { return }
                scannedPayload = nil
                do { try receive(payload) }
                catch { status = error.localizedDescription }
            }) {
                NavigationStack {
                    RoleQRCodeCameraScanner { value in
                        scannedPayload = value
                        showingScanner = false
                    } onFailure: { explanation in
                        status = explanation
                        showingScanner = false
                    }
                    .ignoresSafeArea(edges: .bottom)
                    .navigationTitle("扫描角色二维码")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("取消") { showingScanner = false }
                        }
                    }
                }
            }
            .confirmationDialog(
                "导入二维码中的角色配置？",
                isPresented: Binding(
                    get: { pendingImport != nil },
                    set: { if !$0 { pendingImport = nil } }
                ),
                titleVisibility: .visible
            ) {
                Button("确认导入") {
                    guard let pendingImport else { return }
                    do { status = "已导入 \(try store.importRoles(pendingImport)) 个角色。" }
                    catch { status = error.localizedDescription }
                    self.pendingImport = nil
                }
                Button("取消", role: .cancel) { pendingImport = nil }
            } message: {
                Text("二维码将添加新角色，不替换本机已有配置。")
            }
        }
    }

    @MainActor
    private func startCameraScanner() async {
        guard DataScannerViewController.isSupported else {
            status = "此设备暂不支持实时扫码，请从照片读取二维码。"
            return
        }
        let permission = AVCaptureDevice.authorizationStatus(for: .video)
        if permission == .notDetermined {
            guard await AVCaptureDevice.requestAccess(for: .video) else {
                status = "相机权限未授权，请从照片读取二维码或在系统设置中授权。"
                return
            }
        } else if permission != .authorized {
            status = "请先在系统设置中授权相机访问，或使用照片导入。"
            return
        }
        guard DataScannerViewController.isAvailable else {
            status = "相机暂时不可用于扫码，请稍后再试或从照片导入。"
            return
        }
        showingScanner = true
    }

    @MainActor
    private func updateQRCode() {
        qrPNG = nil
        guard let selectedRoleID,
              let role = store.visiblePersonas.first(where: { $0.id == selectedRoleID }) else { return }
        do {
            qrPNG = try RoleQRCodeCodec.makePNG(for: role)
            status = nil
        } catch { status = error.localizedDescription }
    }

    private func receive(_ text: String) throws {
        pendingImport = try RoleQRCodeCodec.decodedJSON(from: text)
    }
}

private struct RoleQRCodeCameraScanner: UIViewControllerRepresentable {
    let onScanned: (String) -> Void
    let onFailure: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onScanned: onScanned, onFailure: onFailure)
    }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(
            recognizedDataTypes: [.barcode(symbologies: [.qr])],
            qualityLevel: .accurate,
            recognizesMultipleItems: false,
            isHighFrameRateTrackingEnabled: false,
            isPinchToZoomEnabled: true,
            isGuidanceEnabled: true,
            isHighlightingEnabled: true
        )
        scanner.delegate = context.coordinator
        let coordinator = context.coordinator
        Task { @MainActor in
            do { try scanner.startScanning() }
            catch { coordinator.fail("相机无法开始扫描：" + error.localizedDescription) }
        }
        return scanner
    }

    func updateUIViewController(_ scanner: DataScannerViewController, context: Context) {}

    static func dismantleUIViewController(_ scanner: DataScannerViewController, coordinator: Coordinator) {
        scanner.stopScanning()
    }

    @MainActor
    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        let onScanned: (String) -> Void
        let onFailure: (String) -> Void
        private var consumed = false

        init(onScanned: @escaping (String) -> Void,
             onFailure: @escaping (String) -> Void) {
            self.onScanned = onScanned
            self.onFailure = onFailure
        }

        private func consume(_ item: RecognizedItem, scanner: DataScannerViewController) {
            guard !consumed else { return }
            if case .barcode(let barcode) = item, let value = barcode.payloadStringValue {
                consumed = true
                scanner.stopScanning()
                onScanned(value)
            }
        }

        func dataScanner(_ dataScanner: DataScannerViewController,
                         didAdd addedItems: [RecognizedItem], allItems: [RecognizedItem]) {
            if let item = addedItems.first(where: {
                if case .barcode = $0 { return true }
                return false
            }) {
                consume(item, scanner: dataScanner)
            }
        }

        func dataScanner(_ dataScanner: DataScannerViewController, didTapOn item: RecognizedItem) {
            consume(item, scanner: dataScanner)
        }

        func dataScanner(_ dataScanner: DataScannerViewController,
                         becameUnavailableWithError error: Error) {
            fail("相机扫描中断：" + error.localizedDescription)
        }

        func fail(_ explanation: String) {
            guard !consumed else { return }
            consumed = true
            onFailure(explanation)
        }
    }
}


/// Lightweight world/memory QR transfer. A full JSON backup remains available
/// for packages above a single QR symbol's capacity; no data is truncated.
private struct PortableJSONQRCodeTransferScreen: View {
    let exportData: () throws -> Data
    let importData: (Data) throws -> Int
    let validate: (Data) throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var qrPNG: Data?
    @State private var photo: PhotosPickerItem?
    @State private var scannerIsOpen = false
    @State private var scannedPayload: String?
    @State private var pendingImport: Data?
    @State private var status: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if let qrPNG, let image = UIImage(data: qrPNG) {
                        Image(uiImage: image)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(maxWidth: 280)
                            .frame(maxWidth: .infinity)
                            .accessibilityLabel("世界观与记忆配置二维码")
                        ShareLink(item: RoleQRShareImage(data: qrPNG),
                                  preview: SharePreview("世界观与记忆二维码")) {
                            Label("分享二维码图片", systemImage: "square.and.arrow.up")
                        }
                    } else {
                        Text(status ?? "正在准备二维码…")
                            .foregroundStyle(.secondary)
                    }
                } header: {
                    Text("导出配置二维码")
                } footer: {
                    Text("短配置可以使用二维码；完整世界观和大量记忆请通过 JSON 文件导入导出，内容不会被截断。")
                }

                Section {
                    Button {
                        Task { await startCamera() }
                    } label: {
                        Label("扫码导入", systemImage: "camera.viewfinder")
                    }
                    .disabled(!DataScannerViewController.isSupported)
                    PhotosPicker(selection: $photo, matching: .images) {
                        Label("识别相册中的二维码", systemImage: "photo.on.rectangle")
                    }
                } header: {
                    Text("导入配置二维码")
                } footer: {
                    Text("会校验世界观与记忆的文件格式，确认后按当前身份合并，不覆盖已有配置。")
                }

                if let status, qrPNG != nil {
                    Section { Text(status).foregroundStyle(.secondary) }
                }
            }
            .navigationTitle("世界观与记忆二维码")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .task {
                do {
                    let original = try exportData()
                    let object = try JSONSerialization.jsonObject(with: original)
                    let compact = try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])
                    try validate(compact)
                    qrPNG = try RoleQRCodeCodec.makePNG(from: compact)
                    status = nil
                } catch {
                    status = error.localizedDescription
                }
            }
            .onChange(of: photo) { _, item in
                guard let item else { return }
                Task {
                    defer { photo = nil }
                    do {
                        guard let data = try await item.loadTransferable(type: Data.self),
                              data.count <= 16 * 1024 * 1024 else {
                            throw RoleQRCodeCodec.Failure.invalid
                        }
                        let payload = try await Task.detached(priority: .userInitiated) {
                            try RoleQRCodeCodec.readImage(data)
                        }.value
                        try receive(payload)
                    } catch {
                        status = error.localizedDescription
                    }
                }
            }
            .sheet(isPresented: $scannerIsOpen, onDismiss: {
                guard let scannedPayload else { return }
                self.scannedPayload = nil
                do { try receive(scannedPayload) }
                catch { status = error.localizedDescription }
            }) {
                NavigationStack {
                    RoleQRCodeCameraScanner { value in
                        scannedPayload = value
                        scannerIsOpen = false
                    } onFailure: { explanation in
                        status = explanation
                        scannerIsOpen = false
                    }
                    .navigationTitle("扫描配置二维码")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("取消") { scannerIsOpen = false }
                        }
                    }
                }
            }
            .confirmationDialog(
                "导入世界观与记忆配置？",
                isPresented: Binding(
                    get: { pendingImport != nil },
                    set: { if !$0 { pendingImport = nil } }
                ),
                titleVisibility: .visible
            ) {
                Button("确认导入") {
                    guard let pendingImport else { return }
                    do {
                        status = "已合并 \(try importData(pendingImport)) 项配置。"
                    } catch {
                        status = error.localizedDescription
                    }
                    self.pendingImport = nil
                }
                Button("取消", role: .cancel) { pendingImport = nil }
            } message: {
                Text("导入会验证当前角色绑定与世界观关系，并保留本机已有资料。")
            }
        }
    }

    private func receive(_ value: String) throws {
        let bytes = Data(value.utf8)
        guard bytes.count <= 8_192 else { throw RoleQRCodeCodec.Failure.invalid }
        try validate(bytes)
        pendingImport = bytes
    }

    @MainActor
    private func startCamera() async {
        guard DataScannerViewController.isSupported else {
            status = "此设备不支持实时扫码，请从照片导入。"
            return
        }
        let permission = AVCaptureDevice.authorizationStatus(for: .video)
        if permission == .notDetermined {
            guard await AVCaptureDevice.requestAccess(for: .video) else {
                status = "未授予相机权限，请改为读取照片。"
                return
            }
        } else if permission != .authorized {
            status = "未授予相机权限，请改为读取照片。"
            return
        }
        guard DataScannerViewController.isAvailable else {
            status = "相机扫描暂时不可用。"
            return
        }
        scannerIsOpen = true
    }
}
