package com.luma.local.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.LumaRadius

/**
 * 兼容层：v0.9.3 的页面背景入口，现在统一委托给 [LumaBackdrop]。
 *
 * 保留它只为 11 个既有调用点免费升级到"三光晕 + 噪点"场景，新代码请直接用 [LumaBackdrop]。
 */
@Deprecated(
    message = "改用 LumaBackdrop()，语义相同且不会创建第二层背景。",
    replaceWith = ReplaceWith("LumaBackdrop()"),
)
@Composable
fun LumaBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.fillMaxSize()) {
        LumaBackdrop()
        content()
    }
}

/**
 * 兼容层：v0.9.3 的"渐变卡片"入口，现在统一委托给 [lumaGlass]（静态玻璃）。
 *
 * @param borderWidth 已废弃（描边由 [lumaGlass] 的 `cardStroke` 承担）。
 * @param borderColor 已废弃（同上）。
 */
@Suppress("UNUSED_PARAMETER")
@Deprecated(
    message = "改用 Modifier.lumaGlass()（静态玻璃材质，零 RenderEffect）。",
    replaceWith = ReplaceWith("lumaGlass(shape)"),
)
@Composable
fun Modifier.glassSurface(
    shape: Shape = LumaRadius.heroCard,
    borderWidth: Dp = 1.dp,
    borderColor: Color = Color.Transparent,
): Modifier = lumaGlass(shape = shape)
