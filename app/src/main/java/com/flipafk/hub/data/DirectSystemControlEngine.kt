package com.flipafk.hub.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.ResultReceiver
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.File

/**
 * Động cơ điều khiển hệ thống TRỰC TIẾP & IM LẶNG cho Pixdesk v18.0:
 * - Gọi thẳng Binder hệ thống Android qua Shizuku (`SHELL_COMMAND_TRANSACTION`) mà KHÔNG BAO GIỜ phải kéo hay đụng tới bảng nhanh One UI!
 * - Hỗ trợ bật/tắt tức thì (30ms): Wi-Fi, Bluetooth, 4G/5G, Điểm truy cập cá nhân, Vị trí, Máy bay, Tiết kiệm pin, NFC.
 * - Tự cấp `WRITE_SECURE_SETTINGS` cho Pixdesk để GPS & Tiết kiệm pin chạy ngầm vĩnh viễn ngay cả khi tắt Shizuku.
 * - Hỗ trợ mở app trực tiếp lên màn hình ngoài Flex Window (Display #1) không qua launcher One UI!
 */
object DirectSystemControlEngine {

    private const val SHIZUKU_REQ_CODE = 1809
    private const val SHELL_COMMAND_TRANSACTION = ('_'.code shl 24) or ('C'.code shl 16) or ('M'.code shl 8) or 'D'.code
    @Volatile
    private var secureSettingsAutoGranted = false

    fun isShizukuInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        }.getOrDefault(false)
    }

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun isShizukuReady(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestShizukuPermissionOrOpen(context: Context): Boolean {
        if (isShizukuRunning()) {
            val granted = runCatching {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (granted) {
                ensureWriteSecureSettingsGranted(context.packageName)
                return true
            }
            val asked = runCatching {
                if (!Shizuku.isPreV11()) {
                    Shizuku.requestPermission(SHIZUKU_REQ_CODE)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (asked) return true
        }

        // Mở ứng dụng Shizuku nếu đã cài, ngược lại mở Play Store trang Shizuku
        val launchShizuku = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (launchShizuku != null) {
            launchShizuku.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(launchShizuku); true }.getOrDefault(false)
        }
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(marketIntent); true }.getOrDefault(false)
    }

    fun ensureWriteSecureSettingsGranted(packageName: String) {
        if (secureSettingsAutoGranted || !isShizukuReady()) return
        if (execServiceShellCommand("package", arrayOf("grant", packageName, "android.permission.WRITE_SECURE_SETTINGS"))) {
            secureSettingsAutoGranted = true
        }
    }

    fun setWifiEnabledDirect(enabled: Boolean): Boolean =
        execServiceShellCommand("wifi", arrayOf("set-wifi-enabled", if (enabled) "enabled" else "disabled"))

    fun setBluetoothEnabledDirect(enabled: Boolean): Boolean =
        execServiceShellCommand("bluetooth_manager", arrayOf(if (enabled) "enable" else "disable"))

    fun setMobileDataEnabledDirect(enabled: Boolean): Boolean =
        execServiceShellCommand("phone", arrayOf("data", if (enabled) "enable" else "disable"))

    fun setHotspotEnabledDirect(enabled: Boolean): Boolean {
        if (!enabled) {
            return execServiceShellCommand("wifi", arrayOf("stop-softap"))
        }
        // Bật SoftAP trực tiếp không cần mở giao diện Cài đặt hay kéo bảng nhanh One UI
        if (execServiceShellCommand("wifi", arrayOf("start-softap", "Pixdesk_ZFlip5", "wpa2", "12345678"))) {
            return true
        }
        return execServiceShellCommand("wifi", arrayOf("start-softap", "Pixdesk_ZFlip5", "open"))
    }

    fun setLocationEnabledDirect(enabled: Boolean): Boolean =
        execServiceShellCommand("location", arrayOf("set-location-enabled", if (enabled) "true" else "false"))

    fun setAirplaneModeDirect(enabled: Boolean): Boolean =
        execServiceShellCommand("connectivity", arrayOf("airplane-mode", if (enabled) "enable" else "disable"))

    fun setPowerSavingDirect(enabled: Boolean): Boolean =
        execServiceShellCommand("settings", arrayOf("put", "global", "low_power", if (enabled) "1" else "0"))

    fun setNfcEnabledDirect(enabled: Boolean): Boolean =
        execServiceShellCommand("nfc", arrayOf(if (enabled) "enable" else "disable"))

    fun startComponentOnDisplayDirect(packageName: String, activityName: String, displayId: Int): Boolean =
        execServiceShellCommand(
            "activity",
            arrayOf("start", "--display", displayId.toString(), "-n", "$packageName/$activityName")
        )

    @SuppressLint("PrivateApi")
    private fun execServiceShellCommand(serviceName: String, args: Array<String>): Boolean {
        if (!isShizukuReady()) return false
        var devNull: ParcelFileDescriptor? = null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getMethod("getService", String::class.java)
            val rawBinder = getService.invoke(null, serviceName) as? IBinder ?: return false
            val wrapped = ShizukuBinderWrapper(rawBinder)

            devNull = ParcelFileDescriptor.open(File("/dev/null"), ParcelFileDescriptor.MODE_READ_WRITE)
            val fd = devNull.fileDescriptor
            data.writeFileDescriptor(fd)
            data.writeFileDescriptor(fd)
            data.writeFileDescriptor(fd)
            data.writeStringArray(args)
            data.writeStrongBinder(null) // ShellCallback
            ResultReceiver(null).writeToParcel(data, 0)

            val ok = wrapped.transact(SHELL_COMMAND_TRANSACTION, data, reply, 0)
            reply.readException()
            ok
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { devNull?.close() }
            data.recycle()
            reply.recycle()
        }
    }
}
