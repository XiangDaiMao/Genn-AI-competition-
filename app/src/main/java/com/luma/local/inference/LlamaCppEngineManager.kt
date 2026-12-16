package com.luma.local.inference

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.luma.local.data.db.ModelEntity
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.SamplerSettings
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** native 侧逐 token 回调，返回 false 表示请求停止生成。 */
interface LlamaTokenSink {
    fun onToken(text: String): Boolean
}

/** llama.cpp 的 JNI 绑定（本地 .gguf 推理）。 */
internal object LumaLlama {

    private var loaded = false
    private var loadError: String? = null

    @Synchronized
    fun ensureLoaded(): Boolean {
        if (loaded) return true
        loadError = try {
            System.loadLibrary("luma_llama")
            loaded = true
            null
        } catch (t: Throwable) {
            Log.e("LumaLlama", "原生库加载失败", t)
            t.message ?: "原生库加载失败"
        }
        return loaded
    }

    fun unavailableReason(): String =
        "当前设备不支持 GGUF 引擎（缺少对应 ABI 的原生库）：${loadError ?: "未知错误"}"

    external fun loadModel(path: String, nCtx: Int, nThreads: Int): Long

    external fun freeModel(handle: Long)

    external fun createSession(modelHandle: Long, systemPrompt: String): Long

    external fun freeSession(session: Long)

    external fun addMessage(session: Long, fromUser: Boolean, text: String)

    external fun generate(
        session: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        sink: LlamaTokenSink,
    ): Boolean

    external fun stop(session: Long)

    external fun lastError(): String

    external fun modelInfo(handle: Long): String
}

/**
 * 基于 llama.cpp 的 GGUF 推理引擎。
 *
 * 与 LiteRT-LM 不同，llama.cpp 没有内置的会话对象，因此这里在每轮生成时
 * 用模型自带的 chat template 把历史消息重新拼成完整 prompt，再清空 KV 缓存从头预填充。
 * 对话很短时开销可以接受，换来的是跨轮次稳定的多轮上下文。
 */
class LlamaCppEngineManager(private val context: Context) : LocalEngine {

