package com.luma.local.ui.components

import android.graphics.RuntimeShader
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaDark
import com.luma.local.ui.theme.LumaElevation
import com.luma.local.ui.theme.LumaLight
import com.luma.local.ui.theme.LumaPalette
import com.luma.local.ui.theme.LumaRadius
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt
import kotlin.math.abs

/** Separate capture graphs prevent a glass card from sampling itself. */
class GlassPageCapture(val layer: GraphicsLayer) {
    var coordinates: LayoutCoordinates? = null
    var ready = false
        private set
    private var generation = 0
    private val windowRevision = mutableIntStateOf(0)
    var notifySeparateWindows = false
    val revision: Int get() = if (notifySeparateWindows) windowRevision.intValue else generation

    fun recorded() {
        ready = true
        generation++
        if (notifySeparateWindows) windowRevision.intValue = generation
    }
}

data class LiquidGlassEnvironment(
    val backdrop: HazeState,
    val content: HazeState,
    val dark: Boolean,
    val capture: GlassPageCapture,
    val palette: LumaPalette = if (dark) LumaDark else LumaLight,
    /** Independent background for surfaces drawn inside the page recording. */
    val inlineBackdrop: LiquidGlassEnvironment? = null,
) {
    val foreground: Color get() = palette.textPrimary
    val secondary: Color get() = palette.textSecondary
    val accent: Color get() = palette.accent
    val readingSurface: Color get() = palette.readingSurface
    val pageColor: Color get() = if (dark) Color.Black else Color.White
    /** 折射 tint 与强度：浅色 0.84 / 深色 0.88（与静态玻璃校准到同一外观）。 */
    val glassTint: Color get() = palette.glassTint
    val glassTintOpacity: Float get() = palette.glassTintOpacity
    val dockTintOpacity: Float get() = palette.dockTintOpacity
}

internal object GlassReadability {
    fun foreground(dark: Boolean): Color = if (dark) Color(0xFFF6F6F7) else Color(0xFF141518)
    fun secondary(dark: Boolean): Color = if (dark) Color(0xFFC5C7CE) else Color(0xFF53565E)
    val userBubble = Color(0xFF0070E8)
    val actionGreen = Color(0xFF00613A)
}
val LocalLiquidGlass = staticCompositionLocalOf<LiquidGlassEnvironment?> { null }

@Composable
fun Modifier.liquidPress(): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 1.035f else 1f,
        spring(dampingRatio = 0.52f, stiffness = 480f), label = "glassActionPress")
    return graphicsLayer { scaleX = scale; scaleY = scale }.pointerInput(Unit) {
        try { awaitPointerEventScope {
            while (true) pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
        } } finally { pressed = false }
    }
}

/** Message text has a stable, opaque reading surface; glass belongs to the floating controls. */
@Composable
fun Modifier.chatBubbleSurface(shape: Shape): Modifier {
    val colors = Luma.colors
    return clip(shape)
        .background(colors.userBubble)
        .then(
            if (colors.userBubbleStroke.alpha > 0f) {
                Modifier.border(1.dp, colors.userBubbleStroke, shape)
            } else {
                Modifier
            },
        )
}

@Composable
fun Modifier.readingSurface(shape: Shape = LumaRadius.card): Modifier = clip(shape)
    .background(LocalLiquidGlass.current?.readingSurface ?: Luma.colors.readingSurface)

/** Floating controls use a clean page capture. Inline controls use the independent backdrop. */
@Composable
fun LiquidGlassScene(
    modifier: Modifier = Modifier,
    light: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = !light && Luma.colors.isDark
    LumaGlassSurface(modifier, dark) {
        val inline = LocalLiquidGlass.current!!
        val page = rememberHazeState()
        val layer = rememberGraphicsLayer()
        val capture = remember(layer) { GlassPageCapture(layer) }
        val environment = remember(inline, page, capture) {
            inline.copy(content = page, capture = capture, inlineBackdrop = inline)
        }
        CompositionLocalProvider(LocalLiquidGlass provides environment) { content() }
    }
}

