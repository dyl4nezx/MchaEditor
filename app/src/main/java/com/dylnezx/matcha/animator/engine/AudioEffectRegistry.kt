package com.dylnezx.matcha.animator.engine

import com.dylnezx.matcha.animator.engine.audio.effects.AudioEffectCatalog

object AudioEffectRegistry {
    data class AudioEffectCategory(
        val categoryName: String,
        val effects: List<String>
    )

    data class AudioEffectUiItem(
        val id: String,
        val name: String,
        val category: String,
        val description: String
    )

    data class AudioPresetGroup(
        val id: String,
        val name: String,
        val category: String,
        val description: String,
        val presetIds: List<String>
    )

    private val coreCategories = listOf(
        AudioEffectCategory(
            "Filter & EQ",
            listOf("LowPassFilter", "HighPassFilter", "BandPassFilter", "ParametricEq", "GraphicEq")
        ),
        AudioEffectCategory(
            "Echo & Reverb",
            listOf("Echo", "StereoDelay", "RoomReverb", "HallReverb", "PlateReverb")
        ),
        AudioEffectCategory(
            "Pitch & Voice",
            listOf("PitchShift", "AutoTune", "FormantShift", "Vocoder", "Chipmunk", "DeepVoice", "RobotVoice", "BandVocoder")
        ),
        AudioEffectCategory(
            "Dynamics & Mastering",
            listOf("Gain", "Compressor", "Limiter", "NoiseGate")
        ),
        AudioEffectCategory(
            "Distortion & Saturation",
            listOf("Bitcrush", "Overdrive", "Waveshaper", "RingModulator")
        ),
        AudioEffectCategory(
            "Atmosphere & Space",
            listOf("Telephone", "Underwater")
        ),
        AudioEffectCategory(
            "Misc",
            listOf("TranceGate", "Tremolo", "Flanger", "ChorusFlanger", "Phaser", "Vibrato")
        )
    )

    private val orderedCategoryNames = listOf(
        "Filter & EQ",
        "Echo & Reverb",
        "Modulation & Chorus",
        "Pitch & Voice",
        "Dynamics & Mastering",
        "Distortion & Saturation",
        "Lo-Fi & Vintage",
        "Atmosphere & Space",
        "Misc",
        "Cinematic & Foley FX"
    )

    private val categoriesCache: List<AudioEffectCategory> by lazy {
        val groupedCatalog = AudioEffectCatalog.ALL_EFFECTS.groupBy { it.category }
        val coreByCat = coreCategories.associateBy { it.categoryName }
        orderedCategoryNames.mapNotNull { catName ->
            val coreIds = coreByCat[catName]?.effects ?: emptyList()
            val catalogIds = groupedCatalog[catName]?.map { it.id } ?: emptyList()
            val merged = (coreIds + catalogIds).distinct()
            if (merged.isEmpty()) null else AudioEffectCategory(catName, merged)
        }
    }

    val PRESET_GROUPS: List<AudioPresetGroup> by lazy { buildPresetGroups() }

    private val groupsByCategory: Map<String, List<AudioPresetGroup>> by lazy {
        PRESET_GROUPS.groupBy { it.category }
    }

    private val groupByPresetId: Map<String, AudioPresetGroup> by lazy {
        val map = HashMap<String, AudioPresetGroup>(600)
        PRESET_GROUPS.forEach { group ->
            group.presetIds.forEach { presetId -> map[presetId] = group }
        }
        map
    }

    fun getCategories(): List<AudioEffectCategory> = categoriesCache

    fun getPresetGroupsForCategory(category: String): List<AudioPresetGroup> {
        return groupsByCategory[category] ?: emptyList()
    }

    fun getPresetGroupForEffect(effectId: String): AudioPresetGroup? {
        return groupByPresetId[effectId]
    }

    fun getAllAudioEffects(): List<String> {
        return getCategories().flatMap { it.effects }
    }

    fun getAllAudioEffectItems(): List<AudioEffectUiItem> {
        val items = mutableListOf<AudioEffectUiItem>()
        getCategories().forEach { cat ->
            cat.effects.forEach { id ->
                items.add(
                    AudioEffectUiItem(
                        id = id,
                        name = getDisplayName(id),
                        category = cat.categoryName,
                        description = getDescription(id)
                    )
                )
            }
        }
        return items
    }

