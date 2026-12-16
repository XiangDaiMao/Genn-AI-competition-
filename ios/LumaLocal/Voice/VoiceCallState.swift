import Foundation

// 语音通话的单一状态机与全部失败原因。
// 本文件只依赖 Foundation，可由 ios/scripts/verify.sh 用 swiftc 直接编译，
// 不引用 AVFoundation / SwiftUI，方便对状态机与所有错误路径做纯逻辑测试。

// MARK: - 前置环境与失败原因

/// 麦克风授权状态（把 AVFoundation 的枚举折叠成纯值，便于测试）。
enum VoicePermission: String, Equatable, Sendable {
    case undetermined, denied, granted
}

/// 所有可能导致「开始」失败的原因。每一条都必须有面向用户的中文提示，
/// 不允许把 Objective-C 异常或裸错误码直接抛给 UI 造成闪退。
enum VoiceCallFailure: Error, Equatable, CustomStringConvertible, Sendable {
    case permissionUndetermined
    case permissionDenied
    case speechPermissionDenied
    case noInputDevice
    case invalidInputFormat
    case audioSession(String)
    case capture(String)
    case speechRecognition(String)
    case engineException(String)
    case modelMissing(String)
    case modelLFSPointer(String)
    case noReplyModel
    case modelBusy
    case emptyTranscript
    case noAudioInput
    case recognizer
    case replyMissing
    case replyFailed(String)
    case ttsFailed
    case systemCallActive
    case audioInterrupted
    case muted
    case backgrounded
    case cancelled
    case hungUp
    case unknown(String)

    var message: String {
        switch self {
        case .permissionUndetermined:
            return "麦克风权限尚未确认，请在系统「设置 › 隐私与安全性 › 麦克风」中允许 Genn AI。"
        case .permissionDenied:
            return "麦克风权限被拒绝，请在系统设置中允许 Genn AI 使用麦克风后再试。"
        case .speechPermissionDenied:
            return "请在系统设置中允许 Genn AI 使用语音识别。"
        case .noInputDevice:
            return "当前没有可用的麦克风输入设备。请连接麦克风、切换音频路线或改用文字输入。"
        case .invalidInputFormat:
            return "音频输入格式不可用（采样率或声道异常），无法开始录音。"
        case let .audioSession(detail):
            return "音频会话启动失败：\(detail)"
        case let .capture(detail):
            return "录音启动失败：\(detail)"
        case let .speechRecognition(detail):
            return detail
        case let .engineException(detail):
            return "音频引擎异常：\(detail)"
        case let .modelMissing(name):
            if name.hasPrefix("iOS 系统") {
                return "当前设备或语言暂不支持\(name)。请在「通话设置」中切换识别语言，或改用文字输入。"
            }
            return "缺少语音识别模型 \(name)，请在「语音模型」中安装后再试。"
        case let .modelLFSPointer(name):
            return "语音识别模型 \(name) 未完整打包（仍是 Git LFS 指针），请更新应用。"
        case .noReplyModel:
            return "尚未为这个角色选择本地回复模型，请在聊天页顶部「更多」或「角色资料」中绑定本地模型。"
        case .modelBusy:
            return "本地模型正在忙，请稍后再试。"
        case .emptyTranscript:
            return "没有听清，请再说一次。"
        case .noAudioInput:
            return "没有收到麦克风音频。请检查当前的麦克风或蓝牙音频输入后再试。"
        case .recognizer:
            return "无法初始化本机语音识别。"
        case .replyMissing:
            return "角色没有生成回复。"
        case let .replyFailed(detail):
            return "角色回复失败：\(detail)"
        case .ttsFailed:
            return "语音播报启动失败，请检查设备音量与音频输出。"
        case .systemCallActive:
            return "角色语音因系统通话停止，请在通话结束后重新开始。"
        case .audioInterrupted:
            return "角色语音被系统中断，请重新开始聆听。"
        case .muted:
            return "麦克风已静音，取消静音后可以继续聆听。"
        case .backgrounded:
            return "系统结束了后台语音通话，请重新开始聆听。"
        case .cancelled:
            return "已取消本次聆听。"
        case .hungUp:
            return "语音通话已挂断。"
        case let .unknown(detail):
            return "语音通话发生未知错误：\(detail)"
        }
    }

    var description: String { message }

    /// 是否是「用户主动结束」而非故障，用于区分状态机的终态。
    var isUserTermination: Bool {
        switch self {
        case .cancelled, .hungUp, .backgrounded, .muted: return true
        default: return false
        }
    }

    /// 把 AVFoundation / sherpa-onnx 的底层错误折叠成可展示的失败原因。
    static func map(_ error: Error) -> VoiceCallFailure {
        if let failure = error as? VoiceCallFailure { return failure }
        let ns = error as NSError
        switch ns.domain {
        case "com.apple.coreaudio.avfaudio":
            return .capture("\(ns.localizedDescription)（code \(ns.code)）")
        case NSURLErrorDomain:
            return .capture(ns.localizedDescription)
        default:
            return .unknown(ns.localizedDescription)
        }
    }
}

/// 启动前必须核验的环境；全部为纯值，便于逐项构造测试。
struct VoiceEnvironment: Equatable, Sendable {
    var permission: VoicePermission = .undetermined
    var inputDeviceCount: Int = 0
    var sampleRate: Double = 0
    var inputChannelCount: Int = 0
    var inputIsFloat32: Bool = false
    var speechModelPresent: Bool = false
    var speechModelIsLFSPointer: Bool = false
    var replyModelPresent: Bool = false
    var language: String = "zh-CN"

