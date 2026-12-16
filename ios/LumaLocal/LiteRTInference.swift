import Foundation
import CLiteRTLM
import os

actor LiteRTInference {
    private static let log = Logger(
        subsystem: Bundle.main.bundleIdentifier ?? "LumaLocal", category: "LiteRT-LM"
    )

    enum Failure: LocalizedError {
        case load, prompt, session, response(String?), empty

        var errorDescription: String? {
            switch self {
            case .load: return "无法加载 LiteRT-LM 模型，请确认模型与当前设备兼容。"
            case .prompt, .session: return "LiteRT-LM 无法读取本轮对话或附件。"
            case .response(let detail):
                let trimmed = detail?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                return trimmed.isEmpty ? "LiteRT-LM 生成失败。" : "LiteRT-LM 生成失败：\(trimmed)"
            case .empty: return "LiteRT-LM 没有返回可显示的文字。"
            }
        }
    }

    private var loaded: Engine?
    private var preparedCPUFallback = false
    private var running = false
    private var failedGPUModels: Set<URL> = []

    func prepare(url: URL, settings: LocalGenerationSettings, skipGPU: Bool) throws {
        try Task.checkCancellation()
        guard !running else { return }
        let settings = settings.sanitized()
        let backends = settings.effectiveBackend.attempts(
            supportsGPU: Self.capabilities(url).textGPU && !skipGPU && !failedGPUModels.contains(url)
        )
        if preparedCPUFallback && loaded?.url == url && loaded?.contextTokens == settings.contextTokens
            && loaded?.visionBackend == nil { return }
        for backend in backends {
            do {
                _ = try engine(url: url, backend: backend, visionBackend: nil, contextTokens: settings.contextTokens)
                preparedCPUFallback = backend == .cpu && backends.first == .gpu
                return
            } catch Failure.load where backend == .gpu {
                try Task.checkCancellation()
            }
        }
        throw Failure.load
    }

    func discardPreparedModel() {
        loaded = nil
        preparedCPUFallback = false
    }

    func supportsVision(at url: URL) -> Bool {
        Self.capabilities(url).vision
    }

    /// LiteRT-LM 本地推理。
    ///
    /// - Parameters:
    ///   - settings: 模型专属上下文/输出上限（`LocalModel.effectiveGeneration`）。
    ///     上下文变化会重建底层 Engine；`maximumTokens` 显式传入时优先（快捷回复 300 等）。
    func stream(url: URL, persona: Persona, messages: [ChatMessage],
                settings: LocalGenerationSettings,
                skipGPU: Bool,
                maximumTokens: Int? = nil, deepThinking: Bool,
                systemPrompt: String? = nil,
                onReady: (@MainActor @Sendable () -> Void)? = nil,
                onRetry: @MainActor @Sendable () -> Void,
                onUsage: (@MainActor @Sendable (LocalTokenUsageSample) -> Void)? = nil,
                onText: @escaping @MainActor @Sendable (String) -> Void) async throws -> Bool {
        while running { try await Task.sleep(for: .milliseconds(50)) }
        try Task.checkCancellation()
        running = true
        defer { running = false }

        let settings = settings.sanitized()
        let systemText = systemPrompt ?? persona.systemPrompt
        // 发送前先按上下文窗口裁剪历史（与 Android LiteRtLmEngineManager.trimSeedMessages 一致），
        // 系统提示词也占用同一份上下文，预留其字符预算。
        let trimmed = ContextWindow.trim(messages, maxContextTokens: settings.contextTokens,
                                         reservedSystemChars: systemText.count)
        let normalized = Self.alternatingMessages(Array(trimmed.drop(while: { $0.role == .assistant })))
        let messages = normalized
        guard var latest = messages.last else { throw Failure.prompt }
        let images = latest.attachments ?? []
        let capabilities = Self.capabilities(url)
        let vision = !images.isEmpty && capabilities.vision
        if !vision {
            latest.text = LocalImagePolicy.promptText(latest.text, hasImages: !images.isEmpty)
        }
        let history = messages.dropLast().map { Self.message(role: $0.role.rawValue, text: $0.text) }
        var current = Self.message(role: latest.role.rawValue, text: latest.text)
        if vision {
            var content = current["content"] as? [[String: String]] ?? []
            for image in images {
                guard let file = await AttachmentStore.shared.url(for: image) else { throw Failure.prompt }
                content.append(["type": "image", "path": file.path])
            }
            current["content"] = content
        }
        let systemJSON = try Self.systemMessageJSON(systemText)
        let historyJSON = try Self.encode(history)
        let messageJSON = try Self.encode(current)
        let backends = settings.effectiveBackend.attempts(
            supportsGPU: capabilities.textGPU && !skipGPU && !failedGPUModels.contains(url)
        )
        let reusePreparedCPU = !vision && preparedCPUFallback && loaded?.url == url
            && loaded?.contextTokens == settings.contextTokens
        let retried = try await Self.runWithCPUFallback(
            backends: backends, reusePreparedCPU: reusePreparedCPU,
            open: { backend in
                let visionBackend: LocalGenerationSettings.Backend? = vision
                    ? (backend == .gpu && capabilities.visionGPU ? .gpu : .cpu) : nil
                let engine = try engine(url: url, backend: backend, visionBackend: visionBackend,
                                        contextTokens: settings.contextTokens)
                return try Session(engine: engine, system: systemJSON, history: historyJSON,
                                   settings: settings, deepThinking: deepThinking,
                                   supportsThinking: capabilities.thinking)
            },
            invalidateGPU: { discardPreparedModel() },
            onRetry: { await onRetry() },
            stream: { session in
                await onReady?()
                try Task.checkCancellation()
                let rawInput = ([systemText] + messages.map(\.text)).joined(separator: "\n")
                try await session.stream(
                    message: messageJSON,
                    rawInputText: rawInput,
                    maximumTokens: maximumTokens ?? settings.maxTokens,
                    onUsage: onUsage,
                    onText: onText
                )
            }
        )
        if retried { failedGPUModels.insert(url) }
        return retried
    }

    /// Only clear a partial GPU reply after a replacement CPU session is ready.
    static func runWithCPUFallback<Session>(
        backends: [LocalGenerationSettings.Backend], reusePreparedCPU: Bool = false,
        open: (LocalGenerationSettings.Backend) throws -> Session,
        invalidateGPU: () -> Void, onRetry: () async -> Void,
        stream: (Session) async throws -> Void,
        isolation: isolated (any Actor)? = #isolation
    ) async throws -> Bool {
        for backend in backends {
            try Task.checkCancellation()
            if backend == .gpu && reusePreparedCPU { continue }
            do {
                let session = try open(backend)
                let retryingOnCPU = backend == .cpu && backends.first == .gpu
                try Task.checkCancellation()
                if retryingOnCPU { await onRetry() }
                try await stream(session)
                return retryingOnCPU
            } catch let failure as Failure where backend == .gpu {
                if case .prompt = failure { throw failure }
                try Task.checkCancellation()
                invalidateGPU()
            }
        }
        throw Failure.load
    }

    private func engine(url: URL, backend: LocalGenerationSettings.Backend,
                        visionBackend: LocalGenerationSettings.Backend?, contextTokens: Int) throws -> Engine {
        if let loaded, loaded.url == url, loaded.visionBackend == visionBackend,
           loaded.backend == backend, loaded.contextTokens == contextTokens { return loaded }
        discardPreparedModel()
        let engine = try Engine(url: url, backend: backend, visionBackend: visionBackend, contextTokens: contextTokens)
        try Task.checkCancellation()
        loaded = engine
        return engine
    }

    private static func capabilities(_ url: URL) -> (vision: Bool, textGPU: Bool, visionGPU: Bool, thinking: Bool) {
        guard let file = litert_lm_loaded_file_create(url.path) else { return (false, false, false, false) }
        defer { litert_lm_loaded_file_delete(file) }
        func supportsGPU(_ modality: LiteRtLmModality) -> Bool {
            var supported = [LiteRtLmBackendType](repeating: kLiteRtLmBackendTypeCpu, count: 3)
            let count = supported.withUnsafeMutableBufferPointer {
                litert_lm_loaded_file_modality_supported_backends(file, modality, $0.baseAddress, Int32($0.count))
            }
            return supported.prefix(max(0, Int(count))).contains(kLiteRtLmBackendTypeGpu)
        }
        let vision = litert_lm_loaded_file_supports_input_modality(file, kLiteRtLmModalityVision)
        return (vision, supportsGPU(kLiteRtLmModalityText), vision && supportsGPU(kLiteRtLmModalityVision),
                litert_lm_loaded_file_supports_thinking(file))
    }

    /// LiteRT-LM 的部分 chat template（Gemma 等）要求角色严格交替；
    /// 聊天里失败/停止的气泡会被过滤，容易留下连续 user 消息。合并同角色相邻消息，
    /// 避免模板在生成前直接抛错。
    static func alternatingMessages(_ messages: [ChatMessage]) -> [ChatMessage] {
        var result: [ChatMessage] = []
        for message in messages {
            guard let previous = result.last, previous.role == message.role else {
                result.append(message)
                continue
            }
            var merged = previous
            let extra = message.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !extra.isEmpty {
                let head = merged.text.trimmingCharacters(in: .whitespacesAndNewlines)
                merged.text = head.isEmpty ? extra : head + "\n\n" + extra
            }
            merged.attachments = (merged.attachments ?? []) + (message.attachments ?? [])
            merged.id = message.id
            merged.createdAt = message.createdAt
            if message.role == .assistant {
                merged.isComplete = previous.isComplete != false && message.isComplete != false
                merged.isError = previous.isError == true || message.isError == true
            }
            result[result.count - 1] = merged
        }
        return result
    }

    // The LiteRT C API wraps these parts in a system message itself.
    static func systemMessageJSON(_ text: String) throws -> String {
        try encode(textContent(text))
    }

    private static func message(role: String, text: String) -> [String: Any] {
        ["role": role, "content": textContent(text)]
    }

    private static func textContent(_ text: String) -> [[String: String]] {
        text.isEmpty ? [] : [["type": "text", "text": text]]
    }

    private static func encode(_ value: Any) throws -> String {
        String(decoding: try JSONSerialization.data(withJSONObject: value), as: UTF8.self)
    }

    private final class Engine {
        let url: URL
        let backend: LocalGenerationSettings.Backend
        let visionBackend: LocalGenerationSettings.Backend?
        let contextTokens: Int
        let handle: OpaquePointer

        init(url: URL, backend: LocalGenerationSettings.Backend,
             visionBackend: LocalGenerationSettings.Backend?, contextTokens: Int) throws {
            self.url = url
            self.backend = backend
            self.visionBackend = visionBackend
            self.contextTokens = contextTokens
            let settings = if let visionBackend {
                litert_lm_engine_settings_create(url.path, backend.rawValue, visionBackend.rawValue, nil)
            } else {
                litert_lm_engine_settings_create(url.path, backend.rawValue, nil, nil)
            }
            guard let settings else { throw Failure.load }
            defer { litert_lm_engine_settings_delete(settings) }
            litert_lm_engine_settings_set_max_num_tokens(settings, Int32(contextTokens))
            let cache = URL.cachesDirectory.appending(path: "LumaLocal-LiteRT-LM")
            try FileManager.default.createDirectory(at: cache, withIntermediateDirectories: true)
            litert_lm_engine_settings_set_cache_dir(settings, cache.path)
            guard let engine = litert_lm_engine_create(settings) else { throw Failure.load }
            handle = engine
        }

        deinit { litert_lm_engine_delete(handle) }
    }

    // The callback owns its continuation until the final or error chunk. The native cancellation API
    // may run concurrently with inference, but the session remains retained until the reader ends.
    private final class Session: @unchecked Sendable {
        let engine: Engine
        let handle: OpaquePointer

        init(engine: Engine, system: String, history: String,
             settings: LocalGenerationSettings, deepThinking: Bool,
             supportsThinking: Bool) throws {
            self.engine = engine
            guard let config = litert_lm_conversation_config_create() else { throw Failure.prompt }
            defer { litert_lm_conversation_config_delete(config) }
            guard let sessionConfig = litert_lm_session_config_create() else { throw Failure.prompt }
            defer { litert_lm_session_config_delete(sessionConfig) }
            let samplerType = settings.temperature == 0 ? kLiteRtLmSamplerTypeGreedy : kLiteRtLmSamplerTypeTopP
            guard let sampler = litert_lm_sampler_params_create(samplerType) else { throw Failure.prompt }
            defer { litert_lm_sampler_params_delete(sampler) }
            litert_lm_sampler_params_set_top_k(sampler, Int32(settings.topK))
            litert_lm_sampler_params_set_top_p(sampler, Float(settings.topP))
            litert_lm_sampler_params_set_temperature(sampler, Float(settings.temperature))
            litert_lm_sampler_params_set_seed(sampler, 0)
            litert_lm_session_config_set_sampler_params(sessionConfig, sampler)
            litert_lm_conversation_config_set_session_config(config, sessionConfig)
            litert_lm_conversation_config_set_system_message(config, system)
            litert_lm_conversation_config_set_messages(config, history)
            // 非思考模型不设置 thinking config：部分模型会因此拒绝整轮生成。
            if supportsThinking, let thinking = litert_lm_thinking_config_create() {
                litert_lm_thinking_config_set_enable_thinking(thinking, deepThinking)
                litert_lm_conversation_config_set_thinking_config(config, thinking)
                litert_lm_thinking_config_delete(thinking)
            }
            guard let conversation = litert_lm_conversation_create(engine.handle, config) else { throw Failure.session }
            handle = conversation
        }

        deinit { litert_lm_conversation_delete(handle) }

        func cancel() { litert_lm_conversation_cancel_process(handle) }

        func stream(message: String, rawInputText: String, maximumTokens: Int,
                    onUsage: (@MainActor @Sendable (LocalTokenUsageSample) -> Void)?,
                    onText: @escaping @MainActor @Sendable (String) -> Void) async throws {
            let chunks = try start(message: message, maximumTokens: maximumTokens)
            let reader = Task { () -> (hasText: Bool, outputText: String) in
                var hasText = false
                var collected = ""
                for try await response in chunks {
                    guard let json = try JSONSerialization.jsonObject(with: Data(response.utf8)) as? [String: Any] else {
                        continue
                    }
                    if let text = json["content"] as? String, !text.isEmpty {
                        hasText = true
                        collected += text
                        await onText(text)
                    } else if let parts = json["content"] as? [[String: Any]] {
                        for part in parts {
                            if part["type"] as? String == "text", let text = part["text"] as? String, !text.isEmpty {
                                hasText = true
                                collected += text
                                await onText(text)
                            }
                        }
                    }
                }
                return (hasText, collected)
            }
            do {
                let result = try await withTaskCancellationHandler {
                    try await reader.value
                } onCancel: {
                    cancel()
                }
                try Task.checkCancellation()
                guard result.hasText else { throw Failure.empty }
                if let sample = measureUsage(rawInputText: rawInputText, outputText: result.outputText) {
                    await onUsage?(sample)
                }
            } catch {
                // 若取消发生在生成中途，尝试从框架或估算补记已有输出消耗。
                if let result = try? await reader.value, !result.outputText.isEmpty,
                   let sample = measureUsage(rawInputText: rawInputText, outputText: result.outputText) {
                    await onUsage?(sample)
                }
                throw error
            }
        }

        private func measureUsage(rawInputText: String, outputText: String) -> LocalTokenUsageSample? {
            if let info = litert_lm_conversation_get_benchmark_info(handle) {
                defer { litert_lm_benchmark_info_delete(info) }
                let prefillTurns = Int(litert_lm_benchmark_info_get_num_prefill_turns(info))
                let decodeTurns = Int(litert_lm_benchmark_info_get_num_decode_turns(info))
                let prefill = (0..<max(0, prefillTurns)).reduce(0) {
                    $0 + max(0, Int(litert_lm_benchmark_info_get_prefill_token_count_at(info, Int32($1))))
                }
                let decode = (0..<max(0, decodeTurns)).reduce(0) {
                    $0 + max(0, Int(litert_lm_benchmark_info_get_decode_token_count_at(info, Int32($1))))
                }
                if prefill > 0 || decode > 0 {
                    return LocalTokenUsageSample(inputTokens: prefill, outputTokens: decode, isEstimated: false)
                }
            }

            func tokenizeCount(_ text: String) -> Int? {
                guard !text.isEmpty, let res = litert_lm_engine_tokenize(engine.handle, text) else { return nil }
                defer { litert_lm_tokenize_result_delete(res) }
                return Int(litert_lm_tokenize_result_get_num_tokens(res))
            }

            let kvTotal = Int(litert_lm_conversation_get_token_count(handle))
            if kvTotal > 0, let outputCount = tokenizeCount(outputText), kvTotal >= outputCount {
                return LocalTokenUsageSample(
                    inputTokens: kvTotal - outputCount, outputTokens: outputCount, isEstimated: false
                )
            }
            if let inputCount = tokenizeCount(rawInputText), let outputCount = tokenizeCount(outputText) {
                return LocalTokenUsageSample(inputTokens: inputCount, outputTokens: outputCount, isEstimated: true)
            }
            let estimated = LocalTokenEstimator.estimateSample(inputText: rawInputText, outputText: outputText)
            return estimated.totalTokens > 0 ? estimated : nil
        }

        private func start(message: String, maximumTokens: Int) throws -> AsyncThrowingStream<String, Error> {
            guard let options = litert_lm_conversation_optional_args_create() else { throw Failure.prompt }
            defer { litert_lm_conversation_optional_args_delete(options) }
            litert_lm_conversation_optional_args_set_max_output_tokens(options, Int32(maximumTokens))
            let (stream, continuation) = AsyncThrowingStream<String, Error>.makeStream()
            let context = Unmanaged.passRetained(CallbackContext(continuation))
            let status = litert_lm_conversation_send_message_stream(
                handle, message, nil, options, Self.callback, context.toOpaque()
            )
            guard status == 0 else {
                context.release()
                let detail = Self.lastErrorMessage()
                LiteRTInference.log.error("send_message_stream status=\(status) error=\(detail ?? "nil", privacy: .public)")
                throw Failure.response(detail)
            }
            return stream
        }

        private static func lastErrorMessage() -> String? {
            guard let message = litert_lm_get_last_error_message() else { return nil }
            let text = String(cString: message).trimmingCharacters(in: .whitespacesAndNewlines)
            return text.isEmpty ? nil : text
        }

        private static let callback: LiteRtLmStreamCallback = { data, chunk in
            guard let data, let chunk else { return }
            let owned = Unmanaged<CallbackContext>.fromOpaque(data)
            let context = owned.takeUnretainedValue()
            if let error = litert_lm_stream_chunk_get_error(chunk) {
                let detail = String(cString: error)
                LiteRTInference.log.error("stream chunk error: \(detail, privacy: .public)")
                context.continuation.finish(throwing: Failure.response(detail))
                owned.release()
                return
            }
            if let text = litert_lm_stream_chunk_get_text(chunk) {
                context.continuation.yield(String(cString: text))
            }
            if litert_lm_stream_chunk_is_final(chunk) {
                context.continuation.finish()
                owned.release()
            }
        }
    }

    private final class CallbackContext {
        let continuation: AsyncThrowingStream<String, Error>.Continuation

        init(_ continuation: AsyncThrowingStream<String, Error>.Continuation) {
            self.continuation = continuation
        }
    }
}
