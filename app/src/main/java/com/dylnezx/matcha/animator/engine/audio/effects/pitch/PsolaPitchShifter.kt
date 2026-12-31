package com.dylnezx.matcha.animator.engine.audio.effects.pitch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PitchCorrectionMethod(val id: String, val label: String) {
    PSOLA("PSOLA", "PSOLA (Time)"),
    PHASE_VOCODER("PHASE_VOCODER", "Phase Vocoder (Freq)");

    companion object {
        fun fromId(id: String?): PitchCorrectionMethod =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PSOLA

        fun fromIndex(idx: Int): PitchCorrectionMethod =
            entries.getOrElse(idx.coerceIn(0, entries.lastIndex)) { PSOLA }

        fun indexOf(method: PitchCorrectionMethod): Int = entries.indexOf(method).coerceAtLeast(0)
    }
}

/**
 * Formant-preserving Time-Domain Pitch-Synchronous Overlap-Add (TD-PSOLA).
 *
 * Extracts phase-locked pitch marks around glottal/waveform peaks across voiced audio
 * and overlap-adds unresampled single-period Hann-windowed grains at the target period
 * Ts = T0 / pitchRatio. Because individual grains are never time-scaled, the short-time
 * vocal-tract spectral envelope (F1/F2/F3 formants) stays intact while F0 tracks target pitch.
 */
object FormantPreservingPsola {

