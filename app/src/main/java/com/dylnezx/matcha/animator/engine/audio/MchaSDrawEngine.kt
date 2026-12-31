package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Converted Android MIDI synthesizer engine for MchaSDraw (from MatchaSynthDraw).
 *
 * Features:
 * - 2048-sample single-cycle drawable wavetable with Sine / Saw / Square / Triangle / Random generators,
 *   circular Smooth filter (0.35 neighbor blend), and peak Normalize transform
 * - Up to 9 stereo-spread Unison sub-voices with Detune
 * - Vibrato LFO (VibRate / VibDep) & exponential Glide portamento
 * - ZDF resonant State-Variable Low-Pass Filter (Cutoff / Reso up to k = 1.95f)
 * - ADSR envelope & Stereo Cross-Feedback Delay (DlyTime / DlyMix) + soft limiting
 */
enum class MchaSDrawPreset(val label: String) {
    SINE("Sine"),
    SAW("Saw"),
    SQUARE("Square"),
    TRIANGLE("Triangle"),
    RANDOM("Random")
}

data class MchaSDrawParams(
    val table2048: FloatArray,
    val attack: Float = 0.05f,
    val decay: Float = 0.35f,
    val sustain: Float = 0.75f,
    val release: Float = 0.30f,
    val cutoff: Float = 0.85f,
    val reso: Float = 0.15f,
    val unison: Float = 0.34f,
    val detune: Float = 0.25f,
    val vibRate: Float = 0.45f,
    val vibDep: Float = 0.00f,
    val dlyTime: Float = 0.40f,
    val dlyMix: Float = 0.20f,
    val glide: Float = 0.00f,
    val volume: Float = 0.70f
) {
    val unisonVoices: Int
        get() = (1 + (unison.coerceIn(0f, 1f) * 8f).roundToInt()).coerceIn(1, MchaSDrawEngine.MAX_UNISON)

    companion object {
        fun fromLayer(layer: MidiNoteLayer): MchaSDrawParams {
            return MchaSDrawParams(
                table2048 = MchaSDrawEngine.resampleTo2048(layer.drawWavetable),
                attack = layer.drawAttack.coerceIn(0f, 1f),
                decay = layer.drawDecay.coerceIn(0f, 1f),
                sustain = layer.drawSustain.coerceIn(0f, 1f),
                release = layer.drawRelease.coerceIn(0f, 1f),
                cutoff = layer.drawCutoff.coerceIn(0f, 1f),
                reso = layer.drawReso.coerceIn(0f, 1f),
                unison = layer.drawUnison.coerceIn(0f, 1f),
                detune = layer.drawDetune.coerceIn(0f, 1f),
                vibRate = layer.drawVibRate.coerceIn(0f, 1f),
                vibDep = layer.drawVibDep.coerceIn(0f, 1f),
                dlyTime = layer.drawDlyTime.coerceIn(0f, 1f),
                dlyMix = layer.drawDlyMix.coerceIn(0f, 1f),
                glide = layer.drawGlide.coerceIn(0f, 1f),
                volume = layer.drawVolume.coerceIn(0f, 1f)
            )
        }
    }
}

class MchaSDrawVoiceState {
    val subPhases = DoubleArray(MchaSDrawEngine.MAX_UNISON)
    var currentFreq: Double = 261.63
    var targetFreq: Double = 261.63
    var vibPhase: Double = 0.0
    var svfIc1L: Float = 0f
    var svfIc2L: Float = 0f
    var svfIc1R: Float = 0f
    var svfIc2R: Float = 0f

    fun reset(freq: Double, startFreq: Double, seed: Int) {
        currentFreq = if (startFreq > 0.0) startFreq else freq
        targetFreq = freq
        vibPhase = 0.0
        svfIc1L = 0f
        svfIc2L = 0f
        svfIc1R = 0f
        svfIc2R = 0f
        // Deterministic spread initial sub-phases to prevent huge DC thump on chord onset
        var s = seed xor 0x3C6EF372
        for (i in 0 until MchaSDrawEngine.MAX_UNISON) {
            s = s * 1664525 + 1013904223
            subPhases[i] = if (i == 0) 0.0 else ((s ushr 16) and 0xFFFF) / 65536.0
        }
    }

