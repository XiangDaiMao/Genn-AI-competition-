package com.luma.local.ui.components

import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.luma.local.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaMotion
import com.luma.local.ui.theme.LumaPalette
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import java.util.Random

/**
 * 64×64 全屏噪点：只在首次组合时生成一次，禁止放进 draw lambda（红线 R6）。
 *
 * 固定种子 → 每次启动图案一致，便于截图比对；同时消除 8bit 渐变 banding，
 * 并给玻璃折射提供高频纹理。
 */
@Composable
fun rememberLumaGrain(): ImageBitmap = remember {
    val side = 64
    val random = Random(0x4C554D41L)
    val pixels = IntArray(side * side) {
        val v = 0x60 + random.nextInt(0x60)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    val bitmap = android.graphics.Bitmap.createBitmap(
        pixels, side, side, android.graphics.Bitmap.Config.ARGB_8888,
    )
    bitmap.asImageBitmap()
}

/**
 * 全站唯一的页面背景：基色渐变 + 三团柔光 + 噪点（§3.2）。
 *
 * 任意两个页面都必须使用同一份参数，页面切换时背景逐像素相同（原则 P2）。
 */
@Composable
fun LumaBackdrop(modifier: Modifier = Modifier, palette: LumaPalette = Luma.colors) {
    val colors = palette
    val grain = rememberLumaGrain()
    val grainBrush = remember(grain) {
        ShaderBrush(BitmapShader(grain.asAndroidBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                val base = Brush.verticalGradient(listOf(colors.sceneTop, colors.sceneBottom))
                fun glow(color: Color, cx: Float, cy: Float, r: Float): Pair<Brush, Float> {
                    val radius = minOf(w, h) * r
                    return Brush.radialGradient(
                        colorStops = arrayOf(
                            0.00f to color,
                            0.62f to color.copy(alpha = color.alpha * 0.55f),
                            1.00f to Color.Transparent,
                        ),
                        center = Offset(w * cx, h * cy),
                        radius = radius,
                    ) to radius
                }
                val tertiary = glow(colors.glowTertiary, 0.28f, 0.96f, 0.90f)
                val secondary = glow(colors.glowSecondary, 1.00f, 0.58f, 0.86f)
                val primary = glow(colors.glowPrimary, 0.16f, 0.16f, 0.92f)
                onDrawBehind {
                    drawRect(base)
                    drawCircle(tertiary.first, tertiary.second, Offset(w * 0.28f, h * 0.96f))
                    drawCircle(secondary.first, secondary.second, Offset(w * 1.00f, h * 0.58f))
                    drawCircle(primary.first, primary.second, Offset(w * 0.16f, h * 0.16f))
                    drawRect(grainBrush, alpha = colors.grainAlpha)
                }
            },
    )
}

/**
 * 「已滚动」阈值，**全站只此一份**：滚动超过 4dp 才算滚起来了。
 *
 * 头部 0.5dp 分割线与内容顶部 12dp 渐隐**必须共用这一个阈值**，否则两件事会在不同帧发生，
 * 出现"渐隐已经全开、分割线还没出现"的错帧（QA Round 2 提醒过这一点）。
 *
 * 为什么不用 `> 0` 或 `> 1px`：
 * 阈值贴着 0 时，手指停在 1px 上会让离屏层（近全屏 `CompositingStrategy.Offscreen`）
 * 一帧挂一帧拆，这就是 1px 级的开关抖动。4dp ≈ 10.5px 的余量足够吃掉手指微颤，
 * 而 `verticalScroll` 不回弹到负值，所以不必再做二阶迟滞（迟滞会再引入一个状态量，
 * 冻结期不值得）。
 */
internal val LumaScrolledThreshold: Dp = 4.dp

/**
 * [ScrollState] 版的「已滚动」。**必须走 `derivedStateOf`**：
 * 直接在组合里读 `scrollState.value` 会让持有该值的节点（这里就是整页内容 Column）
 * 每滚一像素重组一次 —— 深色 `我的↔设置` 的 janky 会直接被顶过 8%。
 * 包一层 `derivedStateOf` 后，滚动全程只在跨过阈值的那一帧变化，最多两次。
 */
@Composable
internal fun rememberScrolled(scrollState: ScrollState?): State<Boolean> {
    val thresholdPx = with(LocalDensity.current) { LumaScrolledThreshold.toPx() }
    return remember(scrollState, thresholdPx) {
        derivedStateOf { scrollState != null && scrollState.value > thresholdPx }
    }
}

/** [LazyListState] 版，语义同上（首页 / 朋友圈的吸顶头部用）。 */
@Composable
internal fun rememberLazyScrolled(listState: LazyListState): State<Boolean> {
    val thresholdPx = with(LocalDensity.current) { LumaScrolledThreshold.toPx() }
    return remember(listState, thresholdPx) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > thresholdPx
        }
    }
}

