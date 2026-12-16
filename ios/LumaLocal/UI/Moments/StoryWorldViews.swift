import SwiftUI

/// 「朋友圈 → 世界观」分段列表内容，也供独立的 `StoryWorldsScreen` 复用。
struct StoryWorldSections: View {
    let store: ChatStore
    let identityID: Identity.ID
    @Binding var editing: StoryWorld?
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        Group {
            Section {
                Button {
                    editing = StoryWorld()
                } label: {
                    Label(l10n.t("新建世界观"), systemImage: "plus.circle")
                }
                .accessibilityIdentifier("world-create")
                ProfileTransferMenu(
                    filename: "genn-world-memory",
                    importData: { try store.importWorldMemoryBundle($0, identityID: identityID) },
                    exportData: { try store.exportWorldMemoryBundle(identityID: identityID) },
                    allowsPortableQR: true,
                    validatePortableQR: { _ = try WorldMemoryTransfer.read($0) }
                )
                .accessibilityIdentifier("world-import-export")
            } footer: {
                Text(l10n.t("在世界观中管理角色之间的单向/双向关系及群组，对话时会自动注入当前角色的相关设定。"))
            }
            .listRowBackground(LumaListSurface())

            if store.worlds.isEmpty {
                ContentUnavailableView(
                    l10n.t("还没有世界观"),
                    systemImage: "globe",
                    description: Text(l10n.t("创建设定并添加角色，角色聊天和动态会使用这份设定。"))
                )
                .listRowBackground(Color.clear)
            } else {
                Section(l10n.t("世界观列表")) {
                    ForEach(store.worlds) { world in
                        Button {
                            editing = world
                        } label: {
                            StoryWorldRow(world: world, personas: store.visiblePersonas)
                        }
                        .accessibilityIdentifier("world-row-\(world.id.uuidString)")
                    }
                }
                .listRowBackground(LumaListSurface())
            }
        }
    }
}

private struct StoryWorldRow: View {
    let world: StoryWorld
    let personas: [Persona]
    @Environment(AppLanguageStore.self) private var l10n

    var body: some View {
        let memberNames = personas.filter { world.personaIDs.contains($0.id) }.map(\.name)
        let relationCount = world.relationships?.count ?? 0
        let groupCount = world.groups?.count ?? 0
        VStack(alignment: .leading, spacing: 7) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(world.title)
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .lineLimit(2)
                Spacer(minLength: 0)
                Text("\(memberNames.count) 位角色")
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            if !world.summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Text(world.summary)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(4)
                    .multilineTextAlignment(.leading)
                    .accessibilityIdentifier("world-summary-preview")
            } else {
                Text("尚未填写世界设定")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
            if !memberNames.isEmpty {
                Text(memberNames.joined(separator: "、"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
            if relationCount > 0 || groupCount > 0 {
                Text(l10n.format("%d 条关系 · %d 个群组", relationCount, groupCount))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 5)
    }
}

struct StoryWorldsScreen: View {
    let store: ChatStore
    let identityID: Identity.ID
    @Environment(AppLanguageStore.self) private var l10n
    @State private var editing: StoryWorld?

    var body: some View {
        List {
            StoryWorldSections(store: store, identityID: identityID, editing: $editing)
        }
        .listStyle(.insetGrouped)
        .lumaListBackdrop()
        .navigationTitle(l10n.t("世界观"))
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                NavigationLink {
                    WorldQRImportScreen(store: store, identityID: identityID)
                } label: {
                    Label(l10n.t("二维码导入"), systemImage: "qrcode.viewfinder")
                }
                .accessibilityIdentifier("world-toolbar-qr")

                Button(l10n.t("新建世界观"), systemImage: "plus") { editing = StoryWorld() }
                    .accessibilityIdentifier("world-toolbar-create")
            }
        }
        .fullScreenCover(item: $editing) { world in
            StoryWorldEditor(
                store: store,
                identityID: identityID,
                draft: world,
                isEditing: store.worlds.contains { $0.id == world.id }
            )
        }
    }
}

struct StoryWorldEditor: View {
    let store: ChatStore
    let identityID: Identity.ID
    @State var draft: StoryWorld
    let isEditing: Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var confirmDelete = false
    @State private var editingRelationship: WorldRelationship?
    @State private var editingGroup: WorldGroup?

