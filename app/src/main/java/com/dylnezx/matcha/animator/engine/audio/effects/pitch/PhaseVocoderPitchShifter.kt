package com.dylnezx.matcha.animator.engine.audio.effects.pitch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object Radix2Fft {
    fun fft(real: FloatArray, imag: FloatArray, n: Int, inverse: Boolean) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        var len = 2
        val sign = if (inverse) 1.0 else -1.0
        while (len <= n) {
            val halfLen = len shr 1
            val angle = sign * 2.0 * PI / len
            val wStepReal = cos(angle).toFloat()
            val wStepImag = sin(angle).toFloat()
            var start = 0
            while (start < n) {
                var wr = 1f
                var wi = 0f
                for (k in 0 until halfLen) {
                    val idx1 = start + k
                    val idx2 = idx1 + halfLen
                    val xr = real[idx2] * wr - imag[idx2] * wi
                    val xi = real[idx2] * wi + imag[idx2] * wr
                    real[idx2] = real[idx1] - xr
                    imag[idx2] = imag[idx1] - xi
                    real[idx1] += xr
                    imag[idx1] += xi

                    val nextWr = wr * wStepReal - wi * wStepImag
                    wi = wr * wStepImag + wi * wStepReal
                    wr = nextWr
                }
                start += len
            }
            len = len shl 1
        }

        if (inverse) {
            val invN = 1f / n
            for (i in 0 until n) {
                real[i] *= invN
                imag[i] *= invN
            }
        }
    }
}

/**
 * Shared single-frame Cepstral Formant Envelope + Laroche-Dolson Identity-Phase-Locked
 * STFT spectral pitch shifter. Decouples harmonic fine-structure F0 from the vocal tract
 * spectral envelope via raised-cosine quefrency liftering and restores original formants
 * onto the shifted harmonics.
 */
