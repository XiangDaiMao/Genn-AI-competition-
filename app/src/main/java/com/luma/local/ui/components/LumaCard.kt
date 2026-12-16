package com.luma.local.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaElevation
import com.luma.local.ui.theme.LumaMotion
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace

/** Material variants for neutral surfaces and semantic colors. */
enum class LumaSurface { Glass, Solid, Accent, Danger }

/** Nested cards use stronger tint to keep text and controls legible. */
val LocalLumaNesting = compositionLocalOf { 0 }

/** Inline surfaces sample the independent backdrop, including inside another card. */
@Composable
fun Modifier.lumaGlass(
    shape: Shape = LumaRadius.card,
    surface: LumaSurface = LumaSurface.Glass,
    elevation: Dp = LumaElevation.card,
    interactive: Boolean = false,
): Modifier {
    val colors = Luma.colors
    val nested = LocalLumaNesting.current > 0
    val current = LocalLiquidGlass.current
    val env = current?.inlineBackdrop ?: current
    if (surface == LumaSurface.Glass && CardGlassRefraction && env != null) {
        // 明确的一道玻璃边缘高光：只描边、画在内容之后，不替换 shader 自带 rim。
        // 在均匀背景上给出清晰的轮廓，是解决"平铺感 / Dock 看不出面板"的关键。
        val edgeTop = Color.White.copy(alpha = if (colors.isDark) 0.22f else 0.55f)
        val edgeBottom = Color.White.copy(alpha = if (colors.isDark) 0.04f else 0.10f)
        return this.liquidGlass(
            environment = env,
            shape = shape,
            source = env.content,
            dark = colors.isDark,
            tint = glassTintFor(colors.isDark),
            // 卡片：零模糊（渐变背景模糊零收益）+ 更低的 tint（让光晕透上来）+ 收敛的色散。
            blur = CardGlassBlur,
            tintOpacity = if (nested) 0.80f else cardTintOpacityFor(colors.isDark),
            elevated = elevation >= LumaElevation.floating,
            refraction = 1f,
            interactive = interactive,
            dispersion = CardDispersion,
        )
            .clip(shape)
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val stroke = Stroke(width = 1.dp.toPx())
                val edge = Brush.verticalGradient(
                    colorStops = arrayOf(0.00f to edgeTop, 1.00f to edgeBottom),
                )
                onDrawWithContent {
                    drawContent()
                    // 画在内容之后 + clip(shape) 之内：不会盖住文字，也不会超出圆角。
                    drawOutline(outline, edge, style = stroke)
                }
            }
    }
    val effective = if (surface == LumaSurface.Glass && nested) LumaSurface.Solid else surface
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = LumaMotion.press(),
        label = "lumaGlassPress",
    )
    // 深色主题不使用卡片投影：在近黑背景上不可见且多一次离屏，层级由明度差 + 内描边承担。
    val shadowElevation = when {
        elevation <= LumaElevation.inline -> 0.dp
        colors.isDark && elevation < LumaElevation.floating -> 0.dp
        else -> elevation
    }

    var m = this
    if (shadowElevation > 0.dp) {
        m = m.shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = if (colors.isDark) LumaElevation.floatingAmbientDark else LumaElevation.cardAmbientDark,
            spotColor = if (colors.isDark) LumaElevation.floatingSpotDark else LumaElevation.cardSpotDark,
        )
    }
    m = m.clip(shape)
    m = m.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = Stroke(width = 1.5.dp.toPx())
        val glassFill = Brush.verticalGradient(listOf(colors.cardGlassTop, colors.cardGlassBottom))
        val highlight = Brush.verticalGradient(
            0.00f to colors.cardHighlight,
            0.48f to colors.cardHighlight.copy(alpha = 0f),
            1.00f to Color.Transparent,
        )
        val solidFill = when (effective) {
            LumaSurface.Solid -> colors.rowFill
            LumaSurface.Accent -> colors.accent.copy(alpha = 0.12f)
            LumaSurface.Danger -> colors.danger.copy(alpha = 0.10f)
            LumaSurface.Glass -> Color.Transparent
        }
        val strokeColor = when (effective) {
            LumaSurface.Accent -> colors.accent.copy(alpha = 0.40f)
            LumaSurface.Danger -> colors.danger.copy(alpha = 0.35f)
            else -> colors.cardStroke
        }
        onDrawBehind {
            if (effective == LumaSurface.Glass) {
                drawRect(glassFill)
                drawOutline(outline, highlight, style = stroke)
            } else {
                drawRect(solidFill)
            }
            drawOutline(outline, strokeColor, style = stroke)
        }
    }
    if (interactive) {
        m = m
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .pointerInput(Unit) {
                try {
                    awaitPointerEventScope {
                        while (true) {
                            pressed = awaitPointerEvent(PointerEventPass.Initial)
                                .changes.any { it.pressed }
                        }
                    }
                } finally {
                    pressed = false
                }
            }
    }
    return m
}

