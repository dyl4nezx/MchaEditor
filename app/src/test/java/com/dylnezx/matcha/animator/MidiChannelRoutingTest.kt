package com.dylnezx.matcha.animator

import android.content.Context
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
import com.dylnezx.matcha.animator.engine.audio.MidiEventScheduler
import com.dylnezx.matcha.animator.engine.audio.MidiFileParser
import com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer
import com.dylnezx.matcha.animator.engine.audio.SoundFontParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MidiChannelRoutingTest {

    private fun writeVlq(out: ByteArrayOutputStream, value: Int) {
        var v = value
        val buf = IntArray(4)
        var count = 0
        buf[count++] = v and 0x7F
        v = v ushr 7
        while (v > 0) {
            buf[count++] = (v and 0x7F) or 0x80
            v = v ushr 7
        }
        for (i in count - 1 downTo 0) out.write(buf[i])
    }

    private fun buildFormat0MultiChannelMidi(): ByteArray {
        val t = ByteArrayOutputStream()
        // Tempo: 120 BPM (500,000 us/quarter)
        writeVlq(t, 0); t.write(byteArrayOf(0xFF.toByte(), 0x51, 0x03, 0x07, 0xA1.toByte(), 0x20))
        // Program Change Ch 1 (0): 56 (Trumpet)
        writeVlq(t, 0); t.write(byteArrayOf(0xC0.toByte(), 56))
        // Program Change Ch 2 (1): 38 (Synth Bass 1)
        writeVlq(t, 0); t.write(byteArrayOf(0xC1.toByte(), 38))
        // Note On Ch 1 (C4), Ch 2 (E2), Ch 10 / 9 (Kick 36)
        writeVlq(t, 0); t.write(byteArrayOf(0x90.toByte(), 60, 100))
        writeVlq(t, 0); t.write(byteArrayOf(0x91.toByte(), 40, 110))
        writeVlq(t, 0); t.write(byteArrayOf(0x99.toByte(), 36, 120))
        // Note Off after 480 ticks (1 beat)
        writeVlq(t, 480); t.write(byteArrayOf(0x80.toByte(), 60, 0))
        writeVlq(t, 0); t.write(byteArrayOf(0x81.toByte(), 40, 0))
        writeVlq(t, 0); t.write(byteArrayOf(0x89.toByte(), 36, 0))
        // End of track
        writeVlq(t, 0); t.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))

        val trackBytes = t.toByteArray()
        val smf = ByteArrayOutputStream()
        smf.write("MThd".toByteArray(Charsets.US_ASCII))
        smf.write(byteArrayOf(0, 0, 0, 6)) // header length
        smf.write(byteArrayOf(0, 0)) // format 0
        smf.write(byteArrayOf(0, 1)) // 1 MTrk containing 3 channels
        smf.write(byteArrayOf(0x01, 0xE0.toByte())) // 480 TPQN
        smf.write("MTrk".toByteArray(Charsets.US_ASCII))
        smf.write(
            byteArrayOf(
                ((trackBytes.size ushr 24) and 0xFF).toByte(),
                ((trackBytes.size ushr 16) and 0xFF).toByte(),
                ((trackBytes.size ushr 8) and 0xFF).toByte(),
                (trackBytes.size and 0xFF).toByte()
            )
        )
        smf.write(trackBytes)
        return smf.toByteArray()
    }

    @Test
    fun format0MultiChannelMidi_splitsByChannelWithPerChannelPrograms() {
        val parsed = MidiFileParser.parseBytes(buildFormat0MultiChannelMidi(), "multi.mid")
        assertNotNull(parsed)
        assertEquals(3, parsed!!.tracks.size)

        val ch1 = parsed.tracks[0]
        val ch2 = parsed.tracks[1]
        val ch10 = parsed.tracks[2]

        assertEquals(0, ch1.channel)
        assertEquals(56, ch1.programNumber)
        assertEquals(0, ch1.notes.first().channel)
        assertEquals(56, ch1.notes.first().programNumber)

        assertEquals(1, ch2.channel)
        assertEquals(38, ch2.programNumber)
        assertEquals(1, ch2.notes.first().channel)
        assertEquals(38, ch2.notes.first().programNumber)

        assertEquals(9, ch10.channel)
        assertEquals(9, ch10.notes.first().channel)
        assertEquals(36, ch10.notes.first().midiNote)

        // Merged notes retain individual channel and program identities
        assertEquals(3, parsed.allMergedNotes.size)
        assertEquals(setOf(0, 1, 9), parsed.allMergedNotes.map { it.channel }.toSet())
    }

    @Test
    fun resolveInstrumentForTrack_mapsCh10ToDrumPadAndStandardKitAndProgramsToMchaSf2() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bank = SoundFontParser.loadBuiltInBank(context)!!

        val drumTrap = MidiFileParser.resolveInstrumentForTrack(channel = 9, programNumber = null, trackName = "Drums (Ch 10)", sfBank = bank)
        assertTrue(drumTrap.isDrumChannel)
        assertEquals(SamplerMode.DRUMPAD, drumTrap.samplerMode)
        assertEquals("built_in://drums", drumTrap.soundFontUri)
        assertEquals(128, drumTrap.soundFontPresetIndex)
        assertEquals(DrumPadKit.HARD_TRAP, drumTrap.drumKit)

        val drumLofi = MidiFileParser.resolveInstrumentForTrack(channel = 9, programNumber = null, trackName = "Lo-Fi Boom Bap Drums", sfBank = bank)
        assertEquals(DrumPadKit.SOULFUL_VINTAGE, drumLofi.drumKit)

        val drumBounce = MidiFileParser.resolveInstrumentForTrack(channel = 9, programNumber = null, trackName = "West Coast Bounce Kit", sfBank = bank)
        assertEquals(DrumPadKit.BOUNCE, drumBounce.drumKit)

        val trumpet = MidiFileParser.resolveInstrumentForTrack(channel = 0, programNumber = 56, trackName = "Lead", sfBank = bank)
        assertFalse(trumpet.isDrumChannel)
        assertEquals(SamplerMode.SOUNDFONT, trumpet.samplerMode)
        assertEquals(56, trumpet.soundFontPresetIndex)
        assertEquals("built_in://mchasf2", trumpet.soundFontUri)
        assertEquals("Trumpet", trumpet.soundFontName)

        val bass = MidiFileParser.resolveInstrumentForTrack(channel = 1, programNumber = 38, trackName = "Bass", sfBank = bank)
        assertEquals(38, bass.soundFontPresetIndex)
        assertEquals("built_in://bass", bass.soundFontUri)
        assertEquals("Synth Bass 1", bass.soundFontName)
    }

    @Test
    fun mergedMultiChannelLayer_routesEachNoteToItsOwnMchaSf2PresetAndDrumKit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bank = SoundFontParser.loadBuiltInBank(context)!!
        val parsed = MidiFileParser.parseBytes(buildFormat0MultiChannelMidi(), "multi.mid")!!

        val layer = MidiNoteLayer(
            id = "merged_ch",
            name = "Merged",
            transform = Transform(),
            durationMs = 1500L,
            samplerMode = SamplerMode.SOUNDFONT,
            soundFontUri = "built_in://mchasf2",
            soundFontPresetIndex = 0,
            midiChannel = 0,
            notes = parsed.allMergedNotes
        )

        // Direct per-note resolution checks
        assertEquals(56, SoundFontParser.resolvePresetForNote("built_in://mchasf2", 0, 0, 0, 56))
        assertEquals(38, SoundFontParser.resolvePresetForNote("built_in://mchasf2", 0, 0, 1, 38))
        assertEquals(128, SoundFontParser.resolvePresetForNote("built_in://mchasf2", 0, 0, 9, null))
        assertEquals(128, SoundFontParser.resolvePresetForNote("built_in://piano", 0, 9, -1, null))

        // Real-time scheduler prepares distinct SF2 samples per note channel/program
        val state = MidiEventScheduler.prepareState(layer, 120f, 44100, 2, soundFontBank = bank)
        assertEquals(3, state.notes.size)
        val drumNote = state.notes.first { it.midiNote == 36 }
        assertNotNull(drumNote.sfSample)
        assertFalse("Ch 10 drum sample in MchaSF2 must be one-shot", drumNote.sfSample!!.loopEnabled)

        // Offline synthesis renders cleanly and audibly
        val pcm = MidiSynthesizer.synthesize(context, layer, 120f, 44100, 2)
        val peak = pcm.maxOf { abs(it.toInt()) }
        assertTrue("Merged multi-channel MchaSF2 render must be audible, peak=$peak", peak > 1000)
    }

    @Test
    fun drumPadKeyMap_mapsFullGmPercussionRangeWithoutMisroutingTo808() {
        val tomKeys = setOf(41, 43, 45, 47, 48, 50)
        for (key in 35..81) {
            val (pad, _) = DrumPadEngine.resolvePadAndOffset(key)
            assertTrue("Pad index out of range for GM key $key", pad in 0 until DrumPadEngine.PAD_COUNT)
            if (key !in tomKeys) {
                assertTrue("Perc/cymbal key $key should not map to 808 pad 5", pad != 5)
            }
        }
        assertEquals(6, DrumPadEngine.resolvePadAndOffset(51).first) // Ride Cymbal -> FX Cymbal
        assertEquals(7, DrumPadEngine.resolvePadAndOffset(54).first) // Tambourine -> Perc
        assertEquals(7, DrumPadEngine.resolvePadAndOffset(70).first) // Maracas -> Perc
    }

    @Test
    fun projectSerializer_roundTripsMidiChannelAndPerNoteProgramMetadata() {
        val original = MidiNoteLayer(
            id = "ch_ser",
            name = "Channel Test",
            transform = Transform(),
            samplerMode = SamplerMode.SOUNDFONT,
            soundFontUri = "built_in://mchasf2",
            soundFontPresetIndex = 56,
            midiChannel = 9,
            notes = listOf(
                MidiNoteEvent("n1", 60, 0f, 1f, 0.9f, channel = 0, programNumber = 56),
                MidiNoteEvent("n2", 36, 0f, 0.25f, 0.95f, channel = 9, programNumber = null)
            )
        )
        val project = Project(
            id = "proj_ch",
            name = "Channel Project",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 4000L, listOf(original)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "proj_ch", "Channel Project", 1080, 1920, 30)
        val layer = restored.scenes.first().layers.first() as MidiNoteLayer

        assertEquals(9, layer.midiChannel)
        assertEquals(0, layer.notes[0].channel)
        assertEquals(56, layer.notes[0].programNumber)
        assertEquals(9, layer.notes[1].channel)
        assertEquals(null, layer.notes[1].programNumber)
    }
}
