import SwiftUI
import UniformTypeIdentifiers

/// 本地模型页。
///
/// 从原 `LumaLocalApp.swift` 的 `private struct LocalModelsScreen` 原样搬出（private → internal），
/// 逐字保留「在线下载」NavigationLink、「导入 GGUF」按钮、`fileImporter`、
/// `ProgressView("正在导入模型…")`、模型列表与「本地模型」navigationTitle。
///
/// P1-3：每个模型行新增「模型设置」入口，编辑该模型专属的
/// temperature / topP / topK / maxTokens / contextTokens / systemPrompt，
/// 保存走 `ChatStore.saveGenerationSettings(_:for:)`（只落该模型的 `generation`，
/// 不改当前选择），范围与 Android `ModelSettings.sanitized()` 一致。
struct LocalModelsScreen: View {
    let store: ChatStore
    @Environment(AppLanguageStore.self) private var l10n
    @State var showingImporter: Bool
    @State private var editingModel: LocalModel?
    @State private var deletingModel: LocalModel?

    init(store: ChatStore) {
        self.store = store
        _showingImporter = State(initialValue: false)
    }

    var body: some View {
        List {
            NavigationLink {
                ModelDownloadsScreen(store: store)
            } label: {
                Label(l10n.t("在线下载"), systemImage: "arrow.down.circle")
            }
            NavigationLink {
                VoiceModelsScreen()
            } label: {
                Label(l10n.t("语音模型"), systemImage: "waveform")
            }
            NavigationLink {
                LocalTokenStatsScreen(store: store)
            } label: {
                HStack {
                    Label(l10n.t("Token 用量统计"), systemImage: "chart.bar.xaxis")
                    Spacer()
                    let total = store.localTokenStats.reduce(0) { $0 + $1.cumulative.totalTokens }
                    if total > 0 {
                        Text("\(total) tokens")
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .accessibilityIdentifier("local-token-stats-entry")
            if store.importingModel {
                ProgressView(l10n.t("正在导入模型…"))
            }
            if store.localModels.isEmpty && !store.importingModel {
                ContentUnavailableView(l10n.t("还没有本地模型"), systemImage: "cpu",
                                       description: Text(l10n.t("从「文件」导入 GGUF 或 LiteRT-LM，即可在设备上离线聊天。")))
            }
            ForEach(store.localModels) { model in
                modelRow(model)
                    .swipeActions(allowsFullSwipe: false) {
                        Button(l10n.t("删除"), role: .destructive) { deletingModel = model }
                            .disabled(store.generatingFor != nil || store.generatingStandalone)
                    }
            }
            if store.activeLocalModel != nil {
                Button(l10n.t("卸载当前模型"), systemImage: "eject") {
                    Task { await store.unloadLocalModel() }
                }
                .disabled(store.generatingFor != nil || store.generatingStandalone)
            }
        }
        .navigationTitle(l10n.t("本地模型"))
        .toolbar {
            Button {
                showingImporter = true
            } label: {
                Label(l10n.t("导入模型"), systemImage: "plus")
            }
            .accessibilityIdentifier("导入 GGUF")
            .disabled(store.importingModel || store.downloadState != nil || store.generatingFor != nil)
        }
        .fileImporter(isPresented: $showingImporter, allowedContentTypes: [.data]) { result in
            switch result {
            case .success(let url):
                Task { await store.importLocalModel(url) }
            case .failure(let error):
                store.error = error.localizedDescription
            }
        }
        .sheet(item: $editingModel) { model in
            ModelGenerationSettingsSheet(store: store, model: model)
        }
        .confirmationDialog(l10n.t("删除模型文件？"), isPresented: Binding(
            get: { deletingModel != nil }, set: { if !$0 { deletingModel = nil } }
        ), titleVisibility: .visible, presenting: deletingModel) { model in
            Button(l10n.t("删除模型"), role: .destructive) { Task { await store.deleteLocalModel(model.id) } }
        } message: { model in
            Text("「\(model.name)」将从本机删除。")
        }
    }

    /// 一行 = 「选择模型」主按钮 + 「模型设置」齿轮按钮。
    ///
    /// 主按钮保留原有 accessibility id / value（`local-model-<uuid>`、`当前模型`）与
    /// 「点击行选择模型」的交互；齿轮只打开该模型的设置 sheet。
    @ViewBuilder
    private func modelRow(_ model: LocalModel) -> some View {
        let isSelected = store.activeLocalModel?.id == model.id
        HStack(spacing: 8) {
            Button {
                store.selectLocalModel(model.id)
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(model.name)
                        Text(model.fileFormat == .gguf ? "GGUF" : "LiteRT-LM").font(.caption2)
                        Text(ByteCountFormatter.string(fromByteCount: model.byteCount, countStyle: .file))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        if !store.localModelFileExists(model) {
                            Text(l10n.t("模型文件未在此设备，请重新导入或下载"))
                                .font(.caption2)
                                .foregroundStyle(.orange)
                        }
                    }
                    Spacer()
                    if store.replySource == .local && isSelected {
                        Image(systemName: "checkmark.circle.fill")
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("local-model-\(model.id.uuidString)")
            .accessibilityValue(isSelected ? l10n.t("当前模型") : "")
            .disabled(store.generatingFor != nil)

            Button {
                editingModel = model
            } label: {
                Image(systemName: "gearshape")
                    .foregroundStyle(.secondary)
                    .frame(width: 34, height: 34)
            }
            .buttonStyle(.borderless)
            .accessibilityLabel(l10n.t("模型设置"))
            .accessibilityIdentifier("model-settings-\(model.id.uuidString)")
            .disabled(store.generatingFor != nil)
        }
    }
}

/// 单个本地模型的推理参数编辑页（对齐 Android `ModelSettingsScreen` 的
/// 采样参数 / 上下文长度 / 系统提示词三块，滑块范围来自 Android `ModelSettings.sanitized()`）。
struct ModelGenerationSettingsSheet: View {
    let store: ChatStore
    let model: LocalModel
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    @State private var settings: LocalGenerationSettings
    @State private var error: String?
    @State private var capabilityTask: Task<Void, Never>?
    @State private var capabilityResult: String?

    init(store: ChatStore, model: LocalModel) {
        self.store = store
        self.model = model
        _settings = State(initialValue: model.effectiveGeneration)
    }

    var body: some View {
        NavigationStack {
            Form {
                if let error {
                    Section {
                        Text(error).foregroundStyle(.red)
                    }
                }

                Section {
                    Text("该模型专属的推理配置，仅对本模型生效，不会影响其它模型。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Text("\(model.name) · \(model.fileFormat == .gguf ? "GGUF" : "LiteRT-LM")")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }

                Section(l10n.t("采样参数")) {
                    sliderRow("Temperature",
                              value: $settings.temperature, range: 0...2, step: 0.05,
                              display: String(format: "%.2f", settings.temperature),
                              hint: "越高越有创造力，越低越稳定",
                              identifier: "model-temperature")
                    sliderRow("Top-P",
                              value: $settings.topP, range: 0.05...1, step: 0.01,
                              display: String(format: "%.2f", settings.topP),
                              hint: "控制采样候选范围",
                              identifier: "model-topp")
                    sliderRow("Top-K",
                              value: Binding(get: { Double(settings.topK) },
                                             set: { settings.topK = Int($0.rounded()) }),
                              range: 1...100, step: 1,
                              display: "\(settings.topK)",
                              hint: "每一步保留的候选词数量",
                              identifier: "model-topk")
                    sliderRow("最大输出 Token",
                              value: Binding(get: { Double(settings.maxTokens) },
                                             set: { settings.maxTokens = Int($0.rounded()) }),
                              range: 64...8192, step: 64,
                              display: "\(settings.maxTokens)",
                              hint: "单次回复的长度上限",
                              identifier: "model-max-tokens")
                }

                Section("上下文长度") {
                    sliderRow("上下文 Token",
                              value: Binding(get: { Double(settings.contextTokens) },
                                             set: { settings.contextTokens = Int($0.rounded()) }),
                              range: 1024...32768, step: 512,
                              display: "\(settings.contextTokens) tokens",
                              hint: "越大越占内存；过大会导致模型加载失败",
                              identifier: "model-context-tokens")
                    Text("长会话会按该上下文自动裁剪历史；模型训练上下文更小时取较小值。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                if model.fileFormat == .litertlm {
                    Section("推理后端") {
                        Picker("推理后端", selection: Binding(get: { settings.effectiveBackend },
                                                              set: { settings.backend = $0 })) {
                            ForEach(LocalGenerationSettings.Backend.allCases, id: \.self) { backend in
                                Text(backend.title).tag(backend)
                            }
                        }
                        .pickerStyle(.segmented)
                        .accessibilityIdentifier("model-inference-backend")
                        Text("自动和 GPU 模式会在模型支持时先尝试 GPU，失败后改用 CPU。新设置在下一次生成时生效。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                Section("系统提示词") {
                    TextEditor(text: $settings.systemPrompt)
                        .frame(minHeight: 120)
                        .accessibilityIdentifier("model-system-prompt")
                    Button(l10n.t("恢复默认提示词")) {
                        settings.systemPrompt = LocalGenerationSettings.defaultSystemPrompt
                    }
                    .accessibilityIdentifier("model-system-prompt-reset")
                }

                Section(l10n.t("Token 用量")) {
                    if let stats = store.tokenStats(for: model.id) {
                        if let last = stats.lastTurn {
                            tokenSummaryRow(title: l10n.t("本次生成"), counters: last)
                        }
                        tokenSummaryRow(title: l10n.t("累计用量"), counters: stats.cumulative)
                        NavigationLink(l10n.t("按会话查看与重置")) {
                            ModelTokenStatsDetailView(store: store, modelID: model.id, modelName: model.name)
                        }
                    } else {
                        Text(l10n.t("暂无本模型推理统计"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                Section(l10n.t("模型能力检查")) {
                    Button(capabilityTask == nil ? l10n.t("加载并自检") : l10n.t("正在检查…")) {
                        capabilityResult = nil
                        capabilityTask = Task {
                            defer { capabilityTask = nil }
                            do {
                                let result = try await store.checkLocalModel(model)
                                guard !Task.isCancelled else { return }
                                capabilityResult = "文字回复：\(result.reply)\n短篇创作：\(result.writing)\n读图：\(result.vision ? "模型声明支持" : "模型不支持")"
                            } catch {
                                if !Task.isCancelled { capabilityResult = error.localizedDescription }
                            }
                        }
                    }
                    .disabled(capabilityTask != nil || store.generatingFor != nil || store.generatingStandalone)
                    if let capabilityResult {
                        Text(capabilityResult).font(.caption).textSelection(.enabled)
                    }
                }

                Section {
                    Button(l10n.t("恢复该模型的默认配置"), role: .destructive) {
                        settings = .defaults(for: model.name)
                        error = nil
                    }
                    .accessibilityIdentifier("model-settings-reset")
                }
            }
            .navigationTitle(l10n.t("模型设置"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        guard store.saveGenerationSettings(settings, for: model.id) else {
                            error = store.error ?? "无法保存模型设置。"
                            return
                        }
                        dismiss()
                    }
                    .accessibilityIdentifier("model-settings-save")
                }
            }
        }
        .onDisappear { capabilityTask?.cancel() }
    }

    /// 一行滑块：标题 + 当前值 + Slider + 说明（对齐 Android `SettingSlider` 的信息密度）。
    @ViewBuilder
    private func sliderRow(_ title: String, value: Binding<Double>,
                           range: ClosedRange<Double>, step: Double,
                           display: String, hint: String, identifier: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title)
                Spacer()
                Text(display)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
            Slider(value: value, in: range, step: step)
                .accessibilityIdentifier(identifier)
            Text(hint)
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 2)
    }

    @ViewBuilder
    private func tokenSummaryRow(title: String, counters: TokenUsageCounters) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(title)
                if counters.isEstimated {
                    Text(l10n.t("估算"))
                        .font(.caption2)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 1)
                        .background(Color.orange.opacity(0.16), in: Capsule())
                        .foregroundStyle(.orange)
                }
                Spacer()
                Text("\(counters.totalTokens) tokens")
                    .font(.subheadline.weight(.medium))
                    .monospacedDigit()
            }
            Text(l10n.format("输入 %d · 输出 %d", counters.inputTokens, counters.outputTokens))
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
        }
    }
}

/// 本地模型 Token 用量总览页（IOS-QA-11）：按模型展示本次/累计输入、输出与总 Token，
/// 明确区分精确计数与估算口径，支持按会话查看与重置统计。
struct LocalTokenStatsScreen: View {
    let store: ChatStore
    @Environment(AppLanguageStore.self) private var l10n
    @State private var confirmingResetAll = false

    private var entries: [(modelID: UUID, name: String, stats: LocalModelTokenStats?)] {
        var seen = Set<UUID>()
        var rows: [(UUID, String, LocalModelTokenStats?)] = []
        for model in store.localModels {
            seen.insert(model.id)
            rows.append((model.id, model.name, store.tokenStats(for: model.id)))
        }
        for stat in store.localTokenStats where !seen.contains(stat.modelID) {
            rows.append((stat.modelID, stat.modelName, stat))
        }
        return rows
    }

    var body: some View {
        List {
            Section {
                Text(l10n.t("仅统计本机离线推理产生的 Token 消耗，不含云端 API 请求与费用。GGUF 模型由 llama.cpp 分词器精确计数；框架未提供精确计数或中途中断时会标注「估算」。"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } header: {
                Text(l10n.t("统计口径说明"))
            }

            if entries.isEmpty {
                ContentUnavailableView(
                    l10n.t("还没有本地模型"),
                    systemImage: "chart.bar.xaxis",
                    description: Text(l10n.t("导入并运行本地模型后，这里会按模型与会话记录 Token 用量。"))
                )
            } else {
                Section(l10n.t("按模型统计")) {
                    ForEach(entries, id: \.modelID) { entry in
                        NavigationLink {
                            ModelTokenStatsDetailView(store: store, modelID: entry.modelID, modelName: entry.name)
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text(entry.name)
                                        .font(.headline)
                                    Spacer()
                                    if let stats = entry.stats {
                                        if stats.cumulative.isEstimated {
                                            Text(l10n.t("估算"))
                                                .font(.caption2)
                                                .padding(.horizontal, 6)
                                                .padding(.vertical, 2)
                                                .background(Color.orange.opacity(0.16), in: Capsule())
                                                .foregroundStyle(.orange)
                                        }
                                        Text("\(stats.cumulative.totalTokens)")
                                            .font(.subheadline.weight(.semibold))
                                            .monospacedDigit()
                                    } else {
                                        Text("0")
                                            .font(.subheadline)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                if let stats = entry.stats {
                                    if let last = stats.lastTurn {
                                        Text(l10n.format("本次：输入 %d · 输出 %d · 总计 %d",
                                                         last.inputTokens, last.outputTokens, last.totalTokens)
                                             + (last.isEstimated ? " (\(l10n.t("估算")))" : ""))
                                            .font(.caption)
                                            .monospacedDigit()
                                            .foregroundStyle(.secondary)
                                    }
                                    Text(l10n.format("累计：输入 %d · 输出 %d · 总计 %d",
                                                     stats.cumulative.inputTokens,
                                                     stats.cumulative.outputTokens,
                                                     stats.cumulative.totalTokens))
                                        .font(.caption)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                } else {
                                    Text(l10n.t("暂无推理记录"))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .padding(.vertical, 2)
                        }
                        .accessibilityIdentifier("token-stats-model-\(entry.modelID.uuidString)")
                    }
                }
            }

            if !store.localTokenStats.isEmpty {
                Section {
                    Button(l10n.t("重置全部 Token 统计"), role: .destructive) {
                        confirmingResetAll = true
                    }
                    .accessibilityIdentifier("token-stats-reset-all")
                }
            }
        }
        .navigationTitle(l10n.t("Token 用量统计"))
        .confirmationDialog(l10n.t("重置全部本地 Token 统计？"), isPresented: $confirmingResetAll, titleVisibility: .visible) {
            Button(l10n.t("重置"), role: .destructive) {
                _ = store.resetAllLocalTokenStats()
            }
        } message: {
            Text(l10n.t("将清空所有本地模型的本次、累计及按会话 Token 计数，不影响聊天记录与模型文件。"))
        }
    }
}

struct ModelTokenStatsDetailView: View {
    let store: ChatStore
    let modelID: LocalModel.ID
    let modelName: String
    @Environment(AppLanguageStore.self) private var l10n
    @State private var confirmingResetModel = false

    private var stats: LocalModelTokenStats? {
        store.tokenStats(for: modelID)
    }

    private var conversations: [ConversationTokenUsage] {
        stats?.visibleConversations(for: store.activeIdentityID) ?? []
    }

    var body: some View {
        List {
            if let stats {
                Section(l10n.t("模型总览")) {
                    if let last = stats.lastTurn {
                        counterBlock(title: l10n.t("本次生成"), counters: last)
                    }
                    counterBlock(title: l10n.t("累计用量"), counters: stats.cumulative)
                }
                Section(l10n.t("按会话统计")) {
                    if conversations.isEmpty {
                        Text(l10n.t("暂无按会话明细（仅包含当前身份下通过对话产生的记录）。"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(conversations) { item in
                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text(conversationTitle(for: item))
                                        .font(.subheadline.weight(.medium))
                                    Spacer()
                                    if item.cumulative.isEstimated {
                                        Text(l10n.t("估算"))
                                            .font(.caption2)
                                            .foregroundStyle(.orange)
                                    }
                                    Text("\(item.cumulative.totalTokens) tokens")
                                        .font(.caption.weight(.semibold))
                                        .monospacedDigit()
                                }
                                if let last = item.lastTurn {
                                    Text(l10n.format("本次：输入 %d · 输出 %d · 总计 %d",
                                                     last.inputTokens, last.outputTokens, last.totalTokens))
                                        .font(.caption2)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                }
                                Text(l10n.format("累计：输入 %d · 输出 %d · 总计 %d",
                                                 item.cumulative.inputTokens,
                                                 item.cumulative.outputTokens,
                                                 item.cumulative.totalTokens))
                                    .font(.caption2)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                            }
                            .swipeActions(edge: .trailing) {
                                Button(l10n.t("重置"), role: .destructive) {
                                    _ = store.resetLocalTokenStats(for: modelID, conversationID: item.conversationID)
                                }
                            }
                        }
                    }
                }
                Section {
                    Button(l10n.t("重置该模型统计"), role: .destructive) {
                        confirmingResetModel = true
                    }
                    .accessibilityIdentifier("token-stats-reset-model")
                }
            } else {
                ContentUnavailableView(
                    l10n.t("暂无用量记录"),
                    systemImage: "chart.bar",
                    description: Text(l10n.t("使用该本地模型回复后，这里会展示输入、输出及总 Token 用量。"))
                )
            }
        }
        .navigationTitle(modelName)
        .confirmationDialog(l10n.t("重置该模型 Token 统计？"), isPresented: $confirmingResetModel, titleVisibility: .visible) {
            Button(l10n.t("重置"), role: .destructive) {
                _ = store.resetLocalTokenStats(for: modelID)
            }
        }
    }

    private func conversationTitle(for item: ConversationTokenUsage) -> String {
        if let live = store.visibleConversations.first(where: { $0.id == item.conversationID }) {
            let roleName = store.persona(for: live).name
            return "\(roleName) · \(live.title)"
        }
        return item.conversationTitle ?? l10n.t("已删除会话")
    }

    @ViewBuilder
    private func counterBlock(title: String, counters: TokenUsageCounters) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title).font(.headline)
                if counters.isEstimated {
                    Text(l10n.t("估算"))
                        .font(.caption2)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Color.orange.opacity(0.16), in: Capsule())
                        .foregroundStyle(.orange)
                }
                Spacer()
                Text("\(counters.totalTokens) tokens")
                    .font(.subheadline.weight(.semibold))
                    .monospacedDigit()
            }
            Text(l10n.format("输入 %d · 输出 %d", counters.inputTokens, counters.outputTokens))
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 2)
    }
}

struct VoiceModelsScreen: View {
    @Environment(VoiceModelStore.self) private var models
    @Environment(AppLanguageStore.self) private var l10n
    @State private var importing = false
    @State private var confirmingRemoval = false

    var body: some View {
        Form {
            Section(l10n.t("普通话")) {
                Label(l10n.t("已内置 X-ASR"), systemImage: "checkmark.circle")
            }
            Section {
                if models.englishInstalled {
                    Label(l10n.t("已安装 Vosk 英语模型"), systemImage: "checkmark.circle")
                    Button(l10n.t("移除英语模型"), role: .destructive) { confirmingRemoval = true }
                } else if models.busy {
                    ProgressView()
                    Button(l10n.t("取消安装")) { models.cancel() }
                } else {
                    Picker(l10n.t("下载来源"), selection: Binding(
                        get: { models.downloadSource },
                        set: { models.downloadSource = $0 }
                    )) {
                        ForEach(VoiceDownloadSource.allCases) { source in
                            Text(l10n.t(source.title)).tag(source)
                        }
                    }
                    if models.downloadSource == .customMirror {
                        TextField(
                            l10n.t("镜像下载链接（HTTPS）"),
                            text: Binding(
                                get: { models.customMirrorURLString },
                                set: { models.customMirrorURLString = $0 }
                            )
                        )
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    }
                    Button(l10n.t("下载英语模型 · 41 MB")) { models.install() }
                    Button(l10n.t("导入英语模型 ZIP")) { importing = true }
                }
                if let message = models.message { Text(message).foregroundStyle(.secondary) }
            } header: {
                Text(l10n.t("英语"))
            } footer: {
                Text(l10n.t("默认校验官方 SHA-256（vosk-model-small-en-us-0.15）；大陆网络可切换镜像源或手动导入 ZIP。"))
            }
        }
        .navigationTitle(l10n.t("语音模型"))
        .fileImporter(isPresented: $importing, allowedContentTypes: [.zip]) { result in
            switch result {
            case .success(let url): models.install(from: url)
            case .failure(let error): models.message = error.localizedDescription
            }
        }
        .confirmationDialog(l10n.t("移除英语语音模型？"), isPresented: $confirmingRemoval, titleVisibility: .visible) {
            Button(l10n.t("移除"), role: .destructive) { models.removeEnglish() }
        }
    }
}
