package com.luma.local.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * LumaLocal v0.9.4 设计系统令牌。
 *
 * 约束（见 `v0.9.4-visual-system.md` §11）：
 * - UI 层只允许从 `Luma.*` / `LumaRadius.*` / `LumaSpace.*` / `LumaMotion.*` 取值；
 * - 禁止 `MaterialTheme.colorScheme.*` 取色（`Checkbox/Switch/Slider` 内部除外）；
 * - 圆角只有 5 档，几何是常数而不是手感。
 */

// ---------------------------------------------------------------------------
// 语义色板
// ---------------------------------------------------------------------------

/**
 * 全站唯一取色来源：替代 `MaterialTheme.colorScheme`。
 *
 * @property isDark 当前是否深色主题，静态玻璃/投影分支依赖它。
 */
@Immutable
data class LumaPalette(
    val isDark: Boolean,
    // —— 场景（背景）——
    val sceneTop: Color,
    val sceneBottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val glowTertiary: Color,
    val grainAlpha: Float,
    // —— 文字（唯一 3 档）——
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    // —— 强调 / 语义 ——
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val onDanger: Color,
    // —— 材质 ——
    val cardGlassTop: Color,
    val cardGlassBottom: Color,
    val cardHighlight: Color,
    val cardStroke: Color,
    val rowFill: Color,
    val controlTrack: Color,
    val chromeGlassTop: Color,
    val chromeGlassBottom: Color,
    val divider: Color,
    val scrim: Color,
    val codeBackground: Color,
    val codeHeader: Color,
    val userBubble: Color,
    val userBubbleStroke: Color,
    val readingSurface: Color,
) {
    /** 玻璃折射 shader 的白色 tint 基准（§4.1 数值校准）。 */
    val glassTint: Color get() = if (isDark) Color(0xFF222328) else Color.White

    /** 折射 shader 的 tint 强度：浅色 0.84 / 深色 0.88。 */
    val glassTintOpacity: Float get() = if (isDark) 0.88f else 0.84f

    /** Dock 的 tint 强度：比普通玻璃更透，强调"浮起来"（沿用 v0.9.3 实测值）。 */
    val dockTintOpacity: Float get() = if (isDark) 0.76f else 0.68f
}

/** 浅色色板（§2.6）。 */
val LumaLight = LumaPalette(
    isDark = false,
    sceneTop = Color(0xFFF7F8FC),
    sceneBottom = Color(0xFFEAEDF6),
    glowPrimary = Color(0x4D5B8CFF),
    glowSecondary = Color(0x3D6FD5F2),
    glowTertiary = Color(0x33A9A0FF),
    grainAlpha = 0.036f,
    textPrimary = Color(0xFF14161C),
    textSecondary = Color(0xFF5A5F6B),
    textTertiary = Color(0xFF8A8F9C),
    accent = Color(0xFF0070E8),
    accentSoft = Color(0x1F0070E8),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF0E9E70),
    warning = Color(0xFFB07A14),
    danger = Color(0xFFD33A52),
    onDanger = Color(0xFFFFFFFF),
    cardGlassTop = Color(0xD1FFFFFF),
    cardGlassBottom = Color(0xBDFBFBFE),
    cardHighlight = Color(0xE6FFFFFF),
    cardStroke = Color(0x0F0B1220),
    rowFill = Color(0x0B0B1220),
    controlTrack = Color(0x0E0B1220),
    chromeGlassTop = Color(0xC7FFFFFF),
    chromeGlassBottom = Color(0xB3FBFBFE),
    divider = Color(0x140B1220),
    scrim = Color(0x470B1220),
    codeBackground = Color(0xFFF4F5F9),
    codeHeader = Color(0xFFEDEFF5),
    userBubble = Color(0xFFE6F0FF),
    userBubbleStroke = Color(0x2E0070E8),
    readingSurface = Color(0xFFFFFFFF),
)

