package com.flipafk.hub.model

import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import androidx.compose.runtime.Immutable
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol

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
    val coverTargetInfo: DisplayTargetInfo? get() = availableDisplays.firstOrNull { it.isCover }
    val isCoverGeometryCorrupted: Boolean
        get() {
            val c = coverTargetInfo ?: return false
            val minPx = minOf(c.widthPx, c.heightPx)
            val maxPx = maxOf(c.widthPx, c.heightPx)
            if (minPx <= 0 || maxPx <= 0) return false
            // Khi màn ngoài đang tắt (máy đang mở màn trong), One UI đôi khi trả kích thước màn trong (1080×2640) -> không báo lỗi giả!
            if (!c.isActiveOn && minPx >= 960 && maxPx >= 1800) return false
            val ratio = maxPx.toFloat() / minPx.toFloat()
            return maxPx > 920 || ratio > 1.35f
        }

    companion object {
        /** Các giá trị của `Display.getType()`; 0 là không rõ. */
        const val TYPE_INTERNAL = 1
        const val TYPE_EXTERNAL = 2
        const val TYPE_WIFI = 3
        const val TYPE_OVERLAY = 4
        const val TYPE_VIRTUAL = 5

        /** Loại màn theo Android; `null` khi One UI không cho đọc, lúc đó mới đoán theo tên và kích thước. */
        fun physicalType(display: Display): Int? = runCatching {
            Display::class.java.getMethod("getType").invoke(display) as? Int
        }.getOrNull()?.takeIf { it > 0 }

        @Suppress("DEPRECATION")
        fun isBuiltInPhoneDisplayName(name: String): Boolean {
            val lower = name.lowercase()
            return lower.contains("tích hợp") ||
                lower.contains("tich hop") ||
                lower.contains("built-in") ||
                lower.contains("builtin") ||
                lower.contains("internal") ||
                lower.contains("cover") ||
                lower.contains("sub") ||
                lower.contains("màn hình chính") ||
                lower.contains("main screen") ||
                lower.contains("fold")
        }

        @Suppress("DEPRECATION")
        fun isBuiltInCoverDisplay(disp: Display): Boolean {
            if (disp.displayId == Display.DEFAULT_DISPLAY) return false
            // Android biết chắc màn nối cáp, TV không dây và màn ảo nên không cần đoán theo tên hay kích thước.
            val type = physicalType(disp)
            if (type != null && type > TYPE_INTERNAL) return false
            val metrics = DisplayMetrics()
            runCatching { disp.getRealMetrics(metrics) }
            val wPx = metrics.widthPixels
            val hPx = metrics.heightPixels
            val minPx = minOf(wPx, hPx)
            val maxPx = maxOf(wPx, hPx)
            val ratio = if (minPx > 0) maxPx.toFloat() / minPx.toFloat() else 1f
            val nameLower = disp.name.lowercase()
            val isPresentationFlag = (disp.flags and Display.FLAG_PRESENTATION) != 0

            val looksExternalName = nameLower.contains("hdmi") ||
                nameLower.contains("displayport") ||
                nameLower.contains("external") ||
                nameLower.contains("tv") ||
                nameLower.contains("dell") ||
                nameLower.contains("lg") ||
                nameLower.contains("sony") ||
                nameLower.contains("monitor") ||
                nameLower.contains("wifi") ||
                nameLower.contains("wfd") ||
                nameLower.contains("miracast") ||
                nameLower.contains("smart") ||
                nameLower.contains("cast") ||
                nameLower.contains("virtual") ||
                nameLower.contains("overlay")
            if (looksExternalName) return false

            // Flex Window Z Flip 5: Display #1 mặc định là màn phụ tích hợp (kể cả nếu từng bị wm size 720x1280!)
            val looksSquareCover = maxPx in 360..960 && ratio <= 1.32f
            val looksCoverName = isBuiltInPhoneDisplayName(disp.name) && (maxPx <= 1400 || disp.displayId == 1)
            val isPrimarySubDisplay = disp.displayId == 1 && !looksExternalName && minPx in 360..900
            return looksSquareCover || looksCoverName || isPrimarySubDisplay
        }

        @Suppress("DEPRECATION")
        fun isRealExternalDisplay(disp: Display, presentationIds: Set<Int>): Boolean {
            if (disp.displayId == Display.DEFAULT_DISPLAY) return false
            when (physicalType(disp)) {
                TYPE_INTERNAL -> return false
                // Tên TV do hãng hoặc người dùng đặt nên có thể chứa bất kỳ chữ nào; màn vừa nối có thể chưa báo "đang bật".
                TYPE_EXTERNAL, TYPE_WIFI -> return disp.state != Display.STATE_OFF
            }
            if (disp.state != Display.STATE_ON) return false
            // Z Flip 5: Display #1 là màn hình ngoài Flex tích hợp -> TUYỆT ĐỐI không nhận nhầm làm màn rời DeX!
            if (disp.displayId == 1) return false
            if (isBuiltInCoverDisplay(disp)) return false
            // TUYỆT ĐỐI KHÔNG nhận nhầm "Màn hình tích hợp" / "Built-in Screen" (màn trong/ngoài của Z Flip 5) làm màn hình rời DeX!
            if (isBuiltInPhoneDisplayName(disp.name)) return false

            val nameLower = disp.name.lowercase()
            // Loại trừ chính Trusted VirtualDisplay của Pixdesk One UI (DexB Engine) & màn hình ảo nội bộ hệ thống
            if (disp.name == ShellDesktopProtocol.VIRTUAL_DISPLAY_NAME) return false
            val isSystemVirtualNoise = nameLower.contains("recorder") ||
                nameLower.contains("screenshot") ||
                nameLower.contains("smartcapture") ||
                nameLower.contains("overlay") ||
                nameLower.contains("scrcpy") ||
                nameLower.contains("bixby") ||
                nameLower.contains("accessibility")
            if (isSystemVirtualNoise) return false

            val isPresentation = (disp.flags and Display.FLAG_PRESENTATION) != 0 || disp.displayId in presentationIds
            val looksExternalName = nameLower.contains("hdmi") ||
                nameLower.contains("displayport") ||
                nameLower.contains("external") ||
                nameLower.contains("tv") ||
                nameLower.contains("bravia") ||
                nameLower.contains("tcl") ||
                nameLower.contains("hisense") ||
                nameLower.contains("dell") ||
                nameLower.contains("monitor") ||
                nameLower.contains("wfd") ||
                nameLower.contains("miracast") ||
                nameLower.contains("smart view") ||
                nameLower.contains("smartview") ||
                nameLower.contains("chromecast") ||
                nameLower.contains("wireless display")

            return isPresentation || looksExternalName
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
                val isActiveOn = disp.state == Display.STATE_ON
                val isBuiltInCover = isBuiltInCoverDisplay(disp)

                // Màn hình rời DeX / Phản chiếu TV THỰC: loại trừ 100% "Màn hình tích hợp" / Flex Window!
                val isRealExternal = isRealExternalDisplay(disp, presentationIds)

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
                    isBuiltInPhoneDisplayName(disp.name) -> "Màn hình tích hợp (${wPx}×${hPx})"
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
                    (maxSide <= 500 && aspectRatio <= 1.42f) -> DisplayMode.FLEX_COVER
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
