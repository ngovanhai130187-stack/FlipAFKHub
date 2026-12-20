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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * BroadcastReceiver nhận mã ghép nối 6 số người dùng nhập TRỰC TIẾP trên thanh thông báo
 * (RemoteInput — luôn có ô nhập ngay từ giây đầu tiên, hỗ trợ nhập `123456` hoặc `cổng 123456`!).
 */
class WirelessAdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val ctx = context.applicationContext
        when (intent?.action) {
            ACTION_SUBMIT_PAIRING_CODE -> {
                val inputBundle = RemoteInput.getResultsFromIntent(intent)
                val rawCode = inputBundle?.getCharSequence(KEY_PAIRING_CODE)?.toString().orEmpty().trim()

                // Phân tích thông minh: hỗ trợ cả "123456" (cổng tự dò) lẫn "41235 123456" / "41235:123456" (nhập tay cả cổng + mã!)
                val groups = Regex("\\d+").findAll(rawCode).map { it.value }.toList()
                var parsedCode = ""
                var parsedPortFromInput = ""

                when {
                    groups.size >= 2 -> {
                        val sixDigit = groups.firstOrNull { it.length == 6 }
                        val portCandidate = groups.firstOrNull { it != sixDigit && it.length in 4..5 && (it.toIntOrNull() ?: 0) in 1024..65535 }
                        if (sixDigit != null) parsedCode = sixDigit
                        if (portCandidate != null) parsedPortFromInput = portCandidate
                    }
                    groups.size == 1 -> {
                        val g = groups[0]
                        if (g.length == 6) {
                            parsedCode = g
                        } else if (g.length in 10..11) {
                            // Trường hợp gõ liền 5 số cổng + 6 số mã (VD: 41235123456)
                            parsedPortFromInput = g.dropLast(6)
                            parsedCode = g.takeLast(6)
                        }
                    }
                }

                val stateNow = WirelessAdbEngine.state.value
                val host = intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() }
                    ?: stateNow.discoveredHost.ifBlank { "127.0.0.1" }
                val initialPort = parsedPortFromInput.ifBlank {
                    intent.getStringExtra(EXTRA_PAIR_PORT)?.takeIf { it.isNotBlank() }
                        ?: stateNow.discoveredPairPort
                }

                if (parsedCode.length != 6) {
                    WirelessAdbNotificationHelper.showPairingResultNotification(
                        context = ctx,
                        success = false,
                        message = "Mã ghép nối phải gồm 6 chữ số (VD: 123456 hoặc 41235 123456). Bạn vừa nhập '${rawCode}'. Bấm 'Nhập lại mã' bên dưới!",
                        host = host,
                        pairPort = initialPort
                    )
                    return
                }

                WirelessAdbNotificationHelper.showPairingInProgressNotification(
                    ctx,
                    initialPort.ifBlank { "tự dò" }
                )
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        // Nếu mDNS chưa kịp trả về cổng ghép nối, chờ tối đa 2.5 giây để tự dò cổng trước khi báo lỗi!
                        var resolvedPort = initialPort
                        if (resolvedPort.isBlank()) {
                            repeat(10) {
                                delay(250L)
                                val discovered = WirelessAdbEngine.state.value.discoveredPairPort
                                if (discovered.isNotBlank()) {
                                    resolvedPort = discovered
                                    return@repeat
                                }
                            }
                        }

                        if (resolvedPort.isBlank()) {
                            WirelessAdbNotificationHelper.showPairingResultNotification(
                                context = ctx,
                                success = false,
                                message = "Chưa tự dò được cổng. Hãy gõ 'CỔNG MÃ' (VD: 41235 $parsedCode) ngay vào ô nhập bên dưới!",
                                host = host,
                                pairPort = ""
                            )
                            return@launch
                        }

                        val connected = WirelessAdbEngine.pairAndConnect(
                            context = ctx,
                            hostRaw = host,
                            pairingPortRaw = resolvedPort,
                            pairingCodeRaw = parsedCode,
                            fromNotification = true
                        )
                        val latest = WirelessAdbEngine.state.value
                        if (connected) {
                            WirelessAdbEngine.stopPairingNotificationFlow(ctx, cancelNotification = false)
                            WirelessAdbNotificationHelper.showPairingResultNotification(
                                context = ctx,
                                success = true,
                                message = "Đã ghép nối & kết nối Gỡ lỗi Wi-Fi thành công ✅ Màn ngoài & DeX đã sẵn sàng!",
                                host = host,
                                pairPort = resolvedPort
                            )
                        } else if (latest.isPaired) {
                            WirelessAdbNotificationHelper.showPairingResultNotification(
                                context = ctx,
                                success = true,
                                message = "Đã ghép nối thành công ✅ Quay lại Pixdesk để tự động hoàn tất kết nối.",
                                host = host,
                                pairPort = resolvedPort
                            )
                        } else {
                            WirelessAdbNotificationHelper.showPairingResultNotification(
                                context = ctx,
                                success = false,
                                message = latest.statusMessage,
                                host = host,
                                pairPort = resolvedPort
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
 * Quản lý thông báo nổi (Heads-up) có ô RemoteInput nhập mã 6 số trực tiếp trên Samsung One UI:
 * - LUÔN gắn sẵn nút RemoteInput `Nhập mã 6 số` NGAY TỪ LÚC BẮT ĐẦU (không chờ mDNS!) để kéo thông báo xuống là thấy ô nhập liền!
 * - Dùng icon hợp lệ (`ic_menu_send`), `setAllowFreeFormInput(true)`, `SEMANTIC_ACTION_REPLY`, `CATEGORY_MESSAGE`
 *   để One UI 6/7/8/9 hiển thị rõ khung gõ mã trên cả thanh thông báo thu gọn lẫn mở rộng.
 */
object WirelessAdbNotificationHelper {

    const val CHANNEL_ID = "pixdesk_wireless_adb_pairing_v3"
    const val NOTIFICATION_ID = 7919
    const val CODE_INPUT_NOTIFICATION_ID = 7920

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null && existing.importance >= NotificationManager.IMPORTANCE_HIGH) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Nhập mã Gỡ lỗi Wi-Fi",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Hiện ô nhập mã ghép nối 6 số trực tiếp trên thanh thông báo"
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

    /**
     * Hiện NGAY thông báo CÓ SẴN Ô NHẬP MÃ (`RemoteInput`) ngay khi bấm "Bật thông báo nhập mã"!
     * Không bắt người dùng chờ mDNS mới hiện ô nhập mã.
     */
    fun showSearchingNotification(context: Context) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val replyAction = buildPairingReplyAction(
            context = context,
            host = WirelessAdbEngine.state.value.discoveredHost.ifBlank { "127.0.0.1" },
            pairPort = WirelessAdbEngine.state.value.discoveredPairPort,
            label = "Nhập mã 6 số",
            hint = "Nhập 'mã 6 số' hoặc 'cổng mã' (VD: 41235 123456)"
        )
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
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle("Pixdesk · Nhập mã Gỡ lỗi Wi-Fi")
            .setContentText("Chạm 'Nhập mã 6 số' bên dưới (nhập 6 số, hoặc 'cổng 6-số')")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Vào Gỡ lỗi không dây → 'Ghép nối thiết bị bằng mã ghép nối'. Sau đó kéo thông báo xuống, chạm nút 'Nhập mã 6 số' → nhập 6 số (hoặc gõ 'CỔNG MÃ' VD: 41235 123456) rồi bấm Gửi!"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(buildOpenAppPi(context))
            .addAction(replyAction)
            .addAction(android.R.drawable.ic_menu_manage, "Mở Cài đặt", openDevPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Hủy", stopPi)
            .build()

        nm.cancel(CODE_INPUT_NOTIFICATION_ID)
        nm.notify(NOTIFICATION_ID, notification)
    }

    /**
     * Thông báo Heads-up ưu tiên tối đa khi đã tự động dò thấy cổng ghép nối -> chỉ cần nhập 6 số!
     */
    fun showCodeInputNotification(context: Context, host: String, pairPort: String) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val replyAction = buildPairingReplyAction(
            context = context,
            host = host,
            pairPort = pairPort,
            label = "Nhập mã 6 số",
            hint = "Nhập 6 số ghép nối cho cổng $pairPort"
        )
        val stopPi = buildReceiverPi(
            context = context,
            requestCode = 102,
            action = WirelessAdbPairingReceiver.ACTION_STOP_PAIRING
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setColor(0xFF10B981.toInt())
            .setContentTitle("Đã thấy cổng $pairPort · Chạm 'Nhập mã 6 số'")
            .setContentText("Bấm nút 'Nhập mã 6 số' bên dưới → nhập 6 chữ số → Gửi")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Đã tự dò thấy cổng ghép nối $host:$pairPort. Chạm nút 'Nhập mã 6 số' ngay bên dưới, gõ 6 chữ số đang hiện trên màn hình và bấm Gửi!"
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
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Hủy", stopPi)
            .build()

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
            .setSmallIcon(if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.ic_menu_send)
            .setColor(if (success) 0xFF10B981.toInt() else 0xFFEF4444.toInt())
            .setContentTitle(
                if (success) "Ghép nối Gỡ lỗi Wi-Fi thành công ✅" else "Ghép nối chưa xong — Nhập lại mã"
            )
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(success)
            .setOngoing(!success)
            .setContentIntent(buildOpenAppPi(context))

        if (!success) {
            builder.addAction(
                buildPairingReplyAction(
                    context = context,
                    host = host,
                    pairPort = pairPort,
                    label = "Nhập lại mã",
                    hint = if (pairPort.isNotBlank()) "Nhập mã 6 số (cổng $pairPort)" else "Nhập 'cổng mã' (VD: 41235 123456)"
                )
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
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
        label: String,
        hint: String
    ): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(WirelessAdbPairingReceiver.KEY_PAIRING_CODE)
            .setLabel(hint)
            .setAllowFreeFormInput(true)
            .build()

        val submitIntent = Intent(context, WirelessAdbPairingReceiver::class.java).apply {
            action = WirelessAdbPairingReceiver.ACTION_SUBMIT_PAIRING_CODE
            putExtra(WirelessAdbPairingReceiver.EXTRA_HOST, host)
            putExtra(WirelessAdbPairingReceiver.EXTRA_PAIR_PORT, pairPort)
        }

        val mutableFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

        val submitPi = PendingIntent.getBroadcast(context, 103, submitIntent, mutableFlags)

        return NotificationCompat.Action.Builder(android.R.drawable.ic_menu_send, label, submitPi)
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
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
