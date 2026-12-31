package com.dylnezx.matcha.animator.engine.audio.effects.echoreverb

class Echo(var delaySamples: Int = 10000, var feedback: Float = 0.5f, var mix: Float = 0.5f) {
    private val delayBuffer = FloatArray(44100 * 2) // Max 2s delay at 44.1kHz
    private var writeIndex = 0

    fun process(buffer: ShortArray) {
        val maxAmp = Short.MAX_VALUE.toFloat()
        val numSamples = buffer.size

        for (i in 0 until numSamples) {
            val inputSample = buffer[i] / maxAmp
            
            // Read delayed sample
            val readIndex = (writeIndex - delaySamples + delayBuffer.size) % delayBuffer.size
            val delayedSample = delayBuffer[readIndex]
            
            // Calculate output
            val outputSample = inputSample * (1 - mix) + delayedSample * mix
            
            // Write to delay buffer
            delayBuffer[writeIndex] = inputSample + delayedSample * feedback
            writeIndex = (writeIndex + 1) % delayBuffer.size
            
            buffer[i] = (outputSample * maxAmp).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
