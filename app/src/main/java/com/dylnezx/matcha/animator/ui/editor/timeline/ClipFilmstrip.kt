package com.dylnezx.matcha.animator.ui.editor.timeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.activeCycleDurationMs
import com.dylnezx.matcha.animator.data.model.effectiveAudioStretchRatio
import com.dylnezx.matcha.animator.data.model.isLoopingAudio
import com.dylnezx.matcha.animator.data.model.loopCycleDurationMs
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.ui.editor.keyframe.extractLayerKeyframeTimesMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class VideoFrameKey(
    val uri: String,
    val quantizedTimeMs: Long,
    val heightPx: Int
)

internal object TimelineMediaPreviewCache {
    private val waveforms = ConcurrentHashMap<String, FloatArray>()
    private val thumbnails = ConcurrentHashMap<String, Bitmap>()
    private val failedThumbnails = ConcurrentHashMap<String, Boolean>()
    private val stillImageUris = ConcurrentHashMap<String, Boolean>()
    private val aspectRatios = ConcurrentHashMap<String, Float>()
    private val failedVideoUris = ConcurrentHashMap<String, Boolean>()
    private val frameCache = LruCache<VideoFrameKey, Bitmap>(64)

    var frameCacheVersion by mutableIntStateOf(0)
        private set

    fun getCachedWaveform(uri: String): FloatArray? = waveforms[uri]

    fun getCachedThumbnail(uri: String): Bitmap? = thumbnails[uri]

    fun isStillUriCached(uri: String): Boolean? = stillImageUris[uri]

    fun getCachedAspectRatio(uri: String): Float? = aspectRatios[uri]

    fun getCachedFrame(uri: String, quantizedTimeMs: Long, heightPx: Int): Bitmap? =
        frameCache.get(VideoFrameKey(uri, quantizedTimeMs, heightPx))

    fun findNearestCachedFrame(uri: String, targetTimeMs: Long): Bitmap? {
        var best: Bitmap? = null
        var bestDist = Long.MAX_VALUE
        val snap = frameCache.snapshot()
        for ((key, bmp) in snap) {
            if (key.uri != uri) continue
            val dist = abs(key.quantizedTimeMs - targetTimeMs)
            if (dist < bestDist) {
                bestDist = dist
                best = bmp
            }
        }
        return best ?: thumbnails[uri]
    }

