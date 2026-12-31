package com.dylnezx.matcha.animator

import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.RetimeContext
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.activeCycleDurationMs
import com.dylnezx.matcha.animator.data.model.computeMaxAllowedEndMs
import com.dylnezx.matcha.animator.data.model.computeMinAllowedStartMs
import com.dylnezx.matcha.animator.data.model.isLoopingAudio
import com.dylnezx.matcha.animator.data.model.loopCycleDurationMs
import com.dylnezx.matcha.animator.data.model.loopGapDurationMs
import com.dylnezx.matcha.animator.data.model.retimeLayer
import com.dylnezx.matcha.animator.data.model.sourceTimeMs
import com.dylnezx.matcha.animator.data.model.stretchedPcmOffsetMs
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.AudioLoopBuffer
import com.dylnezx.matcha.animator.ui.editor.timeline.snapLoopDurationLengthMs
import com.dylnezx.matcha.animator.ui.editor.timeline.snapLoopDurationMs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AcidWavLoopAndSnapTest {

    @Test
    fun audioLayer_loopEnabledDefaultsToIsAcidized() {
        val acid = AudioLayer(
            id = "acid_1",
            name = "Drum Loop",
            uri = "content://audio/drum.wav",
            durationMs = 2000L,
            sourceDurationMs = 2000L,
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 4,
            transform = Transform()
        )
        val regular = AudioLayer(
            id = "reg_1",
            name = "Voiceover",
            uri = "content://audio/vo.wav",
            durationMs = 2000L,
            sourceDurationMs = 2000L,
            isAcidized = false,
            transform = Transform()
        )

        assertTrue(acid.loopEnabled)
        assertTrue(acid.isLoopingAudio())
        assertFalse(regular.loopEnabled)
        assertFalse(regular.isLoopingAudio())
    }

    @Test
    fun retimeLayer_extendsLoopingAcidWavHeadAndTailWhileClampingNonLooping() {
        val ctx = RetimeContext(bpm = 120f, beatsEnabled = true, fps = 30)
        val acid = AudioLayer(
            id = "acid_retime",
            name = "Acid Loop",
            uri = "content://audio/acid.wav",
            startTimeMs = 2500L,
            durationMs = 2000L,
            sourceDurationMs = 2000L,
            sourceOffsetMs = 500L,
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 4,
            syncToProjectBpm = true,
            transform = Transform()
        )

        assertEquals(0L, computeMinAllowedStartMs(acid, ctx))
        assertNull(computeMaxAllowedEndMs(acid, ctx, fallbackMaxEndMs = null))

        // Extend head to 0L (delta = -2500ms -> sourceOffset wraps 500 - 2500 = -2000 -> 0 mod 2000)
        // Extend tail past 1x source duration to 3x cycle (end = 6000ms)
        val extended = retimeLayer(acid, requestedStartMs = 0L, requestedEndMs = 6000L, ctx = ctx)
        assertNotNull(extended)
        val extLayer = extended!!.layer as AudioLayer
        assertFalse(extended.clampedToSourceLimit)
        assertEquals(0L, extLayer.startTimeMs)
        assertEquals(6000L, extLayer.durationMs)
        assertEquals(0L, extLayer.sourceOffsetMs)

        // Head extend by -700ms wraps sourceOffset: 500 - 700 = -200 -> 1800ms
        val headWrapped = retimeLayer(acid, requestedStartMs = 1800L, requestedEndMs = 4500L, ctx = ctx)
        assertNotNull(headWrapped)
        val hwLayer = headWrapped!!.layer as AudioLayer
        assertEquals(1800L, hwLayer.startTimeMs)
        assertEquals(1800L, hwLayer.sourceOffsetMs)

        // Non-looping audio layer still clamps strictly to sourceDurationMs
        val nonLooping = acid.copy(loopEnabled = false)
        assertEquals(2000L, computeMinAllowedStartMs(nonLooping, ctx))
        assertEquals(4000L, computeMaxAllowedEndMs(nonLooping, ctx, fallbackMaxEndMs = null))
        val clamped = retimeLayer(nonLooping, requestedStartMs = 1000L, requestedEndMs = 6000L, ctx = ctx)
        assertNotNull(clamped)
        assertTrue(clamped!!.clampedToSourceLimit)
        val clLayer = clamped.layer as AudioLayer
        assertEquals(2000L, clLayer.startTimeMs)
        assertEquals(2000L, clLayer.durationMs)
        assertEquals(0L, clLayer.sourceOffsetMs)
    }

    @Test
    fun sourceTimeMs_and_stretchedPcmOffsetMs_wrapModuloCycleWhenLooping() {
        val acid = AudioLayer(
            id = "acid_wrap",
            name = "Loop",
            uri = "content://audio/loop.wav",
            startTimeMs = 1000L,
            durationMs = 8000L,
            sourceDurationMs = 2000L,
            sourceOffsetMs = 0L,
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 4,
            syncToProjectBpm = true,
            transform = Transform()
        )

        // 120 BPM, 4 beats => 2000ms cycle
        assertEquals(2000L, acid.loopCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(500L, acid.sourceTimeMs(curTimeMs = 3500L, tempoStretchRatio = 1f))
        assertEquals(1200L, acid.sourceTimeMs(curTimeMs = 6200L, tempoStretchRatio = 1f))
        assertEquals(500L, acid.stretchedPcmOffsetMs(curTimeMs = 3500L, beatsEnabled = true, projectBpm = 120f))
        assertEquals(1200L, acid.stretchedPcmOffsetMs(curTimeMs = 6200L, beatsEnabled = true, projectBpm = 120f))

        // Tempo-synced 120 -> 160 BPM => 4 beats = 1500ms cycle
        assertEquals(1500L, acid.loopCycleDurationMs(beatsEnabled = true, projectBpm = 160f))
        assertEquals(300L, acid.stretchedPcmOffsetMs(curTimeMs = 1000L + 1500L * 2 + 300L, beatsEnabled = true, projectBpm = 160f))

        // Non-looping clamps instead of wrapping
        val flat = acid.copy(loopEnabled = false)
        assertEquals(2000L, flat.sourceTimeMs(curTimeMs = 6200L, tempoStretchRatio = 1f))
    }

    @Test
    fun snapLoopDuration_snapsAcidWavToIntegerCycleMultiples() {
        val acid = AudioLayer(
            id = "acid_snap",
            name = "Loop",
            uri = "content://audio/loop.wav",
            startTimeMs = 1000L,
            durationMs = 2000L,
            sourceDurationMs = 2000L,
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 4,
            syncToProjectBpm = true,
            transform = Transform()
        )

        // At 120 BPM, cycle = 2000ms. Dragging end near 3x (7000ms) snaps cleanly to 7000ms.
        assertEquals(
            7000L,
            snapLoopDurationMs(
                rawEndMs = 6820L,
                startMs = 1000L,
                layer = acid,
                beatsAndMeasuresEnabled = true,
                bpm = 120f,
                pxPerMs = 0.05f,
                snapEnabled = true
            )
        )
        // Far away from any multiple returns null
        assertNull(
            snapLoopDurationMs(
                rawEndMs = 6000L, // duration = 5000ms (2.5x)
                startMs = 1000L,
                layer = acid,
                beatsAndMeasuresEnabled = true,
                bpm = 120f,
                pxPerMs = 0.05f,
                snapEnabled = true
            )
        )
        // Disabled snap returns null
        assertNull(
            snapLoopDurationMs(
                rawEndMs = 6990L,
                startMs = 1000L,
                layer = acid,
                beatsAndMeasuresEnabled = true,
                bpm = 120f,
                pxPerMs = 0.05f,
                snapEnabled = false
            )
        )
        // Tempo synced 120 -> 140 BPM => 4 beats = round(240000 / 140) = 1714ms => 2x = 3428ms
        val expectedCycle = acid.loopCycleDurationMs(beatsEnabled = true, projectBpm = 140f)
        assertEquals(1714L, expectedCycle)
        assertEquals(
            expectedCycle * 2,
            snapLoopDurationLengthMs(
                rawDurationMs = expectedCycle * 2 + 120L,
                layer = acid,
                beatsAndMeasuresEnabled = true,
                bpm = 140f,
                pxPerMs = 0.05f,
                snapEnabled = true
            )
        )
        // With speedMultiplier = 2f at 120 BPM => active cycle = 1000ms, bar-aligned cycle = 2000ms (1000ms empty gap) => 2x = 4000ms
        val fastAcid = acid.copy(speedMultiplier = 2f)
        assertEquals(1000L, fastAcid.activeCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(2000L, fastAcid.loopCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(1000L, fastAcid.loopGapDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(
            4000L,
            snapLoopDurationLengthMs(
                rawDurationMs = 4080L,
                layer = fastAcid,
                beatsAndMeasuresEnabled = true,
                bpm = 120f,
                pxPerMs = 0.05f,
                snapEnabled = true
            )
        )
        // Non-looping audio layer never loop-snaps
        assertNull(
            snapLoopDurationLengthMs(
                rawDurationMs = 4020L,
                layer = acid.copy(loopEnabled = false),
                beatsAndMeasuresEnabled = true,
                bpm = 120f,
                pxPerMs = 0.05f,
                snapEnabled = true
            )
        )
    }

    @Test
    fun projectSerializer_persistsLoopEnabledAndDefaultsLegacyAcidWav() {
        val acidDisabled = AudioLayer(
            id = "a_off",
            name = "Acid Off",
            uri = "content://audio/off.wav",
            durationMs = 2000L,
            sourceDurationMs = 2000L,
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 4,
            loopEnabled = false,
            transform = Transform()
        )
        val regularEnabled = AudioLayer(
            id = "r_on",
            name = "Regular On",
            uri = "content://audio/on.wav",
            durationMs = 2000L,
            sourceDurationMs = 2000L,
            isAcidized = false,
            loopEnabled = true,
            transform = Transform()
        )
        val project = Project(
            id = "p_acid",
            name = "ACID Test",
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 30,
            bpm = 120f,
            beatsAndMeasuresEnabled = true,
            scenes = listOf(Scene(id = "s1", durationMs = 6000L, layers = listOf(acidDisabled, regularEnabled)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_acid", "ACID Test", 1080, 1920, 30)
        val layers = restored.scenes.first().layers
        assertFalse((layers[0] as AudioLayer).loopEnabled)
        assertTrue((layers[1] as AudioLayer).loopEnabled)

        // Legacy JSON missing "loopEnabled" defaults to isAcidized
        val root = JSONObject(json)
        val arr = root.getJSONArray("scenes").getJSONObject(0).getJSONArray("layers")
        arr.getJSONObject(0).remove("loopEnabled")
        arr.getJSONObject(1).remove("loopEnabled")
        val legacyRestored = ProjectSerializer.deserializeProject(root.toString(), "p_acid", "ACID Test", 1080, 1920, 30)
        val legacyLayers = legacyRestored.scenes.first().layers
        assertTrue((legacyLayers[0] as AudioLayer).loopEnabled)
        assertFalse((legacyLayers[1] as AudioLayer).loopEnabled)
    }

    @Test
    fun acidWavBarAlignment_addsTrailingEmptyGapAndRespectsJitterTolerance() {
        val base = AudioLayer(
            id = "acid_gap",
            name = "Short Loop",
            uri = "content://audio/short.wav",
            durationMs = 1500L,
            sourceDurationMs = 1500L,
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 3,
            syncToProjectBpm = true,
            transform = Transform()
        )

        // 3 beats at 120 BPM = 1500ms active -> rounds up to 1 full bar (2000ms) with 500ms empty gap
        assertEquals(1500L, base.activeCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(2000L, base.loopCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(500L, base.loopGapDurationMs(beatsEnabled = true, projectBpm = 120f))

        // Slightly short (1950ms, no acidBeats) -> 2000ms bar with 50ms gap
        val slightlyShort = base.copy(acidBeats = 0, sourceDurationMs = 1950L, durationMs = 1950L)
        assertEquals(2000L, slightlyShort.loopCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(50L, slightlyShort.loopGapDurationMs(beatsEnabled = true, projectBpm = 120f))

        // Minor jitter over 1 bar (2020ms = 4.04 beats, within 0.05-beat tolerance) -> stays 2000ms, no spurious empty bar
        val jittered = base.copy(acidBeats = 0, sourceDurationMs = 2020L, durationMs = 2020L)
        assertEquals(2000L, jittered.loopCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(0L, jittered.loopGapDurationMs(beatsEnabled = true, projectBpm = 120f))

        // 5 beats at 120 BPM = 2500ms -> rounds up to 2 full bars (4000ms) with 1500ms empty gap
        val fiveBeat = base.copy(acidBeats = 5, sourceDurationMs = 2500L, durationMs = 2500L)
        assertEquals(2500L, fiveBeat.activeCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(4000L, fiveBeat.loopCycleDurationMs(beatsEnabled = true, projectBpm = 120f))
        assertEquals(1500L, fiveBeat.loopGapDurationMs(beatsEnabled = true, projectBpm = 120f))

        // With beatsEnabled = false, cycle stays at exact active duration with 0ms gap
        assertEquals(1500L, base.loopCycleDurationMs(beatsEnabled = false, projectBpm = 120f))
        assertEquals(0L, base.loopGapDurationMs(beatsEnabled = false, projectBpm = 120f))
    }

    @Test
    fun audioLoopBuffer_padsTrailingSilenceAndTrimsExcessWithFadeOut() {
        val sampleRate = 1000 // 1 frame per ms for clear assertions
        val channels = 2

        // Shorter buffer: 1500ms audio fitted into 2000ms bar -> 500ms trailing zeros
        val shortPcm = ShortArray(1500 * channels) { 10000 }
        val padded = AudioLoopBuffer.fitToCycleDuration(shortPcm, channels, sampleRate, cycleDurationMs = 2000L)
        assertEquals(2000 * channels, padded.size)
        assertEquals(10000.toShort(), padded[1499 * channels])
        assertEquals(0.toShort(), padded[1500 * channels])
        assertEquals(0.toShort(), padded[1999 * channels])

        // Slightly longer buffer: 2020ms fitted into 2000ms bar -> trimmed with 2ms fade-out
        val longPcm = ShortArray(2020 * channels) { 10000 }
        val trimmed = AudioLoopBuffer.fitToCycleDuration(longPcm, channels, sampleRate, cycleDurationMs = 2000L)
        assertEquals(2000 * channels, trimmed.size)
        assertEquals(10000.toShort(), trimmed[1997 * channels])
        assertTrue(trimmed[1999 * channels] < trimmed[1998 * channels])
    }

    @Test
    fun retimeAndSourceTimeMs_respectBarAlignedGap() {
        val ctx = RetimeContext(bpm = 120f, beatsEnabled = true, fps = 30)
        val acid = AudioLayer(
            id = "acid_gap_retime",
            name = "3-Beat Loop",
            uri = "content://audio/3beat.wav",
            startTimeMs = 2000L,
            durationMs = 4000L,
            sourceDurationMs = 1500L,
            sourceOffsetMs = 0L,
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 3,
            syncToProjectBpm = true,
            transform = Transform()
        )

        // Extending head by exactly 1 full bar (-2000ms) keeps sourceOffsetMs at 0L
        val headExtended = retimeLayer(acid, requestedStartMs = 0L, requestedEndMs = 6000L, ctx = ctx)
        assertNotNull(headExtended)
        val extendedLayer = headExtended!!.layer as AudioLayer
        assertEquals(0L, extendedLayer.sourceOffsetMs)

        // Inside active region (0..1500ms), sourceTimeMs tracks linearly
        assertEquals(1000L, acid.sourceTimeMs(curTimeMs = 3000L, beatsEnabled = true, projectBpm = 120f))
        // Inside empty bar gap (1500..2000ms), sourceTimeMs clamps to sourceDurationMs (1500ms)
        assertEquals(1500L, acid.sourceTimeMs(curTimeMs = 3700L, beatsEnabled = true, projectBpm = 120f))
        // On next bar boundary (2000ms), sourceTimeMs wraps cleanly back to 0L
        assertEquals(0L, acid.sourceTimeMs(curTimeMs = 4000L, beatsEnabled = true, projectBpm = 120f))
        assertEquals(250L, acid.sourceTimeMs(curTimeMs = 4250L, beatsEnabled = true, projectBpm = 120f))
    }
}