@Composable
internal fun GlassPageContent(
    modifier: Modifier = Modifier,
    capture: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val environment = LocalLiquidGlass.current
    Box(if (capture) modifier.glassPageSource() else modifier) {
        CompositionLocalProvider(LocalLiquidGlass provides (environment?.inlineBackdrop ?: environment)) {
            content()
        }
    }
}

/** Record body pixels once. The controls which consume this recording are sibling nodes. */
@Composable
fun Modifier.glassPageSource(): Modifier {
    val environment = LocalLiquidGlass.current ?: return this
    val capture = environment.capture
    if (Build.VERSION.SDK_INT < 33) return hazeSource(environment.content)
    val backdrop = environment.inlineBackdrop?.capture
    return onGloballyPositioned { capture.coordinates = it }
        .drawWithContent {
            capture.layer.record {
                drawRect(environment.pageColor)
                val source = backdrop?.coordinates
                val target = capture.coordinates
                if (backdrop?.ready == true && source?.isAttached == true && target?.isAttached == true) {
                    val origin = source.glassPositionOf(target)
                    translate(-origin.x, -origin.y) { drawLayer(backdrop.layer) }
                }
                this@drawWithContent.drawContent()
            }
            capture.recorded()
            drawLayer(capture.layer)
        }
}

/** Record only the independent background. Nested screens can safely share it. */
@Composable
fun LumaGlassSurface(
    modifier: Modifier = Modifier,
    dark: Boolean = Luma.colors.isDark,
    content: @Composable BoxScope.() -> Unit,
) {
    val parent = LocalLiquidGlass.current
    val inherited = (parent?.inlineBackdrop ?: parent)?.takeIf { it.dark == dark }
    if (inherited != null) {
        Box(modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalLiquidGlass provides inherited) { content() }
        }
        return
    }
    val layer = rememberGraphicsLayer()
    val capture = remember(layer) { GlassPageCapture(layer) }
    val page = rememberHazeState()
    val palette = if (dark == Luma.colors.isDark) Luma.colors else if (dark) LumaDark else LumaLight
    val local = remember(page, dark, capture, palette) {
        LiquidGlassEnvironment(page, page, dark, capture, palette)
    }
    CompositionLocalProvider(LocalLiquidGlass provides local) {
        Box(modifier.fillMaxSize()) {
            LumaBackdrop(Modifier.matchParentSize().glassPageSource(), palette = palette)
            content()
        }
    }
}

/** 折射玻璃的 tint：浅色白 / 深色近黑（取令牌，禁止在调用点写死）。 */
internal fun glassTintFor(dark: Boolean): Color = if (dark) Color(0xFF222328) else Color.White

/** 折射玻璃的 tint 强度：浅色 0.84 / 深色 0.88。 */
internal fun glassTintOpacityFor(dark: Boolean): Float = if (dark) 0.88f else 0.84f

/** Light scattering preserves edges in the sampled content. */
internal val GlassBlur = 1.2.dp

/**
 * 卡片玻璃的模糊半径 = 0dp。
 *
 * 卡片折射的是平滑渐变背景，高斯模糊在视觉上零收益，却要付一张整卡尺寸的离屏 pass。
 * 卡片的液态玻璃质感来自 shader 的 rim / fresnel / 内压暗 / 边缘色散，与模糊无关。
 */
internal val CardGlassBlur = 0.dp

/**
 * 卡片玻璃的 tint 强度：浅 0.52 / 深 0.54。
 *
 * Dock 用 0.86 / 0.88 是因为它下面有高频内容需要压住；卡片下面是柔光背景，
 * 压到 0.58 / 0.66 才能让背景光晕透上来。shader 会在边缘把 materialTint 降到 0.16~0.23，
 * 因此边缘更透，层次自然。
 */
internal fun cardTintOpacityFor(dark: Boolean): Float = if (dark) 0.54f else 0.52f

/**
 * 卡片是否走真折射。仅供 A/B 实测与灰度回退，正常情况下恒为 `true`。
 *
 * 置 `false` 时卡片回到静态玻璃（零 RenderEffect），可用来量化"卡片 shader 的真实开销"。
 */
internal const val CardGlassRefraction = true

