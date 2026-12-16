import Foundation

// MARK: - Enums & Constants

enum IncomingCallMode: String, Codable, CaseIterable, Sendable {
    case off = "OFF"
    case fixed = "FIXED"
    case aiSmart = "AI_SMART"

    var displayName: String {
        switch self {
        case .off: return "关闭"
        case .fixed: return "固定时间"
        case .aiSmart: return "AI 智能规划"
        }
    }
}

enum IncomingCallPhase: String, Codable, Equatable, Sendable {
    case idle
    case ringing
    case answering
    case rejected
    case missed
    case ended
}

enum IncomingCallSource {
    static let userFixed = "user_fixed"
    static let aiCloud = "ai_cloud"
    static let localTest = "local_test"
    static let serverPush = "server_push"

    static func displayName(for source: String) -> String {
        switch source {
        case userFixed: return "固定时间"
        case aiCloud: return "云端 AI"
        case localTest: return "本地测试"
        case serverPush: return "服务端推送"
        default: return source
        }
    }
}

enum IncomingCallStatus {
    static let pending = "pending"
    static let ringing = "ringing"
    static let answered = "answered"
    static let rejected = "rejected"
    static let missed = "missed"
    static let cancelled = "cancelled"
    static let expired = "expired"

    static let terminal: Set<String> = [
        answered, rejected, missed, cancelled, expired
    ]

    static func displayName(for status: String) -> String {
        switch status {
        case pending: return "等待来电"
        case ringing: return "响铃中"
        case answered: return "已接听"
        case rejected: return "已拒接"
        case missed: return "未接听"
        case cancelled: return "已取消"
        case expired: return "已过期"
        default: return status
        }
    }
}

// MARK: - Settings, Decision & Plan Models

struct IncomingCallSettings: Codable, Equatable, Sendable {
    static let minuteSpacing: Int = 30

    var enabled: Bool
    var pausedAll: Bool
    var mode: IncomingCallMode
    var allowedRoleIds: Set<UUID>
    var userNote: String
    var allowedStartMinute: Int
    var allowedEndMinute: Int
    var quietStartMinute: Int
    var quietEndMinute: Int
    var maxPerDay: Int
    var maxPerWeek: Int
    var cloudDecisionEnabled: Bool
    var privacyAcknowledged: Bool
    var fixedHour: Int
    var fixedMinute: Int

    init(
        enabled: Bool = false,
        pausedAll: Bool = false,
        mode: IncomingCallMode = .off,
        allowedRoleIds: Set<UUID> = [],
        userNote: String = "",
        allowedStartMinute: Int = 18 * 60,
        allowedEndMinute: Int = 23 * 60,
        quietStartMinute: Int = 23 * 60,
        quietEndMinute: Int = 7 * 60,
        maxPerDay: Int = 2,
        maxPerWeek: Int = 7,
        cloudDecisionEnabled: Bool = false,
        privacyAcknowledged: Bool = false,
        fixedHour: Int = 20,
        fixedMinute: Int = 30
    ) {
        self.enabled = enabled
        self.pausedAll = pausedAll
        self.mode = mode
        self.allowedRoleIds = allowedRoleIds
        self.userNote = userNote
        self.allowedStartMinute = allowedStartMinute
        self.allowedEndMinute = allowedEndMinute
        self.quietStartMinute = quietStartMinute
        self.quietEndMinute = quietEndMinute
        self.maxPerDay = maxPerDay
        self.maxPerWeek = maxPerWeek
        self.cloudDecisionEnabled = cloudDecisionEnabled
        self.privacyAcknowledged = privacyAcknowledged
        self.fixedHour = fixedHour
        self.fixedMinute = fixedMinute
    }

    var effectivelyOn: Bool {
        enabled && !pausedAll && mode != .off
    }

    static func formatMinuteOfDay(_ minuteOfDay: Int) -> String {
        let clamped = max(0, min(1439, minuteOfDay))
        let h = clamped / 60
        let m = clamped % 60
        return String(format: "%02d:%02d", h, m)
    }
}

struct IncomingCallDecision: Codable, Equatable, Sendable {
    var schemaVersion: Int
    var planId: String
    var roleId: UUID
    var scheduledAtIso: String
    var timezoneId: String
    var status: String
    var reason: String
    var source: String
    var cancelRequested: Bool

