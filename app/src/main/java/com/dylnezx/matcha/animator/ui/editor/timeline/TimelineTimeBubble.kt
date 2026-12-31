package com.dylnezx.matcha.animator.ui.editor.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.TimelineMarker
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

fun formatTimecodeFrames(ms: Long, fps: Int): String {
    val clamped = ms.coerceAtLeast(0L)
    val safeFps = fps.coerceAtLeast(1)
    val totalSeconds = clamped / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val remMs = clamped % 1000L
    val frame = ((remMs * safeFps) / 1000L).coerceIn(0L, (safeFps - 1).toLong())
    return String.format("%02d:%02d:%02d", minutes, seconds, frame)
}

class TopLeftChamferShape(
    private val chamferDp: Dp = 4.dp,
    private val cornerRadiusDp: Dp = 3.dp
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val c = with(density) { chamferDp.toPx() }.coerceIn(0f, minOf(size.width, size.height) * 0.45f)
        val r = with(density) { cornerRadiusDp.toPx() }.coerceIn(0f, minOf(size.width, size.height) * 0.45f)
        val path = Path().apply {
            moveTo(c, 0f)
            lineTo(size.width - r, 0f)
            quadraticTo(size.width, 0f, size.width, r)
            lineTo(size.width, size.height - r)
            quadraticTo(size.width, size.height, size.width - r, size.height)
            lineTo(r, size.height)
            quadraticTo(0f, size.height, 0f, size.height - r)
            lineTo(0f, c)
            close()
        }
        return Outline.Generic(path)
    }
}

@Composable
fun TimelineTimeBubble(
    currentTimeProvider: () -> Long,
    fps: Int,
    modifier: Modifier = Modifier
) {
    val formattedTime by remember(fps) {
        derivedStateOf {
            formatTimecodeFrames(currentTimeProvider(), fps)
        }
    }
    val bubbleShape = remember { TopLeftChamferShape(chamferDp = 4.dp, cornerRadiusDp = 3.dp) }

    Surface(
        shape = bubbleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .defaultMinSize(minWidth = 69.dp)
            .height(17.dp)
            .testTag("timeline_time_bubble")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                text = formattedTime,
                fontSize = 12.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 1
            )
        }
    }
}

