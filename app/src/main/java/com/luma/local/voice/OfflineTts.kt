package com.luma.local.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.luma.local.util.AppLanguage
import java.util.Locale

/**
 * 系统离线 TTS 封装。只列出不需要联网的音色；中文不可用时回退引擎默认并如实上报状态。
 */
class OfflineTts(private val listener: Listener) {

    interface Listener {
        fun onReady(canSpeakChinese: Boolean, offlineVoices: List<Voice>, engineName: String)
        fun onInitFailed()
        fun onSpeakDone(utteranceId: String)
        fun onSpeakError(utteranceId: String)
    }

    private var tts: TextToSpeech? = null
    private var ready = false
    private var closed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    /** 本次播报尚未结束的分句 id；全部结束才回调 onSpeakDone。 */
    private val pendingUtterances = LinkedHashSet<String>()
    private var nextUtteranceId = 0L

    private companion object {
        // 播报清洗正则：编译一次复用。
        val TTS_CODE_BLOCK = Regex("```[\\s\\S]*?```")
        val TTS_MARKUP = Regex("[#*_`>\\[\\]]")
        val TTS_WHITESPACE = Regex("\\s+")
    }

    /** 引擎是否已完成初始化、可以立即 speak。 */
    val isReady: Boolean get() = ready

    /** 供 UI 选择音色：仅离线可用（不要求联网）的音色。 */
    var offlineVoices: List<Voice> = emptyList()
        private set

    fun start(context: Context) {
        if (tts != null || closed) return
        tts = TextToSpeech(context.applicationContext) { status ->
            // 即使初始化同步回调，也先等构造函数返回，避免 tts 仍为 null。
            mainHandler.post {
                if (!closed) initialize(status)
            }
        }
    }

    private fun initialize(status: Int) {
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) {
            listener.onInitFailed()
            return
        }
        try {
            installProgressHooks()
            engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
            offlineVoices = engine.voices.orEmpty().filter {
                !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }
            // setLanguage 可能选中联网音色；显式选择已安装的离线音色。
            val voice = offlineVoices.firstOrNull { it.locale.language == "zh" }
                ?: offlineVoices.firstOrNull { it.name == engine.voice?.name }
                ?: offlineVoices.firstOrNull()
            if (voice != null) engine.voice = voice
            ready = voice != null
            listener.onReady(voice?.locale?.language == "zh", offlineVoices, engineLabel())
        } catch (_: Exception) {
            ready = false
            listener.onInitFailed()
        }
    }

    private fun engineLabel(): String =
        tts?.defaultEngine?.substringBefore('.')?.ifBlank { AppLanguage.tr("系统 TTS", "System TTS") } ?: AppLanguage.tr("系统 TTS", "System TTS")

    /** 播报文本；新播报会打断上一条。长回复按句切分排队，避免整段超长直接失败。 */
    fun speak(
        text: String,
        voiceName: String,
        rate: Float,
        pitch: Float,
    ): Boolean {
        val engine = tts
        if (!ready || closed || engine == null) return false
        val clean = sanitize(text)
        if (clean.isEmpty()) return false
        engine.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
        engine.setPitch(pitch.coerceIn(0.5f, 2.0f))
        val voice = offlineVoices.firstOrNull { it.name == voiceName }
            ?: offlineVoices.firstOrNull { it.locale.language == "zh" }
            ?: offlineVoices.firstOrNull() ?: return false
        if (engine.setVoice(voice) != TextToSpeech.SUCCESS) return false
        runCatching { engine.stop() }
        pendingUtterances.clear()
        val chunks = SpeechChunker.split(clean)
        if (chunks.isEmpty()) return false
        var submitted = 0
        for (chunk in chunks) {
            // 双保险：即便单句仍超长也绝不整段丢弃，按引擎上限硬切。
            var piece = chunk
            while (piece.isNotEmpty()) {
                val take = minOf(piece.length, TextToSpeech.getMaxSpeechInputLength())
                val id = "luma_${++nextUtteranceId}"
                if (engine.speak(piece.take(take), TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) {
                    stop()
                    return false
                }
                synchronized(pendingUtterances) { pendingUtterances.add(id) }
                submitted++
                piece = piece.drop(take)
            }
        }
        return submitted > 0
    }

    private fun sanitize(text: String): String = text
        .replace(TTS_CODE_BLOCK, AppLanguage.tr("（代码块）", " (code block) "))
        .replace(TTS_MARKUP, "")
        .replace(TTS_WHITESPACE, " ")
        .trim()

    /** 按句号/问号/感叹号/分号/换行切句，合并过短句，避免一句一停的机械感。 */
    internal fun splitForSpeech(text: String): List<String> = SpeechChunker.split(text)


    fun stop() {
        synchronized(pendingUtterances) { pendingUtterances.clear() }
        runCatching { tts?.stop() }
    }

    /** 释放引擎资源；调用后本实例不可再用。 */
    fun shutdown() {
        closed = true
        stop()
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
    }

    /** 先创建引擎，再注册回调；只处理当前播报，忽略被打断的旧回调。 */
    private fun installProgressHooks() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                complete(utteranceId, failed = false)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                complete(utteranceId, failed = true)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                complete(utteranceId, failed = true)
            }
        })
    }

    private fun complete(id: String?, failed: Boolean) {
        mainHandler.post {
            if (closed || id == null) return@post
            val wasPending = synchronized(pendingUtterances) { pendingUtterances.remove(id) }
            if (!wasPending) return@post
            if (failed) {
                synchronized(pendingUtterances) { pendingUtterances.clear() }
                listener.onSpeakError(id)
            } else {
                val finished = synchronized(pendingUtterances) { pendingUtterances.isEmpty() }
                if (finished) listener.onSpeakDone(id)
            }
        }
    }
}
