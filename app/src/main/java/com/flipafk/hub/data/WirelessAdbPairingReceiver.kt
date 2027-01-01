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
import com.flipafk.hub.R

/** Nhận mã người dùng gõ thẳng trong thông báo, và nút dừng. Cổng luôn lấy lúc gửi, vì nó đổi mỗi lần mở hộp mã. */
class WirelessAdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_SUBMIT_PAIRING_CODE -> {
                val raw = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_PAIRING_CODE)?.toString().orEmpty()
                val typed = PairingDialogText.parseTyped(raw)
                if (typed != null) {
                    PairingAssistant.submitAsync(context, typed.code, typed.port)
                } else {
                    WirelessAdbNotificationHelper.show(
                        context.applicationContext,
                        PairingUi(PairingStep.FAILED, "Mã ghép đôi có đúng 6 chữ số. Hãy nhập lại.")
                    )
                }
            }
            ACTION_STOP_PAIRING -> PairingAssistant.stop(context)
        }
    }

    companion object {
        const val ACTION_SUBMIT_PAIRING_CODE = "com.flipafk.hub.action.SUBMIT_ADB_PAIRING_CODE"
        const val ACTION_STOP_PAIRING = "com.flipafk.hub.action.STOP_ADB_PAIRING"
        const val KEY_PAIRING_CODE = "key_adb_pairing_code"
    }
}

/** Một thông báo duy nhất cho việc ghép đôi, có sẵn ô nhập mã. Kéo thanh thông báo xuống không làm đóng hộp mã. */
object WirelessAdbNotificationHelper {

    private const val CHANNEL_ID = "pixdesk_wireless_adb_pairing_v3"
    private const val NOTIFICATION_ID = 7919
    private const val KEY_LOST_ID = 7920

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, ui: PairingUi) {
        if (!hasNotificationPermission(context)) return
        createChannel(context)
        val running = ui.isRunning
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dexb_desktop)
            .setContentTitle(
                when (ui.step) {
                    PairingStep.DONE -> "Pixdesk đã nối lại"
                    PairingStep.FAILED -> "Chưa ghép đôi được"
                    else -> "Ghép đôi Pixdesk"
                }
            )
            .setContentText(ui.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(ui.message))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOnlyAlertOnce(ui.step != PairingStep.FAILED)
            .setOngoing(running)
            .setAutoCancel(!running)
            // Chạm vào lúc đang ghép sẽ rời Cài đặt và làm đóng hộp mã, nên chỉ mở Pixdesk khi đã xong.
            .apply { if (!running) setContentIntent(openApp(context)) }
        if (ui.step == PairingStep.PAIRING) builder.setProgress(0, 0, true)
        if (running && ui.step != PairingStep.PAIRING) {
            builder.addAction(replyAction(context))
            builder.addAction(0, "Dừng", stopIntent(context))
        }
        runCatching { manager(context).notify(NOTIFICATION_ID, builder.build()) }
    }

    fun cancel(context: Context) = manager(context).cancel(NOTIFICATION_ID)

    fun cancelKeyLost(context: Context) = manager(context).cancel(KEY_LOST_ID)

    /** Điện thoại đã quên khoá: DeX và nút nhanh đứng cho tới khi ghép lại, nên phải nói ra ngay. */
    fun showKeyLost(context: Context) {
        if (!hasNotificationPermission(context)) return
        createChannel(context)
        val text = "DeX và các nút nhanh tạm dừng. Chạm để ghép lại, khoảng một phút."
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dexb_desktop)
            .setContentTitle("Cần ghép đôi lại Pixdesk")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openApp(context, MainActivity.ACTION_OPEN_CONNECTION))
            .build()
        runCatching { manager(context).notify(KEY_LOST_ID, notification) }
    }

    private fun createChannel(context: Context) = manager(context).createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Ghép đôi Pixdesk", NotificationManager.IMPORTANCE_HIGH)
    )

    private fun replyAction(context: Context): NotificationCompat.Action {
        val intent = Intent(context, WirelessAdbPairingReceiver::class.java)
            .setAction(WirelessAdbPairingReceiver.ACTION_SUBMIT_PAIRING_CODE)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(context, 103, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
        return NotificationCompat.Action.Builder(0, "Nhập mã 6 số", pending)
            .addRemoteInput(RemoteInput.Builder(WirelessAdbPairingReceiver.KEY_PAIRING_CODE).setLabel("6 số trong hộp mã").build())
            .setAllowGeneratedReplies(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
    }

    private fun stopIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        102,
        Intent(context, WirelessAdbPairingReceiver::class.java).setAction(WirelessAdbPairingReceiver.ACTION_STOP_PAIRING),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun openApp(context: Context, action: String? = null): PendingIntent = PendingIntent.getActivity(
        context,
        if (action == null) 100 else 101,
        Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
