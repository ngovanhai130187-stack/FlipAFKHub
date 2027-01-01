package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import android.content.Context
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/** Khóa và chứng chỉ mà điện thoại ghi nhớ khi ghép đôi. */
class AdbIdentity(val privateKey: PrivateKey, val certificate: Certificate)

/**
 * Khóa ghép đôi của Pixdesk, lưu trong vùng riêng của ứng dụng và không nằm trong bản sao lưu.
 *
 * Không dùng AndroidKeyStore để tạo khóa mới: trên Android 17 khóa tạo ở đó không ký được khi bắt tay TLS với dịch vụ
 * gỡ lỗi ("RSA routines: internal error"), nên mã đúng vẫn ghép hỏng.
 */
internal class AdbKeyFile(directory: File) {

    constructor(context: Context) : this(context.noBackupFilesDir)

    private val keyFile = File(directory, "pixdesk_adb_link.pk8")
    private val certFile = File(directory, "pixdesk_adb_link.der")

    fun load(): AdbIdentity? = if (keyFile.exists() && certFile.exists()) runCatching { read(keyFile, certFile) }.getOrNull() else null

    fun loadOrCreate(): AdbIdentity = synchronized(LOCK) { load() ?: create() }

    fun delete() {
        synchronized(LOCK) {
            keyFile.delete()
            certFile.delete()
        }
    }

    private fun create(): AdbIdentity {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Pixdesk")
        val info = X509CertInfo().apply {
            set(X509CertInfo.VERSION, CertificateVersion(CertificateVersion.V3))
            set(X509CertInfo.SERIAL_NUMBER, CertificateSerialNumber(1))
            set(X509CertInfo.ALGORITHM_ID, CertificateAlgorithmId(AlgorithmId.get(SIGNATURE)))
            set(X509CertInfo.SUBJECT, CertificateSubjectName(name))
            set(X509CertInfo.ISSUER, CertificateIssuerName(name))
            set(X509CertInfo.KEY, CertificateX509Key(pair.public))
            set(X509CertInfo.VALIDITY, CertificateValidity(Date(0L), Date(4102444800000L)))
        }
        val certificate = X509CertImpl(info).apply { sign(pair.private, SIGNATURE) }
        keyFile.writeBytes(pair.private.encoded)
        certFile.writeBytes(certificate.encoded)
        // Đọc lại từ tệp để chắc chắn những lần sau dùng đúng khóa này.
        return read(keyFile, certFile)
    }

    companion object {
        private const val SIGNATURE = "SHA256withRSA"
        private val LOCK = Any()

        fun read(keyFile: File, certFile: File) = AdbIdentity(
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())),
            certFile.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        )
    }
}

/** Khóa trong AndroidKeyStore của các bản tới V3.0.0. Chỉ còn được đọc, để ai đang nối được không phải ghép lại. */
internal object KeystoreAdbKey {

    private const val ALIAS = "pixdesk-dexb-local-adb"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun load(): AdbIdentity? = runCatching {
        val store = store()
        AdbIdentity(store.getKey(ALIAS, null) as PrivateKey, store.getCertificate(ALIAS))
    }.getOrNull()

    fun forget() {
        runCatching { store().deleteEntry(ALIAS) }
    }
}
