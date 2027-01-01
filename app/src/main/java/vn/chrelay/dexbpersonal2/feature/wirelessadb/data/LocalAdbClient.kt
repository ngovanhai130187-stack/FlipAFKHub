package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import vn.chrelay.dexbpersonal2.core.ipc.ControllerLaunch
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol
import java.nio.charset.StandardCharsets
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class ShellLaunchOutcome(
    val launched: Boolean,
    val outputPreview: String = "",
    val error: String? = null,
    /** adbd không nhận khóa này: phải ghép đôi lại, hoặc thử khóa khác. */
    val keyRejected: Boolean = false
)

/**
 * Kết nối tới dịch vụ gỡ lỗi của chính điện thoại bằng [identity].
 * - Giữ `WifiManager.MulticastLock` trong suốt lúc quét `AdbMdns`, nếu không Z Flip 5 không dò ra cổng.
 * - Luồng `app_process` hủy được (`closeActiveStream()`), và chữ nó in ra được giữ lại để chẩn đoán.
 */
class LocalAdbClient(private val identity: AdbIdentity) : AbsAdbConnectionManager() {

    private val activeStream = AtomicReference<AdbStream?>(null)

    init {
        setApi(Build.VERSION.SDK_INT)
        setHostAddress("127.0.0.1")
        setTimeout(8L, TimeUnit.SECONDS)
        setThrowOnUnauthorised(true)
    }

    override fun getPrivateKey(): PrivateKey = identity.privateKey

    override fun getCertificate(): Certificate = identity.certificate

    override fun getDeviceName(): String = "DexB Personal 2.0"

    fun closeActiveStream() {
        runCatching { activeStream.getAndSet(null)?.close() }
        runCatching { disconnect() }
    }

    fun launchShellController(
        context: Context,
        port: Int,
        token: String,
        authority: String,
        resumeSecret: String
    ): ShellLaunchOutcome {
        if (!ShellDesktopProtocol.isValidPort(port)) {
            return ShellLaunchOutcome(false, error = "Cổng kết nối không hợp lệ ($port). Hãy bật Gỡ lỗi không dây hoặc nhập cổng thủ công.")
        }
        val sourceDir = context.applicationInfo.sourceDir
        if (!ShellDesktopProtocol.isValidApkPath(sourceDir) || !ShellDesktopProtocol.isValidToken(token)) {
            return ShellLaunchOutcome(false, error = "Đường dẫn APK hoặc mã phiên bảo mật không hợp lệ.")
        }
        val captured = StringBuilder()
        return try {
            if (!connect("127.0.0.1", port)) {
                return ShellLaunchOutcome(
                    false,
                    error = "Không kết nối được tới 127.0.0.1:$port (chưa bật Gỡ lỗi không dây hoặc chưa ghép đôi khóa RSA này)."
                )
            }
            val stream = openStream("shell:" + ControllerLaunch.command(sourceDir, token, authority, resumeSecret))
            activeStream.set(stream)
            stream.use { s ->
                val buf = ByteArray(512)
                val input = s.openInputStream()
                while (true) {
                    val count = input.read(buf)
                    if (count <= 0) break
                    if (captured.length < 2048) {
                        captured.append(String(buf, 0, count, StandardCharsets.UTF_8))
                    }
                }
            }
            val text = captured.toString().trim()
            if (text.contains("DEXB2_ERR:")) {
                ShellLaunchOutcome(false, outputPreview = text, error = text.substringAfter("DEXB2_ERR:").take(240))
            } else {
                ShellLaunchOutcome(true, outputPreview = text)
            }
        } catch (_: AdbPairingRequiredException) {
            ShellLaunchOutcome(
                false,
                error = "Android không còn nhận khóa đã ghép đôi (thường do đã thu hồi ủy quyền gỡ lỗi). Hãy ghép đôi lại một lần bằng mã 6 số.",
                keyRejected = true
            )
        } catch (e: Exception) {
            val text = captured.toString().trim()
            val detail = buildString {
                append(e.localizedMessage ?: e.javaClass.simpleName)
                if (text.isNotBlank()) append(" | ").append(text.take(200))
            }
            ShellLaunchOutcome(false, outputPreview = text, error = detail)
        } finally {
            activeStream.set(null)
            runCatching { disconnect() }
        }
    }

    companion object {
        const val SERVICE_TLS_CONNECT = "adb-tls-connect"
        const val SERVICE_TLS_PAIRING = "adb-tls-pairing"

        /**
         * Dò cổng mDNS với `WifiManager.MulticastLock` để Samsung Galaxy Z Flip 5 luôn nhận gói tin mDNS nội bộ.
         */
        fun discoverPort(
            context: Context,
            serviceType: String,
            timeoutSeconds: Long,
            shouldStop: () -> Boolean = { false }
        ): Int {
            val foundPort = AtomicInteger(0)
            val latch = CountDownLatch(1)
            val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
            val multicastLock = runCatching {
                wifiManager?.createMulticastLock("dexb2-mdns-$serviceType")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            val mdns = AdbMdns(context.applicationContext, serviceType) { hostAddress, port ->
                if (port in 1..65535 && hostAddress != null) {
                    foundPort.set(port)
                    latch.countDown()
                }
            }
            return try {
                mdns.start()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
                while (!shouldStop() && System.nanoTime() < deadline) {
                    if (latch.await(100L, TimeUnit.MILLISECONDS)) break
                }
                foundPort.get()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                0
            } finally {
                runCatching { mdns.stop() }
                runCatching {
                    if (multicastLock?.isHeld == true) multicastLock.release()
                }
            }
        }
    }
}
