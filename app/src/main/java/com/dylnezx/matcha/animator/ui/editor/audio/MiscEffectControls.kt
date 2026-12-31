package com.dylnezx.matcha.animator.ui.editor.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.updateEffectPropertyVal
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.audio.effects.misc.Flanger
import com.dylnezx.matcha.animator.engine.audio.effects.misc.Phaser
import com.dylnezx.matcha.animator.engine.audio.effects.misc.Tremolo
import com.dylnezx.matcha.animator.engine.audio.effects.misc.TranceGate
import com.dylnezx.matcha.animator.engine.audio.effects.misc.Vibrato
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
fun MiscEffectControls(
    effect: EffectModel,
    effectTime: Long,
    projectBpm: Float,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val defaults = remember(effect.type) { AudioEffectRegistry.getDefaultParamsForEffect(effect.type) }

    fun evalParam(name: String, fallback: Float): Float {
        val list = effect.params[name]
        return if (list != null && list.isNotEmpty()) {
            KeyframeInterpolator.evaluateFloat(list, effectTime, fallback)
        } else {
            defaults[name] ?: fallback
        }
    }

    fun updateNumericParam(name: String, newValue: Float) {
        val kfList = effect.params[name] ?: listOf(Keyframe(0L, defaults[name] ?: newValue))
        val isAnimated = kfList.size > 1
        val updated = updateEffectPropertyVal(kfList, effectTime, newValue, isAnimated)
        val newMap = effect.params.toMutableMap()
        newMap[name] = updated
        onEffectUpdated(effect.copy(params = newMap))
    }

    when (effect.type) {
        "TranceGate" -> {
            TranceGateSection(
                effect = effect,
                effectTime = effectTime,
                projectBpm = projectBpm,
                evalParam = ::evalParam,
                updateNumericParam = ::updateNumericParam,
                onEffectUpdated = onEffectUpdated,
                onSeek = onSeek
            )
        }
        "Tremolo" -> {
            TremoloSection(
                effect = effect,
                effectTime = effectTime,
                projectBpm = projectBpm,
                evalParam = ::evalParam,
                updateNumericParam = ::updateNumericParam,
                onEffectUpdated = onEffectUpdated,
                onSeek = onSeek
            )
        }
        "Flanger" -> {
            FlangerSection(
                effect = effect,
                effectTime = effectTime,
                projectBpm = projectBpm,
                evalParam = ::evalParam,
                updateNumericParam = ::updateNumericParam,
                onEffectUpdated = onEffectUpdated,
                onSeek = onSeek
            )
        }
        "ChorusFlanger" -> {
            ChorusFlangerSection(
                effect = effect,
                effectTime = effectTime,
                projectBpm = projectBpm,
                evalParam = ::evalParam,
                updateNumericParam = ::updateNumericParam,
                onEffectUpdated = onEffectUpdated,
                onSeek = onSeek
            )
        }
        "Phaser" -> {
            PhaserSection(
                effect = effect,
                effectTime = effectTime,
                projectBpm = projectBpm,
                evalParam = ::evalParam,
                updateNumericParam = ::updateNumericParam,
                onEffectUpdated = onEffectUpdated,
                onSeek = onSeek
            )
        }
        "Vibrato" -> {
            VibratoSection(
                effect = effect,
                effectTime = effectTime,
                projectBpm = projectBpm,
                evalParam = ::evalParam,
                updateNumericParam = ::updateNumericParam,
                onEffectUpdated = onEffectUpdated,
                onSeek = onSeek
            )
        }
    }
}

