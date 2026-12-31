package com.dylnezx.matcha.animator.engine.audio.effects.echoreverb

class PlateReverb(var decay: Float = 0.6f, var damping: Float = 0.2f, var mix: Float = 0.45f) {
    /**
     * Real DSP Plate Reverb with bright reflection characteristics.
     */
    fun process(buffer: ShortArray) {
        val delayTimes = intArrayOf(750, 960, 1320, 1680)
        val delayBuffers = Array(4) { FloatArray(2500) }
        val indices = IntArray(4)

        val d = decay.coerceIn(0.1f, 0.9f)
        val m = mix.coerceIn(0f, 1f)

        for (i in buffer.indices) {
            val input = buffer[i].toFloat() / Short.MAX_VALUE
            var reverbSum = 0f

            for (tap in 0 until 4) {
                val delayLen = delayTimes[tap]
                val readIdx = (indices[tap] - delayLen + delayBuffers[tap].size) % delayBuffers[tap].size
                val delayed = delayBuffers[tap][readIdx]
                reverbSum += delayed

                delayBuffers[tap][indices[tap]] = input + delayed * d
                indices[tap] = (indices[tap] + 1) % delayBuffers[tap].size
            }

            val wet = reverbSum * 0.25f
            val output = (input * (1f - m) + wet * m) * Short.MAX_VALUE
            buffer[i] = output.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
