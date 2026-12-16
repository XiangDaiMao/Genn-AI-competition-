package com.luma.local.domain

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * 聊天界面头像与气泡显示样式（与 iOS `ChatAvatarStyle` 逐项对齐）。
 */
enum class ChatAvatarStyle(
    val id: String,
    val title: String,
    val subtitle: String,
) {
    WECHAT("wechat", "微信风格", "双侧 44dp 圆角大方头像，经典微信气泡"),
    CLASSIC("classic", "经典大头像", "顶栏 iMessage 悬浮大头像 + 侧边 42dp 圆形大头像"),
    COMPACT("compact", "极简 iMessage", "顶栏 iMessage 悬浮大头像，消息流纯净无侧边头像");

    companion object {
        fun fromId(raw: String?): ChatAvatarStyle =
            entries.firstOrNull { it.id == raw } ?: WECHAT
    }
}

/**
 * 角色通话音色气质预设（与 iOS `VoiceTimbrePreset` 逐项对齐）。
 */
enum class VoiceTimbrePreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultRate: Float,
    val defaultPitch: Float,
    val genderHint: String,
) {
    AUTO("auto", "默认自然", "跟随系统优选清晰人声", 1.00f, 1.00f, ""),
    GENTLE_FEMALE("gentleFemale", "温柔女声", "柔和亲切，略偏暖调", 0.95f, 1.07f, "female"),
    BRIGHT_GIRL("brightGirl", "清亮少女", "轻快活泼，高音清透", 1.06f, 1.24f, "female"),
    MATURE_FEMALE("matureFemale", "知性御姐", "从容低柔，气场沉静", 0.92f, 0.89f, "female"),
    CLEAR_YOUTH("clearYouth", "清朗少年", "明亮清爽，自然干净", 1.04f, 1.08f, "male"),
    STEADY_MALE("steadyMale", "沉稳男声", "厚实平稳，低音克制", 0.93f, 0.86f, "male"),
    DEEP_MALE("deepMale", "低沉磁性", "缓慢低沉，富有磁性", 0.88f, 0.74f, "male");

    companion object {
        fun fromId(raw: String?): VoiceTimbrePreset =
            entries.firstOrNull { it.id == raw } ?: AUTO
    }
}

/**
 * 角色专属语音音色扩展配置：记录角色预设与可选自定义 `/v1/audio/speech` 高拟真音色。
 */
data class RoleVoiceTimbreProfile(
    val mode: String = MODE_ON_DEVICE,
    val presetId: String = VoiceTimbrePreset.AUTO.id,
    val customEndpoint: String = "",
    val customApiKey: String = "",
    val customModel: String = "",
    val customVoice: String = "",
    val sampleLine: String = "",
) {
    val preset: VoiceTimbrePreset get() = VoiceTimbrePreset.fromId(presetId)
    val isCustomApiMode: Boolean get() = mode == MODE_CUSTOM_API

    fun resolvedSpeechUrl(): String? {
        val raw = customEndpoint.trim()
        if (raw.isEmpty()) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if ((scheme != "https" && scheme != "http") || uri.host.isNullOrBlank()) return null
        val path = uri.path.orEmpty().lowercase()
        val trimmed = raw.trimEnd('/')
        return when {
            path.endsWith("/audio/speech") || path.endsWith("/speech") || path.endsWith("/tts") -> raw
            path.isEmpty() || path == "/" -> "$trimmed/v1/audio/speech"
            path.endsWith("/v1") || path.endsWith("/v1/") -> "$trimmed/audio/speech"
            else -> raw
        }
    }

    fun isCustomApiReady(): Boolean =
        isCustomApiMode && resolvedSpeechUrl() != null && customVoice.trim().isNotEmpty()

    fun summaryLabel(rate: Float = 1.0f, pitch: Float = 1.0f): String {
        if (isCustomApiMode) {
            val v = customVoice.trim()
            return if (v.isNotEmpty()) {
                "自定义音色 · ${v.substringAfterLast(':')}"
            } else {
                "自定义音色（待配置）"
            }
        }
        return if (preset == VoiceTimbrePreset.AUTO && kotlin.math.abs(pitch - 1.0f) < 0.02f && kotlin.math.abs(rate - 1.0f) < 0.02f) {
            "默认自然"
        } else {
            "${preset.title} · 音调 ${"%.2f".format(pitch)}×"
        }
    }

    fun toJson(): String = LumaJson.encodeObject(
        "mode" to mode,
        "presetId" to presetId,
        "customEndpoint" to customEndpoint.trim(),
        "customApiKey" to customApiKey.trim(),
        "customModel" to customModel.trim(),
        "customVoice" to customVoice.trim(),
        "sampleLine" to sampleLine.trim(),
    )

    companion object {
        const val MODE_ON_DEVICE = "onDevice"
        const val MODE_CUSTOM_API = "customAPI"

        fun clampRate(rate: Float): Float = if (rate.isFinite()) rate.coerceIn(0.70f, 1.40f) else 1.0f
        fun clampPitch(pitch: Float): Float = if (pitch.isFinite()) pitch.coerceIn(0.60f, 1.50f) else 1.0f

        fun fromJson(raw: String?): RoleVoiceTimbreProfile {
            if (raw.isNullOrBlank()) return RoleVoiceTimbreProfile()
            return runCatching {
                val obj = LumaJson.decodeObject(raw)
                val modeRaw = LumaJson.string(obj["mode"]).ifBlank { MODE_ON_DEVICE }
                RoleVoiceTimbreProfile(
                    mode = if (modeRaw == MODE_CUSTOM_API) MODE_CUSTOM_API else MODE_ON_DEVICE,
                    presetId = VoiceTimbrePreset.fromId(LumaJson.string(obj["presetId"])).id,
                    customEndpoint = LumaJson.string(obj["customEndpoint"]).trim(),
                    customApiKey = LumaJson.string(obj["customApiKey"]).trim(),
                    customModel = LumaJson.string(obj["customModel"]).trim(),
                    customVoice = LumaJson.string(obj["customVoice"]).trim(),
                    sampleLine = LumaJson.string(obj["sampleLine"]).trim(),
                )
            }.getOrDefault(RoleVoiceTimbreProfile())
        }
    }
}

