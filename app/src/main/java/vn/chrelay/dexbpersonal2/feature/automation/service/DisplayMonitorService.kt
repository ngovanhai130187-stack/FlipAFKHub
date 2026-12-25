package vn.chrelay.dexbpersonal2.feature.automation.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.flipafk.hub.MainActivity
import com.flipafk.hub.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.Dexb2Container

/**
 * Foreground Service (`specialUse`) theo dõi sự kiện `DisplayManager` thực tế
 * để thực thi quy tắc trong Trung tâm Tự động hóa (Module F) và dọn phiên sạch khi rút cáp / đóng app.
 */
class DisplayMonitorService : Service(), DisplayManager.DisplayListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var attemptedDisplayId: Int = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Giám sát màn hình ngoài (DexB Personal 2.0)",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        runCatching {
            getSystemService(DisplayManager::class.java).registerDisplayListener(this, mainHandler)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = Dexb2Container.get(applicationContext)
        val isRunning = container.dexControllerRepository.state.value.isDesktopRunning
        val text = if (isRunning) {
            "Đang vận hành Samsung One UI Desktop trên màn hình ngoài."
        } else {
            "Đang lắng nghe màn hình ngoài & quy tắc tự động hóa."
        }
        val notice = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notice)
        }

        evaluateConnectedDisplays()
        return START_NOT_STICKY
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_DEXB_PANEL
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_dexb_desktop)
            .setContentTitle("DexB Personal 2.0")
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun evaluateConnectedDisplays() {
        val container = Dexb2Container.get(applicationContext)
        container.displayRepository.refreshDisplays()
        val displays = container.displayRepository.state.value.connectedDisplays
        if (displays.isEmpty()) return
        val target = displays.first()
        if (container.dexControllerRepository.state.value.activeOutputDisplayId == target.displayId) return
        if (!container.dexControllerRepository.state.value.isControllerReady) {
            // Tự kết nối lại Wireless ADB / Shizuku ngay khi cắm cáp để tự động thoát chế độ phản chiếu!
            container.tryAutoConnectPreferredBackend()
            return
        }
        if (target.displayId == attemptedDisplayId) return

        attemptedDisplayId = target.displayId
        serviceScope.launch {
            if (!container.preferencesDataStore.current().autoOpenDexEnabled) return@launch
            container.automationRepository.evaluateOnDisplayConnected(target)
        }
    }

    override fun onDisplayAdded(displayId: Int) = evaluateConnectedDisplays()

    override fun onDisplayChanged(displayId: Int) = Unit

    override fun onDisplayRemoved(displayId: Int) {
        if (attemptedDisplayId == displayId) attemptedDisplayId = -1
        // Gập/mở Z Flip 5 cũng báo gỡ màn trong/màn ngoài, và đóng màn ảo cũng báo gỡ màn:
        // chỉ dọn phiên khi đúng màn rời đang xuất DeX bị ngắt.
        val container = Dexb2Container.get(applicationContext)
        if (container.dexControllerRepository.state.value.activeOutputDisplayId != displayId) return
        serviceScope.launch {
            container.automationRepository.evaluateOnDisplayDisconnected(displayId)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val container = Dexb2Container.get(applicationContext)
        serviceScope.launch {
            container.dexControllerRepository.endSession(exiting = true)
            stopSelf()
        }
    }

    override fun onDestroy() {
        runCatching {
            getSystemService(DisplayManager::class.java).unregisterDisplayListener(this)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "dexb2_monitor"
        private const val NOTIF_ID = 409
    }
}
