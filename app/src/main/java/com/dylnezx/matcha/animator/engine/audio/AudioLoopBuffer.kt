package com.dylnezx.matcha.animator.engine.audio

/**
 * Fits single-cycle looping PCM buffers to exact bar-aligned cycle lengths so repeated
 * playback and offline exports never drift off the project beat grid.
 */
object AudioLoopBuffer {
    /**
     * Pads [pcm] with trailing silence (an empty gap) when shorter than [cycleDurationMs],
     * or cleanly trims excess overlap frames with a 2ms fade-out when slightly longer.
     */
    fun fitToCycleDuration(
        pcm: ShortArray,
        channelCount: Int,
        sampleRate: Int,
        cycleDurationMs: Long
    ): ShortArray {
        if (pcm.isEmpty() || sampleRate <= 0 || cycleDurationMs <= 0L) return pcm
        val ch = channelCount.coerceIn(1, 2)
        val srcFrames = pcm.size / ch
        val targetFrames = ((cycleDurationMs.toDouble() * sampleRate.toDouble()) / 1000.0)
            .toLong()
            .coerceAtLeast(1L)
            .toInt()
        if (srcFrames == targetFrames) return pcm
        val out = ShortArray(targetFrames * ch)
        val copyFrames = minOf(srcFrames, targetFrames)
        System.arraycopy(pcm, 0, out, 0, copyFrames * ch)
        if (srcFrames > targetFrames) {
            val fadeFrames = minOf((sampleRate * 2) / 1000, copyFrames / 4).coerceAtLeast(0)
            for (f in 0 until fadeFrames) {
                val gain = 1f - (f.toFloat() / fadeFrames.toFloat())
                val frameIdx = (copyFrames - fadeFrames + f) * ch
                for (c in 0 until ch) {
                    out[frameIdx + c] = (out[frameIdx + c] * gain).toInt().toShort()
                }
            }
        }
        return out
    }
}
