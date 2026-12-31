package com.dylnezx.matcha.animator.ui.editor.audio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.updateEffectPropertyVal
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.MusicalScaleHelper
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusFilled
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusOutlined
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.keyframe.SpeedCurveGraphEditorDialog
import com.dylnezx.matcha.animator.ui.editor.transform.deleteKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.toggleKeyframe
import com.dylnezx.matcha.animator.ui.editor.transform.updateKeyframeCurve
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AutoTuneControls(
    effect: EffectModel,
    effectTime: Long,
    layerStartTimeMs: Long,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val defaults = remember { AudioEffectRegistry.getDefaultParamsForEffect("AutoTune") }
    val selectedKey = KeyframeInterpolator.evaluateFloat(
        effect.params["Key"] ?: emptyList(),
        effectTime,
        defaults["Key"] ?: 0f
    ).roundToInt().coerceIn(0, 11)
    val selectedScale = KeyframeInterpolator.evaluateFloat(
        effect.params["Scale"] ?: emptyList(),
        effectTime,
        defaults["Scale"] ?: 0f
    ).roundToInt().coerceIn(0, 3)
    val selectedMethodIndex = KeyframeInterpolator.evaluateFloat(
        effect.params["PitchMethod"] ?: emptyList(),
        effectTime,
        defaults["PitchMethod"] ?: 0f
    ).roundToInt().coerceIn(0, 1)

    fun updateSingleParam(paramName: String, value: Float) {
        val existing = effect.params[paramName] ?: listOf(Keyframe(0L, defaults[paramName] ?: value))
        val updatedKf = updateEffectPropertyVal(existing, effectTime, value, existing.size > 1)
        val newMap = effect.params.toMutableMap()
        newMap[paramName] = updatedKf
        onEffectUpdated(effect.copy(params = newMap))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Key Selector
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Key",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${MusicalScaleHelper.KEY_NAMES[selectedKey]} ${MusicalScaleHelper.SCALE_NAMES[selectedScale]}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MusicalScaleHelper.KEY_NAMES.forEachIndexed { idx, keyLabel ->
                        FilterChip(
                            selected = idx == selectedKey,
                            onClick = { updateSingleParam("Key", idx.toFloat()) },
                            label = { Text(keyLabel, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("autotune_key_$idx")
                        )
                    }
                }
                Text(
                    text = "Scale",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MusicalScaleHelper.SCALE_NAMES.forEachIndexed { idx, scaleLabel ->
                        FilterChip(
                            selected = idx == selectedScale,
                            onClick = { updateSingleParam("Scale", idx.toFloat()) },
                            label = { Text(scaleLabel, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("autotune_scale_$idx")
                        )
                    }
                }
                Text(
                    text = "Pitch Method",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PitchCorrectionMethod.entries.forEachIndexed { idx, method ->
                        FilterChip(
                            selected = idx == selectedMethodIndex,
                            onClick = { updateSingleParam("PitchMethod", idx.toFloat()) },
                            label = { Text(method.label, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("autotune_method_$idx")
                        )
                    }
                }
            }
        }

        // Continuous Keyframable Sliders
        val sliderSpecs = listOf(
            "RetuneSpeed" to "Retune Speed",
            "Correction" to "Correction Amount",
            "Humanize" to "Humanize",
            "Mix" to "Wet / Dry Mix"
        )

        sliderSpecs.forEach { (paramName, label) ->
            val kfList = effect.params[paramName] ?: listOf(Keyframe(0L, defaults[paramName] ?: 0.5f))
            val defaultVal = defaults[paramName] ?: 0.5f
            val paramValue = KeyframeInterpolator.evaluateFloat(kfList, effectTime, defaultVal)
            val range = AudioEffectRegistry.getParamRange("AutoTune", paramName)
            val isAnimated = kfList.size > 1
            val activeKf = kfList.firstOrNull { abs(it.timeMs - effectTime) <= 75L }
            val hasKeyframeAtCursor = activeKf != null
            var editingKeyframe by remember { mutableStateOf<Keyframe<Float>?>(null) }

            if (editingKeyframe != null) {
                SpeedCurveGraphEditorDialog(
                    curve = editingKeyframe!!.curve,
                    onCurveSelected = { newCurve ->
                        val updatedKfs = updateKeyframeCurve(kfList, editingKeyframe!!.timeMs, newCurve)
                        val newMap = effect.params.toMutableMap()
                        newMap[paramName] = updatedKfs
                        onEffectUpdated(effect.copy(params = newMap))
                        editingKeyframe = null
                    },
                    onDismiss = { editingKeyframe = null }
                )
            }

            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TypeableValueChip(
                            value = paramValue.coerceIn(range.start, range.endInclusive),
                            label = label,
                            range = range,
                            unit = "%",
                            displayMultiplier = 100f,
                            formattedText = "${(paramValue * 100f).roundToInt()}%",
                            onValueCommitted = { newVal ->
                                val updatedKf = updateEffectPropertyVal(kfList, effectTime, newVal, isAnimated)
                                val newMap = effect.params.toMutableMap()
                                newMap[paramName] = updatedKf
                                onEffectUpdated(effect.copy(params = newMap))
                            }
                        )
                        if (hasKeyframeAtCursor) {
                            IconButton(
                                onClick = { editingKeyframe = activeKf },
                                modifier = Modifier.testTag("audio_param_curve_$paramName")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Timeline,
                                    contentDescription = "Edit automation curve for $label",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                val updatedKfs = toggleKeyframe(kfList, effectTime, paramValue)
                                val newMap = effect.params.toMutableMap()
                                newMap[paramName] = updatedKfs
                                onEffectUpdated(effect.copy(params = newMap))
                            },
                            modifier = Modifier.testTag("audio_param_kf_$paramName")
                        ) {
                            Icon(
                                imageVector = if (hasKeyframeAtCursor) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                contentDescription = "Toggle keyframe for $label",
                                tint = when {
                                    isAnimated && hasKeyframeAtCursor -> MaterialTheme.colorScheme.primary
                                    isAnimated -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                SnappingSlider(
                    value = paramValue.coerceIn(range.start, range.endInclusive),
                    onValueChange = { newVal ->
                        val updatedKf = updateEffectPropertyVal(kfList, effectTime, newVal, isAnimated)
                        val newMap = effect.params.toMutableMap()
                        newMap[paramName] = updatedKf
                        onEffectUpdated(effect.copy(params = newMap))
                    },
                    valueRange = range,
                    paramName = label,
                    modifier = Modifier.height(32.dp).testTag("audio_param_slider_$paramName")
                )

                if (kfList.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        kfList.sortedBy { it.timeMs }.forEach { kf ->
                            val isCur = abs(kf.timeMs - effectTime) <= 75L
                            Surface(
                                color = if (isCur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                shape = CircleShape,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable {
                                        onSeek?.invoke(layerStartTimeMs + kf.timeMs)
                                        editingKeyframe = kf
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = String.format("%.2fs", kf.timeMs / 1000f),
                                        fontSize = 10.sp,
                                        fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Delete keyframe",
                                        tint = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clickable {
                                                val trimmed = deleteKeyframe(kfList, kf.timeMs)
                                                val newMap = effect.params.toMutableMap()
                                                newMap[paramName] = trimmed
                                                onEffectUpdated(effect.copy(params = newMap))
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
