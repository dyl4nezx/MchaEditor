package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.PitchCorrectionRegion
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.FormantPreservingPhaseVocoder
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.FormantPreservingPsola
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.MusicalScaleHelper
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchDspEngine
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

data class PitchContourFrame(
    val timeMs: Long,
    val midiNote: Float,
    val voiced: Boolean
)

data class PitchAnalysisResult(
    val regions: List<PitchCorrectionRegion>,
    val contourFrames: List<PitchContourFrame>,
    val waveformEnvelope: List<Float>,
    val durationMs: Long
)

object ManualPitchCorrectionEngine {

    /**
     * Analyzes PCM audio into a monophonic pitch contour and segmented PitchCorrectionRegions.
     */
    fun analyzeAudio(
        pcm: ShortArray,
        sampleRate: Int,
        channelCount: Int
    ): PitchAnalysisResult {
        val sr = sampleRate.coerceAtLeast(8000)
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        if (totalFrames <= 0) {
            return PitchAnalysisResult(emptyList(), emptyList(), emptyList(), 0L)
        }

        val durationMs = (totalFrames * 1000L) / sr
        val mono = FloatArray(totalFrames) { f ->
            if (ch == 2) {
                0.5f * (pcm[f * 2] + pcm[f * 2 + 1]) / 32768f
            } else {
                pcm[f] / 32768f
            }
        }

        // Compute normalized waveform envelope (120 buckets)
        val bucketCount = 120
        val chunk = (totalFrames / bucketCount).coerceAtLeast(1)
        val rawEnvelope = FloatArray(bucketCount)
        var maxPeak = 0f
        for (b in 0 until bucketCount) {
            val start = b * chunk
            val end = ((b + 1) * chunk).coerceAtMost(totalFrames)
            var peak = 0f
            for (i in start until end) {
                val a = abs(mono[i])
                if (a > peak) peak = a
            }
            rawEnvelope[b] = peak
            if (peak > maxPeak) maxPeak = peak
        }
        val waveformEnvelope = if (maxPeak > 0f) {
            rawEnvelope.map { (it / maxPeak).coerceIn(0.04f, 1f) }
        } else {
            rawEnvelope.toList()
        }

        val winSize = (sr * 0.024f).toInt().coerceIn(256, 2048)
        val hopFrames = (sr * 0.015f).toInt().coerceIn(128, 1024)
        val hopMs = ((hopFrames * 1000f) / sr).roundToInt().coerceAtLeast(5).toLong()
        val windowBuf = FloatArray(winSize)
        val scratchDiff = FloatArray(winSize / 2 + 2)
        val contour = ArrayList<PitchContourFrame>((totalFrames / hopFrames) + 1)

        var startFrame = 0
        while (startFrame < totalFrames) {
            val avail = (totalFrames - startFrame).coerceAtMost(winSize)
            if (avail < 128) break
            System.arraycopy(mono, startFrame, windowBuf, 0, avail)
            if (avail < winSize) {
                windowBuf.fill(0f, avail, winSize)
            }
            val hz = PitchDspEngine.detectPitchHz(
                monoWindow = windowBuf,
                windowSize = avail,
                sampleRate = sr.toFloat(),
                minHz = 65f,
                maxHz = 950f,
                yinThreshold = 0.18f,
                scratchDiff = scratchDiff
            )
            val timeMs = ((startFrame + avail / 2L) * 1000L) / sr
            if (hz > 0f) {
                contour.add(
                    PitchContourFrame(
                        timeMs = timeMs,
                        midiNote = MusicalScaleHelper.hzToMidi(hz),
                        voiced = true
                    )
                )
            } else {
                contour.add(PitchContourFrame(timeMs = timeMs, midiNote = 0f, voiced = false))
            }
            startFrame += hopFrames
        }

        // Segment voiced contour frames into note/phrase PitchCorrectionRegions
        val regions = ArrayList<PitchCorrectionRegion>()
        var regStartMs = -1L
        var regLastVoicedMs = -1L
        val activePitches = ArrayList<Float>()
        var unvoicedStreakMs = 0L
        var regionIdx = 1

        fun flushRegion() {
            if (activePitches.isNotEmpty() && regStartMs >= 0L && regLastVoicedMs > regStartMs) {
                val endMs = (regLastVoicedMs + hopMs).coerceAtMost(durationMs)
                if (endMs - regStartMs >= 45L && activePitches.size >= 2) {
                    val sorted = activePitches.sorted()
                    val medianMidi = sorted[sorted.size / 2]
                    regions.add(
                        PitchCorrectionRegion(
                            id = "pitch_reg_$regionIdx",
                            startMs = regStartMs,
                            endMs = endMs,
                            detectedMidiNote = medianMidi,
                            targetMidiNote = medianMidi,
                            correctionAmount = 1.0f,
                            pitchDriftScale = 1.0f
                        )
                    )
                    regionIdx++
                }
            }
            regStartMs = -1L
            regLastVoicedMs = -1L
            activePitches.clear()
            unvoicedStreakMs = 0L
        }

        for (i in contour.indices) {
            val frame = contour[i]
            if (frame.voiced) {
                if (activePitches.isEmpty()) {
                    regStartMs = (frame.timeMs - hopMs / 2L).coerceAtLeast(0L)
                    regLastVoicedMs = frame.timeMs
                    activePitches.add(frame.midiNote)
                    unvoicedStreakMs = 0L
                } else {
                    val curMedian = activePitches.sorted()[activePitches.size / 2]
                    val jump = abs(frame.midiNote - curMedian)
                    val nextConfirmsJump = i + 1 < contour.size && contour[i + 1].voiced &&
                        abs(contour[i + 1].midiNote - frame.midiNote) < 0.7f
                    if (jump >= 0.85f && nextConfirmsJump) {
                        flushRegion()
                        regStartMs = (frame.timeMs - hopMs / 2L).coerceAtLeast(0L)
                        regLastVoicedMs = frame.timeMs
                        activePitches.add(frame.midiNote)
                    } else {
                        regLastVoicedMs = frame.timeMs
                        activePitches.add(frame.midiNote)
                        unvoicedStreakMs = 0L
                    }
                }
            } else if (activePitches.isNotEmpty()) {
                unvoicedStreakMs += hopMs
                if (unvoicedStreakMs >= 35L) {
                    flushRegion()
                }
            }
        }
        flushRegion()

        return PitchAnalysisResult(
            regions = regions,
            contourFrames = contour,
            waveformEnvelope = waveformEnvelope,
            durationMs = durationMs
        )
    }

