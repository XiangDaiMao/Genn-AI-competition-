import Foundation

/// 世界观内角色之间的显式关系类别（IOS-QA-09）。
enum WorldRelationshipKind: String, Codable, CaseIterable, Identifiable, Sendable {
    case comrade = "战友"
    case friend = "朋友"
    case family = "亲属"
    case lover = "恋人"
    case superiorSubordinate = "上下级"
    case rival = "敌对"
    case custom = "自定义"

    var id: String { rawValue }
    var title: String { self == .custom ? "自定义关系" : rawValue }
}

/// 同一世界观下两名角色之间的显式关系定义，支持单向/双向语义与备注。
struct WorldRelationship: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var sourcePersonaID: Persona.ID
    var targetPersonaID: Persona.ID
    var kind: WorldRelationshipKind
    var customLabel: String?
    /// `true` 表示双方互认的双向关系；`false` 表示仅 `source -> target` 单向生效。
    var isBidirectional: Bool = true
    var note: String?
    var updatedAt: Date?

    var displayLabel: String {
        if kind == .custom {
            let trimmed = customLabel?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return trimmed.isEmpty ? WorldRelationshipKind.custom.title : trimmed
        }
        return kind.title
    }

    func perspectiveLabel(for viewerID: Persona.ID) -> String {
        guard kind == .superiorSubordinate else { return displayLabel }
        if viewerID == sourcePersonaID {
            return "上级（相对对方）"
        }
        return "下级（对方为上级）"
    }
}

/// 世界观群组中的成员条目及分工/角色定位（IOS-QA-10）。
struct WorldGroupMember: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id: Persona.ID { personaID }
    var personaID: Persona.ID
    var roleInGroup: String?
}

/// 同一世界观下的角色群组与内部关系描述（IOS-QA-10）。
struct WorldGroup: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id = UUID()
    var name: String = ""
    var summary: String = ""
    var members: [WorldGroupMember] = []
    /// 群内成员关系与协作/冲突说明。
    var internalDynamics: String?
    var updatedAt: Date?
}

/// 世界观关系与群组的纯逻辑校验、清洗、冲突提示与提示词注入构造。
enum StoryWorldPolicy {
    enum ValidationError: Equatable, LocalizedError, Sendable {
        case selfRelation
        case memberMissingFromWorld
        case emptyCustomLabel
        case duplicateDirection(existingLabel: String)
        case bidirectionalConflict(existingLabel: String)
        case emptyGroupName
        case duplicateGroupName
        case groupMemberMissingFromWorld

        var errorDescription: String? {
            switch self {
            case .selfRelation:
                return "不能将角色与自己建立关系。"
            case .memberMissingFromWorld:
                return "关系双方必须先加入当前世界观。"
            case .emptyCustomLabel:
                return "选择自定义关系时，请填写关系名称。"
            case .duplicateDirection(let existing):
                return "已存在相同方向的关系（\(existing)），请直接编辑原关系。"
            case .bidirectionalConflict(let existing):
                return "双方已存在「\(existing)」关系，新增双向关系存在冲突，请先编辑或删除原关系。"
            case .emptyGroupName:
                return "群组名称不能为空。"
            case .duplicateGroupName:
                return "当前世界观下已存在同名群组。"
            case .groupMemberMissingFromWorld:
                return "群组成员必须先加入当前世界观。"
            }
        }
    }

    static func validateRelationship(_ candidate: WorldRelationship, in world: StoryWorld) -> ValidationError? {
        guard candidate.sourcePersonaID != candidate.targetPersonaID else { return .selfRelation }
        guard world.personaIDs.contains(candidate.sourcePersonaID),
              world.personaIDs.contains(candidate.targetPersonaID) else {
            return .memberMissingFromWorld
        }
        if candidate.kind == .custom {
            let custom = candidate.customLabel?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !custom.isEmpty else { return .emptyCustomLabel }
        }
        for existing in world.relationships ?? [] where existing.id != candidate.id {
            let sameDirection = existing.sourcePersonaID == candidate.sourcePersonaID
                && existing.targetPersonaID == candidate.targetPersonaID
            let reverseDirection = existing.sourcePersonaID == candidate.targetPersonaID
                && existing.targetPersonaID == candidate.sourcePersonaID
            if sameDirection {
                return .duplicateDirection(existingLabel: existing.displayLabel)
            }
            if reverseDirection && (existing.isBidirectional || candidate.isBidirectional) {
                return .bidirectionalConflict(existingLabel: existing.displayLabel)
            }
        }
        return nil
    }

