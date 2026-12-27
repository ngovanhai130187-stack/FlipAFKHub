package com.flipafk.hub.driving

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Xml
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class DrivingNewsItem(val title: String, val source: String, val publishedAtMs: Long, val link: String)

data class DrivingNewsBoard(
    val items: List<DrivingNewsItem> = emptyList(),
    val checkedAtMs: Long = 0L,
    val loading: Boolean = false,
    val lastCheckFailed: Boolean = false
) {
    /** Tin đăng trong ngày hôm nay theo giờ Việt Nam. */
    fun today(nowMs: Long): List<DrivingNewsItem> = items.filter { vietnamDate(it.publishedAtMs) == vietnamDate(nowMs) }
}

internal fun vietnamDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(FuelPriceBoard.VIETNAM).toLocalDate()

/** "14:05" nếu là hôm nay, còn lại là "26/12", để người lái luôn biết tin mới hay cũ. */
fun drivingTimeLabel(ms: Long, nowMs: Long): String {
    val time = Instant.ofEpochMilli(ms).atZone(FuelPriceBoard.VIETNAM)
    return if (time.toLocalDate() == vietnamDate(nowMs)) String.format(Locale.US, "%02d:%02d", time.hour, time.minute)
    else "${time.dayOfMonth}/${time.monthValue}"
}

/** Tin giao thông và xe cộ từ RSS công khai của các báo Việt Nam, mới nhất trước. Chỉ giữ tiêu đề, giờ đăng và đường dẫn. */
object DrivingNews {
    private class Feed(val url: String, val source: String, /** Mục tin chung: chỉ lấy bài có liên quan tới đi đường. */ val general: Boolean)

    private val FEEDS = listOf(
        Feed("https://vnexpress.net/rss/oto-xe-may.rss", "VnExpress", general = false),
        Feed("https://vnexpress.net/rss/thoi-su.rss", "VnExpress", general = true),
        Feed("https://tuoitre.vn/rss/xe.rss", "Tuổi Trẻ", general = false),
        Feed("https://tuoitre.vn/rss/thoi-su.rss", "Tuổi Trẻ", general = true),
        Feed("https://thanhnien.vn/rss/xe.rss", "Thanh Niên", general = false)
    )
    private val ON_THE_ROAD = Regex(
        "giao thong|cao toc|quoc lo|ket xe|un tac|tai nan|o to|xe may|xe tai|xe khach|xang|dau diesel|phat nguoi|" +
            "bien so|giay phep lai|dang kiem|cam duong|cam xe|san bay|ngap|bao so|mua lon|sat lo|csgt|tram thu phi|metro"
    )
    private const val CHECK_EVERY_MS = 30 * 60_000L
    private const val KEEP_MS = 3 * 86_400_000L
    private const val MAX_ITEMS = 24

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _board = MutableStateFlow(DrivingNewsBoard())
    val board: StateFlow<DrivingNewsBoard> = _board.asStateFlow()

    fun refresh(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        scope.launch { update(app, force) }
    }

    fun update(context: Context, force: Boolean = false) {
        val prefs = context.getSharedPreferences("pixdesk_news", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (_board.value.checkedAtMs == 0L) prefs.getString("board", null)?.let(::decode)?.let { _board.value = it }
            val current = _board.value
            if (current.loading || (!force && now - current.checkedAtMs < CHECK_EVERY_MS)) return
            _board.value = current.copy(loading = true)
        }
        val fetched = FEEDS.mapNotNull { feed ->
            runCatching {
                parseRss(httpGet(feed.url, "application/rss+xml, text/xml"), feed.source)
                    .filter { !feed.general || ON_THE_ROAD.containsMatchIn(foldVietnamese(it.title)) }
            }.getOrNull()
        }
        val items = merge(fetched.flatten(), now)
        if (items.isEmpty()) {
            _board.value = _board.value.copy(loading = false, lastCheckFailed = true)
        } else {
            val fresh = DrivingNewsBoard(items, checkedAtMs = now)
            _board.value = fresh
            prefs.edit().putString("board", encode(fresh)).apply()
        }
    }

