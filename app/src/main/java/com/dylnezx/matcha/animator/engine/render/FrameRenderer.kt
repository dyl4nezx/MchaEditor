package com.dylnezx.matcha.animator.engine.render

import android.content.Context
import android.graphics.*
import android.os.Build
import android.util.Log
import com.dylnezx.matcha.animator.data.font.FontManager
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysis
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCombiner
import com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache
import com.dylnezx.matcha.animator.engine.effects.EffectRegistry
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
import com.dylnezx.matcha.animator.engine.model3d.Model3DRenderer
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.engine.vector.ShapeTools
import org.json.JSONArray

object FrameRenderer {

    private var appContext: Context? = null

    fun setContext(context: Context) {
        appContext = context.applicationContext
    }

    fun getAppContext(): Context? = appContext

    private val bgPaint = Paint().apply {
        color = Color.rgb(20, 20, 22)
    }

    private val layerPaint = Paint().apply {
        isFilterBitmap = true
        isAntiAlias = true
    }

    private val shapeFillPaint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.FILL
    }

    private val shapeStrokePaint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
    }

    private val drawingStrokePaint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 8f
        color = Color.rgb(76, 175, 80)
    }

    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 32f
        isAntiAlias = true
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val pivotPaint = Paint().apply {
        color = Color.rgb(255, 87, 34)
        strokeWidth = 3f
        isAntiAlias = true
    }

    private val pDotPaint = Paint().apply {
        color = Color.rgb(255, 87, 34)
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    fun getBlendMode(blendMode: String, isMask: Boolean): Any? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (isMask || blendMode == "MASK_ALPHA") return android.graphics.BlendMode.DST_IN
            if (blendMode == "MASK_INVERTED") return android.graphics.BlendMode.DST_OUT
            return when (blendMode.uppercase()) {
                "ADD", "LIGHTEN" -> android.graphics.BlendMode.LIGHTEN
                "MULTIPLY" -> android.graphics.BlendMode.MULTIPLY
                "SCREEN" -> android.graphics.BlendMode.SCREEN
                "OVERLAY" -> android.graphics.BlendMode.OVERLAY
                "CLEAR" -> android.graphics.BlendMode.CLEAR
                "SRC" -> android.graphics.BlendMode.SRC
                "DST" -> android.graphics.BlendMode.DST
                "SRC_IN" -> android.graphics.BlendMode.SRC_IN
                "DST_IN" -> android.graphics.BlendMode.DST_IN
                "SRC_OUT" -> android.graphics.BlendMode.SRC_OUT
                "DST_OUT" -> android.graphics.BlendMode.DST_OUT
                "SRC_ATOP" -> android.graphics.BlendMode.SRC_ATOP
                "DST_ATOP" -> android.graphics.BlendMode.DST_ATOP
                "XOR" -> android.graphics.BlendMode.XOR
                "DARKEN" -> android.graphics.BlendMode.DARKEN
                "COLOR_BURN" -> android.graphics.BlendMode.COLOR_BURN
                "COLOR_DODGE" -> android.graphics.BlendMode.COLOR_DODGE
                "HARD_LIGHT" -> android.graphics.BlendMode.HARD_LIGHT
                "SOFT_LIGHT" -> android.graphics.BlendMode.SOFT_LIGHT
                "DIFFERENCE" -> android.graphics.BlendMode.DIFFERENCE
                "EXCLUSION" -> android.graphics.BlendMode.EXCLUSION
                else -> android.graphics.BlendMode.SRC_OVER
            }
        } else {
            if (isMask || blendMode == "MASK_ALPHA") return PorterDuff.Mode.DST_IN
            if (blendMode == "MASK_INVERTED") return PorterDuff.Mode.DST_OUT
            return when (blendMode.uppercase()) {
                "ADD", "LIGHTEN" -> PorterDuff.Mode.LIGHTEN
                "MULTIPLY" -> PorterDuff.Mode.MULTIPLY
                "SCREEN" -> PorterDuff.Mode.SCREEN
                "OVERLAY" -> PorterDuff.Mode.OVERLAY
                "CLEAR" -> PorterDuff.Mode.CLEAR
                "SRC" -> PorterDuff.Mode.SRC
                "DST" -> PorterDuff.Mode.DST
                "SRC_IN" -> PorterDuff.Mode.SRC_IN
                "DST_IN" -> PorterDuff.Mode.DST_IN
                "SRC_OUT" -> PorterDuff.Mode.SRC_OUT
                "DST_OUT" -> PorterDuff.Mode.DST_OUT
                "SRC_ATOP" -> PorterDuff.Mode.SRC_ATOP
                "DST_ATOP" -> PorterDuff.Mode.DST_ATOP
                "XOR" -> PorterDuff.Mode.XOR
                "DARKEN" -> PorterDuff.Mode.DARKEN
                else -> PorterDuff.Mode.SRC_OVER
            }
        }
    }

    private val mediaBoundsCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Float, Float>>()

    fun getLayerHalfBounds(
        layer: Layer,
        context: Context? = appContext,
        bitmapCache: Map<String, Bitmap> = emptyMap()
    ): Pair<Float, Float> {
        return when (layer) {
            is MediaLayer -> {
                val cachedBounds = mediaBoundsCache[layer.uri]
                if (cachedBounds != null) {
                    return cachedBounds
                }
                val cachedBmp = bitmapCache[layer.uri]
                if (cachedBmp != null) {
                    val halfBounds = (cachedBmp.width / 2f) to (cachedBmp.height / 2f)
                    mediaBoundsCache[layer.uri] = halfBounds
                    return halfBounds
                }
                val ctx = context ?: appContext
                if (ctx != null) {
                    try {
                        val uri = android.net.Uri.parse(layer.uri)
                        val options = BitmapFactory.Options().apply {
                            inJustDecodeBounds = true
                        }
                        var isImage = false
                        try {
                            val inputStream = ctx.contentResolver.openInputStream(uri)
                            if (inputStream != null) {
                                BitmapFactory.decodeStream(inputStream, null, options)
                                inputStream.close()
                                isImage = options.outWidth > 0 && options.outHeight > 0
                            }
                        } catch (e: Exception) {
                            isImage = false
                        }

                        if (isImage) {
                            val halfBounds = (options.outWidth / 2f) to (options.outHeight / 2f)
                            mediaBoundsCache[layer.uri] = halfBounds
                            return halfBounds
                        } else {
                            val retriever = android.media.MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(ctx, uri)
                                val wStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                                val hStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                                val rotStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                                val w = wStr?.toFloatOrNull() ?: 0f
                                val h = hStr?.toFloatOrNull() ?: 0f
                                val rot = rotStr?.toIntOrNull() ?: 0
                                if (w > 0f && h > 0f) {
                                    val halfBounds = if (rot == 90 || rot == 270) {
                                        (h / 2f) to (w / 2f)
                                    } else {
                                        (w / 2f) to (h / 2f)
                                    }
                                    mediaBoundsCache[layer.uri] = halfBounds
                                    return halfBounds
                                }
                            } finally {
                                try {
                                    retriever.release()
                                } catch (e: Exception) {
                                    // ignore
                                }
                            }
                        }
                    } catch (e: Exception) {
                        // ignore and fallback
                    }
                }
                200f to 200f
            }
            is ShapeLayer -> {
                val defaultParams = layer.shapeParams.mapValues { (_, kfs) ->
                    KeyframeInterpolator.evaluateFloat(kfs, 0L, 0f)
                }
                val activeBezier = com.dylnezx.matcha.animator.engine.vector.BezierPath.evaluateKeyframesToJson(
                    layer.bezierPathKeyframes,
                    layer.bezierPathData,
                    0L
                )
                val path = ShapeTools.getPathForShapeType(
                    shapeType = layer.shapeType,
                    params = defaultParams,
                    bezierData = activeBezier,
                    waveformStyle = layer.waveformStyle
                )
                val rectF = RectF()
                path.computeBounds(rectF, true)
                val halfW = maxOf(kotlin.math.abs(rectF.left), kotlin.math.abs(rectF.right), 40f)
                val halfH = maxOf(kotlin.math.abs(rectF.top), kotlin.math.abs(rectF.bottom), 40f)
                halfW to halfH
            }
            is TextLayer -> {
                val p = Paint().apply {
                    textSize = layer.fontSize
                    typeface = FontManager.getTypeface(context ?: appContext, layer.fontFamily, layer.isBold, layer.isItalic)
                }
                val lines = layer.text.split("\n")
                var maxW = 100f
                val bounds = Rect()
                lines.forEach { line ->
                    p.getTextBounds(line, 0, line.length, bounds)
                    if (bounds.width() > maxW) maxW = bounds.width().toFloat()
                }
                val fm = p.fontMetrics
                val h = (fm.bottom - fm.top) * lines.size.coerceAtLeast(1)
                (maxW / 2f + 20f) to (h / 2f + 10f)
            }
            is AudioLayer -> 150f to 150f
            is MidiNoteLayer -> 150f to 150f
            is Model3DLayer -> 256f to 256f
            is GroupLayer -> 300f to 300f
        }
    }

    fun computeRequiredPadding(
        layer: Layer,
        curTime: Long,
        scope: String = "preview"
    ): Float {
        val effectTime = getEffectTime(layer, curTime)
        var maxPad = 0f
        for (effectModel in layer.effects) {
            val effect = EffectInstanceCache.get(scope, layer.id, effectModel)
            if (effect != null && effect !is TransformEffect) {
                val descriptor = EffectRegistry.getDescriptor(effectModel.type)
                effectModel.params.forEach { (k, kfList) ->
                    val paramVal = KeyframeInterpolator.evaluateFloat(kfList, effectTime, 0f)
                    if (descriptor?.colorParams?.contains(k) == true) {
                        effect.setColorParameter(k, paramVal.toLong().toInt())
                    } else {
                        effect.setParameter(k, paramVal)
                    }
                }
                effectModel.stringParams.forEach { (k, v) ->
                    effect.setStringParameter(k, v)
                }
                effect.setParameter("time", curTime / 1000f)
                val pad = effect.getRequiredPadding()
                if (pad > maxPad) {
                    maxPad = pad
                }
            }
        }
        return maxPad
    }

    private fun findLayerById(layers: List<Layer>, targetId: String): Layer? {
        for (l in layers) {
            if (l.id == targetId) return l
            if (l is GroupLayer) {
                val found = findLayerById(l.children, targetId)
                if (found != null) return found
            }
        }
        return null
    }

    private fun resolveWaveformLayerAnalysis(
        linked: Layer,
        beatsEnabled: Boolean,
        projectBpm: Float,
        isExport: Boolean
    ): AudioAnalysis? = when (linked) {
        is MidiNoteLayer -> {
            if (beatsEnabled) AudioAnalysisCache.getOrAnalyzeMidi(linked, projectBpm) else null
        }
        is AudioLayer -> {
            if (linked.uri.isBlank() || linked.uri.startsWith("missing_")) null
            else AudioAnalysisCache.getCached(linked.uri) ?: run {
                val ctx = appContext ?: return null
                if (isExport) AudioAnalysisCache.getOrAnalyzeBlocking(ctx, linked.uri)
                else AudioAnalysisCache.getIfReadyOrStartAsync(ctx, linked.uri)
            }
        }
        is MediaLayer -> {
            if (linked.uri.isBlank() || linked.uri.startsWith("missing_")) null
            else AudioAnalysisCache.getCached(linked.uri) ?: run {
                val ctx = appContext ?: return null
                if (isExport) AudioAnalysisCache.getOrAnalyzeBlocking(ctx, linked.uri)
                else AudioAnalysisCache.getIfReadyOrStartAsync(ctx, linked.uri)
            }
        }
        else -> null
    }

    fun applyRasterEffectStack(
        sourceBitmap: Bitmap,
        layer: Layer,
        curTime: Long,
        scope: String = "preview",
        allSceneLayers: List<Layer> = emptyList(),
        bitmapCache: Map<String, Bitmap> = emptyMap(),
        videoFrameProvider: ((uri: String, timeMs: Long) -> Bitmap?)? = null,
        videoFullSizeProvider: ((uri: String) -> Pair<Int, Int>?)? = null,
        videoLayerFrameProvider: ((layerId: String, uri: String, timeMs: Long) -> Bitmap?)? = null,
        videoLayerFullSizeProvider: ((layerId: String, uri: String) -> Pair<Int, Int>?)? = null,
        projectBpm: Float = 120f,
        beatsEnabled: Boolean = false
    ): Bitmap {
        val effects = layer.effects
        if (effects.isEmpty()) return sourceBitmap
        val effectTime = getEffectTime(layer, curTime)
        var processedBitmap = sourceBitmap
        var pendingCm: ColorMatrix? = null

        fun replaceProcessed(nextBitmap: Bitmap) {
            if (nextBitmap !== processedBitmap && processedBitmap !== sourceBitmap && !processedBitmap.isRecycled) {
                processedBitmap.recycle()
            }
            processedBitmap = nextBitmap
        }

        fun flushPendingColorMatrix() {
            val cm = pendingCm ?: return
            pendingCm = null
            val nextBitmap = Bitmap.createBitmap(
                processedBitmap.width.coerceAtLeast(1),
                processedBitmap.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            val cmPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(cm)
            }
            Canvas(nextBitmap).drawBitmap(processedBitmap, 0f, 0f, cmPaint)
            replaceProcessed(nextBitmap)
        }

        val useGpu = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        for (effectModel in effects) {
            val effect = EffectInstanceCache.get(scope, layer.id, effectModel)
            if (effect != null && effect !is TransformEffect) {
                val descriptor = EffectRegistry.getDescriptor(effectModel.type)
                effectModel.params.forEach { (k, kfList) ->
                    val paramVal = KeyframeInterpolator.evaluateFloat(kfList, effectTime, 0f)
                    if (descriptor?.colorParams?.contains(k) == true) {
                        effect.setColorParameter(k, paramVal.toLong().toInt())
                    } else {
                        effect.setParameter(k, paramVal)
                    }
                }
                effectModel.stringParams.forEach { (k, v) ->
                    effect.setStringParameter(k, v)
                }
                effect.setParameter("time", curTime / 1000f)
                effect.setParameter("resolutionX", processedBitmap.width.toFloat())
                effect.setParameter("resolutionY", processedBitmap.height.toFloat())

                val cm = effect.getColorMatrix()
                if (cm != null) {
                    if (pendingCm == null) {
                        pendingCm = ColorMatrix(cm)
                    } else {
                        pendingCm!!.postConcat(cm)
                    }
                    continue
                }

                flushPendingColorMatrix()

                var transientMapBmp: Bitmap? = null
                if (effect.needsMapLayer()) {
                    val mapLayerId = effectModel.stringParams["MapLayerId"].orEmpty()
                    val mapLayer = if (mapLayerId.isNotBlank() && mapLayerId != layer.id) {
                        findLayerById(allSceneLayers, mapLayerId)
                    } else {
                        null
                    }
                    if (mapLayer != null) {
                        try {
                            val mw = processedBitmap.width.coerceAtLeast(1)
                            val mh = processedBitmap.height.coerceAtLeast(1)
                            val renderedMap = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
                            renderLayersList(
                                canvas = Canvas(renderedMap),
                                layers = listOf(mapLayer),
                                curTimeMs = curTime,
                                projWidth = mw,
                                projHeight = mh,
                                bitmapCache = bitmapCache,
                                videoFrameProvider = videoFrameProvider,
                                videoFullSizeProvider = videoFullSizeProvider,
                                videoLayerFrameProvider = videoLayerFrameProvider,
                                videoLayerFullSizeProvider = videoLayerFullSizeProvider,
                                selectedLayerId = null,
                                isExport = true,
                                scope = scope,
                                allSceneLayers = allSceneLayers,
                                projectBpm = projectBpm,
                                beatsEnabled = beatsEnabled
                            )
                            transientMapBmp = renderedMap
                        } catch (e: Exception) {
                            Log.e("FrameRenderer", "Failed rendering map layer $mapLayerId", e)
                        }
                    }
                    effect.setInputBitmap("map", transientMapBmp)
                }

                try {
                    val customOut = effect.applyCustom(processedBitmap, useGpu = useGpu)
                    if (customOut != null) {
                        replaceProcessed(customOut)
                    } else if (useGpu) {
                        val shader = effect.getRuntimeShader()
                        if (shader != null) {
                            try {
                                val nextBitmap = Bitmap.createBitmap(
                                    processedBitmap.width.coerceAtLeast(1),
                                    processedBitmap.height.coerceAtLeast(1),
                                    Bitmap.Config.ARGB_8888
                                )
                                val effectCanvas = Canvas(nextBitmap)
                                val bmpShader = BitmapShader(processedBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                                shader.setInputShader("image", bmpShader)
                                val effectPaint = Paint().apply {
                                    this.isAntiAlias = true
                                    this.shader = shader
                                }
                                effectCanvas.drawRect(0f, 0f, processedBitmap.width.toFloat(), processedBitmap.height.toFloat(), effectPaint)
                                replaceProcessed(nextBitmap)
                            } catch (e: Exception) {
                                Log.e("FrameRenderer", "Shader render error, fallback to CPU: ${effectModel.type}", e)
                                replaceProcessed(effect.applyCpu(processedBitmap))
                            }
                        } else {
                            replaceProcessed(effect.applyCpu(processedBitmap))
                        }
                    } else {
                        replaceProcessed(effect.applyCpu(processedBitmap))
                    }
                } finally {
                    if (transientMapBmp != null) {
                        effect.setInputBitmap("map", null)
                        if (!transientMapBmp.isRecycled) {
                            transientMapBmp.recycle()
                        }
                    }
                }
            }
        }

        flushPendingColorMatrix()
        return processedBitmap
    }

    fun drawTextLayerContent(layer: TextLayer, canvas: Canvas, alphaMultiplier: Float = 1f, context: Context? = appContext) {
        val tPaint = Paint().apply {
            isAntiAlias = true
            color = layer.textColor
            textSize = layer.fontSize
            typeface = FontManager.getTypeface(context ?: appContext, layer.fontFamily, layer.isBold, layer.isItalic)
            textAlign = Paint.Align.CENTER
            alpha = (alphaMultiplier * Color.alpha(layer.textColor)).toInt()
        }
        val lines = layer.text.split("\n")
        val fontMetrics = tPaint.fontMetrics
        val lineHeight = fontMetrics.bottom - fontMetrics.top
        val totalTextHeight = lineHeight * lines.size
        var startY = -totalTextHeight / 2f - fontMetrics.top
        lines.forEach { line ->
            canvas.drawText(line, 0f, startY, tPaint)
            startY += lineHeight
        }
    }

    /**
     * Shared, pure rendering function used by both RenderThread (preview) and Mp4Exporter (export).
     */
    fun renderFrame(
        canvas: Canvas,
        layers: List<Layer>,
        curTimeMs: Long,
        projWidth: Int,
        projHeight: Int,
        bitmapCache: Map<String, Bitmap> = emptyMap(),
        videoFrameProvider: ((uri: String, timeMs: Long) -> Bitmap?)? = null,
        videoFullSizeProvider: ((uri: String) -> Pair<Int, Int>?)? = null,
        selectedLayerId: String? = null,
        isExport: Boolean = false,
        scope: String = if (isExport) "export" else "preview",
        videoLayerFrameProvider: ((layerId: String, uri: String, timeMs: Long) -> Bitmap?)? = null,
        videoLayerFullSizeProvider: ((layerId: String, uri: String) -> Pair<Int, Int>?)? = null,
        backgroundColor: Int = 0xFF141416.toInt(),
        projectBpm: Float = 120f,
        beatsEnabled: Boolean = false
    ) {
        // Draw canvas background (skip when alpha == 0 so transparent exports keep alpha 0)
        if (Color.alpha(backgroundColor) > 0) {
            val fillPaint = Paint().apply { color = backgroundColor }
            canvas.drawRect(0f, 0f, projWidth.toFloat(), projHeight.toFloat(), fillPaint)
        }

        // Create an isolated layer for content so that PorterDuff blending (like DST_IN for masks)
        // doesn't punch a hole through the solid background.
        val saveCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            canvas.saveLayer(0f, 0f, projWidth.toFloat(), projHeight.toFloat(), null)
        } else {
            canvas.saveLayer(0f, 0f, projWidth.toFloat(), projHeight.toFloat(), null, Canvas.ALL_SAVE_FLAG)
        }

        // Render layers in reverse list order (bottom to top)
        renderLayersList(
            canvas = canvas,
            layers = layers,
            curTimeMs = curTimeMs,
            projWidth = projWidth,
            projHeight = projHeight,
            bitmapCache = bitmapCache,
            videoFrameProvider = videoFrameProvider,
            videoFullSizeProvider = videoFullSizeProvider,
            selectedLayerId = selectedLayerId,
            isExport = isExport,
            scope = scope,
            allSceneLayers = layers,
            videoLayerFrameProvider = videoLayerFrameProvider,
            videoLayerFullSizeProvider = videoLayerFullSizeProvider,
            projectBpm = projectBpm,
            beatsEnabled = beatsEnabled
        )

        // Restore isolated layer over background
        canvas.restoreToCount(saveCount)
    }

    private fun renderLayersList(
        canvas: Canvas,
        layers: List<Layer>,
        curTimeMs: Long,
        projWidth: Int,
        projHeight: Int,
        bitmapCache: Map<String, Bitmap>,
        videoFrameProvider: ((uri: String, timeMs: Long) -> Bitmap?)?,
        videoFullSizeProvider: ((uri: String) -> Pair<Int, Int>?)? = null,
        selectedLayerId: String?,
        isExport: Boolean,
        scope: String = if (isExport) "export" else "preview",
        allSceneLayers: List<Layer> = layers,
        videoLayerFrameProvider: ((layerId: String, uri: String, timeMs: Long) -> Bitmap?)? = null,
        videoLayerFullSizeProvider: ((layerId: String, uri: String) -> Pair<Int, Int>?)? = null,
        projectBpm: Float = 120f,
        beatsEnabled: Boolean = false
    ) {
        layers.asReversed().forEach { layer ->
            val endMs = layer.startTimeMs + layer.durationMs
            if (curTimeMs < layer.startTimeMs || curTimeMs >= endMs) {
                return@forEach
            }
            if (!layer.isVisible) {
                return@forEach
            }

            // Dynamic Transform Keyframe Interpolation (layer-local time)
            val localTimeMs = getEffectTime(layer, curTimeMs)
            val x = KeyframeInterpolator.evaluateFloat(layer.transform.positionX, localTimeMs, 0f)
            val y = KeyframeInterpolator.evaluateFloat(layer.transform.positionY, localTimeMs, 0f)
            val r = KeyframeInterpolator.evaluateFloat(layer.transform.rotation, localTimeMs, 0f)
            val scaleX = KeyframeInterpolator.evaluateFloat(layer.transform.scaleX, localTimeMs, 1f)
            val scaleY = KeyframeInterpolator.evaluateFloat(layer.transform.scaleY, localTimeMs, 1f)
            val opacity = KeyframeInterpolator.evaluateFloat(layer.transform.opacity, localTimeMs, 1f).coerceIn(0f, 1f)
            val pX = KeyframeInterpolator.evaluateFloat(layer.transform.pivotX, localTimeMs, 0.5f)
            val pY = KeyframeInterpolator.evaluateFloat(layer.transform.pivotY, localTimeMs, 0.5f)
            val flipScaleX = if (layer.transform.flipHorizontal) -1f else 1f
            val flipScaleY = if (layer.transform.flipVertical) -1f else 1f
            var cropL = KeyframeInterpolator.evaluateFloat(layer.transform.cropLeft, localTimeMs, 0f).coerceIn(0f, 0.95f)
            var cropT = KeyframeInterpolator.evaluateFloat(layer.transform.cropTop, localTimeMs, 0f).coerceIn(0f, 0.95f)
            var cropR = KeyframeInterpolator.evaluateFloat(layer.transform.cropRight, localTimeMs, 0f).coerceIn(0f, 0.95f)
            var cropB = KeyframeInterpolator.evaluateFloat(layer.transform.cropBottom, localTimeMs, 0f).coerceIn(0f, 0.95f)
            if (cropL + cropR > 0.95f) {
                val factor = 0.95f / (cropL + cropR)
                cropL *= factor
                cropR *= factor
            }
            if (cropT + cropB > 0.95f) {
                val factor = 0.95f / (cropT + cropB)
                cropT *= factor
                cropB *= factor
            }
            val hasCrop = cropL > 0.0005f || cropT > 0.0005f || cropR > 0.0005f || cropB > 0.0005f

            layerPaint.alpha = (opacity * 255).toInt()
            shapeFillPaint.alpha = (opacity * 255).toInt()
            shapeStrokePaint.alpha = (opacity * 255).toInt()
            drawingStrokePaint.alpha = (opacity * 255).toInt()

            val pMode = getBlendMode(layer.blendMode, layer.isMask)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pMode is android.graphics.BlendMode) {
                val blendModeColorFilter = if (pMode == android.graphics.BlendMode.SRC_OVER) null else android.graphics.BlendModeColorFilter(Color.TRANSPARENT, pMode)
                layerPaint.blendMode = if (pMode == android.graphics.BlendMode.SRC_OVER) null else pMode
                shapeFillPaint.blendMode = if (pMode == android.graphics.BlendMode.SRC_OVER) null else pMode
                shapeStrokePaint.blendMode = if (pMode == android.graphics.BlendMode.SRC_OVER) null else pMode
                drawingStrokePaint.blendMode = if (pMode == android.graphics.BlendMode.SRC_OVER) null else pMode
            } else if (pMode is PorterDuff.Mode) {
                val xfer = if (pMode == PorterDuff.Mode.SRC_OVER) null else PorterDuffXfermode(pMode)
                layerPaint.xfermode = xfer
                shapeFillPaint.xfermode = xfer
                shapeStrokePaint.xfermode = xfer
                drawingStrokePaint.xfermode = xfer
            }

            val (halfW, halfH) = when (layer) {
                is MediaLayer -> {
                    val sourceTimeMs = layer.effectiveSourceTimeMs(curTimeMs)
                    var bmp = bitmapCache[layer.uri]
                    if (bmp == null) {
                        bmp = videoLayerFrameProvider?.invoke(layer.id, layer.uri, sourceTimeMs)
                            ?: videoFrameProvider?.invoke(layer.uri, sourceTimeMs)
                    }
                    if (bmp != null) {
                        val full = videoLayerFullSizeProvider?.invoke(layer.id, layer.uri)
                            ?: videoFullSizeProvider?.invoke(layer.uri)
                        val ps = if (full != null) full.first.toFloat() / bmp.width else 1f
                        val halfBounds = (bmp.width * ps / 2f) to (bmp.height * ps / 2f)
                        mediaBoundsCache[layer.uri] = halfBounds
                        halfBounds
                    } else {
                        getLayerHalfBounds(layer, context = null, bitmapCache = bitmapCache)
                    }
                }
                else -> getLayerHalfBounds(layer, context = null, bitmapCache = bitmapCache)
            }
            val pivotOffsetX = (pX - 0.5f) * (2f * halfW)
            val pivotOffsetY = (pY - 0.5f) * (2f * halfH)

            // Accumulate transform effects (Group A)
            var effTransX = 0f
            var effTransY = 0f
            var effRot = 0f
            var effScaleX = 1f
            var effScaleY = 1f
            var effSkewX = 0f
            var effSkewY = 0f
            var effCamRotX = 0f
            var effCamRotY = 0f

            val effectTime = getEffectTime(layer, curTimeMs)
            val timeSec = effectTime / 1000f
            val rasterEffects = mutableListOf<EffectModel>()

            layer.effects.forEach { effectModel ->
                val effect = EffectInstanceCache.get(scope, layer.id, effectModel)
                if (effect is TransformEffect) {
                    val descriptor = EffectRegistry.getDescriptor(effectModel.type)
                    effectModel.params.forEach { (k, kfList) ->
                        val paramVal = KeyframeInterpolator.evaluateFloat(kfList, effectTime, 0f)
                        if (descriptor?.colorParams?.contains(k) == true) {
                            effect.setColorParameter(k, paramVal.toLong().toInt())
                        } else {
                            effect.setParameter(k, paramVal)
                        }
                    }
                    effectModel.stringParams.forEach { (k, v) ->
                        effect.setStringParameter(k, v)
                    }
                    effect.setParameter("time", timeSec)
                    effect.setParameter("resolutionX", projWidth.toFloat())
                    effect.setParameter("resolutionY", projHeight.toFloat())
                    val tr = effect.getTransform(timeSec)
                    effTransX += tr.translationX
                    effTransY += tr.translationY
                    effRot += tr.rotation
                    effScaleX *= tr.scaleX
                    effScaleY *= tr.scaleY
                    effSkewX += tr.skewX
                    effSkewY += tr.skewY
                    effCamRotX += tr.cameraRotateX
                    effCamRotY += tr.cameraRotateY
                } else if (effect != null) {
                    rasterEffects.add(effectModel)
                }
            }

            canvas.save()
            canvas.translate(projWidth / 2f + x + effTransX, projHeight / 2f + y + effTransY)
            canvas.translate(pivotOffsetX, pivotOffsetY)

            if (effCamRotX != 0f || effCamRotY != 0f) {
                val camera = Camera()
                val camMatrix = Matrix()
                camera.save()
                camera.rotateX(effCamRotX)
                camera.rotateY(effCamRotY)
                camera.getMatrix(camMatrix)
                camera.restore()
                canvas.concat(camMatrix)
            }
            if (effSkewX != 0f || effSkewY != 0f) {
                val skewMatrix = Matrix().apply { setSkew(effSkewX, effSkewY) }
                canvas.concat(skewMatrix)
            }

            canvas.rotate(r + effRot)
            canvas.scale(scaleX * effScaleX * flipScaleX, scaleY * effScaleY * flipScaleY)
            canvas.translate(-pivotOffsetX, -pivotOffsetY)

            val maxRasterPadding = computeRequiredPadding(layer, curTimeMs, scope)

            when (layer) {
                is MediaLayer -> {
                    if (hasCrop) {
                        val totalW = halfW * 2f
                        val totalH = halfH * 2f
                        val clipL = -halfW + cropL * totalW
                        val clipT = -halfH + cropT * totalH
                        val clipR = halfW - cropR * totalW
                        val clipB = halfH - cropB * totalH
                        canvas.save()
                        canvas.clipRect(clipL, clipT, clipR, clipB)
                    }
                    val sourceTimeMs = layer.effectiveSourceTimeMs(curTimeMs)
                    var currentBitmap: Bitmap? = bitmapCache[layer.uri]
                    if (currentBitmap == null) {
                        currentBitmap = videoLayerFrameProvider?.invoke(layer.id, layer.uri, sourceTimeMs)
                            ?: videoFrameProvider?.invoke(layer.uri, sourceTimeMs)
                    }

                    if (currentBitmap != null) {
                        val full = videoLayerFullSizeProvider?.invoke(layer.id, layer.uri)
                            ?: videoFullSizeProvider?.invoke(layer.uri)
                        val ps = if (full != null) full.first.toFloat() / currentBitmap.width else 1f

                        val drawnWithGpu = if (!isExport && rasterEffects.isNotEmpty()) {
                            GpuEffectChain.tryDraw(
                                canvas = canvas,
                                sourceBitmap = currentBitmap,
                                layer = layer,
                                curTimeMs = curTimeMs,
                                projWidth = projWidth,
                                projHeight = projHeight,
                                maxRasterPadding = maxRasterPadding,
                                pixelScale = ps,
                                opacity = opacity,
                                isExport = isExport,
                                scope = scope
                            )
                        } else false

                        if (!drawnWithGpu) {
                            val targetSource = if (maxRasterPadding > 0f) {
                                val pad = maxRasterPadding.toInt()
                                val padded = Bitmap.createBitmap(
                                    currentBitmap.width + 2 * pad,
                                    currentBitmap.height + 2 * pad,
                                    Bitmap.Config.ARGB_8888
                                )
                                val padCanvas = Canvas(padded)
                                padCanvas.drawBitmap(currentBitmap, pad.toFloat(), pad.toFloat(), null)
                                padded
                            } else {
                                currentBitmap
                            }
                            val processedBitmap = applyRasterEffectStack(
                                sourceBitmap = targetSource,
                                layer = layer,
                                curTime = curTimeMs,
                                scope = scope,
                                allSceneLayers = allSceneLayers,
                                bitmapCache = bitmapCache,
                                videoFrameProvider = videoFrameProvider,
                                videoFullSizeProvider = videoFullSizeProvider,
                                videoLayerFrameProvider = videoLayerFrameProvider,
                                videoLayerFullSizeProvider = videoLayerFullSizeProvider
                            )
                            canvas.save()
                            canvas.scale(ps, ps)
                            canvas.drawBitmap(processedBitmap, -processedBitmap.width / 2f, -processedBitmap.height / 2f, layerPaint)
                            canvas.restore()
                            if (targetSource !== currentBitmap && !targetSource.isRecycled) {
                                targetSource.recycle()
                            }
                        }
                    } else {
                        // Media placeholder for unlinked/missing media or placeholder preview
                        val isMissing = layer.originalPath != null || layer.uri.isBlank() || layer.uri.startsWith("missing_")
                        shapeFillPaint.color = if (isMissing) Color.rgb(74, 45, 55) else Color.rgb(55, 71, 79)
                        canvas.drawRoundRect(RectF(-halfW, -halfH, halfW, halfH), 24f, 24f, shapeFillPaint)
                        
                        shapeStrokePaint.color = if (isMissing) Color.rgb(239, 83, 80) else Color.rgb(120, 144, 156)
                        shapeStrokePaint.strokeWidth = 3f
                        canvas.drawRoundRect(RectF(-halfW, -halfH, halfW, halfH), 24f, 24f, shapeStrokePaint)

                        val displayText = if (isMissing) {
                            val origFile = layer.originalPath?.substringAfterLast('\\')?.substringAfterLast('/') ?: layer.name
                            "⚠ Missing: $origFile"
                        } else {
                            layer.name
                        }
                        canvas.drawText(displayText, (-halfW + 40f).coerceAtLeast(-160f), 0f, textPaint)
                    }
                    if (hasCrop) {
                        canvas.restore()
                    }
                }
                is ShapeLayer -> {
                    shapeFillPaint.color = layer.fillColor
                    shapeFillPaint.alpha = (opacity * Color.alpha(layer.fillColor)).toInt()
                    shapeStrokePaint.color = layer.strokeColor
                    shapeStrokePaint.strokeWidth = layer.strokeWidth.coerceAtLeast(0.1f)
                    shapeStrokePaint.alpha = (opacity * Color.alpha(layer.strokeColor)).toInt()
                    val isWaveform = layer.shapeType.equals("waveform", ignoreCase = true)
                    shapeStrokePaint.strokeCap = if (isWaveform) Paint.Cap.ROUND else Paint.Cap.BUTT
                    shapeStrokePaint.strokeJoin = if (isWaveform) Paint.Join.ROUND else Paint.Join.MITER

                    val evaluatedParams = layer.shapeParams.mapValues { (_, kfs) ->
                        KeyframeInterpolator.evaluateFloat(kfs, effectTime, 0f)
                    }
                    val activeBezier = com.dylnezx.matcha.animator.engine.vector.BezierPath.evaluateKeyframesToJson(
                        layer.bezierPathKeyframes,
                        layer.bezierPathData,
                        effectTime
                    )

                    var resolvedWaveformSamples: List<Float> = emptyList()
                    var resolvedPeakHolds: List<Float> = emptyList()
                    var beatScale = 1f
                    var samplesPreScaled = false

                    if (isWaveform && layer.waveformAudioLayerId == WAVEFORM_ALL_AUDIO_ID) {
                        val audioSources = allSceneLayers.flattenLeafLayers()
                            .distinctBy { it.id }
                            .filter { it.isWaveformAudioSource() }
                        val sourcesWithAnalysis = audioSources.mapNotNull { src ->
                            val analysis = resolveWaveformLayerAnalysis(src, beatsEnabled, projectBpm, isExport)
                            if (analysis != null) src to analysis else null
                        }
                        if (sourcesWithAnalysis.isNotEmpty()) {
                            val latencyOffset = (evaluatedParams["latency"] ?: 0f).toLong()
                            val barCount = (evaluatedParams["barCount"] ?: 48f).toInt().coerceIn(4, 240)
                            val sensitivity = evaluatedParams["amplitude"] ?: 100f
                            val threshold = evaluatedParams["threshold"] ?: 10f
                            val smoothing = evaluatedParams["smoothing"] ?: 180f
                            val lowHz = evaluatedParams["lowHz"] ?: 20f
                            val highHz = evaluatedParams["highHz"] ?: 16000f
                            val peakHold = evaluatedParams["peakHold"] ?: 0f
                            val beatPulse = (evaluatedParams["beatPulse"] ?: 0f).coerceIn(0f, 100f) / 100f
                            val windowSec = evaluatedParams["windowSec"] ?: 2.0f
                            val phaseDeg = evaluatedParams["phase"] ?: 0f

                            when (layer.waveformMode.lowercase()) {
                                "scroll", "live" -> {
                                    resolvedWaveformSamples = AudioAnalysisCombiner.combineScrollWindow(
                                        sources = sourcesWithAnalysis,
                                        timelineMs = curTimeMs + latencyOffset,
                                        barCount = barCount,
                                        windowSec = windowSec,
                                        sensitivityPct = sensitivity,
                                        thresholdPct = threshold,
                                        beatsEnabled = beatsEnabled,
                                        projectBpm = projectBpm
                                    )
                                }
                                "static" -> {
                                    resolvedWaveformSamples = AudioAnalysisCombiner.combineStaticOverview(
                                        sources = sourcesWithAnalysis,
                                        barCount = barCount,
                                        sensitivityPct = sensitivity,
                                        thresholdPct = threshold,
                                        beatsEnabled = beatsEnabled,
                                        projectBpm = projectBpm
                                    )
                                }
                                else -> {
                                    val levelSq = FloatArray(barCount)
                                    val peakSq = if (peakHold > 0.5f && layer.waveformMode.lowercase() != "level" && !layer.waveformSignal.equals("rms", ignoreCase = true)) {
                                        FloatArray(barCount)
                                    } else null
                                    var fluxMax = 0f

                                    for ((srcLayer, analysis) in sourcesWithAnalysis) {
                                        val volScale = effectiveVolume(srcLayer).coerceIn(0f, 2f)
                                        if (volScale <= 0.001f) continue
                                        val srcMs = srcLayer.linkedSourceTimeMsOrNull(curTimeMs, beatsEnabled, projectBpm) ?: continue
                                        val targetTimeMs = (srcMs + latencyOffset).coerceAtLeast(0L)

                                        if (layer.waveformMode.lowercase() == "level" || layer.waveformSignal.equals("rms", ignoreCase = true)) {
                                            val lv = analysis.levelAt(
                                                sourceMs = targetTimeMs,
                                                barCount = barCount,
                                                releaseMs = smoothing,
                                                sensitivityPct = sensitivity,
                                                thresholdPct = threshold,
                                                phaseDeg = phaseDeg,
                                                volumeScale = volScale
                                            )
                                            for (i in 0 until barCount) {
                                                val v = lv[i]
                                                levelSq[i] += v * v
                                            }
                                        } else {
                                            val sample = analysis.bandsAt(
                                                sourceMs = targetTimeMs,
                                                barCount = barCount,
                                                lowHz = lowHz,
                                                highHz = highHz,
                                                sensitivityPct = sensitivity,
                                                thresholdPct = threshold,
                                                releaseMs = smoothing,
                                                peakHoldPct = peakHold,
                                                volumeScale = volScale
                                            )
                                            for (i in 0 until barCount) {
                                                val v = sample.levels[i]
                                                levelSq[i] += v * v
                                                if (peakSq != null) {
                                                    val p = sample.peaks[i]
                                                    peakSq[i] += p * p
                                                }
                                            }
                                        }
                                        if (beatPulse > 0.005f) {
                                            val fVal = (analysis.fluxLevel(targetTimeMs) * volScale).coerceIn(0f, 1.5f)
                                            if (fVal > fluxMax) fluxMax = fVal
                                        }
                                    }

                                    resolvedWaveformSamples = List(barCount) { i ->
                                        val sq = levelSq[i]
                                        if (sq <= 0f) 0f else kotlin.math.sqrt(sq).coerceIn(0f, 1.5f)
                                    }
                                    if (peakSq != null) {
                                        resolvedPeakHolds = List(barCount) { i ->
                                            val sq = peakSq[i]
                                            if (sq <= 0f) 0f else kotlin.math.sqrt(sq).coerceIn(0f, 1.5f)
                                        }
                                    }
                                    if (beatPulse > 0.005f && fluxMax > 0f) {
                                        beatScale = 1f + fluxMax * beatPulse * 0.45f
                                    }
                                }
                            }
                            if (beatPulse > 0.005f && (layer.waveformMode.lowercase() == "scroll" || layer.waveformMode.lowercase() == "live" || layer.waveformMode.lowercase() == "static")) {
                                var fluxMax = 0f
                                for ((srcLayer, analysis) in sourcesWithAnalysis) {
                                    val volScale = effectiveVolume(srcLayer).coerceIn(0f, 2f)
                                    if (volScale <= 0.001f) continue
                                    val srcMs = srcLayer.linkedSourceTimeMsOrNull(curTimeMs, beatsEnabled, projectBpm) ?: continue
                                    val targetTimeMs = (srcMs + latencyOffset).coerceAtLeast(0L)
                                    val fVal = (analysis.fluxLevel(targetTimeMs) * volScale).coerceIn(0f, 1.5f)
                                    if (fVal > fluxMax) fluxMax = fVal
                                }
                                beatScale = 1f + fluxMax * beatPulse * 0.45f
                            }
                            samplesPreScaled = true
                        }
                    } else if (isWaveform && layer.waveformAudioLayerId != null) {
                        val linked = findLayerById(allSceneLayers, layer.waveformAudioLayerId)
                        val srcMs = linked?.linkedSourceTimeMsOrNull(curTimeMs, beatsEnabled, projectBpm)
                        if (linked != null && srcMs != null) {
                            val analysis = resolveWaveformLayerAnalysis(linked, beatsEnabled, projectBpm, isExport)

                            if (analysis != null) {
                                val latencyOffset = (evaluatedParams["latency"] ?: 0f).toLong()
                                val targetTimeMs = (srcMs + latencyOffset).coerceAtLeast(0L)
                                val barCount = (evaluatedParams["barCount"] ?: 48f).toInt().coerceIn(4, 240)
                                val sensitivity = evaluatedParams["amplitude"] ?: 100f
                                val threshold = evaluatedParams["threshold"] ?: 10f
                                val smoothing = evaluatedParams["smoothing"] ?: 180f
                                val lowHz = evaluatedParams["lowHz"] ?: 20f
                                val highHz = evaluatedParams["highHz"] ?: 16000f
                                val peakHold = evaluatedParams["peakHold"] ?: 0f
                                val beatPulse = (evaluatedParams["beatPulse"] ?: 0f).coerceIn(0f, 100f) / 100f
                                val windowSec = evaluatedParams["windowSec"] ?: 2.0f
                                val phaseDeg = evaluatedParams["phase"] ?: 0f
                                val volScale = effectiveVolume(linked).coerceIn(0f, 2f)

                                when (layer.waveformMode.lowercase()) {
                                    "scroll", "live" -> {
                                        resolvedWaveformSamples = analysis.scrollWindowAt(
                                            sourceMs = targetTimeMs,
                                            barCount = barCount,
                                            windowSec = windowSec,
                                            sensitivityPct = sensitivity,
                                            thresholdPct = threshold,
                                            volumeScale = volScale
                                        ).asList()
                                    }
                                    "level" -> {
                                        resolvedWaveformSamples = analysis.levelAt(
                                            sourceMs = targetTimeMs,
                                            barCount = barCount,
                                            releaseMs = smoothing,
                                            sensitivityPct = sensitivity,
                                            thresholdPct = threshold,
                                            phaseDeg = phaseDeg,
                                            volumeScale = volScale
                                        ).asList()
                                    }
                                    "static" -> {
                                        resolvedWaveformSamples = analysis.staticOverview(
                                            barCount = barCount,
                                            sensitivityPct = sensitivity,
                                            thresholdPct = threshold,
                                            volumeScale = volScale
                                        ).asList()
                                    }
                                    else -> {
                                        if (layer.waveformSignal.equals("rms", ignoreCase = true)) {
                                            resolvedWaveformSamples = analysis.levelAt(
                                                sourceMs = targetTimeMs,
                                                barCount = barCount,
                                                releaseMs = smoothing,
                                                sensitivityPct = sensitivity,
                                                thresholdPct = threshold,
                                                phaseDeg = phaseDeg,
                                                volumeScale = volScale
                                            ).asList()
                                        } else {
                                            val sample = analysis.bandsAt(
                                                sourceMs = targetTimeMs,
                                                barCount = barCount,
                                                lowHz = lowHz,
                                                highHz = highHz,
                                                sensitivityPct = sensitivity,
                                                thresholdPct = threshold,
                                                releaseMs = smoothing,
                                                peakHoldPct = peakHold,
                                                volumeScale = volScale
                                            )
                                            resolvedWaveformSamples = sample.levels.asList()
                                            if (peakHold > 0.5f) {
                                                resolvedPeakHolds = sample.peaks.asList()
                                            }
                                        }
                                    }
                                }
                                samplesPreScaled = true

                                if (beatPulse > 0.005f) {
                                    val flux = analysis.fluxLevel(targetTimeMs)
                                    beatScale = 1f + flux * beatPulse * 0.45f
                                }
                            }
                        }
                    }

                    val path = ShapeTools.getPathForShapeType(
                        shapeType = layer.shapeType,
                        params = evaluatedParams,
                        bezierData = activeBezier,
                        waveformSamples = resolvedWaveformSamples,
                        waveformStyle = layer.waveformStyle,
                        waveformPeakHolds = resolvedPeakHolds,
                        beatScale = beatScale,
                        waveformSamplesPreScaled = samplesPreScaled
                    )
                    val allowFill = ShapeTools.supportsFill(layer.shapeType, activeBezier, layer.waveformStyle) && Color.alpha(layer.fillColor) > 0
                    val allowStroke = layer.strokeWidth > 0f && Color.alpha(layer.strokeColor) > 0

                    val boundsRect = RectF()
                    path.computeBounds(boundsRect, true)
                    val strokePad = if (allowStroke) shapeStrokePaint.strokeWidth * 0.5f else 0f
                    val bLeft = boundsRect.left - strokePad
                    val bTop = boundsRect.top - strokePad
                    val bRight = boundsRect.right + strokePad
                    val bBottom = boundsRect.bottom + strokePad
                    val bWidth = (bRight - bLeft).coerceAtLeast(1f)
                    val bHeight = (bBottom - bTop).coerceAtLeast(1f)
                    val shapeClipL = bLeft + cropL * bWidth
                    val shapeClipT = bTop + cropT * bHeight
                    val shapeClipR = bRight - cropR * bWidth
                    val shapeClipB = bBottom - cropB * bHeight

                    if (rasterEffects.isNotEmpty()) {
                        try {
                            val halfExtentW = maxOf(kotlin.math.abs(boundsRect.left), kotlin.math.abs(boundsRect.right), 60f)
                            val halfExtentH = maxOf(kotlin.math.abs(boundsRect.top), kotlin.math.abs(boundsRect.bottom), 60f)
                            val pad = (maxRasterPadding + layer.strokeWidth + 24f).toInt().coerceAtLeast(24)
                            val bmpW = (halfExtentW * 2f).toInt() + 2 * pad
                            val bmpH = (halfExtentH * 2f).toInt() + 2 * pad
                            val offscreen = Bitmap.createBitmap(bmpW.coerceAtLeast(64), bmpH.coerceAtLeast(64), Bitmap.Config.ARGB_8888)
                            val offCanvas = Canvas(offscreen)
                            offCanvas.translate(bmpW / 2f, bmpH / 2f)
                            if (hasCrop) {
                                offCanvas.save()
                                offCanvas.clipRect(shapeClipL, shapeClipT, shapeClipR, shapeClipB)
                            }
                            if (allowFill) {
                                offCanvas.drawPath(path, shapeFillPaint)
                            }
                            if (allowStroke) {
                                offCanvas.drawPath(path, shapeStrokePaint)
                            }
                            if (hasCrop) {
                                offCanvas.restore()
                            }
                            val processed = applyRasterEffectStack(
                                sourceBitmap = offscreen,
                                layer = layer,
                                curTime = curTimeMs,
                                scope = scope,
                                allSceneLayers = allSceneLayers,
                                bitmapCache = bitmapCache,
                                videoFrameProvider = videoFrameProvider,
                                videoFullSizeProvider = videoFullSizeProvider,
                                videoLayerFrameProvider = videoLayerFrameProvider,
                                videoLayerFullSizeProvider = videoLayerFullSizeProvider,
                                projectBpm = projectBpm,
                                beatsEnabled = beatsEnabled
                            )
                            canvas.drawBitmap(processed, -bmpW / 2f, -bmpH / 2f, layerPaint)
                        } catch (e: Exception) {
                            android.util.Log.e("FrameRenderer", "Failed rasterizing ShapeLayer ${layer.name}", e)
                            if (hasCrop) {
                                canvas.save()
                                canvas.clipRect(shapeClipL, shapeClipT, shapeClipR, shapeClipB)
                            }
                            if (allowFill) canvas.drawPath(path, shapeFillPaint)
                            if (allowStroke) canvas.drawPath(path, shapeStrokePaint)
                            if (hasCrop) {
                                canvas.restore()
                            }
                        }
                    } else {
                        if (hasCrop) {
                            canvas.save()
                            canvas.clipRect(shapeClipL, shapeClipT, shapeClipR, shapeClipB)
                        }
                        if (allowFill) canvas.drawPath(path, shapeFillPaint)
                        if (allowStroke) canvas.drawPath(path, shapeStrokePaint)
                        if (hasCrop) {
                            canvas.restore()
                        }
                    }
                }
                is TextLayer -> {
                    val (halfW, halfH) = getLayerHalfBounds(layer)
                    if (rasterEffects.isNotEmpty()) {
                        try {
                            val pad = (maxRasterPadding + 20f).toInt().coerceAtLeast(20)
                            val bmpW = (2 * halfW + 2 * pad).toInt().coerceAtLeast(60)
                            val bmpH = (2 * halfH + 2 * pad).toInt().coerceAtLeast(60)
                            val offscreen = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                            val offCanvas = Canvas(offscreen)
                            offCanvas.translate(bmpW / 2f, bmpH / 2f)
                            drawTextLayerContent(layer, offCanvas, opacity)
                            val processed = applyRasterEffectStack(
                                sourceBitmap = offscreen,
                                layer = layer,
                                curTime = curTimeMs,
                                scope = scope,
                                allSceneLayers = allSceneLayers,
                                bitmapCache = bitmapCache,
                                videoFrameProvider = videoFrameProvider,
                                videoFullSizeProvider = videoFullSizeProvider,
                                videoLayerFrameProvider = videoLayerFrameProvider,
                                videoLayerFullSizeProvider = videoLayerFullSizeProvider
                            )
                            canvas.drawBitmap(processed, -bmpW / 2f, -bmpH / 2f, layerPaint)
                        } catch (e: Exception) {
                            drawTextLayerContent(layer, canvas, opacity)
                        }
                    } else {
                        drawTextLayerContent(layer, canvas, opacity)
                    }
                }
                is AudioLayer -> {
                    // Nothing visual
                }
                is MidiNoteLayer -> {
                    // Nothing visual
                }
                is Model3DLayer -> {
                    val mRotX = KeyframeInterpolator.evaluateFloat(layer.rotX, localTimeMs, 15f)
                    val mRotY = KeyframeInterpolator.evaluateFloat(layer.rotY, localTimeMs, -25f)
                    val mRotZ = KeyframeInterpolator.evaluateFloat(layer.rotZ, localTimeMs, 0f)
                    val mScale = KeyframeInterpolator.evaluateFloat(layer.modelScale, localTimeMs, 1f)
                    val modelBmp = Model3DRenderer.renderModelToBitmap(
                        context = appContext,
                        layer = layer,
                        rotXDeg = mRotX,
                        rotYDeg = mRotY,
                        rotZDeg = mRotZ,
                        modelScale = mScale,
                        renderSize = 512
                    )
                    if (modelBmp != null) {
                        val targetSource = if (maxRasterPadding > 0f) {
                            val pad = maxRasterPadding.toInt()
                            val padded = Bitmap.createBitmap(
                                modelBmp.width + 2 * pad,
                                modelBmp.height + 2 * pad,
                                Bitmap.Config.ARGB_8888
                            )
                            val padCanvas = Canvas(padded)
                            padCanvas.drawBitmap(modelBmp, pad.toFloat(), pad.toFloat(), null)
                            padded
                        } else {
                            modelBmp
                        }
                        val processedBitmap = applyRasterEffectStack(
                            sourceBitmap = targetSource,
                            layer = layer,
                            curTime = curTimeMs,
                            scope = scope,
                            allSceneLayers = allSceneLayers,
                            bitmapCache = bitmapCache,
                            videoFrameProvider = videoFrameProvider,
                            videoFullSizeProvider = videoFullSizeProvider,
                            videoLayerFrameProvider = videoLayerFrameProvider,
                            videoLayerFullSizeProvider = videoLayerFullSizeProvider
                        )
                        canvas.drawBitmap(processedBitmap, -processedBitmap.width / 2f, -processedBitmap.height / 2f, layerPaint)
                    } else {
                        shapeFillPaint.color = Color.rgb(74, 45, 55)
                        canvas.drawRoundRect(RectF(-halfW, -halfH, halfW, halfH), 24f, 24f, shapeFillPaint)
                        shapeStrokePaint.color = Color.rgb(239, 83, 80)
                        shapeStrokePaint.strokeWidth = 3f
                        canvas.drawRoundRect(RectF(-halfW, -halfH, halfW, halfH), 24f, 24f, shapeStrokePaint)
                        val origFile = layer.originalPath?.substringAfterLast('\\')?.substringAfterLast('/') ?: layer.name
                        canvas.drawText("Missing 3D: $origFile", (-halfW + 32f).coerceAtLeast(-180f), 0f, textPaint)
                    }
                }
                is GroupLayer -> {
                    val needsOffscreen = rasterEffects.isNotEmpty() || opacity < 0.999f || layer.blendMode != "NORMAL" || layer.isMask
                    if (!needsOffscreen) {
                        canvas.save()
                        canvas.translate(-projWidth / 2f, -projHeight / 2f)
                        renderLayersList(
                            canvas = canvas,
                            layers = layer.children,
                            curTimeMs = curTimeMs,
                            projWidth = projWidth,
                            projHeight = projHeight,
                            bitmapCache = bitmapCache,
                            videoFrameProvider = videoFrameProvider,
                            videoFullSizeProvider = videoFullSizeProvider,
                            selectedLayerId = selectedLayerId,
                            isExport = isExport,
                            scope = scope,
                            allSceneLayers = allSceneLayers,
                            videoLayerFrameProvider = videoLayerFrameProvider,
                            videoLayerFullSizeProvider = videoLayerFullSizeProvider,
                            projectBpm = projectBpm,
                            beatsEnabled = beatsEnabled
                        )
                        canvas.restore()
                    } else {
                        try {
                            val groupBitmap = Bitmap.createBitmap(
                                projWidth.coerceAtLeast(1),
                                projHeight.coerceAtLeast(1),
                                Bitmap.Config.ARGB_8888
                            )
                            val groupCanvas = Canvas(groupBitmap)
                            renderLayersList(
                                canvas = groupCanvas,
                                layers = layer.children,
                                curTimeMs = curTimeMs,
                                projWidth = projWidth,
                                projHeight = projHeight,
                                bitmapCache = bitmapCache,
                                videoFrameProvider = videoFrameProvider,
                                videoFullSizeProvider = videoFullSizeProvider,
                                selectedLayerId = selectedLayerId,
                                isExport = isExport,
                                scope = scope,
                                allSceneLayers = allSceneLayers,
                                videoLayerFrameProvider = videoLayerFrameProvider,
                                videoLayerFullSizeProvider = videoLayerFullSizeProvider,
                                projectBpm = projectBpm,
                                beatsEnabled = beatsEnabled
                            )
                            val processedGroup = applyRasterEffectStack(
                                sourceBitmap = groupBitmap,
                                layer = layer,
                                curTime = curTimeMs,
                                scope = scope,
                                allSceneLayers = allSceneLayers,
                                bitmapCache = bitmapCache,
                                videoFrameProvider = videoFrameProvider,
                                videoFullSizeProvider = videoFullSizeProvider,
                                videoLayerFrameProvider = videoLayerFrameProvider,
                                videoLayerFullSizeProvider = videoLayerFullSizeProvider,
                                projectBpm = projectBpm,
                                beatsEnabled = beatsEnabled
                            )
                            val groupPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                                alpha = (opacity * 255).toInt()
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pMode is android.graphics.BlendMode) {
                                    blendMode = if (pMode == android.graphics.BlendMode.SRC_OVER) null else pMode
                                } else if (pMode is PorterDuff.Mode) {
                                    xfermode = if (pMode == PorterDuff.Mode.SRC_OVER) null else PorterDuffXfermode(pMode)
                                }
                            }
                            canvas.drawBitmap(processedGroup, -processedGroup.width / 2f, -processedGroup.height / 2f, groupPaint)
                        } catch (e: Exception) {
                            android.util.Log.e("FrameRenderer", "Failed to composite GroupLayer ${layer.name}", e)
                        }
                    }
                }
            }

            // Selection transform handles (preview only) - bounds/rotation/scale handles are invisible
            if (!isExport && layer.id == selectedLayerId && layer !is AudioLayer && layer !is MidiNoteLayer) {
                // Evaluated pivot crosshair at (pivotOffsetX, pivotOffsetY)
                canvas.drawLine(pivotOffsetX - 16f, pivotOffsetY, pivotOffsetX + 16f, pivotOffsetY, pivotPaint)
                canvas.drawLine(pivotOffsetX, pivotOffsetY - 16f, pivotOffsetX, pivotOffsetY + 16f, pivotPaint)
                canvas.drawCircle(pivotOffsetX, pivotOffsetY, 6f, pDotPaint)
            }

            canvas.restore()
        }
    }
}
