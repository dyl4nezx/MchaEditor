package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.engine.audio.AudioDspPlayer
import com.dylnezx.matcha.animator.engine.audio.CarrierSourceRef
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import com.dylnezx.matcha.animator.engine.render.RenderThread
import com.dylnezx.matcha.animator.engine.render.VideoFrameSource
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlaybackSyncAndPerformanceTest {

    @Test
    fun masterClockFromAudioTimestampComputesExactTimelineMs() {
        // 48000 frames at 48kHz = 1000ms, plus 25ms elapsed since timestamp = 1025ms
        // With layerStartTimeMs=2000 and startOffsetMs=500 -> 2000 + 500 + 1025 = 3525ms
        val pos = AudioDspPlayer.computeTimelinePositionFromTimestamp(
            framePosition = 48_000L,
            timestampNanoTime = 1_000_000_000L,
            nowNanoTime = 1_025_000_000L,
            sampleRate = 48_000,
            startOffsetMs = 500L,
            layerStartTimeMs = 2000L
        )
        assertEquals(3525L, pos)
    }

    @Test
    fun masterClockReturnsNullWhenUnstartedOrInvalid() {
        assertNull(
            AudioDspPlayer.computeTimelinePositionFromTimestamp(
                framePosition = 0L,
                timestampNanoTime = 100L,
                nowNanoTime = 200L,
                sampleRate = 44100,
                startOffsetMs = 0L,
                layerStartTimeMs = 0L
            )
        )
        assertNull(
            AudioDspPlayer.computeTimelinePositionFromTimestamp(
                framePosition = 1000L,
                timestampNanoTime = 100L,
                nowNanoTime = 200L,
                sampleRate = 0,
                startOffsetMs = 0L,
                layerStartTimeMs = 0L
            )
        )
    }

    @Test
    fun reconcileClockUsesMasterWhenActiveAndFallsBackToWallWhenNull() {
        assertEquals(1250L, AudioDspPlayer.reconcileClockWithMaster(wallNextMs = 1250L, masterAudioMs = null))
        assertEquals(1180L, AudioDspPlayer.reconcileClockWithMaster(wallNextMs = 1250L, masterAudioMs = 1180L))
        assertEquals(1255L, AudioDspPlayer.reconcileClockWithMaster(wallNextMs = 1250L, masterAudioMs = 1255L))
    }

    @Test
    fun dspProcessKeyIgnoresUnreferencedCarrierLayersAndDetectsEffectChanges() {
        val eqEffect = EffectModel(
            id = "e1",
            type = "LowPass",
            params = mapOf("cutoff" to listOf(Keyframe(0L, 1200f)))
        )
        val carriers1 = mapOf(
            "unrelated_layer" to CarrierSourceRef("unrelated_layer", "content://a.wav", 0L, 1f)
        )
        val carriers2 = mapOf(
            "unrelated_layer" to CarrierSourceRef("unrelated_layer", "content://b.wav", 500L, 0.5f)
        )

        val key1 = AudioDspPlayer.DspProcessKey.create(
            uri = "content://track.wav",
            effects = listOf(eqEffect),
            volume = 1f,
            tempoStretchRatio = 1f,
            carrierSources = carriers1,
            layerStartTimeMs = 0L,
            projectBpm = 120f
        )
        val key2 = AudioDspPlayer.DspProcessKey.create(
            uri = "content://track.wav",
            effects = listOf(eqEffect),
            volume = 1f,
            tempoStretchRatio = 1f,
            carrierSources = carriers2,
            layerStartTimeMs = 0L,
            projectBpm = 120f
        )
        assertEquals(key1, key2)

        val vocoderEffect = EffectModel(
            id = "e2",
            type = "BandVocoder",
            stringParams = mapOf("CarrierLayerId" to "carrier_1")
        )
        val vKey1 = AudioDspPlayer.DspProcessKey.create(
            uri = "content://track.wav",
            effects = listOf(vocoderEffect),
            volume = 1f,
            tempoStretchRatio = 1f,
            carrierSources = mapOf("carrier_1" to CarrierSourceRef("carrier_1", "content://c1.wav")),
            layerStartTimeMs = 0L,
            projectBpm = 120f
        )
        val vKey2 = AudioDspPlayer.DspProcessKey.create(
            uri = "content://track.wav",
            effects = listOf(vocoderEffect),
            volume = 1f,
            tempoStretchRatio = 1f,
            carrierSources = mapOf("carrier_1" to CarrierSourceRef("carrier_1", "content://c2.wav")),
            layerStartTimeMs = 0L,
            projectBpm = 120f
        )
        assertNotEquals(vKey1, vKey2)
    }

    @Test
    fun videoFrameSourceTightensSkipSlackAndEdgeDuringPlayback() {
        assertEquals(40_000L, VideoFrameSource.computeSkipSlackUs(isPlaying = true))
        assertEquals(200_000L, VideoFrameSource.computeSkipSlackUs(isPlaying = false))

        assertEquals(480, VideoFrameSource.computeEffectiveMaxEdge(baseMaxEdge = 640, sourceMaxDim = 1920, isPlaying = true))
        assertEquals(640, VideoFrameSource.computeEffectiveMaxEdge(baseMaxEdge = 640, sourceMaxDim = 1920, isPlaying = false))
        assertEquals(640, VideoFrameSource.computeEffectiveMaxEdge(baseMaxEdge = 640, sourceMaxDim = 720, isPlaying = true))
    }

    @Test
    fun renderThreadLazyDecoderWindowIncludesNearAndExcludesFarLayers() {
        val layer = MediaLayer(
            id = "vid_far",
            name = "Clip",
            transform = Transform(),
            uri = "content://video.mp4",
            startTimeMs = 5000L,
            durationMs = 2000L
        )
        assertFalse(RenderThread.isLayerInDecoderWindow(layer, 2000L))
        assertTrue(RenderThread.isLayerInDecoderWindow(layer, 3500L))
        assertTrue(RenderThread.isLayerInDecoderWindow(layer, 6000L))
        assertTrue(RenderThread.isLayerInDecoderWindow(layer, 8000L))
        assertFalse(RenderThread.isLayerInDecoderWindow(layer, 9500L))
    }

    @Test
    fun frameRendererQueriesVideoProviderPerLayerIdForOverlappingSameUriClips() {
        val sharedUri = "content://shared_clip.mp4"
        val clipA = MediaLayer(
            id = "layer_a",
            name = "Clip A",
            transform = Transform(),
            uri = sharedUri,
            startTimeMs = 0L,
            durationMs = 4000L,
            sourceOffsetMs = 0L
        )
        val clipB = MediaLayer(
            id = "layer_b",
            name = "Clip B",
            transform = Transform(),
            uri = sharedUri,
            startTimeMs = 1000L,
            durationMs = 4000L,
            sourceOffsetMs = 2500L
        )

        val requests = mutableListOf<Triple<String, String, Long>>()
        val bmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888))

        FrameRenderer.renderFrame(
            canvas = canvas,
            layers = listOf(clipA, clipB),
            curTimeMs = 1500L,
            projWidth = 320,
            projHeight = 320,
            videoLayerFrameProvider = { layerId, uri, timeMs ->
                requests.add(Triple(layerId, uri, timeMs))
                bmp
            },
            videoLayerFullSizeProvider = { _, _ -> 100 to 100 }
        )

        assertTrue(requests.any { it.first == "layer_a" && it.second == sharedUri && it.third == 1500L })
        assertTrue(requests.any { it.first == "layer_b" && it.second == sharedUri && it.third == 3000L })
    }
}
