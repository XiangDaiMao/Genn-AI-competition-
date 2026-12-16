package com.luma.local.ui.components

import android.os.Build
import android.view.MotionEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import kotlinx.coroutines.delay
import kotlin.math.abs

internal enum class DockPhase { Idle, Pressed, Dragging, Settling }
internal data class DockPose(val center: Offset, val halfSize: Offset, val tail: Offset)

@Stable
internal class LiquidDockState {
    val targets = mutableStateMapOf<Int, Rect>()
    var coordinates: LayoutCoordinates? = null
    var phase by mutableStateOf(DockPhase.Idle)
    var selectedIndex by mutableStateOf(0)
    var activeIndex by mutableStateOf(0)
    var finger by mutableStateOf(Offset.Zero)
    var edgePull by mutableFloatStateOf(0f)
    var releaseFromDrag by mutableStateOf(false)
    var cancelled = false
    var lastPose: DockPose? = null
    val pressed get() = phase == DockPhase.Pressed || phase == DockPhase.Dragging
    fun nearest(x: Float) = targets.minByOrNull { abs(it.value.center.x - x) }?.key ?: selectedIndex
}

@Composable internal fun rememberLiquidDockState() = remember { LiquidDockState() }
private val LocalDock = staticCompositionLocalOf<LiquidDockState?> { null }
private data class DockVisuals(val center: Offset, val pressure: Float, val active: Int, val pressed: Boolean, val edge: Float = 0f)
private val LocalDockVisuals = staticCompositionLocalOf { DockVisuals(Offset.Zero, 0f, 0, false) }

/** The same measured rectangles define hit testing, the resting lens and all four icon centers. */
@Composable
internal fun Modifier.dockTarget(index: Int): Modifier {
    val state = LocalDock.current ?: return this
    return onGloballyPositioned { child ->
        val parent = state.coordinates
        if (parent?.isAttached == true && child.isAttached) {
            val center = parent.localPositionOf(child, Offset(child.size.width / 2f, child.size.height / 2f))
            val half = Offset(child.size.width / 2f, child.size.height / 2f)
            val rect = Rect(center - half, center + half)
            if (state.targets[index] != rect) state.targets[index] = rect
        }
    }
}

@Composable internal fun dockForegroundColor(index: Int): Color {
    val colors = Luma.colors
    return if (LocalDockVisuals.current.active == index) colors.accent else colors.textPrimary
}

@Composable internal fun dockOnActivate(index: Int, action: () -> Unit): () -> Unit {
    val state = LocalDock.current
    return { state?.let { it.releaseFromDrag = false; it.selectedIndex = index; it.activeIndex = index }; action() }
}

@Composable internal fun Modifier.dockForegroundFeedback(index: Int): Modifier {
    val visuals = LocalDockVisuals.current
    val target = LocalDock.current?.targets?.get(index)
    val active by animateFloatAsState(if (visuals.active == index && visuals.pressed) 1f else 0f,
        spring(dampingRatio = 0.72f, stiffness = 500f), label = "dockGlyph$index")
    val unit = LocalDensity.current.density
    return graphicsLayer {
        scaleX = 1f + (0.18f + 0.035f * abs(visuals.edge)) * active
        scaleY = 1f + (0.18f + 0.035f * abs(visuals.edge)) * active
        translationY = if (target != null)
            (-1.6f * unit + (visuals.center.y - target.center.y).coerceIn(-20f * unit, 20f * unit) * 0.30f) * active
            else -1.6f * unit * active
        translationX = if (target != null) ((visuals.center.x - target.center.x) * 0.10f)
            .coerceIn(-4f * unit, 4f * unit) * active else 0f
    }
}

