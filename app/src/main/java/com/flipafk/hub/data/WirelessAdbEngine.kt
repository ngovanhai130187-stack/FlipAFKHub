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
import android.view.Display
import android.widget.Toast
import android.provider.Settings
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateExtensions
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.KeyIdentifier
import android.sun.security.x509.PrivateKeyUsageExtension
import android.sun.security.x509.SubjectKeyIdentifierExtension
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.flipafk.hub.model.CoverAspectPreset
import com.flipafk.hub.service.CoverWorkspaceService
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Collections
import java.util.Date
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
 * Động cơ Gỡ lỗi Wi-Fi (Wireless Debugging / Wi-Fi ADB) v20.0:
 * - Sửa triệt để lỗi treo/deadlock `AbsAdbConnectionManager` (bắt buộc setTimeout 5s + throwOnUnauthorised = true)
 * - Bỏ `Security.insertProviderAt(Conscrypt, 1)` toàn cục (để libadb SslUtils tự dùng Conscrypt cho TLSv1.3 mà không xung đột ký X.509)
 * - Dò cổng mDNS chuẩn Android 14/15/16 (`registerServiceInfoCallback` API 34+ + hàng đợi tuần tự API <34, lọc đúng IPv4 nội bộ máy)
 * - Thăm dò cổng TCP nhanh 1.2s trên cả IP máy, IP Wi-Fi và 127.0.0.1 -> không bao giờ kẹt kết nối chết
 * - Giữ Foreground Service trong lúc chờ nhập mã 6 số để One UI không đóng băng tiến trình NSD khi sang Cài đặt
 * - Không bao giờ chạy socket/shell trên Main Thread (chống giật lag & ANR khi mở ứng dụng DeX!)
 */
object WirelessAdbEngine {

    private const val PREFS_NAME = "pixdesk_wireless_adb_prefs"
    private const val KEY_PAIRED = "adb_paired_once"
    private const val KEY_LAST_HOST = "adb_last_host"
    private const val KEY_LAST_CONNECT_PORT = "adb_last_connect_port"
    private const val KEY_DESKTOP_FLAGS = "adb_desktop_flags_on"
    private const val PRIV_KEY_FILE = "pixdesk_adb_key.pk8"
    private const val CERT_FILE = "pixdesk_adb_cert.der"

    private val PACKAGE_NAME_REGEX = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

    private const val NSD_TYPE_PAIRING = "_adb-tls-pairing._tcp."
    private const val NSD_TYPE_CONNECT = "_adb-tls-connect._tcp."

    private val _state = MutableStateFlow(WirelessAdbUiState())
    val state: StateFlow<WirelessAdbUiState> = _state.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdExecutor = Executors.newSingleThreadExecutor()

    @Volatile private var appContext: Context? = null
    @Volatile private var adbManager: PixdeskAdbConnectionManager? = null
    @Volatile private var initialized = false

    private var nsdManager: NsdManager? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private val activeServiceCallbacks = Collections.synchronizedList(mutableListOf<Any>())
    private val legacyResolveQueue = ConcurrentLinkedQueue<Pair<NsdServiceInfo, Boolean>>()
    private val legacyResolving = AtomicBoolean(false)

    private val autoReconnecting = AtomicBoolean(false)
    @Volatile private var lastNotifiedPairPort: Int = -1
    @Volatile private var lastConnectError: String? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val paired = prefs.getBoolean(KEY_PAIRED, false)
        val savedHost = prefs.getString(KEY_LAST_HOST, null)?.takeIf { it.isNotBlank() && !it.contains(':') }
        val lastHost = savedHost ?: "127.0.0.1"
        val lastPort = prefs.getInt(KEY_LAST_CONNECT_PORT, 0)
        val flagsOn = prefs.getBoolean(KEY_DESKTOP_FLAGS, false)
        val connectedNow = isConnected()

