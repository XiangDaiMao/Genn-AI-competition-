package com.luma.local.domain

import com.luma.local.util.AppLanguage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/** 4 种强调色（与 iOS `LumaTheme.swift` 的 `AccentTint` 逐项对齐）。 */
enum class AccentTint(
    val id: String,
    private val titleZh: String,
    private val titleEn: String,
    val lightHex: Long,
    val darkHex: Long,
) {
    BLUE("blue", "海蓝", "Ocean Blue", 0xFF0070E8L, 0xFF4BA3FFL),
    PURPLE("purple", "暮紫", "Dusk Purple", 0xFF7B4AE2L, 0xFFB08EFFL),
    TEAL("teal", "青碧", "Jade Teal", 0xFF0E8F7AL, 0xFF4BD4BBL),
    ORANGE("orange", "暖橙", "Warm Orange", 0xFFD96B16L, 0xFFFF9E52L),
    ;

    val title: String get() = AppLanguage.tr(titleZh, titleEn)

    companion object {
        fun fromId(raw: String?): AccentTint =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) } ?: BLUE
    }
}

/**
 * 聊天背景色板：基色上下渐变 + 三团柔光（颜色 + 透明度）。
 *
 * 字段与 iOS `LumaBackdrop.Palette` 一一对应，色值逐项取自
 * `ios/LumaLocal/Theme/LumaBackdrop.swift` 与 `ios/LumaLocal/UI/Chat/ChatWallpaperViews.swift`，
 * 用于保证双端同一壁纸预设视觉一致。ARGB 均为 0xAARRGGBB。
 */
data class WallpaperPalette(
    val baseTop: Long,
    val baseBottom: Long,
    val glows: List<Long>,
    val glowOpacity: List<Double>,
) {
    init {
        require(glows.size == glowOpacity.size) { "glows 与 glowOpacity 数量必须一致" }
    }

    companion object {
        /** iOS `LumaBackdrop.Palette.luma`：Luma 晨光（默认背景）。 */
        fun luma(dark: Boolean): WallpaperPalette = if (dark) {
            WallpaperPalette(0xFF05060A, 0xFF0B0D13,
                listOf(0xFF6A47FF, 0xFF12A0C8, 0xFF2C63FF), listOf(0.24, 0.28, 0.36))
        } else {
            WallpaperPalette(0xFFF7F8FC, 0xFFEAEDF6,
                listOf(0xFFA9A0FF, 0xFF6FD5F2, 0xFF5B8CFF), listOf(0.20, 0.24, 0.30))
        }
    }
}

/** 7 种聊天背景预设（与 iOS `ChatAppearance.swift` 的 `ChatWallpaperStyle` 逐项对齐）。 */
enum class ChatWallpaperStyle(val id: String, private val titleZh: String, private val titleEn: String) {
    LUMA("luma", "Luma 晨光", "Luma Dawn"),
    CLASSIC("classic", "经典纯色", "Classic"),
    DUSK("dusk", "暮紫", "Dusk"),
    OCEAN("ocean", "深海", "Ocean"),
    SUNSET("sunset", "落日", "Sunset"),
    MEADOW("meadow", "青草", "Meadow"),
    GRAPHITE("graphite", "石墨", "Graphite"),
    ;

    val title: String get() = AppLanguage.tr(titleZh, titleEn)

