package com.dylnezx.matcha.animator.ui.editor.transform

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.engine.model3d.ObjPart
import com.dylnezx.matcha.animator.engine.model3d.Texture3DCache

private val partPresetChoices = listOf(
    null to "Default",
    Texture3DCache.SOLID_TEXTURE to "Solid",
    "preset:checker" to "Checker",
    "preset:matcha_grid" to "Grid",
    "preset:uv_rainbow" to "UV"
)

@Composable
fun Model3DPartsTextureCard(
    layer: Model3DLayer,
    parts: List<ObjPart>,
    onPickImageForPart: (partName: String) -> Unit,
    onSetPartTexture: (partName: String, textureUri: String?) -> Unit,
    onResetAllPartTextures: () -> Unit
) {
    val context = LocalContext.current
    val hasAnyOverride = layer.partTextures.isNotEmpty()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("model3d_parts_section"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                        imageVector = Icons.Filled.Layers,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Model Parts (${parts.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (parts.size > 1) {
                                "Assign a separate texture to each part"
                            } else {
                                "Single-part mesh (split by o / g / usemtl in .obj)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (hasAnyOverride && parts.size > 1) {
                    TextButton(
                        onClick = onResetAllPartTextures,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("model3d_reset_all_part_textures")
                    ) {
                        Text("Reset All")
                    }
                }
            }

            if (parts.size > 1) {
                parts.forEachIndexed { index, part ->
                    val overrideUri = layer.partTextures[part.name]
                    val effectiveUri = when {
                        overrideUri == null -> layer.textureUri
                        overrideUri == Texture3DCache.SOLID_TEXTURE -> null
                        else -> overrideUri
                    }
                    val partBitmap = remember(effectiveUri) {
                        if (effectiveUri.isNullOrBlank()) null
                        else Texture3DCache.getPreviewBitmap(context, effectiveUri)
                    }
                    val statusLabel = when {
                        overrideUri == null -> "Using default"
                        overrideUri == Texture3DCache.SOLID_TEXTURE -> "Solid color"
                        overrideUri == "preset:checker" -> "Checker"
                        overrideUri == "preset:matcha_grid" -> "Matcha Grid"
                        overrideUri == "preset:uv_rainbow" -> "UV Map"
                        else -> "Custom image"
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("model3d_part_item_$index"),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                        tonalElevation = 1.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(layer.baseColor))
                                        .border(
                                            1.dp,
                                            if (overrideUri != null) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                            RoundedCornerShape(8.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (partBitmap != null) {
                                        Image(
                                            bitmap = partBitmap.asImageBitmap(),
                                            contentDescription = "Texture preview for ${part.name}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Palette,
                                            contentDescription = "Solid color for ${part.name}",
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = part.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${part.triCount} tris • $statusLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                FilledTonalIconButton(
                                    onClick = { onPickImageForPart(part.name) },
                                    modifier = Modifier.testTag("model3d_part_pick_texture_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Image,
                                        contentDescription = "Pick texture image for ${part.name}"
                                    )
                                }

                                if (overrideUri != null) {
                                    IconButton(
                                        onClick = { onSetPartTexture(part.name, null) },
                                        modifier = Modifier.testTag("model3d_part_clear_texture_$index")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Reset ${part.name} to default texture"
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                partPresetChoices.forEach { (presetValue, label) ->
                                    FilterChip(
                                        selected = overrideUri == presetValue,
                                        onClick = { onSetPartTexture(part.name, presetValue) },
                                        label = { Text(label, maxLines = 1) },
                                        modifier = Modifier.heightIn(min = 48.dp)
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