@Composable
private fun TranceGateSection(
    effect: EffectModel,
    effectTime: Long,
    projectBpm: Float,
    evalParam: (String, Float) -> Float,
    updateNumericParam: (String, Float) -> Unit,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?
) {
    val rateDiv = evalParam("Rate", 1f).roundToInt().coerceIn(0, 7)
    val timeSig = evalParam("TimeSignature", 0f).roundToInt().coerceIn(0, 4)
    val syncBpm = evalParam("SyncBpm", 1f) > 0.5f
    val freeRate = evalParam("FreeRate", 4.0f)
    val duty = evalParam("DutyCycle", 0.50f)
    val smooth = evalParam("Smooth", 0.20f)
    val mix = evalParam("Mix", 1.0f)

    val stepCount = TranceGate.getStepCount(timeSig)
    val patternStr = effect.stringParams["Pattern"] ?: "1,0,1,0,1,1,0,1,1,0,1,0,1,1,0,1"
    val pattern = remember(patternStr, stepCount) {
        TranceGate.parsePattern(patternStr, stepCount)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // BPM Sync Badge & Toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = syncBpm,
                onClick = { updateNumericParam("SyncBpm", if (syncBpm) 0f else 1f) },
                label = { Text("BPM Sync (${projectBpm.toInt()} BPM)") },
                leadingIcon = { Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("trance_gate_bpm_sync")
            )
            Text(
                text = TranceGate.getTimeSignatureLabel(timeSig),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // Time Signature Selector
        Text("Time Signature", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val sigs = listOf("4/4 (16)", "3/4 (12)", "5/4 (20)", "6/8 (12)", "7/8 (14)")
            sigs.forEachIndexed { idx, label ->
                FilterChip(
                    selected = timeSig == idx,
                    onClick = {
                        updateNumericParam("TimeSignature", idx.toFloat())
                        // Adjust pattern string length
                        val newSteps = TranceGate.getStepCount(idx)
                        val newPat = BooleanArray(newSteps) { i -> if (i < pattern.size) pattern[i] else (i % 2 == 0) }
                        val newPatStr = newPat.joinToString(",") { if (it) "1" else "0" }
                        val newStringParams = effect.stringParams.toMutableMap()
                        newStringParams["Pattern"] = newPatStr
                        onEffectUpdated(effect.copy(stringParams = newStringParams))
                    },
                    label = { Text(label) },
                    modifier = Modifier.testTag("trance_gate_sig_$idx")
                )
            }
        }

        // Rate division or free Hz
        if (syncBpm) {
            Text("Step Rate", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val rates = listOf("1/32", "1/16", "1/8", "1/4", "1/2", "1/1", "1/8T", "1/16T")
                rates.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = rateDiv == idx,
                        onClick = { updateNumericParam("Rate", idx.toFloat()) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("trance_gate_rate_$idx")
                    )
                }
            }
        } else {
            MiscSliderRow("Step Rate", "FreeRate", freeRate, 0.25f..24.0f, "%.2f Hz".format(freeRate), effect, effectTime, { _, v -> updateNumericParam("FreeRate", v) }, onEffectUpdated, onSeek)
        }

        // Interactive Step Sequencer Pads
        Text("Step Sequence ($stepCount steps)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (step in 0 until stepCount) {
                val isOpen = if (step < pattern.size) pattern[step] else false
                Box(
                    modifier = Modifier
                        .size(34.dp, 40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (isOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .border(
                            1.dp,
                            if (isOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                            RoundedCornerShape(6.dp)
                        )
                        .clickable {
                            val newPat = pattern.copyOf()
                            newPat[step] = !isOpen
                            val newStr = newPat.joinToString(",") { if (it) "1" else "0" }
                            val newStringParams = effect.stringParams.toMutableMap()
                            newStringParams["Pattern"] = newStr
                            onEffectUpdated(effect.copy(stringParams = newStringParams))
                        }
                        .testTag("trance_step_$step"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${step + 1}",
                        fontSize = 11.sp,
                        fontWeight = if (isOpen) FontWeight.Bold else FontWeight.Normal,
                        color = if (isOpen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Sliders
        MiscSliderRow("Duty Cycle", "DutyCycle", duty, 0.05f..0.95f, "%.0f%%".format(duty * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Smoothing", "Smooth", smooth, 0.0f..1.0f, "%.0f%%".format(smooth * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Mix", "Mix", mix, 0.0f..1.0f, "%.0f%%".format(mix * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
    }
}

@Composable
private fun TremoloSection(
    effect: EffectModel,
    effectTime: Long,
    projectBpm: Float,
    evalParam: (String, Float) -> Float,
    updateNumericParam: (String, Float) -> Unit,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?
) {
    val rateDiv = evalParam("TimeSignature", 2f).roundToInt().coerceIn(0, 8)
    val syncBpm = evalParam("SyncBpm", 1f) > 0.5f
    val freeRate = evalParam("Rate", 3.0f)
    val attack = evalParam("Attack", 0.15f)
    val decay = evalParam("Decay", 0.20f)
    val sustain = evalParam("Sustain", 0.60f)
    val release = evalParam("Release", 0.25f)
    val amount = evalParam("Amount", 0.85f)
    val lfoShape = evalParam("LfoShape", 0f).roundToInt().coerceIn(0, 4)
    val mix = evalParam("Mix", 1.0f)

    val cycleSeconds = if (syncBpm) {
        val beatSec = 60f / projectBpm.coerceIn(20f, 350f)
        when (rateDiv) {
            0 -> beatSec / 4f
            1 -> beatSec / 2f
            2 -> beatSec
            3 -> beatSec * 2f
            4 -> beatSec * 4f
            5 -> beatSec * 3f
            6 -> beatSec * 1.5f
            7 -> beatSec / 3f
            8 -> beatSec / 6f
            else -> beatSec
        }
    } else {
        1f / freeRate.coerceIn(0.1f, 30f)
    }
    val playbackPhase = ((effectTime / 1000f) / cycleSeconds.coerceAtLeast(0.01f)) % 1f

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // GPU Wave Visualizer
        Text("Waveform (GPU Rendered)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        TremoloWaveVisualizerGpu(
            attack = attack,
            decay = decay,
            sustain = sustain,
            release = release,
            depth = amount,
            lfoShape = lfoShape,
            playbackPhase = playbackPhase,
            modifier = Modifier.testTag("tremolo_gpu_visualizer")
        )

        // Time Signature / Rate Selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = syncBpm,
                onClick = { updateNumericParam("SyncBpm", if (syncBpm) 0f else 1f) },
                label = { Text("BPM Sync (${projectBpm.toInt()} BPM)") },
                leadingIcon = { Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("tremolo_bpm_sync")
            )
            Text(
                text = if (syncBpm) Tremolo.getRateDivisionLabel(rateDiv) else "%.2f Hz".format(freeRate),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (syncBpm) {
            // Beat Divisions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val divs = listOf("1/16", "1/8", "1/4", "1/2", "1/1", "3/4", "6/8", "1/8T", "1/16T")
                divs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = rateDiv == idx,
                        onClick = { updateNumericParam("TimeSignature", idx.toFloat()) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("tremolo_div_$idx")
                    )
                }
            }
        } else {
            MiscSliderRow("Rate", "Rate", freeRate, 0.1f..30.0f, "%.2f Hz".format(freeRate), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        }

        // LFO Shape
        Text("Envelope Shape", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val shapes = listOf("ADSR", "Sine", "Triangle", "Square", "Saw")
            shapes.forEachIndexed { idx, label ->
                FilterChip(
                    selected = lfoShape == idx,
                    onClick = { updateNumericParam("LfoShape", idx.toFloat()) },
                    label = { Text(label) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("tremolo_shape_$idx")
                )
            }
        }

        // ADSR Sliders
        Text("ADSR Envelope", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        MiscSliderRow("Attack", "Attack", attack, 0.01f..0.45f, "%.0f%%".format(attack * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Decay", "Decay", decay, 0.01f..0.45f, "%.0f%%".format(decay * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Sustain", "Sustain", sustain, 0.0f..1.0f, "%.0f%%".format(sustain * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Release", "Release", release, 0.01f..0.45f, "%.0f%%".format(release * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)

        // Depth and Mix
        MiscSliderRow("Amount", "Amount", amount, 0.0f..1.0f, "%.0f%%".format(amount * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Mix", "Mix", mix, 0.0f..1.0f, "%.0f%%".format(mix * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
    }
}

@Composable
private fun FlangerSection(
    effect: EffectModel,
    effectTime: Long,
    projectBpm: Float,
    evalParam: (String, Float) -> Float,
    updateNumericParam: (String, Float) -> Unit,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?
) {
    val rateDiv = evalParam("RateDivision", 3f).roundToInt().coerceIn(0, 6)
    val syncBpm = evalParam("SyncBpm", 1f) > 0.5f
    val lfoRate = evalParam("LfoRate", 0.35f)
    val lfoShape = evalParam("LfoShape", 0f).roundToInt().coerceIn(0, 3)
    val lfoAmount = evalParam("LfoAmount", 0.75f)
    val feedback = evalParam("Feedback", 0.65f)
    val delayMs = evalParam("Delay", 2.5f)
    val stereo = evalParam("Stereo", 0.5f)
    val mix = evalParam("Mix", 0.5f)

    val syncedHz = remember(projectBpm, rateDiv) {
        val beatSec = 60f / projectBpm.coerceIn(20f, 350f)
        val period = when (rateDiv) {
            0 -> beatSec * 16f
            1 -> beatSec * 8f
            2 -> beatSec * 4f
            3 -> beatSec * 2f
            4 -> beatSec
            5 -> beatSec / 2f
            6 -> beatSec / 4f
            else -> beatSec * 2f
        }
        1f / period.coerceAtLeast(0.01f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // LFO Rate & BPM Sync
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = syncBpm,
                onClick = { updateNumericParam("SyncBpm", if (syncBpm) 0f else 1f) },
                label = { Text("BPM Sync (${projectBpm.toInt()} BPM)") },
                leadingIcon = { Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("flanger_bpm_sync")
            )
            Text(
                text = if (syncBpm) "${Flanger.getDivisionLabel(rateDiv)} (%.2f Hz)".format(syncedHz) else "%.2f Hz".format(lfoRate),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (syncBpm) {
            // LFO Beat Divisions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val divs = listOf("4/1", "2/1", "1/1", "1/2", "1/4", "1/8", "1/16")
                divs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = rateDiv == idx,
                        onClick = { updateNumericParam("RateDivision", idx.toFloat()) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("flanger_div_$idx")
                    )
                }
            }
        } else {
            MiscSliderRow("LFO Rate", "LfoRate", lfoRate, 0.05f..20.0f, "%.2f Hz".format(lfoRate), effect, effectTime, { _, v -> updateNumericParam("LfoRate", v) }, onEffectUpdated, onSeek)
        }

        // LFO Shape
        Text("LFO Shape", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val shapes = listOf("Sine", "Triangle", "Square", "Saw")
            shapes.forEachIndexed { idx, label ->
                FilterChip(
                    selected = lfoShape == idx,
                    onClick = { updateNumericParam("LfoShape", idx.toFloat()) },
                    label = { Text(label) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flanger_shape_$idx")
                )
            }
        }

        // Sliders
        MiscSliderRow("LFO Amount", "LfoAmount", lfoAmount, 0.0f..1.0f, "%.0f%%".format(lfoAmount * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Feedback", "Feedback", feedback, -0.95f..0.95f, "%.0f%%".format(feedback * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Delay", "Delay", delayMs, 0.2f..15.0f, "%.1f ms".format(delayMs), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Stereo", "Stereo", stereo, 0.0f..1.0f, "%.0f°".format(stereo * 180f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Mix", "Mix", mix, 0.0f..1.0f, "%.0f%%".format(mix * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
    }
}

@Composable
private fun PhaserSection(
    effect: EffectModel,
    effectTime: Long,
    projectBpm: Float,
    evalParam: (String, Float) -> Float,
    updateNumericParam: (String, Float) -> Unit,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?
) {
    val rateDiv = evalParam("RateDivision", 3f).roundToInt().coerceIn(0, 6)
    val syncBpm = evalParam("SyncBpm", 1f) > 0.5f
    val lfoRate = evalParam("LfoRate", 0.5f)
    val lfoShape = evalParam("LfoShape", 0f).roundToInt().coerceIn(0, 3)
    val lfoAmount = evalParam("LfoAmount", 0.70f)
    val feedback = evalParam("Feedback", 0.60f)
    val freqHz = evalParam("Frequency", 1200f)
    val stereo = evalParam("Stereo", 0.5f)
    val mix = evalParam("Mix", 0.5f)

    val syncedHz = remember(projectBpm, rateDiv) {
        val beatSec = 60f / projectBpm.coerceIn(20f, 350f)
        val period = when (rateDiv) {
            0 -> beatSec * 16f
            1 -> beatSec * 8f
            2 -> beatSec * 4f
            3 -> beatSec * 2f
            4 -> beatSec
            5 -> beatSec / 2f
            6 -> beatSec / 4f
            else -> beatSec * 2f
        }
        1f / period.coerceAtLeast(0.01f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // LFO Rate & BPM Sync
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = syncBpm,
                onClick = { updateNumericParam("SyncBpm", if (syncBpm) 0f else 1f) },
                label = { Text("BPM Sync (${projectBpm.toInt()} BPM)") },
                leadingIcon = { Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("phaser_bpm_sync")
            )
            Text(
                text = if (syncBpm) "${Phaser.getDivisionLabel(rateDiv)} (%.2f Hz)".format(syncedHz) else "%.2f Hz".format(lfoRate),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (syncBpm) {
            // LFO Beat Divisions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val divs = listOf("4/1", "2/1", "1/1", "1/2", "1/4", "1/8", "1/16")
                divs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = rateDiv == idx,
                        onClick = { updateNumericParam("RateDivision", idx.toFloat()) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("phaser_div_$idx")
                    )
                }
            }
        } else {
            MiscSliderRow("LFO Rate", "LfoRate", lfoRate, 0.05f..20.0f, "%.2f Hz".format(lfoRate), effect, effectTime, { _, v -> updateNumericParam("LfoRate", v) }, onEffectUpdated, onSeek)
        }

        // LFO Shape
        Text("LFO Shape", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val shapes = listOf("Sine", "Triangle", "Square", "Saw")
            shapes.forEachIndexed { idx, label ->
                FilterChip(
                    selected = lfoShape == idx,
                    onClick = { updateNumericParam("LfoShape", idx.toFloat()) },
                    label = { Text(label) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("phaser_shape_$idx")
                )
            }
        }

        // Sliders (Note: Frequency slider, not speed!)
        MiscSliderRow("LFO Amount", "LfoAmount", lfoAmount, 0.0f..1.0f, "%.0f%%".format(lfoAmount * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Feedback", "Feedback", feedback, -0.95f..0.95f, "%.0f%%".format(feedback * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Frequency", "Frequency", freqHz, 100f..6000f, "%.0f Hz".format(freqHz), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Stereo", "Stereo", stereo, 0.0f..1.0f, "%.0f°".format(stereo * 180f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Mix", "Mix", mix, 0.0f..1.0f, "%.0f%%".format(mix * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
    }
}

@Composable
private fun VibratoSection(
    effect: EffectModel,
    effectTime: Long,
    projectBpm: Float,
    evalParam: (String, Float) -> Float,
    updateNumericParam: (String, Float) -> Unit,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?
) {
    val rateDiv = evalParam("RateDivision", 3f).roundToInt().coerceIn(0, 5)
    val syncBpm = evalParam("SyncBpm", 1f) > 0.5f
    val lfoRate = evalParam("LfoRate", 5.0f)
    val lfoShape = evalParam("LfoShape", 0f).roundToInt().coerceIn(0, 3)
    val lfoAmount = evalParam("LfoAmount", 0.65f)
    val feedback = evalParam("Feedback", 0.20f)
    val pitchRange = evalParam("PitchRange", 1.0f)
    val mix = evalParam("Mix", 1.0f)

    val syncedHz = remember(projectBpm, rateDiv) {
        val beatSec = 60f / projectBpm.coerceIn(20f, 350f)
        val period = when (rateDiv) {
            0 -> beatSec * 4f
            1 -> beatSec * 2f
            2 -> beatSec
            3 -> beatSec / 2f
            4 -> beatSec / 4f
            5 -> beatSec / 8f
            else -> beatSec / 2f
        }
        1f / period.coerceAtLeast(0.01f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // LFO Rate & BPM Sync
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = syncBpm,
                onClick = { updateNumericParam("SyncBpm", if (syncBpm) 0f else 1f) },
                label = { Text("BPM Sync (${projectBpm.toInt()} BPM)") },
                leadingIcon = { Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("vibrato_bpm_sync")
            )
            Text(
                text = if (syncBpm) "${Vibrato.getDivisionLabel(rateDiv)} (%.2f Hz)".format(syncedHz) else "%.2f Hz".format(lfoRate),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (syncBpm) {
            // Beat Divisions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val divs = listOf("1/1", "1/2", "1/4", "1/8", "1/16", "1/32")
                divs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = rateDiv == idx,
                        onClick = { updateNumericParam("RateDivision", idx.toFloat()) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("vibrato_div_$idx")
                    )
                }
            }
        } else {
            MiscSliderRow("LFO Rate", "LfoRate", lfoRate, 0.1f..25.0f, "%.2f Hz".format(lfoRate), effect, effectTime, { _, v -> updateNumericParam("LfoRate", v) }, onEffectUpdated, onSeek)
        }

        // LFO Shape
        Text("LFO Shape", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val shapes = listOf("Sine", "Triangle", "Square", "Saw")
            shapes.forEachIndexed { idx, label ->
                FilterChip(
                    selected = lfoShape == idx,
                    onClick = { updateNumericParam("LfoShape", idx.toFloat()) },
                    label = { Text(label) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vibrato_shape_$idx")
                )
            }
        }

        // Sliders (Pitch Range slider!)
        MiscSliderRow("LFO Amount", "LfoAmount", lfoAmount, 0.0f..1.0f, "%.0f%%".format(lfoAmount * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Feedback", "Feedback", feedback, 0.0f..0.90f, "%.0f%%".format(feedback * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Pitch Range", "PitchRange", pitchRange, 0.1f..3.0f, "%.1f semitones".format(pitchRange), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Mix", "Mix", mix, 0.0f..1.0f, "%.0f%%".format(mix * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
    }
}

@Composable
private fun MiscSliderRow(
    label: String,
    paramKey: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    effect: EffectModel,
    effectTime: Long,
    onValueChange: (String, Float) -> Unit,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?
) {
    val kfList = effect.params[paramKey] ?: listOf(Keyframe(0L, value))
    val activeKf = kfList.firstOrNull { abs(it.timeMs - effectTime) <= 75L }
    val hasKeyframeAtCursor = activeKf != null
    var editingKeyframe by remember { mutableStateOf<Keyframe<Float>?>(null) }

    if (editingKeyframe != null) {
        SpeedCurveGraphEditorDialog(
            curve = editingKeyframe!!.curve,
            onCurveSelected = { newCurve ->
                val newKfList = updateKeyframeCurve(kfList, editingKeyframe!!.timeMs, newCurve)
                val newParams = effect.params.toMutableMap()
                newParams[paramKey] = newKfList
                onEffectUpdated(effect.copy(params = newParams))
                editingKeyframe = null
            },
            onDismiss = { editingKeyframe = null }
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val inferredUnit = when {
                    valueText.endsWith("%") -> "%"
                    valueText.endsWith("°") -> "°"
                    valueText.endsWith("Hz") -> "Hz"
                    valueText.endsWith("ms") -> "ms"
                    valueText.endsWith("semitones") -> "st"
                    else -> ""
                }
                val inferredMult = when (inferredUnit) {
                    "%" -> 100f
                    "°" -> 180f
                    else -> 1f
                }
                TypeableValueChip(
                    value = value.coerceIn(range.start, range.endInclusive),
                    label = label,
                    range = range,
                    unit = inferredUnit,
                    formattedText = valueText,
                    displayMultiplier = inferredMult,
                    onValueCommitted = { newVal -> onValueChange(paramKey, newVal) }
                )
                if (hasKeyframeAtCursor && kfList.size > 1) {
                    IconButton(
                        onClick = { editingKeyframe = activeKf },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("kf_curve_${paramKey.lowercase()}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Timeline,
                            contentDescription = "Edit $label curve",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        val newKfList = if (hasKeyframeAtCursor && kfList.size > 1) {
                            deleteKeyframe(kfList, activeKf!!.timeMs)
                        } else {
                            toggleKeyframe(kfList, effectTime, value)
                        }
                        val newParams = effect.params.toMutableMap()
                        newParams[paramKey] = newKfList
                        onEffectUpdated(effect.copy(params = newParams))
                    },
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("kf_toggle_${paramKey.lowercase()}")
                ) {
                    Icon(
                        imageVector = if (hasKeyframeAtCursor) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                        contentDescription = "Keyframe $label",
                        tint = if (hasKeyframeAtCursor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        SnappingSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = { onValueChange(paramKey, it) },
            valueRange = range,
            paramName = paramKey,
            modifier = Modifier.fillMaxWidth().testTag("slider_${paramKey.lowercase()}")
        )
    }
}

@Composable
private fun ChorusFlangerSection(
    effect: EffectModel,
    effectTime: Long,
    projectBpm: Float,
    evalParam: (String, Float) -> Float,
    updateNumericParam: (String, Float) -> Unit,
    onEffectUpdated: (EffectModel) -> Unit,
    onSeek: ((Long) -> Unit)?
) {
    val mode = evalParam("Mode", 0f).roundToInt().coerceIn(0, 2)
    val inputDb = evalParam("InputGain", 0f)
    val outputDb = evalParam("OutputGain", 0f)
    val rateDiv = evalParam("RateDivision", 3f).roundToInt().coerceIn(0, 6)
    val syncBpm = evalParam("SyncBpm", 0f) > 0.5f
    val lfoRate = evalParam("LfoRate", 0.8f)
    val depth = evalParam("Depth", 0.5f)
    val phaseDeg = evalParam("Phase", 45f)
    val feedback = evalParam("Feedback", 0f)
    val mix = evalParam("Mix", 0.5f)
    val lowCut = evalParam("LowCut", 20f)

    val syncedHz = remember(projectBpm, rateDiv) {
        val beatSec = 60f / projectBpm.coerceIn(20f, 350f)
        val period = when (rateDiv) {
            0 -> beatSec * 16f
            1 -> beatSec * 8f
            2 -> beatSec * 4f
            3 -> beatSec * 2f
            4 -> beatSec
            5 -> beatSec / 2f
            6 -> beatSec / 4f
            else -> beatSec * 2f
        }
        1f / period.coerceAtLeast(0.01f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Mode selector
        Text("Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val modes = listOf("Stereo Chorus", "Flanger", "Ensemble")
            modes.forEachIndexed { idx, label ->
                FilterChip(
                    selected = mode == idx,
                    onClick = { updateNumericParam("Mode", idx.toFloat()) },
                    label = { Text(label) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chorus_flanger_mode_$idx")
                )
            }
        }

        // LFO Rate & BPM Sync
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = syncBpm,
                onClick = { updateNumericParam("SyncBpm", if (syncBpm) 0f else 1f) },
                label = { Text("BPM Sync (${projectBpm.toInt()} BPM)") },
                leadingIcon = { Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("chorus_flanger_bpm_sync")
            )
            Text(
                text = if (syncBpm) "${Flanger.getDivisionLabel(rateDiv)} (%.2f Hz)".format(syncedHz) else "%.2f Hz".format(lfoRate),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        if (syncBpm) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val divs = listOf("4/1", "2/1", "1/1", "1/2", "1/4", "1/8", "1/16")
                divs.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = rateDiv == idx,
                        onClick = { updateNumericParam("RateDivision", idx.toFloat()) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("chorus_flanger_div_$idx")
                    )
                }
            }
        } else {
            MiscSliderRow("Rate", "LfoRate", lfoRate, 0.05f..20.0f, "%.2f Hz".format(lfoRate), effect, effectTime, { _, v -> updateNumericParam("LfoRate", v) }, onEffectUpdated, onSeek)
        }

        MiscSliderRow("Depth", "Depth", depth, 0.0f..1.0f, "%.0f%%".format(depth * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Phase", "Phase", phaseDeg, 0.0f..180.0f, "%.0f°".format(phaseDeg), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Feedback", "Feedback", feedback, -0.95f..0.95f, "%.0f%%".format(feedback * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Mix", "Mix", mix, 0.0f..1.0f, "%.0f%%".format(mix * 100f), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Low Cut", "LowCut", lowCut, 20.0f..1000.0f, if (lowCut <= 21f) "Off" else "%.0f Hz".format(lowCut), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Input Gain", "InputGain", inputDb, -24.0f..12.0f, "%.1f dB".format(inputDb), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
        MiscSliderRow("Output Gain", "OutputGain", outputDb, -24.0f..12.0f, "%.1f dB".format(outputDb), effect, effectTime, updateNumericParam, onEffectUpdated, onSeek)
    }
}