/** 卡片玻璃的色散强度：0.9（低于 Dock 的 1.35，卡片边缘长，过高会显脏）。 */
internal const val CardDispersion = 0.9f

/** 悬浮件投影高度：浅色 22dp / 深色 26dp（§2.3 `floating`）。 */
internal fun floatingElevation(dark: Boolean): Dp = if (dark) 26.dp else LumaElevation.floating

/** Haze draws only the captured backdrop. Edge shading precedes drawContent, so labels remain sharp. */
@Composable
fun Modifier.liquidGlass(
    shape: Shape = LumaRadius.heroCard,
    source: HazeState? = LocalLiquidGlass.current?.backdrop,
    dark: Boolean = LocalLiquidGlass.current?.dark ?: Luma.colors.isDark,
    tint: Color = glassTintFor(dark),
    blur: Dp = GlassBlur,
    elevated: Boolean = false,
    tintOpacity: Float = glassTintOpacityFor(dark),
    refraction: Float = 1f,
    interactive: Boolean = true,
    dispersion: Float = 1.35f,
    environment: LiquidGlassEnvironment? = LocalLiquidGlass.current,
): Modifier {
    var pressing by remember { mutableStateOf(false) }
    var contact by remember { mutableStateOf(Offset.Zero) }
    // 按压压力与触点只在绘制阶段读取：动画期间不再逐帧重组整个玻璃控件。
    val pressureState = animateFloatAsState(if (pressing && interactive) 1f else 0f,
        spring(dampingRatio = 0.48f, stiffness = 430f), label = "glassMaterialPressure")
    val interaction = if (!interactive) Modifier else Modifier.pointerInput(Unit) {
        try { awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pointer = event.changes.firstOrNull { it.pressed }
                pressing = pointer != null
                if (pointer != null) contact = Offset(
                    (pointer.position.x / size.width.coerceAtLeast(1) - 0.5f).coerceIn(-0.5f, 0.5f),
                    (pointer.position.y / size.height.coerceAtLeast(1) - 0.5f).coerceIn(-0.5f, 0.5f))
            }
        } } finally { pressing = false }
    }
    // Only sample the capture owned by this environment.
    if (Build.VERSION.SDK_INT >= 33 && environment != null && source === environment.content) {
        var base = this
        if (elevated) base = base.shadow(floatingElevation(dark), shape, clip = false,
            ambientColor = if (dark) LumaElevation.floatingAmbientDark else LumaElevation.floatingAmbientLight,
            spotColor = if (dark) LumaElevation.floatingSpotDark else LumaElevation.floatingSpotLight)
        return base.then(interaction).refractedPageGlass(environment, shape, tintOpacity, blur, refraction,
            press = { pressureState.value }, touch = { contact }, dispersion = dispersion)
    }
    val style = remember(dark, tint, blur, tintOpacity) {
        HazeStyle(
            backgroundColor = if (dark) Color(0xFF111823) else Color(0xFFF1F6FA),
            tint = HazeTint(tint.copy(alpha = tintOpacity.coerceIn(0f, 1f))),
            blurRadius = blur,
            noiseFactor = 0.008f,
            fallbackTint = HazeTint(tint.copy(alpha = 0.97f)),
        )
    }
    var result = this
    if (elevated) result = result.shadow(floatingElevation(dark), shape, clip = false,
        ambientColor = if (dark) LumaElevation.floatingAmbientDark else LumaElevation.floatingAmbientLight,
        spotColor = if (dark) LumaElevation.floatingSpotDark else LumaElevation.floatingSpotLight)
    result = result.clip(shape)
    result = if (source != null) result.hazeEffect(source, style)
        else result.background(tint.copy(alpha = 0.96f))
    return if (Build.VERSION.SDK_INT >= 33) result.sdfGlassEdge(shape, dark, tint)
        else result.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            onDrawBehind {
                drawOutline(outline, if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.10f),
                    style = Stroke(0.5.dp.toPx()))
            }
        }
}

/** Test-only optics switch: blur, tint and edge treatment stay identical in A/B captures. */
internal object GlassDiagnostics {
    var refractionEnabled by mutableStateOf(true)
    var dispersionEnabled by mutableStateOf(true)
}

