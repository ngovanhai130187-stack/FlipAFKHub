package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferencesDataStore
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol
import vn.chrelay.dexbpersonal2.core.ipc.WirelessBinderBroker
import vn.chrelay.dexbpersonal2.core.model.AdbConnectionState
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.WirelessDebuggingStatus
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.service.WirelessPairingService
import java.util.UUID

data class WirelessAdbSnapshot(
    val wirelessDebuggingStatus: WirelessDebuggingStatus = WirelessDebuggingStatus.UNKNOWN,
    val connectionState: AdbConnectionState = AdbConnectionState.UNPAIRED,
    val isPaired: Boolean = false,
    val discoveredPairingPort: Int = 0,
    val discoveredConnectPort: Int = 0,
    val savedManualPort: Int = 0,
    val activePort: Int = 0,
    val connectedSinceMs: Long = 0L,
    val isPairingInProgress: Boolean = false,
    val lastStatusMessage: String = "",
    val lastError: String? = null,
    val errorHistory: List<String> = emptyList()
) {
    val isVerifiedConnected: Boolean
        get() = connectionState == AdbConnectionState.VERIFIED_CONNECTED
}

interface WirelessAdbRepository {
    val state: StateFlow<WirelessAdbSnapshot>
    val verifiedController: StateFlow<IDesktop?>
    fun refreshWirelessDebuggingStatus()
    fun updateDiscoveredPairingPort(port: Int)
    suspend fun startPairingNotificationService(): Result<Unit>
    suspend fun pairWithCode(port: Int, code: String): Result<Unit>
    suspend fun saveManualPort(port: Int): Result<Unit>
    suspend fun probeConnectPort(): Int
    suspend fun connect(forceRetry: Boolean = false): Result<Unit>
    suspend fun disconnect(): Result<Unit>
    suspend fun resetPairing(): Result<Unit>
}