    private var worldMembers: [Persona] {
        store.visiblePersonas.filter { draft.personaIDs.contains($0.id) }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(l10n.t("世界观名称"), text: $draft.title)
                        .accessibilityIdentifier("world-title-field")
                    if draft.title.count > 50 {
                        Text("世界观名称不能超过 50 字。")
                            .font(.caption).foregroundStyle(.red)
                    }
                    Text(l10n.t("世界设定"))
                        .font(.subheadline.weight(.semibold))
                    TextEditor(text: $draft.summary)
                        .frame(minHeight: 200)
                        .accessibilityIdentifier("world-summary-field")
                    HStack {
                        Spacer()
                        Text("\(draft.summary.count) / 64000 字")
                            .font(.caption2)
                            .foregroundStyle(draft.summary.count > 64_000 ? Color.red : Color.secondary)
                    }
                } header: {
                    Text(l10n.t("设定"))
                } footer: {
                    Text("完整内容会保存在当前身份的世界观中，列表只显示预览，不会截断正文。")
                }

                Section {
                    ForEach(store.visiblePersonas) { role in
                        Toggle(role.name, isOn: Binding(
                            get: { draft.personaIDs.contains(role.id) },
                            set: { selected in
                                if selected {
                                    draft.personaIDs.insert(role.id)
                                } else {
                                    draft.personaIDs.remove(role.id)
                                    pruneDanglingReferences()
                                }
                            }
                        ))
                    }
                } header: {
                    Text(l10n.t("角色"))
                } footer: {
                    Text(l10n.t("角色加入此世界观后会从原来的世界观移出；移出角色会同步清理其在该世界观内的关系与群组席位。"))
                }

                relationshipSection
                groupSection

