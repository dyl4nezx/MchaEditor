package com.dylnezx.matcha.animator.ui.editor.effects

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.effects.EffectRegistry
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusFilled
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusOutlined
import com.dylnezx.matcha.animator.ui.editor.common.RenameLayerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.keyframe.SpeedCurveGraphEditorDialog
import com.dylnezx.matcha.animator.ui.editor.common.ColorPickerDialog
import com.dylnezx.matcha.animator.ui.editor.transform.deleteKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.toggleKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.updateKeyframeCurve
import com.dylnezx.matcha.animator.ui.editor.transform.updateOrInsertKeyframe
import kotlin.math.abs

@Composable
fun EffectsPanel(
    layer: Layer,
    currentTimeMs: Long = 0L,
    durationMs: Long = 5000L,
    availableLayers: List<Layer> = emptyList(),
    onLayerUpdated: (Layer) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    var showPickerModal by remember { mutableStateOf(false) }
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

    if (showPickerModal) {
        VisualEffectPickerModal(
            onEffectSelected = { descriptor ->
                val newEffect = EffectModel(
                    id = "effect_${System.currentTimeMillis()}",
                    type = descriptor.id,
                    params = descriptor.defaultParams.mapValues { (_, v) -> listOf(Keyframe(0L, v)) }
                )
                val newLayer = cloneLayerWithEffects(layer, layer.effects + newEffect)
                onLayerUpdated(newLayer)
            },
            onDismiss = { showPickerModal = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Effect Stack", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${layer.name} • ${layer.effects.size} active effect${if (layer.effects.size != 1) "s" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    IconButton(
                        onClick = { showRenameDialog = true },
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("effects_rename_layer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Rename Layer",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (layer.effects.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            EffectsClipboard.copy(layer.effects)
                            android.widget.Toast.makeText(context, "Copied ${layer.effects.size} effect${if (layer.effects.size > 1) "s" else ""}", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("copy_effects_stack_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copy Effects Stack",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (EffectsClipboard.hasEffects()) {
                    IconButton(
                        onClick = {
                            val pasted = EffectsClipboard.paste()
                            if (pasted.isNotEmpty()) {
                                onLayerUpdated(cloneLayerWithEffects(layer, layer.effects + pasted))
                                android.widget.Toast.makeText(context, "Pasted ${pasted.size} effect${if (pasted.size > 1) "s" else ""}", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("paste_effects_stack_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentPaste,
                            contentDescription = "Paste Effects Stack",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Button(
                    onClick = { showPickerModal = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("add_effect_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Add Effect", modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Effect")
                }
            }
        }

        if (layer.effects.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "No effects added to this layer",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Tap '+ Add Effect' to choose from ${EffectRegistry.getAllCategories().size} categories",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (EffectsClipboard.hasEffects()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        FilledTonalButton(
                            onClick = {
                                val pasted = EffectsClipboard.paste()
                                if (pasted.isNotEmpty()) {
                                    onLayerUpdated(cloneLayerWithEffects(layer, pasted))
                                    android.widget.Toast.makeText(context, "Pasted ${pasted.size} effect${if (pasted.size > 1) "s" else ""}", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.testTag("paste_effects_empty_button")
                        ) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Paste Effects Stack (${EffectsClipboard.copiedEffects?.size ?: 0})")
                        }
                    }
                }
            }
        } else {
            layer.effects.forEachIndexed { index, effect ->
                EffectStackCard(
                    layer = layer,
                    index = index,
                    totalCount = layer.effects.size,
                    effect = effect,
                    currentTimeMs = currentTimeMs,
                    durationMs = durationMs,
                    availableLayers = availableLayers,
                    onEffectUpdated = { updatedEffect ->
                        val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                        onLayerUpdated(cloneLayerWithEffects(layer, newEffects))
                    },
                    onMoveUp = if (index > 0) {
                        {
                            val newEffects = layer.effects.toMutableList()
                            val temp = newEffects[index]
                            newEffects[index] = newEffects[index - 1]
                            newEffects[index - 1] = temp
                            onLayerUpdated(cloneLayerWithEffects(layer, newEffects))
                        }
                    } else null,
                    onMoveDown = if (index < layer.effects.size - 1) {
                        {
                            val newEffects = layer.effects.toMutableList()
                            val temp = newEffects[index]
                            newEffects[index] = newEffects[index + 1]
                            newEffects[index + 1] = temp
                            onLayerUpdated(cloneLayerWithEffects(layer, newEffects))
                        }
                    } else null,
                    onRemove = {
                        val newEffects = layer.effects.filter { it.id != effect.id }
                        onLayerUpdated(cloneLayerWithEffects(layer, newEffects))
                    },
                    onSeek = onSeek
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun EffectStackCard(
    layer: Layer,
    index: Int,
    totalCount: Int,
    effect: EffectModel,
    currentTimeMs: Long,
    durationMs: Long,
    availableLayers: List<Layer> = emptyList(),
    onEffectUpdated: (EffectModel) -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onRemove: () -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val descriptor = EffectRegistry.getDescriptor(effect.type)
    val displayName = descriptor?.name ?: effect.type
    val categoryName = descriptor?.category ?: "Custom"

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "#${index + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(categoryName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            EffectsClipboard.copySingle(effect)
                            android.widget.Toast.makeText(context, "Copied effect: $displayName", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("copy_single_effect_${effect.id}")
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy Effect",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    if (onMoveUp != null) {
                        IconButton(onClick = onMoveUp, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = "Move Up", modifier = Modifier.size(16.dp))
                        }
                    }
                    if (onMoveDown != null) {
                        IconButton(onClick = onMoveDown, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.ArrowDownward, contentDescription = "Move Down", modifier = Modifier.size(16.dp))
                        }
                    }
                    IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Parameters with Keyframing
            val effectTime = getEffectTime(layer, currentTimeMs)
            val paramKeys = descriptor?.defaultParams?.keys ?: effect.params.keys
            paramKeys.forEach { paramName ->
                val defaultVal = descriptor?.defaultParams?.get(paramName) ?: 0f
                val keyframes = effect.params[paramName] ?: listOf(Keyframe(0L, defaultVal))
                val currentValue = KeyframeInterpolator.evaluateFloat(keyframes, effectTime, defaultVal)
                val range = descriptor?.paramRanges?.get(paramName) ?: 0f..1f

                val activeKf = keyframes.firstOrNull { abs(it.timeMs - effectTime) <= 75L }
                val hasKeyframeNear = activeKf != null
                var editingKeyframe by remember { mutableStateOf<Keyframe<Float>?>(null) }
                val isColor = descriptor?.colorParams?.contains(paramName) == true
                val isToggle = descriptor?.toggleParams?.contains(paramName) == true
                var showColorPicker by remember { mutableStateOf(false) }

                if (showColorPicker) {
                    val colorInt = currentValue.toLong().toInt()
                    ColorPickerDialog(
                        title = "Select $paramName",
                        initialColor = Color(colorInt),
                        onColorSelected = { selectedColor ->
                            val updated = updateEffectPropertyVal(keyframes, effectTime, selectedColor.toArgb().toFloat(), keyframes.size > 1)
                            val newMap = effect.params.toMutableMap()
                            newMap[paramName] = updated
                            onEffectUpdated(effect.copy(params = newMap))
                            showColorPicker = false
                        },
                        onDismiss = { showColorPicker = false }
                    )
                }

                if (editingKeyframe != null) {
                    SpeedCurveGraphEditorDialog(
                        curve = editingKeyframe!!.curve,
                        onCurveSelected = { newCurve ->
                            val updated = updateKeyframeCurve(keyframes, editingKeyframe!!.timeMs, newCurve)
                            val newMap = effect.params.toMutableMap()
                            newMap[paramName] = updated
                            onEffectUpdated(effect.copy(params = newMap))
                            editingKeyframe = null
                        },
                        onDismiss = { editingKeyframe = null }
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(paramName, style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isColor || isToggle) {
                                Text(
                                    if (isToggle) {
                                        if (currentValue > 0.5f) "On" else "Off"
                                    } else {
                                        String.format("%.2f", currentValue)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                TypeableValueChip(
                                    value = currentValue.coerceIn(range.start, range.endInclusive),
                                    label = paramName,
                                    range = range,
                                    formattedText = String.format("%.2f", currentValue),
                                    onValueCommitted = { newVal ->
                                        val updated = updateEffectPropertyVal(keyframes, effectTime, newVal, keyframes.size > 1)
                                        val newMap = effect.params.toMutableMap()
                                        newMap[paramName] = updated
                                        onEffectUpdated(effect.copy(params = newMap))
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            if (hasKeyframeNear) {
                                IconButton(
                                    onClick = { editingKeyframe = activeKf },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Timeline,
                                        contentDescription = "Curve",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(2.dp))
                            }
                            FilledTonalIconButton(
                                onClick = {
                                    val updated = toggleKeyframe(keyframes, effectTime, currentValue)
                                    val newMap = effect.params.toMutableMap()
                                    newMap[paramName] = updated
                                    onEffectUpdated(effect.copy(params = newMap))
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = if (hasKeyframeNear) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                    contentDescription = "Keyframe",
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }

                    if (isColor) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(currentValue.toLong().toInt()))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                .clickable { showColorPicker = true }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    } else if (isToggle) {
                        Switch(
                            checked = currentValue > 0.5f,
                            onCheckedChange = { checked ->
                                val updated = updateEffectPropertyVal(keyframes, effectTime, if (checked) 1f else 0f, keyframes.size > 1)
                                val newMap = effect.params.toMutableMap()
                                newMap[paramName] = updated
                                onEffectUpdated(effect.copy(params = newMap))
                            },
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    } else {
                        SnappingSlider(
                            value = currentValue.coerceIn(range.start, range.endInclusive),
                            onValueChange = { newVal ->
                                val updated = updateEffectPropertyVal(keyframes, effectTime, newVal, keyframes.size > 1)
                                val newMap = effect.params.toMutableMap()
                                newMap[paramName] = updated
                                onEffectUpdated(effect.copy(params = newMap))
                            },
                            valueRange = range,
                            paramName = paramName,
                            modifier = Modifier.height(32.dp)
                        )
                    }

                    // Keyframe points preview
                    if (keyframes.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            keyframes.sortedBy { it.timeMs }.forEach { kf ->
                                val isCur = abs(kf.timeMs - effectTime) <= 75L
                                Surface(
                                    color = if (isCur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable {
                                        onSeek?.invoke(layer.startTimeMs + kf.timeMs)
                                        editingKeyframe = kf
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            "${kf.timeMs / 1000f}s",
                                            fontSize = 9.sp,
                                            color = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Icon(
                                            imageVector = Icons.Filled.Timeline,
                                            contentDescription = "Edit Curve",
                                            tint = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(10.dp)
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

fun cloneLayerWithEffects(layer: Layer, newEffects: List<EffectModel>): Layer {
    return when (layer) {
        is MediaLayer -> layer.copy(effects = newEffects)
        is AudioLayer -> layer.copy(effects = newEffects)
        is MidiNoteLayer -> layer.copy(effects = newEffects)
        is ShapeLayer -> layer.copy(effects = newEffects)
        is TextLayer -> layer.copy(effects = newEffects)
        is Model3DLayer -> layer.copy(effects = newEffects)
        is GroupLayer -> layer.copy(effects = newEffects)
    }
}
