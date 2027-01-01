package com.flipafk.hub.data

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.flipafk.hub.MainActivity
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PairingPanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import vn.chrelay.dexbpersonal2.Dexb2Container

enum class PairingStep { IDLE, OPEN_DIALOG, ENTER_CODE, PAIRING, DONE, FAILED }

data class PairingUi(val step: PairingStep = PairingStep.IDLE, val message: String = "") {
    val isRunning: Boolean get() = step != PairingStep.IDLE && step != PairingStep.DONE
    val acceptsCode: Boolean get() = step == PairingStep.ENTER_CODE || step == PairingStep.FAILED
}

/**
 * Quy trình ghép đôi duy nhất của Pixdesk.
 *
 * Cài đặt của Android đóng hộp mã, và đóng luôn cổng ghép đôi, ngay khi người dùng chuyển sang ứng dụng khác. Vì vậy
 * mọi bước diễn ra ngay trên trang Cài đặt: Trợ năng đọc mã giúp, hoặc người dùng bấm mã trong bảng nổi hay thông báo.
 */
object PairingAssistant {

    private const val SESSION_MS = 5 * 60_000L
    private const val POLL_MS = 700L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val submitting = Mutex()
    private var session: Job? = null
    private var panel: PairingPanel? = null

    /** Mã vừa thử không được: không thử lại mã đó, chờ người dùng lấy mã mới. */
    @Volatile private var failedCode = ""

    private val _ui = MutableStateFlow(PairingUi())
    val ui: StateFlow<PairingUi> = _ui.asStateFlow()

    private fun repository(context: Context) = Dexb2Container.get(context).wirelessAdbRepository

    /** Có bảng nổi hoặc thông báo để nhập mã hay không. Không có cả hai thì cần xin quyền thông báo trước. */
    fun canAskForCode(context: Context): Boolean =
        FlipControlAccessibilityService.current != null || Settings.canDrawOverlays(context) ||
            WirelessAdbNotificationHelper.hasNotificationPermission(context)

    fun start(context: Context) {
        val app = context.applicationContext
        val displayId = CoverAppLauncher.resolveActivePhoneDisplayId(CoverAppLauncher.getForegroundActivity() ?: context)
        session?.cancel()
        failedCode = ""
        update(app, PairingStep.OPEN_DIALOG, "Chạm \"Ghép nối thiết bị bằng mã ghép nối\" và để nguyên hộp mã.")
        keepProcessAwake(app)
        mainHandler.post {
            panel?.hide()
            panel = PairingPanel(app, displayId).also { it.show(_ui.value) }
        }
        WirelessAdbEngine.startPortDiscovery(app)
        session = scope.launch {
            val running = launch { repository(app).setPairingActive(true) }
            enableDebuggingIfAllowed(app)
            mainHandler.post { WirelessAdbEngine.openDeveloperWirelessDebugging(app) }
            running.join()
            val finished = withTimeoutOrNull(SESSION_MS) {
                watchPort(app).let { portWatcher ->
                    try {
                        watchDialog(app)
                    } finally {
                        portWatcher.cancel()
                    }
                }
            }
            if (finished == null) stop(app)
        }
    }

    /** Đọc hộp mã cho tới khi ghép đôi xong. */
    private suspend fun watchDialog(app: Context) {
        while (_ui.value.step != PairingStep.DONE) {
            val dialog = FlipControlAccessibilityService.readPairingDialog()
            if (dialog != null && dialog.code != failedCode && _ui.value.step != PairingStep.PAIRING) {
                submit(app, dialog.code, dialog.port)
            }
            delay(POLL_MS)
        }
    }

    private fun CoroutineScope.watchPort(app: Context) = launch {
        WirelessAdbEngine.state.map { it.discoveredPairPort }.distinctUntilChanged().collect { port ->
            val step = _ui.value.step
            when {
                step == PairingStep.PAIRING || step == PairingStep.DONE -> Unit
                // Chờ thêm một nhịp để Trợ năng có cơ hội đọc mã trước khi nhờ người dùng bấm.
                port.isNotBlank() -> {
                    delay(1_600L)
                    if (_ui.value.step == PairingStep.OPEN_DIALOG || _ui.value.step == PairingStep.FAILED) {
                        update(app, PairingStep.ENTER_CODE, "Bấm 6 số đang hiện trong hộp mã.")
                    }
                }
                step == PairingStep.ENTER_CODE ->
                    update(app, PairingStep.OPEN_DIALOG, "Hộp mã đã đóng. Mở lại \"Ghép nối thiết bị bằng mã ghép nối\".")
            }
        }
    }