private data class GlassEffectKey(
    val size: IntSize, val radius: Float, val density: Float, val dark: Boolean,
    val tint: Float, val blur: Float, val power: Float, val lens: Boolean, val press: Float,
    val half: Offset, val stretch: Offset, val touch: Offset, val chroma: Float,
    val leader: Offset, val follower: Offset, val region: Offset, val sourceOrigin: Offset,
)
private class GlassEffectCache {
    var key: GlassEffectKey? = null
    var revision = -1
    var blurRadius = -1f
    var blurEffect: RenderEffect? = null
    var effect: androidx.compose.ui.graphics.RenderEffect? = null
}
private class GlassPosition {
    var coordinates: LayoutCoordinates? = null
    var origin by mutableStateOf(Offset.Zero)
}

@RequiresApi(33)
private fun androidx.compose.ui.layout.LayoutCoordinates.glassPositionOf(
    target: androidx.compose.ui.layout.LayoutCoordinates,
): Offset {
    if (findRootCoordinates() === target.findRootCoordinates()) return localPositionOf(target, Offset.Zero)
    val screen = target.localToScreen(Offset.Zero)
    return if (screen != Offset.Unspecified) screenToLocal(screen).let {
        if (it != Offset.Unspecified) it else Offset.Zero
    } else Offset.Zero
}

