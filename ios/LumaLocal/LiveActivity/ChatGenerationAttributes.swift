import ActivityKit
import Foundation

enum ChatGenerationPhase: String, Codable, Hashable, Sendable {
    case preparing, generating, writing, ready, stopped, failed, stale

    func title(chinese: Bool) -> String {
        switch self {
        case .preparing: chinese ? "正在准备模型" : "Preparing the model"
        case .generating: chinese ? "正在生成回复" : "Generating reply"
        case .writing: chinese ? "正在整理回复" : "Writing reply"
        case .ready: chinese ? "回复已完成" : "Reply ready"
        case .stopped: chinese ? "生成已停止" : "Generation stopped"
        case .failed: chinese ? "生成未完成" : "Reply incomplete"
        case .stale: chinese ? "等待进度更新" : "Waiting for an update"
        }
    }

    var symbol: String {
        switch self {
        case .preparing: "hourglass"
        case .generating: "waveform.and.magnifyingglass"
        case .writing: "text.bubble.fill"
        case .ready: "checkmark.circle.fill"
        case .stopped: "stop.circle.fill"
        case .failed, .stale: "exclamationmark.triangle.fill"
        }
    }

    func shortTitle(chinese: Bool) -> String {
        switch self {
        case .preparing: chinese ? "准备中" : "Prep"
        case .generating: chinese ? "思考中" : "Think"
        case .writing: chinese ? "输出中" : "Write"
        case .ready: chinese ? "已完成" : "Done"
        case .stopped: chinese ? "已停止" : "Stop"
        case .failed, .stale: chinese ? "待续" : "Wait"
        }
    }
}

struct ChatGenerationAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable, Sendable {
        let phase: ChatGenerationPhase
        /// Actual number of generated characters, not a fabricated percentage.
        var generatedCharacters: Int = 0
        var startedAt: Date = Date()
    }

    let attempt: UUID
    let conversation: UUID
    let chinese: Bool

    var url: URL? {
        URL(string: "genn-ai://chat/\(conversation.uuidString)")
    }

    static func conversationID(from url: URL) -> UUID? {
        guard url.scheme == "genn-ai", url.host == "chat", url.user == nil, url.password == nil,
              url.port == nil, url.query == nil, url.fragment == nil,
              url.pathComponents.count == 2 else { return nil }
        return UUID(uuidString: url.lastPathComponent)
    }
}

/// Current AI voice conversation. Unlike the system CallKit status, this Live
/// Activity shows the latest recognized user utterance and assistant reply.
/// The current file-based Speech pipeline produces text after an utterance ends.
enum VoiceCallLivePhase: String, Codable, Hashable, Sendable {
    case connecting, listening, recognizing, responding, speaking, muted, paused, ended, failed

    func title(chinese: Bool) -> String {
        switch self {
        case .connecting: chinese ? "正在建立通话" : "Connecting call"
        case .listening: chinese ? "正在聆听" : "Listening"
        case .recognizing: chinese ? "正在识别你的话" : "Recognizing speech"
        case .responding: chinese ? "AI 正在回复" : "AI is responding"
        case .speaking: chinese ? "AI 正在说话" : "AI is speaking"
        case .muted: chinese ? "麦克风已静音" : "Microphone muted"
        case .paused: chinese ? "聆听已暂停" : "Listening paused"
        case .ended: chinese ? "通话已结束" : "Call ended"
        case .failed: chinese ? "通话已中断" : "Call interrupted"
        }
    }

    var symbol: String {
        switch self {
        case .connecting: "phone.arrow.up.right.fill"
        case .listening: "mic.fill"
        case .recognizing: "waveform"
        case .responding: "sparkles"
        case .speaking: "speaker.wave.2.fill"
        case .muted: "mic.slash.fill"
        case .paused: "pause.fill"
        case .ended: "phone.down.fill"
        case .failed: "exclamationmark.triangle.fill"
        }
    }

    func shortTitle(chinese: Bool) -> String {
        switch self {
        case .connecting: chinese ? "连线中" : "Connecting"
        case .listening: chinese ? "聆听中" : "Listening"
        case .recognizing: chinese ? "识别中" : "Recognizing"
        case .responding: chinese ? "思考中" : "Thinking"
        case .speaking: chinese ? "播报中" : "Speaking"
        case .muted: chinese ? "已静音" : "Muted"
        case .paused: chinese ? "已暂停" : "Paused"
        case .ended: chinese ? "已挂断" : "Ended"
        case .failed: chinese ? "已中断" : "Failed"
        }
    }

    var waveformHeights: [Double] {
        switch self {
        case .listening: [0.42, 0.92, 0.68, 1.0, 0.55]
        case .recognizing: [0.65, 0.85, 1.0, 0.78, 0.60]
        case .responding: [0.35, 0.62, 0.88, 0.62, 0.35]
        case .speaking: [0.55, 1.0, 0.76, 0.95, 0.48]
        case .connecting: [0.28, 0.48, 0.68, 0.48, 0.28]
        case .muted, .paused, .ended, .failed: [0.22, 0.22, 0.22, 0.22, 0.22]
        }
    }
}

struct VoiceCallLiveAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable, Sendable {
        var phase: VoiceCallLivePhase
        /// Latest *actual* transcription from Speech engine, not an inferred or fabricated transcript.
        var lastUserUtterance: String = ""
        var lastAssistantReply: String = ""
        var startedAt: Date = Date()
        var turnCount: Int = 0
    }

    let call: UUID
    let conversation: UUID
    let personaName: String
    let chinese: Bool

    var personaInitial: String {
        let trimmed = personaName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let first = trimmed.first else { return "AI" }
        return String(first).uppercased()
    }

    /// Reuse the existing checked chat deep link to return to the conversation.
    var url: URL? { URL(string: "genn-ai://chat/\(conversation.uuidString)") }

    /// ActivityKit has a 4KB cap; cap output to keep it readable in the island.
    static func excerpt(_ text: String, limit: Int = 220) -> String {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return String(trimmed.prefix(max(0, limit)))
    }
}
