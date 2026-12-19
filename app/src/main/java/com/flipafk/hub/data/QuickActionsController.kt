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
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

@Immutable
data class SystemToggleState(
    val wifiConnected: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val mobileDataConnected: Boolean = false,
    val hotspotEnabled: Boolean = false,
    val flashlightOn: Boolean = false,
    val torchStrength: Int = 1,
    val maxTorchStrength: Int = 1,
    val ringerMode: Int = AudioManager.RINGER_MODE_NORMAL,
    val autoRotateEnabled: Boolean = false,
    val autoBrightnessEnabled: Boolean = false,
    val systemBrightnessFraction: Float = 0.5f,
    val locationEnabled: Boolean = false,
    val powerSaveEnabled: Boolean = false,
    val dndEnabled: Boolean = false,
    val nfcEnabled: Boolean = false,
    val airplaneModeOn: Boolean = false,
    val mediaVolumeFraction: Float = 0.5f,
    val batteryPercent: Int = 100,
    val batteryTempC: Float = 32.0f,
    val isCharging: Boolean = false,
    val accessibilityReady: Boolean = false,
    val canWriteSettings: Boolean = false,
    val canDrawOverlays: Boolean = false,
    val hasDndPolicy: Boolean = false,
    val flexEdgePillOn: Boolean = false,
    val localIpAddress: String = "192.168.1.x"
)

class QuickActionsController(private val context: Context) {

    private var torchEnabled = false
    private var currentTorchStrength = 2
    private var cachedIp: String = "Chưa có Wi-Fi"
    private var lastIpCheckMs: Long = 0L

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

    /**
     * Đọc trạng thái hệ thống trên Dispatchers.IO (KHÔNG BAO GIỜ chặn Main Thread gây giật lag/treo máy!).
     */
    suspend fun readStateAsync(): SystemToggleState = withContext(Dispatchers.IO) {
        readState()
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

        val hotspotOn = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val m = wm.javaClass.getDeclaredMethod("isWifiApEnabled")
            m.isAccessible = true
            (m.invoke(wm) as? Boolean) == true
        }.getOrDefault(false)

