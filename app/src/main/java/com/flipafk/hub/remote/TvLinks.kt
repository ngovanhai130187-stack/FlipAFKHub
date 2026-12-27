package com.flipafk.hub.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.net.SocketException
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.Date
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLException
import javax.net.ssl.X509ExtendedKeyManager
import javax.security.auth.x500.X500Principal

/** Việc một kết nối báo ra ngoài. Được gọi từ luồng của kết nối đó. */
interface TvLinkEvents {
    fun onState(state: LinkState)
    /** TV vừa cấp khóa, chứng chỉ hoặc địa chỉ mạng cần nhớ. */
    fun onSaved(change: (RemoteDevice) -> RemoteDevice)
}

/** Kết nối tới một TV. [run] giữ luồng tới khi mất kết nối; các hàm còn lại gọi được từ luồng khác (không phải Main). */
interface TvLink : Closeable {
    fun run()
    fun key(key: TvKey)
    fun text(value: String)
    fun open(app: TvApp)
    fun code(value: String) = Unit

    companion object {
        fun create(device: RemoteDevice, net: LocalNet, events: TvLinkEvents): TvLink? = when (device.kind) {
            RemoteKind.SAMSUNG -> SamsungLink(device, net, events)
            RemoteKind.LG -> LgLink(device, net, events)
            RemoteKind.ANDROID_TV -> AndroidTvLink(device, net, events)
            else -> null
        }
    }
}

private const val APP_NAME = "Pixdesk"

private fun b64(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray())

/** TV Samsung chạy Tizen (từ 2016). */
internal class SamsungLink(private val device: RemoteDevice, private val net: LocalNet, private val events: TvLinkEvents) : TvLink {

    @Volatile private var web: MiniWebSocket? = null
    @Volatile private var closed = false

    override fun run() {
        val socket = try {
            connect()
        } catch (e: ConnectException) {
            // Vài đời 2016 chỉ mở cổng không mã hóa.
            MiniWebSocket.open(net.socket(device.host, PLAIN_PORT), device.host, PLAIN_PORT, path(token = ""))
        }
        web = socket
        if (closed) return socket.close()
        if (device.token.isEmpty()) events.onState(LinkState.WaitingForTv)
        while (true) {
            val message = JSONObject(socket.receive() ?: break)
            when (message.optString("event")) {
                "ms.channel.connect" -> {
                    val token = message.optJSONObject("data")?.optString("token").orEmpty()
                    val mac = if (device.mac.isEmpty()) {
                        MAC.find(net.fetch(device.host, PLAIN_PORT, "/api/v2/"))?.groupValues?.get(1).orEmpty()
                    } else {
                        ""
                    }
                    events.onSaved { it.copy(token = token.ifEmpty { it.token }, mac = mac.ifEmpty { it.mac }) }
                    events.onState(LinkState.Ready)
                }
                "ms.channel.unauthorized" -> {
                    events.onSaved { it.copy(token = "") }
                    throw IOException("TV đã từ chối. Vào Cài đặt, Trình quản lý kết nối thiết bị trên TV để cho phép Pixdesk rồi thử lại.")
                }
                "ms.channel.timeOut" -> throw IOException("Chưa bấm Cho phép trên TV. Hãy thử lại.")
            }
        }
    }

    private fun connect(): MiniWebSocket {
        val link = net.tls(device.host, TLS_PORT, device.pin)
        events.onSaved { it.copy(pin = link.pin) }
        return MiniWebSocket.open(link.socket, device.host, TLS_PORT, path(device.token))
    }

    private fun path(token: String): String {
        val name = URLEncoder.encode(b64(APP_NAME), "UTF-8")
        return "/api/v2/channels/samsung.remote.control?name=$name" + if (token.isEmpty()) "" else "&token=${URLEncoder.encode(token, "UTF-8")}"
    }

    override fun key(key: TvKey) = control(
        JSONObject().put("Cmd", "Click").put("DataOfCmd", key.samsung).put("Option", "false").put("TypeOfRemote", "SendRemoteKey")
    )

    override fun text(value: String) = control(
        JSONObject().put("Cmd", b64(value)).put("DataOfCmd", "base64").put("TypeOfRemote", "SendInputString")
    )

    override fun open(app: TvApp) = send(
        "ms.channel.emit",
        JSONObject().put("event", "ed.apps.launch").put("to", "host").put(
            "data", JSONObject().put("action_type", "DEEP_LINK").put("appId", app.samsungId).put("metaTag", "")
        )
    )

    private fun control(params: JSONObject) = send("ms.remote.control", params)

    private fun send(method: String, params: JSONObject) {
        val socket = web ?: throw IOException("Chưa kết nối với TV.")
        socket.send(JSONObject().put("method", method).put("params", params).toString())
    }

