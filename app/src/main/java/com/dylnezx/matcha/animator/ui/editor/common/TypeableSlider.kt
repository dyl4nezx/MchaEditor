package com.dylnezx.matcha.animator.ui.editor.common

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Calculates smart magnetic snap points based on parameter name and value range.
 */
fun buildDefaultSnapPoints(
    range: ClosedFloatingPointRange<Float>,
    paramName: String = ""
): List<Float> {
    val span = range.endInclusive - range.start
    if (span <= 0f) return listOf(range.start)

    val points = mutableListOf<Float>()
    val lower = paramName.lowercase()

    // 0 is always a primary snap point if in range
    if (0f >= range.start && 0f <= range.endInclusive) {
        points.add(0f)
    }

    // Angle / Rotation / Yaw / Roll (degree-based ranges)
    if (lower.contains("rot") || lower.contains("angle") || lower.contains("fov") ||
        lower.contains("yaw") || lower.contains("roll") ||
        ((lower.contains("phase") || lower.contains("stereo") || lower.contains("pitch")) && span > 48f)
    ) {
        val standardAngles = listOf(-360f, -270f, -180f, -135f, -90f, -45f, 45f, 90f, 135f, 180f, 270f, 360f)
        standardAngles.forEach { a ->
            if (a >= range.start && a <= range.endInclusive) points.add(a)
        }
        if (lower.contains("fov")) {
            listOf(30f, 60f, 75f).forEach { a ->
                if (a >= range.start && a <= range.endInclusive) points.add(a)
            }
        }
    }

    // Audio pitch semitones (-24..24 / -12..12)
    if ((lower.contains("pitch") || lower.contains("semitone")) && span <= 48f) {
        listOf(-24f, -12f, -7f, -5f, 0f, 5f, 7f, 12f, 24f).forEach { p ->
            if (p >= range.start && p <= range.endInclusive) points.add(p)
        }
    }

    // Scale, Zoom, Speed, Multiplier, Width/Height ratios
    if (lower.contains("scale") || lower.contains("zoom") || lower.contains("mult") || lower.contains("speed")) {
        listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.5f, 2.0f, 3.0f, 4.0f, 5.0f).forEach { s ->
            if (s >= range.start && s <= range.endInclusive) points.add(s)
        }
    }

    // Pivot
    if (lower.contains("pivot")) {
        listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { p ->
            if (p >= range.start && p <= range.endInclusive) points.add(p)
        }
    }

    // Volume (0..2)
    if (lower.contains("volume")) {
        listOf(0f, 0.5f, 1.0f, 1.5f, 2.0f).forEach { v ->
            if (v >= range.start && v <= range.endInclusive) points.add(v)
        }
    }

    // BPM
    if (lower.contains("bpm")) {
        listOf(60f, 80f, 90f, 100f, 110f, 120f, 128f, 130f, 140f, 150f, 160f, 174f, 180f, 200f).forEach { b ->
            if (b >= range.start && b <= range.endInclusive) points.add(b)
        }
    }

    // Normalized 0..1 or -1..1 ranges (Opacity, Mix, Amount, Feedback, etc.)
    if (range.start in -0.05f..0.05f && range.endInclusive in 0.95f..1.05f) {
        listOf(0.25f, 0.5f, 0.75f, 1.0f).forEach { points.add(it) }
    } else if (range.start in -1.05f..-0.85f && range.endInclusive in 0.85f..1.05f) {
        listOf(-0.5f, 0.5f).forEach {
            if (it >= range.start && it <= range.endInclusive) points.add(it)
        }
    } else if (range.start in -105f..0.05f && range.endInclusive in 95f..105f) {
        listOf(-75f, -50f, -25f, 25f, 50f, 75f, 100f).forEach {
            if (it >= range.start && it <= range.endInclusive) points.add(it)
        }
    }

    // General clean snap points (1.00, 2.00, 3.00, ... or rounded multiples) for all
    // Effects, Transform, Audio, 3D, and Other ranges that have fewer than 2 interior anchors.
    val interiorCount = points.count { it > range.start + 1e-4f && it < range.endInclusive - 1e-4f }
    if (interiorCount == 0 || (interiorCount == 1 && points.contains(0f) && span > 1f)) {
        val step = when {
            span <= 0.6f -> 0.1f
            span <= 1.2f -> 0.25f
            span <= 3.5f -> 0.5f
            span <= 12.5f -> 1f
            span <= 28f -> 5f
            span <= 65f -> 10f
            span <= 130f -> 20f
            span <= 300f -> 50f
            span <= 600f -> 100f
            span <= 2500f -> 250f
            else -> {
                val rawStep = span / 8f
                val mag = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(rawStep.toDouble()))).toFloat()
                val norm = rawStep / mag
                val nice = when {
                    norm <= 1.5f -> 1f
                    norm <= 3f -> 2f
                    norm <= 7f -> 5f
                    else -> 10f
                }
                nice * mag
            }
        }
        val firstMult = kotlin.math.ceil((range.start + 1e-4f) / step).toInt()
        val lastMult = kotlin.math.floor((range.endInclusive - 1e-4f) / step).toInt()
        if (lastMult >= firstMult && (lastMult - firstMult) <= 24) {
            for (k in firstMult..lastMult) {
                val candidate = k * step
                if (candidate > range.start && candidate < range.endInclusive) {
                    points.add(round(candidate * 1000f) / 1000f)
                }
            }
        }
    }

    // Range extremes
    points.add(range.start)
    points.add(range.endInclusive)

    return points.distinct().sorted()
}