    init(
        schemaVersion: Int = 1,
        planId: String,
        roleId: UUID,
        scheduledAtIso: String,
        timezoneId: String,
        status: String = IncomingCallStatus.pending,
        reason: String = "",
        source: String = IncomingCallSource.userFixed,
        cancelRequested: Bool = false
    ) {
        self.schemaVersion = schemaVersion
        self.planId = planId
        self.roleId = roleId
        self.scheduledAtIso = scheduledAtIso
        self.timezoneId = timezoneId
        self.status = status
        self.reason = reason
        self.source = source
        self.cancelRequested = cancelRequested
    }
}

struct IncomingCallPlan: Codable, Identifiable, Equatable, Sendable {
    var planId: String
    var roleId: UUID
    var conversationId: UUID?
    var scheduledAtMillis: Int64
    var timezoneId: String
    var status: String
    var reason: String
    var source: String
    var createdAtMillis: Int64
    var updatedAtMillis: Int64
    var lastFiredAtMillis: Int64

    var id: String { planId }

    init(
        planId: String,
        roleId: UUID,
        conversationId: UUID? = nil,
        scheduledAtMillis: Int64,
        timezoneId: String = TimeZone.current.identifier,
        status: String = IncomingCallStatus.pending,
        reason: String = "",
        source: String = IncomingCallSource.userFixed,
        createdAtMillis: Int64,
        updatedAtMillis: Int64,
        lastFiredAtMillis: Int64 = 0
    ) {
        self.planId = planId
        self.roleId = roleId
        self.conversationId = conversationId
        self.scheduledAtMillis = scheduledAtMillis
        self.timezoneId = timezoneId
        self.status = status
        self.reason = reason
        self.source = source
        self.createdAtMillis = createdAtMillis
        self.updatedAtMillis = updatedAtMillis
        self.lastFiredAtMillis = lastFiredAtMillis
    }

    var isActive: Bool {
        status == IncomingCallStatus.pending || status == IncomingCallStatus.ringing
    }

    var scheduledDate: Date {
        Date(timeIntervalSince1970: TimeInterval(scheduledAtMillis) / 1000.0)
    }
}

// MARK: - Plan Validator

enum IncomingCallPlanValidator {
    struct Context: Equatable, Sendable {
        var settings: IncomingCallSettings
        var nowMillis: Int64
        var timeZone: TimeZone
        var roleExists: Bool
        var firedToday: Int
        var firedThisWeek: Int
        var pendingScheduledTimes: [Int64]
        var existingPlanIds: Set<String>

        init(
            settings: IncomingCallSettings,
            nowMillis: Int64,
            timeZone: TimeZone = .current,
            roleExists: Bool,
            firedToday: Int = 0,
            firedThisWeek: Int = 0,
            pendingScheduledTimes: [Int64] = [],
            existingPlanIds: Set<String> = []
        ) {
            self.settings = settings
            self.nowMillis = nowMillis
            self.timeZone = timeZone
            self.roleExists = roleExists
            self.firedToday = firedToday
            self.firedThisWeek = firedThisWeek
            self.pendingScheduledTimes = pendingScheduledTimes
            self.existingPlanIds = existingPlanIds
        }
    }

    enum Result: Equatable, Sendable {
        case ok
        case rejected(reason: String)

        var isOk: Bool {
            if case .ok = self { return true }
            return false
        }

        var rejectionReason: String? {
            if case let .rejected(reason) = self { return reason }
            return nil
        }
    }

    static func inWindow(minute: Int, start: Int, end: Int) -> Bool {
        let m = max(0, min(1439, minute))
        let s = max(0, min(1439, start))
        let e = max(0, min(1439, end))
        if s == e {
            return true
        }
        if s < e {
            return m >= s && m < e
        }
        return m >= s || m < e
    }

    static func minuteOf(epochMillis: Int64, timeZone: TimeZone) -> Int {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
        let components = calendar.dateComponents([.hour, .minute], from: date)
        return (components.hour ?? 0) * 60 + (components.minute ?? 0)
    }

