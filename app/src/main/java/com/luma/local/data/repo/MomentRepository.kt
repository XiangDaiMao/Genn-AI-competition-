package com.luma.local.data.repo

import android.content.Context
import android.net.Uri
import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.data.db.CompanionDao
import com.luma.local.data.db.WhisperEntity
import com.luma.local.data.db.MomentCommentEntity
import com.luma.local.data.db.MomentDao
import com.luma.local.data.db.MomentEntity
import com.luma.local.data.db.MomentLikeEntity
import com.luma.local.domain.MomentCommentPolicy
import com.luma.local.domain.MomentPrompts
import com.luma.local.domain.Role
import com.luma.local.domain.forRole
import com.luma.local.inference.answerText
import com.luma.local.domain.PromptComposer
import com.luma.local.domain.SamplerSettings
import com.luma.local.inference.CloudChatClient
import com.luma.local.inference.ConversationSeed
import com.luma.local.inference.LocalEngineRouter
import com.luma.local.inference.ModelRuntimeState
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地朋友圈仓库：动态/点赞/评论的持久化，以及用当前选择的推理模式（云端优先，回落本地）
 * 生成角色内容。
 *
 * 生成使用独立的原生会话（负 id），不会污染聊天会话；云端路径每次都是独立单轮请求，
 * 同样与聊天上下文完全隔离。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MomentRepository(
    private val context: Context,
    private val identityRepository: IdentityRepository,
    private val momentDao: MomentDao,
    private val companionDao: CompanionDao,
    private val worlds: WorldRepository,
    private val roleRepository: RoleRepository,
    private val promptPresetRepository: PromptPresetRepository,
    private val modelRepository: ModelRepository,
    private val modelSettingsRepository: ModelSettingsRepository,
    private val settingsRepository: SettingsRepository,
    private val engine: LocalEngineRouter,
) {

    /** 导入的朋友圈图片落在私有目录，导出/导入往返后不再依赖外部 content Uri。 */
    private val momentImageDir: File =
        File(context.filesDir, "moment_images").apply { mkdirs() }

    fun observeMoments(): Flow<List<MomentEntity>> = identityRepository.activeId.flatMapLatest { momentDao.observeMoments(it) }

    fun observeComments(): Flow<List<MomentCommentEntity>> = identityRepository.activeId.flatMapLatest { momentDao.observeComments(it) }

    fun observeLikes(): Flow<List<MomentLikeEntity>> = identityRepository.activeId.flatMapLatest { momentDao.observeLikes(it) }

    fun observeWhispers(identityId: Long, roleId: Long) = companionDao.observeWhispers(identityId, roleId)

    suspend fun generateWhisper(identityId: Long, roleId: Long) {
        check(identityRepository.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        val role = roleRepository.get(roleId) ?: error(com.luma.local.util.AppLanguage.tr("角色不存在。", "Role does not exist."))
        val identity = identityRepository.get(identityId)
        val text = generateOnce(
            roleId = roleId,
            instruction = "请用${role.name}的口吻，给${identity.name}写一句只有对方能看见的悄悄话。自然、简短，直接写正文，不要加标题或旁白。",
            maxTokens = 200,
            identityId = identityId,
            useRoleModel = true,
        )
        check(text.isNotBlank()) { com.luma.local.util.AppLanguage.tr("角色没有返回悄悄话，请重试。", "The role returned no whisper. Please try again.") }
        check(identityRepository.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        companionDao.insertWhisper(WhisperEntity(identityId = identityId, roleId = roleId, content = text))
    }

    suspend fun deleteWhisper(identityId: Long, roleId: Long, id: Long) {
        check(identityRepository.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        companionDao.deleteWhisper(id, identityId, roleId)
    }

    suspend fun addUserMoment(
        content: String,
        imageUris: List<String>,
        targetRoleId: Long = 0L,
        locationName: String = "",
        visibility: String = MomentEntity.VISIBILITY_EVERYONE,
        visibleRoleIds: List<Long> = emptyList(),
        mentionedRoleIds: List<Long> = emptyList(),
    ): Long {
        val text = content.trim()
        if (text.isEmpty() && imageUris.isEmpty()) return -1L
        val identityId = identityRepository.currentId()
        val now = System.currentTimeMillis()
        val id = momentDao.insertMoment(
            MomentEntity(
                authorType = MomentEntity.AUTHOR_USER,
                roleId = 0L,
                content = text,
                imageUris = imageUris.joinToString("\n"),
                identityId = identityId,
                targetRoleId = targetRoleId,
                createdAt = now,
                locationName = locationName.trim().take(60),
                visibility = visibility,
                visibleRoleIds = visibleRoleIds.distinct().joinToString(","),
                mentionedRoleIds = mentionedRoleIds.distinct().joinToString(","),
            ),
        )
        // 对齐 iOS 朋友圈角色自动点赞策略（开关 + 上限 1~6 + 去重 + 优先同世界观角色）。
        val snapshot = settingsRepository.settings.first()
        if (snapshot.autoRoleLikesEnabled && id > 0L && visibility != MomentEntity.VISIBILITY_ONLY_ME) {
            val allRoles = roleRepository.getAll().filter { role ->
                visibility != MomentEntity.VISIBILITY_SELECTED || role.id in visibleRoleIds
            }
            if (allRoles.isNotEmpty()) {
                val targetWorld = if (targetRoleId > 0L) companionDao.getWorldForRole(identityId, targetRoleId)?.id else null
                val worldMemberIds = if (targetWorld != null) {
                    companionDao.observeWorldMembers(identityId).first()
                        .filter { it.worldId == targetWorld }.map { it.roleId }.toSet()
                } else emptySet()
                val candidates = allRoles
                    .sortedByDescending { role ->
                        when {
                            role.id == targetRoleId -> 3
                            role.id in worldMemberIds -> 2
                            else -> 1
                        }
                    }
                    .take(snapshot.autoRoleLikesMax.coerceIn(1, 6))
                candidates.forEach { role ->
                    if (momentDao.findLike(id, MomentEntity.AUTHOR_AI, role.id) == null) {
                        momentDao.insertLike(
                            MomentLikeEntity(
                                momentId = id,
                                actorType = MomentEntity.AUTHOR_AI,
                                roleId = role.id,
                                createdAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }
        }
        return id
    }

    private suspend fun requireOwned(id: Long): MomentEntity {
        val moment = momentDao.getMoment(id) ?: error(com.luma.local.util.AppLanguage.tr("动态不存在", "Post does not exist"))
        check(moment.identityId == identityRepository.currentId()) {
            com.luma.local.util.AppLanguage.tr("请先切回该动态所属的身份", "Switch back to the identity that owns this post first")
        }
        return moment
    }
    suspend fun deleteMoment(id: Long) { requireOwned(id); momentDao.deleteMoment(id) }

    suspend fun toggleUserLike(momentId: Long, liked: Boolean) {
        requireOwned(momentId)
        val existing = momentDao.findLike(momentId, MomentEntity.AUTHOR_USER, 0L)
        if (liked && existing == null) {
            momentDao.insertLike(
                MomentLikeEntity(
                    momentId = momentId,
                    actorType = MomentEntity.AUTHOR_USER,
                    roleId = 0L,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        } else if (!liked && existing != null) {
            momentDao.deleteLike(momentId, MomentEntity.AUTHOR_USER, 0L)
        }
    }

    suspend fun addUserComment(momentId: Long, content: String): Long {
        requireOwned(momentId)
        val text = content.trim()
        if (text.isEmpty()) return -1L
        return momentDao.insertComment(
            MomentCommentEntity(
                momentId = momentId,
                authorType = MomentEntity.AUTHOR_USER,
                roleId = 0L,
                content = text,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun deleteComment(id: Long) { val c=momentDao.getComment(id) ?: return; requireOwned(c.momentId);momentDao.deleteComment(id) }

    /**
     * 找一个可以生成内容的角色（调用方传入），返回生成的动态 id；失败抛异常。
     *
     * [instructionOverride] 非空时替换默认的朋友圈指令（PRO 自定义提示词，
     * 占位符已由调用方替换完成）；评论生成不受影响。
     */
    suspend fun generateMoment(roleId: Long, requestedIdentityId: Long? = null, instructionOverride: String? = null): Long {
        val identityId = requestedIdentityId ?: identityRepository.currentId()
        val role = roleRepository.get(roleId)
            ?: throw IllegalStateException(com.luma.local.util.AppLanguage.tr("角色不存在", "Role does not exist"))
        val text = generateOnce(
            roleId = roleId,
            instruction = instructionOverride?.takeIf { it.isNotBlank() }
                ?: MomentPrompts.momentInstruction(role.name),
            maxTokens = 220,
            identityId = identityId,
        )
        if (text.isBlank()) return -1L
        return momentDao.insertMoment(
            MomentEntity(
                authorType = MomentEntity.AUTHOR_AI,
                roleId = roleId,
                content = text,
                identityId = identityId,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * 当前身份下、该动态允许参与评论的 AI 角色（按可见范围收敛，防跨身份/越范围泄漏）：
     * - only_me：AI 角色不可见，直接空列表；
     * - selected：仅动态指定的可见角色与该动态 @ 的目标角色可评论；
     * - everyone：全部角色可评论；
     * 任何情况下都排除动态作者本人（AI 不自评）。
     */
    suspend fun commentableRoles(momentId: Long): List<Role> {
        val moment = requireOwned(momentId)
        return MomentCommentPolicy.commentableRoles(
            roles = roleRepository.getAll(),
            authorRoleId = moment.roleId,
            visibility = moment.visibility,
            visibleRoleIdsCsv = moment.visibleRoleIds,
            targetRoleId = moment.targetRoleId,
        )
    }

    /**
     * 单个角色为某条动态生成一条评论；失败抛异常。
     * 调用前按 [commentableRoles] 校验可见范围，避免越权写入评论。
     */
    suspend fun generateComment(roleId: Long, momentId: Long): Long {
        val role = roleRepository.get(roleId)
            ?: throw IllegalStateException(com.luma.local.util.AppLanguage.tr("角色不存在", "Role does not exist"))
        val moment = requireOwned(momentId)
        if (roleId == moment.roleId) throw IllegalStateException(
            com.luma.local.util.AppLanguage.tr("角色不能评论自己的动态", "A role cannot comment on its own post"),
        )
        when (moment.visibility) {
            MomentEntity.VISIBILITY_ONLY_ME -> throw IllegalStateException(
                com.luma.local.util.AppLanguage.tr("这条动态仅自己可见，AI 角色不可评论", "This post is private; AI roles cannot comment"),
            )
            MomentEntity.VISIBILITY_SELECTED -> {
                val visibleIds = moment.visibleRoleIds.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
                if (roleId !in visibleIds && roleId != moment.targetRoleId) throw IllegalStateException(
                    com.luma.local.util.AppLanguage.tr("该角色不在本条动态的可见范围内", "This role is outside the post's visibility"),
                )
            }
        }
        val authorName = if (moment.authorType == MomentEntity.AUTHOR_AI) {
            roleRepository.get(moment.roleId)?.name ?: "某位朋友"
        } else {
            identityRepository.get(moment.identityId).name
        }
        val existing = momentDao.getComments(momentId).mapNotNull { comment ->
            val name = if (comment.authorType == MomentEntity.AUTHOR_AI) {
                roleRepository.get(comment.roleId)?.name ?: "某位朋友"
            } else {
                identityRepository.get(moment.identityId).name
            }
            name to comment.content
        }
        // 幂等保护：同一角色对同一条动态已评论过则跳过，避免重复点击写入重复评论。
        if (momentDao.getComments(momentId).any {
                it.authorType == MomentEntity.AUTHOR_AI && it.roleId == roleId
            }
        ) return 0L
        val text = generateOnce(
            roleId = roleId,
            instruction = MomentPrompts.commentInstruction(authorName, moment.content, existing),
            maxTokens = 96,
            identityId = moment.identityId,
        )
        if (text.isBlank()) return -1L
        return momentDao.insertComment(
            MomentCommentEntity(
                momentId = momentId,
                authorType = MomentEntity.AUTHOR_AI,
                roleId = roleId,
                content = text,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * 单轮内容生成，沿用聊天当前选择的推理模式：
     * 云端已启用且配置完整 → 走 OpenAI 兼容 API（独立单轮请求，无聊天历史）；
     * 否则 → 本地引擎（独立负 id 会话，与聊天互不污染）。
     */
    private suspend fun generateOnce(
        roleId: Long,
        instruction: String,
        maxTokens: Int,
        identityId: Long,
        useRoleModel: Boolean = false,
    ): String {
        val role = roleRepository.get(roleId)
        val global = settingsRepository.settings.first()
        val snapshot = if (useRoleModel) global.forRole(role) else global
        val cloud = snapshot.cloud
        val world = worlds.promptFor(identityId, roleId)
        val preset = promptPresetRepository.get(role?.promptPresetId ?: 0L)

        if(cloud.enabled && cloud.isTestService) throw IOException(
            com.luma.local.util.AppLanguage.tr(
                "模拟测试服务不能生成真实动态，请先配置模型。",
                "Test stub service cannot generate real posts. Please configure a model first.",
            ),
        )
        if(cloud.enabled && !cloud.isConfigured) throw IOException(
            com.luma.local.util.AppLanguage.tr(
                "云端请求失败：${cloud.configurationIssue}",
                "Cloud request failed: ${cloud.configurationIssue}",
            ),
        )
        if (cloud.enabled) {
            return clean(
                generateViaCloud(
                    cloud = cloud,
                    systemPrompt = PromptComposer.buildForCloud(snapshot.systemPrompt, role, preset, identityRepository.get(identityId)) + world,
                    instruction = instruction,
                    maxTokens = maxTokens,
                ),
            )
        }
        return clean(generateViaLocal(snapshot, roleId, instruction, maxTokens, identityId, world, useRoleModel))
    }

    /** 云端单轮请求：不带任何聊天历史，朋友圈与聊天上下文天然隔离。 */
    private suspend fun generateViaCloud(
        cloud: com.luma.local.domain.CloudSettings,
        systemPrompt: String,
        instruction: String,
        maxTokens: Int,
    ): String {
        val client = CloudChatClient()
        val builder = StringBuilder()
        client.stream(
            CloudChatClient.Request(
                baseUrl = cloud.effectiveBaseUrl,
                provider = cloud.provider,
                apiKey = cloud.apiKey,
                model = cloud.effectiveModel,
                systemPrompt = systemPrompt,
                history = emptyList(),
                userMessage = instruction,
                temperature = 0.9f,
                topP = 0.95f,
                maxTokens = maxTokens,
                thinking = if(cloud.supportsThinkingSwitch)false else null,
            ),
        ).collect { chunk -> builder.append(chunk) }
        if (builder.isBlank()) throw IOException(
            com.luma.local.util.AppLanguage.tr(
                "云端模型没有返回内容，请检查配置或稍后重试。",
                "Cloud model returned no content. Please check your configuration or try again.",
            ),
        )
        return builder.toString()
    }

    /** 本地单轮生成：角色系统提示 + 预设进入系统提示，确保语气符合角色。 */
    private suspend fun generateViaLocal(
        snapshot: com.luma.local.domain.LumaSettings,
        roleId: Long,
        instruction: String,
        maxTokens: Int,
        identityId: Long,
        world: String,
        useRoleModel: Boolean,
    ): String {
        return engine.withSession {
        check(!engine.checking.value) {
            com.luma.local.util.AppLanguage.tr("本地模型正在自检，请稍候", "Local model self-check in progress, please wait")
        }
        val current = engine.state.value as? ModelRuntimeState.Ready
        val ready = if (useRoleModel && current?.modelId != snapshot.selectedModelId) {
            val selected = modelRepository.getById(snapshot.selectedModelId)
                ?: error(com.luma.local.util.AppLanguage.tr("请先为当前角色选择可用模型。", "Please select an available model for this role first."))
            val options = modelSettingsRepository.get(selected.id, selected.displayName)
            when (val result = engine.prepare(selected, options.applyTo(snapshot))) {
                is ModelRuntimeState.Ready -> result
                is ModelRuntimeState.Error -> error(result.message)
                else -> error(com.luma.local.util.AppLanguage.tr("本地模型尚未加载完成。", "Local model has not finished loading yet."))
            }
        } else {
            current ?: error(
                com.luma.local.util.AppLanguage.tr(
                    "请先加载一个本地模型，或在设置中启用云端模型",
                    "Please load a local model first, or enable a cloud model in Settings",
                ),
            )
        }
        val model = modelRepository.getById(ready.modelId)
        val perModel = modelSettingsRepository.get(ready.modelId, model?.displayName.orEmpty())
        val effective = perModel.applyTo(snapshot)
        val role = roleRepository.get(roleId)
        val preset = promptPresetRepository.get(role?.promptPresetId ?: 0L)
        val systemPrompt = PromptComposer.build(perModel.systemPrompt, role, preset, identityRepository.get(identityId)) + world

        // Each post, comment and whisper starts with an empty native context.
        engine.invalidateConversation()
        engine.ensureConversation(
            seed = ConversationSeed(
                // 独立的负 id：与聊天会话完全分开，避免互相覆盖原生上下文。
                conversationId = -(2_000_000L + roleId + identityId * 10_000L),
                messages = emptyList(),
                systemPrompt = systemPrompt,
                sampler = SamplerSettings(
                    temperature = effective.temperature,
                    topP = effective.topP,
                    topK = effective.topK,
                ),
                enableThinking = false,
            ),
            maxContextTokens = ready.contextTokens.takeIf { it > 0 } ?: 4_096,
        )

        val builder = StringBuilder()
        engine.generate(instruction, maxTokens.coerceAtMost(effective.maxTokens.coerceAtLeast(64)))
            .collect { chunk -> builder.append(chunk) }
        builder.toString()
        }
    }

    /** 去掉模型常见的多余修饰：前后空白、包裹引号、自报家门的角色名前缀。 */
    private fun clean(raw: String): String {
        var text = answerText(raw).trim()
        text = text.removePrefix("```").removeSuffix("```").trim()
        if (text.length > 1 &&
            ((text.startsWith("\"") && text.endsWith("\"")) || (text.startsWith("「") && text.endsWith("」")))
        ) {
            text = text.substring(1, text.length - 1).trim()
        }
        return text.take(400)
    }

    // ---- 朋友圈数据导出 / 导入 / 清除 ----

    /**
     * 把全部朋友圈数据（动态文字、图片、点赞、评论）打包为一个 ZIP：
     * `data.json` + `images/<n>.jpg`。图片从 content Uri / 文件路径读取字节。
     */
    suspend fun exportTo(target: Uri) {
        val identityId = identityRepository.currentId()
        val moments = momentDao.getAllMoments(identityId)
        val comments = momentDao.getAllComments(identityId)
        val likes = momentDao.getAllLikes(identityId)

        val dataJson = JSONObject().apply {
            put("version", 2)
            put("identityName", identityRepository.get(identityId).name)
            put("exportedAt", System.currentTimeMillis())
            put("moments", JSONArray().apply {
                moments.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id)
                        put("authorType", m.authorType)
                        put("roleId", m.roleId)
                        put("targetRoleId", m.targetRoleId)
                        put("content", m.content)
                        put("createdAt", m.createdAt)
                        put("images", JSONArray().apply {
                            m.imageUris.split("\n").filter { it.isNotBlank() }.forEach { put(it) }
                        })
                    })
                }
            })
            put("comments", JSONArray().apply {
                comments.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("momentId", c.momentId)
                        put("authorType", c.authorType)
                        put("roleId", c.roleId)
                        put("content", c.content)
                        put("createdAt", c.createdAt)
                    })
                }
            })
            put("likes", JSONArray().apply {
                likes.forEach { l ->
                    put(JSONObject().apply {
                        put("id", l.id)
                        put("momentId", l.momentId)
                        put("actorType", l.actorType)
                        put("roleId", l.roleId)
                        put("createdAt", l.createdAt)
                    })
                }
            })
        }

        val out = context.contentResolver.openOutputStream(target, "wt")
            ?: throw IOException("无法写入导出文件")
        out.use { zipOut ->
            ZipOutputStream(zipOut).use { zip ->
                zip.putNextEntry(ZipEntry("data.json"))
                zip.write(dataJson.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                var imageIndex = 0
                val imageNameByUri = mutableMapOf<String, String>()
                moments.forEach { m ->
                    m.imageUris.split("\n").filter { it.isNotBlank() }.forEach { uri ->
                        if (imageNameByUri.containsKey(uri)) return@forEach
                        val name = "images/img_${imageIndex++}.jpg"
                        val bytes = readImageBytes(uri)
                        if (bytes != null) {
                            zip.putNextEntry(ZipEntry(name))
                            zip.write(bytes)
                            zip.closeEntry()
                            imageNameByUri[uri] = name
                        }
                    }
                }
                // 记录 uri → zip 内文件名的映射，导入端据此还原。
                zip.putNextEntry(ZipEntry("image_map.json"))
                zip.write(
                    JSONObject(imageNameByUri).toString().toByteArray(Charsets.UTF_8),
                )
                zip.closeEntry()
            }
        }
    }

    private fun readImageBytes(uri: String): ByteArray? = runCatching {
        context.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() }
    }.getOrNull()

    /**
     * 从导出的 ZIP 恢复朋友圈数据：先清空现有内容，再按原 id 写入
     * 动态 / 评论 / 点赞；图片复制进应用私有目录并改写为 file:// Uri。
     */
    suspend fun importFrom(source: Uri): Int {
        val identityId = identityRepository.currentId()
        val importToken = java.util.UUID.randomUUID().toString()
        val oldFiles = momentDao.getAllMoments(identityId)
            .flatMap { it.imageUris.split("\n") }
            .filter { it.startsWith("file://") }
            .mapNotNull { uri -> Uri.parse(uri).path?.let { File(it) } }
        var archive: MomentArchive? = null
        try {
            val raw = context.contentResolver.openInputStream(source)
                ?: throw IOException("无法读取所选文件")
            archive = raw.use { stream ->
                MomentArchiveReader.read(stream, momentImageDir, importToken)
            }
            if (archive.moments.isEmpty() && archive.comments.isEmpty() && archive.likes.isEmpty()) {
                throw IOException("文件里没有朋友圈数据（需要本 App 导出的 ZIP）")
            }

            // 写库：清空 → 按原 id 插入（顺序：动态 → 评论 → 点赞，满足外键）。
            // 图片改写为私有目录 file:// Uri（content Uri 的持久授权在重装后不可靠）。
            val restored = archive.moments.map { moment ->
                val newUris = moment.imageUris.split("\n").filter { it.isNotBlank() }
                    .mapNotNull { uri -> archive.imagesByUri[uri] }
                    .map { Uri.fromFile(it).toString() }
                moment.copy(imageUris = newUris.joinToString("\n"))
            }
            momentDao.replaceIdentity(identityId, restored, archive.comments, archive.likes)

            // 成功后才清理：旧数据已整体替换，未被新数据引用的导入图片不再保留。
            val created = archive.imageFiles.values
            val referencedPaths = restored.flatMap { it.imageUris.split("\n") }
                .mapNotNull { uri -> Uri.parse(uri).path }
                .toSet()
            val keep = created.filter { runCatching { it.canonicalPath }.getOrNull() in referencedPaths }
            created.filter { file ->
                runCatching { file.canonicalPath }.getOrNull() !in referencedPaths
            }.forEach { runCatching { it.delete() } }
            MomentImportFiles.staleFiles(oldFiles, keep, momentImageDir)
                .forEach { runCatching { it.delete() } }
        } catch (error: Throwable) {
            // 解包成功但写库失败时，Room 事务回滚保留旧数据；本轮新建图片必须清掉。
            archive?.imageFiles?.values?.forEach { runCatching { it.delete() } }
            throw error
        }
        return archive?.moments?.size ?: 0
    }

    /** 清空全部朋友圈数据（动态、评论、点赞），并删除已导入到私有目录的图片副本。 */
    suspend fun clearAll() {
        val identityId = identityRepository.currentId()
        val importedUris = momentDao.getAllMoments(identityId)
            .flatMap { it.imageUris.split("\n") }
            .filter { it.startsWith("file://") }
            .mapNotNull { uri -> Uri.parse(uri).path?.let { File(it) } }
        momentDao.deleteAllMoments(identityId)
        importedUris.forEach { file ->
            if (file.absolutePath.startsWith(momentImageDir.absolutePath)) {
                runCatching { file.delete() }
            }
        }
    }
}
