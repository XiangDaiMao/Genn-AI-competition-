package com.luma.local.ui.components

import android.graphics.RuntimeShader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import android.util.Log
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiquidGlassRenderTest {
    @get:Rule val compose = createComposeRule()

    @Test @SdkSuppress(minSdkVersion = 33)
    fun sdfOutsideRoundedShapeIsTransparentWithoutAnExternalClip() {
        compose.setContent {
            val shader = remember { RuntimeShader(GLASS_EDGE_SHADER) }
            Canvas(Modifier.size(140.dp).background(Color.Magenta).testTag("shader")) {
                shader.setFloatUniform("resolution", size.width, size.height)
                shader.setFloatUniform("radius", 36.dp.toPx())
                shader.setFloatUniform("density", density)
                shader.setFloatUniform("dark", 0f)
                shader.setFloatUniform("tint", 1f, 1f, 1f)
                drawRect(ShaderBrush(shader))
            }
        }
        val pixels = compose.onNodeWithTag("shader").captureToImage().toPixelMap()
        for ((x, y) in listOf(2 to 2, pixels.width - 3 to 2,
            2 to pixels.height - 3, pixels.width - 3 to pixels.height - 3)) {
            val color = pixels[x, y]
            assertEquals("No rectangle outside SDF", 1f, color.red, 0.025f)
            assertEquals("No highlight outside SDF", 0f, color.green, 0.025f)
            assertEquals(1f, color.blue, 0.025f)
        }
        assertTrue((0 until pixels.height / 10).maxOf { pixels[pixels.width / 2, it].green } > 0.02f)
    }

    @Test
    fun hazeAndSdfKeepForegroundContentClickable() {
        var clicks = 0
        compose.setContent {
            MaterialTheme {
                LiquidGlassScene(Modifier.size(280.dp), light = true) {
                    Box(Modifier.padding(24.dp).size(180.dp)
                        .liquidGlass(RoundedCornerShape(32.dp))
                        .clickable { clicks++ }.testTag("glass")) {
                        Text("玻璃按钮", Modifier.padding(24.dp))
                    }
                }
            }
        }
        compose.onNodeWithText("玻璃按钮").performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
        assertTrue(compose.onNodeWithTag("glass").captureToImage().width > 0)
    }

    @Test @SdkSuppress(minSdkVersion = 33)
    fun hazeSamplesAndBlursTheActualBackgroundPattern() {
        compose.setContent {
            MaterialTheme {
                val haze = rememberHazeState()
                Box(Modifier.size(220.dp)) {
                    Canvas(Modifier.fillMaxSize().hazeSource(haze)) {
                        val step = 4.dp.toPx()
                        var x = 0f
                        var black = true
                        while (x < size.width) {
                            drawRect(if (black) Color.Black else Color.White,
                                Offset(x, 0f), Size(step, size.height))
                            x += step
                            black = !black
                        }
                    }
                    Box(Modifier.padding(16.dp).fillMaxSize()
                        .liquidGlass(RoundedCornerShape(28.dp), source = haze, dark = false, blur = 8.dp, tintOpacity = 0.32f)
                        .testTag("blur"))
                }
            }
        }
        compose.waitForIdle()
        val pixels = compose.onNodeWithTag("blur").captureToImage().toPixelMap()
        val reds = (pixels.width / 4 until pixels.width * 3 / 4).map { pixels[it, pixels.height / 2].red }
        assertTrue("High-frequency stripes must be blurred", reds.max() - reds.min() < 0.30f)
        assertTrue("Must sample the source rather than draw an opaque white scrim", reds.average() in 0.40..0.90)
    }

    @Test fun lightGlassProtectsTextAgainstBlackAndWhiteBackgrounds() = verifyTextContrast(dark = false)

    @Test fun darkGlassProtectsTextAgainstBlackAndWhiteBackgrounds() = verifyTextContrast(dark = true)

    private fun verifyTextContrast(dark: Boolean) {
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                val haze = rememberHazeState()
                Box(Modifier.size(240.dp)) {
                    Canvas(Modifier.fillMaxSize().hazeSource(haze)) {
                        drawRect(Color.Black)
                        drawRect(Color.White, Offset(size.width / 2f, 0f), Size(size.width / 2f, size.height))
                    }
                    Box(Modifier.padding(12.dp).fillMaxSize()
                        .liquidGlass(RoundedCornerShape(28.dp), source = haze, dark = dark)
                        .testTag("readable-glass")) {
                        Text("可读文字", color = GlassReadability.foreground(dark), modifier = Modifier.padding(24.dp))
                    }
                }
            }
        }
        val pixels = compose.onNodeWithTag("readable-glass").captureToImage().toPixelMap()
        val backgrounds = listOf(0.20f, 0.35f, 0.65f, 0.80f).map { x ->
            pixels[(pixels.width * x).toInt(), (pixels.height * 0.70f).toInt()].toArgb()
        }
        val mainMinimum = backgrounds.minOf { ColorUtils.calculateContrast(GlassReadability.foreground(dark).toArgb(), it) }
        val secondaryMinimum = backgrounds.minOf { ColorUtils.calculateContrast(GlassReadability.secondary(dark).toArgb(), it) }
        assertTrue("Primary text must remain clearly readable: $mainMinimum", mainMinimum >= 7.0)
        assertTrue("Secondary text must not disappear into glass: $secondaryMinimum", secondaryMinimum >= 4.5)
        if (!dark) {
            val actionMinimum = backgrounds.minOf { ColorUtils.calculateContrast(GlassReadability.actionGreen.toArgb(), it) }
            assertTrue("Action labels must remain readable: $actionMinimum", actionMinimum >= 4.5)
            Log.i("LumaContrast", "actionGreen=$actionMinimum")
        }
        assertTrue(ColorUtils.calculateContrast(Color.White.toArgb(), GlassReadability.userBubble.toArgb()) >= 4.5)
        Log.i("LumaContrast", "dark=$dark primary=$mainMinimum secondary=$secondaryMinimum")
    }
}
