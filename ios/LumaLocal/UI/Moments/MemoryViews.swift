import SwiftUI
import Foundation
import UniformTypeIdentifiers

/// 「我的 → 记忆」的独立入口。沿用 MemorySections 的原有分组、
/// 条目顺序、筛选、导入导出与编辑交互，避免搬迁时出现两套数据状态。
struct MemoryScreen: View {
    let store: ChatStore
    let identity: Identity

    @Environment(AppLanguageStore.self) private var l10n
    @State private var editingPersona: Persona?

    var body: some View {
        List {
            MemorySections(store: store, identity: identity, editingPersona: $editingPersona)
        }
        .listStyle(.insetGrouped)
        .safeAreaPadding(.bottom, 100)
        .lumaListBackdrop()
        .navigationTitle(l10n.t("记忆"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $editingPersona) { persona in
            PersonaEditor(store: store, persona: persona)
        }
        .accessibilityIdentifier("profile-memory-screen")
    }
}

/// 「我的 → 记忆」页面所用的内容分段。
///
/// 复用 MomentsScreen 已有的原生 `List`（不嵌套 List、不改 TabView 与工具栏），
/// 用系统 segmented `Picker` 做作用域筛选、原生 `Form` 做编辑、swipeActions 做删除。
/// 旧的 `Persona.memory` 仍在页面下方保留展示与角色编辑入口，不会被新条目覆盖。
struct MemorySections: View {
    let store: ChatStore
    let identity: Identity
    @Binding var editingPersona: Persona?
    @Environment(AppLanguageStore.self) private var l10n

    @State private var filter = MemoryFilter()
    @State private var editing: MemoryEntry?
    @State private var showingEditor = false
    @State private var draft = MemoryEntry(identityID: Identity.defaultID, text: "")
    @State private var errorMessage: String?
    @State private var exportDocument: ProfileJSONDocument?
    @State private var exporting = false

    private var visible: [MemoryEntry] {
        filter.apply(store.memories, identityID: identity.id)
    }

