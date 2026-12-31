package com.dylnezx.matcha.animator.ui.editor.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val DEFAULT_CANVAS_BACKGROUND_COLOR: Int = 0xFF141416.toInt()

data class CanvasBackgroundPreset(
    val id: String,
    val label: String,
    val argb: Int
)

val CANVAS_BACKGROUND_PRESETS = listOf(
    CanvasBackgroundPreset("charcoal", "Charcoal", 0xFF141416.toInt()),
    CanvasBackgroundPreset("black", "Black", 0xFF000000.toInt()),
    CanvasBackgroundPreset("white", "White", 0xFFFFFFFF.toInt()),
    CanvasBackgroundPreset("green_screen", "Green", 0xFF00FF00.toInt()),
    CanvasBackgroundPreset("blue_screen", "Blue", 0xFF0000FF.toInt()),
    CanvasBackgroundPreset("transparent", "Transparent", 0x00000000)
)

fun formatArgbHex(argb: Int): String {
    val a = (argb ushr 24) and 0xFF
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return if (a == 255) {
        String.format("#%02X%02X%02X", r, g, b)
    } else {
        String.format("#%02X%02X%02X%02X", a, r, g, b)
    }
}

@Composable
fun CheckerboardBackground(
    modifier: Modifier = Modifier,
    cellSizeDp: Float = 8f
) {
    Canvas(modifier = modifier) {
        val cellPx = cellSizeDp.dp.toPx().coerceAtLeast(4f)
        val cols = (size.width / cellPx).toInt() + 1
        val rows = (size.height / cellPx).toInt() + 1
        val light = Color(0xFFCCCCCC)
        val dark = Color(0xFF999999)
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                drawRect(
                    color = if ((row + col) % 2 == 0) light else dark,
                    topLeft = Offset(col * cellPx, row * cellPx),
                    size = Size(cellPx, cellPx)
                )
            }
        }
    }
}

