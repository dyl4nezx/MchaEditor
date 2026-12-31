package com.dylnezx.matcha.animator.engine.timeline

import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.SpeedCurve
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

object KeyframeInterpolator {

    fun <T> evaluate(keyframes: List<Keyframe<T>>, timeMs: Long, lerp: (T, T, Float) -> T): T {
        if (keyframes.isEmpty()) {
            throw IllegalArgumentException("Keyframe list cannot be empty")
        }
        if (keyframes.size == 1) {
            return keyframes.first().value
        }

        val sorted = keyframes.sortedBy { it.timeMs }
        if (timeMs <= sorted.first().timeMs) {
            return sorted.first().value
        }
        if (timeMs >= sorted.last().timeMs) {
            return sorted.last().value
        }

        // Find surrounding keyframes
        for (i in 0 until sorted.size - 1) {
            val k0 = sorted[i]
            val k1 = sorted[i + 1]
            if (timeMs in k0.timeMs..k1.timeMs) {
                val duration = (k1.timeMs - k0.timeMs).toFloat().coerceAtLeast(1f)
                val linearT = ((timeMs - k0.timeMs).toFloat() / duration).coerceIn(0f, 1f)
                val easedT = evaluateCurve(k0.curve, linearT)
                return lerp(k0.value, k1.value, easedT)
            }
        }
        return sorted.last().value
    }

    fun evaluateFloat(keyframes: List<Keyframe<Float>>, timeMs: Long, defaultValue: Float = 0f): Float {
        if (keyframes.isEmpty()) return defaultValue
        return evaluate(keyframes, timeMs) { a, b, t -> a + (b - a) * t }
    }

    fun evaluateCurve(curve: SpeedCurve, t: Float): Float {
        val clampedT = t.coerceIn(0f, 1f)
        if (clampedT <= 0f) return 0f
        if (clampedT >= 1f) return 1f

        return when (curve.type) {
            SpeedCurve.Type.LINEAR -> clampedT
            SpeedCurve.Type.EASE_IN -> clampedT * clampedT
            SpeedCurve.Type.EASE_OUT -> clampedT * (2f - clampedT)
            SpeedCurve.Type.EASE_IN_OUT -> {
                if (clampedT < 0.5f) {
                    2f * clampedT * clampedT
                } else {
                    -1f + (4f - 2f * clampedT) * clampedT
                }
            }
            SpeedCurve.Type.ELASTIC -> {
                val bounciness = (if (curve.param1 > 0f) curve.param1 else 1.0f).coerceIn(0.25f, 2.5f)
                val oscillations = (if (curve.param2 > 0f) curve.param2 else 3.0f).coerceIn(1.0f, 8.0f)
                val damping = 4.5f / bounciness
                val envelope = exp((-damping * clampedT).toDouble()).toFloat()
                val oscillation = cos(oscillations * 2.0 * PI * clampedT).toFloat()
                1f - (1f - clampedT) * envelope * oscillation
            }
            SpeedCurve.Type.WAVE -> {
                val amplitude = (if (curve.param1 > 0f) curve.param1 else 0.30f).coerceIn(0.05f, 0.8f)
                val cycles = (if (curve.param2 > 0f) curve.param2 else 3.0f).coerceIn(1.0f, 10.0f)
                val wave = sin(clampedT * cycles * 2.0 * PI).toFloat()
                val endpointFade = sin(clampedT * PI).toFloat()
                clampedT + amplitude * wave * endpointFade
            }
            SpeedCurve.Type.STEPS -> {
                val stepCount = (if (curve.param1 >= 2f) curve.param1.roundToInt() else 4).coerceIn(2, 24)
                val stepIndex = floor(clampedT * stepCount).toInt().coerceIn(0, stepCount - 1)
                stepIndex.toFloat() / (stepCount - 1).toFloat()
            }
            SpeedCurve.Type.CUSTOM -> {
                evaluateCubicBezier(clampedT, curve.cp1x.coerceIn(0f, 1f), curve.cp1y, curve.cp2x.coerceIn(0f, 1f), curve.cp2y)
            }
        }
    }

    /**
     * Solves B_x(u) = t for u in [0, 1] using Newton-Raphson with bisection fallback,
     * then returns B_y(u) (supporting overshoot outside [0, 1]).
     */
    private fun evaluateCubicBezier(t: Float, cp1x: Float, cp1y: Float, cp2x: Float, cp2y: Float): Float {
        var u = t
        var lo = 0f
        var hi = 1f
        for (iter in 0 until 14) {
            val x = cubicBezierComponent(u, cp1x, cp2x)
            val err = x - t
            if (abs(err) < 1e-5f) break
            if (err < 0f) lo = u else hi = u
            val dx = cubicBezierDerivative(u, cp1x, cp2x)
            val nextU = if (abs(dx) > 1e-5f) u - err / dx else (lo + hi) * 0.5f
            u = if (nextU in lo..hi) nextU else (lo + hi) * 0.5f
        }
        return cubicBezierComponent(u, cp1y, cp2y)
    }

    private fun cubicBezierComponent(u: Float, c1: Float, c2: Float): Float {
        val inv = 1f - u
        return 3f * inv * inv * u * c1 + 3f * inv * u * u * c2 + u * u * u
    }

    private fun cubicBezierDerivative(u: Float, c1: Float, c2: Float): Float {
        val inv = 1f - u
        return 3f * inv * inv * c1 + 6f * inv * u * (c2 - c1) + 3f * u * u * (1f - c2)
    }
}
