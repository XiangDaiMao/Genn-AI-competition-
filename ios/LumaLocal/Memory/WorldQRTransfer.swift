import Foundation

/// 角色世界观二维码编解码器（跨端通用，支持 zlib 压缩单码与长世界观自动分片多码）。
///
/// 载荷格式：
/// - 单码：`genn://world/z1/<base64url(zlib(compactJSON))>`
/// - 分片：`genn://world/p/<4位ID>/<当前页1..N>/<总页数>/<base64url切片>`
/// 同时向后兼容既有的 `genn.world_memory`（世界观+记忆 JSON）、Android v1 JSON 与 `luma.roles`（角色 JSON）。
enum WorldQRTransfer {
    static let schema = "genn.world_qr"
    static let version = 1
    static let singlePrefix = "genn://world/z1/"
    static let partPrefix = "genn://world/p/"
    /// 单张二维码建议最大字符数（保留高容错率，真机摄像头一扫即出）。
    static let maxSingleQRCharacters = 1_500
    /// 多码分片时每片字符数。
    static let chunkSize = 950

    struct Payload: Codable, Equatable, Sendable {
        let schema: String
        let version: Int
        let world: StoryWorld
        let personas: [Persona]

        init(world: StoryWorld, personas: [Persona]) {
            self.schema = WorldQRTransfer.schema
            self.version = WorldQRTransfer.version
            self.world = world
            self.personas = personas.map { persona in
                var clean = persona
                clean.avatar = nil
                clean.systemPromptOverride = nil
                clean.preferredModelRef = nil
                clean.preferredModelSource = nil
                clean.identityID = nil
                return clean
            }
        }
    }

    struct Part: Equatable, Sendable {
        let transferID: String
        let index: Int
        let total: Int
        let chunk: String
    }

    enum DecodedQR: Sendable {
        case worldBundle(Payload)
        case part(Part)
        case legacyWorldMemory(json: Data, worldTitles: [String], memoryCount: Int)
        case legacyRoles(json: Data, roleNames: [String])
    }

    struct ImportSummary: Equatable, Sendable {
        var worldTitle: String
        var importedPersonas: Int
        var linkedPersonas: Int
        var relationshipCount: Int
        var groupCount: Int
    }

    enum Failure: LocalizedError, Equatable {
        case emptyWorldTitle
        case invalidQR
        case decompressionFailed
        case tooManyParts

        var errorDescription: String? {
            switch self {
            case .emptyWorldTitle: "世界观名称不能为空，请先填写名称再生成二维码。"
            case .invalidQR: "这不是有效的 Genn AI 世界观或角色二维码。"
            case .decompressionFailed: "二维码数据解析失败，请重新对准清晰二维码再试。"
            case .tooManyParts: "世界观内容超过二维码分片上限，请改用 JSON 文件分享。"
            }
        }
    }

    /// 将单个世界观及其关联角色编码为 1 张或多张可扫描的二维码字符串载荷。
    static func encodeToQRStrings(
        world: StoryWorld,
        personas: [Persona],
        includePersonas: Bool = true
    ) throws -> [String] {
        let title = world.title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else { throw Failure.emptyWorldTitle }

        let boundPersonas: [Persona] = includePersonas
            ? personas.filter { world.personaIDs.contains($0.id) }
            : []
        let payload = Payload(world: world, personas: boundPersonas)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        let rawJSON = try encoder.encode(payload)
        let compressed = try compressZlib(rawJSON)
        let encoded = base64URLEncode(compressed)

        if singlePrefix.count + encoded.count <= maxSingleQRCharacters {
            return [singlePrefix + encoded]
        }

        let parts = splitString(encoded, chunkSize: chunkSize)
        guard parts.count <= 16 else { throw Failure.tooManyParts }
        let transferID = shortTransferID(for: rawJSON)
        return parts.enumerated().map { idx, chunk in
            "\(partPrefix)\(transferID)/\(idx + 1)/\(parts.count)/\(chunk)"
        }
    }

    /// 识别任意扫描到的二维码文本（支持新压缩世界观单码/分片、旧世界观 JSON、单角色 JSON）。
    static func decodeScannedText(_ raw: String, existingPersonas: [Persona] = []) throws -> DecodedQR {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw Failure.invalidQR }

