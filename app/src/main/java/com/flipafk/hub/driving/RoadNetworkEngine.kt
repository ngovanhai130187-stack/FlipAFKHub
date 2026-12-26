package com.flipafk.hub.driving

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Tải hình dạng đường, giao lộ và nhà quanh xe từ OpenStreetMap, chỉ tải lại khi xe đã đi xa. */
object RoadNetworkEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _map = MutableStateFlow<RoadMap?>(null)
    val map: StateFlow<RoadMap?> = _map.asStateFlow()

    @Volatile private var fetching = false
    @Volatile private var retryAtMs = 0L

    fun update(lat: Double, lon: Double, onLoaded: () -> Unit) {
        val current = _map.value
        val moved = current?.let { VietnamTrafficRadarEngine.haversineMeters(it.originLat, it.originLon, lat, lon) } ?: Double.MAX_VALUE
        // Ra khỏi vùng đã tải thì bỏ bản đồ cũ, để không vẽ đường ở nơi khác.
        if (current != null && moved > RADIUS_METERS) _map.value = null
        if (moved < REFETCH_METERS || fetching || System.currentTimeMillis() < retryAtMs) return
        fetching = true
        scope.launch {
            val loaded = fetch(lat, lon)
            if (loaded != null) _map.value = loaded else retryAtMs = System.currentTimeMillis() + RETRY_MS
            fetching = false
            if (loaded != null) onLoaded()
        }
    }

    private fun fetch(lat: Double, lon: Double): RoadMap? {
        val query = """
            [out:json][timeout:15];
            way(around:$RADIUS_METERS,$lat,$lon)["highway"~"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street)(_link)?$"];
            out body geom qt 600;
            way(around:$ALLEY_RADIUS_METERS,$lat,$lon)["highway"="service"]["service"!~"parking_aisle|driveway|drive-through"];
            out body geom qt 250;
            node(around:$RADIUS_METERS,$lat,$lon)["highway"="traffic_signals"];
            out body qt 100;
            way(around:$BUILDING_RADIUS_METERS,$lat,$lon)["building"];
            out tags geom qt 250;
        """.trimIndent()
        val body = ("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()
        return ENDPOINTS.firstNotNullOfOrNull { endpoint ->
            runCatching {
                val conn = URL(endpoint).openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.connectTimeout = 6_500
                    conn.readTimeout = 16_000
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    conn.setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.1")
                    conn.outputStream.use { it.write(body) }
                    if (conn.responseCode != 200) null
                    else RoadMap.parse(conn.inputStream.bufferedReader().use { it.readText() }, lat, lon)
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
    }

    private const val RADIUS_METERS = 650
    private const val ALLEY_RADIUS_METERS = 420
    private const val BUILDING_RADIUS_METERS = 380
    private const val REFETCH_METERS = 260.0
    private const val RETRY_MS = 20_000L
    private val ENDPOINTS = listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter")
}
