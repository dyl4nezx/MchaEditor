package com.dylnezx.matcha.animator.ui.editor.audio

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.engine.audio.DrumPadEngine
import com.dylnezx.matcha.animator.engine.audio.DrumPadKit
import com.dylnezx.matcha.animator.engine.audio.DrumPadParams
import com.dylnezx.matcha.animator.engine.audio.DrumPadSampleBank
import com.dylnezx.matcha.animator.engine.audio.DrumPadSpec
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

private fun drumEvent(midiNote: Int, startBeat: Float, durationBeats: Float, velocity: Float): MidiNoteEvent =
    MidiNoteEvent(
        id = "dp_${UUID.randomUUID().toString().take(8)}",
        midiNote = midiNote,
        startBeat = startBeat,
        durationBeats = durationBeats,
        velocity = velocity
    )

private data class DrumGroovePreset(
    val id: String,
    val label: String,
    val suggestedKit: DrumPadKit?,
    val notes: () -> List<MidiNoteEvent>
)

private val DRUM_GROOVE_PRESETS: List<DrumGroovePreset> = listOf(
    DrumGroovePreset(
        id = "house",
        label = "Four-on-Floor",
        suggestedKit = DrumPadKit.BOUNCE,
        notes = {
            val out = mutableListOf<MidiNoteEvent>()
            listOf(0f, 1f, 2f, 3f).forEach { b ->
                out.add(drumEvent(midiNote = 36, startBeat = b, durationBeats = 0.25f, velocity = 0.96f))
            }
            listOf(1f, 3f).forEach { b ->
                out.add(drumEvent(midiNote = 38, startBeat = b, durationBeats = 0.25f, velocity = 0.90f))
                out.add(drumEvent(midiNote = 39, startBeat = b, durationBeats = 0.20f, velocity = 0.72f))
            }
            listOf(0.5f, 1.5f, 2.5f, 3.5f).forEach { b ->
                out.add(drumEvent(midiNote = 46, startBeat = b, durationBeats = 0.35f, velocity = 0.70f))
            }
            listOf(0f, 1f, 2f, 3f).forEach { b ->
                out.add(drumEvent(midiNote = 42, startBeat = b, durationBeats = 0.15f, velocity = 0.62f))
            }
            out
        }
    ),
    DrumGroovePreset(
        id = "trap",
        label = "Trap",
        suggestedKit = DrumPadKit.HARD_TRAP,
        notes = {
            val out = mutableListOf<MidiNoteEvent>()
            listOf(0f to 1.0f, 1.5f to 0.88f, 2.75f to 0.95f).forEach { (b, v) ->
                out.add(drumEvent(midiNote = 36, startBeat = b, durationBeats = 0.35f, velocity = v))
            }
            out.add(drumEvent(midiNote = 45, startBeat = 0f, durationBeats = 0.75f, velocity = 0.78f))
            out.add(drumEvent(midiNote = 45, startBeat = 2.75f, durationBeats = 0.5f, velocity = 0.74f))
            listOf(1f, 3f).forEach { b ->
                out.add(drumEvent(midiNote = 39, startBeat = b, durationBeats = 0.25f, velocity = 0.92f))
            }
            out.add(drumEvent(midiNote = 38, startBeat = 3.5f, durationBeats = 0.20f, velocity = 0.58f))
            val hatBeats = listOf(0f, 0.5f, 1f, 1.5f, 2f, 2.25f, 2.5f, 2.75f, 3f, 3.33f, 3.66f)
            hatBeats.forEachIndexed { idx, b ->
                val v = if (idx % 2 == 0) 0.78f else 0.52f
                out.add(drumEvent(midiNote = 42, startBeat = b, durationBeats = 0.12f, velocity = v))
            }
            out.add(drumEvent(midiNote = 46, startBeat = 3.75f, durationBeats = 0.22f, velocity = 0.72f))
            out
        }
    ),
    DrumGroovePreset(
        id = "lofi",
        label = "Lo-Fi",
        suggestedKit = DrumPadKit.SOULFUL_VINTAGE,
        notes = {
            val out = mutableListOf<MidiNoteEvent>()
            listOf(0f to 0.90f, 1.75f to 0.68f, 2.5f to 0.85f).forEach { (b, v) ->
                out.add(drumEvent(midiNote = 36, startBeat = b, durationBeats = 0.30f, velocity = v))
            }
            listOf(1.02f, 3.02f).forEach { b ->
                out.add(drumEvent(midiNote = 38, startBeat = b, durationBeats = 0.25f, velocity = 0.82f))
            }
            listOf(0f, 0.55f, 1f, 1.55f, 2f, 2.55f, 3f, 3.55f).forEachIndexed { i, b ->
                out.add(drumEvent(midiNote = 42, startBeat = b, durationBeats = 0.18f, velocity = if (i % 2 == 0) 0.64f else 0.44f))
            }
            out.add(drumEvent(midiNote = 37, startBeat = 2.25f, durationBeats = 0.15f, velocity = 0.56f))
            out
        }
    ),
    DrumGroovePreset(
        id = "breakbeat",
        label = "Breakbeat",
        suggestedKit = DrumPadKit.BOUNCE,
        notes = {
            val out = mutableListOf<MidiNoteEvent>()
            listOf(0f, 1.75f, 2.5f).forEach { b ->
                out.add(drumEvent(midiNote = 36, startBeat = b, durationBeats = 0.25f, velocity = 0.96f))
            }
            listOf(1f, 3f).forEach { b ->
                out.add(drumEvent(midiNote = 38, startBeat = b, durationBeats = 0.25f, velocity = 0.92f))
            }
            out.add(drumEvent(midiNote = 38, startBeat = 2.25f, durationBeats = 0.15f, velocity = 0.46f))
            out.add(drumEvent(midiNote = 38, startBeat = 3.75f, durationBeats = 0.15f, velocity = 0.54f))
            listOf(0f, 0.5f, 1f, 1.5f, 2f, 2.5f, 3f).forEach { b ->
                out.add(drumEvent(midiNote = 42, startBeat = b, durationBeats = 0.15f, velocity = 0.68f))
            }
            out.add(drumEvent(midiNote = 46, startBeat = 3.5f, durationBeats = 0.35f, velocity = 0.74f))
            out.add(drumEvent(midiNote = 45, startBeat = 3.25f, durationBeats = 0.22f, velocity = 0.72f))
            out
        }
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DrumPadPanel(
    layer: MidiNoteLayer,
    @Suppress("UNUSED_PARAMETER") projectBpm: Float,
    onLayerUpdated: (MidiNoteLayer) -> Unit
) {
    val activeKit = DrumPadKit.fromId(layer.drumKit)
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var selectedPad by remember { mutableIntStateOf(0) }
    var lastHitPad by remember { mutableIntStateOf(-1) }
    var hitPulseToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(context, activeKit) {
        withContext(Dispatchers.IO) {
            DrumPadSampleBank.preloadKit(context, activeKit)
        }
    }

    LaunchedEffect(hitPulseToken) {
        if (hitPulseToken > 0) {
            delay(130L)
            lastHitPad = -1
        }
    }

    val safeGains = remember(layer.drumPadGains) {
        List(DrumPadEngine.PAD_COUNT) { idx -> layer.drumPadGains.getOrElse(idx) { 0.85f }.coerceIn(0f, 1f) }
    }
    val safePitches = remember(layer.drumPadPitches) {
        List(DrumPadEngine.PAD_COUNT) { idx -> layer.drumPadPitches.getOrElse(idx) { 0.50f }.coerceIn(0f, 1f) }
    }
    val safeMutes = remember(layer.drumPadMutes) {
        List(DrumPadEngine.PAD_COUNT) { idx -> layer.drumPadMutes.getOrElse(idx) { false } }
    }
    val safeSamples = remember(layer.drumPadSamples) {
        List(DrumPadEngine.PAD_COUNT) { idx -> layer.drumPadSamples.getOrElse(idx) { 0 }.coerceAtLeast(0) }
    }

    fun triggerPad(padIndex: Int, layerOverride: MidiNoteLayer = layer) {
        selectedPad = padIndex
        lastHitPad = padIndex
        hitPulseToken++
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val params = DrumPadParams.fromLayer(layerOverride)
        val targetKit = DrumPadKit.fromId(layerOverride.drumKit)
        val pcm = DrumPadEngine.synthesizeOneShot(
            kit = targetKit,
            padIndex = padIndex,
            params = params,
            velocity = 0.94f,
            context = context
        )
        DrumPadEngine.playAudition(pcm)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.GridView,
                        contentDescription = "DrumPad",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "DrumPad",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${activeKit.label} · ${activeKit.subtitle}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Kit selector
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Drum Kit",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "CC0 · Boochi44/free-drum-samples",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    fontSize = 9.sp
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                DrumPadKit.entries.forEach { kit ->
                    val isSelected = kit == activeKit
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            val updated = layer.copy(drumKit = kit.name)
                            onLayerUpdated(updated)
                            val params = DrumPadParams.fromLayer(updated)
                            val preview = DrumPadEngine.synthesizeOneShot(
                                kit = kit,
                                padIndex = selectedPad,
                                params = params,
                                velocity = 0.90f,
                                context = context
                            )
                            DrumPadEngine.playAudition(preview)
                        },
                        label = { Text(kit.label, fontSize = 11.sp, maxLines = 1) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("drumpad_kit_${kit.name.lowercase()}")
                    )
                }
            }
        }

        // 2x4 Velocity Pad Grid
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (rowIdx in 0 until 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (colIdx in 0 until 4) {
                        val padIdx = rowIdx * 4 + colIdx
                        val spec = DrumPadEngine.PADS[padIdx]
                        DrumPadTile(
                            spec = spec,
                            gain = safeGains[padIdx],
                            isMuted = safeMutes[padIdx],
                            isSelected = selectedPad == padIdx,
                            isFlashing = lastHitPad == padIdx,
                            onClick = { triggerPad(padIdx) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Groove Pattern Presets
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Quick Groove Patterns (1 Bar)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                DRUM_GROOVE_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = false,
                        onClick = {
                            val updatedKit = preset.suggestedKit?.name ?: layer.drumKit
                            onLayerUpdated(
                                layer.copy(
                                    drumKit = updatedKit,
                                    notes = preset.notes(),
                                    loopEnabled = true,
                                    loopLengthBeats = 4f
                                )
                            )
                        },
                        label = { Text(preset.label, fontSize = 11.sp, maxLines = 1) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("drumpad_pattern_${preset.id}")
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = { onLayerUpdated(layer.copy(notes = emptyList())) },
                    label = { Text("Clear", fontSize = 11.sp, maxLines = 1) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.ClearAll,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("drumpad_pattern_clear")
                )
            }
        }

        // Selected Pad Editor Card
        val spec = DrumPadEngine.PADS[selectedPad.coerceIn(0, DrumPadEngine.PAD_COUNT - 1)]
        val padGain = safeGains[selectedPad]
        val padPitch = safePitches[selectedPad]
        val padMuted = safeMutes[selectedPad]
        val padSemis = ((padPitch - 0.5f) * 24f).roundToInt()
        val sampleOptions = DrumPadSampleBank.samplesForPad(activeKit, selectedPad)
        val activeSampleIdx = safeSamples[selectedPad].coerceIn(0, (sampleOptions.size - 1).coerceAtLeast(0))
        val activeSampleRef = sampleOptions.getOrNull(activeSampleIdx)

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pad ${selectedPad + 1} · ${spec.name} (${spec.noteLabel})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val padSub = buildString {
                            if (activeSampleRef != null) append(activeSampleRef.label)
                            if (spec.chokeGroup == 1) {
                                if (isNotEmpty()) append(" · ")
                                append("Hi-hat choke")
                            }
                        }
                        if (padSub.isNotEmpty()) {
                            Text(
                                text = padSub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    FilterChip(
                        selected = padMuted,
                        onClick = {
                            val next = safeMutes.toMutableList()
                            next[selectedPad] = !padMuted
                            onLayerUpdated(layer.copy(drumPadMutes = next))
                        },
                        label = { Text(if (padMuted) "Muted" else "Mute", fontSize = 11.sp) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (padMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("drumpad_pad_mute")
                    )
                }

                if (sampleOptions.size > 1) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        sampleOptions.forEachIndexed { sIdx, sRef ->
                            FilterChip(
                                selected = activeSampleIdx == sIdx,
                                onClick = {
                                    val next = safeSamples.toMutableList()
                                    next[selectedPad] = sIdx
                                    val updated = layer.copy(drumPadSamples = next)
                                    onLayerUpdated(updated)
                                    triggerPad(selectedPad, updated)
                                },
                                label = { Text(sRef.label, fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("drumpad_sample_$sIdx")
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { triggerPad(selectedPad) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("drumpad_pad_audition")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Audition", fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            val loopLen = if (layer.loopEnabled) layer.loopLengthBeats.coerceAtLeast(1f) else 4f
                            val existingForPad = layer.notes.filter { it.midiNote == spec.midiNote }
                            val nextBeat = if (existingForPad.isEmpty()) {
                                0f
                            } else {
                                ((existingForPad.maxOf { it.startBeat } + 0.5f) % loopLen)
                            }
                            val snapped = ((nextBeat * 4f).roundToInt() / 4f).coerceIn(0f, (loopLen - 0.125f).coerceAtLeast(0f))
                            val newNote = drumEvent(
                                midiNote = spec.midiNote,
                                startBeat = snapped,
                                durationBeats = 0.25f,
                                velocity = 0.90f
                            )
                            onLayerUpdated(layer.copy(notes = layer.notes + newNote))
                            triggerPad(selectedPad)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("drumpad_pad_add_note")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Drop Beat", fontSize = 12.sp, maxLines = 1)
                    }
                }

                DrumPadSliderRow(
                    label = "Pad Level",
                    value = padGain,
                    valueText = "${(padGain * 100f).roundToInt()}%",
                    testTag = "drumpad_pad_gain",
                    onValueChange = { v ->
                        val next = safeGains.toMutableList()
                        next[selectedPad] = v
                        onLayerUpdated(layer.copy(drumPadGains = next))
                    }
                )
                DrumPadSliderRow(
                    label = "Pad Tune",
                    value = padPitch,
                    valueText = if (padSemis > 0) "+$padSemis st" else "$padSemis st",
                    testTag = "drumpad_pad_pitch",
                    onValueChange = { v ->
                        val next = safePitches.toMutableList()
                        next[selectedPad] = v
                        onLayerUpdated(layer.copy(drumPadPitches = next))
                    }
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        // Global Kit Controls
        Text(
            text = "Kit Controls",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        val kitSemis = ((layer.drumPitch - 0.5f) * 24f).roundToInt()
        DrumPadSliderRow(
            label = "Kit Pitch",
            value = layer.drumPitch,
            valueText = if (kitSemis > 0) "+$kitSemis st" else "$kitSemis st",
            testTag = "drumpad_param_pitch",
            onValueChange = { onLayerUpdated(layer.copy(drumPitch = it)) }
        )
        val decayText = if (layer.drumDecay >= 0.92f) {
            "Full"
        } else {
            "${((layer.drumDecay.coerceIn(0f, 0.92f) / 0.92f) * 100f).roundToInt()}%"
        }
        DrumPadSliderRow(
            label = "Decay",
            value = layer.drumDecay,
            valueText = decayText,
            testTag = "drumpad_param_decay",
            onValueChange = { onLayerUpdated(layer.copy(drumDecay = it)) }
        )
        DrumPadSliderRow(
            label = "Tone",
            value = layer.drumTone,
            valueText = "${(layer.drumTone * 100f).roundToInt()}%",
            testTag = "drumpad_param_tone",
            onValueChange = { onLayerUpdated(layer.copy(drumTone = it)) }
        )
        DrumPadSliderRow(
            label = "Drive",
            value = layer.drumDrive,
            valueText = "${(layer.drumDrive * 100f).roundToInt()}%",
            testTag = "drumpad_param_drive",
            onValueChange = { onLayerUpdated(layer.copy(drumDrive = it)) }
        )
        DrumPadSliderRow(
            label = "Volume",
            value = layer.drumVolume,
            valueText = "${(layer.drumVolume * 100f).roundToInt()}%",
            testTag = "drumpad_param_volume",
            onValueChange = { onLayerUpdated(layer.copy(drumVolume = it)) }
        )
    }
}

@Composable
private fun DrumPadTile(
    spec: DrumPadSpec,
    gain: Float,
    isMuted: Boolean,
    isSelected: Boolean,
    isFlashing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scale by animateFloatAsState(
        targetValue = if (isFlashing) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "pad_scale_${spec.index}"
    )
    val accentColor: Color = when (spec.index) {
        0, 1 -> MaterialTheme.colorScheme.primary
        2, 7 -> MaterialTheme.colorScheme.tertiary
        3, 4 -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }
    val containerBase = when {
        isFlashing -> accentColor.copy(alpha = 0.34f)
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        isMuted -> MaterialTheme.colorScheme.surfaceContainerLowest
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val animatedContainer by animateColorAsState(
        targetValue = containerBase,
        label = "pad_color_${spec.index}"
    )
    val borderColor = when {
        isFlashing -> accentColor
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = animatedContainer,
        border = BorderStroke(if (isSelected || isFlashing) 2.dp else 1.dp, borderColor),
        tonalElevation = if (isSelected) 3.dp else 1.dp,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(84.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics {
                contentDescription = "${spec.name} pad ${spec.index + 1}, ${spec.noteLabel}" +
                    if (isMuted) ", muted" else ""
            }
            .testTag("drumpad_pad_${spec.index}")
    ) {
        Box(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(
                            accentColor.copy(alpha = if (isFlashing) 0.22f else 0.08f),
                            Color.Transparent
                        )
                    )
                )
                .padding(horizontal = 8.dp, vertical = 7.dp)
        ) {
            Column(
                modifier = Modifier.matchParentSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${spec.index + 1}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (spec.chokeGroup == 1) {
                            Text(
                                text = "CH",
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isMuted -> MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                                        isFlashing || isSelected -> accentColor
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    }
                                )
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = spec.shortName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isMuted) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = spec.noteLabel,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isMuted) {
                            Text(
                                text = "M",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    // Subtle level bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (isMuted) 0f else gain.coerceIn(0f, 1f))
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(accentColor)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrumPadSliderRow(
    label: String,
    value: Float,
    valueText: String,
    testTag: String,
    onValueChange: (Float) -> Unit
) {
    val clamped = value.coerceIn(0f, 1f)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(valueText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        SnappingSlider(
            value = clamped,
            onValueChange = onValueChange,
            valueRange = 0f..1f,
            paramName = label,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }
}
