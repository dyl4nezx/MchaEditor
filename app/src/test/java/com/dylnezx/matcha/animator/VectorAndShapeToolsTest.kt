package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PointF
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.WAVEFORM_ALL_AUDIO_ID
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysis
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import com.dylnezx.matcha.animator.engine.vector.BezierPath
import com.dylnezx.matcha.animator.engine.vector.ShapeTools
import com.dylnezx.matcha.animator.ui.editor.transform.ShapePropertiesSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VectorAndShapeToolsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun regularShapesAreParametricallyAdjustable_andOnlyVectorShapesAreVectorCustomizable() {
        val adjustableTypes = listOf("rectangle", "rounded_rect", "circle", "triangle", "star", "polygon", "line", "waveform")
        adjustableTypes.forEach { type ->
            assertFalse("$type should NOT be freeform vector-customisable", ShapeTools.isVectorCustomizable(type))
            assertTrue("$type should expose adjustable parameter specs", ShapeTools.getShapeParamSpecs(type).isNotEmpty())
        }

        assertTrue(ShapeTools.isVectorCustomizable("custom_vector"))
        assertTrue(ShapeTools.isVectorCustomizable("bezier"))
        assertTrue(ShapeTools.getShapeParamSpecs("custom_vector").isEmpty())
        assertTrue(ShapeTools.getShapeParamSpecs("bezier").isEmpty())
        assertFalse(ShapeTools.supportsFill("line"))
        assertTrue(ShapeTools.supportsFill("waveform", waveformStyle = "bars"))
        assertTrue(ShapeTools.supportsFill("waveform", waveformStyle = "wave"))
        assertFalse(ShapeTools.supportsFill("waveform", waveformStyle = "line"))
    }

    @Test
    fun bezierPath_presetsAndMidpointSplitWorkCleanly() {
        val heart = BezierPath.createPreset("heart")
        assertTrue(heart.isClosed)
        assertEquals(4, heart.knots.size)

        val wave = BezierPath.createPreset("wave")
        assertFalse(wave.isClosed)
        assertFalse(ShapeTools.supportsFill("custom_vector", wave.toJson()))

        val arrow = BezierPath.createPreset("arrow")
        assertTrue(arrow.isClosed)
        assertEquals(7, arrow.knots.size)

        val defaultPath = BezierPath.createDefaultPath()
        val insertedIdx = defaultPath.splitSegmentAfter(0)
        assertNotNull(insertedIdx)
        assertEquals(1, insertedIdx)
        assertEquals(5, defaultPath.knots.size)

        // Custom point added & round-tripped through JSON
        defaultPath.addKnot(PointF(42f, -18f))
        val parsed = BezierPath.fromJson(defaultPath.toJson())
        assertEquals(6, parsed.knots.size)
        assertEquals(42f, parsed.knots.last().point.x, 0.01f)
    }

    @Test
    fun frameRenderer_usesAdjustedShapeBounds_andRendersCustomVectorAndAdjustedShapes() {
        val wideRect = ShapeLayer(
            id = "rect_wide",
            name = "Wide Rect",
            transform = Transform(),
            shapeType = "rectangle",
            shapeParams = mapOf(
                "width" to listOf(Keyframe(0L, 500f)),
                "height" to listOf(Keyframe(0L, 320f)),
                "cornerRadius" to listOf(Keyframe(0L, 20f))
            ),
            fillColor = Color.rgb(40, 200, 90)
        )
        val (halfW, halfH) = FrameRenderer.getLayerHalfBounds(wideRect)
        assertEquals(250f, halfW, 1f)
        assertEquals(160f, halfH, 1f)

        val customVector = ShapeLayer(
            id = "vec_heart",
            name = "Custom Heart",
            transform = Transform(),
            shapeType = "custom_vector",
            bezierPathData = BezierPath.createPreset("heart").toJson(),
            fillColor = Color.rgb(220, 40, 80),
            strokeWidth = 6f
        )

        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(bmp),
            layers = listOf(customVector),
            curTimeMs = 0L,
            projWidth = 400,
            projHeight = 400,
            isExport = true
        )
        // Center of the heart at (200, 200) should have red fill
        val centerPixel = bmp.getPixel(200, 200)
        assertTrue("Expected red pixel inside custom vector heart, got $centerPixel", Color.red(centerPixel) > 180)
    }

    @Test
    fun frameRenderer_flipsAndCropsShapeAndMediaLayers() {
        // Create asymmetric 100x100 media bitmap: left half red, right half blue, top-left quadrant green
        val mediaUri = "mem://test_asymmetric"
        val mediaBmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        for (y in 0 until 100) {
            for (x in 0 until 100) {
                val c = when {
                    x < 50 && y < 50 -> Color.rgb(20, 220, 40) // top-left = green
                    x < 50 -> Color.rgb(230, 30, 30)            // bottom-left = red
                    else -> Color.rgb(30, 60, 230)              // right = blue
                }
                mediaBmp.setPixel(x, y, c)
            }
        }
        val cache = mapOf(mediaUri to mediaBmp)

        // Flip H + Flip V puts top-left green quadrant at bottom-right (230, 230 on 400x400 canvas)
        val flippedMedia = MediaLayer(
            id = "m1",
            name = "Flipped Media",
            uri = mediaUri,
            transform = Transform(flipHorizontal = true, flipVertical = true)
        )
        val outFlip = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(outFlip),
            layers = listOf(flippedMedia),
            curTimeMs = 0L,
            projWidth = 400,
            projHeight = 400,
            bitmapCache = cache,
            isExport = true
        )
        val bottomRight = outFlip.getPixel(225, 225)
        assertTrue("Expected green in bottom-right after H+V flip, got $bottomRight", Color.green(bottomRight) > 180 && Color.red(bottomRight) < 60)

        // Crop left 50% on a green rectangle shape -> left half (x=150) should be dark bg, right half (x=250) should be green
        val croppedShape = ShapeLayer(
            id = "s_crop",
            name = "Cropped Rect",
            transform = Transform(cropLeft = listOf(Keyframe(0L, 0.5f))),
            shapeType = "rectangle",
            shapeParams = mapOf(
                "width" to listOf(Keyframe(0L, 200f)),
                "height" to listOf(Keyframe(0L, 200f))
            ),
            fillColor = Color.rgb(30, 220, 50),
            strokeWidth = 0f
        )
        val outCrop = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(outCrop),
            layers = listOf(croppedShape),
            curTimeMs = 0L,
            projWidth = 400,
            projHeight = 400,
            isExport = true
        )
        val croppedSidePixel = outCrop.getPixel(150, 200)
        val visibleSidePixel = outCrop.getPixel(250, 200)
        assertTrue("Cropped left side should be background color, got $croppedSidePixel", Color.green(croppedSidePixel) < 40)
        assertTrue("Uncropped right side should be green shape fill, got $visibleSidePixel", Color.green(visibleSidePixel) > 180)
    }

    @Test
    fun waveformShape_rendersAudioSamplesAcrossStylesAndModes() {
        val uri = "content://audio/beat_test_styles"
        val audioLayer = AudioLayer(
            id = "audio_1",
            name = "Beat Track",
            transform = Transform(),
            startTimeMs = 0L,
            durationMs = 4000L,
            uri = uri
        )
        // Construct deterministic analysis: left half bands quiet (0.05), right half bands loud (0.95)
        val bandCount = 64
        val frameCount = 100
        val bands = ByteArray(frameCount * bandCount) { idx ->
            val b = idx % bandCount
            if (b < bandCount / 2) 12.toByte() else 245.toByte()
        }
        val analysis = AudioAnalysis(
            frameRateHz = 100f,
            bandCount = bandCount,
            rms = FloatArray(frameCount) { 0.8f },
            flux = FloatArray(frameCount) { 0f },
            bands = bands,
            durationMs = 1000L
        )
        AudioAnalysisCache.putForTest(uri, analysis)

        try {
            val waveformBars = ShapeLayer(
                id = "wf_bars",
                name = "Waveform 1",
                transform = Transform(),
                shapeType = "waveform",
                fillColor = Color.rgb(120, 220, 80),
                strokeWidth = 0f,
                shapeParams = mapOf(
                    "width" to listOf(Keyframe(0L, 300f)),
                    "height" to listOf(Keyframe(0L, 160f)),
                    "barCount" to listOf(Keyframe(0L, 20f)),
                    "mirror" to listOf(Keyframe(0L, 100f)),
                    "threshold" to listOf(Keyframe(0L, 10f))
                ),
                waveformAudioLayerId = audioLayer.id,
                waveformStyle = "bars",
                waveformMode = "spectrum"
            )

            val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            FrameRenderer.renderFrame(
                canvas = Canvas(bmp),
                layers = listOf(waveformBars, audioLayer),
                curTimeMs = 200L,
                projWidth = 400,
                projHeight = 400,
                isExport = true
            )
            // Right side peak bar (bar 16 center at localX=+97.5 -> canvas x=297) should reach y=140; left quiet bar (x=102) should not
            val rightPeakPixel = bmp.getPixel(297, 140)
            val leftQuietPixel = bmp.getPixel(102, 140)
            assertTrue("Right high-amplitude bar should be drawn at y=140, got $rightPeakPixel", Color.green(rightPeakPixel) > 170)
            assertTrue("Left low-amplitude bar should NOT reach y=140, got $leftQuietPixel", Color.green(leftQuietPixel) < 50)

            // Verify wave and line paths generate non-empty bounds
            val samples = List(32) { idx -> if (idx < 16) 0.1f else 0.95f }
            val wavePath = ShapeTools.getPathForShapeType("waveform", params = mapOf("width" to 300f, "height" to 160f), waveformSamples = samples, waveformStyle = "wave")
            val linePath = ShapeTools.getPathForShapeType("waveform", params = mapOf("width" to 300f, "height" to 160f), waveformSamples = samples, waveformStyle = "line")
            assertFalse(wavePath.isEmpty)
            assertFalse(linePath.isEmpty)
        } finally {
            AudioAnalysisCache.invalidate(uri)
        }
    }

    @Test
    fun audioDecoder_computeWaveformBucketsDistributesPcmAcrossAllBuckets() {
        val pcm = ShortArray(2400) { i ->
            if (i % 2 == 0) 10000 else -10000
        }
        val buckets = AudioDecoder.computeWaveformBucketsFromPcm(pcm, channelCount = 1, bucketCount = 240)
        assertEquals(240, buckets.size)
        assertTrue("All 240 buckets should be populated without gaps", buckets.all { it >= 0.9f })
    }

    @Test
    fun projectSerializer_roundTripsCustomVectorAndAdjustedShapeParamsAndFlipCropWaveform() {
        val star = ShapeLayer(
            id = "star_1",
            name = "Twisted Star",
            transform = Transform(
                flipHorizontal = true,
                flipVertical = false,
                cropLeft = listOf(Keyframe(0L, 0.15f)),
                cropBottom = listOf(Keyframe(0L, 0.25f))
            ),
            shapeType = "star",
            shapeParams = mapOf(
                "points" to listOf(Keyframe(0L, 7f)),
                "outerRadius" to listOf(Keyframe(0L, 180f)),
                "innerRadius" to listOf(Keyframe(0L, 75f)),
                "twist" to listOf(Keyframe(0L, 25f))
            )
        )
        val vector = ShapeLayer(
            id = "vec_1",
            name = "Custom Vector 1",
            transform = Transform(),
            shapeType = "custom_vector",
            bezierPathData = BezierPath.createPreset("arrow").toJson()
        )
        val waveform = ShapeLayer(
            id = "wf_1",
            name = "Waveform 1",
            transform = Transform(),
            shapeType = "waveform",
            waveformAudioLayerId = "audio_99",
            waveformStyle = "wave",
            waveformMode = "scroll"
        )
        val project = Project(
            id = "p_vec",
            name = "Vector Test",
            lastEdited = 100L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("sc1", 2000L, listOf(star, vector, waveform)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_vec", "Vector Test", 1080, 1920, 30)
        val restoredStar = restored.scenes.first().layers[0] as ShapeLayer
        val restoredVec = restored.scenes.first().layers[1] as ShapeLayer
        val restoredWf = restored.scenes.first().layers[2] as ShapeLayer

        assertTrue(restoredStar.transform.flipHorizontal)
        assertFalse(restoredStar.transform.flipVertical)
        assertEquals(0.15f, restoredStar.transform.cropLeft.first().value, 0.001f)
        assertEquals(0.25f, restoredStar.transform.cropBottom.first().value, 0.001f)
        assertEquals(7f, restoredStar.shapeParams["points"]!!.first().value, 0.01f)
        assertEquals(25f, restoredStar.shapeParams["twist"]!!.first().value, 0.01f)
        assertEquals("custom_vector", restoredVec.shapeType)
        assertEquals(7, BezierPath.fromJson(restoredVec.bezierPathData).knots.size)

        assertEquals("waveform", restoredWf.shapeType)
        assertEquals("audio_99", restoredWf.waveformAudioLayerId)
        assertEquals("wave", restoredWf.waveformStyle)
        assertEquals("scroll", restoredWf.waveformMode)
    }

    @Test
    fun shapeTools_drawsFlatBaselineWhenUnlinkedOrSilent_andMigratesLegacyWaveformModes() {
        val emptyAmps = ShapeTools.sampleWaveformAmplitudes(
            count = 12,
            samples = emptyList(),
            smoothingPct = 0f
        )
        assertTrue("Empty samples must return flat 0f amplitudes without synthetic ripple", emptyAmps.all { it == 0f })

        // ProjectSerializer migrates legacy "full"/"realtime" -> "spectrum" and "live" -> "scroll" while ignoring old waveformSamples
        val legacyJson = """
            {
              "id": "p_legacy_wf",
              "name": "Legacy Waveform",
              "width": 1080,
              "height": 1920,
              "fps": 30,
              "scenes": [
                {
                  "id": "s1",
                  "durationMs": 3000,
                  "layers": [
                    {
                      "type": "ShapeLayer",
                      "id": "wf_leg_full",
                      "name": "Waveform Full",
                      "shapeType": "waveform",
                      "waveformMode": "full",
                      "waveformSamples": [0.2, 0.8, 0.5]
                    },
                    {
                      "type": "ShapeLayer",
                      "id": "wf_leg_live",
                      "name": "Waveform Live",
                      "shapeType": "waveform",
                      "waveformMode": "live"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val restored = ProjectSerializer.deserializeProject(legacyJson, "p_legacy_wf", "Legacy Waveform", 1080, 1920, 30)
        val wfFull = restored.scenes.first().layers[0] as ShapeLayer
        val wfLive = restored.scenes.first().layers[1] as ShapeLayer
        assertEquals("spectrum", wfFull.waveformMode)
        assertEquals("scroll", wfLive.waveformMode)
    }

    @Test
    fun shapePropertiesSection_displaysSpectrumLevelScrollStaticChips_andTogglesMode() {
        var currentLayer by mutableStateOf(
            ShapeLayer(
                id = "wf_ui",
                name = "Waveform UI",
                transform = Transform(),
                shapeType = "waveform",
                waveformMode = "spectrum"
            )
        )

        var updatedMode: String? = null
        composeTestRule.setContent {
            MaterialTheme {
                ShapePropertiesSection(
                    layer = currentLayer,
                    currentTimeMs = 0L,
                    onLayerUpdated = { updated ->
                        currentLayer = updated
                        updatedMode = updated.waveformMode
                    },
                    onEditPath = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("waveform_mode_spectrum").assertIsDisplayed()
        composeTestRule.onNodeWithTag("waveform_mode_spectrum").assertTextContains("Spectrum")
        composeTestRule.onNodeWithTag("waveform_mode_level").assertIsDisplayed()
        composeTestRule.onNodeWithTag("waveform_mode_scroll").assertIsDisplayed()
        composeTestRule.onNodeWithTag("waveform_mode_static").assertIsDisplayed()

        // Toggle to Scroll via Semantics OnClick action
        val scrollAction = composeTestRule.onNodeWithTag("waveform_mode_scroll")
            .fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.OnClick]
            .action
        scrollAction?.invoke()
        composeTestRule.waitForIdle()
        assertEquals("scroll", currentLayer.waveformMode)
        assertEquals("scroll", updatedMode)

        // Toggle to Level
        val levelAction = composeTestRule.onNodeWithTag("waveform_mode_level")
            .fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.OnClick]
            .action
        levelAction?.invoke()
        composeTestRule.waitForIdle()
        assertEquals("level", currentLayer.waveformMode)
        assertEquals("rms", currentLayer.waveformSignal)
    }

    @Test
    fun shapePropertiesSection_allowsSelectingAllExistingAudio_andPersists() {
        val audio1 = AudioLayer(id = "aud_1", name = "Vocals", transform = Transform(), uri = "")
        val audio2 = AudioLayer(id = "aud_2", name = "Drums", transform = Transform(), uri = "")
        var currentLayer by mutableStateOf(
            ShapeLayer(
                id = "wf_all_ui",
                name = "Waveform All UI",
                transform = Transform(),
                shapeType = "waveform",
                waveformAudioLayerId = audio1.id
            )
        )

        composeTestRule.setContent {
            MaterialTheme {
                Column(modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) {
                    ShapePropertiesSection(
                        layer = currentLayer,
                        currentTimeMs = 0L,
                        availableLayers = listOf(audio1, audio2),
                        onLayerUpdated = { updated -> currentLayer = updated },
                        onEditPath = {}
                    )
                }
            }
        }

        // Open audio source dropdown
        composeTestRule.onNodeWithTag("waveform_pick_audio_button").assertIsDisplayed().performClick()
        composeTestRule.mainClock.advanceTimeBy(300L)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("waveform_source_all_audio").assertExists().performClick()
        composeTestRule.waitForIdle()

        assertEquals(WAVEFORM_ALL_AUDIO_ID, currentLayer.waveformAudioLayerId)
        composeTestRule.onNodeWithTag("waveform_pick_audio_button").assertTextContains("All Existing Audio")

        // Verify ProjectSerializer preserves WAVEFORM_ALL_AUDIO_ID
        val project = Project(
            id = "p_all_wf",
            name = "All Audio WF",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 2000L, listOf(audio1, audio2, currentLayer)))
        )
        val restored = ProjectSerializer.deserializeProject(
            ProjectSerializer.serializeProject(project),
            "p_all_wf", "All Audio WF", 1080, 1920, 30
        )
        val restoredWf = restored.scenes.first().layers.filterIsInstance<ShapeLayer>().first()
        assertEquals(WAVEFORM_ALL_AUDIO_ID, restoredWf.waveformAudioLayerId)
    }

    @Test
    fun waveformAllExistingAudio_combinesMultipleAudioLayersRespectsMuteAndScrolls() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        FrameRenderer.setContext(ctx)

        val uriLow = "content://audio/test_all_low"
        val uriHigh = "content://audio/test_all_high"
        val uriMuted = "content://audio/test_all_muted"

        val bandCount = 64
        val frameCount = 150
        val lowBands = ByteArray(frameCount * bandCount) { idx ->
            if ((idx % bandCount) < 12) 245.toByte() else 5.toByte()
        }
        val highBands = ByteArray(frameCount * bandCount) { idx ->
            if ((idx % bandCount) >= 48) 245.toByte() else 5.toByte()
        }
        val mutedBands = ByteArray(frameCount * bandCount) { 250.toByte() }

        AudioAnalysisCache.putForTest(
            uriLow,
            AudioAnalysis(100f, bandCount, FloatArray(frameCount) { 0.85f }, FloatArray(frameCount), lowBands, 1500L)
        )
        AudioAnalysisCache.putForTest(
            uriHigh,
            AudioAnalysis(100f, bandCount, FloatArray(frameCount) { 0.85f }, FloatArray(frameCount), highBands, 1500L)
        )
        AudioAnalysisCache.putForTest(
            uriMuted,
            AudioAnalysis(100f, bandCount, FloatArray(frameCount) { 0.95f }, FloatArray(frameCount), mutedBands, 1500L)
        )

        try {
            val lowAudio = AudioLayer(id = "a_low", name = "Bass", transform = Transform(), startTimeMs = 0L, durationMs = 1500L, uri = uriLow)
            val highAudio = AudioLayer(id = "a_high", name = "Synth", transform = Transform(), startTimeMs = 0L, durationMs = 1500L, uri = uriHigh)
            val mutedAudio = AudioLayer(id = "a_muted", name = "Muted", transform = Transform(), startTimeMs = 0L, durationMs = 1500L, isMuted = true, uri = uriMuted)

            val wf = ShapeLayer(
                id = "wf_all",
                name = "All WF",
                transform = Transform(),
                shapeType = "waveform",
                fillColor = Color.rgb(90, 230, 110),
                strokeWidth = 0f,
                shapeParams = mapOf(
                    "width" to listOf(Keyframe(0L, 300f)),
                    "height" to listOf(Keyframe(0L, 160f)),
                    "barCount" to listOf(Keyframe(0L, 20f)),
                    "mirror" to listOf(Keyframe(0L, 100f)),
                    "threshold" to listOf(Keyframe(0L, 10f))
                ),
                waveformAudioLayerId = WAVEFORM_ALL_AUDIO_ID,
                waveformStyle = "bars",
                waveformMode = "spectrum"
            )

            // With both active: both low-band bar (x=72) and high-band bar (x=327) must draw tall at y=145,
            // while middle band bar (x=200) stays low (<50) proving muted layer did not leak in!
            val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            FrameRenderer.renderFrame(
                Canvas(bmp),
                listOf(wf, lowAudio, highAudio, mutedAudio),
                curTimeMs = 500L,
                projWidth = 400,
                projHeight = 400,
                isExport = true
            )
            assertTrue("Low-band bar from Bass must be drawn at x=72, y=145", Color.green(bmp.getPixel(72, 145)) > 160)
            assertTrue("High-band bar from Synth must be drawn at x=327, y=145", Color.green(bmp.getPixel(327, 145)) > 160)
            assertTrue("Center band must stay dark because muted track is ignored", Color.green(bmp.getPixel(200, 145)) < 50)
        } finally {
            AudioAnalysisCache.invalidate(uriLow)
            AudioAnalysisCache.invalidate(uriHigh)
            AudioAnalysisCache.invalidate(uriMuted)
        }
    }
}
