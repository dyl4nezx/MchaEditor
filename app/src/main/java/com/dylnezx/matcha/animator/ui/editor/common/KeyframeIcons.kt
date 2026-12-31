package com.dylnezx.matcha.animator.ui.editor.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

val KeyframeRhombusFilled: ImageVector by lazy {
    ImageVector.Builder(
        name = "KeyframeRhombusFilled",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero
        ) {
            moveTo(12f, 2.5f)
            lineTo(21.5f, 12f)
            lineTo(12f, 21.5f)
            lineTo(2.5f, 12f)
            close()
        }
    }.build()
}

val KeyframeRhombusOutlined: ImageVector by lazy {
    ImageVector.Builder(
        name = "KeyframeRhombusOutlined",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter
        ) {
            moveTo(12f, 3.5f)
            lineTo(20.5f, 12f)
            lineTo(12f, 20.5f)
            lineTo(3.5f, 12f)
            close()
        }
    }.build()
}
