package com.flipafk.hub.dexb

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Display
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.flipafk.hub.BuildConfig
import com.flipafk.hub.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class DexbScreenSummary(
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshHz: Int,
    val isWireless: Boolean = false
) {
    val resolutionLabel: String
        get() = String.format(Locale.getDefault(), "%d × %d  ·  %d Hz", width, height, refreshHz)

    val connectionTypeLabel: String
        get() = if (isWireless) "Phản chiếu TV không dây" else "Màn hình cáp ngoài"
}

data class DexbUiState(
    val isConnected: Boolean = false,
    val isBinding: Boolean = false,
    val isBusy: Boolean = false,
    val useWirelessAdb: Boolean = true,
    val isWirelessPaired: Boolean = false,
    val isShizukuRunning: Boolean = false,
    val isShizukuGranted: Boolean = false,
    val savedConnectionPort: Int = 0,
    val sessionOutputId: Int = -1,
    val selectedDisplayId: Int = -1,
    val screens: List<DexbScreenSummary> = emptyList(),
    val softKeyboardEnabled: Boolean = false,
    val autoOpenDexEnabled: Boolean = false,
    val phoneScreenOffEnabled: Boolean = false,
    val statusMessage: String = ""
) {
    val isRunningOnSelected: Boolean
        get() = selectedDisplayId > 0 && sessionOutputId == selectedDisplayId

    val selectedScreen: DexbScreenSummary?
        get() = screens.firstOrNull { it.displayId == selectedDisplayId } ?: screens.firstOrNull()

    val stateLabel: String
        get() = when {
            isBusy -> "Đang xử lý…"
            isRunningOnSelected -> "Đang chạy"
            isConnected -> "Sẵn sàng"
            else -> "Chờ thiết lập"
        }

    val setupLabel: String
        get() = when {
            isConnected -> "Sẵn sàng"
            isBinding -> "Đang kết nối"
            else -> "Chưa xong"
        }

    val backendLabel: String
        get() = if (useWirelessAdb) "ADB không dây" else "Shizuku"
}

/**
 * Trung tâm điều phối toàn bộ tính năng DexB Cá Nhân 1.6 bên trong Pixdesk:
 * - Hỗ trợ song song cả **ADB không dây cục bộ** (`DexbWirelessLink` -> `app_process`) lẫn **Shizuku UserService**.
 * - Mở **Samsung One UI Desktop thật 100%** (cả trực tiếp `SecondaryLauncher` lẫn `PRESENTATION_REQUIRED` Trusted `VirtualDisplay 0x20541`).
 * - Hỗ trợ đầy đủ: Bàn phím ảo khi gắn phím/chuột, Tự mở DeX (`DexbMonitorService`), Tắt màn hình điện thoại khi dùng DeX,
 *   Ô Cài đặt nhanh `Desktop One UI` (`DexbQuickTileService`), và cập nhật `StateFlow<DexbUiState>` theo thời gian thực cho Compose!
 */
class DexbEngineManager private constructor(val appContext: Context) {

    val mainHandler = Handler(Looper.getMainLooper())
    val worker: ExecutorService = Executors.newSingleThreadExecutor()
    val wireless: DexbWirelessLink = DexbWirelessLink(this)

    private val clientToken: IBinder = Binder()
    @Volatile var service: IDexbDesktop? = null
    @Volatile var binding: Boolean = false
    @Volatile var exiting: Boolean = false
    @Volatile var sessionOutput: Int = -1
    @Volatile var status: String = ""
    @Volatile var presentation: DexbHdmiPresentation? = null
    @Volatile var autoReady: Runnable? = null

    private var generation: Int = 0
    private var selectedDisplayId: Int = -1
    private var busy: Boolean = false
    @Volatile private var tileTogglePending: Boolean = false
    private var shizukuListenersRegistered = false
    private var displayListenerRegistered = false

    private val _uiState = MutableStateFlow(DexbUiState())
    val uiState: StateFlow<DexbUiState> = _uiState.asStateFlow()

    private val bindTimeout = Runnable {
        if (binding) {
            binding = false
            status = "Shizuku chưa kết nối được bộ điều khiển."
            changed()
        }
    }