/** Floating controls use the nearest safe capture for their drawing layer. */
@Composable
fun Modifier.lumaChrome(
    shape: Shape = CircleShape,
    interactive: Boolean = true,
    tintOpacity: Float = if (Luma.colors.isDark) 0.84f else 0.90f,
): Modifier {
    val colors = Luma.colors
    val env = LocalLiquidGlass.current
    if (env != null) {
        return this.liquidGlass(
            shape = shape,
            source = env.content,
            dark = env.dark,
            interactive = interactive,
            tintOpacity = tintOpacity,
            dispersion = 0.95f,
        )
    }
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = LumaMotion.press(),
        label = "lumaChromePress",
    )
    var m = this
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val stroke = Stroke(width = 1.5.dp.toPx())
            val fill = Brush.verticalGradient(listOf(colors.chromeGlassTop, colors.chromeGlassBottom))
            val highlight = Brush.verticalGradient(
                0.00f to colors.cardHighlight,
                0.48f to colors.cardHighlight.copy(alpha = 0f),
                1.00f to Color.Transparent,
            )
            onDrawBehind {
                drawRect(fill)
                drawOutline(outline, highlight, style = stroke)
                drawOutline(outline, colors.cardStroke, style = stroke)
            }
        }
    if (interactive) {
        m = m
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .pointerInput(Unit) {
                try {
                    awaitPointerEventScope {
                        while (true) {
                            pressed = awaitPointerEvent(PointerEventPass.Initial)
                                .changes.any { it.pressed }
                        }
                    }
                } finally {
                    pressed = false
                }
            }
    }
    return m
}

/** A grouped list section uses a quiet surface; glass remains on floating controls. */
@Composable
fun LumaListGroup(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Luma.colors
    Column(
        modifier.fillMaxWidth()
            .clip(LumaRadius.card)
            .background(colors.readingSurface.copy(alpha = if (colors.isDark) 0.73f else 0.80f))
            .padding(padding),
        content = content,
    )
}

/** Standard information card. */
@Composable
fun LumaCard(
    modifier: Modifier = Modifier,
    shape: Shape = LumaRadius.card,
    surface: LumaSurface = LumaSurface.Glass,
    elevation: Dp = LumaElevation.card,
    padding: PaddingValues = PaddingValues(LumaSpace.cardPad),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val rippleColor = Luma.colors.accent
    val base = modifier
        .lumaGlass(shape = shape, surface = surface, elevation = elevation, interactive = onClick != null)
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interaction,
                    indication = ripple(color = rippleColor),
                    role = Role.Button,
                    onClick = onClick,
                )
            } else {
                Modifier
            },
        )
    CompositionLocalProvider(LocalLumaNesting provides LocalLumaNesting.current + 1) {
        Column(modifier = base.padding(padding), content = content)
    }
}

