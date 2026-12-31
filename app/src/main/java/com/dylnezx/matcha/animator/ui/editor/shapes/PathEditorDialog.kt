package com.dylnezx.matcha.animator.ui.editor.shapes

import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dylnezx.matcha.animator.engine.vector.BezierKnot
import com.dylnezx.matcha.animator.engine.vector.BezierPath
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusFilled
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class VectorEditorMode {
    EDIT_NODES,
    ADD_NODES
}

@Composable
fun PathEditorDialog(
    initialBezierData: String,
    fillColor: Int = 0xFF88A96E.toInt(),
    strokeColor: Int = 0xFFFFFFFF.toInt(),
    strokeWidth: Float = 4f,
    timestampLabel: String? = null,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onSaveAsKeyframe: ((String) -> Unit)? = null
) {
    var path by remember {
        mutableStateOf(
            if (initialBezierData.isNotBlank()) BezierPath.fromJson(initialBezierData)
            else BezierPath.createDefaultPath()
        )
    }
    val undoHistory = remember { mutableStateListOf<BezierPath>() }
    var selectedKnotIndex by remember { mutableStateOf<Int?>(null) }
    var selectedHandle by remember { mutableStateOf<String?>(null) } // "point", "in", "out"
    var isClosed by remember { mutableStateOf(path.isClosed) }
    var snapToGrid by remember { mutableStateOf(false) }
    var editorMode by remember { mutableStateOf(VectorEditorMode.EDIT_NODES) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    fun pushUndoSnapshot() {
        val snapshot = path.deepCopy().apply { isClosed = this@apply.isClosed }
        undoHistory.add(snapshot)
        if (undoHistory.size > 25) {
            undoHistory.removeAt(0)
        }
    }

    fun snapCoord(v: Float): Float {
        return if (snapToGrid) ((v / 20f).roundToInt() * 20f) else v
    }

    fun commitPathMutation(mutate: (BezierPath) -> Unit) {
        val copy = path.deepCopy()
        copy.isClosed = isClosed
        mutate(copy)
        isClosed = copy.isClosed
        path = copy
    }

    val presets = listOf(
        "default" to "Diamond",
        "blob" to "Blob",
        "heart" to "Heart",
        "wave" to "Wave",
        "arrow" to "Arrow",
        "blank" to "Blank"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
                .clip(RoundedCornerShape(20.dp)),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header toolbar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Vector Path Editor",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            buildString {
                                append("${path.knots.size} knots • ${if (isClosed) "Closed" else "Open"}")
                                if (!timestampLabel.isNullOrBlank()) {
                                    append(" • @$timestampLabel")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                if (undoHistory.isNotEmpty()) {
                                    val prev = undoHistory.removeAt(undoHistory.lastIndex)
                                    isClosed = prev.isClosed
                                    selectedKnotIndex = null
                                    selectedHandle = null
                                    path = prev
                                }
                            },
                            enabled = undoHistory.isNotEmpty(),
                            modifier = Modifier.testTag("vector_undo_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                        }
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("vector_cancel_button")
                        ) {
                            Text("Cancel")
                        }
                        if (onSaveAsKeyframe != null) {
                            Spacer(modifier = Modifier.width(4.dp))
                            FilledTonalButton(
                                onClick = {
                                    val finalPath = path.deepCopy().apply { this.isClosed = isClosed }
                                    onSaveAsKeyframe(finalPath.toJson())
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("vector_save_keyframe_button")
                            ) {
                                Icon(KeyframeRhombusFilled, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+ Keyframe")
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Button(
                            onClick = {
                                val finalPath = path.deepCopy().apply { this.isClosed = isClosed }
                                onSave(finalPath.toJson())
                            },
                            modifier = Modifier.testTag("vector_save_button")
                        ) {
                            Text("Save")
                        }
                    }
                }

                // Mode & Preset controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = editorMode == VectorEditorMode.EDIT_NODES,
                        onClick = { editorMode = VectorEditorMode.EDIT_NODES },
                        leadingIcon = {
                            Icon(Icons.Rounded.OpenWith, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Edit Nodes") },
                        modifier = Modifier.testTag("vector_mode_edit")
                    )
                    FilterChip(
                        selected = editorMode == VectorEditorMode.ADD_NODES,
                        onClick = { editorMode = VectorEditorMode.ADD_NODES },
                        leadingIcon = {
                            Icon(Icons.Rounded.AddLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Tap to Plot") },
                        modifier = Modifier.testTag("vector_mode_add")
                    )
                    FilterChip(
                        selected = isClosed,
                        onClick = {
                            pushUndoSnapshot()
                            isClosed = !isClosed
                            commitPathMutation { it.isClosed = isClosed }
                        },
                        leadingIcon = {
                            Icon(Icons.Rounded.Loop, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(if (isClosed) "Closed" else "Open") },
                        modifier = Modifier.testTag("vector_toggle_closed")
                    )
                    FilterChip(
                        selected = snapToGrid,
                        onClick = { snapToGrid = !snapToGrid },
                        leadingIcon = {
                            Icon(Icons.Rounded.GridOn, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Grid Snap") },
                        modifier = Modifier.testTag("vector_toggle_snap")
                    )
                }

                // Vector Presets strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Presets:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    presets.forEach { (id, label) ->
                        AssistChip(
                            onClick = {
                                pushUndoSnapshot()
                                val preset = BezierPath.createPreset(id)
                                isClosed = preset.isClosed
                                selectedKnotIndex = null
                                selectedHandle = null
                                path = preset
                                if (id == "blank") {
                                    editorMode = VectorEditorMode.ADD_NODES
                                }
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag("vector_preset_$id")
                        )
                    }
                }

                // Interactive Vector Canvas
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF181A1B))
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(editorMode, snapToGrid, isClosed, path) {
                            detectTapGestures { offset ->
                                val cx = canvasSize.width / 2f
                                val cy = canvasSize.height / 2f
                                val px = snapCoord(offset.x - cx)
                                val py = snapCoord(offset.y - cy)

                                if (editorMode == VectorEditorMode.ADD_NODES) {
                                    pushUndoSnapshot()
                                    val prev = path.knots.lastOrNull()
                                    val dx = if (prev != null) (px - prev.point.x) * 0.25f else 36f
                                    val dy = if (prev != null) (py - prev.point.y) * 0.25f else 0f
                                    commitPathMutation { copy ->
                                        copy.addKnot(
                                            point = PointF(px, py),
                                            handleIn = PointF(px - dx, py - dy),
                                            handleOut = PointF(px + dx, py + dy),
                                            isCorner = false
                                        )
                                        selectedKnotIndex = copy.knots.lastIndex
                                        selectedHandle = "point"
                                    }
                                } else {
                                    // Select nearest handle or knot
                                    val hitRadius = 44f
                                    var foundIdx: Int? = null
                                    var foundHandle: String? = null
                                    for (i in path.knots.indices) {
                                        val k = path.knots[i]
                                        if (hypot(offset.x - cx - k.handleIn.x, offset.y - cy - k.handleIn.y) < hitRadius) {
                                            foundIdx = i; foundHandle = "in"; break
                                        }
                                        if (hypot(offset.x - cx - k.handleOut.x, offset.y - cy - k.handleOut.y) < hitRadius) {
                                            foundIdx = i; foundHandle = "out"; break
                                        }
                                        if (hypot(offset.x - cx - k.point.x, offset.y - cy - k.point.y) < hitRadius) {
                                            foundIdx = i; foundHandle = "point"; break
                                        }
                                    }
                                    selectedKnotIndex = foundIdx
                                    selectedHandle = foundHandle
                                }
                            }
                        }
                        .pointerInput(editorMode, snapToGrid, isClosed) {
                            var activeIdx: Int? = null
                            var activeHandle: String? = null
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    if (editorMode != VectorEditorMode.EDIT_NODES) return@detectDragGestures
                                    val cx = canvasSize.width / 2f
                                    val cy = canvasSize.height / 2f
                                    val px = startOffset.x - cx
                                    val py = startOffset.y - cy
                                    val hitRadius = 48f
                                    activeIdx = null
                                    activeHandle = null
                                    for (i in path.knots.indices) {
                                        val k = path.knots[i]
                                        if (hypot(px - k.handleIn.x, py - k.handleIn.y) < hitRadius) {
                                            activeIdx = i; activeHandle = "in"; break
                                        }
                                        if (hypot(px - k.handleOut.x, py - k.handleOut.y) < hitRadius) {
                                            activeIdx = i; activeHandle = "out"; break
                                        }
                                        if (hypot(px - k.point.x, py - k.point.y) < hitRadius) {
                                            activeIdx = i; activeHandle = "point"; break
                                        }
                                    }
                                    if (activeIdx != null) {
                                        pushUndoSnapshot()
                                        selectedKnotIndex = activeIdx
                                        selectedHandle = activeHandle
                                    }
                                },
                                onDrag = { change, _ ->
                                    val idx = activeIdx ?: return@detectDragGestures
                                    val handle = activeHandle ?: return@detectDragGestures
                                    if (idx !in path.knots.indices) return@detectDragGestures
                                    change.consume()
                                    val cx = canvasSize.width / 2f
                                    val cy = canvasSize.height / 2f
                                    val px = snapCoord(change.position.x - cx)
                                    val py = snapCoord(change.position.y - cy)
                                    commitPathMutation { copy ->
                                        val k = copy.knots[idx]
                                        when (handle) {
                                            "point" -> {
                                                val dx = px - k.point.x
                                                val dy = py - k.point.y
                                                k.point = PointF(px, py)
                                                k.handleIn = PointF(k.handleIn.x + dx, k.handleIn.y + dy)
                                                k.handleOut = PointF(k.handleOut.x + dx, k.handleOut.y + dy)
                                            }
                                            "in" -> {
                                                k.handleIn = PointF(px, py)
                                                if (!k.isCorner) {
                                                    val dx = k.point.x - px
                                                    val dy = k.point.y - py
                                                    k.handleOut = PointF(k.point.x + dx, k.point.y + dy)
                                                }
                                            }
                                            "out" -> {
                                                k.handleOut = PointF(px, py)
                                                if (!k.isCorner) {
                                                    val dx = k.point.x - px
                                                    val dy = k.point.y - py
                                                    k.handleIn = PointF(k.point.x + dx, k.point.y + dy)
                                                }
                                            }
                                        }
                                    }
                                },
                                onDragEnd = {
                                    activeIdx = null
                                    activeHandle = null
                                },
                                onDragCancel = {
                                    activeIdx = null
                                    activeHandle = null
                                }
                            )
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f

                        // Subtle 40px vector grid + center axes
                        val step = 40f
                        val gridColor = Color.White.copy(alpha = 0.06f)
                        var gx = cx % step
                        while (gx < size.width) {
                            drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), 1f)
                            gx += step
                        }
                        var gy = cy % step
                        while (gy < size.height) {
                            drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), 1f)
                            gy += step
                        }
                        drawLine(Color.White.copy(alpha = 0.14f), Offset(cx, 0f), Offset(cx, size.height), 1.5f)
                        drawLine(Color.White.copy(alpha = 0.14f), Offset(0f, cy), Offset(size.width, cy), 1.5f)

                        if (path.knots.isNotEmpty()) {
                            val renderPath = path.deepCopy().apply { this.isClosed = isClosed }
                            val composePath = renderPath.toAndroidPath(offsetX = cx, offsetY = cy).asComposePath()
                            if (isClosed && android.graphics.Color.alpha(fillColor) > 0) {
                                drawPath(
                                    path = composePath,
                                    color = Color(fillColor).copy(alpha = 0.45f),
                                    style = Fill
                                )
                            }
                            drawPath(
                                path = composePath,
                                color = if (android.graphics.Color.alpha(strokeColor) > 0) Color(strokeColor) else Color.White,
                                style = Stroke(width = strokeWidth.coerceAtLeast(3f))
                            )
                        }

                        // Draw knots & tangent handles
                        path.knots.forEachIndexed { i, k ->
                            val isSelectedKnot = i == selectedKnotIndex
                            val pColor = if (isSelectedKnot && selectedHandle == "point") Color(0xFFFFD54F) else if (isSelectedKnot) Color(0xFFAED581) else Color.White
                            val inColor = if (isSelectedKnot && selectedHandle == "in") Color.Cyan else Color(0xFF80CBC4)
                            val outColor = if (isSelectedKnot && selectedHandle == "out") Color.Cyan else Color(0xFF80CBC4)

                            val pt = Offset(k.point.x + cx, k.point.y + cy)
                            val hIn = Offset(k.handleIn.x + cx, k.handleIn.y + cy)
                            val hOut = Offset(k.handleOut.x + cx, k.handleOut.y + cy)

                            drawLine(Color.White.copy(alpha = 0.35f), pt, hIn, 2f)
                            drawLine(Color.White.copy(alpha = 0.35f), pt, hOut, 2f)

                            drawCircle(inColor, 10f, hIn)
                            drawCircle(outColor, 10f, hOut)
                            drawCircle(pColor, if (isSelectedKnot) 15f else 12f, pt)
                        }
                    }

                    if (path.knots.isEmpty()) {
                        Text(
                            text = "Tap anywhere on the canvas to plot vector nodes",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                }

                // Bottom Knot Inspector Bar
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val idx = selectedKnotIndex
                    if (idx != null && idx in path.knots.indices) {
                        val knot = path.knots[idx]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Node ${idx + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            FilterChip(
                                selected = knot.isCorner,
                                onClick = {
                                    pushUndoSnapshot()
                                    commitPathMutation { copy ->
                                        val k = copy.knots[idx]
                                        val newCorner = !k.isCorner
                                        k.isCorner = newCorner
                                        if (!newCorner) {
                                            // Restore smooth mirrored tangents when switching back to smooth
                                            val dx = k.handleOut.x - k.point.x
                                            val dy = k.handleOut.y - k.point.y
                                            if (hypot(dx, dy) > 2f) {
                                                k.handleIn = PointF(k.point.x - dx, k.point.y - dy)
                                            } else {
                                                k.handleIn = PointF(k.point.x - 45f, k.point.y)
                                                k.handleOut = PointF(k.point.x + 45f, k.point.y)
                                            }
                                        }
                                    }
                                },
                                label = { Text(if (knot.isCorner) "Corner" else "Smooth") },
                                modifier = Modifier.testTag("vector_knot_corner_toggle")
                            )
                            val canSplit = path.knots.size >= 2 && (idx < path.knots.lastIndex || isClosed)
                            if (canSplit) {
                                OutlinedButton(
                                    onClick = {
                                        pushUndoSnapshot()
                                        commitPathMutation { copy ->
                                            val inserted = copy.splitSegmentAfter(idx)
                                            if (inserted != null) {
                                                selectedKnotIndex = inserted
                                                selectedHandle = "point"
                                            }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("vector_split_segment_button")
                                ) {
                                    Text("Split After")
                                }
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    pushUndoSnapshot()
                                    commitPathMutation { copy ->
                                        copy.knots.removeAt(idx)
                                    }
                                    selectedKnotIndex = null
                                    selectedHandle = null
                                },
                                modifier = Modifier.testTag("vector_delete_knot_button")
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete Node",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (editorMode == VectorEditorMode.ADD_NODES)
                                    "Tap canvas to append vector points"
                                else
                                    "Drag any node or handle to reshape curve",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = {
                                    pushUndoSnapshot()
                                    commitPathMutation { copy ->
                                        copy.addKnot(
                                            point = PointF(0f, 0f),
                                            handleIn = PointF(-45f, 0f),
                                            handleOut = PointF(45f, 0f)
                                        )
                                        selectedKnotIndex = copy.knots.lastIndex
                                        selectedHandle = "point"
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("vector_add_point_button")
                            ) {
                                Text("+ Point")
                            }
                        }
                    }
                }
            }
        }
    }
}
