package com.dylnezx.matcha.animator.engine.vector

import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

data class ShapeParamSpec(
    val key: String,
    val label: String,
    val defaultVal: Float,
    val minVal: Float,
    val maxVal: Float,
    val unit: String = "px",
    val isInteger: Boolean = false
)

object ShapeTools {

    fun isVectorCustomizable(shapeType: String): Boolean {
        return when (shapeType.lowercase()) {
            "custom_vector", "bezier" -> true
            else -> false
        }
    }

    fun supportsFill(shapeType: String, bezierData: String = "", waveformStyle: String = "bars"): Boolean {
        val type = shapeType.lowercase()
        if (type == "line") return false
        if (type == "waveform" && waveformStyle.lowercase() == "line") return false
        if (isVectorCustomizable(type) && bezierData.isNotBlank()) {
            return BezierPath.fromJson(bezierData).isClosed
        }
        return true
    }

    fun getShapeParamSpecs(shapeType: String): List<ShapeParamSpec> {
        return when (shapeType.lowercase()) {
            "rectangle", "rect" -> listOf(
                ShapeParamSpec("width", "Width", 240f, 20f, 900f, "px"),
                ShapeParamSpec("height", "Height", 240f, 20f, 900f, "px"),
                ShapeParamSpec("cornerRadius", "Corner Radius", 0f, 0f, 200f, "px")
            )
            "rounded_rect", "rounded_rectangle" -> listOf(
                ShapeParamSpec("width", "Width", 240f, 20f, 900f, "px"),
                ShapeParamSpec("height", "Height", 240f, 20f, 900f, "px"),
                ShapeParamSpec("cornerRadius", "Corner Radius", 32f, 0f, 200f, "px")
            )
            "circle", "ellipse", "oval" -> listOf(
                ShapeParamSpec("width", "Width", 240f, 20f, 900f, "px"),
                ShapeParamSpec("height", "Height", 240f, 20f, 900f, "px"),
                ShapeParamSpec("sweepAngle", "Arc Sweep", 360f, 10f, 360f, "°")
            )
            "triangle" -> listOf(
                ShapeParamSpec("width", "Width", 240f, 20f, 900f, "px"),
                ShapeParamSpec("height", "Height", 240f, 20f, 900f, "px"),
                ShapeParamSpec("apexOffset", "Apex Offset", 0f, -100f, 100f, "%"),
                ShapeParamSpec("cornerRadius", "Corner Radius", 0f, 0f, 80f, "px")
            )
            "star" -> listOf(
                ShapeParamSpec("points", "Points", 5f, 3f, 20f, "", isInteger = true),
                ShapeParamSpec("outerRadius", "Outer Radius", 140f, 20f, 500f, "px"),
                ShapeParamSpec("innerRadius", "Inner Radius", 60f, 10f, 450f, "px"),
                ShapeParamSpec("twist", "Inner Twist", 0f, -90f, 90f, "°")
            )
            "polygon", "hexagon" -> listOf(
                ShapeParamSpec("sides", "Sides", 6f, 3f, 20f, "", isInteger = true),
                ShapeParamSpec("radius", "Radius", 140f, 20f, 500f, "px"),
                ShapeParamSpec("squashY", "Vertical Scale", 1f, 0.2f, 2f, "x"),
                ShapeParamSpec("cornerRadius", "Corner Radius", 0f, 0f, 80f, "px")
            )
            "line" -> listOf(
                ShapeParamSpec("length", "Length", 260f, 20f, 900f, "px"),
                ShapeParamSpec("angle", "Angle", 0f, -180f, 180f, "°"),
                ShapeParamSpec("curve", "Arc Bend", 0f, -250f, 250f, "px")
            )
            "waveform" -> listOf(
                ShapeParamSpec("width", "Width", 600f, 60f, 1400f, "px"),
                ShapeParamSpec("height", "Height", 220f, 20f, 800f, "px"),
                ShapeParamSpec("barCount", "Bar Count", 48f, 8f, 160f, "", isInteger = true),
                ShapeParamSpec("barSpacing", "Bar Spacing", 35f, 0f, 85f, "%"),
                ShapeParamSpec("cornerRadius", "Corner Radius", 8f, 0f, 50f, "px"),
                ShapeParamSpec("amplitude", "Sensitivity", 100f, 10f, 300f, "%"),
                ShapeParamSpec("threshold", "Noise Threshold", 10f, 0f, 70f, "%"),
                ShapeParamSpec("smoothing", "Release Smoothing", 180f, 0f, 600f, "ms"),
                ShapeParamSpec("lowHz", "Low Frequency", 20f, 20f, 2000f, "Hz", isInteger = true),
                ShapeParamSpec("highHz", "High Frequency", 16000f, 2000f, 20000f, "Hz", isInteger = true),
                ShapeParamSpec("baseline", "Min Height", 8f, 2f, 50f, "%"),
                ShapeParamSpec("mirror", "Mirror Symmetry", 100f, 0f, 100f, "%"),
                ShapeParamSpec("peakHold", "Peak Hold", 0f, 0f, 100f, "%"),
                ShapeParamSpec("beatPulse", "Beat Pulse", 0f, 0f, 100f, "%"),
                ShapeParamSpec("windowSec", "Scroll Window", 2.0f, 0.5f, 8.0f, "s"),
                ShapeParamSpec("latency", "Time Offset", 0f, -200f, 200f, "ms")
            )
            "custom_vector", "bezier" -> emptyList()
            else -> listOf(
                ShapeParamSpec("width", "Width", 240f, 20f, 900f, "px"),
                ShapeParamSpec("height", "Height", 240f, 20f, 900f, "px"),
                ShapeParamSpec("cornerRadius", "Corner Radius", 16f, 0f, 200f, "px")
            )
        }
    }

