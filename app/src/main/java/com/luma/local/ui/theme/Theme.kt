package com.luma.local.ui.theme

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext

/**
 * 迁移期兼容层：所有字段重指向 [LumaPalette]，行为与 v0.9.3 语义一致。
 *
 * 新代码一律使用 `Luma.colors.*`；这里只为尚未迁移的调用点保留编译期兼容。
 */
@Immutable
data class LumaExtraColors(
    val accentStart: Color,
    val accentEnd: Color,
    val accentSoft: Color,
    val userBubble: Color,
    val userBubbleBorder: Color,
    val glassFillTop: Color,
    val glassFillBottom: Color,
    val glassStroke: Color,
    val codeBackground: Color,
    val codeHeader: Color,
    val glowA: Color,
    val glowB: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val pageGradientTop: Color,
    val pageGradientBottom: Color,
)

/** 把新色板投影到旧字段，保证 108 处历史引用同步换色。 */
private fun LumaPalette.toExtra(): LumaExtraColors = LumaExtraColors(
    accentStart = accent,
    accentEnd = accent,
    accentSoft = accentSoft,
    userBubble = userBubble,
    userBubbleBorder = userBubbleStroke,
    glassFillTop = cardGlassTop,
    glassFillBottom = cardGlassBottom,
    glassStroke = cardStroke,
    codeBackground = codeBackground,
    codeHeader = codeHeader,
    glowA = glowPrimary,
    glowB = glowSecondary,
    success = success,
    warning = warning,
    danger = danger,
    pageGradientTop = sceneTop,
    pageGradientBottom = sceneBottom,
)

private val DarkExtra = LumaDark.toExtra()
private val LightExtra = LumaLight.toExtra()

@Deprecated("Use Luma.colors instead", ReplaceWith("Luma.colors"))
val LocalLumaColors = staticCompositionLocalOf { DarkExtra }

private val DarkScheme = darkColorScheme(
    primary = AccentStart,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF12365A),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = AccentEnd,
    onSecondary = Color.White,
    background = LumaDark.sceneTop,
    onBackground = LumaDark.textPrimary,
    surface = LumaDark.readingSurface,
    onSurface = LumaDark.textPrimary,
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = LumaDark.textSecondary,
    outline = Color(0xFF48484A),
    outlineVariant = LumaDark.divider,
    error = LumaDark.danger,
    onError = LumaDark.onDanger,
)

private val LightScheme = lightColorScheme(
    primary = LumaLight.accent,
    onPrimary = LumaLight.onAccent,
    primaryContainer = Color(0xFFE2EEFF),
    onPrimaryContainer = Color(0xFF003063),
    secondary = LumaLight.accent,
    onSecondary = LumaLight.onAccent,
    background = LumaLight.sceneTop,
    onBackground = LumaLight.textPrimary,
    surface = LumaLight.readingSurface,
    onSurface = LumaLight.textPrimary,
    surfaceVariant = Color(0xFFF2F2F7),
    onSurfaceVariant = LumaLight.textSecondary,
    outline = Color(0xFFC6C6C8),
    outlineVariant = LumaLight.divider,
    error = LumaLight.danger,
    onError = LumaLight.onDanger,
)

/**
 * 深色主题下强调色的**最低感知亮度**门槛（`Color.luminance()`，线性 sRGB，值域 0..1）。
 *
 * 为什么需要：Material You 在深色主题里返回的 `primary` 常常是**低明度饱和色**
 * （本机壁纸派生出近 `#1B3A5C` 的深蓝，实测 luminance ≈ 0.05）。直接把它当强调色压在
 * `sceneTop`（`#05060A`）上，对比度不足到读不出来。v0.9.4 实测三处症状：
 * 首页左上 `Roles` 链接、首页角色筛选选中胶囊（深蓝底 + 深蓝字）、Dock 选中项文字与图标。
 *
 * 取 0.35 的理由：这一档同时满足两种用法 ——
 * - 当**前景**（链接文字 / 选中图标）：对 `#05060A` 的对比度 ≈ 7:1，远超 WCAG AA 4.5:1；
 * - 当**填充底**（Primary 按钮 / Switch 选中轨道）：与深色墨（[DarkAccentInk]）的对比度也 ≈ 7:1。
 */
