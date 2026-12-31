package com.dylnezx.matcha.animator.ui.editor.keyframe

import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dylnezx.matcha.animator.data.model.SpeedCurve
import com.dylnezx.matcha.animator.data.project.CurvePreset
import com.dylnezx.matcha.animator.data.project.CurvePresetManager
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import kotlin.math.roundToInt

object SpeedCurveClipboard {
    var copiedCurve: SpeedCurve? = null
}

@Composable
fun SpeedCurveGraphEditorDialog(
    curve: SpeedCurve,
    onCurveSelected: (SpeedCurve) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Easing Curve Editor",
    headerContent: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current

    fun resolveInitialParams(c: SpeedCurve): Pair<Float, Float> {
        val def = SpeedCurve.defaultFor(c.type)
        val p1 = if (c.param1 > 0f) c.param1 else def.param1
        val p2 = if (c.param2 > 0f) c.param2 else def.param2
        return p1 to p2
    }

    fun resolveInitialHandles(c: SpeedCurve): FloatArray {
        val def = SpeedCurve.defaultFor(c.type)
        return if (c.type == SpeedCurve.Type.CUSTOM) {
            floatArrayOf(c.cp1x, c.cp1y, c.cp2x, c.cp2y)
        } else {
            floatArrayOf(def.cp1x, def.cp1y, def.cp2x, def.cp2y)
        }
    }

    var selectedType by remember { mutableStateOf(curve.type) }
    val initHandles = remember(curve) { resolveInitialHandles(curve) }
    val initParams = remember(curve) { resolveInitialParams(curve) }

    var cp1x by remember { mutableFloatStateOf(initHandles[0]) }
    var cp1y by remember { mutableFloatStateOf(initHandles[1]) }
    var cp2x by remember { mutableFloatStateOf(initHandles[2]) }
    var cp2y by remember { mutableFloatStateOf(initHandles[3]) }
    var param1 by remember { mutableFloatStateOf(initParams.first) }
    var param2 by remember { mutableFloatStateOf(initParams.second) }

    // Sync editor state if the parent switches keyframe/property transition while open
    LaunchedEffect(curve) {
        selectedType = curve.type
        val h = resolveInitialHandles(curve)
        val p = resolveInitialParams(curve)
        cp1x = h[0]; cp1y = h[1]; cp2x = h[2]; cp2y = h[3]
        param1 = p.first; param2 = p.second
    }

    var presets by remember { mutableStateOf(CurvePresetManager.getAllPresets(context)) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    val activeCurve = remember(selectedType, cp1x, cp1y, cp2x, cp2y, param1, param2) {
        when (selectedType) {
            SpeedCurve.Type.CUSTOM -> SpeedCurve(SpeedCurve.Type.CUSTOM, cp1x, cp1y, cp2x, cp2y)
            SpeedCurve.Type.ELASTIC, SpeedCurve.Type.WAVE -> SpeedCurve(selectedType, param1 = param1, param2 = param2)
            SpeedCurve.Type.STEPS -> SpeedCurve(SpeedCurve.Type.STEPS, param1 = param1)
            else -> SpeedCurve(selectedType)
        }
    }

    fun applyCurveToEditor(target: SpeedCurve) {
        selectedType = target.type
        val h = resolveInitialHandles(target)
        val p = resolveInitialParams(target)
        cp1x = h[0]; cp1y = h[1]; cp2x = h[2]; cp2y = h[3]
        param1 = p.first; param2 = p.second
    }

    val infiniteTransition = rememberInfiniteTransition(label = "curve_preview")
    val rawPreviewPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "preview_t"
    )
    val previewT = rawPreviewPhase.coerceIn(0f, 1f)
    val previewEased = KeyframeInterpolator.evaluateCurve(activeCurve, previewT)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 460.dp)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header: Title + Copy/Paste + Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                SpeedCurveClipboard.copiedCurve = activeCurve.copy()
                                Toast.makeText(context, "Curve copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("copy_curve_button")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Curve", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                SpeedCurveClipboard.copiedCurve?.let { copied ->
                                    applyCurveToEditor(copied)
                                }
                            },
                            enabled = SpeedCurveClipboard.copiedCurve != null,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("paste_curve_button")
                        ) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = "Paste Curve", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("close_curve_editor_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Close", modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // Optional keyframe/property selector provided by TimelineView
                if (headerContent != null) {
                    headerContent()
                }

                // Curve Type Selector (Linear, Ease In, Ease Out, In-Out, Elastic, Wave, Steps, Bezier)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SpeedCurve.Type.entries.forEach { type ->
                        val label = when (type) {
                            SpeedCurve.Type.LINEAR -> "Linear"
                            SpeedCurve.Type.EASE_IN -> "Ease In"
                            SpeedCurve.Type.EASE_OUT -> "Ease Out"
                            SpeedCurve.Type.EASE_IN_OUT -> "In-Out"
                            SpeedCurve.Type.ELASTIC -> "Elastic"
                            SpeedCurve.Type.WAVE -> "Wave"
                            SpeedCurve.Type.STEPS -> "Steps"
                            SpeedCurve.Type.CUSTOM -> "Bézier"
                        }
                        FilterChip(
                            selected = selectedType == type,
                            onClick = {
                                val def = SpeedCurve.defaultFor(type)
                                selectedType = type
                                if (type != SpeedCurve.Type.CUSTOM) {
                                    cp1x = def.cp1x; cp1y = def.cp1y; cp2x = def.cp2x; cp2y = def.cp2y
                                    if (def.param1 > 0f) param1 = def.param1
                                    if (def.param2 > 0f) param2 = def.param2
                                }
                            },
                            label = {
                                Text(label, style = MaterialTheme.typography.labelSmall)
                            },
                            leadingIcon = {
                                MiniCurveTypeIcon(
                                    curve = SpeedCurve.defaultFor(type),
                                    color = if (selectedType == type) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            modifier = Modifier.testTag("curve_type_${type.name}")
                        )
                    }
                }

                // Interactive Easing Graph Canvas (supports y in -0.45..1.45 for elastic/wave/overshoot)
                val minY = -0.45f
                val maxY = 1.45f
                val ySpan = maxY - minY
                val supportsHandleDrag = selectedType == SpeedCurve.Type.CUSTOM ||
                    selectedType == SpeedCurve.Type.LINEAR ||
                    selectedType == SpeedCurve.Type.EASE_IN ||
                    selectedType == SpeedCurve.Type.EASE_OUT ||
                    selectedType == SpeedCurve.Type.EASE_IN_OUT

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF16181D))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 18.dp)
                            .pointerInput(selectedType) {
                                if (supportsHandleDrag) {
                                    detectDragGestures { change, _ ->
                                        change.consume()
                                        if (selectedType != SpeedCurve.Type.CUSTOM) {
                                            selectedType = SpeedCurve.Type.CUSTOM
                                        }
                                        val pos = change.position
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val normX = (pos.x / w).coerceIn(0f, 1f)
                                        val normY = (maxY - (pos.y / h) * ySpan).coerceIn(minY, maxY)

                                        val d1 = (normX - cp1x) * (normX - cp1x) + (normY - cp1y) * (normY - cp1y)
                                        val d2 = (normX - cp2x) * (normX - cp2x) + (normY - cp2y) * (normY - cp2y)

                                        if (d1 < d2) {
                                            cp1x = normX
                                            cp1y = normY
                                        } else {
                                            cp2x = normX
                                            cp2y = normY
                                        }
                                    }
                                }
                            }
                    ) {
                        val w = size.width
                        val h = size.height
                        fun toCanvasY(yVal: Float): Float = ((maxY - yVal) / ySpan) * h

                        val y0 = toCanvasY(0f)
                        val yHalf = toCanvasY(0.5f)
                        val y1 = toCanvasY(1f)

                        // Subgrid
                        val subtleGrid = Color.White.copy(alpha = 0.07f)
                        val baseLineColor = Color.White.copy(alpha = 0.22f)
                        val dashed = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)

                        drawLine(subtleGrid, Offset(w * 0.25f, 0f), Offset(w * 0.25f, h), strokeWidth = 1.dp.toPx())
                        drawLine(subtleGrid, Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), strokeWidth = 1.dp.toPx())
                        drawLine(subtleGrid, Offset(w * 0.75f, 0f), Offset(w * 0.75f, h), strokeWidth = 1.dp.toPx())
                        drawLine(subtleGrid, Offset(0f, yHalf), Offset(w, yHalf), strokeWidth = 1.dp.toPx())

                        // 0% and 100% reference lines + linear diagonal
                        drawLine(baseLineColor, Offset(0f, y0), Offset(w, y0), strokeWidth = 1.dp.toPx(), pathEffect = dashed)
                        drawLine(baseLineColor, Offset(0f, y1), Offset(w, y1), strokeWidth = 1.dp.toPx(), pathEffect = dashed)
                        drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, y0), Offset(w, y1), strokeWidth = 1.dp.toPx(), pathEffect = dashed)

                        // Sampled mathematical curve (accurate for all types: Linear, Ease, Elastic, Wave, Steps, Bezier)
                        val steps = 96
                        val curvePath = Path()
                        val fillPath = Path()
                        for (i in 0..steps) {
                            val t = i.toFloat() / steps.toFloat()
                            val yVal = KeyframeInterpolator.evaluateCurve(activeCurve, t)
                            val px = t * w
                            val py = toCanvasY(yVal)
                            if (i == 0) {
                                curvePath.moveTo(px, py)
                                fillPath.moveTo(px, y0)
                                fillPath.lineTo(px, py)
                            } else {
                                curvePath.lineTo(px, py)
                                fillPath.lineTo(px, py)
                            }
                        }
                        fillPath.lineTo(w, y0)
                        fillPath.close()

                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(Color(0xFF69F0AE).copy(alpha = 0.20f), Color.Transparent),
                                startY = y1,
                                endY = y0
                            )
                        )
                        drawPath(
                            path = curvePath,
                            color = Color(0xFF69F0AE),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        )

                        // Bezier control handles when editing Bezier/Ease curves
                        if (supportsHandleDrag) {
                            val p0 = Offset(0f, y0)
                            val p1 = Offset(cp1x * w, toCanvasY(cp1y))
                            val p2 = Offset(cp2x * w, toCanvasY(cp2y))
                            val p3 = Offset(w, y1)

                            drawLine(Color(0xFF00E5FF).copy(alpha = 0.55f), p0, p1, strokeWidth = 2.dp.toPx())
                            drawLine(Color(0xFFFF4081).copy(alpha = 0.55f), p3, p2, strokeWidth = 2.dp.toPx())

                            drawCircle(Color(0xFF00E5FF), radius = 6.5.dp.toPx(), center = p1)
                            drawCircle(Color.White, radius = 2.5.dp.toPx(), center = p1)
                            drawCircle(Color(0xFFFF4081), radius = 6.5.dp.toPx(), center = p2)
                            drawCircle(Color.White, radius = 2.5.dp.toPx(), center = p2)
                        }

                        // Endpoints
                        drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(0f, y0))
                        drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(w, y1))

                        // Live animated motion dot traveling along the curve
                        val dotPos = Offset(previewT * w, toCanvasY(previewEased))
                        drawCircle(Color(0xFF69F0AE).copy(alpha = 0.35f), radius = 9.dp.toPx(), center = dotPos)
                        drawCircle(Color.White, radius = 4.5.dp.toPx(), center = dotPos)
                    }

                    // Coordinate / Parameter HUD badge
                    val hudText = when (selectedType) {
                        SpeedCurve.Type.ELASTIC -> "Bounce: ${String.format("%.2f", param1)}  Freq: ${String.format("%.1f", param2)}"
                        SpeedCurve.Type.WAVE -> "Amp: ${String.format("%.2f", param1)}  Cycles: ${String.format("%.1f", param2)}"
                        SpeedCurve.Type.STEPS -> "Steps: ${param1.roundToInt().coerceIn(2, 16)}"
                        else -> "P1(${String.format("%.2f", cp1x)}, ${String.format("%.2f", cp1y)})  P2(${String.format("%.2f", cp2x)}, ${String.format("%.2f", cp2y)})"
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = hudText,
                            fontSize = 10.sp,
                            color = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                // Live Linear Motion Preview Bar (shows physical feel of easing)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Preview",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(18.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val trackStart = size.width * 0.12f
                            val trackEnd = size.width * 0.88f
                            val x = trackStart + (trackEnd - trackStart) * previewEased
                            drawLine(
                                color = Color.Gray.copy(alpha = 0.35f),
                                start = Offset(trackStart, size.height / 2f),
                                end = Offset(trackEnd, size.height / 2f),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                            drawCircle(
                                color = Color(0xFF69F0AE),
                                radius = 5.dp.toPx(),
                                center = Offset(x, size.height / 2f)
                            )
                        }
                    }
                }

                // Contextual Parameter Sliders for Elastic / Wave / Steps
                when (selectedType) {
                    SpeedCurve.Type.ELASTIC -> {
                        CurveParamSlider(
                            label = "Bounciness",
                            value = param1.coerceIn(0.3f, 2.0f),
                            valueRange = 0.3f..2.0f,
                            displayValue = String.format("%.2f", param1),
                            onValueChange = { param1 = it },
                            testTag = "elastic_bounciness_slider"
                        )
                        CurveParamSlider(
                            label = "Oscillations",
                            value = param2.coerceIn(1f, 7f),
                            valueRange = 1f..7f,
                            displayValue = String.format("%.1f", param2),
                            onValueChange = { param2 = it },
                            testTag = "elastic_frequency_slider"
                        )
                    }
                    SpeedCurve.Type.WAVE -> {
                        CurveParamSlider(
                            label = "Amplitude",
                            value = param1.coerceIn(0.05f, 0.6f),
                            valueRange = 0.05f..0.6f,
                            displayValue = String.format("%.2f", param1),
                            onValueChange = { param1 = it },
                            testTag = "wave_amplitude_slider"
                        )
                        CurveParamSlider(
                            label = "Cycles",
                            value = param2.coerceIn(1f, 8f),
                            valueRange = 1f..8f,
                            displayValue = String.format("%.1f", param2),
                            onValueChange = { param2 = it },
                            testTag = "wave_cycles_slider"
                        )
                    }
                    SpeedCurve.Type.STEPS -> {
                        val intSteps = param1.roundToInt().coerceIn(2, 16)
                        CurveParamSlider(
                            label = "Step Count",
                            value = intSteps.toFloat(),
                            valueRange = 2f..16f,
                            displayValue = "$intSteps",
                            onValueChange = { param1 = it.roundToInt().toFloat() },
                            testTag = "steps_count_slider"
                        )
                    }
                    else -> {
                        Text(
                            text = "Tip: Drag cyan & pink handles on the graph (supports overshoot)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Customised Curve Presets Section
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Curve Presets",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        FilledTonalButton(
                            onClick = {
                                newPresetName = ""
                                showSavePresetDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(30.dp)
                                .testTag("save_curve_preset_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save Preset", fontSize = 11.sp)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presets.forEach { preset ->
                            CurvePresetChip(
                                preset = preset,
                                onSelect = { applyCurveToEditor(preset.curve) },
                                onDelete = if (!preset.isBuiltIn) {
                                    {
                                        CurvePresetManager.deleteCustomPreset(context, preset.id)
                                        presets = CurvePresetManager.getAllPresets(context)
                                    }
                                } else null
                            )
                        }
                    }
                }

                // Apply Button
                Button(
                    onClick = {
                        onCurveSelected(activeCurve)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("apply_curve_button")
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Apply Easing Curve")
                }
            }
        }
    }

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = { Text("Save Custom Curve Preset") },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text("Preset Name") },
                    placeholder = { Text("e.g. Snappy Pop") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("preset_name_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val saved = CurvePresetManager.saveCustomPreset(context, newPresetName, activeCurve)
                        presets = CurvePresetManager.getAllPresets(context)
                        showSavePresetDialog = false
                        Toast.makeText(context, "Saved \"${saved.name}\"", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.testTag("confirm_save_preset_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun MiniCurveTypeIcon(
    curve: SpeedCurve,
    color: Color
) {
    Canvas(modifier = Modifier.size(14.dp)) {
        val w = size.width
        val h = size.height
        val path = Path()
        val steps = 16
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val y = KeyframeInterpolator.evaluateCurve(curve, t).coerceIn(-0.25f, 1.25f)
            val px = t * w
            val py = h * (1f - ((y + 0.15f) / 1.3f))
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, color = color, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun CurveParamSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    displayValue: String,
    onValueChange: (Float) -> Unit,
    testTag: String
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            TypeableValueChip(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                label = label,
                range = valueRange,
                formattedText = displayValue,
                onValueCommitted = onValueChange
            )
        }
        SnappingSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            paramName = label,
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .testTag(testTag)
        )
    }
}

@Composable
private fun CurvePresetChip(
    preset: CurvePreset,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (preset.isBuiltIn) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
        },
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect)
            .testTag("curve_preset_chip_${preset.id}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            MiniCurveTypeIcon(
                curve = preset.curve,
                color = if (preset.isBuiltIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimaryContainer
            )
            if (!preset.isBuiltIn) {
                Icon(
                    imageVector = Icons.Filled.Bookmark,
                    contentDescription = "Custom Preset",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp)
                )
            }
            Text(
                text = preset.name,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (preset.isBuiltIn) FontWeight.Medium else FontWeight.SemiBold,
                color = if (preset.isBuiltIn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimaryContainer
            )
            if (onDelete != null) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDelete)
                        .testTag("delete_curve_preset_${preset.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Delete preset",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
    }
}