    static func sanitizedRelationship(_ relationship: WorldRelationship, now: Date = Date()) -> WorldRelationship {
        var next = relationship
        if let custom = next.customLabel?.trimmingCharacters(in: .whitespacesAndNewlines) {
            next.customLabel = custom.isEmpty ? nil : String(custom.prefix(24))
        }
        if let note = next.note?.trimmingCharacters(in: .whitespacesAndNewlines) {
            next.note = note.isEmpty ? nil : String(note.prefix(300))
        }
        next.updatedAt = now
        return next
    }

    static func validateGroup(_ candidate: WorldGroup, in world: StoryWorld) -> ValidationError? {
        let trimmedName = candidate.name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty else { return .emptyGroupName }
        let duplicate = (world.groups ?? []).contains {
            $0.id != candidate.id
                && $0.name.trimmingCharacters(in: .whitespacesAndNewlines)
                    .caseInsensitiveCompare(trimmedName) == .orderedSame
        }
        if duplicate { return .duplicateGroupName }
        for member in candidate.members {
            if !world.personaIDs.contains(member.personaID) {
                return .groupMemberMissingFromWorld
            }
        }
        return nil
    }

    static func sanitizedGroup(_ group: WorldGroup, now: Date = Date()) -> WorldGroup {
        var next = group
        next.name = String(group.name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(40))
        next.summary = String(group.summary.trimmingCharacters(in: .whitespacesAndNewlines).prefix(600))
        if let dynamics = next.internalDynamics?.trimmingCharacters(in: .whitespacesAndNewlines) {
            next.internalDynamics = dynamics.isEmpty ? nil : String(dynamics.prefix(600))
        }
        var seen = Set<Persona.ID>()
        next.members = next.members.compactMap { member in
            guard seen.insert(member.personaID).inserted else { return nil }
            let role = member.roleInGroup?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return WorldGroupMember(
                personaID: member.personaID,
                roleInGroup: role.isEmpty ? nil : String(role.prefix(32))
            )
        }
        next.updatedAt = now
        return next
    }

    /// 清理被移出世界观或已删除的角色引用，防止悬空关系或成员残留。
    static func sanitizedWorld(_ world: StoryWorld, validPersonaIDs: Set<Persona.ID>) -> StoryWorld {
        var updated = world
        updated.title = world.title.trimmingCharacters(in: .whitespacesAndNewlines)
        // Keep the complete authored world description. Validate its size at the persistence/import boundary instead of silently deleting the tail.
        updated.summary = world.summary.trimmingCharacters(in: .whitespacesAndNewlines)
        updated.personaIDs.formIntersection(validPersonaIDs)

        if let relationships = updated.relationships {
            var filtered: [WorldRelationship] = []
            var previewWorld = updated
            previewWorld.relationships = []
            for rel in relationships {
                let cleaned = sanitizedRelationship(rel, now: rel.updatedAt ?? Date())
                if validateRelationship(cleaned, in: previewWorld) == nil {
                    filtered.append(cleaned)
                    previewWorld.relationships = filtered
                }
            }
            updated.relationships = filtered.isEmpty ? nil : filtered
        }

        if let groups = updated.groups {
            let filtered = groups.compactMap { group -> WorldGroup? in
                var cleaned = sanitizedGroup(group, now: group.updatedAt ?? Date())
                cleaned.members.removeAll { !updated.personaIDs.contains($0.personaID) }
                guard !cleaned.name.isEmpty else { return nil }
                return cleaned
            }
            updated.groups = filtered.isEmpty ? nil : filtered
        }

        return updated
    }

    /// Additive import: retain local edits, map cross-device role IDs and never
    /// steal a role from a different existing world. A repeated import is a no-op.
    static func mergedImportedWorld(
        _ incoming: StoryWorld,
        into existing: StoryWorld?,
        validPersonaIDs: Set<Persona.ID>,
        occupiedByOtherWorlds: Set<Persona.ID>,
        mappedRole: (Persona.ID) -> Persona.ID?
    ) -> StoryWorld {
        var world = existing ?? incoming
        let freeRoles = Set(incoming.personaIDs.compactMap(mappedRole))
            .intersection(validPersonaIDs)
            .subtracting(occupiedByOtherWorlds)
        if existing == nil {
            world.personaIDs = freeRoles
            // Existing relations and groups still point at source-device UUIDs.
            // Rebuild both collections through the mapping below.
            world.relationships = nil
            world.groups = nil
        } else {
            world.personaIDs.formUnion(freeRoles)
            if world.summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                world.summary = incoming.summary
            }
        }