    static func validate(
        planId: String,
        roleId: UUID,
        scheduledAtMillis: Int64,
        context: Context,
        forFiring: Bool = false,
        enforceFrequencyLimits: Bool = true
    ) -> Result {
        let s = context.settings
        if !s.enabled {
            return .rejected(reason: "主动来电已关闭")
        }
        if s.pausedAll {
            return .rejected(reason: "已暂停全部主动来电")
        }
        if s.mode == .off {
            return .rejected(reason: "未选择来电模式")
        }
        if !context.roleExists {
            return .rejected(reason: "角色不存在或已删除")
        }
        if s.allowedRoleIds.isEmpty || !s.allowedRoleIds.contains(roleId) {
            return .rejected(reason: "该角色未被允许主动来电")
        }
        if planId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return .rejected(reason: "缺少计划 ID")
        }
        if !forFiring && context.existingPlanIds.contains(planId) {
            return .rejected(reason: "重复的来电计划")
        }
        if !forFiring && scheduledAtMillis <= context.nowMillis {
            return .rejected(reason: "计划时间必须晚于当前时间")
        }

        let minute = minuteOf(epochMillis: scheduledAtMillis, timeZone: context.timeZone)
        if !inWindow(minute: minute, start: s.allowedStartMinute, end: s.allowedEndMinute) {
            return .rejected(reason: "不在允许的来电时段内")
        }
        if inWindow(minute: minute, start: s.quietStartMinute, end: s.quietEndMinute) {
            return .rejected(reason: "处于免打扰时段")
        }
        // The daily/weekly caps govern unsolicited automatic calls, not
        // manual call creation or testing. Finished calls never occupy a slot.
        if enforceFrequencyLimits {
            if context.firedToday >= s.maxPerDay {
                return .rejected(reason: "超过每日来电次数上限")
            }
            if context.firedThisWeek >= s.maxPerWeek {
                return .rejected(reason: "超过每周来电次数上限")
            }
        }
        if !forFiring {
            let minGapMs = Int64(IncomingCallSettings.minuteSpacing) * 60_000
            let hasConflict = context.pendingScheduledTimes.contains { existing in
                abs(existing - scheduledAtMillis) < minGapMs
            }
            if hasConflict {
                return .rejected(reason: "与已有来电计划时间冲突")
            }
        }
        return .ok
    }
}

// MARK: - Answer Eligibility, Guard & Recorder

enum IncomingCallAnswerEligibility {
    static func check(
        status: String?,
        lastFiredAtMillis: Int64,
        nowMillis: Int64,
        timeoutMs: Int64 = IncomingCallStateMachine.ringingTimeoutMs,
        effectivelyOn: Bool
    ) -> String? {
        if !effectivelyOn {
            return "主动来电已关闭或已暂停"
        }
        guard let status else {
            return "来电计划不存在"
        }
        if status != IncomingCallStatus.ringing {
            return "来电已结束"
        }
        if lastFiredAtMillis > 0 && (nowMillis - lastFiredAtMillis) > timeoutMs {
            return "来电已超时"
        }
        return nil
    }
}

final class IncomingCallAnswerGuard: @unchecked Sendable {
    private let lock = NSLock()
    private var activePlanId: String?

    init() {}

    func tryAcquire(planId: String) -> Bool {
        let trimmed = planId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        lock.lock()
        defer { lock.unlock() }
        if activePlanId != nil {
            return false
        }
        activePlanId = trimmed
        return true
    }

    func release(planId: String) {
        lock.lock()
        defer { lock.unlock() }
        if activePlanId == planId {
            activePlanId = nil
        }
    }

    func reset() {
        lock.lock()
        defer { lock.unlock() }
        activePlanId = nil
    }
}

enum IncomingCallAnswerRecorder {
    static func resolve(
        micGranted: Bool,
        callStarted: Bool,
        callStillActive: Bool,
        planStillRinging: Bool
    ) -> String {
        if micGranted && callStarted && callStillActive && planStillRinging {
            return IncomingCallStatus.answered
        }
        if planStillRinging {
            return IncomingCallStatus.missed
        }
        return ""
    }

    static func nextStatus(currentStatus: String?, resolved: String) -> String? {
        guard currentStatus == IncomingCallStatus.ringing, !resolved.isEmpty else {
            return nil
        }
        return resolved
    }
}

// MARK: - Incoming Call UI State & State Machine

struct IncomingCallUiState: Equatable, Sendable {
    var phase: IncomingCallPhase
    var planId: String
    var roleId: UUID?
    var conversationId: UUID?
    var roleName: String
    var avatarSymbol: String
    var reason: String
    var source: String
    var isPreview: Bool
    var startedAtMillis: Int64

