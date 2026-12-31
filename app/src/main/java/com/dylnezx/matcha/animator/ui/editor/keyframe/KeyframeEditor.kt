package com.dylnezx.matcha.animator.ui.editor.keyframe

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.SpeedCurve

@Composable
fun KeyframeEditor(
    keyframe: Keyframe<Float>,
    onKeyframeChanged: (Keyframe<Float>) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCurveDialog by remember { mutableStateOf(false) }

    Column(modifier = modifier.padding(8.dp)) {
        Text("Keyframe at ${keyframe.timeMs}ms", style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(4.dp))
        Text("Value: ${keyframe.value}", style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = { showCurveDialog = true }) {
            Text("Edit Speed Curve (${keyframe.curve.type})")
        }

        if (showCurveDialog) {
            SpeedCurveGraphEditorDialog(
                curve = keyframe.curve,
                onCurveSelected = { newCurve ->
                    onKeyframeChanged(keyframe.copy(curve = newCurve))
                    showCurveDialog = false
                },
                onDismiss = { showCurveDialog = false }
            )
        }
    }
}
