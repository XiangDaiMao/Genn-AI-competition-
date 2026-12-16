package com.luma.local.domain

import com.luma.local.util.AppLanguage
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

/**
 * AI 主动来电 / 定时来电领域模型与纯逻辑校验器（1:1 对齐 iOS `IncomingCallModels.swift`）。
 */

enum class IncomingCallMode(val id: String, private val nameZh: String, private val nameEn: String) {
    OFF("OFF", "关闭", "Off"),
    FIXED("FIXED", "固定时间", "Fixed Time"),
    AI_SMART("AI_SMART", "AI 智能规划", "AI Smart"),
    ;

    val displayName: String get() = AppLanguage.tr(nameZh, nameEn)

    companion object {
        fun fromId(raw: String?): IncomingCallMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: OFF
    }
}

enum class IncomingCallPhase {
    IDLE,
    RINGING,
    ANSWERING,
    REJECTED,
    MISSED,
    ENDED,
}

object IncomingCallSource {
    const val USER_FIXED = "user_fixed"
    const val AI_CLOUD = "ai_cloud"
    const val LOCAL_TEST = "local_test"
    const val SERVER_PUSH = "server_push"

    fun displayName(source: String): String = when (source) {
        USER_FIXED -> AppLanguage.tr("固定时间", "Scheduled")
        AI_CLOUD -> AppLanguage.tr("云端 AI", "Cloud AI")
        LOCAL_TEST -> AppLanguage.tr("本地测试", "Local Test")
        SERVER_PUSH -> AppLanguage.tr("服务端推送", "Server Push")
        else -> source
    }
}

object IncomingCallStatus {
    const val PENDING = "pending"
    const val RINGING = "ringing"
    const val ANSWERED = "answered"
    const val REJECTED = "rejected"
    const val MISSED = "missed"
    const val CANCELLED = "cancelled"
    const val EXPIRED = "expired"

    val terminal: Set<String> = setOf(ANSWERED, REJECTED, MISSED, CANCELLED, EXPIRED)

    fun displayName(status: String): String = when (status) {
        PENDING -> AppLanguage.tr("等待来电", "Pending")
        RINGING -> AppLanguage.tr("响铃中", "Ringing")
        ANSWERED -> AppLanguage.tr("已接听", "Answered")
        REJECTED -> AppLanguage.tr("已拒接", "Declined")
        MISSED -> AppLanguage.tr("未接听", "Missed")
        CANCELLED -> AppLanguage.tr("已取消", "Cancelled")
        EXPIRED -> AppLanguage.tr("已过期", "Expired")
        else -> status
    }
}