    /**
     * 与 iOS `ChatWallpaperViews.swift` 的 `palette(dark:)` 逐项对齐的色板。
     * LUMA / CLASSIC 都走系统 Luma 背景色板（iOS 侧 classic 为 `.systemBackground`，
     * 但为双端视觉统一，这里与 iOS 默认 LumaBackdrop 保持一致）。
     */
    fun palette(dark: Boolean): WallpaperPalette = when (this) {
        LUMA, CLASSIC -> WallpaperPalette.luma(dark)
        DUSK -> if (dark) {
            WallpaperPalette(0xFF0B0612, 0xFF130A1C,
                listOf(0xFFB0398F, 0xFF6A3CFF, 0xFF8E2DE2), listOf(0.30, 0.30, 0.34))
        } else {
            WallpaperPalette(0xFFFBF6FD, 0xFFF1E8F8,
                listOf(0xFFF6A5D8, 0xFFB9A3FF, 0xFFD59BFF), listOf(0.30, 0.28, 0.30))
        }
        OCEAN -> if (dark) {
            WallpaperPalette(0xFF02080F, 0xFF041220,
                listOf(0xFF0077B6, 0xFF00B4D8, 0xFF0353A4), listOf(0.34, 0.30, 0.38))
        } else {
            WallpaperPalette(0xFFF2F9FD, 0xFFE1F1FA,
                listOf(0xFF7CC6FE, 0xFF8EE3EF, 0xFF5AA9E6), listOf(0.28, 0.30, 0.28))
        }
        SUNSET -> if (dark) {
            WallpaperPalette(0xFF120806, 0xFF1A0B0A,
                listOf(0xFFE85D04, 0xFFD00060, 0xFFF48C06), listOf(0.26, 0.24, 0.28))
        } else {
            WallpaperPalette(0xFFFFF8F3, 0xFFFDEDE6,
                listOf(0xFFFFB38A, 0xFFFF8FAB, 0xFFFFD6A5), listOf(0.34, 0.26, 0.40))
        }
        MEADOW -> if (dark) {
            WallpaperPalette(0xFF040B07, 0xFF07130D,
                listOf(0xFF2D9C6A, 0xFF00A6A6, 0xFF52B788), listOf(0.26, 0.24, 0.30))
        } else {
            WallpaperPalette(0xFFF5FBF7, 0xFFE6F4EC,
                listOf(0xFF95D5B2, 0xFF8FE3D6, 0xFFB7E4C7), listOf(0.34, 0.28, 0.40))
        }
        GRAPHITE -> if (dark) {
            WallpaperPalette(0xFF0A0A0B, 0xFF121214,
                listOf(0xFF3A3A40, 0xFF2C2C30, 0xFF505058), listOf(0.40, 0.40, 0.40))
        } else {
            WallpaperPalette(0xFFF6F6F7, 0xFFE9E9EC,
                listOf(0xFFC7C7CC, 0xFFD8D8DC, 0xFFB8B8BE), listOf(0.40, 0.40, 0.40))
        }
    }

    companion object {
        fun fromId(raw: String?): ChatWallpaperStyle =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) } ?: LUMA
    }
}

// ---------------------------------------------------------------------------
// 自定义地点卡片（对齐 iOS LocationCardPolicy）
// ---------------------------------------------------------------------------

data class LocationCardPayload(
    val name: String,
    val note: String? = null,
    val worldTitle: String? = null,
    val sourceLabel: String = "自定义位置",
)

object LocationCardPolicy {
    const val MAX_NAME_LENGTH = 60
    const val MAX_NOTE_LENGTH = 240

    fun sanitized(name: String, note: String?, worldTitle: String?): LocationCardPayload? {
        val cleanName = name.trim().take(MAX_NAME_LENGTH)
        if (cleanName.isEmpty()) return null
        val cleanNote = note?.trim()?.take(MAX_NOTE_LENGTH)?.takeIf { it.isNotEmpty() }
        val cleanWorld = worldTitle?.trim()?.take(50)?.takeIf { it.isNotEmpty() }
        return LocationCardPayload(
            name = cleanName,
            note = cleanNote,
            worldTitle = cleanWorld,
        )
    }

    fun messageText(payload: LocationCardPayload): String {
        val sb = StringBuilder("[位置] ").append(payload.name)
        if (!payload.worldTitle.isNullOrBlank()) {
            sb.append("（世界观：").append(payload.worldTitle).append("）")
        }
        if (!payload.note.isNullOrBlank()) {
            sb.append("：").append(payload.note)
        }
        return sb.toString()
    }