/** Shared page layout with live optical sampling behind the pinned header. */
@Composable
fun LumaPageScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    embedded: Boolean = false,
    largeTitle: Boolean = embedded,
    scrollable: Boolean = true,
    headerActions: @Composable RowScope.() -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(horizontal = LumaSpace.pageH),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(LumaSpace.cardGap),
    snackbarHostState: SnackbarHostState? = null,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val bottomPad = if (embedded) LumaSpace.dockClearance else LumaSpace.pageBottom
    val headerBand = when {
        largeTitle -> LumaSpace.largeHeaderH
        subtitle != null -> LumaSpace.headerHSub
        else -> LumaSpace.headerH
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LiquidGlassScene(modifier = modifier) {
        Box(
            Modifier
                .fillMaxSize()
                .imePadding(),
        ) {
            GlassPageContent(Modifier.fillMaxSize()) {
                val scroll = if (scrollable) Modifier.verticalScroll(scrollState) else Modifier
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp)
                            .displayCutoutPadding()
                            .then(scroll)
                            .padding(top = statusBarTop + headerBand + LumaSpace.m)
                            .padding(contentPadding),
                        verticalArrangement = verticalArrangement,
                    ) {
                        content()
                        if (scrollable) {
                            Spacer(Modifier.height(bottomPad + navBarBottom))
                        } else {
                            Spacer(Modifier.height(navBarBottom))
                        }
                    }
                }
            }
            LumaPageHeader(
                title = title,
                onBack = onBack,
                subtitle = subtitle,
                scrollState = if (scrollable) scrollState else null,
                largeTitle = largeTitle,
                actions = headerActions,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 720.dp)
                    .statusBarsPadding()
                    .padding(top = LumaSpace.xs),
            )
            if (snackbarHostState != null) {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(start = LumaSpace.xl, end = LumaSpace.xl)
                        .padding(bottom = if (embedded) 116.dp else 18.dp),
                )
            }
        }
    }
}

/** Pinned heading with a translucent reading area. */
@Composable
fun LumaPageHeader(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrollState: ScrollState? = null,
    largeTitle: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    // 与内容渐隐共用 [LumaScrolledThreshold] 且同样经过 derivedStateOf，
    // 保证"分割线出现"和"渐隐生效"落在同一帧。
    val scrolled by rememberScrolled(scrollState)
    LumaHeaderBar(
        title = title,
        onBack = onBack,
        modifier = modifier,
        subtitle = subtitle,
        scrolled = scrolled,
        largeTitle = largeTitle,
        actions = actions,
    )
}

/**
 * 头部栏的底层实现：滚动遮罩由调用方给出的 [scrolled] 决定，
 * 便于 `LazyColumn` / `LazyListState` 等非 [ScrollState] 场景复用同一视觉。
 */
