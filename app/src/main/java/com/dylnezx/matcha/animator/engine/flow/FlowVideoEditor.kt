package com.dylnezx.matcha.animator.engine.flow

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import org.opencv.core.Mat
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * High-level FlowKit video editor API providing:
 * - [slowMotion] (2x to 8x smooth slow motion via OpenCV DIS optical flow)
 * - [stabilize] (trajectory-smoothed dense optical flow stabilization)
 *
 * Call off the main thread. Note: audio is not copied; 8-bit SDR CPU-only rendering.
 */
class FlowVideoEditor(private val context: Context) {

    /**
     * Renders a smooth slow-motion MP4 at [outputFile] using OpenCV DIS optical flow.
     * [factor] is clamped to `2..8`.
     */
    fun slowMotion(
        inputUri: Uri,
        outputFile: File,
        factor: Int = 4,
        onProgress: (Float) -> Unit = {}
    ): File {
        val safeFactor = factor.coerceIn(2, 8)
        val meta = readVideoMetadata(inputUri)
        val frames = decodeFrames(inputUri, meta)
        if (frames.isEmpty()) {
            throw IllegalStateException("No video frames decoded from inputUri")
        }
        val useOpenCv = OpenCvRuntime.isAvailable
        val interpolator = FrameInterpolator(FlowEngine(preset = FlowEngine.Preset.MEDIUM))
        val outFps = meta.fps.coerceIn(15, 60)
        val totalPairs = max(1, frames.size - 1)

        val encoder = AvcVideoWriter(outputFile, meta.width, meta.height, outFps)
        try {
            var prevMat: Mat? = null
            try {
                for (i in frames.indices) {
                    val curBmp = frames[i]
                    if (useOpenCv) {
                        val curMat = OpenCvRuntime.bitmapToRgbMat(curBmp)
                        if (prevMat != null) {
                            val mids = interpolator.generateIntermediateFrames(prevMat, curMat, safeFactor)
                            try {
                                for (mid in mids) {
                                    val midBmp = OpenCvRuntime.rgbMatToBitmap(mid)
                                    try {
                                        encoder.writeBitmap(midBmp)
                                    } finally {
                                        midBmp.recycle()
                                    }
                                }
                            } finally {
                                mids.forEach { it.release() }
                            }
                            prevMat.release()
                        }
                        encoder.writeBitmap(curBmp)
                        prevMat = curMat
                    } else {
                        if (i > 0) {
                            val prevBmp = frames[i - 1]
                            for (step in 1 until safeFactor) {
                                val t = step.toFloat() / safeFactor.toFloat()
                                val midBmp = FrameInterpolator.interpolateBitmaps(prevBmp, curBmp, t)
                                try {
                                    encoder.writeBitmap(midBmp)
                                } finally {
                                    midBmp.recycle()
                                }
                            }
                        }
                        encoder.writeBitmap(curBmp)
                    }
                    onProgress(((i + 1).toFloat() / frames.size.toFloat()).coerceIn(0f, 1f))
                }
            } finally {
                prevMat?.release()
            }
            encoder.finish()
        } finally {
            encoder.close()
            frames.forEach { if (!it.isRecycled) it.recycle() }
        }
        return outputFile
    }

    /**
     * Stabilizes [inputUri] using dense optical flow motion estimation and smoothed
     * trajectory compensation, writing an MP4 to [outputFile].
     */
    fun stabilize(
        inputUri: Uri,
        outputFile: File,
        smoothingRadius: Int = 15,
        onProgress: (Float) -> Unit = {}
    ): File {
        require(OpenCvRuntime.isAvailable) { "OpenCV native runtime is required for FlowVideoEditor.stabilize" }
        val meta = readVideoMetadata(inputUri)
        val frames = decodeFrames(inputUri, meta)
        if (frames.isEmpty()) {
            throw IllegalStateException("No video frames decoded from inputUri")
        }
        val stabilizer = Stabilizer(smoothingRadius = smoothingRadius)
        val deltas = ArrayList<Stabilizer.FrameTransform>(max(0, frames.size - 1))

        val encoder = AvcVideoWriter(outputFile, meta.width, meta.height, meta.fps.coerceIn(15, 60))
        try {
            // Pass 1: estimate inter-frame camera motion
            var prevMat = OpenCvRuntime.bitmapToRgbMat(frames[0])
            try {
                for (i in 1 until frames.size) {
                    val curMat = OpenCvRuntime.bitmapToRgbMat(frames[i])
                    deltas.add(stabilizer.estimateTranslation(prevMat, curMat))
                    prevMat.release()
                    prevMat = curMat
                    onProgress((i.toFloat() / frames.size.toFloat()) * 0.5f)
                }
            } finally {
                prevMat.release()
            }

            // Pass 2: smooth trajectory and render warped frames
            val corrections = stabilizer.computeSmoothCorrections(deltas)
            for (i in frames.indices) {
                val srcMat = OpenCvRuntime.bitmapToRgbMat(frames[i])
                val warped = try {
                    stabilizer.applyTransform(srcMat, corrections[i])
                } finally {
                    srcMat.release()
                }
                val outBmp = try {
                    OpenCvRuntime.rgbMatToBitmap(warped)
                } finally {
                    warped.release()
                }
                try {
                    encoder.writeBitmap(outBmp)
                } finally {
                    outBmp.recycle()
                }
                onProgress(0.5f + ((i + 1).toFloat() / frames.size.toFloat()) * 0.5f)
            }
            encoder.finish()
        } finally {
            encoder.close()
            frames.forEach { if (!it.isRecycled) it.recycle() }
        }
        return outputFile
    }

