package com.flipafk.hub.dexb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.flipafk.hub.MainActivity
import com.flipafk.hub.R
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.Executors

/**
 * Dịch vụ ghép đôi Gỡ lỗi không dây trực tiếp từ thanh thông báo (Notification RemoteInput)
 * khi hộp thoại "Ghép nối thiết bị bằng mã ghép nối" đang mở — sao chép nguyên bản PairingService.java
 * trong DexB Cá Nhân 1.6!
 */
class DexbPairingService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var discovery: AdbMdns? = null
    private var port: Int = 0
    private var busy: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Ghép đôi Gỡ lỗi không dây (One UI DeX)",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (ACTION_REPLY == intent.action) {
            val results = RemoteInput.getResultsFromIntent(intent)
            if (results != null && !busy) {
                val inputText = results.getCharSequence(KEY_CODE)?.toString().orEmpty()
                submit(inputText)
            }
            return START_NOT_STICKY
        }

        val initialNotice = buildNotice(
            "Giữ hộp thoại mã ghép đôi đang mở. Nhập mã 6 số (hoặc cổng + dấu cách + mã nếu chưa tự tìm thấy cổng).",
            allowReply = true
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, initialNotice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, initialNotice)
        }

        if (discovery == null) {
            val mdns = AdbMdns(this, "adb-tls-pairing") { _, discoveredPort ->
                mainHandler.post {
                    port = maxOf(0, discoveredPort)
                    if (!busy && discovery != null) {
                        val msg = if (port > 0) {
                            "Đã tìm thấy cổng ghép đôi ($port). Hãy nhập mã 6 chữ số."
                        } else {
                            "Nhập cổng và mã đang hiện trong hộp thoại, cách nhau bằng dấu cách."
                        }
                        updateNotice(msg, allowReply = true)
                    }
                }
            }
            discovery = mdns
            mdns.start()
        }

        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({ stopSelf() }, 180_000L) // Tự dừng sau 3 phút
        return START_NOT_STICKY
    }

    private fun submit(rawInput: String) {
        val parts = rawInput.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var targetPort = port
        val code: String
        if (parts.size == 2 && parts[0].matches(Regex("[0-9]{1,5}"))) {
            targetPort = parts[0].toIntOrNull() ?: 0
            code = parts[1]
        } else if (parts.size == 1) {
            code = parts[0]
        } else {
            updateNotice("Nhập cổng ghép đôi và mã 6 chữ số, cách nhau bằng dấu cách.", allowReply = true)
            return
        }

        if (targetPort !in 1..65535 || !code.matches(Regex("[0-9]{6}"))) {
            updateNotice("Nhập cổng ghép đôi và mã 6 chữ số, cách nhau bằng dấu cách.", allowReply = true)
            return
        }

        busy = true
        updateNotice("Đang ghép đôi với điện thoại này…", allowReply = false)
        io.execute {
            try {
                val ok = DexbLocalAdb().pair("127.0.0.1", targetPort, code)
                if (!ok) {
                    throw IllegalStateException("Pairing did not complete")
                }
                mainHandler.post { onPairSuccess() }
            } catch (e: Exception) {
                Log.w(TAG, "Pair failed: ${e.javaClass.simpleName}")
                mainHandler.post {
                    busy = false
                    updateNotice(
                        "Ghép đôi chưa thành công. Mở lại hộp thoại trên điện thoại rồi nhập cổng và mã mới.",
                        allowReply = true
                    )
                }
            }
        }
    }

    private fun onPairSuccess() {
        getSharedPreferences(DexbLocalAdb.PREFS_WIRELESS, MODE_PRIVATE)
            .edit()
            .putBoolean(DexbLocalAdb.KEY_PAIRED, true)
            .apply()

        DexbEngineManager.get(this).pairComplete()
        stopForeground(STOP_FOREGROUND_REMOVE)

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_DEXB_PANEL
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingOpen = PendingIntent.getActivity(this, NOTIF_DONE_ID, openAppIntent, piFlags)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val doneNotice = builder
            .setSmallIcon(R.drawable.ic_dexb_desktop)
            .setContentTitle("Đã ghép đôi Pixdesk One UI DeX")
            .setContentText("Chạm để quay lại ứng dụng và bấm Mở DeX.")
            .setContentIntent(pendingOpen)
            .setAutoCancel(true)
            .build()

        getSystemService(NotificationManager::class.java).notify(NOTIF_DONE_ID, doneNotice)
        stopSelf()
    }

    private fun updateNotice(message: String, allowReply: Boolean) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotice(message, allowReply))
    }

    private fun buildNotice(message: String, allowReply: Boolean): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder
            .setSmallIcon(R.drawable.ic_dexb_desktop)
            .setContentTitle("Ghép đôi Pixdesk One UI DeX")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setOnlyAlertOnce(true)
            .setOngoing(true)

        if (allowReply) {
            val replyIntent = Intent(this, DexbPairingService::class.java).setAction(ACTION_REPLY)
            val replyFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val replyPi = PendingIntent.getService(this, NOTIF_ID, replyIntent, replyFlags)
            val remoteInput = RemoteInput.Builder(KEY_CODE)
                .setLabel(if (port > 0) "Mã 6 chữ số" else "Cổng và mã")
                .build()
            val action = Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Nhập mã", replyPi)
                .addRemoteInput(remoteInput)
                .build()
            builder.addAction(action)
        }

        val backIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_DEXB_PANEL
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val backPi = PendingIntent.getActivity(
            this,
            NOTIF_BACK_ID,
            backIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.setContentIntent(backPi)
        return builder.build()
    }

    override fun onDestroy() {
        discovery?.stop()
        discovery = null
        mainHandler.removeCallbacksAndMessages(null)
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PixdeskDexbWireless"
        const val CHANNEL_ID = "dexb-wireless-pair"
        const val ACTION_BEGIN = "begin"
        const val ACTION_REPLY = "reply"
        private const val KEY_CODE = "code"
        private const val NOTIF_ID = 310
        private const val NOTIF_BACK_ID = 311
        private const val NOTIF_DONE_ID = 312
    }
}