/** 深色色板（§2.6）。 */
val LumaDark = LumaPalette(
    isDark = true,
    sceneTop = Color(0xFF05060A),
    sceneBottom = Color(0xFF0B0D13),
    glowPrimary = Color(0x5C2C63FF),
    glowSecondary = Color(0x4712A0C8),
    glowTertiary = Color(0x3D6A47FF),
    grainAlpha = 0.046f,
    textPrimary = Color(0xFFF5F6F8),
    textSecondary = Color(0xFFA9AEB8),
    textTertiary = Color(0xFF71767F),
    accent = Color(0xFF0A84FF),
    accentSoft = Color(0x290A84FF),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF5AD9A8),
    warning = Color(0xFFF4C46A),
    danger = Color(0xFFFF7385),
    onDanger = Color(0xFF2B0A10),
    cardGlassTop = Color(0xF01E2026),
    cardGlassBottom = Color(0xEB17191E),
    cardHighlight = Color(0x24FFFFFF),
    cardStroke = Color(0x17FFFFFF),
    rowFill = Color(0x0DFFFFFF),
    controlTrack = Color(0x12FFFFFF),
    chromeGlassTop = Color(0xE624262C),
    chromeGlassBottom = Color(0xE01A1C21),
    divider = Color(0x12FFFFFF),
    scrim = Color(0x80000000),
    codeBackground = Color(0xFF0D0F15),
    codeHeader = Color(0xFF161922),
    userBubble = Color(0xFF163C68),
    userBubbleStroke = Color(0x00000000),
    readingSurface = Color(0xFF1F2126),
)

val LocalLumaPalette = staticCompositionLocalOf { LumaDark }

// ---------------------------------------------------------------------------
// 字体层级（§2.5）
// ---------------------------------------------------------------------------

/** 全站唯一字号来源；`nameTitle` 是规范中唯一允许的额外字号例外（卡片内人物名）。 */
@Immutable
data class LumaTypes(
    val hero: TextStyle,
    val pageTitle: TextStyle,
    val sectionTitle: TextStyle,
    val cardTitle: TextStyle,
    val rowLabel: TextStyle,
    val body: TextStyle,
    val caption: TextStyle,
    val overline: TextStyle,
    val pill: TextStyle,
    val button: TextStyle,
    val mono: TextStyle,
    val nameTitle: TextStyle,
)

private val LumaSans = FontFamily.SansSerif

val LumaTypeDefaults = LumaTypes(
    hero = TextStyle(
        fontFamily = LumaSans,
        fontSize = 34.sp,
        lineHeight = 41.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-1.0).sp,
    ),
    pageTitle = TextStyle(
        fontFamily = LumaSans,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
    ),
    sectionTitle = TextStyle(
        fontFamily = LumaSans,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    cardTitle = TextStyle(
        fontFamily = LumaSans,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    rowLabel = TextStyle(
        fontFamily = LumaSans,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
    ),
    body = TextStyle(
        fontFamily = LumaSans,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal,
    ),
    caption = TextStyle(
        fontFamily = LumaSans,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal,
    ),
    overline = TextStyle(
        fontFamily = LumaSans,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.3.sp,
    ),
    pill = TextStyle(
        fontFamily = LumaSans,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Medium,
    ),
    button = TextStyle(
        fontFamily = LumaSans,
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
    ),
    mono = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal,
    ),
    nameTitle = TextStyle(
        fontFamily = LumaSans,
        fontSize = 21.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
    ),
)

val LocalLumaType = staticCompositionLocalOf { LumaTypeDefaults }

// ---------------------------------------------------------------------------
// 圆角 / 间距 / 景深 / 动效
// ---------------------------------------------------------------------------

/** 5 档圆角（+ Dock 专用 + 圆形）。新代码出现其它取值视为缺陷。 */
object LumaRadius {
    val xs: Dp = 10.dp
    val sm: Dp = 14.dp
    val md: Dp = 20.dp
    val lg: Dp = 26.dp
    val pill: Dp = 50.dp
    val dock: Dp = 38.dp

    // 语义别名（提前构造，避免每次重组重新分配）
    val card: Shape = RoundedCornerShape(md)
    val heroCard: Shape = RoundedCornerShape(lg)
    val row: Shape = RoundedCornerShape(sm)
    val field: Shape = RoundedCornerShape(sm)
    val iconTile: Shape = RoundedCornerShape(xs)
    val chip: Shape = RoundedCornerShape(pill)
    val dockShape: Shape = RoundedCornerShape(dock)
    val circle: Shape = CircleShape

