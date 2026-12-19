package com.flipafk.hub.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.flipafk.hub.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * BroadcastReceiver nhận mã ghép nối 6 số người dùng nhập TRỰC TIẾP trên thanh thông báo
 * (RemoteInput — giống hệt trải nghiệm của Shizuku ngay trên màn hình Ghép nối của Cài đặt!).
 */
class WirelessAdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val ctx = context.applicationContext
        when (intent?.action) {
            ACTION_SUBMIT_PAIRING_CODE -> {
                val inputBundle = RemoteInput.getResultsFromIntent(intent)
                val rawCode = inputBundle?.getCharSequence(KEY_PAIRING_CODE)?.toString().orEmpty()
                val digitsOnly = rawCode.filter { it.isDigit() }
                val stateNow = WirelessAdbEngine.state.value
                val host = intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() }
                    ?: stateNow.discoveredHost.ifBlank { "127.0.0.1" }
                val pairPort = intent.getStringExtra(EXTRA_PAIR_PORT)?.takeIf { it.isNotBlank() }
                    ?: stateNow.discoveredPairPort

                if (digitsOnly.length != 6 || pairPort.isBlank()) {
                    WirelessAdbNotificationHelper.showPairingResultNotification(
                        context = ctx,
                        success = false,
                        message = if (pairPort.isBlank()) {
                            "Chưa phát hiện cổng ghép nối — hãy mở lại 'Ghép nối thiết bị bằng mã ghép nối'."
                        } else {
                            "Mã phải gồm đúng 6 chữ số (bạn vừa nhập '${rawCode.trim()}'). Kéo thông báo nhập lại nhé!"
                        },
                        host = host,
                        pairPort = pairPort
                    )
                    return
                }

                WirelessAdbNotificationHelper.showPairingInProgressNotification(ctx, pairPort)
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val connected = WirelessAdbEngine.pairAndConnect(
                            context = ctx,
                            hostRaw = host,
                            pairingPortRaw = pairPort,
                            pairingCodeRaw = digitsOnly,
                            fromNotification = true
                        )
                        val latest = WirelessAdbEngine.state.value
                        if (connected) {
                            WirelessAdbEngine.stopPairingNotificationFlow(ctx, cancelNotification = false)
                            WirelessAdbNotificationHelper.showPairingResultNotification(
                                context = ctx,
                                success = true,
                                message = "Đã ghép nối & kết nối thành công! Toàn bộ nút nhanh & DeX đã sẵn sàng.",
                                host = host,
                                pairPort = pairPort
                            )
                        } else if (latest.isPaired) {
                            WirelessAdbNotificationHelper.showPairingResultNotification(
                                context = ctx,
                                success = true,
                                message = "Đã ghép nối thành công ✅ Mở Pixdesk hoặc bật lại 'Gỡ lỗi không dây' để hoàn tất kết nối.",
                                host = host,
                                pairPort = pairPort
                            )
                        } else {
                            WirelessAdbNotificationHelper.showPairingResultNotification(
                                context = ctx,
                                success = false,
                                message = latest.statusMessage,
                                host = host,
                                pairPort = pairPort
                            )
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_OPEN_WIRELESS_SETTINGS -> {
                WirelessAdbEngine.openDeveloperWirelessDebugging(ctx)
            }

            ACTION_STOP_PAIRING -> {
                WirelessAdbEngine.stopPairingNotificationFlow(ctx, cancelNotification = true)
            }
        }
    }

    companion object {
        const val ACTION_SUBMIT_PAIRING_CODE = "com.flipafk.hub.action.SUBMIT_ADB_PAIRING_CODE"
        const val ACTION_OPEN_WIRELESS_SETTINGS = "com.flipafk.hub.action.OPEN_WIRELESS_DEBUGGING"
        const val ACTION_STOP_PAIRING = "com.flipafk.hub.action.STOP_ADB_PAIRING"
        const val KEY_PAIRING_CODE = "key_adb_pairing_code"
        const val EXTRA_HOST = "extra_adb_host"
        const val EXTRA_PAIR_PORT = "extra_adb_pair_port"
    }
}

/**
 * Quản lý thông báo nổi (Heads-up) có ô nhập mã 6 số trực tiếp cho Gỡ lỗi Wi-Fi trên Z Flip 5.
 */
object WirelessAdbNotificationHelper {

