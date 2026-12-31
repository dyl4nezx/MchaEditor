package com.dylnezx.matcha.animator.engine.effects

import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import com.dylnezx.matcha.animator.engine.effects.visual.backgroundnoisegrain.FilmGrain
import com.dylnezx.matcha.animator.engine.effects.visual.backgroundnoisegrain.StaticNoise
import com.dylnezx.matcha.animator.engine.effects.visual.backgroundnoisegrain.Vignette
import com.dylnezx.matcha.animator.engine.effects.visual.blursharp.GaussianBlur
import com.dylnezx.matcha.animator.engine.effects.visual.blursharp.ZoomBlur
import com.dylnezx.matcha.animator.engine.effects.visual.colors.BrightnessContrast
import com.dylnezx.matcha.animator.engine.effects.visual.colors.ColorBalance
import com.dylnezx.matcha.animator.engine.effects.visual.colors.Duotone
import com.dylnezx.matcha.animator.engine.effects.visual.colors.GradientMap
import com.dylnezx.matcha.animator.engine.effects.visual.colors.Invert
import com.dylnezx.matcha.animator.engine.effects.visual.colors.SpectralMap
import com.dylnezx.matcha.animator.engine.effects.visual.distort.StretchAxis
import com.dylnezx.matcha.animator.engine.effects.visual.distortwave.PinchBulge
import com.dylnezx.matcha.animator.engine.effects.visual.distortwave.Ripple
import com.dylnezx.matcha.animator.engine.effects.visual.distortwave.Swirl
import com.dylnezx.matcha.animator.engine.effects.visual.distortwave.TurbulentDisplace
import com.dylnezx.matcha.animator.engine.effects.visual.distortwave.Warp
import com.dylnezx.matcha.animator.engine.effects.visual.distortwave.Wavy
import com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs.ChromaticAberration
import com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs.RgbSplit
import com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs.Scanlines
import com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs.VhsTracking
import com.dylnezx.matcha.animator.engine.effects.visual.glow.Bloom
import com.dylnezx.matcha.animator.engine.effects.visual.glow.DropShadow
import com.dylnezx.matcha.animator.engine.effects.visual.glow.InnerGlow
import com.dylnezx.matcha.animator.engine.effects.visual.glow.OuterGlow
import com.dylnezx.matcha.animator.engine.effects.visual.keying.ChromaKey
import com.dylnezx.matcha.animator.engine.effects.visual.keying.LumaKey
import com.dylnezx.matcha.animator.engine.effects.visual.keying.MatteChoker
import com.dylnezx.matcha.animator.engine.effects.visual.maskedgestransition.EdgeDetect
import com.dylnezx.matcha.animator.engine.effects.visual.maskedgestransition.IrisTransition
import com.dylnezx.matcha.animator.engine.effects.visual.maskedgestransition.WipeTransition
import com.dylnezx.matcha.animator.engine.effects.visual.moveshake.Bounce
import com.dylnezx.matcha.animator.engine.effects.visual.moveshake.CameraShake
import com.dylnezx.matcha.animator.engine.effects.visual.moveshake.Oscillate
import com.dylnezx.matcha.animator.engine.effects.visual.moveshake.PulseOpacity
import com.dylnezx.matcha.animator.engine.effects.visual.moveshake.Swing
import com.dylnezx.matcha.animator.engine.effects.visual.threed.Parallax
import com.dylnezx.matcha.animator.engine.effects.visual.threed.Perspective3D
import com.dylnezx.matcha.animator.engine.effects.visual.threed.Rotate3D

object EffectRegistry {

