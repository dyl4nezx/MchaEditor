package com.dylnezx.matcha.animator.engine.audio.effects.miscdistortions

import kotlin.math.tanh

class Overdrive(var drive: Float = 0.5f, var tone: Float = 0.5f) {
    /**
     * Real DSP Overdrive: Soft saturation using tanh with tone shaping filter.
     */
    fun process(buffer: ShortArray) {
        val gain = 1f + drive.coerceIn(0f, 1f) * 8f
        val toneAlpha = 0.3f + tone.coerceIn(0f, 1f) * 0.6f
        var lastTone = 0f

        for (i in buffer.indices) {
            val normalized = (buffer[i].toFloat() / Short.MAX_VALUE) * gain
            val saturated = tanh(normalized.toDouble()).toFloat()

            // Tone filter
            lastTone = lastTone + toneAlpha * (saturated - lastTone)
            val output = lastTone * Short.MAX_VALUE
            buffer[i] = output.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