    fun promptGuidance(payload: LocationCardPayload): String {
        val sb = StringBuilder("用户刚刚发送了一张位置卡片：地点「${payload.name}」")
        if (!payload.worldTitle.isNullOrBlank()) {
            sb.append("（所属世界观：${payload.worldTitle}）")
        }
        if (!payload.note.isNullOrBlank()) {
            sb.append("，补充说明：${payload.note}")
        }
        sb.append("。请结合你的角色设定与世界观自然回应（是否来过这里、此地的情况或接下来的剧情）；若地点属于虚构或未提供精确坐标，绝对不要编造真实经纬度或伪造现实地图精度。")
        return sb.toString()
    }
}

// ---------------------------------------------------------------------------
// 思维连接（限定轮次短期念头引导，对齐 iOS ThoughtLinkPolicy）
// ---------------------------------------------------------------------------

data class ThoughtLinkState(
    val idea: String,
    val remainingTurns: Int,
    val totalTurns: Int,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val isActive: Boolean get() = remainingTurns > 0 && idea.isNotBlank()
}

object ThoughtLinkPolicy {
    const val MAX_IDEA_LENGTH = 200
    const val MIN_TURNS = 1
    const val MAX_TURNS = 10
    const val DEFAULT_TURNS = 3

    fun clampedTurns(turns: Int): Int = turns.coerceIn(MIN_TURNS, MAX_TURNS)

    fun create(idea: String, turns: Int, now: Long = System.currentTimeMillis()): ThoughtLinkState? {
        val trimmed = idea.trim().take(MAX_IDEA_LENGTH)
        if (trimmed.isEmpty()) return null
        val clamped = clampedTurns(turns)
        return ThoughtLinkState(idea = trimmed, remainingTurns = clamped, totalTurns = clamped, updatedAt = now)
    }

    fun decrementAfterCompletedTurn(state: ThoughtLinkState?): ThoughtLinkState? {
        val current = state?.takeIf { it.isActive } ?: return null
        val next = current.copy(remainingTurns = current.remainingTurns - 1)
        return next.takeIf { it.remainingTurns > 0 }
    }

    fun promptBlock(state: ThoughtLinkState?): String? {
        val active = state?.takeIf { it.isActive } ?: return null
        return "\n\n# 思维连接（临时短期引导，剩余 ${active.remainingTurns} 轮）\n" +
            "用户为接下来的回复设定了一个短期念头线索：「${active.idea}」\n" +
            "请在不违背你的核心人设、世界观、用户最新明确表达与事实原则的前提下，自然地围绕该线索回应；" +
            "不要机械复读原句，也不要将其当作对角色设定的永久修改。"
    }

    fun encodeMap(map: Map<Long, ThoughtLinkState>): String {
        val active = map.filterValues { it.isActive }
        val objects = active.entries.associate { (convId, state) ->
            convId.toString() to LumaJson.encodeObject(
                "idea" to state.idea,
                "remainingTurns" to state.remainingTurns,
                "totalTurns" to state.totalTurns,
                "updatedAt" to state.updatedAt,
            )
        }
        return LumaJson.encodeRawObject(objects)
    }

    fun decodeMap(raw: String?): Map<Long, ThoughtLinkState> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            LumaJson.decodeObject(raw).entries.mapNotNull { (key, value) ->
                val convId = key.toLongOrNull() ?: return@mapNotNull null
                val obj = value as? Map<*, *> ?: return@mapNotNull null
                val idea = LumaJson.string(obj["idea"]).trim()
                val remaining = LumaJson.int(obj["remainingTurns"], 0)
                val total = LumaJson.int(obj["totalTurns"], remaining)
                if (idea.isNotEmpty() && remaining > 0) {
                    convId to ThoughtLinkState(idea, remaining, total.coerceAtLeast(remaining), LumaJson.long(obj["updatedAt"], 0L))
                } else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }
}

// ---------------------------------------------------------------------------
// 续火花与脑控续火花（对齐 iOS SparkPolicy）
// ---------------------------------------------------------------------------