    override fun close() {
        closed = true
        web?.close()
    }

    private companion object {
        const val TLS_PORT = 8002
        const val PLAIN_PORT = 8001
        val MAC = Regex("\"wifiMac\"\\s*:\\s*\"([0-9a-fA-F:]{17})\"")
    }
}

/** TV LG chạy webOS. Lệnh đi qua kết nối chính, còn các nút bấm đi qua một kết nối phụ do TV cấp. */
internal class LgLink(private val device: RemoteDevice, private val net: LocalNet, private val events: TvLinkEvents) : TvLink {

    @Volatile private var main: MiniWebSocket? = null
    @Volatile private var pointer: MiniWebSocket? = null
    @Volatile private var closed = false
    private var pin = device.pin
    private var nextId = 0

    override fun run() {
        val socket = try {
            openWeb(secure = true, host = device.host, port = 3001, path = "/")
        } catch (e: ConnectException) {
            openWeb(secure = false, host = device.host, port = 3000, path = "/")
        }
        main = socket
        if (closed) return socket.close()
        var signed = true
        register(socket, signed)
        while (true) {
            val message = JSONObject(socket.receive() ?: break)
            val payload = message.optJSONObject("payload") ?: JSONObject()
            when (message.optString("type")) {
                "registered" -> {
                    val key = payload.optString("client-key")
                    if (key.isNotEmpty()) events.onSaved { it.copy(token = key) }
                    request("com.webos.service.networkinput/getPointerInputSocket", id = "pointer")
                    if (device.mac.isEmpty()) request("com.webos.service.connectionmanager/getinfo", id = "net")
                }
                "response" -> when (message.optString("id")) {
                    "register" -> if (payload.optString("pairingType") == "PROMPT") events.onState(LinkState.WaitingForTv)
                    "pointer" -> {
                        openPointer(payload.optString("socketPath"))
                        events.onState(LinkState.Ready)
                    }
                    "net" -> {
                        val mac = listOf("wiredInfo", "wifiInfo")
                            .firstNotNullOfOrNull { payload.optJSONObject(it)?.optString("macAddress")?.ifEmpty { null } }
                        if (mac != null) events.onSaved { it.copy(mac = mac) }
                    }
                }
                "error" -> when (message.optString("id")) {
                    "register" -> if (signed) {
                        // Bản webOS mới không nhận chữ ký cũ, gửi lại không kèm chữ ký.
                        signed = false
                        register(socket, signed)
                    } else {
                        throw IOException("TV đã từ chối: ${message.optString("error")}. Hãy thử lại và bấm Đồng ý trên TV.")
                    }
                    "pointer" -> throw IOException("TV không cho điều khiển nút bấm: ${message.optString("error")}")
                }
            }
        }
    }

    private fun openWeb(secure: Boolean, host: String, port: Int, path: String): MiniWebSocket {
        val socket: Socket = if (secure) {
            val link = net.tls(host, port, pin)
            if (pin.isEmpty()) {
                pin = link.pin
                events.onSaved { it.copy(pin = link.pin) }
            }
            link.socket
        } else {
            net.socket(host, port)
        }
        return MiniWebSocket.open(socket, host, port, path)
    }

    private fun openPointer(address: String) {
        val uri = URI(address)
        // Chỉ nối lại đúng TV đang điều khiển, không theo địa chỉ khác mà nó trả về.
        val secure = uri.scheme == "wss"
        val port = if (uri.port > 0) uri.port else if (secure) 3001 else 3000
        val socket = openWeb(secure, device.host, port, uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: ""))
        pointer = socket
        if (closed) socket.close()
    }

    private fun register(socket: MiniWebSocket, signed: Boolean) {
        val manifest = JSONObject().put("manifestVersion", 1).put("appVersion", "1.1")
        if (signed) {
            manifest.put("permissions", LgManifest.array(LgManifest.OPEN))
                .put("signatures", LgManifest.signatures())
                .put("signed", LgManifest.signed())
        } else {
            manifest.put("permissions", LgManifest.array((LgManifest.OPEN + LgManifest.SIGNED).distinct().sorted()))
        }
        val payload = JSONObject().put("forcePairing", false).put("pairingType", "PROMPT").put("manifest", manifest)
        if (device.token.isNotEmpty()) payload.put("client-key", device.token)
        socket.send(JSONObject().put("type", "register").put("id", "register").put("payload", payload).toString())
    }

    private fun request(uri: String, payload: JSONObject = JSONObject(), id: String = "cmd${nextId++}") {
        val socket = main ?: throw IOException("Chưa kết nối với TV.")
        socket.send(JSONObject().put("type", "request").put("id", id).put("uri", "ssap://$uri").put("payload", payload).toString())
    }

    override fun key(key: TvKey) {
        if (key == TvKey.POWER) return request("system/turnOff")
        val socket = pointer ?: throw IOException("Chưa kết nối với TV.")
        socket.send("type:button\nname:${key.lg}\n\n")
    }

    override fun text(value: String) =
        request("com.webos.service.ime/insertText", JSONObject().put("text", value).put("replace", 0))

    override fun open(app: TvApp) = request("system.launcher/launch", JSONObject().put("id", app.lgId))

    override fun close() {
        closed = true
        pointer?.close()
        main?.close()
    }
}

