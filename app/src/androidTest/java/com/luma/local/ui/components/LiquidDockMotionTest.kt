package com.luma.local.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class LiquidDockMotionTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var state: LiquidDockState
    private var width by mutableStateOf(320.dp)
    private var clicks = 0
    private var stripeOffset by mutableStateOf(0.dp)

    private fun scene(pattern: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                LiquidGlassScene(light = true) {
                    Canvas(Modifier.fillMaxSize().glassPageSource()) {
                        drawRect(Color(0xFFDDEBFF))
                        if (pattern) {
                            val stripeWidth = 18.dp.toPx()
                            var x = stripeOffset.toPx() - stripeWidth * 2
                            while (x < size.width) {
                                drawRect(Color(0xFF192334), Offset(x, 0f), Size(stripeWidth, size.height))
                                x += stripeWidth * 2
                            }
                        }
                    }
                    state = rememberLiquidDockState()
                    LiquidDockMotion(Modifier.width(width).height(76.dp).testTag("dock"), state) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            repeat(4) { index ->
                                Column(Modifier.weight(1f).height(64.dp).dockTarget(index)
                                    .clickable(onClick = dockOnActivate(index) { clicks++ }).testTag("item$index"),
                                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(IosIcons.Chat, null, tint = dockForegroundColor(index),
                                        modifier = Modifier.size(23.dp).dockForegroundFeedback(index))
                                    Text("Item $index", fontSize = 11.sp, color = dockForegroundColor(index),
                                        modifier = Modifier.dockForegroundFeedback(index))
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun restingLensUpdatesWithThePageWithoutMovingItsForeground() {
        scene(pattern = true)
        val dock = compose.onNodeWithTag("dock")
        val pose = checkNotNull(state.lastPose)
        val before = dock.captureToImage().toPixelMap()
        compose.runOnIdle { stripeOffset = 18.dp }
        val after = dock.captureToImage().toPixelMap()
        compose.runOnIdle { assertEquals(pose, state.lastPose) }

        // Inside the selected lens, below the caption and away from the curved boundary.
        val y = (pose.center.y + pose.halfSize.y * 0.83f).toInt()
        val start = (pose.center.x - pose.halfSize.x * 0.55f).toInt()
        val end = (pose.center.x + pose.halfSize.x * 0.55f).toInt()
        val changed = (start until end).count { x -> abs(before[x, y].red - after[x, y].red) > 0.08f }
        assertTrue("The resting lens must sample the current page: $changed pixels changed", changed > (end - start) / 4)
    }

    @Test fun lensFitsMeasuredButtonAndRemainsAlignedAfterWidthChange() {
        scene()
        for (panel in listOf(320.dp, 388.dp)) {
            compose.runOnIdle { width = panel }
            compose.waitForIdle()
            val parent = compose.onNodeWithTag("dock").fetchSemanticsNode().boundsInRoot
            val child = compose.onNodeWithTag("item0").fetchSemanticsNode().boundsInRoot
            compose.runOnIdle {
                assertEquals(4, state.targets.size)
                val rect = state.targets.getValue(0)
                val pose = state.lastPose!!
                assertEquals(child.center.x - parent.left, pose.center.x, 0.8f)
                assertEquals(rect.center.y, pose.center.y, 0.8f)
                assertTrue("Lens must enclose icon AND label", pose.halfSize.y * 2 >= rect.height * 0.94f)
                assertTrue(pose.halfSize.x * 2 >= rect.width * 0.94f)
            }
        }
    }

    @Test fun pointerDownInflatesBeforeAnyDragAndReleaseReturnsToRest() {
        scene()
        compose.mainClock.autoAdvance = false
        val start = state.targets.getValue(0).center
        val rest = state.lastPose!!.halfSize
        compose.onNodeWithTag("dock").performTouchInput { down(Offset(start.x, start.y)) }
        compose.mainClock.advanceTimeBy(140)
        compose.runOnIdle {
            assertEquals(DockPhase.Pressed, state.phase)
            assertTrue("DOWN must grow material immediately", state.lastPose!!.halfSize.y > rest.y * 1.10f)
            assertEquals(start.x, state.lastPose!!.center.x, 0.8f)
        }
        compose.onNodeWithTag("dock").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle {
            assertFalse(state.pressed)
            assertEquals(1, clicks)
            assertEquals(rest.y, state.lastPose!!.halfSize.y, 1.0f)
        }
    }

    @Test fun dragFollowsPointerWithBoundedTailAndCancelRestoresOriginalButton() {
        scene()
        compose.mainClock.autoAdvance = false
        val start = state.targets.getValue(0).center
        val end = state.targets.getValue(2).center + Offset(8f, 0f)
        compose.onNodeWithTag("dock").performTouchInput {
            down(Offset(start.x, start.y))
            moveTo(Offset(end.x, end.y), delayMillis = 32)
        }
        compose.mainClock.advanceTimeBy(16)
        compose.runOnIdle {
            assertEquals(DockPhase.Dragging, state.phase)
            assertEquals(end.x, state.lastPose!!.center.x, 0.8f)
            assertTrue(state.lastPose!!.tail.x < state.lastPose!!.center.x)
            assertEquals(2, state.activeIndex)
        }
        compose.onNodeWithTag("dock").performTouchInput { cancel() }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle { assertEquals(0, state.selectedIndex); assertEquals(0, clicks); assertFalse(state.pressed) }
        compose.onNodeWithTag("item3").performClick()
        compose.runOnIdle { assertEquals(3, state.selectedIndex); assertEquals(1, clicks) }
    }

    @Test fun reversingAndInterruptingReleaseNeverPullsTheLensAwayFromNewPointer() {
        scene()
        compose.mainClock.autoAdvance = false
        val first = state.targets.getValue(0).center
        val third = state.targets.getValue(2).center
        compose.onNodeWithTag("dock").performTouchInput {
            down(Offset(first.x, first.y))
            moveTo(Offset(third.x - 18f, third.y), delayMillis = 32)
            up()
        }
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithTag("dock").performTouchInput { down(Offset(first.x, first.y)) }
        compose.mainClock.advanceTimeBy(16)
        compose.runOnIdle { assertEquals(first.x, state.lastPose!!.center.x, 0.8f) }
        compose.onNodeWithTag("dock").performTouchInput {
            moveTo(Offset(third.x, third.y), delayMillis = 32)
            moveTo(Offset(first.x + 15f, first.y), delayMillis = 32)
        }
        compose.mainClock.advanceTimeBy(16)
        compose.runOnIdle { assertEquals(first.x + 15f, state.lastPose!!.center.x, 0.8f) }
        compose.onNodeWithTag("dock").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle { assertEquals(0, state.selectedIndex); assertEquals(0, clicks) }
    }
    @Test fun pullingPastEitherEndBulgesWithResistanceAndSpringsBack() {
        scene()
        compose.mainClock.autoAdvance = false
        for (index in listOf(0,3)) {
            compose.runOnIdle { state.selectedIndex=index;state.activeIndex=index }
            compose.mainClock.advanceTimeBy(1500)
            val anchor=state.targets.getValue(index).center
            val direction=if(index==0)-1f else 1f
            val rest=state.lastPose!!.halfSize
            compose.onNodeWithTag("dock").performTouchInput {
                down(anchor)
                moveTo(Offset(anchor.x+direction*150f,anchor.y),delayMillis=80)
            }
            compose.mainClock.advanceTimeBy(250)
            compose.runOnIdle {
                val pose=state.lastPose!!
                assertTrue("Lens should protrude past the end",(pose.center.x-anchor.x)*direction>4f)
                assertTrue("Resistance must keep the lens closer than the pointer",abs(pose.center.x-anchor.x)<100f)
                assertEquals("Horizontal pull must not force an upward direction",anchor.y,pose.center.y,0.8f)
                assertTrue("Edge pull should visibly bulge",pose.halfSize.y>rest.y*1.20f)
                assertEquals(index,state.activeIndex)
            }
            compose.onNodeWithTag("dock").performTouchInput { cancel() }
            compose.mainClock.advanceTimeBy(1500)
            compose.runOnIdle {
                assertEquals(index,state.selectedIndex)
                assertEquals(0f,state.edgePull,0.01f)
                assertEquals(anchor.x,state.lastPose!!.center.x,1f)
                assertEquals(rest.y,state.lastPose!!.halfSize.y,1f)
                assertEquals(0,clicks)
            }
        }
    }

    @Test fun diagonalPullTracksUpThenDownAndReturnsToItsAnchor() {
        scene()
        compose.mainClock.autoAdvance = false
        val anchor=state.targets.getValue(0).center
        compose.onNodeWithTag("dock").performTouchInput {
            down(anchor)
            moveTo(anchor + Offset(-90f,-140f),delayMillis=80)
        }
        compose.mainClock.advanceTimeBy(180)
        compose.runOnIdle {
            assertEquals(DockPhase.Dragging,state.phase)
            assertTrue(state.lastPose!!.center.x<anchor.x)
            assertTrue("Upward diagonal must follow upward",state.lastPose!!.center.y<anchor.y-5f)
            assertTrue("Vertical resistance must be bounded",anchor.y-state.lastPose!!.center.y<100f)
        }
        compose.onNodeWithTag("dock").performTouchInput {
            moveTo(anchor + Offset(-90f,140f),delayMillis=80)
        }
        compose.mainClock.advanceTimeBy(16)
        compose.runOnIdle {
            val pose=state.lastPose!!
            assertTrue("Downward reversal must follow downward immediately",pose.center.y>anchor.y+5f)
            assertTrue("Tail follows the vertical movement too",pose.tail.y<pose.center.y)
            assertEquals(0,state.activeIndex)
        }
        compose.onNodeWithTag("dock").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle {
            assertEquals(anchor.x,state.lastPose!!.center.x,1f)
            assertEquals(anchor.y,state.lastPose!!.center.y,1f)
            assertEquals(0,state.selectedIndex)
            assertEquals(0,clicks)
        }
    }

    @Test fun distantTabTapsAndReversalsNeverThrowLensBeyondTrack() {
        scene()
        compose.mainClock.autoAdvance = false
        val first=state.targets.getValue(0).center.x
        val last=state.targets.getValue(3).center.x
        compose.onNodeWithTag("item3").performClick()
        compose.mainClock.advanceTimeBy(1500)
        for (index in listOf(0,3,0)) {
            compose.onNodeWithTag("item$index").performClick()
            repeat(8) {
                compose.mainClock.advanceTimeBy(16)
                compose.runOnIdle {
                    assertTrue("A direct tab jump must not fly past either end",state.lastPose!!.center.x in (first-1f)..(last+1f))
                }
            }
        }
        compose.mainClock.advanceTimeBy(1500)
        compose.runOnIdle {assertEquals(first,state.lastPose!!.center.x,0.8f)}
    }

    @Test fun quickFarTapReleasesFromTheTouchedButtonInsteadOfTheOldAnimation() {
        scene()
        compose.mainClock.autoAdvance=false
        compose.onNodeWithTag("item3").performClick()
        compose.mainClock.advanceTimeBy(1500)
        val first=state.targets.getValue(0).center
        compose.onNodeWithTag("dock").performTouchInput { down(first) }
        compose.mainClock.advanceTimeBy(16)
        compose.runOnIdle { assertEquals(first.x,state.lastPose!!.center.x,1f) }
        compose.onNodeWithTag("dock").performTouchInput { up() }
        repeat(12) {
            compose.mainClock.advanceTimeBy(16)
            compose.runOnIdle {assertEquals("Release must not jump back toward the previous tab",first.x,state.lastPose!!.center.x,1f)}
        }
    }

}