@Composable
fun LumaHeaderBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrolled: Boolean = false,
    largeTitle: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = Luma.colors
    val type = Luma.type
    val dividerAlpha by animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        animationSpec = tween(LumaMotion.base, easing = LumaMotion.standard),
        label = "lumaHeaderDivider",
    )
    Column(
        modifier.fillMaxWidth()
            .then(if (scrolled) Modifier.background(
                colors.readingSurface.copy(alpha = if (colors.isDark) 0.92f else 0.94f),
            ) else Modifier)
            .drawBehind { drawHeaderDivider(colors, dividerAlpha) },
    ) {
        Box(
            Modifier.fillMaxWidth()
                .height(if (subtitle != null && !largeTitle) LumaSpace.headerHSub else LumaSpace.headerH)
                .padding(horizontal = LumaSpace.pageH),
        ) {
            if (onBack != null) {
                LumaHeaderBackButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart))
            }
            if (!largeTitle || scrolled) {
                Column(
                    Modifier.align(Alignment.Center).padding(horizontal = 76.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        title,
                        style = type.sectionTitle,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (subtitle != null && !largeTitle) {
                        Text(subtitle, style = type.caption, color = colors.textSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            LumaToolbarGroup(Modifier.align(Alignment.CenterEnd), actions)
        }
        if (largeTitle && !scrolled) {
            Text(
                title,
                style = type.hero,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = LumaSpace.pageH)
                    .height(LumaSpace.largeHeaderH - LumaSpace.headerH)
                    .semantics { heading() },
            )
        }
    }
}

private val LocalGroupedToolbar = compositionLocalOf { false }

@Composable
fun LumaToolbarGroup(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    CompositionLocalProvider(LocalGroupedToolbar provides true) {
        Row(
            modifier = modifier.lumaChrome(CircleShape, interactive = false),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** 48dp 圆形玻璃返回键（Google Material 3 48dp 最小触控热区 + Ripple）。 */
@Composable
fun LumaHeaderBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val colors = Luma.colors
    val backLabel = contentDescription ?: stringResource(R.string.cd_back)
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(LumaSpace.touch)
            .lumaChrome(CircleShape, tintOpacity = if (colors.isDark) 0.82f else 0.78f)
            .clip(CircleShape)
            .background(colors.rowFill, CircleShape)
            .border(0.75.dp, colors.cardStroke, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = colors.accent),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = IosIcons.Back,
            contentDescription = backLabel,
            tint = colors.textPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** 48dp 触控区的头部动作按钮（图标 22dp）。`onClick` 置尾，便于尾随 lambda。 */
@Composable
fun LumaHeaderAction(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Luma.colors
    val interaction = remember { MutableInteractionSource() }
    val grouped = LocalGroupedToolbar.current
    Box(
        modifier = modifier
            .size(LumaSpace.touch)
            .then(if (grouped) Modifier else Modifier.lumaChrome(CircleShape))
            .clip(CircleShape)
            // iOS 顶栏每枚动作都是独立的浅色圆底按钮；grouped 时由父级容器统一上底。
            .then(if (grouped) Modifier else Modifier.background(colors.rowFill, CircleShape))
            .then(if (grouped) Modifier else Modifier.border(0.75.dp, colors.cardStroke, CircleShape))
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = if (danger) colors.danger else colors.accent),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (danger) colors.danger else colors.accent,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** 区块标题（17sp SemiBold + 可选副标题 + 可选右侧动作）。 */
@Composable
fun LumaSectionHeader(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = Luma.colors
    val type = Luma.type
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(LumaSpace.s))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.sectionTitle,
                color = colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Spacer(Modifier.height(LumaSpace.xxs))
                Text(text = subtitle, style = type.caption, color = colors.textSecondary)
            }
        }
        if (action != null) action()
    }
}

/** 空态：56dp 图标 + 标题 + 说明 + 可选文本动作，整块垂直居中。 */
@Composable
fun LumaEmptyState(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = Luma.colors
    val type = Luma.type
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LumaSpace.pageH, vertical = LumaSpace.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textTertiary.copy(alpha = 0.5f),
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(LumaSpace.xl))
        Text(text = title, style = type.sectionTitle, color = colors.textPrimary)
        if (body != null) {
            Spacer(Modifier.height(LumaSpace.s))
            Text(text = body, style = type.body, color = colors.textSecondary)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(LumaSpace.l))
            val actionInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = LumaSpace.touch)
                    .clip(LumaRadius.chip)
                    .clickable(
                        interactionSource = actionInteraction,
                        indication = ripple(color = colors.accent),
                        role = Role.Button,
                        onClick = onAction,
                    )
                    .padding(horizontal = LumaSpace.l, vertical = LumaSpace.m),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    style = type.button,
                    color = colors.accent,
                )
            }
        }
    }
}

/** Thin separation beneath a scrolled glass header. */
internal fun DrawScope.drawHeaderDivider(
    colors: LumaPalette,
    alpha: Float,
) {
    if (alpha <= 0f) return
    val h = 0.5.dp.toPx()
    drawRect(
        color = colors.divider,
        topLeft = Offset(0f, size.height - h),
        size = Size(size.width, h),
        alpha = alpha,
    )
}
