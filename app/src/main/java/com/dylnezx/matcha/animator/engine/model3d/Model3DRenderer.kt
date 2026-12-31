package com.dylnezx.matcha.animator.engine.model3d

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

data class TexturePixelData(
    val width: Int,
    val height: Int,
    val pixels: IntArray
)

object Texture3DCache {
    private const val TAG = "Texture3DCache"
    private const val MAX_TEX_DIM = 512
    const val SOLID_TEXTURE = "solid"

    private val texCache = ConcurrentHashMap<String, TexturePixelData>()
    private val failedTex = ConcurrentHashMap<String, Boolean>()
    private val copySeq = AtomicLong(0L)

    fun getTexturePixels(context: Context?, textureUri: String?): TexturePixelData? {
        if (textureUri.isNullOrBlank() || textureUri == SOLID_TEXTURE) return null
        texCache[textureUri]?.let { return it }
        if (failedTex.containsKey(textureUri)) return null

        val bmp: Bitmap? = when (textureUri) {
            "preset:checker" -> generateCheckerBitmap()
            "preset:matcha_grid" -> generateMatchaGridBitmap()
            "preset:uv_rainbow" -> generateUvRainbowBitmap()
            else -> decodeUriBitmap(context, textureUri)
        }

        if (bmp == null) {
            failedTex[textureUri] = true
            return null
        }

        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val data = TexturePixelData(w, h, pixels)
        texCache[textureUri] = data
        return data
    }

    fun getPreviewBitmap(context: Context?, textureUri: String?): Bitmap? {
        val data = getTexturePixels(context, textureUri) ?: return null
        return Bitmap.createBitmap(data.pixels, data.width, data.height, Bitmap.Config.ARGB_8888)
    }

    fun invalidate(textureUri: String) {
        texCache.remove(textureUri)
        failedTex.remove(textureUri)
    }

