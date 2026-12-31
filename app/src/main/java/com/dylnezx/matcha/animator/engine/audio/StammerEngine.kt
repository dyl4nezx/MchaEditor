package com.dylnezx.matcha.animator.engine.audio

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Matcher strategies modeled after Firepal/stammer:
 * - [BASIC]: Closest single carrier frame by cosine similarity (frame reuse allowed).
 * - [WEIGHTED]: Applies IEC 61672 A-weighting to spectra before matching for clearer vocal formants.
 * - [UNIQUE]: Uses each carrier frame at most once (truncates output if modulator is longer than carrier).
 * - [COMBINATION]: Blends the top matching carrier frames linearly to approximate each modulator spectrum.
 */
enum class StammerMatcherMode(val label: String, val description: String) {
    BASIC("Basic", "Best single frame match (reuses clips)"),
    WEIGHTED("Weighted", "A-weighted spectrum for clearer vocals"),
    UNIQUE("Unique", "Each carrier frame used at most once"),
    COMBINATION("Combo", "Blends top 3 carrier frames per slice")
}

data class StammerConfig(
    val mode: StammerMatcherMode = StammerMatcherMode.WEIGHTED,
    val frameLengthMs: Int = 80,
    val bandCount: Int = 32,
    val crossfadeMs: Int = 6,
    val normalizeVolume: Boolean = true,
    val combinationCount: Int = 3
)

data class StammerProgress(
    val stage: String,
    val fraction: Float,
    val detail: String = ""
)

data class StammerFrameMatch(
    val modulatorFrameIndex: Int,
    val carrierFrameIndices: IntArray,
    val carrierWeights: FloatArray,
    val primaryCarrierStartMs: Long,
    val volumeScale: Float
)

data class StammerResult(
    val outputPcm: ShortArray,
    val sampleRate: Int,
    val channelCount: Int,
    val frameLengthMs: Long,
    val modulatorDurationMs: Long,
    val carrierDurationMs: Long,
    val videoTimeRemapMs: List<Long>,
    val matches: List<StammerFrameMatch>
)

/**
 * Kotlin implementation of the Firepal/stammer granular spectral frame-matching algorithm.
 *
 * Slices both carrier and modulator audio into equal-duration frames, runs a Hann-windowed
 * Radix-2 FFT on each frame, groups magnitudes into Mel-like psychoacoustic frequency bins,
 * matches modulator frames to carrier frames by volume-invariant cosine similarity (optionally
 * A-weighted, unique, or top-K linear combination), scales each matched frame's RMS volume to
 * match the modulator, and crossfades frame boundaries cleanly.
 */
object StammerEngine {

    private const val EPS = 1e-9f
    private const val MAX_COMBINATION_K = 4

    /**
     * Converts mono float audio to interleaved PCM16 (mono or stereo) after resampling
     * with simple linear interpolation when sample rates differ.
     */
    fun toMonoFloatResampled(
        pcm: ShortArray,
        srcSampleRate: Int,
        srcChannels: Int,
        targetSampleRate: Int
    ): FloatArray {
        val ch = srcChannels.coerceIn(1, 8)
        val srcFrames = pcm.size / ch
        if (srcFrames <= 0 || srcSampleRate <= 0 || targetSampleRate <= 0) return FloatArray(0)

        val mono = FloatArray(srcFrames)
        val invScale = 1f / (32768f * ch)
        for (i in 0 until srcFrames) {
            var sum = 0f
            val base = i * ch
            for (c in 0 until ch) {
                sum += pcm[base + c].toFloat()
            }
            mono[i] = sum * invScale
        }

        if (srcSampleRate == targetSampleRate) return mono

        val ratio = srcSampleRate.toDouble() / targetSampleRate.toDouble()
        val dstFrames = (srcFrames / ratio).roundToInt().coerceAtLeast(1)
        val out = FloatArray(dstFrames)
        val lastIdx = srcFrames - 1
        for (i in 0 until dstFrames) {
            val pos = i * ratio
            val idx0 = pos.toInt().coerceIn(0, lastIdx)
            val idx1 = min(idx0 + 1, lastIdx)
            val frac = (pos - idx0).toFloat()
            out[i] = mono[idx0] * (1f - frac) + mono[idx1] * frac
        }
        return out
    }

