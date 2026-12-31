package com.dylnezx.matcha.animator.ui.editor.audio

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.engine.audio.effects.misc.Tremolo
import kotlin.math.PI
import kotlin.math.sin

/**
 * GPU-accelerated wave visualizer for Tremolo effect.
 * Uses Android 13+ AGSL RuntimeShader to render the ADSR-shaped modulation waveform
 * entirely on the GPU fragment pipeline to prevent CPU thread contention and UI lag.
 */
@Composable
fun TremoloWaveVisualizerGpu(
    attack: Float,
    decay: Float,
    sustain: Float,
    release: Float,
    depth: Float,
    lfoShape: Int,
    playbackPhase: Float = 0f,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surfaceVariant

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(90.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
            .graphicsLayer() // GPU hardware layer
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val runtimeShader = remember { RuntimeShader(TREMOLO_AGSL) }
            val shaderBrush = remember(runtimeShader) { ShaderBrush(runtimeShader) }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer()
            ) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas
                runtimeShader.setFloatUniform("resolution", w, h)
                runtimeShader.setFloatUniform("uAttack", attack.coerceIn(0.01f, 0.45f))
                runtimeShader.setFloatUniform("uDecay", decay.coerceIn(0.01f, 0.45f))
                runtimeShader.setFloatUniform("uSustain", sustain.coerceIn(0f, 1f))
                runtimeShader.setFloatUniform("uRelease", release.coerceIn(0.01f, 0.45f))
                runtimeShader.setFloatUniform("uDepth", depth.coerceIn(0f, 1f))
                runtimeShader.setFloatUniform("uShape", lfoShape.toFloat())
                runtimeShader.setFloatUniform("uPhase", playbackPhase.coerceIn(0f, 1f))
                runtimeShader.setColorUniform("uColor", primaryColor.toArgb())
                drawRect(brush = shaderBrush)
            }
        } else {
            // High-performance CPU/Hardware canvas fallback without per-frame allocations
            val cachedPath = remember { Path() }
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer()
            ) {
                val w = size.width
                val h = size.height
                if (w <= 0 || h <= 0) return@Canvas

                val cycles = 2.0f
                val steps = 80
                cachedPath.reset()

                for (i in 0..steps) {
                    val normX = i.toFloat() / steps
                    val phase = (normX * cycles) % 1f
                    val raw = when (lfoShape) {
                        1 -> 0.5f + 0.5f * sin(2.0 * PI * phase).toFloat()
                        2 -> if (phase < 0.5f) 2f * phase else 2f * (1f - phase)
                        3 -> if (phase < 0.5f) 1f else 0f
                        4 -> phase
                        else -> Tremolo.evaluateAdsrEnvelope(phase, attack, decay, sustain, release)
                    }
                    val gain = 1f - depth * (1f - raw)
                    val y = h * 0.90f - gain * (h * 0.75f)
                    val x = normX * w
                    if (i == 0) cachedPath.moveTo(x, y) else cachedPath.lineTo(x, y)
                }

                drawPath(
                    path = cachedPath,
                    color = primaryColor,
                    style = Stroke(width = 3.dp.toPx())
                )

                // Cursor
                val cursorX = ((playbackPhase * cycles) % 1f) * w
                drawLine(
                    color = Color.White.copy(alpha = 0.85f),
                    start = Offset(cursorX, 0f),
                    end = Offset(cursorX, h),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }
    }
}

private const val TREMOLO_AGSL = """
    uniform float2 resolution;
    uniform float uAttack;
    uniform float uDecay;
    uniform float uSustain;
    uniform float uRelease;
    uniform float uDepth;
    uniform float uShape;
    uniform float uPhase;
    uniform half4 uColor;

    float evalEnvelope(float p) {
        float a = max(uAttack, 0.01);
        float dEnd = clamp(a + uDecay, a + 0.01, 0.90);
        float rStart = clamp(1.0 - uRelease, dEnd, 0.99);

        if (p < a) {
            return p / a;
        } else if (p < dEnd) {
            return 1.0 - (1.0 - uSustain) * ((p - a) / max(dEnd - a, 0.001));
        } else if (p < rStart) {
            return uSustain;
        } else {
            return uSustain * (1.0 - (p - rStart) / max(1.0 - rStart, 0.001));
        }
    }

    half4 main(float2 fragCoord) {
        float2 uv = fragCoord / resolution;
        float cycles = 2.0;
        float p = fract(uv.x * cycles);

        float raw;
        if (uShape == 1.0) {
            raw = 0.5 + 0.5 * sin(6.2831853 * p);
        } else if (uShape == 2.0) {
            raw = (p < 0.5) ? (2.0 * p) : (2.0 * (1.0 - p));
        } else if (uShape == 3.0) {
            raw = (p < 0.5) ? 1.0 : 0.0;
        } else if (uShape == 4.0) {
            raw = p;
        } else {
            raw = evalEnvelope(p);
        }

        float gain = 1.0 - uDepth * (1.0 - clamp(raw, 0.0, 1.0));
        // Map gain 0..1 to inverted Y coordinate with margins
        float waveY = 0.90 - gain * 0.75;
        float dist = abs(uv.y - waveY) * resolution.y;

        // Anti-aliased line drawing (thickness 2.5px) + glow
        float lineAlpha = smoothstep(2.5, 0.5, dist);
        float glowAlpha = smoothstep(14.0, 1.0, dist) * 0.28;

        // Fill below wave
        float fillAlpha = (uv.y >= waveY) ? clamp((uv.y - waveY) * 2.2, 0.0, 0.18) : 0.0;

        half4 baseCol = uColor;
        half4 outCol = baseCol * (lineAlpha + glowAlpha) + (baseCol * 0.5) * fillAlpha;

        // Cursor line
        float cursorX = fract(uPhase * cycles) * resolution.x;
        float cursorDist = abs(fragCoord.x - cursorX);
        if (cursorDist < 1.5) {
            outCol += half4(1.0, 1.0, 1.0, 0.75) * (1.5 - cursorDist);
        }

        return clamp(outCol, 0.0, 1.0);
    }
"""