        if trimmed.hasPrefix(singlePrefix) {
            let b64 = String(trimmed.dropFirst(singlePrefix.count))
            let payload = try decodeCompressedPayload(base64URL: b64)
            return .worldBundle(payload)
        }

        if trimmed.hasPrefix(partPrefix) {
            let remainder = String(trimmed.dropFirst(partPrefix.count))
            let components = remainder.split(separator: "/", maxSplits: 3, omittingEmptySubsequences: false)
            guard components.count == 4,
                  let index = Int(components[1]),
                  let total = Int(components[2]),
                  index >= 1, total >= 2, total <= 16, index <= total,
                  !components[0].isEmpty, !components[3].isEmpty else {
                throw Failure.invalidQR
            }
            return .part(Part(
                transferID: String(components[0]),
                index: index,
                total: total,
                chunk: String(components[3])
            ))
        }

        // 兼容旧版明文 JSON 二维码（世界观/记忆包 或 单角色包）
        let rawData = Data(trimmed.utf8)
        if rawData.count <= 64_000 {
            if let wm = try? WorldMemoryTransfer.read(rawData, personas: existingPersonas) {
                return .legacyWorldMemory(
                    json: rawData,
                    worldTitles: wm.worlds.map(\.title),
                    memoryCount: wm.memories.count
                )
            }
            if let roles = try? PortableProfileJSON.importRoles(rawData), !roles.isEmpty {
                return .legacyRoles(json: rawData, roleNames: roles.map(\.name))
            }
        }

        throw Failure.invalidQR
    }

    /// 收集分片二维码，集齐后自动还原完整的 `Payload`。
    struct ChunkCollector: Sendable {
        private(set) var transferID: String?
        private(set) var total: Int = 0
        private(set) var chunks: [Int: String] = [:]

        var receivedCount: Int { chunks.count }
        var isCollecting: Bool { transferID != nil && total > 0 }

        mutating func reset() {
            transferID = nil
            total = 0
            chunks = [:]
        }

        /// 插入一个分片；若全部收齐则返回解码后的 `Payload`，否则返回 `nil`。
        mutating func insert(_ part: Part) throws -> Payload? {
            if transferID != part.transferID || total != part.total {
                transferID = part.transferID
                total = part.total
                chunks = [:]
            }
            chunks[part.index] = part.chunk
            guard chunks.count == total else { return nil }
            let joined = (1...total).compactMap { chunks[$0] }.joined()
            reset()
            return try WorldQRTransfer.decodeCompressedPayload(base64URL: joined)
        }
    }

    // MARK: - 压缩与 Base64URL

    static func decodeCompressedPayload(base64URL: String) throws -> Payload {
        guard let compressed = base64URLDecode(base64URL), !compressed.isEmpty else {
            throw Failure.decompressionFailed
        }
        let jsonData = try decompressZlib(compressed)
        let payload = try JSONDecoder().decode(Payload.self, from: jsonData)
        guard payload.schema == schema,
              payload.version == version,
              !payload.world.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              payload.world.title.count <= 50,
              payload.world.summary.count <= 64_000 else {
            throw Failure.invalidQR
        }
        return payload
    }

    private static func compressZlib(_ data: Data) throws -> Data {
        do {
            return try (data as NSData).compressed(using: .zlib) as Data
        } catch {
            throw Failure.decompressionFailed
        }
    }

    private static func decompressZlib(_ data: Data) throws -> Data {
        do {
            return try (data as NSData).decompressed(using: .zlib) as Data
        } catch {
            throw Failure.decompressionFailed
        }
    }

    private static func base64URLEncode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    private static func base64URLDecode(_ text: String) -> Data? {
        var b64 = text
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let remainder = b64.count % 4
        if remainder > 0 {
            b64.append(String(repeating: "=", count: 4 - remainder))
        }
        return Data(base64Encoded: b64)
    }

    private static func splitString(_ text: String, chunkSize: Int) -> [String] {
        var result: [String] = []
        var start = text.startIndex
        while start < text.endIndex {
            let end = text.index(start, offsetBy: chunkSize, limitedBy: text.endIndex) ?? text.endIndex
            result.append(String(text[start..<end]))
            start = end
        }
        return result
    }

    private static func shortTransferID(for data: Data) -> String {
        var hash: UInt32 = 2166136261
        for byte in data {
            hash ^= UInt32(byte)
            hash = hash &* 16777619
        }
        return String(format: "%04x", hash & 0xFFFF)
    }
}
