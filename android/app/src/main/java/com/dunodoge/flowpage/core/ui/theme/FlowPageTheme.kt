package com.dunodoge.flowpage.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

/**
 * Application theme built on Material3 (design D03). It extends Material's colour scheme with the
 * semantic [AppColorTokens] and additionally provides typography, spacing, shape and feedback token
 * sets through composition locals. Both light and dark themes share the same semantic set, so a
 * screen never needs to branch on day/night or hard-code a colour.
 */
@Composable
fun FlowPageTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkAppColors else LightAppColors
    val feedback = if (darkTheme) DarkAppFeedback else LightAppFeedback
    val typography = remember { appTypographyTokens() }
    val shapes = remember { AppShapes }
    val spacing = remember { AppSpacing }

    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalAppTypography provides typography,
        LocalAppSpacing provides spacing,
        LocalAppShapes provides shapes,
        LocalAppFeedback provides feedback,
    ) {
        MaterialTheme(
            colorScheme = appColorScheme(colors, darkTheme),
            typography = Typography(),
            shapes = AppMaterialShapes,
            content = content,
        )
    }
}