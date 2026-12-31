package com.dylnezx.matcha.animator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.effectiveAudioStretchRatio
import com.dylnezx.matcha.animator.data.model.linkedSourceTimeMsOrNull
import com.dylnezx.matcha.animator.data.model.stretchedPcmOffsetMs
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.audio.AudioAnalyzer
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioAnalysisSyncTest {

    @Test
    fun clickTrack120Bpm_fluxPeaksFallOn500msMultiplesWithin12ms_andBeatPulseVisiblyScales() {
        val sr = 44100
        val durationSec = 3.0
        val totalSamples = (sr * durationSec).toInt()
        val builder = AudioAnalyzer.StreamingAnalysisBuilder(sampleRate = sr)

        // 120 BPM clicks at 0, 500, 1000, 1500, 2000, 2500 ms
        val clickTimesMs = listOf(0, 500, 1000, 1500, 2000, 2500)
        val clickSamples = clickTimesMs.map { (it * sr) / 1000 }

        for (i in 0 until totalSamples) {
            var s = 0.0
            for (cSample in clickSamples) {
                val dt = i - cSample
                if (dt in 0..800) {
                    val env = exp(-dt / 120.0)
                    s += env * sin(2.0 * PI * 1200.0 * dt / sr) * 0.9
                }
            }
            builder.feedMonoSample(s.toFloat().coerceIn(-1f, 1f))
        }

        val analysis = builder.finish()
        assertEquals(100f, analysis.frameRateHz, 0.01f)

        // Check beat peaks at 500, 1000, 1500, 2000, 2500 ms fall within +/- 12 ms
        for (beatMs in listOf(500L, 1000L, 1500L, 2000L, 2500L)) {
            val fStart = analysis.frameAt((beatMs - 80L).coerceAtLeast(0L))
            val fEnd = analysis.frameAt(beatMs + 80L)
            var bestFrame = fStart
            var bestFlux = -1f
            for (f in fStart..fEnd) {
                if (analysis.flux[f] > bestFlux) {
                    bestFlux = analysis.flux[f]
                    bestFrame = f
                }
            }
            val peakMs = bestFrame * analysis.hopMs
            assertTrue(
                "Beat peak near $beatMs ms was $bestFlux (too low)",
                bestFlux >= 0.4f
            )
            assertTrue(
                "Beat peak near $beatMs ms landed at $peakMs ms (delta=${abs(peakMs - beatMs)} ms > 12 ms)",
                abs(peakMs - beatMs) <= 12f
            )
        }

        // Verify beatPulse causes taller bar render on a beat vs mid-beat silence
        val uri = "content://audio/click_120"
        AudioAnalysisCache.putForTest(uri, analysis)
        try {
            val audio = AudioLayer(
                id = "a_click",
                name = "Click 120",
                transform = Transform(),
                startTimeMs = 0L,
                durationMs = 3000L,
                uri = uri
            )
            val wf = ShapeLayer(
                id = "wf_click",
                name = "Beat Pulse WF",
                transform = Transform(),
                shapeType = "waveform",
                fillColor = Color.rgb(60, 230, 90),
                strokeWidth = 0f,
                shapeParams = mapOf(
                    "width" to listOf(Keyframe(0L, 300f)),
                    "height" to listOf(Keyframe(0L, 160f)),
                    "barCount" to listOf(Keyframe(0L, 25f)),
                    "barSpacing" to listOf(Keyframe(0L, 0f)),
                    "beatPulse" to listOf(Keyframe(0L, 100f)),
                    "mirror" to listOf(Keyframe(0L, 100f)),
                    "baseline" to listOf(Keyframe(0L, 12f))
                ),
                waveformAudioLayerId = audio.id,
                waveformStyle = "bars",
                waveformMode = "level"
            )

            val onBeatBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            val offBeatBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            FrameRenderer.setContext(ApplicationProvider.getApplicationContext())
            FrameRenderer.renderFrame(Canvas(onBeatBmp), listOf(wf, audio), 1000L, 400, 400, isExport = true)
            FrameRenderer.renderFrame(Canvas(offBeatBmp), listOf(wf, audio), 1250L, 400, 400, isExport = true)

            val onBeatTop = onBeatBmp.getPixel(200, 182)
            val offBeatTop = offBeatBmp.getPixel(200, 182)
            assertTrue("On-beat pulse should fill pixel at y=182, got $onBeatTop", Color.green(onBeatTop) > 150)
            assertTrue("Off-beat silence should NOT fill pixel at y=182, got $offBeatTop", Color.green(offBeatTop) < 50)

            var onBeatGreenCount = 0
            var offBeatGreenCount = 0
            for (py in 100 until 300) {
                for (px in 40 until 360) {
                    if (Color.green(onBeatBmp.getPixel(px, py)) > 150) onBeatGreenCount++
                    if (Color.green(offBeatBmp.getPixel(px, py)) > 150) offBeatGreenCount++
                }
            }
            assertTrue(
                "On-beat area ($onBeatGreenCount px) should be visibly taller than off-beat ($offBeatGreenCount px)",
                onBeatGreenCount > (offBeatGreenCount * 1.4).toInt()
            )
        } finally {
            AudioAnalysisCache.invalidate(uri)
        }
    }

    @Test
    fun sineTones_loudestSpectrumBandRisesMonotonicallyWithFrequency() {
        val sr = 44100
        val freqs = listOf(80.0, 500.0, 2500.0, 9000.0)
        val peakBands = mutableListOf<Int>()

        for (freq in freqs) {
            val builder = AudioAnalyzer.StreamingAnalysisBuilder(sampleRate = sr)
            val samples = sr / 2 // 500 ms steady tone
            for (i in 0 until samples) {
                val s = (0.7 * sin(2.0 * PI * freq * i / sr)).toFloat()
                builder.feedMonoSample(s)
            }
            val analysis = builder.finish()
            val sample = analysis.bandsAt(
                sourceMs = 250L,
                barCount = 48,
                lowHz = 20f,
                highHz = 16000f,
                sensitivityPct = 100f,
                thresholdPct = 5f,
                releaseMs = 0f
            )
            val maxIdx = sample.levels.indices.maxByOrNull { sample.levels[it] } ?: 0
            assertTrue("Expected non-zero energy at $freq Hz", sample.levels[maxIdx] > 0.5f)
            peakBands.add(maxIdx)
        }

        for (i in 1 until peakBands.size) {
            assertTrue(
                "Peak band index did not rise monotonically: ${freqs[i - 1]} Hz -> bar ${peakBands[i - 1]}, ${freqs[i]} Hz -> bar ${peakBands[i]}",
                peakBands[i] > peakBands[i - 1]
            )
        }
    }

    @Test
    fun trimSplitSpeedAndTempoStretch_alignSourceTimeAndHideInactiveClips() {
        val splitClip = AudioLayer(
            id = "split_1",
            name = "Split Clip",
            transform = Transform(),
            startTimeMs = 1000L,
            durationMs = 2000L, // active [1000, 3000)
            speedMultiplier = 2f,
            sourceOffsetMs = 1500L,
            detectedBpm = 120f,
            syncToProjectBpm = true,
            sourceDurationMs = 10000L,
            uri = "content://audio/split"
        )

        // Outside clip -> null (resting baseline)
        assertNull(splitClip.linkedSourceTimeMsOrNull(999L, beatsEnabled = true, projectBpm = 150f))
        assertNull(splitClip.linkedSourceTimeMsOrNull(3000L, beatsEnabled = true, projectBpm = 150f))

        // At startTimeMs=1000ms -> sourceOffsetMs=1500ms; total stretch = (150/120) * 2 = 2.5x
        val ratio = splitClip.effectiveAudioStretchRatio(beatsEnabled = true, projectBpm = 150f)
        assertEquals(2.5f, ratio, 0.001f)
        assertEquals(1500L, splitClip.linkedSourceTimeMsOrNull(1000L, beatsEnabled = true, projectBpm = 150f))
        // At 1400ms (local=400ms), sourceTime = 1500 + 400 * 2.5 = 2500ms
        assertEquals(2500L, splitClip.linkedSourceTimeMsOrNull(1400L, beatsEnabled = true, projectBpm = 150f))
        // PCM offset in stretched buffer matches sourceOffset / ratio + local = (1500/2.5) + 400 = 1000ms
        assertEquals(1000L, splitClip.stretchedPcmOffsetMs(1400L, beatsEnabled = true, projectBpm = 150f))

        // Inactive clip renders resting baseline instead of peak bars
        val bands = ByteArray(100 * 64) { 250.toByte() }
        val analysis = com.dylnezx.matcha.animator.engine.audio.AudioAnalysis(
            frameRateHz = 100f,
            bandCount = 64,
            rms = FloatArray(100) { 0.9f },
            flux = FloatArray(100) { 0f },
            bands = bands,
            durationMs = 5000L
        )
        AudioAnalysisCache.putForTest(splitClip.uri, analysis)
        try {
            val wf = ShapeLayer(
                id = "wf_split",
                name = "WF Split",
                transform = Transform(),
                shapeType = "waveform",
                fillColor = Color.rgb(100, 220, 80),
                strokeWidth = 0f,
                shapeParams = mapOf(
                    "width" to listOf(Keyframe(0L, 300f)),
                    "height" to listOf(Keyframe(0L, 160f)),
                    "barCount" to listOf(Keyframe(0L, 21f)),
                    "baseline" to listOf(Keyframe(0L, 8f)),
                    "mirror" to listOf(Keyframe(0L, 100f))
                ),
                waveformAudioLayerId = splitClip.id,
                waveformStyle = "bars",
                waveformMode = "spectrum"
            )
            val activeBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            val inactiveBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            FrameRenderer.setContext(ApplicationProvider.getApplicationContext())
            FrameRenderer.renderFrame(Canvas(activeBmp), listOf(wf, splitClip), 1500L, 400, 400, beatsEnabled = true, projectBpm = 150f, isExport = true)
            FrameRenderer.renderFrame(Canvas(inactiveBmp), listOf(wf, splitClip), 500L, 400, 400, beatsEnabled = true, projectBpm = 150f, isExport = true)

            assertTrue("Active window should draw tall bar at y=140", Color.green(activeBmp.getPixel(200, 140)) > 170)
            assertTrue("Inactive window should draw flat 8% baseline (blank at y=140)", Color.green(inactiveBmp.getPixel(200, 140)) < 50)
        } finally {
            AudioAnalysisCache.invalidate(splitClip.uri)
        }
    }

    @Test
    fun deterministicQuery_scrubAndExportParity_andScrollModeWindow() {
        val sr = 44100
        val builder = AudioAnalyzer.StreamingAnalysisBuilder(sampleRate = sr)
        // Build 3 seconds: quiet first second, 1 kHz burst second second, 4 kHz burst third second
        for (i in 0 until sr * 3) {
            val tSec = i.toDouble() / sr
            val s = when {
                tSec < 1.0 -> 0.0f
                tSec < 2.0 -> (0.75 * sin(2.0 * PI * 1000.0 * tSec)).toFloat()
                else -> (0.75 * sin(2.0 * PI * 4000.0 * tSec)).toFloat()
            }
            builder.feedMonoSample(s)
        }
        val analysis = builder.finish()

        // Out-of-order scrub parity: 2200 -> 500 -> 1500 -> 2200 -> 1500 must return identical values
        val q1500A = analysis.bandsAt(1500L, 32, peakHoldPct = 50f)
        val q2200A = analysis.bandsAt(2200L, 32, peakHoldPct = 50f)
        analysis.bandsAt(500L, 32, peakHoldPct = 50f)
        val q1500B = analysis.bandsAt(1500L, 32, peakHoldPct = 50f)
        val q2200B = analysis.bandsAt(2200L, 32, peakHoldPct = 50f)
        assertArrayEquals(q1500A.levels, q1500B.levels, 0f)
        assertArrayEquals(q1500A.peaks, q1500B.peaks, 0f)
        assertArrayEquals(q2200A.levels, q2200B.levels, 0f)

        // Scroll mode: at sourceMs = 1500ms with 2.0s window -> window is [-500ms, 1500ms]
        // First ~25% bars (<0ms) should be 0f, rightmost bars (~1500ms) should be loud (>0.3f)
        val scroll1500 = analysis.scrollWindowAt(sourceMs = 1500L, barCount = 40, windowSec = 2.0f)
        assertTrue("Pre-0ms scroll bars should be zero, got ${scroll1500[2]}", scroll1500[2] == 0f)
        assertTrue("Current head scroll bar at 1500ms should be active, got ${scroll1500.last()}", scroll1500.last() > 0.3f)

        // Preview vs Export pixel-identical parity once analysis is cached
        val uri = "content://audio/parity"
        AudioAnalysisCache.putForTest(uri, analysis)
        try {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val audio = AudioLayer("a_p", "Audio", Transform(), durationMs = 3000L, uri = uri)
            val wf = ShapeLayer(
                id = "wf_p",
                name = "WF",
                transform = Transform(),
                shapeType = "waveform",
                shapeParams = mapOf(
                    "width" to listOf(Keyframe(0L, 300f)),
                    "height" to listOf(Keyframe(0L, 160f)),
                    "peakHold" to listOf(Keyframe(0L, 40f)),
                    "beatPulse" to listOf(Keyframe(0L, 50f))
                ),
                waveformAudioLayerId = audio.id,
                waveformStyle = "bars",
                waveformMode = "spectrum"
            )
            val previewBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            val exportBmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            FrameRenderer.setContext(ctx)
            FrameRenderer.renderFrame(Canvas(previewBmp), listOf(wf, audio), 1500L, 400, 400, isExport = false)
            FrameRenderer.renderFrame(Canvas(exportBmp), listOf(wf, audio), 1500L, 400, 400, isExport = true)
            assertTrue("Preview and Export bitmaps must match pixel-for-pixel", previewBmp.sameAs(exportBmp))
        } finally {
            AudioAnalysisCache.invalidate(uri)
        }
    }

    @Test
    fun diskCache_roundTripsWavFileAndInvalidatesCleanly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AudioAnalysisCache.clearAll(ctx)

        // Write a tiny valid 16-bit mono PCM WAV file into cacheDir
        val wavFile = File(ctx.cacheDir, "test_sync_click.wav")
        val sr = 44100
        val numSamples = sr / 2 // 0.5s
        val dataSize = numSamples * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM fmt chunk size
        buf.putShort(1) // PCM format
        buf.putShort(1) // mono
        buf.putInt(sr)
        buf.putInt(sr * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (i in 0 until numSamples) {
            val s = (16000.0 * sin(2.0 * PI * 440.0 * i / sr)).toInt().toShort()
            buf.putShort(s)
        }
        wavFile.writeBytes(buf.array())
        val uriString = Uri.fromFile(wavFile).toString()

        try {
            val first = AudioAnalysisCache.getOrAnalyzeBlocking(ctx, uriString)
            assertNotNull("WAV analysis should succeed offline", first)

            val analysisDir = File(ctx.filesDir, "analysis")
            val binFiles = analysisDir.listFiles { f -> f.extension == "bin" }
            assertNotNull(binFiles)
            assertTrue("Expected disk cache .bin file in filesDir/analysis", binFiles!!.isNotEmpty())

            // Clear memory cache so the next lookup truly exercises disk cache deserialization
            AudioAnalysisCache.clearMemoryForTest()
            val second = AudioAnalysisCache.getOrAnalyzeBlocking(ctx, uriString)
            assertNotNull(second)
            assertEquals(first!!.frameCount, second!!.frameCount)
            assertArrayEquals(first.rms, second.rms, 0f)
            assertArrayEquals(first.flux, second.flux, 0f)
            assertArrayEquals(first.bands, second.bands)

            AudioAnalysisCache.invalidate(uriString, ctx)
            val remaining = analysisDir.listFiles { f -> f.extension == "bin" }?.size ?: 0
            assertEquals("Invalidate should delete disk cache file", 0, remaining)
        } finally {
            wavFile.delete()
            AudioAnalysisCache.clearAll(ctx)
        }
    }

    @Test
    fun allAudioCombiner_combinesStaggeredClipsInScrollAndStaticModes() {
        val frameCount = 100
        val bandCount = 64
        val quiet = FloatArray(frameCount) { 0f }
        val loud = FloatArray(frameCount) { 0.85f }
        val a1 = com.dylnezx.matcha.animator.engine.audio.AudioAnalysis(
            frameRateHz = 100f,
            bandCount = bandCount,
            rms = loud,
            flux = quiet,
            bands = ByteArray(frameCount * bandCount),
            durationMs = 1000L
        )
        val a2 = com.dylnezx.matcha.animator.engine.audio.AudioAnalysis(
            frameRateHz = 100f,
            bandCount = bandCount,
            rms = loud,
            flux = quiet,
            bands = ByteArray(frameCount * bandCount),
            durationMs = 1000L
        )

        val clip1 = AudioLayer(id = "c1", name = "C1", transform = Transform(), startTimeMs = 0L, durationMs = 1000L, uri = "")
        val clip2 = AudioLayer(id = "c2", name = "C2", transform = Transform(), startTimeMs = 2000L, durationMs = 1000L, uri = "")
        val sources = listOf(clip1 to a1, clip2 to a2)

        // Scroll window [500ms..2500ms] at playhead 2500ms covers end of clip1 [500..1000], gap [1000..2000], start of clip2 [2000..2500]
        val scroll = com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCombiner.combineScrollWindow(
            sources = sources,
            timelineMs = 2500L,
            barCount = 20,
            windowSec = 2.0f,
            sensitivityPct = 100f,
            thresholdPct = 5f,
            beatsEnabled = false,
            projectBpm = 120f
        )
        assertTrue("Left bars covering clip1 should be active (${scroll[1]})", scroll[1] > 0.5f)
        assertEquals("Middle bars in silent gap should be zero", 0f, scroll[9], 0.001f)
        assertTrue("Right bars covering clip2 should be active (${scroll[18]})", scroll[18] > 0.5f)

        // Static overview across [0..3000ms] shows clip1 on left, silent gap in middle, clip2 on right
        val staticBars = com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCombiner.combineStaticOverview(
            sources = sources,
            barCount = 30
        )
        assertTrue("Start static bar active", staticBars[2] > 0.5f)
        assertEquals("Gap static bar silent", 0f, staticBars[15], 0.001f)
        assertTrue("End static bar active", staticBars[27] > 0.5f)
    }
}
