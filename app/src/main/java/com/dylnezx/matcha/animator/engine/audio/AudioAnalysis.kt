package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.WAVEFORM_ALL_AUDIO_ID
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import com.dylnezx.matcha.animator.data.model.findLayerRecursive
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.data.model.linkedSourceTimeMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Result of querying spectrum bands with optional peak-hold markers.
 */
data class SpectrumSample(
    val levels: FloatArray,
    val peaks: FloatArray
)

/**
 * Time-indexed offline audio analysis containing per-frame RMS loudness, spectral flux (onset/beat strength),
 * and log-spaced FFT spectral bands (default 100 fps, 64 bands from 20 Hz to 16 kHz).
 *
 * Frame lookups, release smoothing, and peak-hold are purely deterministic functions of [sourceMs],
 * guaranteeing identical output across preview playback, timeline scrubbing, and video export.
 */
class AudioAnalysis(
    val frameRateHz: Float,
    val bandCount: Int,
    val rms: FloatArray,
    val flux: FloatArray,
    val bands: ByteArray, // size = frameCount * bandCount, quantized 0..255 (dB mapped)
    val durationMs: Long,
    val sampleRate: Int = 44100,
    val minFreqHz: Float = AudioAnalyzer.ANALYSIS_MIN_HZ,
    val maxFreqHz: Float = AudioAnalyzer.ANALYSIS_MAX_HZ
) {
    val frameCount: Int get() = rms.size
    val hopMs: Float get() = if (frameRateHz > 0f) 1000f / frameRateHz else 10f

    fun frameAt(sourceMs: Long): Int {
        if (rms.isEmpty()) return 0
        return ((sourceMs.coerceAtLeast(0L) * frameRateHz) / 1000f).toInt().coerceIn(0, frameCount - 1)
    }

    private fun exactFrameAt(sourceMs: Long): Float {
        if (rms.isEmpty()) return 0f
        return ((sourceMs.coerceAtLeast(0L) * frameRateHz) / 1000f).coerceIn(0f, (frameCount - 1).toFloat())
    }

    fun getBandLevel(frame: Int, band: Int): Float {
        if (bands.isEmpty() || frameCount <= 0 || bandCount <= 0) return 0f
        val safeFrame = frame.coerceIn(0, frameCount - 1)
        val safeBand = band.coerceIn(0, bandCount - 1)
        val idx = safeFrame * bandCount + safeBand
        if (idx < 0 || idx >= bands.size) return 0f
        return (bands[idx].toInt() and 0xFF) / 255f
    }

    private fun getInterpolatedBandLevel(fExact: Float, band: Int): Float {
        val f0 = fExact.toInt().coerceIn(0, frameCount - 1)
        val f1 = (f0 + 1).coerceIn(0, frameCount - 1)
        val frac = (fExact - f0).coerceIn(0f, 1f)
        val v0 = getBandLevel(f0, band)
        val v1 = getBandLevel(f1, band)
        return v0 + (v1 - v0) * frac
    }

    private fun getInterpolatedArrayValue(arr: FloatArray, fExact: Float): Float {
        if (arr.isEmpty()) return 0f
        val f0 = fExact.toInt().coerceIn(0, arr.size - 1)
        val f1 = (f0 + 1).coerceIn(0, arr.size - 1)
        val frac = (fExact - f0).coerceIn(0f, 1f)
        return arr[f0] + (arr[f1] - arr[f0]) * frac
    }

    fun level(
        sourceMs: Long,
        band: Int,
        releaseMs: Float = 180f
    ): Float {
        if (bands.isEmpty() || bandCount <= 0 || sourceMs < 0L) return 0f
        val safeBand = band.coerceIn(0, bandCount - 1)
        val fExact = exactFrameAt(sourceMs)
        val curr = getInterpolatedBandLevel(fExact, safeBand)
        val safeRelease = releaseMs.coerceAtLeast(0f)
        if (safeRelease < 1f) return curr

        val f0 = fExact.toInt().coerceIn(0, frameCount - 1)
        val back = ((safeRelease * 2.5f) / hopMs).toInt().coerceIn(0, 45)
        var best = curr
        for (i in 1..back) {
            val idx = f0 - i
            if (idx < 0) break
            val dt = (fExact - idx) * hopMs
            val decay = exp((-dt / safeRelease).toDouble()).toFloat()
            val v = getBandLevel(idx, safeBand) * decay
            if (v > best) best = v
        }
        return best.coerceIn(0f, 1f)
    }

    fun rmsLevel(
        sourceMs: Long,
        releaseMs: Float = 120f
    ): Float {
        if (rms.isEmpty() || sourceMs < 0L) return 0f
        val fExact = exactFrameAt(sourceMs)
        val curr = getInterpolatedArrayValue(rms, fExact)
        val safeRelease = releaseMs.coerceAtLeast(0f)
        if (safeRelease < 1f) return curr.coerceIn(0f, 1f)

        val f0 = fExact.toInt().coerceIn(0, frameCount - 1)
        val back = ((safeRelease * 2.5f) / hopMs).toInt().coerceIn(0, 45)
        var best = curr
        for (i in 1..back) {
            val idx = f0 - i
            if (idx < 0) break
            val dt = (fExact - idx) * hopMs
            val decay = exp((-dt / safeRelease).toDouble()).toFloat()
            val v = rms[idx] * decay
            if (v > best) best = v
        }
        return best.coerceIn(0f, 1f)
    }

    fun fluxLevel(sourceMs: Long, releaseMs: Float = 90f): Float {
        if (flux.isEmpty() || sourceMs < 0L) return 0f
        val fExact = exactFrameAt(sourceMs)
        val curr = getInterpolatedArrayValue(flux, fExact)
        val safeRelease = releaseMs.coerceAtLeast(0f)
        if (safeRelease < 1f) return curr.coerceIn(0f, 1f)

        val f0 = fExact.toInt().coerceIn(0, frameCount - 1)
        val back = ((safeRelease * 2.0f) / hopMs).toInt().coerceIn(0, 25)
        var best = curr
        for (i in 1..back) {
            val idx = f0 - i
            if (idx < 0) break
            val dt = (fExact - idx) * hopMs
            val decay = exp((-dt / safeRelease).toDouble()).toFloat()
            val v = flux[idx] * decay
            if (v > best) best = v
        }
        return best.coerceIn(0f, 1f)
    }

    /**
     * Avee-style logarithmic frequency spectrum query at [sourceMs] with deterministic release smoothing,
     * noise-floor threshold gating, sensitivity scaling, and optional deterministic peak-hold markers.
     */
    fun bandsAt(
        sourceMs: Long,
        barCount: Int,
        lowHz: Float = this.minFreqHz,
        highHz: Float = this.maxFreqHz,
        sensitivityPct: Float = 100f,
        thresholdPct: Float = 10f,
        releaseMs: Float = 180f,
        peakHoldPct: Float = 0f,
        volumeScale: Float = 1f
    ): SpectrumSample {
        val safeCount = barCount.coerceIn(4, 240)
        val levels = FloatArray(safeCount)
        val peaks = FloatArray(safeCount)
        if (bands.isEmpty() || bandCount <= 0 || sourceMs < 0L) {
            return SpectrumSample(levels, peaks)
        }

        val safeMinHz = lowHz.coerceIn(20f, 18000f)
        val safeMaxHz = highHz.coerceIn(safeMinHz + 40f, 22000f)
        val gain = (sensitivityPct.coerceIn(0f, 500f) / 100f) * volumeScale.coerceAtLeast(0f)
        val thresh = (thresholdPct.coerceIn(0f, 80f) / 100f)
        val invThreshSpan = 1f / (1f - thresh).coerceAtLeast(0.05f)

        val fExact = exactFrameAt(sourceMs)
        val f0 = fExact.toInt().coerceIn(0, frameCount - 1)
        val f1 = (f0 + 1).coerceIn(0, frameCount - 1)
        val fFrac = (fExact - f0).coerceIn(0f, 1f)

        val safeRelease = releaseMs.coerceAtLeast(0f)
        val relBack = if (safeRelease < 1f) 0 else ((safeRelease * 2.5f) / hopMs).toInt().coerceIn(0, 45)
        val relStepGain = if (relBack > 0) exp((-hopMs / safeRelease).toDouble()).toFloat() else 0f

        val wantPeakHold = peakHoldPct > 0.5f
        val peakDecayMs = 450f + peakHoldPct.coerceIn(0f, 100f) * 14f
        val peakBack = if (wantPeakHold) ((peakDecayMs * 2.0f) / hopMs).toInt().coerceIn(1, 140) else 0
        val peakStepGain = if (peakBack > 0) exp((-hopMs / peakDecayMs).toDouble()).toFloat() else 0f

        val smoothedBands = FloatArray(bandCount)
        val peakBands = FloatArray(bandCount)

        for (b in 0 until bandCount) {
            val v0 = getBandLevel(f0, b)
            val v1 = getBandLevel(f1, b)
            val curr = v0 + (v1 - v0) * fFrac

            var best = curr
            if (relBack > 0) {
                var decay = exp((-(fExact - f0) * hopMs / safeRelease).toDouble()).toFloat()
                for (i in 0 until relBack) {
                    val idx = f0 - i
                    if (idx < 0) break
                    val v = getBandLevel(idx, b) * decay
                    if (v > best) best = v
                    decay *= relStepGain
                }
            }
            smoothedBands[b] = best

            if (wantPeakHold) {
                var bestPeak = best
                var pDecay = exp((-(fExact - f0) * hopMs / peakDecayMs).toDouble()).toFloat()
                for (i in 0 until peakBack) {
                    val idx = f0 - i
                    if (idx < 0) break
                    val v = getBandLevel(idx, b) * pDecay
                    if (v > bestPeak) bestPeak = v
                    pDecay *= peakStepGain
                }
                peakBands[b] = bestPeak
            }
        }

        val logBaseSpan = ln((this.maxFreqHz / this.minFreqHz).toDouble()).coerceAtLeast(0.001)
        val logTargetSpan = ln((safeMaxHz / safeMinHz).toDouble()).coerceAtLeast(0.001)

        fun applyGateAndGain(raw: Float): Float {
            val gated = if (raw <= thresh) 0f else (raw - thresh) * invThreshSpan
            return (gated * gain).coerceIn(0f, 1.5f)
        }

        for (i in 0 until safeCount) {
            val u = if (safeCount > 1) i.toFloat() / (safeCount - 1) else 0f
            val freq = safeMinHz * exp(u * logTargetSpan).toFloat()
            val normBandPos = ((ln((freq / this.minFreqHz).coerceAtLeast(1f).toDouble()) / logBaseSpan) * (bandCount - 1))
                .toFloat()
                .coerceIn(0f, (bandCount - 1).toFloat())
            val b0 = normBandPos.toInt().coerceIn(0, bandCount - 1)
            val b1 = (b0 + 1).coerceIn(0, bandCount - 1)
            val frac = normBandPos - b0

            val rawVal = smoothedBands[b0] * (1f - frac) + smoothedBands[b1] * frac
            levels[i] = applyGateAndGain(rawVal)

            if (wantPeakHold) {
                val rawPeak = peakBands[b0] * (1f - frac) + peakBands[b1] * frac
                peaks[i] = applyGateAndGain(rawPeak)
            }
        }
        return SpectrumSample(levels, peaks)
    }

    /**
     * Loudness-driven bars for "Level" mode: returns 0 across all bars when audio is silent.
     */
    fun levelAt(
        sourceMs: Long,
        barCount: Int,
        releaseMs: Float = 140f,
        sensitivityPct: Float = 100f,
        thresholdPct: Float = 10f,
        phaseDeg: Float = 0f,
        volumeScale: Float = 1f
    ): FloatArray {
        val safeCount = barCount.coerceIn(4, 240)
        val out = FloatArray(safeCount)
        if (rms.isEmpty() || sourceMs < 0L) return out

        val thresh = (thresholdPct.coerceIn(0f, 80f) / 100f)
        val invThreshSpan = 1f / (1f - thresh).coerceAtLeast(0.05f)
        val gain = (sensitivityPct.coerceIn(0f, 500f) / 100f) * volumeScale.coerceAtLeast(0f)

        val rawRms = rmsLevel(sourceMs, releaseMs)
        val gated = if (rawRms <= thresh) 0f else ((rawRms - thresh) * invThreshSpan)
        val scaled = (gated * gain).coerceIn(0f, 1.5f)
        if (scaled <= 0.001f) return out

        val phaseRad = Math.toRadians(phaseDeg.toDouble())
        for (i in 0 until safeCount) {
            val u = if (safeCount > 1) i.toFloat() / (safeCount - 1) else 0.5f
            val centerArch = 0.68f + 0.32f * sin(u * PI).toFloat()
            val harmonicMod = if (phaseDeg == 0f) 1f else (0.85f + 0.15f * cos(u * PI * 4.0 + phaseRad).toFloat())
            out[i] = (scaled * centerArch * harmonicMod).coerceIn(0f, 1.5f)
        }
        return out
    }

    /**
     * Time-windowed scrolling RMS waveform over `[sourceMs - windowSec*1000, sourceMs]`,
     * where the rightmost bar is [sourceMs] and older audio scrolls leftward.
     */
    fun scrollWindowAt(
        sourceMs: Long,
        barCount: Int,
        windowSec: Float = 2.0f,
        sensitivityPct: Float = 100f,
        thresholdPct: Float = 10f,
        volumeScale: Float = 1f
    ): FloatArray {
        val safeCount = barCount.coerceIn(4, 240)
        val out = FloatArray(safeCount)
        if (rms.isEmpty() || sourceMs < 0L) return out

        val windowMs = (windowSec.coerceIn(0.25f, 10f) * 1000f).toDouble()
        val startMs = sourceMs.toDouble() - windowMs
        val gain = (sensitivityPct.coerceIn(0f, 500f) / 100f) * volumeScale.coerceAtLeast(0f)
        val thresh = (thresholdPct.coerceIn(0f, 80f) / 100f)
        val invThreshSpan = 1f / (1f - thresh).coerceAtLeast(0.05f)
        val maxFrame = rms.size - 1

        for (i in 0 until safeCount) {
            val u0 = i.toDouble() / safeCount
            val u1 = (i + 1).toDouble() / safeCount
            val t0 = startMs + u0 * windowMs
            val t1 = startMs + u1 * windowMs
            if (t1 < 0.0 || t0 > durationMs.toDouble()) {
                out[i] = 0f
                continue
            }
            val clampedT0 = t0.coerceAtLeast(0.0)
            val clampedT1 = t1.coerceAtMost(durationMs.toDouble())
            val f0 = ((clampedT0 * frameRateHz) / 1000.0).toInt().coerceIn(0, maxFrame)
            val f1 = ((clampedT1 * frameRateHz) / 1000.0).toInt().coerceIn(f0, maxFrame)
            var peak = 0f
            for (f in f0..f1) {
                val v = rms[f]
                if (v > peak) peak = v
            }
            val gated = if (peak <= thresh) 0f else (peak - thresh) * invThreshSpan
            out[i] = (gated * gain).coerceIn(0f, 1.5f)
        }
        return out
    }

    /**
     * Whole-file RMS overview for Static mode and the compact preview card.
     */
    fun staticOverview(
        barCount: Int,
        sensitivityPct: Float = 100f,
        thresholdPct: Float = 0f,
        volumeScale: Float = 1f
    ): FloatArray {
        val safeCount = barCount.coerceIn(4, 240)
        val out = FloatArray(safeCount)
        if (rms.isEmpty()) return out

        val gain = (sensitivityPct.coerceIn(0f, 500f) / 100f) * volumeScale.coerceAtLeast(0f)
        val thresh = (thresholdPct.coerceIn(0f, 80f) / 100f)
        val invThreshSpan = 1f / (1f - thresh).coerceAtLeast(0.05f)
        val maxFrame = rms.size - 1

        for (i in 0 until safeCount) {
            val f0 = ((i.toLong() * rms.size) / safeCount).toInt().coerceIn(0, maxFrame)
            val f1 = (((i + 1).toLong() * rms.size) / safeCount).toInt().coerceIn(f0, maxFrame)
            var peak = 0f
            for (f in f0..f1) {
                if (rms[f] > peak) peak = rms[f]
            }
            val gated = if (peak <= thresh) 0f else (peak - thresh) * invThreshSpan
            out[i] = (gated * gain).coerceIn(0f, 1.5f)
        }
        return out
    }

    /**
     * Peak RMS within a source-time slice `[startSourceMs, endSourceMs]`, gated & scaled identically to [scrollWindowAt].
     */
    fun peakRmsInRange(
        startSourceMs: Double,
        endSourceMs: Double,
        sensitivityPct: Float = 100f,
        thresholdPct: Float = 10f,
        volumeScale: Float = 1f
    ): Float {
        if (rms.isEmpty() || endSourceMs < 0.0 || startSourceMs > durationMs.toDouble()) return 0f
        val loMs = min(startSourceMs, endSourceMs).coerceAtLeast(0.0)
        val hiMs = max(startSourceMs, endSourceMs).coerceAtMost(durationMs.toDouble())
        val maxFrame = rms.size - 1
        val f0 = ((loMs * frameRateHz) / 1000.0).toInt().coerceIn(0, maxFrame)
        val f1 = ((hiMs * frameRateHz) / 1000.0).toInt().coerceIn(f0, maxFrame)
        var peak = 0f
        for (f in f0..f1) {
            val v = rms[f]
            if (v > peak) peak = v
        }
        val thresh = (thresholdPct.coerceIn(0f, 80f) / 100f)
        if (peak <= thresh) return 0f
        val invThreshSpan = 1f / (1f - thresh).coerceAtLeast(0.05f)
        val gain = (sensitivityPct.coerceIn(0f, 500f) / 100f) * volumeScale.coerceAtLeast(0f)
        return ((peak - thresh) * invThreshSpan * gain).coerceIn(0f, 1.5f)
    }
}

