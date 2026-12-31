package com.dylnezx.matcha.animator.engine.audio.effects.leveldistortcompress

import kotlin.math.abs

class NoiseGate(var thresholdDb: Float = -40f) {
    /**
     * Real DSP Noise Gate: silences audio below threshold.
     */
    fun process(buffer: ShortArray) {
        val threshLinear = Math.pow(10.0, (thresholdDb / 20.0)).toFloat() * Short.MAX_VALUE
        for (i in buffer.indices) {
            if (abs(buffer[i].toFloat()) < threshLinear) {
                buffer[i] = 0
            }
        }
    }
}
