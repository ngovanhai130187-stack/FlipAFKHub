package com.flipafk.hub.data

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.widget.Toast

/**
 * Nhận kết quả phiên cài đặt cập nhật `PackageInstaller.Session` của Pixdesk (V1.0.8+):
 * - Dùng trực tiếp Foreground Activity (`CoverAppLauncher.getForegroundActivity()`) để mở hộp thoại xác nhận cập nhật
 *   -> KHÔNG BAO GIỜ bị Android 14/15 BAL (Background Activity Launch) chặn im lặng sau khi tải xong!
 * - Nếu xác nhận hoặc phiên cài đặt bị từ chối/lỗi -> tự động dự phòng mở thẳng bộ cài FileProvider ngay trên màn hiện tại!
 */
class PixdeskUpdateResultReceiver : BroadcastReceiver() {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val targetDisplayId = intent.getIntExtra(EXTRA_TARGET_DISPLAY_ID, Display.DEFAULT_DISPLAY)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    val launched = launchConfirmBulletproof(context, confirmIntent, targetDisplayId)
                    if (launched) {
                        PixdeskAutoUpdater.onInstallStatus("Bấm 'Cập nhật' trên hộp thoại hệ thống để hoàn tất!")
                    } else {
                        // Nếu confirmIntent bị chặn -> lập tức mở bộ cài FileProvider từ Activity đang hiển thị!
                        mainHandler.post {
                            PixdeskAutoUpdater.launchCachedApkViaFileProvider(context, targetDisplayId)
                        }
                    }
                } else {
                    mainHandler.post {
                        PixdeskAutoUpdater.launchCachedApkViaFileProvider(context, targetDisplayId)
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                PixdeskAutoUpdater.onInstallStatus("Đã cập nhật phiên bản mới thành công! ✅")
                Toast.makeText(context, "Pixdesk đã cập nhật xong phiên bản mới!", Toast.LENGTH_SHORT).show()
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                PixdeskAutoUpdater.onInstallStatus("Đã hủy thao tác cập nhật")
            }

            else -> {
                PixdeskAutoUpdater.onInstallStatus(
                    "Đang mở bộ cài dự phòng${if (message.isNotBlank()) " ($message)" else ""}..."
                )
                mainHandler.post {
                    PixdeskAutoUpdater.launchCachedApkViaFileProvider(context, targetDisplayId)
                }
            }
        }
    }

    private fun launchConfirmBulletproof(context: Context, confirmIntent: Intent, targetDisplayId: Int): Boolean {
        val fgActivity: Activity? = CoverAppLauncher.getForegroundActivity()
        val opts = ActivityOptions.makeBasic().apply {
            if (targetDisplayId != Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                launchDisplayId = targetDisplayId
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching {
                    setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                }
            }
        }

        // 1. Ưu tiên cao nhất: gọi từ Foreground Activity đang mở (vượt 100% BAL Android 14/15!)
        if (fgActivity != null) {
            val actIntent = Intent(confirmIntent).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            if (runCatching { fgActivity.startActivity(actIntent, opts.toBundle()); true }.getOrDefault(false)) {
                return true
            }
            if (runCatching { fgActivity.startActivity(actIntent); true }.getOrDefault(false)) {
                return true
            }
        }

        // 2. PendingIntent.send() kèm MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        val piIntent = Intent(confirmIntent).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        val piOk = runCatching {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pi = PendingIntent.getActivity(context, 7701, piIntent, flags)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                pi.send(context, 0, null, null, null, null, opts.toBundle())
            } else {
                pi.send()
            }
            true
        }.getOrDefault(false)
        if (piOk) return true

        // 3. Dự phòng startActivity trực tiếp
        return runCatching {
            context.startActivity(piIntent, opts.toBundle())
            true
        }.getOrElse {
            runCatching {
                context.startActivity(piIntent)
                true
            }.getOrDefault(false)
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.flipafk.hub.action.PIXDESK_INSTALL_RESULT"
        const val EXTRA_TARGET_DISPLAY_ID = "extra_target_display_id"
    }
}
