package com.dylnezx.matcha.animator.ui.editor.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Polyline
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.ui.editor.keyframe.collectLayerAnimatableTracks
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val RhombusShape = GenericShape { size, _ ->
    moveTo(size.width / 2f, 0f)
    lineTo(size.width, size.height / 2f)
    lineTo(size.width / 2f, size.height)
    lineTo(0f, size.height / 2f)
    close()
}

@Composable
fun InteractiveLayerTrackBar(
    layer: Layer,
    depth: Int = 0,
    totalDurationMs: Long,
    viewportWidthPx: Int,
    pxPerMs: Float,
    currentTimeProvider: () -> Long,
    isPlaying: Boolean = false,
    trackHeightDp: Float = 24f,
    isTrackExpanded: Boolean = false,
    onToggleTrackExpand: () -> Unit = {},
    isSelected: Boolean,
    isMultiSelectMode: Boolean = false,
    projectFps: Int = 30,
    bpm: Float = 120f,
    beatsAndMeasuresEnabled: Boolean = false,
    snapEnabled: Boolean = true,
    clipEditMode: Boolean = true,
    markers: List<TimelineMarker> = emptyList(),
    onSelect: () -> Unit,
    onToggleVisibility: () -> Unit = {},
    onToggleGroupExpand: (() -> Unit)? = null,
    onLongPress: () -> Unit = {},
    onLayerUpdated: (Layer) -> Unit,
    onLiveTimingChanged: (startMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onLiveTimingCleared: () -> Unit = {},
    onPanTimeline: (Float) -> Unit = {},
    onPanTimelineFling: (Float) -> Unit = {},
    onReorderDragStart: () -> Unit = {},
    onReorderDrag: (Float) -> Unit = {},
    onReorderDragEnd: () -> Unit = {},
    onReorderDragCancel: () -> Unit = {},
    isReorderingThisRow: Boolean = false,
    reorderOffsetYPx: Float = 0f,
    onDelete: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val currentLayer by rememberUpdatedState(layer)
    val currentTotalDurationMs by rememberUpdatedState(totalDurationMs)
    val currentPxPerMs by rememberUpdatedState(pxPerMs)
    val currentClipEditMode by rememberUpdatedState(clipEditMode)
    val currentMarkers by rememberUpdatedState(markers)
    val currentOnPan by rememberUpdatedState(onPanTimeline)
    val currentOnPanFling by rememberUpdatedState(onPanTimelineFling)
    val currentOnReorderStart by rememberUpdatedState(onReorderDragStart)
    val currentOnReorderDrag by rememberUpdatedState(onReorderDrag)
    val currentOnReorderEnd by rememberUpdatedState(onReorderDragEnd)
    val currentOnReorderCancel by rememberUpdatedState(onReorderDragCancel)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnLongPress by rememberUpdatedState(onLongPress)

    val currentOnLiveTimingChanged by rememberUpdatedState(onLiveTimingChanged)
    val currentOnLiveTimingCleared by rememberUpdatedState(onLiveTimingCleared)

    var draggingStart by remember(layer.id) { mutableLongStateOf(layer.startTimeMs) }
    var draggingDuration by remember(layer.id) { mutableLongStateOf(layer.durationMs) }
    var isDraggingTiming by remember(layer.id) { mutableStateOf(false) }
    var isDraggingRightHandle by remember(layer.id) { mutableStateOf(false) }

    LaunchedEffect(layer.startTimeMs, layer.durationMs, isDraggingTiming) {
        if (!isDraggingTiming) {
            draggingStart = layer.startTimeMs
            draggingDuration = layer.durationMs
        }
    }

    DisposableEffect(layer.id) {
        onDispose { currentOnLiveTimingCleared() }
    }

    val safeViewportPx = viewportWidthPx.coerceAtLeast(1).toFloat()
    val safePxPerMs = pxPerMs.coerceAtLeast(MIN_PX_PER_MS)
    val minBarPx = with(density) { 44.dp.toPx() }
    val leftHandleWidthPx = with(density) { 20.dp.toPx() }

    val trackColor = when (layer) {
        is MediaLayer -> if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
        is ShapeLayer -> if (isSelected) Color(0xFFFF9800) else Color(0xFFFFB74D)
        is TextLayer -> if (isSelected) Color(0xFFE91E63) else Color(0xFFF48FB1)
        is AudioLayer -> if (isSelected) Color(0xFF88A96E) else Color(0xFFA5C492)
        is MidiNoteLayer -> if (isSelected) Color(0xFF7E57C2) else Color(0xFFB39DDB)
        is Model3DLayer -> if (isSelected) Color(0xFF00ACC1) else Color(0xFF4DD0E1)
        is GroupLayer -> if (isSelected) Color(0xFF5C6BC0) else Color(0xFF7986CB)
    }

    val mainHeightDp = trackHeightDp.coerceIn(20f, 140f)
    val mainHeightPx = with(density) { mainHeightDp.dp.toPx() }
    val pillSlotHeightDp = mainHeightDp * 1.13f
    val expandedExtraDp = if (isTrackExpanded) (mainHeightDp * 1.5f).coerceAtLeast(36f) else 0f
    val totalRowHeightDp = (pillSlotHeightDp + expandedExtraDp).dp
    val clipCornerDp = (mainHeightDp * 0.10f).coerceIn(2f, 6f).dp
    val clipShape = RoundedCornerShape(clipCornerDp)
    val pillRightEdgePx = with(density) { (computeHeaderPillWidthDp(mainHeightDp) + depth * 8f).dp.toPx() }
    val labelInsetPx = with(density) { (mainHeightDp * 0.61f).coerceIn(10f, 18f).dp.toPx() }
    val gripWidthDp = (mainHeightDp * 0.35f).coerceIn(8f, 16f).dp
    val gripCenterFromRightPx = with(density) { 9.dp.toPx() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(totalRowHeightDp)
            .then(
                if (isReorderingThisRow) {
                    Modifier
                        .zIndex(10f)
                        .graphicsLayer {
                            translationY = reorderOffsetYPx
                            scaleX = 1.01f
                            scaleY = 1.01f
                        }
                } else {
                    Modifier
                }
            )
    ) {
        // Main track row (pill height slot so pill overhang never clips; clip centered vertically at H)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(pillSlotHeightDp.dp)
        ) {
            // Full-width clip lane (no left gutter, no depth indent on clips, plain background)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(mainHeightDp.dp)
                    .align(Alignment.CenterStart)
                    .clipToBounds()
                    .pointerInput(layer.id, safePxPerMs) {
                        val velocityTracker = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                val vx = velocityTracker.calculateVelocity().x
                                currentOnPanFling(vx)
                            }
                        ) { change, dragAmount ->
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            currentOnPan(dragAmount)
                        }
                    }
            ) {
                // Virtualized Clip Bar placed & bounded in layout phase (0 recompositions during playback)
                Box(
                    modifier = Modifier
                        .height(mainHeightDp.dp)
                        .layout { measurable, _ ->
                            val nowMs = currentTimeProvider()
                            val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                            val barStartPx = ((draggingStart - leftEdgeMs) * safePxPerMs).toFloat()
                            val displayBarWidthPx = (draggingDuration * safePxPerMs).coerceAtLeast(minBarPx)
                            val barEndPx = barStartPx + displayBarWidthPx
                            val isVisible = barEndPx >= -40f && barStartPx <= safeViewportPx + 40f
                            val hPx = mainHeightPx.roundToInt().coerceAtLeast(1)
                            if (!isVisible) {
                                measurable.measure(Constraints.fixed(0, hPx))
                                layout(0, hPx) {}
                            } else {
                                val clippedLeftPx = barStartPx.coerceIn(-40f, safeViewportPx)
                                val clippedRightPx = barEndPx.coerceIn(0f, safeViewportPx + 40f)
                                val clippedWidthPx = (clippedRightPx - clippedLeftPx).roundToInt().coerceAtLeast(1)
                                val placeable = measurable.measure(Constraints.fixed(clippedWidthPx, hPx))
                                layout(clippedWidthPx, hPx) {
                                    placeable.placeRelative(clippedLeftPx.roundToInt(), 0)
                                }
                            }
                        }
                        .clip(clipShape)
                        .then(
                            if (isSelected) {
                                Modifier.border(
                                    width = 1.5.dp,
                                    color = Color.White.copy(alpha = 0.85f),
                                    shape = clipShape
                                )
                            } else {
                                Modifier
                            }
                        )
                        .testTag("layer_track_${layer.id}")
                        .pointerInput(layer.id) {
                            detectTapGestures(
                                onTap = { currentOnSelect() },
                                onLongPress = { currentOnLongPress() }
                            )
                        }
                        .pointerInput(
                            layer.id,
                            safePxPerMs,
                            beatsAndMeasuresEnabled,
                            bpm,
                            projectFps,
                            snapEnabled,
                            clipEditMode,
                            markers
                        ) {
                            var rawStartMsFloat = currentLayer.startTimeMs.toFloat()
                            var initialStart = currentLayer.startTimeMs
                            var initialDuration = currentLayer.durationMs
                            val panVelocityTracker = VelocityTracker()
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    rawStartMsFloat = currentLayer.startTimeMs.toFloat()
                                    initialStart = currentLayer.startTimeMs
                                    initialDuration = currentLayer.durationMs
                                    isDraggingTiming = currentClipEditMode
                                },
                                onDragEnd = {
                                    if (currentClipEditMode) {
                                        val updated = moveLayerTiming(currentLayer, draggingStart)
                                        isDraggingTiming = false
                                        if (updated != currentLayer) {
                                            onLayerUpdated(updated)
                                        }
                                        currentOnLiveTimingCleared()
                                    } else {
                                        isDraggingTiming = false
                                        currentOnLiveTimingCleared()
                                        currentOnPanFling(panVelocityTracker.calculateVelocity().x)
                                    }
                                },
                                onDragCancel = {
                                    isDraggingTiming = false
                                    draggingStart = initialStart
                                    draggingDuration = initialDuration
                                    currentOnLiveTimingCleared()
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                if (!currentClipEditMode) {
                                    panVelocityTracker.addPosition(change.uptimeMillis, change.position)
                                    currentOnPan(dragAmount)
                                    return@detectHorizontalDragGestures
                                }
                                isDraggingTiming = true
                                val pxScale = currentPxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                                val msDelta = dragAmount / pxScale
                                rawStartMsFloat = (rawStartMsFloat + msDelta).coerceAtLeast(0f)
                                val newStart = applySnapping(
                                    timeMs = rawStartMsFloat.roundToLong(),
                                    fps = projectFps,
                                    beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                    bpm = bpm,
                                    pxPerMs = pxScale,
                                    snapEnabled = snapEnabled,
                                    markers = currentMarkers
                                ).coerceAtLeast(0L)
                                draggingStart = newStart
                                currentOnLiveTimingChanged(newStart, draggingDuration)
                            }
                        }
                ) {
                    // Clip content canvas (filmstrip / dense waveform / flat bar + keyframe diamonds)
                    TimelineClipVisualCanvas(
                        layer = layer,
                        context = context,
                        viewportWidthPx = viewportWidthPx,
                        pxPerMs = safePxPerMs,
                        displayStartMs = draggingStart,
                        displayDurationMs = draggingDuration,
                        mainHeightPx = mainHeightPx,
                        currentTimeProvider = currentTimeProvider,
                        isPlaying = isPlaying,
                        bpm = bpm,
                        beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                        trackColor = trackColor,
                        isSelected = isSelected
                    )

                    // Left trim handle (only when clipEditMode and left edge is onscreen)
                    if (clipEditMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .layout { measurable, _ ->
                                    val nowMs = currentTimeProvider()
                                    val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                                    val barStartPx = ((draggingStart - leftEdgeMs) * safePxPerMs).toFloat()
                                    val hPx = mainHeightPx.roundToInt().coerceAtLeast(1)
                                    if (barStartPx < -24f) {
                                        measurable.measure(Constraints.fixed(0, hPx))
                                        layout(0, hPx) {}
                                    } else {
                                        val wPx = leftHandleWidthPx.roundToInt().coerceAtLeast(1)
                                        val p = measurable.measure(Constraints.fixed(wPx, hPx))
                                        layout(wPx, hPx) { p.placeRelative(0, 0) }
                                    }
                                }
                                .background(Color.White.copy(alpha = if (isSelected) 0.35f else 0.2f))
                                .pointerInput(
                                    layer.id,
                                    safePxPerMs,
                                    beatsAndMeasuresEnabled,
                                    bpm,
                                    projectFps,
                                    snapEnabled,
                                    markers
                                ) {
                                    var rawStartMsFloat = currentLayer.startTimeMs.toFloat()
                                    var initialStart = currentLayer.startTimeMs
                                    var initialDuration = currentLayer.durationMs
                                    var initialEnd = currentLayer.startTimeMs + currentLayer.durationMs
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            rawStartMsFloat = currentLayer.startTimeMs.toFloat()
                                            initialStart = currentLayer.startTimeMs
                                            initialDuration = currentLayer.durationMs
                                            initialEnd = currentLayer.startTimeMs + currentLayer.durationMs
                                            isDraggingTiming = true
                                        },
                                        onDragEnd = {
                                            val ctx = RetimeContext(bpm, beatsAndMeasuresEnabled, projectFps)
                                            val result = retimeLayer(
                                                currentLayer,
                                                draggingStart,
                                                draggingStart + draggingDuration,
                                                ctx
                                            )
                                            isDraggingTiming = false
                                            if (result != null && result.layer != currentLayer) {
                                                onLayerUpdated(result.layer)
                                            } else {
                                                draggingStart = initialStart
                                                draggingDuration = initialDuration
                                            }
                                            currentOnLiveTimingCleared()
                                        },
                                        onDragCancel = {
                                            isDraggingTiming = false
                                            draggingStart = initialStart
                                            draggingDuration = initialDuration
                                            currentOnLiveTimingCleared()
                                        }
                                    ) { change, dragAmount ->
                                        change.consume()
                                        val ctx = RetimeContext(bpm, beatsAndMeasuresEnabled, projectFps)
                                        val pxScale = currentPxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                                        val msDelta = dragAmount / pxScale
                                        val minStart = computeMinAllowedStartMs(currentLayer, ctx)
                                        val maxStart = (initialEnd - ctx.minLayerDurationMs).coerceAtLeast(minStart)
                                        rawStartMsFloat = (rawStartMsFloat + msDelta).coerceIn(minStart.toFloat(), maxStart.toFloat())
                                        val rawStartLong = rawStartMsFloat.roundToLong()
                                        val loopSnappedDur = snapLoopDurationLengthMs(
                                            rawDurationMs = initialEnd - rawStartLong,
                                            layer = currentLayer,
                                            beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                            bpm = bpm,
                                            pxPerMs = pxScale,
                                            snapEnabled = snapEnabled
                                        )
                                        val newStart = (if (loopSnappedDur != null) {
                                            initialEnd - loopSnappedDur
                                        } else {
                                            applySnapping(
                                                timeMs = rawStartLong,
                                                fps = projectFps,
                                                beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                                bpm = bpm,
                                                pxPerMs = pxScale,
                                                snapEnabled = snapEnabled,
                                                markers = currentMarkers
                                            )
                                        }).coerceIn(minStart, maxStart)
                                        val newDuration = (initialEnd - newStart).coerceAtLeast(ctx.minLayerDurationMs)
                                        draggingStart = newStart
                                        draggingDuration = newDuration
                                        currentOnLiveTimingChanged(newStart, newDuration)
                                    }
                                }
                        ) {
                            if (mainHeightDp >= 32f) {
                                Row(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Box(modifier = Modifier.width(1.dp).height(12.dp).background(Color.White.copy(alpha = 0.6f)))
                                    Box(modifier = Modifier.width(1.dp).height(12.dp).background(Color.White.copy(alpha = 0.6f)))
                                }
                            }
                        }
                    }

                    // Sticky Label + Selected-row Chevron + Group Expand Chevron
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .offset {
                                val nowMs = currentTimeProvider()
                                val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                                val barStartPx = ((draggingStart - leftEdgeMs) * safePxPerMs).toFloat()
                                val clippedLeftPx = barStartPx.coerceIn(-40f, safeViewportPx)
                                val showLeft = currentClipEditMode && barStartPx >= -24f
                                val startInsetFromClip = if (showLeft) {
                                    maxOf(labelInsetPx, leftHandleWidthPx + 2f)
                                } else {
                                    labelInsetPx
                                }
                                val targetScreenX = maxOf(
                                    barStartPx + startInsetFromClip,
                                    pillRightEdgePx + labelInsetPx
                                )
                                val localX = (targetScreenX - clippedLeftPx).roundToInt().coerceAtLeast(0)
                                IntOffset(localX, 0)
                            }
                            .padding(end = if (clipEditMode) 22.dp else 28.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isMultiSelectMode) {
                            Icon(
                                imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                contentDescription = if (isSelected) "Selected" else "Not selected",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                        }

                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .size(if (mainHeightDp < 28f) 18.dp else 20.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable(onClick = onToggleTrackExpand)
                                    .semantics {
                                        contentDescription = if (isTrackExpanded) {
                                            "Collapse ${layer.name} lanes"
                                        } else {
                                            "Expand ${layer.name} lanes"
                                        }
                                    }
                                    .testTag("track_expand_chevron_${layer.id}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isTrackExpanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(2.dp))
                        }

                        if (layer is GroupLayer && onToggleGroupExpand != null) {
                            Icon(
                                imageVector = if (layer.isExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                                contentDescription = if (layer.isExpanded) "Collapse group" else "Expand group",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(if (mainHeightDp < 28f) 16.dp else 18.dp)
                                    .clickable(onClick = onToggleGroupExpand)
                                    .testTag("toggle_group_expand_${layer.id}")
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                        }

                        Text(
                            text = if (layer is GroupLayer) "${layer.name} (${layer.children.size})" else layer.name,
                            fontSize = if (mainHeightDp < 28f) 11.sp else 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        if (mainHeightDp >= 30f && layer.speedMultiplier != 1.0f) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(3.dp),
                                color = Color.Black.copy(alpha = 0.3f)
                            ) {
                                Text(
                                    text = "${layer.speedMultiplier}x",
                                    fontSize = 8.sp,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (mainHeightDp >= 30f && layer is AudioLayer && layer.isTempoSynced(beatsAndMeasuresEnabled, bpm)) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(3.dp),
                                color = Color.Black.copy(alpha = 0.35f)
                            ) {
                                Text(
                                    text = if (layer.isAcidized) "ACID" else "SYNC",
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFA5D6A7),
                                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (mainHeightDp >= 30f && layer is MidiNoteLayer) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(3.dp),
                                color = Color.Black.copy(alpha = 0.35f)
                            ) {
                                Text(
                                    text = "MIDI",
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE1BEE7),
                                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (layer.isMuted && (layer is AudioLayer || layer is MediaLayer || layer is MidiNoteLayer)) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.VolumeOff,
                                contentDescription = "Muted",
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        if (mainHeightDp >= 30f && layer.isMask) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(3.dp),
                                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
                            ) {
                                Text(
                                    text = "MASK",
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    // Right trim handle (only when clipEditMode and right edge is onscreen)
                    if (clipEditMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .layout { measurable, _ ->
                                    val nowMs = currentTimeProvider()
                                    val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                                    val barStartPx = ((draggingStart - leftEdgeMs) * safePxPerMs).toFloat()
                                    val displayBarWidthPx = (draggingDuration * safePxPerMs).coerceAtLeast(minBarPx)
                                    val barEndPx = barStartPx + displayBarWidthPx
                                    val hPx = mainHeightPx.roundToInt().coerceAtLeast(1)
                                    if (!isDraggingRightHandle && barEndPx > safeViewportPx + 24f) {
                                        measurable.measure(Constraints.fixed(0, hPx))
                                        layout(0, hPx) {}
                                    } else {
                                        val wPx = leftHandleWidthPx.roundToInt().coerceAtLeast(1)
                                        val p = measurable.measure(Constraints.fixed(wPx, hPx))
                                        layout(wPx, hPx) { p.placeRelative(0, 0) }
                                    }
                                }
                                .background(Color.White.copy(alpha = if (isSelected) 0.35f else 0.2f))
                                .testTag("layer_right_trim_${layer.id}")
                                .pointerInput(
                                    layer.id,
                                    safePxPerMs,
                                    beatsAndMeasuresEnabled,
                                    bpm,
                                    projectFps,
                                    snapEnabled,
                                    markers
                                ) {
                                    var rawEndMsFloat = (currentLayer.startTimeMs + currentLayer.durationMs).toFloat()
                                    var initialStart = currentLayer.startTimeMs
                                    var initialDuration = currentLayer.durationMs
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            rawEndMsFloat = (currentLayer.startTimeMs + currentLayer.durationMs).toFloat()
                                            initialStart = currentLayer.startTimeMs
                                            initialDuration = currentLayer.durationMs
                                            isDraggingTiming = true
                                            isDraggingRightHandle = true
                                        },
                                        onDragEnd = {
                                            val ctx = RetimeContext(bpm, beatsAndMeasuresEnabled, projectFps)
                                            val result = retimeLayer(
                                                currentLayer,
                                                draggingStart,
                                                draggingStart + draggingDuration,
                                                ctx
                                            )
                                            isDraggingTiming = false
                                            isDraggingRightHandle = false
                                            if (result != null && result.layer != currentLayer) {
                                                onLayerUpdated(result.layer)
                                            } else {
                                                draggingStart = initialStart
                                                draggingDuration = initialDuration
                                            }
                                            currentOnLiveTimingCleared()
                                        },
                                        onDragCancel = {
                                            isDraggingTiming = false
                                            isDraggingRightHandle = false
                                            draggingStart = initialStart
                                            draggingDuration = initialDuration
                                            currentOnLiveTimingCleared()
                                        }
                                    ) { change, dragAmount ->
                                        change.consume()
                                        val ctx = RetimeContext(bpm, beatsAndMeasuresEnabled, projectFps)
                                        val pxScale = currentPxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                                        val msDelta = dragAmount / pxScale
                                        val minEnd = draggingStart + ctx.minLayerDurationMs
                                        val maxEnd = computeMaxAllowedEndMs(currentLayer, ctx, fallbackMaxEndMs = null)
                                            ?.coerceAtLeast(minEnd)
                                        rawEndMsFloat = if (maxEnd != null) {
                                            (rawEndMsFloat + msDelta).coerceIn(minEnd.toFloat(), maxEnd.toFloat())
                                        } else {
                                            (rawEndMsFloat + msDelta).coerceAtLeast(minEnd.toFloat())
                                        }
                                        val rawEndLong = rawEndMsFloat.roundToLong()
                                        val loopSnappedEnd = snapLoopDurationMs(
                                            rawEndMs = rawEndLong,
                                            startMs = draggingStart,
                                            layer = currentLayer,
                                            beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                            bpm = bpm,
                                            pxPerMs = pxScale,
                                            snapEnabled = snapEnabled
                                        )
                                        val snappedRaw = loopSnappedEnd ?: applySnapping(
                                            timeMs = rawEndLong,
                                            fps = projectFps,
                                            beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                            bpm = bpm,
                                            pxPerMs = pxScale,
                                            snapEnabled = snapEnabled,
                                            markers = currentMarkers
                                        )
                                        val snappedEnd = if (maxEnd != null) {
                                            snappedRaw.coerceIn(minEnd, maxEnd)
                                        } else {
                                            snappedRaw.coerceAtLeast(minEnd)
                                        }
                                        val newDuration = (snappedEnd - draggingStart).coerceAtLeast(ctx.minLayerDurationMs)
                                        draggingDuration = newDuration
                                        currentOnLiveTimingChanged(draggingStart, newDuration)
                                    }
                                }
                        ) {
                            if (mainHeightDp >= 32f) {
                                Row(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Box(modifier = Modifier.width(1.dp).height(12.dp).background(Color.White.copy(alpha = 0.6f)))
                                    Box(modifier = Modifier.width(1.dp).height(12.dp).background(Color.White.copy(alpha = 0.6f)))
                                }
                            }
                        }
                    }
                }
            }

            // Left Header Pill overlaid ABOVE the clip lane (clips scroll underneath it)
            LayerHeaderPill(
                layer = layer,
                depth = depth,
                rowHeightDp = mainHeightDp,
                onToggleVisibility = onToggleVisibility,
                onSelect = onSelect,
                onLongPress = onLongPress,
                modifier = Modifier.align(Alignment.CenterStart)
            )

            // Pinned right-edge reorder grip '≡' drawn over clip thumbnails & waveform
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(26.dp)
                    .fillMaxHeight()
                    .pointerInput(layer.id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { currentOnReorderStart() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                currentOnReorderDrag(dragAmount.y)
                            },
                            onDragEnd = { currentOnReorderEnd() },
                            onDragCancel = { currentOnReorderCancel() }
                        )
                    }
                    .semantics { contentDescription = "Reorder ${layer.name}" }
                    .testTag("layer_reorder_grip_${layer.id}")
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val gripW = gripWidthDp.toPx()
                    val cx = size.width - gripCenterFromRightPx
                    val leftX = cx - gripW * 0.5f
                    val rightX = cx + gripW * 0.5f
                    val midY = size.height * 0.5f
                    val lineGap = (gripW * 0.34f).coerceIn(2.dp.toPx(), 4.5.dp.toPx())
                    val strokeW = 1.4.dp.toPx()
                    for (offsetIndex in -1..1) {
                        val y = midY + offsetIndex * lineGap
                        drawLine(
                            color = Color.Black.copy(alpha = 0.45f),
                            start = Offset(leftX, y + 0.8f),
                            end = Offset(rightX, y + 0.8f),
                            strokeWidth = strokeW + 0.8f
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.88f),
                            start = Offset(leftX, y),
                            end = Offset(rightX, y),
                            strokeWidth = strokeW
                        )
                    }
                }
            }
        }

        // Per-track expanded keyframe sub-lanes at full lane width (below the main row)
        if (isTrackExpanded) {
            ExpandedLayerKeyframeLanes(
                layer = layer,
                draggingStartMs = draggingStart,
                draggingDurationMs = draggingDuration,
                totalDurationMs = totalDurationMs,
                viewportWidthPx = viewportWidthPx,
                pxPerMs = pxPerMs,
                currentTimeProvider = currentTimeProvider,
                laneContainerHeightDp = expandedExtraDp.dp,
                projectFps = projectFps,
                bpm = bpm,
                beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                snapEnabled = snapEnabled,
                onLayerUpdated = onLayerUpdated
            )
        }
    }
}