    fun createRectanglePath(width: Float, height: Float, cornerRadius: Float = 0f): Path {
        val path = Path()
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val halfW = safeW / 2f
        val halfH = safeH / 2f
        val rect = RectF(-halfW, -halfH, halfW, halfH)
        val maxRadius = min(halfW, halfH)
        val clampedRadius = cornerRadius.coerceIn(0f, maxRadius)
        if (clampedRadius > 0.5f) {
            path.addRoundRect(rect, clampedRadius, clampedRadius, Path.Direction.CW)
        } else {
            path.addRect(rect, Path.Direction.CW)
        }
        return path
    }

    fun createEllipsePath(width: Float, height: Float, sweepAngle: Float = 360f): Path {
        val path = Path()
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val halfW = safeW / 2f
        val halfH = safeH / 2f
        val rect = RectF(-halfW, -halfH, halfW, halfH)
        val clampedSweep = sweepAngle.coerceIn(1f, 360f)
        if (clampedSweep >= 359.5f) {
            path.addOval(rect, Path.Direction.CW)
        } else {
            path.moveTo(0f, 0f)
            path.arcTo(rect, -90f, clampedSweep, false)
            path.close()
        }
        return path
    }

    fun createTrianglePath(
        width: Float,
        height: Float,
        apexOffsetPct: Float = 0f,
        cornerRadius: Float = 0f
    ): Path {
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val halfW = safeW / 2f
        val halfH = safeH / 2f
        val apexX = (apexOffsetPct.coerceIn(-100f, 100f) / 100f) * halfW
        val vertices = listOf(
            PointF(apexX, -halfH),
            PointF(halfW, halfH),
            PointF(-halfW, halfH)
        )
        return buildPolygonPath(vertices, cornerRadius)
    }

