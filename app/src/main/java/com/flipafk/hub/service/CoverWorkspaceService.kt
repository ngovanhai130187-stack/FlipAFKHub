package com.flipafk.hub.service

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.lang.ref.WeakReference
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.cover.CoverComposePresentation
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.dex.DexDesktopHost
import com.flipafk.hub.dex.DexPcPresentation
import com.flipafk.hub.dex.DexSystemTaskbar
import com.flipafk.hub.dex.DexTaskbarActions
import com.flipafk.hub.dex.DexWindowOverlayHost
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor

/**
 * Foreground Service duy trì liên tục cả 2 chế độ màn phụ trên Galaxy Z Flip 5:
 * 1. Màn hình ngoài Flex Window (CoverActivity / CoverComposePresentation với TYPE_APPLICATION_OVERLAY)
 * 2. Màn hình rời DeX HDMI / TV (DexComposePresentation bền vững không bị tắt khi thu nhỏ MainActivity!)
 */
class CoverWorkspaceService : Service() {

    private lateinit var displayManager: DisplayManager
    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private val mainHandler = Handler(Looper.getMainLooper())

    private var coverPresentation: CoverComposePresentation? = null
    private var attachedCoverDisplayId: Int? = null

    private var dexPresentation: DexDesktopHost? = null
    private var attachedDexDisplayId: Int? = null
    private var dexSuppressedForDisplayId: Int? = null
    private var overlayCursorView: OverlayPcCursorView? = null
    private var overlayCursorWm: WindowManager? = null
    private var overlayCursorDisplayId: Int = Display.DEFAULT_DISPLAY
    private var overlayCursorW: Int = 1920
    private var overlayCursorH: Int = 1080
    @Volatile private var overlayCursorX: Float = 960f
    @Volatile private var overlayCursorY: Float = 540f
    private var overlayReturnBarView: View? = null
    private var overlayReturnBarWm: WindowManager? = null
    private var systemTaskbar: DexSystemTaskbar? = null
    // Lớp phủ AMOLED bảo vệ khối hình vuông trên Màn hình ngoài (Display #1):
    // Nằm TRÊN mọi ứng dụng chạy trên màn ngoài nhưng DƯỚI thanh điều hướng hệ thống Samsung ->
    // 100% app đang chạy nằm gọn trong khối vuông vức, KHÔNG BAO GIỜ lộ dưới góc trái thanh điều hướng & camera!
    private var coverSquareGuardView: CoverSquareNavGuardView? = null
    private var coverSquareGuardWm: WindowManager? = null
    private var coverSquareGuardDisplayId: Int = Display.INVALID_DISPLAY
    private var coverSquareGuardRotation: Int = -1
    private var listenerRegistered = false
    private var wakeReceiverRegistered = false
    private var wasCoverAwakeInService = false
    private var lastDisplayTopologySig: String = ""
    private val debouncedDisplaySyncRunnable = Runnable { syncDisplaysOnChange(force = false) }
    private val a11yGuardRestoreMonitorRunnable = object : Runnable {
        override fun run() {
            if (AccessibilityGuardManager.state.value.isTemporarilySuspended) {
                AccessibilityGuardManager.checkAndAutoRestoreWhenAppLeftAsync(this@CoverWorkspaceService)
                mainHandler.postDelayed(this, 3_000L)
            } else {
                mainHandler.postDelayed(this, 10_000L)
            }
        }
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_OFF) {
                // Khi tắt màn hình rời khỏi app ngân hàng -> kiểm tra khôi phục Trợ năng tự động
                AccessibilityGuardManager.checkAndAutoRestoreWhenAppLeftAsync(this@CoverWorkspaceService)
            } else if (action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT) {
                AccessibilityGuardManager.checkAndAutoRestoreWhenAppLeftAsync(this@CoverWorkspaceService)
                mainHandler.postDelayed({ launchCoverDefaultOnWakeIfNeeded() }, 150L)
            }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            DeviceFoldStateMachine.evaluateNow("svc_added_$displayId")
            scheduleDisplaySync(force = true)
        }
        override fun onDisplayRemoved(displayId: Int) {
            DeviceFoldStateMachine.evaluateNow("svc_removed_$displayId")
            scheduleDisplaySync(force = true)
        }
        override fun onDisplayChanged(displayId: Int) {
            val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            if (displayId == Display.DEFAULT_DISPLAY && defDisp != null && defDisp.state == Display.STATE_ON) {
                // Mở gập máy -> lập tức dọn sạch CoverPresentation & lớp phủ (KHÔNG chờ 260ms!)
                DeviceFoldStateMachine.evaluateNow("svc_inner_awake")
                restoreInnerScreenFromService()
                syncDisplaysOnChange(force = true)
                return
            }
            scheduleDisplaySync(force = false)
        }
    }

    private val serviceRestoreInnerCallback: () -> Unit = { restoreInnerScreenFromService() }

    private fun restoreInnerScreenFromService() {
        if (DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK) return
        val runCleanup = Runnable {
            dismissCoverPresentation()
            hideCoverSquareGuardSync()
            if (overlayCursorDisplayId == Display.DEFAULT_DISPLAY) {
                hideOverlayMouseCursorSync()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCleanup.run()
        } else {
            mainHandler.postAtFrontOfQueue(runCleanup)
        }
    }

    private fun scheduleDisplaySync(force: Boolean) {
        mainHandler.removeCallbacks(debouncedDisplaySyncRunnable)
        if (force) {
            syncDisplaysOnChange(force = true)
        } else {
            // Bỏ qua bão onDisplayChanged từ màn hình LTPO 24Hz↔120Hz của Z Flip 5 (chống giật lag & nóng máy!)
            mainHandler.postDelayed(debouncedDisplaySyncRunnable, 260L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        serviceInstanceRef = WeakReference(this)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        appRepository = AppRepository(applicationContext)
        appRepository.loadPixdeskSettings()
        quickActions = QuickActionsController(applicationContext)
        AccessibilityGuardManager.init(applicationContext)
        SnapdragonThermalRamGovernor.start(applicationContext)
        DeviceFoldStateMachine.start(applicationContext)
        DeviceFoldStateMachine.registerRestoreInnerCallback(serviceRestoreInnerCallback)
        createChannel()
        if (!listenerRegistered) {
            displayManager.registerDisplayListener(displayListener, mainHandler)
            listenerRegistered = true
        }
        if (!wakeReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(screenWakeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    registerReceiver(screenWakeReceiver, filter)
                }
                wakeReceiverRegistered = true
            }
        }
        mainHandler.postDelayed(a11yGuardRestoreMonitorRunnable, 4_000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCoverWorkspace()
                return START_NOT_STICKY
            }
            ACTION_LAUNCH_COVER_ACTIVITY -> {
                startForeground(NOTIFICATION_ID, buildNotification("Đang định tuyến Cover Workspace lên màn ngoài"))
                routeToCoverDisplay(preferActivity = true)
            }
            ACTION_SHOW_PRESENTATION -> {
                startForeground(NOTIFICATION_ID, buildNotification("Đang hiển thị Cover Presentation màn ngoài"))
                routeToCoverDisplay(preferActivity = false)
            }
            ACTION_SHOW_DEX_PRESENTATION -> {
                dexSuppressedForDisplayId = null
                startForeground(NOTIFICATION_ID, buildNotification("Pixdesk DeX đang chạy trên màn hình rời"))
                showDexPresentationOnExternal()
            }
            ACTION_HIDE_DEX_PRESENTATION -> {
                dexSuppressedForDisplayId = attachedDexDisplayId ?: findActiveExternalDexDisplay()?.displayId
                dismissDexPresentation()
            }
            else -> {
                startForeground(NOTIFICATION_ID, buildNotification("Giữ ổn định màn ngoài Flex & DeX khi gập/mở"))
                syncDisplaysOnChange(force = true)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        DeviceFoldStateMachine.unregisterRestoreInnerCallback(serviceRestoreInnerCallback)
        mainHandler.removeCallbacksAndMessages(null)
        if (listenerRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            listenerRegistered = false
        }
        if (wakeReceiverRegistered) {
            runCatching { unregisterReceiver(screenWakeReceiver) }
            wakeReceiverRegistered = false
        }
        dismissCoverPresentation()
        dismissDexPresentation()
        hideOverlayMouseCursorSync()
        hideOverlayReturnBarSync()
        hideSystemTaskbarSync()
        hideCoverSquareGuardSync()
        isMirrorModeActive = false
        serviceInstanceRef?.clear()
        serviceInstanceRef = null
        CoverSessionStore.setServiceStatus(running = false, coverDisplayId = null, presentationShowing = false)
        super.onDestroy()
    }

    private fun stopCoverWorkspace() {
        if (listenerRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            listenerRegistered = false
        }
        dismissCoverPresentation()
        dismissDexPresentation()
        hideOverlayMouseCursorSync()
        hideOverlayReturnBarSync()
        hideSystemTaskbarSync()
        hideCoverSquareGuardSync()
        isMirrorModeActive = false
        serviceInstanceRef?.clear()
        serviceInstanceRef = null
        CoverSessionStore.setServiceStatus(running = false, coverDisplayId = null, presentationShowing = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun findActiveCoverDisplay(): Display? {
        return displayManager.displays.firstOrNull { disp ->
            disp.state == Display.STATE_ON && DisplayProfile.isBuiltInCoverDisplay(disp)
        }
    }

    private fun findActiveExternalDexDisplay(): Display? {
        val presentationIds = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON }
            .map { it.displayId }
            .toSet()

        return displayManager.displays.firstOrNull { disp ->
            DisplayProfile.isRealExternalDisplay(disp, presentationIds)
        }
    }

    private fun syncDisplaysOnChange(force: Boolean = false) {
        val topologySig = displayManager.displays.joinToString("|") { "${it.displayId}:${it.state}" }
        if (!force && topologySig == lastDisplayTopologySig) return
        lastDisplayTopologySig = topologySig

        val settings = AppRepository.settingsFlow.value
        val cover = findActiveCoverDisplay()
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val isNowFoldedAwake = cover != null && (defaultDisp == null || defaultDisp.state != Display.STATE_ON)

        if (!isNowFoldedAwake) {
            dismissCoverPresentation()
            hideCoverSquareGuardSync()
        } else {
            // Đã gỡ bỏ lớp phủ đen che đáy ứng dụng (CoverSquareNavGuardView) để không che nút dưới của app (Máy tính, Google One, Launcher)!
            hideCoverSquareGuardSync()
            if (!wasCoverAwakeInService && settings.pixdeskEnabled && (settings.replaceSamsungCoverHome || settings.autoMoveToCoverEnabled)) {
                launchCoverDefaultOnWakeIfNeeded()
            }
        }
        wasCoverAwakeInService = isNowFoldedAwake

        val ext = findActiveExternalDexDisplay()
        if (ext == null) {
            dexSuppressedForDisplayId = null
            isMirrorModeActive = false
            dismissDexPresentation()
            hideOverlayMouseCursorSync()
            hideOverlayReturnBarSync()
            hideSystemTaskbarSync()
        } else {
            if (settings.pixdeskEnabled &&
                settings.autoStartDesktopOnPlug &&
                attachedDexDisplayId != ext.displayId &&
                dexSuppressedForDisplayId != ext.displayId &&
                Settings.canDrawOverlays(this)
            ) {
                showDexPresentationOnExternal()
            }
        }

        CoverSessionStore.setServiceStatus(
            running = true,
            coverDisplayId = cover?.displayId,
            presentationShowing = coverPresentation?.isShowing == true
        )
    }

    private fun launchCoverDefaultOnWakeIfNeeded() {
        val settings = AppRepository.settingsFlow.value
        if (!settings.pixdeskEnabled) return
        if (!settings.replaceSamsungCoverHome && !settings.autoMoveToCoverEnabled) return
        // Nếu AccessibilityService đang bật, để AccessibilityService lo tránh chạy trùng 2 lần
        if (FlipControlAccessibilityService.isEnabled) return
        // Nếu đang tạm ẩn Trợ năng cho App Ngân hàng / Game -> tuyệt đối không đè Pixdesk lên màn ngoài!
        if (AccessibilityGuardManager.state.value.isTemporarilySuspended) return
        // ƯU TIÊN TUYỆT ĐỐI CHO ỨNG DỤNG ĐANG MỞ TRÊN MÀN NGOÀI — KHÔNG ĐÈ LẠI PIXDESK GÂY NHẢY QUA NHẢY LẠI!
        val coverState = CoverSessionStore.state.value
        val now = System.currentTimeMillis()
        if (now - coverState.lastCoverUserAppLaunchMs < 20_000L) return
        if (!coverState.lastCoverUserAppPkg.isNullOrBlank() && (now - coverState.lastCoverUserAppSeenMs) < 180_000L) return

        val cover = findActiveCoverDisplay() ?: return
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val isFolded = defaultDisp == null || defaultDisp.state != Display.STATE_ON
        if (!isFolded) return

        val coverId = cover.displayId
        CoverSessionStore.selectTab(CoverTab.APPS)
        mainHandler.postDelayed({
            val stillCover = findActiveCoverDisplay()
            if (stillCover != null && stillCover.displayId == coverId) {
                val intent = Intent(this, CoverActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                    putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
                }
                val nativeStarted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val opts = ActivityOptions.makeCustomAnimation(this, 0, 0).apply { launchDisplayId = coverId }
                    runCatching { startActivity(intent, opts.toBundle()); true }.getOrDefault(false)
                } else {
                    runCatching { startActivity(intent); true }.getOrDefault(false)
                }
                if (!nativeStarted && WirelessAdbEngine.isConnected()) {
                    WirelessAdbEngine.launchCoverActivityOnDisplayAsync(coverId)
                }
            }
        }, 140L)
    }

    private fun routeToCoverDisplay(preferActivity: Boolean) {
        val cover = findActiveCoverDisplay()
        if (cover == null) {
            CoverSessionStore.setSystemBlockMessage(
                "Màn hình ngoài Flex Window đang tắt (máy đang mở màn trong). Hãy gập Z Flip 5 rồi mở Pixdesk từ Widget 'Pixdesk Flex Launcher' hoặc Good Lock → MultiStar."
            )
            CoverSessionStore.setServiceStatus(running = true, coverDisplayId = null, presentationShowing = false)
            return
        }

        if (preferActivity && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            if (CoverAppLauncher.canStartActivityOnDisplay(this, cover.displayId, intent)) {
                dismissCoverPresentation()
                val opts = ActivityOptions.makeBasic().apply { launchDisplayId = cover.displayId }
                val launched = runCatching {
                    startActivity(intent, opts.toBundle())
                    true
                }.getOrDefault(false)
                if (launched) {
                    CoverSessionStore.setSystemBlockMessage(null)
                    CoverSessionStore.setServiceStatus(running = true, coverDisplayId = cover.displayId, presentationShowing = false)
                    return
                }
            }
        }

        showCoverPresentationOn(cover)
    }

    private fun showCoverPresentationOn(coverDisplay: Display) {
        if (attachedCoverDisplayId == coverDisplay.displayId && coverPresentation?.isShowing == true) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) {
            CoverSessionStore.setSystemBlockMessage(
                "Để chạy Cover Presentation từ nền khi gập máy, hãy cấp quyền 'Hiển thị trên ứng dụng khác' (Overlay) cho Pixdesk hoặc thêm Widget Pixdesk lên màn ngoài."
            )
            CoverSessionStore.setServiceStatus(running = true, coverDisplayId = coverDisplay.displayId, presentationShowing = false)
            return
        }

        dismissCoverPresentation()
        val shown = runCatching {
            val pres = CoverComposePresentation(
                hostContext = this,
                coverDisplay = coverDisplay,
                appRepository = appRepository,
                quickActions = quickActions,
                useOverlayWindowType = true,
                onExpandToInnerScreen = {
                    dismissCoverPresentation()
                    val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                    val innerAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON
                    val targetDispId = if (innerAwake) Display.DEFAULT_DISPLAY else coverDisplay.displayId
                    val innerIntent = Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(MainActivity.EXTRA_FORCE_INNER, true)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && targetDispId != Display.DEFAULT_DISPLAY) {
                        val opts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDispId }
                        runCatching { startActivity(innerIntent, opts.toBundle()) }
                    } else {
                        runCatching { startActivity(innerIntent) }
                    }
                },
                onClosePresentation = { dismissCoverPresentation() }
            )
            pres.show()
            coverPresentation = pres
            attachedCoverDisplayId = coverDisplay.displayId
            CoverSessionStore.setSystemBlockMessage(null)
            true
        }.getOrElse { ex ->
            CoverSessionStore.setSystemBlockMessage(
                "One UI hạn chế Presentation nền trên màn ngoài (${ex.javaClass.simpleName}). Hãy thêm Widget 'Pixdesk Flex Launcher' hoặc bật Good Lock → MultiStar → Launcher Widget."
            )
            false
        }

        CoverSessionStore.setServiceStatus(
            running = true,
            coverDisplayId = coverDisplay.displayId,
            presentationShowing = shown
        )
    }

    private fun showDexPresentationOnExternal() {
        val ext = findActiveExternalDexDisplay()
        if (ext == null) {
            dismissDexPresentation()
            return
        }
        if (attachedDexDisplayId == ext.displayId && dexPresentation?.isHostShowing == true) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) {
            // Chưa có quyền Overlay -> thử mở DexDesktopActivity trực tiếp trên màn hình rời thay vì màn đen!
            CoverAppLauncher.launchDexDesktopOnDisplay(this, ext.displayId, allowFallbackToCurrent = false)
            return
        }

        dismissDexPresentation()

        // Đảm bảo bật sẵn cờ Desktop / Freeform nếu Wireless ADB đang kết nối
        if (WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.execShellAsync(
                "settings put global force_desktop_mode_on_external_displays 1; settings put global enable_freeform_support 1; settings put global force_resizable_activities 1"
            )
        }

        // Tier 1 (Android 11+/14/15 chuẩn WindowContext): Gắn trực tiếp giao diện DeX PC bằng DexWindowOverlayHost
        // qua DisplayContext.createWindowContext(TYPE_APPLICATION_OVERLAY) -> hoạt động ổn định 100% trên Android 14/15 One UI, không bị BadTokenException hay màn hình đen!
        var tier1Error: Throwable? = null
        val tier1Overlay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val overlayHost = DexWindowOverlayHost(
                    hostContext = this,
                    externalDisplay = ext,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    onAppLaunchedHidePresentation = { hideDexForLaunchedApp(ext, mirroredOnDefault = false) },
                    onExitDesktop = {
                        dexSuppressedForDisplayId = ext.displayId
                        dismissDexPresentation()
                        hideOverlayReturnBarSync()
                    }
                )
                overlayHost.show()
                overlayHost
            }.onFailure { tier1Error = it }.getOrNull()
        } else {
            null
        }

        if (tier1Overlay != null) {
            attachDexHost(tier1Overlay, ext.displayId)
            return
        }

        // Tier 2: DexPcPresentation (android.app.Presentation kèm Display WindowContext cho API 30+)
        var tier2Error: Throwable? = null
        val tier2Host = runCatching {
            val presContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    createDisplayContext(ext).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                }.getOrDefault(this)
            } else {
                this
            }
            val pres = DexPcPresentation(
                hostContext = presContext,
                externalDisplay = ext,
                appRepository = appRepository,
                quickActions = quickActions,
                useOverlayWindowType = true,
                onAppLaunchedHidePresentation = { hideDexForLaunchedApp(ext, mirroredOnDefault = false) },
                onExitDesktop = {
                    dexSuppressedForDisplayId = ext.displayId
                    dismissDexPresentation()
                    hideOverlayReturnBarSync()
                }
            )
            pres.show()
            pres
        }.onFailure { tier2Error = it }.getOrNull()

        if (tier2Host != null) {
            attachDexHost(tier2Host, ext.displayId)
            return
        }

        // Tier 3: DexWindowOverlayHost dự phòng cho API < 30 hoặc mở thẳng DexDesktopActivity lên màn hình rời (kể cả qua ADB!)
        val launchedActivity = CoverAppLauncher.launchDexDesktopOnDisplay(this, ext.displayId, allowFallbackToCurrent = false)
        if (!launchedActivity) {
            val detail = (tier2Error ?: tier1Error)?.let {
                "${it.javaClass.simpleName}: ${it.message?.take(60).orEmpty()}"
            } ?: "Không rõ"
            mainHandler.post {
                Toast.makeText(this, "Lỗi xuất DeX lên màn #${ext.displayId} ($detail)", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun attachDexHost(host: DexDesktopHost, displayId: Int) {
        dexSuppressedForDisplayId = null
        isMirrorModeActive = false
        hideOverlayReturnBarSync()
        hideSystemTaskbarSync()
        dexPresentation = host
        attachedDexDisplayId = displayId
        activeDexPresentation = host
        isDexPresentationShowing = true
        FlipControlAccessibilityService.notifyDexPresentationVisibilityChanged()
    }

    private fun hideDexForLaunchedApp(extDisplay: Display, mirroredOnDefault: Boolean = false) {
        // CHỐNG LỖI ĐÈ LẠI DeX: Đánh dấu màn hình đang chạy app & ẩn ngay lớp Desktop 0ms để ứng dụng nhận tiêu điểm tức thì!
        dexSuppressedForDisplayId = extDisplay.displayId
        isMirrorModeActive = mirroredOnDefault
        mainHandler.removeCallbacks(pendingTaskbarRunnable)
        pendingTaskbarExtId = extDisplay.displayId
        pendingTaskbarMirrored = mirroredOnDefault
        if (Looper.myLooper() == Looper.getMainLooper()) {
            pendingTaskbarRunnable.run()
        } else {
            mainHandler.post(pendingTaskbarRunnable)
        }
    }

    private var pendingTaskbarExtId: Int = Display.INVALID_DISPLAY
    private var pendingTaskbarMirrored: Boolean = false
    private val pendingTaskbarRunnable = Runnable {
        val ext = displayManager.getDisplay(pendingTaskbarExtId) ?: findActiveExternalDexDisplay()
        // Đánh dấu thanh tác vụ do dịch vụ quản lý TRƯỚC khi ẩn Desktop để Trợ năng không vẽ trùng thanh thứ 2
        isSystemTaskbarActive = Settings.canDrawOverlays(this)
        dismissDexPresentation()
        hideOverlayReturnBarSync()
        if (ext == null || !Settings.canDrawOverlays(this)) {
            isSystemTaskbarActive = false
            return@Runnable
        }
        // Thanh tác vụ DeX cố định LUÔN nằm trên ứng dụng (giống Samsung DeX thật):
        // - Màn rời có dây (HDMI): hiện ngay trên màn rời, ứng dụng chạy độc lập phía trên Desktop.
        // - Phản chiếu không dây: hiện trên ĐÚNG màn điện thoại ĐANG SÁNG (màn ngoài #1 khi gập, màn trong #0 khi mở), tuyệt đối không đẩy vào màn trong đang tắt!
        val barDisplay = if (pendingTaskbarMirrored) {
            val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            if (defDisp != null && defDisp.state == Display.STATE_ON) {
                defDisp
            } else {
                findActiveCoverDisplay() ?: ext
            }
        } else {
            ext
        }
        showSystemTaskbarSync(barDisplay, ext.displayId)
        FlipControlAccessibilityService.notifyDexPresentationVisibilityChanged()
    }

    private fun showSystemTaskbarSync(barDisplay: Display, extDisplayId: Int) {
        if (systemTaskbar?.display?.displayId == barDisplay.displayId && systemTaskbar?.isShowing == true) {
            systemTaskbar?.refresh()
            isSystemTaskbarActive = true
            return
        }
        hideSystemTaskbarSync()
        fun showDesktopThen(after: ((DexDesktopHost) -> Unit)?) {
            dexSuppressedForDisplayId = null
            isMirrorModeActive = false
            showDexPresentationOnExternal()
            if (after != null) {
                mainHandler.postDelayed({ activeDexPresentation?.let(after) }, 260L)
            }
        }
        val taskbar = DexSystemTaskbar(
            hostContext = this,
            display = barDisplay,
            windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            appRepository = appRepository,
            taskScalePercent = AppRepository.settingsFlow.value.taskScalePercent,
            actions = DexTaskbarActions(
                onHome = { showDesktopThen(null) },
                onSearch = { showDesktopThen { it.toggleSearchFromTouchpad() } },
                onAppsDrawer = { showDesktopThen { it.toggleStartMenuFromTouchpad() } },
                onBack = { sendNavKey(barDisplay.displayId, KeyEvent.KEYCODE_BACK) },
                onRecents = { sendNavKey(barDisplay.displayId, KeyEvent.KEYCODE_APP_SWITCH) },
                onLaunchApp = { app -> launchAppFromSystemTaskbar(app, extDisplayId) },
                onQuickPanel = { showDesktopThen { it.toggleQuickPanelFromTouchpad() } },
                onNotifications = { showDesktopThen { it.toggleNotificationsFromTouchpad() } },
                onScreenshot = { FlipControlAccessibilityService.performTakeScreenshot() },
                onKeyboard = { FlipControlAccessibilityService.toggleFloatingKeyboard(extDisplayId) },
                onAlilyAi = { showDesktopThen { it.openAlilyAiFromRemote() } }
            )
        )
        if (taskbar.show()) {
            systemTaskbar = taskbar
            isSystemTaskbarActive = true
            // Con trỏ chuột phải luôn nằm TRÊN thanh tác vụ -> gắn lại cửa sổ con trỏ lên trên cùng
            val cursor = overlayCursorView
            val cursorWm = overlayCursorWm
            if (cursor != null && cursorWm != null && overlayCursorDisplayId == barDisplay.displayId) {
                val lp = cursor.layoutParams
                runCatching {
                    cursorWm.removeViewImmediate(cursor)
                    cursorWm.addView(cursor, lp)
                }
            }
        } else {
            isSystemTaskbarActive = false
        }
    }

    private fun hideSystemTaskbarSync() {
        mainHandler.removeCallbacks(pendingTaskbarRunnable)
        systemTaskbar?.dismiss()
        systemTaskbar = null
        isSystemTaskbarActive = false
    }

    private fun sendNavKey(displayId: Int, keyCode: Int) {
        if (WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.sendKeyEventOnDisplayAsync(displayId, keyCode)
            return
        }
        val ok = if (keyCode == KeyEvent.KEYCODE_BACK) {
            FlipControlAccessibilityService.performBack(displayId)
        } else {
            FlipControlAccessibilityService.performRecents(displayId)
        }
        if (!ok) {
            Toast.makeText(this, "Bật Trợ năng Pixdesk hoặc Gỡ lỗi Wi-Fi để dùng nút điều hướng DeX", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchAppFromSystemTaskbar(app: AppItem, extDisplayId: Int) {
        val settings = AppRepository.settingsFlow.value
        val placement = if (settings.floatingWindowsEnabled) DexWindowPlacement.FLOATING else DexWindowPlacement.FULLSCREEN
        CoverAppLauncher.launchAppIndependentOnDex(
            context = this,
            packageName = app.packageName,
            externalDisplayId = extDisplayId,
            placement = placement,
            activityName = app.activityName
        ) { res ->
            if (res.launched && res.landedOnTargetDisplay && !res.mirroredOnExternal) {
                CoverSessionStore.recordSession(
                    WindowSessionCard(app.packageName, app.label, "Độc lập trên DeX")
                )
                val disp = displayManager.getDisplay(extDisplayId)
                if (disp != null) hideDexForLaunchedApp(disp, false)
                systemTaskbar?.refresh()
            } else {
                // Không mở lên màn hình điện thoại — đưa về giao diện DeX TV và mở ngay trong Cửa sổ PC DeX!
                dexSuppressedForDisplayId = null
                isMirrorModeActive = false
                showDexPresentationOnExternal()
                mainHandler.postDelayed({
                    activeDexPresentation?.launchAppFromRemote(app)
                }, 280L)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun showOverlayMouseCursorInternal(scale: Float, targetDisplayId: Int) {
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) return@post
            val disp = displayManager.getDisplay(targetDisplayId) ?: return@post
            val dm = DisplayMetrics()
            runCatching { disp.getRealMetrics(dm) }
            if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                overlayCursorW = dm.widthPixels
                overlayCursorH = dm.heightPixels
            }
            if (overlayCursorView != null && overlayCursorDisplayId == targetDisplayId) {
                overlayCursorView?.updateScale(scale)
                return@post
            }
            hideOverlayMouseCursorSync()
            val dispCtx = createDisplayContext(disp)
            val overlayCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }.getOrDefault(dispCtx)
            } else dispCtx
            val wm = overlayCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

            overlayCursorX = overlayCursorW * 0.5f
            overlayCursorY = overlayCursorH * 0.5f
            val view = OverlayPcCursorView(overlayCtx).apply {
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                updateScale(scale)
                setCursorPx(overlayCursorX, overlayCursorY)
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                windowAnimations = 0
            }
            runCatching {
                wm.addView(view, lp)
                overlayCursorView = view
                overlayCursorWm = wm
                overlayCursorDisplayId = targetDisplayId
                isOverlayCursorActive = true
            }
        }
    }

    private fun hideOverlayMouseCursorSync() {
        val v = overlayCursorView
        val wm = overlayCursorWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        overlayCursorView = null
        overlayCursorWm = null
        isOverlayCursorActive = false
    }

    private fun showOverlayReturnBarSync(extDisplay: Display) {
        hideOverlayReturnBarSync()
        val dispCtx = createDisplayContext(extDisplay)
        val overlayCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }.getOrDefault(dispCtx)
        } else dispCtx
        val wm = overlayCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = overlayCtx.resources.displayMetrics.density.coerceAtLeast(1f)
        fun d(v: Int) = (v * density).toInt()

        val pill = LinearLayout(overlayCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(12), d(5), d(12), d(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6111622"))
                cornerRadius = d(20).toFloat()
                setStroke(d(1), Color.parseColor("#3DFFFFFF"))
            }
        }
        fun btn(label: String, highlight: Boolean = false, onTap: () -> Unit): TextView = TextView(overlayCtx).apply {
            text = label
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (highlight) Color.parseColor("#111827") else Color.WHITE)
            setPadding(d(11), d(5), d(11), d(5))
            if (highlight) {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F0DCC8"))
                    cornerRadius = d(14).toFloat()
                }
            }
            setOnClickListener { onTap() }
        }
        pill.addView(btn("◁") {
            if (!FlipControlAccessibilityService.performBack()) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(extDisplay.displayId, KeyEvent.KEYCODE_BACK)
            }
        })
        pill.addView(btn("▢") {
            if (!FlipControlAccessibilityService.performRecents()) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(extDisplay.displayId, KeyEvent.KEYCODE_APP_SWITCH)
            }
        })
        pill.addView(btn("DeX", highlight = true) {
            dexSuppressedForDisplayId = null
            showDexPresentationOnExternal()
        })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = d(8)
            windowAnimations = 0
        }
        runCatching {
            wm.addView(pill, lp)
            overlayReturnBarView = pill
            overlayReturnBarWm = wm
        }
    }

    private fun hideOverlayReturnBarSync() {
        val v = overlayReturnBarView
        val wm = overlayReturnBarWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        overlayReturnBarView = null
        overlayReturnBarWm = null
    }

    private fun dismissCoverPresentation() {
        runCatching { coverPresentation?.dismiss() }
        coverPresentation = null
        attachedCoverDisplayId = null
    }

    private fun dismissDexPresentation() {
        runCatching { dexPresentation?.dismiss() }
        dexPresentation = null
        attachedDexDisplayId = null
        activeDexPresentation = null
        isDexPresentationShowing = false
        FlipControlAccessibilityService.notifyDexPresentationVisibilityChanged()
    }

    private fun buildNotification(statusText: String): Notification {
        val openCoverIntent = PendingIntent.getService(
            this, 10,
            Intent(this, CoverWorkspaceService::class.java).setAction(ACTION_LAUNCH_COVER_ACTIVITY),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openDexIntent = PendingIntent.getService(
            this, 13,
            Intent(this, CoverWorkspaceService::class.java).setAction(ACTION_SHOW_DEX_PRESENTATION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // SỬA LỖI VIDEO 00:09: KHÔNG truyền EXTRA_FORCE_INNER = true vào thông báo!
        // Khi bấm thông báo ở màn ngoài Flex Window sẽ mở thẳng Cover Workspace (lưới app + xoay 4 chiều + Màn trong ảo)!
        val openHubIntent = PendingIntent.getActivity(
            this, 11,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 12,
            Intent(this, CoverWorkspaceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Pixdesk Flex & DeX")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openHubIntent)
            .addAction(0, "Màn ngoài", openCoverIntent)
            .addAction(0, "Về DeX", openDexIntent)
            .addAction(0, "Tắt", stopIntent)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun showOrUpdateCoverSquareGuardSync(coverDisp: Display) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !Settings.canDrawOverlays(this)) {
            hideCoverSquareGuardSync()
            return
        }
        val rot = runCatching { coverDisp.rotation }.getOrDefault(android.view.Surface.ROTATION_0)
        if (coverSquareGuardView != null && coverSquareGuardDisplayId == coverDisp.displayId && coverSquareGuardRotation == rot) {
            return
        }
        hideCoverSquareGuardSync()

        val dispCtx = createDisplayContext(coverDisp)
        val overlayCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }.getOrDefault(dispCtx)
        } else dispCtx
        val wm = overlayCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val dm = DisplayMetrics()
        runCatching { coverDisp.getRealMetrics(dm) }
        val screenW = dm.widthPixels.takeIf { it > 0 } ?: 720
        val screenH = dm.heightPixels.takeIf { it > 0 } ?: 748
        val density = dm.density.takeIf { it > 0f } ?: 2.0f

        var insetBottom = 0
        var insetTop = 0
        var insetLeft = 0
        var insetRight = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val insets = wm.currentWindowMetrics.windowInsets
                val nav = insets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars())
                val cut = insets.displayCutout
                insetBottom = maxOf(nav.bottom, cut?.safeInsetBottom ?: 0)
                insetTop = maxOf(nav.top, cut?.safeInsetTop ?: 0)
                insetLeft = maxOf(nav.left, cut?.safeInsetLeft ?: 0)
                insetRight = maxOf(nav.right, cut?.safeInsetRight ?: 0)
            }
        }

        // Xác định đúng cạnh chứa cụm camera + thanh điều hướng màn ngoài Z Flip 5 (mặc định cạnh đáy ~120px = 16% chiều cao 748px!)
        val minTabPx = (36 * density).toInt().coerceAtMost((screenH * 0.20f).toInt().coerceAtLeast(32))
        val maxTabPx = (screenH * 0.23f).toInt().coerceAtLeast(minTabPx + 4)
        val fallbackBottomTab = (screenH * 0.162f).toInt().coerceIn(minTabPx, maxTabPx)
        val (gravity, widthPx, heightPx, edgeMode) = when {
            insetTop > insetBottom && insetTop > (24 * density).toInt() ->
                Quad(Gravity.TOP or Gravity.FILL_HORIZONTAL, WindowManager.LayoutParams.MATCH_PARENT, insetTop, 1)
            insetLeft > insetBottom && insetLeft > (24 * density).toInt() ->
                Quad(Gravity.START or Gravity.FILL_VERTICAL, insetLeft, WindowManager.LayoutParams.MATCH_PARENT, 2)
            insetRight > insetBottom && insetRight > (24 * density).toInt() ->
                Quad(Gravity.END or Gravity.FILL_VERTICAL, insetRight, WindowManager.LayoutParams.MATCH_PARENT, 3)
            else -> {
                val h = maxOf(insetBottom, fallbackBottomTab).coerceIn(minTabPx, maxTabPx)
                Quad(Gravity.BOTTOM or Gravity.FILL_HORIZONTAL, WindowManager.LayoutParams.MATCH_PARENT, h, 0)
            }
        }

        // Dùng TYPE_APPLICATION_OVERLAY + FLAG_NOT_TOUCHABLE:
        // - Che sạch phần app bên thứ 3 tràn xuống góc trái dưới thanh điều hướng & cụm camera thành nền đen AMOLED!
        // - Nằm DƯỚI thanh điều hướng hệ thống Samsung (TYPE_NAVIGATION_BAR) -> KHÔNG ảnh hưởng hiển thị & cảm ứng thanh điều hướng!
        val cornerExtraPx = (16 * density).toInt()
        val totalW = if (edgeMode == 2 || edgeMode == 3) widthPx + cornerExtraPx else widthPx
        val totalH = if (edgeMode == 0 || edgeMode == 1) heightPx + cornerExtraPx else heightPx

        val guardView = CoverSquareNavGuardView(overlayCtx, edgeMode, cornerExtraPx.toFloat(), density)
        val lp = WindowManager.LayoutParams(
            totalW,
            totalH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            x = 0
            y = 0
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }

        runCatching {
            wm.addView(guardView, lp)
            coverSquareGuardView = guardView
            coverSquareGuardWm = wm
            coverSquareGuardDisplayId = coverDisp.displayId
            coverSquareGuardRotation = rot
        }
    }

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)

    private fun hideCoverSquareGuardSync() {
        val v = coverSquareGuardView
        val wm = coverSquareGuardWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        coverSquareGuardView = null
        coverSquareGuardWm = null
        coverSquareGuardDisplayId = Display.INVALID_DISPLAY
        coverSquareGuardRotation = -1
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Pixdesk Cover & DeX Workspace",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Giữ phiên làm việc Pixdesk ổn định trên màn hình ngoài Flex Window và màn hình rời DeX"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "pixdesk_cover_workspace_channel"
        private const val NOTIFICATION_ID = 1009

        const val ACTION_START = "com.flipafk.hub.cover.START"
        const val ACTION_LAUNCH_COVER_ACTIVITY = "com.flipafk.hub.cover.LAUNCH_ACTIVITY"
        const val ACTION_SHOW_PRESENTATION = "com.flipafk.hub.cover.SHOW_PRESENTATION"
        const val ACTION_SHOW_DEX_PRESENTATION = "com.flipafk.hub.dex.SHOW_PRESENTATION"
        const val ACTION_HIDE_DEX_PRESENTATION = "com.flipafk.hub.dex.HIDE_PRESENTATION"
        const val ACTION_STOP = "com.flipafk.hub.cover.STOP"

        @Volatile
        var activeDexPresentation: DexDesktopHost? = null

        @Volatile
        var isDexPresentationShowing: Boolean = false

        @Volatile
        var isOverlayCursorActive: Boolean = false

        /** Thanh tác vụ DeX cố định (trên ứng dụng) đang do CoverWorkspaceService hiển thị. */
        @Volatile
        var isSystemTaskbarActive: Boolean = false

        /** Ứng dụng đang chạy ở chế độ phản chiếu (Smart View không cho ứng dụng chạy độc lập trên TV). */
        @Volatile
        var isMirrorModeActive: Boolean = false

        @Volatile
        var isCoverNavGuardPausedForBanking: Boolean = false
            private set

        fun setCoverNavGuardPausedForBanking(paused: Boolean) {
            isCoverNavGuardPausedForBanking = paused
            val svc = serviceInstanceRef?.get() ?: return
            svc.mainHandler.post {
                if (paused) {
                    svc.hideCoverSquareGuardSync()
                } else {
                    svc.syncDisplaysOnChange(force = true)
                }
            }
        }

        private var serviceInstanceRef: WeakReference<CoverWorkspaceService>? = null

        fun setOverlayMouseVisible(visible: Boolean, scale: Float = 1.0f, targetDisplayId: Int = Display.DEFAULT_DISPLAY) {
            val svc = serviceInstanceRef?.get() ?: return
            if (visible) svc.showOverlayMouseCursorInternal(scale, targetDisplayId)
            else svc.mainHandler.post { svc.hideOverlayMouseCursorSync() }
        }

        fun moveOverlayCursorBy(dxPx: Float, dyPx: Float): Pair<Float, Float>? {
            val svc = serviceInstanceRef?.get() ?: return null
            if (!isOverlayCursorActive) return null
            svc.overlayCursorX = (svc.overlayCursorX + dxPx).coerceIn(0f, (svc.overlayCursorW - 4).toFloat())
            svc.overlayCursorY = (svc.overlayCursorY + dyPx).coerceIn(0f, (svc.overlayCursorH - 4).toFloat())
            val x = svc.overlayCursorX
            val y = svc.overlayCursorY
            svc.mainHandler.post { svc.overlayCursorView?.setCursorPx(x, y) }
            return (x / svc.overlayCursorW.coerceAtLeast(1)) to (y / svc.overlayCursorH.coerceAtLeast(1))
        }

        fun setOverlayCursorNormalized(xNorm: Float, yNorm: Float): Pair<Float, Float>? {
            val svc = serviceInstanceRef?.get() ?: return null
            if (!isOverlayCursorActive) return null
            val nx = xNorm.coerceIn(0f, 1f)
            val ny = yNorm.coerceIn(0f, 1f)
            svc.overlayCursorX = (nx * (svc.overlayCursorW - 4).coerceAtLeast(1))
            svc.overlayCursorY = (ny * (svc.overlayCursorH - 4).coerceAtLeast(1))
            val x = svc.overlayCursorX
            val y = svc.overlayCursorY
            svc.mainHandler.post { svc.overlayCursorView?.setCursorPx(x, y) }
            return nx to ny
        }

        fun recenterOverlayCursor(): Pair<Float, Float>? {
            val svc = serviceInstanceRef?.get() ?: return null
            if (!isOverlayCursorActive) return null
            svc.overlayCursorX = svc.overlayCursorW * 0.5f
            svc.overlayCursorY = svc.overlayCursorH * 0.5f
            val x = svc.overlayCursorX
            val y = svc.overlayCursorY
            svc.mainHandler.post { svc.overlayCursorView?.setCursorPx(x, y) }
            return 0.5f to 0.5f
        }

        fun getOverlayCursorPx(): Pair<Float, Float>? {
            val svc = serviceInstanceRef?.get() ?: return null
            return svc.overlayCursorX to svc.overlayCursorY
        }

        fun pulseOverlayCursorClick() {
            val svc = serviceInstanceRef?.get() ?: return
            svc.mainHandler.post { svc.overlayCursorView?.pulseClick() }
        }

        fun startShowDexPresentation(context: Context) {
            val svcIntent = Intent(context, CoverWorkspaceService::class.java)
                .setAction(ACTION_SHOW_DEX_PRESENTATION)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svcIntent)
                } else {
                    context.startService(svcIntent)
                }
            }
        }

        fun notifyDexAppLaunched(extDisplay: Display, mirroredOnDefault: Boolean) {
            val svc = serviceInstanceRef?.get() ?: return
            svc.mainHandler.post { svc.hideDexForLaunchedApp(extDisplay, mirroredOnDefault) }
        }

        fun notifyDexAppLaunchedById(extDisplayId: Int, mirroredOnDefault: Boolean) {
            val svc = serviceInstanceRef?.get() ?: return
            svc.mainHandler.post {
                val disp = svc.displayManager.getDisplay(extDisplayId)
                    ?: svc.findActiveExternalDexDisplay()
                    ?: return@post
                svc.hideDexForLaunchedApp(disp, mirroredOnDefault)
            }
        }
    }
}