@Composable
private fun ExpandedLayerKeyframeLanes(
    layer: Layer,
    draggingStartMs: Long,
    draggingDurationMs: Long,
    totalDurationMs: Long,
    viewportWidthPx: Int,
    pxPerMs: Float,
    currentTimeProvider: () -> Long,
    laneContainerHeightDp: androidx.compose.ui.unit.Dp,
    projectFps: Int,
    bpm: Float,
    beatsAndMeasuresEnabled: Boolean,
    snapEnabled: Boolean,
    onLayerUpdated: (Layer) -> Unit
) {
    val density = LocalDensity.current
    val currentLayer by rememberUpdatedState(layer)
    val currentPxPerMs by rememberUpdatedState(pxPerMs)
    val allTracks = remember(layer) { collectLayerAnimatableTracks(layer) }
    val displayTracks = remember(allTracks) {
        val animated = allTracks.filter { it.keyframes.size > 1 }
        if (animated.isNotEmpty()) animated else allTracks.filter { it.keyframes.isNotEmpty() }.take(4)
    }
    val safePxPerMs = pxPerMs.coerceAtLeast(MIN_PX_PER_MS)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(laneContainerHeightDp)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f), RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp))
            .verticalScroll(rememberScrollState())
            .padding(vertical = 2.dp)
            .testTag("track_expanded_lanes_${layer.id}"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (displayTracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "No animatable keyframes",
                    fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            displayTracks.forEach { track ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f))
                        .clipToBounds()
                ) {
                    Text(
                        text = track.label,
                        fontSize = 8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 6.dp)
                    )

                    track.keyframes.forEachIndexed { kfIdx, kf ->
                        val baseProjectMs = if (track.isLayerLocalTime) {
                            draggingStartMs + kf.timeMs
                        } else {
                            kf.timeMs
                        }
                        var activeDragProjectMs by remember(layer.id, track.key, kfIdx, kf.timeMs) {
                            mutableStateOf<Long?>(null)
                        }
                        val shownProjectMs = activeDragProjectMs ?: baseProjectMs
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .layout { measurable, _ ->
                                    val nowMs = currentTimeProvider()
                                    val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                                    val xPx = ((shownProjectMs - leftEdgeMs) * safePxPerMs).toFloat()
                                    val sizePx = with(density) { 12.dp.roundToPx() }
                                    if (xPx !in -20f..(viewportWidthPx + 20f)) {
                                        measurable.measure(Constraints.fixed(0, sizePx))
                                        layout(0, sizePx) {}
                                    } else {
                                        val p = measurable.measure(Constraints.fixed(sizePx, sizePx))
                                        layout(sizePx, sizePx) {
                                            p.placeRelative((xPx - sizePx * 0.5f).roundToInt(), 0)
                                        }
                                    }
                                }
                                .size(12.dp)
                                .clip(RhombusShape)
                                .background(
                                    if (activeDragProjectMs != null) MaterialTheme.colorScheme.primary else Color(0xFFFFD54F)
                                )
                                .border(0.8.dp, Color.Black.copy(alpha = 0.5f), RhombusShape)
                                .testTag("track_kf_${layer.id}_${track.key}_$kfIdx")
                                .pointerInput(
                                    layer.id,
                                    track.key,
                                    kfIdx,
                                    safePxPerMs,
                                    beatsAndMeasuresEnabled,
                                    bpm,
                                    projectFps,
                                    snapEnabled
                                ) {
                                    var rawMsFloat = baseProjectMs.toFloat()
                                    val maxProjectMs = if (track.isLayerLocalTime) {
                                        draggingStartMs + draggingDurationMs
                                    } else {
                                        totalDurationMs.coerceAtLeast(500L)
                                    }
                                    val minProjectMs = if (track.isLayerLocalTime) draggingStartMs else 0L
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            rawMsFloat = baseProjectMs.toFloat()
                                            activeDragProjectMs = baseProjectMs
                                        },
                                        onDragEnd = {
                                            val finalProjectMs = activeDragProjectMs ?: baseProjectMs
                                            activeDragProjectMs = null
                                            val newStoredTimeMs = if (track.isLayerLocalTime) {
                                                (finalProjectMs - draggingStartMs).coerceIn(0L, draggingDurationMs)
                                            } else {
                                                finalProjectMs.coerceIn(0L, totalDurationMs.coerceAtLeast(500L))
                                            }
                                            val updatedList = track.keyframes.mapIndexed { idx, item ->
                                                if (idx == kfIdx) item.copy(timeMs = newStoredTimeMs) else item
                                            }.sortedBy { it.timeMs }
                                            onLayerUpdated(track.updateLayer(currentLayer, updatedList))
                                        },
                                        onDragCancel = {
                                            activeDragProjectMs = null
                                        }
                                    ) { change, dragAmount ->
                                        change.consume()
                                        val pxScale = currentPxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                                        rawMsFloat = (rawMsFloat + (dragAmount / pxScale))
                                            .coerceIn(minProjectMs.toFloat(), maxProjectMs.toFloat())
                                        val snapped = applySnapping(
                                            timeMs = rawMsFloat.roundToLong(),
                                            fps = projectFps,
                                            beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                            bpm = bpm,
                                            pxPerMs = pxScale,
                                            snapEnabled = snapEnabled
                                        ).coerceIn(minProjectMs, maxProjectMs)
                                        activeDragProjectMs = snapped
                                    }
                                }
                        )
                    }
                }
            }
        }
    }
}