    fun copyTextureToInternalStorage(
        context: Context,
        sourceUri: Uri,
        layerId: String,
        partName: String? = null
    ): String {
        val dir = File(context.filesDir, "textures_3d").apply { mkdirs() }
        val safePart = partName
            ?.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            ?.take(24)
            ?.takeIf { it.isNotEmpty() }
            ?.let { "_$it" }
            ?: ""
        val seq = copySeq.incrementAndGet()
        val destFile = File(dir, "${layerId}${safePart}_${System.currentTimeMillis()}_${seq}.png")

        val decoded = decodeUriBitmap(context, sourceUri.toString())
            ?: throw IllegalStateException("Could not decode selected texture image")

        destFile.outputStream().use { out ->
            decoded.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        val fileUri = Uri.fromFile(destFile).toString()
        val pixels = IntArray(decoded.width * decoded.height)
        decoded.getPixels(pixels, 0, decoded.width, 0, 0, decoded.width, decoded.height)
        texCache[fileUri] = TexturePixelData(decoded.width, decoded.height, pixels)
        return fileUri
    }

    private fun decodeUriBitmap(context: Context?, uriString: String): Bitmap? {
        return try {
            val uri = Uri.parse(uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (uriString.startsWith("file://")) {
                val path = uri.path ?: return null
                BitmapFactory.decodeFile(path, bounds)
                bounds.inSampleSize = calcSampleSize(bounds.outWidth, bounds.outHeight, MAX_TEX_DIM)
                bounds.inJustDecodeBounds = false
                BitmapFactory.decodeFile(path, bounds)
            } else {
                val ctx = context ?: return null
                ctx.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                bounds.inSampleSize = calcSampleSize(bounds.outWidth, bounds.outHeight, MAX_TEX_DIM)
                bounds.inJustDecodeBounds = false
                ctx.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode texture bitmap: $uriString", e)
            null
        }
    }

    private fun calcSampleSize(w: Int, h: Int, maxDim: Int): Int {
        var sample = 1
        while ((w / sample) > maxDim * 2 || (h / sample) > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    private fun generateCheckerBitmap(): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val pLight = Paint().apply { color = Color.rgb(240, 244, 236) }
        val pDark = Paint().apply { color = Color.rgb(72, 98, 56) }
        val cell = size / 8
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val p = if ((x + y) % 2 == 0) pLight else pDark
                c.drawRect((x * cell).toFloat(), (y * cell).toFloat(), ((x + 1) * cell).toFloat(), ((y + 1) * cell).toFloat(), p)
            }
        }
        return bmp
    }

    private fun generateMatchaGridBitmap(): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(24, 34, 20))
        val pLine = Paint().apply {
            color = Color.rgb(136, 169, 110)
            strokeWidth = 3f
            isAntiAlias = true
        }
        val step = size / 8f
        for (i in 0..8) {
            val pos = i * step
            c.drawLine(pos, 0f, pos, size.toFloat(), pLine)
            c.drawLine(0f, pos, size.toFloat(), pos, pLine)
        }
        val pBorder = Paint().apply {
            color = Color.rgb(197, 225, 165)
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        c.drawRect(3f, 3f, size - 3f, size - 3f, pBorder)
        return bmp
    }

    private fun generateUvRainbowBitmap(): Bitmap {
        val size = 256
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val v = y.toFloat() / (size - 1)
            for (x in 0 until size) {
                val u = x.toFloat() / (size - 1)
                val r = (u * 255f).toInt().coerceIn(0, 255)
                val g = ((1f - v) * 255f).toInt().coerceIn(0, 255)
                val b = (((1f - u) * 0.5f + v * 0.5f) * 255f).toInt().coerceIn(0, 255)
                pixels[y * size + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}

object Model3DRenderer {

    private data class RenderCacheKey(
        val meshHash: Int,
        val rotX: Int,
        val rotY: Int,
        val rotZ: Int,
        val scale: Int,
        val fov: Int,
        val texUri: String?,
        val partTexturesKey: String,
        val baseColor: Int,
        val lighting: Boolean,
        val wireframe: Boolean,
        val doubleSided: Boolean,
        val size: Int
    )

    private val frameCache = object : LruCache<RenderCacheKey, Bitmap>(16) {}

    private class RasterBuffers(val size: Int) {
        val pixels = IntArray(size * size)
        val zBuffer = FloatArray(size * size)
    }

    private val threadBuffers = ThreadLocal<RasterBuffers>()

    private fun getBuffers(size: Int): RasterBuffers {
        val existing = threadBuffers.get()
        if (existing != null && existing.size == size) {
            return existing
        }
        val created = RasterBuffers(size)
        threadBuffers.set(created)
        return created
    }

    fun renderModelToBitmap(
        context: Context?,
        layer: Model3DLayer,
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        modelScale: Float,
        renderSize: Int = 512
    ): Bitmap? {
        val mesh = ObjMeshCache.getMesh(context, layer.objUri) ?: return null
        val defaultTexData = Texture3DCache.getTexturePixels(context, layer.textureUri)
        val partTexturesKey = if (layer.partTextures.isEmpty()) {
            ""
        } else {
            mesh.parts.joinToString("|") { part ->
                val uri = layer.partTextures[part.name]
                if (uri != null) "${part.name}=$uri" else ""
            }
        }

        val key = RenderCacheKey(
            meshHash = mesh.meshHash,
            rotX = (rotXDeg * 10f).toInt(),
            rotY = (rotYDeg * 10f).toInt(),
            rotZ = (rotZDeg * 10f).toInt(),
            scale = (modelScale * 100f).toInt(),
            fov = layer.fov.toInt(),
            texUri = layer.textureUri,
            partTexturesKey = partTexturesKey,
            baseColor = layer.baseColor,
            lighting = layer.enableLighting,
            wireframe = layer.wireframe,
            doubleSided = layer.doubleSided,
            size = renderSize
        )

        synchronized(frameCache) {
            frameCache.get(key)?.let { cached ->
                if (!cached.isRecycled) return cached
            }
        }

        val partTexData = Array<TexturePixelData?>(mesh.parts.size) { idx ->
            val partName = mesh.parts[idx].name
            val overrideUri = layer.partTextures[partName]
            when {
                overrideUri == null -> defaultTexData
                overrideUri == Texture3DCache.SOLID_TEXTURE || overrideUri.isBlank() -> null
                else -> Texture3DCache.getTexturePixels(context, overrideUri) ?: defaultTexData
            }
        }

        val bitmap = rasterize(
            mesh = mesh,
            defaultTexData = defaultTexData,
            partTexData = partTexData,
            rotXDeg = rotXDeg,
            rotYDeg = rotYDeg,
            rotZDeg = rotZDeg,
            modelScale = modelScale.coerceIn(0.1f, 3.5f),
            fovDeg = layer.fov.coerceIn(15f, 100f),
            baseColor = layer.baseColor,
            enableLighting = layer.enableLighting,
            wireframe = layer.wireframe,
            doubleSided = layer.doubleSided,
            size = renderSize
        )

        synchronized(frameCache) {
            frameCache.put(key, bitmap)
        }
        return bitmap
    }

    private fun rasterize(
        mesh: ObjMesh,
        defaultTexData: TexturePixelData?,
        partTexData: Array<TexturePixelData?>,
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        modelScale: Float,
        fovDeg: Float,
        baseColor: Int,
        enableLighting: Boolean,
        wireframe: Boolean,
        doubleSided: Boolean,
        size: Int
    ): Bitmap {
        val bufs = getBuffers(size)
        val pixels = bufs.pixels
        val zBuf = bufs.zBuffer
        pixels.fill(0) // Transparent background
        zBuf.fill(0f) // Stores 1/zCam; larger = closer

        // Euler rotation matrix R = Rz * Ry * Rx
        val rx = Math.toRadians(rotXDeg.toDouble())
        val ry = Math.toRadians(rotYDeg.toDouble())
        val rz = Math.toRadians(rotZDeg.toDouble())
        val cx = cos(rx).toFloat(); val sx = sin(rx).toFloat()
        val cy = cos(ry).toFloat(); val sy = sin(ry).toFloat()
        val cz = cos(rz).toFloat(); val sz = sin(rz).toFloat()

        val m00 = cz * cy
        val m01 = cz * sy * sx - sz * cx
        val m02 = cz * sy * cx + sz * sx
        val m10 = sz * cy
        val m11 = sz * sy * sx + cz * cx
        val m12 = sz * sy * cx - cz * sx
        val m20 = -sy
        val m21 = cy * sx
        val m22 = cy * cx

        val halfFovRad = Math.toRadians((fovDeg * 0.5f).toDouble())
        val camDist = (1.0 / tan(halfFovRad)).toFloat().coerceIn(1.3f, 8.0f) + 1.15f
        val projBase = size * 0.36f * (camDist - 1.15f)
        val halfSize = size * 0.5f

        // Directional light vector (top-front-right)
        val lightLen = sqrt(0.35f * 0.35f + 0.65f * 0.65f + 0.75f * 0.75f)
        val lx = 0.35f / lightLen
        val ly = 0.65f / lightLen
        val lz = 0.75f / lightLen

        val baseR = Color.red(baseColor)
        val baseG = Color.green(baseColor)
        val baseB = Color.blue(baseColor)
        val baseA = Color.alpha(baseColor)

        val pos = mesh.positions
        val uvs = mesh.uvs
        val norms = mesh.normals
        val triPartIndices = mesh.triPartIndices
        val triCount = mesh.triCount

        val wireEdges = if (wireframe) FloatArray(triCount * 12) else null
        var wireEdgeFloats = 0

        for (t in 0 until triCount) {
            val pIdx = t * 9
            val uIdx = t * 6
            val triPartIdx = if (t < triPartIndices.size) triPartIndices[t] else 0
            val texData = if (triPartIdx in partTexData.indices) partTexData[triPartIdx] else defaultTexData
            val texPixels = texData?.pixels
            val texW = texData?.width ?: 0
            val texH = texData?.height ?: 0

            // Transform vertices
            val vx0 = pos[pIdx]; val vy0 = pos[pIdx + 1]; val vz0 = pos[pIdx + 2]
            val vx1 = pos[pIdx + 3]; val vy1 = pos[pIdx + 4]; val vz1 = pos[pIdx + 5]
            val vx2 = pos[pIdx + 6]; val vy2 = pos[pIdx + 7]; val vz2 = pos[pIdx + 8]

            val rx0 = (m00 * vx0 + m01 * vy0 + m02 * vz0) * modelScale
            val ry0 = (m10 * vx0 + m11 * vy0 + m12 * vz0) * modelScale
            val rz0 = (m20 * vx0 + m21 * vy0 + m22 * vz0) * modelScale

            val rx1 = (m00 * vx1 + m01 * vy1 + m02 * vz1) * modelScale
            val ry1 = (m10 * vx1 + m11 * vy1 + m12 * vz1) * modelScale
            val rz1 = (m20 * vx1 + m21 * vy1 + m22 * vz1) * modelScale

            val rx2 = (m00 * vx2 + m01 * vy2 + m02 * vz2) * modelScale
            val ry2 = (m10 * vx2 + m11 * vy2 + m12 * vz2) * modelScale
            val rz2 = (m20 * vx2 + m21 * vy2 + m22 * vz2) * modelScale

            val zc0 = camDist - rz0
            val zc1 = camDist - rz1
            val zc2 = camDist - rz2
            if (zc0 <= 0.15f || zc1 <= 0.15f || zc2 <= 0.15f) continue

            val iz0 = 1f / zc0
            val iz1 = 1f / zc1
            val iz2 = 1f / zc2

            // Screen coordinates (negate Y for screen Y-down)
            val sx0 = halfSize + rx0 * projBase * iz0
            val sy0 = halfSize - ry0 * projBase * iz0
            val sx1 = halfSize + rx1 * projBase * iz1
            val sy1 = halfSize - ry1 * projBase * iz1
            val sx2 = halfSize + rx2 * projBase * iz2
            val sy2 = halfSize - ry2 * projBase * iz2

            val area = (sx1 - sx0) * (sy2 - sy0) - (sx2 - sx0) * (sy1 - sy0)
            if (abs(area) < 0.05f) continue
            // Note: because screen Y is flipped, front-facing CCW in world space has area < 0
            if (!doubleSided && area > 0f) continue

            if (wireEdges != null) {
                wireEdges[wireEdgeFloats++] = sx0; wireEdges[wireEdgeFloats++] = sy0
                wireEdges[wireEdgeFloats++] = sx1; wireEdges[wireEdgeFloats++] = sy1
                wireEdges[wireEdgeFloats++] = sx1; wireEdges[wireEdgeFloats++] = sy1
                wireEdges[wireEdgeFloats++] = sx2; wireEdges[wireEdgeFloats++] = sy2
                wireEdges[wireEdgeFloats++] = sx2; wireEdges[wireEdgeFloats++] = sy2
                wireEdges[wireEdgeFloats++] = sx0; wireEdges[wireEdgeFloats++] = sy0
            }

            // Compute lighting factor
            val lightFactor = if (enableLighting) {
                val anx = (norms[pIdx] + norms[pIdx + 3] + norms[pIdx + 6]) / 3f
                val any = (norms[pIdx + 1] + norms[pIdx + 4] + norms[pIdx + 7]) / 3f
                val anz = (norms[pIdx + 2] + norms[pIdx + 5] + norms[pIdx + 8]) / 3f
                val rnx = m00 * anx + m01 * any + m02 * anz
                val rny = m10 * anx + m11 * any + m12 * anz
                val rnz = m20 * anx + m21 * any + m22 * anz
                val rawDot = rnx * lx + rny * ly + rnz * lz
                val diff = if (doubleSided) abs(rawDot) else rawDot.coerceAtLeast(0f)
                (0.38f + 0.62f * diff).coerceIn(0.25f, 1.05f)
            } else {
                1.0f
            }

            // Bounding box clamped to output bitmap
            val minX = max(0, floor(min(sx0, min(sx1, sx2))).toInt())
            val maxX = min(size - 1, ceil(max(sx0, max(sx1, sx2))).toInt())
            val minY = max(0, floor(min(sy0, min(sy1, sy2))).toInt())
            val maxY = min(size - 1, ceil(max(sy0, max(sy1, sy2))).toInt())
            if (minX > maxX || minY > maxY) continue

            val sign = if (area >= 0f) 1f else -1f
            val invArea = 1f / abs(area)

            val u0z = uvs[uIdx] * iz0; val v0z = uvs[uIdx + 1] * iz0
            val u1z = uvs[uIdx + 2] * iz1; val v1z = uvs[uIdx + 3] * iz1
            val u2z = uvs[uIdx + 4] * iz2; val v2z = uvs[uIdx + 5] * iz2

            // Solid shaded color if no texture
            val solidShadedColor = if (texPixels == null) {
                val sr = (baseR * lightFactor).toInt().coerceIn(0, 255)
                val sg = (baseG * lightFactor).toInt().coerceIn(0, 255)
                val sb = (baseB * lightFactor).toInt().coerceIn(0, 255)
                (baseA shl 24) or (sr shl 16) or (sg shl 8) or sb
            } else 0

            val e01dx = (sy0 - sy1) * sign; val e01dy = (sx1 - sx0) * sign
            val e12dx = (sy1 - sy2) * sign; val e12dy = (sx2 - sx1) * sign
            val e20dx = (sy2 - sy0) * sign; val e20dy = (sx0 - sx2) * sign

            val startPx = minX + 0.5f
            val startPy = minY + 0.5f

            var rowW0 = ((sx2 - sx1) * (startPy - sy1) - (sy2 - sy1) * (startPx - sx1)) * sign
            var rowW1 = ((sx0 - sx2) * (startPy - sy2) - (sy0 - sy2) * (startPx - sx2)) * sign
            var rowW2 = ((sx1 - sx0) * (startPy - sy0) - (sy1 - sy0) * (startPx - sx0)) * sign

            for (py in minY..maxY) {
                var w0 = rowW0
                var w1 = rowW1
                var w2 = rowW2
                val rowOffset = py * size

                for (px in minX..maxX) {
                    if (w0 >= -0.001f && w1 >= -0.001f && w2 >= -0.001f) {
                        val b0 = w0 * invArea
                        val b1 = w1 * invArea
                        val b2 = w2 * invArea
                        val iz = b0 * iz0 + b1 * iz1 + b2 * iz2
                        val pOffset = rowOffset + px

                        if (iz > zBuf[pOffset]) {
                            zBuf[pOffset] = iz
                            if (texPixels != null) {
                                val z = 1f / iz
                                val rawU = (b0 * u0z + b1 * u1z + b2 * u2z) * z
                                val rawV = (b0 * v0z + b1 * v1z + b2 * v2z) * z
                                // Wrap UVs into [0, 1) and flip V for Bitmap top-down coordinates
                                val u = rawU - floor(rawU)
                                val v = 1f - (rawV - floor(rawV))
                                val tu = (u * (texW - 1)).toInt().coerceIn(0, texW - 1)
                                val tv = (v * (texH - 1)).toInt().coerceIn(0, texH - 1)
                                val texel = texPixels[tv * texW + tu]
                                val ta = (texel ushr 24) and 0xFF
                                val tr = (((texel ushr 16) and 0xFF) * lightFactor).toInt().coerceIn(0, 255)
                                val tg = (((texel ushr 8) and 0xFF) * lightFactor).toInt().coerceIn(0, 255)
                                val tb = ((texel and 0xFF) * lightFactor).toInt().coerceIn(0, 255)
                                pixels[pOffset] = (ta shl 24) or (tr shl 16) or (tg shl 8) or tb
                            } else {
                                pixels[pOffset] = solidShadedColor
                            }
                        }
                    }
                    w0 += e12dx
                    w1 += e20dx
                    w2 += e01dx
                }
                rowW0 += e12dy
                rowW1 += e20dy
                rowW2 += e01dy
            }
        }

        val outBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        outBitmap.setPixels(pixels, 0, size, 0, 0, size, size)

        if (wireframe && wireEdges != null && wireEdgeFloats > 0) {
            val c = Canvas(outBitmap)
            val wirePaint = Paint().apply {
                color = Color.argb(210, 220, 255, 190)
                strokeWidth = 1.5f
                isAntiAlias = true
                style = Paint.Style.STROKE
            }
            c.drawLines(wireEdges, 0, wireEdgeFloats, wirePaint)
        }

        return outBitmap
    }
}