    private val CORE_DESCRIPTORS = listOf(
        // 1. Colors
        EffectDescriptor(
            id = "BrightnessContrast",
            name = "Brightness & Contrast",
            category = "Colors",
            description = "Adjust dynamic range and exposure",
            defaultParams = mapOf("Brightness" to 0f, "Contrast" to 1f),
            paramRanges = mapOf("Brightness" to -1f..1f, "Contrast" to 0.1f..3f)
        ),
        EffectDescriptor(
            id = "Invert",
            name = "Invert Colors",
            category = "Colors",
            description = "Invert colors with adjustable intensity",
            defaultParams = mapOf("Intensity" to 1f),
            paramRanges = mapOf("Intensity" to 0f..1f)
        ),
        EffectDescriptor(
            id = "ColorBalance",
            name = "Color Balance",
            category = "Colors",
            description = "Adjust individual RGB color channel levels",
            defaultParams = mapOf("Red" to 1f, "Green" to 1f, "Blue" to 1f),
            paramRanges = mapOf("Red" to 0f..2f, "Green" to 0f..2f, "Blue" to 0f..2f)
        ),
        EffectDescriptor(
            id = "SpectralMap",
            name = "Spectral Map",
            category = "Colors",
            description = "Map image luminance to spectral colors",
            defaultParams = mapOf(
                "phase" to 0f, "repeat" to 1f, "alpha" to 1f, "squeeze" to 0f,
                "saturation" to 0f, "reverse" to 0f, "scaleBrightness" to 0f,
                "Color1" to android.graphics.Color.RED.toFloat(),
                "Color2" to android.graphics.Color.GREEN.toFloat(),
                "Color3" to android.graphics.Color.BLUE.toFloat()
            ),
            paramRanges = mapOf(
                "phase" to -99f..99f, "repeat" to 0.1f..10f, "alpha" to 0f..1f, "squeeze" to 0f..1f,
                "saturation" to -1f..1f, "reverse" to 0f..1f, "scaleBrightness" to 0f..1f
            ),
            colorParams = listOf("Color1", "Color2", "Color3")
        ),
        EffectDescriptor(
            id = "GradientMap",
            name = "Gradient Map",
            category = "Colors",
            description = "Map shadows, midtones, and highlights to a 3-stop gradient",
            defaultParams = mapOf(
                "Mix" to 1f,
                "ShadowColor" to android.graphics.Color.rgb(18, 12, 58).toFloat(),
                "MidColor" to android.graphics.Color.rgb(210, 48, 120).toFloat(),
                "HighlightColor" to android.graphics.Color.rgb(255, 224, 120).toFloat()
            ),
            paramRanges = mapOf("Mix" to 0f..1f),
            colorParams = listOf("ShadowColor", "MidColor", "HighlightColor")
        ),
        EffectDescriptor(
            id = "Duotone",
            name = "Duotone",
            category = "Colors",
            description = "Map shadows and highlights to two customizable colors",
            defaultParams = mapOf(
                "Mix" to 1f,
                "DarkColor" to android.graphics.Color.rgb(16, 24, 68).toFloat(),
                "LightColor" to android.graphics.Color.rgb(255, 190, 85).toFloat()
            ),
            paramRanges = mapOf("Mix" to 0f..1f),
            colorParams = listOf("DarkColor", "LightColor")
        ),

        // 2. Glow
        EffectDescriptor(
            id = "InnerGlow",
            name = "Inner Glow",
            category = "Glow",
            description = "Luminous interior edge glow around alpha contours",
            defaultParams = mapOf(
                "Radius" to 14f,
                "Intensity" to 1f,
                "GlowColor" to android.graphics.Color.rgb(255, 220, 120).toFloat()
            ),
            paramRanges = mapOf("Radius" to 1f..80f, "Intensity" to 0f..3f),
            colorParams = listOf("GlowColor")
        ),
        EffectDescriptor(
            id = "OuterGlow",
            name = "Outer Glow",
            category = "Glow",
            description = "Soft surrounding luminous radiance",
            defaultParams = mapOf("Radius" to 15f, "Intensity" to 1f),
            paramRanges = mapOf("Radius" to 1f..50f, "Intensity" to 0f..3f)
        ),
        EffectDescriptor(
            id = "Bloom",
            name = "Bloom",
            category = "Glow",
            description = "HDR highlight diffusion and light bleeding",
            defaultParams = mapOf("Threshold" to 0.6f, "Intensity" to 1.5f),
            paramRanges = mapOf("Threshold" to 0f..1f, "Intensity" to 0f..4f)
        ),

        // 3. Blur / Sharp
        EffectDescriptor(
            id = "GaussianBlur",
            name = "Gaussian Blur",
            category = "Blur / Sharp",
            description = "High-quality smooth 2D blur",
            defaultParams = mapOf("Radius" to 10f),
            paramRanges = mapOf("Radius" to 0f..50f)
        ),
        EffectDescriptor(
            id = "ZoomBlur",
            name = "Zoom Blur",
            category = "Blur / Sharp",
            description = "Radial center focal zoom blur",
            defaultParams = mapOf("Strength" to 10f),
            paramRanges = mapOf("Strength" to 0f..50f)
        ),

        // 4. Distort / Wave
        EffectDescriptor(
            id = "Wavy",
            name = "Wavy",
            category = "Distort / Wave",
            description = "Sine-wave oscillating coordinate distortion",
            defaultParams = mapOf("Amplitude" to 15f, "Frequency" to 0.04f, "Phase" to 0f),
            paramRanges = mapOf("Amplitude" to 0f..80f, "Frequency" to 0.005f..0.2f, "Phase" to 0f..6.28f)
        ),
        EffectDescriptor(
            id = "Ripple",
            name = "Ripple",
            category = "Distort / Wave",
            description = "Concentric water ripple displacement",
            defaultParams = mapOf("Amplitude" to 20f, "Wavelength" to 30f, "Phase" to 0f),
            paramRanges = mapOf("Amplitude" to 0f..80f, "Wavelength" to 5f..100f, "Phase" to 0f..6.28f)
        ),
        EffectDescriptor(
            id = "Warp",
            name = "Warp",
            category = "Distort / Wave",
            description = "Spherical pincushion and barrel distortion",
            defaultParams = mapOf("Bend" to 0.3f, "Distortion" to 0.5f),
            paramRanges = mapOf("Bend" to -1f..1f, "Distortion" to 0f..2f)
        ),
        EffectDescriptor(
            id = "PinchBulge",
            name = "Pinch / Bulge",
            category = "Distort / Wave",
            description = "Localized radial pinch or bulge distortion",
            defaultParams = mapOf("Strength" to 0.45f, "Radius" to 0.6f, "CenterX" to 0.5f, "CenterY" to 0.5f),
            paramRanges = mapOf("Strength" to -1f..1f, "Radius" to 0.05f..1.5f, "CenterX" to 0f..1f, "CenterY" to 0f..1f)
        ),
        EffectDescriptor(
            id = "Swirl",
            name = "Swirl",
            category = "Distort / Wave",
            description = "Spiral vortex twist distortion around a focal center",
            defaultParams = mapOf("Strength" to 2.5f, "Radius" to 0.7f, "CenterX" to 0.5f, "CenterY" to 0.5f),
            paramRanges = mapOf("Strength" to -12f..12f, "Radius" to 0.05f..1.5f, "CenterX" to 0f..1f, "CenterY" to 0f..1f)
        ),
        EffectDescriptor(
            id = "StretchAxis",
            name = "Stretch Axis",
            category = "Distort / Wave",
            description = "Stretch and squeeze along an axis",
            defaultParams = mapOf("amount" to 0f, "angle" to 0f),
            paramRanges = mapOf("amount" to -0.5f..2f, "angle" to 0f..360f)
        ),
        EffectDescriptor(
            id = "TurbulentDisplace",
            name = "Turbulent Displace",
            category = "Distort / Wave",
            description = "Simulated noise vector displacement",
            defaultParams = mapOf("amount" to 20f, "scale" to 10f),
            paramRanges = mapOf("amount" to 0f..100f, "scale" to 1f..100f)
        ),

        // 5. Move / Shake
        EffectDescriptor(
            id = "CameraShake",
            name = "Camera Shake",
            category = "Move / Shake",
            description = "Dynamic handheld camera vibration",
            defaultParams = mapOf("offsetX" to 0f, "offsetY" to 0f),
            paramRanges = mapOf("offsetX" to -50f..50f, "offsetY" to -50f..50f)
        ),
        EffectDescriptor(
            id = "Oscillate",
            name = "Oscillate",
            category = "Move / Shake",
            description = "Move layer back and forth repeatedly",
            defaultParams = mapOf("Angle" to 45f, "Frequency" to 2f, "Magnitude" to 25f, "WaveType" to 0f),
            paramRanges = mapOf("Angle" to 0f..360f, "Frequency" to 0.1f..10f, "Magnitude" to 0f..200f, "WaveType" to 0f..1f)
        ),
        EffectDescriptor(
            id = "Swing",
            name = "Swing",
            category = "Move / Shake",
            description = "Rotate layer back and forth",
            defaultParams = mapOf("Angle1" to -30f, "Angle2" to 30f, "Frequency" to 2f, "Phase" to 0f, "WaveType" to 0f),
            paramRanges = mapOf("Angle1" to -180f..180f, "Angle2" to -180f..180f, "Frequency" to 0.1f..10f, "Phase" to 0f..1f, "WaveType" to 0f..1f)
        ),
        EffectDescriptor(
            id = "Bounce",
            name = "Bounce",
            category = "Move / Shake",
            description = "Harmonic vertical oscillation",
            defaultParams = mapOf("Height" to 20f, "Phase" to 0f),
            paramRanges = mapOf("Height" to 0f..100f, "Phase" to 0f..6.28f)
        ),
        EffectDescriptor(
            id = "PulseOpacity",
            name = "Pulse Opacity",
            category = "Move / Shake",
            description = "Pulsing alpha transparency",
            defaultParams = mapOf("frequency" to 1f, "depth" to 0.5f),
            paramRanges = mapOf("frequency" to 0.1f..10f, "depth" to 0f..1f)
        ),

        // 6. 3D
        EffectDescriptor(
            id = "Perspective3D",
            name = "Perspective 3D",
            category = "3D",
            description = "Pseudo-3D isometric perspective skew",
            defaultParams = mapOf("tiltX" to 0f, "tiltY" to 0f),
            paramRanges = mapOf("tiltX" to -1f..1f, "tiltY" to -1f..1f)
        ),
        EffectDescriptor(
            id = "Rotate3D",
            name = "Rotate 3D",
            category = "3D",
            description = "Simulated spherical rotational tilt",
            defaultParams = mapOf("AngleX" to 20f, "AngleY" to 20f),
            paramRanges = mapOf("AngleX" to -180f..180f, "AngleY" to -180f..180f)
        ),
        EffectDescriptor(
            id = "Parallax",
            name = "Parallax",
            category = "3D",
            description = "Depth displacement parallax field",
            defaultParams = mapOf("Depth" to 10f),
            paramRanges = mapOf("Depth" to 0f..50f)
        ),

        // 7. Mask / Edges / Transition
        EffectDescriptor(
            id = "EdgeDetect",
            name = "Edge Detect",
            category = "Mask / Edges / Transition",
            description = "Sobel outline high-contrast edge finder",
            defaultParams = mapOf("Sensitivity" to 1.5f),
            paramRanges = mapOf("Sensitivity" to 0.2f..5f)
        ),
        EffectDescriptor(
            id = "WipeTransition",
            name = "Wipe Transition",
            category = "Mask / Edges / Transition",
            description = "Linear directional feathered wipe transition",
            defaultParams = mapOf("Progress" to 0.5f, "Feather" to 0.1f),
            paramRanges = mapOf("Progress" to 0f..1f, "Feather" to 0.01f..0.5f)
        ),
        EffectDescriptor(
            id = "IrisTransition",
            name = "Iris Transition",
            category = "Mask / Edges / Transition",
            description = "Circular spotlight iris reveal",
            defaultParams = mapOf("Progress" to 0.5f, "Feather" to 0.1f),
            paramRanges = mapOf("Progress" to 0f..1f, "Feather" to 0.01f..0.5f)
        ),

        // 8. Keying
        EffectDescriptor(
            id = "ChromaKey",
            name = "Chroma Key",
            category = "Keying",
            description = "Green/blue screen color keying with feathering and spill suppression",
            defaultParams = mapOf(
                "Threshold" to 0.32f,
                "Feather" to 0.12f,
                "SpillSuppression" to 0.5f,
                "Invert" to 0f,
                "KeyColor" to android.graphics.Color.rgb(0, 210, 60).toFloat()
            ),
            paramRanges = mapOf(
                "Threshold" to 0.01f..1f,
                "Feather" to 0f..0.6f,
                "SpillSuppression" to 0f..1f
            ),
            colorParams = listOf("KeyColor"),
            toggleParams = listOf("Invert")
        ),
        EffectDescriptor(
            id = "LumaKey",
            name = "Luma Key",
            category = "Keying",
            description = "Key out bright or dark luminance ranges with soft feathering",
            defaultParams = mapOf(
                "Low" to 0f,
                "High" to 0.35f,
                "Feather" to 0.08f,
                "Invert" to 0f
            ),
            paramRanges = mapOf(
                "Low" to 0f..1f,
                "High" to 0f..1f,
                "Feather" to 0f..0.5f
            ),
            toggleParams = listOf("Invert")
        ),
        EffectDescriptor(
            id = "MatteChoker",
            name = "Matte Choker",
            category = "Keying",
            description = "Shrink or expand alpha matte boundaries to clean keying edges",
            defaultParams = mapOf("Choke" to 0.35f, "Softness" to 0.25f),
            paramRanges = mapOf("Choke" to -1f..1f, "Softness" to 0f..1f)
        ),

        // 9. Background / Noise / Grain
        EffectDescriptor(
            id = "Vignette",
            name = "Vignette",
            category = "Background / Noise / Grain",
            description = "Corner light falloff vignette mask",
            defaultParams = mapOf("Radius" to 0.75f, "Softness" to 0.45f),
            paramRanges = mapOf("Radius" to 0.1f..1.5f, "Softness" to 0.05f..1f)
        ),
        EffectDescriptor(
            id = "FilmGrain",
            name = "Film Grain",
            category = "Background / Noise / Grain",
            description = "Cinematic analog silver halide grain",
            defaultParams = mapOf("Amount" to 0.25f, "Size" to 1.5f),
            paramRanges = mapOf("Amount" to 0f..1f, "Size" to 0.5f..5f)
        ),
        EffectDescriptor(
            id = "StaticNoise",
            name = "Static Noise",
            category = "Background / Noise / Grain",
            description = "TV raster broadcast white noise",
            defaultParams = mapOf("Intensity" to 0.2f),
            paramRanges = mapOf("Intensity" to 0f..1f)
        ),

        // 10. Glitch / Retro / VHS
        EffectDescriptor(
            id = "ChromaticAberration",
            name = "Chromatic Aberration",
            category = "Glitch / Retro / VHS",
            description = "Optical lens spectral color separation",
            defaultParams = mapOf("Offset" to 8f, "Angle" to 0f),
            paramRanges = mapOf("Offset" to 0f..40f, "Angle" to 0f..360f)
        ),
        EffectDescriptor(
            id = "RgbSplit",
            name = "RGB Split",
            category = "Glitch / Retro / VHS",
            description = "Digital signal channel shift glitch",
            defaultParams = mapOf("Distance" to 10f),
            paramRanges = mapOf("Distance" to 0f..50f)
        ),
        EffectDescriptor(
            id = "Scanlines",
            name = "Scanlines",
            category = "Glitch / Retro / VHS",
            description = "CRT monitor cathode ray scanlines",
            defaultParams = mapOf("Count" to 150f, "Opacity" to 0.4f),
            paramRanges = mapOf("Count" to 20f..500f, "Opacity" to 0f..1f)
        ),
        EffectDescriptor(
            id = "VhsTracking",
            name = "VHS Tracking",
            category = "Glitch / Retro / VHS",
            description = "Analog tape tracking distortion and jitter",
            defaultParams = mapOf("Noise" to 0.3f, "Jitter" to 5f),
            paramRanges = mapOf("Noise" to 0f..1f, "Jitter" to 0f..30f)
        )
    )

