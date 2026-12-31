package com.dylnezx.matcha.animator.data.project

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.effectiveSourceTimeMs
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache
import com.dylnezx.matcha.animator.engine.model3d.ObjMeshCache
import com.dylnezx.matcha.animator.engine.model3d.Texture3DCache
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Memory + disk cache that renders lightweight aspect-accurate thumbnails for recent projects
 * using the app's own [FrameRenderer] pipeline.
 */
object ProjectThumbnailCache {
    private const val TAG = "ProjectThumbnailCache"
    private const val CACHE_DIR_NAME = "project_thumbnails"
    private const val DEFAULT_MAX_EDGE = 240
    private const val MEDIA_DECODE_MAX_EDGE = 480
    private const val JPEG_QUALITY = 88

    private val renderLock = Any()

    private val memoryCache = object : LruCache<String, Bitmap>(64) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: Bitmap, newValue: Bitmap?) {
            // Keep bitmaps unrecycled while Compose may still hold a reference to them.
        }
    }

    internal fun cacheKey(projectId: String, lastEdited: Long): String =
        "${projectId}_$lastEdited"

    internal fun sanitizeId(projectId: String): String =
        projectId.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "project" }

    internal fun computeThumbnailSize(
        projectWidth: Int,
        projectHeight: Int,
        maxEdge: Int = DEFAULT_MAX_EDGE
    ): Pair<Int, Int> {
        val safeW = projectWidth.coerceAtLeast(1)
        val safeH = projectHeight.coerceAtLeast(1)
        val cap = maxEdge.coerceAtLeast(16)
        val longest = maxOf(safeW, safeH)
        if (longest <= cap) {
            return safeW.coerceAtLeast(2) to safeH.coerceAtLeast(2)
        }
        val scale = cap.toFloat() / longest.toFloat()
        return (safeW * scale).toInt().coerceAtLeast(2) to (safeH * scale).toInt().coerceAtLeast(2)
    }

    internal fun pickThumbnailTimeMs(layers: List<Layer>): Long {
        val firstVisual = layers.flattenLeafLayers()
            .filter { it.isVisible && it.durationMs > 0L && it !is AudioLayer && it !is MidiNoteLayer }
            .minByOrNull { it.startTimeMs }
            ?: return 0L
        val offset = minOf(firstVisual.durationMs / 2L, 250L)
        val candidate = firstVisual.startTimeMs + offset
        val maxInside = (firstVisual.startTimeMs + firstVisual.durationMs - 1L).coerceAtLeast(firstVisual.startTimeMs)
        return candidate.coerceIn(firstVisual.startTimeMs, maxInside)
    }

    fun getCached(entity: ProjectEntity): Bitmap? {
        val key = cacheKey(entity.id, entity.lastEdited)
        val bmp = memoryCache.get(key)
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    suspend fun getOrRenderThumbnail(
        context: Context,
        entity: ProjectEntity,
        maxEdge: Int = DEFAULT_MAX_EDGE
    ): Bitmap? = withContext(Dispatchers.IO) {
        val key = cacheKey(entity.id, entity.lastEdited)
        memoryCache.get(key)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val dir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val filePrefix = "${sanitizeId(entity.id)}_"
        val cacheFile = File(dir, "$filePrefix${entity.lastEdited}.jpg")

        if (cacheFile.exists() && cacheFile.length() > 0L) {
            val decoded = runCatching { BitmapFactory.decodeFile(cacheFile.absolutePath) }.getOrNull()
            if (decoded != null) {
                memoryCache.put(key, decoded)
                return@withContext decoded
            }
        }

        // Remove stale versions for this project id
        cleanupStaleFiles(dir, filePrefix, keepFileName = cacheFile.name)

        val rendered = renderEntityThumbnail(context.applicationContext, entity, maxEdge) ?: return@withContext null

        runCatching {
            val tmpFile = File(dir, "${cacheFile.name}.tmp")
            FileOutputStream(tmpFile).use { out ->
                rendered.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (!tmpFile.renameTo(cacheFile)) {
                tmpFile.copyTo(cacheFile, overwrite = true)
                tmpFile.delete()
            }
        }.onFailure {
            Log.w(TAG, "Failed writing thumbnail cache for ${entity.id}", it)
        }

        memoryCache.put(key, rendered)
        rendered
    }

    fun deleteProjectThumbnails(context: Context, projectId: String) {
        val prefix = "${projectId}_"
        synchronized(memoryCache) {
            val snapshot = memoryCache.snapshot()
            for (k in snapshot.keys) {
                if (k.startsWith(prefix)) {
                    memoryCache.remove(k)
                }
            }
        }
        val dir = File(context.cacheDir, CACHE_DIR_NAME)
        if (dir.exists()) {
            val filePrefix = "${sanitizeId(projectId)}_"
            cleanupStaleFiles(dir, filePrefix, keepFileName = null)
        }
    }

    private fun cleanupStaleFiles(dir: File, filePrefix: String, keepFileName: String?) {
        val files = dir.listFiles() ?: return
        for (f in files) {
            if (f.name.startsWith(filePrefix) && f.name != keepFileName) {
                runCatching { f.delete() }
            }
        }
    }

    internal fun renderProjectThumbnailBitmap(
        context: Context?,
        project: Project,
        maxEdge: Int = DEFAULT_MAX_EDGE
    ): Bitmap? {
        val (thumbW, thumbH) = computeThumbnailSize(project.width, project.height, maxEdge)
        val scene = project.scenes.firstOrNull()
        val layers = scene?.layers ?: emptyList()
        val curTimeMs = pickThumbnailTimeMs(layers)

        val decodedMedia = mutableMapOf<String, Bitmap>()
        val fullSizes = mutableMapOf<String, Pair<Int, Int>>()

        if (context != null) {
            val leafLayers = layers.flattenLeafLayers()
            for (layer in leafLayers) {
                if (!layer.isVisible) continue
                if (curTimeMs < layer.startTimeMs || curTimeMs >= layer.startTimeMs + layer.durationMs) continue
                when (layer) {
                    is MediaLayer -> {
                        if (layer.uri.isBlank() || layer.uri.startsWith("missing_") || decodedMedia.containsKey(layer.uri)) {
                            continue
                        }
                        val sourceMs = layer.effectiveSourceTimeMs(curTimeMs)
                        loadMediaFrameForThumbnail(context, layer.uri, sourceMs, MEDIA_DECODE_MAX_EDGE)?.let { (bmp, fullSize) ->
                            decodedMedia[layer.uri] = bmp
                            fullSizes[layer.uri] = fullSize
                        }
                    }
                    is Model3DLayer -> {
                        runCatching {
                            ObjMeshCache.getMesh(context, layer.objUri)
                            if (!layer.textureUri.isNullOrBlank()) {
                                Texture3DCache.getTexturePixels(context, layer.textureUri)
                            }
                            layer.partTextures.values.forEach { partTex ->
                                Texture3DCache.getTexturePixels(context, partTex)
                            }
                        }
                    }
                    else -> Unit
                }
            }
            runCatching { AudioAnalysisCache.ensureAllWaveformSourcesAnalyzed(context, layers) }
        }

        val outBitmap = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.ARGB_8888)
        val opaqueBg = if (Color.alpha(project.backgroundColor) == 255) {
            project.backgroundColor
        } else {
            Color.rgb(20, 20, 22)
        }
        outBitmap.eraseColor(opaqueBg)

        val scope = "thumb_${project.id}"
        return try {
            synchronized(renderLock) {
                if (context != null) {
                    FrameRenderer.setContext(context)
                }
                val canvas = Canvas(outBitmap)
                val scaleX = thumbW.toFloat() / project.width.coerceAtLeast(1).toFloat()
                val scaleY = thumbH.toFloat() / project.height.coerceAtLeast(1).toFloat()
                canvas.save()
                canvas.scale(scaleX, scaleY)
                try {
                    FrameRenderer.renderFrame(
                        canvas = canvas,
                        layers = layers,
                        curTimeMs = curTimeMs,
                        projWidth = project.width.coerceAtLeast(1),
                        projHeight = project.height.coerceAtLeast(1),
                        bitmapCache = emptyMap(),
                        videoFrameProvider = { uri, _ -> decodedMedia[uri] },
                        videoFullSizeProvider = { uri -> fullSizes[uri] },
                        selectedLayerId = null,
                        isExport = true,
                        scope = scope,
                        backgroundColor = opaqueBg,
                        projectBpm = project.bpm,
                        beatsEnabled = project.beatsAndMeasuresEnabled
                    )
                } finally {
                    canvas.restore()
                    EffectInstanceCache.clearScope(scope)
                }
            }
            outBitmap
        } catch (t: Throwable) {
            Log.w(TAG, "Failed rendering thumbnail for project ${project.id}", t)
            runCatching { outBitmap.recycle() }
            null
        } finally {
            decodedMedia.values.forEach { bmp ->
                runCatching { if (!bmp.isRecycled) bmp.recycle() }
            }
            decodedMedia.clear()
        }
    }

    private fun renderEntityThumbnail(
        context: Context,
        entity: ProjectEntity,
        maxEdge: Int
    ): Bitmap? {
        val project = runCatching {
            ProjectSerializer.deserializeProject(
                entity.serializedData,
                fallbackId = entity.id,
                fallbackName = entity.name,
                fallbackW = entity.width,
                fallbackH = entity.height,
                fallbackFps = entity.fps
            )
        }.getOrNull() ?: return null
        return renderProjectThumbnailBitmap(context, project, maxEdge)
    }

    private fun loadMediaFrameForThumbnail(
        context: Context,
        uriString: String,
        sourceTimeMs: Long,
        maxEdge: Int
    ): Pair<Bitmap, Pair<Int, Int>>? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null

        // 1. Try decoding as a still image with inSampleSize
        val imageResult = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openStreamForUri(context, uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val origW = bounds.outWidth
            val origH = bounds.outHeight
            if (origW > 0 && origH > 0) {
                var sample = 1
                while (maxOf(origW / sample, origH / sample) > maxEdge * 2) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = openStreamForUri(context, uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (bmp != null) {
                    bmp to (origW to origH)
                } else {
                    null
                }
            } else {
                null
            }
        }.getOrNull()
        if (imageResult != null) return imageResult

        // 2. Fallback: decode video keyframe at sourceTimeMs
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val fullSize = if (rawW > 0 && rawH > 0) {
                if (rot == 90 || rot == 270) rawH to rawW else rawW to rawH
            } else {
                0 to 0
            }
            val timeUs = sourceTimeMs.coerceAtLeast(0L) * 1000L
            val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(timeUs)
                ?: return null
            val effectiveFull = if (fullSize.first > 0 && fullSize.second > 0) {
                fullSize
            } else {
                frame.width to frame.height
            }
            val maxDim = maxOf(frame.width, frame.height)
            val scaled = if (maxDim > maxEdge && maxEdge > 0) {
                val scale = maxEdge.toFloat() / maxDim.toFloat()
                val dstW = (frame.width * scale).toInt().coerceAtLeast(2)
                val dstH = (frame.height * scale).toInt().coerceAtLeast(2)
                Bitmap.createScaledBitmap(frame, dstW, dstH, true).also {
                    if (it !== frame) frame.recycle()
                }
            } else {
                frame
            }
            scaled to effectiveFull
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun openStreamForUri(context: Context, uri: Uri) =
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            File(uri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }
}
