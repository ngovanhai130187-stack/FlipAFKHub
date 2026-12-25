package com.flipafk.hub.dexb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.flipafk.hub.MainActivity
import com.flipafk.hub.R

/**
 * Dịch vụ nền theo dõi cắm/rút màn hình ngoài để Tự mở Samsung One UI Desktop khi cắm cáp/TV
 * và tự kết thúc phiên sạch sẽ khi rút cáp hoặc vuốt đóng app — sao chép nguyên bản `Monitor.java`
 * trong DexB Cá Nhân 1.6!
 */
class DexbMonitorService : Service(), DisplayManager.DisplayListener {

    private lateinit var engine: DexbEngineManager
    private var attemptedDisplayId: Int = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        engine = DexbEngineManager.get(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Màn hình ngoài (One UI DeX)",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        engine.autoReady = Runnable { check() }
        getSystemService(DisplayManager::class.java).registerDisplayListener(this, engine.mainHandler)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
        val text = if (engine.sessionOutput > 0) {
            "Đang điều khiển desktop One UI trên màn hình ngoài."
        } else {
            "Đang chờ màn hình ngoài."
        }
        val notice = builder
            .setSmallIcon(R.drawable.ic_dexb_desktop)
            .setContentTitle("Pixdesk One UI DeX")
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notice)
        }

        if (engine.exiting || (engine.sessionOutput < 0 && !engine.autoOpenEnabled())) {
            stopSelf()
            return START_NOT_STICKY
        }

        engine.connect()
        check()
        return START_NOT_STICKY
    }

    private fun check() {
        if (engine.exiting || !engine.autoOpenEnabled()) return
        val screens = engine.screens()
        if (screens.size != 1 || engine.service == null) return

        val displayId = screens[0].displayId
        if (displayId == attemptedDisplayId) return
        attemptedDisplayId = displayId
        if (engine.sessionOutput == displayId) return

        engine.execute(displayId, open = true) { result ->
            Log.i(TAG, result)
        }
    }

    override fun onDisplayAdded(displayId: Int) = check()

    override fun onDisplayChanged(displayId: Int) = Unit

    override fun onDisplayRemoved(displayId: Int) {
        if (displayId == engine.sessionOutput) {
            engine.endSession(exiting = false)
        }
        if (attemptedDisplayId == displayId) {
            attemptedDisplayId = -1
        }
        check()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        engine.endSession(exiting = false)
        stopSelf()
    }

    override fun onDestroy() {
        engine.autoReady = null
        runCatching {
            getSystemService(DisplayManager::class.java).unregisterDisplayListener(this)
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PixdeskDexbMonitor"
        const val CHANNEL_ID = "dexb_external"
        private const val NOTIF_ID = 309
    }
}
