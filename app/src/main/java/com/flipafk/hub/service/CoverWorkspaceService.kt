package com.flipafk.hub.service

import com.flipafk.hub.fold.DisplayChangeFilter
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
import android.content.pm.ServiceInfo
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
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.lang.ref.WeakReference
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.cover.CoverComposePresentation
import com.flipafk.hub.cover.CoverScreenRotator
import com.flipafk.hub.cover.CoverTaskGuard
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.dex.ExternalDisplayManager
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground Service duy trì liên tục cả 2 chế độ màn phụ trên Galaxy Z Flip 5:
 * 1. Màn hình ngoài Flex Window (CoverActivity / CoverComposePresentation với TYPE_APPLICATION_OVERLAY)
 * 2. Con trỏ của bàn di chuột trên màn rời; bản thân DeX do DexbEngineManager lo.
 */
class CoverWorkspaceService : Service() {

    private lateinit var displayManager: DisplayManager
    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeJob: Job? = null

    private var coverPresentation: CoverComposePresentation? = null
    private var attachedCoverDisplayId: Int? = null

    private var overlayCursorView: OverlayPcCursorView? = null
    private var overlayCursorWm: WindowManager? = null
    private var overlayCursorDisplayId: Int = Display.DEFAULT_DISPLAY
    private var overlayCursorW: Int = 1920
    private var overlayCursorH: Int = 1080
    @Volatile private var overlayCursorX: Float = 960f
    @Volatile private var overlayCursorY: Float = 540f
    private var listenerRegistered = false
    private var wakeReceiverRegistered = false
    private var packageInstallReceiverRegistered = false
    private var wasCoverAwakeInService = false

    private var lastDisplayTopologySig: String = ""
    private val debouncedDisplaySyncRunnable = Runnable { syncDisplaysOnChange(force = false) }
    private val a11yGuardRestoreMonitorRunnable = object : Runnable {
        override fun run() {
            // Tối ưu nhiệt V1.2.1: CHỈ chạy theo dõi khi thực sự đang tạm ẩn Trợ năng -> 0 đánh thức CPU khi nhàn rỗi!
            if (AccessibilityGuardManager.state.value.isTemporarilySuspended) {
                AccessibilityGuardManager.checkAndAutoRestoreWhenAppLeftAsync(this@CoverWorkspaceService)
                mainHandler.postDelayed(this, 6_000L)
            }
        }
    }

