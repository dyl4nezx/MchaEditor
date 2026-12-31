package com.dylnezx.matcha.animator.ui.editor.keyframe

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator

data class AnimatableLayerTrack(
    val key: String,
    val label: String,
    val keyframes: List<Keyframe<Float>>,
    val isLayerLocalTime: Boolean,
    val updateLayer: (Layer, List<Keyframe<Float>>) -> Layer
)

private fun copyLayerWithTransform(layer: Layer, newTransform: Transform): Layer {
    return when (layer) {
        is MediaLayer -> layer.copy(transform = newTransform)
        is ShapeLayer -> layer.copy(transform = newTransform)
        is TextLayer -> layer.copy(transform = newTransform)
        is AudioLayer -> layer.copy(transform = newTransform)
        is MidiNoteLayer -> layer.copy(transform = newTransform)
        is Model3DLayer -> layer.copy(transform = newTransform)
        is GroupLayer -> layer.copy(transform = newTransform)
    }
}

private fun copyLayerWithEffects(layer: Layer, newEffects: List<EffectModel>): Layer {
    return when (layer) {
        is MediaLayer -> layer.copy(effects = newEffects)
        is ShapeLayer -> layer.copy(effects = newEffects)
        is TextLayer -> layer.copy(effects = newEffects)
        is AudioLayer -> layer.copy(effects = newEffects)
        is MidiNoteLayer -> layer.copy(effects = newEffects)
        is Model3DLayer -> layer.copy(effects = newEffects)
        is GroupLayer -> layer.copy(effects = newEffects)
    }
}

fun collectLayerAnimatableTracks(layer: Layer): List<AnimatableLayerTrack> {
    val tracks = mutableListOf<AnimatableLayerTrack>()

    tracks.add(
        AnimatableLayerTrack("transform:positionX", "Position X", layer.transform.positionX, true) { l, kfs ->
            copyLayerWithTransform(l, l.transform.copy(positionX = kfs, animatedProperties = l.transform.animatedProperties + "position"))
        }
    )
    tracks.add(
        AnimatableLayerTrack("transform:positionY", "Position Y", layer.transform.positionY, true) { l, kfs ->
            copyLayerWithTransform(l, l.transform.copy(positionY = kfs, animatedProperties = l.transform.animatedProperties + "position"))
        }
    )
    tracks.add(
        AnimatableLayerTrack("transform:scaleX", "Scale X", layer.transform.scaleX, true) { l, kfs ->
            copyLayerWithTransform(l, l.transform.copy(scaleX = kfs, animatedProperties = l.transform.animatedProperties + "scale"))
        }
    )
    tracks.add(
        AnimatableLayerTrack("transform:scaleY", "Scale Y", layer.transform.scaleY, true) { l, kfs ->
            copyLayerWithTransform(l, l.transform.copy(scaleY = kfs, animatedProperties = l.transform.animatedProperties + "scale"))
        }
    )
    tracks.add(
        AnimatableLayerTrack("transform:rotation", "Rotation", layer.transform.rotation, true) { l, kfs ->
            copyLayerWithTransform(l, l.transform.copy(rotation = kfs, animatedProperties = l.transform.animatedProperties + "rotation"))
        }
    )
    tracks.add(
        AnimatableLayerTrack("transform:opacity", "Opacity", layer.transform.opacity, true) { l, kfs ->
            copyLayerWithTransform(l, l.transform.copy(opacity = kfs, animatedProperties = l.transform.animatedProperties + "opacity"))
        }
    )

    if (layer is ShapeLayer) {
        layer.shapeParams.forEach { (paramName, kfs) ->
            tracks.add(
                AnimatableLayerTrack("shape:$paramName", "Shape • $paramName", kfs, true) { l, updated ->
                    if (l is ShapeLayer) {
                        val map = l.shapeParams.toMutableMap()
                        map[paramName] = updated
                        l.copy(shapeParams = map)
                    } else l
                }
            )
        }
    }

    if (layer is Model3DLayer) {
        tracks.add(
            AnimatableLayerTrack("3d:rotX", "3D Rot X", layer.rotX, true) { l, kfs ->
                if (l is Model3DLayer) l.copy(rotX = kfs, animated3DProperties = l.animated3DProperties + "rotX") else l
            }
        )
        tracks.add(
            AnimatableLayerTrack("3d:rotY", "3D Rot Y", layer.rotY, true) { l, kfs ->
                if (l is Model3DLayer) l.copy(rotY = kfs, animated3DProperties = l.animated3DProperties + "rotY") else l
            }
        )
        tracks.add(
            AnimatableLayerTrack("3d:rotZ", "3D Rot Z", layer.rotZ, true) { l, kfs ->
                if (l is Model3DLayer) l.copy(rotZ = kfs, animated3DProperties = l.animated3DProperties + "rotZ") else l
            }
        )
        tracks.add(
            AnimatableLayerTrack("3d:modelScale", "3D Scale", layer.modelScale, true) { l, kfs ->
                if (l is Model3DLayer) l.copy(modelScale = kfs, animated3DProperties = l.animated3DProperties + "modelScale") else l
            }
        )
    }

    layer.effects.forEach { effect ->
        effect.params.forEach { (paramName, kfs) ->
            tracks.add(
                AnimatableLayerTrack("effect:${effect.id}:$paramName", "${effect.type} • $paramName", kfs, true) { l, updated ->
                    val updatedEffects = l.effects.map { eff ->
                        if (eff.id == effect.id) {
                            val newParams = eff.params.toMutableMap()
                            newParams[paramName] = updated
                            eff.copy(params = newParams)
                        } else eff
                    }
                    copyLayerWithEffects(l, updatedEffects)
                }
            )
        }
    }

    return tracks
}

