package com.dylnezx.matcha.animator.ui.editor.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*
import kotlin.math.roundToLong

@Composable
fun CompactSelectedLayerStrip(
    layer: Layer,
    currentTimeMs: Long = 0L,
    currentTimeProvider: () -> Long = { currentTimeMs },
    isPlaying: Boolean = false,
    durationMs: Long,
    pxPerMs: Float,
    bpm: Float,
    beatsEnabled: Boolean,
    fps: Int = 30,
    markers: List<TimelineMarker> = emptyList(),
    onSeek: (Long) -> Unit,
    onToggleVisibility: () -> Unit,
    onBackClick: () -> Unit,
    onAddClick: () -> Unit,
    onUnselect: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val totalDuration = durationMs.coerceAtLeast(500L)
    var stripWidthPx by remember { mutableIntStateOf(1) }

    val effectivePxPerMs = remember(pxPerMs, stripWidthPx, totalDuration) {
        if (pxPerMs < 0f) {
            computeFitPxPerMs(stripWidthPx.toFloat(), totalDuration)
        } else {
            pxPerMs.coerceIn(MIN_PX_PER_MS, MAX_PX_PER_MS)
        }
    }
    val scale = TimelineScale(effectivePxPerMs)

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
    val textMeasurer = rememberTextMeasurer()
    val rulerMajorTextStyle = remember(primaryColor) {
        TextStyle(color = primaryColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
    val rulerMinorTextStyle = remember(onSurfaceVariantColor) {
        TextStyle(color = onSurfaceVariantColor.copy(alpha = 0.78f), fontSize = 8.sp, fontWeight = FontWeight.Medium)
    }

    val trackColor = when (layer) {
        is MediaLayer -> MaterialTheme.colorScheme.primary
        is ShapeLayer -> Color(0xFFFF9800)
        is TextLayer -> Color(0xFFE91E63)
        is AudioLayer -> Color(0xFF88A96E)
        is MidiNoteLayer -> Color(0xFF7E57C2)
        is Model3DLayer -> Color(0xFF00ACC1)
        is GroupLayer -> Color(0xFF5C6BC0)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        // Centered Playhead Time Bubble + Full-width Ruler
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { stripWidthPx = it.width.coerceAtLeast(1) }
                    .pointerInput(totalDuration, effectivePxPerMs, beatsEnabled, bpm, markers) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var dragged = false
                            val dragStart = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                                dragged = true
                            }
                            if (!dragged || dragStart == null) {
                                val leftEdgeMs = computeLeftEdgeMsDouble(currentTimeProvider(), stripWidthPx, effectivePxPerMs)
                                val rawMs = (leftEdgeMs + (down.position.x / effectivePxPerMs)).roundToLong()
                                val (snapped, _) = snapTimelineScrubTime(
                                    rawMs = rawMs,
                                    totalDurationMs = totalDuration,
                                    beatsAndMeasuresEnabled = beatsEnabled,
                                    bpm = bpm,
                                    pxPerMs = effectivePxPerMs,
                                    snapEnabled = true,
                                    markers = markers
                                )
                                onSeek(snapped)
                            } else {
                                horizontalDrag(dragStart.id) { change ->
                                    val dx = change.positionChange().x
                                    change.consume()
                                    val pxScale = effectivePxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                                    val currentT = currentTimeProvider().toDouble()
                                    val nextT = (currentT - (dx / pxScale)).coerceIn(0.0, totalDuration.toDouble())
                                    onSeek(nextT.roundToLong())
                                }
                            }
                        }
                    }
            ) {
                TimelineRulerCanvas(
                    totalDurationMs = totalDuration,
                    pxPerMs = effectivePxPerMs,
                    currentTimeProvider = currentTimeProvider,
                    beatsAndMeasuresEnabled = beatsEnabled,
                    bpm = bpm,
                    markers = markers,
                    textMeasurer = textMeasurer,
                    rulerMajorTextStyle = rulerMajorTextStyle,
                    rulerMinorTextStyle = rulerMinorTextStyle,
                    primaryColor = primaryColor,
                    onSurfaceColor = onSurfaceColor,
                    tertiaryColor = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("timeline_ruler_canvas")
                )
            }

            // Centered Timecode Bubble
            TimelineTimeBubble(
                currentTimeProvider = currentTimeProvider,
                fps = fps,
                modifier = Modifier.align(Alignment.TopCenter)
            )

            // Playhead line in ruler
            Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                val cx = size.width * 0.5f
                drawLine(
                    color = primaryColor,
                    start = Offset(cx, 0f),
                    end = Offset(cx, size.height),
                    strokeWidth = 1.5.dp.toPx()
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // Strip Row: [Header Pill], < back chevron, selected clip bar, unselect button, + add button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Left Header Pill
            LayerHeaderPill(
                layer = layer,
                depth = 0,
                rowHeightDp = 24f,
                onToggleVisibility = onToggleVisibility,
                onSelect = {},
                eyeTestTag = "compact_strip_visibility_toggle"
            )

            // Back chevron button
            Surface(
                onClick = onBackClick,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .size(34.dp)
                    .testTag("drawer_back_chevron")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Selected layer clip bar viewport (full width, fixed 50% playhead)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                    .pointerInput(layer.id, effectivePxPerMs) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            val pxScale = effectivePxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                            val currentT = currentTimeProvider().toDouble()
                            val nextT = (currentT - (dragAmount / pxScale)).coerceIn(0.0, totalDuration.toDouble())
                            onSeek(nextT.roundToLong())
                        }
                    }
                    .testTag("compact_strip_layer_bar")
            ) {
                TimelineClipVisualCanvas(
                    layer = layer,
                    context = context,
                    viewportWidthPx = stripWidthPx,
                    pxPerMs = effectivePxPerMs,
                    displayStartMs = layer.startTimeMs,
                    displayDurationMs = layer.durationMs,
                    mainHeightPx = with(density) { 24.dp.toPx() },
                    currentTimeProvider = currentTimeProvider,
                    isPlaying = isPlaying,
                    bpm = bpm,
                    beatsAndMeasuresEnabled = beatsEnabled,
                    trackColor = trackColor,
                    isSelected = true,
                    showKeyframeDiamonds = false
                )

                // Vertical playhead line at 50%
                Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    val cx = size.width * 0.5f
                    drawLine(
                        color = Color.White,
                        start = Offset(cx, 0f),
                        end = Offset(cx, size.height),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }

            // '+' Button to jump to Add Drawer without deselecting layer
            FilledTonalIconButton(
                onClick = onAddClick,
                modifier = Modifier
                    .size(34.dp)
                    .testTag("drawer_switch_to_add_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Add Layer",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