/**
 * Con trỏ Chuột PC phần cứng 120Hz chạy bằng Overlay (KHÔNG cần bật Trợ năng 'Pixdesk Quick Control'!)
 */
private class OverlayPcCursorView(context: Context) : View(context) {
    private var pxX = 960f
    private var pxY = 540f
    private var scale = 1.0f
    private var pulseAlpha = 0

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeJoin = Paint.Join.ROUND
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val arrowPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 38f)
        lineTo(10.5f, 28f)
        lineTo(19.5f, 44f)
        lineTo(25.5f, 40.5f)
        lineTo(16.5f, 24.5f)
        lineTo(31f, 24.5f)
        close()
    }

    fun setCursorPx(x: Float, y: Float) {
        if (pxX != x || pxY != y) {
            pxX = x
            pxY = y
            invalidate()
        }
    }

    fun updateScale(s: Float) {
        scale = s.coerceIn(0.75f, 1.5f)
        invalidate()
    }

    fun pulseClick() {
        pulseAlpha = 220
        invalidate()
        postDelayed({
            pulseAlpha = 0
            invalidate()
        }, 140L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.translate(pxX, pxY)
        canvas.scale(scale, scale)
        if (pulseAlpha > 0) {
            ripplePaint.alpha = pulseAlpha
            canvas.drawCircle(5f, 5f, 13f, ripplePaint)
        }
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
        canvas.restore()
    }
}

