package com.dylnezx.matcha.animator.engine.audio.effects.filtereq.bandpass

class BandPassFilter(var centerFreq: Float = 1000f, var bandwidth: Float = 200f, val sampleRate: Float = 44100f) {
    /**
     * Real DSP Band Pass Filter using cascaded highpass and lowpass filters.
     */
    fun process(buffer: ShortArray) {
        val lowCut = (centerFreq - bandwidth / 2f).coerceAtLeast(30f)
        val highCut = (centerFreq + bandwidth / 2f).coerceAtLeast(lowCut + 20f)

        val dt = 1.0f / sampleRate
        val rcLow = 1.0f / (2f * Math.PI.toFloat() * lowCut)
        val alphaLow = rcLow / (rcLow + dt)

        val rcHigh = 1.0f / (2f * Math.PI.toFloat() * highCut)
        val alphaHigh = dt / (rcHigh + dt)

        var lastHighPass = 0f
        var lastIn = 0f
        var lastLowPass = 0f

        for (i in buffer.indices) {
            val input = buffer[i].toFloat()
            lastHighPass = alphaLow * (lastHighPass + input - lastIn)
            lastIn = input
            lastLowPass = lastLowPass + alphaHigh * (lastHighPass - lastLowPass)
            buffer[i] = lastLowPass.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
