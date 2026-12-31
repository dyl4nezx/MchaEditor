package com.dylnezx.matcha.animator.ui.editor.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dylnezx.matcha.animator.data.model.PitchCorrectionRegion
import com.dylnezx.matcha.animator.engine.audio.PitchContourFrame
import com.dylnezx.matcha.animator.engine.audio.PitchCorrectionOps
import com.dylnezx.matcha.animator.engine.audio.PitchSnapMode
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.MusicalScaleHelper
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ManualPitchCorrectionRollCanvas(
    regions: List<PitchCorrectionRegion>,
    contourFrames: List<PitchContourFrame>,
    waveformEnvelope: List<Float>,
    analyzedDurationMs: Long,
    selectedKey: Int,
    selectedScale: Int,
    selectedRegionIds: Set<String>,
    onSelectedRegionIdsChange: (Set<String>) -> Unit,
    onRegionsUpdated: (List<PitchCorrectionRegion>) -> Unit,
    onLiveHudTextChange: (String?) -> Unit,
    isExpanded: Boolean,
    marqueeHoldTimeoutMs: Long,
    snapMode: PitchSnapMode = PitchSnapMode.SCALE,
    projectBpm: Float = 120f,
    beatsEnabled: Boolean = false,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    var marqueeOrigin by remember { mutableStateOf<Offset?>(null) }
    var marqueeCurrent by remember { mutableStateOf<Offset?>(null) }
    var marqueeHoldProgress by remember { mutableFloatStateOf(0f) }
    var marqueeHoldPos by remember { mutableStateOf<Offset?>(null) }
    var activeSnapMidi by remember { mutableStateOf<Float?>(null) }
    var activeTimeSnapMs by remember { mutableStateOf<Long?>(null) }

    val latestRegions by rememberUpdatedState(regions)
    val latestSelectedIds by rememberUpdatedState(selectedRegionIds)
    val latestSnapMode by rememberUpdatedState(snapMode)
    val latestKey by rememberUpdatedState(selectedKey)
    val latestScale by rememberUpdatedState(selectedScale)
    val latestBpm by rememberUpdatedState(projectBpm)
    val latestBeatsEnabled by rememberUpdatedState(beatsEnabled)

    val midiNotesInRegions = regions.flatMap { listOf(it.detectedMidiNote, it.targetMidiNote) }
    val minMidi = if (midiNotesInRegions.isEmpty()) 48 else (midiNotesInRegions.minOrNull()!!.toInt() - 4).coerceIn(24, 84)
    val maxMidi = if (midiNotesInRegions.isEmpty()) 72 else max(minMidi + 16, (midiNotesInRegions.maxOrNull()!!.toInt() + 4).coerceAtMost(96))
    val noteSpan = (maxMidi - minMidi + 1).coerceAtLeast(12)
    val rowHeightDp = if (isExpanded) 26.dp else 22.dp
    val canvasHeightDp = rowHeightDp * noteSpan
    val rowHeightPx = with(density) { rowHeightDp.toPx() }
    val totalMs = maxOf(
        analyzedDurationMs,
        regions.maxOfOrNull { it.endMs } ?: 0L,
        1000L
    )
    val pxPerSecDp = if (isExpanded) 170f else 140f
    val timelineWidthDp = ((totalMs / 1000f) * pxPerSecDp).coerceIn(320f, 2400f).dp
    val scaleIntervals = remember(selectedScale) { MusicalScaleHelper.scaleIntervals(selectedScale).toSet() }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isExpanded) {
                    Modifier.fillMaxHeight()
                } else {
                    Modifier.heightIn(min = 240.dp, max = 340.dp)
                }
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .testTag("pitch_correction_canvas")
    ) {
        if (regions.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Tap Analyze above to detect pitch notes on this clip.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val verticalScroll = rememberScrollState()
            val horizontalScroll = rememberScrollState()
            val pianoKeyWidthDp = 46.dp
            val contentWidthDp = maxOf(timelineWidthDp, 320.dp)
            val contentWidthPx = with(density) { contentWidthDp.toPx() }
            val msPerPx = totalMs.toFloat() / contentWidthPx.coerceAtLeast(1f)

            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(verticalScroll)
                ) {
                    // Left Piano Key Gutter
                    Column(
                        modifier = Modifier
                            .width(pianoKeyWidthDp)
                            .height(canvasHeightDp)
                            .background(MaterialTheme.colorScheme.surface)
                    ) {
                        for (midi in maxMidi downTo minMidi) {
                            val pc = ((midi % 12) + 12) % 12
                            val isBlack = pc in setOf(1, 3, 6, 8, 10)
                            val inScale = (((midi - selectedKey) % 12) + 12) % 12 in scaleIntervals
                            val isSnapKey = activeSnapMidi != null && activeSnapMidi!!.roundToInt() == midi
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(rowHeightDp)
                                    .background(
                                        when {
                                            isSnapKey -> MaterialTheme.colorScheme.primary
                                            isBlack -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
                                            inScale -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                            else -> MaterialTheme.colorScheme.surface
                                        }
                                    )
                                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = MusicalScaleHelper.midiToNoteName(midi),
                                    fontSize = 10.sp,
                                    fontWeight = if (isSnapKey || pc == selectedKey) FontWeight.Bold else FontWeight.Normal,
                                    color = when {
                                        isSnapKey -> MaterialTheme.colorScheme.onPrimary
                                        pc == selectedKey -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }

                    // Scrollable Timeline Pitch Roll + Blobs + 2s Marquee Selection
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(canvasHeightDp)
                            .horizontalScroll(horizontalScroll)
                    ) {
                        val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        val scaleRowTint = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
                        val contourColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
                        val waveformColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f)
                        val connectorColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.75f)
                        val primaryColor = MaterialTheme.colorScheme.primary
                        val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
                        val selectionHighlight = MaterialTheme.colorScheme.inversePrimary
                        val minBlobWidthPx = with(density) { 48.dp.toPx() }
                        val blobHeightPx = max(with(density) { 36.dp.toPx() }, rowHeightPx * 1.4f)

                        Box(
                            modifier = Modifier
                                .width(contentWidthDp)
                                .height(canvasHeightDp)
                                .testTag("pitch_roll_grid")
                                .pointerInput(minMidi, maxMidi, totalMs, contentWidthPx, rowHeightPx, marqueeHoldTimeoutMs) {
                                    coroutineScope {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(
                                                requireUnconsumed = false,
                                                pass = PointerEventPass.Initial
                                            )
                                            val startPos = down.position

                                            // Check if touch landed on any existing pitch blob
                                            val touchedBlob = latestRegions.any { reg ->
                                                val x0 = (reg.startMs.toFloat() / totalMs.toFloat()) * contentWidthPx
                                                val x1 = (reg.endMs.toFloat() / totalMs.toFloat()) * contentWidthPx
                                                val bW = max(minBlobWidthPx, x1 - x0)
                                                val yCenter = (maxMidi - reg.targetMidiNote + 0.5f) * rowHeightPx
                                                val yTop = (yCenter - blobHeightPx / 2f)
                                                    .coerceIn(0f, (noteSpan * rowHeightPx - blobHeightPx).coerceAtLeast(0f))
                                                startPos.x in (x0 - 4f)..(x0 + bW + 4f) &&
                                                    startPos.y in (yTop - 4f)..(yTop + blobHeightPx + 4f)
                                            }
                                            if (touchedBlob) {
                                                return@awaitEachGesture
                                            }

                                            var marqueeActivated = false
                                            var canceledByMove = false
                                            val holdJob = launch {
                                                val steps = 20
                                                val slice = (marqueeHoldTimeoutMs / steps).coerceAtLeast(10L)
                                                for (s in 1..steps) {
                                                    delay(slice)
                                                    if (canceledByMove) return@launch
                                                    val progress = s.toFloat() / steps.toFloat()
                                                    if (progress >= 0.15f) {
                                                        marqueeHoldPos = startPos
                                                        marqueeHoldProgress = progress
                                                    }
                                                }
                                                if (!canceledByMove) {
                                                    marqueeActivated = true
                                                    marqueeHoldProgress = 0f
                                                    marqueeHoldPos = null
                                                    marqueeOrigin = startPos
                                                    marqueeCurrent = startPos
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            }

                                            val touchSlopPx = viewConfiguration.touchSlop
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                val change = event.changes.firstOrNull { it.id == down.id }
                                                    ?: event.changes.firstOrNull()
                                                if (change == null || !change.pressed) {
                                                    holdJob.cancel()
                                                    marqueeHoldProgress = 0f
                                                    marqueeHoldPos = null
                                                    if (marqueeActivated) {
                                                        change?.consume()
                                                    }
                                                    marqueeOrigin = null
                                                    marqueeCurrent = null
                                                    break
                                                }

                                                val dist = (change.position - startPos).getDistance()
                                                if (!marqueeActivated) {
                                                    if (dist > touchSlopPx) {
                                                        canceledByMove = true
                                                        holdJob.cancel()
                                                        marqueeHoldProgress = 0f
                                                        marqueeHoldPos = null
                                                        break
                                                    }
                                                } else {
                                                    change.consume()
                                                    val clampedX = change.position.x.coerceIn(0f, contentWidthPx)
                                                    val clampedY = change.position.y.coerceIn(0f, noteSpan * rowHeightPx)
                                                    val curPos = Offset(clampedX, clampedY)
                                                    marqueeCurrent = curPos

                                                    val rectMinX = minOf(startPos.x, curPos.x)
                                                    val rectMaxX = maxOf(startPos.x, curPos.x)
                                                    val rectMinY = minOf(startPos.y, curPos.y)
                                                    val rectMaxY = maxOf(startPos.y, curPos.y)

                                                    val minRectMs = ((rectMinX / contentWidthPx) * totalMs).roundToLong()
                                                    val maxRectMs = ((rectMaxX / contentWidthPx) * totalMs).roundToLong()
                                                    val highMidi = (maxMidi + 0.5f - (rectMinY / rowHeightPx))
                                                    val lowMidi = (maxMidi + 0.5f - (rectMaxY / rowHeightPx))

                                                    onSelectedRegionIdsChange(
                                                        PitchCorrectionOps.selectRegionsInRect(
                                                            regions = latestRegions,
                                                            minMs = minRectMs,
                                                            maxMs = maxRectMs,
                                                            minMidi = lowMidi,
                                                            maxMidi = highMidi
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val h = size.height
                                val w = size.width

                                for (row in 0 until noteSpan) {
                                    val midi = maxMidi - row
                                    val inScale = (((midi - selectedKey) % 12) + 12) % 12 in scaleIntervals
                                    val y = row * rowHeightPx
                                    if (inScale) {
                                        drawRect(
                                            color = scaleRowTint,
                                            topLeft = Offset(0f, y),
                                            size = Size(w, rowHeightPx)
                                        )
                                    }
                                    drawLine(
                                        color = gridColor,
                                        start = Offset(0f, y),
                                        end = Offset(w, y),
                                        strokeWidth = 1f
                                    )
                                }

                                if (waveformEnvelope.isNotEmpty()) {
                                    val stepX = w / waveformEnvelope.size
                                    val midY = h / 2f
                                    waveformEnvelope.forEachIndexed { idx, amp ->
                                        val x = idx * stepX
                                        val halfH = amp * h * 0.35f
                                        drawLine(
                                            color = waveformColor,
                                            start = Offset(x, midY - halfH),
                                            end = Offset(x, midY + halfH),
                                            strokeWidth = max(1.5f, stepX * 0.6f)
                                        )
                                    }
                                }

                                if (contourFrames.size > 1) {
                                    val path = Path()
                                    var started = false
                                    contourFrames.forEach { cf ->
                                        if (cf.voiced && cf.midiNote in minMidi.toFloat()..maxMidi.toFloat()) {
                                            val x = ((cf.timeMs.toFloat() / totalMs.toFloat()) * w).coerceIn(0f, w)
                                            val y = ((maxMidi - cf.midiNote + 0.5f) * rowHeightPx).coerceIn(0f, h)
                                            if (!started) {
                                                path.moveTo(x, y)
                                                started = true
                                            } else {
                                                path.lineTo(x, y)
                                            }
                                        } else {
                                            started = false
                                        }
                                    }
                                    drawPath(path, color = contourColor, style = Stroke(width = 2.dp.toPx()))
                                }

                                val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                                regions.forEach { reg ->
                                    if (abs(reg.targetMidiNote - reg.detectedMidiNote) >= 0.05f) {
                                        val cx = (((reg.startMs + reg.endMs) * 0.5f) / totalMs.toFloat()) * w
                                        val yDet = (maxMidi - reg.detectedMidiNote + 0.5f) * rowHeightPx
                                        val yTgt = (maxMidi - reg.targetMidiNote + 0.5f) * rowHeightPx
                                        drawLine(
                                            color = connectorColor,
                                            start = Offset(cx, yDet),
                                            end = Offset(cx, yTgt),
                                            strokeWidth = 2.dp.toPx(),
                                            pathEffect = dash
                                        )
                                    }
                                }

                                // Live Pitch Snap Guide Row & Centerline
                                val snapMidiNow = activeSnapMidi
                                if (snapMidiNow != null && snapMidiNow in minMidi.toFloat()..maxMidi.toFloat()) {
                                    val snapYCenter = (maxMidi - snapMidiNow + 0.5f) * rowHeightPx
                                    val snapRowTop = (snapYCenter - rowHeightPx * 0.5f).coerceIn(0f, (h - rowHeightPx).coerceAtLeast(0f))
                                    drawRect(
                                        color = primaryColor.copy(alpha = 0.22f),
                                        topLeft = Offset(0f, snapRowTop),
                                        size = Size(w, rowHeightPx)
                                    )
                                    drawLine(
                                        color = primaryColor.copy(alpha = 0.9f),
                                        start = Offset(0f, snapYCenter),
                                        end = Offset(w, snapYCenter),
                                        strokeWidth = 1.5.dp.toPx(),
                                        pathEffect = dash
                                    )
                                }

                                // Live Magnetic Time-Snap Guide Line (neighbor edge / beat grid)
                                val snapMsNow = activeTimeSnapMs
                                if (snapMsNow != null) {
                                    val snapX = ((snapMsNow.toFloat() / totalMs.toFloat()) * w).coerceIn(0f, w)
                                    drawLine(
                                        color = primaryColor.copy(alpha = 0.9f),
                                        start = Offset(snapX, 0f),
                                        end = Offset(snapX, h),
                                        strokeWidth = 1.5.dp.toPx(),
                                        pathEffect = dash
                                    )
                                }
                            }

                            // Draggable Pitch Blobs with Right-Mid (Length) & Right-Down (Speed) Stretch Handles
                            regions.forEach { region ->
                                val isSelected = region.id in selectedRegionIds
                                val xStartPx = (region.startMs.toFloat() / totalMs.toFloat()) * contentWidthPx
                                val xEndPx = (region.endMs.toFloat() / totalMs.toFloat()) * contentWidthPx
                                val blobWidthPx = max(minBlobWidthPx, xEndPx - xStartPx)
                                val blobWidthDp = with(density) { blobWidthPx.toDp() }
                                val yCenterPx = (maxMidi - region.targetMidiNote + 0.5f) * rowHeightPx
                                val yTopPx = (yCenterPx - blobHeightPx / 2f)
                                    .coerceIn(0f, (noteSpan * rowHeightPx - blobHeightPx).coerceAtLeast(0f))

                                val roundedTarget = region.targetMidiNote.roundToInt()
                                val centsDiff = ((region.targetMidiNote - roundedTarget) * 100f).roundToInt()
                                val centsTag = when {
                                    centsDiff > 2 -> "+${centsDiff}¢"
                                    centsDiff < -2 -> "${centsDiff}¢"
                                    else -> ""
                                }

                                val currentRegion by rememberUpdatedState(region)
                                var pitchDragStartTargets by remember(region.id) { mutableStateOf<Map<String, Float>>(emptyMap()) }
                                var pitchDragAccumPx by remember(region.id) { mutableFloatStateOf(0f) }
                                var lastSnappedPitch by remember(region.id) { mutableFloatStateOf(region.targetMidiNote) }

                                var dragStartDurations by remember(region.id) { mutableStateOf<Map<String, Long>>(emptyMap()) }
                                var dragAccumPx by remember(region.id) { mutableFloatStateOf(0f) }

                                var speedSnapshot by remember(region.id) { mutableStateOf<List<PitchCorrectionRegion>>(emptyList()) }
                                var speedTargetIds by remember(region.id) { mutableStateOf<Set<String>>(emptySet()) }
                                var speedAnchorMs by remember(region.id) { mutableLongStateOf(0L) }
                                var speedOrigSpanMs by remember(region.id) { mutableLongStateOf(40L) }
                                var speedAccumPx by remember(region.id) { mutableFloatStateOf(0f) }

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(xStartPx.roundToInt(), yTopPx.roundToInt()) }
                                        .width(blobWidthDp)
                                        .height(with(density) { blobHeightPx.toDp() })
                                        .zIndex(if (isSelected) 3f else 2f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (isSelected) primaryColor
                                            else MaterialTheme.colorScheme.primaryContainer
                                        )
                                        .border(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) onPrimaryColor else primaryColor,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .combinedClickable(
                                            onClick = {
                                                if (latestSelectedIds.size > 1) {
                                                    onSelectedRegionIdsChange(
                                                        if (currentRegion.id in latestSelectedIds) {
                                                            latestSelectedIds - currentRegion.id
                                                        } else {
                                                            latestSelectedIds + currentRegion.id
                                                        }
                                                    )
                                                } else {
                                                    onSelectedRegionIdsChange(setOf(currentRegion.id))
                                                }
                                            },
                                            onDoubleClick = {
                                                val snapAction = if (latestSnapMode == PitchSnapMode.OFF) PitchSnapMode.SCALE else latestSnapMode
                                                val snappedMidi = PitchCorrectionOps.snapPitchMidi(
                                                    rawMidi = currentRegion.targetMidiNote,
                                                    snapMode = snapAction,
                                                    keyIndex = latestKey,
                                                    scaleIndex = latestScale
                                                )
                                                val next = latestRegions.map { r ->
                                                    if (r.id == currentRegion.id) r.copy(targetMidiNote = snappedMidi) else r
                                                }
                                                onSelectedRegionIdsChange(setOf(currentRegion.id))
                                                onRegionsUpdated(next)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onLiveHudTextChange("Snapped: ${MusicalScaleHelper.midiToNoteName(snappedMidi.roundToInt())} • ${snapAction.label}")
                                            }
                                        )
                                        .pointerInput(region.id, rowHeightPx) {
                                            detectVerticalDragGestures(
                                                onDragStart = {
                                                    val targets = if (currentRegion.id in latestSelectedIds && latestSelectedIds.isNotEmpty()) {
                                                        latestSelectedIds
                                                    } else {
                                                        onSelectedRegionIdsChange(setOf(currentRegion.id))
                                                        setOf(currentRegion.id)
                                                    }
                                                    pitchDragStartTargets = latestRegions
                                                        .filter { it.id in targets }
                                                        .associate { it.id to it.targetMidiNote }
                                                    pitchDragAccumPx = 0f
                                                    lastSnappedPitch = currentRegion.targetMidiNote
                                                    activeSnapMidi = if (latestSnapMode != PitchSnapMode.OFF) currentRegion.targetMidiNote else null
                                                },
                                                onVerticalDrag = { change, dragAmount ->
                                                    change.consume()
                                                    pitchDragAccumPx += dragAmount
                                                    val deltaSemitones = -pitchDragAccumPx / rowHeightPx
                                                    val activeMode = latestSnapMode
                                                    val activeKey = latestKey
                                                    val activeScale = latestScale
                                                    val startMap = pitchDragStartTargets
                                                    val next = latestRegions.map { r ->
                                                        val base = startMap[r.id]
                                                        if (base != null) {
                                                            val snapped = PitchCorrectionOps.snapPitchMidi(
                                                                rawMidi = base + deltaSemitones,
                                                                snapMode = activeMode,
                                                                keyIndex = activeKey,
                                                                scaleIndex = activeScale
                                                            )
                                                            r.copy(targetMidiNote = snapped)
                                                        } else r
                                                    }
                                                    val moved = next.firstOrNull { it.id == currentRegion.id }?.targetMidiNote
                                                        ?: currentRegion.targetMidiNote
                                                    activeSnapMidi = if (activeMode != PitchSnapMode.OFF) moved else null
                                                    if (activeMode != PitchSnapMode.OFF && abs(moved - lastSnappedPitch) >= 0.01f) {
                                                        lastSnappedPitch = moved
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                    val noteIdx = moved.roundToInt()
                                                    val ctDiff = ((moved - noteIdx) * 100f).roundToInt()
                                                    val ctSuffix = when {
                                                        ctDiff > 2 -> " +${ctDiff}¢"
                                                        ctDiff < -2 -> " ${ctDiff}¢"
                                                        else -> ""
                                                    }
                                                    onLiveHudTextChange("Pitch: ${MusicalScaleHelper.midiToNoteName(noteIdx)}$ctSuffix • ${activeMode.label}")
                                                    onRegionsUpdated(next)
                                                },
                                                onDragEnd = {
                                                    pitchDragStartTargets = emptyMap()
                                                    activeSnapMidi = null
                                                    onLiveHudTextChange(null)
                                                },
                                                onDragCancel = {
                                                    pitchDragStartTargets = emptyMap()
                                                    activeSnapMidi = null
                                                    onLiveHudTextChange(null)
                                                }
                                            )
                                        }
                                        .testTag("pitch_blob_${region.id}")
                                ) {
                                    Text(
                                        text = "${MusicalScaleHelper.midiToNoteName(roundedTarget)}${if (centsTag.isNotEmpty()) " $centsTag" else ""}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) onPrimaryColor else MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .padding(start = 6.dp, end = 16.dp)
                                    )

                                    // RIGHT-MID SHORT BAR: Stretch Pitch Region Length
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(end = 2.dp, bottom = 6.dp)
                                            .width(14.dp)
                                            .height(16.dp)
                                            .pointerInput(region.id, msPerPx) {
                                                var lastTimeSnapGuide: Long? = null
                                                detectHorizontalDragGestures(
                                                    onDragStart = {
                                                        val targets = if (currentRegion.id in latestSelectedIds && latestSelectedIds.isNotEmpty()) {
                                                            latestSelectedIds
                                                        } else {
                                                            setOf(currentRegion.id)
                                                        }
                                                        dragStartDurations = latestRegions
                                                            .filter { it.id in targets }
                                                            .associate { it.id to (it.endMs - it.startMs).coerceAtLeast(40L) }
                                                        dragAccumPx = 0f
                                                        lastTimeSnapGuide = null
                                                        activeTimeSnapMs = null
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    },
                                                    onHorizontalDrag = { change, dragAmount ->
                                                        change.consume()
                                                        dragAccumPx += dragAmount
                                                        val deltaMs = (dragAccumPx * msPerPx).roundToLong()
                                                        val targets = dragStartDurations.keys
                                                        val (stretched, snappedGuideMs) = PitchCorrectionOps.stretchRegionLengthWithSnap(
                                                            regions = latestRegions,
                                                            targetIds = targets,
                                                            origDurationsMs = dragStartDurations,
                                                            deltaMs = deltaMs,
                                                            snapEnabled = latestSnapMode != PitchSnapMode.OFF,
                                                            bpm = latestBpm,
                                                            beatsEnabled = latestBeatsEnabled
                                                        )
                                                        if (snappedGuideMs != null && snappedGuideMs != lastTimeSnapGuide) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        }
                                                        lastTimeSnapGuide = snappedGuideMs
                                                        activeTimeSnapMs = snappedGuideMs
                                                        val dur = stretched.firstOrNull { it.id == currentRegion.id }
                                                            ?.let { it.endMs - it.startMs } ?: (currentRegion.endMs - currentRegion.startMs)
                                                        val snapSuffix = if (snappedGuideMs != null) " • Snapped" else ""
                                                        onLiveHudTextChange("Length Stretch: ${dur} ms$snapSuffix")
                                                        onRegionsUpdated(stretched)
                                                    },
                                                    onDragEnd = {
                                                        activeTimeSnapMs = null
                                                        onLiveHudTextChange(null)
                                                    },
                                                    onDragCancel = {
                                                        activeTimeSnapMs = null
                                                        onLiveHudTextChange(null)
                                                    }
                                                )
                                            }
                                            .semantics(mergeDescendants = true) {
                                                contentDescription = "Drag right-mid bar to stretch pitch note length"
                                            }
                                            .testTag("pitch_blob_length_handle_${region.id}"),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(4.dp)
                                                .height(12.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(
                                                    if (isSelected) onPrimaryColor.copy(alpha = 0.92f)
                                                    else primaryColor.copy(alpha = 0.85f)
                                                )
                                        )
                                    }

                                    // RIGHT-DOWN LONG BAR: Stretch Pitch Region Speed
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .width((blobWidthDp * 0.65f).coerceIn(16.dp, 32.dp))
                                            .height(10.dp)
                                            .pointerInput(region.id, msPerPx) {
                                                detectHorizontalDragGestures(
                                                    onDragStart = {
                                                        val snap = latestRegions
                                                        val targets = if (latestSelectedIds.isNotEmpty()) {
                                                            latestSelectedIds
                                                        } else if (snap.size > 1) {
                                                            snap.map { it.id }.toSet()
                                                        } else {
                                                            setOf(currentRegion.id)
                                                        }
                                                        val tRegs = snap.filter { it.id in targets }
                                                        val minStart = tRegs.minOfOrNull { it.startMs } ?: currentRegion.startMs
                                                        val maxEnd = tRegs.maxOfOrNull { it.endMs } ?: currentRegion.endMs
                                                        speedSnapshot = snap
                                                        speedTargetIds = targets
                                                        speedAnchorMs = minStart
                                                        speedOrigSpanMs = (maxEnd - minStart).coerceAtLeast(40L)
                                                        speedAccumPx = 0f
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    },
                                                    onHorizontalDrag = { change, dragAmount ->
                                                        change.consume()
                                                        speedAccumPx += dragAmount
                                                        val deltaMs = (speedAccumPx * msPerPx).roundToLong()
                                                        val (rescaled, speedMult) = PitchCorrectionOps.stretchRegionSpeed(
                                                            origRegionsSnapshot = speedSnapshot,
                                                            targetIds = speedTargetIds,
                                                            anchorMs = speedAnchorMs,
                                                            origSpanMs = speedOrigSpanMs,
                                                            deltaMs = deltaMs
                                                        )
                                                        onLiveHudTextChange("Speed Stretch: ${String.format("%.2fx", speedMult)}")
                                                        onRegionsUpdated(rescaled)
                                                    },
                                                    onDragEnd = { onLiveHudTextChange(null) },
                                                    onDragCancel = { onLiveHudTextChange(null) }
                                                )
                                            }
                                            .semantics(mergeDescendants = true) {
                                                contentDescription = "Drag right-down bar to stretch pitch note speed"
                                            }
                                            .testTag("pitch_blob_speed_handle_${region.id}"),
                                        contentAlignment = Alignment.BottomEnd
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(selectionHighlight.copy(alpha = 0.95f))
                                        )
                                    }
                                }
                            }

                            // Half-Transparent Marquee Selection Square + 2s Hold Progress Ring
                            val mOrigin = marqueeOrigin
                            val mCurr = marqueeCurrent
                            val holdPos = marqueeHoldPos
                            if ((mOrigin != null && mCurr != null) || (holdPos != null && marqueeHoldProgress > 0f)) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .zIndex(5f)
                                        .testTag("pitch_selection_marquee")
                                ) {
                                    if (mOrigin != null && mCurr != null) {
                                        val left = minOf(mOrigin.x, mCurr.x)
                                        val top = minOf(mOrigin.y, mCurr.y)
                                        val width = (maxOf(mOrigin.x, mCurr.x) - left).coerceAtLeast(8f)
                                        val height = (maxOf(mOrigin.y, mCurr.y) - top).coerceAtLeast(8f)
                                        drawRect(
                                            color = primaryColor.copy(alpha = 0.28f),
                                            topLeft = Offset(left, top),
                                            size = Size(width, height)
                                        )
                                        drawRect(
                                            color = primaryColor.copy(alpha = 0.92f),
                                            topLeft = Offset(left, top),
                                            size = Size(width, height),
                                            style = Stroke(width = 2.dp.toPx())
                                        )
                                    } else if (holdPos != null && marqueeHoldProgress > 0f) {
                                        val radius = 16.dp.toPx()
                                        drawCircle(
                                            color = primaryColor.copy(alpha = 0.18f),
                                            radius = radius,
                                            center = holdPos
                                        )
                                        drawArc(
                                            color = primaryColor,
                                            startAngle = -90f,
                                            sweepAngle = 360f * marqueeHoldProgress,
                                            useCenter = false,
                                            topLeft = Offset(holdPos.x - radius, holdPos.y - radius),
                                            size = Size(radius * 2f, radius * 2f),
                                            style = Stroke(width = 3.dp.toPx())
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom-Right Long Bar: Dedicated Speed Stretch Bar for Target Pitch Phrase / Selection
                var barSnapshot by remember { mutableStateOf<List<PitchCorrectionRegion>>(emptyList()) }
                var barTargetIds by remember { mutableStateOf<Set<String>>(emptySet()) }
                var barAnchorMs by remember { mutableLongStateOf(0L) }
                var barOrigSpanMs by remember { mutableLongStateOf(40L) }
                var barAccumPx by remember { mutableFloatStateOf(0f) }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .width(172.dp)
                            .height(36.dp)
                            .pointerInput(totalMs, contentWidthPx) {
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        val snap = latestRegions
                                        val targets = if (latestSelectedIds.isNotEmpty()) {
                                            latestSelectedIds
                                        } else {
                                            snap.map { it.id }.toSet()
                                        }
                                        val tRegs = snap.filter { it.id in targets }
                                        val minStart = tRegs.minOfOrNull { it.startMs } ?: 0L
                                        val maxEnd = tRegs.maxOfOrNull { it.endMs } ?: 40L
                                        barSnapshot = snap
                                        barTargetIds = targets
                                        barAnchorMs = minStart
                                        barOrigSpanMs = (maxEnd - minStart).coerceAtLeast(40L)
                                        barAccumPx = 0f
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        barAccumPx += dragAmount
                                        val deltaMs = (barAccumPx * msPerPx).roundToLong()
                                        val (rescaled, speedMult) = PitchCorrectionOps.stretchRegionSpeed(
                                            origRegionsSnapshot = barSnapshot,
                                            targetIds = barTargetIds,
                                            anchorMs = barAnchorMs,
                                            origSpanMs = barOrigSpanMs,
                                            deltaMs = deltaMs
                                        )
                                        onLiveHudTextChange("Speed Stretch: ${String.format("%.2fx", speedMult)}")
                                        onRegionsUpdated(rescaled)
                                    },
                                    onDragEnd = { onLiveHudTextChange(null) },
                                    onDragCancel = { onLiveHudTextChange(null) }
                                )
                            }
                            .testTag("pitch_phrase_speed_handle")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (selectedRegionIds.isNotEmpty()) "Speed (${selectedRegionIds.size} sel)" else "Speed Stretch",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                contentDescription = "Drag to stretch pitch speed",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
