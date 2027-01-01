package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import com.flipafk.hub.data.PairingException
import com.flipafk.hub.data.PairingFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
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
import vn.chrelay.dexbpersonal2.core.ipc.ControllerResumeServer
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.ipc.ResumeRequest
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol
import vn.chrelay.dexbpersonal2.core.ipc.WirelessBinderBroker
import vn.chrelay.dexbpersonal2.core.model.AdbConnectionState
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.WirelessDebuggingStatus
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class WirelessAdbSnapshot(
    /** Đã đọc xong phần lưu trong máy; trước đó chưa biết máy đã ghép đôi hay chưa. */
    val isLoaded: Boolean = false,
    val wirelessDebuggingStatus: WirelessDebuggingStatus = WirelessDebuggingStatus.UNKNOWN,
    val connectionState: AdbConnectionState = AdbConnectionState.UNPAIRED,
    val isPaired: Boolean = false,
    /** Điện thoại không còn nhận khóa: chỉ ghép đôi lại mới nối được, thử lại là vô ích. */
    val needsRepair: Boolean = false,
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
    /** Đang ghép đôi: ngừng mọi lần tự nối lại, vì bật tắt Gỡ lỗi không dây lúc này sẽ đóng hộp mã. */
    suspend fun setPairingActive(active: Boolean)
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
    private val linkPrefs = context.getSharedPreferences("pixdesk_controller_link", Context.MODE_PRIVATE)
    private val keyFile = AdbKeyFile(context)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var reconnectJob: Job? = null
    /** Người dùng tự bấm ngắt: không tự nối lại cho tới khi họ bấm kết nối. */
    @Volatile private var stoppedByUser = false
    @Volatile private var pairingActive = false
    @Volatile private var launchError: String? = null

    init {
        WirelessBinderBroker.registerReceiver { token, binder, resumePort ->
            acceptIncomingBinder(token, binder).also { accepted ->
                if (accepted) linkPrefs.edit().putInt(KEY_RESUME_PORT, resumePort).apply()
            }
        }
        runCatching {
            connectivity.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = reconnectSoon()
                }
            )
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
                        isLoaded = true,
                        isPaired = prefs.wirelessPaired,
                        needsRepair = !prefs.wirelessPaired && linkPrefs.getBoolean(KEY_RENEW_KEY, false),
                        savedManualPort = prefs.manualAdbPort,
                        connectionState = nextConnState
                    )
                }
            }
        }
        refreshWirelessDebuggingStatus()
    }

    /** Nối lại trong nền sau khi mất bộ điều khiển hoặc vừa có Wi-Fi. */
    private fun reconnectSoon() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            for (waitMs in RECONNECT_DELAYS_MS) {
                delay(waitMs)
                if (stoppedByUser || pairingActive || activeBinder?.pingBinder() == true || !preferencesDataStore.current().wirelessPaired) return@launch
                if (connect(forceRetry = false).isSuccess) return@launch
            }
        }
    }

    private fun isWifiConnected(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        connectivity.allNetworks.any {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }.getOrDefault(true)

    /** Khi Gỡ lỗi USB tắt, Android dừng hẳn dịch vụ gỡ lỗi lúc mất Wi-Fi và có thể dừng luôn bộ điều khiển. */
    private fun connectedMessage(): String {
        val usbDebugging = Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        return if (usbDebugging) {
            "Đã kết nối. Những lần sau Pixdesk tự nối lại, không cần ghép đôi."
        } else {
            "Đã kết nối. Hãy bật thêm Gỡ lỗi USB trong Tùy chọn nhà phát triển để không mất kết nối khi rời Wi-Fi."
        }
    }

    /** Mã bí mật để nối lại với bộ điều khiển đang chạy; tạo một lần và chỉ lưu trong vùng riêng của ứng dụng. */
    private fun resumeSecret(): String = linkPrefs.getString(KEY_RESUME_SECRET, null) ?: newToken().also {
        linkPrefs.edit().putString(KEY_RESUME_SECRET, it).apply()
    }

    private fun newToken(): String = UUID.randomUUID().toString().replace("-", "")

    private fun expectBinder(): String = newToken().also { token ->
        synchronized(stateLock) {
            pendingToken = token
            tokenDeadlineElapsedMs = SystemClock.elapsedRealtime() + 25_000L
        }
    }

    /** Bộ điều khiển còn chạy từ lần trước thì gắn lại ngay, không cần Wi-Fi hay Gỡ lỗi không dây. */
    private suspend fun resumeRunningController(): Boolean {
        val port = linkPrefs.getInt(KEY_RESUME_PORT, 0)
        val apkPath = context.applicationInfo.sourceDir
        if (port <= 0 || !ShellDesktopProtocol.isValidApkPath(apkPath)) return false
        val token = expectBinder()
        if (!ControllerResumeServer.request(port, ResumeRequest(resumeSecret(), token, apkPath))) return false
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (activeBinder?.pingBinder() == true) return true
            delay(100L)
        }
        return false
    }

    /** Cổng dùng gần đây trước, rồi mDNS và quét cổng nội bộ chạy song song, lấy kết quả tới trước. */
    private suspend fun findConnectPort(manualPort: Int): Int {
        listOf(linkPrefs.getInt(KEY_LAST_PORT, 0), manualPort)
            .firstOrNull { AdbPortFinder.isWirelessAdb(it) }
            ?.let { return it }
        val found = AtomicInteger(0)
        coroutineScope {
            launch(Dispatchers.IO) {
                val port = LocalAdbClient.discoverPort(context, LocalAdbClient.SERVICE_TLS_CONNECT, 4L) { found.get() != 0 }
                if (port > 0) found.compareAndSet(0, port)
            }
            launch(Dispatchers.IO) {
                val port = AdbPortFinder.scan { found.get() != 0 }
                if (port > 0) found.compareAndSet(0, port)
            }
        }
        return found.get()
    }

    /** Công tắc bật mà không có cổng nào mở: tắt rồi bật lại để Android dựng lại cổng. Cần quyền đã cấp ở lần nối đầu. */
    private suspend fun restartWirelessDebugging(): Boolean {
        if (pairingActive) return false
        val restarted = runCatching {
            Settings.Global.putInt(context.contentResolver, "adb_wifi_enabled", 0)
            delay(700L)
            Settings.Global.putInt(context.contentResolver, "adb_wifi_enabled", 1)
        }.getOrDefault(false)
        if (restarted) delay(1_800L)
        refreshWirelessDebuggingStatus()
        return restarted
    }

    /** Để lần sau không phải ghép lại: Pixdesk tự bật được Gỡ lỗi không dây, và khóa không hết hạn sau 7 ngày. */
    private fun makePairingLast(desktop: IDesktop) {
        runCatching {
            desktop.exec(
                "pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS; " +
                    "settings put global adb_allowed_connection_time 0"
            )
        }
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

    override suspend fun setPairingActive(active: Boolean) {
        pairingActive = active
        if (!active) return
        withContext(Dispatchers.IO) {
            // Khóa điện thoại đã từ chối thì không dùng lại. Tạo trước khi người dùng mở hộp mã vì việc này mất vài giây.
            if (linkPrefs.getBoolean(KEY_RENEW_KEY, false)) {
                keyFile.delete()
                KeystoreAdbKey.forget()
                linkPrefs.edit().remove(KEY_RENEW_KEY).apply()
            }
            runCatching { keyFile.loadOrCreate() }
        }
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
            if (!LocalAdbClient(keyFile.loadOrCreate()).pair("127.0.0.1", port, code.trim())) throw PairingException(PairingFailure.WRONG_CODE)
            KeystoreAdbKey.forget()
            LegacyAdbKey.forget(context)
            linkPrefs.edit().remove(KEY_RENEW_KEY).apply()
            preferencesDataStore.setWirelessPaired(true)
            // Giữ tương thích ngược cờ paired để bộ legacy đọc được
            context.getSharedPreferences("dexb_wireless", Context.MODE_PRIVATE)
                .edit().putBoolean("paired", true).apply()

            _state.update {
                it.copy(
                    isPaired = true,
                    isPairingInProgress = false,
                    needsRepair = false,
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
        } catch (e: CancellationException) {
            _state.update { it.copy(isPairingInProgress = false) }
            throw e
        } catch (e: Exception) {
            val failure = e as? PairingException ?: PairingException(PairingFailure.of(e), e)
            _state.update { it.copy(isPairingInProgress = false) }
            recordFailure(failure.failure.message, "${failure.failure.message} (cổng $port: ${e.localizedMessage ?: e.javaClass.simpleName})")
            Result.failure(failure)
        }
    }

    override suspend fun saveManualPort(port: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (port != 0 && !ShellDesktopProtocol.isValidPort(port)) {
            return@withContext Result.failure(IllegalArgumentException("Cổng phải từ 1 đến 65535 (hoặc 0 để tự dò)."))
        }
        preferencesDataStore.setManualAdbPort(port)
        _state.update {
            it.copy(
                savedManualPort = port,
                lastStatusMessage = if (port > 0) "Đã lưu cổng kết nối thủ công: $port" else "Đã chuyển về chế độ tự dò cổng"
            )
        }
        Result.success(Unit)
    }

    override suspend fun probeConnectPort(): Int = withContext(Dispatchers.IO) {
        refreshWirelessDebuggingStatus()
        _state.update {
            it.copy(
                connectionState = if (it.isVerifiedConnected) it.connectionState else AdbConnectionState.DISCOVERING_PORT,
                lastStatusMessage = "Đang tìm cổng Gỡ lỗi không dây trên điện thoại…"
            )
        }
        val discovered = findConnectPort(_state.value.savedManualPort)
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
                    !isWifiConnected() -> NO_WIFI_MESSAGE
                    fallback > 0 -> "Cổng đã lưu $fallback không trả lời. Hãy tắt rồi bật lại Gỡ lỗi không dây."
                    else -> "Không có cổng nào đang mở. Hãy tắt rồi bật lại Gỡ lỗi không dây trong Tùy chọn nhà phát triển."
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
        if (forceRetry) {
            stoppedByUser = false
            synchronized(stateLock) { connectionGeneration++ }
        }
        return connectMutex.withLock { connectLocked(forceRetry) }
    }

    private suspend fun connectLocked(forceRetry: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        refreshWirelessDebuggingStatus()
        val currentBinder = activeBinder
        // Bộ điều khiển còn khỏe thì giữ nguyên, kể cả khi người dùng bấm "Kết nối lại": tắt nó đi mà không có Wi-Fi là mất luôn.
        val healthy = currentBinder != null && currentBinder.pingBinder() &&
            runCatching { _verifiedController.value?.exec("echo ok") == "ok" }.getOrDefault(false)
        if (healthy) {
            _state.update { it.copy(connectionState = AdbConnectionState.VERIFIED_CONNECTED, lastError = null) }
            return@withContext Result.success(Unit)
        }
        if (pairingActive && !forceRetry) return@withContext Result.failure(IllegalStateException("Đang ghép đôi."))
        preferencesDataStore.migrateFromLegacyIfNeeded()
        val prefs = preferencesDataStore.current()
        // Bộ điều khiển cũ có thể vẫn đang chạy dù điện thoại đã quên khóa.
        if (!prefs.wirelessPaired) {
            if (resumeRunningController()) return@withContext Result.success(Unit)
            val reason = if (_state.value.needsRepair) KEY_LOST_MESSAGE else NOT_PAIRED_MESSAGE
            _state.update { it.copy(connectionState = AdbConnectionState.UNPAIRED, lastStatusMessage = reason) }
            return@withContext Result.failure(IllegalStateException(reason))
        }

        if (forceRetry) {
            disconnectInternal(updateToDisconnected = false)
        }

        val gen = synchronized(stateLock) { ++connectionGeneration }

        _state.update {
            it.copy(
                connectionState = AdbConnectionState.DISCOVERING_PORT,
                lastStatusMessage = "Đang kết nối…",
                lastError = null
            )
        }

        if (resumeRunningController()) return@withContext Result.success(Unit)
        if (!isWifiConnected()) return@withContext recordFailure(NO_WIFI_MESSAGE)

        reenableWirelessDebugging()
        var discovered = findConnectPort(prefs.manualAdbPort)
        if (discovered == 0 && restartWirelessDebugging()) discovered = findConnectPort(prefs.manualAdbPort)
        val targetPort = discovered
        if (!ShellDesktopProtocol.isValidPort(targetPort)) {
            return@withContext recordFailure(
                if (_state.value.wirelessDebuggingStatus == WirelessDebuggingStatus.DISABLED) {
                    "Gỡ lỗi không dây đang tắt. Hãy bật nó một lần; sau khi nối được, Pixdesk sẽ tự bật giúp ở các lần sau."
                } else {
                    "Gỡ lỗi không dây đang bật nhưng Android chưa mở cổng. Hãy tắt rồi bật lại công tắc đó, sau đó bấm Kết nối ngay."
                }
            )
        }
        val token = expectBinder()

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
        val identities = listOfNotNull(keyFile.load(), KeystoreAdbKey.load(), LegacyAdbKey.load(context))
        if (identities.isEmpty()) {
            markKeyLost()
            return@withContext Result.failure(IllegalStateException(KEY_LOST_MESSAGE))
        }

        // Chạy app_process trên luồng nền riêng (không khóa coroutine caller & hủy sạch khi ngắt!)
        connectJob?.cancel()
        launchError = null
        connectJob = scope.launch {
            fun launchWith(identity: AdbIdentity): ShellLaunchOutcome {
                val client = LocalAdbClient(identity)
                activeClient = client
                return client.launchShellController(context, targetPort, token, authority, resumeSecret())
            }
            var outcome = launchWith(identities.first())
            // Ngay sau khi ghép đôi, điện thoại có thể chưa kịp ghi khóa mới: hỏi lại vài lần rồi mới kết luận.
            repeat(if (pairingActive) 4 else 1) {
                if (outcome.keyRejected) {
                    delay(1_500L)
                    outcome = launchWith(identities.first())
                }
            }
            // Khóa của bản cũ có thể vẫn được điện thoại nhận.
            for (older in identities.drop(1)) {
                if (!outcome.keyRejected) break
                outcome = launchWith(older)
            }
            if (!outcome.launched && synchronized(stateLock) { gen == connectionGeneration && activeBinder == null }) {
                if (outcome.keyRejected) markKeyLost()
                else recordFailure(outcome.error ?: "app_process thoát trước khi gắn bộ điều khiển UID 2000.")
                launchError = _state.value.lastError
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
                linkPrefs.edit().putInt(KEY_LAST_PORT, targetPort).apply()
                return@withContext Result.success(Unit)
            }
            launchError?.let { return@withContext Result.failure(IllegalStateException(it)) }
            delay(150L)
        }

        synchronized(stateLock) {
            if (gen == connectionGeneration && activeBinder == null) {
                pendingToken = null
            }
        }
        activeClient?.closeActiveStream()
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
                            lastStatusMessage = "Mất kết nối, đang tự nối lại…"
                        )
                    }
                    monitorRepository.recordEvent(
                        module = "WirelessADB",
                        severity = DiagnosticSeverity.WARN,
                        title = "Mất kết nối phiên UID 2000",
                        message = "Tiến trình app_process đã dừng hoặc Gỡ lỗi không dây bị tắt."
                    )
                    reconnectSoon()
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
                lastStatusMessage = connectedMessage(),
                lastError = null
            )
        }
        monitorRepository.recordEvent(
            module = "WirelessADB",
            severity = DiagnosticSeverity.INFO,
            title = "Đã kết nối & xác minh UID 2000",
            message = "Binder IDesktop hoạt động qua Wireless ADB cổng ${_state.value.activePort}."
        )
        scope.launch { makePairingLast(desktop) }
        return true
    }

    /** Điện thoại đã quên khóa. Ghi nhận một lần rồi thôi: thử lại bằng khóa cũ chỉ tốn pin và làm đầy nhật ký. */
    private suspend fun markKeyLost() {
        linkPrefs.edit().putBoolean(KEY_RENEW_KEY, true).apply()
        LegacyAdbKey.forget(context)
        context.getSharedPreferences("dexb_wireless", Context.MODE_PRIVATE).edit().putBoolean("paired", false).apply()
        recordFailure(KEY_LOST_MESSAGE)
        _state.update { it.copy(isPaired = false, needsRepair = true) }
        preferencesDataStore.setWirelessPaired(false)
    }

    override suspend fun disconnect(): Result<Unit> = withContext(Dispatchers.IO) {
        stoppedByUser = true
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
        linkPrefs.edit().clear().putBoolean(KEY_RENEW_KEY, true).apply()
        LegacyAdbKey.forget(context)
        disconnectInternal(updateToDisconnected = false)
        preferencesDataStore.setWirelessPaired(false)
        preferencesDataStore.setManualAdbPort(0)
        context.getSharedPreferences("dexb_wireless", Context.MODE_PRIVATE)
            .edit().putBoolean("paired", false).putInt("connectionPort", 0).apply()
        _state.update {
            it.copy(
                isPaired = false,
                needsRepair = false,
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

    private fun recordFailure(message: String, logged: String = message): Result<Unit> {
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
            message = logged
        )
        return Result.failure(IllegalStateException(message))
    }

    private companion object {
        const val KEY_RESUME_PORT = "resumePort"
        const val KEY_RESUME_SECRET = "resumeSecret"
        const val KEY_LAST_PORT = "lastConnectPort"
        const val KEY_RENEW_KEY = "renewKey"
        const val NOT_PAIRED_MESSAGE = "Chưa ghép đôi với điện thoại này."
        const val KEY_LOST_MESSAGE = "Điện thoại đã quên Pixdesk nên DeX và các nút nhanh tạm dừng. Ghép đôi lại một lần là dùng tiếp được."
        const val NO_WIFI_MESSAGE =
            "Điện thoại chưa nối Wi-Fi. Android chỉ cho Gỡ lỗi không dây chạy khi có Wi-Fi: hãy nối Wi-Fi một lần, Pixdesk sẽ tự kết nối."
        val RECONNECT_DELAYS_MS = longArrayOf(1_500L, 8_000L, 30_000L)
    }
}
