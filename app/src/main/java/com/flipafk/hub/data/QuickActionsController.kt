package com.flipafk.hub.data

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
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
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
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
    val wirelessAdbPaired: Boolean = false,
    val wirelessAdbConnected: Boolean = false,
    val hasWriteSecureSettings: Boolean = false,
    val canWriteSettings: Boolean = false,
    val canDrawOverlays: Boolean = false,
    val hasDndPolicy: Boolean = false,
    val flexEdgePillOn: Boolean = false,
    val virtualNavBarOn: Boolean = false,
    val localIpAddress: String = "192.168.1.x"
)

class QuickActionsController(private val context: Context) {

    private var currentTorchStrength = 2
    private var cachedIp: String = "Chưa có Wi-Fi"
    private var lastIpCheckMs: Long = 0L

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        registerGlobalTorchObserver(cameraManager)
    }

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

        val wifiEnabledFlag = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wm.isWifiEnabled
        }.getOrDefault(false)
        val wifi = wifiEnabledFlag || caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true || runCatching {
            Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
        }.getOrDefault(false)

        val bt = runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            bm.adapter?.isEnabled == true
        }.getOrDefault(false)

        val hotspotOn = isPersonalHotspotActive()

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

        val adbConnected = WirelessAdbEngine.isConnected()
        val adbPaired = WirelessAdbEngine.isPaired(context)
        val hasSecureWrite = ContextCompat.checkSelfPermission(
            context,
            "android.permission.WRITE_SECURE_SETTINGS"
        ) == PackageManager.PERMISSION_GRANTED

        val snapshot = SystemToggleState(
            wifiConnected = wifi,
            bluetoothEnabled = bt,
            mobileDataConnected = cellular,
            hotspotEnabled = hotspotOn,
            flashlightOn = sharedTorchEnabled,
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
            wirelessAdbPaired = adbPaired,
            wirelessAdbConnected = adbConnected,
            hasWriteSecureSettings = hasSecureWrite,
            canWriteSettings = Settings.System.canWrite(context),
            canDrawOverlays = Settings.canDrawOverlays(context),
            hasDndPolicy = notificationManager.isNotificationPolicyAccessGranted,
            flexEdgePillOn = FlipControlAccessibilityService.isFlexEdgePillActive,
            virtualNavBarOn = FlipControlAccessibilityService.isVirtualNavBarActive,
            localIpAddress = cachedIp
        )
        lastKnownState = snapshot
        return snapshot
    }

    /**
     * Phát hiện chuẩn xác Điểm truy cập cá nhân / Mobile Hotspot đang BẬT trên Samsung Galaxy Z Flip 5
     * (Android 13/14/15/16 chặn reflection isWifiApEnabled -> kiểm tra thêm getWifiApState + interface swlan0/ap0/softap!).
     */
    fun isPersonalHotspotActive(): Boolean {
        val viaReflection = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val enabledMethod = runCatching { wm.javaClass.getDeclaredMethod("isWifiApEnabled") }.getOrNull()
            if (enabledMethod != null) {
                enabledMethod.isAccessible = true
                if ((enabledMethod.invoke(wm) as? Boolean) == true) return@runCatching true
            }
            val stateMethod = runCatching { wm.javaClass.getDeclaredMethod("getWifiApState") }.getOrNull()
            if (stateMethod != null) {
                stateMethod.isAccessible = true
                val st = (stateMethod.invoke(wm) as? Int) ?: -1
                if (st == 13 || st == 12) return@runCatching true // 13 = ENABLED, 12 = ENABLING
            }
            false
        }.getOrDefault(false)
        if (viaReflection) return true

        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val n = nif.name.lowercase()
                if (n.startsWith("swlan") || n.startsWith("ap0") || n.startsWith("softap") || n == "wlan1" || n.startsWith("wlan2")) {
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val a = addrs.nextElement()
                        if (a is Inet4Address && !a.isLoopbackAddress) return@runCatching true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }

    fun isBluetoothActive(): Boolean = runCatching {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bm.adapter?.isEnabled == true
    }.getOrDefault(false)

    fun isWifiActive(): Boolean = runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wm.isWifiEnabled
    }.getOrDefault(false)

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
    // BẬT / TẮT HỆ THỐNG TRỰC TIẾP QUA GỠ LỖI WI-FI TÍCH HỢP (THAY SHIZUKU — KHÔNG QUA ONE UI!)
    // Thứ tự ưu tiên: 1. Gỡ lỗi Wi-Fi tích hợp (25ms, ngầm 100%) -> 2. API hệ thống / WRITE_SECURE_SETTINGS
    // -> 3. Bảng nổi inline (Wi-Fi/Internet/BT) hoặc mở hộp thoại Ghép nối Gỡ lỗi Wi-Fi 1 lần!
    // =========================================================================

    private fun runDirectBackgroundToggle(
        action: () -> Boolean,
        onSuccess: () -> Unit,
        onNeedSetup: () -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        Thread {
            if (!WirelessAdbEngine.isConnected() && WirelessAdbEngine.isPaired(context)) {
                WirelessAdbEngine.tryAutoReconnectAsync(context)
            }
            val ok = runCatching(action).getOrDefault(false)
            mainHandler.post {
                if (ok) onSuccess() else onNeedSetup()
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    fun toggleWifiDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val next = !isWifiActive()
        if (WirelessAdbEngine.isConnected()) {
            runDirectBackgroundToggle(
                action = { WirelessAdbEngine.setWifiEnabledDirect(next) },
                onSuccess = onRefreshed,
                onNeedSetup = { openWifiDetail() }
            )
            return true
        }
        val directApi = runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wm.setWifiEnabled(next)
        }.getOrDefault(false)
        if (directApi) {
            onRefreshed()
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            openWifiDetail()
        } else {
            Toast.makeText(context, "Ghép nối Gỡ lỗi Wi-Fi 1 lần để bật/tắt Wi-Fi ngầm ngay trong app", Toast.LENGTH_SHORT).show()
            onNeedUnlockWizard()
        }
        return false
    }

    @Suppress("DEPRECATION")
    fun toggleBluetoothDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val wasEnabled = isBluetoothActive()
        val next = !wasEnabled

        if (WirelessAdbEngine.isConnected()) {
            runDirectBackgroundToggle(
                action = { WirelessAdbEngine.setBluetoothEnabledDirect(next) },
                onSuccess = onRefreshed,
                onNeedSetup = { onNeedUnlockWizard() }
            )
            return true
        }

        val hasBtPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (hasBtPerm) {
            val directSilent = runCatching {
                val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                val adapter = bm.adapter ?: return@runCatching false
                if (wasEnabled) adapter.disable() else adapter.enable()
            }.getOrDefault(false)
            if (directSilent) {
                onRefreshed()
                return true
            }
            if (!wasEnabled) {
                val popped = runCatching {
                    context.startActivity(
                        Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                }.getOrDefault(false)
                if (popped) {
                    onRefreshed()
                    return true
                }
            }
        }

        Toast.makeText(
            context,
            "Ghép nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk để bật/tắt Bluetooth ngầm trực tiếp (không cần Shizuku)",
            Toast.LENGTH_LONG
        ).show()
        onNeedUnlockWizard()
        return false
    }

    fun toggleMobileDataDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val currentlyOn = runCatching {
            Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
        }.getOrDefault(lastKnownState.mobileDataConnected)
        val next = !currentlyOn

        if (WirelessAdbEngine.isConnected()) {
            runDirectBackgroundToggle(
                action = { WirelessAdbEngine.setMobileDataEnabledDirect(next) },
                onSuccess = onRefreshed,
                onNeedSetup = { openMobileDataDetail() }
            )
            return true
        }
        val secureWriteOk = runCatching {
            Settings.Global.putInt(context.contentResolver, "mobile_data", if (next) 1 else 0)
        }.getOrDefault(false)
        if (secureWriteOk) {
            onRefreshed()
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            openMobileDataDetail()
        } else {
            onNeedUnlockWizard()
        }
        return false
    }

    fun toggleHotspotDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val next = !isPersonalHotspotActive()
        val mainHandler = Handler(Looper.getMainLooper())

        fun fallbackAccessibilityOrDetail() {
            if (FlipControlAccessibilityService.isEnabled) {
                val triggered = FlipControlAccessibilityService.toggleOneUiQuickTile(
                    keywords = listOf("diem truy cap di dong", "diem truy cap", "mobile hotspot", "hotspot", "phat wifi", "chia se mang"),
                    friendlyName = "Điểm truy cập di động",
                    stateChangedVerifier = { isPersonalHotspotActive() == next },
                    onFinished = { ok ->
                        onRefreshed()
                        if (!ok && isPersonalHotspotActive() != next) {
                            openHotspotDetail()
                        }
                    }
                )
                if (triggered) return
            }
            // Không bắt người dùng phải nhấn giữ: tự mở thẳng cài đặt Điểm truy cập cá nhân 1 chạm!
            openHotspotDetail()
        }

        if (WirelessAdbEngine.isConnected()) {
            Thread {
                val cmdOk = runCatching { WirelessAdbEngine.setHotspotEnabledDirect(next) }.getOrDefault(false)
                if (cmdOk) {
                    runCatching { Thread.sleep(700L) }
                }
                val actuallyChanged = isPersonalHotspotActive() == next
                mainHandler.post {
                    if (cmdOk || actuallyChanged) {
                        Toast.makeText(
                            context,
                            if (next) "Đã bật Điểm truy cập cá nhân ✅" else "Đã tắt Điểm truy cập cá nhân",
                            Toast.LENGTH_SHORT
                        ).show()
                        onRefreshed()
                    } else {
                        // Samsung SemWifiAp chặn cmd wifi -> tự chuyển mượt sang gạt Quick Tile 1 chạm hoặc mở bảng Hotspot!
                        fallbackAccessibilityOrDetail()
                    }
                }
            }.start()
            return true
        }

        fallbackAccessibilityOrDetail()
        return true
    }

    fun toggleLocationDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val next = !runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) lm.isLocationEnabled else true
        }.getOrDefault(false)

        val directSilent = runCatching {
            @Suppress("DEPRECATION")
            val mode = if (next) Settings.Secure.LOCATION_MODE_HIGH_ACCURACY else Settings.Secure.LOCATION_MODE_OFF
            @Suppress("DEPRECATION")
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.LOCATION_MODE, mode)
        }.getOrDefault(false)
        if (directSilent) {
            onRefreshed()
            return true
        }
        if (WirelessAdbEngine.isConnected()) {
            runDirectBackgroundToggle(
                action = { WirelessAdbEngine.setLocationEnabledDirect(next) },
                onSuccess = onRefreshed,
                onNeedSetup = { onNeedUnlockWizard() }
            )
            return true
        }
        Toast.makeText(context, "Ghép nối Gỡ lỗi Wi-Fi 1 lần để bật/tắt Vị trí ngầm 1 chạm", Toast.LENGTH_LONG).show()
        onNeedUnlockWizard()
        return false
    }

    fun togglePowerSavingDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val cur = runCatching { Settings.Global.getInt(context.contentResolver, "low_power", 0) == 1 }.getOrDefault(false)
        val next = !cur
        val directSilent = runCatching {
            Settings.Global.putInt(context.contentResolver, "low_power", if (next) 1 else 0)
        }.getOrDefault(false)
        if (directSilent) {
            onRefreshed()
            return true
        }
        if (WirelessAdbEngine.isConnected()) {
            runDirectBackgroundToggle(
                action = { WirelessAdbEngine.setPowerSavingDirect(next) },
                onSuccess = onRefreshed,
                onNeedSetup = { onNeedUnlockWizard() }
            )
            return true
        }
        Toast.makeText(context, "Ghép nối Gỡ lỗi Wi-Fi 1 lần để bật/tắt Tiết kiệm pin ngầm", Toast.LENGTH_SHORT).show()
        onNeedUnlockWizard()
        return false
    }

    fun toggleNfcDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val cur = runCatching {
            @Suppress("DEPRECATION")
            NfcAdapter.getDefaultAdapter(context)?.isEnabled == true
        }.getOrDefault(false)
        if (WirelessAdbEngine.isConnected()) {
            runDirectBackgroundToggle(
                action = { WirelessAdbEngine.setNfcEnabledDirect(!cur) },
                onSuccess = onRefreshed,
                onNeedSetup = { onNeedUnlockWizard() }
            )
            return true
        }
        onNeedUnlockWizard()
        return false
    }

    fun toggleAirplaneDirect(onRefreshed: () -> Unit, onNeedUnlockWizard: () -> Unit = {}): Boolean {
        val cur = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }.getOrDefault(false)
        if (WirelessAdbEngine.isConnected()) {
            runDirectBackgroundToggle(
                action = { WirelessAdbEngine.setAirplaneModeDirect(!cur) },
                onSuccess = onRefreshed,
                onNeedSetup = { onNeedUnlockWizard() }
            )
            return true
        }
        Toast.makeText(context, "Ghép nối Gỡ lỗi Wi-Fi 1 lần để bật/tắt Máy bay ngầm 1 chạm", Toast.LENGTH_LONG).show()
        onNeedUnlockWizard()
        return false
    }

    fun openWirelessDebuggingSettings() {
        WirelessAdbEngine.openDeveloperWirelessDebugging(context)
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
            val next = !sharedTorchEnabled
            if (next && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && maxTorchStrength > 1) {
                cameraManager.turnOnTorchWithStrengthLevel(camId, currentTorchStrength.coerceIn(1, maxTorchStrength))
            } else {
                cameraManager.setTorchMode(camId, next)
            }
            sharedTorchEnabled = next
            next
        }.getOrElse {
            sharedTorchEnabled = false
            Toast.makeText(context, "Không thể bật đèn pin lúc này", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun setFlashlightStrength(level: Int) {
        val camId = backCameraId ?: return
        currentTorchStrength = level.coerceIn(1, maxTorchStrength.coerceAtLeast(1))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && maxTorchStrength > 1) {
            runCatching {
                sharedTorchEnabled = true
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

    fun setAutoRotateDirect(enabled: Boolean, onNeedPermission: () -> Unit = {}): Boolean {
        if (Settings.System.canWrite(context)) {
            runCatching {
                Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0)
            }
            return true
        }
        if (WirelessAdbEngine.isConnected()) {
            Thread {
                runCatching { WirelessAdbEngine.setAutoRotateEnabledDirect(enabled) }
            }.start()
            return true
        }
        return false
    }

    fun toggleAutoRotate(onNeedPermission: () -> Unit = {}): Boolean {
        val current = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        val next = !current
        if (setAutoRotateDirect(next, onNeedPermission)) return next
        Toast.makeText(context, "Cấp quyền Sửa cài đặt hệ thống để đồng bộ tự xoay hệ thống", Toast.LENGTH_SHORT).show()
        onNeedPermission()
        return false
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

    companion object {
        @Volatile
        var lastKnownState: SystemToggleState = SystemToggleState()
            private set

        @Volatile
        private var sharedTorchEnabled = false
        @Volatile
        private var torchCallbackRegistered = false

        private fun registerGlobalTorchObserver(cm: CameraManager) {
            if (torchCallbackRegistered) return
            torchCallbackRegistered = true
            runCatching {
                cm.registerTorchCallback(
                    object : CameraManager.TorchCallback() {
                        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                            sharedTorchEnabled = enabled
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
            }
        }
    }
}
