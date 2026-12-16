import AVFoundation
import CallKit
import Foundation
import Observation

/// The single system-owned call provider for AI voice conversations.
/// iOS owns the call UI (including the system's ongoing-call Dynamic Island).
/// Do not start a second, decorative Live Activity for the same call.
@MainActor
@Observable
final class VoiceCallKitCoordinator: NSObject, @preconcurrency CXProviderDelegate {
    static let shared = VoiceCallKitCoordinator()

    private(set) var callUUID: UUID?
    private(set) var conversationID: UUID?
    /// A scheduled AI caller is represented by the same CallKit provider as outgoing calls.
    private(set) var incomingPlanID: String?
    private(set) var incomingAnswered = false
    private(set) var audioReady = false
    private(set) var systemMuted = false
    private(set) var connectedAt: Date?
    private(set) var isEnding = false
    private(set) var endedConversationID: UUID?
    private(set) var endedSerial = 0

    @ObservationIgnored private let provider: CXProvider
    @ObservationIgnored private let controller = CXCallController()
    @ObservationIgnored private var incomingAnswerHandler: ((UUID) -> UUID?)?
    @ObservationIgnored private var incomingRejectHandler: (() -> Void)?

    private override init() {
        let config = CXProviderConfiguration()
        config.supportsVideo = false
        config.maximumCallGroups = 1
        config.maximumCallsPerCallGroup = 1
        config.supportedHandleTypes = [.generic]
        config.includesCallsInRecents = false
        provider = CXProvider(configuration: config)
        super.init()
        provider.setDelegate(self, queue: .main)
    }

    var hasCall: Bool { callUUID != nil }

    func isOurCall(_ id: UUID) -> Bool { callUUID == id }

    func isRingingIncoming(planID: String) -> Bool {
        callUUID != nil && incomingPlanID == planID && !incomingAnswered
    }

    /// Present the iOS native incoming-call controls for a genuine, active AI
    /// conversation offer. The caller's own scheduler/notification still owns
    /// background delivery; CallKit does not wake a suspended app on its own.
    /// Preview-mode calls deliberately never reach this method.
    func reportIncoming(
        planID: String,
        personaName: String,
        onAnswer: @escaping (UUID) -> UUID?,
        onReject: @escaping () -> Void
    ) async throws {
        guard callUUID == nil else {
            throw VoiceCallFailure.audioSession("已有一通 Genn AI 通话。")
        }
        let id = UUID()
        callUUID = id
        conversationID = nil
        incomingPlanID = planID
        incomingAnswered = false
        audioReady = false
        systemMuted = false
        connectedAt = nil
        incomingAnswerHandler = onAnswer
        incomingRejectHandler = onReject

        let update = CXCallUpdate()
        update.remoteHandle = CXHandle(type: .generic, value: personaName)
        update.localizedCallerName = personaName
        update.hasVideo = false
        update.supportsHolding = false
        update.supportsGrouping = false
        update.supportsUngrouping = false
        update.supportsDTMF = false
        do {
            try await provider.reportNewIncomingCall(with: id, update: update)
        } catch {
            if callUUID == id { clear() }
            throw error
        }
    }

    /// Keep a timed-out, cancelled, or remotely withdrawn call in sync with the
    /// system call UI; no phantom incoming call remains on the lock screen.
    func endIncomingRinging(planID: String, reason: CXCallEndedReason = .unanswered) {
        guard isRingingIncoming(planID: planID), let id = callUUID else { return }
        provider.reportCall(with: id, endedAt: Date(), reason: reason)
        clear()
    }

    func isCall(for conversation: UUID) -> Bool {
        callUUID != nil && conversationID == conversation
    }

    /// Request an outgoing CallKit call. The microphone only starts after
    /// provider(_:didActivate:) — never before iOS grants the audio session.
    func start(personaName: String, conversation: UUID) async throws {
        guard callUUID == nil else {
            throw VoiceCallFailure.audioSession("已有一通 Genn AI 通话，请先结束。")
        }
        let id = UUID()
        callUUID = id
        conversationID = conversation
        incomingPlanID = nil
        incomingAnswered = false
        incomingAnswerHandler = nil
        incomingRejectHandler = nil
        audioReady = false
        systemMuted = false
        connectedAt = nil
        let handle = CXHandle(type: .generic, value: personaName)
        let action = CXStartCallAction(call: id, handle: handle)
        action.isVideo = false
        do {
            try await controller.request(CXTransaction(action: action))
        } catch {
            if callUUID == id { clear() }
            throw error
        }
    }