/**
 * Computes normalized track positions (0f..1f) for magnetic snap point dot markings.
 * Excludes exact track extremes (0f and 1f) since track boundaries already act as end stops.
 */
fun computeSnapDotFractions(
    range: ClosedFloatingPointRange<Float>,
    paramName: String = "",
    customSnapPoints: List<Float>? = null
): List<Float> {
    val span = range.endInclusive - range.start
    if (span <= 0f) return emptyList()
    val points = customSnapPoints ?: buildDefaultSnapPoints(range, paramName)
    return points
        .asSequence()
        .map { ((it - range.start) / span).coerceIn(0f, 1f) }
        .filter { it in 0.005f..0.995f }
        .distinct()
        .sorted()
        .toList()
}

data class SliderSnapResult(
    val snappedValue: Float,
    val snapPoint: Float?
)

/**
 * Evaluates a raw slider value against magnetic snap points and returns both the
 * resulting value and the matched canonical snap point (if within snap threshold).
 */
fun evaluateSliderSnap(
    raw: Float,
    range: ClosedFloatingPointRange<Float>,
    paramName: String = "",
    customSnapPoints: List<Float>? = null,
    snapToInt: Boolean = false
): SliderSnapResult {
    val span = range.endInclusive - range.start
    if (span <= 0f) return SliderSnapResult(raw, null)

    val points = customSnapPoints ?: buildDefaultSnapPoints(range, paramName)
    val threshold = when {
        snapToInt && customSnapPoints == null -> (span * 0.008f).coerceIn(0.8f, 1.8f)
        span >= 1000f -> (span * 0.015f).coerceIn(12f, 30f)
        span >= 20f -> (span * 0.018f).coerceIn(1.0f, 10f)
        else -> (span * 0.05f).coerceIn(0.02f, 0.08f)
    }

    var bestPoint: Float? = null
    var bestDist = Float.MAX_VALUE
    for (pt in points) {
        val d = abs(raw - pt)
        if (d <= threshold && d < bestDist) {
            bestDist = d
            bestPoint = pt
        }
    }
    if (bestPoint != null) {
        val clamped = bestPoint.coerceIn(range.start, range.endInclusive)
        return SliderSnapResult(snappedValue = clamped, snapPoint = clamped)
    }

    if (snapToInt) {
        return SliderSnapResult(
            snappedValue = round(raw).coerceIn(range.start, range.endInclusive),
            snapPoint = null
        )
    }

    // Clean integer micro-snap for wider ranges
    if (span >= 30f) {
        val r = round(raw)
        if (abs(raw - r) <= 0.35f) {
            return SliderSnapResult(
                snappedValue = r.coerceIn(range.start, range.endInclusive),
                snapPoint = null
            )
        }
    }

    return SliderSnapResult(
        snappedValue = raw.coerceIn(range.start, range.endInclusive),
        snapPoint = null
    )
}

