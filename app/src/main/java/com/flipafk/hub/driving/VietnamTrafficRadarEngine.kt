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

enum class TrafficHazardType(
    val label: String,
    val badgeCode: String,
    val voiceNoun: String,
    val alertRadiusMeters: Int,
    val priority: Int
) {
    SPEED_CAMERA("Camera phạt nguội", "CAM", "camera phạt nguội", 500, 10),
    TRAFFIC_LIGHT("Đèn xanh đèn đỏ", "ĐÈN", "đèn xanh đèn đỏ", 220, 9),
    NO_STOP_PARK("Biển Cấm dừng & đỗ xe", "P.130", "biển báo cấm dừng và đỗ xe", 160, 9),
    NO_PARKING("Biển Cấm đỗ xe", "P.131a", "biển báo cấm đỗ xe", 150, 7),
    NO_ENTRY("Biển Cấm đi ngược chiều", "P.102", "biển cấm đi ngược chiều", 170, 10),
    NO_LEFT_TURN("Biển Cấm rẽ trái", "P.123a", "biển cấm rẽ trái", 160, 8),
    NO_UTURN("Biển Cấm quay đầu xe", "P.124a", "biển cấm quay đầu xe", 150, 7),
    SCHOOL_ZONE("Khu vực trường học", "W.225", "biển khu vực trường học có trẻ em", 200, 8),
    STOP_SIGN("Biển Dừng lại STOP", "R.122", "biển báo dừng lại STOP", 160, 10),
    GIVE_WAY("Biển Nhường đường", "W.208", "biển giao nhau với đường ưu tiên", 150, 7),
    PEDESTRIAN_CROSSING("Người đi bộ sang đường", "W.224", "biển người đi bộ sang đường", 150, 7),
    RAILWAY_CROSSING("Giao nhau đường sắt", "W.210", "biển giao nhau với đường sắt", 260, 10),
    SPEED_BUMP("Đường có gờ giảm tốc", "W.221b", "biển đường có gờ giảm tốc", 130, 6),
    SHARP_TURN("Chỗ ngoặt nguy hiểm", "W.201", "biển chỗ ngoặt nguy hiểm", 180, 7),
    ROUNDABOUT("Vòng xuyến", "R.303", "vòng xuyến", 180, 6),
    SPEED_LIMIT_SIGN("Biển giới hạn tốc độ", "P.127", "biển giới hạn tốc độ", 220, 8),
    HOSPITAL_ZONE("Khu vực bệnh viện", "I.425", "khu vực bệnh viện, hạn chế bấm còi", 150, 5),
    FUEL_STATION("Trạm xăng dầu", "I.427", "trạm xăng dầu", 200, 3)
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
    val activeProximityAlert: TrafficHazardPoint? = null,
    val upcomingAlerts: List<TrafficHazardPoint> = emptyList(),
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

    /** Tạo câu cảnh báo Tiếng Việt tự nhiên với khoảng cách mét chính xác cho từng biển báo / đèn / camera. */
    fun buildProximityVoicePrompt(pt: TrafficHazardPoint, fallbackLimitKmh: Int = 50): String {
        val dist = pt.distanceMeters.coerceAtLeast(10)
        val rounded = when {
            dist <= 20 -> 15
            dist <= 35 -> 30
            dist <= 55 -> 50
            dist <= 85 -> ((dist + 5) / 10) * 10
            else -> ((dist + 10) / 20) * 20
        }
        val prefix = if (rounded <= 35) "Chú ý! Còn khoảng $rounded mét" else "Phía trước $rounded mét"
        return when (pt.type) {
            TrafficHazardType.TRAFFIC_LIGHT ->
                "$prefix tới đèn xanh đèn đỏ. Chú ý quan sát tín hiệu đèn."
            TrafficHazardType.NO_STOP_PARK ->
                "$prefix có biển báo cấm dừng và đỗ xe. Không được dừng hoặc đỗ tại khu vực này."
            TrafficHazardType.NO_PARKING ->
                "$prefix có biển báo cấm đỗ xe."
            TrafficHazardType.NO_ENTRY ->
                "$prefix có biển cấm đi ngược chiều. Tuyệt đối không đi vào."
            TrafficHazardType.NO_LEFT_TURN ->
                "$prefix có biển cấm rẽ trái."
            TrafficHazardType.NO_UTURN ->
                "$prefix có biển cấm quay đầu xe."
            TrafficHazardType.SPEED_CAMERA -> {
                val lim = pt.speedLimitKmh ?: fallbackLimitKmh
                "$prefix có camera phạt nguội. Tốc độ tối đa $lim ki lô mét trên giờ."
            }
            TrafficHazardType.SPEED_LIMIT_SIGN -> {
                val lim = pt.speedLimitKmh ?: fallbackLimitKmh
                "$prefix có biển giới hạn tốc độ $lim ki lô mét trên giờ."
            }
            TrafficHazardType.SCHOOL_ZONE ->
                "$prefix có biển khu vực trường học. Vui lòng giảm tốc độ và chú ý trẻ em qua đường."
            TrafficHazardType.PEDESTRIAN_CROSSING ->
                "$prefix có vạch người đi bộ sang đường. Chú ý nhường đường."
            TrafficHazardType.STOP_SIGN ->
                "$prefix có biển báo dừng lại STOP. Chuẩn bị dừng hẳn xe quan sát."
            TrafficHazardType.RAILWAY_CROSSING ->
                "$prefix giao cắt với đường sắt. Hãy giảm tốc và quan sát thanh chắn."
            TrafficHazardType.SPEED_BUMP ->
                "$prefix có gờ giảm tốc, hãy đi chậm lại."
            TrafficHazardType.SHARP_TURN ->
                "$prefix có chỗ ngoặt nguy hiểm, giảm tốc và không vượt xe."
            TrafficHazardType.ROUNDABOUT ->
                "$prefix tới vòng xuyến, chú ý nhường xe từ bên trái."
            TrafficHazardType.GIVE_WAY ->
                "$prefix có biển giao nhau với đường ưu tiên, chú ý nhường đường."
            TrafficHazardType.HOSPITAL_ZONE ->
                "$prefix qua khu vực bệnh viện, hạn chế bấm còi."
            TrafficHazardType.FUEL_STATION ->
                "$prefix bên đường có trạm xăng dầu."
        }
    }

    private fun isAheadOfVehicle(lat: Double, lon: Double, headingDeg: Float, pt: TrafficHazardPoint): Boolean {
        if (pt.distanceMeters < 8) return false
        val bearingToPt = bearingDegrees(lat, lon, pt.lat, pt.lon)
        val diff = kotlin.math.abs(((bearingToPt - headingDeg + 540f) % 360f) - 180f)
        return diff <= 82f
    }

    private fun selectActiveProximityAlert(upcoming: List<TrafficHazardPoint>): TrafficHazardPoint? {
        val inRange = upcoming.filter { it.distanceMeters in 8..it.type.alertRadiusMeters }
        if (inRange.isEmpty()) return null
        // Ưu tiên tuyệt đối các điểm sát dưới 45m (VD: 30m biển cấm dừng / đèn xanh đèn đỏ)
        val urgentNear = inRange.filter { it.distanceMeters <= 48 }
        if (urgentNear.isNotEmpty()) {
            return urgentNear.minWithOrNull(compareBy<TrafficHazardPoint> { it.distanceMeters }.thenByDescending { it.type.priority })
        }
        return inRange.minWithOrNull(compareBy<TrafficHazardPoint> { it.distanceMeters }.thenByDescending { it.type.priority })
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
        val ahead = measured.filter { isAheadOfVehicle(lat, lon, lastHeadingDeg, it) }
        val upcoming = ahead.filter { it.distanceMeters <= 650 }.take(6)
        val activeAlert = selectActiveProximityAlert(upcoming)
        val cams = ahead.filter { it.type == TrafficHazardType.SPEED_CAMERA }.ifEmpty { measured.filter { it.type == TrafficHazardType.SPEED_CAMERA } }
        val lights = ahead.filter { it.type == TrafficHazardType.TRAFFIC_LIGHT }.ifEmpty { measured.filter { it.type == TrafficHazardType.TRAFFIC_LIGHT } }
        val schools = ahead.filter { it.type == TrafficHazardType.SCHOOL_ZONE }.ifEmpty { measured.filter { it.type == TrafficHazardType.SCHOOL_ZONE } }
        val signs = ahead.filter {
            it.type != TrafficHazardType.SPEED_CAMERA && it.type != TrafficHazardType.TRAFFIC_LIGHT
        }.ifEmpty {
            measured.filter { it.type != TrafficHazardType.SPEED_CAMERA && it.type != TrafficHazardType.TRAFFIC_LIGHT }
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
            activeProximityAlert = activeAlert,
            upcomingAlerts = upcoming,
            camerasInAreaCount = measured.count { it.type == TrafficHazardType.SPEED_CAMERA },
            lightsInAreaCount = measured.count { it.type == TrafficHazardType.TRAFFIC_LIGHT },
            signsInAreaCount = measured.count { it.type != TrafficHazardType.SPEED_CAMERA && it.type != TrafficHazardType.TRAFFIC_LIGHT },
            nearbyPoints = measured.take(24),
            sourceLabel = "Mô phỏng lộ trình & Radar 3D trực tiếp"
        )
    }

    private fun recomputeDistances(lat: Double, lon: Double) {
        val merged = (cachedOsmHazards + VIETNAM_CORE_CAMERAS)
            .distinctBy { "${it.type.name}_${(it.lat * 1000).roundToInt()}_${(it.lon * 1000).roundToInt()}" }
            .map { pt -> pt.copy(distanceMeters = haversineMeters(lat, lon, pt.lat, pt.lon).roundToInt()) }
            .filter { it.distanceMeters <= 4000 }
            .sortedBy { it.distanceMeters }

        val forwardPool = if (lastHeadingDeg != 0f) {
            merged.filter { isAheadOfVehicle(lat, lon, lastHeadingDeg, it) }
        } else {
            merged
        }
        val upcoming = forwardPool.filter { it.distanceMeters <= 600 }
            .ifEmpty { merged.filter { it.distanceMeters in 6..260 } }
            .take(6)
        val activeAlert = selectActiveProximityAlert(upcoming)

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
            activeProximityAlert = activeAlert,
            upcomingAlerts = upcoming,
            camerasInAreaCount = cams.size,
            lightsInAreaCount = lights.size,
            signsInAreaCount = signs.size,
            nearbyPoints = merged.take(24),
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
              node(around:600,$lat,$lon)["traffic_calming"~"^(bump|hump|table|rumble_strip)$"];
              node(around:700,$lat,$lon)["amenity"~"^(school|hospital|fuel)$"];
              way(around:110,$lat,$lon)["highway"]["name"];
              way(around:140,$lat,$lon)["maxspeed"];
            );
            out body 130;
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
                    setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.0.9")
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
                val trafficSignLower = trafficSign.lowercase()
                val calming = tags.optString("traffic_calming", "")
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
                                name = labelName.ifBlank { "Đèn xanh đèn đỏ — Nút giao phía trước" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("130") || trafficSignLower.contains("no_stopping") || trafficSignLower.contains("no_standing") -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p130_$idStr",
                                type = TrafficHazardType.NO_STOP_PARK,
                                name = labelName.ifBlank { "Biển báo Cấm dừng và đỗ xe (P.130)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("131") || trafficSignLower.contains("no_parking") -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p131_$idStr",
                                type = TrafficHazardType.NO_PARKING,
                                name = labelName.ifBlank { "Biển báo Cấm đỗ xe (P.131a)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("102") || trafficSignLower.contains("no_entry") -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p102_$idStr",
                                type = TrafficHazardType.NO_ENTRY,
                                name = labelName.ifBlank { "Biển Cấm đi ngược chiều (P.102)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("123a") || trafficSignLower.contains("no_left_turn") -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p123a_$idStr",
                                type = TrafficHazardType.NO_LEFT_TURN,
                                name = labelName.ifBlank { "Biển Cấm rẽ trái (P.123a)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("124") || trafficSignLower.contains("no_u_turn") -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p124_$idStr",
                                type = TrafficHazardType.NO_UTURN,
                                name = labelName.ifBlank { "Biển Cấm quay đầu xe (P.124a)" },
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
                    calming.isNotBlank() -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "bump_$idStr",
                                type = TrafficHazardType.SPEED_BUMP,
                                name = labelName.ifBlank { "Biển đường có gờ giảm tốc (W.221b)" },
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
                    amenity == "hospital" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "hosp_$idStr",
                                type = TrafficHazardType.HOSPITAL_ZONE,
                                name = labelName.ifBlank { "Khu vực bệnh viện (I.425)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    amenity == "fuel" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "fuel_$idStr",
                                type = TrafficHazardType.FUEL_STATION,
                                name = labelName.ifBlank { "Trạm xăng dầu (I.427)" },
                                lat = nLat,
                                lon = nLon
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