    func reportConnected(for conversation: UUID) {
        guard isCall(for: conversation), audioReady, !isEnding,
              connectedAt == nil, let id = callUUID else { return }
        let now = Date()
        connectedAt = now
        if incomingPlanID == nil {
            provider.reportOutgoingCall(with: id, connectedAt: now)
        }
    }

    /// Initiate a real system end-call transaction so the system call UI and
    /// lock-screen/Dynamic Island state are dismissed consistently.
    func end() {
        guard let id = callUUID, !isEnding else { return }
        isEnding = true
        Task {
            do {
                try await controller.request(CXTransaction(action: CXEndCallAction(call: id)))
            } catch {
                if callUUID == id {
                    provider.reportCall(with: id, endedAt: Date(), reason: .failed)
                    clear(notifyEnd: connectedAt != nil)
                }
            }
        }
    }

    func setMuted(_ value: Bool) {
        guard let id = callUUID else { return }
        Task {
            do {
                try await controller.request(CXTransaction(action: CXSetMutedCallAction(call: id, muted: value)))
            } catch {
                // The UI still retains its local mute switch when CallKit refuses.
            }
        }
    }

    private func clear(notifyEnd: Bool = false) {
        let endedConversation = conversationID
        callUUID = nil
        conversationID = nil
        incomingPlanID = nil
        incomingAnswered = false
        incomingAnswerHandler = nil
        incomingRejectHandler = nil
        audioReady = false
        systemMuted = false
        connectedAt = nil
        isEnding = false
        if notifyEnd, let endedConversation {
            endedConversationID = endedConversation
            endedSerial &+= 1
        }
    }

    func providerDidReset(_ provider: CXProvider) {
        let reject = incomingPlanID != nil && !incomingAnswered ? incomingRejectHandler : nil
        clear(notifyEnd: connectedAt != nil)
        reject?()
    }

    func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        guard callUUID == action.callUUID else {
            action.fail()
            return
        }
        let update = CXCallUpdate()
        update.remoteHandle = action.handle
        update.localizedCallerName = action.handle.value
        update.hasVideo = false
        update.supportsHolding = false
        update.supportsGrouping = false
        update.supportsUngrouping = false
        update.supportsDTMF = false
        provider.reportCall(with: action.callUUID, updated: update)
        provider.reportOutgoingCall(with: action.callUUID, startedConnectingAt: Date())
        action.fulfill()
    }

    func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) {
        guard callUUID == action.callUUID, incomingPlanID != nil,
              !incomingAnswered, let accept = incomingAnswerHandler else {
            action.fail()
            return
        }
        do {
            try AVAudioSession.sharedInstance().setCategory(
                .playAndRecord, mode: .default, options: [.allowBluetoothHFP]
            )
        } catch {
            action.fail()
            let reject = incomingRejectHandler
            clear()
            reject?()
            return
        }
        // A real conversation must exist before fulfilling the system action.
        guard let resolvedConversation = accept(action.callUUID) else {
            action.fail()
            let reject = incomingRejectHandler
            clear()
            reject?()
            return
        }
        conversationID = resolvedConversation
        incomingAnswered = true
        connectedAt = Date()
        incomingAnswerHandler = nil
        incomingRejectHandler = nil
        action.fulfill()
    }

    func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        guard callUUID == action.callUUID else { action.fail(); return }
        let reject = incomingPlanID != nil && !incomingAnswered ? incomingRejectHandler : nil
        action.fulfill()
        clear(notifyEnd: connectedAt != nil)
        reject?()
    }

    func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        guard callUUID == action.callUUID else { action.fail(); return }
        systemMuted = action.isMuted
        action.fulfill()
    }

    func provider(_ provider: CXProvider, didActivate audioSession: AVAudioSession) {
        guard callUUID != nil else { return }
        audioReady = true
    }

    func provider(_ provider: CXProvider, didDeactivate audioSession: AVAudioSession) {
        audioReady = false
    }
}
