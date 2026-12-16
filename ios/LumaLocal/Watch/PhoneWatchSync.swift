import Foundation
import OSLog
import WatchConnectivity

/// WCSession's legacy reply closure does not promise Sendable. It is called
/// exactly once by the receiver, after copying primitive request fields.
private struct WatchReplyHandler: @unchecked Sendable {
    let send: ([String: Any]) -> Void
}

@MainActor
final class PhoneWatchSync: NSObject, WCSessionDelegate {
    static let preferenceKey = "luma.watchInboxEnabled"
    static let cloudConsentKey = "luma.watchStandaloneCloudEnabled"
    static let cloudConsentContextKey = "genn.watch-cloud-consent.v1"
    private let logger = Logger(subsystem: "com.luma.local", category: "WatchConnectivity")
    private var snapshot = WatchInboxSnapshot.disabled
    private var cloudConsent = false
    private var session: WCSession?
    private weak var store: ChatStore?

    func bind(_ store: ChatStore) {
        self.store = store
    }

    func update(_ snapshot: WatchInboxSnapshot, cloudConsent: Bool = false) {
        self.snapshot = snapshot
        self.cloudConsent = cloudConsent
        if session == nil, WCSession.isSupported() {
            let session = WCSession.default
            self.session = session
            session.delegate = self
            session.activate()
        }
        publish()
    }

    private func publish() {
        guard let session, session.activationState == .activated,
              session.isPaired,
              let data = try? JSONEncoder().encode(snapshot) else { return }
        if !session.isWatchAppInstalled {
            // Devicectl / direct installs do not always flip this flag, but the
            // context still lands once the Watch app is on the wrist.
            logger.notice("Watch app not reported as installed; publishing the inbox anyway")
        }
        // Application context keeps only the latest list while the Watch is offline.
        do {
            try session.updateApplicationContext([
                WatchInboxSnapshot.contextKey: data,
                Self.cloudConsentContextKey: cloudConsent
            ])
        } catch {
            logger.error("Could not sync the Watch inbox: \(String(describing: type(of: error)))")
        }
    }


    private func receiveFromWatch(action: String?, conversationIDText: String?, rawText: String?,
                                  payload: Data? = nil) -> [String: Any] {
        guard UserDefaults.standard.bool(forKey: Self.preferenceKey), let store else {
            return ["ok": false, "notice": "请先在 iPhone 打开会话同步。"]
        }
        guard let idText = conversationIDText,
              let conversationID = UUID(uuidString: idText),
              store.visibleConversations.contains(where: { $0.id == conversationID }) else {
            return ["ok": false, "notice": "会话已不存在或属于其他身份。"]
        }
        if action == "sync-independent" || action == "pull-history" {
            guard cloudConsent else {
                return ["ok": false, "notice": "独立云端同步未授权。"]
            }
            var acknowledged: [UUID] = []
            if action == "sync-independent" {
                guard let payload, payload.count <= 110_000,
                      let turns = try? JSONDecoder().decode([WatchSyncedTurn].self, from: payload) else {
                    return ["ok": false, "notice": "无法解码手表聊天记录。"]
                }
                acknowledged = store.importWatchTextHistory(turns, in: conversationID)
                guard acknowledged.count == turns.count else {
                    return ["ok": false, "notice": "本次同步未完成，会在下次连接时重试。"]
                }
            }
            guard let history = store.exportWatchTextHistory(in: conversationID),
                  let encoded = try? JSONEncoder().encode(history) else {
                return ["ok": false, "notice": "无法读取 iPhone 聊天记录。"]
            }
            return ["ok": true, "ids": acknowledged.map(\.uuidString), "history": encoded,
                    "notice": "手表与 iPhone 文字记录已同步。"]
        }
        if action == "provision-standalone" {
            guard cloudConsent, let config = store.watchIndependentCloudConfiguration(for: conversationID) else {
                return ["ok": false, "notice": "请先在 iPhone 开启独立云端授权并选择 OpenAI 兼容云端模型。"]
            }
            var response: [String: Any] = ["ok": true, "notice": "已提供独立云端配置。"]
            for (key, value) in config { response[key] = value }
            return response
        }
        if action == "request-snapshot" {
            // The Watch pulls on launch/refresh, so it never waits for the next change.
            publish()
            guard let data = try? JSONEncoder().encode(snapshot) else {
                return ["ok": false, "notice": "iPhone 无法生成会话快照。"]
            }
            return ["ok": true, "snapshot": data]
        }
        guard action == "send-text", let raw = rawText else {
            return ["ok": false, "notice": "不支持此操作。"]
        }
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, text.count <= 2000 else {
            return ["ok": false, "notice": "请输入 1～2000 字。"]
        }
        guard store.send(text, in: conversationID) else {
            return ["ok": false, "notice": store.error ?? "当前模型正在回复或无法使用，请稍后重试。"]
        }
        update(store.watchInboxSnapshot(
            enabled: true, includePreviews: UserDefaults.standard.bool(forKey: "luma.watchPreviewEnabled")
        ), cloudConsent: cloudConsent)
        return ["ok": true, "notice": "消息已发送，角色正在回复。"]
    }

    nonisolated func session(_ session: WCSession, didReceiveMessage message: [String: Any],
                             replyHandler: @escaping ([String: Any]) -> Void) {
        // Extract Sendable fields before leaving WCSession's delegate executor.
        let action = message["action"] as? String
        let conversationID = message["conversationID"] as? String
        let text = message["text"] as? String
        let payload = message["turns"] as? Data
        let reply = WatchReplyHandler(send: replyHandler)
        Task { @MainActor [weak self, reply] in
            guard let self else {
                reply.send(["ok": false, "notice": "iPhone 应用不可用。"])
                return
            }
            reply.send(self.receiveFromWatch(action: action, conversationIDText: conversationID,
                                            rawText: text, payload: payload))
        }
    }


    /// Offline handoff. The Watch also retries on reachability; UUIDs de-duplicate both paths.
    nonisolated func session(_ session: WCSession, didReceiveUserInfo userInfo: [String: Any]) {
        let action = userInfo["action"] as? String
        let conversation = userInfo["conversationID"] as? String
        let payload = userInfo["turns"] as? Data
        guard action == "sync-independent", let payload else { return }
        Task { @MainActor [weak self] in
            guard let self else { return }
            let outcome = self.receiveFromWatch(action: action, conversationIDText: conversation,
                                                rawText: nil, payload: payload)
            if outcome["ok"] as? Bool == true, let store = self.store {
                self.update(store.watchInboxSnapshot(
                    enabled: true, includePreviews: UserDefaults.standard.bool(forKey: "luma.watchPreviewEnabled")
                ), cloudConsent: self.cloudConsent)
            }
        }
    }

    nonisolated func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState,
                             error: Error?) {
        Task { @MainActor in self.publish() }
    }

    nonisolated func sessionWatchStateDidChange(_ session: WCSession) {
        Task { @MainActor in self.publish() }
    }

    nonisolated func sessionReachabilityDidChange(_ session: WCSession) {
        Task { @MainActor in self.publish() }
    }

    nonisolated func sessionDidBecomeInactive(_ session: WCSession) {}

    nonisolated func sessionDidDeactivate(_ session: WCSession) {
        Task { @MainActor in self.session?.activate() }
    }
}
