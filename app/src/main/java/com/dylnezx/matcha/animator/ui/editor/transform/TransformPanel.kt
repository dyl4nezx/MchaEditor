package com.dylnezx.matcha.animator.ui.editor.transform

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.ui.editor.common.ColorPickerDialog
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusFilled
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusOutlined
import com.dylnezx.matcha.animator.ui.editor.common.RenameLayerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.keyframe.SpeedCurveGraphEditorDialog
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun TransformPanel(
    layer: Layer,
    currentTimeMs: Long,
    durationMs: Long = 5000L,
    projectBpm: Float = 120f,
    beatsEnabled: Boolean = false,
    availableLayers: List<Layer> = emptyList(),
    onTransformChanged: (Transform) -> Unit,
    onLayerUpdated: ((Layer) -> Unit)? = null,
    onDeleteLayer: (() -> Unit)? = null,
    onSeek: ((Long) -> Unit)? = null
) {
    val totalDuration = durationMs.coerceAtLeast(100L)
    var showColorPickerType by remember(layer.id) { mutableStateOf<String?>(null) }
    var showRenameDialog by remember(layer.id) { mutableStateOf(false) }

    if (showRenameDialog && onLayerUpdated != null) {
        RenameLayerDialog(
            layer = layer,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                onLayerUpdated(layer.renameLayer(newName))
                showRenameDialog = false
            }
        )
    }

    if (showColorPickerType != null && layer is ShapeLayer && onLayerUpdated != null) {
        val isFill = showColorPickerType == "fill"
        val currentColor = if (isFill) layer.fillColor else layer.strokeColor
        ColorPickerDialog(
            title = if (isFill) "Choose Fill Color" else "Choose Stroke Color",
            initialColor = Color(currentColor),
            onColorSelected = { selectedColor ->
                val colorInt = selectedColor.toArgb()
                onLayerUpdated(
                    if (isFill) layer.copy(fillColor = colorInt) else layer.copy(strokeColor = colorInt)
                )
                showColorPickerType = null
            },
            onDismiss = { showColorPickerType = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LayerIdentityHeaderCard(
            layer = layer,
            onRenameClick = if (onLayerUpdated != null) { { showRenameDialog = true } } else null
        )

        if (onLayerUpdated != null && (layer is Model3DLayer || layer is GroupLayer || layer is ShapeLayer || layer is TextLayer)) {
            EditContentSection(
                layer = layer,
                currentTimeMs = currentTimeMs,
                durationMs = totalDuration,
                projectBpm = projectBpm,
                availableLayers = availableLayers,
                onLayerUpdated = onLayerUpdated,
                onSeek = onSeek
            )
        }

        if (layer is ShapeLayer && onLayerUpdated != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.FormatColorFill,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "Shape Style & Colors",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { showColorPickerType = "fill" }
                        ) {
                            Text("Fill Color", style = MaterialTheme.typography.bodySmall)
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color(layer.fillColor))
                                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { showColorPickerType = "stroke" }
                        ) {
                            Text("Stroke Color", style = MaterialTheme.typography.bodySmall)
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color(layer.strokeColor))
                                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            )
                        }
                    }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Stroke Width", style = MaterialTheme.typography.bodySmall)
                            TypeableValueChip(
                                value = layer.strokeWidth,
                                label = "Stroke Width",
                                range = 0f..48f,
                                unit = "px",
                                snapToInt = true,
                                onValueCommitted = { newWidth ->
                                    onLayerUpdated(layer.copy(strokeWidth = newWidth))
                                }
                            )
                        }
                        SnappingSlider(
                            value = layer.strokeWidth,
                            onValueChange = { newWidth ->
                                onLayerUpdated(layer.copy(strokeWidth = newWidth))
                            },
                            valueRange = 0f..48f,
                            paramName = "Stroke Width",
                            snapToInt = true,
                            modifier = Modifier.height(32.dp)
                        )
                    }
                }
            }
        }

        if ((layer is MediaLayer || layer is AudioLayer || layer is MidiNoteLayer) && onLayerUpdated != null) {
            AudioTransformPropertiesSection(
                layer = layer,
                projectBpm = projectBpm,
                beatsEnabled = beatsEnabled,
                onLayerUpdated = onLayerUpdated
            )
        }

        if (layer is AudioLayer || layer is MidiNoteLayer) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        if (layer is MidiNoteLayer) "MIDI / Note Layer Properties" else "Audio Layer Properties",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        when {
                            layer is MidiNoteLayer ->
                                "MIDI layers require the Beats toggle to be active. Use MIDI & Notes to edit notes & sampler engine, and Audio effects for audio DSP."
                            !beatsEnabled ->
                                "Audio layers support Volume, Pitch Shift, and Panning here. Activate the Beats toggle to unlock automatic tempo sync, and use Audio effects for audio DSP."
                            else ->
                                "Use Pitch Shift, Panning, and Tempo Sync above, the Timeline to trim or adjust timing, and Audio effects for audio DSP."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            MoveTransformContent(
                layer = layer,
                currentTimeMs = currentTimeMs,
                durationMs = totalDuration,
                onTransformChanged = onTransformChanged,
                onDeleteLayer = null,
                onSeek = onSeek,
                includeOpacity = true
            )
        }

        if (layer !is AudioLayer && onLayerUpdated != null) {
            BlendingSettingsCard(layer = layer, onLayerUpdated = onLayerUpdated)
        }

        if (onDeleteLayer != null && (layer is AudioLayer || layer is MidiNoteLayer)) {
            // Preserve delete button for audio/midi when TransformPanel is rendered standalone
            MoveTransformContent(
                layer = layer,
                currentTimeMs = currentTimeMs,
                durationMs = totalDuration,
                onTransformChanged = onTransformChanged,
                onDeleteLayer = onDeleteLayer,
                onSeek = onSeek,
                includeOpacity = false
            )
        } else if (onDeleteLayer != null) {
            DeleteLayerButtonSection(layer = layer, onDeleteLayer = onDeleteLayer)
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun DeleteLayerButtonSection(
    layer: Layer,
    onDeleteLayer: () -> Unit
) {
    var showDeleteDialog by remember(layer.id) { mutableStateOf(false) }
    OutlinedButton(
        onClick = { showDeleteDialog = true },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error)
    ) {
        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Delete Layer")
    }
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Layer") },
            text = { Text("Are you sure you want to delete \"${layer.name}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        onDeleteLayer()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.onError)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun KeyframePropertyRow(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    unit: String,
    currentTimeMs: Long,
    durationMs: Long,
    keyframes: List<Keyframe<Float>>,
    isAnimated: Boolean = false,
    onToggleAnimatedMode: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit,
    onToggleKeyframe: () -> Unit,
    onDeleteKeyframe: (Long) -> Unit,
    onUpdateCurve: (Long, SpeedCurve) -> Unit,
    onSeek: ((Long) -> Unit)? = null,
    displayMultiplier: Float = 1f
) {
    val tolerance = 75L
    val activeKf = keyframes.find { abs(it.timeMs - currentTimeMs) <= tolerance }
    val hasKeyframe = activeKf != null
    var showCurveDialog by remember { mutableStateOf<Keyframe<Float>?>(null) }

    if (showCurveDialog != null) {
        SpeedCurveGraphEditorDialog(
            curve = showCurveDialog!!.curve,
            onCurveSelected = { newCurve ->
                onUpdateCurve(showCurveDialog!!.timeMs, newCurve)
                showCurveDialog = null
            },
            onDismiss = { showCurveDialog = null }
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    if (onToggleAnimatedMode != null) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(onClick = onToggleAnimatedMode, modifier = Modifier.size(24.dp)) {
                            Icon(
                                imageVector = if (isAnimated) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                contentDescription = if (isAnimated) "Disable Keyframing (Static)" else "Enable Keyframing (Animate)",
                                tint = if (isAnimated) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dispVal = value * displayMultiplier
                    val formattedVal = if (unit == "x" || unit == "") String.format("%.2f", dispVal) else "${dispVal.roundToInt()}"
                    val chipText = when {
                        unit == "%" -> "$formattedVal%"
                        unit.isNotBlank() -> "$formattedVal $unit"
                        else -> formattedVal
                    }
                    TypeableValueChip(
                        value = value.coerceIn(min, max),
                        label = label,
                        range = min..max,
                        unit = unit,
                        formattedText = chipText,
                        displayMultiplier = displayMultiplier,
                        onValueCommitted = onValueChange
                    )
                    if (isAnimated) {
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(onClick = onToggleKeyframe, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = if (hasKeyframe) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                contentDescription = if (hasKeyframe) "Remove Keyframe" else "Add Keyframe",
                                tint = if (hasKeyframe) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (hasKeyframe) {
                            IconButton(onClick = { showCurveDialog = activeKf }, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    imageVector = Icons.Filled.Timeline,
                                    contentDescription = "Edit Speed Curve",
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                }
            }

            SnappingSlider(
                value = value.coerceIn(min, max),
                onValueChange = onValueChange,
                valueRange = min..max,
                paramName = label,
                modifier = Modifier.fillMaxWidth().height(28.dp)
            )

            if (isAnimated && keyframes.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Keyframes:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.width(6.dp))
                    keyframes.forEach { kf ->
                        val isCurrent = abs(kf.timeMs - currentTimeMs) <= tolerance
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                                .clickable { onSeek?.invoke(kf.timeMs) }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${kf.timeMs}ms",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.Filled.Timeline,
                                contentDescription = "Edit Curve",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(11.dp).clickable { showCurveDialog = kf }
                            )
                            if (keyframes.size > 1) {
                                Spacer(modifier = Modifier.width(3.dp))
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(10.dp).clickable { onDeleteKeyframe(kf.timeMs) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
            }
        }
    }
}

fun updateOrInsertKeyframe(
    keyframes: List<Keyframe<Float>>,
    currentTimeMs: Long,
    newValue: Float
): List<Keyframe<Float>> {
    val tolerance = 75L
    val existingIndex = keyframes.indexOfFirst { abs(it.timeMs - currentTimeMs) <= tolerance }
    val result = keyframes.toMutableList()
    if (existingIndex >= 0) {
        val old = result[existingIndex]
        result[existingIndex] = old.copy(value = newValue)
    } else {
        result.add(Keyframe(currentTimeMs, newValue, SpeedCurve(SpeedCurve.Type.LINEAR)))
    }
    return result.sortedBy { it.timeMs }
}

fun toggleKeyframe(
    keyframes: List<Keyframe<Float>>,
    currentTimeMs: Long,
    currentValue: Float
): List<Keyframe<Float>> {
    val tolerance = 75L
    val existingIndex = keyframes.indexOfFirst { abs(it.timeMs - currentTimeMs) <= tolerance }
    val result = keyframes.toMutableList()
    if (existingIndex >= 0) {
        if (result.size > 1) result.removeAt(existingIndex) else result[0] = result[0].copy(timeMs = 0L)
    } else {
        result.add(Keyframe(currentTimeMs, currentValue, SpeedCurve(SpeedCurve.Type.LINEAR)))
    }
    return result.sortedBy { it.timeMs }
}

fun deleteKeyframe(
    keyframes: List<Keyframe<Float>>,
    timeMs: Long
): List<Keyframe<Float>> {
    if (keyframes.size <= 1) return keyframes
    return keyframes.filter { it.timeMs != timeMs }.ifEmpty { listOf(Keyframe(0L, keyframes.first().value)) }
}

fun updateKeyframeCurve(
    keyframes: List<Keyframe<Float>>,
    timeMs: Long,
    newCurve: SpeedCurve
): List<Keyframe<Float>> = keyframes.map { if (it.timeMs == timeMs) it.copy(curve = newCurve) else it }

fun updatePropertyVal(
    keyframes: List<Keyframe<Float>>,
    currentTimeMs: Long,
    newValue: Float,
    isAnimated: Boolean
): List<Keyframe<Float>> = if (!isAnimated) listOf(Keyframe(0L, newValue)) else updateOrInsertKeyframe(keyframes, currentTimeMs, newValue)
