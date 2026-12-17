package com.flipafk.hub.service

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import androidx.core.app.NotificationCompat
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.cover.CoverComposePresentation
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.QuickActionsController

/**
 * Foreground Service duy trì phiên làm việc liên tục trên màn hình ngoài (Flex Window) của Galaxy Z Flip 5:
 * - Lắng nghe DisplayManager.DisplayListener khi gập/mở máy theo thời gian thực
 * - Tự gắn CoverComposePresentation (Jetpack Compose) hoặc định tuyến CoverActivity lên màn hình ngoài khi phát hiện cover display hoạt động
 * - Giữ tiến trình ổn định, đồng bộ trạng thái qua CoverSessionStore không bị reset khi gập/mở
 */
class CoverWorkspaceService : Service() {

    private lateinit var displayManager: DisplayManager
    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private val mainHandler = Handler(Looper.getMainLooper())

    private var coverPresentation: CoverComposePresentation? = null
    private var attachedDisplayId: Int? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = syncCoverDisplayAttachment()
        override fun onDisplayRemoved(displayId: Int) = syncCoverDisplayAttachment()
        override fun onDisplayChanged(displayId: Int) = syncCoverDisplayAttachment()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCoverWorkspace()
                return START_NOT_STICKY
            }
            ACTION_LAUNCH_COVER_ACTIVITY -> {
                startForeground(NOTIFICATION_ID, buildNotification("Đang chạy trên màn ngoài Flex"))
                displayManager.registerDisplayListener(displayListener, mainHandler)
                routeToCoverDisplay(preferActivity = true)
            }
            ACTION_SHOW_PRESENTATION -> {
                startForeground(NOTIFICATION_ID, buildNotification("Đang hiển thị Cover Presentation"))
                displayManager.registerDisplayListener(displayListener, mainHandler)
                routeToCoverDisplay(preferActivity = false)
            }
            else -> {
                startForeground(NOTIFICATION_ID, buildNotification("Giữ ổn định phiên màn ngoài Flex Window"))
                displayManager.registerDisplayListener(displayListener, mainHandler)
                syncCoverDisplayAttachment()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        dismissPresentation()
        CoverSessionStore.setServiceStatus(running = false, coverDisplayId = null, presentationShowing = false)
        super.onDestroy()
    }

    private fun stopCoverWorkspace() {
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        dismissPresentation()
        CoverSessionStore.setServiceStatus(running = false, coverDisplayId = null, presentationShowing = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Suppress("DEPRECATION")
    private fun findActiveCoverDisplay(): Display? {
        return displayManager.displays.firstOrNull { disp ->
            if (disp.displayId == Display.DEFAULT_DISPLAY || disp.state == Display.STATE_OFF) {
                return@firstOrNull false
            }
            val dm = DisplayMetrics()
            runCatching { disp.getRealMetrics(dm) }
            val minPx = minOf(dm.widthPixels, dm.heightPixels)
            val maxPx = maxOf(dm.widthPixels, dm.heightPixels)
            val ratio = if (minPx > 0) maxPx.toFloat() / minPx.toFloat() else 1f
            val nameLower = disp.name.lowercase()
            (maxPx in 360..1120 && ratio <= 1.38f) ||
                nameLower.contains("cover") ||
                nameLower.contains("built-in") ||
                nameLower.contains("sub")
        }
    }

    private fun syncCoverDisplayAttachment() {
        val cover = findActiveCoverDisplay()
        if (cover == null) {
            dismissPresentation()
            CoverSessionStore.setServiceStatus(running = true, coverDisplayId = null, presentationShowing = false)
            return
        }
        // Khi phát hiện màn hình ngoài đang bật, cập nhật trạng thái sẵn sàng
        CoverSessionStore.setServiceStatus(
            running = true,
            coverDisplayId = cover.displayId,
            presentationShowing = coverPresentation?.isShowing == true
        )
    }

    private fun routeToCoverDisplay(preferActivity: Boolean) {
        val cover = findActiveCoverDisplay()
        if (cover == null) {
            CoverSessionStore.setSystemBlockMessage(
                "Chưa phát hiện màn hình ngoài Flex Window đang sáng. Hãy gập máy Z Flip 5 hoặc mở Pixdesk từ Widget / Good Lock MultiStar ở màn ngoài."
            )
            CoverSessionStore.setServiceStatus(running = true, coverDisplayId = null, presentationShowing = false)
            return
        }

        if (preferActivity && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            dismissPresentation()
            val intent = Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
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

        // Thử hiển thị qua CoverComposePresentation trực tiếp trên màn ngoài
        showPresentationOn(cover)
    }

    private fun showPresentationOn(coverDisplay: Display) {
        if (attachedDisplayId == coverDisplay.displayId && coverPresentation?.isShowing == true) return
        dismissPresentation()

        val shown = runCatching {
            val pres = CoverComposePresentation(
                hostContext = this,
                coverDisplay = coverDisplay,
                appRepository = appRepository,
                quickActions = quickActions,
                onExpandToInnerScreen = {
                    dismissPresentation()
                    val innerIntent = Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(MainActivity.EXTRA_FORCE_INNER, true)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val opts = ActivityOptions.makeBasic().apply { launchDisplayId = Display.DEFAULT_DISPLAY }
                        runCatching { startActivity(innerIntent, opts.toBundle()) }
                    } else {
                        runCatching { startActivity(innerIntent) }
                    }
                },
                onClosePresentation = { dismissPresentation() }
            )
            pres.show()
            coverPresentation = pres
            attachedDisplayId = coverDisplay.displayId
            true
        }.getOrElse { ex ->
            CoverSessionStore.setSystemBlockMessage(
                "One UI chặn hiển thị Presentation trực tiếp lên màn ngoài (${ex.javaClass.simpleName}). Hãy thêm Pixdesk vào Good Lock → MultiStar → Launcher Widget để mở trực tiếp trên Flex Window."
            )
            false
        }

        CoverSessionStore.setServiceStatus(
            running = true,
            coverDisplayId = coverDisplay.displayId,
            presentationShowing = shown
        )
    }

    private fun dismissPresentation() {
        runCatching { coverPresentation?.dismiss() }
        coverPresentation = null
        attachedDisplayId = null
    }

    private fun buildNotification(statusText: String): Notification {
        val openCoverIntent = PendingIntent.getService(
            this, 10,
            Intent(this, CoverWorkspaceService::class.java).setAction(ACTION_LAUNCH_COVER_ACTIVITY),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openInnerIntent = PendingIntent.getActivity(
            this, 11,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_FORCE_INNER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 12,
            Intent(this, CoverWorkspaceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Pixdesk Flex Window")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openInnerIntent)
            .addAction(0, "Mở màn ngoài", openCoverIntent)
            .addAction(0, "Tắt phiên", stopIntent)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Pixdesk Cover Workspace",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Giữ phiên làm việc Pixdesk ổn định trên màn hình ngoài Flex Window khi gập/mở máy"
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
        const val ACTION_STOP = "com.flipafk.hub.cover.STOP"
    }
}
