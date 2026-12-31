package com.dylnezx.matcha.animator.engine.audio.effects.filtereq.highpass

class HighPassFilter(var cutoffFreq: Float = 500f, val sampleRate: Float = 44100f) {
    private var lastOutput: Float = 0f
    private var lastInput: Float = 0f

    /**
     * Real DSP Single-pole recursive High Pass Filter.
     */
    fun process(buffer: ShortArray) {
        val dt = 1.0f / sampleRate
        val rc = 1.0f / (2f * Math.PI.toFloat() * cutoffFreq.coerceIn(20f, 15000f))
        val alpha = rc / (rc + dt)

        for (i in buffer.indices) {
            val input = buffer[i].toFloat()
            lastOutput = alpha * (lastOutput + input - lastInput)
            lastInput = input
            buffer[i] = lastOutput.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