    /**
     * **发丝线专用**（2dp）：只给 2~5dp 高的进度槽 / 分隔竖条 / 拖拽把手这类"线"用。
     *
     * ⚠️ 它**不属于**圆角阶梯（10 / 14 / 20 / 26 / 38 / 50 那六档保持纯粹）。
     * 不要拿它当"第 7 档圆角"去给按钮、卡片、输入框做小圆角 —— 那种场景用 [xs]。
     * 之所以需要它：这些"线"用 [xs] 会被 Compose 夹成胶囊（半径 > 高度/2 时按半高渲染），
     * 2dp 竖条会变成两端浑圆的胶囊，失去"线"的语义。
     */
    val hairline: Shape = RoundedCornerShape(2.dp)
}

/** 4 的倍数间距尺度 + 固定页面几何。 */
object LumaSpace {
    val xxs: Dp = 2.dp
    val xs: Dp = 4.dp
    val s: Dp = 8.dp
    val m: Dp = 12.dp
    val l: Dp = 16.dp
    val xl: Dp = 20.dp
    val xxl: Dp = 24.dp
    val xxxl: Dp = 32.dp

    /** 页面水平内边距（唯一值）。 */
    val pageH: Dp = 20.dp

    /** 独立页列表底部内边距。 */
    val pageBottom: Dp = 24.dp

    /** 嵌入态/有 Dock 时列表底部让位（再额外叠加系统导航栏安全区）。 */
    val dockClearance: Dp = 82.dp

    val cardPad: Dp = 16.dp
    val cardGap: Dp = 12.dp
    val sectionGap: Dp = 24.dp
    val rowPadH: Dp = 12.dp
    val rowPadV: Dp = 9.dp
    /** Material 3 Small Top App Bar 高度（64dp，充足容纳 48dp 触控按钮）。 */
    val headerH: Dp = 52.dp
    val largeHeaderH: Dp = 100.dp
    /** 带副标题的顶部栏高度（72dp）。 */
    val headerHSub: Dp = 72.dp
    /** Android / Material 3 最小无障碍触控热区 48dp。 */
    val touch: Dp = 48.dp
    /** Material 3 单行列表项最小高度 56dp。 */
    val minRow: Dp = 48.dp
}

/** 景深：深色主题不使用黑色投影，层级由明度差 + 内描边承担。 */
object LumaElevation {
    val inline: Dp = 0.dp
    val card: Dp = 10.dp
    val floating: Dp = 22.dp

    /** 卡片投影色（浅色；深色为 0 高度，实际不绘制）。 */
    val cardAmbientDark: Color = Color(0x0F0B1220)
    val cardSpotDark: Color = Color(0x1A0B1220)

    /** 悬浮层投影色（浅色）。 */
    val floatingAmbientLight: Color = Color(0x140B1220)
    val floatingSpotLight: Color = Color(0x240B1220)

    /** 悬浮层投影色（深色）。 */
    val floatingAmbientDark: Color = Color(0x33000000)
    val floatingSpotDark: Color = Color(0x4D000000)
}

/** 动效令牌：4 档时长 + 3 条曲线。 */
object LumaMotion {
    const val fast = 120
    const val base = 180
    const val slow = 240
    const val slower = 320

    /** 通用（快入慢出）。 */
    val standard = CubicBezierEasing(0.20f, 0.00f, 0.00f, 1.00f)

    /** 进入（位移 + 淡入）。 */
    val decelerate = CubicBezierEasing(0.05f, 0.70f, 0.10f, 1.00f)

    /** 退出。 */
    val accelerate = CubicBezierEasing(0.30f, 0.00f, 0.80f, 0.15f)

    /** 仅按压使用的弹簧。 */
    fun <T> press() = spring<T>(dampingRatio = 0.55f, stiffness = 420f)

    /** 稳定收敛用的弹簧。 */
    fun <T> settle() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 380f,
    )
}

// ---------------------------------------------------------------------------
// 访问器
// ---------------------------------------------------------------------------

/**
 * Android 没有独立的“减少动态效果”开关；`Animator duration scale = 0` 是系统级的等价设置。
 * 读一次并缓存，避免每个 Composable 帧都去查 Settings。无限动画在调用点降级为静态状态，
 * 有限转场仍由 Compose 的 MotionDurationScale 自动收敛。
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/** 设计系统入口：`Luma.colors.textPrimary` / `Luma.type.pageTitle`。 */
object Luma {
    val colors: LumaPalette
        @Composable @ReadOnlyComposable get() = LocalLumaPalette.current

    val type: LumaTypes
        @Composable @ReadOnlyComposable get() = LocalLumaType.current
}