    /**
     * IEC 61672-1 A-weighting amplitude gain (linear, clamped safely) for frequency [freqHz].
     */
    fun aWeightGain(freqHz: Float): Float {
        if (freqHz <= 1f) return 0f
        val f2 = freqHz.toDouble() * freqHz.toDouble()
        val c1 = 12194.0 * 12194.0
        val c2 = 20.6 * 20.6
        val c3 = 107.7 * 107.7
        val c4 = 737.9 * 737.9
        val num = c1 * f2 * f2
        val den = (f2 + c2) * sqrt((f2 + c3) * (f2 + c4)) * (f2 + c1)
        val ra = if (den > 0.0) num / den else 0.0
        val db = 20.0 * log10(ra.coerceAtLeast(1e-12)) + 2.0
        return 10.0.pow(db / 20.0).toFloat().coerceIn(0.01f, 4.0f)
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    /**
     * Precomputes Mel-spaced bin ranges over FFT magnitude indices [1..fftSize/2].
     */
    internal fun buildMelBinEdges(fftSize: Int, sampleRate: Int, bandCount: Int): IntArray {
        val nyquist = sampleRate / 2.0
        val maxBin = fftSize / 2
        val minMel = hzToMel(40.0)
        val maxMel = hzToMel(min(nyquist, 16000.0).coerceAtLeast(200.0))
        val safeBands = bandCount.coerceIn(8, 128)
        val edges = IntArray(safeBands + 1)
        for (i in 0..safeBands) {
            val mel = minMel + (maxMel - minMel) * (i.toDouble() / safeBands)
            val hz = melToHz(mel)
            val bin = ((hz / nyquist) * maxBin).roundToInt().coerceIn(1, maxBin)
            edges[i] = bin
        }
        // Guarantee monotonic strictly covering bins
        for (i in 1..safeBands) {
            if (edges[i] < edges[i - 1]) edges[i] = edges[i - 1]
        }
        edges[0] = 1
        edges[safeBands] = maxBin
        return edges
    }

    private fun nextPow2(x: Int): Int {
        var n = 64
        while (n < x && n < 8192) n = n shl 1
        return n
    }

    private fun buildHannWindow(size: Int): FloatArray {
        if (size <= 1) return FloatArray(size) { 1f }
        return FloatArray(size) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (size - 1)))).toFloat()
        }
    }

    private fun computeFrameRms(samples: FloatArray, start: Int, len: Int): Float {
        var sumSq = 0.0
        val end = min(start + len, samples.size)
        val count = (end - start).coerceAtLeast(1)
        for (i in start until end) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        return sqrt(sumSq / count).toFloat()
    }

    private fun extractBinnedSpectrum(
        samples: FloatArray,
        start: Int,
        frameLen: Int,
        fftSize: Int,
        window: FloatArray,
        real: FloatArray,
        imag: FloatArray,
        binEdges: IntArray,
        aWeights: FloatArray?,
        outBands: FloatArray
    ) {
        real.fill(0f)
        imag.fill(0f)
        val copyLen = min(frameLen, samples.size - start).coerceAtLeast(0)
        for (i in 0 until copyLen) {
            real[i] = samples[start + i] * window[i]
        }
        radix2Fft(real, imag, fftSize)

        val bandCount = outBands.size
        for (b in 0 until bandCount) {
            val lo = binEdges[b]
            val hi = max(binEdges[b + 1], lo + 1).coerceAtMost(fftSize / 2)
            var sum = 0f
            var count = 0
            for (k in lo until hi) {
                val re = real[k]
                val im = imag[k]
                var mag = sqrt(re * re + im * im)
                if (aWeights != null) {
                    mag *= aWeights[k]
                }
                sum += mag
                count++
            }
            outBands[b] = if (count > 0) sum / count else 0f
        }
    }

    /**
     * In-place iterative Cooley-Tukey Radix-2 forward FFT.
     */
    internal fun radix2Fft(real: FloatArray, imag: FloatArray, n: Int) {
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
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len
            val wStepR = cos(angle).toFloat()
            val wStepI = sin(angle).toFloat()
            var start = 0
            while (start < n) {
                var wr = 1f
                var wi = 0f
                for (k in 0 until half) {
                    val i1 = start + k
                    val i2 = i1 + half
                    val xr = real[i2] * wr - imag[i2] * wi
                    val xi = real[i2] * wi + imag[i2] * wr
                    real[i2] = real[i1] - xr
                    imag[i2] = imag[i1] - xi
                    real[i1] += xr
                    imag[i1] += xi
                    val nwr = wr * wStepR - wi * wStepI
                    wi = wr * wStepI + wi * wStepR
                    wr = nwr
                }
                start += len
            }
            len = len shl 1
        }
    }

    private fun vectorNorm(v: FloatArray): Float {
        var sum = 0.0
        for (x in v) sum += x.toDouble() * x.toDouble()
        return sqrt(sum).toFloat()
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    /**
     * Runs the complete Stammer matching & synthesis pipeline on decoded PCM buffers.
     */
    suspend fun process(
        carrierPcm: ShortArray,
        carrierSampleRate: Int,
        carrierChannels: Int,
        modulatorPcm: ShortArray,
        modulatorSampleRate: Int,
        modulatorChannels: Int,
        config: StammerConfig = StammerConfig(),
        targetSampleRate: Int = 44100,
        onProgress: ((StammerProgress) -> Unit)? = null
    ): StammerResult {
        val sr = targetSampleRate.coerceIn(16000, 48000)
        onProgress?.invoke(StammerProgress("Preparing audio streams...", 0.25f))

        val carrierMono = toMonoFloatResampled(carrierPcm, carrierSampleRate, carrierChannels, sr)
        val modMono = toMonoFloatResampled(modulatorPcm, modulatorSampleRate, modulatorChannels, sr)
        require(carrierMono.isNotEmpty()) { "Carrier video has no decodable audio samples." }
        require(modMono.isNotEmpty()) { "Modulator input has no decodable audio samples." }
        coroutineContext.ensureActive()

        val carrierDurMs = (carrierMono.size * 1000L) / sr
        val modDurMs = (modMono.size * 1000L) / sr

        // Match Firepal/stammer rule: clamp frame length to at most 1/3 of either duration
        val maxFrameMs = min(carrierDurMs, modDurMs) / 3L
        val effectiveFrameMs = config.frameLengthMs.toLong()
            .coerceAtLeast(20L)
            .let { if (maxFrameMs >= 20L) min(it, maxFrameMs) else it }
            .coerceAtLeast(10L)

        val frameSamples = ((sr * effectiveFrameMs) / 1000L).toInt().coerceIn(64, sr)
        val carrierFrameCount = (carrierMono.size / frameSamples).coerceAtLeast(1)
        val rawModFrameCount = (modMono.size / frameSamples).coerceAtLeast(1)
        val outputFrameCount = if (config.mode == StammerMatcherMode.UNIQUE) {
            min(rawModFrameCount, carrierFrameCount)
        } else {
            rawModFrameCount
        }

        val fftSize = nextPow2(frameSamples)
        val window = buildHannWindow(frameSamples)
        val bandCount = config.bandCount.coerceIn(8, 96)
        val binEdges = buildMelBinEdges(fftSize, sr, bandCount)
        val aWeights = if (config.mode == StammerMatcherMode.WEIGHTED) {
            FloatArray(fftSize / 2 + 1) { k ->
                aWeightGain(k.toFloat() * sr / fftSize.toFloat())
            }
        } else {
            null
        }

        val real = FloatArray(fftSize)
        val imag = FloatArray(fftSize)

        // 1. Analyze carrier frames
        onProgress?.invoke(
            StammerProgress(
                stage = "Analyzing carrier spectra...",
                fraction = 0.35f,
                detail = "$carrierFrameCount frames"
            )
        )
        val carrierBands = Array(carrierFrameCount) { FloatArray(bandCount) }
        val carrierNorms = FloatArray(carrierFrameCount)
        val carrierRms = FloatArray(carrierFrameCount)
        for (i in 0 until carrierFrameCount) {
            if (i % 16 == 0) {
                coroutineContext.ensureActive()
                val frac = 0.35f + 0.12f * (i.toFloat() / carrierFrameCount)
                onProgress?.invoke(
                    StammerProgress("Analyzing carrier spectra...", frac, "Frame ${i + 1} / $carrierFrameCount")
                )
            }
            val start = i * frameSamples
            carrierRms[i] = computeFrameRms(carrierMono, start, frameSamples)
            extractBinnedSpectrum(carrierMono, start, frameSamples, fftSize, window, real, imag, binEdges, aWeights, carrierBands[i])
            carrierNorms[i] = vectorNorm(carrierBands[i])
        }

        // Pre-normalize carrier vectors for ultra-fast cosine similarity
        val carrierUnit = Array(carrierFrameCount) { i ->
            val norm = carrierNorms[i]
            val src = carrierBands[i]
            if (norm > EPS) FloatArray(bandCount) { b -> src[b] / norm } else FloatArray(bandCount)
        }

        // 2. Analyze modulator frames
        onProgress?.invoke(
            StammerProgress(
                stage = "Analyzing modulator spectra...",
                fraction = 0.48f,
                detail = "$outputFrameCount frames"
            )
        )
        val modBands = Array(outputFrameCount) { FloatArray(bandCount) }
        val modNorms = FloatArray(outputFrameCount)
        val modRms = FloatArray(outputFrameCount)
        for (j in 0 until outputFrameCount) {
            if (j % 16 == 0) {
                coroutineContext.ensureActive()
                val frac = 0.48f + 0.10f * (j.toFloat() / outputFrameCount)
                onProgress?.invoke(
                    StammerProgress("Analyzing modulator spectra...", frac, "Frame ${j + 1} / $outputFrameCount")
                )
            }
            val start = j * frameSamples
            modRms[j] = computeFrameRms(modMono, start, frameSamples)
            extractBinnedSpectrum(modMono, start, frameSamples, fftSize, window, real, imag, binEdges, aWeights, modBands[j])
            modNorms[j] = vectorNorm(modBands[j])
        }

        // 3. Match each modulator frame to carrier frame(s)
        val usedCarrier = if (config.mode == StammerMatcherMode.UNIQUE) BooleanArray(carrierFrameCount) else null
        val comboK = config.combinationCount.coerceIn(2, min(MAX_COMBINATION_K, carrierFrameCount))
        val matches = ArrayList<StammerFrameMatch>(outputFrameCount)
        val videoTimeRemapMs = ArrayList<Long>(outputFrameCount)
        val unitMod = FloatArray(bandCount)
        val topIdx = IntArray(comboK)
        val topSim = FloatArray(comboK)

        for (j in 0 until outputFrameCount) {
            if (j % 8 == 0 || j == outputFrameCount - 1) {
                coroutineContext.ensureActive()
                val frac = 0.58f + 0.22f * ((j + 1).toFloat() / outputFrameCount)
                onProgress?.invoke(
                    StammerProgress("Matching frames (${config.mode.label})...", frac, "${j + 1} / $outputFrameCount")
                )
            }

            val mNorm = modNorms[j]
            val mVec = modBands[j]
            val mLevel = modRms[j]

            val selectedIndices: IntArray
            val selectedWeights: FloatArray

            if (mNorm <= EPS || mLevel <= 1e-5f) {
                // Silent modulator frame: pick quietest available carrier frame
                var quietIdx = 0
                var quietRms = Float.MAX_VALUE
                for (i in 0 until carrierFrameCount) {
                    if (usedCarrier != null && usedCarrier[i]) continue
                    if (carrierRms[i] < quietRms) {
                        quietRms = carrierRms[i]
                        quietIdx = i
                    }
                }
                usedCarrier?.set(quietIdx, true)
                selectedIndices = intArrayOf(quietIdx)
                selectedWeights = floatArrayOf(1f)
            } else {
                for (b in 0 until bandCount) unitMod[b] = mVec[b] / mNorm

                if (config.mode == StammerMatcherMode.COMBINATION && comboK > 1) {
                    topIdx.fill(0)
                    topSim.fill(-2f)
                    for (i in 0 until carrierFrameCount) {
                        if (carrierNorms[i] <= EPS) continue
                        val sim = dot(unitMod, carrierUnit[i])
                        // Insert into small sorted top-K list
                        var pos = comboK - 1
                        if (sim > topSim[pos]) {
                            while (pos > 0 && sim > topSim[pos - 1]) {
                                topSim[pos] = topSim[pos - 1]
                                topIdx[pos] = topIdx[pos - 1]
                                pos--
                            }
                            topSim[pos] = sim
                            topIdx[pos] = i
                        }
                    }
                    // Weight positive similarities sharply (softmax-like emphasis on best match)
                    val weights = FloatArray(comboK)
                    var wSum = 0f
                    val best = topSim[0].coerceAtLeast(0f)
                    for (k in 0 until comboK) {
                        val s = topSim[k]
                        val w = if (s > -1f) exp(((s - best) * 6f).toDouble()).toFloat() else 0f
                        weights[k] = w
                        wSum += w
                    }
                    if (wSum > EPS) {
                        for (k in 0 until comboK) weights[k] /= wSum
                    } else {
                        weights[0] = 1f
                    }
                    selectedIndices = topIdx.copyOf()
                    selectedWeights = weights
                } else {
                    var bestIdx = -1
                    var bestSim = -2f
                    for (i in 0 until carrierFrameCount) {
                        if (usedCarrier != null && usedCarrier[i]) continue
                        if (carrierNorms[i] <= EPS) continue
                        val sim = dot(unitMod, carrierUnit[i])
                        if (sim > bestSim) {
                            bestSim = sim
                            bestIdx = i
                        }
                    }
                    if (bestIdx < 0) {
                        // Fallback if all remaining carrier frames are silent
                        for (i in 0 until carrierFrameCount) {
                            if (usedCarrier != null && usedCarrier[i]) continue
                            bestIdx = i
                            break
                        }
                    }
                    if (bestIdx < 0) bestIdx = 0
                    usedCarrier?.set(bestIdx, true)
                    selectedIndices = intArrayOf(bestIdx)
                    selectedWeights = floatArrayOf(1f)
                }
            }

            // Compute combined carrier RMS so linear volume scaling matches Firepal/stammer
            var blendedRms = 0f
            for (k in selectedIndices.indices) {
                blendedRms += carrierRms[selectedIndices[k]] * selectedWeights[k]
            }
            val volumeScale = if (config.normalizeVolume) {
                if (blendedRms > 1e-5f) (mLevel / blendedRms).coerceIn(0f, 8f) else 0f
            } else {
                1f
            }

            val primaryIdx = selectedIndices[0]
            val primaryStartMs = (primaryIdx.toLong() * frameSamples * 1000L) / sr
            videoTimeRemapMs.add(primaryStartMs)
            matches.add(
                StammerFrameMatch(
                    modulatorFrameIndex = j,
                    carrierFrameIndices = selectedIndices,
                    carrierWeights = selectedWeights,
                    primaryCarrierStartMs = primaryStartMs,
                    volumeScale = volumeScale
                )
            )
        }

        // 4. Synthesize time-domain output with smooth boundary crossfade
        onProgress?.invoke(StammerProgress("Synthesizing Stammer audio...", 0.84f, "Rendering WAV"))
        val totalOutSamples = outputFrameCount * frameSamples
        val outFloat = FloatArray(totalOutSamples)
        val fadeSamples = ((sr * config.crossfadeMs.coerceIn(0, 40)) / 1000)
            .coerceAtMost(frameSamples / 4)

        val frameScratch = FloatArray(frameSamples)
        for (j in 0 until outputFrameCount) {
            if (j % 32 == 0) coroutineContext.ensureActive()
            val match = matches[j]
            frameScratch.fill(0f)

            for (k in match.carrierFrameIndices.indices) {
                val cStart = match.carrierFrameIndices[k] * frameSamples
                val w = match.carrierWeights[k] * match.volumeScale
                if (abs(w) <= EPS) continue
                val avail = min(frameSamples, carrierMono.size - cStart).coerceAtLeast(0)
                for (s in 0 until avail) {
                    frameScratch[s] += carrierMono[cStart + s] * w
                }
            }

            val outStart = j * frameSamples
            for (s in 0 until frameSamples) {
                var gain = 1f
                if (fadeSamples > 0) {
                    if (s < fadeSamples) {
                        gain = s.toFloat() / fadeSamples
                    } else if (s >= frameSamples - fadeSamples) {
                        gain = (frameSamples - 1 - s).toFloat() / fadeSamples
                    }
                }
                outFloat[outStart + s] = frameScratch[s] * gain
            }
        }

        // Soft-limit / prevent clipping
        var peak = 0f
        for (s in outFloat) {
            val a = abs(s)
            if (a > peak) peak = a
        }
        val masterGain = if (peak > 0.96f) 0.96f / peak else 1f
        val outputPcm = ShortArray(totalOutSamples) { i ->
            (outFloat[i] * masterGain * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }

        val actualOutDurMs = (totalOutSamples * 1000L) / sr
        return StammerResult(
            outputPcm = outputPcm,
            sampleRate = sr,
            channelCount = 1,
            frameLengthMs = effectiveFrameMs,
            modulatorDurationMs = actualOutDurMs,
            carrierDurationMs = carrierDurMs,
            videoTimeRemapMs = videoTimeRemapMs,
            matches = matches
        )
    }
}
