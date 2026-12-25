package com.flipafk.hub.cover

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.quickpanel.QuickTileOrderStore
import com.flipafk.hub.service.CoverWorkspaceService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import vn.chrelay.dexbpersonal2.feature.wirelessadb.service.AdbReconnectJobService
import java.io.File

enum class CoverCutoutRatioMode(val id: String, val label: String) {
    SAFE_AREA("safe_area", "Né camera"),
    FULL_FLEX("full_flex", "Tràn màn"),
    MINI_DESKTOP("mini_desktop", "Thu nhỏ");

    companion object {
        fun fromId(id: String?): CoverCutoutRatioMode =
            entries.firstOrNull { it.id == id } ?: SAFE_AREA
    }
}

data class PerAppCoverProfile(
    val packageName: String,
    val ratioMode: CoverCutoutRatioMode = CoverCutoutRatioMode.SAFE_AREA,
    val rotationDegrees: Int = 0,
    val compactDpi: Int = 240
)

/**
 * Lưu cấu hình tỷ lệ 3 chế độ (An toàn / Toàn Flex / Mini DPI) và xoay 4 hướng (0°/90°/180°/270°)
 * riêng cho từng ứng dụng trên màn hình ngoài + hỗ trợ Sao lưu / Khôi phục JSON 1 chạm!
 */
object AppDisplayProfileStore {
    private const val PREFS = "pixdesk_full_cover_os_profiles"
    private const val KEY_PROFILES = "per_app_profiles_v1"

    private val _profiles = MutableStateFlow<Map<String, PerAppCoverProfile>>(emptyMap())
    val profiles: StateFlow<Map<String, PerAppCoverProfile>> = _profiles.asStateFlow()

    @Volatile private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PROFILES, null) ?: return
        _profiles.value = parseProfiles(raw)
    }

    fun getFor(pkg: String): PerAppCoverProfile =
        _profiles.value[pkg] ?: PerAppCoverProfile(pkg)

    fun saveFor(context: Context, profile: PerAppCoverProfile) {
        init(context)
        val norm = profile.copy(rotationDegrees = ((profile.rotationDegrees % 360) + 360) % 360)
        val next = _profiles.value.toMutableMap().apply { put(norm.packageName, norm) }
        _profiles.value = next
        persist(context.applicationContext, next)
    }

    fun exportFullCoverOsBackupJson(context: Context): String {
        init(context)
        val settings = AppRepository.settingsFlow.value
        val root = JSONObject()
        root.put("app", "Pixdesk_FullCoverOS")
        root.put("schemaVersion", 1)
        root.put("exportedAtMs", System.currentTimeMillis())
        root.put("coverCutoutMode", settings.coverCutoutMode)
        root.put("coverAutoRotateEnabled", settings.coverAutoRotateEnabled)
        root.put("coverRotationDegrees", settings.coverRotationDegrees)
        root.put("coverGridColumns", settings.coverGridColumns)
        root.put("iconScalePercent", settings.iconScalePercent)
        root.put("deadInnerScreenLockEnabled", settings.deadInnerScreenLockEnabled)
        root.put("emergencyHardwareKeysEnabled", settings.emergencyHardwareKeysEnabled)
        root.put("bootAutoStartCoverOs", settings.bootAutoStartCoverOs)
        root.put("coverSunlightHighContrast", settings.coverSunlightHighContrast)
        root.put("autoHideDexTaskbar", settings.autoHideDexTaskbar)
        root.put("dexResolutionPreset", settings.dexResolutionPreset)

        val arr = JSONArray()
        _profiles.value.values.forEach { p ->
            arr.put(JSONObject().apply {
                put("pkg", p.packageName)
                put("ratio", p.ratioMode.id)
                put("rot", p.rotationDegrees)
                put("dpi", p.compactDpi)
            })
        }
        root.put("perAppProfiles", arr)
        QuickTileOrderStore.init(context)
        root.put("quickPanelConfig", QuickTileOrderStore.toJsonObject())
        return root.toString(2)
    }

    fun importFullCoverOsBackupJson(context: Context, repo: AppRepository, rawJson: String): Boolean {
        return runCatching {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("perAppProfiles")
            if (arr != null) {
                val restored = parseProfiles(arr.toString())
                _profiles.value = restored
                persist(context.applicationContext, restored)
            }
            QuickTileOrderStore.importFromJsonObject(context, root.optJSONObject("quickPanelConfig"))
            val cur = AppRepository.settingsFlow.value
            repo.savePixdeskSettings(
                cur.copy(
                    coverCutoutMode = root.optString("coverCutoutMode", cur.coverCutoutMode),
                    coverAutoRotateEnabled = root.optBoolean("coverAutoRotateEnabled", cur.coverAutoRotateEnabled),
                    coverRotationDegrees = root.optInt("coverRotationDegrees", cur.coverRotationDegrees),
                    coverGridColumns = root.optInt("coverGridColumns", cur.coverGridColumns),
                    iconScalePercent = root.optInt("iconScalePercent", cur.iconScalePercent),
                    deadInnerScreenLockEnabled = false,
                    innerTouchLocked = false,
                    emergencyHardwareKeysEnabled = root.optBoolean("emergencyHardwareKeysEnabled", cur.emergencyHardwareKeysEnabled),
                    bootAutoStartCoverOs = root.optBoolean("bootAutoStartCoverOs", cur.bootAutoStartCoverOs),
                    coverSunlightHighContrast = root.optBoolean("coverSunlightHighContrast", cur.coverSunlightHighContrast),
                    autoHideDexTaskbar = root.optBoolean("autoHideDexTaskbar", cur.autoHideDexTaskbar),
                    dexResolutionPreset = root.optString("dexResolutionPreset", cur.dexResolutionPreset)
                )
            )
            true
        }.getOrDefault(false)
    }

    private fun parseProfiles(raw: String): Map<String, PerAppCoverProfile> = runCatching {
        val map = LinkedHashMap<String, PerAppCoverProfile>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pkg = o.optString("pkg")
            if (pkg.isBlank()) continue
            map[pkg] = PerAppCoverProfile(
                packageName = pkg,
                ratioMode = CoverCutoutRatioMode.fromId(o.optString("ratio")),
                rotationDegrees = o.optInt("rot", 0),
                compactDpi = o.optInt("dpi", 240)
            )
        }
        map
    }.getOrDefault(emptyMap())

    private fun persist(ctx: Context, map: Map<String, PerAppCoverProfile>) {
        val arr = JSONArray()
        map.values.forEach { p ->
            arr.put(JSONObject().apply {
                put("pkg", p.packageName)
                put("ratio", p.ratioMode.id)
                put("rot", p.rotationDegrees)
                put("dpi", p.compactDpi)
            })
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILES, arr.toString())
            .apply()
    }
}

