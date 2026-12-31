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
import java.io.OutputStream

class GifExporter(private val context: Context) {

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
            var outputStream: OutputStream? = null
            try {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                FrameRenderer.setContext(context)
                outputStream = context.contentResolver.openOutputStream(outputUri)
                    ?: throw IllegalStateException("Cannot open output stream for GIF")

                val scene = project.scenes.firstOrNull()
                val layers = scene?.layers ?: emptyList()
                val durationMs = if (layers.isNotEmpty()) {
                    com.dylnezx.matcha.animator.data.model.computeSceneDurationMs(layers)
                } else {
                    scene?.durationMs ?: 5000L
                }
                val fps = project.fps.coerceAtLeast(1)
                val totalFrames = ((durationMs * fps) / 1000).toInt().coerceAtLeast(1)
                val delayCentisecs = (100 / fps).coerceAtLeast(1)

                val width = project.width
                val height = project.height

                // Cache bitmaps and video retrievers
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
                        Log.e("GifExporter", "Error caching media ${layer.uri}", e)
                    }
                }
                AudioAnalysisCache.ensureAllWaveformSourcesAnalyzed(context, layers)

                val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(frameBitmap)

                val encoder = SimpleGifEncoder(outputStream, width, height, delayCentisecs)
                encoder.writeHeader()

                val pixels = IntArray(width * height)

                val opaqueBg = if (Color.alpha(project.backgroundColor) == 255) {
                    project.backgroundColor
                } else {
                    Color.BLACK
                }

                for (f in 0 until totalFrames) {
                    if (isCancelled()) throw java.util.concurrent.CancellationException("Export cancelled")
                    val curTimeMs = (f * 1000L) / fps
                    frameBitmap.eraseColor(opaqueBg)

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

                    frameBitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                    encoder.writeFrame(pixels)

                    onProgress((f + 1).toFloat() / totalFrames)
                }

                encoder.writeFooter()
                outputStream.flush()
                outputStream.close()

                onProgress(1f)
                onComplete()
            } catch (e: Exception) {
                if (e !is java.util.concurrent.CancellationException) {
                    Log.e("GifExporter", "GIF Export failed", e)
                }
                onError(e)
            } finally {
                try { outputStream?.close() } catch (_: Exception) {}
                retrieverCache.values.forEach { try { it.release() } catch (_: Exception) {} }
                EffectInstanceCache.clearScope("export")
            }
        }.start()
    }

    private class SimpleGifEncoder(
        private val out: OutputStream,
        private val width: Int,
        private val height: Int,
        private val delayCentisecs: Int
    ) {
        private val palette = ByteArray(256 * 3)

        init {
            var idx = 0
            // 6x6x6 RGB cube (216 colors)
            for (r in 0..5) {
                for (g in 0..5) {
                    for (b in 0..5) {
                        palette[idx++] = (r * 51).toByte()
                        palette[idx++] = (g * 51).toByte()
                        palette[idx++] = (b * 51).toByte()
                    }
                }
            }
            // 16 grays
            for (i in 0 until 16) {
                val v = (i * 17).toByte()
                palette[idx++] = v
                palette[idx++] = v
                palette[idx++] = v
            }
            // Pad remainder with 0
            while (idx < 256 * 3) {
                palette[idx++] = 0
            }
        }

        fun writeHeader() {
            out.write("GIF89a".toByteArray(Charsets.US_ASCII))
            writeShort(width)
            writeShort(height)
            out.write(0x70) // Global color table flag
            out.write(0)
            out.write(0)

            // Netscape looping extension
            out.write(
                byteArrayOf(
                    0x21.toByte(), 0xFF.toByte(), 0x0B.toByte(),
                    'N'.code.toByte(), 'E'.code.toByte(), 'T'.code.toByte(), 'S'.code.toByte(),
                    'C'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte(), 'E'.code.toByte(),
                    '2'.code.toByte(), '.'.code.toByte(), '0'.code.toByte(),
                    0x03.toByte(), 0x01.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte()
                )
            )
        }

        fun writeFrame(pixels: IntArray) {
            // Graphics Control Extension
            out.write(0x21)
            out.write(0xF9)
            out.write(4)
            out.write(0x04)
            writeShort(delayCentisecs)
            out.write(0)
            out.write(0)

            // Image Descriptor
            out.write(0x2C)
            writeShort(0)
            writeShort(0)
            writeShort(width)
            writeShort(height)
            out.write(0x87) // Local color table, 256 entries

            // Local Color Table
            out.write(palette)

            val indexedPixels = ByteArray(pixels.size)
            for (i in pixels.indices) {
                val argb = pixels[i]
                val r = (argb shr 16) and 0xFF
                val g = (argb shr 8) and 0xFF
                val b = argb and 0xFF
                val rIdx = (r * 5 + 127) / 255
                val gIdx = (g * 5 + 127) / 255
                val bIdx = (b * 5 + 127) / 255
                indexedPixels[i] = (rIdx * 36 + gIdx * 6 + bIdx).toByte()
            }

            writeLzwData(indexedPixels)
        }

        fun writeFooter() {
            out.write(0x3B)
        }

        private fun writeShort(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }

        private fun writeLzwData(indices: ByteArray) {
            val initCodeSize = 8
            out.write(initCodeSize)

            val clearCode = 1 shl initCodeSize
            val eofCode = clearCode + 1

            var codeSize = initCodeSize + 1
            var limitCode = (1 shl codeSize) - 1

            val prefixTable = IntArray(4096) { -1 }
            val suffixTable = IntArray(4096)
            var nextCode = eofCode + 1

            fun resetDict() {
                for (i in prefixTable.indices) prefixTable[i] = -1
                codeSize = initCodeSize + 1
                limitCode = (1 shl codeSize) - 1
                nextCode = eofCode + 1
            }

            var curBit = 0
            var curByte = 0
            val packet = ByteArray(255)
            var packetLen = 0

            fun writeBits(code: Int, bits: Int) {
                var c = code
                var b = bits
                while (b > 0) {
                    curByte = curByte or ((c and 1) shl curBit)
                    curBit++
                    if (curBit == 8) {
                        packet[packetLen++] = curByte.toByte()
                        if (packetLen == 255) {
                            out.write(255)
                            out.write(packet, 0, 255)
                            packetLen = 0
                        }
                        curByte = 0
                        curBit = 0
                    }
                    c = c ushr 1
                    b--
                }
            }

            fun flushBits() {
                if (curBit > 0) {
                    packet[packetLen++] = curByte.toByte()
                    curByte = 0
                    curBit = 0
                }
                if (packetLen > 0) {
                    out.write(packetLen)
                    out.write(packet, 0, packetLen)
                    packetLen = 0
                }
            }

            writeBits(clearCode, codeSize)
            resetDict()

            if (indices.isEmpty()) {
                writeBits(eofCode, codeSize)
                flushBits()
                out.write(0)
                return
            }

            var ent = indices[0].toInt() and 0xFF

            for (i in 1 until indices.size) {
                val c = indices[i].toInt() and 0xFF
                var codeIdx = -1
                for (k in eofCode + 1 until nextCode) {
                    if (prefixTable[k] == ent && suffixTable[k] == c) {
                        codeIdx = k
                        break
                    }
                }

                if (codeIdx != -1) {
                    ent = codeIdx
                } else {
                    writeBits(ent, codeSize)
                    if (nextCode < 4096) {
                        prefixTable[nextCode] = ent
                        suffixTable[nextCode] = c
                        nextCode++
                        if (nextCode > limitCode && codeSize < 12) {
                            codeSize++
                            limitCode = (1 shl codeSize) - 1
                        }
                    } else {
                        writeBits(clearCode, codeSize)
                        resetDict()
                    }
                    ent = c
                }
            }

            writeBits(ent, codeSize)
            writeBits(eofCode, codeSize)
            flushBits()
            out.write(0)
        }
    }
}
