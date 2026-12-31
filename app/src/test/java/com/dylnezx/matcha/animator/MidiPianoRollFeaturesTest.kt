package com.dylnezx.matcha.animator

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.engine.audio.MidiPianoRollOps
import com.dylnezx.matcha.animator.ui.editor.audio.MidiPianoRollCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class MidiPianoRollFeaturesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun ops_applyLegato_connectsNotesToNextOnsetAndPreservesChords() {
        val n1 = MidiNoteEvent(id = "n1", midiNote = 60, startBeat = 0f, durationBeats = 0.5f)
        val n1Chord = MidiNoteEvent(id = "n1b", midiNote = 64, startBeat = 0f, durationBeats = 0.5f)
        val n2 = MidiNoteEvent(id = "n2", midiNote = 62, startBeat = 2f, durationBeats = 0.5f)
        val n3 = MidiNoteEvent(id = "n3", midiNote = 67, startBeat = 3.5f, durationBeats = 1f)

        val result = MidiPianoRollOps.applyLegato(listOf(n1, n1Chord, n2, n3))
        val byId = result.associateBy { it.id }

        assertEquals(2.0f, byId["n1"]!!.durationBeats, 0.001f)
        assertEquals(2.0f, byId["n1b"]!!.durationBeats, 0.001f)
        assertEquals(1.5f, byId["n2"]!!.durationBeats, 0.001f)
        // Last note stays unchanged
        assertEquals(1.0f, byId["n3"]!!.durationBeats, 0.001f)
    }

    @Test
    fun ops_copyAndPaste_preservesRelativeOffsetsAndGeneratesFreshIds() {
        val n1 = MidiNoteEvent(id = "n1", midiNote = 60, startBeat = 0.5f, durationBeats = 0.5f)
        val n2 = MidiNoteEvent(id = "n2", midiNote = 64, startBeat = 1.5f, durationBeats = 1.0f)
        val n3 = MidiNoteEvent(id = "n3", midiNote = 67, startBeat = 4.0f, durationBeats = 1.0f)

        val copied = MidiPianoRollOps.copyNotes(listOf(n1, n2, n3), selectedIds = setOf("n1", "n2"))
        assertEquals(2, copied.size)
        assertEquals(listOf("n1", "n2"), copied.map { it.id })

        val (pastedList, newIds) = MidiPianoRollOps.pasteNotes(listOf(n1, n2, n3), copied)
        assertEquals(5, pastedList.size)
        assertEquals(2, newIds.size)
        assertFalse(newIds.contains("n1"))
        assertFalse(newIds.contains("n2"))

        val pastedOnly = pastedList.filter { it.id in newIds }.sortedBy { it.startBeat }
        // Existing end is 5.0f; copied relative gap between n1 (0.5) and n2 (1.5) is 1.0 beat
        assertEquals(5.0f, pastedOnly[0].startBeat, 0.001f)
        assertEquals(6.0f, pastedOnly[1].startBeat, 0.001f)
        assertEquals(60, pastedOnly[0].midiNote)
        assertEquals(64, pastedOnly[1].midiNote)

        val expandedMs = MidiPianoRollOps.ensureDurationMs(2000L, pastedList, bpm = 120f)
        // 7 beats @ 120 BPM = 3500ms
        assertTrue("Expected durationMs >= 3500, got $expandedMs", expandedMs >= 3500L)
    }

    @Test
    fun ops_stretchNoteLength_and_stretchNoteSpeed() {
        val n1 = MidiNoteEvent(id = "n1", midiNote = 60, startBeat = 1f, durationBeats = 1f)
        val n2 = MidiNoteEvent(id = "n2", midiNote = 64, startBeat = 3f, durationBeats = 1f)

        val stretchedLen = MidiPianoRollOps.stretchNoteLength(
            notes = listOf(n1, n2),
            targetIds = setOf("n1"),
            origDurations = mapOf("n1" to 1f),
            deltaBeats = 1.1f,
            quantum = 0.25f
        )
        assertEquals(1f, stretchedLen[0].startBeat, 0.001f)
        assertEquals(2.0f, stretchedLen[0].durationBeats, 0.001f)
        assertEquals(1f, stretchedLen[1].durationBeats, 0.001f)

        // Speed stretch: span = 3.0 beats (1..4); deltaBeats = -1.5 => 2.0x faster (half duration & gap)
        val (fastNotes, mult) = MidiPianoRollOps.stretchNoteSpeed(
            origNotesSnapshot = listOf(n1, n2),
            targetIds = setOf("n1", "n2"),
            anchorBeat = 1f,
            origSpanBeats = 3f,
            deltaBeats = -1.5f
        )
        assertEquals(2.0f, mult, 0.05f)
        assertEquals(1.0f, fastNotes[0].startBeat, 0.001f)
        assertEquals(0.5f, fastNotes[0].durationBeats, 0.001f)
        assertEquals(2.0f, fastNotes[1].startBeat, 0.001f)
        assertEquals(0.5f, fastNotes[1].durationBeats, 0.001f)
    }

    @Test
    fun ops_selectNotesInRect_filtersPitchAndBeatRange() {
        val notes = listOf(
            MidiNoteEvent(id = "a", midiNote = 60, startBeat = 0f, durationBeats = 1f),
            MidiNoteEvent(id = "b", midiNote = 64, startBeat = 2f, durationBeats = 1f),
            MidiNoteEvent(id = "c", midiNote = 71, startBeat = 2f, durationBeats = 1f)
        )
        val sel = MidiPianoRollOps.selectNotesInRect(
            notes = notes,
            minBeat = 1.5f,
            maxBeat = 3.5f,
            minMidi = 62,
            maxMidi = 67
        )
        assertEquals(setOf("b"), sel)
    }

    @Test
    fun ui_toolbarButtons_legatoCopyPaste_andCellTapWork() {
        val initialNotes = listOf(
            MidiNoteEvent(id = "u1", midiNote = 60, startBeat = 0f, durationBeats = 0.5f),
            MidiNoteEvent(id = "u2", midiNote = 64, startBeat = 2f, durationBeats = 0.5f)
        )
        var latestLayer = MidiNoteLayer(id = "layer1", name = "Synth", durationMs = 4000L, notes = initialNotes)

        composeTestRule.setContent {
            MaterialTheme {
                var layerState by remember { mutableStateOf(latestLayer) }
                var baseOctave by remember { mutableIntStateOf(4) }
                var noteDur by remember { mutableFloatStateOf(0.5f) }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MidiPianoRollCard(
                        layer = layerState,
                        projectBpm = 120f,
                        baseOctave = baseOctave,
                        onBaseOctaveChange = { baseOctave = it },
                        noteDurationBeats = noteDur,
                        onNoteDurationBeatsChange = { noteDur = it },
                        onImportMidiClick = {},
                        onLayerUpdated = {
                            layerState = it
                            latestLayer = it
                        }
                    )
                }
            }
        }

        // Paste disabled until Copy is pressed
        composeTestRule.onNodeWithTag("midi_paste_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("midi_legato_button").assertIsEnabled()

        // Press Legato -> u1 expands from 0.5f to 2.0f
        composeTestRule.onNodeWithTag("midi_legato_button").performClick()
        assertEquals(2.0f, latestLayer.notes.first { it.id == "u1" }.durationBeats, 0.001f)

        // Press Copy then Paste -> duplicates the 2 notes to 4 notes
        composeTestRule.onNodeWithTag("midi_copy_button").performClick()
        composeTestRule.onNodeWithTag("midi_paste_button").assertIsEnabled().performClick()
        assertEquals(4, latestLayer.notes.size)

        // Tap blank cell (C4 = 60, step 10 -> beat 5.0) adds a new note
        composeTestRule.onNodeWithTag("midi_cell_60_10").performScrollTo().performClick()
        assertEquals(5, latestLayer.notes.size)
        assertTrue(latestLayer.notes.any { it.midiNote == 60 && kotlin.math.abs(it.startBeat - 5f) < 0.05f })
    }

    @Test
    fun ui_rightMidLengthHandle_and_rightDownSpeedHandle_stretchNotes() {
        val initialNotes = listOf(
            MidiNoteEvent(id = "n1", midiNote = 64, startBeat = 0f, durationBeats = 1.0f),
            MidiNoteEvent(id = "n2", midiNote = 67, startBeat = 2.0f, durationBeats = 1.0f)
        )
        var latestLayer = MidiNoteLayer(id = "layer2", name = "Lead", durationMs = 4000L, notes = initialNotes)

        composeTestRule.setContent {
            MaterialTheme {
                var layerState by remember { mutableStateOf(latestLayer) }
                var baseOctave by remember { mutableIntStateOf(4) }
                var noteDur by remember { mutableFloatStateOf(0.5f) }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MidiPianoRollCard(
                        layer = layerState,
                        projectBpm = 120f,
                        baseOctave = baseOctave,
                        onBaseOctaveChange = { baseOctave = it },
                        noteDurationBeats = noteDur,
                        onNoteDurationBeatsChange = { noteDur = it },
                        onImportMidiClick = {},
                        onLayerUpdated = {
                            layerState = it
                            latestLayer = it
                        }
                    )
                }
            }
        }

        // Drag right-mid short bar on n1 rightward -> increases n1 durationBeats while startBeat stays 0f
        composeTestRule.onNodeWithTag("midi_note_length_handle_n1").performTouchInput {
            swipeRight(startX = center.x, endX = center.x + 150f, durationMillis = 200L)
        }
        composeTestRule.waitForIdle()
        val updatedN1 = latestLayer.notes.first { it.id == "n1" }
        assertTrue("Expected n1 duration > 1.0f, got ${updatedN1.durationBeats}", updatedN1.durationBeats > 1.0f)
        assertEquals(0f, updatedN1.startBeat, 0.001f)

        val beforeSpeedN2Start = latestLayer.notes.first { it.id == "n2" }.startBeat
        // Drag right-down long bar on n1 rightward -> slows speed (scales n2 startBeat later & increases duration)
        composeTestRule.onNodeWithTag("midi_note_speed_handle_n1").performTouchInput {
            swipeRight(startX = center.x, endX = center.x + 200f, durationMillis = 250L)
        }
        composeTestRule.waitForIdle()
        val afterSpeedN2Start = latestLayer.notes.first { it.id == "n2" }.startBeat
        assertTrue(
            "Expected n2 startBeat to increase after rightward speed drag ($beforeSpeedN2Start -> $afterSpeedN2Start)",
            afterSpeedN2Start > beforeSpeedN2Start
        )

        // Drag dedicated bottom speed stretch bar leftward -> speeds up phrase
        val beforeBarDragStart = afterSpeedN2Start
        composeTestRule.onNodeWithTag("midi_phrase_speed_handle").performTouchInput {
            down(center)
            moveBy(Offset(-220f, 0f))
            up()
        }
        composeTestRule.waitForIdle()
        val afterBarDragStart = latestLayer.notes.first { it.id == "n2" }.startBeat
        assertNotEquals(beforeBarDragStart, afterBarDragStart, 0.01f)
    }

    @Test
    fun ui_holdBlankCellTwoSeconds_spreadMarqueeSquare_selectsNotesWithoutAddingBlankNote() {
        val initialNotes = listOf(
            MidiNoteEvent(id = "sel1", midiNote = 64, startBeat = 1.0f, durationBeats = 1.0f),
            MidiNoteEvent(id = "sel2", midiNote = 62, startBeat = 1.5f, durationBeats = 1.0f),
            MidiNoteEvent(id = "outside", midiNote = 71, startBeat = 5.0f, durationBeats = 0.5f)
        )
        var latestLayer = MidiNoteLayer(id = "layer3", name = "Pad", durationMs = 4000L, notes = initialNotes)

        composeTestRule.setContent {
            MaterialTheme {
                var layerState by remember { mutableStateOf(latestLayer) }
                var baseOctave by remember { mutableIntStateOf(4) }
                var noteDur by remember { mutableFloatStateOf(0.5f) }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MidiPianoRollCard(
                        layer = layerState,
                        projectBpm = 120f,
                        baseOctave = baseOctave,
                        onBaseOctaveChange = { baseOctave = it },
                        noteDurationBeats = noteDur,
                        onNoteDurationBeatsChange = { noteDur = it },
                        onImportMidiClick = {},
                        onLayerUpdated = {
                            layerState = it
                            latestLayer = it
                        },
                        marqueeHoldTimeoutMs = 2000L
                    )
                }
            }
        }

        val stepPx = with(composeTestRule.density) { 36.dp.toPx() }
        val rowPx = with(composeTestRule.density) { 34.dp.toPx() }

        // Blank cell at step 0 (beat 0.0), semi 6 (F#4, row 5 from top) -> no note there
        val blankStart = Offset(stepPx * 0.5f, rowPx * 5.5f)
        // Spread across beat 2.0 (step 4) and row 10 (C#4/D4/E4 region covering midi 62 and 64 at rows 9 and 7)
        val spreadEnd = Offset(stepPx * 4.5f, rowPx * 10.0f)

        composeTestRule.onNodeWithTag("midi_piano_roll_grid").performTouchInput {
            down(blankStart)
        }
        // Hold still for 2.05 seconds
        composeTestRule.mainClock.advanceTimeBy(2050L)
        composeTestRule.waitForIdle()

        // Marquee overlay should now be displayed
        composeTestRule.onNodeWithTag("midi_selection_marquee").assertIsDisplayed()

        // Spread square to cover sel1 (midi 64, beat 1..2) & sel2 (midi 62, beat 1.5..2.5)
        composeTestRule.onNodeWithTag("midi_piano_roll_grid").performTouchInput {
            moveTo(spreadEnd)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("midi_selection_marquee").assertIsDisplayed()

        // Release finger
        composeTestRule.onNodeWithTag("midi_piano_roll_grid").performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()

        // Marquee did NOT accidentally add a new note on the blank start cell
        assertEquals(3, latestLayer.notes.size)

        // Selection delete button is now visible and reflects the 2 selected notes
        composeTestRule.onNodeWithTag("midi_delete_selected_button").assertIsDisplayed().performClick()
        assertEquals(1, latestLayer.notes.size)
        assertEquals("outside", latestLayer.notes.single().id)
    }

    @Test
    fun ui_expandButton_opensFullScreenMultiOctavePianoRollAndPreservesEdits() {
        val initialNotes = listOf(
            MidiNoteEvent(id = "e1", midiNote = 60, startBeat = 0f, durationBeats = 0.5f),
            MidiNoteEvent(id = "e2", midiNote = 64, startBeat = 2f, durationBeats = 0.5f)
        )
        var latestLayer = MidiNoteLayer(id = "layer_expand", name = "Lead", durationMs = 4000L, notes = initialNotes)
        var playToggledCount = 0

        composeTestRule.setContent {
            MaterialTheme {
                var layerState by remember { mutableStateOf(latestLayer) }
                var baseOctave by remember { mutableIntStateOf(4) }
                var noteDur by remember { mutableFloatStateOf(0.5f) }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MidiPianoRollCard(
                        layer = layerState,
                        projectBpm = 120f,
                        baseOctave = baseOctave,
                        onBaseOctaveChange = { baseOctave = it },
                        noteDurationBeats = noteDur,
                        onNoteDurationBeatsChange = { noteDur = it },
                        onImportMidiClick = {},
                        onLayerUpdated = {
                            layerState = it
                            latestLayer = it
                        },
                        isPreviewPlaying = false,
                        onTogglePreviewPlay = { playToggledCount++ }
                    )
                }
            }
        }

        // Expand button is visible in collapsed card
        composeTestRule.onNodeWithTag("midi_expand_piano_roll_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // Fullscreen expanded dialog is shown with collapse & preview play controls
        composeTestRule.onNodeWithTag("midi_expanded_piano_roll_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("midi_collapse_piano_roll_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("midi_expanded_play_button").assertIsDisplayed().performClick()
        assertEquals(1, playToggledCount)

        // Expanded mode renders 3 octaves (C3-B5 around C4), allowing direct edits in C3 (MIDI 48)
        composeTestRule.onNodeWithTag("midi_cell_48_2").performScrollTo().performClick()
        assertEquals(3, latestLayer.notes.size)
        assertTrue(latestLayer.notes.any { it.midiNote == 48 })

        // Toolbar Legato works inside expanded dialog
        composeTestRule.onNodeWithTag("midi_legato_button").performClick()
        assertEquals(1.0f, latestLayer.notes.first { it.id == "e1" }.durationBeats, 0.001f)

        // Collapsing returns to card and preserves all edits
        composeTestRule.onNodeWithTag("midi_collapse_piano_roll_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("midi_expand_piano_roll_button").assertIsDisplayed()
        assertEquals(3, latestLayer.notes.size)
    }
}
