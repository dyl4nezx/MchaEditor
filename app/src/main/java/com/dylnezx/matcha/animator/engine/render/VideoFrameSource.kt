package com.dylnezx.matcha.animator.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import java.util.TreeMap
import kotlin.math.abs

/**
 * Continuous hardware decode into a small look-ahead buffer of preview-sized bitmaps.
 * One instance per video URI. Thread-safe for frameAt() from the render thread.
 */
class VideoFrameSource(
    private val context: Context,
    private val uri: Uri,
    private val maxEdge: Int = 640
) {
    /** Full (rotated) video size, so the renderer can scale preview frames back up. */
    @Volatile var fullWidth = 0; private set
    @Volatile var fullHeight = 0; private set

    /** Incremented whenever a new frame is stored, so the render loop knows to redraw. */
    @Volatile var version = 0; private set

    /** True once the decoder has reached end-of-stream (or stopped). */
    @Volatile var ended = false; private set

    /** True during active playback; tightens SKIP_SLACK_US and caps 1080p+ preview edge for speed. */
    @Volatile var isPlaying = false

    /** Telemetry: last frame PTS served via frameAt()/prepareAt() and last decoded PTS (ms). */
    @Volatile var lastServedPtsMs = -1L; private set
    @Volatile var lastDecodedPtsMs = -1L; private set

    @Volatile private var requestedUs = 0L
    @Volatile private var running = true

    private val lock = Any()
    private val frames = TreeMap<Long, Bitmap>()
    private val pool = ArrayDeque<Bitmap>()
    private var pixels = IntArray(0)

    private val thread = Thread(::decodeLoop, "matcha-vdec").apply { isDaemon = true; start() }

    fun primeTime(timeMs: Long) {
        requestedUs = timeMs.coerceAtLeast(0L) * 1000L
    }

    fun frameAt(timeMs: Long): Bitmap? {
        val us = timeMs.coerceAtLeast(0L) * 1000L
        requestedUs = us
        synchronized(lock) {
            val entry = frames.floorEntry(us) ?: frames.firstEntry()
            if (entry != null) {
                lastServedPtsMs = entry.key / 1000L
                return entry.value
            }
            return null
        }
    }

    /** Preview preparation use: wait briefly until frame at/near timeMs is ready before playback starts. */
    fun prepareAt(timeMs: Long, timeoutMs: Long = 2000L): Bitmap? {
        val us = timeMs.coerceAtLeast(0L) * 1000L
        requestedUs = us
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (android.os.SystemClock.uptimeMillis() < deadline && running) {
            synchronized(lock) {
                val floor = frames.floorEntry(us)
                val later = frames.ceilingEntry(us)
                if (floor != null && (us - floor.key) <= PLAYBACK_SKIP_SLACK_US) {
                    lastServedPtsMs = floor.key / 1000L
                    return floor.value
                }
                if (later != null || ended) {
                    val chosen = floor ?: later
                    if (chosen != null) {
                        lastServedPtsMs = chosen.key / 1000L
                        return chosen.value
                    }
                    if (ended) return null
                }
            }
            try {
                Thread.sleep(2)
            } catch (_: InterruptedException) {
                return null
            }
        }
        return frameAt(timeMs)
    }

    /** Thread-safe copies of bounding decoded frames and fractional interpolation ratio (0..1). */
    data class FrameBracket(
        val prev: Bitmap,
        val next: Bitmap,
        val ratio: Float
    )

    /** Preview use: non-blocking bracket lookup for optical-flow interpolation between adjacent cached frames. */
    fun frameBracket(timeMs: Long): FrameBracket? {
        val us = timeMs.coerceAtLeast(0L) * 1000L
        requestedUs = us
        synchronized(lock) {
            val floor = frames.floorEntry(us) ?: return null
            val ceil = frames.ceilingEntry(us) ?: return null
            if (floor.key == ceil.key) return null
            val ratio = com.dylnezx.matcha.animator.engine.export.OpticalFlowInterpolator.computeInterpolationRatio(
                targetMs = timeMs,
                prevPtsMs = floor.key / 1000L,
                nextPtsMs = ceil.key / 1000L
            ) ?: return null
            val prevCopy = floor.value.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            val nextCopy = ceil.value.copy(Bitmap.Config.ARGB_8888, false) ?: run {
                prevCopy.recycle()
                return null
            }
            return FrameBracket(prev = prevCopy, next = nextCopy, ratio = ratio)
        }
    }

    /** Export use: waits until both bounding frames exist (or EOF), then returns thread-safe copies if interpolation is needed. */
    fun frameBracketBlocking(timeMs: Long, timeoutMs: Long = 3000L): FrameBracket? {
        val us = timeMs.coerceAtLeast(0L) * 1000L
        requestedUs = us
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (android.os.SystemClock.uptimeMillis() < deadline && running) {
            synchronized(lock) {
                val later = frames.ceilingEntry(us)
                if (later != null || ended) {
                    val floor = frames.floorEntry(us) ?: return null
                    if (later == null || floor.key == later.key) return null
                    val ratio = com.dylnezx.matcha.animator.engine.export.OpticalFlowInterpolator.computeInterpolationRatio(
                        targetMs = timeMs,
                        prevPtsMs = floor.key / 1000L,
                        nextPtsMs = later.key / 1000L
                    ) ?: return null
                    val prevCopy = floor.value.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                    val nextCopy = later.value.copy(Bitmap.Config.ARGB_8888, false) ?: run {
                        prevCopy.recycle()
                        return null
                    }
                    lastServedPtsMs = floor.key / 1000L
                    return FrameBracket(prev = prevCopy, next = nextCopy, ratio = ratio)
                }
            }
            try {
                Thread.sleep(2)
            } catch (_: InterruptedException) {
                return null
            }
        }
        return null
    }

    /** Export use: wait until a frame at/after timeMs exists (so the floor frame is final). */
    fun frameAtBlocking(timeMs: Long, timeoutMs: Long = 3000L): Bitmap? {
        val us = timeMs.coerceAtLeast(0L) * 1000L
        requestedUs = us
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (android.os.SystemClock.uptimeMillis() < deadline && running) {
            synchronized(lock) {
                val later = frames.ceilingEntry(us)
                if (later != null || ended) {
                    val chosen = frames.floorEntry(us) ?: later
                    if (chosen != null) {
                        lastServedPtsMs = chosen.key / 1000L
                    }
                    return chosen?.value
                }
            }
            try {
                Thread.sleep(2)
            } catch (_: InterruptedException) {
                return null
            }
        }
        return frameAt(timeMs)
    }

    fun release() {
        running = false
        thread.interrupt()
    }

    private fun decodeLoop() {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            extractor = MediaExtractor().apply { setDataSource(context, uri, null) }
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return
            extractor.selectTrack(track)

            val fmt = extractor.getTrackFormat(track)
            val rotation = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) fmt.getInteger(MediaFormat.KEY_ROTATION) else 0
            val w = fmt.getInteger(MediaFormat.KEY_WIDTH)
            val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
            if (rotation % 180 == 0) { fullWidth = w; fullHeight = h } else { fullWidth = h; fullHeight = w }

            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var seekTargetUs = -1L
            var lastPts = -1L

            while (running) {
                val req = requestedUs
                var oldest = -1L
                var newest = -1L
                synchronized(lock) {
                    val floor = frames.floorKey(req)
                    val it = frames.entries.iterator()
                    while (it.hasNext()) {
                        val e = it.next()
                        if (floor != null && e.key < floor && e.key < req - BEHIND_KEEP_US) {
                            pool.addLast(e.value); it.remove()
                        } else break
                    }
                    if (frames.isNotEmpty()) { oldest = frames.firstKey(); newest = frames.lastKey() }
                }

                val needSeek = seekTargetUs < 0 ||
                    (oldest >= 0 && req < oldest - BACK_SLACK_US) ||
                    (abs(req - seekTargetUs) > FAR_US && lastPts >= 0 && req > lastPts + FAR_US)

                if (needSeek) {
                    extractor.seekTo(req, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    codec.flush()
                    synchronized(lock) { frames.clear() }
                    seekTargetUs = req
                    lastPts = -1L
                    inputDone = false
                    outputDone = false
                    ended = false
                    oldest = -1L; newest = -1L
                }

                if ((newest >= 0 && newest > req + LOOKAHEAD_US) || outputDone) {
                    try { Thread.sleep(4) } catch (_: InterruptedException) { }
                    continue
                }

                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(0)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val oi = codec.dequeueOutputBuffer(info, 2_000)
                if (oi >= 0) {
                    val pts = info.presentationTimeUs
                    lastPts = pts
                    val slackUs = computeSkipSlackUs(isPlaying)
                    if (info.size > 0 && pts + slackUs >= req) {
                        val img = codec.getOutputImage(oi)
                        if (img != null) {
                            try {
                                val bmp = toBitmap(img, rotation)
                                synchronized(lock) { frames[pts] = bmp }
                                lastDecodedPtsMs = pts / 1000L
                                version++
                            } finally { img.close() }
                        }
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                        ended = true
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("VideoFrameSource", "decode failed for $uri", e)
        } finally {
            ended = true
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            try { extractor?.release() } catch (_: Exception) { }
            synchronized(lock) { frames.clear(); pool.clear() }
        }
    }

    private fun obtain(w: Int, h: Int): Bitmap {
        synchronized(lock) {
            val b = pool.removeFirstOrNull()
            if (b != null && b.width == w && b.height == h && b.isMutable) return b
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    private fun toBitmap(img: Image, rotation: Int): Bitmap {
        val crop = img.cropRect
        val cw = crop.width()
        val ch = crop.height()
        val effectiveMaxEdge = computeEffectiveMaxEdge(maxEdge, maxOf(cw, ch), isPlaying)
        val step = maxOf(1, (maxOf(cw, ch) + effectiveMaxEdge - 1) / effectiveMaxEdge)
        val sw = cw / step
        val sh = ch / step
        val ow = if (rotation % 180 == 0) sw else sh
        val oh = if (rotation % 180 == 0) sh else sw
        if (pixels.size < ow * oh) pixels = IntArray(ow * oh)

        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yB = yP.buffer; val uB = uP.buffer; val vB = vP.buffer
        val hd = (if (rotation % 180 == 0) ch else cw) >= 720

        for (j in 0 until sh) {
            val sy = crop.top + j * step
            val yRow = sy * yP.rowStride
            val uRow = (sy shr 1) * uP.rowStride
            val vRow = (sy shr 1) * vP.rowStride
            for (i in 0 until sw) {
                val sx = crop.left + i * step
                val y = (yB.get(yRow + sx * yP.pixelStride).toInt() and 0xFF) - 16
                val u = (uB.get(uRow + (sx shr 1) * uP.pixelStride).toInt() and 0xFF) - 128
                val v = (vB.get(vRow + (sx shr 1) * vP.pixelStride).toInt() and 0xFF) - 128
                val c = (if (y < 0) 0 else y) * 298
                val r: Int; val g: Int; val b: Int
                if (hd) {
                    r = (c + 459 * v + 128) shr 8
                    g = (c - 55 * u - 136 * v + 128) shr 8
                    b = (c + 541 * u + 128) shr 8
                } else {
                    r = (c + 409 * v + 128) shr 8
                    g = (c - 100 * u - 208 * v + 128) shr 8
                    b = (c + 516 * u + 128) shr 8
                }
                val argb = (0xFF shl 24) or
                    (r.coerceIn(0, 255) shl 16) or
                    (g.coerceIn(0, 255) shl 8) or
                    b.coerceIn(0, 255)
                val idx = when (rotation) {
                    90 -> i * ow + (ow - 1 - j)
                    180 -> (sh - 1 - j) * ow + (sw - 1 - i)
                    270 -> (sw - 1 - i) * ow + j
                    else -> j * ow + i
                }
                pixels[idx] = argb
            }
        }
        val out = obtain(ow, oh)
        out.setPixels(pixels, 0, ow, 0, 0, ow, oh)
        return out
    }

    companion object {
        internal const val LOOKAHEAD_US = 400_000L
        internal const val BEHIND_KEEP_US = 250_000L
        internal const val PAUSED_SKIP_SLACK_US = 200_000L
        internal const val PLAYBACK_SKIP_SLACK_US = 40_000L
        internal const val BACK_SLACK_US = 250_000L
        internal const val FAR_US = 1_000_000L
        internal const val PLAYBACK_HD_MAX_EDGE = 480

        internal fun computeSkipSlackUs(isPlaying: Boolean): Long {
            return if (isPlaying) PLAYBACK_SKIP_SLACK_US else PAUSED_SKIP_SLACK_US
        }

        internal fun computeEffectiveMaxEdge(baseMaxEdge: Int, sourceMaxDim: Int, isPlaying: Boolean): Int {
            return if (isPlaying && sourceMaxDim >= 1080) {
                minOf(baseMaxEdge, PLAYBACK_HD_MAX_EDGE)
            } else {
                baseMaxEdge
            }
        }
    }
}
