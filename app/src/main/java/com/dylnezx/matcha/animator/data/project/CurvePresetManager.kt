package com.dylnezx.matcha.animator.data.project

import android.content.Context
import android.util.Log
import com.dylnezx.matcha.animator.data.model.SpeedCurve
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class CurvePreset(
    val id: String,
    val name: String,
    val curve: SpeedCurve,
    val isBuiltIn: Boolean = false
)

object CurvePresetManager {
    private const val TAG = "CurvePresetManager"
    private const val PREFS_NAME = "matcha_curve_presets"
    private const val KEY_CUSTOM_PRESETS = "custom_presets_json"

    // In-memory fallback for environments without Context (e.g., unit tests)
    private val inMemoryCustomPresets = mutableListOf<CurvePreset>()

    val builtInPresets: List<CurvePreset> = listOf(
        CurvePreset(
            id = "builtin_snappy",
            name = "Snappy",
            curve = SpeedCurve(SpeedCurve.Type.CUSTOM, 0.16f, 1.0f, 0.30f, 1.0f),
            isBuiltIn = true
        ),
        CurvePreset(
            id = "builtin_overshoot",
            name = "Back Out",
            curve = SpeedCurve(SpeedCurve.Type.CUSTOM, 0.34f, 1.35f, 0.64f, 1.0f),
            isBuiltIn = true
        ),
        CurvePreset(
            id = "builtin_anticipate",
            name = "Anticipate",
            curve = SpeedCurve(SpeedCurve.Type.CUSTOM, 0.36f, -0.35f, 0.66f, 1.0f),
            isBuiltIn = true
        ),
        CurvePreset(
            id = "builtin_elastic_soft",
            name = "Spring",
            curve = SpeedCurve(SpeedCurve.Type.ELASTIC, param1 = 1.15f, param2 = 3.0f),
            isBuiltIn = true
        ),
        CurvePreset(
            id = "builtin_wave_pulse",
            name = "Ripple",
            curve = SpeedCurve(SpeedCurve.Type.WAVE, param1 = 0.32f, param2 = 3.0f),
            isBuiltIn = true
        ),
        CurvePreset(
            id = "builtin_steps_4",
            name = "4-Step",
            curve = SpeedCurve(SpeedCurve.Type.STEPS, param1 = 4f),
            isBuiltIn = true
        )
    )

    fun getCustomPresets(context: Context?): List<CurvePreset> {
        if (context == null) return inMemoryCustomPresets.toList()
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_CUSTOM_PRESETS, null) ?: return emptyList()
            deserializePresets(raw)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read custom curve presets", e)
            emptyList()
        }
    }

    fun getAllPresets(context: Context?): List<CurvePreset> {
        return getCustomPresets(context) + builtInPresets
    }

    fun saveCustomPreset(context: Context?, name: String, curve: SpeedCurve): CurvePreset {
        val cleanName = name.trim().ifEmpty { "Custom Curve" }
        val preset = CurvePreset(
            id = "preset_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            curve = curve.copy(),
            isBuiltIn = false
        )
        if (context == null) {
            inMemoryCustomPresets.add(0, preset)
            return preset
        }
        val existing = getCustomPresets(context).toMutableList()
        existing.add(0, preset)
        persistCustomPresets(context, existing)
        return preset
    }

    fun deleteCustomPreset(context: Context?, presetId: String) {
        if (context == null) {
            inMemoryCustomPresets.removeAll { it.id == presetId }
            return
        }
        val updated = getCustomPresets(context).filterNot { it.id == presetId }
        persistCustomPresets(context, updated)
    }

    fun clearInMemoryForTest() {
        inMemoryCustomPresets.clear()
    }

    private fun persistCustomPresets(context: Context, presets: List<CurvePreset>) {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_CUSTOM_PRESETS, serializePresets(presets)).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist custom curve presets", e)
        }
    }

    fun serializePresets(presets: List<CurvePreset>): String {
        val arr = JSONArray()
        presets.forEach { preset ->
            val obj = JSONObject()
            obj.put("id", preset.id)
            obj.put("name", preset.name)
            obj.put("cType", preset.curve.type.name)
            obj.put("c1x", preset.curve.cp1x.toDouble())
            obj.put("c1y", preset.curve.cp1y.toDouble())
            obj.put("c2x", preset.curve.cp2x.toDouble())
            obj.put("c2y", preset.curve.cp2y.toDouble())
            obj.put("p1", preset.curve.param1.toDouble())
            obj.put("p2", preset.curve.param2.toDouble())
            arr.put(obj)
        }
        return arr.toString()
    }

    fun deserializePresets(json: String): List<CurvePreset> {
        return try {
            val arr = JSONArray(json)
            val result = mutableListOf<CurvePreset>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val cType = try {
                    SpeedCurve.Type.valueOf(obj.optString("cType", "CUSTOM"))
                } catch (e: Exception) {
                    Log.e(TAG, "Unknown curve type in preset", e)
                    SpeedCurve.Type.CUSTOM
                }
                val curve = SpeedCurve(
                    type = cType,
                    cp1x = obj.optDouble("c1x", 0.25).toFloat(),
                    cp1y = obj.optDouble("c1y", 0.1).toFloat(),
                    cp2x = obj.optDouble("c2x", 0.25).toFloat(),
                    cp2y = obj.optDouble("c2y", 1.0).toFloat(),
                    param1 = obj.optDouble("p1", 0.0).toFloat(),
                    param2 = obj.optDouble("p2", 0.0).toFloat()
                )
                result.add(
                    CurvePreset(
                        id = obj.optString("id", "preset_$i"),
                        name = obj.optString("name", "Preset ${i + 1}"),
                        curve = curve,
                        isBuiltIn = false
                    )
                )
            }
            result
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deserialize curve presets", e)
            emptyList()
        }
    }
}
