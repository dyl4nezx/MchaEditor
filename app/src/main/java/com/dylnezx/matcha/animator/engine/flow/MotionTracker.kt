package com.dylnezx.matcha.animator.engine.flow

import org.opencv.core.Mat
import org.opencv.core.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Translation-only bounding box tracker backed by FlowKit's dense DIS optical flow.
 * Intended for stickers, captions, and blur masks.
 */
class MotionTracker(
    private val flowEngine: FlowEngine = FlowEngine(preset = FlowEngine.Preset.FAST)
) {

    /**
     * Tracks [box] from [prevRgb] into [nextRgb] by taking the robust median of dense
     * optical flow vectors inside [box] and clamping the shifted rectangle to frame bounds.
     */
    fun trackBox(prevRgb: Mat, nextRgb: Mat, box: Rect): Rect {
        val w = prevRgb.cols()
        val h = prevRgb.rows()
        val clamped = clampRect(box, w, h)
        if (clamped.width <= 0 || clamped.height <= 0) return clamped

        val flow = flowEngine.computeFlow(prevRgb, nextRgb)
        try {
            val step = max(1, min(clamped.width, clamped.height) / 16)
            val dxs = ArrayList<Float>()
            val dys = ArrayList<Float>()
            val buf = FloatArray(2)
            var y = clamped.y
            while (y < clamped.y + clamped.height) {
                var x = clamped.x
                while (x < clamped.x + clamped.width) {
                    flow.get(y, x, buf)
                    if (buf[0].isFinite() && buf[1].isFinite()) {
                        dxs.add(buf[0])
                        dys.add(buf[1])
                    }
                    x += step
                }
                y += step
            }
            if (dxs.isEmpty()) return clamped
            dxs.sort()
            dys.sort()
            val shiftX = dxs[dxs.size / 2].roundToInt()
            val shiftY = dys[dys.size / 2].roundToInt()
            return clampRect(
                Rect(clamped.x + shiftX, clamped.y + shiftY, clamped.width, clamped.height),
                w,
                h
            )
        } finally {
            flow.release()
        }
    }

    /** Tracks a pure-Kotlin [RectBox] using a precomputed [FlowEngine.DenseFlowField]. */
    data class RectBox(val x: Float, val y: Float, val width: Float, val height: Float)

    fun trackBoxFallback(flow: FlowEngine.DenseFlowField, box: RectBox): RectBox {
        val x0 = box.x.roundToInt().coerceIn(0, (flow.width - 1).coerceAtLeast(0))
        val y0 = box.y.roundToInt().coerceIn(0, (flow.height - 1).coerceAtLeast(0))
        val x1 = (box.x + box.width).roundToInt().coerceIn(x0 + 1, flow.width)
        val y1 = (box.y + box.height).roundToInt().coerceIn(y0 + 1, flow.height)
        val dxs = ArrayList<Float>()
        val dys = ArrayList<Float>()
        for (y in y0 until y1) {
            val rowOff = y * flow.width
            for (x in x0 until x1) {
                dxs.add(flow.dx[rowOff + x])
                dys.add(flow.dy[rowOff + x])
            }
        }
        if (dxs.isEmpty()) return box
        dxs.sort()
        dys.sort()
        val nx = (box.x + dxs[dxs.size / 2]).coerceIn(0f, (flow.width - box.width).coerceAtLeast(0f))
        val ny = (box.y + dys[dys.size / 2]).coerceIn(0f, (flow.height - box.height).coerceAtLeast(0f))
        return box.copy(x = nx, y = ny)
    }

    private fun clampRect(rect: Rect, frameW: Int, frameH: Int): Rect {
        val w = rect.width.coerceIn(0, frameW)
        val h = rect.height.coerceIn(0, frameH)
        val x = rect.x.coerceIn(0, (frameW - w).coerceAtLeast(0))
        val y = rect.y.coerceIn(0, (frameH - h).coerceAtLeast(0))
        return Rect(x, y, w, h)
    }
}
