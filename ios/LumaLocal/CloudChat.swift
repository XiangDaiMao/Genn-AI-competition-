import Foundation

struct CloudChat {
    var attachments = AttachmentStore.shared
    var makeSessionConfiguration: @Sendable () -> URLSessionConfiguration = { .ephemeral }

    enum Failure: LocalizedError, Equatable {
        /// `http(状态码, 脱敏后的响应体摘要)`：摘要由 `ChatErrorText.bodySummary` 截断并 redact。
        case invalidConfiguration, invalidResponse, http(Int, String?), server, interrupted, empty
        case unreadableImage, unsupportedImage

        var errorDescription: String? {
            switch self {
            case .invalidConfiguration: "请填写 HTTPS 服务地址、模型名和服务所需的 API 密钥。"
            case .invalidResponse: "服务返回了无法读取的流式回复。"
            case .http(let status, let body):
                "云端请求失败（HTTP \(status)）：\(ChatErrorText.friendlyHTTP(status: status, body: body))"
            case .server: "云端服务返回了错误，请检查模型配置或稍后重试。"
            case .interrupted: "连接在回复完成前中断。"
            case .empty: "云端服务没有返回可显示的文本。"
            case .unreadableImage: "无法读取要发送的图片。请重新添加图片。"
            case .unsupportedImage: "云端图片消息支持 JPEG、PNG、GIF 和 WebP。请转换图片格式后重试。"
            }
        }
    }

    func stream(
        connection: Connection,
        key: String,
        persona: Persona,
        messages: [ChatMessage],
        maximumTokens: Int? = nil,
        thinking: Bool = false,
        showProviderThinking: Bool = false,
        onText: @MainActor @Sendable (String) -> Void,
        onThinking: @MainActor @Sendable (String) -> Void = { _ in },
        temperature: Double? = nil,
        systemPrompt: String? = nil
    ) async throws {
        let request = try makeRequest(connection: connection, key: key, persona: persona,
                                      messages: messages, maximumTokens: maximumTokens, thinking: thinking,
                                      showProviderThinking: showProviderThinking,
                                      temperature: temperature, systemPrompt: systemPrompt)
        let configuration = makeSessionConfiguration()
        configuration.timeoutIntervalForRequest = 120
        let session = URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let (bytes, response) = try await session.bytes(for: request)
        guard let response = response as? HTTPURLResponse else { throw Failure.invalidResponse }
        guard (200...299).contains(response.statusCode) else {
            // 非 2xx 时读取少量响应体（最多 4 KiB）用于错误提示；解析/网络失败不掩盖状态码本身。
            var body = Data()
            do {
                for try await byte in bytes {
                    body.append(byte)
                    if body.count >= 4096 { break }
                }
            } catch {
                // 读取错误响应体失败（连接中断等）时仍按状态码抛出。
            }
            let summary = ChatErrorText.bodySummary(String(decoding: body, as: UTF8.self), apiKey: key)
            throw Failure.http(response.statusCode, summary)
        }

        let provider = connection.displayedThinkingProvider
        // 只采集 API 实际返回的结构化思考字段，兼容自定义 OpenAI/Anthropic 网关。
        let capture = showProviderThinking && provider != nil && (provider != .claudeSummary || thinking)
        var parser = EventStream(kind: connection.kind, capturesThinking: capture)
        var receivedText = false
        for try await byte in bytes {
            if let chunk = try parser.consume(byte), !chunk.isEmpty {
                receivedText = true
                await onText(chunk)
            }
            if let thinkingChunk = parser.takeThinking(), !thinkingChunk.isEmpty {
                await onThinking(thinkingChunk)
            }
            if parser.finished { break }
        }
        if let chunk = try parser.end(), !chunk.isEmpty {
            receivedText = true
            await onText(chunk)
        }
        if let thinkingChunk = parser.takeThinking(), !thinkingChunk.isEmpty {
            await onThinking(thinkingChunk)
        }
        try Task.checkCancellation()
        guard parser.finished else { throw Failure.interrupted }
        guard receivedText else { throw Failure.empty }
    }