/** 卡片内可点击行：最小高度 52dp，按压叠加 `accent @ 0.06`。 */
@Composable
fun LumaRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    trailingText: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    chevron: Boolean = false,
    danger: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = Luma.colors
    val type = Luma.type
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val overlay by animateColorAsState(
        targetValue = if (pressed && onClick != null) colors.accent.copy(alpha = 0.06f) else Color.Transparent,
        animationSpec = tween(LumaMotion.fast, easing = LumaMotion.standard),
        label = "lumaRowPress",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = LumaSpace.minRow)
            .clip(LumaRadius.row)
            .background(overlay)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = ripple(color = if (danger) colors.danger else colors.accent),
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = LumaSpace.rowPadH, vertical = LumaSpace.rowPadV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(LumaSpace.m))
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (danger) colors.danger else colors.accent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LumaSpace.m))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.rowLabel,
                color = if (danger) colors.danger else colors.textPrimary,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(LumaSpace.xxs))
                Text(text = subtitle, style = type.caption, color = colors.textSecondary)
            }
        }
        if (trailingText != null) {
            Spacer(Modifier.width(LumaSpace.s))
            Text(text = trailingText, style = type.rowLabel, color = colors.textSecondary)
        }
        if (trailing != null) {
            Spacer(Modifier.width(LumaSpace.s))
            trailing()
        }
        if (chevron) {
            Spacer(Modifier.width(LumaSpace.xs))
            Icon(
                imageVector = IosIcons.Chevron,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/** 行间分割线：0.5dp，默认左内缩 12dp（有 leading 时传 44dp）。 */
@Composable
fun LumaDivider(modifier: Modifier = Modifier, startInset: Dp = LumaSpace.m) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = startInset)
            .height(0.5.dp)
            .background(Luma.colors.divider),
    )
}

