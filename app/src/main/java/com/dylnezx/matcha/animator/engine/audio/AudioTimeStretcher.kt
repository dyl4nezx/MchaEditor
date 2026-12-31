package com.dylnezx.matcha.animator.engine.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pitch-preserving WSOLA time-stretcher for automatically syncing Acidized WAV loops
 * (and other audio buffers) to the project's current BPM without altering musical pitch.
 */
object AudioTimeStretcher {

    /**
     * Stretches or compresses PCM duration by 1 / tempoRatio while preserving pitch.
     * - tempoRatio = targetBpm / sourceBpm
     *   e.g. source 120 BPM -> target 140 BPM => tempoRatio = 1.1667 => output duration is shorter (faster tempo).
     */
    fun timeStretch(
        pcm: ShortArray,
        channelCount: Int,
        sampleRate: Float,
        tempoRatio: Float
    ): ShortArray {
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        if (totalFrames <= 0 || abs(tempoRatio - 1f) < 0.005f) {
            return pcm.copyOf()
        }

        val safeRatio = tempoRatio.coerceIn(0.25f, 4.0f)
        val targetFrames = (totalFrames / safeRatio).roundToInt().coerceAtLeast(64)
        val out = FloatArray(targetFrames * ch)
        val weight = FloatArray(targetFrames)

        val windowFrames = (sampleRate * 0.028f).toInt().coerceIn(256, min(2048, totalFrames))
        val hopOut = (windowFrames / 2).coerceAtLeast(64)
        val searchRadius = (windowFrames / 4).coerceAtLeast(16)

        val hann = FloatArray(windowFrames) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / windowFrames)).toFloat()
        }

        var outFrame = 0
        var prevEndInFrame = 0

        while (outFrame < targetFrames) {
            val nominalInFrame = (outFrame * safeRatio).roundToInt().coerceIn(0, (totalFrames - 1).coerceAtLeast(0))

            // WSOLA cross-correlation alignment around nominalInFrame when overlapping
            var bestInFrame = nominalInFrame
            if (outFrame > 0 && nominalInFrame + windowFrames < totalFrames) {
                val searchMin = (nominalInFrame - searchRadius).coerceAtLeast(0)
                val searchMax = (nominalInFrame + searchRadius).coerceAtMost((totalFrames - windowFrames).coerceAtLeast(0))
                if (searchMax > searchMin) {
                    var bestScore = Float.NEGATIVE_INFINITY
                    val overlapCheck = min(hopOut, windowFrames / 2).coerceAtLeast(16)
                    val step = 4
                    var cand = searchMin
                    while (cand <= searchMax) {
                        var corr = 0f
                        var energy = 1e-6f
                        for (k in 0 until overlapCheck step step) {
                            val oIdx = (outFrame + k)
                            if (oIdx < targetFrames && cand + k < totalFrames) {
                                val existing = out[oIdx * ch]
                                val incoming = pcm[(cand + k) * ch].toFloat()
                                corr += existing * incoming
                                energy += abs(incoming)
                            }
                        }
                        val normScore = corr / energy
                        if (normScore > bestScore) {
                            bestScore = normScore
                            bestInFrame = cand
                        }
                        cand += 2
                    }
                }
            }

            // If we're very close to prevEndInFrame, preserve continuity
            if (outFrame == 0) bestInFrame = 0

            val availableIn = (totalFrames - bestInFrame).coerceAtLeast(0)
            val availableOut = (targetFrames - outFrame).coerceAtLeast(0)
            val len = min(windowFrames, min(availableIn, availableOut))
            if (len <= 0) break

            for (i in 0 until len) {
                val w = hann[i]
                val oFrame = outFrame + i
                val iFrame = bestInFrame + i
                weight[oFrame] += w
                for (c in 0 until ch) {
                    out[oFrame * ch + c] += pcm[iFrame * ch + c] * w
                }
            }

            prevEndInFrame = bestInFrame + hopOut
            outFrame += hopOut
        }

        val result = ShortArray(targetFrames * ch)
        for (f in 0 until targetFrames) {
            val norm = weight[f].let { if (it > 0.001f) 1f / it else 1f }
            for (c in 0 until ch) {
                val s = (out[f * ch + c] * norm).roundToInt()
                result[f * ch + c] = s.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        return result
    }

    /**
     * Resamples [pcm] from its current frame count to [targetFrames] via linear interpolation
     * across each channel independently.
     */
    fun resampleFrames(
        pcm: ShortArray,
        channelCount: Int,
        targetFrames: Int
    ): ShortArray {
        val ch = channelCount.coerceIn(1, 2)
        val srcFrames = pcm.size / ch
        if (srcFrames <= 0 || targetFrames <= 0) return ShortArray(0)
        if (srcFrames == targetFrames) return pcm.copyOf()
        if (srcFrames == 1) {
            return ShortArray(targetFrames * ch) { idx -> pcm[idx % ch] }
        }
        val out = ShortArray(targetFrames * ch)
        val step = (srcFrames - 1).toDouble() / (targetFrames - 1).coerceAtLeast(1)
        for (f in 0 until targetFrames) {
            val pos = f * step
            val i0 = pos.toInt().coerceIn(0, srcFrames - 1)
            val i1 = (i0 + 1).coerceAtMost(srcFrames - 1)
            val frac = (pos - i0).toFloat()
            for (c in 0 until ch) {
                val s0 = pcm[i0 * ch + c]
                val s1 = pcm[i1 * ch + c]
                out[f * ch + c] = (s0 * (1f - frac) + s1 * frac).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
        }
        return out
    }

    /**
     * Shifts pitch by [semitones] (-24..24) while preserving original duration and stereo imaging.
     */
    fun pitchShift(
        pcm: ShortArray,
        channelCount: Int,
        sampleRate: Float,
        semitones: Float
    ): ShortArray {
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        if (totalFrames <= 0 || abs(semitones) < 0.01f) {
            return pcm.copyOf()
        }
        val safeSemitones = semitones.coerceIn(-24f, 24f)
        val pitchRatio = Math.pow(2.0, safeSemitones / 12.0).toFloat()
        val stretched = timeStretch(
            pcm = pcm,
            channelCount = ch,
            sampleRate = sampleRate,
            tempoRatio = (1f / pitchRatio).coerceIn(0.25f, 4.0f)
        )
        return resampleFrames(stretched, ch, totalFrames)
    }

    /**
     * Applies tempo time-stretching and pitch shifting together cleanly (using a single WSOLA pass
     * whenever the combined ratio fits inside 0.25x..4.0x).
     */
    fun stretchAndPitchShift(
        pcm: ShortArray,
        channelCount: Int,
        sampleRate: Float,
        tempoRatio: Float,
        pitchSemitones: Float
    ): ShortArray {
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        if (totalFrames <= 0) return ShortArray(0)

        val hasTempo = abs(tempoRatio - 1f) >= 0.005f
        val hasPitch = abs(pitchSemitones) >= 0.01f
        if (!hasTempo && !hasPitch) return pcm.copyOf()
        if (!hasPitch) return timeStretch(pcm, ch, sampleRate, tempoRatio)
        if (!hasTempo) return pitchShift(pcm, ch, sampleRate, pitchSemitones)

        val safeTempo = tempoRatio.coerceIn(0.25f, 4.0f)
        val safeSemitones = pitchSemitones.coerceIn(-24f, 24f)
        val pitchRatio = Math.pow(2.0, safeSemitones / 12.0).toFloat()
        val targetFrames = (totalFrames / safeTempo).roundToInt().coerceAtLeast(64)
        val combinedRatio = safeTempo / pitchRatio

        return if (combinedRatio in 0.25f..4.0f) {
            val stretched = timeStretch(pcm, ch, sampleRate, combinedRatio)
            resampleFrames(stretched, ch, targetFrames)
        } else {
            val stretched = timeStretch(pcm, ch, sampleRate, safeTempo)
            pitchShift(stretched, ch, sampleRate, safeSemitones)
        }
    }

    /**
     * Upmixes mono PCM to interleaved stereo if [channelCount] == 1.
     */
    fun ensureStereo(pcm: ShortArray, channelCount: Int): ShortArray {
        if (channelCount >= 2 || pcm.isEmpty()) return pcm.copyOf()
        val stereo = ShortArray(pcm.size * 2)
        for (i in pcm.indices) {
            val s = pcm[i]
            stereo[i * 2] = s
            stereo[i * 2 + 1] = s
        }
        return stereo
    }

    /**
     * Applies smooth stereo panning ([pan] in -1f..1f: -1 = 100% Left, 0 = Center, +1 = 100% Right).
     * Automatically upmixes mono input to stereo when [pan] != 0f so panning always takes effect.
     * Returns (outputPcm, outputChannelCount).
     */
    fun applyStereoPan(
        pcm: ShortArray,
        channelCount: Int,
        pan: Float
    ): Pair<ShortArray, Int> {
        val ch = channelCount.coerceIn(1, 2)
        if (pcm.isEmpty() || abs(pan) < 0.001f) {
            return pcm.copyOf() to ch
        }
        val clampedPan = pan.coerceIn(-1f, 1f)
        val leftGain: Float
        val rightGain: Float
        if (clampedPan < 0f) {
            val t = (1f + clampedPan).coerceIn(0f, 1f)
            leftGain = 1f
            rightGain = kotlin.math.sin(t * (PI / 2.0)).toFloat()
        } else {
            val t = (1f - clampedPan).coerceIn(0f, 1f)
            leftGain = kotlin.math.sin(t * (PI / 2.0)).toFloat()
            rightGain = 1f
        }

        val frames = pcm.size / ch
        val out = ShortArray(frames * 2)
        if (ch == 1) {
            for (f in 0 until frames) {
                val s = pcm[f].toFloat()
                out[f * 2] = (s * leftGain).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                out[f * 2 + 1] = (s * rightGain).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        } else {
            for (f in 0 until frames) {
                val l = pcm[f * 2].toFloat()
                val r = pcm[f * 2 + 1].toFloat()
                out[f * 2] = (l * leftGain).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                out[f * 2 + 1] = (r * rightGain).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        return out to 2
    }
}
