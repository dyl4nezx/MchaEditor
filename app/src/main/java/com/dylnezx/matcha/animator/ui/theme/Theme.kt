package com.dylnezx.matcha.animator.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = ProPrimaryDark,
    onPrimary = ProOnPrimaryDark,
    primaryContainer = ProPrimaryContainerDark,
    onPrimaryContainer = ProOnPrimaryContainerDark,
    secondary = ProSecondaryDark,
    onSecondary = ProOnSecondaryDark,
    secondaryContainer = MatchaGreenDark,
    onSecondaryContainer = MatchaCream,
    tertiary = MatchaGreenLight,
    onTertiary = ProOnPrimaryDark,
    background = ProBackgroundDark,
    onBackground = ProTextPrimaryDark,
    surface = ProSurfaceDark,
    onSurface = ProTextPrimaryDark,
    surfaceVariant = ProSurfaceVariantDark,
    onSurfaceVariant = ProTextSecondaryDark,
    surfaceContainerLowest = ProBackgroundDark,
    surfaceContainerLow = ProSurfaceDark,
    surfaceContainer = ProSurfaceDark,
    surfaceContainerHigh = ProSurfaceVariantDark,
    surfaceContainerHighest = ProOutlineDark,
    outline = ProOutlineDark,
    outlineVariant = ProOutlineDark.copy(alpha = 0.55f)
)

private val LightColorScheme = lightColorScheme(
    primary = ProPrimaryLight,
    onPrimary = ProOnPrimaryLight,
    primaryContainer = ProPrimaryContainerLight,
    onPrimaryContainer = ProOnPrimaryContainerLight,
    secondary = ProSecondaryLight,
    onSecondary = ProOnSecondaryLight,
    secondaryContainer = ProSurfaceVariantLight,
    onSecondaryContainer = ProTextPrimaryLight,
    tertiary = MatchaGreen,
    onTertiary = ProOnPrimaryLight,
    background = ProBackgroundLight,
    onBackground = ProTextPrimaryLight,
    surface = ProSurfaceLight,
    onSurface = ProTextPrimaryLight,
    surfaceVariant = ProSurfaceVariantLight,
    onSurfaceVariant = ProTextSecondaryLight,
    surfaceContainerLowest = ProSurfaceLight,
    surfaceContainerLow = ProBackgroundLight,
    surfaceContainer = ProSurfaceLight,
    surfaceContainerHigh = ProSurfaceVariantLight,
    surfaceContainerHighest = ProOutlineLight,
    outline = ProOutlineLight,
    outlineVariant = ProOutlineLight.copy(alpha = 0.65f)
)

@Composable
fun MatchaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            @Suppress("DEPRECATION")
            window.statusBarColor = colorScheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
