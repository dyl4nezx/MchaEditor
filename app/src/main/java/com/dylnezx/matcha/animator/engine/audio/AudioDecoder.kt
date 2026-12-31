package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class DecodedAudio(val pcm: ShortArray, val sampleRate: Int, val channelCount: Int)

class AudioDecoder(private val context: Context) {

    /**
     * Incrementally decodes audio and generates waveform amplitude points directly
     * without holding the full uncompressed PCM data in memory.
     * Memory usage is O(bucketCount) regardless of audio duration.
     */
    fun generateWaveform(uri: Uri, bucketCount: Int = 100): FloatArray {
        if (bucketCount <= 0) return FloatArray(0)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val numTracks = extractor.trackCount
            var audioTrackIndex = -1
            var format: MediaFormat? = null

            for (i in 0 until numTracks) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }

            if (audioTrackIndex < 0 || format == null) {
                return FloatArray(0)
            }

            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            } else {
                44100
            }
            var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else {
                2
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return FloatArray(0)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bucketMaxAmps = FloatArray(bucketCount)
            val bufferInfo = MediaCodec.BufferInfo()
            var isEOS = false
            var totalFramesRead = 0L

            while (!isEOS) {
                val inIndex = codec.dequeueInputBuffer(10000)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)
                    if (buffer != null) {
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isEOS = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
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
                        buffer.position(bufferInfo.offset)
                        buffer.limit(bufferInfo.offset + bufferInfo.size)
                        buffer.order(ByteOrder.nativeOrder())
                        val shortBuf = buffer.asShortBuffer()
                        val remaining = shortBuf.remaining()
                        val frameCount = remaining / channelCount

                        if (durationUs > 0 && frameCount > 0) {
                            val ptsUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L)
                            for (frameIdx in 0 until frameCount) {
                                var framePeak = 0f
                                for (ch in 0 until channelCount) {
                                    val s = shortBuf.get()
                                    val amp = abs(s.toInt()).toFloat() / Short.MAX_VALUE
                                    if (amp > framePeak) framePeak = amp
                                }
                                val sampleTimeUs = ptsUs + (frameIdx.toLong() * 1_000_000L) / sampleRate
                                val bucket = ((sampleTimeUs.toDouble() / durationUs) * bucketCount)
                                    .toInt()
                                    .coerceIn(0, bucketCount - 1)
                                if (framePeak > bucketMaxAmps[bucket]) {
                                    bucketMaxAmps[bucket] = framePeak
                                }
                            }
                        } else {
                            for (frameIdx in 0 until frameCount) {
                                var framePeak = 0f
                                for (ch in 0 until channelCount) {
                                    val s = shortBuf.get()
                                    val amp = abs(s.toInt()).toFloat() / Short.MAX_VALUE
                                    if (amp > framePeak) framePeak = amp
                                }
                                val bucket = ((totalFramesRead % (bucketCount * 1000L)) / 1000L)
                                    .toInt()
                                    .coerceIn(0, bucketCount - 1)
                                if (framePeak > bucketMaxAmps[bucket]) {
                                    bucketMaxAmps[bucket] = framePeak
                                }
                                totalFramesRead++
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                }
            }

            return normalizeWaveformBuckets(bucketMaxAmps)
        } catch (e: Exception) {
            e.printStackTrace()
            return FloatArray(0)
        } finally {
            try {
                codec?.stop()
                codec?.release()
                extractor.release()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    companion object {
        fun computeWaveformBucketsFromPcm(
            pcm: ShortArray,
            channelCount: Int,
            bucketCount: Int
        ): FloatArray {
            if (pcm.isEmpty() || bucketCount <= 0) return FloatArray(0)
            val safeCh = channelCount.coerceIn(1, 8)
            val totalFrames = pcm.size / safeCh
            if (totalFrames <= 0) return FloatArray(0)
            val buckets = FloatArray(bucketCount)
            for (frame in 0 until totalFrames) {
                var peak = 0f
                val base = frame * safeCh
                for (ch in 0 until safeCh) {
                    val amp = abs(pcm[base + ch].toInt()).toFloat() / Short.MAX_VALUE
                    if (amp > peak) peak = amp
                }
                val bucket = ((frame.toDouble() / totalFrames) * bucketCount)
                    .toInt()
                    .coerceIn(0, bucketCount - 1)
                if (peak > buckets[bucket]) {
                    buckets[bucket] = peak
                }
            }
            return normalizeWaveformBuckets(buckets)
        }

        fun normalizeWaveformBuckets(buckets: FloatArray): FloatArray {
            if (buckets.isEmpty()) return buckets
            var maxPeak = 0f
            for (v in buckets) {
                if (v > maxPeak) maxPeak = v
            }
            if (maxPeak > 0f) {
                for (i in buckets.indices) {
                    buckets[i] = (buckets[i] / maxPeak).coerceIn(0.05f, 1f)
                }
            }
            return buckets
        }
    }

    /**
     * Decodes audio into a primitive ShortArray without boxing overhead.
     * Uses ByteOrder.nativeOrder() to preserve accurate audio samples.
     * Capped to maxDurationMs to prevent out-of-memory errors on long audio files.
     */
    fun decodeAudioToPcm(uri: Uri, maxDurationMs: Long = 180000L): DecodedAudio? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val numTracks = extractor.trackCount
            var audioTrackIndex = -1
            var format: MediaFormat? = null

            for (i in 0 until numTracks) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }

            if (audioTrackIndex < 0 || format == null) {
                return null
            }

            var actualSampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE) ?: 44100
            var actualChannelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) ?: 2

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val byteStream = ByteArrayOutputStream(64 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()
            var isEOS = false
            val maxPtsUs = if (maxDurationMs > 0) maxDurationMs * 1000L else Long.MAX_VALUE

            while (!isEOS) {
                val inIndex = codec.dequeueInputBuffer(10000)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)
                    if (buffer != null) {
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isEOS = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val newFormat = codec.outputFormat
                    if (newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        actualSampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        actualChannelCount = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                } else if (outIndex >= 0) {
                    val buffer = codec.getOutputBuffer(outIndex)
                    if (buffer != null && bufferInfo.size > 0) {
                        buffer.position(bufferInfo.offset)
                        buffer.limit(bufferInfo.offset + bufferInfo.size)
                        buffer.order(ByteOrder.nativeOrder())

                        val tempChunk = ByteArray(bufferInfo.size)
                        buffer.get(tempChunk)
                        byteStream.write(tempChunk)

                        if (bufferInfo.presentationTimeUs >= maxPtsUs) {
                            codec.releaseOutputBuffer(outIndex, false)
                            break
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                }
            }

            val rawBytes = byteStream.toByteArray()
            val shortBuf = ByteBuffer.wrap(rawBytes).order(ByteOrder.nativeOrder()).asShortBuffer()
            val result = ShortArray(shortBuf.remaining())
            shortBuf.get(result)
            return DecodedAudio(result, actualSampleRate, actualChannelCount)
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        } finally {
            try {
                codec?.stop()
                codec?.release()
                extractor.release()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}
