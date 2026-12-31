package com.dylnezx.matcha.animator.engine.audio.effects.funnyeffects

class Telephone(var lowCut: Float = 300f, var highCut: Float = 3000f, val sampleRate: Float = 44100f) {
    /**
     * Real DSP Telephone effect: bandpass filter between lowCut and highCut with subtle harmonic saturation.
     */
    fun process(buffer: ShortArray) {
        val dt = 1.0f / sampleRate
        val rcLow = 1.0f / (2f * Math.PI.toFloat() * lowCut.coerceAtLeast(50f))
        val alphaLow = rcLow / (rcLow + dt)

        val rcHigh = 1.0f / (2f * Math.PI.toFloat() * highCut.coerceAtLeast(500f))
        val alphaHigh = dt / (rcHigh + dt)

        var lastHighPass = 0f
        var lastIn = 0f
        var lastLowPass = 0f

        for (i in buffer.indices) {
            val input = buffer[i].toFloat()

            // High pass stage (cut bass)
            lastHighPass = alphaLow * (lastHighPass + input - lastIn)
            lastIn = input

            // Low pass stage (cut extreme treble)
            lastLowPass = lastLowPass + alphaHigh * (lastHighPass - lastLowPass)

            // Mild compression & grit
            val scaled = (lastLowPass / Short.MAX_VALUE).coerceIn(-1f, 1f)
            val saturated = (scaled * 1.4f).coerceIn(-1f, 1f) * Short.MAX_VALUE

            buffer[i] = saturated.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