fun getLayerIcon(layer: Layer): ImageVector {
    return when (layer) {
        is MediaLayer -> Icons.Rounded.Image
        is ShapeLayer -> Icons.Rounded.Polyline
        is TextLayer -> Icons.Rounded.TextFields
        is AudioLayer -> Icons.Rounded.AudioFile
        is MidiNoteLayer -> Icons.Rounded.Piano
        is Model3DLayer -> Icons.Rounded.ViewInAr
        is GroupLayer -> Icons.Rounded.Layers
    }
}

fun updateLayerSpeed(layer: Layer, speed: Float): Layer {
    return when (layer) {
        is MediaLayer -> layer.copy(speedMultiplier = speed)
        is ShapeLayer -> layer.copy(speedMultiplier = speed)
        is TextLayer -> layer.copy(speedMultiplier = speed)
        is AudioLayer -> layer.copy(speedMultiplier = speed)
        is MidiNoteLayer -> layer.copy(speedMultiplier = speed)
        is Model3DLayer -> layer.copy(speedMultiplier = speed)
        is GroupLayer -> layer.copy(speedMultiplier = speed)
    }
}

private fun findNearestMarkerTime(
    timeMs: Long,
    markers: List<TimelineMarker>,
    pxPerMs: Float
): Long? {
    if (markers.isEmpty()) return null
    val thresholdMs = (14f / pxPerMs.coerceAtLeast(MIN_PX_PER_MS)).roundToLong().coerceIn(20L, 160L)
    var bestTime: Long? = null
    var bestDist = Long.MAX_VALUE
    for (m in markers) {
        val dStart = abs(timeMs - m.timeMs)
        if (dStart <= thresholdMs && dStart < bestDist) {
            bestDist = dStart
            bestTime = m.timeMs
        }
        if (m.durationMs > 0L) {
            val endMs = m.timeMs + m.durationMs
            val dEnd = abs(timeMs - endMs)
            if (dEnd <= thresholdMs && dEnd < bestDist) {
                bestDist = dEnd
                bestTime = endMs
            }
        }
    }
    return bestTime
}

