package com.luma.local.inference

import android.content.Context
import com.luma.local.data.db.ModelEntity
import com.luma.local.domain.LumaSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * 按模型文件格式把请求路由到对应引擎：
 * .litertlm → LiteRT-LM，.gguf → llama.cpp。
 *
 * 同一时刻只保留一个已加载引擎，切换格式时会释放旧引擎占用的内存。
 */
class LocalEngineRouter(context: Context) : LocalEngine {

    private class SessionLockContext(val owner: LocalEngineRouter) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<SessionLockContext>
    }

    private val sessionMutex = Mutex()

    /** Reentrant for operations already inside withSession; prepare itself always serializes. */
    suspend fun <T> withSession(block: suspend () -> T): T {
        if (coroutineContext[SessionLockContext]?.owner === this) return block()
        return sessionMutex.withLock {
            withContext(SessionLockContext(this)) { block() }
        }
    }

    val checking = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val liteRt = LiteRtLmEngineManager(context)
    private val llamaCpp = LlamaCppEngineManager(context)

    private val active = MutableStateFlow<LocalEngine?>(null)
    private var activeFormat: ModelFormat? = null

    override val state: StateFlow<ModelRuntimeState> = active
        .flatMapLatest { it?.state ?: flowOf(ModelRuntimeState.NoModel) }
        .stateIn(scope, SharingStarted.Eagerly, ModelRuntimeState.NoModel)

    override suspend fun prepare(model: ModelEntity, settings: LumaSettings): ModelRuntimeState = withSession {
        val format = model.format
            ?: return@withSession ModelRuntimeState.Error(
                model.displayName,
                com.luma.local.util.AppLanguage.tr(
                    "不支持的文件格式，请导入 .litertlm 或 .gguf 模型。",
                    "Unsupported file format. Please import a .litertlm or .gguf model.",
                ),
            )
        if (format != activeFormat) {
            active.value?.unload()
            activeFormat = format
            active.value = when (format) {
                ModelFormat.LITERTLM -> liteRt
                ModelFormat.GGUF -> llamaCpp
            }
        }
        val engine = active.value ?: return@withSession ModelRuntimeState.Error(
            model.displayName,
            com.luma.local.util.AppLanguage.tr("推理引擎初始化失败。", "Failed to initialize inference engine."),
        )
        engine.prepare(model, settings)
    }

    override suspend fun ensureConversation(seed: ConversationSeed, maxContextTokens: Int) = withSession {
        requireEngine().ensureConversation(seed, maxContextTokens)
    }

    override suspend fun generate(prompt: String, maxOutputTokens: Int): Flow<String> = flow {
        // Keep the full native streaming session serialized against reload/unload.
        // stopGeneration intentionally bypasses this lock so it can cancel an active stream.
        withSession {
            val answer = AnswerTextFilter()
            requireEngine().generate(prompt, maxOutputTokens).collect { chunk ->
                answer.accept(chunk).takeIf { it.isNotEmpty() }?.let { emit(it) }
            }
            answer.finish().takeIf { it.isNotEmpty() }?.let { emit(it) }
        }
    }

    override suspend fun stopGeneration() {
        active.value?.stopGeneration()
    }

    override suspend fun invalidateConversation(): Unit = withSession {
        active.value?.invalidateConversation()
        Unit
    }

    override suspend fun unload(): Unit = withSession {
        active.value?.unload()
        Unit
    }

    override fun noteGpuFailure(modelId: Long) {
        active.value?.noteGpuFailure(modelId)
    }

    private fun requireEngine(): LocalEngine =
        active.value ?: error(com.luma.local.util.AppLanguage.tr("模型尚未加载", "Model is not loaded yet"))
}
