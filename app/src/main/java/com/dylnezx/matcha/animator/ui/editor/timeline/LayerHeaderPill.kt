package com.dylnezx.matcha.animator.ui.editor.timeline

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.TextLayer

internal fun computeHeaderPillWidthDp(rowHeightDp: Float): Float {
    val safeH = rowHeightDp.coerceIn(20f, 140f)
    return (safeH * 2.74f).coerceIn(54f, 72f)
}

@Composable
fun LayerHeaderPill(
    layer: Layer,
    depth: Int = 0,
    rowHeightDp: Float = 24f,
    onToggleVisibility: () -> Unit,
    onSelect: () -> Unit,
    onLongPress: () -> Unit = {},
    eyeTestTag: String = "layer_visibility_toggle_${layer.id}",
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val safeH = rowHeightDp.coerceIn(20f, 140f)
    val pillHeightDp = (safeH * 1.13f).dp
    val pillWidthDp = computeHeaderPillWidthDp(safeH).dp
    val eyeInsetDp = (safeH * 0.34f).coerceIn(6f, 14f).dp
    val eyeIconSizeDp = (safeH * 0.72f).coerceIn(13f, 22f).dp
    val tileSizeDp = (safeH * 0.69f).coerceIn(14f, 34f).dp
    val pillShape = RoundedCornerShape(
        topStart = 0.dp,
        bottomStart = 0.dp,
        topEnd = pillHeightDp / 2f,
        bottomEnd = pillHeightDp / 2f
    )

    Box(
        modifier = modifier
            .padding(start = (depth * 8).dp)
            .width(pillWidthDp)
            .height(pillHeightDp)
            .clip(pillShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(layer.id) {
                detectTapGestures(
                    onTap = { currentOnSelect() },
                    onLongPress = { currentOnLongPress() }
                )
            }
            .testTag("layer_header_pill_${layer.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = eyeInsetDp, end = (safeH * 0.22f).coerceIn(4f, 8f).dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width((eyeIconSizeDp + 8.dp))
                    .clickable(onClick = onToggleVisibility)
                    .semantics {
                        contentDescription = if (layer.isVisible) "Hide ${layer.name}" else "Show ${layer.name}"
                    }
                    .testTag(eyeTestTag),
                contentAlignment = Alignment.CenterStart
            ) {
                Icon(
                    imageVector = if (layer.isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    contentDescription = null,
                    tint = if (layer.isVisible) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    },
                    modifier = Modifier.size(eyeIconSizeDp)
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            LayerHeaderThumbnailTile(
                layer = layer,
                context = context,
                tileSizeDp = tileSizeDp
            )
        }
    }
}

@Composable
private fun LayerHeaderThumbnailTile(
    layer: Layer,
    context: android.content.Context,
    tileSizeDp: androidx.compose.ui.unit.Dp
) {
    val tileShape = RoundedCornerShape(2.dp)
    Box(
        modifier = Modifier
            .size(tileSizeDp)
            .clip(tileShape),
        contentAlignment = Alignment.Center
    ) {
        when (layer) {
            is MediaLayer -> {
                val thumb by produceState<Bitmap?>(
                    initialValue = TimelineMediaPreviewCache.getCachedThumbnail(layer.uri),
                    layer.uri
                ) {
                    value = TimelineMediaPreviewCache.getOrDecodeThumbnail(context, layer.uri)
                }
                if (thumb != null) {
                    Image(
                        bitmap = thumb!!.asImageBitmap(),
                        contentDescription = "${layer.name} thumbnail",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = getLayerIcon(layer),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(tileSizeDp * 0.85f)
                    )
                }
            }
            is ShapeLayer -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(layer.fillColor), tileShape)
                        .border(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), tileShape)
                )
            }
            is TextLayer -> {
                val previewChars = layer.text.trim().take(2)
                if (previewChars.isNotEmpty()) {
                    Text(
                        text = previewChars,
                        color = Color(layer.textColor),
                        fontSize = (tileSizeDp.value * 0.56f).coerceIn(8f, 15f).sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                } else {
                    Icon(
                        imageVector = getLayerIcon(layer),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(tileSizeDp * 0.85f)
                    )
                }
            }
            is AudioLayer, is MidiNoteLayer, is Model3DLayer, is GroupLayer -> {
                Icon(
                    imageVector = getLayerIcon(layer),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(tileSizeDp * 0.85f)
                )
            }
        }
    }
}