    private val engineExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "luma-llama").apply { priority = Thread.NORM_PRIORITY }
    }
    private val engineDispatcher = engineExecutor.asCoroutineDispatcher()
    private val mutex = Mutex()

    @Volatile
    private var modelHandle: Long = 0L

    @Volatile
    private var sessionHandle: Long = 0L

    private var loadedConfig: LoadedConfig? = null
    private var sessionKey: SessionKey? = null
    private var sampler = SamplerSettings(temperature = 0.8f, topP = 0.95f, topK = 40)

    private val _state = MutableStateFlow<ModelRuntimeState>(ModelRuntimeState.NoModel)
    override val state: StateFlow<ModelRuntimeState> = _state.asStateFlow()

    private data class LoadedConfig(
        val modelId: Long,
        val contextTokens: Int,
        val threads: Int,
    )

    private data class SessionKey(
        val conversationId: Long,
        val historySize: Int,
        val systemPrompt: String,
    )

    override suspend fun prepare(model: ModelEntity, settings: LumaSettings): ModelRuntimeState =
        withContext(engineDispatcher) {
            if (!LumaLlama.ensureLoaded()) {
                val state = ModelRuntimeState.Error(model.displayName, LumaLlama.unavailableReason())
                _state.value = state
                return@withContext state
            }
            val modelFile = File(context.filesDir, model.relativePath)
            if (!modelFile.isFile) {
                val state = ModelRuntimeState.Error(model.displayName, com.luma.local.util.AppLanguage.tr("模型文件已丢失，请重新导入。", "Model file is missing. Please re-import."))
                _state.value = state
                return@withContext state
            }

            val contextTokens = resolveContextTokens(model, settings)
            val threads = defaultThreads()
            val config = LoadedConfig(model.id, contextTokens, threads)
            val existing = _state.value
            if (existing is ModelRuntimeState.Ready && loadedConfig == config && modelHandle != 0L) {
                return@withContext existing
            }

            mutex.withLock {
                val ready = _state.value
                if (ready is ModelRuntimeState.Ready && loadedConfig == config && modelHandle != 0L) {
                    return@withContext ready
                }
                releaseInternal()
                _state.value = ModelRuntimeState.Loading(
                    modelName = model.displayName,
                    backend = BackendKind.CPU,
                    detail = com.luma.local.util.AppLanguage.tr("正在用 llama.cpp 加载模型…", "Loading model with llama.cpp…"),
                )
                val started = SystemClock.elapsedRealtime()
                try {
                    val handle = LumaLlama.loadModel(modelFile.absolutePath, contextTokens, threads)
                    if (handle == 0L) {
                        val reason = LumaLlama.lastError().ifBlank { com.luma.local.util.AppLanguage.tr("llama.cpp 无法加载该模型", "llama.cpp failed to load this model") }
                        val state = ModelRuntimeState.Error(model.displayName, reason)
                        _state.value = state
                        return@withContext state
                    }
                    modelHandle = handle
                    loadedConfig = config
                    sessionKey = null
                    val state = ModelRuntimeState.Ready(
                        modelId = model.id,
                        modelName = model.displayName,
                        backend = BackendKind.CPU,
                        maxContextTokens = model.maxContextTokens,
                        isDynamicContext = true,
                        fallbackFromGpu = false,
                        loadMillis = SystemClock.elapsedRealtime() - started,
                        contextTokens = contextTokens,
                        engineName = "llama.cpp",
                    )
                    _state.value = state
                    state
                } catch (t: Throwable) {
                    Log.w(TAG, "GGUF 模型加载失败", t)
                    val state = ModelRuntimeState.Error(
                        model.displayName,
                        t.message?.take(200) ?: com.luma.local.util.AppLanguage.tr("GGUF 模型加载失败", "Failed to load GGUF model"),
                    )
                    _state.value = state
                    state
                }
            }
        }

    override suspend fun ensureConversation(seed: ConversationSeed, maxContextTokens: Int): Unit =
        withContext(engineDispatcher) {
            mutex.withLock {
                val handle = modelHandle
                    ?: error("模型尚未加载")
                if (handle == 0L) error("模型尚未加载")
                val key = SessionKey(
                    conversationId = seed.conversationId,
                    historySize = seed.messages.size,
                    systemPrompt = seed.systemPrompt,
                )
                sampler = seed.sampler
                if (sessionHandle != 0L && sessionKey == key) {
                    return@withLock
                }
                if (sessionHandle != 0L) {
                    LumaLlama.freeSession(sessionHandle)
                    sessionHandle = 0L
                }
                val session = LumaLlama.createSession(handle, seed.systemPrompt)
                if (session == 0L) {
                    error(LumaLlama.lastError().ifBlank { "无法创建 llama.cpp 会话" })
                }
                seed.messages.forEach { message ->
                    LumaLlama.addMessage(session, message.fromUser, message.text)
                }
                sessionHandle = session
                sessionKey = key
            }
        }

    override suspend fun generate(prompt: String, maxOutputTokens: Int): Flow<String> =
        channelFlow {
            val session = sessionHandle
            if (session == 0L) error("会话尚未准备好")
            val temperature = sampler.temperature
            val topP = sampler.topP
            val topK = sampler.topK

            val sink = object : LlamaTokenSink {
                override fun onToken(text: String): Boolean {
                    if (text.isNotEmpty()) trySend(text)
                    return !isClosedForSend
                }
            }

            // 收集方取消时，尽快打断 native 生成循环。
            val completionHandler = currentCoroutineContext()[Job]?.invokeOnCompletion {
                LumaLlama.stop(session)
            }
            try {
                launch(engineDispatcher) {
                    try {
                        val ok = LumaLlama.generate(
                            session = session,
                            prompt = prompt,
                            maxTokens = maxOutputTokens,
                            temperature = temperature,
                            topP = topP,
                            topK = topK,
                            sink = sink,
                        )
                        if (!ok) {
                            val reason = LumaLlama.lastError().ifBlank { "llama.cpp 生成失败" }
                            if (reason != STOP_MESSAGE) close(IllegalStateException(reason))
                        }
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        close(t)
                    } finally {
                        close()
                    }
                }.join()
            } finally {
                completionHandler?.dispose()
            }
        }.buffer(Channel.UNLIMITED)

    override suspend fun stopGeneration() {
        // 直接在当前线程打断，避免排在单线程 dispatcher 后面等待生成结束。
        val session = sessionHandle
        if (session != 0L) withContext(Dispatchers.IO) { LumaLlama.stop(session) }
    }

    override suspend fun invalidateConversation() {
        withContext(engineDispatcher) {
            sessionKey = null
        }
    }

    override suspend fun unload() {
        withContext(engineDispatcher) {
            mutex.withLock {
                releaseInternal()
                _state.value = ModelRuntimeState.NoModel
            }
        }
    }

    private fun releaseInternal() {
        if (sessionHandle != 0L) {
            LumaLlama.freeSession(sessionHandle)
            sessionHandle = 0L
        }
        if (modelHandle != 0L) {
            LumaLlama.freeModel(modelHandle)
            modelHandle = 0L
        }
        loadedConfig = null
        sessionKey = null
    }

    private fun resolveContextTokens(model: ModelEntity, settings: LumaSettings): Int {
        val requested = settings.contextTokens.coerceAtLeast(512)
        val limit = model.maxContextTokens.takeIf { it > 0 } ?: requested
        return requested.coerceAtMost(limit)
    }

    private fun defaultThreads(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return (cores / 2).coerceIn(2, 6)
    }

    private companion object {
        const val TAG = "LlamaCppEngine"
        const val STOP_MESSAGE = "generation stopped"
    }
}
