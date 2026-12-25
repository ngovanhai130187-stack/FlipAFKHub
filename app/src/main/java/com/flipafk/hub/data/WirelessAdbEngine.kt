package com.flipafk.hub.data

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.flipafk.hub.cover.CoverAppStarter
import com.flipafk.hub.dexb.DexbRemote
import com.flipafk.hub.model.CoverAspectPreset
import com.flipafk.hub.service.CoverWorkspaceService
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import vn.chrelay.dexbpersonal2.Dexb2Container

data class WirelessAdbUiState(
    val isPaired: Boolean = false,
    val isConnected: Boolean = false,
    val isBusy: Boolean = false,
    val isPairingModeActive: Boolean = false,
    val discoveredHost: String = "127.0.0.1",
    val discoveredPairPort: String = "",
    val discoveredConnectPort: String = "",
    val statusMessage: String = "Chưa ghép nối Gỡ lỗi Wi-Fi (chỉ cần làm 1 lần)",
    val desktopFlagsEnabled: Boolean = false,
    val lastShellIdentity: String = ""
)

/**
 * Chạy lệnh hệ thống cho nút nhanh, màn ngoài và DeX qua bộ điều khiển UID 2000 dùng chung,
 * kèm luồng ghép nối bằng thông báo: dò cổng ghép nối, rồi hiện ô nhập mã 6 số.
 */
object WirelessAdbEngine {

    private const val PREFS_NAME = "pixdesk_wireless_adb_prefs"
    private const val KEY_DESKTOP_FLAGS = "adb_desktop_flags_on"

    private val PACKAGE_NAME_REGEX = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

    private const val NSD_TYPE_PAIRING = "_adb-tls-pairing._tcp."
    private const val NSD_TYPE_CONNECT = "_adb-tls-connect._tcp."

    private val _state = MutableStateFlow(WirelessAdbUiState())
    val state: StateFlow<WirelessAdbUiState> = _state.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdExecutor = Executors.newSingleThreadExecutor()

    @Volatile private var appContext: Context? = null

    private var nsdManager: NsdManager? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private val activeServiceCallbacks = Collections.synchronizedList(mutableListOf<Any>())
    private val legacyResolveQueue = ConcurrentLinkedQueue<Pair<NsdServiceInfo, Boolean>>()
    private val legacyResolving = AtomicBoolean(false)