fun snapTimelineScrubTime(
    rawMs: Long,
    totalDurationMs: Long,
    beatsAndMeasuresEnabled: Boolean,
    bpm: Float,
    pxPerMs: Float = 0.05f,
    snapEnabled: Boolean = true,
    markers: List<TimelineMarker> = emptyList()
): Pair<Long, Long?> {
    val safeMax = totalDurationMs.coerceAtLeast(0L)
    val clamped = rawMs.coerceIn(0L, safeMax)
    if (safeMax <= 0L) return 0L to null
    if (!snapEnabled) return clamped to null
    val markerSnap = findNearestMarkerTime(clamped, markers, pxPerMs)?.coerceIn(0L, safeMax)
    if (markerSnap != null) {
        return markerSnap to markerSnap
    }
    return if (beatsAndMeasuresEnabled && bpm > 0f) {
        val snapped = snapToGrid(clamped, bpm, pxPerMs).coerceIn(0L, safeMax)
        val stepMs = finestGridStepMs(bpm, pxPerMs)
        val threshold = (stepMs * 0.35).toLong().coerceIn(2L, 140L)
        if (abs(clamped - snapped) <= threshold) snapped to snapped else clamped to null
    } else {
        val nearestSec = (kotlin.math.round(clamped / 1000.0) * 1000.0).roundToLong().coerceIn(0L, safeMax)
        val threshold = (safeMax * 0.014).toLong().coerceIn(45L, 120L)
        if (abs(clamped - nearestSec) <= threshold) nearestSec to nearestSec else clamped to null
    }
}