/** TV Android và Google TV (Sony, TCL, Xiaomi, Casper, Skyworth, Philips, box Android…). */
internal class AndroidTvLink(private val device: RemoteDevice, private val net: LocalNet, private val events: TvLinkEvents) : TvLink {

    @Volatile private var link: TlsLink? = null
    @Volatile private var closed = false
    private val codes = SynchronousQueue<String>()
    private val writing = Any()
    @Volatile private var imeCounter = 0
    @Volatile private var fieldCounter = 0
    private var greeted = false
    private var pin = device.pin

    override fun run() {
        if (device.token != PAIRED) pair()
        if (closed) return
        try {
            control()
        } catch (e: IOException) {
            // TV đã quên điện thoại này (khôi phục cài đặt, xóa điều khiển): nó đóng kết nối trước khi chào.
            if (closed || greeted || !(e is SSLException || e is EOFException || e is SocketException && e !is ConnectException)) throw e
            pair()
            control()
        }
    }

    private fun pair() {
        val secure = open(PAIR_PORT)
        val input = secure.socket.inputStream.buffered()
        fun send(build: ProtoWriter.() -> Unit) =
            write(secure, ProtoWriter().int(1, 2).int(2, STATUS_OK).apply(build).framed())

        secure.socket.soTimeout = 15_000
        send { message(10) { text(1, "atvremote"); text(2, APP_NAME) } }
        while (true) {
            val message = ProtoMessage.readFrame(input)
            if (message.int(2) != STATUS_OK) {
                val wrong = message.int(2) == STATUS_BAD_SECRET
                throw IOException(if (wrong) "Mã không đúng. Hãy kết nối lại để TV hiện mã mới." else "TV từ chối ghép đôi (${message.int(2)}).")
            }
            when {
                message.has(11) -> send { message(20) { message(1) { hexCode() }; int(3, ROLE_INPUT) } }
                message.has(20) -> send { message(30) { message(1) { hexCode() }; int(2, ROLE_INPUT) } }
                message.has(31) -> {
                    val secret = askCode(secure.certificate)
                    send { message(40) { bytes(1, secret) } }
                }
                message.has(41) -> {
                    events.onSaved { it.copy(token = PAIRED) }
                    secure.socket.close()
                    return
                }
            }
        }
    }

    private fun ProtoWriter.hexCode() {
        int(1, 3)
        int(2, 6)
    }

    /** Hỏi tới khi mã khớp; byte đầu của mã là phần kiểm tra nên biết ngay nếu nhập nhầm. */
    private fun askCode(server: X509Certificate): ByteArray {
        val client = TvIdentity.certificate()
        var error = ""
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
        while (!closed) {
            events.onState(LinkState.NeedsCode(error))
            val code = codes.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                ?: throw IOException("Hết giờ chờ mã. Hãy kết nối lại.")
            if (closed) break
            pairingSecret(client.publicKey as RSAPublicKey, server.publicKey as RSAPublicKey, code)?.let {
                events.onState(LinkState.Connecting)
                return it
            }
            error = "Mã chưa đúng, hãy nhập lại mã đang hiện trên TV."
        }
        throw IOException("Đã hủy ghép đôi.")
    }

    override fun code(value: String) {
        codes.offer(value.trim(), 2, TimeUnit.SECONDS)
    }

    private fun control() {
        val secure = open(REMOTE_PORT)
        val input = secure.socket.inputStream.buffered()
        // TV gửi nhịp 5 giây một lần; im lâu hơn thế là đã mất kết nối.
        secure.socket.soTimeout = 20_000
        while (true) {
            val message = ProtoMessage.readFrame(input)
            greeted = true
            when {
                message.has(1) -> {
                    val features = message.child(1)!!.int(1) and FEATURES
                    write(secure, ProtoWriter().message(1) {
                        int(1, features)
                        message(2) { int(3, 1); text(4, "1"); text(5, "atvremote"); text(6, "1.0.0") }
                    }.framed())
                }
                message.has(2) -> write(secure, ProtoWriter().message(2) { int(1, FEATURES) }.framed())
                message.has(8) -> write(secure, ProtoWriter().message(9) { int(1, message.child(8)!!.int(1)) }.framed())
                message.has(20) -> message.child(20)!!.let {
                    imeCounter = it.child(1)?.int(1) ?: 0
                    fieldCounter = it.child(2)?.int(1) ?: 0
                }
                message.has(22) -> message.child(22)!!.child(2)?.let { fieldCounter = it.int(1) }
                message.has(40) -> events.onState(LinkState.Ready)
            }
        }
    }

