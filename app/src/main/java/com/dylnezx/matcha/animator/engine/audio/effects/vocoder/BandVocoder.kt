package com.dylnezx.matcha.animator.engine.audio.effects.vocoder

import com.dylnezx.matcha.animator.engine.audio.VocoderCarrierAudio
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchShift
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Multi-band channel vocoder where the audio buffer being processed acts as the Modulator.
 * Supports two carrier modes:
 *  - 0 (Oscillator): 4 waveforms (Saw, Square, Triangle, Noise), 12-note keyboard (mono or chord),
 *    octave (1..6), pitch shift, and stacked unison detune spread.
 *  - 1 (Audio Layer): Uses another audio layer's PCM aligned on the timeline as the carrier,
 *    supporting pitch shift and unison detune chorus spread.
 * Both modes pass through a 16-band biquad analysis/synthesis filter bank with adjustable
 * bandwidth (Q) and independent synthesis formant shifting.
 */
class BandVocoder(
    var bands: Int = 16,
    var carrierFreq: Float = 130.8128f,
    val sampleRate: Float = 44100f,
    var carrierMode: Int = 0, // 0 = Oscillator, 1 = Audio Layer
    var waveform: Int = 0, // 0 = Saw, 1 = Square, 2 = Triangle, 3 = Noise
    var octave: Int = 3,
    var noteIndices: List<Int> = listOf(0),
    var bandwidth: Float = 1.0f,
    var formantSemitones: Float = 0f,
    var pitchShiftSemitones: Float = 0f,
    var unisonShiftCents: Float = 12f,
    var mix: Float = 1.0f,
    var channelCount: Int = 2,
    var frameOffset: Long = 0L,
    var modulatorStartTimeMs: Long = 0L,
    var carrierAudio: VocoderCarrierAudio? = null
) {

    fun process(buffer: ShortArray) {
        if (buffer.isEmpty()) return
        val ch = channelCount.coerceIn(1, 2)
        val totalFrames = buffer.size / ch
        if (totalFrames <= 0) return

        val sr = sampleRate.coerceAtLeast(8000f)
        val bandCount = bands.coerceIn(8, 24)

        // 1. Extract mono modulator envelope input in [-1, 1]
        val modSignal = FloatArray(totalFrames)
        if (ch == 1) {
            for (f in 0 until totalFrames) {
                modSignal[f] = buffer[f] / 32768f
            }
        } else {
            for (f in 0 until totalFrames) {
                val l = buffer[f * 2] / 32768f
                val r = buffer[f * 2 + 1] / 32768f
                modSignal[f] = 0.5f * (l + r)
            }
        }

        // 2. Synthesize or extract stereo carrier signal (L & R)
        val carrierL = FloatArray(totalFrames)
        val carrierR = FloatArray(totalFrames)
        if (carrierMode == 1) {
            fillAudioLayerCarrier(carrierL, carrierR, totalFrames, sr)
        } else {
            fillOscillatorCarrier(carrierL, carrierR, totalFrames, sr)
        }

        // 3. Configure 16-band log-spaced analysis & formant-shifted synthesis bandpass filters
        val minFreq = 85f
        val maxFreq = (sr * 0.38f).coerceAtMost(7600f).coerceAtLeast(1200f)
        val effectiveQ = (3.4f / bandwidth.coerceIn(0.2f, 3.0f)).coerceIn(0.85f, 18.0f)
        val formantRatio = 2.0.pow(formantSemitones.coerceIn(-12f, 12f) / 12.0).toFloat()

        val modB0 = FloatArray(bandCount)
        val modB2 = FloatArray(bandCount)
        val modA1 = FloatArray(bandCount)
        val modA2 = FloatArray(bandCount)

        val synB0 = FloatArray(bandCount)
        val synB2 = FloatArray(bandCount)
        val synA1 = FloatArray(bandCount)
        val synA2 = FloatArray(bandCount)

        val logRatio = ln((maxFreq / minFreq).toDouble())
        for (b in 0 until bandCount) {
            val frac = if (bandCount > 1) b.toDouble() / (bandCount - 1) else 0.5
            val fMod = (minFreq * exp(logRatio * frac)).toFloat().coerceIn(50f, sr * 0.44f)
            val fSyn = (fMod * formantRatio).coerceIn(55f, sr * 0.44f)

            // Constant 0-dB peak bandpass filter coefficients (Audio EQ Cookbook)
            run {
                val w0 = (2.0 * PI * fMod / sr).toFloat()
                val alpha = sin(w0) / (2f * effectiveQ)
                val a0 = 1f + alpha
                modB0[b] = alpha / a0
                modB2[b] = -alpha / a0
                modA1[b] = (-2f * cos(w0)) / a0
                modA2[b] = (1f - alpha) / a0
            }
            run {
                val w0 = (2.0 * PI * fSyn / sr).toFloat()
                val alpha = sin(w0) / (2f * effectiveQ)
                val a0 = 1f + alpha
                synB0[b] = alpha / a0
                synB2[b] = -alpha / a0
                synA1[b] = (-2f * cos(w0)) / a0
                synA2[b] = (1f - alpha) / a0
            }
        }

        // Envelope follower coefficients (~4ms fast attack, ~36ms smooth release)
        val attackCoeff = exp(-1.0 / (0.004 * sr)).toFloat()
        val releaseCoeff = exp(-1.0 / (0.036 * sr)).toFloat()
        val envBoost = (1.65f + (bandCount / 16f) * 0.65f) * sqrt(effectiveQ / 3.4f).coerceIn(0.75f, 1.8f)

        // Filter state arrays (flat for cache locality and zero GC churn)
        val mx1 = FloatArray(bandCount)
        val mx2 = FloatArray(bandCount)
        val my1 = FloatArray(bandCount)
        val my2 = FloatArray(bandCount)
        val env = FloatArray(bandCount)

        val sxL1 = FloatArray(bandCount)
        val sxL2 = FloatArray(bandCount)
        val syL1 = FloatArray(bandCount)
        val syL2 = FloatArray(bandCount)

        val sxR1 = FloatArray(bandCount)
        val sxR2 = FloatArray(bandCount)
        val syR1 = FloatArray(bandCount)
        val syR2 = FloatArray(bandCount)

        val wetMix = mix.coerceIn(0f, 1f)
        val dryMix = 1f - wetMix

        // 4. Process frame-by-frame through the vocoder bank
        for (f in 0 until totalFrames) {
            val mIn = modSignal[f]
            val cInL = carrierL[f]
            val cInR = carrierR[f]

            var outL = 0f
            var outR = 0f

            for (b in 0 until bandCount) {
                // Modulator analysis bandpass
                val mOut = modB0[b] * mIn + modB2[b] * mx2[b] - modA1[b] * my1[b] - modA2[b] * my2[b]
                mx2[b] = mx1[b]
                mx1[b] = mIn
                my2[b] = my1[b]
                my1[b] = mOut

                // Rectify + asymmetric envelope follower
                val rect = abs(mOut)
                val prevEnv = env[b]
                val nextEnv = if (rect > prevEnv) {
                    attackCoeff * prevEnv + (1f - attackCoeff) * rect
                } else {
                    releaseCoeff * prevEnv + (1f - releaseCoeff) * rect
                }
                env[b] = nextEnv

                // Synthesis bandpass on carrier L
                val sOutL = synB0[b] * cInL + synB2[b] * sxL2[b] - synA1[b] * syL1[b] - synA2[b] * syL2[b]
                sxL2[b] = sxL1[b]
                sxL1[b] = cInL
                syL2[b] = syL1[b]
                syL1[b] = sOutL

                outL += sOutL * nextEnv

                if (ch == 2) {
                    val sOutR = synB0[b] * cInR + synB2[b] * sxR2[b] - synA1[b] * syR1[b] - synA2[b] * syR2[b]
                    sxR2[b] = sxR1[b]
                    sxR1[b] = cInR
                    syR2[b] = syR1[b]
                    syR1[b] = sOutR

                    outR += sOutR * nextEnv
                }
            }

            // Soft limiter + wet/dry mix
            val wetL = tanh((outL * envBoost).toDouble()).toFloat()
            if (ch == 1) {
                val dry = buffer[f] / 32768f
                val mixed = (dry * dryMix + wetL * wetMix) * 32767f
                buffer[f] = mixed.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            } else {
                val wetR = tanh((outR * envBoost).toDouble()).toFloat()
                val dryL = buffer[f * 2] / 32768f
                val dryR = buffer[f * 2 + 1] / 32768f
                val mixedL = (dryL * dryMix + wetL * wetMix) * 32767f
                val mixedR = (dryR * dryMix + wetR * wetMix) * 32767f
                buffer[f * 2] = mixedL.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                buffer[f * 2 + 1] = mixedR.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private fun fillOscillatorCarrier(
        carrierL: FloatArray,
        carrierR: FloatArray,
        totalFrames: Int,
        sr: Float
    ) {
        val activeNotes = noteIndices.distinct().filter { it in 0..11 }.ifEmpty { listOf(0) }
        val safeOctave = octave.coerceIn(1, 6)
        val pitchFactor = 2.0.pow(pitchShiftSemitones.coerceIn(-24f, 24f) / 12.0)

        // Unison stack: 1 voice when unison <= 0.5 cents, 5 stereo-spread voices otherwise
        val cents = unisonShiftCents.coerceIn(0f, 100f)
        val detuneOffsetsSt: DoubleArray
        val panPositions: FloatArray
        val initialPhases: DoubleArray
        if (cents <= 0.5f) {
            detuneOffsetsSt = doubleArrayOf(0.0)
            panPositions = floatArrayOf(0f)
            initialPhases = doubleArrayOf(0.0)
        } else {
            val spreadSt = cents / 100.0
            detuneOffsetsSt = doubleArrayOf(-spreadSt, -spreadSt * 0.5, 0.0, spreadSt * 0.5, spreadSt)
            panPositions = floatArrayOf(-0.65f, -0.32f, 0f, 0.32f, 0.65f)
            initialPhases = doubleArrayOf(0.07, 0.23, 0.41, 0.67, 0.83)
        }

        val voiceCount = activeNotes.size * detuneOffsetsSt.size
        val norm = 1.0f / sqrt(voiceCount.toFloat().coerceAtLeast(1f))
        val waveType = waveform.coerceIn(0, 3)

        if (waveType == 3) {
            // Deterministic pseudo-random white/bright noise generator seeded by frameOffset
            var seedL = (frameOffset * 747796405L + 2891336453L).toInt()
            var seedR = (frameOffset * 277803737L + 1442695041L).toInt()
            val noiseSpread = (cents / 100f).coerceIn(0f, 1f)
            for (f in 0 until totalFrames) {
                seedL = seedL * 1664525 + 1013904223
                seedR = seedR * 1664525 + 1013904223
                val nL = ((seedL shr 16) / 32768f).coerceIn(-1f, 1f)
                val nR = ((seedR shr 16) / 32768f).coerceIn(-1f, 1f)
                carrierL[f] = nL * 0.75f
                carrierR[f] = (nL * (1f - noiseSpread * 0.8f) + nR * (noiseSpread * 0.8f)) * 0.75f
            }
            return
        }

        // Precompute voice frequencies & phase increments
        val phases = DoubleArray(voiceCount)
        val phaseIncs = DoubleArray(voiceCount)
        val panL = FloatArray(voiceCount)
        val panR = FloatArray(voiceCount)
        var vIdx = 0
        for (noteIdx in activeNotes) {
            // MIDI note: C3 = 48 (~130.81 Hz), A4 = 69 (440 Hz)
            val midi = (safeOctave + 1) * 12 + noteIdx
            val baseFreq = if (noteIndices.isEmpty()) {
                carrierFreq.toDouble().coerceIn(20.0, 4000.0)
            } else {
                440.0 * 2.0.pow((midi - 69) / 12.0)
            }
            for (u in detuneOffsetsSt.indices) {
                val freq = (baseFreq * pitchFactor * 2.0.pow(detuneOffsetsSt[u] / 12.0))
                    .coerceIn(20.0, sr * 0.45)
                val inc = freq / sr
                phaseIncs[vIdx] = inc
                // Offset phase deterministically by frameOffset for smooth block automation
                val startPhase = (initialPhases[u] + frameOffset * inc) % 1.0
                phases[vIdx] = if (startPhase < 0.0) startPhase + 1.0 else startPhase
                val p = panPositions[u]
                panL[vIdx] = sqrt((1f - p) * 0.5f) * norm
                panR[vIdx] = sqrt((1f + p) * 0.5f) * norm
                vIdx++
            }
        }

        for (f in 0 until totalFrames) {
            var sumL = 0f
            var sumR = 0f
            for (v in 0 until voiceCount) {
                val ph = phases[v]
                val sample = when (waveType) {
                    0 -> (2.0 * ph - 1.0).toFloat() // Saw
                    1 -> if (ph < 0.5) 0.9f else -0.9f // Square
                    else -> (1.0 - 4.0 * abs(ph - 0.5)).toFloat() // Triangle
                }
                sumL += sample * panL[v]
                sumR += sample * panR[v]
                var nextPh = ph + phaseIncs[v]
                if (nextPh >= 1.0) nextPh -= 1.0
                phases[v] = nextPh
            }
            carrierL[f] = sumL
            carrierR[f] = sumR
        }
    }

    private fun fillAudioLayerCarrier(
        carrierL: FloatArray,
        carrierR: FloatArray,
        totalFrames: Int,
        modSr: Float
    ) {
        val cAudio = carrierAudio ?: return
        if (cAudio.pcm.isEmpty()) return

        val cCh = cAudio.channelCount.coerceIn(1, 2)
        val cTotalFrames = cAudio.pcm.size / cCh
        if (cTotalFrames <= 0) return

        val cSr = cAudio.sampleRate.toFloat().coerceAtLeast(8000f)
        val offsetFramesDouble = ((modulatorStartTimeMs - cAudio.startTimeMs) / 1000.0) * cSr
        val rateRatio = cSr / modSr

        // Extract aligned segment at modulator's sample rate
        val alignedLen = totalFrames * 2
        val alignedInterleaved = ShortArray(alignedLen)
        for (f in 0 until totalFrames) {
            val modAbsFrame = frameOffset + f
            val srcFramePos = offsetFramesDouble + modAbsFrame * rateRatio
            val idx0 = srcFramePos.toInt()
            if (idx0 in 0 until cTotalFrames) {
                val idx1 = (idx0 + 1).coerceAtMost(cTotalFrames - 1)
                val frac = (srcFramePos - idx0).toFloat().coerceIn(0f, 1f)
                val l0 = cAudio.pcm[idx0 * cCh].toFloat()
                val l1 = cAudio.pcm[idx1 * cCh].toFloat()
                val lSample = (l0 * (1f - frac) + l1 * frac).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                val rSample = if (cCh == 2) {
                    val r0 = cAudio.pcm[idx0 * 2 + 1].toFloat()
                    val r1 = cAudio.pcm[idx1 * 2 + 1].toFloat()
                    (r0 * (1f - frac) + r1 * frac).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                } else {
                    lSample
                }
                alignedInterleaved[f * 2] = lSample
                alignedInterleaved[f * 2 + 1] = rSample
            }
        }

        // Apply Pitch Shift if requested while preserving timeline length
        val pitched = if (abs(pitchShiftSemitones) > 0.05f) {
            val shifted = PitchShift(
                semitones = pitchShiftSemitones.coerceIn(-24f, 24f),
                sampleRate = modSr
            ).process(alignedInterleaved)
            if (shifted.size >= alignedLen) shifted else ShortArray(alignedLen).also {
                System.arraycopy(shifted, 0, it, 0, shifted.size)
            }
        } else {
            alignedInterleaved
        }

        // Convert to float & apply Unison Shift (detuned stereo chorus/micro-pitch voices)
        val cents = unisonShiftCents.coerceIn(0f, 100f)
        if (cents <= 0.5f) {
            for (f in 0 until totalFrames) {
                carrierL[f] = pitched[f * 2] / 32768f
                carrierR[f] = pitched[f * 2 + 1] / 32768f
            }
        } else {
            // 3-voice unison chorus with modulated fractional delay proportional to unison cents
            val maxDelaySamples = (0.012f * modSr).coerceAtLeast(16f)
            val depthSamples = maxDelaySamples * (cents / 100f)
            val lfoRate = 0.8f + (cents / 100f) * 2.4f
            for (f in 0 until totalFrames) {
                val baseL = pitched[f * 2] / 32768f
                val baseR = pitched[f * 2 + 1] / 32768f

                val tSec = (frameOffset + f) / modSr
                val lfo = sin(2.0 * PI * lfoRate * tSec).toFloat()
                val d1 = ((1f + lfo) * 0.5f * depthSamples).toInt().coerceIn(0, f)
                val d2 = ((1f - lfo) * 0.5f * depthSamples).toInt().coerceIn(0, f)

                val tapL = pitched[(f - d1) * 2] / 32768f
                val tapR = pitched[(f - d2) * 2 + 1] / 32768f

                carrierL[f] = (baseL * 0.6f + tapL * 0.45f + tapR * 0.2f).coerceIn(-1.5f, 1.5f)
                carrierR[f] = (baseR * 0.6f + tapR * 0.45f + tapL * 0.2f).coerceIn(-1.5f, 1.5f)
            }
        }
    }
}