data class RollbackGuardState(
    val isAwaitingConfirm: Boolean = false,
    val targetDisplayId: Int = Display.INVALID_DISPLAY,
    val description: String = "",
    val secondsRemaining: Int = 0
)

/**
 * SAFE ROLLBACK WATCHDOG 15 GIÂY (2 lớp bảo vệ chống kẹt màn ngoài khi đổi DPI):
 * - Lớp 1: Đồng hồ đếm ngược 15 giây hiển thị ngay trên màn hình ngoài.
 * - Lớp 2: Tiến trình Shell độc lập (`sleep 16`) tự động chạy `wm density reset -d <id>`
 *   ngay cả khi màn hình cảm ứng bị lệch/treo không bấm được!
 */
object SafeRollbackWatchdog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(RollbackGuardState())
    val state: StateFlow<RollbackGuardState> = _state.asStateFlow()

    private var countdownJob: Job? = null
    @Volatile private var activeTokenPath: String? = null
    @Volatile private var activeDisplayId: Int = Display.INVALID_DISPLAY

    fun applyCoverDpiWithWatchdog(context: Context, coverDisplayId: Int, targetDpi: Int): Boolean {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val disp = dm.getDisplay(coverDisplayId) ?: return false
        if (coverDisplayId == Display.DEFAULT_DISPLAY || !DisplayProfile.isBuiltInCoverDisplay(disp)) return false
        if (!WirelessAdbEngine.isConnected()) return false

        val safeDpi = targetDpi.coerceIn(190, 420)
        val token = "/data/local/tmp/pixdesk_wm_ok_${System.currentTimeMillis()}"
        activeTokenPath = token
        activeDisplayId = coverDisplayId
        CoverTaskGuard.markCustomGeometryApplied(true)

        WirelessAdbEngine.execShellAsync(
            "wm density $safeDpi -d $coverDisplayId; " +
                "sh -c 'sleep 16; if [ ! -f $token ]; then wm density reset -d $coverDisplayId; wm size reset -d $coverDisplayId; fi; rm -f $token' >/dev/null 2>&1 &"
        )

        countdownJob?.cancel()
        countdownJob = scope.launch {
            for (sec in 15 downTo 1) {
                _state.value = RollbackGuardState(
                    isAwaitingConfirm = true,
                    targetDisplayId = coverDisplayId,
                    description = "Mini DPI (${safeDpi}dpi) · màn #$coverDisplayId",
                    secondsRemaining = sec
                )
                delay(1000L)
            }
            rollbackNow()
        }
        return true
    }

    fun confirmKeepChanges() {
        countdownJob?.cancel()
        val token = activeTokenPath
        if (!token.isNullOrBlank()) {
            WirelessAdbEngine.execShellAsync("touch $token")
        }
        activeTokenPath = null
        _state.value = RollbackGuardState()
    }

    fun rollbackNow() {
        countdownJob?.cancel()
        val dispId = activeDisplayId
        val token = activeTokenPath
        if (dispId != Display.INVALID_DISPLAY && dispId != Display.DEFAULT_DISPLAY) {
            WirelessAdbEngine.execShellAsync(
                "rm -f ${token ?: "/data/local/tmp/pixdesk_none"}; wm density reset -d $dispId; wm size reset -d $dispId"
            )
        }
        activeTokenPath = null
        activeDisplayId = Display.INVALID_DISPLAY
        CoverTaskGuard.markCustomGeometryApplied(false)
        _state.value = RollbackGuardState()
    }
}