    /// 供 UI 展示的模型名。
    var speechModelName: String {
        language == "en-US" ? "iOS 系统英文离线语音识别" : "iOS 系统中文离线语音识别"
    }
}

enum VoiceCallReadiness: Equatable, Sendable {
    case ready
    case unavailable(VoiceCallFailure)

    var reason: String? {
        if case let .unavailable(failure) = self { return failure.message }
        return nil
    }
}

/// 按固定优先级判定入口是否可用。顺序即 UI 上给出的原因优先级。
func voiceCallReadiness(_ environment: VoiceEnvironment, beforeActivation: Bool = false) -> VoiceCallReadiness {
    switch environment.permission {
    case .undetermined:
        if !beforeActivation { return .unavailable(.permissionUndetermined) }
    case .denied: return .unavailable(.permissionDenied)
    case .granted: break
    }
    if !beforeActivation {
        guard environment.inputDeviceCount > 0 else { return .unavailable(.noInputDevice) }
        guard environment.sampleRate > 0, environment.inputChannelCount > 0,
              environment.inputIsFloat32 else { return .unavailable(.invalidInputFormat) }
    }
    guard environment.speechModelPresent else {
        return .unavailable(.modelMissing(environment.speechModelName))
    }
    guard !environment.speechModelIsLFSPointer else {
        return .unavailable(.modelLFSPointer(environment.speechModelName))
    }
    guard environment.replyModelPresent else { return .unavailable(.noReplyModel) }
    return .ready
}

// MARK: - 状态机

enum VoiceCallStage: String, Equatable, Sendable {
    case idle
    case checking
    case preparing
    case listening
    case awaitingReply
    case speaking
    case finished
    case cancelled
    case hungUp
    case backgrounded
    case failed

    var isTerminal: Bool {
        switch self {
        case .idle, .finished, .cancelled, .hungUp, .backgrounded, .failed: return true
        default: return false
        }
    }
}

/// 单一状态机：整个通话只有一个在途任务，代次 ID 让迟到的回调/旧任务全部失效。
struct VoiceCallMachine: Equatable, Sendable {
    private(set) var stage: VoiceCallStage = .idle
    private(set) var generation: UInt64 = 0
    private(set) var activeToken: UInt64?
    private(set) var failure: VoiceCallFailure?

    var isBusy: Bool { activeToken != nil }

    /// 允许的状态迁移；非法迁移一律拒绝，避免连续对话递归造成重复 installTap。
    private static let allowed: [VoiceCallStage: Set<VoiceCallStage>] = [
        .idle: [.checking],
        .checking: [.preparing, .failed, .cancelled, .hungUp, .backgrounded, .finished],
        .preparing: [.listening, .awaitingReply, .failed, .cancelled, .hungUp, .backgrounded, .finished],
        .listening: [.awaitingReply, .speaking, .listening, .failed, .cancelled, .hungUp, .backgrounded, .finished],
        .awaitingReply: [.speaking, .failed, .cancelled, .hungUp, .backgrounded, .finished],
        .speaking: [.listening, .finished, .failed, .cancelled, .hungUp, .backgrounded]
    ]

    /// 开始一通通话。已有在途任务时返回 nil（防重入）。
    mutating func start() -> UInt64? {
        guard activeToken == nil else { return nil }
        generation &+= 1
        activeToken = generation
        stage = .checking
        failure = nil
        return generation
    }

    /// 代次是否仍然有效；所有异步回调都先过这一关。
    func isCurrent(_ token: UInt64) -> Bool {
        activeToken == token && generation == token
    }

    /// 推进阶段；旧代次或非法迁移返回 false，调用方应直接退出。
    mutating func advance(_ token: UInt64, to next: VoiceCallStage) -> Bool {
        guard isCurrent(token) else { return false }
        guard Self.allowed[stage]?.contains(next) == true else { return false }
        stage = next
        return true
    }

    /// 失败收尾：只接受当前代次，重复失败事件不会再改写 UI。
    mutating func fail(_ token: UInt64, _ reason: VoiceCallFailure) -> Bool {
        guard isCurrent(token) else { return false }
        failure = reason
        stage = .failed
        activeToken = nil
        return true
    }

    /// 正常收尾（连续对话结束 / 用户主动停止）。
    mutating func complete(_ token: UInt64, _ final: VoiceCallStage = .finished) -> Bool {
        guard isCurrent(token), final.isTerminal else { return false }
        stage = final
        activeToken = nil
        return true
    }

    /// 停止通话。无论当前代次是谁都递增代次，使所有在途任务立即失效；
    /// 重复调用是幂等的（只有 failure/stage 会被同一个原因覆盖）。
    @discardableResult
    mutating func stop(_ reason: VoiceCallFailure) -> UInt64 {
        generation &+= 1
        activeToken = nil
        failure = reason
        switch reason {
        case .cancelled, .muted: stage = .cancelled
        case .hungUp: stage = .hungUp
        case .backgrounded: stage = .backgrounded
        default: stage = .failed
        }
        return generation
    }

    /// 后台切换与 onDisappear 都会调用；已经终态时不再重复清理。
    var needsTeardown: Bool { stage != .idle }
}
