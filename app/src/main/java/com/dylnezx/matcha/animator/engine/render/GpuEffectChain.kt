package com.dylnezx.matcha.animator.engine.render

import android.graphics.*
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache
import com.dylnezx.matcha.animator.engine.effects.EffectRegistry
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import java.util.concurrent.ConcurrentHashMap

/**
 * Hardware-accelerated GPU effect chain using RenderNode and RenderEffect on Android 12+ (API 31+).
 * Fuses ColorMatrix operations, builds native RenderEffects (including GaussianBlur and AGSL shaders),
 * and avoids expensive CPU per-pixel bitmap manipulation during preview rendering.
 */
object GpuEffectChain {

    private val renderNodePool = ConcurrentHashMap<String, RenderNode>()

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            renderNodePool.values.forEach { node ->
                try {
                    node.discardDisplayList()
                } catch (_: Exception) {}
            }
        }
        renderNodePool.clear()
    }

    /**
     * Attempts to render layer content with effects using RenderNode + RenderEffect.
     * Returns true if successfully drawn on hardware canvas, or false if fallback to CPU stack is required.
     */
    fun tryDraw(
        canvas: Canvas,
        sourceBitmap: Bitmap,
        layer: Layer,
        curTimeMs: Long,
        projWidth: Int,
        projHeight: Int,
        maxRasterPadding: Float,
        pixelScale: Float,
        opacity: Float,
        isExport: Boolean,
        scope: String = "preview"
    ): Boolean {
        if (isExport) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        if (!canvas.isHardwareAccelerated) return false
        if (!layer.blendMode.equals("NORMAL", ignoreCase = true) || layer.isMask) return false

        val rasterEffects = layer.effects.filter { effectModel ->
            val effect = EffectInstanceCache.get(scope, layer.id, effectModel)
            effect != null && effect !is TransformEffect
        }
        if (rasterEffects.isEmpty()) return false

        val chain = buildRenderEffectChain(
            layer = layer,
            rasterEffects = rasterEffects,
            curTimeMs = curTimeMs,
            sourceWidth = sourceBitmap.width,
            sourceHeight = sourceBitmap.height,
            scope = scope
        ) ?: return false

        return try {
            drawWithRenderNode(
                canvas = canvas,
                sourceBitmap = sourceBitmap,
                layerId = layer.id,
                chainEffect = chain,
                maxRasterPadding = maxRasterPadding,
                pixelScale = pixelScale,
                opacity = opacity
            )
        } catch (e: Exception) {
            Log.w("GpuEffectChain", "GPU render failed, fallback to CPU: ${layer.name}", e)
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun buildRenderEffectChain(
        layer: Layer,
        rasterEffects: List<EffectModel>,
        curTimeMs: Long,
        sourceWidth: Int,
        sourceHeight: Int,
        scope: String
    ): RenderEffect? {
        val effectTime = getEffectTime(layer, curTimeMs)
        var currentChain: RenderEffect? = null
        var pendingCm: ColorMatrix? = null

        fun flushColorMatrix() {
            val cm = pendingCm ?: return
            pendingCm = null
            val filterEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
            currentChain = if (currentChain == null) {
                filterEffect
            } else {
                RenderEffect.createChainEffect(filterEffect, currentChain!!)
            }
        }

        for (effectModel in rasterEffects) {
            val effect = EffectInstanceCache.get(scope, layer.id, effectModel) ?: return null
            if (effect.needsMapLayer()) return null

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
            effect.setParameter("time", curTimeMs / 1000f)
            effect.setParameter("resolutionX", sourceWidth.toFloat())
            effect.setParameter("resolutionY", sourceHeight.toFloat())

            val cm = effect.getColorMatrix()
            if (cm != null) {
                if (pendingCm == null) {
                    pendingCm = ColorMatrix(cm)
                } else {
                    pendingCm!!.postConcat(cm)
                }
                continue
            }

            flushColorMatrix()

            val nativeRenderEffect = effect.getRenderEffect()
            if (nativeRenderEffect != null) {
                currentChain = if (currentChain == null) {
                    nativeRenderEffect
                } else {
                    RenderEffect.createChainEffect(nativeRenderEffect, currentChain!!)
                }
                continue
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val shader = effect.getRuntimeShader()
                if (shader != null) {
                    val shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, "image")
                    currentChain = if (currentChain == null) {
                        shaderEffect
                    } else {
                        RenderEffect.createChainEffect(shaderEffect, currentChain!!)
                    }
                    continue
                }
            }

            // Cannot represent this effect on GPU RenderEffect chain; fallback to CPU stack
            return null
        }

        flushColorMatrix()
        return currentChain
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun drawWithRenderNode(
        canvas: Canvas,
        sourceBitmap: Bitmap,
        layerId: String,
        chainEffect: RenderEffect,
        maxRasterPadding: Float,
        pixelScale: Float,
        opacity: Float
    ): Boolean {
        val pad = maxRasterPadding.toInt()
        val totalW = sourceBitmap.width + 2 * pad
        val totalH = sourceBitmap.height + 2 * pad
        if (totalW <= 0 || totalH <= 0) return false

        val node = renderNodePool.getOrPut(layerId) {
            RenderNode("gpu_effect_$layerId")
        }

        node.setPosition(0, 0, totalW, totalH)
        val recordingCanvas = node.beginRecording(totalW, totalH)
        try {
            if (pad > 0) {
                recordingCanvas.drawBitmap(sourceBitmap, pad.toFloat(), pad.toFloat(), null)
            } else {
                recordingCanvas.drawBitmap(sourceBitmap, 0f, 0f, null)
            }
        } finally {
            node.endRecording()
        }

        node.setRenderEffect(chainEffect)
        node.alpha = opacity.coerceIn(0f, 1f)
        node.setHasOverlappingRendering(true)

        canvas.save()
        canvas.scale(pixelScale, pixelScale)
        canvas.translate(-totalW / 2f, -totalH / 2f)
        canvas.drawRenderNode(node)
        canvas.restore()
        return true
    }
}
