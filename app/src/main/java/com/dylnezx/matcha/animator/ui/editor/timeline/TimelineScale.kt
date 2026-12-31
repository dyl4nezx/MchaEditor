package com.dylnezx.matcha.animator.ui.editor.timeline

const val MIN_PX_PER_MS = 0.01f // ~10 px per second, whole long project visible
const val MAX_PX_PER_MS = 40f   // ~25 us per px, enough for 1 ms ticks

class TimelineScale(var pxPerMs: Float) {
    fun msToPx(ms: Long): Float = ms * pxPerMs
    fun msToPx(ms: Double): Float = (ms * pxPerMs).toFloat()
    fun pxToMs(px: Float): Long = if (pxPerMs > 0f) (px / pxPerMs).toLong() else 0L
}

fun computeFitPxPerMs(viewportPx: Float, durationMs: Long): Float {
    val safeDuration = durationMs.coerceAtLeast(1L)
    if (viewportPx <= 0f) return MIN_PX_PER_MS
    return (viewportPx / safeDuration.toFloat()).coerceIn(MIN_PX_PER_MS, MAX_PX_PER_MS)
}

fun computeLeftEdgeMsDouble(
    centerTimeMs: Long,
    viewportWidthPx: Int,
    pxPerMs: Float
): Double {
    val safePxPerMs = pxPerMs.coerceAtLeast(MIN_PX_PER_MS).toDouble()
    val halfWidthPx = viewportWidthPx.coerceAtLeast(1) * 0.5
    return centerTimeMs.toDouble() - (halfWidthPx / safePxPerMs)
}