    private val shizukuConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (!wireless.selected() && binder != null) {
                connected(binder)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            if (wireless.selected()) return
            binding = false
            service = null
            changed()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = changed()
        override fun onDisplayRemoved(displayId: Int) = changed()
        override fun onDisplayChanged(displayId: Int) = changed()
    }

    init {
        registerShizukuListenersSafe()
        registerDisplayListenerSafe()
        if (autoOpenEnabled()) {
            startMonitorService()
        }
        changed()
    }

    private fun userPrefs() = appContext.getSharedPreferences(PREFS_USER, Context.MODE_PRIVATE)
    private fun wirelessPrefs() = appContext.getSharedPreferences(DexbLocalAdb.PREFS_WIRELESS, Context.MODE_PRIVATE)

    private fun registerShizukuListenersSafe() {
        if (shizukuListenersRegistered) return
        shizukuListenersRegistered = true
        runCatching {
            Shizuku.addBinderReceivedListenerSticky {
                mainHandler.post { connect() }
            }
            Shizuku.addBinderDeadListener {
                mainHandler.post {
                    if (wireless.selected()) return@post
                    service = null
                    binding = false
                    changed()
                }
            }
            Shizuku.addRequestPermissionResultListener { _, grantResult ->
                mainHandler.post {
                    status = if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        ""
                    } else {
                        "Bạn có thể cấp lại quyền trong Shizuku."
                    }
                    connect()
                }
            }
        }
    }

    private fun registerDisplayListenerSafe() {
        if (displayListenerRegistered) return
        displayListenerRegistered = true
        runCatching {
            appContext.getSystemService(DisplayManager::class.java)
                .registerDisplayListener(displayListener, mainHandler)
        }
    }

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun shizukuGranted(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun shizukuArgs(): Shizuku.UserServiceArgs {
        return Shizuku.UserServiceArgs(ComponentName(appContext, DexbDesktopService::class.java))
            .processNameSuffix("desktop")
            .daemon(true)
            .version(BuildConfig.VERSION_CODE)
    }

    fun screens(): Array<Display> {
        val dm = appContext.getSystemService(DisplayManager::class.java)
        val byId = LinkedHashMap<Int, Display>()
        val presDisplays = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        val presIds = HashSet<Int>()
        for (d in presDisplays) {
            if (d.name == DexbDesktopService.VIRTUAL_DISPLAY_NAME) continue
            if (d.displayId == Display.DEFAULT_DISPLAY) continue
            presIds.add(d.displayId)
            byId[d.displayId] = d
        }
        // Quét bổ sung mọi màn hình rời / TV phản chiếu (Smart View / Miracast / HDMI) đang hoạt động
        for (d in dm.displays) {
            if (byId.containsKey(d.displayId)) continue
            if (d.name == DexbDesktopService.VIRTUAL_DISPLAY_NAME) continue
            if (com.flipafk.hub.model.DisplayProfile.isRealExternalDisplay(d, presIds)) {
                byId[d.displayId] = d
            }
        }
        return byId.values.toTypedArray()
    }

    fun selectDisplay(displayId: Int) {
        selectedDisplayId = displayId
        changed()
    }

    fun softKeyboardEnabled(): Boolean = userPrefs().getBoolean(KEY_SOFT_KEYBOARD, false)
    fun autoOpenEnabled(): Boolean = userPrefs().getBoolean(KEY_MONITOR, false)
    fun phoneScreenOff(): Boolean = userPrefs().getBoolean(KEY_PHONE_SCREEN_OFF, false)

    fun connect() {
        if (exiting) return
        if (wireless.selected()) {
            wireless.connect()
            changed()
            return
        }
        if (service == null && !binding && shizukuGranted()) {
            binding = true
            try {
                Shizuku.bindUserService(shizukuArgs(), shizukuConnection)
                mainHandler.removeCallbacks(bindTimeout)
                mainHandler.postDelayed(bindTimeout, 12_000L)
            } catch (e: RuntimeException) {
                binding = false
                status = e.message ?: "Không kết nối được Shizuku."
            }
        }
        changed()
    }

    fun connected(binder: IBinder) {
        binding = false
        mainHandler.removeCallbacks(bindTimeout)
        try {
            val svc = IDexbDesktop.Stub.asInterface(binder)
                ?: throw IllegalStateException("Binder không hợp lệ.")
            service = svc
            svc.attachOwner(clientToken)
            val prefs = userPrefs()
            if (prefs.contains(KEY_SOFT_KEYBOARD)) {
                svc.setSoftKeyboard(prefs.getBoolean(KEY_SOFT_KEYBOARD, false))
            }
            status = ""
            changed()
            autoReady?.run()
        } catch (_: Exception) {
            service = null
            status = "Bộ điều khiển desktop đã ngắt."
            changed()
        }
    }

    fun pairComplete() {
        exiting = false
        if (!wireless.selected()) {
            val hadShizuku = service != null || binding
            endSession(exiting = false)
            if (hadShizuku) {
                worker.execute {
                    runCatching {
                        Shizuku.unbindUserService(shizukuArgs(), shizukuConnection, true)
                    }.onFailure {
                        Log.w(TAG, "Closing previous Shizuku connection", it)
                    }
                }
            }
            service = null
            binding = false
            mainHandler.removeCallbacks(bindTimeout)
            wireless.select()
        }
        wireless.retry()
    }

    fun toggleDesktop(targetDisplayId: Int? = null, onResult: ((String) -> Unit)? = null) {
        exiting = false
        val allScreens = screens()
        val resolvedId = targetDisplayId
            ?: selectedDisplayId.takeIf { id -> allScreens.any { it.displayId == id } }
            ?: allScreens.firstOrNull()?.displayId
            ?: -1
        if (resolvedId <= 0 || busy) {
            onResult?.invoke("Chưa kết nối màn hình ngoài.")
            return
        }
        selectedDisplayId = resolvedId
        if (service == null) {
            connect()
            onResult?.invoke("Bộ điều khiển desktop chưa sẵn sàng. Hãy ghép đôi ADB không dây trong Thiết lập.")
            return
        }
        val shouldOpen = sessionOutput != resolvedId
        busy = true
        changed()
        execute(resolvedId, shouldOpen) { msg ->
            busy = false
            changed()
            onResult?.invoke(msg)
        }
    }

    fun execute(displayId: Int, open: Boolean, callback: (String) -> Unit) {
        if (exiting) return
        val gen = generation
        val svc = service
        if (svc == null) {
            callback("Bộ điều khiển desktop chưa sẵn sàng.")
            return
        }
        if (open && sessionOutput != displayId) {
            sessionOutput = displayId
            startMonitorService()
        }
        worker.execute {
            val result = try {
                if (open) svc.openDesktop(displayId) else svc.restoreDisplay(displayId)
            } catch (e: Exception) {
                "Lỗi kết nối desktop: ${e.message}"
            }
            mainHandler.post {
                if (exiting || generation != gen) return@post
                if (result == DexbDesktopService.PRESENTATION_REQUIRED) {
                    showDesktopPresentation(displayId, svc) { presResult ->
                        if (exiting || generation != gen) return@showDesktopPresentation
                        if (!presResult.startsWith("Đã mở")) {
                            sessionEnded()
                        } else {
                            applyPhoneScreen()
                        }
                        status = presResult
                        callback(presResult)
                        changed()
                    }
                    return@post
                }
                if (open && result.startsWith("Đã mở")) {
                    applyPhoneScreen()
                } else {
                    sessionEnded()
                }
                if (!open) {
                    val pres = presentation
                    if (pres != null && pres.output == displayId && !result.startsWith("Lỗi")) {
                        pres.dismiss()
                    }
                }
                status = result
                callback(result)
                changed()
            }
        }
    }

    private fun showDesktopPresentation(displayId: Int, svc: IDexbDesktop, callback: (String) -> Unit) {
        val current = presentation
        if (current != null && current.output != displayId) {
            callback("Một màn hình khác đang dùng desktop.")
            return
        }
        if (current != null) {
            current.whenReady(callback)
            return
        }
        val display = appContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)
        if (display == null) {
            callback("Màn hình ngoài đã ngắt.")
            return
        }
        try {
            val pres = DexbHdmiPresentation(this, display, svc)
            presentation = pres
            pres.whenReady(callback)
            pres.show()
        } catch (e: RuntimeException) {
            presentation?.shut()
            status = "Không mở được màn hình ngoài: ${e.message}"
            changed()
            callback(status)
        }
    }

    fun setSoftKeyboard(enabled: Boolean, onDone: ((String) -> Unit)? = null) {
        val svc = service
        if (svc == null) {
            userPrefs().edit().putBoolean(KEY_SOFT_KEYBOARD, enabled).apply()
            changed()
            onDone?.invoke("")
            return
        }
        worker.execute {
            val err = try {
                svc.setSoftKeyboard(enabled)
            } catch (e: Exception) {
                "Lỗi bàn phím: ${e.message}"
            }
            mainHandler.post {
                if (err.isEmpty()) {
                    userPrefs().edit().putBoolean(KEY_SOFT_KEYBOARD, enabled).apply()
                } else {
                    status = err
                }
                changed()
                onDone?.invoke(err)
            }
        }
    }

    fun setAutoOpenDex(enabled: Boolean) {
        userPrefs().edit().putBoolean(KEY_MONITOR, enabled).apply()
        if (enabled) {
            startMonitorService()
        } else if (sessionOutput < 0) {
            stopMonitorService()
        }
        changed()
    }

    fun setPhoneScreenOff(off: Boolean) {
        userPrefs().edit().putBoolean(KEY_PHONE_SCREEN_OFF, off).apply()
        applyPhoneScreen()
        changed()
    }

    fun applyPhoneScreen() {
        val svc = service ?: return
        if (sessionOutput < 0) return
        val wantOff = phoneScreenOff()
        val gen = generation
        worker.execute {
            val err = try {
                svc.setPhoneScreenOff(wantOff)
            } catch (_: Exception) {
                "Bộ điều khiển màn hình đã ngắt."
            }
            if (err.isNotEmpty()) {
                mainHandler.post {
                    if (generation == gen && phoneScreenOff() == wantOff && sessionOutput >= 0) {
                        status = err
                        Toast.makeText(appContext, err, Toast.LENGTH_LONG).show()
                        changed()
                    }
                }
            }
        }
    }

    fun saveFallbackPortAndReconnect(portRaw: String): String? {
        val trimmed = portRaw.trim()
        val parsedPort = if (trimmed.isEmpty()) {
            0
        } else {
            val p = trimmed.toIntOrNull()
            if (p == null || p !in 1..65535) {
                return "Nhập cổng từ 1 đến 65535."
            }
            p
        }
        wirelessPrefs().edit().putInt(DexbLocalAdb.KEY_CONNECTION_PORT, parsedPort).apply()
        if (!wireless.isPaired()) {
            status = "Hãy ghép đôi trước khi kết nối."
            changed()
            return status
        }
        pairComplete()
        return null
    }

    fun startPairingServiceAndOpenWirelessSettings(context: Context) {
        exiting = false
        val pairIntent = Intent(context, DexbPairingService::class.java).setAction(DexbPairingService.ACTION_BEGIN)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, pairIntent)
            } else {
                context.startService(pairIntent)
            }
        }
        val devIntent = Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS").apply {
            putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(devIntent) }.onFailure {
            runCatching {
                context.startActivity(Intent("android.settings.SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun switchToShizuku() {
        endSession(exiting = false)
        wireless.useShizuku()
        changed()
    }

    fun connectOrRequestShizuku(context: Context) {
        if (!isShizukuRunning()) {
            val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(launch) }
            } else {
                Toast.makeText(context, "Chưa cài Shizuku.", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (!shizukuGranted()) {
            runCatching { Shizuku.requestPermission(119) }
        } else {
            wireless.useShizuku()
        }
    }

    fun requestAddQuickTile(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = activity.getSystemService(StatusBarManager::class.java)
            sbm.requestAddTileService(
                ComponentName(activity, DexbQuickTileService::class.java),
                "Desktop One UI",
                Icon.createWithResource(activity, R.drawable.ic_dexb_desktop),
                activity.mainExecutor
            ) { resultCode ->
                if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                    resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                ) {
                    Toast.makeText(activity, "Đã thêm ô Desktop One UI vào Cài đặt nhanh.", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            Toast.makeText(
                activity,
                "Kéo Cài đặt nhanh xuống → bấm biểu tượng Sửa (bút chì) để thêm ô 'Desktop One UI'.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun sessionEnded() {
        sessionOutput = -1
        if (!autoOpenEnabled()) {
            stopMonitorService()
        }
    }

    fun endSession(exiting: Boolean) {
        generation++
        if (exiting) {
            this.exiting = true
        }
        sessionEnded()
        if (exiting) {
            stopMonitorService()
            runCatching { appContext.stopService(Intent(appContext, DexbPairingService::class.java)) }
        }
        presentation?.let {
            runCatching { it.dismiss() }
            presentation = null
        }
        val svc = service
        if (svc != null) {
            worker.execute {
                runCatching { svc.endSession() }
            }
        }
        if (exiting && wireless.selected()) {
            wireless.cancel()
        }
        status = ""
        changed()
    }

    private fun startMonitorService() {
        val intent = Intent(appContext, DexbMonitorService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(appContext, intent)
            } else {
                appContext.startService(intent)
            }
        }
    }

    private fun stopMonitorService() {
        runCatching { appContext.stopService(Intent(appContext, DexbMonitorService::class.java)) }
    }

    fun requestTileToggleWhenReady() {
        exiting = false
        tileTogglePending = true
        connect()
        tryConsumeTileToggle()
    }

    private fun tryConsumeTileToggle() {
        if (!tileTogglePending) return
        val allScreens = screens()
        if (allScreens.isEmpty()) {
            tileTogglePending = false
            return
        }
        val targetId = selectedDisplayId.takeIf { id -> allScreens.any { it.displayId == id } }
            ?: allScreens.first().displayId
        if (service != null && targetId > 0 && !busy) {
            tileTogglePending = false
            mainHandler.post {
                toggleDesktop(targetId) { msg ->
                    if (msg.isNotBlank()) {
                        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun changed() {
        val dispList = screens()
        var chosen: Display? = null
        for (d in dispList) {
            if (d.displayId == selectedDisplayId || d.displayId == sessionOutput) {
                chosen = d
                if (d.displayId == selectedDisplayId) break
            }
        }
        if (chosen == null && dispList.size == 1) {
            chosen = dispList[0]
        }
        selectedDisplayId = chosen?.displayId ?: -1

        val summaries = dispList.map { d ->
            val m = d.mode
            val isWireless = com.flipafk.hub.data.CoverAppLauncher.isWirelessOrMirrorDisplay(d)
            DexbScreenSummary(
                displayId = d.displayId,
                name = d.name ?: "Màn hình #${d.displayId}",
                width = m.physicalWidth,
                height = m.physicalHeight,
                refreshHz = Math.round(d.refreshRate),
                isWireless = isWireless
            )
        }

        _uiState.value = DexbUiState(
            isConnected = service != null,
            isBinding = binding,
            isBusy = busy,
            useWirelessAdb = wireless.selected(),
            isWirelessPaired = wireless.isPaired(),
            isShizukuRunning = isShizukuRunning(),
            isShizukuGranted = shizukuGranted(),
            savedConnectionPort = wirelessPrefs().getInt(DexbLocalAdb.KEY_CONNECTION_PORT, 0),
            sessionOutputId = sessionOutput,
            selectedDisplayId = selectedDisplayId,
            screens = summaries,
            softKeyboardEnabled = softKeyboardEnabled(),
            autoOpenDexEnabled = autoOpenEnabled(),
            phoneScreenOffEnabled = phoneScreenOff(),
            statusMessage = status
        )

        DexbQuickTileService.refresh(appContext)
        if (tileTogglePending) {
            tryConsumeTileToggle()
        }
    }

    companion object {
        private const val TAG = "PixdeskDexbEngine"
        private const val PREFS_USER = "dexb_user"
        private const val KEY_SOFT_KEYBOARD = "softKeyboard"
        private const val KEY_MONITOR = "monitor"
        private const val KEY_PHONE_SCREEN_OFF = "phoneScreenOff"

        @Volatile
        private var instance: DexbEngineManager? = null

        fun get(context: Context): DexbEngineManager {
            return instance ?: synchronized(this) {
                instance ?: DexbEngineManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
