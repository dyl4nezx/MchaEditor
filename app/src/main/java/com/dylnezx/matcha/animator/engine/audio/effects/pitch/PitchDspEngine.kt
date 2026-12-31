package com.dylnezx.matcha.animator.engine.audio.effects.pitch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

object MusicalScaleHelper {
    val KEY_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    val SCALE_NAMES = listOf("Chromatic", "Major", "Minor", "Pentatonic")

    private val CHROMATIC = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)
    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val PENTATONIC = intArrayOf(0, 2, 4, 7, 9)

    fun scaleIntervals(scaleIndex: Int): IntArray = when (scaleIndex.coerceIn(0, 3)) {
        0 -> CHROMATIC
        1 -> MAJOR
        2 -> MINOR
        3 -> PENTATONIC
        else -> CHROMATIC
    }

    fun scaleIndexFromName(name: String): Int = when {
        name.equals("Major", ignoreCase = true) -> 1
        name.equals("Minor", ignoreCase = true) -> 2
        name.equals("Pentatonic", ignoreCase = true) -> 3
        else -> 0
    }

    fun hzToMidi(hz: Float): Float {
        if (hz <= 1f) return 0f
        return 69f + 12f * log2(hz / 440f)
    }

    fun midiToHz(midi: Float): Float {
        return 440f * 2f.pow((midi - 69f) / 12f)
    }

    fun midiToNoteName(midi: Int): String {
        val pc = ((midi % 12) + 12) % 12
        val octave = (midi / 12) - 1
        return "${KEY_NAMES[pc]}$octave"
    }

    fun snapMidiToScale(midiFloat: Float, keyIndex: Int, scaleIndex: Int): Float {
        val intervals = scaleIntervals(scaleIndex)
        val safeKey = ((keyIndex % 12) + 12) % 12
        val centerNote = midiFloat.roundToInt()
        var bestMidi = centerNote
        var bestDist = Float.MAX_VALUE
        for (cand in (centerNote - 12)..(centerNote + 12)) {
            val relPc = (((cand - safeKey) % 12) + 12) % 12
            if (relPc in intervals) {
                val dist = abs(cand - midiFloat)
                if (dist < bestDist) {
                    bestDist = dist
                    bestMidi = cand
                }
            }
        }
        return bestMidi.toFloat()
    }
}

object PitchDspEngine {

    /**
     * YIN monophonic fundamental frequency estimator with parabolic interpolation.
     * Returns 0f if unvoiced or silent.
     */
    fun detectPitchHz(
        monoWindow: FloatArray,
        windowSize: Int = monoWindow.size,
        sampleRate: Float = 44100f,
        minHz: Float = 65f,
        maxHz: Float = 1000f,
        yinThreshold: Float = 0.18f,
        scratchDiff: FloatArray? = null
    ): Float {
        val n = windowSize.coerceAtMost(monoWindow.size)
        if (n < 64 || sampleRate <= 1000f) return 0f

        var sumSq = 0f
        for (i in 0 until n) {
            val s = monoWindow[i]
            sumSq += s * s
        }
        val rms = sqrt(sumSq / n)
        if (rms < 0.008f) return 0f

        val minLag = (sampleRate / maxHz).toInt().coerceAtLeast(12)
        val maxLag = (sampleRate / minHz).toInt().coerceAtMost(n / 2 - 2)
        if (maxLag <= minLag + 2) return 0f

        val half = maxLag + 1
        val diff = if (scratchDiff != null && scratchDiff.size >= half) {
            scratchDiff
        } else {
            FloatArray(half)
        }
        diff[0] = 1f

        val integrationLen = (n - maxLag).coerceAtLeast(32)
        var runningSum = 0f
        var bestTau = -1
        var globalMinTau = minLag
        var globalMinVal = Float.MAX_VALUE

        for (tau in 1..maxLag) {
            var d = 0f
            for (j in 0 until integrationLen) {
                val delta = monoWindow[j] - monoWindow[j + tau]
                d += delta * delta
            }
            runningSum += d
            val cmnd = if (runningSum > 1e-9f) d * tau / runningSum else 1f
            diff[tau] = cmnd

            if (tau >= minLag) {
                if (cmnd < globalMinVal) {
                    globalMinVal = cmnd
                    globalMinTau = tau
                }
                if (bestTau == -1 && cmnd < yinThreshold) {
                    // Walk forward while still descending to find local minimum
                    if (tau > minLag && diff[tau - 1] < cmnd) {
                        bestTau = tau - 1
                    }
                }
            }
        }

        val chosenTau = when {
            bestTau > minLag -> bestTau
            globalMinVal < 0.30f -> globalMinTau
            else -> return 0f
        }

        // Parabolic interpolation for sub-sample precision
        val refinedTau = if (chosenTau in (minLag + 1) until maxLag) {
            val y0 = diff[chosenTau - 1]
            val y1 = diff[chosenTau]
            val y2 = diff[chosenTau + 1]
            val denom = 2f * (2f * y1 - y0 - y2)
            if (abs(denom) > 1e-7f) {
                chosenTau + ((y0 - y2) / denom).coerceIn(-0.5f, 0.5f)
            } else {
                chosenTau.toFloat()
            }
        } else {
            chosenTau.toFloat()
        }

        val hz = sampleRate / refinedTau
        return if (hz in minHz..maxHz) hz else 0f
    }
}

