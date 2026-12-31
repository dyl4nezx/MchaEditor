package com.dylnezx.matcha.animator.ui.editor.audio

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.renameLayer
import com.dylnezx.matcha.animator.engine.audio.AcidWavParser
import com.dylnezx.matcha.animator.engine.audio.AudioDspPlayer
import com.dylnezx.matcha.animator.engine.audio.CarrierSourceRef
import com.dylnezx.matcha.animator.engine.audio.MidiFileParser
import com.dylnezx.matcha.animator.engine.audio.MidiPianoRollOps
import com.dylnezx.matcha.animator.engine.audio.ParsedMidiFile
import com.dylnezx.matcha.animator.engine.audio.ParsedMidiTrack
import com.dylnezx.matcha.animator.engine.audio.SoundFontBank
import com.dylnezx.matcha.animator.engine.audio.SoundFontParser
import com.dylnezx.matcha.animator.ui.editor.common.RenameLayerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CHROMATIC_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val OSC_WAVE_NAMES = listOf("Saw", "Sq", "Tri", "Sine", "Noise")

private fun midiNoteLabel(midiNote: Int): String {
    val safe = midiNote.coerceIn(0, 127)
    val octave = (safe / 12) - 1
    val name = CHROMATIC_NAMES[safe % 12]
    return "$name$octave"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MidiNoteEditorPanel(
    layer: MidiNoteLayer,
    projectBpm: Float,
    beatsEnabled: Boolean,
    availableLayers: List<Layer> = emptyList(),
    onEnableBeats: () -> Unit,
    onLayerUpdated: (MidiNoteLayer) -> Unit,
    onImportedMidiWithBpm: ((MidiNoteLayer, Float) -> Unit)? = null,
    onDeleteLayer: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var isPreviewPlaying by remember { mutableStateOf(false) }
    var baseOctave by remember { mutableIntStateOf(4) } // C4 = 60
    var noteDurationBeats by remember { mutableFloatStateOf(0.5f) }
    var loadedBank by remember(layer.soundFontUri) { mutableStateOf<SoundFontBank?>(null) }
    var showSf2PresetBrowser by remember { mutableStateOf(false) }
    var pendingImportedMidi by remember { mutableStateOf<ParsedMidiFile?>(null) }
    var showRenameDialog by remember(layer.id) { mutableStateOf(false) }

    if (showRenameDialog) {
        RenameLayerDialog(
            layer = layer,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                onLayerUpdated(layer.renameLayer(newName) as MidiNoteLayer)
                showRenameDialog = false
            }
        )
    }

    val dspPlayer = remember {
        AudioDspPlayer(context).apply {
            setListeners(
                onPlayState = { playing -> isPreviewPlaying = playing },
                onPosition = {}
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            dspPlayer.release()
        }
    }

    val carrierSources = remember(availableLayers) {
        availableLayers.mapNotNull { l ->
            when (l) {
                is com.dylnezx.matcha.animator.data.model.AudioLayer ->
                    if (l.uri.isNotBlank()) CarrierSourceRef(l.id, l.uri, l.startTimeMs, com.dylnezx.matcha.animator.data.model.effectiveVolume(l)) else null
                is com.dylnezx.matcha.animator.data.model.MediaLayer ->
                    if (l.uri.isNotBlank()) CarrierSourceRef(l.id, l.uri, l.startTimeMs, com.dylnezx.matcha.animator.data.model.effectiveVolume(l)) else null
                else -> null
            }
        }.associateBy { it.layerId }
    }

    LaunchedEffect(layer.soundFontUri) {
        loadedBank = withContext(Dispatchers.IO) {
            SoundFontParser.parseUri(context, layer.soundFontUri)
        }
    }

    LaunchedEffect(layer, projectBpm, beatsEnabled, carrierSources) {
        dspPlayer.updateMidi(layer, projectBpm, beatsEnabled, carrierSources)
    }

    fun resolveDisplayName(uri: Uri, fallback: String): String {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: fallback
        } catch (_: Exception) {
            fallback
        }
    }

    val samplePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            val displayName = resolveDisplayName(uri, "Sample")
            val acidInfo = AcidWavParser.inspectUri(context, uri)
            val updated = layer.copy(
                samplerMode = SamplerMode.AUDIO,
                sampleUri = uri.toString(),
                sampleName = displayName,
                sampleRootNote = acidInfo.rootNote,
                sampleIsAcidized = acidInfo.isAcidized,
                sampleAcidBpm = acidInfo.acidBpm,
                sampleAcidBeats = acidInfo.numBeats,
                sampleLoopStretch = true
            )
            onLayerUpdated(updated)
            if (acidInfo.isAcidized) {
                Toast.makeText(
                    context,
                    "Acidized WAV detected (${acidInfo.acidBpm.toInt()} BPM) — synced to ${projectBpm.toInt()} BPM",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val sf2PickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            val displayName = resolveDisplayName(uri, "SoundFont.sf2")
            val bank = SoundFontParser.parseUri(context, uri.toString())
            if (bank != null) {
                loadedBank = bank
                onLayerUpdated(
                    layer.copy(
                        samplerMode = SamplerMode.SOUNDFONT,
                        soundFontUri = uri.toString(),
                        soundFontName = bank.bankName.ifBlank { displayName },
                        soundFontPresetIndex = 0
                    )
                )
                Toast.makeText(context, "Loaded SoundFont: ${bank.bankName} (${bank.presets.size} presets)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Could not parse .sf2 SoundFont file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun applyImportedNotesToCurrentLayer(
        parsed: ParsedMidiFile,
        notes: List<MidiNoteEvent>,
        trackLabel: String,
        channel: Int,
        programNumber: Int?,
        loopLengthBeats: Float,
        beatsPerBar: Int
    ) {
        if (notes.isEmpty()) return
        val safeBar = beatsPerBar.coerceIn(1, 16)
        val lastEndBeat = notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: safeBar.toFloat()
        val resolvedLoopBeats = if (loopLengthBeats > 0.01f) {
            loopLengthBeats
        } else {
            MidiFileParser.computeLoopLengthBeats(
                lastNoteEndBeat = lastEndBeat,
                eotBeat = lastEndBeat,
                beatsPerBar = safeBar
            )
        }
        val targetBpm = parsed.detectedBpm.coerceIn(20f, 300f)
        val nextDurationMs = ((resolvedLoopBeats * 60000.0) / targetBpm).toLong().coerceAtLeast(1000L)

        val avgNote = notes.map { it.midiNote }.average().toInt()
        baseOctave = ((avgNote / 12) - 1).coerceIn(1, 6)

        val isBuiltInSf = SoundFontParser.isBuiltIn(layer.soundFontUri)
        val mapping = MidiFileParser.resolveInstrumentForTrack(
            channel = channel,
            programNumber = programNumber,
            trackName = trackLabel,
            sfBank = if (isBuiltInSf) loadedBank else null
        )
        val shouldApplyBuiltInInstrument = isBuiltInSf &&
            (layer.samplerMode == SamplerMode.SOUNDFONT ||
                layer.samplerMode == SamplerMode.DRUMPAD ||
                layer.samplerMode == SamplerMode.OSCILLATOR)
        val nextMode = when {
            mapping.isDrumChannel -> SamplerMode.DRUMPAD
            layer.samplerMode == SamplerMode.DRUMPAD -> SamplerMode.SOUNDFONT
            shouldApplyBuiltInInstrument -> SamplerMode.SOUNDFONT
            else -> layer.samplerMode
        }

        val updated = layer.copy(
            name = trackLabel.ifBlank { layer.name },
            notes = notes,
            durationMs = nextDurationMs,
            loopEnabled = true,
            loopLengthBeats = resolvedLoopBeats,
            beatsPerBar = safeBar,
            samplerMode = nextMode,
            midiChannel = mapping.channel,
            drumKit = if (mapping.isDrumChannel) mapping.drumKit.name else layer.drumKit,
            soundFontUri = if (shouldApplyBuiltInInstrument) mapping.soundFontUri else layer.soundFontUri,
            soundFontName = if (shouldApplyBuiltInInstrument) mapping.soundFontName else layer.soundFontName,
            soundFontPresetIndex = if (shouldApplyBuiltInInstrument) mapping.soundFontPresetIndex else layer.soundFontPresetIndex
        )
        if (onImportedMidiWithBpm != null) {
            onImportedMidiWithBpm(updated, targetBpm)
        } else {
            onLayerUpdated(updated)
        }
        Toast.makeText(
            context,
            "Imported ${notes.size} note(s) • ${mapping.displayLabel} • ${targetBpm.toInt()} BPM",
            Toast.LENGTH_SHORT
        ).show()
    }

    val midiPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val parsed = withContext(Dispatchers.IO) {
                    MidiFileParser.parseUri(context, uri)
                }
                if (parsed == null) {
                    Toast.makeText(context, "Could not parse MIDI file (.mid/.midi)", Toast.LENGTH_SHORT).show()
                } else if (parsed.tracks.size == 1) {
                    val onlyTrack = parsed.tracks.first()
                    val cleanFileName = parsed.fileName.substringBeforeLast(".")
                    applyImportedNotesToCurrentLayer(
                        parsed = parsed,
                        notes = onlyTrack.notes,
                        trackLabel = cleanFileName.ifBlank { onlyTrack.name },
                        channel = onlyTrack.channel,
                        programNumber = onlyTrack.programNumber,
                        loopLengthBeats = onlyTrack.totalBeats,
                        beatsPerBar = onlyTrack.beatsPerBar
                    )
                } else {
                    pendingImportedMidi = parsed
                }
            }
        }
    }

    val currentPendingMidi = pendingImportedMidi
    if (currentPendingMidi != null) {
        MidiImportTrackDialog(
            parsedMidi = currentPendingMidi,
            onSelectTrack = { track ->
                applyImportedNotesToCurrentLayer(
                    parsed = currentPendingMidi,
                    notes = track.notes,
                    trackLabel = track.name,
                    channel = track.channel,
                    programNumber = track.programNumber,
                    loopLengthBeats = track.totalBeats,
                    beatsPerBar = track.beatsPerBar
                )
                pendingImportedMidi = null
            },
            onMergeAll = {
                val cleanName = currentPendingMidi.fileName.substringBeforeLast(".")
                val allDrums = currentPendingMidi.tracks.all { it.channel == 9 }
                val primaryMelodic = currentPendingMidi.tracks.firstOrNull { it.channel != 9 }
                applyImportedNotesToCurrentLayer(
                    parsed = currentPendingMidi,
                    notes = currentPendingMidi.allMergedNotes,
                    trackLabel = cleanName.ifBlank { layer.name },
                    channel = if (allDrums) 9 else (primaryMelodic?.channel ?: 0),
                    programNumber = if (allDrums) null else primaryMelodic?.programNumber,
                    loopLengthBeats = currentPendingMidi.mergedLoopLengthBeats,
                    beatsPerBar = currentPendingMidi.beatsPerBar
                )
                pendingImportedMidi = null
            },
            onDismiss = { pendingImportedMidi = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!beatsEnabled) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("midi_locked_card"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "MIDI / Note Layer Locked",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    Text(
                        "MIDI/Note layers only operate when the Beats toggle is activated on the timeline.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Button(
                        onClick = onEnableBeats,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("midi_enable_beats_button")
                    ) {
                        Text("Enable Beats")
                    }
                }
            }
            return@Column
        }

        // Header + Preview + Volume
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showRenameDialog = true }
                                .padding(vertical = 2.dp)
                                .testTag("midi_rename_layer_button")
                        ) {
                            Text(
                                text = layer.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "Rename MIDI Layer",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        val modeDisplayName = when (layer.samplerMode) {
                            SamplerMode.MCHASDRAW -> "MchaSDraw"
                            SamplerMode.DRUMPAD -> "DrumPad"
                            SamplerMode.SOUNDFONT -> "SoundFont"
                            else -> layer.samplerMode.name.lowercase().replaceFirstChar { it.uppercase() }
                        }
                        Text(
                            "${layer.notes.size} note(s) • ${projectBpm.toInt()} BPM • Ch ${layer.midiChannel + 1} • $modeDisplayName",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = {
                            dspPlayer.togglePlayMidi(layer, projectBpm, beatsEnabled, carrierSources)
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("midi_preview_play_button"),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            imageVector = if (isPreviewPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPreviewPlaying) "Pause MIDI preview" else "Play MIDI preview",
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Volume", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    SnappingSlider(
                        value = layer.volume,
                        onValueChange = { onLayerUpdated(layer.copy(volume = it)) },
                        valueRange = 0f..2f,
                        paramName = "Volume",
                        modifier = Modifier.weight(1f)
                    )
                    TypeableValueChip(
                        value = layer.volume,
                        label = "Volume",
                        range = 0f..2f,
                        unit = "%",
                        displayMultiplier = 100f,
                        onValueCommitted = { onLayerUpdated(layer.copy(volume = it)) }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Loop cycle + Trailing rest + Trim leading silence controls
                val effectiveLoop = layer.effectiveLoopBeats()
                val restBeats = layer.trailingRestBeats()
                val loopLabel = buildString {
                    append(if (effectiveLoop % 1f < 0.05f) "${effectiveLoop.toInt()}b" else String.format("%.1fb", effectiveLoop))
                    if (restBeats > 0.05f) {
                        val restText = if (restBeats % 1f < 0.05f) "${restBeats.toInt()}b" else String.format("%.1fb", restBeats)
                        append(" ($restText rest)")
                    }
                }
                val hasLeadingSilence = (layer.notes.minOfOrNull { it.startBeat } ?: 0f) > 0.05f

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Repeat,
                            contentDescription = null,
                            tint = if (layer.loopEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Column {
                            Text(
                                text = "Loop",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = loopLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = layer.loopEnabled,
                            onCheckedChange = { onLayerUpdated(layer.copy(loopEnabled = it)) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("midi_loop_toggle_switch")
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        OutlinedIconButton(
                            onClick = {
                                val minNoteEnd = (layer.notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 1f).coerceAtLeast(1f)
                                val nextLoop = (effectiveLoop - 1f).coerceAtLeast(minNoteEnd)
                                onLayerUpdated(layer.copy(loopLengthBeats = nextLoop))
                            },
                            modifier = Modifier.testTag("midi_loop_minus_button")
                        ) {
                            Text("-", fontWeight = FontWeight.Bold)
                        }
                        OutlinedIconButton(
                            onClick = {
                                val nextLoop = (effectiveLoop + 1f).coerceAtMost(256f)
                                onLayerUpdated(layer.copy(loopLengthBeats = nextLoop))
                            },
                            modifier = Modifier.testTag("midi_loop_plus_button")
                        ) {
                            Text("+", fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                val (trimmedNotes, trimmedBeats) = MidiPianoRollOps.trimLeadingSilence(layer.notes)
                                val lastEnd = trimmedNotes.maxOfOrNull { it.startBeat + it.durationBeats } ?: layer.beatsPerBar.toFloat()
                                val snappedLoop = MidiFileParser.computeLoopLengthBeats(
                                    lastNoteEndBeat = lastEnd,
                                    eotBeat = lastEnd,
                                    beatsPerBar = layer.beatsPerBar
                                )
                                val safeBpm = projectBpm.coerceIn(20f, 350f)
                                val snappedDurMs = ((snappedLoop * 60000.0) / safeBpm).toLong().coerceAtLeast(1000L)
                                onLayerUpdated(
                                    layer.copy(
                                        notes = trimmedNotes,
                                        loopLengthBeats = snappedLoop,
                                        loopOffsetBeats = 0f,
                                        durationMs = snappedDurMs
                                    )
                                )
                                val msg = if (trimmedBeats > 0.05f) {
                                    "Trimmed ${String.format("%.1fb", trimmedBeats)} silence • Loop set to ${String.format("%.1fb", snappedLoop)}"
                                } else {
                                    "Loop fitted to ${String.format("%.1fb", snappedLoop)}"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("midi_trim_silence_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCut,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (hasLeadingSilence) "Trim" else "Fit Bar", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Sampler Engine Card (Oscillator / Audio / SoundFont)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Sampler Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val modes = listOf(
                        Triple(SamplerMode.OSCILLATOR, "Oscillator", Icons.Rounded.Waves),
                        Triple(SamplerMode.AUDIO, "Audio", Icons.Filled.AudioFile),
                        Triple(SamplerMode.SOUNDFONT, "SoundFont", Icons.Filled.LibraryMusic),
                        Triple(SamplerMode.MCHASDRAW, "MchaSDraw", Icons.Rounded.Gesture),
                        Triple(SamplerMode.DRUMPAD, "DrumPad", Icons.Rounded.GridView)
                    )
                    modes.forEach { (mode, label, icon) ->
                        val selected = layer.samplerMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val nextLayer = when {
                                    mode == SamplerMode.SOUNDFONT &&
                                        layer.midiChannel == 9 &&
                                        SoundFontParser.isBuiltIn(layer.soundFontUri) -> {
                                        layer.copy(
                                            samplerMode = mode,
                                            soundFontUri = "built_in://drums",
                                            soundFontName = "Standard Kit",
                                            soundFontPresetIndex = 128
                                        )
                                    }
                                    mode == SamplerMode.DRUMPAD &&
                                        SoundFontParser.isBuiltIn(layer.soundFontUri) &&
                                        SoundFontParser.resolveEffectivePresetIndex(
                                            layer.soundFontUri,
                                            layer.soundFontPresetIndex
                                        ) == 128 -> {
                                        layer.copy(samplerMode = mode, midiChannel = 9)
                                    }
                                    else -> layer.copy(samplerMode = mode)
                                }
                                onLayerUpdated(nextLayer)
                            },
                            label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                            leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp)) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("midi_sampler_mode_${mode.name.lowercase()}")
                        )
                    }
                }

                when (layer.samplerMode) {
                    SamplerMode.OSCILLATOR -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OSC_WAVE_NAMES.forEachIndexed { idx, wName ->
                                FilterChip(
                                    selected = layer.oscWaveform == idx,
                                    onClick = { onLayerUpdated(layer.copy(oscWaveform = idx)) },
                                    label = { Text(wName, fontSize = 11.sp) },
                                    modifier = Modifier.testTag("midi_osc_wave_$idx")
                                )
                            }
                        }

                        AdsrEnvelopeControls(
                            layer = layer,
                            onLayerUpdated = onLayerUpdated
                        )
                    }

                    SamplerMode.AUDIO -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = layer.sampleName.ifBlank { "No audio sample loaded" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (layer.sampleIsAcidized && layer.sampleAcidBpm > 0f) {
                                    Text(
                                        text = "ACID • ${layer.sampleAcidBpm.toInt()} BPM → Auto-Synced to ${projectBpm.toInt()} BPM",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                } else if (layer.sampleUri.isNotBlank()) {
                                    Text(
                                        text = "Pitched relative to ${midiNoteLabel(layer.sampleRootNote)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = { samplePickerLauncher.launch(arrayOf("audio/*")) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("midi_import_sample_button")
                            ) {
                                Text(if (layer.sampleUri.isBlank()) "Import WAV/Audio" else "Replace")
                            }
                        }

                        if (layer.sampleIsAcidized && layer.sampleAcidBpm > 0f) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Auto-Sync Acidized WAV to BPM", style = MaterialTheme.typography.bodySmall)
                                Switch(
                                    checked = layer.sampleLoopStretch,
                                    onCheckedChange = { onLayerUpdated(layer.copy(sampleLoopStretch = it)) },
                                    modifier = Modifier.testTag("midi_acid_sync_switch")
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Root Note: ${midiNoteLabel(layer.sampleRootNote)}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { onLayerUpdated(layer.copy(sampleRootNote = (layer.sampleRootNote - 1).coerceIn(24, 96))) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) { Text("-") }
                                OutlinedButton(
                                    onClick = { onLayerUpdated(layer.copy(sampleRootNote = (layer.sampleRootNote + 1).coerceIn(24, 96))) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) { Text("+") }
                            }
                        }
                    }

                    SamplerMode.SOUNDFONT -> {
                        val effectiveSfIndex = SoundFontParser.resolveEffectivePresetIndex(
                            layer.soundFontUri,
                            layer.soundFontPresetIndex
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SoundFontParser.BUILT_IN_PRESETS.forEach { (presetUri, presetLabel) ->
                                val selected = SoundFontParser.isBuiltIn(layer.soundFontUri) &&
                                    effectiveSfIndex == SoundFontParser.builtInPresetIndex(presetUri)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        val nextIdx = SoundFontParser.builtInPresetIndex(presetUri)
                                        onLayerUpdated(
                                            layer.copy(
                                                soundFontUri = presetUri,
                                                soundFontName = presetLabel,
                                                soundFontPresetIndex = nextIdx,
                                                midiChannel = if (nextIdx == 128) 9 else if (layer.midiChannel == 9) 0 else layer.midiChannel
                                            )
                                        )
                                    },
                                    label = { Text(presetLabel.removePrefix("Built-in "), fontSize = 11.sp) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("midi_sf_builtin_${presetUri.substringAfterLast("/")}")
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = layer.soundFontName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (loadedBank != null) {
                                        val b = loadedBank!!
                                        val drumCount = b.presets.count { it.bank >= 128 }
                                        val melodicCount = b.presets.size - drumCount
                                        if (drumCount > 0) {
                                            "${b.bankName} · $melodicCount inst + $drumCount drum"
                                        } else {
                                            "${b.bankName} · ${b.presets.size} .sf2 preset(s)"
                                        }
                                    } else {
                                        "Built-in .sf2 SoundFont"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val bank = loadedBank
                                if (bank != null && bank.presets.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { showSf2PresetBrowser = true },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("midi_browse_sf2_presets_button")
                                    ) {
                                        Text("Browse ${bank.presets.size}", fontSize = 12.sp)
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { sf2PickerLauncher.launch(arrayOf("*/*")) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("midi_import_sf2_button")
                                ) {
                                    Text("Load .sf2", fontSize = 12.sp)
                                }
                            }
                        }

                        val bank = loadedBank
                        if (bank != null && bank.presets.isNotEmpty() && !SoundFontParser.isBuiltIn(layer.soundFontUri) && bank.presets.size <= 16) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                bank.presets.forEach { preset ->
                                    FilterChip(
                                        selected = layer.soundFontPresetIndex == preset.index,
                                        onClick = { onLayerUpdated(layer.copy(soundFontPresetIndex = preset.index)) },
                                        label = { Text("${preset.presetNumber}: ${preset.name}", fontSize = 11.sp) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("midi_sf2_preset_${preset.index}")
                                    )
                                }
                            }
                        }

                        if (showSf2PresetBrowser && bank != null) {
                            var searchQuery by remember { mutableStateOf("") }
                            var bankFilter by remember { mutableIntStateOf(0) } // 0=All, 1=Instruments, 2=Drums
                            val filteredPresets = remember(bank, searchQuery, bankFilter) {
                                val q = searchQuery.trim().lowercase()
                                bank.presets.filter { p ->
                                    val matchesBank = when (bankFilter) {
                                        1 -> p.bank < 128
                                        2 -> p.bank >= 128
                                        else -> true
                                    }
                                    val matchesQuery = q.isEmpty() ||
                                        p.name.lowercase().contains(q) ||
                                        p.presetNumber.toString().contains(q)
                                    matchesBank && matchesQuery
                                }
                            }
                            AlertDialog(
                                onDismissRequest = { showSf2PresetBrowser = false },
                                title = {
                                    Text(
                                        "${bank.bankName} Presets (${bank.presets.size})",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                text = {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 420.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = searchQuery,
                                            onValueChange = { searchQuery = it },
                                            placeholder = { Text("Search instrument or #") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("midi_sf2_search_input")
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            listOf("All" to 0, "Inst" to 1, "Drums" to 2).forEach { (label, code) ->
                                                FilterChip(
                                                    selected = bankFilter == code,
                                                    onClick = { bankFilter = code },
                                                    label = { Text(label, fontSize = 11.sp) },
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("midi_sf2_filter_$code")
                                                )
                                            }
                                        }
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(1f, fill = false)
                                                .testTag("midi_sf2_preset_list"),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            items(filteredPresets, key = { it.index }) { preset ->
                                                val isSelected = effectiveSfIndex == preset.index
                                                val prefix = if (preset.bank >= 128) "KIT" else "%03d".format(preset.presetNumber)
                                                Surface(
                                                    color = if (isSelected) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.surface
                                                    },
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("midi_sf2_preset_${preset.index}")
                                                        .clickable {
                                                            val nextUri = if (SoundFontParser.isBuiltIn(layer.soundFontUri)) {
                                                                SoundFontParser.builtInUriForPresetIndex(preset.index)
                                                            } else {
                                                                layer.soundFontUri
                                                            }
                                                            val nextName = if (preset.bank >= 128) {
                                                                "${preset.name} (Kit)"
                                                            } else {
                                                                preset.name
                                                            }
                                                            onLayerUpdated(
                                                                layer.copy(
                                                                    soundFontUri = nextUri,
                                                                    soundFontName = if (SoundFontParser.isBuiltIn(layer.soundFontUri)) nextName else layer.soundFontName,
                                                                    soundFontPresetIndex = preset.index,
                                                                    midiChannel = when {
                                                                        preset.bank >= 128 || preset.index == 128 -> 9
                                                                        layer.midiChannel == 9 -> 0
                                                                        else -> layer.midiChannel
                                                                    }
                                                                )
                                                            )
                                                            showSf2PresetBrowser = false
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = "$prefix · ${preset.name}",
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        if (preset.bank >= 128) {
                                                            Text(
                                                                text = "Bank 128",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.primary
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = { showSf2PresetBrowser = false }) {
                                        Text("Close")
                                    }
                                }
                            )
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 2.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                        AdsrEnvelopeControls(
                            layer = layer,
                            onLayerUpdated = onLayerUpdated,
                            title = "SoundFont ADSR Envelope"
                        )
                    }

                    SamplerMode.MCHASDRAW -> {
                        MchaSDrawPanel(
                            layer = layer,
                            onLayerUpdated = onLayerUpdated
                        )
                    }

                    SamplerMode.DRUMPAD -> {
                        DrumPadPanel(
                            layer = layer,
                            projectBpm = projectBpm,
                            onLayerUpdated = onLayerUpdated
                        )
                    }
                }
            }
        }

        // Piano Roll / Beat Grid Card
        MidiPianoRollCard(
            layer = layer,
            projectBpm = projectBpm,
            baseOctave = baseOctave,
            onBaseOctaveChange = { baseOctave = it },
            noteDurationBeats = noteDurationBeats,
            onNoteDurationBeatsChange = { noteDurationBeats = it },
            onImportMidiClick = {
                midiPickerLauncher.launch(arrayOf("audio/midi", "audio/x-midi", "application/x-midi", "*/*"))
            },
            onLayerUpdated = onLayerUpdated,
            isPreviewPlaying = isPreviewPlaying,
            onTogglePreviewPlay = {
                dspPlayer.togglePlayMidi(layer, projectBpm, beatsEnabled, carrierSources)
            }
        )

        if (onDeleteLayer != null) {
            OutlinedButton(
                onClick = onDeleteLayer,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("delete_midi_layer_button"),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error)
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete MIDI Layer")
            }
        }
    }
}

@Composable
fun MidiImportTrackDialog(
    parsedMidi: ParsedMidiFile,
    onSelectTrack: (ParsedMidiTrack) -> Unit,
    onMergeAll: () -> Unit,
    onSplitTracks: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Import MIDI File", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "${parsedMidi.fileName} • ${parsedMidi.tracks.size} track(s) • ${parsedMidi.detectedBpm.toInt()} BPM",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onSplitTracks != null && parsedMidi.tracks.size > 1) {
                    FilledTonalButton(
                        onClick = onSplitTracks,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("midi_import_split_tracks_button")
                    ) {
                        Text("Import as ${parsedMidi.tracks.size} Separate MIDI Layers")
                    }
                }
                OutlinedButton(
                    onClick = onMergeAll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("midi_import_merge_all_button")
                ) {
                    Text("Merge All Tracks (${parsedMidi.allMergedNotes.size} notes)")
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                Text(
                    "Or choose a single track:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                parsedMidi.tracks.forEachIndexed { idx, track ->
                    val mapping = MidiFileParser.resolveInstrumentForTrack(
                        channel = track.channel,
                        programNumber = track.programNumber,
                        trackName = track.name
                    )
                    Card(
                        onClick = { onSelectTrack(track) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("midi_import_track_$idx"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${track.notes.size} note(s) • ${String.format("%.1f", track.totalBeats)} beats • Ch ${track.channel + 1} • ${mapping.displayLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                if (mapping.isDrumChannel) Icons.Rounded.GridView else Icons.Rounded.Piano,
                                contentDescription = "Select ${track.name}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun AdsrEnvelopeControls(
    layer: MidiNoteLayer,
    onLayerUpdated: (MidiNoteLayer) -> Unit,
    title: String = "ADSR Envelope"
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("midi_adsr_controls"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            TextButton(
                onClick = {
                    onLayerUpdated(
                        layer.copy(
                            attackMs = 10f,
                            decayMs = 120f,
                            sustainLevel = 0.7f,
                            releaseMs = 180f
                        )
                    )
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(32.dp)
                    .testTag("midi_adsr_reset_button")
            ) {
                Text("Reset", fontSize = 11.sp)
            }
        }

        // Live ADSR Envelope Curve Visualizer
        val lineColor = MaterialTheme.colorScheme.primary
        val fillColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                val w = size.width
                val h = size.height
                val aW = ((layer.attackMs / 1000f).coerceIn(0.02f, 1f)) * (w * 0.25f)
                val dW = ((layer.decayMs / 1500f).coerceIn(0.02f, 1f)) * (w * 0.25f)
                val rW = ((layer.releaseMs / 2000f).coerceIn(0.02f, 1f)) * (w * 0.25f)
                val sW = (w - aW - dW - rW).coerceAtLeast(w * 0.15f)
                val totalSpan = (aW + dW + sW + rW).coerceAtLeast(1f)
                val scale = w / totalSpan

                val x0 = 0f
                val x1 = x0 + aW * scale
                val x2 = x1 + dW * scale
                val x3 = x2 + sW * scale
                val x4 = w
                val sustainY = h * (1f - layer.sustainLevel.coerceIn(0f, 1f))

                drawLine(gridColor, Offset(0f, h), Offset(w, h), strokeWidth = 1.dp.toPx())
                drawLine(gridColor, Offset(x3, 0f), Offset(x3, h), strokeWidth = 1.dp.toPx())

                val fillPath = Path().apply {
                    moveTo(x0, h)
                    lineTo(x1, 0f)
                    lineTo(x2, sustainY)
                    lineTo(x3, sustainY)
                    lineTo(x4, h)
                    close()
                }
                drawPath(path = fillPath, color = fillColor)

                val strokePath = Path().apply {
                    moveTo(x0, h)
                    lineTo(x1, 0f)
                    lineTo(x2, sustainY)
                    lineTo(x3, sustainY)
                    lineTo(x4, h)
                }
                drawPath(
                    path = strokePath,
                    color = lineColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Attack", fontSize = 11.sp)
                    TypeableValueChip(
                        value = layer.attackMs.coerceIn(1f, 1000f),
                        label = "Attack",
                        range = 1f..1000f,
                        unit = "ms",
                        snapToInt = true,
                        onValueCommitted = { onLayerUpdated(layer.copy(attackMs = it)) }
                    )
                }
                SnappingSlider(
                    value = layer.attackMs.coerceIn(1f, 1000f),
                    onValueChange = { onLayerUpdated(layer.copy(attackMs = it)) },
                    valueRange = 1f..1000f,
                    paramName = "Attack",
                    snapToInt = true,
                    modifier = Modifier.testTag("midi_adsr_attack_slider")
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Decay", fontSize = 11.sp)
                    TypeableValueChip(
                        value = layer.decayMs.coerceIn(10f, 1500f),
                        label = "Decay",
                        range = 10f..1500f,
                        unit = "ms",
                        snapToInt = true,
                        onValueCommitted = { onLayerUpdated(layer.copy(decayMs = it)) }
                    )
                }
                SnappingSlider(
                    value = layer.decayMs.coerceIn(10f, 1500f),
                    onValueChange = { onLayerUpdated(layer.copy(decayMs = it)) },
                    valueRange = 10f..1500f,
                    paramName = "Decay",
                    snapToInt = true,
                    modifier = Modifier.testTag("midi_adsr_decay_slider")
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Sustain", fontSize = 11.sp)
                    TypeableValueChip(
                        value = layer.sustainLevel.coerceIn(0f, 1f),
                        label = "Sustain",
                        range = 0f..1f,
                        unit = "%",
                        displayMultiplier = 100f,
                        onValueCommitted = { onLayerUpdated(layer.copy(sustainLevel = it)) }
                    )
                }
                SnappingSlider(
                    value = layer.sustainLevel.coerceIn(0f, 1f),
                    onValueChange = { onLayerUpdated(layer.copy(sustainLevel = it)) },
                    valueRange = 0f..1f,
                    paramName = "Sustain",
                    modifier = Modifier.testTag("midi_adsr_sustain_slider")
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Release", fontSize = 11.sp)
                    TypeableValueChip(
                        value = layer.releaseMs.coerceIn(10f, 2000f),
                        label = "Release",
                        range = 10f..2000f,
                        unit = "ms",
                        snapToInt = true,
                        onValueCommitted = { onLayerUpdated(layer.copy(releaseMs = it)) }
                    )
                }
                SnappingSlider(
                    value = layer.releaseMs.coerceIn(10f, 2000f),
                    onValueChange = { onLayerUpdated(layer.copy(releaseMs = it)) },
                    valueRange = 10f..2000f,
                    paramName = "Release",
                    snapToInt = true,
                    modifier = Modifier.testTag("midi_adsr_release_slider")
                )
            }
        }
    }
}


