package com.dylnezx.matcha.animator.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.util.Log
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.computeSceneDurationMs
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import com.dylnezx.matcha.animator.engine.render.VideoFrameSource
import com.dylnezx.matcha.animator.ui.editor.export.InterpolationMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream

/**
 * Exports an Android Motion Photo 1.0 compliant `.jpg` (`*_MP.jpg`):
 * Primary JPEG frame + XMP `Camera:MotionPhoto` / `Container:Directory` APP1 metadata + appended MP4 video.
 * Spec: https://developer.android.com/media/platform/motion-photo-format
 */
class MotionPhotoExporter(private val context: Context) {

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
            val tempMp4File = File(context.cacheDir, "motion_photo_${System.nanoTime()}.mp4")
            try {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                onProgress(0.02f)

                val scene = project.scenes.firstOrNull()
                val layers = scene?.layers ?: emptyList()
                val durationMs = if (layers.isNotEmpty()) {
                    computeSceneDurationMs(layers)
                } else {
                    scene?.durationMs ?: 5000L
                }
                val stillTimeMs = (durationMs / 2L).coerceAtLeast(0L)
                val presentationTimestampUs = stillTimeMs * 1000L

                val encWidth = (targetWidth and 1.inv()).coerceAtLeast(2)
                val encHeight = (targetHeight and 1.inv()).coerceAtLeast(2)

                // 1. Render primary still frame at midpoint -> JPEG
                val stillJpegBytes = renderStillJpeg(
                    project = project,
                    stillTimeMs = stillTimeMs,
                    width = encWidth,
                    height = encHeight
                )
                onProgress(0.15f)

                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")

                // 2. Encode MP4 motion trailer to temp file
                Mp4Exporter(context).exportSync(
                    project = project,
                    targetWidth = encWidth,
                    targetHeight = encHeight,
                    interpolationMode = interpolationMode,
                    outputUri = Uri.fromFile(tempMp4File),
                    onProgress = { p -> onProgress(0.15f + p * 0.75f) },
                    targetFps = targetFps,
                    bitsPerPixel = bitsPerPixel,
                    codec = codec,
                    videoBitrateBps = videoBitrateBps,
                    audioBitrateBps = audioBitrateBps,
                    isCancelled = isCancelled
                )

                val mp4Length = tempMp4File.length()
                require(mp4Length > 0L) { "Motion photo video track is empty" }

                // 3. Inject Motion Photo XMP APP1 into JPEG and append MP4 bytes
                val xmp = buildMotionPhotoXmp(
                    mp4ByteLength = mp4Length,
                    presentationTimestampUs = presentationTimestampUs
                )
                val taggedJpeg = injectXmpApp1(stillJpegBytes, xmp)

                val outStream = if (outputUri.scheme == "file" && !outputUri.path.isNullOrBlank()) {
                    File(outputUri.path!!).outputStream()
                } else {
                    context.contentResolver.openOutputStream(outputUri)
                        ?: throw IllegalStateException("Could not open output stream")
                }

                outStream.use { out ->
                    out.write(taggedJpeg)
                    FileInputStream(tempMp4File).use { mp4In ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                            val read = mp4In.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                        }
                    }
                    out.flush()
                }

