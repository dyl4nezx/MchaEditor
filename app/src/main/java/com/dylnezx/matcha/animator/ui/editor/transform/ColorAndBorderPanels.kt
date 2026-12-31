package com.dylnezx.matcha.animator.ui.editor.transform

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.CheckerboardBackground
import com.dylnezx.matcha.animator.ui.editor.common.ColorPickerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.common.formatArgbHex
import com.dylnezx.matcha.animator.ui.editor.common.typeDisplayName
import com.dylnezx.matcha.animator.ui.editor.effects.cloneLayerWithEffects
import com.dylnezx.matcha.animator.ui.editor.timeline.updateLayerSpeed
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun LayerIdentityHeaderCard(
    layer: Layer,
    onRenameClick: (() -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val layerIcon = when (layer) {
                    is MediaLayer -> Icons.Filled.Movie
                    is ShapeLayer -> Icons.Filled.FormatShapes
                    is TextLayer -> Icons.Filled.TextFields
                    is AudioLayer -> Icons.Filled.MusicNote
                    is MidiNoteLayer -> Icons.Filled.MusicNote
                    is Model3DLayer -> Icons.Filled.ViewInAr
                    is GroupLayer -> Icons.Filled.Layers
                }
                Icon(
                    imageVector = layerIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = layer.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${layer.typeDisplayName()} • ${String.format("%.2fs", layer.durationMs / 1000f)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (onRenameClick != null) {
                FilledTonalIconButton(
                    onClick = onRenameClick,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("transform_rename_layer_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = "Rename Layer",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private fun updateLayerFillColor(layer: Layer, argb: Int): Layer = when (layer) {
    is ShapeLayer -> layer.copy(fillColor = argb)
    is TextLayer -> layer.copy(textColor = argb)
    is Model3DLayer -> layer.copy(baseColor = argb)
    else -> layer
}

private fun argbFromHsvAlpha(hue: Float, sat: Float, value: Float, alpha: Float): Int {
    val hsv = floatArrayOf(hue.coerceIn(0f, 360f), sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
    val aInt = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return android.graphics.Color.HSVToColor(aInt, hsv)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorFillPanel(
    layer: Layer,
    onLayerUpdated: (Layer) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var showColorPicker by remember(layer.id) { mutableStateOf(false) }

    val (colorTitle, currentColorInt) = when (layer) {
        is ShapeLayer -> "Shape Fill Color" to layer.fillColor
        is TextLayer -> "Text Color" to layer.textColor
        is Model3DLayer -> "3D Base Color" to layer.baseColor
        else -> null to 0
    }

    val initialHsv = remember(layer.id) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(currentColorInt, it) }
    }
    var hue by remember(layer.id) { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember(layer.id) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(layer.id) { mutableFloatStateOf(initialHsv[2]) }
    var alpha by remember(layer.id) {
        mutableFloatStateOf(android.graphics.Color.alpha(currentColorInt) / 255f)
    }
    var hexInput by remember(layer.id) { mutableStateOf(formatArgbHex(currentColorInt)) }

    // Keep inline picker synced when layer color changes externally (presets, dialog, undo/redo)
    LaunchedEffect(currentColorInt) {
        val fromLocal = argbFromHsvAlpha(hue, sat, value, alpha)
        if (fromLocal != currentColorInt) {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(currentColorInt, hsv)
            // Preserve hue when color is achromatic (black/white/grey)
            if (hsv[1] > 0.001f && hsv[2] > 0.001f) {
                hue = hsv[0]
            }
            sat = hsv[1]
            value = hsv[2]
            alpha = android.graphics.Color.alpha(currentColorInt) / 255f
        }
        val formatted = formatArgbHex(currentColorInt)
        if (hexInput.uppercase() != formatted.uppercase()) {
            hexInput = formatted
        }
    }

    val latestLayer by rememberUpdatedState(layer)
    val latestOnLayerUpdated by rememberUpdatedState(onLayerUpdated)
    fun commitHsvAlpha(newHue: Float, newSat: Float, newValue: Float, newAlpha: Float) {
        hue = newHue.coerceIn(0f, 360f)
        sat = newSat.coerceIn(0f, 1f)
        value = newValue.coerceIn(0f, 1f)
        alpha = newAlpha.coerceIn(0f, 1f)
        val argb = argbFromHsvAlpha(hue, sat, value, alpha)
        hexInput = formatArgbHex(argb)
        latestOnLayerUpdated(updateLayerFillColor(latestLayer, argb))
    }

    if (showColorPicker && colorTitle != null) {
        ColorPickerDialog(
            title = "Choose $colorTitle",
            initialColor = Color(currentColorInt),
            allowTransparent = true,
            onColorSelected = { selected ->
                val argb = selected.toArgb()
                val hsv = FloatArray(3)
                android.graphics.Color.colorToHSV(argb, hsv)
                if (hsv[1] > 0.001f && hsv[2] > 0.001f) hue = hsv[0]
                sat = hsv[1]
                value = hsv[2]
                alpha = android.graphics.Color.alpha(argb) / 255f
                hexInput = formatArgbHex(argb)
                onLayerUpdated(updateLayerFillColor(layer, argb))
                showColorPicker = false
            },
            onDismiss = { showColorPicker = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (colorTitle == null) {
            Text(
                text = "Color & Fill is available for Shape, Text, and 3D layers.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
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
                        Icon(
                            imageVector = Icons.Filled.FormatColorFill,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = colorTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = formatArgbHex(currentColorInt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable {
                                focusManager.clearFocus()
                                showColorPicker = true
                            }
                            .testTag("color_fill_picker_swatch")
                    ) {
                        CheckerboardBackground(modifier = Modifier.fillMaxSize(), cellSizeDp = 6f)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(currentColorInt))
                        )
                    }
                }

                // Inline 2D Saturation / Value Color Picker
                val pureHueColor = remember(hue) { Color.hsv(hue.coerceIn(0f, 360f), 1f, 1f) }
                var svSize by remember { mutableStateOf(IntSize.Zero) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .onSizeChanged { svSize = it }
                        .pointerInput(layer.id) {
                            detectTapGestures { offset ->
                                if (svSize.width > 0 && svSize.height > 0) {
                                    val newSat = (offset.x / svSize.width).coerceIn(0f, 1f)
                                    val newVal = (1f - offset.y / svSize.height).coerceIn(0f, 1f)
                                    commitHsvAlpha(hue, newSat, newVal, alpha)
                                }
                            }
                        }
                        .pointerInput(layer.id) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                if (svSize.width > 0 && svSize.height > 0) {
                                    val newSat = (change.position.x / svSize.width).coerceIn(0f, 1f)
                                    val newVal = (1f - change.position.y / svSize.height).coerceIn(0f, 1f)
                                    commitHsvAlpha(hue, newSat, newVal, alpha)
                                }
                            }
                        }
                        .testTag("color_fill_sv_picker")
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor))
                        )
                        drawRect(
                            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
                        )
                        val cx = sat.coerceIn(0f, 1f) * size.width
                        val cy = (1f - value.coerceIn(0f, 1f)) * size.height
                        drawCircle(
                            color = Color.Black.copy(alpha = 0.55f),
                            radius = 11.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 3.dp.toPx())
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 9.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }

                // Inline Hue Rainbow Bar (48.dp touch target)
                val hueColors = remember {
                    listOf(
                        Color(0xFFFF0000),
                        Color(0xFFFFFF00),
                        Color(0xFF00FF00),
                        Color(0xFF00FFFF),
                        Color(0xFF0000FF),
                        Color(0xFFFF00FF),
                        Color(0xFFFF0000)
                    )
                }
                var hueBarSize by remember { mutableStateOf(IntSize.Zero) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .onSizeChanged { hueBarSize = it }
                        .pointerInput(layer.id) {
                            detectTapGestures { offset ->
                                if (hueBarSize.width > 0) {
                                    val newHue = ((offset.x / hueBarSize.width).coerceIn(0f, 1f) * 360f)
                                    commitHsvAlpha(newHue, sat, value, alpha)
                                }
                            }
                        }
                        .pointerInput(layer.id) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                if (hueBarSize.width > 0) {
                                    val newHue = ((change.position.x / hueBarSize.width).coerceIn(0f, 1f) * 360f)
                                    commitHsvAlpha(newHue, sat, value, alpha)
                                }
                            }
                        }
                        .testTag("color_fill_hue_slider"),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .clip(RoundedCornerShape(11.dp))
                    ) {
                        drawRect(brush = Brush.horizontalGradient(hueColors))
                        val tx = ((hue / 360f).coerceIn(0f, 1f) * size.width)
                        drawCircle(
                            color = Color.Black.copy(alpha = 0.5f),
                            radius = 10.dp.toPx(),
                            center = Offset(tx, size.height / 2f),
                            style = Stroke(width = 3.dp.toPx())
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 8.dp.toPx(),
                            center = Offset(tx, size.height / 2f),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }

                // Inline Alpha / Opacity Slider
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Opacity", style = MaterialTheme.typography.bodySmall)
                        TypeableValueChip(
                            value = alpha,
                            label = "Opacity",
                            range = 0f..1f,
                            unit = "%",
                            formattedText = "${(alpha * 100f).roundToInt()}%",
                            displayMultiplier = 100f,
                            onValueCommitted = { commitHsvAlpha(hue, sat, value, it) }
                        )
                    }
                    SnappingSlider(
                        value = alpha,
                        onValueChange = { commitHsvAlpha(hue, sat, value, it) },
                        valueRange = 0f..1f,
                        paramName = "Opacity",
                        modifier = Modifier.testTag("color_fill_alpha_slider")
                    )
                }

                // Hex input + Full Color Picker dialog button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { raw ->
                            hexInput = raw
                            val trimmed = raw.trim()
                            if (trimmed.startsWith("#") && (trimmed.length == 7 || trimmed.length == 9)) {
                                try {
                                    val parsed = android.graphics.Color.parseColor(trimmed)
                                    val hsv = FloatArray(3)
                                    android.graphics.Color.colorToHSV(parsed, hsv)
                                    if (hsv[1] > 0.001f && hsv[2] > 0.001f) hue = hsv[0]
                                    sat = hsv[1]
                                    value = hsv[2]
                                    alpha = if (trimmed.length == 9) {
                                        android.graphics.Color.alpha(parsed) / 255f
                                    } else {
                                        1f
                                    }
                                    onLayerUpdated(updateLayerFillColor(layer, parsed))
                                } catch (_: Exception) {
                                    // Invalid hex ignored
                                }
                            }
                        },
                        label = { Text("Hex") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("color_fill_hex_input")
                    )
                    FilledTonalButton(
                        onClick = {
                            focusManager.clearFocus()
                            showColorPicker = true
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("color_fill_open_picker_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Colorize,
                            contentDescription = "Open Color Picker",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Color Picker")
                    }
                }

                val quickColors = listOf(
                    0xFFFFFFFF.toInt(),
                    0xFF000000.toInt(),
                    0xFF88A96E.toInt(),
                    0xFFFF5252.toInt(),
                    0xFFFFB74D.toInt(),
                    0xFF4FC3F7.toInt(),
                    0xFFAB47BC.toInt()
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    quickColors.forEach { preset ->
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(preset))
                                .border(
                                    width = if (preset == currentColorInt) 2.5.dp else 1.dp,
                                    color = if (preset == currentColorInt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                                .clickable {
                                    val hsv = FloatArray(3)
                                    android.graphics.Color.colorToHSV(preset, hsv)
                                    if (hsv[1] > 0.001f && hsv[2] > 0.001f) hue = hsv[0]
                                    sat = hsv[1]
                                    value = hsv[2]
                                    alpha = android.graphics.Color.alpha(preset) / 255f
                                    hexInput = formatArgbHex(preset)
                                    onLayerUpdated(updateLayerFillColor(layer, preset))
                                }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BorderShadowPanel(
    layer: Layer,
    currentTimeMs: Long,
    durationMs: Long,
    onLayerUpdated: (Layer) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    var showStrokePicker by remember(layer.id) { mutableStateOf(false) }
    var showShadowColorPicker by remember(layer.id) { mutableStateOf(false) }

    val supportsDropShadow = layer is ShapeLayer || layer is TextLayer || layer is MediaLayer || layer is Model3DLayer || layer is GroupLayer
    val dropShadowEffect = remember(layer.effects) {
        layer.effects.firstOrNull { it.type == "DropShadow" }
    }
    val effectTime = getEffectTime(layer, currentTimeMs)
    val localSeek: ((Long) -> Unit)? = onSeek?.let { seek -> { kfLocalMs -> seek(layer.startTimeMs + kfLocalMs) } }
    val totalDuration = durationMs.coerceAtLeast(100L)

    if (showStrokePicker && layer is ShapeLayer) {
        ColorPickerDialog(
            title = "Choose Stroke Color",
            initialColor = Color(layer.strokeColor),
            onColorSelected = { selected ->
                onLayerUpdated(layer.copy(strokeColor = selected.toArgb()))
                showStrokePicker = false
            },
            onDismiss = { showStrokePicker = false }
        )
    }

    if (showShadowColorPicker && dropShadowEffect != null) {
        val colorKfs = dropShadowEffect.params["color"] ?: listOf(Keyframe(0L, android.graphics.Color.BLACK.toFloat()))
        val curColorInt = KeyframeInterpolator.evaluateFloat(colorKfs, effectTime, android.graphics.Color.BLACK.toFloat()).toLong().toInt()
        ColorPickerDialog(
            title = "Drop Shadow Color",
            initialColor = Color(curColorInt),
            onColorSelected = { selected ->
                val opaqueColor = selected.copy(alpha = 1f).toArgb().toFloat()
                val updatedKfs = updateEffectPropertyVal(colorKfs, effectTime, opaqueColor, colorKfs.size > 1)
                val nextEffect = dropShadowEffect.copy(params = dropShadowEffect.params + ("color" to updatedKfs))
                val nextEffects = layer.effects.map { if (it.id == dropShadowEffect.id) nextEffect else it }
                onLayerUpdated(cloneLayerWithEffects(layer, nextEffects))
                showShadowColorPicker = false
            },
            onDismiss = { showShadowColorPicker = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (layer is ShapeLayer) {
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Border / Stroke", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color(layer.strokeColor))
                                .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable { showStrokePicker = true }
                                .testTag("border_stroke_color_swatch")
                        )
                    }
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
                            onValueCommitted = { newW -> onLayerUpdated(layer.copy(strokeWidth = newW)) }
                        )
                    }
                    SnappingSlider(
                        value = layer.strokeWidth,
                        onValueChange = { newW -> onLayerUpdated(layer.copy(strokeWidth = newW)) },
                        valueRange = 0f..48f,
                        paramName = "Stroke Width",
                        snapToInt = true,
                        modifier = Modifier.height(32.dp)
                    )
                }
            }
        }

        if (supportsDropShadow) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Drop Shadow", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "Soft directional shadow behind layer",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dropShadowEffect != null,
                            onCheckedChange = { enabled ->
                                if (enabled && dropShadowEffect == null) {
                                    val newEffect = EffectModel(
                                        id = "dropshadow_${System.currentTimeMillis()}",
                                        type = "DropShadow",
                                        params = mapOf(
                                            "offsetX" to listOf(Keyframe(0L, 8f)),
                                            "offsetY" to listOf(Keyframe(0L, 8f)),
                                            "blur" to listOf(Keyframe(0L, 12f)),
                                            "color" to listOf(Keyframe(0L, android.graphics.Color.BLACK.toFloat())),
                                            "opacity" to listOf(Keyframe(0L, 0.6f))
                                        )
                                    )
                                    onLayerUpdated(cloneLayerWithEffects(layer, layer.effects + newEffect))
                                } else if (!enabled && dropShadowEffect != null) {
                                    onLayerUpdated(cloneLayerWithEffects(layer, layer.effects.filterNot { it.type == "DropShadow" }))
                                }
                            },
                            modifier = Modifier.testTag("drop_shadow_switch")
                        )
                    }

                    if (dropShadowEffect != null) {
                        fun updateShadowParam(paramName: String, kfs: List<Keyframe<Float>>) {
                            val updatedEffect = dropShadowEffect.copy(params = dropShadowEffect.params + (paramName to kfs))
                            val nextEffects = layer.effects.map { if (it.id == dropShadowEffect.id) updatedEffect else it }
                            onLayerUpdated(cloneLayerWithEffects(layer, nextEffects))
                        }

                        val colorKfs = dropShadowEffect.params["color"] ?: listOf(Keyframe(0L, android.graphics.Color.BLACK.toFloat()))
                        val shadowColorInt = KeyframeInterpolator.evaluateFloat(colorKfs, effectTime, android.graphics.Color.BLACK.toFloat()).toLong().toInt()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Shadow Color", style = MaterialTheme.typography.bodyMedium)
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(shadowColorInt))
                                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    .clickable { showShadowColorPicker = true }
                                    .testTag("drop_shadow_color_swatch")
                            )
                        }

                        val offXKfs = dropShadowEffect.params["offsetX"] ?: listOf(Keyframe(0L, 8f))
                        val offX = KeyframeInterpolator.evaluateFloat(offXKfs, effectTime, 8f)
                        KeyframePropertyRow(
                            label = "Offset X",
                            value = offX,
                            min = -100f,
                            max = 100f,
                            unit = "px",
                            currentTimeMs = effectTime,
                            durationMs = totalDuration,
                            keyframes = offXKfs,
                            isAnimated = offXKfs.size > 1,
                            onValueChange = { updateShadowParam("offsetX", updateEffectPropertyVal(offXKfs, effectTime, it, offXKfs.size > 1)) },
                            onToggleKeyframe = { updateShadowParam("offsetX", toggleKeyframe(offXKfs, effectTime, offX)) },
                            onDeleteKeyframe = { updateShadowParam("offsetX", deleteKeyframe(offXKfs, it)) },
                            onUpdateCurve = { t, c -> updateShadowParam("offsetX", updateKeyframeCurve(offXKfs, t, c)) },
                            onSeek = localSeek
                        )

                        val offYKfs = dropShadowEffect.params["offsetY"] ?: listOf(Keyframe(0L, 8f))
                        val offY = KeyframeInterpolator.evaluateFloat(offYKfs, effectTime, 8f)
                        KeyframePropertyRow(
                            label = "Offset Y",
                            value = offY,
                            min = -100f,
                            max = 100f,
                            unit = "px",
                            currentTimeMs = effectTime,
                            durationMs = totalDuration,
                            keyframes = offYKfs,
                            isAnimated = offYKfs.size > 1,
                            onValueChange = { updateShadowParam("offsetY", updateEffectPropertyVal(offYKfs, effectTime, it, offYKfs.size > 1)) },
                            onToggleKeyframe = { updateShadowParam("offsetY", toggleKeyframe(offYKfs, effectTime, offY)) },
                            onDeleteKeyframe = { updateShadowParam("offsetY", deleteKeyframe(offYKfs, it)) },
                            onUpdateCurve = { t, c -> updateShadowParam("offsetY", updateKeyframeCurve(offYKfs, t, c)) },
                            onSeek = localSeek
                        )

                        val blurKfs = dropShadowEffect.params["blur"] ?: listOf(Keyframe(0L, 12f))
                        val blurVal = KeyframeInterpolator.evaluateFloat(blurKfs, effectTime, 12f)
                        KeyframePropertyRow(
                            label = "Blur Radius",
                            value = blurVal,
                            min = 0f,
                            max = 64f,
                            unit = "px",
                            currentTimeMs = effectTime,
                            durationMs = totalDuration,
                            keyframes = blurKfs,
                            isAnimated = blurKfs.size > 1,
                            onValueChange = { updateShadowParam("blur", updateEffectPropertyVal(blurKfs, effectTime, it, blurKfs.size > 1)) },
                            onToggleKeyframe = { updateShadowParam("blur", toggleKeyframe(blurKfs, effectTime, blurVal)) },
                            onDeleteKeyframe = { updateShadowParam("blur", deleteKeyframe(blurKfs, it)) },
                            onUpdateCurve = { t, c -> updateShadowParam("blur", updateKeyframeCurve(blurKfs, t, c)) },
                            onSeek = localSeek
                        )

                        val opKfs = dropShadowEffect.params["opacity"] ?: listOf(Keyframe(0L, 0.6f))
                        val opVal = KeyframeInterpolator.evaluateFloat(opKfs, effectTime, 0.6f)
                        KeyframePropertyRow(
                            label = "Shadow Opacity",
                            value = opVal,
                            min = 0f,
                            max = 1f,
                            unit = "%",
                            displayMultiplier = 100f,
                            currentTimeMs = effectTime,
                            durationMs = totalDuration,
                            keyframes = opKfs,
                            isAnimated = opKfs.size > 1,
                            onValueChange = { updateShadowParam("opacity", updateEffectPropertyVal(opKfs, effectTime, it, opKfs.size > 1)) },
                            onToggleKeyframe = { updateShadowParam("opacity", toggleKeyframe(opKfs, effectTime, opVal)) },
                            onDeleteKeyframe = { updateShadowParam("opacity", deleteKeyframe(opKfs, it)) },
                            onUpdateCurve = { t, c -> updateShadowParam("opacity", updateKeyframeCurve(opKfs, t, c)) },
                            onSeek = localSeek
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BlendingOpacityPanel(
    layer: Layer,
    currentTimeMs: Long,
    durationMs: Long,
    onTransformChanged: (Transform) -> Unit,
    onLayerUpdated: (Layer) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val t = layer.transform
    val totalDuration = durationMs.coerceAtLeast(100L)
    val localTimeMs = getEffectTime(layer, currentTimeMs)
    val localSeek: ((Long) -> Unit)? = onSeek?.let { seek -> { kfLocalMs -> seek(layer.startTimeMs + kfLocalMs) } }
    val op = KeyframeInterpolator.evaluateFloat(t.opacity, localTimeMs, 1f)
    val isOpAnimated = t.isPropertyAnimated("opacity")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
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
            onValueChange = { newVal ->
                onTransformChanged(t.copy(opacity = updatePropertyVal(t.opacity, localTimeMs, newVal, isOpAnimated)))
            },
            onToggleKeyframe = {
                onTransformChanged(t.copy(opacity = toggleKeyframe(t.opacity, localTimeMs, op)))
            },
            onDeleteKeyframe = { kfTime ->
                onTransformChanged(t.copy(opacity = deleteKeyframe(t.opacity, kfTime)))
            },
            onUpdateCurve = { kfTime, curve ->
                onTransformChanged(t.copy(opacity = updateKeyframeCurve(t.opacity, kfTime, curve)))
            },
            onSeek = localSeek
        )

        BlendingSettingsCard(layer = layer, onLayerUpdated = onLayerUpdated)
    }
}