    func makeRequest(
        connection: Connection,
        key: String,
        persona: Persona,
        messages: [ChatMessage],
        stream: Bool = true,
        maximumTokens: Int? = nil,
        thinking: Bool = false,
        showProviderThinking: Bool = false,
        temperature: Double? = nil,
        systemPrompt: String? = nil
    ) throws -> URLRequest {
        // 独立生成（如快捷回复）可以覆盖角色提示词与采样温度；聊天路径保持原样。
        let system = systemPrompt ?? persona.systemPrompt
        let native = connection.kind == .anthropic
        guard let endpoint = connection.endpoint, !connection.model.isEmpty,
              !connection.requiresKey || !key.isEmpty else {
            throw Failure.invalidConfiguration
        }

        // E9：云端历史过滤（空白正文 / 未完成半段 / 错误气泡 / 仅本机消息都不下发）。
        // 保留本轮最新 user 消息；开头的 assistant 由下面的 drop(while:) 统一处理。
        let messages = ChatHistory.forRequest(messages, cloud: true)
        var wireMessages: [[String: Any]] = messages.drop(while: { $0.role == .assistant })
            .map { ["role": $0.role.rawValue, "content": $0.text] }
        // Android sends image bytes for the current turn and keeps history text-only.
        if let latest = messages.last, latest.role == .user,
           let images = latest.attachments, !images.isEmpty {
            var content: [[String: Any]] = []
            if !latest.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                content.append(["type": "text", "text": latest.text])
            }
            for image in images {
                content.append(try imageContent(image, native: native))
            }
            wireMessages[wireMessages.count - 1]["content"] = content
        }
        var body: [String: Any] = ["model": connection.model, "stream": stream]
        if native {
            // Anthropic 分支保持既有请求体：max_tokens 固定 2048、system 置于顶层，
            // 不写入该端不支持的采样键。
            body["max_tokens"] = maximumTokens ?? (connection.preset == .anthropic ? connection.maxTokens : nil) ?? 2048
            body["system"] = system
            if thinking, connection.displayedThinkingProvider == .claudeSummary {
                body["thinking"] = ["type": "adaptive", "display": showProviderThinking ? "summarized" : "omitted"]
            }
        } else {
            // 采样参数只在连接显式保存过（对应 Optional 非 nil）时下发。
            // 默认连接因此与增量前逐键一致：ios/Tests/LogicTests.swift 断言
            // 「OpenAI 请求体不含 max_tokens」等约束保持成立。
            if connection.preset == .openAI && connection.model == "gpt-6-luna" {
                body["max_completion_tokens"] = maximumTokens ?? connection.maxTokens ?? 2048
                body["reasoning_effort"] = "none"
            } else {
                // 显式覆盖（快捷回复固定 0.9）优先于连接上保存的温度。
                if let temperature = temperature ?? connection.temperature { body["temperature"] = temperature }
                if let maxTokens = maximumTokens ?? connection.maxTokens { body["max_tokens"] = maxTokens }
                if let topP = connection.topP { body["top_p"] = topP }
                if connection.supportsThinkingSwitch {
                    body["thinking"] = ["type": thinking ? "enabled" : "disabled"]
                }
            }
            wireMessages.insert(["role": "system", "content": system], at: 0)
        }
        body["messages"] = wireMessages

        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        if native {
            if connection.preset == .anthropic {
                request.setValue("2026-10-21", forHTTPHeaderField: "anthropic-version")
                request.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
            } else {
                request.setValue("2023-06-01", forHTTPHeaderField: "anthropic-version")
                request.setValue(key, forHTTPHeaderField: "x-api-key")
            }
        } else if !key.isEmpty {
            request.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        }
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return request
    }

    /// OpenAI 兼容的单轮智能体请求（含 `tools` 与 `tool` 回传记录）。
    /// Anthropic 原生协议暂不走原生工具调用，由上层自动回落普通流式对话。
    func makeAgentRequest(
        connection: Connection,
        key: String,
        round: AgentRound
    ) throws -> URLRequest {
        guard connection.kind == .chatCompletions,
              let endpoint = connection.endpoint,
              !connection.model.isEmpty,
              !connection.requiresKey || !key.isEmpty else {
            throw Failure.invalidConfiguration
        }

        var wireMessages: [[String: Any]] = []
        if !round.systemPrompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            wireMessages.append(["role": "system", "content": round.systemPrompt])
        }
        for msg in round.history {
            wireMessages.append(["role": msg.role, "content": msg.content])
        }
        wireMessages.append(["role": "user", "content": round.userMessage])

        for entry in round.transcript {
            switch entry {
            case .assistantCalls(let calls):
                let serialized: [[String: Any]] = calls.map { call in
                    [
                        "id": call.id,
                        "type": "function",
                        "function": [
                            "name": call.name,
                            "arguments": call.argumentsJson.isEmpty ? "{}" : call.argumentsJson
                        ]
                    ]
                }
                wireMessages.append([
                    "role": "assistant",
                    "content": NSNull(),
                    "tool_calls": serialized
                ])
            case .toolResult(let callID, let name, let output):
                wireMessages.append([
                    "role": "tool",
                    "tool_call_id": callID,
                    "name": name,
                    "content": output
                ])
            }
        }

        var body: [String: Any] = [
            "model": connection.model,
            "stream": false,
            "messages": wireMessages
        ]
        if let temperature = connection.temperature { body["temperature"] = temperature }
        if let maxTokens = connection.maxTokens { body["max_tokens"] = maxTokens }
        if let topP = connection.topP { body["top_p"] = topP }
        if !round.tools.isEmpty {
            body["tools"] = round.tools.compactMap { spec -> [String: Any]? in
                guard let schemaData = spec.parametersJsonSchema.data(using: .utf8),
                      let schemaObj = try? JSONSerialization.jsonObject(with: schemaData) else {
                    return nil
                }
                return [
                    "type": "function",
                    "function": [
                        "name": spec.name,
                        "description": spec.description,
                        "parameters": schemaObj
                    ]
                ]
            }
            body["tool_choice"] = "auto"
        }

        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if !key.isEmpty {
            request.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        }
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return request
    }

    static func parseAgentResponse(_ data: Data) throws -> AgentRoundResult {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let choices = json["choices"] as? [[String: Any]],
              let message = choices.first?["message"] as? [String: Any] else {
            throw Failure.invalidResponse
        }
        let text = (message["content"] as? String) ?? ""
        var calls: [ToolCallSpec] = []
        if let rawCalls = message["tool_calls"] as? [[String: Any]] {
            for (index, item) in rawCalls.enumerated() {
                guard let function = item["function"] as? [String: Any],
                      let name = function["name"] as? String, !name.isEmpty else {
                    continue
                }
                let id = (item["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                let arguments = (function["arguments"] as? String) ?? "{}"
                calls.append(ToolCallSpec(
                    id: (id?.isEmpty == false ? id! : "call_\(index)"),
                    name: name,
                    argumentsJson: arguments
                ))
            }
        }
        return AgentRoundResult(text: text, toolCalls: calls)
    }

    func completeAgentRound(
        connection: Connection,
        key: String,
        round: AgentRound
    ) async throws -> AgentRoundResult {
        let request = try makeAgentRequest(connection: connection, key: key, round: round)
        let configuration = makeSessionConfiguration()
        configuration.timeoutIntervalForRequest = 120
        let session = URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw Failure.invalidResponse
        }
        guard (200...299).contains(http.statusCode) else {
            let summary = ChatErrorText.bodySummary(String(decoding: data.prefix(4096), as: UTF8.self), apiKey: key)
            throw Failure.http(http.statusCode, summary)
        }
        return try Self.parseAgentResponse(data)
    }

    private func imageContent(_ image: ImageAttachment, native: Bool) throws -> [String: Any] {
        guard let data = try? Data(contentsOf: attachments.fileURL(filename: image.filename)),
              !data.isEmpty else {
            throw Failure.unreadableImage
        }
        guard let ext = ImageAttachment.detectedExtension(for: data) else {
            throw Failure.unsupportedImage
        }
        let mime = "image/\(ext == "jpg" ? "jpeg" : ext)"
        let base64 = data.base64EncodedString()
        if native {
            return [
                "type": "image",
                "source": ["type": "base64", "media_type": mime, "data": base64]
            ]
        }
        return ["type": "image_url", "image_url": ["url": "data:\(mime);base64,\(base64)"]]
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping @Sendable (URLRequest?) -> Void
        ) {
            completionHandler(nil)
        }
    }
}

