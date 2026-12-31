package com.dylnezx.matcha.animator.engine.audio.effects.misc

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Reusable holder so the audio thread does not allocate maps or objects each block. */
class ChorusFlangerParams {
    var mode = 0              // 0 = Stereo Chorus, 1 = Flanger, 2 = Ensemble
    var inputDb = 0f
    var outputDb = 0f
    var rateHz = 0.8f
    var depth = 0.5f          // 0..1
    var phaseDeg = 45f        // 0..180, right channel LFO offset
    var feedback = 0f         // -0.95..0.95
    var mix = 0.5f            // 0..1
    var lowCutHz = 20f        // wet-path high-pass, <= 21 means off

    fun load(p: Map<String, Float>, projectBpm: Float) {
        mode = (p["Mode"] ?: 0f).toInt().coerceIn(0, 2)
        inputDb = (p["InputGain"] ?: 0f).coerceIn(-24f, 12f)
        outputDb = (p["OutputGain"] ?: 0f).coerceIn(-24f, 12f)
        val sync = (p["SyncBpm"] ?: 0f) > 0.5f
        rateHz = if (sync) {
            divisionToHz((p["RateDivision"] ?: 3f).toInt().coerceIn(0, 6), projectBpm)
        } else {
            (p["LfoRate"] ?: 0.8f).coerceIn(0.05f, 20f)
        }
        depth = (p["Depth"] ?: 0.5f).coerceIn(0f, 1f)
        phaseDeg = (p["Phase"] ?: 45f).coerceIn(0f, 180f)
        feedback = (p["Feedback"] ?: 0f).coerceIn(-0.95f, 0.95f)
        mix = (p["Mix"] ?: 0.5f).coerceIn(0f, 1f)
        lowCutHz = (p["LowCut"] ?: 20f).coerceIn(20f, 1000f)
    }

    companion object {
        fun divisionToHz(div: Int, bpm: Float): Float {
            val beatSec = 60f / bpm.coerceIn(20f, 350f)
            val periodSec = when (div) {
                0 -> beatSec * 16f
                1 -> beatSec * 8f
                2 -> beatSec * 4f
                3 -> beatSec * 2f
                4 -> beatSec
                5 -> beatSec / 2f
                6 -> beatSec / 4f
                else -> beatSec * 2f
            }
            return (1f / periodSec.coerceAtLeast(0.01f)).coerceIn(0.05f, 20f)
        }
    }
}

/**
 * Stateful chorus / flanger / ensemble. Interleaved 16-bit PCM, 1 or 2 channels, processed in place.
 * One instance per effect instance. Not thread-safe: call from one audio thread.
 */
class ChorusFlangerEngine {
    private var sr = 0f
    private var lines = Array(2) { FloatArray(0) }
    private var mask = 0
    private val writeIdx = IntArray(2)
    private val fbState = FloatArray(2)

    private var phase = 0.0       // LFO 1
    private var phase2 = 0.0      // LFO 2 (ensemble), runs 13% faster
    private var nextFrame = Long.MIN_VALUE

    private var primed = false
    private var sDepth = 0f
    private var sMix = 0f
    private var sFb = 0f
    private var sGin = 1f
    private var sGout = 1f

    private val hpZ1 = FloatArray(2)
    private val hpZ2 = FloatArray(2)
    private var hpOn = false
    private var hpFreq = -1f
    private var hb0 = 0f
    private var hb1 = 0f
    private var hb2 = 0f
    private var ha1 = 0f
    private var ha2 = 0f

    fun reset() {
        for (l in lines) l.fill(0f)
        writeIdx.fill(0)
        fbState.fill(0f)
        hpZ1.fill(0f)
        hpZ2.fill(0f)
        phase = 0.0
        phase2 = 0.0
        nextFrame = Long.MIN_VALUE
        primed = false
    }

    private fun allocate(newSr: Float) {
        var n = 1
        val need = (0.08f * newSr).toInt() + 8
        while (n < need) n = n shl 1
        lines = Array(2) { FloatArray(n) }
        mask = n - 1
        sr = newSr
        writeIdx.fill(0)
        fbState.fill(0f)
        hpZ1.fill(0f)
        hpZ2.fill(0f)
        nextFrame = Long.MIN_VALUE
    }