/**
 * 轻量本地偏好存储：保存全局聊天头像样式（含响应式 Flow）与各角色音色扩展档案。
 */
object RoleVoiceTimbreStore {
    private const val PREFS_NAME = "luma_voice_and_avatar_prefs"
    private const val KEY_AVATAR_STYLE = "chat_avatar_style"
    private const val KEY_ROLE_TIMBRE_PREFIX = "role_timbre_"

    private val _avatarStyle = MutableStateFlow(ChatAvatarStyle.WECHAT)
    @Volatile
    private var avatarLoaded = false

    fun observeAvatarStyle(context: Context): StateFlow<ChatAvatarStyle> {
        if (!avatarLoaded) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _avatarStyle.value = ChatAvatarStyle.fromId(prefs.getString(KEY_AVATAR_STYLE, null))
            avatarLoaded = true
        }
        return _avatarStyle.asStateFlow()
    }

    fun setAvatarStyle(context: Context, style: ChatAvatarStyle) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_AVATAR_STYLE, style.id).apply()
        avatarLoaded = true
        _avatarStyle.value = style
    }

    fun loadRoleTimbre(context: Context, roleId: Long): RoleVoiceTimbreProfile {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return RoleVoiceTimbreProfile.fromJson(prefs.getString("$KEY_ROLE_TIMBRE_PREFIX$roleId", null))
    }

    fun saveRoleTimbre(context: Context, roleId: Long, profile: RoleVoiceTimbreProfile) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString("$KEY_ROLE_TIMBRE_PREFIX$roleId", profile.toJson()).apply()
    }
}

/**
 * 兼容 OpenAI `/v1/audio/speech` 的云端/自建高拟真音色客户端（硅基流动 CosyVoice2、Fish Audio 等）。
 */
object CustomSpeechApiClient {
    suspend fun synthesize(
        text: String,
        profile: RoleVoiceTimbreProfile,
        speed: Float,
    ): ByteArray = withContext(Dispatchers.IO) {
        val endpoint = profile.resolvedSpeechUrl()
            ?: throw IllegalArgumentException("请填写有效的语音合成接口地址。")
        val voice = profile.customVoice.trim()
        if (voice.isEmpty()) throw IllegalArgumentException("请填写音色 ID 或克隆音色名。")

        val payload = LumaJson.encodeObject(
            "model" to profile.customModel.trim().ifEmpty { "tts-1" },
            "input" to text,
            "voice" to voice,
            "response_format" to "mp3",
            "speed" to RoleVoiceTimbreProfile.clampRate(speed).toDouble(),
        )

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 25_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (profile.customApiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${profile.customApiKey.trim()}")
            }
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = runCatching {
                    conn.errorStream?.bufferedReader()?.readText()?.trim()?.take(200)
                }.getOrNull().orEmpty()
                throw IOException(
                    if (errBody.isNotEmpty()) "语音接口错误（HTTP $code）：$errBody"
                    else "语音接口返回错误（HTTP $code）"
                )
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size <= 64) throw IOException("语音接口未返回有效音频数据。")
            bytes
        } finally {
            conn.disconnect()
        }
    }
}
