package com.dylnezx.matcha.animator.ui.editor.transform

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.getEffectTime
import com.dylnezx.matcha.animator.engine.model3d.ObjMeshCache
import com.dylnezx.matcha.animator.engine.model3d.Texture3DCache
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.ui.editor.common.ColorPickerDialog
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.model3d.queryDisplayName

@Composable
fun Model3DPropertiesSection(
    layer: Model3DLayer,
    currentTimeMs: Long,
    totalDuration: Long,
    onLayerUpdated: (Model3DLayer) -> Unit,
    onSeek: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    var showBaseColorPicker by remember { mutableStateOf(false) }
    var pendingTexturePartName by remember { mutableStateOf<String?>(null) }

    val mesh = remember(layer.objUri) {
        ObjMeshCache.getMesh(context, layer.objUri)
    }

    val previewBitmap = remember(layer.textureUri) {
        Texture3DCache.getPreviewBitmap(context, layer.textureUri)
    }

    val replaceObjLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val displayName = queryDisplayName(context, uri) ?: "Replaced.obj"
                val (newObjUri, newMesh) = ObjMeshCache.copyObjToInternalStorage(context, uri, layer.id)
                ObjMeshCache.invalidate(layer.objUri)
                val cleanName = displayName.removeSuffix(".obj").removeSuffix(".OBJ").ifBlank { layer.name }
                val newPartNames = newMesh.parts.map { it.name }.toSet()
                val keptPartTextures = layer.partTextures.filterKeys { it in newPartNames }
                onLayerUpdated(
                    layer.copy(
                        objUri = newObjUri,
                        originalPath = displayName,
                        name = cleanName,
                        partTextures = keptPartTextures
                    )
                )
                val partsSummary = if (newMesh.parts.size > 1) "${newMesh.parts.size} parts, " else ""
                Toast.makeText(
                    context,
                    "Loaded $displayName ($partsSummary${newMesh.triCount} tris)",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                Log.e("Model3DProperties", "Failed to replace .obj file: $uri", e)
                Toast.makeText(
                    context,
                    "Invalid .obj file: ${e.localizedMessage ?: "parse error"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val texturePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        val targetPartName = pendingTexturePartName
        pendingTexturePartName = null
        if (uri != null) {
            try {
                val internalTexUri = Texture3DCache.copyTextureToInternalStorage(
                    context = context,
                    sourceUri = uri,
                    layerId = layer.id,
                    partName = targetPartName
                )
                if (targetPartName != null) {
                    val oldPartUri = layer.partTextures[targetPartName]
                    val updatedMap = layer.partTextures + (targetPartName to internalTexUri)
                    if (oldPartUri != null &&
                        oldPartUri.startsWith("file://") &&
                        oldPartUri != layer.textureUri &&
                        !updatedMap.values.contains(oldPartUri)
                    ) {
                        Texture3DCache.invalidate(oldPartUri)
                    }
                    onLayerUpdated(layer.copy(partTextures = updatedMap))
                    Toast.makeText(context, "Updated texture for $targetPartName", Toast.LENGTH_SHORT).show()
                } else {
                    layer.textureUri?.let { oldUri ->
                        if (oldUri.startsWith("file://") && !layer.partTextures.values.contains(oldUri)) {
                            Texture3DCache.invalidate(oldUri)
                        }
                    }
                    onLayerUpdated(layer.copy(textureUri = internalTexUri))
                    Toast.makeText(context, "3D texture updated", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e("Model3DProperties", "Failed to apply texture image: $uri", e)
                Toast.makeText(
                    context,
                    "Could not load texture: ${e.localizedMessage ?: "decode error"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    if (showBaseColorPicker) {
        ColorPickerDialog(
            title = "3D Base Color",
            initialColor = Color(layer.baseColor),
            onColorSelected = { selectedColor ->
                onLayerUpdated(layer.copy(baseColor = selectedColor.toArgb()))
                showBaseColorPicker = false
            },
            onDismiss = { showBaseColorPicker = false }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Model Source & Mesh Stats Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ViewInAr,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "3D Model (.obj)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (mesh != null) {
                                    val partPrefix = if (mesh.parts.size > 1) "${mesh.parts.size} parts • " else ""
                                    "$partPrefix${mesh.triCount} triangles • ${mesh.vertexCount} vertices"
                                } else {
                                    "Mesh unavailable or unlinked"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (mesh != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = {
                            replaceObjLauncher.launch(
                                arrayOf("*/*", "model/obj", "application/octet-stream", "text/plain")
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("replace_obj_button")
                    ) {
                        Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Replace .obj")
                    }
                }
            }
        }

        // 2. Changeable Texture & Base Color Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Texture,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Surface & Texture",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (layer.textureUri != null) {
                        TextButton(
                            onClick = { onLayerUpdated(layer.copy(textureUri = null)) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("clear_texture_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Use Solid Color", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Remove Texture")
                        }
                    }
                }

                // Active Texture Thumbnail + Photo Picker Button + Base Color Swatch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(layer.baseColor))
                            .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = "Active 3D texture preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Palette,
                                contentDescription = "Solid Base Color",
                                tint = Color.White.copy(alpha = 0.85f)
                            )
                        }
                    }

                    Button(
                        onClick = {
                            pendingTexturePartName = null
                            texturePickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("change_texture_button")
                    ) {
                        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Change Texture")
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showBaseColorPicker = true }
                            .padding(4.dp)
                            .testTag("model3d_base_color_button")
                    ) {
                        Text("Color", style = MaterialTheme.typography.labelSmall)
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(layer.baseColor))
                                .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        )
                    }
                }

                // Built-in Texture Preset Chips
                val presetTextures = listOf(
                    null to "Solid",
                    "preset:checker" to "Checker",
                    "preset:matcha_grid" to "Matcha Grid",
                    "preset:uv_rainbow" to "UV Map"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presetTextures.forEach { (presetUri, label) ->
                        FilterChip(
                            selected = layer.textureUri == presetUri,
                            onClick = { onLayerUpdated(layer.copy(textureUri = presetUri)) },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
        }

        // 2b. Per-part textures for imported multi-part OBJ meshes
        if (mesh != null && mesh.parts.isNotEmpty()) {
            Model3DPartsTextureCard(
                layer = layer,
                parts = mesh.parts,
                onPickImageForPart = { partName ->
                    pendingTexturePartName = partName
                    texturePickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onSetPartTexture = { partName, texUri ->
                    val oldUri = layer.partTextures[partName]
                    val updatedMap = if (texUri == null) {
                        layer.partTextures - partName
                    } else {
                        layer.partTextures + (partName to texUri)
                    }
                    if (oldUri != null &&
                        oldUri.startsWith("file://") &&
                        oldUri != layer.textureUri &&
                        !updatedMap.values.contains(oldUri)
                    ) {
                        Texture3DCache.invalidate(oldUri)
                    }
                    onLayerUpdated(layer.copy(partTextures = updatedMap))
                },
                onResetAllPartTextures = {
                    layer.partTextures.values.forEach { oldUri ->
                        if (oldUri.startsWith("file://") && oldUri != layer.textureUri) {
                            Texture3DCache.invalidate(oldUri)
                        }
                    }
                    onLayerUpdated(layer.copy(partTextures = emptyMap()))
                }
            )
        }

        // 3. 3D Orientation, Scale & Rendering Controls
        val localTimeMs = getEffectTime(layer, currentTimeMs)
        val localSeek: ((Long) -> Unit)? = onSeek?.let { seek -> { kfLocalMs -> seek(layer.startTimeMs + kfLocalMs) } }
        val rX = KeyframeInterpolator.evaluateFloat(layer.rotX, localTimeMs, 15f)
        val rY = KeyframeInterpolator.evaluateFloat(layer.rotY, localTimeMs, -25f)
        val rZ = KeyframeInterpolator.evaluateFloat(layer.rotZ, localTimeMs, 0f)
        val mScale = KeyframeInterpolator.evaluateFloat(layer.modelScale, localTimeMs, 1f)

        val isRxAnim = layer.is3DPropAnimated("rotX")
        val isRyAnim = layer.is3DPropAnimated("rotY")
        val isRzAnim = layer.is3DPropAnimated("rotZ")
        val isScaleAnim = layer.is3DPropAnimated("modelScale")

        Text(
            text = "3D Pose & Projection",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )

        KeyframePropertyRow(
            label = "3D Rotate X (Pitch)",
            value = rX,
            min = -180f,
            max = 180f,
            unit = "°",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = layer.rotX,
            isAnimated = isRxAnim,
            onToggleAnimatedMode = { onLayerUpdated(layer.toggle3DPropAnimated("rotX", rX)) },
            onValueChange = { newVal ->
                onLayerUpdated(layer.copy(rotX = updatePropertyVal(layer.rotX, localTimeMs, newVal, isRxAnim)))
            },
            onToggleKeyframe = {
                onLayerUpdated(layer.copy(rotX = toggleKeyframe(layer.rotX, localTimeMs, rX)))
            },
            onDeleteKeyframe = { kfTime ->
                onLayerUpdated(layer.copy(rotX = deleteKeyframe(layer.rotX, kfTime)))
            },
            onUpdateCurve = { kfTime, curve ->
                onLayerUpdated(layer.copy(rotX = updateKeyframeCurve(layer.rotX, kfTime, curve)))
            },
            onSeek = localSeek
        )

        KeyframePropertyRow(
            label = "3D Rotate Y (Yaw)",
            value = rY,
            min = -180f,
            max = 180f,
            unit = "°",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = layer.rotY,
            isAnimated = isRyAnim,
            onToggleAnimatedMode = { onLayerUpdated(layer.toggle3DPropAnimated("rotY", rY)) },
            onValueChange = { newVal ->
                onLayerUpdated(layer.copy(rotY = updatePropertyVal(layer.rotY, localTimeMs, newVal, isRyAnim)))
            },
            onToggleKeyframe = {
                onLayerUpdated(layer.copy(rotY = toggleKeyframe(layer.rotY, localTimeMs, rY)))
            },
            onDeleteKeyframe = { kfTime ->
                onLayerUpdated(layer.copy(rotY = deleteKeyframe(layer.rotY, kfTime)))
            },
            onUpdateCurve = { kfTime, curve ->
                onLayerUpdated(layer.copy(rotY = updateKeyframeCurve(layer.rotY, kfTime, curve)))
            },
            onSeek = localSeek
        )

        KeyframePropertyRow(
            label = "3D Rotate Z (Roll)",
            value = rZ,
            min = -180f,
            max = 180f,
            unit = "°",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = layer.rotZ,
            isAnimated = isRzAnim,
            onToggleAnimatedMode = { onLayerUpdated(layer.toggle3DPropAnimated("rotZ", rZ)) },
            onValueChange = { newVal ->
                onLayerUpdated(layer.copy(rotZ = updatePropertyVal(layer.rotZ, localTimeMs, newVal, isRzAnim)))
            },
            onToggleKeyframe = {
                onLayerUpdated(layer.copy(rotZ = toggleKeyframe(layer.rotZ, localTimeMs, rZ)))
            },
            onDeleteKeyframe = { kfTime ->
                onLayerUpdated(layer.copy(rotZ = deleteKeyframe(layer.rotZ, kfTime)))
            },
            onUpdateCurve = { kfTime, curve ->
                onLayerUpdated(layer.copy(rotZ = updateKeyframeCurve(layer.rotZ, kfTime, curve)))
            },
            onSeek = localSeek
        )

        KeyframePropertyRow(
            label = "3D Mesh Scale",
            value = mScale,
            min = 0.2f,
            max = 3.0f,
            unit = "x",
            currentTimeMs = localTimeMs,
            durationMs = totalDuration,
            keyframes = layer.modelScale,
            isAnimated = isScaleAnim,
            onToggleAnimatedMode = { onLayerUpdated(layer.toggle3DPropAnimated("modelScale", mScale)) },
            onValueChange = { newVal ->
                onLayerUpdated(layer.copy(modelScale = updatePropertyVal(layer.modelScale, localTimeMs, newVal, isScaleAnim)))
            },
            onToggleKeyframe = {
                onLayerUpdated(layer.copy(modelScale = toggleKeyframe(layer.modelScale, localTimeMs, mScale)))
            },
            onDeleteKeyframe = { kfTime ->
                onLayerUpdated(layer.copy(modelScale = deleteKeyframe(layer.modelScale, kfTime)))
            },
            onUpdateCurve = { kfTime, curve ->
                onLayerUpdated(layer.copy(modelScale = updateKeyframeCurve(layer.modelScale, kfTime, curve)))
            },
            onSeek = localSeek
        )

        // Camera & Shading Options Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Perspective FOV", style = MaterialTheme.typography.bodyMedium)
                    TypeableValueChip(
                        value = layer.fov,
                        label = "Perspective FOV",
                        range = 20f..90f,
                        unit = "°",
                        snapToInt = true,
                        onValueCommitted = { newFov -> onLayerUpdated(layer.copy(fov = newFov)) }
                    )
                }
                SnappingSlider(
                    value = layer.fov,
                    onValueChange = { newFov -> onLayerUpdated(layer.copy(fov = newFov)) },
                    valueRange = 20f..90f,
                    paramName = "FOV",
                    snapToInt = true,
                    modifier = Modifier.height(32.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Directional Lighting", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = layer.enableLighting,
                        onCheckedChange = { onLayerUpdated(layer.copy(enableLighting = it)) },
                        modifier = Modifier.testTag("model3d_lighting_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Wireframe Overlay", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = layer.wireframe,
                        onCheckedChange = { onLayerUpdated(layer.copy(wireframe = it)) },
                        modifier = Modifier.testTag("model3d_wireframe_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Double-Sided Faces", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = layer.doubleSided,
                        onCheckedChange = { onLayerUpdated(layer.copy(doubleSided = it)) },
                        modifier = Modifier.testTag("model3d_doublesided_switch")
                    )
                }
            }
        }
    }
}
