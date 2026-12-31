package com.dylnezx.matcha.animator.engine.flow

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.video.DISOpticalFlow
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Dense per-pixel optical flow engine backed by OpenCV's DISOpticalFlow on Android,
 * with a pure-Kotlin multi-scale Horn-Schunck dense pyramid fallback for JVM/Robolectric tests
 * or environments where native OpenCV is unavailable.
 */
class FlowEngine(
    val preset: Preset = Preset.MEDIUM,
    val maxAnalysisDimension: Int = 720
) {
    enum class Preset(val openCvPreset: Int, val pyramidLevels: Int, val baseIterations: Int) {
        ULTRAFAST(DISOpticalFlow.PRESET_ULTRAFAST, 3, 8),
        FAST(DISOpticalFlow.PRESET_FAST, 3, 12),
        MEDIUM(DISOpticalFlow.PRESET_MEDIUM, 4, 16)
    }

    /** Bidirectional CV_32FC2 OpenCV flow pair. Call [release] when done. */
    data class BidirectionalFlow(
        val forward: Mat,
        val backward: Mat
    ) : AutoCloseable {
        fun release() {
            forward.release()
            backward.release()
        }

        override fun close() = release()
    }

    /** Pure-Kotlin dense float flow field (dx, dy) per pixel. */
    data class DenseFlowField(
        val width: Int,
        val height: Int,
        val dx: FloatArray,
        val dy: FloatArray
    ) {
        fun sampleX(x: Float, y: Float): Float = sampleBilinear(dx, width, height, x, y)
        fun sampleY(x: Float, y: Float): Float = sampleBilinear(dy, width, height, x, y)
    }

    data class BidirectionalDenseFlow(
        val forward: DenseFlowField,
        val backward: DenseFlowField
    )

    private var disInstance: DISOpticalFlow? = null

    private fun getOrCreateDis(): DISOpticalFlow {
        val existing = disInstance
        if (existing != null) return existing
        return DISOpticalFlow.create(preset.openCvPreset).apply {
            finestScale = if (preset == Preset.MEDIUM) 1 else 2
            useSpatialPropagation = true
            useMeanNormalization = true
            variationalRefinementIterations = when (preset) {
                Preset.MEDIUM -> 5
                Preset.FAST -> 2
                Preset.ULTRAFAST -> 0
            }
            disInstance = this
        }
    }

    /**
     * Computes dense optical flow (CV_32FC2: channel 0 = dx, channel 1 = dy)
     * from [prevRgb] to [nextRgb]. Caller owns and must release the returned [Mat].
     */
    fun computeFlow(prevRgb: Mat, nextRgb: Mat): Mat {
        require(OpenCvRuntime.isAvailable) { "OpenCV native runtime is not available" }
        val targetW = prevRgb.cols()
        val targetH = prevRgb.rows()

        val prevGray = Mat()
        val nextGray = Mat()
        try {
            toGrayMat(prevRgb, prevGray)
            if (nextRgb.cols() != targetW || nextRgb.rows() != targetH) {
                val resizedNext = Mat()
                try {
                    Imgproc.resize(nextRgb, resizedNext, Size(targetW.toDouble(), targetH.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
                    toGrayMat(resizedNext, nextGray)
                } finally {
                    resizedNext.release()
                }
            } else {
                toGrayMat(nextRgb, nextGray)
            }
            return computeGrayFlow(prevGray, nextGray)
        } finally {
            prevGray.release()
            nextGray.release()
        }
    }

    /**
     * Computes both forward (prev -> next) and backward (next -> prev) dense optical flow
     * in a single call, optionally downscaling internally above [maxAnalysisDimension] for speed.
     */
    fun computeBidirectionalFlow(prevRgb: Mat, nextRgb: Mat): BidirectionalFlow {
        require(OpenCvRuntime.isAvailable) { "OpenCV native runtime is not available" }
        val w = prevRgb.cols()
        val h = prevRgb.rows()
        val prevGray = Mat()
        val nextGray = Mat()
        try {
            toGrayMat(prevRgb, prevGray)
            if (nextRgb.cols() != w || nextRgb.rows() != h) {
                val resizedNext = Mat()
                try {
                    Imgproc.resize(nextRgb, resizedNext, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
                    toGrayMat(resizedNext, nextGray)
                } finally {
                    resizedNext.release()
                }
            } else {
                toGrayMat(nextRgb, nextGray)
            }
            val fwd = computeGrayFlow(prevGray, nextGray)
            val bwd = try {
                computeGrayFlow(nextGray, prevGray)
            } catch (t: Throwable) {
                fwd.release()
                throw t
            }
            return BidirectionalFlow(forward = fwd, backward = bwd)
        } finally {
            prevGray.release()
            nextGray.release()
        }
    }

    private fun computeGrayFlow(prevGray: Mat, nextGray: Mat): Mat {
        val fullW = prevGray.cols()
        val fullH = prevGray.rows()
        val maxDim = max(fullW, fullH)
        val scale = if (maxAnalysisDimension > 0 && maxDim > maxAnalysisDimension) {
            maxAnalysisDimension.toDouble() / maxDim.toDouble()
        } else {
            1.0
        }

        val dis = getOrCreateDis()
        if (scale >= 0.999) {
            val flow = Mat(fullH, fullW, CvType.CV_32FC2)
            dis.calc(prevGray, nextGray, flow)
            return flow
        }

        val smallW = max(16, (fullW * scale).roundToInt())
        val smallH = max(16, (fullH * scale).roundToInt())
        val smallPrev = Mat()
        val smallNext = Mat()
        val smallFlow = Mat(smallH, smallW, CvType.CV_32FC2)
        val fullFlow = Mat()
        try {
            Imgproc.resize(prevGray, smallPrev, Size(smallW.toDouble(), smallH.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.resize(nextGray, smallNext, Size(smallW.toDouble(), smallH.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            dis.calc(smallPrev, smallNext, smallFlow)

            val scaleX = fullW.toDouble() / smallW.toDouble()
            val scaleY = fullH.toDouble() / smallH.toDouble()
            Imgproc.resize(smallFlow, fullFlow, Size(fullW.toDouble(), fullH.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)

            // Rescale flow vectors to match full resolution pixel units
            val channels = ArrayList<Mat>(2)
            Core.split(fullFlow, channels)
            try {
                Core.multiply(channels[0], org.opencv.core.Scalar(scaleX), channels[0])
                Core.multiply(channels[1], org.opencv.core.Scalar(scaleY), channels[1])
                Core.merge(channels, fullFlow)
            } finally {
                channels.forEach { it.release() }
            }
            return fullFlow
        } catch (t: Throwable) {
            fullFlow.release()
            throw t
        } finally {
            smallPrev.release()
            smallNext.release()
            smallFlow.release()
        }
    }

    private fun toGrayMat(src: Mat, dst: Mat) {
        when (src.channels()) {
            1 -> if (src.type() == CvType.CV_8UC1) src.copyTo(dst) else src.convertTo(dst, CvType.CV_8UC1)
            4 -> Imgproc.cvtColor(src, dst, Imgproc.COLOR_RGBA2GRAY)
            else -> Imgproc.cvtColor(src, dst, Imgproc.COLOR_RGB2GRAY)
        }
    }

    companion object {
        /**
         * Pure-Kotlin dense multi-scale Horn-Schunck optical flow fallback.
         * Smooth per-pixel vectors (no flat 16x16 blocks) used when OpenCV native is unavailable.
         */
        fun computeBidirectionalDenseFallback(
            prevPixels: IntArray,
            nextPixels: IntArray,
            width: Int,
            height: Int,
            preset: Preset = Preset.MEDIUM
        ): BidirectionalDenseFlow {
            val prevLuma = argbToLumaFloat(prevPixels)
            val nextLuma = argbToLumaFloat(nextPixels)
            val fwd = computeDensePyramidFlow(prevLuma, nextLuma, width, height, preset)
            val bwd = computeDensePyramidFlow(nextLuma, prevLuma, width, height, preset)
            return BidirectionalDenseFlow(forward = fwd, backward = bwd)
        }

        private fun argbToLumaFloat(pixels: IntArray): FloatArray {
            val out = FloatArray(pixels.size)
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                out[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            }
            return out
        }

        private data class PyramidLevel(val width: Int, val height: Int, val data: FloatArray)

        private fun buildPyramid(base: FloatArray, width: Int, height: Int, maxLevels: Int): List<PyramidLevel> {
            val levels = ArrayList<PyramidLevel>(maxLevels)
            levels.add(PyramidLevel(width, height, smooth3x3(base, width, height)))
            var curW = width
            var curH = height
            var cur = levels[0].data
            while (levels.size < maxLevels && min(curW, curH) >= 16) {
                val nextW = max(1, curW / 2)
                val nextH = max(1, curH / 2)
                val down = FloatArray(nextW * nextH)
                for (y in 0 until nextH) {
                    val sy = (y * 2f).coerceIn(0f, (curH - 1).toFloat())
                    for (x in 0 until nextW) {
                        val sx = (x * 2f).coerceIn(0f, (curW - 1).toFloat())
                        down[y * nextW + x] = sampleBilinear(cur, curW, curH, sx, sy)
                    }
                }
                val smoothed = smooth3x3(down, nextW, nextH)
                levels.add(PyramidLevel(nextW, nextH, smoothed))
                curW = nextW
                curH = nextH
                cur = smoothed
            }
            return levels
        }

        private fun computeDensePyramidFlow(
            prev: FloatArray,
            next: FloatArray,
            width: Int,
            height: Int,
            preset: Preset
        ): DenseFlowField {
            if (width < 4 || height < 4) {
                return DenseFlowField(width, height, FloatArray(width * height), FloatArray(width * height))
            }
            val prevPyr = buildPyramid(prev, width, height, preset.pyramidLevels)
            val nextPyr = buildPyramid(next, width, height, preset.pyramidLevels)
            val count = min(prevPyr.size, nextPyr.size)

            var u = FloatArray(0)
            var v = FloatArray(0)
            var prevLevelW = 0
            var prevLevelH = 0

            val alphaSq = 0.015f // Horn-Schunck smoothness regularization (smooth across flat areas, crisp on edges)

            for (lvl in count - 1 downTo 0) {
                val pLvl = prevPyr[lvl]
                val nLvl = nextPyr[lvl]
                val lw = pLvl.width
                val lh = pLvl.height
                val size = lw * lh

                val nextU = FloatArray(size)
                val nextV = FloatArray(size)

                if (u.isNotEmpty()) {
                    val sxRatio = prevLevelW.toFloat() / lw.toFloat()
                    val syRatio = prevLevelH.toFloat() / lh.toFloat()
                    val magX = lw.toFloat() / prevLevelW.toFloat()
                    val magY = lh.toFloat() / prevLevelH.toFloat()
                    for (y in 0 until lh) {
                        val fy = ((y + 0.5f) * syRatio - 0.5f).coerceIn(0f, (prevLevelH - 1).toFloat())
                        for (x in 0 until lw) {
                            val fx = ((x + 0.5f) * sxRatio - 0.5f).coerceIn(0f, (prevLevelW - 1).toFloat())
                            val idx = y * lw + x
                            nextU[idx] = sampleBilinear(u, prevLevelW, prevLevelH, fx, fy) * magX
                            nextV[idx] = sampleBilinear(v, prevLevelW, prevLevelH, fx, fy) * magY
                        }
                    }
                }

                // Warp next frame toward prev using current flow estimate
                val warpedNext = FloatArray(size)
                for (y in 0 until lh) {
                    for (x in 0 until lw) {
                        val idx = y * lw + x
                        warpedNext[idx] = sampleBilinear(nLvl.data, lw, lh, x + nextU[idx], y + nextV[idx])
                    }
                }

                // Compute spatiotemporal gradients (Ix, Iy, It)
                val ix = FloatArray(size)
                val iy = FloatArray(size)
                val iT = FloatArray(size)
                for (y in 0 until lh) {
                    val ym = max(0, y - 1)
                    val yp = min(lh - 1, y + 1)
                    for (x in 0 until lw) {
                        val xm = max(0, x - 1)
                        val xp = min(lw - 1, x + 1)
                        val idx = y * lw + x
                        val gx0 = 0.5f * (pLvl.data[y * lw + xp] - pLvl.data[y * lw + xm])
                        val gx1 = 0.5f * (warpedNext[y * lw + xp] - warpedNext[y * lw + xm])
                        val gy0 = 0.5f * (pLvl.data[yp * lw + x] - pLvl.data[ym * lw + x])
                        val gy1 = 0.5f * (warpedNext[yp * lw + x] - warpedNext[ym * lw + x])
                        ix[idx] = 0.5f * (gx0 + gx1)
                        iy[idx] = 0.5f * (gy0 + gy1)
                        iT[idx] = warpedNext[idx] - pLvl.data[idx]
                    }
                }

                // Solve residual flow (du, dv) via regularized Horn-Schunck iterations
                var du = FloatArray(size)
                var dv = FloatArray(size)
                var tmpU = FloatArray(size)
                var tmpV = FloatArray(size)
                val iters = if (lvl == count - 1) preset.baseIterations else max(6, preset.baseIterations - (count - 1 - lvl) * 3)
                val maxStep = max(2f, min(lw, lh) * 0.15f)

                repeat(iters) {
                    for (y in 0 until lh) {
                        val ym = max(0, y - 1)
                        val yp = min(lh - 1, y + 1)
                        for (x in 0 until lw) {
                            val xm = max(0, x - 1)
                            val xp = min(lw - 1, x + 1)
                            val idx = y * lw + x
                            val uAvg = (du[y * lw + xm] + du[y * lw + xp] + du[ym * lw + x] + du[yp * lw + x]) * 0.25f
                            val vAvg = (dv[y * lw + xm] + dv[y * lw + xp] + dv[ym * lw + x] + dv[yp * lw + x]) * 0.25f
                            val gxx = ix[idx]
                            val gyy = iy[idx]
                            val denom = alphaSq + gxx * gxx + gyy * gyy
                            val num = gxx * uAvg + gyy * vAvg + iT[idx]
                            val step = num / denom
                            tmpU[idx] = (uAvg - gxx * step).coerceIn(-maxStep, maxStep)
                            tmpV[idx] = (vAvg - gyy * step).coerceIn(-maxStep, maxStep)
                        }
                    }
                    val swapU = du; du = tmpU; tmpU = swapU
                    val swapV = dv; dv = tmpV; tmpV = swapV
                }

                for (i in 0 until size) {
                    nextU[i] += du[i]
                    nextV[i] += dv[i]
                }

                u = nextU
                v = nextV
                prevLevelW = lw
                prevLevelH = lh
            }

            return DenseFlowField(width, height, u, v)
        }

        private fun smooth3x3(src: FloatArray, width: Int, height: Int): FloatArray {
            val out = FloatArray(src.size)
            for (y in 0 until height) {
                val ym = max(0, y - 1)
                val yp = min(height - 1, y + 1)
                for (x in 0 until width) {
                    val xm = max(0, x - 1)
                    val xp = min(width - 1, x + 1)
                    val sum = src[ym * width + xm] + 2f * src[ym * width + x] + src[ym * width + xp] +
                        2f * src[y * width + xm] + 4f * src[y * width + x] + 2f * src[y * width + xp] +
                        src[yp * width + xm] + 2f * src[yp * width + x] + src[yp * width + xp]
                    out[y * width + x] = sum * (1f / 16f)
                }
            }
            return out
        }

        internal fun sampleBilinear(field: FloatArray, width: Int, height: Int, x: Float, y: Float): Float {
            if (width <= 0 || height <= 0) return 0f
            val cx = x.coerceIn(0f, (width - 1).toFloat())
            val cy = y.coerceIn(0f, (height - 1).toFloat())
            val x0 = cx.toInt()
            val y0 = cy.toInt()
            val x1 = min(x0 + 1, width - 1)
            val y1 = min(y0 + 1, height - 1)
            val fx = cx - x0
            val fy = cy - y0
            val i00 = y0 * width + x0
            val i10 = y0 * width + x1
            val i01 = y1 * width + x0
            val i11 = y1 * width + x1
            val top = field[i00] + (field[i10] - field[i00]) * fx
            val bot = field[i01] + (field[i11] - field[i01]) * fx
            return top + (bot - top) * fy
        }
    }
}
