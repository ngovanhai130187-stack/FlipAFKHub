package com.flipafk.hub.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Bảng màu phong cách Samsung One UI 9 Dark / AMOLED
private val OneUi9AmoledScheme = darkColorScheme(
    primary = Color(0xFF3E8BFF),        // One UI 9 Signature Blue
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF34D399),      // AFK Active Mint
    tertiary = Color(0xFFA78BFA),       // DeX Accent Violet
    background = Color(0xFF000000),     // True AMOLED Black
    surface = Color(0xFF12151C),        // Frosted Card Surface
    surfaceVariant = Color(0xFF1E2430),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFE2E8F0)
)

@Composable
fun FlipTheme(
    ecoAmoled: Boolean = true,
    content: @Composable () -> Unit
) {
    val scheme = if (ecoAmoled) OneUi9AmoledScheme else OneUi9AmoledScheme.copy(
        background = Color(0xFF0A0D14),
        surface = Color(0xFF171C26)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
