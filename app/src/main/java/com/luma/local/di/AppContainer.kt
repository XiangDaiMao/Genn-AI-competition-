package com.luma.local.di

import android.content.Context
import com.luma.local.data.db.AppDatabase
import com.luma.local.data.download.ModelDownloadManager
import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.data.repo.ChatRepository
import com.luma.local.data.repo.FullBackupRepository
import com.luma.local.data.repo.GroupChatRepository
import com.luma.local.data.repo.IncomingCallRepository
import com.luma.local.data.repo.ModelRepository
import com.luma.local.data.repo.ModelSettingsRepository
import com.luma.local.data.repo.MomentRepository
import com.luma.local.data.repo.PromptPresetRepository
import com.luma.local.data.repo.RoleRepository
import com.luma.local.data.repo.VirtualPhoneRepository
import com.luma.local.data.repo.VoiceConfigRepository
import com.luma.local.data.repo.MemoryRepository
import com.luma.local.data.repo.WorldRepository
import com.luma.local.inference.LocalEngineRouter
import com.luma.local.voice.VoiceModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 轻量手写依赖容器，避免引入额外的 DI 框架拖慢启动。
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val database = AppDatabase.get(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 供附件拷贝等需要 ContentResolver 的功能使用。 */
    val context: Context get() = appContext

    /** 聊天图片附件的私有存储目录（应用卸载时一并清除）。 */
    val attachmentDir: java.io.File =
        java.io.File(appContext.filesDir, "attachments").apply { mkdirs() }

    val settingsRepository = SettingsRepository(appContext)
    val modelRepository = ModelRepository(appContext, database.modelDao())
    val modelSettingsRepository = ModelSettingsRepository(database.modelSettingsDao())
    val identityRepository = com.luma.local.data.repo.IdentityRepository(appContext, database.identityDao(), settingsRepository)
    val worldRepository = WorldRepository(database, identityRepository)
    val memoryRepository = MemoryRepository(database, identityRepository)
    val modelCheckDao = database.modelCheckDao()
    val chatRepository = ChatRepository(database.chatDao(), identityRepository)
    val roleRepository = RoleRepository(database.roleDao())
    val promptPresetRepository = PromptPresetRepository(database.promptPresetDao())
    val voiceModels = VoiceModelStore(appContext)
    val voiceConfigRepository = VoiceConfigRepository(database.voiceConfigDao())

    /** 模型下载器：内置已验证目录 + 断点续传 + SHA-256 校验。 */
    val downloadManager = ModelDownloadManager(appContext, modelRepository, settingsRepository)

    /** 角色虚拟手机「TA 的手机」：按身份 × 角色持久化到 filesDir。 */
    val virtualPhoneRepository = VirtualPhoneRepository(appContext.filesDir)

    /** AI 主动来电与定时来电计划仓库（对齐 iOS IncomingCallModels）。 */
    val incomingCallRepository = IncomingCallRepository(
        dao = database.incomingCallDao(),
        settingsRepository = settingsRepository,
        roleRepository = roleRepository,
    )

    /** 定时消息（对齐 iOS ScheduledRoleMessage）。 */
    val scheduledMessageRepository = com.luma.local.data.repo.ScheduledMessageRepository(
        dao = database.scheduledMessageDao(),
        identities = identityRepository,
    )

    /** 非聊天场景的单轮文本生成（虚拟手机 / 日记 / 心率 / 小智能体 / 心愿）。 */
    val oneShotTextGenerator: com.luma.local.data.repo.OneShotTextGenerator by lazy {
        com.luma.local.data.repo.OneShotTextGenerator(
            identityRepository = identityRepository,
            roleRepository = roleRepository,
            promptPresetRepository = promptPresetRepository,
            settingsRepository = settingsRepository,
            engine = engineManager,
        )
    }

    /** 全量数据 ZIP 备份（严格排除 API Key）。 */
    val fullBackupRepository = FullBackupRepository(appContext, database.backupDao(), virtualPhoneRepository)

    /** 按模型格式自动路由到 LiteRT-LM（.litertlm）或 llama.cpp（.gguf）。 */
    val engineManager = LocalEngineRouter(appContext)

    /** 竞赛版：实验指标存储（JSONL，应用私有目录）。 */
    val experimentStore = com.luma.local.experiment.ExperimentStore(appContext.filesDir)

    /** 竞赛版：本地模型加载保护（内存预检 + 加载标记）。 */
    val loadGuard = com.luma.local.inference.LocalLoadGuard(
        appContext.filesDir,
        appContext.getSystemService(android.app.ActivityManager::class.java),
    )

    /** 应用是否在前台；MainActivity 的 onStart / onStop 维护，用于本地模型闲置卸载。 */
    val inForeground = kotlinx.coroutines.flow.MutableStateFlow(true)

    /** 多角色 AI 群聊：会话/消息持久化与逐发言人生成编排。 */
    val groupChatRepository = GroupChatRepository(
        dao = database.groupChatDao(),
        identityRepository = identityRepository,
        roleRepository = roleRepository,
        promptPresetRepository = promptPresetRepository,
        worldRepository = worldRepository,
        settingsRepository = settingsRepository,
        modelRepository = modelRepository,
        modelSettingsRepository = modelSettingsRepository,
        engine = engineManager,
    )

    /** 本地朋友圈：动态、点赞、评论都写入 Room，角色内容按当前模式（云端/本地）生成。 */
    val momentRepository = MomentRepository(
        context = appContext,
        identityRepository = identityRepository,
        momentDao = database.momentDao(),
        companionDao = database.companionDao(),
        worlds = worldRepository,
        roleRepository = roleRepository,
        promptPresetRepository = promptPresetRepository,
        modelRepository = modelRepository,
        modelSettingsRepository = modelSettingsRepository,
        settingsRepository = settingsRepository,
        engine = engineManager,
    )

    init {
        // 首次启动补齐内置提示词预设，不覆盖用户自定义内容。
        scope.launch { identityRepository.ensureDefault(); runCatching { promptPresetRepository.ensureDefaults() } }
    }
}
