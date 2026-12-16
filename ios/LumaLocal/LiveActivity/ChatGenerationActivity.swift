import ActivityKit
import UIKit

@MainActor
final class ChatGenerationActivity {
    private struct Session {
        let attempt: UUID
        var activityID: String?
        var phase: ChatGenerationPhase
        var generatedCharacters = 0
        var reportedCharacters = 0
        var lastProgressUpdate = Date.distantPast
        var update: Task<Void, Never>?
    }

    private var session: Session?
    private var backgroundTasks: [UUID: UIBackgroundTaskIdentifier] = [:]

    func begin(attempt: UUID, conversation: UUID, phase: ChatGenerationPhase, chinese: Bool,
               visible: Bool, onExpiration: @escaping @MainActor () -> Void) {
        guard UIApplication.shared.applicationState == .active else { return }
        let lease = UIApplication.shared.beginBackgroundTask(withName: "Genn AI reply") { [weak self] in
            onExpiration()
            self?.releaseBackgroundTask(attempt)
        }
        if lease != .invalid { backgroundTasks[attempt] = lease }
        var activityID: String?
        if visible && ActivityAuthorizationInfo().areActivitiesEnabled {
            let attributes = ChatGenerationAttributes(attempt: attempt, conversation: conversation, chinese: chinese)
            activityID = try? Activity.request(attributes: attributes, content: content(phase), pushType: nil).id
        }
        session = Session(attempt: attempt, activityID: activityID, phase: phase)
    }

    func setPhase(_ phase: ChatGenerationPhase, attempt: UUID) {
        guard var current = session, current.attempt == attempt, current.phase != phase else { return }
        current.phase = phase
        if let activityID = current.activityID {
            let previous = current.update
            let state = content(phase, generatedCharacters: current.generatedCharacters)
            current.update = Task {
                await previous?.value
                await Self.updateActivity(activityID, state: state)
            }
        }
        session = current
    }

    /// Live Activities are system snapshots; throttle updates to avoid one request per streamed token.
    /// Display only a real character count, since total generation length is unknown.
    func setProgress(generatedCharacters: Int, attempt: UUID) {
        guard var current = session, current.attempt == attempt else { return }
        let count = max(0, generatedCharacters)
        guard count > current.generatedCharacters else { return }
        current.generatedCharacters = count
        let now = Date()
        guard count - current.reportedCharacters >= 40,
              now.timeIntervalSince(current.lastProgressUpdate) >= 1.5 else {
            session = current
            return
        }
        current.reportedCharacters = count
        current.lastProgressUpdate = now
        if let activityID = current.activityID {
            let previous = current.update
            let state = content(current.phase, generatedCharacters: count)
            current.update = Task {
                await previous?.value
                await Self.updateActivity(activityID, state: state)
            }
        }
        session = current
    }

    func hide() {
        guard var current = session, let activityID = current.activityID else { return }
        let previous = current.update
        current.update = nil
        current.activityID = nil
        session = current
        Task {
            await previous?.value
            await Self.endActivity(activityID, state: nil, dismissal: .immediate)
        }
    }

    func end(_ attempt: UUID?, phase: ChatGenerationPhase) {
        guard let attempt, let current = session, current.attempt == attempt else { return }
        session = nil
        guard let activityID = current.activityID else {
            releaseBackgroundTask(attempt)
            return
        }
        let state = content(phase, generatedCharacters: current.generatedCharacters)
        let dismissal: ActivityUIDismissalPolicy = phase == .ready
            ? .after(Date().addingTimeInterval(30)) : .immediate
        Task {
            await current.update?.value
            await Self.endActivity(activityID, state: state, dismissal: dismissal)
            releaseBackgroundTask(attempt)
        }
    }

    func endOrphans() async {
        let orphanIDs = Activity<ChatGenerationAttributes>.activities.filter {
            $0.attributes.attempt != session?.attempt && $0.activityState != .ended && $0.activityState != .dismissed
        }.map(\.id)
        for id in orphanIDs {
            await Self.endActivity(id, state: nil, dismissal: .immediate)
        }
    }

    private nonisolated static func updateActivity(_ id: String, state: ActivityContent<ChatGenerationAttributes.ContentState>) async {
        await Activity<ChatGenerationAttributes>.activities.first { $0.id == id }?.update(state)
    }

    private nonisolated static func endActivity(_ id: String, state: ActivityContent<ChatGenerationAttributes.ContentState>?,
                                                dismissal: ActivityUIDismissalPolicy) async {
        await Activity<ChatGenerationAttributes>.activities.first { $0.id == id }?.end(state, dismissalPolicy: dismissal)
    }

    private func content(_ phase: ChatGenerationPhase,
                         generatedCharacters: Int = 0) -> ActivityContent<ChatGenerationAttributes.ContentState> {
        ActivityContent(state: .init(phase: phase, generatedCharacters: generatedCharacters),
                        staleDate: Date().addingTimeInterval(180))
    }

    private func releaseBackgroundTask(_ attempt: UUID) {
        if let task = backgroundTasks.removeValue(forKey: attempt) {
            UIApplication.shared.endBackgroundTask(task)
        }
    }
}
