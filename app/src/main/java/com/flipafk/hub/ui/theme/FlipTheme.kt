package com.flipafk.hub.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.flipafk.hub.model.AppColorPalette
import com.flipafk.hub.model.AppSurfaceMode
import com.flipafk.hub.model.ThemeConfig

@Composable
fun FlipTheme(
    themeConfig: ThemeConfig,
    forceAmoledEco: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val effectiveSurface = if (forceAmoledEco && themeConfig.surfaceMode != AppSurfaceMode.ONE_UI_LIGHT) {
        AppSurfaceMode.AMOLED_BLACK
    } else {
        themeConfig.surfaceMode
    }

    val colorScheme = if (
        themeConfig.palette == AppColorPalette.DYNAMIC_YOU &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        when (effectiveSurface) {
            AppSurfaceMode.ONE_UI_LIGHT -> dynamicLightColorScheme(context)
            AppSurfaceMode.ONE_UI_DARK -> dynamicDarkColorScheme(context)
            AppSurfaceMode.AMOLED_BLACK -> dynamicDarkColorScheme(context).copy(
                background = Color.Black,
                surface = Color(0xFF0E1117)
            )
        }
    } else {
        val primary = Color(themeConfig.palette.primaryHex)
        val secondary = Color(themeConfig.palette.secondaryHex)
        val tertiary = Color(themeConfig.palette.tertiaryHex)

        when (effectiveSurface) {
            AppSurfaceMode.ONE_UI_LIGHT -> lightColorScheme(
                primary = primary,
                onPrimary = Color.White,
                secondary = secondary,
                tertiary = tertiary,
                background = Color(0xFFF3F5F9),
                surface = Color(0xFFFFFFFF),
                surfaceVariant = Color(0xFFE5EAF2),
                onBackground = Color(0xFF0F172A),
                onSurface = Color(0xFF1E293B)
            )
            AppSurfaceMode.ONE_UI_DARK -> darkColorScheme(
                primary = primary,
                onPrimary = Color.White,
                secondary = secondary,
                tertiary = tertiary,
                background = Color(0xFF0C1018),
                surface = Color(0xFF171D28),
                surfaceVariant = Color(0xFF232C3D),
                onBackground = Color(0xFFF8FAFC),
                onSurface = Color(0xFFE2E8F0)
            )
            AppSurfaceMode.AMOLED_BLACK -> darkColorScheme(
                primary = primary,
                onPrimary = Color.White,
                secondary = secondary,
                tertiary = tertiary,
                background = Color(0xFF000000),
                surface = Color(0xFF10131A),
                surfaceVariant = Color(0xFF1C222E),
                onBackground = Color(0xFFF8FAFC),
                onSurface = Color(0xFFE2E8F0)
            )
        }
    }

    MaterialTheme(colorScheme = colorScheme, content = content)
}
