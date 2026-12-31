package com.dylnezx.matcha.animator.engine.audio.effects

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

data class AudioEffectSpec(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val defaultParams: Map<String, Float>,
    val paramRanges: Map<String, ClosedFloatingPointRange<Float>>,
    val recipe: AudioDspRecipe
)

enum class FilterMode { NONE, LOW_PASS, HIGH_PASS, BAND_PASS, NOTCH, LOW_SHELF, HIGH_SHELF, PEAK }
enum class ModMode { NONE, CHORUS, FLANGER, PHASER, TREMOLO, VIBRATO, RING_MOD, FM_MOD, STUTTER_GATE }
enum class DistortMode { NONE, TUBE, HARD_CLIP, WAVEFOLD, BITCRUSH, VINYL_CRACKLE }

data class AudioDspRecipe(
    val filterMode: FilterMode = FilterMode.NONE,
    val cutoffHz: Float = 1000f,
    val q: Float = 0.707f,
    val eqGainDb: Float = 0f,
    val secondFilterMode: FilterMode = FilterMode.NONE,
    val secondCutoffHz: Float = 4000f,
    val secondQ: Float = 0.707f,
    val secondEqGainDb: Float = 0f,
    val distortMode: DistortMode = DistortMode.NONE,
    val drive: Float = 0f,
    val crushBits: Int = 16,
    val downsampleFactor: Int = 1,
    val modMode: ModMode = ModMode.NONE,
    val modRateHz: Float = 2f,
    val modDepth: Float = 0f,
    val carrierFreqHz: Float = 220f,
    val delayMs: Float = 0f,
    val delayFeedback: Float = 0f,
    val delayMix: Float = 0f,
    val reverbDecay: Float = 0f,
    val reverbDamping: Float = 0.3f,
    val reverbMix: Float = 0f,
    val pitchRatio: Float = 1f,
    val compThresholdDb: Float = 0f,
    val compRatio: Float = 1f,
    val gateThresholdDb: Float = -100f,
    val outputGain: Float = 1f,
    val defaultMix: Float = 1f
)

object AudioEffectCatalog {

    private fun fx(
        id: String,
        name: String,
        category: String,
        description: String,
        defaultParams: Map<String, Float>,
        paramRanges: Map<String, ClosedFloatingPointRange<Float>>,
        recipe: AudioDspRecipe
    ) = AudioEffectSpec(id, name, category, description, defaultParams, paramRanges, recipe)

    private fun mixParams(
        primaryKey: String = "Intensity",
        primaryDefault: Float = 0.7f,
        primaryRange: ClosedFloatingPointRange<Float> = 0f..1f,
        extraKey: String? = null,
        extraDefault: Float = 0.5f,
        extraRange: ClosedFloatingPointRange<Float> = 0f..1f
    ): Pair<Map<String, Float>, Map<String, ClosedFloatingPointRange<Float>>> {
        val defaults = linkedMapOf(primaryKey to primaryDefault)
        val ranges = linkedMapOf(primaryKey to primaryRange)
        if (extraKey != null) {
            defaults[extraKey] = extraDefault
            ranges[extraKey] = extraRange
        }
        return defaults to ranges
    }

    val ALL_EFFECTS: List<AudioEffectSpec> by lazy { buildAll500Effects() }
    private val BY_ID: Map<String, AudioEffectSpec> by lazy { ALL_EFFECTS.associateBy { it.id } }

    fun getById(id: String): AudioEffectSpec? = BY_ID[id]

    fun apply(effectId: String, buffer: ShortArray, params: Map<String, Float>, sampleRate: Float): Boolean {
        val spec = BY_ID[effectId] ?: return false
        if (buffer.isEmpty()) return true
        executeRecipe(spec.recipe, buffer, params, sampleRate)
        return true
    }

