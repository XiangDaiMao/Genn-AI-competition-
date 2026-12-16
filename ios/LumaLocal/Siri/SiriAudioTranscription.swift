import Foundation
import Speech

enum SiriAudioImportError: LocalizedError {
    case unsupported, unauthorized, unavailable, emptyTranscript, timedOut

    var errorDescription: String? {
        switch self {
        case .unsupported: "暂不支持此音频格式或音频文件过大。"
        case .unauthorized: "请在系统设置允许臻 AI 使用语音识别。"
        case .unavailable: "语音识别服务当前不可用。"
        case .emptyTranscript: "音频没有识别出清晰的文字。"
        case .timedOut: "语音转文字超时，请尝试较短的音频。"
        }
    }
}

/// Recognition callbacks can arrive from different threads and may report final + error;
/// the continuation must be resumed exactly once.
private final class SiriRecognitionLatch: @unchecked Sendable {
    private let lock = NSLock()
    private var finished = false

    func finish(_ result: Result<String, any Error>,
                continuation: CheckedContinuation<String, any Error>) {
        lock.lock()
        let shouldResume = !finished
        finished = true
        lock.unlock()
        if shouldResume { continuation.resume(with: result) }
    }
}

/// Import an explicitly supplied audio attachment and send its *transcript*.
/// The original recording is not silently placed in chat.json or uploaded to the AI provider.
@MainActor
enum SiriAudioTranscription {
    static func allowedExtension(_ filename: String) -> String? {
        let ext = (filename as NSString).pathExtension.lowercased()
        return ["m4a", "wav", "caf", "mp3", "aac", "aiff", "aif"].contains(ext) ? ext : nil
    }

    nonisolated private static func requestSpeechAuthorization() async -> SFSpeechRecognizerAuthorizationStatus {
        await withCheckedContinuation { continuation in
            SFSpeechRecognizer.requestAuthorization { value in
                continuation.resume(returning: value)
            }
        }
    }

    nonisolated private static func startRecognitionTask(
        recognizer: SFSpeechRecognizer,
        request: SFSpeechURLRecognitionRequest,
        latch: SiriRecognitionLatch,
        continuation: CheckedContinuation<String, any Error>
    ) {
        _ = recognizer.recognitionTask(with: request) { result, error in
            if let error {
                latch.finish(.failure(error), continuation: continuation)
            } else if let result, result.isFinal {
                latch.finish(.success(result.bestTranscription.formattedString),
                             continuation: continuation)
            }
        }
    }

    static func transcribe(_ data: Data, filename: String) async throws -> String {
        guard !data.isEmpty, data.count <= 15 * 1024 * 1024,
              let ext = allowedExtension(filename) else {
            throw SiriAudioImportError.unsupported
        }
        let permission = await requestSpeechAuthorization()
        guard permission == .authorized else { throw SiriAudioImportError.unauthorized }
        let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "zh-CN"))
            ?? SFSpeechRecognizer(locale: .current)
        guard let recognizer, recognizer.isAvailable else { throw SiriAudioImportError.unavailable }

        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("genn-siri-\(UUID().uuidString).\(ext)")
        try data.write(to: url, options: [.atomic, .completeFileProtectionUnlessOpen])
        defer { try? FileManager.default.removeItem(at: url) }
        let request = SFSpeechURLRecognitionRequest(url: url)
        request.shouldReportPartialResults = false
        let transcript = try await withCheckedThrowingContinuation {
            (continuation: CheckedContinuation<String, any Error>) in
            let latch = SiriRecognitionLatch()
            startRecognitionTask(recognizer: recognizer, request: request,
                                 latch: latch, continuation: continuation)
            Task {
                try? await Task.sleep(for: .seconds(45))
                latch.finish(.failure(SiriAudioImportError.timedOut), continuation: continuation)
            }
        }
        let cleaned = transcript.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else { throw SiriAudioImportError.emptyTranscript }
        return String(cleaned.prefix(4000))
    }
}
