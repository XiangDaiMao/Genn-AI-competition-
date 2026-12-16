package com.luma.local.data.repo

import com.luma.local.data.db.ScheduledMessageDao
import com.luma.local.data.db.ScheduledMessageEntity
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest

/**
 * 定时消息仓库（对齐 iOS `ChatStore.scheduleRoleMessage` / `deliverDueRoleMessages`）。
 *
 * - 按身份隔离，切换身份后互不可见。
 * - 只允许给当前身份可见的角色排程；单身份最多 50 条待发。
 * - 时间窗口 5 秒 ~ 90 天，正文上限 4000 字。
 * - 投递失败进入 failed，可手动重试；「正在发送」超过 90 秒视为可重试。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduledMessageRepository(
    private val dao: ScheduledMessageDao,
    private val identities: IdentityRepository,
) {
    companion object {
        const val MAX_PENDING = 50
        const val MAX_CHARS = 4000
        const val MIN_LEAD_MILLIS = 5_000L
        const val MAX_LEAD_MILLIS = 90L * 24 * 60 * 60 * 1000
        const val RETRY_BACKOFF_MILLIS = 90_000L
        const val BUSY_BACKOFF_MILLIS = 20_000L
    }

    fun observeAll(): Flow<List<ScheduledMessageEntity>> =
        identities.activeId.flatMapLatest { identityId -> dao.observeAll(identityId) }

    suspend fun schedule(
        roleId: Long,
        text: String,
        atMillis: Long,
        now: Long = System.currentTimeMillis(),
    ): Result<ScheduledMessageEntity> = runCatching {
        val trimmed = text.trim()
        require(roleId > 0L) { AppLanguage.tr("请先选择角色", "Select a character first") }
        require(trimmed.isNotEmpty()) { AppLanguage.tr("消息内容不能为空", "Message cannot be empty") }
        require(trimmed.length <= MAX_CHARS) {
            AppLanguage.tr("消息不能超过 $MAX_CHARS 字", "Message cannot exceed $MAX_CHARS characters")
        }
        require(atMillis > now + MIN_LEAD_MILLIS) {
            AppLanguage.tr("发送时间至少要在 5 秒之后", "Send time must be at least 5 seconds later")
        }
        require(atMillis < now + MAX_LEAD_MILLIS) {
            AppLanguage.tr("发送时间不能超过 90 天", "Send time cannot be more than 90 days away")
        }
        val identityId = identities.currentId()
        require(dao.countPending(identityId) < MAX_PENDING) {
            AppLanguage.tr("待发送的定时消息已达 $MAX_PENDING 条上限", "You already have $MAX_PENDING pending messages")
        }
        val entity = ScheduledMessageEntity(
            identityId = identityId,
            roleId = roleId,
            text = trimmed,
            scheduledAtMillis = atMillis,
            createdAtMillis = now,
            status = ScheduledMessageEntity.STATUS_PENDING,
        )
        entity.copy(id = dao.insert(entity))
    }

    suspend fun cancel(id: Long) {
        dao.updateStatus(id, ScheduledMessageEntity.STATUS_CANCELLED)
    }

    suspend fun retry(id: Long, now: Long = System.currentTimeMillis()) {
        dao.requeueFailed(id, now)
    }

    /** 当前身份下已到期、且不在退避等待中的任务。 */
    suspend fun due(now: Long = System.currentTimeMillis()): List<ScheduledMessageEntity> {
        val identityId = identities.currentId()
        return dao.getDue(now).filter { it.identityId == identityId }
    }

    suspend fun markSending(item: ScheduledMessageEntity, now: Long) {
        dao.updateState(
            id = item.id,
            status = ScheduledMessageEntity.STATUS_SENDING,
            conversationId = item.sentConversationId,
            error = "",
            attemptAt = now,
            nextAttemptAt = now + RETRY_BACKOFF_MILLIS,
            retryCount = item.retryCount + 1,
        )
    }

    suspend fun markSent(id: Long, conversationId: Long) {
        dao.updateState(
            id = id,
            status = ScheduledMessageEntity.STATUS_SENT,
            conversationId = conversationId,
            error = "",
            attemptAt = System.currentTimeMillis(),
            nextAttemptAt = 0L,
            retryCount = 0,
        )
    }

    suspend fun markFailed(id: Long, message: String, retryCount: Int) {
        dao.updateState(
            id = id,
            status = ScheduledMessageEntity.STATUS_FAILED,
            conversationId = null,
            error = message.take(240),
            attemptAt = System.currentTimeMillis(),
            nextAttemptAt = 0L,
            retryCount = retryCount,
        )
    }

    /** 引擎忙碌：稍后再试，不记失败。 */
    suspend fun deferBusy(id: Long, now: Long, retryCount: Int) {
        dao.updateState(
            id = id,
            status = ScheduledMessageEntity.STATUS_PENDING,
            conversationId = null,
            error = "",
            attemptAt = now,
            nextAttemptAt = now + BUSY_BACKOFF_MILLIS,
            retryCount = retryCount,
        )
    }
}
