package com.dylnezx.matcha.animator.engine.audio.effects.misc

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Phaser: Multi-stage analog all-pass filter phaser with BPM-synced LFO rate,
 * selectable waveforms (Sine, Triangle, Square, Sawtooth), LFO amount,
 * resonance feedback slider, center frequency slider (not speed), stereo offset, and mix.
 */
class Phaser(
    val lfoRateHz: Float = 0.5f,
    val rateDivision: Int = 3, // 0=4/1, 1=2/1, 2=1/1, 3=1/2, 4=1/4, 5=1/8, 6=1/16
    val syncBpm: Boolean = true,
    val lfoShape: Int = 0, // 0=Sine, 1=Triangle, 2=Square, 3=Sawtooth
    val lfoAmount: Float = 0.70f, // 0..1
    val feedback: Float = 0.60f, // -0.95..0.95
    val centerFrequencyHz: Float = 1200f, // 100..6000 Hz (Center frequency slider, not speed!)
    val stereo: Float = 0.5f, // 0..1 (0 to 180 degree phase offset)
    val stages: Int = 6, // 6-stage all-pass cascade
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
                0 -> beatSec * 16f
                1 -> beatSec * 8f
                2 -> beatSec * 4f
                3 -> beatSec * 2f
                4 -> beatSec
                5 -> beatSec / 2f
                6 -> beatSec / 4f
                else -> beatSec * 2f
            }
            1f / periodSec.coerceAtLeast(0.01f)
        } else {
            lfoRateHz.coerceIn(0.05f, 20f)
        }

        val centerFreq = centerFrequencyHz.coerceIn(100f, 6000f)
        val depth = lfoAmount.coerceIn(0f, 1f)
        val safeFb = feedback.coerceIn(-0.95f, 0.95f)
        val safeMix = mix.coerceIn(0f, 1f)
        val stereoOffset = stereo.coerceIn(0f, 1f) * 0.5f

        // All-pass filter stage states: [channel][stage]
        val stageCount = stages.coerceIn(4, 8)
        val apStates = Array(ch) { FloatArray(stageCount) }
        val lastOutputs = FloatArray(ch)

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

                // Modulate break frequency logarithmically around center frequency
                val octaves = 2.5f * depth
                val modFactor = 2f.pow((lfoValue - 0.5f) * octaves)
                val currentFreq = (centerFreq * modFactor).coerceIn(40f, sr * 0.45f)

                // 1st order all-pass coefficient: (1 - tan(pi*f/sr)) / (1 + tan(pi*f/sr))
                val tanVal = kotlin.math.tan(PI.toFloat() * currentFreq / sr)
                val coef = ((1f - tanVal) / (1f + tanVal)).coerceIn(-0.999f, 0.999f)

                val idx = frame * ch + c
                val dry = buffer[idx].toFloat() / 32768f

                // Feedback loop into first all-pass
                var x = tanh((dry + lastOutputs[c] * safeFb).toDouble()).toFloat()

                // Cascade through all-pass stages
                val states = apStates[c]
                for (s in 0 until stageCount) {
                    val sPrev = states[s]
                    val y = -coef * x + sPrev
                    states[s] = x + coef * y
                    x = y
                }

                lastOutputs[c] = x

                // Mix dry and wet
                val out = dry * (1f - safeMix) + x * safeMix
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
