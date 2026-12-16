package com.luma.local.data.repo

import com.luma.local.data.db.IncomingCallDao
import com.luma.local.data.db.IncomingCallPlanEntity
import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.domain.FixedTimeScheduleCalculator
import com.luma.local.domain.IncomingCallEvent
import com.luma.local.domain.IncomingCallMode
import com.luma.local.domain.IncomingCallPhase
import com.luma.local.domain.IncomingCallPlanValidator
import com.luma.local.domain.IncomingCallSettings
import com.luma.local.domain.IncomingCallSource
import com.luma.local.domain.IncomingCallStateMachine
import com.luma.local.domain.IncomingCallStatus
import com.luma.local.domain.IncomingCallUiState
import com.luma.local.domain.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

/**
 * AI 主动来电仓库：负责来电计划持久化、前台到点触发与响铃状态机（对齐 iOS ChatStore + IncomingCallModels）。
 */
class IncomingCallRepository(
    private val dao: IncomingCallDao,
    private val settingsRepository: SettingsRepository,
    private val roleRepository: RoleRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _uiState = MutableStateFlow(IncomingCallUiState())
    val uiState: StateFlow<IncomingCallUiState> = _uiState.asStateFlow()

    private var timeoutJob: Job? = null

    init {
        scope.launch {
            while (isActive) {
                runCatching { checkDuePlans() }
                delay(15_000L)
            }
        }
    }

    fun observePlans(): Flow<List<IncomingCallPlanEntity>> = dao.observeAll()

    suspend fun updateSettings(settings: IncomingCallSettings) {
        settingsRepository.setIncomingCallSettings(settings)
        if (!settings.effectivelyOn) {
            val current = _uiState.value
            if (current.isRinging && !current.isPreview) {
                cancelPlan(current.planId)
            }
        }
    }

    /** 按设置里的固定时间（fixedHour:fixedMinute）为指定角色排程下一次来电。 */
    suspend fun scheduleFixedCall(roleId: Long, customReason: String = ""): Result<IncomingCallPlanEntity> {
        val settings = settingsRepository.settings.first().incomingCall
        val role = roleRepository.get(roleId)
            ?: return Result.failure(IllegalArgumentException(com.luma.local.util.AppLanguage.tr("角色不存在或已删除", "Role does not exist or was deleted")))
        val now = System.currentTimeMillis()
        val tz = TimeZone.getDefault()
        val effectiveSettings = if (settings.mode == IncomingCallMode.OFF) {
            settings.copy(mode = IncomingCallMode.FIXED)
        } else {
            settings
        }
        val scheduledAt = FixedTimeScheduleCalculator.nextOccurrenceMillis(
            nowMillis = now,
            hour = effectiveSettings.fixedHour,
            minute = effectiveSettings.fixedMinute,
            timeZone = tz,
        )
        val planId = "fixed-${UUID.randomUUID().toString().take(8)}"
        val allPlans = dao.getAll()
        val validation = IncomingCallPlanValidator.validate(
            planId = planId,
            roleId = roleId,
            scheduledAtMillis = scheduledAt,
            context = buildContext(effectiveSettings, allPlans, now, tz, roleExists = true),
            forFiring = false,
            enforceFrequencyLimits = false,
        )
        if (!validation.isOk) {
            return Result.failure(
                IllegalStateException(
                    validation.rejectionReason
                        ?: com.luma.local.util.AppLanguage.tr("来电计划未通过校验", "Call schedule validation failed"),
                ),
            )
        }
        val entity = IncomingCallPlanEntity(
            planId = planId,
            roleId = role.id,
            scheduledAtMillis = scheduledAt,
            timezoneId = tz.id,
            status = IncomingCallStatus.PENDING,
            reason = customReason.trim().ifEmpty {
                effectiveSettings.userNote.trim().ifEmpty {
                    com.luma.local.util.AppLanguage.tr("想和你聊几句", "Wanted to chat for a bit")
                }
            }.take(60),
            source = IncomingCallSource.USER_FIXED,
            createdAtMillis = now,
            updatedAtMillis = now,
        )
        dao.upsert(entity)
        return Result.success(entity)
    }

    /** 立即在应用内模拟一次本地测试来电（不受每日上限与免打扰拦截）。 */
    suspend fun triggerTestCall(
        role: Role,
        reason: String = com.luma.local.util.AppLanguage.tr("测试主动来电 · 想听听你的声音", "Test incoming call · Wanted to hear your voice"),
    ): IncomingCallPlanEntity {
        val now = System.currentTimeMillis()
        val planId = "test-${UUID.randomUUID().toString().take(8)}"
        val entity = IncomingCallPlanEntity(
            planId = planId,
            roleId = role.id,
            scheduledAtMillis = now,
            timezoneId = TimeZone.getDefault().id,
            status = IncomingCallStatus.RINGING,
            reason = reason.trim().take(60),
            source = IncomingCallSource.LOCAL_TEST,
            createdAtMillis = now,
            updatedAtMillis = now,
            lastFiredAtMillis = now,
        )
        dao.upsert(entity)
        startRinging(entity, role, isPreview = true, now = now)
        return entity
    }

    /** 用户点击接听：更新计划为已接听并关闭来电浮层，返回应拉起语音通话的角色 ID。 */
    suspend fun answerCurrentCall(): Long? {
        val current = _uiState.value
        if (!current.isRinging) return null
        timeoutJob?.cancel()
        val now = System.currentTimeMillis()
        _uiState.value = IncomingCallStateMachine.reduce(current, IncomingCallEvent.Answer)
        if (current.planId.isNotBlank()) {
            dao.updateStatus(current.planId, IncomingCallStatus.ANSWERED, now, current.startedAtMillis)
        }
        _uiState.value = IncomingCallStateMachine.reduce(_uiState.value, IncomingCallEvent.Clear)
        return current.roleId.takeIf { it > 0L }
    }

    suspend fun rejectCurrentCall() {
        val current = _uiState.value
        if (!current.isRinging) return
        timeoutJob?.cancel()
        val now = System.currentTimeMillis()
        _uiState.value = IncomingCallStateMachine.reduce(current, IncomingCallEvent.Reject)
        if (current.planId.isNotBlank()) {
            dao.updateStatus(current.planId, IncomingCallStatus.REJECTED, now, current.startedAtMillis)
        }
        _uiState.value = IncomingCallStateMachine.reduce(_uiState.value, IncomingCallEvent.Clear)
    }

    suspend fun cancelPlan(planId: String) {
        val now = System.currentTimeMillis()
        val existing = dao.getById(planId)
        if (existing != null && existing.status !in IncomingCallStatus.terminal) {
            dao.updateStatus(planId, IncomingCallStatus.CANCELLED, now, existing.lastFiredAtMillis)
        }
        if (_uiState.value.planId == planId) {
            timeoutJob?.cancel()
            _uiState.value = IncomingCallStateMachine.reduce(_uiState.value, IncomingCallEvent.Cancel(planId))
        }
    }

    suspend fun clearHistory() {
        dao.clearTerminal()
    }

    private suspend fun checkDuePlans() {
        if (_uiState.value.phase == IncomingCallPhase.RINGING || _uiState.value.phase == IncomingCallPhase.ANSWERING) {
            return
        }
        val settings = settingsRepository.settings.first().incomingCall
        val allPlans = dao.getAll()
        val now = System.currentTimeMillis()
        val duePlans = allPlans
            .filter { it.status == IncomingCallStatus.PENDING && it.scheduledAtMillis <= now }
            .sortedBy { it.scheduledAtMillis }
        if (duePlans.isEmpty()) return

        val tz = TimeZone.getDefault()
        for (plan in duePlans) {
            // 超过 15 分钟的过期计划直接标记为 expired，避免用户打开应用时补弹陈旧来电。
            if (now - plan.scheduledAtMillis > 15 * 60_000L) {
                dao.updateStatus(plan.planId, IncomingCallStatus.EXPIRED, now, plan.lastFiredAtMillis)
                continue
            }
            val role = roleRepository.get(plan.roleId)
            val result = IncomingCallPlanValidator.validate(
                planId = plan.planId,
                roleId = plan.roleId,
                scheduledAtMillis = now,
                context = buildContext(settings, allPlans, now, tz, roleExists = role != null),
                forFiring = true,
                enforceFrequencyLimits = true,
            )
            if (!result.isOk || role == null) {
                dao.updateStatus(plan.planId, IncomingCallStatus.EXPIRED, now, plan.lastFiredAtMillis)
                continue
            }
            dao.updateStatus(plan.planId, IncomingCallStatus.RINGING, now, now)
            startRinging(plan.copy(status = IncomingCallStatus.RINGING, lastFiredAtMillis = now), role, isPreview = false, now = now)
            return
        }
    }

    private fun startRinging(plan: IncomingCallPlanEntity, role: Role, isPreview: Boolean, now: Long) {
        timeoutJob?.cancel()
        _uiState.value = IncomingCallStateMachine.reduce(
            _uiState.value,
            IncomingCallEvent.Arrive(
                planId = plan.planId,
                roleId = role.id,
                roleName = role.name,
                avatarUri = role.avatarUri,
                reason = plan.reason,
                source = plan.source,
                isPreview = isPreview,
                nowMillis = now,
            ),
        )
        timeoutJob = scope.launch {
            delay(IncomingCallStateMachine.RINGING_TIMEOUT_MS)
            val current = _uiState.value
            if (current.isRinging && current.planId == plan.planId) {
                dao.updateStatus(plan.planId, IncomingCallStatus.MISSED, System.currentTimeMillis(), now)
                _uiState.value = IncomingCallStateMachine.reduce(current, IncomingCallEvent.Timeout)
                _uiState.value = IncomingCallStateMachine.reduce(_uiState.value, IncomingCallEvent.Clear)
            }
        }
    }

    private fun buildContext(
        settings: IncomingCallSettings,
        allPlans: List<IncomingCallPlanEntity>,
        now: Long,
        tz: TimeZone,
        roleExists: Boolean,
    ): IncomingCallPlanValidator.Context {
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfDay = cal.timeInMillis
        val startOfWeek = now - 7L * 24 * 60 * 60_000L
        val fired = allPlans.filter { it.lastFiredAtMillis > 0L && it.source != IncomingCallSource.LOCAL_TEST }
        return IncomingCallPlanValidator.Context(
            settings = settings,
            nowMillis = now,
            timeZone = tz,
            roleExists = roleExists,
            firedToday = fired.count { it.lastFiredAtMillis >= startOfDay },
            firedThisWeek = fired.count { it.lastFiredAtMillis >= startOfWeek },
            pendingScheduledTimes = allPlans.filter { it.status == IncomingCallStatus.PENDING }.map { it.scheduledAtMillis },
            existingPlanIds = allPlans.map { it.planId }.toSet(),
        )
    }
}
