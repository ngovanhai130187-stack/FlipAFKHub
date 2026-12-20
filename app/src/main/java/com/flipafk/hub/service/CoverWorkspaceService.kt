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
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.cover.CoverComposePresentation
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.DexDesktopHost
import com.flipafk.hub.dex.DexPcPresentation
import com.flipafk.hub.dex.DexWindowOverlayHost
import com.flipafk.hub.model.DisplayProfile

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
    private var listenerRegistered = false
    private var wakeReceiverRegistered = false
    private var wasCoverAwakeInService = false
    private var lastDisplayTopologySig: String = ""
    private val debouncedDisplaySyncRunnable = Runnable { syncDisplaysOnChange(force = false) }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT) {
                mainHandler.postDelayed({ launchCoverDefaultOnWakeIfNeeded() }, 150L)
            }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = scheduleDisplaySync(force = true)
        override fun onDisplayRemoved(displayId: Int) = scheduleDisplaySync(force = true)
        override fun onDisplayChanged(displayId: Int) = scheduleDisplaySync(force = false)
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
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        appRepository = AppRepository(applicationContext)
        appRepository.loadPixdeskSettings()
        quickActions = QuickActionsController(applicationContext)
        createChannel()
        if (!listenerRegistered) {
            displayManager.registerDisplayListener(displayListener, mainHandler)
            listenerRegistered = true
        }
        if (!wakeReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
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
                startForeground(NOTIFICATION_ID, buildNotification("Pixdesk DeX đang chạy trên màn hình rời"))
                showDexPresentationOnExternal()
            }
            ACTION_HIDE_DEX_PRESENTATION -> {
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
        } else if (!wasCoverAwakeInService && settings.pixdeskEnabled && (settings.replaceSamsungCoverHome || settings.autoMoveToCoverEnabled)) {
            launchCoverDefaultOnWakeIfNeeded()
        }
        wasCoverAwakeInService = isNowFoldedAwake

        val ext = findActiveExternalDexDisplay()
        if (ext == null) {
            dismissDexPresentation()
        } else {
            if (settings.pixdeskEnabled && settings.autoStartDesktopOnPlug && attachedDexDisplayId != ext.displayId && Settings.canDrawOverlays(this)) {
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
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
                    runCatching { startActivity(intent, opts.toBundle()) }
                } else {
                    runCatching { startActivity(intent) }
                }
                if (WirelessAdbEngine.isConnected()) {
                    WirelessAdbEngine.launchCoverActivityOnDisplayAsync(coverId)
                }
            }
        }, 160L)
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
                    val innerIntent = Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(MainActivity.EXTRA_FORCE_INNER, true)
                    }
                    runCatching { startActivity(innerIntent) }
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

        // Tier 1: DexPcPresentation (đã sửa lỗi NPE insetsController gọi trước setContentView)
        var tier1Error: Throwable? = null
        val tier1Host = runCatching {
            val pres = DexPcPresentation(
                hostContext = this,
                externalDisplay = ext,
                appRepository = appRepository,
                quickActions = quickActions,
                useOverlayWindowType = true,
                onAppLaunchedHidePresentation = { dismissDexPresentation() },
                onExitDesktop = { dismissDexPresentation() }
            )
            pres.show()
            pres
        }.onFailure { tier1Error = it }.getOrNull()

        if (tier1Host != null) {
            attachDexHost(tier1Host, ext.displayId)
            return
        }

        // Tier 2 (Chống màn hình đen 100%): Gắn thẳng View Desktop bằng WindowManager.addView() qua WindowContext
        var tier2Error: Throwable? = null
        val tier2Host = runCatching {
            val overlayHost = DexWindowOverlayHost(
                hostContext = this,
                externalDisplay = ext,
                appRepository = appRepository,
                quickActions = quickActions,
                onAppLaunchedHidePresentation = { dismissDexPresentation() },
                onExitDesktop = { dismissDexPresentation() }
            )
            overlayHost.show()
            overlayHost
        }.onFailure { tier2Error = it }.getOrNull()

        if (tier2Host != null) {
            attachDexHost(tier2Host, ext.displayId)
            return
        }

        // Tier 3: Mở thẳng DexDesktopActivity lên màn hình rời nếu cả Presentation & Overlay đều bị One UI chặn
        val launchedActivity = CoverAppLauncher.launchDexDesktopOnDisplay(this, ext.displayId, allowFallbackToCurrent = false)
        if (!launchedActivity) {
            val detail = (tier2Error ?: tier1Error)?.let {
                "${it.javaClass.simpleName}: ${it.message?.take(60).orEmpty()}"
            } ?: "Không rõ"
            mainHandler.post {
                Toast.makeText(this, "Lỗi xuất DeX nền ($detail)", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun attachDexHost(host: DexDesktopHost, displayId: Int) {
        dexPresentation = host
        attachedDexDisplayId = displayId
        activeDexPresentation = host
        isDexPresentationShowing = true
        FlipControlAccessibilityService.notifyDexPresentationVisibilityChanged()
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
    }
}