fun applySnapping(
    timeMs: Long,
    fps: Int,
    beatsAndMeasuresEnabled: Boolean,
    bpm: Float,
    pxPerMs: Float = 0.05f,
    snapEnabled: Boolean = true,
    markers: List<TimelineMarker> = emptyList()
): Long {
    if (!snapEnabled) return timeMs.coerceAtLeast(0L)
    val markerSnap = findNearestMarkerTime(timeMs, markers, pxPerMs)
    if (markerSnap != null) {
        return markerSnap.coerceAtLeast(0L)
    }
    if (beatsAndMeasuresEnabled && bpm > 0f) {
        return snapToGrid(timeMs, bpm, pxPerMs)
    }
    val nearestSec = (kotlin.math.round(timeMs / 1000.0) * 1000.0).roundToLong()
    if (abs(timeMs - nearestSec) <= 45L) {
        return nearestSec
    }
    return if (fps > 0) {
        val frameMs = 1000.0 / fps
        (kotlin.math.round(timeMs / frameMs) * frameMs).toLong()
    } else {
        timeMs
    }
}

/**
 * Snaps a raw looping layer duration (MIDI or looping AudioLayer / ACID WAV) magnetically to
 * integer multiples (1x, 2x, 3x...) of the layer's complete loop cycle duration.
 */
