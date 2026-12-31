package com.dylnezx.matcha.animator.ui.editor.audio

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.engine.audio.MidiPianoRollOps
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private val PIANO_BLACK_KEYS = setOf(1, 3, 6, 8, 10)
private val PIANO_NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

private fun formatMidiPitchLabel(midiNote: Int): String {
    val n = midiNote.coerceIn(0, 127)
    val octave = (n / 12) - 1
    return "${PIANO_NOTE_NAMES[n % 12]}$octave"
}

@Composable
fun MidiPianoRollCard(
    layer: MidiNoteLayer,
    projectBpm: Float,
    baseOctave: Int,
    onBaseOctaveChange: (Int) -> Unit,
    noteDurationBeats: Float,
    onNoteDurationBeatsChange: (Float) -> Unit,
    onImportMidiClick: () -> Unit,
    onLayerUpdated: (MidiNoteLayer) -> Unit,
    marqueeHoldTimeoutMs: Long = 2000L,
    isPreviewPlaying: Boolean = false,
    onTogglePreviewPlay: (() -> Unit)? = null
) {
    var isExpanded by remember(layer.id) { mutableStateOf(false) }
    var selectedNoteIds by remember(layer.id) { mutableStateOf<Set<String>>(emptySet()) }
    var copiedNotesClipboard by remember { mutableStateOf<List<MidiNoteEvent>>(emptyList()) }

    // Keep selectedNoteIds pruned if notes were deleted externally
    LaunchedEffect(layer.notes) {
        val validIds = layer.notes.map { it.id }.toSet()
        val pruned = selectedNoteIds.intersect(validIds)
        if (pruned != selectedNoteIds) {
            selectedNoteIds = pruned
        }
    }

    if (isExpanded) {
        Dialog(
            onDismissRequest = { isExpanded = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .testTag("midi_expanded_piano_roll_dialog"),
                color = MaterialTheme.colorScheme.surface
            ) {
                MidiPianoRollContent(
                    layer = layer,
                    projectBpm = projectBpm,
                    baseOctave = baseOctave,
                    onBaseOctaveChange = onBaseOctaveChange,
                    noteDurationBeats = noteDurationBeats,
                    onNoteDurationBeatsChange = onNoteDurationBeatsChange,
                    onImportMidiClick = onImportMidiClick,
                    onLayerUpdated = onLayerUpdated,
                    marqueeHoldTimeoutMs = marqueeHoldTimeoutMs,
                    isExpanded = true,
                    onToggleExpand = { isExpanded = false },
                    isPreviewPlaying = isPreviewPlaying,
                    onTogglePreviewPlay = onTogglePreviewPlay,
                    selectedNoteIds = selectedNoteIds,
                    onSelectedNoteIdsChange = { selectedNoteIds = it },
                    copiedNotesClipboard = copiedNotesClipboard,
                    onCopiedNotesClipboardChange = { copiedNotesClipboard = it }
                )
            }
        }
    } else {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            MidiPianoRollContent(
                layer = layer,
                projectBpm = projectBpm,
                baseOctave = baseOctave,
                onBaseOctaveChange = onBaseOctaveChange,
                noteDurationBeats = noteDurationBeats,
                onNoteDurationBeatsChange = onNoteDurationBeatsChange,
                onImportMidiClick = onImportMidiClick,
                onLayerUpdated = onLayerUpdated,
                marqueeHoldTimeoutMs = marqueeHoldTimeoutMs,
                isExpanded = false,
                onToggleExpand = { isExpanded = true },
                isPreviewPlaying = isPreviewPlaying,
                onTogglePreviewPlay = onTogglePreviewPlay,
                selectedNoteIds = selectedNoteIds,
                onSelectedNoteIdsChange = { selectedNoteIds = it },
                copiedNotesClipboard = copiedNotesClipboard,
                onCopiedNotesClipboardChange = { copiedNotesClipboard = it }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MidiPianoRollContent(
    layer: MidiNoteLayer,
    projectBpm: Float,
    baseOctave: Int,
    onBaseOctaveChange: (Int) -> Unit,
    noteDurationBeats: Float,
    onNoteDurationBeatsChange: (Float) -> Unit,
    onImportMidiClick: () -> Unit,
    onLayerUpdated: (MidiNoteLayer) -> Unit,
    marqueeHoldTimeoutMs: Long,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    isPreviewPlaying: Boolean,
    onTogglePreviewPlay: (() -> Unit)?,
    selectedNoteIds: Set<String>,
    onSelectedNoteIdsChange: (Set<String>) -> Unit,
    copiedNotesClipboard: List<MidiNoteEvent>,
    onCopiedNotesClipboardChange: (List<MidiNoteEvent>) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var liveStretchHudText by remember { mutableStateOf<String?>(null) }

    // Marquee state (2-second hold on blank grid cell -> drag spread half-transparent square)
    var marqueeOrigin by remember { mutableStateOf<Offset?>(null) }
    var marqueeCurrent by remember { mutableStateOf<Offset?>(null) }
    var marqueeHoldProgress by remember { mutableFloatStateOf(0f) }
    var marqueeHoldPos by remember { mutableStateOf<Offset?>(null) }

    val latestLayer by rememberUpdatedState(layer)
    val latestSelectedIds by rememberUpdatedState(selectedNoteIds)
    val latestProjectBpm by rememberUpdatedState(projectBpm)

    val octaveLow = if (isExpanded) (baseOctave - 1).coerceIn(1, 5) else baseOctave.coerceIn(1, 6)
    val octaveHigh = if (isExpanded) (octaveLow + 2).coerceAtMost(7) else octaveLow
    val totalRows = (octaveHigh - octaveLow + 1) * 12
    val octaveMinMidi = ((octaveLow + 1) * 12).coerceIn(0, 127)
    val octaveMaxMidi = (octaveMinMidi + totalRows - 1).coerceIn(0, 127)

    val stepBeats = 0.5f
    val stepWidthDp = if (isExpanded) 42.dp else 36.dp
    val rowHeightDp = 34.dp
    val pianoKeyWidthDp = 44.dp
    val stepWidthPx = with(density) { stepWidthDp.toPx() }
    val rowHeightPx = with(density) { rowHeightDp.toPx() }

    val effectiveLoopBeats = layer.effectiveLoopBeats()
    val maxNoteBeat = maxOf(
        layer.notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 8f,
        effectiveLoopBeats
    )
    val displayBeats = maxOf(8f, ceil(maxNoteBeat / 4f) * 4f).coerceAtMost(128f)
    val stepCount = (displayBeats / stepBeats).toInt().coerceAtLeast(16)
    val totalGridWidthDp = stepWidthDp * stepCount
    val totalGridHeightDp = rowHeightDp * totalRows

    fun commitNotes(nextNotes: List<MidiNoteEvent>) {
        val maxEnd = nextNotes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f
        val nextLoopBeats = if (latestLayer.loopLengthBeats > 0.01f && maxEnd > latestLayer.loopLengthBeats + 0.01f) {
            com.dylnezx.matcha.animator.engine.audio.MidiFileParser.computeLoopLengthBeats(
                lastNoteEndBeat = maxEnd,
                eotBeat = maxEnd,
                beatsPerBar = latestLayer.beatsPerBar
            )
        } else {
            latestLayer.loopLengthBeats
        }
        onLayerUpdated(
            latestLayer.copy(
                notes = nextNotes,
                loopLengthBeats = nextLoopBeats,
                durationMs = MidiPianoRollOps.ensureDurationMs(latestLayer.durationMs, nextNotes, latestProjectBpm)
            )
        )
    }

    Column(
        modifier = if (isExpanded) {
            Modifier.fillMaxSize().padding(14.dp)
        } else {
            Modifier.fillMaxWidth().padding(14.dp)
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Top Title + Import / Chord / Clear + Play (Expanded) + Expand/Collapse Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Piano,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isExpanded) "Piano Roll • ${layer.name}" else "Piano Roll (Beat Grid)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onImportMidiClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .height(34.dp)
                        .testTag("midi_import_file_button")
                ) {
                    Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Import .mid", fontSize = 11.sp)
                }
                TextButton(
                    onClick = {
                        val root = (baseOctave + 1) * 12
                        val nextBeat = (layer.notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f)
                            .let { if (it >= 7.5f) 0f else it }
                        val chord = listOf(0, 4, 7).mapIndexed { i, semi ->
                            MidiNoteEvent(
                                id = "n_${System.currentTimeMillis()}_$i",
                                midiNote = (root + semi).coerceIn(0, 127),
                                startBeat = nextBeat,
                                durationBeats = noteDurationBeats,
                                velocity = 0.85f
                            )
                        }
                        commitNotes(layer.notes + chord)
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("midi_add_chord_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text("Chord", fontSize = 11.sp)
                }
                TextButton(
                    onClick = {
                        onSelectedNoteIdsChange(emptySet())
                        onLayerUpdated(layer.copy(notes = emptyList()))
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("midi_clear_notes_button")
                ) {
                    Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text("Clear", fontSize = 11.sp)
                }
            }
            if (isExpanded && onTogglePreviewPlay != null) {
                IconButton(
                    onClick = onTogglePreviewPlay,
                    modifier = Modifier.testTag("midi_expanded_play_button")
                ) {
                    Icon(
                        imageVector = if (isPreviewPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPreviewPlaying) "Pause MIDI preview" else "Play MIDI preview",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            IconButton(
                onClick = onToggleExpand,
                modifier = Modifier.testTag(
                    if (isExpanded) "midi_collapse_piano_roll_button" else "midi_expand_piano_roll_button"
                )
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                    contentDescription = if (isExpanded) "Collapse Piano Roll" else "Expand Piano Roll",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

            // Editing Toolbar: Legato, Copy, Paste, + Selection Controls
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        val updated = MidiPianoRollOps.applyLegato(layer.notes, selectedNoteIds)
                        commitNotes(updated)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    enabled = layer.notes.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("midi_legato_button")
                ) {
                    Icon(Icons.Filled.LinearScale, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Legato", fontSize = 11.sp, maxLines = 1)
                }

                FilledTonalButton(
                    onClick = {
                        val copied = MidiPianoRollOps.copyNotes(layer.notes, selectedNoteIds)
                        if (copied.isNotEmpty()) {
                            onCopiedNotesClipboardChange(copied)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            Toast.makeText(context, "Copied ${copied.size} note(s)", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = layer.notes.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("midi_copy_button")
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy", fontSize = 11.sp, maxLines = 1)
                }

                FilledTonalButton(
                    onClick = {
                        if (copiedNotesClipboard.isNotEmpty()) {
                            val (nextNotes, newIds) = MidiPianoRollOps.pasteNotes(layer.notes, copiedNotesClipboard)
                            onSelectedNoteIdsChange(newIds)
                            commitNotes(nextNotes)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    enabled = copiedNotesClipboard.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("midi_paste_button")
                ) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (copiedNotesClipboard.isNotEmpty()) "Paste (${copiedNotesClipboard.size})" else "Paste",
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }

                if (selectedNoteIds.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            val remaining = layer.notes.filterNot { it.id in selectedNoteIds }
                            onSelectedNoteIdsChange(emptySet())
                            commitNotes(remaining)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("midi_delete_selected_button")
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Del (${selectedNoteIds.size})", fontSize = 11.sp, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = { onSelectedNoteIdsChange(emptySet()) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("midi_clear_selection_button")
                    ) {
                        Text("Deselect", fontSize = 11.sp, maxLines = 1)
                    }
                }
            }

            // Octave & Step Length Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { onBaseOctaveChange((baseOctave - 1).coerceIn(1, 6)) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .height(36.dp)
                ) { Text("Oct -", fontSize = 11.sp) }
                Text("C$octaveLow–B$octaveHigh", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                OutlinedButton(
                    onClick = { onBaseOctaveChange((baseOctave + 1).coerceIn(1, 6)) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .height(36.dp)
                ) { Text("Oct +", fontSize = 11.sp) }

                Spacer(modifier = Modifier.width(8.dp))
                listOf(0.25f, 0.5f, 1f, 2f).forEach { dur ->
                    FilterChip(
                        selected = abs(noteDurationBeats - dur) < 0.01f,
                        onClick = { onNoteDurationBeatsChange(dur) },
                        label = { Text("${dur}b", fontSize = 10.sp) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                }
            }

            // Status / Help Hint Row
            val rangeInfo = if (layer.notes.isNotEmpty()) {
                val minPitch = layer.notes.minOf { it.midiNote }
                val maxPitch = layer.notes.maxOf { it.midiNote }
                val totalNoteBeats = layer.notes.maxOf { it.startBeat + it.durationBeats }
                val rest = layer.trailingRestBeats()
                val restSuffix = if (rest > 0.05f) " • Loop ${String.format("%.1f", effectiveLoopBeats)}b (${String.format("%.1f", rest)}b rest)" else ""
                "${formatMidiPitchLabel(minPitch)}–${formatMidiPitchLabel(maxPitch)} • ${String.format("%.1f", totalNoteBeats)}b$restSuffix"
            } else {
                "Tap grid to add notes"
            }
            Text(
                text = liveStretchHudText ?: "$rangeInfo • Hold blank 2s: Select box • Right-mid: Length • Right-down: Speed",
                style = MaterialTheme.typography.labelSmall,
                color = if (liveStretchHudText != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("midi_piano_roll_status")
            )

            // Scrollable Piano Roll Grid + Proportional Note Bars + Marquee Overlay + Phrase Speed Bar
            val horizontalScrollState = rememberScrollState()
            val verticalScrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isExpanded) Modifier.weight(1f) else Modifier)
                    .horizontalScroll(horizontalScrollState)
            ) {
                // Beat Header
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.width(pianoKeyWidthDp))
                    for (step in 0 until stepCount) {
                        val beatNum = step * stepBeats
                        val isDownBeat = step % 2 == 0
                        Box(
                            modifier = Modifier
                                .width(stepWidthDp)
                                .padding(horizontal = 1.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isDownBeat) "${(beatNum.toInt() + 1)}" else "·",
                                fontSize = 10.sp,
                                fontWeight = if (isDownBeat) FontWeight.Bold else FontWeight.Normal,
                                color = if (isDownBeat) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Keyboard Labels + Interactive Grid Canvas Container
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = if (isExpanded) {
                        Modifier.weight(1f).verticalScroll(verticalScrollState)
                    } else {
                        Modifier
                    }
                ) {
                    // Left Piano Key Column
                    Column(modifier = Modifier.width(pianoKeyWidthDp)) {
                        for (rowIdx in 0 until totalRows) {
                            val midiNote = (octaveMaxMidi - rowIdx).coerceIn(0, 127)
                            val semi = midiNote % 12
                            val isBlack = semi in PIANO_BLACK_KEYS
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(rowHeightDp)
                                    .padding(vertical = 1.dp, horizontal = 2.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (isBlack) Color(0xFF2B2B33) else Color(0xFFE6E6EC)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = formatMidiPitchLabel(midiNote),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isBlack) Color.White else Color.Black
                                )
                            }
                        }
                    }

                    // Right Grid + Notes + 2s Blank Hold Marquee Overlay
                    val primaryColor = MaterialTheme.colorScheme.primary
                    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
                    val tertiaryColor = MaterialTheme.colorScheme.tertiary
                    val selectionHighlight = MaterialTheme.colorScheme.inversePrimary

                    Box(
                        modifier = Modifier
                            .width(totalGridWidthDp)
                            .height(totalGridHeightDp)
                            .testTag("midi_piano_roll_grid")
                            .pointerInput(octaveMinMidi, octaveMaxMidi, totalRows, stepWidthPx, marqueeHoldTimeoutMs) {
                                val minNoteVisualPx = with(density) { 24.dp.toPx() }
                                coroutineScope {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(
                                            requireUnconsumed = false,
                                            pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial
                                        )
                                        val startPos = down.position
                                        val startBeatAtTouch = (startPos.x / stepWidthPx) * stepBeats
                                        val rowFromTop = floor(startPos.y / rowHeightPx).toInt().coerceIn(0, totalRows - 1)
                                        val midiAtTouch = (octaveMaxMidi - rowFromTop).coerceIn(0, 127)
                                        val minVisualBeats = (minNoteVisualPx / stepWidthPx) * stepBeats

                                        // Check if touch landed on blank area (not on an existing note bar)
                                        val touchedNote = latestLayer.notes.any { n ->
                                            val visualDur = maxOf(n.durationBeats, minVisualBeats)
                                            n.midiNote == midiAtTouch &&
                                                startBeatAtTouch >= n.startBeat - 0.05f &&
                                                startBeatAtTouch <= n.startBeat + visualDur + 0.05f
                                        }
                                        if (touchedNote) {
                                            return@awaitEachGesture
                                        }

                                        var marqueeActivated = false
                                        var canceledByMove = false
                                        val holdJob = launch {
                                            val steps = 20
                                            val slice = (marqueeHoldTimeoutMs / steps).coerceAtLeast(10L)
                                            for (s in 1..steps) {
                                                delay(slice)
                                                if (canceledByMove) return@launch
                                                val progress = s.toFloat() / steps.toFloat()
                                                if (progress >= 0.15f) {
                                                    marqueeHoldPos = startPos
                                                    marqueeHoldProgress = progress
                                                }
                                            }
                                            if (!canceledByMove) {
                                                marqueeActivated = true
                                                marqueeHoldProgress = 0f
                                                marqueeHoldPos = null
                                                marqueeOrigin = startPos
                                                marqueeCurrent = startPos
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        }

                                        val touchSlopPx = viewConfiguration.touchSlop
                                        while (true) {
                                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                                            if (change == null || !change.pressed) {
                                                holdJob.cancel()
                                                marqueeHoldProgress = 0f
                                                marqueeHoldPos = null
                                                if (marqueeActivated) {
                                                    change?.consume()
                                                }
                                                marqueeOrigin = null
                                                marqueeCurrent = null
                                                break
                                            }

                                            val dist = (change.position - startPos).getDistance()
                                            if (!marqueeActivated) {
                                                if (dist > touchSlopPx) {
                                                    canceledByMove = true
                                                    holdJob.cancel()
                                                    marqueeHoldProgress = 0f
                                                    marqueeHoldPos = null
                                                    break
                                                }
                                            } else {
                                                change.consume()
                                                val clampedX = change.position.x.coerceIn(0f, stepCount * stepWidthPx)
                                                val clampedY = change.position.y.coerceIn(0f, totalRows * rowHeightPx)
                                                val curPos = Offset(clampedX, clampedY)
                                                marqueeCurrent = curPos

                                                val rectMinX = minOf(startPos.x, curPos.x)
                                                val rectMaxX = maxOf(startPos.x, curPos.x)
                                                val rectMinY = minOf(startPos.y, curPos.y)
                                                val rectMaxY = maxOf(startPos.y, curPos.y)

                                                val minBeat = (rectMinX / stepWidthPx) * stepBeats
                                                val maxBeat = (rectMaxX / stepWidthPx) * stepBeats
                                                val topRow = floor(rectMinY / rowHeightPx).toInt().coerceIn(0, totalRows - 1)
                                                val botRow = floor(rectMaxY / rowHeightPx).toInt().coerceIn(0, totalRows - 1)
                                                val highMidi = (octaveMaxMidi - topRow).coerceIn(0, 127)
                                                val lowMidi = (octaveMaxMidi - botRow).coerceIn(0, 127)

                                                onSelectedNoteIdsChange(
                                                    MidiPianoRollOps.selectNotesInRect(
                                                        notes = latestLayer.notes,
                                                        minBeat = minBeat,
                                                        maxBeat = maxBeat,
                                                        minMidi = lowMidi,
                                                        maxMidi = highMidi
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                    ) {
                        // Layer 1: Blank Cell Grid
                        Column(modifier = Modifier.fillMaxSize()) {
                            for (rowIdx in 0 until totalRows) {
                                val midiNote = (octaveMaxMidi - rowIdx).coerceIn(0, 127)
                                val semi = midiNote % 12
                                val isBlack = semi in PIANO_BLACK_KEYS
                                Row(modifier = Modifier.height(rowHeightDp)) {
                                    for (step in 0 until stepCount) {
                                        val stepStartBeat = step * stepBeats
                                        val isBarDivider = step % 8 == 0
                                        Box(
                                            modifier = Modifier
                                                .width(stepWidthDp)
                                                .fillMaxHeight()
                                                .padding(1.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(
                                                    if (isBlack) MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
                                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
                                                )
                                                .border(
                                                    width = if (isBarDivider) 1.dp else 0.5.dp,
                                                    color = if (isBarDivider) primaryColor.copy(alpha = 0.45f)
                                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                                    shape = RoundedCornerShape(4.dp)
                                                )
                                                .clickable {
                                                    val existingAtCell = layer.notes.firstOrNull {
                                                        it.midiNote == midiNote &&
                                                            it.startBeat >= stepStartBeat - 0.01f &&
                                                            it.startBeat < stepStartBeat + stepBeats - 0.01f
                                                    }
                                                    val updatedNotes = if (existingAtCell != null) {
                                                        onSelectedNoteIdsChange(selectedNoteIds - existingAtCell.id)
                                                        layer.notes.filterNot { it.id == existingAtCell.id }
                                                    } else {
                                                        onSelectedNoteIdsChange(emptySet())
                                                        layer.notes + MidiNoteEvent(
                                                            id = "note_${System.currentTimeMillis()}_${midiNote}_$step",
                                                            midiNote = midiNote,
                                                            startBeat = stepStartBeat,
                                                            durationBeats = noteDurationBeats,
                                                            velocity = 0.85f
                                                        )
                                                    }
                                                    commitNotes(updatedNotes)
                                                }
                                                .testTag("midi_cell_${midiNote}_$step")
                                        )
                                    }
                                }
                            }
                        }

                        // Loop end marker line (shows where each loop cycle repeats, including trailing rest)
                        if (layer.loopEnabled && effectiveLoopBeats in 0.25f..displayBeats) {
                            val loopLineX = stepWidthDp * (effectiveLoopBeats / stepBeats)
                            Box(
                                modifier = Modifier
                                    .offset(x = loopLineX - 1.dp, y = 0.dp)
                                    .width(2.dp)
                                    .height(totalGridHeightDp)
                                    .zIndex(1.5f)
                                    .background(tertiaryColor.copy(alpha = 0.85f))
                                    .testTag("midi_loop_end_marker")
                            )
                        }

                        // Layer 2: Proportional Note Bars with Right-Mid (Length) & Right-Down (Speed) Stretch Handles
                        val visibleNotes = layer.notes.filter { it.midiNote in octaveMinMidi..octaveMaxMidi }

                        visibleNotes.forEach { note ->
                            val rowFromTop = (octaveMaxMidi - note.midiNote).coerceIn(0, totalRows - 1)
                            val xOffsetDp = stepWidthDp * (note.startBeat / stepBeats)
                            val yOffsetDp = rowHeightDp * rowFromTop + 1.dp
                            val noteWidthDp = (stepWidthDp * (note.durationBeats / stepBeats) - 2.dp).coerceAtLeast(24.dp)
                            val noteHeightDp = rowHeightDp - 2.dp
                            val isSelected = note.id in selectedNoteIds

                            // State snapshots for drag gestures
                            var dragStartDurations by remember(note.id) { mutableStateOf<Map<String, Float>>(emptyMap()) }
                            var dragAccumPx by remember(note.id) { mutableFloatStateOf(0f) }

                            var speedSnapshotNotes by remember(note.id) { mutableStateOf<List<MidiNoteEvent>>(emptyList()) }
                            var speedTargetIds by remember(note.id) { mutableStateOf<Set<String>>(emptySet()) }
                            var speedAnchorBeat by remember(note.id) { mutableFloatStateOf(0f) }
                            var speedOrigSpan by remember(note.id) { mutableFloatStateOf(1f) }
                            var speedAccumPx by remember(note.id) { mutableFloatStateOf(0f) }

                            Box(
                                modifier = Modifier
                                    .offset(x = xOffsetDp + 1.dp, y = yOffsetDp)
                                    .width(noteWidthDp)
                                    .height(noteHeightDp)
                                    .zIndex(if (isSelected) 3f else 2f)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isSelected) tertiaryColor else primaryColor)
                                    .border(
                                        width = if (isSelected) 2.dp else 1.dp,
                                        color = if (isSelected) selectionHighlight else onPrimaryColor.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(5.dp)
                                    )
                                    .clickable {
                                        if (selectedNoteIds.isNotEmpty()) {
                                            onSelectedNoteIdsChange(
                                                if (isSelected) {
                                                    selectedNoteIds - note.id
                                                } else {
                                                    selectedNoteIds + note.id
                                                }
                                            )
                                        } else {
                                            commitNotes(layer.notes.filterNot { it.id == note.id })
                                        }
                                    }
                                    .testTag("midi_note_bar_${note.id}")
                            ) {
                                // Note Label / Icon (left-center)
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.CenterStart)
                                        .padding(start = 4.dp, end = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.MusicNote,
                                        contentDescription = formatMidiPitchLabel(note.midiNote),
                                        tint = if (isSelected) MaterialTheme.colorScheme.onTertiary else onPrimaryColor,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    if (noteWidthDp >= 44.dp) {
                                        Text(
                                            text = formatMidiPitchLabel(note.midiNote),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) MaterialTheme.colorScheme.onTertiary else onPrimaryColor,
                                            maxLines = 1
                                        )
                                    }
                                }

                                // RIGHT-MID SHORT BAR: Stretch Note Length
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 2.dp, bottom = 6.dp)
                                        .width(14.dp)
                                        .height(16.dp)
                                        .pointerInput(note.id) {
                                            detectHorizontalDragGestures(
                                                onDragStart = {
                                                    val targets = if (note.id in latestSelectedIds && latestSelectedIds.isNotEmpty()) {
                                                        latestSelectedIds
                                                    } else {
                                                        setOf(note.id)
                                                    }
                                                    dragStartDurations = latestLayer.notes
                                                        .filter { it.id in targets }
                                                        .associate { it.id to it.durationBeats }
                                                    dragAccumPx = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                },
                                                onHorizontalDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragAccumPx += dragAmount
                                                    val deltaBeats = (dragAccumPx / stepWidthPx) * stepBeats
                                                    val targets = dragStartDurations.keys
                                                    val stretched = MidiPianoRollOps.stretchNoteLength(
                                                        notes = latestLayer.notes,
                                                        targetIds = targets,
                                                        origDurations = dragStartDurations,
                                                        deltaBeats = deltaBeats,
                                                        quantum = 0.25f
                                                    )
                                                    val primaryDur = stretched.firstOrNull { it.id == note.id }?.durationBeats ?: note.durationBeats
                                                    liveStretchHudText = "Length Stretch: ${String.format("%.2f", primaryDur)} beats"
                                                    commitNotes(stretched)
                                                },
                                                onDragEnd = { liveStretchHudText = null },
                                                onDragCancel = { liveStretchHudText = null }
                                            )
                                        }
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = "Drag right-mid bar to stretch note length"
                                        }
                                        .testTag("midi_note_length_handle_${note.id}"),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    // Visible short vertical bar at right-mid
                                    Box(
                                        modifier = Modifier
                                            .width(4.dp)
                                            .height(12.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(onPrimaryColor.copy(alpha = 0.92f))
                                    )
                                }

                                // RIGHT-DOWN LONG BAR: Stretch Note Speed
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .width((noteWidthDp * 0.65f).coerceIn(14.dp, 28.dp))
                                        .height(10.dp)
                                        .pointerInput(note.id) {
                                            detectHorizontalDragGestures(
                                                onDragStart = {
                                                    val snap = latestLayer.notes
                                                    val targets = if (latestSelectedIds.isNotEmpty()) {
                                                        latestSelectedIds
                                                    } else if (snap.size > 1) {
                                                        snap.map { it.id }.toSet()
                                                    } else {
                                                        setOf(note.id)
                                                    }
                                                    val targetNotes = snap.filter { it.id in targets }
                                                    val minStart = targetNotes.minOfOrNull { it.startBeat } ?: note.startBeat
                                                    val maxEnd = targetNotes.maxOfOrNull { it.startBeat + it.durationBeats }
                                                        ?: (note.startBeat + note.durationBeats)
                                                    speedSnapshotNotes = snap
                                                    speedTargetIds = targets
                                                    speedAnchorBeat = minStart
                                                    speedOrigSpan = (maxEnd - minStart).coerceAtLeast(0.25f)
                                                    speedAccumPx = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                },
                                                onHorizontalDrag = { change, dragAmount ->
                                                    change.consume()
                                                    speedAccumPx += dragAmount
                                                    val deltaBeats = (speedAccumPx / stepWidthPx) * stepBeats
                                                    val (rescaled, speedMult) = MidiPianoRollOps.stretchNoteSpeed(
                                                        origNotesSnapshot = speedSnapshotNotes,
                                                        targetIds = speedTargetIds,
                                                        anchorBeat = speedAnchorBeat,
                                                        origSpanBeats = speedOrigSpan,
                                                        deltaBeats = deltaBeats
                                                    )
                                                    liveStretchHudText = "Speed Stretch: ${String.format("%.2fx", speedMult)}"
                                                    commitNotes(rescaled)
                                                },
                                                onDragEnd = { liveStretchHudText = null },
                                                onDragCancel = { liveStretchHudText = null }
                                            )
                                        }
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = "Drag right-down bar to stretch note speed"
                                        }
                                        .testTag("midi_note_speed_handle_${note.id}"),
                                    contentAlignment = Alignment.BottomEnd
                                ) {
                                    // Visible long horizontal bar along bottom-right
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(selectionHighlight.copy(alpha = 0.95f))
                                    )
                                }
                            }
                        }

                        // Layer 3: Half-Transparent Marquee Selection Square + 2s Hold Progress Ring
                        val mOrigin = marqueeOrigin
                        val mCurr = marqueeCurrent
                        val holdPos = marqueeHoldPos
                        if ((mOrigin != null && mCurr != null) || (holdPos != null && marqueeHoldProgress > 0f)) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(5f)
                                    .testTag("midi_selection_marquee")
                            ) {
                                if (mOrigin != null && mCurr != null) {
                                    val left = minOf(mOrigin.x, mCurr.x)
                                    val top = minOf(mOrigin.y, mCurr.y)
                                    val width = (maxOf(mOrigin.x, mCurr.x) - left).coerceAtLeast(8f)
                                    val height = (maxOf(mOrigin.y, mCurr.y) - top).coerceAtLeast(8f)
                                    drawRect(
                                        color = primaryColor.copy(alpha = 0.28f),
                                        topLeft = Offset(left, top),
                                        size = Size(width, height)
                                    )
                                    drawRect(
                                        color = primaryColor.copy(alpha = 0.92f),
                                        topLeft = Offset(left, top),
                                        size = Size(width, height),
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                } else if (holdPos != null && marqueeHoldProgress > 0f) {
                                    val radius = 16.dp.toPx()
                                    drawCircle(
                                        color = primaryColor.copy(alpha = 0.18f),
                                        radius = radius,
                                        center = holdPos
                                    )
                                    drawArc(
                                        color = primaryColor,
                                        startAngle = -90f,
                                        sweepAngle = 360f * marqueeHoldProgress,
                                        useCenter = false,
                                        topLeft = Offset(holdPos.x - radius, holdPos.y - radius),
                                        size = Size(radius * 2f, radius * 2f),
                                        style = Stroke(width = 3.dp.toPx())
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom-Right Long Bar: Dedicated Right-Down Speed Stretch Bar for Target Phrase / Selection
                if (layer.notes.isNotEmpty()) {
                    var barSnapshotNotes by remember { mutableStateOf<List<MidiNoteEvent>>(emptyList()) }
                    var barTargetIds by remember { mutableStateOf<Set<String>>(emptySet()) }
                    var barAnchorBeat by remember { mutableFloatStateOf(0f) }
                    var barOrigSpan by remember { mutableFloatStateOf(1f) }
                    var barAccumPx by remember { mutableFloatStateOf(0f) }

                    val activeTargets = if (selectedNoteIds.isNotEmpty()) {
                        layer.notes.filter { it.id in selectedNoteIds }
                    } else {
                        layer.notes
                    }
                    val startB = activeTargets.minOfOrNull { it.startBeat } ?: 0f
                    val endB = activeTargets.maxOfOrNull { it.startBeat + it.durationBeats } ?: 4f
                    val barStartDp = pianoKeyWidthDp + stepWidthDp * (startB / stepBeats)
                    val barWidthDp = (stepWidthDp * ((endB - startB) / stepBeats)).coerceAtLeast(112.dp)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .padding(start = barStartDp)
                                .width(barWidthDp)
                                .height(36.dp)
                                .pointerInput(layer.id) {
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            val snap = latestLayer.notes
                                            val targets = if (latestSelectedIds.isNotEmpty()) {
                                                latestSelectedIds
                                            } else {
                                                snap.map { it.id }.toSet()
                                            }
                                            val tNotes = snap.filter { it.id in targets }
                                            val aBeat = tNotes.minOfOrNull { it.startBeat } ?: 0f
                                            val eBeat = tNotes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 4f
                                            barSnapshotNotes = snap
                                            barTargetIds = targets
                                            barAnchorBeat = aBeat
                                            barOrigSpan = (eBeat - aBeat).coerceAtLeast(0.25f)
                                            barAccumPx = 0f
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            barAccumPx += dragAmount
                                            val deltaBeats = (barAccumPx / stepWidthPx) * stepBeats
                                            val (rescaled, speedMult) = MidiPianoRollOps.stretchNoteSpeed(
                                                origNotesSnapshot = barSnapshotNotes,
                                                targetIds = barTargetIds,
                                                anchorBeat = barAnchorBeat,
                                                origSpanBeats = barOrigSpan,
                                                deltaBeats = deltaBeats
                                            )
                                            liveStretchHudText = "Speed Stretch: ${String.format("%.2fx", speedMult)}"
                                            commitNotes(rescaled)
                                        },
                                        onDragEnd = { liveStretchHudText = null },
                                        onDragCancel = { liveStretchHudText = null }
                                    )
                                }
                                .testTag("midi_phrase_speed_handle")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (selectedNoteIds.isNotEmpty()) "Speed (${selectedNoteIds.size} sel)" else "Speed Stretch",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                    contentDescription = "Drag to stretch note speed",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