    fun fastForward(elapsedFrames: Long, sampleRate: Int, params: MchaSDrawParams) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val uVoices = params.unisonVoices
        val detuneSemisMax = params.detune * 0.45
        val vibHz = 0.5 + params.vibRate * 11.5
        vibPhase = (vibPhase + vibHz * elapsedFrames / sr) % 1.0
        currentFreq = targetFreq
        for (u in 0 until uVoices) {
            val spread = if (uVoices == 1) 0.0 else ((u.toDouble() / (uVoices - 1)) * 2.0 - 1.0)
            val detuneRatio = 2.0.pow((spread * detuneSemisMax) / 12.0)
            val inc = (targetFreq * detuneRatio) / sr
            subPhases[u] = (subPhases[u] + inc * elapsedFrames) % 1.0
        }
    }

    fun renderSample(
        sampleRate: Int,
        params: MchaSDrawParams,
        amp: Float,
        gainL: Float,
        gainR: Float
    ): Pair<Float, Float> {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val table = params.table2048

        // Exponential pitch glide
        if (params.glide > 0.001f && abs(targetFreq - currentFreq) > 0.01) {
            val glideSec = 0.005 + params.glide.toDouble().pow(1.6) * 0.495
            val gCoeff = 1.0 - exp(-2.0 / (glideSec * sr))
            currentFreq += (targetFreq - currentFreq) * gCoeff
        } else {
            currentFreq = targetFreq
        }

        // Vibrato LFO
        val vibHz = 0.5 + params.vibRate * 11.5
        vibPhase = (vibPhase + vibHz / sr) % 1.0
        val vibFactor = if (params.vibDep > 0.001f) {
            val semis = sin(2.0 * PI * vibPhase) * (params.vibDep * 1.0)
            2.0.pow(semis / 12.0)
        } else {
            1.0
        }

        val effFreq = (currentFreq * vibFactor).coerceIn(20.0, sr * 0.42)
        val uVoices = params.unisonVoices
        val detuneSemisMax = params.detune * 0.45
        val uNorm = 1f / sqrt(uVoices.toFloat())

        var rawL = 0f
        var rawR = 0f
        for (u in 0 until uVoices) {
            val spread = if (uVoices == 1) 0.0 else ((u.toDouble() / (uVoices - 1)) * 2.0 - 1.0)
            val detuneRatio = 2.0.pow((spread * detuneSemisMax) / 12.0)
            val inc = (effFreq * detuneRatio) / sr
            val ph = subPhases[u]
            val fIdx = ph * MchaSDrawEngine.TABLE_SIZE
            val i0 = floor(fIdx).toInt() and (MchaSDrawEngine.TABLE_SIZE - 1)
            val i1 = (i0 + 1) and (MchaSDrawEngine.TABLE_SIZE - 1)
            val frac = (fIdx - floor(fIdx)).toFloat()
            val wSample = table[i0] + (table[i1] - table[i0]) * frac
            subPhases[u] = (ph + inc) % 1.0

            val pan = (spread * 0.5).toFloat()
            rawL += wSample * (1f - pan * 0.45f)
            rawR += wSample * (1f + pan * 0.45f)
        }
        rawL *= uNorm * 0.42f
        rawR *= uNorm * 0.42f

        // ZDF State-Variable Low-Pass Filter matching Cutoff / Reso (k up to 1.95f)
        val cutoffHz = (40.0 * (472.5).pow(params.cutoff.toDouble())).coerceIn(40.0, sr * 0.44)
        val g = tan(PI * cutoffHz / sr).toFloat()
        val k = (2.0f - (params.reso * 1.95f).coerceIn(0f, 1.95f)).coerceAtLeast(0.05f)
        val a1 = 1f / (1f + g * (g + k))
        val a2 = g * a1
        val a3 = g * a2

        val v3L = rawL - svfIc2L
        val v1L = a1 * svfIc1L + a2 * v3L
        val v2L = svfIc2L + a2 * svfIc1L + a3 * v3L
        svfIc1L = 2f * v1L - svfIc1L
        svfIc2L = 2f * v2L - svfIc2L

        val v3R = rawR - svfIc2R
        val v1R = a1 * svfIc1R + a2 * v3R
        val v2R = svfIc2R + a2 * svfIc1R + a3 * v3R
        svfIc1R = 2f * v1R - svfIc1R
        svfIc2R = 2f * v2R - svfIc2R

        return Pair(v2L * amp * gainL, v2R * amp * gainR)
    }
}

