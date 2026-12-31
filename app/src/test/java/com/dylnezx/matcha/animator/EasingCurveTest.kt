package com.dylnezx.matcha.animator

import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.SpeedCurve
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.project.CurvePresetManager
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.keyframe.collectLayerAnimatableTracks
import com.dylnezx.matcha.animator.ui.editor.keyframe.extractLayerKeyframeTimesMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class EasingCurveTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CurvePresetManager.clearInMemoryForTest()
    }

    @Test
    fun keyframeInterpolator_evaluatesAllCurveTypesAccurately() {
        // Linear, Ease-In, Ease-Out, Ease-In-Out
        assertEquals(0.5f, KeyframeInterpolator.evaluateCurve(SpeedCurve(SpeedCurve.Type.LINEAR), 0.5f), 0.001f)
        assertEquals(0.25f, KeyframeInterpolator.evaluateCurve(SpeedCurve(SpeedCurve.Type.EASE_IN), 0.5f), 0.001f)
        assertEquals(0.75f, KeyframeInterpolator.evaluateCurve(SpeedCurve(SpeedCurve.Type.EASE_OUT), 0.5f), 0.001f)
        assertEquals(0.5f, KeyframeInterpolator.evaluateCurve(SpeedCurve(SpeedCurve.Type.EASE_IN_OUT), 0.5f), 0.001f)

        // Elastic: starts at 0, ends at 1, overshoots > 1.0 mid-transition
        val elastic = SpeedCurve(SpeedCurve.Type.ELASTIC, param1 = 1.2f, param2 = 3.0f)
        assertEquals(0f, KeyframeInterpolator.evaluateCurve(elastic, 0f), 0.001f)
        assertEquals(1f, KeyframeInterpolator.evaluateCurve(elastic, 1f), 0.001f)
        val elasticSamples = (1..40).map { KeyframeInterpolator.evaluateCurve(elastic, it / 40f) }
        assertTrue("Elastic curve should overshoot above 1.0", elasticSamples.any { it > 1.05f })

        // Wave: starts at 0, ends at 1, oscillates above/below linear
        val wave = SpeedCurve(SpeedCurve.Type.WAVE, param1 = 0.35f, param2 = 3.0f)
        assertEquals(0f, KeyframeInterpolator.evaluateCurve(wave, 0f), 0.001f)
        assertEquals(1f, KeyframeInterpolator.evaluateCurve(wave, 1f), 0.001f)
        val wavePeak = KeyframeInterpolator.evaluateCurve(wave, 1f / 12f)
        val waveTrough = KeyframeInterpolator.evaluateCurve(wave, 3f / 12f)
        assertTrue("Wave peak $wavePeak should exceed trough $waveTrough", wavePeak > waveTrough)

        // Steps: 4 distinct quantized levels
        val steps = SpeedCurve(SpeedCurve.Type.STEPS, param1 = 4f)
        assertEquals(0f, KeyframeInterpolator.evaluateCurve(steps, 0.1f), 0.001f)
        assertEquals(1f / 3f, KeyframeInterpolator.evaluateCurve(steps, 0.3f), 0.001f)
        assertEquals(2f / 3f, KeyframeInterpolator.evaluateCurve(steps, 0.6f), 0.001f)
        assertEquals(1f, KeyframeInterpolator.evaluateCurve(steps, 0.8f), 0.001f)

        // Custom 2D Bezier: solving B_x(u)=t respects cp1x/cp2x and supports overshoot
        val slowStart = SpeedCurve(SpeedCurve.Type.CUSTOM, 0.9f, 0.0f, 1.0f, 1.0f)
        val fastStart = SpeedCurve(SpeedCurve.Type.CUSTOM, 0.1f, 0.0f, 0.2f, 1.0f)
        val ySlow = KeyframeInterpolator.evaluateCurve(slowStart, 0.5f)
        val yFast = KeyframeInterpolator.evaluateCurve(fastStart, 0.5f)
        assertTrue("Expected fastStart ($yFast) > slowStart ($ySlow) at t=0.5", yFast > ySlow + 0.25f)

        val overshootBezier = SpeedCurve(SpeedCurve.Type.CUSTOM, 0.34f, 1.4f, 0.64f, 1.0f)
        val bezierSamples = (1..20).map { KeyframeInterpolator.evaluateCurve(overshootBezier, it / 20f) }
        assertTrue("Overshoot bezier should exceed 1.0", bezierSamples.any { it > 1.02f })
    }

    @Test
    fun curvePresetManager_savesLoadsAndDeletesCustomPresets() {
        val customCurve = SpeedCurve(SpeedCurve.Type.ELASTIC, param1 = 1.45f, param2 = 4.0f)
        val saved = CurvePresetManager.saveCustomPreset(context, "My Spring Pop", customCurve)
        assertEquals("My Spring Pop", saved.name)
        assertFalse(saved.isBuiltIn)

        val all = CurvePresetManager.getAllPresets(context)
        assertTrue(all.any { it.id == saved.id && it.name == "My Spring Pop" && it.curve.type == SpeedCurve.Type.ELASTIC })
        assertTrue("Built-in presets should still be present", all.any { it.isBuiltIn })

        CurvePresetManager.deleteCustomPreset(context, saved.id)
        val afterDelete = CurvePresetManager.getCustomPresets(context)
        assertFalse(afterDelete.any { it.id == saved.id })
    }

    @Test
    fun projectSerializer_roundTripsNewCurves_andHandlesLegacyJson() {
        val kfs = listOf(
            Keyframe(0L, 0f, SpeedCurve(SpeedCurve.Type.ELASTIC, param1 = 1.3f, param2 = 4.0f)),
            Keyframe(500L, 100f, SpeedCurve(SpeedCurve.Type.STEPS, param1 = 6f)),
            Keyframe(1000L, 200f, SpeedCurve(SpeedCurve.Type.WAVE, param1 = 0.4f, param2 = 2.5f)),
            Keyframe(1500L, 300f, SpeedCurve(SpeedCurve.Type.CUSTOM, 0.3f, 1.35f, 0.7f, 1.0f))
        )
        val layer = ShapeLayer(
            id = "s1",
            name = "Animated Box",
            transform = Transform(positionX = kfs, animatedProperties = setOf("position")),
            shapeType = "RECT",
            fillColor = Color.GREEN
        )
        val project = Project(
            id = "p_curve",
            name = "Curve Project",
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("sc1", 5000L, listOf(layer)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_curve", "Curve Project", 1080, 1920, 30)
        val restoredKfs = restored.scenes.first().layers.first().transform.positionX

        assertEquals(4, restoredKfs.size)
        assertEquals(SpeedCurve.Type.ELASTIC, restoredKfs[0].curve.type)
        assertEquals(1.3f, restoredKfs[0].curve.param1, 0.001f)
        assertEquals(4.0f, restoredKfs[0].curve.param2, 0.001f)
        assertEquals(SpeedCurve.Type.STEPS, restoredKfs[1].curve.type)
        assertEquals(6f, restoredKfs[1].curve.param1, 0.001f)
        assertEquals(SpeedCurve.Type.WAVE, restoredKfs[2].curve.type)
        assertEquals(0.4f, restoredKfs[2].curve.param1, 0.001f)
        assertEquals(SpeedCurve.Type.CUSTOM, restoredKfs[3].curve.type)
        assertEquals(1.35f, restoredKfs[3].curve.cp1y, 0.001f)

        // Legacy JSON without p1 / p2 still deserializes cleanly
        val legacyJson = json.replace(",\"p1\":1.3", "").replace(",\"p2\":4.0", "")
        val legacyRestored = ProjectSerializer.deserializeProject(legacyJson, "p_curve", "Curve Project", 1080, 1920, 30)
        assertEquals(SpeedCurve.Type.ELASTIC, legacyRestored.scenes.first().layers.first().transform.positionX[0].curve.type)
    }

    @Test
    fun timelineCurveHelpers_extractProjectAndLocalKeyframeTimes() {
        val layer = ShapeLayer(
            id = "s_anim",
            name = "Box",
            startTimeMs = 1000L,
            durationMs = 3000L,
            transform = Transform(
                positionX = listOf(Keyframe(0L, 0f), Keyframe(1500L, 200f))
            ),
            effects = listOf(
                EffectModel(
                    id = "eff1",
                    type = "Gaussian Blur",
                    params = mapOf(
                        "radius" to listOf(Keyframe(0L, 0f), Keyframe(500L, 12f))
                    )
                )
            ),
            shapeType = "RECT"
        )

        val tracks = collectLayerAnimatableTracks(layer)
        assertTrue(tracks.any { it.key == "transform:positionX" && it.keyframes.size == 2 && it.isLayerLocalTime })
        assertTrue(tracks.any { it.key == "effect:eff1:radius" && it.isLayerLocalTime })

        // Both transform and effect local keyframes shift by layer.startTimeMs (1000L) -> 1000, 1500, 2500
        val times = extractLayerKeyframeTimesMs(layer)
        assertEquals(listOf(1000L, 1500L, 2500L), times)
    }
}
