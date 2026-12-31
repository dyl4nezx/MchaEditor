package com.dylnezx.matcha.animator.engine.export

import android.content.Context
import android.net.Uri
import android.util.Log
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.computeSceneDurationMs
import com.dylnezx.matcha.animator.data.model.effectiveAudioStretchRatio
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.data.model.isLoopingAudio
import com.dylnezx.matcha.animator.data.model.loopCycleDurationMs
import com.dylnezx.matcha.animator.engine.audio.AcidWavParser
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.engine.audio.AudioDspProcessor
import com.dylnezx.matcha.animator.engine.audio.AudioLoopBuffer
import com.dylnezx.matcha.animator.engine.audio.AudioTimeStretcher
import com.dylnezx.matcha.animator.engine.audio.DecodedAudio
import com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer
import kotlin.math.abs

internal data class AcidExportMetadata(
    val bpm: Float,
    val rootNote: Int,
    val durationMs: Long
)

/**
 * Shared offline master audio renderer for MP4, Motion Photo, Acidized WAV, MP3, and OGG exports.
 */
internal object AudioExportMixer {

    fun resolveProjectDurationMs(project: Project): Long {
        val scene = project.scenes.firstOrNull()
        val layers = scene?.layers ?: emptyList()
        return if (layers.isNotEmpty()) {
            computeSceneDurationMs(layers)
        } else {
            scene?.durationMs ?: 5000L
        }
    }

    fun inferAcidMetadata(project: Project, leafLayers: List<Layer>, durationMs: Long): AcidExportMetadata {
        val midiRoot = leafLayers.filterIsInstance<MidiNoteLayer>()
            .firstOrNull()?.sampleRootNote
        val rootNote = (midiRoot ?: 60).coerceIn(0, 127)
        val bpm = project.bpm.takeIf { it.isFinite() && it in 20f..350f } ?: 120f
        return AcidExportMetadata(
            bpm = bpm,
            rootNote = rootNote,
            durationMs = durationMs.coerceAtLeast(100L)
        )
    }

