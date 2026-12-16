package com.luma.local.ui.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.data.db.VoiceConfigEntity
import com.luma.local.domain.CustomSpeechApiClient
import com.luma.local.domain.Role
import com.luma.local.domain.RoleVoiceTimbreProfile
import com.luma.local.domain.RoleVoiceTimbreStore
import java.io.File
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.chat.ChatViewModel
import com.luma.local.ui.chat.isLocalModelReady
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.settings.VoiceModelsSection
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.rememberReducedMotion
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import com.luma.local.voice.OfflineStt
import com.luma.local.voice.OfflineTts
import com.luma.local.voice.VoiceModelPack
import com.luma.local.voice.VoiceTurnPolicy
import com.luma.local.voice.voiceReplyAfter
import kotlinx.coroutines.delay

private enum class AndroidAsrEngineMode(
    private val titleZh: String,
    private val titleEn: String,
    private val badgeZh: String,
    private val badgeEn: String,
    private val descZh: String,
    private val descEn: String,
) {
    HYBRID(
        titleZh = "双引擎高精融合（推荐 · 效果优先）",
        titleEn = "Hybrid High-Accuracy (Recommended)",
        badgeZh = "离线 + 系统",
        badgeEn = "Sherpa + Neural",
        descZh = "优先使用内置 Sherpa-ONNX 流式 Zipformer 高精离线识别；若未安装离线包则自动切换系统端侧神经语音识别（0 MB 免下载）。",
        descEn = "Uses bundled Sherpa-ONNX streaming Zipformer offline ASR first; falls back to on-device system neural speech recognition (0 MB) if no pack is installed.",
    ),
    SHERPA_OFFLINE(
        titleZh = "Sherpa-ONNX 离线流式（148 MB 高精）",
        titleEn = "Sherpa-ONNX Offline Streaming (148 MB)",
        badgeZh = "Sherpa 离线",
        badgeEn = "Sherpa ONNX",
        descZh = "100% 独立离线流式 Zipformer int8 模型（英文为 41 MB Vosk 轻量模型），完全不依赖系统语音服务。",
        descEn = "100% standalone offline streaming Zipformer int8 model (41 MB Vosk model for English), independent of system speech services.",
    ),
    SYSTEM_NEURAL(
        titleZh = "系统端侧神经识别（0 MB 超轻量）",
        titleEn = "System On-Device Neural ASR (0 MB)",
        badgeZh = "系统端侧 0MB",
        badgeEn = "System Neural 0MB",
        descZh = "调用 Android 系统内置端侧语音识别服务，0 MB 额外模型体积，开箱即用。",
        descEn = "Uses Android's built-in on-device speech recognition with 0 MB extra model download.",
    );

    val title: String get() = AppLanguage.tr(titleZh, titleEn)
    val badge: String get() = AppLanguage.tr(badgeZh, badgeEn)
    val desc: String get() = AppLanguage.tr(descZh, descEn)
}

/**
 * 全屏真实电话体验语音通话：
 * - 沉浸式联系人海报背景 + 声波呼吸光环 + 实时双语字幕卡
 * - 真实电话 2×3 圆形磨砂按键矩阵（静音 / 键盘 / 免提 / 开始或结束这句 / 连续对话 / 声线与引擎）
 * - 底部居中 72dp 红色挂断大按钮
 * - 支持双引擎识别切换（Sherpa-ONNX 离线流式高精 + 系统端上神经识别 0 MB 轻量模式）
 */