    const val CHANNEL_ID = "pixdesk_wireless_adb_pairing_v2"
    const val NOTIFICATION_ID = 7919
    const val CODE_INPUT_NOTIFICATION_ID = 7920

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null && existing.importance >= NotificationManager.IMPORTANCE_HIGH) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Ghép nối Gỡ lỗi Wi-Fi",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Hiện ô nhập mã 6 số trực tiếp ngay trên giao diện Ghép nối thiết bị của Cài đặt"
            enableVibration(true)
            setShowBadge(true)
        }
        nm.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showSearchingNotification(context: Context) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val openDevPi = buildReceiverPi(
            context = context,
            requestCode = 101,
            action = WirelessAdbPairingReceiver.ACTION_OPEN_WIRELESS_SETTINGS
        )
        val stopPi = buildReceiverPi(
            context = context,
            requestCode = 102,
            action = WirelessAdbPairingReceiver.ACTION_STOP_PAIRING
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle("Đang tìm cổng ghép nối Gỡ lỗi Wi-Fi...")
            .setContentText("Vào Gỡ lỗi không dây → bấm 'Ghép nối thiết bị bằng mã ghép nối', ô nhập mã sẽ tự hiện tại đây.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Trong Cài đặt → Gỡ lỗi không dây → chọn 'Ghép nối thiết bị bằng mã ghép nối'. Ngay khi hiện mã 6 số, Pixdesk sẽ bật ô nhập mã ngay trên thông báo này (không cần chia đôi màn hình)."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(buildOpenAppPi(context))
            .addAction(0, "Mở Gỡ lỗi không dây", openDevPi)
            .addAction(0, "Hủy", stopPi)
            .build()

        nm.cancel(CODE_INPUT_NOTIFICATION_ID)
        nm.notify(NOTIFICATION_ID, notification)
    }

    /**
     * Thông báo Heads-up ưu tiên cao có ô RemoteInput để nhập thẳng mã 6 số ngay trên màn hình Ghép nối!
     */
    fun showCodeInputNotification(context: Context, host: String, pairPort: String) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val replyAction = buildPairingReplyAction(context, host, pairPort, label = "Nhập mã 6 số")
        val stopPi = buildReceiverPi(
            context = context,
            requestCode = 102,
            action = WirelessAdbPairingReceiver.ACTION_STOP_PAIRING
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle("Nhập mã ghép nối (cổng $pairPort)")
            .setContentText("Kéo nhẹ thông báo này xuống → chạm 'Nhập mã 6 số' → Gửi")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Đã phát hiện cổng ghép nối $host:$pairPort. Nhập trực tiếp mã 6 số đang hiển thị trên màn hình vào ô 'Nhập mã 6 số' rồi bấm Gửi!"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setOnlyAlertOnce(false)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(buildOpenAppPi(context))
            .addAction(replyAction)
            .addAction(0, "Hủy", stopPi)
            .build()

        // Huỷ thông báo chờ cũ & bật ID mới để One UI luôn thả Heads-up nhập mã nổi ngay trên màn hình Cài đặt!
        nm.cancel(NOTIFICATION_ID)
        nm.notify(CODE_INPUT_NOTIFICATION_ID, notification)
    }

    fun showPairingInProgressNotification(context: Context, pairPort: String) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle("Đang ghép nối Gỡ lỗi Wi-Fi...")
            .setContentText("Đang xác thực mã 6 số với cổng $pairPort")
            .setProgress(0, 0, true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        nm.notify(CODE_INPUT_NOTIFICATION_ID, notification)
    }

    fun showPairingResultNotification(
        context: Context,
        success: Boolean,
        message: String,
        host: String,
        pairPort: String
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle(
                if (success) "Ghép nối Gỡ lỗi Wi-Fi thành công ✅" else "Ghép nối chưa thành công — thử lại"
            )
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(success)
            .setOngoing(!success)
            .setContentIntent(buildOpenAppPi(context))

        if (!success) {
            if (pairPort.isNotBlank()) {
                builder.addAction(buildPairingReplyAction(context, host, pairPort, label = "Nhập lại mã 6 số"))
            }
            builder.addAction(
                0,
                "Hủy",
                buildReceiverPi(context, 102, WirelessAdbPairingReceiver.ACTION_STOP_PAIRING)
            )
        }

        nm.cancel(CODE_INPUT_NOTIFICATION_ID)
        nm.notify(NOTIFICATION_ID, builder.build())
    }

    fun cancel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
        nm.cancel(CODE_INPUT_NOTIFICATION_ID)
    }

    private fun buildPairingReplyAction(
        context: Context,
        host: String,
        pairPort: String,
        label: String
    ): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(WirelessAdbPairingReceiver.KEY_PAIRING_CODE)
            .setLabel("Mã ghép nối 6 số")
            .build()

        val submitIntent = Intent(context, WirelessAdbPairingReceiver::class.java).apply {
            action = WirelessAdbPairingReceiver.ACTION_SUBMIT_PAIRING_CODE
            putExtra(WirelessAdbPairingReceiver.EXTRA_HOST, host)
            putExtra(WirelessAdbPairingReceiver.EXTRA_PAIR_PORT, pairPort)
        }

        val mutableFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

        val submitPi = PendingIntent.getBroadcast(context, 103, submitIntent, mutableFlags)

        return NotificationCompat.Action.Builder(0, label, submitPi)
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .setShowsUserInterface(false)
            .build()
    }

    private fun buildReceiverPi(context: Context, requestCode: Int, action: String): PendingIntent {
        val intent = Intent(context, WirelessAdbPairingReceiver::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    private fun buildOpenAppPi(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getActivity(context, 100, intent, flags)
    }
}
