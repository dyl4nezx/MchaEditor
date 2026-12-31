package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class AudioBpmInspectionResult(
    val detectedBpm: Float = 0f,
    val isAcidized: Boolean = false,
    val acidBpm: Float = 0f,
    val acidBeats: Int = 0,
    val durationMs: Long = 0L
)

/**
 * Automatic tempo (BPM) detector supporting all audio formats decoded via [AcidWavParser]
 * or [AudioDecoder] (MP3, M4A/AAC, OGG, FLAC, Opus, WAV, extracted video audio, etc.).
 */
object AudioBpmDetector {

    private const val MIN_ANALYSIS_DURATION_MS = 1200L
    private const val MAX_ANALYSIS_DURATION_MS = 30_000L
    private const val MIN_BPM = 60.0
    private const val MAX_BPM = 185.0

    fun inspectAudioUri(context: Context, uri: Uri): AudioBpmInspectionResult {
        val acidInfo = AcidWavParser.inspectUri(context, uri)
        var durationMs = if (acidInfo.isWav && acidInfo.durationMs > 0L) {
            acidInfo.durationMs.coerceAtLeast(100L)
        } else {
            queryDurationMs(context, uri)
        }

        if (acidInfo.isAcidized && acidInfo.acidBpm in 20f..350f) {
            return AudioBpmInspectionResult(
                detectedBpm = acidInfo.acidBpm,
                isAcidized = true,
                acidBpm = acidInfo.acidBpm,
                acidBeats = acidInfo.numBeats,
                durationMs = durationMs.coerceAtLeast(100L)
            )
        }

        val decoded: DecodedAudio? = try {
            if (acidInfo.isWav) {
                AcidWavParser.decodeWavUri(context, uri).second
                    ?: AudioDecoder(context).decodeAudioToPcm(uri, maxDurationMs = MAX_ANALYSIS_DURATION_MS)
            } else {
                AudioDecoder(context).decodeAudioToPcm(uri, maxDurationMs = MAX_ANALYSIS_DURATION_MS)
            }
        } catch (_: Exception) {
            null
        }

        if (decoded != null && decoded.pcm.isNotEmpty() && durationMs <= 0L) {
            val frames = decoded.pcm.size / decoded.channelCount.coerceIn(1, 2)
            if (decoded.sampleRate > 0 && frames > 0) {
                durationMs = ((frames * 1000L) / decoded.sampleRate).coerceAtLeast(100L)
            }
        }

        val detectedBpm = if (decoded != null && decoded.pcm.isNotEmpty()) {
            detectBpmFromPcm(
                pcm = decoded.pcm,
                sampleRate = decoded.sampleRate,
                channelCount = decoded.channelCount
            )
        } else {
            0f
        }

        return AudioBpmInspectionResult(
            detectedBpm = detectedBpm,
            isAcidized = false,
            acidBpm = 0f,
            acidBeats = 0,
            durationMs = durationMs
        )
    }

