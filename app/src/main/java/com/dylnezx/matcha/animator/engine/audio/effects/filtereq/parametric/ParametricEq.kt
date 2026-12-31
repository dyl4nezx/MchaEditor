package com.dylnezx.matcha.animator.engine.audio.effects.filtereq.parametric

import kotlin.math.*

class ParametricEq(
    var frequency: Float = 1000f,
    var gainDb: Float = 6f,
    var q: Float = 1f,
    val sampleRate: Float = 44100f
) {
    /**
     * Real DSP Biquad Peaking EQ filter.
     */
    fun process(buffer: ShortArray) {
        val a = 10.0.pow((gainDb / 40.0).toDouble())
        val w0 = 2.0 * Math.PI * frequency.coerceIn(40f, 18000f) / sampleRate
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.1f, 10f))

        val b0 = 1.0 + alpha * a
        val b1 = -2.0 * cos(w0)
        val b2 = 1.0 - alpha * a
        val a0 = 1.0 + alpha / a
        val a1 = -2.0 * cos(w0)
        val a2 = 1.0 - alpha / a

        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0

        for (i in buffer.indices) {
            val x0 = buffer[i].toDouble()
            val y0 = (b0 / a0) * x0 + (b1 / a0) * x1 + (b2 / a0) * x2 - (a1 / a0) * y1 - (a2 / a0) * y2
            x2 = x1
            x1 = x0
            y2 = y1
            y1 = y0
            buffer[i] = y0.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
