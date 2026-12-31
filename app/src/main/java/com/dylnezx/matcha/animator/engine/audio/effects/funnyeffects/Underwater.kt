package com.dylnezx.matcha.animator.engine.audio.effects.funnyeffects

import kotlin.math.sin

class Underwater(var lowCut: Float = 100f, var highCut: Float = 650f, var resonance: Float = 1.5f, val sampleRate: Float = 44100f) {
    /**
     * Real DSP Underwater effect: muffled low-pass filtering with slow underwater bubbling resonance modulation.
     */
    fun process(buffer: ShortArray) {
        val dt = 1.0f / sampleRate
        var lastLowPass = 0f

        for (i in buffer.indices) {
            val t = i.toFloat() / sampleRate
            // Gently modulate the cutoff frequency to create water movement effect
            val modCutoff = highCut + 120f * sin(2.0 * Math.PI * 0.8 * t).toFloat()
            val rc = 1.0f / (2f * Math.PI.toFloat() * modCutoff.coerceIn(150f, 1500f))
            val alpha = dt / (rc + dt)

            val input = buffer[i].toFloat()
            lastLowPass = lastLowPass + alpha * (input - lastLowPass)
            buffer[i] = lastLowPass.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
