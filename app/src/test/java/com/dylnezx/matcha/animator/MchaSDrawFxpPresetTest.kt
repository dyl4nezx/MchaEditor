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
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.engine.audio.MchaSDrawEngine
import com.dylnezx.matcha.animator.engine.audio.MchaSDrawPresetLibrary
import com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer
import com.dylnezx.matcha.animator.ui.editor.audio.MchaSDrawPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MchaSDrawFxpPresetTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun loadBuiltInPresets_loadsAllSixAuthenticFxpPresetsWithExactParamsAndWavetables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val presets = MchaSDrawPresetLibrary.loadBuiltInPresets(context)

        assertEquals(6, presets.size)
        assertEquals(
            listOf("Default", "Accordion", "Brass", "Guitar", "Piano", "Stringpad"),
            presets.map { it.name }
        )

        val byId = presets.associateBy { it.id }

        val defaultPreset = byId.getValue("default")
        assertEquals(0.05f, defaultPreset.params.attack, 0.001f)
        assertEquals(0.35f, defaultPreset.params.decay, 0.001f)
        assertEquals(0.75f, defaultPreset.params.sustain, 0.001f)
        assertEquals(0.30f, defaultPreset.params.release, 0.001f)
        assertEquals(0.85f, defaultPreset.params.cutoff, 0.001f)
        assertEquals(0.15f, defaultPreset.params.reso, 0.001f)
        assertEquals(0.34f, defaultPreset.params.unison, 0.001f)
        assertEquals(0.25f, defaultPreset.params.detune, 0.001f)
        assertEquals(0.45f, defaultPreset.params.vibRate, 0.001f)
        assertEquals(0.00f, defaultPreset.params.vibDep, 0.001f)
        assertEquals(0.40f, defaultPreset.params.dlyTime, 0.001f)
        assertEquals(0.20f, defaultPreset.params.dlyMix, 0.001f)
        assertEquals(0.00f, defaultPreset.params.glide, 0.001f)
        assertEquals(0.70f, defaultPreset.params.volume, 0.001f)

        val accordion = byId.getValue("accordion")
        assertEquals(1.0f, accordion.params.sustain, 0.001f)
        assertEquals(0.2875f, accordion.params.detune, 0.001f)

        val brass = byId.getValue("brass")
        assertEquals(1.0f, brass.params.unison, 0.001f)
        assertEquals(0.30f, brass.params.detune, 0.001f)

        val guitar = byId.getValue("guitar")
        assertEquals(1.0f, guitar.params.unison, 0.001f)
        assertEquals(0.0f, guitar.params.detune, 0.001f)
        assertEquals(0.0f, guitar.params.dlyMix, 0.001f)

        val piano = byId.getValue("piano")
        assertEquals(1.0f, piano.params.unison, 0.001f)
        assertEquals(0.075f, piano.params.detune, 0.001f)
        assertEquals(0.0f, piano.params.vibRate, 0.001f)

        val stringpad = byId.getValue("stringpad")
        assertEquals(1.0f, stringpad.params.unison, 0.001f)
        assertEquals(0.3688f, stringpad.params.detune, 0.001f)
        assertEquals(0.2187f, stringpad.params.vibDep, 0.001f)

        presets.forEach { preset ->
            assertEquals(MchaSDrawEngine.TABLE_SIZE, preset.params.table2048.size)
            assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, preset.wavetableUi.size)
            assertTrue("Preset ${preset.name} 2048 table out of range", preset.params.table2048.all { it in -1f..1f })
            assertTrue("Preset ${preset.name} UI table out of range", preset.wavetableUi.all { it in -1f..1f })
            val peak = preset.params.table2048.maxOf { abs(it) }
            assertTrue("Preset ${preset.name} wavetable should be non-silent, peak=$peak", peak > 0.5f)
        }
    }

    @Test
    fun applyToAndMatchesLayer_updatesAllFourteenParamsAndSynthesizesAudibly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val presets = MchaSDrawPresetLibrary.loadBuiltInPresets(context)
        val stringpad = presets.first { it.id == "stringpad" }
        val guitar = presets.first { it.id == "guitar" }

        val baseLayer = MidiNoteLayer(
            id = "fxp_test",
            name = "FXP Test",
            durationMs = 1000L,
            transform = Transform(),
            samplerMode = SamplerMode.MCHASDRAW,
            notes = listOf(MidiNoteEvent("n1", 60, 0f, 1f, 0.9f))
        )

        val applied = stringpad.applyTo(baseLayer)
        assertTrue(stringpad.matchesLayer(applied))
        assertFalse(guitar.matchesLayer(applied))
        assertEquals(stringpad.params.sustain, applied.drawSustain, 0.0001f)
        assertEquals(stringpad.params.unison, applied.drawUnison, 0.0001f)
        assertEquals(stringpad.params.detune, applied.drawDetune, 0.0001f)
        assertEquals(stringpad.params.vibDep, applied.drawVibDep, 0.0001f)
        assertEquals(stringpad.wavetableUi, applied.drawWavetable)

        val pcm = MidiSynthesizer.synthesize(applied, projectBpm = 120f, sampleRate = 44100, channelCount = 2)
        val maxAmp = pcm.maxOf { abs(it.toInt()) }
        assertTrue("Synthesized Stringpad preset must be audible, maxAmp=$maxAmp", maxAmp > 500)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseFxpBytes_rejectsTruncatedBuffer() {
        MchaSDrawPresetLibrary.parseFxpBytes(ByteArray(32), "Broken.fxp")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseFxpBytes_rejectsInvalidMagic() {
        val bad = ByteArray(MchaSDrawPresetLibrary.EXPECTED_FILE_SIZE)
        ByteBuffer.wrap(bad).order(ByteOrder.BIG_ENDIAN).put("NOPE".toByteArray(Charsets.US_ASCII))
        MchaSDrawPresetLibrary.parseFxpBytes(bad, "BadMagic.fxp")
    }

    @Test
    fun parseFxpBytes_clampsNonFiniteAndOutOfRangeValues() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val validBytes = context.assets.open("${MchaSDrawPresetLibrary.ASSET_DIR}/Default.fxp").use { it.readBytes() }
        val mutated = validBytes.copyOf()
        val payload = ByteBuffer.wrap(mutated, MchaSDrawPresetLibrary.FXP_HEADER_SIZE, MchaSDrawPresetLibrary.EXPECTED_PAYLOAD_BYTES)
            .slice()
            .order(ByteOrder.LITTLE_ENDIAN)
        payload.putFloat(0, Float.NaN)
        payload.putFloat(4, 2.5f)
        payload.putFloat(MchaSDrawPresetLibrary.PARAM_COUNT * 4, -4.0f)
        payload.putFloat((MchaSDrawPresetLibrary.PARAM_COUNT + 1) * 4, Float.POSITIVE_INFINITY)

        val parsed = MchaSDrawPresetLibrary.parseFxpBytes(mutated, "Mutated.fxp")
        assertEquals(0f, parsed.params.attack, 0.0001f)
        assertEquals(1f, parsed.params.decay, 0.0001f)
        assertEquals(-1f, parsed.params.table2048[0], 0.0001f)
        assertEquals(0f, parsed.params.table2048[1], 0.0001f)
    }

    @Test
    fun composeUi_selectingFxpPresetsUpdatesLayerParamsAndWavetable() {
        var latestLayer = MidiNoteLayer(
            id = "ui_fxp",
            name = "UI FXP",
            transform = Transform(),
            samplerMode = SamplerMode.MCHASDRAW
        )

        composeTestRule.setContent {
            MaterialTheme {
                var currentLayer by remember { mutableStateOf(latestLayer) }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MchaSDrawPanel(
                        layer = currentLayer,
                        onLayerUpdated = { updated ->
                            currentLayer = updated
                            latestLayer = updated
                        }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("mchasdraw_fxp_preset_stringpad").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("mchasdraw_fxp_preset_stringpad").assertIsSelected()
        assertEquals(1.0f, latestLayer.drawUnison, 0.001f)
        assertEquals(0.3688f, latestLayer.drawDetune, 0.001f)
        assertEquals(0.2187f, latestLayer.drawVibDep, 0.001f)
        assertEquals(MchaSDrawEngine.UI_TABLE_SIZE, latestLayer.drawWavetable.size)

        composeTestRule.onNodeWithTag("mchasdraw_fxp_preset_guitar").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("mchasdraw_fxp_preset_guitar").assertIsSelected()
        assertEquals(0.0f, latestLayer.drawDetune, 0.001f)
        assertEquals(0.0f, latestLayer.drawDlyMix, 0.001f)
    }
}
