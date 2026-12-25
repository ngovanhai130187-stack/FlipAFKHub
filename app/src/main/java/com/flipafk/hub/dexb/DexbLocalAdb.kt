package com.flipafk.hub.dexb

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.android.AdbMdns
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.security.auth.x500.X500Principal

/**
 * Kết nối ADB cục bộ (`127.0.0.1`) sử dụng chứng chỉ RSA-2048 lưu trong `AndroidKeyStore`,
 * tự dò cổng `adb-tls-connect` qua `AdbMdns`, và khởi chạy tiến trình đặc quyền `DexbWirelessController`
 * qua `/system/bin/app_process` — sao chép 100% `LocalAdb.java` trong DexB Cá Nhân 1.6.
 */
class DexbLocalAdb : AbsAdbConnectionManager() {

    private val privateKey: PrivateKey
    private val cert: Certificate

    init {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        synchronized(DexbLocalAdb::class.java) {
            if (!keyStore.containsAlias(ALIAS)) {
                val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
                val spec = KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_DECRYPT
                )
                    .setKeySize(2048)
                    .setDigests(
                        KeyProperties.DIGEST_NONE,
                        KeyProperties.DIGEST_SHA256,
                        KeyProperties.DIGEST_SHA384,
                        KeyProperties.DIGEST_SHA512
                    )
                    .setSignaturePaddings(
                        KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                        KeyProperties.SIGNATURE_PADDING_RSA_PSS
                    )
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setCertificateSubject(X500Principal("CN=Pixdesk One UI DeX"))
                    .setCertificateSerialNumber(BigInteger.ONE)
                    .setCertificateNotBefore(Date(0L))
                    .setCertificateNotAfter(Date(4102444800000L))
                    .build()
                generator.initialize(spec)
                generator.generateKeyPair()
            }
            privateKey = keyStore.getKey(ALIAS, null) as PrivateKey
            cert = keyStore.getCertificate(ALIAS)
        }
        setApi(Build.VERSION.SDK_INT)
        setHostAddress("127.0.0.1")
        setTimeout(8L, TimeUnit.SECONDS)
        setThrowOnUnauthorised(true)
    }

    override fun getPrivateKey(): PrivateKey = privateKey

    override fun getCertificate(): Certificate = cert

    override fun getDeviceName(): String = "Pixdesk One UI DeX"

    @Throws(Exception::class)
    fun startDesktop(context: Context, port: Int, token: String) {
        if (port !in 1..65535) {
            throw IllegalStateException("Hãy nhập cổng kết nối trong Gỡ lỗi không dây.")
        }
        val sourceDir = context.applicationInfo.sourceDir
        if (!APK_PATH_REGEX.matches(sourceDir) || !TOKEN_REGEX.matches(token)) {
            throw IllegalStateException("Đường dẫn APK hoặc mã phiên không hợp lệ.")
        }
        try {
            if (!connect("127.0.0.1", port)) {
                throw IllegalStateException("Chưa kết nối được ADB cục bộ.")
            }
            val command = "shell:export CLASSPATH='$sourceDir' && exec /system/bin/app_process /system/bin " +
                "--nice-name=pixdesk-oneui-desktop ${DexbWirelessController::class.java.name} $token"
            openStream(command).use { stream ->
                val buf = ByteArray(256)
                val input = stream.openInputStream()
                while (input.read(buf) > 0) {
                    // Giữ stream mở trong khi tiến trình app_process khởi tạo & gắn Binder
                }
            }
        } finally {
            try {
                disconnect()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val ALIAS = "pixdesk-dexb-local-adb"
        const val PREFS_WIRELESS = "dexb_wireless"
        const val KEY_PAIRED = "paired"
        const val KEY_PREFERRED = "preferred"
        const val KEY_CONNECTION_PORT = "connectionPort"
        private val APK_PATH_REGEX = Regex("/[A-Za-z0-9_/.=+~-]+")
        private val TOKEN_REGEX = Regex("[0-9a-f]{32}")

        fun isValidToken(token: String): Boolean = TOKEN_REGEX.matches(token)

        @Throws(InterruptedException::class)
        fun findPort(context: Context, serviceType: String, timeoutSeconds: Long): Int {
            val foundPort = AtomicInteger(0)
            val latch = CountDownLatch(1)
            val mdns = AdbMdns(context, serviceType) { hostAddress, port ->
                if (port > 0 && hostAddress != null) {
                    foundPort.set(port)
                    latch.countDown()
                }
            }
            mdns.start()
            return try {
                latch.await(timeoutSeconds, TimeUnit.SECONDS)
                foundPort.get()
            } finally {
                mdns.stop()
            }
        }

        @Throws(InterruptedException::class)
        fun connectionPort(context: Context): Int {
            val discovered = findPort(context, "adb-tls-connect", 4L)
            if (discovered > 0) return discovered
            return context.getSharedPreferences(PREFS_WIRELESS, Context.MODE_PRIVATE)
                .getInt(KEY_CONNECTION_PORT, 0)
        }
    }
}
