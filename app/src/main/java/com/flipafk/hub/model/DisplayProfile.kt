package com.flipafk.hub.model

import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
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
    val isExternal: Boolean,
    val isActiveOn: Boolean = true
)

@Immutable
data class DisplayProfile(
    val displayId: Int,
    val widthDp: Int,
    val heightDp: Int,
    val densityDpi: Int,
    val mode: DisplayMode,
    val coverDisplayId: Int? = null,
    val isCoverDisplayActive: Boolean = false,
    val externalDisplayId: Int? = null,
    val externalDisplayName: String? = null,
    val externalResolutionText: String = "1920×1080",
    val availableDisplays: List<DisplayTargetInfo> = emptyList()
) {
    val isCompactCover: Boolean get() = mode == DisplayMode.FLEX_COVER
    // Chỉ true khi THỰC SỰ cắm màn hình rời / TV DeX đang bật
    val hasExternalDexDisplay: Boolean get() = externalDisplayId != null
    val hasCoverDisplay: Boolean get() = coverDisplayId != null

    companion object {
        @Suppress("DEPRECATION")
        fun isBuiltInCoverDisplay(disp: Display): Boolean {
            if (disp.displayId == Display.DEFAULT_DISPLAY) return false
            val metrics = DisplayMetrics()
            runCatching { disp.getRealMetrics(metrics) }
            val wPx = metrics.widthPixels
            val hPx = metrics.heightPixels
            val minPx = minOf(wPx, hPx)
            val maxPx = maxOf(wPx, hPx)
            val ratio = if (minPx > 0) maxPx.toFloat() / minPx.toFloat() else 1f
            val nameLower = disp.name.lowercase()
            val isPresentationFlag = (disp.flags and Display.FLAG_PRESENTATION) != 0

            // Nếu là HDMI / TV / Miracast có độ phân giải lớn (> 960px) hoặc có tên HDMI/TV/Virtual/Wifi -> KHÔNG phải Flex Window!
            val looksExternalName = nameLower.contains("hdmi") ||
                nameLower.contains("external") ||
                nameLower.contains("tv") ||
                nameLower.contains("dell") ||
                nameLower.contains("lg") ||
                nameLower.contains("sony") ||
                nameLower.contains("monitor") ||
                nameLower.contains("wifi") ||
                nameLower.contains("miracast") ||
                nameLower.contains("smart") ||
                nameLower.contains("virtual") ||
                nameLower.contains("overlay")
            if (looksExternalName) return false

            // Flex Window Z Flip 5 có kích thước ~720x748 (ratio ~1.04) hoặc tên chứa cover/sub/built-in với cạnh max <= 960px
            val looksSquareCover = maxPx in 360..960 && ratio <= 1.28f && !isPresentationFlag
            val looksCoverName = (nameLower.contains("cover") || nameLower.contains("sub") || nameLower.contains("built-in")) &&
                maxPx <= 980 && !isPresentationFlag
            return looksSquareCover || looksCoverName
        }

        @Suppress("DEPRECATION")
        fun from(context: Context, config: Configuration): DisplayProfile {
            val currentDisplayId = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display?.displayId else null
            }.getOrNull() ?: Display.DEFAULT_DISPLAY
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val allDisplays = dm.displays

            val presentationIds = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
                .map { it.displayId }
                .toSet()

            var detectedCoverId: Int? = null
            var detectedCoverOn = false
            var detectedExternalId: Int? = null
            var detectedExternalName: String? = null
            var detectedExternalRes = "1920×1080"

            val targets = allDisplays.map { disp ->
                val metrics = DisplayMetrics()
                runCatching { disp.getRealMetrics(metrics) }
                val wPx = metrics.widthPixels
                val hPx = metrics.heightPixels
                val isActiveOn = disp.state != Display.STATE_OFF
                val isBuiltInCover = isBuiltInCoverDisplay(disp)
                val isPresentation = (disp.flags and Display.FLAG_PRESENTATION) != 0 || disp.displayId in presentationIds

                // Màn hình rời DeX / Phản chiếu TV THỰC: khác DEFAULT_DISPLAY, KHÔNG phải Flex Window tích hợp, đang bật
                val isRealExternal = disp.displayId != Display.DEFAULT_DISPLAY &&
                    !isBuiltInCover &&
                    isActiveOn &&
                    (isPresentation || maxOf(wPx, hPx) >= 480)

                if (isBuiltInCover && detectedCoverId == null) {
                    detectedCoverId = disp.displayId
                    detectedCoverOn = isActiveOn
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
                    isBuiltInCover -> if (isActiveOn) "Màn ngoài Flex (${wPx}×${hPx})" else "Màn ngoài Flex (đang tắt)"
                    else -> "${disp.name.ifBlank { "Màn rời DeX #${disp.displayId}" }} (${wPx}×${hPx})"
                }

                DisplayTargetInfo(
                    displayId = disp.displayId,
                    label = friendlyName,
                    widthPx = wPx,
                    heightPx = hPx,
                    isCover = isBuiltInCover,
                    isExternal = isRealExternal,
                    isActiveOn = isActiveOn
                )
            }

            val w = config.screenWidthDp
            val h = config.screenHeightDp
            val maxSide = maxOf(w, h)
            val minSide = minOf(w, h)
            val aspectRatio = if (minSide > 0) maxSide.toFloat() / minSide.toFloat() else 1f

            val mode = when {
                currentDisplayId != Display.DEFAULT_DISPLAY && currentDisplayId == detectedExternalId -> DisplayMode.EXTERNAL_DEX
                (currentDisplayId != Display.DEFAULT_DISPLAY && currentDisplayId == detectedCoverId) ||
                    (maxSide <= 460 && aspectRatio <= 1.38f) -> DisplayMode.FLEX_COVER
                else -> DisplayMode.MAIN_FOLDABLE
            }

            if (mode == DisplayMode.FLEX_COVER) {
                if (detectedCoverId == null) detectedCoverId = currentDisplayId
                detectedCoverOn = true
            }

            return DisplayProfile(
                displayId = currentDisplayId,
                widthDp = w,
                heightDp = h,
                densityDpi = config.densityDpi,
                mode = mode,
                coverDisplayId = detectedCoverId,
                isCoverDisplayActive = detectedCoverOn,
                externalDisplayId = detectedExternalId,
                externalDisplayName = detectedExternalName,
                externalResolutionText = detectedExternalRes,
                availableDisplays = targets
            )
        }
    }
}