    fun getDisplayName(effectType: String): String {
        AudioEffectCatalog.getById(effectType)?.let { return it.name }
        return when (effectType) {
            "LowPassFilter" -> "Low Pass Filter"
            "HighPassFilter" -> "High Pass Filter"
            "BandPassFilter" -> "Band Pass Filter"
            "ParametricEq" -> "Parametric EQ"
            "GraphicEq" -> "Graphic EQ"
            "StereoDelay" -> "Stereo Delay"
            "RoomReverb" -> "Room Reverb"
            "HallReverb" -> "Hall Reverb"
            "PlateReverb" -> "Plate Reverb"
            "PitchShift" -> "Pitch Shift"
            "FormantShift" -> "Formant Shift"
            "AutoTune" -> "Auto Tune"
            "Chipmunk" -> "Chipmunk"
            "DeepVoice" -> "Deep Voice"
            "RobotVoice" -> "Robot Voice"
            "NoiseGate" -> "Noise Gate"
            "RingModulator" -> "Ring Modulator"
            "Vocoder" -> "Vocoder"
            "BandVocoder" -> "Band Vocoder"
            else -> effectType
        }
    }

    fun getDescription(effectType: String): String {
        AudioEffectCatalog.getById(effectType)?.let { return it.description }
        return when (effectType) {
            "LowPassFilter" -> "Attenuate frequencies above cutoff"
            "HighPassFilter" -> "Remove low rumble below cutoff"
            "BandPassFilter" -> "Isolate a frequency band around center"
            "ParametricEq" -> "Boost or cut a targeted frequency with Q"
            "GraphicEq" -> "3-band Low, Mid, and High EQ shaping"
            "Echo" -> "Classic feedback delay line"
            "StereoDelay" -> "BPM-synced stereo ping-pong delay (default 3/4)"
            "RoomReverb" -> "Natural small room ambience"
            "HallReverb" -> "Expansive concert hall space"
            "PlateReverb" -> "Dense studio plate reverb tail"
            "PitchShift" -> "Shift pitch in semitones"
            "FormantShift" -> "Shift vocal resonance formants"
            "AutoTune" -> "Automatic pitch detection & musical scale correction"
            "Chipmunk" -> "High-pitched cartoon voice"
            "DeepVoice" -> "Low cinematic voice shift"
            "RobotVoice" -> "Robotic amplitude/ring modulation"
            "Gain" -> "Master output volume multiplier"
            "Compressor" -> "Dynamic range compression"
            "Limiter" -> "Prevent clipping at peak ceiling"
            "NoiseGate" -> "Mute background noise below threshold"
            "Bitcrush" -> "Reduce bit depth and sample rate"
            "Overdrive" -> "Warm soft-clipped saturation"
            "Waveshaper" -> "Non-linear harmonic waveshaping"
            "RingModulator" -> "Metallic carrier frequency modulation"
            "Telephone" -> "Narrow landline telephone bandwidth"
            "Underwater" -> "Submerged low-pass resonance"
            "Vocoder", "BandVocoder" -> "16-band channel vocoder (Oscillator 4-wave synth or Audio Layer carrier)"
            else -> "Audio DSP processor"
        }
    }

