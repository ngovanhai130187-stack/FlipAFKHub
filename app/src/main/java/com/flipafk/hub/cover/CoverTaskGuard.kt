package com.flipafk.hub.cover

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.annotation.Keep
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.DisplayProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

@Keep
data class BaseCoverMetrics(
    val displayId: Int,
    val physicalWidthPx: Int,
    val physicalHeightPx: Int,
    val physicalDensityDpi: Int
)

/**
 * Bộ bảo vệ vòng đời Task & Khung hình Màn ngoài (V1.1.3 — Fix triệt để thu nhỏ khung, tụt FPS & treo ANR):
 * 1. Lưu thông số vật lý GỐC (base physical width/height/density) -> TUYỆT ĐỐI không tính lại tỉ lệ dựa trên
 *    kích thước đã bị override (chặn 100% lỗi co nhỏ khung hình dần sau mỗi lần chuyển app!).
 * 2. Idempotency + Debounce 300ms + Single-Flight Mutex + Timeout 1500ms trên Dispatchers.IO ->
 *    triệt tiêu hoàn toàn vòng lặp relayout / nghẽn ADB socket gây giật lag & ANR!
 * 3. Lệnh "Đóng app này" & "Giải cứu treo ANR" 2 tầng: đưa CoverActivity lên trên + gỡ task sạch ->
 *    nếu sau 1000ms app vẫn treo thì tự ép dừng (`am force-stop <pkg>`), reset `wm size/density` về chuẩn gốc!
 */
object CoverTaskGuard {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val transitionMutex = Mutex()

    @Volatile private var activeTransitionJob: Job? = null
    @Volatile private var baseMetricsCache: BaseCoverMetrics? = null
    @Volatile private var hasCustomGeometryOverride: Boolean = false
    @Volatile private var lastAppliedProfileKey: String = ""
    @Volatile private var lastEventKey: String = ""
    @Volatile private var lastEventAtMs: Long = 0L

    private const val SHELL_TIMEOUT_MS = 1500L
    private const val DEBOUNCE_MS = 300L

    /** Đánh dấu có override DPI/size tùy chỉnh để biết chính xác khi nào cần reset sạch */
    fun markCustomGeometryApplied(applied: Boolean) {
        hasCustomGeometryOverride = applied
        if (!applied) lastAppliedProfileKey = ""
    }

    /** Chống gọi lặp trong cửa sổ 300ms cho cùng 1 (displayId, package, action) */
    fun shouldDebounceEvent(key: String, windowMs: Long = DEBOUNCE_MS): Boolean {
        val now = System.currentTimeMillis()
        if (key == lastEventKey && (now - lastEventAtMs) < windowMs) return true
        lastEventKey = key
        lastEventAtMs = now
        return false
    }

