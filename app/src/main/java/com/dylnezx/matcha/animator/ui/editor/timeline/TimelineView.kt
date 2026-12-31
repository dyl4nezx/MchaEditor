package com.dylnezx.matcha.animator.ui.editor.timeline

import android.widget.Toast
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordUiState
import com.dylnezx.matcha.animator.ui.editor.effects.EffectsClipboard
import com.dylnezx.matcha.animator.ui.editor.effects.cloneLayerWithEffects
import com.dylnezx.matcha.animator.ui.editor.common.RenameLayerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.common.performSnapHaptic
import com.dylnezx.matcha.animator.ui.editor.keyframe.TimelineLayerCurveEditorDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private data class TimelineDisplayRow(
    val layer: Layer,
    val depth: Int,
    val parentGroupId: String? = null
)

private fun buildTimelineDisplayRows(
    layers: List<Layer>,
    depth: Int = 0,
    parentGroupId: String? = null
): List<TimelineDisplayRow> {
    val result = mutableListOf<TimelineDisplayRow>()
    for (layer in layers) {
        result.add(TimelineDisplayRow(layer, depth, parentGroupId))
        if (layer is GroupLayer && layer.isExpanded) {
            result.addAll(buildTimelineDisplayRows(layer.children, depth + 1, layer.id))
        }
    }
    return result
}