internal class FormantPhaseVocoderChannelState(
    private val fftSize: Int,
    private val hopSize: Int,
    private val sampleRate: Float
) {
    private val half = fftSize / 2
    private val twoPi = (2.0 * PI).toFloat()
    private val freqPerBin = sampleRate / fftSize
    private val expectPhaseStep = twoPi * hopSize / fftSize

    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val anaMag = FloatArray(half + 1)
    private val anaPhase = FloatArray(half + 1)
    private val prevAnaPhase = FloatArray(half + 1)
    private val trueFreq = FloatArray(half + 1)

    private val cepReal = FloatArray(fftSize)
    private val cepImag = FloatArray(fftSize)
    private val envOrig = FloatArray(half + 1)

    private val regionPeak = IntArray(half + 1)
    private val synMag = FloatArray(half + 1)
    private val synPhase = FloatArray(half + 1)
    private val phaseAccum = FloatArray(half + 1)

    private val hann = FloatArray(fftSize) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / fftSize))).toFloat()
    }

    fun reset() {
        prevAnaPhase.fill(0f)
        phaseAccum.fill(0f)
    }

    private fun wrapPi(angle: Float): Float {
        var a = angle
        while (a > PI.toFloat()) a -= twoPi
        while (a < -PI.toFloat()) a += twoPi
        return a
    }

    private fun lerpArray(arr: FloatArray, x: Float): Float {
        val i0 = x.toInt().coerceIn(0, half)
        val i1 = (i0 + 1).coerceAtMost(half)
        val frac = (x - i0).coerceIn(0f, 1f)
        return arr[i0] * (1f - frac) + arr[i1] * frac
    }

    fun processFrame(
        inFrame: FloatArray,
        outFrame: FloatArray,
        pitchRatio: Float,
        detectedHz: Float
    ) {
        val ratio = pitchRatio.coerceIn(0.45f, 2.25f)

        // Zero-phase fftShift analysis windowing (centers window at i = 0 so adjacent STFT bins
        // share continuous phase rather than alternating by pi across main lobes)
        for (i in 0 until half) {
            real[i] = inFrame[i + half] * hann[i + half]
            real[i + half] = inFrame[i] * hann[i]
            imag[i] = 0f
            imag[i + half] = 0f
        }
        Radix2Fft.fft(real, imag, fftSize, inverse = false)

        for (k in 0..half) {
            val r = real[k]
            val im = imag[k]
            val mag = sqrt(r * r + im * im)
            val ph = kotlin.math.atan2(im, r)
            anaMag[k] = mag
            anaPhase[k] = ph

            val delta = wrapPi(ph - prevAnaPhase[k] - k * expectPhaseStep)
            prevAnaPhase[k] = ph
            trueFreq[k] = k + delta / expectPhaseStep
        }

        if (abs(ratio - 1f) < 0.002f) {
            // Reset synthesis phases smoothly & pass exact original frame cleanly
            for (k in 0..half) {
                phaseAccum[k] = anaPhase[k]
            }
            for (i in 0 until fftSize) {
                outFrame[i] = inFrame[i] * hann[i]
            }
            return
        }

        // Cepstral smooth formant envelope extraction via adaptive quefrency liftering
        for (k in 0..half) {
            val logMag = ln(max(anaMag[k], 1e-5f))
            cepReal[k] = logMag
            cepImag[k] = 0f
            if (k in 1 until half) {
                cepReal[fftSize - k] = logMag
                cepImag[fftSize - k] = 0f
            }
        }
        Radix2Fft.fft(cepReal, cepImag, fftSize, inverse = true)

        val qCutoff = if (detectedHz > 50f) {
            (0.62f * sampleRate / detectedHz).roundToInt().coerceIn(28, 120)
        } else {
            48
        }
        val taperStart = qCutoff / 2
        val span = (qCutoff - taperStart).coerceAtLeast(1)
        for (q in taperStart until fftSize - taperStart) {
            val distFromDc = min(q, fftSize - q)
            val lifter = when {
                distFromDc >= qCutoff -> 0f
                distFromDc > taperStart -> {
                    0.5f * (1f + cos(PI.toFloat() * (distFromDc - taperStart) / span.toFloat()))
                }
                else -> 1f
            }
            cepReal[q] *= lifter
            cepImag[q] *= lifter
        }
        Radix2Fft.fft(cepReal, cepImag, fftSize, inverse = false)
        for (k in 0..half) {
            envOrig[k] = exp(cepReal[k].coerceIn(-12f, 12f))
        }

        // Identify local spectral peaks and map each bin to its dominating peak (Laroche & Dolson phase locking)
        var lastPeak = 0
        for (k in 0..half) {
            val left = if (k > 0) anaMag[k - 1] else -1f
            val right = if (k < half) anaMag[k + 1] else -1f
            if (anaMag[k] >= left && anaMag[k] >= right) {
                lastPeak = k
            }
            regionPeak[k] = lastPeak
        }
        // Backward pass so every bin binds to whichever peak is closer
        var nextPeak = half
        for (k in half downTo 0) {
            val left = if (k > 0) anaMag[k - 1] else -1f
            val right = if (k < half) anaMag[k + 1] else -1f
            if (anaMag[k] >= left && anaMag[k] >= right) {
                nextPeak = k
            } else if (abs(nextPeak - k) < abs(k - regionPeak[k])) {
                regionPeak[k] = nextPeak
            }
        }

        // Step phase accumulators cleanly at shifted harmonic positions
        for (d in 0..half) {
            val srcF = d / ratio
            val srcNearest = srcF.roundToInt().coerceIn(0, half)
            val pk = regionPeak[srcNearest]
            val shiftedBinFreq = trueFreq[pk] * ratio
            phaseAccum[d] = wrapPi(phaseAccum[d] + shiftedBinFreq * expectPhaseStep)
        }

        synMag[0] = anaMag[0]
        synPhase[0] = phaseAccum[0]

        var inEnergy = 1e-8f
        var outEnergy = 1e-8f
        for (d in 1 until half) {
            val srcF = d / ratio
            if (srcF < 0.5f || srcF >= half - 1f) {
                synMag[d] = 0f
                synPhase[d] = phaseAccum[d]
            } else {
                val baseMag = lerpArray(anaMag, srcF)
                val envShifted = lerpArray(envOrig, srcF)
                // Restore original vocal-tract spectral envelope (F1, F2, F3) onto shifted F0 harmonics
                val formantRatioGain = (envOrig[d] / envShifted.coerceAtLeast(1e-5f)).coerceIn(0.18f, 5.5f)
                val finalMag = baseMag * formantRatioGain
                synMag[d] = finalMag

                val srcNearest = srcF.roundToInt().coerceIn(0, half)
                val pk = regionPeak[srcNearest]
                val pkDest = (pk * ratio).roundToInt().coerceIn(0, half)
                val phaseLockOffset = anaPhase[srcNearest] - anaPhase[pk]
                synPhase[d] = phaseAccum[pkDest] + phaseLockOffset

                inEnergy += anaMag[d] * anaMag[d]
                outEnergy += finalMag * finalMag
            }
        }
        synMag[half] = 0f
        synPhase[half] = phaseAccum[half]

        // Preserve natural frame loudness when formant curve reshapes isolated narrow tones
        val loudnessScale = sqrt(inEnergy / outEnergy).coerceIn(0.65f, 1.5f)

        // Inverse FFT + Hann synthesis window
        for (k in 0..half) {
            val m = synMag[k] * (if (k in 1 until half) loudnessScale else 1f)
            val ph = synPhase[k]
            val r = m * cos(ph)
            val im = m * sin(ph)
            real[k] = r
            imag[k] = im
            if (k in 1 until half) {
                real[fftSize - k] = r
                imag[fftSize - k] = -im
            }
        }
        Radix2Fft.fft(real, imag, fftSize, inverse = true)

        // Inverse zero-phase fftShift + Hann synthesis window
        for (i in 0 until half) {
            outFrame[i] = real[i + half] * hann[i]
            outFrame[i + half] = real[i] * hann[i + half]
        }
    }

    fun hannSquareAt(i: Int): Float {
        val h = hann[i]
        return h * h
    }
}

