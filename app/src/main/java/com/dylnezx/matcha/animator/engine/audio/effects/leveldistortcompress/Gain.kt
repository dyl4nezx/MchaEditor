package com.dylnezx.matcha.animator.engine.audio.effects.leveldistortcompress

class Gain(var gainMultiplier: Float = 1.0f) {
    /**
     * Real DSP Gain implementation.
     * Operates on an interleaved 16-bit PCM short array.
     */
    fun process(buffer: ShortArray) {
        for (i in buffer.indices) {
            val sample = buffer[i] * gainMultiplier
            // Hard clip to 16-bit boundaries
            buffer[i] = sample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