    fun submitAsync(context: Context, code: String, port: Int = 0) {
        val app = context.applicationContext
        scope.launch { submit(app, code, port) }
    }

    /** [port] bằng 0 thì dùng cổng đang mở mà mDNS báo. Trả về `true` khi đã ghép đôi và nối xong. */
    suspend fun submit(context: Context, code: String, port: Int = 0): Boolean {
        val app = context.applicationContext
        if (!submitting.tryLock()) return false
        try {
            update(app, PairingStep.PAIRING, "Đang ghép đôi…")
            val target = port.takeIf { it > 0 } ?: awaitPort()
            if (target == 0) {
                update(app, PairingStep.FAILED, "Chưa thấy hộp mã nào đang mở. Mở hộp mã rồi thử lại, hoặc trả lời trong thông báo: số cổng, dấu cách, rồi 6 số.")
                return false
            }
            var failure = WirelessAdbEngine.pair(app, target, code)
            if (failure == PairingFailure.DIALOG_CLOSED) {
                // Cổng đổi mỗi lần mở hộp mã, và mDNS có thể báo cổng mới chậm một nhịp.
                delay(1_000L)
                val newer = WirelessAdbEngine.state.value.discoveredPairPort.toIntOrNull() ?: 0
                if (newer > 0 && newer != target) failure = WirelessAdbEngine.pair(app, newer, code)
            }
            if (failure != null) {
                failedCode = code
                update(app, PairingStep.FAILED, failure.message)
                return false
            }
            val connected = WirelessAdbEngine.isConnected()
            update(
                app,
                PairingStep.DONE,
                if (connected) "Đã nối xong. Từ nay Pixdesk tự nối lại." else "Đã ghép đôi. Mở Pixdesk và bấm Kết nối lại để hoàn tất."
            )
            finish(app)
            return connected
        } finally {
            submitting.unlock()
        }
    }

    private suspend fun awaitPort(): Int {
        repeat(12) {
            WirelessAdbEngine.state.value.discoveredPairPort.toIntOrNull()?.let { return it }
            delay(250L)
        }
        return 0
    }

    private fun finish(app: Context) {
        scope.launch {
            repository(app).setPairingActive(false)
            WirelessAdbEngine.stopPortDiscovery()
            delay(6_000L)
            if (_ui.value.step == PairingStep.DONE) hidePanel()
        }
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        session?.cancel()
        session = null
        _ui.value = PairingUi()
        hidePanel()
        WirelessAdbNotificationHelper.cancel(app)
        WirelessAdbEngine.stopPortDiscovery()
        scope.launch { repository(app).setPairingActive(false) }
    }

    fun returnToPixdesk(context: Context) {
        hidePanel()
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
    }

    private fun hidePanel() {
        mainHandler.post {
            panel?.hide()
            panel = null
        }
    }

    private fun update(app: Context, step: PairingStep, message: String) {
        val next = PairingUi(step, message)
        _ui.value = next
        mainHandler.post { panel?.render(next) }
        WirelessAdbNotificationHelper.show(app, next)
    }

    /** Đã được cấp quyền từ lần nối trước thì bật sẵn giúp, người dùng chỉ còn một bước. */
    private fun enableDebuggingIfAllowed(app: Context) {
        for (key in listOf(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, Settings.Global.ADB_ENABLED, "adb_wifi_enabled")) {
            runCatching {
                if (Settings.Global.getInt(app.contentResolver, key, 0) != 1) Settings.Global.putInt(app.contentResolver, key, 1)
            }
        }
    }

    /** Không có dịch vụ chạy nền thì Android ngừng mDNS ngay khi Cài đặt che Pixdesk. */
    private fun keepProcessAwake(app: Context) {
        runCatching {
            ContextCompat.startForegroundService(
                app,
                Intent(app, CoverWorkspaceService::class.java).setAction(CoverWorkspaceService.ACTION_START)
            )
        }
    }
}