object AudioAnalysisCombiner {

    fun combineScrollWindow(
        sources: List<Pair<Layer, AudioAnalysis>>,
        timelineMs: Long,
        barCount: Int,
        windowSec: Float,
        sensitivityPct: Float,
        thresholdPct: Float,
        beatsEnabled: Boolean,
        projectBpm: Float
    ): List<Float> {
        val safeCount = barCount.coerceIn(4, 240)
        if (sources.isEmpty()) return List(safeCount) { 0f }
        val windowMs = (windowSec.coerceIn(0.25f, 10f) * 1000f).toDouble()
        val startMs = timelineMs.toDouble() - windowMs
        val accumSq = FloatArray(safeCount)

        for ((srcLayer, analysis) in sources) {
            val volScale = effectiveVolume(srcLayer).coerceIn(0f, 2f)
            if (volScale <= 0.001f) continue
            val clipStart = srcLayer.startTimeMs.toDouble()
            val clipEnd = (srcLayer.startTimeMs + srcLayer.durationMs).toDouble()
            if (timelineMs.toDouble() < clipStart || startMs > clipEnd) continue

            for (i in 0 until safeCount) {
                val u0 = i.toDouble() / safeCount
                val u1 = (i + 1).toDouble() / safeCount
                val t0 = startMs + u0 * windowMs
                val t1 = startMs + u1 * windowMs
                if (t1 < clipStart || t0 > clipEnd) continue
                val ov0 = t0.coerceAtLeast(clipStart).roundToInt().toLong()
                val ov1 = t1.coerceAtMost(clipEnd).roundToInt().toLong()
                val src0 = srcLayer.linkedSourceTimeMs(ov0, beatsEnabled, projectBpm).toDouble()
                val src1 = srcLayer.linkedSourceTimeMs(ov1, beatsEnabled, projectBpm).toDouble()
                val level = analysis.peakRmsInRange(src0, src1, sensitivityPct, thresholdPct, volScale)
                if (level > 0f) accumSq[i] += level * level
            }
        }

        return List(safeCount) { i ->
            val sq = accumSq[i]
            if (sq <= 0f) 0f else sqrt(sq).coerceIn(0f, 1.5f)
        }
    }