    data class EffectPresetGroup(
        val id: String,
        val name: String,
        val category: String,
        val description: String,
        val presetIds: List<String>
    )

    private val INTERNAL_DESCRIPTORS = listOf(
        EffectDescriptor(
            id = "DropShadow",
            name = "Drop Shadow",
            category = "Glow",
            description = "Soft directional drop shadow behind layer contours",
            defaultParams = mapOf(
                "offsetX" to 8f,
                "offsetY" to 8f,
                "blur" to 12f,
                "color" to android.graphics.Color.BLACK.toFloat(),
                "opacity" to 0.6f
            ),
            paramRanges = mapOf(
                "offsetX" to -100f..100f,
                "offsetY" to -100f..100f,
                "blur" to 0f..60f,
                "opacity" to 0f..1f
            ),
            colorParams = listOf("color")
        )
    )

    val DESCRIPTORS: List<EffectDescriptor> by lazy {
        CORE_DESCRIPTORS
    }

    private val descriptorMap: Map<String, EffectDescriptor> by lazy {
        (DESCRIPTORS + INTERNAL_DESCRIPTORS).associateBy { it.id }
    }

    private val categoryMap: Map<String, List<EffectDescriptor>> by lazy {
        DESCRIPTORS.groupBy { it.category }
    }

