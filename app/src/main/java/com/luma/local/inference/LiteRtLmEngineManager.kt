package com.luma.local.inference

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.luma.local.data.db.ModelEntity
import com.luma.local.domain.BackendPreference
import com.luma.local.domain.LumaSettings
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tracks the currently loadable attempt so an obsolete watchdog cannot update later state. */
internal class LoadAttemptGate {
    private var nextAttemptId = 0L
    private var activeAttemptId = 0L

    @Synchronized
    fun begin(): Long {
        nextAttemptId += 1L
        activeAttemptId = nextAttemptId
        return activeAttemptId
    }

    @Synchronized
    fun finish(attemptId: Long, finish: () -> Unit = {}) {
        if (activeAttemptId != attemptId) return
        activeAttemptId = 0L
        finish()
    }

    @Synchronized
    fun invalidate() {
        activeAttemptId = 0L
    }

    /** Run the state transition atomically with the active-attempt check. */
    @Synchronized
    fun expireIfCurrent(attemptId: Long, expire: () -> Boolean): Boolean {
        if (activeAttemptId != attemptId) return false
        val expired = expire()
        activeAttemptId = 0L
        return expired
    }
}

/**
 * 全局唯一的 LiteRT-LM 引擎持有者。
 *
 * - 引擎只创建一次，多轮对话共享同一个 native 引擎，避免每条消息重新加载模型。
 * - 所有 engine / conversation 的创建与销毁都固定在单个后台线程上执行。
 * - 生成调用本身是异步流式接口，不会阻塞 UI。
 */
class LiteRtLmEngineManager(private val context: Context) : LocalEngine {