    /**
     * Builds and mixes all audio tracks (AudioLayers, MediaLayers, and MidiNoteLayers) into a single
     * Stereo 16-bit PCM master buffer matching the scene duration, using linear-interpolating
     * resampling and peak-preserving headroom normalization.
     */
    fun buildMasterAudioMix(
        context: Context,
        layers: List<Layer>,
        sceneDurationMs: Long,
        targetSampleRate: Int = 48000,
        projectBpm: Float = 120f,
        beatsEnabled: Boolean = false
    ): ShortArray {
        val totalStereoSamples = ((sceneDurationMs.coerceAtLeast(100L) * targetSampleRate) / 1000L).toInt() * 2
        val master = FloatArray(totalStereoSamples.coerceAtLeast(1024))
        val decoder = AudioDecoder(context)

        val layerById = layers.associateBy { it.id }
        val decodedCache = mutableMapOf<String, DecodedAudio?>()

        fun decodeForLayer(targetLayer: Layer): DecodedAudio? {
            if (decodedCache.containsKey(targetLayer.id)) return decodedCache[targetLayer.id]
            val res: DecodedAudio? = when (targetLayer) {
                is MidiNoteLayer -> {
                    if (!beatsEnabled) {
                        null
                    } else {
                        val pcm = MidiSynthesizer.synthesize(
                            context = context,
                            layer = targetLayer.copy(volume = 1f),
                            projectBpm = projectBpm,
                            sampleRate = targetSampleRate,
                            channelCount = 2
                        )
                        if (pcm.isNotEmpty()) DecodedAudio(pcm, targetSampleRate, 2) else null
                    }
                }
                is AudioLayer, is MediaLayer -> {
                    val targetUri = if (targetLayer is AudioLayer) targetLayer.uri else (targetLayer as MediaLayer).uri
                    if (targetUri.isBlank()) {
                        null
                    } else {
                        val parsed = Uri.parse(targetUri)
                        val stretchRatio = targetLayer.effectiveAudioStretchRatio(beatsEnabled, projectBpm)
                        val pitchSemitones = when (targetLayer) {
                            is AudioLayer -> targetLayer.pitchSemitones
                            is MediaLayer -> targetLayer.pitchSemitones
                            else -> 0f
                        }
                        val neededSourceMs = targetLayer.sourceOffsetMs + (targetLayer.durationMs * stretchRatio).toLong() + 500L
                        val isLooping = targetLayer is AudioLayer && targetLayer.isLoopingAudio()
                        val decodeCapMs = if (targetLayer is AudioLayer) {
                            if (isLooping && targetLayer.sourceDurationMs > 0L) {
                                targetLayer.sourceDurationMs + 500L
                            } else {
                                maxOf(
                                    targetLayer.durationMs,
                                    targetLayer.sourceDurationMs,
                                    neededSourceMs
                                )
                            }
                        } else {
                            neededSourceMs
                        }
                        val base = try {
                            AcidWavParser.decodeWavUri(context, parsed).second
                                ?: decoder.decodeAudioToPcm(parsed, maxDurationMs = decodeCapMs)
                        } catch (_: Exception) {
                            null
                        }
                        val pitchCorrectedBase = if (base != null &&
                            targetLayer is AudioLayer &&
                            com.dylnezx.matcha.animator.engine.audio.ManualPitchCorrectionEngine.hasEffectiveEdits(targetLayer.pitchRegions)
                        ) {
                            DecodedAudio(
                                pcm = com.dylnezx.matcha.animator.engine.audio.ManualPitchCorrectionEngine.applyPitchCorrection(
                                    pcm = base.pcm,
                                    sampleRate = base.sampleRate,
                                    channelCount = base.channelCount,
                                    regions = targetLayer.pitchRegions,
                                    method = com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod
                                        .fromId(targetLayer.pitchCorrectionMethod)
                                ),
                                sampleRate = base.sampleRate,
                                channelCount = base.channelCount
                            )
                        } else {
                            base
                        }
                        val stretchedOrBase = if (pitchCorrectedBase != null && (abs(stretchRatio - 1f) >= 0.005f || abs(pitchSemitones) >= 0.01f)) {
                            val transformed = AudioTimeStretcher.stretchAndPitchShift(
                                pcm = pitchCorrectedBase.pcm,
                                channelCount = pitchCorrectedBase.channelCount,
                                sampleRate = pitchCorrectedBase.sampleRate.toFloat(),
                                tempoRatio = stretchRatio,
                                pitchSemitones = pitchSemitones
                            )
                            DecodedAudio(transformed, pitchCorrectedBase.sampleRate, pitchCorrectedBase.channelCount)
                        } else {
                            pitchCorrectedBase
                        }
                        if (stretchedOrBase != null && isLooping && targetLayer is AudioLayer) {
                            val cycleMs = targetLayer.loopCycleDurationMs(beatsEnabled, projectBpm)
                            val fittedPcm = AudioLoopBuffer.fitToCycleDuration(
                                pcm = stretchedOrBase.pcm,
                                channelCount = stretchedOrBase.channelCount,
                                sampleRate = stretchedOrBase.sampleRate,
                                cycleDurationMs = cycleMs
                            )
                            DecodedAudio(fittedPcm, stretchedOrBase.sampleRate, stretchedOrBase.channelCount)
                        } else {
                            stretchedOrBase
                        }
                    }
                }
                else -> null
            }
            decodedCache[targetLayer.id] = res
            return res
        }

        for (layer in layers) {
            val isMixable = when (layer) {
                is AudioLayer -> layer.uri.isNotBlank()
                is MediaLayer -> layer.uri.isNotBlank()
                is MidiNoteLayer -> beatsEnabled && layer.notes.isNotEmpty()
                else -> false
            }
            if (!isMixable) continue

            try {
                val decoded = decodeForLayer(layer)
                if (decoded != null && decoded.pcm.isNotEmpty()) {
                    val volume = effectiveVolume(layer)
                    val carrierAudioMap = mutableMapOf<String, com.dylnezx.matcha.animator.engine.audio.VocoderCarrierAudio>()
                    layer.effects
                        .filter { it.type == "Vocoder" || it.type == "BandVocoder" }
                        .mapNotNull { it.stringParams["CarrierLayerId"]?.takeIf { cid -> cid.isNotBlank() } }
                        .distinct()
                        .forEach { carrierId ->
                            val carrierLayer = layerById[carrierId] ?: return@forEach
                            val cDecoded = decodeForLayer(carrierLayer) ?: return@forEach
                            if (cDecoded.pcm.isNotEmpty()) {
                                val cVol = effectiveVolume(carrierLayer)
                                carrierAudioMap[carrierId] = com.dylnezx.matcha.animator.engine.audio.VocoderCarrierAudio(
                                    pcm = cDecoded.pcm,
                                    sampleRate = cDecoded.sampleRate,
                                    channelCount = cDecoded.channelCount,
                                    startTimeMs = carrierLayer.startTimeMs,
                                    volume = cVol
                                )
                            }
                        }

                    val stretchRatio = layer.effectiveAudioStretchRatio(beatsEnabled, projectBpm).coerceAtLeast(0.01f)
                    val ch = decoded.channelCount.coerceIn(1, 2)
                    val pcmOffsetMs = if (layer is MidiNoteLayer) 0L else (layer.sourceOffsetMs / stretchRatio).toLong().coerceAtLeast(0L)
                    val startFrame = ((pcmOffsetMs * decoded.sampleRate) / 1000L).toInt().coerceAtLeast(0)
                    val maxDurFrames = ((layer.durationMs * decoded.sampleRate) / 1000L).toInt().coerceAtLeast(0)
                    val totalFrames = decoded.pcm.size / ch
                    val isLooping = layer is AudioLayer && layer.isLoopingAudio()
                    val clippedPcm = if (totalFrames <= 0 || maxDurFrames <= 0) {
                        ShortArray(0)
                    } else if (isLooping) {
                        val startModFrame = startFrame % totalFrames
                        val out = ShortArray(maxDurFrames * ch)
                        var dstFrame = 0
                        var srcFrame = startModFrame
                        while (dstFrame < maxDurFrames) {
                            val framesToCopy = minOf(maxDurFrames - dstFrame, totalFrames - srcFrame)
                            System.arraycopy(
                                decoded.pcm,
                                srcFrame * ch,
                                out,
                                dstFrame * ch,
                                framesToCopy * ch
                            )
                            dstFrame += framesToCopy
                            srcFrame = 0
                        }
                        out
                    } else {
                        val endFrame = (startFrame + maxDurFrames).coerceAtMost(totalFrames)
                        if (startFrame >= totalFrames || endFrame <= startFrame) {
                            ShortArray(0)
                        } else if (startFrame > 0 || endFrame < totalFrames) {
                            decoded.pcm.copyOfRange(startFrame * ch, endFrame * ch)
                        } else {
                            decoded.pcm
                        }
                    }

                    if (clippedPcm.isEmpty()) continue

                    val pan = when (layer) {
                        is AudioLayer -> layer.pan
                        is MediaLayer -> layer.pan
                        else -> 0f
                    }
                    val hasPan = abs(pan) >= 0.001f
                    val dspProcessed = if (layer.effects.isNotEmpty() || volume != 1f || hasPan) {
                        AudioDspProcessor.process(
                            pcm = clippedPcm,
                            effects = layer.effects,
                            sampleRate = decoded.sampleRate.toFloat(),
                            volume = volume,
                            channelCount = decoded.channelCount,
                            carrierAudioMap = carrierAudioMap,
                            layerStartTimeMs = layer.startTimeMs,
                            projectBpm = projectBpm,
                            pitchSemitones = 0f, // already applied cleanly in decodeForLayer
                            pan = pan
                        )
                    } else {
                        clippedPcm
                    }
                    val outChannels = if (hasPan) 2 else decoded.channelCount

                    val startSampleOffset = ((layer.startTimeMs * targetSampleRate) / 1000L).toInt() * 2
                    mixTrackIntoMaster(
                        master = master,
                        trackPcm = dspProcessed,
                        srcSampleRate = decoded.sampleRate,
                        srcChannels = outChannels,
                        targetSampleRate = targetSampleRate,
                        startSampleOffset = startSampleOffset
                    )
                }
            } catch (e: Exception) {
                Log.e("AudioExportMixer", "Error decoding audio for layer: ${layer.name}", e)
            }
        }

        return finalizeMasterWithHeadroom(master)
    }

