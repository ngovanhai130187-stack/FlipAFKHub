package com.flipafk.hub.model

import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.compose.runtime.Immutable

enum class DisplayMode {
    FLEX_COVER,      // Màn hình ngoài Z Flip 5 (~720x748, tỷ lệ gần vuông)
    MAIN_FOLDABLE,   // Màn hình chính khi mở máy
    EXTERNAL_DEX     // Màn hình rời qua cáp USB-C/HDMI hoặc phản chiếu TV (Smart View/Miracast)
}

@Immutable
data class DisplayTargetInfo(
    val displayId: Int,
    val label: String,
    val isCover: Boolean,
    val isExternal: Boolean
)

@Immutable
data class DisplayProfile(
    val displayId: Int,
    val widthDp: Int,
    val heightDp: Int,
    val densityDpi: Int,
    val mode: DisplayMode,
    val coverDisplayId: Int? = null,
    val externalDisplayId: Int? = null,
    val externalDisplayName: String? = null,
    val availableDisplays: List<DisplayTargetInfo> = emptyList()
) {
    val isCompactCover: Boolean get() = mode == DisplayMode.FLEX_COVER
    val hasExternalDisplay: Boolean get() = externalDisplayId != null
    val hasCoverDisplay: Boolean get() = coverDisplayId != null

    companion object {
        @Suppress("DEPRECATION")
        fun from(context: Context, config: Configuration): DisplayProfile {
            val currentDisplayId = context.display?.displayId ?: Display.DEFAULT_DISPLAY
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val allDisplays = dm.displays

            val presentationDisplays = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }

            var detectedCoverId: Int? = null
            var detectedExternalId: Int? = presentationDisplays.firstOrNull()?.displayId
            var detectedExternalName: String? = presentationDisplays.firstOrNull()?.name

            val targets = allDisplays.map { disp ->
                val metrics = DisplayMetrics()
                runCatching { disp.getRealMetrics(metrics) }
                val minPx = minOf(metrics.widthPixels, metrics.heightPixels)
                val maxPx = maxOf(metrics.widthPixels, metrics.heightPixels)
                val ratio = if (minPx > 0) maxPx.toFloat() / minPx.toFloat() else 1f
                val isSquareCover = disp.displayId != Display.DEFAULT_DISPLAY &&
                    maxPx in 400..1100 && ratio <= 1.35f

                val isPresentation = presentationDisplays.any { it.displayId == disp.displayId }
                val isExternal = disp.displayId != Display.DEFAULT_DISPLAY && !isSquareCover && (isPresentation || maxPx > 1100)

                if (isSquareCover && detectedCoverId == null) {
                    detectedCoverId = disp.displayId
                }
                if (isExternal && detectedExternalId == null) {
                    detectedExternalId = disp.displayId
                    detectedExternalName = disp.name
                }

                val friendlyName = when {
                    disp.displayId == Display.DEFAULT_DISPLAY -> "Màn hình chính"
                    isSquareCover -> "Flex Window (${metrics.widthPixels}×${metrics.heightPixels})"
                    else -> disp.name.ifBlank { "Màn hình rời #${disp.displayId}" }
                }

                DisplayTargetInfo(
                    displayId = disp.displayId,
                    label = friendlyName,
                    isCover = isSquareCover,
                    isExternal = isExternal
                )
            }

            // Nếu đang chạy chính trên Flex Window mà Z Flip 5 map làm display hiện tại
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

            if (mode == DisplayMode.FLEX_COVER && detectedCoverId == null) {
                detectedCoverId = currentDisplayId
            }

            return DisplayProfile(
                displayId = currentDisplayId,
                widthDp = w,
                heightDp = h,
                densityDpi = config.densityDpi,
                mode = mode,
                coverDisplayId = detectedCoverId,
                externalDisplayId = detectedExternalId,
                externalDisplayName = detectedExternalName,
                availableDisplays = targets
            )
        }
    }
}
