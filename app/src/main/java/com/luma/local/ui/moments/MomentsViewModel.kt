package com.luma.local.ui.moments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.MomentCommentEntity
import com.luma.local.data.db.MomentEntity
import com.luma.local.di.AppContainer
import com.luma.local.domain.MembershipController
import com.luma.local.domain.MomentPromptPlaceholders
import com.luma.local.domain.Role
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** 多角色评论批量进度（UI 展示用）。 */
data class MomentCommentBatch(
    val momentId: Long,
    val total: Int,
    val completed: Int = 0,
    val succeeded: Int = 0,
    val failedRoleIds: List<Long> = emptyList(),
    val running: Boolean = true,
) {
    val failedCount: Int get() = failedRoleIds.size
}

data class MomentCommentUi(
    val comment: MomentCommentEntity,
    val authorName: String,
    val avatarUri: String,
)

data class MomentUi(
    val moment: MomentEntity,
    val authorName: String,
    val avatarUri: String,
    val comments: List<MomentCommentUi>,
    val likeCount: Int,
    val likedByMe: Boolean,
    val interactionLabel: String = "",
)

class MomentsViewModel(container: AppContainer) : ViewModel() {

    private val repo = container.momentRepository
    private val settingsRepo = container.settingsRepository
    val activeIdentity = container.identityRepository.active.stateIn(viewModelScope, SharingStarted.Eagerly, com.luma.local.data.db.UserIdentityEntity.DEFAULT)
    private val identities = container.identityRepository
    private val roleRepo = container.roleRepository

