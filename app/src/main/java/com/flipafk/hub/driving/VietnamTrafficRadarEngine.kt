package com.flipafk.hub.driving

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class TrafficHazardType(val label: String, val badgeCode: String) {
    SPEED_CAMERA("Camera phạt nguội", "CAM"),
    TRAFFIC_LIGHT("Đèn tín hiệu giao thông", "ĐÈN"),
    SCHOOL_ZONE("Khu vực trường học", "W.225"),
    STOP_SIGN("Biển báo dừng lại STOP", "STOP"),
    GIVE_WAY("Biển nhường đường", "W.208"),
    PEDESTRIAN_CROSSING("Biển người đi bộ sang đường", "W.224"),
    RAILWAY_CROSSING("Giao nhau với đường sắt", "W.210"),
    SPEED_LIMIT_SIGN("Biển giới hạn tốc độ", "P.127")
}

data class TrafficHazardPoint(
    val id: String,
    val type: TrafficHazardType,
    val name: String,
    val lat: Double,
    val lon: Double,
    val speedLimitKmh: Int? = null,
    val distanceMeters: Int = 0
)

data class TrafficRadarSnapshot(
    val isScanning: Boolean = false,
    val hasGpsFix: Boolean = false,
    val currentLat: Double = 0.0,
    val currentLon: Double = 0.0,
    val headingDegrees: Float = 0f,
    val detectedRoadName: String = "",
    val detectedRoadMaxSpeedKmh: Int? = null,
    val nearestCamera: TrafficHazardPoint? = null,
    val nearestTrafficLight: TrafficHazardPoint? = null,
    val nearestSchool: TrafficHazardPoint? = null,
    val nearestRoadSign: TrafficHazardPoint? = null,
    val camerasInAreaCount: Int = 0,
    val lightsInAreaCount: Int = 0,
    val signsInAreaCount: Int = 0,
    val nearbyPoints: List<TrafficHazardPoint> = emptyList(),
    val sourceLabel: String = "Sẵn sàng quét GPS & OpenStreetMap VN"
)

/**
 * Động cơ Radar Giao Thông Việt Nam thời gian thực (V1.0.8):
 * - Truy vấn trực tiếp dữ liệu mở OpenStreetMap (Overpass API) quanh toạ độ GPS hiện tại:
 *   • Camera phạt nguội / bắn tốc độ (`highway=speed_camera`, `enforcement=maxspeed/traffic_signals`)
 *   • Nút giao đèn tín hiệu giao thông / đèn đỏ (`highway=traffic_signals`)
 *   • Biển báo thực tế trên đường (`highway=stop`, `highway=give_way`, `highway=crossing`, `railway=level_crossing`, `traffic_sign`)
 *   • Khu vực trường học (`amenity=school`)
 *   • Tên đường & giới hạn tốc độ thực tế (`way[name]`, `way[maxspeed]`)
 * - Kết hợp cơ sở dữ liệu offline các điểm camera phạt nguội trọng điểm trên các tuyến Quốc lộ / Cao tốc / Đô thị VN!
 * - Chạy hoàn toàn trên IO thread với bộ đệm khoảng cách 480m / 45s -> siêu mượt, 0% giật lag hay nóng máy.
 */
object VietnamTrafficRadarEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(TrafficRadarSnapshot())
    val state: StateFlow<TrafficRadarSnapshot> = _state.asStateFlow()

    @Volatile private var lastFetchLat = 0.0
    @Volatile private var lastFetchLon = 0.0
    @Volatile private var lastFetchMs = 0L
    @Volatile private var fetchInFlight = false
    @Volatile private var cachedOsmHazards: List<TrafficHazardPoint> = emptyList()
    @Volatile private var cachedRoadName: String = ""
    @Volatile private var cachedRoadMaxSpeed: Int? = null
    @Volatile private var cachedSourceLabel: String = "Cơ sở dữ liệu VN"
    @Volatile private var lastHeadingDeg: Float = 0f

    // Điểm Camera phạt nguội trọng điểm trên toàn quốc (dự phòng khi đi cao tốc / mất sóng 4G)
    private val VIETNAM_CORE_CAMERAS: List<TrafficHazardPoint> = listOf(
        TrafficHazardPoint("vn_hn_1", TrafficHazardType.SPEED_CAMERA, "Camera Võ Chí Công – Cầu Nhật Tân", 21.0808, 105.8124, 80),
        TrafficHazardPoint("vn_hn_2", TrafficHazardType.SPEED_CAMERA, "Camera Đại lộ Thăng Long", 21.0056, 105.7478, 100),
        TrafficHazardPoint("vn_hn_3", TrafficHazardType.SPEED_CAMERA, "Camera Pháp Vân – Cầu Giẽ", 20.9412, 105.8615, 100),
        TrafficHazardPoint("vn_hn_4", TrafficHazardType.SPEED_CAMERA, "Camera Vành đai 3 trên cao (Khuất Duy Tiến)", 20.9948, 105.7995, 80),
        TrafficHazardPoint("vn_hn_5", TrafficHazardType.SPEED_CAMERA, "Camera Ngã tư Sở – Tây Sơn", 21.0036, 105.8206, 50),
        TrafficHazardPoint("vn_hn_6", TrafficHazardType.SPEED_CAMERA, "Camera Cao tốc Hà Nội – Hải Phòng", 20.9775, 105.9720, 120),
        TrafficHazardPoint("vn_hn_7", TrafficHazardType.SPEED_CAMERA, "Camera Cao tốc Nội Bài – Lào Cai", 21.2290, 105.7850, 100),
        TrafficHazardPoint("vn_hcm_1", TrafficHazardType.SPEED_CAMERA, "Camera Mai Chí Thọ – Hầm Thủ Thiêm", 10.7749, 106.7219, 60),
        TrafficHazardPoint("vn_hcm_2", TrafficHazardType.SPEED_CAMERA, "Camera Xa lộ Hà Nội – Thủ Đức", 10.8342, 106.7685, 80),
        TrafficHazardPoint("vn_hcm_3", TrafficHazardType.SPEED_CAMERA, "Camera Phạm Văn Đồng – Gò Vấp", 10.8229, 106.7042, 60),
        TrafficHazardPoint("vn_hcm_4", TrafficHazardType.SPEED_CAMERA, "Camera Cao tốc TP.HCM – Long Thành", 10.7931, 106.8415, 120),
        TrafficHazardPoint("vn_hcm_5", TrafficHazardType.SPEED_CAMERA, "Camera Võ Văn Kiệt – Quận 1", 10.7595, 106.6968, 60),
        TrafficHazardPoint("vn_hcm_6", TrafficHazardType.SPEED_CAMERA, "Camera Quốc lộ 13 – Bình Dương", 10.9465, 106.6924, 60),
        TrafficHazardPoint("vn_hcm_7", TrafficHazardType.SPEED_CAMERA, "Camera Quốc lộ 51 – Đồng Nai", 10.8482, 106.9565, 80),
        TrafficHazardPoint("vn_dn_1", TrafficHazardType.SPEED_CAMERA, "Camera Cầu Rồng – Ngô Quyền (Đà Nẵng)", 16.0611, 108.2345, 60),
        TrafficHazardPoint("vn_dn_2", TrafficHazardType.SPEED_CAMERA, "Camera Nguyễn Văn Linh – Đà Nẵng", 16.0604, 108.2152, 50),
        TrafficHazardPoint("vn_ct_1", TrafficHazardType.SPEED_CAMERA, "Camera Cầu Cần Thơ – QL1A", 10.0329, 105.8104, 80)
    )

    fun updateLocation(
        lat: Double,
        lon: Double,
        bearingDegrees: Float? = null,
        forceRefresh: Boolean = false
    ) {
        if (lat == 0.0 && lon == 0.0) return
        if (bearingDegrees != null && bearingDegrees.isFinite()) {
            lastHeadingDeg = ((bearingDegrees % 360f) + 360f) % 360f
        }
        recomputeDistances(lat, lon)

        val now = System.currentTimeMillis()
        val movedMeters = if (lastFetchMs == 0L) 9999.0 else haversineMeters(lastFetchLat, lastFetchLon, lat, lon)
        val shouldFetch = forceRefresh || lastFetchMs == 0L || movedMeters >= 480.0 || (now - lastFetchMs) >= 45_000L

        if (shouldFetch && !fetchInFlight) {
            fetchInFlight = true
            lastFetchLat = lat
            lastFetchLon = lon
            lastFetchMs = now
            _state.value = _state.value.copy(isScanning = true)
            scope.launch {
                try {
                    fetchOverpassData(lat, lon)
                } finally {
                    fetchInFlight = false
                    recomputeDistances(lat, lon)
                }
            }
        }
    }

    /** Cho phép chế độ chạy thử lộ trình chèn nhanh các biển báo & đèn giao thông mô phỏng trên bản đồ! */
    fun injectSimulatedSnapshot(
        lat: Double,
        lon: Double,
        headingDeg: Float,
        roadName: String,
        roadMaxSpeed: Int?,
        simulatedHazards: List<TrafficHazardPoint>
    ) {
        lastHeadingDeg = ((headingDeg % 360f) + 360f) % 360f
        cachedRoadName = roadName
        if (roadMaxSpeed != null) cachedRoadMaxSpeed = roadMaxSpeed
        val measured = simulatedHazards
            .map { pt -> pt.copy(distanceMeters = haversineMeters(lat, lon, pt.lat, pt.lon).roundToInt()) }
            .sortedBy { it.distanceMeters }
        val cams = measured.filter { it.type == TrafficHazardType.SPEED_CAMERA }
        val lights = measured.filter { it.type == TrafficHazardType.TRAFFIC_LIGHT }
        val schools = measured.filter { it.type == TrafficHazardType.SCHOOL_ZONE }
        val signs = measured.filter {
            it.type != TrafficHazardType.SPEED_CAMERA && it.type != TrafficHazardType.TRAFFIC_LIGHT
        }
        _state.value = TrafficRadarSnapshot(
            isScanning = false,
            hasGpsFix = true,
            currentLat = lat,
            currentLon = lon,
            headingDegrees = lastHeadingDeg,
            detectedRoadName = roadName,
            detectedRoadMaxSpeedKmh = roadMaxSpeed,
            nearestCamera = cams.firstOrNull(),
            nearestTrafficLight = lights.firstOrNull(),
            nearestSchool = schools.firstOrNull(),
            nearestRoadSign = signs.firstOrNull(),
            camerasInAreaCount = cams.size,
            lightsInAreaCount = lights.size,
            signsInAreaCount = signs.size,
            nearbyPoints = measured.take(18),
            sourceLabel = "Mô phỏng lộ trình trực tiếp"
        )
    }

    private fun recomputeDistances(lat: Double, lon: Double) {
        val merged = (cachedOsmHazards + VIETNAM_CORE_CAMERAS)
            .distinctBy { "${it.type.name}_${(it.lat * 1000).roundToInt()}_${(it.lon * 1000).roundToInt()}" }
            .map { pt -> pt.copy(distanceMeters = haversineMeters(lat, lon, pt.lat, pt.lon).roundToInt()) }
            .filter { it.distanceMeters <= 4000 }
            .sortedBy { it.distanceMeters }

        val cams = merged.filter { it.type == TrafficHazardType.SPEED_CAMERA }
        val lights = merged.filter { it.type == TrafficHazardType.TRAFFIC_LIGHT }
        val schools = merged.filter { it.type == TrafficHazardType.SCHOOL_ZONE }
        val signs = merged.filter {
            it.type != TrafficHazardType.SPEED_CAMERA && it.type != TrafficHazardType.TRAFFIC_LIGHT
        }

        _state.value = TrafficRadarSnapshot(
            isScanning = fetchInFlight,
            hasGpsFix = true,
            currentLat = lat,
            currentLon = lon,
            headingDegrees = lastHeadingDeg,
            detectedRoadName = cachedRoadName,
            detectedRoadMaxSpeedKmh = cachedRoadMaxSpeed,
            nearestCamera = cams.firstOrNull(),
            nearestTrafficLight = lights.firstOrNull(),
            nearestSchool = schools.firstOrNull(),
            nearestRoadSign = signs.firstOrNull(),
            camerasInAreaCount = cams.size,
            lightsInAreaCount = lights.size,
            signsInAreaCount = signs.size,
            nearbyPoints = merged.take(18),
            sourceLabel = cachedSourceLabel
        )
    }

    private fun fetchOverpassData(lat: Double, lon: Double) {
        val query = """
            [out:json][timeout:10];
            (
              node(around:2000,$lat,$lon)["highway"="speed_camera"];
              node(around:2000,$lat,$lon)["enforcement"];
              node(around:1200,$lat,$lon)["highway"="traffic_signals"];
              node(around:700,$lat,$lon)["highway"~"^(stop|give_way|crossing)$"];
              node(around:900,$lat,$lon)["railway"="level_crossing"];
              node(around:900,$lat,$lon)["traffic_sign"];
              node(around:700,$lat,$lon)["amenity"="school"];
              way(around:110,$lat,$lon)["highway"]["name"];
              way(around:140,$lat,$lon)["maxspeed"];
            );
            out body 110;
        """.trimIndent()

        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )
        val encoded = "data=" + URLEncoder.encode(query, "UTF-8")

        for (endpoint in endpoints) {
            val parsed = runCatching {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 6500
                    readTimeout = 8000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.0.8")
                }
                conn.outputStream.use { it.write(encoded.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode != 200) {
                    conn.disconnect()
                    return@runCatching null
                }
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                parseOverpassJson(text)
            }.getOrNull()

            if (parsed != null) {
                cachedOsmHazards = parsed.hazards
                if (parsed.roadName.isNotBlank()) cachedRoadName = parsed.roadName
                if (parsed.maxSpeedKmh != null) cachedRoadMaxSpeed = parsed.maxSpeedKmh
                cachedSourceLabel = "OSM trực tiếp (${parsed.hazards.size} điểm)"
                return
            }
        }
        cachedSourceLabel = "Cơ sở dữ liệu VN (Offline)"
    }

    private data class ParsedOverpass(
        val hazards: List<TrafficHazardPoint>,
        val roadName: String,
        val maxSpeedKmh: Int?
    )

    private fun parseOverpassJson(raw: String): ParsedOverpass {
        val root = JSONObject(raw)
        val elements = root.optJSONArray("elements") ?: return ParsedOverpass(emptyList(), "", null)
        val hazards = mutableListOf<TrafficHazardPoint>()
        var roadName = ""
        var maxSpeed: Int? = null

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val elType = el.optString("type")
            val tags = el.optJSONObject("tags") ?: continue

            if (elType == "way") {
                val msRaw = tags.optString("maxspeed", "")
                val parsedMs = Regex("(\\d{2,3})").find(msRaw)?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (parsedMs != null && parsedMs in 20..120 && maxSpeed == null) {
                    maxSpeed = parsedMs
                }
                val rn = tags.optString("name", "").ifBlank { tags.optString("ref", "") }
                if (rn.isNotBlank() && roadName.isBlank()) {
                    roadName = rn
                }
            } else if (elType == "node") {
                val nLat = el.optDouble("lat", Double.NaN)
                val nLon = el.optDouble("lon", Double.NaN)
                if (nLat.isNaN() || nLon.isNaN()) continue
                val hw = tags.optString("highway", "")
                val enf = tags.optString("enforcement", "")
                val amenity = tags.optString("amenity", "")
                val railway = tags.optString("railway", "")
                val trafficSign = tags.optString("traffic_sign", "")
                val labelName = tags.optString("name", "")
                val nodeMaxSpeed = Regex("(\\d{2,3})").find(
                    tags.optString("maxspeed", "").ifBlank { trafficSign }
                )?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 20..120 }
                val idStr = el.optLong("id", i.toLong()).toString()

                when {
                    hw == "speed_camera" || enf.isNotBlank() -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "cam_$idStr",
                                type = TrafficHazardType.SPEED_CAMERA,
                                name = labelName.ifBlank {
                                    if (enf.contains("traffic_signals", true)) "Camera phạt nguội đèn đỏ"
                                    else "Camera bắn tốc độ / phạt nguội"
                                },
                                lat = nLat,
                                lon = nLon,
                                speedLimitKmh = nodeMaxSpeed
                            )
                        )
                    }
                    hw == "traffic_signals" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "sig_$idStr",
                                type = TrafficHazardType.TRAFFIC_LIGHT,
                                name = labelName.ifBlank { "Giao lộ đèn tín hiệu giao thông" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    railway == "level_crossing" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "rail_$idStr",
                                type = TrafficHazardType.RAILWAY_CROSSING,
                                name = labelName.ifBlank { "Giao cắt đường sắt (W.210)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    hw == "stop" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "stop_$idStr",
                                type = TrafficHazardType.STOP_SIGN,
                                name = labelName.ifBlank { "Biển báo dừng lại STOP (R.122)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    hw == "give_way" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "gw_$idStr",
                                type = TrafficHazardType.GIVE_WAY,
                                name = labelName.ifBlank { "Biển nhường đường (W.208)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    hw == "crossing" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "cross_$idStr",
                                type = TrafficHazardType.PEDESTRIAN_CROSSING,
                                name = labelName.ifBlank { "Người đi bộ sang đường (W.224)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSign.isNotBlank() && nodeMaxSpeed != null -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "spd_$idStr",
                                type = TrafficHazardType.SPEED_LIMIT_SIGN,
                                name = "Biển giới hạn tốc độ $nodeMaxSpeed km/h (P.127)",
                                lat = nLat,
                                lon = nLon,
                                speedLimitKmh = nodeMaxSpeed
                            )
                        )
                    }
                    amenity == "school" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "sch_$idStr",
                                type = TrafficHazardType.SCHOOL_ZONE,
                                name = labelName.ifBlank { "Khu vực trường học (W.225)" },
                                lat = nLat,
                                lon = nLon,
                                speedLimitKmh = 40
                            )
                        )
                    }
                }
            }
        }
        return ParsedOverpass(hazards, roadName, maxSpeed)
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x)).toFloat()
        return ((deg % 360f) + 360f) % 360f
    }
}