    fun createStarPath(
        points: Int = 5,
        outerRadius: Float = 140f,
        innerRadius: Float = 60f,
        twistDeg: Float = 0f
    ): Path {
        val path = Path()
        val safePoints = points.coerceIn(3, 20)
        val safeOuter = outerRadius.coerceAtLeast(2f)
        val safeInner = innerRadius.coerceAtLeast(1f)
        val totalPoints = safePoints * 2
        val angleStep = (2.0 * PI / totalPoints).toFloat()
        val twistRad = Math.toRadians(twistDeg.toDouble()).toFloat()

        for (i in 0 until totalPoints) {
            val isOuter = i % 2 == 0
            val r = if (isOuter) safeOuter else safeInner
            val angle = i * angleStep - (PI / 2.0).toFloat() + if (isOuter) 0f else twistRad
            val x = (r * cos(angle.toDouble())).toFloat()
            val y = (r * sin(angle.toDouble())).toFloat()
            if (i == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
        }
        path.close()
        return path
    }

    fun createPolygonPath(
        sides: Int = 6,
        radius: Float = 140f,
        squashY: Float = 1f,
        cornerRadius: Float = 0f
    ): Path {
        val safeSides = sides.coerceIn(3, 20)
        val safeRadius = radius.coerceAtLeast(2f)
        val safeSquash = squashY.coerceIn(0.1f, 3f)
        val angleStep = (2.0 * PI / safeSides).toFloat()
        val vertices = (0 until safeSides).map { i ->
            val angle = i * angleStep - (PI / 2.0).toFloat()
            val x = (safeRadius * cos(angle.toDouble())).toFloat()
            val y = (safeRadius * sin(angle.toDouble())).toFloat() * safeSquash
            PointF(x, y)
        }
        return buildPolygonPath(vertices, cornerRadius)
    }

    fun createLinePath(length: Float = 260f, angleDeg: Float = 0f, curve: Float = 0f): Path {
        val path = Path()
        val half = length.coerceAtLeast(2f) / 2f
        val rad = Math.toRadians(angleDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()

        val startX = -half * cosA
        val startY = -half * sinA
        val endX = half * cosA
        val endY = half * sinA

        path.moveTo(startX, startY)
        if (abs(curve) > 0.5f) {
            // Perpendicular normal to rotated line
            val ctrlX = -sinA * curve
            val ctrlY = cosA * curve
            path.quadTo(ctrlX, ctrlY, endX, endY)
        } else {
            path.lineTo(endX, endY)
        }
        return path
    }

    /**
     * Resamples pre-evaluated waveform bar levels into [count] bars.
     * When [samples] is empty (no audio linked or analysis pending), returns zeros so [createWaveformPath]
     * draws a flat resting baseline without synthetic animation.
     */
    fun sampleWaveformAmplitudes(
        count: Int,
        samples: List<Float>,
        smoothingPct: Float = 0f
    ): FloatArray {
        val safeCount = count.coerceIn(4, 240)
        if (samples.isEmpty()) return FloatArray(safeCount)

        val raw = FloatArray(safeCount)
        val n = samples.size
        if (n == safeCount) {
            for (i in 0 until safeCount) {
                raw[i] = samples[i].coerceIn(0f, 1.5f)
            }
        } else {
            for (i in 0 until safeCount) {
                val u = if (safeCount > 1) i.toFloat() / (safeCount - 1) else 0f
                val fIdx = u * (n - 1)
                val idx0 = fIdx.toInt().coerceIn(0, n - 1)
                val idx1 = (idx0 + 1).coerceIn(0, n - 1)
                val frac = fIdx - idx0
                raw[i] = (samples[idx0] * (1f - frac) + samples[idx1] * frac).coerceIn(0f, 1.5f)
            }
        }

        val smoothAmt = (smoothingPct.coerceIn(0f, 95f) / 100f)
        if (smoothAmt <= 0.01f || safeCount < 3) return raw

        val next = FloatArray(safeCount)
        for (i in 0 until safeCount) {
            val prev = raw[(i - 1).coerceAtLeast(0)]
            val curr = raw[i]
            val nxt = raw[(i + 1).coerceAtMost(safeCount - 1)]
            val avg = (prev + curr * 2f + nxt) * 0.25f
            next[i] = curr * (1f - smoothAmt) + avg * smoothAmt
        }
        return next
    }

    fun createWaveformPath(
        params: Map<String, Float> = emptyMap(),
        samples: List<Float> = emptyList(),
        waveformStyle: String = "bars",
        peakHoldSamples: List<Float> = emptyList(),
        beatScale: Float = 1f,
        samplesPreScaled: Boolean = false
    ): Path {
        val path = Path()
        val width = (params["width"] ?: 600f).coerceAtLeast(20f)
        val baseHeight = (params["height"] ?: 220f).coerceAtLeast(10f)
        val height = (baseHeight * beatScale.coerceIn(0.5f, 2.0f)).coerceAtLeast(10f)
        val barCount = (params["barCount"] ?: 48f).toInt().coerceIn(4, 240)
        val spacingPct = (params["barSpacing"] ?: 35f).coerceIn(0f, 90f) / 100f
        val cornerRadius = (params["cornerRadius"] ?: 8f).coerceAtLeast(0f)
        val ampScale = if (samplesPreScaled) 1f else (params["amplitude"] ?: 100f).coerceIn(5f, 300f) / 100f
        val baselineFrac = (params["baseline"] ?: 8f).coerceIn(1f, 80f) / 100f
        val mirrorFrac = (params["mirror"] ?: 100f).coerceIn(0f, 100f) / 100f
        val showPeakHold = (params["peakHold"] ?: 0f) > 0.5f && peakHoldSamples.isNotEmpty()

        val halfW = width / 2f
        val halfH = height / 2f
        val anchorY = halfH * (1f - mirrorFrac)

        val amplitudes = sampleWaveformAmplitudes(count = barCount, samples = samples)
        val peaks = if (showPeakHold) sampleWaveformAmplitudes(count = barCount, samples = peakHoldSamples) else null

        when (waveformStyle.lowercase()) {
            "wave" -> {
                val topPts = ArrayList<PointF>(barCount)
                val botPts = ArrayList<PointF>(barCount)
                for (i in 0 until barCount) {
                    val u = if (barCount > 1) i.toFloat() / (barCount - 1) else 0.5f
                    val x = -halfW + u * width
                    val mag = (baselineFrac + amplitudes[i] * (1f - baselineFrac) * ampScale).coerceIn(0.02f, 1.5f)
                    val totalBarH = height * mag
                    val upH = totalBarH * (1f - 0.5f * mirrorFrac)
                    val downH = totalBarH * (0.5f * mirrorFrac)
                    topPts.add(PointF(x, (anchorY - upH).coerceAtLeast(-halfH * 1.5f)))
                    botPts.add(PointF(x, (anchorY + downH).coerceAtMost(halfH * 1.5f)))
                }
                if (topPts.isNotEmpty()) {
                    path.moveTo(topPts[0].x, topPts[0].y)
                    for (i in 1 until topPts.size) {
                        val prev = topPts[i - 1]
                        val curr = topPts[i]
                        val midX = (prev.x + curr.x) * 0.5f
                        val midY = (prev.y + curr.y) * 0.5f
                        path.quadTo(prev.x, prev.y, midX, midY)
                    }
                    path.lineTo(topPts.last().x, topPts.last().y)
                    for (i in botPts.size - 1 downTo 0) {
                        val curr = botPts[i]
                        if (i == botPts.size - 1) {
                            path.lineTo(curr.x, curr.y)
                        } else {
                            val prev = botPts[i + 1]
                            val midX = (prev.x + curr.x) * 0.5f
                            val midY = (prev.y + curr.y) * 0.5f
                            path.quadTo(prev.x, prev.y, midX, midY)
                        }
                    }
                    path.lineTo(botPts.first().x, botPts.first().y)
                    path.close()
                }
            }
            "line" -> {
                for (i in 0 until barCount) {
                    val u = if (barCount > 1) i.toFloat() / (barCount - 1) else 0.5f
                    val x = -halfW + u * width
                    val mag = (baselineFrac + amplitudes[i] * (1f - baselineFrac) * ampScale).coerceIn(0.02f, 1.5f)
                    val totalBarH = height * mag
                    val y = if (mirrorFrac > 0.05f && samples.isNotEmpty()) {
                        val sign = if (i % 2 == 0) -1f else 1f
                        val extent = if (sign < 0f) totalBarH * (1f - 0.5f * mirrorFrac) else totalBarH * (0.5f * mirrorFrac)
                        (anchorY + sign * extent).coerceIn(-halfH * 1.5f, halfH * 1.5f)
                    } else if (mirrorFrac > 0.05f) {
                        anchorY
                    } else {
                        (anchorY - totalBarH).coerceAtLeast(-halfH * 1.5f)
                    }
                    if (i == 0) {
                        path.moveTo(x, y)
                    } else {
                        path.lineTo(x, y)
                    }
                }
            }
            else -> {
                // "bars"
                val slotW = width / barCount.toFloat()
                val barW = (slotW * (1f - spacingPct)).coerceAtLeast(1.5f)
                val barOffsetX = (slotW - barW) * 0.5f
                val capH = (height * 0.028f).coerceIn(2f, 6f)
                for (i in 0 until barCount) {
                    val left = -halfW + i * slotW + barOffsetX
                    val right = left + barW
                    val mag = (baselineFrac + amplitudes[i] * (1f - baselineFrac) * ampScale).coerceIn(0.02f, 1.5f)
                    val totalBarH = (height * mag).coerceAtLeast(2f)
                    val upH = totalBarH * (1f - 0.5f * mirrorFrac)
                    val downH = totalBarH * (0.5f * mirrorFrac)
                    val top = anchorY - upH
                    val bottom = anchorY + downH
                    val rect = RectF(left, top, right, bottom)
                    val r = cornerRadius.coerceIn(0f, min(barW, totalBarH) * 0.5f)
                    if (r > 0.5f) {
                        path.addRoundRect(rect, r, r, Path.Direction.CW)
                    } else {
                        path.addRect(rect, Path.Direction.CW)
                    }

                    if (peaks != null && peaks[i] > amplitudes[i] + 0.02f) {
                        val peakMag = (baselineFrac + peaks[i] * (1f - baselineFrac) * ampScale).coerceIn(0.02f, 1.5f)
                        val peakBarH = (height * peakMag).coerceAtLeast(2f)
                        val peakUpY = anchorY - peakBarH * (1f - 0.5f * mirrorFrac)
                        path.addRect(RectF(left, peakUpY - capH, right, peakUpY), Path.Direction.CW)
                        if (mirrorFrac > 0.05f) {
                            val peakDownY = anchorY + peakBarH * (0.5f * mirrorFrac)
                            path.addRect(RectF(left, peakDownY, right, peakDownY + capH), Path.Direction.CW)
                        }
                    }
                }
            }
        }
        return path
    }

    private fun buildPolygonPath(vertices: List<PointF>, cornerRadius: Float): Path {
        val path = Path()
        if (vertices.size < 3) return path
        if (cornerRadius <= 0.5f) {
            path.moveTo(vertices[0].x, vertices[0].y)
            for (i in 1 until vertices.size) {
                path.lineTo(vertices[i].x, vertices[i].y)
            }
            path.close()
            return path
        }

        val count = vertices.size
        for (i in 0 until count) {
            val prev = vertices[(i - 1 + count) % count]
            val curr = vertices[i]
            val next = vertices[(i + 1) % count]

            val v1x = prev.x - curr.x
            val v1y = prev.y - curr.y
            val len1 = hypot(v1x, v1y).coerceAtLeast(0.001f)

            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val len2 = hypot(v2x, v2y).coerceAtLeast(0.001f)

            val d = min(cornerRadius, min(len1 * 0.45f, len2 * 0.45f))
            val startX = curr.x + (v1x / len1) * d
            val startY = curr.y + (v1y / len1) * d
            val endX = curr.x + (v2x / len2) * d
            val endY = curr.y + (v2y / len2) * d

            if (i == 0) {
                path.moveTo(startX, startY)
            } else {
                path.lineTo(startX, startY)
            }
            path.quadTo(curr.x, curr.y, endX, endY)
        }
        path.close()
        return path
    }

    fun getPathForShapeType(
        shapeType: String,
        width: Float = 240f,
        height: Float = 240f,
        params: Map<String, Float> = emptyMap(),
        bezierData: String = "",
        waveformSamples: List<Float> = emptyList(),
        waveformStyle: String = "bars",
        waveformPeakHolds: List<Float> = emptyList(),
        beatScale: Float = 1f,
        waveformSamplesPreScaled: Boolean = false
    ): Path {
        return when (shapeType.lowercase()) {
            "rectangle", "rect" -> createRectanglePath(
                width = params["width"] ?: width,
                height = params["height"] ?: height,
                cornerRadius = params["cornerRadius"] ?: 0f
            )
            "rounded_rect", "rounded_rectangle" -> createRectanglePath(
                width = params["width"] ?: width,
                height = params["height"] ?: height,
                cornerRadius = params["cornerRadius"] ?: 32f
            )
            "circle", "ellipse", "oval" -> createEllipsePath(
                width = params["width"] ?: width,
                height = params["height"] ?: height,
                sweepAngle = params["sweepAngle"] ?: 360f
            )
            "triangle" -> createTrianglePath(
                width = params["width"] ?: width,
                height = params["height"] ?: height,
                apexOffsetPct = params["apexOffset"] ?: 0f,
                cornerRadius = params["cornerRadius"] ?: 0f
            )
            "star" -> createStarPath(
                points = (params["points"] ?: 5f).toInt(),
                outerRadius = params["outerRadius"] ?: 140f,
                innerRadius = params["innerRadius"] ?: 60f,
                twistDeg = params["twist"] ?: 0f
            )
            "polygon", "hexagon" -> createPolygonPath(
                sides = (params["sides"] ?: 6f).toInt(),
                radius = params["radius"] ?: 140f,
                squashY = params["squashY"] ?: 1f,
                cornerRadius = params["cornerRadius"] ?: 0f
            )
            "line" -> createLinePath(
                length = params["length"] ?: 260f,
                angleDeg = params["angle"] ?: 0f,
                curve = params["curve"] ?: 0f
            )
            "waveform" -> createWaveformPath(
                params = params,
                samples = waveformSamples,
                waveformStyle = waveformStyle,
                peakHoldSamples = waveformPeakHolds,
                beatScale = beatScale,
                samplesPreScaled = waveformSamplesPreScaled
            )
            "custom_vector", "bezier" -> {
                val base = if (bezierData.isNotBlank()) BezierPath.fromJson(bezierData).toAndroidPath()
                else BezierPath.createDefaultPath().toAndroidPath()
                val scale = (params["scale"] ?: 100f) / 100f
                val rot = params["rotation"] ?: 0f
                val matrix = android.graphics.Matrix()
                if (scale != 1f) matrix.setScale(scale, scale)
                if (rot != 0f) matrix.postRotate(rot)
                if (!matrix.isIdentity) {
                    val transformed = Path()
                    base.transform(matrix, transformed)
                    transformed
                } else {
                    base
                }
            }
            else -> createRectanglePath(
                width = params["width"] ?: width,
                height = params["height"] ?: height,
                cornerRadius = params["cornerRadius"] ?: 16f
            )
        }
    }
}
