package com.dylnezx.matcha.animator.ui.editor.transform

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import kotlin.math.abs
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.font.FontManager
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.engine.vector.BezierPath
import com.dylnezx.matcha.animator.ui.editor.common.ColorPickerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.shapes.PathEditorDialog

@Composable
fun EditShapeOrContentPanel(
    layer: Layer,
    currentTimeMs: Long,
    durationMs: Long,
    projectBpm: Float = 120f,
    availableLayers: List<Layer> = emptyList(),
    onLayerUpdated: (Layer) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        EditContentSection(
            layer = layer,
            currentTimeMs = currentTimeMs,
            durationMs = durationMs,
            projectBpm = projectBpm,
            availableLayers = availableLayers,
            onLayerUpdated = onLayerUpdated,
            onSeek = onSeek
        )
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun EditContentSection(
    layer: Layer,
    currentTimeMs: Long,
    durationMs: Long,
    projectBpm: Float = 120f,
    availableLayers: List<Layer> = emptyList(),
    onLayerUpdated: (Layer) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val totalDuration = durationMs.coerceAtLeast(100L)
    var availableFonts by remember { mutableStateOf(FontManager.getAvailableFonts(context)) }
    var showTextColorPicker by remember(layer.id) { mutableStateOf(false) }
    var showPathEditor by remember(layer.id) { mutableStateOf(false) }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val result = FontManager.importFont(context, uri)
            result.onSuccess { fontFileName ->
                availableFonts = FontManager.getAvailableFonts(context)
                Toast.makeText(context, "Font imported: $fontFileName", Toast.LENGTH_SHORT).show()
                if (layer is TextLayer) {
                    onLayerUpdated(layer.copy(fontFamily = fontFileName))
                }
            }.onFailure { err ->
                Toast.makeText(context, "Failed to import font: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    if (showPathEditor && layer is ShapeLayer) {
        val vectorTimeMs = getEffectTime(layer, currentTimeMs)
        val evaluatedJson = BezierPath.evaluateKeyframesToJson(
            layer.bezierPathKeyframes,
            layer.bezierPathData,
            vectorTimeMs
        )
        PathEditorDialog(
            initialBezierData = evaluatedJson,
            fillColor = layer.fillColor,
            strokeColor = layer.strokeColor,
            strokeWidth = layer.strokeWidth,
            timestampLabel = String.format("%.2fs", vectorTimeMs / 1000f),
            onDismiss = { showPathEditor = false },
            onSave = { newData ->
                if (layer.bezierPathKeyframes.isNotEmpty()) {
                    val updatedKfs = BezierPath.updateOrInsertKeyframe(
                        layer.bezierPathKeyframes,
                        vectorTimeMs,
                        newData
                    )
                    onLayerUpdated(layer.copy(bezierPathData = newData, bezierPathKeyframes = updatedKfs))
                } else {
                    onLayerUpdated(layer.copy(bezierPathData = newData))
                }
                showPathEditor = false
            },
            onSaveAsKeyframe = { newData ->
                val baseKfs = if (layer.bezierPathKeyframes.isEmpty()) {
                    val baseline = layer.bezierPathData.ifBlank { newData }
                    listOf(Keyframe(0L, baseline))
                } else {
                    layer.bezierPathKeyframes
                }
                val updatedKfs = BezierPath.updateOrInsertKeyframe(
                    baseKfs,
                    vectorTimeMs,
                    newData
                )
                onLayerUpdated(layer.copy(bezierPathData = newData, bezierPathKeyframes = updatedKfs))
                showPathEditor = false
            }
        )
    }

    if (showTextColorPicker && layer is TextLayer) {
        ColorPickerDialog(
            title = "Choose Text Color",
            initialColor = Color(layer.textColor),
            onColorSelected = { selectedColor ->
                onLayerUpdated(layer.copy(textColor = selectedColor.toArgb()))
                showTextColorPicker = false
            },
            onDismiss = { showTextColorPicker = false }
        )
    }

    when (layer) {
        is Model3DLayer -> {
            Model3DPropertiesSection(
                layer = layer,
                currentTimeMs = currentTimeMs,
                totalDuration = totalDuration,
                onLayerUpdated = onLayerUpdated,
                onSeek = onSeek
            )
        }
        is GroupLayer -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Layers,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Layer Group (${layer.children.size} layers)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Transforms, opacity, blend mode, and effects applied here affect all child layers together.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        is ShapeLayer -> {
            ShapePropertiesSection(
                layer = layer,
                currentTimeMs = currentTimeMs,
                onLayerUpdated = onLayerUpdated,
                onEditPath = { showPathEditor = true },
                onSeek = onSeek,
                availableLayers = availableLayers,
                projectBpm = projectBpm
            )
        }
        is TextLayer -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "Text Properties & Styling",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )

                    OutlinedTextField(
                        value = layer.text,
                        onValueChange = { onLayerUpdated(layer.copy(text = it)) },
                        label = { Text("Text Content") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Text Color", style = MaterialTheme.typography.bodySmall)
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Color(layer.textColor))
                                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    .clickable { showTextColorPicker = true }
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = layer.isBold,
                                onClick = { onLayerUpdated(layer.copy(isBold = !layer.isBold)) },
                                label = { Text("Bold", fontWeight = FontWeight.Bold) }
                            )
                            FilterChip(
                                selected = layer.isItalic,
                                onClick = { onLayerUpdated(layer.copy(isItalic = !layer.isItalic)) },
                                label = { Text("Italic", fontStyle = FontStyle.Italic) }
                            )
                        }
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Font Size", style = MaterialTheme.typography.bodySmall)
                            TypeableValueChip(
                                value = layer.fontSize,
                                label = "Font Size",
                                range = 16f..120f,
                                unit = "sp",
                                snapToInt = true,
                                onValueCommitted = { onLayerUpdated(layer.copy(fontSize = it)) }
                            )
                        }
                        SnappingSlider(
                            value = layer.fontSize,
                            onValueChange = { onLayerUpdated(layer.copy(fontSize = it)) },
                            valueRange = 16f..120f,
                            paramName = "Font Size",
                            snapToInt = true,
                            modifier = Modifier.height(32.dp)
                        )
                    }

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Font Family", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            FilledTonalButton(
                                onClick = {
                                    fontPickerLauncher.launch(
                                        arrayOf("font/ttf", "font/otf", "font/*", "application/x-font-ttf", "application/x-font-otf", "application/font-sfnt", "*/*")
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp).testTag("import_font_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Import Font (TTF/OTF)", fontSize = 12.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            availableFonts.forEach { fontName ->
                                val isSelected = layer.fontFamily == fontName
                                val isCustom = fontName.endsWith(".ttf", ignoreCase = true) || fontName.endsWith(".otf", ignoreCase = true)
                                val displayLabel = if (isCustom) fontName.take(16) else fontName

                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onLayerUpdated(layer.copy(fontFamily = fontName)) },
                                    label = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (isCustom) {
                                                Icon(
                                                    Icons.Filled.FontDownload,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(14.dp),
                                                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                            }
                                            Text(displayLabel, fontSize = 11.sp, maxLines = 1)
                                        }
                                    },
                                    trailingIcon = if (isCustom) {
                                        {
                                            IconButton(
                                                onClick = {
                                                    FontManager.deleteFont(context, fontName)
                                                    availableFonts = FontManager.getAvailableFonts(context)
                                                    if (layer.fontFamily == fontName) {
                                                        onLayerUpdated(layer.copy(fontFamily = "Default"))
                                                    }
                                                    Toast.makeText(context, "Deleted font: $fontName", Toast.LENGTH_SHORT).show()
                                                },
                                                modifier = Modifier.size(18.dp)
                                            ) {
                                                Icon(Icons.Filled.Close, contentDescription = "Delete font", modifier = Modifier.size(12.dp))
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier.height(34.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        else -> Unit
    }
}

@Composable
fun MoveTransformPanel(
    layer: Layer,
    currentTimeMs: Long,
    durationMs: Long,
    onTransformChanged: (Transform) -> Unit,
    onDeleteLayer: (() -> Unit)? = null,
    onSeek: ((Long) -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        MoveTransformContent(
            layer = layer,
            currentTimeMs = currentTimeMs,
            durationMs = durationMs,
            onTransformChanged = onTransformChanged,
            onDeleteLayer = onDeleteLayer,
            onSeek = onSeek
        )
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun MoveTransformContent(
    layer: Layer,
    currentTimeMs: Long,
    durationMs: Long,
    onTransformChanged: (Transform) -> Unit,
    onDeleteLayer: (() -> Unit)? = null,
    onSeek: ((Long) -> Unit)? = null,
    includeOpacity: Boolean = false
) {
    val t = layer.transform
    val totalDuration = durationMs.coerceAtLeast(100L)
    val localTimeMs = getEffectTime(layer, currentTimeMs)
    val localSeek: ((Long) -> Unit)? = onSeek?.let { seek -> { kfLocalMs -> seek(layer.startTimeMs + kfLocalMs) } }

    val px = KeyframeInterpolator.evaluateFloat(t.positionX, localTimeMs, 0f)
    val py = KeyframeInterpolator.evaluateFloat(t.positionY, localTimeMs, 0f)
    val sx = KeyframeInterpolator.evaluateFloat(t.scaleX, localTimeMs, 1f)
    val sy = KeyframeInterpolator.evaluateFloat(t.scaleY, localTimeMs, 1f)
    val rot = KeyframeInterpolator.evaluateFloat(t.rotation, localTimeMs, 0f)
    val op = KeyframeInterpolator.evaluateFloat(t.opacity, localTimeMs, 1f)
    val pX = KeyframeInterpolator.evaluateFloat(t.pivotX, localTimeMs, 0.5f)
    val pY = KeyframeInterpolator.evaluateFloat(t.pivotY, localTimeMs, 0.5f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Transform Properties",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            "Time: ${(localTimeMs / 1000f)}s",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
    }

    val isPosAnimated = t.isPropertyAnimated("position")
    val isScaleAnimated = t.isPropertyAnimated("scale")
    val isRotAnimated = t.isPropertyAnimated("rotation")
    val isOpAnimated = t.isPropertyAnimated("opacity")
    val isPivotAnimated = t.isPropertyAnimated("pivot")
    var isScaleCombined by rememberSaveable(layer.id) { mutableStateOf(false) }

    KeyframePropertyRow(
        label = "Position X",
        value = px,
        min = -1000f,
        max = 1000f,
        unit = "px",
        currentTimeMs = localTimeMs,
        durationMs = totalDuration,
        keyframes = t.positionX,
        isAnimated = isPosAnimated,
        onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("position", px, py)) },
        onValueChange = { onTransformChanged(t.copy(positionX = updatePropertyVal(t.positionX, localTimeMs, it, isPosAnimated))) },
        onToggleKeyframe = { onTransformChanged(t.copy(positionX = toggleKeyframe(t.positionX, localTimeMs, px))) },
        onDeleteKeyframe = { onTransformChanged(t.copy(positionX = deleteKeyframe(t.positionX, it))) },
        onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(positionX = updateKeyframeCurve(t.positionX, kfTime, curve))) },
        onSeek = localSeek
    )

    KeyframePropertyRow(
        label = "Position Y",
        value = py,
        min = -1000f,
        max = 1000f,
        unit = "px",
        currentTimeMs = localTimeMs,
        durationMs = totalDuration,
        keyframes = t.positionY,
        isAnimated = isPosAnimated,
        onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("position", px, py)) },
        onValueChange = { onTransformChanged(t.copy(positionY = updatePropertyVal(t.positionY, localTimeMs, it, isPosAnimated))) },
        onToggleKeyframe = { onTransformChanged(t.copy(positionY = toggleKeyframe(t.positionY, localTimeMs, py))) },
        onDeleteKeyframe = { onTransformChanged(t.copy(positionY = deleteKeyframe(t.positionY, it))) },
        onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(positionY = updateKeyframeCurve(t.positionY, kfTime, curve))) },
        onSeek = localSeek
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Scale",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium
        )
        FilterChip(
            selected = isScaleCombined,
            onClick = {
                val nextCombined = !isScaleCombined
                isScaleCombined = nextCombined
                if (nextCombined && abs(sx - sy) > 0.0001f) {
                    onTransformChanged(
                        t.copy(
                            scaleY = updatePropertyVal(t.scaleY, localTimeMs, sx, isScaleAnimated)
                        )
                    )
                }
            },
            label = { Text("Combine X/Y") },
            leadingIcon = {
                Icon(
                    imageVector = if (isScaleCombined) Icons.Filled.Link else Icons.Filled.LinkOff,
                    contentDescription = if (isScaleCombined) "Scale X and Y combined" else "Scale X and Y separate",
                    modifier = Modifier.size(18.dp)
                )
            },
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("combine_scale_xy_button")
        )
    }

    if (isScaleCombined) {
        KeyframePropertyRow(
            label = "Scale X/Y",
            value = sx,
            min = 0.05f,
            max = 5f,
            unit = "x",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.scaleX,
            isAnimated = isScaleAnimated,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("scale", sx, sx)) },
            onValueChange = { newVal ->
                onTransformChanged(
                    t.copy(
                        scaleX = updatePropertyVal(t.scaleX, localTimeMs, newVal, isScaleAnimated),
                        scaleY = updatePropertyVal(t.scaleY, localTimeMs, newVal, isScaleAnimated)
                    )
                )
            },
            onToggleKeyframe = {
                val tolerance = 75L
                val xHasKf = t.scaleX.any { abs(it.timeMs - localTimeMs) <= tolerance }
                val yHasKf = t.scaleY.any { abs(it.timeMs - localTimeMs) <= tolerance }
                if (xHasKf && yHasKf) {
                    onTransformChanged(
                        t.copy(
                            scaleX = toggleKeyframe(t.scaleX, localTimeMs, sx),
                            scaleY = toggleKeyframe(t.scaleY, localTimeMs, sx)
                        )
                    )
                } else {
                    onTransformChanged(
                        t.copy(
                            scaleX = updateOrInsertKeyframe(t.scaleX, localTimeMs, sx),
                            scaleY = updateOrInsertKeyframe(t.scaleY, localTimeMs, sx)
                        )
                    )
                }
            },
            onDeleteKeyframe = { kfTime ->
                onTransformChanged(
                    t.copy(
                        scaleX = deleteKeyframe(t.scaleX, kfTime),
                        scaleY = deleteKeyframe(t.scaleY, kfTime)
                    )
                )
            },
            onUpdateCurve = { kfTime, curve ->
                onTransformChanged(
                    t.copy(
                        scaleX = updateKeyframeCurve(t.scaleX, kfTime, curve),
                        scaleY = updateKeyframeCurve(t.scaleY, kfTime, curve)
                    )
                )
            },
            onSeek = localSeek
        )
    } else {
        KeyframePropertyRow(
            label = "Scale X",
            value = sx,
            min = 0.05f,
            max = 5f,
            unit = "x",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.scaleX,
            isAnimated = isScaleAnimated,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("scale", sx, sy)) },
            onValueChange = { onTransformChanged(t.copy(scaleX = updatePropertyVal(t.scaleX, localTimeMs, it, isScaleAnimated))) },
            onToggleKeyframe = { onTransformChanged(t.copy(scaleX = toggleKeyframe(t.scaleX, localTimeMs, sx))) },
            onDeleteKeyframe = { onTransformChanged(t.copy(scaleX = deleteKeyframe(t.scaleX, it))) },
            onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(scaleX = updateKeyframeCurve(t.scaleX, kfTime, curve))) },
            onSeek = localSeek
        )

        KeyframePropertyRow(
            label = "Scale Y",
            value = sy,
            min = 0.05f,
            max = 5f,
            unit = "x",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.scaleY,
            isAnimated = isScaleAnimated,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("scale", sx, sy)) },
            onValueChange = { onTransformChanged(t.copy(scaleY = updatePropertyVal(t.scaleY, localTimeMs, it, isScaleAnimated))) },
            onToggleKeyframe = { onTransformChanged(t.copy(scaleY = toggleKeyframe(t.scaleY, localTimeMs, sy))) },
            onDeleteKeyframe = { onTransformChanged(t.copy(scaleY = deleteKeyframe(t.scaleY, it))) },
            onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(scaleY = updateKeyframeCurve(t.scaleY, kfTime, curve))) },
            onSeek = localSeek
        )
    }

    KeyframePropertyRow(
        label = "Rotation",
        value = rot,
        min = -360f,
        max = 360f,
        unit = "°",
        currentTimeMs = localTimeMs,
        durationMs = totalDuration,
        keyframes = t.rotation,
        isAnimated = isRotAnimated,
        onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("rotation", rot)) },
        onValueChange = { onTransformChanged(t.copy(rotation = updatePropertyVal(t.rotation, localTimeMs, it, isRotAnimated))) },
        onToggleKeyframe = { onTransformChanged(t.copy(rotation = toggleKeyframe(t.rotation, localTimeMs, rot))) },
        onDeleteKeyframe = { onTransformChanged(t.copy(rotation = deleteKeyframe(t.rotation, it))) },
        onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(rotation = updateKeyframeCurve(t.rotation, kfTime, curve))) },
        onSeek = localSeek
    )

    if (includeOpacity) {
        KeyframePropertyRow(
            label = "Opacity",
            value = op,
            min = 0f,
            max = 1f,
            unit = "",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.opacity,
            isAnimated = isOpAnimated,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("opacity", op)) },
            onValueChange = { onTransformChanged(t.copy(opacity = updatePropertyVal(t.opacity, localTimeMs, it, isOpAnimated))) },
            onToggleKeyframe = { onTransformChanged(t.copy(opacity = toggleKeyframe(t.opacity, localTimeMs, op))) },
            onDeleteKeyframe = { onTransformChanged(t.copy(opacity = deleteKeyframe(t.opacity, it))) },
            onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(opacity = updateKeyframeCurve(t.opacity, kfTime, curve))) },
            onSeek = localSeek
        )
    }

    KeyframePropertyRow(
        label = "Pivot X",
        value = pX,
        min = 0f,
        max = 1f,
        unit = "",
        currentTimeMs = localTimeMs,
        durationMs = totalDuration,
        keyframes = t.pivotX,
        isAnimated = isPivotAnimated,
        onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("pivot", pX, pY)) },
        onValueChange = { onTransformChanged(t.copy(pivotX = updatePropertyVal(t.pivotX, localTimeMs, it, isPivotAnimated))) },
        onToggleKeyframe = { onTransformChanged(t.copy(pivotX = toggleKeyframe(t.pivotX, localTimeMs, pX))) },
        onDeleteKeyframe = { onTransformChanged(t.copy(pivotX = deleteKeyframe(t.pivotX, it))) },
        onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(pivotX = updateKeyframeCurve(t.pivotX, kfTime, curve))) },
        onSeek = localSeek
    )

    KeyframePropertyRow(
        label = "Pivot Y",
        value = pY,
        min = 0f,
        max = 1f,
        unit = "",
        currentTimeMs = localTimeMs,
        durationMs = totalDuration,
        keyframes = t.pivotY,
        isAnimated = isPivotAnimated,
        onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("pivot", pX, pY)) },
        onValueChange = { onTransformChanged(t.copy(pivotY = updatePropertyVal(t.pivotY, localTimeMs, it, isPivotAnimated))) },
        onToggleKeyframe = { onTransformChanged(t.copy(pivotY = toggleKeyframe(t.pivotY, localTimeMs, pY))) },
        onDeleteKeyframe = { onTransformChanged(t.copy(pivotY = deleteKeyframe(t.pivotY, it))) },
        onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(pivotY = updateKeyframeCurve(t.pivotY, kfTime, curve))) },
        onSeek = localSeek
    )

    if (layer is MediaLayer || layer is ShapeLayer) {
        val cropL = KeyframeInterpolator.evaluateFloat(t.cropLeft, localTimeMs, 0f).coerceIn(0f, 0.95f)
        val cropT = KeyframeInterpolator.evaluateFloat(t.cropTop, localTimeMs, 0f).coerceIn(0f, 0.95f)
        val cropR = KeyframeInterpolator.evaluateFloat(t.cropRight, localTimeMs, 0f).coerceIn(0f, 0.95f)
        val cropB = KeyframeInterpolator.evaluateFloat(t.cropBottom, localTimeMs, 0f).coerceIn(0f, 0.95f)
        val isCropLAnim = t.isPropertyAnimated("cropLeft")
        val isCropTAnim = t.isPropertyAnimated("cropTop")
        val isCropRAnim = t.isPropertyAnimated("cropRight")
        val isCropBAnim = t.isPropertyAnimated("cropBottom")

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Flip", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilterChip(
                        selected = t.flipHorizontal,
                        onClick = { onTransformChanged(t.copy(flipHorizontal = !t.flipHorizontal)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Flip,
                                contentDescription = "Flip Horizontally",
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text("Flip H") },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("transform_flip_horizontal")
                    )
                    FilterChip(
                        selected = t.flipVertical,
                        onClick = { onTransformChanged(t.copy(flipVertical = !t.flipVertical)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Flip,
                                contentDescription = "Flip Vertically",
                                modifier = Modifier.size(18.dp).rotate(90f)
                            )
                        },
                        label = { Text("Flip V") },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("transform_flip_vertical")
                    )
                }
            }
        }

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
                    imageVector = Icons.Filled.Crop,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text("Crop", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            val hasAnyCrop = cropL > 0.001f || cropT > 0.001f || cropR > 0.001f || cropB > 0.001f
            if (hasAnyCrop) {
                TextButton(
                    onClick = {
                        onTransformChanged(
                            t.copy(
                                cropLeft = listOf(Keyframe(0L, 0f)),
                                cropTop = listOf(Keyframe(0L, 0f)),
                                cropRight = listOf(Keyframe(0L, 0f)),
                                cropBottom = listOf(Keyframe(0L, 0f)),
                                animatedProperties = t.animatedProperties - setOf("cropLeft", "cropTop", "cropRight", "cropBottom", "crop")
                            )
                        )
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("transform_reset_crop")
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset Crop", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reset")
                }
            }
        }

        KeyframePropertyRow(
            label = "Crop Left",
            value = cropL,
            min = 0f,
            max = 0.95f,
            unit = "%",
            displayMultiplier = 100f,
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.cropLeft,
            isAnimated = isCropLAnim,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("cropLeft", cropL)) },
            onValueChange = { rawVal ->
                val clamped = rawVal.coerceIn(0f, (0.95f - cropR).coerceAtLeast(0f))
                onTransformChanged(t.copy(cropLeft = updatePropertyVal(t.cropLeft, localTimeMs, clamped, isCropLAnim)))
            },
            onToggleKeyframe = { onTransformChanged(t.copy(cropLeft = toggleKeyframe(t.cropLeft, localTimeMs, cropL))) },
            onDeleteKeyframe = { onTransformChanged(t.copy(cropLeft = deleteKeyframe(t.cropLeft, it))) },
            onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(cropLeft = updateKeyframeCurve(t.cropLeft, kfTime, curve))) },
            onSeek = localSeek
        )

        KeyframePropertyRow(
            label = "Crop Right",
            value = cropR,
            min = 0f,
            max = 0.95f,
            unit = "%",
            displayMultiplier = 100f,
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.cropRight,
            isAnimated = isCropRAnim,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("cropRight", cropR)) },
            onValueChange = { rawVal ->
                val clamped = rawVal.coerceIn(0f, (0.95f - cropL).coerceAtLeast(0f))
                onTransformChanged(t.copy(cropRight = updatePropertyVal(t.cropRight, localTimeMs, clamped, isCropRAnim)))
            },
            onToggleKeyframe = { onTransformChanged(t.copy(cropRight = toggleKeyframe(t.cropRight, localTimeMs, cropR))) },
            onDeleteKeyframe = { onTransformChanged(t.copy(cropRight = deleteKeyframe(t.cropRight, it))) },
            onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(cropRight = updateKeyframeCurve(t.cropRight, kfTime, curve))) },
            onSeek = localSeek
        )

        KeyframePropertyRow(
            label = "Crop Top",
            value = cropT,
            min = 0f,
            max = 0.95f,
            unit = "%",
            displayMultiplier = 100f,
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.cropTop,
            isAnimated = isCropTAnim,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("cropTop", cropT)) },
            onValueChange = { rawVal ->
                val clamped = rawVal.coerceIn(0f, (0.95f - cropB).coerceAtLeast(0f))
                onTransformChanged(t.copy(cropTop = updatePropertyVal(t.cropTop, localTimeMs, clamped, isCropTAnim)))
            },
            onToggleKeyframe = { onTransformChanged(t.copy(cropTop = toggleKeyframe(t.cropTop, localTimeMs, cropT))) },
            onDeleteKeyframe = { onTransformChanged(t.copy(cropTop = deleteKeyframe(t.cropTop, it))) },
            onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(cropTop = updateKeyframeCurve(t.cropTop, kfTime, curve))) },
            onSeek = localSeek
        )

        KeyframePropertyRow(
            label = "Crop Bottom",
            value = cropB,
            min = 0f,
            max = 0.95f,
            unit = "%",
            displayMultiplier = 100f,
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = t.cropBottom,
            isAnimated = isCropBAnim,
            onToggleAnimatedMode = { onTransformChanged(t.togglePropertyAnimated("cropBottom", cropB)) },
            onValueChange = { rawVal ->
                val clamped = rawVal.coerceIn(0f, (0.95f - cropT).coerceAtLeast(0f))
                onTransformChanged(t.copy(cropBottom = updatePropertyVal(t.cropBottom, localTimeMs, clamped, isCropBAnim)))
            },
            onToggleKeyframe = { onTransformChanged(t.copy(cropBottom = toggleKeyframe(t.cropBottom, localTimeMs, cropB))) },
            onDeleteKeyframe = { onTransformChanged(t.copy(cropBottom = deleteKeyframe(t.cropBottom, it))) },
            onUpdateCurve = { kfTime, curve -> onTransformChanged(t.copy(cropBottom = updateKeyframeCurve(t.cropBottom, kfTime, curve))) },
            onSeek = localSeek
        )
    }

    var showDeleteDialog by remember(layer.id) { mutableStateOf(false) }

    if (onDeleteLayer != null) {
        OutlinedButton(
            onClick = { showDeleteDialog = true },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("delete_layer_button_transform"),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
        ) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Delete Layer")
        }
    }

    if (showDeleteDialog && onDeleteLayer != null) {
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
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_layer_transform_button")
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.onError)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteDialog = false },
                    modifier = Modifier.testTag("cancel_delete_layer_transform_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
