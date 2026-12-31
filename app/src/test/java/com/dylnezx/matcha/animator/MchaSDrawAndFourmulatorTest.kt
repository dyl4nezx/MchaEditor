package com.dylnezx.matcha.animator

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.MchaSDrawEngine
import com.dylnezx.matcha.animator.engine.audio.MchaSDrawPreset
import com.dylnezx.matcha.animator.engine.audio.MidiRealtimeEngine
import com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer
import com.dylnezx.matcha.animator.ui.editor.audio.MchaSDrawPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MchaSDrawAndFourmulatorTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun mchaSDrawEngine_presetsTransformsSynthesisAndRealtimeEngineWork() {
        val sine = MchaSDrawEngine.generatePreset(MchaSDrawPreset.SINE)
        val saw = MchaSDrawEngine.generatePreset(MchaSDrawPreset.SAW)
        val sq = MchaSDrawEngine.generatePreset(MchaSDrawPreset.SQUARE)
        val tri = MchaSDrawEngine.generatePreset(MchaSDrawPreset.TRIANGLE)
        val rand = MchaSDrawEngine.generatePreset(MchaSDrawPreset.RANDOM)

        assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, sine.size)
        assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, saw.size)
        assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, sq.size)
        assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, tri.size)
        assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, rand.size)

        val quietWave = sine.map { it * 0.25f }
        val normalized = MchaSDrawEngine.normalizeWavetable(quietWave)
        val peak = normalized.maxOf { abs(it) }
        assertTrue("Normalized peak should reach ~1.0, got $peak", peak > 0.98f)

        val smoothed = MchaSDrawEngine.smoothWavetable(sq, blend = 0.35f)
        // Edge jump around midpoint should be softened by circular smooth
        assertTrue("Smooth should soften square edge", abs(smoothed[0]) < 0.89f)

        val resampled = MchaSDrawEngine.resampleTo2048(saw)
        assertEquals(MchaSDrawEngine.TABLE_SIZE, resampled.size)

        val layer = MidiNoteLayer(
            id = "midi_mchasdraw",
            name = "MchaSDraw Lead",
            durationMs = 2000L,
            samplerMode = SamplerMode.MCHASDRAW,
            drawWavetable = saw,
            drawUnison = 0.5f,
            drawDetune = 0.3f,
            drawCutoff = 0.8f,
            drawReso = 0.25f,
            drawDlyTime = 0.25f,
            drawDlyMix = 0.35f,
            notes = listOf(
                MidiNoteEvent("n1", 60, 0f, 1f, 0.9f),
                MidiNoteEvent("n2", 67, 1f, 1f, 0.9f)
            )
        )

        // Offline synthesis
        val pcm = MidiSynthesizer.synthesize(layer, projectBpm = 120f, sampleRate = 44100, channelCount = 2)
        assertEquals(44100 * 2 * 2, pcm.size)
        val maxAmp = pcm.maxOf { abs(it.toInt()) }
        assertTrue("Offline MchaSDraw synthesis must be audible, maxAmp=$maxAmp", maxAmp > 500)

        // Real-time engine block rendering
        val rt = MidiRealtimeEngine(sampleRate = 44100, channels = 2)
        val block0 = rt.process(layer, startFrame = 0L, frameCount = 1024, bpm = 120f)
        val block1 = rt.process(layer, startFrame = 1024L, frameCount = 1024, bpm = 120f)
        val rtPeak = max(block0.maxOf { abs(it.toInt()) }, block1.maxOf { abs(it.toInt()) })
        assertTrue("Realtime MchaSDraw synthesis must be audible, rtPeak=$rtPeak", rtPeak > 500)
    }

    @Test
    fun projectSerializer_roundTripsMchaSDrawLayerAndParams() {
        val customWave = MchaSDrawEngine.generatePreset(MchaSDrawPreset.TRIANGLE)
        val originalLayer = MidiNoteLayer(
            id = "mcha_ser",
            name = "MchaSDraw Serialized",
            samplerMode = SamplerMode.MCHASDRAW,
            drawWavetable = customWave,
            drawAttack = 0.12f,
            drawDecay = 0.44f,
            drawSustain = 0.68f,
            drawRelease = 0.22f,
            drawCutoff = 0.77f,
            drawReso = 0.31f,
            drawUnison = 0.62f,
            drawDetune = 0.41f,
            drawVibRate = 0.55f,
            drawVibDep = 0.18f,
            drawDlyTime = 0.48f,
            drawDlyMix = 0.29f,
            drawGlide = 0.15f,
            drawVolume = 0.82f
        )
        val project = Project(
            id = "proj_mcha",
            name = "Mcha Test",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("sc_1", 4000L, listOf(originalLayer)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "proj_mcha", "Mcha Test", 1080, 1920, 30)
        val restoredLayer = restored.scenes.first().layers.first() as MidiNoteLayer

        assertEquals(SamplerMode.MCHASDRAW, restoredLayer.samplerMode)
        assertEquals(customWave.size, restoredLayer.drawWavetable.size)
        assertEquals(customWave[32], restoredLayer.drawWavetable[32], 0.001f)
        assertEquals(0.12f, restoredLayer.drawAttack, 0.001f)
        assertEquals(0.77f, restoredLayer.drawCutoff, 0.001f)
        assertEquals(0.62f, restoredLayer.drawUnison, 0.001f)
        assertEquals(0.29f, restoredLayer.drawDlyMix, 0.001f)
        assertEquals(0.82f, restoredLayer.drawVolume, 0.001f)
    }

    @Test
    fun composeUi_mchaSDrawPanelAndFourmulatorControlsUpdateState() {
        var updatedWaveSize = 0
        var lastCutoff = 0.85f
        val initialMidi = MidiNoteLayer(
            id = "ui_mcha",
            name = "UI Mcha",
            samplerMode = SamplerMode.MCHASDRAW
        )

        composeTestRule.setContent {
            MaterialTheme {
                var currentLayer by remember { mutableStateOf(initialMidi) }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MchaSDrawPanel(
                        layer = currentLayer,
                        onLayerUpdated = { updated ->
                            currentLayer = updated
                            updatedWaveSize = updated.drawWavetable.size
                            lastCutoff = updated.drawCutoff
                        }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("mchasdraw_preset_saw").performScrollTo().performClick()
        assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, updatedWaveSize)

        composeTestRule.onNodeWithTag("mchasdraw_op_smooth").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("mchasdraw_op_normalize").performScrollTo().performClick()
        assertEquals(0.85f, lastCutoff, 0.001f)
    }
}