    suspend fun getOrDecodeWaveform(context: Context, uri: String): FloatArray {
        waveforms[uri]?.let { return it }
        if (uri.isBlank()) return FloatArray(0)
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                AudioDecoder(context.applicationContext).generateWaveform(Uri.parse(uri), bucketCount = 2048)
            }.getOrElse { FloatArray(0) }
        }
        if (decoded.isNotEmpty()) {
            waveforms[uri] = decoded
        }
        return decoded
    }

    suspend fun getOrDecodeThumbnail(context: Context, uri: String): Bitmap? {
        thumbnails[uri]?.let { return it }
        if (uri.isBlank() || failedThumbnails.containsKey(uri)) return null
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val parsed = Uri.parse(uri)
                val appCtx = context.applicationContext
                var bmp: Bitmap? = null
                try {
                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    appCtx.contentResolver.openInputStream(parsed)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, boundsOpts)
                    }
                    if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
                        var sample = 1
                        while (boundsOpts.outWidth / sample > 192 || boundsOpts.outHeight / sample > 192) {
                            sample *= 2
                        }
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        appCtx.contentResolver.openInputStream(parsed)?.use { stream ->
                            bmp = BitmapFactory.decodeStream(stream, null, opts)
                        }
                        if (bmp != null) {
                            stillImageUris[uri] = true
                            aspectRatios[uri] = (boundsOpts.outWidth.toFloat() / boundsOpts.outHeight.coerceAtLeast(1).toFloat())
                        }
                    }
                } catch (_: Exception) {
                }
                if (bmp == null) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(appCtx, parsed)
                        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull()
                        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull()
                        if (w != null && h != null && h > 0f) {
                            aspectRatios[uri] = (w / h).coerceIn(0.25f, 4f)
                        }
                        bmp = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.frameAtTime
                        if (bmp != null) {
                            stillImageUris.putIfAbsent(uri, false)
                            aspectRatios.putIfAbsent(uri, bmp!!.width.toFloat() / bmp!!.height.coerceAtLeast(1).toFloat())
                        }
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {
                        }
                    }
                }
                bmp
            }.getOrNull()
        }
        if (decoded != null) {
            thumbnails[uri] = decoded
        } else {
            failedThumbnails[uri] = true
        }
        return decoded
    }

    suspend fun ensureFramesDecoded(
        context: Context,
        uri: String,
        quantizedTimesMs: List<Long>,
        targetHeightPx: Int
    ) {
        if (uri.isBlank() || quantizedTimesMs.isEmpty() || failedVideoUris.containsKey(uri)) return
        val safeH = targetHeightPx.coerceIn(24, 240)
        val missing = quantizedTimesMs.distinct().filter { qTime ->
            frameCache.get(VideoFrameKey(uri, qTime, safeH)) == null
        }
        if (missing.isEmpty()) return

        var addedAny = false
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context.applicationContext, Uri.parse(uri))
                val vw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull()
                val vh = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull()
                val aspect = if (vw != null && vh != null && vh > 0f) {
                    (vw / vh).coerceIn(0.25f, 4f)
                } else {
                    aspectRatios[uri] ?: (16f / 9f)
                }
                aspectRatios[uri] = aspect
                val targetW = (safeH * aspect).roundToInt().coerceIn(24, 480)

                for (qTime in missing) {
                    val key = VideoFrameKey(uri, qTime, safeH)
                    if (frameCache.get(key) != null) continue
                    val timeUs = qTime.coerceAtLeast(0L) * 1000L
                    val rawBmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        runCatching {
                            retriever.getScaledFrameAtTime(
                                timeUs,
                                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                targetW,
                                safeH
                            )
                        }.getOrNull()
                    } else {
                        null
                    } ?: runCatching {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }.getOrNull()

                    if (rawBmp != null) {
                        val finalBmp = if (rawBmp.height > safeH * 1.4f) {
                            val scaled = Bitmap.createScaledBitmap(rawBmp, targetW, safeH, true)
                            if (scaled !== rawBmp) rawBmp.recycle()
                            scaled
                        } else {
                            rawBmp
                        }
                        frameCache.put(key, finalBmp)
                        addedAny = true
                    }
                }
            } catch (_: Exception) {
                if (!thumbnails.containsKey(uri)) {
                    failedVideoUris[uri] = true
                }
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
        }
        if (addedAny) {
            frameCacheVersion++
        }
    }
}

internal fun quantizeVideoFrameTimeMs(sourceTimeMs: Long): Long {
    val safe = sourceTimeMs.coerceAtLeast(0L)
    return (safe / 100L) * 100L
}

