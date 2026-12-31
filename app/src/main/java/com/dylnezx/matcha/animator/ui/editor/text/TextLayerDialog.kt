package com.dylnezx.matcha.animator.ui.editor.text

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.font.FontManager
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextLayerDialog(
    initialText: String = "Hello Matcha",
    initialFontSize: Float = 48f,
    initialColor: Int = 0xFFFFFFFF.toInt(),
    initialFontFamily: String = "Default",
    initialBold: Boolean = false,
    initialItalic: Boolean = false,
    onTextLayerCreated: (text: String, fontSize: Float, textColor: Int, fontFamily: String, isBold: Boolean, isItalic: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var availableFonts by remember { mutableStateOf(FontManager.getAvailableFonts(context)) }

    var text by remember { mutableStateOf(initialText) }
    var fontSize by remember { mutableFloatStateOf(initialFontSize) }
    var selectedColor by remember { mutableIntStateOf(initialColor) }
    var selectedFontFamily by remember { mutableStateOf(initialFontFamily) }
    var isBold by remember { mutableStateOf(initialBold) }
    var isItalic by remember { mutableStateOf(initialItalic) }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val result = FontManager.importFont(context, uri)
            result.onSuccess { fontFileName ->
                availableFonts = FontManager.getAvailableFonts(context)
                selectedFontFamily = fontFileName
                Toast.makeText(context, "Font imported: $fontFileName", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Failed to import font: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val colors = listOf(
        0xFFFFFFFF.toInt(), // White
        0xFF88A96E.toInt(), // Japanese Matcha Green
        0xFFB5C99A.toInt(), // Soft Matcha Milk
        0xFF4C6B35.toInt(), // Deep Ceremonial Matcha
        0xFFFFEB3B.toInt(), // Yellow
        0xFFFF9800.toInt(), // Orange
        0xFFF44336.toInt(), // Red
        0xFFE91E63.toInt(), // Pink
        0xFF9C27B0.toInt(), // Purple
        0xFF2196F3.toInt(), // Blue
        0xFF38BDF8.toInt(), // Sky Blue
        0xFF000000.toInt()  // Black
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.TextFields,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        "Add Text Layer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }

                FilledTonalButton(
                    onClick = {
                        val trimmed = text.ifBlank { "Text" }
                        onTextLayerCreated(trimmed, fontSize, selectedColor, selectedFontFamily, isBold, isItalic)
                    },
                    modifier = Modifier.testTag("submit_add_text_layer_button")
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Layer")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Live Preview Box
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E24))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val previewFontFamily = when (selectedFontFamily) {
                        "Serif" -> FontFamily.Serif
                        "Monospace" -> FontFamily.Monospace
                        "SansSerif" -> FontFamily.SansSerif
                        else -> FontFamily.Default
                    }
                    Text(
                        text = text.ifEmpty { "Sample Preview" },
                        color = Color(selectedColor),
                        fontSize = (fontSize * 0.55f).coerceIn(12f, 36f).sp,
                        fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (isItalic) FontStyle.Italic else FontStyle.Normal,
                        fontFamily = previewFontFamily,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Text Input
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Text Content") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("text_layer_input_field"),
                shape = RoundedCornerShape(12.dp),
                singleLine = false,
                maxLines = 3
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Font Size Slider
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Font Size", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                TypeableValueChip(
                    value = fontSize,
                    label = "Font Size",
                    range = 16f..120f,
                    unit = "sp",
                    snapToInt = true,
                    onValueCommitted = { fontSize = it }
                )
            }
            SnappingSlider(
                value = fontSize,
                onValueChange = { fontSize = it },
                valueRange = 16f..120f,
                paramName = "Font Size",
                snapToInt = true,
                modifier = Modifier.fillMaxWidth().testTag("font_size_slider")
            )

            // Font Family Header & Import Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Font Family", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                FilledTonalButton(
                    onClick = {
                        fontPickerLauncher.launch(
                            arrayOf("font/ttf", "font/otf", "font/*", "application/x-font-ttf", "application/x-font-otf", "application/font-sfnt", "*/*")
                        )
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp).testTag("dialog_import_font_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Import Font", fontSize = 12.sp)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                availableFonts.forEach { fontName ->
                    val isSelected = selectedFontFamily == fontName
                    val isCustom = fontName.endsWith(".ttf", ignoreCase = true) || fontName.endsWith(".otf", ignoreCase = true)
                    val displayLabel = if (isCustom) fontName.take(16) else fontName

                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedFontFamily = fontName },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isCustom) {
                                    Icon(
                                        Icons.Filled.FontDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Text(displayLabel, fontSize = 11.sp, maxLines = 1)
                            }
                        },
                        modifier = Modifier.height(32.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Style Toggles: Bold & Italic
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = isBold,
                    onClick = { isBold = !isBold },
                    leadingIcon = {
                        Icon(Icons.Filled.FormatBold, contentDescription = "Bold", modifier = Modifier.size(18.dp))
                    },
                    label = { Text("Bold") }
                )

                FilterChip(
                    selected = isItalic,
                    onClick = { isItalic = !isItalic },
                    leadingIcon = {
                        Icon(Icons.Filled.FormatItalic, contentDescription = "Italic", modifier = Modifier.size(18.dp))
                    },
                    label = { Text("Italic") }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Color Palette
            Text("Text Color", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                colors.forEach { colorInt ->
                    val isSelected = selectedColor == colorInt
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(colorInt))
                            .border(
                                width = if (isSelected) 3.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.4f),
                                shape = CircleShape
                            )
                            .clickable { selectedColor = colorInt },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = if (colorInt == 0xFFFFFFFF.toInt() || colorInt == 0xFFFFEB3B.toInt()) Color.Black else Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}
