package com.dylnezx.matcha.animator.engine.audio.effects.funnyeffects

import kotlin.math.sin

class RobotVoice(var modFreq: Float = 50f, var depth: Float = 0.8f, val sampleRate: Float = 44100f) {
    /**
     * Real DSP Robot Voice: Ring modulation with sinusoidal carrier wave.
     */
    fun process(buffer: ShortArray) {
        val freq = modFreq.coerceIn(10f, 400f)
        val d = depth.coerceIn(0f, 1f)

        for (i in buffer.indices) {
            val t = i.toFloat() / sampleRate
            val carrier = (1f - d) + d * sin(2.0 * Math.PI * freq * t).toFloat()
            val sample = (buffer[i] * carrier).toInt()
            buffer[i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
