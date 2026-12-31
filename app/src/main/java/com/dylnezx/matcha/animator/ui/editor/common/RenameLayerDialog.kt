package com.dylnezx.matcha.animator.ui.editor.common

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.*

fun Layer.typeDisplayName(): String = when (this) {
    is MediaLayer -> "Media"
    is ShapeLayer -> "Shape"
    is TextLayer -> "Text"
    is AudioLayer -> "Audio"
    is MidiNoteLayer -> "MIDI"
    is Model3DLayer -> "3D Model"
    is GroupLayer -> "Group (${children.size})"
}

/**
 * Ergonomic layer rename dialog with auto-focus, select-all, keyboard Done commit,
 * original filename recovery, and quick role/prefix tags.
 */
@Composable
fun RenameLayerDialog(
    layer: Layer,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var textFieldValue by remember(layer.id) {
        mutableStateOf(
            TextFieldValue(
                text = layer.name,
                selection = TextRange(0, layer.name.length)
            )
        )
    }
    val focusRequester = remember { FocusRequester() }

    fun tryCommit() {
        val trimmed = textFieldValue.text.trim()
        if (trimmed.isNotEmpty()) {
            onConfirm(trimmed)
        } else {
            onDismiss()
        }
    }

    val originalFileName = remember(layer) {
        val rawPath = when (layer) {
            is MediaLayer -> layer.originalPath
            is AudioLayer -> layer.originalPath
            is Model3DLayer -> layer.originalPath
            else -> null
        }
        rawPath
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.substringBeforeLast('.')
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != layer.name }
    }

    val quickSuggestions = remember(layer, originalFileName) {
        buildList {
            if (originalFileName != null) {
                add("Original" to originalFileName)
            }
            if (layer is TextLayer && layer.text.isNotBlank()) {
                val snippet = layer.text.lineSequence().firstOrNull()?.trim()?.take(24)
                if (!snippet.isNullOrBlank() && snippet != layer.name) {
                    add("From Text" to snippet)
                }
            }
            if (layer.name.contains(" (Copy)")) {
                add("Clean Copy" to layer.name.replace(" (Copy)", "").trim())
            }
        }
    }

    val roleTags = remember(layer) {
        when (layer) {
            is AudioLayer, is MidiNoteLayer -> listOf("Vocals", "Drums", "Bass", "Synth", "SFX", "BGM")
            else -> listOf("BG", "FG", "Overlay", "Mask", "FX", "Title")
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Rename Layer", fontWeight = FontWeight.Bold)
                Text(
                    text = "${layer.typeDisplayName()} • ${String.format("%.2fs", layer.durationMs / 1000f)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = textFieldValue,
                    onValueChange = { textFieldValue = it },
                    label = { Text("Layer Name") },
                    singleLine = true,
                    trailingIcon = {
                        if (textFieldValue.text.isNotEmpty()) {
                            IconButton(onClick = { textFieldValue = TextFieldValue("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear name")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { tryCommit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("rename_layer_text_field")
                )

                if (quickSuggestions.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        quickSuggestions.forEach { (chipLabel, value) ->
                            AssistChip(
                                onClick = {
                                    textFieldValue = TextFieldValue(value, TextRange(0, value.length))
                                },
                                label = { Text("$chipLabel: $value", fontSize = 11.sp, maxLines = 1) },
                                modifier = Modifier.height(30.dp)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Quick Tags",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        roleTags.forEach { tag ->
                            SuggestionChip(
                                onClick = {
                                    val cur = textFieldValue.text.trim()
                                    val next = if (cur.isBlank()) {
                                        tag
                                    } else if (cur.startsWith("[$tag]")) {
                                        cur
                                    } else {
                                        "[$tag] $cur"
                                    }
                                    textFieldValue = TextFieldValue(next, TextRange(next.length))
                                },
                                label = { Text(tag, fontSize = 11.sp) },
                                modifier = Modifier.height(28.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { tryCommit() },
                enabled = textFieldValue.text.isNotBlank(),
                modifier = Modifier.testTag("confirm_rename_layer_button")
            ) {
                Text("Rename")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_rename_layer_button")
            ) {
                Text("Cancel")
            }
        }
    )

    LaunchedEffect(layer.id) {
        focusRequester.requestFocus()
    }
}