    private fun queryDurationMs(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Detects musical tempo in BPM from interleaved 16-bit PCM audio using a
     * dual-band log-energy onset strength envelope and unbiased autocorrelation
     * with harmonic reinforcement and perceptual tempo weighting.
     *
     * Returns 0f if the buffer is too short (< 1.2s) or silent.
     */
    fun detectBpmFromPcm(
        pcm: ShortArray,
        sampleRate: Int,
        channelCount: Int
    ): Float {
        if (pcm.isEmpty() || sampleRate <= 0) return 0f
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        val maxFrames = ((sampleRate.toLong() * MAX_ANALYSIS_DURATION_MS) / 1000L).toInt()
        val analyzeFrames = minOf(totalFrames, maxFrames)
        val durationMs = (analyzeFrames * 1000L) / sampleRate
        if (durationMs < MIN_ANALYSIS_DURATION_MS || analyzeFrames < sampleRate) return 0f

        // Check signal RMS to reject silence
        var sumSq = 0.0
        val rmsStride = max(1, analyzeFrames / 8000)
        var rmsCount = 0
        var fIdx = 0
        while (fIdx < analyzeFrames) {
            val s = if (ch == 1) {
                pcm[fIdx] / 32768.0
            } else {
                (pcm[fIdx * 2] + pcm[fIdx * 2 + 1]) * 0.5 / 32768.0
            }
            sumSq += s * s
            rmsCount++
            fIdx += rmsStride
        }
        val rms = if (rmsCount > 0) sqrt(sumSq / rmsCount) else 0.0
        if (rms < 1e-4) return 0f

        // ~200 Hz onset envelope resolution (~5ms hop)
        val hopFrames = (sampleRate / 200).coerceAtLeast(32)
        val envRate = sampleRate.toDouble() / hopFrames
        val envFrames = analyzeFrames / hopFrames
        if (envFrames < 160) return 0f

        // 1-pole crossover around ~250 Hz to separate kick/bass transients from snare/hi-hat transients
        val lpCoeff = exp(-2.0 * Math.PI * 250.0 / sampleRate).toFloat()
        var lpState = 0f
        var prevLowLog = 0f
        var prevHighLog = 0f

        val rawFlux = FloatArray(envFrames)
        for (h in 0 until envFrames) {
            val baseFrame = h * hopFrames
            var lowEnergySum = 0.0
            var highEnergySum = 0.0
            for (k in 0 until hopFrames) {
                val frame = baseFrame + k
                val mono = if (ch == 1) {
                    pcm[frame] / 32768f
                } else {
                    (pcm[frame * 2] + pcm[frame * 2 + 1]) * 0.5f / 32768f
                }
                lpState = lpCoeff * lpState + (1f - lpCoeff) * mono
                val hp = mono - lpState
                lowEnergySum += lpState * lpState
                highEnergySum += hp * hp
            }
            val lowMean = (lowEnergySum / hopFrames).toFloat()
            val highMean = (highEnergySum / hopFrames).toFloat()
            val lowLog = ln(1f + 40f * lowMean)
            val highLog = ln(1f + 40f * highMean)
            val dLow = max(0f, lowLog - prevLowLog)
            val dHigh = max(0f, highLog - prevHighLog)
            prevLowLog = lowLog
            prevHighLog = highLog
            rawFlux[h] = if (h == 0) 0f else dLow * 1.25f + dHigh
        }

        // Local adaptive threshold (moving average over ~0.35s)
        val meanHalfWin = (0.175 * envRate).roundToInt().coerceIn(4, 50)
        val prefix = FloatArray(envFrames + 1)
        for (i in 0 until envFrames) {
            prefix[i + 1] = prefix[i] + rawFlux[i]
        }
        val onset = FloatArray(envFrames)
        var onsetEnergy = 0.0
        for (i in 0 until envFrames) {
            val lo = (i - meanHalfWin).coerceAtLeast(0)
            val hi = (i + meanHalfWin).coerceAtMost(envFrames - 1)
            val localMean = (prefix[hi + 1] - prefix[lo]) / (hi - lo + 1)
            val v = max(0f, rawFlux[i] - localMean * 0.9f)
            onset[i] = v
            onsetEnergy += v * v
        }
        if (onsetEnergy <= 1e-8) return 0f

        // Compute unbiased autocorrelation for lags covering down to MIN_BPM / 2 (2-beat check)
        val minLag = ((envRate * 60.0) / MAX_BPM).toInt().coerceAtLeast(4) - 2
        val maxCandidateLag = ((envRate * 60.0) / MIN_BPM).toInt() + 2
        val maxAcfLag = minOf(envFrames - 4, maxCandidateLag * 2 + 2)
        if (maxAcfLag <= minLag + 4) return 0f

        val acf = DoubleArray(maxAcfLag + 1)
        var zeroLag = 0.0
        for (i in 0 until envFrames) {
            zeroLag += onset[i] * onset[i]
        }
        val normZero = (zeroLag / envFrames).coerceAtLeast(1e-9)
        acf[0] = 1.0

        for (lag in minLag.coerceAtLeast(1)..maxAcfLag) {
            val overlap = envFrames - lag
            if (overlap <= 0) break
            var sum = 0.0
            for (i in 0 until overlap) {
                sum += onset[i] * onset[i + lag]
            }
            acf[lag] = (sum / overlap) / normZero
        }

        fun acfAt(lagExact: Double): Double {
            if (lagExact < 1.0 || lagExact >= maxAcfLag - 1) return 0.0
            val i0 = lagExact.toInt()
            val frac = lagExact - i0
            return acf[i0] * (1.0 - frac) + acf[i0 + 1] * frac
        }

        fun scoreBpm(bpm: Double): Double {
            val lag = (envRate * 60.0) / bpm
            val s1 = acfAt(lag)
            val s2 = if (lag * 2.0 < maxAcfLag - 1) acfAt(lag * 2.0) else s1 * 0.5
            // Mild Gaussian perceptual prior centered near 118 BPM prevents 0.5x/2x octave ties
            val z = (bpm - 118.0) / 45.0
            val prior = 0.72 + 0.28 * exp(-0.5 * z * z)
            return (s1 + 0.45 * s2) * prior
        }

        var bestBpm = 120.0
        var bestScore = Double.NEGATIVE_INFINITY
        var bpm = MIN_BPM
        while (bpm <= MAX_BPM + 1e-6) {
            val sc = scoreBpm(bpm)
            if (sc > bestScore) {
                bestScore = sc
                bestBpm = bpm
            }
            bpm += 0.5
        }

        if (bestScore <= 0.02) return 0f

        // Fine refinement in +/- 1.5 BPM window
        var refinedBpm = bestBpm
        var refinedScore = bestScore
        var cand = (bestBpm - 1.5).coerceAtLeast(MIN_BPM)
        val endCand = (bestBpm + 1.5).coerceAtMost(MAX_BPM)
        while (cand <= endCand + 1e-6) {
            val sc = scoreBpm(cand)
            if (sc > refinedScore) {
                refinedScore = sc
                refinedBpm = cand
            }
            cand += 0.1
        }

        val nearestInt = round(refinedBpm)
        val finalBpm = if (abs(refinedBpm - nearestInt) <= 0.30) {
            nearestInt.toFloat()
        } else {
            (refinedBpm * 10.0).roundToInt() / 10f
        }
        return finalBpm.coerceIn(20f, 350f)
    }
}
