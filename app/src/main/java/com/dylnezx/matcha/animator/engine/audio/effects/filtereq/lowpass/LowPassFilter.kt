package com.dylnezx.matcha.animator.engine.audio.effects.filtereq.lowpass

class LowPassFilter(var cutoffFreq: Float = 1000f, val sampleRate: Float = 44100f) {
    private var lastSample: Float = 0f
    
    /**
     * Real DSP Single-pole recursive Low Pass Filter implementation.
     */
    fun process(buffer: ShortArray) {
        val dt = 1.0f / sampleRate
        val rc = 1.0f / (2f * Math.PI.toFloat() * cutoffFreq)
        val alpha = dt / (rc + dt)
        
        for (i in buffer.indices) {
            val input = buffer[i].toFloat()
            lastSample = lastSample + alpha * (input - lastSample)
            buffer[i] = lastSample.toInt().toShort()
        }
    }
}