    fun getDefaultParamsForEffect(effectType: String): Map<String, Float> {
        AudioEffectCatalog.getById(effectType)?.let { return it.defaultParams }
        return when (effectType) {
            "Gain" -> mapOf("Volume" to 1f)
            "LowPassFilter" -> mapOf("Cutoff" to 1000f, "Resonance" to 1f)
            "HighPassFilter" -> mapOf("Cutoff" to 500f, "Resonance" to 1f)
            "BandPassFilter" -> mapOf("Center" to 1000f, "Bandwidth" to 200f)
            "Echo" -> mapOf("Delay" to 0.3f, "Feedback" to 0.4f, "Mix" to 0.5f)
            "StereoDelay" -> mapOf("Timing" to 0.75f, "Feedback" to 0.45f, "Spread" to 0.65f, "Mix" to 0.45f)
            "RoomReverb", "HallReverb", "PlateReverb" -> mapOf("Decay" to 0.5f, "Damping" to 0.3f, "Mix" to 0.4f)
            "PitchShift" -> mapOf("Semitones" to 0f)
            "FormantShift" -> mapOf("Shift" to 0f)
            "Bitcrush" -> mapOf("Bits" to 8f, "Downsample" to 4f)
            "Overdrive" -> mapOf("Drive" to 0.5f, "Tone" to 0.5f)
            "RobotVoice" -> mapOf("ModFreq" to 50f, "Depth" to 0.8f)
            "Chipmunk" -> mapOf("Pitch" to 1.5f)
            "DeepVoice" -> mapOf("Pitch" to 0.7f)
            "Telephone" -> mapOf("LowCut" to 300f, "HighCut" to 3000f)
            "Underwater" -> mapOf("LowCut" to 100f, "HighCut" to 800f, "Resonance" to 2f)
            "ParametricEq" -> mapOf("Frequency" to 1000f, "Gain" to 6f, "Q" to 1f)
            "GraphicEq" -> mapOf("Low" to 0f, "Mid" to 0f, "High" to 0f)
            "AutoTune" -> mapOf(
                "RetuneSpeed" to 0.85f,
                "Key" to 0f,
                "Scale" to 0f,
                "Correction" to 1.0f,
                "Humanize" to 0.15f,
                "Mix" to 1.0f,
                "PitchMethod" to 0f
            )
            "RingModulator" -> mapOf("CarrierFreq" to 440f, "Mix" to 0.7f)
            "Compressor" -> mapOf("Threshold" to -12f, "Ratio" to 4f)
            "Limiter" -> mapOf("Ceiling" to 0.95f)
            "NoiseGate" -> mapOf("Threshold" to -40f)
            "Vocoder", "BandVocoder" -> mapOf(
                "CarrierMode" to 0f,
                "Waveform" to 0f,
                "Octave" to 3f,
                "Note" to 0f,
                "Bandwidth" to 1.0f,
                "Formant" to 0f,
                "PitchShift" to 0f,
                "UnisonShift" to 12f,
                "Mix" to 1.0f
            )
            else -> mapOf("Amount" to 0.5f)
        }
    }

    fun getParamRange(effectType: String, paramName: String): ClosedFloatingPointRange<Float> {
        AudioEffectCatalog.getById(effectType)?.paramRanges?.get(paramName)?.let { return it }
        return when (paramName) {
            "Volume", "Mix", "Feedback", "Damping", "Drive", "Tone", "Depth", "Amount", "Ceiling", "Intensity", "Speed", "RetuneSpeed", "Correction", "Humanize", "CarrierMode", "Spread", "Bypass", "PitchMethod" -> 0f..1f
            "Timing" -> 0.0625f..2.0f
            "Decay" -> 0.05f..0.98f
            "Cutoff", "Center", "LowCut", "HighCut", "Frequency" -> 20f..20000f
            "Bandwidth" -> if (effectType == "Vocoder" || effectType == "BandVocoder") 0.2f..3.0f else 50f..4000f
            "Waveform", "Scale" -> 0f..3f
            "Octave" -> 1f..6f
            "Note", "Key" -> 0f..11f
            "Formant" -> -12f..12f
            "PitchShift", "Semitones", "Shift" -> -24f..24f
            "UnisonShift" -> 0f..100f
            "Delay" -> 0.01f..2f
            "Pitch" -> 0.2f..3f
            "Bits" -> 2f..16f
            "Downsample" -> 1f..32f
            "ModFreq", "CarrierFreq" -> 1f..1500f
            "Rate" -> 0.1f..30f
            "Threshold", "Low", "Mid", "High", "Gain" -> -40f..20f
            "Q", "Resonance", "Ratio" -> 0.5f..20f
            else -> 0f..10f
        }
    }

    fun getMasterPresets(effectType: String): List<String> {
        return listOf(effectType)
    }

    private fun buildPresetGroups(): List<AudioPresetGroup> {
        val result = ArrayList<AudioPresetGroup>()
        getCategories().forEach { cat ->
            cat.effects.forEach { id ->
                result.add(
                    AudioPresetGroup(
                        id = "aud_fx_$id",
                        name = getDisplayName(id),
                        category = cat.categoryName,
                        description = getDescription(id),
                        presetIds = listOf(id)
                    )
                )
            }
        }
        return result
    }
}
