package com.dylnezx.matcha.animator.engine.vector

import android.graphics.Path
import android.graphics.PointF
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class BezierKnot(
    var point: PointF = PointF(),
    var handleIn: PointF = PointF(),
    var handleOut: PointF = PointF(),
    var isCorner: Boolean = false
)

class BezierPath(
    val knots: MutableList<BezierKnot> = mutableListOf(),
    var isClosed: Boolean = false
) {
    fun addKnot(
        point: PointF,
        handleIn: PointF = PointF(point.x, point.y),
        handleOut: PointF = PointF(point.x, point.y),
        isCorner: Boolean = false
    ) {
        knots.add(BezierKnot(point, handleIn, handleOut, isCorner))
    }

    fun deepCopy(): BezierPath {
        return BezierPath(
            knots = knots.map { k ->
                BezierKnot(
                    point = PointF(k.point.x, k.point.y),
                    handleIn = PointF(k.handleIn.x, k.handleIn.y),
                    handleOut = PointF(k.handleOut.x, k.handleOut.y),
                    isCorner = k.isCorner
                )
            }.toMutableList(),
            isClosed = isClosed
        )
    }

    /**
     * Subdivides the cubic Bezier segment after [index] at t = 0.5 using De Casteljau's algorithm
     * so inserting a new vector node preserves the existing curve geometry.
     */
    fun splitSegmentAfter(index: Int): Int? {
        if (knots.size < 2 || index !in knots.indices) return null
        val nextIndex = if (index < knots.lastIndex) index + 1 else if (isClosed) 0 else return null
        val a = knots[index]
        val b = knots[nextIndex]

        fun mid(p1: PointF, p2: PointF): PointF = PointF((p1.x + p2.x) * 0.5f, (p1.y + p2.y) * 0.5f)

        val p01 = mid(a.point, a.handleOut)
        val p12 = mid(a.handleOut, b.handleIn)
        val p23 = mid(b.handleIn, b.point)
        val p012 = mid(p01, p12)
        val p123 = mid(p12, p23)
        val splitPt = mid(p012, p123)

        a.handleOut = p01
        b.handleIn = p23
        val newKnot = BezierKnot(
            point = splitPt,
            handleIn = p012,
            handleOut = p123,
            isCorner = false
        )
        val insertIndex = index + 1
        knots.add(insertIndex, newKnot)
        return insertIndex
    }

    fun toAndroidPath(offsetX: Float = 0f, offsetY: Float = 0f, scale: Float = 1f): Path {
        val path = Path()
        if (knots.isEmpty()) return path

        val first = knots.first()
        path.moveTo((first.point.x + offsetX) * scale, (first.point.y + offsetY) * scale)

        for (i in 1 until knots.size) {
            val prev = knots[i - 1]
            val curr = knots[i]
            path.cubicTo(
                (prev.handleOut.x + offsetX) * scale, (prev.handleOut.y + offsetY) * scale,
                (curr.handleIn.x + offsetX) * scale, (curr.handleIn.y + offsetY) * scale,
                (curr.point.x + offsetX) * scale, (curr.point.y + offsetY) * scale
            )
        }

        if (isClosed && knots.size > 1) {
            val last = knots.last()
            path.cubicTo(
                (last.handleOut.x + offsetX) * scale, (last.handleOut.y + offsetY) * scale,
                (first.handleIn.x + offsetX) * scale, (first.handleIn.y + offsetY) * scale,
                (first.point.x + offsetX) * scale, (first.point.y + offsetY) * scale
            )
            path.close()
        }

        return path
    }

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("closed", isClosed)
        val arr = JSONArray()
        for (k in knots) {
            val kObj = JSONObject()
            kObj.put("px", k.point.x.toDouble())
            kObj.put("py", k.point.y.toDouble())
            kObj.put("hInX", k.handleIn.x.toDouble())
            kObj.put("hInY", k.handleIn.y.toDouble())
            kObj.put("hOutX", k.handleOut.x.toDouble())
            kObj.put("hOutY", k.handleOut.y.toDouble())
            kObj.put("corner", k.isCorner)
            arr.put(kObj)
        }
        obj.put("knots", arr)
        return obj.toString()
    }

    companion object {
        fun fromJson(jsonStr: String): BezierPath {
            val path = BezierPath()
            if (jsonStr.isBlank()) return path
            try {
                val obj = JSONObject(jsonStr)
                path.isClosed = obj.optBoolean("closed", false)
                val arr = obj.optJSONArray("knots")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val kObj = arr.getJSONObject(i)
                        val px = kObj.optDouble("px", 0.0).toFloat()
                        val py = kObj.optDouble("py", 0.0).toFloat()
                        val hInX = kObj.optDouble("hInX", px.toDouble()).toFloat()
                        val hInY = kObj.optDouble("hInY", py.toDouble()).toFloat()
                        val hOutX = kObj.optDouble("hOutX", px.toDouble()).toFloat()
                        val hOutY = kObj.optDouble("hOutY", py.toDouble()).toFloat()
                        val corner = kObj.optBoolean("corner", false)
                        path.knots.add(BezierKnot(PointF(px, py), PointF(hInX, hInY), PointF(hOutX, hOutY), corner))
                    }
                }
            } catch (e: Exception) {
                Log.e("BezierPath", "Failed parsing bezier path JSON", e)
            }
            return path
        }

        fun createDefaultPath(): BezierPath {
            val path = BezierPath(isClosed = true)
            path.addKnot(PointF(0f, -120f), PointF(-66f, -120f), PointF(66f, -120f))
            path.addKnot(PointF(120f, 0f), PointF(120f, -66f), PointF(120f, 66f))
            path.addKnot(PointF(0f, 120f), PointF(66f, 120f), PointF(-66f, 120f))
            path.addKnot(PointF(-120f, 0f), PointF(-120f, 66f), PointF(-120f, -66f))
            return path
        }

        fun createPreset(presetId: String): BezierPath {
            return when (presetId) {
                "heart" -> BezierPath(isClosed = true).apply {
                    addKnot(PointF(0f, -60f), PointF(-40f, -140f), PointF(40f, -140f), isCorner = true)
                    addKnot(PointF(130f, -45f), PointF(120f, -135f), PointF(135f, 35f), isCorner = false)
                    addKnot(PointF(0f, 130f), PointF(50f, 95f), PointF(-50f, 95f), isCorner = true)
                    addKnot(PointF(-130f, -45f), PointF(-135f, 35f), PointF(-120f, -135f), isCorner = false)
                }
                "wave" -> BezierPath(isClosed = false).apply {
                    addKnot(PointF(-160f, 0f), PointF(-200f, 0f), PointF(-110f, -95f))
                    addKnot(PointF(-50f, 0f), PointF(-85f, 0f), PointF(-15f, 0f))
                    addKnot(PointF(50f, 0f), PointF(15f, 95f), PointF(85f, -95f))
                    addKnot(PointF(160f, 0f), PointF(110f, 95f), PointF(200f, 0f))
                }
                "arrow" -> BezierPath(isClosed = true).apply {
                    val pts = listOf(
                        PointF(-140f, -40f),
                        PointF(20f, -40f),
                        PointF(20f, -100f),
                        PointF(150f, 0f),
                        PointF(20f, 100f),
                        PointF(20f, 40f),
                        PointF(-140f, 40f)
                    )
                    pts.forEach { p -> addKnot(p, PointF(p.x, p.y), PointF(p.x, p.y), isCorner = true) }
                }
                "blob" -> BezierPath(isClosed = true).apply {
                    val count = 6
                    for (i in 0 until count) {
                        val a = (i * 2.0 * PI / count) - PI / 2.0
                        val r = if (i % 2 == 0) 130f else 95f
                        val px = (r * cos(a)).toFloat()
                        val py = (r * sin(a)).toFloat()
                        val tx = (-sin(a) * 48.0).toFloat()
                        val ty = (cos(a) * 48.0).toFloat()
                        addKnot(PointF(px, py), PointF(px - tx, py - ty), PointF(px + tx, py + ty))
                    }
                }
                "blank" -> BezierPath(isClosed = false)
                else -> createDefaultPath()
            }
        }

        private fun lerpPoint(a: PointF, b: PointF, t: Float): PointF {
            return PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }

        /**
         * Returns a copy of this path subdivided cleanly via De Casteljau midpoint splits
         * until it has [targetCount] knots so mismatched vector keyframes morph smoothly.
         */
        fun resampleToKnotCount(source: BezierPath, targetCount: Int): BezierPath {
            val copy = source.deepCopy()
            if (copy.knots.isEmpty() || copy.knots.size >= targetCount) return copy
            if (copy.knots.size == 1) {
                while (copy.knots.size < targetCount) {
                    val k = copy.knots.first()
                    copy.knots.add(
                        BezierKnot(
                            PointF(k.point.x, k.point.y),
                            PointF(k.handleIn.x, k.handleIn.y),
                            PointF(k.handleOut.x, k.handleOut.y),
                            k.isCorner
                        )
                    )
                }
                return copy
            }
            while (copy.knots.size < targetCount) {
                val segCount = if (copy.isClosed) copy.knots.size else copy.knots.size - 1
                var bestIdx = 0
                var bestLen = -1f
                for (i in 0 until segCount) {
                    val next = (i + 1) % copy.knots.size
                    val dx = copy.knots[next].point.x - copy.knots[i].point.x
                    val dy = copy.knots[next].point.y - copy.knots[i].point.y
                    val dist = dx * dx + dy * dy
                    if (dist > bestLen) {
                        bestLen = dist
                        bestIdx = i
                    }
                }
                if (copy.splitSegmentAfter(bestIdx) == null) break
            }
            return copy
        }

        fun interpolate(from: BezierPath, to: BezierPath, t: Float): BezierPath {
            val clamped = t.coerceIn(0f, 1f)
            if (from.knots.isEmpty()) return to.deepCopy()
            if (to.knots.isEmpty()) return from.deepCopy()
            if (clamped <= 0.0001f) return from.deepCopy()
            if (clamped >= 0.9999f) return to.deepCopy()

            val targetCount = maxOf(from.knots.size, to.knots.size)
            val a = if (from.knots.size < targetCount) resampleToKnotCount(from, targetCount) else from
            val b = if (to.knots.size < targetCount) resampleToKnotCount(to, targetCount) else to
            val count = minOf(a.knots.size, b.knots.size)

            val outKnots = ArrayList<BezierKnot>(count)
            for (i in 0 until count) {
                val ka = a.knots[i]
                val kb = b.knots[i]
                outKnots.add(
                    BezierKnot(
                        point = lerpPoint(ka.point, kb.point, clamped),
                        handleIn = lerpPoint(ka.handleIn, kb.handleIn, clamped),
                        handleOut = lerpPoint(ka.handleOut, kb.handleOut, clamped),
                        isCorner = if (clamped < 0.5f) ka.isCorner else kb.isCorner
                    )
                )
            }
            return BezierPath(
                knots = outKnots,
                isClosed = if (clamped < 0.5f) a.isClosed else b.isClosed
            )
        }

        fun evaluateKeyframes(
            keyframes: List<com.dylnezx.matcha.animator.data.model.Keyframe<String>>,
            fallbackData: String,
            timeMs: Long
        ): BezierPath {
            if (keyframes.isEmpty()) {
                return if (fallbackData.isNotBlank()) fromJson(fallbackData) else createDefaultPath()
            }
            val evaluatedJson = com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluate(
                keyframes = keyframes,
                timeMs = timeMs
            ) { aJson, bJson, easedT ->
                val pathA = if (aJson.isNotBlank()) fromJson(aJson) else createDefaultPath()
                val pathB = if (bJson.isNotBlank()) fromJson(bJson) else createDefaultPath()
                interpolate(pathA, pathB, easedT).toJson()
            }
            return if (evaluatedJson.isNotBlank()) fromJson(evaluatedJson) else createDefaultPath()
        }

        fun evaluateKeyframesToJson(
            keyframes: List<com.dylnezx.matcha.animator.data.model.Keyframe<String>>,
            fallbackData: String,
            timeMs: Long
        ): String {
            if (keyframes.isEmpty()) return fallbackData
            return evaluateKeyframes(keyframes, fallbackData, timeMs).toJson()
        }

        fun updateOrInsertKeyframe(
            keyframes: List<com.dylnezx.matcha.animator.data.model.Keyframe<String>>,
            timeMs: Long,
            value: String,
            toleranceMs: Long = 75L
        ): List<com.dylnezx.matcha.animator.data.model.Keyframe<String>> {
            val result = keyframes.toMutableList()
            val idx = result.indexOfFirst { kotlin.math.abs(it.timeMs - timeMs) <= toleranceMs }
            if (idx >= 0) {
                result[idx] = result[idx].copy(value = value)
            } else {
                result.add(
                    com.dylnezx.matcha.animator.data.model.Keyframe(
                        timeMs = timeMs.coerceAtLeast(0L),
                        value = value,
                        curve = com.dylnezx.matcha.animator.data.model.SpeedCurve(
                            com.dylnezx.matcha.animator.data.model.SpeedCurve.Type.LINEAR
                        )
                    )
                )
            }
            return result.sortedBy { it.timeMs }
        }

        fun toggleKeyframe(
            keyframes: List<com.dylnezx.matcha.animator.data.model.Keyframe<String>>,
            timeMs: Long,
            currentPathJson: String,
            baselinePathJson: String,
            toleranceMs: Long = 75L
        ): List<com.dylnezx.matcha.animator.data.model.Keyframe<String>> {
            val safeTime = timeMs.coerceAtLeast(0L)
            if (keyframes.isEmpty()) {
                val base = baselinePathJson.ifBlank { currentPathJson }
                return if (safeTime <= toleranceMs) {
                    listOf(
                        com.dylnezx.matcha.animator.data.model.Keyframe(0L, base),
                        com.dylnezx.matcha.animator.data.model.Keyframe(500L, currentPathJson)
                    )
                } else {
                    listOf(
                        com.dylnezx.matcha.animator.data.model.Keyframe(0L, base),
                        com.dylnezx.matcha.animator.data.model.Keyframe(safeTime, currentPathJson)
                    )
                }
            }
            val hasNear = keyframes.any { kotlin.math.abs(it.timeMs - safeTime) <= toleranceMs }
            return if (hasNear) {
                keyframes.filterNot { kotlin.math.abs(it.timeMs - safeTime) <= toleranceMs }
            } else {
                updateOrInsertKeyframe(keyframes, safeTime, currentPathJson, toleranceMs)
            }
        }

        fun updateKeyframeCurve(
            keyframes: List<com.dylnezx.matcha.animator.data.model.Keyframe<String>>,
            targetTimeMs: Long,
            curve: com.dylnezx.matcha.animator.data.model.SpeedCurve
        ): List<com.dylnezx.matcha.animator.data.model.Keyframe<String>> {
            return keyframes.map { kf ->
                if (kf.timeMs == targetTimeMs) kf.copy(curve = curve) else kf
            }
        }

        fun deleteKeyframe(
            keyframes: List<com.dylnezx.matcha.animator.data.model.Keyframe<String>>,
            targetTimeMs: Long
        ): List<com.dylnezx.matcha.animator.data.model.Keyframe<String>> {
            return keyframes.filterNot { it.timeMs == targetTimeMs }
        }
    }
}
