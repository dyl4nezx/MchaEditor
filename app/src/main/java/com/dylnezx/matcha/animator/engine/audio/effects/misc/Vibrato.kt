package com.dylnezx.matcha.animator.engine.audio.effects.misc

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Vibrato: True pitch modulation and tape flutter with BPM-synced LFO rate,
 * selectable waveforms (Sine, Triangle, Square, Sawtooth), LFO amount slider,
 * feedback slider, pitch range slider in semitones, and dry/wet mix.
 */
class Vibrato(
    val lfoRateHz: Float = 5.0f,
    val rateDivision: Int = 3, // 0=1/1, 1=1/2, 2=1/4, 3=1/8, 4=1/16, 5=1/32
    val syncBpm: Boolean = true,
    val lfoShape: Int = 0, // 0=Sine, 1=Triangle, 2=Square, 3=Sawtooth
    val lfoAmount: Float = 0.65f, // 0..1
    val feedback: Float = 0.20f, // 0..0.90 (tape flutter resonance)
    val pitchRangeSemitones: Float = 1.0f, // 0.1..3.0 semitones (pitch range slider)
    val mix: Float = 1.0f, // 0..1 (1.0 = 100% wet true pitch vibrato)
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
                0 -> beatSec * 4f // 1/1 Whole note
                1 -> beatSec * 2f // 1/2 note
                2 -> beatSec      // 1/4 note
                3 -> beatSec / 2f // 1/8 note
                4 -> beatSec / 4f // 1/16 note
                5 -> beatSec / 8f // 1/32 note
                else -> beatSec / 2f
            }
            1f / periodSec.coerceAtLeast(0.01f)
        } else {
            lfoRateHz.coerceIn(0.1f, 25f)
        }

        // Pitch shift formula: delay variation dD/dt gives Doppler pitch ratio.
        // For a semitone swing s: ratio = 2^(s/12)
        // Required peak delay swing in seconds is roughly (ratio - 1) / (2 * pi * rate)
        val semitones = (pitchRangeSemitones.coerceIn(0.1f, 3.0f) * lfoAmount.coerceIn(0f, 1f))
        val maxPitchRatio = 2f.pow(semitones / 12f)
        val swingSeconds = ((maxPitchRatio - 1f) / (2f * PI.toFloat() * rateHz)).coerceIn(0.0005f, 0.025f)
        val baseDelaySeconds = swingSeconds + 0.003f // Ensures delay > 0 always

        val maxDelaySamples = ((baseDelaySeconds + swingSeconds + 0.005f) * sr).toInt().coerceAtLeast(128)
        val delayLines = Array(ch) { FloatArray(maxDelaySamples) }
        val writeIndices = IntArray(ch)

        val safeFb = feedback.coerceIn(0f, 0.90f)
        val safeMix = mix.coerceIn(0f, 1f)

        for (frame in 0 until totalFrames) {
            val absFrame = frameOffset + frame
            val phase = ((absFrame.toDouble() * rateHz / sr) % 1.0).toFloat()

            val lfoValue = when (lfoShape) {
                1 -> if (phase < 0.5f) 2f * phase else 2f * (1f - phase) // Triangle
                2 -> if (phase < 0.5f) 1f else 0f // Square
                3 -> phase // Sawtooth
                else -> 0.5f + 0.5f * sin(2.0 * PI * phase).toFloat() // Sine
            }

            val currentDelaySec = baseDelaySeconds + swingSeconds * (lfoValue * 2f - 1f)
            val delaySamples = (currentDelaySec * sr).coerceIn(1f, (maxDelaySamples - 2).toFloat())

            for (c in 0 until ch) {
                val dLine = delayLines[c]
                var wIdx = writeIndices[c]
                val idx = frame * ch + c
                val dry = buffer[idx].toFloat() / 32768f

                // Read position with linear interpolation
                val readPos = (wIdx - delaySamples + maxDelaySamples) % maxDelaySamples
                val r0 = readPos.toInt() % maxDelaySamples
                val r1 = (r0 + 1) % maxDelaySamples
                val frac = readPos - readPos.toInt()
                val vibratoSample = dLine[r0] * (1f - frac) + dLine[r1] * frac

                // Tape flutter feedback write
                val toWrite = tanh((dry + vibratoSample * safeFb).toDouble()).toFloat()
                dLine[wIdx] = toWrite
                writeIndices[c] = (wIdx + 1) % maxDelaySamples

                // Mix dry and wet (default mix = 1.0 for true pitch vibrato)
                val out = dry * (1f - safeMix) + vibratoSample * safeMix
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
            0 -> "1/1 Whole"
            1 -> "1/2 Note"
            2 -> "1/4 Note"
            3 -> "1/8 Note"
            4 -> "1/16 Note"
            5 -> "1/32 Note"
            else -> "1/8 Note"
        }
    }
}
