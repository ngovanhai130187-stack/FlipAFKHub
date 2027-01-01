package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

class AdbKeyFileTest {

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `khoa duoc giu qua cac lan mo va mat khi xoa`() {
        val file = AdbKeyFile(folder.root)
        assertNull(file.load())
        val created = file.loadOrCreate()
        val again = AdbKeyFile(folder.root).loadOrCreate()
        assertArrayEquals(created.privateKey.encoded, again.privateKey.encoded)
        assertEquals(created.certificate, again.certificate)
        file.delete()
        assertNull(file.load())
    }

    @Test
    fun `khoa ky duoc khi bat tay TLS 1_3 nhu luc ghep doi`() {
        val identity = AdbKeyFile(folder.root).loadOrCreate()
        identity.certificate.verify(identity.certificate.publicKey)
        val context = SSLContext.getInstance("TLSv1.3").apply { init(arrayOf<KeyManager>(OneKey(identity)), arrayOf(TrustAll), null) }
        (context.serverSocketFactory.createServerSocket(0) as SSLServerSocket).use { server ->
            server.needClientAuth = true
            var seen: java.security.PublicKey? = null
            val phone = thread {
                (server.accept() as SSLSocket).use { socket ->
                    val first = socket.inputStream.read()
                    seen = socket.session.peerCertificates.first().publicKey
                    socket.outputStream.write(first)
                }
            }
            (context.socketFactory.createSocket("127.0.0.1", server.localPort) as SSLSocket).use { socket ->
                socket.soTimeout = 10_000
                socket.outputStream.write(7)
                assertEquals(7, socket.inputStream.read())
            }
            phone.join(10_000)
            assertEquals(identity.certificate.publicKey, seen)
            assertTrue(!phone.isAlive)
        }
    }

    private class OneKey(private val identity: AdbIdentity) : X509ExtendedKeyManager() {
        override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf("key")
        override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = "key"
        override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = arrayOf("key")
        override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) = "key"
        override fun getCertificateChain(alias: String?) = arrayOf(identity.certificate as X509Certificate)
        override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey
    }

    private object TrustAll : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
