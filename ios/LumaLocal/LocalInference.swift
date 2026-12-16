import Foundation
#if canImport(FoundationModels)
import FoundationModels
#endif
#if os(iOS)
import llama
import os
#endif

actor LocalInference {
    enum Failure: LocalizedError {
        case unavailable, loadModel, memory, context, promptTooLong, decoding, empty

        var errorDescription: String? {
            switch self {
            case .unavailable: "当前平台没有本地推理引擎。"
            case .loadModel: "无法加载模型。请检查文件是否完整、模型架构是否受支持。"
            case .memory: "本机可用内存不足，请尝试更小的量化模型。"
            case .context: "无法初始化模型上下文。请尝试更小的模型。"
            case .promptTooLong: "当前对话超过模型上下文限制，请开启新对话。"
            case .decoding: "本地模型生成失败。"
            case .empty: "本地模型没有返回可显示的文字。"
            }
        }
    }

    #if os(iOS)
    private var preparedModel: Model?
    private var running = false
    #endif

    func prepare(modelURL: URL) throws {
        #if os(iOS)
        try Task.checkCancellation()
        guard !running, preparedModel?.url != modelURL else { return }
        preparedModel = nil
        let model = try Model(url: modelURL)
        try Task.checkCancellation()
        preparedModel = model
        #else
        throw Failure.unavailable
        #endif
    }

    func discardPreparedModel() {
        #if os(iOS)
        preparedModel = nil
        #endif
    }

    /// 本地 GGUF 推理。
    ///
    /// - Parameters:
    ///   - settings: 模型专属采样/上下文参数（`LocalModel.effectiveGeneration`）。
    ///     温度 / topP / topK 直接映射到 llama.cpp 采样链，`contextTokens` 决定 n_ctx。
    ///   - maximumTokens: 调用方显式指定的输出上限（快捷回复 300、朋友圈/悄悄话等）；
    ///     nil 时使用 `settings.maxTokens`。
    func stream(
        modelURL: URL,
        persona: Persona,
        messages: [ChatMessage],
        settings: LocalGenerationSettings,
        maximumTokens: Int? = nil,
        systemPrompt: String? = nil,
        onReady: (@MainActor @Sendable () -> Void)? = nil,
        onUsage: (@MainActor @Sendable (LocalTokenUsageSample) -> Void)? = nil,
        onText: @MainActor @Sendable (String) -> Void
    ) async throws {
        #if os(iOS)
        // Streaming callbacks suspend the actor. Wait for a cancelled summary to release its context and weights.
        while running { try await Task.sleep(for: .milliseconds(50)) }
        try Task.checkCancellation()
        running = true
        defer { running = false }
        let settings = settings.sanitized()
        let prepared = preparedModel?.url == modelURL ? preparedModel : nil
        preparedModel = nil
        let weights = try prepared ?? Model(url: modelURL)
        let model = weights.handle
        defer { withExtendedLifetime(weights) {} }
        try Task.checkCancellation()

        guard let vocab = llama_model_get_vocab(model) else { throw Failure.loadModel }
        // 先按模型上下文裁剪历史，再套 chat template：长会话不再直接报 promptTooLong。
        // 系统提示词也占用同一份上下文，从字符预算里预留（对齐 Android trimSeedMessages
        // 的预算思路 + P1-4「system 预算固定预留」）。
        let system = systemPrompt ?? persona.systemPrompt
        let trimmed = ContextWindow.trim(messages, maxContextTokens: settings.contextTokens,
                                         reservedSystemChars: system.count)
        let prompt = makePrompt(model: model, persona: persona, messages: trimmed, systemPrompt: systemPrompt)
        var tokens = try tokenize(prompt, vocab: vocab)
        // 上下文上限：模型自身训练上下文与每个模型设置里的上限取较小值。
        let trainedContext = Int(llama_model_n_ctx_train(model))
        let contextSize = trainedContext > 0
            ? min(settings.contextTokens, trainedContext) : settings.contextTokens
        // 显式 maximumTokens 优先（快捷回复等旁路生成），否则用模型设置里的 maxTokens。
        let requestedOutput = maximumTokens ?? settings.maxTokens
        let maxOutput = min(requestedOutput, contextSize - tokens.count)
        guard maxOutput > 0 else { throw Failure.promptTooLong }

        let batchSize = 256
        var params = llama_context_default_params()
        params.n_ctx = UInt32(contextSize)
        params.n_batch = UInt32(batchSize)
        params.n_ubatch = UInt32(batchSize)
        params.n_threads = Int32(min(4, ProcessInfo.processInfo.activeProcessorCount))
        params.n_threads_batch = params.n_threads
        guard let context = llama_init_from_model(model, params) else { throw Failure.context }
        defer { llama_free(context) }
        guard let sampler = llama_sampler_chain_init(llama_sampler_chain_default_params()) else {
            throw Failure.context
        }
        defer { llama_sampler_free(sampler) }
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.15, 0, 0))
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(Int32(settings.topK)))
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(Float(settings.topP), 1))
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(Float(settings.temperature)))
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED))

        var prefilledTokens = 0
        var outputTokens = 0
        do {
            await onReady?()
            for offset in stride(from: 0, to: tokens.count, by: batchSize) {
                try Task.checkCancellation()
                let count = min(batchSize, tokens.count - offset)
                let status = tokens.withUnsafeMutableBufferPointer {
                    llama_decode(context, llama_batch_get_one($0.baseAddress! + offset, Int32(count)))
                }
                guard status == 0 else { throw Failure.decoding }
                prefilledTokens += count
            }

            var pending: [UInt8] = []
            var producedText = false
            for _ in 0..<maxOutput {
                try Task.checkCancellation()
                var token = llama_sampler_sample(sampler, context, -1)
                if llama_vocab_is_eog(vocab, token) { break }
                outputTokens += 1
                pending.append(contentsOf: try bytes(for: token, vocab: vocab))
                if let chunk = String(bytes: pending, encoding: .utf8), !chunk.isEmpty {
                    await onText(chunk)
                    producedText = true
                    pending.removeAll(keepingCapacity: true)
                }
                guard llama_decode(context, llama_batch_get_one(&token, 1)) == 0 else {
                    throw Failure.decoding
                }
            }
            if !pending.isEmpty {
                await onText(String(decoding: pending, as: UTF8.self))
                producedText = true
            }
            try Task.checkCancellation()
            guard producedText else { throw Failure.empty }
            if prefilledTokens > 0 || outputTokens > 0 {
                await onUsage?(LocalTokenUsageSample(
                    inputTokens: prefilledTokens, outputTokens: outputTokens, isEstimated: false
                ))
            }
        } catch {
            if prefilledTokens > 0 || outputTokens > 0 {
                await onUsage?(LocalTokenUsageSample(
                    inputTokens: prefilledTokens, outputTokens: outputTokens, isEstimated: false
                ))
            }
            throw error
        }
        #else
        throw Failure.unavailable
        #endif
    }

    #if os(iOS)
    private static let backend: Void = llama_backend_init()

    private final class Model {
        let url: URL
        let handle: OpaquePointer

        init(url: URL) throws {
            self.url = url
            let memory = os_proc_available_memory()
            let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            if memory > 0 && size > max(0, memory - 256 * 1024 * 1024) { throw Failure.memory }
            _ = LocalInference.backend
            var params = llama_model_default_params()
            params.n_gpu_layers = 0
            guard let handle = llama_model_load_from_file(url.path, params) else { throw Failure.loadModel }
            self.handle = handle
        }

        deinit { llama_model_free(handle) }
    }

    private func makePrompt(model: OpaquePointer, persona: Persona, messages: [ChatMessage],
                            systemPrompt: String? = nil) -> String {
        let turns = [("system", systemPrompt ?? persona.systemPrompt)] + messages
            .drop(while: { $0.role == .assistant })
            .map { ($0.role.rawValue, $0.text) }
        let fallback = turns.map { "\($0.0): \($0.1)" }.joined(separator: "\n") + "\nassistant:"
        guard let template = llama_model_chat_template(model, nil) else { return fallback }

        let strings = turns.map { (strdup($0.0), strdup($0.1)) }
        defer { strings.forEach { free($0.0); free($0.1) } }
        guard strings.allSatisfy({ $0.0 != nil && $0.1 != nil }) else { return fallback }
        let chat = strings.map {
            llama_chat_message(role: UnsafePointer($0.0), content: UnsafePointer($0.1))
        }
        let size = llama_chat_apply_template(template, chat, chat.count, true, nil, 0)
        guard size > 0 else { return fallback }
        var buffer = [CChar](repeating: 0, count: Int(size) + 1)
        let written = llama_chat_apply_template(template, chat, chat.count, true, &buffer, Int32(buffer.count))
        guard written == size else { return fallback }
        return String(decoding: buffer.prefix(Int(written)).map { UInt8(bitPattern: $0) }, as: UTF8.self)
    }

    private func tokenize(_ prompt: String, vocab: OpaquePointer) throws -> [llama_token] {
        guard let size = Int32(exactly: prompt.utf8.count) else { throw Failure.promptTooLong }
        // llama_tokenize 在缓冲区不足时返回「所需 token 数的负值」；先问长度再分配，
        // 因此不再限制 2048 token（自定义上下文可达 32768）。
        let required = llama_tokenize(vocab, prompt, size, nil, 0, true, true)
        guard required < 0 else { throw Failure.decoding }
        var tokens = [llama_token](repeating: 0, count: Int(-required))
        let count = llama_tokenize(vocab, prompt, size, &tokens, -required, true, true)
        guard count > 0 else { throw Failure.decoding }
        return Array(tokens.prefix(Int(count)))
    }

    private func bytes(for token: llama_token, vocab: OpaquePointer) throws -> [UInt8] {
        var buffer = [CChar](repeating: 0, count: 32)
        var size = llama_token_to_piece(vocab, token, &buffer, Int32(buffer.count), 0, false)
        if size < 0 {
            guard size >= -4096 else { throw Failure.decoding }
            buffer = [CChar](repeating: 0, count: Int(-size))
            size = llama_token_to_piece(vocab, token, &buffer, Int32(buffer.count), 0, false)
        }
        guard size >= 0 else { throw Failure.decoding }
        return buffer.prefix(Int(size)).map { UInt8(bitPattern: $0) }
    }
    #endif
}