/**
 * Snaps a raw slider value to nearby magnetic snap points or clean step intervals.
 */
fun snapSliderValue(
    raw: Float,
    range: ClosedFloatingPointRange<Float>,
    paramName: String = "",
    customSnapPoints: List<Float>? = null,
    snapToInt: Boolean = false
): Float = evaluateSliderSnap(
    raw = raw,
    range = range,
    paramName = paramName,
    customSnapPoints = customSnapPoints,
    snapToInt = snapToInt
).snappedValue

/**
 * Tappable Chip/Badge displaying the current value with an edit hint.
 * When tapped, opens TypeableValueDialog to type any exact amount.
 */
@Composable
fun TypeableValueChip(
    value: Float,
    label: String,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    formattedText: String? = null,
    displayMultiplier: Float = 1f,
    snapToInt: Boolean = false,
    onValueCommitted: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var showDialog by remember { mutableStateOf(false) }

    val displayVal = value * displayMultiplier
    val displayText = formattedText ?: when {
        unit == "%" -> "${displayVal.roundToInt()}%"
        unit == "x" -> "${String.format("%.2f", displayVal)} x"
        snapToInt -> if (unit.isNotBlank()) "${displayVal.roundToInt()} $unit" else "${displayVal.roundToInt()}"
        unit.isNotBlank() -> {
            val isInt = (range.endInclusive - range.start) * displayMultiplier > 10f && abs(displayVal - round(displayVal)) < 0.05f
            if (isInt) "${displayVal.roundToInt()} $unit" else "${String.format("%.1f", displayVal)} $unit"
        }
        else -> String.format("%.2f", displayVal)
    }

    Surface(
        onClick = { showDialog = true },
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)),
        modifier = modifier
            .heightIn(min = 28.dp)
            .testTag("typeable_chip_${label.lowercase().replace(" ", "_")}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = displayText,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                imageVector = Icons.Filled.Edit,
                contentDescription = "Type exact $label",
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f),
                modifier = Modifier.size(11.dp)
            )
        }
    }

    if (showDialog) {
        TypeableValueDialog(
            title = label,
            currentValue = value,
            range = range,
            unit = unit,
            displayMultiplier = displayMultiplier,
            snapToInt = snapToInt,
            onDismiss = { showDialog = false },
            onConfirm = { newVal ->
                showDialog = false
                onValueCommitted(newVal)
            }
        )
    }
}

/**
 * Fast, focused dialog allowing the user to type an exact adjustment amount.
 */
