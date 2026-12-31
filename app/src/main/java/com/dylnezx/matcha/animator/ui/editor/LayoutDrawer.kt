package com.dylnezx.matcha.animator.ui.editor

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.ui.editor.audio.AudioEffectsPanel
import com.dylnezx.matcha.animator.ui.editor.audio.ManualPitchCorrectionPanel
import com.dylnezx.matcha.animator.ui.editor.audio.MidiNoteEditorPanel
import com.dylnezx.matcha.animator.ui.editor.effects.EffectsPanel
import com.dylnezx.matcha.animator.ui.editor.timeline.CompactSelectedLayerStrip
import com.dylnezx.matcha.animator.ui.editor.transform.AudioTransformPropertiesSection
import com.dylnezx.matcha.animator.ui.editor.transform.BorderShadowPanel
import com.dylnezx.matcha.animator.ui.editor.transform.BlendingOpacityPanel
import com.dylnezx.matcha.animator.ui.editor.transform.ColorFillPanel
import com.dylnezx.matcha.animator.ui.editor.transform.EditShapeOrContentPanel
import com.dylnezx.matcha.animator.ui.editor.transform.MoveTransformPanel
import com.dylnezx.matcha.animator.ui.editor.transform.SpeedPanel

enum class DrawerTile {
    SPEED,
    COLOR_FILL,
    BORDER_SHADOW,
    BLENDING_OPACITY,
    MOVE_TRANSFORM,
    EDIT_CONTENT,
    AUDIO_EFFECTS,
    VISUAL_EFFECTS,
    AUDIO_TRANSFORM
}

