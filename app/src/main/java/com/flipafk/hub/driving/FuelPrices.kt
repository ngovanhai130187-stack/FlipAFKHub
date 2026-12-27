package com.flipafk.hub.driving

import android.content.Context
import com.flipafk.hub.model.DrivingVehicleType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Giá bán lẻ một lít, tính bằng đồng. Vùng 2 là các địa bàn xa kho, giá cao hơn. */
data class FuelPrice(val name: String, val zone1: Int, val zone2: Int) {
    val isDiesel: Boolean get() = name.contains("DO ", ignoreCase = true) || name.contains("diesel", ignoreCase = true)
    val isPetrol: Boolean get() = name.contains("RON", ignoreCase = true)

    fun forZone(zone2Selected: Boolean): Int = if (zone2Selected) zone2 else zone1
}

data class FuelPriceBoard(
    val prices: List<FuelPrice> = emptyList(),
    /** Ngày nguồn cập nhật giá, không phải ngày app tải về. */
    val priceDate: LocalDate? = null,
    val source: String = "",
    val checkedAtMs: Long = 0L,
    val loading: Boolean = false,
    val lastCheckFailed: Boolean = false
) {
    /** Giá thường được điều chỉnh mỗi thứ Năm, nên quá 8 ngày chưa đổi hoặc 2 ngày chưa kiểm tra được thì coi là cũ. */
    fun isOld(nowMs: Long): Boolean {
        val date = priceDate ?: return true
        val today = Instant.ofEpochMilli(nowMs).atZone(VIETNAM).toLocalDate()
        return ChronoUnit.DAYS.between(date, today) > 8 || nowMs - checkedAtMs > 2 * DAY_MS
    }

    fun mainFor(vehicle: DrivingVehicleType): FuelPrice? =
        if (vehicle == DrivingVehicleType.TRUCK) prices.firstOrNull { it.isDiesel && "0,05" in it.name } ?: prices.firstOrNull { it.isDiesel }
        else prices.firstOrNull { it.isPetrol && "95-III" in it.name } ?: prices.firstOrNull { it.isPetrol }

    companion object {
        internal val VIETNAM: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
        private const val DAY_MS = 86_400_000L
    }
}

fun formatDong(value: Int): String = String.format(Locale.US, "%,d", value).replace(',', '.')