/** 分段控件：容器 `controlTrack` + 胶囊滑块，选中过渡 120ms。 */
@Composable
fun LumaSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Luma.colors
    val type = Luma.type
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .lumaChrome(LumaRadius.chip, interactive = false, tintOpacity = if (colors.isDark) 0.78f else 0.72f)
            .clip(LumaRadius.chip)
            .background(colors.controlTrack)
            .selectableGroup()
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val fill by animateColorAsState(
                targetValue = if (selected) colors.cardGlassTop else Color.Transparent,
                animationSpec = tween(LumaMotion.fast, easing = LumaMotion.standard),
                label = "lumaSegmentedFill$index",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) colors.textPrimary else colors.textSecondary,
                animationSpec = tween(LumaMotion.fast, easing = LumaMotion.standard),
                label = "lumaSegmentedText$index",
            )
            val segInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (selected) {
                            Modifier.lumaChrome(
                                LumaRadius.chip,
                                tintOpacity = if (colors.isDark) 0.90f else 0.95f,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clip(LumaRadius.chip)
                    .background(fill.copy(alpha = if (selected) 0.30f else 0f))
                    .selectable(
                        selected = selected,
                        interactionSource = segInteraction,
                        indication = ripple(color = colors.accent),
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = type.pill,
                    color = textColor,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 胶囊标签 / 筛选器：取代 CapabilityChip、InfoPill、PillButton、Badge 等本地实现。 */
@Composable
fun LumaChip(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    leadingIcon: ImageVector? = null,
) {
    val colors = Luma.colors
    val type = Luma.type
    val fill by animateColorAsState(
        targetValue = if (selected) colors.accent.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = tween(LumaMotion.fast, easing = LumaMotion.standard),
        label = "lumaChipFill",
    )
    val contentColor = when {
        !enabled -> colors.textTertiary
        selected -> colors.accent
        else -> colors.textSecondary
    }
    val chipInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 36.dp)
            .lumaChrome(LumaRadius.chip, interactive = onClick != null && enabled)
            .clip(LumaRadius.chip)
            .background(fill)
            .border(
                width = 1.dp,
                color = if (selected) colors.accent.copy(alpha = 0.55f) else colors.cardStroke,
                shape = LumaRadius.chip,
            )
            .then(
                if (onClick != null && enabled) {
                    Modifier.selectable(
                        selected = selected,
                        interactionSource = chipInteraction,
                        indication = ripple(color = colors.accent),
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(LumaSpace.xs))
        }
        Text(
            text = text,
            style = type.pill,
            color = contentColor,
            maxLines = 1,
        )
    }
}

/** 统一输入框：`BasicTextField` + 令牌外观（禁止再用 M3 `OutlinedTextField`）。 */
@Composable
fun LumaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    autoCorrectEnabled: Boolean? = null,
) {
    val colors = Luma.colors
    val type = Luma.type
    val nested = LocalLumaNesting.current > 0
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val borderColor by animateColorAsState(
        targetValue = when {
            isError && focused -> colors.danger
            isError -> colors.danger.copy(alpha = 0.55f)
            focused -> colors.accent.copy(alpha = 0.65f)
            else -> colors.cardStroke
        },
        animationSpec = tween(LumaMotion.fast, easing = LumaMotion.standard),
        label = "lumaFieldBorder",
    )
    val borderWidth = if (focused || isError) 1.5.dp else if (nested) 1.dp else 0.75.dp
    Column(modifier) {
        if (label != null) {
            Text(text = label, style = type.overline, color = colors.textSecondary)
            Spacer(Modifier.height(LumaSpace.xs))
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = LumaSpace.touch)
                .semantics { if (!label.isNullOrBlank()) contentDescription = label }
                .then(
                    if (nested) {
                        Modifier
                            .clip(LumaRadius.field)
                            .background(colors.rowFill)
                    } else {
                        Modifier.lumaChrome(LumaRadius.field, interactive = false, tintOpacity = 0.88f)
                    },
                )
                .border(borderWidth, borderColor, LumaRadius.field)
                .padding(horizontal = LumaSpace.m, vertical = LumaSpace.m),
            enabled = enabled,
            textStyle = type.rowLabel.copy(color = if (enabled) colors.textPrimary else colors.textTertiary),
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                capitalization = capitalization,
                autoCorrectEnabled = autoCorrectEnabled,
            ),
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            interactionSource = interaction,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { innerTextField ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                style = type.rowLabel,
                                color = colors.textTertiary,
                                maxLines = maxLines,
                            )
                        }
                        innerTextField()
                    }
                    if (trailing != null) {
                        Spacer(Modifier.width(LumaSpace.s))
                        trailing()
                    }
                }
            },
        )
        if (supportingText != null) {
            Spacer(Modifier.height(LumaSpace.xs))
            Text(
                text = supportingText,
                style = type.caption,
                color = if (isError) colors.danger else colors.textSecondary,
            )
        }
    }
}

/** 开关：自绘（不依赖 Material 内部实现），选中色 120ms 过渡。 */
@Composable
fun LumaSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = Luma.colors
    val track by animateColorAsState(
        targetValue = if (checked) colors.accent else colors.controlTrack,
        animationSpec = tween(LumaMotion.fast, easing = LumaMotion.standard),
        label = "lumaSwitchTrack",
    )
    val thumb by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = tween(LumaMotion.fast, easing = LumaMotion.standard),
        label = "lumaSwitchThumb",
    )
    val switchInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(width = 50.dp, height = 30.dp)
            .lumaChrome(LumaRadius.chip, interactive = enabled)
            .clip(LumaRadius.chip)
            .background(if (checked) track.copy(alpha = 0.90f) else track)
            .border(1.dp, colors.cardStroke, LumaRadius.chip)
            .alpha(if (enabled) 1f else 0.45f)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = switchInteraction,
                indication = ripple(bounded = true, color = colors.accent),
                onValueChange = onCheckedChange,
            ),
    ) {
        Box(
            Modifier
                .offset(x = thumb, y = 2.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(
                    when {
                        checked -> colors.onAccent
                        colors.isDark -> Color(0xFFDCE0EA)
                        else -> colors.readingSurface
                    },
                ),
        )
    }
}

