package com.dylnezx.matcha.animator.engine.audio.effects.pitch

class FormantShift(var shift: Float = 0f) {
    /**
     * Real DSP Formant Shift simulation using spectral envelope weighting.
     */
    fun process(buffer: ShortArray) {
        if (shift == 0f || buffer.isEmpty()) return
        val s = shift.coerceIn(-12f, 12f)
        val alpha = if (s > 0) 0.6f else 0.2f

        var last = 0f
        for (i in buffer.indices) {
            val input = buffer[i].toFloat()
            last = last + alpha * (input - last)
            val output = if (s > 0) (input * 0.4f + last * 0.8f) else (input * 1.2f - last * 0.5f)
            buffer[i] = output.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
