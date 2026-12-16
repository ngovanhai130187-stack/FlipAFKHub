package com.flipafk.hub.model

import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.compose.runtime.Immutable

enum class DisplayMode {
    FLEX_COVER,      // Màn hình ngoài Z Flip 5 (~720x748, tỷ lệ gần vuông)
    MAIN_FOLDABLE,   // Màn hình chính khi mở máy
    EXTERNAL_DEX     // Màn hình rời qua cáp USB-C/HDMI hoặc phản chiếu TV (Smart View/Miracast)
}

@Immutable
data class DisplayProfile(
    val displayId: Int,
    val widthDp: Int,
    val heightDp: Int,
    val densityDpi: Int,
    val mode: DisplayMode,
    val externalDisplayId: Int? = null,
    val externalDisplayName: String? = null
) {
    val isCompactCover: Boolean get() = mode == DisplayMode.FLEX_COVER
    val hasExternalDisplay: Boolean get() = externalDisplayId != null

    companion object {
        fun from(context: Context, config: Configuration): DisplayProfile {
            val currentDisplayId = context.display?.displayId ?: Display.DEFAULT_DISPLAY
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

            // Tìm màn hình rời (USB-C / HDMI / Miracast / Smart View)
            val external = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }

            val w = config.screenWidthDp
            val h = config.screenHeightDp
            val maxSide = maxOf(w, h)
            val minSide = minOf(w, h)
            val aspectRatio = if (minSide > 0) maxSide.toFloat() / minSide.toFloat() else 1f

            val mode = when {
                currentDisplayId != Display.DEFAULT_DISPLAY && maxSide >= 600 -> DisplayMode.EXTERNAL_DEX
                maxSide <= 460 && aspectRatio <= 1.35f -> DisplayMode.FLEX_COVER
                else -> DisplayMode.MAIN_FOLDABLE
            }

            return DisplayProfile(
                displayId = currentDisplayId,
                widthDp = w,
                heightDp = h,
                densityDpi = config.densityDpi,
                mode = mode,
                externalDisplayId = external?.displayId,
                externalDisplayName = external?.name
            )
        }
    }
}