data class InnerRescueState(
    val isActive: Boolean = false,
    val stuckPackageName: String = "",
    val stuckLabel: String = "",
    val previewBitmap: Bitmap? = null,
    val isFlagSecureDetected: Boolean = false,
    val innerWidthPx: Int = 1080,
    val innerHeightPx: Int = 2640,
    val statusHint: String = ""
)

/**
 * Cầu nối cứu hộ màn hình trong bị hỏng (InnerScreenRescueBridge):
 * - Chụp khung hình nội bộ màn trong (Display #0) qua ADB/Shizuku -> phát hiện tự động màn đen FLAG_SECURE
 *   và hỗ trợ chuyển tiếp thao tác chạm tọa độ chuẩn hóa (0..1) sang Display #0!
 */
object InnerScreenRescueBridge {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(InnerRescueState())
    val state: StateFlow<InnerRescueState> = _state.asStateFlow()

    fun captureInnerDisplayFrameAsync(packageName: String, appLabel: String) {
        if (!WirelessAdbEngine.isConnected()) {
            _state.value = InnerRescueState(
                isActive = true,
                stuckPackageName = packageName,
                stuckLabel = appLabel,
                isFlagSecureDetected = false,
                statusHint = "Chưa bật ADB Wi-Fi — hãy bấm trực tiếp các nút Trợ năng bên dưới hoặc cắm HDMI DeX."
            )
            return
        }
        ioScope.launch {
            val tmp = "/data/local/tmp/pixdesk_inner_rescue.png"
            WirelessAdbEngine.execShell("screencap -d 0 -p $tmp")
            val bmp = runCatching {
                val f = File(tmp)
                if (f.exists() && f.length() > 128) {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(tmp, opts)
                } else null
            }.getOrNull()
            val isBlack = bmp == null || isMostlyBlackFrame(bmp)
            mainHandler.post {
                _state.value = InnerRescueState(
                    isActive = true,
                    stuckPackageName = packageName,
                    stuckLabel = appLabel,
                    previewBitmap = if (isBlack) null else bmp,
                    isFlagSecureDetected = isBlack,
                    innerWidthPx = (bmp?.width ?: 540) * 2,
                    innerHeightPx = (bmp?.height ?: 1320) * 2,
                    statusHint = if (isBlack) {
                        "⚠ App bật FLAG_SECURE (Ngân hàng/DRM) nên khung mirror bị đen — hãy bấm nút Trợ năng bên dưới hoặc cắm HDMI DeX!"
                    } else {
                        "Chạm trực tiếp vào cửa sổ thu nhỏ để thao tác màn hình trong từ xa!"
                    }
                )
            }
        }
    }

    fun forwardTapNormalized(normX: Float, normY: Float) {
        val st = _state.value
        val ix = (normX.coerceIn(0f, 1f) * st.innerWidthPx).toInt()
        val iy = (normY.coerceIn(0f, 1f) * st.innerHeightPx).toInt()
        WirelessAdbEngine.execShellAsync("input -d 0 tap $ix $iy")
    }

    fun dismiss() {
        _state.value = InnerRescueState()
    }

    private fun isMostlyBlackFrame(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return true
        for (gx in 1..5) {
            for (gy in 1..5) {
                val px = bmp.getPixel((w * gx) / 6, (h * gy) / 6)
                if (Color.red(px) > 6 || Color.green(px) > 6 || Color.blue(px) > 6) return false
            }
        }
        return true
    }
}

/**
 * Tự động khởi động lại Cover Workspace & Full Cover OS sau khi người dùng mở khóa lần đầu sau Reboot!
 */
class BootCompletedCoverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_USER_UNLOCKED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val repo = AppRepository(context.applicationContext)
        val settings = runCatching { repo.loadPixdeskSettings() }.getOrNull() ?: return
        if (settings.pixdeskEnabled) AdbReconnectJobService.schedule(context)
        if (!settings.pixdeskEnabled || !settings.bootAutoStartCoverOs) return

        // Khi vừa cập nhật APK (`MY_PACKAGE_REPLACED`), KHÔNG tự bật ForegroundService / CoverActivity từ nền
        // để tránh ForegroundServiceStartNotAllowedException trên Android 14/15 (targetSdk 35) và không làm đen/trắng màn hình!
        if (action == Intent.ACTION_MY_PACKAGE_REPLACED) return

        val svcAction = if (settings.deadInnerScreenLockEnabled) {
            CoverWorkspaceService.ACTION_LAUNCH_COVER_ACTIVITY
        } else {
            CoverWorkspaceService.ACTION_START
        }
        val svcIntent = Intent(context, CoverWorkspaceService::class.java).setAction(svcAction)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svcIntent)
            } else {
                context.startService(svcIntent)
            }
        }
    }
}