class MchaSDrawStereoDelay(maxDelaySamples: Int = 65536) {
    private val mask: Int
    private val bufL: FloatArray
    private val bufR: FloatArray
    private var writeIdx = 0

    init {
        var pow2 = 1024
        while (pow2 < maxDelaySamples) pow2 = pow2 shl 1
        mask = pow2 - 1
        bufL = FloatArray(pow2)
        bufR = FloatArray(pow2)
    }

    fun reset() {
        bufL.fill(0f)
        bufR.fill(0f)
        writeIdx = 0
    }

    fun processBlock(
        mix: FloatArray,
        frameCount: Int,
        channels: Int,
        sampleRate: Int,
        params: MchaSDrawParams
    ) {
        val dlyMix = params.dlyMix.coerceIn(0f, 1f)
        val volScale = (params.volume * 1.35f).coerceIn(0f, 1.5f)
        if (dlyMix <= 0.001f) {
            if (abs(volScale - 1f) >= 0.001f) {
                for (i in 0 until frameCount * channels) {
                    mix[i] *= volScale
                }
            }
            return
        }

        val delaySec = 0.02 + params.dlyTime.toDouble() * 0.73
        val delaySamplesL = (delaySec * sampleRate).roundToInt().coerceIn(1, bufL.size - 2)
        // Slight stereo offset on R for wide ping-pong ambience
        val delaySamplesR = ((delaySec * 0.75) * sampleRate).roundToInt().coerceIn(1, bufR.size - 2)
        val feedback = 0.49f

        for (f in 0 until frameCount) {
            val baseIdx = f * channels
            val inL = mix[baseIdx]
            val inR = if (channels == 2) mix[baseIdx + 1] else inL

            val rdL = (writeIdx - delaySamplesL) and mask
            val rdR = (writeIdx - delaySamplesR) and mask
            val dL = bufL[rdL]
            val dR = bufR[rdR]

            // Cross-stereo feedback
            bufL[writeIdx] = (inL + dR * feedback).coerceIn(-4f, 4f)
            bufR[writeIdx] = (inR + dL * feedback).coerceIn(-4f, 4f)
            writeIdx = (writeIdx + 1) and mask

            val wetL = inL * (1f - dlyMix * 0.45f) + (dL * 0.6f + dR * 0.4f) * dlyMix
            val wetR = inR * (1f - dlyMix * 0.45f) + (dR * 0.6f + dL * 0.4f) * dlyMix
            mix[baseIdx] = wetL * volScale
            if (channels == 2) {
                mix[baseIdx + 1] = wetR * volScale
            }
        }
    }
}

object MchaSDrawEngine {
    const val TABLE_SIZE = 2048
    const val UI_TABLE_SIZE = 256
    const val MAX_UNISON = 9