    /** Cài hoặc cập nhật ứng dụng thì lưới ứng dụng phải nạp lại. */
    private val packageInstallReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = appRepository.invalidateAppCache()
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_OFF) {
                // Tối ưu nhiệt & pin V1.2.1: Tạm dừng toàn bộ bộ đếm & cảm biến bản lề khi màn hình tắt!
                mainHandler.removeCallbacks(a11yGuardRestoreMonitorRunnable)
                DeviceFoldStateMachine.onScreenPowerChanged(isScreenOn = false)
                if (AccessibilityGuardManager.state.value.isTemporarilySuspended) {
                    AccessibilityGuardManager.checkAndAutoRestoreWhenAppLeftAsync(this@CoverWorkspaceService)
                }
            } else if (action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT) {
                DeviceFoldStateMachine.onScreenPowerChanged(isScreenOn = true)
                if (AccessibilityGuardManager.state.value.isTemporarilySuspended) {
                    AccessibilityGuardManager.checkAndAutoRestoreWhenAppLeftAsync(this@CoverWorkspaceService)
                    mainHandler.removeCallbacks(a11yGuardRestoreMonitorRunnable)
                    mainHandler.postDelayed(a11yGuardRestoreMonitorRunnable, 4_000L)
                }
                mainHandler.postDelayed({ launchCoverDefaultOnWakeIfNeeded() }, 150L)
            }
        }
    }

    private val displayChanges = DisplayChangeFilter()

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            DeviceFoldStateMachine.evaluateNow("svc_added_$displayId")
            ExternalDisplayManager.refreshNow("svc_added_$displayId")
            scheduleDisplaySync(force = true)
        }
        override fun onDisplayRemoved(displayId: Int) {
            displayChanges.forget(displayId)
            DeviceFoldStateMachine.evaluateNow("svc_removed_$displayId")
            ExternalDisplayManager.refreshNow("svc_removed_$displayId")
            scheduleDisplaySync(force = true)
        }
        override fun onDisplayChanged(displayId: Int) {
            if (!displayChanges.changed(displayManager, displayId)) return
            ExternalDisplayManager.refreshNow("svc_changed_$displayId")
            if (displayId == overlayCursorDisplayId && displayId != Display.DEFAULT_DISPLAY) {
                syncOverlayCursorMetricsFor(displayId)
            }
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

    private fun startForegroundSafe(statusText: String) {
        runCatching {
            val notif = buildNotification(statusText)
            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notif, fgType)
        }
    }

    override fun onCreate() {
        super.onCreate()
        serviceInstanceRef = WeakReference(this)
        com.flipafk.hub.cover.CoverHomeGuard.start(this)
        CoverScreenRotator.start(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        appRepository = AppRepository(applicationContext)
        runCatching { appRepository.loadPixdeskSettings() }
        quickActions = QuickActionsController(applicationContext)
        runCatching { AccessibilityGuardManager.init(applicationContext) }
        runCatching { SnapdragonThermalRamGovernor.start(applicationContext) }
        runCatching { DeviceFoldStateMachine.start(applicationContext) }
        runCatching { DeviceFoldStateMachine.registerRestoreInnerCallback(serviceRestoreInnerCallback) }
        runCatching { ExternalDisplayManager.start(applicationContext) }
        runCatching { createChannel() }
        if (!listenerRegistered) {
            runCatching {
                displayManager.registerDisplayListener(displayListener, mainHandler)
                listenerRegistered = true
            }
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
        if (!packageInstallReceiverRegistered) {
            val pkgFilter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(packageInstallReceiver, pkgFilter, Context.RECEIVER_EXPORTED)
                } else {
                    registerReceiver(packageInstallReceiver, pkgFilter)
                }
                packageInstallReceiverRegistered = true
            }
        }
        if (AccessibilityGuardManager.state.value.isTemporarilySuspended) {
            mainHandler.postDelayed(a11yGuardRestoreMonitorRunnable, 4_000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopCoverWorkspace()
            return START_NOT_STICKY
        }
        // V1.3.2: Nếu người dùng đã TẮT Pixdesk -> tuyệt đối không giữ dịch vụ chạy ngầm!
        if (!AppRepository.settingsFlow.value.pixdeskEnabled) {
            stopCoverWorkspace()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_LAUNCH_COVER_ACTIVITY -> {
                startForegroundSafe("Đang định tuyến Cover Workspace lên màn ngoài")
                runCatching { routeToCoverDisplay(preferActivity = true) }
            }
            ACTION_SHOW_PRESENTATION -> {
                startForegroundSafe("Đang hiển thị Cover Presentation màn ngoài")
                runCatching { routeToCoverDisplay(preferActivity = false) }
            }
            ACTION_SHOW_DEX_PRESENTATION -> {
                startForegroundSafe("DexB · Desktop One UI trên màn hình ngoài")
                // V1.5.0: Thay thế hoàn toàn DeX Overlay cũ bằng DexB 1.6 Engine (Samsung One UI Desktop thật 100%!)
                runCatching {
                    val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext)
                    dexb.exiting = false
                    val extId = dexb.uiState.value.selectedDisplayId.takeIf { it > 0 }
                        ?: dexb.screens().firstOrNull()?.displayId
                    if (dexb.isReady && extId != null && extId > 0) {
                        dexb.ensureDesktop(extId)
                    } else {
                        val openIntent = Intent(this, MainActivity::class.java).apply {
                            setAction(MainActivity.ACTION_OPEN_DEXB_PANEL)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        startActivity(openIntent)
                    }
                }
            }
            else -> {
                startForegroundSafe("Giữ ổn định màn ngoài Flex & DeX khi gập/mở")
                runCatching { syncDisplaysOnChange(force = true) }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        CoverScreenRotator.stop(applicationContext)
        DeviceFoldStateMachine.unregisterRestoreInnerCallback(serviceRestoreInnerCallback)
        ExternalDisplayManager.revertGeometryImmediately("service_destroy")
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        if (listenerRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            listenerRegistered = false
        }
        if (wakeReceiverRegistered) {
            runCatching { unregisterReceiver(screenWakeReceiver) }
            wakeReceiverRegistered = false
        }
        if (packageInstallReceiverRegistered) {
            runCatching { unregisterReceiver(packageInstallReceiver) }
            packageInstallReceiverRegistered = false
        }
        dismissCoverPresentation()
        ExternalDisplayManager.revertGeometryImmediately("service_stop")
        hideOverlayMouseCursorSync()
        serviceInstanceRef?.clear()
        serviceInstanceRef = null
        CoverSessionStore.setServiceStatus(running = false, coverDisplayId = null, presentationShowing = false)
        super.onDestroy()
    }

    private fun stopCoverWorkspace() {
        CoverScreenRotator.stop(applicationContext)
        if (listenerRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            listenerRegistered = false
        }
        if (wakeReceiverRegistered) {
            runCatching { unregisterReceiver(screenWakeReceiver) }
            wakeReceiverRegistered = false
        }
        if (packageInstallReceiverRegistered) {
            runCatching { unregisterReceiver(packageInstallReceiver) }
            packageInstallReceiverRegistered = false
        }
        dismissCoverPresentation()
        ExternalDisplayManager.revertGeometryImmediately("service_stop")
        hideOverlayMouseCursorSync()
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

    private fun syncDisplaysOnChange(force: Boolean = false) {
        val topologySig = displayManager.displays.joinToString("|") { "${it.displayId}:${it.state}" }
        if (!force && topologySig == lastDisplayTopologySig) return
        lastDisplayTopologySig = topologySig

        val settings = AppRepository.settingsFlow.value
        val cover = findActiveCoverDisplay()
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val isNowFoldedAwake = cover != null && (defaultDisp == null || defaultDisp.state != Display.STATE_ON)

        CoverScreenRotator.onCover(
            applicationContext, cover?.displayId.takeIf { isNowFoldedAwake },
            unfolded = defaultDisp?.state == Display.STATE_ON
        )
        if (!isNowFoldedAwake) {
            dismissCoverPresentation()
        } else {
            if (!wasCoverAwakeInService && settings.pixdeskEnabled && (settings.replaceSamsungCoverHome || settings.autoMoveToCoverEnabled)) {
                launchCoverDefaultOnWakeIfNeeded()
            }
        }
        wasCoverAwakeInService = isNowFoldedAwake

        // V1.5.0: Mọi phiên xuất DeX (HDMI/USB-C & Phản chiếu TV Smart View) do DexbEngineManager
        // đảm nhiệm 100% chuẩn Samsung One UI Desktop — TUYỆT ĐỐI không gắn lớp phủ DeX cũ gây đè/xung đột!
        // Con trỏ của bàn di chuột nằm trên desktop đang chạy: chỉ gỡ khi màn đó đã mất.
        if (overlayCursorDisplayId == Display.DEFAULT_DISPLAY || displayManager.getDisplay(overlayCursorDisplayId) == null) {
            hideOverlayMouseCursorSync()
        }
        runCatching { com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext).changed() }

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
        // Nếu Pixdesk (MainActivity hoặc CoverActivity) đang hiển thị sẵn ở tiền cảnh -> không mở chồng CoverActivity gây lắc cảnh!
        val fgAct = CoverAppLauncher.getForegroundActivity()
        if (fgAct != null && !fgAct.isFinishing && !fgAct.isDestroyed) return

        val cover = findActiveCoverDisplay() ?: return
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val isFolded = defaultDisp == null || defaultDisp.state != Display.STATE_ON
        if (!isFolded) return

        val coverId = cover.displayId
        // Màn sáng sinh ra vài sự kiện liền nhau: chỉ xử lý sự kiện cuối.
        wakeJob?.cancel()
        wakeJob = serviceScope.launch {
            delay(140L)
            val keepApp = withContext(Dispatchers.IO) { CoverTaskGuard.shouldKeepUserApp(applicationContext, coverId) }
            if (!keepApp && findActiveCoverDisplay()?.displayId == coverId) openPixdeskOnCover(coverId)
        }
    }

    private fun openPixdeskOnCover(coverId: Int) {
        CoverSessionStore.selectTab(CoverTab.APPS)
        val intent = Intent(this, CoverActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
        }
        val options = ActivityOptions.makeCustomAnimation(this, 0, 0).apply { launchDisplayId = coverId }
        val started = runCatching { startActivity(intent, options.toBundle()) }.isSuccess
        if (!started && WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.launchCoverActivityOnDisplayAsync(coverId)
        }
    }

    private fun routeToCoverDisplay(preferActivity: Boolean) {
        val cover = findActiveCoverDisplay()
        if (cover == null) {
            CoverSessionStore.setSystemBlockMessage(
                "Màn hình ngoài Flex Window đang tắt (máy đang mở màn trong). Hãy gập Z Flip 5 rồi mở Pixdesk từ widget Pixdesk màn ngoài hoặc Good Lock → MultiStar."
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
                "One UI hạn chế Presentation nền trên màn ngoài (${ex.javaClass.simpleName}). Hãy thêm widget Pixdesk màn ngoài hoặc bật Good Lock → MultiStar → Launcher Widget."
            )
            false
        }

        CoverSessionStore.setServiceStatus(
            running = true,
            coverDisplayId = coverDisplay.displayId,
            presentationShowing = shown
        )
    }

    @Suppress("DEPRECATION")
    private fun syncOverlayCursorMetricsFor(displayId: Int) {
        val disp = displayManager.getDisplay(displayId) ?: return
        val dm = DisplayMetrics()
        runCatching { disp.getRealMetrics(dm) }
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            overlayCursorW = dm.widthPixels
            overlayCursorH = dm.heightPixels
            overlayCursorX = overlayCursorX.coerceIn(0f, (overlayCursorW - 1).toFloat())
            overlayCursorY = overlayCursorY.coerceIn(0f, (overlayCursorH - 1).toFloat())
        }
    }


    @Suppress("DEPRECATION")
    private fun showOverlayMouseCursorInternal(scale: Float, targetDisplayId: Int) {
        mainHandler.post {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) return@post
            // V1.2.1: TUYỆT ĐỐI KHÔNG vẽ con trỏ lên màn hình điện thoại (Display #0) hay màn ngoài Flex!
            if (targetDisplayId == Display.DEFAULT_DISPLAY || targetDisplayId == Display.INVALID_DISPLAY) {
                hideOverlayMouseCursorSync()
                return@post
            }
            val disp = displayManager.getDisplay(targetDisplayId)
            val presIds = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .map { it.displayId }
                .toSet()
            if (disp == null || !DisplayProfile.isRealExternalDisplay(disp, presIds)) {
                hideOverlayMouseCursorSync()
                return@post
            }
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

    private fun dismissCoverPresentation() {
        runCatching { coverPresentation?.dismiss() }
        coverPresentation = null
        attachedCoverDisplayId = null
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
        const val ACTION_STOP = "com.flipafk.hub.cover.STOP"

        @Volatile
        var activeDexPlacement: DexWindowPlacement = DexWindowPlacement.FLOATING



        @Volatile
        var isOverlayCursorActive: Boolean = false




        private var serviceInstanceRef: WeakReference<CoverWorkspaceService>? = null

        fun setOverlayMouseVisible(visible: Boolean, scale: Float = 1.0f, targetDisplayId: Int = Display.DEFAULT_DISPLAY) {
            val svc = serviceInstanceRef?.get() ?: return
            if (visible) svc.showOverlayMouseCursorInternal(scale, targetDisplayId)
            else svc.mainHandler.post { svc.hideOverlayMouseCursorSync() }
        }

        fun moveOverlayCursorBy(dxPx: Float, dyPx: Float): Pair<Float, Float>? {
            val svc = serviceInstanceRef?.get() ?: return null
            if (!isOverlayCursorActive) return null
            val maxX = (svc.overlayCursorW - 1).coerceAtLeast(1).toFloat()
            val maxY = (svc.overlayCursorH - 1).coerceAtLeast(1).toFloat()
            svc.overlayCursorX = (svc.overlayCursorX + dxPx).coerceIn(0f, maxX)
            svc.overlayCursorY = (svc.overlayCursorY + dyPx).coerceIn(0f, maxY)
            val x = svc.overlayCursorX
            val y = svc.overlayCursorY
            svc.mainHandler.post { svc.overlayCursorView?.setCursorPx(x, y) }
            return (x / maxX) to (y / maxY)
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