fun snapLoopDurationLengthMs(
    rawDurationMs: Long,
    layer: Layer,
    beatsAndMeasuresEnabled: Boolean,
    bpm: Float,
    pxPerMs: Float = 0.05f,
    snapEnabled: Boolean = true
): Long? {
    if (!snapEnabled || rawDurationMs <= 0L) return null
    val loopDurMs = when (layer) {
        is MidiNoteLayer -> layer.loopDurationMs(bpm)
        is AudioLayer -> if (layer.isLoopingAudio()) layer.loopCycleDurationMs(beatsAndMeasuresEnabled, bpm) else return null
        else -> return null
    }
    if (loopDurMs < 100L) return null
    val multiples = kotlin.math.round(rawDurationMs.toDouble() / loopDurMs.toDouble()).toLong().coerceAtLeast(1L)
    val targetDurationMs = multiples * loopDurMs
    val thresholdMs = maxOf(16f / pxPerMs.coerceAtLeast(0.001f), loopDurMs * 0.12f).toLong().coerceIn(40L, 600L)
    return if (abs(rawDurationMs - targetDurationMs) <= thresholdMs) targetDurationMs else null
}

/**
 * Snaps a looping layer's right edge end timestamp magnetically to integer multiples of its loop cycle duration.
 */
fun snapLoopDurationMs(
    rawEndMs: Long,
    startMs: Long,
    layer: Layer,
    beatsAndMeasuresEnabled: Boolean,
    bpm: Float,
    pxPerMs: Float = 0.05f,
    snapEnabled: Boolean = true
): Long? {
    val snappedLen = snapLoopDurationLengthMs(
        rawDurationMs = rawEndMs - startMs,
        layer = layer,
        beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
        bpm = bpm,
        pxPerMs = pxPerMs,
        snapEnabled = snapEnabled
    ) ?: return null
    return startMs + snappedLen
}