    fun mixTrackIntoMaster(
        master: FloatArray,
        trackPcm: ShortArray,
        srcSampleRate: Int,
        srcChannels: Int,
        targetSampleRate: Int,
        startSampleOffset: Int
    ) {
        if (trackPcm.isEmpty()) return
        if (srcChannels == 2 && srcSampleRate == targetSampleRate) {
            for (i in trackPcm.indices) {
                val targetIdx = startSampleOffset + i
                if (targetIdx in master.indices) {
                    master[targetIdx] += trackPcm[i].toFloat()
                }
            }
        } else {
            val srcFrames = if (srcChannels == 1) trackPcm.size else trackPcm.size / 2
            if (srcFrames <= 0) return
            val step = srcSampleRate.toDouble() / targetSampleRate.toDouble()
            val dstFrames = (srcFrames / step).toInt()
            for (f in 0 until dstFrames) {
                val pos = f * step
                val i0 = pos.toInt().coerceIn(0, srcFrames - 1)
                val i1 = (i0 + 1).coerceAtMost(srcFrames - 1)
                val t = (pos - i0).toFloat()
                val l: Float
                val r: Float
                if (srcChannels == 1) {
                    val s = trackPcm[i0] * (1f - t) + trackPcm[i1] * t
                    l = s
                    r = s
                } else {
                    l = trackPcm[i0 * 2] * (1f - t) + trackPcm[i1 * 2] * t
                    r = trackPcm[i0 * 2 + 1] * (1f - t) + trackPcm[i1 * 2 + 1] * t
                }
                val targetL = startSampleOffset + f * 2
                if (targetL in master.indices) master[targetL] += l
                if (targetL + 1 in master.indices) master[targetL + 1] += r
            }
        }
    }

    fun finalizeMasterWithHeadroom(master: FloatArray): ShortArray {
        var peak = 0f
        for (v in master) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        val gain = if (peak > 32767f) 32767f / peak else 1f
        val result = ShortArray(master.size)
        for (i in master.indices) {
            result[i] = (master[i] * gain).toInt().coerceIn(-32768, 32767).toShort()
        }
        return result
    }
}