@Composable
fun TimelineRulerCanvas(
    totalDurationMs: Long,
    pxPerMs: Float,
    currentTimeProvider: () -> Long,
    beatsAndMeasuresEnabled: Boolean,
    bpm: Float,
    markers: List<TimelineMarker>,
    textMeasurer: TextMeasurer,
    rulerMajorTextStyle: TextStyle,
    rulerMinorTextStyle: TextStyle,
    primaryColor: Color,
    onSurfaceColor: Color,
    tertiaryColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        val viewportPx = size.width.toInt().coerceAtLeast(1)
        val leftEdgeMs = computeLeftEdgeMsDouble(currentTimeProvider(), viewportPx, pxPerMs)
        val visibleEndMs = leftEdgeMs + (size.width / pxPerMs.coerceAtLeast(MIN_PX_PER_MS)) + 2.0
        val maxDurDouble = totalDurationMs.toDouble()

        if (beatsAndMeasuresEnabled && bpm > 0f) {
            val levels = activeLevels(bpm, pxPerMs)
            val finestIsMs = levels.lastOrNull()?.level?.isMusical == false
            var lastLabelRightPx = Float.NEGATIVE_INFINITY

            for (levelIdx in levels.indices.reversed()) {
                val active = levels[levelIdx]
                val stepMs = active.stepMs
                val startIdx = floor(leftEdgeMs / stepMs).toLong().coerceAtLeast(0L)
                val endIdx = ceil(minOf(visibleEndMs, maxDurDouble) / stepMs).toLong().coerceAtLeast(startIdx)

                val (tickFrac, tickColor, tickStroke) = when (active.level) {
                    GridLevel.BAR -> Triple(0.94f, primaryColor.copy(alpha = 0.9f), 1.6.dp.toPx())
                    GridLevel.BEAT -> Triple(0.65f, onSurfaceColor.copy(alpha = 0.55f), 1.1.dp.toPx())
                    GridLevel.EIGHTH -> Triple(0.42f, onSurfaceColor.copy(alpha = 0.35f), 0.9.dp.toPx())
                    GridLevel.SIXTEENTH -> Triple(0.28f, onSurfaceColor.copy(alpha = 0.25f), 0.8.dp.toPx())
                    GridLevel.THIRTY_SECOND -> Triple(0.20f, onSurfaceColor.copy(alpha = 0.18f), 0.7.dp.toPx())
                    GridLevel.MS_100, GridLevel.MS_10, GridLevel.MS_1 ->
                        Triple(0.36f, tertiaryColor.copy(alpha = 0.55f), 0.9.dp.toPx())
                }

                for (idx in startIdx..endIdx) {
                    val tMs = idx * stepMs
                    if (tMs < 0.0 || tMs > maxDurDouble) continue
                    val x = ((tMs - leftEdgeMs) * pxPerMs).toFloat()
                    if (x < -2f || x > size.width + 2f) continue
                    drawLine(
                        color = tickColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height * tickFrac),
                        strokeWidth = tickStroke
                    )
                }
            }

            val barStep = beatMs(bpm) * BEATS_PER_BAR
            val beatStep = beatMs(bpm)
            val showBeatsLabels = levels.any { it.level == GridLevel.BEAT } && (beatStep * pxPerMs >= 36f)
            val msLevel = if (finestIsMs) levels.last() else null

            if (msLevel != null && msLevel.stepMs * pxPerMs >= 46f) {
                val stepMs = msLevel.stepMs
                val startIdx = floor(leftEdgeMs / stepMs).toLong().coerceAtLeast(0L)
                val endIdx = ceil(minOf(visibleEndMs, maxDurDouble) / stepMs).toLong().coerceAtLeast(startIdx)
                for (idx in startIdx..endIdx) {
                    val tMs = idx * stepMs
                    if (tMs < 0.0 || tMs > maxDurDouble) continue
                    val x = ((tMs - leftEdgeMs) * pxPerMs).toFloat()
                    if (x < 0f || x > size.width - 20f || x < lastLabelRightPx + 6f) continue
                    val label = formatGridTimeLabel(tMs.roundToLong())
                    val measured = textMeasurer.measure(label, rulerMinorTextStyle)
                    drawText(measured, topLeft = Offset(x + 3.dp.toPx(), 1.dp.toPx()))
                    lastLabelRightPx = x + 3.dp.toPx() + measured.size.width
                }
            } else {
                val labelStep = if (showBeatsLabels) beatStep else barStep
                val startIdx = floor(leftEdgeMs / labelStep).toLong().coerceAtLeast(0L)
                val endIdx = ceil(minOf(visibleEndMs, maxDurDouble) / labelStep).toLong().coerceAtLeast(startIdx)
                for (idx in startIdx..endIdx) {
                    val tMs = idx * labelStep
                    if (tMs < 0.0 || tMs > maxDurDouble) continue
                    val x = ((tMs - leftEdgeMs) * pxPerMs).toFloat()
                    if (x < -10f || x > size.width - 8f || x < lastLabelRightPx + 6f) continue
                    val isBar = !showBeatsLabels || (idx % BEATS_PER_BAR == 0L)
                    val label = if (isBar) {
                        val barNum = if (showBeatsLabels) (idx / BEATS_PER_BAR) + 1 else idx + 1
                        "M$barNum"
                    } else {
                        val barNum = (idx / BEATS_PER_BAR) + 1
                        val beatInBar = (idx % BEATS_PER_BAR) + 1
                        "$barNum.$beatInBar"
                    }
                    val style = if (isBar) rulerMajorTextStyle else rulerMinorTextStyle
                    val measured = textMeasurer.measure(label, style)
                    val drawX = (x + 3.dp.toPx()).coerceAtLeast(0f)
                    drawText(measured, topLeft = Offset(drawX, 1.dp.toPx()))
                    lastLabelRightPx = drawX + measured.size.width
                }
            }
        } else {
            // Ticks only (no numeric labels; bubble carries the time), ~10 minor ticks per major with mid halfway
            val candidateSteps = listOf(10_000L, 5_000L, 2_000L, 1_000L, 500L, 200L, 100L, 50L, 10L)
            val majorStep = candidateSteps.lastOrNull { it * pxPerMs >= 56f } ?: 10_000L
            val minorStep = (majorStep / 10L).coerceAtLeast(1L)
            val tickStroke = 1.dp.toPx()

            val drawMinors = minorStep * pxPerMs >= 4f
            val drawMids = (majorStep / 2L) * pxPerMs >= 6f

            if (drawMinors || drawMids) {
                val step = if (drawMinors) minorStep else (majorStep / 2L).coerceAtLeast(1L)
                val mStart = floor(leftEdgeMs / step).toLong().coerceAtLeast(0L)
                val mEnd = ceil(minOf(visibleEndMs, maxDurDouble) / step).toLong().coerceAtLeast(mStart)
                for (i in mStart..mEnd) {
                    val tMs = i * step
                    if (tMs < 0L || tMs > totalDurationMs) continue
                    val isMajor = tMs % majorStep == 0L
                    if (isMajor) continue
                    val isMid = (majorStep % 2L == 0L) && (tMs % majorStep == majorStep / 2L)
                    val x = ((tMs - leftEdgeMs) * pxPerMs).toFloat()
                    if (x < -2f || x > size.width + 2f) continue
                    val tickFrac = if (isMid) 0.62f else 0.24f
                    val color = if (isMid) onSurfaceColor.copy(alpha = 0.45f) else onSurfaceColor.copy(alpha = 0.26f)
                    drawLine(
                        color = color,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height * tickFrac),
                        strokeWidth = tickStroke
                    )
                }
            }

            val startIdx = floor(leftEdgeMs / majorStep).toLong().coerceAtLeast(0L)
            val endIdx = ceil(minOf(visibleEndMs, maxDurDouble) / majorStep).toLong().coerceAtLeast(startIdx)
            for (i in startIdx..endIdx) {
                val tMs = i * majorStep
                if (tMs < 0L || tMs > totalDurationMs) continue
                val x = ((tMs - leftEdgeMs) * pxPerMs).toFloat()
                if (x < -4f || x > size.width + 4f) continue
                drawLine(
                    color = onSurfaceColor.copy(alpha = 0.72f),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height * 0.94f),
                    strokeWidth = tickStroke
                )
            }
        }

        // Beat / Timeline Markers on Ruler
        val markerColor = Color(0xFFFFB300)
        markers.forEach { marker ->
            val mx = ((marker.timeMs - leftEdgeMs) * pxPerMs).toFloat()
            if (marker.durationMs > 0L) {
                val endX = ((marker.timeMs + marker.durationMs - leftEdgeMs) * pxPerMs).toFloat()
                if (endX >= -4f && mx <= size.width + 4f) {
                    val left = mx.coerceIn(0f, size.width)
                    val right = endX.coerceIn(left, size.width)
                    drawRect(
                        color = markerColor.copy(alpha = 0.34f),
                        topLeft = Offset(left, size.height * 0.68f),
                        size = Size((right - left).coerceAtLeast(2f), size.height * 0.32f)
                    )
                    if (endX in 0f..size.width) {
                        drawLine(
                            color = markerColor.copy(alpha = 0.85f),
                            start = Offset(endX, size.height * 0.45f),
                            end = Offset(endX, size.height),
                            strokeWidth = 1.5.dp.toPx()
                        )
                    }
                }
            }
            if (mx in -8f..(size.width + 8f)) {
                drawLine(
                    color = markerColor.copy(alpha = 0.9f),
                    start = Offset(mx, 0f),
                    end = Offset(mx, size.height),
                    strokeWidth = 1.4.dp.toPx()
                )
                val pin = 4.5.dp.toPx()
                val pinPath = Path().apply {
                    moveTo(mx, 0f)
                    lineTo(mx + pin, pin)
                    lineTo(mx, pin * 2f)
                    lineTo(mx - pin, pin)
                    close()
                }
                drawPath(pinPath, color = markerColor)
                if (marker.label.isNotBlank() && mx in 0f..(size.width - 28f)) {
                    val measured = textMeasurer.measure(marker.label, rulerMinorTextStyle)
                    drawText(measured, topLeft = Offset(mx + pin + 2.dp.toPx(), size.height * 0.42f))
                }
            }
        }
    }
}