        _state.update { cur ->
            cur.copy(
                isPaired = paired || connectedNow,
                isConnected = connectedNow,
                discoveredHost = if (cur.discoveredHost.isBlank() || cur.discoveredHost == "127.0.0.1") lastHost else cur.discoveredHost,
                discoveredConnectPort = if (cur.discoveredConnectPort.isBlank() && lastPort > 0) lastPort.toString() else cur.discoveredConnectPort,
                desktopFlagsEnabled = flagsOn,
                statusMessage = when {
                    connectedNow -> "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp ✅"
                    cur.isBusy -> cur.statusMessage
                    cur.isPairingModeActive -> cur.statusMessage
                    paired -> "Đã ghép nối sẵn · Bật 'Gỡ lỗi không dây' rồi bấm Kết nối ngay"
                    else -> "Chưa ghép nối Gỡ lỗi Wi-Fi (chỉ cần làm 1 lần)"
                }
            )
        }
        initialized = true
        // Dò IPv4 nội bộ trên IO thread (tuyệt đối không chạy NetworkInterface.getNetworkInterfaces() trên Main Thread!)
        if (savedHost == null) {
            ioScope.launch {
                val detected = detectLocalIpv4Address() ?: return@launch
                _state.update { cur ->
                    if (cur.discoveredHost.isBlank() || cur.discoveredHost == "127.0.0.1") {
                        cur.copy(discoveredHost = detected)
                    } else cur
                }
            }
        }
    }

    private fun getOrCreateManager(context: Context): PixdeskAdbConnectionManager {
        adbManager?.let { return it }
        synchronized(this) {
            adbManager?.let { return it }
            val created = PixdeskAdbConnectionManager(context.applicationContext)
            adbManager = created
            return created
        }
    }

    fun isConnected(): Boolean = runCatching { adbManager?.isConnected == true }.getOrDefault(false)

    fun isPaired(context: Context? = appContext): Boolean {
        if (_state.value.isPaired) return true
        val ctx = context ?: return false
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false)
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

    /**
     * Xoá khoá RSA/X.509 cũ (trong trường hợp bản cũ sinh khoá lỗi) để ghép nối mới sạch 100%.
     */
    suspend fun resetCredentials(context: Context) = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        runCatching { adbManager?.disconnect() }
        synchronized(this@WirelessAdbEngine) {
            adbManager = null
        }
        runCatching { File(ctx.filesDir, PRIV_KEY_FILE).delete() }
        runCatching { File(ctx.filesDir, CERT_FILE).delete() }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PAIRED, false)
            .putInt(KEY_LAST_CONNECT_PORT, 0)
            .apply()
        _state.update {
            it.copy(
                isPaired = false,
                isConnected = false,
                isBusy = false,
                lastShellIdentity = "",
                statusMessage = "Đã tạo mới khoá bảo mật ADB. Hãy ghép nối lại bằng mã 6 số!"
            )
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

        // Nếu đã ghép nối từ trước, KHÔNG đang bận, và vừa thấy cổng kết nối -> tự kết nối ngầm an toàn (có timeout 5s)!
        if (!isPairing && isPaired() && !isConnected() && !_state.value.isBusy && autoReconnecting.compareAndSet(false, true)) {
            ioScope.launch {
                try {
                    connectWithHostFallbacks(bestIpv4, port)
                } finally {
                    autoReconnecting.set(false)
                }
            }
        }
    }

    /**
     * Ghép nối 1 lần bằng mã 6 số -> tự động chờ adbd lưu khoá -> kết nối TLS -> cấp quyền & bật cờ DeX!
     */
    suspend fun pairAndConnect(
        context: Context,
        hostRaw: String,
        pairingPortRaw: String,
        pairingCodeRaw: String,
        connectPortRaw: String = "",
        fromNotification: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        init(ctx)
        val preferredHost = hostRaw.trim().takeIf { it.isNotBlank() && !it.contains(':') }
            ?: detectLocalIpv4Address()
            ?: "127.0.0.1"
        val pairPort = pairingPortRaw.trim().toIntOrNull()
        val code = pairingCodeRaw.trim().filter { it.isDigit() }
        val manualConnectPort = connectPortRaw.trim().toIntOrNull()

        if (pairPort == null || pairPort !in 1..65535 || code.length != 6) {
            _state.update { it.copy(isBusy = false, statusMessage = "Vui lòng nhập đúng Cổng ghép nối và Mã 6 chữ số") }
            return@withContext false
        }

        _state.update { it.copy(isBusy = true, statusMessage = "Đang tìm & ghép nối cổng $pairPort...") }

        val pairHosts = buildCandidateHosts(preferredHost)
        val reachablePairHost = pairHosts.firstOrNull { isTcpPortReachable(it, pairPort, 1200) }
            ?: if (isTcpPortReachable("127.0.0.1", pairPort, 1000)) "127.0.0.1" else preferredHost

        val mgr = runCatching { getOrCreateManager(ctx) }.getOrElse { ex ->
            _state.update {
                it.copy(isBusy = false, statusMessage = "Lỗi khởi tạo khoá ADB (${ex.message ?: ex.javaClass.simpleName}) — thử bấm 'Đặt lại khoá'")
            }
            return@withContext false
        }

        val pairError: Throwable? = try {
            val ok = mgr.pair(reachablePairHost, pairPort, code)
            if (ok) null else IllegalStateException("Thiết bị từ chối mã ghép nối")
        } catch (ex: Throwable) {
            ex
        }

        if (pairError != null) {
            val detail = formatFriendlyAdbError(pairError)
            _state.update {
                it.copy(
                    isBusy = false,
                    statusMessage = "Ghép nối thất bại ($detail). Hãy mở lại 'Ghép nối bằng mã' để lấy cổng & mã 6 số mới!"
                )
            }
            return@withContext false
        }

        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PAIRED, true)
            .putString(KEY_LAST_HOST, reachablePairHost)
            .apply()

        _state.update {
            it.copy(
                isPaired = true,
                discoveredHost = reachablePairHost,
                statusMessage = "Ghép nối thành công ✅ Đang tự động kết nối Gỡ lỗi Wi-Fi..."
            )
        }

        // Chờ adbd lưu khoá RSA xuống /data/misc/adb/adb_keys rồi mới kết nối TLS!
        delay(650L)

        val connected = attemptFullConnectSequence(
            ctx = ctx,
            preferredHost = reachablePairHost,
            explicitConnectPort = manualConnectPort
        )

        _state.update {
            it.copy(
                isBusy = false,
                isConnected = connected,
                isPairingModeActive = if (connected) false else it.isPairingModeActive,
                statusMessage = if (connected) {
                    "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp ✅ (Nút nhanh ngầm & DeX sẵn sàng!)"
                } else {
                    val reason = lastConnectError?.let { e -> " ($e)" } ?: ""
                    "Đã ghép nối xong ✅ Nhưng chưa bắt được cổng kết nối$reason — hãy nhập 'Cổng kết nối' trên màn hình Gỡ lỗi không dây rồi bấm 'Kết nối ngay'."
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

    /**
     * Kết nối trực tiếp tới Gỡ lỗi không dây (dùng sau khi đã ghép nối 1 lần, hoặc nhập thẳng IP + Cổng kết nối).
     */
    suspend fun reconnect(
        context: Context,
        hostRaw: String = "",
        connectPortRaw: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        init(ctx)
        if (isConnected() && verifyShellAlive()) {
            _state.update { it.copy(isConnected = true, isBusy = false, statusMessage = "Đang kết nối Gỡ lỗi Wi-Fi ✅") }
            return@withContext true
        }
        _state.update { it.copy(isBusy = true, statusMessage = "Đang dò & kết nối Gỡ lỗi Wi-Fi...") }
        val preferredHost = hostRaw.trim().takeIf { it.isNotBlank() && !it.contains(':') }
            ?: _state.value.discoveredHost.takeIf { it.isNotBlank() && !it.contains(':') }
            ?: detectLocalIpv4Address()
            ?: "127.0.0.1"
        val explicitPort = connectPortRaw.trim().toIntOrNull()

        val ok = attemptFullConnectSequence(ctx, preferredHost, explicitPort)

        _state.update {
            it.copy(
                isBusy = false,
                isConnected = ok,
                statusMessage = if (ok) {
                    "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp ✅ (Nút nhanh & DeX thực thụ đã kích hoạt)"
                } else {
                    val reason = lastConnectError ?: "Chưa thấy cổng Gỡ lỗi không dây đang bật"
                    "Chưa kết nối được ($reason). Hãy bật 'Gỡ lỗi không dây' trên máy và nhập đúng Cổng kết nối."
                }
            )
        }
        ok
    }

    private suspend fun attemptFullConnectSequence(
        ctx: Context,
        preferredHost: String,
        explicitConnectPort: Int?
    ): Boolean {
        lastConnectError = null
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val discoveredPort = _state.value.discoveredConnectPort.toIntOrNull()
        val savedPort = prefs.getInt(KEY_LAST_CONNECT_PORT, 0).takeIf { it > 0 }

        // 1. Nếu người dùng nhập tay cổng kết nối -> thử kết nối thẳng trước tiên!
        if (explicitConnectPort != null && explicitConnectPort in 1..65535) {
            if (connectWithHostFallbacks(preferredHost, explicitConnectPort)) return true
        }

        // 2. Thử cổng NSD đã dò được sẵn (nhanh nhất, < 300ms!)
        if (discoveredPort != null && discoveredPort in 1..65535 && discoveredPort != explicitConnectPort) {
            if (connectWithHostFallbacks(preferredHost, discoveredPort)) return true
        }

        // 3. Dùng libadb connectTls(ctx, 4000ms) (tự dò _adb-tls-connect._tcp)
        if (autoConnectTlsInternal(ctx, 4200L)) return true

        // 4. Thử lại sau 500ms nếu adbd vừa mở lại cổng sau khi ghép nối
        delay(500L)
        val latestDiscovered = _state.value.discoveredConnectPort.toIntOrNull()
        if (latestDiscovered != null && latestDiscovered in 1..65535) {
            if (connectWithHostFallbacks(preferredHost, latestDiscovered)) return true
        }
        if (savedPort != null && savedPort != explicitConnectPort && savedPort != discoveredPort) {
            if (connectWithHostFallbacks(preferredHost, savedPort)) return true
        }
        if (isTcpPortReachable("127.0.0.1", 5555, 600)) {
            if (connectInternal("127.0.0.1", 5555)) return true
        }
        return false
    }

    fun tryAutoReconnectAsync(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        if (!isPaired(ctx) || isConnected()) return
        if (!autoReconnecting.compareAndSet(false, true)) return
        ioScope.launch {
            try {
                val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val host = prefs.getString(KEY_LAST_HOST, null)?.takeIf { it.isNotBlank() && !it.contains(':') }
                    ?: detectLocalIpv4Address()
                    ?: "127.0.0.1"
                val lastPort = prefs.getInt(KEY_LAST_CONNECT_PORT, 0)
                val ok = (lastPort > 0 && isTcpPortReachable(host, lastPort, 700) && connectWithHostFallbacks(host, lastPort)) ||
                    autoConnectTlsInternal(ctx, 3500L)
                if (ok) {
                    _state.update { it.copy(isConnected = true, isPaired = true) }
                }
            } finally {
                autoReconnecting.set(false)
            }
        }
    }

    private fun autoConnectTlsInternal(context: Context, timeoutMs: Long): Boolean {
        return try {
            val mgr = getOrCreateManager(context)
            runCatching { if (!mgr.isConnected) mgr.disconnect() }
            val ok = mgr.connectTls(context, timeoutMs)
            if (ok) {
                val h = mgr.hostAddress.takeIf { it.isNotBlank() } ?: "127.0.0.1"
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(KEY_LAST_HOST, h)
                    .apply()
                onConnectedBootstrap(context)
            }
            ok
        } catch (ex: AdbPairingRequiredException) {
            lastConnectError = "Cần ghép nối lại bằng mã 6 số"
            false
        } catch (ex: Throwable) {
            lastConnectError = formatFriendlyAdbError(ex)
            false
        }
    }

    private fun connectWithHostFallbacks(preferredHost: String, port: Int): Boolean {
        val hosts = buildCandidateHosts(preferredHost)
        val reachable = hosts.filter { isTcpPortReachable(it, port, 1000) }
        val ordered = if (reachable.isNotEmpty()) reachable else hosts
        for (h in ordered) {
            if (connectInternal(h, port)) return true
        }
        return false
    }

    private fun connectInternal(host: String, port: Int): Boolean {
        val ctx = appContext ?: return false
        return try {
            val mgr = getOrCreateManager(ctx)
            if (mgr.isConnected) {
                if (verifyShellAlive()) return true
                runCatching { mgr.disconnect() }
            }
            val ok = mgr.connect(host, port)
            if (ok) {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_PAIRED, true)
                    .putString(KEY_LAST_HOST, host)
                    .putInt(KEY_LAST_CONNECT_PORT, port)
                    .apply()
                _state.update { it.copy(discoveredHost = host, discoveredConnectPort = port.toString()) }
                onConnectedBootstrap(ctx)
            }
            ok
        } catch (ex: AdbPairingRequiredException) {
            lastConnectError = "Thiết bị yêu cầu ghép nối mã 6 số"
            false
        } catch (ex: Throwable) {
            lastConnectError = formatFriendlyAdbError(ex)
            false
        }
    }

    private fun verifyShellAlive(): Boolean {
        val idOut = execShell("id -u")
        return !idOut.isNullOrBlank()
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
        execShell("pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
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
        // Tự động khôi phục khung màn hình ngoài gốc (720×748) nếu từng bị kẹt override kích thước (wm size) từ bản cũ!
        repairAllBuiltInCoverDisplaysSync(context)
    }

    fun execShellOk(command: String): Boolean {
        val out = execShellWithFastRetry("($command) >/dev/null 2>&1 && echo __OK__ || echo __ERR__") ?: return false
        return out.contains("__OK__") && !out.contains("__ERR__")
    }

    /**
     * Thực thi shell có cơ chế phục hồi nhanh 1 nhịp nếu socket ADB cũ bị đứt ngầm khi tắt/mở màn hình.
     */
    private fun execShellWithFastRetry(command: String): String? {
        val first = execShell(command)
        if (first != null) return first
        val ctx = appContext ?: return null
        if (!isPaired(ctx)) return null
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val host = prefs.getString(KEY_LAST_HOST, null)?.takeIf { it.isNotBlank() && !it.contains(':') }
            ?: detectLocalIpv4Address()
            ?: "127.0.0.1"
        val port = _state.value.discoveredConnectPort.toIntOrNull()
            ?: prefs.getInt(KEY_LAST_CONNECT_PORT, 0).takeIf { it > 0 }
        val reconnected = if (port != null && port in 1..65535 && isTcpPortReachable(host, port, 500)) {
            connectInternal(host, port)
        } else {
            false
        }
        return if (reconnected) execShell(command) else null
    }

    fun execShell(command: String): String? {
        val ctx = appContext ?: return null
        val mgr = getOrCreateManager(ctx)
        if (!mgr.isConnected) return null
        return try {
            val stream: AdbStream = mgr.openStream("shell:$command")
            val baos = ByteArrayOutputStream()
            stream.openInputStream().use { input ->
                val buf = ByteArray(2048)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    baos.write(buf, 0, read)
                    if (baos.size() > 32 * 1024) break
                }
            }
            runCatching { stream.close() }
            baos.toString("UTF-8").trim()
        } catch (_: Throwable) {
            if (!runCatching { mgr.isConnected }.getOrDefault(false)) {
                runCatching { mgr.disconnect() }
                _state.update { it.copy(isConnected = false) }
            }
            null
        }
    }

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

        // Khởi chạy hoàn toàn tách biệt (không đọc chờ output -> 0% khả năng treo stream!)
        val ctx = appContext ?: return false
        val mgr = getOrCreateManager(ctx)
        if (!mgr.isConnected) return false
        val started = runCatching {
            val stream: AdbStream = mgr.openStream("shell:sh $scriptPath </dev/null >/dev/null 2>&1 &")
            try { Thread.sleep(250L) } catch (_: InterruptedException) {}
            runCatching { stream.close() }
            true
        }.getOrDefault(false)
        return started
    }

    /**
     * Gửi phím điều hướng / phím hệ thống ĐỘC LẬP lên đúng màn hình [displayId] (Android 10+: `input -d <id>`)
     * -> bấm Back / Recents / Enter / Paste trên DeX KHÔNG BAO GIỜ tác động lên màn hình điện thoại!
     */
    fun sendKeyEventOnDisplayAsync(displayId: Int, keyCode: Int, onDone: ((Boolean) -> Unit)? = null) {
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
        if (!isConnected() || text.isEmpty()) return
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

    /**
     * Phục hồi kết nối Wireless ADB siêu nhanh (tối đa ~1.4s trên IO thread) khi đã ghép nối trước đó
     * nhưng socket vừa đứt ngầm sau khi tắt/mở màn hình hoặc chuyển sang màn rời DeX.
     */
    fun ensureConnectedFast(context: Context? = appContext): Boolean {
        if (isConnected()) return true
        val ctx = context?.applicationContext ?: appContext ?: return false
        init(ctx)
        if (!isPaired(ctx)) return false
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val host = prefs.getString(KEY_LAST_HOST, null)?.takeIf { it.isNotBlank() && !it.contains(':') }
            ?: _state.value.discoveredHost.takeIf { it.isNotBlank() && !it.contains(':') }
            ?: detectLocalIpv4Address()
            ?: "127.0.0.1"
        val port = _state.value.discoveredConnectPort.toIntOrNull()
            ?: prefs.getInt(KEY_LAST_CONNECT_PORT, 0).takeIf { it > 0 }
        if (port != null && port in 1..65535 && isTcpPortReachable(host, port, 650)) {
            if (connectInternal(host, port)) return true
        }
        return autoConnectTlsInternal(ctx, 1600L)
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
        val trapped1 = out1?.contains("Warning: Activity not started", ignoreCase = true) == true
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

    /**
     * Kỹ thuật kích hoạt Native Samsung DeX `SecondaryLauncher` tiềm ẩn trong firmware One UI Z Flip 5
     * (tham khảo FlipEx / LibreDeX trên GitHub):
     * - Mở khoá các cờ desktop cho màn hình rời (KHÔNG bật `force_desktop_mode` toàn cục tránh lỗi màn trong!).
     * - Thử khởi chạy `com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher` hoặc
     *   `com.sec.android.app.desktoplauncher` lên đúng `--display $externalDisplayId`.
     * - Trả `true` nếu firmware cho phép chạy Samsung DeX gốc; trả `false` để tự động dùng Pixdesk One UI 9 DeX.
     */
    fun launchNativeSamsungDexLauncherAsync(
        externalDisplayId: Int,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (externalDisplayId == Display.DEFAULT_DISPLAY) {
            mainHandler.post { onResult(false, "Chưa phát hiện màn hình rời để kích hoạt Samsung DeX gốc.") }
            return
        }
        ioScope.launch {
            if (!ensureConnectedFast()) {
                mainHandler.post { onResult(false, "Hãy ghép nối Gỡ lỗi Wi-Fi 1 lần để kích hoạt Samsung DeX gốc (kiểu FlipEx).") }
                return@launch
            }
            enableTrueDesktopFlagsNow()
            val candidates = listOf(
                "com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher",
                "com.sec.android.app.desktoplauncher/.Launcher",
                "com.sec.android.app.desktoplauncher/com.android.launcher3.Launcher"
            )
            var launched = false
            for (comp in candidates) {
                val out = execShellWithFastRetry(
                    "am start --user 0 --display $externalDisplayId -f 0x10200000 -n \"$comp\""
                )
                if (isAmStartSuccessful(out) && out?.contains("Must be root", ignoreCase = true) != true) {
                    launched = true
                    break
                }
            }
            mainHandler.post {
                if (launched) {
                    onResult(true, "Đã kích hoạt Native Samsung DeX (SecondaryLauncher) trên màn hình rời #$externalDisplayId!")
                } else {
                    onResult(false, "Firmware One UI hiện tại khoá SecondaryLauncher — đang dùng Pixdesk One UI 9 DeX độc lập.")
                }
            }
        }
    }

    fun enableTrueDesktopFlagsNow(): Boolean {
        val ok1 = execShellOk("settings put global force_desktop_mode_on_external_displays 1")
        execShellOk("settings put global hidden_api_policy 1")
        execShellOk("settings put global force_desktop_mode 0")
        val ok2 = execShellOk("settings put global enable_freeform_support 1")
        val ok3 = execShellOk("settings put global force_resizable_activities 1")
        val ok4 = execShellOk("settings put global enable_non_resizable_multi_window 1")
        val anyOk = ok1 || ok2 || ok3 || ok4
        if (anyOk) {
            appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()
                ?.putBoolean(KEY_DESKTOP_FLAGS, true)?.apply()
            _state.update { it.copy(desktopFlagsEnabled = true) }
        }
        return anyOk
    }

    private fun buildCandidateHosts(preferredHost: String): List<String> {
        val list = LinkedHashSet<String>()
        if (preferredHost.isNotBlank() && !preferredHost.contains(':')) {
            list.add(preferredHost)
        }
        detectLocalIpv4Address()?.let { list.add(it) }
        list.add("127.0.0.1")
        return list.toList()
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

    private fun formatFriendlyAdbError(ex: Throwable): String {
        val msg = ex.message.orEmpty()
        return when {
            msg.contains("ECONNREFUSED", ignoreCase = true) || msg.contains("Connection refused", ignoreCase = true) ->
                "Cổng chưa mở hoặc đã hết hạn"
            msg.contains("timed out", ignoreCase = true) || ex is InterruptedException ->
                "Quá thời gian chờ — kiểm tra Gỡ lỗi không dây đang Bật"
            msg.contains("Exchanging message", ignoreCase = true) || msg.contains("cipher", ignoreCase = true) ->
                "Sai mã 6 số hoặc cổng ghép nối"
            msg.contains("Unauthorised", ignoreCase = true) || msg.contains("Unauthorized", ignoreCase = true) ->
                "Chưa được cấp phép — hãy ghép nối lại mã 6 số"
            msg.isNotBlank() -> msg.take(72)
            else -> ex.javaClass.simpleName
        }
    }

    /**
     * Triển khai AbsAdbConnectionManager chuẩn của libadb-android 3.1.1:
     * - Timeout 5 giây + ThrowOnUnauthorised = true -> KHÔNG BAO GIỜ treo/deadlock mLock!
     * - Khoá RSA 2048-bit & chứng chỉ X.509 V3 kiểm tra tính hợp lệ mỗi lần nạp.
     */
    private class PixdeskAdbConnectionManager(context: Context) : AbsAdbConnectionManager() {
        private val privKey: PrivateKey
        private val x509Cert: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            setTimeout(5L, TimeUnit.SECONDS)
            setThrowOnUnauthorised(true)

            val keyFile = File(context.filesDir, PRIV_KEY_FILE)
            val certFile = File(context.filesDir, CERT_FILE)

            val loaded = runCatching {
                if (keyFile.exists() && certFile.exists() && keyFile.length() > 64 && certFile.length() > 64) {
                    val kf = KeyFactory.getInstance("RSA")
                    val pk = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                    val cf = CertificateFactory.getInstance("X.509")
                    val cert = cf.generateCertificate(certFile.inputStream())
                    if (cert is X509Certificate) {
                        cert.checkValidity()
                    }
                    pk to cert
                } else {
                    null
                }
            }.getOrNull()

            if (loaded != null) {
                privKey = loaded.first
                x509Cert = loaded.second
            } else {
                val generated = generateAndPersistCredentials(keyFile, certFile)
                privKey = generated.first
                x509Cert = generated.second
            }
        }

        private fun generateAndPersistCredentials(keyFile: File, certFile: File): Pair<PrivateKey, Certificate> {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val kp = kpg.generateKeyPair()
            val pk = kp.private
            val pub = kp.public

            val subject = "CN=PixdeskZFlip5"
            val alg = "SHA512withRSA"
            val now = Date(System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(5L))
            val expiry = Date(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(3650L))

            val exts = CertificateExtensions().apply {
                set("SubjectKeyIdentifier", SubjectKeyIdentifierExtension(KeyIdentifier(pub).identifier))
                set("PrivateKeyUsage", PrivateKeyUsageExtension(now, expiry))
            }
            val x500 = X500Name(subject)
            val serial = (SecureRandom().nextInt() and Int.MAX_VALUE).coerceAtLeast(1)
            val info = X509CertInfo().apply {
                set(X509CertInfo.VERSION, CertificateVersion(CertificateVersion.V3))
                set(X509CertInfo.SERIAL_NUMBER, CertificateSerialNumber(serial))
                set(X509CertInfo.ALGORITHM_ID, CertificateAlgorithmId(AlgorithmId.get(alg)))
                set(X509CertInfo.SUBJECT, CertificateSubjectName(x500))
                set(X509CertInfo.KEY, CertificateX509Key(pub))
                set(X509CertInfo.VALIDITY, CertificateValidity(now, expiry))
                set(X509CertInfo.ISSUER, CertificateIssuerName(x500))
                set(X509CertInfo.EXTENSIONS, exts)
            }
            val cert = X509CertImpl(info)
            cert.sign(pk, alg)

            runCatching {
                keyFile.writeBytes(pk.encoded)
                certFile.writeBytes(cert.encoded)
            }
            return pk to cert
        }

        override fun getPrivateKey(): PrivateKey = privKey
        override fun getCertificate(): Certificate = x509Cert
        override fun getDeviceName(): String = "Pixdesk-ZFlip5"
    }
}
