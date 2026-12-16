import AVFoundation
import Speech
import CallKit
import OSLog
import SwiftUI
import UIKit

/// Speech callbacks may arrive more than once (partial/final/error). Resume exactly
/// once and cancel the system recognizer if a call is hung up or interrupted.
private final class NativeSpeechResultGate: @unchecked Sendable {
    private let lock = NSLock()
    private var finished = false
    private var latestPartial = ""
    private var continuation: CheckedContinuation<String, Error>?
    private var task: SFSpeechRecognitionTask?

    func recordPartial(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        lock.lock()
        latestPartial = trimmed
        lock.unlock()
    }

    var currentPartial: String {
        lock.lock()
        defer { lock.unlock() }
        return latestPartial
    }

    func attach(_ continuation: CheckedContinuation<String, Error>) -> Bool {
        lock.lock()
        if finished {
            lock.unlock()
            continuation.resume(throwing: CancellationError())
            return false
        }
        self.continuation = continuation
        lock.unlock()
        return true
    }

    func attach(_ task: SFSpeechRecognitionTask) {
        lock.lock()
        if finished {
            lock.unlock()
            task.cancel()
            return
        }
        self.task = task
        lock.unlock()
    }

    func resolve(_ result: Result<String, Error>, cancelTask: Bool = false) {
        lock.lock()
        guard !finished else { lock.unlock(); return }
        finished = true
        let continuation = self.continuation
        let task = self.task
        let fallbackPartial = self.latestPartial
        self.continuation = nil
        self.task = nil
        lock.unlock()
        if cancelTask { task?.cancel() }
        switch result {
        case .success(let text) where text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !fallbackPartial.isEmpty:
            continuation?.resume(returning: fallbackPartial)
        case .failure where !fallbackPartial.isEmpty && !cancelTask:
            continuation?.resume(returning: fallbackPartial)
        default:
            continuation?.resume(with: result)
        }
    }
}

enum VoiceRecognitionEngineMode: String, CaseIterable, Identifiable {
    case hybridQuality = "hybrid"
    case appleNeural = "apple_neural"
    case sherpaOffline = "sherpa_offline"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .hybridQuality: "双引擎高精融合（推荐 · 效果优先）"
        case .appleNeural: "Apple 端侧神经网络（0 MB 超轻量）"
        case .sherpaOffline: "Sherpa-ONNX 离线流式（148 MB 内置）"
        }
    }

    var shortBadge: String {
        switch self {
        case .hybridQuality: "Neural + ONNX 高精"
        case .appleNeural: "Apple Neural 0MB"
        case .sherpaOffline: "Sherpa 离线流式"
        }
    }

    var detailDescription: String {
        switch self {
        case .hybridQuality:
            "主用 iPhone 神经网络语音识别（自动断句加标点、上下文语义纠错最准），内置 Sherpa-ONNX 流式 Zipformer 作为纯离线双保险。"
        case .appleNeural:
            "直接调用 iOS 系统级端侧神经网络引擎，0 MB 额外安装包占用，识别准确率与标点质量优异。"
        case .sherpaOffline:
            "使用应用内置的 148 MB int8 量化 Zipformer 离线流式模型（英文使用 41 MB Vosk 轻量包），不依赖系统听写资源。"
        }
    }
}

@MainActor
@Observable
private final class VoiceSystemCallMonitor: NSObject, CXCallObserverDelegate {
    @ObservationIgnored private lazy var observer = CXCallObserver()
    private(set) var isActive = false

    func start() {
        observer.setDelegate(self, queue: .main)
        refresh()
    }

    func stop() {
        observer.setDelegate(nil, queue: nil)
    }

    func refresh() {
        isActive = VoiceTestSupport.systemCallActive ||
            observer.calls.contains { !$0.hasEnded && !VoiceCallKitCoordinator.shared.isOurCall($0.uuid) }
    }

    nonisolated func callObserver(_ callObserver: CXCallObserver, callChanged call: CXCall) {
        Task { @MainActor [weak self] in self?.refresh() }
    }
}

struct VoiceCallScreen: View {
    let store: ChatStore
    let conversationID: Conversation.ID
    let persona: Persona
    var autoStart: Bool = false

    private static let speechLog = Logger(subsystem: "com.luma.local", category: "VoiceRecognition")

    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(VoiceModelStore.self) private var models
    @Environment(AppLanguageStore.self) private var l10n
    @AppStorage("lumaVoiceLanguage") private var language = VoiceLanguage.mandarin
    @AppStorage("lumaVoiceEngineMode") private var engineMode = VoiceRecognitionEngineMode.hybridQuality
    @AppStorage("lumaVoicePreferredVoiceID") private var preferredVoiceID = ""
    @AppStorage("lumaVoiceSpeechRate") private var speechRateMultiplier = 1.02
    @AppStorage("lumaVoiceSubtitlesVisible") private var subtitlesVisible = true

    /// 整个通话只有一个在途 Task；machine 的代次 ID 让所有迟到事件失效。
    @State private var machine = VoiceCallMachine()
    @State private var callTask: Task<Void, Never>?
    @State private var recorder: AVAudioRecorder?
    @State private var finishCurrentRecording = false
    @State private var microphoneLevel = 0.0
    @State private var synthesizer = AVSpeechSynthesizer()
    @State private var customAudioPlayer: AVAudioPlayer?
    @State private var readiness: VoiceCallReadiness = .unavailable(.permissionUndetermined)
    @State private var systemCalls = VoiceSystemCallMonitor()
    @State private var callKit = VoiceCallKitCoordinator.shared
    // CallKit can reject a CXStartCallAction (including error 1 on some devices).
    // Keep a real foreground AVAudioSession capture path, not a fake connected state.
    @State private var localAudioReady = false
    @State private var localConnectedAt: Date?

    private var voiceAudioReady: Bool {
        localAudioReady || (callKit.isCall(for: conversationID) && callKit.audioReady)
    }
    @State private var liveCallID: UUID?

    @State private var status = ""
    @State private var errorText: String?
    @State private var transcript = ""
    @State private var reply = ""
    @State private var continuous = true
    @State private var speakerPreferred = true
    @State private var speakerEnabled = false
    @State private var muted = false
    @State private var resumeAfterMute = false
    @State private var interruptSpeech = false
    @State private var transitionTask: UIBackgroundTaskIdentifier = .invalid
    /// 全屏通话页的附加面板：文字键盘、通话设置、语音/回复模型直达配置。
    @State private var showingKeypad = false
    @State private var showingCallSettings = false
    @State private var showingVoiceModels = false
    @State private var showingLocalModels = false
    @State private var keypadDraft = ""
    @State private var keypadReply = ""
    @State private var keypadAwaitingReply = false
    @State private var keypadMessageCount = 0

    private var isBusy: Bool { machine.isBusy }

    private var activePersona: Persona {
        store.visiblePersonas.first(where: { $0.id == persona.id }) ?? persona
    }

    private var activeVoiceProfile: PersonaVoiceProfile {
        activePersona.voiceProfile ?? PersonaVoiceProfile()
    }