    private val observing = AtomicBoolean(false)
    @Volatile private var lastNotifiedPairPort: Int = -1

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        observeController(ctx)
        val flagsOn = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_DESKTOP_FLAGS, false)
        _state.update { it.copy(desktopFlagsEnabled = flagsOn) }
        // Dò IPv4 nội bộ trên IO thread (tuyệt đối không chạy NetworkInterface.getNetworkInterfaces() trên Main Thread!)
        if (_state.value.discoveredHost == "127.0.0.1") {
            ioScope.launch {
                val detected = detectLocalIpv4Address() ?: return@launch
                _state.update { cur -> if (cur.discoveredHost == "127.0.0.1") cur.copy(discoveredHost = detected) else cur }
            }
        }
    }

    /** Trạng thái hiển thị luôn đi theo bộ điều khiển dùng chung. */
    private fun observeController(ctx: Context) {
        if (!observing.compareAndSet(false, true)) return
        val shared = container(ctx)
        ioScope.launch {
            combine(
                shared.wirelessAdbRepository.verifiedController,
                shared.shizukuRepository.verifiedController,
                shared.wirelessAdbRepository.state
            ) { viaAdb, viaShizuku, link -> Triple(viaAdb != null || viaShizuku != null, link.isPaired, link.lastStatusMessage) }
                .distinctUntilChanged()
                .collect { (connected, paired, message) ->
                    _state.update { cur ->
                        cur.copy(
                            isConnected = connected,
                            isPaired = connected || paired,
                            statusMessage = when {
                                cur.isBusy || cur.isPairingModeActive -> cur.statusMessage
                                connected -> "Đã kết nối Gỡ lỗi Wi-Fi ✅"
                                paired -> message
                                else -> "Chưa ghép nối Gỡ lỗi Wi-Fi (chỉ cần làm 1 lần)"
                            }
                        )
                    }
                }
        }
    }

    private fun container(context: Context) = Dexb2Container.get(context.applicationContext)

    /** Bộ điều khiển UID 2000 dùng chung với DeX: ghép nối một lần, một kết nối cho toàn ứng dụng. */
    private fun controller() = appContext?.let { container(it).shellController }

    fun isConnected(): Boolean = controller() != null

    fun isPaired(context: Context? = appContext): Boolean {
        if (isConnected()) return true
        return context != null && container(context).wirelessAdbRepository.state.value.isPaired
    }

    fun openDeveloperWirelessDebugging(context: Context) {
        val hostCtx: Context = CoverAppLauncher.getForegroundActivity() ?: context
        val targetDisplayId = CoverAppLauncher.resolveActivePhoneDisplayId(hostCtx)
        if (targetDisplayId != Display.DEFAULT_DISPLAY && isConnected()) {
            launchSettingsActionOnDisplayAsync(
                action = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
                packageName = null,
                className = null,
                dataUri = null,
                targetDisplayId = targetDisplayId
            ) { adbOk ->
                if (!adbOk) {
                    openDeveloperWirelessDebuggingNative(hostCtx, targetDisplayId)
                }
            }
            return
        }
        openDeveloperWirelessDebuggingNative(hostCtx, targetDisplayId)
    }

    private fun openDeveloperWirelessDebuggingNative(hostCtx: Context, targetDisplayId: Int) {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val optsBundle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && targetDisplayId != Display.DEFAULT_DISPLAY) {
            ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }.toBundle()
        } else null
        val ok = runCatching {
            if (optsBundle != null) hostCtx.startActivity(devIntent, optsBundle) else hostCtx.startActivity(devIntent)
            true
        }.getOrDefault(false)
        if (!ok) {
            val fb = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                if (optsBundle != null) hostCtx.startActivity(fb, optsBundle) else hostCtx.startActivity(fb)
            }
        }
    }

    /** Quên ghép nối cũ để ghép lại từ đầu. */
    suspend fun resetCredentials(context: Context) {
        container(context).wirelessAdbRepository.resetPairing()
        _state.update {
            it.copy(lastShellIdentity = "", statusMessage = "Đã xóa ghép nối cũ. Hãy ghép nối lại bằng mã 6 số!")
        }
    }

    /**
     * Bắt đầu tự dò IP + Cổng ghép nối + Cổng kết nối Gỡ lỗi Wi-Fi trên chính Z Flip 5.
     */
    fun startPortDiscovery(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        stopPortDiscovery()
        nsdManager = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val nsd = nsdManager ?: return

        // Giữ MulticastLock giúp nhận gói mDNS (_adb-tls-pairing._tcp) siêu nhanh ngay cả khi chuyển sang Cài đặt One UI!
        runCatching {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (multicastLock == null && wm != null) {
                multicastLock = wm.createMulticastLock("pixdesk_adb_mdns").apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }

        val localIp = detectLocalIpv4Address()
        if (!localIp.isNullOrBlank()) {
            _state.update { cur ->
                if (cur.discoveredHost.isBlank() || cur.discoveredHost == "127.0.0.1") {
                    cur.copy(discoveredHost = localIp)
                } else cur
            }
        }

        pairingDiscoveryListener = createDiscoveryListener(nsd, isPairing = true)
        connectDiscoveryListener = createDiscoveryListener(nsd, isPairing = false)

        runCatching { nsd.discoverServices(NSD_TYPE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingDiscoveryListener) }
        runCatching { nsd.discoverServices(NSD_TYPE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectDiscoveryListener) }
    }

    /**
     * Kích hoạt chế độ thông báo nhập mã ghép nối trực tiếp (giống Shizuku):
     * - Bật Foreground Service để Android 14/15/16 KHÔNG đóng băng NSD khi chuyển sang Cài đặt
     * - Ngay khi người dùng chạm "Ghép nối thiết bị bằng mã ghép nối", bật Heads-up có ô nhập mã 6 số!
     */
    fun startPairingNotificationFlow(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        lastNotifiedPairPort = -1

        // Giữ tiến trình nền sống bằng CoverWorkspaceService để NSD luôn lắng nghe khi mở Cài đặt hệ thống
        runCatching {
            val svcIntent = Intent(ctx, CoverWorkspaceService::class.java).setAction(CoverWorkspaceService.ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(ctx, svcIntent)
            } else {
                ctx.startService(svcIntent)
            }
        }

        _state.update {
            it.copy(
                isPairingModeActive = true,
                statusMessage = "Đang dò cổng ghép nối — hãy bật 'Gỡ lỗi không dây' → 'Ghép nối thiết bị bằng mã ghép nối'!"
            )
        }
        startPortDiscovery(ctx)
        val curPairPort = _state.value.discoveredPairPort.toIntOrNull()
        if (curPairPort != null && curPairPort > 0) {
            lastNotifiedPairPort = curPairPort
            WirelessAdbNotificationHelper.showCodeInputNotification(
                ctx,
                _state.value.discoveredHost.ifBlank { detectLocalIpv4Address() ?: "127.0.0.1" },
                curPairPort.toString()
            )
        } else {
            WirelessAdbNotificationHelper.showSearchingNotification(ctx)
        }
    }

    fun stopPairingNotificationFlow(context: Context, cancelNotification: Boolean = true) {
        val ctx = context.applicationContext
        lastNotifiedPairPort = -1
        _state.update { it.copy(isPairingModeActive = false) }
        stopPortDiscovery()
        if (cancelNotification) {
            WirelessAdbNotificationHelper.cancel(ctx)
        }
    }

    fun stopPortDiscoveryIfIdle() {
        if (!_state.value.isPairingModeActive) {
            stopPortDiscovery()
        }
    }

    fun stopPortDiscovery() {
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        val nsd = nsdManager ?: return
        pairingDiscoveryListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        connectDiscoveryListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        pairingDiscoveryListener = null
        connectDiscoveryListener = null
        legacyResolveQueue.clear()
        legacyResolving.set(false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val snapshot = synchronized(activeServiceCallbacks) {
                val copy = activeServiceCallbacks.toList()
                activeServiceCallbacks.clear()
                copy
            }
            snapshot.forEach { cb ->
                runCatching { unregisterApi34Callback(nsd, cb) }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerApi34Callback(nsd: NsdManager, service: NsdServiceInfo, isPairing: Boolean) {
        val cb = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                handleResolvedService(serviceInfo, isPairing)
            }
            override fun onServiceLost() {}
            override fun onServiceInfoCallbackUnregistered() {}
        }
        activeServiceCallbacks.add(cb)
        runCatching { nsd.registerServiceInfoCallback(service, nsdExecutor, cb) }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun unregisterApi34Callback(nsd: NsdManager, cb: Any) {
        nsd.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback)
    }

    private fun createDiscoveryListener(nsd: NsdManager, isPairing: Boolean): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {}
            override fun onServiceFound(service: NsdServiceInfo?) {
                if (service == null) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    registerApi34Callback(nsd, service, isPairing)
                } else {
                    legacyResolveQueue.add(service to isPairing)
                    drainLegacyResolveQueue(nsd)
                }
            }
            override fun onServiceLost(service: NsdServiceInfo?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun drainLegacyResolveQueue(nsd: NsdManager) {
        if (!legacyResolving.compareAndSet(false, true)) return
        val next = legacyResolveQueue.poll()
        if (next == null) {
            legacyResolving.set(false)
            return
        }
        val (service, isPairing) = next
        val started = runCatching {
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    legacyResolving.set(false)
                    drainLegacyResolveQueue(nsd)
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
                    if (serviceInfo != null) {
                        handleResolvedService(serviceInfo, isPairing)
                    }
                    legacyResolving.set(false)
                    drainLegacyResolveQueue(nsd)
                }
            })
            true
        }.getOrDefault(false)
        if (!started) {
            legacyResolving.set(false)
        }
    }

    @Suppress("DEPRECATION")
    private fun handleResolvedService(serviceInfo: NsdServiceInfo, isPairing: Boolean) {
        val port = serviceInfo.port
        if (port !in 1..65535) return

        val candidateAddrs: List<InetAddress> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            serviceInfo.hostAddresses.ifEmpty { listOfNotNull(serviceInfo.host) }
        } else {
            listOfNotNull(serviceInfo.host)
        }

        val localAddresses = getAllLocalDeviceIpStrings()
        val matchedLocalAddr = candidateAddrs.firstOrNull { addr ->
            val raw = stripIpv6Scope(addr.hostAddress)
            addr.isLoopbackAddress || raw in localAddresses
        }
        // Không bỏ rơi dịch vụ nếu chỉ lệch IPv6/IPv4 — xác minh trực tiếp cổng mở trên chính 127.0.0.1!
        val isLocalLoopbackOpen = matchedLocalAddr != null || isTcpPortReachable("127.0.0.1", port, 320)
        if (!isLocalLoopbackOpen && localAddresses.isNotEmpty() && candidateAddrs.isNotEmpty()) {
            return
        }

        val bestIpv4 = candidateAddrs.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
            ?: detectLocalIpv4Address()
            ?: "127.0.0.1"

        _state.update { cur ->
            if (isPairing) {
                cur.copy(
                    discoveredHost = bestIpv4,
                    discoveredPairPort = port.toString()
                )
            } else {
                cur.copy(
                    discoveredHost = bestIpv4,
                    discoveredConnectPort = port.toString()
                )
            }
        }

        // Ngay khi người dùng bấm "Ghép nối thiết bị bằng mã ghép nối": bật Heads-up nhập mã 6 số trực tiếp!
        if (isPairing && _state.value.isPairingModeActive && !isConnected() && !_state.value.isBusy) {
            if (port != lastNotifiedPairPort) {
                lastNotifiedPairPort = port
                appContext?.let { ctx ->
                    mainHandler.post {
                        WirelessAdbNotificationHelper.showCodeInputNotification(ctx, bestIpv4, port.toString())
                    }
                }
            }
        }

        // Đã ghép nối từ trước và vừa thấy cổng kết nối -> tự kết nối ngầm.
        val ctx = appContext ?: return
        if (!isPairing && isPaired() && !isConnected() && !_state.value.isBusy) {
            container(ctx).tryAutoConnectPreferredBackend()
        }
    }

    /**
     * Ghép nối 1 lần bằng mã 6 số rồi kết nối. DeX, nút nhanh và màn ngoài dùng chung lần ghép nối này.
     */
    suspend fun pairAndConnect(
        context: Context,
        pairingPortRaw: String,
        pairingCodeRaw: String,
        connectPortRaw: String = "",
        fromNotification: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        init(ctx)
        val pairPort = pairingPortRaw.trim().toIntOrNull()
        val code = pairingCodeRaw.filter { it.isDigit() }
        if (pairPort == null || pairPort !in 1..65535 || code.length != 6) {
            _state.update { it.copy(isBusy = false, statusMessage = "Vui lòng nhập đúng Cổng ghép nối và Mã 6 chữ số") }
            return@withContext false
        }

        _state.update { it.copy(isBusy = true, statusMessage = "Đang ghép nối cổng $pairPort...") }
        val repository = container(ctx).wirelessAdbRepository
        connectPortRaw.trim().toIntOrNull()?.let { repository.saveManualPort(it) }
        val paired = repository.pairWithCode(pairPort, code)
        val connected = paired.isSuccess && isConnected()
        if (connected) onConnectedBootstrap(ctx)

        _state.update {
            it.copy(
                isBusy = false,
                isPaired = it.isPaired || paired.isSuccess,
                isPairingModeActive = if (connected) false else it.isPairingModeActive,
                statusMessage = when {
                    connected -> repository.state.value.lastStatusMessage
                    paired.isSuccess -> "Đã ghép nối xong ✅ Nhưng chưa kết nối được: ${repository.state.value.lastError.orEmpty()}"
                    else -> paired.exceptionOrNull()?.message ?: "Ghép nối thất bại. Hãy lấy mã 6 số mới."
                }
            )
        }
        if (connected && !fromNotification) {
            WirelessAdbNotificationHelper.cancel(ctx)
            lastNotifiedPairPort = -1
            stopPortDiscovery()
        }
        connected
    }

    /** Kết nối lại khi đã ghép nối; [connectPortRaw] chỉ cần khi tự dò cổng không được. */
    suspend fun reconnect(context: Context, connectPortRaw: String = ""): Boolean = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        init(ctx)
        _state.update { it.copy(isBusy = true, statusMessage = "Đang kết nối Gỡ lỗi Wi-Fi...") }
        val repository = container(ctx).wirelessAdbRepository
        connectPortRaw.trim().toIntOrNull()?.let { repository.saveManualPort(it) }
        val result = repository.connect(forceRetry = true)
        if (result.isSuccess) onConnectedBootstrap(ctx)
        _state.update {
            it.copy(
                isBusy = false,
                statusMessage = if (result.isSuccess) {
                    repository.state.value.lastStatusMessage
                } else {
                    result.exceptionOrNull()?.message ?: "Chưa kết nối được."
                }
            )
        }
        result.isSuccess
    }

    /**
     * Ngay sau khi kết nối thành công -> xác minh shell + tự cấp WRITE_SECURE_SETTINGS + bật cờ Desktop DeX thực thụ!
     */
    private fun onConnectedBootstrap(context: Context) {
        val idOut = execShell("id -un").orEmpty().ifBlank { "shell" }
        _state.update {
            it.copy(
                isConnected = true,
                isPaired = true,
                lastShellIdentity = idOut,
                statusMessage = "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp ✅ (UID: $idOut)"
            )
        }
        // Tự động mở khoá 'Cài đặt bị hạn chế' (Restricted Settings trên Android 13–16 Samsung One UI) để bật Trợ năng mượt 100%!
        execShell("appops set ${context.packageName} ACCESS_RESTRICTED_SETTINGS allow")
        execShell("appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow")
        val desktopFlagsWereOn = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DESKTOP_FLAGS, false)
        val f1 = execShellOk("settings put global force_desktop_mode_on_external_displays 1")
        execShellOk("settings put global hidden_api_policy 1")
        // V1.1.5 FIX: TUYỆT ĐỐI KHÔNG bật `force_desktop_mode 1` toàn cục (làm lỗi đóng/mở app & thanh tác vụ trên màn hình trong Z Flip 5!)
        // Chủ động đặt lại về 0 để giải cứu ngay các máy từng bị bật ở phiên bản cũ!
        execShellOk("settings put global force_desktop_mode 0")
        val f2 = execShellOk("settings put global enable_freeform_support 1")
        val f3 = execShellOk("settings put global force_resizable_activities 1")
        val f4 = execShellOk("settings put global enable_non_resizable_multi_window 1")
        execShellOk("settings put global development_settings_enabled 1")
        execShellOk("settings put global force_allow_on_external 1")
        execShellOk("settings put system cover_screen_continue_apps 1")
        execShellOk("settings put system sub_display_continue_apps_on_cover 1")
        execShellOk("settings put secure sub_display_continue_apps_on_cover 1")
        execShellOk("settings put system continue_apps_on_cover_screen 1")
        if (f1 || f2 || f3 || f4) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_DESKTOP_FLAGS, true)
                .apply()
            _state.update { it.copy(desktopFlagsEnabled = true) }
            if (!desktopFlagsWereOn) {
                // Lần đầu bật chế độ Desktop cho màn rời: Android cần khởi động lại 1 lần để ứng dụng chạy độc lập dạng cửa sổ.
                mainHandler.post {
                    Toast.makeText(
                        context.applicationContext,
                        "Đã bật chế độ Desktop cho màn hình rời. Hãy khởi động lại điện thoại 1 lần để DeX chạy ứng dụng độc lập dạng cửa sổ.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        CoverAppStarter.prepareAllowListAsync(context)
        // Tự động khôi phục khung màn hình ngoài gốc (720×748) nếu từng bị kẹt override kích thước (wm size) từ bản cũ!
        repairAllBuiltInCoverDisplaysSync(context)
    }

    fun execShellOk(command: String): Boolean {
        val out = execShellWithFastRetry("($command) >/dev/null 2>&1 && echo __OK__ || echo __ERR__") ?: return false
        return out.contains("__OK__") && !out.contains("__ERR__")
    }

    /** Thực thi shell; nếu bộ điều khiển vừa mất thì nối lại rồi thử thêm một lần. */
    private fun execShellWithFastRetry(command: String): String? =
        execShell(command) ?: if (ensureConnectedFast()) execShell(command) else null

    fun execShell(command: String): String? = runCatching { controller()?.exec(command) }.getOrNull()

    fun execShellAsync(command: String, onDone: ((String?) -> Unit)? = null) {
        ioScope.launch {
            val out = execShell(command)
            if (onDone != null) {
                mainHandler.post { onDone(out) }
            }
        }
    }

    // =========================================================================
    // ĐIỀU KHIỂN TRỰC TIẾP QUA GỠ LỖI WI-FI (TỐI ƯU ONE UI 7/8/9, KHÔNG CHUYỂN HƯỚNG CÀI ĐẶT!)
    // =========================================================================

    @Volatile
    private var cachedQsTileSpecs: List<String>? = null

    private fun getCachedSamsungQsTileSpecs(): List<String> {
        cachedQsTileSpecs?.let { if (it.isNotEmpty()) return it }
        val raw = execShellWithFastRetry("settings get secure sysui_qs_tiles") ?: return emptyList()
        val parsed = raw.split(",").map { it.trim() }.filter { it.isNotBlank() && it != "null" }
        if (parsed.isNotEmpty()) cachedQsTileSpecs = parsed
        return parsed
    }

    /**
     * Bấm thẳng Quick Tile hệ thống của Samsung One UI qua `cmd statusbar click-tile <spec>` NGẦM 100%
     * (không mở bảng Cài đặt, thậm chí không kéo thanh trạng thái xuống!).
     */
    fun clickSystemQuickTileDirect(candidateSpecs: List<String>): Boolean {
        if (!isConnected()) return false
        val deviceSpecs = getCachedSamsungQsTileSpecs()
        val orderedToTry = LinkedHashSet<String>()
        for (cand in candidateSpecs) {
            val lowerCand = cand.lowercase()
            deviceSpecs.firstOrNull { it.equals(cand, ignoreCase = true) }?.let { orderedToTry.add(it) }
            deviceSpecs.firstOrNull { it.lowercase().contains(lowerCand) }?.let { orderedToTry.add(it) }
        }
        candidateSpecs.forEach { orderedToTry.add(it) }
        for (spec in orderedToTry.take(5)) {
            val out = execShellWithFastRetry("cmd statusbar click-tile \"$spec\"")
            if (out != null && !out.contains("Unknown", ignoreCase = true) && !out.contains("Exception", ignoreCase = true) && !out.contains("Error", ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    fun setWifiEnabledDirect(enabled: Boolean): Boolean {
        val stateWord = if (enabled) "enabled" else "disabled"
        val svcWord = if (enabled) "enable" else "disable"
        return execShellOk("cmd wifi set-wifi-enabled $stateWord") ||
            execShellOk("svc wifi $svcWord") ||
            clickSystemQuickTileDirect(listOf("Wifi", "wifi"))
    }

    fun setBluetoothEnabledDirect(enabled: Boolean): Boolean {
        val word = if (enabled) "enable" else "disable"
        // KHÔNG gọi clickSystemQuickTileDirect bên trong đây (tránh bấm đúp 2 lần làm Bluetooth tự bật lại!)
        return execShellOk("cmd bluetooth_manager $word") ||
            execShellOk("svc bluetooth $word")
    }

    fun setMobileDataEnabledDirect(enabled: Boolean): Boolean {
        val word = if (enabled) "enable" else "disable"
        return execShellOk("cmd phone data $word") ||
            execShellOk("svc data $word") ||
            clickSystemQuickTileDirect(listOf("MobileData", "cell", "mobiledata"))
    }

    fun setHotspotEnabledDirect(enabled: Boolean): Boolean {
        // Trên Samsung One UI: ưu tiên bấm Quick Tile Điểm truy cập di động ngầm (giữ đúng tên Wi-Fi & mật khẩu gốc của máy!)
        if (!enabled) {
            return execShellOk("cmd connectivity stop-tethering wifi") ||
                execShellOk("cmd tethering stop wifi") ||
                execShellOk("cmd wifi stop-softap") ||
                clickSystemQuickTileDirect(listOf("Hotspot", "MobileAp", "WifiHotspot", "hotspot"))
        }
        return clickSystemQuickTileDirect(listOf("Hotspot", "MobileAp", "WifiHotspot", "hotspot")) ||
            execShellOk("cmd connectivity start-tethering wifi") ||
            execShellOk("cmd tethering start wifi") ||
            execShellOk("cmd wifi start-softap Pixdesk_ZFlip5 wpa2 12345678")
    }

    fun setDarkModeEnabledDirect(enabled: Boolean): Boolean {
        val word = if (enabled) "yes" else "no"
        return execShellOk("cmd uimode night $word") ||
            clickSystemQuickTileDirect(listOf("NightMode", "DarkMode", "dark"))
    }

    fun setAutoRotateEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("settings put system accelerometer_rotation ${if (enabled) "1" else "0"}")

    fun setLocationEnabledDirect(enabled: Boolean): Boolean {
        val boolWord = if (enabled) "true" else "false"
        val modeVal = if (enabled) "3" else "0"
        // Samsung One UI Android 14/15 yêu cầu `--user 0` cho `cmd location set-location-enabled`!
        return execShellOk("cmd location set-location-enabled $boolWord --user 0") ||
            execShellOk("cmd location set-location-enabled $boolWord") ||
            execShellOk("settings put secure location_mode $modeVal")
    }

    fun setAirplaneModeDirect(enabled: Boolean): Boolean =
        execShellOk("cmd connectivity airplane-mode ${if (enabled) "enable" else "disable"}")

    fun setPowerSavingDirect(enabled: Boolean): Boolean =
        execShellOk("cmd power set-mode ${if (enabled) "1" else "0"}") ||
            execShellOk("settings put global low_power ${if (enabled) "1" else "0"}")

    fun setNfcEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("svc nfc ${if (enabled) "enable" else "disable"}")

    /**
     * Buộc dừng một ứng dụng và chỉ trả về true khi tiến trình chính của nó không còn chạy.
     * `am force-stop` không báo lỗi khi thất bại nên phải kiểm tra lại bằng `pidof`.
     */
    fun forceStopPackage(packageName: String): Boolean {
        if (!PACKAGE_NAME_REGEX.matches(packageName)) return false
        val stopped = execShellOk(
            "am force-stop --user current $packageName && sleep 0.3 && ! pidof $packageName"
        )
        if (!stopped && !isConnected()) {
            _state.update { it.copy(isConnected = false) }
        }
        return stopped
    }

    fun setDndEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("cmd notification set_dnd ${if (enabled) "priority" else "off"}") ||
            execShellOk("settings put global zen_mode ${if (enabled) "1" else "0"}")

    /**
     * Thực thi khôi phục `wm size` VÀ `wm density` gốc trên màn hình phụ [displayId] bằng CẢ 2 cú pháp Android/One UI
     * (`wm size/density -d <id> reset` và `wm size/density reset -d <id>`), kèm xác minh `Override size` & `Override density`
     * đã biến mất hoàn toàn để Good Lock & giao diện mặc định màn hình ngoài luôn hiển thị đúng tỷ lệ, không giãn icon!
     */
    private fun resetSingleCoverDisplaySync(displayId: Int, resetDensityToo: Boolean = true): Pair<Boolean, String> {
        if (displayId <= 0) return false to "Không có màn hình ngoài"
        // Khung đang nguyên gốc thì không ghi gì: mỗi lệnh reset thừa làm app đang mở phải vẽ lại và màn hình giật.
        val current = execShell("wm size -d $displayId; wm density -d $displayId").orEmpty()
        if (current.contains("Physical size") && current.contains("Physical density") && !current.contains("Override")) {
            return true to "Màn hình ngoài đang ở khung gốc ✅"
        }
        execShell("wm size -d $displayId reset")
        execShell("wm size reset -d $displayId")
        execShell("settings delete global display_size_forced")

        var sizeOut = execShell("wm size -d $displayId").orEmpty()
        if (sizeOut.contains("Override size", ignoreCase = true)) {
            val phys = Regex("Physical size:\\s*(\\d+x\\d+)").find(sizeOut)?.groupValues?.getOrNull(1)
            if (!phys.isNullOrBlank()) {
                execShell("wm size -d $displayId $phys")
                execShell("wm size $phys -d $displayId")
                execShell("wm size -d $displayId reset")
                execShell("wm size reset -d $displayId")
                sizeOut = execShell("wm size -d $displayId").orEmpty()
            }
        }

        var densOut = execShell("wm density -d $displayId").orEmpty()
        if (resetDensityToo || densOut.contains("Override density", ignoreCase = true)) {
            execShell("wm density -d $displayId reset")
            execShell("wm density reset -d $displayId")
            densOut = execShell("wm density -d $displayId").orEmpty()
            if (densOut.contains("Override density", ignoreCase = true)) {
                val physDpi = Regex("Physical density:\\s*(\\d+)").find(densOut)?.groupValues?.getOrNull(1)
                if (!physDpi.isNullOrBlank()) {
                    execShell("wm density -d $displayId $physDpi")
                    execShell("wm density $physDpi -d $displayId")
                    execShell("wm density -d $displayId reset")
                    execShell("wm density reset -d $displayId")
                    densOut = execShell("wm density -d $displayId").orEmpty()
                }
            }
        }

        val physLabel = Regex("Physical size:\\s*(\\d+x\\d+)").find(sizeOut)?.groupValues?.getOrNull(1) ?: "720×748"
        val cleanSize = !sizeOut.contains("Override size", ignoreCase = true)
        val cleanDens = !densOut.contains("Override density", ignoreCase = true)
        val clean = cleanSize && cleanDens
        return clean to if (clean) {
            "Đã khôi phục màn hình ngoài & Good Lock về mặc định gốc ($physLabel) ✅"
        } else {
            "Đã gửi lệnh khôi phục khung & mật độ gốc màn ngoài ($physLabel)"
        }
    }

    private fun collectBuiltInCoverDisplayIds(context: Context, explicitCoverId: Int? = null): List<Int> {
        val ids = LinkedHashSet<Int>()
        if (explicitCoverId != null && explicitCoverId > 0) ids.add(explicitCoverId)
        runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            dm.displays.forEach { disp ->
                if (com.flipafk.hub.model.DisplayProfile.isBuiltInCoverDisplay(disp)) {
                    ids.add(disp.displayId)
                }
            }
            // Trên Galaxy Z Flip 5, Display #1 luôn là màn hình ngoài Flex Window trừ khi là màn rời HDMI/TV
            val d1 = dm.getDisplay(1)
            if (d1 != null && !d1.name.lowercase().let { n -> n.contains("hdmi") || n.contains("tv") || n.contains("smart") || n.contains("wifi") || n.contains("wfd") }) {
                ids.add(1)
            }
        }
        if (ids.isEmpty()) ids.add(1)
        return ids.toList()
    }

    private fun repairAllBuiltInCoverDisplaysSync(context: Context) {
        val ids = collectBuiltInCoverDisplayIds(context)
        ids.forEach { id ->
            runCatching { resetSingleCoverDisplaySync(id, resetDensityToo = true) }
        }
    }

    /**
     * Nút 1 chạm khôi phục khẩn cấp toàn bộ khung hình & mật độ màn hình ngoài về gốc 720×748 của Samsung One UI!
     */
    fun forceResetCoverDisplayToFactoryAsync(
        coverDisplayId: Int? = null,
        onDone: (Boolean, String) -> Unit
    ) {
        ioScope.launch {
            if (!ensureConnectedFast()) {
                mainHandler.post {
                    onDone(false, "Hãy bật Gỡ lỗi Wi-Fi 1 chạm trong Pixdesk để khôi phục khung màn ngoài về gốc 720×748!")
                }
                return@launch
            }
            val ctx = appContext
            val ids = if (ctx != null) collectBuiltInCoverDisplayIds(ctx, coverDisplayId) else listOfNotNull(coverDisplayId ?: 1)
            var lastMsg = "Đã khôi phục khung màn hình ngoài về gốc 720×748 ✅"
            var anyOk = false
            ids.forEach { id ->
                val (ok, msg) = resetSingleCoverDisplaySync(id, resetDensityToo = true)
                if (ok) anyOk = true
                lastMsg = msg
            }
            mainHandler.post { onDone(anyOk, lastMsg) }
        }
    }

    /**
     * Cân chỉnh mật độ hiển thị (`wm density`) AN TOÀN riêng cho Màn hình ngoài Flex Window (`720×748`):
     * - TUYỆT ĐỐI LUÔN chạy `wm size -d <id> reset` & `wm size reset -d <id>` (KHÔNG ghi đè `wm size` lệch tỉ lệ vuông!).
     * - Giới hạn DPI tối thiểu `252 dpi` -> Mọi ứng dụng Ngân hàng & Game hiển thị toàn khung 100%, không bị chia/cắt màn!
     */
    fun applyCoverAspectPresetAsync(
        coverDisplayId: Int,
        preset: CoverAspectPreset,
        onDone: ((Boolean) -> Unit)? = null
    ) {
        if (coverDisplayId == android.view.Display.DEFAULT_DISPLAY) {
            onDone?.let { mainHandler.post { it(false) } }
            return
        }
        ioScope.launch {
            if (!ensureConnectedFast()) {
                onDone?.let { mainHandler.post { it(false) } }
                return@launch
            }
            val (ok1, _) = resetSingleCoverDisplaySync(coverDisplayId, resetDensityToo = preset.dpi == null)
            val ok2 = if (preset.dpi != null) {
                val safeDpi = preset.dpi.coerceIn(252, 340)
                execShellOk("wm density -d $coverDisplayId $safeDpi") ||
                    execShellOk("wm density $safeDpi -d $coverDisplayId")
            } else {
                true
            }
            onDone?.let { cb -> mainHandler.post { cb(ok1 || ok2) } }
        }
    }

    /**
     * Tự động khôi phục hình học & mật độ gốc của Màn hình ngoài Flex Window (`wm size reset` + `wm density reset`)
     * để Good Lock & giao diện mặc định màn ngoài luôn đúng khoảng cách icon, không biến dạng như màn trong!
     */
    fun resetCoverDisplayGeometrySafeAsync(coverDisplayId: Int, desiredDpi: Int? = null) {
        if (coverDisplayId == android.view.Display.DEFAULT_DISPLAY) return
        ioScope.launch {
            if (!ensureConnectedFast()) return@launch
            resetSingleCoverDisplaySync(coverDisplayId, resetDensityToo = desiredDpi == null)
            if (desiredDpi != null) {
                val safeDpi = desiredDpi.coerceIn(280, 340)
                execShell("wm density -d $coverDisplayId $safeDpi")
                execShell("wm density $safeDpi -d $coverDisplayId")
            }
        }
    }

    /**
     * Cài đặt cập nhật APK trực tiếp 100% NGẦM qua Wireless ADB (KHÔNG cần mở màn hình trong,
     * KHÔNG bị One UI chặn hộp thoại PackageInstaller trên màn ngoài Flex Window!):
     * 1. Cấp ngầm quyền `REQUEST_INSTALL_PACKAGES` cho Pixdesk.
     * 2. Xác minh tệp APK đọc được và chép an toàn vào `/data/local/tmp/pixdesk_update.apk`.
     * 3. Chạy lệnh `pm install -r -d` tách tiến trình (`nohup sh -c ... &`) rồi tự mở lại đúng màn hình đang dùng!
     */
    fun installApkSilentlyOverAdb(
        candidatePaths: List<String>,
        relaunchDisplayId: Int,
        relaunchComponent: String,
        expectedMinBytes: Long = 100_000L
    ): Boolean {
        if (!ensureConnectedFast()) return false
        execShellOk("appops set com.flipafk.hub REQUEST_INSTALL_PACKAGES allow")

        var copiedOk = false
        for (rawPath in candidatePaths) {
            val safePath = rawPath.replace("\"", "").trim()
            if (safePath.isBlank()) continue
            val out = execShell(
                "if [ -r \"$safePath\" ]; then cp \"$safePath\" /data/local/tmp/pixdesk_update.apk && SZ=\$(wc -c < /data/local/tmp/pixdesk_update.apk 2>/dev/null) && [ \"\${SZ:-0}\" -ge $expectedMinBytes ] && echo COPY_OK; fi"
            ).orEmpty()
            if (out.contains("COPY_OK")) {
                copiedOk = true
                break
            }
        }
        if (!copiedOk) return false

        val safeComp = relaunchComponent.replace("\"", "").trim()
        val displayArg = if (relaunchDisplayId > 0) "--display $relaunchDisplayId " else ""
        execShell("rm -f /data/local/tmp/pixdesk_install.log")
        // Ghi script ra file rồi chạy nền đóng kín 3 fd (0,1,2) để execShell trả về NGAY LẬP TỨC, KHÔNG BAO GIỜ bị treo chờ EOF!
        val scriptPath = "/data/local/tmp/pixdesk_do_install.sh"
        val writeScriptCmd =
            "cat <<'PIXEOF' > $scriptPath\n" +
                "#!/system/bin/sh\n" +
                "pm install -r -d -g /data/local/tmp/pixdesk_update.apk >/data/local/tmp/pixdesk_install.log 2>&1 || " +
                "pm install -r -d /data/local/tmp/pixdesk_update.apk >>/data/local/tmp/pixdesk_install.log 2>&1\n" +
                "rm -f /data/local/tmp/pixdesk_update.apk $scriptPath\n" +
                "sleep 1\n" +
                "am start --user 0 ${displayArg}--windowingMode 1 -f 0x10200000 -n \"$safeComp\" >/dev/null 2>&1\n" +
                "PIXEOF\n" +
                "chmod 755 $scriptPath"
        if (!execShellOk(writeScriptCmd)) return false

        // Khởi chạy hoàn toàn tách biệt (không đọc chờ output)
        return execShell("sh $scriptPath </dev/null >/dev/null 2>&1 &") != null
    }

    /**
     * Gửi phím điều hướng / phím hệ thống ĐỘC LẬP lên đúng màn hình [displayId] (Android 10+: `input -d <id>`)
     * -> bấm Back / Recents / Enter / Paste trên DeX KHÔNG BAO GIỜ tác động lên màn hình điện thoại!
     */
    fun sendKeyEventOnDisplayAsync(displayId: Int, keyCode: Int, onDone: ((Boolean) -> Unit)? = null) {
        if (DexbRemote.owns(displayId) && DexbRemote.key(keyCode) { ok -> onDone?.let { cb -> mainHandler.post { cb(ok) } } }) return
        if (!isConnected()) {
            onDone?.let { mainHandler.post { it(false) } }
            return
        }
        ioScope.launch {
            val displayArg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && displayId >= 0) "-d $displayId " else ""
            val ok = execShellOk("input ${displayArg}keyevent $keyCode")
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    /**
     * Gửi ký tự ASCII trực tiếp lên màn hình [displayId] (dùng cho tiếng Anh trên DeX khi ô nhập không hỗ trợ Accessibility).
     */
    fun sendAsciiTextOnDisplayAsync(displayId: Int, text: String) {
        if (text.isEmpty() || (DexbRemote.owns(displayId) && DexbRemote.text(text))) return
        if (!isConnected()) return
        ioScope.launch {
            val displayArg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && displayId >= 0) "-d $displayId " else ""
            if (text == " ") {
                execShellOk("input ${displayArg}keyevent 62")
            } else {
                val escaped = text
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("'", "\\'")
                    .replace(" ", "%s")
                    .replace("&", "\\&")
                    .replace("|", "\\|")
                    .replace(";", "\\;")
                    .replace("(", "\\(")
                    .replace(")", "\\)")
                    .replace("<", "\\<")
                    .replace(">", "\\>")
                    .replace("$", "\\$")
                execShellOk("input ${displayArg}text \"$escaped\"")
            }
        }
    }

    /**
     * Mở thẳng Samsung Smart View / Cast lên đúng màn hình ngoài [targetDisplayId] qua Wireless ADB:
     * Chạy bằng shell UID nên VƯỢT 100% cơ chế chặn của One UI ("Mở điện thoại để tiếp tục") khi đang gập máy!
     */
    fun launchSmartViewOnDisplayAsync(targetDisplayId: Int, onDone: ((Boolean) -> Unit)? = null) {
        ioScope.launch {
            val ok = if (ensureConnectedFast()) {
                val flags = "0x10200000"
                val candidates = mutableListOf(
                    "am start -W --user 0 --display $targetDisplayId --windowingMode 1 -f $flags -n com.samsung.android.smartmirroring/.casting.CastingDialogActivity",
                    "am start -W --user 0 --display $targetDisplayId --windowingMode 1 -f $flags -n com.samsung.android.smartmirroring/.SmartViewActivity"
                )
                val resolvedSmartView = execShellWithFastRetry(
                    "cmd package resolve-activity --brief -c android.intent.category.LAUNCHER com.samsung.android.smartmirroring"
                )?.lines()?.lastOrNull { it.contains('/') }?.trim()
                if (!resolvedSmartView.isNullOrBlank()) {
                    candidates.add("am start -W --user 0 --display $targetDisplayId --windowingMode 1 -f $flags -n \"$resolvedSmartView\"")
                }
                candidates.add("am start -W --user 0 --display $targetDisplayId --windowingMode 1 -a android.settings.CAST_SETTINGS -f $flags")
                candidates.add("am start -W --user 0 --display $targetDisplayId --windowingMode 5 -a android.settings.CAST_SETTINGS -f $flags")

                var launched = false
                for (cmd in candidates) {
                    val out = execShellWithFastRetry(cmd)
                    if (isAmStartSuccessful(out)) {
                        launched = true
                        break
                    }
                }
                launched
            } else {
                false
            }
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    /**
     * Mở một trang Cài đặt / Intent hệ thống trực tiếp trên màn hình ngoài [targetDisplayId] qua Wireless ADB
     * để One UI KHÔNG BAO GIỜ yêu cầu mở màn hình trong!
     */
    fun launchSettingsActionOnDisplayAsync(
        action: String?,
        packageName: String?,
        className: String?,
        dataUri: String?,
        targetDisplayId: Int,
        onDone: ((Boolean) -> Unit)? = null
    ) {
        ioScope.launch {
            val ok = if (ensureConnectedFast()) {
                val sb = StringBuilder("am start -W --user 0 --display $targetDisplayId --windowingMode 1 -f 0x10200000")
                if (!action.isNullOrBlank()) sb.append(" -a \"").append(action).append("\"")
                if (!dataUri.isNullOrBlank()) sb.append(" -d \"").append(dataUri).append("\"")
                if (!packageName.isNullOrBlank() && !className.isNullOrBlank()) {
                    sb.append(" -n \"").append(packageName).append("/").append(className).append("\"")
                } else if (!packageName.isNullOrBlank()) {
                    sb.append(" -p \"").append(packageName).append("\"")
                }
                val out = execShellWithFastRetry(sb.toString())
                isAmStartSuccessful(out)
            } else {
                false
            }
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    /**
     * Mở thẳng CoverActivity (giao diện mặc định Pixdesk màn ngoài) lên đúng màn hình ngoài [coverDisplayId].
     */
    fun launchCoverActivityOnDisplayAsync(coverDisplayId: Int, onDone: ((Boolean) -> Unit)? = null) {
        if (!isConnected()) {
            onDone?.let { mainHandler.post { it(false) } }
            return
        }
        ioScope.launch {
            val out = execShellWithFastRetry(
                "am start --user 0 --display $coverDisplayId --windowingMode 1 -f 0x10200000 -n com.flipafk.hub/.cover.CoverActivity --ez extra_reset_default true"
            )
            val ok = out != null && !out.contains("Error", ignoreCase = true) && !out.contains("Exception", ignoreCase = true)
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    /**
     * Thay đổi DPI / tỷ lệ hiển thị thực tế cho màn hình ngoài Flex Window hoặc màn hình rời DeX qua `wm density -d <displayId>`!
     * Chạy hoàn toàn trên IO thread -> 0% giật lag UI!
     */
    fun applyDisplayDensityAsync(
        displayId: Int,
        dpi: Int?,
        isCoverDisplay: Boolean = false,
        onDone: ((Boolean) -> Unit)? = null
    ) {
        if (!isConnected()) {
            onDone?.let { mainHandler.post { it(false) } }
            return
        }
        ioScope.launch {
            if (isCoverDisplay) {
                // Giữ nguyên mật độ gốc của màn ngoài Flex Window để không làm hỏng Good Lock / Samsung Cover Home!
                val (okReset, _) = resetSingleCoverDisplaySync(displayId, resetDensityToo = true)
                onDone?.let { cb -> mainHandler.post { cb(okReset) } }
                return@launch
            }
            val minDpi = 160
            val maxDpi = 480
            val ok = if (dpi == null || dpi <= 0) {
                execShellOk("wm density -d $displayId reset") || execShellOk("wm density reset -d $displayId")
            } else {
                val safe = dpi.coerceIn(minDpi, maxDpi)
                execShellOk("wm density -d $displayId $safe") || execShellOk("wm density $safe -d $displayId")
            }
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    /** Nối lại bộ điều khiển nếu cần, chờ tối đa vài giây. Không gọi trên Main Thread. */
    fun ensureConnectedFast(context: Context? = appContext): Boolean {
        if (isConnected()) return true
        val ctx = context?.applicationContext ?: return false
        init(ctx)
        if (!isPaired(ctx) || Looper.myLooper() == Looper.getMainLooper()) return false
        return runBlocking {
            withTimeoutOrNull(6_000L) { container(ctx).connectPreferredBackend() }
            isConnected()
        }
    }

    /**
     * Gửi chạm / vuốt trực tiếp lên đúng màn hình [displayId] qua `input -d <id>` (dự phòng mượt khi chuột DeX cần click/cuộn app ngoài).
     */
    fun dispatchTapOnDisplayAsync(displayId: Int, x: Float, y: Float, onDone: ((Boolean) -> Unit)? = null) {
        if (!isConnected()) {
            onDone?.let { mainHandler.post { it(false) } }
            return
        }
        ioScope.launch {
            val displayArg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && displayId >= 0) "-d $displayId " else ""
            val ok = execShellOk("input ${displayArg}tap ${x.toInt()} ${y.toInt()}")
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    fun dispatchSwipeOnDisplayAsync(
        displayId: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 120L,
        onDone: ((Boolean) -> Unit)? = null
    ) {
        if (!isConnected()) {
            onDone?.let { mainHandler.post { it(false) } }
            return
        }
        ioScope.launch {
            val displayArg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && displayId >= 0) "-d $displayId " else ""
            val ok = execShellOk(
                "input ${displayArg}swipe ${x1.toInt()} ${y1.toInt()} ${x2.toInt()} ${y2.toInt()} ${durationMs.coerceIn(40L, 600L)}"
            )
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    /**
     * Kiểm tra CHÍNH XÁC gói [packageName] có thực sự đang hiển thị trên đúng màn hình [displayId] hay không
     * (KHÔNG dùng `head -n 90` làm cắt mất Display #2/#3/#71 trên One UI 6/7/8!).
     */
    fun isPackageVisibleOnDisplay(packageName: String, displayId: Int): Boolean {
        if (!isConnected() || packageName.isBlank()) return false
        val safePkg = packageName.replace("\"", "").replace("$", "").replace("`", "")

        fun matchesDisplayHeader(trimmed: String, targetId: Int): Boolean {
            return trimmed.contains("Display #$targetId ") ||
                trimmed.endsWith("Display #$targetId") ||
                trimmed.contains("Display #$targetId:") ||
                trimmed.contains("Display #$targetId(") ||
                trimmed.contains("mDisplayId=$targetId ") ||
                trimmed.endsWith("mDisplayId=$targetId") ||
                trimmed.contains("displayId=$targetId ") ||
                trimmed.endsWith("displayId=$targetId")
        }

        fun scanSections(raw: String): Boolean {
            if (raw.isBlank()) return false
            var inTargetDisplay = false
            for (line in raw.lines()) {
                val trimmed = line.trim()
                if (trimmed.contains("Display #") || trimmed.contains("mDisplayId=") || trimmed.contains("displayId=")) {
                    inTargetDisplay = matchesDisplayHeader(trimmed, displayId)
                    if (inTargetDisplay && (trimmed.contains("$safePkg/") || trimmed.contains(" $safePkg"))) {
                        return true
                    }
                } else if (inTargetDisplay && (trimmed.contains("$safePkg/") || trimmed.contains("A=$safePkg") || trimmed.contains(" $safePkg}"))) {
                    return true
                }
            }
            return false
        }

        // 1. Quét dumpsys activity activities (lọc đúng dòng Display # & tên gói -> gọn nhẹ < 3KB, không bao giờ bị cắt mất Display #2+!)
        val actOut = execShellWithFastRetry(
            "dumpsys activity activities | grep -E \"Display #|ResumedActivity|topResumedActivity|$safePkg\""
        ).orEmpty()
        if (scanSections(actOut)) return true

        // 2. Quét dumpsys activity containers (bắt cả cửa sổ nổi Freeform / Multi-window trên màn rời DeX)
        val contOut = execShellWithFastRetry(
            "dumpsys activity containers | grep -E \"Display #|$safePkg\""
        ).orEmpty()
        if (scanSections(contOut)) return true

        // 3. Quét dumpsys window displays (bắt mọi cửa sổ đang vẽ trên màn rời kể cả khi overlay vừa nhường tiêu điểm)
        val winOut = execShellWithFastRetry(
            "dumpsys window displays | grep -E \"Display: mDisplayId=|displayId=|$safePkg\""
        ).orEmpty()
        if (scanSections(winOut)) return true

        return false
    }

    /**
     * Kiểm tra gói [packageName] có còn đang chạy ở bất kỳ màn hình nào hay đã bị người dùng thoát ra.
     */
    fun isPackageCurrentlyResumedAnywhere(packageName: String): Boolean {
        if (!isConnected() || packageName.isBlank()) return false
        val out = execShellWithFastRetry(
            "dumpsys activity activities | grep -E \"topResumedActivity|mResumedActivity\" | head -n 8"
        ).orEmpty()
        if (out.isBlank()) return false
        return out.contains("$packageName/")
    }

    /**
     * Mở thẳng DexDesktopActivity lên đúng màn hình rời [displayId] qua Wireless ADB (dự phòng chắc chắn cho DeX!).
     */
    fun launchDexDesktopActivityOnDisplayAsync(displayId: Int, onDone: ((Boolean) -> Unit)? = null) {
        ioScope.launch {
            val ok = if (ensureConnectedFast()) {
                val out = execShellWithFastRetry(
                    "am start -W --user 0 --display $displayId --windowingMode 1 -f 0x10200000 -n com.flipafk.hub/.dex.DexDesktopActivity"
                )
                isAmStartSuccessful(out)
            } else {
                false
            }
            onDone?.let { cb -> mainHandler.post { cb(ok) } }
        }
    }

    /**
     * Khởi chạy BẤT KỲ ứng dụng nào (đặc biệt là ỨNG DỤNG NGÂN HÀNG / VÍ ĐIỆN TỬ / VNeID / GAME) trực tiếp lên
     * Màn hình ngoài Flex Window [coverDisplayId] KHÔNG BAO GIỜ yêu cầu mở màn hình trong:
     * - Dùng cờ đơn nhiệm sạch `0x10200000` (NEW_TASK | RESET_TASK_IF_NEEDED).
     * - Nếu app có `launchMode=singleTask` đang bị kẹt ở màn hình trong (Display 0) khiến `am start` báo
     *   `Warning: Activity not started` hoặc không lên Display #1 -> tự động khởi tạo sạch (`-S`) ngay trên màn hình ngoài!
     */
    @Volatile private var coverLaunchJob: kotlinx.coroutines.Job? = null
    @Volatile private var lastCoverLaunchKey: String = ""
    @Volatile private var lastCoverLaunchAtMs: Long = 0L

    fun launchAppOnCoverDisplayAsync(
        packageName: String,
        activityName: String?,
        coverDisplayId: Int,
        onResult: (Boolean) -> Unit = {}
    ) {
        val now = System.currentTimeMillis()
        val key = "$coverDisplayId:$packageName"
        // Debounce 300ms chống nhấn đúp mở trùng task gây giật lag / co khung hình
        if (key == lastCoverLaunchKey && (now - lastCoverLaunchAtMs) < 300L) {
            mainHandler.post { onResult(true) }
            return
        }
        lastCoverLaunchKey = key
        lastCoverLaunchAtMs = now

        // Hủy job mở app cũ nếu người dùng chuyển app liên tục -> chống nghẽn ADB socket & treo ANR!
        coverLaunchJob?.cancel()
        coverLaunchJob = ioScope.launch {
            val ok = kotlinx.coroutines.withTimeoutOrNull(1800L) {
                if (ensureConnectedFast()) {
                    launchAppOnCoverDisplay(packageName, activityName, coverDisplayId)
                } else {
                    false
                }
            } ?: false
            mainHandler.post { onResult(ok) }
        }
    }

    fun launchAppOnCoverDisplay(
        packageName: String,
        activityName: String?,
        coverDisplayId: Int
    ): Boolean {
        if (!isConnected()) return false
        val resolvedComponent = if (!activityName.isNullOrBlank()) {
            "$packageName/$activityName"
        } else {
            val resolved = execShellWithFastRetry("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $packageName")
                ?.lines()
                ?.lastOrNull { it.contains('/') }
                ?.trim()
            resolved?.takeIf { it.isNotBlank() }
        } ?: return false

        val cleanCoverFlags = "0x10200000"

        // FIX LỖI 1 (V1.1.3): TUYỆT ĐỐI CHỈ DÙNG WINDOWING_MODE_FULLSCREEN (1) TRÊN MÀN HÌNH PHỤ!
        // Loại bỏ hoàn toàn nhánh --windowingMode 5 (FREEFORM) và -W (blocking wait) từng ép game/app dọc
        // vào khung chữ nhật nhỏ nổi lệch giữa màn hình kèm 2 viền nền lớn và gây kẹt/treo ANR!
        val out1 = execShellWithFastRetry(
            "am start --user 0 --display $coverDisplayId --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $cleanCoverFlags -n \"$resolvedComponent\""
        )
        // Cảnh báo này cũng xuất hiện khi app đã ở đúng màn và chỉ được đưa lên trên; khi đó buộc dừng app là sai.
        val trapped1 = out1?.contains("Warning: Activity not started", ignoreCase = true) == true &&
            !isPackageVisibleOnDisplay(packageName, coverDisplayId)
        if (isAmStartSuccessful(out1) && !trapped1) {
            return true
        }

        // Nếu app singleTask đang bị kẹt ở màn hình trong (Display #0) -> tạo phiên sạch (-S) ở chế độ FULLSCREEN (1)!
        val out2 = execShellWithFastRetry(
            "am start -S --user 0 --display $coverDisplayId --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $cleanCoverFlags -n \"$resolvedComponent\""
        )
        if (isAmStartSuccessful(out2) && out2?.contains("Warning: Activity not started", ignoreCase = true) != true) {
            return true
        }

        // Dự phòng chuẩn Android 14/15 không ép Freeform
        val out3 = execShellWithFastRetry(
            "cmd activity start-activity --user 0 --display $coverDisplayId --windowingMode 1 -f $cleanCoverFlags -n \"$resolvedComponent\""
        )
        return isAmStartSuccessful(out3)
    }

    /**
     * Khởi chạy ứng dụng ĐỘC LẬP 100% LÊN MÀN HÌNH RỜI DeX [displayId] (KHÔNG BAO GIỜ chạy ngược lên màn hình điện thoại!):
     * - Hỗ trợ đầy đủ cả cửa sổ nổi Freeform (`windowingMode 5`) lẫn toàn màn trên màn rời (`windowingMode 1`).
     * - Tự động xử lý triệt để lỗi `singleTask` bị kẹt ở Display 0 (điện thoại): khi phát hiện app không lên màn rời
     *   hoặc `Warning: Activity not started`, tự khởi chạy sạch (`-S`) lên đúng `--display $displayId` để chạy ĐỘC LẬP 100%!
     */
    fun launchAppOnExternalDisplayAsync(
        packageName: String,
        activityName: String?,
        displayId: Int,
        freeform: Boolean = false,
        boundsRect: android.graphics.Rect? = null,
        isMirrorDisplay: Boolean = false,
        onResult: (Boolean) -> Unit = {}
    ) {
        ioScope.launch {
            val ok = if (ensureConnectedFast()) {
                launchAppOnExternalDisplay(packageName, activityName, displayId, freeform, boundsRect, isMirrorDisplay)
            } else {
                false
            }
            mainHandler.post { onResult(ok) }
        }
    }

    fun launchAppOnExternalDisplay(
        packageName: String,
        activityName: String?,
        displayId: Int,
        freeform: Boolean = false,
        boundsRect: android.graphics.Rect? = null,
        isMirrorDisplay: Boolean = false
    ): Boolean {
        if (!isConnected()) return false
        val resolvedComponent = if (!activityName.isNullOrBlank()) {
            "$packageName/$activityName"
        } else {
            val resolved = execShellWithFastRetry("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $packageName")
                ?.lines()
                ?.lastOrNull { it.contains('/') }
                ?.trim()
            resolved?.takeIf { it.isNotBlank() }
        } ?: return false

        val multiFlags = "0x18200000"
        val singleTaskFlags = "0x10200000"
        val isSensitive = BankingAppCompat.isBankingOrSensitiveApp(packageName)

        fun applyBoundsIfNeeded() {
            val rect = boundsRect ?: return
            if (!freeform || isSensitive) return
            val dump = execShell("dumpsys activity containers") ?: return
            var onTarget = false
            val taskRegex = Regex("""Task\{[0-9a-fA-F]+\s+#(\d+)\s+type=standard\s+A=\d+:([^\s\}]+)""")
            for (line in dump.lines()) {
                if (line.contains("Display #")) {
                    onTarget = line.contains("Display #$displayId ")
                } else if (onTarget && line.contains("Task{")) {
                    val m = taskRegex.find(line) ?: continue
                    val tid = m.groupValues[1].toIntOrNull() ?: continue
                    val pkg = m.groupValues[2]
                    if (pkg == packageName) {
                        execShellOk("am task resize $tid ${rect.left} ${rect.top} ${rect.right} ${rect.bottom}")
                        break
                    }
                }
            }
        }

        fun tryStartAndVerify(cmd: String): Boolean {
            val out = execShellWithFastRetry(cmd)
            if (!isAmStartSuccessful(out)) return false
            val notStarted = out?.contains("Warning: Activity not started", ignoreCase = true) == true
            if (notStarted && !isPackageVisibleOnDisplay(packageName, displayId)) return false
            // Không dùng cờ `-W` chặn luồng cho app có splash screen -> kiểm tra nhanh & ổn định (chuẩn FlipEx / SmartDock)
            try { Thread.sleep(220L) } catch (_: InterruptedException) {}
            if (isPackageVisibleOnDisplay(packageName, displayId)) {
                applyBoundsIfNeeded()
                return true
            }
            try { Thread.sleep(360L) } catch (_: InterruptedException) {}
            if (isPackageVisibleOnDisplay(packageName, displayId)) {
                applyBoundsIfNeeded()
                return true
            }
            val cleanOk = !notStarted &&
                !isPackageVisibleOnDisplay(packageName, 0) &&
                !isPackageVisibleOnDisplay(packageName, 1)
            if (cleanOk) applyBoundsIfNeeded()
            return cleanOk
        }

        // Với màn chiếu không dây: thử nhanh 1 nhịp mở trực tiếp lên Display rời + 1 nhịp reclaim
        if (isMirrorDisplay) {
            if (tryStartAndVerify(
                    "am start --user 0 --display $displayId --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $singleTaskFlags -n \"$resolvedComponent\""
                )
            ) return true
            if (reclaimTaskToDisplaySync(packageName, displayId, boundsRect)) {
                return true
            }
            return false
        }

        // 1. Ưu tiên mở cửa sổ nổi Freeform trên màn rời DeX (HDMI / USB-C) nếu người dùng chọn
        if (freeform && !isSensitive) {
            if (tryStartAndVerify(
                    "am start --user 0 --display $displayId --windowingMode 5 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $multiFlags -n \"$resolvedComponent\""
                )
            ) return true
        }

        // 2. Mở trực tiếp trên màn rời DeX (fullscreen trên displayId) với cờ chuẩn đơn nhiệm (tương thích 100% app Samsung/Google/Game!)
        if (tryStartAndVerify(
                "am start --user 0 --display $displayId --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $singleTaskFlags -n \"$resolvedComponent\""
            )
        ) return true

        // 3. Mở bằng cờ không ép windowingMode (nhiều màn rời One UI tự cấp cửa sổ DeX theo mặc định)
        if (tryStartAndVerify(
                "am start --user 0 --display $displayId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $singleTaskFlags -n \"$resolvedComponent\""
            )
        ) return true

        // 4. Dự phòng mở theo gói (khi Activity alias chuyển hướng splash screen)
        if (tryStartAndVerify(
                "am start --user 0 --display $displayId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $singleTaskFlags -p \"$packageName\""
            )
        ) return true

        // 5. KHẮC PHỤC TRIỆT ĐỂ LỖI singleTask BỊ KẸT Ở MÀN ĐIỆN THOẠI (Display 0 / 1):
        val desiredWinMode = if (freeform && !isSensitive) 5 else 1
        if (tryStartAndVerify(
                "am start -S --user 0 --display $displayId --windowingMode $desiredWinMode -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $singleTaskFlags -n \"$resolvedComponent\""
            )
        ) return true

        if (desiredWinMode == 5 && tryStartAndVerify(
                "am start -S --user 0 --display $displayId --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $singleTaskFlags -n \"$resolvedComponent\""
            )
        ) return true

        if (tryStartAndVerify(
                "cmd activity start-activity --user 0 --display $displayId -f $singleTaskFlags -n \"$resolvedComponent\""
            )
        ) return true

        // 6. CƠ CHẾ RECLAIM CHUẨN OPEN ANDROID DeX (WmDaemon.java:380):
        // Nếu app singleTask / trampoline đã bị đẩy về Display #0 (điện thoại), kéo thẳng task sang màn hình rời DeX!
        if (reclaimTaskToDisplaySync(packageName, displayId, boundsRect)) {
            return true
        }

        // Nếu app vừa bị hệ thống đẩy nhầm sang điện thoại (Display 0 hoặc Display 1) -> lập tức đưa Pixdesk Touchpad về lại ĐÚNG màn đang bật!
        // QUAN TRỌNG: Khi đang gập máy trên màn ngoài (#1), TUYỆT ĐỐI KHÔNG mở MainActivity trên Display #0 gây hỏi "Mở điện thoại để tiếp tục"!
        if (isPackageVisibleOnDisplay(packageName, 0) || isPackageVisibleOnDisplay(packageName, 1)) {
            val activePhoneDisplay = appContext?.let { CoverAppLauncher.resolveActivePhoneDisplayId(it) } ?: Display.DEFAULT_DISPLAY
            if (activePhoneDisplay != Display.DEFAULT_DISPLAY) {
                execShellWithFastRetry(
                    "am start --user 0 --display $activePhoneDisplay --windowingMode 1 -f 0x10200000 -n com.flipafk.hub/.cover.CoverActivity --ez extra_reset_default false"
                )
            } else {
                execShellWithFastRetry("am start --user 0 --display 0 -f 0x10200000 -n com.flipafk.hub/.MainActivity")
            }
        }
        return false
    }

    /**
     * Kéo task đang nằm lạc ở màn điện thoại (Display #0) sang màn hình rời DeX [targetDisplayId]
     * (chuyển ngữ chuẩn từ `RECLAIM` trong `WmDaemon.java` của Open Android DeX).
     */
    fun reclaimTaskToDisplayAsync(
        packageName: String,
        targetDisplayId: Int,
        boundsRect: android.graphics.Rect? = null
    ) {
        if (targetDisplayId == Display.DEFAULT_DISPLAY || packageName.isBlank()) return
        ioScope.launch {
            if (ensureConnectedFast()) {
                reclaimTaskToDisplaySync(packageName, targetDisplayId, boundsRect)
            }
        }
    }

    fun reclaimTaskToDisplaySync(
        packageName: String,
        targetDisplayId: Int,
        boundsRect: android.graphics.Rect? = null
    ): Boolean {
        if (!isConnected() || targetDisplayId == Display.DEFAULT_DISPLAY || packageName.isBlank()) return false
        val deadline = System.currentTimeMillis() + 1_600L
        var strayTaskId: Int? = null
        while (strayTaskId == null && System.currentTimeMillis() < deadline) {
            val dump = execShell("dumpsys activity containers") ?: break
            strayTaskId = com.flipafk.hub.dex.DexFreeformWindowManager.findStrayTaskIdOutsideDisplay(
                dump,
                packageName,
                targetDisplayId
            )
            if (strayTaskId == null) {
                if (isPackageVisibleOnDisplay(packageName, targetDisplayId)) return true
                try { Thread.sleep(150L) } catch (_: InterruptedException) {}
            }
        }
        val tid = strayTaskId ?: return false
        val moved = execShellOk("am display move-stack $tid $targetDisplayId") ||
            execShellOk("cmd activity display move-stack $tid $targetDisplayId")
        if (moved && boundsRect != null && !BankingAppCompat.isBankingOrSensitiveApp(packageName)) {
            execShellOk("am task resize $tid ${boundsRect.left} ${boundsRect.top} ${boundsRect.right} ${boundsRect.bottom}")
        }
        return moved
    }

    /**
     * Chế độ chiếu trực tiếp cho Smart View / Phản chiếu TV (VD: Display #71 chỉ hỗ trợ Presentation Mirror):
     * Khởi chạy app sạch lên đúng màn điện thoại ĐANG BẬT (màn ngoài #1 khi gập, màn trong #0 khi mở) đang phản chiếu 1:1 lên TV!
     */
    fun launchAppForSmartViewMirrorAsync(
        packageName: String,
        activityName: String?,
        freeform: Boolean = false,
        targetPhoneDisplayId: Int? = null,
        onResult: (Boolean) -> Unit = {}
    ) {
        ioScope.launch {
            val ok = if (ensureConnectedFast()) {
                val mirrorDispId = targetPhoneDisplayId
                    ?: appContext?.let { CoverAppLauncher.resolveActivePhoneDisplayId(it) }
                    ?: Display.DEFAULT_DISPLAY
                val resolvedComponent = if (!activityName.isNullOrBlank()) {
                    "$packageName/$activityName"
                } else {
                    execShellWithFastRetry("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $packageName")
                        ?.lines()
                        ?.lastOrNull { it.contains('/') }
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                }
                val isSensitive = BankingAppCompat.isBankingOrSensitiveApp(packageName)
                var launched = false
                if (resolvedComponent != null) {
                    if (freeform && !isSensitive && mirrorDispId == Display.DEFAULT_DISPLAY) {
                        launched = isAmStartSuccessful(
                            execShellWithFastRetry(
                                "am start --user 0 --display $mirrorDispId --windowingMode 5 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n \"$resolvedComponent\""
                            )
                        )
                    }
                    if (!launched) {
                        launched = isAmStartSuccessful(
                            execShellWithFastRetry(
                                "am start --user 0 --display $mirrorDispId --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n \"$resolvedComponent\""
                            )
                        )
                    }
                    if (!launched) {
                        launched = isAmStartSuccessful(
                            execShellWithFastRetry(
                                "am start --user 0 --display $mirrorDispId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n \"$resolvedComponent\""
                            )
                        )
                    }
                }
                if (!launched && mirrorDispId == Display.DEFAULT_DISPLAY) {
                    launched = execShellOk("monkey -p $packageName -c android.intent.category.LAUNCHER 1")
                }
                launched
            } else {
                false
            }
            mainHandler.post { onResult(ok) }
        }
    }

    private fun isAmStartSuccessful(output: String?): Boolean {
        if (output.isNullOrBlank()) return false
        val hasError = output.contains("Error", ignoreCase = true) ||
            output.contains("Exception", ignoreCase = true) ||
            output.contains("SecurityException", ignoreCase = true) ||
            output.contains("Permission Denial", ignoreCase = true) ||
            output.contains("unable to resolve", ignoreCase = true) ||
            output.contains("does not exist", ignoreCase = true) ||
            output.contains("Aborted", ignoreCase = true) ||
            output.contains("Failure", ignoreCase = true)
        if (hasError) return false
        return output.contains("Starting:", ignoreCase = true) ||
            output.contains("Status: ok", ignoreCase = true) ||
            output.contains("Warning: Activity not started", ignoreCase = true)
    }

    private fun isTcpPortReachable(host: String, port: Int, timeoutMs: Int): Boolean {
        return runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }

    private fun stripIpv6Scope(raw: String?): String =
        raw?.substringBefore('%')?.trim().orEmpty()

    private fun getAllLocalDeviceIpStrings(): Set<String> {
        val set = HashSet<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val raw = stripIpv6Scope(addrs.nextElement().hostAddress)
                    if (raw.isNotBlank()) set.add(raw)
                }
            }
        }
        return set
    }

    private fun detectLocalIpv4Address(): String? {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
            var fallback: String? = null
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (nif.name.startsWith("wlan", ignoreCase = true)) return@runCatching ip
                        if (fallback == null) fallback = ip
                    }
                }
            }
            fallback
        }.getOrNull()
    }
}