    fun combineStaticOverview(
        sources: List<Pair<Layer, AudioAnalysis>>,
        barCount: Int,
        sensitivityPct: Float = 100f,
        thresholdPct: Float = 0f,
        beatsEnabled: Boolean = false,
        projectBpm: Float = 120f
    ): List<Float> {
        val safeCount = barCount.coerceIn(4, 240)
        if (sources.isEmpty()) return List(safeCount) { 0f }
        val minStart = sources.minOfOrNull { it.first.startTimeMs }?.coerceAtLeast(0L) ?: 0L
        val maxEnd = sources.maxOfOrNull { it.first.startTimeMs + it.first.durationMs } ?: 0L
        val spanStart = minStart.toDouble()
        val spanEnd = max(maxEnd.toDouble(), spanStart + 100.0)
        val totalSpan = spanEnd - spanStart
        val accumSq = FloatArray(safeCount)

        for ((srcLayer, analysis) in sources) {
            val volScale = effectiveVolume(srcLayer).coerceIn(0f, 2f)
            if (volScale <= 0.001f) continue
            val clipStart = srcLayer.startTimeMs.toDouble()
            val clipEnd = (srcLayer.startTimeMs + srcLayer.durationMs).toDouble()

            for (i in 0 until safeCount) {
                val t0 = spanStart + (i.toDouble() / safeCount) * totalSpan
                val t1 = spanStart + ((i + 1).toDouble() / safeCount) * totalSpan
                if (t1 < clipStart || t0 > clipEnd) continue
                val ov0 = t0.coerceAtLeast(clipStart).roundToInt().toLong()
                val ov1 = t1.coerceAtMost(clipEnd).roundToInt().toLong()
                val src0 = srcLayer.linkedSourceTimeMs(ov0, beatsEnabled, projectBpm).toDouble()
                val src1 = srcLayer.linkedSourceTimeMs(ov1, beatsEnabled, projectBpm).toDouble()
                val level = analysis.peakRmsInRange(src0, src1, sensitivityPct, thresholdPct, volScale)
                if (level > 0f) accumSq[i] += level * level
            }
        }

        return List(safeCount) { i ->
            val sq = accumSq[i]
            if (sq <= 0f) 0f else sqrt(sq).coerceIn(0f, 1.5f)
        }
    }
}

