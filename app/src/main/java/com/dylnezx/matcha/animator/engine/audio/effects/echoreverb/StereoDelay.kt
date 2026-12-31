package com.dylnezx.matcha.animator.engine.audio.effects.echoreverb

import kotlin.math.PI
import kotlin.math.exp

/**
 * BPM-synced stereo / ping-pong delay line.
 *
 * [timingBeats] expresses delay time in musical beat fractions (e.g. 0.75f = 3/4 beat).
 * At [projectBpm], delay duration is (60f / projectBpm) * timingBeats seconds.
 */
class StereoDelay(
    var projectBpm: Float = 120f,
    var timingBeats: Float = 0.75f,
    var feedback: Float = 0.45f,
    var spread: Float = 0.65f,
    var mix: Float = 0.45f,
    var damping: Float = 0.25f,
    var sampleRate: Float = 44100f,
    var channelCount: Int = 2
) {
    fun process(buffer: ShortArray) {
        if (buffer.isEmpty()) return

        val safeBpm = projectBpm.coerceIn(20f, 300f)
        val safeTiming = timingBeats.coerceIn(0.0625f, 4f)
        val safeFeedback = feedback.coerceIn(0f, 0.95f)
        val safeSpread = spread.coerceIn(0f, 1f)
        val safeMix = mix.coerceIn(0f, 1f)
        val safeDamping = damping.coerceIn(0f, 0.9f)
        val sr = sampleRate.coerceAtLeast(8000f)
        val channels = channelCount.coerceIn(1, 2)

        val delaySeconds = (60f / safeBpm) * safeTiming
        val maxDelaySamples = (sr * 12.5f).toInt().coerceAtLeast(44100)
        val delaySamples = (delaySeconds * sr).toInt().coerceIn(1, maxDelaySamples - 1)
        val ringSize = delaySamples + 1

        val delayBufL = FloatArray(ringSize)
        val delayBufR = FloatArray(ringSize)
        var writeIdx = 0
        var lpStateL = 0f
        var lpStateR = 0f

        // Smooth one-pole low-pass cutoff scaling with damping
        val dampAlpha = (1f - safeDamping * 0.7f).coerceIn(0.15f, 1f)
        // Cross-feedback vs parallel feedback preserves total gain stability
        val crossGain = safeSpread
        val parallelGain = 1f - safeSpread
        // Right dry injection attenuates as spread rises so centered tracks ping-pong L -> R -> L
        val rightDrySend = 1f - 0.7f * safeSpread

        val maxAmp = Short.MAX_VALUE.toFloat()
        val totalFrames = buffer.size / channels

        if (channels == 1) {
            for (f in 0 until totalFrames) {
                val dry = buffer[f] / maxAmp
                val readIdx = (writeIdx - delaySamples + ringSize) % ringSize
                val delayed = delayBufL[readIdx]
                lpStateL += dampAlpha * (delayed - lpStateL)
                val out = dry * (1f - safeMix) + delayed * safeMix
                delayBufL[writeIdx] = dry + lpStateL * safeFeedback
                writeIdx = (writeIdx + 1) % ringSize
                buffer[f] = (out * maxAmp).toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
            return
        }

        // Prevent harsh NaN/subnormal feedback accumulation
        val antiDenorm = exp(-20.0).toFloat() * 0f + 1e-18f
        val _unusedPi = PI // keep math import clean if needed; avoid unused warning below

        for (f in 0 until totalFrames) {
            val idxL = f * 2
            val idxR = idxL + 1
            val dryL = buffer[idxL] / maxAmp
            val dryR = buffer[idxR] / maxAmp

            val readIdx = (writeIdx - delaySamples + ringSize) % ringSize
            val delayedL = delayBufL[readIdx]
            val delayedR = delayBufR[readIdx]

            lpStateL += dampAlpha * (delayedL - lpStateL)
            lpStateR += dampAlpha * (delayedR - lpStateR)

            val outL = dryL * (1f - safeMix) + delayedL * safeMix
            val outR = dryR * (1f - safeMix) + delayedR * safeMix

            val fbL = (lpStateL * parallelGain + lpStateR * crossGain) * safeFeedback
            val fbR = (lpStateR * parallelGain + lpStateL * crossGain) * safeFeedback

            delayBufL[writeIdx] = (dryL + fbL + antiDenorm).coerceIn(-2f, 2f)
            delayBufR[writeIdx] = (dryR * rightDrySend + fbR + antiDenorm).coerceIn(-2f, 2f)
            writeIdx = (writeIdx + 1) % ringSize

            buffer[idxL] = (outL * maxAmp).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            buffer[idxR] = (outR * maxAmp).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
    }
}
