package com.dylnezx.matcha.animator.engine.audio.effects.miscdistortions

class Bitcrush(var bits: Int = 8, var rateReduction: Int = 4) {
    /**
     * Real DSP Bitcrush and Downsample implementation.
     * bits: 1 to 16
     * rateReduction: hold sample for N frames
     */
    fun process(buffer: ShortArray) {
        val maxAmp = Short.MAX_VALUE.toFloat()
        val levels = (1 shl bits).toFloat()
        val step = 1.0f / levels
        
        var holdSample: Short = 0
        
        for (i in buffer.indices) {
            if (i % rateReduction == 0) {
                // Quantize
                var normalized = buffer[i] / maxAmp
                normalized = (Math.floor((normalized / step).toDouble()) * step).toFloat()
                holdSample = (normalized * maxAmp).toInt().toShort()
            }
            buffer[i] = holdSample
        }
    }
}