object AudioAnalyzer {
    const val FFT_SIZE = 2048
    const val DEFAULT_BANDS = 64
    const val DEFAULT_FRAME_RATE_HZ = 100f
    const val ANALYSIS_MIN_HZ = 20f
    const val ANALYSIS_MAX_HZ = 16000f

    private const val LOG_N = 11 // 2^11 = 2048
    private const val FLOOR_DB = -70f

    private val hannWindow = FloatArray(FFT_SIZE) { i ->
        (0.5 - 0.5 * cos(2.0 * PI * i / (FFT_SIZE - 1))).toFloat()
    }

    private val bitReverse = IntArray(FFT_SIZE).apply {
        for (i in 0 until FFT_SIZE) {
            var x = i
            var rev = 0
            for (b in 0 until LOG_N) {
                rev = (rev shl 1) or (x and 1)
                x = x ushr 1
            }
            this[i] = rev
        }
    }

    private val cosTable = FloatArray(FFT_SIZE / 2) { k ->
        cos(-2.0 * PI * k / FFT_SIZE).toFloat()
    }
    private val sinTable = FloatArray(FFT_SIZE / 2) { k ->
        sin(-2.0 * PI * k / FFT_SIZE).toFloat()
    }

    fun fftInPlace(real: FloatArray, imag: FloatArray) {
        for (i in 0 until FFT_SIZE) {
            val j = bitReverse[i]
            if (i < j) {
                val tr = real[i]
                real[i] = real[j]
                real[j] = tr
                val ti = imag[i]
                imag[i] = imag[j]
                imag[j] = ti
            }
        }
        var halfSize = 1
        var tableStep = FFT_SIZE / 2
        while (halfSize < FFT_SIZE) {
            val size = halfSize shl 1
            var i = 0
            while (i < FFT_SIZE) {
                var k = 0
                for (j in 0 until halfSize) {
                    val idx1 = i + j
                    val idx2 = idx1 + halfSize
                    val c = cosTable[k]
                    val s = sinTable[k]
                    val r2 = real[idx2]
                    val i2 = imag[idx2]
                    val tReal = r2 * c - i2 * s
                    val tImag = r2 * s + i2 * c
                    real[idx2] = real[idx1] - tReal
                    imag[idx2] = imag[idx1] - tImag
                    real[idx1] += tReal
                    imag[idx1] += tImag
                    k += tableStep
                }
                i += size
            }
            halfSize = size
            tableStep = tableStep ushr 1
        }
    }