        val autoRotate = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        }.getOrDefault(false)

        val autoBright = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) ==
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        }.getOrDefault(false)

        val sysBrightRaw = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        }.getOrDefault(128)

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
            @Suppress("DEPRECATION")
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

        // Chỉ quét NetworkInterface tối đa mỗi 30 giây để không gây tốn CPU & nóng máy!
        val now = System.currentTimeMillis()
        if (now - lastIpCheckMs > 30_000L) {
            lastIpCheckMs = now
            cachedIp = if (wifi) queryLocalWifiIp() else "Chưa có Wi-Fi"
        }

        return SystemToggleState(
            wifiConnected = wifi,
            bluetoothEnabled = bt,
            mobileDataConnected = cellular,
            hotspotEnabled = hotspotOn,
            flashlightOn = torchEnabled,
            torchStrength = currentTorchStrength.coerceIn(1, maxTorchStrength.coerceAtLeast(1)),
            maxTorchStrength = maxTorchStrength,
            ringerMode = audioManager.ringerMode,
            autoRotateEnabled = autoRotate,
            autoBrightnessEnabled = autoBright,
            systemBrightnessFraction = (sysBrightRaw / 255f).coerceIn(0.02f, 1f),
            locationEnabled = location,
            powerSaveEnabled = powerSave,
            dndEnabled = dnd,
            nfcEnabled = nfc,
            airplaneModeOn = airplane,
            mediaVolumeFraction = curVol.toFloat() / maxVol.toFloat(),
            batteryPercent = percent,
            batteryTempC = tempTenths / 10f,
            isCharging = charging,
            accessibilityReady = FlipControlAccessibilityService.isServiceActive(context),
            canWriteSettings = Settings.System.canWrite(context),
            canDrawOverlays = Settings.canDrawOverlays(context),
            hasDndPolicy = notificationManager.isNotificationPolicyAccessGranted,
            flexEdgePillOn = FlipControlAccessibilityService.isFlexEdgePillActive,
            localIpAddress = cachedIp
        )
    }

    private fun queryLocalWifiIp(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return@runCatching addr.hostAddress ?: "192.168.1.x"
                    }
                }
            }
            "Chưa có Wi-Fi"
        }.getOrDefault("Chưa có Wi-Fi")
    }

    // =========================================================================
    // BẬT / TẮT TRỰC TIẾP NGAY TRÊN THANH TIỆN ÍCH (TUYỆT ĐỐI KHÔNG NHẢY SANG CÀI ĐẶT!)
    // =========================================================================

    fun toggleWifiDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("wi-fi", "wifi", "wlan"), "Wi-Fi", onRefreshed) {
                // Nếu màn ngoài không có ô Quick Panel -> hiện bảng nổi Wi-Fi/Internet ngay đè lên Pixdesk (không văng app!)
                openWifiDetail()
            }
        }
        Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để bật/tắt Wi-Fi trực tiếp", Toast.LENGTH_SHORT).show()
        onNeedUnlockWizard()
        return false
    }

    @Suppress("DEPRECATION")
    fun toggleBluetoothDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val directSilent = runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val adapter = bm.adapter ?: return@runCatching false
            if (adapter.isEnabled) adapter.disable() else adapter.enable()
        }.getOrDefault(false)
        if (directSilent) {
            onRefreshed()
            return true
        }
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("bluetooth", "bt"), "Bluetooth", onRefreshed) {
                openBluetoothDetail()
            }
        }
        Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để bật/tắt Bluetooth trực tiếp", Toast.LENGTH_SHORT).show()
        onNeedUnlockWizard()
        return false
    }

    fun toggleMobileDataDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("dữ liệu di động", "mobile data", "dữ liệu", "cellular"), "Dữ liệu di động", onRefreshed) {
                openMobileDataDetail()
            }
        }
        Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để bật/tắt 4G/5G trực tiếp", Toast.LENGTH_SHORT).show()
        onNeedUnlockWizard()
        return false
    }

    fun toggleHotspotDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("điểm truy cập di động", "điểm truy cập", "điểm phát sóng", "mobile hotspot", "hotspot", "điểm phát"), "Điểm truy cập", onRefreshed) {
                openHotspotDetail()
            }
        }
        Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để bật/tắt Điểm truy cập trực tiếp", Toast.LENGTH_SHORT).show()
        onNeedUnlockWizard()
        return false
    }

    fun toggleLocationDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val directSilent = runCatching {
            @Suppress("DEPRECATION")
            val cur = Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE, 0)
            @Suppress("DEPRECATION")
            val next = if (cur == Settings.Secure.LOCATION_MODE_OFF) Settings.Secure.LOCATION_MODE_HIGH_ACCURACY else Settings.Secure.LOCATION_MODE_OFF
            @Suppress("DEPRECATION")
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.LOCATION_MODE, next)
        }.getOrDefault(false)
        if (directSilent) {
            onRefreshed()
            return true
        }
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("vị trí", "location", "gps"), "Vị trí", onRefreshed) {
                openLocationDetail()
            }
        }
        Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để bật/tắt Vị trí trực tiếp", Toast.LENGTH_SHORT).show()
        onNeedUnlockWizard()
        return false
    }

    fun togglePowerSavingDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val directSilent = runCatching {
            val cur = Settings.Global.getInt(context.contentResolver, "low_power", 0)
            Settings.Global.putInt(context.contentResolver, "low_power", if (cur == 1) 0 else 1)
        }.getOrDefault(false)
        if (directSilent) {
            onRefreshed()
            return true
        }
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("tiết kiệm pin", "power saving", "battery saver"), "Tiết kiệm pin", onRefreshed) {
                openBatterySaverDetail()
            }
        }
        onNeedUnlockWizard()
        return false
    }

    fun toggleNfcDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("nfc"), "NFC", onRefreshed) { openNfcDetail() }
        }
        onNeedUnlockWizard()
        return false
    }

    fun toggleAirplaneDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        if (FlipControlAccessibilityService.isEnabled) {
            return toggleViaOneUiTileSmart(listOf("chế độ máy bay", "máy bay", "airplane", "flight mode"), "Chế độ máy bay", onRefreshed) {
                openAirplaneDetail()
            }
        }
        Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để bật/tắt Máy bay trực tiếp", Toast.LENGTH_SHORT).show()
        onNeedUnlockWizard()
        return false
    }

    private fun toggleViaOneUiTileSmart(
        keywords: List<String>,
        friendlyName: String,
        onRefreshed: () -> Unit,
        onNotOnQuickPanelFallback: () -> Unit
    ): Boolean {
        return FlipControlAccessibilityService.toggleOneUiQuickTile(keywords) { ok ->
            if (!ok) {
                // Nếu bảng nhanh One UI (đặc biệt màn ngoài Flex) không có sẵn ô này -> mở ngay bảng bật/tắt gọn thay vì báo lỗi đứng yên!
                onNotOnQuickPanelFallback()
            }
            onRefreshed()
        }
    }

    fun setSystemBrightnessFraction(fraction: Float, onFallbackWindow: (Float) -> Unit) {
        if (!Settings.System.canWrite(context)) {
            onFallbackWindow(fraction)
            return
        }
        runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val val255 = (fraction.coerceIn(0.02f, 1f) * 255).toInt().coerceIn(5, 255)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, val255)
        }
    }

    fun toggleAutoBrightness(): Boolean {
        if (!Settings.System.canWrite(context)) {
            openWriteSettingsPermission()
            return false
        }
        val cur = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        val next = if (cur == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL else Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, next)
        return next == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }

    fun setMediaVolumeFraction(fraction: Float) {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (fraction.coerceIn(0f, 1f) * maxVol).toInt()
        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
    }

    fun toggleFlashlight(): Boolean {
        val camId = backCameraId ?: return false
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
            Toast.makeText(context, "Không thể bật đèn pin lúc này", Toast.LENGTH_SHORT).show()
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
            audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
            return
        }
        runCatching { audioManager.ringerMode = next }
    }

    fun toggleDnd(onNeedPermission: () -> Unit = {}): Boolean {
        if (!notificationManager.isNotificationPolicyAccessGranted) {
            Toast.makeText(context, "Cấp quyền Không làm phiền trong Trình mở khoá quyền (nhấn giữ để mở nhanh)", Toast.LENGTH_SHORT).show()
            onNeedPermission()
            return false
        }
        val isCurrentlyDnd = notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        notificationManager.setInterruptionFilter(
            if (isCurrentlyDnd) NotificationManager.INTERRUPTION_FILTER_ALL
            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        )
        return !isCurrentlyDnd
    }

    fun toggleAutoRotate(onNeedPermission: () -> Unit = {}): Boolean {
        if (!Settings.System.canWrite(context)) {
            Toast.makeText(context, "Cấp quyền Sửa cài đặt hệ thống trong Trình mở khoá quyền để bật/tắt Tự xoay trực tiếp", Toast.LENGTH_SHORT).show()
            onNeedPermission()
            return false
        }
        val current = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        val next = !current
        Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (next) 1 else 0)
        return next
    }

    fun toggleFlexEdgePill(): Boolean {
        if (!FlipControlAccessibilityService.isEnabled) return false
        val next = !FlipControlAccessibilityService.isFlexEdgePillActive
        FlipControlAccessibilityService.setFlexEdgePillVisible(next)
        return next
    }

    fun openAppInfoToUnlockRestrictedSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startSettingsSafe(intent)
    }

    fun openDoubleTapWakeSettings() {
        val samsungMotions = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName("com.android.settings", "com.android.settings.Settings\$UsefulfeatureMainActivity")
        }
        startSettingsSafe(samsungMotions, Settings.ACTION_DISPLAY_SETTINGS)
    }

    fun openWriteSettingsPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startSettingsSafe(intent)
    }

    fun openOverlayPermissionSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startSettingsSafe(intent, Settings.ACTION_SETTINGS)
    }

    fun openAccessibilitySettings() = startSettingsSafe(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    fun openNotificationListenerSettings() = startSettingsSafe(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    fun openSoundOutputSettings() = startSettingsSafe(Intent(Settings.ACTION_SOUND_SETTINGS))
    fun openDndPolicySettings() = startSettingsSafe(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    fun openDeveloperOptions() = startSettingsSafe(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Settings.ACTION_SETTINGS)

    fun openWifiDetail() = startSettingsSafe(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS),
        Settings.ACTION_WIFI_SETTINGS
    )
    fun openBluetoothDetail() = startSettingsSafe(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    fun openMobileDataDetail() = startSettingsSafe(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_DATA_ROAMING_SETTINGS),
        Settings.ACTION_DATA_ROAMING_SETTINGS
    )
    fun openHotspotDetail() {
        val samsungHotspot = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName("com.android.settings", "com.android.settings.TetherSettings")
        }
        startSettingsSafe(samsungHotspot, Settings.ACTION_WIRELESS_SETTINGS)
    }
    fun openLocationDetail() = startSettingsSafe(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    fun openBatterySaverDetail() = startSettingsSafe(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Settings.ACTION_SETTINGS)
    fun openNfcDetail() = startSettingsSafe(Intent(Settings.ACTION_NFC_SETTINGS), Settings.ACTION_WIRELESS_SETTINGS)
    fun openAirplaneDetail() = startSettingsSafe(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
    fun openDisplaySettings() = startSettingsSafe(Intent(Settings.ACTION_DISPLAY_SETTINGS))
    fun openExternalDisplaySettings() = startSettingsSafe(Intent(Settings.ACTION_DISPLAY_SETTINGS))
    fun openCameraFlex() = startSettingsSafe(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))

    fun openGoodLockOrLabs() {
        val multiStar = context.packageManager.getLaunchIntentForPackage("com.samsung.android.multistar")
        val goodLock = context.packageManager.getLaunchIntentForPackage("com.samsung.android.goodlock")
        val target = multiStar ?: goodLock
        if (target != null) {
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(target); return }
        }
        startSettingsSafe(Intent(Settings.ACTION_SETTINGS))
    }

    fun openTvMirrorOrSmartView() {
        val smartViewIntent = context.packageManager
            .getLaunchIntentForPackage("com.samsung.android.smartmirroring")
        if (smartViewIntent != null) {
            smartViewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(smartViewIntent); return }
        }
        startSettingsSafe(Intent(Settings.ACTION_CAST_SETTINGS), Settings.ACTION_DISPLAY_SETTINGS)
    }

    private fun startSettingsSafe(primary: Intent, fallbackAction: String? = null) {
        primary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(primary); true }.getOrDefault(false)
        if (!ok && fallbackAction != null) {
            runCatching { context.startActivity(Intent(fallbackAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