    var body: some View {
        VStack(spacing: 0) {
            callTopBar
                .padding(.horizontal, 20)
                .padding(.top, 8)

            ScrollView(showsIndicators: false) {
                VStack(spacing: 16) {
                    callHeader
                    callNotices
                    if subtitlesVisible {
                        callLiveSubtitleDeck
                    }
                }
                .frame(maxWidth: 460)
                .padding(.horizontal, 20)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity)
            }

            callControls
                .padding(.horizontal, 24)
                .padding(.top, 8)
                .padding(.bottom, 16)
        }
        .background {
            callAtmosphericBackdrop
        }
        .preferredColorScheme(.dark)
        .sheet(isPresented: $showingKeypad) { keypadSheet }
        .sheet(isPresented: $showingCallSettings) { callSettingsSheet }
        .sheet(isPresented: $showingVoiceModels) {
            NavigationStack {
                VoiceModelsScreen()
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) {
                            Button(l10n.t("完成")) { showingVoiceModels = false }
                        }
                    }
            }
            .environment(models)
            .environment(l10n)
        }
        .sheet(isPresented: $showingLocalModels) {
            NavigationStack {
                LocalModelsScreen(store: store)
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) {
                            Button(l10n.t("完成")) { showingLocalModels = false }
                        }
                    }
            }
            .environment(l10n)
        }
        .onAppear {
            systemCalls.start()
            refreshReadiness()
            if callKit.isCall(for: conversationID) {
                muted = callKit.systemMuted
                refreshOutputRoute()
                speakerPreferred = speakerEnabled
                if !muted { startCall() }
            } else if autoStart {
                startCall()
            }
        }
        .onChange(of: language) { _, _ in refreshReadiness() }
        .onChange(of: models.englishInstalled) { _, _ in refreshReadiness() }
        .onChange(of: muted) { _, isMuted in
            if callKit.isCall(for: conversationID), callKit.systemMuted != isMuted {
                callKit.setMuted(isMuted)
            }
            if isMuted {
                updateCallActivity(.muted)
                if [.checking, .preparing, .listening].contains(machine.stage) {
                    resumeAfterMute = true
                    stopListening(.muted)
                }
            } else {
                resumeListeningAfterMute()
            }
        }
        .onChange(of: callKit.systemMuted) { _, value in
            if callKit.isCall(for: conversationID) { muted = value }
        }
        .onChange(of: callKit.audioReady) { _, ready in
            guard callKit.isCall(for: conversationID) else { return }
            refreshOutputRoute()
            if !ready, callKit.connectedAt != nil, machine.isBusy, machine.stage != .checking {
                stopListening(.audioInterrupted)
            }
        }
        .onChange(of: callKit.endedSerial) { _, _ in
            guard callKit.endedConversationID == conversationID else { return }
            resumeAfterMute = false
            endCallActivity()
            stopListening(.hungUp)
            dismiss()
        }
        .onChange(of: callTask == nil) { _, ready in
            if ready { resumeListeningAfterMute() }
        }
        .onChange(of: callKit.isEnding) { _, ending in
            if !ending { resumeListeningAfterMute() }
        }
        .onChange(of: systemCalls.isActive) { _, active in
            guard active else { return }
            if machine.isBusy { stopListening(.systemCallActive) }
            deactivateLocalAudio()
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { _ in
            refreshOutputRoute()
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { notification in
            guard machine.isBusy, callKit.connectedAt != nil,
                  let type = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  type == AVAudioSession.InterruptionType.began.rawValue else { return }
            systemCalls.refresh()
            stopListening(systemCalls.isActive ? .systemCallActive : .audioInterrupted)
        }
        .onChange(of: scenePhase) { _, phase in
            systemCalls.refresh()
            if phase == .active {
                endAudioTransition()
                refreshReadiness()
                if callKit.isCall(for: conversationID), liveCallID == nil {
                    beginCallActivityIfNeeded()
                    if !machine.isBusy { updateCallActivity(muted ? .muted : .paused) }
                }
                if autoStart, machine.stage == .idle { startCall() }
            } else if phase == .background && localAudioReady {
                // A local session is not a system CallKit call: release the
                // microphone before iOS suspends the foreground app.
                stopListening(.backgrounded)
                deactivateLocalAudio()
            } else if recorder == nil && !synthesizer.isSpeaking {
                beginAudioTransition()
            }
        }
        .onChange(of: store.generatingFor) { _, newValue in
            guard keypadAwaitingReply, newValue != conversationID else { return }
            keypadAwaitingReply = false
            let messages = store.visibleConversations
                .first(where: { $0.id == conversationID })?.messages ?? []
            let fresh = messages.dropFirst(min(keypadMessageCount, messages.count))
            keypadReply = fresh.last(where: { $0.role == .assistant })?.text ?? ""
        }
        .onDisappear {
            // Moving to SpringBoard must NOT terminate a system call.
            // Explicit Hang up and the CallKit end action are handled separately.
            if callKit.isCall(for: conversationID) { return }
            resumeAfterMute = false
            systemCalls.stop()
            endCallActivity()
            stopListening(.hungUp)
            deactivateLocalAudio()
        }
    }

    // MARK: - 入口与状态

    /// The native CallKit UI remains the system's call indicator. The companion
    /// Live Activity exposes the *recognized text* in its expanded presentation.
    @MainActor
    private func beginCallActivityIfNeeded() {
        guard liveCallID == nil, UIApplication.shared.applicationState == .active else { return }
        let id = UUID()
        liveCallID = id
        VoiceCallLiveActivityCenter.shared.begin(
            call: id, conversation: conversationID, personaName: persona.name,
            chinese: l10n.resolved == .zh
        )
    }

    @MainActor
    private func updateCallActivity(_ phase: VoiceCallLivePhase,
                                    userUtterance: String? = nil,
                                    assistantReply: String? = nil) {
        guard let liveCallID else { return }
        VoiceCallLiveActivityCenter.shared.update(
            call: liveCallID, phase: phase,
            userUtterance: userUtterance, assistantReply: assistantReply
        )
    }

    @MainActor
    private func endCallActivity() {
        guard let id = liveCallID else { return }
        liveCallID = nil
        VoiceCallLiveActivityCenter.shared.end(call: id)
    }

    @MainActor
    private func refreshReadiness() {
        let environment = VoiceEnvironmentProbe.snapshot(
            language: language, models: models, store: store, persona: persona)
        // A route can be empty until CallKit activates it. First-run
        // microphone permissions can also be requested from this screen.
        readiness = voiceCallReadiness(environment, beforeActivation: true)
        if readiness == .ready, !VoiceTestSupport.forceReady {
            let authorization = SFSpeechRecognizer.authorizationStatus()
            if authorization == .denied || authorization == .restricted {
                readiness = .unavailable(.speechPermissionDenied)
            }
        }
    }

    @MainActor
    private func startCall() {
        systemCalls.refresh()
        guard !systemCalls.isActive, !muted, callTask == nil, !callKit.isEnding else { return }
        refreshReadiness()
        guard readiness.reason == nil else { return }
        guard !callKit.hasCall || callKit.isCall(for: conversationID) else {
            errorText = l10n.t("已有一通 Genn AI 通话，请先结束。")
            return
        }
        guard let token = machine.start() else { return }
        errorText = nil
        status = l10n.t("正在检查麦克风权限")
        callTask = Task { await runCall(token: token) }
    }

    @MainActor
    private func hangUp() {
        LumaHaptics.impact(.rigid)
        resumeAfterMute = false
        stopListening(.hungUp)
        endCallActivity()
        systemCalls.stop()
        if callKit.isCall(for: conversationID) { callKit.end() }
        deactivateLocalAudio()
        dismiss()
    }

    @MainActor
    private func stopListening(_ reason: VoiceCallFailure) {
        guard machine.isBusy else { return }
        let wasAwaitingReply = machine.stage == .awaitingReply
        _ = machine.stop(reason)
        callTask?.cancel()
        teardownAudio()
        stopSpeech()
        endAudioTransition()
        if wasAwaitingReply { store.stop(in: conversationID) }
        status = ""
        errorText = reason.message
        updateCallActivity(reason == .muted ? .muted : .paused)
        Self.speechLog.notice("Voice listening stopped reason=\(reason.message, privacy: .public)")
    }

    @MainActor
    private func resumeListeningAfterMute() {
        guard resumeAfterMute, !muted, callTask == nil, !callKit.isEnding else { return }
        resumeAfterMute = false
        startCall()
    }

    // MARK: - 单一通话任务

    @MainActor
    private func runCall(token: UInt64) async {
        defer {
            teardownAudio()
            stopSpeech()
            endAudioTransition()
            // A foreground-only fallback must never keep its AVAudioSession
            // alive after listening ends, fails or is cancelled. Only an
            // actively running voice turn can retain the microphone.
            if localAudioReady && !machine.isBusy {
                deactivateLocalAudio()
                endCallActivity()
            } else if !callKit.isCall(for: conversationID) {
                endCallActivity()
            } else if callKit.connectedAt == nil {
                callKit.end()
                endCallActivity()
            }
            callTask = nil
        }
        do {
            guard machine.isCurrent(token), !Task.isCancelled else { return }
            if !VoiceTestSupport.forceReady, !(await AVAudioApplication.requestRecordPermission()) {
                refreshReadiness()
                throw VoiceCallFailure.permissionDenied
            }
            guard machine.advance(token, to: .preparing) else { return }

            if VoiceTestSupport.failFirstListen, token == 1 {
                throw VoiceCallFailure.noInputDevice
            }
            if VoiceTestSupport.holdListening {
                guard machine.advance(token, to: .listening) else { return }
                status = l10n.t("正在聆听")
                while machine.isCurrent(token), !Task.isCancelled {
                    try await Task.sleep(for: .milliseconds(100))
                }
                return
            }

            // Ask both system permissions and verify offline speech before
            // requesting an outgoing CallKit transaction.
            status = l10n.t("正在准备 iPhone 系统语音识别")
            let recognizer = try await prepareSystemRecognizer()
            try Task.checkCancellation()
            guard store.voiceModel(for: persona) != nil || VoiceTestSupport.forceReady else {
                throw VoiceCallFailure.noReplyModel
            }
            try await activateCallAudio()

            while machine.isCurrent(token), !Task.isCancelled {
                if muted {
                    resumeAfterMute = continuous
                    break
                }
                systemCalls.refresh()
                guard !systemCalls.isActive else { throw VoiceCallFailure.systemCallActive }
                interruptSpeech = false
                try await runCycle(token: token, recognizer: recognizer)
                guard continuous || interruptSpeech else { break }
            }
            if machine.complete(token) {
                status = ""
                updateCallActivity(muted ? .muted : .paused)
            }
        } catch is CancellationError {
            // stopListening already applied the final UI state.
        } catch {
            let stage = machine.stage
            let failure = VoiceCallFailure.map(error)
            guard machine.fail(token, failure) else { return }
            if stage == .awaitingReply { store.stop(in: conversationID) }
            Self.speechLog.error("Voice listening failed stage=\(stage.rawValue, privacy: .public) reason=\(failure.message, privacy: .public)")
            status = ""
            errorText = failure.message
            updateCallActivity(.paused)
        }
    }

    @MainActor
    private func activateCallAudio() async throws {
        let needsNewCall = !callKit.isCall(for: conversationID) && !localAudioReady
        if needsNewCall {
            guard !callKit.hasCall, UIApplication.shared.applicationState == .active else {
                throw VoiceCallFailure.audioSession("请在前台重新开始聆听。")
            }
            status = l10n.t("正在接入 iPhone 系统通话")
            try configureAudioRoute()
            do {
                try await callKit.start(personaName: persona.name, conversation: conversationID)
            } catch {
                try Task.checkCancellation()
                systemCalls.refresh()
                guard !systemCalls.isActive && !callKit.hasCall else { throw error }
                // A CXTransaction rejection does not mean the microphone is
                // unavailable. Configure an ordinary in-app voice session so
                // speech capture and reply still work on this device.
                let underlying = error as NSError
                Self.speechLog.notice("CallKit start rejected domain=\(underlying.domain, privacy: .public) code=\(underlying.code)")
                status = l10n.t("正在使用应用内语音通话")
                do {
                    try configureAudio {
                        try AVAudioSession.sharedInstance().setActive(true)
                    }
                } catch {
                    throw VoiceCallFailure.audioSession(error.localizedDescription)
                }
                localAudioReady = true
                localConnectedAt = Date()
            }
        }
        if !localAudioReady {
            status = l10n.t("等待 iPhone 激活通话音频")
            let clock = ContinuousClock()
            let deadline = clock.now.advanced(by: .seconds(8))
            while !callKit.audioReady, callKit.isCall(for: conversationID),
                  !callKit.isEnding, clock.now < deadline {
                try await Task.sleep(for: .milliseconds(100))
            }
        }
        try Task.checkCancellation()
        guard voiceAudioReady && !callKit.isEnding else {
            throw VoiceCallFailure.audioSession("iPhone 未能激活通话音频，请重新开始聆听。")
        }
        let output = AVAudioSession.sharedInstance().currentRoute.outputs
        if needsNewCall, speakerPreferred, output.contains(where: { $0.portType == .builtInReceiver }) {
            setSpeaker(true)
        }
        refreshOutputRoute()
        beginCallActivityIfNeeded()
    }

    @MainActor
    private func deactivateLocalAudio() {
        guard localAudioReady else { return }
        localAudioReady = false
        localConnectedAt = nil
        teardownAudio()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        refreshOutputRoute()
    }

    @MainActor
    private func runCycle(token: UInt64, recognizer: SFSpeechRecognizer) async throws {
        defer { teardownAudio() }
        let session = AVAudioSession.sharedInstance()
        let clock = ContinuousClock()
        let routeDeadline = clock.now.advanced(by: .milliseconds(1500))
        while voiceAudioReady && (session.currentRoute.inputs.isEmpty || session.inputNumberOfChannels == 0),
              clock.now < routeDeadline {
            try await Task.sleep(for: .milliseconds(100))
        }
        try Task.checkCancellation()
        guard machine.isCurrent(token) else { return }
        guard voiceAudioReady else {
            throw VoiceCallFailure.audioInterrupted
        }
        guard !session.currentRoute.inputs.isEmpty else { throw VoiceCallFailure.noInputDevice }
        let sampleRate = session.sampleRate
        guard sampleRate.isFinite, sampleRate > 0, session.inputNumberOfChannels > 0 else {
            throw VoiceCallFailure.invalidInputFormat
        }

        let filename = "genn-voice-\(UUID().uuidString).caf"
        let recordingURL = FileManager.default.temporaryDirectory.appendingPathComponent(filename)
        defer { try? FileManager.default.removeItem(at: recordingURL) }

        // AVAudioRecorder records directly to a file; no AVAudioEngine and no
        // inputNode/outputNode access at any point in this capture path.
        let settings: [String: Any] = [
            AVFormatIDKey: Int(kAudioFormatLinearPCM),
            AVSampleRateKey: sampleRate,
            AVNumberOfChannelsKey: 1,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false
        ]
        var recordingResult: Result<AVAudioRecorder, Error>?
        if let exception = lumaCatchObjCException({
            recordingResult = Result {
                let recorder = try AVAudioRecorder(url: recordingURL, settings: settings)
                recorder.isMeteringEnabled = true
                guard recorder.prepareToRecord(), recorder.record(forDuration: 30) else {
                    throw VoiceCallFailure.capture("系统录音器无法启动，请检查麦克风与当前音频路由。")
                }
                return recorder
            }
        }) {
            throw VoiceCallFailure.engineException(exception)
        }
        guard let localRecorder = try recordingResult?.get() else {
            throw VoiceCallFailure.noAudioInput
        }
        recorder = localRecorder
        finishCurrentRecording = false
        guard machine.advance(token, to: .listening) else { return }
        endAudioTransition()
        status = l10n.t("正在聆听")
        updateCallActivity(.listening)
        callKit.reportConnected(for: conversationID)
        Self.speechLog.info("Native Speech recording started locale=\(language.rawValue, privacy: .public)")

        // End automatically after speech followed by silence, or from the
        // existing 'Finish utterance' button; cap the segment at 30 seconds.
        let started = clock.now
        var heardVoice = false
        var lastSpeech = started
        while machine.isCurrent(token), !Task.isCancelled,
              !finishCurrentRecording, localRecorder.isRecording {
            let now = clock.now
            if started.duration(to: now) >= .seconds(30) { break }
            localRecorder.updateMeters()
            let level = localRecorder.averagePower(forChannel: 0)
            let amplitude = level.isFinite ? min(1, max(0, (Double(level) + 56) / 44)) : 0
            microphoneLevel = 0.30 * microphoneLevel + 0.70 * amplitude
            if level > -45 {
                heardVoice = true
                lastSpeech = now
            } else if heardVoice && lastSpeech.duration(to: now) >= .milliseconds(1050) &&
                        started.duration(to: now) >= .milliseconds(1000) {
                break
            }
            try await Task.sleep(for: .milliseconds(80))
        }
        let finishedManually = finishCurrentRecording
        teardownAudio()
        guard machine.isCurrent(token), !Task.isCancelled else { return }
        guard started.duration(to: clock.now) > .milliseconds(200) else {
            throw VoiceCallFailure.noAudioInput
        }
        guard heardVoice || finishedManually else { throw VoiceCallFailure.emptyTranscript }

        beginAudioTransition()
        status = l10n.t("正在识别语音")
        updateCallActivity(.recognizing)
        // Always demand local/offline recognition. Never upload microphone
        // recordings to a speech-recognition server as a hidden fallback.
        let text = try await recognizeRecordedSpeechWithSelectedEngine(
            at: recordingURL,
            using: recognizer
        ).trimmingCharacters(in: .whitespacesAndNewlines)
        guard machine.isCurrent(token), !Task.isCancelled else { return }
        transcript = text
        guard !text.isEmpty else { throw VoiceCallFailure.emptyTranscript }
        updateCallActivity(.responding, userUtterance: text)
        Self.speechLog.info("On-device Speech recognition complete locale=\(language.rawValue, privacy: .public) mode=\(engineMode.rawValue, privacy: .public)")

        guard machine.advance(token, to: .awaitingReply) else { return }
        status = l10n.t("角色正在回复")
        guard store.send(text, attachments: [], in: conversationID, localVoice: true) else {
            throw VoiceCallFailure.modelBusy
        }
        try await waitForReply(token: token)
        guard machine.isCurrent(token), !Task.isCancelled else { return }
        guard let conversation = store.visibleConversations.first(where: { $0.id == conversationID }),
              let last = conversation.messages.last, last.role == .assistant else {
            throw VoiceCallFailure.replyMissing
        }
        guard last.isError != true else { throw VoiceCallFailure.replyFailed(last.text) }
        guard !last.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw VoiceCallFailure.replyMissing
        }
        reply = last.text

        guard machine.advance(token, to: .speaking) else { return }
        updateCallActivity(.speaking, assistantReply: reply)
        try await speakReply(token: token)
        status = ""
    }

    /// Runs `SFSpeechRecognizer.requestAuthorization` outside `@MainActor` so TCC's
    /// background completion queue does not trigger a Swift 6 actor-isolation trap.
    nonisolated private static func requestSpeechAuthorization() async -> SFSpeechRecognizerAuthorizationStatus {
        await withCheckedContinuation { continuation in
            SFSpeechRecognizer.requestAuthorization { status in
                continuation.resume(returning: status)
            }
        }
    }

    /// Creates the Speech recognition task outside `@MainActor` so its internal
    /// callback queue does not hit Swift 6's MainActor assertion on real devices.
    nonisolated private static func startRecognitionTask(
        recognizer: SFSpeechRecognizer,
        request: SFSpeechURLRecognitionRequest,
        gate: NativeSpeechResultGate
    ) -> SFSpeechRecognitionTask {
        recognizer.recognitionTask(with: request) { result, error in
            if let result {
                let text = result.bestTranscription.formattedString
                gate.recordPartial(text)
                if result.isFinal {
                    gate.resolve(.success(text))
                    return
                }
            }
            if let error {
                gate.resolve(.failure(VoiceCallFailure.speechRecognition(error.localizedDescription)))
            }
        }
    }

    @MainActor
    private func prepareSystemRecognizer() async throws -> SFSpeechRecognizer {
        let authorized: Bool
        switch SFSpeechRecognizer.authorizationStatus() {
        case .authorized: authorized = true
        case .notDetermined:
            authorized = await Self.requestSpeechAuthorization() == .authorized
        case .denied, .restricted: authorized = false
        @unknown default: authorized = false
        }
        guard authorized else {
            refreshReadiness()
            throw VoiceCallFailure.speechPermissionDenied
        }
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: language.rawValue)),
              recognizer.supportsOnDeviceRecognition else {
            throw VoiceCallFailure.speechRecognition("当前 iPhone 未提供 \(language.rawValue) 的本机语音识别服务。")
        }
        guard recognizer.isAvailable else {
            throw VoiceCallFailure.speechRecognition("iPhone 系统语音识别暂不可用，请稍后重试。")
        }
        return recognizer
    }

    @MainActor
    private func recognizeRecordedSpeechWithSelectedEngine(
        at url: URL,
        using recognizer: SFSpeechRecognizer
    ) async throws -> String {
        if engineMode == .sherpaOffline, language == .mandarin,
           OfflineSpeech.modelStatus(bundle: .main) == .present {
            do {
                let offlineText = try await Task.detached(priority: .userInitiated) {
                    try OfflineSpeech.transcribeAudioFile(at: url)
                }.value.trimmingCharacters(in: .whitespacesAndNewlines)
                if !offlineText.isEmpty { return offlineText }
            } catch {
                Self.speechLog.warning("Sherpa-ONNX offline transcribe failed, falling back to Apple Neural: \(error.localizedDescription, privacy: .public)")
            }
        }

        do {
            let neuralText = try await recognizeRecordedSpeech(at: url, using: recognizer)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if !neuralText.isEmpty { return neuralText }
        } catch {
            if engineMode == .hybridQuality, language == .mandarin,
               OfflineSpeech.modelStatus(bundle: .main) == .present {
                let fallback = (try? await Task.detached(priority: .userInitiated) {
                    try OfflineSpeech.transcribeAudioFile(at: url)
                }.value)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                if !fallback.isEmpty { return fallback }
            }
            throw error
        }

        if engineMode == .hybridQuality, language == .mandarin,
           OfflineSpeech.modelStatus(bundle: .main) == .present {
            let fallback = (try? await Task.detached(priority: .userInitiated) {
                try OfflineSpeech.transcribeAudioFile(at: url)
            }.value)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !fallback.isEmpty { return fallback }
        }
        return ""
    }

    @MainActor
    private func recognizeRecordedSpeech(at url: URL, using recognizer: SFSpeechRecognizer) async throws -> String {
        let request = SFSpeechURLRecognitionRequest(url: url)
        request.shouldReportPartialResults = true
        request.requiresOnDeviceRecognition = true
        request.addsPunctuation = true
        request.taskHint = .dictation
        let gate = NativeSpeechResultGate()
        let timeout = Task {
            do {
                try await Task.sleep(for: .seconds(20))
                gate.resolve(.failure(VoiceCallFailure.speechRecognition("本机识别超时，请再说一次。")),
                             cancelTask: true)
            } catch is CancellationError {
                // Recognition completed before the deadline.
            }
        }
        defer { timeout.cancel() }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                guard gate.attach(continuation) else { return }
                let task = Self.startRecognitionTask(recognizer: recognizer, request: request, gate: gate)
                gate.attach(task)
            }
        } onCancel: {
            gate.resolve(.failure(CancellationError()), cancelTask: true)
        }
    }

    // MARK: - 各阶段实现

    @MainActor
    private func waitForReply(token: UInt64) async throws {
        var ticks = 0
        while store.generatingFor == conversationID, machine.isCurrent(token),
              !Task.isCancelled, ticks < 900 {
            try? await Task.sleep(for: .milliseconds(200))
            ticks += 1
        }
        if Task.isCancelled || !machine.isCurrent(token) { return }
        guard ticks < 900 else { throw VoiceCallFailure.replyMissing }
    }

    @MainActor
    private func speakReply(token: UInt64) async throws {
        let spoken = RoleReply.speechText(reply)
        guard !spoken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        status = l10n.t("正在播报")
        let profile = activeVoiceProfile

        // 1) 若当前角色配置了自定义高拟真云端音色接口，优先合成并播放；失败自动无缝回退本机定制声线。
        if profile.isCustomAPIReady {
            do {
                let audioData = try await CustomSpeechAPIClient.synthesize(text: spoken, profile: profile)
                guard machine.isCurrent(token), !Task.isCancelled, !interruptSpeech else { return }
                let played = try await playCustomAudio(audioData, token: token)
                if played {
                    if continuous || interruptSpeech { beginAudioTransition() }
                    return
                }
            } catch {
                Self.speechLog.warning("Custom TTS failed, falling back to on-device voice: \(error.localizedDescription, privacy: .public)")
            }
        }

        // 2) 本机定制声线（按角色专属预设、系统声线、语速与音调合成）
        let utterance = AVSpeechUtterance(string: spoken)
        let preferredID = !profile.voiceIdentifier.isEmpty ? profile.voiceIdentifier : preferredVoiceID
        utterance.voice = Self.bestSynthesisVoice(
            for: language,
            preferredIdentifier: preferredID,
            genderHint: profile.voiceIdentifier.isEmpty ? profile.preset.genderHint : nil
        )
        let effectiveRate = profile.isDefault ? speechRateMultiplier : profile.speechRate
        let clampedMultiplier = min(1.40, max(0.70, effectiveRate))
        utterance.rate = min(
            AVSpeechUtteranceMaximumSpeechRate,
            max(AVSpeechUtteranceMinimumSpeechRate, AVSpeechUtteranceDefaultSpeechRate * Float(clampedMultiplier))
        )
        utterance.pitchMultiplier = Float(PersonaVoiceProfile.clampPitch(profile.pitch))
        utterance.postUtteranceDelay = 0.05
        if lumaCatchObjCException({ self.synthesizer.speak(utterance) }) != nil {
            throw VoiceCallFailure.ttsFailed
        }
        var started = false
        for _ in 0..<10 {
            guard machine.isCurrent(token), !Task.isCancelled, !interruptSpeech else { return }
            if synthesizer.isSpeaking {
                started = true
                endAudioTransition()
                break
            }
            try? await Task.sleep(for: .milliseconds(200))
        }
        guard started else { throw VoiceCallFailure.ttsFailed }
        var ticks = 0
        while synthesizer.isSpeaking, machine.isCurrent(token), !Task.isCancelled, !interruptSpeech, ticks < 600 {
            try? await Task.sleep(for: .milliseconds(200))
            ticks += 1
        }
        if continuous || interruptSpeech { beginAudioTransition() }
        guard ticks < 600 else { throw VoiceCallFailure.ttsFailed }
    }

    @MainActor
    private func playCustomAudio(_ data: Data, token: UInt64) async throws -> Bool {
        let player = try AVAudioPlayer(data: data)
        player.prepareToPlay()
        customAudioPlayer = player
        defer {
            player.stop()
            if customAudioPlayer === player { customAudioPlayer = nil }
        }
        guard player.play() else { return false }
        endAudioTransition()
        var ticks = 0
        while player.isPlaying, machine.isCurrent(token), !Task.isCancelled, !interruptSpeech, ticks < 900 {
            try? await Task.sleep(for: .milliseconds(150))
            ticks += 1
        }
        return true
    }

    static func availableVoices(for language: VoiceLanguage) -> [AVSpeechSynthesisVoice] {
        let prefix = language == .mandarin ? "zh" : "en"
        return AVSpeechSynthesisVoice.speechVoices()
            .filter { $0.language.lowercased().hasPrefix(prefix) }
            .sorted { lhs, rhs in
                voiceScore(lhs, targetLocale: language.rawValue, genderHint: nil)
                    > voiceScore(rhs, targetLocale: language.rawValue, genderHint: nil)
            }
    }

    private static func voiceScore(
        _ voice: AVSpeechSynthesisVoice,
        targetLocale: String,
        genderHint: VoiceGenderHint?
    ) -> Int {
        var score = 0
        switch voice.quality {
        case .premium: score += 300
        case .enhanced: score += 200
        default: score += 50
        }
        if voice.language.caseInsensitiveCompare(targetLocale) == .orderedSame {
            score += 100
        }
        if let genderHint {
            let wantsFemale = genderHint == .female
            if (wantsFemale && voice.gender == .female) || (!wantsFemale && voice.gender == .male) {
                score += 240
            } else if voice.gender != .unspecified {
                score -= 120
            }
        }
        let naturalNames = ["tingting", "meijia", "sinji", "yue", "yunjian", "yunxi", "li-mu", "samantha", "ava", "allison", "zoe", "siri"]
        if naturalNames.contains(where: { voice.name.lowercased().contains($0) }) {
            score += 40
        }
        return score
    }

    static func bestSynthesisVoice(
        for language: VoiceLanguage,
        preferredIdentifier: String,
        genderHint: VoiceGenderHint? = nil
    ) -> AVSpeechSynthesisVoice? {
        let candidates = AVSpeechSynthesisVoice.speechVoices()
            .filter { $0.language.lowercased().hasPrefix(language == .mandarin ? "zh" : "en") }
            .sorted { lhs, rhs in
                voiceScore(lhs, targetLocale: language.rawValue, genderHint: genderHint)
                    > voiceScore(rhs, targetLocale: language.rawValue, genderHint: genderHint)
            }
        if !preferredIdentifier.isEmpty,
           let matched = candidates.first(where: { $0.identifier == preferredIdentifier }) {
            return matched
        }
        if !preferredIdentifier.isEmpty,
           let anyMatched = AVSpeechSynthesisVoice(identifier: preferredIdentifier) {
            return anyMatched
        }
        return candidates.first ?? AVSpeechSynthesisVoice(language: language.rawValue)
    }

    /// The user can finish the current sentence at any time.
    @MainActor
    private func finishCapture() {
        finishCurrentRecording = true
    }

    /// Idempotent recorder cleanup, including cancellation and audio interrupts.
    @MainActor
    private func teardownAudio() {
        microphoneLevel = 0
        guard let recorder else { return }
        self.recorder = nil
        _ = lumaCatchObjCException { recorder.stop() }
    }

    @MainActor
    private func stopSpeech() {
        customAudioPlayer?.stop()
        customAudioPlayer = nil
        _ = lumaCatchObjCException { self.synthesizer.stopSpeaking(at: .immediate) }
    }

    @MainActor
    private func configureAudioRoute() throws {
        let session = AVAudioSession.sharedInstance()
        try configureAudio {
            try session.setCategory(.playAndRecord, mode: .default, options: [.allowBluetoothHFP])
        }
    }

    @MainActor
    private func configureAudio(_ operation: @escaping () throws -> Void) throws {
        var result: Result<Void, Error> = .success(())
        if let exception = lumaCatchObjCException({ result = Result(catching: operation) }) {
            throw VoiceCallFailure.engineException(exception)
        }
        try result.get()
    }

    @MainActor
    private func refreshOutputRoute() {
        guard voiceAudioReady else { return }
        speakerEnabled = AVAudioSession.sharedInstance().currentRoute.outputs.contains {
            $0.portType == .builtInSpeaker
        }
    }

    @MainActor
    private func setSpeaker(_ enabled: Bool) {
        speakerPreferred = enabled
        guard voiceAudioReady else { return }
        do {
            try configureAudio {
                try AVAudioSession.sharedInstance().overrideOutputAudioPort(enabled ? .speaker : .none)
            }
            refreshOutputRoute()
        } catch {
            errorText = VoiceCallFailure.audioSession(error.localizedDescription).message
        }
    }

    @MainActor
    private func beginAudioTransition() {
        guard machine.isBusy, transitionTask == .invalid else { return }
        transitionTask = UIApplication.shared.beginBackgroundTask(withName: "Role voice turn") {
            // A finite background task expiring is not a user/system hangup.
            // Let CallKit manage the active system call rather than ending it.
            if !callKit.isCall(for: conversationID) { stopListening(.backgrounded) }
            endAudioTransition()
        }
    }

    @MainActor
    private func endAudioTransition() {
        guard transitionTask != .invalid else { return }
        let task = transitionTask
        transitionTask = .invalid
        UIApplication.shared.endBackgroundTask(task)
    }

    // MARK: - 全屏通话页版式、配置入口与文字键盘

    private enum VoicePromptKind {
        case openSettings, callSettings, configureSpeech, configureReply, recheck
    }

    private struct VoicePrompt {
        let message: String
        let title: String
        let identifier: String
        let kind: VoicePromptKind
    }

    private var connectedAt: Date? {
        callKit.isCall(for: conversationID) ? callKit.connectedAt : localConnectedAt
    }

    private var callStatusText: String {
        if muted { return l10n.t("麦克风已静音") }
        if !status.isEmpty { return status }
        return connectedAt == nil ? l10n.t("准备通话") : l10n.t("聆听已暂停")
    }

    private var stageAccentColor: Color {
        if muted { return .orange }
        switch machine.stage {
        case .listening:
            return Color(red: 0.20, green: 0.88, blue: 0.52)
        case .awaitingReply:
            return Color(red: 0.68, green: 0.52, blue: 1.0)
        case .speaking:
            return Color(red: 0.22, green: 0.76, blue: 1.0)
        case .checking, .preparing:
            return .cyan
        default:
            return Color(red: 0.48, green: 0.68, blue: 0.96)
        }
    }

    private var callAtmosphericBackdrop: some View {
        // 原生电话磨砂深灰背景（克制自然，无霓虹光斑）
        LinearGradient(
            colors: [
                Color(red: 0.16, green: 0.18, blue: 0.21),
                Color(red: 0.10, green: 0.11, blue: 0.13),
                Color(red: 0.06, green: 0.07, blue: 0.09)
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        .ignoresSafeArea()
    }

    private var callTopBar: some View {
        HStack(spacing: 10) {
            Spacer()

            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    subtitlesVisible.toggle()
                }
            } label: {
                Image(systemName: subtitlesVisible ? "captions.bubble.fill" : "captions.bubble")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(subtitlesVisible ? .white.opacity(0.92) : .white.opacity(0.48))
                    .frame(width: 36, height: 36)
                    .background(.white.opacity(subtitlesVisible ? 0.14 : 0.07), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(l10n.t("字幕"))

            Button {
                showingCallSettings = true
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(.white.opacity(0.86))
                    .frame(width: 36, height: 36)
                    .background(.white.opacity(0.10), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(l10n.t("通话设置"))
            .accessibilityIdentifier("voice-call-settings")
        }
    }

    private var callHeader: some View {
        VStack(spacing: 10) {
            // 原生通话顶部计时 / 状态（在姓名上方，贴近 iOS 电话布局）
            HStack(spacing: 6) {
                if let connectedAt {
                    Text(connectedAt, style: .timer)
                        .font(.system(size: 16, weight: .regular, design: .monospaced))
                        .foregroundStyle(.white.opacity(0.74))
                        .accessibilityIdentifier("voice-call-duration")
                    Text("·")
                        .foregroundStyle(.white.opacity(0.35))
                }
                Text(callStatusText)
                    .font(.system(size: 15, weight: .regular))
                    .foregroundStyle(muted ? Color.orange.opacity(0.9) : .white.opacity(0.68))
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("voice-call-status")
            }
            .padding(.top, 10)

            Text(persona.name)
                .font(.system(size: 34, weight: .semibold))
                .foregroundStyle(.white)
                .multilineTextAlignment(.center)

            PersonaAvatarView(symbol: persona.avatarSymbol, photo: persona.avatar, size: 96)
                .overlay(Circle().strokeBorder(.white.opacity(0.14), lineWidth: 1))
                .scaleEffect(recorder != nil && !muted ? 1.0 + CGFloat(microphoneLevel) * 0.035 : 1.0)
                .animation(.easeOut(duration: 0.14), value: microphoneLevel)
                .padding(.top, 12)
                .accessibilityHidden(true)
        }
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder
    private var callLiveSubtitleDeck: some View {
        if !transcript.isEmpty || !reply.isEmpty || !keypadReply.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                if !transcript.isEmpty {
                    callTranscriptBubble(l10n.t("我"), transcript, "voice-call-transcript")
                }
                if !reply.isEmpty {
                    callTranscriptBubble(persona.name, reply, "voice-call-reply")
                }
                if !keypadReply.isEmpty {
                    callTranscriptBubble(persona.name, keypadReply, "voice-call-text-reply")
                }
            }
            .padding(.top, 8)
        }
    }

    @ViewBuilder
    private var callNotices: some View {
        if let prompt = callPrompt {
            VStack(spacing: 8) {
                Text(prompt.message)
                    .font(.footnote)
                    .foregroundStyle(.white.opacity(0.88))
                    .accessibilityIdentifier("voice-call-unavailable-reason")
                Button(prompt.title) { handle(prompt.kind) }
                    .buttonStyle(.borderedProminent)
                    .tint(.white.opacity(0.22))
                    .controlSize(.small)
                    .accessibilityIdentifier(prompt.identifier)
            }
            .padding(12)
            .frame(maxWidth: .infinity)
            .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .multilineTextAlignment(.center)
        }
        if systemCalls.isActive {
            Label(l10n.t("系统通话进行中，结束后可重新开始聆听。"), systemImage: "phone.fill")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .accessibilityIdentifier("voice-system-call-active")
        }
        if let errorText, callPrompt?.message != errorText,
           !(systemCalls.isActive && errorText == VoiceCallFailure.systemCallActive.message) {
            Text(errorText)
                .font(.footnote)
                .foregroundStyle(.white.opacity(0.82))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(.white.opacity(0.10), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .accessibilityIdentifier("voice-call-error")
        }
    }

    private var canStartListening: Bool {
        !isBusy && !muted && !systemCalls.isActive && readiness.reason == nil &&
            callTask == nil && !callKit.isEnding
    }

    private var callControls: some View {
        VStack(spacing: 18) {
            if isBusy {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) { listeningControls }
                    VStack(spacing: 6) { listeningControls }
                }
            }

            let usingSpeaker = voiceAudioReady ? speakerEnabled : speakerPreferred
            // 原生电话 2×3 圆形磨砂按键矩阵
            VStack(spacing: 18) {
                HStack(alignment: .top, spacing: 20) {
                    callRoundButton(
                        l10n.t("静音"),
                        muted ? "mic.slash.fill" : "mic.fill",
                        "voice-call-mute",
                        active: muted
                    ) {
                        muted.toggle()
                    }
                    callRoundButton(
                        l10n.t("键盘"),
                        "circle.grid.3x3.fill",
                        "voice-call-keypad",
                        active: showingKeypad
                    ) {
                        showingKeypad = true
                    }
                    callRoundButton(
                        l10n.t("免提"),
                        usingSpeaker ? "speaker.wave.3.fill" : "speaker.wave.1.fill",
                        "voice-call-speaker",
                        active: usingSpeaker
                    ) {
                        setSpeaker(!usingSpeaker)
                    }
                }

                HStack(alignment: .top, spacing: 20) {
                    callRoundButton(
                        isBusy ? l10n.t("通话中") : l10n.t("讲话"),
                        isBusy ? "waveform" : "mic",
                        "voice-call-start",
                        active: isBusy,
                        disabled: !canStartListening
                    ) {
                        startCall()
                    }
                    callRoundButton(
                        l10n.t("连续通话"),
                        "repeat",
                        "voice-call-continuous",
                        active: continuous
                    ) {
                        continuous.toggle()
                    }
                    callRoundButton(
                        l10n.t("更多"),
                        "slider.horizontal.3",
                        "voice-call-voice-options",
                        active: showingCallSettings
                    ) {
                        showingCallSettings = true
                    }
                }
            }
            .frame(maxWidth: 336)

            // 居中 72pt 经典系统挂断红键（纯平质感，无霓虹阴影）
            Button(action: hangUp) {
                Image(systemName: "phone.down.fill")
                    .font(.system(size: 28, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 72, height: 72)
                    .background(Color(red: 0.99, green: 0.23, blue: 0.19), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(l10n.t("挂断"))
            .accessibilityIdentifier("voice-call-hangup")
            .padding(.top, 6)
        }
    }

    @ViewBuilder
    private var listeningControls: some View {
        if recorder != nil {
            callSmallButton(l10n.t("结束这句"), "waveform", "voice-call-finish-utterance") {
                finishCapture()
            }
        } else if machine.stage == .speaking, !muted {
            callSmallButton(l10n.t("打断播报并说话"), "mic", "voice-call-interrupt") {
                interruptSpeech = true
                stopSpeech()
            }
        }
        callSmallButton(l10n.t("取消本次聆听"), "pause.fill", "voice-call-cancel") {
            resumeAfterMute = false
            stopListening(.cancelled)
        }
    }

    /// 入口体检失败时给出明确原因 + 直达配置入口；麦克风不可用时仍可用键盘文字输入。
    private var callPrompt: VoicePrompt? {
        guard case let .unavailable(failure) = readiness else { return nil }
        switch failure {
        case .permissionUndetermined, .permissionDenied, .speechPermissionDenied:
            return VoicePrompt(message: failure.message, title: l10n.t("打开系统设置"),
                               identifier: "voice-call-open-settings", kind: .openSettings)
        case .modelMissing(let name) where name.hasPrefix("iOS 系统"):
            return VoicePrompt(message: failure.message, title: l10n.t("通话设置"),
                               identifier: "voice-call-language-settings", kind: .callSettings)
        case .modelMissing, .modelLFSPointer:
            return VoicePrompt(message: failure.message, title: l10n.t("配置语音模型"),
                               identifier: "voice-call-configure-speech", kind: .configureSpeech)
        case .noReplyModel:
            return VoicePrompt(message: failure.message, title: l10n.t("选择回复模型"),
                               identifier: "voice-call-configure-reply", kind: .configureReply)
        default:
            return VoicePrompt(message: failure.message, title: l10n.t("重新检查"),
                               identifier: "voice-call-recheck", kind: .recheck)
        }
    }

    @MainActor
    private func handle(_ kind: VoicePromptKind) {
        switch kind {
        case .openSettings:
            guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
            UIApplication.shared.open(url)
        case .callSettings:
            showingCallSettings = true
        case .configureSpeech:
            showingVoiceModels = true
        case .configureReply:
            showingLocalModels = true
        case .recheck:
            refreshReadiness()
        }
    }

    /// 文字键盘按「聊天当前回复来源」发送；本机语音转写仍走 localVoice: true，
    /// 保持仅本机消息不上传云端的隐私边界。
    @MainActor
    private func sendKeypadText() {
        let text = keypadDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, !keypadAwaitingReply else { return }
        keypadDraft = ""
        keypadReply = ""
        keypadMessageCount = store.visibleConversations
            .first(where: { $0.id == conversationID })?.messages.count ?? 0
        guard store.send(text, attachments: [], in: conversationID,
                         deepThinking: store.deepThinking) else {
            errorText = VoiceCallFailure.modelBusy.message
            return
        }
        keypadAwaitingReply = true
    }

    private var keypadSheet: some View {
        NavigationStack {
            VStack(spacing: 14) {
                Text(l10n.t("用文字继续通话"))
                    .font(.headline)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(l10n.t("麦克风不可用时也可以用文字；按聊天当前回复来源发送。"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                TextField(l10n.t("输入消息"), text: $keypadDraft, axis: .vertical)
                    .textFieldStyle(.roundedBorder)
                    .lineLimit(2...5)
                    .accessibilityIdentifier("voice-call-keypad-input")
                Button(l10n.t("发送")) { sendKeypadText() }
                    .buttonStyle(.borderedProminent)
                    .disabled(keypadDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                              || keypadAwaitingReply)
                    .accessibilityIdentifier("voice-call-keypad-send")
                if keypadAwaitingReply {
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.small)
                        Text(l10n.t("角色正在回复…")).font(.caption).foregroundStyle(.secondary)
                    }
                }
                if !keypadReply.isEmpty {
                    ScrollView {
                        Text(keypadReply)
                            .font(.body)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .frame(maxHeight: 180)
                    .accessibilityIdentifier("voice-call-keypad-reply")
                }
                Spacer()
            }
            .padding()
            .navigationTitle(l10n.t("键盘"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("完成")) { showingKeypad = false }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .environment(l10n)
    }

    private func voiceQualityLabel(_ voice: AVSpeechSynthesisVoice) -> String {
        let tier: String
        switch voice.quality {
        case .premium: tier = "Premium 高清神经声线"
        case .enhanced: tier = "Enhanced 增强自然声线"
        default: tier = "标准声线"
        }
        return "\(voice.name) · \(tier)"
    }

    private var callSettingsSheet: some View {
        let current = activePersona
        let currentProfile = activeVoiceProfile
        let resolvedVoiceName = currentProfile.voiceIdentifier.isEmpty
            ? nil
            : AVSpeechSynthesisVoice(identifier: currentProfile.voiceIdentifier)?.name
        return NavigationStack {
            Form {
                Section {
                    NavigationLink {
                        PersonaVoiceCustomizerView(
                            personaName: current.name,
                            personaAvatarSymbol: current.avatarSymbol,
                            personaAvatarPhoto: current.avatar,
                            store: store,
                            profile: Binding(
                                get: { activeVoiceProfile },
                                set: { next in
                                    var updated = activePersona
                                    updated.voiceProfile = next.isDefault ? nil : next
                                    _ = store.savePersona(updated)
                                }
                            )
                        )
                    } label: {
                        HStack(spacing: 12) {
                            PersonaAvatarView(
                                symbol: current.avatarSymbol,
                                photo: current.avatar,
                                size: 40,
                                name: current.name
                            )
                            VStack(alignment: .leading, spacing: 2) {
                                Text(l10n.format("%@ 的专属音色", current.name))
                                    .font(.body.weight(.medium))
                                Text(currentProfile.summaryLabel(resolvedVoiceName: resolvedVoiceName))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .accessibilityIdentifier("voice-call-persona-timbre")
                } header: {
                    Text(l10n.t("角色音色定制"))
                } footer: {
                    Text(l10n.t("每个角色均可独立定制声线气质、音调、语速或接入高拟真自定义音色，改完下一句立即生效。"))
                }

                Section {
                    Picker(l10n.t("识别语言"), selection: $language) {
                        ForEach(VoiceLanguage.allCases) { item in Text(item.title).tag(item) }
                    }
                    .disabled(isBusy)

                    Picker(l10n.t("识别方案"), selection: $engineMode) {
                        ForEach(VoiceRecognitionEngineMode.allCases) { mode in
                            Text(mode.title).tag(mode)
                        }
                    }
                    .disabled(isBusy)

                    NavigationLink(l10n.t("离线语音包管理")) { VoiceModelsScreen() }
                        .disabled(isBusy)
                } header: {
                    Text(l10n.t("语音识别"))
                } footer: {
                    Text(engineMode.detailDescription)
                }

                Section {
                    Toggle(l10n.t("连续通话（免手动按键）"), isOn: $continuous)
                    Toggle(l10n.t("优先使用扬声器（免提）"), isOn: Binding(
                        get: { speakerPreferred }, set: { setSpeaker($0) }
                    ))
                    Toggle(l10n.t("显示通话实时字幕"), isOn: $subtitlesVisible)
                } header: {
                    Text(l10n.t("通话体验"))
                }
            }
            .navigationTitle(l10n.t("通话设置"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("完成")) { showingCallSettings = false }
                }
            }
        }
        .environment(models)
        .environment(l10n)
    }

    @ViewBuilder
    private func callTranscriptBubble(
        _ title: String,
        _ text: String,
        _ identifier: String
    ) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title)
                .font(.caption2.weight(.medium))
                .foregroundStyle(.white.opacity(0.52))
            Text(text)
                .font(.subheadline)
                .foregroundStyle(.white.opacity(0.92))
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .accessibilityIdentifier(identifier)
    }

    @ViewBuilder
    private func callSmallButton(_ title: String, _ symbol: String, _ identifier: String,
                                 action: @escaping @MainActor () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: symbol)
                .font(.caption.weight(.semibold))
                .padding(.horizontal, 14)
                .frame(minHeight: 38)
        }
        .buttonStyle(.borderedProminent)
        .buttonBorderShape(.capsule)
        .tint(.white.opacity(0.18))
        .accessibilityIdentifier(identifier)
    }

    private func callRoundButton(_ title: String, _ symbol: String, _ identifier: String,
                                 active: Bool, destructive: Bool = false,
                                 disabled: Bool = false,
                                 action: @escaping @MainActor () -> Void) -> some View {
        let fill: Color = destructive
            ? .red
            : (active ? .white : .white.opacity(disabled ? 0.06 : 0.14))
        let ink: Color = active && !destructive
            ? .black
            : .white.opacity(disabled ? 0.35 : 0.95)
        return VStack(spacing: 7) {
            Button(action: action) {
                Image(systemName: symbol)
                    .font(.system(size: 23, weight: .medium))
                    .foregroundStyle(ink)
                    .frame(width: 64, height: 64)
                    .background(fill, in: Circle())
                    .overlay(
                        Circle()
                            .strokeBorder(.white.opacity(active ? 0 : 0.12), lineWidth: 0.8)
                    )
            }
            .buttonStyle(.plain)
            .disabled(disabled)
            .accessibilityLabel(title)
            .accessibilityIdentifier(identifier)
            .accessibilityAddTraits(active ? .isSelected : [])
            Text(title)
                .font(.caption2.weight(.medium))
                .foregroundStyle(.white.opacity(disabled ? 0.38 : 0.78))
                .lineLimit(1)
                .multilineTextAlignment(.center)
                .accessibilityHidden(true)
        }
        .frame(maxWidth: .infinity)
    }
}

// MARK: - 角色专属自定义高拟真 TTS 客户端（兼容 OpenAI /v1/audio/speech）

enum CustomSpeechAPIClient {
    enum Failure: LocalizedError {
        case invalidConfig
        case http(Int, String)
        case emptyAudio

        var errorDescription: String? {
            switch self {
            case .invalidConfig:
                "自定义音色配置不完整，请填写有效的接口地址与音色 ID。"
            case .http(let code, let detail):
                detail.isEmpty ? "语音合成接口返回错误（HTTP \(code)）。" : "语音合成失败（HTTP \(code)）：\(detail)"
            case .emptyAudio:
                "接口未返回有效音频数据。"
            }
        }
    }

    static func synthesize(text: String, profile: PersonaVoiceProfile) async throws -> Data {
        guard let url = profile.resolvedSpeechURL, !profile.customVoice.isEmpty else {
            throw Failure.invalidConfig
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.timeoutInterval = 22
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if !profile.customAPIKey.isEmpty {
            request.setValue("Bearer \(profile.customAPIKey)", forHTTPHeaderField: "Authorization")
        }
        var payload: [String: Any] = [
            "input": text,
            "voice": profile.customVoice,
            "response_format": "mp3",
            "speed": PersonaVoiceProfile.clampRate(profile.speechRate)
        ]
        if !profile.customModel.isEmpty {
            payload["model"] = profile.customModel
        } else {
            payload["model"] = "tts-1"
        }
        request.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw Failure.emptyAudio
        }
        guard (200...299).contains(http.statusCode) else {
            let preview = String(data: data.prefix(240), encoding: .utf8)?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            throw Failure.http(http.statusCode, preview)
        }
        guard data.count > 64 else {
            throw Failure.emptyAudio
        }
        return data
    }
}

// MARK: - 角色音色定制面板（供角色编辑页、资料卡与通话中复用）

struct PersonaVoiceCustomizerView: View {
    let personaName: String
    let personaAvatarSymbol: String?
    let personaAvatarPhoto: ImageAttachment?
    let store: ChatStore?
    @Binding var profile: PersonaVoiceProfile

    @Environment(AppLanguageStore.self) private var l10n
    @AppStorage("lumaVoiceLanguage") private var language = VoiceLanguage.mandarin

    @State private var auditionSynth = AVSpeechSynthesizer()
    @State private var auditionPlayer: AVAudioPlayer?
    @State private var auditionTask: Task<Void, Never>?
    @State private var isAuditioning = false
    @State private var auditionError: String?

    private var candidateVoices: [AVSpeechSynthesisVoice] {
        VoiceCallScreen.availableVoices(for: language)
    }

    private var resolvedVoiceName: String? {
        guard !profile.voiceIdentifier.isEmpty else { return nil }
        return AVSpeechSynthesisVoice(identifier: profile.voiceIdentifier)?.name
    }

    private func voiceRowLabel(_ voice: AVSpeechSynthesisVoice) -> String {
        var parts: [String] = [voice.name]
        switch voice.gender {
        case .female: parts.append(l10n.t("女声"))
        case .male: parts.append(l10n.t("男声"))
        default: break
        }
        switch voice.quality {
        case .premium: parts.append(l10n.t("高清"))
        case .enhanced: parts.append(l10n.t("增强"))
        default: break
        }
        return parts.joined(separator: " · ")
    }

    var body: some View {
        Form {
            // 顶部角色名片 + 实时试听按钮
            Section {
                HStack(spacing: 14) {
                    PersonaAvatarView(
                        symbol: personaAvatarSymbol,
                        photo: personaAvatarPhoto,
                        size: 56,
                        name: personaName,
                        cornerRadius: 10
                    )
                    VStack(alignment: .leading, spacing: 4) {
                        Text(personaName.isEmpty ? l10n.t("当前角色") : personaName)
                            .font(.headline)
                        Text(profile.summaryLabel(resolvedVoiceName: resolvedVoiceName))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                }
                .padding(.vertical, 2)

                Button {
                    if isAuditioning {
                        stopAudition()
                    } else {
                        startAudition()
                    }
                } label: {
                    HStack {
                        Label(
                            isAuditioning ? l10n.t("停止试听") : l10n.t("试听当前角色音色"),
                            systemImage: isAuditioning ? "stop.circle.fill" : "play.circle.fill"
                        )
                        .font(.body.weight(.medium))
                        Spacer()
                        if isAuditioning {
                            ProgressView().controlSize(.small)
                        }
                    }
                }
                .accessibilityIdentifier("persona-voice-audition")

                if let auditionError {
                    Text(auditionError)
                        .font(.caption)
                        .foregroundStyle(.red)
                }
            }

            // 音色来源切换
            Section {
                Picker(l10n.t("合成方式"), selection: $profile.mode) {
                    ForEach(PersonaVoiceMode.allCases) { mode in
                        Text(l10n.t(mode.title)).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
            } header: {
                Text(l10n.t("音色来源"))
            }

            if profile.mode == .onDevice {
                // 7 套角色声线气质预设
                Section {
                    ForEach(VoiceTimbrePreset.allCases) { preset in
                        Button {
                            profile.applyPreset(preset)
                        } label: {
                            HStack(spacing: 12) {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(l10n.t(preset.title))
                                        .foregroundStyle(.primary)
                                    Text(l10n.t(preset.subtitle))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if profile.preset == preset && profile.voiceIdentifier.isEmpty {
                                    Image(systemName: "checkmark")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                        }
                        .accessibilityIdentifier("persona-voice-preset-\(preset.rawValue)")
                    }
                } header: {
                    Text(l10n.t("声线气质预设"))
                }

                // 指定具体系统声线 + 音调/语速精调
                Section {
                    Picker(l10n.t("指定系统声线"), selection: $profile.voiceIdentifier) {
                        Text(l10n.t("按预设气质自动匹配")).tag("")
                        ForEach(candidateVoices, id: \.identifier) { voice in
                            Text(voiceRowLabel(voice)).tag(voice.identifier)
                        }
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(l10n.t("音调高低"))
                            Spacer()
                            Text(String(format: "%.2f×", profile.pitch))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $profile.pitch, in: PersonaVoiceProfile.pitchRange, step: 0.02)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(l10n.t("说话语速"))
                            Spacer()
                            Text(String(format: "%.2f×", profile.speechRate))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $profile.speechRate, in: PersonaVoiceProfile.rateRange, step: 0.02)
                    }

                    Button(l10n.t("恢复默认声线"), role: .destructive) {
                        profile = PersonaVoiceProfile()
                    }
                    .disabled(profile.isDefault)
                } header: {
                    Text(l10n.t("声线精调"))
                } footer: {
                    Text(l10n.t("完全离线可用。可在 iPhone「设置 → 辅助功能 → 朗读内容 → 声音」下载增强/高清自然人声或个人声音，下载后会直接出现在上方列表。"))
                }
            } else {
                // 自定义高拟真云端/自建音色（OpenAI Speech / CosyVoice2 / Fish Audio）
                Section {
                    HStack(spacing: 8) {
                        Button(l10n.t("硅基 CosyVoice2")) {
                            profile.customEndpoint = "https://api.siliconflow.cn/v1/audio/speech"
                            profile.customModel = "FunAudioLLM/CosyVoice2-0.5B"
                            if profile.customVoice.isEmpty {
                                profile.customVoice = "FunAudioLLM/CosyVoice2-0.5B:anna"
                            }
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)

                        Button(l10n.t("OpenAI TTS")) {
                            profile.customEndpoint = "https://api.openai.com/v1/audio/speech"
                            profile.customModel = "gpt-4o-mini-tts"
                            if profile.customVoice.isEmpty {
                                profile.customVoice = "nova"
                            }
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                    }

                    TextField(l10n.t("接口地址（支持 /v1/audio/speech）"), text: $profile.customEndpoint)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    SecureField(l10n.t("API Key（局域网自建可留空）"), text: $profile.customAPIKey)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField(l10n.t("语音模型（如 FunAudioLLM/CosyVoice2-0.5B）"), text: $profile.customModel)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField(l10n.t("音色 ID / 克隆音色名"), text: $profile.customVoice)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(l10n.t("说话语速"))
                            Spacer()
                            Text(String(format: "%.2f×", profile.speechRate))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $profile.speechRate, in: PersonaVoiceProfile.rateRange, step: 0.02)
                    }
                } header: {
                    Text(l10n.t("高拟真 / 克隆音色接口"))
                } footer: {
                    Text(l10n.t("兼容 OpenAI Speech、硅基流动 CosyVoice2、Fish Audio 与自建克隆 TTS 接口。通话时若遇网络波动会自动无缝回退本机定制声线。"))
                }
            }

            Section {
                TextField(
                    l10n.format("你好，我是%@，这是我为你定制的通话声音。", personaName.isEmpty ? "Luma" : personaName),
                    text: $profile.sampleLine,
                    axis: .vertical
                )
                .lineLimit(1...3)
            } header: {
                Text(l10n.t("试听台词（可选）"))
            }
        }
        .navigationTitle(l10n.t("角色音色定制"))
        .navigationBarTitleDisplayMode(.inline)
        .onDisappear { stopAudition() }
    }

    private func startAudition() {
        stopAudition()
        auditionError = nil
        let sample = profile.sampleLine.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? l10n.format("你好，我是%@，这是我现在的通话声音，听起来还习惯吗？", personaName.isEmpty ? "Luma" : personaName)
            : profile.sampleLine
        let currentProfile = profile
        isAuditioning = true

        auditionTask = Task { @MainActor in
            defer {
                if !Task.isCancelled {
                    auditionPlayer?.stop()
                    auditionPlayer = nil
                    auditionTask = nil
                    isAuditioning = false
                }
            }
            if currentProfile.mode == .customAPI {
                do {
                    let data = try await CustomSpeechAPIClient.synthesize(text: sample, profile: currentProfile)
                    guard !Task.isCancelled else { return }
                    // The call owns the shared audio session when this sheet is opened in a call.
                    let player = try AVAudioPlayer(data: data)
                    player.prepareToPlay()
                    auditionPlayer = player
                    guard player.play() else {
                        auditionError = l10n.t("音频播放失败，请检查返回格式是否为 MP3/WAV。")
                        return
                    }
                    while player.isPlaying && !Task.isCancelled {
                        try? await Task.sleep(for: .milliseconds(120))
                    }
                    return
                } catch {
                    if Task.isCancelled { return }
                    auditionError = error.localizedDescription
                    return
                }
            }

            let utterance = AVSpeechUtterance(string: sample)
            utterance.voice = VoiceCallScreen.bestSynthesisVoice(
                for: language,
                preferredIdentifier: currentProfile.voiceIdentifier,
                genderHint: currentProfile.voiceIdentifier.isEmpty ? currentProfile.preset.genderHint : nil
            )
            utterance.rate = min(
                AVSpeechUtteranceMaximumSpeechRate,
                max(AVSpeechUtteranceMinimumSpeechRate, AVSpeechUtteranceDefaultSpeechRate * Float(currentProfile.speechRate))
            )
            utterance.pitchMultiplier = Float(PersonaVoiceProfile.clampPitch(currentProfile.pitch))
            _ = lumaCatchObjCException { auditionSynth.speak(utterance) }
            try? await Task.sleep(for: .milliseconds(250))
            var ticks = 0
            while auditionSynth.isSpeaking && !Task.isCancelled && ticks < 200 {
                try? await Task.sleep(for: .milliseconds(150))
                ticks += 1
            }
        }
    }

    private func stopAudition() {
        auditionTask?.cancel()
        auditionTask = nil
        auditionPlayer?.stop()
        auditionPlayer = nil
        _ = lumaCatchObjCException { auditionSynth.stopSpeaking(at: .immediate) }
        isAuditioning = false
    }
}

struct PersonaVoiceCustomizerSheet: View {
    let store: ChatStore
    let persona: Persona

    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    @State private var draftProfile: PersonaVoiceProfile

    init(store: ChatStore, persona: Persona) {
        self.store = store
        self.persona = persona
        _draftProfile = State(initialValue: persona.voiceProfile ?? PersonaVoiceProfile())
    }

    var body: some View {
        NavigationStack {
            PersonaVoiceCustomizerView(
                personaName: persona.name,
                personaAvatarSymbol: persona.avatarSymbol,
                personaAvatarPhoto: persona.avatar,
                store: store,
                profile: $draftProfile
            )
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(l10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("保存")) {
                        var updated = store.visiblePersonas.first(where: { $0.id == persona.id }) ?? persona
                        updated.voiceProfile = draftProfile.isDefault ? nil : draftProfile
                        _ = store.savePersona(updated)
                        dismiss()
                    }
                    .accessibilityIdentifier("persona-voice-save")
                }
            }
        }
        .environment(l10n)
    }
}
