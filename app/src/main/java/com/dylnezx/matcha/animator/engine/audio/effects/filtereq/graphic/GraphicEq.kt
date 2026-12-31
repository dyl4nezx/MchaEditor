package com.dylnezx.matcha.animator.engine.audio.effects.filtereq.graphic

import kotlin.math.roundToInt

class GraphicEq(
    var lowGainDb: Float = 0f,
    var midGainDb: Float = 0f,
    var highGainDb: Float = 0f,
    val sampleRate: Float = 44100f
) {
    /**
     * Real DSP 3-Band Graphic Equalizer (Low Shelf, Peaking Mid, High Shelf).
     */
    fun process(buffer: ShortArray) {
        val lowMult = Math.pow(10.0, (lowGainDb / 20.0)).toFloat()
        val midMult = Math.pow(10.0, (midGainDb / 20.0)).toFloat()
        val highMult = Math.pow(10.0, (highGainDb / 20.0)).toFloat()

        val dt = 1.0f / sampleRate
        val alphaLow = dt / (1.0f / (2f * Math.PI.toFloat() * 350f) + dt)
        val alphaHigh = dt / (1.0f / (2f * Math.PI.toFloat() * 3500f) + dt)

        var low = 0f
        var midHigh = 0f

        for (i in buffer.indices) {
            val input = buffer[i].toFloat()
            low += alphaLow * (input - low)
            midHigh += alphaHigh * (input - midHigh)

            val high = input - midHigh
            val mid = midHigh - low

            val output = (low * lowMult) + (mid * midMult) + (high * highMult)
            buffer[i] = output.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