    fun adsrFrames(params: MchaSDrawParams, sampleRate: Int): Triple<Int, Int, Int> {
        val sr = sampleRate.coerceAtLeast(8000)
        // Exponential mapping so small slider steps stay responsive
        val atkSec = 0.002 + params.attack.toDouble().pow(2.0) * 1.998
        val decSec = 0.010 + params.decay.toDouble().pow(2.0) * 2.990
        val relSec = 0.010 + params.release.toDouble().pow(2.0) * 3.990
        return Triple(
            (atkSec * sr).roundToInt().coerceAtLeast(1),
            (decSec * sr).roundToInt().coerceAtLeast(1),
            (relSec * sr).roundToInt().coerceAtLeast(1)
        )
    }

    fun generatePreset(preset: MchaSDrawPreset, size: Int = UI_TABLE_SIZE, seed: Int = 1337): List<Float> {
        val n = size.coerceIn(32, TABLE_SIZE)
        val rng = Random(seed)
        return List(n) { i ->
            val phase = i.toDouble() / n.toDouble()
            when (preset) {
                MchaSDrawPreset.SINE -> sin(2.0 * PI * phase).toFloat()
                MchaSDrawPreset.SAW -> (1.0 - 2.0 * phase).toFloat()
                MchaSDrawPreset.SQUARE -> if (phase < 0.5) 0.9f else -0.9f
                MchaSDrawPreset.TRIANGLE -> {
                    when {
                        phase < 0.25 -> (4.0 * phase).toFloat()
                        phase < 0.75 -> (2.0 - 4.0 * phase).toFloat()
                        else -> (4.0 * phase - 4.0).toFloat()
                    }
                }
                MchaSDrawPreset.RANDOM -> (rng.nextFloat() * 2f - 1f) * 0.85f
            }
        }
    }

    /**
     * Circular neighbor smoothing matching MatchaSynthDraw's 0.35 smoothing factor.
     */
    fun smoothWavetable(table: List<Float>, blend: Float = 0.35f): List<Float> {
        val src = if (table.isEmpty()) generatePreset(MchaSDrawPreset.SINE) else table
        val n = src.size
        val b = blend.coerceIn(0f, 1f)
        return List(n) { i ->
            val prev = src[(i - 1 + n) % n]
            val cur = src[i]
            val next = src[(i + 1) % n]
            val avg = (prev + cur + next) / 3f
            (cur * (1f - b) + avg * b).coerceIn(-1f, 1f)
        }
    }

    /**
     * Peak normalize wavetable to [-1f, 1f].
     */
    fun normalizeWavetable(table: List<Float>): List<Float> {
        val src = if (table.isEmpty()) generatePreset(MchaSDrawPreset.SINE) else table
        var maxAbs = 0f
        for (v in src) {
            val a = abs(v)
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs < 1e-4f) return generatePreset(MchaSDrawPreset.SINE, src.size)
        val scale = 1f / maxAbs
        return src.map { (it * scale).coerceIn(-1f, 1f) }
    }

    fun resampleTo2048(uiTable: List<Float>): FloatArray {
        val src = if (uiTable.size >= 8) uiTable else generatePreset(MchaSDrawPreset.SINE)
        val out = FloatArray(TABLE_SIZE)
        val n = src.size
        for (i in 0 until TABLE_SIZE) {
            val pos = (i.toDouble() / TABLE_SIZE.toDouble()) * n.toDouble()
            val i0 = floor(pos).toInt() % n
            val i1 = (i0 + 1) % n
            val frac = (pos - floor(pos)).toFloat()
            out[i] = (src[i0] + (src[i1] - src[i0]) * frac).coerceIn(-1f, 1f)
        }
        return out
    }