@Composable
fun TypeableValueDialog(
    title: String,
    currentValue: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    displayMultiplier: Float = 1f,
    snapToInt: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (Float) -> Unit
) {
    val safeMult = if (displayMultiplier == 0f) 1f else displayMultiplier
    val dispStart = range.start * safeMult
    val dispEnd = range.endInclusive * safeMult
    val dispCurrent = currentValue * safeMult

    fun formatForEdit(v: Float): String {
        return if (snapToInt || (abs(v - round(v)) < 0.005f && (dispEnd - dispStart) >= 8f)) {
            round(v).toInt().toString()
        } else {
            String.format("%.2f", v).trimEnd('0').trimEnd('.')
        }
    }

    val initialText = formatForEdit(dispCurrent)

    var textFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = initialText,
                selection = TextRange(initialText.length)
            )
        )
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun tryCommit() {
        val cleaned = textFieldValue.text.trim().replace(",", ".")
        val parsed = cleaned.toFloatOrNull()
        if (parsed != null) {
            val raw = (parsed / safeMult).coerceIn(range.start, range.endInclusive)
            val finalVal = if (snapToInt) round(raw).coerceIn(range.start, range.endInclusive) else raw
            onConfirm(finalVal)
        } else {
            errorMessage = "Enter a valid number"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .widthIn(max = 380.dp),
        title = {
            Text(
                text = "Set $title",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Range: ${formatForEdit(dispStart)} to ${formatForEdit(dispEnd)}${if (unit.isNotBlank()) " $unit" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (dispStart < 0f) {
                        FilledTonalButton(
                            onClick = {
                                val t = textFieldValue.text.trim()
                                val toggled = if (t.startsWith("-")) t.removePrefix("-") else "-$t"
                                textFieldValue = TextFieldValue(toggled, TextRange(toggled.length))
                                errorMessage = null
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("typeable_value_negate")
                        ) {
                            Text("+/-", fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedTextField(
                        value = textFieldValue,
                        onValueChange = {
                            textFieldValue = it
                            errorMessage = null
                        },
                        singleLine = true,
                        isError = errorMessage != null,
                        label = { Text(if (unit.isNotBlank()) "Amount ($unit)" else "Amount") },
                        trailingIcon = {
                            if (textFieldValue.text.isNotEmpty()) {
                                IconButton(onClick = {
                                    textFieldValue = TextFieldValue("")
                                    errorMessage = null
                                }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Clear")
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { tryCommit() }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("typeable_value_input")
                    )
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // Quick preset buttons
                val presets = remember(title, range, safeMult) {
                    buildList {
                        add("Min" to dispStart)
                        if (0f > dispStart && 0f < dispEnd) {
                            add("0" to 0f)
                        }
                        val mid = (dispStart + dispEnd) / 2f
                        if (abs(mid - 0f) > 0.01f && abs(mid - dispStart) > 0.01f && abs(mid - dispEnd) > 0.01f) {
                            if (safeMult == 1f && 1f > dispStart && 1f < dispEnd &&
                                (title.contains("Scale", true) || title.contains("Mix", true) || title.contains("Speed", true))
                            ) {
                                add("1.0" to 1f)
                            } else if (safeMult == 100f && 100f > dispStart && 100f < dispEnd) {
                                add("100%" to 100f)
                            } else if (safeMult == 100f && 50f > dispStart && 50f < dispEnd) {
                                add("50%" to 50f)
                            } else {
                                add(formatForEdit(mid) to mid)
                            }
                        }
                        if ((title.contains("Rotat", true) || title.contains("Angle", true)) &&
                            90f > dispStart && 90f < dispEnd
                        ) {
                            add("90°" to 90f)
                        }
                        add("Max" to dispEnd)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { (presetLabel, pVal) ->
                        FilledTonalButton(
                            onClick = {
                                val str = formatForEdit(pVal)
                                textFieldValue = TextFieldValue(str, TextRange(str.length))
                                errorMessage = null
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text(presetLabel, fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { tryCommit() },
                modifier = Modifier.testTag("typeable_value_confirm")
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

internal fun performSnapHaptic(
    view: View,
    haptic: HapticFeedback,
    isMajorSnap: Boolean = true
) {
    val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        if (isMajorSnap) HapticFeedbackConstants.SEGMENT_TICK
        else HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
    } else {
        if (isMajorSnap) HapticFeedbackConstants.CONTEXT_CLICK
        else HapticFeedbackConstants.CLOCK_TICK
    }
    var fired = false
    try {
        fired = view.performHapticFeedback(constant)
    } catch (_: Exception) {
    }
    val isPlatformHaptic = haptic.javaClass.name.contains("Platform", ignoreCase = true)
    if (!fired || !isPlatformHaptic) {
        try {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } catch (_: Exception) {
        }
    }
}

internal fun performSliderEndHaptic(
    view: View,
    haptic: HapticFeedback? = null
) {
    val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        HapticFeedbackConstants.GESTURE_END
    } else {
        HapticFeedbackConstants.VIRTUAL_KEY_RELEASE
    }
    var fired = false
    try {
        fired = view.performHapticFeedback(constant)
    } catch (_: Exception) {
    }
    if (haptic != null) {
        val isPlatformHaptic = haptic.javaClass.name.contains("Platform", ignoreCase = true)
        if (!fired || !isPlatformHaptic) {
            try {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * Material3 Slider with magnetic snap dot markings on the track and tactile haptic feedback
 * across magnetic snap anchors, continuous scrubbing detents, endpoints, and drag release.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnappingSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    paramName: String = "",
    customSnapPoints: List<Float>? = null,
    snapToInt: Boolean = false,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val coercedValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0f)
    val initialFraction = if (span > 0f) {
        ((coercedValue - valueRange.start) / span).coerceIn(0f, 1f)
    } else 0f
    val scrubDetentCount = remember(span, snapToInt) {
        if (snapToInt && span in 1f..48f) span.roundToInt().coerceAtLeast(1) else 24
    }
    val minScrubFractionDelta = 1f / scrubDetentCount
    val dotFractions = remember(valueRange, paramName, customSnapPoints, steps) {
        if (steps > 0) emptyList()
        else computeSnapDotFractions(
            range = valueRange,
            paramName = paramName,
            customSnapPoints = customSnapPoints
        )
    }
    val zeroFraction = remember(valueRange, span) {
        if (span > 0f && valueRange.start < 0f && valueRange.endInclusive > 0f) {
            ((0f - valueRange.start) / span).coerceIn(0f, 1f)
        } else null
    }
    val initialEval = remember(valueRange, paramName, customSnapPoints, snapToInt) {
        evaluateSliderSnap(coercedValue, valueRange, paramName, customSnapPoints, snapToInt)
    }
    var lastMagneticSnap by remember { mutableStateOf(initialEval.snapPoint) }
    var lastSteppedValue by remember { mutableFloatStateOf(coercedValue) }
    var lastEmittedValue by remember { mutableFloatStateOf(coercedValue) }
    var lastTickFraction by remember { mutableFloatStateOf(initialFraction) }
    var hasChangedDuringGesture by remember { mutableStateOf(false) }
    if (abs(coercedValue - lastEmittedValue) > 1e-4f) {
        lastEmittedValue = coercedValue
        lastSteppedValue = coercedValue
        lastTickFraction = initialFraction
        hasChangedDuringGesture = false
        lastMagneticSnap = evaluateSliderSnap(
            raw = coercedValue,
            range = valueRange,
            paramName = paramName,
            customSnapPoints = customSnapPoints,
            snapToInt = snapToInt
        ).snapPoint
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Slider(
            value = coercedValue,
            onValueChange = { raw ->
                val eval = evaluateSliderSnap(
                    raw = raw,
                    range = valueRange,
                    paramName = paramName,
                    customSnapPoints = customSnapPoints,
                    snapToInt = snapToInt
                )
                if (steps > 0) {
                    val stepped = if (eval.snapPoint != null) {
                        eval.snappedValue
                    } else {
                        raw.coerceIn(valueRange.start, valueRange.endInclusive)
                    }
                    if (abs(stepped - lastSteppedValue) > 1e-4f) {
                        lastSteppedValue = stepped
                        lastTickFraction = if (span > 0f) {
                            ((stepped - valueRange.start) / span).coerceIn(0f, 1f)
                        } else 0f
                        hasChangedDuringGesture = true
                        val atEndpoint = span > 0f && (
                            abs(stepped - valueRange.start) < 1e-4f ||
                                abs(stepped - valueRange.endInclusive) < 1e-4f
                            )
                        performSnapHaptic(view, haptic, isMajorSnap = eval.snapPoint != null || atEndpoint)
                    }
                    lastEmittedValue = stepped
                    onValueChange(stepped)
                } else {
                    val snapped = eval.snappedValue
                    val newFraction = if (span > 0f) {
                        ((snapped - valueRange.start) / span).coerceIn(0f, 1f)
                    } else 0f
                    val atEndpoint = span > 0f && (
                        abs(snapped - valueRange.start) < 1e-4f ||
                            abs(snapped - valueRange.endInclusive) < 1e-4f
                        )
                    val effectiveSnap = eval.snapPoint ?: if (atEndpoint) snapped else null
                    if (abs(snapped - lastEmittedValue) > 1e-4f) {
                        hasChangedDuringGesture = true
                    }
                    if (effectiveSnap != null) {
                        if (effectiveSnap != lastMagneticSnap) {
                            lastMagneticSnap = effectiveSnap
                            lastSteppedValue = snapped
                            lastTickFraction = newFraction
                            performSnapHaptic(view, haptic, isMajorSnap = true)
                        }
                    } else {
                        lastMagneticSnap = null
                        if (snapToInt && span <= 48f && abs(snapped - lastSteppedValue) >= 1f) {
                            lastSteppedValue = snapped
                            lastTickFraction = newFraction
                            performSnapHaptic(view, haptic, isMajorSnap = false)
                        } else if (abs(newFraction - lastTickFraction) >= minScrubFractionDelta) {
                            lastSteppedValue = snapped
                            lastTickFraction = newFraction
                            performSnapHaptic(view, haptic, isMajorSnap = false)
                        }
                    }
                    lastEmittedValue = snapped
                    onValueChange(snapped)
                }
            },
            onValueChangeFinished = {
                if (hasChangedDuringGesture) {
                    hasChangedDuringGesture = false
                    performSliderEndHaptic(view, haptic)
                }
                onValueChangeFinished?.invoke()
            },
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            colors = colors,
            modifier = Modifier.fillMaxWidth()
        )
        if (dotFractions.isNotEmpty()) {
            val activeDotColor = colors.activeTickColor.copy(
                alpha = maxOf(colors.activeTickColor.alpha, 0.82f)
            )
            val inactiveDotColor = colors.inactiveTickColor.copy(
                alpha = maxOf(colors.inactiveTickColor.alpha, 0.75f)
            )
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .testTag("slider_snap_dots")
            ) {
                val currentFraction = if (span > 0f) {
                    ((coercedValue - valueRange.start) / span).coerceIn(0f, 1f)
                } else 0f
                val thumbX = currentFraction * size.width
                val gapHalfPx = 16.dp.toPx()
                val minDotSpacingPx = 12.dp.toPx()
                val normalDotRadius = 2.dp.toPx()
                val zeroDotRadius = 2.6.dp.toPx()
                val cy = size.height / 2f
                var lastDrawnX = Float.NEGATIVE_INFINITY
                for (fraction in dotFractions) {
                    val x = fraction * size.width
                    val isZeroAnchor = zeroFraction != null && abs(fraction - zeroFraction) < 0.005f
                    if (!isZeroAnchor && x - lastDrawnX < minDotSpacingPx) continue
                    lastDrawnX = x
                    if (abs(x - thumbX) < gapHalfPx) continue
                    val dotColor = if (fraction <= currentFraction) activeDotColor else inactiveDotColor
                    val radius = if (isZeroAnchor) zeroDotRadius else normalDotRadius
                    drawCircle(
                        color = dotColor,
                        radius = radius,
                        center = Offset(x, cy)
                    )
                }
            }
        }
    }
}

