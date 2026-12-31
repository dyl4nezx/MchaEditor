package com.dylnezx.matcha.animator.ui.editor.audio

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.effectiveSourceBpm
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import com.dylnezx.matcha.animator.data.model.isTempoSynced
import com.dylnezx.matcha.animator.data.model.renameLayer
import com.dylnezx.matcha.animator.data.model.tempoStretchRatio
import com.dylnezx.matcha.animator.data.model.updateEffectPropertyVal
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.audio.AcidWavParser
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.engine.audio.AudioDspPlayer
import com.dylnezx.matcha.animator.engine.audio.CarrierSourceRef
import com.dylnezx.matcha.animator.engine.audio.MidiEventScheduler
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusFilled
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusOutlined
import com.dylnezx.matcha.animator.ui.editor.common.RenameLayerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.common.performSliderEndHaptic
import com.dylnezx.matcha.animator.ui.editor.common.performSnapHaptic
import com.dylnezx.matcha.animator.ui.editor.effects.EffectsClipboard
import com.dylnezx.matcha.animator.ui.editor.effects.cloneLayerWithEffects
import com.dylnezx.matcha.animator.ui.editor.keyframe.SpeedCurveGraphEditorDialog
import com.dylnezx.matcha.animator.ui.editor.transform.deleteKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.toggleKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.updateKeyframeCurve
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val STEREO_DELAY_TIMINGS: List<Pair<Float, String>> = listOf(
    (1f / 16f) to "1/16",
    (1f / 8f) to "1/8",
    (1f / 6f) to "1/6",
    (1f / 4f) to "1/4",
    (1f / 3f) to "1/3",
    (3f / 8f) to "3/8",
    (1f / 2f) to "1/2",
    (2f / 3f) to "2/3",
    (3f / 4f) to "3/4",
    1f to "1/1",
    1.5f to "3/2",
    2f to "2/1"
)

private fun nearestStereoDelayTimingIndex(beats: Float): Int {
    var bestIdx = 8 // default 3/4
    var bestDiff = Float.MAX_VALUE
    STEREO_DELAY_TIMINGS.forEachIndexed { idx, (value, _) ->
        val d = abs(value - beats)
        if (d < bestDiff) {
            bestDiff = d
            bestIdx = idx
        }
    }
    return bestIdx
}

