package com.dylnezx.matcha.animator

import android.content.Context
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
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.DrumPadEngine
import com.dylnezx.matcha.animator.engine.audio.DrumPadKit
import com.dylnezx.matcha.animator.engine.audio.DrumPadParams
import com.dylnezx.matcha.animator.engine.audio.DrumPadSampleBank
import com.dylnezx.matcha.animator.engine.audio.MidiRealtimeEngine
import com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer
import com.dylnezx.matcha.animator.ui.editor.audio.DrumPadPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrumPadTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DrumPadSampleBank.init(context)
    }

    private fun rms(samples: ShortArray, start: Int = 0, end: Int = samples.size): Double {
        val s = start.coerceIn(0, samples.size)
        val e = end.coerceIn(s, samples.size)
        if (e <= s) return 0.0
        var sum = 0.0
        for (i in s until e) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / (e - s))
    }

    @Test
    fun sampleBank_loadsAll41UniqueGitHubWavAssets() {
        val paths = DrumPadSampleBank.allAssetPaths()
        assertEquals("Expected all 41 unique WAV files from Boochi44/free-drum-samples", 41, paths.size)
        for (path in paths) {
            val data = DrumPadSampleBank.loadByAssetPath(path)
            assertNotNull("Failed to load WAV asset: $path", data)
            assertTrue("Sample rate invalid for $path", data!!.sampleRate in setOf(22050, 44100))
            assertTrue("Sample buffer empty for $path", data.samples.isNotEmpty())
            val peak = data.samples.maxOf { abs(it) }
            assertTrue("Sample $path should be audible, peak=$peak", peak > 0.05f)
        }
    }

    @Test
    fun legacyKitIds_migrateGracefullyToNewKits() {
        assertEquals(DrumPadKit.HARD_TRAP, DrumPadKit.fromId("TRAP"))
        assertEquals(DrumPadKit.HARD_TRAP, DrumPadKit.fromId("TR808"))
        assertEquals(DrumPadKit.BOUNCE, DrumPadKit.fromId("ACOUSTIC"))
        assertEquals(DrumPadKit.SOULFUL_VINTAGE, DrumPadKit.fromId("LOFI"))
        assertEquals(DrumPadKit.HARD_TRAP, DrumPadKit.fromId("unknown_kit"))
    }

    @Test
    fun synthesizeOneShot_allKitsPadsAndVariantsAreAudibleAndDistinct() {
        val baseParams = DrumPadParams()
        val kickRmsByKit = mutableMapOf<DrumPadKit, Double>()
        for (kit in DrumPadKit.entries) {
            for (pad in 0 until DrumPadEngine.PAD_COUNT) {
                val options = DrumPadSampleBank.samplesForPad(kit, pad)
                assertTrue("Kit $kit pad $pad should have at least 1 sample", options.isNotEmpty())
                for (sampleIdx in options.indices) {
                    val sampleArr = IntArray(DrumPadEngine.PAD_COUNT) { if (it == pad) sampleIdx else 0 }
                    val pcm = DrumPadEngine.synthesizeOneShot(
                        kit = kit,
                        padIndex = pad,
                        params = baseParams.copy(padSamples = sampleArr),
                        velocity = 0.92f,
                        sampleRate = 44100,
                        durationMs = 400L,
                        context = context
                    )
                    assertTrue("Empty PCM for $kit pad $pad sample $sampleIdx", pcm.isNotEmpty())
                    val peak = pcm.maxOf { abs(it.toInt()) }
                    assertTrue("Kit $kit pad $pad sample $sampleIdx should be audible, peak=$peak", peak > 500)
                    if (pad == 0 && sampleIdx == 0) {
                        kickRmsByKit[kit] = rms(pcm)
                    }
                }
            }
        }

        // Different kits and variants should produce distinct waveforms
        val trapKick1 = DrumPadEngine.synthesizeOneShot(DrumPadKit.HARD_TRAP, 0, baseParams, durationMs = 250L)
        val trapKick2 = DrumPadEngine.synthesizeOneShot(
            DrumPadKit.HARD_TRAP, 0,
            baseParams.copy(padSamples = IntArray(8) { if (it == 0) 1 else 0 }),
            durationMs = 250L
        )
        val bounceKick = DrumPadEngine.synthesizeOneShot(DrumPadKit.BOUNCE, 0, baseParams, durationMs = 250L)
        val vintageKick = DrumPadEngine.synthesizeOneShot(DrumPadKit.SOULFUL_VINTAGE, 0, baseParams, durationMs = 250L)
        assertFalse("Hard Trap kick variants 1 and 2 must differ", trapKick1.contentEquals(trapKick2))
        assertFalse("Hard Trap and Bounce kicks must differ", trapKick1.contentEquals(bounceKick))
        assertFalse("Bounce and Soulful Vintage kicks must differ", bounceKick.contentEquals(vintageKick))
        assertNotEquals(kickRmsByKit[DrumPadKit.HARD_TRAP], kickRmsByKit[DrumPadKit.SOULFUL_VINTAGE])
    }

    @Test
    fun padMuteGainAndPitch_affectSamplePlayback() {
        val normalParams = DrumPadParams()
        val normalKick = DrumPadEngine.synthesizeOneShot(DrumPadKit.HARD_TRAP, 0, normalParams, durationMs = 200L)

        val mutedMutes = BooleanArray(DrumPadEngine.PAD_COUNT) { it == 0 }
        val mutedKick = DrumPadEngine.synthesizeOneShot(
            DrumPadKit.HARD_TRAP, 0, normalParams.copy(padMutes = mutedMutes), durationMs = 200L
        )
        assertEquals("Muted pad must output silence", 0, mutedKick.maxOf { abs(it.toInt()) })

        val quietGains = FloatArray(DrumPadEngine.PAD_COUNT) { if (it == 0) 0.25f else 0.85f }
        val quietKick = DrumPadEngine.synthesizeOneShot(
            DrumPadKit.HARD_TRAP, 0, normalParams.copy(padGains = quietGains), durationMs = 200L
        )
        assertTrue("Lower pad gain must lower RMS", rms(quietKick) < rms(normalKick) * 0.5)

        val pitched = FloatArray(DrumPadEngine.PAD_COUNT) { if (it == 0) 0.90f else 0.50f }
        val highKick = DrumPadEngine.synthesizeOneShot(
            DrumPadKit.HARD_TRAP, 0, normalParams.copy(padPitches = pitched), durationMs = 200L
        )
        assertFalse("Higher pad pitch must change resampled waveform", highKick.contentEquals(normalKick))
    }

    @Test
    fun offlineHiHatChoke_chokesOpenHiHatOnSubsequentClosedHiHat() {
        val sr = 44100
        val bpm = 120f // 0.5s per beat -> 0.25 beat = 0.125s
        val unchokedLayer = MidiNoteLayer(
            id = "hh_unchoked",
            name = "Unchoked",
            transform = Transform(),
            durationMs = 1000L,
            samplerMode = SamplerMode.DRUMPAD,
            drumKit = DrumPadKit.HARD_TRAP.name,
            drumDecay = 1.0f,
            notes = listOf(MidiNoteEvent("ohh", 46, 0f, 0.25f, 0.95f))
        )
        val chokedLayer = unchokedLayer.copy(
            id = "hh_choked",
            notes = listOf(
                MidiNoteEvent("ohh", 46, 0f, 0.25f, 0.95f),
                MidiNoteEvent("chh", 42, 0.25f, 0.1f, 0.90f)
            )
        )
        val unchoked = DrumPadEngine.synthesizeOffline(unchokedLayer, bpm, sr, channelCount = 1)
        val choked = DrumPadEngine.synthesizeOffline(chokedLayer, bpm, sr, channelCount = 1)

        // Compare late tail window (0.38s..0.68s) well after closed HH hit at 0.125s
        val start = (sr * 0.38).toInt()
        val end = (sr * 0.68).toInt()
        val unchokedTailRms = rms(unchoked, start, end)
        val chokedTailRms = rms(choked, start, end)
        assertTrue(
            "Unchoked open hi-hat tail should ring (rms=$unchokedTailRms)",
            unchokedTailRms > 100.0
        )
        assertTrue(
            "Choked open hi-hat tail ($chokedTailRms) should be far quieter than unchoked ($unchokedTailRms)",
            chokedTailRms < unchokedTailRms * 0.20
        )
    }

    @Test
    fun midiSynthesizerAndRealtimeEngine_renderDrumPadSamplesAudibly() {
        val layer = MidiNoteLayer(
            id = "dp_rt",
            name = "DrumPad Groove",
            transform = Transform(),
            durationMs = 2000L,
            samplerMode = SamplerMode.DRUMPAD,
            drumKit = DrumPadKit.HARD_TRAP.name,
            drumDrive = 0.15f,
            drumVolume = 0.90f,
            notes = listOf(
                MidiNoteEvent("k1", 36, 0f, 0.25f, 0.95f),
                MidiNoteEvent("hh1", 46, 0.25f, 0.5f, 0.80f),
                MidiNoteEvent("hh2", 42, 0.5f, 0.1f, 0.85f),
                MidiNoteEvent("s1", 38, 1f, 0.25f, 0.92f)
            )
        )

        val offline = MidiSynthesizer.synthesize(
            context = context,
            layer = layer,
            projectBpm = 120f,
            sampleRate = 44100,
            channelCount = 2
        )
        assertEquals(44100 * 2 * 2, offline.size)
        val offlinePeak = offline.maxOf { abs(it.toInt()) }
        assertTrue("Offline DrumPad output must be audible, peak=$offlinePeak", offlinePeak > 1000)

        val rt = MidiRealtimeEngine(sampleRate = 44100, channels = 2)
        val block0 = rt.process(layer, startFrame = 0L, frameCount = 1024, bpm = 120f)
        val block1 = rt.process(layer, startFrame = 1024L, frameCount = 1024, bpm = 120f)
        val rtPeak = max(block0.maxOf { abs(it.toInt()) }, block1.maxOf { abs(it.toInt()) })
        assertTrue("Realtime DrumPad output must be audible, rtPeak=$rtPeak", rtPeak > 1000)
    }

    @Test
    fun projectSerializer_roundTripsDrumPadLayerAndSampleVariants() {
        val original = MidiNoteLayer(
            id = "dp_ser",
            name = "Serialized DrumPad",
            transform = Transform(),
            samplerMode = SamplerMode.DRUMPAD,
            drumKit = DrumPadKit.SOULFUL_VINTAGE.name,
            drumPitch = 0.35f,
            drumDecay = 0.72f,
            drumTone = 0.42f,
            drumDrive = 0.58f,
            drumVolume = 0.81f,
            drumPadGains = listOf(0.95f, 0.80f, 0.65f, 0.50f, 0.45f, 0.70f, 0.60f, 0.75f),
            drumPadPitches = listOf(0.40f, 0.55f, 0.60f, 0.50f, 0.48f, 0.35f, 0.70f, 0.62f),
            drumPadMutes = listOf(false, true, false, false, true, false, false, false),
            drumPadSamples = listOf(2, 1, 0, 0, 0, 1, 0, 2),
            notes = listOf(MidiNoteEvent("k", 36, 0f, 0.25f, 0.9f))
        )
        val project = Project(
            id = "proj_dp",
            name = "DrumPad Project",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 4000L, listOf(original)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "proj_dp", "DrumPad Project", 1080, 1920, 30)
        val restoredLayer = restored.scenes.first().layers.first() as MidiNoteLayer

        assertEquals(SamplerMode.DRUMPAD, restoredLayer.samplerMode)
        assertEquals(DrumPadKit.SOULFUL_VINTAGE.name, restoredLayer.drumKit)
        assertEquals(0.35f, restoredLayer.drumPitch, 0.001f)
        assertEquals(0.72f, restoredLayer.drumDecay, 0.001f)
        assertEquals(0.42f, restoredLayer.drumTone, 0.001f)
        assertEquals(0.58f, restoredLayer.drumDrive, 0.001f)
        assertEquals(0.81f, restoredLayer.drumVolume, 0.001f)
        assertEquals(original.drumPadSamples, restoredLayer.drumPadSamples)
        for (i in 0 until DrumPadEngine.PAD_COUNT) {
            assertEquals(original.drumPadGains[i], restoredLayer.drumPadGains[i], 0.001f)
            assertEquals(original.drumPadPitches[i], restoredLayer.drumPadPitches[i], 0.001f)
            assertEquals(original.drumPadMutes[i], restoredLayer.drumPadMutes[i])
        }
    }

    @Test
    fun drumPadPanel_kitSelectSampleVariantPadMuteGroovePresetAndDropBeatUpdateLayer() {
        var latestLayer = MidiNoteLayer(
            id = "dp_ui",
            name = "DrumPad UI",
            transform = Transform(),
            samplerMode = SamplerMode.DRUMPAD
        )
        composeTestRule.setContent {
            MaterialTheme {
                var state by remember { mutableStateOf(latestLayer) }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    DrumPadPanel(
                        layer = state,
                        projectBpm = 128f,
                        onLayerUpdated = {
                            state = it
                            latestLayer = it
                        }
                    )
                }
            }
        }

        // Switch kit to Bounce
        composeTestRule.onNodeWithTag("drumpad_kit_bounce").performScrollTo().performClick()
        assertEquals(DrumPadKit.BOUNCE.name, latestLayer.drumKit)

        // Tap Snare pad (index 1), switch sample variant to index 1, and toggle mute
        composeTestRule.onNodeWithTag("drumpad_pad_1").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("drumpad_sample_1").performScrollTo().performClick()
        assertEquals(1, latestLayer.drumPadSamples[1])
        composeTestRule.onNodeWithTag("drumpad_pad_mute").performScrollTo().performClick()
        assertTrue("Snare pad should be muted", latestLayer.drumPadMutes[1])

        // Apply Trap groove pattern preset
        composeTestRule.onNodeWithTag("drumpad_pattern_trap").performScrollTo().performClick()
        assertEquals(DrumPadKit.HARD_TRAP.name, latestLayer.drumKit)
        assertTrue("Trap pattern should populate notes", latestLayer.notes.isNotEmpty())
        assertTrue("Trap pattern should enable loop", latestLayer.loopEnabled)

        // Drop an additional beat for selected pad (Snare)
        val countBefore = latestLayer.notes.size
        composeTestRule.onNodeWithTag("drumpad_pad_add_note").performScrollTo().performClick()
        assertEquals(countBefore + 1, latestLayer.notes.size)
    }
}