    private var legacyRoles: [Persona] {
        store.visiblePersonas.filter {
            !$0.memory.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }

    var body: some View {
        Group {
            Section {
                Toggle(l10n.t("自动总结聊天"), isOn: summarySetting(\.enabled))
                    .accessibilityIdentifier("memory-auto-summary")
                if store.memorySummarySettings.enabled {
                    Picker(l10n.t("最短消息长度"), selection: summarySetting(\.threshold)) {
                        ForEach(MemorySummarySettings.Threshold.allCases, id: \.self) { threshold in
                            Text(l10n.format("%@ 字", String(threshold.rawValue))).tag(threshold)
                        }
                    }
                    .accessibilityIdentifier("memory-summary-threshold")
                    Toggle(l10n.t("允许云端额外总结"), isOn: summarySetting(\.allowCloud))
                        .accessibilityIdentifier("memory-summary-allow-cloud")
                }
            } footer: {
                Text(l10n.t("主回复成功后，长消息可保存为角色记忆。允许云端总结时，会向当前服务商额外发送这条消息及相关世界观设定，可能产生费用。"))
            }
            .listRowBackground(LumaListSurface())

            Section {
                Label(l10n.format("当前身份：%@", identity.name), systemImage: "person.crop.circle")
                    .font(.subheadline.weight(.semibold))
                Picker(l10n.t("筛选记忆"), selection: $filter.kind) {
                    ForEach(MemoryFilter.Kind.allCases) { kind in
                        Text(l10n.t(kind.title)).tag(kind)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("memory-scope-picker")
                if filter.kind == .persona {
                    Picker(l10n.t("角色"), selection: Binding(
                        get: { filter.personaID }, set: { filter.personaID = $0 }
                    )) {
                        Text(l10n.t("全部角色")).tag(nil as UUID?)
                        ForEach(store.visiblePersonas) { role in
                            Text(role.name).tag(UUID?.some(role.id))
                        }
                    }
                }
                if filter.kind == .world {
                    Picker(l10n.t("世界观"), selection: Binding(
                        get: { filter.worldID }, set: { filter.worldID = $0 }
                    )) {
                        Text(l10n.t("全部世界观")).tag(nil as UUID?)
                        ForEach(store.worlds) { world in
                            Text(world.title).tag(UUID?.some(world.id))
                        }
                        if let staleID = filter.worldID,
                           !store.worlds.contains(where: { $0.id == staleID }) {
                            Text("已删除世界观（历史筛选）").tag(UUID?.some(staleID))
                        }
                    }
                    if let selected = filter.worldID,
                       !store.worlds.contains(where: { $0.id == selected }) {
                        Button("清除失效的世界观筛选") { filter.worldID = nil }
                    }
                }
                Button(l10n.t("新建记忆"), systemImage: "plus") { beginCreate() }
                    .accessibilityIdentifier("memory-create")
                ProfileTransferMenu(
                    filename: "genn-world-memory",
                    importData: { try store.importWorldMemoryBundle($0, identityID: identity.id) },
                    exportData: { try store.exportWorldMemoryBundle(identityID: identity.id) },
                    allowsPortableQR: true,
                    validatePortableQR: { _ = try WorldMemoryTransfer.read($0) }
                )
                .accessibilityIdentifier("memory-import-export")
                if store.membershipLevel.allowsMemoryExport {
                    Button(l10n.t("导出世界观与记忆"), systemImage: "square.and.arrow.up") {
                        do {
                            exportDocument = ProfileJSONDocument(data: try store.exportMemory(identityID: identity.id))
                            exporting = true
                        } catch { errorMessage = l10n.t(error.localizedDescription) }
                    }
                    .accessibilityIdentifier("memory-export")
                }
            } header: {
                Text(l10n.t("独立记忆"))
            } footer: {
                Text(l10n.t("记忆按当前身份隔离，只在匹配的角色与世界观下进入提示词。"))
            }
            .listRowBackground(LumaListSurface())

            Section {
                if visible.isEmpty {
                    ContentUnavailableView(l10n.t("还没有记忆"), systemImage: "text.book.closed",
                                           description: Text(l10n.t("点「新建记忆」添加，可绑定到角色或世界观。")))
                        .listRowBackground(Color.clear)
                }
                ForEach(visible) { entry in
                    Button { beginEdit(entry) } label: {
                        VStack(alignment: .leading, spacing: 5) {
                            if let title = entry.title {
                                Text(title).font(.headline)
                            }
                            Text(entry.text).font(.body).lineLimit(3)
                            if hasArchivedWorldScope(entry) {
                                Label("历史世界观记忆（当前不注入其他世界观）",
                                      systemImage: "exclamationmark.triangle")
                                    .font(.caption2).foregroundStyle(.orange)
                            }
                            HStack(spacing: 8) {
                                if entry.source == .autoSummary {
                                    Text(l10n.t("自动总结")).font(.caption2)
                                }
                                Text(l10n.t(entry.scopeSummary)).font(.caption2)
                                if let personaID = entry.personaID { Text(personaName(personaID)).font(.caption2) }
                                if let worldID = entry.worldID { Text(worldName(worldID)).font(.caption2) }
                                Spacer(minLength: 0)
                                Text(entry.updatedAt.formatted(date: .abbreviated, time: .shortened))
                                    .font(.caption2)
                            }
                            .foregroundStyle(.secondary)
                        }
                        .foregroundStyle(.primary)
                    }
                    .swipeActions(edge: .trailing) {
                        if store.canEditMemory(entry) {
                            Button(role: .destructive) {
                                _ = store.removeMemory(entry.id, identityID: identity.id)
                            } label: {
                                Label(l10n.t("删除"), systemImage: "trash")
                            }
                        }
                    }
                }
            } header: {
                Text("\(l10n.t("记忆条目")) · \(visible.count)")
            }
            .listRowBackground(LumaListSurface())

            if !legacyRoles.isEmpty {
                Section {
                    ForEach(legacyRoles) { persona in
                        Button { editingPersona = persona } label: {
                            VStack(alignment: .leading, spacing: 5) {
                                Text(persona.name).font(.headline)
                                Text(persona.memory).font(.subheadline).foregroundStyle(.secondary)
                            }
                            .foregroundStyle(.primary)
                        }
                    }
                } header: {
                    Text(l10n.t("角色记忆（旧档保留）"))
                } footer: {
                    Text(l10n.t("这是角色设置里的原有记忆，仍会随提示词注入；新记忆独立保存。"))
                }
                .listRowBackground(LumaListSurface())
            }
        }
        .sheet(isPresented: $showingEditor) {
            MemoryEditor(store: store, identity: identity, draft: draft,
                         isEditing: editing != nil,
                         isReadOnly: editing.map { !store.canEditMemory($0) } ?? false) { saved in
                if store.saveMemory(saved, identityID: identity.id, editing: editing != nil) {
                    errorMessage = nil
                    return true
                }
                errorMessage = store.error
                return false
            }
        }
        .fileExporter(isPresented: $exporting, document: exportDocument, contentType: .json,
                      defaultFilename: "luma-memory") { result in
            if case .failure(let error) = result { errorMessage = error.localizedDescription }
            exportDocument = nil
        }
        .alert(l10n.t("记忆"), isPresented: Binding(
            get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } }
        )) {
            Button(l10n.t("好"), role: .cancel) { errorMessage = nil }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private func summarySetting<Value>(_ keyPath: WritableKeyPath<MemorySummarySettings, Value>) -> Binding<Value> {
        Binding {
            store.memorySummarySettings[keyPath: keyPath]
        } set: { value in
            var settings = store.memorySummarySettings
            settings[keyPath: keyPath] = value
            if !store.setMemorySummarySettings(settings, identityID: identity.id) {
                errorMessage = store.error
            }
        }
    }

    private func beginCreate() {
        editing = nil
        draft = MemoryEntry(identityID: identity.id, text: "")
        showingEditor = true
    }

    private func beginEdit(_ entry: MemoryEntry) {
        editing = entry
        draft = entry
        showingEditor = true
    }

    private func personaName(_ id: UUID) -> String {
        store.visiblePersonas.first { $0.id == id }?.name ?? l10n.t("已删除角色")
    }

    private func worldName(_ id: UUID) -> String {
        store.worlds.first { $0.id == id }?.title ?? l10n.t("已删除世界观")
    }

    private func hasArchivedWorldScope(_ entry: MemoryEntry) -> Bool {
        guard let worldID = entry.worldID else { return false }
        guard let world = store.worlds.first(where: { $0.id == worldID }) else { return true }
        if let personaID = entry.personaID {
            return !world.personaIDs.contains(personaID)
        }
        return false
    }
}

/// 原生 `Form` 编辑一条记忆：内容、角色绑定、世界观绑定与归属校验提示。
struct MemoryEditor: View {
    let store: ChatStore
    let identity: Identity
    @State var draft: MemoryEntry
    let isEditing: Bool
    let isReadOnly: Bool
    /// 返回 false 时保留表单，由调用方显示错误。
    let onSave: (MemoryEntry) -> Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var message: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if draft.source == .autoSummary {
                        TextField(l10n.t("标题"), text: Binding(
                            get: { draft.title ?? "" },
                            set: { draft.title = $0 }
                        ))
                    }
                    TextField(l10n.t("要记住的内容"), text: $draft.text, axis: .vertical)
                        .lineLimit(4...10)
                        .accessibilityIdentifier("memory-text")
                } header: {
                    Text(l10n.t("内容"))
                } footer: {
                    Text(l10n.t("最多 2000 字。留空无法保存。"))
                }

                Section {
                    Picker(l10n.t("绑定角色"), selection: Binding(
                        get: { draft.personaID }, set: { draft.personaID = $0 }
                    )) {
                        Text(l10n.t("所有角色")).tag(nil as UUID?)
                        ForEach(store.visiblePersonas) { role in
                            Text(role.name).tag(UUID?.some(role.id))
                        }
                    }
                    .accessibilityIdentifier("memory-persona-picker")
                    Picker(l10n.t("绑定世界观"), selection: Binding(
                        get: { draft.worldID }, set: { draft.worldID = $0 }
                    )) {
                        Text(l10n.t("不限世界观")).tag(nil as UUID?)
                        ForEach(store.worlds) { world in
                            Text(world.title).tag(UUID?.some(world.id))
                        }
                        if let stale = draft.worldID,
                           !store.worlds.contains(where: { $0.id == stale }) {
                            Text("已删除世界观（历史绑定）").tag(UUID?.some(stale))
                        }
                    }
                    .accessibilityIdentifier("memory-world-picker")
                    if let bound = draft.worldID {
                        if let world = store.worlds.first(where: { $0.id == bound }) {
                            if let roleID = draft.personaID, !world.personaIDs.contains(roleID) {
                                Text("此角色已离开原世界观，记忆仍保留原归属。若要继续使用，请重新选择世界观。")
                                    .font(.caption).foregroundStyle(.orange)
                            }
                        } else {
                            Text("原世界观已删除；记忆未自动变为通用记忆。请选择新的归属后再保存。")
                                .font(.caption).foregroundStyle(.orange)
                        }
                    }
                } header: {
                    Text(l10n.t("作用域"))
                } footer: {
                    Text(l10n.t("同时绑定角色与世界观时，角色必须属于该世界观。"))
                }

                if let message {
                    Section { Text(message).foregroundStyle(.red) }
                }
            }
            .disabled(isReadOnly)
            .navigationTitle(l10n.t(isReadOnly ? "记忆" : (isEditing ? "编辑记忆" : "新建记忆")))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t(isReadOnly ? "完成" : "取消")) { dismiss() }
                }
                if !isReadOnly { ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        guard draft.identityID == identity.id else {
                            message = MemoryPolicy.Validation.foreignIdentity.message
                            return
                        }
                        let result = MemoryPolicy.validate(
                            draft, identityID: identity.id,
                            personaIDs: Set(store.visiblePersonas.map(\.id)), worlds: store.worlds
                        )
                        guard result == .valid else {
                            message = result.message
                            return
                        }
                        if onSave(draft) { dismiss() } else { message = store.error }
                    }
                    .disabled(draft.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                } }
            }
        }
    }
}