/// The system model shares the chat pipeline and runs entirely on the device.
enum AppleIntelligenceChat {
    struct Failure: LocalizedError {
        let message: String
        var errorDescription: String? { message }
    }

    static func checkAvailability() throws {
        #if canImport(FoundationModels)
        if #available(iOS 26.0, macOS 26.0, *) {
            switch SystemLanguageModel.default.availability {
            case .available:
                return
            case .unavailable(.deviceNotEligible):
                throw Failure(message: "此设备不支持 Apple 智能。请切换回复来源。")
            case .unavailable(.appleIntelligenceNotEnabled):
                throw Failure(message: "请在系统设置中启用 Apple 智能，或切换回复来源。")
            case .unavailable(.modelNotReady):
                throw Failure(message: "Apple 智能模型尚未就绪。请等系统下载完成后重试。")
            case .unavailable:
                break
            @unknown default:
                break
            }
        }
        #endif
        throw Failure(message: "当前系统无法使用 Apple 智能。请切换回复来源。")
    }

    static func stream(
        messages: [ChatMessage],
        instructions: String,
        maximumTokens: Int?,
        onText: @MainActor @Sendable (String) -> Void
    ) async throws {
        try checkAvailability()
        #if canImport(FoundationModels)
        if #available(iOS 26.0, macOS 26.0, *) {
            let history = ChatHistory.forRequest(messages, cloud: false).suffix(12)
            guard let latest = history.last, latest.role == .user else {
                throw Failure(message: "请先输入要发送的消息。")
            }
            var entries: [Transcript.Entry] = [
                .instructions(.init(segments: [.text(.init(content: instructions))], toolDefinitions: []))
            ]
            for message in history.dropLast().drop(while: { $0.role == .assistant }) {
                let segments: [Transcript.Segment] = [.text(.init(content: message.text))]
                switch message.role {
                case .user: entries.append(.prompt(.init(segments: segments)))
                case .assistant: entries.append(.response(.init(assetIDs: [], segments: segments)))
                }
            }
            let session = LanguageModelSession(transcript: Transcript(entries: entries))
            let options = GenerationOptions(maximumResponseTokens: maximumTokens ?? 512)
            let responses = session.streamResponse(to: latest.text, options: options)
            var previous = ""
            do {
                for try await snapshot in responses {
                    try Task.checkCancellation()
                    let current = snapshot.content
                    guard current.utf8.starts(with: previous.utf8) else {
                        throw Failure(message: "Apple 智能回复中断，请重试。")
                    }
                    let start = current.utf8.index(current.utf8.startIndex, offsetBy: previous.utf8.count)
                    let chunk = String(decoding: current.utf8[start...], as: UTF8.self)
                    previous = current
                    if !chunk.isEmpty { await onText(chunk) }
                }
                try Task.checkCancellation()
            } catch LanguageModelSession.GenerationError.exceededContextWindowSize {
                throw Failure(message: "对话内容超过 Apple 智能的上下文限制。请缩短内容或切换模型。")
            } catch LanguageModelSession.GenerationError.unsupportedLanguageOrLocale {
                throw Failure(message: "Apple 智能暂不支持本次对话使用的语言。请切换模型。")
            }
        }
        #endif
    }
}