@Composable
fun VoiceCallScreen(
    vm: ChatViewModel,
    role: Role?,
    paused: Boolean = false,
    onEnd: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenModels: () -> Unit = {},
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }

    val isGenerating by vm.isGenerating.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val runtime by vm.runtime.collectAsStateWithLifecycle()
    val settings by vm.localCallSettings.collectAsStateWithLifecycle()
    val modelReady = settings.isLocalModelReady(runtime)
    var showLanguagePacks by remember { mutableStateOf(false) }
    var showEngineDialog by remember { mutableStateOf(false) }
    var showKeypadDialog by remember { mutableStateOf(false) }
    var keypadDraft by remember { mutableStateOf("") }
    var subtitlesVisible by remember { mutableStateOf(true) }
    var muted by remember { mutableStateOf(false) }
    var speakerOn by remember { mutableStateOf(true) }
    var engineMode by remember { mutableStateOf(AndroidAsrEngineMode.HYBRID) }

    val callPaused = paused || showLanguagePacks
    val currentPaused by rememberUpdatedState(callPaused)

    val installedVoiceModels by vm.voiceModels.installed.collectAsStateWithLifecycle()
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var stt by remember { mutableStateOf<OfflineStt?>(null) }
    var systemRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var tts by remember { mutableStateOf<OfflineTts?>(null) }
    var enginesReady by remember { mutableStateOf(false) }
    var ttsReady by remember { mutableStateOf(false) }
    var ttsNotice by remember { mutableStateOf<String?>(null) }

    var preparing by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var lastSent by remember { mutableStateOf("") }
    var lastReplyText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    /** 非阻塞提示（没听清、正在回应等）：只展示，不阻断下一轮聆听。 */
    var hint by remember { mutableStateOf<String?>(null) }
    var speaking by remember { mutableStateOf(false) }
    var awaitingReply by remember { mutableStateOf(false) }
    var afterMessageId by remember { mutableStateOf(0L) }
    /** ASR 会话令牌：旧识别器的迟到回调必须丢弃，避免重复提交上一句。 */
    var asrSession by remember { mutableStateOf(0) }
    var lastSubmittedText by remember { mutableStateOf("") }
    var lastSubmittedAt by remember { mutableStateOf(0L) }
    var autoRelisten by remember { mutableStateOf(true) }
    /** 用户的连续通话偏好；退到后台时只是暂停，回到前台要恢复。 */
    var autoRelistenPref by remember { mutableStateOf(true) }
    var inForeground by remember { mutableStateOf(true) }
    var elapsedSeconds by remember { mutableStateOf(0) }

    var config by remember { mutableStateOf(VoiceConfigEntity(roleId = role?.id ?: 0L)) }
    var timbreProfile by remember(role?.id) {
        mutableStateOf(RoleVoiceTimbreStore.loadRoleTimbre(context, role?.id ?: 0L))
    }
    var customPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    val voicePack = VoiceModelPack.forLanguage(config.sttLanguage)
    val sherpaInstalled = voicePack in installedVoiceModels
    val systemSttAvailable = remember { SpeechRecognizer.isRecognitionAvailable(context) }
    val recognizerReady = when (engineMode) {
        AndroidAsrEngineMode.SHERPA_OFFLINE -> sherpaInstalled
        AndroidAsrEngineMode.SYSTEM_NEURAL -> systemSttAvailable || sherpaInstalled
        AndroidAsrEngineMode.HYBRID -> sherpaInstalled || systemSttAvailable
    }
    var configReady by remember { mutableStateOf(false) }
    val callActive = remember { mutableStateOf(true) }

    fun post(action: () -> Unit) = mainHandler.post { if (callActive.value) action() }

    fun stopAllSpeech() {
        runCatching { customPlayer?.stop() }
        runCatching { customPlayer?.release() }
        customPlayer = null
        tts?.stop()
        speaking = false
    }

    fun setSpeakerphone(enabled: Boolean) {
        speakerOn = enabled
        runCatching { audioManager?.isSpeakerphoneOn = enabled }
    }

    /**
     * 统一提交入口：所有路径（离线流式、系统识别、键盘回退）都走这里。
     * 防重复：同一句话在短窗口内只提交一次；正在生成时不吞掉用户语音，而是给出提示并保持可重试。
     */
    fun submitRecognizedText(text: String) {
        val clean = text.trim()
        if (clean.isBlank() || !callActive.value) return
        if (!inForeground || currentPaused) return
        val now = SystemClock.elapsedRealtime()
        if (!VoiceTurnPolicy.shouldSubmit(clean, lastSubmittedText, lastSubmittedAt, now)) return
        if (vm.isGenerating.value) {
            hint = AppLanguage.tr("我还在回应，稍等一句再说。", "Still answering — give me a moment.")
            return
        }
        hint = null
        heard = clean
        lastSent = clean
        afterMessageId = vm.messages.value.maxOfOrNull { it.id } ?: 0L
        awaitingReply = vm.sendVoice(clean, localOnly = true)
        if (awaitingReply) {
            lastSubmittedText = clean
            lastSubmittedAt = now
        } else {
            error = AppLanguage.tr("回复未能开始，请检查模型是否就绪后重试。", "Reply could not start. Check that your model is ready and try again.")
        }
    }

    fun startSystemSpeechRecognition(languageTag: String) {
        try {
            systemRecognizer?.destroy()
            systemRecognizer = null
            val token = ++asrSession
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            systemRecognizer = recognizer
            preparing = true
            listening = true
            hint = null
            fun alive() = com.luma.local.voice.VoiceCallbackGate.isCurrent(
                callbackToken = token,
                currentToken = asrSession,
                recognizerMatches = systemRecognizer === recognizer,
                callActive = callActive.value,
            )
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    post { if (alive()) { preparing = false; listening = true } }
                }
                override fun onBeginningOfSpeech() {
                    post { if (alive()) hint = null }
                }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    // 保持 listening 直到 onResults/onError：提前置 false 会让自动聆听
                    // 在结果回来之前重启识别器，上一句会被丢弃或重复提交。
                    post { if (alive()) hint = null }
                }
                override fun onError(errorCode: Int) {
                    post {
                        if (!alive()) return@post
                        preparing = false
                        listening = false
                        when (errorCode) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                hint = AppLanguage.tr("没有听清，再说一次就好。", "Didn't catch that — say it once more.")
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                                hint = AppLanguage.tr("识别器忙，稍后自动重试。", "Recognizer busy; retrying shortly.")
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                                micGranted = false
                                error = AppLanguage.tr("需要麦克风权限才能进行语音通话。", "Microphone permission is required for voice calls.")
                            }
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                hint = AppLanguage.tr("系统识别暂时不可用，可切换到离线识别模型。", "System recognition is unavailable; switch to the offline model.")
                            else -> hint = AppLanguage.tr("识别被中断，请再说一次。", "Recognition was interrupted; please speak again.")
                        }
                    }
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    post {
                        if (!alive()) return@post
                        preparing = false
                        listening = false
                        // 只提交最终结果；半句 partial 不当作最终输入，避免截断。
                        if (best.isNotEmpty()) submitRecognizedText(best)
                        else hint = AppLanguage.tr("没有听清，请靠近麦克风再说一次。", "Didn't catch that. Move closer and try again.")
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        post { if (alive()) heard = partial }
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                // 放宽静音判定：宁可多等半秒，也不要在用户换气时截断句子。
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 400L)
            }
            recognizer.startListening(intent)
            // 个别系统的端侧识别不回调 onReadyForSpeech，兜底清除准备态。
            mainHandler.postDelayed({
                if (alive() && preparing) preparing = false
            }, 1200L)
        } catch (_: Exception) {
            preparing = false
            listening = false
            error = AppLanguage.tr("系统语音识别无法启动，请切换至离线识别模型。", "System speech recognition failed to start. Switch to the offline model.")
        }
    }

    fun endCall() {
        callActive.value = false
        autoRelisten = false
        autoRelistenPref = false
        awaitingReply = false
        stopAllSpeech()
        mainHandler.removeCallbacksAndMessages(null)
        vm.stop()
        runCatching { stt?.destroy() }
        runCatching { systemRecognizer?.destroy() }
        runCatching { tts?.shutdown() }
        onEnd()
    }

    BackHandler {
        if (showLanguagePacks) showLanguagePacks = false else endCall()
    }

    DisposableEffect(vm) {
        val previousMode = audioManager?.mode
        val previousSpeaker = runCatching { audioManager?.isSpeakerphoneOn }.getOrNull()
        // 通话模式让系统启用通话路由与回声消除，减少 TTS 声音被麦克风回灌。
        runCatching { audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION }
        vm.setVoiceCallActive(true)
        setSpeakerphone(true)
        onDispose {
            vm.setVoiceCallActive(false)
            runCatching { audioManager?.mode = previousMode ?: AudioManager.MODE_NORMAL }
            previousSpeaker?.let { runCatching { audioManager?.isSpeakerphoneOn = it } }
        }
    }

    fun stopCurrentListening(cancelOnly: Boolean) {
        if (cancelOnly) {
            stt?.cancel()
            // 只 cancel 不销毁时，识别器仍会回调 onError(ERROR_CLIENT)，
            // 且在播报期间被误判为“识别被中断”。这里递增会话令牌并直接释放实例，
            // 让旧识别器的所有迟到回调一律失效。
            asrSession++
            runCatching { systemRecognizer?.cancel() }
            runCatching { systemRecognizer?.destroy() }
            systemRecognizer = null
            listening = false
            preparing = false
        } else {
            stt?.stop()
            runCatching { systemRecognizer?.stopListening() }
        }
    }

    fun beginListening() {
        // 对方正在播报时绝不打开麦克风：否则会把自己的 TTS 当成用户输入。
        if (!callActive.value || !inForeground || currentPaused || muted || speaking || !configReady ||
            vm.isGenerating.value || awaitingReply) return
        if (!recognizerReady) {
            error = AppLanguage.tr(
                "请先下载或导入${voicePack.title}识别模型。",
                "Please download or import the ${voicePack.title} speech model first.",
            )
            return
        }
        if (!modelReady) {
            error = AppLanguage.tr("本地聊天模型还没就绪。", "Local chat model is not ready yet.")
            return
        }
        error = null
        hint = null
        heard = ""
        stopAllSpeech()
        val useSherpa = when (engineMode) {
            AndroidAsrEngineMode.SHERPA_OFFLINE -> true
            AndroidAsrEngineMode.SYSTEM_NEURAL -> !systemSttAvailable && sherpaInstalled
            AndroidAsrEngineMode.HYBRID -> sherpaInstalled
        }
        if (useSherpa) {
            stt?.start(config.sttLanguage)
        } else {
            startSystemSpeechRecognition(config.sttLanguage)
        }
    }

    fun initEngines() {
        if (enginesReady) return
        stt = OfflineStt(vm.voiceModels).apply {
            onPreparingChanged = { value -> post { preparing = value } }
            onListeningChanged = { value -> post { listening = value } }
            onPartial = { text -> post { heard = text } }
            onFinal = { text ->
                post {
                    listening = false
                    submitRecognizedText(text)
                }
            }
            onError = { msg -> post { error = msg; listening = false } }
        }
        val ttsEngine = OfflineTts(object : OfflineTts.Listener {
            override fun onReady(
                canSpeakChinese: Boolean,
                offlineVoices: List<android.speech.tts.Voice>,
                engineName: String,
            ) {
                post {
                    ttsReady = offlineVoices.isNotEmpty()
                    ttsNotice = when {
                        offlineVoices.isEmpty() -> AppLanguage.tr(
                            "没有已安装的离线播报音色。可在语音模型页打开系统设置。",
                            "No offline TTS voices installed. Open system TTS settings from Voice Models.",
                        )
                        VoiceModelPack.forLanguage(config.sttLanguage) == VoiceModelPack.MANDARIN && !canSpeakChinese ->
                            AppLanguage.tr("尚未安装中文离线播报音色。", "Chinese offline TTS voice is not installed.")
                        else -> null
                    }
                }
            }

            override fun onInitFailed() {
                post { ttsNotice = AppLanguage.tr("系统语音播报无法启动。", "System TTS failed to initialize.") }
            }

            override fun onSpeakDone(utteranceId: String) {
                post { speaking = false }
            }

            override fun onSpeakError(utteranceId: String) {
                post { speaking = false; error = AppLanguage.tr("语音播报失败。", "Speech playback failed.") }
            }
        })
        ttsEngine.start(context)
        tts = ttsEngine
        enginesReady = true
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGranted = granted
        if (granted) beginListening()
        else error = AppLanguage.tr("需要麦克风权限才能进行语音通话。", "Microphone permission is required for voice calls.")
    }

    LaunchedEffect(role?.id) {
        val id = role?.id ?: 0L
        config = vm.effectiveVoiceConfig(id)
        timbreProfile = RoleVoiceTimbreStore.loadRoleTimbre(context, id)
        configReady = true
        initEngines()
    }

    LaunchedEffect(Unit) {
        while (callActive.value) {
            delay(1_000)
            elapsedSeconds += 1
        }
    }

    LaunchedEffect(isGenerating, messages, awaitingReply, callPaused, ttsReady, ttsNotice, configReady, inForeground) {
        if (awaitingReply && !isGenerating && !callPaused && configReady && inForeground) {
            val reply = voiceReplyAfter(messages, afterMessageId) ?: return@LaunchedEffect
            if (reply.isError || reply.content.isBlank()) {
                awaitingReply = false
                hint = reply.content.ifBlank { AppLanguage.tr("模型没有返回可播报的内容，请重试。", "The model returned no speakable content. Please try again.") }
                return@LaunchedEffect
            }
            val customReady = timbreProfile.isCustomApiReady()
            awaitingReply = false
            // 播报前先彻底停掉本轮识别，避免把 TTS 声音又录回去。
            stopCurrentListening(cancelOnly = true)
            val text = reply.content
            lastReplyText = text
            if (!config.autoSpeak || text.isEmpty() || !callActive.value) return@LaunchedEffect
            if (!customReady && !ttsReady) {
                // 没有可用音色不是死路：保留文字回复，继续下一轮聆听。
                hint = ttsNotice ?: AppLanguage.tr(
                    "没有可用的离线播报音色，已显示文字回复。",
                    "No offline voice is available; the reply is shown as text.",
                )
                return@LaunchedEffect
            }
            var playedCustom = false
            if (customReady) {
                speaking = true
                try {
                    val bytes = CustomSpeechApiClient.synthesize(text, timbreProfile, config.speechRate)
                    if (callActive.value && !currentPaused) {
                        val tmp = File(context.cacheDir, "genn_call_tts.mp3").apply { writeBytes(bytes) }
                        val player = MediaPlayer().apply {
                            setDataSource(tmp.absolutePath)
                            setOnCompletionListener {
                                post {
                                    speaking = false
                                    runCatching { release() }
                                    if (customPlayer === this) customPlayer = null
                                }
                            }
                            setOnErrorListener { _, _, _ ->
                                post { speaking = false; hint = AppLanguage.tr("远端音色播报失败，已显示文字。", "Custom voice playback failed; shown as text.") }
                                true
                            }
                            prepare()
                            start()
                        }
                        customPlayer = player
                        playedCustom = true
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    speaking = false
                }
            }
            if (!playedCustom && ttsReady && tts != null && callActive.value && !currentPaused) {
                val ok = tts?.speak(
                    text = text,
                    voiceName = config.ttsVoiceName,
                    rate = config.speechRate,
                    pitch = config.pitch,
                ) == true
                speaking = ok
                if (!ok) hint = AppLanguage.tr("播报没能启动，文字回复已显示。", "Playback could not start; the reply is shown as text.")
            }
        }
    }

    LaunchedEffect(awaitingReply, isGenerating, paused, inForeground) {
        if (awaitingReply && !isGenerating && !callPaused && inForeground) {
            delay(8_000)
            if (awaitingReply) {
                awaitingReply = false
                hint = AppLanguage.tr("这一轮回复没有返回，已恢复聆听，请再说一次。", "This turn returned nothing; listening resumed.")
            }
        }
    }

    LaunchedEffect(callPaused) {
        if (callPaused) {
            configReady = false
            stopCurrentListening(cancelOnly = true)
            stopAllSpeech()
        } else {
            val id = role?.id ?: 0L
            config = vm.effectiveVoiceConfig(id)
            timbreProfile = RoleVoiceTimbreStore.loadRoleTimbre(context, id)
            configReady = true
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        inForeground = true
        autoRelisten = autoRelistenPref
        micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        inForeground = false
        stopCurrentListening(cancelOnly = true)
        stopAllSpeech()
        autoRelisten = false
    }

    // 真实电话体验：进入通话或播报结束后自动开始聆听。
    // 注意不要把 error 放进条件：一次性错误（没听清、播报失败）不应永久卡死下一轮聆听。
    LaunchedEffect(
        speaking, autoRelisten, enginesReady, preparing, listening,
        isGenerating, awaitingReply, callPaused, configReady,
        modelReady, recognizerReady, micGranted, muted
    ) {
        if (!speaking && autoRelisten && !muted && enginesReady && recognizerReady && micGranted &&
            callActive.value && !callPaused && modelReady && configReady &&
            !preparing && !awaitingReply && !isGenerating && !listening
        ) {
            // 播报结束后稍等，等扬声器尾音散掉再开麦，避免 AI 声音被重新识别。
            delay(700)
            if (callActive.value && !currentPaused && !muted && !speaking &&
                !vm.isGenerating.value && !awaitingReply && !listening
            ) {
                beginListening()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            callActive.value = false
            mainHandler.removeCallbacksAndMessages(null)
            stopAllSpeech()
            stt?.destroy()
            runCatching { systemRecognizer?.destroy() }
            tts?.shutdown()
        }
    }

    val phase = when {
        muted -> "muted"
        isGenerating || awaitingReply -> "generating"
        speaking -> "speaking"
        preparing -> "preparing"
        listening -> "listening"
        else -> "idle"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF282D35),
                        Color(0xFF191C21),
                        Color(0xFF101216),
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(10.dp))
            // 顶部极简控制栏（无技术/AI 状态条，贴近原生电话界面）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = if (subtitlesVisible) 0.16f else 0.08f))
                        .clickable { subtitlesVisible = !subtitlesVisible },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Subtitles,
                        contentDescription = tr("实时字幕", "Live captions"),
                        tint = Color.White.copy(alpha = if (subtitlesVisible) 0.92f else 0.52f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(onClick = onOpenSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = tr("通话设置", "Call settings"),
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // 顶置计时 + 状态 + 联系人姓名 + 克制静态头像（无发光圈、无跳动频谱）
            val reduced = rememberReducedMotion()
            val shouldBreathe = !reduced && (phase == "speaking" || phase == "listening")
            val avatarScale = if (shouldBreathe) {
                val breath = rememberInfiniteTransition(label = "breath")
                val animated by breath.animateFloat(
                    initialValue = 1f,
                    targetValue = 1.035f,
                    animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Reverse),
                    label = "avatarScale",
                )
                animated
            } else {
                1f
            }
            val statusLabel = when (phase) {
                "muted" -> tr("已静音", "Muted")
                "preparing" -> tr("正在准备…", "Getting ready…")
                "listening" -> tr("我在听…", "Listening…")
                "generating" -> tr("对方思考中…", "Thinking…")
                "speaking" -> tr("对方说话中", "Speaking")
                else -> tr("通话中", "On call")
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = String.format("%02d:%02d", elapsedSeconds / 60, elapsedSeconds % 60),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                )
                Text("·", color = Color.White.copy(alpha = 0.36f), fontSize = 14.sp)
                Text(
                    text = statusLabel,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = role?.name?.ifBlank { "Luma" } ?: "Luma",
                color = Color.White,
                fontSize = 32.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(22.dp))
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .scale(avatarScale)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (role != null) {
                    RoleAvatar(avatarUri = role.avatarUri, name = role.name, size = 90.dp)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(38.dp),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // 实时字幕区：无内容时保持留白，有真实语音/回复时再淡出显示
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!recognizerReady || !modelReady) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.09f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = when {
                                !recognizerReady -> tr(
                                    "尚未安装 ${voicePack.title} 离线语音包（也可切换至系统语音识别）",
                                    "${voicePack.title} offline speech pack is not installed (or switch to system speech recognition)",
                                )
                                settings.selectedModelId <= 0L -> tr("尚未选择本地聊天模型，请先配置回复模型", "No local chat model selected yet")
                                runtime is ModelRuntimeState.Error -> (runtime as ModelRuntimeState.Error).message
                                else -> tr("正在加载本地聊天模型…", "Loading local chat model…")
                            },
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!recognizerReady) {
                                LumaButton(
                                    tr("配置语音包", "Voice Packs"),
                                    { showLanguagePacks = true },
                                    style = LumaButtonStyle.Secondary,
                                )
                                if (systemSttAvailable) {
                                    LumaButton(
                                        tr("改用系统识别", "Use System ASR"),
                                        { engineMode = AndroidAsrEngineMode.SYSTEM_NEURAL; error = null },
                                        style = LumaButtonStyle.Primary,
                                    )
                                }
                            }
                            if (!modelReady) {
                                LumaButton(
                                    tr("选择回复模型", "Choose Model"),
                                    { endCall(); onOpenModels() },
                                    style = LumaButtonStyle.Primary,
                                )
                            }
                        }
                    }
                }

                if (subtitlesVisible) {
                    val userText = heard.ifBlank { lastSent }
                    if (userText.isNotBlank()) {
                        CallSubtitleBubble(
                            label = tr("我", "Me"),
                            text = userText,
                        )
                    }
                    if (lastReplyText.isNotBlank()) {
                        CallSubtitleBubble(
                            label = role?.name?.ifBlank { "TA" } ?: "TA",
                            text = lastReplyText,
                        )
                    }
                }

                (error ?: hint ?: ttsNotice)?.let {
                    Text(
                        text = it,
                        color = Color(0xFFFBBF24),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFF59E0B).copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // 原生电话 2×3 圆形磨砂控制矩阵
            val micActionEnabled = !preparing && !callPaused && configReady && !isGenerating && !awaitingReply &&
                modelReady && recognizerReady && !muted

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    PhoneGridButton(
                        title = tr("静音", "Mute"),
                        icon = if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        active = muted,
                        onClick = {
                            muted = !muted
                            if (muted) {
                                stopCurrentListening(cancelOnly = true)
                                stopAllSpeech()
                            } else {
                                hint = null
                            }
                        },
                    )
                    PhoneGridButton(
                        title = tr("键盘", "Keypad"),
                        icon = Icons.Rounded.Dialpad,
                        active = showKeypadDialog,
                        onClick = { showKeypadDialog = true },
                    )
                    PhoneGridButton(
                        title = tr("免提", "Speaker"),
                        icon = if (speakerOn) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                        active = speakerOn,
                        onClick = { setSpeakerphone(!speakerOn) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    PhoneGridButton(
                        title = when {
                            speaking -> tr("插话", "Interrupt")
                            awaitingReply || isGenerating -> tr("打断", "Interrupt")
                            listening -> tr("通话中", "Listening")
                            else -> tr("讲话", "Speak")
                        },
                        icon = when {
                            speaking -> Icons.Rounded.GraphicEq
                            awaitingReply || isGenerating -> Icons.Rounded.Stop
                            listening -> Icons.Rounded.Stop
                            else -> Icons.Rounded.Mic
                        },
                        active = listening || speaking,
                        enabled = micActionEnabled || speaking || awaitingReply || isGenerating,
                        onClick = {
                            if (!micGranted) {
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else if (speaking) {
                                stopAllSpeech()
                                beginListening()
                            } else if (awaitingReply || isGenerating) {
                                // 打断生成：取消本轮回复，随即恢复聆听。
                                vm.stop()
                                stopAllSpeech()
                                awaitingReply = false
                                hint = AppLanguage.tr("已打断，继续说就好。", "Interrupted — go ahead.")
                            } else if (listening) {
                                stopCurrentListening(cancelOnly = false)
                            } else {
                                beginListening()
                            }
                        },
                    )
                    PhoneGridButton(
                        title = tr("连续通话", "Hands-free"),
                        icon = Icons.Rounded.Repeat,
                        active = autoRelisten,
                        onClick = {
                            autoRelistenPref = !autoRelistenPref
                            autoRelisten = autoRelistenPref
                        },
                    )
                    PhoneGridButton(
                        title = tr("更多", "More"),
                        icon = Icons.Rounded.Tune,
                        active = showEngineDialog || showLanguagePacks,
                        onClick = { showEngineDialog = true },
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            // 居中 72dp 纯正红挂断圆钮（无霓虹渐变与多余文字）
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFF3B30))
                    .clickable { endCall() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CallEnd,
                    contentDescription = tr("挂断", "End call"),
                    tint = Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
        }
    }

    if (showKeypadDialog) {
        AlertDialog(
            onDismissRequest = { showKeypadDialog = false },
            title = { Text(tr("用文字继续通话", "Continue by Text")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr("不方便说话时可直接输入文字，角色会用语音回应你。", "Type when you can't speak; the character will reply aloud."),
                        fontSize = 12.sp,
                        color = Luma.colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = keypadDraft,
                        onValueChange = { keypadDraft = it },
                        placeholder = { Text(tr("输入想对 TA 说的话…", "Type a message…")) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = keypadDraft.trim().isNotEmpty() && !isGenerating,
                    onClick = {
                        val text = keypadDraft.trim()
                        keypadDraft = ""
                        showKeypadDialog = false
                        stopCurrentListening(cancelOnly = true)
                        submitRecognizedText(text)
                    },
                ) {
                    Text(tr("发送", "Send"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showKeypadDialog = false }) { Text(tr("关闭", "Close")) }
            },
        )
    }

    if (showEngineDialog) {
        AlertDialog(
            onDismissRequest = { showEngineDialog = false },
            title = { Text(tr("通话语音设置", "Call Voice Settings")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AndroidAsrEngineMode.entries.forEach { mode ->
                        val selected = engineMode == mode
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) Luma.colors.accent.copy(alpha = 0.16f)
                                    else Luma.colors.cardGlassBottom
                                )
                                .border(
                                    1.dp,
                                    if (selected) Luma.colors.accent else Luma.colors.cardStroke,
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable { engineMode = mode }
                                .padding(10.dp)
                        ) {
                            Text(
                                text = mode.title,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = Luma.colors.textPrimary,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = mode.desc,
                                fontSize = 11.sp,
                                color = Luma.colors.textSecondary,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LumaButton(
                            tr("离线语音包管理", "Offline Packs"),
                            { showEngineDialog = false; showLanguagePacks = true },
                            style = LumaButtonStyle.Secondary,
                            modifier = Modifier.weight(1f),
                        )
                        LumaButton(
                            tr("声线与语速", "Voice & Speed"),
                            { showEngineDialog = false; onOpenSettings() },
                            style = LumaButtonStyle.Secondary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEngineDialog = false }) { Text(tr("完成", "Done")) }
            },
        )
    }

    if (showLanguagePacks) {
        LumaPageScaffold(
            title = tr("离线识别模型", "Offline Speech Models"),
            onBack = { showLanguagePacks = false },
        ) {
            VoiceModelsSection(vm.voiceModels, initialLanguage = config.sttLanguage)
        }
    }
}

@Composable
private fun CallSubtitleBubble(
    label: String,
    text: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.28f))
            .border(0.6.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.56f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.94f),
            fontSize = 14.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhoneGridButton(
    title: String,
    icon: ImageVector,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val fill = when {
        !enabled -> Color.White.copy(alpha = 0.06f)
        active -> Color.White
        else -> Color.White.copy(alpha = 0.14f)
    }
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.35f)
        active -> Color(0xFF0B0F19)
        else -> Color.White
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(84.dp),
    ) {
        Box(
            modifier = Modifier
                .size(62.dp)
                .clip(CircleShape)
                .background(fill)
                .border(
                    width = 0.8.dp,
                    color = if (active) Color.Transparent else Color.White.copy(alpha = 0.12f),
                    shape = CircleShape,
                )
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = title,
            color = Color.White.copy(alpha = if (enabled) 0.80f else 0.38f),
            fontSize = 11.sp,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}