@Composable
fun AudioEffectsPanel(
    layer: Layer,
    currentTimeMs: Long = 0L,
    durationMs: Long = 5000L,
    availableLayers: List<Layer> = emptyList(),
    projectBpm: Float = 120f,
    beatsEnabled: Boolean = false,
    onEnableBeats: (() -> Unit)? = null,
    onLayerUpdated: (Layer) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }
    var waveformPoints by remember { mutableStateOf<FloatArray>(FloatArray(0)) }
    var showEffectPicker by remember { mutableStateOf(false) }
    var showRenameDialog by remember(layer.id) { mutableStateOf(false) }

    if (showRenameDialog) {
        RenameLayerDialog(
            layer = layer,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                onLayerUpdated(layer.renameLayer(newName))
                showRenameDialog = false
            }
        )
    }

    val dspPlayer = remember {
        AudioDspPlayer(context).apply {
            setListeners(
                onPlayState = { playing -> isPlaying = playing },
                onPosition = { pos -> currentPositionMs = pos }
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            dspPlayer.release()
        }
    }

    val effectTime = (currentTimeMs - layer.startTimeMs).coerceAtLeast(0L)
    val layerDuration = layer.durationMs.coerceAtLeast(1L)

    val carrierSources = remember(availableLayers) {
        availableLayers.mapNotNull { l ->
            when (l) {
                is AudioLayer -> if (l.uri.isNotBlank()) CarrierSourceRef(l.id, l.uri, l.startTimeMs, effectiveVolume(l)) else null
                is MediaLayer -> if (l.uri.isNotBlank()) CarrierSourceRef(l.id, l.uri, l.startTimeMs, effectiveVolume(l)) else null
                else -> null
            }
        }.associateBy { it.layerId }
    }

    val audioLayer = layer as? AudioLayer
    val mediaLayer = layer as? MediaLayer
    val midiLayer = layer as? MidiNoteLayer
    val isMidiLocked = midiLayer != null && !beatsEnabled
    val tempoStretchRatio = audioLayer?.tempoStretchRatio(beatsEnabled, projectBpm) ?: 1f
    val pitchSemitones = audioLayer?.pitchSemitones ?: mediaLayer?.pitchSemitones ?: 0f
    val pan = audioLayer?.pan ?: mediaLayer?.pan ?: 0f

    val pitchRegions = audioLayer?.pitchRegions ?: emptyList()
    val pitchCorrectionMethod = audioLayer?.pitchCorrectionMethod ?: "PSOLA"

    fun pushEffectsUpdate(newEffects: List<EffectModel>) {
        onLayerUpdated(cloneLayerWithEffects(layer, newEffects))
        if (midiLayer != null) {
            dspPlayer.updateMidi(
                layer = midiLayer.copy(effects = newEffects),
                projectBpm = projectBpm,
                beatsEnabled = beatsEnabled,
                carrierSources = carrierSources
            )
        } else {
            dspPlayer.updateEffects(
                effects = newEffects,
                volume = effectiveVolume(layer),
                carrierSources = carrierSources,
                layerStartTimeMs = layer.startTimeMs,
                tempoStretchRatio = tempoStretchRatio,
                projectBpm = projectBpm,
                pitchSemitones = pitchSemitones,
                pan = pan,
                pitchRegions = pitchRegions,
                pitchCorrectionMethod = pitchCorrectionMethod
            )
        }
    }

    // Update real-time effects when layer.effects, carrier sources, pitchRegions, method, or BPM change
    LaunchedEffect(layer, carrierSources, projectBpm, beatsEnabled, tempoStretchRatio, pitchSemitones, pan, pitchRegions, pitchCorrectionMethod) {
        if (midiLayer != null) {
            dspPlayer.updateMidi(midiLayer, projectBpm, beatsEnabled, carrierSources)
        } else {
            dspPlayer.updateEffects(
                effects = layer.effects,
                volume = effectiveVolume(layer),
                carrierSources = carrierSources,
                layerStartTimeMs = layer.startTimeMs,
                tempoStretchRatio = tempoStretchRatio,
                projectBpm = projectBpm,
                pitchSemitones = pitchSemitones,
                pan = pan,
                pitchRegions = pitchRegions,
                pitchCorrectionMethod = pitchCorrectionMethod
            )
        }
    }

    // Load waveform for visualizer
    LaunchedEffect(audioLayer?.uri, mediaLayer?.uri, midiLayer, projectBpm) {
        val playableAudioUri = audioLayer?.uri ?: mediaLayer?.uri
        if (!playableAudioUri.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                try {
                    val uri = Uri.parse(playableAudioUri)
                    val wav = AcidWavParser.decodeWavUri(context, uri).second
                    val points = if (wav != null && wav.pcm.isNotEmpty()) {
                        val bucketCount = 100
                        val out = FloatArray(bucketCount)
                        val chunk = (wav.pcm.size / bucketCount).coerceAtLeast(1)
                        var maxPeak = 0f
                        for (b in 0 until bucketCount) {
                            val start = b * chunk
                            val end = ((b + 1) * chunk).coerceAtMost(wav.pcm.size)
                            var peak = 0f
                            for (i in start until end) {
                                val a = abs(wav.pcm[i].toInt()) / 32768f
                                if (a > peak) peak = a
                            }
                            out[b] = peak
                            if (peak > maxPeak) maxPeak = peak
                        }
                        if (maxPeak > 0f) {
                            for (b in out.indices) out[b] = (out[b] / maxPeak).coerceIn(0.05f, 1f)
                        }
                        out
                    } else {
                        AudioDecoder(context).generateWaveform(uri, 100)
                    }
                    if (points.isNotEmpty()) {
                        waveformPoints = points
                    } else {
                        waveformPoints = FloatArray(100) { i ->
                            (abs(kotlin.math.sin(i * 0.2).toFloat()) * 0.7f + 0.1f).coerceIn(0.1f, 0.9f)
                        }
                    }
                } catch (_: Exception) {
                    waveformPoints = FloatArray(100) { i ->
                        (abs(kotlin.math.sin(i * 0.2).toFloat()) * 0.7f + 0.1f).coerceIn(0.1f, 0.9f)
                    }
                }
            }
        } else if (midiLayer != null) {
            waveformPoints = MidiEventScheduler.computeWaveformEnvelope(midiLayer, projectBpm, 100)
        }
    }

    if (showEffectPicker) {
        AudioEffectPicker(
            onEffectSelected = { effectType ->
                val newEffect = EffectModel(
                    id = "audio_effect_${System.currentTimeMillis()}",
                    type = effectType,
                    params = AudioEffectRegistry.getDefaultParamsForEffect(effectType).mapValues { (_, v) -> listOf(Keyframe(0L, v)) }
                )
                pushEffectsUpdate(layer.effects + newEffect)
                showEffectPicker = false
            },
            onDismiss = { showEffectPicker = false }
        )
    }

    val automationTimesMs = remember(layer.effects) {
        layer.effects.flatMap { eff ->
            eff.params.values
                .filter { it.size > 1 }
                .flatten()
                .map { it.timeMs }
        }.distinct().sorted()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (isMidiLocked) {
            Card(
                modifier = Modifier.fillMaxWidth().testTag("midi_effects_locked_banner"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Beats Toggle Required", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text("Activate the Beats toggle to preview and apply effects on MIDI layers.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                    if (onEnableBeats != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(onClick = onEnableBeats) {
                            Text("Enable Beats")
                        }
                    }
                }
            }
        }

        // Track Header & DSP Playback Controls
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                .testTag("audio_rename_layer_button")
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
                                contentDescription = "Rename Audio Layer",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        val displayMs = if (isPlaying) currentPositionMs else effectTime
                        val suffix = if (audioLayer != null && audioLayer.isTempoSynced(beatsEnabled, projectBpm)) {
                            val tag = if (audioLayer.isAcidized) "ACID" else "SYNC"
                            " • $tag ${audioLayer.effectiveSourceBpm().toInt()}→${projectBpm.toInt()} BPM"
                        } else if (midiLayer != null) {
                            " • MIDI @ ${projectBpm.toInt()} BPM"
                        } else ""
                        Text(
                            String.format("DSP Preview • %.2fs / %.2fs%s", displayMs / 1000f, layerDuration / 1000f, suffix),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        enabled = !isMidiLocked,
                        onClick = {
                            if (midiLayer != null) {
                                dspPlayer.togglePlayMidi(midiLayer, projectBpm, beatsEnabled, carrierSources)
                            } else {
                                val playableUri = audioLayer?.uri ?: mediaLayer?.uri
                                if (!playableUri.isNullOrBlank()) {
                                    dspPlayer.togglePlay(
                                        uriString = playableUri,
                                        effects = layer.effects,
                                        volume = effectiveVolume(layer),
                                        carrierSources = carrierSources,
                                        layerStartTimeMs = layer.startTimeMs,
                                        tempoStretchRatio = tempoStretchRatio,
                                        projectBpm = projectBpm,
                                        pitchSemitones = pitchSemitones,
                                        pan = pan,
                                        pitchRegions = pitchRegions,
                                        pitchCorrectionMethod = pitchCorrectionMethod
                                    )
                                }
                            }
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause DSP Preview" else "Play DSP Preview",
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }

                // Waveform Visualizer with Playhead & Automation Keyframe Markers
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val primaryColor = MaterialTheme.colorScheme.primary
                    val cursorColor = MaterialTheme.colorScheme.tertiary
                    val markerColor = MaterialTheme.colorScheme.secondary
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val centerY = h / 2f

                        if (waveformPoints.isEmpty()) {
                            drawLine(
                                color = primaryColor.copy(alpha = 0.5f),
                                start = Offset(0f, centerY),
                                end = Offset(w, centerY),
                                strokeWidth = 3f
                            )
                        } else {
                            val barSpacing = w / waveformPoints.size
                            waveformPoints.forEachIndexed { index, amp ->
                                val x = index * barSpacing + barSpacing / 2f
                                val barHeight = (amp * (h - 14f)).coerceAtLeast(3f)
                                drawLine(
                                    color = primaryColor,
                                    start = Offset(x, centerY - barHeight / 2f),
                                    end = Offset(x, centerY + barHeight / 2f),
                                    strokeWidth = (barSpacing * 0.7f).coerceIn(2f, 6f),
                                    cap = StrokeCap.Round
                                )
                            }
                        }

                        // Keyframe automation markers
                        automationTimesMs.forEach { kfTime ->
                            val frac = (kfTime.toFloat() / layerDuration.toFloat()).coerceIn(0f, 1f)
                            val mx = frac * w
                            drawCircle(
                                color = markerColor,
                                radius = 4.dp.toPx(),
                                center = Offset(mx, h - 5.dp.toPx())
                            )
                        }

                        // Playhead cursor
                        val activeMs = if (isPlaying) currentPositionMs else effectTime
                        val playFrac = (activeMs.toFloat() / layerDuration.toFloat()).coerceIn(0f, 1f)
                        val px = playFrac * w
                        drawLine(
                            color = cursorColor,
                            start = Offset(px, 0f),
                            end = Offset(px, h),
                            strokeWidth = 2.dp.toPx()
                        )
                    }
                }
            }
        }

        // Effects Section Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Audio DSP Effects & Automation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (layer.effects.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            EffectsClipboard.copy(layer.effects)
                            android.widget.Toast.makeText(context, "Copied ${layer.effects.size} audio effect${if (layer.effects.size > 1) "s" else ""}", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("copy_audio_effects_button")
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Effects Stack", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                }
                if (EffectsClipboard.hasEffects()) {
                    IconButton(
                        onClick = {
                            val pasted = EffectsClipboard.paste()
                            if (pasted.isNotEmpty()) {
                                pushEffectsUpdate(layer.effects + pasted)
                                android.widget.Toast.makeText(context, "Pasted ${pasted.size} effect${if (pasted.size > 1) "s" else ""}", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.testTag("paste_audio_effects_button")
                    ) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = "Paste Effects Stack", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                }
                FilledTonalButton(
                    onClick = { showEffectPicker = true },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("add_audio_effect_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Effect", maxLines = 1)
                }
            }
        }

        if (layer.effects.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "No audio effects applied yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Tap 'Add Effect' to add Filters, EQ, Pitch Shift, Reverb, Overdrive & automation keyframes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                    if (EffectsClipboard.hasEffects()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        FilledTonalButton(
                            onClick = {
                                val pasted = EffectsClipboard.paste()
                                if (pasted.isNotEmpty()) {
                                    pushEffectsUpdate(pasted)
                                    android.widget.Toast.makeText(context, "Pasted ${pasted.size} effect${if (pasted.size > 1) "s" else ""}", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.testTag("paste_audio_effects_empty_button")
                        ) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Paste Effects Stack (${EffectsClipboard.copiedEffects?.size ?: 0})")
                        }
                    }
                }
            }
        } else {
            layer.effects.forEach { effect ->
                val displayName = AudioEffectRegistry.getDisplayName(effect.type)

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
                                Text(
                                    text = displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = AudioEffectRegistry.getDescription(effect.type),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        EffectsClipboard.copySingle(effect)
                                        android.widget.Toast.makeText(context, "Copied effect: $displayName", android.widget.Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.testTag("copy_single_audio_effect_${effect.id}")
                                ) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = "Copy Audio Effect",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val newEffects = layer.effects.filter { it.id != effect.id }
                                        pushEffectsUpdate(newEffects)
                                    }
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }

                        if (effect.type == "AutoTune") {
                            AutoTuneControls(
                                effect = effect,
                                effectTime = effectTime,
                                layerStartTimeMs = layer.startTimeMs,
                                onEffectUpdated = { updatedAutoTune ->
                                    val newEffects = layer.effects.map { if (it.id == effect.id) updatedAutoTune else it }
                                    pushEffectsUpdate(newEffects)
                                },
                                onSeek = onSeek
                            )
                        } else if (effect.type == "Vocoder" || effect.type == "BandVocoder") {
                            VocoderControls(
                                layer = layer,
                                effect = effect,
                                effectTime = effectTime,
                                availableLayers = availableLayers,
                                onEffectUpdated = { updatedVocoder ->
                                    val newEffects = layer.effects.map { if (it.id == effect.id) updatedVocoder else it }
                                    pushEffectsUpdate(newEffects)
                                },
                                onSeek = onSeek
                            )
                        } else if (effect.type in setOf("TranceGate", "Tremolo", "Flanger", "ChorusFlanger", "Phaser", "Vibrato")) {
                            MiscEffectControls(
                                effect = effect,
                                effectTime = effectTime,
                                projectBpm = projectBpm,
                                onEffectUpdated = { updatedMisc ->
                                    val newEffects = layer.effects.map { if (it.id == effect.id) updatedMisc else it }
                                    pushEffectsUpdate(newEffects)
                                },
                                onSeek = onSeek
                            )
                        } else {
                            effect.params.forEach { (paramName, kfList) ->
                            val defaultVal = AudioEffectRegistry.getDefaultParamsForEffect(effect.type)[paramName] ?: 0f
                            val paramValue = KeyframeInterpolator.evaluateFloat(kfList, effectTime, defaultVal)
                            val range = AudioEffectRegistry.getParamRange(effect.type, paramName)
                            val minVal = range.start
                            val maxVal = range.endInclusive
                            val isAnimated = kfList.size > 1
                            val activeKf = kfList.firstOrNull { abs(it.timeMs - effectTime) <= 75L }
                            val hasKeyframeAtCursor = activeKf != null
                            var editingKeyframe by remember { mutableStateOf<Keyframe<Float>?>(null) }

                            if (editingKeyframe != null) {
                                SpeedCurveGraphEditorDialog(
                                    curve = editingKeyframe!!.curve,
                                    onCurveSelected = { newCurve ->
                                        val updatedKfs = updateKeyframeCurve(kfList, editingKeyframe!!.timeMs, newCurve)
                                        val newMap = effect.params.toMutableMap()
                                        newMap[paramName] = updatedKfs
                                        val updatedEffect = effect.copy(params = newMap)
                                        val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                        pushEffectsUpdate(newEffects)
                                        editingKeyframe = null
                                    },
                                    onDismiss = { editingKeyframe = null }
                                )
                            }

                            val isStereoDelayTiming = effect.type == "StereoDelay" && paramName == "Timing"
                            val timingIdx = if (isStereoDelayTiming) nearestStereoDelayTimingIndex(paramValue) else 0
                            val timingEntry = if (isStereoDelayTiming) STEREO_DELAY_TIMINGS[timingIdx] else null
                            val delayMsAtBpm = if (isStereoDelayTiming) {
                                ((60_000f / projectBpm.coerceAtLeast(20f)) * paramValue).roundToInt()
                            } else 0

                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(paramName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                        if (isStereoDelayTiming) {
                                            Text(
                                                text = "Synced to ${projectBpm.roundToInt()} BPM",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (timingEntry != null) {
                                            Text(
                                                text = "${timingEntry.second} • $delayMsAtBpm ms",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        } else {
                                            TypeableValueChip(
                                                value = paramValue.coerceIn(minVal, maxVal),
                                                label = paramName,
                                                range = minVal..maxVal,
                                                formattedText = String.format("%.2f", paramValue),
                                                onValueCommitted = { newVal ->
                                                    val updatedKf = updateEffectPropertyVal(kfList, effectTime, newVal, isAnimated)
                                                    val newMap = effect.params.toMutableMap()
                                                    newMap[paramName] = updatedKf
                                                    val updatedEffect = effect.copy(params = newMap)
                                                    val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                                    pushEffectsUpdate(newEffects)
                                                }
                                            )
                                        }
                                        if (hasKeyframeAtCursor) {
                                            IconButton(
                                                onClick = { editingKeyframe = activeKf },
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .testTag("audio_param_curve_$paramName")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Timeline,
                                                    contentDescription = "Edit automation curve for $paramName",
                                                    tint = MaterialTheme.colorScheme.secondary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                val updatedKfs = toggleKeyframe(kfList, effectTime, paramValue)
                                                val newMap = effect.params.toMutableMap()
                                                newMap[paramName] = updatedKfs
                                                val updatedEffect = effect.copy(params = newMap)
                                                val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                                pushEffectsUpdate(newEffects)
                                            },
                                            modifier = Modifier.size(32.dp).testTag("audio_param_kf_$paramName")
                                        ) {
                                            Icon(
                                                imageVector = if (hasKeyframeAtCursor) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                                contentDescription = "Toggle keyframe for $paramName",
                                                tint = when {
                                                    isAnimated && hasKeyframeAtCursor -> MaterialTheme.colorScheme.primary
                                                    isAnimated -> MaterialTheme.colorScheme.secondary
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                                },
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                if (isStereoDelayTiming) {
                                    val view = LocalView.current
                                    val haptic = LocalHapticFeedback.current
                                    var hasTimingChanged by remember(effect.id, paramName) { mutableStateOf(false) }
                                    Slider(
                                        value = timingIdx.toFloat(),
                                        onValueChange = { rawIdx ->
                                            val snappedIdx = rawIdx.roundToInt().coerceIn(0, STEREO_DELAY_TIMINGS.lastIndex)
                                            if (snappedIdx != timingIdx) {
                                                hasTimingChanged = true
                                                performSnapHaptic(view, haptic, isMajorSnap = true)
                                            }
                                            val newBeatVal = STEREO_DELAY_TIMINGS[snappedIdx].first
                                            val updatedKf = updateEffectPropertyVal(kfList, effectTime, newBeatVal, isAnimated)
                                            val newMap = effect.params.toMutableMap()
                                            newMap[paramName] = updatedKf
                                            val updatedEffect = effect.copy(params = newMap)
                                            val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                            pushEffectsUpdate(newEffects)
                                        },
                                        onValueChangeFinished = {
                                            if (hasTimingChanged) {
                                                hasTimingChanged = false
                                                performSliderEndHaptic(view, haptic)
                                            }
                                        },
                                        valueRange = 0f..STEREO_DELAY_TIMINGS.lastIndex.toFloat(),
                                        steps = STEREO_DELAY_TIMINGS.size - 2,
                                        modifier = Modifier.height(32.dp).testTag("audio_param_slider_$paramName")
                                    )
                                } else {
                                    SnappingSlider(
                                        value = paramValue.coerceIn(minVal, maxVal),
                                        onValueChange = { newVal ->
                                            val updatedKf = updateEffectPropertyVal(kfList, effectTime, newVal, isAnimated)
                                            val newMap = effect.params.toMutableMap()
                                            newMap[paramName] = updatedKf
                                            val updatedEffect = effect.copy(params = newMap)
                                            val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                            pushEffectsUpdate(newEffects)
                                        },
                                        valueRange = minVal..maxVal,
                                        paramName = paramName,
                                        snapToInt = paramName == "Semitones" || paramName == "PitchShift",
                                        modifier = Modifier.height(32.dp).testTag("audio_param_slider_$paramName")
                                    )
                                }

                                // Automation Keyframe Timestamp Chips
                                if (kfList.size > 1) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        kfList.sortedBy { it.timeMs }.forEach { kf ->
                                            val isCur = abs(kf.timeMs - effectTime) <= 75L
                                            Surface(
                                                color = if (isCur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                                shape = CircleShape,
                                                modifier = Modifier.clickable {
                                                    onSeek?.invoke(layer.startTimeMs + kf.timeMs)
                                                    editingKeyframe = kf
                                                }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Text(
                                                        text = String.format("%.2fs", kf.timeMs / 1000f),
                                                        fontSize = 10.sp,
                                                        fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Icon(
                                                        imageVector = Icons.Filled.Close,
                                                        contentDescription = "Delete keyframe",
                                                        tint = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier
                                                            .size(12.dp)
                                                            .clickable {
                                                                val trimmed = deleteKeyframe(kfList, kf.timeMs)
                                                                val newMap = effect.params.toMutableMap()
                                                                newMap[paramName] = trimmed
                                                                val updatedEffect = effect.copy(params = newMap)
                                                                val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                                                pushEffectsUpdate(newEffects)
                                                            }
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
                }
            }
        }
    }
}


