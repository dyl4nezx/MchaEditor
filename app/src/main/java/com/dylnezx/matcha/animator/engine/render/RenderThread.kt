package com.dylnezx.matcha.animator.engine.render

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

class RenderThread(
    private val context: Context,
    private val surfaceHolder: SurfaceHolder
) : Thread("Matcha-RenderThread") {

    data class RenderSyncSnapshot(
        val lastRenderMs: Float,
        val activeDecoders: Int,
        val videoPtsSummary: String
    )

    private data class VideoSlot(
        val layerId: String,
        val uri: String,
        val source: VideoFrameSource
    )

    @Volatile
    private var isRunning = true
    private var canvasWidth = 0
    private var canvasHeight = 0

    private var projWidth = 1080
    private var projHeight = 1920

    @Volatile
    private var projBackgroundColor: Int = 0xFF141416.toInt()

    @Volatile
    private var projBpm: Float = 120f

    @Volatile
    private var projBeatsEnabled: Boolean = false

    private val checkerLightPaint = Paint().apply { color = Color.rgb(204, 204, 204) }
    private val checkerDarkPaint = Paint().apply { color = Color.rgb(153, 153, 153) }

    @Volatile
    var layers: List<Layer> = emptyList()
        private set

    @Volatile
    private var leafMediaLayers: List<MediaLayer> = emptyList()

    private var layersVersion = 0

    var selectedLayerId: String? = null
        set(value) {
            if (field != value) {
                field = value
                dirty = true
            }
        }

    @Volatile
    var isPlaying: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                synchronized(videoSourceLock) {
                    videoSources.values.forEach { it.source.isPlaying = value }
                }
            }
        }

    @Volatile
    var currentTimeMs: Long = 0L
        set(value) {
            if (field != value) {
                field = value
                dirty = true
                if (kotlin.math.abs(value - lastDecoderSyncTimeMs) >= 150L) {
                    scheduleDecoderSync(value)
                }
            }
        }

    @Volatile
    var dirty = true

    @Volatile
    private var lastRenderElapsedMs: Float = 0f

    @Volatile
    private var lastDecoderSyncTimeMs: Long = Long.MIN_VALUE

    private val decoderSyncPending = AtomicBoolean(false)

    @Volatile
    private var renderLooper: Looper? = null

    companion object {
        private const val PREVIEW_MAX_EDGE = 1600
        internal const val MAX_ACTIVE_VIDEO_DECODERS = 4
        private const val VIDEO_PREWARM_BEFORE_MS = 1500L
        private const val VIDEO_KEEP_AFTER_MS = 1000L

        internal fun isLayerInDecoderWindow(layer: MediaLayer, timeMs: Long): Boolean {
            val start = layer.startTimeMs - VIDEO_PREWARM_BEFORE_MS
            val end = layer.startTimeMs + layer.durationMs + VIDEO_KEEP_AFTER_MS
            return timeMs in start..end
        }
    }

    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()
    private val imageFullSizes = ConcurrentHashMap<String, Pair<Int, Int>>()
    private val videoFullSizes = ConcurrentHashMap<String, Pair<Int, Int>>()
    private val knownVideoUris = ConcurrentHashMap.newKeySet<String>()
    private val videoSourceLock = Any()
    private val videoSources = LinkedHashMap<String, VideoSlot>(16, 0.75f, true)
    private data class CachedPreviewFlowFrame(val uri: String, val timeMs: Long, val bitmap: Bitmap)
    private val opticalFlowPreviewCache = ConcurrentHashMap<String, CachedPreviewFlowFrame>()
    private val loader = Executors.newSingleThreadExecutor()

    fun setRunning(running: Boolean) {
        isRunning = running
        if (!running) {
            renderLooper?.quitSafely()
            interrupt()
            synchronized(videoSourceLock) {
                videoSources.values.forEach { it.source.release() }
                videoSources.clear()
            }
            opticalFlowPreviewCache.values.forEach { cached ->
                try {
                    if (!cached.bitmap.isRecycled) cached.bitmap.recycle()
                } catch (_: Exception) {}
            }
            opticalFlowPreviewCache.clear()
            bitmapCache.clear()
            imageFullSizes.clear()
            videoFullSizes.clear()
            knownVideoUris.clear()
            EffectInstanceCache.clearScope("preview")
            GpuEffectChain.release()
            loader.shutdownNow()
        }
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        canvasWidth = width
        canvasHeight = height
        dirty = true
    }

    fun setProjectDimensions(width: Int, height: Int) {
        projWidth = width
        projHeight = height
        dirty = true
    }

    fun setProjectBackgroundColor(color: Int) {
        if (projBackgroundColor != color) {
            projBackgroundColor = color
            dirty = true
        }
    }

    fun setProjectBpm(bpm: Float) {
        if (projBpm != bpm) {
            projBpm = bpm
            dirty = true
        }
    }

    fun setBeatsEnabled(enabled: Boolean) {
        if (projBeatsEnabled != enabled) {
            projBeatsEnabled = enabled
            dirty = true
        }
    }

    fun setLayers(newLayers: List<Layer>) {
        if (layers !== newLayers) {
            layers = newLayers
            leafMediaLayers = newLayers.flattenLeafLayers().filterIsInstance<MediaLayer>()
            layersVersion++
            dirty = true
            if (!loader.isShutdown) {
                loader.execute { preload(newLayers) }
            }
        }
    }

    private fun scheduleDecoderSync(timeMs: Long) {
        if (loader.isShutdown || !isRunning) return
        if (decoderSyncPending.compareAndSet(false, true)) {
            try {
                loader.execute {
                    decoderSyncPending.set(false)
                    if (isRunning) {
                        syncVideoDecoders(currentTimeMs)
                    }
                }
            } catch (_: Exception) {
                decoderSyncPending.set(false)
            }
        }
    }

    private fun probeMediaMetadata(layer: MediaLayer) {
        if (layer.uri.isBlank()) return
        if (bitmapCache.containsKey(layer.uri) || knownVideoUris.contains(layer.uri)) return
        try {
            val uri = Uri.parse(layer.uri)
            var loadedBitmap: Bitmap? = null
            var originalSize: Pair<Int, Int>? = null
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    originalSize = opts.outWidth to opts.outHeight
                    val maxEdge = maxOf(opts.outWidth, opts.outHeight)
                    var sampleSize = 1
                    while (maxEdge / sampleSize > PREVIEW_MAX_EDGE) {
                        sampleSize *= 2
                    }
                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        loadedBitmap = BitmapFactory.decodeStream(stream, null, decodeOpts)
                    }
                }
            } catch (_: Exception) {
                // Not an image stream, video source
            }

            val finalBitmap = loadedBitmap
            if (finalBitmap != null) {
                bitmapCache[layer.uri] = finalBitmap
                if (originalSize != null) {
                    imageFullSizes[layer.uri] = originalSize
                }
            } else {
                knownVideoUris.add(layer.uri)
                // Probe dimensions lazily via MediaMetadataRetriever without spawning a codec
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (w > 0 && h > 0) {
                        videoFullSizes[layer.uri] = if (rot % 180 == 0) w to h else h to w
                    }
                } catch (_: Exception) {
                } finally {
                    try {
                        retriever.release()
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("RenderThread", "Failed to probe media: ${layer.uri}", e)
        }
    }

    private fun preload(newLayers: List<Layer>) {
        val leafLayers = newLayers.flattenLeafLayers()
        leafLayers.filterIsInstance<MediaLayer>().forEach { layer ->
            probeMediaMetadata(layer)
        }
        leafLayers.filterIsInstance<Model3DLayer>().forEach { layer ->
            com.dylnezx.matcha.animator.engine.model3d.ObjMeshCache.getMesh(context, layer.objUri)
            if (!layer.textureUri.isNullOrBlank()) {
                com.dylnezx.matcha.animator.engine.model3d.Texture3DCache.getTexturePixels(context, layer.textureUri)
            }
            layer.partTextures.values.forEach { partTexUri ->
                com.dylnezx.matcha.animator.engine.model3d.Texture3DCache.getTexturePixels(context, partTexUri)
            }
        }
        syncVideoDecoders(currentTimeMs)
    }

    private fun syncVideoDecoders(timeMs: Long) {
        if (!isRunning) return
        lastDecoderSyncTimeMs = timeMs
        val mediaLayers = leafMediaLayers
        val activeLayerById = mediaLayers.associateBy { it.id }

        val toCreate = mutableListOf<MediaLayer>()
        mediaLayers.forEach { layer ->
            if (layer.uri.isNotBlank() && !bitmapCache.containsKey(layer.uri) && isLayerInDecoderWindow(layer, timeMs)) {
                toCreate.add(layer)
            }
        }
        // Sort so layers visible RIGHT NOW take priority over pre-warmed neighbors
        toCreate.sortByDescending { timeMs in it.startTimeMs..(it.startTimeMs + it.durationMs) }

        val evictedSources = mutableListOf<VideoFrameSource>()
        synchronized(videoSourceLock) {
            // Release decoders for deleted layers, URI changes, or far layers
            val it = videoSources.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                val layer = activeLayerById[entry.key]
                val keep = layer != null &&
                    layer.uri == entry.value.uri &&
                    !bitmapCache.containsKey(layer.uri) &&
                    isLayerInDecoderWindow(layer, timeMs)
                if (!keep) {
                    evictedSources.add(entry.value.source)
                    it.remove()
                }
            }

            // Lazily instantiate decoders for layers within the window up to cap
            for (layer in toCreate) {
                val existing = videoSources[layer.id]
                if (existing != null && existing.uri == layer.uri) {
                    existing.source.isPlaying = isPlaying
                    continue
                }
                while (videoSources.size >= MAX_ACTIVE_VIDEO_DECODERS) {
                    // Evict LRU entry, preferring one not currently visible at timeMs
                    val victimKey = videoSources.entries.firstOrNull { (id, _) ->
                        val l = activeLayerById[id]
                        l == null || timeMs !in l.startTimeMs..(l.startTimeMs + l.durationMs)
                    }?.key ?: videoSources.entries.firstOrNull()?.key
                    if (victimKey != null) {
                        videoSources.remove(victimKey)?.let { evictedSources.add(it.source) }
                    } else {
                        break
                    }
                }
                if (videoSources.size < MAX_ACTIVE_VIDEO_DECODERS) {
                    val src = VideoFrameSource(context, Uri.parse(layer.uri)).apply {
                        isPlaying = this@RenderThread.isPlaying
                        primeTime(layer.effectiveSourceTimeMs(timeMs))
                    }
                    videoSources[layer.id] = VideoSlot(layer.id, layer.uri, src)
                }
            }
        }
        evictedSources.forEach { it.release() }
        if (evictedSources.isNotEmpty() || toCreate.isNotEmpty()) {
            dirty = true
        }
    }

    /**
     * Two-phase playback start support: ensures active video decoders exist and have decoded
     * their initial frame at [timeMs] before audio & clock go live.
     */
    fun prepareAt(timeMs: Long, timeoutMs: Long = 2000L) {
        if (!isRunning) return
        currentTimeMs = timeMs
        leafMediaLayers.forEach { probeMediaMetadata(it) }
        syncVideoDecoders(timeMs)

        val activeVideoSlots = mutableListOf<Pair<MediaLayer, VideoFrameSource>>()
        synchronized(videoSourceLock) {
            leafMediaLayers.forEach { layer ->
                if (timeMs in layer.startTimeMs..(layer.startTimeMs + layer.durationMs) && !bitmapCache.containsKey(layer.uri)) {
                    videoSources[layer.id]?.let { slot ->
                        slot.source.isPlaying = true
                        activeVideoSlots.add(layer to slot.source)
                    }
                }
            }
        }
        if (activeVideoSlots.isNotEmpty()) {
            val threads = activeVideoSlots.map { (layer, src) ->
                val targetSourceMs = layer.effectiveSourceTimeMs(timeMs)
                Thread {
                    src.prepareAt(targetSourceMs, timeoutMs)
                }.apply { start() }
            }
            threads.forEach {
                try {
                    it.join(timeoutMs + 100L)
                } catch (_: InterruptedException) {
                }
            }
        }
        dirty = true
    }

    private fun getVideoFrameForLayer(layerId: String, uri: String, timeOffsetMs: Long): Bitmap? {
        val slot = synchronized(videoSourceLock) {
            videoSources[layerId]?.takeIf { it.uri == uri }
        }
        if (slot != null) {
            if (!isPlaying) {
                val layer = leafMediaLayers.firstOrNull { it.id == layerId }
                if (layer != null && com.dylnezx.matcha.animator.engine.export.OpticalFlowInterpolator.shouldUseOpticalFlowForLayer(layer)) {
                    val cached = opticalFlowPreviewCache[layerId]
                    if (cached != null && cached.uri == uri && cached.timeMs == timeOffsetMs && !cached.bitmap.isRecycled) {
                        return cached.bitmap
                    }
                    val bracket = slot.source.frameBracket(timeOffsetMs)
                    if (bracket != null) {
                        val interpolated = try {
                            com.dylnezx.matcha.animator.engine.export.OpticalFlowInterpolator.interpolate(
                                bracket.prev,
                                bracket.next,
                                bracket.ratio
                            )
                        } finally {
                            bracket.prev.recycle()
                            bracket.next.recycle()
                        }
                        val prevCached = opticalFlowPreviewCache.put(
                            layerId,
                            CachedPreviewFlowFrame(uri, timeOffsetMs, interpolated)
                        )
                        if (prevCached != null && prevCached.bitmap !== interpolated && !prevCached.bitmap.isRecycled) {
                            prevCached.bitmap.recycle()
                        }
                        return interpolated
                    }
                } else {
                    opticalFlowPreviewCache.remove(layerId)?.let { prev ->
                        try {
                            if (!prev.bitmap.isRecycled) prev.bitmap.recycle()
                        } catch (_: Exception) {}
                    }
                }
            }
            return slot.source.frameAt(timeOffsetMs)
        }
        // Fallback: if layer entered quickly before async sync ran, trigger sync now
        scheduleDecoderSync(currentTimeMs)
        return null
    }

    private fun mediaFullSizeForLayer(layerId: String, uri: String): Pair<Int, Int>? {
        imageFullSizes[uri]?.let { return it }
        val slot = synchronized(videoSourceLock) { videoSources[layerId] }
        if (slot != null && slot.source.fullWidth > 0) {
            return slot.source.fullWidth to slot.source.fullHeight
        }
        return videoFullSizes[uri]
    }

    private fun mediaFullSize(uri: String): Pair<Int, Int>? {
        imageFullSizes[uri]?.let { return it }
        videoFullSizes[uri]?.let { return it }
        synchronized(videoSourceLock) {
            videoSources.values.firstOrNull { it.uri == uri && it.source.fullWidth > 0 }?.let {
                return it.source.fullWidth to it.source.fullHeight
            }
        }
        return null
    }

    fun getSyncSnapshot(): RenderSyncSnapshot {
        return synchronized(videoSourceLock) {
            val summary = if (videoSources.isEmpty()) {
                "none"
            } else {
                videoSources.values.joinToString(",") { slot ->
                    "${slot.layerId.takeLast(4)}:${slot.source.lastServedPtsMs}ms"
                }
            }
            RenderSyncSnapshot(
                lastRenderMs = lastRenderElapsedMs,
                activeDecoders = videoSources.size,
                videoPtsSummary = summary
            )
        }
    }

    private var lastDrawnTime = Long.MIN_VALUE
    private var lastDrawnLayersVer = -1
    private var lastDrawnVideoVer = -1
    private var lastDrawnAnalysisVer = -1
    private var lastDrawnBgColor = Int.MIN_VALUE
    private var useHwCanvas = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    private fun drawIfNeeded() {
        val t = currentTimeMs
        val bgColor = projBackgroundColor
        val analysisVer = AudioAnalysisCache.analysisVersion.get()
        val videoVer = synchronized(videoSourceLock) {
            var sum = 0
            for (slot in videoSources.values) {
                sum += slot.source.version
            }
            sum
        }
        if (!dirty && t == lastDrawnTime && layersVersion == lastDrawnLayersVer && videoVer == lastDrawnVideoVer && analysisVer == lastDrawnAnalysisVer && bgColor == lastDrawnBgColor) {
            return
        }
        dirty = false
        lastDrawnTime = t
        lastDrawnLayersVer = layersVersion
        lastDrawnVideoVer = videoVer
        lastDrawnAnalysisVer = analysisVer
        lastDrawnBgColor = bgColor

        var canvas: Canvas? = null
        try {
            canvas = try {
                if (useHwCanvas) surfaceHolder.lockHardwareCanvas() else surfaceHolder.lockCanvas()
            } catch (e: Exception) {
                useHwCanvas = false
                surfaceHolder.lockCanvas()
            }

            if (canvas != null && canvasWidth > 0 && canvasHeight > 0) {
                val scaleX = canvasWidth.toFloat() / projWidth
                val scaleY = canvasHeight.toFloat() / projHeight
                val projRatio = projWidth.toFloat() / projHeight.coerceAtLeast(1)
                val surfaceRatio = canvasWidth.toFloat() / canvasHeight.coerceAtLeast(1)
                val matchesAspect = kotlin.math.abs(surfaceRatio - projRatio) / projRatio < 0.02f

                canvas.save()
                if (matchesAspect) {
                    canvas.scale(scaleX, scaleY)
                } else {
                    canvas.drawColor(Color.BLACK)
                    val scale = minOf(scaleX, scaleY)
                    val scaledW = projWidth * scale
                    val scaledH = projHeight * scale
                    val dx = (canvasWidth - scaledW) / 2f
                    val dy = (canvasHeight - scaledH) / 2f
                    canvas.translate(dx, dy)
                    canvas.scale(scale, scale)
                }

                if (Color.alpha(bgColor) < 255) {
                    val cell = (minOf(projWidth, projHeight) / 24f).coerceIn(16f, 48f)
                    val cols = kotlin.math.ceil(projWidth / cell).toInt()
                    val rows = kotlin.math.ceil(projHeight / cell).toInt()
                    for (r in 0 until rows) {
                        val top = r * cell
                        val bottom = minOf((r + 1) * cell, projHeight.toFloat())
                        for (c in 0 until cols) {
                            val left = c * cell
                            val right = minOf((c + 1) * cell, projWidth.toFloat())
                            canvas.drawRect(
                                left, top, right, bottom,
                                if ((r + c) % 2 == 0) checkerLightPaint else checkerDarkPaint
                            )
                        }
                    }
                }

                val renderStartNs = System.nanoTime()
                FrameRenderer.renderFrame(
                    canvas = canvas,
                    layers = layers,
                    curTimeMs = t,
                    projWidth = projWidth,
                    projHeight = projHeight,
                    bitmapCache = bitmapCache,
                    videoFrameProvider = null,
                    videoFullSizeProvider = { uri -> mediaFullSize(uri) },
                    selectedLayerId = selectedLayerId,
                    isExport = false,
                    videoLayerFrameProvider = { layerId, uri, timeMs -> getVideoFrameForLayer(layerId, uri, timeMs) },
                    videoLayerFullSizeProvider = { layerId, uri -> mediaFullSizeForLayer(layerId, uri) },
                    backgroundColor = bgColor,
                    projectBpm = projBpm,
                    beatsEnabled = projBeatsEnabled
                )
                val renderElapsedMs = (System.nanoTime() - renderStartNs) / 1_000_000f
                lastRenderElapsedMs = renderElapsedMs
                if (renderElapsedMs > 16f) {
                    Log.w("MatchaPerf", "Preview frame took ${"%.1f".format(renderElapsedMs)} ms (>16ms budget)")
                }

                canvas.restore()
            }
        } catch (_: Exception) {
            // Surface may be destroying
        } finally {
            if (canvas != null) {
                try {
                    surfaceHolder.unlockCanvasAndPost(canvas)
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun run() {
        val startedChoreographer = try {
            Looper.prepare()
            val myLooper = Looper.myLooper()
            renderLooper = myLooper
            val choreographer = Choreographer.getInstance()
            val callback = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (!isRunning) {
                        myLooper?.quitSafely()
                        return
                    }
                    drawIfNeeded()
                    if (isRunning) {
                        choreographer.postFrameCallback(this)
                    } else {
                        myLooper?.quitSafely()
                    }
                }
            }
            choreographer.postFrameCallback(callback)
            Looper.loop()
            true
        } catch (_: Throwable) {
            false
        }

        if (!startedChoreographer) {
            val frameNs = 16_666_667L
            var next = System.nanoTime()
            while (isRunning) {
                drawIfNeeded()
                next += frameNs
                val waitNs = next - System.nanoTime()
                if (waitNs > 0L) {
                    LockSupport.parkNanos(waitNs)
                } else {
                    next = System.nanoTime()
                }
            }
        }
    }

    fun getLayerHalfBounds(layer: Layer): Pair<Float, Float> {
        if (layer is MediaLayer) {
            val full = mediaFullSizeForLayer(layer.id, layer.uri)
            if (full != null) {
                return (full.first / 2f) to (full.second / 2f)
            }
        }
        return FrameRenderer.getLayerHalfBounds(layer, context, bitmapCache)
    }
}