/**
 * Extracts unique project-space timestamps (ms) for keyframe diamonds on the timeline track bar.
 */
fun extractLayerKeyframeTimesMs(layer: Layer): List<Long> {
    val times = mutableSetOf<Long>()
    collectLayerAnimatableTracks(layer).forEach { track ->
        if (track.keyframes.size > 1) {
            track.keyframes.forEach { kf ->
                val projectMs = if (track.isLayerLocalTime) layer.startTimeMs + kf.timeMs else kf.timeMs
                times.add(projectMs)
            }
        }
    }
    if (layer is ShapeLayer && layer.bezierPathKeyframes.size > 1) {
        layer.bezierPathKeyframes.forEach { kf ->
            times.add(layer.startTimeMs + kf.timeMs)
        }
    }
    return times.sorted()
}

@Composable
fun TimelineLayerCurveEditorDialog(
    layer: Layer,
    currentTimeMs: Long,
    onLayerUpdated: (Layer) -> Unit,
    onDismiss: () -> Unit
) {
    val allTracks = remember(layer) { collectLayerAnimatableTracks(layer) }
    val animatedTracks = remember(allTracks) { allTracks.filter { it.keyframes.size >= 2 } }
    val displayTracks = if (animatedTracks.isNotEmpty()) animatedTracks else allTracks

    var selectedTrackKey by remember(layer.id) {
        mutableStateOf(displayTracks.firstOrNull()?.key ?: "")
    }
    val selectedTrack = displayTracks.find { it.key == selectedTrackKey } ?: displayTracks.firstOrNull()

    val sortedKeyframes = remember(selectedTrack) {
        selectedTrack?.keyframes?.sortedBy { it.timeMs } ?: emptyList()
    }

    // Segment index i represents transition from sortedKeyframes[i] -> sortedKeyframes[i + 1]
    val defaultSegIdx = remember(sortedKeyframes, currentTimeMs, layer.startTimeMs) {
        if (sortedKeyframes.size < 2) 0
        else {
            val lookupMs = if (selectedTrack?.isLayerLocalTime == true) {
                (currentTimeMs - layer.startTimeMs).coerceAtLeast(0L)
            } else currentTimeMs
            val matching = (0 until sortedKeyframes.size - 1).firstOrNull { idx ->
                lookupMs in sortedKeyframes[idx].timeMs..sortedKeyframes[idx + 1].timeMs
            }
            matching ?: 0
        }
    }
    var selectedSegmentIndex by remember(selectedTrackKey, sortedKeyframes.size) {
        mutableIntStateOf(defaultSegIdx)
    }
    val clampedSegIdx = selectedSegmentIndex.coerceIn(0, (sortedKeyframes.size - 2).coerceAtLeast(0))

    val activeCurve = if (sortedKeyframes.size >= 2) {
        sortedKeyframes[clampedSegIdx].curve
    } else {
        SpeedCurve(SpeedCurve.Type.LINEAR)
    }

    SpeedCurveGraphEditorDialog(
        curve = activeCurve,
        title = "Timeline Easing • ${layer.name}",
        headerContent = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Property Selector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    displayTracks.forEach { track ->
                        val isAnimated = track.keyframes.size >= 2
                        FilterChip(
                            selected = selectedTrack?.key == track.key,
                            onClick = { selectedTrackKey = track.key },
                            label = {
                                Text(
                                    text = if (isAnimated) "${track.label} (${track.keyframes.size})" else track.label,
                                    fontSize = 11.sp
                                )
                            },
                            modifier = Modifier.testTag("timeline_curve_prop_${track.key}")
                        )
                    }
                }

                // Transition segment selector OR quick keyframe transition creator
                if (selectedTrack != null && sortedKeyframes.size >= 2) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Transition:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        for (i in 0 until sortedKeyframes.size - 1) {
                            val k0 = sortedKeyframes[i]
                            val k1 = sortedKeyframes[i + 1]
                            val t0Sec = String.format("%.2fs", k0.timeMs / 1000f)
                            val t1Sec = String.format("%.2fs", k1.timeMs / 1000f)
                            FilterChip(
                                selected = clampedSegIdx == i,
                                onClick = { selectedSegmentIndex = i },
                                label = { Text("$t0Sec → $t1Sec", fontSize = 11.sp) },
                                modifier = Modifier.testTag("timeline_curve_segment_$i")
                            )
                        }
                    }
                } else if (selectedTrack != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Add 2 keyframes on ${selectedTrack.label} to animate transitions",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = {
                                    val baseMs = if (selectedTrack.isLayerLocalTime) 0L else layer.startTimeMs
                                    val targetLocalMs = if (currentTimeMs > layer.startTimeMs + 100L) {
                                        (currentTimeMs - layer.startTimeMs).coerceAtMost(layer.durationMs)
                                    } else {
                                        kotlin.math.min(1000L, layer.durationMs.coerceAtLeast(250L))
                                    }
                                    val endMs = baseMs + targetLocalMs
                                    val curVal = KeyframeInterpolator.evaluateFloat(selectedTrack.keyframes, baseMs, 0f)
                                    val newKfs = listOf(
                                        Keyframe(baseMs, curVal, activeCurve),
                                        Keyframe(endMs, curVal, SpeedCurve(SpeedCurve.Type.LINEAR))
                                    )
                                    onLayerUpdated(selectedTrack.updateLayer(layer, newKfs))
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .height(30.dp)
                                    .testTag("create_transition_keyframes_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add Keyframes", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        },
        onCurveSelected = { newCurve ->
            val track = selectedTrack ?: return@SpeedCurveGraphEditorDialog
            if (sortedKeyframes.size >= 2) {
                val targetKf = sortedKeyframes[clampedSegIdx]
                val updatedKfs = sortedKeyframes.map { kf ->
                    if (kf.timeMs == targetKf.timeMs) kf.copy(curve = newCurve) else kf
                }
                onLayerUpdated(track.updateLayer(layer, updatedKfs))
            } else {
                // Auto-create a transition pair if user hits Apply directly
                val baseMs = if (track.isLayerLocalTime) 0L else layer.startTimeMs
                val endOffsetMs = kotlin.math.min(1000L, layer.durationMs.coerceAtLeast(250L))
                val curVal = KeyframeInterpolator.evaluateFloat(track.keyframes, baseMs, 0f)
                val newKfs = listOf(
                    Keyframe(baseMs, curVal, newCurve),
                    Keyframe(baseMs + endOffsetMs, curVal, SpeedCurve(SpeedCurve.Type.LINEAR))
                )
                onLayerUpdated(track.updateLayer(layer, newKfs))
            }
        },
        onDismiss = onDismiss
    )
}
