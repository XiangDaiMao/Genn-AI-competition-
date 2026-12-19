import SwiftUI
import Foundation
import ImageIO
import PhotosUI
import UIKit
import UniformTypeIdentifiers

/// 角色照片归一化：任意来源图片（JPEG/PNG/HEIC…）→ 修正 EXIF 方向、最长边 <= 1024 的 JPEG。
///
/// 目的：
/// - 控制磁盘/内存：头像源图统一压到 ~1MB，列表再按目标像素二次解码缩略图；
/// - 云端视觉请求只接受 jpeg/png/gif/webp（`CloudChat.imageContent`），
///   iPhone 默认 HEIC 必须在这里转掉，否则「AI 识别头像」会直接失败。
///
/// 处理器放在 `PersonaEditor.swift` 内（而不是新建 Swift 文件）：
/// 避免手工改 `project.pbxproj` / XcodeGen 生成物与其它任务冲突。
enum AvatarImageProcessor {
    static let maxPixelSize = 1024
    static let jpegQuality: CGFloat = 0.85

    /// 归一化失败返回 nil（调用方保留旧照片并提示）。纯 ImageIO/CoreGraphics 实现，
    /// 不依赖主线程，可在 `Task.detached` 里执行。
    static func normalizedJPEG(from data: Data) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,   // 按 EXIF Orientation 摆正
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,  // 最长边 <= 1024
            kCGImageSourceShouldCacheImmediately: true
        ]
        guard let decoded = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return nil
        }
        let width = decoded.width
        let height = decoded.height
        guard width > 0, height > 0,
              let context = CGContext(data: nil, width: width, height: height,
                                      bitsPerComponent: 8, bytesPerRow: 0,
                                      space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
            return nil
        }
        // 统一铺白底再编码：带透明通道的 PNG 转 JPEG 时不会出现黑底。
        context.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        context.draw(decoded, in: CGRect(x: 0, y: 0, width: width, height: height))
        guard let flattened = context.makeImage() else { return nil }

        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(
            output, UTType.jpeg.identifier as CFString, 1, nil
        ) else { return nil }
        let properties: [CFString: Any] = [kCGImageDestinationLossyCompressionQuality: jpegQuality]
        CGImageDestinationAddImage(destination, flattened, properties as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return output as Data
    }
}

/// 角色专属模型的类型化选择（仅编辑器内部状态，不落库）。
///
/// 用类型而不是 String tag，避免本地模型与连接共用 UUID 时反推来源错误；
/// 目标被删除后保留 `.stale`，仍可显示「原选择已不可用」并允许清除绑定。
enum PersonaModelChoice: Hashable {
    case followGlobal
    case local(LocalModel.ID)
    case cloud(Connection.ID)
    case stale(String)
}

/// 角色编辑页。
///
/// 从原 `LumaLocalApp.swift` 的 `private struct PersonaEditor` 搬出（private → internal），
/// 逐字保留 `TextField("角色名")` / `persona-name`、`persona-greeting` 输入框、
/// 「人物设定」全部字段、「开场白」、「保存」/「取消」/「编辑角色」navigationTitle、
/// `.formStyle(.grouped)` 与 `.modifier(StoreError(store:))`；
/// 叠加「角色照片」（PhotosPicker + 预览 + 移除 + JPEG 归一化）、简介、提示词预设
/// 与类型化的角色专属模型选择（状态行 / 会员锁定拦截）。
struct PersonaEditor: View {
    let store: ChatStore
    @State var persona: Persona
    @Environment(\.dismiss) var dismiss

    @State var bioText: String
    @State var selectedSymbol: String
    @State var selectedChoice: PersonaModelChoice
    /// 角色绑定的提示词预设（只存 `presetID`，正文在请求时由 `PromptComposer` 注入）。
    @State private var selectedPresetID: UUID?
    @State private var showingPresetManager = false
    @State private var showingVirtualPhone = false

    private let initialChoice: PersonaModelChoice

