package com.dylnezx.matcha.animator.ui.editor.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.engine.audio.MchaSDrawEngine
import com.dylnezx.matcha.animator.engine.audio.MchaSDrawPreset
import com.dylnezx.matcha.animator.engine.audio.MchaSDrawPresetLibrary
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MchaSDrawPanel(
    layer: MidiNoteLayer,
    onLayerUpdated: (MidiNoteLayer) -> Unit
) {
    val activeWave = remember(layer.id, layer.drawWavetable) {
        val base = if (layer.drawWavetable.size >= 8) {
            layer.drawWavetable
        } else {
            MchaSDrawEngine.generatePreset(MchaSDrawPreset.SINE)
        }
        base.toMutableStateList()
    }
    val context = LocalContext.current
    val fxpPresets = remember(context) { MchaSDrawPresetLibrary.loadBuiltInPresets(context) }
    val matchingPresetId = remember(layer, fxpPresets) {
        fxpPresets.firstOrNull { it.matchesLayer(layer) }?.id
    }
    var randomSeed by remember(layer.id) { mutableIntStateOf(1337) }

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val canvasBg = MaterialTheme.colorScheme.surfaceContainerLowest

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Gesture,
                    contentDescription = null,
                    tint = primaryColor,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        "MchaSDraw Wavetable Synth",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Drag inside the box to hand-draw cycle (${activeWave.size} → 2048 pts)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (fxpPresets.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Presets",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mchasdraw_fxp_presets_row"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    fxpPresets.forEach { preset ->
                        val isSelected = matchingPresetId == preset.id
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                activeWave.clear()
                                activeWave.addAll(preset.wavetableUi)
                                onLayerUpdated(preset.applyTo(layer))
                            },
                            label = {
                                Text(preset.name, fontSize = 12.sp, maxLines = 1)
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("mchasdraw_fxp_preset_${preset.id}")
                        )
                    }
                }
            }
        }

        // Drawable single-cycle wavetable canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(156.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(canvasBg)
                .border(1.dp, outlineColor, RoundedCornerShape(12.dp))
                .testTag("mchasdraw_wave_canvas")
                .pointerInput(layer.id) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()

                        fun mapX(px: Float): Int {
                            val w = size.width.coerceAtLeast(1).toFloat()
                            return ((px / w).coerceIn(0f, 1f) * (activeWave.size - 1)).roundToInt()
                                .coerceIn(0, activeWave.size - 1)
                        }

                        fun mapY(py: Float): Float {
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val pad = h * 0.08f
                            val norm = ((py - pad) / (h - 2f * pad)).coerceIn(0f, 1f)
                            return (1f - norm * 2f).coerceIn(-1f, 1f)
                        }

                        var prevIdx = mapX(down.position.x)
                        var prevVal = mapY(down.position.y)
                        activeWave[prevIdx] = prevVal

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                change?.consume()
                                break
                            }
                            change.consume()
                            val curIdx = mapX(change.position.x)
                            val curVal = mapY(change.position.y)
                            val lo = minOf(prevIdx, curIdx)
                            val hi = maxOf(prevIdx, curIdx)
                            if (lo == hi) {
                                activeWave[curIdx] = curVal
                            } else {
                                val span = (hi - lo).toFloat()
                                for (idx in lo..hi) {
                                    val t = if (curIdx >= prevIdx) (idx - lo) / span else 1f - (idx - lo) / span
                                    activeWave[idx] = (prevVal + (curVal - prevVal) * t).coerceIn(-1f, 1f)
                                }
                            }
                            prevIdx = curIdx
                            prevVal = curVal
                        }
                        onLayerUpdated(layer.copy(drawWavetable = activeWave.toList()))
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val midY = h * 0.5f
                val pad = h * 0.08f
                val ampH = (h * 0.5f - pad).coerceAtLeast(1f)

                // Subtle 4x4 grid + center zero line
                for (g in 1..3) {
                    val gx = w * (g / 4f)
                    drawLine(
                        color = outlineColor.copy(alpha = 0.25f),
                        start = Offset(gx, 0f),
                        end = Offset(gx, h),
                        strokeWidth = 1f
                    )
                }
                for (r in listOf(0.25f, 0.75f)) {
                    drawLine(
                        color = outlineColor.copy(alpha = 0.22f),
                        start = Offset(0f, h * r),
                        end = Offset(w, h * r),
                        strokeWidth = 1f
                    )
                }
                drawLine(
                    color = outlineColor.copy(alpha = 0.65f),
                    start = Offset(0f, midY),
                    end = Offset(w, midY),
                    strokeWidth = 1.5f
                )

                val n = activeWave.size
                if (n >= 2) {
                    val strokePath = Path()
                    val fillPath = Path()
                    for (i in 0 until n) {
                        val x = (i.toFloat() / (n - 1).toFloat()) * w
                        val y = midY - activeWave[i].coerceIn(-1f, 1f) * ampH
                        if (i == 0) {
                            strokePath.moveTo(x, y)
                            fillPath.moveTo(x, midY)
                            fillPath.lineTo(x, y)
                        } else {
                            strokePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo(w, midY)
                    fillPath.close()

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                primaryColor.copy(alpha = 0.28f),
                                secondaryColor.copy(alpha = 0.06f),
                                primaryColor.copy(alpha = 0.28f)
                            )
                        )
                    )
                    drawPath(
                        path = strokePath,
                        color = primaryColor,
                        style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }
        }

        // Wave shape generators + Smooth / Normalize transforms
        Text(
            "Wave Shape & Tools",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MchaSDrawPreset.entries.forEach { preset ->
                FilledTonalButton(
                    onClick = {
                        val nextSeed = if (preset == MchaSDrawPreset.RANDOM) randomSeed + 37 else randomSeed
                        if (preset == MchaSDrawPreset.RANDOM) randomSeed = nextSeed
                        val generated = MchaSDrawEngine.generatePreset(preset, MchaSDrawEngine.UI_TABLE_SIZE, nextSeed)
                        activeWave.clear()
                        activeWave.addAll(generated)
                        onLayerUpdated(layer.copy(drawWavetable = generated))
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("mchasdraw_preset_${preset.name.lowercase()}")
                ) {
                    Text(preset.label, fontSize = 11.sp, maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = {
                    val smoothed = MchaSDrawEngine.smoothWavetable(activeWave.toList(), blend = 0.35f)
                    activeWave.clear()
                    activeWave.addAll(smoothed)
                    onLayerUpdated(layer.copy(drawWavetable = smoothed))
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("mchasdraw_op_smooth")
            ) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Smooth", fontSize = 11.sp, maxLines = 1)
            }

            OutlinedButton(
                onClick = {
                    val normalized = MchaSDrawEngine.normalizeWavetable(activeWave.toList())
                    activeWave.clear()
                    activeWave.addAll(normalized)
                    onLayerUpdated(layer.copy(drawWavetable = normalized))
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("mchasdraw_op_normalize")
            ) {
                Icon(Icons.Rounded.Equalizer, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Normalize", fontSize = 11.sp, maxLines = 1)
            }
        }

        HorizontalDivider(color = outlineColor.copy(alpha = 0.5f))

        // ADSR Section (Attack, Decay, Sustain, Release)
        Text("Amplitude Envelope (ADSR)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        MchaSDrawSliderRow(
            label = "Attack",
            value = layer.drawAttack,
            valueText = "%.0f%%".format(layer.drawAttack * 100f),
            testTag = "mchasdraw_param_attack",
            onValueChange = { onLayerUpdated(layer.copy(drawAttack = it)) }
        )
        MchaSDrawSliderRow(
            label = "Decay",
            value = layer.drawDecay,
            valueText = "%.0f%%".format(layer.drawDecay * 100f),
            testTag = "mchasdraw_param_decay",
            onValueChange = { onLayerUpdated(layer.copy(drawDecay = it)) }
        )
        MchaSDrawSliderRow(
            label = "Sustain",
            value = layer.drawSustain,
            valueText = "%.0f%%".format(layer.drawSustain * 100f),
            testTag = "mchasdraw_param_sustain",
            onValueChange = { onLayerUpdated(layer.copy(drawSustain = it)) }
        )
        MchaSDrawSliderRow(
            label = "Release",
            value = layer.drawRelease,
            valueText = "%.0f%%".format(layer.drawRelease * 100f),
            testTag = "mchasdraw_param_release",
            onValueChange = { onLayerUpdated(layer.copy(drawRelease = it)) }
        )

        HorizontalDivider(color = outlineColor.copy(alpha = 0.5f))

        // Filter & Unison Section (Cutoff, Reso, Unison, Detune)
        Text("ZDF Filter & Unison", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        MchaSDrawSliderRow(
            label = "Cutoff",
            value = layer.drawCutoff,
            valueText = "%.0f%%".format(layer.drawCutoff * 100f),
            testTag = "mchasdraw_param_cutoff",
            onValueChange = { onLayerUpdated(layer.copy(drawCutoff = it)) }
        )
        MchaSDrawSliderRow(
            label = "Reso",
            value = layer.drawReso,
            valueText = "%.0f%%".format(layer.drawReso * 100f),
            testTag = "mchasdraw_param_reso",
            onValueChange = { onLayerUpdated(layer.copy(drawReso = it)) }
        )
        val unisonCount = (1 + (layer.drawUnison * 8f).roundToInt()).coerceIn(1, MchaSDrawEngine.MAX_UNISON)
        MchaSDrawSliderRow(
            label = "Unison",
            value = layer.drawUnison,
            valueText = "${unisonCount}v (%.0f%%)".format(layer.drawUnison * 100f),
            testTag = "mchasdraw_param_unison",
            onValueChange = { onLayerUpdated(layer.copy(drawUnison = it)) }
        )
        MchaSDrawSliderRow(
            label = "Detune",
            value = layer.drawDetune,
            valueText = "%.0f%%".format(layer.drawDetune * 100f),
            testTag = "mchasdraw_param_detune",
            onValueChange = { onLayerUpdated(layer.copy(drawDetune = it)) }
        )

        HorizontalDivider(color = outlineColor.copy(alpha = 0.5f))

        // Vibrato, Stereo Delay, Glide, Volume
        Text("Vibrato, Delay & Output", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        MchaSDrawSliderRow(
            label = "VibRate",
            value = layer.drawVibRate,
            valueText = "%.1f Hz".format(0.5f + layer.drawVibRate * 11.5f),
            testTag = "mchasdraw_param_vibrate",
            onValueChange = { onLayerUpdated(layer.copy(drawVibRate = it)) }
        )
        MchaSDrawSliderRow(
            label = "VibDep",
            value = layer.drawVibDep,
            valueText = "%.0f%%".format(layer.drawVibDep * 100f),
            testTag = "mchasdraw_param_vibdep",
            onValueChange = { onLayerUpdated(layer.copy(drawVibDep = it)) }
        )
        MchaSDrawSliderRow(
            label = "DlyTime",
            value = layer.drawDlyTime,
            valueText = "%.0f ms".format(20f + layer.drawDlyTime * 730f),
            testTag = "mchasdraw_param_dlytime",
            onValueChange = { onLayerUpdated(layer.copy(drawDlyTime = it)) }
        )
        MchaSDrawSliderRow(
            label = "DlyMix",
            value = layer.drawDlyMix,
            valueText = "%.0f%%".format(layer.drawDlyMix * 100f),
            testTag = "mchasdraw_param_dlymix",
            onValueChange = { onLayerUpdated(layer.copy(drawDlyMix = it)) }
        )
        MchaSDrawSliderRow(
            label = "Glide",
            value = layer.drawGlide,
            valueText = "%.0f%%".format(layer.drawGlide * 100f),
            testTag = "mchasdraw_param_glide",
            onValueChange = { onLayerUpdated(layer.copy(drawGlide = it)) }
        )
        MchaSDrawSliderRow(
            label = "Volume",
            value = layer.drawVolume,
            valueText = "%.0f%%".format(layer.drawVolume * 100f),
            testTag = "mchasdraw_param_volume",
            onValueChange = { onLayerUpdated(layer.copy(drawVolume = it)) }
        )
    }
}

@Composable
private fun MchaSDrawSliderRow(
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
