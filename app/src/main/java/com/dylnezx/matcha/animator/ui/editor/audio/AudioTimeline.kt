package com.dylnezx.matcha.animator.ui.editor.audio

import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.engine.AudioEffectRegistry
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.engine.audio.WaveformGenerator
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.transform.updateOrInsertKeyframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AudioTimeline(
    layer: AudioLayer,
    onLayerUpdated: (AudioLayer) -> Unit,
    durationMs: Long = 5000L
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var waveformPoints by remember { mutableStateOf<FloatArray>(FloatArray(0)) }
    var showEffectPicker by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(layer.uri) {
        var player: MediaPlayer? = null
        if (layer.uri.isNotBlank()) {
            try {
                player = MediaPlayer().apply {
                    setDataSource(context, Uri.parse(layer.uri))
                    prepareAsync()
                    setOnCompletionListener {
                        isPlaying = false
                    }
                }
                mediaPlayer = player
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        onDispose {
            try {
                player?.stop()
                player?.release()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            mediaPlayer = null
        }
    }

    LaunchedEffect(layer.uri) {
        if (layer.uri.isNotBlank()) {
            withContext(Dispatchers.IO) {
                try {
                    val decoder = AudioDecoder(context)
                    val points = decoder.generateWaveform(Uri.parse(layer.uri), 100)
                    if (points.isNotEmpty()) {
                        waveformPoints = points
                    } else {
                        // Synthetic waveform for preview if decode fails
                        val dummy = FloatArray(100) { i ->
                            val s = kotlin.math.sin(i * 0.2).toFloat()
                            (kotlin.math.abs(s) * 0.7f + 0.1f).coerceIn(0.1f, 0.9f)
                        }
                        waveformPoints = dummy
                    }
                } catch (e: Exception) {
                    val dummy = FloatArray(100) { i ->
                        val s = kotlin.math.sin(i * 0.2).toFloat()
                        (kotlin.math.abs(s) * 0.7f + 0.1f).coerceIn(0.1f, 0.9f)
                    }
                    waveformPoints = dummy
                }
            }
        }
    }

    if (showEffectPicker) {
        AudioEffectPicker(
            onEffectSelected = { effectType ->
                val newEffect = EffectModel(
                    id = "audio_effect_${System.currentTimeMillis()}",
                    type = effectType,
                    params = AudioEffectRegistry.getDefaultParamsForEffect(effectType).mapValues { (_, v) -> listOf(Keyframe(0L, v)) }
                )
                onLayerUpdated(layer.copy(effects = layer.effects + newEffect))
                showEffectPicker = false
            },
            onDismiss = { showEffectPicker = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Track Header & Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(layer.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "URI: ${layer.uri.takeLast(30)}", 
                    style = MaterialTheme.typography.bodySmall, 
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(
                onClick = {
                    mediaPlayer?.let { player ->
                        if (isPlaying) {
                            player.pause()
                            isPlaying = false
                        } else {
                            player.start()
                            isPlaying = true
                        }
                    }
                },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = MaterialTheme.colorScheme.onPrimary
                )
            }
        }

        // Waveform Visualizer
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .height(90.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(modifier = Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                val primaryColor = MaterialTheme.colorScheme.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val centerY = h / 2f

                    if (waveformPoints.isEmpty()) {
                        drawLine(
                            color = primaryColor.copy(alpha = 0.5f),
                            start = Offset(0f, centerY),
                            end = Offset(w, centerY),
                            strokeWidth = 3f
                        )
                    } else {
                        val barSpacing = w / waveformPoints.size
                        waveformPoints.forEachIndexed { index, amp ->
                            val x = index * barSpacing + barSpacing / 2f
                            val barHeight = (amp * (h - 16f)).coerceAtLeast(4f)
                            drawLine(
                                color = primaryColor,
                                start = Offset(x, centerY - barHeight / 2f),
                                end = Offset(x, centerY + barHeight / 2f),
                                strokeWidth = (barSpacing * 0.7f).coerceIn(2f, 6f),
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
            }
        }

        // Effects Section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Audio DSP Effects", style = MaterialTheme.typography.titleMedium)
            }
            FilledTonalButton(onClick = { showEffectPicker = true }) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Add Effect")
            }
        }

        if (layer.effects.isEmpty()) {
            Text(
                "No audio effects applied yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            layer.effects.forEach { effect ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(effect.type, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            IconButton(
                                onClick = {
                                    val newEffects = layer.effects.filter { it.id != effect.id }
                                    onLayerUpdated(layer.copy(effects = newEffects))
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = MaterialTheme.colorScheme.error)
                            }
                        }

                        effect.params.forEach { (paramName, kfList) ->
                            val paramValue = KeyframeInterpolator.evaluateFloat(kfList, 0L, 0f)
                            val (minVal, maxVal) = when (paramName) {
                                "Volume", "Mix", "Feedback", "Damping", "Drive", "Tone", "Depth", "Amount" -> 0f to 1f
                                "Cutoff", "Center", "LowCut", "HighCut" -> 20f to 20000f
                                "Delay" -> 0.01f to 2f
                                "Pitch" -> 0.2f to 3f
                                "Semitones", "Shift" -> -24f to 24f
                                "Bits" -> 2f to 16f
                                "Downsample" -> 1f to 32f
                                "ModFreq" -> 1f to 500f
                                else -> 0f to 10f
                            }
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(paramName, style = MaterialTheme.typography.bodySmall)
                                    TypeableValueChip(
                                        value = paramValue.coerceIn(minVal, maxVal),
                                        label = paramName,
                                        range = minVal..maxVal,
                                        formattedText = String.format("%.2f", paramValue),
                                        onValueCommitted = { newVal ->
                                            val updatedKf = updateOrInsertKeyframe(kfList, 0L, newVal)
                                            val newMap = effect.params.toMutableMap()
                                            newMap[paramName] = updatedKf
                                            val updatedEffect = effect.copy(params = newMap)
                                            val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                            onLayerUpdated(layer.copy(effects = newEffects))
                                        }
                                    )
                                }
                                SnappingSlider(
                                    value = paramValue.coerceIn(minVal, maxVal),
                                    onValueChange = { newVal ->
                                        val updatedKf = updateOrInsertKeyframe(kfList, 0L, newVal)
                                        val newMap = effect.params.toMutableMap()
                                        newMap[paramName] = updatedKf
                                        val updatedEffect = effect.copy(params = newMap)
                                        val newEffects = layer.effects.map { if (it.id == effect.id) updatedEffect else it }
                                        onLayerUpdated(layer.copy(effects = newEffects))
                                    },
                                    valueRange = minVal..maxVal,
                                    paramName = paramName,
                                    modifier = Modifier.height(32.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