    private fun open(port: Int): TlsLink {
        // Lúc ghép đôi, mã trên TV đã xác nhận chứng chỉ của nó nên không cần đối chiếu dấu vân tay cũ.
        val pairing = port == PAIR_PORT
        val opened = net.tls(device.host, port, if (pairing) "" else pin, arrayOf(TvIdentity.keyManager()))
        link = opened
        if (closed) opened.socket.close()
        pin = if (pairing) "" else opened.pin
        events.onSaved { it.copy(pin = pin) }
        return opened
    }

    private fun write(link: TlsLink, data: ByteArray) = synchronized(writing) {
        link.socket.outputStream.run {
            write(data)
            flush()
        }
    }

    private fun send(build: ProtoWriter.() -> Unit) =
        write(link ?: throw IOException("Chưa kết nối với TV."), ProtoWriter().apply(build).framed())

    override fun key(key: TvKey) = send { message(10) { int(1, key.android); int(2, DIRECTION_SHORT) } }

    override fun text(value: String) = send {
        message(21) {
            int(1, imeCounter)
            int(2, fieldCounter)
            message(3) {
                int(1, 1)
                message(2) { int(1, value.length); int(2, value.length); text(3, value) }
            }
        }
    }

    override fun open(app: TvApp) = send { message(90) { text(1, app.link) } }

    override fun close() {
        closed = true
        codes.offer("")
        runCatching { link?.socket?.close() }
    }

    companion object {
        private const val PAIR_PORT = 6467
        private const val REMOTE_PORT = 6466
        private const val STATUS_OK = 200
        private const val STATUS_BAD_SECRET = 402
        private const val ROLE_INPUT = 1
        private const val DIRECTION_SHORT = 3
        private const val PAIRED = "paired"
        /** Nhịp giữ kết nối, phím, bàn phím chữ, nguồn, âm lượng, mở ứng dụng. */
        private const val FEATURES = 1 or 2 or 4 or 32 or 64 or 512

        /** Khóa ghép đôi tính từ hai chứng chỉ và mã 6 ký tự trên TV; `null` khi mã sai. */
        internal fun pairingSecret(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray? {
            val bytes = code.takeIf { it.length == 6 }?.hexToBytes() ?: return null
            val hash = MessageDigest.getInstance("SHA-256").run {
                for (key in listOf(client, server)) {
                    update(key.modulus.unsigned())
                    update(key.publicExponent.unsigned())
                }
                update(bytes, 1, 2)
                digest()
            }
            return hash.takeIf { it[0] == bytes[0] }
        }

        private fun BigInteger.unsigned(): ByteArray = toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
    }
}

/** Chứng chỉ của điện thoại khi nói chuyện với Android TV. Khóa nằm trong kho khóa của máy nên không xuất ra được. */
internal object TvIdentity {
    private const val ALIAS = "pixdesk_tv_remote"

    @Synchronized
    fun certificate(): X509Certificate = store().getCertificate(ALIAS) as X509Certificate

    @Synchronized
    private fun store(): KeyStore {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(ALIAS)) return store
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(2048)
            .setDigests(
                KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512
            )
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setCertificateSubject(X500Principal("CN=atvremote"))
            .setCertificateSerialNumber(BigInteger.valueOf(1_000L))
            .setCertificateNotBefore(Date(0L))
            .setCertificateNotAfter(Date(4_102_444_800_000L))
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").run {
            initialize(spec)
            generateKeyPair()
        }
        return store.apply { load(null) }
    }

    fun keyManager(): KeyManager {
        val store = synchronized(this) { store() }
        val key = store.getKey(ALIAS, null) as PrivateKey
        val chain = arrayOf(store.getCertificate(ALIAS) as X509Certificate)
        return object : X509ExtendedKeyManager() {
            override fun chooseClientAlias(types: Array<String>, issuers: Array<Principal>?, socket: Socket?) = ALIAS
            override fun chooseEngineClientAlias(types: Array<String>, issuers: Array<Principal>?, engine: SSLEngine?) = ALIAS
            override fun getClientAliases(type: String, issuers: Array<Principal>?) = arrayOf(ALIAS)
            override fun getCertificateChain(alias: String) = chain
            override fun getPrivateKey(alias: String) = key
            override fun getServerAliases(type: String, issuers: Array<Principal>?): Array<String>? = null
            override fun chooseServerAlias(type: String, issuers: Array<Principal>?, socket: Socket?): String? = null
        }
    }
}
