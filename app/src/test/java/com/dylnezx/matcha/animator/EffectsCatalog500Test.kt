package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.audio.AudioDspProcessor
import com.dylnezx.matcha.animator.engine.audio.effects.AudioEffectCatalog
import com.dylnezx.matcha.animator.engine.effects.EffectRegistry
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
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
class EffectsCatalog500Test {

    @Test
    fun audioEffectCatalog_containsExpectedEffects_andMiscReplacesRhythmicAndGlitch() {
        val newEffects = AudioEffectCatalog.ALL_EFFECTS
        assertTrue("Expected >= 430 catalog audio effects, got ${newEffects.size}", newEffects.size >= 430)

        val newIds = newEffects.map { it.id }
        assertEquals("New audio effect IDs must be unique", newIds.size, newIds.toSet().size)

        val newNames = newEffects.map { it.name }
        assertEquals("New audio effect names must be unique", newNames.size, newNames.toSet().size)

        val allAudioIds = AudioEffectRegistry.getAllAudioEffects()
        assertTrue("Expected >= 455 total audio effects, got ${allAudioIds.size}", allAudioIds.size >= 455)
        assertEquals("Merged audio effect IDs must be unique", allAudioIds.size, allAudioIds.toSet().size)

        val categories = AudioEffectRegistry.getCategories()
        assertEquals(10, categories.size)
        categories.forEach { cat ->
            assertTrue("Category ${cat.categoryName} must not be empty", cat.effects.isNotEmpty())
        }

        assertTrue("Rhythmic & Glitch category must be removed", categories.none { it.categoryName == "Rhythmic & Glitch" })
        val miscCat = categories.firstOrNull { it.categoryName == "Misc" }
        assertNotNull("Misc category must exist", miscCat)
        assertEquals(listOf("TranceGate", "Tremolo", "Flanger", "ChorusFlanger", "Phaser", "Vibrato"), miscCat!!.effects)

        // Each Misc effect must have its own group with exactly 1 preset (no preset dropdown)
        val miscGroups = AudioEffectRegistry.getPresetGroupsForCategory("Misc")
        assertEquals(6, miscGroups.size)
        miscGroups.forEach { group ->
            assertEquals("Misc effect ${group.name} must not have extra presets", 1, group.presetIds.size)
        }

        // Older multiplied Flanger/Phaser effects must be removed from Modulation & Chorus
        val modCat = categories.first { it.categoryName == "Modulation & Chorus" }
        assertTrue(
            "Older Flanger/Phaser effects must be removed from Modulation & Chorus",
            modCat.effects.none { it.contains("Flange", true) || it.contains("Phas", true) }
        )
    }

    @Test
    fun visualEffectCatalog_containsExactly39KeptEffects_andAllInstantiateCleanly() {
        val allDescriptors = EffectRegistry.DESCRIPTORS
        assertEquals("Expected exactly 39 kept visual effects", 39, allDescriptors.size)

        val ids = allDescriptors.map { it.id }
        assertEquals("Visual effect IDs must be unique", ids.size, ids.toSet().size)

        val names = allDescriptors.map { it.name }
        assertEquals("Visual effect names must be unique", names.size, names.toSet().size)

        val categories = EffectRegistry.getAllCategories()
        assertEquals(10, categories.size)
        categories.forEach { cat ->
            assertTrue("Visual category $cat must have effects", EffectRegistry.getEffectsForCategory(cat).isNotEmpty())
        }

        allDescriptors.forEach { desc ->
            val fx = EffectRegistry.getVisualEffect(desc.id)
            assertNotNull("EffectRegistry.getVisualEffect(${desc.id}) returned null", fx)
        }
    }

