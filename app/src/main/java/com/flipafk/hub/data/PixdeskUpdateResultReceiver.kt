package com.flipafk.hub.data

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.view.Display
import android.widget.Toast

/**
 * Nhận kết quả phiên cài đặt cập nhật `PackageInstaller.Session` của Pixdesk:
 * - Tự mở hộp thoại xác nhận (nếu Android yêu cầu ở lần đầu) NGAY LÊN ĐÚNG MÀN HÌNH NGOÀI (`targetDisplayId`)
 *   với `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` thay vì đẩy về màn hình trong!
 * - Các lần cập nhật tiếp theo khi Pixdesk đã là trình cài đặt gốc + quyền `UPDATE_PACKAGES_WITHOUT_USER_ACTION`
 *   sẽ tự động cài ngầm 100% không hiện hộp thoại và không cần mở màn hình trong!
 */
class PixdeskUpdateResultReceiver : BroadcastReceiver() {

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
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val launchedOnTarget = launchConfirmOnDisplay(context, confirmIntent, targetDisplayId)
                    PixdeskAutoUpdater.onInstallStatus(
                        if (launchedOnTarget) {
                            "Xác nhận cập nhật ngay trên màn hình hiện tại"
                        } else {
                            "Đã gửi yêu cầu xác nhận cập nhật — bật Gỡ lỗi Wi-Fi để cập nhật tự động 100% không cần mở màn trong"
                        }
                    )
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
                    "Cập nhật chưa hoàn tất${if (message.isNotBlank()) ": $message" else ""}"
                )
            }
        }
    }

    private fun launchConfirmOnDisplay(context: Context, confirmIntent: Intent, targetDisplayId: Int): Boolean {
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
        val ok = runCatching {
            context.startActivity(confirmIntent, opts.toBundle())
            true
        }.getOrDefault(false)
        if (ok) return true
        return runCatching {
            context.startActivity(confirmIntent)
            targetDisplayId == Display.DEFAULT_DISPLAY
        }.getOrDefault(false)
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.flipafk.hub.action.PIXDESK_INSTALL_RESULT"
        const val EXTRA_TARGET_DISPLAY_ID = "extra_target_display_id"
    }
}
