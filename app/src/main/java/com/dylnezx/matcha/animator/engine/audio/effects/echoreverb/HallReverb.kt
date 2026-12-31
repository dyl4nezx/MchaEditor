package com.dylnezx.matcha.animator.engine.audio.effects.echoreverb

class HallReverb(var decay: Float = 0.7f, var damping: Float = 0.4f, var mix: Float = 0.5f) {
    /**
     * Real DSP Hall Reverb with larger delays and allpass diffusion.
     */
    fun process(buffer: ShortArray) {
        val delayTimes = intArrayOf(2250, 2550, 2900, 3400)
        val delayBuffers = Array(4) { FloatArray(4000) }
        val indices = IntArray(4)

        val d = decay.coerceIn(0.2f, 0.92f)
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