    private data class VideoMeta(
        val width: Int,
        val height: Int,
        val fps: Int,
        val durationMs: Long
    )

    private fun readVideoMetadata(uri: Uri): VideoMeta {
        val extractor = MediaExtractor()
        var fps = 30
        var width = 720
        var height = 1280
        var durationMs = 0L
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    if (format.containsKey(MediaFormat.KEY_WIDTH)) width = format.getInteger(MediaFormat.KEY_WIDTH)
                    if (format.containsKey(MediaFormat.KEY_HEIGHT)) height = format.getInteger(MediaFormat.KEY_HEIGHT)
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) fps = format.getInteger(MediaFormat.KEY_FRAME_RATE)
                    if (format.containsKey(MediaFormat.KEY_DURATION)) durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    break
                }
            }
        } finally {
            extractor.release()
        }
        val evenW = (width and 1.inv()).coerceAtLeast(16)
        val evenH = (height and 1.inv()).coerceAtLeast(16)
        return VideoMeta(evenW, evenH, fps.coerceIn(15, 60), durationMs.coerceAtLeast(0L))
    }

    private fun decodeFrames(uri: Uri, meta: VideoMeta): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<Bitmap>()
        try {
            retriever.setDataSource(context, uri)
            val stepUs = 1_000_000L / meta.fps.coerceAtLeast(1)
            val endUs = meta.durationMs * 1000L
            var tUs = 0L
            while (tUs <= endUs && frames.size < 900) {
                val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST, meta.width, meta.height)
                } else {
                    retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                }
                if (raw != null) {
                    val formatted = if (raw.width != meta.width || raw.height != meta.height || raw.config != Bitmap.Config.ARGB_8888) {
                        val scaled = Bitmap.createScaledBitmap(raw, meta.width, meta.height, true)
                        val argb = scaled.copy(Bitmap.Config.ARGB_8888, false)
                        if (scaled !== raw) scaled.recycle()
                        raw.recycle()
                        argb
                    } else {
                        raw
                    }
                    frames.add(formatted)
                }
                tUs += stepUs
            }
        } finally {
            retriever.release()
        }
        return frames
    }

    /** Lightweight MediaCodec H.264 + MediaMuxer writer consuming ARGB_8888 Bitmaps. */
    private class AvcVideoWriter(
        outputFile: File,
        private val width: Int,
        private val height: Int,
        private val fps: Int
    ) : AutoCloseable {
        private val codec: MediaCodec
        private val muxer: MediaMuxer
        private val bufferInfo = MediaCodec.BufferInfo()
        private var trackIndex = -1
        private var muxerStarted = false
        private var frameIndex = 0L
        private val yuvBuffer = ByteArray(width * height * 3 / 2)
        private val argbBuffer = IntArray(width * height)

        init {
            outputFile.parentFile?.mkdirs()
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, max(2_000_000, (width * height * fps * 0.12).roundToInt()))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }

        fun writeBitmap(bitmap: Bitmap) {
            bitmap.getPixels(argbBuffer, 0, width, 0, 0, width, height)
            encodeArgbToNv12(argbBuffer, yuvBuffer, width, height)

            val inputIdx = codec.dequeueInputBuffer(10_000L)
            if (inputIdx >= 0) {
                val inputBuf: ByteBuffer? = codec.getInputBuffer(inputIdx)
                inputBuf?.clear()
                inputBuf?.put(yuvBuffer, 0, yuvBuffer.size.coerceAtMost(inputBuf.capacity()))
                val ptsUs = (frameIndex * 1_000_000L) / fps.coerceAtLeast(1)
                codec.queueInputBuffer(inputIdx, 0, yuvBuffer.size, ptsUs, 0)
                frameIndex++
            }
            drain(endOfStream = false)
        }

        fun finish() {
            val inputIdx = codec.dequeueInputBuffer(10_000L)
            if (inputIdx >= 0) {
                val ptsUs = (frameIndex * 1_000_000L) / fps.coerceAtLeast(1)
                codec.queueInputBuffer(inputIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drain(endOfStream = true)
        }

        private fun drain(endOfStream: Boolean) {
            var done = false
            while (!done) {
                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) done = true
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 && muxerStarted &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) done = true
                    }
                }
            }
        }

        private fun encodeArgbToNv12(argb: IntArray, out: ByteArray, w: Int, h: Int) {
            val frameSize = w * h
            var yIdx = 0
            var uvIdx = frameSize
            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    val p = argb[rowOff + x]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    // BT.601 YUV conversion matching FlowKit specification
                    val luma = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                    out[yIdx++] = luma.coerceIn(0, 255).toByte()
                    if ((y and 1) == 0 && (x and 1) == 0 && uvIdx + 1 < out.size) {
                        val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                        val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                        out[uvIdx++] = u.coerceIn(0, 255).toByte()
                        out[uvIdx++] = v.coerceIn(0, 255).toByte()
                    }
                }
            }
        }

        override fun close() {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            if (muxerStarted) {
                try { muxer.stop() } catch (_: Exception) {}
            }
            try { muxer.release() } catch (_: Exception) {}
        }
    }
}
