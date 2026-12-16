package com.luma.local.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.GroupConversationEntity
import com.luma.local.data.db.GroupMessageEntity
import com.luma.local.di.AppContainer
import com.luma.local.domain.GroupChatPolicy
import com.luma.local.domain.GroupMember
import com.luma.local.domain.GroupReplyMode
import com.luma.local.domain.Role
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class GroupChatViewModel(container: AppContainer) : ViewModel() {
    private val repo = container.groupChatRepository
    private val roleRepo = container.roleRepository

    val roles: StateFlow<List<Role>> = roleRepo.observeRoles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val conversations: StateFlow<List<GroupConversationEntity>> = repo.observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _activeId = MutableStateFlow(0L)
    val activeId: StateFlow<Long> = _activeId.asStateFlow()

    val messages: StateFlow<List<GroupMessageEntity>> = _activeId
        .flatMapLatest { id -> if (id > 0) repo.observeMessages(id) else flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _speaking = MutableStateFlow<String?>(null)
    /** 当前正在发言的角色名（用于 UI 状态条）。 */
    val speaking: StateFlow<String?> = _speaking.asStateFlow()

    fun open(id: Long) { _activeId.value = id }

    fun close() { _activeId.value = 0L; _speaking.value = null }

    private fun domainMembers(): List<GroupMember> = roles.value.map { GroupMember(it.id, it.name) }

    private fun parseMemberIds(raw: String): List<Long> =
        raw.split(',').mapNotNull { it.trim().toLongOrNull() }

    fun create(title: String, memberIds: List<Long>, mode: GroupReplyMode, onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            val normalized = GroupChatPolicy.normalizedMemberIds(memberIds, domainMembers())
            if (normalized.size < GroupChatPolicy.MIN_MEMBERS) {
                _message.value = AppLanguage.tr(
                    "群聊至少需要 ${GroupChatPolicy.MIN_MEMBERS} 位角色",
                    "A group chat requires at least ${GroupChatPolicy.MIN_MEMBERS} characters",
                )
                return@launch
            }
            val memberObjects = domainMembers().filter { it.id in normalized }
            val finalTitle = GroupChatPolicy.sanitizedTitle(title, memberObjects)
            val id = repo.createConversation(finalTitle, normalized, mode)
            _activeId.value = id
            onCreated(id)
        }
    }

    fun setMode(id: Long, mode: GroupReplyMode) {
        viewModelScope.launch {
            val conv = repo.getConversation(id) ?: return@launch
            repo.updateMeta(id, conv.title, parseMemberIds(conv.memberIds), mode)
        }
    }

    /** 群聊信息页保存：群名、成员、回复模式（对齐 iOS 成员管理 + 群聊信息）。 */
    fun updateGroup(
        id: Long,
        title: String,
        memberIds: List<Long>,
        mode: GroupReplyMode,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch {
            val normalized = GroupChatPolicy.normalizedMemberIds(memberIds, domainMembers())
            if (normalized.size < GroupChatPolicy.MIN_MEMBERS) {
                _message.value = AppLanguage.tr(
                    "群聊至少需要 ${GroupChatPolicy.MIN_MEMBERS} 位角色",
                    "A group chat requires at least ${GroupChatPolicy.MIN_MEMBERS} characters",
                )
                return@launch
            }
            if (normalized.size > GroupChatPolicy.MAX_MEMBERS) {
                _message.value = AppLanguage.tr(
                    "群聊最多 ${GroupChatPolicy.MAX_MEMBERS} 位角色",
                    "A group chat can include at most ${GroupChatPolicy.MAX_MEMBERS} characters",
                )
                return@launch
            }
            val members = domainMembers().filter { it.id in normalized }
            repo.updateMeta(id, GroupChatPolicy.sanitizedTitle(title, members), normalized, mode)
            onDone()
        }
    }

    /** 群聊消息搜索：在已加载的群消息中按关键字过滤（忽略大小写）。 */
    fun searchMessages(query: String): List<GroupMessageEntity> {
        val keyword = query.trim()
        if (keyword.isEmpty()) return emptyList()
        return messages.value.filter { it.text.contains(keyword, ignoreCase = true) }
    }

    /** 发送一条用户消息并逐发言人生成回复。 */
    fun send(text: String) {
        val trimmed = text.trim()
        val convId = _activeId.value
        if (trimmed.isEmpty() || convId <= 0L || _generating.value) return
        viewModelScope.launch {
            _generating.value = true
            try {
                val conv = repo.getConversation(convId) ?: return@launch
                val ids = parseMemberIds(conv.memberIds)
                val members = domainMembers().filter { it.id in ids }
                val mentioned = GroupChatPolicy.mentionedMembers(trimmed, members).map { it.id }
                repo.addUserMessage(convId, trimmed, mentioned)
                repo.generateReplies(
                    conversation = conv,
                    userText = trimmed,
                    mentionedIds = mentioned,
                    onSpeakerStart = { _, name -> _speaking.value = name },
                    onSpeakerDelta = { _, _ -> },
                )
            } catch (t: Throwable) {
                _message.value = t.message ?: AppLanguage.tr("群聊生成失败", "Group chat generation failed")
            } finally {
                _generating.value = false
                _speaking.value = null
            }
        }
    }

    fun togglePinned(id: Long, pinned: Boolean) = viewModelScope.launch { repo.setPinned(id, !pinned) }

    fun delete(id: Long, onDeleted: () -> Unit) = viewModelScope.launch {
        repo.deleteConversation(id)
        if (_activeId.value == id) close()
        onDeleted()
    }

    fun clearMessage() { _message.value = null }
}