    fun hasEffectiveEdits(regions: List<PitchCorrectionRegion>): Boolean {
        return regions.any { reg ->
            val pitchDiff = abs(reg.targetMidiNote - reg.detectedMidiNote)
            (pitchDiff >= 0.02f && reg.correctionAmount >= 0.01f) || abs(reg.pitchDriftScale - 1f) >= 0.02f
        }
    }

    /**
     * Applies user-edited PitchCorrectionRegions using either formant-preserving TD-PSOLA (time-domain)
     * or formant-preserving Phase Vocoder (frequency-domain).
     */
    fun applyPitchCorrection(
        pcm: ShortArray,
        sampleRate: Int,
        channelCount: Int,
        regions: List<PitchCorrectionRegion>,
        method: PitchCorrectionMethod = PitchCorrectionMethod.PSOLA
    ): ShortArray {
        if (pcm.isEmpty() || regions.isEmpty() || !hasEffectiveEdits(regions)) {
            return pcm
        }

        val sr = sampleRate.coerceAtLeast(8000)
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        if (totalFrames <= 0) return pcm

        val sorted = regions.sortedBy { it.startMs }
        val needsDriftPass = sorted.any { abs(it.pitchDriftScale - 1f) >= 0.02f }

        // Precompute fine monophonic YIN pitch contour (10ms hop) for pitch marking (PSOLA) and cepstral liftering (Phase Vocoder)
        val hopFrames = (sr * 0.010f).roundToInt().coerceIn(128, 1024)
        val winSize = (sr * 0.024f).roundToInt().coerceIn(256, 2048)
        val hopCount = ((totalFrames + hopFrames - 1) / hopFrames).coerceAtLeast(1)
        val hopHz = FloatArray(hopCount)
        val windowBuf = FloatArray(winSize)
        val yinScratch = FloatArray(winSize / 2 + 2)

        for (h in 0 until hopCount) {
            val center = (h * hopFrames + hopFrames / 2).coerceAtMost(totalFrames - 1)
            val start = (center - winSize / 2).coerceAtLeast(0)
            val avail = (totalFrames - start).coerceAtMost(winSize)
            if (avail >= 128) {
                for (i in 0 until avail) {
                    val idx = (start + i) * ch
                    windowBuf[i] = if (ch == 2) {
                        0.5f * (pcm[idx] + pcm[idx + 1]) / 32768f
                    } else {
                        pcm[idx] / 32768f
                    }
                }
                if (avail < winSize) windowBuf.fill(0f, avail, winSize)
                hopHz[h] = PitchDspEngine.detectPitchHz(
                    monoWindow = windowBuf,
                    windowSize = avail,
                    sampleRate = sr.toFloat(),
                    minHz = 65f,
                    maxHz = 950f,
                    yinThreshold = 0.18f,
                    scratchDiff = yinScratch
                )
            }
        }

        val fadeMs = 12.0
        fun detectedHzAtFrame(frame: Int): Float {
            val h = (frame / hopFrames).coerceIn(0, hopCount - 1)
            val rawHz = hopHz[h]
            if (rawHz > 0f) return rawHz
            // Fallback to active region's reference pitch if frame sits inside an edited voiced region
            val timeMs = (frame * 1000.0) / sr
            for (reg in sorted) {
                if (timeMs >= reg.startMs && timeMs <= reg.endMs) {
                    return MusicalScaleHelper.midiToHz(reg.detectedMidiNote)
                }
            }
            return 0f
        }

        fun findRegionAtTime(timeMs: Double): PitchCorrectionRegion? {
            for (reg in sorted) {
                if (timeMs >= reg.startMs && timeMs <= reg.endMs) return reg
                if (reg.startMs > timeMs) break
            }
            return null
        }

        fun targetRatioAtFrame(frame: Int): Float {
            val timeMs = (frame * 1000.0) / sr
            val activeReg = findRegionAtTime(timeMs) ?: return 1f
            val baseShift = (activeReg.targetMidiNote - activeReg.detectedMidiNote) * activeReg.correctionAmount
            val driftShift = if (needsDriftPass) {
                val h = (frame / hopFrames).coerceIn(0, hopCount - 1)
                val localHz = hopHz[h]
                if (localHz > 0f) {
                    val localMidi = MusicalScaleHelper.hzToMidi(localHz)
                    val deviation = localMidi - activeReg.detectedMidiNote
                    deviation * (activeReg.pitchDriftScale - 1f) * activeReg.correctionAmount
                } else 0f
            } else 0f
            val edgeGain = minOf(
                ((timeMs - activeReg.startMs) / fadeMs).coerceIn(0.0, 1.0),
                ((activeReg.endMs - timeMs) / fadeMs).coerceIn(0.0, 1.0)
            ).toFloat()
            val totalShift = ((baseShift + driftShift) * edgeGain).coerceIn(-24f, 24f)
            return 2f.pow(totalShift / 12f).coerceIn(0.5f, 2.0f)
        }

        return when (method) {
            PitchCorrectionMethod.PSOLA -> FormantPreservingPsola.process(
                pcm = pcm,
                sampleRate = sr,
                channelCount = ch,
                targetRatioAtFrame = ::targetRatioAtFrame,
                detectedHzAtFrame = ::detectedHzAtFrame
            )
            PitchCorrectionMethod.PHASE_VOCODER -> FormantPreservingPhaseVocoder.process(
                pcm = pcm,
                sampleRate = sr,
                channelCount = ch,
                targetRatioAtFrame = ::targetRatioAtFrame,
                detectedHzAtFrame = ::detectedHzAtFrame
            )
        }
    }
}

