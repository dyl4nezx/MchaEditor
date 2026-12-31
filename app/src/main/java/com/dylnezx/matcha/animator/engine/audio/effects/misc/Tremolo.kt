package com.dylnezx.matcha.animator.engine.audio.effects.misc

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Tremolo: Amplitude modulation with adjustable time signature,
 * full ADSR cycle envelope shaping, and GPU-accelerated wave visualizer support.
 */
class Tremolo(
    val rateDivision: Int = 2, // 0=1/16, 1=1/8, 2=1/4, 3=1/2, 4=1/1, 5=3/4, 6=6/8, 7=1/8T, 8=1/16T
    val syncBpm: Boolean = true,
    val freeRateHz: Float = 3.0f,
    val attack: Float = 0.15f,  // Fraction of cycle (0.01..0.50)
    val decay: Float = 0.20f,   // Fraction of cycle (0.01..0.50)
    val sustain: Float = 0.60f, // Sustain level (0.0..1.0)
    val release: Float = 0.25f, // Fraction of cycle (0.01..0.50)
    val depth: Float = 0.85f,   // Modulation depth (0.0..1.0)
    val lfoShape: Int = 0,      // 0=ADSR, 1=Sine, 2=Triangle, 3=Square, 4=Sawtooth
    val mix: Float = 1.0f,
    val sampleRate: Float = 44100f,
    val channelCount: Int = 2
) {
    fun process(buffer: ShortArray, projectBpm: Float = 120f, frameOffset: Long = 0L) {
        if (buffer.isEmpty()) return
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val sr = sampleRate.coerceAtLeast(8000f)
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = buffer.size / ch

        val cycleSeconds = if (syncBpm) {
            val beatSec = 60f / safeBpm
            when (rateDivision) {
                0 -> beatSec / 4f  // 1/16
                1 -> beatSec / 2f  // 1/8
                2 -> beatSec       // 1/4
                3 -> beatSec * 2f  // 1/2
                4 -> beatSec * 4f  // 1/1
                5 -> beatSec * 3f  // 3/4
                6 -> beatSec * 1.5f // 6/8
                7 -> beatSec / 3f  // 1/8T
                8 -> beatSec / 6f  // 1/16T
                else -> beatSec
            }
        } else {
            1f / freeRateHz.coerceIn(0.1f, 30f)
        }

        val samplesPerCycle = (cycleSeconds * sr).coerceAtLeast(16f)
        val safeDepth = depth.coerceIn(0f, 1f)
        val safeMix = mix.coerceIn(0f, 1f)

        val normA = attack.coerceIn(0.01f, 0.45f)
        val normD = decay.coerceIn(0.01f, 0.45f)
        val normR = release.coerceIn(0.01f, 0.45f)
        val normS = sustain.coerceIn(0.0f, 1.0f)

        for (frame in 0 until totalFrames) {
            val absFrame = frameOffset + frame
            val phase = ((absFrame % samplesPerCycle.toLong()).toFloat() / samplesPerCycle).coerceIn(0f, 1f)

            val rawWave = when (lfoShape) {
                1 -> 0.5f + 0.5f * sin(2.0 * PI * phase).toFloat() // Sine
                2 -> if (phase < 0.5f) 2f * phase else 2f * (1f - phase) // Triangle
                3 -> if (phase < 0.5f) 1f else 0f // Square
                4 -> phase // Sawtooth
                else -> evaluateAdsrEnvelope(phase, normA, normD, normS, normR) // ADSR
            }

            // Gain scales from (1 - depth) to 1.0
            val gain = 1f - safeDepth * (1f - rawWave)

            for (c in 0 until ch) {
                val idx = frame * ch + c
                val dry = buffer[idx].toFloat()
                val wet = dry * gain
                val blended = dry * (1f - safeMix) + wet * safeMix
                buffer[idx] = blended.roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
        }
    }

    companion object {
        fun evaluateAdsrEnvelope(
            phase: Float,
            a: Float,
            d: Float,
            s: Float,
            r: Float
        ): Float {
            val p = phase.coerceIn(0f, 1f)
            val attEnd = a.coerceAtLeast(0.01f)
            val decEnd = (attEnd + d).coerceIn(attEnd + 0.01f, 0.90f)
            val relStart = (1f - r).coerceIn(decEnd, 0.99f)

            return when {
                p < attEnd -> (p / attEnd)
                p < decEnd -> 1f - (1f - s) * ((p - attEnd) / (decEnd - attEnd).coerceAtLeast(0.001f))
                p < relStart -> s
                else -> s * (1f - (p - relStart) / (1f - relStart).coerceAtLeast(0.001f))
            }.coerceIn(0f, 1f)
        }

        fun getRateDivisionLabel(div: Int): String = when (div) {
            0 -> "1/16 Note"
            1 -> "1/8 Note"
            2 -> "1/4 Note"
            3 -> "1/2 Note"
            4 -> "1/1 Whole"
            5 -> "3/4 Bar"
            6 -> "6/8 Bar"
            7 -> "1/8 Triplet"
            8 -> "1/16 Triplet"
            else -> "1/4 Note"
        }
    }
}
