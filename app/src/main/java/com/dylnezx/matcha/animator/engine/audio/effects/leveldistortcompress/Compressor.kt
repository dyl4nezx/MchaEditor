package com.dylnezx.matcha.animator.engine.audio.effects.leveldistortcompress

import kotlin.math.abs

class Compressor(
    var thresholdDb: Float = -12f,
    var ratio: Float = 4f,
    var attackMs: Float = 20f,
    var releaseMs: Float = 100f
) {
    /**
     * Real DSP Dynamic Range Compressor.
     */
    fun process(buffer: ShortArray) {
        val threshLinear = Math.pow(10.0, (thresholdDb / 20.0)).toFloat() * Short.MAX_VALUE
        val invRatio = 1f / ratio.coerceAtLeast(1f)

        for (i in buffer.indices) {
            val sample = buffer[i].toFloat()
            val absSample = abs(sample)

            if (absSample > threshLinear) {
                val excess = absSample - threshLinear
                val compressedAbs = threshLinear + excess * invRatio
                val sign = if (sample >= 0) 1f else -1f
                buffer[i] = (compressedAbs * sign).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }
}
