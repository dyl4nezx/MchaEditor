package com.dylnezx.matcha.animator.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.ui.editor.timeline.finestGridLevel
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorBottomControlPanel(
    beatsEnabled: Boolean,
    bpm: Float,
    pxPerMs: Float,
    isDrawerOpen: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onBeatsToggle: (Boolean) -> Unit,
    onBpmChange: (Float) -> Unit,
    onToggleDrawer: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
    fillAvailableHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var showBpmDialog by remember { mutableStateOf(false) }

    if (showBpmDialog) {
        var bpmInput by remember(bpm) { mutableStateOf("${bpm.roundToInt()}") }
        val presets = listOf(90f, 120f, 128f, 140f, 174f)
        AlertDialog(
            onDismissRequest = { showBpmDialog = false },
            title = { Text("Project Tempo (BPM)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = bpmInput,
                        onValueChange = { raw -> bpmInput = raw.filter { it.isDigit() || it == '.' }.take(6) },
                        label = { Text("BPM (20 - 300)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth().testTag("bpm_dialog_input")
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = abs(bpm - preset) < 0.5f,
                                onClick = {
                                    onBpmChange(preset)
                                    showBpmDialog = false
                                },
                                label = { Text("${preset.toInt()} BPM", fontSize = 11.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = bpmInput.toFloatOrNull()
                        if (parsed != null) {
                            onBpmChange(parsed.coerceIn(20f, 300f))
                        }
                        showBpmDialog = false
                    },
                    modifier = Modifier.testTag("bpm_dialog_confirm")
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBpmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .then(if (fillAvailableHeight) Modifier.fillMaxSize() else Modifier.height(356.dp)),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            tonalElevation = 4.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {
                // Control Bar Row: Left Beats/BPM | Center Gap for Circular Toggle | Right Undo/Redo
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left: Beats Switch + compact BPM & Grid Hint when ON
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.Start) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Beats",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                                Switch(
                                    checked = beatsEnabled,
                                    onCheckedChange = onBeatsToggle,
                                    modifier = Modifier
                                        .height(28.dp)
                                        .testTag("beats_and_measures_switch")
                                )
                            }
                            if (beatsEnabled) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(top = 2.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { showBpmDialog = true }
                                            .testTag("bpm_value_text")
                                    ) {
                                        Text(
                                            text = "${bpm.roundToInt()} BPM",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    val activeFinest = finestGridLevel(bpm, pxPerMs)
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .semantics(mergeDescendants = true) {}
                                            .testTag("timeline_grid_resolution_hint")
                                    ) {
                                        Text(
                                            text = "grid: ${activeFinest.level.label}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Center Spacer reserving space for the circular drawer toggle
                    Spacer(modifier = Modifier.width(68.dp))

                    // Right: Undo & Redo
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onUndo,
                            enabled = canUndo,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("editor_undo_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Undo,
                                contentDescription = "Undo",
                                tint = if (canUndo) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                }
                            )
                        }
                        IconButton(
                            onClick = onRedo,
                            enabled = canRedo,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("editor_redo_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Redo,
                                contentDescription = "Redo",
                                tint = if (canRedo) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                }
                            )
                        }
                    }
                }

                HorizontalDivider(
                    thickness = 2.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    content = content
                )
            }
        }

        // Center Circular Layout Drawer Toggle
        Surface(
            onClick = onToggleDrawer,
            shape = CircleShape,
            color = if (isDrawerOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .size(56.dp)
                .testTag("layout_drawer_toggle_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isDrawerOpen) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.Add,
                    contentDescription = if (isDrawerOpen) "Close Layout Drawer" else "Add or Edit Layout Drawer",
                    tint = if (isDrawerOpen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }
}
