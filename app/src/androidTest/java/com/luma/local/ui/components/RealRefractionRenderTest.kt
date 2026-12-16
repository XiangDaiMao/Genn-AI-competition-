package com.luma.local.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.ui.theme.LumaTheme
import androidx.test.filters.SdkSuppress
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class RealRefractionRenderTest {
    @get:Rule val compose = createComposeRule()
    private var shift by mutableStateOf(0f)
    private var clicks = 0

    @After fun reset() { GlassDiagnostics.refractionEnabled = true; GlassDiagnostics.dispersionEnabled = true }

    private fun scene(pattern: Boolean, tint: Float = 0.58f, dark: Boolean = false, grayscale: Boolean = false) {
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme()) {
                LiquidGlassScene(Modifier.size(320.dp, 220.dp), light = !dark) {
                    val glass = LocalLiquidGlass.current!!
                    Canvas(Modifier.fillMaxSize().glassPageSource()) {
                        drawRect(Color.White)
                        if (pattern) {
                            val step = 13.dp.toPx()
                            var x = -step * 2 + shift
                            while (x < size.width + step) {
                                drawRect(if (grayscale) Color.Black else Color(0xFF182E58), Offset(x, 0f), Size(4.dp.toPx(), size.height)); x += step
                            }
                            var y = 0f
                            while (y < size.height) {
                                drawRect(if (grayscale) Color.Gray else Color(0xFF78A9E5), Offset(0f, y), Size(size.width, 2.dp.toPx())); y += step
                            }
                        }
                    }
                    Canvas(Modifier.offset(40.dp, 70.dp).size(240.dp, 72.dp)
                        .liquidGlass(RoundedCornerShape(36.dp), source = glass.content, blur = 0.7.dp, tintOpacity = tint)
                        .clickable { clicks++ }.testTag("lens")) {
                        drawRect(Color(0xFF0070E8), Offset(size.width * 0.45f, size.height * 0.43f),
                            Size(size.width * 0.10f, size.height * 0.14f))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun refractionDisplacesRealPageGridWhileForegroundAndCornersStayStable() {
        scene(true)
        GlassDiagnostics.refractionEnabled = false
        compose.waitForIdle()
        val flat = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        GlassDiagnostics.refractionEnabled = true
        compose.waitForIdle()
        val lens = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        var changed = 0
        for (y in 0 until lens.height) for (x in 0 until lens.width) {
            val a = flat[x,y]; val b = lens[x,y]
            if (abs(a.red-b.red)+abs(a.green-b.green)+abs(a.blue-b.blue) > 0.06f) changed++
        }
        assertTrue("UV refraction must visibly move page grid: $changed", changed > lens.width * lens.height / 100)
        android.util.Log.i("LumaOptics", "refractionChangedPixels=$changed total=${lens.width*lens.height}")
        assertEquals("Foreground must bypass the shader", Color(0xFF0070E8).toArgb(), lens[lens.width/2,lens.height/2].toArgb())
        assertEquals(flat[1,1].toArgb(), lens[1,1].toArgb())
        compose.onNodeWithTag("lens").performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun uniformPageProducesNoInventedChromaticTextureWhenRefractionChanges() {
        scene(false)
        GlassDiagnostics.refractionEnabled = false
        compose.waitForIdle()
        val flat = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        GlassDiagnostics.refractionEnabled = true
        compose.waitForIdle()
        val lens = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        var changed = 0
        for (y in 0 until lens.height) for (x in 0 until lens.width)
            if (flat[x,y].toArgb() != lens[x,y].toArgb()) changed++
        assertTrue("Flat-source negative control: $changed", changed < lens.width)
        android.util.Log.i("LumaOptics", "flatSourceChangedPixels=$changed")
    }

    @Test fun backgroundUpdatesReachStationaryGlassWithoutTogglingItsShader() {
        scene(true)
        val before = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        compose.runOnIdle { shift = 16f }
        compose.waitForIdle()
        val after = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        var changed = 0
        for (y in after.height/4 until after.height*3/4) for (x in after.width/4 until after.width*3/4)
            if (before[x,y].toArgb() != after[x,y].toArgb()) changed++
        assertTrue("Live page capture must propagate through the effect: $changed", changed > 100)
        android.util.Log.i("LumaOptics", "liveBackgroundChangedPixels=$changed")
    }

    @Test fun clearGlassStillSeparatesDarkForegroundFromWorstCaseGrid() {
        scene(true)
        val pixels = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        var minimum = 100.0
        for (y in pixels.height/3 until pixels.height*2/3) for (x in pixels.width/3 until pixels.width*2/3) {
            // Exclude the foreground control, including antialiased boundary pixels.
            if (x in (pixels.width*0.44f).toInt()..(pixels.width*0.56f).toInt() &&
                y in (pixels.height*0.42f).toInt()..(pixels.height*0.58f).toInt()) continue
            val color = pixels[x,y]
            minimum = minOf(minimum, ColorUtils.calculateContrast(GlassReadability.foreground(false).toArgb(), color.toArgb()))
        }
        assertTrue("Clear control foreground contrast: $minimum", minimum >= 4.5)
        android.util.Log.i("LumaOptics", "lightClearForegroundContrast=$minimum")
    }

    @Test fun darkClearGlassSeparatesLightForegroundFromBrightBackground() {
        scene(true, tint = 0.68f, dark = true)
        val pixels = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        var minimum = 100.0
        for (y in pixels.height/3 until pixels.height*2/3) for (x in pixels.width/3 until pixels.width*2/3) {
            if (x in (pixels.width*0.44f).toInt()..(pixels.width*0.56f).toInt() &&
                y in (pixels.height*0.42f).toInt()..(pixels.height*0.58f).toInt()) continue
            minimum = minOf(minimum, ColorUtils.calculateContrast(GlassReadability.foreground(true).toArgb(), pixels[x,y].toArgb()))
        }
        assertTrue("Dark clear foreground contrast: $minimum", minimum >= 4.5)
        android.util.Log.i("LumaOptics", "darkClearForegroundContrast=$minimum")
    }

    @Test fun dispersionCreatesRealChannelSeparationAlongAchromaticBackgroundEdges() {
        scene(true, grayscale = true)
        GlassDiagnostics.dispersionEnabled = false
        compose.waitForIdle()
        val mono = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        GlassDiagnostics.dispersionEnabled = true
        compose.waitForIdle()
        val prism = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        val unit = prism.width / 240f
        var separated = 0
        var baseline = 0
        // Stay inside the lens bevel, away from the 1.75 dp decorative rim and the foreground glyph.
        for (y in (prism.height * 0.4f).toInt() until (prism.height * 0.6f).toInt()) {
            for (x in (8 * unit).toInt() until (16 * unit).toInt()) {
                val a = mono[x,y]; val b = prism[x,y]
                if (maxOf(a.red,a.green,a.blue)-minOf(a.red,a.green,a.blue)>0.10f) baseline++
                if (maxOf(b.red,b.green,b.blue)-minOf(b.red,b.green,b.blue)>0.10f) separated++
            }
        }
        android.util.Log.i("LumaOptics", "dispersionPixels=$separated baseline=$baseline")
        assertTrue("RGB sampling must visibly split achromatic edges: $separated / $baseline", separated > baseline + 60)
    }

    @Test fun lightComposerHintRemainsReadableWithClearerMaterial() = verifyComposerHint(false)
    @Test fun darkComposerHintRemainsReadableWithClearerMaterial() = verifyComposerHint(true)

    private fun verifyComposerHint(dark: Boolean) {
        scene(true, tint = if (dark) 0.74f else 0.64f, dark = dark)
        val pixels = compose.onNodeWithTag("lens").captureToImage().toPixelMap()
        val hint = GlassReadability.foreground(dark).copy(alpha = 0.80f).toArgb()
        var minimum = 100.0
        for (fraction in listOf(0.26f,0.35f,0.65f,0.74f)) {
            val background = pixels[(pixels.width*fraction).toInt(),(pixels.height*0.65f).toInt()].toArgb()
            val actual = ColorUtils.compositeColors(hint, background)
            minimum = minOf(minimum, ColorUtils.calculateContrast(actual, background))
        }
        assertTrue("Composer hint contrast dark=$dark: $minimum", minimum >= 4.5)
        android.util.Log.i("LumaOptics", "composerHintDark=$dark contrast=$minimum")
    }

    @Test fun lightDialogSamplesTheActivityAndKeepsReadableText() = verifyGlassDialog(dark = false)

    @Test fun darkDialogSamplesTheActivityAndKeepsReadableText() = verifyGlassDialog(dark = true)

    private fun verifyGlassDialog(dark: Boolean) {
        compose.setContent {
            LumaTheme(darkTheme = dark, dynamicColor = false) {
                LumaOverlayScene {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(if (shift == 0f) Color.White else Color.Black)
                    }
                    LumaAlertDialog(
                        onDismissRequest = {},
                        confirmButton = {},
                        text = { Spacer(Modifier.size(120.dp, 48.dp).testTag("dialog-sample")) },
                    )
                }
            }
        }
        val sample = compose.onNodeWithTag("dialog-sample")
        val before = sample.captureToImage().toPixelMap()
        compose.runOnIdle { shift = 1f }
        val after = sample.captureToImage().toPixelMap()
        val x = before.width / 2
        val y = before.height / 2
        assertTrue(
            "A glass dialog must show live activity pixels: ${before[x, y].red} -> ${after[x, y].red}",
            before[x, y].red - after[x, y].red > 0.04f,
        )
        assertTrue(
            "The foreground reading area must still have at least 4.5:1 contrast",
            ColorUtils.calculateContrast(GlassReadability.foreground(dark).toArgb(), after[x, y].toArgb()) >= 4.5,
        )
    }

    @Test fun realRefractionShaderLeavesRoundedCornersTransparentWithoutAClip() {
        compose.setContent {
            val shader = remember { android.graphics.RuntimeShader(REFRACTION_SHADER) }
            Canvas(Modifier.size(160.dp, 100.dp).testTag("raw-shader")) {
                drawRect(Color.Magenta)
                shader.setInputShader("uBackdrop", android.graphics.LinearGradient(0f, 0f, size.width, 0f,
                    android.graphics.Color.WHITE, android.graphics.Color.WHITE, android.graphics.Shader.TileMode.CLAMP))
                shader.setFloatUniform("resolution", size.width, size.height)
                shader.setFloatUniform("padding", 0f)
                shader.setFloatUniform("radius", 36.dp.toPx())
                shader.setFloatUniform("px", density)
                shader.setFloatUniform("dark", 0f)
                shader.setFloatUniform("tintA", 0.58f)
                shader.setFloatUniform("power", 1f)
                shader.setFloatUniform("lens", 0f)
                shader.setFloatUniform("press", 0f)
                shader.setFloatUniform("leader", 0f, 0f)
                shader.setFloatUniform("follower", 0f, 0f)
                drawRect(androidx.compose.ui.graphics.ShaderBrush(shader))
            }
        }
        val pixels = compose.onNodeWithTag("raw-shader").captureToImage().toPixelMap()
        for ((x,y) in listOf(1 to 1, pixels.width-2 to 1, 1 to pixels.height-2, pixels.width-2 to pixels.height-2)) {
            assertEquals(Color.Magenta.toArgb(), pixels[x,y].toArgb())
        }
        assertEquals(Color.White.toArgb(), pixels[pixels.width/2,pixels.height/2].toArgb())
    }
}