struct EventStream {
    let kind: Connection.ProtocolKind
    private let capturesThinking: Bool
    private(set) var finished = false
    private var line = Data()
    private var event = ""
    private var payload = ""
    private var previousWasCR = false
    /// 结构化思考字段（OpenAI 兼容 `reasoning_content` / Anthropic `thinking_delta`）
    /// 单独累积，不混进正文，由 `CloudChat.stream` 通过 onThinking 交给上层。
    private var pendingThinking = ""

    init(kind: Connection.ProtocolKind, capturesThinking: Bool = true) {
        self.kind = kind
        self.capturesThinking = capturesThinking
    }

    mutating func takeThinking() -> String? {
        guard !pendingThinking.isEmpty else { return nil }
        let value = pendingThinking
        pendingThinking = ""
        return value
    }

    mutating func consume(_ byte: UInt8) throws -> String? {
        let followsCR = previousWasCR
        previousWasCR = byte == 13
        if byte == 10 && followsCR { return nil }
        if byte == 10 || byte == 13 { return try consumeLine() }
        guard line.count < 1_048_576 else { throw CloudChat.Failure.invalidResponse }
        line.append(byte)
        return nil
    }

    mutating func end() throws -> String? {
        guard !finished else { return nil }
        // 收尾时若仍有一行未以换行结束，先按 SSE 规则分帧。分帧本身可能触发一次
        // 派发，其返回值必须透传，否则该段文本会被静默丢弃，且随后的 dispatch()
        // 会对已清空的状态重复派发。
        if !line.isEmpty, let chunk = try consumeLine() {
            return chunk
        }
        return try dispatch()
    }