/** 滑块：内部沿用 M3 实现（规范 R9 豁免），仅取色走令牌。 */
@Composable
fun LumaSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    steps: Int = 0,
    valueLabel: String? = null,
) {
    val colors = Luma.colors
    Column(modifier) {
        if (valueLabel != null) {
            Text(text = valueLabel, style = Luma.type.overline, color = colors.textSecondary)
            Spacer(Modifier.height(LumaSpace.xxs))
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.controlTrack,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
                disabledThumbColor = colors.textTertiary,
                disabledActiveTrackColor = colors.textTertiary,
                disabledInactiveTrackColor = colors.controlTrack,
            ),
        )
    }
}

/** 按钮风格。 */
enum class LumaButtonStyle { Primary, Secondary, Ghost, Danger }

/** 统一按钮：Primary 50dp / Secondary·Danger 46dp / Ghost 无背景。 */
@Composable
fun LumaButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: LumaButtonStyle = LumaButtonStyle.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null,
) {
    val colors = Luma.colors
    val type = Luma.type
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !loading) 0.975f else 1f,
        animationSpec = LumaMotion.press(),
        label = "lumaButtonPress",
    )
    val shape = LumaRadius.chip
    val height = when (style) {
        LumaButtonStyle.Primary -> 50.dp
        LumaButtonStyle.Secondary, LumaButtonStyle.Danger -> LumaSpace.touch
        LumaButtonStyle.Ghost -> 0.dp
    }
    val emphasized = enabled || loading
    val fill = if (!emphasized && style != LumaButtonStyle.Ghost) colors.controlTrack else when (style) {
        LumaButtonStyle.Primary -> colors.accent
        LumaButtonStyle.Secondary -> colors.cardGlassTop
        LumaButtonStyle.Danger -> colors.danger.copy(alpha = 0.12f)
        LumaButtonStyle.Ghost -> Color.Transparent
    }
    val contentColor = if (!emphasized) colors.textSecondary else when (style) {
        LumaButtonStyle.Primary -> colors.onAccent
        LumaButtonStyle.Secondary -> colors.textPrimary
        LumaButtonStyle.Danger -> colors.danger
        LumaButtonStyle.Ghost -> colors.accent
    }
    val strokeColor = if (!emphasized && style != LumaButtonStyle.Ghost) colors.cardStroke else when (style) {
        LumaButtonStyle.Secondary -> colors.cardStroke
        LumaButtonStyle.Danger -> colors.danger.copy(alpha = 0.35f)
        else -> Color.Transparent
    }
    val isGhost = style == LumaButtonStyle.Ghost
    Row(
        modifier = modifier
            .then(if (isGhost) Modifier.defaultMinSize(minHeight = LumaSpace.touch) else Modifier.height(height))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(if (isGhost) Modifier else Modifier.lumaChrome(shape, interactive = false))
            .clip(shape)
            .background(fill.copy(alpha = when {
                !emphasized -> fill.alpha
                style == LumaButtonStyle.Primary -> 0.95f
                style == LumaButtonStyle.Secondary -> 0.30f
                else -> fill.alpha
            }))
            .then(if (strokeColor != Color.Transparent) Modifier.border(1.dp, strokeColor, shape) else Modifier)
            .then(
                if (enabled && !loading) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = ripple(color = if (style == LumaButtonStyle.Primary) colors.onAccent else contentColor),
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(
                horizontal = if (isGhost) LumaSpace.m else LumaSpace.xl,
                vertical = if (isGhost) 10.dp else 0.dp,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = contentColor,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(LumaSpace.s))
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LumaSpace.s))
        }
        Text(
            text = text,
            style = type.button,
            color = contentColor,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** 供需要自定义行内布局的调用点复用：行内小型图标尺寸。 */
internal val LumaRowIconSize: Dp = 17.dp

/** 供需要自定义行内布局的调用点复用：卡片内 leading 图标尺寸。 */
internal val LumaCardLeadingIconSize: Dp = 24.dp

/** 供需要自定义行内布局的调用点复用：行内内容槽。 */
@Composable
internal fun LumaRowScope(content: @Composable RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, content = content)
}
