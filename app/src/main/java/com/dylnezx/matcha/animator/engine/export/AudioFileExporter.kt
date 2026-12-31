package com.dylnezx.matcha.animator.engine.export

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Exports project master audio mix to Acidized WAV (.wav), MP3 (.mp3), or OGG/Opus (.ogg).
 */
class AudioFileExporter(private val context: Context) {

    fun exportAcidizedWav(
        project: Project,
        outputUri: Uri,
        onProgress: (Float) -> Unit,
        onComplete: () -> Unit,
        onError: (Exception) -> Unit,
        isCancelled: () -> Boolean = { false }
    ) {
        Thread({
            try {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.1f)
                val leafLayers = project.scenes.firstOrNull()?.layers?.flattenLeafLayers().orEmpty()
                val durationMs = AudioExportMixer.resolveProjectDurationMs(project)
                val acidMeta = AudioExportMixer.inferAcidMetadata(project, leafLayers, durationMs)
                val sampleRate = 44100
                val pcm = AudioExportMixer.buildMasterAudioMix(
                    context = context,
                    layers = leafLayers,
                    sceneDurationMs = durationMs,
                    targetSampleRate = sampleRate,
                    projectBpm = acidMeta.bpm,
                    beatsEnabled = project.beatsAndMeasuresEnabled
                )
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.75f)
                val wavBytes = encodeAcidWavBytes(
                    pcmStereo = pcm,
                    sampleRate = sampleRate,
                    bpm = acidMeta.bpm,
                    rootNote = acidMeta.rootNote
                )
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                openOutputStream(outputUri).use { out ->
                    out.write(wavBytes)
                    out.flush()
                }
                onProgress(1f)
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("AudioFileExporter", "Acidized WAV export failed", e)
                }
                onError(e)
            }
        }, "matcha-acid-wav-exporter").start()
    }

    fun exportMp3(
        project: Project,
        outputUri: Uri,
        audioBitrateBps: Int = 192_000,
        onProgress: (Float) -> Unit,
        onComplete: () -> Unit,
        onError: (Exception) -> Unit,
        isCancelled: () -> Boolean = { false }
    ) {
        Thread({
            try {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.1f)
                val leafLayers = project.scenes.firstOrNull()?.layers?.flattenLeafLayers().orEmpty()
                val durationMs = AudioExportMixer.resolveProjectDurationMs(project)
                val sampleRate = 44100
                val pcm = AudioExportMixer.buildMasterAudioMix(
                    context = context,
                    layers = leafLayers,
                    sceneDurationMs = durationMs,
                    targetSampleRate = sampleRate,
                    projectBpm = project.bpm,
                    beatsEnabled = project.beatsAndMeasuresEnabled
                )
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.35f)
                val mp3Bytes = encodeMp3Bytes(
                    pcmStereo = pcm,
                    sampleRate = sampleRate,
                    bitrateBps = audioBitrateBps,
                    onProgress = { encProgress ->
                        onProgress(0.35f + encProgress * 0.6f)
                    },
                    isCancelled = isCancelled
                )
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                openOutputStream(outputUri).use { out ->
                    out.write(mp3Bytes)
                    out.flush()
                }
                onProgress(1f)
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("AudioFileExporter", "MP3 export failed", e)
                }
                onError(e)
            }
        }, "matcha-mp3-exporter").start()
    }

    fun exportOgg(
        project: Project,
        outputUri: Uri,
        audioBitrateBps: Int = 192_000,
        onProgress: (Float) -> Unit,
        onComplete: () -> Unit,
        onError: (Exception) -> Unit,
        isCancelled: () -> Boolean = { false }
    ) {
        Thread({
            var pfd: ParcelFileDescriptor? = null
            try {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.1f)
                val leafLayers = project.scenes.firstOrNull()?.layers?.flattenLeafLayers().orEmpty()
                val durationMs = AudioExportMixer.resolveProjectDurationMs(project)
                val sampleRate = 48000
                val pcm = AudioExportMixer.buildMasterAudioMix(
                    context = context,
                    layers = leafLayers,
                    sceneDurationMs = durationMs,
                    targetSampleRate = sampleRate,
                    projectBpm = project.bpm,
                    beatsEnabled = project.beatsAndMeasuresEnabled
                )
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.35f)
                pfd = openReadWritePfd(outputUri)
                encodeOggOpusToFileDescriptor(
                    pcmStereo = pcm,
                    sampleRate = sampleRate,
                    bitrateBps = audioBitrateBps,
                    fd = pfd.fileDescriptor,
                    onProgress = { encProgress ->
                        onProgress(0.35f + encProgress * 0.6f)
                    },
                    isCancelled = isCancelled
                )
                onProgress(1f)
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("AudioFileExporter", "OGG export failed", e)
                }
                onError(e)
            } finally {
                try { pfd?.close() } catch (_: Exception) {}
            }
        }, "matcha-ogg-exporter").start()
    }

    private fun openOutputStream(uri: Uri) =
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            File(uri.path!!).outputStream()
        } else {
            context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Could not open output stream")
        }

    private fun openReadWritePfd(uri: Uri): ParcelFileDescriptor =
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            ParcelFileDescriptor.open(
                File(uri.path!!),
                ParcelFileDescriptor.MODE_READ_WRITE or
                    ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            )
        } else {
            context.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Could not open output file descriptor")
        }

    companion object {
        private val MPEG1_BITRATES_KBPS = intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)

        fun encodeAcidWavBytes(
            pcmStereo: ShortArray,
            sampleRate: Int = 44100,
            bpm: Float = 120f,
            rootNote: Int = 60,
            meterNumerator: Int = 4,
            meterDenominator: Int = 4
        ): ByteArray {
            val channels = 2
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)
            val dataSize = pcmStereo.size * 2

            val fmtChunkSize = 16
            val acidChunkSize = 24
            val smplChunkSize = 36
            val riffPayloadSize = 4 + (8 + fmtChunkSize) + (8 + acidChunkSize) + (8 + smplChunkSize) + (8 + dataSize)

            val totalFrames = (pcmStereo.size / channels).coerceAtLeast(1)
            val durationMs = (totalFrames * 1000.0) / sampleRate.coerceAtLeast(8000)
            val safeBpm = bpm.takeIf { it.isFinite() && it in 20f..350f } ?: 120f
            val numBeats = ((durationMs * safeBpm) / 60000.0).roundToInt().coerceAtLeast(1)
            val safeRoot = rootNote.coerceIn(0, 127)
            val safeNum = meterNumerator.coerceIn(1, 32)
            val safeDenom = meterDenominator.coerceIn(1, 32)

            val out = ByteBuffer.allocate(8 + riffPayloadSize).order(ByteOrder.LITTLE_ENDIAN)
            out.put("RIFF".toByteArray(Charsets.US_ASCII))
            out.putInt(riffPayloadSize)
            out.put("WAVE".toByteArray(Charsets.US_ASCII))

            // fmt chunk
            out.put("fmt ".toByteArray(Charsets.US_ASCII))
            out.putInt(fmtChunkSize)
            out.putShort(1) // PCM
            out.putShort(channels.toShort())
            out.putInt(sampleRate)
            out.putInt(byteRate)
            out.putShort(blockAlign.toShort())
            out.putShort(bitsPerSample.toShort())

            // acid chunk (24 bytes, Sony/ACID RIFF specification matching AcidWavParser)
            out.put("acid".toByteArray(Charsets.US_ASCII))
            out.putInt(acidChunkSize)
            out.putInt(0x02) // bit 0 = 0 (loop, not one-shot), bit 1 = 1 (root note valid)
            out.putShort(safeRoot.toShort())
            out.putShort(0x8000.toShort())
            out.putFloat(0.0f)
            out.putInt(numBeats)
            out.putShort(safeDenom.toShort())
            out.putShort(safeNum.toShort())
            out.putFloat(safeBpm)

            // smpl chunk (36 bytes, stores MIDI unity note)
            out.put("smpl".toByteArray(Charsets.US_ASCII))
            out.putInt(smplChunkSize)
            out.putInt(0) // manufacturer
            out.putInt(0) // product
            out.putInt((1_000_000_000.0 / sampleRate.coerceAtLeast(8000)).roundToInt())
            out.putInt(safeRoot) // midiUnityNote
            out.putInt(0) // midiPitchFraction
            out.putInt(0) // smpteFormat
            out.putInt(0) // smpteOffset
            out.putInt(0) // cSampleLoops
            out.putInt(0) // cbSamplerData

            // data chunk
            out.put("data".toByteArray(Charsets.US_ASCII))
            out.putInt(dataSize)
            for (s in pcmStereo) {
                out.putShort(s)
            }

            return out.array()
        }

        fun encodeMp3Bytes(
            pcmStereo: ShortArray,
            sampleRate: Int = 44100,
            bitrateBps: Int = 192_000,
            onProgress: ((Float) -> Unit)? = null,
            isCancelled: () -> Boolean = { false }
        ): ByteArray {
            val targetKbps = nearestMpegBitrateKbps(bitrateBps / 1000)

            val lame = Lame()
            val gaud = GetAudio()
            val ga = GainAnalysis()
            val bs = BitStream()
            val p = Presets()
            val qupvt = QuantizePVT()
            val qu = Quantize()
            val vbr = VBRTag()
            val ver = Version()
            val id3 = ID3Tag()
            val rv = Reservoir()
            val tak = Takehiro()
            val parse = Parse()
            val mpg = MPGLib()
            val intf = Interface()
            val common = Common()

            lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
            bs.setModules(ga, mpg, ver, vbr)
            id3.setModules(bs, ver)
            p.setModules(lame)
            qu.setModules(bs, rv, qupvt, tak)
            qupvt.setModules(tak, rv, lame.enc.psy)
            rv.setModules(bs)
            tak.setModules(qupvt)
            vbr.setModules(lame, bs, ver)
            gaud.setModules(parse, mpg)
            parse.setModules(ver, id3, p)
            mpg.setModules(intf, common)
            intf.setModules(vbr, common)

            val gfp = lame.lame_init()
            try {
                gfp.num_channels = 2
                gfp.in_samplerate = sampleRate
                gfp.out_samplerate = sampleRate
                gfp.mode = MPEGMode.JOINT_STEREO
                gfp.VBR = VbrMode.vbr_off
                gfp.brate = targetKbps
                gfp.quality = 2
                id3.id3tag_init(gfp)
                gfp.write_id3tag_automatic = false
                gfp.findReplayGain = false

                val rc = lame.lame_init_params(gfp)
                require(rc >= 0) { "LAME initialization failed (code $rc)" }

                val totalFrames = (pcmStereo.size / 2).coerceAtLeast(1)
                val chunkFrames = 4096
                val leftChunk = IntArray(chunkFrames)
                val rightChunk = IntArray(chunkFrames)
                val mp3Buf = ByteArray((chunkFrames * 5) / 4 + 8192)
                val outStream = ByteArrayOutputStream()

                var frameCursor = 0
                while (frameCursor < totalFrames) {
                    if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                    val frames = minOf(chunkFrames, totalFrames - frameCursor)
                    val baseIdx = frameCursor * 2
                    for (i in 0 until frames) {
                        leftChunk[i] = pcmStereo[baseIdx + i * 2].toInt() shl 16
                        rightChunk[i] = pcmStereo[baseIdx + i * 2 + 1].toInt() shl 16
                    }
                    val written = lame.lame_encode_buffer_int(
                        gfp,
                        leftChunk,
                        rightChunk,
                        frames,
                        mp3Buf,
                        0,
                        mp3Buf.size
                    )
                    require(written >= 0) { "LAME encode error ($written)" }
                    if (written > 0) {
                        outStream.write(mp3Buf, 0, written)
                    }
                    frameCursor += frames
                    onProgress?.invoke(frameCursor.toFloat() / totalFrames.toFloat())
                }

                val flushed = lame.lame_encode_flush(gfp, mp3Buf, 0, mp3Buf.size)
                if (flushed > 0) {
                    outStream.write(mp3Buf, 0, flushed)
                }
                return outStream.toByteArray()
            } finally {
                try { lame.lame_close(gfp) } catch (_: Exception) {}
            }
        }

        private fun nearestMpegBitrateKbps(requestedKbps: Int): Int {
            return MPEG1_BITRATES_KBPS.minBy { kotlin.math.abs(it - requestedKbps.coerceIn(64, 320)) }
        }

        fun encodeOggOpusToFileDescriptor(
            pcmStereo: ShortArray,
            sampleRate: Int = 48000,
            bitrateBps: Int = 192_000,
            fd: FileDescriptor,
            onProgress: ((Float) -> Unit)? = null,
            isCancelled: () -> Boolean = { false }
        ) {
            val channelCount = 2
            val clampedBitrate = bitrateBps.coerceIn(24_000, 320_000)
            val pcmTotalBytes = pcmStereo.size * 2
            val pcmByteBuf = ByteBuffer.allocate(pcmTotalBytes).order(ByteOrder.LITTLE_ENDIAN)
            pcmByteBuf.asShortBuffer().put(pcmStereo)
            val pcmBytes = pcmByteBuf.array()

            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, channelCount).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, clampedBitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false

            try {
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()

                muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
                var trackIndex = -1
                val bufferInfo = MediaCodec.BufferInfo()
                var byteOffset = 0
                var inputEOS = false
                var outputEOS = false

                while (!outputEOS) {
                    if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                    if (!inputEOS) {
                        val inIdx = encoder.dequeueInputBuffer(5000)
                        if (inIdx >= 0) {
                            val inBuf = encoder.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                val remaining = pcmTotalBytes - byteOffset
                                val ptsUs = (byteOffset.toLong() * 1_000_000L) / (sampleRate * channelCount * 2L)
                                if (remaining > 0) {
                                    val chunk = minOf(inBuf.capacity(), remaining, 8192)
                                    inBuf.put(pcmBytes, byteOffset, chunk)
                                    encoder.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0)
                                    byteOffset += chunk
                                    onProgress?.invoke(byteOffset.toFloat() / pcmTotalBytes.coerceAtLeast(1).toFloat())
                                } else {
                                    encoder.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputEOS = true
                                }
                            }
                        }
                    }

                    var outIdx = encoder.dequeueOutputBuffer(bufferInfo, 5000)
                    while (outIdx >= 0 || outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        } else if (outIdx >= 0) {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (outBuf != null && bufferInfo.size > 0 && muxerStarted && !isConfig) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputEOS = true
                                break
                            }
                        }
                        outIdx = encoder.dequeueOutputBuffer(bufferInfo, 0)
                    }
                }
            } finally {
                try { encoder?.stop() } catch (_: Exception) {}
                try { encoder?.release() } catch (_: Exception) {}
                if (muxerStarted) {
                    try { muxer?.stop() } catch (_: Exception) {}
                }
                try { muxer?.release() } catch (_: Exception) {}
            }
        }
    }
}
