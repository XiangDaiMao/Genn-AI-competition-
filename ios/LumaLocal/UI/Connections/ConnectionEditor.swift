import SwiftUI
import Foundation

/// 云端连接编辑页。
///
/// 从原 `LumaLocalApp.swift` 的 `private struct ConnectionEditor` 搬出（private → internal），
/// 逐字保留原表单全部字段、`保存` / `取消` / `编辑云端连接` navigationTitle、
/// 保存前的 `clean(_:)` 与 `.disabled(...)` 校验、`.modifier(StoreError(store:))`；
/// 叠加 3 个采样参数控件与 `ConnectionTestView` 连接测试。
struct ConnectionEditor: View {
    let store: ChatStore
    @State var connection: Connection
    @State var key: String
    @State private var showsAPIKey = false
    @Environment(\.dismiss) var dismiss

    @State var temperature: Double
    @State var maxTokens: Int
    @State var topP: Double
    @State var testResult: ConnectionTestResult?
    @State var isTesting: Bool
    @State private var testTask: Task<Void, Never>?

    init(store: ChatStore, connection: Connection, key: String) {
        self.store = store
        _connection = State(initialValue: connection)
        _key = State(initialValue: key)
        let parameters = Self.initialParameters(for: connection)
        _temperature = State(initialValue: parameters.temperature)
        _maxTokens = State(initialValue: parameters.maxTokens)
        _topP = State(initialValue: parameters.topP)
        _testResult = State(initialValue: nil)
        _isTesting = State(initialValue: false)
    }

    /// 表单采样参数初值（E4，对齐 Android `ModelSettings` 默认 0.8 / 0.95 / 1024）。
    ///
    /// 只有「新建连接且三项均未保存（nil）」时用 Android 默认值；保存时既有
    /// `connection.apply(parameters)` 会把它们显式写回，因此新连接会按 Android 默认下发。
    /// 已保存过参数的连接（以及旧数据）保持自身值：nil 字段回退 `GenerationParameters.default`，
    /// 不改动 `CloudChat` 的「nil 不下发」兼容逻辑。
    static func initialParameters(for connection: Connection) -> GenerationParameters {
        if connection.temperature == nil && connection.maxTokens == nil && connection.topP == nil {
            return .androidDefault
        }
        return connection.generationParameters
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField("连接名称", text: $connection.name)
                Picker("服务商", selection: Binding(
                    get: { connection.preset ?? .custom },
                    set: { applyPreset($0) }
                )) {
                    ForEach(CloudProviderPreset.allCases) { preset in
                        Text(preset.defaults.name).tag(preset)
                    }
                }
                if connection.preset == nil || connection.preset == .custom {
                    Picker("接口", selection: $connection.kind) {
                        ForEach(Connection.ProtocolKind.allCases) { kind in
                            Text(kind.title).tag(kind)
                        }
                    }
                }
                TextField("HTTPS 服务根地址（例如 /v1）", text: $connection.baseURL)
                    #if os(iOS)
                    .keyboardType(.URL)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()
                TextField("模型名", text: $connection.model)
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()
                Section("API 密钥") {
                    HStack {
                        Group {
                            if showsAPIKey {
                                TextField("输入 API 密钥", text: $key)
                            } else {
                                SecureField("输入 API 密钥", text: $key)
                            }
                        }
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .privacySensitive()
                        .accessibilityIdentifier("connection-api-key")

                        Button {
                            showsAPIKey.toggle()
                        } label: {
                            Image(systemName: showsAPIKey ? "eye.slash" : "eye")
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel(showsAPIKey ? "隐藏 API 密钥" : "显示 API 密钥")
                        .accessibilityIdentifier("connection-api-key-visibility")
                    }
                    Text("密钥保存在本机 iOS 钥匙串中，不会写入聊天配置文件。仅在向所选 API 服务发送请求时使用。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    if !key.isEmpty {
                        Button(connection.requiresKey ? "更换 API 密钥" : "清除当前密钥",
                               role: connection.requiresKey ? nil : .destructive) {
                            if connection.requiresKey {
                                showsAPIKey = true
                            } else {
                                key = ""
                                showsAPIKey = false
                            }
                        }
                        .accessibilityIdentifier("connection-api-key-clear")
                    }
                }
                if let preset = connection.preset, !preset.defaults.models.isEmpty {
                    Menu("常用模型") {
                        ForEach(preset.defaults.models, id: \.self) { model in
                            Button(model) { connection.model = model }
                        }
                    }
                    if let hint = preset.hint { Text(hint).font(.caption).foregroundStyle(.secondary) }
                }

                Section("采样参数") {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("温度 temperature")
                            Spacer()
                            Text(String(format: "%.2f", temperature))
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $temperature, in: 0...2, step: 0.05)
                            .accessibilityIdentifier("param-temperature")
                            .accessibilityValue(Text(String(format: "%.2f", temperature)))
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("最大 Token")
                            Spacer()
                            Text("\(maxTokens)")
                                .foregroundStyle(.secondary)
                        }
                        Stepper("最大 Token", value: $maxTokens, in: 256...8192, step: 256)
                            .labelsHidden()
                            .accessibilityIdentifier("param-max-tokens")
                            .accessibilityValue(Text("\(maxTokens)"))
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("Top P")
                            Spacer()
                            Text(String(format: "%.2f", topP))
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $topP, in: 0...1, step: 0.05)
                            .accessibilityIdentifier("param-top-p")
                            .accessibilityValue(Text(String(format: "%.2f", topP)))
                    }
                }

                Section("连接测试") {
                    ConnectionTestView(result: testResult, isTesting: isTesting) {
                        runTest()
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle("编辑云端连接")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        connection.name = clean(connection.name)
                        connection.baseURL = clean(connection.baseURL)
                        connection.model = clean(connection.model)
                        let parameters = GenerationParameters(
                            temperature: temperature,
                            maxTokens: maxTokens,
                            topP: topP
                        )
                        connection.apply(parameters)
                        if store.saveConnection(connection, key: clean(key)) {
                            _ = store.saveParameters(parameters, for: connection.id)
                            dismiss()
                        }
                    }
                    .disabled(connection.endpoint == nil || clean(connection.name).isEmpty ||
                              clean(connection.model).isEmpty ||
                              (connection.requiresKey && clean(key).isEmpty))
                }
            }
            .modifier(StoreError(store: store))
            .onDisappear {
                testTask?.cancel()
                testTask = nil
            }
        }
    }

    private func clean(_ value: String) -> String {
        value.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func applyPreset(_ preset: CloudProviderPreset) {
        guard preset != (connection.preset ?? .custom) else { return }
        connection.preset = preset
        key = ""
        testResult = nil
        guard preset != .custom else { return }
        let defaults = preset.defaults
        if connection.name.isEmpty { connection.name = defaults.name }
        connection.kind = preset == .anthropic ? .anthropic : .chatCompletions
        connection.baseURL = defaults.baseURL
        connection.model = defaults.models.first ?? ""
    }

    /// 用当前表单内容（尚未保存也可测）调用 E3 的 `ConnectionTester`。
    /// 先复制值类型快照，避免 `Task` 捕获可变的 `@State` 造成 Swift 6 隔离问题。
    private func runTest() {
        testTask?.cancel()
        isTesting = true
        testResult = nil
        let snapshot = connection
        let snapshotKey = key
        testTask = Task {
            let result = await ConnectionTester().test(snapshot, key: snapshotKey)
            guard !Task.isCancelled else { return }
            isTesting = false
            testResult = result
            testTask = nil
        }
    }
}
