package com.dylnezx.matcha.animator.engine.flow

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Dense-optical-flow video stabilizer matching FlowKit's API.
 * Estimates global inter-frame translation from DIS optical flow, smooths the cumulative
 * camera trajectory with a moving average window, and applies affine compensation with
 * border-safe auto-zoom.
 */
class Stabilizer(
    private val flowEngine: FlowEngine = FlowEngine(preset = FlowEngine.Preset.FAST),
    private val smoothingRadius: Int = 15,
    private val cropZoomRatio: Double = 1.06
) {
    data class FrameTransform(val dx: Double, val dy: Double)

    /**
     * Estimates the dominant global translation (dx, dy) between [prevRgb] and [nextRgb]
     * using trimmed median sampling of dense DIS optical flow vectors.
     */
    fun estimateTranslation(prevRgb: Mat, nextRgb: Mat): FrameTransform {
        val flow = flowEngine.computeFlow(prevRgb, nextRgb)
        try {
            return extractMedianTranslation(flow)
        } finally {
            flow.release()
        }
    }

    /**
     * Computes stabilizing compensation transforms `(dx, dy)` for a sequence of consecutive
     * inter-frame motions using a centered moving average over the cumulative trajectory.
     */
    fun computeSmoothCorrections(deltas: List<FrameTransform>): List<FrameTransform> {
        if (deltas.isEmpty()) return emptyList()
        val n = deltas.size + 1
        val cumX = DoubleArray(n)
        val cumY = DoubleArray(n)
        for (i in deltas.indices) {
            cumX[i + 1] = cumX[i] + deltas[i].dx
            cumY[i + 1] = cumY[i] + deltas[i].dy
        }

        val radius = smoothingRadius.coerceAtLeast(1)
        val corrections = ArrayList<FrameTransform>(n)
        for (i in 0 until n) {
            val lo = max(0, i - radius)
            val hi = min(n - 1, i + radius)
            var sumX = 0.0
            var sumY = 0.0
            var count = 0
            for (j in lo..hi) {
                sumX += cumX[j]
                sumY += cumY[j]
                count++
            }
            val avgX = sumX / count
            val avgY = sumY / count
            corrections.add(FrameTransform(dx = avgX - cumX[i], dy = avgY - cumY[i]))
        }
        return corrections
    }

    /** Applies a translation + slight border-safe crop zoom transform to an RGB [Mat]. */
    fun applyTransform(srcRgb: Mat, transform: FrameTransform, maxShiftFraction: Double = 0.08): Mat {
        val w = srcRgb.cols()
        val h = srcRgb.rows()
        val maxShiftX = w * maxShiftFraction
        val maxShiftY = h * maxShiftFraction
        val clampedDx = transform.dx.coerceIn(-maxShiftX, maxShiftX)
        val clampedDy = transform.dy.coerceIn(-maxShiftY, maxShiftY)

        val affine = Imgproc.getRotationMatrix2D(Point(w * 0.5, h * 0.5), 0.0, cropZoomRatio)
        val dst = Mat()
        try {
            affine.put(0, 2, affine.get(0, 2)[0] + clampedDx)
            affine.put(1, 2, affine.get(1, 2)[0] + clampedDy)
            Imgproc.warpAffine(
                srcRgb,
                dst,
                affine,
                srcRgb.size(),
                Imgproc.INTER_LINEAR,
                Core.BORDER_REPLICATE
            )
            return dst
        } catch (t: Throwable) {
            dst.release()
            throw t
        } finally {
            affine.release()
        }
    }

    private fun extractMedianTranslation(flow: Mat): FrameTransform {
        val w = flow.cols()
        val h = flow.rows()
        val step = max(1, min(w, h) / 32)
        val dxs = ArrayList<Float>()
        val dys = ArrayList<Float>()
        val buf = FloatArray(2)
        var y = step / 2
        while (y < h) {
            var x = step / 2
            while (x < w) {
                flow.get(y, x, buf)
                if (buf[0].isFinite() && buf[1].isFinite() && abs(buf[0]) < w * 0.25f && abs(buf[1]) < h * 0.25f) {
                    dxs.add(buf[0])
                    dys.add(buf[1])
                }
                x += step
            }
            y += step
        }
        if (dxs.isEmpty()) return FrameTransform(0.0, 0.0)
        dxs.sort()
        dys.sort()
        return FrameTransform(
            dx = dxs[dxs.size / 2].toDouble(),
            dy = dys[dys.size / 2].toDouble()
        )
    }
}