    @State private var photoItem: PhotosPickerItem?
    @State private var pendingPhotoData: Data?
    @State private var pendingPhotoPreview: UIImage?
    @State private var removesPhoto = false
    @State private var loadingPhoto = false
    @State private var describingAvatar = false
    @State private var avatarDescription: String?
    @State private var task: Task<Void, Never>?
    @State private var error: String?

    static let avatarSymbols: [String] = [
        "person.crop.circle", "sparkles", "book.fill", "brain.head.profile",
        "theatermasks.fill", "figure.2", "cat.fill", "bolt.fill"
    ]

    init(store: ChatStore, persona: Persona) {
        self.store = store
        _persona = State(initialValue: persona)
        _bioText = State(initialValue: persona.bio ?? "")
        _selectedSymbol = State(initialValue: persona.avatarSymbol ?? "person.crop.circle")
        let choice = Self.initialModelChoice(for: persona, store: store)
        _selectedChoice = State(initialValue: choice)
        _selectedPresetID = State(initialValue: Self.initialPresetID(for: persona, store: store))
        self.initialChoice = choice
    }

    var body: some View {
        NavigationStack {
            Form {
                if let error {
                    Section {
                        Text(error)
                            .foregroundStyle(.red)
                            .accessibilityIdentifier("persona-editor-error")
                    }
                }

                TextField("角色名", text: $persona.name)
                    .accessibilityIdentifier("persona-name")

                Section("开场白") {
                    TextField("新对话中的第一句话", text: $persona.greeting, axis: .vertical)
                        .accessibilityIdentifier("persona-greeting")
                }

                Section("角色照片") {
                    avatarSection
                }

                Section("简介") {
                    TextField("一句话介绍这个角色", text: $bioText, axis: .vertical)
                        .lineLimit(1...3)
                }

                Section("提示词预设") {
                    presetSection
                }

                Section("人物设定") {
                    TextField("人物背景", text: $persona.background, axis: .vertical)
                    TextField("性格", text: $persona.personality, axis: .vertical)
                    TextField("语言风格", text: $persona.languageStyle, axis: .vertical)
                    TextField("人物关系", text: $persona.relationships, axis: .vertical)
                    TextField("世界观", text: $persona.worldview, axis: .vertical)
                    TextField("补充设定", text: $persona.instructions, axis: .vertical)
                    TextField("角色记忆", text: $persona.memory, axis: .vertical)
                }

                Section("角色专属模型") {
                    modelSection
                }

                Section("语音通话音色") {
                    NavigationLink {
                        PersonaVoiceCustomizerView(
                            personaName: persona.name,
                            personaAvatarSymbol: selectedSymbol,
                            personaAvatarPhoto: removesPhoto ? nil : persona.avatar,
                            store: store,
                            profile: Binding(
                                get: { persona.voiceProfile ?? PersonaVoiceProfile() },
                                set: { persona.voiceProfile = $0.isDefault ? nil : $0 }
                            )
                        )
                    } label: {
                        HStack {
                            Label("通话音色定制", systemImage: "waveform")
                            Spacer()
                            Text((persona.voiceProfile ?? PersonaVoiceProfile()).summaryLabel())
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    .accessibilityIdentifier("persona-voice-timbre")
                }

                // 竞赛版隐藏「TA 的手机」入口（Edition.virtualPhoneEnabled），页面与数据保留。
                if Edition.virtualPhoneEnabled, store.visiblePersonas.contains(where: { $0.id == persona.id }) {
                    Section("角色生活") {
                        Button {
                            showingVirtualPhone = true
                        } label: {
                            Label("TA 的手机", systemImage: "iphone")
                        }
                        .accessibilityIdentifier("persona-virtual-phone")
                    }
                }
            }
            .formStyle(.grouped)
            .disabled(task != nil)
            .navigationTitle("编辑角色")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { cancel() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { save() }
                        .disabled(task != nil || loadingPhoto
                                  || persona.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .modifier(StoreError(store: store))
        }
        .onChange(of: photoItem) { _, item in
            avatarDescription = nil
            loadSelectedPhoto(item)
        }
        .sheet(isPresented: $showingPresetManager) {
            PresetManagerSheet(store: store)
        }
        .fullScreenCover(isPresented: $showingVirtualPhone) {
            NavigationStack {
                VirtualPhoneDesktopScreen(
                    store: store,
                    persona: store.visiblePersonas.first(where: { $0.id == persona.id }) ?? persona,
                    identity: store.currentIdentity
                )
            }
        }
        // 「管理预设」里删除了当前绑定的预设：回退到「不使用预设」。
        .onChange(of: store.presets.map(\.id)) { _, ids in
            if let selectedPresetID, !ids.contains(selectedPresetID) {
                self.selectedPresetID = nil
            }
        }
        .onDisappear {
            task?.cancel()
            task = nil
        }
    }

    // MARK: - 提示词预设

    @ViewBuilder
    private var presetSection: some View {
        Menu {
            Button {
                selectedPresetID = nil
            } label: {
                Label("不使用预设", systemImage: "slash.circle")
            }
            .accessibilityIdentifier("persona-preset-none")
            ForEach(store.presets) { preset in
                Button {
                    selectedPresetID = preset.id
                } label: {
                    Label(preset.title.isEmpty ? "未命名预设" : preset.title,
                          systemImage: selectedPresetID == preset.id ? "checkmark" : "doc.text")
                }
                .accessibilityIdentifier(presetAccessibilityIdentifier(preset))
            }
        } label: {
            HStack {
                Text(selectedPresetTitle)
                Spacer()
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityIdentifier("persona-preset-picker")

        Button("管理预设") { showingPresetManager = true }
            .accessibilityIdentifier("persona-preset-manage")

        Text("预设会拼接在角色设定之前，支持 {{char}} 与 {{user}} 占位符；角色只保存所选预设，不会复制文案。")
            .font(.caption)
            .foregroundStyle(.secondary)
    }

    private var selectedPresetTitle: String {
        guard let selectedPresetID,
              let preset = store.presets.first(where: { $0.id == selectedPresetID }) else {
            return "不使用预设"
        }
        return preset.title.isEmpty ? "未命名预设" : preset.title
    }

    /// 内置预设保留旧的 `persona-preset-<id>` accessibility 格式（旧 id 不删除），
    /// 用户自建预设用 UUID。
    private func presetAccessibilityIdentifier(_ preset: PromptPreset) -> String {
        "persona-preset-\(PersonaPresets.seed(forPresetID: preset.id)?.id ?? preset.id.uuidString)"
    }

    /// 旧角色 `presetID` 存过 `PersonaPresets` 的字符串 id（UUID 解析失败）
    /// 或引用的预设已删除时，编辑器显示「不使用预设」，保存后顺带清掉旧值。
    private static func initialPresetID(for persona: Persona, store: ChatStore) -> UUID? {
        guard let raw = persona.presetID, let id = UUID(uuidString: raw) else { return nil }
        return store.presets.contains { $0.id == id } ? id : nil
    }

    // MARK: - 角色照片

    @ViewBuilder
    private var avatarSection: some View {
        HStack(spacing: 16) {
            avatarPreview
                .frame(width: 72, height: 72)
            VStack(alignment: .leading, spacing: 10) {
                PhotosPicker(selection: $photoItem, matching: .images) {
                    Label("选择照片", systemImage: "photo")
                }
                .accessibilityIdentifier("persona-photo-picker")
                if hasPhotoInDraft {
                    Button("移除照片", role: .destructive) {
                        pendingPhotoData = nil
                        pendingPhotoPreview = nil
                        removesPhoto = true
                        photoItem = nil
                        avatarDescription = nil
                    }
                    .accessibilityIdentifier("persona-photo-remove")
                }
                if loadingPhoto {
                    Text("正在读取照片…")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
        if hasPhotoInDraft {
            Button(describingAvatar ? "识别中…" : "AI 识别头像", action: describeAvatar)
                .accessibilityIdentifier("persona-describe-avatar")
            Text("识别时会把此头像发送给角色当前选用的云端模型。")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        if let avatarDescription {
            Text(avatarDescription).textSelection(.enabled)
            Button("写入角色记忆") {
                let memory = persona.memory.trimmingCharacters(in: .whitespacesAndNewlines)
                persona.memory = (memory.isEmpty ? "" : memory + "\n") + "[头像形象] " + avatarDescription
                self.avatarDescription = nil
            }
        }
        // 无照片时保留既有 SF Symbol 选择，作为照片缺失/加载失败的回退。
        if !hasPhotoInDraft {
            Menu {
                ForEach(Self.avatarSymbols, id: \.self) { symbol in
                    Button {
                        selectedSymbol = symbol
                    } label: {
                        Label(symbol, systemImage: symbol)
                    }
                }
            } label: {
                Label("无照片时使用的头像图标", systemImage: "person.crop.circle")
            }
            .accessibilityIdentifier("persona-avatar-symbol")
            .accessibilityLabel("选择备用头像图标")
        }
    }

    @ViewBuilder
    private var avatarPreview: some View {
        if let pendingPhotoPreview {
            Image(uiImage: pendingPhotoPreview)
                .resizable()
                .interpolation(.high)
                .scaledToFill()
                .frame(width: 72, height: 72)
                .clipShape(.circle)
                .overlay { Circle().strokeBorder(Color(uiColor: .separator).opacity(0.6), lineWidth: 0.8) }
                .accessibilityIdentifier("persona-avatar")
                .accessibilityLabel("角色头像")
        } else {
            PersonaAvatarView(symbol: selectedSymbol, photo: currentPhoto, size: 72, name: persona.name)
        }
    }

    /// 草稿中仍要保留的照片（尚未保存的新图由 `pendingPhotoPreview` 预览）。
    private var currentPhoto: ImageAttachment? {
        removesPhoto ? nil : persona.avatar
    }

    private var hasPhotoInDraft: Bool {
        pendingPhotoPreview != nil || currentPhoto != nil
    }

    private func describeAvatar() {
        guard task == nil, hasPhotoInDraft else { return }
        let role = draftPersona
        let photo = currentPhoto
        let selected = pendingPhotoData
        avatarDescription = nil
        error = nil
        describingAvatar = true
        task = Task {
            defer { task = nil; describingAvatar = false }
            var temporaryPhoto: ImageAttachment?
            do {
                let image: ImageAttachment
                if let selected {
                    let jpeg = await Task.detached(priority: .userInitiated) {
                        AvatarImageProcessor.normalizedJPEG(from: selected)
                    }.value
                    guard let jpeg else { error = "无法读取所选照片。"; return }
                    try Task.checkCancellation()
                    image = try await AttachmentStore.shared.save(imageData: jpeg, suggestedName: "avatar-analysis.jpg")
                    temporaryPhoto = image
                } else if let photo {
                    image = photo
                } else {
                    return
                }
                try Task.checkCancellation()
                let result = try await store.describeAvatar(image, for: role)
                if !Task.isCancelled { avatarDescription = result }
            } catch {
                if !Task.isCancelled { self.error = error.localizedDescription }
            }
            if let temporaryPhoto { await AttachmentStore.shared.remove(temporaryPhoto) }
        }
    }

    private func loadSelectedPhoto(_ item: PhotosPickerItem?) {
        guard let item else { return }
        task?.cancel()
        loadingPhoto = true
        task = Task {
            defer {
                task = nil
                loadingPhoto = false
            }
            guard let data = try? await item.loadTransferable(type: Data.self),
                  let preview = UIImage(data: data) else {
                if !Task.isCancelled { error = "无法读取所选照片。" }
                return
            }
            guard !Task.isCancelled else { return }
            pendingPhotoData = data
            pendingPhotoPreview = preview
            removesPhoto = false
            error = nil
        }
    }

    // MARK: - 角色专属模型

    @ViewBuilder
    private var modelSection: some View {
        HStack(alignment: .firstTextBaseline) {
            Text("当前状态")
            Spacer(minLength: 8)
            Text(store.modelStatusText(for: draftPersona))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.trailing)
        }
        .accessibilityIdentifier("persona-model-status")

        Menu {
            Button {
                selectedChoice = .followGlobal
            } label: {
                Label("跟随当前回复来源", systemImage: "arrow.triangle.2.circlepath")
            }
            if !store.visibleConnections.isEmpty {
                Section("云端连接") {
                    ForEach(store.visibleConnections) { connection in
                        let usable = store.connectionIsUsable(connection.id)
                        Button {
                            selectedChoice = .cloud(connection.id)
                        } label: {
                            Label(usable ? connection.name : "\(connection.name)（需更高会员等级）",
                                  systemImage: usable ? "cloud" : "lock.fill")
                        }
                        .disabled(!usable)
                    }
                }
            }
            if !store.localModels.isEmpty {
                Section("本地模型") {
                    ForEach(store.localModels) { model in
                        Button {
                            selectedChoice = .local(model.id)
                        } label: {
                            Label(model.name, systemImage: "cpu")
                        }
                    }
                }
            }
        } label: {
            HStack {
                Text(selectedChoiceTitle)
                Spacer()
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityIdentifier("persona-model-picker")

        Text("角色只记住用哪个连接/模型；地址、密钥、温度与最大 Token 在「云端」页统一维护。")
            .font(.caption)
            .foregroundStyle(.secondary)
    }

    private var selectedChoiceTitle: String {
        switch selectedChoice {
        case .followGlobal:
            return "跟随当前回复来源"
        case .local(let id):
            return store.localModels.first { $0.id == id }?.name ?? "本地模型"
        case .cloud(let id):
            return store.visibleConnections.first { $0.id == id }?.name ?? "云端连接"
        case .stale:
            return "原选择已不可用"
        }
    }

    /// 当前编辑器里的选择（尚未保存）。状态行据此实时显示，而不是显示已保存的旧状态。
    private var draftPersona: Persona {
        var draft = persona
        switch selectedChoice {
        case .followGlobal:
            draft.preferredModelRef = nil
            draft.preferredModelSource = nil
        case .local(let id):
            draft.preferredModelRef = id.uuidString
            draft.preferredModelSource = .local
        case .cloud(let id):
            draft.preferredModelRef = id.uuidString
            draft.preferredModelSource = .cloud
        case .stale(let reference):
            // 保留旧数据可能没有的 preferredModelSource，避免把 legacy 绑定改成另一类。
            draft.preferredModelRef = reference
        }
        return draft
    }

    // MARK: - 保存

    private func save() {
        guard task == nil, !loadingPhoto else { return }
        persona.name = persona.name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedBio = bioText.trimmingCharacters(in: .whitespacesAndNewlines)
        persona.bio = trimmedBio.isEmpty ? nil : trimmedBio
        persona.avatarSymbol = selectedSymbol
        // 只保存预设引用；预设正文不再复制进角色字段（旧值在此一次性清空）。
        persona.presetID = selectedPresetID?.uuidString

        if let message = modelSelectionError() {
            error = message
            LumaHaptics.error()
            return
        }

        var updated = draftPersona
        if removesPhoto { updated.avatar = nil }

        guard let data = pendingPhotoData else {
            error = nil
            commit(updated)
            return
        }

        error = nil
        task = Task {
            defer { task = nil }
            // 归一化（HEIC → JPEG、<=1024、修正 EXIF 方向）放到后台线程。
            let jpeg = await Task.detached(priority: .userInitiated) {
                AvatarImageProcessor.normalizedJPEG(from: data)
            }.value
            guard let jpeg else {
                if !Task.isCancelled { error = "无法读取所选照片。" }
                return
            }
            guard !Task.isCancelled else { return }
            let saved: ImageAttachment
            do {
                saved = try await AttachmentStore.shared.save(imageData: jpeg,
                                                              suggestedName: "persona-avatar.jpg")
            } catch {
                if !Task.isCancelled { self.error = error.localizedDescription }
                return
            }
            guard !Task.isCancelled else {
                await AttachmentStore.shared.remove(saved)
                return
            }
            var toSave = updated
            toSave.avatar = saved
            if store.savePersona(toSave) {
                LumaHaptics.success()
                dismiss()
            } else {
                // 保存失败：删除刚写入的新文件，旧角色/旧照片保持不动（由 store 保证）。
                await AttachmentStore.shared.remove(saved)
                if !Task.isCancelled, store.error == nil { self.error = "保存失败，请重试。" }
                if !Task.isCancelled { LumaHaptics.error() }
            }
        }
    }

    /// 无新照片时同步提交；失败保留编辑页并让 `StoreError` 显示 store.error。
    private func commit(_ updated: Persona) {
        if store.savePersona(updated) {
            LumaHaptics.success()
            dismiss()
        } else {
            if store.error == nil { error = "保存失败，请重试。" }
            LumaHaptics.error()
        }
    }

    private func cancel() {
        task?.cancel()
        task = nil
        dismiss()
    }

    /// 只拦截「新选择」的非法配置：已存在的失效/锁定绑定允许保存其它字段，
    /// 发送时由 `ChatStore.resolveDestination` 给出精确错误（与规格 B2.2 一致）。
    private func modelSelectionError() -> String? {
        guard selectedChoice != initialChoice else { return nil }
        switch selectedChoice {
        case .cloud(let id):
            guard store.visibleConnections.contains(where: { $0.id == id }) else {
                return "原选择已不可用，请重新选择。"
            }
            guard store.connectionIsUsable(id) else {
                return "此 API 配置需要更高会员等级，请到会员中心升级或重新选择配置。"
            }
        case .local(let id):
            guard store.localModels.contains(where: { $0.id == id }) else {
                return "本地模型不可用，请选择已导入的模型。"
            }
        case .followGlobal, .stale:
            break
        }
        return nil
    }

    // MARK: - 初始选择

    /// 把旧的 `preferredModelRef` + `preferredModelSource` 还原成类型化选择。
    /// 目标已删除/ref 非法时归为 `.stale`，以便显示「原选择已不可用」而不静默改成跟随全局
    /// （发送时仍由 `replyTarget` 报错，不自动回落）。
    private static func initialModelChoice(for persona: Persona, store: ChatStore) -> PersonaModelChoice {
        guard let reference = persona.preferredModelRef, !reference.isEmpty else { return .followGlobal }
        guard let id = UUID(uuidString: reference) else { return .stale(reference) }
        switch persona.preferredModelSource {
        case .local:
            return store.localModels.contains { $0.id == id } ? .local(id) : .stale(reference)
        case .cloud:
            return store.visibleConnections.contains { $0.id == id } ? .cloud(id) : .stale(reference)
        case .appleIntelligence:
            return .stale(reference)
        case nil:
            // 旧角色只保存 UUID：先本地后云端，与 ChatStore.replyTarget 的推断顺序一致。
            if store.localModels.contains(where: { $0.id == id }) { return .local(id) }
            if store.visibleConnections.contains(where: { $0.id == id }) { return .cloud(id) }
            return .stale(reference)
        }
    }
}

// MARK: - 提示词预设管理（对齐 Android PromptEditorScreen 的最小集）

/// 提示词预设管理页：列表 + 新建/编辑 + 删除确认 + 恢复默认。
///
/// 放在 `PersonaEditor.swift` 内（不新增 Swift 源文件）：从角色编辑页的
/// 「提示词预设 → 管理预设」进入，所有改动直接写 `ChatStore`（共享配置）。
private struct PresetManagerSheet: View {
    let store: ChatStore
    @Environment(\.dismiss) private var dismiss
    @State private var editing: PromptPreset?
    @State private var confirmingRestore = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    if store.presets.isEmpty {
                        Text("还没有预设。点右上角 + 新建，或恢复默认。")
                            .foregroundStyle(.secondary)
                    }
                    ForEach(store.presets) { preset in
                        Button {
                            editing = preset
                        } label: {
                            PresetRow(preset: preset)
                        }
                        .accessibilityIdentifier("preset-row-\(preset.id.uuidString)")
                        .contextMenu {
                            if let json = try? PortableProfileJSON.exportPresets([preset]) {
                                ShareLink(item: ProfileJSONDocument(data: json), preview: SharePreview(preset.title)) {
                                    Label("分享预设 JSON", systemImage: "square.and.arrow.up")
                                }
                            }
                        }
                    }
                } footer: {
                    Text("预设会拼接在角色设定之前，支持 {{char}} 与 {{user}} 占位符。删除后引用它的角色会回退到「不使用预设」。")
                }
            }
            .navigationTitle("提示词预设")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("完成") { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    ProfileTransferMenu(
                        filename: "luma-prompt-presets", importData: store.importPresets,
                        exportData: { try PortableProfileJSON.exportPresets(store.presets) }
                    )
                }
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        editing = PromptPreset()
                    } label: {
                        Label("新建预设", systemImage: "plus")
                    }
                    .accessibilityIdentifier("preset-new")
                }
            }
            .safeAreaInset(edge: .bottom) {
                Button {
                    confirmingRestore = true
                } label: {
                    Label("恢复默认预设", systemImage: "arrow.counterclockwise")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
                .padding()
                .accessibilityIdentifier("preset-restore")
            }
            .navigationDestination(item: $editing) { preset in
                PresetEditView(store: store, preset: preset)
            }
            .alert("恢复默认预设？", isPresented: $confirmingRestore) {
                Button("恢复") { _ = store.restoreDefaultPresets() }
                    .accessibilityIdentifier("preset-restore-confirm")
                Button("取消", role: .cancel) {}
            } message: {
                Text("内置预设会被恢复为默认内容；你自己创建的预设不会被删除。")
            }
        }
    }
}

private struct PresetRow: View {
    let preset: PromptPreset

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Text(preset.title.isEmpty ? "未命名预设" : preset.title)
                    .font(.headline)
                    .foregroundStyle(.primary)
                if preset.isBuiltin {
                    Text("内置")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Text(preset.content
                .replacingOccurrences(of: "\n", with: " ")
                .trimmingCharacters(in: .whitespacesAndNewlines))
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }
}

private struct PresetEditView: View {
    let store: ChatStore
    let preset: PromptPreset
    @Environment(\.dismiss) private var dismiss
    @State private var title: String
    @State private var content: String
    @State private var confirmingDelete = false
    @State private var error: String?

    init(store: ChatStore, preset: PromptPreset) {
        self.store = store
        self.preset = preset
        _title = State(initialValue: preset.title)
        _content = State(initialValue: preset.content)
    }

    /// 已落盘的预设才能删除；`PromptPreset()` 新建的临时对象不在列表里。
    private var exists: Bool {
        store.presets.contains { $0.id == preset.id }
    }

    var body: some View {
        Form {
            Section {
                TextField("名称", text: $title)
                    .accessibilityIdentifier("preset-title")
            }
            Section {
                TextEditor(text: $content)
                    .frame(minHeight: 180)
                    .accessibilityIdentifier("preset-content")
            } header: {
                Text("提示词内容")
            } footer: {
                Text("支持 {{char}} 与 {{user}} 占位符，请求时分别替换为角色名与用户身份名。")
            }
            if let error {
                Section {
                    Text(error)
                        .foregroundStyle(.red)
                        .accessibilityIdentifier("preset-error")
                }
            }
            if exists {
                Section {
                    Button("删除预设", role: .destructive) { confirmingDelete = true }
                        .accessibilityIdentifier("preset-delete")
                } footer: {
                    Text("内置预设删除后会在下次启动按 Android 语义补回。")
                }
            }
        }
        .navigationTitle(exists ? "编辑预设" : "新建预设")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("保存") { save() }
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("preset-save")
            }
        }
        .alert("删除预设「\(preset.title.isEmpty ? "未命名预设" : preset.title)」？",
               isPresented: $confirmingDelete) {
            Button("删除", role: .destructive) {
                guard store.deletePreset(preset.id) else {
                    error = store.error ?? "删除失败，请重试。"
                    return
                }
                dismiss()
            }
            .accessibilityIdentifier("preset-delete-confirm")
            Button("取消", role: .cancel) {}
        } message: {
            Text("引用这个预设的角色会回退到「不使用预设」。")
        }
    }

    private func save() {
        var edited = preset
        edited.title = title
        edited.content = content
        guard store.savePreset(edited) else {
            error = store.error ?? "保存失败，请重试。"
            return
        }
        dismiss()
    }
}