@Composable
fun BlendingSettingsCard(
    layer: Layer,
    onLayerUpdated: (Layer) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Blending & Masking",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )

            var blendDropdownExpanded by remember { mutableStateOf(false) }
            val blendModes = listOf(
                "NORMAL" to "Normal",
                "MULTIPLY" to "Multiply",
                "SCREEN" to "Screen",
                "ADD" to "Add / Linear Dodge",
                "OVERLAY" to "Overlay",
                "DARKEN" to "Darken",
                "LIGHTEN" to "Lighten",
                "COLOR_BURN" to "Color Burn",
                "COLOR_DODGE" to "Color Dodge",
                "HARD_LIGHT" to "Hard Light",
                "SOFT_LIGHT" to "Soft Light",
                "DIFFERENCE" to "Difference",
                "EXCLUSION" to "Exclusion",
                "LINEAR_BURN" to "Linear Burn",
                "LINEAR_LIGHT" to "Linear Light",
                "MASK_ALPHA" to "Alpha Mask (Cutout)",
                "MASK_INVERTED" to "Inverted Mask"
            )

            val currentBlendName = blendModes.find { it.first == layer.blendMode }?.second ?: layer.blendMode

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Blend Mode", style = MaterialTheme.typography.bodyMedium)
                Box {
                    OutlinedButton(
                        onClick = { blendDropdownExpanded = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(currentBlendName, style = MaterialTheme.typography.bodySmall)
                    }
                    DropdownMenu(
                        expanded = blendDropdownExpanded,
                        onDismissRequest = { blendDropdownExpanded = false }
                    ) {
                        blendModes.forEach { (modeKey, modeTitle) ->
                            DropdownMenuItem(
                                text = { Text(modeTitle) },
                                onClick = {
                                    blendDropdownExpanded = false
                                    onLayerUpdated(layer.withBlendMode(modeKey))
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Mask Underlying Layers", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Clipping mask based on this layer's alpha",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = layer.isMask,
                    onCheckedChange = { isMaskChecked ->
                        onLayerUpdated(layer.withIsMask(isMaskChecked))
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeedPanel(
    layer: Layer,
    onLayerUpdated: (Layer) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Playback Speed",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TypeableValueChip(
                        value = layer.speedMultiplier,
                        label = "Speed",
                        range = 0.1f..8.0f,
                        unit = "x",
                        onValueCommitted = { newSpeed ->
                            onLayerUpdated(updateLayerSpeed(layer, newSpeed.coerceIn(0.1f, 8.0f)))
                        }
                    )
                }

                SnappingSlider(
                    value = layer.speedMultiplier.coerceIn(0.1f, 8.0f),
                    onValueChange = { newSpeed ->
                        onLayerUpdated(updateLayerSpeed(layer, newSpeed.coerceIn(0.1f, 8.0f)))
                    },
                    valueRange = 0.1f..8.0f,
                    customSnapPoints = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.5f, 2.0f, 4.0f),
                    paramName = "Speed",
                    modifier = Modifier.testTag("speed_panel_slider")
                )

                val presets = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.5f, 2.0f, 4.0f)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = abs(layer.speedMultiplier - preset) < 0.02f,
                            onClick = { onLayerUpdated(updateLayerSpeed(layer, preset)) },
                            label = { Text("${preset}x", fontSize = 12.sp) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
            }
        }

        val isVideoLayer = layer is MediaLayer && !layer.isStillImage
        val opticalFlowEnabled = layer is MediaLayer && layer.opticalFlow
        val opticalFlowActive = isVideoLayer && opticalFlowEnabled && layer.speedMultiplier < 0.99f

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
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SlowMotionVideo,
                            contentDescription = null,
                            tint = if (opticalFlowActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Optical Flow",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (opticalFlowActive) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = "Active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Switch(
                        checked = opticalFlowEnabled,
                        enabled = isVideoLayer,
                        onCheckedChange = { enabled ->
                            if (layer is MediaLayer && !layer.isStillImage) {
                                onLayerUpdated(layer.copy(opticalFlow = enabled))
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("speed_optical_flow_switch")
                    )
                }

                val helperText = when {
                    !isVideoLayer -> "Optical Flow is available for video clip layers."
                    opticalFlowActive -> "Motion-compensated frame smoothing is active for paused preview and export."
                    opticalFlowEnabled -> "Enabled — lower playback speed below 1.0x to interpolate frames."
                    else -> "Generates intermediate frames using motion estimation for smoother slow motion (below 1.0x)."
                }
                Text(
                    text = helperText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