data class SparkTheme(val emoji: String, val title: String, val prompt: String)

data class ConversationSparkState(
    val streakDays: Int = 0,
    val lastSparkDayKey: String? = null,
    val totalSparks: Int = 0,
)

object SparkPolicy {
    val defaultThemes: List<SparkTheme>
        get() = listOf(
            SparkTheme(
                "✨",
                AppLanguage.tr("今日心情火花", "Mood Spark"),
                AppLanguage.tr("分享一句今天的小心情或眼前瞬间", "Share a quick mood or moment from today"),
            ),
            SparkTheme(
                "🌙",
                AppLanguage.tr("夜聊暗号", "Late-Night Cue"),
                AppLanguage.tr("交换一个今晚想聊的小话题", "Trade a cozy topic to talk about tonight"),
            ),
            SparkTheme(
                "☕️",
                AppLanguage.tr("日常问候", "Daily Check-In"),
                AppLanguage.tr("递上一杯热饮，问候对方此刻在做什么", "Offer a warm drink and ask what they're up to"),
            ),
            SparkTheme(
                "🎲",
                AppLanguage.tr("随机默契", "Random Spark"),
                AppLanguage.tr("用一句突发奇想开启今天的默契互动", "Kick off today's chat with a spontaneous thought"),
            ),
        )

    // dayKey 可能在任意协程线程调用；缓存格式化器与 Date，避免每次构造。
    private val dayKeyFormat = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    private val dayKeyDate = ThreadLocal.withInitial { Date() }

    fun dayKey(millis: Long = System.currentTimeMillis()): String {
        val date = dayKeyDate.get()!!
        date.time = millis
        return dayKeyFormat.get()!!.format(date)
    }

    private fun yesterdayKey(millis: Long): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = millis
            add(Calendar.DAY_OF_YEAR, -1)
        }
        return dayKey(cal.timeInMillis)
    }

    fun hasSparkedToday(state: ConversationSparkState?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val last = state?.lastSparkDayKey ?: return false
        return last == dayKey(nowMillis)
    }

    /** 连续天数规则：同日不重复累加；连续次日 +1；断天重置为 1；系统时间回拨不异常倒扣或暴涨。 */
    fun previewNextStreak(state: ConversationSparkState?, nowMillis: Long = System.currentTimeMillis()): Int {
        val current = (state?.streakDays ?: 0).coerceAtLeast(0)
        val today = dayKey(nowMillis)
        val last = state?.lastSparkDayKey?.takeIf { it.isNotBlank() } ?: return 1
        return when {
            last == today -> current.coerceAtLeast(1)
            last == yesterdayKey(nowMillis) -> current + 1
            last > today -> current.coerceAtLeast(1)
            else -> 1
        }
    }

    fun recordCompletedSpark(
        state: ConversationSparkState?,
        nowMillis: Long = System.currentTimeMillis(),
    ): ConversationSparkState {
        val base = state ?: ConversationSparkState()
        val today = dayKey(nowMillis)
        val nextStreak = if (base.lastSparkDayKey != today) previewNextStreak(base, nowMillis) else base.streakDays.coerceAtLeast(1)
        return ConversationSparkState(
            streakDays = nextStreak,
            lastSparkDayKey = today,
            totalSparks = base.totalSparks + 1,
        )
    }

    fun userMessageText(title: String, theme: String, thoughtPrompt: String?, streakDays: Int): String {
        val cleanThought = thoughtPrompt?.trim().orEmpty()
        return if (cleanThought.isEmpty()) {
            "[火花 · 第${streakDays}天] $title：$theme"
        } else {
            "[脑控火花 · 第${streakDays}天] $title（$theme）｜念头：$cleanThought"
        }
    }

    fun encodeMap(map: Map<Long, ConversationSparkState>): String {
        val objects = map.entries.associate { (convId, state) ->
            val fields = mutableListOf<Pair<String, Any>>("streakDays" to state.streakDays)
            state.lastSparkDayKey?.let { fields.add("lastSparkDayKey" to it) }
            fields.add("totalSparks" to state.totalSparks)
            convId.toString() to LumaJson.encodeObject(*fields.toTypedArray())
        }
        return LumaJson.encodeRawObject(objects)
    }

    fun decodeMap(raw: String?): Map<Long, ConversationSparkState> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            LumaJson.decodeObject(raw).entries.mapNotNull { (key, value) ->
                val convId = key.toLongOrNull() ?: return@mapNotNull null
                val obj = value as? Map<*, *> ?: return@mapNotNull null
                convId to ConversationSparkState(
                    streakDays = LumaJson.int(obj["streakDays"], 0),
                    lastSparkDayKey = LumaJson.string(obj["lastSparkDayKey"]).takeIf { it.isNotBlank() },
                    totalSparks = LumaJson.int(obj["totalSparks"], 0),
                )
            }.toMap()
        }.getOrDefault(emptyMap())
    }
}

