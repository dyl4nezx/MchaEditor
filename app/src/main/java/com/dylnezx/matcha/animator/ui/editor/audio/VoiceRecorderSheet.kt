package com.dylnezx.matcha.animator.ui.editor.audio

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.dylnezx.matcha.animator.engine.audio.AudioDspPlayer
import com.dylnezx.matcha.animator.engine.audio.VoiceAudioRecorder
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceRecorderSheet(
    defaultLayerName: String = "Voice Recording",
    onSaveRecording: (uriString: String, layerName: String, durationMs: Long) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var layerName by remember { mutableStateOf(defaultLayerName) }
    var isPreviewPlaying by remember { mutableStateOf(false) }

    val recorder = remember { VoiceAudioRecorder(context) }
    val isRecording by recorder.isRecording.collectAsState()
    val elapsedMs by recorder.elapsedMs.collectAsState()
    val waveformBars by recorder.waveformBars.collectAsState()
    val recordedFile by recorder.recordedFile.collectAsState()
    val errorMsg by recorder.errorMessage.collectAsState()

    val previewPlayer = remember {
        AudioDspPlayer(context).apply {
            setListeners(
                onPlayState = { playing -> isPreviewPlaying = playing },
                onPosition = { _ -> }
            )
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
    }

    DisposableEffect(Unit) {
        onDispose {
            recorder.release()
            previewPlayer.release()
        }
    }

    val hasValidRecording = !isRecording && recordedFile != null && recordedFile!!.exists() && elapsedMs > 50L

    ModalBottomSheet(
        onDismissRequest = {
            recorder.discardRecording()
            onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("voice_recorder_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Voice Recorder", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                IconButton(
                    onClick = {
                        recorder.discardRecording()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("voice_record_discard_button")
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Discard and close")
                }
            }

            if (!hasAudioPermission) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Microphone permission is required to record vocals directly into your timeline.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Button(
                            onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("voice_grant_permission_button")
                        ) {
                            Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Allow Microphone")
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = layerName,
                    onValueChange = { layerName = it },
                    label = { Text("Clip Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_record_name_input")
                )

                val secs = (elapsedMs / 1000L).toInt()
                val mins = secs / 60
                val remSecs = secs % 60
                val tenths = ((elapsedMs % 1000L) / 100L).toInt()
                Text(
                    text = String.format("%02d:%02d.%d", mins, remSecs, tenths),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("voice_record_timer")
                )

                // Live Waveform Visualizer
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .testTag("voice_record_waveform")
                ) {
                    val activeColor = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
                        val w = size.width
                        val h = size.height
                        val cy = h / 2f
                        if (waveformBars.isEmpty()) {
                            drawLine(
                                color = activeColor.copy(alpha = 0.35f),
                                start = Offset(0f, cy),
                                end = Offset(w, cy),
                                strokeWidth = 3f
                            )
                        } else {
                            val maxBars = 80
                            val step = w / maxBars
                            val offsetStart = maxBars - waveformBars.size
                            waveformBars.forEachIndexed { idx, amp ->
                                val x = (offsetStart + idx) * step + step / 2f
                                val barH = (amp * h).coerceIn(4f, h)
                                drawLine(
                                    color = activeColor,
                                    start = Offset(x, cy - barH / 2f),
                                    end = Offset(x, cy + barH / 2f),
                                    strokeWidth = (step * 0.65f).coerceIn(2f, 7f),
                                    cap = StrokeCap.Round
                                )
                            }
                        }
                    }
                }

                if (errorMsg != null) {
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // Transport Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasValidRecording) {
                        OutlinedButton(
                            onClick = {
                                previewPlayer.pause()
                                recorder.discardRecording()
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("voice_record_retake_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retake")
                        }
                    }

                    FilledIconButton(
                        onClick = {
                            if (isRecording) {
                                recorder.stopRecording()
                            } else {
                                previewPlayer.pause()
                                recorder.startRecording()
                            }
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        ),
                        shape = CircleShape,
                        modifier = Modifier
                            .size(64.dp)
                            .testTag("voice_record_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (isRecording) "Stop Recording" else "Start Recording",
                            tint = if (isRecording) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    if (hasValidRecording) {
                        FilledTonalIconButton(
                            onClick = {
                                val fileUri = Uri.fromFile(recordedFile!!).toString()
                                previewPlayer.togglePlay(
                                    uriString = fileUri,
                                    effects = emptyList()
                                )
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("voice_record_preview_button")
                        ) {
                            Icon(
                                imageVector = if (isPreviewPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPreviewPlaying) "Pause Preview" else "Preview Recording"
                            )
                        }
                    }
                }

                if (hasValidRecording) {
                    Button(
                        onClick = {
                            previewPlayer.pause()
                            val file: File = recordedFile ?: return@Button
                            onSaveRecording(
                                Uri.fromFile(file).toString(),
                                layerName.ifBlank { defaultLayerName },
                                elapsedMs.coerceAtLeast(100L)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("voice_record_save_button")
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Add Voice to Timeline", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
