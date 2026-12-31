package com.dylnezx.matcha.animator

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.engine.audio.MidiEventScheduler
import com.dylnezx.matcha.animator.engine.audio.MidiRealtimeEngine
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BuiltInSoundFontSf2Test {

    @Test
    fun mchaSf2_isValidRiffSfbkWith128GmInstrumentsAnd1DrumKit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bytes = context.assets.open(SoundFontParser.BUILT_IN_SF2_ASSET).use { it.readBytes() }

        assertTrue("SF2 asset must contain all 128 GM instruments + drum kit", bytes.size > 1_000_000)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("sfbk", String(bytes, 8, 4, Charsets.US_ASCII))
        val declaredSize = ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(bytes.size - 8, declaredSize)

        val bank = SoundFontParser.loadBuiltInBank(context)
        assertNotNull("Built-in MchaSF2 bank must parse cleanly", bank)
        assertEquals("MchaSF2", bank!!.bankName)
        assertEquals(129, bank.presets.size)

        val melodic = bank.presets.filter { it.bank == 0 }
        val drumKits = bank.presets.filter { it.bank == 128 }
        assertEquals(128, melodic.size)
        assertEquals(1, drumKits.size)
        assertEquals((0..127).toList(), melodic.map { it.presetNumber })
        assertEquals("Acoustic Grand", melodic.first().name)
        assertEquals("Gunshot", melodic.last().name)
        assertEquals(0, drumKits.first().presetNumber)
        assertEquals(128, drumKits.first().index)
        assertEquals("Standard Kit", drumKits.first().name)

        // parseUri must return the real MchaSF2 bank for built_in:// URIs
        assertNotNull(SoundFontParser.parseUri(context, "built_in://mchasf2"))
        assertNotNull(SoundFontParser.parseUri(context, "built_in://piano"))
        assertNotNull(SoundFontParser.parseUri(context, "built_in://epiano"))
        assertNotNull(SoundFontParser.parseUri(context, "built_in://bass"))
        assertNotNull(SoundFontParser.parseUri(context, "built_in://drums"))
    }

    @Test
    fun mchaSf2_resolvesEveryMelodicInstrumentAndFullDrumKitKeyMap() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bank = SoundFontParser.loadBuiltInBank(context)!!

        // Every single one of the 128 melodic instruments must resolve audible PCM
        for (presetIdx in 0..127) {
            val sample = bank.resolveSampleForNote(presetIdx, 60, 100)
            assertNotNull("Missing sample for GM instrument $presetIdx", sample)
            assertTrue("Instrument $presetIdx sample must be audible", sample!!.pcm.maxOf { abs(it.toInt()) } > 4_000)
            assertTrue("Instrument $presetIdx pitchFactor must be positive", sample.pitchFactor > 0f)
        }

        // Standard Drum Kit (index 128, bank 128) must cover every GM percussion key 35..81 as one-shot
        for (drumKey in 35..81) {
            val sample = bank.resolveSampleForNote(128, drumKey, 110)
            assertNotNull("Missing drum sample for key $drumKey", sample)
            assertFalse("Drum key $drumKey must be one-shot (non-looping)", sample!!.loopEnabled)
            assertTrue("Drum key $drumKey must be audible", sample.pcm.maxOf { abs(it.toInt()) } > 4_000)
        }

        // Core kit keys play at unshifted pitch (pitchFactor == 1.0)
        for (coreKey in listOf(36, 38, 39, 42, 46, 49, 51, 56)) {
            assertEquals(1.0f, bank.resolveSampleForNote(128, coreKey)!!.pitchFactor, 0.01f)
        }
    }

    @Test
    fun resolveEffectivePresetIndex_honorsExplicitIndexAndLegacyUris() {
        // Legacy URIs with default presetIndex 0 map to their GM counterparts
        assertEquals(0, SoundFontParser.resolveEffectivePresetIndex("built_in://piano", 0))
        assertEquals(4, SoundFontParser.resolveEffectivePresetIndex("built_in://epiano", 0))
        assertEquals(38, SoundFontParser.resolveEffectivePresetIndex("built_in://bass", 0))
        assertEquals(128, SoundFontParser.resolveEffectivePresetIndex("built_in://drums", 0))
        assertEquals(0, SoundFontParser.resolveEffectivePresetIndex("built_in://mchasf2", 0))

        // Explicit presetIndex > 0 allows selecting any of the 129 presets
        assertEquals(56, SoundFontParser.resolveEffectivePresetIndex("built_in://mchasf2", 56))
        assertEquals(128, SoundFontParser.resolveEffectivePresetIndex("built_in://piano", 128))
    }

    @Test
    fun synthesizeAndRealtimeEngine_playDistinctRealMchaSf2InstrumentsAndDrums() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bank = SoundFontParser.loadBuiltInBank(context)!!

        val base = MidiNoteLayer(
            id = "mchasf2_test",
            name = "MchaSF2 Track",
            durationMs = 1000L,
            transform = Transform(),
            samplerMode = SamplerMode.SOUNDFONT,
            notes = listOf(MidiNoteEvent("n1", 60, 0f, 1.5f, 0.9f))
        )

        val pianoLayer = base.copy(soundFontUri = "built_in://piano", soundFontPresetIndex = 0)
        val epianoLayer = base.copy(soundFontUri = "built_in://epiano", soundFontPresetIndex = 4)
        val bassLayer = base.copy(soundFontUri = "built_in://bass", soundFontPresetIndex = 38)
        val trumpetLayer = base.copy(soundFontUri = "built_in://mchasf2", soundFontPresetIndex = 56)
        val drumLayer = base.copy(
            soundFontUri = "built_in://drums",
            soundFontPresetIndex = 128,
            notes = listOf(
                MidiNoteEvent("k1", 36, 0f, 0.5f, 1.0f),
                MidiNoteEvent("s1", 38, 1f, 0.5f, 1.0f)
            )
        )

        val pianoState = MidiEventScheduler.prepareState(pianoLayer, 120f, 44100, 2, soundFontBank = bank)
        val trumpetState = MidiEventScheduler.prepareState(trumpetLayer, 120f, 44100, 2, soundFontBank = bank)
        val drumState = MidiEventScheduler.prepareState(drumLayer, 120f, 44100, 2, soundFontBank = bank)
        assertNotNull(pianoState.notes.first().sfSample)
        assertNotNull(trumpetState.notes.first().sfSample)
        assertNotNull(drumState.notes.first().sfSample)
        assertFalse(drumState.notes.first().sfSample!!.loopEnabled)

        val pianoPcm = MidiSynthesizer.synthesize(context, pianoLayer, 120f, 22050, 2)
        val epianoPcm = MidiSynthesizer.synthesize(context, epianoLayer, 120f, 22050, 2)
        val bassPcm = MidiSynthesizer.synthesize(context, bassLayer, 120f, 22050, 2)
        val trumpetPcm = MidiSynthesizer.synthesize(context, trumpetLayer, 120f, 22050, 2)
        val drumPcm = MidiSynthesizer.synthesize(context, drumLayer, 120f, 22050, 2)

        assertTrue("Piano SF2 must be audible", pianoPcm.map { abs(it.toInt()) }.average() > 500.0)
        assertTrue("EPiano SF2 must be audible", epianoPcm.map { abs(it.toInt()) }.average() > 500.0)
        assertTrue("Bass SF2 must be audible", bassPcm.map { abs(it.toInt()) }.average() > 500.0)
        assertTrue("Trumpet SF2 must be audible", trumpetPcm.map { abs(it.toInt()) }.average() > 500.0)
        assertTrue("Drum Kit SF2 must be audible", drumPcm.map { abs(it.toInt()) }.average() > 500.0)

        assertFalse("Piano and EPiano renders must differ", pianoPcm.contentEquals(epianoPcm))
        assertFalse("Piano and Bass renders must differ", pianoPcm.contentEquals(bassPcm))
        assertFalse("Piano and Trumpet renders must differ", pianoPcm.contentEquals(trumpetPcm))
        assertFalse("Piano and Drum renders must differ", pianoPcm.contentEquals(drumPcm))

        val rt = MidiRealtimeEngine(sampleRate = 44100, channels = 2)
        val block0 = rt.process(drumLayer, startFrame = 0L, frameCount = 1024, bpm = 120f, soundFontBank = bank)
        assertTrue("Realtime drum kit output must be audible", block0.maxOf { abs(it.toInt()) } > 1000)
    }
}