    internal fun merge(items: List<DrivingNewsItem>, nowMs: Long): List<DrivingNewsItem> = items
        .filter { nowMs - it.publishedAtMs < KEEP_MS && it.publishedAtMs <= nowMs + 3_600_000L }
        .sortedByDescending { it.publishedAtMs }
        .distinctBy { foldVietnamese(it.title) }
        .take(MAX_ITEMS)

    internal fun parseRss(xml: String, source: String, parser: XmlPullParser = Xml.newPullParser()): List<DrivingNewsItem> {
        parser.setInput(xml.trimStart('\uFEFF', ' ', '\n', '\r').reader())
        val items = ArrayList<DrivingNewsItem>()
        var inItem = false
        var tag = ""
        val fields = HashMap<String, StringBuilder>()
        while (true) {
            when (parser.next()) {
                XmlPullParser.END_DOCUMENT -> return items
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag == "item") {
                        inItem = true
                        fields.clear()
                    }
                }
                XmlPullParser.TEXT -> if (inItem && tag in FIELDS) fields.getOrPut(tag) { StringBuilder() }.append(parser.text)
                XmlPullParser.END_TAG -> {
                    if (parser.name == "item") {
                        inItem = false
                        val title = fields["title"]?.toString()?.let(::cleanTitle).orEmpty()
                        val published = fields["pubDate"]?.toString()?.let(::parsePubDate)
                        // Không rõ ngày thì bỏ, vì không nói được tin mới hay cũ.
                        if (title.isNotEmpty() && published != null) {
                            items.add(DrivingNewsItem(title, source, published, fields["link"]?.toString()?.trim().orEmpty()))
                        }
                    }
                    tag = ""
                }
            }
        }
    }

    private val FIELDS = setOf("title", "pubDate", "link")

    private fun cleanTitle(raw: String): String = raw.replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .replace(Regex("<[^>]*>"), "").replace(Regex("\\s+"), " ").trim()

    /** Các báo ghi giờ theo nhiều kiểu: "+0700", "GMT+7", hoặc ISO. */
    internal fun parsePubDate(raw: String): Long? {
        val text = raw.trim()
            .replace(Regex("(?:GMT|UTC)?\\s*([+-])(\\d)$"), " $10$200")
            .replace(Regex("\\s+"), " ")
        return runCatching { OffsetDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME) }
            .recoverCatching { OffsetDateTime.parse(text) }
            .getOrNull()?.toInstant()?.toEpochMilli()
    }

    internal fun encode(board: DrivingNewsBoard): String = JSONObject().put("checked", board.checkedAtMs)
        .put("items", JSONArray(board.items.map { JSONArray(listOf(it.title, it.source, it.publishedAtMs, it.link)) })).toString()

    internal fun decode(text: String): DrivingNewsBoard? = runCatching {
        val o = JSONObject(text)
        val items = o.getJSONArray("items")
        DrivingNewsBoard(
            (0 until items.length()).map { items.getJSONArray(it) }
                .map { DrivingNewsItem(it.getString(0), it.getString(1), it.getLong(2), it.getString(3)) },
            checkedAtMs = o.getLong("checked")
        )
    }.getOrNull()
}

data class DrivingWeatherReport(
    val temperature: Int,
    val feelsLike: Int,
    val summary: String,
    /** Khả năng mưa cao nhất trong 6 giờ tới, phần trăm. */
    val rainChance: Int,
    val windKmh: Int,
    val checkedAtMs: Long
) {
    val short: String get() = "$temperature° · $summary"
    val wet: Boolean get() = rainChance >= 50
}

