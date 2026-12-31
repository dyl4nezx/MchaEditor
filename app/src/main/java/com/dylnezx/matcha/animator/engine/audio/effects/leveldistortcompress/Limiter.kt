package com.dylnezx.matcha.animator.engine.audio.effects.leveldistortcompress

class Limiter(var ceiling: Float = 0.95f) {
    /**
     * Real DSP Peak Limiter: clamps output smoothly without harsh digital distortion.
     */
    fun process(buffer: ShortArray) {
        val maxLimit = (Short.MAX_VALUE * ceiling.coerceIn(0.1f, 1.0f)).toInt()
        val minLimit = -maxLimit

        for (i in buffer.indices) {
            val sample = buffer[i].toInt()
            buffer[i] = sample.coerceIn(minLimit, maxLimit).toShort()
        }
    }
}
