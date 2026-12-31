package com.dylnezx.matcha.animator

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.TextLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.renameLayer
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.buildDefaultSnapPoints
import com.dylnezx.matcha.animator.ui.editor.common.computeSnapDotFractions
import com.dylnezx.matcha.animator.ui.editor.common.evaluateSliderSnap
import com.dylnezx.matcha.animator.ui.editor.common.snapSliderValue
import com.dylnezx.matcha.animator.ui.editor.timeline.applySnapping
import com.dylnezx.matcha.animator.ui.editor.timeline.snapTimelineScrubTime
import com.dylnezx.matcha.animator.ui.editor.effects.EffectsClipboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class TypeableSliderAndRenameTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `rotation slider snaps cleanly to standard angles`() {
        val range = -360f..360f
        assertEquals(90f, snapSliderValue(88.5f, range, "Rotation"), 0.001f)
        assertEquals(-90f, snapSliderValue(-91.2f, range, "Rotation"), 0.001f)
        assertEquals(0f, snapSliderValue(1.5f, range, "Rotation"), 0.001f)
        assertEquals(180f, snapSliderValue(179f, range, "Rotation"), 0.001f)
    }

    @Test
    fun `scale and opacity sliders snap to canonical values`() {
        val scaleRange = 0.05f..5f
        assertEquals(1.0f, snapSliderValue(1.03f, scaleRange, "Scale X"), 0.001f)
        assertEquals(2.0f, snapSliderValue(1.98f, scaleRange, "Scale Y"), 0.001f)

        val opacityRange = 0f..1f
        assertEquals(0.5f, snapSliderValue(0.51f, opacityRange, "Opacity"), 0.001f)
        assertEquals(1.0f, snapSliderValue(0.99f, opacityRange, "Opacity"), 0.001f)
    }

    @Test
    fun `effects transform audio and timeline snap cleanly to 1_00 2_00 and round anchors`() {
        // Effects ranges (1.00, 2.00, 3.00, ...)
        assertEquals(1.0f, snapSliderValue(1.04f, 0f..3f, "Amount"), 0.001f)
        assertEquals(2.0f, snapSliderValue(1.96f, 0f..3f, "Amount"), 0.001f)
        assertEquals(2.0f, snapSliderValue(2.03f, 0f..5f, "Glow"), 0.001f)
        assertEquals(3.0f, snapSliderValue(2.97f, 0.1f..10f, "Frequency"), 0.001f)
        assertEquals(20.0f, snapSliderValue(19.4f, 0f..50f, "Radius"), 0.001f)
        assertEquals(5.0f, snapSliderValue(4.8f, -12f..12f, "Strength"), 0.001f)

        // Transform & 3D ranges
        assertEquals(250f, snapSliderValue(240f, -1000f..1000f, "Position X"), 0.001f)
        assertEquals(-500f, snapSliderValue(-488f, -1000f..1000f, "Position Y"), 0.001f)
        assertEquals(45f, snapSliderValue(44.2f, 20f..90f, "FOV", snapToInt = true), 0.001f)

        // Audio / Phase ranges
        assertEquals(3.0f, snapSliderValue(2.95f, 0f..6.28f, "Phase"), 0.001f)
        assertEquals(7.0f, snapSliderValue(6.8f, -12f..12f, "Pitch"), 0.001f)

        // Timeline whole-second (00:01.00, 00:02.00, ...) magnetic snapping
        val (snapped1s, anchor1s) = snapTimelineScrubTime(1040L, 10_000L, beatsAndMeasuresEnabled = false, bpm = 120f)
        assertEquals(1000L, snapped1s)
        assertEquals(1000L, anchor1s)
        val (snapped2s, anchor2s) = snapTimelineScrubTime(1960L, 10_000L, beatsAndMeasuresEnabled = false, bpm = 120f)
        assertEquals(2000L, snapped2s)
        assertEquals(2000L, anchor2s)
        assertEquals(2000L, applySnapping(2030L, fps = 24, beatsAndMeasuresEnabled = false, bpm = 120f))
    }

    @Test
    fun `bpm slider snaps to integer and common tempos`() {
        val bpmRange = 20f..300f
        assertEquals(120f, snapSliderValue(121.5f, bpmRange, "BPM", snapToInt = true), 0.001f)
        assertEquals(140f, snapSliderValue(139.1f, bpmRange, "BPM", snapToInt = true), 0.001f)
        assertEquals(97f, snapSliderValue(97.3f, bpmRange, "BPM", snapToInt = true), 0.001f)
    }

    @Test
    fun `custom snap points snap accurately within threshold`() {
        val bitrateRange = 1f..1024f
        val bitrateSnaps = listOf(64f, 96f, 128f, 192f, 256f, 320f, 512f)
        assertEquals(
            128f,
            snapSliderValue(130f, bitrateRange, "Audio Bitrate", customSnapPoints = bitrateSnaps, snapToInt = true),
            0.001f
        )
        assertTrue(buildDefaultSnapPoints(-180f..180f, "3D Rotate X").containsAll(listOf(-90f, 0f, 90f)))
    }

    @Test
    fun `computeSnapDotFractions maps interior snap points and excludes track extremes`() {
        val opacityDots = computeSnapDotFractions(0f..1f, "Opacity")
        assertEquals(listOf(0.25f, 0.5f, 0.75f), opacityDots)

        val symmetricDots = computeSnapDotFractions(-100f..100f, "Pan")
        assertEquals(listOf(0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.75f, 0.875f), symmetricDots)

        val exactHit = evaluateSliderSnap(0.5f, 0f..1f, "Opacity")
        assertEquals(0.5f, exactHit.snappedValue, 0.0001f)
        assertNotNull(exactHit.snapPoint)
        assertEquals(0.5f, exactHit.snapPoint!!, 0.0001f)

        val nonSnapHit = evaluateSliderSnap(0.37f, 0f..1f, "Opacity")
        assertNull(nonSnapHit.snapPoint)
    }

    @Test
    fun `snappingSlider renders snap dot markings and triggers haptics when snapping`() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val fakeHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                recordedHaptics.add(hapticFeedbackType)
            }
        }
        var latestValue = 0f

        composeTestRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHapticFeedback provides fakeHaptic) {
                    var value by remember { mutableFloatStateOf(0f) }
                    SnappingSlider(
                        value = value,
                        onValueChange = {
                            value = it
                            latestValue = it
                        },
                        valueRange = 0f..1f,
                        paramName = "Opacity",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .testTag("test_snapping_slider")
                    )
                }
            }
        }

        // Dot markings overlay is rendered on the track for Opacity snap points (0.25, 0.5, 0.75)
        composeTestRule.onNodeWithTag("slider_snap_dots", useUnmergedTree = true).assertIsDisplayed()

        // Drag across track to snap points (0.25 -> 0.5 -> 0.75 -> 1.0)
        composeTestRule.onNodeWithTag("test_snapping_slider").performTouchInput {
            down(Offset(width * 0.1f, centerY))
            moveTo(Offset(width * 0.25f, centerY))
            moveTo(Offset(width * 0.50f, centerY))
            moveTo(Offset(width * 0.75f, centerY))
            up()
        }

        assertTrue("Expected slider value to advance across snap points, got $latestValue", latestValue >= 0.70f)
        assertTrue("Expected haptic feedback when snapping across dot markings", recordedHaptics.isNotEmpty())
    }

    @Test
    fun `renameLayer updates name across layer types while preserving properties`() {
        val media = MediaLayer(
            id = "m1",
            name = "Old Media",
            transform = Transform(),
            startTimeMs = 0L,
            durationMs = 3000L,
            uri = "file://clip.mp4"
        )
        val renamedMedia = media.renameLayer("Intro Shot") as MediaLayer
        assertEquals("Intro Shot", renamedMedia.name)
        assertEquals("file://clip.mp4", renamedMedia.uri)

        val text = TextLayer(
            id = "t1",
            name = "Text 1",
            transform = Transform(),
            startTimeMs = 0L,
            durationMs = 2000L,
            text = "Hello World"
        )
        val renamedText = text.renameLayer("Main Title") as TextLayer
        assertEquals("Main Title", renamedText.name)
        assertEquals("Hello World", renamedText.text)

        val audio = AudioLayer(
            id = "a1",
            name = "Track 1",
            transform = Transform(),
            startTimeMs = 0L,
            durationMs = 4000L,
            uri = "file://beat.wav"
        )
        val renamedAudio = audio.renameLayer("Drums Bus") as AudioLayer
        assertEquals("Drums Bus", renamedAudio.name)
        assertEquals("file://beat.wav", renamedAudio.uri)
    }

    @Test
    fun `EffectsClipboard copies stack and pastes with fresh unique IDs preserving parameters and keyframes`() {
        EffectsClipboard.clear()
        assertEquals(false, EffectsClipboard.hasEffects())

        val sourceEffects = listOf(
            com.dylnezx.matcha.animator.data.model.EffectModel(
                id = "effect_original_1",
                type = "Bloom",
                params = mapOf("radius" to listOf(com.dylnezx.matcha.animator.data.model.Keyframe(0L, 15f)))
            ),
            com.dylnezx.matcha.animator.data.model.EffectModel(
                id = "effect_original_2",
                type = "ColorAdjust",
                params = mapOf("brightness" to listOf(com.dylnezx.matcha.animator.data.model.Keyframe(0L, 1.2f)))
            )
        )

        EffectsClipboard.copy(sourceEffects)
        assertTrue(EffectsClipboard.hasEffects())
        assertEquals(2, EffectsClipboard.copiedEffects?.size)

        val pasted = EffectsClipboard.paste()
        assertEquals(2, pasted.size)
        // IDs must be unique and different from originals (not duplicate)
        assertTrue(pasted[0].id != "effect_original_1")
        assertTrue(pasted[1].id != "effect_original_2")
        assertTrue(pasted[0].id != pasted[1].id)
        // Effect types and parameters must be preserved
        assertEquals("Bloom", pasted[0].type)
        assertEquals(15f, pasted[0].params["radius"]?.firstOrNull()?.value)
        assertEquals("ColorAdjust", pasted[1].type)
        assertEquals(1.2f, pasted[1].params["brightness"]?.firstOrNull()?.value)

        // Test copySingle
        val singleEffect = com.dylnezx.matcha.animator.data.model.EffectModel(
            id = "effect_single_orig",
            type = "Reverb",
            params = mapOf("wet" to listOf(com.dylnezx.matcha.animator.data.model.Keyframe(0L, 0.7f)))
        )
        EffectsClipboard.copySingle(singleEffect)
        assertTrue(EffectsClipboard.hasEffects())
        assertEquals(1, EffectsClipboard.copiedEffects?.size)
        val pastedSingle = EffectsClipboard.paste()
        assertEquals(1, pastedSingle.size)
        assertEquals("Reverb", pastedSingle[0].type)
        assertTrue(pastedSingle[0].id != "effect_single_orig")

        EffectsClipboard.clear()
        assertEquals(false, EffectsClipboard.hasEffects())
    }

    @Test
    fun `project serializer and rename preserving scenes and dimensions`() {
        val initialProject = com.dylnezx.matcha.animator.data.model.Project(
            id = "proj_test_1",
            name = "Untitled Animation",
            lastEdited = 1000L,
            width = 1920,
            height = 1080,
            fps = 60,
            scenes = listOf(com.dylnezx.matcha.animator.data.model.Scene("s1", 4000L, emptyList()))
        )
        val serialized = com.dylnezx.matcha.animator.data.project.ProjectSerializer.serializeProject(initialProject)
        val entity = com.dylnezx.matcha.animator.data.db.entities.ProjectEntity(
            id = initialProject.id,
            name = initialProject.name,
            lastEdited = 1000L,
            width = 1920,
            height = 1080,
            fps = 60,
            serializedData = serialized
        )

        // Deserialize and rename
        val deserialized = com.dylnezx.matcha.animator.data.project.ProjectSerializer.deserializeProject(
            entity.serializedData,
            fallbackId = entity.id,
            fallbackName = entity.name,
            fallbackW = entity.width,
            fallbackH = entity.height,
            fallbackFps = entity.fps
        )
        val renamed = deserialized.copy(name = "Cyberpunk Intro 2026", lastEdited = 2000L)
        val newSerialized = com.dylnezx.matcha.animator.data.project.ProjectSerializer.serializeProject(renamed)
        val updatedEntity = entity.copy(name = "Cyberpunk Intro 2026", lastEdited = 2000L, serializedData = newSerialized)

        assertEquals("Cyberpunk Intro 2026", updatedEntity.name)
        val verify = com.dylnezx.matcha.animator.data.project.ProjectSerializer.deserializeProject(
            updatedEntity.serializedData,
            fallbackId = updatedEntity.id,
            fallbackName = updatedEntity.name,
            fallbackW = updatedEntity.width,
            fallbackH = updatedEntity.height,
            fallbackFps = updatedEntity.fps
        )
        assertEquals("Cyberpunk Intro 2026", verify.name)
        assertEquals(1920, verify.width)
        assertEquals(1080, verify.height)
        assertEquals(60, verify.fps)
    }

    @Test
    fun `snappingSlider provides haptics on integer steps across wide ranges`() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val fakeHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                recordedHaptics.add(hapticFeedbackType)
            }
        }

        composeTestRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHapticFeedback provides fakeHaptic) {
                    var bpm by remember { mutableFloatStateOf(120f) }
                    SnappingSlider(
                        value = bpm,
                        onValueChange = { bpm = it },
                        valueRange = 20f..300f, // span = 280 > 32
                        snapToInt = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("test_wide_range_slider")
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("test_wide_range_slider").performTouchInput {
            down(Offset(width * 0.40f, centerY))
            moveTo(Offset(width * 0.45f, centerY))
            moveTo(Offset(width * 0.50f, centerY))
            up()
        }

        assertTrue("Expected haptic feedback on integer steps across wide slider range", recordedHaptics.isNotEmpty())
    }

    @Test
    fun `snappingSlider fires continuous scrub ticks and gesture end haptics between snap points`() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val fakeHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                recordedHaptics.add(hapticFeedbackType)
            }
        }
        var capturedView: View? = null
        var finishedCalled = false

        composeTestRule.setContent {
            MaterialTheme {
                capturedView = LocalView.current
                CompositionLocalProvider(LocalHapticFeedback provides fakeHaptic) {
                    var value by remember { mutableFloatStateOf(0.05f) }
                    SnappingSlider(
                        value = value,
                        onValueChange = { value = it },
                        onValueChangeFinished = { finishedCalled = true },
                        valueRange = 0f..1f,
                        paramName = "Mix",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .testTag("test_fractional_scrub_slider")
                    )
                }
            }
        }

        // Scrub between 0.05 and 0.19 (strictly between 0.0 and 0.25 snap points)
        composeTestRule.onNodeWithTag("test_fractional_scrub_slider").performTouchInput {
            down(Offset(width * 0.06f, centerY))
            moveTo(Offset(width * 0.12f, centerY))
            moveTo(Offset(width * 0.19f, centerY))
            up()
        }

        assertTrue("Expected continuous scrub ticks + release haptic", recordedHaptics.size >= 2)
        assertTrue("Expected onValueChangeFinished callback", finishedCalled)
        assertEquals(
            HapticFeedbackConstants.GESTURE_END,
            Shadows.shadowOf(capturedView!!).lastHapticFeedbackPerformed()
        )
    }
}