    init(
        phase: IncomingCallPhase = .idle,
        planId: String = "",
        roleId: UUID? = nil,
        conversationId: UUID? = nil,
        roleName: String = "",
        avatarSymbol: String = "person.crop.circle.fill",
        reason: String = "",
        source: String = "",
        isPreview: Bool = false,
        startedAtMillis: Int64 = 0
    ) {
        self.phase = phase
        self.planId = planId
        self.roleId = roleId
        self.conversationId = conversationId
        self.roleName = roleName
        self.avatarSymbol = avatarSymbol
        self.reason = reason
        self.source = source
        self.isPreview = isPreview
        self.startedAtMillis = startedAtMillis
    }

    var isRinging: Bool {
        phase == .ringing
    }
}

enum IncomingCallEvent: Equatable, Sendable {
    case arrive(
        planId: String,
        roleId: UUID,
        conversationId: UUID?,
        roleName: String,
        avatarSymbol: String,
        reason: String,
        source: String,
        isPreview: Bool,
        nowMillis: Int64
    )
    case answer
    case reject
    case timeout
    case cancel(planId: String)
    case finished
    case clear
}

enum IncomingCallStateMachine {
    static let ringingTimeoutMs: Int64 = 60_000
    static let callStartTimeoutMs: Int64 = 15_000

    static func reduce(state: IncomingCallUiState, event: IncomingCallEvent) -> IncomingCallUiState {
        switch event {
        case let .arrive(planId, roleId, conversationId, roleName, avatarSymbol, reason, source, isPreview, nowMillis):
            if state.phase == .ringing || state.phase == .answering {
                return state
            }
            return IncomingCallUiState(
                phase: .ringing,
                planId: planId,
                roleId: roleId,
                conversationId: conversationId,
                roleName: roleName,
                avatarSymbol: avatarSymbol,
                reason: reason,
                source: source,
                isPreview: isPreview,
                startedAtMillis: nowMillis
            )

        case .answer:
            guard state.phase == .ringing else { return state }
            var copy = state
            copy.phase = .answering
            return copy

        case .reject:
            guard state.phase == .ringing else { return state }
            var copy = state
            copy.phase = .rejected
            return copy

        case .timeout:
            guard state.phase == .ringing else { return state }
            var copy = state
            copy.phase = .missed
            return copy

        case let .cancel(planId):
            if state.planId == planId || planId.isEmpty {
                return IncomingCallUiState()
            }
            return state

        case .finished:
            var copy = state
            copy.phase = .ended
            return copy

        case .clear:
            return IncomingCallUiState()
        }
    }
}

// MARK: - Fixed Time Schedule Calculator & Cloud Call Planner

enum FixedTimeScheduleCalculator {
    static func nextOccurrenceMillis(
        nowMillis: Int64,
        hour: Int,
        minute: Int,
        timeZone: TimeZone = .current
    ) -> Int64 {
        let clampedHour = max(0, min(23, hour))
        let clampedMinute = max(0, min(59, minute))
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let nowDate = Date(timeIntervalSince1970: TimeInterval(nowMillis) / 1000.0)
        var components = calendar.dateComponents([.year, .month, .day], from: nowDate)
        components.hour = clampedHour
        components.minute = clampedMinute
        components.second = 0

        let candidateToday = calendar.date(from: components) ?? nowDate
        let candidateTodayMillis = Int64(candidateToday.timeIntervalSince1970 * 1000.0)
        if candidateTodayMillis > nowMillis + 5_000 {
            return candidateTodayMillis
        }
        let tomorrow = calendar.date(byAdding: .day, value: 1, to: candidateToday) ?? candidateToday.addingTimeInterval(86_400)
        return Int64(tomorrow.timeIntervalSince1970 * 1000.0)
    }
}

enum CloudCallPlanner {
    static let systemPrompt = """
    你是 LumaLocal 的来电时间规划助手。用户已明确授权使用云端模型决定 AI 角色何时主动联系自己。请依据用户近况、角色人设、允许时段和免打扰时段选一个体贴且不打扰的时间。不要选择免打扰时段，不要选择过去时间，不要编造用户没有说过的事实。只输出严格 JSON：role_id(整数)、call_time(带时区偏移的 ISO-8601)、reason(不超过 30 字)、priority。
    """

    struct RoleCandidate: Equatable, Sendable {
        var index: Int
        var roleId: UUID
        var name: String
        var bio: String
        var recentSummary: String
    }

