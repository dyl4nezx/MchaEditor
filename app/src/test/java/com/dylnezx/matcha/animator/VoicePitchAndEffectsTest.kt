package com.dylnezx.matcha.animator

import android.Manifest
import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.PitchCorrectionRegion
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.audio.AcidWavParser
import com.dylnezx.matcha.animator.engine.audio.ManualPitchCorrectionEngine
import com.dylnezx.matcha.animator.engine.audio.PitchCorrectionOps
import com.dylnezx.matcha.animator.engine.audio.PitchSnapMode
import com.dylnezx.matcha.animator.engine.audio.RealtimeAudioEffectChain
import com.dylnezx.matcha.animator.engine.audio.WavFileWriter
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.AutoTune
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.MusicalScaleHelper
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchDspEngine
import com.dylnezx.matcha.animator.ui.editor.audio.AudioEffectPicker
import com.dylnezx.matcha.animator.ui.editor.audio.AudioEffectsPanel
import com.dylnezx.matcha.animator.ui.editor.audio.ManualPitchCorrectionPanel
import com.dylnezx.matcha.animator.ui.editor.audio.VoiceRecorderSheet
import com.dylnezx.matcha.animator.ui.editor.common.buildDefaultSnapPoints
import com.dylnezx.matcha.animator.ui.editor.effects.VisualEffectPickerModal
import com.dylnezx.matcha.animator.ui.theme.MatchaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class VoicePitchAndEffectsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun generateMonoSine(freqHz: Float, durationSec: Float = 0.6f, sampleRate: Int = 44100): ShortArray {
        val frames = (sampleRate * durationSec).toInt()
        return ShortArray(frames) { f ->
            val t = f.toDouble() / sampleRate
            (sin(2.0 * PI * freqHz * t) * 18000.0).toInt().toShort()
        }
    }

    private fun generateStereoSine(freqHz: Float, durationSec: Float = 0.6f, sampleRate: Int = 44100): ShortArray {
        val frames = (sampleRate * durationSec).toInt()
        val out = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sampleRate
            val s = (sin(2.0 * PI * freqHz * t) * 18000.0).toInt().toShort()
            out[f * 2] = s
            out[f * 2 + 1] = s
        }
        return out
    }

    @Test
    fun pitchDsp_autoTunePullsOffPitchToneTowardTargetScaleNote() {
        val sr = 44100
        // 433 Hz is ~28 cents flat of A4 (440 Hz, MIDI 69), which is the nearest A Major note
        val input = generateStereoSine(433f, durationSec = 0.6f, sampleRate = sr)
        val at = AutoTune(
            speed = 1.0f,
            keyIndex = 9, // A
            scaleIndex = 1, // Major
            correction = 1.0f,
            humanize = 0f,
            mix = 1.0f,
            sampleRate = sr.toFloat(),
            channelCount = 2
        )
        at.process(input)

        val winSize = 2048
        val startFrame = (sr * 0.35f).toInt()
        val monoWin = FloatArray(winSize) { i ->
            input[(startFrame + i) * 2] / 32768f
        }
        val detectedHz = PitchDspEngine.detectPitchHz(monoWin, winSize, sr.toFloat())
        assertTrue("AutoTune output pitch should pull 433 Hz to 440 Hz (got $detectedHz)", detectedHz in 436f..446f)

        val chain = RealtimeAudioEffectChain(sampleRate = sr, channels = 2)
        val fx = EffectModel(
            id = "fx_at_rt",
            type = "AutoTune",
            params = AudioEffectRegistry.getDefaultParamsForEffect("AutoTune")
                .mapValues { (_, v) -> listOf(Keyframe(0L, v)) }
        )
        chain.updateEffects(listOf(fx))
        val rtBuf = generateStereoSine(425f, durationSec = 0.3f, sampleRate = sr)
        val blockFrames = 512
        var offset = 0L
        val totalFrames = rtBuf.size / 2
        while (offset + blockFrames <= totalFrames) {
            val slice = rtBuf.copyOfRange(offset.toInt() * 2, (offset.toInt() + blockFrames) * 2)
            chain.processBlock(slice, blockFrames, offset, 0L, 120f)
            assertTrue(slice.map { abs(it.toInt()) }.average() > 1000.0)
            offset += blockFrames
        }
    }

    @Test
    fun manualPitchCorrection_analyzesSegmentsAndShiftsPitchWithSerializerRoundTrip() {
        val sr = 44100
        val f1 = (sr * 0.35f).toInt()
        val gap = (sr * 0.10f).toInt()
        val f2 = (sr * 0.35f).toInt()
        val total = f1 + gap + f2
        val pcm = ShortArray(total)
        for (i in 0 until f1) {
            pcm[i] = (sin(2.0 * PI * 220.0 * i / sr) * 18000.0).toInt().toShort()
        }
        for (i in 0 until f2) {
            pcm[f1 + gap + i] = (sin(2.0 * PI * 329.63 * i / sr) * 18000.0).toInt().toShort()
        }

        val analysis = ManualPitchCorrectionEngine.analyzeAudio(pcm, sr, 1)
        assertTrue("Expected at least 2 detected pitch regions, got ${analysis.regions.size}", analysis.regions.size >= 2)
        val firstNote = analysis.regions.first()
        assertTrue("First region should be near MIDI 57 (A3), got ${firstNote.detectedMidiNote}", abs(firstNote.detectedMidiNote - 57f) < 0.6f)

        val editedRegions = listOf(firstNote.copy(targetMidiNote = 59f))
        val corrected = ManualPitchCorrectionEngine.applyPitchCorrection(pcm, sr, 1, editedRegions)
        val checkStart = (sr * 0.15f).toInt()
        val checkWin = FloatArray(2048) { i -> corrected[checkStart + i] / 32768f }
        val shiftedHz = PitchDspEngine.detectPitchHz(checkWin, 2048, sr.toFloat())
        assertTrue("Manual pitch correction should shift 220 Hz -> ~247 Hz (got $shiftedHz)", shiftedHz in 238f..256f)

        val audioLayer = AudioLayer(
            id = "aud_pitch_test",
            name = "Vocal",
            transform = Transform(),
            uri = "file:///tmp/vocal.wav",
            pitchRegions = editedRegions
        )
        val proj = Project(
            id = "p_pitch",
            name = "PitchProj",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 5000L, listOf(audioLayer)))
        )
        val json = ProjectSerializer.serializeProject(proj)
        val restored = ProjectSerializer.deserializeProject(json, "p_pitch", "PitchProj", 1080, 1920, 30)
        val restoredAudio = restored.scenes.first().layers.first() as AudioLayer
        assertEquals(1, restoredAudio.pitchRegions.size)
        assertEquals(59f, restoredAudio.pitchRegions.first().targetMidiNote, 0.01f)
    }

    @Test
    fun wavFileWriter_writesValidWavDecodableByAcidWavParser() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val outFile = File(context.cacheDir, "test_voice_capture.wav")
        if (outFile.exists()) outFile.delete()

        val writer = WavFileWriter(outFile, sampleRate = 44100, channels = 1)
        val tone = generateMonoSine(440f, durationSec = 0.25f, sampleRate = 44100)
        writer.writeSamples(tone, tone.size)
        writer.close()

        assertTrue("WAV file should exist", outFile.exists())
        assertTrue("Duration should be ~250ms", writer.durationMs() in 240L..260L)

        val (_, decoded) = AcidWavParser.decodeWavUri(context, Uri.fromFile(outFile))
        assertNotNull("AcidWavParser must decode WavFileWriter output", decoded)
        assertEquals(44100, decoded!!.sampleRate)
        assertEquals(1, decoded.channelCount)
        assertEquals(tone.size, decoded.pcm.size)
        outFile.delete()
    }

    @Test
    fun audioEffectPicker_keepsCategoriesAndListsSeparateEffects() {
        var pickedAudioId: String? = null
        composeRule.setContent {
            MatchaTheme {
                AudioEffectPicker(
                    onEffectSelected = { pickedAudioId = it },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("audio_category_Pitch & Voice").performScrollTo().performClick()
        composeRule.onNodeWithTag("audio_effect_item_AutoTune").performScrollTo().assertIsDisplayed().performClick()
        assertEquals("AutoTune", pickedAudioId)
    }

    @Test
    fun visualEffectPicker_keepsCategoriesAndListsSeparateEffects() {
        var pickedVisualId: String? = null
        composeRule.setContent {
            MatchaTheme {
                VisualEffectPickerModal(
                    onEffectSelected = { pickedVisualId = it.id },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("visual_category_Glow").performScrollTo().performClick()
        composeRule.onNodeWithTag("visual_effect_item_Bloom").performScrollTo().assertIsDisplayed().performClick()
        assertEquals("Bloom", pickedVisualId)
    }

    @Test
    fun autoTuneControls_renderAndUpdateKeyScaleAndParameters() {
        val atEffect = EffectModel(
            id = "fx_at_1",
            type = "AutoTune",
            params = AudioEffectRegistry.getDefaultParamsForEffect("AutoTune")
                .mapValues { (_, v) -> listOf(Keyframe(0L, v)) }
        )
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "voc_1",
                name = "Lead Vocal",
                transform = Transform(),
                effects = listOf(atEffect),
                uri = ""
            )
        )

        composeRule.setContent {
            MatchaTheme {
                AudioEffectsPanel(
                    layer = currentLayer,
                    onLayerUpdated = { currentLayer = it as AudioLayer }
                )
            }
        }
        composeRule.onNodeWithTag("autotune_key_9").performScrollTo().performClick()
        composeRule.onNodeWithTag("autotune_scale_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("audio_param_slider_RetuneSpeed").performScrollTo().assertIsDisplayed()
        assertEquals(9f, currentLayer.effects.first().params["Key"]?.first()?.value ?: -1f, 0.01f)
        assertEquals(1f, currentLayer.effects.first().params["Scale"]?.first()?.value ?: -1f, 0.01f)
    }

    @Test
    fun manualPitchCorrectionPanel_selectsBlobShiftsAndSnaps() {
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "voc_2",
                name = "Vocal Track",
                transform = Transform(),
                uri = "",
                pitchRegions = listOf(
                    PitchCorrectionRegion("reg1", 0L, 400L, 69.2f, 69.2f)
                )
            )
        )

        composeRule.setContent {
            MatchaTheme {
                ManualPitchCorrectionPanel(
                    layer = currentLayer,
                    onLayerUpdated = { currentLayer = it }
                )
            }
        }
        composeRule.onNodeWithTag("pitch_correction_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("pitch_blob_reg1").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("pitch_shift_up_st").performClick()
        assertEquals(70.2f, currentLayer.pitchRegions.first().targetMidiNote, 0.01f)

        composeRule.onNodeWithTag("pitch_snap_all_button").performClick()
        val snappedExpected = MusicalScaleHelper.snapMidiToScale(69.2f, 0, 0)
        assertEquals(snappedExpected, currentLayer.pitchRegions.first().targetMidiNote, 0.01f)
    }

    @Test
    fun voiceRecorderSheet_showsPermissionGateWhenDenied() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        composeRule.setContent {
            MatchaTheme {
                VoiceRecorderSheet(
                    onSaveRecording = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("voice_grant_permission_button").assertIsDisplayed()
    }

    @Test
    fun voiceRecorderSheet_showsRecorderControlsWhenPermissionGranted() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        composeRule.setContent {
            MatchaTheme {
                VoiceRecorderSheet(
                    onSaveRecording = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("voice_record_name_input").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_record_timer").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_record_waveform").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_record_toggle_button").assertIsDisplayed()
    }

    @Test
    fun pitchCorrectionOps_legatoCopyPasteStretchAndMarqueeRectWork() {
        val r1 = PitchCorrectionRegion("p1", 0L, 250L, 60f, 60f)
        val r2 = PitchCorrectionRegion("p2", 500L, 800L, 64f, 64f)
        val r3 = PitchCorrectionRegion("p3", 1200L, 1600L, 67f, 67f)

        val legato = PitchCorrectionOps.applyLegato(listOf(r1, r2, r3))
        assertEquals(500L, legato[0].endMs)
        assertEquals(1200L, legato[1].endMs)
        assertEquals(1600L, legato[2].endMs)

        val copied = PitchCorrectionOps.copyRegions(listOf(r1, r2, r3), setOf("p1", "p2"))
        assertEquals(2, copied.size)
        val (pastedList, newIds) = PitchCorrectionOps.pasteRegions(listOf(r1, r2, r3), copied)
        assertEquals(5, pastedList.size)
        assertEquals(2, newIds.size)
        val pastedOnly = pastedList.filter { it.id in newIds }.sortedBy { it.startMs }
        assertEquals(1600L, pastedOnly[0].startMs)
        assertEquals(2100L, pastedOnly[1].startMs)

        val lenStretched = PitchCorrectionOps.stretchRegionLength(
            regions = listOf(r1, r2),
            targetIds = setOf("p1"),
            origDurationsMs = mapOf("p1" to 250L),
            deltaMs = 150L
        )
        assertEquals(400L, lenStretched[0].endMs - lenStretched[0].startMs)

        val (speedScaled, mult) = PitchCorrectionOps.stretchRegionSpeed(
            origRegionsSnapshot = listOf(r1, r2),
            targetIds = setOf("p1", "p2"),
            anchorMs = 0L,
            origSpanMs = 800L,
            deltaMs = -400L
        )
        assertEquals(2.0f, mult, 0.05f)
        assertEquals(250L, speedScaled[1].startMs)
        assertEquals(400L, speedScaled[1].endMs)

        val rectSelected = PitchCorrectionOps.selectRegionsInRect(
            regions = listOf(r1, r2, r3),
            minMs = 400L,
            maxMs = 900L,
            minMidi = 62f,
            maxMidi = 66f
        )
        assertEquals(setOf("p2"), rectSelected)
    }

    @Test
    fun pitchCorrectionPanel_expandLegatoCopyPasteAndHandlesWork() {
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "voc_midi_1",
                name = "Lead Vox",
                transform = Transform(),
                uri = "",
                durationMs = 3000L,
                pitchRegions = listOf(
                    PitchCorrectionRegion("r1", 0L, 300L, 60f, 60f),
                    PitchCorrectionRegion("r2", 800L, 1200L, 64f, 64f)
                )
            )
        )

        composeRule.setContent {
            MatchaTheme {
                ManualPitchCorrectionPanel(
                    layer = currentLayer,
                    onLayerUpdated = { currentLayer = it }
                )
            }
        }

        // Expand into fullscreen dialog
        composeRule.onNodeWithTag("pitch_expand_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pitch_expanded_dialog").assertIsDisplayed()

        // Paste disabled until Copy is pressed
        composeRule.onNodeWithTag("pitch_paste_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("pitch_legato_button").assertIsEnabled().performClick()
        assertEquals(800L, currentLayer.pitchRegions.first { it.id == "r1" }.endMs)

        // Copy & Paste duplicates pitch regions cleanly
        composeRule.onNodeWithTag("pitch_copy_button").performClick()
        composeRule.onNodeWithTag("pitch_paste_button").assertIsEnabled().performClick()
        assertEquals(3, currentLayer.pitchRegions.size)

        // Drag right-mid length handle on r2 rightward -> stretches duration
        val beforeR2Dur = currentLayer.pitchRegions.first { it.id == "r2" }.let { it.endMs - it.startMs }
        composeRule.onNodeWithTag("pitch_blob_length_handle_r2").performTouchInput {
            swipeRight(startX = center.x, endX = center.x + 120f, durationMillis = 200L)
        }
        composeRule.waitForIdle()
        val afterR2Dur = currentLayer.pitchRegions.first { it.id == "r2" }.let { it.endMs - it.startMs }
        assertTrue("Expected r2 duration to increase ($beforeR2Dur -> $afterR2Dur)", afterR2Dur > beforeR2Dur)

        // Drag phrase speed handle leftward -> compresses the active pasted region's duration
        val pastedId = currentLayer.pitchRegions.last().id
        val beforePastedDur = currentLayer.pitchRegions.first { it.id == pastedId }.let { it.endMs - it.startMs }
        composeRule.onNodeWithTag("pitch_phrase_speed_handle").performTouchInput {
            down(center)
            moveBy(Offset(-160f, 0f))
            up()
        }
        composeRule.waitForIdle()
        val afterPastedDur = currentLayer.pitchRegions.first { it.id == pastedId }.let { it.endMs - it.startMs }
        assertTrue("Expected pasted region duration to compress ($beforePastedDur -> $afterPastedDur)", afterPastedDur < beforePastedDur)

        // Delete pasted region to clear selection, then drag r1 right-down speed handle leftward -> compresses phrase (shifts r2 earlier)
        composeRule.onNodeWithTag("pitch_delete_selected_button").performClick()
        assertEquals(2, currentLayer.pitchRegions.size)
        val beforeR2Start = currentLayer.pitchRegions.first { it.id == "r2" }.startMs
        composeRule.onNodeWithTag("pitch_blob_speed_handle_r1").performTouchInput {
            down(center)
            moveBy(Offset(-160f, 0f))
            up()
        }
        composeRule.waitForIdle()
        val afterR2Start = currentLayer.pitchRegions.first { it.id == "r2" }.startMs
        assertTrue("Expected r2 startMs to shift earlier ($beforeR2Start -> $afterR2Start)", afterR2Start < beforeR2Start)

        // Collapse returns cleanly
        composeRule.onNodeWithTag("pitch_collapse_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pitch_expand_button").assertIsDisplayed()
    }

    @Test
    fun pitchCorrectionPanel_holdBlankTwoSeconds_spreadMarqueeSelectsMultipleBlobs() {
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "voc_marquee",
                name = "Marquee Vox",
                transform = Transform(),
                uri = "",
                durationMs = 2000L,
                pitchRegions = listOf(
                    PitchCorrectionRegion("m1", 300L, 650L, 64f, 64f),
                    PitchCorrectionRegion("m2", 750L, 1100L, 62f, 62f),
                    PitchCorrectionRegion("m3", 1500L, 1850L, 71f, 71f)
                )
            )
        )

        composeRule.setContent {
            MatchaTheme {
                ManualPitchCorrectionPanel(
                    layer = currentLayer,
                    onLayerUpdated = { currentLayer = it },
                    marqueeHoldTimeoutMs = 2000L
                )
            }
        }

        // Open expanded view so canvas bounds are spacious
        composeRule.onNodeWithTag("pitch_expand_button").performClick()
        composeRule.waitForIdle()

        val rowPx = with(composeRule.density) { 26.dp.toPx() }
        // Blank area at top-left (x=10px, y=10px -> high MIDI ~75, time ~20ms; no blob there)
        val blankStart = Offset(10f, 10f)
        // Spread down across row ~15 (MIDI ~60) and rightward (~250px -> >1200ms)
        val spreadEnd = Offset(260f, rowPx * 18f)

        composeRule.onNodeWithTag("pitch_roll_grid").performTouchInput {
            down(blankStart)
        }
        composeRule.mainClock.advanceTimeBy(2050L)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pitch_selection_marquee").assertIsDisplayed()
        composeRule.onNodeWithTag("pitch_roll_grid").performTouchInput {
            moveTo(spreadEnd)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pitch_selection_marquee").assertIsDisplayed()

        composeRule.onNodeWithTag("pitch_roll_grid").performTouchInput {
            up()
        }
        composeRule.waitForIdle()

        // Delete selected button should delete the marquee-selected blobs
        composeRule.onNodeWithTag("pitch_delete_selected_button").assertIsDisplayed().performClick()
        assertTrue("Expected at least m3 to remain after marquee delete", currentLayer.pitchRegions.size < 3)
    }

    @Test
    fun pitchCorrectionMethods_psolaAndPhaseVocoderShiftPitchWhilePreservingFormants() {
        val sr = 44100
        val frames = (sr * 0.7f).toInt()
        // Synthesize a harmonic vowel at F0 = 150 Hz with a resonant vocal formant centered at 900 Hz
        val f0 = 150.0
        val formantFreq = 900.0
        val w0 = (2.0 * PI * formantFreq / sr).toFloat()
        val q = 4.2f
        val alpha = kotlin.math.sin(w0) / (2f * q)
        val b0 = alpha / (1f + alpha)
        val b2 = -alpha / (1f + alpha)
        val a1 = (-2f * kotlin.math.cos(w0)) / (1f + alpha)
        val a2 = (1f - alpha) / (1f + alpha)

        val vowelPcm = ShortArray(frames)
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        for (f in 0 until frames) {
            val ph = (f * f0 / sr) % 1.0
            // Pulse/saw excitation with gentle fundamental + rich harmonics around 900Hz
            val exc = ((2.0 * ph - 1.0) * 0.65 + sin(2.0 * PI * ph) * 0.35).toFloat()
            val bp = b0 * exc + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = exc; y2 = y1; y1 = bp
            val mixed = exc * 0.25f + bp * 2.2f
            vowelPcm[f] = (mixed * 12000f).toInt().coerceIn(-32767, 32767).toShort()
        }

        val detectedF0Midi = 50.2f // ~150 Hz
        val targetUp7Midi = 57.2f  // +7 semitones -> ~224.7 Hz (a uncompensated shift would push formant 900->1350Hz)
        val reg = PitchCorrectionRegion("vowel_1", 0L, 700L, detectedF0Midi, targetUp7Midi)

        for (method in com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod.entries) {
            val out = ManualPitchCorrectionEngine.applyPitchCorrection(
                pcm = vowelPcm,
                sampleRate = sr,
                channelCount = 1,
                regions = listOf(reg),
                method = method
            )
            assertEquals("Output length should match input for $method", vowelPcm.size, out.size)

            val checkStart = (sr * 0.25f).toInt()
            val checkWin = FloatArray(2048) { i -> out[checkStart + i] / 32768f }
            val outPitch = PitchDspEngine.detectPitchHz(checkWin, 2048, sr.toFloat(), minHz = 80f, maxHz = 500f)
            assertTrue(
                "$method should shift 150 Hz -> ~225 Hz (got $outPitch Hz)",
                outPitch in 212f..240f
            )

            // Verify formant energy remains concentrated around original 900 Hz rather than shifting to 1350 Hz
            val origFormantBandEnergy = bandPassRms(out, checkStart, 4096, sr.toFloat(), 900f, 3.0f)
            val shiftedFormantBandEnergy = bandPassRms(out, checkStart, 4096, sr.toFloat(), 1450f, 3.0f)
            assertTrue(
                "$method must preserve 900 Hz vocal formant ($origFormantBandEnergy > $shiftedFormantBandEnergy * 1.15)",
                origFormantBandEnergy > shiftedFormantBandEnergy * 1.15f
            )
        }
    }

    @Test
    fun autoTuneAndManualPitchMethodUi_switchBetweenPsolaAndPhaseVocoderAndPersist() {
        val sr = 44100
        // AutoTune Phase Vocoder method pulls flat tone to 440 Hz
        val pvInput = generateStereoSine(431f, durationSec = 0.6f, sampleRate = sr)
        val atPv = AutoTune(
            speed = 1.0f,
            keyIndex = 9,
            scaleIndex = 1,
            correction = 1.0f,
            humanize = 0f,
            mix = 1.0f,
            sampleRate = sr.toFloat(),
            channelCount = 2,
            pitchMethod = com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod.PHASE_VOCODER
        )
        atPv.process(pvInput)
        val startF = (sr * 0.35f).toInt()
        val pvWin = FloatArray(2048) { i -> pvInput[(startF + i) * 2] / 32768f }
        val pvHz = PitchDspEngine.detectPitchHz(pvWin, 2048, sr.toFloat())
        assertTrue("AutoTune Phase Vocoder should pull 431 Hz -> 440 Hz (got $pvHz)", pvHz in 434f..447f)

        // Serializer preserves pitchCorrectionMethod
        val audioLayer = AudioLayer(
            id = "aud_method_test",
            name = "VocalMethod",
            transform = Transform(),
            uri = "",
            pitchCorrectionMethod = "PHASE_VOCODER"
        )
        val proj = Project(
            id = "p_method",
            name = "MethodProj",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 5000L, listOf(audioLayer)))
        )
        val restored = ProjectSerializer.deserializeProject(
            ProjectSerializer.serializeProject(proj),
            "p_method", "MethodProj", 1080, 1920, 30
        )
        assertEquals(
            "PHASE_VOCODER",
            (restored.scenes.first().layers.first() as AudioLayer).pitchCorrectionMethod
        )

        // UI chips update both AutoTune PitchMethod and ManualPitchCorrectionPanel layer method
        val atEffect = EffectModel(
            id = "fx_at_method",
            type = "AutoTune",
            params = AudioEffectRegistry.getDefaultParamsForEffect("AutoTune")
                .mapValues { (_, v) -> listOf(Keyframe(0L, v)) }
        )
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "voc_method_ui",
                name = "Lead",
                transform = Transform(),
                effects = listOf(atEffect),
                uri = ""
            )
        )
        var showManualPanel by mutableStateOf(false)
        composeRule.setContent {
            MatchaTheme {
                if (!showManualPanel) {
                    AudioEffectsPanel(
                        layer = currentLayer,
                        onLayerUpdated = { currentLayer = it as AudioLayer }
                    )
                } else {
                    ManualPitchCorrectionPanel(
                        layer = currentLayer,
                        onLayerUpdated = { currentLayer = it }
                    )
                }
            }
        }
        composeRule.onNodeWithTag("autotune_method_1").performScrollTo().performClick()
        assertEquals(1f, currentLayer.effects.first().params["PitchMethod"]?.first()?.value ?: -1f, 0.01f)

        showManualPanel = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pitch_method_1").performScrollTo().performClick()
        assertEquals("PHASE_VOCODER", currentLayer.pitchCorrectionMethod)
    }

    private fun bandPassRms(pcm: ShortArray, start: Int, len: Int, sr: Float, centerHz: Float, q: Float): Float {
        val w0 = (2.0 * PI * centerHz / sr).toFloat()
        val alpha = kotlin.math.sin(w0) / (2f * q)
        val a0 = 1f + alpha
        val b0 = alpha / a0
        val b2 = -alpha / a0
        val a1 = (-2f * kotlin.math.cos(w0)) / a0
        val a2 = (1f - alpha) / a0
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        var sumSq = 0.0
        val warmUp = len / 4
        for (i in 0 until len) {
            val x = pcm[(start + i).coerceIn(0, pcm.lastIndex)] / 32768f
            val y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            if (i >= warmUp) sumSq += y * y
        }
        return kotlin.math.sqrt(sumSq / (len - warmUp)).toFloat()
    }

    @Test
    fun pitchSnapMode_snapsToScaleSemitoneAndOff_andSemitoneSliderHasMusicalAnchors() {
        // C Major (key=0, scale=1): 61.3 is C#4+30c -> snaps to 62 (D4) or 60 (C4), not C#4
        val scaleSnapped = PitchCorrectionOps.snapPitchMidi(61.3f, PitchSnapMode.SCALE, keyIndex = 0, scaleIndex = 1)
        assertTrue("Expected C Major note (60 or 62), got $scaleSnapped", scaleSnapped == 60f || scaleSnapped == 62f)

        // Semitone mode snaps to 61 (C#4)
        assertEquals(61f, PitchCorrectionOps.snapPitchMidi(61.3f, PitchSnapMode.SEMITONE, keyIndex = 0, scaleIndex = 1), 0.001f)

        // Off mode leaves fractional cents untouched
        assertEquals(61.3f, PitchCorrectionOps.snapPitchMidi(61.3f, PitchSnapMode.OFF, keyIndex = 0, scaleIndex = 1), 0.001f)

        // PitchShift "Semitones" slider default snap points include octave/fifth/fourth anchors
        val anchors = buildDefaultSnapPoints(-24f..24f, "Semitones")
        assertTrue(anchors.containsAll(listOf(-12f, -7f, -5f, 0f, 5f, 7f, 12f)))
    }

    @Test
    fun manualPitchCorrection_dragSnapsPitch_andStraightenSliderWorksCollapsedAndExpanded() {
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "voc_snap_straight",
                name = "Lead Vox",
                transform = Transform(),
                uri = "",
                durationMs = 1500L,
                pitchRegions = listOf(
                    PitchCorrectionRegion("s1", 100L, 800L, 60f, 60f, correctionAmount = 1f, pitchDriftScale = 1f)
                )
            )
        )

        composeRule.setContent {
            MatchaTheme {
                ManualPitchCorrectionPanel(
                    layer = currentLayer,
                    onLayerUpdated = { currentLayer = it }
                )
            }
        }

        // Select C Major scale (Scale mode is default)
        composeRule.onNodeWithTag("pitch_scale_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("pitch_snap_mode_scale").performScrollTo().assertIsDisplayed()

        // Drag blob upward ~2.2 rows -> should snap cleanly to an integer C Major MIDI note
        val rowPx = with(composeRule.density) { 22.dp.toPx() }
        composeRule.onNodeWithTag("pitch_blob_s1").performTouchInput {
            down(center)
            moveBy(Offset(0f, -rowPx * 2.2f))
            up()
        }
        composeRule.waitForIdle()
        val draggedScaleNote = currentLayer.pitchRegions.first().targetMidiNote
        assertEquals("Scale snap should land on whole MIDI note", kotlin.math.round(draggedScaleNote), draggedScaleNote, 0.001f)
        val majorIntervals = MusicalScaleHelper.scaleIntervals(1).toSet()
        assertTrue(
            "Expected dragged note ($draggedScaleNote) to be inside C Major",
            ((draggedScaleNote.toInt() % 12) + 12) % 12 in majorIntervals
        )

        // Straighten slider in collapsed mode: drag to 100% -> pitchDriftScale becomes 0f
        composeRule.onNodeWithTag("pitch_straighten_slider").performScrollTo().performTouchInput {
            down(Offset(left, centerY))
            moveTo(Offset(right, centerY))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(0f, currentLayer.pitchRegions.first().pitchDriftScale, 0.02f)

        // Expand mode: Straighten slider must also be visible and draggable back to 0% (natural drift = 1f)
        composeRule.onNodeWithTag("pitch_expand_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pitch_straighten_slider").assertIsDisplayed().performTouchInput {
            down(Offset(right - 12f, centerY))
            moveTo(Offset(centerX, centerY))
            moveTo(Offset(left - 24f, centerY))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(1f, currentLayer.pitchRegions.first().pitchDriftScale, 0.02f)
    }

    @Test
    fun manualPitchCorrectionEngine_straightenToneReducesVibratoPitchSpread() {
        val sr = 44100
        val frames = (sr * 0.8f).toInt()
        val baseHz = 330.0
        val vibratoHz = 5.0
        val vibratoSemitones = 0.65
        var phase = 0.0
        val vibratoPcm = ShortArray(frames) { f ->
            val t = f.toDouble() / sr
            val instSt = sin(2.0 * PI * vibratoHz * t) * vibratoSemitones
            val instHz = baseHz * Math.pow(2.0, instSt / 12.0)
            phase += instHz / sr
            (sin(2.0 * PI * phase) * 18000.0).toInt().toShort()
        }

        val baseMidi = MusicalScaleHelper.hzToMidi(baseHz.toFloat())
        val straightReg = PitchCorrectionRegion(
            id = "vib_1",
            startMs = 0L,
            endMs = 800L,
            detectedMidiNote = baseMidi,
            targetMidiNote = baseMidi,
            correctionAmount = 1.0f,
            pitchDriftScale = 0.0f
        )
        val straightened = ManualPitchCorrectionEngine.applyPitchCorrection(vibratoPcm, sr, 1, listOf(straightReg))

        fun measurePitchSpreadSt(pcm: ShortArray): Float {
            val win = 2048
            val hop = (sr * 0.025f).toInt()
            val midis = mutableListOf<Float>()
            var pos = (sr * 0.15f).toInt()
            while (pos + win < frames - (sr * 0.15f).toInt()) {
                val buf = FloatArray(win) { i -> pcm[pos + i] / 32768f }
                val hz = PitchDspEngine.detectPitchHz(buf, win, sr.toFloat(), minHz = 200f, maxHz = 500f)
                if (hz > 0f) midis.add(MusicalScaleHelper.hzToMidi(hz))
                pos += hop
            }
            return (midis.maxOrNull() ?: 0f) - (midis.minOrNull() ?: 0f)
        }

        val rawSpread = measurePitchSpreadSt(vibratoPcm)
        val straightSpread = measurePitchSpreadSt(straightened)
        assertTrue(
            "Straightening vocal tone must reduce vibrato pitch spread ($rawSpread -> $straightSpread)",
            straightSpread < rawSpread * 0.55f
        )
    }

    @Test
    fun pitchCorrectionOps_stepPitchFollowsScaleDegreesAndChromaticFallback() {
        // C Major (keyIndex = 0, scaleIndex = 1): C4(60) -> D4(62) -> E4(64) -> F4(65), and back E4 -> D4
        val up1 = PitchCorrectionOps.stepPitch(60f, 1, PitchSnapMode.SCALE, keyIndex = 0, scaleIndex = 1)
        assertEquals(62f, up1, 0.001f)
        val up2 = PitchCorrectionOps.stepPitch(up1, 1, PitchSnapMode.SCALE, keyIndex = 0, scaleIndex = 1)
        assertEquals(64f, up2, 0.001f)
        val up3 = PitchCorrectionOps.stepPitch(up2, 1, PitchSnapMode.SCALE, keyIndex = 0, scaleIndex = 1)
        assertEquals(65f, up3, 0.001f)
        val down1 = PitchCorrectionOps.stepPitch(64f, -1, PitchSnapMode.SCALE, keyIndex = 0, scaleIndex = 1)
        assertEquals(62f, down1, 0.001f)

        // Chromatic (scaleIndex = 0) or Semitone/Off modes step by exact ±1 semitone
        assertEquals(61.2f, PitchCorrectionOps.stepPitch(60.2f, 1, PitchSnapMode.SCALE, keyIndex = 0, scaleIndex = 0), 0.001f)
        assertEquals(61.2f, PitchCorrectionOps.stepPitch(60.2f, 1, PitchSnapMode.SEMITONE, keyIndex = 0, scaleIndex = 1), 0.001f)
        assertEquals(59.2f, PitchCorrectionOps.stepPitch(60.2f, -1, PitchSnapMode.OFF, keyIndex = 0, scaleIndex = 1), 0.001f)
    }

    @Test
    fun pitchCorrectionOps_timeSnapSnapsToNeighborEdgesAndBpmGrid() {
        val anchor = PitchCorrectionRegion("a1", 0L, 400L, 60f, 60f)
        val neighbor = PitchCorrectionRegion("n1", 500L, 900L, 64f, 64f)

        // Within 45ms tolerance of neighbor start (500ms) -> magnetic snap
        val (snappedStart, didSnapStart) = PitchCorrectionOps.snapNoteEndMs(
            rawEndMs = 472L,
            minEndMs = 40L,
            otherRegions = listOf(neighbor),
            bpm = 120f,
            beatsEnabled = false,
            snapEnabled = true
        )
        assertEquals(500L, snappedStart)
        assertTrue(didSnapStart)

        // Within 45ms tolerance of neighbor end (900ms) -> magnetic snap
        val (snappedEnd, didSnapEnd) = PitchCorrectionOps.snapNoteEndMs(
            rawEndMs = 930L,
            minEndMs = 40L,
            otherRegions = listOf(neighbor),
            bpm = 120f,
            beatsEnabled = false,
            snapEnabled = true
        )
        assertEquals(900L, snappedEnd)
        assertTrue(didSnapEnd)

        // BPM quarter-beat grid at 120 BPM => 125ms subdivisions (125, 250, 375, 500, 625, 750...)
        val (bpmSnapped, didBpmSnap) = PitchCorrectionOps.snapNoteEndMs(
            rawEndMs = 640L,
            minEndMs = 40L,
            otherRegions = emptyList(),
            bpm = 120f,
            beatsEnabled = true,
            snapEnabled = true
        )
        assertEquals(625L, bpmSnapped)
        assertTrue(didBpmSnap)

        // Snap disabled -> raw unquantized endMs
        val (freeEnd, didFreeSnap) = PitchCorrectionOps.snapNoteEndMs(
            rawEndMs = 472L,
            minEndMs = 40L,
            otherRegions = listOf(neighbor),
            bpm = 120f,
            beatsEnabled = true,
            snapEnabled = false
        )
        assertEquals(472L, freeEnd)
        assertFalse(didFreeSnap)

        // stretchRegionLengthWithSnap returns guide timestamp when magnetic snap triggers
        val (stretched, guideMs) = PitchCorrectionOps.stretchRegionLengthWithSnap(
            regions = listOf(anchor, neighbor),
            targetIds = setOf("a1"),
            origDurationsMs = mapOf("a1" to 400L),
            deltaMs = 80L,
            snapEnabled = true
        )
        assertEquals(500L, stretched.first { it.id == "a1" }.endMs)
        assertEquals(500L, guideMs)

        val (freeStretched, freeGuide) = PitchCorrectionOps.stretchRegionLengthWithSnap(
            regions = listOf(anchor, neighbor),
            targetIds = setOf("a1"),
            origDurationsMs = mapOf("a1" to 400L),
            deltaMs = 80L,
            snapEnabled = false
        )
        assertEquals(480L, freeStretched.first { it.id == "a1" }.endMs)
        assertNull(freeGuide)
    }

    @Test
    fun manualPitchCorrection_doubleTapSnapsAndSnapButtonsRespectActiveMode() {
        var currentLayer by mutableStateOf(
            AudioLayer(
                id = "voc_note_snap",
                name = "Vox",
                transform = Transform(),
                uri = "",
                durationMs = 1500L,
                pitchRegions = listOf(
                    PitchCorrectionRegion("n1", 100L, 600L, detectedMidiNote = 60.0f, targetMidiNote = 64.3f),
                    PitchCorrectionRegion("n2", 700L, 1200L, detectedMidiNote = 61.3f, targetMidiNote = 61.3f)
                )
            )
        )

        composeRule.setContent {
            MatchaTheme {
                ManualPitchCorrectionPanel(
                    layer = currentLayer,
                    onLayerUpdated = { currentLayer = it },
                    projectBpm = 120f,
                    beatsEnabled = true
                )
            }
        }

        // Switch to C Major (scaleIndex = 1); default snap mode is SCALE
        composeRule.onNodeWithTag("pitch_scale_1").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Double-tap n2 (61.3f) in C Major -> snaps to a C Major note (60f or 62f), not C#4 (61f)
        composeRule.onNodeWithTag("pitch_blob_n2").performTouchInput {
            doubleClick(center)
        }
        composeRule.waitForIdle()
        val n2AfterDoubleTap = currentLayer.pitchRegions.first { it.id == "n2" }.targetMidiNote
        assertTrue(
            "Expected double-tap in C Major to snap 61.3 -> 60 or 62 (got $n2AfterDoubleTap)",
            n2AfterDoubleTap == 60f || n2AfterDoubleTap == 62f
        )

        // Select n1 (detected=60.0f, target=64.3f) and click Snap -> snaps target (64.3f -> 64f), not reverting to 60f
        composeRule.onNodeWithTag("pitch_blob_n1").performClick()
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pitch_snap_selected").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(64f, currentLayer.pitchRegions.first { it.id == "n1" }.targetMidiNote, 0.001f)

        // Switch to Semitone mode and click Snap All -> snaps n2's detectedMidiNote (61.3f) to 61f even in C Major
        composeRule.onNodeWithTag("pitch_snap_mode_semitone").performScrollTo().performClick()
        composeRule.onNodeWithTag("pitch_snap_all_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(61f, currentLayer.pitchRegions.first { it.id == "n2" }.targetMidiNote, 0.001f)
    }
}

