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
    EXTERNAL_DEX     // Màn hình rời THỰC qua cáp USB-C/HDMI hoặc phản chiếu TV (Miracast/DeX)
}

@Immutable
data class DisplayTargetInfo(
    val displayId: Int,
    val label: String,
    val widthPx: Int,
    val heightPx: Int,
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
    val externalResolutionText: String = "1920×1080",
    val availableDisplays: List<DisplayTargetInfo> = emptyList()
) {
    val isCompactCover: Boolean get() = mode == DisplayMode.FLEX_COVER
    // Chỉ true khi THỰC SỰ cắm màn hình rời / TV DeX (tuyệt đối KHÔNG nhận nhầm Flex Window làm màn hình rời!)
    val hasExternalDexDisplay: Boolean get() = externalDisplayId != null
    val hasCoverDisplay: Boolean get() = coverDisplayId != null

    companion object {
        @Suppress("DEPRECATION")
        fun from(context: Context, config: Configuration): DisplayProfile {
            val currentDisplayId = context.display?.displayId ?: Display.DEFAULT_DISPLAY
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val allDisplays = dm.displays

            val presentationIds = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
                .map { it.displayId }
                .toSet()

            var detectedCoverId: Int? = null
            var detectedExternalId: Int? = null
            var detectedExternalName: String? = null
            var detectedExternalRes = "1920×1080"

            val targets = allDisplays.map { disp ->
                val metrics = DisplayMetrics()
                runCatching { disp.getRealMetrics(metrics) }
                val wPx = metrics.widthPixels
                val hPx = metrics.heightPixels
                val minPx = minOf(wPx, hPx)
                val maxPx = maxOf(wPx, hPx)
                val ratio = if (minPx > 0) maxPx.toFloat() / minPx.toFloat() else 1f
                val nameLower = disp.name.lowercase()

                // Nhận diện chính xác Flex Window Z Flip 5 (~720x748, tỷ lệ gần vuông, hoặc tên chứa built-in/cover/sub)
                val isBuiltInCover = disp.displayId != Display.DEFAULT_DISPLAY && (
                    (maxPx in 360..1120 && ratio <= 1.38f) ||
                        nameLower.contains("built-in") ||
                        nameLower.contains("cover") ||
                        nameLower.contains("sub")
                    )

                // Màn hình rời DeX THỰC: khác DEFAULT_DISPLAY, KHÔNG phải Flex Window tích hợp, đang bật và lớn hơn Flex Window
                val isRealExternal = disp.displayId != Display.DEFAULT_DISPLAY &&
                    !isBuiltInCover &&
                    disp.state != Display.STATE_OFF &&
                    (disp.displayId in presentationIds || maxPx >= 1150)

                if (isBuiltInCover && detectedCoverId == null) {
                    detectedCoverId = disp.displayId
                }
                if (isRealExternal && detectedExternalId == null) {
                    detectedExternalId = disp.displayId
                    detectedExternalName = disp.name.ifBlank { "Màn hình rời #${disp.displayId}" }
                    if (wPx > 0 && hPx > 0) {
                        detectedExternalRes = "${maxOf(wPx, hPx)}×${minOf(wPx, hPx)}"
                    }
                }

                val friendlyName = when {
                    disp.displayId == Display.DEFAULT_DISPLAY -> "Màn hình trong"
                    isBuiltInCover -> "Màn ngoài Flex (${wPx}×${hPx})"
                    else -> disp.name.ifBlank { "Màn rời DeX #${disp.displayId}" }
                }

                DisplayTargetInfo(
                    displayId = disp.displayId,
                    label = friendlyName,
                    widthPx = wPx,
                    heightPx = hPx,
                    isCover = isBuiltInCover,
                    isExternal = isRealExternal
                )
            }

            val w = config.screenWidthDp
            val h = config.screenHeightDp
            val maxSide = maxOf(w, h)
            val minSide = minOf(w, h)
            val aspectRatio = if (minSide > 0) maxSide.toFloat() / minSide.toFloat() else 1f

            val mode = when {
                currentDisplayId != Display.DEFAULT_DISPLAY && currentDisplayId == detectedExternalId -> DisplayMode.EXTERNAL_DEX
                maxSide <= 460 && aspectRatio <= 1.38f -> DisplayMode.FLEX_COVER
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
                externalResolutionText = detectedExternalRes,
                availableDisplays = targets
            )
        }
    }
}
