package com.flipafk.hub.data

import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable

@Immutable
data class SystemToggleState(
    val wifiConnected: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val mobileDataConnected: Boolean = false,
    val flashlightOn: Boolean = false,
    val torchStrength: Int = 1,
    val maxTorchStrength: Int = 1,
    val ringerMode: Int = AudioManager.RINGER_MODE_NORMAL,
    val autoRotateEnabled: Boolean = false,
    val locationEnabled: Boolean = false,
    val powerSaveEnabled: Boolean = false,
    val dndEnabled: Boolean = false,
    val nfcEnabled: Boolean = false,
    val airplaneModeOn: Boolean = false,
    val mediaVolumeFraction: Float = 0.5f,
    val batteryPercent: Int = 100,
    val batteryTempC: Float = 32.0f,
    val isCharging: Boolean = false
)

class QuickActionsController(private val context: Context) {

    private var torchEnabled = false
    private var currentTorchStrength = 2
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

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

    val maxTorchStrength: Int by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCameraId?.let { id ->
                runCatching {
                    cameraManager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                }.getOrDefault(1)
            } ?: 1
        } else {
            1
        }
    }

    fun readState(): SystemToggleState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)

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

        val powerSave = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isPowerSaveMode
        }.getOrDefault(false)

        val dnd = runCatching {
            notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        }.getOrDefault(false)

        val nfc = runCatching {
            NfcAdapter.getDefaultAdapter(context)?.isEnabled == true
        }.getOrDefault(false)

        val airplane = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        }.getOrDefault(false)

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (scale > 0) (level * 100) / scale else 100
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 320) ?: 320
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        return SystemToggleState(
            wifiConnected = wifi,
            bluetoothEnabled = bt,
            mobileDataConnected = cellular,
            flashlightOn = torchEnabled,
            torchStrength = currentTorchStrength.coerceIn(1, maxTorchStrength.coerceAtLeast(1)),
            maxTorchStrength = maxTorchStrength,
            ringerMode = audioManager.ringerMode,
            autoRotateEnabled = autoRotate,
            locationEnabled = location,
            powerSaveEnabled = powerSave,
            dndEnabled = dnd,
            nfcEnabled = nfc,
            airplaneModeOn = airplane,
            mediaVolumeFraction = curVol.toFloat() / maxVol.toFloat(),
            batteryPercent = percent,
            batteryTempC = tempTenths / 10f,
            isCharging = charging
        )
    }

    fun setMediaVolumeFraction(fraction: Float) {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (fraction.coerceIn(0f, 1f) * maxVol).toInt()
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    fun openWifiPanel() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        startSettingsSafe(intent, Settings.ACTION_WIFI_SETTINGS)
    }

    fun openBluetoothSettings() = startSettingsSafe(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))

    fun openMobileDataPanel() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
        }
        startSettingsSafe(intent, Settings.ACTION_DATA_ROAMING_SETTINGS)
    }

    fun openHotspotSettings() {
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
            if (torchEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && maxTorchStrength > 1) {
                cameraManager.turnOnTorchWithStrengthLevel(camId, currentTorchStrength.coerceIn(1, maxTorchStrength))
            } else {
                cameraManager.setTorchMode(camId, torchEnabled)
            }
            torchEnabled
        }.getOrElse {
            torchEnabled = false
            Toast.makeText(context, "Không thể bật đèn pin (Camera đang bận)", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun setFlashlightStrength(level: Int) {
        val camId = backCameraId ?: return
        currentTorchStrength = level.coerceIn(1, maxTorchStrength.coerceAtLeast(1))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && maxTorchStrength > 1) {
            runCatching {
                torchEnabled = true
                cameraManager.turnOnTorchWithStrengthLevel(camId, currentTorchStrength)
            }
        }
    }

    fun cycleSoundMode() {
        val next = when (audioManager.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        if (next == AudioManager.RINGER_MODE_SILENT && !notificationManager.isNotificationPolicyAccessGranted) {
            // Nếu chưa có quyền DND Policy thì chuyển thẳng về Chuông để tránh crash, đồng thời nhắc nhẹ
            audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
            Toast.makeText(context, "Cấp quyền Không làm phiền để dùng chế độ Im lặng hoàn toàn", Toast.LENGTH_SHORT).show()
            startSettingsSafe(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return
        }
        runCatching {
            audioManager.ringerMode = next
            val name = when (next) {
                AudioManager.RINGER_MODE_VIBRATE -> "Chế độ Rung"
                AudioManager.RINGER_MODE_SILENT -> "Chế độ Im lặng"
                else -> "Chế độ Chuông"
            }
            Toast.makeText(context, name, Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleDnd() {
        if (!notificationManager.isNotificationPolicyAccessGranted) {
            Toast.makeText(context, "Cấp quyền Không làm phiền cho FlipAFK Hub", Toast.LENGTH_SHORT).show()
            startSettingsSafe(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return
        }
        val isCurrentlyDnd = notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        notificationManager.setInterruptionFilter(
            if (isCurrentlyDnd) NotificationManager.INTERRUPTION_FILTER_ALL
            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        )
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

    fun openLocationSettings() = startSettingsSafe(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    fun openBatterySaverSettings() = startSettingsSafe(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Settings.ACTION_SETTINGS)
    fun openNfcSettings() = startSettingsSafe(Intent(Settings.ACTION_NFC_SETTINGS), Settings.ACTION_WIRELESS_SETTINGS)
    fun openAirplaneSettings() = startSettingsSafe(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
    fun openDisplaySettings() = startSettingsSafe(Intent(Settings.ACTION_DISPLAY_SETTINGS))
    fun openExternalDisplaySettings() = startSettingsSafe(Intent(Settings.ACTION_DISPLAY_SETTINGS))

    fun openCameraFlex() {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        startSettingsSafe(intent)
    }

    fun openGoodLockOrLabs() {
        val multiStar = context.packageManager.getLaunchIntentForPackage("com.samsung.android.multistar")
        val goodLock = context.packageManager.getLaunchIntentForPackage("com.samsung.android.goodlock")
        val target = multiStar ?: goodLock
        if (target != null) {
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                context.startActivity(target)
                return
            }
        }
        Toast.makeText(context, "Mở Cài đặt > Tính năng nâng cao > Labs", Toast.LENGTH_SHORT).show()
        startSettingsSafe(Intent(Settings.ACTION_SETTINGS))
    }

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
