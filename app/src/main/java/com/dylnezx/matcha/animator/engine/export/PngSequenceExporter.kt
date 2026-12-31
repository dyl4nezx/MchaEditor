package com.dylnezx.matcha.animator.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PngSequenceExporter(private val context: Context) {

    fun export(
        project: Project,
        outputUri: Uri,
        onProgress: (Float) -> Unit,
        onComplete: () -> Unit,
        onError: (Exception) -> Unit,
        isCancelled: () -> Boolean = { false }
    ) {
        Thread {
            val retrieverCache = mutableMapOf<String, MediaMetadataRetriever>()
            var zipOut: ZipOutputStream? = null
            try {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                FrameRenderer.setContext(context)
                val outputStream = context.contentResolver.openOutputStream(outputUri)
                    ?: throw IllegalStateException("Cannot open output stream for PNG Zip")

                zipOut = ZipOutputStream(outputStream)

                val scene = project.scenes.firstOrNull()
                val layers = scene?.layers ?: emptyList()
                val durationMs = if (layers.isNotEmpty()) {
                    com.dylnezx.matcha.animator.data.model.computeSceneDurationMs(layers)
                } else {
                    scene?.durationMs ?: 5000L
                }
                val fps = project.fps.coerceAtLeast(1)
                val totalFrames = ((durationMs * fps) / 1000).toInt().coerceAtLeast(1)

                val width = project.width
                val height = project.height

                // Cache bitmaps & retrievers
                val bitmapCache = mutableMapOf<String, Bitmap>()
                layers.flattenLeafLayers().filterIsInstance<MediaLayer>().forEach { layer ->
                    try {
                        val uri = Uri.parse(layer.uri)
                        var loaded: Bitmap? = null
                        try {
                            val inputStream = context.contentResolver.openInputStream(uri)
                            loaded = BitmapFactory.decodeStream(inputStream)
                            inputStream?.close()
                        } catch (e: Exception) {}
                        if (loaded != null) {
                            bitmapCache[layer.uri] = loaded
                        } else {
                            val retriever = MediaMetadataRetriever()
                            retriever.setDataSource(context, uri)
                            retrieverCache[layer.uri] = retriever
                        }
                    } catch (e: Exception) {
                        Log.e("PngSequenceExporter", "Error caching media ${layer.uri}", e)
                    }
                }
                AudioAnalysisCache.ensureAllWaveformSourcesAnalyzed(context, layers)

                val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(frameBitmap)

                for (f in 0 until totalFrames) {
                    if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                    val curTimeMs = (f * 1000L) / fps
                    frameBitmap.eraseColor(Color.TRANSPARENT)

                    FrameRenderer.renderFrame(
                        canvas = canvas,
                        layers = layers,
                        curTimeMs = curTimeMs,
                        projWidth = width,
                        projHeight = height,
                        bitmapCache = bitmapCache,
                        videoFrameProvider = { uri, timeMs ->
                            val timeUs = timeMs.coerceAtLeast(0L) * 1000L
                            retrieverCache[uri]?.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                                ?: retrieverCache[uri]?.getFrameAtTime(timeUs)
                        },
                        selectedLayerId = null,
                        isExport = true,
                        scope = "export",
                        backgroundColor = project.backgroundColor,
                        projectBpm = project.bpm,
                        beatsEnabled = project.beatsAndMeasuresEnabled
                    )

                    val fileName = String.format("frame_%04d.png", f + 1)
                    val entry = ZipEntry(fileName)
                    zipOut.putNextEntry(entry)

                    val baos = ByteArrayOutputStream()
                    frameBitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                    zipOut.write(baos.toByteArray())
                    zipOut.closeEntry()

                    onProgress((f + 1).toFloat() / totalFrames)
                }

                zipOut.finish()
                zipOut.close()

                onProgress(1f)
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("PngSequenceExporter", "PNG Export failed", e)
                }
                onError(e)
            } finally {
                try { zipOut?.close() } catch (_: Exception) {}
                retrieverCache.values.forEach { try { it.release() } catch (_: Exception) {} }
                EffectInstanceCache.clearScope("export")
            }
        }.start()
    }
}
