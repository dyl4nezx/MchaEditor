package com.dylnezx.matcha.animator.engine.audio.effects.miscdistortions

import kotlin.math.sin

class Waveshaper(var amount: Float = 0.5f) {
    /**
     * Real DSP Waveshaper: Non-linear sinusoidal folding distortion.
     */
    fun process(buffer: ShortArray) {
        val k = 1f + amount.coerceIn(0f, 1f) * 4f
        for (i in buffer.indices) {
            val input = buffer[i].toFloat() / Short.MAX_VALUE
            val shaped = sin(input * k * Math.PI.toFloat() * 0.5f)
            val output = shaped * Short.MAX_VALUE
            buffer[i] = output.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