class WirelessAdbRepositoryImpl(
    private val context: Context,
    private val preferencesDataStore: DexbPreferencesDataStore,
    private val monitorRepository: SystemMonitorRepository
) : WirelessAdbRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(WirelessAdbSnapshot())
    override val state: StateFlow<WirelessAdbSnapshot> = _state.asStateFlow()

    private val _verifiedController = MutableStateFlow<IDesktop?>(null)
    override val verifiedController: StateFlow<IDesktop?> = _verifiedController.asStateFlow()

    private val stateLock = Any()
    private var activeClient: LocalAdbClient? = null
    private var activeBinder: IBinder? = null
    private var connectJob: Job? = null
    private var pendingToken: String? = null
    private var tokenDeadlineElapsedMs: Long = 0L
    private var connectionGeneration: Int = 0
    private val connectMutex = Mutex()

    init {
        WirelessBinderBroker.registerReceiver { token, binder ->
            acceptIncomingBinder(token, binder)
        }
        scope.launch {
            preferencesDataStore.migrateFromLegacyIfNeeded()
            preferencesDataStore.preferencesFlow.collect { prefs ->
                _state.update { cur ->
                    val nextConnState = when {
                        cur.connectionState == AdbConnectionState.VERIFIED_CONNECTED && activeBinder?.pingBinder() == true ->
                            AdbConnectionState.VERIFIED_CONNECTED
                        cur.connectionState == AdbConnectionState.CONNECTING ||
                            cur.connectionState == AdbConnectionState.DISCOVERING_PORT -> cur.connectionState
                        prefs.wirelessPaired -> AdbConnectionState.PAIRED_DISCONNECTED
                        else -> AdbConnectionState.UNPAIRED
                    }
                    cur.copy(
                        isPaired = prefs.wirelessPaired,
                        savedManualPort = prefs.manualAdbPort,
                        connectionState = nextConnState
                    )
                }
            }
        }
        refreshWirelessDebuggingStatus()
    }

    override fun refreshWirelessDebuggingStatus() {
        val status = runCatching {
            val raw = Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", -1)
            when (raw) {
                1 -> WirelessDebuggingStatus.ENABLED
                0 -> WirelessDebuggingStatus.DISABLED
                else -> WirelessDebuggingStatus.UNKNOWN
            }
        }.getOrDefault(WirelessDebuggingStatus.UNKNOWN)
        _state.update { it.copy(wirelessDebuggingStatus = status) }
    }

    override fun updateDiscoveredPairingPort(port: Int) {
        _state.update { it.copy(discoveredPairingPort = port.coerceAtLeast(0)) }
    }

    override suspend fun startPairingNotificationService(): Result<Unit> = runCatching {
        val intent = Intent(context, WirelessPairingService::class.java)
            .setAction(WirelessPairingService.ACTION_BEGIN)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, intent)
        } else {
            context.startService(intent)
        }
        monitorRepository.recordEvent(
            module = "WirelessADB",
            severity = DiagnosticSeverity.INFO,
            title = "Bắt đầu nghe ghép đôi",
            message = "Đã bật thông báo RemoteInput quét mDNS adb-tls-pairing."
        )
    }

    override suspend fun pairWithCode(port: Int, code: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!ShellDesktopProtocol.isValidPort(port)) {
            return@withContext recordFailure("Cổng ghép đôi không hợp lệ ($port).")
        }
        if (!ShellDesktopProtocol.isValidPairingCode(code)) {
            return@withContext recordFailure("Mã ghép đôi phải gồm đúng 6 chữ số.")
        }
        _state.update {
            it.copy(
                isPairingInProgress = true,
                lastStatusMessage = "Đang ghép đôi với 127.0.0.1:$port…",
                lastError = null
            )
        }
        try {
            val ok = LocalAdbClient().pair("127.0.0.1", port, code.trim())
            if (!ok) {
                throw IllegalStateException("Thiết bị từ chối mã ghép đôi (mã sai hoặc hộp thoại đã đóng).")
            }
            preferencesDataStore.setWirelessPaired(true)
            // Giữ tương thích ngược cờ paired để bộ legacy đọc được
            context.getSharedPreferences("dexb_wireless", Context.MODE_PRIVATE)
                .edit().putBoolean("paired", true).apply()

            _state.update {
                it.copy(
                    isPaired = true,
                    isPairingInProgress = false,
                    connectionState = AdbConnectionState.PAIRED_DISCONNECTED,
                    lastStatusMessage = "Ghép đôi thành công! Đang chuẩn bị kết nối phiên UID 2000…",
                    lastError = null
                )
            }
            monitorRepository.recordEvent(
                module = "WirelessADB",
                severity = DiagnosticSeverity.INFO,
                title = "Ghép đôi thành công",
                message = "Đã xác thực khóa RSA-2048 trên cổng ghép đôi $port."
            )
            // Tự động kết nối ngay sau khi ghép đôi thành công
            connect(forceRetry = true)
            Result.success(Unit)
        } catch (e: Exception) {
            _state.update { it.copy(isPairingInProgress = false) }
            recordFailure("Ghép đôi thất bại: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    override suspend fun saveManualPort(port: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (port != 0 && !ShellDesktopProtocol.isValidPort(port)) {
            return@withContext Result.failure(IllegalArgumentException("Cổng phải từ 1 đến 65535 (hoặc 0 để tự dò mDNS)."))
        }
        preferencesDataStore.setManualAdbPort(port)
        _state.update {
            it.copy(
                savedManualPort = port,
                lastStatusMessage = if (port > 0) "Đã lưu cổng kết nối thủ công: $port" else "Đã chuyển về chế độ tự dò cổng mDNS"
            )
        }
        Result.success(Unit)
    }

    override suspend fun probeConnectPort(): Int = withContext(Dispatchers.IO) {
        refreshWirelessDebuggingStatus()
        _state.update {
            it.copy(
                connectionState = if (it.isVerifiedConnected) it.connectionState else AdbConnectionState.DISCOVERING_PORT,
                lastStatusMessage = "Đang quét mDNS adb-tls-connect (giữ MulticastLock)…"
            )
        }
        val discovered = LocalAdbClient.discoverPort(context, LocalAdbClient.SERVICE_TLS_CONNECT, 4L)
        _state.update { cur ->
            val fallback = if (discovered > 0) discovered else cur.savedManualPort
            cur.copy(
                discoveredConnectPort = discovered,
                wirelessDebuggingStatus = if (discovered > 0) WirelessDebuggingStatus.ENABLED else cur.wirelessDebuggingStatus,
                connectionState = when {
                    cur.isVerifiedConnected -> AdbConnectionState.VERIFIED_CONNECTED
                    cur.isPaired -> AdbConnectionState.PAIRED_DISCONNECTED
                    else -> AdbConnectionState.UNPAIRED
                },
                lastStatusMessage = when {
                    discovered > 0 -> "Đã phát hiện cổng Gỡ lỗi không dây: $discovered"
                    fallback > 0 -> "Chưa thấy mDNS — sẽ dùng cổng thủ công đã lưu: $fallback"
                    else -> "Không tìm thấy cổng adb-tls-connect. Hãy bật Gỡ lỗi không dây trong Tùy chọn nhà phát triển."
                }
            )
        }
        discovered
    }

    /**
     * Bật lại công tắc Gỡ lỗi không dây khi Android đã tự tắt nó (đổi Wi-Fi, khởi động lại).
     * Chỉ làm được khi Pixdesk đã có quyền WRITE_SECURE_SETTINGS; nếu không thì bỏ qua.
     */
    private suspend fun reenableWirelessDebugging() {
        if (_state.value.wirelessDebuggingStatus != WirelessDebuggingStatus.DISABLED) return
        val written = runCatching {
            Settings.Global.putInt(context.contentResolver, "adb_wifi_enabled", 1)
        }.getOrDefault(false)
        if (written) {
            delay(1_200L)
            refreshWirelessDebuggingStatus()
        }
    }

    override suspend fun connect(forceRetry: Boolean): Result<Unit> {
        // Bấm "Kết nối lại" thay thế lần kết nối đang chờ; các lần tự động thì xếp hàng thay vì hủy lẫn nhau.
        if (forceRetry) synchronized(stateLock) { connectionGeneration++ }
        return connectMutex.withLock { connectLocked(forceRetry) }
    }

    private suspend fun connectLocked(forceRetry: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        refreshWirelessDebuggingStatus()
        val currentBinder = activeBinder
        if (!forceRetry && currentBinder != null && currentBinder.pingBinder() && _verifiedController.value != null) {
            return@withContext Result.success(Unit)
        }
        val prefs = preferencesDataStore.current()
        if (!prefs.wirelessPaired) {
            return@withContext recordFailure("Chưa ghép đôi Wireless ADB. Hãy ghép đôi bằng mã 6 số trước.")
        }

        reenableWirelessDebugging()
        if (forceRetry) {
            disconnectInternal(updateToDisconnected = false)
        }

        val gen = synchronized(stateLock) { ++connectionGeneration }
        val token = UUID.randomUUID().toString().replace("-", "")
        synchronized(stateLock) {
            pendingToken = token
            tokenDeadlineElapsedMs = SystemClock.elapsedRealtime() + 25_000L
        }

        _state.update {
            it.copy(
                connectionState = AdbConnectionState.DISCOVERING_PORT,
                lastStatusMessage = "Đang dò cổng adb-tls-connect trên điện thoại…",
                lastError = null
            )
        }

        val discovered = LocalAdbClient.discoverPort(context, LocalAdbClient.SERVICE_TLS_CONNECT, 4L)
        val targetPort = if (discovered > 0) discovered else prefs.manualAdbPort
        if (!ShellDesktopProtocol.isValidPort(targetPort)) {
            return@withContext recordFailure(
                "Không tìm thấy cổng Gỡ lỗi không dây (mDNS = 0). Hãy kiểm tra công tắc Gỡ lỗi không dây đã BẬT chưa hoặc nhập cổng thủ công."
            )
        }

        _state.update {
            it.copy(
                discoveredConnectPort = if (discovered > 0) discovered else it.discoveredConnectPort,
                wirelessDebuggingStatus = WirelessDebuggingStatus.ENABLED,
                activePort = targetPort,
                connectionState = AdbConnectionState.CONNECTING,
                lastStatusMessage = "Đang khởi chạy tiến trình UID 2000 trên cổng $targetPort…"
            )
        }

        val authority = "${context.packageName}.dexb2.wireless"
        val client = LocalAdbClient()
        activeClient = client

        // Chạy app_process trên luồng nền riêng (không khóa coroutine caller & hủy sạch khi ngắt!)
        connectJob?.cancel()
        connectJob = scope.launch {
            val outcome = client.launchShellController(context, targetPort, token, authority)
            if (!outcome.launched && synchronized(stateLock) { gen == connectionGeneration && activeBinder == null }) {
                recordFailure(outcome.error ?: "app_process thoát trước khi gắn bộ điều khiển UID 2000.")
            }
        }

        // Đợi xác minh Binder thật tối đa 18 giây (KHÔNG BAO GIỜ báo kết nối nếu chưa pingBinder() thành công!)
        val deadline = SystemClock.elapsedRealtime() + 18_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (synchronized(stateLock) { gen != connectionGeneration }) {
                return@withContext Result.failure(IllegalStateException("Phiên kết nối đã bị thay thế."))
            }
            val b = activeBinder
            if (b != null && b.pingBinder() && _verifiedController.value != null) {
                return@withContext Result.success(Unit)
            }
            if (_state.value.connectionState == AdbConnectionState.ERROR) {
                return@withContext Result.failure(IllegalStateException(_state.value.lastError ?: "Lỗi kết nối ADB."))
            }
            delay(150L)
        }

        synchronized(stateLock) {
            if (gen == connectionGeneration && activeBinder == null) {
                pendingToken = null
            }
        }
        client.closeActiveStream()
        recordFailure("Hết thời gian chờ (18s) nhận Binder UID 2000. Kiểm tra Gỡ lỗi không dây và thử kết nối lại.")
    }

    private fun acceptIncomingBinder(token: String?, binder: IBinder?): Boolean {
        if (binder == null || token.isNullOrBlank()) return false
        val valid = synchronized(stateLock) {
            val expected = pendingToken
            val ok = expected != null && expected == token && SystemClock.elapsedRealtime() <= tokenDeadlineElapsedMs
            if (ok) pendingToken = null
            ok
        }
        if (!valid) return false

        val desktop = IDesktop.Stub.asInterface(binder) ?: return false
        if (!binder.pingBinder()) return false

        val gen = synchronized(stateLock) { connectionGeneration }
        runCatching {
            binder.linkToDeath({
                if (activeBinder === binder) {
                    activeBinder = null
                    _verifiedController.value = null
                    _state.update { cur ->
                        cur.copy(
                            connectionState = if (cur.isPaired) AdbConnectionState.PAIRED_DISCONNECTED else AdbConnectionState.UNPAIRED,
                            connectedSinceMs = 0L,
                            lastStatusMessage = "Phiên UID 2000 đã đóng. Nhấn Kết nối lại khi cần."
                        )
                    }
                    monitorRepository.recordEvent(
                        module = "WirelessADB",
                        severity = DiagnosticSeverity.WARN,
                        title = "Mất kết nối phiên UID 2000",
                        message = "Tiến trình app_process đã dừng hoặc Gỡ lỗi không dây bị tắt."
                    )
                }
            }, 0)
        }

        if (synchronized(stateLock) { gen != connectionGeneration }) {
            scope.launch { runCatching { desktop.destroy() } }
            return false
        }

        activeBinder = binder
        _verifiedController.value = desktop
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                connectionState = AdbConnectionState.VERIFIED_CONNECTED,
                connectedSinceMs = now,
                lastStatusMessage = "Đã xác minh bộ điều khiển UID 2000 (cổng ${it.activePort}).",
                lastError = null
            )
        }
        monitorRepository.recordEvent(
            module = "WirelessADB",
            severity = DiagnosticSeverity.INFO,
            title = "Đã kết nối & xác minh UID 2000",
            message = "Binder IDesktop hoạt động qua Wireless ADB cổng ${_state.value.activePort}."
        )
        return true
    }

    override suspend fun disconnect(): Result<Unit> = withContext(Dispatchers.IO) {
        disconnectInternal(updateToDisconnected = true)
        Result.success(Unit)
    }

    private fun disconnectInternal(updateToDisconnected: Boolean) {
        synchronized(stateLock) {
            connectionGeneration++
            pendingToken = null
        }
        val oldDesktop = _verifiedController.value
        activeBinder = null
        _verifiedController.value = null
        runCatching { oldDesktop?.destroy() }
        runCatching { activeClient?.closeActiveStream() }
        activeClient = null
        connectJob?.cancel()
        connectJob = null
        if (updateToDisconnected) {
            _state.update { cur ->
                cur.copy(
                    connectionState = if (cur.isPaired) AdbConnectionState.PAIRED_DISCONNECTED else AdbConnectionState.UNPAIRED,
                    connectedSinceMs = 0L,
                    lastStatusMessage = "Đã ngắt kết nối phiên Wireless ADB."
                )
            }
            monitorRepository.recordEvent(
                module = "WirelessADB",
                severity = DiagnosticSeverity.INFO,
                title = "Đã ngắt phiên Wireless ADB",
                message = "Đã đóng luồng app_process và giải phóng Binder."
            )
        }
    }

    override suspend fun resetPairing(): Result<Unit> = withContext(Dispatchers.IO) {
        disconnectInternal(updateToDisconnected = false)
        preferencesDataStore.setWirelessPaired(false)
        preferencesDataStore.setManualAdbPort(0)
        context.getSharedPreferences("dexb_wireless", Context.MODE_PRIVATE)
            .edit().putBoolean("paired", false).putInt("connectionPort", 0).apply()
        _state.update {
            it.copy(
                isPaired = false,
                savedManualPort = 0,
                activePort = 0,
                connectionState = AdbConnectionState.UNPAIRED,
                connectedSinceMs = 0L,
                lastStatusMessage = "Đã đặt lại trạng thái ghép đôi. Hãy ghép đôi lại bằng mã 6 số.",
                lastError = null
            )
        }
        Result.success(Unit)
    }

    private fun recordFailure(message: String): Result<Unit> {
        _state.update { cur ->
            val updatedErrors = (listOf(message) + cur.errorHistory).take(12)
            cur.copy(
                connectionState = AdbConnectionState.ERROR,
                lastStatusMessage = message,
                lastError = message,
                errorHistory = updatedErrors
            )
        }
        monitorRepository.recordEvent(
            module = "WirelessADB",
            severity = DiagnosticSeverity.ERROR,
            title = "Lỗi Wireless ADB",
            message = message
        )
        return Result.failure(IllegalStateException(message))
    }
}
