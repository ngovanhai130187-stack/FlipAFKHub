package vn.chrelay.dexbpersonal2.feature.shizuku.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.flipafk.hub.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopService
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.ShizukuState
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository

data class ShizukuSnapshot(
    val state: ShizukuState = ShizukuState.NOT_INSTALLED,
    val isInstalled: Boolean = false,
    val isBinderAlive: Boolean = false,
    val isPermissionGranted: Boolean = false,
    val apiVersion: Int = -1,
    val shizukuUid: Int = -1,
    val connectedSinceMs: Long = 0L,
    val statusMessage: String = "",
    val lastError: String? = null
) {
    val isVerifiedConnected: Boolean
        get() = state == ShizukuState.VERIFIED_CONNECTED
}

interface ShizukuRepository {
    val state: StateFlow<ShizukuSnapshot>
    val verifiedController: StateFlow<IDesktop?>
    fun refreshStatus()
    fun requestPermission()
    fun bindService()
    fun unbindService()
    fun openShizukuApp(): Boolean
}

class ShizukuRepositoryImpl(
    private val context: Context,
    private val monitorRepository: SystemMonitorRepository
) : ShizukuRepository {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(ShizukuSnapshot())
    override val state: StateFlow<ShizukuSnapshot> = _state.asStateFlow()

    private val _verifiedController = MutableStateFlow<IDesktop?>(null)
    override val verifiedController: StateFlow<IDesktop?> = _verifiedController.asStateFlow()

    @Volatile
    private var isBinding: Boolean = false
    private var boundBinder: IBinder? = null

    private val bindTimeoutRunnable = Runnable {
        if (isBinding) {
            isBinding = false
            val msg = "Hết thời gian chờ (12s) gắn Shizuku UserService."
            _state.update { it.copy(state = ShizukuState.ERROR, statusMessage = msg, lastError = msg) }
            monitorRepository.recordEvent("Shizuku", DiagnosticSeverity.ERROR, "Timeout UserService", msg)
        }
    }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            isBinding = false
            mainHandler.removeCallbacks(bindTimeoutRunnable)
            if (binder == null || !binder.pingBinder()) {
                val msg = "Shizuku trả về Binder không phản hồi."
                _state.update { it.copy(state = ShizukuState.ERROR, statusMessage = msg, lastError = msg) }
                return
            }
            val desktop = IDesktop.Stub.asInterface(binder)
            if (desktop == null) {
                val msg = "Không khởi tạo được giao diện IDesktop từ Shizuku."
                _state.update { it.copy(state = ShizukuState.ERROR, statusMessage = msg, lastError = msg) }
                return
            }
            boundBinder = binder
            _verifiedController.value = desktop
            _state.update {
                it.copy(
                    state = ShizukuState.VERIFIED_CONNECTED,
                    isBinderAlive = true,
                    isPermissionGranted = true,
                    connectedSinceMs = System.currentTimeMillis(),
                    statusMessage = "Đã xác minh Shizuku UserService (UID ${it.shizukuUid}).",
                    lastError = null
                )
            }
            monitorRepository.recordEvent(
                "Shizuku",
                DiagnosticSeverity.INFO,
                "Đã gắn Shizuku UserService",
                "Binder IDesktop hoạt động qua Shizuku API v${_state.value.apiVersion}."
            )
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBinding = false
            boundBinder = null
            _verifiedController.value = null
            refreshStatus()
            monitorRepository.recordEvent(
                "Shizuku",
                DiagnosticSeverity.WARN,
                "Shizuku UserService đã ngắt",
                "Kết nối UserService đã đóng."
            )
        }
    }

    init {
        registerListeners()
        refreshStatus()
    }

    private fun registerListeners() {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky {
                mainHandler.post { refreshStatus() }
            }
            Shizuku.addBinderDeadListener {
                mainHandler.post {
                    isBinding = false
                    boundBinder = null
                    _verifiedController.value = null
                    refreshStatus()
                }
            }
            Shizuku.addRequestPermissionResultListener { _, grantResult ->
                mainHandler.post {
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        monitorRepository.recordEvent("Shizuku", DiagnosticSeverity.INFO, "Đã cấp quyền Shizuku", "Người dùng chấp thuận quyền Shizuku API.")
                        refreshStatus()
                        bindService()
                    } else {
                        val msg = "Quyền Shizuku bị từ chối. Bạn có thể cấp lại trong ứng dụng Shizuku."
                        _state.update { it.copy(state = ShizukuState.PERMISSION_REQUIRED, statusMessage = msg, lastError = msg) }
                    }
                }
            }
        }
    }

    private fun userServiceArgs(): Shizuku.UserServiceArgs {
        return Shizuku.UserServiceArgs(ComponentName(context, ShellDesktopService::class.java))
            .processNameSuffix("dexb2_desktop")
            .daemon(true)
            .version(BuildConfig.VERSION_CODE)
    }

    override fun refreshStatus() {
        val installed = runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = binderAlive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val version = if (binderAlive) runCatching { Shizuku.getVersion() }.getOrDefault(-1) else -1
        val uid = if (binderAlive) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
        val stillConnected = boundBinder?.pingBinder() == true && _verifiedController.value != null

        val computedState = when {
            !installed -> ShizukuState.NOT_INSTALLED
            !binderAlive -> ShizukuState.STOPPED
            !granted -> ShizukuState.PERMISSION_REQUIRED
            stillConnected -> ShizukuState.VERIFIED_CONNECTED
            isBinding -> ShizukuState.BINDING
            else -> ShizukuState.STOPPED
        }

        val resolvedState = if (installed && binderAlive && granted && !stillConnected && !isBinding) {
            ShizukuState.STOPPED
        } else {
            computedState
        }

        val message = when {
            !installed -> "Chưa cài đặt ứng dụng Shizuku trên máy."
            !binderAlive -> "Shizuku chưa khởi động. Mở Shizuku và bật dịch vụ trước."
            !granted -> "Shizuku đang chạy — cần cấp quyền cho ứng dụng này."
            stillConnected -> "Đã xác minh Shizuku UserService (UID $uid · API v$version)."
            isBinding -> "Đang gắn Shizuku UserService…"
            else -> "Shizuku đã sẵn sàng cấp quyền (UID $uid · API v$version) — nhấn Kết nối UserService."
        }

        _state.update { cur ->
            cur.copy(
                state = resolvedState,
                isInstalled = installed,
                isBinderAlive = binderAlive,
                isPermissionGranted = granted,
                apiVersion = version,
                shizukuUid = uid,
                statusMessage = message
            )
        }
    }

    override fun requestPermission() {
        refreshStatus()
        val snap = _state.value
        if (!snap.isBinderAlive) {
            val msg = "Shizuku chưa chạy nên chưa thể xin quyền."
            _state.update { it.copy(statusMessage = msg, lastError = msg) }
            return
        }
        if (snap.isPermissionGranted) {
            bindService()
            return
        }
        runCatching {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        }.onFailure { e ->
            val msg = "Không gọi được hộp thoại quyền Shizuku: ${e.message}"
            _state.update { it.copy(state = ShizukuState.ERROR, statusMessage = msg, lastError = msg) }
        }
    }

    override fun bindService() {
        refreshStatus()
        val snap = _state.value
        if (!snap.isBinderAlive || !snap.isPermissionGranted) {
            return
        }
        if (boundBinder?.pingBinder() == true && _verifiedController.value != null) {
            return
        }
        if (isBinding) return
        isBinding = true
        _state.update {
            it.copy(
                state = ShizukuState.BINDING,
                statusMessage = "Đang gắn Shizuku UserService…",
                lastError = null
            )
        }
        runCatching {
            Shizuku.bindUserService(userServiceArgs(), userServiceConnection)
            mainHandler.removeCallbacks(bindTimeoutRunnable)
            mainHandler.postDelayed(bindTimeoutRunnable, 12_000L)
        }.onFailure { e ->
            isBinding = false
            val msg = "Lỗi gắn Shizuku UserService: ${e.message}"
            _state.update { it.copy(state = ShizukuState.ERROR, statusMessage = msg, lastError = msg) }
            monitorRepository.recordEvent("Shizuku", DiagnosticSeverity.ERROR, "Bind thất bại", msg)
        }
    }

    override fun unbindService() {
        isBinding = false
        mainHandler.removeCallbacks(bindTimeoutRunnable)
        val old = _verifiedController.value
        boundBinder = null
        _verifiedController.value = null
        runCatching { old?.endSession() }
        runCatching { Shizuku.unbindUserService(userServiceArgs(), userServiceConnection, true) }
        refreshStatus()
    }

    override fun openShizukuApp(): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE_SHIZUKU = 2042
    }
}