/**
 * Snaps a raw MIDI layer duration magnetically to integer multiples (1x, 2x, 3x...)
 * of the layer's complete loop cycle duration (including trailing rest).
 */
fun snapMidiDurationLengthMs(
    rawDurationMs: Long,
    layer: Layer,
    bpm: Float,
    pxPerMs: Float = 0.05f,
    snapEnabled: Boolean = true
): Long? {
    if (layer !is MidiNoteLayer) return null
    return snapLoopDurationLengthMs(
        rawDurationMs = rawDurationMs,
        layer = layer,
        beatsAndMeasuresEnabled = true,
        bpm = bpm,
        pxPerMs = pxPerMs,
        snapEnabled = snapEnabled
    )
}

/**
 * Snaps a MIDI layer's right edge end timestamp magnetically to integer multiples of its loop cycle duration.
 */
fun snapMidiDurationMs(
    rawEndMs: Long,
    startMs: Long,
    layer: Layer,
    bpm: Float,
    pxPerMs: Float = 0.05f,
    snapEnabled: Boolean = true
): Long? {
    if (layer !is MidiNoteLayer) return null
    return snapLoopDurationMs(
        rawEndMs = rawEndMs,
        startMs = startMs,
        layer = layer,
        beatsAndMeasuresEnabled = true,
        bpm = bpm,
        pxPerMs = pxPerMs,
        snapEnabled = snapEnabled
    )
}