internal fun httpGet(url: String, accept: String = "application/json"): String {
    val conn = URL(url).openConnection() as HttpURLConnection
    try {
        conn.connectTimeout = 8_000
        conn.readTimeout = 12_000
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.1")
        check(conn.responseCode == 200)
        return conn.inputStream.bufferedReader().use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

/** Giá xăng dầu Petrolimex công bố; hỏi cổng của Petrolimex trước, VietFuel API (nguồn mở) khi cổng không trả lời. */
object FuelPrices {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _board = MutableStateFlow(FuelPriceBoard())
    val board: StateFlow<FuelPriceBoard> = _board.asStateFlow()

    fun refresh(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        scope.launch { update(app, force) }
    }

    /** Có gọi mạng nên không chạy trên Main Thread. */
    fun update(context: Context, force: Boolean = false) {
        val prefs = context.getSharedPreferences("pixdesk_fuel", Context.MODE_PRIVATE)
        synchronized(this) {
            if (_board.value.prices.isEmpty()) prefs.getString("board", null)?.let { saved -> decode(saved)?.let { _board.value = it } }
            val current = _board.value
            if (current.loading || (!force && System.currentTimeMillis() - current.checkedAtMs < CHECK_EVERY_MS)) return
            _board.value = current.copy(loading = true)
        }
        val fresh = SOURCES.firstNotNullOfOrNull { (url, source, parse) ->
            runCatching { parse(httpGet(url))?.copy(source = source, checkedAtMs = System.currentTimeMillis()) }.getOrNull()
        }
        _board.value = fresh ?: _board.value.copy(loading = false, lastCheckFailed = true)
        if (fresh != null) prefs.edit().putString("board", encode(fresh)).apply()
    }

    internal fun parsePetrolimex(json: String): FuelPriceBoard? {
        val objects = JSONObject(json).optJSONArray("Objects") ?: return null
        val items = (0 until objects.length()).mapNotNull { objects.optJSONObject(it) }
            .sortedBy { it.optInt("DIsplayOrder", it.optInt("OrderIndex", 99)) }
        val prices = items.mapNotNull { price(it.optString("Title"), it.opt("Zone1Price"), it.opt("Zone2Price")) }.distinctBy { it.name }
        return board(prices, items.mapNotNull { parseDate(it.optString("LastModified")) }.maxOrNull())
    }

    internal fun parseVietFuel(json: String): FuelPriceBoard? {
        val root = JSONObject(json)
        val body = root.optJSONObject("data") ?: root
        val items = root.optJSONArray("data") ?: body.optJSONArray("prices") ?: return null
        val prices = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            .mapNotNull { price(it.optString("name"), it.opt("region1"), it.opt("region2")) }.distinctBy { it.name }
        val date = listOfNotNull(body, root.optJSONObject("meta"), root)
            .firstNotNullOfOrNull { o -> parseDate(o.optString("priceDate").ifBlank { o.optString("price_date") }) }
        return board(prices, date)
    }

    /** Thiếu ngày thì không dùng, vì không nói được giá cũ hay mới. */
    private fun board(prices: List<FuelPrice>, date: LocalDate?) = if (prices.isEmpty() || date == null) null else FuelPriceBoard(prices, date)

    private fun price(name: String, zone1: Any?, zone2: Any?): FuelPrice? {
        val first = dong(zone1) ?: return null
        return if (name.isBlank()) null else FuelPrice(name.trim(), first, dong(zone2) ?: first)
    }

    private fun dong(value: Any?): Int? = when (value) {
        is Number -> value.toInt()
        is String -> value.substringBefore(" ").filter(Char::isDigit).toIntOrNull()
        else -> null
    }?.takeIf { it in 5_000..100_000 }

    /** Giờ có kèm múi giờ thì đổi sang giờ Việt Nam trước khi lấy ngày. */
    internal fun parseDate(text: String): LocalDate? =
        runCatching { OffsetDateTime.parse(text).atZoneSameInstant(FuelPriceBoard.VIETNAM).toLocalDate() }
            .recoverCatching { LocalDateTime.parse(text).toLocalDate() }
            .recoverCatching { LocalDate.parse(text.take(10)) }
            .getOrNull()

    internal fun encode(board: FuelPriceBoard): String = JSONObject()
        .put("date", board.priceDate.toString()).put("source", board.source).put("checked", board.checkedAtMs)
        .put("prices", JSONArray(board.prices.map { JSONArray(listOf(it.name, it.zone1, it.zone2)) }))
        .toString()

    internal fun decode(text: String): FuelPriceBoard? = runCatching {
        val o = JSONObject(text)
        val prices = o.getJSONArray("prices")
        FuelPriceBoard(
            prices = (0 until prices.length()).map { prices.getJSONArray(it) }.map { FuelPrice(it.getString(0), it.getInt(1), it.getInt(2)) },
            priceDate = LocalDate.parse(o.getString("date")),
            source = o.getString("source"),
            checkedAtMs = o.getLong("checked")
        )
    }.getOrNull()

    private const val CHECK_EVERY_MS = 3 * 3_600_000L

    /** Địa chỉ mà trang petrolimex.com.vn dùng để hiện bảng giá; phần `x-request` là bộ lọc công khai, không phải khóa. */
    private const val PETROLIMEX_URL =
        "https://portals.petrolimex.com.vn/~apis/portals/cms.item/search?x-request=eyJGaWx0ZXJCeSI6eyJBbmQiOlt7IlN5c3RlbUlEIjp7IkVxdWFscyI6IjY3ODNkYzEyNzFmZjQ0OWU5NWI3NGE5NTIwOTY0MTY5In19LHsiUmVwb3NpdG9yeUlEIjp7IkVxdWFscyI6ImE5NTQ1MWUyM2I0NzRmZTU4ODZiZmI3Y2Y4NDNmNTNjIn19LHsiUmVwb3NpdG9yeUVudGl0eUlEIjp7IkVxdWFscyI6IjM4MDEzNzhmZTFlMDQ1YjFhZmExMGRlN2M1Nzc2MTI0In19LHsiU3RhdHVzIjp7IkVxdWFscyI6IlB1Ymxpc2hlZCJ9fV19LCJTb3J0QnkiOnsiTGFzdE1vZGlmaWVkIjoiRGVzY2VuZGluZyJ9LCJQYWdpbmF0aW9uIjp7IlRvdGFsUmVjb3JkcyI6LTEsIlRvdGFsUGFnZXMiOjAsIlBhZ2VTaXplIjowLCJQYWdlTnVtYmVyIjowfX0"

    private val SOURCES: List<Triple<String, String, (String) -> FuelPriceBoard?>> = listOf(
        Triple(PETROLIMEX_URL, "Petrolimex", ::parsePetrolimex),
        Triple("https://vietfuel-api.tranqui.workers.dev/api/v1/fuel-prices/petrolimex", "Petrolimex, qua VietFuel API", ::parseVietFuel)
    )
}
