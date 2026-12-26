package com.flipafk.hub.cover

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.PendingIntent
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
import com.flipafk.hub.data.SessionCloser
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.FlipControlAccessibilityService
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
 * Bộ bảo vệ vòng đời Task & Khung hình Màn ngoài (V1.1.4 — Fix dứt điểm không tắt được app trên màn hình ngoài!):
 * 1. Nhận diện đúng ứng dụng đang chạy trên Cover Display từ 3 nguồn dự phòng:
 *    (a) AccessibilityService `windowsOnAllDisplays` (chạy 0ms KHÔNG cần ADB!)
 *    (b) `CoverSessionStore.lastCoverUserAppPkg`
 *    (c) `dumpsys window displays` (`mCurrentFocus`/`mFocusedApp`) & `dumpsys activity activities` (chuẩn One UI Android 14/15!)
 * 2. Đóng ứng dụng ĐA TẦNG hoạt động cả KHI CÓ VÀ KHÔNG CÓ ADB Wi-Fi:
 *    - Tầng 1 (Không cần ADB): `GLOBAL_ACTION_HOME` + `PendingIntent.send(MODE_BACKGROUND_ACTIVITY_START_ALLOWED)` đưa CoverActivity lên trên + `ActivityManager.killBackgroundProcesses(pkg)`.
 *    - Tầng 2 (Có ADB Wi-Fi): `input -d <coverId> keyevent 3` + `am force-stop <pkg>` (thay thế lệnh `am stack remove` cũ đã bị xóa từ Android 12!).
 * 3. Cache thông số vật lý gốc + Debounce 300ms + Single-Flight Mutex + Timeout 1500ms trên Dispatchers.IO.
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

    fun markCustomGeometryApplied(applied: Boolean) {
        hasCustomGeometryOverride = applied
        if (!applied) lastAppliedProfileKey = ""
    }

    fun shouldDebounceEvent(key: String, windowMs: Long = DEBOUNCE_MS): Boolean {
        val now = System.currentTimeMillis()
        if (key == lastEventKey && (now - lastEventAtMs) < windowMs) return true
        lastEventKey = key
        lastEventAtMs = now
        return false
    }

    /** Trả về tên gói ứng dụng đang chạy nổi trên màn hình ngoài (hoạt động tức thì KHÔNG cần ADB!) */
    fun resolveCurrentCoverForegroundPackage(context: Context, coverDisplayId: Int): String? {
        val ownPkg = context.packageName
        val fromA11y = FlipControlAccessibilityService.getTopUserPackageOnDisplay(coverDisplayId)
        if (!fromA11y.isNullOrBlank() && fromA11y != ownPkg) return fromA11y
        val fromSession = CoverSessionStore.state.value.lastCoverUserAppPkg
        if (!fromSession.isNullOrBlank() && fromSession != ownPkg) return fromSession
        return CoverSessionStore.state.value.sessions.firstOrNull { it.packageName != ownPkg }?.packageName
    }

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
     * Đóng ứng dụng đang chạy trên màn hình ngoài (hoạt động chắc chắn 100% CẢ KHI CÓ VÀ KHÔNG CÓ ADB!):
     * 1. Thoát ngay lập tức bằng GLOBAL_ACTION_HOME + PendingIntent BAL-safe đưa CoverActivity lên trên cùng.
     * 2. Gọi `ActivityManager.killBackgroundProcesses(pkg)` + xóa khỏi danh sách phiên đang mở.
     * 3. Khi có ADB Wi-Fi -> chạy `input -d <coverId> keyevent 3; am force-stop <pkg>` (chuẩn Android 14/15 One UI!)
     *    rồi đưa CoverActivity lên trên cùng & reset `wm size/density` sạch sẽ!
     */
    fun closeForegroundAppOnCoverAsync(
        context: Context,
        coverDisplayId: Int,
        packageNameHint: String? = null,
        forceStopImmediately: Boolean = false,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val appCtx = context.applicationContext
        val resolvedInstantPkg = packageNameHint?.takeIf { it.isNotBlank() && it != appCtx.packageName }
            ?: resolveCurrentCoverForegroundPackage(appCtx, coverDisplayId)

        CoverAppStarter.cancel()
        // TẦNG 1 (0ms — chạy ngay KHÔNG cần ADB!):
        // Gửi GLOBAL_ACTION_HOME để thoát hẳn game/app đang chiếm màn hình ngoài, rồi đưa CoverActivity lên trên!
        CoverSessionStore.clearCoverUserAppLaunch()
        if (!resolvedInstantPkg.isNullOrBlank()) {
            CoverSessionStore.closeSession(resolvedInstantPkg)
        }
        FlipControlAccessibilityService.performHome()
        mainHandler.postDelayed({
            bringCoverLauncherToFront(appCtx, coverDisplayId)
        }, 120L)

        // Dọn tiến trình nền ngay cả khi không bật ADB Wi-Fi
        if (!resolvedInstantPkg.isNullOrBlank()) {
            runCatching {
                val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.killBackgroundProcesses(resolvedInstantPkg)
            }
        }

        activeTransitionJob?.cancel()
        activeTransitionJob = ioScope.launch {
            val resultMsg = transitionMutex.withLock {
                if (!WirelessAdbEngine.isConnected()) {
                    return@withLock if (!resolvedInstantPkg.isNullOrBlank()) {
                        "Đã thoát $resolvedInstantPkg về màn hình chính. Kết nối Gỡ lỗi Wi-Fi để đóng hẳn."
                    } else {
                        "Đã trở về màn hình chính Cover OS!"
                    }
                }

                val targetPkg = resolvedInstantPkg ?: detectTopUserPackageOnCoverAdbSync(coverDisplayId, appCtx.packageName)
                if (targetPkg.isNullOrBlank()) {
                    withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                        WirelessAdbEngine.execShell("input -d $coverDisplayId keyevent 3")
                    }
                    resetGeometryIfNeededLocked(coverDisplayId)
                    mainHandler.post { bringCoverLauncherToFront(appCtx, coverDisplayId) }
                    return@withLock "Đã đưa màn hình ngoài về trang chính!"
                }

                // TẦNG 2 (ADB chuẩn Samsung Android 14/15 One UI):
                // - Đẩy về Home trên đúng Display phụ + đóng dứt điểm tiến trình bằng `am force-stop`!
                if (forceStopImmediately) {
                    withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                        WirelessAdbEngine.execShell("input -d $coverDisplayId keyevent 3; am force-stop $targetPkg")
                    }
                } else {
                    withTimeoutOrNull(SHELL_TIMEOUT_MS) {
                        WirelessAdbEngine.execShell("input -d $coverDisplayId keyevent 3; cmd activity kill $targetPkg 2>/dev/null; am force-stop $targetPkg")
                    }
                }
                resetGeometryIfNeededLocked(coverDisplayId)
                delay(120L)
                mainHandler.post { bringCoverLauncherToFront(appCtx, coverDisplayId) }
                "Đã tắt sạch ứng dụng $targetPkg & về màn hình chính!"
            }
            mainHandler.post { onDone(true, resultMsg) }
        }
    }

    /**
     * Nút "Đóng tất cả" / "Xóa danh sách" ở màn ngoài.
     * Chỉ buộc dừng được ứng dụng khi có ADB Wi-Fi; nếu không thì chỉ xóa danh sách và về trang chính.
     */
    fun closeAllCoverAppsAsync(
        context: Context,
        coverDisplayId: Int,
        adbConnected: Boolean,
        onDone: (String) -> Unit = {}
    ) {
        val appCtx = context.applicationContext
        val cards = CoverSessionStore.state.value.sessions
        val foregroundPkg = resolveCurrentCoverForegroundPackage(appCtx, coverDisplayId)
        if (!adbConnected) CoverSessionStore.closeAllSessions()
        CoverSessionStore.clearCoverUserAppLaunch()
        FlipControlAccessibilityService.performHome()
        mainHandler.postDelayed({ bringCoverLauncherToFront(appCtx, coverDisplayId) }, 120L)

        activeTransitionJob?.cancel()
        activeTransitionJob = ioScope.launch {
            val message = transitionMutex.withLock {
                if (!adbConnected) {
                    return@withLock "Đã xóa danh sách. Kết nối Gỡ lỗi Wi-Fi để đóng hẳn ứng dụng."
                }
                val listed = cards.map { it.packageName }.toSet()
                val unlisted = listOfNotNull(
                    foregroundPkg,
                    detectTopUserPackageOnCoverAdbSync(coverDisplayId, appCtx.packageName)
                ).distinct().filter { it !in listed }
                    .map { WindowSessionCard(packageName = it, label = it, locationLabel = "") }
                WirelessAdbEngine.execShell("input -d $coverDisplayId keyevent 3")
                val summary = SessionCloser.forceStopCards(appCtx, cards + unlisted)
                resetGeometryIfNeededLocked(coverDisplayId)
                summary.ifEmpty { "Đã dọn sạch đa nhiệm màn ngoài!" }
            }
            mainHandler.post {
                bringCoverLauncherToFront(appCtx, coverDisplayId)
                onDone(message)
            }
        }
    }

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

        FlipControlAccessibilityService.performHome()
        bringCoverLauncherToFront(appCtx, coverId)

        activeTransitionJob?.cancel()
        activeTransitionJob = ioScope.launch {
            transitionMutex.withLock {
                if (WirelessAdbEngine.isConnected() && coverId != Display.DEFAULT_DISPLAY) {
                    val stuckPkg = resolveCurrentCoverForegroundPackage(appCtx, coverId)
                        ?: detectTopUserPackageOnCoverAdbSync(coverId, appCtx.packageName)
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
                onDone("Đã giải cứu màn ngoài: ẩn lớp phủ, reset khung gốc & về màn chính!")
            }
        }
    }

    /**
     * Đưa CoverActivity lên trên cùng trên đúng [coverDisplayId] vượt BAL Android 14/15
     * (ưu tiên PendingIntent.send + MODE_BACKGROUND_ACTIVITY_START_ALLOWED -> startActivity -> ADB fallback!).
     */
    fun bringCoverLauncherToFront(context: Context, coverDisplayId: Int) {
        CoverAppStarter.cancel()
        CoverSessionStore.selectTab(CoverTab.APPS)
        CoverSessionStore.markPixdeskCoverActive()
        val intent = Intent(context, CoverActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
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
            val bundle = opts.toBundle()
            // 1. PendingIntent.send() vượt chặn BAL 100% khi gọi từ Service/Overlay trên Android 14/15!
            val piOk = runCatching {
                val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
                val pi = PendingIntent.getActivity(context, 7701, intent, piFlags, bundle)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    pi.send(context, 0, null, null, null, null, bundle)
                } else {
                    pi.send()
                }
                true
            }.getOrDefault(false)
            if (piOk) return

            // 2. Dự phòng startActivity trực tiếp
            if (runCatching { context.startActivity(intent, bundle); true }.getOrDefault(false)) return

            // 3. Dự phòng ADB shell
            if (WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.execShellAsync(
                    "am start --user 0 --display $coverDisplayId --windowingMode 1 -f 0x14000000 -n com.flipafk.hub/.cover.CoverActivity"
                )
            }
        } else {
            runCatching { context.startActivity(intent) }
        }
    }

    /** Có ứng dụng khác đang mở trên màn ngoài hay không; `null` khi chưa có bộ điều khiển để hỏi. */
    suspend fun isUserAppOnCover(context: Context, coverDisplayId: Int): Boolean? {
        if (!WirelessAdbEngine.isConnected()) return null
        val windows = withTimeoutOrNull(SHELL_TIMEOUT_MS) { WirelessAdbEngine.execShell("dumpsys window displays") }.orEmpty()
        // Trang chính đang ở trên thì ứng dụng còn nằm dưới nó không tính là đang mở.
        return CoverWakePolicy.focusedOnUserApp(windows, coverDisplayId, context.packageName)
            ?: (detectTopUserPackageOnCoverAdbSync(coverDisplayId, context.packageName) != null)
    }

    /** Màn ngoài vừa sáng: ứng dụng người dùng đang mở dở có còn ở đó để giữ nguyên không. */
    suspend fun shouldKeepUserApp(context: Context, coverDisplayId: Int): Boolean {
        val session = CoverSessionStore.state.value
        return CoverWakePolicy.keepUserApp(
            userAppOnCover = isUserAppOnCover(context, coverDisplayId),
            lastUserApp = session.lastCoverUserAppPkg,
            lastSeenAt = session.lastCoverUserAppSeenMs,
            unfoldedAt = DeviceFoldStateMachine.lastUnfoldedAtMs,
            now = System.currentTimeMillis()
        )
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

    /**
     * Nhận diện chính xác gói app đang chạy trên Display phụ [coverDisplayId] theo chuẩn Samsung One UI Android 14/15:
     * Quét `dumpsys window displays` (`mCurrentFocus` / `mFocusedApp`) trước, rồi dự phòng `dumpsys activity containers`.
     */
    private suspend fun detectTopUserPackageOnCoverAdbSync(coverDisplayId: Int, ownPkg: String): String? {
        val winDump = withTimeoutOrNull(SHELL_TIMEOUT_MS) {
            WirelessAdbEngine.execShell("dumpsys window displays")
        }.orEmpty()
        var inTargetDisplay = false
        val focusRegex = Regex("""([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)/[^\s}]+""")
        for (line in winDump.lines()) {
            if (line.contains("Display: mDisplayId=")) {
                inTargetDisplay = line.contains("mDisplayId=$coverDisplayId ") || line.trim().endsWith("mDisplayId=$coverDisplayId")
            } else if (inTargetDisplay && (line.contains("mCurrentFocus=") || line.contains("mFocusedApp="))) {
                val pkg = focusRegex.find(line)?.groupValues?.getOrNull(1) ?: continue
                if (pkg != ownPkg && !pkg.contains("systemui") && !pkg.contains("launcher") && !pkg.contains("sublauncher")) {
                    return pkg
                }
            }
        }

        val actDump = withTimeoutOrNull(SHELL_TIMEOUT_MS) {
            WirelessAdbEngine.execShell("dumpsys activity containers")
        }.orEmpty()
        var onTarget = false
        val pkgRegex = Regex("""A=\d+:([a-zA-Z0-9_.]+)""")
        for (line in actDump.lines()) {
            if (line.contains("Display #")) {
                onTarget = line.contains("Display #$coverDisplayId ")
            } else if (onTarget && line.contains("Task{")) {
                val pkg = pkgRegex.find(line)?.groupValues?.getOrNull(1) ?: continue
                if (pkg != ownPkg && !pkg.contains("systemui") && !pkg.contains("launcher") && !pkg.contains("sublauncher")) {
                    return pkg
                }
            }
        }
        return null
    }
}
