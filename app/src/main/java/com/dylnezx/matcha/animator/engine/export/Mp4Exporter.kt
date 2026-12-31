package com.dylnezx.matcha.animator.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.computeSceneDurationMs
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.engine.audio.AcidWavParser
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.engine.audio.AudioDspProcessor
import com.dylnezx.matcha.animator.engine.audio.AudioTimeStretcher
import com.dylnezx.matcha.animator.engine.audio.DecodedAudio
import com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer
import com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import com.dylnezx.matcha.animator.engine.render.VideoFrameSource
import com.dylnezx.matcha.animator.ui.editor.export.InterpolationMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class Mp4Exporter(private val context: Context) {

    private data class RenderedFrame(
        val index: Int,
        val bitmap: Bitmap?,
        val isEndOfStream: Boolean = false
    )

    private fun blendFramesInto(
        target: Bitmap,
        frameA: Bitmap,
        frameB: Bitmap,
        t: Float,
        backgroundColor: Int = android.graphics.Color.BLACK
    ) {
        val canvas = android.graphics.Canvas(target)
        canvas.drawColor(backgroundColor)
        val paintA = android.graphics.Paint().apply { alpha = ((1f - t) * 255).toInt().coerceIn(0, 255) }
        val paintB = android.graphics.Paint().apply { alpha = (t * 255).toInt().coerceIn(0, 255) }
        canvas.drawBitmap(frameA, 0f, 0f, paintA)
        canvas.drawBitmap(frameB, 0f, 0f, paintB)
    }

    fun export(
        project: Project,
        targetWidth: Int,
        targetHeight: Int,
        interpolationMode: InterpolationMode,
        outputUri: Uri,
        onProgress: (Float) -> Unit,
        onComplete: () -> Unit,
        onError: (Exception) -> Unit,
        targetFps: Int = project.fps,
        bitsPerPixel: Float = 0.10f,
        codec: String = "avc",
        videoBitrateBps: Int? = null,
        audioBitrateBps: Int = 192_000,
        isCancelled: () -> Boolean = { false }
    ) {
        Thread({
            try {
                exportSync(
                    project = project,
                    targetWidth = targetWidth,
                    targetHeight = targetHeight,
                    interpolationMode = interpolationMode,
                    outputUri = outputUri,
                    onProgress = onProgress,
                    targetFps = targetFps,
                    bitsPerPixel = bitsPerPixel,
                    codec = codec,
                    videoBitrateBps = videoBitrateBps,
                    audioBitrateBps = audioBitrateBps,
                    isCancelled = isCancelled
                )
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("Mp4Exporter", "Export failed", e)
                }
                onError(e)
            }
        }, "matcha-mp4-exporter").start()
    }

    internal fun exportSync(
        project: Project,
        targetWidth: Int,
        targetHeight: Int,
        interpolationMode: InterpolationMode,
        outputUri: Uri,
        onProgress: (Float) -> Unit,
        targetFps: Int = project.fps,
        bitsPerPixel: Float = 0.10f,
        codec: String = "avc",
        videoBitrateBps: Int? = null,
        audioBitrateBps: Int = 192_000,
        isCancelled: () -> Boolean = { false }
    ) {
        var pfd: android.os.ParcelFileDescriptor? = null
        var muxer: MediaMuxer? = null
        var videoEncoder: MediaCodec? = null
        var audioEncoder: MediaCodec? = null
        var muxerStarted = false
        val videoSources = mutableMapOf<String, VideoFrameSource>()
        val remapRetrievers = mutableMapOf<String, MediaMetadataRetriever>()
        val remapVideoSizes = mutableMapOf<String, Pair<Int, Int>>()
        val remapFrameCache = object : LinkedHashMap<String, Bitmap>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
                if (size > 24) {
                    try { eldest?.value?.recycle() } catch (_: Exception) {}
                    return true
                }
                return false
            }
        }
        val bitmapCache = mutableMapOf<String, Bitmap>()
        val renderCancelled = AtomicBoolean(false)
        val renderError = AtomicReference<Throwable?>(null)
        var renderThread: Thread? = null
        val bitmapPool = ArrayBlockingQueue<Bitmap>(4)
        val renderedQueue = ArrayBlockingQueue<RenderedFrame>(2)

        try {
            FrameRenderer.setContext(context)
            pfd = if (outputUri.scheme == "file" && !outputUri.path.isNullOrBlank()) {
                android.os.ParcelFileDescriptor.open(
                    File(outputUri.path!!),
                    android.os.ParcelFileDescriptor.MODE_READ_WRITE or
                        android.os.ParcelFileDescriptor.MODE_CREATE or
                        android.os.ParcelFileDescriptor.MODE_TRUNCATE
                )
            } else {
                context.contentResolver.openFileDescriptor(outputUri, "rw")
            } ?: throw IllegalStateException("Could not open output URI")

            muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val scene = project.scenes.firstOrNull()
            val layers = scene?.layers ?: emptyList()
            val durationMs = if (layers.isNotEmpty()) {
                computeSceneDurationMs(layers)
            } else {
                scene?.durationMs ?: 5000L
            }
            val exportFps = targetFps.coerceIn(12, 120)
            val totalFrames = ((durationMs * exportFps) / 1000).toInt().coerceAtLeast(1)
            val frameDurationUs = 1_000_000L / exportFps

            // Ensure even requested output dimensions, then select the best encoder (exact size first, aligned fallback if required)
            val requestedWidth = (targetWidth and 1.inv()).coerceAtLeast(2)
            val requestedHeight = (targetHeight and 1.inv()).coerceAtLeast(2)

            val configured = configureBestVideoEncoder(
                requestedCodec = codec,
                requestedWidth = requestedWidth,
                requestedHeight = requestedHeight,
                exportFps = exportFps,
                videoBitrateBps = videoBitrateBps,
                bitsPerPixel = bitsPerPixel
            )
            val encoder = configured.encoder
            videoEncoder = encoder
            val encWidth = configured.width
            val encHeight = configured.height
            val configuredColorFormat = configured.colorFormat
            val inputFormat = runCatching { encoder.inputFormat }.getOrNull()
            val inputStride = runCatching { inputFormat?.getInteger(MediaFormat.KEY_STRIDE) }.getOrNull()
                ?.takeIf { it > 0 } ?: encWidth
            val inputSliceHeight = runCatching { inputFormat?.getInteger(MediaFormat.KEY_SLICE_HEIGHT) }.getOrNull()
                ?.takeIf { it > 0 } ?: encHeight
            if (encWidth != requestedWidth || encHeight != requestedHeight) {
                Log.i("Mp4Exporter", "Aligned export resolution from ${requestedWidth}x$requestedHeight to ${encWidth}x$encHeight for encoder ${configured.codecName}")
            }

            // Configure Audio Encoder (AAC-LC 48kHz Stereo at requested bitrate)
            val sampleRate = 48000
            val channelCount = 2
            val clampedAudioBitrate = audioBitrateBps.coerceIn(64_000, 320_000)
            val audioFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, clampedAudioBitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val aEnc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            audioEncoder = aEnc
            aEnc.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aEnc.start()

                // Pre-cache images and sequential VideoFrameSources for video layers
                val leafLayers = layers.flattenLeafLayers()
                val timeRemapLayerIds = leafLayers
                    .filterIsInstance<MediaLayer>()
                    .filter { it.timeRemapMs.isNotEmpty() && it.timeRemapFrameMs > 0L }
                    .map { it.id }
                    .toSet()
                val sequentialVideoUris = leafLayers
                    .filterIsInstance<MediaLayer>()
                    .filter { it.id !in timeRemapLayerIds && it.uri.isNotBlank() }
                    .map { it.uri }
                    .toSet()
                val videoMaxEdge = maxOf(project.width, project.height).coerceAtLeast(maxOf(encWidth, encHeight))
                leafLayers.filterIsInstance<MediaLayer>().forEach { layer ->
                    if (layer.uri.isBlank()) return@forEach
                    try {
                        val uri = Uri.parse(layer.uri)
                        if (layer.id in timeRemapLayerIds) {
                            if (!remapRetrievers.containsKey(layer.uri)) {
                                val retriever = MediaMetadataRetriever()
                                if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                                    retriever.setDataSource(uri.path)
                                } else {
                                    retriever.setDataSource(context, uri)
                                }
                                remapRetrievers[layer.uri] = retriever
                                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                                if (rawW > 0 && rawH > 0) {
                                    remapVideoSizes[layer.uri] = if (rot == 90 || rot == 270) rawH to rawW else rawW to rawH
                                }
                            }
                            return@forEach
                        }
                        var loaded: Bitmap? = null
                        try {
                            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                                loaded = BitmapFactory.decodeStream(inputStream)
                            }
                        } catch (_: Exception) {
                            // Video or non-image format
                        }
                        if (loaded != null) {
                            bitmapCache[layer.uri] = loaded!!
                        } else if (layer.uri in sequentialVideoUris && !videoSources.containsKey(layer.uri)) {
                            videoSources[layer.uri] = VideoFrameSource(
                                context = context,
                                uri = uri,
                                maxEdge = videoMaxEdge
                            )
                        }
                    } catch (e: Exception) {
                        Log.e("Mp4Exporter", "Failed to load media: ${layer.uri}", e)
                    }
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
                AudioAnalysisCache.ensureAllWaveformSourcesAnalyzed(context, layers)

                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")

                // Build Mixed Master Audio PCM (48kHz Stereo 16-bit with headroom limiting)
                val masterAudioPcm = AudioExportMixer.buildMasterAudioMix(
                    context = context,
                    layers = leafLayers,
                    sceneDurationMs = durationMs,
                    targetSampleRate = sampleRate,
                    projectBpm = project.bpm,
                    beatsEnabled = project.beatsAndMeasuresEnabled
                )

                val audioBufferInfo = MediaCodec.BufferInfo()
                val videoBufferInfo = MediaCodec.BufferInfo()

                data class PendingSample(
                    val isVideo: Boolean,
                    val buffer: ByteBuffer,
                    val info: MediaCodec.BufferInfo
                )
                val pendingSamples = mutableListOf<PendingSample>()

                var videoTrackIndex = -1
                var audioTrackIndex = -1

                var videoFrameIndex = 0
                var videoInputEOS = false
                var videoOutputEOS = false

                var audioPcmByteOffset = 0
                val audioPcmTotalBytes = masterAudioPcm.size * 2
                val audioByteBuffer = ByteBuffer.allocate(audioPcmTotalBytes).order(ByteOrder.nativeOrder())
                audioByteBuffer.asShortBuffer().put(masterAudioPcm)
                val audioPcmBytes = audioByteBuffer.array()
                var audioInputEOS = false
                var audioOutputEOS = false

                // Stage 1 (Render Thread) -> Stage 2 (YUV Convert + MediaCodec Encode) Pipeline
                val poolSize = if (encWidth.toLong() * encHeight >= 2560L * 1440L) 2 else 3
                repeat(poolSize) {
                    bitmapPool.put(Bitmap.createBitmap(encWidth, encHeight, Bitmap.Config.ARGB_8888))
                }

                val opticalFlowLayerIds = leafLayers
                    .filter { OpticalFlowInterpolator.shouldUseOpticalFlowForLayer(it) }
                    .map { it.id }
                    .toSet()
                data class CachedFlowFrame(val uri: String, val timeMs: Long, val bitmap: Bitmap)
                val opticalFlowFrameCache = mutableMapOf<String, CachedFlowFrame>()

                val videoProvider: (String, Long) -> Bitmap? = { uri, ms ->
                    videoSources[uri]?.frameAtBlocking(ms)
                }
                val remapBucketMs = (1000L / exportFps).coerceAtLeast(16L)
                val videoLayerProvider: ((String, String, Long) -> Bitmap?)? =
                    if (timeRemapLayerIds.isNotEmpty() || (opticalFlowLayerIds.isNotEmpty() && interpolationMode != InterpolationMode.OPTICAL_FLOW)) {
                        { layerId, uri, ms ->
                            if (layerId in timeRemapLayerIds) {
                                val retriever = remapRetrievers[uri]
                                if (retriever == null) {
                                    null
                                } else {
                                    val bucketMs = (ms.coerceAtLeast(0L) / remapBucketMs) * remapBucketMs
                                    val cacheKey = "$uri@$bucketMs"
                                    val hit = remapFrameCache[cacheKey]
                                    if (hit != null && !hit.isRecycled) {
                                        hit
                                    } else {
                                        val raw = try {
                                            retriever.getFrameAtTime(bucketMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                                                ?: retriever.getFrameAtTime(bucketMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                        } catch (_: Exception) {
                                            null
                                        }
                                        if (raw != null) {
                                            val maxDim = maxOf(raw.width, raw.height)
                                            val finalBmp = if (maxDim > videoMaxEdge && videoMaxEdge > 0) {
                                                val scale = videoMaxEdge.toFloat() / maxDim.toFloat()
                                                val scaled = Bitmap.createScaledBitmap(
                                                    raw,
                                                    (raw.width * scale).toInt().coerceAtLeast(2),
                                                    (raw.height * scale).toInt().coerceAtLeast(2),
                                                    true
                                                )
                                                if (scaled !== raw) raw.recycle()
                                                scaled
                                            } else {
                                                raw
                                            }
                                            remapFrameCache[cacheKey] = finalBmp
                                            finalBmp
                                        } else {
                                            null
                                        }
                                    }
                                }
                            } else {
                                val source = videoSources[uri]
                                if (source == null) {
                                    null
                                } else if (!opticalFlowLayerIds.contains(layerId)) {
                                    source.frameAtBlocking(ms)
                                } else {
                                    val cached = opticalFlowFrameCache[layerId]
                                    if (cached != null && cached.uri == uri && cached.timeMs == ms && !cached.bitmap.isRecycled) {
                                        cached.bitmap
                                    } else {
                                        val bracket = source.frameBracketBlocking(ms)
                                        if (bracket != null) {
                                            val interpolated = try {
                                                OpticalFlowInterpolator.interpolate(bracket.prev, bracket.next, bracket.ratio)
                                            } finally {
                                                bracket.prev.recycle()
                                                bracket.next.recycle()
                                            }
                                            val prevCached = opticalFlowFrameCache.put(layerId, CachedFlowFrame(uri, ms, interpolated))
                                            if (prevCached != null && prevCached.bitmap !== interpolated && !prevCached.bitmap.isRecycled) {
                                                prevCached.bitmap.recycle()
                                            }
                                            interpolated
                                        } else {
                                            source.frameAtBlocking(ms)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        null
                    }
                val videoSizeProvider: (String) -> Pair<Int, Int>? = { uri ->
                    remapVideoSizes[uri] ?: videoSources[uri]?.let { src ->
                        if (src.fullWidth > 0 && src.fullHeight > 0) src.fullWidth to src.fullHeight else null
                    }
                }

                val opaqueBg = if (android.graphics.Color.alpha(project.backgroundColor) == 255) {
                    project.backgroundColor
                } else {
                    android.graphics.Color.BLACK
                }

                renderThread = Thread({
                    var frameA: Bitmap? = null
                    var frameB: Bitmap? = null
                    try {
                        if (interpolationMode != InterpolationMode.OFF) {
                            frameA = Bitmap.createBitmap(encWidth, encHeight, Bitmap.Config.ARGB_8888)
                            frameB = Bitmap.createBitmap(encWidth, encHeight, Bitmap.Config.ARGB_8888)
                        }
                        for (idx in 0 until totalFrames) {
                            if (renderCancelled.get() || isCancelled()) break
                            val bmp = bitmapPool.take()
                            if (renderCancelled.get() || isCancelled()) {
                                bitmapPool.offer(bmp)
                                break
                            }
                            val curTimeMs = (idx * 1000L) / exportFps
                            if (interpolationMode != InterpolationMode.OFF) {
                                val frameDurationMs = (1000L / exportFps).coerceAtLeast(1L)
                                val frameBTimeMs = curTimeMs + frameDurationMs / 2L

                                val fA = frameA!!
                                val fB = frameB!!
                                fA.eraseColor(opaqueBg)
                                renderScaledScene(
                                    target = android.graphics.Canvas(fA),
                                    layers = layers,
                                    curTimeMs = curTimeMs,
                                    projectWidth = project.width,
                                    projectHeight = project.height,
                                    targetWidth = encWidth,
                                    targetHeight = encHeight,
                                    bitmapCache = bitmapCache,
                                    videoFrameProvider = videoProvider,
                                    videoLayerFrameProvider = videoLayerProvider,
                                    videoFullSizeProvider = videoSizeProvider,
                                    backgroundColor = project.backgroundColor,
                                    projectBpm = project.bpm,
                                    beatsEnabled = project.beatsAndMeasuresEnabled
                                )

                                fB.eraseColor(opaqueBg)
                                renderScaledScene(
                                    target = android.graphics.Canvas(fB),
                                    layers = layers,
                                    curTimeMs = frameBTimeMs,
                                    projectWidth = project.width,
                                    projectHeight = project.height,
                                    targetWidth = encWidth,
                                    targetHeight = encHeight,
                                    bitmapCache = bitmapCache,
                                    videoFrameProvider = videoProvider,
                                    videoLayerFrameProvider = videoLayerProvider,
                                    videoFullSizeProvider = videoSizeProvider,
                                    backgroundColor = project.backgroundColor,
                                    projectBpm = project.bpm,
                                    beatsEnabled = project.beatsAndMeasuresEnabled
                                )

                                if (interpolationMode == InterpolationMode.OPTICAL_FLOW) {
                                    val interpolated = OpticalFlowInterpolator.interpolate(fA, fB, 0.5f)
                                    bmp.eraseColor(opaqueBg)
                                    android.graphics.Canvas(bmp).drawBitmap(interpolated, 0f, 0f, null)
                                    interpolated.recycle()
                                } else {
                                    blendFramesInto(bmp, fA, fB, 0.5f, opaqueBg)
                                }
                            } else {
                                bmp.eraseColor(opaqueBg)
                                renderScaledScene(
                                    target = android.graphics.Canvas(bmp),
                                    layers = layers,
                                    curTimeMs = curTimeMs,
                                    projectWidth = project.width,
                                    projectHeight = project.height,
                                    targetWidth = encWidth,
                                    targetHeight = encHeight,
                                    bitmapCache = bitmapCache,
                                    videoFrameProvider = videoProvider,
                                    videoLayerFrameProvider = videoLayerProvider,
                                    videoFullSizeProvider = videoSizeProvider,
                                    backgroundColor = project.backgroundColor,
                                    projectBpm = project.bpm,
                                    beatsEnabled = project.beatsAndMeasuresEnabled
                                )
                            }
                            renderedQueue.put(RenderedFrame(idx, bmp, isEndOfStream = false))
                        }
                        if (!renderCancelled.get()) {
                            renderedQueue.put(RenderedFrame(totalFrames, null, isEndOfStream = true))
                        }
                    } catch (t: Throwable) {
                        if (!renderCancelled.get()) {
                            renderError.compareAndSet(null, t)
                            renderedQueue.offer(RenderedFrame(-1, null, isEndOfStream = true))
                        }
                    } finally {
                        try { frameA?.recycle() } catch (_: Exception) {}
                        try { frameB?.recycle() } catch (_: Exception) {}
                        opticalFlowFrameCache.values.forEach { cached ->
                            try {
                                if (!cached.bitmap.isRecycled) cached.bitmap.recycle()
                            } catch (_: Exception) {}
                        }
                        opticalFlowFrameCache.clear()
                    }
                }, "matcha-export-render").apply { isDaemon = true; start() }

                var argbScratch = IntArray(0)

                // Synchronized Encode + Mux Loop
                while (!videoOutputEOS || !audioOutputEOS) {
                    if (isCancelled()) {
                        renderCancelled.set(true)
                        throw java.util.concurrent.CancellationException("Export cancelled")
                    }
                    renderError.get()?.let { err ->
                        throw Exception("Export failed at frame $videoFrameIndex of $totalFrames: ${err.message}", err)
                    }

                    // Feed Video Frame from Render Queue
                    if (!videoInputEOS) {
                        val inputBufferIndex = encoder.dequeueInputBuffer(5000)
                        if (inputBufferIndex >= 0) {
                            if (videoFrameIndex < totalFrames) {
                                var nextFrame = renderedQueue.poll(50, TimeUnit.MILLISECONDS)
                                while (nextFrame == null) {
                                    if (isCancelled()) {
                                        renderCancelled.set(true)
                                        throw java.util.concurrent.CancellationException("Export cancelled")
                                    }
                                    renderError.get()?.let { err ->
                                        throw Exception("Export failed at frame $videoFrameIndex of $totalFrames: ${err.message}", err)
                                    }
                                    nextFrame = renderedQueue.poll(50, TimeUnit.MILLISECONDS)
                                }
                                renderError.get()?.let { err ->
                                    nextFrame.bitmap?.let { bitmapPool.offer(it) }
                                    throw Exception("Export failed at frame $videoFrameIndex of $totalFrames: ${err.message}", err)
                                }
                                val bmp = nextFrame.bitmap
                                    ?: throw Exception("Export failed at frame $videoFrameIndex of $totalFrames: missing rendered frame")
                                try {
                                    val image = runCatching { encoder.getInputImage(inputBufferIndex) }.getOrNull()
                                    val bufferSize: Int
                                    if (image != null) {
                                        val minFrameBytes: Int
                                        try {
                                            argbScratch = writeBitmapToImage(bmp, image, argbScratch)
                                            val planes = image.planes
                                            minFrameBytes = if (planes.size >= 3) {
                                                computeMinYuvFrameBytes(
                                                    width = encWidth,
                                                    height = encHeight,
                                                    inputStride = inputStride,
                                                    inputSliceHeight = inputSliceHeight,
                                                    yRowStride = planes[0].rowStride,
                                                    uRowStride = planes[1].rowStride,
                                                    uPixelStride = planes[1].pixelStride,
                                                    vRowStride = planes[2].rowStride
                                                )
                                            } else {
                                                encWidth * encHeight * 3 / 2
                                            }
                                        } finally {
                                            image.close()
                                        }
                                        val cap = runCatching { encoder.getInputBuffer(inputBufferIndex)?.capacity() }.getOrNull()
                                        bufferSize = if (cap != null && cap > 0) cap else minFrameBytes
                                    } else {
                                        val inBuf = encoder.getInputBuffer(inputBufferIndex)
                                            ?: throw IllegalStateException("Encoder returned no input Image or ByteBuffer")
                                        val (written, nextScratch) = writeBitmapToYuvBuffer(
                                            bitmap = bmp,
                                            buffer = inBuf,
                                            colorFormat = configuredColorFormat,
                                            inputStride = inputStride,
                                            inputSliceHeight = inputSliceHeight,
                                            scratch = argbScratch
                                        )
                                        argbScratch = nextScratch
                                        bufferSize = written
                                    }
                                    encoder.queueInputBuffer(
                                        inputBufferIndex,
                                        0,
                                        bufferSize,
                                        videoFrameIndex.toLong() * frameDurationUs,
                                        0
                                    )
                                } finally {
                                    bitmapPool.offer(bmp)
                                }
                                videoFrameIndex++
                                onProgress((videoFrameIndex.toFloat() / totalFrames.toFloat()) * 0.9f)
                            } else {
                                encoder.queueInputBuffer(
                                    inputBufferIndex,
                                    0,
                                    0,
                                    videoFrameIndex.toLong() * frameDurationUs,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                videoInputEOS = true
                            }
                        }
                    }

                    // Feed Audio PCM Chunks
                    if (!audioInputEOS) {
                        val inputBufferIndex = aEnc.dequeueInputBuffer(5000)
                        if (inputBufferIndex >= 0) {
                            val inBuffer = aEnc.getInputBuffer(inputBufferIndex)
                            if (inBuffer != null) {
                                inBuffer.clear()
                                val bytesRemaining = audioPcmTotalBytes - audioPcmByteOffset
                                if (bytesRemaining > 0) {
                                    val chunkSize = inBuffer.capacity().coerceAtMost(bytesRemaining).coerceAtMost(8192)
                                    inBuffer.put(audioPcmBytes, audioPcmByteOffset, chunkSize)
                                    val presentationTimeUs = (audioPcmByteOffset.toLong() * 1_000_000L) / (sampleRate * channelCount * 2L)
                                    aEnc.queueInputBuffer(inputBufferIndex, 0, chunkSize, presentationTimeUs, 0)
                                    audioPcmByteOffset += chunkSize
                                } else {
                                    val presentationTimeUs = (audioPcmByteOffset.toLong() * 1_000_000L) / (sampleRate * channelCount * 2L)
                                    aEnc.queueInputBuffer(inputBufferIndex, 0, 0, presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    audioInputEOS = true
                                }
                            }
                        }
                    }

                    // Drain Video Encoder Output
                    var outVideoIndex = encoder.dequeueOutputBuffer(videoBufferInfo, 5000)
                    while (outVideoIndex >= 0 || outVideoIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (outVideoIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            videoTrackIndex = muxer.addTrack(encoder.outputFormat)
                            if (audioTrackIndex >= 0 && !muxerStarted) {
                                muxer.start()
                                muxerStarted = true
                                for (p in pendingSamples) {
                                    val track = if (p.isVideo) videoTrackIndex else audioTrackIndex
                                    muxer.writeSampleData(track, p.buffer, p.info)
                                }
                                pendingSamples.clear()
                            }
                        } else if (outVideoIndex >= 0) {
                            val encodedData = encoder.getOutputBuffer(outVideoIndex)
                            if (encodedData != null && videoBufferInfo.size > 0) {
                                if (muxerStarted) {
                                    encodedData.position(videoBufferInfo.offset)
                                    encodedData.limit(videoBufferInfo.offset + videoBufferInfo.size)
                                    muxer.writeSampleData(videoTrackIndex, encodedData, videoBufferInfo)
                                } else {
                                    val dup = ByteBuffer.allocateDirect(videoBufferInfo.size)
                                    encodedData.position(videoBufferInfo.offset)
                                    encodedData.limit(videoBufferInfo.offset + videoBufferInfo.size)
                                    dup.put(encodedData)
                                    dup.flip()
                                    val infoCopy = MediaCodec.BufferInfo().apply {
                                        set(0, videoBufferInfo.size, videoBufferInfo.presentationTimeUs, videoBufferInfo.flags)
                                    }
                                    pendingSamples.add(PendingSample(isVideo = true, buffer = dup, info = infoCopy))
                                }
                            }
                            encoder.releaseOutputBuffer(outVideoIndex, false)
                            if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                videoOutputEOS = true
                                break
                            }
                        }
                        outVideoIndex = encoder.dequeueOutputBuffer(videoBufferInfo, 0)
                    }

                    // Drain Audio Encoder Output
                    var outAudioIndex = aEnc.dequeueOutputBuffer(audioBufferInfo, 5000)
                    while (outAudioIndex >= 0 || outAudioIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (outAudioIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            audioTrackIndex = muxer.addTrack(aEnc.outputFormat)
                            if (videoTrackIndex >= 0 && !muxerStarted) {
                                muxer.start()
                                muxerStarted = true
                                for (p in pendingSamples) {
                                    val track = if (p.isVideo) videoTrackIndex else audioTrackIndex
                                    muxer.writeSampleData(track, p.buffer, p.info)
                                }
                                pendingSamples.clear()
                            }
                        } else if (outAudioIndex >= 0) {
                            val encodedData = aEnc.getOutputBuffer(outAudioIndex)
                            if (encodedData != null && audioBufferInfo.size > 0) {
                                if (muxerStarted) {
                                    encodedData.position(audioBufferInfo.offset)
                                    encodedData.limit(audioBufferInfo.offset + audioBufferInfo.size)
                                    muxer.writeSampleData(audioTrackIndex, encodedData, audioBufferInfo)
                                } else {
                                    val dup = ByteBuffer.allocateDirect(audioBufferInfo.size)
                                    encodedData.position(audioBufferInfo.offset)
                                    encodedData.limit(audioBufferInfo.offset + audioBufferInfo.size)
                                    dup.put(encodedData)
                                    dup.flip()
                                    val infoCopy = MediaCodec.BufferInfo().apply {
                                        set(0, audioBufferInfo.size, audioBufferInfo.presentationTimeUs, audioBufferInfo.flags)
                                    }
                                    pendingSamples.add(PendingSample(isVideo = false, buffer = dup, info = infoCopy))
                                }
                            }
                            aEnc.releaseOutputBuffer(outAudioIndex, false)
                            if ((audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                audioOutputEOS = true
                                break
                            }
                        }
                        outAudioIndex = aEnc.dequeueOutputBuffer(audioBufferInfo, 0)
                    }
                }

                onProgress(1f)
        } finally {
            renderCancelled.set(true)
            renderThread?.interrupt()
            try { renderThread?.join(500) } catch (_: Exception) {}
            while (true) {
                val f = renderedQueue.poll() ?: break
                try { f.bitmap?.recycle() } catch (_: Exception) {}
            }
            while (true) {
                val b = bitmapPool.poll() ?: break
                try { b.recycle() } catch (_: Exception) {}
            }
            bitmapCache.values.forEach { try { it.recycle() } catch (_: Exception) {} }
            remapFrameCache.values.forEach { try { it.recycle() } catch (_: Exception) {} }
            remapFrameCache.clear()
            remapRetrievers.values.forEach { try { it.release() } catch (_: Exception) {} }
            remapRetrievers.clear()
            videoSources.values.forEach { try { it.release() } catch (_: Exception) {} }
            EffectInstanceCache.clearScope("export")
            try { videoEncoder?.stop() } catch (_: Exception) {}
            try { videoEncoder?.release() } catch (_: Exception) {}
            try { audioEncoder?.stop() } catch (_: Exception) {}
            try { audioEncoder?.release() } catch (_: Exception) {}
            if (muxerStarted) {
                try { muxer?.stop() } catch (_: Exception) {}
            }
            try { muxer?.release() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
        }
    }

    companion object {
        internal fun renderScaledScene(
            target: android.graphics.Canvas,
            layers: List<Layer>,
            curTimeMs: Long,
            projectWidth: Int,
            projectHeight: Int,
            targetWidth: Int,
            targetHeight: Int,
            bitmapCache: Map<String, Bitmap>,
            videoFrameProvider: ((uri: String, timeMs: Long) -> Bitmap?)? = null,
            videoLayerFrameProvider: ((layerId: String, uri: String, timeMs: Long) -> Bitmap?)? = null,
            videoFullSizeProvider: ((uri: String) -> Pair<Int, Int>?)? = null,
            backgroundColor: Int = 0xFF141416.toInt(),
            projectBpm: Float = 120f,
            beatsEnabled: Boolean = false
        ) {
            val scaleX = targetWidth.toFloat() / projectWidth.coerceAtLeast(1).toFloat()
            val scaleY = targetHeight.toFloat() / projectHeight.coerceAtLeast(1).toFloat()
            target.save()
            target.scale(scaleX, scaleY)
            FrameRenderer.renderFrame(
                canvas = target,
                layers = layers,
                curTimeMs = curTimeMs,
                projWidth = projectWidth,
                projHeight = projectHeight,
                bitmapCache = bitmapCache,
                videoFrameProvider = videoFrameProvider,
                videoLayerFrameProvider = videoLayerFrameProvider,
                videoFullSizeProvider = videoFullSizeProvider,
                selectedLayerId = null,
                isExport = true,
                scope = "export",
                backgroundColor = backgroundColor,
                projectBpm = projectBpm,
                beatsEnabled = beatsEnabled
            )
            target.restore()
        }

        internal fun computeTargetBitrate(
            width: Int,
            height: Int,
            fps: Int,
            bitsPerPixel: Float = 0.10f
        ): Int {
            return (width.toLong() * height.toLong() * fps.coerceAtLeast(1).toLong() * bitsPerPixel)
                .toLong()
                .coerceIn(500_000L, Int.MAX_VALUE.toLong())
                .toInt()
        }

        private data class ConfiguredVideoEncoder(
            val mime: String,
            val codecName: String,
            val encoder: MediaCodec,
            val width: Int,
            val height: Int,
            val colorFormat: Int
        )

        private data class EncoderCandidate(
            val info: MediaCodecInfo,
            val width: Int,
            val height: Int,
            val isExactSize: Boolean,
            val isRateSupported: Boolean,
            val isHardware: Boolean
        )

        private val PREFERRED_YUV_FORMATS = intArrayOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
        )

        internal fun alignDimension(value: Int, alignment: Int, minVal: Int = 2, maxVal: Int = Int.MAX_VALUE): Int {
            val step = maxOf(2, alignment)
            val safeMin = minVal.coerceAtLeast(2)
            val safeMax = maxVal.coerceAtLeast(safeMin)
            var aligned = ((value + step / 2) / step) * step
            if (aligned < safeMin) {
                aligned = ((safeMin + step - 1) / step) * step
            }
            if (aligned > safeMax) {
                aligned = (safeMax / step) * step
            }
            return aligned.coerceAtLeast(2) and 1.inv()
        }

        internal fun computeMinYuvFrameBytes(
            width: Int,
            height: Int,
            inputStride: Int,
            inputSliceHeight: Int,
            yRowStride: Int,
            uRowStride: Int,
            uPixelStride: Int,
            vRowStride: Int
        ): Int {
            val stride = maxOf(width, inputStride, yRowStride).coerceAtLeast(2)
            val sliceH = maxOf(height, inputSliceHeight).coerceAtLeast(2)
            val chromaH = (sliceH + 1) / 2
            val yBytes = stride * sliceH
            val chromaBytes = if (uPixelStride >= 2) {
                maxOf(uRowStride, vRowStride, stride) * chromaH
            } else {
                (uRowStride + vRowStride) * chromaH
            }
            return maxOf(width * height * 3 / 2, yBytes + chromaBytes)
        }

        private fun isHardwareEncoder(info: MediaCodecInfo): Boolean {
            return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated && !info.isSoftwareOnly
            } else {
                val lower = info.name.lowercase()
                !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.") && !lower.contains(".sw.")
            }
        }

        private fun findEncoderInfosForMime(mime: String): List<MediaCodecInfo> {
            return try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                    .filter { info ->
                        info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
                    }
                    .sortedByDescending { if (isHardwareEncoder(it)) 1 else 0 }
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun supportedYuvColorFormats(caps: MediaCodecInfo.CodecCapabilities?): List<Int> {
            val available = caps?.colorFormats ?: return listOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val matching = PREFERRED_YUV_FORMATS.filter { it in available }
            return if (matching.isNotEmpty()) matching else listOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        }

        private fun buildEncoderCandidates(
            mime: String,
            requestedWidth: Int,
            requestedHeight: Int,
            fps: Int
        ): List<EncoderCandidate> {
            val infos = findEncoderInfosForMime(mime)
            val exactCandidates = mutableListOf<EncoderCandidate>()
            val alignedCandidates = mutableListOf<EncoderCandidate>()
            for (info in infos) {
                val codecCaps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                if (codecCaps.colorFormats.isNotEmpty() &&
                    PREFERRED_YUV_FORMATS.none { it in codecCaps.colorFormats }
                ) {
                    continue
                }
                val vCaps = codecCaps.videoCapabilities
                val hw = isHardwareEncoder(info)
                if (vCaps == null) {
                    exactCandidates.add(EncoderCandidate(info, requestedWidth, requestedHeight, true, true, hw))
                    continue
                }
                val exactOk = runCatching { vCaps.isSizeSupported(requestedWidth, requestedHeight) }.getOrDefault(false)
                if (exactOk) {
                    val rateOk = runCatching {
                        vCaps.areSizeAndRateSupported(requestedWidth, requestedHeight, fps.toDouble())
                    }.getOrDefault(false)
                    exactCandidates.add(EncoderCandidate(info, requestedWidth, requestedHeight, true, rateOk, hw))
                } else {
                    val alignedW = alignDimension(
                        value = requestedWidth,
                        alignment = vCaps.widthAlignment,
                        minVal = vCaps.supportedWidths.lower,
                        maxVal = vCaps.supportedWidths.upper
                    )
                    val alignedH = alignDimension(
                        value = requestedHeight,
                        alignment = vCaps.heightAlignment,
                        minVal = vCaps.supportedHeights.lower,
                        maxVal = vCaps.supportedHeights.upper
                    )
                    val alignedOk = runCatching { vCaps.isSizeSupported(alignedW, alignedH) }.getOrDefault(false)
                    if (alignedOk) {
                        val rateOk = runCatching {
                            vCaps.areSizeAndRateSupported(alignedW, alignedH, fps.toDouble())
                        }.getOrDefault(false)
                        alignedCandidates.add(EncoderCandidate(info, alignedW, alignedH, false, rateOk, hw))
                    }
                }
            }
            val comparator = compareByDescending<EncoderCandidate> { it.isExactSize }
                .thenByDescending { it.isRateSupported }
                .thenByDescending { it.isHardware }
            return (exactCandidates + alignedCandidates).sortedWith(comparator)
        }

        private fun configureBestVideoEncoder(
            requestedCodec: String,
            requestedWidth: Int,
            requestedHeight: Int,
            exportFps: Int,
            videoBitrateBps: Int?,
            bitsPerPixel: Float
        ): ConfiguredVideoEncoder {
            val useHevc = requestedCodec.equals("hevc", ignoreCase = true) && isCodecAvailable("hevc")
            val primaryMime = if (useHevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
            val candidates = buildEncoderCandidates(primaryMime, requestedWidth, requestedHeight, exportFps)
            val codecLabel = if (primaryMime == MediaFormat.MIMETYPE_VIDEO_HEVC) "H.265" else "H.264"
            if (candidates.isEmpty()) {
                val fallbackEncoder = MediaCodec.createEncoderByType(primaryMime)
                val vCaps = runCatching { fallbackEncoder.codecInfo.getCapabilitiesForType(primaryMime).videoCapabilities }.getOrNull()
                if (vCaps != null && !vCaps.isSizeSupported(requestedWidth, requestedHeight)) {
                    fallbackEncoder.release()
                    throw IllegalArgumentException("This device's $codecLabel encoder does not support ${requestedWidth}x$requestedHeight")
                }
                val wanted = videoBitrateBps?.coerceAtLeast(500_000)
                    ?: computeTargetBitrate(requestedWidth, requestedHeight, exportFps, bitsPerPixel)
                val bitrate = vCaps?.bitrateRange?.clamp(wanted) ?: wanted
                val fmt = MediaFormat.createVideoFormat(primaryMime, requestedWidth, requestedHeight).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, exportFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                fallbackEncoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                fallbackEncoder.start()
                return ConfiguredVideoEncoder(
                    mime = primaryMime,
                    codecName = fallbackEncoder.name,
                    encoder = fallbackEncoder,
                    width = requestedWidth,
                    height = requestedHeight,
                    colorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                )
            }

            var lastError: Exception? = null
            for (cand in candidates) {
                val codecCaps = runCatching { cand.info.getCapabilitiesForType(primaryMime) }.getOrNull()
                val vCaps = codecCaps?.videoCapabilities
                val wantedBitrate = videoBitrateBps?.coerceAtLeast(500_000)
                    ?: computeTargetBitrate(cand.width, cand.height, exportFps, bitsPerPixel)
                val bitrate = vCaps?.bitrateRange?.clamp(wantedBitrate) ?: wantedBitrate
                val colorFormats = supportedYuvColorFormats(codecCaps)
                val modes = listOf(
                    Triple(true, true, true),   // profile + VBR + BT.709 tags
                    Triple(false, true, true),  // VBR + BT.709 tags
                    Triple(false, false, false) // minimal compatible format
                )

                for (colorFmt in colorFormats) {
                    val encoder = try {
                        MediaCodec.createByCodecName(cand.info.name)
                    } catch (e: Exception) {
                        lastError = e
                        break
                    }
                    var started = false
                    try {
                        for ((withProfile, withVbr, withColorTags) in modes) {
                            val format = MediaFormat.createVideoFormat(primaryMime, cand.width, cand.height).apply {
                                setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFmt)
                                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                                setInteger(MediaFormat.KEY_FRAME_RATE, exportFps)
                                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                                if (withVbr) {
                                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                                }
                                if (withColorTags) {
                                    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                                    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                                }
                                if (withProfile) {
                                    val profile = if (primaryMime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
                                        MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                                    } else {
                                        MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                                    }
                                    setInteger(MediaFormat.KEY_PROFILE, profile)
                                }
                            }
                            try {
                                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                                encoder.start()
                                started = true
                                return ConfiguredVideoEncoder(
                                    mime = primaryMime,
                                    codecName = cand.info.name,
                                    encoder = encoder,
                                    width = cand.width,
                                    height = cand.height,
                                    colorFormat = colorFmt
                                )
                            } catch (e: Exception) {
                                lastError = e
                                runCatching { encoder.reset() }
                            }
                        }
                    } finally {
                        if (!started) {
                            runCatching { encoder.release() }
                        }
                    }
                }
            }
            throw IllegalStateException(
                "This device's $codecLabel encoder could not configure ${requestedWidth}x$requestedHeight@${exportFps}fps: ${lastError?.message ?: "unsupported"}",
                lastError
            )
        }

        fun isCodecAvailable(codec: String): Boolean {
            if (!codec.equals("hevc", ignoreCase = true)) return true
            return findEncoderInfosForMime(MediaFormat.MIMETYPE_VIDEO_HEVC).isNotEmpty()
        }

        fun isResolutionSupported(codec: String, width: Int, height: Int, fps: Int = 30): Boolean {
            val w = (width and 1.inv()).coerceAtLeast(2)
            val h = (height and 1.inv()).coerceAtLeast(2)
            val mime = if (codec.equals("hevc", ignoreCase = true) && isCodecAvailable("hevc")) {
                MediaFormat.MIMETYPE_VIDEO_HEVC
            } else {
                MediaFormat.MIMETYPE_VIDEO_AVC
            }
            val infos = findEncoderInfosForMime(mime)
            if (infos.isEmpty()) return maxOf(w, h) <= 1920
            return buildEncoderCandidates(mime, w, h, fps.coerceAtLeast(1)).isNotEmpty()
        }

        /**
         * ARGB bitmap -> encoder Image, BT.709 limited range, chroma averaged over each 2x2 block.
         */
        internal fun writeBitmapToImage(bitmap: Bitmap, image: Image, scratch: IntArray): IntArray {
            val planes = image.planes
            return writeBitmapToYuvPlanes(
                bitmap = bitmap,
                yB = planes[0].buffer,
                yRowStride = planes[0].rowStride,
                yPixelStride = planes[0].pixelStride,
                uB = planes[1].buffer,
                uRowStride = planes[1].rowStride,
                uPixelStride = planes[1].pixelStride,
                vB = planes[2].buffer,
                vRowStride = planes[2].rowStride,
                vPixelStride = planes[2].pixelStride,
                scratch = scratch,
                maxWidth = image.width,
                maxHeight = image.height
            )
        }

        internal fun writeBitmapToYuvPlanes(
            bitmap: Bitmap,
            yB: ByteBuffer,
            yRowStride: Int,
            yPixelStride: Int,
            uB: ByteBuffer,
            uRowStride: Int,
            uPixelStride: Int,
            vB: ByteBuffer,
            vRowStride: Int,
            vPixelStride: Int,
            scratch: IntArray = IntArray(0),
            maxWidth: Int = bitmap.width,
            maxHeight: Int = bitmap.height
        ): IntArray {
            val w = bitmap.width
            val h = bitmap.height
            val evenW = minOf(w, maxWidth) and 1.inv()
            val evenH = minOf(h, maxHeight) and 1.inv()
            val argb = if (scratch.size < w * h) IntArray(w * h) else scratch
            bitmap.getPixels(argb, 0, w, 0, 0, w, h)

            val yLimit = yB.limit()
            val uLimit = uB.limit()
            val vLimit = vB.limit()

            var j = 0
            while (j < evenH) {
                var i = 0
                val cj = j shr 1
                while (i < evenW) {
                    var rs = 0
                    var gs = 0
                    var bs = 0
                    for (dy in 0..1) {
                        val rowOffset = (j + dy) * w
                        val yRowBase = (j + dy) * yRowStride
                        for (dx in 0..1) {
                            val p = argb[rowOffset + (i + dx)]
                            val r = (p shr 16) and 0xFF
                            val g = (p shr 8) and 0xFF
                            val b = p and 0xFF
                            rs += r
                            gs += g
                            bs += b
                            val yIdx = yRowBase + (i + dx) * yPixelStride
                            if (yIdx < yLimit) {
                                val y = ((47 * r + 157 * g + 16 * b + 128) shr 8) + 16
                                yB.put(yIdx, y.coerceIn(16, 235).toByte())
                            }
                        }
                    }
                    val rAvg = rs shr 2
                    val gAvg = gs shr 2
                    val bAvg = bs shr 2
                    val u = (((-26 * rAvg - 87 * gAvg + 112 * bAvg + 128) shr 8) + 128).coerceIn(16, 240)
                    val v = (((112 * rAvg - 102 * gAvg - 10 * bAvg + 128) shr 8) + 128).coerceIn(16, 240)
                    val ci = i shr 1
                    val uIdx = cj * uRowStride + ci * uPixelStride
                    val vIdx = cj * vRowStride + ci * vPixelStride
                    if (uIdx < uLimit) uB.put(uIdx, u.toByte())
                    if (vIdx < vLimit) vB.put(vIdx, v.toByte())
                    i += 2
                }
                j += 2
            }
            return argb
        }

        internal fun writeBitmapToYuvBuffer(
            bitmap: Bitmap,
            buffer: ByteBuffer,
            colorFormat: Int,
            inputStride: Int,
            inputSliceHeight: Int,
            scratch: IntArray = IntArray(0)
        ): Pair<Int, IntArray> {
            val w = bitmap.width
            val h = bitmap.height
            val evenW = w and 1.inv()
            val evenH = h and 1.inv()
            val stride = maxOf(evenW, inputStride).coerceAtLeast(2)
            val sliceH = maxOf(evenH, inputSliceHeight).coerceAtLeast(2)
            val ySize = stride * sliceH
            val chromaH = (sliceH + 1) / 2
            val isSemiPlanar = colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            val cap = buffer.capacity()
            val argb = if (scratch.size < w * h) IntArray(w * h) else scratch
            bitmap.getPixels(argb, 0, w, 0, 0, w, h)
            buffer.clear()

            val cStride = if (isSemiPlanar) stride else (stride + 1) / 2
            val uBase = ySize
            val vBase = if (isSemiPlanar) ySize + 1 else ySize + cStride * chromaH
            val uvPixelStride = if (isSemiPlanar) 2 else 1

            var j = 0
            while (j < evenH) {
                var i = 0
                val cj = j shr 1
                while (i < evenW) {
                    var rs = 0
                    var gs = 0
                    var bs = 0
                    for (dy in 0..1) {
                        val rowOffset = (j + dy) * w
                        val yRowBase = (j + dy) * stride
                        for (dx in 0..1) {
                            val p = argb[rowOffset + (i + dx)]
                            val r = (p shr 16) and 0xFF
                            val g = (p shr 8) and 0xFF
                            val b = p and 0xFF
                            rs += r
                            gs += g
                            bs += b
                            val yIdx = yRowBase + (i + dx)
                            if (yIdx < cap) {
                                val y = ((47 * r + 157 * g + 16 * b + 128) shr 8) + 16
                                buffer.put(yIdx, y.coerceIn(16, 235).toByte())
                            }
                        }
                    }
                    val rAvg = rs shr 2
                    val gAvg = gs shr 2
                    val bAvg = bs shr 2
                    val u = (((-26 * rAvg - 87 * gAvg + 112 * bAvg + 128) shr 8) + 128).coerceIn(16, 240)
                    val v = (((112 * rAvg - 102 * gAvg - 10 * bAvg + 128) shr 8) + 128).coerceIn(16, 240)
                    val ci = i shr 1
                    val uIdx = uBase + cj * cStride + ci * uvPixelStride
                    val vIdx = vBase + cj * cStride + ci * uvPixelStride
                    if (uIdx < cap) buffer.put(uIdx, u.toByte())
                    if (vIdx < cap) buffer.put(vIdx, v.toByte())
                    i += 2
                }
                j += 2
            }

            val totalBytes = if (isSemiPlanar) {
                ySize + cStride * chromaH
            } else {
                ySize + 2 * cStride * chromaH
            }.coerceAtMost(cap)
            return totalBytes to argb
        }

        internal fun mixTrackIntoMaster(
            master: FloatArray,
            trackPcm: ShortArray,
            srcSampleRate: Int,
            srcChannels: Int,
            targetSampleRate: Int,
            startSampleOffset: Int
        ) = AudioExportMixer.mixTrackIntoMaster(
            master = master,
            trackPcm = trackPcm,
            srcSampleRate = srcSampleRate,
            srcChannels = srcChannels,
            targetSampleRate = targetSampleRate,
            startSampleOffset = startSampleOffset
        )

        internal fun finalizeMasterWithHeadroom(master: FloatArray): ShortArray =
            AudioExportMixer.finalizeMasterWithHeadroom(master)
    }
}