private const val DarkAccentMinLuminance = 0.35f

/**
 * 抬亮后的强调色上使用的前景墨色。
 *
 * 注意这里**不能**继续用 `scheme.onPrimary`：`onPrimary` 是按**未抬亮**的 primary 配的。
 * 若原始 primary 偏暗，系统给的 `onPrimary` 就是近白色；把 primary 抬到 0.35 明度后白字只剩
 * 约 2.6:1，等于把"深蓝底深蓝字"换成"浅蓝底白字"，问题只是换了个方向。
 * 取 `#0B0D13`（= `LumaDark.sceneBottom`）作墨色，与 MD3 深色 scheme「primary 亮 / onPrimary 暗」
 * 的语义一致。
 */
private val DarkAccentInk = Color(0xFF0B0D13)

// 未来杠杆（本轮只记录、不实现）：现在只有一枚 `accent` 同时承担两种角色 —— "当墨"（链接文字、
// 选中图标）与 "当底"（Primary 按钮填充、Switch 选中轨道），这正是「深色 + 动态取色」下只能照顾
// 一边对比度的根源。干净的解法是拆成两枚令牌：`accentInk`（深色下抬到 luminance >= 0.35，仅用于
// 文字/图标）与 `accentFill`（深色下只抬到约 0.20~0.24，配白字、对比度约 4:1，保住"蓝底白字"的
// 品牌观感）。拆之前先按用途给 82 处 `Luma.colors.accent` 调用点分类，不要一次性替换。
// 另注意 0.35 不是随手取的数：它同时是"当墨"与"当底 + 深墨"两种用法的可读下限（见上方 KDoc），
// 只有拆成双令牌之后，才可以单独为 `accentFill` 下调。

/**
 * 把深色主题下的派生强调色抬到可用明度区间（见 [DarkAccentMinLuminance]）。
 *
 * 手法是**向白色线性混合**，不是改 HSL/HSV 明度、也不是 `copy(alpha =)`：
 * - 保住原色相，蓝仍读作蓝，不会变成灰；
 * - 不会引入半透明（强调色一旦半透明，叠在深浅不同的底上对比度就失控）。
 *
 * 起点比例 0.72（保留最多色相）；不够亮就每次向白再靠 0.06，最低到 0.18。
 * 实测常见壁纸派生色（`#1B3A5C` / `#004A77`）在 0.48~0.54 档即达标，只有接进黑色才会走到 0.18。
 *
 * 派生后自检：深色下 `accent.luminance()` 必须 **≥ 0.35**（由循环条件保证，改阈值时勿破坏）。
 */
private fun ensureDarkAccent(color: Color): Color {
    // 已经够亮就原样返回：别把本就明亮的壁纸色洗成灰白，Material You 的个性要留住。
    if (color.luminance() >= DarkAccentMinLuminance) return color
    var candidate = color
    for (step in 0..9) {
        candidate = lerp(Color.White, color, 0.72f - step * 0.06f)
        if (candidate.luminance() >= DarkAccentMinLuminance) return candidate
    }
    return candidate
}

/**
 * 动态取色（Material You）只覆盖强调色与场景色，文字灰度与材质令牌保持设计系统一致，
 * 否则会出现"两套次级灰"（规范 P4）。
 */
