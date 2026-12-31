package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.engine.audio.effects.echoreverb.*
import com.dylnezx.matcha.animator.engine.audio.effects.filtereq.bandpass.BandPassFilter
import com.dylnezx.matcha.animator.engine.audio.effects.filtereq.graphic.GraphicEq
import com.dylnezx.matcha.animator.engine.audio.effects.filtereq.highpass.HighPassFilter
import com.dylnezx.matcha.animator.engine.audio.effects.filtereq.lowpass.LowPassFilter
import com.dylnezx.matcha.animator.engine.audio.effects.filtereq.parametric.ParametricEq
import com.dylnezx.matcha.animator.engine.audio.effects.funnyeffects.*
import com.dylnezx.matcha.animator.engine.audio.effects.leveldistortcompress.*
import com.dylnezx.matcha.animator.engine.audio.effects.miscdistortions.*
import com.dylnezx.matcha.animator.engine.audio.effects.misc.*
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.*
import com.dylnezx.matcha.animator.engine.audio.effects.vocoder.BandVocoder
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator

data class VocoderCarrierAudio(
    val pcm: ShortArray,
    val sampleRate: Int,
    val channelCount: Int,
    val startTimeMs: Long = 0L,
    val volume: Float = 1f
)

object AudioDspProcessor {
    /**
     * Applies a chain of audio effects sequentially to a copy of the PCM buffer.
     * Supports static effects (single-pass) as well as time-varying keyframe automation
     * via 40ms block slicing with 4ms overlap crossfade.
     */
    fun process(
        pcm: ShortArray,
        effects: List<EffectModel>,
        sampleRate: Float = 44100f,
        timeMs: Long = 0L,
        volume: Float = 1f,
        channelCount: Int = 2,
        startOffsetMs: Long = 0L,
        carrierAudioMap: Map<String, VocoderCarrierAudio> = emptyMap(),
        layerStartTimeMs: Long = 0L,
        projectBpm: Float = 120f,
        pitchSemitones: Float = 0f,
        pan: Float = 0f
    ): ShortArray {
        val hasPitch = kotlin.math.abs(pitchSemitones) >= 0.01f
        val hasPan = kotlin.math.abs(pan) >= 0.001f
        if (pcm.isEmpty() || (effects.isEmpty() && volume == 1f && !hasPitch && !hasPan)) {
            return pcm.copyOf()
        }

        val safeChannels = channelCount.coerceIn(1, 2)
        val sr = sampleRate.coerceAtLeast(8000f)
        val buffer = if (hasPitch) {
            AudioTimeStretcher.pitchShift(pcm, safeChannels, sr, pitchSemitones)
        } else {
            pcm.copyOf()
        }

        for (effectModel in effects) {
            val carrierAudio = effectModel.stringParams["CarrierLayerId"]?.let { carrierAudioMap[it] }
            val hasAutomation = effectModel.params.values.any { it.size > 1 }
            if (!hasAutomation) {
                val evalTimeMs = startOffsetMs + timeMs
                val params = effectModel.params.mapValues { (_, kfList) ->
                    KeyframeInterpolator.evaluateFloat(kfList, evalTimeMs, 0f)
                }
                applySingleEffectBlock(
                    buffer = buffer,
                    effectType = effectModel.type,
                    params = params,
                    sampleRate = sr,
                    channelCount = safeChannels,
                    frameOffset = 0L,
                    stringParams = effectModel.stringParams,
                    carrierAudio = carrierAudio,
                    layerStartTimeMs = layerStartTimeMs,
                    projectBpm = projectBpm
                )
            } else {
                applyAutomatedEffect(
                    buffer = buffer,
                    effectModel = effectModel,
                    sampleRate = sr,
                    channelCount = safeChannels,
                    baseTimeMs = startOffsetMs + timeMs,
                    carrierAudio = carrierAudio,
                    layerStartTimeMs = layerStartTimeMs,
                    projectBpm = projectBpm
                )
            }
        }

        if (volume != 1f) {
            for (i in buffer.indices) {
                buffer[i] = (buffer[i] * volume).toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
        }

        return if (hasPan) {
            AudioTimeStretcher.applyStereoPan(buffer, safeChannels, pan).first
        } else {
            buffer
        }
    }

    private fun applyAutomatedEffect(
        buffer: ShortArray,
        effectModel: EffectModel,
        sampleRate: Float,
        channelCount: Int,
        baseTimeMs: Long,
        carrierAudio: VocoderCarrierAudio?,
        layerStartTimeMs: Long,
        projectBpm: Float
    ) {
        val totalFrames = buffer.size / channelCount
        if (totalFrames <= 0) return

        val blockFrames = (sampleRate * 0.040f).toInt().coerceIn(256, 4096)
        if (totalFrames <= blockFrames) {
            val midTimeMs = baseTimeMs + ((totalFrames * 500L) / sampleRate.toLong().coerceAtLeast(1L))
            val params = effectModel.params.mapValues { (_, kfList) ->
                KeyframeInterpolator.evaluateFloat(kfList, midTimeMs, 0f)
            }
            applySingleEffectBlock(
                buffer = buffer,
                effectType = effectModel.type,
                params = params,
                sampleRate = sampleRate,
                channelCount = channelCount,
                frameOffset = 0L,
                stringParams = effectModel.stringParams,
                carrierAudio = carrierAudio,
                layerStartTimeMs = layerStartTimeMs,
                projectBpm = projectBpm
            )
            return
        }

        val crossfadeFrames = (sampleRate * 0.004f).toInt().coerceIn(16, blockFrames / 4)
        val outBuffer = ShortArray(buffer.size)
        val srLong = sampleRate.toLong().coerceAtLeast(1L)

        var startFrame = 0
        while (startFrame < totalFrames) {
            val endFrame = minOf(totalFrames, startFrame + blockFrames)
            val extStartFrame = (startFrame - crossfadeFrames).coerceAtLeast(0)
            val extEndFrame = (endFrame + crossfadeFrames).coerceAtMost(totalFrames)

            val sliceStart = extStartFrame * channelCount
            val sliceEnd = extEndFrame * channelCount
            val slice = buffer.copyOfRange(sliceStart, sliceEnd)

            val midFrame = (startFrame + endFrame) / 2L
            val blockTimeMs = baseTimeMs + ((midFrame * 1000L) / srLong)
            val params = effectModel.params.mapValues { (_, kfList) ->
                KeyframeInterpolator.evaluateFloat(kfList, blockTimeMs, 0f)
            }

            applySingleEffectBlock(
                buffer = slice,
                effectType = effectModel.type,
                params = params,
                sampleRate = sampleRate,
                channelCount = channelCount,
                frameOffset = extStartFrame.toLong(),
                stringParams = effectModel.stringParams,
                carrierAudio = carrierAudio,
                layerStartTimeMs = layerStartTimeMs,
                projectBpm = projectBpm
            )

            for (f in startFrame until extEndFrame) {
                val srcOffset = (f - extStartFrame) * channelCount
                val dstOffset = f * channelCount
                if (startFrame > 0 && f < startFrame + crossfadeFrames) {
                    val alpha = (f - startFrame).toFloat() / crossfadeFrames.toFloat()
                    for (ch in 0 until channelCount) {
                        val prev = outBuffer[dstOffset + ch].toFloat()
                        val curr = slice[srcOffset + ch].toFloat()
                        outBuffer[dstOffset + ch] = (prev * (1f - alpha) + curr * alpha)
                            .toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            .toShort()
                    }
                } else {
                    for (ch in 0 until channelCount) {
                        outBuffer[dstOffset + ch] = slice[srcOffset + ch]
                    }
                }
            }

            startFrame += blockFrames
        }

        System.arraycopy(outBuffer, 0, buffer, 0, buffer.size)
    }

    private fun applySingleEffectBlock(
        buffer: ShortArray,
        effectType: String,
        params: Map<String, Float>,
        sampleRate: Float,
        channelCount: Int = 2,
        frameOffset: Long = 0L,
        stringParams: Map<String, String> = emptyMap(),
        carrierAudio: VocoderCarrierAudio? = null,
        layerStartTimeMs: Long = 0L,
        projectBpm: Float = 120f
    ) {
        when (effectType) {
            "Gain" -> {
                val volume = params["Volume"] ?: 1f
                Gain(gainMultiplier = volume).process(buffer)
            }
            "LowPassFilter" -> {
                val cutoff = params["Cutoff"] ?: 1000f
                LowPassFilter(cutoffFreq = cutoff, sampleRate = sampleRate).process(buffer)
            }
            "HighPassFilter" -> {
                val cutoff = params["Cutoff"] ?: 500f
                HighPassFilter(cutoffFreq = cutoff, sampleRate = sampleRate).process(buffer)
            }
            "BandPassFilter" -> {
                val center = params["Center"] ?: 1000f
                val bandwidth = params["Bandwidth"] ?: 200f
                BandPassFilter(centerFreq = center, bandwidth = bandwidth, sampleRate = sampleRate).process(buffer)
            }
            "ParametricEq" -> {
                val freq = params["Frequency"] ?: params["Center"] ?: 1000f
                val gainDb = params["Gain"] ?: 6f
                val q = params["Q"] ?: 1f
                ParametricEq(frequency = freq, gainDb = gainDb, q = q, sampleRate = sampleRate).process(buffer)
            }
            "GraphicEq" -> {
                val low = params["Low"] ?: 0f
                val mid = params["Mid"] ?: 0f
                val high = params["High"] ?: 0f
                GraphicEq(lowGainDb = low, midGainDb = mid, highGainDb = high, sampleRate = sampleRate).process(buffer)
            }
            "Echo" -> {
                val delaySec = params["Delay"] ?: 0.3f
                val feedback = params["Feedback"] ?: 0.4f
                val mix = params["Mix"] ?: 0.5f
                val delaySamples = (delaySec * sampleRate).toInt().coerceIn(100, 88200)
                Echo(delaySamples = delaySamples, feedback = feedback, mix = mix).process(buffer)
            }
            "StereoDelay" -> {
                val timing = params["Timing"] ?: 0.75f
                val feedback = params["Feedback"] ?: 0.45f
                val spread = params["Spread"] ?: 0.65f
                val mix = params["Mix"] ?: 0.45f
                StereoDelay(
                    projectBpm = projectBpm,
                    timingBeats = timing,
                    feedback = feedback,
                    spread = spread,
                    mix = mix,
                    sampleRate = sampleRate,
                    channelCount = channelCount
                ).process(buffer)
            }
            "RoomReverb" -> {
                val decay = params["Decay"] ?: 0.5f
                val damping = params["Damping"] ?: 0.3f
                val mix = params["Mix"] ?: 0.4f
                RoomReverb(decay = decay, damping = damping, mix = mix).process(buffer)
            }
            "HallReverb" -> {
                val decay = params["Decay"] ?: 0.7f
                val damping = params["Damping"] ?: 0.4f
                val mix = params["Mix"] ?: 0.5f
                HallReverb(decay = decay, damping = damping, mix = mix).process(buffer)
            }
            "PlateReverb" -> {
                val decay = params["Decay"] ?: 0.6f
                val damping = params["Damping"] ?: 0.2f
                val mix = params["Mix"] ?: 0.45f
                PlateReverb(decay = decay, damping = damping, mix = mix).process(buffer)
            }
            "PitchShift" -> {
                val semitones = params["Semitones"] ?: 0f
                val result = PitchShift(semitones = semitones, sampleRate = sampleRate, channelCount = channelCount).process(buffer)
                val len = kotlin.math.min(buffer.size, result.size)
                System.arraycopy(result, 0, buffer, 0, len)
            }
            "FormantShift" -> {
                val shift = params["Shift"] ?: 0f
                FormantShift(shift = shift).process(buffer)
            }
            "AutoTune" -> {
                val retuneSpeed = params["RetuneSpeed"] ?: params["Speed"] ?: 0.85f
                val keyIdx = kotlin.math.round(params["Key"] ?: 0f).toInt().coerceIn(0, 11)
                val scaleIdx = kotlin.math.round(params["Scale"] ?: 0f).toInt().coerceIn(0, 3)
                val correction = params["Correction"] ?: 1.0f
                val humanize = params["Humanize"] ?: 0.15f
                val mix = params["Mix"] ?: 1.0f
                val pitchMethod = com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod
                    .fromIndex(kotlin.math.round(params["PitchMethod"] ?: 0f).toInt())
                AutoTune(
                    speed = retuneSpeed,
                    keyIndex = keyIdx,
                    scaleIndex = scaleIdx,
                    correction = correction,
                    humanize = humanize,
                    mix = mix,
                    sampleRate = sampleRate,
                    channelCount = channelCount,
                    pitchMethod = pitchMethod
                ).process(buffer)
            }
            "Bitcrush" -> {
                val bits = (params["Bits"] ?: 8f).toInt().coerceIn(1, 16)
                val downsample = (params["Downsample"] ?: 4f).toInt().coerceIn(1, 32)
                Bitcrush(bits = bits, rateReduction = downsample).process(buffer)
            }
            "Overdrive" -> {
                val drive = params["Drive"] ?: 0.5f
                val tone = params["Tone"] ?: 0.5f
                Overdrive(drive = drive, tone = tone).process(buffer)
            }
            "Waveshaper" -> {
                val amount = params["Amount"] ?: 0.5f
                Waveshaper(amount = amount).process(buffer)
            }
            "RingModulator" -> {
                val freq = params["CarrierFreq"] ?: params["ModFreq"] ?: 440f
                val mix = params["Mix"] ?: 0.7f
                RingModulator(carrierFreq = freq, mix = mix, sampleRate = sampleRate).process(buffer)
            }
            "RobotVoice" -> {
                val freq = params["ModFreq"] ?: 50f
                val depth = params["Depth"] ?: 0.8f
                RobotVoice(modFreq = freq, depth = depth, sampleRate = sampleRate).process(buffer)
            }
            "Chipmunk" -> {
                val pitch = params["Pitch"] ?: 1.5f
                val result = Chipmunk(pitch = pitch).process(buffer)
                val len = kotlin.math.min(buffer.size, result.size)
                System.arraycopy(result, 0, buffer, 0, len)
            }
            "DeepVoice" -> {
                val pitch = params["Pitch"] ?: 0.7f
                val result = DeepVoice(pitch = pitch).process(buffer)
                val len = kotlin.math.min(buffer.size, result.size)
                System.arraycopy(result, 0, buffer, 0, len)
            }
            "Telephone" -> {
                val lowCut = params["LowCut"] ?: 300f
                val highCut = params["HighCut"] ?: 3000f
                Telephone(lowCut = lowCut, highCut = highCut, sampleRate = sampleRate).process(buffer)
            }
            "Underwater" -> {
                val lowCut = params["LowCut"] ?: 100f
                val highCut = params["HighCut"] ?: 650f
                val resonance = params["Resonance"] ?: 1.5f
                Underwater(lowCut = lowCut, highCut = highCut, resonance = resonance, sampleRate = sampleRate).process(buffer)
            }
            "Compressor" -> {
                val threshold = params["Threshold"] ?: -12f
                val ratio = params["Ratio"] ?: 4f
                Compressor(thresholdDb = threshold, ratio = ratio).process(buffer)
            }
            "Limiter" -> {
                val ceiling = params["Ceiling"] ?: 0.95f
                Limiter(ceiling = ceiling).process(buffer)
            }
            "NoiseGate" -> {
                val threshold = params["Threshold"] ?: -40f
                NoiseGate(thresholdDb = threshold).process(buffer)
            }
            "Vocoder", "BandVocoder" -> {
                val carrierMode = kotlin.math.round(params["CarrierMode"] ?: 0f).toInt().coerceIn(0, 1)
                val waveform = kotlin.math.round(params["Waveform"] ?: 0f).toInt().coerceIn(0, 3)
                val octave = kotlin.math.round(params["Octave"] ?: 3f).toInt().coerceIn(1, 6)
                val singleNote = kotlin.math.round(params["Note"] ?: 0f).toInt().coerceIn(0, 11)
                val parsedChordNotes = stringParams["OscNotes"]
                    ?.split(",")
                    ?.mapNotNull { it.trim().toIntOrNull() }
                    ?.filter { it in 0..11 }
                    ?.distinct()
                    ?.takeIf { it.isNotEmpty() }
                val activeNotes = if (effectType == "Vocoder" || params.containsKey("Note") || parsedChordNotes != null) {
                    // Use automated Note parameter if single-note keyframed, otherwise OscNotes
                    if (parsedChordNotes != null && parsedChordNotes.size > 1) parsedChordNotes
                    else if (params.containsKey("Note")) listOf(singleNote)
                    else parsedChordNotes ?: listOf(0)
                } else {
                    emptyList()
                }
                val bandwidth = params["Bandwidth"] ?: 1.0f
                val formant = params["Formant"] ?: 0f
                val pitchShift = params["PitchShift"] ?: 0f
                val unisonShift = params["UnisonShift"] ?: 12f
                val mix = params["Mix"] ?: 1.0f
                val legacyCarrierFreq = params["CarrierFreq"] ?: 130.8128f
                BandVocoder(
                    bands = 16,
                    carrierFreq = legacyCarrierFreq,
                    sampleRate = sampleRate,
                    carrierMode = carrierMode,
                    waveform = waveform,
                    octave = octave,
                    noteIndices = activeNotes,
                    bandwidth = bandwidth,
                    formantSemitones = formant,
                    pitchShiftSemitones = pitchShift,
                    unisonShiftCents = unisonShift,
                    mix = mix,
                    channelCount = channelCount,
                    frameOffset = frameOffset,
                    modulatorStartTimeMs = layerStartTimeMs,
                    carrierAudio = carrierAudio
                ).process(buffer)
            }
            "TranceGate" -> {
                val rateDiv = (params["Rate"] ?: 1f).toInt().coerceIn(0, 7)
                val timeSig = (params["TimeSignature"] ?: 0f).toInt().coerceIn(0, 4)
                val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
                val freeRate = params["FreeRate"] ?: 4.0f
                val duty = params["DutyCycle"] ?: 0.50f
                val smooth = params["Smooth"] ?: 0.20f
                val mix = params["Mix"] ?: 1.0f
                val patternStr = stringParams["Pattern"] ?: "1,0,1,0,1,1,0,1,1,0,1,0,1,1,0,1"
                TranceGate(
                    rateDivision = rateDiv,
                    timeSignature = timeSig,
                    syncBpm = syncBpm,
                    freeRateHz = freeRate,
                    dutyCycle = duty,
                    smooth = smooth,
                    mix = mix,
                    patternString = patternStr,
                    sampleRate = sampleRate,
                    channelCount = channelCount
                ).process(buffer, projectBpm = projectBpm, frameOffset = frameOffset)
            }
            "Tremolo" -> {
                val rateDiv = (params["TimeSignature"] ?: params["RateDivision"] ?: 2f).toInt().coerceIn(0, 8)
                val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
                val freeRate = params["Rate"] ?: 3.0f
                val attack = params["Attack"] ?: 0.15f
                val decay = params["Decay"] ?: 0.20f
                val sustain = params["Sustain"] ?: 0.60f
                val release = params["Release"] ?: 0.25f
                val depth = params["Depth"] ?: params["Amount"] ?: 0.85f
                val lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 4)
                val mix = params["Mix"] ?: 1.0f
                Tremolo(
                    rateDivision = rateDiv,
                    syncBpm = syncBpm,
                    freeRateHz = freeRate,
                    attack = attack,
                    decay = decay,
                    sustain = sustain,
                    release = release,
                    depth = depth,
                    lfoShape = lfoShape,
                    mix = mix,
                    sampleRate = sampleRate,
                    channelCount = channelCount
                ).process(buffer, projectBpm = projectBpm, frameOffset = frameOffset)
            }
            "Flanger" -> {
                val rateHz = params["LfoRate"] ?: 0.35f
                val rateDiv = (params["RateDivision"] ?: 3f).toInt().coerceIn(0, 6)
                val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
                val lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 3)
                val lfoAmount = params["LfoAmount"] ?: params["Amount"] ?: 0.75f
                val feedback = params["Feedback"] ?: 0.65f
                val delayMs = params["Delay"] ?: 2.5f
                val stereo = params["Stereo"] ?: 0.5f
                val mix = params["Mix"] ?: 0.5f
                Flanger(
                    lfoRateHz = rateHz,
                    rateDivision = rateDiv,
                    syncBpm = syncBpm,
                    lfoShape = lfoShape,
                    lfoAmount = lfoAmount,
                    feedback = feedback,
                    delayMs = delayMs,
                    stereo = stereo,
                    mix = mix,
                    sampleRate = sampleRate,
                    channelCount = channelCount
                ).process(buffer, projectBpm = projectBpm, frameOffset = frameOffset)
            }
            "ChorusFlanger" -> {
                val cfParams = ChorusFlangerParams().also { it.load(params, projectBpm) }
                val ch = channelCount.coerceIn(1, 2)
                ChorusFlangerEngine().processBlock(
                    buffer = buffer,
                    frameCount = buffer.size / ch,
                    channels = ch,
                    sampleRate = sampleRate,
                    p = cfParams,
                    frameOffset = frameOffset
                )
            }
            "Phaser" -> {
                val rateHz = params["LfoRate"] ?: 0.5f
                val rateDiv = (params["RateDivision"] ?: 3f).toInt().coerceIn(0, 6)
                val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
                val lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 3)
                val lfoAmount = params["LfoAmount"] ?: params["Amount"] ?: 0.70f
                val feedback = params["Feedback"] ?: 0.60f
                val freqHz = params["Frequency"] ?: 1200f
                val stereo = params["Stereo"] ?: 0.5f
                val mix = params["Mix"] ?: 0.5f
                Phaser(
                    lfoRateHz = rateHz,
                    rateDivision = rateDiv,
                    syncBpm = syncBpm,
                    lfoShape = lfoShape,
                    lfoAmount = lfoAmount,
                    feedback = feedback,
                    centerFrequencyHz = freqHz,
                    stereo = stereo,
                    mix = mix,
                    sampleRate = sampleRate,
                    channelCount = channelCount
                ).process(buffer, projectBpm = projectBpm, frameOffset = frameOffset)
            }
            "Vibrato" -> {
                val rateHz = params["LfoRate"] ?: 5.0f
                val rateDiv = (params["RateDivision"] ?: 3f).toInt().coerceIn(0, 5)
                val syncBpm = (params["SyncBpm"] ?: 1f) > 0.5f
                val lfoShape = (params["LfoShape"] ?: 0f).toInt().coerceIn(0, 3)
                val lfoAmount = params["LfoAmount"] ?: params["Amount"] ?: 0.65f
                val feedback = params["Feedback"] ?: 0.20f
                val pitchRange = params["PitchRange"] ?: 1.0f
                val mix = params["Mix"] ?: 1.0f
                Vibrato(
                    lfoRateHz = rateHz,
                    rateDivision = rateDiv,
                    syncBpm = syncBpm,
                    lfoShape = lfoShape,
                    lfoAmount = lfoAmount,
                    feedback = feedback,
                    pitchRangeSemitones = pitchRange,
                    mix = mix,
                    sampleRate = sampleRate,
                    channelCount = channelCount
                ).process(buffer, projectBpm = projectBpm, frameOffset = frameOffset)
            }
            else -> {
                com.dylnezx.matcha.animator.engine.audio.effects.AudioEffectCatalog.apply(
                    effectId = effectType,
                    buffer = buffer,
                    params = params,
                    sampleRate = sampleRate
                )
            }
        }
    }
}
