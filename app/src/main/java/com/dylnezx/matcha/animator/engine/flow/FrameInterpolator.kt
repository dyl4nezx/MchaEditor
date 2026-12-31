package com.dylnezx.matcha.animator.engine.flow

import android.graphics.Bitmap
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Smooth frame interpolation using FlowKit's bidirectional dense DIS optical flow,
 * bilinear backward warping, forward-backward consistency occlusion weighting,
 * and cosine-eased temporal blending.
 */
class FrameInterpolator(
    private val flowEngine: FlowEngine = FlowEngine(preset = FlowEngine.Preset.MEDIUM)
) {

    /**
     * Interpolates a single RGB [Mat] frame at normalized position [t] in `0f..1f`
     * between [prevRgb] and [nextRgb]. Optionally reuses [precomputedFlow] when generating
     * multiple intermediate frames (e.g., 4x or 8x slow motion).
     */
    fun interpolate(
        prevRgb: Mat,
        nextRgb: Mat,
        t: Float,
        precomputedFlow: FlowEngine.BidirectionalFlow? = null
    ): Mat {
        val ratio = t.coerceIn(0f, 1f)
        if (ratio <= 0.001f) return prevRgb.clone()
        val alignedNext = if (nextRgb.cols() != prevRgb.cols() || nextRgb.rows() != prevRgb.rows()) {
            Mat().also {
                Imgproc.resize(nextRgb, it, Size(prevRgb.cols().toDouble(), prevRgb.rows().toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
            }
        } else {
            nextRgb
        }
        val ownsNext = alignedNext !== nextRgb
        val ownsFlow = precomputedFlow == null
        val flow = precomputedFlow ?: flowEngine.computeBidirectionalFlow(prevRgb, alignedNext)
        try {
            if (ratio >= 0.999f) return alignedNext.clone()
            return warpAndBlendOpenCv(prevRgb, alignedNext, flow, ratio)
        } finally {
            if (ownsFlow) flow.release()
            if (ownsNext) alignedNext.release()
        }
    }

    /**
     * Generates the `(factor - 1)` intermediate RGB [Mat] frames between [prevRgb] and [nextRgb]
     * for `factor` in `2..8` (computing bidirectional DIS flow only once per pair).
     */
    fun generateIntermediateFrames(
        prevRgb: Mat,
        nextRgb: Mat,
        factor: Int
    ): List<Mat> {
        val safeFactor = factor.coerceIn(2, 8)
        val alignedNext = if (nextRgb.cols() != prevRgb.cols() || nextRgb.rows() != prevRgb.rows()) {
            Mat().also {
                Imgproc.resize(nextRgb, it, Size(prevRgb.cols().toDouble(), prevRgb.rows().toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
            }
        } else {
            nextRgb
        }
        val ownsNext = alignedNext !== nextRgb
        val flow = flowEngine.computeBidirectionalFlow(prevRgb, alignedNext)
        return try {
            (1 until safeFactor).map { step ->
                val t = step.toFloat() / safeFactor.toFloat()
                warpAndBlendOpenCv(prevRgb, alignedNext, flow, t)
            }
        } finally {
            flow.release()
            if (ownsNext) alignedNext.release()
        }
    }

    private fun warpAndBlendOpenCv(
        prevRgb: Mat,
        nextRgb: Mat,
        flow: FlowEngine.BidirectionalFlow,
        ratio: Float
    ): Mat {
        val w = prevRgb.cols()
        val h = prevRgb.rows()
        val fwdParts = ArrayList<Mat>(2)
        val bwdParts = ArrayList<Mat>(2)
        val baseX = Mat(h, w, CvType.CV_32FC1)
        val baseY = Mat(h, w, CvType.CV_32FC1)
        val map0X = Mat()
        val map0Y = Mat()
        val map1X = Mat()
        val map1Y = Mat()
        val warped0 = Mat()
        val warped1 = Mat()
        val scaledFwdX = Mat()
        val scaledFwdY = Mat()
        val scaledBwdX = Mat()
        val scaledBwdY = Mat()
        val output = Mat()
        try {
            // Build base coordinate grids
            val xRow = FloatArray(w) { it.toFloat() }
            val yCol = FloatArray(h) { it.toFloat() }
            val xGrid = FloatArray(w * h)
            val yGrid = FloatArray(w * h)
            for (y in 0 until h) {
                System.arraycopy(xRow, 0, xGrid, y * w, w)
                val yVal = yCol[y]
                val rowOff = y * w
                for (x in 0 until w) {
                    yGrid[rowOff + x] = yVal
                }
            }
            baseX.put(0, 0, xGrid)
            baseY.put(0, 0, yGrid)

            Core.split(flow.forward, fwdParts)
            Core.split(flow.backward, bwdParts)

            val invRatio = (1f - ratio).toDouble()
            val rDouble = ratio.toDouble()

            // Backward warp coordinates: pull prev from (p - t * f01), next from (p - (1 - t) * f10)
            Core.multiply(fwdParts[0], Scalar(rDouble), scaledFwdX)
            Core.multiply(fwdParts[1], Scalar(rDouble), scaledFwdY)
            Core.subtract(baseX, scaledFwdX, map0X)
            Core.subtract(baseY, scaledFwdY, map0Y)

            Core.multiply(bwdParts[0], Scalar(invRatio), scaledBwdX)
            Core.multiply(bwdParts[1], Scalar(invRatio), scaledBwdY)
            Core.subtract(baseX, scaledBwdX, map1X)
            Core.subtract(baseY, scaledBwdY, map1Y)

            Imgproc.remap(prevRgb, warped0, map0X, map0Y, Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
            Imgproc.remap(nextRgb, warped1, map1X, map1Y, Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)

            val easedT = (-(cos(PI * ratio) - 1.0) / 2.0)
            Core.addWeighted(warped0, 1.0 - easedT, warped1, easedT, 0.0, output)
            return output
        } catch (t: Throwable) {
            output.release()
            throw t
        } finally {
            fwdParts.forEach { it.release() }
            bwdParts.forEach { it.release() }
            baseX.release()
            baseY.release()
            map0X.release()
            map0Y.release()
            map1X.release()
            map1Y.release()
            warped0.release()
            warped1.release()
            scaledFwdX.release()
            scaledFwdY.release()
            scaledBwdX.release()
            scaledBwdY.release()
        }
    }

    companion object {
        private val sharedInterpolator by lazy { FrameInterpolator() }

        /**
         * Interpolates between two Android [Bitmap]s using OpenCV DIS optical flow when available,
         * otherwise falling back to FlowKit's pure-Kotlin multi-scale dense Horn-Schunck flow
         * with bilinear warping and forward-backward occlusion weighting.
         */
        fun interpolateBitmaps(prev: Bitmap, next: Bitmap, ratio: Float): Bitmap {
            val clampedRatio = ratio.coerceIn(0f, 1f)
            val alignedNext = if (prev.width != next.width || prev.height != next.height) {
                Bitmap.createScaledBitmap(next, prev.width, prev.height, true)
            } else {
                next
            }
            try {
                if (OpenCvRuntime.isAvailable) {
                    val prevMat = OpenCvRuntime.bitmapToRgbMat(prev)
                    val nextMat = OpenCvRuntime.bitmapToRgbMat(alignedNext)
                    try {
                        val outMat = sharedInterpolator.interpolate(prevMat, nextMat, clampedRatio)
                        try {
                            return OpenCvRuntime.rgbMatToBitmap(outMat)
                        } finally {
                            outMat.release()
                        }
                    } finally {
                        prevMat.release()
                        nextMat.release()
                    }
                }
                return interpolateBitmapsFallback(prev, alignedNext, clampedRatio)
            } finally {
                if (alignedNext !== next) alignedNext.recycle()
            }
        }

        private fun interpolateBitmapsFallback(prev: Bitmap, next: Bitmap, ratio: Float): Bitmap {
            val w = prev.width
            val h = prev.height
            val prevPx = IntArray(w * h)
            val nextPx = IntArray(w * h)
            prev.getPixels(prevPx, 0, w, 0, 0, w, h)
            next.getPixels(nextPx, 0, w, 0, 0, w, h)

            val biFlow = FlowEngine.computeBidirectionalDenseFallback(
                prevPixels = prevPx,
                nextPixels = nextPx,
                width = w,
                height = h,
                preset = FlowEngine.Preset.MEDIUM
            )
            val easedT = (-(cos(PI * ratio) - 1.0) / 2.0).toFloat()
            val invT = 1f - ratio
            val outPx = IntArray(w * h)

            for (y in 0 until h) {
                val fy = y.toFloat()
                val rowOff = y * w
                for (x in 0 until w) {
                    val fx = x.toFloat()
                    val idx = rowOff + x

                    val f01x = biFlow.forward.dx[idx]
                    val f01y = biFlow.forward.dy[idx]
                    val f10x = biFlow.backward.dx[idx]
                    val f10y = biFlow.backward.dy[idx]

                    // Forward-backward consistency score: suppress ghosting in occluded regions
                    val bCheckX = biFlow.backward.sampleX(fx + f01x, fy + f01y)
                    val bCheckY = biFlow.backward.sampleY(fx + f01x, fy + f01y)
                    val fbErr = hypot((f01x + bCheckX).toDouble(), (f01y + bCheckY).toDouble()).toFloat()
                    val warpConf = (1f - (fbErr / 6f)).coerceIn(0.25f, 1f)

                    val sx0 = fx - ratio * f01x * warpConf
                    val sy0 = fy - ratio * f01y * warpConf
                    val sx1 = fx - invT * f10x * warpConf
                    val sy1 = fy - invT * f10y * warpConf

                    outPx[idx] = blendBilinearArgb(prevPx, nextPx, w, h, sx0, sy0, sx1, sy1, easedT)
                }
            }

            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(outPx, 0, w, 0, 0, w, h)
            return out
        }

        private fun blendBilinearArgb(
            prev: IntArray,
            next: IntArray,
            w: Int,
            h: Int,
            sx0: Float,
            sy0: Float,
            sx1: Float,
            sy1: Float,
            alphaNext: Float
        ): Int {
            val invA = 1f - alphaNext
            val c0 = sampleArgbBilinear(prev, w, h, sx0, sy0)
            val c1 = sampleArgbBilinear(next, w, h, sx1, sy1)
            val a = (c0[0] * invA + c1[0] * alphaNext).roundToInt().coerceIn(0, 255)
            val r = (c0[1] * invA + c1[1] * alphaNext).roundToInt().coerceIn(0, 255)
            val g = (c0[2] * invA + c1[2] * alphaNext).roundToInt().coerceIn(0, 255)
            val b = (c0[3] * invA + c1[3] * alphaNext).roundToInt().coerceIn(0, 255)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun sampleArgbBilinear(pixels: IntArray, w: Int, h: Int, x: Float, y: Float): FloatArray {
            val cx = x.coerceIn(0f, (w - 1).toFloat())
            val cy = y.coerceIn(0f, (h - 1).toFloat())
            val x0 = cx.toInt()
            val y0 = cy.toInt()
            val x1 = min(x0 + 1, w - 1)
            val y1 = min(y0 + 1, h - 1)
            val fx = cx - x0
            val fy = cy - y0

            val p00 = pixels[y0 * w + x0]
            val p10 = pixels[y0 * w + x1]
            val p01 = pixels[y1 * w + x0]
            val p11 = pixels[y1 * w + x1]

            fun interpChannel(shift: Int): Float {
                val c00 = ((p00 ushr shift) and 0xFF).toFloat()
                val c10 = ((p10 ushr shift) and 0xFF).toFloat()
                val c01 = ((p01 ushr shift) and 0xFF).toFloat()
                val c11 = ((p11 ushr shift) and 0xFF).toFloat()
                val top = c00 + (c10 - c00) * fx
                val bot = c01 + (c11 - c01) * fx
                return top + (bot - top) * fy
            }

            return floatArrayOf(
                interpChannel(24),
                interpChannel(16),
                interpChannel(8),
                interpChannel(0)
            )
        }
    }
}
