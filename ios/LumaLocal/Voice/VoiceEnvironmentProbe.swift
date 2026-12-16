import AVFoundation
import Foundation
import Speech

/// 把一段 AVFoundation 调用包进 Objective-C `@try/@catch`。
/// 无异常返回 nil；异常返回「异常名: 原因」，由调用方转为 UI 错误提示。
/// 抽成 internal 函数便于 AppTests 直接验证桥接确实能兜住 NSException。
@inline(__always)
func lumaCatchObjCException(_ body: @escaping () -> Void) -> String? {
    LumaAVFCatchException(body)
}

/// 仅供 UI 自动化使用的启动参数开关。产品行为不受影响：
/// 不传这些参数时一律走真实设备能力探测。
enum VoiceTestSupport {
    static var hasAnyTestFlag: Bool {
        ProcessInfo.processInfo.arguments.contains { $0.hasPrefix("-luma_voice_") }
    }
    static var forceReady: Bool {
        ProcessInfo.processInfo.arguments.contains("-luma_voice_force_ready")
    }
    static var permissionDenied: Bool {
        ProcessInfo.processInfo.arguments.contains("-luma_voice_permission_denied")
    }
    static var firstPermissionRequest: Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-luma_voice_first_permission")
        #else
        false
        #endif
    }
    /// 让入口体检判定「缺少语音识别包」，用于验证通话页的配置直达入口。
    static var missingSpeechModel: Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-luma_voice_missing_speech_model")
        #else
        false
        #endif
    }
    /// 让入口体检判定「角色未绑定本地回复模型」。
    static var noReplyModel: Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-luma_voice_no_reply_model")
        #else
        false
        #endif
    }
    /// 让通话停留在「正在聆听」，供 UI 用例稳定地跑 开始→取消→挂断。
    static var holdListening: Bool {
        ProcessInfo.processInfo.arguments.contains("-luma_voice_hold_listening")
    }
    static var failFirstListen: Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-luma_voice_fail_first_listen")
        #else
        false
        #endif
    }
    static var systemCallActive: Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-luma_voice_system_call_active")
        #else
        false
        #endif
    }
}

/// 启动前的只读环境体检。不激活音频会话、不创建 AVAudioEngine、不安装 tap，
/// 因此聊天页每次刷新都不会触碰音频图，也不会触发 Objective-C 异常。
@MainActor
enum VoiceEnvironmentProbe {
    static func snapshot(language: VoiceLanguage, models: VoiceModelStore,
                         store: ChatStore, persona: Persona) -> VoiceEnvironment {
        var environment = VoiceEnvironment(language: language.rawValue)
        let session = AVAudioSession.sharedInstance()

        switch AVAudioApplication.shared.recordPermission {
        case .granted: environment.permission = .granted
        case .denied: environment.permission = .denied
        case .undetermined: environment.permission = .undetermined
        @unknown default: environment.permission = .undetermined
        }

        environment.inputDeviceCount = session.currentRoute.inputs.count
        environment.sampleRate = session.sampleRate
        environment.inputChannelCount = session.inputNumberOfChannels
        // AVAudioSession 不暴露 commonFormat；这里按 Float32 乐观放行，
        // 真正安装 tap 前会用 inputNode.outputFormat(forBus:) 再校验一次。
        environment.inputIsFloat32 = true

        environment.replyModelPresent = store.voiceModel(for: persona) != nil
        // The call now uses Apple's native on-device Speech service and does
        // not depend on downloaded Vosk / sherpa ASR models.
        let systemSpeech = SFSpeechRecognizer(locale: Locale(identifier: language.rawValue))
        environment.speechModelPresent = systemSpeech?.supportsOnDeviceRecognition == true
        environment.speechModelIsLFSPointer = false
        _ = models

        if VoiceTestSupport.permissionDenied {
            environment.permission = .denied
        }
        if VoiceTestSupport.forceReady {
            environment.permission = .granted
            environment.inputDeviceCount = max(environment.inputDeviceCount, 1)
            environment.sampleRate = environment.sampleRate > 0 ? environment.sampleRate : 48_000
            environment.inputChannelCount = max(environment.inputChannelCount, 1)
            environment.inputIsFloat32 = true
            environment.speechModelPresent = true
            environment.speechModelIsLFSPointer = false
            environment.replyModelPresent = true
        }
        if VoiceTestSupport.firstPermissionRequest {
            environment.permission = .undetermined
            environment.inputDeviceCount = 0
        }
        if VoiceTestSupport.missingSpeechModel {
            environment.speechModelPresent = false
            environment.speechModelIsLFSPointer = false
        }
        if VoiceTestSupport.noReplyModel {
            environment.replyModelPresent = false
        }
        return environment
    }

    /// 通话真正开始前，再按引擎的实时输入格式做一次严格校验。
    /// 只读取格式，不安装 tap；结果折叠成纯值交给状态机判定。
    static func captureFormatIsUsable(_ format: AVAudioFormat) -> Bool {
        format.sampleRate > 0 && format.channelCount > 0 &&
            format.commonFormat == .pcmFormatFloat32
    }

    /// 只在音频会话激活后调用：无输入路由或硬件参数未就绪时，不能创建/预热采集引擎。
    static func activeCaptureRouteIsUsable(inputCount: Int, sampleRate: Double, channelCount: Int) -> Bool {
        inputCount > 0 && sampleRate > 0 && channelCount > 0
    }

    /// 识别器准备期间音频路由可能变化；采集采样率必须与已准备的识别器一致。
    /// 不要在新格式无效时回退到过期的 AVAudioFormat 安装 tap。
    static func captureFormatMatchesPreparedDecoder(_ format: AVAudioFormat, sampleRate: Int32) -> Bool {
        captureFormatIsUsable(format) && abs(format.sampleRate - Double(sampleRate)) < 0.5
    }
}
