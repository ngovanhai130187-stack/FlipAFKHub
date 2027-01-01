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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.Dexb2Container

/**
 * Foreground Service (`specialUse`) theo dõi sự kiện `DisplayManager` thực tế
 * để giữ tiến trình sống chờ quy tắc Tự động hóa, và đóng phiên DeX khi người dùng đóng app.
 */
class DisplayMonitorService : Service(), DisplayManager.DisplayListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

        connectWhenDisplayPresent()
        // Hệ thống dựng lại dịch vụ sau khi thu hồi bộ nhớ (intent == null): AutomationRepository tự dừng nếu không cần nữa.
        return START_STICKY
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

    /** Kết nối sẵn bộ điều khiển; việc mở DeX do quy tắc trong AutomationRepository quyết định. */
    private fun connectWhenDisplayPresent() {
        val container = Dexb2Container.get(applicationContext)
        container.displayRepository.refreshDisplays()
        if (container.displayRepository.state.value.connectedDisplays.isEmpty()) return
        if (!container.dexControllerRepository.state.value.isControllerReady) {
            container.tryAutoConnectPreferredBackend()
        }
    }

    override fun onDisplayAdded(displayId: Int) = connectWhenDisplayPresent()

    override fun onDisplayChanged(displayId: Int) = Unit

    // Dọn phiên khi rút cáp do DexControllerRepository lo, dựa trên đúng màn đang xuất.
    override fun onDisplayRemoved(displayId: Int) = Unit

    /** Vuốt Pixdesk khỏi đa nhiệm: đóng phiên DeX, nhưng vẫn chờ cắm màn nếu người dùng bật tự động. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // Android gọi hàm này cho mọi cửa sổ của Pixdesk vừa đóng, kể cả Lái xe và Cài đặt DeX.
        if (!closesSession(rootIntent?.component?.className, MainActivity.lastDisplayId)) return
        val container = Dexb2Container.get(applicationContext)
        serviceScope.launch {
            val keepWatching = container.preferencesDataStore.current().autoOpenDexEnabled ||
                container.displayRepository.observeSavedProfiles().first().any { it.autoLaunchDex }
            container.dexControllerRepository.stopDesktopIfRunning()
            if (!keepWatching) stopSelf()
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

        /** Màn ngoài của Z Flip. */
        private const val COVER_DISPLAY = 1

        /** Chỉ vuốt bỏ màn chính Pixdesk trên điện thoại mới là muốn dừng DeX. */
        internal fun closesSession(closedActivity: String?, mainDisplayId: Int): Boolean =
            closedActivity == MainActivity::class.java.name && mainDisplayId <= COVER_DISPLAY
    }
}