@Composable
fun CanvasBackgroundSelectorSection(
    backgroundColor: Int,
    onBackgroundColorChange: (Int) -> Unit,
    previewWidth: Int = 1080,
    previewHeight: Int = 1920,
    showAspectPreview: Boolean = true,
    compact: Boolean = false
) {
    var showCustomPicker by remember { mutableStateOf(false) }
    var hexText by remember(backgroundColor) { mutableStateOf(formatArgbHex(backgroundColor)) }

    if (showCustomPicker) {
        ColorPickerDialog(
            title = "Custom Canvas Background",
            initialColor = Color(backgroundColor),
            allowTransparent = true,
            onColorSelected = { col ->
                onBackgroundColorChange(col.toArgb())
                showCustomPicker = false
            },
            onDismiss = { showCustomPicker = false }
        )
    }

    val sectionSpacing = if (compact) 6.dp else 12.dp
    val swatchSize = if (compact) 36.dp else 48.dp
    val swatchSpacing = if (compact) 8.dp else 10.dp
    val previewHeightDp = if (compact) 60.dp else 104.dp

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(sectionSpacing)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Canvas Background",
                style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = if (android.graphics.Color.alpha(backgroundColor) == 0) "Transparent (PNG)" else formatArgbHex(backgroundColor),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(swatchSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(CANVAS_BACKGROUND_PRESETS) { preset ->
                val isSelected = backgroundColor == preset.argb
                val isTransparent = android.graphics.Color.alpha(preset.argb) == 0
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(swatchSize)
                            .clip(CircleShape)
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                shape = CircleShape
                            )
                            .clickable { onBackgroundColorChange(preset.argb) }
                            .testTag("canvas_bg_preset_${preset.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isTransparent) {
                            CheckerboardBackground(modifier = Modifier.fillMaxSize(), cellSizeDp = 6f)
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(preset.argb))
                            )
                        }
                    }
                    Text(
                        text = preset.label,
                        fontSize = if (compact) 9.sp else 10.sp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }

            item {
                val isCustom = CANVAS_BACKGROUND_PRESETS.none { it.argb == backgroundColor }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)
                ) {
                    Surface(
                        onClick = { showCustomPicker = true },
                        shape = CircleShape,
                        color = if (isCustom) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = androidx.compose.foundation.BorderStroke(
                            width = if (isCustom) 2.dp else 1.dp,
                            color = if (isCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .size(swatchSize)
                            .testTag("canvas_bg_custom_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Colorize,
                                contentDescription = "Custom Color",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(if (compact) 16.dp else 20.dp)
                            )
                        }
                    }
                    Text(
                        text = "Custom",
                        fontSize = if (compact) 9.sp else 10.sp,
                        color = if (isCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isCustom) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }

        OutlinedTextField(
            value = hexText,
            onValueChange = { raw ->
                hexText = raw
                val trimmed = raw.trim()
                if (trimmed.startsWith("#") && (trimmed.length == 7 || trimmed.length == 9)) {
                    try {
                        val parsed = android.graphics.Color.parseColor(trimmed)
                        onBackgroundColorChange(parsed)
                    } catch (_: Exception) {
                    }
                }
            },
            label = { Text("Background Hex (#RRGGBB or #AARRGGBB)") },
            singleLine = true,
            textStyle = if (compact) MaterialTheme.typography.bodySmall else LocalTextStyle.current,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("canvas_bg_hex_input")
        )

        if (showAspectPreview) {
            val aspect = (previewWidth.coerceAtLeast(1).toFloat() / previewHeight.coerceAtLeast(1).toFloat())
                .coerceIn(0.35f, 2.8f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewHeightDp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .padding(if (compact) 6.dp else 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                        .testTag("canvas_bg_aspect_preview"),
                    contentAlignment = Alignment.Center
                ) {
                    CheckerboardBackground(modifier = Modifier.fillMaxSize(), cellSizeDp = 8f)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(backgroundColor))
                    )
                    Text(
                        text = "${previewWidth}×${previewHeight}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (android.graphics.Color.alpha(backgroundColor) < 128) {
                            Color.Black
                        } else {
                            val luminance = (0.299f * Color(backgroundColor).red +
                                0.587f * Color(backgroundColor).green +
                                0.114f * Color(backgroundColor).blue)
                            if (luminance > 0.55f) Color.Black else Color.White
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ColorPickerDialog(
    title: String,
    initialColor: Color,
    allowTransparent: Boolean = false,
    onColorSelected: (Color) -> Unit,
    onDismiss: () -> Unit
) {
    var r by remember { mutableFloatStateOf(initialColor.red) }
    var g by remember { mutableFloatStateOf(initialColor.green) }
    var b by remember { mutableFloatStateOf(initialColor.blue) }
    var a by remember { mutableFloatStateOf(initialColor.alpha) }
    var hexInput by remember {
        mutableStateOf(formatArgbHex(initialColor.toArgb()))
    }

    val currentColor = Color(r, g, b, a)

    val curatedPalette = listOf(
        Color(0xFF88A96E), // Japanese Matcha Green
        Color(0xFFB5C99A), // Soft Matcha Milk
        Color(0xFF4C6B35), // Deep Ceremonial Matcha
        Color(0xFF2E3E22), // Dark Matcha Moss
        Color(0xFFE8F0E2), // Matcha Cream
        Color(0xFF38BDF8), // Sky Blue
        Color(0xFF3F51B5), // Indigo
        Color(0xFF9C27B0), // Purple
        Color(0xFFE91E63), // Pink
        Color(0xFFFF5722), // Coral
        Color(0xFFFF9800), // Orange
        Color(0xFFFFEB3B), // Yellow
        Color(0xFFFFFFFF), // White
        Color(0xFF9E9E9E), // Grey
        Color(0xFF212121), // Charcoal Dark
        Color(0xFF000000)  // Black
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Color Preview Swatch over checkerboard so alpha is visible
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                ) {
                    CheckerboardBackground(modifier = Modifier.fillMaxSize(), cellSizeDp = 8f)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(currentColor)
                    )
                }

                // Curated Palette Grid
                Text("Curated Palette", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    curatedPalette.take(7).forEach { paletteColor ->
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(paletteColor)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable {
                                    r = paletteColor.red
                                    g = paletteColor.green
                                    b = paletteColor.blue
                                    a = 1f
                                    hexInput = formatArgbHex(Color(r, g, b, a).toArgb())
                                }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    curatedPalette.drop(7).take(7).forEach { paletteColor ->
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(paletteColor)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable {
                                    r = paletteColor.red
                                    g = paletteColor.green
                                    b = paletteColor.blue
                                    a = 1f
                                    hexInput = formatArgbHex(Color(r, g, b, a).toArgb())
                                }
                        )
                    }
                }

                if (allowTransparent) {
                    OutlinedButton(
                        onClick = {
                            r = 0f
                            g = 0f
                            b = 0f
                            a = 0f
                            hexInput = "#00000000"
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("color_picker_transparent_button")
                    ) {
                        Text("Set Transparent (Alpha 0)")
                    }
                }

                HorizontalDivider()

                // RGB & Alpha Sliders
                ColorSliderRow(label = "Red", value = r, onValueChange = {
                    r = it
                    hexInput = formatArgbHex(Color(r, g, b, a).toArgb())
                }, color = Color.Red)
                ColorSliderRow(label = "Green", value = g, onValueChange = {
                    g = it
                    hexInput = formatArgbHex(Color(r, g, b, a).toArgb())
                }, color = Color.Green)
                ColorSliderRow(label = "Blue", value = b, onValueChange = {
                    b = it
                    hexInput = formatArgbHex(Color(r, g, b, a).toArgb())
                }, color = Color.Blue)
                ColorSliderRow(label = "Alpha", value = a, onValueChange = {
                    a = it
                    hexInput = formatArgbHex(Color(r, g, b, a).toArgb())
                }, color = Color.Gray)

                // Hex Input
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { raw ->
                        hexInput = raw
                        if (raw.startsWith("#") && (raw.length == 7 || raw.length == 9)) {
                            try {
                                val parsed = android.graphics.Color.parseColor(raw)
                                val col = Color(parsed)
                                r = col.red
                                g = col.green
                                b = col.blue
                                if (raw.length == 9) a = col.alpha else a = 1f
                            } catch (_: Exception) {
                                // Invalid hex ignored
                            }
                        }
                    },
                    label = { Text("Hex Code (#RRGGBB or #AARRGGBB)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("color_picker_hex_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onColorSelected(currentColor) },
                modifier = Modifier.testTag("color_picker_apply_button")
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun ColorSliderRow(label: String, value: Float, onValueChange: (Float) -> Unit, color: Color) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            TypeableValueChip(
                value = value,
                label = label,
                range = 0f..1f,
                unit = "",
                formattedText = "${(value * 255).toInt()}",
                displayMultiplier = 255f,
                onValueCommitted = onValueChange
            )
        }
        SnappingSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..1f,
            paramName = label,
            colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color.copy(alpha = 0.7f)),
            modifier = Modifier.height(28.dp)
        )
    }
}