// ---------------------------------------------------------------------------
// 本地模型 Token 用量统计（对齐 iOS LocalTokenUsage.swift）
// ---------------------------------------------------------------------------

data class LocalTokenUsageStats(
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val turns: Int = 0,
    val lastTurnInput: Int = 0,
    val lastTurnOutput: Int = 0,
    val updatedAt: Long = 0L,
) {
    val totalTokens: Long get() = (inputTokens + outputTokens).coerceAtLeast(0L)
}

object LocalTokenEstimator {
    /** 与 iOS `LocalTokenEstimator.estimateTokens` 保持一致的字符权重估算。 */
    fun estimateTokens(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        var units = 0.0
        trimmed.codePoints().forEach { cp ->
            units += when {
                Character.isIdeographic(cp) || cp in 0x3000..0x9FFF || cp in 0xAC00..0xD7AF -> 1.15
                Character.isWhitespace(cp) -> 0.15
                else -> 0.35
            }
        }
        return ceil(units).toInt().coerceAtLeast(1)
    }

    fun encode(stats: LocalTokenUsageStats): String = LumaJson.encodeObject(
        "inputTokens" to stats.inputTokens,
        "outputTokens" to stats.outputTokens,
        "turns" to stats.turns,
        "lastTurnInput" to stats.lastTurnInput,
        "lastTurnOutput" to stats.lastTurnOutput,
        "updatedAt" to stats.updatedAt,
    )

    fun decode(raw: String?): LocalTokenUsageStats {
        if (raw.isNullOrBlank()) return LocalTokenUsageStats()
        return runCatching {
            val o = LumaJson.decodeObject(raw)
            LocalTokenUsageStats(
                inputTokens = LumaJson.long(o["inputTokens"], 0L).coerceAtLeast(0L),
                outputTokens = LumaJson.long(o["outputTokens"], 0L).coerceAtLeast(0L),
                turns = LumaJson.int(o["turns"], 0).coerceAtLeast(0),
                lastTurnInput = LumaJson.int(o["lastTurnInput"], 0).coerceAtLeast(0),
                lastTurnOutput = LumaJson.int(o["lastTurnOutput"], 0).coerceAtLeast(0),
                updatedAt = LumaJson.long(o["updatedAt"], 0L),
            )
        }.getOrDefault(LocalTokenUsageStats())
    }
}

/**
 * 纯 Kotlin 的极简 JSON 编解码，输出标准 JSON（与 org.json / iOS JSONSerialization 互通）。
 *
 * 之所以不直接用 org.json：它在本地 JVM 单元测试里是 android.jar 的未实现 stub，
 * 一调用就抛 RuntimeException，而这些领域对象的往返必须能在纯 JVM 单测里验证。
 */
internal object LumaJson {
    /** 编码一组键值对为一个 JSON 对象字符串。值支持 String / Number / Boolean / null / Map / List。 */
    fun encodeObject(vararg fields: Pair<String, Any?>): String =
        encodeObject(fields.toMap())