/**
 * Lớp mặt nạ AMOLED thuần đen tạo khối hình vuông vức cho MỌI ứng dụng đang chạy trên Màn hình ngoài Flex Window:
 * - Chặn tuyệt đối ứng dụng chạy hiển thị tràn xuống góc trái dưới thanh điều hướng & cụm camera!
 * - Nằm dưới thanh điều hướng hệ thống (TYPE_APPLICATION_OVERLAY + FLAG_NOT_TOUCHABLE) nên KHÔNG ảnh hưởng thanh điều hướng!
 */
private class CoverSquareNavGuardView(
    context: Context,
    private val edgeMode: Int, // 0=bottom, 1=top, 2=left, 3=right
    private val cornerFilletPx: Float,
    density: Float
) : View(context) {
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2EFFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = (1f * density).coerceAtLeast(1f)
    }
    private val filletPath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = cornerFilletPx.coerceAtMost(minOf(w, h) * 0.45f)

        when (edgeMode) {
            0 -> {
                // Dải đáy thuần đen + 2 góc bo cong ôm gọn khung vuông ứng dụng phía trên
                val baseTop = r
                canvas.drawRect(0f, baseTop, w, h, blackPaint)
                // Góc bo trái dưới của khối vuông
                filletPath.reset()
                filletPath.moveTo(0f, 0f)
                filletPath.lineTo(0f, baseTop)
                filletPath.lineTo(r, baseTop)
                filletPath.arcTo(android.graphics.RectF(0f, baseTop - 2f * r, 2f * r, baseTop), 90f, 90f, false)
                filletPath.close()
                canvas.drawPath(filletPath, blackPaint)
                // Góc bo phải dưới của khối vuông
                filletPath.reset()
                filletPath.moveTo(w, 0f)
                filletPath.lineTo(w, baseTop)
                filletPath.lineTo(w - r, baseTop)
                filletPath.arcTo(android.graphics.RectF(w - 2f * r, baseTop - 2f * r, w, baseTop), 90f, -90f, false)
                filletPath.close()
                canvas.drawPath(filletPath, blackPaint)
                // Đường viền mảnh sang trọng phân tách khối vuông với vùng điều hướng đen
                canvas.drawLine(r, baseTop, w - r, baseTop, rimPaint)
            }
            1 -> {
                val baseBottom = h - r
                canvas.drawRect(0f, 0f, w, baseBottom, blackPaint)
                canvas.drawLine(r, baseBottom, w - r, baseBottom, rimPaint)
            }
            2 -> {
                val baseRight = w - r
                canvas.drawRect(0f, 0f, baseRight, h, blackPaint)
                canvas.drawLine(baseRight, r, baseRight, h - r, rimPaint)
            }
            else -> {
                val baseLeft = r
                canvas.drawRect(baseLeft, 0f, w, h, blackPaint)
                canvas.drawLine(baseLeft, r, baseLeft, h - r, rimPaint)
            }
        }
    }
}
