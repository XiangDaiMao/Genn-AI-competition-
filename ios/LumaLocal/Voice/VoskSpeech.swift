import Foundation
import VoskC

actor VoskSpeech: LiveSpeechDecoder {
    let directory: URL
    private var state: State?
    private var endpointText: String?

    init(directory: URL) { self.directory = directory }

    func prepare(sampleRate: Int32) throws {
        state = try State(directory: directory, sampleRate: sampleRate)
        endpointText = nil
    }

    func accept(_ samples: [Float], sampleRate: Int32) throws -> (text: String, endpoint: Bool) {
        try Task.checkCancellation()
        guard let state else { throw OfflineSpeech.Failure.recognizer }
        let pcm = samples.map { sample -> Int16 in
            guard sample.isFinite else { return 0 }
            return Int16(max(-32768, min(32767, sample * 32768)))
        }
        let status = pcm.withUnsafeBufferPointer {
            vosk_recognizer_accept_waveform_s(state.recognizer, $0.baseAddress, Int32($0.count))
        }
        guard status >= 0 else { throw OfflineSpeech.Failure.invalidAudio }
        if status > 0 {
            let text = Self.text(vosk_recognizer_result(state.recognizer), key: "text")
            if !text.isEmpty {
                endpointText = text
                return (text, true)
            }
        }
        return (Self.text(vosk_recognizer_partial_result(state.recognizer), key: "partial"), false)
    }

    func finish(sampleRate: Int32) throws -> String {
        guard let state else { throw OfflineSpeech.Failure.recognizer }
        defer { self.state = nil }
        return endpointText ?? Self.text(vosk_recognizer_final_result(state.recognizer), key: "text")
    }

    private static func text(_ raw: UnsafePointer<CChar>?, key: String) -> String {
        guard let raw, let object = try? JSONSerialization.jsonObject(with: Data(String(cString: raw).utf8)),
              let fields = object as? [String: Any], let text = fields[key] as? String else { return "" }
        return text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private final class State {
        let model: OpaquePointer
        let recognizer: OpaquePointer

        init(directory: URL, sampleRate: Int32) throws {
            guard let model = vosk_model_new(directory.path) else { throw OfflineSpeech.Failure.recognizer }
            guard let recognizer = vosk_recognizer_new(model, Float(sampleRate)) else {
                vosk_model_free(model)
                throw OfflineSpeech.Failure.recognizer
            }
            self.model = model
            self.recognizer = recognizer
        }

        deinit {
            vosk_recognizer_free(recognizer)
            vosk_model_free(model)
        }
    }
}