/**
 * Formant-preserving Frequency-Domain Phase Vocoder for whole-clip Manual Pitch Correction.
 * Uses 87.5% Hann overlap (hop = fftSize / 8) with cepstral spectral-envelope restoration
 * and identity phase locking.
 */
object FormantPreservingPhaseVocoder {

    fun process(
        pcm: ShortArray,
        sampleRate: Int,
        channelCount: Int,
        targetRatioAtFrame: (Int) -> Float,
        detectedHzAtFrame: (Int) -> Float
    ): ShortArray {
        val sr = sampleRate.coerceAtLeast(8000).toFloat()
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        if (totalFrames <= 0) return pcm.copyOf()

        val fftSize = if (sr <= 24000f) 1024 else 2048
        val hopSize = fftSize / 8
        val inBuf = FloatArray(fftSize)
        val outBuf = FloatArray(fftSize)

        val outL = FloatArray(totalFrames)
        val outR = if (ch == 2) FloatArray(totalFrames) else outL
        val weight = FloatArray(totalFrames)

        val stateL = FormantPhaseVocoderChannelState(fftSize, hopSize, sr)
        val stateR = if (ch == 2) FormantPhaseVocoderChannelState(fftSize, hopSize, sr) else null

        var frameStart = -(fftSize - hopSize)
        while (frameStart < totalFrames) {
            val center = (frameStart + fftSize / 2).coerceIn(0, totalFrames - 1)
            val ratio = targetRatioAtFrame(center)
            val hz = detectedHzAtFrame(center)

            // Left channel
            for (i in 0 until fftSize) {
                val srcIdx = frameStart + i
                inBuf[i] = if (srcIdx in 0 until totalFrames) pcm[srcIdx * ch] / 32768f else 0f
            }
            stateL.processFrame(inBuf, outBuf, ratio, hz)
            for (i in 0 until fftSize) {
                val dstIdx = frameStart + i
                if (dstIdx in 0 until totalFrames) {
                    outL[dstIdx] += outBuf[i]
                    weight[dstIdx] += stateL.hannSquareAt(i)
                }
            }

            // Right channel (uses identical ratio/pitch contour to preserve stereo imaging)
            if (ch == 2 && stateR != null) {
                for (i in 0 until fftSize) {
                    val srcIdx = frameStart + i
                    inBuf[i] = if (srcIdx in 0 until totalFrames) pcm[srcIdx * 2 + 1] / 32768f else 0f
                }
                stateR.processFrame(inBuf, outBuf, ratio, hz)
                for (i in 0 until fftSize) {
                    val dstIdx = frameStart + i
                    if (dstIdx in 0 until totalFrames) {
                        outR[dstIdx] += outBuf[i]
                    }
                }
            }

            frameStart += hopSize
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
 * Block / real-time Formant-Preserving Frequency-Domain Phase Vocoder pitch shifter for AutoTune.
 */
class StreamingPhaseVocoderPitchShifter(
    sampleRate: Float = 44100f,
    channelCount: Int = 2
) {
    private val sr = sampleRate.coerceAtLeast(8000f)
    private val ch = channelCount.coerceIn(1, 2)
    private val fftSize = 1024
    private val hopSize = 256 // 4x overlap (75%), ~5.8 ms hop

    private val ringCap = 4096
    private val ringMask = ringCap - 1
    private val inRingL = FloatArray(ringCap)
    private val inRingR = FloatArray(ringCap)
    private val outAccumL = FloatArray(ringCap)
    private val outAccumR = FloatArray(ringCap)
    private val outWeight = FloatArray(ringCap)

    private val tmpIn = FloatArray(fftSize)
    private val tmpOut = FloatArray(fftSize)
    private val stateL = FormantPhaseVocoderChannelState(fftSize, hopSize, sr)
    private val stateR = if (ch == 2) FormantPhaseVocoderChannelState(fftSize, hopSize, sr) else null

    private var writePos = 0
    private var readPos = 0
    private var hopCountdown = fftSize
    private var smoothedRatio = 1f
    private var detectedHz = 0f

    fun reset() {
        inRingL.fill(0f)
        inRingR.fill(0f)
        outAccumL.fill(0f)
        outAccumR.fill(0f)
        outWeight.fill(0f)
        stateL.reset()
        stateR?.reset()
        writePos = 0
        readPos = 0
        hopCountdown = fftSize
        smoothedRatio = 1f
        detectedHz = 0f
    }

    fun updateDetectedHz(hz: Float) {
        detectedHz = if (hz in 55f..1050f) hz else 0f
    }

    private fun runHopFrame() {
        val frameStart = writePos - fftSize
        for (i in 0 until fftSize) {
            tmpIn[i] = inRingL[(frameStart + i) and ringMask]
        }
        stateL.processFrame(tmpIn, tmpOut, smoothedRatio, detectedHz)

        val dstStart = readPos
        for (i in 0 until fftSize) {
            val d = (dstStart + i) and ringMask
            outAccumL[d] += tmpOut[i]
            outWeight[d] += stateL.hannSquareAt(i)
        }

        if (ch == 2 && stateR != null) {
            for (i in 0 until fftSize) {
                tmpIn[i] = inRingR[(frameStart + i) and ringMask]
            }
            stateR.processFrame(tmpIn, tmpOut, smoothedRatio, detectedHz)
            for (i in 0 until fftSize) {
                val d = (dstStart + i) and ringMask
                outAccumR[d] += tmpOut[i]
            }
        }
    }

    fun processFrame(inL: Float, inR: Float, targetRatio: Float): Pair<Float, Float> {
        val safeTarget = targetRatio.coerceIn(0.5f, 2.0f)
        smoothedRatio += (safeTarget - smoothedRatio) * 0.025f

        inRingL[writePos] = inL
        if (ch == 2) inRingR[writePos] = inR
        writePos = (writePos + 1) and ringMask

        hopCountdown--
        if (hopCountdown <= 0) {
            runHopFrame()
            hopCountdown = hopSize
        }

        val w = outWeight[readPos]
        val outL: Float
        val outR: Float
        if (w > 1e-4f) {
            val norm = 1f / w
            outL = outAccumL[readPos] * norm
            outR = if (ch == 2) outAccumR[readPos] * norm else outL
        } else {
            outL = inL
            outR = inR
        }
        outAccumL[readPos] = 0f
        outAccumR[readPos] = 0f
        outWeight[readPos] = 0f
        readPos = (readPos + 1) and ringMask

        return outL to outR
    }
}