/**
 * Dual-tap Hann-windowed circular delay-line granular pitch shifter.
 * Block-safe and zero-allocation during processing.
 */
class GranularPitchShifter(
    private val sampleRate: Float = 44100f,
    channelCount: Int = 2
) {
    private val ch = channelCount.coerceIn(1, 2)
    private val grainSize = (sampleRate * 0.032f).toInt().coerceIn(512, 2048)
    private val bufSize = 8192
    private val bufMask = bufSize - 1

    private val ring0 = FloatArray(bufSize)
    private val ring1 = FloatArray(bufSize)
    private var writePos = 0

    private var phase = 0f
    private var currentRatio = 1f
    private var wetBlend = 0f

    fun reset() {
        ring0.fill(0f)
        ring1.fill(0f)
        writePos = 0
        phase = 0f
        currentRatio = 1f
        wetBlend = 0f
    }

    private fun readInterpolated(ring: FloatArray, delaySamples: Float): Float {
        var readPos = writePos - delaySamples
        while (readPos < 0f) readPos += bufSize
        val idx0 = floor(readPos).toInt() and bufMask
        val idx1 = (idx0 + 1) and bufMask
        val frac = readPos - floor(readPos)
        val s0 = ring[idx0]
        val s1 = ring[idx1]
        return s0 + (s1 - s0) * frac
    }

    fun processFrame(inL: Float, inR: Float, targetRatio: Float): Pair<Float, Float> {
        val safeTarget = targetRatio.coerceIn(0.5f, 2.0f)
        currentRatio += (safeTarget - currentRatio) * 0.015f

        val needsShift = abs(safeTarget - 1f) >= 0.002f
        val targetWet = if (needsShift) 1f else 0f
        wetBlend += (targetWet - wetBlend) * 0.01f

        ring0[writePos] = inL
        if (ch == 2) ring1[writePos] = inR

        if (wetBlend < 0.001f && !needsShift) {
            writePos = (writePos + 1) and bufMask
            return inL to inR
        }

        val p0 = phase
        val p1 = (p0 + 0.5f).let { if (it >= 1f) it - 1f else it }

        val delay0 = 16f + p0 * grainSize
        val delay1 = 16f + p1 * grainSize

        val w0 = 0.5f * (1f - cos(2f * PI.toFloat() * p0))
        val w1 = 1f - w0

        val outL = readInterpolated(ring0, delay0) * w0 + readInterpolated(ring0, delay1) * w1
        val outR = if (ch == 2) {
            readInterpolated(ring1, delay0) * w0 + readInterpolated(ring1, delay1) * w1
        } else {
            outL
        }

        val phaseInc = (1f - currentRatio) / grainSize.toFloat()
        var nextPhase = phase + phaseInc
        while (nextPhase < 0f) nextPhase += 1f
        while (nextPhase >= 1f) nextPhase -= 1f
        phase = nextPhase

        writePos = (writePos + 1) and bufMask

        val finalL = inL * (1f - wetBlend) + outL * wetBlend
        val finalR = inR * (1f - wetBlend) + outR * wetBlend
        return finalL to finalR
    }
}
