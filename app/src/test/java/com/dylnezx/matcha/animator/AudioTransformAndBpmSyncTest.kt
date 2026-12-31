package com.dylnezx.matcha.animator

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.effectiveSourceBpm
import com.dylnezx.matcha.animator.data.model.isTempoSynced
import com.dylnezx.matcha.animator.data.model.recalculateForTempoChange
import com.dylnezx.matcha.animator.data.model.tempoStretchRatio
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.AudioBpmDetector
import com.dylnezx.matcha.animator.engine.audio.AudioDspProcessor
import com.dylnezx.matcha.animator.engine.audio.AudioTimeStretcher
import com.dylnezx.matcha.animator.ui.editor.transform.TransformPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class AudioTransformAndBpmSyncTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun generateBeatTrackPcm(
        bpm: Float,
        durationSeconds: Float = 8f,
        sampleRate: Int = 22050,
        channels: Int = 2
    ): ShortArray {
        val totalFrames = (sampleRate * durationSeconds).toInt()
        val beatIntervalFrames = (sampleRate * 60.0 / bpm).toInt()
        val pcm = ShortArray(totalFrames * channels)
        for (f in 0 until totalFrames) {
            val posInBeat = f % beatIntervalFrames
            // Sharp kick + click transient every beat
            val kickEnv = exp(-posInBeat / (sampleRate * 0.030))
            val body = sin(2.0 * PI * 75.0 * posInBeat / sampleRate) * kickEnv
            val click = if (posInBeat < 250) sin(2.0 * PI * 1400.0 * posInBeat / sampleRate) * 0.5 else 0.0
            val sample = ((body + click) * 18000.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            for (c in 0 until channels) {
                pcm[f * channels + c] = sample
            }
        }
        return pcm
    }

    @Test
    fun `audioBpmDetector detects tempo across multiple tempos and rejects silence`() {
        val pcm120 = generateBeatTrackPcm(bpm = 120f, channels = 2)
        val detected120 = AudioBpmDetector.detectBpmFromPcm(pcm120, sampleRate = 22050, channelCount = 2)
        assertTrue("Expected ~120 BPM, got $detected120", abs(detected120 - 120f) <= 2f)

        val pcm90 = generateBeatTrackPcm(bpm = 90f, channels = 1)
        val detected90 = AudioBpmDetector.detectBpmFromPcm(pcm90, sampleRate = 22050, channelCount = 1)
        assertTrue("Expected ~90 BPM, got $detected90", abs(detected90 - 90f) <= 2f)

        val pcm140 = generateBeatTrackPcm(bpm = 140f, channels = 2)
        val detected140 = AudioBpmDetector.detectBpmFromPcm(pcm140, sampleRate = 22050, channelCount = 2)
        assertTrue("Expected ~140 BPM, got $detected140", abs(detected140 - 140f) <= 2f)

        val silent = ShortArray(22050 * 4)
        assertEquals(0f, AudioBpmDetector.detectBpmFromPcm(silent, sampleRate = 22050, channelCount = 1), 0.001f)
    }

    @Test
    fun `pitchShift preserves duration while shifting pitch and stretchAndPitchShift combines cleanly`() {
        val sr = 44100f
        val frames = 22050 // 0.5s stereo
        val input = ShortArray(frames * 2) { idx ->
            val f = idx / 2
            val s = (sin(2.0 * PI * 440.0 * f / sr) * 16000.0).toInt().toShort()
            s
        }

        val shiftedUp = AudioTimeStretcher.pitchShift(input, channelCount = 2, sampleRate = sr, semitones = 12f)
        assertEquals(input.size, shiftedUp.size)
        assertTrue("Shifted up PCM must remain audible", shiftedUp.map { abs(it.toInt()) }.average() > 1500.0)

        // Verify pitch doubled (~880 Hz -> ~2x zero-crossings in steady middle)
        fun countLeftZeroCrossings(buf: ShortArray): Int {
            var crossings = 0
            for (f in 2000 until (buf.size / 2 - 2000)) {
                val a = buf[f * 2]
                val b = buf[(f + 1) * 2]
                if ((a <= 0 && b > 0)) crossings++
            }
            return crossings
        }
        val baseCrossings = countLeftZeroCrossings(input)
        val upCrossings = countLeftZeroCrossings(shiftedUp)
        assertTrue(
            "Expected ~2x zero crossings for +12 st (base=$baseCrossings, up=$upCrossings)",
            upCrossings > baseCrossings * 1.75
        )

        val combined = AudioTimeStretcher.stretchAndPitchShift(
            pcm = input,
            channelCount = 2,
            sampleRate = sr,
            tempoRatio = 2.0f,
            pitchSemitones = -7f
        )
        assertEquals((frames / 2) * 2, combined.size)
    }

    @Test
    fun `stereo panning attenuates opposite channel and upmixes mono audio`() {
        val mono = ShortArray(1000) { 10000 }
        val (pannedLeft, chLeft) = AudioTimeStretcher.applyStereoPan(mono, channelCount = 1, pan = -1f)
        assertEquals(2, chLeft)
        assertEquals(2000, pannedLeft.size)
        assertTrue("Left channel should retain signal", pannedLeft[100] > 9000)
        assertEquals("Right channel should be silent at full left pan", 0, pannedLeft[101].toInt())

        val stereo = ShortArray(2000) { 12000 }
        val processedRight = AudioDspProcessor.process(
            pcm = stereo,
            effects = emptyList(),
            sampleRate = 44100f,
            channelCount = 2,
            pan = 1f
        )
        assertEquals("Left channel should be silent at full right pan", 0, processedRight[100].toInt())
        assertTrue("Right channel should retain signal", processedRight[101] > 11000)
    }

    @Test
    fun `all-format audioLayer tempo sync manual bpm override and serializer round-trip work cleanly`() {
        // Non-acidized MP3 with auto-detected 100 BPM synced into 125 BPM project
        val mp3Layer = AudioLayer(
            id = "aud_mp3",
            name = "track.mp3",
            transform = Transform(),
            uri = "content://media/track.mp3",
            durationMs = 6400L,
            isAcidized = false,
            syncToProjectBpm = true,
            pitchSemitones = 5f,
            pan = -0.5f,
            detectedBpm = 100f,
            sourceDurationMs = 8000L
        )
        assertEquals(100f, mp3Layer.effectiveSourceBpm(), 0.01f)
        assertTrue(mp3Layer.isTempoSynced(beatsEnabled = true, projectBpm = 125f))
        assertFalse(mp3Layer.isTempoSynced(beatsEnabled = false, projectBpm = 125f))
        assertEquals(1.25f, mp3Layer.tempoStretchRatio(beatsEnabled = true, projectBpm = 125f), 0.01f)
        assertEquals(1.0f, mp3Layer.tempoStretchRatio(beatsEnabled = false, projectBpm = 125f), 0.01f)

        // User corrects wrong detected BPM (100 -> 125)
        val corrected = mp3Layer.recalculateForTempoChange(
            oldProjectBpm = 125f,
            oldBeatsEnabled = true,
            newProjectBpm = 125f,
            newBeatsEnabled = true,
            newSourceBpm = 125f
        )
        assertEquals(125f, corrected.detectedBpm, 0.01f)
        assertEquals(8000L, corrected.durationMs)
        assertEquals(1.0f, corrected.tempoStretchRatio(beatsEnabled = true, projectBpm = 125f), 0.01f)

        // Turning Beats toggle OFF restores unstretched 1.0x duration even for synced audio
        val beatsOff = mp3Layer.recalculateForTempoChange(
            oldProjectBpm = 125f,
            oldBeatsEnabled = true,
            newProjectBpm = 125f,
            newBeatsEnabled = false
        )
        assertEquals(8000L, beatsOff.durationMs)

        // Serialization round-trip preserves pitch, pan, detectedBpm, and sourceDurationMs
        val media = MediaLayer(
            id = "vid_1",
            name = "clip.mp4",
            transform = Transform(),
            uri = "content://media/clip.mp4",
            pitchSemitones = -3.5f,
            pan = 0.75f
        )
        val proj = Project(
            id = "p_audio",
            name = "Audio Transform Test",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 8000L, listOf(mp3Layer, media))),
            bpm = 125f,
            beatsAndMeasuresEnabled = true
        )
        val json = ProjectSerializer.serializeProject(proj)
        val restored = ProjectSerializer.deserializeProject(json, "p_audio", "Audio Transform Test", 1080, 1920, 30)
        val restoredAudio = restored.scenes.first().layers[0] as AudioLayer
        val restoredMedia = restored.scenes.first().layers[1] as MediaLayer
        assertEquals(5f, restoredAudio.pitchSemitones, 0.01f)
        assertEquals(-0.5f, restoredAudio.pan, 0.01f)
        assertEquals(100f, restoredAudio.detectedBpm, 0.01f)
        assertEquals(8000L, restoredAudio.sourceDurationMs)
        assertEquals(-3.5f, restoredMedia.pitchSemitones, 0.01f)
        assertEquals(0.75f, restoredMedia.pan, 0.01f)
    }

    @Test
    fun `transformPanel gates sync button on beats toggle and lets user edit wrong bpm`() {
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "aud_ui",
                name = "synth_loop.mp3",
                transform = Transform(),
                uri = "content://synth_loop.mp3",
                durationMs = 8000L,
                detectedBpm = 90f,
                sourceDurationMs = 6000L,
                syncToProjectBpm = true
            )
        )
        var beatsToggle by mutableStateOf(false)

        composeTestRule.setContent {
            MaterialTheme {
                TransformPanel(
                    layer = currentLayer,
                    currentTimeMs = 0L,
                    durationMs = 8000L,
                    projectBpm = 120f,
                    beatsEnabled = beatsToggle,
                    onTransformChanged = {},
                    onLayerUpdated = { updated ->
                        currentLayer = updated as AudioLayer
                    }
                )
            }
        }

        // Pitch Shift and Panning sliders are displayed on Transform
        composeTestRule.onNodeWithTag("transform_pitch_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("transform_pan_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("typeable_chip_pitch_shift").assertIsDisplayed()
        composeTestRule.onNodeWithTag("typeable_chip_panning").assertIsDisplayed()

        // Sync button is NOT available when Beats toggle is off
        composeTestRule.onNodeWithTag("audio_tempo_sync_button").assertDoesNotExist()

        // Activate Beats toggle -> Sync card and button appear
        composeTestRule.runOnUiThread { beatsToggle = true }
        composeTestRule.onNodeWithTag("audio_tempo_sync_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("audio_tempo_sync_button").assertIsDisplayed()

        // Toggle Sync off and back on
        composeTestRule.onNodeWithTag("audio_tempo_sync_button").performClick()
        assertFalse(currentLayer.syncToProjectBpm)
        composeTestRule.onNodeWithTag("audio_tempo_sync_button").performClick()
        assertTrue(currentLayer.syncToProjectBpm)

        // Detected BPM (90) was wrong -> user types actual BPM (120)
        composeTestRule.onNodeWithTag("typeable_chip_actual_bpm").performClick()
        composeTestRule.onNodeWithTag("typeable_value_input").performTextReplacement("120")
        composeTestRule.onNodeWithTag("typeable_value_confirm").performClick()

        assertEquals(120f, currentLayer.detectedBpm, 0.01f)
        assertEquals(6000L, currentLayer.durationMs)
    }
}