    val PRESET_GROUPS: List<EffectPresetGroup> by lazy { buildPresetGroups() }

    private val groupsByCategory: Map<String, List<EffectPresetGroup>> by lazy {
        PRESET_GROUPS.groupBy { it.category }
    }

    private val groupByPresetId: Map<String, EffectPresetGroup> by lazy {
        val map = HashMap<String, EffectPresetGroup>(DESCRIPTORS.size)
        PRESET_GROUPS.forEach { group ->
            group.presetIds.forEach { presetId -> map[presetId] = group }
        }
        map
    }

    fun getAllCategories(): List<String> {
        return listOf(
            "Colors",
            "Glow",
            "Blur / Sharp",
            "Distort / Wave",
            "Move / Shake",
            "3D",
            "Mask / Edges / Transition",
            "Keying",
            "Background / Noise / Grain",
            "Glitch / Retro / VHS"
        )
    }

    fun getEffectsForCategory(category: String): List<EffectDescriptor> {
        return categoryMap[category] ?: emptyList()
    }

    fun getPresetGroupsForCategory(category: String): List<EffectPresetGroup> {
        return groupsByCategory[category] ?: emptyList()
    }

    fun getPresetGroupForEffect(effectId: String): EffectPresetGroup? {
        return groupByPresetId[effectId]
    }

