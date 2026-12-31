package com.dylnezx.matcha.animator.ui.editor.transform

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.audio.AudioBpmDetector
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioTransformPropertiesSection(
    layer: Layer,
    projectBpm: Float,
    beatsEnabled: Boolean,
    onLayerUpdated: (Layer) -> Unit,
    onOpenManualPitchCorrection: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var showInlinePitchSheet by remember(layer.id) { mutableStateOf(false) }

    if (showInlinePitchSheet && layer is AudioLayer) {
        ModalBottomSheet(
            onDismissRequest = { showInlinePitchSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 420.dp, max = 640.dp)
            ) {
                com.dylnezx.matcha.animator.ui.editor.audio.ManualPitchCorrectionPanel(
                    layer = layer,
                    projectBpm = projectBpm,
                    beatsEnabled = beatsEnabled,
                    onLayerUpdated = { updated -> onLayerUpdated(updated) }
                )
            }
        }
    }

    if (layer is MediaLayer || layer is AudioLayer || layer is MidiNoteLayer) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Volume", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = layer.isMuted,
                            onClick = { onLayerUpdated(layer.withMuted(!layer.isMuted)) },
                            label = {
                                Text(
                                    text = if (layer.isMuted) "Muted" else "Mute",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.VolumeOff,
                                    contentDescription = if (layer.isMuted) "Unmute Layer" else "Mute Layer",
                                    tint = if (layer.isMuted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .testTag("audio_transform_mute_toggle")
                        )
                        TypeableValueChip(
                            value = layer.volume,
                            label = "Volume",
                            range = 0f..2f,
                            unit = "%",
                            displayMultiplier = 100f,
                            onValueCommitted = { newVolume ->
                                onLayerUpdated(layer.withVolume(newVolume))
                            }
                        )
                    }
                }
                SnappingSlider(
                    value = layer.volume,
                    onValueChange = { newVolume ->
                        onLayerUpdated(layer.withVolume(newVolume))
                    },
                    valueRange = 0f..2f,
                    paramName = "Volume"
                )
            }
        }
    }

    if (layer is AudioLayer || layer is MediaLayer) {
        val currentPitch = when (layer) {
            is AudioLayer -> layer.pitchSemitones
            is MediaLayer -> layer.pitchSemitones
            else -> 0f
        }
        val currentPan = when (layer) {
            is AudioLayer -> layer.pan
            is MediaLayer -> layer.pan
            else -> 0f
        }
        val pitchText = when {
            abs(currentPitch) < 0.05f -> "0.0 st"
            currentPitch > 0f -> String.format("+%.1f st", currentPitch)
            else -> String.format("%.1f st", currentPitch)
        }
        val panText = when {
            abs(currentPan) < 0.02f -> "Center"
            currentPan < 0f -> "L ${(-currentPan * 100f).roundToInt()}%"
            else -> "R ${(currentPan * 100f).roundToInt()}%"
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "Pitch Shift",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                "Pitch Shift",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TypeableValueChip(
                            value = currentPitch,
                            label = "Pitch Shift",
                            range = -24f..24f,
                            unit = "st",
                            formattedText = pitchText,
                            onValueCommitted = { newPitch ->
                                val updated = when (layer) {
                                    is AudioLayer -> layer.copy(pitchSemitones = newPitch)
                                    is MediaLayer -> layer.copy(pitchSemitones = newPitch)
                                    else -> layer
                                }
                                onLayerUpdated(updated)
                            }
                        )
                    }
                    SnappingSlider(
                        value = currentPitch,
                        onValueChange = { newPitch ->
                            val updated = when (layer) {
                                is AudioLayer -> layer.copy(pitchSemitones = newPitch)
                                is MediaLayer -> layer.copy(pitchSemitones = newPitch)
                                else -> layer
                            }
                            onLayerUpdated(updated)
                        },
                        valueRange = -24f..24f,
                        paramName = "Pitch Shift",
                        snapToInt = true,
                        modifier = Modifier.testTag("transform_pitch_slider")
                    )
                    if (layer is AudioLayer) {
                        Spacer(modifier = Modifier.height(4.dp))
                        FilledTonalButton(
                            onClick = {
                                if (onOpenManualPitchCorrection != null) {
                                    onOpenManualPitchCorrection()
                                } else {
                                    showInlinePitchSheet = true
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("open_manual_pitch_correction_button")
                        ) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (layer.pitchRegions.isNotEmpty()) {
                                    "Manual Pitch Correction (${layer.pitchRegions.size} notes)"
                                } else {
                                    "Open Manual Pitch Correction"
                                }
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SurroundSound,
                                contentDescription = "Panning",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                "Panning",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TypeableValueChip(
                            value = currentPan,
                            label = "Panning",
                            range = -1f..1f,
                            unit = "%",
                            displayMultiplier = 100f,
                            formattedText = panText,
                            onValueCommitted = { newPan ->
                                val updated = when (layer) {
                                    is AudioLayer -> layer.copy(pan = newPan)
                                    is MediaLayer -> layer.copy(pan = newPan)
                                    else -> layer
                                }
                                onLayerUpdated(updated)
                            }
                        )
                    }
                    SnappingSlider(
                        value = currentPan,
                        onValueChange = { newPan ->
                            val updated = when (layer) {
                                is AudioLayer -> layer.copy(pan = newPan)
                                is MediaLayer -> layer.copy(pan = newPan)
                                else -> layer
                            }
                            onLayerUpdated(updated)
                        },
                        valueRange = -1f..1f,
                        customSnapPoints = listOf(-1f, -0.5f, 0f, 0.5f, 1f),
                        paramName = "Panning",
                        modifier = Modifier.testTag("transform_pan_slider")
                    )
                }
            }
        }
    }

    if (layer is AudioLayer && beatsEnabled) {
        val sourceBpm = layer.effectiveSourceBpm()
        val isSynced = layer.isTempoSynced(beatsEnabled, projectBpm)
        val stretchRatio = layer.tempoStretchRatio(beatsEnabled, projectBpm)
        var isDetectingBpm by remember(layer.id) { mutableStateOf(false) }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("audio_tempo_sync_card"),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val titleText = when {
                            layer.isAcidized && layer.acidBeats > 0 ->
                                "Tempo Sync • ACID WAV (${layer.acidBeats} beats)"
                            layer.isAcidized -> "Tempo Sync • ACID WAV"
                            else -> "Tempo Sync • All Audio"
                        }
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                isSynced -> String.format(
                                    "Synced %.1f → %.0f BPM (%.2fx)",
                                    sourceBpm,
                                    projectBpm,
                                    stretchRatio
                                )
                                sourceBpm > 0f -> "Detected ${formatBpmLabelInternal(sourceBpm)} BPM • Tap Sync to match ${projectBpm.toInt()} BPM"
                                else -> "No BPM detected yet • Type actual BPM or tap Detect"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (isSynced) {
                        Button(
                            onClick = {
                                val updated = layer.recalculateForTempoChange(
                                    oldProjectBpm = projectBpm,
                                    oldBeatsEnabled = beatsEnabled,
                                    newProjectBpm = projectBpm,
                                    newBeatsEnabled = beatsEnabled,
                                    newSyncToProjectBpm = false
                                )
                                onLayerUpdated(updated)
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("audio_tempo_sync_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Sync,
                                contentDescription = "Unsync Tempo",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Synced")
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                if (sourceBpm in 20f..350f) {
                                    val updated = layer.recalculateForTempoChange(
                                        oldProjectBpm = projectBpm,
                                        oldBeatsEnabled = beatsEnabled,
                                        newProjectBpm = projectBpm,
                                        newBeatsEnabled = beatsEnabled,
                                        newSyncToProjectBpm = true
                                    )
                                    onLayerUpdated(updated)
                                } else if (layer.uri.isNotBlank() && !isDetectingBpm) {
                                    isDetectingBpm = true
                                    coroutineScope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            AudioBpmDetector.inspectAudioUri(context, Uri.parse(layer.uri))
                                        }
                                        isDetectingBpm = false
                                        val foundBpm = result.detectedBpm.takeIf { it in 20f..350f }
                                            ?: result.acidBpm.takeIf { it in 20f..350f }
                                            ?: 0f
                                        if (foundBpm > 0f) {
                                            val updated = layer.recalculateForTempoChange(
                                                oldProjectBpm = projectBpm,
                                                oldBeatsEnabled = beatsEnabled,
                                                newProjectBpm = projectBpm,
                                                newBeatsEnabled = beatsEnabled,
                                                newSourceBpm = foundBpm,
                                                newSyncToProjectBpm = true
                                            )
                                            onLayerUpdated(updated)
                                            Toast.makeText(
                                                context,
                                                "Detected ${formatBpmLabelInternal(foundBpm)} BPM • synced to ${projectBpm.toInt()} BPM",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            onLayerUpdated(layer.copy(syncToProjectBpm = true))
                                            Toast.makeText(
                                                context,
                                                "Could not auto-detect tempo — tap Actual BPM to enter it",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                } else {
                                    onLayerUpdated(layer.copy(syncToProjectBpm = true))
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("audio_tempo_sync_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Sync,
                                contentDescription = "Sync to Project BPM",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync")
                        }
                    }
                }

                val loopCycleMs = layer.loopCycleDurationMs(beatsEnabled, projectBpm)
                val loopGapMs = layer.loopGapDurationMs(beatsEnabled, projectBpm)
                val loopSubtitle = when {
                    layer.isAcidized && layer.acidBeats > 0 && loopGapMs >= 20L ->
                        String.format("%d beats • %.2fs cycle (+%.2fs gap)", layer.acidBeats, loopCycleMs / 1000f, loopGapMs / 1000f)
                    layer.isAcidized && layer.acidBeats > 0 ->
                        String.format("%d beats • %.2fs cycle • bar-synced", layer.acidBeats, loopCycleMs / 1000f)
                    loopGapMs >= 20L ->
                        String.format("%.2fs cycle (+%.2fs bar gap)", loopCycleMs / 1000f, loopGapMs / 1000f)
                    loopCycleMs > 0L ->
                        String.format("%.2fs cycle • snaps to 1×, 2×, 3×…", loopCycleMs / 1000f)
                    else -> "Repeat audio seamlessly when extended"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Loop",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = loopSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = layer.loopEnabled,
                        onCheckedChange = { checked ->
                            onLayerUpdated(layer.copy(loopEnabled = checked))
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("audio_loop_toggle_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Actual Audio BPM",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Wrong tempo? Tap to type the actual BPM",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TypeableValueChip(
                            modifier = Modifier.testTag("typeable_chip_actual_bpm"),
                            value = if (sourceBpm in 20f..350f) sourceBpm else projectBpm.coerceIn(20f, 350f),
                            label = "Actual BPM",
                            range = 20f..350f,
                            unit = "BPM",
                            formattedText = if (sourceBpm in 20f..350f) "${formatBpmLabelInternal(sourceBpm)} BPM" else "Type BPM",
                            onValueCommitted = { actualBpm ->
                                val updated = layer.recalculateForTempoChange(
                                    oldProjectBpm = projectBpm,
                                    oldBeatsEnabled = beatsEnabled,
                                    newProjectBpm = projectBpm,
                                    newBeatsEnabled = beatsEnabled,
                                    newSourceBpm = actualBpm,
                                    newSyncToProjectBpm = true
                                )
                                onLayerUpdated(updated)
                            }
                        )
                        if (layer.uri.isNotBlank()) {
                            IconButton(
                                enabled = !isDetectingBpm,
                                onClick = {
                                    isDetectingBpm = true
                                    coroutineScope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            AudioBpmDetector.inspectAudioUri(context, Uri.parse(layer.uri))
                                        }
                                        isDetectingBpm = false
                                        val foundBpm = result.detectedBpm.takeIf { it in 20f..350f }
                                            ?: result.acidBpm.takeIf { it in 20f..350f }
                                            ?: 0f
                                        if (foundBpm > 0f) {
                                            val updated = layer.recalculateForTempoChange(
                                                oldProjectBpm = projectBpm,
                                                oldBeatsEnabled = beatsEnabled,
                                                newProjectBpm = projectBpm,
                                                newBeatsEnabled = beatsEnabled,
                                                newSourceBpm = foundBpm,
                                                newSyncToProjectBpm = layer.syncToProjectBpm
                                            )
                                            onLayerUpdated(updated)
                                            Toast.makeText(
                                                context,
                                                "Detected ${formatBpmLabelInternal(foundBpm)} BPM",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            Toast.makeText(
                                                context,
                                                "No clear beat detected — tap Actual BPM to type it",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("audio_redetect_bpm_button")
                            ) {
                                if (isDetectingBpm) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Auto-detect Audio BPM"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun formatBpmLabelInternal(bpm: Float): String {
    val rounded = bpm.roundToInt().toFloat()
    return if (abs(bpm - rounded) < 0.05f) {
        rounded.toInt().toString()
    } else {
        String.format("%.1f", bpm)
    }
}
