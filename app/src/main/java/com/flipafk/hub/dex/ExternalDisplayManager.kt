package com.flipafk.hub.dex

import com.flipafk.hub.fold.DisplayChangeFilter
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.DisplayProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ExternalConnectionKind(val labelVi: String) {
    NONE("Chưa kết nối"),
    WIRED_EXTENDED("Cáp HDMI / USB-C"),
    WIRELESS_EXTENDED("Không dây (Mở rộng)"),
    WIRELESS_MIRROR_DISPLAY_0("Phản chiếu Tivi (Mirror)")
}

enum class DexAspectPreset(val id: String, val labelVi: String, val ratioW: Int, val ratioH: Int) {
    AUTO("auto", "Tự động", 0, 0),
    RATIO_16_9("16_9", "16:9 TV", 16, 9),
    RATIO_16_10("16_10", "16:10", 16, 10),
    RATIO_21_9("21_9", "21:9 Ultra", 21, 9),
    RATIO_4_3("4_3", "4:3 Chiếu", 4, 3);

    companion object {
        fun fromId(id: String?): DexAspectPreset = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class DexResolutionOption(val id: String, val labelVi: String, val baseShortPx: Int) {
    AUTO("auto", "Auto", 0),
    RES_4K("4k", "4K", 2160),
    RES_2K("2k", "2K", 1440),
    RES_1080P("1080p", "1080p", 1080),
    RES_720P("720p", "720p", 720);

    companion object {
        fun fromId(id: String?): DexResolutionOption = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

data class PerDisplayDexProfile(
    val displayKey: String = "default",
    val aspectPreset: DexAspectPreset = DexAspectPreset.AUTO,
    val resolutionOption: DexResolutionOption = DexResolutionOption.AUTO,
    val customDpi: Int = 0,          // 0 = Auto-DPI thông minh
    val overscanPercent: Int = 0     // 0..8% bù tràn viền Tivi
)

data class ExternalDisplayTelemetry(
    val displayId: Int = Display.INVALID_DISPLAY,
    val displayName: String = "",
    val connectionKind: ExternalConnectionKind = ExternalConnectionKind.NONE,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val physicalWidthPx: Int = 0,
    val physicalHeightPx: Int = 0,
    val densityDpi: Int = 160,
    val recommendedAutoDpi: Int = 180,
    val refreshRateHz: Int = 60,
    val rotation: Int = Surface.ROTATION_0,
    val isTv: Boolean = false,
    val aspectRatioLabel: String = "16:9"
) {
    val isConnected: Boolean get() = connectionKind != ExternalConnectionKind.NONE && widthPx > 0 && heightPx > 0
    val isPortrait: Boolean get() = heightPx > widthPx && widthPx > 0
    val shortName: String
        get() = displayName.trim().ifBlank {
            if (isTv) "TV" else "Màn rời #$displayId"
        }.take(18)

    /** Chuỗi trạng thái chuẩn hiển thị trên điện thoại: VD `DeX • DELL E2314H • 1920×1080 (16:9) • 60Hz` */
    fun statusBadgeText(): String {
        if (!isConnected) return "DeX • Chưa kết nối màn hình rời"
        return "DeX • $shortName • ${widthPx}×${heightPx} ($aspectRatioLabel) • ${refreshRateHz}Hz"
    }
}

data class WindowBoundsPx(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)
}

data class DisplayWatchdogState(
    val active: Boolean = false,
    val targetDisplayId: Int = Display.INVALID_DISPLAY,
    val secondsRemaining: Int = 0,
    val summaryText: String = ""
)

data class ExternalDisplaySnapshot(
    val activeDisplay: ExternalDisplayTelemetry = ExternalDisplayTelemetry(),
    val profile: PerDisplayDexProfile = PerDisplayDexProfile(),
    val watchdog: DisplayWatchdogState = DisplayWatchdogState(),
    val mirrorModeDisplay0Active: Boolean = false
)

/**
 * Bộ quản lý màn hình ngoài hợp nhất V1.2.0 (`ExternalDisplayManager`):
 * - Hỗ trợ mọi loại màn hình có dây (USB-C/HDMI/DP/VGA) & không dây (Smart View/Miracast/Cast/Virtual).
 * - Đọc chính xác `Display.Mode` (`physicalWidth`, `physicalHeight`, `refreshRate`), `rotation`, tự tính `Auto-DPI`.
 * - Lưu cấu hình riêng theo từng tên màn hình/Tivi (`SharedPreferences`: Tỉ lệ, Độ phân giải, DPI, Lề Overscan 0–8%).
 * - Tính toán `launchBounds` responsive cho cả 4 chế độ (tự chuyển `Trái/Phải` → `Trên/Dưới` khi xoay dọc `9:16`).
 * - Ánh xạ 1:1 tọa độ chuột Touchpad không hardcode `1920`/`1080`.
 * - Cơ chế bảo vệ bắt buộc Auto-Revert Watchdog 15 giây (cả Coroutine lẫn shell độc lập) + tự reset khi rút cáp/tắt app.
 */
object ExternalDisplayManager {

    private const val PREFS_NAME = "pixdesk_external_display_profiles"
    private const val WATCHDOG_SECONDS = 15

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val ioScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    private val _state = MutableStateFlow(ExternalDisplaySnapshot())
    val state: StateFlow<ExternalDisplaySnapshot> = _state.asStateFlow()

    @Volatile private var started = false
    @Volatile private var appCtx: Context? = null
    private var displayManager: DisplayManager? = null
    private var watchdogJob: Job? = null
    @Volatile private var activeShellTokenPath: String? = null
    @Volatile private var overriddenDisplayId: Int? = null
    @Volatile private var mirrorDisplay0Enabled: Boolean = false

    private val displayChanges = DisplayChangeFilter()

    private val displayListener: DisplayManager.DisplayListener by lazy {
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = refreshNow("added_$displayId")
            override fun onDisplayChanged(displayId: Int) {
                if (displayChanges.changed(displayManager, displayId)) refreshNow("changed_$displayId")
            }
            override fun onDisplayRemoved(displayId: Int) {
                displayChanges.forget(displayId)
                if (overriddenDisplayId == displayId) {
                    revertGeometryImmediately("display_removed_$displayId")
                }
                refreshNow("removed_$displayId")
            }
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        if (started) {
            refreshNow("restart")
            return
        }
        started = true
        displayManager = runCatching { ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager }.getOrNull()
        runCatching { displayManager?.registerDisplayListener(displayListener, mainHandler) }
        refreshNow("init")
    }

    fun stop() {
        revertGeometryImmediately("manager_stop")
        if (started) {
            runCatching { displayManager?.unregisterDisplayListener(displayListener) }
            started = false
        }
    }

    fun setMirrorDisplay0Active(active: Boolean) {
        mirrorDisplay0Enabled = active
        if (!active && overriddenDisplayId == Display.DEFAULT_DISPLAY) {
            revertGeometryImmediately("mirror_off")
        }
        refreshNow("mirror_$active")
    }

    @Suppress("DEPRECATION")
    fun refreshNow(reason: String = "manual") {
        val ctx = appCtx ?: return
        val dm = displayManager ?: return
        val displays = runCatching { dm.displays }.getOrNull() ?: return

        val presIds = runCatching {
            dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON }
                .map { it.displayId }
                .toSet()
        }.getOrDefault(emptySet())

        val extDisp = displays.firstOrNull { DisplayProfile.isRealExternalDisplay(it, presIds) }
        if (extDisp != null) {
            val telemetry = inspectDisplayTelemetry(extDisp, forcedKind = null)
            val profile = loadProfileForDisplay(ctx, telemetry.displayName)
            _state.value = _state.value.copy(
                activeDisplay = telemetry,
                profile = profile,
                mirrorModeDisplay0Active = false
            )
            return
        }

        // Nếu vừa rút cáp/ngắt Tivi mà trước đó có override wm size/density -> tự khôi phục ngay lập tức!
        val prevOverride = overriddenDisplayId
        if (prevOverride != null && prevOverride != Display.DEFAULT_DISPLAY) {
            revertGeometryImmediately("disconnected_$reason")
        }

        if (mirrorDisplay0Enabled) {
            val defDisp = dm.getDisplay(Display.DEFAULT_DISPLAY)
            if (defDisp != null) {
                val telemetry = inspectDisplayTelemetry(defDisp, forcedKind = ExternalConnectionKind.WIRELESS_MIRROR_DISPLAY_0)
                val profile = loadProfileForDisplay(ctx, "Mirror_TV_Display0")
                _state.value = _state.value.copy(
                    activeDisplay = telemetry,
                    profile = profile,
                    mirrorModeDisplay0Active = true
                )
                return
            }
        }

        _state.value = _state.value.copy(
            activeDisplay = ExternalDisplayTelemetry(),
            mirrorModeDisplay0Active = false
        )
    }

    @Suppress("DEPRECATION")
    fun inspectDisplayTelemetry(
        disp: Display,
        forcedKind: ExternalConnectionKind? = null
    ): ExternalDisplayTelemetry {
        val dm = DisplayMetrics()
        runCatching { disp.getRealMetrics(dm) }
        val mode = runCatching { disp.mode }.getOrNull()
        val physW = mode?.physicalWidth?.takeIf { it > 0 } ?: dm.widthPixels.coerceAtLeast(1)
        val physH = mode?.physicalHeight?.takeIf { it > 0 } ?: dm.heightPixels.coerceAtLeast(1)
        val curW = dm.widthPixels.takeIf { it > 0 } ?: physW
        val curH = dm.heightPixels.takeIf { it > 0 } ?: physH
        val refreshHz = (mode?.refreshRate ?: disp.refreshRate).roundToInt().coerceIn(24, 240)
        val rot = runCatching { disp.rotation }.getOrDefault(Surface.ROTATION_0)
        val name = disp.name.orEmpty()
        val isWireless = CoverAppLauncher.isWirelessOrMirrorDisplay(disp)
        val kind = forcedKind ?: when {
            disp.displayId == Display.DEFAULT_DISPLAY -> ExternalConnectionKind.WIRELESS_MIRROR_DISPLAY_0
            isWireless -> ExternalConnectionKind.WIRELESS_EXTENDED
            else -> ExternalConnectionKind.WIRED_EXTENDED
        }
        val isTv = looksLikeTvDisplay(name, curW, curH, isWireless)
        val autoDpi = computeSmartAutoDpi(curW, curH, isTv)
        val aspectLabel = classifyAspectRatioLabel(curW, curH)

        return ExternalDisplayTelemetry(
            displayId = disp.displayId,
            displayName = name,
            connectionKind = kind,
            widthPx = curW,
            heightPx = curH,
            physicalWidthPx = physW,
            physicalHeightPx = physH,
            densityDpi = dm.densityDpi.takeIf { it > 0 } ?: autoDpi,
            recommendedAutoDpi = autoDpi,
            refreshRateHz = refreshHz,
            rotation = rot,
            isTv = isTv,
            aspectRatioLabel = aspectLabel
        )
    }

    // =========================================================================
    // HÀM THUẦN TOÁN HỌC (PURE FUNCTIONS — DỄ UNIT TEST VỚI MỌI MÀN HÌNH!)
    // =========================================================================

    fun looksLikeTvDisplay(name: String, widthPx: Int, heightPx: Int, isWireless: Boolean): Boolean {
        val lower = name.lowercase()
        if (lower.contains("tv") || lower.contains("bravia") || lower.contains("smart view") ||
            lower.contains("smartview") || lower.contains("miracast") || lower.contains("chromecast") ||
            lower.contains("tcl") || lower.contains("hisense") || lower.contains("samsung") ||
            lower.contains("webos") || lower.contains("tizen") || lower.contains("android tv")
        ) {
            return true
        }
        if (isWireless) return true
        // Màn 4K 16:9 thường cần chữ rõ hơn một chút nếu là TV
        return false
    }

    /**
     * Tự tính DPI thông minh (Auto-DPI) theo độ phân giải thực & loại màn hình:
     * - HD 720p: 150 dpi (TV: 160 dpi)
     * - FHD 1080p: 180 dpi (TV: 213 dpi — chuẩn tvdpi Android đọc rõ từ xa)
     * - 2K 1440p: 240 dpi (TV: 260 dpi)
     * - 4K 2160p: 320 dpi (TV: 360 dpi)
     */
    fun computeSmartAutoDpi(widthPx: Int, heightPx: Int, isTv: Boolean): Int {
        val shortSide = minOf(widthPx, heightPx).coerceAtLeast(1)
        return when {
            shortSide <= 760 -> if (isTv) 160 else 150
            shortSide <= 1150 -> if (isTv) 213 else 180
            shortSide <= 1600 -> if (isTv) 260 else 240
            else -> if (isTv) 360 else 320
        }
    }

    /** Nhận diện nhãn tỉ lệ khung hình chuẩn: `16:9`, `16:10`, `21:9`, `32:9`, `4:3`, `9:16`... */
    fun classifyAspectRatioLabel(widthPx: Int, heightPx: Int): String {
        if (widthPx <= 0 || heightPx <= 0) return "16:9"
        val isPortrait = heightPx > widthPx
        val longSide = maxOf(widthPx, heightPx).toFloat()
        val shortSide = minOf(widthPx, heightPx).toFloat()
        val r = longSide / shortSide
        val base = when {
            abs(r - 32f / 9f) <= 0.25f -> "32:9"
            abs(r - 21f / 9f) <= 0.18f -> "21:9"
            abs(r - 16f / 9f) <= 0.08f -> "16:9"
            abs(r - 16f / 10f) <= 0.07f -> "16:10"
            abs(r - 4f / 3f) <= 0.08f -> "4:3"
            abs(r - 1f) <= 0.08f -> "1:1"
            else -> "${(r * 10f).roundToInt() / 10f}:1"
        }
        return if (isPortrait) {
            when (base) {
                "16:9" -> "9:16"
                "16:10" -> "10:16"
                "21:9" -> "9:21"
                "4:3" -> "3:4"
                else -> "Dọc"
            }
        } else {
            base
        }
    }

    /** Tính độ phân giải đích (W×H) khi người dùng chọn Tỉ lệ + Độ phân giải đích (khớp 16:9 / 16:10 / 21:9 / 4:3). */
    fun resolveTargetSizePx(
        baseWidthPx: Int,
        baseHeightPx: Int,
        aspectPreset: DexAspectPreset,
        resolutionOption: DexResolutionOption
    ): Pair<Int, Int> {
        val portrait = baseHeightPx > baseWidthPx
        val shortPx = if (resolutionOption != DexResolutionOption.AUTO) {
            resolutionOption.baseShortPx
        } else {
            minOf(baseWidthPx, baseHeightPx).coerceAtLeast(720)
        }
        val longPx = if (aspectPreset != DexAspectPreset.AUTO && aspectPreset.ratioH > 0) {
            ((shortPx.toFloat() * aspectPreset.ratioW) / aspectPreset.ratioH).roundToInt()
        } else if (resolutionOption != DexResolutionOption.AUTO) {
            val baseRatio = maxOf(baseWidthPx, baseHeightPx).toFloat() / minOf(baseWidthPx, baseHeightPx).coerceAtLeast(1).toFloat()
            (shortPx * baseRatio).roundToInt()
        } else {
            maxOf(baseWidthPx, baseHeightPx).coerceAtLeast(1280)
        }
        // Làm tròn chẵn chia hết cho 2 (bắt buộc với SurfaceFlinger / HDMI!)
        val evenLong = (longPx / 2) * 2
        val evenShort = (shortPx / 2) * 2
        return if (portrait) (evenShort to evenLong) else (evenLong to evenShort)
    }

    /** Tính vùng lề an toàn TV Overscan (`0%..8%`) cho màn hình có kích thước `widthPx × heightPx`. */
    fun computeOverscanInsetsPx(widthPx: Int, heightPx: Int, overscanPercent: Int): Pair<Int, Int> {
        val pct = overscanPercent.coerceIn(0, 8)
        if (pct == 0 || widthPx <= 0 || heightPx <= 0) return 0 to 0
        val padX = ((widthPx * pct) / 200f).roundToInt()
        val padY = ((heightPx * pct) / 200f).roundToInt()
        return padX to padY
    }

    /**
     * Tính `launchBounds` chuẩn cho cả 4 chế độ cửa sổ (`Toàn màn`, `Cửa sổ`, `Trái/Trên`, `Phải/Dưới`):
     * - KHÔNG hardcode `1920`/`1080`!
     * - Trừ chính xác lề TV Overscan (4 cạnh) và chiều cao thanh Taskbar ở đáy!
     * - Khi màn hình xoay dọc (`heightPx > widthPx`, VD `9:16` `1080×1920`), `LEFT_HALF`/`RIGHT_HALF`
     *   tự động chia đôi theo chiều dọc (`Trên` / `Dưới`) hợp lý!
     */
    fun computeResponsiveBoundsPx(
        widthPx: Int,
        heightPx: Int,
        taskbarHeightPx: Int,
        overscanPercent: Int,
        placement: DexWindowPlacement
    ): WindowBoundsPx {
        val safeW = widthPx.coerceAtLeast(320)
        val safeH = heightPx.coerceAtLeast(320)
        val (padX, padY) = computeOverscanInsetsPx(safeW, safeH, overscanPercent)
        val safeLeft = padX
        val safeTop = padY
        val safeRight = (safeW - padX).coerceAtLeast(safeLeft + 240)
        val safeBottom = (safeH - padY - taskbarHeightPx.coerceAtLeast(0)).coerceAtLeast(safeTop + 240)
        val usableW = safeRight - safeLeft
        val usableH = safeBottom - safeTop
        val isPortrait = safeH > safeW

        return when (placement) {
            DexWindowPlacement.FULLSCREEN -> WindowBoundsPx(safeLeft, safeTop, safeRight, safeBottom)
            DexWindowPlacement.FLOATING -> {
                if (isPortrait) {
                    val marginX = (usableW * 0.05f).roundToInt()
                    val marginY = (usableH * 0.14f).roundToInt()
                    WindowBoundsPx(safeLeft + marginX, safeTop + marginY, safeRight - marginX, safeBottom - marginY)
                } else {
                    val marginX = (usableW * 0.12f).roundToInt()
                    val marginY = (usableH * 0.06f).roundToInt()
                    WindowBoundsPx(safeLeft + marginX, safeTop + marginY, safeRight - marginX, safeBottom - marginY)
                }
            }
            DexWindowPlacement.LEFT_HALF -> {
                if (isPortrait) {
                    val midY = safeTop + (usableH / 2)
                    WindowBoundsPx(safeLeft, safeTop, safeRight, midY)
                } else {
                    val midX = safeLeft + (usableW / 2)
                    WindowBoundsPx(safeLeft, safeTop, midX, safeBottom)
                }
            }
            DexWindowPlacement.RIGHT_HALF -> {
                if (isPortrait) {
                    val midY = safeTop + (usableH / 2)
                    WindowBoundsPx(safeLeft, midY, safeRight, safeBottom)
                } else {
                    val midX = safeLeft + (usableW / 2)
                    WindowBoundsPx(midX, safeTop, safeRight, safeBottom)
                }
            }
        }
    }

    fun computeResponsiveLaunchBounds(
        widthPx: Int,
        heightPx: Int,
        taskbarHeightPx: Int,
        overscanPercent: Int,
        placement: DexWindowPlacement
    ): Rect = computeResponsiveBoundsPx(widthPx, heightPx, taskbarHeightPx, overscanPercent, placement).toAndroidRect()

    /** Ánh xạ tọa độ chuột chuẩn hóa `[0f..1f]` sang pixel thực của màn hình đích (chạm trọn 4 góc). */
    fun mapNormalizedToDisplayPx(
        xNorm: Float,
        yNorm: Float,
        widthPx: Int,
        heightPx: Int
    ): Pair<Float, Float> {
        val w = widthPx.coerceAtLeast(1)
        val h = heightPx.coerceAtLeast(1)
        val x = (xNorm.coerceIn(0f, 1f) * (w - 1)).coerceIn(0f, (w - 1).toFloat())
        val y = (yNorm.coerceIn(0f, 1f) * (h - 1)).coerceIn(0f, (h - 1).toFloat())
        return x to y
    }

    fun mapNormalizedToActiveDisplayPx(xNorm: Float, yNorm: Float): Pair<Float, Float> {
        val t = _state.value.activeDisplay
        val w = t.widthPx.takeIf { it > 0 } ?: 1920
        val h = t.heightPx.takeIf { it > 0 } ?: 1080
        return mapNormalizedToDisplayPx(xNorm, yNorm, w, h)
    }

    // =========================================================================
    // LƯU CẤU HÌNH RIÊNG THEO TÊN MÀN HÌNH / TIVI (SharedPreferences)
    // =========================================================================

    private fun normalizeKey(displayName: String): String {
        val clean = displayName.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        return clean.ifBlank { "default_external" }.take(40)
    }

    fun loadProfileForDisplay(context: Context, displayName: String): PerDisplayDexProfile {
        val key = normalizeKey(displayName)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return PerDisplayDexProfile(
            displayKey = key,
            aspectPreset = DexAspectPreset.fromId(prefs.getString("${key}_aspect", null)),
            resolutionOption = DexResolutionOption.fromId(prefs.getString("${key}_res", null)),
            customDpi = prefs.getInt("${key}_dpi", 0).coerceIn(0, 440),
            overscanPercent = prefs.getInt("${key}_overscan", 0).coerceIn(0, 8)
        )
    }

    fun saveProfileForActiveDisplay(
        context: Context,
        update: (PerDisplayDexProfile) -> PerDisplayDexProfile
    ): PerDisplayDexProfile {
        val cur = _state.value
        val key = normalizeKey(cur.activeDisplay.displayName.ifBlank { cur.profile.displayKey })
        val next = update(cur.profile.copy(displayKey = key)).copy(
            displayKey = key,
            customDpi = update(cur.profile).customDpi.coerceIn(0, 440),
            overscanPercent = update(cur.profile).overscanPercent.coerceIn(0, 8)
        )
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("${key}_aspect", next.aspectPreset.id)
            .putString("${key}_res", next.resolutionOption.id)
            .putInt("${key}_dpi", next.customDpi)
            .putInt("${key}_overscan", next.overscanPercent)
            .apply()
        _state.value = cur.copy(profile = next)
        return next
    }

    // =========================================================================
    // ÁP DỤNG `wm size / wm density` KÈM AUTO-REVERT WATCHDOG 15 GIÂY BẮT BUỘC!
    // =========================================================================

    fun applyProfileWithWatchdogAsync(
        context: Context,
        profile: PerDisplayDexProfile,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val snap = _state.value
        val disp = snap.activeDisplay
        if (!disp.isConnected || disp.displayId == Display.INVALID_DISPLAY) {
            mainHandler.post { onResult(false, "Chưa có màn hình ngoài hoặc Tivi đang kết nối.") }
            return
        }
        if (!WirelessAdbEngine.isConnected()) {
            mainHandler.post {
                onResult(false, "Hãy bật Gỡ lỗi Wi-Fi (ADB) để áp độ phân giải / DPI tự khớp tỉ lệ (kèm tự hoàn tác 15s).")
            }
            return
        }

        val targetDispId = disp.displayId
        val (targetW, targetH) = resolveTargetSizePx(
            baseWidthPx = disp.physicalWidthPx.takeIf { it > 0 } ?: disp.widthPx,
            baseHeightPx = disp.physicalHeightPx.takeIf { it > 0 } ?: disp.heightPx,
            aspectPreset = profile.aspectPreset,
            resolutionOption = profile.resolutionOption
        )
        val targetDpi = if (profile.customDpi in 120..440) {
            profile.customDpi
        } else {
            computeSmartAutoDpi(targetW, targetH, disp.isTv)
        }
        val useAutoNative = profile.aspectPreset == DexAspectPreset.AUTO &&
            profile.resolutionOption == DexResolutionOption.AUTO &&
            profile.customDpi == 0

        ioScope.launch {
            if (useAutoNative) {
                revertGeometryImmediately("apply_auto_native")
                mainHandler.post {
                    refreshNow("applied_auto")
                    onResult(true, "Đã khôi phục độ phân giải & DPI gốc của màn hình (${disp.physicalWidthPx}×${disp.physicalHeightPx}).")
                }
                return@launch
            }

            val tokenPath = "/data/local/tmp/pixdesk_dex_keep_${System.currentTimeMillis()}"
            activeShellTokenPath = tokenPath
            overriddenDisplayId = targetDispId
            val dispFlag = "-d $targetDispId"

            val applyCmd = buildString {
                append("rm -f $tokenPath; ")
                append("wm size ${targetW}x${targetH} $dispFlag; ")
                append("wm density $targetDpi $dispFlag; ")
                // Watchdog độc lập ở tầng shell: nếu sau 16 giây app crash hoặc người dùng chưa bấm "Giữ cấu hình" -> tự reset sạch!
                append("sh -c 'sleep ${WATCHDOG_SECONDS + 1}; if [ ! -f $tokenPath ]; then wm size reset $dispFlag; wm density reset $dispFlag; fi; rm -f $tokenPath' >/dev/null 2>&1 &")
            }
            val ok = WirelessAdbEngine.execShellOk(applyCmd)
            if (!ok) {
                overriddenDisplayId = null
                activeShellTokenPath = null
                mainHandler.post { onResult(false, "Không áp được wm size/density lên Display #$targetDispId.") }
                return@launch
            }

            val summary = "${targetW}×${targetH} · ${targetDpi} dpi"
            startCountdownWatchdog(targetDispId, summary)
            mainHandler.postDelayed({ refreshNow("after_wm_apply") }, 350L)
            mainHandler.post {
                onResult(true, "Đã áp $summary (tự hoàn tác sau ${WATCHDOG_SECONDS}s nếu chưa bấm Giữ cấu hình!)")
            }
        }
    }

    private fun startCountdownWatchdog(targetDisplayId: Int, summaryText: String) {
        watchdogJob?.cancel()
        watchdogJob = ioScope.launch {
            for (sec in WATCHDOG_SECONDS downTo 1) {
                _state.value = _state.value.copy(
                    watchdog = DisplayWatchdogState(
                        active = true,
                        targetDisplayId = targetDisplayId,
                        secondsRemaining = sec,
                        summaryText = summaryText
                    )
                )
                delay(1_000L)
            }
            revertGeometryImmediately("watchdog_timeout")
        }
    }

    fun confirmKeepGeometry() {
        watchdogJob?.cancel()
        watchdogJob = null
        val token = activeShellTokenPath
        if (!token.isNullOrBlank() && WirelessAdbEngine.isConnected()) {
            ioScope.launch { WirelessAdbEngine.execShell("touch $token") }
        }
        _state.value = _state.value.copy(watchdog = DisplayWatchdogState())
    }

    fun revertGeometryImmediately(reason: String = "manual_revert") {
        watchdogJob?.cancel()
        watchdogJob = null
        val dispId = overriddenDisplayId
        val token = activeShellTokenPath
        overriddenDisplayId = null
        activeShellTokenPath = null
        _state.value = _state.value.copy(watchdog = DisplayWatchdogState())

        if (dispId != null && WirelessAdbEngine.isConnected()) {
            ioScope.launch {
                val cmd = "rm -f ${token ?: "/data/local/tmp/pixdesk_none"}; " +
                    "wm size reset -d $dispId; wm size -d $dispId reset; " +
                    "wm density reset -d $dispId; wm density -d $dispId reset"
                WirelessAdbEngine.execShell(cmd)
                mainHandler.postDelayed({ refreshNow("reverted_$reason") }, 250L)
            }
        }
    }
}