internal fun swapSiblingLayers(
    layers: List<Layer>,
    draggedId: String,
    targetSiblingId: String
): List<Layer> {
    if (draggedId == targetSiblingId) return layers
    val idxA = layers.indexOfFirst { it.id == draggedId }
    val idxB = layers.indexOfFirst { it.id == targetSiblingId }
    if (idxA >= 0 && idxB >= 0) {
        val mutable = layers.toMutableList()
        val item = mutable.removeAt(idxA)
        mutable.add(idxB, item)
        return mutable
    }
    return layers.map { layer ->
        if (layer is GroupLayer) {
            val updatedChildren = swapSiblingLayers(layer.children, draggedId, targetSiblingId)
            if (updatedChildren !== layer.children) layer.copy(children = updatedChildren) else layer
        } else {
            layer
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineView(
    layers: List<Layer>,
    selectedLayerId: String?,
    selectedLayerIds: Set<String> = emptySet(),
    isMultiSelectMode: Boolean = false,
    durationMs: Long,
    currentTimeMs: Long = 0L,
    currentTimeProvider: () -> Long = { currentTimeMs },
    isPlaying: Boolean = false,
    onSeek: (Long) -> Unit = {},
    onPlayPause: () -> Unit = {},
    onLayerSelected: (String) -> Unit = {},
    onToggleLayerMultiSelect: (String) -> Unit = {},
    onSelectAllLayers: () -> Unit = {},
    onToggleMultiSelectMode: () -> Unit = {},
    onGroupSelectedLayers: () -> Unit = {},
    onUngroupLayer: ((String) -> Unit)? = null,
    onDeleteSelectedLayers: (() -> Unit)? = null,
    onLayerUpdated: (Layer) -> Unit = {},
    onReorderLayers: ((List<Layer>) -> Unit)? = null,
    onDeleteLayer: ((String) -> Unit)? = null,
    onDuplicateLayer: ((Layer) -> Unit)? = null,
    onExtractAudio: ((MediaLayer) -> Unit)? = null,
    onSplitLayer: ((Layer) -> Unit)? = null,
    projectFps: Int = 30,
    bpm: Float = 120f,
    beatsAndMeasuresEnabled: Boolean = false,
    onBpmChange: (Float) -> Unit = {},
    onBeatsToggle: (Boolean) -> Unit = {},
    onAddMidiLayer: (() -> Unit)? = null,
    onImportMidi: (() -> Unit)? = null,
    markers: List<TimelineMarker> = emptyList(),
    onUpdateMarker: ((String, Long?, Long?, String?) -> Unit)? = null,
    onDeleteMarker: ((String) -> Unit)? = null,
    onClearAllMarkers: (() -> Unit)? = null,
    showBeatsControlsInToolbar: Boolean = true,
    clipEditMode: Boolean? = null,
    onClipEditModeChange: ((Boolean) -> Unit)? = null,
    pxPerMsState: Float? = null,
    onPxPerMsChange: ((Float) -> Unit)? = null,
    snapEnabledState: Boolean? = null,
    onSnapEnabledChange: ((Boolean) -> Unit)? = null,
    compactMode: Boolean = false,
    voiceRecordState: TimelineVoiceRecordUiState? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    var pendingReorderedLayers by remember { mutableStateOf<List<Layer>?>(null) }
    val activeLayers = pendingReorderedLayers ?: layers
    val liveTimingOverrides = remember { mutableStateMapOf<String, Pair<Long, Long>>() }
    val recPlayheadMs = if (voiceRecordState?.isCapturingOrArming == true) currentTimeMs else 0L
    val totalDuration by remember(durationMs, activeLayers, voiceRecordState, recPlayheadMs) {
        derivedStateOf {
            var maxEnd = if (liveTimingOverrides.isEmpty()) {
                durationMs.coerceAtLeast(500L)
            } else {
                var m = 0L
                for (layer in activeLayers) {
                    val override = liveTimingOverrides[layer.id]
                    val end = if (override != null) {
                        override.first + override.second
                    } else {
                        layer.startTimeMs + layer.durationMs
                    }
                    if (end > m) m = end
                }
                m.coerceAtLeast(500L)
            }
            if (voiceRecordState != null && voiceRecordState.isActiveOnTimeline) {
                val recEnd = computeLiveVoiceClipEndMs(voiceRecordState, recPlayheadMs)
                val paddedEnd = if (voiceRecordState.isCapturingOrArming) recEnd + 1000L else recEnd
                if (paddedEnd > maxEnd) maxEnd = paddedEnd
            }
            maxEnd.coerceAtLeast(500L)
        }
    }

    var viewportWidthPx by remember { mutableIntStateOf(1) }
    var tracksViewportHeightPx by remember { mutableIntStateOf(1) }
    var internalPxPerMs by rememberSaveable { mutableFloatStateOf(-1f) }
    var internalClipEditMode by rememberSaveable { mutableStateOf(true) }
    var internalSnapEnabled by rememberSaveable { mutableStateOf(true) }
    var trackHeightDp by rememberSaveable { mutableFloatStateOf(24f) }
    var expandedTrackIdsList by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val expandedTrackIds = remember(expandedTrackIdsList) { expandedTrackIdsList.toSet() }

    val rawPxPerMs = pxPerMsState ?: internalPxPerMs
    val effectiveClipEditMode = clipEditMode ?: internalClipEditMode
    val snapEnabled = snapEnabledState ?: internalSnapEnabled
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentOnPlayPause by rememberUpdatedState(onPlayPause)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentSelectedLayerId by rememberUpdatedState(selectedLayerId)
    val currentIsMultiSelectMode by rememberUpdatedState(isMultiSelectMode)
    val currentOnLayerSelected by rememberUpdatedState(onLayerSelected)

    fun updatePxPerMs(newVal: Float) {
        internalPxPerMs = newVal
        onPxPerMsChange?.invoke(newVal)
    }

    fun updateClipEditMode(newVal: Boolean) {
        internalClipEditMode = newVal
        onClipEditModeChange?.invoke(newVal)
    }

    fun updateSnapEnabled(newVal: Boolean) {
        internalSnapEnabled = newVal
        onSnapEnabledChange?.invoke(newVal)
    }

    val effectivePxPerMs = remember(rawPxPerMs, viewportWidthPx, totalDuration) {
        if (rawPxPerMs < 0f) {
            computeFitPxPerMs(viewportWidthPx.toFloat(), totalDuration)
        } else {
            rawPxPerMs.coerceIn(MIN_PX_PER_MS, MAX_PX_PER_MS)
        }
    }

    LaunchedEffect(viewportWidthPx, totalDuration) {
        if (rawPxPerMs < 0f && viewportWidthPx > 1) {
            updatePxPerMs(computeFitPxPerMs(viewportWidthPx.toFloat(), totalDuration))
        }
    }

    var activeFlingJob by remember { mutableStateOf<Job?>(null) }
    var scrubFloatMs by remember { mutableStateOf<Double?>(null) }

    fun zoomAnchored(targetPxPerMs: Float) {
        activeFlingJob?.cancel()
        scrubFloatMs = null
        updatePxPerMs(targetPxPerMs.coerceIn(MIN_PX_PER_MS, MAX_PX_PER_MS))
    }

    fun pauseIfPlaying() {
        if (currentIsPlaying) {
            currentOnPlayPause()
        }
    }

    fun panByDeltaPx(dragAmountPx: Float) {
        activeFlingJob?.cancel()
        pauseIfPlaying()
        val pxScale = effectivePxPerMs.coerceAtLeast(MIN_PX_PER_MS)
        val baseMs = scrubFloatMs ?: currentTimeProvider().toDouble()
        val nextMs = (baseMs - (dragAmountPx / pxScale)).coerceIn(0.0, totalDuration.toDouble())
        scrubFloatMs = nextMs
        currentOnSeek(nextMs.roundToLong())
    }

    fun flingByVelocityX(velocityX: Float) {
        scrubFloatMs = null
        if (abs(velocityX) < 120f) return
        pauseIfPlaying()
        activeFlingJob?.cancel()
        activeFlingJob = coroutineScope.launch {
            var lastVal = 0f
            var floatTime = currentTimeProvider().toDouble()
            val pxScale = effectivePxPerMs.coerceAtLeast(MIN_PX_PER_MS)
            val decay = exponentialDecay<Float>(frictionMultiplier = 2.2f)
            AnimationState(initialValue = 0f, initialVelocity = velocityX).animateDecay(decay) {
                val dx = value - lastVal
                lastVal = value
                floatTime = (floatTime - (dx / pxScale)).coerceIn(0.0, totalDuration.toDouble())
                currentOnSeek(floatTime.roundToLong())
                if ((floatTime <= 0.0 && dx > 0f) || (floatTime >= totalDuration.toDouble() && dx < 0f)) {
                    cancelAnimation()
                }
            }
        }
    }

    var layerForActionSheet by remember { mutableStateOf<Layer?>(null) }
    var layerToDelete by remember { mutableStateOf<Layer?>(null) }
    var showSelectLayersMenu by remember { mutableStateOf(false) }
    var isRenaming by remember { mutableStateOf<Boolean>(false) }
    var layerToRename by remember { mutableStateOf<Layer?>(null) }
    var activeMarkerDialogTarget by remember { mutableStateOf<TimelineMarker?>(null) }
    var showMarkersManagerDialog by remember { mutableStateOf(false) }

    var reorderingLayerId by remember { mutableStateOf<String?>(null) }
    var reorderDragOffsetY by remember { mutableFloatStateOf(0f) }

    val selectedLayer = activeLayers.findLayerRecursive(selectedLayerId)
    val displayRows = remember(activeLayers) { buildTimelineDisplayRows(activeLayers) }
    val verticalListState = rememberLazyListState()
    val rowSpacingDp = remember(trackHeightDp) { (trackHeightDp.coerceIn(20f, 140f) * 0.11f).dp }

    LaunchedEffect(selectedLayerId) {
        if (selectedLayerId != null) {
            val idx = displayRows.indexOfFirst { it.layer.id == selectedLayerId }
            if (idx >= 0) {
                val offset = if (voiceRecordState?.isActiveOnTimeline == true) 1 else 0
                val targetIdx = idx + offset
                val visibleIndices = verticalListState.layoutInfo.visibleItemsInfo.map { it.index }
                if (targetIdx !in visibleIndices) {
                    verticalListState.animateScrollToItem(targetIdx)
                }
            }
        }
    }

    LaunchedEffect(voiceRecordState?.isActiveOnTimeline) {
        if (voiceRecordState?.isActiveOnTimeline == true) {
            verticalListState.animateScrollToItem(0)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(vertical = if (compactMode) 2.dp else 4.dp)
            .then(if (compactMode) Modifier else Modifier.imePadding())
    ) {
        // Timeline Header: Centered Total Duration -> [Snap | Transport | Zoom]
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            if (!currentIsMultiSelectMode && currentSelectedLayerId != null) {
                                currentOnLayerSelected("")
                            }
                        }
                    )
                }
                .padding(horizontal = 8.dp)
                .padding(bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = formatTime(totalDuration),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("timeline_duration_text")
            )

            Spacer(modifier = Modifier.height(2.dp))

            Box(
                modifier = Modifier.fillMaxWidth()
            ) {
                FilterChip(
                    selected = snapEnabled,
                    onClick = { updateSnapEnabled(!snapEnabled) },
                    label = {
                        Text(
                            text = "Snap",
                            fontSize = 10.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .height(28.dp)
                        .testTag("timeline_snap_toggle")
                )

                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { onSeek(0L) },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("timeline_skip_start_button")
                    ) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Start", modifier = Modifier.size(20.dp))
                    }

                    FilledIconButton(
                        onClick = onPlayPause,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("timeline_play_pause_button"),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = { onSeek(totalDuration) },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("timeline_skip_end_button")
                    ) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "End", modifier = Modifier.size(20.dp))
                    }
                }

                // Horizontal zoom controls (- / Fit / +)
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { zoomAnchored(effectivePxPerMs / 1.5f) },
                        modifier = Modifier
                            .size(24.dp)
                            .testTag("timeline_zoom_out_button")
                    ) {
                        Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom Out", modifier = Modifier.size(15.dp))
                    }
                    TextButton(
                        onClick = {
                            activeFlingJob?.cancel()
                            scrubFloatMs = null
                            updatePxPerMs(computeFitPxPerMs(viewportWidthPx.toFloat(), totalDuration))
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(22.dp)
                            .defaultMinSize(minWidth = 28.dp, minHeight = 22.dp)
                            .testTag("timeline_zoom_fit_button")
                    ) {
                        Text("Fit", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(
                        onClick = { zoomAnchored(effectivePxPerMs * 1.5f) },
                        modifier = Modifier
                            .size(24.dp)
                            .testTag("timeline_zoom_in_button")
                    ) {
                        Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom In", modifier = Modifier.size(15.dp))
                    }
                }
            }
        }

        // Toolbar Row: Snap, (optional Beats/BPM), Track Height controls, Select Layers, Selected Layer Actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
            ) {
                if (showBeatsControlsInToolbar) {
                    Text(
                        "Beats",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Switch(
                        checked = beatsAndMeasuresEnabled,
                        onCheckedChange = { onBeatsToggle(it) },
                        modifier = Modifier
                            .height(28.dp)
                            .testTag("beats_and_measures_switch")
                    )
                }
                if (showBeatsControlsInToolbar && beatsAndMeasuresEnabled) {
                    val activeFinest = finestGridLevel(bpm, effectivePxPerMs)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {}
                            .testTag("timeline_grid_resolution_hint")
                    ) {
                        Text(
                            text = "grid: ${activeFinest.level.label}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }

                    val presetBpms = listOf(120f, 140f, 180f)
                    presetBpms.forEach { preset ->
                        val isSelected = abs(bpm - preset) < 0.1f
                        FilterChip(
                            selected = isSelected,
                            onClick = { onBpmChange(preset) },
                            label = { Text("${preset.toInt()}", fontSize = 10.sp) },
                            modifier = Modifier
                                .height(30.dp)
                                .testTag("bpm_chip_${preset.toInt()}")
                        )
                    }

                    val clampedBpm = bpm.coerceIn(20f, 300f)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        SnappingSlider(
                            value = clampedBpm,
                            onValueChange = { raw ->
                                val snapped = kotlin.math.round(raw).coerceIn(20f, 300f)
                                if (abs(snapped - clampedBpm) >= 0.5f) {
                                    onBpmChange(snapped)
                                }
                            },
                            valueRange = 20f..300f,
                            paramName = "BPM",
                            snapToInt = true,
                            modifier = Modifier
                                .width(124.dp)
                                .height(28.dp)
                                .testTag("bpm_slider")
                        )
                    }
                    TypeableValueChip(
                        value = clampedBpm,
                        label = "Project BPM",
                        range = 20f..300f,
                        unit = "BPM",
                        snapToInt = true,
                        onValueCommitted = { onBpmChange(it.coerceIn(20f, 300f)) },
                        modifier = Modifier.testTag("bpm_value_text")
                    )
                    if (onAddMidiLayer != null) {
                        FilledTonalButton(
                            onClick = onAddMidiLayer,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier
                                .height(30.dp)
                                .testTag("add_midi_layer_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Piano,
                                contentDescription = "Add MIDI Note Layer",
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("+ MIDI", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (onImportMidi != null) {
                        OutlinedButton(
                            onClick = onImportMidi,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier
                                .height(30.dp)
                                .testTag("import_midi_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FileOpen,
                                contentDescription = "Import MIDI file",
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Import .mid", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Vertical Track Height controls (tracks - / +)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text("Tracks", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(
                            onClick = { trackHeightDp = (trackHeightDp - 12f).coerceIn(20f, 140f) },
                            modifier = Modifier
                                .size(22.dp)
                                .testTag("timeline_track_zoom_out")
                        ) {
                            Icon(Icons.Filled.Remove, contentDescription = "Shorter Tracks", modifier = Modifier.size(13.dp))
                        }
                        IconButton(
                            onClick = { trackHeightDp = (trackHeightDp + 12f).coerceIn(20f, 140f) },
                            modifier = Modifier
                                .size(22.dp)
                                .testTag("timeline_track_zoom_in")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Taller Tracks", modifier = Modifier.size(13.dp))
                        }
                    }
                }

                // Select Layers Menu Button
                Box {
                    IconButton(
                        onClick = { showSelectLayersMenu = true },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("select_layers_menu_button")
                    ) {
                        if (isMultiSelectMode && selectedLayerIds.isNotEmpty()) {
                            BadgedBox(
                                badge = {
                                    Badge { Text("${selectedLayerIds.size}", fontSize = 8.sp) }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Layers,
                                    contentDescription = "Select Layers Options",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Layers,
                                contentDescription = "Select Layers Options",
                                tint = if (isMultiSelectMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showSelectLayersMenu,
                        onDismissRequest = { showSelectLayersMenu = false },
                        modifier = Modifier.testTag("select_layers_dropdown")
                    ) {
                        DropdownMenuItem(
                            text = { Text("Select All Layers") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.DoneAll,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                showSelectLayersMenu = false
                                onSelectAllLayers()
                            },
                            modifier = Modifier.testTag("menu_select_all_layers")
                        )
                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("Select Multiple Layers")
                                    if (isMultiSelectMode) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Active",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Checklist,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                showSelectLayersMenu = false
                                onToggleMultiSelectMode()
                            },
                            modifier = Modifier.testTag("menu_select_multiple_layers")
                        )
                        DropdownMenuItem(
                            text = { Text("Group Layers") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Layers,
                                    contentDescription = null,
                                    tint = if (selectedLayerIds.size >= 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                showSelectLayersMenu = false
                                if (layers.size < 2) {
                                    Toast.makeText(context, "Add at least 2 layers to create a group", Toast.LENGTH_SHORT).show()
                                } else if (selectedLayerIds.size < 2) {
                                    if (!isMultiSelectMode) {
                                        onToggleMultiSelectMode()
                                    }
                                    Toast.makeText(context, "Tap 2 or more layers, then tap Group Layers", Toast.LENGTH_SHORT).show()
                                } else {
                                    onGroupSelectedLayers()
                                }
                            },
                            modifier = Modifier.testTag("menu_group_layers")
                        )
                    }
                }
            }

            // Right: Multi-select batch actions OR Contextual Selected Layer actions
            if (isMultiSelectMode) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            if (selectedLayerIds.size >= 2) {
                                onGroupSelectedLayers()
                            } else {
                                Toast.makeText(context, "Select 2 or more layers to group", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = selectedLayerIds.size >= 2,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier
                            .height(28.dp)
                            .testTag("multi_select_group_button")
                    ) {
                        Icon(Icons.Rounded.Layers, contentDescription = "Group", modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Group (${selectedLayerIds.size})", fontSize = 10.sp)
                    }
                    if (onDeleteSelectedLayers != null && selectedLayerIds.isNotEmpty()) {
                        IconButton(
                            onClick = onDeleteSelectedLayers,
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("multi_select_delete_button")
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Delete Selected Layers",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    IconButton(
                        onClick = onToggleMultiSelectMode,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("multi_select_done_button")
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = "Done Selecting",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            } else if (selectedLayer != null) {
                val minSplitLen = kotlin.math.max(50L, 1000L / projectFps.coerceAtLeast(1))
                val canSplit = currentTimeMs >= selectedLayer.startTimeMs + minSplitLen &&
                    currentTimeMs <= (selectedLayer.startTimeMs + selectedLayer.durationMs - minSplitLen)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Surface(
                        onClick = {
                            layerToRename = selectedLayer
                            isRenaming = true
                        },
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier
                            .widthIn(max = 104.dp)
                            .height(28.dp)
                            .testTag("timeline_rename_selected_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = selectedLayer.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                Icons.Filled.Edit,
                                contentDescription = "Rename ${selectedLayer.name}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }

                    var showLayerSelectDropdown by remember { mutableStateOf(false) }
                    Box {
                        IconButton(
                            onClick = { showLayerSelectDropdown = true },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("timeline_layer_select_button")
                        ) {
                            Icon(
                                Icons.Rounded.Layers,
                                contentDescription = "Select Layer",
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        DropdownMenu(
                            expanded = showLayerSelectDropdown,
                            onDismissRequest = { showLayerSelectDropdown = false }
                        ) {
                            activeLayers.flattenLeafLayers().forEach { l ->
                                DropdownMenuItem(
                                    text = { Text(l.name) },
                                    onClick = {
                                        showLayerSelectDropdown = false
                                        onLayerSelected(l.id)
                                    }
                                )
                            }
                        }
                    }

                    if (onSplitLayer != null) {
                        IconButton(
                            onClick = { onSplitLayer(selectedLayer) },
                            enabled = canSplit,
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("action_split_layer_${selectedLayer.id}")
                        ) {
                            Icon(
                                Icons.Filled.ContentCut,
                                contentDescription = "Split Layer",
                                modifier = Modifier.size(16.dp),
                                tint = if (canSplit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                        }
                    }

                    if (onDuplicateLayer != null) {
                        IconButton(
                            onClick = { onDuplicateLayer(selectedLayer) },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("action_duplicate_layer_${selectedLayer.id}")
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = "Duplicate Layer",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    if (onExtractAudio != null && selectedLayer is MediaLayer) {
                        IconButton(
                            onClick = { onExtractAudio(selectedLayer) },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("action_extract_audio_${selectedLayer.id}")
                        ) {
                            Icon(
                                Icons.Rounded.AudioFile,
                                contentDescription = "Extract Audio",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    if (onDeleteLayer != null) {
                        IconButton(
                            onClick = { layerToDelete = selectedLayer },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("delete_layer_button_${selectedLayer.id}")
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Delete Layer",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    IconButton(
                        onClick = { layerForActionSheet = selectedLayer },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = "Layer Settings",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // Full-bleed Virtualized Ruler + Time Bubble + Tracks Viewport + Center Playhead
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val measuredViewportPx = constraints.maxWidth.coerceAtLeast(1)
            SideEffect {
                if (viewportWidthPx != measuredViewportPx) {
                    viewportWidthPx = measuredViewportPx
                }
            }

            val textMeasurer = rememberTextMeasurer()
            val primaryColor = MaterialTheme.colorScheme.primary
            val onSurfaceColor = MaterialTheme.colorScheme.onSurface
            val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
            val tertiaryColor = MaterialTheme.colorScheme.tertiary

            val rulerMajorTextStyle = remember(primaryColor) {
                TextStyle(color = primaryColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            val rulerMinorTextStyle = remember(onSurfaceVariantColor) {
                TextStyle(color = onSurfaceVariantColor.copy(alpha = 0.78f), fontSize = 8.sp, fontWeight = FontWeight.Medium)
            }

            val safeH = trackHeightDp.coerceIn(20f, 140f)
            val topInsetDp = (safeH * 0.24f).coerceIn(4f, 8f).dp
            val rulerHeightDp = (safeH * 0.80f).coerceIn(18f, 24f).dp
            val bubbleGapDp = (safeH * 0.45f).coerceIn(8f, 14f).dp
            val bubbleOverlapRulerDp = 3.dp
            val bubbleHeightDp = 17.dp

            val rulerView = LocalView.current
            val rulerHaptic = LocalHapticFeedback.current
            var lastRulerSnapMs by remember { mutableStateOf<Long?>(null) }
            val currentMarkersState by rememberUpdatedState(markers)
            val currentPxState by rememberUpdatedState(effectivePxPerMs)
            val currentTrackHeightState by rememberUpdatedState(trackHeightDp)
            val currentDisplayRowsState by rememberUpdatedState(displayRows)
            val currentPendingLayersState by rememberUpdatedState(pendingReorderedLayers)

            val deselectOnEmptyTap: () -> Unit = {
                if (!currentIsMultiSelectMode && currentSelectedLayerId != null) {
                    currentOnLayerSelected("")
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(topInsetDp)
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { deselectOnEmptyTap() })
                            }
                    )

                    // Full-width ruler (ticks only when Beats is off; Beats labels when Beats is on)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rulerHeightDp)
                            .pointerInput(
                                totalDuration,
                                viewportWidthPx,
                                effectivePxPerMs,
                                beatsAndMeasuresEnabled,
                                bpm,
                                snapEnabled,
                                markers
                            ) {
                                val markerHitSlopPx = with(density) { 24.dp.toPx() }
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val downX = down.position.x
                                    val velocityTracker = VelocityTracker()
                                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                                    var dragged = false
                                    val dragStartChange = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                        awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                            change.consume()
                                            dragged = true
                                        }
                                    }

                                    val stillPressedAfterTimeout = !dragged && dragStartChange == null &&
                                        currentEvent.changes.any { it.id == down.id && it.pressed }

                                    val pxScale = currentPxState.coerceAtLeast(MIN_PX_PER_MS)
                                    if (stillPressedAfterTimeout) {
                                        val leftEdgeMs = computeLeftEdgeMsDouble(currentTimeProvider(), viewportWidthPx, pxScale)
                                        val nearbyMarker = currentMarkersState.minByOrNull { m ->
                                            val mx = ((m.timeMs - leftEdgeMs) * pxScale).toFloat()
                                            abs(downX - mx)
                                        }?.takeIf { m ->
                                            val mx = ((m.timeMs - leftEdgeMs) * pxScale).toFloat()
                                            val mEndX = ((m.timeMs + m.durationMs - leftEdgeMs) * pxScale).toFloat()
                                            abs(downX - mx) <= markerHitSlopPx ||
                                                (m.durationMs > 0L && downX in mx..mEndX)
                                        }
                                        if (nearbyMarker != null) {
                                            activeMarkerDialogTarget = nearbyMarker
                                        } else if (currentMarkersState.isNotEmpty()) {
                                            showMarkersManagerDialog = true
                                        }
                                    } else if (!dragged || dragStartChange == null) {
                                        // Tap on ruler -> seek to tapped time (view recenters on it)
                                        activeFlingJob?.cancel()
                                        scrubFloatMs = null
                                        pauseIfPlaying()
                                        val leftEdgeMs = computeLeftEdgeMsDouble(currentTimeProvider(), viewportWidthPx, pxScale)
                                        val rawMs = (leftEdgeMs + (downX / pxScale)).roundToLong()
                                        val (snappedMs, snapPoint) = snapTimelineScrubTime(
                                            rawMs = rawMs,
                                            totalDurationMs = totalDuration,
                                            beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                            bpm = bpm,
                                            pxPerMs = pxScale,
                                            snapEnabled = snapEnabled,
                                            markers = currentMarkersState
                                        )
                                        if (snapPoint != null && snapPoint != lastRulerSnapMs) {
                                            lastRulerSnapMs = snapPoint
                                            performSnapHaptic(rulerView, rulerHaptic, isMajorSnap = true)
                                        } else if (snapPoint == null) {
                                            lastRulerSnapMs = null
                                        }
                                        onSeek(snappedMs)
                                    } else {
                                        activeFlingJob?.cancel()
                                        pauseIfPlaying()
                                        var rawDragMsFloat = currentTimeProvider().toDouble()
                                        horizontalDrag(dragStartChange.id) { change ->
                                            val dx = change.positionChange().x
                                            change.consume()
                                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                                            rawDragMsFloat = (rawDragMsFloat - (dx / pxScale))
                                                .coerceIn(0.0, totalDuration.toDouble())
                                            val (snappedMs, snapPoint) = snapTimelineScrubTime(
                                                rawMs = rawDragMsFloat.roundToLong(),
                                                totalDurationMs = totalDuration,
                                                beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                                bpm = bpm,
                                                pxPerMs = pxScale,
                                                snapEnabled = snapEnabled,
                                                markers = currentMarkersState
                                            )
                                            if (snapPoint != null && snapPoint != lastRulerSnapMs) {
                                                lastRulerSnapMs = snapPoint
                                                performSnapHaptic(rulerView, rulerHaptic, isMajorSnap = true)
                                            } else if (snapPoint == null) {
                                                lastRulerSnapMs = null
                                            }
                                            onSeek(snappedMs)
                                        }
                                        flingByVelocityX(velocityTracker.calculateVelocity().x)
                                    }
                                    lastRulerSnapMs = null
                                }
                            }
                    ) {
                        TimelineRulerCanvas(
                            totalDurationMs = totalDuration,
                            pxPerMs = effectivePxPerMs,
                            currentTimeProvider = currentTimeProvider,
                            beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                            bpm = bpm,
                            markers = markers,
                            textMeasurer = textMeasurer,
                            rulerMajorTextStyle = rulerMajorTextStyle,
                            rulerMinorTextStyle = rulerMinorTextStyle,
                            primaryColor = primaryColor,
                            onSurfaceColor = onSurfaceColor,
                            tertiaryColor = tertiaryColor,
                            modifier = Modifier.testTag("timeline_ruler_canvas")
                        )
                    }

                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((bubbleHeightDp - bubbleOverlapRulerDp) + bubbleGapDp)
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { deselectOnEmptyTap() })
                            }
                            .testTag("timeline_bubble_gap_area")
                    )

                    // Tracks Area: Full-width Grid Canvas + Virtualized LazyColumn + Pinch + Pan/Fling
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onSizeChanged { tracksViewportHeightPx = it.height }
                            // Two-finger pinch-to-zoom (horizontal = pxPerMs anchored at center playhead; vertical = trackHeightDp)
                            .pointerInput(totalDuration, viewportWidthPx) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    var prevSpanX = 0f
                                    var prevSpanY = 0f
                                    var wasPinching = false
                                    do {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.filter { it.pressed }
                                        if (pressed.size >= 2) {
                                            val p1 = pressed[0].position
                                            val p2 = pressed[1].position
                                            val spanX = abs(p1.x - p2.x)
                                            val spanY = abs(p1.y - p2.y)
                                            if (wasPinching) {
                                                if (spanX > spanY && prevSpanX > 16f && spanX > 16f) {
                                                    val zoomFactor = (spanX / prevSpanX).coerceIn(0.75f, 1.35f)
                                                    zoomAnchored(currentPxState * zoomFactor)
                                                } else if (spanY >= spanX && prevSpanY > 16f && spanY > 16f) {
                                                    val zoomY = (spanY / prevSpanY).coerceIn(0.75f, 1.35f)
                                                    trackHeightDp = (currentTrackHeightState * zoomY).coerceIn(20f, 140f)
                                                }
                                            }
                                            prevSpanX = spanX
                                            prevSpanY = spanY
                                            wasPinching = true
                                            pressed.forEach { it.consume() }
                                        } else {
                                            wasPinching = false
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            }
                            // Single-finger horizontal pan on empty area outside bars -> scrub time
                            .pointerInput(totalDuration, viewportWidthPx, effectivePxPerMs) {
                                val vt = VelocityTracker()
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        activeFlingJob?.cancel()
                                        scrubFloatMs = currentTimeProvider().toDouble()
                                        pauseIfPlaying()
                                    },
                                    onDragEnd = { flingByVelocityX(vt.calculateVelocity().x) },
                                    onDragCancel = { scrubFloatMs = null }
                                ) { change, dragAmount ->
                                    change.consume()
                                    vt.addPosition(change.uptimeMillis, change.position)
                                    panByDeltaPx(dragAmount)
                                }
                            }
                            // Tap empty space in timeline tracks area to deselect active layer
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { deselectOnEmptyTap() })
                            }
                            .testTag("timeline_tracks_viewport")
                    ) {
                        // Full-width Grid Canvas (reads currentTimeProvider in DrawScope -> 0 recompositions)
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .testTag("timeline_grid_canvas")
                        ) {
                            val pxScale = effectivePxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                            val leftEdgeMs = computeLeftEdgeMsDouble(currentTimeProvider(), viewportWidthPx, pxScale)
                            val visibleEndMs = leftEdgeMs + (size.width / pxScale) + 2.0
                            val maxDurDouble = totalDuration.toDouble()

                            if (beatsAndMeasuresEnabled && bpm > 0f) {
                                val levels = activeLevels(bpm, pxScale)
                                for (levelIdx in levels.indices.reversed()) {
                                    val active = levels[levelIdx]
                                    val stepMs = active.stepMs
                                    val startIdx = floor(leftEdgeMs / stepMs).toLong().coerceAtLeast(0L)
                                    val endIdx = ceil(minOf(visibleEndMs, maxDurDouble) / stepMs).toLong().coerceAtLeast(startIdx)
                                    val (lineColor, strokeW) = when (active.level) {
                                        GridLevel.BAR -> primaryColor.copy(alpha = 0.28f) to 1.5.dp.toPx()
                                        GridLevel.BEAT -> onSurfaceColor.copy(alpha = 0.13f) to 1.dp.toPx()
                                        GridLevel.EIGHTH -> onSurfaceColor.copy(alpha = 0.08f) to 0.8.dp.toPx()
                                        GridLevel.SIXTEENTH -> onSurfaceColor.copy(alpha = 0.055f) to 0.6.dp.toPx()
                                        GridLevel.THIRTY_SECOND -> onSurfaceColor.copy(alpha = 0.04f) to 0.5.dp.toPx()
                                        GridLevel.MS_100 -> tertiaryColor.copy(alpha = 0.12f) to 0.8.dp.toPx()
                                        GridLevel.MS_10 -> tertiaryColor.copy(alpha = 0.09f) to 0.6.dp.toPx()
                                        GridLevel.MS_1 -> tertiaryColor.copy(alpha = 0.06f) to 0.5.dp.toPx()
                                    }
                                    for (idx in startIdx..endIdx) {
                                        val tMs = idx * stepMs
                                        if (tMs < 0.0 || tMs > maxDurDouble) continue
                                        val x = ((tMs - leftEdgeMs) * pxScale).toFloat()
                                        if (x < -1f || x > size.width + 1f) continue
                                        drawLine(
                                            color = lineColor,
                                            start = Offset(x, 0f),
                                            end = Offset(x, size.height),
                                            strokeWidth = strokeW
                                        )
                                    }
                                }
                            } else {
                                val candidateSteps = listOf(10_000L, 5_000L, 2_000L, 1_000L, 500L, 200L, 100L)
                                val step = candidateSteps.lastOrNull { it * pxScale >= 48f } ?: 10_000L
                                val startIdx = floor(leftEdgeMs / step).toLong().coerceAtLeast(0L)
                                val endIdx = ceil(minOf(visibleEndMs, maxDurDouble) / step).toLong().coerceAtLeast(startIdx)
                                for (i in startIdx..endIdx) {
                                    val tMs = i * step
                                    if (tMs < 0L || tMs > totalDuration) continue
                                    val x = ((tMs - leftEdgeMs) * pxScale).toFloat()
                                    if (x in 0f..size.width) {
                                        drawLine(
                                            color = onSurfaceColor.copy(alpha = 0.07f),
                                            start = Offset(x, 0f),
                                            end = Offset(x, size.height),
                                            strokeWidth = 0.8.dp.toPx()
                                        )
                                    }
                                }
                            }

                            // Subtle vertical guide lines for TimelineMarkers
                            val guideColor = Color(0xFFFFB300)
                            markers.forEach { marker ->
                                val mx = ((marker.timeMs - leftEdgeMs) * pxScale).toFloat()
                                if (marker.durationMs > 0L) {
                                    val endX = ((marker.timeMs + marker.durationMs - leftEdgeMs) * pxScale).toFloat()
                                    if (endX >= 0f && mx <= size.width) {
                                        val left = mx.coerceIn(0f, size.width)
                                        val right = endX.coerceIn(left, size.width)
                                        drawRect(
                                            color = guideColor.copy(alpha = 0.07f),
                                            topLeft = Offset(left, 0f),
                                            size = Size((right - left).coerceAtLeast(1f), size.height)
                                        )
                                    }
                                }
                                if (mx in -1f..(size.width + 1f)) {
                                    drawLine(
                                        color = guideColor.copy(alpha = 0.35f),
                                        start = Offset(mx, 0f),
                                        end = Offset(mx, size.height),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                }
                            }
                        }

                        // Layer tracks LazyColumn
                        val hasLiveVoiceTrack = voiceRecordState?.isActiveOnTimeline == true
                        if (displayRows.isEmpty() && !hasLiveVoiceTrack) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    "No layers in scene",
                                    color = onSurfaceVariantColor,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        } else {
                            LazyColumn(
                                state = verticalListState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("timeline_layers_scrollable_list"),
                                contentPadding = PaddingValues(bottom = if (compactMode) 4.dp else 18.dp),
                                verticalArrangement = Arrangement.spacedBy(rowSpacingDp)
                            ) {
                                if (hasLiveVoiceTrack) {
                                    val liveState = voiceRecordState
                                    if (liveState != null) {
                                        item(key = "__live_voice_recording__") {
                                            TimelineLiveVoiceTrackBar(
                                                state = liveState,
                                                viewportWidthPx = viewportWidthPx,
                                                pxPerMs = effectivePxPerMs,
                                                currentTimeProvider = currentTimeProvider,
                                                trackHeightDp = trackHeightDp
                                            )
                                        }
                                    }
                                }
                                items(displayRows, key = { it.layer.id }) { row ->
                                    val layer = row.layer
                                    val isSelected = if (isMultiSelectMode) {
                                        layer.id in selectedLayerIds
                                    } else {
                                        layer.id == selectedLayerId
                                    }
                                    val isTrackExpanded = layer.id in expandedTrackIds
                                    val isReorderingThis = reorderingLayerId == layer.id

                                    InteractiveLayerTrackBar(
                                        layer = layer,
                                        depth = row.depth,
                                        totalDurationMs = totalDuration,
                                        viewportWidthPx = viewportWidthPx,
                                        pxPerMs = effectivePxPerMs,
                                        currentTimeProvider = currentTimeProvider,
                                        isPlaying = isPlaying,
                                        trackHeightDp = trackHeightDp,
                                        isTrackExpanded = isTrackExpanded,
                                        onToggleTrackExpand = {
                                            expandedTrackIdsList = if (isTrackExpanded) {
                                                expandedTrackIdsList - layer.id
                                            } else {
                                                expandedTrackIdsList + layer.id
                                            }
                                        },
                                        isSelected = isSelected,
                                        isMultiSelectMode = isMultiSelectMode,
                                        projectFps = projectFps,
                                        bpm = bpm,
                                        beatsAndMeasuresEnabled = beatsAndMeasuresEnabled,
                                        snapEnabled = snapEnabled,
                                        clipEditMode = effectiveClipEditMode,
                                        markers = markers,
                                        onSelect = {
                                            if (isMultiSelectMode) {
                                                onToggleLayerMultiSelect(layer.id)
                                            } else {
                                                onLayerSelected(if (layer.id == selectedLayerId) "" else layer.id)
                                            }
                                        },
                                        onToggleVisibility = {
                                            onLayerUpdated(layer.withVisible(!layer.isVisible))
                                        },
                                        onToggleGroupExpand = if (layer is GroupLayer) {
                                            { onLayerUpdated(layer.copy(isExpanded = !layer.isExpanded)) }
                                        } else null,
                                        onLongPress = { layerForActionSheet = layer },
                                        onLayerUpdated = onLayerUpdated,
                                        onLiveTimingChanged = { startMs, durMs ->
                                            liveTimingOverrides[layer.id] = startMs to durMs
                                        },
                                        onLiveTimingCleared = {
                                            liveTimingOverrides.remove(layer.id)
                                        },
                                        onPanTimeline = { dx -> panByDeltaPx(dx) },
                                        onPanTimelineFling = { vx -> flingByVelocityX(vx) },
                                        onReorderDragStart = {
                                            performSnapHaptic(rulerView, rulerHaptic, isMajorSnap = true)
                                            reorderingLayerId = layer.id
                                            pendingReorderedLayers = layers
                                            reorderDragOffsetY = 0f
                                        },
                                        onReorderDrag = { dy ->
                                            val working = currentPendingLayersState ?: return@InteractiveLayerTrackBar
                                            val rowsNow = currentDisplayRowsState
                                            val visibleItems = verticalListState.layoutInfo.visibleItemsInfo
                                            val curIdx = rowsNow.indexOfFirst { it.layer.id == layer.id }
                                            val curInfo = visibleItems.find { it.key == layer.id }
                                            if (curIdx < 0 || curInfo == null) {
                                                reorderDragOffsetY += dy
                                                return@InteractiveLayerTrackBar
                                            }
                                            var nextOffset = reorderDragOffsetY + dy
                                            val draggedCenterY = curInfo.offset + curInfo.size * 0.5f + nextOffset
                                            val parentGroupId = rowsNow[curIdx].parentGroupId

                                            val prevSibling = (curIdx - 1 downTo 0)
                                                .map { rowsNow[it] }
                                                .firstOrNull { it.parentGroupId == parentGroupId && it.depth == row.depth }
                                            val nextSibling = (curIdx + 1 until rowsNow.size)
                                                .map { rowsNow[it] }
                                                .firstOrNull { it.parentGroupId == parentGroupId && it.depth == row.depth }

                                            val prevInfo = prevSibling?.let { s -> visibleItems.find { it.key == s.layer.id } }
                                            val nextInfo = nextSibling?.let { s -> visibleItems.find { it.key == s.layer.id } }

                                            if (prevSibling != null && prevInfo != null && draggedCenterY < prevInfo.offset + prevInfo.size * 0.5f) {
                                                pendingReorderedLayers = swapSiblingLayers(working, layer.id, prevSibling.layer.id)
                                                nextOffset += (curInfo.offset - prevInfo.offset)
                                                performSnapHaptic(rulerView, rulerHaptic, isMajorSnap = false)
                                            } else if (nextSibling != null && nextInfo != null && draggedCenterY > nextInfo.offset + nextInfo.size * 0.5f) {
                                                pendingReorderedLayers = swapSiblingLayers(working, layer.id, nextSibling.layer.id)
                                                nextOffset -= (nextInfo.offset - curInfo.offset)
                                                performSnapHaptic(rulerView, rulerHaptic, isMajorSnap = false)
                                            }
                                            reorderDragOffsetY = nextOffset
                                        },
                                        onReorderDragEnd = {
                                            val finalOrder = currentPendingLayersState
                                            reorderingLayerId = null
                                            pendingReorderedLayers = null
                                            reorderDragOffsetY = 0f
                                            if (finalOrder != null && finalOrder != layers) {
                                                onReorderLayers?.invoke(finalOrder)
                                            }
                                        },
                                        onReorderDragCancel = {
                                            reorderingLayerId = null
                                            pendingReorderedLayers = null
                                            reorderDragOffsetY = 0f
                                        },
                                        isReorderingThisRow = isReorderingThis,
                                        reorderOffsetYPx = if (isReorderingThis) reorderDragOffsetY else 0f,
                                        onDelete = if (onDeleteLayer != null) { { layerToDelete = layer } } else null
                                    )
                                }
                            }
                        }
                    }
                }

                // Centered Timecode Bubble overlapping bottom of ruler zone
                TimelineTimeBubble(
                    currentTimeProvider = currentTimeProvider,
                    fps = projectFps,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = topInsetDp + rulerHeightDp - bubbleOverlapRulerDp)
                )

                // Full-height Playhead line at 50% width, drawn ABOVE ruler, bubble, and rows
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val centerX = size.width * 0.5f
                    val topY = topInsetDp.toPx()
                    drawLine(
                        color = primaryColor.copy(alpha = 0.85f),
                        start = Offset(centerX, topY),
                        end = Offset(centerX, size.height),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }
            }
        }
    }

    // Long-press Bottom Sheet Action Menu for Layer Adjustment
    layerForActionSheet?.let { targetLayer ->
        ModalBottomSheet(
            onDismissRequest = { layerForActionSheet = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val icon = getLayerIcon(targetLayer)
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = targetLayer.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Start: ${String.format("%.2f", targetLayer.startTimeMs / 1000f)}s | Duration: ${String.format("%.2f", targetLayer.durationMs / 1000f)}s | Speed: ${targetLayer.speedMultiplier}x",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                Text("Speed Multiplier", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.5f, 2.0f, 4.0f)
                    speeds.forEach { speed ->
                        FilterChip(
                            selected = targetLayer.speedMultiplier == speed,
                            onClick = {
                                val updated = updateLayerSpeed(targetLayer, speed)
                                layerForActionSheet = updated
                                onLayerUpdated(updated)
                            },
                            label = { Text("${speed}x", fontSize = 11.sp) },
                            modifier = Modifier.height(32.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                Text("Layer Duration", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val deltas = listOf(-500L to "-0.5s", 500L to "+0.5s", 1000L to "+1.0s", 2000L to "+2.0s")
                    deltas.forEach { (deltaMs, label) ->
                        OutlinedButton(
                            onClick = {
                                val ctx = RetimeContext(bpm, beatsAndMeasuresEnabled, projectFps)
                                val targetEnd = (targetLayer.startTimeMs + targetLayer.durationMs + deltaMs)
                                    .coerceAtLeast(targetLayer.startTimeMs + ctx.minLayerDurationMs)
                                val result = retimeLayer(targetLayer, targetLayer.startTimeMs, targetEnd, ctx)
                                if (result != null && result.layer != targetLayer) {
                                    layerForActionSheet = result.layer
                                    onLayerUpdated(result.layer)
                                } else if (result?.clampedToSourceLimit == true) {
                                    Toast.makeText(context, "Source end reached", Toast.LENGTH_SHORT).show()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .testTag("layer_duration_adjust_${deltaMs}")
                        ) {
                            Text(label, fontSize = 11.sp)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                Surface(
                    onClick = {
                        val target = targetLayer
                        layerToRename = target
                        layerForActionSheet = null
                        isRenaming = true
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("action_rename_layer_${targetLayer.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = "Rename Layer",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            "Rename Layer",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                if (onDuplicateLayer != null) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            onDuplicateLayer(target)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_duplicate_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = "Duplicate Layer",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Duplicate Layer",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // Copy Effects Stack Option
                Surface(
                    onClick = {
                        val target = targetLayer
                        layerForActionSheet = null
                        if (target.effects.isNotEmpty()) {
                            EffectsClipboard.copy(target.effects)
                            Toast.makeText(context, "Copied ${target.effects.size} effect${if (target.effects.size > 1) "s" else ""}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = if (targetLayer.effects.isNotEmpty()) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("action_copy_effects_${targetLayer.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy Effects Stack",
                            tint = if (targetLayer.effects.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(
                                "Copy Effects Stack",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (targetLayer.effects.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                            Text(
                                if (targetLayer.effects.isNotEmpty()) "${targetLayer.effects.size} active effect${if (targetLayer.effects.size > 1) "s" else ""}" else "No effects to copy",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                // Paste Effects Stack Option
                val hasClipboardEffects = EffectsClipboard.hasEffects()
                Surface(
                    onClick = {
                        if (hasClipboardEffects) {
                            val target = targetLayer
                            layerForActionSheet = null
                            val pasted = EffectsClipboard.paste()
                            if (pasted.isNotEmpty()) {
                                onLayerUpdated(cloneLayerWithEffects(target, target.effects + pasted))
                                Toast.makeText(context, "Pasted ${pasted.size} effect${if (pasted.size > 1) "s" else ""}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = if (hasClipboardEffects) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("action_paste_effects_${targetLayer.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.ContentPaste,
                            contentDescription = "Paste Effects Stack",
                            tint = if (hasClipboardEffects) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(
                                "Paste Effects Stack",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (hasClipboardEffects) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                            Text(
                                if (hasClipboardEffects) "${EffectsClipboard.copiedEffects?.size ?: 0} effect(s) in clipboard" else "Clipboard empty",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))



                if (onSplitLayer != null) {
                    val minSplitLen = kotlin.math.max(50L, 1000L / projectFps.coerceAtLeast(1))
                    val canSplit = currentTimeMs >= targetLayer.startTimeMs + minSplitLen &&
                        currentTimeMs <= (targetLayer.startTimeMs + targetLayer.durationMs - minSplitLen)
                    Surface(
                        onClick = {
                            if (canSplit) {
                                val target = targetLayer
                                layerForActionSheet = null
                                onSplitLayer(target)
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (canSplit) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_split_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.ContentCut,
                                contentDescription = "Split Layer",
                                tint = if (canSplit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text(
                                    "Split Layer at Playhead",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (canSplit) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                )
                                if (!canSplit) {
                                    Text(
                                        "Move playhead inside layer timing to split",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (onExtractAudio != null && targetLayer is MediaLayer) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            onExtractAudio(target)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_extract_audio_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.AudioFile,
                                contentDescription = "Extract Audio",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Extract Audio",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (onUngroupLayer != null && targetLayer is GroupLayer) {
                    Surface(
                        onClick = {
                            val targetId = targetLayer.id
                            layerForActionSheet = null
                            onUngroupLayer(targetId)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_ungroup_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Layers,
                                contentDescription = "Ungroup Layers",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Ungroup Layers (${targetLayer.children.size})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (onDeleteLayer != null) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            layerToDelete = target
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_delete_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Delete Layer",
                                tint = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Delete Layer",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    // Delete Confirmation Dialog
    if (layerToDelete != null && onDeleteLayer != null) {
        val target = layerToDelete!!
        AlertDialog(
            onDismissRequest = { layerToDelete = null },
            title = { Text("Delete Layer") },
            text = { Text("Are you sure you want to delete \"${target.name}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        val id = target.id
                        layerToDelete = null
                        onDeleteLayer(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_layer_button")
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.onError)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { layerToDelete = null },
                    modifier = Modifier.testTag("cancel_delete_layer_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    // Rename Layer Dialog
    if (isRenaming && layerToRename != null) {
        val target = layerToRename!!
        RenameLayerDialog(
            layer = target,
            onDismiss = {
                isRenaming = false
                layerToRename = null
            },
            onConfirm = { newName ->
                onLayerUpdated(target.renameLayer(newName))
                isRenaming = false
                layerToRename = null
            }
        )
    }

    // Single Marker Edit / Rename / Delete Dialog
    activeMarkerDialogTarget?.let { marker ->
        var labelText by remember(marker.id) { mutableStateOf(marker.label) }
        AlertDialog(
            onDismissRequest = { activeMarkerDialogTarget = null },
            title = { Text("Beat Marker (${formatTime(marker.timeMs)})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (marker.durationMs > 0L) {
                        Text(
                            text = "Duration span: ${formatTime(marker.durationMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = labelText,
                        onValueChange = { labelText = it },
                        label = { Text("Marker Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("marker_label_input")
                    )
                    if (markers.size > 1 && onClearAllMarkers != null) {
                        TextButton(
                            onClick = {
                                onClearAllMarkers()
                                activeMarkerDialogTarget = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.testTag("clear_all_markers_button")
                        ) {
                            Text("Clear All Markers (${markers.size})")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateMarker?.invoke(marker.id, null, null, labelText)
                        activeMarkerDialogTarget = null
                    },
                    modifier = Modifier.testTag("marker_save_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (onDeleteMarker != null) {
                        TextButton(
                            onClick = {
                                onDeleteMarker(marker.id)
                                activeMarkerDialogTarget = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.testTag("marker_delete_button")
                        ) {
                            Text("Delete")
                        }
                    }
                    TextButton(onClick = { activeMarkerDialogTarget = null }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    // Markers Manager Dialog (when long-pressing ruler away from a single pin)
    if (showMarkersManagerDialog && markers.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showMarkersManagerDialog = false },
            title = { Text("Timeline Markers (${markers.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    markers.take(6).forEach { m ->
                        Surface(
                            onClick = {
                                showMarkersManagerDialog = false
                                activeMarkerDialogTarget = m
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = m.label.ifBlank { "Marker @ ${formatTime(m.timeMs)}" },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (m.durationMs > 0L) "+${m.durationMs}ms" else formatTime(m.timeMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (onClearAllMarkers != null) {
                    TextButton(
                        onClick = {
                            onClearAllMarkers()
                            showMarkersManagerDialog = false
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Clear All")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showMarkersManagerDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}
