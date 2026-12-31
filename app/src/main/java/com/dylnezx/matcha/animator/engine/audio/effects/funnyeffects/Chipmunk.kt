package com.dylnezx.matcha.animator.engine.audio.effects.funnyeffects

import kotlin.math.roundToInt

class Chipmunk(var pitch: Float = 1.5f) {
    /**
     * Real DSP Chipmunk effect: pitch shifting up by multiplier (1.2x to 2.0x).
     */
    fun process(buffer: ShortArray): ShortArray {
        if (pitch <= 0.1f || buffer.isEmpty()) return buffer
        val ratio = pitch.coerceIn(1.1f, 2.5f)
        val originalSize = buffer.size

        val temp = ShortArray(originalSize)
        for (i in 0 until originalSize) {
            val srcIndex = (i * ratio).toDouble()
            val index0 = srcIndex.toInt().coerceIn(0, buffer.size - 1)
            val index1 = (index0 + 1).coerceIn(0, buffer.size - 1)
            val frac = (srcIndex - index0).toFloat()
            val sample = (buffer[index0] * (1f - frac) + buffer[index1] * frac).roundToInt()
            temp[i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        for (i in buffer.indices) {
            buffer[i] = temp[i]
        }
        return buffer
    }
}
