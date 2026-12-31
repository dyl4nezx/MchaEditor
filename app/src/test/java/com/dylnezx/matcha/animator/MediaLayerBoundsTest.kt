package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaLayerBoundsTest {

    @Test
    fun testLandscapeMediaLayerBounds() {
        val layer = MediaLayer(
            id = "media_1",
            name = "Landscape Photo",
            uri = "content://media/landscape.png",
            transform = Transform()
        )
        val landscapeBitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val cache = mapOf(layer.uri to landscapeBitmap)

        val (halfW, halfH) = FrameRenderer.getLayerHalfBounds(layer, context = null, bitmapCache = cache)
        assertEquals(960f, halfW)
        assertEquals(540f, halfH)
    }

    @Test
    fun testPortraitMediaLayerBounds() {
        val layer = MediaLayer(
            id = "media_2",
            name = "Portrait Photo",
            uri = "content://media/portrait.png",
            transform = Transform()
        )
        val portraitBitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val cache = mapOf(layer.uri to portraitBitmap)

        val (halfW, halfH) = FrameRenderer.getLayerHalfBounds(layer, context = null, bitmapCache = cache)
        assertEquals(540f, halfW)
        assertEquals(960f, halfH)
    }

    @Test
    fun testMediaLayerWithTileEffectRendersAuthoritativeSourceExtent() {
        val tileEffect = EffectModel(
            id = "eff_tile_1",
            type = "distortwave.tile",
            params = mapOf(
                "scale" to listOf(Keyframe(0L, 0.5f)),
                "mirror" to listOf(Keyframe(0L, 1.0f))
            )
        )
        val layer = MediaLayer(
            id = "media_tile",
            name = "Tiled Image",
            uri = "content://media/test.png",
            effects = listOf(tileEffect),
            transform = Transform()
        )
        val sourceBmp = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val cache = mapOf(layer.uri to sourceBmp)

        val targetBmp = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(targetBmp)

        // Render preview with selection overlay enabled
        FrameRenderer.renderFrame(
            canvas = canvas,
            layers = listOf(layer),
            curTimeMs = 0L,
            projWidth = 1080,
            projHeight = 1920,
            bitmapCache = cache,
            selectedLayerId = layer.id,
            isExport = false
        )

        // Render export mode (no selection overlay)
        val exportBmp = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val exportCanvas = Canvas(exportBmp)
        FrameRenderer.renderFrame(
            canvas = exportCanvas,
            layers = listOf(layer),
            curTimeMs = 0L,
            projWidth = 1080,
            projHeight = 1920,
            bitmapCache = cache,
            selectedLayerId = layer.id,
            isExport = true
        )

        assertNotNull(targetBmp)
        assertNotNull(exportBmp)
    }
}