                onProgress(1f)
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("MotionPhotoExporter", "Motion photo export failed", e)
                }
                onError(e)
            } finally {
                try {
                    if (tempMp4File.exists()) tempMp4File.delete()
                } catch (_: Exception) {}
            }
        }, "matcha-motion-photo-exporter").start()
    }

    private fun renderStillJpeg(
        project: Project,
        stillTimeMs: Long,
        width: Int,
        height: Int
    ): ByteArray {
        val scene = project.scenes.firstOrNull()
        val layers = scene?.layers ?: emptyList()
        val leafLayers = layers.flattenLeafLayers()
        val bitmapCache = mutableMapOf<String, Bitmap>()
        val videoSources = mutableMapOf<String, VideoFrameSource>()
        val videoMaxEdge = maxOf(project.width, project.height).coerceAtLeast(maxOf(width, height))
        var stillBitmap: Bitmap? = null

        try {
            FrameRenderer.setContext(context)
            leafLayers.filterIsInstance<MediaLayer>().forEach { layer ->
                if (layer.uri.isBlank()) return@forEach
                try {
                    val uri = Uri.parse(layer.uri)
                    var loaded: Bitmap? = null
                    try {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            loaded = BitmapFactory.decodeStream(stream)
                        }
                    } catch (_: Exception) {}
                    if (loaded != null) {
                        bitmapCache[layer.uri] = loaded!!
                    } else if (!videoSources.containsKey(layer.uri)) {
                        videoSources[layer.uri] = VideoFrameSource(
                            context = context,
                            uri = uri,
                            maxEdge = videoMaxEdge
                        )
                    }
                } catch (e: Exception) {
                    Log.e("MotionPhotoExporter", "Failed to load media for still: ${layer.uri}", e)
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

            val opaqueBg = if (Color.alpha(project.backgroundColor) == 255) {
                project.backgroundColor
            } else {
                Color.BLACK
            }
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            stillBitmap = bmp
            bmp.eraseColor(opaqueBg)
            Mp4Exporter.renderScaledScene(
                target = Canvas(bmp),
                layers = layers,
                curTimeMs = stillTimeMs,
                projectWidth = project.width,
                projectHeight = project.height,
                targetWidth = width,
                targetHeight = height,
                bitmapCache = bitmapCache,
                videoFrameProvider = { uri, ms -> videoSources[uri]?.frameAtBlocking(ms) },
                videoFullSizeProvider = { uri ->
                    videoSources[uri]?.let { src ->
                        if (src.fullWidth > 0 && src.fullHeight > 0) src.fullWidth to src.fullHeight else null
                    }
                },
                backgroundColor = project.backgroundColor,
                projectBpm = project.bpm,
                beatsEnabled = project.beatsAndMeasuresEnabled
            )

            val baos = ByteArrayOutputStream()
            check(bmp.compress(Bitmap.CompressFormat.JPEG, 95, baos)) {
                "Failed to compress Motion Photo still image to JPEG"
            }
            return baos.toByteArray()
        } finally {
            try { stillBitmap?.recycle() } catch (_: Exception) {}
            bitmapCache.values.forEach { try { it.recycle() } catch (_: Exception) {} }
            videoSources.values.forEach { try { it.release() } catch (_: Exception) {} }
            EffectInstanceCache.clearScope("export")
        }
    }

    companion object {
        private const val XMP_APP1_HEADER = "http://ns.adobe.com/xap/1.0/\u0000"

        fun buildMotionPhotoXmp(
            mp4ByteLength: Long,
            presentationTimestampUs: Long
        ): String {
            return buildString {
                append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"Adobe XMP Core 5.1.0-jc003\">")
                append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">")
                append("<rdf:Description rdf:about=\"\"")
                append(" xmlns:Camera=\"http://ns.google.com/photos/1.0/camera/\"")
                append(" xmlns:Container=\"http://ns.google.com/photos/1.0/container/\"")
                append(" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"")
                append(" Camera:MotionPhoto=\"1\"")
                append(" Camera:MotionPhotoVersion=\"1\"")
                append(" Camera:MotionPhotoPresentationTimestampUs=\"").append(presentationTimestampUs).append("\">")
                append("<Container:Directory>")
                append("<rdf:Seq>")
                append("<rdf:li rdf:parseType=\"Resource\">")
                append("<Container:Item Item:Mime=\"image/jpeg\" Item:Semantic=\"Primary\" Item:Length=\"0\" Item:Padding=\"0\"/>")
                append("</rdf:li>")
                append("<rdf:li rdf:parseType=\"Resource\">")
                append("<Container:Item Item:Mime=\"video/mp4\" Item:Semantic=\"MotionPhoto\" Item:Length=\"")
                append(mp4ByteLength)
                append("\" Item:Padding=\"0\"/>")
                append("</rdf:li>")
                append("</rdf:Seq>")
                append("</Container:Directory>")
                append("</rdf:Description>")
                append("</rdf:RDF>")
                append("</x:xmpmeta>")
            }
        }

        fun injectXmpApp1(jpegBytes: ByteArray, xmpXml: String): ByteArray {
            require(
                jpegBytes.size >= 4 &&
                    (jpegBytes[0].toInt() and 0xFF) == 0xFF &&
                    (jpegBytes[1].toInt() and 0xFF) == 0xD8
            ) { "Invalid JPEG stream: missing SOI marker" }

            // Place APP1 XMP right after APP0 (0xFFE0) if present, otherwise immediately after SOI (2)
            var insertPos = 2
            if (insertPos + 4 <= jpegBytes.size &&
                (jpegBytes[insertPos].toInt() and 0xFF) == 0xFF &&
                (jpegBytes[insertPos + 1].toInt() and 0xFF) == 0xE0
            ) {
                val app0Len = ((jpegBytes[insertPos + 2].toInt() and 0xFF) shl 8) or
                    (jpegBytes[insertPos + 3].toInt() and 0xFF)
                if (insertPos + 2 + app0Len <= jpegBytes.size) {
                    insertPos += 2 + app0Len
                }
            }

            val headerBytes = XMP_APP1_HEADER.toByteArray(Charsets.US_ASCII)
            val xmlBytes = xmpXml.toByteArray(Charsets.UTF_8)
            val segmentLength = 2 + headerBytes.size + xmlBytes.size
            require(segmentLength <= 0xFFFF) { "XMP APP1 payload exceeds 64KB JPEG limit" }

            val out = ByteArrayOutputStream(jpegBytes.size + 2 + segmentLength)
            out.write(jpegBytes, 0, insertPos)
            out.write(0xFF)
            out.write(0xE1)
            out.write((segmentLength ushr 8) and 0xFF)
            out.write(segmentLength and 0xFF)
            out.write(headerBytes)
            out.write(xmlBytes)
            out.write(jpegBytes, insertPos, jpegBytes.size - insertPos)
            return out.toByteArray()
        }

        fun buildMotionPhotoBytes(
            jpegBytes: ByteArray,
            mp4Bytes: ByteArray,
            presentationTimestampUs: Long
        ): ByteArray {
            val xmp = buildMotionPhotoXmp(
                mp4ByteLength = mp4Bytes.size.toLong(),
                presentationTimestampUs = presentationTimestampUs
            )
            val taggedJpeg = injectXmpApp1(jpegBytes, xmp)
            val combined = ByteArray(taggedJpeg.size + mp4Bytes.size)
            System.arraycopy(taggedJpeg, 0, combined, 0, taggedJpeg.size)
            System.arraycopy(mp4Bytes, 0, combined, taggedJpeg.size, mp4Bytes.size)
            return combined
        }
    }
}