data class IncomingCallSettings(
    val enabled: Boolean = false,
    val pausedAll: Boolean = false,
    val mode: IncomingCallMode = IncomingCallMode.OFF,
    val allowedRoleIds: Set<Long> = emptySet(),
    val userNote: String = "",
    val allowedStartMinute: Int = 18 * 60,
    val allowedEndMinute: Int = 23 * 60,
    val quietStartMinute: Int = 23 * 60,
    val quietEndMinute: Int = 7 * 60,
    val maxPerDay: Int = 2,
    val maxPerWeek: Int = 7,
    val cloudDecisionEnabled: Boolean = false,
    val privacyAcknowledged: Boolean = false,
    val fixedHour: Int = 20,
    val fixedMinute: Int = 30,
) {
    val effectivelyOn: Boolean
        get() = enabled && !pausedAll && mode != IncomingCallMode.OFF

    companion object {
        const val MINUTE_SPACING = 30

        fun formatMinuteOfDay(minuteOfDay: Int): String {
            val clamped = minuteOfDay.coerceIn(0, 1439)
            val h = clamped / 60
            val m = clamped % 60
            return "%02d:%02d".format(h, m)
        }

        fun encode(s: IncomingCallSettings): String = LumaJson.encodeObject(
            "enabled" to s.enabled,
            "pausedAll" to s.pausedAll,
            "mode" to s.mode.id,
            "allowedRoleIds" to s.allowedRoleIds.sorted(),
            "userNote" to s.userNote,
            "allowedStartMinute" to s.allowedStartMinute,
            "allowedEndMinute" to s.allowedEndMinute,
            "quietStartMinute" to s.quietStartMinute,
            "quietEndMinute" to s.quietEndMinute,
            "maxPerDay" to s.maxPerDay,
            "maxPerWeek" to s.maxPerWeek,
            "cloudDecisionEnabled" to s.cloudDecisionEnabled,
            "privacyAcknowledged" to s.privacyAcknowledged,
            "fixedHour" to s.fixedHour,
            "fixedMinute" to s.fixedMinute,
        )

        fun decode(raw: String?): IncomingCallSettings {
            if (raw.isNullOrBlank()) return IncomingCallSettings()
            return runCatching {
                val o = LumaJson.decodeObject(raw)
                if (o.isEmpty()) return IncomingCallSettings()
                val roleIds = (o["allowedRoleIds"] as? List<*>)
                    ?.mapNotNull { (it as? Number)?.toLong() }
                    ?.filter { it > 0L }
                    ?.toSet()
                    ?: emptySet()
                IncomingCallSettings(
                    enabled = (o["enabled"] as? Boolean) ?: false,
                    pausedAll = (o["pausedAll"] as? Boolean) ?: false,
                    mode = IncomingCallMode.fromId(LumaJson.string(o["mode"])),
                    allowedRoleIds = roleIds,
                    userNote = LumaJson.string(o["userNote"]),
                    allowedStartMinute = LumaJson.int(o["allowedStartMinute"], 18 * 60).coerceIn(0, 1439),
                    allowedEndMinute = LumaJson.int(o["allowedEndMinute"], 23 * 60).coerceIn(0, 1439),
                    quietStartMinute = LumaJson.int(o["quietStartMinute"], 23 * 60).coerceIn(0, 1439),
                    quietEndMinute = LumaJson.int(o["quietEndMinute"], 7 * 60).coerceIn(0, 1439),
                    maxPerDay = LumaJson.int(o["maxPerDay"], 2).coerceIn(1, 10),
                    maxPerWeek = LumaJson.int(o["maxPerWeek"], 7).coerceIn(1, 50),
                    cloudDecisionEnabled = (o["cloudDecisionEnabled"] as? Boolean) ?: false,
                    privacyAcknowledged = (o["privacyAcknowledged"] as? Boolean) ?: false,
                    fixedHour = LumaJson.int(o["fixedHour"], 20).coerceIn(0, 23),
                    fixedMinute = LumaJson.int(o["fixedMinute"], 30).coerceIn(0, 59),
                )
            }.getOrDefault(IncomingCallSettings())
        }
    }
}

object IncomingCallPlanValidator {
    data class Context(
        val settings: IncomingCallSettings,
        val nowMillis: Long,
        val timeZone: TimeZone = TimeZone.getDefault(),
        val roleExists: Boolean,
        val firedToday: Int = 0,
        val firedThisWeek: Int = 0,
        val pendingScheduledTimes: List<Long> = emptyList(),
        val existingPlanIds: Set<String> = emptySet(),
    )

    sealed interface Result {
        data object Ok : Result
        data class Rejected(val reason: String) : Result

        val isOk: Boolean get() = this is Ok
        val rejectionReason: String? get() = (this as? Rejected)?.reason
    }

    /** 判断某分钟是否落入 [start, end) 区间（支持跨午夜，例如 23:00 → 07:00）。 */
    fun inWindow(minute: Int, start: Int, end: Int): Boolean {
        val m = minute.coerceIn(0, 1439)
        val s = start.coerceIn(0, 1439)
        val e = end.coerceIn(0, 1439)
        if (s == e) return true
        return if (s < e) m in s until e else (m >= s || m < e)
    }

