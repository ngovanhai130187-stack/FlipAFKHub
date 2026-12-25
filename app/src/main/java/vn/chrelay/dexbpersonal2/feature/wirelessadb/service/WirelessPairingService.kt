package vn.chrelay.dexbpersonal2.feature.wirelessadb.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.flipafk.hub.MainActivity
import com.flipafk.hub.R
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.LocalAdbClient

/**
 * Foreground Service ghép đôi Gỡ lỗi không dây trực tiếp từ thanh thông báo (RemoteInput)
 * kèm `WifiManager.MulticastLock` để phát hiện chính xác cổng `adb-tls-pairing` trên Z Flip 5.
 */
class WirelessPairingService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var discovery: AdbMdns? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveredPort: Int = 0
    private var busy: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Ghép đôi Wireless ADB (DexB Personal 2.0)",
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

        if (intent.action == ACTION_REPLY) {
            val results = RemoteInput.getResultsFromIntent(intent)
            if (results != null && !busy) {
                val raw = results.getCharSequence(KEY_CODE)?.toString().orEmpty()
                submitReply(raw)
            }
            return START_NOT_STICKY
        }

        val initialNotice = buildNotice(
            "Giữ hộp thoại mã ghép đôi Gỡ lỗi không dây đang mở. Nhập mã 6 số (hoặc 'cổng mã' nếu chưa hiện cổng).",
            allowReply = true
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, initialNotice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, initialNotice)
        }

        if (discovery == null) {
            acquireMulticastLock()
            val mdns = AdbMdns(this, LocalAdbClient.SERVICE_TLS_PAIRING) { _, port ->
                mainHandler.post {
                    discoveredPort = maxOf(0, port)
                    Dexb2Container.get(applicationContext)
                        .wirelessAdbRepository
                        .updateDiscoveredPairingPort(discoveredPort)
                    if (!busy && discovery != null) {
                        val msg = if (discoveredPort > 0) {
                            "Đã tìm thấy cổng ghép đôi ($discoveredPort). Nhập mã 6 chữ số để hoàn tất."
                        } else {
                            "Đang chờ cổng ghép đôi… Có thể nhập 'cổng mã' cách nhau bằng dấu cách."
                        }
                        updateNotice(msg, allowReply = true)
                    }
                }
            }
            discovery = mdns
            mdns.start()
        }

        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({ stopSelf() }, 180_000L)
        return START_NOT_STICKY
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            multicastLock = wm?.createMulticastLock("dexb2-pairing-mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun submitReply(rawInput: String) {
        val parsed = ShellDesktopProtocol.parsePairingReply(rawInput, discoveredPort)
        if (parsed == null) {
            updateNotice(
                "Sai định dạng. Nhập mã 6 số (hoặc 'cổng mã6số', ví dụ: 38415 123456).",
                allowReply = true
            )
            return
        }
        val (targetPort, code) = parsed
        busy = true
        updateNotice("Đang xác thực mã ghép đôi trên cổng $targetPort…", allowReply = false)

        serviceScope.launch {
            val repo = Dexb2Container.get(applicationContext).wirelessAdbRepository
            val res = repo.pairWithCode(targetPort, code)
            mainHandler.post {
                if (res.isSuccess) {
                    onPairingComplete()
                } else {
                    busy = false
                    updateNotice(
                        "Ghép đôi chưa thành công (${res.exceptionOrNull()?.message ?: "mã sai/hết hạn"}). Mở lại hộp thoại và nhập lại.",
                        allowReply = true
                    )
                }
            }
        }
    }

    private fun onPairingComplete() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_DEXB_PANEL
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            this,
            NOTIF_DONE_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val doneNotice = builder
            .setSmallIcon(R.drawable.ic_dexb_desktop)
            .setContentTitle("Đã ghép đôi Wireless ADB (DexB 2.0)")
            .setContentText("Chạm để quay lại ứng dụng và kết nối One UI Desktop.")
            .setContentIntent(pi)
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
            .setContentTitle("Ghép đôi Wireless ADB · DexB 2.0")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setOnlyAlertOnce(true)
            .setOngoing(true)

        if (allowReply) {
            val replyIntent = Intent(this, WirelessPairingService::class.java).setAction(ACTION_REPLY)
            val replyFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val replyPi = PendingIntent.getService(this, NOTIF_ID, replyIntent, replyFlags)
            val remoteInput = RemoteInput.Builder(KEY_CODE)
                .setLabel(if (discoveredPort > 0) "Mã 6 chữ số (cổng $discoveredPort)" else "Cổng và mã 6 chữ số")
                .build()
            val action = Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Nhập mã ghép đôi", replyPi)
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
        runCatching { discovery?.stop() }
        discovery = null
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "dexb2-wireless-pair"
        const val ACTION_BEGIN = "vn.chrelay.dexbpersonal2.action.PAIR_BEGIN"
        const val ACTION_REPLY = "vn.chrelay.dexbpersonal2.action.PAIR_REPLY"
        private const val KEY_CODE = "pair_code"
        private const val NOTIF_ID = 410
        private const val NOTIF_BACK_ID = 411
        private const val NOTIF_DONE_ID = 412
    }
}
