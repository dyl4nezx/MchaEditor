package com.dylnezx.matcha.animator.ui.editor.audio

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.PitchCorrectionRegion
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import com.dylnezx.matcha.animator.data.model.tempoStretchRatio
import com.dylnezx.matcha.animator.engine.audio.AcidWavParser
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.engine.audio.AudioDspPlayer
import com.dylnezx.matcha.animator.engine.audio.ManualPitchCorrectionEngine
import com.dylnezx.matcha.animator.engine.audio.PitchContourFrame
import com.dylnezx.matcha.animator.engine.audio.PitchCorrectionOps
import com.dylnezx.matcha.animator.engine.audio.PitchSnapMode
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.MusicalScaleHelper
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun ManualPitchCorrectionPanel(
    layer: AudioLayer,
    projectBpm: Float = 120f,
    beatsEnabled: Boolean = false,
    onLayerUpdated: (AudioLayer) -> Unit,
    marqueeHoldTimeoutMs: Long = 2000L
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var isExpanded by remember(layer.id) { mutableStateOf(false) }
    var selectedKey by remember(layer.id) { mutableIntStateOf(0) }
    var selectedScale by remember(layer.id) { mutableIntStateOf(0) }
    var snapMode by remember(layer.id) { mutableStateOf(PitchSnapMode.SCALE) }
    var selectedRegionIds by remember(layer.id) {
        mutableStateOf(layer.pitchRegions.firstOrNull()?.let { setOf(it.id) } ?: emptySet())
    }
    var copiedRegionsClipboard by remember { mutableStateOf<List<PitchCorrectionRegion>>(emptyList()) }
    var isAnalyzing by remember(layer.id) { mutableStateOf(false) }
    var contourFrames by remember(layer.id) { mutableStateOf<List<PitchContourFrame>>(emptyList()) }
    var waveformEnvelope by remember(layer.id) { mutableStateOf<List<Float>>(emptyList()) }
    var analyzedDurationMs by remember(layer.id) { mutableLongStateOf(layer.sourceDurationMs.coerceAtLeast(layer.durationMs)) }
    var isPlaying by remember { mutableStateOf(false) }

    val dspPlayer = remember {
        AudioDspPlayer(context).apply {
            setListeners(
                onPlayState = { playing -> isPlaying = playing },
                onPosition = { _ -> }
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose { dspPlayer.release() }
    }

    val stretchRatio = layer.tempoStretchRatio(beatsEnabled, projectBpm)
    LaunchedEffect(layer, projectBpm, beatsEnabled, stretchRatio) {
        dspPlayer.updateEffects(
            effects = layer.effects,
            volume = effectiveVolume(layer),
            layerStartTimeMs = layer.startTimeMs,
            tempoStretchRatio = stretchRatio,
            projectBpm = projectBpm,
            pitchSemitones = layer.pitchSemitones,
            pan = layer.pan,
            pitchRegions = layer.pitchRegions,
            pitchCorrectionMethod = layer.pitchCorrectionMethod
        )
    }

    LaunchedEffect(layer.pitchRegions) {
        val validIds = layer.pitchRegions.map { it.id }.toSet()
        val pruned = selectedRegionIds.intersect(validIds)
        if (pruned != selectedRegionIds) {
            selectedRegionIds = pruned
        }
    }

    val onTogglePlay = {
        if (layer.uri.isNotBlank()) {
            dspPlayer.togglePlay(
                uriString = layer.uri,
                effects = layer.effects,
                volume = effectiveVolume(layer),
                layerStartTimeMs = layer.startTimeMs,
                tempoStretchRatio = stretchRatio,
                projectBpm = projectBpm,
                pitchSemitones = layer.pitchSemitones,
                pan = layer.pan,
                pitchRegions = layer.pitchRegions,
                pitchCorrectionMethod = layer.pitchCorrectionMethod
            )
        }
    }

    val onAnalyze = {
        if (!isAnalyzing && layer.uri.isNotBlank()) {
            isAnalyzing = true
            coroutineScope.launch {
                val analysis = withContext(Dispatchers.IO) {
                    try {
                        val parsed = Uri.parse(layer.uri)
                        val wav = AcidWavParser.decodeWavUri(context, parsed).second
                            ?: AudioDecoder(context).decodeAudioToPcm(parsed)
                        if (wav != null && wav.pcm.isNotEmpty()) {
                            ManualPitchCorrectionEngine.analyzeAudio(
                                pcm = wav.pcm,
                                sampleRate = wav.sampleRate,
                                channelCount = wav.channelCount
                            )
                        } else null
                    } catch (_: Exception) {
                        null
                    }
                }
                isAnalyzing = false
                if (analysis != null) {
                    contourFrames = analysis.contourFrames
                    waveformEnvelope = analysis.waveformEnvelope
                    if (analysis.durationMs > 0L) analyzedDurationMs = analysis.durationMs
                    onLayerUpdated(layer.copy(pitchRegions = analysis.regions))
                    selectedRegionIds = analysis.regions.firstOrNull()?.let { setOf(it.id) } ?: emptySet()
                    if (analysis.regions.isEmpty()) {
                        Toast.makeText(context, "No sustained monophonic pitch notes detected", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, "Could not decode audio for pitch analysis", Toast.LENGTH_SHORT).show()
                }
            }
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
                    .testTag("pitch_expanded_dialog"),
                color = MaterialTheme.colorScheme.surface
            ) {
                ManualPitchCorrectionContent(
                    layer = layer,
                    projectBpm = projectBpm,
                    beatsEnabled = beatsEnabled,
                    isExpanded = true,
                    onToggleExpand = { isExpanded = false },
                    isPlaying = isPlaying,
                    onTogglePlay = onTogglePlay,
                    isAnalyzing = isAnalyzing,
                    onAnalyze = onAnalyze,
                    selectedKey = selectedKey,
                    onSelectedKeyChange = { selectedKey = it },
                    selectedScale = selectedScale,
                    onSelectedScaleChange = { selectedScale = it },
                    snapMode = snapMode,
                    onSnapModeChange = { snapMode = it },
                    selectedRegionIds = selectedRegionIds,
                    onSelectedRegionIdsChange = { selectedRegionIds = it },
                    copiedRegionsClipboard = copiedRegionsClipboard,
                    onCopiedRegionsClipboardChange = { copiedRegionsClipboard = it },
                    contourFrames = contourFrames,
                    waveformEnvelope = waveformEnvelope,
                    analyzedDurationMs = analyzedDurationMs,
                    onLayerUpdated = onLayerUpdated,
                    marqueeHoldTimeoutMs = marqueeHoldTimeoutMs
                )
            }
        }
    } else {
        ManualPitchCorrectionContent(
            layer = layer,
            projectBpm = projectBpm,
            beatsEnabled = beatsEnabled,
            isExpanded = false,
            onToggleExpand = { isExpanded = true },
            isPlaying = isPlaying,
            onTogglePlay = onTogglePlay,
            isAnalyzing = isAnalyzing,
            onAnalyze = onAnalyze,
            selectedKey = selectedKey,
            onSelectedKeyChange = { selectedKey = it },
            selectedScale = selectedScale,
            onSelectedScaleChange = { selectedScale = it },
            snapMode = snapMode,
            onSnapModeChange = { snapMode = it },
            selectedRegionIds = selectedRegionIds,
            onSelectedRegionIdsChange = { selectedRegionIds = it },
            copiedRegionsClipboard = copiedRegionsClipboard,
            onCopiedRegionsClipboardChange = { copiedRegionsClipboard = it },
            contourFrames = contourFrames,
            waveformEnvelope = waveformEnvelope,
            analyzedDurationMs = analyzedDurationMs,
            onLayerUpdated = onLayerUpdated,
            marqueeHoldTimeoutMs = marqueeHoldTimeoutMs
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualPitchCorrectionContent(
    layer: AudioLayer,
    projectBpm: Float,
    beatsEnabled: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    isAnalyzing: Boolean,
    onAnalyze: () -> Unit,
    selectedKey: Int,
    onSelectedKeyChange: (Int) -> Unit,
    selectedScale: Int,
    onSelectedScaleChange: (Int) -> Unit,
    snapMode: PitchSnapMode,
    onSnapModeChange: (PitchSnapMode) -> Unit,
    selectedRegionIds: Set<String>,
    onSelectedRegionIdsChange: (Set<String>) -> Unit,
    copiedRegionsClipboard: List<PitchCorrectionRegion>,
    onCopiedRegionsClipboardChange: (List<PitchCorrectionRegion>) -> Unit,
    contourFrames: List<PitchContourFrame>,
    waveformEnvelope: List<Float>,
    analyzedDurationMs: Long,
    onLayerUpdated: (AudioLayer) -> Unit,
    marqueeHoldTimeoutMs: Long
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var liveHudText by remember { mutableStateOf<String?>(null) }

    fun updateTargetedRegions(
        targetIds: Set<String>,
        transform: (PitchCorrectionRegion) -> PitchCorrectionRegion
    ) {
        if (targetIds.isEmpty()) return
        val updated = layer.pitchRegions.map { if (it.id in targetIds) transform(it) else it }
        onLayerUpdated(layer.copy(pitchRegions = updated))
    }

    val activeTargetIds = selectedRegionIds.ifEmpty {
        layer.pitchRegions.firstOrNull()?.let { setOf(it.id) } ?: emptySet()
    }
    val primaryRegion = layer.pitchRegions.firstOrNull { it.id in activeTargetIds }

    Column(
        modifier = if (isExpanded) {
            Modifier.fillMaxSize().padding(14.dp)
        } else {
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)
        },
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header Bar with Preview Play + Expand/Collapse Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = if (isExpanded) "Pitch Correction • ${layer.name}" else "Manual Pitch Correction",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (layer.pitchRegions.isEmpty()) {
                            "Tap Analyze to extract vocal/melodic pitch notes"
                        } else {
                            "${layer.pitchRegions.size} pitch notes • ${selectedRegionIds.size} selected"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onTogglePlay,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.testTag("pitch_preview_play_button")
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause Pitch Preview" else "Play Pitch Preview",
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }

                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.testTag(
                        if (isExpanded) "pitch_collapse_button" else "pitch_expand_button"
                    )
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                        contentDescription = if (isExpanded) "Collapse Pitch Correction" else "Expand Pitch Correction",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Primary Analysis & MIDI-Style Editing Toolbar
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(if (isExpanded) 4.dp else 6.dp)
        ) {
            FilledTonalButton(
                enabled = !isAnalyzing && layer.uri.isNotBlank(),
                onClick = onAnalyze,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("pitch_analyze_button")
            ) {
                if (isAnalyzing) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(15.dp))
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (isAnalyzing) "Analyzing..." else "Analyze", fontSize = 11.sp, maxLines = 1)
            }

            OutlinedButton(
                enabled = layer.pitchRegions.isNotEmpty(),
                onClick = {
                    val activeSnap = if (snapMode == PitchSnapMode.OFF) PitchSnapMode.SCALE else snapMode
                    val snapped = layer.pitchRegions.map { reg ->
                        val target = PitchCorrectionOps.snapPitchMidi(reg.detectedMidiNote, activeSnap, selectedKey, selectedScale)
                        reg.copy(targetMidiNote = target)
                    }
                    onLayerUpdated(layer.copy(pitchRegions = snapped))
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("pitch_snap_all_button")
            ) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Snap All", fontSize = 11.sp, maxLines = 1)
            }

            OutlinedButton(
                enabled = layer.pitchRegions.isNotEmpty(),
                onClick = {
                    val reset = layer.pitchRegions.map { reg ->
                        reg.copy(
                            targetMidiNote = reg.detectedMidiNote,
                            correctionAmount = 1.0f,
                            pitchDriftScale = 1.0f
                        )
                    }
                    onLayerUpdated(layer.copy(pitchRegions = reset))
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("pitch_reset_all_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Reset", fontSize = 11.sp, maxLines = 1)
            }

            FilledTonalButton(
                enabled = layer.pitchRegions.isNotEmpty(),
                onClick = {
                    val updated = PitchCorrectionOps.applyLegato(layer.pitchRegions, selectedRegionIds)
                    onLayerUpdated(layer.copy(pitchRegions = updated))
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("pitch_legato_button")
            ) {
                Icon(Icons.Filled.LinearScale, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Legato", fontSize = 11.sp, maxLines = 1)
            }

            FilledTonalButton(
                enabled = layer.pitchRegions.isNotEmpty(),
                onClick = {
                    val copied = PitchCorrectionOps.copyRegions(layer.pitchRegions, selectedRegionIds)
                    if (copied.isNotEmpty()) {
                        onCopiedRegionsClipboardChange(copied)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        Toast.makeText(context, "Copied ${copied.size} pitch note(s)", Toast.LENGTH_SHORT).show()
                    }
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("pitch_copy_button")
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Copy", fontSize = 11.sp, maxLines = 1)
            }

            FilledTonalButton(
                enabled = copiedRegionsClipboard.isNotEmpty(),
                onClick = {
                    if (copiedRegionsClipboard.isNotEmpty()) {
                        val (nextRegions, newIds) = PitchCorrectionOps.pasteRegions(
                            layer.pitchRegions,
                            copiedRegionsClipboard
                        )
                        onSelectedRegionIdsChange(newIds)
                        onLayerUpdated(layer.copy(pitchRegions = nextRegions))
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("pitch_paste_button")
            ) {
                Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    if (copiedRegionsClipboard.isNotEmpty()) "Paste (${copiedRegionsClipboard.size})" else "Paste",
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }

            if (selectedRegionIds.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        val remaining = layer.pitchRegions.filterNot { it.id in selectedRegionIds }
                        onSelectedRegionIdsChange(emptySet())
                        onLayerUpdated(layer.copy(pitchRegions = remaining))
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("pitch_delete_selected_button")
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Del (${selectedRegionIds.size})", fontSize = 11.sp, maxLines = 1)
                }

                if (selectedRegionIds.size > 1) {
                    OutlinedButton(
                        onClick = { onSelectedRegionIdsChange(emptySet()) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pitch_clear_selection_button")
                    ) {
                        Text("Deselect", fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }

        // Musical Key, Scale, Method & Snap Row
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Key:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    MusicalScaleHelper.KEY_NAMES.forEachIndexed { idx, keyLabel ->
                        FilterChip(
                            selected = idx == selectedKey,
                            onClick = { onSelectedKeyChange(idx) },
                            label = { Text(keyLabel, fontSize = 12.sp) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_key_$idx")
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scale:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    MusicalScaleHelper.SCALE_NAMES.forEachIndexed { idx, scaleLabel ->
                        FilterChip(
                            selected = idx == selectedScale,
                            onClick = { onSelectedScaleChange(idx) },
                            label = { Text(scaleLabel, fontSize = 12.sp) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_scale_$idx")
                        )
                    }
                }
                val activeMethod = PitchCorrectionMethod.fromId(layer.pitchCorrectionMethod)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Method:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    PitchCorrectionMethod.entries.forEachIndexed { idx, method ->
                        FilterChip(
                            selected = activeMethod == method,
                            onClick = {
                                onLayerUpdated(layer.copy(pitchCorrectionMethod = method.id))
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            label = { Text(method.label, fontSize = 12.sp) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_method_$idx")
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Snap:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    PitchSnapMode.entries.forEach { mode ->
                        FilterChip(
                            selected = snapMode == mode,
                            onClick = {
                                onSnapModeChange(mode)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            label = { Text(mode.label, fontSize = 12.sp) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_snap_mode_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Status / Gesture Hint Row
        Text(
            text = liveHudText
                ?: "Double-tap: Snap • Drag: Pitch (${snapMode.label}) • Right-mid: Length • Hold blank 2s: Select",
            style = MaterialTheme.typography.labelSmall,
            color = if (liveHudText != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("pitch_status_hud")
        )

        // Interactive Piano-Roll Pitch Canvas
        ManualPitchCorrectionRollCanvas(
            regions = layer.pitchRegions,
            contourFrames = contourFrames,
            waveformEnvelope = waveformEnvelope,
            analyzedDurationMs = analyzedDurationMs,
            selectedKey = selectedKey,
            selectedScale = selectedScale,
            selectedRegionIds = selectedRegionIds,
            onSelectedRegionIdsChange = onSelectedRegionIdsChange,
            onRegionsUpdated = { nextRegions -> onLayerUpdated(layer.copy(pitchRegions = nextRegions)) },
            onLiveHudTextChange = { liveHudText = it },
            isExpanded = isExpanded,
            marqueeHoldTimeoutMs = marqueeHoldTimeoutMs,
            snapMode = snapMode,
            projectBpm = projectBpm,
            beatsEnabled = beatsEnabled,
            modifier = if (isExpanded) Modifier.weight(1f) else Modifier
        )

        // Selected Region(s) Inspector
        if (primaryRegion != null) {
            val detNote = MusicalScaleHelper.midiToNoteName(primaryRegion.detectedMidiNote.roundToInt())
            val tgtNote = MusicalScaleHelper.midiToNoteName(primaryRegion.targetMidiNote.roundToInt())
            val shiftSt = primaryRegion.targetMidiNote - primaryRegion.detectedMidiNote
            val shiftCents = (shiftSt * 100f).roundToInt()

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = 12.dp,
                        vertical = if (isExpanded) 8.dp else 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (isExpanded) 4.dp else 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (activeTargetIds.size > 1) {
                                "${activeTargetIds.size} notes selected ($detNote → $tgtNote)"
                            } else {
                                "Note: $detNote → $tgtNote (${if (shiftCents >= 0) "+$shiftCents" else "$shiftCents"}¢)"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${primaryRegion.startMs}–${primaryRegion.endMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                updateTargetedRegions(activeTargetIds) {
                                    it.copy(
                                        targetMidiNote = PitchCorrectionOps.stepPitch(
                                            currentMidi = it.targetMidiNote,
                                            direction = -1,
                                            snapMode = snapMode,
                                            keyIndex = selectedKey,
                                            scaleIndex = selectedScale
                                        )
                                    )
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_shift_down_st")
                        ) { Text("-1 st") }

                        FilledTonalButton(
                            onClick = {
                                updateTargetedRegions(activeTargetIds) {
                                    it.copy(
                                        targetMidiNote = PitchCorrectionOps.stepPitch(
                                            currentMidi = it.targetMidiNote,
                                            direction = 1,
                                            snapMode = snapMode,
                                            keyIndex = selectedKey,
                                            scaleIndex = selectedScale
                                        )
                                    )
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_shift_up_st")
                        ) { Text("+1 st") }

                        OutlinedButton(
                            onClick = {
                                updateTargetedRegions(activeTargetIds) {
                                    it.copy(targetMidiNote = (it.targetMidiNote - 0.1f).coerceIn(24f, 96f))
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_shift_down_cent")
                        ) { Text("-10¢") }

                        OutlinedButton(
                            onClick = {
                                updateTargetedRegions(activeTargetIds) {
                                    it.copy(targetMidiNote = (it.targetMidiNote + 0.1f).coerceIn(24f, 96f))
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_shift_up_cent")
                        ) { Text("+10¢") }

                        OutlinedButton(
                            onClick = {
                                val activeSnap = if (snapMode == PitchSnapMode.OFF) PitchSnapMode.SCALE else snapMode
                                updateTargetedRegions(activeTargetIds) {
                                    val snapped = PitchCorrectionOps.snapPitchMidi(
                                        rawMidi = it.targetMidiNote,
                                        snapMode = activeSnap,
                                        keyIndex = selectedKey,
                                        scaleIndex = selectedScale
                                    )
                                    it.copy(targetMidiNote = snapped)
                                }
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_snap_selected")
                        ) { Text("Snap") }

                        val canSplit = (primaryRegion.endMs - primaryRegion.startMs) >= 100L && activeTargetIds.size == 1
                        OutlinedButton(
                            enabled = canSplit,
                            onClick = {
                                val mid = (primaryRegion.startMs + primaryRegion.endMs) / 2L
                                val firstHalf = primaryRegion.copy(endMs = mid)
                                val secondHalf = primaryRegion.copy(
                                    id = "${primaryRegion.id}_b_${System.currentTimeMillis() % 10000}",
                                    startMs = mid
                                )
                                val nextList = layer.pitchRegions.flatMap { r ->
                                    if (r.id == primaryRegion.id) listOf(firstHalf, secondHalf) else listOf(r)
                                }
                                onLayerUpdated(layer.copy(pitchRegions = nextList))
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_split_selected")
                        ) {
                            Icon(Icons.Rounded.ContentCut, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Split")
                        }

                        OutlinedButton(
                            onClick = {
                                updateTargetedRegions(activeTargetIds) {
                                    it.copy(
                                        targetMidiNote = it.detectedMidiNote,
                                        correctionAmount = 1.0f,
                                        pitchDriftScale = 1.0f
                                    )
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("pitch_reset_selected")
                        ) { Text("Reset") }
                    }

                    val straightenAmount = (1f - primaryRegion.pitchDriftScale).coerceIn(0f, 1f)
                    if (isExpanded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Strength", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        "${(primaryRegion.correctionAmount * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                SnappingSlider(
                                    value = primaryRegion.correctionAmount,
                                    onValueChange = { v ->
                                        updateTargetedRegions(activeTargetIds) { it.copy(correctionAmount = v.coerceIn(0f, 1f)) }
                                    },
                                    valueRange = 0f..1f,
                                    customSnapPoints = listOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                                    paramName = "Correction Strength",
                                    modifier = Modifier.height(32.dp).testTag("pitch_correction_strength_slider")
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Straighten", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        "${(straightenAmount * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                SnappingSlider(
                                    value = straightenAmount,
                                    onValueChange = { v ->
                                        val drift = (1f - v.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                                        updateTargetedRegions(activeTargetIds) { it.copy(pitchDriftScale = drift) }
                                    },
                                    valueRange = 0f..1f,
                                    customSnapPoints = listOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                                    paramName = "Straighten Tone",
                                    modifier = Modifier.height(32.dp).testTag("pitch_straighten_slider")
                                )
                            }
                        }
                    } else {
                        // Correction Strength Slider
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Correction Strength", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${(primaryRegion.correctionAmount * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            SnappingSlider(
                                value = primaryRegion.correctionAmount,
                                onValueChange = { v ->
                                    updateTargetedRegions(activeTargetIds) { it.copy(correctionAmount = v.coerceIn(0f, 1f)) }
                                },
                                valueRange = 0f..1f,
                                customSnapPoints = listOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                                paramName = "Correction Strength",
                                modifier = Modifier.testTag("pitch_correction_strength_slider")
                            )
                        }

                        // Straighten Vocal Tone Slider (0% = natural drift, 100% = completely straight/flat)
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Straighten Vocal Tone", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    when {
                                        straightenAmount >= 0.99f -> "100% (Flat)"
                                        straightenAmount <= 0.01f && primaryRegion.pitchDriftScale > 1.01f -> "Off (Wide)"
                                        straightenAmount <= 0.01f -> "0% (Natural)"
                                        else -> "${(straightenAmount * 100f).roundToInt()}%"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            SnappingSlider(
                                value = straightenAmount,
                                onValueChange = { v ->
                                    val drift = (1f - v.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                                    updateTargetedRegions(activeTargetIds) { it.copy(pitchDriftScale = drift) }
                                },
                                valueRange = 0f..1f,
                                customSnapPoints = listOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                                paramName = "Straighten Vocal Tone",
                                modifier = Modifier.testTag("pitch_straighten_slider")
                            )
                        }

                        // Pitch Drift / Vibrato Scale Slider (allows exaggerating vibrato above 100%)
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Vibrato / Pitch Drift", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${(primaryRegion.pitchDriftScale * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            SnappingSlider(
                                value = primaryRegion.pitchDriftScale,
                                onValueChange = { v ->
                                    updateTargetedRegions(activeTargetIds) { it.copy(pitchDriftScale = v.coerceIn(0f, 2f)) }
                                },
                                valueRange = 0f..2f,
                                customSnapPoints = listOf(0f, 0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f),
                                paramName = "Pitch Drift",
                                modifier = Modifier.testTag("pitch_drift_scale_slider")
                            )
                        }
                    }
                }
            }
        }
    }
}
