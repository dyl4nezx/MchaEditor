package com.dylnezx.matcha.animator.ui.editor.timeline

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordPhase
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordUiState
import kotlin.math.roundToInt

/**
 * Pure helper computing the visible timeline end timestamp for a live or review voice recording clip.
 */
fun computeLiveVoiceClipEndMs(
    state: TimelineVoiceRecordUiState,
    currentPlayheadMs: Long
): Long {
    val startMs = state.startTimeMs.coerceAtLeast(0L)
    return if (state.isCapturingOrArming) {
        maxOf(startMs + 60L, currentPlayheadMs, startMs + state.elapsedMs)
    } else {
        startMs + state.elapsedMs.coerceAtLeast(100L)
    }
}

@Composable
fun TimelineLiveVoiceTrackBar(
    state: TimelineVoiceRecordUiState,
    viewportWidthPx: Int,
    pxPerMs: Float,
    currentTimeProvider: () -> Long,
    trackHeightDp: Float = 24f,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val safeViewportPx = viewportWidthPx.coerceAtLeast(1).toFloat()
    val safePxPerMs = pxPerMs.coerceAtLeast(MIN_PX_PER_MS)
    val mainHeightDp = trackHeightDp.coerceIn(20f, 140f)
    val mainHeightPx = with(density) { mainHeightDp.dp.toPx() }
    val pillSlotHeightDp = mainHeightDp * 1.13f
    val pillHeightDp = pillSlotHeightDp.dp
    val pillWidthDp = computeHeaderPillWidthDp(mainHeightDp).dp
    val pillRightEdgePx = with(density) { computeHeaderPillWidthDp(mainHeightDp).dp.toPx() }
    val labelInsetPx = with(density) { (mainHeightDp * 0.61f).coerceIn(10f, 18f).dp.toPx() }
    val minBarPx = with(density) { 18.dp.toPx() }
    val clipCornerDp = (mainHeightDp * 0.10f).coerceIn(2f, 6f).dp
    val clipShape = RoundedCornerShape(clipCornerDp)

    val isRecording = state.phase == TimelineVoiceRecordPhase.RECORDING
    val isSyncing = state.phase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK

    val clipContainerColor = if (state.isCapturingOrArming) {
        MaterialTheme.colorScheme.error.copy(alpha = if (isSyncing) 0.55f else 0.88f)
    } else {
        MaterialTheme.colorScheme.tertiary
    }
    val clipContentColor = if (state.isCapturingOrArming) {
        MaterialTheme.colorScheme.onError
    } else {
        MaterialTheme.colorScheme.onTertiary
    }
    val pillContainerColor = if (state.isCapturingOrArming) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.tertiaryContainer
    }
    val pillContentColor = if (state.isCapturingOrArming) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }

    val pulseTransition = rememberInfiniteTransition(label = "live_track_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 550),
            repeatMode = RepeatMode.Reverse
        ),
        label = "live_track_pulse_alpha"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(pillSlotHeightDp.dp)
            .testTag("timeline_live_voice_track_row")
    ) {
        // Clip lane matching InteractiveLayerTrackBar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(mainHeightDp.dp)
                .align(Alignment.CenterStart)
                .clipToBounds()
        ) {
            Box(
                modifier = Modifier
                    .height(mainHeightDp.dp)
                    .layout { measurable, _ ->
                        val nowMs = currentTimeProvider()
                        val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                        val startMs = state.startTimeMs.coerceAtLeast(0L)
                        val endMs = computeLiveVoiceClipEndMs(state, nowMs)
                        val durationMs = (endMs - startMs).coerceAtLeast(1L)
                        val barStartPx = ((startMs - leftEdgeMs) * safePxPerMs).toFloat()
                        val fullBarWidthPx = (durationMs * safePxPerMs).coerceAtLeast(minBarPx)
                        val barEndPx = barStartPx + fullBarWidthPx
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
                    .background(clipContainerColor)
                    .border(
                        width = 1.5.dp,
                        color = clipContentColor.copy(alpha = 0.85f),
                        shape = clipShape
                    )
                    .testTag("timeline_live_voice_clip")
            ) {
                // Real waveform drawn across the true full span of the growing clip
                val bars = state.waveformBars
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val nowMs = currentTimeProvider()
                    val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                    val startMs = state.startTimeMs.coerceAtLeast(0L)
                    val endMs = computeLiveVoiceClipEndMs(state, nowMs)
                    val barStartPx = ((startMs - leftEdgeMs) * safePxPerMs).toFloat()
                    val fullBarWidthPx = ((endMs - startMs).coerceAtLeast(1L) * safePxPerMs).coerceAtLeast(minBarPx)
                    val clippedLeftPx = barStartPx.coerceIn(-40f, safeViewportPx)
                    val localOffsetX = barStartPx - clippedLeftPx
                    val cy = size.height / 2f

                    if (bars.isEmpty()) {
                        drawLine(
                            color = clipContentColor.copy(alpha = 0.35f),
                            start = Offset(0f, cy),
                            end = Offset(size.width, cy),
                            strokeWidth = 2f
                        )
                    } else {
                        val step = fullBarWidthPx / bars.size.toFloat()
                        val strokeW = (step * 0.6f).coerceIn(1.5f, 5f)
                        bars.forEachIndexed { idx, amp ->
                            val x = localOffsetX + (idx + 0.5f) * step
                            if (x < -strokeW || x > size.width + strokeW) return@forEachIndexed
                            val bh = (amp * size.height * 0.82f).coerceIn(3f, size.height * 0.9f)
                            drawLine(
                                color = clipContentColor.copy(alpha = 0.55f),
                                start = Offset(x, cy - bh / 2f),
                                end = Offset(x, cy + bh / 2f),
                                strokeWidth = strokeW,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }

                // Sticky label pinned inside clip and right of header pill
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset {
                            val nowMs = currentTimeProvider()
                            val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                            val barStartPx = ((state.startTimeMs.coerceAtLeast(0L) - leftEdgeMs) * safePxPerMs).toFloat()
                            val clippedLeftPx = barStartPx.coerceIn(-40f, safeViewportPx)
                            val targetScreenX = maxOf(
                                barStartPx + labelInsetPx,
                                pillRightEdgePx + labelInsetPx
                            )
                            val localX = (targetScreenX - clippedLeftPx).roundToInt().coerceAtLeast(0)
                            IntOffset(localX, 0)
                        }
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isRecording) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(clipContentColor.copy(alpha = pulseAlpha))
                        )
                    }
                    Text(
                        text = when {
                            isSyncing -> "Syncing..."
                            isRecording -> "REC ${state.layerName}"
                            else -> "${state.layerName} (Preview)"
                        },
                        fontSize = if (mainHeightDp < 28f) 10.sp else 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = clipContentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Left Header Pill matching LayerHeaderPill
        val pillShape = RoundedCornerShape(
            topStart = 0.dp,
            bottomStart = 0.dp,
            topEnd = pillHeightDp / 2f,
            bottomEnd = pillHeightDp / 2f
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(pillWidthDp)
                .height(pillHeightDp)
                .clip(pillShape)
                .background(pillContainerColor)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (state.isCapturingOrArming) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                MaterialTheme.colorScheme.error.copy(
                                    alpha = if (isSyncing) 0.5f else pulseAlpha
                                )
                            )
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = if (state.isCapturingOrArming) "Recording voice" else "Recorded voice preview",
                    tint = pillContentColor,
                    modifier = Modifier.size((mainHeightDp * 0.65f).coerceIn(14f, 22f).dp)
                )
            }
        }
    }
}
