package com.aether.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Claude-inspired warm alabaster & deep charcoal palette
val AetherTerracotta = Color(0xFFD97757)
val AetherTerracottaDark = Color(0xFFE28769)

private val AetherLightColors = lightColorScheme(
    primary = AetherTerracotta,
    onPrimary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF3EFE6),
    onSecondaryContainer = Color(0xFF4A463F),
    background = Color(0xFFFAF9F5),
    onBackground = Color(0xFF1F1E1B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F1E1B),
    onSurfaceVariant = Color(0xFF66625A),
    outlineVariant = Color(0xFFE6E1D6)
)

private val AetherDarkColors = darkColorScheme(
    primary = AetherTerracottaDark,
    onPrimary = Color(0xFF1C1B18),
    secondaryContainer = Color(0xFF2B2925),
    onSecondaryContainer = Color(0xFFD6D1C7),
    background = Color(0xFF1A1917),
    onBackground = Color(0xFFF2EFE9),
    surface = Color(0xFF23221F),
    onSurface = Color(0xFFF2EFE9),
    onSurfaceVariant = Color(0xFFA8A39A),
    outlineVariant = Color(0xFF35332E)
)

@Composable
fun AetherTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) AetherDarkColors else AetherLightColors,
        content = content
    )
}