    fun processBlock(
        buffer: ShortArray,
        frameCount: Int,
        channels: Int,
        sampleRate: Float,
        p: ChorusFlangerParams,
        frameOffset: Long
    ) {
        if (frameCount <= 0) return
        val ch = channels.coerceIn(1, 2)
        val rate = sampleRate.coerceAtLeast(8000f)
        if (rate != sr || lines[0].isEmpty()) allocate(rate)

        val srD = rate.toDouble()
        val rateHz = p.rateHz.toDouble()
        val rate2Hz = rateHz * 1.13

        if (nextFrame != frameOffset) {
            for (l in lines) l.fill(0f)
            writeIdx.fill(0)
            fbState.fill(0f)
            hpZ1.fill(0f)
            hpZ2.fill(0f)
            phase = (((frameOffset * rateHz / srD) % 1.0) + 1.0) % 1.0
            phase2 = (((frameOffset * rate2Hz / srD) % 1.0) + 1.0) % 1.0
        }

        val center: Float
        val swing: Float
        when (p.mode) {
            1 -> { center = 3f; swing = 2.5f }
            2 -> { center = 11f; swing = 4f }
            else -> { center = 13f; swing = 6f }
        }
        val msToSamples = rate / 1000f
        val phaseOff = p.phaseDeg / 360f

        if (p.lowCutHz > 21f) {
            if (abs(p.lowCutHz - hpFreq) > 0.5f) {
                val w0 = 2.0 * PI * p.lowCutHz / srD
                val cw = cos(w0).toFloat()
                val al = (sin(w0) / (2.0 * 0.70710678)).toFloat()
                val a0 = 1f + al
                hb0 = (1f + cw) / 2f / a0
                hb1 = -(1f + cw) / a0
                hb2 = hb0
                ha1 = -2f * cw / a0
                ha2 = (1f - al) / a0
                hpFreq = p.lowCutHz
            }
            hpOn = true
        } else {
            hpOn = false
            hpFreq = -1f
        }

        val k = 1f - exp(-1f / (0.005f * rate))
        val tDepth = p.depth
        val tMix = p.mix
        val tFb = p.feedback
        val tGin = 10f.pow(p.inputDb / 20f)
        val tGout = 10f.pow(p.outputDb / 20f)
        if (!primed) {
            sDepth = tDepth; sMix = tMix; sFb = tFb; sGin = tGin; sGout = tGout
            primed = true
        }

        val twoPi = (2.0 * PI).toFloat()
        for (i in 0 until frameCount) {
            sDepth += (tDepth - sDepth) * k
            sMix += (tMix - sMix) * k
            sFb += (tFb - sFb) * k
            sGin += (tGin - sGin) * k
            sGout += (tGout - sGout) * k

            val ph = phase.toFloat()
            val ph2 = phase2.toFloat()

            for (c in 0 until ch) {
                val idx = i * ch + c
                val dry = (buffer[idx] / 32768f) * sGin
                val line = lines[c]
                val w = writeIdx[c]

                var wet: Float
                if (p.mode == 2) {
                    val firstSet = if (ch == 2) c else 0
                    val lastSet = if (ch == 2) c else 1
                    var acc = 0f
                    var cnt = 0
                    for (set in firstSet..lastSet) {
                        val base = if (set == 0) ph else frac(ph2 + phaseOff)
                        for (v in 0 until 3) {
                            val lfo = sin(twoPi * (base + v / 3f))
                            acc += readHermite(line, w, (center + swing * sDepth * lfo) * msToSamples)
                            cnt++
                        }
                    }
                    wet = acc / cnt
                } else {
                    val cph = frac(ph + if (c == 1) phaseOff else 0f)
                    val lfo = sin(twoPi * cph)
                    wet = readHermite(line, w, (center + swing * sDepth * lfo) * msToSamples)
                }

                line[w and mask] = if (abs(sFb) > 1e-4f) softClip(dry + sFb * fbState[c]) else dry
                if (abs(wet) < 1e-20f) wet = 0f
                fbState[c] = wet
                writeIdx[c] = (w + 1) and mask

                if (hpOn) {
                    val y = hb0 * wet + hpZ1[c]
                    hpZ1[c] = hb1 * wet - ha1 * y + hpZ2[c]
                    hpZ2[c] = hb2 * wet - ha2 * y
                    wet = y
                }

                val o = (dry * (1f - sMix) + wet * sMix) * sGout
                buffer[idx] = (o * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
            }

            phase += rateHz / srD
            if (phase >= 1.0) phase -= 1.0
            phase2 += rate2Hz / srD
            if (phase2 >= 1.0) phase2 -= 1.0
        }
        nextFrame = frameOffset + frameCount
    }

    private fun frac(x: Float): Float = x - floor(x)

    private fun softClip(x: Float): Float {
        val v = x.coerceIn(-3f, 3f)
        return v * (27f + v * v) / (27f + 9f * v * v)
    }

    private fun readHermite(line: FloatArray, w: Int, delaySamples: Float): Float {
        val pos = w - delaySamples
        val i = floor(pos).toInt()
        val t = pos - i
        val y0 = line[(i - 1) and mask]
        val y1 = line[i and mask]
        val y2 = line[(i + 1) and mask]
        val y3 = line[(i + 2) and mask]
        val c1 = 0.5f * (y2 - y0)
        val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
        val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
        return ((c3 * t + c2) * t + c1) * t + y1
    }
}
