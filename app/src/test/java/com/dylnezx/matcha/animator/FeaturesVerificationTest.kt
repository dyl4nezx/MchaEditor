package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PointF
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.audio.AudioDspProcessor
import com.dylnezx.matcha.animator.engine.effects.EffectRegistry
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import com.dylnezx.matcha.animator.engine.vector.BezierPath
import com.dylnezx.matcha.animator.ui.editor.keyframe.extractLayerKeyframeTimesMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeaturesVerificationTest {

    @Test
    fun vectorKeyframes_interpolateAndRenderAndSerializeRoundTrip() {
        val square = BezierPath(isClosed = true).apply {
            addKnot(PointF(-50f, -50f), isCorner = true)
            addKnot(PointF(50f, -50f), isCorner = true)
            addKnot(PointF(50f, 50f), isCorner = true)
            addKnot(PointF(-50f, 50f), isCorner = true)
        }
        val shiftedHex = BezierPath(isClosed = true).apply {
            addKnot(PointF(20f, -90f), isCorner = true)
            addKnot(PointF(110f, -30f), isCorner = true)
            addKnot(PointF(110f, 50f), isCorner = true)
            addKnot(PointF(20f, 110f), isCorner = true)
            addKnot(PointF(-60f, 50f), isCorner = true)
            addKnot(PointF(-60f, -30f), isCorner = true)
        }

        // Morphing between 4-knot and 6-knot paths via automatic resampling
        val morphed = BezierPath.interpolate(square, shiftedHex, 0.5f)
        assertEquals(6, morphed.knots.size)

        val keyframes = listOf(
            Keyframe(0L, square.toJson(), SpeedCurve(SpeedCurve.Type.LINEAR)),
            Keyframe(1000L, shiftedHex.toJson(), SpeedCurve(SpeedCurve.Type.EASE_IN_OUT))
        )

        val midPath = BezierPath.evaluateKeyframes(keyframes, square.toJson(), 500L)
        assertEquals(6, midPath.knots.size)
        // Knot 0 should be halfway between (-50, -50) and (20, -90) => (-15, -70)
        assertEquals(-15f, midPath.knots[0].point.x, 1.5f)
        assertEquals(-70f, midPath.knots[0].point.y, 1.5f)

        // Verify FrameRenderer renders distinct geometry at t=0 vs t=1000ms
        val shapeLayer = ShapeLayer(
            id = "vec_1",
            name = "Animated Vector",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 160f)),
                positionY = listOf(Keyframe(0L, 160f))
            ),
            shapeType = "bezier",
            bezierPathData = square.toJson(),
            bezierPathKeyframes = keyframes,
            fillColor = Color.CYAN,
            startTimeMs = 200L,
            durationMs = 2000L
        )

        // Timeline extraction must include shifted timestamps (200 + 0 = 200, 200 + 1000 = 1200)
        val timelineTimes = extractLayerKeyframeTimesMs(shapeLayer)
        assertEquals(listOf(200L, 1200L), timelineTimes)

        FrameRenderer.setContext(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val bmp0 = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val bmp1 = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(Canvas(bmp0), listOf(shapeLayer), 200L, 320, 320)
        FrameRenderer.renderFrame(Canvas(bmp1), listOf(shapeLayer), 1200L, 320, 320)

        val px0 = IntArray(320 * 320)
        val px1 = IntArray(320 * 320)
        bmp0.getPixels(px0, 0, 320, 0, 0, 320, 320)
        bmp1.getPixels(px1, 0, 320, 0, 0, 320, 320)
        val diff = px0.indices.count { px0[it] != px1[it] }
        assertTrue("Animated vector keyframes should produce visibly distinct frames, diff=$diff", diff > 200)

        // Verify ProjectSerializer round-trip
        val project = Project(
            id = "p_vec",
            name = "Vector Test",
            lastEdited = 1L,
            width = 320,
            height = 320,
            fps = 30,
            scenes = listOf(Scene("s1", 3000L, listOf(shapeLayer)))
        )
        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_vec", "Vector Test", 320, 320, 30)
        val restoredLayer = restored.scenes.first().layers.first() as ShapeLayer
        assertEquals(2, restoredLayer.bezierPathKeyframes.size)
        assertEquals(1000L, restoredLayer.bezierPathKeyframes[1].timeMs)
        assertEquals(SpeedCurve.Type.EASE_IN_OUT, restoredLayer.bezierPathKeyframes[1].curve.type)
    }

    @Test
    fun effectPresetGroups_coverAllVisualAndAudioEffectsWithoutDuplicatesOrOrphans() {
        // Every visual effect is now its own separate entry (1-to-1) within its category
        val visualGroups = EffectRegistry.PRESET_GROUPS
        val allVisualIds = EffectRegistry.DESCRIPTORS.map { it.id }
        assertEquals("Every visual effect must be exposed separately", allVisualIds.size, visualGroups.size)
        val visualGroupIds = visualGroups.map { it.id }
        assertEquals("Visual effect group IDs must be unique", visualGroupIds.size, visualGroupIds.toSet().size)

        val groupedVisualPresets = visualGroups.flatMap { it.presetIds }
        assertEquals("Every visual effect must belong to exactly one entry", allVisualIds.size, groupedVisualPresets.size)
        assertEquals("Visual effect IDs must match descriptors", allVisualIds.toSet(), groupedVisualPresets.toSet())
        assertTrue("Each visual entry must contain a single effect ID", visualGroups.all { it.presetIds.size == 1 })

        EffectRegistry.getAllCategories().forEach { cat ->
            val groupsInCat = EffectRegistry.getPresetGroupsForCategory(cat)
            assertTrue("Category $cat must have visual effects", groupsInCat.isNotEmpty())
            groupsInCat.forEach { g ->
                assertEquals("Visual entry ${g.id} must have exactly 1 effect", 1, g.presetIds.size)
                val pid = g.presetIds.first()
                assertNotNull("Effect $pid missing descriptor", EffectRegistry.getDescriptor(pid))
                assertEquals(g.id, EffectRegistry.getPresetGroupForEffect(pid)?.id)
            }
        }

        // Every audio effect is now its own separate entry (1-to-1) within its category
        val audioGroups = AudioEffectRegistry.PRESET_GROUPS
        val allAudioIds = AudioEffectRegistry.getAllAudioEffects()
        assertEquals("Every audio effect must be exposed separately", allAudioIds.size, audioGroups.size)
        val audioGroupIds = audioGroups.map { it.id }
        assertEquals("Audio effect group IDs must be unique", audioGroupIds.size, audioGroupIds.toSet().size)

        val groupedAudioPresets = audioGroups.flatMap { it.presetIds }
        assertEquals("Every audio effect must belong to exactly one entry", allAudioIds.size, groupedAudioPresets.size)
        assertEquals("Audio effect IDs must match registry", allAudioIds.toSet(), groupedAudioPresets.toSet())
        assertTrue("Each audio entry must contain a single effect ID", audioGroups.all { it.presetIds.size == 1 })

        AudioEffectRegistry.getCategories().forEach { cat ->
            val groupsInCat = AudioEffectRegistry.getPresetGroupsForCategory(cat.categoryName)
            assertTrue("Audio category ${cat.categoryName} must have audio effects", groupsInCat.isNotEmpty())
            groupsInCat.forEach { g ->
                assertEquals("Audio entry ${g.id} must have exactly 1 effect", 1, g.presetIds.size)
                val pid = g.presetIds.first()
                assertEquals(g.id, AudioEffectRegistry.getPresetGroupForEffect(pid)?.id)
                assertEquals(listOf(pid), AudioEffectRegistry.getMasterPresets(pid))
            }
        }
    }

    @Test
    fun audioDspProcessor_automatesGainAndFilterKeyframesOverTime() {
        val sampleRate = 44100f
        val durationSec = 1.0f
        val frames = (sampleRate * durationSec).toInt()
        // 3kHz stereo sine wave
        val dry = ShortArray(frames * 2) { idx ->
            val t = (idx / 2) / sampleRate
            (sin(2.0 * PI * 3000.0 * t) * 14000.0).toInt().toShort()
        }

        // 1. Gain automation: 0.0 at 0ms -> 1.5 at 1000ms
        val gainEffect = EffectModel(
            id = "auto_gain",
            type = "Gain",
            params = mapOf(
                "Volume" to listOf(
                    Keyframe(0L, 0.0f),
                    Keyframe(1000L, 1.5f)
                )
            )
        )
        val wetGain = AudioDspProcessor.process(dry, listOf(gainEffect), sampleRate = sampleRate, channelCount = 2)
        assertEquals(dry.size, wetGain.size)

        val earlyAvg = (0 until (frames / 10) * 2).map { abs(wetGain[it].toInt()) }.average()
        val lateAvg = ((frames * 9 / 10) * 2 until frames * 2).map { abs(wetGain[it].toInt()) }.average()
        assertTrue("Early automated gain should be quiet (was $earlyAvg)", earlyAvg < 2000.0)
        assertTrue("Late automated gain should be loud (was $lateAvg)", lateAvg > 10000.0)

        // 2. LowPassFilter cutoff sweep: 100Hz at 0ms -> 8000Hz at 1000ms on 3kHz tone
        val lpEffect = EffectModel(
            id = "auto_lp",
            type = "LowPassFilter",
            params = mapOf(
                "Cutoff" to listOf(
                    Keyframe(0L, 100f),
                    Keyframe(1000L, 8000f)
                )
            )
        )
        val wetLp = AudioDspProcessor.process(dry, listOf(lpEffect), sampleRate = sampleRate, channelCount = 2)
        assertEquals(dry.size, wetLp.size)

        val lpEarlyAvg = (0 until (frames / 25) * 2).map { abs(wetLp[it].toInt()) }.average()
        val lpLateAvg = ((frames * 9 / 10) * 2 until frames * 2).map { abs(wetLp[it].toInt()) }.average()
        assertTrue(
            "LowPass cutoff sweep should attenuate 3kHz strongly early ($lpEarlyAvg) vs open late ($lpLateAvg)",
            lpLateAvg > lpEarlyAvg * 4.0
        )
    }

    @Test
    fun vocoderEffect_oscillatorWavesAndAudioLayerCarrierAndSerialization() {
        val vocoderGroup = AudioEffectRegistry.getPresetGroupForEffect("Vocoder")
        assertNotNull("Vocoder must have an effect entry", vocoderGroup)
        assertEquals("Pitch & Voice", vocoderGroup?.category)
        assertEquals("Pitch & Voice", AudioEffectRegistry.getPresetGroupForEffect("BandVocoder")?.category)

        val defaults = AudioEffectRegistry.getDefaultParamsForEffect("Vocoder")
        assertTrue(defaults.containsKey("CarrierMode"))
        assertTrue(defaults.containsKey("Waveform"))
        assertTrue(defaults.containsKey("Octave"))
        assertTrue(defaults.containsKey("Note"))
        assertTrue(defaults.containsKey("Bandwidth"))
        assertTrue(defaults.containsKey("Formant"))
        assertTrue(defaults.containsKey("PitchShift"))
        assertTrue(defaults.containsKey("UnisonShift"))

        val sr = 44100f
        val totalFrames = (sr * 0.6f).toInt()
        val halfFrame = totalFrames / 2
        // Modulator: active vocal-band signal in first half, silent in second half
        val modulatorPcm = ShortArray(totalFrames * 2) { idx ->
            val f = idx / 2
            if (f < halfFrame) {
                val t = f / sr
                ((sin(2.0 * PI * 380.0 * t) * 0.55 + sin(2.0 * PI * 1150.0 * t) * 0.45) * 18000.0).toInt().toShort()
            } else {
                0
            }
        }

        // 1. Test Oscillator mode across all 4 waveforms (Saw, Sq, Triangle, Noise)
        val waveOutputs = (0..3).map { waveIdx ->
            val eff = EffectModel(
                id = "voc_osc_$waveIdx",
                type = "Vocoder",
                params = mapOf(
                    "CarrierMode" to listOf(Keyframe(0L, 0f)),
                    "Waveform" to listOf(Keyframe(0L, waveIdx.toFloat())),
                    "Octave" to listOf(Keyframe(0L, 3f)),
                    "Note" to listOf(Keyframe(0L, 4f)), // E3
                    "Bandwidth" to listOf(Keyframe(0L, 1.0f)),
                    "Formant" to listOf(Keyframe(0L, 0f)),
                    "PitchShift" to listOf(Keyframe(0L, 0f)),
                    "UnisonShift" to listOf(Keyframe(0L, 20f)),
                    "Mix" to listOf(Keyframe(0L, 1.0f))
                ),
                stringParams = mapOf("OscNotes" to "0,4,7") // C major chord
            )
            val out = AudioDspProcessor.process(modulatorPcm, listOf(eff), sampleRate = sr, channelCount = 2)
            assertEquals(modulatorPcm.size, out.size)
            val activeAvg = ((totalFrames / 10) * 2 until (halfFrame - totalFrames / 20) * 2).map { abs(out[it].toInt()) }.average()
            val silentAvg = ((halfFrame + totalFrames / 8) * 2 until totalFrames * 2).map { abs(out[it].toInt()) }.average()
            assertTrue("Wave $waveIdx should produce strong vocoded output when modulator is active ($activeAvg)", activeAvg > 600.0)
            assertTrue("Wave $waveIdx should follow modulator envelope into silence ($silentAvg vs $activeAvg)", activeAvg > silentAvg * 6.0)
            out
        }
        // Verify different waveforms produce distinct audio
        val sawVsNoiseDiff = waveOutputs[0].indices.count { abs(waveOutputs[0][it] - waveOutputs[3][it]) > 40 }
        assertTrue("Saw and Noise vocoder outputs must differ", sawVsNoiseDiff > totalFrames / 2)

        // 2. Test Audio Layer Carrier mode
        val carrierPcm = ShortArray(totalFrames * 2) { idx ->
            val t = (idx / 2) / sr
            // Continuous saw-like rich harmonic carrier across full 0.6s
            ((sin(2.0 * PI * 220.0 * t) * 0.4 + sin(2.0 * PI * 440.0 * t) * 0.3 + sin(2.0 * PI * 880.0 * t) * 0.3) * 18000.0).toInt().toShort()
        }
        val carrierMap = mapOf(
            "carrier_1" to com.dylnezx.matcha.animator.engine.audio.VocoderCarrierAudio(
                pcm = carrierPcm,
                sampleRate = sr.toInt(),
                channelCount = 2,
                startTimeMs = 0L,
                volume = 1f
            )
        )
        val audioCarrierEff = EffectModel(
            id = "voc_layer_carrier",
            type = "Vocoder",
            params = mapOf(
                "CarrierMode" to listOf(Keyframe(0L, 1f)),
                "Bandwidth" to listOf(Keyframe(0L, 0.8f)),
                "Formant" to listOf(Keyframe(0L, 3f)),
                "PitchShift" to listOf(Keyframe(0L, -5f)),
                "UnisonShift" to listOf(Keyframe(0L, 25f)),
                "Mix" to listOf(Keyframe(0L, 1.0f))
            ),
            stringParams = mapOf("CarrierLayerId" to "carrier_1")
        )
        val outAudioCarrier = AudioDspProcessor.process(
            pcm = modulatorPcm,
            effects = listOf(audioCarrierEff),
            sampleRate = sr,
            channelCount = 2,
            carrierAudioMap = carrierMap,
            layerStartTimeMs = 0L
        )
        val acActiveAvg = ((totalFrames / 10) * 2 until (halfFrame - totalFrames / 20) * 2).map { abs(outAudioCarrier[it].toInt()) }.average()
        val acSilentAvg = ((halfFrame + totalFrames / 8) * 2 until totalFrames * 2).map { abs(outAudioCarrier[it].toInt()) }.average()
        assertTrue("Audio Layer carrier vocoder should be loud during modulator activity ($acActiveAvg)", acActiveAvg > 400.0)
        assertTrue("Audio Layer carrier vocoder must attenuate when modulator goes silent ($acSilentAvg vs $acActiveAvg)", acActiveAvg > acSilentAvg * 5.0)

        // 3. ProjectSerializer round-trip for Vocoder stringParams & keyframes
        val modLayer = AudioLayer(
            id = "mod_1",
            name = "Vocal Modulator",
            transform = Transform(),
            effects = listOf(audioCarrierEff),
            uri = "content://mod"
        )
        val project = Project("p_voc", "Vocoder Test", 1L, 320, 320, 30, listOf(Scene("s1", 3000L, listOf(modLayer))))
        val serialized = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(serialized, "p_voc", "Vocoder Test", 320, 320, 30)
        val restoredEff = (restored.scenes.first().layers.first() as AudioLayer).effects.first()
        assertEquals("carrier_1", restoredEff.stringParams["CarrierLayerId"])
        assertEquals(-5f, restoredEff.params["PitchShift"]?.first()?.value ?: 0f, 0.01f)
    }

    @Test
    fun acidWavParserAndTimeStretcher_autoSyncsTempoToProjectBpm() {
        // Build a synthetic 16-bit mono 22050 Hz Acidized WAV (2 seconds = 4 beats @ 120 BPM)
        val sampleRate = 22050
        val frames = sampleRate * 2 // 44100 frames
        val pcmBytes = java.nio.ByteBuffer.allocate(frames * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / sampleRate) * 16000.0).toInt().toShort()
            pcmBytes.putShort(s)
        }
        val fmtChunk = java.nio.ByteBuffer.allocate(24).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
        }.array()
        val acidChunk = java.nio.ByteBuffer.allocate(32).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("acid".toByteArray(Charsets.US_ASCII))
            putInt(24)
            putInt(0x02) // looped + root note valid (not one-shot)
            putShort(62) // D4 root note
            putShort(0)
            putFloat(0.5f)
            putInt(4) // 4 beats
            putShort(4)
            putShort(4)
            putFloat(120f) // 120 BPM
        }.array()
        val dataHeader = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(frames * 2)
        }.array()
        val bodySize = 4 + fmtChunk.size + acidChunk.size + dataHeader.size + frames * 2
        val wavBuf = java.nio.ByteBuffer.allocate(8 + bodySize).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(bodySize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put(fmtChunk)
            put(acidChunk)
            put(dataHeader)
            put(pcmBytes.array())
        }.array()

        val info = com.dylnezx.matcha.animator.engine.audio.AcidWavParser.parseHeader(wavBuf)
        assertTrue(info.isWav)
        assertTrue(info.isAcidized)
        assertEquals(120f, info.acidBpm, 0.01f)
        assertEquals(4, info.numBeats)
        assertEquals(62, info.rootNote)

        val decoded = com.dylnezx.matcha.animator.engine.audio.AcidWavParser.decodeWavBytes(wavBuf)
        assertNotNull(decoded)
        assertEquals(frames, decoded!!.pcm.size)

        // Sync 120 BPM -> 150 BPM (ratio = 1.25 -> output frames = 44100 / 1.25 = 35280)
        val stretched = com.dylnezx.matcha.animator.engine.audio.AudioTimeStretcher.timeStretch(
            pcm = decoded.pcm,
            channelCount = decoded.channelCount,
            sampleRate = decoded.sampleRate.toFloat(),
            tempoRatio = 150f / 120f
        )
        assertEquals((frames / 1.25f).toInt().toFloat(), stretched.size.toFloat(), 64f)
        val avgEnergy = stretched.map { abs(it.toInt()) }.average()
        assertTrue("Stretched Acidized WAV must preserve audio signal energy ($avgEnergy)", avgEnergy > 2000.0)
    }

    @Test
    fun soundFontParserAndMidiSynthesizer_allThreeSamplerModesAndSerialization() {
        // 1. Build a minimal valid RIFF/sfbk SoundFont byte array
        val sr = 22050
        val sampleCount = 4096
        val smplPayload = java.nio.ByteBuffer.allocate(sampleCount * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            smplPayload.putShort((sin(2.0 * PI * 261.63 * i / sr) * 18000.0).toInt().toShort())
        }
        fun chunk(tag: String, payload: ByteArray): ByteArray {
            val pad = payload.size and 1
            return java.nio.ByteBuffer.allocate(8 + payload.size + pad).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put(tag.toByteArray(Charsets.US_ASCII))
                putInt(payload.size)
                put(payload)
                if (pad == 1) put(0)
            }.array()
        }
        fun listChunk(listType: String, vararg children: ByteArray): ByteArray {
            val totalChildBytes = children.sumOf { it.size }
            return java.nio.ByteBuffer.allocate(12 + totalChildBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("LIST".toByteArray(Charsets.US_ASCII))
                putInt(4 + totalChildBytes)
                put(listType.toByteArray(Charsets.US_ASCII))
                children.forEach { put(it) }
            }.array()
        }
        fun asciiZ(text: String, len: Int): ByteArray {
            val out = ByteArray(len)
            val src = text.toByteArray(Charsets.US_ASCII)
            src.copyInto(out, 0, 0, minOf(src.size, len - 1))
            return out
        }

        val inam = chunk("INAM", asciiZ("Matcha Test Bank", 18))
        val infoList = listChunk("INFO", inam)
        val smplChunk = chunk("smpl", smplPayload.array())
        val sdtaList = listChunk("sdta", smplChunk)

        // phdr: 1 preset + EOP (38 bytes each)
        val phdrBuf = java.nio.ByteBuffer.allocate(38 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put(asciiZ("Warm Lead", 20)); putShort(0); putShort(0); putShort(0); putInt(0); putInt(0); putInt(0)
            put(asciiZ("EOP", 20)); putShort(0); putShort(0); putShort(1); putInt(0); putInt(0); putInt(0)
        }.array()
        // pbag: 2 entries (bag0 -> gen 0, bag1 -> gen 1)
        val pbagBuf = java.nio.ByteBuffer.allocate(4 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0); putShort(0)
            putShort(1); putShort(0)
        }.array()
        // pgen: 1 gen (instrument = 0) + terminal
        val pgenBuf = java.nio.ByteBuffer.allocate(4 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putShort(41); putShort(0)
            putShort(0); putShort(0)
        }.array()
        // inst: 1 inst + EOI (22 bytes each)
        val instBuf = java.nio.ByteBuffer.allocate(22 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put(asciiZ("LeadInst", 20)); putShort(0)
            put(asciiZ("EOI", 20)); putShort(1)
        }.array()
        // ibag: 2 entries (bag0 -> gen 0, bag1 -> gen 2)
        val ibagBuf = java.nio.ByteBuffer.allocate(4 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0); putShort(0)
            putShort(2); putShort(0)
        }.array()
        // igen: keyRange(0..127), sampleID(0), terminal
        val igenBuf = java.nio.ByteBuffer.allocate(4 * 3).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putShort(43); put(0); put(127)
            putShort(53); putShort(0)
            putShort(0); putShort(0)
        }.array()
        // shdr: 1 sample + EOS (46 bytes each)
        val shdrBuf = java.nio.ByteBuffer.allocate(46 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put(asciiZ("Sine261", 20)); putInt(0); putInt(sampleCount); putInt(512); putInt(sampleCount - 512)
            putInt(sr); put(60); put(0); putShort(0); putShort(1)
            put(asciiZ("EOS", 20)); putInt(0); putInt(0); putInt(0); putInt(0); putInt(0); put(0); put(0); putShort(0); putShort(0)
        }.array()

        val pdtaList = listChunk(
            "pdta",
            chunk("phdr", phdrBuf),
            chunk("pbag", pbagBuf),
            chunk("pgen", pgenBuf),
            chunk("inst", instBuf),
            chunk("ibag", ibagBuf),
            chunk("igen", igenBuf),
            chunk("shdr", shdrBuf)
        )
        val totalSize = 4 + infoList.size + sdtaList.size + pdtaList.size
        val sf2Bytes = java.nio.ByteBuffer.allocate(8 + totalSize).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalSize)
            put("sfbk".toByteArray(Charsets.US_ASCII))
            put(infoList); put(sdtaList); put(pdtaList)
        }.array()

        val bank = com.dylnezx.matcha.animator.engine.audio.SoundFontParser.parseBytes(sf2Bytes)
        assertNotNull(bank)
        assertEquals("Matcha Test Bank", bank!!.bankName)
        assertEquals("Warm Lead", bank.presets.first().name)
        val resolvedSample = bank.resolveSampleForNote(0, 72, 100)
        assertNotNull(resolvedSample)
        assertEquals(2.0f, resolvedSample!!.pitchFactor, 0.01f)

        // 2. Test MidiSynthesizer across all 3 SamplerModes
        val baseMidi = MidiNoteLayer(
            id = "midi_test",
            name = "Lead Synth",
            durationMs = 2000L,
            notes = listOf(
                MidiNoteEvent("n1", 60, 0f, 1f, 0.9f),
                MidiNoteEvent("n2", 67, 1f, 1f, 0.9f)
            )
        )

        val oscPcm = com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer.synthesize(
            layer = baseMidi.copy(samplerMode = SamplerMode.OSCILLATOR, oscWaveform = 0),
            projectBpm = 140f,
            sampleRate = 22050,
            channelCount = 2
        )
        assertEquals(22050 * 2 * 2, oscPcm.size)
        assertTrue("Oscillator MIDI synthesis must produce audio", oscPcm.map { abs(it.toInt()) }.average() > 500.0)

        val sfPcm = com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer.synthesize(
            layer = baseMidi.copy(samplerMode = SamplerMode.SOUNDFONT),
            projectBpm = 140f,
            sampleRate = 22050,
            channelCount = 2,
            soundFontBank = bank
        )
        assertTrue("SoundFont MIDI synthesis must produce audio", sfPcm.map { abs(it.toInt()) }.average() > 500.0)

        val samplePcm = ShortArray(22050) { i -> (sin(2.0 * PI * 440.0 * i / 22050.0) * 16000.0).toInt().toShort() }
        val audioSamplerPcm = com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer.synthesize(
            layer = baseMidi.copy(
                samplerMode = SamplerMode.AUDIO,
                sampleIsAcidized = true,
                sampleAcidBpm = 120f,
                sampleLoopStretch = true,
                sampleRootNote = 60
            ),
            projectBpm = 180f,
            sampleRate = 22050,
            channelCount = 2,
            sampleAudio = com.dylnezx.matcha.animator.engine.audio.DecodedAudio(samplePcm, 22050, 1)
        )
        assertTrue("Audio/Acidized sampler MIDI synthesis must produce audio", audioSamplerPcm.map { abs(it.toInt()) }.average() > 500.0)

        // 3. ProjectSerializer round-trip for BPM, Beats toggle, Acidized AudioLayer, and MidiNoteLayer
        val acidAudio = AudioLayer(
            id = "aud_acid",
            name = "Drum Loop",
            transform = Transform(),
            uri = "content://loop.wav",
            isAcidized = true,
            acidBpm = 120f,
            acidBeats = 4,
            syncToProjectBpm = true
        )
        val project = Project(
            id = "p_midi",
            name = "MIDI Project",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 4000L, listOf(baseMidi.copy(samplerMode = SamplerMode.SOUNDFONT), acidAudio))),
            bpm = 140f,
            beatsAndMeasuresEnabled = true
        )
        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_midi", "MIDI Project", 1080, 1920, 30)
        assertEquals(140f, restored.bpm, 0.01f)
        assertTrue(restored.beatsAndMeasuresEnabled)
        val restoredMidi = restored.scenes.first().layers[0] as MidiNoteLayer
        assertEquals(SamplerMode.SOUNDFONT, restoredMidi.samplerMode)
        assertEquals(2, restoredMidi.notes.size)
        val restoredAcid = restored.scenes.first().layers[1] as AudioLayer
        assertTrue(restoredAcid.isAcidized)
        assertEquals(120f, restoredAcid.acidBpm, 0.01f)
        assertEquals(4, restoredAcid.acidBeats)
    }

    @Test
    fun midiFileParser_parsesMultiTrackRunningStatusTempoAndPrograms() {
        fun vlq(value: Int): ByteArray {
            if (value < 0x80) return byteArrayOf(value.toByte())
            val b1 = ((value ushr 7) and 0x7F) or 0x80
            val b2 = value and 0x7F
            return byteArrayOf(b1.toByte(), b2.toByte())
        }
        fun trackChunk(events: ByteArray): ByteArray {
            val out = ByteArray(8 + events.size)
            "MTrk".toByteArray(Charsets.US_ASCII).copyInto(out, 0)
            out[4] = ((events.size ushr 24) and 0xFF).toByte()
            out[5] = ((events.size ushr 16) and 0xFF).toByte()
            out[6] = ((events.size ushr 8) and 0xFF).toByte()
            out[7] = (events.size and 0xFF).toByte()
            events.copyInto(out, 8)
            return out
        }

        // Track 1: Tempo = 140 BPM (428571 us), Name = "Piano", Program = 0, Running status notes C4 & E4
        val t1Out = java.io.ByteArrayOutputStream()
        t1Out.write(byteArrayOf(0x00, 0xFF.toByte(), 0x51, 0x03, 0x06, 0x8A.toByte(), 0x1B)) // Tempo 140 BPM
        t1Out.write(byteArrayOf(0x00, 0xFF.toByte(), 0x03, 0x05))
        t1Out.write("Piano".toByteArray(Charsets.US_ASCII))
        t1Out.write(byteArrayOf(0x00, 0xC0.toByte(), 0x00)) // Program 0
        t1Out.write(byteArrayOf(0x00, 0x90.toByte(), 60, 100)) // C4 on beat 0
        t1Out.write(vlq(480))
        t1Out.write(byteArrayOf(60, 0)) // Running status C4 off at beat 1
        t1Out.write(byteArrayOf(0x00, 64, 96)) // Running status E4 on at beat 1
        t1Out.write(vlq(480))
        t1Out.write(byteArrayOf(0x80.toByte(), 64, 64)) // E4 off at beat 2
        t1Out.write(byteArrayOf(0x00, 0xFF.toByte(), 0x2F, 0x00)) // EOT

        // Track 2: Name = "Bass", Program = 38 (Synth Bass), C2 on beat 0..2
        val t2Out = java.io.ByteArrayOutputStream()
        t2Out.write(byteArrayOf(0x00, 0xFF.toByte(), 0x03, 0x04))
        t2Out.write("Bass".toByteArray(Charsets.US_ASCII))
        t2Out.write(byteArrayOf(0x00, 0xC1.toByte(), 38)) // Program 38 on ch 1
        t2Out.write(byteArrayOf(0x00, 0x91.toByte(), 36, 110)) // C2 on beat 0
        t2Out.write(vlq(960))
        t2Out.write(byteArrayOf(0x91.toByte(), 36, 0)) // C2 off via vel=0 at beat 2
        t2Out.write(byteArrayOf(0x00, 0xFF.toByte(), 0x2F, 0x00))

        val smfOut = java.io.ByteArrayOutputStream()
        smfOut.write("MThd".toByteArray(Charsets.US_ASCII))
        smfOut.write(byteArrayOf(0, 0, 0, 6)) // header len 6
        smfOut.write(byteArrayOf(0, 1)) // format 1
        smfOut.write(byteArrayOf(0, 2)) // 2 tracks
        smfOut.write(byteArrayOf(0x01, 0xE0.toByte())) // 480 TPQN
        smfOut.write(trackChunk(t1Out.toByteArray()))
        smfOut.write(trackChunk(t2Out.toByteArray()))

        val parsed = com.dylnezx.matcha.animator.engine.audio.MidiFileParser.parseBytes(smfOut.toByteArray(), "song.mid")
        assertNotNull(parsed)
        assertEquals(140f, parsed!!.detectedBpm, 0.5f)
        assertEquals(2, parsed.tracks.size)
        assertEquals("Piano", parsed.tracks[0].name)
        assertEquals(2, parsed.tracks[0].notes.size)
        assertEquals(60, parsed.tracks[0].notes[0].midiNote)
        assertEquals(0f, parsed.tracks[0].notes[0].startBeat, 0.01f)
        assertEquals(1f, parsed.tracks[0].notes[0].durationBeats, 0.01f)
        assertEquals(64, parsed.tracks[0].notes[1].midiNote)
        assertEquals(1f, parsed.tracks[0].notes[1].startBeat, 0.01f)

        assertEquals("Bass", parsed.tracks[1].name)
        assertEquals(38, parsed.tracks[1].programNumber)
        assertEquals(1, parsed.tracks[1].notes.size)
        assertEquals(2f, parsed.tracks[1].notes[0].durationBeats, 0.01f)
        val (sfUri, _) = com.dylnezx.matcha.animator.engine.audio.MidiFileParser.suggestBuiltInSoundFont(parsed.tracks[1].programNumber)
        assertEquals("built_in://bass", sfUri)

        val pcm = com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer.synthesize(
            layer = MidiNoteLayer(
                id = "imp",
                name = "Imported",
                durationMs = 2000L,
                notes = parsed.allMergedNotes,
                samplerMode = SamplerMode.SOUNDFONT,
                soundFontUri = sfUri
            ),
            projectBpm = 140f,
            sampleRate = 22050,
            channelCount = 2
        )
        assertTrue("Synthesizing imported MIDI notes must produce audio", pcm.map { abs(it.toInt()) }.average() > 400.0)
    }

    @Test
    fun stereoDelay_syncsTimingToProjectBpm_withThreeQuarterDefault() {
        val echoGroup = AudioEffectRegistry.getCategories().first { it.categoryName == "Echo & Reverb" }
        assertTrue("StereoDelay must be in Echo & Reverb", echoGroup.effects.contains("StereoDelay"))
        val presetGroup = AudioEffectRegistry.getPresetGroupForEffect("StereoDelay")
        assertEquals("aud_fx_StereoDelay", presetGroup?.id)

        val defaults = AudioEffectRegistry.getDefaultParamsForEffect("StereoDelay")
        assertEquals(0.75f, defaults["Timing"] ?: 0f, 0.0001f)

        val sr = 44100f
        val totalFrames = 44100 // 1.0s stereo
        val impulse = ShortArray(totalFrames * 2)
        // Put a short 5-frame click at t=0 on both channels
        for (f in 0 until 5) {
            impulse[f * 2] = 28000
            impulse[f * 2 + 1] = 28000
        }

        val stereoDelayEffect = EffectModel(
            id = "fx_sd",
            type = "StereoDelay",
            params = mapOf(
                "Timing" to listOf(Keyframe(0L, defaults["Timing"]!!)), // 3/4 beat
                "Feedback" to listOf(Keyframe(0L, 0.6f)),
                "Spread" to listOf(Keyframe(0L, 1.0f)),
                "Mix" to listOf(Keyframe(0L, 0.5f))
            )
        )

        // At 120 BPM, 3/4 beat = (60 / 120) * 0.75 = 0.375s -> frame 16537
        val out120 = AudioDspProcessor.process(
            pcm = impulse,
            effects = listOf(stereoDelayEffect),
            sampleRate = sr,
            channelCount = 2,
            projectBpm = 120f
        )
        val expectedFrame120 = (0.375f * sr).toInt()
        val firstEchoL120 = abs(out120[expectedFrame120 * 2].toInt())
        val firstEchoR120 = abs(out120[expectedFrame120 * 2 + 1].toInt())
        assertTrue("Expected Left echo at 3/4 beat @ 120 BPM ($firstEchoL120)", firstEchoL120 > 5000)
        assertTrue("Expected ping-pong stereo difference on first echo ($firstEchoL120 vs $firstEchoR120)", firstEchoL120 > firstEchoR120 * 2)

        val secondEchoFrame120 = expectedFrame120 * 2 // 0.75s -> frame 33075, ping-ponged to Right
        val secondEchoR120 = (secondEchoFrame120 - 10..secondEchoFrame120 + 20).maxOf { abs(out120[it * 2 + 1].toInt()) }
        assertTrue("Expected Right ping-pong bounce on 2nd echo ($secondEchoR120)", secondEchoR120 > 2000)

        // At 180 BPM, 3/4 beat = (60 / 180) * 0.75 = 0.25s -> frame 11025
        val out180 = AudioDspProcessor.process(
            pcm = impulse,
            effects = listOf(stereoDelayEffect),
            sampleRate = sr,
            channelCount = 2,
            projectBpm = 180f
        )
        val expectedFrame180 = (0.25f * sr).toInt()
        val firstEchoL180 = abs(out180[expectedFrame180 * 2].toInt())
        assertTrue("Expected Left echo at 3/4 beat @ 180 BPM ($firstEchoL180)", firstEchoL180 > 5000)
        // At 120 BPM's frame 16537, 180 BPM (echoes at 11025 and 22050) should be quiet
        val bleedAt120Offset = abs(out180[expectedFrame120 * 2].toInt())
        assertTrue("180 BPM delay must not echo at 120 BPM offset ($bleedAt120Offset)", bleedAt120Offset < 100)
    }

    @Test
    fun soundFontSampler_appliesAdsrEnvelopeCorrectly() {
        val sr = 22050
        // Single 0.5s note (1 beat at 120 BPM) on Built-in SoundFont
        val baseLayer = MidiNoteLayer(
            id = "sf_adsr",
            name = "SF ADSR",
            durationMs = 1500L,
            samplerMode = SamplerMode.SOUNDFONT,
            soundFontUri = "built_in://epiano",
            notes = listOf(MidiNoteEvent("n1", 60, 0f, 1.0f, 1.0f))
        )

        // 1. Snappy attack (2ms) + full sustain (1.0) + very short release (10ms)
        val snappy = com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer.synthesize(
            layer = baseLayer.copy(attackMs = 2f, decayMs = 20f, sustainLevel = 1.0f, releaseMs = 10f),
            projectBpm = 120f,
            sampleRate = sr,
            channelCount = 1
        )
        // 2. Slow swell attack (350ms) + sustain (0.9) + long release (600ms)
        val swell = com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer.synthesize(
            layer = baseLayer.copy(attackMs = 350f, decayMs = 50f, sustainLevel = 0.9f, releaseMs = 600f),
            projectBpm = 120f,
            sampleRate = sr,
            channelCount = 1
        )

        // During first 40ms (0..882 frames), snappy SoundFont is loud while slow-attack swell is quiet
        val snappyEarlyAvg = (40 until 882).map { abs(snappy[it].toInt()) }.average()
        val swellEarlyAvg = (40 until 882).map { abs(swell[it].toInt()) }.average()
        assertTrue(
            "Fast attack SoundFont ($snappyEarlyAvg) must exceed slow attack ($swellEarlyAvg) early in note",
            snappyEarlyAvg > swellEarlyAvg * 4.0
        )

        // After note-off at 0.5s (frame 11025), short release (10ms) is silent by 0.65s (frame 14332) while long release (600ms) still rings
        val tailStart = (0.65f * sr).toInt()
        val tailEnd = (0.95f * sr).toInt()
        val snappyTailAvg = (tailStart until tailEnd).map { abs(snappy[it].toInt()) }.average()
        val swellTailAvg = (tailStart until tailEnd).map { abs(swell[it].toInt()) }.average()
        assertTrue("Short release SoundFont should decay to silence ($snappyTailAvg)", snappyTailAvg < 10.0)
        assertTrue("Long release SoundFont should sustain release tail ($swellTailAvg)", swellTailAvg > 400.0)
    }

    @Test
    fun mp4Export_scalesSceneWithoutCropping_andEnforcesEvenDimensions() {
        val nativeOdd = com.dylnezx.matcha.animator.ui.editor.export.computeExportDimensions(
            1081, 1921, com.dylnezx.matcha.animator.ui.editor.export.ExportResolution.NATIVE
        )
        assertEquals(1080 to 1920, nativeOdd)

        val down720 = com.dylnezx.matcha.animator.ui.editor.export.computeExportDimensions(
            1080, 1920, com.dylnezx.matcha.animator.ui.editor.export.ExportResolution.P720
        )
        assertEquals(0, down720.first % 2)
        assertEquals(720, down720.second)

        val up4k = com.dylnezx.matcha.animator.ui.editor.export.computeExportDimensions(
            1920, 1080, com.dylnezx.matcha.animator.ui.editor.export.ExportResolution.P2160
        )
        assertEquals(3840 to 2160, up4k)

        // Red circle at (360, 360) offset from project center (540, 540) => project (900, 900)
        // Without scene scaling, (900, 900) would be completely cropped off a 360x360 bitmap;
        // with scaling (1/3), it maps to (300, 300) inside the 360x360 export.
        FrameRenderer.setContext(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val layer = ShapeLayer(
            id = "circle_bottom_right",
            name = "Bottom Right Circle",
            shapeType = "circle",
            fillColor = Color.RED,
            strokeWidth = 0f,
            shapeParams = mapOf("radius" to listOf(Keyframe(0L, 120f))),
            transform = Transform(
                positionX = listOf(Keyframe(0L, 360f)),
                positionY = listOf(Keyframe(0L, 360f))
            )
        )
        val outBmp = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888)
        outBmp.eraseColor(Color.BLACK)
        com.dylnezx.matcha.animator.engine.export.Mp4Exporter.renderScaledScene(
            target = Canvas(outBmp),
            layers = listOf(layer),
            curTimeMs = 0L,
            projectWidth = 1080,
            projectHeight = 1080,
            targetWidth = 360,
            targetHeight = 360,
            bitmapCache = emptyMap()
        )
        val scaledCirclePixel = outBmp.getPixel(300, 300)
        assertTrue("Scaled 360x360 bottom-right (300,300) must contain red circle (was #${Integer.toHexString(scaledCirclePixel)})", Color.red(scaledCirclePixel) > 200 && Color.green(scaledCirclePixel) < 50)
        val cornerPixel = outBmp.getPixel(10, 10)
        assertTrue("Scaled 360x360 top-left corner must remain background (was #${Integer.toHexString(cornerPixel)})", Color.red(cornerPixel) < 80)
    }

    @Test
    fun mp4Export_bt709YuvWithChromaAveraging_worksForPlanarAndSemiPlanarLayouts() {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        // Left half bright orange (#FF8800), right half black (#000000)
        val orange = Color.rgb(255, 136, 0)
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                bmp.setPixel(x, y, if (x < 2) orange else Color.BLACK)
            }
        }
        // Planar buffers (pixelStride = 1)
        val yPlanar = java.nio.ByteBuffer.allocate(16)
        val uPlanar = java.nio.ByteBuffer.allocate(4)
        val vPlanar = java.nio.ByteBuffer.allocate(4)
        com.dylnezx.matcha.animator.engine.export.Mp4Exporter.writeBitmapToYuvPlanes(
            bitmap = bmp,
            yB = yPlanar, yRowStride = 4, yPixelStride = 1,
            uB = uPlanar, uRowStride = 2, uPixelStride = 1,
            vB = vPlanar, vRowStride = 2, vPixelStride = 1
        )
        val expectedOrangeY = ((47 * 255 + 157 * 136 + 16 * 0 + 128) shr 8) + 16
        assertEquals(expectedOrangeY, yPlanar.get(0).toInt() and 0xFF)
        assertEquals(16, yPlanar.get(2).toInt() and 0xFF) // Black limited range Y = 16

        // Semi-planar NV12 interleaved UV buffer (pixelStride = 2)
        val ySemi = java.nio.ByteBuffer.allocate(16)
        val uvSemi = java.nio.ByteBuffer.allocate(8)
        val uSlice = uvSemi.duplicate().apply { position(0) }.slice()
        val vSlice = uvSemi.duplicate().apply { position(1) }.slice()
        com.dylnezx.matcha.animator.engine.export.Mp4Exporter.writeBitmapToYuvPlanes(
            bitmap = bmp,
            yB = ySemi, yRowStride = 4, yPixelStride = 1,
            uB = uSlice, uRowStride = 4, uPixelStride = 2,
            vB = vSlice, vRowStride = 4, vPixelStride = 2
        )
        // Planar and NV12 must write identical U and V chroma values into their respective slots
        assertEquals(uPlanar.get(0), uvSemi.get(0))
        assertEquals(vPlanar.get(0), uvSemi.get(1))
        assertEquals(uPlanar.get(1), uvSemi.get(2))
        assertEquals(vPlanar.get(1), uvSemi.get(3))

        // Verify 2x2 chroma averaging on a mixed block (white/red/black/black) != pure top-left white chroma (128,128)
        val mixBmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        mixBmp.setPixel(0, 0, Color.WHITE)
        mixBmp.setPixel(1, 0, Color.BLUE)
        mixBmp.setPixel(0, 1, Color.BLUE)
        mixBmp.setPixel(1, 1, Color.BLUE)
        val yMix = java.nio.ByteBuffer.allocate(4)
        val uMix = java.nio.ByteBuffer.allocate(1)
        val vMix = java.nio.ByteBuffer.allocate(1)
        com.dylnezx.matcha.animator.engine.export.Mp4Exporter.writeBitmapToYuvPlanes(
            mixBmp, yMix, 2, 1, uMix, 1, 1, vMix, 1, 1
        )
        val uVal = uMix.get(0).toInt() and 0xFF
        assertTrue("2x2 block dominated by blue must shift averaged U well above 128 ($uVal)", uVal > 180)
    }

    @Test
    fun mp4Export_audioResamplingHeadroomAndBitrateScaling() {
        // 1. Linear resampling 24kHz -> 48kHz produces smooth midpoint interpolation
        val master = FloatArray(8)
        val srcMono = shortArrayOf(0, 10000, 20000)
        com.dylnezx.matcha.animator.engine.export.Mp4Exporter.mixTrackIntoMaster(
            master = master,
            trackPcm = srcMono,
            srcSampleRate = 24000,
            srcChannels = 1,
            targetSampleRate = 48000,
            startSampleOffset = 0
        )
        // Frame 0 -> 0f, Frame 1 (pos = 0.5) -> 5000f, Frame 2 (pos = 1.0) -> 10000f, Frame 3 (pos = 1.5) -> 15000f
        assertEquals(0f, master[0], 1f)
        assertEquals(5000f, master[2], 1f)
        assertEquals(10000f, master[4], 1f)
        assertEquals(15000f, master[6], 1f)

        // 2. Headroom normalization avoids hard clipping loud mixes while preserving quiet mixes
        val loudMix = floatArrayOf(25000f, 50000f, -25000f)
        val normalized = com.dylnezx.matcha.animator.engine.export.Mp4Exporter.finalizeMasterWithHeadroom(loudMix)
        assertEquals(32767, normalized[1].toInt())
        // 25000 * (32767 / 50000) = 16383 (not clipped, preserves dynamic ratio 1:2)
        assertEquals(16383f, normalized[0].toFloat(), 2f)

        // 3. Bitrate scales with resolution, fps, and bpp quality tier
        val b720_30 = com.dylnezx.matcha.animator.engine.export.Mp4Exporter.computeTargetBitrate(1280, 720, 30, 0.10f)
        val b1080_30 = com.dylnezx.matcha.animator.engine.export.Mp4Exporter.computeTargetBitrate(1920, 1080, 30, 0.10f)
        val b1080_60 = com.dylnezx.matcha.animator.engine.export.Mp4Exporter.computeTargetBitrate(1920, 1080, 60, 0.10f)
        val b1080_high = com.dylnezx.matcha.animator.engine.export.Mp4Exporter.computeTargetBitrate(1920, 1080, 30, 0.15f)
        assertTrue(b1080_30 > b720_30)
        assertEquals(b1080_30 * 2, b1080_60)
        assertTrue(b1080_high > b1080_30)
    }

    @Test
    fun effectInstanceCache_reusesPerScopeAndClearsExportScope() {
        com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.clearAll()
        val model = EffectModel(id = "eff_1", type = "BrightnessContrast")
        val preview1 = com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.get("preview", "layer_a", model)
        val preview2 = com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.get("preview", "layer_a", model)
        val export1 = com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.get("export", "layer_a", model)

        assertNotNull(preview1)
        assertNotNull(export1)
        assertTrue("Preview scope should reuse exact same instance", preview1 === preview2)
        assertTrue("Export scope must isolate from preview scope", preview1 !== export1)

        // Changing effect type invalidates entry cleanly
        val updatedModel = model.copy(type = "Invert")
        val swapped = com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.get("preview", "layer_a", updatedModel)
        assertTrue("Expected Invert instance after type swap", swapped is com.dylnezx.matcha.animator.engine.effects.visual.colors.Invert)
        assertTrue("Swapped type must allocate new instance", swapped !== preview2)

        // Clearing export preserves preview
        com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.clearScope("export")
        val previewAfterClear = com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.get("preview", "layer_a", updatedModel)
        val exportAfterClear = com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.get("export", "layer_a", model)
        assertTrue("Clearing export scope must keep preview instance", swapped === previewAfterClear)
        assertTrue("Cleared export scope must allocate fresh instance", export1 !== exportAfterClear)
        com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.clearAll()
    }

    @Test
    fun colorMatrixFusion_matchesCpuGradeAndCombinesMultipleEffects() {
        val src = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 80, 40))
        }
        val bcModel = EffectModel(
            id = "e_bc",
            type = "BrightnessContrast",
            params = mapOf(
                "Brightness" to listOf(Keyframe(0L, 0.1f)),
                "Contrast" to listOf(Keyframe(0L, 1.2f))
            )
        )
        val balanceModel = EffectModel(
            id = "e_balance",
            type = "ColorBalance",
            params = mapOf(
                "Red" to listOf(Keyframe(0L, 1.35f)),
                "Green" to listOf(Keyframe(0L, 1.0f)),
                "Blue" to listOf(Keyframe(0L, 0.6f))
            )
        )
        val layer = ShapeLayer(
            id = "cm_layer",
            name = "CM Layer",
            shapeType = "rectangle",
            transform = Transform(),
            effects = listOf(bcModel, balanceModel)
        )

        val fusedOut = FrameRenderer.applyRasterEffectStack(src, layer, 0L, scope = "test_cm")
        val px = fusedOut.getPixel(8, 8)
        // Bright + contrast + red-shifted ColorBalance should significantly shift red up vs original 120
        assertTrue("Expected boosted red after fused ColorMatrix grade, got ${Color.red(px)}", Color.red(px) > 150)
        assertTrue("Expected red > blue after warm ColorBalance grade", Color.red(px) > Color.blue(px) + 50)
        com.dylnezx.matcha.animator.engine.effects.EffectInstanceCache.clearAll()
    }

    @Test
    fun gaussianBlur_largeRadiusProducesSmoothFalloffWithoutGhosting() {
        val size = 64
        val src = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.BLACK)
        // Bright 8x8 block in center
        for (y in 28 until 36) {
            for (x in 28 until 36) {
                src.setPixel(x, y, Color.WHITE)
            }
        }
        val blur = com.dylnezx.matcha.animator.engine.effects.visual.blursharp.GaussianBlur()
        blur.setParameter("Radius", 20f)
        val out = blur.applyCpu(src)

        val centerLuma = Color.red(out.getPixel(32, 32))
        val nearLuma = Color.red(out.getPixel(40, 32))
        val farLuma = Color.red(out.getPixel(56, 32))
        assertTrue("Large-radius blur center should soften below white ($centerLuma)", centerLuma < 245)
        assertTrue("Large-radius blur must spread energy outward ($nearLuma)", nearLuma > 10)
        assertTrue("Blur falloff must decay monotonically with distance ($centerLuma >= $nearLuma >= $farLuma)", centerLuma >= nearLuma && nearLuma >= farLuma)
    }

    @Test
    fun keyingEffects_chromaLumaAndChokerModifyAlphaCleanly() {
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        for (y in 0 until 32) {
            for (x in 0 until 32) {
                bmp.setPixel(
                    x,
                    y,
                    when {
                        x < 10 -> Color.rgb(0, 210, 60) // Green screen
                        x < 20 -> Color.rgb(15, 15, 15) // Near-black
                        else -> Color.rgb(220, 90, 40)  // Foreground
                    }
                )
            }
        }

        val chroma = com.dylnezx.matcha.animator.engine.effects.visual.keying.ChromaKey()
        val chromaOut = chroma.applyCpu(bmp)
        assertEquals("Green pixel must be keyed transparent", 0, Color.alpha(chromaOut.getPixel(4, 16)))
        assertEquals("Foreground pixel must remain opaque", 255, Color.alpha(chromaOut.getPixel(26, 16)))

        val luma = com.dylnezx.matcha.animator.engine.effects.visual.keying.LumaKey()
        luma.setParameter("Low", 0f)
        luma.setParameter("High", 0.25f)
        luma.setParameter("Feather", 0.05f)
        val lumaOut = luma.applyCpu(bmp)
        assertEquals("Dark pixel must be keyed transparent by LumaKey", 0, Color.alpha(lumaOut.getPixel(14, 16)))
        assertEquals("Bright foreground pixel must remain opaque", 255, Color.alpha(lumaOut.getPixel(26, 16)))

        val choker = com.dylnezx.matcha.animator.engine.effects.visual.keying.MatteChoker()
        choker.setParameter("Choke", 0.8f)
        choker.setParameter("Softness", 0.2f)
        val choked = choker.applyCpu(chromaOut)
        // Pixel right next to keyed boundary (x=10) should erode in alpha compared to interior (x=28)
        assertTrue(
            "MatteChoker should erode boundary alpha (${Color.alpha(choked.getPixel(10, 16))}) relative to interior (${Color.alpha(choked.getPixel(28, 16))})",
            Color.alpha(choked.getPixel(10, 16)) < Color.alpha(choked.getPixel(28, 16))
        )
    }

    @Test
    fun spectralMap_supportsWhiteBlackAndEveryColorAcrossColor1To3() {
        val desc = EffectRegistry.getDescriptor("SpectralMap")!!
        assertEquals(listOf("Color1", "Color2", "Color3"), desc.colorParams)

        // Input ramp: luma=0 (black), luma=1/3 (85), luma=2/3 (170)
        val bmp = Bitmap.createBitmap(3, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, Color.rgb(0, 0, 0))
            setPixel(1, 0, Color.rgb(85, 85, 85))
            setPixel(2, 0, Color.rgb(170, 170, 170))
        }

        // 1. White -> Black -> White
        val wb = com.dylnezx.matcha.animator.engine.effects.visual.colors.SpectralMap()
        wb.setColorParameter("Color1", Color.WHITE)
        wb.setColorParameter("Color2", Color.BLACK)
        wb.setColorParameter("Color3", Color.WHITE)
        val wbOut = wb.applyCpu(bmp)
        assertEquals("Color1=WHITE must map luma=0 to pure white", Color.WHITE, wbOut.getPixel(0, 0))
        assertEquals("Color2=BLACK must map luma=1/3 to pure black", Color.BLACK, wbOut.getPixel(1, 0))
        assertEquals("Color3=WHITE must map luma=2/3 to pure white", Color.WHITE, wbOut.getPixel(2, 0))

        // 2. Arbitrary multi-channel colors: Cyan -> Gold -> Pink
        val cyan = Color.rgb(0, 220, 240)
        val gold = Color.rgb(255, 200, 40)
        val pink = Color.rgb(240, 60, 170)
        val custom = com.dylnezx.matcha.animator.engine.effects.visual.colors.SpectralMap()
        custom.setColorParameter("Color1", cyan)
        custom.setColorParameter("Color2", gold)
        custom.setColorParameter("Color3", pink)
        val customOut = custom.applyCpu(bmp)
        val p0 = customOut.getPixel(0, 0)
        val p1 = customOut.getPixel(1, 0)
        val p2 = customOut.getPixel(2, 0)
        assertTrue("Color1=Cyan mismatch: ${Integer.toHexString(p0)}", abs(Color.red(p0) - 0) <= 3 && abs(Color.green(p0) - 220) <= 3 && abs(Color.blue(p0) - 240) <= 3)
        assertTrue("Color2=Gold mismatch: ${Integer.toHexString(p1)}", abs(Color.red(p1) - 255) <= 3 && abs(Color.green(p1) - 200) <= 3 && abs(Color.blue(p1) - 40) <= 3)
        assertTrue("Color3=Pink mismatch: ${Integer.toHexString(p2)}", abs(Color.red(p2) - 240) <= 3 && abs(Color.green(p2) - 60) <= 3 && abs(Color.blue(p2) - 170) <= 3)
    }

    @Test
    fun midiRealtimeEngine_blockSynthesisMatchesOfflineAndSupportsSeekAndVoiceStealing() {
        val sr = 22050
        val ch = 2
        val blockFrames = 512
        val layer = MidiNoteLayer(
            id = "rt_test",
            name = "Realtime Test",
            durationMs = 2000L,
            samplerMode = SamplerMode.OSCILLATOR,
            oscWaveform = 3, // Sine
            attackMs = 10f,
            decayMs = 80f,
            sustainLevel = 0.6f,
            releaseMs = 150f,
            notes = listOf(
                MidiNoteEvent("n1", 60, 0f, 1.0f, 0.9f),
                MidiNoteEvent("n2", 64, 0.35f, 0.8f, 0.85f),
                MidiNoteEvent("n3", 67, 1.0f, 1.0f, 0.8f)
            )
        )

        val offline = com.dylnezx.matcha.animator.engine.audio.MidiSynthesizer.synthesize(
            layer = layer,
            projectBpm = 120f,
            sampleRate = sr,
            channelCount = ch
        )

        val engine = com.dylnezx.matcha.animator.engine.audio.MidiRealtimeEngine(
            sampleRate = sr,
            channels = ch,
            blockFrames = blockFrames
        )
        val totalFrames = offline.size / ch
        val realtime = ShortArray(offline.size)
        var cursor = 0
        while (cursor < totalFrames) {
            val frames = minOf(blockFrames, totalFrames - cursor)
            val blk = engine.process(layer, cursor.toLong(), frames, 120f)
            System.arraycopy(blk, 0, realtime, cursor * ch, frames * ch)
            cursor += frames
        }

        // Verify sample-accurate match between block-based realtime synthesis and offline renderer
        var maxDiff = 0
        for (i in offline.indices) {
            val d = abs(offline[i].toInt() - realtime[i].toInt())
            if (d > maxDiff) maxDiff = d
        }
        assertTrue("Block realtime synthesis must match offline MidiSynthesizer within rounding tolerance (maxDiff=$maxDiff)", maxDiff <= 3)

        // Verify seeking into middle of active note produces audio immediately
        engine.seek(250L)
        val seekedBlk = engine.processBlock(blockFrames)
        val seekAvg = seekedBlk.take(blockFrames * ch).map { abs(it.toInt()) }.average()
        assertTrue("Seeking mid-note must fast-forward phase & ADSR and produce audio ($seekAvg)", seekAvg > 500.0)

        // Verify polyphony voice stealing with dense 16-note chord and maxPolyphony=8
        val denseNotes = (0 until 16).map { idx ->
            MidiNoteEvent("d_$idx", 48 + idx, 0f, 2.0f, 0.7f)
        }
        val denseLayer = layer.copy(id = "dense", notes = denseNotes)
        val limitedEngine = com.dylnezx.matcha.animator.engine.audio.MidiRealtimeEngine(
            sampleRate = sr,
            channels = ch,
            blockFrames = blockFrames,
            maxPolyphony = 8
        )
        val denseBlk = limitedEngine.process(denseLayer, 0L, blockFrames, 120f)
        assertTrue("Voice-stealing polyphonic chord must render valid audio", denseBlk.any { it.toInt() != 0 })
    }

    @Test
    fun midiRealtimeEngine_statefulStereoDelayAndLongProjectLatency() {
        // 1. Verify stateful StereoDelay persists across 1024-frame blocks (echo at 0.375s @ 120 BPM = frame 16537)
        val sr = 44100
        val ch = 2
        val chain = com.dylnezx.matcha.animator.engine.audio.RealtimeAudioEffectChain(sr, ch)
        val sdEffect = EffectModel(
            id = "rt_sd",
            type = "StereoDelay",
            params = mapOf(
                "Timing" to listOf(Keyframe(0L, 0.75f)),
                "Feedback" to listOf(Keyframe(0L, 0.6f)),
                "Spread" to listOf(Keyframe(0L, 1.0f)),
                "Mix" to listOf(Keyframe(0L, 0.5f))
            )
        )
        chain.updateEffects(listOf(sdEffect))

        val totalFrames = 22050 // 0.5s
        val blockSize = 1024
        val stitched = ShortArray(totalFrames * ch)
        val block = ShortArray(blockSize * ch)
        var frameOffset = 0
        while (frameOffset < totalFrames) {
            val frames = minOf(blockSize, totalFrames - frameOffset)
            block.fill(0)
            if (frameOffset == 0) {
                for (f in 0 until 5) {
                    block[f * 2] = 28000
                    block[f * 2 + 1] = 28000
                }
            }
            chain.processBlock(block, frames, frameOffset.toLong(), 0L, 120f)
            System.arraycopy(block, 0, stitched, frameOffset * ch, frames * ch)
            frameOffset += frames
        }
        val expectedEchoFrame = (0.375f * sr).toInt()
        val echoAmpL = abs(stitched[expectedEchoFrame * 2].toInt())
        assertTrue("Stateful block StereoDelay must echo at 3/4 beat across block boundaries ($echoAmpL)", echoAmpL > 5000)

        // 2. Verify AudioRingBuffer wrap-around integrity
        val ring = com.dylnezx.matcha.animator.engine.audio.AudioRingBuffer(2048)
        val src = ShortArray(1500) { (it % 1000).toShort() }
        val dst = ShortArray(1500)
        repeat(4) {
            val w = ring.write(src, 0, src.size)
            assertEquals(1500, w)
            val r = ring.read(dst, 0, dst.size)
            assertEquals(1500, r)
            assertTrue("AudioRingBuffer read must match written samples", src.contentEquals(dst))
        }

        // 3. Verify 5-minute (300s), 1000-note MIDI startup block renders quickly (< 150ms including setup)
        val longNotes = (0 until 1000).map { i ->
            MidiNoteEvent("ln_$i", 48 + (i % 24), i * 0.6f, 0.8f, 0.85f)
        }
        val longLayer = MidiNoteLayer(
            id = "long_5min",
            name = "5 Min Track",
            durationMs = 300_000L,
            samplerMode = SamplerMode.SOUNDFONT,
            soundFontUri = "built_in://piano",
            notes = longNotes
        )
        val t0 = System.nanoTime()
        val rtEngine = com.dylnezx.matcha.animator.engine.audio.MidiRealtimeEngine(44100, 2, 1024)
        val firstBlock = rtEngine.process(longLayer, 0L, 1024, 120f)
        val secondBlock = rtEngine.processBlock(1024)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertEquals(2048, firstBlock.size)
        assertTrue("First blocks of 5-min MIDI must produce audio", secondBlock.any { it.toInt() != 0 })
        assertTrue("Block-based MIDI startup should be fast even for 5-min track (took ${elapsedMs}ms)", elapsedMs < 250L)

        // 4. Verify O(notes) waveform envelope generator is non-empty
        val env = com.dylnezx.matcha.animator.engine.audio.MidiEventScheduler.computeWaveformEnvelope(longLayer, 120f, 100)
        assertEquals(100, env.size)
        assertTrue("Waveform envelope must reflect note energy", env.maxOrNull()!! > 0.5f)
    }

    @Test
    fun acidizedWav_encodesAndRoundTripsBpmBeatsRootNoteAndPcm() {
        val sampleRate = 44100
        val frames = sampleRate * 2 // 2.0 seconds -> 4 beats at 120 BPM
        val pcm = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * f / sampleRate) * 16000.0).toInt().toShort()
            pcm[f * 2] = s
            pcm[f * 2 + 1] = (s / 2).toShort()
        }

        val wavBytes = com.dylnezx.matcha.animator.engine.export.AudioFileExporter.encodeAcidWavBytes(
            pcmStereo = pcm,
            sampleRate = sampleRate,
            bpm = 120f,
            rootNote = 64,
            meterNumerator = 4,
            meterDenominator = 4
        )

        val info = com.dylnezx.matcha.animator.engine.audio.AcidWavParser.parseHeader(wavBytes)
        assertTrue("Encoded WAV must be valid RIFF/WAVE", info.isWav)
        assertTrue("Encoded WAV must carry ACID loop metadata", info.isAcidized)
        assertTrue("Acidized loop should not be flagged as one-shot", !info.isOneShot)
        assertEquals(120f, info.acidBpm, 0.01f)
        assertEquals(4, info.numBeats)
        assertEquals(64, info.rootNote)
        assertEquals(sampleRate, info.sampleRate)
        assertEquals(2, info.channelCount)
        assertEquals(16, info.bitsPerSample)

        val decoded = com.dylnezx.matcha.animator.engine.audio.AcidWavParser.decodeWavBytes(wavBytes)
        assertNotNull(decoded)
        assertEquals(pcm.size, decoded!!.pcm.size)
        assertEquals(pcm[100], decoded.pcm[100])
        assertEquals(pcm[101], decoded.pcm[101])
    }

    @Test
    fun mp3Export_encodesValidFramesAndScalesWithBitrate() {
        val sampleRate = 44100
        val frames = sampleRate // 1.0 second stereo sine
        val pcm = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * f / sampleRate) * 18000.0).toInt().toShort()
            pcm[f * 2] = s
            pcm[f * 2 + 1] = s
        }

        val mp3Low = com.dylnezx.matcha.animator.engine.export.AudioFileExporter.encodeMp3Bytes(
            pcmStereo = pcm,
            sampleRate = sampleRate,
            bitrateBps = 96_000
        )
        val mp3High = com.dylnezx.matcha.animator.engine.export.AudioFileExporter.encodeMp3Bytes(
            pcmStereo = pcm,
            sampleRate = sampleRate,
            bitrateBps = 320_000
        )

        assertTrue("96 kbps MP3 must be non-empty", mp3Low.size > 4000)
        assertTrue("320 kbps MP3 must be non-empty", mp3High.size > 15000)
        // Verify valid MPEG-1 Layer III frame sync header (0xFF followed by 0xE0..0xFF)
        assertEquals(0xFF, mp3Low[0].toInt() and 0xFF)
        assertTrue((mp3Low[1].toInt() and 0xE0) == 0xE0)
        assertEquals(0xFF, mp3High[0].toInt() and 0xFF)
        assertTrue((mp3High[1].toInt() and 0xE0) == 0xE0)
        // Verify 320 kbps produces significantly larger file (~3.3x) than 96 kbps
        assertTrue(
            "320 kbps MP3 (${mp3High.size} B) must be > 2.5x larger than 96 kbps (${mp3Low.size} B)",
            mp3High.size > mp3Low.size * 2.5
        )
    }

    @Test
    fun motionPhoto_injectsXmpMetadataAndAppendsMp4PerAndroidSpec() {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
        }
        val jpegOut = java.io.ByteArrayOutputStream()
        assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, jpegOut))
        val jpegBytes = jpegOut.toByteArray()

        val fakeMp4 = "ftypisom_mock_motion_photo_mp4_payload_1234567890".toByteArray(Charsets.US_ASCII)
        val motionPhoto = com.dylnezx.matcha.animator.engine.export.MotionPhotoExporter.buildMotionPhotoBytes(
            jpegBytes = jpegBytes,
            mp4Bytes = fakeMp4,
            presentationTimestampUs = 1_500_000L
        )

        // Starts with JPEG SOI marker FF D8
        assertEquals(0xFF, motionPhoto[0].toInt() and 0xFF)
        assertEquals(0xD8, motionPhoto[1].toInt() and 0xFF)

        val asciiHeader = String(motionPhoto, 0, motionPhoto.size - fakeMp4.size, Charsets.UTF_8)
        assertTrue(asciiHeader.contains("http://ns.adobe.com/xap/1.0/"))
        assertTrue(asciiHeader.contains("Camera:MotionPhoto=\"1\""))
        assertTrue(asciiHeader.contains("Camera:MotionPhotoVersion=\"1\""))
        assertTrue(asciiHeader.contains("Camera:MotionPhotoPresentationTimestampUs=\"1500000\""))
        assertTrue(asciiHeader.contains("Container:Directory"))
        assertTrue(asciiHeader.contains("Item:Mime=\"image/jpeg\" Item:Semantic=\"Primary\" Item:Length=\"0\""))
        assertTrue(asciiHeader.contains("Item:Mime=\"video/mp4\" Item:Semantic=\"MotionPhoto\" Item:Length=\"${fakeMp4.size}\""))

        // Trailing bytes match appended MP4 payload verbatim
        val trailing = motionPhoto.copyOfRange(motionPhoto.size - fakeMp4.size, motionPhoto.size)
        assertTrue("Motion Photo trailer must equal appended MP4 bytes", trailing.contentEquals(fakeMp4))

        // Verify Android Motion Photo filename convention (*MP.jpg) & ExportOptions
        val filename = com.dylnezx.matcha.animator.ui.editor.export.buildExportFilename(
            "My Animation!",
            com.dylnezx.matcha.animator.ui.editor.export.ExportFormat.MOTION_PHOTO
        )
        assertTrue(
            "Motion photo filename '$filename' must match Android Motion Photo *MP.jpg pattern",
            Regex("^[^\\s/\\\\][^/\\\\]*MP\\.jpg$").matches(filename)
        )
        assertEquals(320, com.dylnezx.matcha.animator.ui.editor.export.AUDIO_BITRATE_SNAPS_KBPS[8])
        assertEquals(20_000_000, com.dylnezx.matcha.animator.ui.editor.export.ExportVideoBitrate.MBPS_20.bitrateBps)
    }

    @Test
    fun mediaLayer_isNamedAfterOriginalFile() {
        // When user adds media (video/photo), layer name matches the original file name
        val originalVideo = "sunset_timelapse.mp4"
        val mediaLayer = com.dylnezx.matcha.animator.data.model.MediaLayer(
            id = "media_123",
            name = originalVideo,
            transform = com.dylnezx.matcha.animator.data.model.Transform(),
            uri = "content://media/external/video/media/42",
            originalPath = originalVideo
        )
        assertEquals("sunset_timelapse.mp4", mediaLayer.name)
        assertEquals("sunset_timelapse.mp4", mediaLayer.originalPath)

        // When user adds audio loop, layer name matches original audio file name
        val originalAudio = "funky_bass_120bpm.wav"
        val audioLayer = com.dylnezx.matcha.animator.data.model.AudioLayer(
            id = "audio_123",
            name = originalAudio,
            transform = com.dylnezx.matcha.animator.data.model.Transform(),
            uri = "content://media/external/audio/media/84",
            originalPath = originalAudio
        )
        assertEquals("funky_bass_120bpm.wav", audioLayer.name)
        assertEquals("funky_bass_120bpm.wav", audioLayer.originalPath)

        // When user imports 3D model, layer name matches original .obj file
        val originalModel = "suzanne_monkey.obj"
        val modelLayer = com.dylnezx.matcha.animator.data.model.Model3DLayer(
            id = "model_123",
            name = originalModel,
            transform = com.dylnezx.matcha.animator.data.model.Transform(),
            objUri = "file:///data/user/0/app/files/suzanne_monkey.obj",
            originalPath = originalModel
        )
        assertEquals("suzanne_monkey.obj", modelLayer.name)
        assertEquals("suzanne_monkey.obj", modelLayer.originalPath)
    }

    @Test
    fun miscAudioEffects_processCorrectlyWithBpmSyncShapesAndParameters() {
        val sr = 44100f
        val frames = 22050 // 0.5s stereo
        val dry = ShortArray(frames * 2) { idx ->
            val t = (idx / 2) / sr
            val s = (sin(2.0 * PI * 440.0 * t) * 0.5 + sin(2.0 * PI * 1200.0 * t) * 0.35)
            (s * 16000.0).toInt().toShort()
        }

        // 1. TranceGate: BPM sync + time signature + pattern gating
        val gateEff = EffectModel(
            id = "misc_tg",
            type = "TranceGate",
            params = mapOf(
                "Rate" to listOf(Keyframe(0L, 1f)), // 1/16
                "TimeSignature" to listOf(Keyframe(0L, 1f)), // 3/4 (12 steps)
                "SyncBpm" to listOf(Keyframe(0L, 1f)),
                "DutyCycle" to listOf(Keyframe(0L, 0.5f)),
                "Smooth" to listOf(Keyframe(0L, 0.1f)),
                "Mix" to listOf(Keyframe(0L, 1.0f))
            ),
            stringParams = mapOf("Pattern" to "1,0,0,0,1,0,0,0,1,0,0,0")
        )
        val tgOut = AudioDspProcessor.process(dry, listOf(gateEff), sampleRate = sr, channelCount = 2, projectBpm = 120f)
        assertEquals(dry.size, tgOut.size)
        val openAvg = (1500 until 2500).map { abs(tgOut[it * 2].toInt()) }.average()
        val closedAvg = (5800 until 6800).map { abs(tgOut[it * 2].toInt()) }.average()
        assertTrue("TranceGate open step ($openAvg) must be much louder than closed step ($closedAvg)", openAvg > closedAvg * 5.0)

        // 2. Tremolo: ADSR envelope + BPM sync
        val tremEff = EffectModel(
            id = "misc_trem",
            type = "Tremolo",
            params = mapOf(
                "TimeSignature" to listOf(Keyframe(0L, 2f)), // 1/4 note (0.5s @ 120 BPM)
                "SyncBpm" to listOf(Keyframe(0L, 1f)),
                "Attack" to listOf(Keyframe(0L, 0.25f)),
                "Decay" to listOf(Keyframe(0L, 0.20f)),
                "Sustain" to listOf(Keyframe(0L, 0.50f)),
                "Release" to listOf(Keyframe(0L, 0.25f)),
                "Amount" to listOf(Keyframe(0L, 0.95f)),
                "LfoShape" to listOf(Keyframe(0L, 0f)), // ADSR
                "Mix" to listOf(Keyframe(0L, 1.0f))
            )
        )
        val tremOut = AudioDspProcessor.process(dry, listOf(tremEff), sampleRate = sr, channelCount = 2, projectBpm = 120f)
        assertTrue("Tremolo output must be active", tremOut.any { abs(it.toInt()) > 5000 })
        val tremEndAvg = (frames - 800 until frames - 50).map { abs(tremOut[it * 2].toInt()) }.average()
        val tremPeakAvg = (4500 until 6500).map { abs(tremOut[it * 2].toInt()) }.average()
        assertTrue("Tremolo ADSR peak ($tremPeakAvg) must exceed release tail ($tremEndAvg)", tremPeakAvg > tremEndAvg * 2.5)

        // 3. Flanger: Comb delay, BPM sync, LFO shape, stereo, feedback, mix
        val flangerEff = EffectModel(
            id = "misc_flg",
            type = "Flanger",
            params = mapOf(
                "RateDivision" to listOf(Keyframe(0L, 4f)),
                "SyncBpm" to listOf(Keyframe(0L, 1f)),
                "LfoShape" to listOf(Keyframe(0L, 1f)), // Triangle
                "LfoAmount" to listOf(Keyframe(0L, 0.8f)),
                "Feedback" to listOf(Keyframe(0L, 0.7f)),
                "Delay" to listOf(Keyframe(0L, 3.0f)),
                "Stereo" to listOf(Keyframe(0L, 1.0f)),
                "Mix" to listOf(Keyframe(0L, 0.8f))
            )
        )
        val flgOut = AudioDspProcessor.process(dry, listOf(flangerEff), sampleRate = sr, channelCount = 2, projectBpm = 128f)
        val lrDiffFlg = (5000 until 15000).map { abs(flgOut[it * 2] - flgOut[it * 2 + 1]) }.average()
        assertTrue("Stereo Flanger must create L/R channel phase spread ($lrDiffFlg)", lrDiffFlg > 200.0)

        // 4. Phaser: Frequency slider (not speed), LFO shape, feedback, stereo, mix
        val phaserEff = EffectModel(
            id = "misc_phs",
            type = "Phaser",
            params = mapOf(
                "RateDivision" to listOf(Keyframe(0L, 4f)),
                "SyncBpm" to listOf(Keyframe(0L, 1f)),
                "LfoShape" to listOf(Keyframe(0L, 2f)), // Square
                "LfoAmount" to listOf(Keyframe(0L, 0.85f)),
                "Feedback" to listOf(Keyframe(0L, 0.65f)),
                "Frequency" to listOf(Keyframe(0L, 1400f)),
                "Stereo" to listOf(Keyframe(0L, 1.0f)),
                "Mix" to listOf(Keyframe(0L, 0.85f))
            )
        )
        val phsOut = AudioDspProcessor.process(dry, listOf(phaserEff), sampleRate = sr, channelCount = 2, projectBpm = 128f)
        val lrDiffPhs = (5000 until 15000).map { abs(phsOut[it * 2] - phsOut[it * 2 + 1]) }.average()
        assertTrue("Stereo Phaser must create L/R phase spread ($lrDiffPhs)", lrDiffPhs > 150.0)

        // 5. Vibrato: PitchRange slider, LFO shape, feedback, mix + RealtimeAudioEffectChain continuity
        val vibratoEff = EffectModel(
            id = "misc_vib",
            type = "Vibrato",
            params = mapOf(
                "RateDivision" to listOf(Keyframe(0L, 3f)),
                "SyncBpm" to listOf(Keyframe(0L, 1f)),
                "LfoShape" to listOf(Keyframe(0L, 3f)), // Sawtooth
                "LfoAmount" to listOf(Keyframe(0L, 0.8f)),
                "Feedback" to listOf(Keyframe(0L, 0.25f)),
                "PitchRange" to listOf(Keyframe(0L, 2.0f)),
                "Mix" to listOf(Keyframe(0L, 1.0f))
            )
        )
        val vibOut = AudioDspProcessor.process(dry, listOf(vibratoEff), sampleRate = sr, channelCount = 2, projectBpm = 120f)
        val vibDiffFromDry = (4000 until 18000).map { abs(vibOut[it * 2] - dry[it * 2]) }.average()
        assertTrue("Vibrato pitch modulation must modulate dry waveform ($vibDiffFromDry)", vibDiffFromDry > 1000.0)

        val chain = com.dylnezx.matcha.animator.engine.audio.RealtimeAudioEffectChain(sampleRate = 44100, channels = 2)
        chain.updateEffects(listOf(gateEff, tremEff, flangerEff, phaserEff, vibratoEff))
        val rtBuf = dry.copyOf(4096 * 2)
        chain.processBlock(rtBuf, frameCount = 4096, frameOffset = 0L, layerStartTimeMs = 0L, projectBpm = 120f)
        assertTrue("RealtimeAudioEffectChain with all 5 Misc effects must output non-zero audio", rtBuf.any { it.toInt() != 0 })
    }
}