@RequiresApi(33)
@Composable
internal fun Modifier.refractedPageGlass(
    environment: LiquidGlassEnvironment, shape: Shape, tintOpacity: Float, blur: Dp, refraction: Float,
    leader: Offset? = null, follower: Offset? = null, press: () -> Float = { 0f },
    lensHalfSize: Offset = Offset.Zero, stretch: Offset = Offset(1f, 1f),
    touch: () -> Offset = { Offset.Zero }, dispersion: Float = 1.35f,
): Modifier {
    val shader = remember { RuntimeShader(REFRACTION_SHADER) }
    val layer = rememberGraphicsLayer()
    val cache = remember(shader) { GlassEffectCache() }
    val position = remember { GlassPosition() }
    // Filter the material at reduced resolution; foreground labels stay at native resolution.
    val samplingScale = 0.5f
    return onGloballyPositioned {
        position.coordinates = it
        val source = environment.capture.coordinates
        if (source?.isAttached == true && it.isAttached)
            position.origin = source.glassPositionOf(it)
    }.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val radius = when (outline) {
            is Outline.Rectangle -> 0f
            is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
            is Outline.Generic -> 24.dp.toPx()
        }
        val pad = 28.dp.toPx().roundToInt()
        // Shade only the moving lens's bounding rectangle, rather than the entire dock.
        val region = if (leader == null) Rect(Offset.Zero, size) else {
            val tail = follower ?: leader
            val hx = lensHalfSize.x * stretch.x
            val hy = lensHalfSize.y * stretch.y
            val tx = lensHalfSize.x * 0.86f
            val ty = lensHalfSize.y * 0.86f
            val margin = 4.dp.toPx()
            Rect(minOf(leader.x-hx,tail.x-tx)-margin, minOf(leader.y-hy,tail.y-ty)-margin,
                maxOf(leader.x+hx,tail.x+tx)+margin, maxOf(leader.y+hy,tail.y+ty)+margin)
        }
        val localSize = IntSize(((region.width+pad*2)*samplingScale).roundToInt(),
            ((region.height+pad*2)*samplingScale).roundToInt())
        onDrawWithContent {
            val sourceCoordinates = environment.capture.coordinates
            val targetCoordinates = position.coordinates
            val layoutOrigin = position.origin // Position changes invalidate drawing, not composition.
            val revision = environment.capture.revision
            if (environment.capture.ready && sourceCoordinates?.isAttached == true && targetCoordinates?.isAttached == true) {
                val origin = sourceCoordinates.glassPositionOf(targetCoordinates)
                val pressValue = press()
                val touchValue = touch()
                val key = GlassEffectKey(IntSize(size.width.roundToInt(),size.height.roundToInt()), radius, density,
                    environment.dark, tintOpacity.coerceIn(0f,1f), blur.toPx(),
                    if (GlassDiagnostics.refractionEnabled) refraction else 0f, leader!=null, pressValue,
                    lensHalfSize,stretch,touchValue,if (GlassDiagnostics.dispersionEnabled) dispersion else 0f,
                    leader ?: Offset.Zero, follower ?: Offset.Zero, region.topLeft, origin)
                // 背景与几何都无变化时完全跳过重录：滤镜结果直接复用上一帧的图层。
                if (cache.key != key || cache.revision != revision) {
                    shader.setFloatUniform("resolution",size.width*samplingScale,size.height*samplingScale)
                    shader.setFloatUniform("padding",pad*samplingScale)
                    shader.setFloatUniform("regionOrigin",region.left*samplingScale,region.top*samplingScale)
                    shader.setFloatUniform("radius",radius*samplingScale)
                    shader.setFloatUniform("px",density*samplingScale)
                    shader.setFloatUniform("dark",if(environment.dark) 1f else 0f)
                    shader.setFloatUniform("tintA",key.tint)
                    shader.setFloatUniform("power",key.power)
                    shader.setFloatUniform("lens",if(leader==null) 0f else 1f)
                    shader.setFloatUniform("press",pressValue)
                    shader.setFloatUniform("lensHalfSize",lensHalfSize.x*samplingScale,lensHalfSize.y*samplingScale)
                    shader.setFloatUniform("stretch",stretch.x,stretch.y)
                    shader.setFloatUniform("touch",touchValue.x,touchValue.y)
                    shader.setFloatUniform("chroma",key.chroma)
                    shader.setFloatUniform("leader",key.leader.x*samplingScale,key.leader.y*samplingScale)
                    shader.setFloatUniform("follower",key.follower.x*samplingScale,key.follower.y*samplingScale)
                    val lensEffect = RenderEffect.createRuntimeShaderEffect(shader,"uBackdrop")
                    // Bilinear reduction already filters sub-two-pixel radii.
                    // Reserve a separate Gaussian pass for visible blur.
                    if (key.blur * samplingScale > 2f) {
                        if (cache.blurRadius != key.blur) {
                            cache.blurEffect = RenderEffect.createBlurEffect(key.blur*samplingScale,key.blur*samplingScale,Shader.TileMode.CLAMP)
                            cache.blurRadius = key.blur
                        }
                        cache.effect = RenderEffect.createChainEffect(lensEffect,cache.blurEffect!!).asComposeRenderEffect()
                    } else cache.effect = lensEffect.asComposeRenderEffect()
                    layer.record(size=localSize) {
                        // GraphicsLayer.size alone does not crop recorded child display lists.
                        // Clip before filtering, otherwise a tiny receiver shades the whole page.
                        clipRect(0f,0f,localSize.width.toFloat(),localSize.height.toFloat()) {
                            drawRect(environment.pageColor)
                            scale(samplingScale,samplingScale,Offset.Zero) {
                                translate(pad-region.left-origin.x,pad-region.top-origin.y) { drawLayer(environment.capture.layer) }
                            }
                        }
                    }
                    layer.renderEffect = cache.effect
                    cache.key = key
                    cache.revision = revision
                }
                translate(region.left-pad,region.top-pad) {
                    scale(1f/samplingScale,1f/samplingScale,Offset.Zero) { drawLayer(layer) }
                }
            } else if (leader == null) {
                drawOutline(outline, if (environment.dark) Color(0xF0262629) else Color(0xF0F4F4F6))
            }
            val finalPress = if (leader == null) press() else 0f
            if(leader==null && finalPress>0f) scale(1f+0.045f*finalPress,1f+0.045f*finalPress,center) {
                this@onDrawWithContent.drawContent()
            } else drawContent()
        }
    }
}