    static func buildUserPrompt(
        settings: IncomingCallSettings,
        candidates: [RoleCandidate],
        now: Date = Date(),
        timeZone: TimeZone = .current
    ) -> String {
        let formatter = ISO8601DateFormatter()
        formatter.timeZone = timeZone
        formatter.formatOptions = [.withInternetDateTime]
        let nowIso = formatter.string(from: now)

        let rolesLines = candidates.map { candidate in
            let summary = candidate.recentSummary.trimmingCharacters(in: .whitespacesAndNewlines)
            return "- role_id=\(candidate.index) 名称=\(candidate.name) 简介=\(candidate.bio.prefix(80)) 最近互动=\(summary.isEmpty ? "暂无" : String(summary.prefix(120)))"
        }.joined(separator: "\n")

        return """
        当前时间：\(nowIso)（时区：\(timeZone.identifier)）
        允许来电时段：\(IncomingCallSettings.formatMinuteOfDay(settings.allowedStartMinute)) - \(IncomingCallSettings.formatMinuteOfDay(settings.allowedEndMinute))
        免打扰时段：\(IncomingCallSettings.formatMinuteOfDay(settings.quietStartMinute)) - \(IncomingCallSettings.formatMinuteOfDay(settings.quietEndMinute))
        每日上限：\(settings.maxPerDay) 次，每周上限：\(settings.maxPerWeek) 次
        用户备注：\(settings.userNote.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "无" : settings.userNote)
        可选角色列表：
        \(rolesLines)

        请只输出一行 JSON，例如：
        {"role_id":1,"call_time":"2026-11-16T20:30:00+08:00","reason":"关心今晚休息情况","priority":"normal"}
        """
    }

    static func parseDecision(
        raw: String,
        candidates: [RoleCandidate],
        defaultRoleId: UUID,
        timeZone: TimeZone = .current
    ) -> (decision: IncomingCallDecision, scheduledAtMillis: Int64)? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let startIdx = trimmed.firstIndex(of: "{"),
              let endIdx = trimmed.lastIndex(of: "}"),
              startIdx <= endIdx else {
            return nil
        }
        let jsonSlice = String(trimmed[startIdx...endIdx])
        guard let data = jsonSlice.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }

        let resolvedRoleId: UUID = {
            if let intId = obj["role_id"] as? Int,
               let match = candidates.first(where: { $0.index == intId }) {
                return match.roleId
            }
            if let strId = obj["role_id"] as? String {
                if let uuid = UUID(uuidString: strId),
                   candidates.contains(where: { $0.roleId == uuid }) {
                    return uuid
                }
                if let intId = Int(strId),
                   let match = candidates.first(where: { $0.index == intId }) {
                    return match.roleId
                }
            }
            return candidates.first?.roleId ?? defaultRoleId
        }()

        let callTimeStr = ((obj["call_time"] as? String) ?? (obj["scheduled_at"] as? String) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !callTimeStr.isEmpty,
              let scheduledMillis = parseIsoToMillis(callTimeStr, fallbackTimeZone: timeZone) else {
            return nil
        }

        let rawReason = ((obj["reason"] as? String) ?? "想和你聊聊近况")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let reason = String((rawReason.isEmpty ? "想和你聊聊近况" : rawReason).prefix(30))
        let planId = "ai-\(scheduledMillis)-\(resolvedRoleId.uuidString.prefix(8).lowercased())"

        let decision = IncomingCallDecision(
            schemaVersion: 1,
            planId: planId,
            roleId: resolvedRoleId,
            scheduledAtIso: callTimeStr,
            timezoneId: timeZone.identifier,
            status: IncomingCallStatus.pending,
            reason: reason,
            source: IncomingCallSource.aiCloud,
            cancelRequested: false
        )
        return (decision, scheduledMillis)
    }

    static func parseIsoToMillis(_ iso: String, fallbackTimeZone: TimeZone = .current) -> Int64? {
        let f1 = ISO8601DateFormatter()
        f1.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f1.date(from: iso) {
            return Int64(d.timeIntervalSince1970 * 1000.0)
        }

        let f2 = ISO8601DateFormatter()
        f2.formatOptions = [.withInternetDateTime]
        if let d = f2.date(from: iso) {
            return Int64(d.timeIntervalSince1970 * 1000.0)
        }

        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.timeZone = fallbackTimeZone
        for format in ["yyyy-MM-dd'T'HH:mm:ssXXXXX", "yyyy-MM-dd'T'HH:mmXXXXX", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm"] {
            df.dateFormat = format
            if let d = df.date(from: iso) {
                return Int64(d.timeIntervalSince1970 * 1000.0)
            }
        }
        return nil
    }
}