    private mutating func consumeLine() throws -> String? {
        guard let value = String(data: line, encoding: .utf8) else {
            throw CloudChat.Failure.invalidResponse
        }
        line.removeAll(keepingCapacity: true)
        if value.isEmpty { return try dispatch() }
        if value.hasPrefix("event:") {
            event = value.dropFirst(6).trimmingCharacters(in: .whitespaces)
        } else if value.hasPrefix("data:") {
            let data = value.dropFirst(5)
            if !payload.isEmpty { payload += "\n" }
            payload += data.first == " " ? String(data.dropFirst()) : String(data)
            guard payload.utf8.count <= 1_048_576 else { throw CloudChat.Failure.invalidResponse }
        }
        return nil
    }

    private mutating func dispatch() throws -> String? {
        defer {
            event = ""
            payload = ""
        }
        if event == "error" { throw CloudChat.Failure.server }
        // 终止标记必须在解析 payload 之前识别：部分兼容网关的结束事件不带合法
        // JSON data（例如 [DONE] 或仅 event: message_stop），不应被误判为无效响应。
        if kind == .anthropic, event == "message_stop" {
            finished = true
            return nil
        }
        if payload.isEmpty { return nil }
        if payload == "[DONE]" {
            finished = true
            return nil
        }
        guard let json = try? JSONSerialization.jsonObject(with: Data(payload.utf8)) as? [String: Any] else {
            throw CloudChat.Failure.invalidResponse
        }
        let type = json["type"] as? String ?? event
        if type == "error" || (json["error"].map { !($0 is NSNull) } ?? false) {
            throw CloudChat.Failure.server
        }
        if kind == .anthropic {
            if type == "message_stop" { finished = true; return nil }
            guard type == "content_block_delta", let delta = json["delta"] as? [String: Any] else {
                return nil
            }
            switch delta["type"] as? String {
            case "thinking_delta":
                if capturesThinking, let text = delta["thinking"] as? String { pendingThinking += text }
                return nil
            case "signature_delta", "thinking_signature_delta":
                return nil
            case "text_delta":
                return delta["text"] as? String
            default:
                return nil
            }
        }
        let firstChoice = (json["choices"] as? [[String: Any]])?.first
        let delta = firstChoice?["delta"] as? [String: Any]
        if capturesThinking, let delta {
            // 服务商与 OpenAI 兼容网关的真实增量字段；优先只读取一种，防止重复展示。
            for key in ["reasoning_content", "reasoning_text", "reasoning", "thinking"] {
                if let reasoning = delta[key] as? String, !reasoning.isEmpty {
                    pendingThinking += reasoning
                    break
                }
            }
        }
        return delta?["content"] as? String
    }
}
