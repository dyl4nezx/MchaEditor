package com.dylnezx.matcha.animator

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.TextLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.computeSceneDurationMs
import com.dylnezx.matcha.animator.data.model.removeLayerRecursive
import com.dylnezx.matcha.animator.data.model.replaceLayerRecursive
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.ui.editor.timeline.TimelineView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SceneDurationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun readDurationText(): String {
        val node = composeTestRule.onNodeWithTag("timeline_duration_text", useUnmergedTree = true)
            .fetchSemanticsNode()
        return node.config[SemanticsProperties.Text].joinToString("") { it.text }
    }

    private fun parseDurationTextMs(text: String): Long {
        val parts = text.split(":", ".")
        require(parts.size == 3) { "Unexpected duration format: $text" }
        val mins = parts[0].toLong()
        val secs = parts[1].toLong()
        val centis = parts[2].toLong()
        return mins * 60_000L + secs * 1_000L + centis * 10L
    }

    @Test
    fun computeSceneDurationMs_emptySceneUsesFallback_andShortClipsNeverPadToFiveSeconds() {
        assertEquals(5000L, computeSceneDurationMs(emptyList()))

        val shortClip = MediaLayer(
            id = "clip_1",
            name = "Short Video",
            transform = Transform(),
            uri = "content://media/1",
            startTimeMs = 0L,
            durationMs = 1800L
        )
        assertEquals(1800L, computeSceneDurationMs(listOf(shortClip)))

        val ultraShort = ShapeLayer(
            id = "tiny",
            name = "Tiny",
            transform = Transform(),
            shapeType = "RECT",
            startTimeMs = 0L,
            durationMs = 50L
        )
        assertEquals(100L, computeSceneDurationMs(listOf(ultraShort)))
    }

    @Test
    fun computeSceneDurationMs_tracksMaxEndAcrossStaggeredTrimmedAndDeletedLayers() {
        val video = MediaLayer(
            id = "v1",
            name = "Clip",
            transform = Transform(),
            uri = "content://media/video",
            startTimeMs = 0L,
            durationMs = 1500L
        )
        val audio = AudioLayer(
            id = "a1",
            name = "SFX",
            transform = Transform(),
            uri = "content://media/audio",
            startTimeMs = 1000L,
            durationMs = 2200L
        )
        val initialLayers = listOf(video, audio)
        assertEquals(3200L, computeSceneDurationMs(initialLayers))

        // Trim audio shorter -> scene duration shrinks automatically
        val trimmedLayers = initialLayers.replaceLayerRecursive(audio.copy(durationMs = 800L))
        assertEquals(1800L, computeSceneDurationMs(trimmedLayers))

        // Delete staggered audio -> scene duration shrinks back to remaining 1.5s video
        val afterDelete = trimmedLayers.removeLayerRecursive("a1")
        assertEquals(1500L, computeSceneDurationMs(afterDelete))
    }

    @Test
    fun computeSceneDurationMs_respectsGroupsAndRoundTripsWithSerializer() {
        val group = GroupLayer(
            id = "grp",
            name = "Title Group",
            transform = Transform(),
            startTimeMs = 400L,
            durationMs = 2100L,
            children = listOf(
                TextLayer(
                    id = "txt",
                    name = "Title",
                    transform = Transform(),
                    startTimeMs = 400L,
                    durationMs = 2100L,
                    text = "Matcha"
                )
            )
        )
        val expectedDuration = computeSceneDurationMs(listOf(group))
        assertEquals(2500L, expectedDuration)

        val project = Project(
            id = "p_dur",
            name = "Short Project",
            lastEdited = 1234L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("sc1", expectedDuration, listOf(group)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_dur", "Short Project", 1080, 1920, 30)
        assertEquals(2500L, restored.scenes.first().durationMs)
    }

    @Test
    fun timeline_dragMovePastSceneDuration_updatesDurationLiveAndOnCommit_andShrinksBack() {
        val anchor = ShapeLayer(
            id = "anchor",
            name = "Anchor",
            transform = Transform(),
            shapeType = "RECT",
            startTimeMs = 0L,
            durationMs = 1000L
        )
        val movable = ShapeLayer(
            id = "movable",
            name = "Movable",
            transform = Transform(),
            shapeType = "RECT",
            startTimeMs = 0L,
            durationMs = 2000L
        )
        var layers by mutableStateOf<List<Layer>>(listOf(anchor, movable))
        var durationMs by mutableLongStateOf(computeSceneDurationMs(layers))

        composeTestRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .width(411.dp)
                        .height(360.dp)
                ) {
                    TimelineView(
                        layers = layers,
                        selectedLayerId = movable.id,
                        durationMs = durationMs,
                        currentTimeMs = 1500L,
                        pxPerMsState = 0.05f,
                        snapEnabledState = false,
                        clipEditMode = true,
                        onLayerUpdated = { updated ->
                            layers = layers.replaceLayerRecursive(updated)
                            durationMs = computeSceneDurationMs(layers)
                        }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(2000L, parseDurationTextMs(readDurationText()))

        // Drag right past the 2000ms scene boundary while keeping pointer down to verify live growth.
        var liveDurationAfterRightDrag = 0L
        composeTestRule.onNodeWithTag("layer_track_movable", useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(20f, 0f))
            moveBy(Offset(40f, 0f))
            moveBy(Offset(40f, 0f))
        }
        composeTestRule.waitForIdle()
        liveDurationAfterRightDrag = parseDurationTextMs(readDurationText())
        assertTrue(
            "Expected live scene duration to grow past 2500ms during move drag, got ${liveDurationAfterRightDrag}ms",
            liveDurationAfterRightDrag > 2500L
        )

        composeTestRule.onNodeWithTag("layer_track_movable", useUnmergedTree = true).performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()
        val movedLayer = layers.first { it.id == "movable" }
        assertTrue("Expected movable.startTimeMs > 500ms, got ${movedLayer.startTimeMs}", movedLayer.startTimeMs > 500L)
        assertEquals(movedLayer.startTimeMs + movedLayer.durationMs, durationMs)
        assertEquals(durationMs, parseDurationTextMs(readDurationText()))

        // Now drag back left and verify duration automatically shrinks live and on commit.
        composeTestRule.onNodeWithTag("layer_track_movable", useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(-20f, 0f))
            moveBy(Offset(-40f, 0f))
            moveBy(Offset(-60f, 0f))
        }
        composeTestRule.waitForIdle()
        val liveDurationAfterLeftDrag = parseDurationTextMs(readDurationText())
        assertTrue(
            "Expected live duration to shrink below ${movedLayer.startTimeMs + movedLayer.durationMs}ms, got ${liveDurationAfterLeftDrag}ms",
            liveDurationAfterLeftDrag < movedLayer.startTimeMs + movedLayer.durationMs
        )

        composeTestRule.onNodeWithTag("layer_track_movable", useUnmergedTree = true).performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()
        val returnedLayer = layers.first { it.id == "movable" }
        assertEquals(0L, returnedLayer.startTimeMs)
        assertEquals(2000L, durationMs)
        assertEquals(2000L, parseDurationTextMs(readDurationText()))
    }

    @Test
    fun timeline_dragRightTrimHandle_extendsPastSceneEndAndShrinksLiveAndOnCommit() {
        val anchor = ShapeLayer(
            id = "anchor",
            name = "Anchor",
            transform = Transform(),
            shapeType = "RECT",
            startTimeMs = 0L,
            durationMs = 1000L
        )
        val shape = ShapeLayer(
            id = "shape_ext",
            name = "Shape",
            transform = Transform(),
            shapeType = "RECT",
            startTimeMs = 0L,
            durationMs = 2000L
        )
        var layers by mutableStateOf<List<Layer>>(listOf(anchor, shape))
        var durationMs by mutableLongStateOf(computeSceneDurationMs(layers))

        composeTestRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .width(411.dp)
                        .height(360.dp)
                ) {
                    TimelineView(
                        layers = layers,
                        selectedLayerId = shape.id,
                        durationMs = durationMs,
                        currentTimeMs = 1500L,
                        pxPerMsState = 0.05f,
                        snapEnabledState = false,
                        clipEditMode = true,
                        onLayerUpdated = { updated ->
                            layers = layers.replaceLayerRecursive(updated)
                            durationMs = computeSceneDurationMs(layers)
                        }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(2000L, parseDurationTextMs(readDurationText()))

        // Extend right trim handle past the 2000ms scene duration.
        composeTestRule.onNodeWithTag("layer_right_trim_shape_ext", useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(20f, 0f))
            moveBy(Offset(40f, 0f))
            moveBy(Offset(40f, 0f))
        }
        composeTestRule.waitForIdle()
        val liveExtended = parseDurationTextMs(readDurationText())
        assertTrue(
            "Expected live scene duration to extend past 2800ms, got ${liveExtended}ms",
            liveExtended > 2800L
        )
        composeTestRule.onNodeWithTag("layer_right_trim_shape_ext", useUnmergedTree = true).performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()
        val extendedShape = layers.first { it.id == "shape_ext" }
        assertTrue("Expected extended shape duration > 2800ms, got ${extendedShape.durationMs}", extendedShape.durationMs > 2800L)
        assertEquals(extendedShape.startTimeMs + extendedShape.durationMs, durationMs)

        // Trim right handle far left to shrink scene duration down to the 1000ms anchor layer.
        composeTestRule.onNodeWithTag("layer_right_trim_shape_ext", useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(-30f, 0f))
            moveBy(Offset(-60f, 0f))
            moveBy(Offset(-90f, 0f))
        }
        composeTestRule.waitForIdle()
        assertEquals(1000L, parseDurationTextMs(readDurationText()))
        composeTestRule.onNodeWithTag("layer_right_trim_shape_ext", useUnmergedTree = true).performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()
        assertEquals(1000L, durationMs)
        assertEquals(1000L, parseDurationTextMs(readDurationText()))
    }

    @Test
    fun timeline_dragRightTrimHandle_finiteAudioExtendsPastSceneEndUpToSourceLimit() {
        val audio = AudioLayer(
            id = "aud_lim",
            name = "Voice",
            transform = Transform(),
            uri = "content://media/voice.wav",
            startTimeMs = 0L,
            durationMs = 1500L,
            sourceOffsetMs = 0L,
            sourceDurationMs = 2800L
        )
        var layers by mutableStateOf<List<Layer>>(listOf(audio))
        var durationMs by mutableLongStateOf(computeSceneDurationMs(layers))

        composeTestRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .width(411.dp)
                        .height(360.dp)
                ) {
                    TimelineView(
                        layers = layers,
                        selectedLayerId = audio.id,
                        durationMs = durationMs,
                        currentTimeMs = 1500L,
                        pxPerMsState = 0.05f,
                        snapEnabledState = false,
                        clipEditMode = true,
                        onLayerUpdated = { updated ->
                            layers = layers.replaceLayerRecursive(updated)
                            durationMs = computeSceneDurationMs(layers)
                        }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(1500L, parseDurationTextMs(readDurationText()))

        // Attempt to drag +3000ms past the 1500ms scene end; should extend past 1500ms and cap at sourceDurationMs=2800ms.
        composeTestRule.onNodeWithTag("layer_right_trim_aud_lim", useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(25f, 0f))
            moveBy(Offset(50f, 0f))
            moveBy(Offset(75f, 0f))
        }
        composeTestRule.waitForIdle()
        assertEquals(2800L, parseDurationTextMs(readDurationText()))
        composeTestRule.onNodeWithTag("layer_right_trim_aud_lim", useUnmergedTree = true).performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()
        assertEquals(2800L, layers.first().durationMs)
        assertEquals(2800L, durationMs)
    }
}