/** Thời tiết quanh xe từ Open-Meteo. Tọa độ gửi đi được làm tròn còn khoảng 1 km. */
object DrivingWeather {
    private const val CHECK_EVERY_MS = 30 * 60_000L
    private const val TOO_OLD_MS = 3 * 3_600_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _report = MutableStateFlow<DrivingWeatherReport?>(null)
    val report: StateFlow<DrivingWeatherReport?> = _report.asStateFlow()
    private var lastLat = 0.0
    private var lastLon = 0.0
    @Volatile private var lastTryMs = 0L

    /** Bỏ qua khi chưa có GPS thật. Đi xa hơn chừng 20 km thì hỏi lại dù chưa tới giờ. */
    fun refresh(force: Boolean = false) {
        val now = System.currentTimeMillis()
        _report.value?.let { if (now - it.checkedAtMs > TOO_OLD_MS) _report.value = null }
        val nav = DrivingRouteEngine.state.value
        if (!nav.hasRealGpsFix) return
        val moved = abs(nav.currentLat - lastLat) > 0.2 || abs(nav.currentLon - lastLon) > 0.2
        val wait = if (_report.value == null || moved) 60_000L else CHECK_EVERY_MS
        if (!force && now - lastTryMs < wait) return
        lastTryMs = now
        lastLat = nav.currentLat
        lastLon = nav.currentLon
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m,apparent_temperature," +
                "weather_code,wind_speed_10m&hourly=precipitation_probability&forecast_hours=6&timezone=Asia%%2FHo_Chi_Minh",
            lastLat, lastLon
        )
        scope.launch { runCatching { parse(httpGet(url), now) }.getOrNull()?.let { _report.value = it } }
    }

    internal fun parse(json: String, nowMs: Long): DrivingWeatherReport? {
        val root = JSONObject(json)
        val current = root.optJSONObject("current") ?: return null
        val temperature = current.optDouble("temperature_2m").takeIf { !it.isNaN() } ?: return null
        val rain = root.optJSONObject("hourly")?.optJSONArray("precipitation_probability")
        return DrivingWeatherReport(
            temperature = temperature.roundToInt(),
            feelsLike = current.optDouble("apparent_temperature", temperature).roundToInt(),
            summary = describe(current.optInt("weather_code", -1)),
            rainChance = if (rain == null) 0 else (0 until rain.length()).maxOfOrNull { rain.optInt(it, 0) } ?: 0,
            windKmh = current.optDouble("wind_speed_10m", 0.0).roundToInt(),
            checkedAtMs = nowMs
        )
    }

    /** Mã thời tiết WMO. */
    internal fun describe(code: Int): String = when (code) {
        0 -> "Trời quang"
        1, 2 -> "Ít mây"
        3 -> "Nhiều mây"
        45, 48 -> "Sương mù"
        in 51..57 -> "Mưa phùn"
        61, 80 -> "Mưa nhỏ"
        63, 66, 81 -> "Mưa vừa"
        65, 67, 82 -> "Mưa to"
        in 71..77, 85, 86 -> "Tuyết"
        in 95..99 -> "Dông"
        else -> "Chưa rõ"
    }
}

/** Làm mới mọi dữ liệu trong ngày. Mỗi nguồn tự nhớ giờ kiểm tra gần nhất, nên gọi thường xuyên cũng không tốn mạng. */
object DrivingToday {
    fun refresh(context: Context, force: Boolean = false) {
        FuelPrices.refresh(context, force)
        DrivingNews.refresh(context, force)
        DrivingWeather.refresh(force)
    }
}

/** Vài giờ một lần khi có mạng, tải sẵn giá xăng và tin mới, để mở màn lái xe ra là có dữ liệu trong ngày. */
class DrivingRefreshJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            runCatching { FuelPrices.update(applicationContext) }
            runCatching { DrivingNews.update(applicationContext) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 41_002
        private const val PERIOD_MS = 6 * 3_600_000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, DrivingRefreshJobService::class.java))
                .setPeriodic(PERIOD_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build()
            runCatching { scheduler.schedule(job) }
        }
    }
}