                if isEditing {
                    Section {
                        Button(l10n.t("删除世界观"), role: .destructive) { confirmDelete = true }
                            .accessibilityIdentifier("world-delete")
                    }
                }
            }
            .navigationTitle(isEditing ? l10n.t("编辑世界观") : l10n.t("新建世界观"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(l10n.t("取消")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        if store.saveWorld(draft, identityID: identityID, editing: isEditing) { dismiss() }
                    }
                    .disabled(draft.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || draft.title.count > 50 || draft.summary.count > 64_000)
                    .accessibilityIdentifier("world-save")
                }
            }
            .confirmationDialog(l10n.t("删除此世界观？"), isPresented: $confirmDelete, titleVisibility: .visible) {
                Button(l10n.t("删除"), role: .destructive) {
                    if store.removeWorld(draft.id, identityID: identityID) { dismiss() }
                }
            }
            .fullScreenCover(item: $editingRelationship) { rel in
                WorldRelationshipEditor(
                    world: draft,
                    members: worldMembers,
                    relationship: rel,
                    isNew: !(draft.relationships ?? []).contains { $0.id == rel.id }
                ) { saved in
                    var list = draft.relationships ?? []
                    if let idx = list.firstIndex(where: { $0.id == saved.id }) {
                        list[idx] = saved
                    } else {
                        list.append(saved)
                    }
                    draft.relationships = list
                }
            }
            .fullScreenCover(item: $editingGroup) { group in
                WorldGroupEditor(
                    world: draft,
                    members: worldMembers,
                    group: group,
                    isNew: !(draft.groups ?? []).contains { $0.id == group.id }
                ) { saved in
                    var list = draft.groups ?? []
                    if let idx = list.firstIndex(where: { $0.id == saved.id }) {
                        list[idx] = saved
                    } else {
                        list.append(saved)
                    }
                    draft.groups = list
                }
            }
            .modifier(StoreError(store: store))
        }
    }

    private var relationshipSection: some View {
        Section {
            if worldMembers.count < 2 {
                Text(l10n.t("请先在上方勾选至少 2 个角色，即可建立角色关系。"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(draft.relationships ?? []) { rel in
                    Button {
                        editingRelationship = rel
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            HStack(spacing: 6) {
                                Text(personaName(rel.sourcePersonaID))
                                Image(systemName: rel.isBidirectional ? "arrow.left.arrow.right" : "arrow.right")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                Text(personaName(rel.targetPersonaID))
                                Spacer()
                                Text(rel.displayLabel)
                                    .font(.caption)
                                    .foregroundStyle(Color.accentColor)
                            }
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)

                            HStack(spacing: 6) {
                                Text(rel.isBidirectional ? l10n.t("双向关系") : l10n.t("单向关系"))
                                if rel.kind == .superiorSubordinate {
                                    Text("· \(personaName(rel.sourcePersonaID))\(l10n.t("为上级"))")
                                }
                                if let note = rel.note, !note.isEmpty {
                                    Text("· \(note)").lineLimit(1)
                                }
                            }
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button(l10n.t("删除"), role: .destructive) {
                            draft.relationships?.removeAll { $0.id == rel.id }
                            if draft.relationships?.isEmpty == true { draft.relationships = nil }
                        }
                    }
                }
                Button {
                    let first = worldMembers[0].id
                    let second = worldMembers[1].id
                    editingRelationship = WorldRelationship(
                        sourcePersonaID: first,
                        targetPersonaID: second,
                        kind: .friend,
                        isBidirectional: true
                    )
                } label: {
                    Label(l10n.t("添加角色关系"), systemImage: "person.2.badge.plus")
                }
                .accessibilityIdentifier("world-add-relationship")
            }
        } header: {
            Text(l10n.t("角色关系图谱"))
        } footer: {
            Text(l10n.t("关系会按单向/双向语义自动注入对应角色的系统提示词，并在当前身份下隔离。"))
        }
    }

    private var groupSection: some View {
        Section {
            if worldMembers.isEmpty {
                Text(l10n.t("请先在上方勾选至少 1 个角色，即可创建群组。"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(draft.groups ?? []) { group in
                    Button {
                        editingGroup = group
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(group.name)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                Spacer()
                                Text(l10n.format("%d 人", group.members.count))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            let names = group.members.map { member in
                                let name = personaName(member.personaID)
                                if let role = member.roleInGroup, !role.isEmpty {
                                    return "\(name)(\(role))"
                                }
                                return name
                            }
                            if !names.isEmpty {
                                Text(names.joined(separator: "、"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            if !group.summary.isEmpty {
                                Text(group.summary)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                        }
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button(l10n.t("删除"), role: .destructive) {
                            draft.groups?.removeAll { $0.id == group.id }
                            if draft.groups?.isEmpty == true { draft.groups = nil }
                        }
                    }
                }
                Button {
                    editingGroup = WorldGroup()
                } label: {
                    Label(l10n.t("新建群组"), systemImage: "person.3")
                }
                .accessibilityIdentifier("world-add-group")
            }
        } header: {
            Text(l10n.t("世界观群组"))
        } footer: {
            Text(l10n.t("定义同属阵营、小队或组织及其成员关系，相关角色的对话会自动感知群组设定。"))
        }
    }

    private func pruneDanglingReferences() {
        draft.relationships?.removeAll {
            !draft.personaIDs.contains($0.sourcePersonaID) || !draft.personaIDs.contains($0.targetPersonaID)
        }
        if draft.relationships?.isEmpty == true { draft.relationships = nil }
        if var groups = draft.groups {
            for idx in groups.indices {
                groups[idx].members.removeAll { !draft.personaIDs.contains($0.personaID) }
            }
            draft.groups = groups.isEmpty ? nil : groups
        }
    }

    private func personaName(_ id: Persona.ID) -> String {
        store.visiblePersonas.first { $0.id == id }?.name ?? l10n.t("已删除角色")
    }
}

private struct WorldRelationshipEditor: View {
    let world: StoryWorld
    let members: [Persona]
    @State var relationship: WorldRelationship
    let isNew: Bool
    let onSave: (WorldRelationship) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    private var sourceName: String {
        members.first { $0.id == relationship.sourcePersonaID }?.name ?? ""
    }

    private var targetName: String {
        members.first { $0.id == relationship.targetPersonaID }?.name ?? ""
    }

    private var validationError: StoryWorldPolicy.ValidationError? {
        StoryWorldPolicy.validateRelationship(relationship, in: world)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(l10n.t("关系双方")) {
                    Picker(l10n.t("发起方角色"), selection: $relationship.sourcePersonaID) {
                        ForEach(members) { member in
                            Text(member.name).tag(member.id)
                        }
                    }
                    Picker(l10n.t("目标角色"), selection: $relationship.targetPersonaID) {
                        ForEach(members) { member in
                            Text(member.name).tag(member.id)
                        }
                    }
                }

                Section {
                    Picker(l10n.t("关系类型"), selection: $relationship.kind) {
                        ForEach(WorldRelationshipKind.allCases) { kind in
                            Text(l10n.t(kind.title)).tag(kind)
                        }
                    }
                    if relationship.kind == .custom {
                        TextField(l10n.t("自定义关系名称（如师徒、前同事）"), text: Binding(
                            get: { relationship.customLabel ?? "" },
                            set: { relationship.customLabel = $0 }
                        ))
                        .accessibilityIdentifier("world-relation-custom-label")
                    }
                    Toggle(l10n.t("双向关系"), isOn: $relationship.isBidirectional)
                        .accessibilityIdentifier("world-relation-bidirectional")
                } header: {
                    Text(l10n.t("关系语义"))
                } footer: {
                    if relationship.kind == .superiorSubordinate {
                        Text(relationship.isBidirectional
                             ? "「\(sourceName)」是「\(targetName)」的上级，「\(targetName)」是「\(sourceName)」的下属。"
                             : "仅「\(sourceName)」视角下将「\(targetName)」视为下属（单向）。")
                    } else {
                        Text(relationship.isBidirectional
                             ? "双方角色在对话中都会感知这段关系。"
                             : "仅「\(sourceName)」视角下感知对「\(targetName)」的关系，「\(targetName)」默认不知情。")
                    }
                }

                Section(l10n.t("补充备注")) {
                    TextField(l10n.t("例如：曾在北境共事三年，互相托付过性命（可选）"), text: Binding(
                        get: { relationship.note ?? "" },
                        set: { relationship.note = $0 }
                    ), axis: .vertical)
                    .lineLimit(2...5)
                    .accessibilityIdentifier("world-relation-note")
                }

                if let error = validationError {
                    Section {
                        Text(error.localizedDescription)
                            .foregroundStyle(.red)
                            .accessibilityIdentifier("world-relation-error")
                    }
                }
            }
            .navigationTitle(isNew ? l10n.t("添加角色关系") : l10n.t("编辑角色关系"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        onSave(StoryWorldPolicy.sanitizedRelationship(relationship))
                        dismiss()
                    }
                    .disabled(validationError != nil)
                    .accessibilityIdentifier("world-relation-save")
                }
            }
        }
    }
}

private struct WorldGroupEditor: View {
    let world: StoryWorld
    let members: [Persona]
    @State var group: WorldGroup
    let isNew: Bool
    let onSave: (WorldGroup) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n

    private var validationError: StoryWorldPolicy.ValidationError? {
        StoryWorldPolicy.validateGroup(group, in: world)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(l10n.t("群组信息")) {
                    TextField(l10n.t("群组名称（如第七行动小队）"), text: $group.name)
                        .accessibilityIdentifier("world-group-name")
                    TextField(l10n.t("群组背景与目标（可选）"), text: $group.summary, axis: .vertical)
                        .lineLimit(2...5)
                    TextField(l10n.t("群内成员关系说明（可选）"), text: Binding(
                        get: { group.internalDynamics ?? "" },
                        set: { group.internalDynamics = $0 }
                    ), axis: .vertical)
                    .lineLimit(2...5)
                }

                Section(l10n.t("群组成员")) {
                    ForEach(members) { member in
                        let idx = group.members.firstIndex(where: { $0.personaID == member.id })
                        VStack(alignment: .leading, spacing: 6) {
                            Toggle(member.name, isOn: Binding(
                                get: { idx != nil },
                                set: { included in
                                    if included {
                                        if idx == nil {
                                            group.members.append(WorldGroupMember(personaID: member.id))
                                        }
                                    } else {
                                        group.members.removeAll { $0.personaID == member.id }
                                    }
                                }
                            ))
                            if idx != nil {
                                TextField(l10n.t("群内定位/分工（可选，如队长）"), text: Binding(
                                    get: {
                                        group.members.first(where: { $0.personaID == member.id })?.roleInGroup ?? ""
                                    },
                                    set: { newValue in
                                        guard let current = group.members.firstIndex(where: {
                                            $0.personaID == member.id
                                        }) else { return }
                                        group.members[current].roleInGroup = newValue
                                    }
                                ))
                                .font(.caption)
                                .textFieldStyle(.roundedBorder)
                            }
                        }
                        .padding(.vertical, 2)
                    }
                }

                if let error = validationError {
                    Section {
                        Text(error.localizedDescription)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(isNew ? l10n.t("新建群组") : l10n.t("编辑群组"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        onSave(StoryWorldPolicy.sanitizedGroup(group))
                        dismiss()
                    }
                    .disabled(validationError != nil)
                    .accessibilityIdentifier("world-group-save")
                }
            }
        }
    }
}