    private fun buildAll500Effects(): List<AudioEffectSpec> {
        val list = ArrayList<AudioEffectSpec>(500)

        // ------------------------------------------------------------
        // 1. FILTER & EQ (60 effects)
        // ------------------------------------------------------------
        val filterEqSpecs = listOf(
            Triple("LP_WarmRollOff6k", "Warm Roll-Off 6kHz", Triple(FilterMode.LOW_PASS, 6000f, 0.7f)),
            Triple("LP_TapeCut4k5", "Tape Cut 4.5kHz", Triple(FilterMode.LOW_PASS, 4500f, 0.8f)),
            Triple("LP_MuffledWall900", "Muffled Wall 900Hz", Triple(FilterMode.LOW_PASS, 900f, 0.7f)),
            Triple("LP_LoFiDark1k8", "Lo-Fi Dark 1.8kHz", Triple(FilterMode.LOW_PASS, 1800f, 0.9f)),
            Triple("LP_SubwooferOnly120", "Subwoofer Only 120Hz", Triple(FilterMode.LOW_PASS, 120f, 1.0f)),
            Triple("LP_DeepClubBass180", "Deep Club Bass 180Hz", Triple(FilterMode.LOW_PASS, 180f, 1.2f)),
            Triple("LP_SilkTrebleCut9k", "Silk Treble Cut 9kHz", Triple(FilterMode.LOW_PASS, 9000f, 0.6f)),
            Triple("LP_RadioDark2k5", "Radio Dark 2.5kHz", Triple(FilterMode.LOW_PASS, 2500f, 0.85f)),
            Triple("LP_BoxedSpeaker1k2", "Boxed Speaker 1.2kHz", Triple(FilterMode.LOW_PASS, 1200f, 1.1f)),
            Triple("LP_ResAcid600", "Resonant Acid LP 600Hz", Triple(FilterMode.LOW_PASS, 600f, 4.2f)),
            Triple("LP_ResAcid1k2", "Resonant Acid LP 1.2kHz", Triple(FilterMode.LOW_PASS, 1200f, 3.8f)),
            Triple("LP_SynthSweep2k2", "Synth Sweep LP 2.2kHz", Triple(FilterMode.LOW_PASS, 2200f, 3.0f)),
            Triple("HP_RumbleCut60", "Rumble Cut 60Hz", Triple(FilterMode.HIGH_PASS, 60f, 0.7f)),
            Triple("HP_VocalClean100", "Vocal Clean HP 100Hz", Triple(FilterMode.HIGH_PASS, 100f, 0.75f)),
            Triple("HP_Crisp180", "Crisp HP 180Hz", Triple(FilterMode.HIGH_PASS, 180f, 0.8f)),
            Triple("HP_ThinTinny450", "Thin Tinny 450Hz", Triple(FilterMode.HIGH_PASS, 450f, 1.0f)),
            Triple("HP_Megaphone600", "Megaphone HP 600Hz", Triple(FilterMode.HIGH_PASS, 600f, 1.2f)),
            Triple("HP_AiryWhisper900", "Airy Whisper HP 900Hz", Triple(FilterMode.HIGH_PASS, 900f, 0.9f)),
            Triple("HP_SizzleHighs3k", "Sizzle Highs Only 3kHz", Triple(FilterMode.HIGH_PASS, 3000f, 0.8f)),
            Triple("HP_HiHatFocus5k", "Hi-Hat Focus 5kHz", Triple(FilterMode.HIGH_PASS, 5000f, 0.9f)),
            Triple("HP_SubRemoval80", "Sub Removal 80Hz", Triple(FilterMode.HIGH_PASS, 80f, 0.7f)),
            Triple("HP_TightBassCut140", "Tight Bass Cut 140Hz", Triple(FilterMode.HIGH_PASS, 140f, 0.85f)),
            Triple("HP_AmRadioLow380", "AM Radio LowCut 380Hz", Triple(FilterMode.HIGH_PASS, 380f, 0.9f)),
            Triple("HP_Resonant400", "Resonant HP 400Hz", Triple(FilterMode.HIGH_PASS, 400f, 3.5f)),
            Triple("BP_WalkieTalkie", "Walkie Talkie Band", Triple(FilterMode.BAND_PASS, 1450f, 2.1f)),
            Triple("BP_CbRadio", "CB Radio Band", Triple(FilterMode.BAND_PASS, 1250f, 2.4f)),
            Triple("BP_PoliceScanner", "Police Scanner", Triple(FilterMode.BAND_PASS, 1650f, 2.8f)),
            Triple("BP_AviationHeadset", "Aviation Headset", Triple(FilterMode.BAND_PASS, 1800f, 1.9f)),
            Triple("BP_IntercomSpeaker", "Intercom Speaker", Triple(FilterMode.BAND_PASS, 1100f, 2.0f)),
            Triple("BP_OldTvTube", "Old TV Tube", Triple(FilterMode.BAND_PASS, 1300f, 1.4f)),
            Triple("BP_MegaphoneHorn", "Megaphone Horn", Triple(FilterMode.BAND_PASS, 1900f, 2.6f)),
            Triple("BP_BullhornCrowd", "Bullhorn Crowd", Triple(FilterMode.BAND_PASS, 2100f, 3.0f)),
            Triple("BP_LoFiPhoneLine", "Lo-Fi Phone Line", Triple(FilterMode.BAND_PASS, 1000f, 1.8f)),
            Triple("BP_NasalMid", "Nasal Mid Band", Triple(FilterMode.BAND_PASS, 900f, 2.5f)),
            Triple("BP_WarmMidFocus", "Warm Mid Focus", Triple(FilterMode.BAND_PASS, 650f, 1.5f)),
            Triple("BP_VocalPresence", "Vocal Presence Band", Triple(FilterMode.BAND_PASS, 2600f, 1.7f)),
            Triple("EQ_SubBassBoost6", "Sub Bass +6dB", Triple(FilterMode.LOW_SHELF, 90f, 6f)),
            Triple("EQ_SubBassBoost10", "Sub Bass +10dB", Triple(FilterMode.LOW_SHELF, 85f, 10f)),
            Triple("EQ_PunchyKick90", "Punchy Kick 90Hz", Triple(FilterMode.PEAK, 90f, 7f)),
            Triple("EQ_WarmLowShelf", "Warm Low Shelf", Triple(FilterMode.LOW_SHELF, 180f, 4.5f)),
            Triple("EQ_MudCut250", "Mud Cut 250Hz", Triple(FilterMode.PEAK, 250f, -6f)),
            Triple("EQ_BoxinessCut400", "Boxiness Cut 400Hz", Triple(FilterMode.PEAK, 400f, -5.5f)),
            Triple("EQ_VocalPresence4", "Vocal Presence +4dB", Triple(FilterMode.PEAK, 3200f, 4f)),
            Triple("EQ_CrispAir6", "Crisp Air +6dB", Triple(FilterMode.HIGH_SHELF, 8500f, 6f)),
            Triple("EQ_SparkleHighs9", "Sparkle Highs +9dB", Triple(FilterMode.HIGH_SHELF, 10500f, 9f)),
            Triple("EQ_DeHarsh3k5", "De-Harsh 3.5kHz", Triple(FilterMode.PEAK, 3500f, -6f)),
            Triple("EQ_WarmTiltDown", "Warm Tilt -3dB", Triple(FilterMode.HIGH_SHELF, 2200f, -4f)),
            Triple("EQ_BrightTiltUp", "Bright Tilt +3dB", Triple(FilterMode.HIGH_SHELF, 2200f, 4f)),
            Triple("NT_Hum50Hz", "50Hz Mains Hum Notch", Triple(FilterMode.NOTCH, 50f, 8f)),
            Triple("NT_Hum60Hz", "60Hz Hum Notch", Triple(FilterMode.NOTCH, 60f, 8f)),
            Triple("NT_Buzz120Hz", "120Hz Buzz Notch", Triple(FilterMode.NOTCH, 120f, 7f)),
            Triple("NT_Whistle1k", "1kHz Whistle Notch", Triple(FilterMode.NOTCH, 1000f, 6f)),
            Triple("NT_EarFatigue2k5", "2.5kHz Fatigue Cut", Triple(FilterMode.PEAK, 2500f, -7f)),
            Triple("NT_Sibilance4k", "4kHz Sibilance Soften", Triple(FilterMode.PEAK, 4000f, -5f)),
            Triple("NT_DeEsser6k", "6kHz De-Esser Cut", Triple(FilterMode.PEAK, 6000f, -8f)),
            Triple("EQ_BoomBoost100", "100Hz Boom Boost", Triple(FilterMode.PEAK, 100f, 8f)),
            Triple("EQ_NasalScoop800", "800Hz Nasal Scoop", Triple(FilterMode.PEAK, 800f, -6f)),
            Triple("EQ_BiteBoost1k5", "1.5kHz Bite Boost", Triple(FilterMode.PEAK, 1500f, 5.5f)),
            Triple("EQ_ClarityPeak3k", "3kHz Clarity Peak", Triple(FilterMode.PEAK, 3000f, 5f)),
            Triple("EQ_Brilliance8k", "8kHz Brilliance Peak", Triple(FilterMode.PEAK, 8000f, 6.5f))
        )
        filterEqSpecs.forEach { (id, name, cfg) ->
            val mode = cfg.first
            val freq = cfg.second
            val third = cfg.third
            val isGain = mode == FilterMode.LOW_SHELF || mode == FilterMode.HIGH_SHELF || mode == FilterMode.PEAK
            val (defs, rngs) = if (isGain) {
                mixParams("Gain", third, -15f..15f, "Cutoff", freq, 40f..16000f)
            } else {
                mixParams("Cutoff", freq, 40f..16000f, "Mix", 1f, 0f..1f)
            }
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Filter & EQ",
                    description = "Precision ${mode.name.lowercase().replace('_', ' ')} tone shaping around ${freq.toInt()}Hz",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = AudioDspRecipe(
                        filterMode = mode,
                        cutoffHz = freq,
                        q = if (isGain) 1.2f else third,
                        eqGainDb = if (isGain) third else 0f
                    )
                )
            )
        }

        // ------------------------------------------------------------
        // 2. ECHO & REVERB (55 effects)
        // ------------------------------------------------------------
        val echoPresets = listOf(
            Triple("EC_Slapback65", "Slapback 65ms", Triple(65f, 0.18f, 0.45f)),
            Triple("EC_RockabillySlap95", "Rockabilly Slap 95ms", Triple(95f, 0.25f, 0.50f)),
            Triple("EC_DoublerShort35", "Doubler Short 35ms", Triple(35f, 0.12f, 0.42f)),
            Triple("EC_Tight16th", "Tight 1/16 Echo", Triple(125f, 0.35f, 0.45f)),
            Triple("EC_EighthNote", "Eighth Note Echo", Triple(250f, 0.42f, 0.48f)),
            Triple("EC_DottedEighth", "Dotted Eighth Echo", Triple(375f, 0.50f, 0.52f)),
            Triple("EC_QuarterNote", "Quarter Note Echo", Triple(500f, 0.48f, 0.50f)),
            Triple("EC_HalfNote", "Half Note Echo", Triple(750f, 0.55f, 0.50f)),
            Triple("EC_LongCanyon", "Long Canyon Echo", Triple(900f, 0.65f, 0.58f)),
            Triple("EC_DarkTape", "Dark Tape Echo", Triple(320f, 0.52f, 0.50f)),
            Triple("EC_BrightDigital", "Bright Digital Echo", Triple(280f, 0.45f, 0.48f)),
            Triple("EC_DubReggae", "Dub Reggae Delay", Triple(420f, 0.72f, 0.60f)),
            Triple("EC_PingPongWide", "Ping-Pong Wide Delay", Triple(340f, 0.55f, 0.54f)),
            Triple("EC_MultiTapBounce", "Multi-Tap Bounce", Triple(210f, 0.60f, 0.50f)),
            Triple("EC_SubtleAmbience", "Subtle Ambience Delay", Triple(45f, 0.20f, 0.30f)),
            Triple("EC_InfiniteTrail", "Infinite Feedback Trail", Triple(400f, 0.82f, 0.62f)),
            Triple("EC_LoFiDusty", "Lo-Fi Dusty Delay", Triple(310f, 0.50f, 0.48f)),
            Triple("EC_SpaceStation", "Space Station Delay", Triple(560f, 0.70f, 0.56f))
        )
        echoPresets.forEach { (id, name, cfg) ->
            val (defs, rngs) = mixParams("Feedback", cfg.second, 0f..0.9f, "Mix", cfg.third, 0f..1f)
            val isDark = id.contains("Dark") || id.contains("LoFi") || id.contains("Dub")
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Echo & Reverb",
                    description = "Timed delay (${cfg.first.toInt()}ms) with regenerative feedback",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = AudioDspRecipe(
                        filterMode = if (isDark) FilterMode.LOW_PASS else FilterMode.NONE,
                        cutoffHz = if (isDark) 2400f else 12000f,
                        delayMs = cfg.first,
                        delayFeedback = cfg.second,
                        delayMix = cfg.third
                    )
                )
            )
        }
        val reverbNames = listOf(
            "Vocal Booth" to Triple(0.22f, 0.65f, 0.28f),
            "Tight Closet" to Triple(0.18f, 0.75f, 0.32f),
            "Tiled Bathroom" to Triple(0.45f, 0.18f, 0.45f),
            "Small Studio Room" to Triple(0.32f, 0.48f, 0.30f),
            "Wood Living Room" to Triple(0.38f, 0.55f, 0.34f),
            "Drum Room Punch" to Triple(0.48f, 0.35f, 0.42f),
            "Jazz Club Room" to Triple(0.52f, 0.50f, 0.38f),
            "Medium Stage" to Triple(0.58f, 0.40f, 0.40f),
            "Acoustic Chamber" to Triple(0.62f, 0.30f, 0.46f),
            "Concert Hall Warm" to Triple(0.74f, 0.45f, 0.48f),
            "Symphony Hall Grand" to Triple(0.80f, 0.38f, 0.52f),
            "Stone Cathedral" to Triple(0.88f, 0.22f, 0.58f),
            "Gothic Abbey" to Triple(0.90f, 0.28f, 0.60f),
            "Empty Warehouse" to Triple(0.76f, 0.25f, 0.50f),
            "Concrete Garage" to Triple(0.64f, 0.20f, 0.48f),
            "Gold Plate Bright" to Triple(0.66f, 0.12f, 0.46f),
            "Vintage Steel Plate" to Triple(0.70f, 0.20f, 0.48f),
            "Dark Smooth Plate" to Triple(0.68f, 0.65f, 0.44f),
            "Spring Tank Surf" to Triple(0.56f, 0.32f, 0.52f),
            "Long Spring Splash" to Triple(0.75f, 0.26f, 0.55f),
            "Ambient Cloud" to Triple(0.89f, 0.42f, 0.62f),
            "Dreamscape Bloom" to Triple(0.92f, 0.48f, 0.66f),
            "80s Gated Snare" to Triple(0.58f, 0.25f, 0.50f),
            "Tight Gated Room" to Triple(0.40f, 0.35f, 0.45f),
            "Shimmer Pad Tail" to Triple(0.91f, 0.15f, 0.60f),
            "Frozen Ice Cave" to Triple(0.87f, 0.10f, 0.56f),
            "Ethereal Wash" to Triple(0.93f, 0.50f, 0.65f),
            "Subtle Air Room" to Triple(0.26f, 0.40f, 0.22f),
            "Deep Cavern Echo" to Triple(0.86f, 0.36f, 0.58f),
            "Underground Subway" to Triple(0.72f, 0.28f, 0.50f),
            "Gymnasium Bleachers" to Triple(0.79f, 0.24f, 0.52f),
            "Arena Stadium" to Triple(0.85f, 0.32f, 0.54f),
            "Chapel Choir" to Triple(0.81f, 0.30f, 0.50f),
            "Warm Lounge" to Triple(0.46f, 0.60f, 0.35f),
            "Glass Conservatory" to Triple(0.60f, 0.14f, 0.44f),
            "Midnight Alley" to Triple(0.65f, 0.40f, 0.46f),
            "Cosmic Void Tail" to Triple(0.94f, 0.35f, 0.68f)
        )
        reverbNames.forEachIndexed { idx, (name, cfg) ->
            val id = "RV_${name.replace(" ", "").replace("-", "")}_$idx"
            val (defs, rngs) = mixParams("Decay", cfg.first, 0.05f..0.96f, "Mix", cfg.third, 0f..1f)
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Echo & Reverb",
                    description = "Schroeder multi-comb spatial reverb acoustic model",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = AudioDspRecipe(
                        reverbDecay = cfg.first,
                        reverbDamping = cfg.second,
                        reverbMix = cfg.third,
                        delayMs = if (idx > 25) 110f else 0f,
                        delayFeedback = if (idx > 25) 0.3f else 0f,
                        delayMix = if (idx > 25) 0.2f else 0f
                    )
                )
            )
        }

        // ------------------------------------------------------------
        // 3. MODULATION & CHORUS (55 effects)
        // ------------------------------------------------------------
        val modPresets = listOf(
            "Classic Analog Chorus" to Triple(ModMode.CHORUS, 1.1f, 0.55f),
            "Lush Stereo Chorus" to Triple(ModMode.CHORUS, 0.7f, 0.72f),
            "Dimension Wide Chorus" to Triple(ModMode.CHORUS, 0.45f, 0.65f),
            "80s Synth Chorus" to Triple(ModMode.CHORUS, 1.6f, 0.75f),
            "Thick Detune Ensemble" to Triple(ModMode.CHORUS, 2.2f, 0.80f),
            "Subtle Vocal Doubler" to Triple(ModMode.CHORUS, 0.5f, 0.35f),
            "Shimmering Strings" to Triple(ModMode.CHORUS, 1.3f, 0.68f),
            "Deep Water Chorus" to Triple(ModMode.CHORUS, 0.8f, 0.85f),
            "Fast Vibrato Chorus" to Triple(ModMode.CHORUS, 4.5f, 0.60f),
            "Warm Tape Chorus" to Triple(ModMode.CHORUS, 0.9f, 0.50f),
            "Juno Style Chorus" to Triple(ModMode.CHORUS, 0.6f, 0.70f),
            "Dream Pop Chorus" to Triple(ModMode.CHORUS, 1.4f, 0.78f),
            "Acoustic Shine Chorus" to Triple(ModMode.CHORUS, 1.0f, 0.42f),
            "Bass Tight Chorus" to Triple(ModMode.CHORUS, 0.85f, 0.40f),
            "Tri-Chorus Studio" to Triple(ModMode.CHORUS, 1.8f, 0.74f),
            "Rotary Speaker Slow" to Triple(ModMode.CHORUS, 0.9f, 0.62f),
            "Rotary Speaker Fast" to Triple(ModMode.CHORUS, 6.2f, 0.68f),
            "Ring Mod Bell 220Hz" to Triple(ModMode.RING_MOD, 220f, 0.70f),
            "Ring Mod Metallic 440Hz" to Triple(ModMode.RING_MOD, 440f, 0.75f),
            "Ring Mod Alien 880Hz" to Triple(ModMode.RING_MOD, 880f, 0.80f),
            "Ring Mod Sub 65Hz" to Triple(ModMode.RING_MOD, 65f, 0.72f),
            "Dalek Voice Mod 32Hz" to Triple(ModMode.RING_MOD, 32f, 0.85f),
            "FM Crystal Chime" to Triple(ModMode.FM_MOD, 330f, 0.65f),
            "FM Metallic Buzz" to Triple(ModMode.FM_MOD, 140f, 0.75f),
            "Cybernetic Ring 110Hz" to Triple(ModMode.RING_MOD, 110f, 0.78f),
            "Sci-Fi Beacon Mod" to Triple(ModMode.FM_MOD, 520f, 0.70f)
        )
        modPresets.forEachIndexed { idx, (name, cfg) ->
            val id = "MOD_${name.replace(" ", "").replace("-", "")}_$idx"
            val isCarrier = cfg.first == ModMode.RING_MOD || cfg.first == ModMode.FM_MOD
            val (defs, rngs) = if (isCarrier) {
                mixParams("Mix", cfg.third, 0f..1f, "Rate", cfg.second, 20f..1500f)
            } else {
                mixParams("Depth", cfg.third, 0f..1f, "Rate", cfg.second, 0.1f..20f)
            }
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Modulation & Chorus",
                    description = "LFO time/amplitude modulation (${cfg.first.name.lowercase().replace('_', ' ')})",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = AudioDspRecipe(
                        modMode = cfg.first,
                        modRateHz = if (isCarrier) 3f else cfg.second,
                        carrierFreqHz = if (isCarrier) cfg.second else 220f,
                        modDepth = cfg.third
                    )
                )
            )
        }

        // ------------------------------------------------------------
        // 4. PITCH & VOICE (50 effects)
        // ------------------------------------------------------------
        val pitchVoiceList = listOf(
            "Octave Up +12st" to AudioDspRecipe(pitchRatio = 2.0f),
            "Octave Down -12st" to AudioDspRecipe(pitchRatio = 0.5f),
            "Fifth Up +7st" to AudioDspRecipe(pitchRatio = 1.498f),
            "Fourth Up +5st" to AudioDspRecipe(pitchRatio = 1.335f),
            "Minor Third +3st" to AudioDspRecipe(pitchRatio = 1.189f),
            "Major Third +4st" to AudioDspRecipe(pitchRatio = 1.260f),
            "Detune Thick +15c" to AudioDspRecipe(pitchRatio = 1.009f, modMode = ModMode.CHORUS, modRateHz = 1.2f, modDepth = 0.45f),
            "Slowed Down -2st" to AudioDspRecipe(pitchRatio = 0.891f),
            "Slowed + Reverb -3st" to AudioDspRecipe(pitchRatio = 0.841f, reverbDecay = 0.78f, reverbMix = 0.52f),
            "Nightcore +4st" to AudioDspRecipe(pitchRatio = 1.260f, filterMode = FilterMode.HIGH_SHELF, cutoffHz = 5000f, eqGainDb = 3f),
            "Helium High +9st" to AudioDspRecipe(pitchRatio = 1.682f),
            "Squeaky Pixie +10st" to AudioDspRecipe(pitchRatio = 1.782f, filterMode = FilterMode.HIGH_PASS, cutoffHz = 220f),
            "Giant Titan -7st" to AudioDspRecipe(pitchRatio = 0.667f, filterMode = FilterMode.LOW_SHELF, cutoffHz = 160f, eqGainDb = 5f),
            "Demon Lord -10st" to AudioDspRecipe(pitchRatio = 0.561f, distortMode = DistortMode.TUBE, drive = 0.45f, reverbDecay = 0.65f, reverbMix = 0.38f),
            "Sub Monster -14st" to AudioDspRecipe(pitchRatio = 0.445f, filterMode = FilterMode.LOW_PASS, cutoffHz = 1800f),
            "Male to Female Bright" to AudioDspRecipe(pitchRatio = 1.28f, filterMode = FilterMode.PEAK, cutoffHz = 2800f, eqGainDb = 4f),
            "Female to Male Deep" to AudioDspRecipe(pitchRatio = 0.78f, filterMode = FilterMode.LOW_SHELF, cutoffHz = 200f, eqGainDb = 4f),
            "Child Voice Formant" to AudioDspRecipe(pitchRatio = 1.38f, filterMode = FilterMode.PEAK, cutoffHz = 3200f, eqGainDb = 3f),
            "Old Man Raspy" to AudioDspRecipe(pitchRatio = 0.90f, distortMode = DistortMode.TUBE, drive = 0.30f, filterMode = FilterMode.BAND_PASS, cutoffHz = 1400f, q = 1.2f),
            "Cartoon Villain" to AudioDspRecipe(pitchRatio = 0.82f, filterMode = FilterMode.PEAK, cutoffHz = 1700f, eqGainDb = 6f),
            "Tiny Elf" to AudioDspRecipe(pitchRatio = 1.55f, filterMode = FilterMode.HIGH_PASS, cutoffHz = 260f),
            "Ogre Growl" to AudioDspRecipe(pitchRatio = 0.62f, distortMode = DistortMode.TUBE, drive = 0.55f),
            "Whisper Airy Voice" to AudioDspRecipe(filterMode = FilterMode.HIGH_PASS, cutoffHz = 950f, secondFilterMode = FilterMode.HIGH_SHELF, secondCutoffHz = 5000f, secondEqGainDb = 6f),
            "Megaphone Commander" to AudioDspRecipe(filterMode = FilterMode.BAND_PASS, cutoffHz = 1700f, q = 2.2f, distortMode = DistortMode.HARD_CLIP, drive = 0.45f),
            "Darth Mask Filter" to AudioDspRecipe(pitchRatio = 0.72f, filterMode = FilterMode.LOW_PASS, cutoffHz = 1600f, modMode = ModMode.RING_MOD, carrierFreqHz = 28f, modDepth = 0.25f),
            "Cyborg Android" to AudioDspRecipe(modMode = ModMode.RING_MOD, carrierFreqHz = 75f, modDepth = 0.55f, delayMs = 18f, delayFeedback = 0.65f, delayMix = 0.5f),
            "Synthetic Vocoder" to AudioDspRecipe(modMode = ModMode.FM_MOD, carrierFreqHz = 130f, modDepth = 0.68f, filterMode = FilterMode.BAND_PASS, cutoffHz = 1500f, q = 1.5f),
            "Choir Harmonizer" to AudioDspRecipe(modMode = ModMode.CHORUS, modRateHz = 1.4f, modDepth = 0.70f, reverbDecay = 0.72f, reverbMix = 0.48f),
            "Double Track Tight" to AudioDspRecipe(delayMs = 24f, delayFeedback = 0.1f, delayMix = 0.45f, modMode = ModMode.CHORUS, modRateHz = 0.8f, modDepth = 0.3f),
            "Thick Stack Vocal" to AudioDspRecipe(modMode = ModMode.CHORUS, modRateHz = 1.8f, modDepth = 0.58f, compThresholdDb = -16f, compRatio = 4f),
            "Auto-Tune Hard Pop" to AudioDspRecipe(filterMode = FilterMode.PEAK, cutoffHz = 3500f, eqGainDb = 5f, modMode = ModMode.VIBRATO, modRateHz = 6f, modDepth = 0.15f),
            "Auto-Tune Smooth R&B" to AudioDspRecipe(filterMode = FilterMode.HIGH_SHELF, cutoffHz = 6000f, eqGainDb = 3.5f, reverbDecay = 0.45f, reverbMix = 0.28f),
            "Radio Host Warmth" to AudioDspRecipe(filterMode = FilterMode.LOW_SHELF, cutoffHz = 140f, eqGainDb = 5f, compThresholdDb = -18f, compRatio = 5f),
            "Podcast Crisp Clarity" to AudioDspRecipe(filterMode = FilterMode.HIGH_PASS, cutoffHz = 90f, secondFilterMode = FilterMode.PEAK, secondCutoffHz = 4200f, secondEqGainDb = 4.5f, compThresholdDb = -16f, compRatio = 3.5f),
            "ASMR Whisper Boost" to AudioDspRecipe(filterMode = FilterMode.HIGH_SHELF, cutoffHz = 4800f, eqGainDb = 7f, compThresholdDb = -24f, compRatio = 3f),
            "Narrator Deep Chest" to AudioDspRecipe(filterMode = FilterMode.LOW_SHELF, cutoffHz = 160f, eqGainDb = 6f, compThresholdDb = -15f, compRatio = 4f),
            "Singer Bright Air" to AudioDspRecipe(filterMode = FilterMode.HIGH_SHELF, cutoffHz = 7500f, eqGainDb = 6f, reverbDecay = 0.50f, reverbMix = 0.30f),
            "Rap Punch Mid" to AudioDspRecipe(filterMode = FilterMode.PEAK, cutoffHz = 2200f, eqGainDb = 5f, compThresholdDb = -14f, compRatio = 6f),
            "Lo-Fi Phone Vocal" to AudioDspRecipe(filterMode = FilterMode.BAND_PASS, cutoffHz = 1100f, q = 2.0f, distortMode = DistortMode.BITCRUSH, crushBits = 9, downsampleFactor = 3),
            "Vintage Crooner" to AudioDspRecipe(filterMode = FilterMode.LOW_PASS, cutoffHz = 4200f, distortMode = DistortMode.TUBE, drive = 0.28f, reverbDecay = 0.55f, reverbMix = 0.35f),
            "Crowd Chant Layer" to AudioDspRecipe(modMode = ModMode.CHORUS, modRateHz = 2.6f, modDepth = 0.80f, reverbDecay = 0.70f, reverbMix = 0.45f),
            "Ghostly Hollow Voice" to AudioDspRecipe(delayMs = 42f, delayFeedback = 0.65f, delayMix = 0.55f, reverbDecay = 0.85f, reverbMix = 0.60f, filterMode = FilterMode.HIGH_PASS, cutoffHz = 400f),
            "Underwater Mermaid" to AudioDspRecipe(pitchRatio = 1.15f, filterMode = FilterMode.LOW_PASS, cutoffHz = 750f, modMode = ModMode.CHORUS, modRateHz = 1.1f, modDepth = 0.75f),
            "Astronaut Comms" to AudioDspRecipe(filterMode = FilterMode.BAND_PASS, cutoffHz = 1500f, q = 2.2f, distortMode = DistortMode.HARD_CLIP, drive = 0.35f, delayMs = 30f, delayMix = 0.25f),
            "Walkie Operator" to AudioDspRecipe(filterMode = FilterMode.BAND_PASS, cutoffHz = 1400f, q = 2.5f, distortMode = DistortMode.BITCRUSH, crushBits = 8, downsampleFactor = 4),
            "Stadium Announcer" to AudioDspRecipe(filterMode = FilterMode.BAND_PASS, cutoffHz = 1600f, q = 1.2f, delayMs = 180f, delayFeedback = 0.40f, delayMix = 0.45f, reverbDecay = 0.82f, reverbMix = 0.52f),
            "PA System Hall" to AudioDspRecipe(filterMode = FilterMode.BAND_PASS, cutoffHz = 1450f, q = 1.3f, reverbDecay = 0.78f, reverbMix = 0.50f),
            "Stage Monitor Raw" to AudioDspRecipe(filterMode = FilterMode.HIGH_PASS, cutoffHz = 150f, secondFilterMode = FilterMode.PEAK, secondCutoffHz = 2500f, secondEqGainDb = 5f),
            "K-Pop Crisp Top" to AudioDspRecipe(filterMode = FilterMode.HIGH_SHELF, cutoffHz = 9000f, eqGainDb = 7f, compThresholdDb = -16f, compRatio = 4.5f),
            "Dreamy Ethereal Vox" to AudioDspRecipe(modMode = ModMode.CHORUS, modRateHz = 0.8f, modDepth = 0.65f, reverbDecay = 0.88f, reverbMix = 0.62f)
        )
        pitchVoiceList.forEachIndexed { idx, (name, recipe) ->
            val id = "PV_${name.replace(" ", "").replace("-", "").replace("+", "")}_$idx"
            val (defs, rngs) = if (recipe.pitchRatio != 1f) {
                mixParams("Intensity", 1f, 0f..1f, "Pitch", recipe.pitchRatio, 0.35f..2.5f)
            } else {
                mixParams("Intensity", 0.8f, 0f..1f, "Mix", 1f, 0f..1f)
            }
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Pitch & Voice",
                    description = "Voice character & pitch-formant transformation chain",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = recipe
                )
            )
        }

        // ------------------------------------------------------------
        // 5. DYNAMICS & MASTERING (50 effects)
        // ------------------------------------------------------------
        for (i in 0 until 50) {
            val names = listOf(
                "Vocal Glue Comp", "Optical Smooth Comp", "FET Aggressive Punch", "Drum Bus Smash", "Parallel NY Squash",
                "Mastering Gentle Glue", "Broadcast Leveler", "Podcast Voice Lock", "Bass Tightener", "Acoustic Warm Squeeze",
                "1176 All-Buttons", "LA-2A Warm Level", "Snare Crack Comp", "Kick Thump Comp", "Gentle 2:1 Polish",
                "Heavy 8:1 Pump", "Sidechain Pump Sim", "Crispy Pop Comp", "Transparent Brickwall", "Loud Master +3dB",
                "Club Master +6dB", "Warm Tape Limiter", "Soft Clip Maximizer", "Zero Overshoot Ceiling", "Podcast -14 LUFS",
                "Broadcast -23 LUFS", "Punchy Peak Catcher", "Analog Saturation Limit", "Clean Dialogue Limit", "Cinema Dynamic Limit",
                "Drum Transient Safe", "Aggressive Squash Limit", "Gentle Safety Ceiling", "Ultra Loud EDM Limit", "Tight Noise Gate",
                "Podcast Breath Gate", "Heavy Chug Gate", "Room Noise Stripper", "Soft Expander", "Vocal De-Esser Gentle",
                "Vocal De-Esser Sharp", "Transient Attack +", "Transient Sustain +", "Subtle Warm Exciter", "Air Band Exciter",
                "Bass Harmonic Enhancer", "Sub Bass Tightener", "Presence Polish", "Mid-Side Clarity", "Final Master Sheen"
            )
            val name = names[i]
            val id = "DYN_${name.replace(" ", "").replace("+", "")}_$i"
            val recipe = when {
                i < 18 -> AudioDspRecipe(
                    compThresholdDb = -10f - (i % 6) * 3f,
                    compRatio = 2.2f + (i % 5) * 1.6f,
                    outputGain = 1.15f + (i % 4) * 0.1f
                )
                i < 34 -> AudioDspRecipe(
                    compThresholdDb = -8f - (i % 5) * 2.5f,
                    compRatio = 10f,
                    distortMode = if (i % 2 == 0) DistortMode.TUBE else DistortMode.NONE,
                    drive = if (i % 2 == 0) 0.22f else 0f,
                    outputGain = 1.25f + (i % 4) * 0.12f
                )
                i < 39 -> AudioDspRecipe(
                    gateThresholdDb = -46f + (i - 34) * 5f,
                    compThresholdDb = -14f,
                    compRatio = 2.5f
                )
                i < 41 -> AudioDspRecipe(
                    filterMode = FilterMode.PEAK,
                    cutoffHz = 6200f,
                    eqGainDb = -7f - (i - 39) * 3f,
                    compThresholdDb = -16f,
                    compRatio = 3f
                )
                else -> AudioDspRecipe(
                    filterMode = FilterMode.HIGH_SHELF,
                    cutoffHz = if (i % 2 == 0) 7500f else 120f,
                    eqGainDb = 4.5f,
                    distortMode = DistortMode.TUBE,
                    drive = 0.18f,
                    compThresholdDb = -15f,
                    compRatio = 3f
                )
            }
            val (defs, rngs) = mixParams("Intensity", 0.75f, 0f..1f, "Gain", recipe.outputGain, 0.2f..2.5f)
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Dynamics & Mastering",
                    description = "Studio dynamics, headroom control, and mastering polish",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = recipe
                )
            )
        }

        // ------------------------------------------------------------
        // 6. DISTORTION & SATURATION (55 effects)
        // ------------------------------------------------------------
        val distortNames = listOf(
            "Warm Triode Tube", "Pentode Harmonic Grit", "Tape Drive Gentle", "Hot Reel Saturation", "Console Preamp Drive",
            "Blues Crunch Drive", "Classic Rock OD", "Creamy Lead Drive", "British Stack Crunch", "Vintage Tweed Bite",
            "Soft Diode Clip", "Asymmetric Warm Clip", "Bright Treble Boost", "Mid Hump Overdrive", "Bass Growl Drive",
            "Lo-Fi Crunch Grit", "Transformer Iron", "Sub Harmonic Dirt",
            "Classic Fuzz Face", "Muff Sustain Fuzz", "Velcro Gated Fuzz", "Octave Up Fuzz", "Grunge Wall Dist",
            "Heavy Metal High Gain", "Djent Tight Crunch", "Industrial Harsh Clip", "Wavefolder Synth", "Double Foldback",
            "Hard Digital Clip", "Rectifier Raw Gain", "Acid Scream Dist", "Broken Speaker Tear", "Blown Woofer Buzz",
            "Radio Static Crunch", "Searing Saw Fuzz", "Chaos Noise Drive",
            "12-Bit MPC Sampler", "10-Bit Retro Console", "8-Bit NES Classic", "6-Bit Crunchy Arcade", "4-Bit Extreme Crush",
            "2-Bit Glitch Noise", "Sample Rate 22kHz", "Sample Rate 11kHz", "Sample Rate 6kHz", "Sample Rate 3kHz",
            "Aliased Ring Crush", "Dithered Lo-Fi Crush", "Robot Quantize 8-Bit", "Pixel Audio Grit", "Chiptune Pulse",
            "Telephone Codec", "Low Bitrate MP3", "VoIP Packet Crunch", "Corrupted Wave Crush"
        )
        distortNames.forEachIndexed { i, name ->
            val id = "DST_${name.replace(" ", "").replace("-", "")}_$i"
            val recipe = when {
                i < 18 -> AudioDspRecipe(
                    distortMode = DistortMode.TUBE,
                    drive = 0.25f + (i % 6) * 0.12f,
                    filterMode = if (i % 3 == 0) FilterMode.LOW_PASS else FilterMode.PEAK,
                    cutoffHz = if (i % 3 == 0) 4800f else 1800f,
                    eqGainDb = if (i % 3 == 0) 0f else 4f
                )
                i < 36 -> AudioDspRecipe(
                    distortMode = if (i == 26 || i == 27) DistortMode.WAVEFOLD else DistortMode.HARD_CLIP,
                    drive = 0.50f + (i % 6) * 0.14f,
                    filterMode = FilterMode.LOW_PASS,
                    cutoffHz = 3600f + (i % 4) * 900f
                )
                else -> {
                    val bits = when (i) {
                        36 -> 12; 37 -> 10; 38 -> 8; 39 -> 6; 40 -> 4; 41 -> 2; else -> (6 + (i % 5))
                    }
                    val ds = when (i) {
                        42 -> 2; 43 -> 4; 44 -> 7; 45 -> 14; else -> (2 + (i % 6))
                    }
                    AudioDspRecipe(
                        distortMode = DistortMode.BITCRUSH,
                        crushBits = bits,
                        downsampleFactor = ds,
                        drive = 0.2f
                    )
                }
            }
            val (defs, rngs) = mixParams("Drive", recipe.drive.coerceIn(0.1f, 1f), 0f..1.5f, "Mix", 1f, 0f..1f)
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Distortion & Saturation",
                    description = "Harmonic waveshaping, saturation, fuzz, or bit-depth crushing",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = recipe
                )
            )
        }

        // ------------------------------------------------------------
        // 7. LO-FI & VINTAGE (55 effects)
        // ------------------------------------------------------------
        val lofiNames = listOf(
            "1920s Shellac 78RPM", "1940s Wartime Radio", "1950s Diner Jukebox", "1960s Dusty Vinyl", "1970s Warm LP",
            "1980s Chrome Cassette", "1990s Worn Walkman", "Old Dictaphone Tape", "Microcassette Memo", "8-Track Cartridge",
            "Reel-to-Reel 7.5ips", "Reel-to-Reel 15ips", "VHS Hi-Fi Warble", "Betamax Tape Drift", "Dusty Record Crackle",
            "Scratched Vinyl Pop", "Warm Chillhop Beat", "Melancholy Tape Flutter", "Sun-Bleached Cassette", "Attic Box Reel",
            "AM Car Radio", "FM Weak Signal", "Shortwave Numbers", "Ham Radio SSB", "Transistor Pocket",
            "Bakelite Table Radio", "Gramophone Brass Horn", "Phonograph Wax Cylinder", "Clock Radio Alarm", "Drive-Thru Speaker",
            "Toy Megaphone", "Rotary Landline", "Payphone Handset", "Tiny Laptop Speaker", "Blown Car Door",
            "Cheap Earbuds", "Paper Cone Speaker", "Vintage Tube Amp",
            "SP-1200 Crunch", "MPC-60 Grit", "Amiga 8-Bit Mod", "SNES Muffled Sample", "GameBoy DMG Sound",
            "Atari Harsh Tone", "Casio Lo-Fi Keys", "Dusty Basement Tape", "Rainy Window Lo-Fi", "Late Night Study Mix",
            "Dreamy Vaporwave", "Mallsoft Distant PA", "Nostalgic Home Video", "Camcorder Mic 1998", "Flip Phone Voice Note",
            "Voicemail 2004", "Arcade Cabinet Speaker"
        )
        lofiNames.forEachIndexed { i, name ->
            val id = "LOFI_${name.replace(" ", "").replace("-", "")}_$i"
            val recipe = AudioDspRecipe(
                filterMode = FilterMode.BAND_PASS,
                cutoffHz = 950f + (i % 9) * 260f,
                q = 0.8f + (i % 5) * 0.35f,
                distortMode = if (i < 20) DistortMode.VINYL_CRACKLE else if (i >= 38) DistortMode.BITCRUSH else DistortMode.TUBE,
                drive = 0.25f + (i % 5) * 0.08f,
                crushBits = if (i >= 38) 9 + (i % 4) else 16,
                downsampleFactor = if (i >= 38) 2 + (i % 4) else 1,
                modMode = if (i % 3 == 0) ModMode.VIBRATO else ModMode.NONE,
                modRateHz = 0.9f + (i % 4) * 0.45f,
                modDepth = if (i % 3 == 0) 0.42f else 0f,
                reverbDecay = if (i == 48 || i == 49) 0.72f else 0f,
                reverbMix = if (i == 48 || i == 49) 0.45f else 0f
            )
            val (defs, rngs) = mixParams("Intensity", 0.8f, 0f..1f, "Mix", 0.9f, 0f..1f)
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Lo-Fi & Vintage",
                    description = "Analog media aging, speaker coloration, flutter, and vintage grit",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = recipe
                )
            )
        }

        // ------------------------------------------------------------
        // 8. ATMOSPHERE & SPACE (45 effects)
        // ------------------------------------------------------------
        val atmoNames = listOf(
            "Shallow Pool", "Deep Ocean Trench", "Submarine Sonar Room", "Bathysphere Hull", "Under Ice Shelf",
            "Rain Barrel Echo", "Aquarium Glass", "Scuba Regulator", "River Rapids Muffle", "Tidal Cave",
            "Stormy Pier", "Foggy Harbor Horn", "Flooded Tunnel", "Wet Marble Hall", "Underwater Bubble Mod",
            "Next Room Wall", "Closed Door Muffle", "Car Trunk Bass", "Inside Cardboard Box", "Metal Trash Can",
            "Oil Drum Resonance", "Air Duct Vent", "Elevator Shaft", "Stairwell Concrete", "Empty Subway Station",
            "Train Tunnel Pass", "Parking Garage Level", "Locker Room Echo", "Hospital Corridor", "Museum Atrium",
            "Spaceship Bridge", "Space Helmet Radio", "Cryo Chamber Hum", "Reactor Core Drone", "Subway PA Echo",
            "Airport Terminal PA", "Supermarket Intercom", "Drive-In Movie Speaker", "Carnival Tent PA", "Desert Canyon Wind",
            "Mountain Valley Echo", "Forest Canopy Soft", "Haunted Attic", "Abandoned Factory", "Neon Cyber Alley"
        )
        atmoNames.forEachIndexed { i, name ->
            val id = "ATM_${name.replace(" ", "").replace("-", "")}_$i"
            val isWater = i < 15
            val isMuffled = i in 15..19
            val recipe = AudioDspRecipe(
                filterMode = when {
                    isWater -> FilterMode.LOW_PASS
                    isMuffled -> FilterMode.LOW_PASS
                    else -> FilterMode.BAND_PASS
                },
                cutoffHz = when {
                    isWater -> 550f + (i % 5) * 140f
                    isMuffled -> 350f + (i - 15) * 180f
                    else -> 1200f + (i % 6) * 280f
                },
                q = if (isWater) 1.8f else 1.2f,
                modMode = if (isWater) ModMode.CHORUS else ModMode.NONE,
                modRateHz = 0.8f,
                modDepth = if (isWater) 0.55f else 0f,
                reverbDecay = 0.45f + (i % 6) * 0.08f,
                reverbDamping = if (isWater || isMuffled) 0.6f else 0.25f,
                reverbMix = 0.42f + (i % 4) * 0.08f,
                delayMs = if (i >= 38) 280f + (i - 38) * 60f else 0f,
                delayFeedback = if (i >= 38) 0.45f else 0f,
                delayMix = if (i >= 38) 0.35f else 0f
            )
            val (defs, rngs) = mixParams("Mix", 0.85f, 0f..1f, "Depth", 0.65f, 0f..1f)
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Atmosphere & Space",
                    description = "Acoustic environment & spatial enclosure simulation",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = recipe
                )
            )
        }

        // ------------------------------------------------------------
        // 9. MISC (5 versatile effects without preset)
        // ------------------------------------------------------------
        list.add(
            fx(
                id = "TranceGate",
                name = "Trance Gate",
                category = "Misc",
                description = "BPM-synced rhythmic pulse gate with adjustable time signature & step sequencer",
                defaultParams = mapOf(
                    "Rate" to 1f,
                    "TimeSignature" to 0f,
                    "SyncBpm" to 1f,
                    "DutyCycle" to 0.50f,
                    "Smooth" to 0.20f,
                    "Mix" to 1.0f
                ),
                paramRanges = mapOf(
                    "Rate" to 0f..7f,
                    "TimeSignature" to 0f..4f,
                    "SyncBpm" to 0f..1f,
                    "DutyCycle" to 0.05f..0.95f,
                    "Smooth" to 0f..1f,
                    "Mix" to 0f..1f
                ),
                recipe = AudioDspRecipe(modMode = ModMode.STUTTER_GATE, modRateHz = 4.0f, modDepth = 0.90f)
            )
        )

        list.add(
            fx(
                id = "Tremolo",
                name = "Tremolo",
                category = "Misc",
                description = "Amplitude modulation with time signature sync, ADSR envelope and GPU wave visualizer",
                defaultParams = mapOf(
                    "TimeSignature" to 2f,
                    "SyncBpm" to 1f,
                    "Rate" to 3.0f,
                    "Attack" to 0.15f,
                    "Decay" to 0.20f,
                    "Sustain" to 0.60f,
                    "Release" to 0.25f,
                    "Amount" to 0.85f,
                    "LfoShape" to 0f,
                    "Mix" to 1.0f
                ),
                paramRanges = mapOf(
                    "TimeSignature" to 0f..8f,
                    "SyncBpm" to 0f..1f,
                    "Rate" to 0.1f..30f,
                    "Attack" to 0.01f..0.45f,
                    "Decay" to 0.01f..0.45f,
                    "Sustain" to 0f..1f,
                    "Release" to 0.01f..0.45f,
                    "Amount" to 0f..1f,
                    "LfoShape" to 0f..4f,
                    "Mix" to 0f..1f
                ),
                recipe = AudioDspRecipe(modMode = ModMode.TREMOLO, modRateHz = 3.0f, modDepth = 0.85f)
            )
        )

        list.add(
            fx(
                id = "Flanger",
                name = "Flanger",
                category = "Misc",
                description = "Jet sweep comb filter with BPM-synced LFO, 4 waveforms, comb delay and stereo spread",
                defaultParams = mapOf(
                    "LfoRate" to 0.35f,
                    "RateDivision" to 3f,
                    "SyncBpm" to 1f,
                    "LfoShape" to 0f,
                    "LfoAmount" to 0.75f,
                    "Feedback" to 0.65f,
                    "Delay" to 2.5f,
                    "Stereo" to 0.5f,
                    "Mix" to 0.5f
                ),
                paramRanges = mapOf(
                    "LfoRate" to 0.05f..20f,
                    "RateDivision" to 0f..6f,
                    "SyncBpm" to 0f..1f,
                    "LfoShape" to 0f..3f,
                    "LfoAmount" to 0f..1f,
                    "Feedback" to -0.95f..0.95f,
                    "Delay" to 0.2f..15.0f,
                    "Stereo" to 0f..1f,
                    "Mix" to 0f..1f
                ),
                recipe = AudioDspRecipe(modMode = ModMode.FLANGER, modRateHz = 0.35f, modDepth = 0.75f)
            )
        )

        list.add(
            fx(
                id = "ChorusFlanger",
                name = "Chorus / Flanger",
                category = "Misc",
                description = "Stereo chorus, flanger and 6-voice ensemble with feedback, stereo phase, low cut and BPM sync",
                defaultParams = mapOf(
                    "Mode" to 0f,
                    "InputGain" to 0f,
                    "OutputGain" to 0f,
                    "LfoRate" to 0.8f,
                    "SyncBpm" to 0f,
                    "RateDivision" to 3f,
                    "Depth" to 0.5f,
                    "Phase" to 45f,
                    "Feedback" to 0f,
                    "Mix" to 0.5f,
                    "LowCut" to 20f
                ),
                paramRanges = mapOf(
                    "Mode" to 0f..2f,
                    "InputGain" to -24f..12f,
                    "OutputGain" to -24f..12f,
                    "LfoRate" to 0.05f..20f,
                    "SyncBpm" to 0f..1f,
                    "RateDivision" to 0f..6f,
                    "Depth" to 0f..1f,
                    "Phase" to 0f..180f,
                    "Feedback" to -0.95f..0.95f,
                    "Mix" to 0f..1f,
                    "LowCut" to 20f..1000f
                ),
                recipe = AudioDspRecipe(modMode = ModMode.CHORUS, modRateHz = 0.8f, modDepth = 0.5f)
            )
        )

        list.add(
            fx(
                id = "Phaser",
                name = "Phaser",
                category = "Misc",
                description = "Multi-stage analog all-pass phaser with BPM-synced LFO, center frequency and stereo spread",
                defaultParams = mapOf(
                    "LfoRate" to 0.5f,
                    "RateDivision" to 3f,
                    "SyncBpm" to 1f,
                    "LfoShape" to 0f,
                    "LfoAmount" to 0.70f,
                    "Feedback" to 0.60f,
                    "Frequency" to 1200f,
                    "Stereo" to 0.5f,
                    "Mix" to 0.5f
                ),
                paramRanges = mapOf(
                    "LfoRate" to 0.05f..20f,
                    "RateDivision" to 0f..6f,
                    "SyncBpm" to 0f..1f,
                    "LfoShape" to 0f..3f,
                    "LfoAmount" to 0f..1f,
                    "Feedback" to -0.95f..0.95f,
                    "Frequency" to 100f..6000f,
                    "Stereo" to 0f..1f,
                    "Mix" to 0f..1f
                ),
                recipe = AudioDspRecipe(modMode = ModMode.PHASER, modRateHz = 0.5f, modDepth = 0.70f)
            )
        )

        list.add(
            fx(
                id = "Vibrato",
                name = "Vibrato",
                category = "Misc",
                description = "True pitch modulation and tape flutter with BPM-synced LFO, pitch range and feedback",
                defaultParams = mapOf(
                    "LfoRate" to 5.0f,
                    "RateDivision" to 3f,
                    "SyncBpm" to 1f,
                    "LfoShape" to 0f,
                    "LfoAmount" to 0.65f,
                    "Feedback" to 0.20f,
                    "PitchRange" to 1.0f,
                    "Mix" to 1.0f
                ),
                paramRanges = mapOf(
                    "LfoRate" to 0.1f..25f,
                    "RateDivision" to 0f..5f,
                    "SyncBpm" to 0f..1f,
                    "LfoShape" to 0f..3f,
                    "LfoAmount" to 0f..1f,
                    "Feedback" to 0f..0.90f,
                    "PitchRange" to 0.1f..3.0f,
                    "Mix" to 0f..1f
                ),
                recipe = AudioDspRecipe(modMode = ModMode.VIBRATO, modRateHz = 5.0f, modDepth = 0.65f)
            )
        )

        // ------------------------------------------------------------
        // 10. CINEMATIC & FOLEY FX (35 effects)
        // ------------------------------------------------------------
        val cineNames = listOf(
            "Trailer Sub Boom", "Horror Dread Drone", "Ghostly Whisper Air", "Sci-Fi Laser Sweep", "Retro Arcade Coin Grit",
            "Noir Detective Mono", "1950s Newsreel Voice", "Action Slow-Mo Impact", "Time Warp Stretch", "Radioactive Geiger Hum",
            "Thunderstorm Low Rumble", "Cybernetic HUD Voice", "Boss Monster Growl", "Stealth Comms Filter", "Dream Flashback Haze",
            "Memory Fade Distant", "Underwater Trauma", "Ringing Ears Tinnitus", "Heartbeat Thump Filter", "Warzone Distant Muffle",
            "Helicopter Rotor Chop", "Siren Doppler Sweep", "Vintage Horror Organ", "Haunted Radio Static", "Cold Wind Howl",
            "Cave Drip Resonance", "Spacecraft Airlock", "Time Portal Shimmer", "VHS Found Footage", "Bodycam Mic Clip",
            "Security Cam Hum", "Black Box Cockpit", "Morse Beacon Tone", "Sonar Ping Resonance", "Epic Finale Wash"
        )
        cineNames.forEachIndexed { i, name ->
            val id = "CIN_${name.replace(" ", "").replace("-", "")}_$i"
            val recipe = when (i % 7) {
                0 -> AudioDspRecipe(pitchRatio = 0.68f, filterMode = FilterMode.LOW_PASS, cutoffHz = 500f, reverbDecay = 0.85f, reverbMix = 0.55f)
                1 -> AudioDspRecipe(modMode = ModMode.RING_MOD, carrierFreqHz = 55f, modDepth = 0.65f, reverbDecay = 0.80f, reverbMix = 0.50f)
                2 -> AudioDspRecipe(filterMode = FilterMode.BAND_PASS, cutoffHz = 1600f, q = 2.1f, distortMode = DistortMode.TUBE, drive = 0.45f)
                3 -> AudioDspRecipe(modMode = ModMode.FLANGER, modRateHz = 0.6f, modDepth = 0.85f, delayMs = 190f, delayFeedback = 0.55f, delayMix = 0.45f)
                4 -> AudioDspRecipe(distortMode = DistortMode.BITCRUSH, crushBits = 7, downsampleFactor = 5, filterMode = FilterMode.BAND_PASS, cutoffHz = 1300f, q = 1.6f)
                5 -> AudioDspRecipe(modMode = ModMode.STUTTER_GATE, modRateHz = 11f, modDepth = 0.80f, filterMode = FilterMode.LOW_PASS, cutoffHz = 1200f)
                else -> AudioDspRecipe(modMode = ModMode.CHORUS, modRateHz = 1.1f, modDepth = 0.72f, reverbDecay = 0.88f, reverbMix = 0.62f)
            }
            val (defs, rngs) = mixParams("Intensity", 0.85f, 0f..1f, "Mix", 0.90f, 0f..1f)
            list.add(
                fx(
                    id = id,
                    name = name,
                    category = "Cinematic & Foley FX",
                    description = "Multi-stage cinematic sound design chain",
                    defaultParams = defs,
                    paramRanges = rngs,
                    recipe = recipe
                )
            )
        }

        return list
    }

    private fun executeRecipe(
        recipe: AudioDspRecipe,
        buffer: ShortArray,
        params: Map<String, Float>,
        sampleRate: Float
    ) {
        val dryCopy = buffer.copyOf()
        val intensity = (params["Intensity"] ?: params["Depth"] ?: params["Drive"] ?: 1f).coerceIn(0f, 2f)
        val mix = (params["Mix"] ?: recipe.defaultMix).coerceIn(0f, 1f)
        val sr = sampleRate.coerceAtLeast(8000f)
        val work = FloatArray(buffer.size) { buffer[it].toFloat() / 32768f }

        // 1. Optional pitch resample (keeps buffer length)
        val activePitch = params["Pitch"] ?: recipe.pitchRatio
        if (abs(activePitch - 1f) > 0.01f) {
            val safePitch = activePitch.coerceIn(0.25f, 3f)
            val resampled = FloatArray(work.size)
            for (i in work.indices) {
                val srcPos = (i * safePitch) % work.size
                val idx0 = srcPos.toInt().coerceIn(0, work.lastIndex)
                val idx1 = (idx0 + 1) % work.size
                val frac = srcPos - idx0
                resampled[i] = work[idx0] * (1f - frac) + work[idx1] * frac
            }
            System.arraycopy(resampled, 0, work, 0, work.size)
        }

        // 2. Primary biquad filter
        if (recipe.filterMode != FilterMode.NONE) {
            val cutoff = (params["Cutoff"] ?: recipe.cutoffHz).coerceIn(25f, sr * 0.45f)
            val eqGain = params["Gain"] ?: recipe.eqGainDb
            applyBiquadInPlace(work, sr, recipe.filterMode, cutoff, recipe.q, eqGain)
        }

        // 3. Secondary biquad filter
        if (recipe.secondFilterMode != FilterMode.NONE) {
            applyBiquadInPlace(work, sr, recipe.secondFilterMode, recipe.secondCutoffHz.coerceIn(25f, sr * 0.45f), recipe.secondQ, recipe.secondEqGainDb)
        }

        // 4. Distortion / Bitcrush / Vinyl
        if (recipe.distortMode != DistortMode.NONE) {
            val drive = ((params["Drive"] ?: recipe.drive) * (0.5f + 0.5f * intensity)).coerceIn(0f, 3f)
            when (recipe.distortMode) {
                DistortMode.TUBE -> {
                    val gain = 1f + drive * 6f
                    val norm = tanh(gain).coerceAtLeast(0.01f)
                    for (i in work.indices) {
                        work[i] = tanh(work[i] * gain) / norm
                    }
                }
                DistortMode.HARD_CLIP -> {
                    val gain = 1f + drive * 8f
                    for (i in work.indices) {
                        work[i] = (work[i] * gain).coerceIn(-0.85f, 0.85f)
                    }
                }
                DistortMode.WAVEFOLD -> {
                    val gain = 1f + drive * 5f
                    for (i in work.indices) {
                        work[i] = sin(work[i] * gain * (PI.toFloat() * 0.65f))
                    }
                }
                DistortMode.BITCRUSH -> {
                    val levels = (1 shl recipe.crushBits.coerceIn(2, 16)).toFloat()
                    val step = recipe.downsampleFactor.coerceIn(1, 32)
                    var held = 0f
                    for (i in work.indices) {
                        if (i % step == 0) {
                            held = (work[i] * levels).roundToInt() / levels
                        }
                        work[i] = held
                    }
                }
                DistortMode.VINYL_CRACKLE -> {
                    val gain = 1f + drive * 2.5f
                    var seed = 1337
                    for (i in work.indices) {
                        val saturated = tanh(work[i] * gain)
                        seed = (seed * 1103515245 + 12345) and 0x7fffffff
                        val r = (seed and 0xFFFF) / 65535f
                        val crackle = if (r > 0.996f) ((r - 0.996f) * 60f - 0.12f) * intensity else 0f
                        val hiss = ((r - 0.5f) * 0.018f) * intensity
                        work[i] = (saturated + crackle + hiss).coerceIn(-1f, 1f)
                    }
                }
                DistortMode.NONE -> Unit
            }
        }

        // 5. Modulation (Chorus / Flanger / Phaser / Tremolo / Vibrato / Ring / FM / Stutter)
        if (recipe.modMode != ModMode.NONE) {
            val rate = (params["Rate"] ?: recipe.modRateHz).coerceIn(0.05f, 40f)
            val depth = (params["Depth"] ?: recipe.modDepth * intensity).coerceIn(0f, 1f)
            when (recipe.modMode) {
                ModMode.CHORUS, ModMode.FLANGER, ModMode.VIBRATO -> {
                    val baseDelayMs = when (recipe.modMode) {
                        ModMode.FLANGER -> 2.5f
                        ModMode.VIBRATO -> 4.0f
                        else -> 14.0f
                    }
                    val swingMs = when (recipe.modMode) {
                        ModMode.FLANGER -> 2.0f * depth
                        ModMode.VIBRATO -> 3.0f * depth
                        else -> 6.0f * depth
                    }
                    val maxBuf = ((baseDelayMs + swingMs + 5f) * sr / 1000f).toInt().coerceAtLeast(16)
                    val delayLine = FloatArray(maxBuf)
                    var writeIdx = 0
                    val dryWet = if (recipe.modMode == ModMode.VIBRATO) 1f else 0.55f * depth + 0.15f
                    for (i in work.indices) {
                        val x = work[i]
                        delayLine[writeIdx] = x
                        val lfo = sin(2.0 * PI * rate * i / sr).toFloat()
                        val delaySamples = ((baseDelayMs + swingMs * lfo) * sr / 1000f).coerceIn(1f, (maxBuf - 2).toFloat())
                        val readPos = (writeIdx - delaySamples + maxBuf) % maxBuf
                        val r0 = readPos.toInt() % maxBuf
                        val r1 = (r0 + 1) % maxBuf
                        val frac = readPos - readPos.toInt()
                        val delayed = delayLine[r0] * (1f - frac) + delayLine[r1] * frac
                        val fb = if (recipe.modMode == ModMode.FLANGER) 0.42f * depth else 0f
                        delayLine[writeIdx] = (x + delayed * fb).coerceIn(-1f, 1f)
                        work[i] = x * (1f - dryWet) + delayed * dryWet
                        writeIdx = (writeIdx + 1) % maxBuf
                    }
                }
                ModMode.PHASER -> {
                    var ap1 = 0f; var ap2 = 0f; var ap3 = 0f; var ap4 = 0f
                    var lastOut = 0f
                    for (i in work.indices) {
                        val lfo = 0.5f + 0.5f * sin(2.0 * PI * rate * i / sr).toFloat()
                        val f = (300f + lfo * 2400f) / sr
                        val coef = (1f - f).coerceIn(0.1f, 0.95f)
                        val inp = (work[i] + lastOut * 0.45f * depth).coerceIn(-1.5f, 1.5f)
                        fun allpass(x: Float, state: Float): Pair<Float, Float> {
                            val y = -coef * x + state
                            return y to (x + coef * y)
                        }
                        val (y1, s1) = allpass(inp, ap1); ap1 = s1
                        val (y2, s2) = allpass(y1, ap2); ap2 = s2
                        val (y3, s3) = allpass(y2, ap3); ap3 = s3
                        val (y4, s4) = allpass(y3, ap4); ap4 = s4
                        lastOut = y4
                        work[i] = work[i] * (1f - 0.5f * depth) + y4 * (0.5f * depth)
                    }
                }
                ModMode.TREMOLO -> {
                    for (i in work.indices) {
                        val lfo = 0.5f + 0.5f * sin(2.0 * PI * rate * i / sr).toFloat()
                        val amp = 1f - depth + depth * lfo
                        work[i] *= amp
                    }
                }
                ModMode.RING_MOD -> {
                    val freq = (params["Rate"] ?: recipe.carrierFreqHz).coerceIn(15f, 2000f)
                    for (i in work.indices) {
                        val carrier = sin(2.0 * PI * freq * i / sr).toFloat()
                        work[i] = work[i] * (1f - depth) + (work[i] * carrier) * depth
                    }
                }
                ModMode.FM_MOD -> {
                    val freq = (params["Rate"] ?: recipe.carrierFreqHz).coerceIn(20f, 2000f)
                    for (i in work.indices) {
                        val mod = sin(2.0 * PI * (freq * 0.5) * i / sr).toFloat()
                        val carrier = sin(2.0 * PI * freq * i / sr + mod * 2.5 * depth).toFloat()
                        work[i] = work[i] * (1f - 0.65f * depth) + (work[i] * carrier) * (0.65f * depth)
                    }
                }
                ModMode.STUTTER_GATE -> {
                    val periodSamples = (sr / rate).toInt().coerceAtLeast(64)
                    val openSamples = (periodSamples * (1f - 0.55f * depth)).toInt().coerceAtLeast(16)
                    for (i in work.indices) {
                        val pos = i % periodSamples
                        if (pos > openSamples) {
                            work[i] *= (1f - depth).coerceIn(0f, 0.25f)
                        }
                    }
                }
                ModMode.NONE -> Unit
            }
        }

        // 6. Delay
        if (recipe.delayMs > 1f && recipe.delayMix > 0.01f) {
            val dSamples = ((recipe.delayMs * sr) / 1000f).toInt().coerceIn(64, sr.toInt() * 2)
            val fb = (params["Feedback"] ?: recipe.delayFeedback).coerceIn(0f, 0.88f)
            val dMix = (recipe.delayMix * intensity).coerceIn(0f, 1f)
            val dBuf = FloatArray(dSamples)
            var dIdx = 0
            for (i in work.indices) {
                val dry = work[i]
                val wet = dBuf[dIdx]
                dBuf[dIdx] = (dry + wet * fb).coerceIn(-1.5f, 1.5f)
                work[i] = dry * (1f - dMix * 0.5f) + wet * dMix
                dIdx = (dIdx + 1) % dSamples
            }
        }

        // 7. Schroeder Reverb
        if (recipe.reverbMix > 0.01f && recipe.reverbDecay > 0.01f) {
            val decay = (params["Decay"] ?: recipe.reverbDecay).coerceIn(0.05f, 0.96f)
            val rMix = (recipe.reverbMix * intensity).coerceIn(0f, 1f)
            val combLengths = intArrayOf(
                (0.0297f * sr).toInt().coerceAtLeast(64),
                (0.0371f * sr).toInt().coerceAtLeast(80),
                (0.0411f * sr).toInt().coerceAtLeast(96),
                (0.0437f * sr).toInt().coerceAtLeast(112)
            )
            val combs = Array(combLengths.size) { FloatArray(combLengths[it]) }
            val combIdx = IntArray(combLengths.size)
            val lpState = FloatArray(combLengths.size)
            val damp = recipe.reverbDamping.coerceIn(0.05f, 0.9f)
            for (i in work.indices) {
                val inp = work[i]
                var acc = 0f
                for (c in combs.indices) {
                    val len = combLengths[c]
                    val idx = combIdx[c]
                    val delayed = combs[c][idx]
                    lpState[c] = delayed * (1f - damp) + lpState[c] * damp
                    combs[c][idx] = (inp + lpState[c] * decay).coerceIn(-2f, 2f)
                    combIdx[c] = (idx + 1) % len
                    acc += delayed
                }
                val wet = acc * 0.25f
                work[i] = inp * (1f - rMix * 0.45f) + wet * rMix
            }
        }

        // 8. Dynamics (Noise Gate / Compressor)
        if (recipe.gateThresholdDb > -90f) {
            val gateLin = 10.0.pow(recipe.gateThresholdDb / 20.0).toFloat()
            var env = 0f
            for (i in work.indices) {
                val a = abs(work[i])
                env = env * 0.995f + a * 0.005f
                if (env < gateLin) {
                    work[i] *= (env / gateLin).coerceIn(0f, 1f)
                }
            }
        }
        if (recipe.compRatio > 1.05f && recipe.compThresholdDb < -0.5f) {
            val threshLin = 10.0.pow(recipe.compThresholdDb / 20.0).toFloat()
            var env = 0f
            val slope = 1f - (1f / recipe.compRatio)
            for (i in work.indices) {
                val a = abs(work[i])
                env = if (a > env) env * 0.9f + a * 0.1f else env * 0.999f + a * 0.001f
                if (env > threshLin && env > 1e-6f) {
                    val over = env / threshLin
                    val gain = over.pow(-slope)
                    work[i] *= gain
                }
            }
        }

        // 9. Gain & Dry/Wet Mix back to ShortArray
        val outGain = params["Gain"]?.let { if (recipe.filterMode == FilterMode.LOW_SHELF || recipe.filterMode == FilterMode.HIGH_SHELF || recipe.filterMode == FilterMode.PEAK) recipe.outputGain else it }
            ?: recipe.outputGain

        for (i in buffer.indices) {
            val dry = dryCopy[i].toFloat()
            val wet = (work[i] * outGain * 32768f)
            val blended = dry * (1f - mix) + wet * mix
            buffer[i] = blended.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun applyBiquadInPlace(
        samples: FloatArray,
        sampleRate: Float,
        mode: FilterMode,
        cutoffHz: Float,
        qVal: Float,
        gainDb: Float
    ) {
        val w0 = (2.0 * PI * cutoffHz / sampleRate).toFloat()
        val cosW0 = cos(w0.toDouble()).toFloat()
        val sinW0 = sin(w0.toDouble()).toFloat()
        val q = qVal.coerceIn(0.2f, 12f)
        val alpha = sinW0 / (2f * q)
        val aAmp = 10.0.pow(gainDb / 40.0).toFloat()

        var b0 = 1f; var b1 = 0f; var b2 = 0f
        var a0 = 1f; var a1 = 0f; var a2 = 0f

        when (mode) {
            FilterMode.LOW_PASS -> {
                b0 = (1f - cosW0) / 2f; b1 = 1f - cosW0; b2 = (1f - cosW0) / 2f
                a0 = 1f + alpha; a1 = -2f * cosW0; a2 = 1f - alpha
            }
            FilterMode.HIGH_PASS -> {
                b0 = (1f + cosW0) / 2f; b1 = -(1f + cosW0); b2 = (1f + cosW0) / 2f
                a0 = 1f + alpha; a1 = -2f * cosW0; a2 = 1f - alpha
            }
            FilterMode.BAND_PASS -> {
                b0 = alpha; b1 = 0f; b2 = -alpha
                a0 = 1f + alpha; a1 = -2f * cosW0; a2 = 1f - alpha
            }
            FilterMode.NOTCH -> {
                b0 = 1f; b1 = -2f * cosW0; b2 = 1f
                a0 = 1f + alpha; a1 = -2f * cosW0; a2 = 1f - alpha
            }
            FilterMode.PEAK -> {
                b0 = 1f + alpha * aAmp; b1 = -2f * cosW0; b2 = 1f - alpha * aAmp
                a0 = 1f + alpha / aAmp; a1 = -2f * cosW0; a2 = 1f - alpha / aAmp
            }
            FilterMode.LOW_SHELF -> {
                val twoSqrtAAlpha = 2f * kotlin.math.sqrt(aAmp) * alpha
                b0 = aAmp * ((aAmp + 1f) - (aAmp - 1f) * cosW0 + twoSqrtAAlpha)
                b1 = 2f * aAmp * ((aAmp - 1f) - (aAmp + 1f) * cosW0)
                b2 = aAmp * ((aAmp + 1f) - (aAmp - 1f) * cosW0 - twoSqrtAAlpha)
                a0 = (aAmp + 1f) + (aAmp - 1f) * cosW0 + twoSqrtAAlpha
                a1 = -2f * ((aAmp - 1f) + (aAmp + 1f) * cosW0)
                a2 = (aAmp + 1f) + (aAmp - 1f) * cosW0 - twoSqrtAAlpha
            }
            FilterMode.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2f * kotlin.math.sqrt(aAmp) * alpha
                b0 = aAmp * ((aAmp + 1f) + (aAmp - 1f) * cosW0 + twoSqrtAAlpha)
                b1 = -2f * aAmp * ((aAmp - 1f) + (aAmp + 1f) * cosW0)
                b2 = aAmp * ((aAmp + 1f) + (aAmp - 1f) * cosW0 - twoSqrtAAlpha)
                a0 = (aAmp + 1f) - (aAmp - 1f) * cosW0 + twoSqrtAAlpha
                a1 = 2f * ((aAmp - 1f) - (aAmp + 1f) * cosW0)
                a2 = (aAmp + 1f) - (aAmp - 1f) * cosW0 - twoSqrtAAlpha
            }
            FilterMode.NONE -> return
        }

        val invA0 = 1f / a0.coerceAtLeast(1e-6f)
        val nb0 = b0 * invA0; val nb1 = b1 * invA0; val nb2 = b2 * invA0
        val na1 = a1 * invA0; val na2 = a2 * invA0

        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        for (i in samples.indices) {
            val x0 = samples[i]
            val y0 = (nb0 * x0 + nb1 * x1 + nb2 * x2 - na1 * y1 - na2 * y2).coerceIn(-4f, 4f)
            samples[i] = y0
            x2 = x1; x1 = x0
            y2 = y1; y1 = y0
        }
    }
}
