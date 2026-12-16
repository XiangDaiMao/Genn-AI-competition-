package com.luma.local.ui.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicNone
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.luma.local.ui.components.LumaModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.media.MediaPlayer
import com.luma.local.data.db.VoiceConfigEntity
import com.luma.local.domain.CustomSpeechApiClient
import com.luma.local.domain.Role
import com.luma.local.domain.RoleVoiceTimbreProfile
import com.luma.local.domain.RoleVoiceTimbreStore
import com.luma.local.domain.VoiceTimbrePreset
import com.luma.local.ui.chat.ChatViewModel
import com.luma.local.ui.components.LumaSlider
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.components.LumaTextField
import java.io.File
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import com.luma.local.voice.OfflineStt
import com.luma.local.voice.VoiceModelPack
import com.luma.local.voice.OfflineTts
import com.luma.local.voice.voiceReplyAfter
import kotlinx.coroutines.launch

/**
 * 语音对话弹层：端上离线识别 → 本地模型回复 → 系统离线 TTS 播报。
 * 关闭弹层时释放 STT / TTS 资源。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceChatSheet(
    vm: ChatViewModel,
    role: Role?,
    settingsOnly: Boolean = false,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val isGenerating by vm.isGenerating.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cloudActive = settings.cloud.enabled && settings.cloud.isConfigured

    val installedVoiceModels by vm.voiceModels.installed.collectAsStateWithLifecycle()
    var stt by remember { mutableStateOf<OfflineStt?>(null) }
    var tts by remember { mutableStateOf<OfflineTts?>(null) }
    var enginesReady by remember { mutableStateOf(false) }

    var preparing by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var lastSent by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var speaking by remember { mutableStateOf(false) }
    var awaitingReply by remember { mutableStateOf(false) }
    var afterMessageId by remember { mutableStateOf(0L) }
    var ttsReady by remember { mutableStateOf(false) }
    var showTune by remember { mutableStateOf(settingsOnly) }
    var voices by remember { mutableStateOf(listOf<Triple<String, String, Boolean>>()) }
    var pendingPreview by remember { mutableStateOf<VoiceConfigEntity?>(null) }

    var config by remember {
        mutableStateOf(VoiceConfigEntity(roleId = role?.id ?: 0L))
    }
    var timbreProfile by remember(role?.id) {
        mutableStateOf(RoleVoiceTimbreStore.loadRoleTimbre(context, role?.id ?: 0L))
    }
    var customPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var auditioning by remember { mutableStateOf(false) }
    val sheetActive = remember { mutableStateOf(true) }

    // 进入弹层：读取生效配置（角色级 → 全局默认）
    LaunchedEffect(role?.id) {
        config = vm.effectiveVoiceConfig(role?.id ?: 0L)
        timbreProfile = RoleVoiceTimbreStore.loadRoleTimbre(context, role?.id ?: 0L)
    }

    fun post(action: () -> Unit) = mainHandler.post { if (sheetActive.value) action() }

    fun stopCustomAudio() {
        runCatching { customPlayer?.stop() }
        runCatching { customPlayer?.release() }
        customPlayer = null
        auditioning = false
    }

    fun speakNow(
        cfg: VoiceConfigEntity,
        profile: RoleVoiceTimbreProfile = timbreProfile,
        text: String = profile.sampleLine.ifBlank {
            AppLanguage.tr(
                "你好，我是${role?.name ?: com.luma.local.domain.Edition.assistantName}，这是我为你定制的通话声音。",
                "Hello, I am ${role?.name ?: com.luma.local.domain.Edition.assistantName}, this is my custom call voice.",
            )
        },
    ) {
        error = null
        stopCustomAudio()
        if (profile.isCustomApiReady()) {
            auditioning = true
            speaking = true
            scope.launch {
                try {
                    val bytes = CustomSpeechApiClient.synthesize(text, profile, cfg.speechRate)
                    val tmp = File(context.cacheDir, "genn_tts_preview.mp3").apply { writeBytes(bytes) }
                    val player = MediaPlayer().apply {
                        setDataSource(tmp.absolutePath)
                        setOnCompletionListener {
                            post {
                                speaking = false
                                auditioning = false
                                runCatching { release() }
                                if (customPlayer === this) customPlayer = null
                            }
                        }
                        setOnErrorListener { _, _, _ ->
                            post {
                                speaking = false
                                auditioning = false
                                error = AppLanguage.tr("自定义音色音频播放失败。", "Failed to play custom voice audio.")
                            }
                            true
                        }
                        prepare()
                        start()
                    }
                    customPlayer = player
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    speaking = false
                    auditioning = false
                    error = e.message ?: AppLanguage.tr("自定义音色试听失败。", "Custom voice preview failed.")
                }
            }
            return
        }
        val ok = tts?.speak(text, cfg.ttsVoiceName, cfg.speechRate, cfg.pitch) == true
        if (!ok) error = AppLanguage.tr("语音播报未能启动。", "Speech playback could not start.")
    }

    fun initEngines() {
        if (enginesReady) return
        if (!settingsOnly) {
            stt = OfflineStt(vm.voiceModels).apply {
                onPreparingChanged = { value -> post { preparing = value } }
                onListeningChanged = { value -> post { listening = value } }
                onPartial = { text -> post { heard = text } }
                onFinal = { text ->
                    post {
                        heard = text
                        listening = false
                        if (text.isNotBlank() && !vm.isGenerating.value) {
                            lastSent = text
                            afterMessageId = vm.messages.value.maxOfOrNull { it.id } ?: 0L
                            awaitingReply = vm.sendVoice(text)
                            if (!awaitingReply) error = AppLanguage.tr("回复未能开始，请检查模型是否就绪后重试。", "Reply could not start. Check that your model is ready and try again.")
                        }
                    }
                }
                onError = { msg -> post { error = msg; listening = false; heard = "" } }
            }
        }
        val ttsEngine = OfflineTts(object : OfflineTts.Listener {
            override fun onReady(
                canSpeakChinese: Boolean,
                offlineVoices: List<android.speech.tts.Voice>,
                engineName: String,
            ) {
                post {
                    ttsReady = offlineVoices.isNotEmpty()
                    voices = offlineVoices.map { Triple(it.name, it.displayName(), !it.isNetworkConnectionRequired) }
                    if (!canSpeakChinese) {
                        error = AppLanguage.tr(
                            "系统 TTS 未安装中文离线语音包，播报可能使用默认音色或失败。",
                            "No Chinese offline TTS voice installed; playback may use the default voice or fail.",
                        )
                    }
                    // 引擎初始化期间点下的试听，在这里补播。
                    pendingPreview?.let { cfg ->
                        pendingPreview = null
                        speakNow(cfg)
                    }
                }
            }

            override fun onInitFailed() {
                post { error = AppLanguage.tr("系统 TTS 初始化失败，无法播报回复。", "System TTS failed to initialize.") }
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
        if (granted) {
            initEngines()
            tts?.stop()
            speaking = false
            stt?.start(config.sttLanguage)
        } else error = AppLanguage.tr("需要麦克风权限才能进行语音对话。", "Microphone permission is required for voice chat.")
    }

    fun beginListening() {
        error = null
        heard = ""
        val pack = VoiceModelPack.forLanguage(config.sttLanguage)
        if (pack !in installedVoiceModels) {
            error = AppLanguage.tr(
                "请在语音模型中下载或导入${pack.title}识别模型。",
                "Please download or import the ${pack.title} speech model in Voice Models.",
            )
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        initEngines()
        tts?.stop()
        speaking = false
        stt?.start(config.sttLanguage)
    }

    LaunchedEffect(settingsOnly) {
        if (settingsOnly) initEngines()
    }

    // 消息流可能晚于 isGenerating 更新；只播本轮的完整回复。
    LaunchedEffect(isGenerating, messages, awaitingReply, ttsReady) {
        if (awaitingReply && !isGenerating) {
            val reply = voiceReplyAfter(messages, afterMessageId) ?: return@LaunchedEffect
            if (reply.isError || reply.content.isBlank()) {
                awaitingReply = false
                error = reply.content.ifBlank { AppLanguage.tr("模型没有返回可播报的内容，请重试。", "The model returned no speakable content. Please try again.") }
                return@LaunchedEffect
            }
            if (config.autoSpeak && !ttsReady) return@LaunchedEffect
            awaitingReply = false
            val text = reply.content
            if (config.autoSpeak && text.isNotEmpty() && tts != null) {
                val ok = tts?.speak(
                    text = text,
                    voiceName = config.ttsVoiceName,
                    rate = config.speechRate,
                    pitch = config.pitch,
                ) == true
                speaking = ok
                if (!ok) error = AppLanguage.tr("语音播报未能启动。", "Speech playback could not start.")
            }
        }
    }

    LaunchedEffect(awaitingReply, isGenerating) {
        if (awaitingReply && !isGenerating) {
            kotlinx.coroutines.delay(5_000)
            if (awaitingReply) {
                awaitingReply = false
                error = AppLanguage.tr("本轮回复未完成或离线播报未就绪，请重试。", "Reply did not finish or offline TTS isn't ready. Please retry.")
            }
        }
    }

    // 离开页面：释放资源（退出释放资源要求）
    DisposableEffect(Unit) {
        onDispose {
            sheetActive.value = false
            mainHandler.removeCallbacksAndMessages(null)
            stopCustomAudio()
            stt?.destroy()
            tts?.shutdown()
        }
    }

    val phase: String = when {
        speaking -> "speaking"
        isGenerating -> "generating"
        preparing -> "preparing"
        listening -> "listening"
        else -> "idle"
    }

    LumaModalBottomSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = if (settingsOnly) tr("声线设置（${role?.name ?: "默认"}）", "Voice Settings (${role?.name ?: "Default"})")
                    else if (role != null) tr("与 ${role.name} 语音对话", "Voice chat with ${role.name}") else tr("语音对话", "Voice Chat"),
                style = Luma.type.cardTitle,
            )
            Text(
                text = if (settingsOnly) tr("离线音色 · 保存后在当前通话生效", "Offline voice · Applies to calls after saving")
                    else if (cloudActive) tr("端上识别 · 云端回复 · 离线播报", "On-device ASR · Cloud reply · Offline TTS")
                    else tr("端上识别 · 本地推理 · 离线播报", "On-device ASR · Local model · Offline TTS"),
                style = Luma.type.overline,
                color = Luma.colors.textSecondary,
            )
            Spacer(Modifier.height(16.dp))

            if (!settingsOnly) {
                // 中央麦克风 / 状态按钮
                val micEnabled = !preparing && !isGenerating && !awaitingReply && !speaking
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(
                            when (phase) {
                                "listening" -> Luma.colors.accent.copy(alpha = 0.16f)
                                "speaking" -> Luma.colors.accent.copy(alpha = 0.10f)
                                else -> Luma.colors.controlTrack
                            },
                        )
                        .clickable(enabled = micEnabled) {
                            if (listening) stt?.stop() else beginListening()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = when {
                            speaking -> Icons.Rounded.GraphicEq
                            listening -> Icons.Rounded.Stop
                            else -> Icons.Rounded.Mic
                        },
                        contentDescription = when {
                            speaking -> tr("正在播报", "Speaking")
                            listening -> tr("停止监听", "Stop listening")
                            else -> tr("开始说话", "Start speaking")
                        },
                        modifier = Modifier.size(40.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = when (phase) {
                        "preparing" -> tr("正在准备识别模型…", "Preparing speech model…")
                        "listening" -> if (heard.isBlank()) tr("正在聆听，请说话…", "Listening, speak now…") else heard
                        "generating" -> tr("思考中：$lastSent", "Thinking: $lastSent")
                        "speaking" -> tr("正在播报回复，点图标可停止监听下一次", "Speaking reply…")
                        else -> tr("点一下开始说话", "Tap to speak")
                    },
                    style = Luma.type.rowLabel,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = it,
                    style = Luma.type.caption,
                    color = Luma.colors.danger,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (speaking) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    tts?.stop()
                    speaking = false
                }) { Text(tr("停止播报", "Stop speaking")) }
            }

            Spacer(Modifier.height(12.dp))

            // 声线设置
            AssistChip(
                onClick = { showTune = !showTune },
                label = {
                    Text(
                        if (showTune) tr("收起声线设置", "Hide voice settings")
                        else tr("声线设置（${role?.name ?: "默认"}）", "Voice Settings (${role?.name ?: "Default"})"),
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, Modifier.size(16.dp)) },
            )

            if (showTune) {
                Spacer(Modifier.height(10.dp))
                VoiceTunePanel(
                    roleName = role?.name?.ifBlank { "Luma" } ?: "Luma",
                    config = config,
                    timbre = timbreProfile,
                    voices = voices,
                    auditioning = auditioning,
                    onChange = { config = it },
                    onTimbreChange = { timbreProfile = it },
                    onSave = { nextCfg, nextTimbre ->
                        scope.launch {
                            try {
                                val targetRoleId = role?.id ?: 0L
                                vm.saveVoiceConfig(nextCfg.copy(roleId = targetRoleId))
                                RoleVoiceTimbreStore.saveRoleTimbre(context, targetRoleId, nextTimbre)
                                onDismiss()
                            } catch (e: Exception) {
                                if (e is kotlinx.coroutines.CancellationException) throw e
                                error = AppLanguage.tr("声线设置保存失败，请重试。", "Failed to save voice settings. Please try again.")
                            }
                        }
                    },
                    onPreview = { cfg, profile ->
                        if (profile.isCustomApiReady()) {
                            speakNow(cfg, profile)
                        } else {
                            initEngines()
                            if (tts?.isReady == true) speakNow(cfg, profile) else pendingPreview = cfg
                        }
                    },
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun VoiceTunePanel(
    roleName: String,
    config: VoiceConfigEntity,
    timbre: RoleVoiceTimbreProfile,
    voices: List<Triple<String, String, Boolean>>,
    auditioning: Boolean,
    onChange: (VoiceConfigEntity) -> Unit,
    onTimbreChange: (RoleVoiceTimbreProfile) -> Unit,
    onSave: (VoiceConfigEntity, RoleVoiceTimbreProfile) -> Unit,
    onPreview: (VoiceConfigEntity, RoleVoiceTimbreProfile) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(tr("$roleName 专属音色来源", "Voice Source for $roleName"), style = Luma.type.overline)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LumaChip(
                text = tr("本机定制声线", "On-Device"),
                selected = !timbre.isCustomApiMode,
                onClick = { onTimbreChange(timbre.copy(mode = RoleVoiceTimbreProfile.MODE_ON_DEVICE)) },
            )
            LumaChip(
                text = tr("自定义高拟真音色", "Custom Speech API"),
                selected = timbre.isCustomApiMode,
                onClick = { onTimbreChange(timbre.copy(mode = RoleVoiceTimbreProfile.MODE_CUSTOM_API)) },
            )
        }

        Spacer(Modifier.height(10.dp))

        if (!timbre.isCustomApiMode) {
            Text(tr("角色音色风格预设（点击一键调音）", "Character Timbre Presets"), style = Luma.type.overline)
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VoiceTimbrePreset.entries.forEach { preset ->
                    LumaChip(
                        text = preset.title,
                        selected = timbre.preset == preset,
                        onClick = {
                            onTimbreChange(timbre.copy(presetId = preset.id))
                            onChange(
                                config.copy(
                                    speechRate = preset.defaultRate,
                                    pitch = preset.defaultPitch,
                                )
                            )
                        },
                    )
                }
            }
            Text(
                timbre.preset.subtitle,
                style = Luma.type.caption,
                color = Luma.colors.textSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )

            Text(tr("指定本机系统音色", "System Voice"), style = Luma.type.overline)
            if (voices.isEmpty()) {
                Text(
                    tr("未发现已安装的离线音色，请先在系统 TTS 设置中下载语音包。", "No offline voices found. Download a voice pack in system TTS settings."),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                )
            } else {
                voices.take(8).forEach { (name, label, _) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LumaRadius.row)
                            .clickable { onChange(config.copy(ttsVoiceName = name)) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (config.ttsVoiceName == name) Icons.Rounded.Mic else Icons.Rounded.MicNone,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = Luma.type.rowLabel)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(tr("音调高低 ${"%.2f".format(config.pitch)}×", "Pitch ${"%.2f".format(config.pitch)}×"), style = Luma.type.overline)
            LumaSlider(
                value = config.pitch.coerceIn(0.6f, 1.5f),
                onValueChange = { onChange(config.copy(pitch = (it * 50).toInt() / 50f)) },
                valueRange = 0.6f..1.5f,
            )
        } else {
            Text(tr("快捷填入兼容接口", "Quick Templates"), style = Luma.type.overline)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LumaChip(
                    text = "硅基 CosyVoice2",
                    selected = timbre.customEndpoint.contains("siliconflow", ignoreCase = true),
                    onClick = {
                        onTimbreChange(
                            timbre.copy(
                                customEndpoint = "https://api.siliconflow.cn/v1/audio/speech",
                                customModel = "FunAudioLLM/CosyVoice2-0.5B",
                                customVoice = timbre.customVoice.ifBlank { "FunAudioLLM/CosyVoice2-0.5B:anna" },
                            )
                        )
                    },
                )
                LumaChip(
                    text = "OpenAI TTS",
                    selected = timbre.customEndpoint.contains("openai", ignoreCase = true),
                    onClick = {
                        onTimbreChange(
                            timbre.copy(
                                customEndpoint = "https://api.openai.com/v1/audio/speech",
                                customModel = "gpt-4o-mini-tts",
                                customVoice = timbre.customVoice.ifBlank { "nova" },
                            )
                        )
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            LumaTextField(
                value = timbre.customEndpoint,
                onValueChange = { onTimbreChange(timbre.copy(customEndpoint = it)) },
                label = tr("接口地址（/v1/audio/speech）", "Speech API URL"),
                placeholder = "https://api.siliconflow.cn/v1/audio/speech",
            )
            Spacer(Modifier.height(6.dp))
            LumaTextField(
                value = timbre.customApiKey,
                onValueChange = { onTimbreChange(timbre.copy(customApiKey = it)) },
                label = tr("API Key（局域网自建可留空）", "API Key (optional for self-hosted)"),
                placeholder = "sk-...",
            )
            Spacer(Modifier.height(6.dp))
            LumaTextField(
                value = timbre.customModel,
                onValueChange = { onTimbreChange(timbre.copy(customModel = it)) },
                label = tr("语音模型", "Speech Model"),
                placeholder = "FunAudioLLM/CosyVoice2-0.5B",
            )
            Spacer(Modifier.height(6.dp))
            LumaTextField(
                value = timbre.customVoice,
                onValueChange = { onTimbreChange(timbre.copy(customVoice = it)) },
                label = tr("音色 ID / 克隆音色名", "Voice ID"),
                placeholder = "FunAudioLLM/CosyVoice2-0.5B:anna",
            )
            Text(
                tr("通话中若遇网络波动，会自动无缝回退本机定制声线。", "Automatically falls back to on-device voice if network is unavailable."),
                style = Luma.type.caption,
                color = Luma.colors.textSecondary,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            )
        }

        Spacer(Modifier.height(6.dp))
        Text(tr("语速 ${"%.2f".format(config.speechRate)}×", "Speed ${"%.2f".format(config.speechRate)}×"), style = Luma.type.overline)
        LumaSlider(
            value = config.speechRate.coerceIn(0.7f, 1.4f),
            onValueChange = { onChange(config.copy(speechRate = (it * 50).toInt() / 50f)) },
            valueRange = 0.7f..1.4f,
        )

        LumaTextField(
            value = timbre.sampleLine,
            onValueChange = { onTimbreChange(timbre.copy(sampleLine = it)) },
            label = tr("试听台词（可选）", "Preview Line (optional)"),
            placeholder = tr("你好，我是$roleName，这是我为你定制的通话声音。", "Hello, I'm $roleName."),
        )

        Spacer(Modifier.height(8.dp))
        Text(tr("通话识别语言", "Call speech language"), style = Luma.type.overline)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoiceModelPack.entries.forEach { pack ->
                LumaChip(
                    text = pack.title,
                    selected = VoiceModelPack.forLanguage(config.sttLanguage) == pack,
                    onClick = { onChange(config.copy(sttLanguage = pack.language)) },
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("自动播报回复", "Auto-speak replies"), style = Luma.type.rowLabel)
            Spacer(Modifier.weight(1f))
            LumaSwitch(
                checked = config.autoSpeak,
                onCheckedChange = { onChange(config.copy(autoSpeak = it)) },
            )
        }

        Row(modifier = Modifier.align(Alignment.End)) {
            TextButton(onClick = { onPreview(config, timbre) }) {
                Text(if (auditioning) tr("试听中…", "Playing…") else tr("试听音色", "Preview"))
            }
            TextButton(onClick = { onSave(config, timbre) }) { Text(tr("保存", "Save")) }
        }
    }
}

private fun android.speech.tts.Voice.displayName(): String =
    name.substringAfterLast('#').ifBlank { name }