private fun LumaPalette.withDynamic(scheme: ColorScheme, dark: Boolean): LumaPalette {
    // 必须用 `primary` 而不是 `primaryContainer`：
    // 深色主题下 primaryContainer 是"深色容器"（近 #004A77），拿它当 accent 会让所有强调色文字
    // 在深色卡片上接近不可见（v0.9.4 实测发现）。`primary` 在深浅两套里都是"可用于前景"的强调色。
    //
    // 深色下还要再抬一次明度（[ensureDarkAccent]），因为 Material You 的深色 primary 经常
    // 是低明度饱和色。浅色分支**不做**抬亮：浅色主题的动态 primary 本来就足够深，
    // 抬亮只会把强调色洗淡，属于回归（团队验收项：浅色不得变化）。
    val accent = if (dark) ensureDarkAccent(scheme.primary) else scheme.primary
    // 前景墨色随 accent 明度选：深色分支的 accent 已被保证 ≥ 0.35 明度，此时深墨对比度 ≈ 7:1，
    // 白字只有 ≈ 2.6:1。浅色分支保持系统给的 `onPrimary`（浅色 accent ≈ 0.17 明度，白字才正确）。
    val onAccent = if (dark) {
        if (accent.luminance() >= 0.30f) DarkAccentInk else scheme.onPrimary
    } else {
        scheme.onPrimary
    }
    return copy(
        sceneTop = scheme.background,
        sceneBottom = scheme.surface,
        // 光晕强度与 v0.9.4 静态令牌同量级（0x5C/0x47/0x3D 深、0x4D/0x3D/0x33 浅）。
        // 三支光晕全部从系统配色派生：primary / tertiary / secondary —— 换壁纸后强调色与光晕
        // 一起变（`glowPrimary` 特意用**抬亮后**的 accent，与前景强调色同源，避免一处亮一处暗）。
        glowPrimary = accent.copy(alpha = if (dark) 0.36f else 0.30f),
        glowSecondary = scheme.tertiary.copy(alpha = if (dark) 0.28f else 0.24f),
        glowTertiary = scheme.secondary.copy(alpha = if (dark) 0.24f else 0.20f),
        accent = accent,
        onAccent = onAccent,
        accentSoft = accent.copy(alpha = if (dark) 0.16f else 0.12f),
        // 用户气泡同样是强调色派生物：深色下必须跟 accent 一样抬亮，否则气泡在深场景里看不出来。
        userBubble = accent.copy(alpha = if (dark) 0.20f else 0.12f),
        userBubbleStroke = accent.copy(alpha = if (dark) 0.34f else 0.28f),
    )
}

private fun LumaPalette.withAccentTint(tint: com.luma.local.domain.AccentTint, dark: Boolean): LumaPalette {
    if (tint == com.luma.local.domain.AccentTint.BLUE) return this
    val accent = Color(if (dark) tint.darkHex else tint.lightHex)
    val onAccent = if (dark && accent.luminance() >= 0.30f) DarkAccentInk else Color.White
    return copy(
        accent = accent,
        onAccent = onAccent,
        accentSoft = accent.copy(alpha = if (dark) 0.18f else 0.12f),
        glowPrimary = accent.copy(alpha = if (dark) 0.34f else 0.28f),
        userBubble = accent.copy(alpha = if (dark) 0.22f else 0.13f),
        userBubbleStroke = accent.copy(alpha = if (dark) 0.36f else 0.26f),
    )
}

@Composable
fun LumaTheme(
    darkTheme: Boolean,
    dynamicColor: Boolean = false,
    accentTint: com.luma.local.domain.AccentTint = com.luma.local.domain.AccentTint.BLUE,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = when {
        dynamicColor && supportsDynamic && darkTheme -> dynamicDarkColorScheme(context)
        dynamicColor && supportsDynamic -> dynamicLightColorScheme(context)
        darkTheme -> DarkScheme
        else -> LightScheme
    }

    val base = if (darkTheme) LumaDark else LumaLight
    val palette = if (dynamicColor && supportsDynamic) {
        base.withDynamic(scheme, darkTheme)
    } else {
        base.withAccentTint(accentTint, darkTheme)
    }

    val extras = palette.toExtra()
    // 迁移期：旧 CompositionLocal 继续提供，直到所有调用点迁到 Luma.colors。
    @Suppress("DEPRECATION")
    val legacyProvider = LocalLumaColors provides extras

    CompositionLocalProvider(
        LocalLumaPalette provides palette,
        LocalLumaType provides LumaTypeDefaults,
        legacyProvider,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = LumaTypography,
            content = content,
        )
    }
}