    /**
     * Truy vấn thông số VẬT LÝ GỐC của màn hình phụ (chỉ đọc 1 lần và cache) ->
     * đảm bảo mọi phép tính tỉ lệ (Safe Area / Full Flex / Compact DPI) luôn tính từ kích thước gốc!
     */
    suspend fun getOrResolveBaseMetrics(context: Context, coverDisplayId: Int): BaseCoverMetrics? {
        baseMetricsCache?.takeIf { it.displayId == coverDisplayId }?.let { return it }
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val disp = dm.getDisplay(coverDisplayId) ?: return null
        if (coverDisplayId == Display.DEFAULT_DISPLAY || !DisplayProfile.isBuiltInCoverDisplay(disp)) return null

        var physW = disp.mode?.physicalWidth ?: 720
        var physH = disp.mode?.physicalHeight ?: 748
        var physDpi = 300

        if (WirelessAdbEngine.isConnected()) {
            withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                val sizeOut = WirelessAdbEngine.execShell("wm size -d $coverDisplayId").orEmpty()
                Regex("""Physical size:\s*(\d+)x(\d+)""").find(sizeOut)?.let { m ->
                    m.groupValues[1].toIntOrNull()?.let { if (it > 200) physW = it }
                    m.groupValues[2].toIntOrNull()?.let { if (it > 200) physH = it }
                }
                val densOut = WirelessAdbEngine.execShell("wm density -d $coverDisplayId").orEmpty()
                Regex("""Physical density:\s*(\d+)""").find(densOut)?.let { m ->
                    m.groupValues[1].toIntOrNull()?.let { if (it in 120..640) physDpi = it }
                }
            }
        }
        val resolved = BaseCoverMetrics(coverDisplayId, physW, physH, physDpi)
        baseMetricsCache = resolved
        return resolved
    }

    /**
     * Khôi phục sạch `wm size reset` & `wm density reset` về đúng kích thước vật lý gốc khi thoát về Cover Launcher
     * (Idempotent: bỏ qua ngay nếu chưa từng override, tránh gây nháy SurfaceFlinger!).
     */
    fun resetCoverGeometryCleanAsync(context: Context, coverDisplayId: Int, force: Boolean = false) {
        if (coverDisplayId == Display.DEFAULT_DISPLAY) return
        if (!force && !hasCustomGeometryOverride) return
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val disp = dm.getDisplay(coverDisplayId) ?: return
        if (!DisplayProfile.isBuiltInCoverDisplay(disp)) return

        activeTransitionJob?.cancel()
        activeTransitionJob = ioScope.launch {
            transitionMutex.withLock {
                if (!WirelessAdbEngine.isConnected()) return@withLock
                withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                    WirelessAdbEngine.execShell("wm size reset -d $coverDisplayId; wm density reset -d $coverDisplayId")
                }
                hasCustomGeometryOverride = false
                lastAppliedProfileKey = ""
            }
        }
    }

    /**
     * Đóng ứng dụng đang chạy (hoặc bị treo) trên màn hình phụ một cách ưu tiên cao nhất:
     * 1. Đưa CoverActivity lên foreground ngay lập tức (không bao giờ kẹt màn).
     * 2. Tìm & gỡ sạch Task của ứng dụng trên `coverDisplayId` (`am task remove`) trên `Dispatchers.IO` (timeout 1500ms).
     * 3. Nếu `forceStopImmediately == true` HOẶC app vẫn chưa thoát sau 1000ms -> gọi `am force-stop <pkg>` sạch sẽ!
     */
    fun closeForegroundAppOnCoverAsync(
        context: Context,
        coverDisplayId: Int,
        packageNameHint: String? = null,
        forceStopImmediately: Boolean = false,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val appCtx = context.applicationContext
        val targetPkg = packageNameHint?.takeIf { it.isNotBlank() && it != appCtx.packageName }
            ?: CoverSessionStore.state.value.lastCoverUserAppPkg?.takeIf { it.isNotBlank() && it != appCtx.packageName }

        // 1. Luôn đưa Cover Launcher lên trên cùng ngay tức thì (0ms chờ ADB)
        bringCoverLauncherToFront(appCtx, coverDisplayId)
        CoverSessionStore.clearCoverUserAppLaunch()
        if (!targetPkg.isNullOrBlank()) {
            CoverSessionStore.closeSession(targetPkg)
        }

        activeTransitionJob?.cancel()
        activeTransitionJob = ioScope.launch {
            val resultMsg = transitionMutex.withLock {
                if (!WirelessAdbEngine.isConnected()) {
                    return@withLock if (targetPkg != null) {
                        "Đã thoát về màn chính (bật ADB Wi-Fi để ép dừng hoàn toàn nếu app treo)."
                    } else {
                        "Đã đưa về màn hình chính Cover OS."
                    }
                }

                val resolvedPkg = targetPkg ?: detectTopUserPackageOnCoverSync(coverDisplayId, appCtx.packageName)
                if (resolvedPkg.isNullOrBlank()) {
                    if (hasCustomGeometryOverride) {
                        withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                            WirelessAdbEngine.execShell("wm size reset -d $coverDisplayId; wm density reset -d $coverDisplayId")
                        }
                        hasCustomGeometryOverride = false
                    }
                    return@withLock "Đã đưa về màn hình chính Cover OS."
                }

                if (forceStopImmediately) {
                    withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                        WirelessAdbEngine.execShell("am force-stop $resolvedPkg")
                    }
                    resetGeometryIfNeededLocked(coverDisplayId)
                    return@withLock "Đã ép dừng sạch ứng dụng $resolvedPkg!"
                }

                // Tầng 1: Gỡ Task chuẩn (không làm mất dữ liệu đột ngột nếu app còn phản hồi)
                val taskId = findTopTaskIdOnCoverSync(coverDisplayId, resolvedPkg)
                if (taskId != null) {
                    withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                        WirelessAdbEngine.execShell("am stack remove $taskId 2>/dev/null || am task remove $taskId 2>/dev/null")
                    }
                }

                // Tầng 2 (Watchdog 1000ms): nếu app vẫn bị treo/bám trên màn ngoài -> tự ép dừng sạch!
                delay(1000L)
                val stillStuck = withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                    val topNow = detectTopUserPackageOnCoverSync(coverDisplayId, appCtx.packageName)
                    topNow == resolvedPkg
                } == true

                if (stillStuck) {
                    withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                        WirelessAdbEngine.execShell("am force-stop $resolvedPkg")
                    }
                    bringCoverLauncherToFront(appCtx, coverDisplayId)
                    resetGeometryIfNeededLocked(coverDisplayId)
                    "Phát hiện $resolvedPkg treo không phản hồi — đã ép dừng sạch & về màn chính!"
                } else {
                    resetGeometryIfNeededLocked(coverDisplayId)
                    "Đã đóng ứng dụng & trở về màn hình chính!"
                }
            }
            mainHandler.post { onDone(true, resultMsg) }
        }
    }

    /**
     * Cứu hộ khẩn cấp chống ANR / đóng băng màn hình phụ (gọi từ phím cứng giữ Vol- hoặc 3× Vol+):
     * - Hủy toàn bộ job ADB đang kẹt, hoàn tác SafeRollbackWatchdog, reset wm size/density gốc,
     *   ép dừng app đang bị treo (nếu có) và đưa CoverActivity lên trên cùng!
     */
    fun emergencyUnfreezeCoverAsync(
        context: Context,
        onBeforeHome: () -> Unit = {},
        onDone: (String) -> Unit = {}
    ) {
        val appCtx = context.applicationContext
        SafeRollbackWatchdog.rollbackNow()
        mainHandler.post { onBeforeHome() }

        val dm = appCtx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val coverId = dm.displays.firstOrNull { it.state == Display.STATE_ON && DisplayProfile.isBuiltInCoverDisplay(it) }?.displayId
            ?: dm.displays.firstOrNull { DisplayProfile.isBuiltInCoverDisplay(it) }?.displayId
            ?: Display.DEFAULT_DISPLAY

        bringCoverLauncherToFront(appCtx, coverId)

        activeTransitionJob?.cancel()
        activeTransitionJob = ioScope.launch {
            transitionMutex.withLock {
                if (WirelessAdbEngine.isConnected() && coverId != Display.DEFAULT_DISPLAY) {
                    val stuckPkg = CoverSessionStore.state.value.lastCoverUserAppPkg
                        ?.takeIf { it.isNotBlank() && it != appCtx.packageName }
                        ?: detectTopUserPackageOnCoverSync(coverId, appCtx.packageName)
                    withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                        WirelessAdbEngine.execShell("wm size reset -d $coverId; wm density reset -d $coverId")
                        if (!stuckPkg.isNullOrBlank()) {
                            WirelessAdbEngine.execShell("am force-stop $stuckPkg")
                        }
                    }
                    hasCustomGeometryOverride = false
                    lastAppliedProfileKey = ""
                    CoverSessionStore.clearCoverUserAppLaunch()
                }
            }
            mainHandler.post {
                bringCoverLauncherToFront(appCtx, coverId)
                onDone("Đã giải cứu màn ngoài: ẩn lớp phủ, reset DPI/khung gốc & về màn chính!")
            }
        }
    }

    fun bringCoverLauncherToFront(context: Context, coverDisplayId: Int) {
        CoverSessionStore.selectTab(CoverTab.APPS)
        CoverSessionStore.markPixdeskCoverActive()
        val intent = Intent(context, CoverActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && coverDisplayId != Display.DEFAULT_DISPLAY) {
            val opts = ActivityOptions.makeCustomAnimation(context, 0, 0).apply {
                launchDisplayId = coverDisplayId
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching {
                        setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    }
                }
            }
            if (runCatching { context.startActivity(intent, opts.toBundle()); true }.getOrDefault(false)) return
            if (WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.execShellAsync(
                    "am start --user 0 --display $coverDisplayId --windowingMode 1 -f 0x14000000 -n com.flipafk.hub/.cover.CoverActivity"
                )
            }
        } else {
            runCatching { context.startActivity(intent) }
        }
    }

    private suspend fun resetGeometryIfNeededLocked(coverDisplayId: Int) {
        if (hasCustomGeometryOverride && coverDisplayId != Display.DEFAULT_DISPLAY) {
            withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                WirelessAdbEngine.execShell("wm size reset -d $coverDisplayId; wm density reset -d $coverDisplayId")
            }
            hasCustomGeometryOverride = false
            lastAppliedProfileKey = ""
        }
    }

    private suspend fun detectTopUserPackageOnCoverSync(coverDisplayId: Int, ownPkg: String): String? {
        val dump = withTimeoutOrNull(SHELL_TIMEOUT_MS) {
            WirelessAdbEngine.execShell("dumpsys activity containers")
        } ?: return null
        var onTarget = false
        val pkgRegex = Regex("""Task\{[0-9a-fA-F]+\s+#\d+\s+type=standard\s+A=\d+:([^\s\}]+)""")
        for (line in dump.lines()) {
            if (line.contains("Display #")) {
                onTarget = line.contains("Display #$coverDisplayId ")
            } else if (onTarget && line.contains("Task{")) {
                val pkg = pkgRegex.find(line)?.groupValues?.getOrNull(1) ?: continue
                if (pkg != ownPkg && !pkg.contains("systemui") && !pkg.contains("launcher")) {
                    return pkg
                }
            }
        }
        return null
    }

    private suspend fun findTopTaskIdOnCoverSync(coverDisplayId: Int, targetPkg: String): Int? {
        val dump = withTimeoutOrNull(SHELL_TIMEOUT_MS) {
            WirelessAdbEngine.execShell("dumpsys activity containers")
        } ?: return null
        var onTarget = false
        val taskRegex = Regex("""Task\{[0-9a-fA-F]+\s+#(\d+)\s+type=standard\s+A=\d+:([^\s\}]+)""")
        for (line in dump.lines()) {
            if (line.contains("Display #")) {
                onTarget = line.contains("Display #$coverDisplayId ")
            } else if (onTarget && line.contains("Task{")) {
                val m = taskRegex.find(line) ?: continue
                val tid = m.groupValues[1].toIntOrNull() ?: continue
                val pkg = m.groupValues[2]
                if (pkg.equals(targetPkg, ignoreCase = true) || pkg.contains(targetPkg, ignoreCase = true)) {
                    return tid
                }
            }
        }
        return null
    }
}
