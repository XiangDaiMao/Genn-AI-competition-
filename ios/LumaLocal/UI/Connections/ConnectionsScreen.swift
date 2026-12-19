import SwiftUI

/// 云端连接列表页。
///
/// 从原 `LumaLocalApp.swift` 的 `private struct ConnectionsScreen` 搬出（private → internal），
/// 逐字保留「云端」navigationTitle、「添加连接」按钮、`sheet(item: $editor)` 结构与
/// `编辑\(connection.name)` accessibilityLabel；列表改用 `store.visibleConnections`，
/// 叠加滑动删除与逐行连接测试。
struct ConnectionsScreen: View {
    struct Draft: Identifiable {
        var connection: Connection
        var key: String
        var id: Connection.ID { connection.id }
    }

    let store: ChatStore
    @Environment(AppLanguageStore.self) private var l10n
    @State var editor: Draft?
    @State var testResults: [Connection.ID: ConnectionTestResult]
    @State var testingID: Connection.ID?

    init(store: ChatStore) {
        self.store = store
        _editor = State(initialValue: nil)
        _testResults = State(initialValue: [:])
        _testingID = State(initialValue: nil)
    }

    var body: some View {
        List {
            // 竞赛版隐藏会员中心入口（Edition.membershipEnabled），会员逻辑与数据保留。
            if Edition.membershipEnabled {
                NavigationLink {
                    MembershipScreen(store: store)
                } label: {
                    Label("\(l10n.t("会员中心")) · \(l10n.t(store.membershipLevel.title))", systemImage: "person.crop.circle.badge.checkmark")
                }
            }
            Section(l10n.t("用于聊天的连接")) {
                if store.visibleConnections.isEmpty {
                    Text(l10n.t("添加服务地址和模型后，就可以进行云端聊天。"))
                        .foregroundStyle(.secondary)
                }
                ForEach(store.visibleConnections) { connection in
                    let usable = store.connectionIsUsable(connection.id)
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Button {
                                store.selectConnection(connection.id)
                            } label: {
                                Label(connection.name,
                                      systemImage: store.activeConnection?.id == connection.id
                                      ? "checkmark.circle.fill" : "circle")
                            }
                            .buttonStyle(.borderless)
                            .disabled(!usable)
                            Spacer()
                            Button {
                                if let key = store.key(for: connection) {
                                    editor = Draft(connection: connection, key: key)
                                }
                            } label: {
                                Image(systemName: "pencil")
                            }
                            .accessibilityLabel("编辑\(connection.name)")
                            .buttonStyle(.borderless)
                            .disabled(!usable)
                        }
                        HStack(spacing: 12) {
                            Button {
                                test(connection.id)
                            } label: {
                                Label(l10n.t("测试连接"), systemImage: "network")
                            }
                            .accessibilityIdentifier("test-connection")
                            .buttonStyle(.borderless)
                            .disabled(!usable || testingID == connection.id)
                            if testingID == connection.id {
                                ProgressView()
                            }
                        }
                        Text(usable ? (testResults[connection.id]?.message ?? l10n.t("尚未测试连接")) : l10n.t("当前等级已锁定"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .accessibilityIdentifier("connection-test-result-summary")
                            .accessibilityValue(Text(testResults[connection.id]?.message ?? ""))
                    }
                    .padding(.vertical, 2)
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        Button(l10n.t("删除"), role: .destructive) {
                            _ = store.deleteConnection(connection.id)
                        }
                        .accessibilityIdentifier("delete-connection")
                    }
                }
            }
        }
        .navigationTitle(l10n.t("云端"))
        .toolbar {
            Button { editor = Draft(connection: Connection(), key: "") } label: {
                Label(l10n.t("添加连接"), systemImage: "plus")
            }
            .disabled(!store.canAddConnection)
        }
        .sheet(item: $editor) { draft in
            ConnectionEditor(store: store, connection: draft.connection, key: draft.key)
        }
    }

    /// 使用 `ChatStore.testConnection(_:)` 测试已保存的连接，并把结果写回本行。
    /// `Task` 继承当前视图的 MainActor 隔离，`await` 之后仍在主线程更新 `@State`。
    private func test(_ id: Connection.ID) {
        testingID = id
        Task {
            let result = await store.testConnection(id)
            testingID = nil
            testResults[id] = result
        }
    }
}

struct MembershipScreen: View {
    let store: ChatStore
    @Environment(AppLanguageStore.self) private var l10n
    @State private var code = ""
    @State private var result: String?

    var body: some View {
        Form {
            Section(l10n.t("当前等级")) {
                Text(l10n.t(store.membershipLevel.title)).font(.headline)
                LabeledContent(l10n.t("API 配置数量"), value: store.membershipLevel == .pro ? l10n.t("不限数量") : l10n.t("最多一个"))
                LabeledContent(l10n.t("自动生成朋友圈"), value: store.membershipLevel.allowsAutoMoments ? l10n.t("可用") : l10n.t("会员及以上"))
                LabeledContent(l10n.t("自定义动态提示词"), value: store.membershipLevel.allowsCustomMomentPrompt ? l10n.t("可用") : l10n.t("PRO"))
            }
            Section(l10n.t("兑换码")) {
                TextField(l10n.t("输入兑换码"), text: $code)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                Button(l10n.t("兑换")) { redeem() }
                    .disabled(code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                if let result { Text(result).foregroundStyle(.secondary) }
            }
            Section(l10n.t("朋友圈")) {
                Toggle(l10n.t("自动生成角色动态"), isOn: Binding(
                    get: { store.autoMoments && store.membershipLevel.allowsAutoMoments },
                    set: { store.setAutoMoments($0) }
                ))
                .disabled(!store.membershipLevel.allowsAutoMoments)
            }
            Section(l10n.t("本地测试等级")) {
                Picker(l10n.t("模拟等级"), selection: Binding(
                    get: { store.membershipLevel },
                    set: { store.setMembershipLevel($0) }
                )) {
                    ForEach(MembershipLevel.allCases) { level in Text(l10n.t(level.title)).tag(level) }
                }
                .pickerStyle(.segmented)
            }
        }
        .navigationTitle(l10n.t("会员中心"))
        .modifier(StoreError(store: store))
    }

    private func redeem() {
        switch store.redeem(code) {
        case .success(let level):
            result = "兑换成功 · \(level.title)"
            code = ""
        case .invalid: result = "兑换码无效。"
        case .alreadyUsed: result = "此兑换码已使用。"
        case .saveFailed: result = "无法保存兑换结果。"
        }
    }
}
