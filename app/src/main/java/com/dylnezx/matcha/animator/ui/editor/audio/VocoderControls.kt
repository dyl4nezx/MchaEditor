package com.dylnezx.matcha.animator.ui.editor.audio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.updateEffectPropertyVal
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusFilled
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusOutlined
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.keyframe.SpeedCurveGraphEditorDialog
import com.dylnezx.matcha.animator.ui.editor.transform.deleteKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.toggleKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.updateKeyframeCurve
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val WHITE_NOTE_INDICES = listOf(0, 2, 4, 5, 7, 9, 11)
private val BLACK_NOTE_POSITIONS = listOf(
    1 to 0.72f,  // C#
    3 to 1.78f,  // D#
    6 to 3.70f,  // F#
    8 to 4.75f,  // G#
    10 to 5.80f  // A#
)
private val WAVE_NAMES = listOf("Saw", "Sq", "Triangle", "Noise")

@Composable
fun VocoderControls(
    layer: Layer,
    effect: EffectModel,
    effectTime: Long,
    availableLayers: List<Layer>,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val defaults = remember(effect.type) { AudioEffectRegistry.getDefaultParamsForEffect(effect.type) }

    fun evalParam(name: String, fallback: Float): Float {
        val list = effect.params[name]
        return if (list != null && list.isNotEmpty()) {
            KeyframeInterpolator.evaluateFloat(list, effectTime, fallback)
        } else {
            defaults[name] ?: fallback
        }
    }

    fun updateNumericParam(name: String, newValue: Float) {
        val kfList = effect.params[name] ?: listOf(Keyframe(0L, defaults[name] ?: newValue))
        val isAnimated = kfList.size > 1
        val updated = updateEffectPropertyVal(kfList, effectTime, newValue, isAnimated)
        val newMap = effect.params.toMutableMap()
        newMap[name] = updated
        onEffectUpdated(effect.copy(params = newMap))
    }

    val carrierMode = evalParam("CarrierMode", 0f).roundToInt().coerceIn(0, 1)
    val waveform = evalParam("Waveform", 0f).roundToInt().coerceIn(0, 3)
    val octave = evalParam("Octave", 3f).roundToInt().coerceIn(1, 6)
    val singleNote = evalParam("Note", 0f).roundToInt().coerceIn(0, 11)

    val parsedNotes = remember(effect.stringParams["OscNotes"], singleNote) {
        val raw = effect.stringParams["OscNotes"]
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it in 0..11 }
            ?.distinct()
        if (raw != null && raw.isNotEmpty()) raw else listOf(singleNote)
    }

    var isChordMode by remember(effect.id) { mutableStateOf(parsedNotes.size > 1) }
    var showCarrierLayerSheet by remember { mutableStateOf(false) }

    val candidateCarriers = remember(availableLayers, layer.id) {
        availableLayers.filter { candidate ->
            candidate.id != layer.id && when (candidate) {
                is AudioLayer -> candidate.uri.isNotBlank()
                is MediaLayer -> candidate.uri.isNotBlank()
                else -> false
            }
        }
    }
    val selectedCarrierId = effect.stringParams["CarrierLayerId"].orEmpty()
    val selectedCarrierLayer = remember(candidateCarriers, selectedCarrierId) {
        candidateCarriers.firstOrNull { it.id == selectedCarrierId }
    }

    if (showCarrierLayerSheet) {
        CarrierLayerPickerSheet(
            carriers = candidateCarriers,
            selectedCarrierId = selectedCarrierId,
            onSelected = { chosen ->
                val newStr = effect.stringParams.toMutableMap()
                newStr["CarrierLayerId"] = chosen.id
                onEffectUpdated(effect.copy(stringParams = newStr))
                showCarrierLayerSheet = false
            },
            onDismiss = { showCarrierLayerSheet = false }
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Modulator role indicator
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Modulator: ${layer.name}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Carrier Mode Switcher (Oscillator vs Audio Layer)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Carrier Mode",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isOsc = carrierMode == 0
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isOsc) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isOsc) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { updateNumericParam("CarrierMode", 0f) }
                        .testTag("vocoder_carrier_mode_osc")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Piano,
                            contentDescription = null,
                            tint = if (isOsc) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Oscillator",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isOsc) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                val isAudioCarrier = carrierMode == 1
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isAudioCarrier) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isAudioCarrier) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            // Auto-select first other audio layer if none chosen yet
                            val nextStr = effect.stringParams.toMutableMap()
                            if (selectedCarrierId.isBlank() && candidateCarriers.isNotEmpty()) {
                                nextStr["CarrierLayerId"] = candidateCarriers.first().id
                            }
                            val kfList = effect.params["CarrierMode"] ?: listOf(Keyframe(0L, 0f))
                            val updated = updateEffectPropertyVal(kfList, effectTime, 1f, kfList.size > 1)
                            val newMap = effect.params.toMutableMap()
                            newMap["CarrierMode"] = updated
                            onEffectUpdated(effect.copy(params = newMap, stringParams = nextStr))
                        }
                        .testTag("vocoder_carrier_mode_audio")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Layers,
                            contentDescription = null,
                            tint = if (isAudioCarrier) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Audio Layer",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isAudioCarrier) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        if (carrierMode == 0) {
            // 4 Oscillator Waveforms: Saw, Square, Triangle, Noise
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Oscillator Waveform",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WAVE_NAMES.forEachIndexed { idx, waveLabel ->
                        val selected = waveform == idx
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { updateNumericParam("Waveform", idx.toFloat()) }
                                .testTag("vocoder_wave_${waveLabel.lowercase()}")
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val strokeColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                Canvas(modifier = Modifier.size(width = 28.dp, height = 14.dp)) {
                                    val w = size.width
                                    val h = size.height
                                    val path = Path()
                                    when (idx) {
                                        0 -> { // Saw
                                            path.moveTo(0f, h * 0.85f)
                                            path.lineTo(w * 0.48f, h * 0.15f)
                                            path.lineTo(w * 0.48f, h * 0.85f)
                                            path.lineTo(w, h * 0.15f)
                                        }
                                        1 -> { // Square
                                            path.moveTo(0f, h * 0.85f)
                                            path.lineTo(0f, h * 0.15f)
                                            path.lineTo(w * 0.5f, h * 0.15f)
                                            path.lineTo(w * 0.5f, h * 0.85f)
                                            path.lineTo(w, h * 0.85f)
                                            path.lineTo(w, h * 0.15f)
                                        }
                                        2 -> { // Triangle
                                            path.moveTo(0f, h * 0.85f)
                                            path.lineTo(w * 0.25f, h * 0.15f)
                                            path.lineTo(w * 0.5f, h * 0.85f)
                                            path.lineTo(w * 0.75f, h * 0.15f)
                                            path.lineTo(w, h * 0.85f)
                                        }
                                        else -> { // Noise
                                            val pts = floatArrayOf(0.5f, 0.1f, 0.9f, 0.2f, 0.75f, 0.15f, 0.88f, 0.3f, 0.55f)
                                            path.moveTo(0f, h * pts[0])
                                            for (p in 1 until pts.size) {
                                                path.lineTo(w * p / (pts.size - 1), h * pts[p])
                                            }
                                        }
                                    }
                                    drawPath(
                                        path = path,
                                        color = strokeColor,
                                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                    )
                                }
                                Text(
                                    text = waveLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // Octave Slider
            VocoderParamSliderRow(
                layer = layer,
                effect = effect,
                paramName = "Octave",
                label = "Octave",
                valueText = "Oct $octave",
                effectTime = effectTime,
                valueRange = 1f..6f,
                steps = 4,
                snapToInt = true,
                onEffectUpdated = onEffectUpdated,
                onSeek = onSeek,
                sliderTestTag = "vocoder_octave_slider"
            )

            // 12-Note Piano Keyboard
            val noteKfList = effect.params["Note"] ?: listOf(Keyframe(0L, singleNote.toFloat()))
            val isNoteAnimated = noteKfList.size > 1
            val activeNoteKf = noteKfList.firstOrNull { abs(it.timeMs - effectTime) <= 75L }
            var editingNoteKf by remember { mutableStateOf<Keyframe<Float>?>(null) }

            if (editingNoteKf != null) {
                SpeedCurveGraphEditorDialog(
                    curve = editingNoteKf!!.curve,
                    onCurveSelected = { newCurve ->
                        val updatedKfs = updateKeyframeCurve(noteKfList, editingNoteKf!!.timeMs, newCurve)
                        val newMap = effect.params.toMutableMap()
                        newMap["Note"] = updatedKfs
                        onEffectUpdated(effect.copy(params = newMap))
                        editingNoteKf = null
                    },
                    onDismiss = { editingNoteKf = null }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val activeDisplayNotes = if (isChordMode) parsedNotes else listOf(singleNote)
                val noteSummary = activeDisplayNotes.joinToString(" + ") { "${NOTE_NAMES[it]}$octave" }
                val primaryMidi = (octave + 1) * 12 + activeDisplayNotes.first()
                val primaryHz = 440.0 * 2.0.pow((primaryMidi - 69) / 12.0)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "12-Note Keyboard ($noteSummary)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = String.format("%.1f Hz base", primaryHz),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = isChordMode,
                            onClick = {
                                val nextChord = !isChordMode
                                isChordMode = nextChord
                                if (!nextChord) {
                                    // Collapse chord down to primary single note
                                    val firstNote = parsedNotes.firstOrNull() ?: singleNote
                                    val newStr = effect.stringParams.toMutableMap()
                                    newStr["OscNotes"] = firstNote.toString()
                                    val updatedNoteKfs = updateEffectPropertyVal(noteKfList, effectTime, firstNote.toFloat(), isNoteAnimated)
                                    val newMap = effect.params.toMutableMap()
                                    newMap["Note"] = updatedNoteKfs
                                    onEffectUpdated(effect.copy(params = newMap, stringParams = newStr))
                                }
                            },
                            label = { Text("Chord", fontSize = 11.sp) },
                            modifier = Modifier.testTag("vocoder_chord_toggle")
                        )
                        if (activeNoteKf != null) {
                            IconButton(
                                onClick = { editingNoteKf = activeNoteKf },
                                modifier = Modifier.size(32.dp).testTag("audio_param_curve_Note")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Timeline,
                                    contentDescription = "Edit automation curve for Note",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                val updatedKfs = toggleKeyframe(noteKfList, effectTime, singleNote.toFloat())
                                val newMap = effect.params.toMutableMap()
                                newMap["Note"] = updatedKfs
                                onEffectUpdated(effect.copy(params = newMap))
                            },
                            modifier = Modifier.size(32.dp).testTag("audio_param_kf_Note")
                        ) {
                            Icon(
                                imageVector = if (activeNoteKf != null) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                contentDescription = "Toggle keyframe for Note",
                                tint = when {
                                    isNoteAnimated && activeNoteKf != null -> MaterialTheme.colorScheme.primary
                                    isNoteAnimated -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // 12-note Piano Layout
                TwelveNoteKeyboard(
                    activeNotes = activeDisplayNotes.toSet(),
                    onKeyPressed = { pressedIdx ->
                        if (isChordMode) {
                            val currentSet = parsedNotes.toMutableSet()
                            if (currentSet.contains(pressedIdx)) {
                                if (currentSet.size > 1) currentSet.remove(pressedIdx)
                            } else {
                                currentSet.add(pressedIdx)
                            }
                            val sorted = currentSet.sorted()
                            val newStr = effect.stringParams.toMutableMap()
                            newStr["OscNotes"] = sorted.joinToString(",")
                            val updatedNoteKfs = updateEffectPropertyVal(noteKfList, effectTime, sorted.first().toFloat(), isNoteAnimated)
                            val newMap = effect.params.toMutableMap()
                            newMap["Note"] = updatedNoteKfs
                            onEffectUpdated(effect.copy(params = newMap, stringParams = newStr))
                        } else {
                            val newStr = effect.stringParams.toMutableMap()
                            newStr["OscNotes"] = pressedIdx.toString()
                            val updatedNoteKfs = updateEffectPropertyVal(noteKfList, effectTime, pressedIdx.toFloat(), isNoteAnimated)
                            val newMap = effect.params.toMutableMap()
                            newMap["Note"] = updatedNoteKfs
                            onEffectUpdated(effect.copy(params = newMap, stringParams = newStr))
                        }
                    }
                )

                if (noteKfList.size > 1) {
                    KeyframeChipRow(
                        kfList = noteKfList,
                        effectTime = effectTime,
                        layerStartTimeMs = layer.startTimeMs,
                        onSelectKf = { kf ->
                            onSeek?.invoke(layer.startTimeMs + kf.timeMs)
                            editingNoteKf = kf
                        },
                        onDeleteKf = { kf ->
                            val trimmed = deleteKeyframe(noteKfList, kf.timeMs)
                            val newMap = effect.params.toMutableMap()
                            newMap["Note"] = trimmed
                            onEffectUpdated(effect.copy(params = newMap))
                        }
                    )
                }
            }
        } else {
            // Audio Layer Carrier Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Carrier Audio Layer",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (candidateCarriers.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No other audio layers in this scene. Add another audio layer to use it as a carrier.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showCarrierLayerSheet = true }
                            .testTag("vocoder_select_carrier_layer")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Layers,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = selectedCarrierLayer?.name ?: "Select Carrier Audio Layer",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = if (selectedCarrierLayer != null) {
                                        val kind = if (selectedCarrierLayer is AudioLayer) "Audio" else "Video Audio"
                                        String.format("%s • %.1fs", kind, selectedCarrierLayer.durationMs / 1000f)
                                    } else {
                                        "${candidateCarriers.size} available layer(s)"
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Filled.ArrowDropDown,
                                contentDescription = "Choose Carrier Layer",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Core Vocoder Parameters: Bandwidth, Formant, PitchShift, UnisonShift, Mix
        VocoderParamSliderRow(
            layer = layer,
            effect = effect,
            paramName = "Bandwidth",
            label = "Bandwidth",
            valueText = String.format("%.2fx", evalParam("Bandwidth", 1.0f)),
            effectTime = effectTime,
            valueRange = 0.2f..3.0f,
            onEffectUpdated = onEffectUpdated,
            onSeek = onSeek
        )
        VocoderParamSliderRow(
            layer = layer,
            effect = effect,
            paramName = "Formant",
            label = "Formant",
            valueText = String.format("%+.1f st", evalParam("Formant", 0f)),
            effectTime = effectTime,
            valueRange = -12f..12f,
            onEffectUpdated = onEffectUpdated,
            onSeek = onSeek
        )
        VocoderParamSliderRow(
            layer = layer,
            effect = effect,
            paramName = "PitchShift",
            label = "Pitch Shift",
            valueText = String.format("%+.1f st", evalParam("PitchShift", 0f)),
            effectTime = effectTime,
            valueRange = -24f..24f,
            onEffectUpdated = onEffectUpdated,
            onSeek = onSeek
        )
        VocoderParamSliderRow(
            layer = layer,
            effect = effect,
            paramName = "UnisonShift",
            label = "Unison Shift",
            valueText = String.format("%.0f ct", evalParam("UnisonShift", 12f)),
            effectTime = effectTime,
            valueRange = 0f..100f,
            onEffectUpdated = onEffectUpdated,
            onSeek = onSeek
        )
        VocoderParamSliderRow(
            layer = layer,
            effect = effect,
            paramName = "Mix",
            label = "Mix",
            valueText = String.format("%.0f%%", evalParam("Mix", 1f) * 100f),
            effectTime = effectTime,
            valueRange = 0f..1f,
            onEffectUpdated = onEffectUpdated,
            onSeek = onSeek
        )
    }
}

@Composable
private fun TwelveNoteKeyboard(
    activeNotes: Set<Int>,
    onKeyPressed: (Int) -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(98.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
    ) {
        val totalW = maxWidth
        val whiteKeyW = totalW / 7f

        // 7 White keys
        Row(modifier = Modifier.fillMaxSize()) {
            WHITE_NOTE_INDICES.forEach { noteIdx ->
                val isSelected = activeNotes.contains(noteIdx)
                val noteName = NOTE_NAMES[noteIdx]
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 1.dp, vertical = 1.dp)
                        .clip(RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerLowest
                        )
                        .border(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp)
                        )
                        .clickable { onKeyPressed(noteIdx) }
                        .semantics { contentDescription = "Piano key $noteName" }
                        .testTag("vocoder_key_$noteIdx"),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Text(
                        text = noteName,
                        fontSize = 10.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
            }
        }

        // 5 Black keys
        val blackW = (whiteKeyW * 0.62f).coerceAtLeast(24.dp)
        BLACK_NOTE_POSITIONS.forEach { (noteIdx, slotPos) ->
            val isSelected = activeNotes.contains(noteIdx)
            val noteName = NOTE_NAMES[noteIdx]
            val offsetX = whiteKeyW * slotPos
            Surface(
                shape = RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp),
                color = if (isSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.inverseSurface,
                shadowElevation = 3.dp,
                modifier = Modifier
                    .offset(x = offsetX)
                    .width(blackW)
                    .height(58.dp)
                    .zIndex(2f)
                    .clip(RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
                    .clickable { onKeyPressed(noteIdx) }
                    .semantics { contentDescription = "Piano key $noteName" }
                    .testTag("vocoder_key_$noteIdx")
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    Text(
                        text = noteName,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VocoderParamSliderRow(
    layer: Layer,
    effect: EffectModel,
    paramName: String,
    label: String,
    valueText: String,
    effectTime: Long,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    snapToInt: Boolean = false,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?,
    sliderTestTag: String = "audio_param_slider_$paramName"
) {
    val defaultVal = AudioEffectRegistry.getDefaultParamsForEffect(effect.type)[paramName] ?: valueRange.start
    val kfList = effect.params[paramName] ?: listOf(Keyframe(0L, defaultVal))
    val paramValue = KeyframeInterpolator.evaluateFloat(kfList, effectTime, defaultVal)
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
                onEffectUpdated(effect.copy(params = newMap))
                editingKeyframe = null
            },
            onDismiss = { editingKeyframe = null }
        )
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val inferredUnit = when {
                    valueText.endsWith("%") -> "%"
                    valueText.endsWith("ct") -> "ct"
                    valueText.endsWith("st") -> "st"
                    valueText.endsWith("x") -> "x"
                    else -> ""
                }
                val inferredMult = if (inferredUnit == "%") 100f else 1f
                TypeableValueChip(
                    value = paramValue.coerceIn(valueRange.start, valueRange.endInclusive),
                    label = label,
                    range = valueRange,
                    unit = inferredUnit,
                    formattedText = valueText,
                    displayMultiplier = inferredMult,
                    snapToInt = snapToInt,
                    onValueCommitted = { raw ->
                        val v = if (snapToInt) raw.roundToInt().toFloat() else raw
                        val updatedKf = updateEffectPropertyVal(kfList, effectTime, v, isAnimated)
                        val newMap = effect.params.toMutableMap()
                        newMap[paramName] = updatedKf
                        onEffectUpdated(effect.copy(params = newMap))
                    }
                )
                if (hasKeyframeAtCursor) {
                    IconButton(
                        onClick = { editingKeyframe = activeKf },
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("audio_param_curve_$paramName")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Timeline,
                            contentDescription = "Edit automation curve for $label",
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
                        onEffectUpdated(effect.copy(params = newMap))
                    },
                    modifier = Modifier.size(32.dp).testTag("audio_param_kf_$paramName")
                ) {
                    Icon(
                        imageVector = if (hasKeyframeAtCursor) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                        contentDescription = "Toggle keyframe for $label",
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
        SnappingSlider(
            value = paramValue.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { raw ->
                val v = if (snapToInt) raw.roundToInt().toFloat() else raw
                val updatedKf = updateEffectPropertyVal(kfList, effectTime, v, isAnimated)
                val newMap = effect.params.toMutableMap()
                newMap[paramName] = updatedKf
                onEffectUpdated(effect.copy(params = newMap))
            },
            valueRange = valueRange,
            paramName = paramName,
            snapToInt = snapToInt,
            steps = steps,
            modifier = Modifier.height(32.dp).testTag(sliderTestTag)
        )

        if (kfList.size > 1) {
            KeyframeChipRow(
                kfList = kfList,
                effectTime = effectTime,
                layerStartTimeMs = layer.startTimeMs,
                onSelectKf = { kf ->
                    onSeek?.invoke(layer.startTimeMs + kf.timeMs)
                    editingKeyframe = kf
                },
                onDeleteKf = { kf ->
                    val trimmed = deleteKeyframe(kfList, kf.timeMs)
                    val newMap = effect.params.toMutableMap()
                    newMap[paramName] = trimmed
                    onEffectUpdated(effect.copy(params = newMap))
                }
            )
        }
    }
}

@Composable
private fun KeyframeChipRow(
    kfList: List<Keyframe<Float>>,
    effectTime: Long,
    layerStartTimeMs: Long,
    onSelectKf: (Keyframe<Float>) -> Unit,
    onDeleteKf: (Keyframe<Float>) -> Unit
) {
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
                modifier = Modifier.clickable { onSelectKf(kf) }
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
                            .clickable { onDeleteKf(kf) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CarrierLayerPickerSheet(
    carriers: List<Layer>,
    selectedCarrierId: String,
    onSelected: (Layer) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .heightIn(max = 420.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Select Carrier Audio Layer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "This layer's audio will be shaped by the modulator",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close")
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(carriers, key = { it.id }) { candidate ->
                    val isSelected = candidate.id == selectedCarrierId
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelected(candidate) }
                            .testTag("vocoder_carrier_option_${candidate.id}"),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = candidate.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                val kind = if (candidate is AudioLayer) "Audio Layer" else "Video Audio"
                                Text(
                                    text = String.format("%s • Start %.2fs • Dur %.2fs", kind, candidate.startTimeMs / 1000f, candidate.durationMs / 1000f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
