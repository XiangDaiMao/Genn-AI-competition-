import ActivityKit
import Foundation
import UIKit

/// A transcript-rich companion to the native CallKit call indicator.
/// Its state only includes recognized spoken text (never microphone audio).
/// The OS controls which of concurrent Live Activities is prominent on the Island.
@MainActor
final class VoiceCallLiveActivityCenter {
    static let shared = VoiceCallLiveActivityCenter()

    private struct Session {
        let call: UUID
        let conversation: UUID
        var activityID: String?
        var state: VoiceCallLiveAttributes.ContentState
        var update: Task<Void, Never>?
    }

    private var session: Session?

    func begin(call: UUID, conversation: UUID, personaName: String, chinese: Bool) {
        if let existing = session {
            if existing.call == call { return }
            end(call: existing.call)
        }

        let initial = VoiceCallLiveAttributes.ContentState(phase: .connecting)
        var activityID: String?
        if UIApplication.shared.applicationState == .active,
           ActivityAuthorizationInfo().areActivitiesEnabled {
            let attributes = VoiceCallLiveAttributes(
                call: call, conversation: conversation,
                personaName: VoiceCallLiveAttributes.excerpt(personaName, limit: 45),
                chinese: chinese
            )
            activityID = try? Activity.request(
                attributes: attributes, content: content(initial), pushType: nil
            ).id
        }
        session = Session(call: call, conversation: conversation,
                          activityID: activityID, state: initial)
    }

    func update(call: UUID, phase: VoiceCallLivePhase? = nil,
                userUtterance: String? = nil, assistantReply: String? = nil) {
        guard var current = session, current.call == call else { return }
        if let phase { current.state.phase = phase }
        if let userUtterance {
            let trimmed = VoiceCallLiveAttributes.excerpt(userUtterance)
            if !trimmed.isEmpty, trimmed != current.state.lastUserUtterance {
                current.state.turnCount += 1
            }
            current.state.lastUserUtterance = trimmed
            // Reply content belongs to the previous turn until a new reply arrives.
            current.state.lastAssistantReply = ""
        }
        if let assistantReply {
            current.state.lastAssistantReply = VoiceCallLiveAttributes.excerpt(assistantReply, limit: 160)
        }
        if let activityID = current.activityID {
            let previous = current.update
            let snapshot = content(current.state)
            current.update = Task {
                await previous?.value
                await Self.updateActivity(activityID, snapshot: snapshot)
            }
        }
        session = current
    }

    func end(call: UUID) {
        guard let current = session, current.call == call else { return }
        session = nil
        guard let activityID = current.activityID else { return }
        var finalState = current.state
        finalState.phase = .ended
        let finalContent = content(finalState)
        Task {
            await current.update?.value
            // Remove private conversation text immediately when the call ends.
            await Self.endActivity(activityID, snapshot: finalContent)
            // 清理同一通话可能残留的旧 Activity（例如界面重建产生的重复实例），
            // 否则灵动岛会一直保留到最后一次 App 进入前台才消失。
            await reconcileOrphans()
        }
    }

    /// App relaunch: clean up abandoned activities after a crash or forced stop.
    func reconcileOrphans() async {
        let active = session?.call
        let staleIDs = Activity<VoiceCallLiveAttributes>.activities.filter {
            $0.attributes.call != active && $0.activityState != .ended && $0.activityState != .dismissed
        }.map(\.id)
        for id in staleIDs {
            await Self.endActivity(id)
        }
    }

    private func content(_ state: VoiceCallLiveAttributes.ContentState)
        -> ActivityContent<VoiceCallLiveAttributes.ContentState> {
        ActivityContent(state: state, staleDate: Date().addingTimeInterval(120),
                        relevanceScore: 100)
    }

    private nonisolated static func updateActivity(
        _ id: String, snapshot: ActivityContent<VoiceCallLiveAttributes.ContentState>
    ) async {
        await Activity<VoiceCallLiveAttributes>.activities.first { $0.id == id }?.update(snapshot)
    }

    private nonisolated static func endActivity(
        _ id: String, snapshot: ActivityContent<VoiceCallLiveAttributes.ContentState>? = nil
    ) async {
        await Activity<VoiceCallLiveAttributes>.activities.first { $0.id == id }?
            .end(snapshot, dismissalPolicy: .immediate)
    }
}
