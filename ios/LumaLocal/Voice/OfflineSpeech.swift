import AVFoundation
import Foundation
import SherpaOnnxC

protocol LiveSpeechDecoder: Actor {
    func prepare(sampleRate: Int32) throws
    func accept(_ samples: [Float], sampleRate: Int32) throws -> (text: String, endpoint: Bool)
    func finish(sampleRate: Int32) throws -> String
}

enum OfflineSpeech {
    enum Failure: LocalizedError {
        case missingModel(String), lfsPointer(String), recognizer, invalidAudio, noAudioInput

        var errorDescription: String? {
            switch self {
            case let .missingModel(file): "内置中文语音识别模型文件缺失或无法读取：\(file)。"
            case let .lfsPointer(file): "内置中文语音识别模型未完整打包：\(file)。请更新应用。"
            case .recognizer: "无法初始化本机语音识别。"
            case .invalidAudio: "无法读取本次录音。"
            case .noAudioInput: "没有收到麦克风音频。请检查当前的麦克风或蓝牙音频输入后再试。"
            }
        }
    }

    actor Live: LiveSpeechDecoder {
        private var utterance: Utterance?

        func prepare(sampleRate: Int32) throws {
            utterance = try Utterance(bundle: .main)
        }

        func accept(_ samples: [Float], sampleRate: Int32) throws -> (text: String, endpoint: Bool) {
            try Task.checkCancellation()
            guard let utterance else { throw Failure.recognizer }
            samples.withUnsafeBufferPointer { utterance.accept($0, sampleRate: sampleRate) }
            return (try utterance.text(), utterance.endpoint)
        }

        func finish(sampleRate: Int32) throws -> String {
            guard let utterance else { throw Failure.recognizer }
            defer { self.utterance = nil }
            return try utterance.finish(sampleRate: sampleRate)
        }
    }

    private final class Utterance {
        let recognizer: OpaquePointer
        let stream: OpaquePointer

        init(bundle: Bundle) throws {
            guard let folder = bundle.resourceURL?.appending(path: "x-asr-480ms") else {
                throw Failure.missingModel("x-asr-480ms")
            }
            try OfflineSpeech.validateModelFiles(in: folder)
            let model = try OfflineSpeech.makeRecognizer(folder: folder)
            guard let input = SherpaOnnxCreateOnlineStream(model) else {
                SherpaOnnxDestroyOnlineRecognizer(model)
                throw Failure.recognizer
            }
            recognizer = model
            stream = input
        }

        deinit {
            SherpaOnnxDestroyOnlineStream(stream)
            SherpaOnnxDestroyOnlineRecognizer(recognizer)
        }

        var endpoint: Bool { SherpaOnnxOnlineStreamIsEndpoint(recognizer, stream) != 0 }

        func accept(_ samples: UnsafeBufferPointer<Float>, sampleRate: Int32) {
            guard !samples.isEmpty else { return }
            SherpaOnnxOnlineStreamAcceptWaveform(stream, sampleRate, samples.baseAddress, Int32(samples.count))
            decodeReadyFrames()
        }

        func finish(sampleRate: Int32) throws -> String {
            let silence = [Float](repeating: 0, count: Int(sampleRate))
            silence.withUnsafeBufferPointer { accept($0, sampleRate: sampleRate) }
            SherpaOnnxOnlineStreamInputFinished(stream)
            decodeReadyFrames()
            try Task.checkCancellation()
            return try text()
        }

        private func decodeReadyFrames() {
            while SherpaOnnxIsOnlineStreamReady(recognizer, stream) != 0 && !Task.isCancelled {
                SherpaOnnxDecodeOnlineStream(recognizer, stream)
            }
        }

        func text() throws -> String {
            guard let result = SherpaOnnxGetOnlineStreamResult(recognizer, stream) else {
                throw Failure.recognizer
            }
            defer { SherpaOnnxDestroyOnlineRecognizerResult(result) }
            guard let text = result.pointee.text else { return "" }
            return String(cString: text).trimmingCharacters(in: .whitespacesAndNewlines)
        }
    }