// Geometry is in the glass's own coordinates; the source has 28 dp of overscan on all sides.
// RGB channels are sampled from the same opaque page capture, then composited premultiplied.
internal const val REFRACTION_SHADER = """
uniform shader uBackdrop;
uniform float2 resolution;
uniform float padding;
uniform float2 regionOrigin;
uniform float radius;
uniform float px;
uniform float dark;
uniform float tintA;
uniform float power;
uniform float lens;
uniform float press;
uniform float chroma;
uniform float2 leader;
uniform float2 follower;
uniform float2 lensHalfSize;
uniform float2 stretch;
uniform float2 touch;
// Distance and its exact gradient share the same corner-length calculation.
float3 roundSample(float2 p, float2 c, float2 hs, float r) {
    r = max(min(r, min(hs.x, hs.y)), 0.1);
    float2 relative = p-c;
    float2 q = abs(relative)-hs+r;
    float2 v = max(q,0.0);
    float len = length(v);
    float2 n = len>0.0001 ? v/len*sign(relative)
        : (q.x>q.y ? float2(sign(relative.x),0.0) : float2(0.0,sign(relative.y)));
    return float3(n,len+min(max(q.x,q.y),0.0)-r);
}
half4 main(float2 fc) {
    float2 p = fc-float2(padding)+regionOrigin;
    float2 outward;
    float d;
    if (lens<0.5) {
        float grow=1.0+0.045*press;
        float3 a=roundSample(p,resolution*0.5,resolution*0.5*grow-0.65,radius*grow-0.65);
        d=a.z;outward=a.xy;
    } else {
        float2 hs=lensHalfSize*stretch;
        float2 tailSize=lensHalfSize*0.86;
        float3 a=roundSample(p,leader,hs,hs.y);
        float3 b=roundSample(p,follower,tailSize,tailSize.y);
        float moving=clamp(abs(leader.x-follower.x)/max(lensHalfSize.x,1.0),0.0,1.0);
        float k=mix(3.0,10.0,moving)*px;
        float h=clamp(0.5+0.5*(b.z-a.z)/k,0.0,1.0);
        d=mix(b.z,a.z,h)-k*h*(1.0-h);
        float2 n=mix(b.xy,a.xy,h);
        outward=n/max(length(n),0.0001);
    }
    float coverage=1.0-smoothstep(-0.75,0.75,d);
    if(coverage<=0.0)return half4(0.0);
    float depth = max(-d, 0.0);
    float end = outward.x * outward.x;
    float bevel = mix(6.0, 15.0, end) * px;
    float edge = 1.0 - smoothstep(0.0, bevel, depth);
    float3 N = normalize(float3(outward * edge * (2.1 + 0.3 * press), 1.0));
    float thickness = mix(9.0, 27.0, end) * px * power * (1.0 + 0.18 * press);
    float3 rayR = refract(float3(0.0, 0.0, -1.0), N, 1.0 / (1.46 - 0.075 * chroma));
    float3 rayG = refract(float3(0.0, 0.0, -1.0), N, 1.0 / 1.46);
    float3 rayB = refract(float3(0.0, 0.0, -1.0), N, 1.0 / (1.46 + 0.09 * chroma));
    float2 spectral = outward * pow(edge, 1.65) * mix(0.35, 1.8, end) * px * power * chroma;
    float2 uvR = fc + rayR.xy / max(-rayR.z, 0.25) * thickness + spectral;
    float2 uvG = fc + rayG.xy / max(-rayG.z, 0.25) * thickness;
    float2 uvB = fc + rayB.xy / max(-rayB.z, 0.25) * thickness - spectral;
    // Uniform branch: without chromatic dispersion one backdrop sample is enough.
    half4 red, green, blue;
    if (chroma < 0.01) {
        green = uBackdrop.eval(uvG);
        red = green; blue = green;
    } else {
        red = uBackdrop.eval(uvR);
        green = uBackdrop.eval(uvG);
        blue = uBackdrop.eval(uvB);
    }
    float a = max(red.a, max(green.a, blue.a));
    float3 rgb = float3(red.r, green.g, blue.b);
    // Keep a consistent reading floor up to the bevel so borders never develop a dark moat.
    float3 baseTint = mix(float3(1.0), float3(0.11, 0.11, 0.13), dark);
    float3 pillTint = mix(float3(0.90, 0.92, 0.96), float3(0.22, 0.24, 0.29), dark);
    float3 tint = mix(baseTint, pillTint, step(0.5, lens));
    rgb = mix(rgb, tint * a, tintA);
    float fresnel = pow(1.0 - N.z, 2.0);
    float2 light = normalize(float2(-0.55, -0.9) + touch * press * 0.8);
    float direction = 0.55 + 0.45 * max(dot(outward, light), 0.0);
    float sheen = (1.0 - smoothstep(0.0, 2.6 * px, depth)) * mix(0.20, 0.06, dark) * direction;
    rgb = rgb * (1.0 - sheen) + float3(1.0) * a * sheen;
    float innerRim = smoothstep(0.0, 0.45 * px, depth) * (1.0 - smoothstep(0.45 * px, 1.35 * px, depth));
    float rim = innerRim * (0.52 + fresnel * 0.25) * direction;
    rgb = rgb * (1.0 - rim) + float3(1.0) * rim;
    a = a * (1.0 - rim) + rim;
    float hairline = (1.0 - smoothstep(0.0, 0.55 * px, depth)) * mix(0.075, 0.22, dark);
    float3 hairlineColor = mix(float3(0.42, 0.47, 0.56), float3(1.0), dark);
    rgb = rgb * (1.0 - hairline) + hairlineColor * hairline;
    a = a * (1.0 - hairline) + hairline;
    return half4(rgb * coverage, a * coverage);
}
"""