    class StreamingAnalysisBuilder(
        private val sampleRate: Int,
        private val frameRateHz: Float = DEFAULT_FRAME_RATE_HZ,
        private val bands: Int = DEFAULT_BANDS
    ) {
        private val safeSr = sampleRate.coerceIn(8000, 192000)
        private val hopSamples = (safeSr.toDouble() / frameRateHz.toDouble()).coerceAtLeast(1.0)
        private val rmsHalfWin = (hopSamples * 0.85).toInt().coerceIn(128, FFT_SIZE / 4)
        private val effectiveMaxHz = min(ANALYSIS_MAX_HZ, safeSr * 0.48f).coerceAtLeast(ANALYSIS_MIN_HZ + 100f)

        private val ring = FloatArray(FFT_SIZE)
        private var ringWritePos = 0
        private var samplesSinceHop = -(FFT_SIZE / 2).toDouble() + hopSamples
        private var totalInputSamples = 0L

        private val fftReal = FloatArray(FFT_SIZE)
        private val fftImag = FloatArray(FFT_SIZE)
        private val mags = FloatArray(FFT_SIZE / 2 + 1)

        private val rmsFrames = ArrayList<Float>(1024)
        private val fluxFrames = ArrayList<Float>(1024)
        private val specFrames = ArrayList<FloatArray>(1024)
        private var prevLogMagRow = FloatArray(bands)
        private var prevRms = 0f

        private val bandLowHz = FloatArray(bands)
        private val bandHighHz = FloatArray(bands)
        private val bandCenterBin = FloatArray(bands)

        init {
            val ratio = (effectiveMaxHz / ANALYSIS_MIN_HZ).toDouble()
            val binHz = safeSr.toFloat() / FFT_SIZE.toFloat()
            for (b in 0 until bands) {
                val f0 = ANALYSIS_MIN_HZ * ratio.pow(b.toDouble() / bands).toFloat()
                val f1 = ANALYSIS_MIN_HZ * ratio.pow((b + 1).toDouble() / bands).toFloat()
                bandLowHz[b] = f0
                bandHighHz[b] = f1
                bandCenterBin[b] = sqrt(f0 * f1) / binHz
            }
        }

        fun feedMonoSample(sample: Float) {
            ring[ringWritePos] = sample
            ringWritePos = (ringWritePos + 1) and (FFT_SIZE - 1)
            totalInputSamples++
            samplesSinceHop += 1.0
            while (samplesSinceHop >= hopSamples) {
                emitCurrentFrame()
                samplesSinceHop -= hopSamples
            }
        }

        fun feedInterleavedShorts(shorts: ShortArray, count: Int, channelCount: Int) {
            val ch = channelCount.coerceIn(1, 8)
            val frames = count / ch
            val invScale = 1f / 32768f
            val invCh = 1f / ch
            var idx = 0
            for (f in 0 until frames) {
                var sum = 0f
                for (c in 0 until ch) {
                    sum += shorts[idx++]
                }
                feedMonoSample(sum * invScale * invCh)
            }
        }

        fun finish(): AudioAnalysis {
            val actualInputSamples = totalInputSamples
            val expectedFrames = (actualInputSamples / hopSamples).toInt().coerceAtLeast(1)
            var guard = 0
            while (rmsFrames.size < expectedFrames && guard < FFT_SIZE) {
                ring[ringWritePos] = 0f
                ringWritePos = (ringWritePos + 1) and (FFT_SIZE - 1)
                samplesSinceHop += 1.0
                while (samplesSinceHop >= hopSamples && rmsFrames.size < expectedFrames) {
                    emitCurrentFrame()
                    samplesSinceHop -= hopSamples
                }
                guard++
            }
            if (rmsFrames.isEmpty()) {
                emitCurrentFrame()
            }

            val count = rmsFrames.size
            val rawRms = FloatArray(count) { rmsFrames[it] }
            val normFlux = normalizeFluxCausal(fluxFrames)

            val bandsByteArray = ByteArray(count * bands)
            for (f in 0 until count) {
                val row = specFrames[f]
                for (b in 0 until bands) {
                    val v = row[b].coerceIn(0f, 1f)
                    bandsByteArray[f * bands + b] = (v * 255f).roundToInt().coerceIn(0, 255).toByte()
                }
            }

            val durMs = ((actualInputSamples * 1000L) / safeSr).coerceAtLeast((count * (1000f / frameRateHz)).toLong())
            return AudioAnalysis(
                frameRateHz = frameRateHz,
                bandCount = bands,
                rms = rawRms,
                flux = normFlux,
                bands = bandsByteArray,
                durationMs = durMs,
                sampleRate = safeSr,
                minFreqHz = ANALYSIS_MIN_HZ,
                maxFreqHz = effectiveMaxHz
            )
        }

        private fun emitCurrentFrame() {
            val start = ringWritePos
            for (i in 0 until FFT_SIZE) {
                val s = ring[(start + i) and (FFT_SIZE - 1)]
                fftReal[i] = s * hannWindow[i]
                fftImag[i] = 0f
            }

            val mid = FFT_SIZE / 2
            val rStart = (mid - rmsHalfWin).coerceAtLeast(0)
            val rEnd = (mid + rmsHalfWin).coerceAtMost(FFT_SIZE - 1)
            var sumSq = 0.0
            var rCount = 0
            for (i in rStart..rEnd) {
                val s = ring[(start + i) and (FFT_SIZE - 1)].toDouble()
                sumSq += s * s
                rCount++
            }
            val rmsVal = sqrt(sumSq / rCount.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
            rmsFrames.add(rmsVal)

            fftInPlace(fftReal, fftImag)

            val halfN = FFT_SIZE / 2
            // Normalize raw DFT magnitude by Hann coherent gain (FFT_SIZE / 4) so full-scale sine == 1.0 (0 dBFS)
            val refScale = 4.0f / FFT_SIZE
            for (k in 0..halfN) {
                mags[k] = hypot(fftReal[k], fftImag[k]) * refScale
            }

            val binHz = safeSr.toFloat() / FFT_SIZE.toFloat()
            val bandRow = FloatArray(bands)
            val logMagRow = FloatArray(bands)
            var spectralFlux = 0f

            for (b in 0 until bands) {
                val bStart = (bandLowHz[b] / binHz).toInt().coerceIn(1, halfN)
                val bEnd = (bandHighHz[b] / binHz).toInt().coerceIn(0, halfN)
                val mag = if (bEnd > bStart) {
                    var peak = 0f
                    var sum = 0f
                    var n = 0
                    for (k in bStart..bEnd) {
                        val m = mags[k]
                        if (m > peak) peak = m
                        sum += m
                        n++
                    }
                    peak * 0.80f + (sum / n.coerceAtLeast(1)) * 0.20f
                } else {
                    val fBin = bandCenterBin[b].coerceIn(1f, halfN.toFloat())
                    val k0 = fBin.toInt().coerceIn(1, halfN)
                    val k1 = (k0 + 1).coerceIn(1, halfN)
                    val frac = fBin - k0
                    mags[k0] * (1f - frac) + mags[k1] * frac
                }

                val db = 20.0 * log10((mag + 1e-9f).toDouble())
                val levelNorm = ((db - FLOOR_DB) / -FLOOR_DB).toFloat().coerceIn(0f, 1f)
                bandRow[b] = levelNorm

                val compMag = ln((1f + 20f * mag).toDouble()).toFloat()
                logMagRow[b] = compMag
                if (specFrames.isNotEmpty()) {
                    val diff = compMag - prevLogMagRow[b]
                    if (diff > 0f) spectralFlux += diff
                }
            }

            val rmsRise = (rmsVal - prevRms).coerceAtLeast(0f)
            val combinedOnset = spectralFlux * 0.35f + rmsRise * 10f
            fluxFrames.add(combinedOnset)
            prevLogMagRow = logMagRow
            prevRms = rmsVal
            specFrames.add(bandRow)
        }
    }

    internal fun normalizeFluxCausal(rawFlux: List<Float>): FloatArray {
        val count = rawFlux.size
        val out = FloatArray(count)
        if (count == 0) return out
        var runningMax = 1.5f
        for (f in 0 until count) {
            val raw = rawFlux[f].coerceAtLeast(0f)
            runningMax = max(runningMax * 0.992f, raw).coerceAtLeast(1.5f)
            out[f] = (raw / runningMax).coerceIn(0f, 1f)
        }
        return out
    }

    fun analyzeUri(context: Context, uri: Uri): AudioAnalysis? {
        try {
            val (wavInfo, wavDecoded) = AcidWavParser.decodeWavUri(context, uri)
            if (wavInfo.isWav && wavDecoded != null && wavDecoded.pcm.isNotEmpty()) {
                val builder = StreamingAnalysisBuilder(wavDecoded.sampleRate, DEFAULT_FRAME_RATE_HZ, DEFAULT_BANDS)
                builder.feedInterleavedShorts(wavDecoded.pcm, wavDecoded.pcm.size, wavDecoded.channelCount)
                return builder.finish()
            }
        } catch (_: Exception) {
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return null

            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else 44100
            var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else 2

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var builder: StreamingAnalysisBuilder? = null
            var shortScratch = ShortArray(8192)
            val bufferInfo = MediaCodec.BufferInfo()
            var isInputEos = false
            var isOutputEos = false

            while (!isOutputEos) {
                if (!isInputEos) {
                    val inIndex = codec.dequeueInputBuffer(10000)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)
                        if (buffer != null) {
                            val sampleSize = extractor.readSampleData(buffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isInputEos = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val newFormat = codec.outputFormat
                    if (newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                    }
                    if (newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channelCount = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                    }
                } else if (outIndex >= 0) {
                    val buffer = codec.getOutputBuffer(outIndex)
                    if (buffer != null && bufferInfo.size > 0) {
                        if (builder == null) {
                            builder = StreamingAnalysisBuilder(sampleRate, DEFAULT_FRAME_RATE_HZ, DEFAULT_BANDS)
                        }
                        buffer.position(bufferInfo.offset)
                        buffer.limit(bufferInfo.offset + bufferInfo.size)
                        buffer.order(ByteOrder.nativeOrder())
                        val shortBuf = buffer.asShortBuffer()
                        val count = shortBuf.remaining()
                        if (count > 0) {
                            if (shortScratch.size < count) {
                                shortScratch = ShortArray(count)
                            }
                            shortBuf.get(shortScratch, 0, count)
                            builder.feedInterleavedShorts(shortScratch, count, channelCount)
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isOutputEos = true
                    }
                }
            }

            return builder?.finish()
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        } finally {
            try {
                codec?.stop()
                codec?.release()
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    fun analyzeMidiLayer(
        layer: MidiNoteLayer,
        projectBpm: Float,
        frameRateHz: Float = DEFAULT_FRAME_RATE_HZ,
        bands: Int = DEFAULT_BANDS
    ): AudioAnalysis {
        val durMs = layer.durationMs.coerceAtLeast(100L)
        val frameCount = (((durMs * frameRateHz) / 1000f).toInt() + 1).coerceAtLeast(1)
        val rms = FloatArray(frameCount)
        val specFrames = Array(frameCount) { FloatArray(bands) }
        if (layer.notes.isEmpty()) {
            val emptyBytes = ByteArray(frameCount * bands)
            return AudioAnalysis(frameRateHz, bands, rms, FloatArray(frameCount), emptyBytes, durMs, 44100)
        }

        val hopMs = 1000f / frameRateHz
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val msPerBeat = 60000f / safeBpm
        val attack = layer.attackMs.coerceAtLeast(2f)
        val decay = layer.decayMs.coerceAtLeast(10f)
        val sustain = layer.sustainLevel.coerceIn(0f, 1f)
        val release = layer.releaseMs.coerceAtLeast(10f)
        val logSpan = ln((ANALYSIS_MAX_HZ / ANALYSIS_MIN_HZ).toDouble())

        val expandedNotes = MidiEventScheduler.expandNotesForLayer(layer, safeBpm)
        for (note in expandedNotes) {
            val startMs = note.startBeat.coerceAtLeast(0f) * msPerBeat
            val noteDurMs = note.durationBeats.coerceAtLeast(0.05f) * msPerBeat
            val noteOffMs = startMs + noteDurMs
            val endMs = (noteOffMs + release).coerceAtMost(durMs.toFloat())
            if (startMs >= durMs) continue

            val fStart = ((startMs * frameRateHz) / 1000f).toInt().coerceIn(0, frameCount - 1)
            val fEnd = ((endMs * frameRateHz) / 1000f).toInt().coerceIn(fStart, frameCount - 1)
            val vel = note.velocity.coerceIn(0.05f, 1f)

            val freqHz = (440.0 * 2.0.pow((note.midiNote - 69) / 12.0)).toFloat()
            val harmonicWeights = floatArrayOf(1.0f, 0.55f, 0.30f, 0.16f)

            for (f in fStart..fEnd) {
                val tMs = f * hopMs
                val dt = tMs - startMs
                val env = when {
                    tMs <= noteOffMs -> {
                        if (dt < attack) dt / attack
                        else {
                            val d = (dt - attack) / decay
                            sustain + (1f - sustain) * exp(-d.toDouble()).toFloat()
                        }
                    }
                    else -> {
                        val r = (tMs - noteOffMs) / release
                        val sustainAtOff = if (noteDurMs < attack) noteDurMs / attack else sustain + (1f - sustain) * exp((-(noteDurMs - attack) / decay).toDouble()).toFloat()
                        sustainAtOff * exp((-r * 2.5).toDouble()).toFloat()
                    }
                }.coerceIn(0f, 1f)

                val amp = vel * env
                rms[f] = max(rms[f], amp)
                val specRow = specFrames[f]
                for (hIdx in harmonicWeights.indices) {
                    val hFreq = freqHz * (hIdx + 1)
                    if (hFreq < ANALYSIS_MIN_HZ || hFreq > ANALYSIS_MAX_HZ) continue
                    val bandPos = ((ln((hFreq / ANALYSIS_MIN_HZ).toDouble()) / logSpan) * (bands - 1)).toFloat()
                    val b0 = bandPos.toInt().coerceIn(0, bands - 1)
                    val b1 = (b0 + 1).coerceIn(0, bands - 1)
                    val contrib = amp * harmonicWeights[hIdx]
                    specRow[b0] = max(specRow[b0], contrib)
                    specRow[b1] = max(specRow[b1], contrib * 0.65f)
                }
            }
        }

        val rawFluxList = ArrayList<Float>(frameCount)
        rawFluxList.add(0f)
        for (f in 1 until frameCount) {
            val prev = specFrames[f - 1]
            val curr = specFrames[f]
            var sf = 0f
            for (b in 0 until bands) {
                val d = curr[b] - prev[b]
                if (d > 0f) sf += d
            }
            val rmsRise = (rms[f] - rms[f - 1]).coerceAtLeast(0f)
            rawFluxList.add(sf * 0.7f + rmsRise * 6f)
        }
        val normFlux = normalizeFluxCausal(rawFluxList)

        val bandsByteArray = ByteArray(frameCount * bands)
        for (f in 0 until frameCount) {
            val row = specFrames[f]
            for (b in 0 until bands) {
                val v = row[b].coerceIn(0f, 1f)
                bandsByteArray[f * bands + b] = (v * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }

        return AudioAnalysis(
            frameRateHz = frameRateHz,
            bandCount = bands,
            rms = rms,
            flux = normFlux,
            bands = bandsByteArray,
            durationMs = durMs,
            sampleRate = 44100
        )
    }
}

/**
 * Memory + disk cache manager (`filesDir/analysis/<sha256>.bin`) for [AudioAnalysis].
 * Preview rendering calls [getIfReadyOrStartAsync] so [RenderThread] never blocks on audio decoding.
 * Exporters call [ensureAllWaveformSourcesAnalyzed] / [getOrAnalyzeBlocking] synchronously before rendering frames.
 */
object AudioAnalysisCache {
    private const val MAGIC = 0x3241414D // "MAA2" little-endian
    private val memoryCache = ConcurrentHashMap<String, AudioAnalysis>()
    private val midiCache = ConcurrentHashMap<String, AudioAnalysis>()
    private val inFlight = ConcurrentHashMap<String, Boolean>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Increments whenever an async decode finishes or an entry is invalidated so RenderThread / UI auto-refresh. */
    val analysisVersion = AtomicInteger(0)

    fun putForTest(uriString: String, analysis: AudioAnalysis) {
        memoryCache[uriString] = analysis
        analysisVersion.incrementAndGet()
    }

    internal fun clearMemoryForTest() {
        memoryCache.clear()
        midiCache.clear()
    }

    fun getCached(uriString: String): AudioAnalysis? = memoryCache[uriString]

    fun isAnalyzing(uriString: String): Boolean = inFlight.containsKey(uriString)

    fun invalidate(uriString: String, context: Context? = null) {
        memoryCache.remove(uriString)
        if (context != null && uriString.isNotBlank()) {
            try {
                cacheFileFor(context, uriString).delete()
            } catch (_: Exception) {
            }
        }
        analysisVersion.incrementAndGet()
    }

    fun clearAll(context: Context? = null) {
        memoryCache.clear()
        midiCache.clear()
        if (context != null) {
            try {
                File(context.filesDir, "analysis").deleteRecursively()
            } catch (_: Exception) {
            }
        }
        analysisVersion.incrementAndGet()
    }

    /**
     * Non-blocking lookup for preview rendering. Returns cached [AudioAnalysis] immediately if ready,
     * otherwise schedules a deduplicated background decode and returns null so the caller draws a flat baseline.
     */
    fun getIfReadyOrStartAsync(context: Context, uriString: String): AudioAnalysis? {
        if (uriString.isBlank() || uriString.startsWith("missing_")) return null
        memoryCache[uriString]?.let { return it }

        val appCtx = context.applicationContext
        if (inFlight.putIfAbsent(uriString, true) == null) {
            scope.launch {
                try {
                    loadOrComputeInternal(appCtx, uriString)
                } finally {
                    inFlight.remove(uriString)
                    analysisVersion.incrementAndGet()
                }
            }
        }
        return null
    }

    /**
     * Blocking lookup for exporters and unit tests. Reads disk cache if valid or decodes synchronously.
     */
    fun getOrAnalyzeBlocking(context: Context, uriString: String): AudioAnalysis? {
        if (uriString.isBlank() || uriString.startsWith("missing_")) return null
        memoryCache[uriString]?.let { return it }
        return loadOrComputeInternal(context.applicationContext, uriString)
    }

    fun getOrAnalyzeMidi(layer: MidiNoteLayer, projectBpm: Float): AudioAnalysis {
        val key = "${layer.id}|$projectBpm|${layer.durationMs}|${layer.notes.hashCode()}|" +
            "${layer.attackMs}|${layer.decayMs}|${layer.sustainLevel}|${layer.releaseMs}"
        midiCache[key]?.let { return it }
        val computed = AudioAnalyzer.analyzeMidiLayer(layer, projectBpm)
        midiCache[key] = computed
        return computed
    }

    /**
     * Blocks until all audio/media sources referenced by any waveform [ShapeLayer] are analyzed and cached.
     */
    fun ensureAllWaveformSourcesAnalyzed(context: Context, layers: List<Layer>) {
        val leafLayers = layers.flattenLeafLayers()
        val seenUris = HashSet<String>()
        for (layer in leafLayers) {
            if (layer is ShapeLayer && layer.shapeType.equals("waveform", ignoreCase = true)) {
                val targetId = layer.waveformAudioLayerId ?: continue
                if (targetId == WAVEFORM_ALL_AUDIO_ID) {
                    for (candidate in leafLayers) {
                        val uri = when (candidate) {
                            is AudioLayer -> candidate.uri
                            is MediaLayer -> candidate.uri
                            else -> null
                        }
                        if (!uri.isNullOrBlank() && !uri.startsWith("missing_") && seenUris.add(uri)) {
                            getOrAnalyzeBlocking(context, uri)
                        }
                    }
                    continue
                }
                val linked = layers.findLayerRecursive(targetId) ?: continue
                val uri = when (linked) {
                    is AudioLayer -> linked.uri
                    is MediaLayer -> linked.uri
                    else -> null
                }
                if (!uri.isNullOrBlank() && !uri.startsWith("missing_") && seenUris.add(uri)) {
                    getOrAnalyzeBlocking(context, uri)
                }
            }
        }
    }

    private fun loadOrComputeInternal(context: Context, uriString: String): AudioAnalysis? {
        memoryCache[uriString]?.let { return it }
        val uri = Uri.parse(uriString)
        val (fileSize, lastMod) = queryFileMeta(context, uri)
        val cacheFile = cacheFileFor(context, uriString)

        if (cacheFile.exists()) {
            try {
                val cached = deserialize(cacheFile.readBytes(), expectedSize = fileSize, expectedLastMod = lastMod)
                if (cached != null) {
                    memoryCache[uriString] = cached
                    return cached
                }
            } catch (_: Exception) {
            }
        }

        val analysis = AudioAnalyzer.analyzeUri(context, uri) ?: return null
        try {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeBytes(serialize(analysis, fileSize, lastMod))
        } catch (_: Exception) {
        }
        memoryCache[uriString] = analysis
        return analysis
    }

    private fun cacheFileFor(context: Context, uriString: String): File {
        val dir = File(context.filesDir, "analysis")
        val digest = MessageDigest.getInstance("SHA-256").digest(uriString.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$hex.bin")
    }

    private fun queryFileMeta(context: Context, uri: Uri): Pair<Long, Long> {
        return try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val f = File(uri.path!!)
                Pair(f.length(), f.lastModified())
            } else {
                var size = 0L
                var lastMod = 0L
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            size = cursor.getLong(sizeIdx)
                        }
                        val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                            lastMod = cursor.getLong(modIdx)
                        }
                    }
                }
                Pair(size, lastMod)
            }
        } catch (_: Exception) {
            Pair(0L, 0L)
        }
    }

    private const val HEADER_SIZE = 52

    private fun serialize(a: AudioAnalysis, fileSize: Long, lastMod: Long): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_SIZE + a.rms.size * 4 + a.flux.size * 4 + a.bands.size)
        buf.order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(MAGIC)
        buf.putLong(fileSize)
        buf.putLong(lastMod)
        buf.putFloat(a.frameRateHz)
        buf.putInt(a.bandCount)
        buf.putLong(a.durationMs)
        buf.putInt(a.sampleRate)
        buf.putFloat(a.minFreqHz)
        buf.putFloat(a.maxFreqHz)
        buf.putInt(a.rms.size)
        for (v in a.rms) buf.putFloat(v)
        for (v in a.flux) buf.putFloat(v)
        buf.put(a.bands)
        return buf.array()
    }

    private fun deserialize(bytes: ByteArray, expectedSize: Long, expectedLastMod: Long): AudioAnalysis? {
        try {
            if (bytes.size < HEADER_SIZE) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (buf.int != MAGIC) return null
            val fileSize = buf.long
            val lastMod = buf.long
            if (expectedSize > 0L && fileSize != expectedSize) return null
            if (expectedLastMod > 0L && lastMod != expectedLastMod) return null
            val rate = buf.float
            val bands = buf.int
            val dur = buf.long
            val sr = buf.int
            val minHz = buf.float
            val maxHz = buf.float
            val count = buf.int
            if (count <= 0 || bands <= 0 || rate <= 0f) return null
            val expectedBytes = HEADER_SIZE + count * 4 * 2 + count * bands
            if (bytes.size < expectedBytes) return null
            val rms = FloatArray(count)
            for (i in 0 until count) rms[i] = buf.float
            val flux = FloatArray(count)
            for (i in 0 until count) flux[i] = buf.float
            val bandsBytes = ByteArray(count * bands)
            buf.get(bandsBytes)
            return AudioAnalysis(
                frameRateHz = rate,
                bandCount = bands,
                rms = rms,
                flux = flux,
                bands = bandsBytes,
                durationMs = dur,
                sampleRate = sr,
                minFreqHz = minHz,
                maxFreqHz = maxHz
            )
        } catch (_: Exception) {
            return null
        }
    }
}