    fun synthesizeOffline(
        layer: MidiNoteLayer,
        projectBpm: Float,
        sampleRate: Int = 44100,
        channelCount: Int = 2
    ): ShortArray {
        val ch = channelCount.coerceIn(1, 2)
        val sr = sampleRate.coerceAtLeast(8000)
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val totalFrames = ((layer.durationMs * sr.toLong()) / 1000L).toInt().coerceAtLeast(0)
        if (totalFrames == 0 || layer.notes.isEmpty()) {
            return ShortArray(totalFrames * ch)
        }

        val params = MchaSDrawParams.fromLayer(layer)
        val (attackFrames, decayFrames, releaseFrames) = adsrFrames(params, sr)
        val sustain = params.sustain

        val mix = FloatArray(totalFrames * ch)
        val secPerBeat = 60.0 / safeBpm.toDouble()
        val sortedNotes = MidiEventScheduler.expandNotesForLayer(layer, safeBpm).sortedBy { it.startBeat }
        val voice = MchaSDrawVoiceState()
        var lastNoteFreq = -1.0

        for (note in sortedNotes) {
            val startSec = note.startBeat.coerceAtLeast(0f) * secPerBeat
            val durSec = note.durationBeats.coerceAtLeast(0.05f) * secPerBeat
            val startFrame = (startSec * sr).roundToInt()
            if (startFrame >= totalFrames) continue

            val noteOnFrames = (durSec * sr).roundToInt().coerceAtLeast(1)
            val totalNoteFrames = noteOnFrames + releaseFrames
            val endFrame = (startFrame + totalNoteFrames).coerceAtMost(totalFrames)
            val vel = note.velocity.coerceIn(0.05f, 1.0f)
            val midi = note.midiNote.coerceIn(0, 127)
            val freq = 440.0 * 2.0.pow((midi - 69) / 12.0)

            val pan = if (ch == 2) ((midi - 60) / 48f).coerceIn(-0.4f, 0.4f) else 0f
            val gainL = if (ch == 2) (1f - pan * 0.35f) else 1f
            val gainR = if (ch == 2) (1f + pan * 0.35f) else 1f

            val seed = (midi * 73856093) xor (startFrame * 19349663) xor 0x5A17
            voice.reset(
                freq = freq,
                startFreq = if (lastNoteFreq > 0.0 && params.glide > 0.001f) lastNoteFreq else freq,
                seed = seed
            )
            lastNoteFreq = freq

            val layerVol = effectiveVolume(layer).coerceIn(0f, 2f)

            for (frame in startFrame until endFrame) {
                val localFrame = frame - startFrame
                val env: Float = if (localFrame < noteOnFrames) {
                    when {
                        localFrame < attackFrames -> localFrame.toFloat() / attackFrames.toFloat()
                        localFrame < attackFrames + decayFrames -> {
                            val dFrac = (localFrame - attackFrames).toFloat() / decayFrames.toFloat()
                            1f - (1f - sustain) * dFrac
                        }
                        else -> sustain
                    }
                } else {
                    val relFrame = localFrame - noteOnFrames
                    val sustainAtRelease = when {
                        noteOnFrames < attackFrames -> noteOnFrames.toFloat() / attackFrames.toFloat()
                        noteOnFrames < attackFrames + decayFrames -> {
                            val dFrac = (noteOnFrames - attackFrames).toFloat() / decayFrames.toFloat()
                            1f - (1f - sustain) * dFrac
                        }
                        else -> sustain
                    }
                    (sustainAtRelease * (1f - relFrame.toFloat() / releaseFrames.toFloat())).coerceAtLeast(0f)
                }

                val amp = env * vel * layerVol
                val (sL, sR) = voice.renderSample(sr, params, amp, gainL, gainR)
                val outIdx = frame * ch
                mix[outIdx] += sL
                if (ch == 2) {
                    mix[outIdx + 1] += sR
                }
            }
        }

        val delay = MchaSDrawStereoDelay(maxDelaySamples = (sr * 1).coerceAtLeast(65536))
        delay.processBlock(mix, totalFrames, ch, sr, params)

        val out = ShortArray(mix.size)
        for (i in mix.indices) {
            val v = mix[i]
            val limited = if (abs(v) > 0.85f) tanh(v.toDouble()).toFloat() else v
            out[i] = (limited * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }
}
