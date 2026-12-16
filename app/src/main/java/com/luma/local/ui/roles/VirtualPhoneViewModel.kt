package com.luma.local.ui.roles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.MemoryEntryEntity
import com.luma.local.data.db.MessageEntity
import com.luma.local.data.repo.MemoryRepository
import com.luma.local.data.repo.StoryWorld
import com.luma.local.di.AppContainer
import com.luma.local.domain.StoryWorldPolicy
import com.luma.local.domain.VirtualAgentRecord
import com.luma.local.domain.VirtualAgentTool
import com.luma.local.domain.VirtualContact
import com.luma.local.domain.VirtualDiaryEntry
import com.luma.local.domain.VirtualHeartSample
import com.luma.local.domain.VirtualListing
import com.luma.local.domain.VirtualMemo
import com.luma.local.domain.VirtualMemoCategory
import com.luma.local.domain.VirtualPhoneAIExchange
import com.luma.local.domain.VirtualPhoneBox
import com.luma.local.domain.VirtualPhonePolicy
import com.luma.local.domain.VirtualPhonePrompts
import com.luma.local.domain.VirtualPhoneSettings
import com.luma.local.domain.VirtualPhoneSmsEligibility
import com.luma.local.domain.VirtualSmsMessage
import com.luma.local.domain.VirtualSmsThread
import com.luma.local.domain.VirtualWishItem
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class VirtualPhoneViewModel(container: AppContainer) : ViewModel() {
    private val repo = container.virtualPhoneRepository
    private val identityRepo = container.identityRepository
    private val worldRepo = container.worldRepository
    private val roleRepo = container.roleRepository
    private val chatRepo = container.chatRepository
    private val memoryRepo = container.memoryRepository
    /** 虚拟手机语境默认不出网，是否允许由 CloudEgressPolicy + 用户设置决定。 */
    private val CLOUD_FEATURE = com.luma.local.domain.CloudEgressPolicy.Feature.VIRTUAL_PHONE

    private val oneShot = container.oneShotTextGenerator

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _roleId = MutableStateFlow(0L)
    val roleId: StateFlow<Long> = _roleId.asStateFlow()

    private val _identityId = MutableStateFlow(1L)
    val identityId: StateFlow<Long> = _identityId.asStateFlow()

    private val _box = MutableStateFlow(VirtualPhoneBox(0L, 0L))
    val box: StateFlow<VirtualPhoneBox> = _box.asStateFlow()

    private val _eligibility = MutableStateFlow<VirtualPhoneSmsEligibility>(VirtualPhoneSmsEligibility.BlockedMissingWorld)
    val eligibility: StateFlow<VirtualPhoneSmsEligibility> = _eligibility.asStateFlow()

    /** 关系伙伴 id → 真实角色名（供短信页选择对话对象）。 */
    private val _partnerNames = MutableStateFlow<Map<Long, String>>(emptyMap())
    val partnerNames: StateFlow<Map<Long, String>> = _partnerNames.asStateFlow()

    private val _settings = MutableStateFlow(VirtualPhoneSettings())
    val settings: StateFlow<VirtualPhoneSettings> = _settings.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 通讯录：由世界观关系推导（不单独持久化）。 */
    private val _contacts = MutableStateFlow<List<VirtualContact>>(emptyList())
    val contacts: StateFlow<List<VirtualContact>> = _contacts.asStateFlow()

    /** 新仓股票盘中刷新计数（0 = 开盘基准），仅会话内有效。 */
    private val _stockTick = MutableStateFlow(0)
    val stockTick: StateFlow<Int> = _stockTick.asStateFlow()

    fun refreshStocks() {
        _stockTick.value = (_stockTick.value + 1).coerceAtMost(40)
    }

    fun open(roleId: Long) {
        _roleId.value = roleId
        val token = openToken.incrementAndGet()
        viewModelScope.launch {
            val identityId = identityRepo.currentId()
            val loaded = repo.load(identityId, roleId)
            // 期间又切换了角色/身份：这次加载结果作废，不能覆盖新角色的界面状态。
            if (openToken.get() != token || _roleId.value != roleId) return@launch
            _identityId.value = identityId
            _box.value = loaded
            _settings.value = repo.loadSettings()
            val world = worldRepo.worldForRole(identityId, roleId)
            if (openToken.get() != token) return@launch
            // iOS 契约：短信资格基于角色的可见世界观关系，而非全部成员。
            val eligibility = VirtualPhonePolicy.smsEligibility(
                worldTitle = world?.setting?.title,
                memberRoleIds = world?.roleIds.orEmpty(),
                relationships = world?.relationships.orEmpty(),
                ownerRoleId = roleId,
            )
            _eligibility.value = eligibility
            val allNames = roleRepo.getAll().associate { it.id to it.name }
            _partnerNames.value = if (eligibility is VirtualPhoneSmsEligibility.Ready) {
                eligibility.partnerRoleIds.associateWith { pid ->
                    allNames[pid] ?: AppLanguage.tr("伙伴", "Contact")
                }
            } else emptyMap()
            // 通讯录：把该角色可见的世界观关系单独列出来（含关系称谓与最近短信预览）。
            _contacts.value = buildContacts(roleId, world, loaded, allNames)
            // 记忆阁楼自动生成（开关开启且到冷却时悄悄收藏一句）。
            maybeAutoAttic(roleId, identityId, loaded, _settings.value)
        }
    }

    private fun buildContacts(
        roleId: Long,
        world: StoryWorld?,
        box: VirtualPhoneBox,
        allNames: Map<Long, String>,
    ): List<VirtualContact> {
        if (world == null) return emptyList()
        val visible = StoryWorldPolicy.visibleRelationships(
            memberRoleIds = world.roleIds,
            relationships = world.relationships,
            forRoleId = roleId,
        )
        val contacts = LinkedHashMap<Long, VirtualContact>()
        visible.forEach { rel ->
            val otherId = if (rel.sourceRoleId == roleId) rel.targetRoleId else rel.sourceRoleId
            if (otherId == roleId) return@forEach
            val name = allNames[otherId] ?: AppLanguage.tr("伙伴", "Contact")
            val thread = box.smsThreads.firstOrNull { it.partnerRoleId == otherId }
            val label = rel.perspectiveLabel(roleId)
            // 同一伙伴多条关系时保留第一条称谓，避免重复联系人。
            if (!contacts.containsKey(otherId)) {
                contacts[otherId] = VirtualContact(
                    roleId = otherId,
                    name = name,
                    relationLabel = label,
                    note = rel.note.orEmpty(),
                    lastSmsPreview = thread?.previewText.orEmpty(),
                    hasSmsThread = thread != null,
                )
            }
        }
        return contacts.values.sortedBy { it.name }
    }

    fun setAutoSmsUpdate(enabled: Boolean) {
        viewModelScope.launch {
            val next = _settings.value.copy(allowAutoSmsUpdate = enabled)
            repo.saveSettings(next)
            _settings.value = next
        }
    }

    // ---- 短信 ----

    fun addSmsThread(partnerName: String, partnerRoleId: Long) {
        if (_eligibility.value !is VirtualPhoneSmsEligibility.Ready) {
            _message.value = AppLanguage.tr(
                "需要先在世界观里为该角色设置关系，才能生成虚构短信",
                "Assign this character to a story world with other characters first",
            )
            return
        }
        viewModelScope.launch {
            val worldId = worldRepo.worldForRole(_identityId.value, _roleId.value)?.setting?.id ?: 0L
            val thread = VirtualSmsThread(partnerRoleId = partnerRoleId, partnerName = partnerName, worldId = worldId)
            _box.value = repo.addSmsThread(_box.value, thread)
        }
    }

    /** 手动短信（对齐 iOS addManualVirtualSms）：需 Ready 资格 + 真实角色名 + 200 字上限。 */
    fun addSmsMessage(threadId: Long, text: String, isIncoming: Boolean) {
        val clean = text.trim().ifEmpty { return }
        val eligibility = _eligibility.value
        if (eligibility !is VirtualPhoneSmsEligibility.Ready) {
            _message.value = eligibilityMessage(eligibility)
            return
        }
        val thread = _box.value.smsThreads.firstOrNull { it.id == threadId } ?: return
        if (thread.partnerRoleId !in eligibility.partnerRoleIds) {
            _message.value = AppLanguage.tr(
                "该角色不在当前世界观关系中，无法发送虚构短信。",
                "This character has no relationship with the owner in the current world.",
            )
            return
        }
        viewModelScope.launch {
            val ownerName = roleRepo.get(_roleId.value)?.name ?: AppLanguage.tr("我", "Me")
            val partnerName = roleRepo.get(thread.partnerRoleId)?.name ?: thread.partnerName
            val msg = VirtualSmsMessage(
                senderRoleId = if (isIncoming) thread.partnerRoleId else _roleId.value,
                senderName = if (isIncoming) partnerName else ownerName,
                text = clean.take(200), isIncoming = isIncoming, isManual = true,
            )
            _box.value = repo.addSmsMessage(_box.value, threadId, msg)
        }
    }

    fun deleteSmsThread(id: Long) = viewModelScope.launch { _box.value = repo.deleteSmsThread(_box.value, id) }

    fun deleteSmsMessage(threadId: Long, messageId: Long) = viewModelScope.launch {
        _box.value = repo.deleteSmsMessage(_box.value, threadId, messageId)
    }

    /** 把一条短信写入独立记忆（对齐 iOS writeSmsToMemory）。 */
    fun writeSmsToMemory(threadId: Long, messageId: Long) {
        val thread = _box.value.smsThreads.firstOrNull { it.id == threadId } ?: return
        val message = thread.messages.firstOrNull { it.id == messageId } ?: return
        if (message.writtenToMemory == true || message.text.isBlank()) return
        viewModelScope.launch {
            runCatching {
                memoryRepo.save(
                    identityId = _identityId.value,
                    title = AppLanguage.tr("虚拟短信", "Virtual SMS"),
                    content = "【TA的手机短信】${message.senderName}：${message.text}",
                    roleId = _roleId.value,
                    worldId = thread.worldId.takeIf { it > 0L },
                    source = MemoryEntryEntity.SOURCE_MANUAL,
                )
                _box.value = repo.markSmsWrittenToMemory(_box.value, threadId, messageId)
            }.onFailure { t ->
                if (t is kotlinx.coroutines.CancellationException) throw t
                _message.value = t.message?.take(160)
            }
        }
    }

    /** AI 生成短信往来（对齐 iOS generateVirtualSms，token 上限 320）。 */
    fun generateSms(partnerRoleId: Long) {
        val eligibility = _eligibility.value
        if (eligibility !is VirtualPhoneSmsEligibility.Ready) {
            _message.value = eligibilityMessage(eligibility)
            return
        }
        if (partnerRoleId !in eligibility.partnerRoleIds) {
            _message.value = AppLanguage.tr(
                "请先在世界观中建立该角色与其它角色的关系后再生成短信。",
                "Create a relationship between this character and others in the story world first.",
            )
            return
        }
        launchGeneration(failure = AppLanguage.tr("短信生成失败", "SMS generation failed")) {
            val startedRole = _roleId.value
            val startedIdentity = _identityId.value
            val owner = roleRepo.get(startedRole) ?: return@launchGeneration
            val partner = roleRepo.get(partnerRoleId) ?: return@launchGeneration
            val world = worldRepo.worldForRole(startedIdentity, startedRole)
                ?: error(AppLanguage.tr("请先为角色设置世界观。", "Assign a story world first."))
            val roleNames = roleRepo.getAll().associate { it.id to it.name }
            val relations = StoryWorldPolicy.promptSections(
                world.roleIds, world.relationships, world.groups, startedRole, roleNames,
            )
            val snippet = memorySnippet(world.setting.id, 4, 60)
            val prompt = VirtualPhonePrompts.sms(
                ownerName = owner.name, partnerName = partner.name,
                worldTitle = world.setting.title, worldSummary = world.setting.description,
                relations = relations, ownerPersonality = owner.personality,
                partnerPersonality = partner.personality, memorySnippet = snippet,
            )
            val raw = oneShot.complete(startedIdentity, startedRole, prompt, 320, feature = CLOUD_FEATURE)
            val messages = VirtualPhonePrompts.parseSms(raw, startedRole, owner.name, partnerRoleId, partner.name)
            check(messages.isNotEmpty()) {
                AppLanguage.tr("模型没有生成可解析的虚构短信内容。", "The model returned no parsable virtual SMS.")
            }
            commitGeneration(startedRole, startedIdentity) {
                _box.value = repo.addSmsGenerated(_box.value, partnerRoleId, partner.name, world.setting.id, messages)
            }
        }
    }

    private fun eligibilityMessage(eligibility: VirtualPhoneSmsEligibility): String = when (eligibility) {
        is VirtualPhoneSmsEligibility.BlockedMissingWorld ->
            AppLanguage.tr("请先为角色设置世界观。", "Assign a story world first.")
        is VirtualPhoneSmsEligibility.BlockedMissingRelations -> AppLanguage.tr(
            "「${eligibility.worldTitle}」里还没有与该角色的关系连线，先去世界观添加关系。",
            "No relationships for this character in \"${eligibility.worldTitle}\" yet.",
        )
        is VirtualPhoneSmsEligibility.Ready -> ""
    }

    // ---- 二手 ----

    fun addListing(title: String, price: String, condition: String, story: String) {
        val clean = title.trim().ifEmpty { return }
        viewModelScope.launch {
            _box.value = repo.addListing(_box.value, VirtualListing(
                title = clean, priceText = price.trim(), condition = condition.trim(), story = story.trim(), isManual = true,
            ))
        }
    }

    fun deleteListing(id: Long) = viewModelScope.launch { _box.value = repo.deleteListing(_box.value, id) }

    /** AI 上架闲置（对齐 iOS generateVirtualListings，token 上限 320）。 */
    fun generateListings() = launchGeneration(
        failure = AppLanguage.tr("闲置生成失败", "Listing generation failed"),
    ) {
        val startedRole = _roleId.value
        val startedIdentity = _identityId.value
        val owner = roleRepo.get(startedRole) ?: return@launchGeneration
        val world = worldRepo.worldForRole(startedIdentity, startedRole)
        val messages = recentMessages()
        val memories = matchingMemories(world?.setting?.id)
        if (!VirtualPhonePolicy.hasListingContext(messages.isNotEmpty(), memories.isNotEmpty(), world?.setting?.description)) {
            error(AppLanguage.tr(
                "暂无足够对话或经历语境，先和 TA 聊几句后再生成吧。",
                "Not enough context yet. Chat with the character first.",
            ))
        }
        val prompt = VirtualPhonePrompts.listings(
            ownerName = owner.name, ownerPersonality = owner.personality,
            worldTitle = world?.setting?.title, worldSummary = world?.setting?.description,
            chatLines = chatLines(messages, owner.name), memorySnippet = joinMemories(memories, 4, 60),
        )
        val raw = oneShot.complete(startedIdentity, startedRole, prompt, 320, feature = CLOUD_FEATURE)
        val items = VirtualPhonePrompts.parseListings(raw)
        check(items.isNotEmpty()) {
            AppLanguage.tr("模型没有生成可解析的虚构闲置物品。", "The model returned no parsable virtual listings.")
        }
        commitGeneration(startedRole, startedIdentity) {
            _box.value = repo.addListingsGenerated(_box.value, items)
        }
    }

    // ---- 备忘录 ----

    fun addMemo(title: String, body: String, category: VirtualMemoCategory) {
        val memo = VirtualPhonePolicy.sanitizedMemo(title, body, category) ?: return
        viewModelScope.launch { _box.value = repo.addMemo(_box.value, memo.copy(isManual = true)) }
    }

    fun updateMemo(memo: VirtualMemo) = viewModelScope.launch { _box.value = repo.updateMemo(_box.value, memo) }

    fun deleteMemo(id: Long) = viewModelScope.launch { _box.value = repo.deleteMemo(_box.value, id) }

    /** AI 写备忘录（对齐 iOS generateVirtualMemo，token 上限 320；iOS 无语境前置校验）。 */
    fun generateMemo() = launchGeneration(
        failure = AppLanguage.tr("备忘录生成失败", "Memo generation failed"),
    ) {
        val startedRole = _roleId.value
        val startedIdentity = _identityId.value
        val owner = roleRepo.get(startedRole) ?: return@launchGeneration
        val world = worldRepo.worldForRole(startedIdentity, startedRole)
        val messages = recentMessages()
        val memories = matchingMemories(world?.setting?.id)
        val prompt = VirtualPhonePrompts.memo(
            ownerName = owner.name, ownerPersonality = owner.personality,
            worldTitle = world?.setting?.title,
            chatLines = chatLines(messages, owner.name), memorySnippet = joinMemories(memories, 4, 60),
        )
        val raw = oneShot.complete(startedIdentity, startedRole, prompt, 320, feature = CLOUD_FEATURE)
        val memo = VirtualPhonePrompts.parseMemo(raw)
            ?: error(AppLanguage.tr("模型没有生成可解析的备忘录内容。", "The model returned no parsable memo."))
        commitGeneration(startedRole, startedIdentity) {
            _box.value = repo.addMemo(_box.value, memo)
        }
    }

    // ---- 日记 / 心愿单 / 心率 / 小智能体（对齐 iOS VirtualPhoneScreens 新增 App）----

    fun addDiaryEntry(title: String, body: String, mood: String) {
        val cleanBody = body.trim()
        if (cleanBody.isEmpty()) return
        viewModelScope.launch {
            _box.value = repo.addDiaryEntry(
                _box.value,
                VirtualDiaryEntry(
                    title = title.trim().ifBlank { "今日心事" }.take(40),
                    body = cleanBody.take(1200),
                    mood = mood.trim().ifBlank { "平静" }.take(16),
                    isManual = true,
                ),
            )
        }
    }

    fun updateDiaryEntry(entry: VirtualDiaryEntry) = viewModelScope.launch {
        _box.value = repo.updateDiaryEntry(_box.value, entry)
    }

    fun deleteDiaryEntry(id: Long) = viewModelScope.launch { _box.value = repo.deleteDiaryEntry(_box.value, id) }

    fun addWish(title: String, note: String) {
        val cleanTitle = title.trim()
        // iOS 契约：标题为空或超过 80 字直接拒绝（不截断）。
        if (cleanTitle.isEmpty() || cleanTitle.length > 80) return
        if (VirtualPhonePolicy.isDuplicateWishTitle(_box.value.wishes, cleanTitle)) {
            _message.value = AppLanguage.tr("该心愿已经在清单中。", "This wish is already on the list.")
            return
        }
        viewModelScope.launch {
            _box.value = repo.addWish(
                _box.value,
                VirtualWishItem(title = cleanTitle, note = note.trim().take(300)),
            )
        }
    }

    fun toggleWishFulfilled(item: VirtualWishItem) {
        val next = if (item.isFulfilled) {
            item.copy(isFulfilled = false, fulfilledAt = null)
        } else {
            item.copy(isFulfilled = true, fulfilledAt = System.currentTimeMillis())
        }
        viewModelScope.launch { _box.value = repo.updateWish(_box.value, next) }
    }

    fun deleteWish(id: Long) = viewModelScope.launch { _box.value = repo.deleteWish(_box.value, id) }

    // ---- 记忆阁楼 ----

    fun setAutoAtticUpdate(enabled: Boolean) {
        viewModelScope.launch {
            val next = _settings.value.copy(allowAutoAtticUpdate = enabled)
            repo.saveSettings(next)
            _settings.value = next
        }
    }

    fun deleteAtticMemory(id: Long) = viewModelScope.launch {
        val idn = _identityId.value; val rid = _roleId.value
        _box.value = repo.deleteAtticMemory(idn, rid, id)
    }

    /** 手动让角色收藏一句用户说过的动心原话。 */
    fun generateAttic() = launchGeneration(
        failure = AppLanguage.tr("没能生成记忆阁楼收藏", "Couldn't generate an attic memory"),
    ) {
        val startedRole = _roleId.value
        val startedIdentity = _identityId.value
        val userLines = userSaidLines()
        if (userLines.isEmpty()) {
            _message.value = AppLanguage.tr("还没有可收藏的对话，先和 TA 聊几句吧", "No conversation to keep yet — chat a little first")
            return@launchGeneration
        }
        val role = roleRepo.get(startedRole) ?: return@launchGeneration
        val world = worldRepo.worldForRole(startedIdentity, startedRole)
        val prompt = VirtualPhonePrompts.attic(
            ownerName = role.name,
            ownerPersonality = role.personality,
            worldTitle = world?.setting?.title,
            userLines = userLines,
            existingQuotes = _box.value.atticMemories.map { it.quote },
        )
        val raw = oneShot.complete(startedIdentity, startedRole, prompt, maxTokens = 220, feature = CLOUD_FEATURE)
        val memory = VirtualPhonePrompts.parseAttic(raw, userLines)
        if (memory == null) {
            _message.value = AppLanguage.tr("模型没能挑出一句你说过的原话", "The model didn't pick a line you actually said")
        } else {
            commitGeneration(startedRole, startedIdentity) {
                _box.value = repo.addAtticMemory(startedIdentity, startedRole, memory.copy(isManual = true))
            }
        }
    }

    /** 打开虚拟手机时按冷却悄悄自动收藏（开关开启才执行）。 */
    private fun maybeAutoAttic(roleId: Long, identityId: Long, box: VirtualPhoneBox, settings: VirtualPhoneSettings) {
        if (!settings.allowAutoAtticUpdate) return
        viewModelScope.launch {
            val userLines = userSaidLines()
            if (!VirtualPhonePolicy.shouldAutoAttic(box.lastAtticGeneratedAt, System.currentTimeMillis(), userLines.size)) return@launch
            val role = roleRepo.get(roleId) ?: return@launch
            val world = worldRepo.worldForRole(identityId, roleId)
            val prompt = VirtualPhonePrompts.attic(
                ownerName = role.name, ownerPersonality = role.personality,
                worldTitle = world?.setting?.title, userLines = userLines,
                existingQuotes = box.atticMemories.map { it.quote },
            )
            val raw = runCatching {
                oneShot.complete(identityId, roleId, prompt, maxTokens = 220, feature = CLOUD_FEATURE)
            }.getOrNull() ?: return@launch
            val memory = VirtualPhonePrompts.parseAttic(raw, userLines) ?: return@launch
            // 自动收藏不打扰用户：仅当仍是同一角色/身份时静默写入。
            if (_roleId.value == roleId && _identityId.value == identityId) {
                _box.value = repo.addAtticMemory(identityId, roleId, memory.copy(isManual = false))
            }
        }
    }

    /** 只取用户真实说过的话（非错误、非空），供阁楼挑选。 */
    private suspend fun userSaidLines(): List<String> =
        recentMessages().filter { it.role == MessageEntity.ROLE_USER }
            .mapNotNull { it.content.trim().takeIf { c -> c.isNotBlank() } }
            .takeLast(40)

    // ---- 应用市场：安装 / 卸载 ----

    fun installApp(key: String) = viewModelScope.launch {
        _box.value = repo.installApp(_identityId.value, _roleId.value, key)
    }

    fun uninstallApp(key: String) = viewModelScope.launch {
        _box.value = repo.uninstallApp(_identityId.value, _roleId.value, key)
    }

    fun addHeartSample(bpm: Int, mood: String, note: String) {
        if (bpm !in 40..200) return
        viewModelScope.launch {
            _box.value = repo.addHeartSample(
                _box.value,
                VirtualHeartSample(bpm = bpm, mood = mood.trim().ifBlank { "平静" }, note = note.trim().take(160)),
            )
        }
    }

    /** 生成一篇角色私人日记（对齐 iOS generateVirtualDiary，token 上限 520）。 */
    fun generateDiary() = launchGeneration(
        failure = AppLanguage.tr("日记生成失败", "Diary generation failed"),
    ) {
        val startedRole = _roleId.value
        val startedIdentity = _identityId.value
        val role = roleRepo.get(startedRole) ?: return@launchGeneration
        val world = worldRepo.worldForRole(startedIdentity, startedRole)?.setting
        val dialogue = recentMessages().takeLast(7).joinToString("\n") { m ->
            "${speakerName(m, role.name)}：${m.content.take(85)}"
        }
        val prompt = VirtualPhonePrompts.diary(
            role = role,
            worldTitle = world?.title,
            dialogue = dialogue,
            memories = memorySnippet(world?.id, 4, 80),
        )
        val raw = oneShot.complete(startedIdentity, startedRole, prompt, 520, feature = CLOUD_FEATURE)
        val entry = VirtualPhonePrompts.parseDiary(raw)
            ?: error(AppLanguage.tr("模型没有返回符合格式的日记。", "The model returned no well-formed diary."))
        commitGeneration(startedRole, startedIdentity) {
            _box.value = repo.addDiaryEntry(_box.value, entry)
        }
    }

    /** 生成一次剧情心率（对齐 iOS generateVirtualHeart，token 上限 180）。 */
    fun generateHeart() = launchGeneration(
        failure = AppLanguage.tr("心率生成失败", "Heart rate generation failed"),
    ) {
        val startedRole = _roleId.value
        val startedIdentity = _identityId.value
        val role = roleRepo.get(startedRole) ?: return@launchGeneration
        val dialogue = recentMessages().takeLast(4).joinToString("；") { it.content.take(100) }
        val raw = oneShot.complete(
            startedIdentity,
            startedRole,
            VirtualPhonePrompts.heart(role, worldTitle(), dialogue),
            180,
            feature = CLOUD_FEATURE,
        )
        val sample = VirtualPhonePrompts.parseHeart(raw)
            ?: error(AppLanguage.tr("模型没有返回有效的虚拟心率记录。", "The model returned no valid virtual heart sample."))
        commitGeneration(startedRole, startedIdentity) {
            _box.value = repo.addHeartSample(_box.value, sample)
        }
    }

    /** 调用某个小智能体（对齐 iOS runVirtualAgent，token 上限 420，文本 1200 字，保留 90 条）。 */
    fun runAgent(tool: VirtualAgentTool) = launchGeneration(
        failure = AppLanguage.tr("小智能体运行失败", "Agent run failed"),
    ) {
        val startedRole = _roleId.value
        val startedIdentity = _identityId.value
        val role = roleRepo.get(startedRole) ?: return@launchGeneration
        val world = worldRepo.worldForRole(startedIdentity, startedRole)
        val roleNames = roleRepo.getAll().associate { it.id to it.name }
        val people = if (world != null) {
            StoryWorldPolicy.visibleRelationships(world.roleIds, world.relationships, startedRole)
                .flatMap { listOf(it.sourceRoleId, it.targetRoleId) }
                .filter { it != startedRole }.distinct()
                .mapNotNull { roleNames[it] }
                .joinToString("、")
        } else ""
        val prompt = VirtualPhonePrompts.agent(
            role = role,
            tool = tool,
            worldTitle = world?.setting?.title,
            dialogue = recentMessages().takeLast(6).joinToString("；") { it.content.take(100) },
            memories = memorySnippet(world?.setting?.id, 3, 70),
            relatedPeople = people,
        )
        val text = oneShot.complete(startedIdentity, startedRole, prompt, 420, feature = CLOUD_FEATURE).trim().take(1200)
        if (text.isBlank()) error(AppLanguage.tr("智能体没有返回内容。", "The agent returned nothing."))
        commitGeneration(startedRole, startedIdentity) {
            _box.value = repo.addAgentRecord(_box.value, VirtualAgentRecord(tool = tool, text = text))
        }
    }

    fun deleteAgentRecord(id: Long) = viewModelScope.launch { _box.value = repo.deleteAgentRecord(_box.value, id) }

    // ---- 手机 AI 问答（对齐 iOS askVirtualPhoneAI，token 上限 440）----

    fun askPhoneAI(question: String) {
        val q = question.trim()
        if (q.isEmpty()) return
        if (q.length > VirtualPhonePolicy.MAX_AI_QUESTION) {
            _message.value = AppLanguage.tr("请输入不超过 800 字的问题。", "Please keep the question within 800 characters.")
            return
        }
        launchGeneration(failure = AppLanguage.tr("手机 AI 回答失败", "Phone AI failed")) {
            val startedRole = _roleId.value
            val startedIdentity = _identityId.value
            val owner = roleRepo.get(startedRole) ?: return@launchGeneration
            val world = worldRepo.worldForRole(startedIdentity, startedRole)?.setting
            val prompt = VirtualPhonePrompts.phoneAI(
                ownerName = owner.name, ownerBackground = owner.background,
                worldTitle = world?.title, memorySnippet = memorySnippet(world?.id, 3, 75),
                history = _box.value.aiExchanges, question = q,
            )
            val raw = oneShot.complete(startedIdentity, startedRole, prompt, 440, feature = CLOUD_FEATURE)
            val answer = raw.trim()
            check(answer.isNotEmpty()) {
                AppLanguage.tr("手机 AI 没有返回回答。", "The phone AI returned no answer.")
            }
            commitGeneration(startedRole, startedIdentity) {
                _box.value = repo.addAiExchange(_box.value, VirtualPhoneAIExchange(question = q, answer = answer))
            }
        }
    }

    fun deleteAiExchange(id: Long) = viewModelScope.launch { _box.value = repo.deleteAiExchange(_box.value, id) }

    /** 推测一项角色小心愿（对齐 iOS generateVirtualWish，token 上限 180，标题去重）。 */
    fun generateWish() = launchGeneration(
        failure = AppLanguage.tr("心愿生成失败", "Wish generation failed"),
    ) {
        val startedRole = _roleId.value
        val startedIdentity = _identityId.value
        val role = roleRepo.get(startedRole) ?: return@launchGeneration
        val world = worldRepo.worldForRole(startedIdentity, startedRole)?.setting
        val prompt = VirtualPhonePrompts.wish(
            role = role,
            worldTitle = world?.title,
            dialogue = recentMessages().takeLast(5).joinToString("；") { it.content.take(100) },
            memories = memorySnippet(world?.id, 4, 75),
            existingTitles = _box.value.wishes.map { it.title },
        )
        val raw = oneShot.complete(startedIdentity, startedRole, prompt, 180, feature = CLOUD_FEATURE)
        val item = VirtualPhonePrompts.parseWish(raw)
            ?: error(AppLanguage.tr("模型没有生成有效的心愿清单条目。", "The model returned no valid wish item."))
        if (VirtualPhonePolicy.isDuplicateWishTitle(_box.value.wishes, item.title)) {
            error(AppLanguage.tr("该心愿已经在清单中。", "This wish is already on the list."))
        }
        commitGeneration(startedRole, startedIdentity) {
            _box.value = repo.addWish(_box.value, item)
        }
    }

    // ---- 语境辅助（对齐 iOS MemoryScope.matching / 对话过滤）----

    private suspend fun worldTitle(): String? =
        worldRepo.worldForRole(_identityId.value, _roleId.value)?.setting?.title

    /** 最近真实聊天消息：过滤错误消息与空白内容（对齐 iOS 生成前的对话过滤）。 */
    private suspend fun recentMessages(): List<MessageEntity> {
        val conversation = chatRepo.mostRecentConversationForRole(_roleId.value) ?: return emptyList()
        // 生成语境最多用最近 8 条；只取最近 64 条原始消息，避免长会话全量加载。
        return chatRepo.getRecentMessages(conversation.id, 64).filter { !it.isError && it.content.isNotBlank() }
    }

    private fun speakerName(message: MessageEntity, roleName: String): String =
        if (message.role == MessageEntity.ROLE_USER) AppLanguage.tr("用户", "User") else roleName

    /** 二手/备忘录共用的聊天语境行（对齐 iOS：最近 8 条、每条 80 字、换行分隔）。 */
    private fun chatLines(messages: List<MessageEntity>, roleName: String): String =
        messages.takeLast(8).joinToString("\n") { m -> "${speakerName(m, roleName)}: ${m.content.take(80)}" }

    /** 对齐 iOS MemoryScope.matching(identity, persona, world) 的记忆作用域；worldId 由调用方复用已查到的世界观。 */
    private suspend fun matchingMemories(worldId: Long?): List<MemoryEntryEntity> {
        // 标记「仅存本机」的记忆不进任何虚拟手机提示词：该语境存在被发往云端的可能。
        // 作用域与 localOnly 剔除都下推到 SQLite（语义等同 getAll + filterNot + matchingMemories）。
        val roleId = _roleId.value
        val entries = memoryRepo.getScopedMemories(
            identityId = _identityId.value,
            roleId = if (roleId > 0L) roleId else 0L,
            worldId = worldId ?: 0L,
            excludeLocalOnly = true,
        )
        return MemoryRepository.matchingMemories(entries, roleId.takeIf { it > 0L }, worldId)
    }

    private fun joinMemories(memories: List<MemoryEntryEntity>, count: Int, cap: Int): String =
        memories.takeLast(count).joinToString("；") { it.content.take(cap) }

    private suspend fun memorySnippet(worldId: Long?, count: Int, cap: Int): String =
        joinMemories(matchingMemories(worldId), count, cap)

    /** 每次 open() 自增，用于丢弃"上一次打开"的迟到异步结果。 */
    private val openToken = java.util.concurrent.atomic.AtomicLong(0L)

    /** 统一处理 busy / 错误提示，避免生成期间重复点击。 */
    private fun launchGeneration(failure: String, block: suspend () -> Unit) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                block()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _message.value = t.message?.take(160) ?: failure
            } finally {
                _busy.value = false
            }
        }
    }

    /**
     * 生成结果落盘守卫：协程已取消则放弃；生成期间切换了角色或身份则丢弃旧结果，
     * 避免把 A 角色的 AI 生成内容写进 B 角色的匣子（P0：异步任务覆盖新角色数据）。
     */
    private suspend fun commitGeneration(
        roleIdAtStart: Long,
        identityIdAtStart: Long,
        apply: suspend () -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        if (_roleId.value != roleIdAtStart || _identityId.value != identityIdAtStart) return
        apply()
    }

    fun clearMessage() { _message.value = null }
}