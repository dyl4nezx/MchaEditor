package com.dylnezx.matcha.animator.engine.audio.effects.funnyeffects

import kotlin.math.roundToInt

class DeepVoice(var pitch: Float = 0.7f) {
    /**
     * Real DSP Deep Voice effect: pitch shifting down by multiplier (0.5x to 0.85x).
     */
    fun process(buffer: ShortArray): ShortArray {
        if (pitch <= 0.1f || buffer.isEmpty()) return buffer
        val ratio = pitch.coerceIn(0.4f, 0.9f)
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