@Composable
fun LayoutDrawer(
    selectedLayer: Layer?,
    forceAddMode: Boolean,
    activeTile: DrawerTile?,
    currentTimeMs: Long,
    durationMs: Long,
    projectFps: Int = 30,
    projectBpm: Float,
    beatsEnabled: Boolean,
    availableLayers: List<Layer>,
    markers: List<TimelineMarker>,
    pxPerMs: Float,
    scrollMs: Long = 0L,
    onSelectTile: (DrawerTile?) -> Unit,
    onSetForceAddMode: (Boolean) -> Unit,
    onCloseDrawer: () -> Unit,
    onSeek: (Long) -> Unit,
    onScrollChange: (Long) -> Unit = {},
    onEnableBeats: () -> Unit,
    onLayerUpdated: (Layer) -> Unit,
    onTransformChanged: (Layer, Transform) -> Unit,
    onImportedMidiWithBpm: (MidiNoteLayer, Float) -> Unit,
    onDeleteLayer: (String) -> Unit,
    onTrimHeadToPlayhead: (Layer) -> Boolean,
    onTrimTailToPlayhead: (Layer) -> Boolean,
    onMoveLayerStartTo: (Layer) -> Boolean,
    onMoveLayerEndTo: (Layer) -> Boolean,
    onSplitLayer: (Layer) -> Unit,
    onAddPhotoVideo: () -> Unit,
    onAdd3DModel: () -> Unit,
    onAddAudio: () -> Unit,
    onAddVoiceRecord: () -> Unit = {},
    onAddMidi: () -> Unit,
    onAddShapes: () -> Unit,
    onAddText: () -> Unit,
    onUnselect: () -> Unit = {},
    showHeaderStrip: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isAddMode = selectedLayer == null || forceAddMode

    BackHandler(enabled = true) {
        when {
            activeTile != null -> onSelectTile(null)
            forceAddMode && selectedLayer != null -> onSetForceAddMode(false)
            else -> onCloseDrawer()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (isAddMode || selectedLayer == null) {
            AddLayerDrawerContent(
                beatsEnabled = beatsEnabled,
                canReturnToEdit = selectedLayer != null && forceAddMode,
                onBack = {
                    if (selectedLayer != null && forceAddMode) {
                        onSetForceAddMode(false)
                    } else {
                        onCloseDrawer()
                    }
                },
                onAddPhotoVideo = onAddPhotoVideo,
                onAdd3DModel = onAdd3DModel,
                onAddAudio = onAddAudio,
                onAddVoiceRecord = onAddVoiceRecord,
                onAddMidi = {
                    if (!beatsEnabled) {
                        Toast.makeText(context, "Enable Beats toggle first to use MIDI/Note layer", Toast.LENGTH_SHORT).show()
                    } else {
                        onAddMidi()
                    }
                },
                onAddShapes = onAddShapes,
                onAddText = onAddText
            )
            return@Column
        }

        if (showHeaderStrip) {
            // Edit Mode Header Strip (CompactSelectedLayerStrip)
            CompactSelectedLayerStrip(
                layer = selectedLayer,
                currentTimeMs = currentTimeMs,
                currentTimeProvider = { currentTimeMs },
                isPlaying = false,
                durationMs = durationMs,
                pxPerMs = pxPerMs,
                bpm = projectBpm,
                beatsEnabled = beatsEnabled,
                fps = projectFps,
                markers = markers,
                onSeek = onSeek,
                onToggleVisibility = { onLayerUpdated(selectedLayer.withVisible(!selectedLayer.isVisible)) },
                onBackClick = {
                    if (activeTile != null) {
                        onSelectTile(null)
                    } else {
                        onCloseDrawer()
                    }
                },
                onAddClick = {
                    onSelectTile(null)
                    onSetForceAddMode(true)
                },
                onUnselect = onUnselect
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        } else if (activeTile != null) {
            // Slim sub-panel header so users can return to the tool grid while the timeline stays visible above
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { onSelectTile(null) },
                        modifier = Modifier.testTag("drawer_subpanel_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "Back to tools",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = activeTile.displayLabel(selectedLayer),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = {
                        onSelectTile(null)
                        onSetForceAddMode(true)
                    },
                    modifier = Modifier.testTag("drawer_switch_to_add_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Add Layer",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        }

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (activeTile) {
                null -> {
                    EditLayerTileGrid(
                        layer = selectedLayer,
                        currentTimeMs = currentTimeMs,
                        projectFps = projectFps,
                        compact = !showHeaderStrip,
                        onOpenTile = { tile -> onSelectTile(tile) },
                        onTrimHead = {
                            if (!onTrimHeadToPlayhead(selectedLayer)) {
                                val atSourceStart = currentTimeMs < selectedLayer.startTimeMs &&
                                    ((selectedLayer is MediaLayer && !selectedLayer.isStillImage) || selectedLayer is AudioLayer) &&
                                    selectedLayer.sourceOffsetMs <= 0L
                                val msg = if (atSourceStart) {
                                    "Source start reached — long-press to move clip start"
                                } else {
                                    "Move playhead inside clip to trim head, or long-press to move start"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        onMoveStart = { onMoveLayerStartTo(selectedLayer) },
                        onSplit = { onSplitLayer(selectedLayer) },
                        onTrimTail = {
                            if (!onTrimTailToPlayhead(selectedLayer)) {
                                val atSourceEnd = currentTimeMs > selectedLayer.startTimeMs + selectedLayer.durationMs &&
                                    ((selectedLayer is MediaLayer && !selectedLayer.isStillImage && selectedLayer.sourceDurationMs > 0L) ||
                                        (selectedLayer is AudioLayer && selectedLayer.sourceDurationMs > 0L))
                                val msg = if (atSourceEnd) {
                                    "Source end reached — long-press to move clip end"
                                } else {
                                    "Move playhead inside clip to trim tail, or long-press to move end"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        onMoveEnd = { onMoveLayerEndTo(selectedLayer) }
                    )
                }
                DrawerTile.SPEED -> SpeedPanel(layer = selectedLayer, onLayerUpdated = onLayerUpdated)
                DrawerTile.COLOR_FILL -> ColorFillPanel(layer = selectedLayer, onLayerUpdated = onLayerUpdated)
                DrawerTile.BORDER_SHADOW -> BorderShadowPanel(
                    layer = selectedLayer,
                    currentTimeMs = currentTimeMs,
                    durationMs = durationMs,
                    onLayerUpdated = onLayerUpdated,
                    onSeek = onSeek
                )
                DrawerTile.BLENDING_OPACITY -> BlendingOpacityPanel(
                    layer = selectedLayer,
                    currentTimeMs = currentTimeMs,
                    durationMs = durationMs,
                    onTransformChanged = { newT -> onTransformChanged(selectedLayer, newT) },
                    onLayerUpdated = onLayerUpdated,
                    onSeek = onSeek
                )
                DrawerTile.MOVE_TRANSFORM -> MoveTransformPanel(
                    layer = selectedLayer,
                    currentTimeMs = currentTimeMs,
                    durationMs = durationMs,
                    onTransformChanged = { newT -> onTransformChanged(selectedLayer, newT) },
                    onDeleteLayer = { onDeleteLayer(selectedLayer.id) },
                    onSeek = onSeek
                )
                DrawerTile.EDIT_CONTENT -> {
                    when (selectedLayer) {
                        is MidiNoteLayer -> MidiNoteEditorPanel(
                            layer = selectedLayer,
                            projectBpm = projectBpm,
                            beatsEnabled = beatsEnabled,
                            availableLayers = availableLayers.flattenLeafLayers(),
                            onEnableBeats = onEnableBeats,
                            onLayerUpdated = { onLayerUpdated(it) },
                            onImportedMidiWithBpm = onImportedMidiWithBpm,
                            onDeleteLayer = { onDeleteLayer(selectedLayer.id) }
                        )
                        is AudioLayer -> ManualPitchCorrectionPanel(
                            layer = selectedLayer,
                            projectBpm = projectBpm,
                            beatsEnabled = beatsEnabled,
                            onLayerUpdated = { onLayerUpdated(it) }
                        )
                        else -> EditShapeOrContentPanel(
                            layer = selectedLayer,
                            currentTimeMs = currentTimeMs,
                            durationMs = durationMs,
                            projectBpm = projectBpm,
                            availableLayers = availableLayers,
                            onLayerUpdated = onLayerUpdated,
                            onSeek = onSeek
                        )
                    }
                }
                DrawerTile.AUDIO_EFFECTS -> AudioEffectsPanel(
                    layer = selectedLayer,
                    currentTimeMs = currentTimeMs,
                    durationMs = durationMs,
                    availableLayers = availableLayers.flattenLeafLayers(),
                    projectBpm = projectBpm,
                    beatsEnabled = beatsEnabled,
                    onEnableBeats = onEnableBeats,
                    onLayerUpdated = onLayerUpdated,
                    onSeek = onSeek
                )
                DrawerTile.VISUAL_EFFECTS -> EffectsPanel(
                    layer = selectedLayer,
                    currentTimeMs = currentTimeMs,
                    durationMs = durationMs,
                    availableLayers = availableLayers,
                    onLayerUpdated = onLayerUpdated,
                    onSeek = onSeek
                )
                DrawerTile.AUDIO_TRANSFORM -> AudioTransformPanel(
                    layer = selectedLayer,
                    projectBpm = projectBpm,
                    beatsEnabled = beatsEnabled,
                    onLayerUpdated = onLayerUpdated,
                    onOpenManualPitchCorrection = if (selectedLayer is AudioLayer) {
                        { onSelectTile(DrawerTile.EDIT_CONTENT) }
                    } else null
                )
            }
        }
    }
}

@Composable
private fun AddLayerDrawerContent(
    beatsEnabled: Boolean,
    canReturnToEdit: Boolean,
    onBack: () -> Unit,
    onAddPhotoVideo: () -> Unit,
    onAdd3DModel: () -> Unit,
    onAddAudio: () -> Unit,
    onAddVoiceRecord: () -> Unit,
    onAddMidi: () -> Unit,
    onAddShapes: () -> Unit,
    onAddText: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("drawer_add_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = if (canReturnToEdit) "Back to Edit" else "Close Drawer"
                )
            }
            Text(
                text = "Add Layer",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DrawerActionTile(
                label = "Photo / Video",
                icon = Icons.Rounded.PermMedia,
                enabled = true,
                onClick = onAddPhotoVideo,
                modifier = Modifier.weight(1f).testTag("drawer_add_photo_video")
            )
            DrawerActionTile(
                label = "3D Model",
                icon = Icons.Rounded.ViewInAr,
                enabled = true,
                onClick = onAdd3DModel,
                modifier = Modifier.weight(1f).testTag("drawer_add_3d")
            )
            DrawerActionTile(
                label = "Audio",
                icon = Icons.Rounded.Audiotrack,
                enabled = true,
                onClick = onAddAudio,
                modifier = Modifier.weight(1f).testTag("drawer_add_audio")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DrawerActionTile(
                label = "Voice Record",
                icon = Icons.Rounded.Mic,
                enabled = true,
                onClick = onAddVoiceRecord,
                modifier = Modifier.weight(1f).testTag("drawer_add_voice_record")
            )
            DrawerActionTile(
                label = "MIDI / Notes",
                icon = Icons.Rounded.Piano,
                enabled = true,
                highlighted = beatsEnabled,
                onClick = onAddMidi,
                modifier = Modifier.weight(1f).testTag("drawer_add_midi")
            )
            DrawerActionTile(
                label = "Shapes",
                icon = Icons.Rounded.Category,
                enabled = true,
                onClick = onAddShapes,
                modifier = Modifier.weight(1f).testTag("drawer_add_shapes")
            )
            DrawerActionTile(
                label = "Text",
                icon = Icons.Rounded.TextFields,
                enabled = true,
                onClick = onAddText,
                modifier = Modifier.weight(1f).testTag("drawer_add_text")
            )
        }
    }
}

private fun DrawerTile.displayLabel(layer: Layer): String = when (this) {
    DrawerTile.SPEED -> "Speed"
    DrawerTile.COLOR_FILL -> "Color & Fill"
    DrawerTile.BORDER_SHADOW -> "Border & Shadow"
    DrawerTile.BLENDING_OPACITY -> "Blending & Opacity"
    DrawerTile.MOVE_TRANSFORM -> "Move & Transform"
    DrawerTile.EDIT_CONTENT -> when (layer) {
        is ShapeLayer -> "Edit Shape"
        is TextLayer -> "Edit Text"
        is MidiNoteLayer -> "MIDI & Notes"
        is AudioLayer -> "Pitch Correct"
        is Model3DLayer -> "3D Properties"
        else -> "Edit Shape"
    }
    DrawerTile.AUDIO_EFFECTS -> "Audio effects"
    DrawerTile.VISUAL_EFFECTS -> "Effects"
    DrawerTile.AUDIO_TRANSFORM -> "Audio Transform"
}

@Composable
private fun EditLayerTileGrid(
    layer: Layer,
    currentTimeMs: Long,
    projectFps: Int = 30,
    compact: Boolean = false,
    onOpenTile: (DrawerTile) -> Unit,
    onTrimHead: () -> Unit,
    onMoveStart: () -> Unit,
    onSplit: () -> Unit,
    onTrimTail: () -> Unit,
    onMoveEnd: () -> Unit
) {
    val minSplitLen = kotlin.math.max(50L, 1000L / projectFps.coerceAtLeast(1))
    val canSplit = currentTimeMs >= layer.startTimeMs + minSplitLen &&
        currentTimeMs <= (layer.startTimeMs + layer.durationMs - minSplitLen)
    val isAudioCapable = layer is AudioLayer || layer is MediaLayer || layer is MidiNoteLayer
    val isVisual = layer !is AudioLayer && layer !is MidiNoteLayer
    val supportsColorFill = layer is ShapeLayer || layer is TextLayer || layer is Model3DLayer
    val supportsBorderShadow = isVisual
    val supportsEditContent = layer is ShapeLayer || layer is TextLayer || layer is MidiNoteLayer || layer is AudioLayer || layer is Model3DLayer

    val editContentLabel = when (layer) {
        is ShapeLayer -> "Edit Shape"
        is TextLayer -> "Edit Text"
        is MidiNoteLayer -> "MIDI & Notes"
        is AudioLayer -> "Pitch Correct"
        is Model3DLayer -> "3D Properties"
        else -> "Edit Shape"
    }
    val editContentIcon = when (layer) {
        is TextLayer -> Icons.Rounded.TextFields
        is MidiNoteLayer -> Icons.Rounded.Piano
        is AudioLayer -> Icons.Rounded.GraphicEq
        is Model3DLayer -> Icons.Rounded.ViewInAr
        else -> Icons.Rounded.Category
    }

    val tileMinHeight = if (compact) 54.dp else 60.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = if (compact) 6.dp else 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)
    ) {
        // Row 1 (5 tiles): Speed | Start here | Split | End here | Audio Transform
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DrawerActionTile(
                label = "Speed",
                icon = Icons.Rounded.Speed,
                enabled = true,
                onClick = { onOpenTile(DrawerTile.SPEED) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_speed")
            )
            DrawerActionTile(
                label = "Start here",
                icon = Icons.Rounded.FirstPage,
                enabled = true,
                onClick = onTrimHead,
                onLongClick = onMoveStart,
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_start_here")
            )
            DrawerActionTile(
                label = "Split",
                icon = Icons.Filled.ContentCut,
                enabled = canSplit,
                onClick = onSplit,
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_split")
            )
            DrawerActionTile(
                label = "End here",
                icon = Icons.Rounded.LastPage,
                enabled = true,
                onClick = onTrimTail,
                onLongClick = onMoveEnd,
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_end_here")
            )
            DrawerActionTile(
                label = "Audio Transform",
                icon = Icons.Rounded.Tune,
                enabled = isAudioCapable,
                highlighted = false,
                onClick = { onOpenTile(DrawerTile.AUDIO_TRANSFORM) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_audio_transform")
            )
        }

        // Row 2 (3 tiles): Color & Fill | Border & Shadow | Blending & Opacity
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DrawerActionTile(
                label = "Color & Fill",
                icon = Icons.Filled.FormatColorFill,
                enabled = supportsColorFill,
                onClick = { onOpenTile(DrawerTile.COLOR_FILL) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_color_fill")
            )
            DrawerActionTile(
                label = "Border & Shadow",
                icon = Icons.Rounded.FilterNone,
                enabled = supportsBorderShadow,
                onClick = { onOpenTile(DrawerTile.BORDER_SHADOW) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_border_shadow")
            )
            DrawerActionTile(
                label = "Blending & Opacity",
                icon = Icons.Rounded.Layers,
                enabled = isVisual,
                onClick = { onOpenTile(DrawerTile.BLENDING_OPACITY) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_blending_opacity")
            )
        }

        // Row 3 (4 tiles): Move & Transform | Edit Content | Audio effects | Effects
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DrawerActionTile(
                label = "Move & Transform",
                icon = Icons.Rounded.OpenWith,
                enabled = isVisual,
                onClick = { onOpenTile(DrawerTile.MOVE_TRANSFORM) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_move_transform")
            )
            DrawerActionTile(
                label = editContentLabel,
                icon = editContentIcon,
                enabled = supportsEditContent,
                onClick = { onOpenTile(DrawerTile.EDIT_CONTENT) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_edit_content")
            )
            DrawerActionTile(
                label = "Audio effects",
                icon = Icons.Rounded.GraphicEq,
                enabled = isAudioCapable,
                onClick = { onOpenTile(DrawerTile.AUDIO_EFFECTS) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_audio_effects")
            )
            DrawerActionTile(
                label = "Effects",
                icon = Icons.Rounded.AutoAwesome,
                enabled = isVisual,
                onClick = { onOpenTile(DrawerTile.VISUAL_EFFECTS) },
                modifier = Modifier.weight(1f).heightIn(min = tileMinHeight).testTag("drawer_tile_effects")
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerActionTile(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        highlighted -> MaterialTheme.colorScheme.primaryContainer
        enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    }
    val contentColor = when {
        highlighted -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .alpha(if (enabled) 1f else 0.35f)
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun AudioTransformPanel(
    layer: Layer?,
    projectBpm: Float,
    beatsEnabled: Boolean,
    onLayerUpdated: (Layer) -> Unit,
    onOpenManualPitchCorrection: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Audio Transform", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (layer != null) {
            AudioTransformPropertiesSection(
                layer = layer,
                projectBpm = projectBpm,
                beatsEnabled = beatsEnabled,
                onLayerUpdated = onLayerUpdated,
                onOpenManualPitchCorrection = onOpenManualPitchCorrection
            )
        } else {
            Text("No layer selected", style = MaterialTheme.typography.bodyMedium)
        }
    }
}