    @Test
    fun audioDspProcessor_processesSamplesAcrossEveryCategoryWithoutSilenceOrOverflow() {
        val sampleRate = 44100f
        val frameCount = 4410 // 0.1s stereo = 8820 shorts
        val dry = ShortArray(frameCount * 2) { idx ->
            val t = (idx / 2) / sampleRate
            val wave = (sin(2.0 * PI * 440.0 * t) * 0.6 + sin(2.0 * PI * 110.0 * t) * 0.3)
            (wave * 16000.0).toInt().toShort()
        }

        val categories = AudioEffectRegistry.getCategories()
        categories.forEach { cat ->
            // Test representative catalog effects in each category
            val sampleIds = cat.effects.takeLast(minOf(5, cat.effects.size))
            sampleIds.forEach { effectId ->
                val defaults = AudioEffectRegistry.getDefaultParamsForEffect(effectId)
                assertTrue("Effect $effectId has empty default params", defaults.isNotEmpty())

                val model = EffectModel(
                    id = "test_$effectId",
                    type = effectId,
                    params = defaults.mapValues { (_, v) -> listOf(Keyframe(0L, v)) }
                )
                val wet = AudioDspProcessor.process(dry, listOf(model), sampleRate = sampleRate, volume = 1f)
                assertEquals("Output PCM length mismatch for $effectId", dry.size, wet.size)

                val nonZero = wet.any { it.toInt() != 0 }
                assertTrue("Effect $effectId produced completely silent output", nonZero)
            }
        }
    }

    @Test
    fun visualEffects_applyCpuAndTransformsAcrossAllFamilies() {
        val src = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val c = Canvas(src)
        c.drawRect(4f, 4f, 60f, 60f, Paint().apply { color = Color.rgb(40, 80, 160) })
        c.drawRect(8f, 8f, 20f, 20f, Paint().apply { color = Color.rgb(0, 210, 60) })
        val p = Paint().apply { color = Color.rgb(240, 120, 40) }
        c.drawCircle(32f, 32f, 20f, p)
        c.drawCircle(32f, 32f, 8f, Paint().apply { color = Color.rgb(255, 250, 235) })
        val srcPixels = IntArray(64 * 64)
        src.getPixels(srcPixels, 0, 64, 0, 0, 64, 64)

        var checkedBitmapEffects = 0
        var checkedTransformEffects = 0

        EffectRegistry.getAllCategories().forEach { cat ->
            val descriptors = EffectRegistry.getEffectsForCategory(cat).takeLast(minOf(4, EffectRegistry.getEffectsForCategory(cat).size))
            descriptors.forEach { desc ->
                val fx = EffectRegistry.getVisualEffect(desc.id)!!
                desc.defaultParams.forEach { (k, v) -> fx.setParameter(k, v) }
                when (desc.id) {
                    "ColorBalance" -> {
                        fx.setParameter("Red", 1.35f)
                        fx.setParameter("Blue", 0.7f)
                    }
                    "StretchAxis" -> fx.setParameter("amount", 0.4f)
                    "Perspective3D" -> {
                        fx.setParameter("tiltX", 0.3f)
                        fx.setParameter("tiltY", 0.2f)
                    }
                }
                fx.setParameter("time", 0.75f)

                if (fx is TransformEffect) {
                    val changed = listOf(0.13f, 0.37f, 0.75f).any { ts ->
                        val t = fx.getTransform(ts)
                        abs(t.translationX) > 0.001f ||
                            abs(t.translationY) > 0.001f ||
                            abs(t.rotation) > 0.001f ||
                            abs(t.scaleX - 1f) > 0.001f ||
                            abs(t.scaleY - 1f) > 0.001f ||
                            abs(t.cameraRotateX) > 0.001f ||
                            abs(t.cameraRotateY) > 0.001f ||
                            abs(t.skewX) > 0.001f ||
                            abs(t.skewY) > 0.001f
                    }
                    assertTrue("TransformEffect ${desc.id} returned identity transform at all sample times", changed)
                    checkedTransformEffects++
                } else {
                    val out = fx.applyCpu(src)
                    assertEquals(64, out.width)
                    assertEquals(64, out.height)
                    val outPixels = IntArray(64 * 64)
                    out.getPixels(outPixels, 0, 64, 0, 0, 64, 64)
                    val diffPixels = outPixels.indices.count { outPixels[it] != srcPixels[it] }
                    assertTrue("VisualEffect ${desc.id} (${desc.category}) made zero pixel changes", diffPixels > 0)
                    checkedBitmapEffects++
                }
            }
        }

        assertTrue("Expected multiple raster effects verified (got $checkedBitmapEffects)", checkedBitmapEffects >= 20)
        assertTrue("Expected multiple transform effects verified (got $checkedTransformEffects)", checkedTransformEffects >= 5)
    }
}