@RequiresApi(33)
@Composable
private fun Modifier.sdfGlassEdge(shape: Shape, dark: Boolean, tint: Color): Modifier {
    val shader = remember { RuntimeShader(GLASS_EDGE_SHADER) }
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 24.dp.toPx()
        shader.setFloatUniform("resolution", size.width, size.height)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("density", density)
        shader.setFloatUniform("dark", if (dark) 1f else 0f)
        shader.setFloatUniform("tint", tint.red, tint.green, tint.blue)
        val brush = ShaderBrush(shader)
        onDrawBehind { drawRect(brush) }
    }
}

// Both shaders return PREMULTIPLIED color, with coverage applied to RGB and alpha.
// In particular, no Fresnel/specular term may survive outside the SDF silhouette.
internal const val GLASS_EDGE_SHADER = """
uniform float2 resolution;
uniform float radius;
uniform float density;
uniform float dark;
uniform float3 tint;
float sdf(float2 p) {
    float rr = min(radius, min(resolution.x, resolution.y) * 0.5) - 0.6;
    float2 q = abs(p - resolution * 0.5) - (resolution * 0.5 - 0.6 - rr);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rr;
}
half4 main(float2 p) {
    float d = sdf(p);
    float coverage = 1.0 - smoothstep(-0.75, 0.75, d);
    if (coverage <= 0.0) return half4(0.0);
    float2 g = float2(sdf(p + float2(0.8, 0.0)) - sdf(p - float2(0.8, 0.0)),
                      sdf(p + float2(0.0, 0.8)) - sdf(p - float2(0.0, 0.8)));
    float2 n = g / max(length(g), 0.001);
    float edge = exp(-abs(d + 0.32 * density) / max(0.23 * density, 0.35));
    float soft = exp(-abs(d + 1.5 * density) / max(0.8 * density, 0.6));
    float bevel = smoothstep(-7.0 * density, -0.2 * density, d);
    float3 normal = normalize(float3(n * bevel, 1.0 - 0.84 * bevel));
    float fresnel = pow(1.0 - normal.z, 3.0);
    float light = 0.56 + 0.44 * max(dot(n, normalize(float2(-0.7, -1.0))), 0.0);
    float edgeA = edge * (0.14 + fresnel * 0.14) * light;
    float dispersionA = soft * mix(0.004, 0.006, dark);
    float3 spectral = mix(float3(0.54, 0.84, 1.0), float3(0.95, 0.72, 0.90), (n.x + 1.0) * 0.5);
    float fillA = mix(0.005, 0.008, dark);
    float3 rgb = tint * fillA;
    float a = fillA;
    rgb = spectral * dispersionA + rgb * (1.0 - dispersionA);
    a = dispersionA + a * (1.0 - dispersionA);
    rgb = float3(1.0) * edgeA + rgb * (1.0 - edgeA);
    a = edgeA + a * (1.0 - edgeA);
    return half4(rgb * coverage, a * coverage);
}
"""