        // Respect the source world's membership: a tampered import must not
        // inject relationships between arbitrary roles from the local library.
        var combinedRelations = world.relationships ?? []
        var validationWorld = world
        validationWorld.relationships = combinedRelations
        for relation in incoming.relationships ?? [] {
            guard incoming.personaIDs.contains(relation.sourcePersonaID),
                  incoming.personaIDs.contains(relation.targetPersonaID),
                  let source = mappedRole(relation.sourcePersonaID),
                  let target = mappedRole(relation.targetPersonaID),
                  world.personaIDs.contains(source),
                  world.personaIDs.contains(target) else { continue }
            var mapped = relation
            mapped.sourcePersonaID = source
            mapped.targetPersonaID = target
            guard !combinedRelations.contains(where: { $0.id == mapped.id }),
                  validateRelationship(mapped, in: validationWorld) == nil else { continue }
            combinedRelations.append(mapped)
            validationWorld.relationships = combinedRelations
        }
        world.relationships = combinedRelations.isEmpty ? nil : combinedRelations

        var combinedGroups = world.groups ?? []
        for group in incoming.groups ?? [] {
            var mapped = group
            mapped.members = group.members.compactMap { member in
                guard incoming.personaIDs.contains(member.personaID),
                      let id = mappedRole(member.personaID),
                      world.personaIDs.contains(id) else { return nil }
                var result = member
                result.personaID = id
                return result
            }
            mapped = sanitizedGroup(mapped, now: group.updatedAt ?? Date())
            guard !mapped.name.isEmpty else { continue }
            if let index = combinedGroups.firstIndex(where: {
                $0.id == mapped.id || $0.name.trimmingCharacters(in: .whitespacesAndNewlines)
                    .caseInsensitiveCompare(mapped.name) == .orderedSame
            }) {
                let assigned = Set(combinedGroups[index].members.map(\.personaID))
                combinedGroups[index].members += mapped.members.filter {
                    !assigned.contains($0.personaID)
                }
                if combinedGroups[index].summary.isEmpty {
                    combinedGroups[index].summary = mapped.summary
                }
                if (combinedGroups[index].internalDynamics ?? "").isEmpty {
                    combinedGroups[index].internalDynamics = mapped.internalDynamics
                }
            } else {
                combinedGroups.append(mapped)
            }
        }
        world.groups = combinedGroups.isEmpty ? nil : combinedGroups
        return sanitizedWorld(world, validPersonaIDs: validPersonaIDs)
    }

    /// 返回该角色在当前世界观中感知到的有效关系（含方向控制与双向对齐）。
    static func visibleRelationships(in world: StoryWorld, for personaID: Persona.ID) -> [WorldRelationship] {
        (world.relationships ?? []).filter { rel in
            guard world.personaIDs.contains(rel.sourcePersonaID),
                  world.personaIDs.contains(rel.targetPersonaID) else { return false }
            if rel.sourcePersonaID == personaID { return true }
            return rel.isBidirectional && rel.targetPersonaID == personaID
        }
    }

    static func visibleGroups(in world: StoryWorld, containing personaID: Persona.ID) -> [WorldGroup] {
        (world.groups ?? []).filter { group in
            group.members.contains { $0.personaID == personaID && world.personaIDs.contains($0.personaID) }
        }
    }

    /// 构造注入 `PromptComposer` 的角色关系与群组段落。
    static func promptSections(for world: StoryWorld, personaID: Persona.ID, personas: [Persona]) -> [String] {
        guard world.personaIDs.contains(personaID) else { return [] }
        let names = Dictionary(uniqueKeysWithValues: personas.map { ($0.id, $0.name) })
        var lines: [String] = []

        let relations = visibleRelationships(in: world, for: personaID)
        if !relations.isEmpty {
            lines.append("## 角色关系")
            for rel in relations {
                let otherID = rel.sourcePersonaID == personaID ? rel.targetPersonaID : rel.sourcePersonaID
                guard let otherName = names[otherID], !otherName.isEmpty else { continue }
                let label = rel.perspectiveLabel(for: personaID)
                let direction = rel.isBidirectional ? "双向" : "单向"
                let notePart = rel.note.map { "：\($0)" } ?? ""
                lines.append("- 与「\(otherName)」：\(label)（\(direction)）\(notePart)")
            }
        }

        let groups = visibleGroups(in: world, containing: personaID)
        if !groups.isEmpty {
            lines.append("## 所属群组")
            for group in groups {
                let memberDescriptions = group.members.compactMap { member -> String? in
                    guard world.personaIDs.contains(member.personaID),
                          let name = names[member.personaID], !name.isEmpty else { return nil }
                    if let role = member.roleInGroup, !role.isEmpty {
                        return "\(name)（\(role)）"
                    }
                    return name
                }
                var detail = "- 群组「\(group.name)」"
                if !memberDescriptions.isEmpty {
                    detail += "：成员 \(memberDescriptions.joined(separator: "、"))"
                }
                if !group.summary.isEmpty {
                    detail += "；背景：\(group.summary)"
                }
                if let dynamics = group.internalDynamics, !dynamics.isEmpty {
                    detail += "；群内关系：\(dynamics)"
                }
                lines.append(detail)
            }
        }

        return lines
    }
}
