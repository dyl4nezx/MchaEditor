package com.dylnezx.matcha.animator.engine.audio.effects.misc

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Trance Gate: Rhythmic amplitude gating synchronized with project BPM,
 * customizable time signatures (4/4, 3/4, 6/8, 5/4, 7/8), rate subdivisions,
 * step patterns, duty cycle (gate width), and click-free attack/release smoothing.
 */
class TranceGate(
    val rateDivision: Int = 1, // 0=1/32, 1=1/16, 2=1/8, 3=1/4, 4=1/2, 5=1/1, 6=1/8T, 7=1/16T
    val timeSignature: Int = 0, // 0=4/4 (16 steps), 1=3/4 (12 steps), 2=5/4 (20 steps), 3=6/8 (12 steps), 4=7/8 (14 steps)
    val syncBpm: Boolean = true,
    val freeRateHz: Float = 4.0f,
    val dutyCycle: Float = 0.50f, // Gate open width (0.05..0.95)
    val smooth: Float = 0.20f, // 0..1 (smoothing ramp to prevent clicks)
    val mix: Float = 1.0f,
    val patternString: String = "1,0,1,0,1,1,0,1,1,0,1,0,1,1,0,1",
    val sampleRate: Float = 44100f,
    val channelCount: Int = 2
) {
    private val pattern: BooleanArray = parsePattern(patternString, getStepCount(timeSignature))

    fun process(buffer: ShortArray, projectBpm: Float = 120f, frameOffset: Long = 0L) {
        if (buffer.isEmpty()) return
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val sr = sampleRate.coerceAtLeast(8000f)
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = buffer.size / ch

        val stepSeconds = if (syncBpm) {
            val beatSec = 60f / safeBpm
            when (rateDivision) {
                0 -> beatSec / 8f  // 1/32
                1 -> beatSec / 4f  // 1/16
                2 -> beatSec / 2f  // 1/8
                3 -> beatSec       // 1/4
                4 -> beatSec * 2f  // 1/2
                5 -> beatSec * 4f  // 1/1
                6 -> beatSec / 3f  // 1/8T
                7 -> beatSec / 6f  // 1/16T
                else -> beatSec / 4f
            }
        } else {
            1f / freeRateHz.coerceIn(0.1f, 30f)
        }

        val samplesPerStep = (stepSeconds * sr).coerceAtLeast(16f)
        val numSteps = pattern.size.coerceAtLeast(1)
        val safeDuty = dutyCycle.coerceIn(0.05f, 0.95f)
        val openSamples = (samplesPerStep * safeDuty).coerceAtLeast(8f)
        val rampSamples = ((smooth.coerceIn(0.01f, 1f) * 0.25f) * samplesPerStep).coerceIn(4f, openSamples * 0.5f)
        val safeMix = mix.coerceIn(0f, 1f)

        for (frame in 0 until totalFrames) {
            val absFrame = frameOffset + frame
            val stepIdx = ((absFrame / samplesPerStep).toLong() % numSteps).toInt()
            val posInStep = (absFrame % samplesPerStep.toLong()).toFloat()

            val isOpen = pattern[stepIdx]
            val gain = if (isOpen) {
                if (posInStep < openSamples) {
                    when {
                        posInStep < rampSamples -> {
                            // Smooth attack (raised cosine fade-in)
                            0.5f - 0.5f * cos(PI.toFloat() * posInStep / rampSamples)
                        }
                        posInStep > openSamples - rampSamples -> {
                            // Smooth release (raised cosine fade-out)
                            val rPos = posInStep - (openSamples - rampSamples)
                            0.5f + 0.5f * cos(PI.toFloat() * rPos / rampSamples)
                        }
                        else -> 1.0f
                    }
                } else {
                    0.0f
                }
            } else {
                0.0f
            }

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
        fun getStepCount(timeSignature: Int): Int = when (timeSignature) {
            0 -> 16 // 4/4
            1 -> 12 // 3/4
            2 -> 20 // 5/4
            3 -> 12 // 6/8
            4 -> 14 // 7/8
            else -> 16
        }

        fun getTimeSignatureLabel(timeSignature: Int): String = when (timeSignature) {
            0 -> "4/4 (16 steps)"
            1 -> "3/4 (12 steps)"
            2 -> "5/4 (20 steps)"
            3 -> "6/8 (12 steps)"
            4 -> "7/8 (14 steps)"
            else -> "4/4"
        }

        fun parsePattern(patternStr: String, targetLength: Int): BooleanArray {
            val tokens = patternStr.split(",")
                .mapNotNull { it.trim().toIntOrNull() }
            val len = targetLength.coerceIn(4, 32)
            val result = BooleanArray(len) { idx ->
                if (tokens.isNotEmpty()) {
                    tokens[idx % tokens.size] != 0
                } else {
                    idx % 2 == 0 // Default 16th alternating gate
                }
            }
            return result
        }
    }
}