@OptIn(FlowPreview::class)
@Composable
internal fun TimelineClipVisualCanvas(
    layer: Layer,
    context: Context,
    viewportWidthPx: Int,
    pxPerMs: Float,
    displayStartMs: Long,
    displayDurationMs: Long,
    mainHeightPx: Float,
    currentTimeProvider: () -> Long,
    isPlaying: Boolean,
    bpm: Float,
    beatsAndMeasuresEnabled: Boolean,
    trackColor: Color,
    isSelected: Boolean,
    showKeyframeDiamonds: Boolean = true,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val safePxPerMs = pxPerMs.coerceAtLeast(MIN_PX_PER_MS)
    val safeViewportPx = viewportWidthPx.coerceAtLeast(1).toFloat()

    val waveform: FloatArray? = if (layer is AudioLayer) {
        val wf by produceState(
            initialValue = TimelineMediaPreviewCache.getCachedWaveform(layer.uri) ?: FloatArray(0),
            layer.uri
        ) {
            value = TimelineMediaPreviewCache.getOrDecodeWaveform(context, layer.uri)
        }
        wf
    } else null

    val mediaThumb: Bitmap? = if (layer is MediaLayer) {
        val tb by produceState<Bitmap?>(
            initialValue = TimelineMediaPreviewCache.getCachedThumbnail(layer.uri),
            layer.uri
        ) {
            value = TimelineMediaPreviewCache.getOrDecodeThumbnail(context, layer.uri)
        }
        tb
    } else null

    val isStillMedia = if (layer is MediaLayer) {
        layer.isStillImage || (TimelineMediaPreviewCache.isStillUriCached(layer.uri) == true)
    } else false

    val targetFrameHeightPx = remember(mainHeightPx) {
        (mainHeightPx * 2f).roundToInt().coerceIn(32, 200)
    }

    if (layer is MediaLayer && !isStillMedia && !isPlaying && layer.uri.isNotBlank()) {
        LaunchedEffect(
            layer.uri,
            layer.sourceOffsetMs,
            layer.speedMultiplier,
            displayStartMs,
            displayDurationMs,
            safePxPerMs,
            safeViewportPx,
            mainHeightPx,
            targetFrameHeightPx
        ) {
            snapshotFlow { currentTimeProvider() }
                .debounce(40L)
                .collect { nowMs ->
                    val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
                    val barStartPx = ((displayStartMs - leftEdgeMs) * safePxPerMs).toFloat()
                    val minBarPx = with(density) { 44.dp.toPx() }
                    val barWidthPx = (displayDurationMs * safePxPerMs).coerceAtLeast(minBarPx)
                    val barEndPx = barStartPx + barWidthPx
                    if (barEndPx < -40f || barStartPx > safeViewportPx + 40f) return@collect

                    val clippedLeftPx = barStartPx.coerceIn(-40f, safeViewportPx)
                    val offsetDelta = barStartPx - clippedLeftPx
                    val aspect = (TimelineMediaPreviewCache.getCachedAspectRatio(layer.uri)
                        ?: mediaThumb?.let { it.width.toFloat() / it.height.coerceAtLeast(1).toFloat() }
                        ?: (16f / 9f)).coerceIn(0.4f, 3.0f)
                    val tileW = (mainHeightPx * aspect).coerceAtLeast(8f)
                    val visibleRight = minOf(safeViewportPx + 40f - clippedLeftPx, offsetDelta + barWidthPx)
                    val startTile = floor((-offsetDelta) / tileW).toInt().coerceAtLeast(0)
                    val endTile = ceil((visibleRight - offsetDelta) / tileW).toInt().coerceAtLeast(startTile)
                    val speed = layer.speedMultiplier.coerceIn(0.1f, 8f)
                    val reqTimes = (startTile..endTile).take(24).map { idx ->
                        val localMs = (idx * tileW) / safePxPerMs
                        val rawSrc = layer.sourceOffsetMs + (localMs * speed).roundToLong()
                        val clampedSrc = if (layer.sourceDurationMs > 0L) {
                            rawSrc.coerceIn(0L, (layer.sourceDurationMs - 1L).coerceAtLeast(0L))
                        } else {
                            rawSrc
                        }
                        quantizeVideoFrameTimeMs(clampedSrc)
                    }
                    TimelineMediaPreviewCache.ensureFramesDecoded(
                        context = context,
                        uri = layer.uri,
                        quantizedTimesMs = reqTimes,
                        targetHeightPx = targetFrameHeightPx
                    )
                }
        }
    }

    val keyframeTimes = remember(layer) {
        if (showKeyframeDiamonds) extractLayerKeyframeTimesMs(layer) else emptyList()
    }

    val canvasTestTagModifier = if (layer is AudioLayer) {
        modifier.testTag("track_audio_waveform_${layer.id}")
    } else {
        modifier
    }

    Canvas(
        modifier = canvasTestTagModifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        val nowMs = currentTimeProvider()
        val leftEdgeMs = computeLeftEdgeMsDouble(nowMs, viewportWidthPx, safePxPerMs)
        val barStartPx = ((displayStartMs - leftEdgeMs) * safePxPerMs).toFloat()
        val minBarPx = 44.dp.toPx()
        val rawWidthPx = displayDurationMs * safePxPerMs
        val displayBarWidthPx = rawWidthPx.coerceAtLeast(minBarPx)
        val clippedLeftPx = barStartPx.coerceIn(-40f, safeViewportPx)
        val offsetDelta = barStartPx - clippedLeftPx

        val baseAlpha = when {
            !layer.isVisible -> if (isSelected) 0.42f else 0.28f
            isSelected -> 0.92f
            else -> 0.65f
        }
        drawRect(color = trackColor.copy(alpha = baseAlpha))

        when (layer) {
            is MediaLayer -> {
                val frameCacheVer = TimelineMediaPreviewCache.frameCacheVersion
                @Suppress("UNUSED_VARIABLE")
                val unusedVer = frameCacheVer
                val aspect = (TimelineMediaPreviewCache.getCachedAspectRatio(layer.uri)
                    ?: mediaThumb?.let { it.width.toFloat() / it.height.coerceAtLeast(1).toFloat() }
                    ?: (16f / 9f)).coerceIn(0.4f, 3.0f)
                val tileW = (size.height * aspect).coerceAtLeast(8f)
                val clipVisualEnd = minOf(size.width, offsetDelta + displayBarWidthPx)
                if (clipVisualEnd > 0f && size.height > 1f) {
                    clipRect(left = offsetDelta.coerceAtLeast(0f), top = 0f, right = clipVisualEnd, bottom = size.height) {
                        val startTile = floor((-offsetDelta) / tileW).toInt().coerceAtLeast(0)
                        val endTile = ceil((clipVisualEnd - offsetDelta) / tileW).toInt().coerceAtLeast(startTile)
                        val speed = layer.speedMultiplier.coerceIn(0.1f, 8f)
                        val tileHeightInt = size.height.roundToInt().coerceAtLeast(1)
                        for (i in startTile..endTile) {
                            val tileX = offsetDelta + i * tileW
                            if (tileX >= clipVisualEnd) break
                            val bmp: Bitmap? = if (isStillMedia) {
                                mediaThumb
                            } else {
                                val localMs = (i * tileW) / safePxPerMs
                                val rawSrc = layer.sourceOffsetMs + (localMs * speed).roundToLong()
                                val clampedSrc = if (layer.sourceDurationMs > 0L) {
                                    rawSrc.coerceIn(0L, (layer.sourceDurationMs - 1L).coerceAtLeast(0L))
                                } else {
                                    rawSrc
                                }
                                val qTime = quantizeVideoFrameTimeMs(clampedSrc)
                                TimelineMediaPreviewCache.getCachedFrame(layer.uri, qTime, targetFrameHeightPx)
                                    ?: TimelineMediaPreviewCache.findNearestCachedFrame(layer.uri, clampedSrc)
                                    ?: mediaThumb
                            }
                            val tileWInt = tileW.roundToInt().coerceAtLeast(1)
                            if (bmp != null) {
                                val bmpAspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4f)
                                val fitW = (size.height * bmpAspect).coerceAtMost(tileW)
                                val fitH = (fitW / bmpAspect).coerceAtMost(size.height)
                                val dx = (tileX + (tileW - fitW) * 0.5f).roundToInt()
                                val dy = ((size.height - fitH) * 0.5f).roundToInt()
                                drawImage(
                                    image = bmp.asImageBitmap(),
                                    dstOffset = IntOffset(dx, dy),
                                    dstSize = IntSize(fitW.roundToInt().coerceAtLeast(1), fitH.roundToInt().coerceAtLeast(1)),
                                    alpha = if (layer.isVisible) 0.92f else 0.45f
                                )
                            } else {
                                drawRect(
                                    color = Color.Black.copy(alpha = 0.16f),
                                    topLeft = Offset(tileX + 0.5f, 1f),
                                    size = Size((tileWInt - 1f).coerceAtLeast(1f), (size.height - 2f).coerceAtLeast(1f))
                                )
                            }
                        }
                    }
                }
            }
            is AudioLayer -> {
                if (waveform != null && waveform.isNotEmpty() && displayBarWidthPx > 0f) {
                    val midY = size.height * 0.5f
                    val barStep = maxOf(2.2f, 1.5.dp.toPx())
                    val barWidth = (barStep * 0.62f).coerceIn(1f, 2.dp.toPx())
                    val visLeft = offsetDelta.coerceAtLeast(0f)
                    val visRight = minOf(size.width, offsetDelta + displayBarWidthPx)
                    val rate = layer.effectiveAudioStretchRatio(beatsAndMeasuresEnabled, bpm).toDouble()
                    val isLooping = layer.isLoopingAudio()
                    val srcDurMs = layer.sourceDurationMs.toDouble()
                    val count = waveform.size

                    val loopCycleMs = layer.loopCycleDurationMs(beatsAndMeasuresEnabled, bpm).toDouble().coerceAtLeast(1.0)
                    val activeDurMs = layer.activeCycleDurationMs(beatsAndMeasuresEnabled, bpm).toDouble().coerceAtLeast(1.0)
                    val offsetTimelineMs = if (layer.sourceDurationMs > 0L && rate > 0.0) {
                        layer.sourceOffsetMs.toDouble() / rate
                    } else {
                        0.0
                    }

                    var colX = visLeft
                    while (colX < visRight) {
                        val b0: Int
                        val b1: Int
                        if (layer.sourceDurationMs > 0L) {
                            val localMs0 = (colX - offsetDelta) / safePxPerMs
                            val localMs1 = (colX + barStep - offsetDelta) / safePxPerMs
                            if (isLooping) {
                                var mod0 = (offsetTimelineMs + localMs0) % loopCycleMs
                                if (mod0 < 0.0) mod0 += loopCycleMs
                                var mod1 = (offsetTimelineMs + localMs1) % loopCycleMs
                                if (mod1 < 0.0) mod1 += loopCycleMs
                                if (mod0 >= activeDurMs) {
                                    colX += barStep
                                    continue
                                }
                                b0 = ((mod0 / activeDurMs) * count).toInt().coerceIn(0, count - 1)
                                b1 = if (mod1 >= mod0 && mod1 < activeDurMs) {
                                    ((mod1 / activeDurMs) * count).toInt().coerceIn(b0, count - 1)
                                } else {
                                    count - 1
                                }
                            } else {
                                val rawSrc0 = layer.sourceOffsetMs + localMs0 * rate
                                val rawSrc1 = layer.sourceOffsetMs + localMs1 * rate
                                b0 = ((rawSrc0 / srcDurMs) * count).toInt().coerceIn(0, count - 1)
                                b1 = ((rawSrc1 / srcDurMs) * count).toInt().coerceIn(b0, count - 1)
                            }
                        } else {
                            val frac0 = ((colX - offsetDelta) / displayBarWidthPx).coerceIn(0f, 1f)
                            val frac1 = ((colX + barStep - offsetDelta) / displayBarWidthPx).coerceIn(frac0, 1f)
                            b0 = (frac0 * (count - 1)).toInt().coerceIn(0, count - 1)
                            b1 = (frac1 * (count - 1)).toInt().coerceIn(b0, count - 1)
                        }
                        var peak = 0f
                        for (b in b0..b1) {
                            val v = waveform[b]
                            if (v > peak) peak = v
                        }
                        val amp = peak.coerceIn(0.06f, 1f)
                        val halfH = (amp * size.height * 0.35f).coerceAtLeast(1f)
                        drawLine(
                            color = Color.White.copy(alpha = if (layer.isVisible) 0.78f else 0.35f),
                            start = Offset(colX + barWidth * 0.5f, midY - halfH),
                            end = Offset(colX + barWidth * 0.5f, midY + halfH),
                            strokeWidth = barWidth
                        )
                        colX += barStep
                    }

                    if (isLooping) {
                        if (loopCycleMs >= 100.0) {
                            val rem = offsetTimelineMs % loopCycleMs
                            val firstSeamMs = if (rem <= 1e-6) loopCycleMs else loopCycleMs - rem
                            val seamEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f)
                            var seamMs = firstSeamMs
                            var seamCount = 0
                            while (seamCount < 200) {
                                val seamX = offsetDelta + (seamMs * safePxPerMs).toFloat()
                                if (seamX >= visRight - 0.5f) break
                                if (seamX > visLeft + 0.5f) {
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.5f),
                                        start = Offset(seamX, 0f),
                                        end = Offset(seamX, size.height),
                                        strokeWidth = 1.dp.toPx(),
                                        pathEffect = seamEffect
                                    )
                                }
                                seamMs += loopCycleMs
                                seamCount++
                            }
                        }
                    }
                }
            }
            is MidiNoteLayer -> {
                if (layer.notes.isNotEmpty() && displayBarWidthPx > 0f && size.height > 4f) {
                    val safeBpm = bpm.coerceIn(20f, 350f)
                    val msPerBeat = 60000f / safeBpm
                    val loopBeats = layer.effectiveLoopBeats().coerceAtLeast(0.25f)
                    val loopDurMs = loopBeats * msPerBeat
                    val minPitch = layer.notes.minOf { it.midiNote }
                    val maxPitch = layer.notes.maxOf { it.midiNote }
                    val pitchSpan = (maxPitch - minPitch).coerceAtLeast(1)
                    val padY = 3.dp.toPx().coerceAtMost(size.height * 0.2f)
                    val usableH = (size.height - padY * 2f).coerceAtLeast(2f)
                    val noteBarH = (usableH / (pitchSpan + 1).coerceAtMost(8)).coerceIn(2.dp.toPx(), 4.dp.toPx())
                    val visLeft = offsetDelta.coerceAtLeast(0f)
                    val visRight = minOf(size.width, offsetDelta + displayBarWidthPx)
                    val noteAlpha = if (layer.isVisible) 0.85f else 0.35f
                    val seamEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f)

                    val liveHeadDeltaBeats = ((displayStartMs - layer.startTimeMs).toDouble() * safeBpm / 60000.0).toFloat()
                    val offsetBeats = if (layer.loopEnabled && loopBeats > 0.01f) {
                        val mod = (layer.loopOffsetBeats + liveHeadDeltaBeats) % loopBeats
                        val wrapped = if (mod < 0f) mod + loopBeats else mod
                        if (abs(wrapped - loopBeats) < 1e-4f || abs(wrapped) < 1e-4f) 0f else wrapped
                    } else {
                        0f
                    }
                    val offsetMs = offsetBeats * msPerBeat

                    clipRect(left = visLeft, top = 0f, right = visRight, bottom = size.height) {
                        val maxCycles = if (layer.loopEnabled && loopDurMs >= 100f) {
                            ceil((displayDurationMs.toFloat() + offsetMs) / loopDurMs).toInt().coerceIn(1, 200)
                        } else {
                            1
                        }
                        if (layer.loopEnabled && loopDurMs >= 100f) {
                            var seamMs = if (offsetMs <= 0.1f) loopDurMs else loopDurMs - offsetMs
                            var seamCount = 0
                            while (seamMs < displayDurationMs && seamCount < 200) {
                                val seamX = offsetDelta + seamMs * safePxPerMs
                                if (seamX in visLeft..visRight) {
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.45f),
                                        start = Offset(seamX, 0f),
                                        end = Offset(seamX, size.height),
                                        strokeWidth = 1.dp.toPx(),
                                        pathEffect = seamEffect
                                    )
                                }
                                seamMs += loopDurMs
                                seamCount++
                            }
                        }
                        for (cycle in 0 until maxCycles) {
                            val cycleShiftMs = cycle * loopDurMs - offsetMs
                            if (cycleShiftMs >= displayDurationMs) break
                            for (note in layer.notes) {
                                val rawStartMs = cycleShiftMs + note.startBeat.coerceAtLeast(0f) * msPerBeat
                                val rawDurMs = note.durationBeats.coerceAtLeast(0.05f) * msPerBeat
                                val rawEndMs = rawStartMs + rawDurMs
                                if (rawEndMs <= 0.05f || rawStartMs >= displayDurationMs) continue
                                val clampedStartMs = rawStartMs.coerceAtLeast(0f)
                                val clampedEndMs = minOf(rawEndMs, displayDurationMs.toFloat())
                                val x0 = offsetDelta + clampedStartMs * safePxPerMs
                                val x1 = offsetDelta + clampedEndMs * safePxPerMs
                                if (x1 < visLeft || x0 > visRight) continue
                                val pitchNorm = if (maxPitch == minPitch) 0.5f else (note.midiNote - minPitch).toFloat() / pitchSpan.toFloat()
                                val y = padY + (1f - pitchNorm) * (usableH - noteBarH)
                                drawRect(
                                    color = Color.White.copy(alpha = if (cycle == 0) noteAlpha else noteAlpha * 0.78f),
                                    topLeft = Offset(x0, y),
                                    size = Size((x1 - x0).coerceAtLeast(1.5f), noteBarH)
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                // Flat bar for Text, Shape, 3D, Group
            }
        }

        // Keyframe diamonds along bottom edge of clip
        if (keyframeTimes.isNotEmpty() && layer.durationMs > 0L) {
            val diamondHalf = 2.5.dp.toPx()
            val diamondY = (size.height - diamondHalf - 2.dp.toPx()).coerceAtLeast(diamondHalf)
            keyframeTimes.forEach { kfProjectMs ->
                val localOffsetMs = kfProjectMs - layer.startTimeMs
                val kfX = offsetDelta + (localOffsetMs * safePxPerMs)
                if (kfX in -diamondHalf..(size.width + diamondHalf)) {
                    val path = Path().apply {
                        moveTo(kfX, diamondY - diamondHalf)
                        lineTo(kfX + diamondHalf, diamondY)
                        lineTo(kfX, diamondY + diamondHalf)
                        lineTo(kfX - diamondHalf, diamondY)
                        close()
                    }
                    drawPath(path, color = Color(0xFFFFD54F))
                }
            }
        }
    }
}