    fun minuteOf(epochMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = epochMillis }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun validate(
        planId: String,
        roleId: Long,
        scheduledAtMillis: Long,
        context: Context,
        forFiring: Boolean = false,
        enforceFrequencyLimits: Boolean = true,
    ): Result {
        val s = context.settings
        if (!s.enabled) return Result.Rejected(AppLanguage.tr("主动来电已关闭", "Incoming calls are disabled"))
        if (s.pausedAll) return Result.Rejected(AppLanguage.tr("已暂停全部主动来电", "All incoming calls are paused"))
        if (s.mode == IncomingCallMode.OFF) return Result.Rejected(AppLanguage.tr("未选择来电模式", "No call mode selected"))
        if (!context.roleExists) return Result.Rejected(AppLanguage.tr("角色不存在或已删除", "Character not found"))
        if (s.allowedRoleIds.isEmpty() || roleId !in s.allowedRoleIds) {
            return Result.Rejected(AppLanguage.tr("该角色未被允许主动来电", "This character is not allowed to call"))
        }
        if (planId.trim().isEmpty()) return Result.Rejected(AppLanguage.tr("缺少计划 ID", "Missing plan ID"))
        if (!forFiring && planId in context.existingPlanIds) {
            return Result.Rejected(AppLanguage.tr("重复的来电计划", "Duplicate call plan"))
        }
        if (!forFiring && scheduledAtMillis <= context.nowMillis) {
            return Result.Rejected(AppLanguage.tr("计划时间必须晚于当前时间", "Scheduled time must be in the future"))
        }

        val minute = minuteOf(scheduledAtMillis, context.timeZone)
        if (!inWindow(minute, s.allowedStartMinute, s.allowedEndMinute)) {
            return Result.Rejected(AppLanguage.tr("不在允许的来电时段内", "Outside allowed call hours"))
        }
        if (inWindow(minute, s.quietStartMinute, s.quietEndMinute)) {
            return Result.Rejected(AppLanguage.tr("处于免打扰时段", "During quiet hours"))
        }
        if (enforceFrequencyLimits) {
            if (context.firedToday >= s.maxPerDay) return Result.Rejected(AppLanguage.tr("超过每日来电次数上限", "Daily call limit reached"))
            if (context.firedThisWeek >= s.maxPerWeek) return Result.Rejected(AppLanguage.tr("超过每周来电次数上限", "Weekly call limit reached"))
        }
        if (!forFiring) {
            val minGapMs = IncomingCallSettings.MINUTE_SPACING * 60_000L
            val hasConflict = context.pendingScheduledTimes.any { existing ->
                abs(existing - scheduledAtMillis) < minGapMs
            }
            if (hasConflict) return Result.Rejected(AppLanguage.tr("与已有来电计划时间冲突", "Conflicts with another scheduled call"))
        }
        return Result.Ok
    }
}

data class IncomingCallUiState(
    val phase: IncomingCallPhase = IncomingCallPhase.IDLE,
    val planId: String = "",
    val roleId: Long = 0L,
    val roleName: String = "",
    val avatarUri: String = "",
    val reason: String = "",
    val source: String = "",
    val isPreview: Boolean = false,
    val startedAtMillis: Long = 0L,
) {
    val isRinging: Boolean get() = phase == IncomingCallPhase.RINGING
}

sealed interface IncomingCallEvent {
    data class Arrive(
        val planId: String,
        val roleId: Long,
        val roleName: String,
        val avatarUri: String,
        val reason: String,
        val source: String,
        val isPreview: Boolean,
        val nowMillis: Long,
    ) : IncomingCallEvent

    data object Answer : IncomingCallEvent
    data object Reject : IncomingCallEvent
    data object Timeout : IncomingCallEvent
    data class Cancel(val planId: String) : IncomingCallEvent
    data object Finished : IncomingCallEvent
    data object Clear : IncomingCallEvent
}

object IncomingCallStateMachine {
    const val RINGING_TIMEOUT_MS = 60_000L

    fun reduce(state: IncomingCallUiState, event: IncomingCallEvent): IncomingCallUiState = when (event) {
        is IncomingCallEvent.Arrive -> {
            if (state.phase == IncomingCallPhase.RINGING || state.phase == IncomingCallPhase.ANSWERING) {
                state
            } else {
                IncomingCallUiState(
                    phase = IncomingCallPhase.RINGING,
                    planId = event.planId,
                    roleId = event.roleId,
                    roleName = event.roleName,
                    avatarUri = event.avatarUri,
                    reason = event.reason,
                    source = event.source,
                    isPreview = event.isPreview,
                    startedAtMillis = event.nowMillis,
                )
            }
        }
        IncomingCallEvent.Answer ->
            if (state.phase == IncomingCallPhase.RINGING) state.copy(phase = IncomingCallPhase.ANSWERING) else state
        IncomingCallEvent.Reject ->
            if (state.phase == IncomingCallPhase.RINGING) state.copy(phase = IncomingCallPhase.REJECTED) else state
        IncomingCallEvent.Timeout ->
            if (state.phase == IncomingCallPhase.RINGING) state.copy(phase = IncomingCallPhase.MISSED) else state
        is IncomingCallEvent.Cancel ->
            if (state.planId == event.planId || event.planId.isEmpty()) IncomingCallUiState() else state
        IncomingCallEvent.Finished -> state.copy(phase = IncomingCallPhase.ENDED)
        IncomingCallEvent.Clear -> IncomingCallUiState()
    }
}

object FixedTimeScheduleCalculator {
    fun nextOccurrenceMillis(
        nowMillis: Long,
        hour: Int,
        minute: Int,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, m)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis > nowMillis + 5_000L) {
            return cal.timeInMillis
        }
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }
}
