package com.flipafk.hub.data

import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.conscrypt.Conscrypt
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

data class WirelessAdbUiState(
    val isPaired: Boolean = false,
    val isConnected: Boolean = false,
    val isBusy: Boolean = false,
    val isPairingModeActive: Boolean = false,
    val discoveredHost: String = "127.0.0.1",
    val discoveredPairPort: String = "",
    val discoveredConnectPort: String = "",
    val statusMessage: String = "Chưa ghép nối Gỡ lỗi Wi-Fi (chỉ cần làm 1 lần)",
    val desktopFlagsEnabled: Boolean = false
)

/**
 * Động cơ Gỡ lỗi không dây (Wireless Debugging / Wi-Fi ADB) tích hợp TRỰC TIẾP trong Pixdesk (v19.0):
 * - THAY THẾ HOÀN TOÀN Shizuku! Không cần cài thêm app ngoài, không cần PC, không cần root.
 * - Ghép nối 1 lần duy nhất bằng mã 6 số -> khoá RSA 2048-bit & chứng chỉ X.509 được lưu vĩnh viễn trên máy.
 * - Tự động dò cổng ghép nối (_adb-tls-pairing._tcp) & cổng kết nối (_adb-tls-connect._tcp) qua NsdManager.
 * - Sau khi kết nối, TỰ ĐỘNG:
 *   1. Cấp WRITE_SECURE_SETTINGS cho Pixdesk (Vị trí & Tiết kiệm pin chạy ngầm vĩnh viễn)
 *   2. Bật chế độ Desktop / Freeform thực thụ trên màn rời HDMI/USB-C (force_desktop_mode_on_external_displays, enable_freeform_support, force_resizable_activities)
 *   3. Điều khiển ngầm 25ms không qua Quick Panel One UI: Wi-Fi, Bluetooth, 4G/5G, Điểm truy cập, Vị trí, Máy bay, Tiết kiệm pin, NFC
 *   4. Mở thẳng ứng dụng lên màn hình rời DeX (--display <id> --windowingMode 5) không văng về màn hình điện thoại!
 */
object WirelessAdbEngine {

    private const val PREFS_NAME = "pixdesk_wireless_adb_prefs"
    private const val KEY_PAIRED = "adb_paired_once"
    private const val KEY_LAST_HOST = "adb_last_host"
    private const val KEY_LAST_CONNECT_PORT = "adb_last_connect_port"
    private const val KEY_DESKTOP_FLAGS = "adb_desktop_flags_on"
    private const val PRIV_KEY_FILE = "pixdesk_adb_key.pk8"
    private const val CERT_FILE = "pixdesk_adb_cert.der"

    private const val NSD_TYPE_PAIRING = "_adb-tls-pairing._tcp."
    private const val NSD_TYPE_CONNECT = "_adb-tls-connect._tcp."

    private val _state = MutableStateFlow(WirelessAdbUiState())
    val state: StateFlow<WirelessAdbUiState> = _state.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var appContext: Context? = null
    @Volatile private var adbManager: PixdeskAdbConnectionManager? = null
    @Volatile private var initialized = false
    @Volatile private var conscryptInstalled = false

