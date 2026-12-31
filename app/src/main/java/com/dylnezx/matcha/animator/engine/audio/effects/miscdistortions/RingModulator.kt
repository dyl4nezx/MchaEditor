package com.dylnezx.matcha.animator.engine.audio.effects.miscdistortions

import kotlin.math.sin

class RingModulator(var carrierFreq: Float = 440f, var mix: Float = 0.7f, val sampleRate: Float = 44100f) {
    /**
     * Real DSP Ring Modulator: multiplies audio by a sine carrier wave.
     */
    fun process(buffer: ShortArray) {
        val f = carrierFreq.coerceIn(20f, 3000f)
        val m = mix.coerceIn(0f, 1f)

        for (i in buffer.indices) {
            val t = i.toFloat() / sampleRate
            val carrier = sin(2.0 * Math.PI * f * t).toFloat()
            val input = buffer[i].toFloat()
            val modulated = input * carrier
            val output = (1f - m) * input + m * modulated
            buffer[i] = output.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