    private val engineExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            // 降低引擎线程优先级，避免模型加载占满 CPU 时饿死 UI 线程（ANR 防护）。
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            runnable.run()
        }, "luma-engine").apply { priority = Thread.NORM_PRIORITY }
    }
    private val engineDispatcher = engineExecutor.asCoroutineDispatcher()
    private val mutex = Mutex()

    /** 用于加载看门狗的独立作用域，不占用引擎线程。 */
    private val watchdogScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val loadAttemptGate = LoadAttemptGate()
    private var watchdogJob: Job? = null
    private var watchdogAttemptId: Long? = null

    /** 生成/加载阶段 GPU 失败的模型黑名单：后续加载直接跳过 GPU 尝试。持久化到本地，重启后仍生效。 */
    private val gpuDisabledModels: MutableSet<Long>
    private val enginePrefs = context.getSharedPreferences("luma_engine", Context.MODE_PRIVATE)

    init {
        gpuDisabledModels = Collections.synchronizedSet(
            enginePrefs.getStringSet(PREF_GPU_DISABLED, emptySet())
                ?.mapNotNull { it.toLongOrNull() }
                ?.toMutableSet()
                ?: mutableSetOf(),
        )
    }

    @Volatile
    private var engine: Engine? = null

    @Volatile
    private var conversation: Conversation? = null

    private var conversationKey: ConversationKey? = null
    private var conversationDirty = false
    private var loadedConfig: LoadedConfig? = null

    private val _state = MutableStateFlow<ModelRuntimeState>(ModelRuntimeState.NoModel)
    override val state: StateFlow<ModelRuntimeState> = _state.asStateFlow()

    init {
        runCatching { Engine.setNativeMinLogSeverity(LogSeverity.WARNING) }
    }

    /**
     * 加载模型。若当前模型与参数一致则直接复用；否则释放旧引擎后重新加载。
     * GPU 初始化失败会按策略回退到 CPU。
     */
    override suspend fun prepare(model: ModelEntity, settings: LumaSettings): ModelRuntimeState = withContext(engineDispatcher) {
        val modelFile = File(context.filesDir, model.relativePath)
        if (!modelFile.isFile) {
            return@withContext mutex.withLock {
                releaseInternal()
                val state = ModelRuntimeState.Error(model.displayName, com.luma.local.util.AppLanguage.tr("模型文件已丢失，请重新导入。", "Model file is missing. Please re-import."))
                _state.value = state
                state
            }
        }

        val requestedContext = if (model.isDynamicContext) {
            settings.contextTokens.coerceAtMost(
                if (model.maxContextTokens > 0) model.maxContextTokens else settings.contextTokens,
            )
        } else {
            0
        }
        val config = LoadedConfig(model.id, settings.backend, requestedContext)
        val existing = _state.value
        if (existing is ModelRuntimeState.Ready && loadedConfig == config && engine != null) {
            return@withContext existing
        }

        mutex.withLock {
            // 双重检查：并发调用时可能已经被另一协程加载完成。
            val ready = _state.value
            if (ready is ModelRuntimeState.Ready && loadedConfig == config && engine != null) {
                return@withContext ready
            }

            releaseInternal()
            val started = SystemClock.elapsedRealtime()
            val attempts = buildAttempts(settings.backend, model.supportsGpu, model.id)
            var lastError: Throwable? = null
            var attemptedGpu = false

            for ((index, backendKind) in attempts.withIndex()) {
                if (backendKind == BackendKind.GPU) attemptedGpu = true
                val attemptId = loadAttemptGate.begin()
                _state.value = ModelRuntimeState.Loading(
                    modelName = model.displayName,
                    backend = backendKind,
                    detail = when {
                        index == 0 && backendKind == BackendKind.GPU -> com.luma.local.util.AppLanguage.tr("正在启用 GPU 加速…", "Enabling GPU acceleration…")
                        index > 0 -> com.luma.local.util.AppLanguage.tr("GPU 不可用，正在回退到 CPU…", "GPU unavailable; falling back to CPU…")
                        else -> com.luma.local.util.AppLanguage.tr("正在加载模型…", "Loading model…")
                    },
                    attemptId = attemptId,
                )
                startLoadWatchdog(model, backendKind, attemptId)
                var candidateEngine: Engine? = null
                try {
                    val backend = when (backendKind) {
                        BackendKind.GPU -> Backend.GPU()
                        BackendKind.CPU -> Backend.CPU(threadCount = defaultCpuThreads())
                    }
                    val engineConfig = EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = backend,
                        maxNumTokens = requestedContext.takeIf { it > 0 },
                        cacheDir = File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath,
                    )
                    val newEngine = Engine(engineConfig)
                    candidateEngine = newEngine
                    newEngine.initialize()
                    engine = newEngine
                    candidateEngine = null
                    loadedConfig = config
                    conversationDirty = true
                    val state = ModelRuntimeState.Ready(
                        modelId = model.id,
                        modelName = model.displayName,
                        backend = backendKind,
                        maxContextTokens = model.maxContextTokens,
                        isDynamicContext = model.isDynamicContext,
                        fallbackFromGpu = attemptedGpu && backendKind == BackendKind.CPU,
                        loadMillis = SystemClock.elapsedRealtime() - started,
                        contextTokens = if (requestedContext > 0) requestedContext else model.maxContextTokens,
                    )
                    cancelLoadWatchdog(attemptId)
                    _state.value = state
                    return@withContext state
                } catch (t: Throwable) {
                    lastError = t
                    Log.w(TAG, "模型加载失败（$backendKind）", t)
                    runCatching { candidateEngine?.close() }
                    runCatching { engine?.close() }
                    engine = null
                    conversationDirty = true
                    if (t is CancellationException) {
                        loadAttemptGate.finish(attemptId) {
                            if ((_state.value as? ModelRuntimeState.Loading)?.attemptId == attemptId) {
                                _state.value = ModelRuntimeState.NoModel
                            }
                        }
                        cancelLoadWatchdog(attemptId)
                        throw t
                    }
                    cancelLoadWatchdog(attemptId)
                }
            }

            cancelLoadWatchdog()
            val reason = describeLoadError(lastError, model)
            val state = ModelRuntimeState.Error(model.displayName, reason)
            _state.value = state
            state
        }
    }

    /**
     * 确保存在与当前会话匹配的原生 Conversation。历史消息会被预填充，从而保持多轮上下文。
     */
    override suspend fun ensureConversation(seed: ConversationSeed, maxContextTokens: Int): Unit =
        withContext(engineDispatcher) {
            mutex.withLock {
                val eng = engine ?: error("模型尚未加载")
                val key = ConversationKey(
                    conversationId = seed.conversationId,
                    temperature = seed.sampler.temperature,
                    topP = seed.sampler.topP,
                    topK = seed.sampler.topK,
                    systemPrompt = seed.systemPrompt,
                    enableThinking = seed.enableThinking,
                )
                if (conversation != null && !conversationDirty && conversationKey == key) {
                    return@withLock
                }
                runCatching { conversation?.close() }
                conversation = null
                conversationKey = null

                val initialMessages = trimSeedMessages(seed.messages, maxContextTokens)
                    .map { message ->
                        if (message.fromUser) {
                            Message.user(message.text)
                        } else {
                            Message.model(message.text)
                        }
                    }
                val config = ConversationConfig(
                    systemInstruction = Contents.of(seed.systemPrompt),
                    initialMessages = initialMessages,
                    samplerConfig = SamplerConfig(
                        topK = seed.sampler.topK,
                        topP = seed.sampler.topP.toDouble(),
                        temperature = seed.sampler.temperature.toDouble(),
                        seed = 0,
                    ),
                    thinkingConfig = ThinkingConfig(enableThinking = seed.enableThinking),
                )
                conversation = eng.createConversation(config)
                conversationKey = key
                conversationDirty = false
            }
        }

    /** 生成一条回复，返回逐段文本的冷流。调用前必须先 ensureConversation。 */
    override suspend fun generate(prompt: String, maxOutputTokens: Int): Flow<String> =
        withContext(engineDispatcher) {
            val conv = conversation ?: error("会话尚未准备好")
            conv.sendMessageAsync(
                text = prompt,
                maxOutputToken = maxOutputTokens,
            ).map { it.contents.toString() }
        }

    /** 请求停止当前生成。native 侧会在回调中返回取消错误。 */
    override suspend fun stopGeneration() {
        withContext(engineDispatcher) {
            runCatching { conversation?.cancelProcess() }
            // 取消后 KV 缓存可能处于未回滚状态，下次发送前强制重建会话。
            conversationDirty = true
        }
    }

    /** 主动标记会话需要重建（例如重新生成、切换会话、修改采样参数）。 */
    override suspend fun invalidateConversation() {
        withContext(engineDispatcher) {
            conversationDirty = true
        }
    }

    /** 释放模型占用的内存。 */
    override suspend fun unload() {
        withContext(engineDispatcher) {
            mutex.withLock {
                releaseInternal()
                _state.value = ModelRuntimeState.NoModel
            }
        }
    }

    suspend fun refreshLoadedModelName() {
        // 保留扩展点：模型重命名等场景。
    }

    private fun releaseInternal() {
        cancelLoadWatchdog()
        runCatching { conversation?.close() }
        conversation = null
        conversationKey = null
        conversationDirty = false
        runCatching { engine?.close() }
        engine = null
        loadedConfig = null
    }

    private fun buildAttempts(preference: BackendPreference, supportsGpu: Boolean, modelId: Long): List<BackendKind> {
        // 生成阶段已证实 GPU 不可用的模型，跳过 GPU 尝试，避免每次都白白失败一次。
        val gpuAllowed = supportsGpu && modelId !in gpuDisabledModels
        return when (preference) {
            BackendPreference.CPU -> listOf(BackendKind.CPU)
            BackendPreference.GPU -> if (gpuAllowed) {
                listOf(BackendKind.GPU, BackendKind.CPU)
            } else {
                listOf(BackendKind.CPU)
            }
            BackendPreference.AUTO -> if (gpuAllowed) {
                listOf(BackendKind.GPU, BackendKind.CPU)
            } else {
                listOf(BackendKind.CPU)
            }
        }
    }

    override fun noteGpuFailure(modelId: Long) {
        val added = synchronized(gpuDisabledModels) { gpuDisabledModels.add(modelId) }
        if (added) {
            Log.w(TAG, "模型 $modelId GPU 失败已登记，后续加载将跳过 GPU")
            persistGpuDisabled()
        }
    }

    private fun persistGpuDisabled() {
        val ids = synchronized(gpuDisabledModels) { gpuDisabledModels.map(Long::toString).toSet() }
        enginePrefs.edit().putStringSet(PREF_GPU_DISABLED, ids).apply()
    }

    /** Each native backend attempt gets its own 300-second timeout and identity. */
    private fun startLoadWatchdog(model: ModelEntity, backend: BackendKind, attemptId: Long) {
        watchdogJob?.cancel()
        watchdogAttemptId = attemptId
        watchdogJob = watchdogScope.launch {
            val began = SystemClock.elapsedRealtime()
            while (true) {
                delay(LOAD_WATCHDOG_POLL_MS)
                val current = _state.value as? ModelRuntimeState.Loading ?: return@launch
                if (current.attemptId != attemptId) return@launch
                if (SystemClock.elapsedRealtime() - began < LOAD_WATCHDOG_TIMEOUT_MS) continue
                val expired = loadAttemptGate.expireIfCurrent(attemptId) {
                    val latest = _state.value as? ModelRuntimeState.Loading
                    if (latest?.attemptId != attemptId) return@expireIfCurrent false
                    Log.e(TAG, "模型加载看门狗触发：${model.displayName} 加载超过 ${LOAD_WATCHDOG_TIMEOUT_MS / 1000}s")
                    // 挂死发生在 GPU 尝试上时登记失败：重启后 AUTO/GPU 直接跳过 GPU。
                    if (backend == BackendKind.GPU) noteGpuFailure(model.id)
                    _state.value = ModelRuntimeState.Error(
                        model.displayName,
                        com.luma.local.util.AppLanguage.tr(
                            "模型加载超时（超过 ${LOAD_WATCHDOG_TIMEOUT_MS / 60000} 分钟）。设备可能无法运行该模型：请重启应用，或在模型设置中调小上下文长度、改用 CPU 后端或更小的模型。",
                            "Model loading timed out (>${LOAD_WATCHDOG_TIMEOUT_MS / 60000} min). Restart the app or lower context length / switch to CPU / use a smaller model.",
                        ),
                    )
                    true
                }
                if (expired) return@launch
            }
        }
    }

    private fun cancelLoadWatchdog(attemptId: Long? = null) {
        if (attemptId != null && watchdogAttemptId != attemptId) {
            loadAttemptGate.finish(attemptId)
            return
        }
        watchdogJob?.cancel()
        watchdogJob = null
        watchdogAttemptId = null
        if (attemptId == null) loadAttemptGate.invalidate() else loadAttemptGate.finish(attemptId)
    }

    private fun defaultCpuThreads(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return cores.coerceIn(2, 6)
    }

    private fun trimSeedMessages(messages: List<SeedMessage>, maxContextTokens: Int): List<SeedMessage> {
        if (messages.isEmpty()) return messages
        val budget = (maxContextTokens.coerceAtLeast(1024) * 1.6).toInt()
        var used = 0
        val kept = ArrayDeque<SeedMessage>()
        for (message in messages.asReversed()) {
            val estimated = message.text.length + 8
            if (kept.isNotEmpty() && used + estimated > budget) break
            kept.addFirst(message)
            used += estimated
        }
        // 保证第一条是用户消息，避免模型历史以 assistant 开头。
        while (kept.isNotEmpty() && !kept.first().fromUser) {
            kept.removeFirst()
        }
        return kept.toList()
    }

    private fun describeLoadError(error: Throwable?, model: ModelEntity): String {
        val raw = error?.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            lower.contains("memory") || lower.contains("alloc") ->
                com.luma.local.util.AppLanguage.tr(
                    "内存不足，模型加载失败。请关闭其他应用或换用 E2B 等更小的模型。",
                    "Out of memory while loading model. Close other apps or use a smaller model.",
                )
            lower.contains("unsupported") || lower.contains("invalid") || lower.contains("magic") ->
                com.luma.local.util.AppLanguage.tr(
                    "模型格式无法加载，请确认是官方 .litertlm 格式的 Gemma 4 模型。",
                    "Unsupported model format. Ensure this is an official .litertlm model.",
                )
            raw.isNotBlank() -> com.luma.local.util.AppLanguage.tr("模型加载失败：${raw.take(240)}", "Model load failed: ${raw.take(240)}")
            else -> com.luma.local.util.AppLanguage.tr("模型加载失败，请检查文件是否完整（${model.fileName}）。", "Model load failed. Check file integrity (${model.fileName}).")
        }
    }

    private data class LoadedConfig(
        val modelId: Long,
        val backend: BackendPreference,
        val contextTokens: Int,
    )

    private data class ConversationKey(
        val conversationId: Long,
        val temperature: Float,
        val topP: Float,
        val topK: Int,
        val systemPrompt: String,
        val enableThinking: Boolean,
    )

    private companion object {
        const val TAG = "LiteRtLmEngine"
        const val LOAD_WATCHDOG_TIMEOUT_MS = 5 * 60_000L
        const val LOAD_WATCHDOG_POLL_MS = 10_000L
        const val PREF_GPU_DISABLED = "gpu_disabled_models_v1"
    }
}
