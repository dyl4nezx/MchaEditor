package com.dylnezx.matcha.animator.engine.render

import android.content.Context
import android.graphics.PointF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.findLayerRecursive
import com.dylnezx.matcha.animator.data.model.getEffectTime
import com.dylnezx.matcha.animator.data.model.replaceLayerRecursive
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.transform.updateOrInsertKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.updatePropertyVal
import kotlin.math.atan2

class RenderSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {

    private var renderThread: RenderThread? = null
    private var projWidth: Int = 1080
    private var projHeight: Int = 1920
    private var projBackgroundColor: Int = 0xFF141416.toInt()
    private var projBpm: Float = 120f
    private var projBeatsEnabled: Boolean = false
    private var currentLayers: List<Layer> = emptyList()
    private var selectedLayerId: String? = null
    private var currentTimeMs: Long = 0L
    private var isPlayingState: Boolean = false

    var onLayerSelected: ((String?) -> Unit)? = null
    var onTransformChanged: ((String, Transform) -> Unit)? = null

    private enum class TouchMode {
        NONE, DRAG_MOVE, DRAG_SCALE, DRAG_ROTATE, DRAG_PIVOT
    }

    private var touchMode = TouchMode.NONE
    private var lastTouchProjectX = 0f
    private var lastTouchProjectY = 0f
    private var initialRotation = 0f
    private var initialAngle = 0f
    private var initialScaleX = 1f
    private var initialScaleY = 1f
    private var initialDistance = 1f

    init {
        FrameRenderer.setContext(context)
        holder.addCallback(this)
    }

    fun setProjectDimensions(width: Int, height: Int) {
        projWidth = width
        projHeight = height
        renderThread?.setProjectDimensions(width, height)
    }

    fun setProjectBackgroundColor(color: Int) {
        if (projBackgroundColor != color) {
            projBackgroundColor = color
            renderThread?.setProjectBackgroundColor(color)
        }
    }

    fun setProjectBpm(bpm: Float) {
        if (projBpm != bpm) {
            projBpm = bpm
            renderThread?.setProjectBpm(bpm)
        }
    }

    fun setBeatsEnabled(enabled: Boolean) {
        if (projBeatsEnabled != enabled) {
            projBeatsEnabled = enabled
            renderThread?.setBeatsEnabled(enabled)
        }
    }

    fun setLayers(layers: List<Layer>) {
        if (layers === currentLayers) return
        currentLayers = layers
        renderThread?.setLayers(layers)
    }

    fun setSelectedLayerId(layerId: String?) {
        selectedLayerId = layerId
        renderThread?.selectedLayerId = layerId
    }

    fun setCurrentTimeMs(timeMs: Long) {
        currentTimeMs = timeMs
        renderThread?.currentTimeMs = timeMs
    }

    fun setIsPlaying(playing: Boolean) {
        isPlayingState = playing
        renderThread?.isPlaying = playing
    }

    fun prepareAtBlocking(timeMs: Long, timeoutMs: Long = 2000L) {
        currentTimeMs = timeMs
        renderThread?.prepareAt(timeMs, timeoutMs)
    }

