package com.dylnezx.matcha.animator

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.ui.editor.timeline.GridLevel
import com.dylnezx.matcha.animator.ui.editor.timeline.MAX_PX_PER_MS
import com.dylnezx.matcha.animator.ui.editor.timeline.TimelineView
import com.dylnezx.matcha.animator.ui.editor.timeline.activeLevels
import com.dylnezx.matcha.animator.ui.editor.timeline.applySnapping
import com.dylnezx.matcha.animator.ui.editor.timeline.finestGridLevel
import com.dylnezx.matcha.animator.ui.editor.timeline.snapTimelineScrubTime
import com.dylnezx.matcha.animator.ui.editor.timeline.snapToGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class TimelineGridAndTracksTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun gridSubdivisionsProgressThroughBarsBeatsSubdivisionsAndMillisecondsWithGate() {
        val bpm120 = 120f // beat = 500ms, 1/32 = 62.5ms, bar = 2000ms

        // Very zoomed out: only 1 bar fits >= 14px
        val barOnly = activeLevels(bpm = bpm120, pxPerMs = 0.01f)
        assertEquals(listOf(GridLevel.BAR), barOnly.map { it.level })
        assertEquals(2000L, snapToGrid(1200L, bpm120, pxPerMs = 0.01f))
        assertEquals(4000L, snapToGrid(3100L, bpm120, pxPerMs = 0.01f))

        // Beats level
        assertEquals(GridLevel.BEAT, finestGridLevel(bpm120, pxPerMs = 0.05f).level)
        assertEquals(1000L, snapToGrid(1200L, bpm120, pxPerMs = 0.05f))

        // 1/8 note level (250ms * 0.15 = 37.5px >= 14px, 1/16 = 18.75px >= 14px)
        assertEquals(GridLevel.EIGHTH, finestGridLevel(bpm120, pxPerMs = 0.08f).level)
        assertEquals(1250L, snapToGrid(1200L, bpm120, pxPerMs = 0.08f))

        // 1/16 note level (125ms * 0.15 = 18.75px >= 14px, 1/32 = 9.375px < 14px)
        assertEquals(GridLevel.SIXTEENTH, finestGridLevel(bpm120, pxPerMs = 0.15f).level)

        // 1/32 note level at 120 BPM (62.5ms): 100ms is NOT < 62.5ms so MS_100 must NOT activate
        val levelsAt040 = activeLevels(bpm120, pxPerMs = 0.40f).map { it.level }
        assertTrue(GridLevel.THIRTY_SECOND in levelsAt040)
        assertFalse(GridLevel.MS_100 in levelsAt040)

        // At 60 BPM (1/32 = 125ms), 100ms < 125ms so MS_100 activates once 1/32 is active
        val levelsAt60Bpm = activeLevels(bpm = 60f, pxPerMs = 0.16f).map { it.level }
        assertTrue(GridLevel.THIRTY_SECOND in levelsAt60Bpm)
        assertTrue(GridLevel.MS_100 in levelsAt60Bpm)

        // 10ms level (10 * 1.5 = 15 >= 14px)
        assertEquals(GridLevel.MS_10, finestGridLevel(bpm120, pxPerMs = 1.5f).level)
        assertEquals(1230L, snapToGrid(1234L, bpm120, pxPerMs = 1.5f))

        // 1ms level (1 * 15 = 15 >= 14px)
        assertEquals(GridLevel.MS_1, finestGridLevel(bpm120, pxPerMs = 15f).level)
        assertEquals(1234L, snapToGrid(1234L, bpm120, pxPerMs = 15f))
    }

    @Test
    fun timelineSnappingRespectsSubdivisionsAndSnapToggle() {
        val bpm = 120f
        // With Beats ON and zoomed to 1/16 (0.15 px/ms => 125ms grid)
        assertEquals(
            1250L,
            snapTimelineScrubTime(
                rawMs = 1230L,
                totalDurationMs = 10_000L,
                beatsAndMeasuresEnabled = true,
                bpm = bpm,
                pxPerMs = 0.15f,
                snapEnabled = true
            ).first
        )
        assertEquals(
            1230L,
            snapTimelineScrubTime(
                rawMs = 1230L,
                totalDurationMs = 10_000L,
                beatsAndMeasuresEnabled = true,
                bpm = bpm,
                pxPerMs = 0.15f,
                snapEnabled = false
            ).first
        )

        val snappedMove = applySnapping(
            timeMs = 1240L,
            fps = 30,
            beatsAndMeasuresEnabled = true,
            bpm = bpm,
            pxPerMs = 0.15f,
            snapEnabled = true
        )
        assertEquals(1250L, snappedMove)
    }

    @Test
    fun longProjectDeepZoomRendersVirtualizedWithoutOverflowAndUpdatesResolutionHint() {
        val layer = ShapeLayer(
            id = "s1",
            name = "Long Shape",
            transform = Transform(),
            shapeType = "CIRCLE",
            startTimeMs = 0L,
            durationMs = 10_000L
        )

        composeTestRule.setContent {
            MaterialTheme {
                TimelineView(
                    layers = listOf(layer),
                    selectedLayerId = "s1",
                    durationMs = 180_000L, // 3 minutes (would exceed 262,143 px at >=1.5 px/ms without virtualization)
                    currentTimeMs = 0L,
                    bpm = 120f,
                    beatsAndMeasuresEnabled = true
                )
            }
        }

        composeTestRule.onNodeWithTag("timeline_grid_resolution_hint").assertIsDisplayed()
        composeTestRule.onNodeWithTag("timeline_snap_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("timeline_ruler_canvas").assertIsDisplayed()
        composeTestRule.onNodeWithTag("timeline_grid_canvas").assertIsDisplayed()

        // Zoom in 22 times (* 1.5f per tap) -> reaches deep millisecond zoom up to MAX_PX_PER_MS (40 px/ms => 7,200,000 virtual px)
        repeat(22) {
            composeTestRule.onNodeWithTag("timeline_zoom_in_button").performClick()
        }
        composeTestRule.onNodeWithTag("timeline_grid_resolution_hint").assertTextContains("grid: 1ms")

        // Fit button resets back to full 3-minute project overview ("grid: 1 bar")
        composeTestRule.onNodeWithTag("timeline_zoom_fit_button").performClick()
        composeTestRule.onNodeWithTag("timeline_grid_resolution_hint").assertTextContains("grid: 1 bar")
    }

    @Test
    fun trackZoomControlsAndIndependentTrackExpansionWorkCleanly() {
        val childLayer = ShapeLayer(
            id = "child_1",
            name = "Child Rect",
            transform = Transform(),
            shapeType = "RECT",
            startTimeMs = 0L,
            durationMs = 3000L
        )
        var layers by mutableStateOf<List<Layer>>(
            listOf(
                GroupLayer(
                    id = "grp_1",
                    name = "Animated Group",
                    transform = Transform(
                        positionX = listOf(
                            Keyframe(0L, 100f),
                            Keyframe(1000L, 400f)
                        )
                    ),
                    startTimeMs = 0L,
                    durationMs = 4000L,
                    children = listOf(childLayer),
                    isExpanded = false
                )
            )
        )

        composeTestRule.setContent {
            MaterialTheme {
                TimelineView(
                    layers = layers,
                    selectedLayerId = "grp_1",
                    durationMs = 4000L,
                    bpm = 120f,
                    beatsAndMeasuresEnabled = true,
                    onLayerUpdated = { updated ->
                        layers = layers.map { if (it.id == updated.id) updated else it }
                    }
                )
            }
        }

        val initialHeight = composeTestRule.onNodeWithTag("layer_track_grp_1").getUnclippedBoundsInRoot().let {
            (it.bottom - it.top).value
        }

        // Increase track height vertically
        composeTestRule.onNodeWithTag("timeline_track_zoom_in").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("timeline_track_zoom_in").performScrollTo().performClick()
        val tallerHeight = composeTestRule.onNodeWithTag("layer_track_grp_1").getUnclippedBoundsInRoot().let {
            (it.bottom - it.top).value
        }
        assertTrue("Expected track height to grow ($initialHeight -> $tallerHeight)", tallerHeight > initialHeight + 10f)

        composeTestRule.onNodeWithTag("timeline_track_fit_all").assertDoesNotExist()

        // Expand keyframe sub-lanes independently of GroupLayer.isExpanded
        composeTestRule.onNodeWithTag("track_expanded_lanes_grp_1").assertDoesNotExist()
        composeTestRule.onNodeWithTag("layer_track_child_1").assertDoesNotExist()

        composeTestRule.onNodeWithTag("track_expand_chevron_grp_1").performClick()
        composeTestRule.onNodeWithTag("track_expanded_lanes_grp_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("track_kf_grp_1_transform:positionX_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("track_kf_grp_1_transform:positionX_1").assertIsDisplayed()
        // Child layer inside GroupLayer remains collapsed
        composeTestRule.onNodeWithTag("layer_track_child_1").assertDoesNotExist()

        // Expand GroupLayer children independently -> both child row AND keyframe sub-lanes remain visible
        composeTestRule.onNodeWithTag("toggle_group_expand_grp_1").performClick()
        composeTestRule.onNodeWithTag("layer_track_child_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("track_expanded_lanes_grp_1").assertIsDisplayed()

        // Ensure MAX_PX_PER_MS constant stays 40f as specified
        assertEquals(40f, MAX_PX_PER_MS, 0.001f)
    }
}