    private var nsdManager: NsdManager? = null
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var autoReconnecting = false
    @Volatile private var lastNotifiedPairPort: Int = -1

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!conscryptInstalled) {
            conscryptInstalled = true
            runCatching {
                Security.insertProviderAt(Conscrypt.newProvider(), 1)
            }
        }
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val paired = prefs.getBoolean(KEY_PAIRED, false)
        val lastHost = prefs.getString(KEY_LAST_HOST, "127.0.0.1") ?: "127.0.0.1"
        val lastPort = prefs.getInt(KEY_LAST_CONNECT_PORT, 0)
        val flagsOn = prefs.getBoolean(KEY_DESKTOP_FLAGS, false)

        _state.update {
            it.copy(
                isPaired = paired,
                discoveredHost = lastHost,
                discoveredConnectPort = if (lastPort > 0) lastPort.toString() else it.discoveredConnectPort,
                desktopFlagsEnabled = flagsOn,
                statusMessage = when {
                    isConnected() -> "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp ✅"
                    paired -> "Đã ghép nối sẵn · Đang tự kết nối lại khi bật Gỡ lỗi Wi-Fi"
                    else -> "Chưa ghép nối Gỡ lỗi Wi-Fi (chỉ cần làm 1 lần)"
                }
            )
        }
        initialized = true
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
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val ok = runCatching { context.startActivity(devIntent); true }.getOrDefault(false)
        if (!ok) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /**
     * Bắt đầu tự dò IP + Cổng ghép nối + Cổng kết nối Gỡ lỗi Wi-Fi trên chính Z Flip 5 bằng NsdManager.
     */
    fun startPortDiscovery(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        stopPortDiscovery()
        nsdManager = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val nsd = nsdManager ?: return

        pairingDiscoveryListener = createDiscoveryListener(nsd, isPairing = true)
        connectDiscoveryListener = createDiscoveryListener(nsd, isPairing = false)

        runCatching { nsd.discoverServices(NSD_TYPE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingDiscoveryListener) }
        runCatching { nsd.discoverServices(NSD_TYPE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectDiscoveryListener) }
    }

    /**
     * Kích hoạt chế độ thông báo nhập mã ghép nối trực tiếp (giống Shizuku):
     * - Giữ NSD listener chạy liên tục khi người dùng chuyển sang Cài đặt hệ thống
     * - Ngay khi người dùng chạm "Ghép nối thiết bị bằng mã ghép nối", tự bật thông báo nổi có ô nhập mã 6 số!
     */
    fun startPairingNotificationFlow(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        lastNotifiedPairPort = -1
        _state.update {
            it.copy(
                isPairingModeActive = true,
                statusMessage = "Đang chờ bạn bấm 'Ghép nối thiết bị bằng mã ghép nối' — ô nhập mã sẽ tự hiện trên thông báo!"
            )
        }
        startPortDiscovery(ctx)
        val curPairPort = _state.value.discoveredPairPort.toIntOrNull()
        if (curPairPort != null && curPairPort > 0) {
            lastNotifiedPairPort = curPairPort
            WirelessAdbNotificationHelper.showCodeInputNotification(
                ctx,
                _state.value.discoveredHost.ifBlank { "127.0.0.1" },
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

    /**
     * Chỉ dừng dò NSD khi người dùng KHÔNG ở chế độ chờ thông báo nhập mã.
     */
    fun stopPortDiscoveryIfIdle() {
        if (!_state.value.isPairingModeActive) {
            stopPortDiscovery()
        }
    }

    fun stopPortDiscovery() {
        val nsd = nsdManager ?: return
        pairingDiscoveryListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        connectDiscoveryListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        pairingDiscoveryListener = null
        connectDiscoveryListener = null
    }

    private fun createDiscoveryListener(nsd: NsdManager, isPairing: Boolean): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {}
            override fun onServiceFound(service: NsdServiceInfo?) {
                if (service == null) return
                runCatching {
                    nsd.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
                            val port = serviceInfo?.port ?: return
                            val host = serviceInfo.host?.hostAddress ?: "127.0.0.1"
                            if (port <= 0) return
                            _state.update { cur ->
                                if (isPairing) {
                                    cur.copy(
                                        discoveredHost = if (host.isNotBlank()) host else cur.discoveredHost,
                                        discoveredPairPort = port.toString()
                                    )
                                } else {
                                    cur.copy(
                                        discoveredHost = if (host.isNotBlank()) host else cur.discoveredHost,
                                        discoveredConnectPort = port.toString()
                                    )
                                }
                            }
                            // Khi người dùng vừa chọn "Ghép nối thiết bị bằng mã ghép nối" trên màn hình Cài đặt:
                            // NSD phát hiện cổng pairing mới -> bật ngay thông báo Heads-up có ô nhập mã 6 số trực tiếp!
                            if (isPairing && _state.value.isPairingModeActive && !isConnected() && !_state.value.isBusy) {
                                if (port != lastNotifiedPairPort) {
                                    lastNotifiedPairPort = port
                                    appContext?.let { ctx ->
                                        mainHandler.post {
                                            WirelessAdbNotificationHelper.showCodeInputNotification(ctx, host, port.toString())
                                        }
                                    }
                                }
                            }
                            // Nếu đã ghép nối từ trước và vừa thấy cổng kết nối -> tự động kết nối ngầm luôn!
                            if (!isPairing && isPaired() && !isConnected() && !autoReconnecting) {
                                autoReconnecting = true
                                Thread {
                                    runCatching { connectInternal(host, port) }
                                    autoReconnecting = false
                                }.start()
                            }
                        }
                    })
                }
            }
            override fun onServiceLost(service: NsdServiceInfo?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }
    }

    /**
     * Ghép nối 1 lần bằng mã 6 số -> tự động kết nối & kích hoạt toàn bộ quyền + cờ DeX thực thụ!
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
        val host = hostRaw.trim().ifBlank { "127.0.0.1" }
        val pairPort = pairingPortRaw.trim().toIntOrNull()
        val code = pairingCodeRaw.trim().replace(" ", "")
        val manualConnectPort = connectPortRaw.trim().toIntOrNull()

        if (pairPort == null || pairPort !in 1..65535 || code.length < 6) {
            _state.update { it.copy(isBusy = false, statusMessage = "Nhập đúng Cổng ghép nối và Mã 6 số") }
            return@withContext false
        }

        _state.update { it.copy(isBusy = true, statusMessage = "Đang ghép nối Gỡ lỗi Wi-Fi...") }
        val pairedOk = runCatching {
            val mgr = getOrCreateManager(ctx)
            mgr.pair(host, pairPort, code)
        }.getOrElse { ex ->
            _state.update {
                it.copy(
                    isBusy = false,
                    statusMessage = "Ghép nối thất bại (${ex.message ?: ex.javaClass.simpleName}) — kiểm tra lại mã 6 số & cổng ghép nối"
                )
            }
            return@withContext false
        }

        if (!pairedOk) {
            _state.update { it.copy(isBusy = false, statusMessage = "Mã ghép nối hoặc cổng không đúng — hãy thử lại") }
            return@withContext false
        }

        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PAIRED, true)
            .putString(KEY_LAST_HOST, host)
            .apply()

        _state.update { it.copy(isPaired = true, statusMessage = "Ghép nối thành công! Đang tự động kết nối...") }

        // Thử kết nối bằng cổng đã nhập, cổng dò được, hoặc autoConnect TLS tự động!
        val candidatePort = manualConnectPort ?: _state.value.discoveredConnectPort.toIntOrNull()
        val connected = if (candidatePort != null && candidatePort in 1..65535) {
            connectInternal(host, candidatePort) || autoConnectInternal(ctx)
        } else {
            autoConnectInternal(ctx)
        }

        _state.update {
            it.copy(
                isBusy = false,
                isConnected = connected,
                isPairingModeActive = if (connected) false else it.isPairingModeActive,
                statusMessage = if (connected) {
                    "Đã ghép nối & kích hoạt vĩnh viễn! Toàn bộ nút nhanh & DeX chạy trực tiếp ✅"
                } else {
                    "Đã ghép nối xong ✅ Hãy chạm 'Kết nối lại' (hoặc nhập cổng kết nối trên màn hình Gỡ lỗi không dây)"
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

    suspend fun reconnect(
        context: Context,
        hostRaw: String = "",
        connectPortRaw: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        init(ctx)
        if (isConnected()) {
            _state.update { it.copy(isConnected = true, isBusy = false, statusMessage = "Đang kết nối Gỡ lỗi Wi-Fi ✅") }
            return@withContext true
        }
        _state.update { it.copy(isBusy = true, statusMessage = "Đang tự động kết nối Gỡ lỗi Wi-Fi...") }
        val host = hostRaw.trim().ifBlank { _state.value.discoveredHost.ifBlank { "127.0.0.1" } }
        val port = connectPortRaw.trim().toIntOrNull()
            ?: _state.value.discoveredConnectPort.toIntOrNull()
            ?: ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_LAST_CONNECT_PORT, 0).takeIf { it > 0 }

        val ok = autoConnectInternal(ctx) ||
            (port != null && connectInternal(host, port)) ||
            connectInternal("127.0.0.1", 5555)

        _state.update {
            it.copy(
                isBusy = false,
                isConnected = ok,
                statusMessage = if (ok) {
                    "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp ✅ (Tự bật nút nhanh & DeX thực thụ)"
                } else {
                    "Không tìm thấy cổng Gỡ lỗi Wi-Fi — hãy kiểm tra công tắc 'Gỡ lỗi không dây' đang Bật"
                }
            )
        }
        ok
    }

    fun tryAutoReconnectAsync(context: Context) {
        val ctx = context.applicationContext
        init(ctx)
        if (!isPaired(ctx) || isConnected() || autoReconnecting) return
        autoReconnecting = true
        Thread {
            runCatching {
                if (!autoConnectInternal(ctx)) {
                    val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val host = prefs.getString(KEY_LAST_HOST, "127.0.0.1") ?: "127.0.0.1"
                    val lastPort = prefs.getInt(KEY_LAST_CONNECT_PORT, 0)
                    if (lastPort > 0) connectInternal(host, lastPort)
                }
            }
            autoReconnecting = false
        }.start()
    }

    private fun autoConnectInternal(context: Context): Boolean {
        return runCatching {
            val mgr = getOrCreateManager(context)
            val ok = mgr.autoConnect(context, 4000L)
            if (ok) onConnectedBootstrap(context)
            ok
        }.getOrDefault(false)
    }

    private fun connectInternal(host: String, port: Int): Boolean {
        val ctx = appContext ?: return false
        return runCatching {
            val mgr = getOrCreateManager(ctx)
            val ok = mgr.connect(host, port)
            if (ok) {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(KEY_LAST_HOST, host)
                    .putInt(KEY_LAST_CONNECT_PORT, port)
                    .apply()
                _state.update { it.copy(discoveredHost = host, discoveredConnectPort = port.toString()) }
                onConnectedBootstrap(ctx)
            }
            ok
        }.getOrDefault(false)
    }

    /**
     * Ngay sau khi kết nối thành công -> tự cấp WRITE_SECURE_SETTINGS và bật đầy đủ cờ Desktop Mode thực thụ trên màn rời!
     */
    private fun onConnectedBootstrap(context: Context) {
        _state.update { it.copy(isConnected = true, isPaired = true, statusMessage = "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp ✅") }
        execShell("pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
        val f1 = execShellOk("settings put global force_desktop_mode_on_external_displays 1")
        val f2 = execShellOk("settings put global enable_freeform_support 1")
        val f3 = execShellOk("settings put global force_resizable_activities 1")
        if (f1 || f2 || f3) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_DESKTOP_FLAGS, true)
                .apply()
            _state.update { it.copy(desktopFlagsEnabled = true) }
        }
    }

    fun execShellOk(command: String): Boolean {
        val res = execShell(command)
        return res != null
    }

    fun execShell(command: String): String? {
        val ctx = appContext ?: return null
        val mgr = getOrCreateManager(ctx)
        if (!mgr.isConnected) return null
        return runCatching {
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
        }.getOrNull()
    }

    // =========================================================================
    // ĐIỀU KHIỂN TRỰC TIẾP QUA GỠ LỖI WI-FI (KHÔNG ĐỤNG QUICK PANEL ONE UI!)
    // =========================================================================

    fun setWifiEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("svc wifi ${if (enabled) "enable" else "disable"}")

    fun setBluetoothEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("svc bluetooth ${if (enabled) "enable" else "disable"}")

    fun setMobileDataEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("svc data ${if (enabled) "enable" else "disable"}")

    fun setHotspotEnabledDirect(enabled: Boolean): Boolean {
        if (!enabled) {
            return execShellOk("cmd wifi stop-softap")
        }
        return execShellOk("cmd wifi start-softap Pixdesk_ZFlip5 wpa2 12345678") ||
            execShellOk("cmd wifi start-softap Pixdesk_ZFlip5 open")
    }

    fun setLocationEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("cmd location set-location-enabled ${if (enabled) "true" else "false"}")

    fun setAirplaneModeDirect(enabled: Boolean): Boolean =
        execShellOk("cmd connectivity airplane-mode ${if (enabled) "enable" else "disable"}")

    fun setPowerSavingDirect(enabled: Boolean): Boolean =
        execShellOk("settings put global low_power ${if (enabled) "1" else "0"}")

    fun setNfcEnabledDirect(enabled: Boolean): Boolean =
        execShellOk("svc nfc ${if (enabled) "enable" else "disable"}")

    /**
     * Khởi chạy ứng dụng THẲNG LÊN MÀN HÌNH RỜI DeX (cửa sổ PC độc lập, KHÔNG chuyển về màn điện thoại!).
     */
    fun launchAppOnExternalDisplay(
        packageName: String,
        activityName: String?,
        displayId: Int,
        freeform: Boolean = false
    ): Boolean {
        if (!isConnected()) return false
        val component = if (!activityName.isNullOrBlank()) "$packageName/$activityName" else packageName
        val modeArg = if (freeform) "--windowingMode 5 " else ""
        val cmd = if (!activityName.isNullOrBlank()) {
            "am start --display $displayId $modeArg-n \"$component\""
        } else {
            "monkey -p $packageName -c android.intent.category.LAUNCHER 1"
        }
        val out = execShell(cmd) ?: return false
        return !out.contains("Error", ignoreCase = true) && !out.contains("Exception", ignoreCase = true)
    }

    fun enableTrueDesktopFlagsNow(): Boolean {
        val ok1 = execShellOk("settings put global force_desktop_mode_on_external_displays 1")
        val ok2 = execShellOk("settings put global enable_freeform_support 1")
        val ok3 = execShellOk("settings put global force_resizable_activities 1")
        val anyOk = ok1 || ok2 || ok3
        if (anyOk) {
            appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()
                ?.putBoolean(KEY_DESKTOP_FLAGS, true)?.apply()
            _state.update { it.copy(desktopFlagsEnabled = true) }
        }
        return anyOk
    }

    /**
     * Triển khai AbsAdbConnectionManager của libadb-android với khoá RSA 2048-bit & chứng chỉ X.509 lưu vĩnh viễn.
     */
    private class PixdeskAdbConnectionManager(context: Context) : AbsAdbConnectionManager() {
        private val privKey: PrivateKey
        private val x509Cert: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            val keyFile = File(context.filesDir, PRIV_KEY_FILE)
            val certFile = File(context.filesDir, CERT_FILE)

            val loaded = runCatching {
                if (keyFile.exists() && certFile.exists()) {
                    val kf = KeyFactory.getInstance("RSA")
                    val pk = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                    val cf = CertificateFactory.getInstance("X.509")
                    val cert = cf.generateCertificate(certFile.inputStream())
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
            val now = Date()
            val expiry = Date(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(3650L))

            val exts = CertificateExtensions().apply {
                set("SubjectKeyIdentifier", SubjectKeyIdentifierExtension(KeyIdentifier(pub).identifier))
                set("PrivateKeyUsage", PrivateKeyUsageExtension(now, expiry))
            }
            val x500 = X500Name(subject)
            val info = X509CertInfo().apply {
                set(X509CertInfo.VERSION, CertificateVersion(CertificateVersion.V3))
                set(X509CertInfo.SERIAL_NUMBER, CertificateSerialNumber((System.currentTimeMillis() and 0x7FFFFFFFL).toInt()))
                set(X509CertInfo.ALGORITHM_ID, CertificateAlgorithmId(AlgorithmId.get(alg)))
                // sun-security-android (cổng Java 6/7) bắt buộc bọc X500Name trong CertificateSubjectName / CertificateIssuerName!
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
