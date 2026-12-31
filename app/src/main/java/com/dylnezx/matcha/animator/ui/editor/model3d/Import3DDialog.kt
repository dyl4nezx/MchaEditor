package com.dylnezx.matcha.animator.ui.editor.model3d

import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.engine.model3d.BuiltInObjPresets
import com.dylnezx.matcha.animator.engine.model3d.ObjMeshCache

data class Starter3DPreset(
    val uri: String,
    val title: String,
    val subtitle: String
)

private val starter3DPresets = listOf(
    Starter3DPreset("preset://cube", "Cube", "6-face box"),
    Starter3DPreset("preset://pyramid", "Pyramid", "Square base"),
    Starter3DPreset("preset://diamond", "Diamond", "Octahedron"),
    Starter3DPreset("preset://torus", "Torus", "Smooth ring"),
    Starter3DPreset("preset://sphere", "Sphere", "UV globe")
)

private val initialTextureOptions = listOf(
    null to "Solid Matcha",
    "preset:checker" to "Checker",
    "preset:matcha_grid" to "Matcha Grid",
    "preset:uv_rainbow" to "UV Map"
)

@Composable
fun Import3DDialog(
    onModelSelected: (objUri: String, modelName: String, originalFileName: String?, initialTextureUri: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedTexturePreset by remember { mutableStateOf<String?>("preset:matcha_grid") }
    var importError by remember { mutableStateOf<String?>(null) }

    val objPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importError = null
            try {
                val displayName = queryDisplayName(context, uri) ?: "Imported Model.obj"
                if (!displayName.lowercase().endsWith(".obj")) {
                    // Still attempt parse in case extension was stripped by cloud provider,
                    // but ObjParser will reject non-OBJ geometry safely.
                    Log.w("Import3DDialog", "Selected file does not end with .obj: $displayName")
                }
                val tempId = "model3d_${System.currentTimeMillis()}"
                val (internalUri, mesh) = ObjMeshCache.copyObjToInternalStorage(context, uri, tempId)
                val cleanName = displayName.removeSuffix(".obj").removeSuffix(".OBJ").ifBlank { "3D Model" }
                val partsSummary = if (mesh.parts.size > 1) "${mesh.parts.size} parts, " else ""
                Toast.makeText(
                    context,
                    "Imported $cleanName ($partsSummary${mesh.triCount} tris)",
                    Toast.LENGTH_SHORT
                ).show()
                onModelSelected(internalUri, cleanName, displayName, selectedTexturePreset)
            } catch (e: Exception) {
                Log.e("Import3DDialog", "Failed to import .obj file: $uri", e)
                val msg = e.localizedMessage ?: "Invalid or unreadable .obj file"
                importError = msg
                Toast.makeText(context, "Import failed: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.ViewInAr,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Add 3D Model (.obj)",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Device .obj import card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Import from Device",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Load any Wavefront .obj mesh. Separate objects, groups, or materials become individually texturable parts in Transform.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                objPickerLauncher.launch(
                                    arrayOf("*/*", "model/obj", "application/octet-stream", "text/plain")
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("import_obj_button")
                        ) {
                            Icon(Icons.Filled.FileUpload, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Choose .obj File")
                        }
                        if (importError != null) {
                            Text(
                                text = importError!!,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                // Initial texture selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Initial Surface Style",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        initialTextureOptions.forEach { (texUri, label) ->
                            FilterChip(
                                selected = selectedTexturePreset == texUri,
                                onClick = { selectedTexturePreset = texUri },
                                label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Starter 3D shapes
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Starter 3D Meshes",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    starter3DPresets.chunked(2).forEach { rowPresets ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowPresets.forEach { preset ->
                                Card(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 64.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            onModelSelected(
                                                preset.uri,
                                                BuiltInObjPresets.getPresetDisplayName(preset.uri),
                                                null,
                                                selectedTexturePreset
                                            )
                                        }
                                        .testTag("starter_3d_${preset.title.lowercase()}"),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ViewInAr,
                                                contentDescription = preset.title,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = preset.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = preset.subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                            if (rowPresets.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

internal fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else null
        }
    } catch (e: Exception) {
        Log.e("Import3DDialog", "Failed to query display name for $uri", e)
        null
    }
}
