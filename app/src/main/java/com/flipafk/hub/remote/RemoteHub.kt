package com.flipafk.hub.remote

import android.content.Context
import android.hardware.ConsumerIrManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Danh sách thiết bị đã thêm, kết nối tới TV đang chọn và đường phát hồng ngoại. */
class RemoteHub private constructor(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("pixdesk_remote", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val irLock = Mutex()
    val net = LocalNet(app)

    private val _devices = MutableStateFlow(RemoteDevice.listFromJson(prefs.getString(KEY_DEVICES, "").orEmpty()))
    val devices: StateFlow<List<RemoteDevice>> = _devices.asStateFlow()

    private val _irHub = MutableStateFlow(loadHub())
    /** Bộ phát hồng ngoại Broadlink đang dùng. */
    val irHub: StateFlow<HubInfo?> = _irHub.asStateFlow()
    private var hubSession: BroadlinkHub? = null

    private val _link = MutableStateFlow<LinkState>(LinkState.Idle)
    val link: StateFlow<LinkState> = _link.asStateFlow()
    private var session: Session? = null

    private val phoneIr: ConsumerIrManager? =
        app.getSystemService(ConsumerIrManager::class.java)?.takeIf { runCatching { it.hasIrEmitter() }.getOrDefault(false) }

    /** Z Flip 5 không có cổng hồng ngoại; vài máy khác thì có. */
    val phoneHasIr: Boolean get() = phoneIr != null

    fun add(kind: RemoteKind, name: String, host: String = "", brand: String = ""): RemoteDevice {
        val same = _devices.value.firstOrNull { kind.overWifi && it.kind == kind && it.host == host }
        if (same != null) return same
        val device = RemoteDevice(UUID.randomUUID().toString(), kind, name.ifBlank { kind.label }, host.trim(), acBrand = brand)
        _devices.update { it + device }
        save()
        return device
    }

    fun remove(id: String) {
        if (session?.id == id) disconnect()
        _devices.update { list -> list.filterNot { it.id == id } }
        save()
    }

    fun update(id: String, change: (RemoteDevice) -> RemoteDevice) {
        _devices.update { list -> list.map { if (it.id == id) change(it) else it } }
        save()
    }

    fun useHub(hub: HubInfo?) {
        hubSession = null
        _irHub.value = hub
        prefs.edit().putString(
            KEY_HUB,
            hub?.let {
                JSONObject().put("host", it.host).put("mac", it.mac).put("type", it.type).put("name", it.name).toString()
            }
        ).apply()
    }

    private fun loadHub(): HubInfo? = runCatching {
        val o = JSONObject(prefs.getString(KEY_HUB, null) ?: return null)
        HubInfo(o.getString("host"), o.getString("mac"), o.getInt("type"), o.optString("name"), locked = false)
    }.getOrNull()

    private fun save() = prefs.edit().putString(KEY_DEVICES, RemoteDevice.listToJson(_devices.value)).apply()

    // ---- TV qua Wi-Fi ----

    @Synchronized
    fun connect(id: String) {
        val current = session
        if (current != null && current.id == id && current.alive) return
        current?.stop()
        val device = _devices.value.firstOrNull { it.id == id && it.kind.overWifi } ?: return
        session = Session(device).also { it.start() }
    }

    @Synchronized
    fun disconnect() {
        session?.stop()
        session = null
        _link.value = LinkState.Idle
    }

    /** Nút nguồn khi TV đang ngủ và chưa kết nối được: gửi gói đánh thức rồi nối lại. */
    fun power(id: String) {
        if (_link.value == LinkState.Ready) return command(id) { it.key(TvKey.POWER) }
        val mac = _devices.value.firstOrNull { it.id == id }?.mac.orEmpty()
        scope.launch {
            if (mac.isNotEmpty()) {
                runCatching { net.wake(mac) }
                delay(4_000L)
            }
            connect(id)
        }
    }

    fun command(id: String, block: (TvLink) -> Unit) {
        val active = synchronized(this) { session?.takeIf { it.id == id && it.alive } }
        if (active == null) connect(id) else active.post(block)
    }

    private inner class Session(private val device: RemoteDevice) : TvLinkEvents {
        val id = device.id
        @Volatile var alive = true
            private set
        private val link = TvLink.create(device, net, this)
        private val sender: ExecutorService = Executors.newSingleThreadExecutor()

        fun start() {
            onState(LinkState.Connecting)
            thread(name = "pixdesk-tv") {
                val end = runCatching { link?.run() }
                val mine = alive
                alive = false
                link?.close()
                sender.shutdown()
                if (mine) _link.value = end.exceptionOrNull()?.let { LinkState.Failed(explain(it)) } ?: LinkState.Idle
            }
        }

        fun post(block: (TvLink) -> Unit) {
            val target = link ?: return
            runCatching {
                sender.execute {
                    runCatching { block(target) }.onFailure { if (alive) target.close() }
                }
            }
        }

        fun stop() {
            alive = false
            thread { link?.close() }
        }

        override fun onState(state: LinkState) {
            if (alive) _link.value = state
        }

        override fun onSaved(change: (RemoteDevice) -> RemoteDevice) = update(id, change)

        private fun explain(e: Throwable): String = when (e) {
            is ConnectException, is NoRouteToHostException, is SocketTimeoutException, is UnknownHostException ->
                if (net.hasWifi) "Không tìm thấy TV. Bật TV lên và để điện thoại cùng mạng Wi-Fi với TV." else "Điện thoại chưa vào Wi-Fi."
            is IOException -> e.message?.takeIf { it.any { c -> c.code > 127 } } ?: "Mất kết nối với TV."
            else -> "Mất kết nối với TV."
        }
    }

    // ---- Hồng ngoại ----

    private fun hub(): BroadlinkHub {
        val info = _irHub.value ?: throw IOException(NO_IR)
        return hubSession ?: BroadlinkHub(net, info).also { hubSession = it }
    }

    /** Phát dãy hồng ngoại. Ném lỗi kèm lý do khi không phát được. */
    suspend fun sendPulses(pulses: IntArray) = irLock.withLock {
        val ir = phoneIr
        if (_irHub.value == null && ir != null) ir.transmit(CARRIER_HZ, pulses) else hub().send(Broadlink.pulsesToPacket(pulses))
    }

    /** Phát lại mã đã học. */
    suspend fun sendCode(hex: String) = irLock.withLock {
        val packet = hex.hexToBytes() ?: throw IOException("Mã đã lưu bị hỏng, hãy học lại nút này.")
        val ir = phoneIr
        if (_irHub.value == null && ir != null) ir.transmit(CARRIER_HZ, Broadlink.packetToPulses(packet)) else hub().send(packet)
    }

    /** Chờ người dùng bấm một nút của điều khiển gốc vào bộ phát. `null` khi hết giờ. */
    suspend fun learn(): String? = irLock.withLock {
        val hub = hub()
        hub.startLearning()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(LEARN_SECONDS)
        while (System.nanoTime() < deadline) {
            delay(1_000L)
            hub.learned()?.let { return@withLock it.toHex() }
        }
        null
    }

    companion object {
        const val LEARN_SECONDS = 25L
        private const val CARRIER_HZ = 38_000
        private const val KEY_DEVICES = "devices"
        private const val KEY_HUB = "ir_hub"
        private const val NO_IR = "Điện thoại này không có cổng hồng ngoại. Hãy thêm bộ phát Broadlink trước."

        @Volatile private var instance: RemoteHub? = null

        fun get(context: Context): RemoteHub =
            instance ?: synchronized(this) { instance ?: RemoteHub(context).also { instance = it } }
    }
}