    fun process(
        pcm: ShortArray,
        sampleRate: Int,
        channelCount: Int,
        targetRatioAtFrame: (Int) -> Float,
        detectedHzAtFrame: (Int) -> Float
    ): ShortArray {
        val sr = sampleRate.coerceAtLeast(8000)
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        if (totalFrames <= 0) return pcm.copyOf()

        val inL = FloatArray(totalFrames)
        val inR = if (ch == 2) FloatArray(totalFrames) else inL
        val mono = FloatArray(totalFrames)
        for (f in 0 until totalFrames) {
            val l = pcm[f * ch] / 32768f
            inL[f] = l
            if (ch == 2) {
                val r = pcm[f * 2 + 1] / 32768f
                inR[f] = r
                mono[f] = 0.5f * (l + r)
            } else {
                mono[f] = l
            }
        }

        // 1. Place phase-locked pitch marks aligned to local dominant peaks
        val markCap = (totalFrames / 24) + 16
        val markPos = IntArray(markCap)
        val markPeriod = IntArray(markCap)
        val markVoiced = BooleanArray(markCap)
        var markCount = 0

        val unvoicedHop = (sr * 0.010f).roundToInt().coerceIn(64, 512)
        val minPeriod = (sr / 1000f).roundToInt().coerceAtLeast(16)
        val maxPeriod = (sr / 55f).roundToInt().coerceAtLeast(minPeriod + 8)

        var pos = 0
        var lastPeakPolarity = 1f
        while (pos < totalFrames && markCount < markCap) {
            val hz = detectedHzAtFrame(pos)
            if (hz > 0f) {
                val t0 = (sr / hz).roundToInt().coerceIn(minPeriod, maxPeriod)
                val searchRadius = (t0 / 3).coerceAtLeast(4)
                val sStart = (pos - searchRadius).coerceAtLeast(0)
                val sEnd = (pos + searchRadius).coerceAtMost(totalFrames - 1)
                var bestIdx = pos.coerceIn(0, totalFrames - 1)
                var bestScore = Float.NEGATIVE_INFINITY
                for (i in sStart..sEnd) {
                    val v = mono[i] * lastPeakPolarity
                    if (v > bestScore) {
                        bestScore = v
                        bestIdx = i
                    }
                }
                if (abs(mono[bestIdx]) < 1e-4f) {
                    // Fallback to absolute max if polarity lock hits near-zero crossing
                    var absBest = Float.NEGATIVE_INFINITY
                    for (i in sStart..sEnd) {
                        val a = abs(mono[i])
                        if (a > absBest) {
                            absBest = a
                            bestIdx = i
                        }
                    }
                    if (mono[bestIdx] < 0f) lastPeakPolarity = -1f else lastPeakPolarity = 1f
                }

                markPos[markCount] = bestIdx
                markPeriod[markCount] = t0
                markVoiced[markCount] = true
                markCount++
                pos = (bestIdx + t0).coerceAtLeast(pos + minPeriod)
            } else {
                markPos[markCount] = pos
                markPeriod[markCount] = unvoicedHop
                markVoiced[markCount] = false
                markCount++
                pos += unvoicedHop
            }
        }

        if (markCount == 0) return pcm.copyOf()

        // 2. Pitch-synchronous overlap-add synthesis preserving per-grain formants
        val outL = FloatArray(totalFrames)
        val outR = if (ch == 2) FloatArray(totalFrames) else outL
        val weight = FloatArray(totalFrames)

        var synPos = 0.0
        var markCursor = 0
        val maxHalfWin = (sr / 26f).roundToInt().coerceAtLeast(64)

        while (synPos < totalFrames.toDouble()) {
            val synCenter = synPos.roundToInt().coerceIn(0, totalFrames - 1)
            val targetRatio = targetRatioAtFrame(synCenter).coerceIn(0.45f, 2.25f)

            while (markCursor + 1 < markCount &&
                abs(markPos[markCursor + 1] - synCenter) <= abs(markPos[markCursor] - synCenter)
            ) {
                markCursor++
            }

            val aPos = markPos[markCursor]
            val t0 = markPeriod[markCursor]
            val isVoiced = markVoiced[markCursor]

            if (!isVoiced || abs(targetRatio - 1f) < 0.002f) {
                val halfW = unvoicedHop
                val startK = max(-halfW, -synCenter)
                val endK = min(halfW, (totalFrames - 1) - synCenter)
                val invW = PI / halfW.toDouble()
                for (k in startK..endK) {
                    val sIdx = synCenter + k
                    val w = (0.5 * (1.0 + cos(k * invW))).toFloat()
                    outL[sIdx] += w * inL[sIdx]
                    if (ch == 2) outR[sIdx] += w * inR[sIdx]
                    weight[sIdx] += w
                }
                synPos += halfW.toDouble()
            } else {
                val ts = (t0 / targetRatio).coerceIn(minPeriod.toFloat(), maxPeriod * 2.1f)
                // Keep 2*T0 Hann window for upward shifts and smoothly widen slightly for deep downward shifts
                // to prevent overlap-add weight holes while leaving waveform time-scale at 1.0x (formant invariant).
                val halfW = max(t0, (ts * 0.72f).roundToInt()).coerceIn(minPeriod, maxHalfWin)
                val startK = max(-halfW, -synCenter)
                val endK = min(halfW, (totalFrames - 1) - synCenter)
                val invW = PI / halfW.toDouble()

                for (k in startK..endK) {
                    val sIdx = synCenter + k
                    val aIdx = (aPos + k).coerceIn(0, totalFrames - 1)
                    val w = (0.5 * (1.0 + cos(k * invW))).toFloat()
                    outL[sIdx] += w * inL[aIdx]
                    if (ch == 2) outR[sIdx] += w * inR[aIdx]
                    weight[sIdx] += w
                }
                synPos += ts.toDouble()
            }
        }

        val out = ShortArray(pcm.size)
        for (f in 0 until totalFrames) {
            val w = weight[f]
            if (w > 1e-4f) {
                val norm = 1f / w
                out[f * ch] = (outL[f] * norm * 32767f).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                if (ch == 2) {
                    out[f * 2 + 1] = (outR[f] * norm * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            } else {
                out[f * ch] = pcm[f * ch]
                if (ch == 2) out[f * 2 + 1] = pcm[f * 2 + 1]
            }
        }
        return out
    }
}

/**
 * Zero-allocation causal Streaming TD-PSOLA pitch shifter for real-time / block-based AutoTune.
 */
class StreamingPsolaPitchShifter(
    private val sampleRate: Float = 44100f,
    channelCount: Int = 2
) {
    private val ch = channelCount.coerceIn(1, 2)
    private val bufSize = 8192
    private val bufMask = bufSize - 1
    private val ringL = FloatArray(bufSize)
    private val ringR = FloatArray(bufSize)
    private var writePos = 0
    private var framesWritten = 0L

    private val minPeriod = (sampleRate / 1000f).roundToInt().coerceAtLeast(16)
    private val maxPeriod = (sampleRate / 55f).roundToInt().coerceAtLeast(minPeriod + 8)
    private val maxHalfWin = (sampleRate / 28f).roundToInt().coerceAtLeast(64)

    // Pre-allocated active grain pool (zero GC during real-time playback)
    private val maxGrains = 6
    private val grainActive = BooleanArray(maxGrains)
    private val grainCenter = IntArray(maxGrains)
    private val grainHalfWin = IntArray(maxGrains)
    private val grainAge = IntArray(maxGrains)

    private var synCountdown = 0f
    private var smoothedRatio = 1f
    private var wetBlend = 0f
    private var detectedHz = 0f

    fun reset() {
        ringL.fill(0f)
        ringR.fill(0f)
        writePos = 0
        framesWritten = 0L
        grainActive.fill(false)
        synCountdown = 0f
        smoothedRatio = 1f
        wetBlend = 0f
        detectedHz = 0f
    }

    fun updateDetectedHz(hz: Float) {
        detectedHz = if (hz in 55f..1050f) hz else 0f
    }

    private fun spawnGrain() {
        var slot = -1
        for (i in 0 until maxGrains) {
            if (!grainActive[i]) {
                slot = i
                break
            }
        }
        if (slot == -1) return

        val hz = detectedHz
        val t0 = if (hz > 0f) (sampleRate / hz).roundToInt().coerceIn(minPeriod, maxPeriod)
        else (sampleRate * 0.008f).roundToInt().coerceIn(minPeriod, 384)
        val ts = (t0 / smoothedRatio).coerceIn(minPeriod.toFloat(), maxPeriod * 2.1f)
        val halfW = if (hz > 0f) {
            max(t0, (ts * 0.72f).roundToInt()).coerceIn(minPeriod, maxHalfWin)
        } else {
            (sampleRate * 0.008f).roundToInt().coerceIn(64, 384)
        }

        // Look strictly inside already-written samples [writePos - 2*t0 .. writePos - t0]
        // when possible so each grain locks cleanly onto a glottal pulse peak with zero future lookahead.
        val searchBackMin = (t0 + 2).coerceIn(8, bufSize / 4)
        val searchBackMax = (searchBackMin + t0).coerceAtMost(bufSize / 2)
        var bestPos = (writePos - searchBackMin) and bufMask
        if (hz > 0f) {
            var bestPeak = Float.NEGATIVE_INFINITY
            for (back in searchBackMin..searchBackMax) {
                val p = (writePos - back) and bufMask
                val s = ringL[p]
                if (s > bestPeak) {
                    bestPeak = s
                    bestPos = p
                }
            }
        }

        grainActive[slot] = true
        grainCenter[slot] = bestPos
        grainHalfWin[slot] = halfW
        grainAge[slot] = -halfW
        synCountdown += ts
    }

    fun processFrame(inL: Float, inR: Float, targetRatio: Float): Pair<Float, Float> {
        val safeTarget = targetRatio.coerceIn(0.5f, 2.0f)
        smoothedRatio += (safeTarget - smoothedRatio) * 0.02f

        val needsShift = detectedHz > 0f && abs(safeTarget - 1f) >= 0.003f
        val targetWet = if (needsShift && framesWritten > (maxHalfWin * 2).toLong()) 1f else 0f
        wetBlend += (targetWet - wetBlend) * 0.015f

        ringL[writePos] = inL
        if (ch == 2) ringR[writePos] = inR

        synCountdown -= 1f
        if (synCountdown <= 0f) {
            if (framesWritten > (maxHalfWin + 16).toLong()) {
                spawnGrain()
            } else {
                synCountdown += (sampleRate * 0.008f)
            }
        }

        var sumL = 0f
        var sumR = 0f
        var sumW = 0f
        for (i in 0 until maxGrains) {
            if (grainActive[i]) {
                val age = grainAge[i]
                val hw = grainHalfWin[i]
                if (age > hw) {
                    grainActive[i] = false
                } else {
                    val w = (0.5f * (1f + cos(PI.toFloat() * age / hw.toFloat())))
                    val rIdx = (grainCenter[i] + age) and bufMask
                    sumL += w * ringL[rIdx]
                    if (ch == 2) sumR += w * ringR[rIdx]
                    sumW += w
                    grainAge[i] = age + 1
                }
            }
        }

        writePos = (writePos + 1) and bufMask
        framesWritten++

        if (wetBlend < 0.001f || sumW < 1e-4f) {
            return inL to inR
        }
        val norm = 1f / sumW
        val wetL = sumL * norm
        val wetR = if (ch == 2) sumR * norm else wetL

        return (inL * (1f - wetBlend) + wetL * wetBlend) to (inR * (1f - wetBlend) + wetR * wetBlend)
    }
}