    /** 把 value 已经是 JSON 片段字符串的对象组装成外层对象，避免二次转义（用于嵌套对象）。 */
    fun encodeRawObject(rawValues: Map<String, String>): String =
        rawValues.entries.joinToString(prefix = "{", postfix = "}") { (k, v) -> "${quote(k)}:$v" }

    /** 把一组已经是 JSON 片段字符串的元素组装成数组。 */
    fun encodeRawArray(rawValues: List<String>): String =
        rawValues.joinToString(prefix = "[", postfix = "]")

    fun encodeObject(map: Map<String, Any?>): String =
        map.entries.joinToString(prefix = "{", postfix = "}") { (k, v) -> "${quote(k)}:${encodeValue(v)}" }

    private fun encodeValue(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean -> value.toString()
        is Number -> value.toString()
        is Map<*, *> -> encodeObject(value.entries.associate { it.key.toString() to it.value })
        is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]") { encodeValue(it) }
        else -> quote(value.toString())
    }

    private fun quote(raw: String): String = buildString(raw.length + 2) {
        append('"')
        for (ch in raw) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
        }
        append('"')
    }

    /** 解析一个 JSON 对象；任何异常或顶层非对象都返回空 Map，交给调用方按缺省值处理。 */
    fun decodeObject(raw: String): Map<String, Any?> =
        runCatching { Parser(raw).parseObject() }.getOrDefault(emptyMap<String, Any?>())

    /** 解析一个 JSON 数组；任何异常或顶层非数组都返回空 List。 */
    fun decodeArray(raw: String): List<Any?> =
        runCatching { Parser(raw).parseArray() }.getOrDefault(emptyList<Any?>())

    fun string(value: Any?, default: String = ""): String = (value as? String) ?: default
    fun int(value: Any?, default: Int = 0): Int = (value as? Number)?.toInt() ?: default
    fun long(value: Any?, default: Long = 0L): Long = (value as? Number)?.toLong() ?: default

    private class Parser(private val src: String) {
        private var pos = 0

        fun parseObject(): Map<String, Any?> {
            skipWs()
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') { pos++; return result }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                result[key] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> { pos++; break }
                    else -> error("expected ',' or '}' at $pos")
                }
            }
            return result
        }

        private fun parseValue(): Any? {
            skipWs()
            return when (peek()) {
                '"' -> parseString()
                '{' -> parseObject()
                '[' -> parseArray()
                't' -> { consume("true"); true }
                'f' -> { consume("false"); false }
                'n' -> { consume("null"); null }
                else -> parseNumber()
            }
        }

        fun parseArray(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') { pos++; return result }
            while (true) {
                result.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> { pos++; break }
                    else -> error("expected ',' or ']' at $pos")
                }
            }
            return result
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == '"') return sb.toString()
                if (ch != '\\') { sb.append(ch); continue }
                if (pos >= src.length) break
                when (val esc = src[pos++]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> {
                        val hex = src.substring(pos, pos + 4)
                        pos += 4
                        sb.append(hex.toInt(16).toChar())
                    }
                    else -> sb.append(esc)
                }
            }
            error("unterminated string")
        }

        private fun parseNumber(): Any? {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.' || src[pos] == 'e' || src[pos] == 'E' || src[pos] == '+' || src[pos] == '-')) pos++
            val token = src.substring(start, pos)
            if (token.isEmpty() || token == "-") error("invalid number at $start")
            return if (token.contains('.') || token.contains('e') || token.contains('E')) {
                token.toDoubleOrNull() ?: error("invalid number $token")
            } else {
                token.toLongOrNull() ?: token.toDoubleOrNull() ?: error("invalid number $token")
            }
        }

        private fun skipWs() { while (pos < src.length && src[pos].isWhitespace()) pos++ }
        private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'
        private fun expect(ch: Char) { if (peek() != ch) error("expected '$ch' at $pos"); pos++ }
        private fun consume(literal: String) {
            if (!src.startsWith(literal, pos)) error("expected '$literal' at $pos")
            pos += literal.length
        }
    }
}