/** The track and lens sample the page independently. Foreground glyphs are drawn last. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LiquidDockMotion(
    modifier: Modifier = Modifier,
    state: LiquidDockState = rememberLiquidDockState(),
    onSelectIndex: ((Int) -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val currentOnSelectIndex by rememberUpdatedState(onSelectIndex)
    val environment = LocalLiquidGlass.current!!
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    val activeRect = state.targets[if (state.pressed) state.activeIndex else state.selectedIndex]
        ?: state.targets.values.firstOrNull()
    val anchor = activeRect?.center ?: Offset.Zero
    val target = if (state.phase == DockPhase.Dragging) state.finger else anchor
    val centerMotion = remember { Animatable(anchor, Offset.VectorConverter) }
    var centerInitialized by remember { mutableStateOf(false) }
    LaunchedEffect(target, state.pressed, state.releaseFromDrag, activeRect != null) {
        if (activeRect != null) {
            if (state.pressed || !centerInitialized) {
                // Keep the release animation at the position actually drawn under the finger.
                // A quick press must never release into an old animation near another tab.
                centerMotion.snapTo(target)
                centerInitialized = true
            } else {
                centerMotion.animateTo(target,
                    spring(dampingRatio = if (state.releaseFromDrag) 0.78f else 1f, stiffness = 440f))
            }
        }
    }
    val springCenter = centerMotion.value
    // A long tab jump must not carry spring velocity beyond the end buttons.
    // Only a held edge pull can use the larger elastic travel.
    val leader = if (state.pressed || activeRect == null) target else Offset(
        springCenter.x.coerceIn(state.targets.values.minOf { it.center.x } - 5f * density,
            state.targets.values.maxOf { it.center.x } + 5f * density),
        springCenter.y.coerceIn(anchor.y - 20f * density, anchor.y + 20f * density),
    )
    val tailCenter = if (activeRect == null) Offset.Zero else {
        val animated by animateOffsetAsState(leader,
            spring(dampingRatio = 0.78f, stiffness = 190f), label = "dockFollow")
        animated
    }
    // Saturating resistance makes an end stop feel elastic without letting the lens leave the screen.
    val edgeLimit = 18f * density
    val edge by animateFloatAsState(state.edgePull / edgeLimit,
        spring(dampingRatio = 0.60f, stiffness = 380f), label = "dockEdgeBulge")
    val edgeAmount = abs(edge).coerceIn(0f, 1f)
    val pressure by animateFloatAsState(if (state.pressed) 1f else 0f,
        spring(dampingRatio = 0.75f, stiffness = 480f), label = "dockInflate")
    val halfSize = if (activeRect == null) Offset.Zero else
        Offset(activeRect.width / 2f - density, activeRect.height / 2f - density * 0.5f)
    val lag = (leader.x - tailCenter.x).coerceIn(-halfSize.x * 0.78f, halfSize.x * 0.78f)
    val verticalLag = (leader.y - tailCenter.y).coerceIn(-halfSize.y * 0.55f, halfSize.y * 0.55f)
    val follower = Offset(leader.x - lag, leader.y - verticalLag)
    val verticalMovement = (abs(verticalLag) / halfSize.y.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val movement = (abs(lag) / halfSize.x.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val stretch = Offset(1f + 0.09f * pressure + 0.20f * movement + 0.13f * edgeAmount,
        1f + 0.18f * pressure - 0.07f * movement + 0.12f * edgeAmount + 0.15f * verticalMovement)
    SideEffect { state.lastPose = if (activeRect == null) null else
        DockPose(leader, Offset(halfSize.x * stretch.x, halfSize.y * stretch.y), follower) }
    LaunchedEffect(state.pressed, state.selectedIndex) {
        if (!state.pressed) { delay(700); state.phase = DockPhase.Idle }
    }
    Box(modifier.onGloballyPositioned {
        state.coordinates = it
    }.motionEventSpy {
        if (it.actionMasked == MotionEvent.ACTION_CANCEL) state.cancelled = true
    }.pointerInput(state, density) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (state.targets.isEmpty()) return@awaitEachGesture
            state.cancelled = false
            state.edgePull = 0f
            state.releaseFromDrag = false
            var edgeHaptic = 0
            val original = state.selectedIndex
            state.activeIndex = state.nearest(down.position.x)
            state.finger = state.targets.getValue(state.activeIndex).center
            state.phase = DockPhase.Pressed
            var dragging = false
            var released = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pointer = event.changes.firstOrNull { it.id == down.id }
                    if (pointer == null || state.cancelled) break
                    if (!pointer.pressed) {
                        // Compose synthesizes ACTION_CANCEL as an already-consumed UP event.
                        if (pointer.isConsumed) { state.cancelled = true; break }
                        if (dragging) {
                            pointer.consume()
                            state.selectedIndex = state.activeIndex
                            currentOnSelectIndex?.invoke(state.activeIndex)
                        } else {
                            state.selectedIndex = state.activeIndex
                        }
                        released = true
                        break
                    }
                    val delta = pointer.position - down.position
                    // The Dock owns its gesture region: diagonal and vertical pulls stay with the lens.
                    if (!dragging && delta.getDistance() > viewConfiguration.touchSlop) {
                        dragging = true; state.phase = DockPhase.Dragging
                    }
                    if (dragging) {
                        event.changes.forEach { it.consume() }
                        val first = state.targets.values.minOf { it.center.x }
                        val last = state.targets.values.maxOf { it.center.x }
                        val clamped = pointer.position.x.coerceIn(first, last)
                        val excess = pointer.position.x - clamped
                        val pull = edgeLimit * excess / (abs(excess) + edgeLimit * 2f)
                        state.edgePull = pull
                        val edgeSide = if (abs(excess) > 12f * density) { if(excess < 0f) -1 else 1 } else 0
                        if (edgeSide != 0 && edgeSide != edgeHaptic) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        edgeHaptic = edgeSide
                        val hover = state.nearest(clamped)
                        if (hover != state.activeIndex) {
                            state.activeIndex = hover
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        val verticalLimit = 20f * density
                        val verticalPull = verticalLimit * delta.y / (abs(delta.y) + verticalLimit * 1.5f)
                        state.finger = Offset(clamped + pull, state.targets.getValue(hover).center.y + verticalPull)
                    }
                }
            } finally {
                if (!released || state.cancelled) { state.selectedIndex = original; state.activeIndex = original }
                state.edgePull = 0f
                state.releaseFromDrag = dragging
                state.phase = DockPhase.Settling
            }
        }
    }) {
        Box(
            Modifier.matchParentSize()
                .liquidGlass(
                    LumaRadius.dockShape, source = environment.content,
                    blur = GlassBlur, tintOpacity = environment.dockTintOpacity,
                    elevated = true, interactive = false, dispersion = 1.5f,
                )
                // iOS 的 Dock 是白底上的白色胶囊，靠一圈发丝描边把轮廓交代清楚。
                // 白底折射本身几乎无对比，这里补一层同款描边，液态玻璃折射仍由 shader 负责。
                .border(0.6.dp, Luma.colors.cardStroke, LumaRadius.dockShape),
        )
        if (Build.VERSION.SDK_INT >= 33 && activeRect != null) {
            Box(
                Modifier.matchParentSize().refractedPageGlass(
                    environment, LumaRadius.dockShape,
                    tintOpacity = environment.dockTintOpacity, blur = 0.1.dp, refraction = 1.15f,
                    leader = leader, follower = follower, press = { pressure },
                    lensHalfSize = halfSize, stretch = stretch, dispersion = 1.8f,
                ),
            )
        } else if (activeRect != null) {
            Canvas(Modifier.matchParentSize()) {
                val hs = Offset(halfSize.x * stretch.x, halfSize.y * stretch.y)
                drawRoundRect(environment.accent.copy(alpha = 0.12f), leader - hs,
                    androidx.compose.ui.geometry.Size(hs.x * 2f, hs.y * 2f),
                    androidx.compose.ui.geometry.CornerRadius(hs.y))
            }
        }
        val active = if (state.pressed) state.activeIndex else state.selectedIndex
        CompositionLocalProvider(
            LocalDock provides state,
            LocalDockVisuals provides DockVisuals(leader, pressure, active, state.pressed, edge),
        ) {
            Box(Modifier.matchParentSize(), content = content)
        }
    }
}


