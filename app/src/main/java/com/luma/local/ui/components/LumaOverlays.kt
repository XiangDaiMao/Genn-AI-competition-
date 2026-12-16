package com.luma.local.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius

private class OverlayCapture(val environment: LiquidGlassEnvironment) {
    var users by mutableIntStateOf(0)
}

private val LocalOverlayCapture = staticCompositionLocalOf<OverlayCapture?> { null }

/** Popup and dialog windows can sample the activity safely. Record it only while one is open. */
@Composable
internal fun LumaOverlayScene(content: @Composable () -> Unit) {
    LiquidGlassScene {
        val environment = LocalLiquidGlass.current!!
        val capture = remember(environment) {
            environment.capture.notifySeparateWindows = true
            OverlayCapture(environment)
        }
        CompositionLocalProvider(LocalOverlayCapture provides capture) {
            GlassPageContent(Modifier.fillMaxSize(), capture = capture.users > 0) { content() }
        }
    }
}

@Composable
private fun Modifier.overlayGlass(shape: Shape): Modifier {
    val overlay = LocalOverlayCapture.current
    if (overlay != null) {
        DisposableEffect(overlay) {
            overlay.users++
            onDispose { overlay.users-- }
        }
    }
    val environment = overlay?.environment ?: LocalLiquidGlass.current
    val dark = Luma.colors.isDark
    return liquidGlass(
        shape = shape,
        source = environment?.content,
        dark = dark,
        environment = environment,
        blur = 4.dp,
        tintOpacity = if (dark) 0.92f else 0.89f,
        interactive = false,
    )
}

@Composable
internal fun LumaAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    titleContentColor: Color = Luma.colors.textPrimary,
    textContentColor: Color = Luma.colors.textSecondary,
) {
    val shape = LumaRadius.heroCard
    val nested = LocalLumaNesting.current + 1
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        title = title?.let { content ->
            { CompositionLocalProvider(LocalLumaNesting provides nested, content = content) }
        },
        text = text?.let { content ->
            { CompositionLocalProvider(LocalLumaNesting provides nested, content = content) }
        },
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        modifier = Modifier.overlayGlass(shape),
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shape = shape,
    )
}

@Composable
internal fun LumaDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = LumaRadius.card
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = shape,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(Modifier.overlayGlass(shape), content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LumaModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    dragHandle: (@Composable () -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetShape = RoundedCornerShape(topStart = LumaRadius.lg, topEnd = LumaRadius.lg)
    val nested = LocalLumaNesting.current + 1
    // ModalBottomSheet applies `modifier` before its vertical offset; placing `overlayGlass`
    // inside the sheet content keeps the frosted glass surface aligned with the sheet itself.
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = Color.Transparent,
        contentColor = Luma.colors.textPrimary,
        tonalElevation = 0.dp,
        dragHandle = null,
    ) {
        CompositionLocalProvider(LocalLumaNesting provides nested) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .overlayGlass(sheetShape),
            ) {
                if (dragHandle != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        dragHandle()
                    }
                }
                content()
            }
        }
    }
}
