package com.dylnezx.matcha.animator.engine.audio.effects.misc

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Flanger: True comb-filter jet sweep with BPM-synced LFO rate,
 * selectable waveforms (Sine, Triangle, Square, Sawtooth), LFO amount,
 * feedback slider, short delay slider (not echo), stereo phase offset, and dry/wet mix.
 */
class Flanger(
    val lfoRateHz: Float = 0.35f,
    val rateDivision: Int = 3, // 0=4/1, 1=2/1, 2=1/1, 3=1/2, 4=1/4, 5=1/8, 6=1/16
    val syncBpm: Boolean = true,
    val lfoShape: Int = 0, // 0=Sine, 1=Triangle, 2=Square, 3=Sawtooth
    val lfoAmount: Float = 0.75f, // 0..1
    val feedback: Float = 0.65f, // -0.95..0.95
    val delayMs: Float = 2.5f, // 0.2..15.0 ms (comb delay, not echo)
    val stereo: Float = 0.5f, // 0..1 (0 to 180 degree phase offset between L & R)
    val mix: Float = 0.5f, // 0..1
    val sampleRate: Float = 44100f,
    val channelCount: Int = 2
) {
    fun process(buffer: ShortArray, projectBpm: Float = 120f, frameOffset: Long = 0L) {
        if (buffer.isEmpty()) return
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val sr = sampleRate.coerceAtLeast(8000f)
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = buffer.size / ch

        val rateHz = if (syncBpm) {
            val beatSec = 60f / safeBpm
            val periodSec = when (rateDivision) {
                0 -> beatSec * 16f // 4/1 bars (16 beats)
                1 -> beatSec * 8f  // 2/1 bars (8 beats)
                2 -> beatSec * 4f  // 1/1 bar (4 beats)
                3 -> beatSec * 2f  // 1/2 note
                4 -> beatSec       // 1/4 note
                5 -> beatSec / 2f  // 1/8 note
                6 -> beatSec / 4f  // 1/16 note
                else -> beatSec * 2f
            }
            1f / periodSec.coerceAtLeast(0.01f)
        } else {
            lfoRateHz.coerceIn(0.05f, 20f)
        }

        val baseDelay = delayMs.coerceIn(0.2f, 15.0f)
        val maxSwing = (baseDelay * 0.85f * lfoAmount.coerceIn(0f, 1f)).coerceAtLeast(0.1f)
        val maxDelaySamples = (((baseDelay + maxSwing + 2f) * sr) / 1000f).toInt().coerceAtLeast(64)
        val delayLines = Array(ch) { FloatArray(maxDelaySamples) }
        val writeIndices = IntArray(ch)

        val safeFb = feedback.coerceIn(-0.95f, 0.95f)
        val safeMix = mix.coerceIn(0f, 1f)
        val stereoOffset = stereo.coerceIn(0f, 1f) * 0.5f // 0 to 180 degrees in phase fraction

        for (frame in 0 until totalFrames) {
            val absFrame = frameOffset + frame
            val basePhase = ((absFrame.toDouble() * rateHz / sr) % 1.0).toFloat()

            for (c in 0 until ch) {
                val chanPhase = if (c == 1 && ch > 1) {
                    (basePhase + stereoOffset) % 1f
                } else {
                    basePhase
                }

                val lfoValue = when (lfoShape) {
                    1 -> if (chanPhase < 0.5f) 2f * chanPhase else 2f * (1f - chanPhase) // Triangle
                    2 -> if (chanPhase < 0.5f) 1f else 0f // Square
                    3 -> chanPhase // Sawtooth
                    else -> 0.5f + 0.5f * sin(2.0 * PI * chanPhase).toFloat() // Sine
                }

                val currentDelayMs = baseDelay + maxSwing * (lfoValue * 2f - 1f)
                val delaySamples = (currentDelayMs * sr / 1000f).coerceIn(1f, (maxDelaySamples - 2).toFloat())

                val dLine = delayLines[c]
                var wIdx = writeIndices[c]
                val idx = frame * ch + c
                val dry = buffer[idx].toFloat() / 32768f

                // Read position with linear interpolation
                val readPos = (wIdx - delaySamples + maxDelaySamples) % maxDelaySamples
                val r0 = readPos.toInt() % maxDelaySamples
                val r1 = (r0 + 1) % maxDelaySamples
                val frac = readPos - readPos.toInt()
                val delayedSample = dLine[r0] * (1f - frac) + dLine[r1] * frac

                // Feedback comb-filter write with soft-limiting tanh saturation
                val toWrite = tanh((dry + delayedSample * safeFb).toDouble()).toFloat()
                dLine[wIdx] = toWrite
                writeIndices[c] = (wIdx + 1) % maxDelaySamples

                // Mix dry and wet
                val out = dry * (1f - safeMix) + delayedSample * safeMix
                buffer[idx] = (out * 32767f).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
        }
    }

    companion object {
        fun getLfoShapeName(shape: Int): String = when (shape) {
            0 -> "Sine"
            1 -> "Triangle"
            2 -> "Square"
            3 -> "Sawtooth"
            else -> "Sine"
        }

        fun getDivisionLabel(div: Int): String = when (div) {
            0 -> "4/1 Bars"
            1 -> "2/1 Bars"
            2 -> "1/1 Bar"
            3 -> "1/2 Note"
            4 -> "1/4 Note"
            5 -> "1/8 Note"
            6 -> "1/16 Note"
            else -> "1/2 Note"
        }
    }
}
