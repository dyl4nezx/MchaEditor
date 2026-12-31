package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.engine.audio.effects.AudioEffectCatalog
import com.dylnezx.matcha.animator.engine.audio.effects.funnyeffects.*
import com.dylnezx.matcha.animator.engine.audio.effects.misc.*
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.*
import com.dylnezx.matcha.animator.engine.audio.effects.vocoder.BandVocoder
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Stateful, block-safe real-time DSP effect processor.
 * Preserves filter memory, delay lines, reverb tanks, LFO phase, and envelope
 * followers across audio blocks without allocating buffers per block.
 */
class RealtimeAudioEffectChain(
    private val sampleRate: Int = 44100,
    private val channels: Int = 2
) {
    private interface BlockEffectNode {
        val id: String
        val type: String
        fun reset()
        fun processBlock(
            buffer: ShortArray,
            frameCount: Int,
            channels: Int,
            sampleRate: Float,
            params: Map<String, Float>,
            stringParams: Map<String, String>,
            frameOffset: Long,
            layerStartTimeMs: Long,
            projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        )
    }

    private var nodes: List<BlockEffectNode> = emptyList()
    private var effectModels: List<EffectModel> = emptyList()
    private var carrierMap: Map<String, VocoderCarrierAudio> = emptyMap()
    private var scratchParams = HashMap<String, Float>(8)

    fun updateEffects(
        newEffects: List<EffectModel>,
        newCarriers: Map<String, VocoderCarrierAudio> = emptyMap()
    ) {
        carrierMap = newCarriers
        if (newEffects == effectModels && nodes.size == newEffects.size) return

        val existingById = nodes.associateBy { it.id to it.type }
        val rebuilt = ArrayList<BlockEffectNode>(newEffects.size)
        for (model in newEffects) {
            val prev = existingById[model.id to model.type]
            rebuilt.add(prev ?: createNode(model.id, model.type))
        }
        nodes = rebuilt
        effectModels = newEffects
    }

    fun resetState() {
        for (node in nodes) {
            node.reset()
        }
    }

    fun processBlock(
        buffer: ShortArray,
        frameCount: Int,
        frameOffset: Long,
        layerStartTimeMs: Long,
        projectBpm: Float
    ) {
        val currentEffects = effectModels
        val currentNodes = nodes
        if (currentEffects.isEmpty() || currentNodes.isEmpty() || frameCount <= 0) return

        val sr = sampleRate.toFloat()
        val ch = channels.coerceIn(1, 2)
        val blockMidTimeMs = ((frameOffset + frameCount / 2L) * 1000L) / sampleRate.toLong().coerceAtLeast(1L)

        val count = minOf(currentEffects.size, currentNodes.size)
        for (i in 0 until count) {
            val model = currentEffects[i]
            val node = currentNodes[i]
            scratchParams.clear()
            for ((k, kfList) in model.params) {
                scratchParams[k] = KeyframeInterpolator.evaluateFloat(kfList, blockMidTimeMs, 0f)
            }
            node.processBlock(
                buffer = buffer,
                frameCount = frameCount,
                channels = ch,
                sampleRate = sr,
                params = scratchParams,
                stringParams = model.stringParams,
                frameOffset = frameOffset,
                layerStartTimeMs = layerStartTimeMs,
                projectBpm = projectBpm,
                carrierAudioMap = carrierMap
            )
        }
    }

    private fun createNode(id: String, type: String): BlockEffectNode = when (type) {
        "Gain" -> GainNode(id, type)
        "LowPassFilter" -> OnePoleFilterNode(id, type, isHighPass = false)
        "HighPassFilter" -> OnePoleFilterNode(id, type, isHighPass = true)
        "BandPassFilter" -> BiquadNode(id, type, BiquadMode.BAND_PASS)
        "ParametricEq" -> BiquadNode(id, type, BiquadMode.PEAK)
        "GraphicEq" -> GraphicEqNode(id, type)
        "Echo" -> EchoNode(id, type)
        "StereoDelay" -> StereoDelayNode(id, type)
        "RoomReverb" -> SchroederReverbNode(id, type, intArrayOf(1116, 1188, 1277, 1356), 0.25f)
        "HallReverb" -> SchroederReverbNode(id, type, intArrayOf(1557, 1617, 1491, 1422, 1277, 1356), 0.25f)
        "PlateReverb" -> SchroederReverbNode(id, type, intArrayOf(890, 997, 1087, 1171), 0.28f)
        "Overdrive" -> OverdriveNode(id, type)
        "Waveshaper" -> WaveshaperNode(id, type)
        "Bitcrush" -> BitcrushNode(id, type)
        "RingModulator" -> RingModNode(id, type)
        "RobotVoice" -> RobotVoiceNode(id, type)
        "Telephone" -> DualFilterNode(id, type, defaultLow = 300f, defaultHigh = 3000f)
        "Underwater" -> DualFilterNode(id, type, defaultLow = 100f, defaultHigh = 650f)
        "Compressor" -> CompressorNode(id, type)
        "Limiter" -> LimiterNode(id, type)
        "NoiseGate" -> NoiseGateNode(id, type)
        "Flanger" -> FlangerNode(id, type)
        "ChorusFlanger" -> ChorusFlangerNode(id, type)
        "Phaser" -> PhaserNode(id, type)
        "Vibrato" -> VibratoNode(id, type)
        "AutoTune" -> AutoTuneNode(id, type)
        else -> FallbackNode(id, type)
    }

    private class AutoTuneNode(
        override val id: String,
        override val type: String
    ) : BlockEffectNode {
        private var engine: AutoTune? = null
        private var lastSr = 0f
        private var lastCh = 0

        override fun reset() {
            engine?.reset()
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val active = if (engine == null || abs(lastSr - sampleRate) > 1f || lastCh != channels) {
                lastSr = sampleRate
                lastCh = channels
                AutoTune(sampleRate = sampleRate, channelCount = channels).also { engine = it }
            } else {
                engine!!
            }
            active.speed = params["RetuneSpeed"] ?: params["Speed"] ?: 0.85f
            active.keyIndex = kotlin.math.round(params["Key"] ?: 0f).toInt().coerceIn(0, 11)
            active.scaleIndex = kotlin.math.round(params["Scale"] ?: 0f).toInt().coerceIn(0, 3)
            active.correction = params["Correction"] ?: 1.0f
            active.humanize = params["Humanize"] ?: 0.15f
            active.mix = params["Mix"] ?: 1.0f
            active.pitchMethod = com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod
                .fromIndex(kotlin.math.round(params["PitchMethod"] ?: 0f).toInt())
            active.processBlock(buffer, frameCount)
        }
    }

    private class ChorusFlangerNode(
        override val id: String,
        override val type: String
    ) : BlockEffectNode {
        private val engine = ChorusFlangerEngine()
        private val cf = ChorusFlangerParams()

        override fun reset() = engine.reset()

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            cf.load(params, projectBpm)
            engine.processBlock(buffer, frameCount, channels, sampleRate, cf, frameOffset)
        }
    }

    private class GainNode(override val id: String, override val type: String) : BlockEffectNode {
        override fun reset() {}
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val gain = params["Volume"] ?: 1f
            val total = frameCount * channels
            for (i in 0 until total) {
                buffer[i] = (buffer[i] * gain).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class OnePoleFilterNode(
        override val id: String,
        override val type: String,
        private val isHighPass: Boolean
    ) : BlockEffectNode {
        private val lastOut = FloatArray(2)
        private val lastIn = FloatArray(2)

        override fun reset() {
            lastOut.fill(0f)
            lastIn.fill(0f)
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val cutoff = (params["Cutoff"] ?: if (isHighPass) 500f else 1000f).coerceIn(20f, sampleRate * 0.45f)
            val dt = 1f / sampleRate
            val rc = 1f / (2f * PI.toFloat() * cutoff)
            if (!isHighPass) {
                val alpha = dt / (rc + dt)
                for (f in 0 until frameCount) {
                    for (c in 0 until channels) {
                        val idx = f * channels + c
                        val inp = buffer[idx].toFloat()
                        lastOut[c] += alpha * (inp - lastOut[c])
                        buffer[idx] = lastOut[c].roundToInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                }
            } else {
                val alpha = rc / (rc + dt)
                for (f in 0 until frameCount) {
                    for (c in 0 until channels) {
                        val idx = f * channels + c
                        val inp = buffer[idx].toFloat()
                        val y = alpha * (lastOut[c] + inp - lastIn[c])
                        lastOut[c] = y
                        lastIn[c] = inp
                        buffer[idx] = y.roundToInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                }
            }
        }
    }

    private enum class BiquadMode { BAND_PASS, PEAK, LOW_SHELF, HIGH_SHELF }

    private class BiquadFilterState {
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }
        fun step(x0: Float, b0: Float, b1: Float, b2: Float, a1: Float, a2: Float): Float {
            val y0 = (b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2).coerceIn(-131072f, 131072f)
            x2 = x1; x1 = x0
            y2 = y1; y1 = y0
            return y0
        }
    }

    private class BiquadNode(
        override val id: String,
        override val type: String,
        private val mode: BiquadMode
    ) : BlockEffectNode {
        private val chState = Array(2) { BiquadFilterState() }

        override fun reset() {
            chState[0].reset()
            chState[1].reset()
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val center = (params["Center"] ?: params["Frequency"] ?: 1000f).coerceIn(25f, sampleRate * 0.45f)
            val q = if (mode == BiquadMode.BAND_PASS) {
                val bw = (params["Bandwidth"] ?: 200f).coerceAtLeast(10f)
                (center / bw).coerceIn(0.2f, 15f)
            } else {
                (params["Q"] ?: 1f).coerceIn(0.2f, 15f)
            }
            val gainDb = params["Gain"] ?: 6f
            val w0 = (2.0 * PI * center / sampleRate).toFloat()
            val cosW0 = cos(w0.toDouble()).toFloat()
            val sinW0 = sin(w0.toDouble()).toFloat()
            val alpha = sinW0 / (2f * q)
            val aAmp = 10.0.pow(gainDb / 40.0).toFloat()

            var b0 = 1f; var b1 = 0f; var b2 = 0f
            var a0 = 1f; var a1 = 0f; var a2 = 0f
            when (mode) {
                BiquadMode.BAND_PASS -> {
                    b0 = alpha; b1 = 0f; b2 = -alpha
                    a0 = 1f + alpha; a1 = -2f * cosW0; a2 = 1f - alpha
                }
                BiquadMode.PEAK -> {
                    b0 = 1f + alpha * aAmp; b1 = -2f * cosW0; b2 = 1f - alpha * aAmp
                    a0 = 1f + alpha / aAmp; a1 = -2f * cosW0; a2 = 1f - alpha / aAmp
                }
                else -> {}
            }
            val invA0 = 1f / a0.coerceAtLeast(1e-6f)
            val nb0 = b0 * invA0; val nb1 = b1 * invA0; val nb2 = b2 * invA0
            val na1 = a1 * invA0; val na2 = a2 * invA0

            for (f in 0 until frameCount) {
                for (c in 0 until channels) {
                    val idx = f * channels + c
                    val y = chState[c].step(buffer[idx].toFloat(), nb0, nb1, nb2, na1, na2)
                    buffer[idx] = y.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class GraphicEqNode(override val id: String, override val type: String) : BlockEffectNode {
        private val lowState = FloatArray(2)
        private val highState = FloatArray(2)
        private val highPrev = FloatArray(2)

        override fun reset() {
            lowState.fill(0f)
            highState.fill(0f)
            highPrev.fill(0f)
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val lowGain = 10.0.pow((params["Low"] ?: 0f) / 20.0).toFloat()
            val midGain = 10.0.pow((params["Mid"] ?: 0f) / 20.0).toFloat()
            val highGain = 10.0.pow((params["High"] ?: 0f) / 20.0).toFloat()
            val lpAlpha = (2f * PI.toFloat() * 300f / sampleRate).coerceIn(0.001f, 0.5f)
            val hpAlpha = (1f - 2f * PI.toFloat() * 3000f / sampleRate).coerceIn(0.1f, 0.99f)

            for (f in 0 until frameCount) {
                for (c in 0 until channels) {
                    val idx = f * channels + c
                    val x = buffer[idx].toFloat()
                    lowState[c] += lpAlpha * (x - lowState[c])
                    val hp = hpAlpha * (highState[c] + x - highPrev[c])
                    highPrev[c] = x
                    highState[c] = hp
                    val mid = x - lowState[c] - hp
                    val out = lowState[c] * lowGain + mid * midGain + hp * highGain
                    buffer[idx] = out.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class EchoNode(override val id: String, override val type: String) : BlockEffectNode {
        private var delayBuf = FloatArray(88200 * 2)
        private var writeIdx = 0

        override fun reset() {
            delayBuf.fill(0f)
            writeIdx = 0
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val delaySec = (params["Delay"] ?: 0.3f).coerceIn(0.01f, 2f)
            val fb = (params["Feedback"] ?: 0.4f).coerceIn(0f, 0.9f)
            val mix = (params["Mix"] ?: 0.5f).coerceIn(0f, 1f)
            val delaySamples = (delaySec * sampleRate * channels).toInt().coerceIn(channels, delayBuf.size - channels)

            val total = frameCount * channels
            for (i in 0 until total) {
                val dry = buffer[i].toFloat()
                val readIdx = (writeIdx - delaySamples + delayBuf.size) % delayBuf.size
                val delayed = delayBuf[readIdx]
                val out = dry * (1f - mix) + delayed * mix
                delayBuf[writeIdx] = (dry + delayed * fb).coerceIn(-65536f, 65536f)
                writeIdx = (writeIdx + 1) % delayBuf.size
                buffer[i] = out.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class StereoDelayNode(override val id: String, override val type: String) : BlockEffectNode {
        private var delayBufL = FloatArray(1)
        private var delayBufR = FloatArray(1)
        private var ringSize = 0
        private var writeIdx = 0
        private var lpStateL = 0f
        private var lpStateR = 0f

        override fun reset() {
            delayBufL.fill(0f)
            delayBufR.fill(0f)
            writeIdx = 0
            lpStateL = 0f
            lpStateR = 0f
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val safeBpm = projectBpm.coerceIn(20f, 300f)
            val safeTiming = (params["Timing"] ?: 0.75f).coerceIn(0.0625f, 4f)
            val safeFeedback = (params["Feedback"] ?: 0.45f).coerceIn(0f, 0.95f)
            val safeSpread = (params["Spread"] ?: 0.65f).coerceIn(0f, 1f)
            val safeMix = (params["Mix"] ?: 0.45f).coerceIn(0f, 1f)
            val sr = sampleRate.coerceAtLeast(8000f)
            val maxDelaySamples = (sr * 12.5f).toInt().coerceAtLeast(44100)

            if (delayBufL.size < maxDelaySamples) {
                delayBufL = FloatArray(maxDelaySamples)
                delayBufR = FloatArray(maxDelaySamples)
                ringSize = maxDelaySamples
                writeIdx = 0
            } else if (ringSize == 0) {
                ringSize = delayBufL.size
            }

            val delaySamples = ((60f / safeBpm) * safeTiming * sr).toInt().coerceIn(1, ringSize - 1)
            val dampAlpha = (1f - 0.25f * 0.7f).coerceIn(0.15f, 1f)
            val crossGain = safeSpread
            val parallelGain = 1f - safeSpread
            val rightDrySend = 1f - 0.7f * safeSpread
            val maxAmp = Short.MAX_VALUE.toFloat()

            if (channels == 1) {
                for (f in 0 until frameCount) {
                    val dry = buffer[f] / maxAmp
                    val readIdx = (writeIdx - delaySamples + ringSize) % ringSize
                    val delayed = delayBufL[readIdx]
                    lpStateL += dampAlpha * (delayed - lpStateL)
                    val out = dry * (1f - safeMix) + delayed * safeMix
                    delayBufL[writeIdx] = (dry + lpStateL * safeFeedback).coerceIn(-2f, 2f)
                    writeIdx = (writeIdx + 1) % ringSize
                    buffer[f] = (out * maxAmp).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
                return
            }

            for (f in 0 until frameCount) {
                val idxL = f * 2
                val idxR = idxL + 1
                val dryL = buffer[idxL] / maxAmp
                val dryR = buffer[idxR] / maxAmp

                val readIdx = (writeIdx - delaySamples + ringSize) % ringSize
                val delayedL = delayBufL[readIdx]
                val delayedR = delayBufR[readIdx]

                lpStateL += dampAlpha * (delayedL - lpStateL)
                lpStateR += dampAlpha * (delayedR - lpStateR)

                val outL = dryL * (1f - safeMix) + delayedL * safeMix
                val outR = dryR * (1f - safeMix) + delayedR * safeMix

                val fbL = (lpStateL * parallelGain + lpStateR * crossGain) * safeFeedback
                val fbR = (lpStateR * parallelGain + lpStateL * crossGain) * safeFeedback

                delayBufL[writeIdx] = (dryL + fbL + 1e-18f).coerceIn(-2f, 2f)
                delayBufR[writeIdx] = (dryR * rightDrySend + fbR + 1e-18f).coerceIn(-2f, 2f)
                writeIdx = (writeIdx + 1) % ringSize

                buffer[idxL] = (outL * maxAmp).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                buffer[idxR] = (outR * maxAmp).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class SchroederReverbNode(
        override val id: String,
        override val type: String,
        private val tapTimes: IntArray,
        private val wetNorm: Float
    ) : BlockEffectNode {
        private val delayBuffers = Array(tapTimes.size) { FloatArray(tapTimes[it] + 64) }
        private val indices = IntArray(tapTimes.size)
        private val lpState = FloatArray(tapTimes.size)

        override fun reset() {
            for (b in delayBuffers) b.fill(0f)
            indices.fill(0)
            lpState.fill(0f)
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val d = (params["Decay"] ?: 0.55f).coerceIn(0.1f, 0.88f)
            val damp = (params["Damping"] ?: 0.3f).coerceIn(0.05f, 0.9f)
            val m = (params["Mix"] ?: 0.4f).coerceIn(0f, 1f)
            val total = frameCount * channels

            for (i in 0 until total) {
                val input = buffer[i].toFloat() / Short.MAX_VALUE
                var reverbSum = 0f
                for (tap in tapTimes.indices) {
                    val buf = delayBuffers[tap]
                    val delayLen = tapTimes[tap]
                    val readIdx = (indices[tap] - delayLen + buf.size) % buf.size
                    val delayed = buf[readIdx]
                    lpState[tap] = delayed * (1f - damp) + lpState[tap] * damp
                    reverbSum += delayed
                    buf[indices[tap]] = (input + lpState[tap] * d).coerceIn(-2f, 2f)
                    indices[tap] = (indices[tap] + 1) % buf.size
                }
                val wet = reverbSum * wetNorm
                val output = (input * (1f - m) + wet * m) * Short.MAX_VALUE
                buffer[i] = output.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class OverdriveNode(override val id: String, override val type: String) : BlockEffectNode {
        override fun reset() {}
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val drive = 1f + (params["Drive"] ?: 0.5f).coerceIn(0f, 1f) * 8f
            val total = frameCount * channels
            for (i in 0 until total) {
                val x = (buffer[i] / 32768f) * drive
                buffer[i] = (tanh(x.toDouble()) * 32767.0).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class WaveshaperNode(override val id: String, override val type: String) : BlockEffectNode {
        override fun reset() {}
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val amount = (params["Amount"] ?: 0.5f).coerceIn(0f, 1f)
            val k = 2f * amount / (1f - amount.coerceAtMost(0.99f))
            val total = frameCount * channels
            for (i in 0 until total) {
                val x = buffer[i] / 32768f
                val shaped = ((1f + k) * x / (1f + k * abs(x))).coerceIn(-1f, 1f)
                buffer[i] = (shaped * 32767f).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class BitcrushNode(override val id: String, override val type: String) : BlockEffectNode {
        private var hold = 0
        private var counter = 0
        override fun reset() { hold = 0; counter = 0 }
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val bits = (params["Bits"] ?: 8f).toInt().coerceIn(1, 16)
            val step = (params["Downsample"] ?: 4f).toInt().coerceIn(1, 32)
            val shift = (16 - bits).coerceIn(0, 15)
            val total = frameCount * channels
            for (i in 0 until total) {
                if (counter % step == 0) {
                    hold = (buffer[i].toInt() shr shift) shl shift
                }
                counter++
                buffer[i] = hold.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class RingModNode(override val id: String, override val type: String) : BlockEffectNode {
        private var phase = 0.0
        override fun reset() { phase = 0.0 }
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val freq = (params["CarrierFreq"] ?: params["ModFreq"] ?: 440f).coerceIn(10f, 5000f)
            val mix = (params["Mix"] ?: 0.7f).coerceIn(0f, 1f)
            val inc = freq.toDouble() / sampleRate.toDouble()
            val twoPi = 2.0 * PI
            for (f in 0 until frameCount) {
                val car = sin(twoPi * phase).toFloat()
                phase = (phase + inc) % 1.0
                for (c in 0 until channels) {
                    val idx = f * channels + c
                    val x = buffer[idx].toFloat()
                    val y = x * (1f - mix) + (x * car) * mix
                    buffer[idx] = y.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class RobotVoiceNode(override val id: String, override val type: String) : BlockEffectNode {
        private var phase = 0.0
        override fun reset() { phase = 0.0 }
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val freq = (params["ModFreq"] ?: 50f).coerceIn(10f, 1000f)
            val depth = (params["Depth"] ?: 0.8f).coerceIn(0f, 1f)
            val inc = freq.toDouble() / sampleRate.toDouble()
            val twoPi = 2.0 * PI
            for (f in 0 until frameCount) {
                val car = sin(twoPi * phase).toFloat()
                phase = (phase + inc) % 1.0
                for (c in 0 until channels) {
                    val idx = f * channels + c
                    val x = buffer[idx].toFloat()
                    val y = x * (1f - depth) + (x * car) * depth
                    buffer[idx] = y.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class DualFilterNode(
        override val id: String,
        override val type: String,
        private val defaultLow: Float,
        private val defaultHigh: Float
    ) : BlockEffectNode {
        private val hpOut = FloatArray(2)
        private val hpIn = FloatArray(2)
        private val lpOut = FloatArray(2)

        override fun reset() {
            hpOut.fill(0f)
            hpIn.fill(0f)
            lpOut.fill(0f)
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val lowCut = (params["LowCut"] ?: defaultLow).coerceIn(20f, sampleRate * 0.45f)
            val highCut = (params["HighCut"] ?: defaultHigh).coerceIn(lowCut + 50f, sampleRate * 0.45f)
            val dt = 1f / sampleRate
            val rcHp = 1f / (2f * PI.toFloat() * lowCut)
            val alphaHp = rcHp / (rcHp + dt)
            val rcLp = 1f / (2f * PI.toFloat() * highCut)
            val alphaLp = dt / (rcLp + dt)

            for (f in 0 until frameCount) {
                for (c in 0 until channels) {
                    val idx = f * channels + c
                    val x = buffer[idx].toFloat()
                    val hp = alphaHp * (hpOut[c] + x - hpIn[c])
                    hpOut[c] = hp
                    hpIn[c] = x
                    lpOut[c] += alphaLp * (hp - lpOut[c])
                    buffer[idx] = lpOut[c].roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class CompressorNode(override val id: String, override val type: String) : BlockEffectNode {
        private var env = 0f
        override fun reset() { env = 0f }
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val threshDb = params["Threshold"] ?: -12f
            val ratio = (params["Ratio"] ?: 4f).coerceAtLeast(1f)
            val threshLin = 10.0.pow(threshDb / 20.0).toFloat()
            val slope = 1f - (1f / ratio)
            val total = frameCount * channels
            for (i in 0 until total) {
                val x = buffer[i] / 32768f
                val a = abs(x)
                env = if (a > env) env * 0.9f + a * 0.1f else env * 0.999f + a * 0.001f
                val g = if (env > threshLin && env > 1e-6f) (env / threshLin).pow(-slope) else 1f
                buffer[i] = (x * g * 32767f).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    private class LimiterNode(override val id: String, override val type: String) : BlockEffectNode {
        override fun reset() {}
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val ceiling = ((params["Ceiling"] ?: 0.95f).coerceIn(0.05f, 1f) * 32767f).toInt()
            val total = frameCount * channels
            for (i in 0 until total) {
                val v = buffer[i].toInt().coerceIn(-ceiling, ceiling)
                buffer[i] = v.toShort()
            }
        }
    }

    private class NoiseGateNode(override val id: String, override val type: String) : BlockEffectNode {
        private var env = 0f
        override fun reset() { env = 0f }
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val threshDb = params["Threshold"] ?: -40f
            val gateLin = 10.0.pow(threshDb / 20.0).toFloat()
            val total = frameCount * channels
            for (i in 0 until total) {
                val x = buffer[i] / 32768f
                val a = abs(x)
                env = env * 0.995f + a * 0.005f
                if (env < gateLin) {
                    val g = (env / gateLin).coerceIn(0f, 1f)
                    buffer[i] = (x * g * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class FallbackNode(override val id: String, override val type: String) : BlockEffectNode {
        private var scratch = ShortArray(0)
        override fun reset() {}
        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val sampleCount = frameCount * channels
            if (scratch.size != sampleCount) {
                scratch = ShortArray(sampleCount)
            }
            System.arraycopy(buffer, 0, scratch, 0, sampleCount)
            when (type) {
                "PitchShift" -> {
                    val res = PitchShift(params["Semitones"] ?: 0f, sampleRate).process(scratch)
                    System.arraycopy(res, 0, scratch, 0, minOf(sampleCount, res.size))
                }
                "FormantShift" -> FormantShift(params["Shift"] ?: 0f).process(scratch)
                "AutoTune" -> AutoTune(
                    speed = params["RetuneSpeed"] ?: params["Speed"] ?: 0.85f,
                    keyIndex = kotlin.math.round(params["Key"] ?: 0f).toInt().coerceIn(0, 11),
                    scaleIndex = kotlin.math.round(params["Scale"] ?: 0f).toInt().coerceIn(0, 3),
                    correction = params["Correction"] ?: 1.0f,
                    humanize = params["Humanize"] ?: 0.15f,
                    mix = params["Mix"] ?: 1.0f,
                    sampleRate = sampleRate,
                    channelCount = channels,
                    pitchMethod = com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod
                        .fromIndex(kotlin.math.round(params["PitchMethod"] ?: 0f).toInt())
                ).process(scratch)
                "Chipmunk" -> {
                    val res = Chipmunk(params["Pitch"] ?: 1.5f).process(scratch)
                    System.arraycopy(res, 0, scratch, 0, minOf(sampleCount, res.size))
                }
                "DeepVoice" -> {
                    val res = DeepVoice(params["Pitch"] ?: 0.7f).process(scratch)
                    System.arraycopy(res, 0, scratch, 0, minOf(sampleCount, res.size))
                }
                "Vocoder", "BandVocoder" -> {
                    val carrierAudio = stringParams["CarrierLayerId"]?.let { carrierAudioMap[it] }
                    val carrierMode = kotlin.math.round(params["CarrierMode"] ?: 0f).toInt().coerceIn(0, 1)
                    val waveform = kotlin.math.round(params["Waveform"] ?: 0f).toInt().coerceIn(0, 3)
                    val octave = kotlin.math.round(params["Octave"] ?: 3f).toInt().coerceIn(1, 6)
                    val singleNote = kotlin.math.round(params["Note"] ?: 0f).toInt().coerceIn(0, 11)
                    val parsedChordNotes = stringParams["OscNotes"]?.split(",")?.mapNotNull { it.trim().toIntOrNull() }
                        ?.filter { it in 0..11 }?.distinct()?.takeIf { it.isNotEmpty() }
                    val activeNotes = if (type == "Vocoder" || params.containsKey("Note") || parsedChordNotes != null) {
                        if (parsedChordNotes != null && parsedChordNotes.size > 1) parsedChordNotes
                        else if (params.containsKey("Note")) listOf(singleNote)
                        else parsedChordNotes ?: listOf(0)
                    } else emptyList()
                    BandVocoder(
                        bands = 16,
                        carrierFreq = params["CarrierFreq"] ?: 130.8128f,
                        sampleRate = sampleRate,
                        carrierMode = carrierMode,
                        waveform = waveform,
                        octave = octave,
                        noteIndices = activeNotes,
                        bandwidth = params["Bandwidth"] ?: 1f,
                        formantSemitones = params["Formant"] ?: 0f,
                        pitchShiftSemitones = params["PitchShift"] ?: 0f,
                        unisonShiftCents = params["UnisonShift"] ?: 12f,
                        mix = params["Mix"] ?: 1f,
                        channelCount = channels,
                        frameOffset = frameOffset,
                        modulatorStartTimeMs = layerStartTimeMs,
                        carrierAudio = carrierAudio
                    ).process(scratch)
                }
                "TranceGate" -> {
                    TranceGate(
                        rateDivision = (params["Rate"] ?: 1f).toInt().coerceIn(0, 7),
                        timeSignature = (params["TimeSignature"] ?: 0f).toInt().coerceIn(0, 4),
                        syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f,
                        freeRateHz = params["FreeRate"] ?: 4.0f,
                        dutyCycle = params["DutyCycle"] ?: 0.50f,
                        smooth = params["Smooth"] ?: 0.20f,
                        mix = params["Mix"] ?: 1.0f,
                        patternString = stringParams["Pattern"] ?: "1,0,1,0,1,1,0,1,1,0,1,0,1,1,0,1",
                        sampleRate = sampleRate,
                        channelCount = channels
                    ).process(scratch, projectBpm = projectBpm, frameOffset = frameOffset)
                }
                "Tremolo" -> {
                    Tremolo(
                        rateDivision = (params["TimeSignature"] ?: params["RateDivision"] ?: 2f).toInt().coerceIn(0, 8),
                        syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f,
                        freeRateHz = params["Rate"] ?: 3.0f,
                        attack = params["Attack"] ?: 0.15f,
                        decay = params["Decay"] ?: 0.20f,
                        sustain = params["Sustain"] ?: 0.60f,
                        release = params["Release"] ?: 0.25f,
                        depth = params["Depth"] ?: params["Amount"] ?: 0.85f,
                        lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 4),
                        mix = params["Mix"] ?: 1.0f,
                        sampleRate = sampleRate,
                        channelCount = channels
                    ).process(scratch, projectBpm = projectBpm, frameOffset = frameOffset)
                }
                else -> {
                    AudioEffectCatalog.apply(type, scratch, params, sampleRate)
                }
            }
            System.arraycopy(scratch, 0, buffer, 0, sampleCount)
        }
    }

    private class FlangerNode(override val id: String, override val type: String) : BlockEffectNode {
        private var delayLines = Array(2) { FloatArray(4096) }
        private val writeIndices = IntArray(2)
        private var lastSr = 0f

        override fun reset() {
            delayLines.forEach { it.fill(0f) }
            writeIndices.fill(0)
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val sr = sampleRate.coerceAtLeast(8000f)
            if (sr != lastSr) {
                val maxLen = ((40f * sr) / 1000f).toInt().coerceAtLeast(256)
                delayLines = Array(2) { FloatArray(maxLen) }
                writeIndices.fill(0)
                lastSr = sr
            }
            val ch = channels.coerceIn(1, 2)
            val safeBpm = projectBpm.coerceIn(20f, 350f)
            val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
            val rateDiv = (params["RateDivision"] ?: 3f).toInt().coerceIn(0, 6)
            val rateHz = if (syncBpm) {
                val beatSec = 60f / safeBpm
                val periodSec = when (rateDiv) {
                    0 -> beatSec * 16f
                    1 -> beatSec * 8f
                    2 -> beatSec * 4f
                    3 -> beatSec * 2f
                    4 -> beatSec
                    5 -> beatSec / 2f
                    6 -> beatSec / 4f
                    else -> beatSec * 2f
                }
                1f / periodSec.coerceAtLeast(0.01f)
            } else {
                (params["LfoRate"] ?: 0.35f).coerceIn(0.05f, 20f)
            }
            val lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 3)
            val lfoAmount = (params["LfoAmount"] ?: params["Amount"] ?: 0.75f).coerceIn(0f, 1f)
            val safeFb = (params["Feedback"] ?: 0.65f).coerceIn(-0.95f, 0.95f)
            val baseDelay = (params["Delay"] ?: 2.5f).coerceIn(0.2f, 15.0f)
            val stereoOffset = (params["Stereo"] ?: 0.5f).coerceIn(0f, 1f) * 0.5f
            val safeMix = (params["Mix"] ?: 0.5f).coerceIn(0f, 1f)
            val maxSwing = (baseDelay * 0.85f * lfoAmount).coerceAtLeast(0.1f)
            val maxDelaySamples = delayLines[0].size

            for (frame in 0 until frameCount) {
                val absFrame = frameOffset + frame
                val basePhase = ((absFrame.toDouble() * rateHz / sr) % 1.0).toFloat()
                for (c in 0 until ch) {
                    val chanPhase = if (c == 1 && ch > 1) (basePhase + stereoOffset) % 1f else basePhase
                    val lfoVal = when (lfoShape) {
                        1 -> if (chanPhase < 0.5f) 2f * chanPhase else 2f * (1f - chanPhase)
                        2 -> if (chanPhase < 0.5f) 1f else 0f
                        3 -> chanPhase
                        else -> 0.5f + 0.5f * sin(2.0 * PI * chanPhase).toFloat()
                    }
                    val currentDelayMs = baseDelay + maxSwing * (lfoVal * 2f - 1f)
                    val delaySamples = (currentDelayMs * sr / 1000f).coerceIn(1f, (maxDelaySamples - 2).toFloat())
                    val dLine = delayLines[c]
                    val wIdx = writeIndices[c]
                    val idx = frame * ch + c
                    val dry = buffer[idx].toFloat() / 32768f
                    val readPos = (wIdx - delaySamples + maxDelaySamples) % maxDelaySamples
                    val r0 = readPos.toInt() % maxDelaySamples
                    val r1 = (r0 + 1) % maxDelaySamples
                    val frac = readPos - readPos.toInt()
                    val delayedSample = dLine[r0] * (1f - frac) + dLine[r1] * frac
                    dLine[wIdx] = tanh((dry + delayedSample * safeFb).toDouble()).toFloat()
                    writeIndices[c] = (wIdx + 1) % maxDelaySamples
                    val out = dry * (1f - safeMix) + delayedSample * safeMix
                    buffer[idx] = (out * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class PhaserNode(override val id: String, override val type: String) : BlockEffectNode {
        private val apStates = Array(2) { FloatArray(6) }
        private val lastOutputs = FloatArray(2)

        override fun reset() {
            apStates.forEach { it.fill(0f) }
            lastOutputs.fill(0f)
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val sr = sampleRate.coerceAtLeast(8000f)
            val ch = channels.coerceIn(1, 2)
            val safeBpm = projectBpm.coerceIn(20f, 350f)
            val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
            val rateDiv = (params["RateDivision"] ?: 3f).toInt().coerceIn(0, 6)
            val rateHz = if (syncBpm) {
                val beatSec = 60f / safeBpm
                val periodSec = when (rateDiv) {
                    0 -> beatSec * 16f
                    1 -> beatSec * 8f
                    2 -> beatSec * 4f
                    3 -> beatSec * 2f
                    4 -> beatSec
                    5 -> beatSec / 2f
                    6 -> beatSec / 4f
                    else -> beatSec * 2f
                }
                1f / periodSec.coerceAtLeast(0.01f)
            } else {
                (params["LfoRate"] ?: 0.5f).coerceIn(0.05f, 20f)
            }
            val lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 3)
            val depth = (params["LfoAmount"] ?: params["Amount"] ?: 0.70f).coerceIn(0f, 1f)
            val safeFb = (params["Feedback"] ?: 0.60f).coerceIn(-0.95f, 0.95f)
            val centerFreq = (params["Frequency"] ?: 1200f).coerceIn(100f, 6000f)
            val stereoOffset = (params["Stereo"] ?: 0.5f).coerceIn(0f, 1f) * 0.5f
            val safeMix = (params["Mix"] ?: 0.5f).coerceIn(0f, 1f)

            for (frame in 0 until frameCount) {
                val absFrame = frameOffset + frame
                val basePhase = ((absFrame.toDouble() * rateHz / sr) % 1.0).toFloat()
                for (c in 0 until ch) {
                    val chanPhase = if (c == 1 && ch > 1) (basePhase + stereoOffset) % 1f else basePhase
                    val lfoVal = when (lfoShape) {
                        1 -> if (chanPhase < 0.5f) 2f * chanPhase else 2f * (1f - chanPhase)
                        2 -> if (chanPhase < 0.5f) 1f else 0f
                        3 -> chanPhase
                        else -> 0.5f + 0.5f * sin(2.0 * PI * chanPhase).toFloat()
                    }
                    val octaves = 2.5f * depth
                    val currentFreq = (centerFreq * 2f.pow((lfoVal - 0.5f) * octaves)).coerceIn(40f, sr * 0.45f)
                    val tanVal = kotlin.math.tan(PI.toFloat() * currentFreq / sr)
                    val coef = ((1f - tanVal) / (1f + tanVal)).coerceIn(-0.999f, 0.999f)

                    val idx = frame * ch + c
                    val dry = buffer[idx].toFloat() / 32768f
                    var x = tanh((dry + lastOutputs[c] * safeFb).toDouble()).toFloat()
                    val states = apStates[c]
                    for (s in 0 until 6) {
                        val sPrev = states[s]
                        val y = -coef * x + sPrev
                        states[s] = x + coef * y
                        x = y
                    }
                    lastOutputs[c] = x
                    val out = dry * (1f - safeMix) + x * safeMix
                    buffer[idx] = (out * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }

    private class VibratoNode(override val id: String, override val type: String) : BlockEffectNode {
        private var delayLines = Array(2) { FloatArray(8192) }
        private val writeIndices = IntArray(2)
        private var lastSr = 0f

        override fun reset() {
            delayLines.forEach { it.fill(0f) }
            writeIndices.fill(0)
        }

        override fun processBlock(
            buffer: ShortArray, frameCount: Int, channels: Int, sampleRate: Float,
            params: Map<String, Float>, stringParams: Map<String, String>,
            frameOffset: Long, layerStartTimeMs: Long, projectBpm: Float,
            carrierAudioMap: Map<String, VocoderCarrierAudio>
        ) {
            val sr = sampleRate.coerceAtLeast(8000f)
            if (sr != lastSr) {
                val maxLen = (0.08f * sr).toInt().coerceAtLeast(512)
                delayLines = Array(2) { FloatArray(maxLen) }
                writeIndices.fill(0)
                lastSr = sr
            }
            val ch = channels.coerceIn(1, 2)
            val safeBpm = projectBpm.coerceIn(20f, 350f)
            val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
            val rateDiv = (params["RateDivision"] ?: 3f).toInt().coerceIn(0, 5)
            val rateHz = if (syncBpm) {
                val beatSec = 60f / safeBpm
                val periodSec = when (rateDiv) {
                    0 -> beatSec * 4f
                    1 -> beatSec * 2f
                    2 -> beatSec
                    3 -> beatSec / 2f
                    4 -> beatSec / 4f
                    5 -> beatSec / 8f
                    else -> beatSec / 2f
                }
                1f / periodSec.coerceAtLeast(0.01f)
            } else {
                (params["LfoRate"] ?: 5.0f).coerceIn(0.1f, 25f)
            }
            val lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 3)
            val lfoAmount = (params["LfoAmount"] ?: params["Amount"] ?: 0.65f).coerceIn(0f, 1f)
            val safeFb = (params["Feedback"] ?: 0.20f).coerceIn(0f, 0.90f)
            val pitchRange = (params["PitchRange"] ?: 1.0f).coerceIn(0.1f, 3.0f)
            val safeMix = (params["Mix"] ?: 1.0f).coerceIn(0f, 1f)

            val semitones = pitchRange * lfoAmount
            val maxPitchRatio = 2f.pow(semitones / 12f)
            val swingSeconds = ((maxPitchRatio - 1f) / (2f * PI.toFloat() * rateHz)).coerceIn(0.0005f, 0.025f)
            val baseDelaySeconds = swingSeconds + 0.003f
            val maxDelaySamples = delayLines[0].size

            for (frame in 0 until frameCount) {
                val absFrame = frameOffset + frame
                val phase = ((absFrame.toDouble() * rateHz / sr) % 1.0).toFloat()
                val lfoVal = when (lfoShape) {
                    1 -> if (phase < 0.5f) 2f * phase else 2f * (1f - phase)
                    2 -> if (phase < 0.5f) 1f else 0f
                    3 -> phase
                    else -> 0.5f + 0.5f * sin(2.0 * PI * phase).toFloat()
                }
                val currentDelaySec = baseDelaySeconds + swingSeconds * (lfoVal * 2f - 1f)
                val delaySamples = (currentDelaySec * sr).coerceIn(1f, (maxDelaySamples - 2).toFloat())

                for (c in 0 until ch) {
                    val dLine = delayLines[c]
                    val wIdx = writeIndices[c]
                    val idx = frame * ch + c
                    val dry = buffer[idx].toFloat() / 32768f
                    val readPos = (wIdx - delaySamples + maxDelaySamples) % maxDelaySamples
                    val r0 = readPos.toInt() % maxDelaySamples
                    val r1 = (r0 + 1) % maxDelaySamples
                    val frac = readPos - readPos.toInt()
                    val vibratoSample = dLine[r0] * (1f - frac) + dLine[r1] * frac
                    dLine[wIdx] = tanh((dry + vibratoSample * safeFb).toDouble()).toFloat()
                    writeIndices[c] = (wIdx + 1) % maxDelaySamples
                    val out = dry * (1f - safeMix) + vibratoSample * safeMix
                    buffer[idx] = (out * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
        }
    }
}