fun updateLayerTiming(layer: Layer, startTimeMs: Long, durationMs: Long): Layer {
    return when (layer) {
        is MediaLayer -> layer.copy(startTimeMs = startTimeMs, durationMs = durationMs)
        is ShapeLayer -> layer.copy(startTimeMs = startTimeMs, durationMs = durationMs)
        is TextLayer -> layer.copy(startTimeMs = startTimeMs, durationMs = durationMs)
        is AudioLayer -> layer.copy(startTimeMs = startTimeMs, durationMs = durationMs)
        is MidiNoteLayer -> layer.copy(startTimeMs = startTimeMs, durationMs = durationMs)
        is Model3DLayer -> layer.copy(startTimeMs = startTimeMs, durationMs = durationMs)
        is GroupLayer -> {
            val deltaMs = startTimeMs - layer.startTimeMs
            val shiftedChildren = if (deltaMs != 0L) {
                layer.children.map { it.shiftTimingRecursive(deltaMs) }
            } else {
                layer.children
            }
            layer.copy(
                startTimeMs = startTimeMs,
                durationMs = durationMs,
                children = shiftedChildren
            )
        }
    }
}

internal fun formatTime(ms: Long): String {
    val totalSecs = ms / 1000
    val millis = (ms % 1000) / 10
    val minutes = totalSecs / 60
    val seconds = totalSecs % 60
    return String.format("%02d:%02d.%02d", minutes, seconds, millis)
}