    fun getSyncSnapshot(): RenderThread.RenderSyncSnapshot? {
        return renderThread?.getSyncSnapshot()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        renderThread = RenderThread(context, holder).apply {
            setProjectDimensions(projWidth, projHeight)
            setProjectBackgroundColor(projBackgroundColor)
            setProjectBpm(projBpm)
            setBeatsEnabled(projBeatsEnabled)
            setLayers(currentLayers)
            selectedLayerId = this@RenderSurfaceView.selectedLayerId
            isPlaying = this@RenderSurfaceView.isPlayingState
            currentTimeMs = this@RenderSurfaceView.currentTimeMs
            start()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        renderThread?.onSurfaceChanged(width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        var retry = true
        renderThread?.setRunning(false)
        while (retry) {
            try {
                renderThread?.join()
                retry = false
            } catch (e: InterruptedException) {
                // Retry
            }
        }
        renderThread = null
    }

    private fun screenToProjectCoords(screenX: Float, screenY: Float): PointF {
        val viewW = width.toFloat()
        val viewH = height.toFloat()
        val scale = Math.min(viewW / projWidth, viewH / projHeight)
        val scaledW = projWidth * scale
        val scaledH = projHeight * scale
        val dx = (viewW - scaledW) / 2f
        val dy = (viewH - scaledH) / 2f

        val projX = (screenX - dx) / scale
        val projY = (screenY - dy) / scale
        return PointF(projX, projY)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pt = screenToProjectCoords(event.x, event.y)
        val selLayer = currentLayers.findLayerRecursive(selectedLayerId)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchProjectX = pt.x
                lastTouchProjectY = pt.y

                val selActive = selLayer != null &&
                    selLayer.isVisible &&
                    currentTimeMs >= selLayer.startTimeMs &&
                    currentTimeMs < selLayer.startTimeMs + selLayer.durationMs
                if (selActive && selLayer !is com.dylnezx.matcha.animator.data.model.AudioLayer) {
                    val t = selLayer.transform
                    val selLocalMs = getEffectTime(selLayer, currentTimeMs)
                    val currentPx = KeyframeInterpolator.evaluateFloat(t.positionX, selLocalMs, 0f)
                    val currentPy = KeyframeInterpolator.evaluateFloat(t.positionY, selLocalMs, 0f)
                    val rot = KeyframeInterpolator.evaluateFloat(t.rotation, selLocalMs, 0f)
                    val sx = KeyframeInterpolator.evaluateFloat(t.scaleX, selLocalMs, 1f)
                    val sy = KeyframeInterpolator.evaluateFloat(t.scaleY, selLocalMs, 1f)
                    val effSx = sx * (if (t.flipHorizontal) -1f else 1f)
                    val effSy = sy * (if (t.flipVertical) -1f else 1f)
                    
                    val lx = projWidth / 2f + currentPx
                    val ly = projHeight / 2f + currentPy
                    val (halfW, halfH) = renderThread?.getLayerHalfBounds(selLayer) ?: (150f to 150f)
                    val pX = KeyframeInterpolator.evaluateFloat(t.pivotX, selLocalMs, 0.5f)
                    val pY = KeyframeInterpolator.evaluateFloat(t.pivotY, selLocalMs, 0.5f)
                    val pivotOffsetX = (pX - 0.5f) * (2f * halfW)
                    val pivotOffsetY = (pY - 0.5f) * (2f * halfH)

                    val radRot = Math.toRadians(rot.toDouble())
                    val cosRot = Math.cos(radRot).toFloat()
                    val sinRot = Math.sin(radRot).toFloat()
                    val pivotProjX = lx + pivotOffsetX
                    val pivotProjY = ly + pivotOffsetY

                    // 1. Check pivot crosshair handle
                    val distToPivot = Math.hypot((pt.x - pivotProjX).toDouble(), (pt.y - pivotProjY).toDouble()).toFloat()
                    if (distToPivot < 45f) {
                        touchMode = TouchMode.DRAG_PIVOT
                        return true
                    }

                    // 2. Check rotation handle (top stalk)
                    val stalkX = 0f
                    val stalkY = -halfH - 45f
                    val dxStalk = (stalkX - pivotOffsetX) * effSx
                    val dyStalk = (stalkY - pivotOffsetY) * effSy
                    val rotHandleX = pivotProjX + (dxStalk * cosRot - dyStalk * sinRot)
                    val rotHandleY = pivotProjY + (dxStalk * sinRot + dyStalk * cosRot)

                    val distToRotHandle = Math.hypot((pt.x - rotHandleX).toDouble(), (pt.y - rotHandleY).toDouble()).toFloat()
                    if (distToRotHandle < 50f) {
                        touchMode = TouchMode.DRAG_ROTATE
                        initialRotation = rot
                        initialAngle = Math.toDegrees(atan2((pt.y - ly).toDouble(), (pt.x - lx).toDouble())).toFloat()
                        return true
                    }

                    // 3. Check 4 corner handles (scale)
                    val corners = listOf(
                        PointF(-halfW, -halfH),
                        PointF(halfW, -halfH),
                        PointF(-halfW, halfH),
                        PointF(halfW, halfH)
                    )
                    for (c in corners) {
                        val dx = (c.x - pivotOffsetX) * effSx
                        val dy = (c.y - pivotOffsetY) * effSy
                        val cornerProjX = pivotProjX + (dx * cosRot - dy * sinRot)
                        val cornerProjY = pivotProjY + (dx * sinRot + dy * cosRot)
                        val distToCorner = Math.hypot((pt.x - cornerProjX).toDouble(), (pt.y - cornerProjY).toDouble()).toFloat()
                        if (distToCorner < 50f) {
                            touchMode = TouchMode.DRAG_SCALE
                            initialScaleX = sx
                            initialScaleY = sy
                            initialDistance = Math.hypot((pt.x - lx).toDouble(), (pt.y - ly).toDouble()).toFloat().coerceAtLeast(10f)
                            return true
                        }
                    }

                    // 4. Check body of selected layer
                    val toPtX = pt.x - pivotProjX
                    val toPtY = pt.y - pivotProjY
                    val unRotX = toPtX * cosRot + toPtY * sinRot
                    val unRotY = -toPtX * sinRot + toPtY * cosRot
                    val unScaledX = if (effSx != 0f) unRotX / effSx else 0f
                    val unScaledY = if (effSy != 0f) unRotY / effSy else 0f
                    val localX = unScaledX + pivotOffsetX
                    val localY = unScaledY + pivotOffsetY

                    if (localX >= -halfW - 30f && localX <= halfW + 30f && localY >= -halfH - 30f && localY <= halfH + 30f) {
                        touchMode = TouchMode.DRAG_MOVE
                        return true
                    }
                }

                // Hit test other active visible layers
                val hitLayer = currentLayers.find { layer ->
                    if (layer is com.dylnezx.matcha.animator.data.model.AudioLayer) return@find false
                    if (!layer.isVisible || currentTimeMs < layer.startTimeMs || currentTimeMs >= layer.startTimeMs + layer.durationMs) {
                        return@find false
                    }
                    val t = layer.transform
                    val lLocalMs = getEffectTime(layer, currentTimeMs)
                    val currentPx = KeyframeInterpolator.evaluateFloat(t.positionX, lLocalMs, 0f)
                    val currentPy = KeyframeInterpolator.evaluateFloat(t.positionY, lLocalMs, 0f)
                    val lRot = KeyframeInterpolator.evaluateFloat(t.rotation, lLocalMs, 0f)
                    val lSx = KeyframeInterpolator.evaluateFloat(t.scaleX, lLocalMs, 1f) * (if (t.flipHorizontal) -1f else 1f)
                    val lSy = KeyframeInterpolator.evaluateFloat(t.scaleY, lLocalMs, 1f) * (if (t.flipVertical) -1f else 1f)
                    val lPx = KeyframeInterpolator.evaluateFloat(t.pivotX, lLocalMs, 0.5f)
                    val lPy = KeyframeInterpolator.evaluateFloat(t.pivotY, lLocalMs, 0.5f)
                    val lx = projWidth / 2f + currentPx
                    val ly = projHeight / 2f + currentPy
                    val (lHalfW, lHalfH) = renderThread?.getLayerHalfBounds(layer) ?: (150f to 150f)
                    val lPivotOffsetX = (lPx - 0.5f) * (2f * lHalfW)
                    val lPivotOffsetY = (lPy - 0.5f) * (2f * lHalfH)
                    val lPivotProjX = lx + lPivotOffsetX
                    val lPivotProjY = ly + lPivotOffsetY

                    val rad = Math.toRadians(lRot.toDouble())
                    val cosR = Math.cos(rad).toFloat()
                    val sinR = Math.sin(rad).toFloat()
                    val toX = pt.x - lPivotProjX
                    val toY = pt.y - lPivotProjY
                    val unRX = toX * cosR + toY * sinR
                    val unRY = -toX * sinR + toY * cosR
                    val unSX = if (lSx != 0f) unRX / lSx else 0f
                    val unSY = if (lSy != 0f) unRY / lSy else 0f
                    val locX = unSX + lPivotOffsetX
                    val locY = unSY + lPivotOffsetY
                    locX >= -lHalfW - 20f && locX <= lHalfW + 20f && locY >= -lHalfH - 20f && locY <= lHalfH + 20f
                }

                if (hitLayer != null) {
                    selectedLayerId = hitLayer.id
                    renderThread?.selectedLayerId = hitLayer.id
                    onLayerSelected?.invoke(hitLayer.id)
                    touchMode = TouchMode.DRAG_MOVE
                } else {
                    selectedLayerId = null
                    renderThread?.selectedLayerId = null
                    onLayerSelected?.invoke(null)
                    touchMode = TouchMode.NONE
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (selLayer == null || touchMode == TouchMode.NONE) return true

                val t = selLayer.transform
                val localMs = getEffectTime(selLayer, currentTimeMs)
                val currentPx = KeyframeInterpolator.evaluateFloat(t.positionX, localMs, 0f)
                val currentPy = KeyframeInterpolator.evaluateFloat(t.positionY, localMs, 0f)
                val lx = projWidth / 2f + currentPx
                val ly = projHeight / 2f + currentPy

                when (touchMode) {
                    TouchMode.DRAG_MOVE -> {
                        val dProjX = pt.x - lastTouchProjectX
                        val dProjY = pt.y - lastTouchProjectY
                        lastTouchProjectX = pt.x
                        lastTouchProjectY = pt.y

                        val isPosAnimated = t.isPropertyAnimated("position")
                        val updatedTransform = t.copy(
                            positionX = updatePropertyVal(t.positionX, localMs, currentPx + dProjX, isPosAnimated),
                            positionY = updatePropertyVal(t.positionY, localMs, currentPy + dProjY, isPosAnimated)
                        )
                        updateLayerTransformLive(selLayer.id, updatedTransform)
                    }
                    TouchMode.DRAG_ROTATE -> {
                        val currentAngle = Math.toDegrees(atan2((pt.y - ly).toDouble(), (pt.x - lx).toDouble())).toFloat()
                        val deltaAngle = currentAngle - initialAngle
                        val isRotAnimated = t.isPropertyAnimated("rotation")
                        val updatedTransform = t.copy(
                            rotation = updatePropertyVal(t.rotation, localMs, (initialRotation + deltaAngle) % 360f, isRotAnimated)
                        )
                        updateLayerTransformLive(selLayer.id, updatedTransform)
                    }
                    TouchMode.DRAG_SCALE -> {
                        val currentDist = Math.hypot((pt.x - lx).toDouble(), (pt.y - ly).toDouble()).toFloat().coerceAtLeast(10f)
                        val scaleFactor = currentDist / initialDistance
                        val isScaleAnimated = t.isPropertyAnimated("scale")
                        val updatedTransform = t.copy(
                            scaleX = updatePropertyVal(t.scaleX, localMs, (initialScaleX * scaleFactor).coerceIn(0.1f, 10f), isScaleAnimated),
                            scaleY = updatePropertyVal(t.scaleY, localMs, (initialScaleY * scaleFactor).coerceIn(0.1f, 10f), isScaleAnimated)
                        )
                        updateLayerTransformLive(selLayer.id, updatedTransform)
                    }
                    TouchMode.DRAG_PIVOT -> {
                        val rot = KeyframeInterpolator.evaluateFloat(t.rotation, localMs, 0f)
                        val sx = KeyframeInterpolator.evaluateFloat(t.scaleX, localMs, 1f).coerceAtLeast(0.01f)
                        val sy = KeyframeInterpolator.evaluateFloat(t.scaleY, localMs, 1f).coerceAtLeast(0.01f)
                        val (halfW, halfH) = renderThread?.getLayerHalfBounds(selLayer) ?: (150f to 150f)
                        val radRot = Math.toRadians(-rot.toDouble())
                        val cosRot = Math.cos(radRot).toFloat()
                        val sinRot = Math.sin(radRot).toFloat()
                        val dx = pt.x - lx
                        val dy = pt.y - ly
                        val localX = dx * cosRot - dy * sinRot
                        val localY = dx * sinRot + dy * cosRot
                        val newPivotX = (localX / (2f * halfW * sx) + 0.5f).coerceIn(0f, 1f)
                        val newPivotY = (localY / (2f * halfH * sy) + 0.5f).coerceIn(0f, 1f)
                        val isPivotAnimated = t.isPropertyAnimated("pivot")
                        val updatedTransform = t.copy(
                            pivotX = updatePropertyVal(t.pivotX, localMs, newPivotX, isPivotAnimated),
                            pivotY = updatePropertyVal(t.pivotY, localMs, newPivotY, isPivotAnimated)
                        )
                        updateLayerTransformLive(selLayer.id, updatedTransform)
                    }
                    else -> {}
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (selLayer != null && touchMode != TouchMode.NONE) {
                    val updatedLayer = currentLayers.findLayerRecursive(selLayer.id)
                    if (updatedLayer != null) {
                        onTransformChanged?.invoke(updatedLayer.id, updatedLayer.transform)
                    }
                }
                touchMode = TouchMode.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateLayerTransformLive(layerId: String, newTransform: Transform) {
        val target = currentLayers.findLayerRecursive(layerId) ?: return
        val updatedTarget = when (target) {
            is com.dylnezx.matcha.animator.data.model.MediaLayer -> target.copy(transform = newTransform)
            is com.dylnezx.matcha.animator.data.model.ShapeLayer -> target.copy(transform = newTransform)
            is com.dylnezx.matcha.animator.data.model.TextLayer -> target.copy(transform = newTransform)
            is com.dylnezx.matcha.animator.data.model.AudioLayer -> target.copy(transform = newTransform)
            is com.dylnezx.matcha.animator.data.model.MidiNoteLayer -> target.copy(transform = newTransform)
            is com.dylnezx.matcha.animator.data.model.Model3DLayer -> target.copy(transform = newTransform)
            is GroupLayer -> target.copy(transform = newTransform)
        }
        val updated = currentLayers.replaceLayerRecursive(updatedTarget)
        currentLayers = updated
        renderThread?.setLayers(updated)
    }
}
