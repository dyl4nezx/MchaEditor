package com.dylnezx.matcha.animator.ui.editor.layers

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Polyline
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.ui.editor.common.RenameLayerDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayersPanel(
    layers: List<Layer>,
    selectedLayerId: String?,
    onLayerSelected: (String) -> Unit,
    onDeleteLayer: ((String) -> Unit)? = null,
    onDuplicateLayer: ((Layer) -> Unit)? = null,
    onExtractAudio: ((MediaLayer) -> Unit)? = null,
    onSplitLayer: ((Layer) -> Unit)? = null,
    onLayerUpdated: ((Layer) -> Unit)? = null
) {
    var layerForActionSheet by remember { mutableStateOf<Layer?>(null) }
    var layerToDelete by remember { mutableStateOf<Layer?>(null) }
    var layerToRename by remember { mutableStateOf<Layer?>(null) }

    if (layers.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No layers", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(layers, key = { it.id }) { layer ->
            LayerItemRow(
                layer = layer,
                isSelected = layer.id == selectedLayerId,
                onClick = { onLayerSelected(layer.id) },
                onLongClick = { layerForActionSheet = layer },
                onRename = if (onLayerUpdated != null) {
                    { layerToRename = layer }
                } else null,
                onDelete = if (onDeleteLayer != null) {
                    { layerToDelete = layer }
                } else null
            )
        }
    }

    // Long-press Bottom Sheet Action Menu
    layerForActionSheet?.let { targetLayer ->
        ModalBottomSheet(
            onDismissRequest = { layerForActionSheet = null },
            sheetState = rememberModalBottomSheetState(),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text(
                    text = targetLayer.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(16.dp))

                // Rename Layer Option
                if (onLayerUpdated != null) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            layerToRename = target
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_rename_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Edit,
                                contentDescription = "Rename Layer",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Rename Layer",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Duplicate Layer Option
                if (onDuplicateLayer != null) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            onDuplicateLayer(target)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_duplicate_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = "Duplicate Layer",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Duplicate Layer",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Split Layer Option
                if (onSplitLayer != null) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            onSplitLayer(target)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_split_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.ContentCut,
                                contentDescription = "Split Layer",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Split Layer",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Extract Audio Option
                if (onExtractAudio != null && targetLayer is MediaLayer) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            onExtractAudio(target)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_extract_audio_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.AudioFile,
                                contentDescription = "Extract Audio",
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Extract Audio",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Delete Layer Option
                if (onDeleteLayer != null) {
                    Surface(
                        onClick = {
                            val target = targetLayer
                            layerForActionSheet = null
                            layerToDelete = target
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("action_delete_layer_${targetLayer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Delete Layer",
                                tint = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                "Delete Layer",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (layerToRename != null && onLayerUpdated != null) {
        val target = layerToRename!!
        RenameLayerDialog(
            layer = target,
            onDismiss = { layerToRename = null },
            onConfirm = { newName ->
                onLayerUpdated(target.renameLayer(newName))
                layerToRename = null
            }
        )
    }

    if (layerToDelete != null && onDeleteLayer != null) {
        val target = layerToDelete!!
        AlertDialog(
            onDismissRequest = { layerToDelete = null },
            title = { Text("Delete Layer") },
            text = { Text("Are you sure you want to delete \"${target.name}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        val id = target.id
                        layerToDelete = null
                        onDeleteLayer(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_layer_button")
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.onError)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { layerToDelete = null },
                    modifier = Modifier.testTag("cancel_delete_layer_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LayerItemRow(
    layer: Layer,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    val bgColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val icon = when (layer) {
        is MediaLayer -> Icons.Rounded.Image
        is ShapeLayer -> Icons.Rounded.Polyline
        is TextLayer -> Icons.Rounded.TextFields
        is AudioLayer -> Icons.Rounded.AudioFile
        is MidiNoteLayer -> Icons.Rounded.Piano
        is Model3DLayer -> Icons.Rounded.ViewInAr
        is GroupLayer -> Icons.Rounded.Layers
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = layer.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = contentColor,
                maxLines = 1
            )
            if (layer.isMask) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        "MASK",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            } else if (layer.blendMode != "NORMAL") {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        layer.blendMode,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }

        if (isSelected && onRename != null) {
            IconButton(
                onClick = onRename,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("rename_layer_button_${layer.id}")
            ) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = "Rename layer",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (isSelected && onDelete != null) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("delete_layer_button_${layer.id}")
            ) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = "Delete layer",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
