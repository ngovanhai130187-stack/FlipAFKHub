package com.flipafk.hub.data

import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable

@Immutable
data class SystemToggleState(
    val wifiConnected: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val mobileDataConnected: Boolean = false,
    val flashlightOn: Boolean = false,
    val autoRotateEnabled: Boolean = false,
    val locationEnabled: Boolean = false,
    val batteryPercent: Int = 100,
    val batteryTempC: Float = 32.0f
)

class QuickActionsController(private val context: Context) {

    private var torchEnabled = false
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private val backCameraId: String? by lazy {
        runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            }
        }.getOrNull()
    }

    fun readState(): SystemToggleState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNet = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(activeNet)

        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        val bt = runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            bm.adapter?.isEnabled == true
        }.getOrDefault(false)

        val autoRotate = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        }.getOrDefault(false)

        val location = runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) lm.isLocationEnabled else true
        }.getOrDefault(false)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (scale > 0) (level * 100) / scale else 100
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 320) ?: 320

        return SystemToggleState(
            wifiConnected = wifi,
            bluetoothEnabled = bt,
            mobileDataConnected = cellular,
            flashlightOn = torchEnabled,
            autoRotateEnabled = autoRotate,
            locationEnabled = location,
            batteryPercent = percent,
            batteryTempC = tempTenths / 10f
        )
    }

    fun openWifiPanel() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        startSettingsSafe(intent, Settings.ACTION_WIFI_SETTINGS)
    }

    fun openBluetoothSettings() {
        startSettingsSafe(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    fun openMobileDataPanel() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
        }
        startSettingsSafe(intent, Settings.ACTION_DATA_ROAMING_SETTINGS)
    }

    fun openHotspotSettings() {
        // Mở trực tiếp trang Điểm truy cập di động trên Samsung One UI
        val samsungHotspot = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName("com.android.settings", "com.android.settings.TetherSettings")
        }
        startSettingsSafe(samsungHotspot, Settings.ACTION_WIRELESS_SETTINGS)
    }

    fun toggleFlashlight(): Boolean {
        val camId = backCameraId
        if (camId == null) {
            Toast.makeText(context, "Thiết bị không có đèn flash", Toast.LENGTH_SHORT).show()
            return false
        }
        return runCatching {
            torchEnabled = !torchEnabled
            cameraManager.setTorchMode(camId, torchEnabled)
            torchEnabled
        }.getOrElse {
            torchEnabled = false
            Toast.makeText(context, "Không thể bật đèn pin lúc này", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun toggleAutoRotate(): Boolean {
        if (!Settings.System.canWrite(context)) {
            Toast.makeText(context, "Cấp quyền 'Sửa cài đặt hệ thống' để bật/tắt tự xoay", Toast.LENGTH_SHORT).show()
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return false
        }
        val current = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        val next = !current
        Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (next) 1 else 0)
        return next
    }

    fun openLocationSettings() {
        startSettingsSafe(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    }

    /**
     * Phản chiếu lên TV: ưu tiên Samsung Smart View, fallback Android Cast / Miracast.
     */
    fun openTvMirrorOrSmartView() {
        val smartViewIntent = context.packageManager
            .getLaunchIntentForPackage("com.samsung.android.smartmirroring")
        if (smartViewIntent != null) {
            smartViewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                context.startActivity(smartViewIntent)
                return
            }
        }
        startSettingsSafe(Intent(Settings.ACTION_CAST_SETTINGS), Settings.ACTION_DISPLAY_SETTINGS)
    }

    fun openExternalDisplaySettings() {
        startSettingsSafe(Intent(Settings.ACTION_DISPLAY_SETTINGS))
    }

    private fun startSettingsSafe(primary: Intent, fallbackAction: String? = null) {
        primary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching {
            context.startActivity(primary)
            true
        }.getOrDefault(false)

        if (!ok && fallbackAction != null) {
            runCatching {
                context.startActivity(Intent(fallbackAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