    val settings = container.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.luma.local.domain.LumaSettings())

    val roles: StateFlow<List<Role>> = roleRepo.observeRoles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val feed: StateFlow<List<MomentUi>> = combine(
        repo.observeMoments(),
        repo.observeComments(),
        repo.observeLikes(),
        roles,
        activeIdentity,
    ) { moments, comments, likes, roles, identity ->
        val roleMap = roles.associateBy { it.id }
        val commentMap = comments.groupBy { it.momentId }
        val likeMap = likes.groupBy { it.momentId }
        val identityDisplayName = if (identity.name == "我" || identity.name == "Me") AppLanguage.tr("我", "Me") else identity.name
        val deletedRoleLabel = AppLanguage.tr("已删除的角色", "Deleted character")
        val allPartnersLabel = AppLanguage.tr("所有 AI 伙伴", "All AI companions")
        val partnerLabel = AppLanguage.tr("AI 伙伴", "AI companion")
        moments.filter { it.identityId == identity.id }.map { moment ->
            val byUser = moment.authorType == MomentEntity.AUTHOR_USER
            val role = roleMap[moment.roleId]
            val momentComments = commentMap[moment.id].orEmpty()
                .map { comment ->
                    val commentRole = roleMap[comment.roleId]
                    MomentCommentUi(
                        comment = comment,
                        authorName = if (comment.authorType == MomentEntity.AUTHOR_USER) {
                            identityDisplayName
                        } else {
                            commentRole?.name ?: deletedRoleLabel
                        },
                        avatarUri = if (comment.authorType == MomentEntity.AUTHOR_USER) identity.avatarUri else commentRole?.avatarUri.orEmpty(),
                    )
                }
            val momentLikes = likeMap[moment.id].orEmpty()
            MomentUi(
                moment = moment,
                authorName = if (byUser) identityDisplayName else role?.name ?: deletedRoleLabel,
                avatarUri = if (byUser) identity.avatarUri else role?.avatarUri.orEmpty(),
                comments = momentComments,
                likeCount = momentLikes.size,
                interactionLabel = if (byUser) "$identityDisplayName → ${roleMap[moment.targetRoleId]?.name ?: allPartnersLabel}" else "${role?.name ?: partnerLabel} → $identityDisplayName",
                likedByMe = momentLikes.any { it.actorType == MomentEntity.AUTHOR_USER },
            )
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun clearMessage() {
        _message.value = null
    }

    fun post(
        content: String,
        imageUris: List<String>,
        targetRoleId: Long = 0L,
        locationName: String = "",
        visibility: String = com.luma.local.data.db.MomentEntity.VISIBILITY_EVERYONE,
        visibleRoleIds: List<Long> = emptyList(),
        mentionedRoleIds: List<Long> = emptyList(),
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repo.addUserMoment(
                    content = content,
                    imageUris = imageUris,
                    targetRoleId = targetRoleId,
                    locationName = locationName,
                    visibility = visibility,
                    visibleRoleIds = visibleRoleIds,
                    mentionedRoleIds = mentionedRoleIds,
                )
            }
                .onFailure { _message.value = AppLanguage.tr("发布失败：${it.message ?: "未知错误"}", "Failed to post: ${it.message ?: "Unknown error"}") }
        }
    }

    fun deleteMoment(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repo.deleteMoment(id) }
                .onFailure { _message.value = AppLanguage.tr("删除失败：${it.message ?: "未知错误"}", "Failed to delete: ${it.message ?: "Unknown error"}") }
        }
    }

    fun toggleLike(momentId: Long, liked: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repo.toggleUserLike(momentId, liked) }
        }
    }

    fun addComment(momentId: Long, content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repo.addUserComment(momentId, content) }
                .onFailure { _message.value = AppLanguage.tr("评论失败：${it.message ?: "未知错误"}", "Failed to comment: ${it.message ?: "Unknown error"}") }
        }
    }

    fun deleteComment(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repo.deleteComment(id) }
        }
    }

    /** 依次让选中的角色各发一条动态（使用当前模型，失败的角色会跳过并提示）。
     * [instructionOverride] 非空时按角色展开占位符后覆盖默认朋友圈指令（PRO）。 */
    fun generateMoments(roleIds: List<Long>, instructionOverride: String? = null) {
        if (roleIds.isEmpty() || _generating.value) return
        _generating.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var success = 0
            var lastError: String? = null
            val identityId = identities.currentId()
            roleIds.forEach { roleId ->
                val override = instructionOverride?.takeIf { it.isNotBlank() }?.let { template ->
                    val roleName = roles.value.firstOrNull { it.id == roleId }?.name.orEmpty()
                    MomentPromptPlaceholders.expand(template, roleName, activeIdentity.value.name)
                }
                runCatching { repo.generateMoment(roleId, identityId, override) }
                    .onSuccess { if (it > 0L) success++ }
                    .onFailure { lastError = it.message ?: AppLanguage.tr("生成失败", "Generation failed") }
            }
            _generating.value = false
            _message.value = when {
                success > 0 -> AppLanguage.tr("已生成 $success 条角色动态", "Generated $success moment(s)")
                lastError != null -> AppLanguage.tr("生成失败：$lastError", "Generation failed: $lastError")
                else -> AppLanguage.tr("没有生成新动态", "No new moments generated")
            }
        }
    }

    // ---- 会员分层（v0.10.0）：自动生成 + PRO 提示词 ----

    /** 距上次自动触发的时间戳（内存态，不持久化；架构 §1.4 防抖 30s）。 */
    private var lastAutoTriggerAt: Long = 0L

    /**
     * 生成页进入时由 UI 的 `LaunchedEffect` 调用一次（仅发动态模式触发）。
     * 五条件按序判定，任一不满足则静默跳过（未配云端时由 UI 引导卡提示）：
     * 1) 等级 ≥ MEMBER；2) 自动生成开关开启；3) 云端 API 可用（不回落本地）；
     * 4) 角色非空且当前未在生成中；5) 防抖：每次进页一次 + 距上次 ≥ 30s。
     */
    fun onGenerationScreenEntered(isPostMode: Boolean) {
        if (!isPostMode) return
        val snapshot = settings.value
        val now = System.currentTimeMillis()
        if (!MembershipController.canAutoMoment(snapshot.membership.level)) return
        if (!snapshot.momentAutoGenerate) return
        val cloud = snapshot.cloud
        if (!(cloud.enabled && cloud.isConfigured && !cloud.isTestService)) return
        val allRoles = roles.value
        if (allRoles.isEmpty() || _generating.value) return
        if (now - lastAutoTriggerAt < AUTO_TRIGGER_DEBOUNCE_MS) return
        lastAutoTriggerAt = now
        val template = if (MembershipController.canMomentPrompt(snapshot.membership.level)) {
            snapshot.momentPromptOneshot.ifBlank { snapshot.momentPromptDefault }
        } else {
            ""
        }
        generateMoments(allRoles.map { it.id }, template.ifBlank { null })
    }

    fun setMomentAutoGenerate(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setMomentAutoGenerate(enabled) }
    }

    /** PRO 提示词编辑器保存：两个键一次写入（未修改的一侧传 null 保持不变）。 */
    fun saveMomentPrompt(oneshot: String?, default: String?) {
        viewModelScope.launch { settingsRepo.saveMomentPrompt(oneshot, default) }
    }

    /** 多角色评论批量进度；null 表示当前没有进行过批量评论任务。 */
    private val _commentBatch = MutableStateFlow<MomentCommentBatch?>(null)
    val commentBatch: StateFlow<MomentCommentBatch?> = _commentBatch.asStateFlow()

    private var commentJob: Job? = null

    /** 上一次批量中失败的角色，供「重试失败角色」使用。 */
    private var lastFailedRoleIds: List<Long> = emptyList()

    /**
     * 让多个角色分别对同一条动态生成独立评论。
     *
     * - 并发受 [COMMENT_CONCURRENCY] 限制，避免瞬间打满云端请求；
     * - 每个角色读库时都能看到前面已落库的评论（含作者名），形成有归属的上下文回应；
     * - 某个角色失败不影响其它角色，失败角色可单独重试；
     * - 运行中重复点击直接忽略；[cancelCommentBatch] 可取消尚未开始的任务，
     *   已写入的评论保留。
     */
    fun generateComments(momentId: Long, roleIds: List<Long>) {
        val ids = roleIds.distinct()
        if (ids.isEmpty()) return
        if (commentJob?.isActive == true) return
        _commentBatch.value = MomentCommentBatch(momentId = momentId, total = ids.size)
        commentJob = viewModelScope.launch(Dispatchers.IO) {
            val semaphore = Semaphore(COMMENT_CONCURRENCY)
            val lock = Mutex()
            var succeeded = 0
            val failed = mutableListOf<Long>()
            var cancelled = false
            try {
                coroutineScope {
                    ids.forEach { roleId ->
                        launch {
                            semaphore.withPermit {
                                val outcome = runCatching { repo.generateComment(roleId, momentId) }
                                lock.withLock {
                                    // insert 返回 0 表示该角色对这条动态已有评论、幂等跳过，
                                    // 属于“无需生成”而非失败，因此同样计入成功，避免误导重试。
                                    outcome
                                        .onSuccess { succeeded++ }
                                        .onFailure { failed += roleId }
                                    val snapshot = _commentBatch.value ?: return@withLock
                                    _commentBatch.value = snapshot.copy(
                                        completed = snapshot.completed + 1,
                                        succeeded = succeeded,
                                        failedRoleIds = failed.toList(),
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                cancelled = true
                throw c
            } finally {
                withContext(NonCancellable) {
                    lastFailedRoleIds = failed.toList()
                    _commentBatch.value = _commentBatch.value?.copy(running = false)
                    if (!cancelled) {
                        _message.value = when {
                            failed.isNotEmpty() && succeeded > 0 ->
                                AppLanguage.tr(
                                    "已完成 $succeeded 条评论，${failed.size} 位角色失败，可单独重试",
                                    "Published $succeeded comment(s); ${failed.size} role(s) failed and can be retried",
                                )
                            failed.isNotEmpty() ->
                                AppLanguage.tr("${failed.size} 位角色生成失败，可单独重试", "${failed.size} role(s) failed; retry available")
                            succeeded > 0 ->
                                AppLanguage.tr("已发布 $succeeded 条角色评论", "Published $succeeded comment(s)")
                            else -> AppLanguage.tr("没有生成新评论", "No new comment generated")
                        }
                    }
                }
            }
        }
    }

    /** 取消尚未执行的评论生成；已成功写入的评论保留。 */
    fun cancelCommentBatch() {
        val job = commentJob ?: return
        if (!job.isActive) return
        job.cancel()
        _commentBatch.value = _commentBatch.value?.copy(running = false)
        _message.value = AppLanguage.tr("已取消，已生成的评论保留", "Cancelled; published comments are kept")
    }

    /** 只重试上一次批量中失败的角色（已成功的不会重复生成）。 */
    fun retryFailedComments() {
        val snapshot = _commentBatch.value ?: return
        val retry = lastFailedRoleIds.takeIf { it.isNotEmpty() } ?: return
        if (commentJob?.isActive == true) return
        generateComments(snapshot.momentId, retry)
    }

    /** 兼容旧的单选入口：等价于只勾选一个角色的批量生成。 */
    fun generateComment(momentId: Long, roleId: Long) = generateComments(momentId, listOf(roleId))

    private companion object {
        /** 自动生成防抖间隔（架构 §1.4）。 */
        const val AUTO_TRIGGER_DEBOUNCE_MS = 30_000L

        /** 多角色评论并发上限：兼顾上下文顺序与云端压力。 */
        const val COMMENT_CONCURRENCY = 2
    }
}
