package com.dylnezx.matcha.animator

import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.RetimeContext
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.retimeLayer
import com.dylnezx.matcha.animator.data.model.splitLayerAt
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.MidiEventScheduler
import com.dylnezx.matcha.animator.engine.audio.MidiFileParser
import com.dylnezx.matcha.animator.engine.audio.MidiPianoRollOps
import com.dylnezx.matcha.animator.engine.audio.MidiRealtimeEngine
import com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer
import com.dylnezx.matcha.animator.ui.editor.timeline.snapMidiDurationLengthMs
import com.dylnezx.matcha.animator.ui.editor.timeline.snapMidiDurationMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MidiLoopAndTrimTest {

    private fun writeVarLen(out: ByteArrayOutputStream, value: Int) {
        var buffer = value and 0x7F
        var v = value ushr 7
        while (v > 0) {
            buffer = buffer shl 8
            buffer = buffer or ((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        while (true) {
            out.write(buffer and 0xFF)
            if ((buffer and 0x80) != 0) buffer = buffer ushr 8 else break
        }
    }

    private fun writeInt32BE(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeUInt16BE(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun buildTrackChunk(events: ByteArrayOutputStream.() -> Unit): ByteArray {
        val body = ByteArrayOutputStream()
        body.events()
        val bodyBytes = body.toByteArray()
        val chunk = ByteArrayOutputStream()
        chunk.write("MTrk".toByteArray(Charsets.US_ASCII))
        writeInt32BE(chunk, bodyBytes.size)
        chunk.write(bodyBytes)
        return chunk.toByteArray()
    }

    private fun buildSmf(format: Int, tpqn: Int, vararg tracks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray(Charsets.US_ASCII))
        writeInt32BE(out, 6)
        writeUInt16BE(out, format)
        writeUInt16BE(out, tracks.size)
        writeUInt16BE(out, tpqn)
        tracks.forEach { out.write(it) }
        return out.toByteArray()
    }

    @Test
    fun midiFileParser_trimsInitialSilenceAndPreservesMultiTrackOffset() {
        val tpqn = 480
        // Track 1 starts at beat 2.0 (960 ticks of initial silence), plays C4 for 1 beat, EOT at beat 4.0
        val track1 = buildTrackChunk {
            // Delta = 960 -> Note On C4
            writeVarLen(this, 960)
            write(0x90); write(60); write(100)
            // Delta = 480 -> Note Off C4 (at beat 3.0)
            writeVarLen(this, 480)
            write(0x80); write(60); write(0)
            // Delta = 480 -> End of Track (at beat 4.0 -> 1 beat explicit rest)
            writeVarLen(this, 480)
            write(0xFF); write(0x2F); write(0x00)
        }
        // Track 2 starts at beat 4.0 (2 beats after track 1)
        val track2 = buildTrackChunk {
            writeVarLen(this, 1920)
            write(0x91); write(67); write(90)
            writeVarLen(this, 480)
            write(0x81); write(67); write(0)
            writeVarLen(this, 0)
            write(0xFF); write(0x2F); write(0x00)
        }

        val parsed = MidiFileParser.parseBytes(buildSmf(1, tpqn, track1, track2), "lead_silence.mid")
        assertNotNull(parsed)
        parsed!!

        // Track 1's leading silence trimmed to beat 0
        val t1 = parsed.tracks[0]
        assertEquals(0f, t1.notes.first().startBeat, 0.001f)
        assertEquals(2.0f, t1.leadingSilenceBeats, 0.001f)
        assertEquals(2.0f, t1.totalBeats, 0.01f) // explicit EOT at beat 4 -> trimmed EOT 2.0
        assertEquals(1.0f, t1.trailingRestBeats, 0.01f)

        // Track 2's own notes trimmed to 0, timeline offset keeps 2-beat gap after track 1
        val t2 = parsed.tracks[1]
        assertEquals(0f, t2.notes.first().startBeat, 0.001f)
        assertEquals(2.0f, parsed.trackTimelineOffsetBeats(t2), 0.001f)

        // Merged notes strip global leading silence (2 beats) while preserving inter-track gap
        val merged = parsed.allMergedNotes
        assertEquals(0f, merged[0].startBeat, 0.001f)
        assertEquals(2.0f, merged[1].startBeat, 0.001f)
    }

    @Test
    fun midiFileParser_roundsMissingTrailingRestUpToTimeSignatureBar() {
        val tpqn = 480
        // 3/4 time signature (numerator=3, denominator=2^2=4)
        // Note plays beats 0..2, immediate EOT at beat 2.0 (no explicit rest)
        val track = buildTrackChunk {
            writeVarLen(this, 0)
            write(0xFF); write(0x58); write(0x04)
            write(3); write(2); write(24); write(8)
            writeVarLen(this, 0)
            write(0x90); write(60); write(100)
            writeVarLen(this, 960)
            write(0x80); write(60); write(0)
            writeVarLen(this, 0)
            write(0xFF); write(0x2F); write(0x00)
        }

        val parsed = MidiFileParser.parseBytes(buildSmf(0, tpqn, track), "waltz.mid")
        assertNotNull(parsed)
        parsed!!

        assertEquals(3, parsed.beatsPerBar)
        val t = parsed.tracks.first()
        assertEquals(2.0f, t.lastNoteEndBeat, 0.01f)
        assertEquals(3.0f, t.totalBeats, 0.01f)
        assertEquals(1.0f, t.trailingRestBeats, 0.01f)
    }

    @Test
    fun midiLooping_playsCycle2WithTrailingRestAndMatchesRealtimeParity() {
        val sr = 22050
        val bpm = 120f // 500ms per beat
        // 1 beat note at beat 0, 4-beat loop cycle (3 beats trailing rest), extended to 2.5 cycles (5000ms = 10 beats)
        val layer = MidiNoteLayer(
            id = "midi_loop_test",
            name = "Loop Test",
            durationMs = 5000L,
            notes = listOf(MidiNoteEvent("n1", 60, 0f, 1f, 0.9f)),
            samplerMode = SamplerMode.OSCILLATOR,
            oscWaveform = 3, // Sine
            attackMs = 5f,
            decayMs = 20f,
            sustainLevel = 0.8f,
            releaseMs = 20f,
            loopEnabled = true,
            loopLengthBeats = 4f,
            beatsPerBar = 4
        )

        val offline = MidiSynthesizer.synthesize(layer, projectBpm = bpm, sampleRate = sr, channelCount = 2)
        val prepared = MidiEventScheduler.prepareState(layer, projectBpm = bpm, sampleRate = sr, channels = 2)
        val engine = MidiRealtimeEngine(sampleRate = sr, channels = 2, blockFrames = 512)
        engine.updateState(prepared)

        val rt = ShortArray(offline.size)
        var written = 0
        val totalFrames = offline.size / 2
        while (written < totalFrames) {
            val frames = minOf(512, totalFrames - written)
            val block = engine.processBlock(frames)
            System.arraycopy(block, 0, rt, written * 2, frames * 2)
            written += frames
        }

        // Exact offline vs realtime parity
        var maxDiff = 0
        for (i in offline.indices) {
            val d = abs(offline[i] - rt[i])
            if (d > maxDiff) maxDiff = d
        }
        assertTrue("Expected realtime/offline parity maxDiff <= 3, got $maxDiff", maxDiff <= 3)

        // Trailing rest in cycle 1 (beat 2.5..3.5 = 1250..1750ms) should be silent
        val restStartSample = (1250L * sr / 1000L).toInt() * 2
        val restEndSample = (1750L * sr / 1000L).toInt() * 2
        var restPeak = 0
        for (i in restStartSample until restEndSample) {
            restPeak = maxOf(restPeak, abs(offline[i].toInt()))
        }
        assertTrue("Expected trailing rest to be silent, got peak=$restPeak", restPeak < 5)

        // Loop cycle 2 note (beat 4.1..4.9 = 2050..2450ms) must be audible
        val c2StartSample = (2050L * sr / 1000L).toInt() * 2
        val c2EndSample = (2450L * sr / 1000L).toInt() * 2
        var c2Avg = 0.0
        for (i in c2StartSample until c2EndSample) {
            c2Avg += abs(offline[i].toInt())
        }
        c2Avg /= (c2EndSample - c2StartSample)
        assertTrue("Expected cycle 2 note to sound, got avg=$c2Avg", c2Avg > 400.0)

        // When loopEnabled = false, cycle 2 must stay silent
        val noLoop = MidiSynthesizer.synthesize(layer.copy(loopEnabled = false), projectBpm = bpm, sampleRate = sr, channelCount = 2)
        var noLoopPeak = 0
        for (i in c2StartSample until c2EndSample) {
            noLoopPeak = maxOf(noLoopPeak, abs(noLoop[i].toInt()))
        }
        assertTrue("Expected cycle 2 silent when loopEnabled=false, got peak=$noLoopPeak", noLoopPeak < 5)
    }

    @Test
    fun snapMidiDurationMs_snapsToLoopMultiplesWithinThreshold() {
        // 4 beats @ 120 BPM = 2000ms loop cycle
        val layer = MidiNoteLayer(
            id = "midi_snap",
            name = "Snap",
            startTimeMs = 1000L,
            durationMs = 2000L,
            notes = listOf(MidiNoteEvent("n1", 60, 0f, 1.5f, 0.9f)),
            loopEnabled = true,
            loopLengthBeats = 4f,
            beatsPerBar = 4
        )
        assertEquals(2000L, layer.loopDurationMs(120f))

        // Near 2x loop duration (4000ms) -> snaps end to 1000 + 4000 = 5000ms
        assertEquals(5000L, snapMidiDurationMs(rawEndMs = 4850L, startMs = 1000L, layer = layer, bpm = 120f, pxPerMs = 0.05f, snapEnabled = true))
        // Near 3x loop duration (6000ms) -> snaps duration length to 6000ms
        assertEquals(6000L, snapMidiDurationLengthMs(rawDurationMs = 6180L, layer = layer, bpm = 120f, pxPerMs = 0.05f, snapEnabled = true))
        // Far from any loop multiple (halfway at 3000ms) -> null (falls back to grid snap)
        assertNull(snapMidiDurationMs(rawEndMs = 4000L, startMs = 1000L, layer = layer, bpm = 120f, pxPerMs = 0.05f, snapEnabled = true))
        // Disabled snap -> null
        assertNull(snapMidiDurationMs(rawEndMs = 4990L, startMs = 1000L, layer = layer, bpm = 120f, pxPerMs = 0.05f, snapEnabled = false))
    }

    @Test
    fun trimLeadingSilence_and_projectSerializerRoundTripLoopFields() {
        val shifted = listOf(
            MidiNoteEvent("a", 60, 2.5f, 0.5f, 0.9f),
            MidiNoteEvent("b", 64, 3.5f, 0.5f, 0.8f)
        )
        val (trimmed, removedBeats) = MidiPianoRollOps.trimLeadingSilence(shifted)
        assertEquals(2.5f, removedBeats, 0.001f)
        assertEquals(0f, trimmed[0].startBeat, 0.001f)
        assertEquals(1.0f, trimmed[1].startBeat, 0.001f)

        val midiLayer = MidiNoteLayer(
            id = "midi_ser",
            name = "Serialized MIDI",
            durationMs = 4500L,
            notes = trimmed,
            loopEnabled = false,
            loopLengthBeats = 3f,
            beatsPerBar = 3
        )
        val project = Project(
            id = "p_ser",
            name = "MIDI Ser",
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 30,
            bpm = 120f,
            beatsAndMeasuresEnabled = true,
            scenes = listOf(Scene(id = "s1", durationMs = 5000L, layers = listOf(midiLayer)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_ser", "MIDI Ser", 1080, 1920, 30)
        val restoredLayer = restored.scenes.first().layers.first() as MidiNoteLayer

        assertEquals(false, restoredLayer.loopEnabled)
        assertEquals(3f, restoredLayer.loopLengthBeats, 0.001f)
        assertEquals(3, restoredLayer.beatsPerBar)
        assertEquals(0f, restoredLayer.loopOffsetBeats, 0.001f)
    }

    @Test
    fun midiLooping_headExtendEarlierFillsEarlyDurationNonDestructively() {
        val ctx = RetimeContext(bpm = 120f, beatsEnabled = true, fps = 30)
        // 4-beat loop (2000ms @ 120 BPM) starting at 2000ms
        val layer = MidiNoteLayer(
            id = "midi_early",
            name = "Early Loop",
            startTimeMs = 2000L,
            durationMs = 2000L,
            notes = listOf(
                MidiNoteEvent("n0", 60, 0f, 1f, 0.9f),
                MidiNoteEvent("n1", 64, 1f, 1f, 0.9f),
                MidiNoteEvent("n2", 67, 2f, 1f, 0.9f),
                MidiNoteEvent("n3", 72, 3f, 1f, 0.9f)
            ),
            loopEnabled = true,
            loopLengthBeats = 4f,
            beatsPerBar = 4
        )

        // Extend left edge earlier by 1 full cycle (-2000ms = -4 beats) -> start 0ms, dur 4000ms (8 beats)
        val fullExtend = retimeLayer(layer, requestedStartMs = 0L, requestedEndMs = 4000L, ctx = ctx)
        assertNotNull(fullExtend)
        val fullLayer = fullExtend!!.layer as MidiNoteLayer
        assertEquals(0L, fullLayer.startTimeMs)
        assertEquals(4000L, fullLayer.durationMs)
        assertEquals(0f, fullLayer.loopOffsetBeats, 0.001f)
        assertEquals(4, fullLayer.notes.size)
        val fullExpanded = fullLayer.expandNotesForDuration(120f)
        assertEquals(8, fullExpanded.size)
        assertEquals(0f, fullExpanded.first().startBeat, 0.001f)
        assertEquals(60, fullExpanded.first().midiNote)
        assertEquals(7f, fullExpanded.last().startBeat, 0.001f)
        assertEquals(72, fullExpanded.last().midiNote)

        // Verify audio is actually audible in the early section (beat 0.1..0.9 = 50..450ms)
        val sr = 22050
        val pcm = MidiSynthesizer.synthesize(fullLayer, projectBpm = 120f, sampleRate = sr, channelCount = 2)
        val earlyStart = (50L * sr / 1000L).toInt() * 2
        val earlyEnd = (450L * sr / 1000L).toInt() * 2
        var earlyAvg = 0.0
        for (i in earlyStart until earlyEnd) earlyAvg += abs(pcm[i].toInt())
        earlyAvg /= (earlyEnd - earlyStart)
        assertTrue("Expected early looped audio to be audible, got avg=$earlyAvg", earlyAvg > 400.0)

        // Extend left edge earlier by 1 beat (-500ms) -> wraps loopOffsetBeats to 3.0
        val partialExtend = retimeLayer(layer, requestedStartMs = 1500L, requestedEndMs = 4000L, ctx = ctx)
        assertNotNull(partialExtend)
        val partialLayer = partialExtend!!.layer as MidiNoteLayer
        assertEquals(3f, partialLayer.loopOffsetBeats, 0.001f)
        val partialExpanded = partialLayer.expandNotesForDuration(120f)
        assertEquals(listOf(72, 60, 64, 67, 72), partialExpanded.map { it.midiNote })
        assertEquals(listOf(0f, 1f, 2f, 3f, 4f), partialExpanded.map { it.startBeat })

        // Trim forward by 1 beat (+500ms), then extend back to 2000ms -> notes remain intact & offset returns to 0
        val trimmed = retimeLayer(layer, requestedStartMs = 2500L, requestedEndMs = 4000L, ctx = ctx)!!.layer as MidiNoteLayer
        assertEquals(4, trimmed.notes.size)
        assertEquals(1f, trimmed.loopOffsetBeats, 0.001f)
        val shortExpanded = trimmed.expandNotesForDuration(120f)
        assertEquals(listOf(64, 67, 72), shortExpanded.map { it.midiNote })
        assertEquals(listOf(0f, 1f, 2f), shortExpanded.map { it.startBeat })

        val restored = retimeLayer(trimmed, requestedStartMs = 2000L, requestedEndMs = 4000L, ctx = ctx)!!.layer as MidiNoteLayer
        assertEquals(0f, restored.loopOffsetBeats, 0.001f)
        assertEquals(4, restored.notes.size)
    }

    @Test
    fun midiLooping_shortClipWrapsSustainedNoteAndSplitPreservesLoopPhaseAndSerialization() {
        val ctx = RetimeContext(bpm = 120f, beatsEnabled = true, fps = 30)
        // Sustained 2-beat note at beat 0..2, short 2-beat clip (1000ms) starting at beat 1 (loopOffsetBeats=1)
        val sustained = MidiNoteLayer(
            id = "midi_sust",
            name = "Sustained",
            startTimeMs = 0L,
            durationMs = 1000L,
            notes = listOf(MidiNoteEvent("s1", 60, 0f, 2f, 0.9f)),
            loopEnabled = true,
            loopLengthBeats = 4f,
            beatsPerBar = 4,
            loopOffsetBeats = 1f
        )
        val wrapped = sustained.expandNotesForDuration(120f)
        assertEquals(1, wrapped.size)
        assertEquals(0f, wrapped[0].startBeat, 0.001f)
        assertEquals(1f, wrapped[0].durationBeats, 0.001f)

        // Split a 2-cycle looping clip at 1500ms (beat 3)
        val loop = MidiNoteLayer(
            id = "midi_split",
            name = "Split Loop",
            startTimeMs = 1000L,
            durationMs = 4000L,
            notes = listOf(
                MidiNoteEvent("n0", 60, 0f, 1f, 0.9f),
                MidiNoteEvent("n1", 64, 1f, 1f, 0.9f),
                MidiNoteEvent("n2", 67, 2f, 1f, 0.9f),
                MidiNoteEvent("n3", 72, 3f, 1f, 0.9f)
            ),
            loopEnabled = true,
            loopLengthBeats = 4f,
            beatsPerBar = 4
        )
        var idSeq = 0
        val split = splitLayerAt(loop, splitTimeMs = 2500L, ctx = ctx) { "gen_${++idSeq}" }
        assertNotNull(split)
        val first = split!!.firstHalf as MidiNoteLayer
        val second = split.secondHalf as MidiNoteLayer
        assertTrue(first.loopEnabled)
        assertTrue(second.loopEnabled)
        assertEquals(0f, first.loopOffsetBeats, 0.001f)
        assertEquals(3f, second.loopOffsetBeats, 0.001f)
        assertEquals(listOf(60, 64, 67), first.expandNotesForDuration(120f).map { it.midiNote })
        assertEquals(listOf(72, 60, 64, 67, 72), second.expandNotesForDuration(120f).map { it.midiNote })

        // Verify serializer round-trip preserves loopOffsetBeats
        val project = Project(
            id = "p_offset",
            name = "MIDI Offset",
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 30,
            bpm = 120f,
            beatsAndMeasuresEnabled = true,
            scenes = listOf(Scene(id = "s1", durationMs = 5000L, layers = listOf(second)))
        )
        val json = ProjectSerializer.serializeProject(project)
        val restoredProj = ProjectSerializer.deserializeProject(json, "p_offset", "MIDI Offset", 1080, 1920, 30)
        val restoredSecond = restoredProj.scenes.first().layers.first() as MidiNoteLayer
        assertEquals(3f, restoredSecond.loopOffsetBeats, 0.001f)
    }
}
