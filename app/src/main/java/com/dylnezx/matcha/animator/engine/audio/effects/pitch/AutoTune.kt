package com.dylnezx.matcha.animator.engine.audio.effects.pitch

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Stateful real-time & offline AutoTune effect using YIN pitch detection,
 * musical scale quantization (Key + Scale), retune speed smoothing,
 * humanize tolerance, correction depth, and selectable formant-preserving
 * time-domain (TD-PSOLA) or frequency-domain (Phase Vocoder) pitch shifting.
 */
class AutoTune(
    var speed: Float = 0.85f,
    var keyIndex: Int = 0,
    var scaleIndex: Int = 0,
    var correction: Float = 1.0f,
    var humanize: Float = 0.15f,
    var mix: Float = 1.0f,
    val sampleRate: Float = 44100f,
    val channelCount: Int = 2,
    var pitchMethod: PitchCorrectionMethod = PitchCorrectionMethod.PSOLA
) {
    constructor(speed: Float, scale: String) : this(
        speed = speed,
        keyIndex = 0,
        scaleIndex = MusicalScaleHelper.scaleIndexFromName(scale)
    )

    private val ch = channelCount.coerceIn(1, 2)
    private val analysisSize = 1024
    private val hopSize = 256
    private val analysisBuf = FloatArray(analysisSize)
    private val analysisOrdered = FloatArray(analysisSize)
    private val yinScratch = FloatArray(analysisSize / 2 + 2)
    private var analysisWriteIdx = 0
    private var samplesUntilAnalyze = hopSize

    private val psolaShifter = StreamingPsolaPitchShifter(sampleRate = sampleRate, channelCount = ch)
    private val pvShifter = StreamingPhaseVocoderPitchShifter(sampleRate = sampleRate, channelCount = ch)
    private var activeMethod = pitchMethod

    private var smoothedSemitones = 0f
    private var lastDetectedMidi = 0f
    private var targetRatio = 1f

    fun reset() {
        analysisBuf.fill(0f)
        analysisOrdered.fill(0f)
        analysisWriteIdx = 0
        samplesUntilAnalyze = hopSize
        psolaShifter.reset()
        pvShifter.reset()
        smoothedSemitones = 0f
        lastDetectedMidi = 0f
        targetRatio = 1f
    }

    private fun updatePitchTarget() {
        var idx = analysisWriteIdx
        for (i in 0 until analysisSize) {
            analysisOrdered[i] = analysisBuf[idx]
            idx = (idx + 1) % analysisSize
        }

        val hz = PitchDspEngine.detectPitchHz(
            monoWindow = analysisOrdered,
            windowSize = analysisSize,
            sampleRate = sampleRate,
            minHz = 70f,
            maxHz = 950f,
            yinThreshold = 0.18f,
            scratchDiff = yinScratch
        )
        psolaShifter.updateDetectedHz(hz)
        pvShifter.updateDetectedHz(hz)

        val retune = speed.coerceIn(0f, 1f)
        val corr = correction.coerceIn(0f, 1f)
        val hum = humanize.coerceIn(0f, 1f)

        val desiredSemitones = if (hz > 0f) {
            val midi = MusicalScaleHelper.hzToMidi(hz)
            lastDetectedMidi = midi
            val snapped = MusicalScaleHelper.snapMidiToScale(midi, keyIndex, scaleIndex)
            var diff = snapped - midi

            // Humanize protects subtle natural vibrato near the target note
            val deadband = 0.35f * hum
            if (deadband > 0.005f && abs(diff) < deadband) {
                diff *= (abs(diff) / deadband) * 0.35f
            }
            (diff * corr).coerceIn(-12f, 12f)
        } else {
            // Gently decay pitch shift back toward neutral during unvoiced frames
            smoothedSemitones * 0.85f
        }

        val alpha = (0.04f + 0.96f * (retune * retune)).coerceIn(0.03f, 1f)
        smoothedSemitones += (desiredSemitones - smoothedSemitones) * alpha
        targetRatio = 2f.pow(smoothedSemitones / 12f).coerceIn(0.5f, 2.0f)
    }

    fun processBlock(buffer: ShortArray, frameCount: Int) {
        if (buffer.isEmpty() || frameCount <= 0) return
        if (activeMethod != pitchMethod) {
            activeMethod = pitchMethod
            if (activeMethod == PitchCorrectionMethod.PSOLA) {
                psolaShifter.reset()
            } else {
                pvShifter.reset()
            }
        }
        val wetMix = mix.coerceIn(0f, 1f)
        val totalFrames = minOf(frameCount, buffer.size / ch)

        for (f in 0 until totalFrames) {
            val baseIdx = f * ch
            val inL = buffer[baseIdx] / 32768f
            val inR = if (ch == 2) buffer[baseIdx + 1] / 32768f else inL
            val mono = if (ch == 2) 0.5f * (inL + inR) else inL

            analysisBuf[analysisWriteIdx] = mono
            analysisWriteIdx = (analysisWriteIdx + 1) % analysisSize
            samplesUntilAnalyze--
            if (samplesUntilAnalyze <= 0) {
                updatePitchTarget()
                samplesUntilAnalyze = hopSize
            }

            val (shiftedL, shiftedR) = if (activeMethod == PitchCorrectionMethod.PHASE_VOCODER) {
                pvShifter.processFrame(inL, inR, targetRatio)
            } else {
                psolaShifter.processFrame(inL, inR, targetRatio)
            }
            val outL = inL * (1f - wetMix) + shiftedL * wetMix
            val outR = inR * (1f - wetMix) + shiftedR * wetMix

            buffer[baseIdx] = (outL * 32767f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            if (ch == 2) {
                buffer[baseIdx + 1] = (outR * 32767f).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    fun process(buffer: ShortArray) {
        if (buffer.isEmpty()) return
        reset()
        processBlock(buffer, buffer.size / ch)
    }
}