    static func transcribeAudioFile(at url: URL, bundle: Bundle = .main) throws -> String {
        let audioFile = try AVAudioFile(forReading: url)
        let processingFormat = audioFile.processingFormat
        let sampleRate = Int32(processingFormat.sampleRate.rounded())
        guard sampleRate > 0 else { throw Failure.invalidAudio }
        let totalFrames = AVAudioFrameCount(audioFile.length)
        guard totalFrames > 0,
              let format = AVAudioFormat(
                  commonFormat: .pcmFormatFloat32,
                  sampleRate: processingFormat.sampleRate,
                  channels: 1,
                  interleaved: false
              ),
              let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: min(totalFrames, 32_768)) else {
            throw Failure.invalidAudio
        }
        let utterance = try Utterance(bundle: bundle)
        while audioFile.framePosition < audioFile.length {
            try Task.checkCancellation()
            try audioFile.read(into: buffer)
            let count = Int(buffer.frameLength)
            guard count > 0, let channel = buffer.floatChannelData?[0] else { break }
            let ptr = UnsafeBufferPointer(start: channel, count: count)
            utterance.accept(ptr, sampleRate: sampleRate)
        }
        return try utterance.finish(sampleRate: sampleRate)
    }

    /// 只读模型体检：入口按钮与通话启动前共用，避免把「模型缺失 / LFS 指针」
    /// 变成运行时崩溃。
    enum ModelStatus: Equatable {
        case present
        case missing(String)
        case lfsPointer(String)
    }

    static func modelStatus(bundle: Bundle) -> ModelStatus {
        guard let folder = bundle.resourceURL?.appending(path: "x-asr-480ms") else {
            return .missing("x-asr-480ms")
        }
        do {
            try validateModelFiles(in: folder)
            return .present
        } catch let failure as Failure {
            switch failure {
            case let .missingModel(name): return .missing(name)
            case let .lfsPointer(name): return .lfsPointer(name)
            default: return .missing("x-asr-480ms")
            }
        } catch {
            return .missing("x-asr-480ms")
        }
    }

    static func validateModelFiles(in folder: URL) throws {
        let pointerHeader = Data("version https://git-lfs.github.com/spec/v1".utf8)
        for name in ["encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt"] {
            let file = folder.appending(path: name)
            let properties = try? file.resourceValues(forKeys: [.isRegularFileKey])
            guard properties?.isRegularFile == true,
                  let handle = try? FileHandle(forReadingFrom: file) else {
                throw Failure.missingModel(name)
            }
            defer { try? handle.close() }
            guard let prefix = try? handle.read(upToCount: pointerHeader.count), !prefix.isEmpty else {
                throw Failure.missingModel(name)
            }
            if prefix == pointerHeader { throw Failure.lfsPointer(name) }
        }
    }

    private static func makeRecognizer(folder: URL) throws -> OpaquePointer {
        let encoder = folder.appending(path: "encoder.int8.onnx").path
        let decoder = folder.appending(path: "decoder.onnx").path
        let joiner = folder.appending(path: "joiner.int8.onnx").path
        let tokens = folder.appending(path: "tokens.txt").path
        let recognizer = encoder.withCString { encoderPath in
            decoder.withCString { decoderPath in
                joiner.withCString { joinerPath in
                    tokens.withCString { tokensPath in
                        "zipformer2".withCString { modelType in
                            "greedy_search".withCString { decodingMethod in
                                var config = SherpaOnnxOnlineRecognizerConfig()
                                config.feat_config.sample_rate = 16_000
                                config.feat_config.feature_dim = 80
                                config.model_config.transducer.encoder = encoderPath
                                config.model_config.transducer.decoder = decoderPath
                                config.model_config.transducer.joiner = joinerPath
                                config.model_config.tokens = tokensPath
                                config.model_config.model_type = modelType
                                config.model_config.num_threads = 2
                                config.decoding_method = decodingMethod
                                config.enable_endpoint = 1
                                config.rule1_min_trailing_silence = 2.4
                                config.rule2_min_trailing_silence = 1.2
                                config.rule3_min_utterance_length = 20
                                return SherpaOnnxCreateOnlineRecognizer(&config)
                            }
                        }
                    }
                }
            }
        }
        guard let recognizer else { throw Failure.recognizer }
        return recognizer
    }
}