    fun getDescriptor(type: String): EffectDescriptor? {
        return descriptorMap[type]
    }

    private fun buildPresetGroups(): List<EffectPresetGroup> {
        return DESCRIPTORS.map { desc ->
            EffectPresetGroup(
                id = "fx_${desc.id}",
                name = desc.name,
                category = desc.category,
                description = desc.description,
                presetIds = listOf(desc.id)
            )
        }
    }

    fun getVisualEffect(type: String): VisualEffect? {
        return when (type) {
            "BrightnessContrast" -> BrightnessContrast()
            "Invert" -> Invert()
            "ColorBalance" -> ColorBalance()
            "SpectralMap" -> SpectralMap()
            "GradientMap" -> GradientMap()
            "Duotone" -> Duotone()
            "InnerGlow" -> InnerGlow()
            "OuterGlow" -> OuterGlow()
            "Bloom" -> Bloom()
            "DropShadow" -> DropShadow()
            "GaussianBlur" -> GaussianBlur()
            "ZoomBlur" -> ZoomBlur()
            "Wavy" -> Wavy()
            "Ripple" -> Ripple()
            "Warp" -> Warp()
            "PinchBulge" -> PinchBulge()
            "Swirl" -> Swirl()
            "StretchAxis" -> StretchAxis()
            "TurbulentDisplace" -> TurbulentDisplace()
            "CameraShake" -> CameraShake()
            "Oscillate" -> Oscillate()
            "Swing" -> Swing()
            "Bounce" -> Bounce()
            "PulseOpacity" -> PulseOpacity()
            "Perspective3D" -> Perspective3D()
            "Rotate3D" -> Rotate3D()
            "Parallax" -> Parallax()
            "EdgeDetect" -> EdgeDetect()
            "WipeTransition" -> WipeTransition()
            "IrisTransition" -> IrisTransition()
            "ChromaKey" -> ChromaKey()
            "LumaKey" -> LumaKey()
            "MatteChoker" -> MatteChoker()
            "Vignette" -> Vignette()
            "FilmGrain" -> FilmGrain()
            "StaticNoise" -> StaticNoise()
            "ChromaticAberration" -> ChromaticAberration()
            "RgbSplit" -> RgbSplit()
            "Scanlines" -> Scanlines()
            "VhsTracking" -> VhsTracking()
            else -> null
        }
    }
}
