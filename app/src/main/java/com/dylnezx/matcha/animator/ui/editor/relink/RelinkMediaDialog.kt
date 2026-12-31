package com.dylnezx.matcha.animator.ui.editor.relink

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.findLayerRecursive
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.data.model.replaceLayerRecursive
import com.dylnezx.matcha.animator.data.project.import.MediaRelinker

@Composable
fun RelinkMediaDialog(
    layers: List<Layer>,
    onSave: (List<Layer>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var currentLayers by remember { mutableStateOf(layers) }
    var activeLocateLayerId by remember { mutableStateOf<String?>(null) }

    // Folder Picker Launcher (OpenDocumentTree)
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val (updated, matchedCount) = MediaRelinker.autoRelinkFolder(context, treeUri, currentLayers)
            currentLayers = updated
            Toast.makeText(context, "Auto-relinked $matchedCount media file(s)!", Toast.LENGTH_SHORT).show()
        }
    }

    // Individual File Picker Launcher (OpenDocument)
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        val targetId = activeLocateLayerId
        if (pickedUri != null && targetId != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    pickedUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                // Ignore if not supported on this uri
            }

            val target = currentLayers.findLayerRecursive(targetId)
            if (target != null) {
                val updatedTarget = when (target) {
                    is MediaLayer -> target.copy(uri = pickedUri.toString())
                    is AudioLayer -> target.copy(uri = pickedUri.toString())
                    is MidiNoteLayer -> if (target.samplerMode == SamplerMode.SOUNDFONT) {
                        target.copy(soundFontUri = pickedUri.toString())
                    } else {
                        target.copy(sampleUri = pickedUri.toString())
                    }
                    is Model3DLayer -> target.copy(objUri = pickedUri.toString())
                    else -> target
                }
                currentLayers = currentLayers.replaceLayerRecursive(updatedTarget)
            }
            Toast.makeText(context, "Media file linked successfully!", Toast.LENGTH_SHORT).show()
        }
        activeLocateLayerId = null
    }

    val missingLayers = currentLayers.flattenLeafLayers().filter { MediaRelinker.isMediaMissing(it, context) }
    val totalMissingCount = missingLayers.size

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.85f)
                .clip(RoundedCornerShape(16.dp))
                .testTag("relink_media_dialog"),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "Relink Missing Media",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (totalMissingCount == 0) "All media files are resolved!" else "$totalMissingCount file(s) still unlinked",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (totalMissingCount == 0) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Folder Auto-Relink Action Card
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Auto-Search Folder",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Pick a folder on your phone to automatically match files by name",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { folderPickerLauncher.launch(null) },
                            modifier = Modifier.testTag("auto_relink_folder_button")
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pick Folder")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Media Layers List
                val relevantLayers = currentLayers.flattenLeafLayers().filter {
                    it is MediaLayer || it is AudioLayer || it is Model3DLayer ||
                        (it is MidiNoteLayer && (it.sampleUri.isNotBlank() || !com.dylnezx.matcha.animator.engine.audio.SoundFontParser.isBuiltIn(it.soundFontUri)))
                }
                if (relevantLayers.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No media layers in this project", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(relevantLayers, key = { it.id }) { layer ->
                            val isMissing = MediaRelinker.isMediaMissing(layer, context)
                            val originalPath = when (layer) {
                                is MediaLayer -> layer.originalPath
                                is AudioLayer -> layer.originalPath
                                is MidiNoteLayer -> layer.sampleName.ifBlank { layer.soundFontName }
                                is Model3DLayer -> layer.originalPath
                                else -> null
                            }
                            val isAudio = layer is AudioLayer || layer is MidiNoteLayer

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        width = 1.dp,
                                        color = if (isMissing) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else Color(0xFF4CAF50).copy(alpha = 0.5f),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            when (layer) {
                                                is AudioLayer -> Icons.Filled.Audiotrack
                                                is MidiNoteLayer -> Icons.Filled.MusicNote
                                                is Model3DLayer -> Icons.Filled.ViewInAr
                                                else -> Icons.Filled.Videocam
                                            },
                                            contentDescription = null,
                                            tint = if (isMissing) MaterialTheme.colorScheme.error else Color(0xFF4CAF50),
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = layer.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (!originalPath.isNullOrBlank()) {
                                                Text(
                                                    text = "Original: $originalPath",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                            Text(
                                                text = if (isMissing) "Status: Unresolved" else "Status: Linked",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isMissing) MaterialTheme.colorScheme.error else Color(0xFF4CAF50)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    FilledTonalButton(
                                        onClick = {
                                            activeLocateLayerId = layer.id
                                            val types = when {
                                                isAudio -> arrayOf("audio/*", "*/*")
                                                layer is Model3DLayer -> arrayOf("*/*", "model/obj", "application/octet-stream", "text/plain")
                                                else -> arrayOf("video/*", "image/*", "*/*")
                                            }
                                            filePickerLauncher.launch(types)
                                        },
                                        modifier = Modifier.testTag("locate_file_${layer.id}")
                                    ) {
                                        Text(if (isMissing) "Locate" else "Replace")
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Bottom Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = {
                            onSave(currentLayers)
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_relink_button")
                    ) {
                        Text("Apply & Save")
                    }
                }
            }
        }
    }
}
