package com.dylnezx.matcha.animator.ui.editor.audio

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.engine.audio.VoiceAudioRecorder

enum class TimelineVoiceRecordPhase {
    IDLE,
    NEEDS_PERMISSION,
    WAITING_FOR_PLAYBACK,
    RECORDING,
    REVIEW
}

data class TimelineVoiceRecordUiState(
    val phase: TimelineVoiceRecordPhase = TimelineVoiceRecordPhase.IDLE,
    val startTimeMs: Long = 0L,
    val elapsedMs: Long = 0L,
    val amplitude: Float = 0f,
    val waveformBars: List<Float> = emptyList(),
    val layerName: String = "Voice 1",
    val errorMessage: String? = null,
    val isPreviewPlaying: Boolean = false
) {
    val isActiveOnTimeline: Boolean
        get() = phase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK ||
            phase == TimelineVoiceRecordPhase.RECORDING ||
            phase == TimelineVoiceRecordPhase.REVIEW

    val isCapturingOrArming: Boolean
        get() = phase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK ||
            phase == TimelineVoiceRecordPhase.RECORDING

    val hasValidRecording: Boolean
        get() = phase == TimelineVoiceRecordPhase.REVIEW && elapsedMs > 50L
}

@Composable
fun TimelineVoiceRecordBar(
    state: TimelineVoiceRecordUiState,
    onLayerNameChange: (String) -> Unit,
    onRequestPermission: () -> Unit,
    onStop: () -> Unit,
    onPreviewToggle: () -> Unit,
    onRetake: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("timeline_voice_record_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (state.phase) {
                TimelineVoiceRecordPhase.IDLE -> Unit

                TimelineVoiceRecordPhase.NEEDS_PERMISSION -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Allow microphone to record on timeline",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onDiscard,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("timeline_voice_cancel_permission_button")
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = onRequestPermission,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("timeline_voice_grant_permission_button")
                        ) {
                            Text("Allow", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK,
                TimelineVoiceRecordPhase.RECORDING -> {
                    val isSyncing = state.phase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK
                    val pulseTransition = rememberInfiniteTransition(label = "rec_dot_pulse")
                    val dotAlpha by pulseTransition.animateFloat(
                        initialValue = 1f,
                        targetValue = 0.25f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 550),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "rec_dot_alpha"
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Pulsing REC pill
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            MaterialTheme.colorScheme.error.copy(
                                                alpha = if (isSyncing) 0.55f else dotAlpha
                                            )
                                        )
                                )
                                Text(
                                    text = if (isSyncing) "SYNC" else "REC",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }

                        // Timer
                        Text(
                            text = VoiceAudioRecorder.formatVoiceElapsedTime(state.elapsedMs),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("timeline_voice_timer")
                        )

                        // Live mic level mini-waveform
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .testTag("timeline_voice_level_meter")
                        ) {
                            val barColor = MaterialTheme.colorScheme.error
                            val bars = state.waveformBars.takeLast(24)
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                val cy = size.height / 2f
                                if (bars.isEmpty()) {
                                    drawLine(
                                        color = barColor.copy(alpha = 0.35f),
                                        start = Offset(0f, cy),
                                        end = Offset(size.width, cy),
                                        strokeWidth = 2.5f
                                    )
                                } else {
                                    val count = 24
                                    val step = size.width / count
                                    val offset = count - bars.size
                                    bars.forEachIndexed { idx, amp ->
                                        val x = (offset + idx) * step + step / 2f
                                        val bh = (amp * size.height).coerceIn(3f, size.height)
                                        drawLine(
                                            color = barColor,
                                            start = Offset(x, cy - bh / 2f),
                                            end = Offset(x, cy + bh / 2f),
                                            strokeWidth = (step * 0.58f).coerceIn(2f, 5f),
                                            cap = StrokeCap.Round
                                        )
                                    }
                                }
                            }
                        }

                        IconButton(
                            onClick = onDiscard,
                            modifier = Modifier.testTag("timeline_voice_discard_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Discard recording",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        FilledIconButton(
                            onClick = onStop,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("timeline_voice_stop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop recording",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isSyncing) {
                                "Starting timeline at ${VoiceAudioRecorder.formatVoiceElapsedTime(state.startTimeMs)}..."
                            } else {
                                "Recording \"${state.layerName}\" from ${VoiceAudioRecorder.formatVoiceElapsedTime(state.startTimeMs)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.errorMessage != null) {
                            Text(
                                text = state.errorMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                TimelineVoiceRecordPhase.REVIEW -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = state.layerName,
                            onValueChange = onLayerNameChange,
                            label = { Text("Clip Name", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("timeline_voice_name_input")
                        )
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = VoiceAudioRecorder.formatVoiceElapsedTime(state.elapsedMs),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("timeline_voice_timer")
                            )
                            Text(
                                text = "@ ${VoiceAudioRecorder.formatVoiceElapsedTime(state.startTimeMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (state.errorMessage != null) {
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = onDiscard,
                            modifier = Modifier.testTag("timeline_voice_discard_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Discard recording",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }

                        if (state.hasValidRecording) {
                            FilledTonalIconButton(
                                onClick = onPreviewToggle,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("timeline_voice_preview_button")
                            ) {
                                Icon(
                                    imageVector = if (state.isPreviewPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (state.isPreviewPlaying) "Pause preview" else "Preview recording"
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onRetake,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("timeline_voice_retake_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Retake", maxLines = 1)
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        Button(
                            onClick = onSave,
                            enabled = state.hasValidRecording,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("timeline_voice_save_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
