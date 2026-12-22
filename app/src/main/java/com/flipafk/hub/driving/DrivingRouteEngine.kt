package com.flipafk.hub.driving

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

data class RouteLatLng(
    val lat: Double,
    val lon: Double
)

enum class DrivingManeuverType(val arrowSymbol: String, val viAction: String) {
    DEPART("↑", "Khởi hành"),
    STRAIGHT("↑", "Đi thẳng"),
    SLIGHT_LEFT("↖", "Chếch sang trái"),
    TURN_LEFT("↰", "Rẽ trái"),
    SHARP_LEFT("↶", "Rẽ ngoặt sang trái"),
    SLIGHT_RIGHT("↗", "Chếch sang phải"),
    TURN_RIGHT("↱", "Rẽ phải"),
    SHARP_RIGHT("↷", "Rẽ ngoặt sang phải"),
    ROUNDABOUT("⟳", "Vào vòng xuyến"),
    UTURN("↺", "Quay đầu xe"),
    ARRIVE("🏁", "Đến điểm đến")
}

data class DrivingRouteStep(
    val index: Int,
    val maneuver: DrivingManeuverType,
    val roadName: String,
    val distanceMeters: Int,
    val maneuverLat: Double,
    val maneuverLon: Double,
    val exitNumber: Int? = null
) {
    fun buildVietnameseInstruction(distMetersOverride: Int? = null): String {
        val d = (distMetersOverride ?: distanceMeters).coerceAtLeast(0)
        val distPrefix = when {
            maneuver == DrivingManeuverType.ARRIVE && d <= 40 -> "Bạn đã đến nơi"
            d <= 35 -> ""
            d < 1000 -> "Sau ${((d + 5) / 10) * 10} mét, "
            else -> "Sau ${"%.1f".format(d / 1000.0)} ki lô mét, "
        }
        val actionText = when (maneuver) {
            DrivingManeuverType.ROUNDABOUT -> if (exitNumber != null && exitNumber > 0) {
                "vào vòng xuyến và đi ra ở lối thứ $exitNumber"
            } else {
                "vào vòng xuyến"
            }
            DrivingManeuverType.ARRIVE -> if (d <= 40) "" else "sắp đến điểm đến"
            else -> maneuver.viAction.lowercase()
        }
        val roadSuffix = when {
            roadName.isBlank() -> ""
            maneuver == DrivingManeuverType.STRAIGHT || maneuver == DrivingManeuverType.DEPART ->
                " theo đường $roadName"
            maneuver == DrivingManeuverType.ARRIVE ->
                if (d <= 40) " tại $roadName" else " trên đường $roadName"
            else -> " vào đường $roadName"
        }
        return if (maneuver == DrivingManeuverType.ARRIVE && d <= 40) {
            "$distPrefix$roadSuffix."
        } else {
            val raw = "$distPrefix$actionText$roadSuffix."
            raw.replaceFirstChar { it.uppercaseChar() }
        }
    }

    fun shortHeadline(): String {
        val action = when (maneuver) {
            DrivingManeuverType.ROUNDABOUT -> if (exitNumber != null && exitNumber > 0) "Vòng xuyến lối $exitNumber" else "Vào vòng xuyến"
            else -> maneuver.viAction
        }
        return if (roadName.isNotBlank()) "$action · $roadName" else action
    }
}

enum class DrivingMapStyle(val id: String, val label: String) {
    GOOGLE_ROAD("g_road", "Đường phố"),
    GOOGLE_HYBRID("g_hybrid", "Vệ tinh"),
    DARK_NAV("dark", "Ban đêm")
}

data class DrivingNavigationSnapshot(
    val isCalculatingRoute: Boolean = false,
    val isRouteActive: Boolean = false,
    val isDemoSimulating: Boolean = false,
    val destinationLabel: String = "",
    val destinationLat: Double = 0.0,
    val destinationLon: Double = 0.0,
    val currentLat: Double = 21.0285,
    val currentLon: Double = 105.8542,
    val currentHeadingDeg: Float = 0f,
    val simulatedSpeedKmh: Int = 0,
    val currentStreetName: String = "",
    val totalDistanceMeters: Int = 0,
    val remainingDistanceMeters: Int = 0,
    val remainingDurationSec: Int = 0,
    val tripDrivenMeters: Double = 0.0,
    val tripMaxSpeedKmh: Int = 0,
    val routePolyline: List<RouteLatLng> = emptyList(),
    val steps: List<DrivingRouteStep> = emptyList(),
    val currentStepIndex: Int = 0,
    val distanceToNextManeuverMeters: Int = 0,
    val nextStep: DrivingRouteStep? = null,
    val followingStep: DrivingRouteStep? = null,
    val latestVoiceCue: String = "",
    val voiceCueSeq: Long = 0L,
    val statusText: String = "Nhập điểm đến để dẫn đường giọng nói theo lộ trình"
)

/**
 * Động cơ Dẫn đường Lộ trình & Bản đồ Trực tiếp (Pixdesk V1.0.8):
 * - Tìm địa chỉ (Nominatim) & tính lộ trình lái xe thực tế từng khúc cua (OSRM public API, không cần API key).
 * - Theo dõi vị trí GPS theo thời gian thực trên lộ trình, tính khoảng cách tới ngã rẽ tiếp theo,
 *   và phát giọng đọc Tiếng Việt chuẩn xác: rẽ trái, rẽ phải, đi thẳng, vòng xuyến, quay đầu, tên đường, biển báo, đèn giao thông!
 * - Tích hợp bộ nhớ đệm ô bản đồ trực tiếp (`DrivingMapTileCache`) hiển thị ngay trên Map (sáng/tối) + chế độ Chạy thử lộ trình trực quan!
 */
object DrivingRouteEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(DrivingNavigationSnapshot())
    val state: StateFlow<DrivingNavigationSnapshot> = _state.asStateFlow()

    private var simJob: Job? = null
    @Volatile private var lastAnnouncedStepStage: String = ""
    @Volatile private var lastAnnouncedStreet: String = ""
    @Volatile private var lastStreetAnnounceMs: Long = 0L
    @Volatile private var lastAutoRerouteMs: Long = 0L

    fun updateLiveGps(lat: Double, lon: Double, bearingDeg: Float?, speedKmh: Int) {
        if (lat == 0.0 && lon == 0.0) return
        val cur = _state.value
        if (cur.isDemoSimulating) return

        val stepDist = if (cur.currentLat != 0.0) {
            VietnamTrafficRadarEngine.haversineMeters(cur.currentLat, cur.currentLon, lat, lon)
        } else 0.0
        val addedTripM = if (stepDist in 2.0..180.0) stepDist else 0.0
        val nextMaxSpd = maxOf(cur.tripMaxSpeedKmh, speedKmh)

        val computedHeading = when {
            bearingDeg != null && bearingDeg.isFinite() && speedKmh >= 4 -> ((bearingDeg % 360f) + 360f) % 360f
            stepDist > 4.0 -> VietnamTrafficRadarEngine.bearingDegrees(cur.currentLat, cur.currentLon, lat, lon)
            else -> cur.currentHeadingDeg
        }

        val radarRoad = VietnamTrafficRadarEngine.state.value.detectedRoadName
        val nextStreet = radarRoad.ifBlank { cur.currentStreetName }

        if (!cur.isRouteActive || cur.steps.isEmpty()) {
            var cueText = cur.latestVoiceCue
            var cueSeq = cur.voiceCueSeq
            val now = System.currentTimeMillis()
            if (nextStreet.isNotBlank() && nextStreet != lastAnnouncedStreet && now - lastStreetAnnounceMs > 22_000L) {
                lastAnnouncedStreet = nextStreet
                lastStreetAnnounceMs = now
                cueText = "Đang di chuyển trên đường $nextStreet."
                cueSeq += 1
            }
            _state.update {
                it.copy(
                    currentLat = lat,
                    currentLon = lon,
                    currentHeadingDeg = computedHeading,
                    currentStreetName = nextStreet,
                    tripDrivenMeters = it.tripDrivenMeters + addedTripM,
                    tripMaxSpeedKmh = nextMaxSpd,
                    latestVoiceCue = cueText,
                    voiceCueSeq = cueSeq
                )
            }
            return
        }

        // Tự động tính lại lộ trình giống Google Maps nếu xe đi lệch tuyến > 75 mét!
        val now = System.currentTimeMillis()
        if (!cur.isCalculatingRoute &&
            cur.destinationLat != 0.0 &&
            cur.routePolyline.size >= 2 &&
            (now - lastAutoRerouteMs) > 18_000L
        ) {
            val minOffRoute = cur.routePolyline.minOf {
                VietnamTrafficRadarEngine.haversineMeters(lat, lon, it.lat, it.lon)
            }
            if (minOffRoute > 75.0) {
                lastAutoRerouteMs = now
                triggerAutoReroute(lat, lon, cur.destinationLat, cur.destinationLon, cur.destinationLabel)
            }
        }

        advanceProgressAlongRoute(lat, lon, computedHeading, nextStreet, addedTripMeters = addedTripM, maxSpeedSample = nextMaxSpd)
    }

    private fun triggerAutoReroute(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        destLabel: String
    ) {
        _state.update {
            it.copy(
                isCalculatingRoute = true,
                latestVoiceCue = "Bạn đã đi lệch lộ trình, đang tính lại đường đi mới.",
                voiceCueSeq = it.voiceCueSeq + 1L,
                statusText = "Đang tự động tính lại lộ trình..."
            )
        }
        scope.launch {
            val route = fetchOsrmRoute(originLat, originLon, destLat, destLon, destLabel)
            if (route != null) {
                lastAnnouncedStepStage = ""
                val firstStep = route.steps.getOrNull(1) ?: route.steps.firstOrNull()
                _state.value = route.copy(
                    currentLat = originLat,
                    currentLon = originLon,
                    tripDrivenMeters = _state.value.tripDrivenMeters,
                    tripMaxSpeedKmh = _state.value.tripMaxSpeedKmh,
                    latestVoiceCue = firstStep?.buildVietnameseInstruction(firstStep.distanceMeters)
                        ?: "Đã cập nhật lộ trình mới.",
                    voiceCueSeq = _state.value.voiceCueSeq + 1L
                )
            } else {
                _state.update { it.copy(isCalculatingRoute = false) }
            }
        }
    }

    fun requestRouteToQuery(
        originLat: Double,
        originLon: Double,
        destinationQuery: String
    ) {
        val trimmed = destinationQuery.trim()
        if (trimmed.isBlank()) return
        stopDemoSimulation()

        val startLat = if (originLat == 0.0 && originLon == 0.0) _state.value.currentLat else originLat
        val startLon = if (originLat == 0.0 && originLon == 0.0) _state.value.currentLon else originLon

        _state.update {
            it.copy(
                isCalculatingRoute = true,
                destinationLabel = trimmed,
                statusText = "Đang tìm tuyến đường tới \"$trimmed\"..."
            )
        }

        scope.launch {
            val destPoint = geocodeDestination(trimmed, startLat, startLon)
            if (destPoint == null) {
                _state.update {
                    it.copy(
                        isCalculatingRoute = false,
                        statusText = "Không tìm thấy địa chỉ \"$trimmed\" — kiểm tra kết nối mạng."
                    )
                }
                return@launch
            }
            val route = fetchOsrmRoute(startLat, startLon, destPoint.first, destPoint.second, destPoint.third)
            if (route == null) {
                _state.update {
                    it.copy(
                        isCalculatingRoute = false,
                        statusText = "Không thể tính lộ trình lúc này — thử lại hoặc mở Google Maps."
                    )
                }
                return@launch
            }
            lastAnnouncedStepStage = ""
            lastAnnouncedStreet = ""
            val firstStep = route.steps.getOrNull(1) ?: route.steps.firstOrNull()
            val introCue = buildString {
                append("Đã tìm thấy lộ trình tới ${route.destinationLabel}, tổng chiều dài ")
                append(formatDistanceVoice(route.totalDistanceMeters))
                append(". ")
                if (firstStep != null) {
                    append(firstStep.buildVietnameseInstruction(firstStep.distanceMeters))
                }
            }
            _state.value = route.copy(
                currentLat = startLat,
                currentLon = startLon,
                currentHeadingDeg = if (route.routePolyline.size >= 2) {
                    VietnamTrafficRadarEngine.bearingDegrees(
                        route.routePolyline[0].lat, route.routePolyline[0].lon,
                        route.routePolyline[1].lat, route.routePolyline[1].lon
                    )
                } else 0f,
                latestVoiceCue = introCue,
                voiceCueSeq = _state.value.voiceCueSeq + 1L
            )
        }
    }

    fun clearRoute() {
        stopDemoSimulation()
        lastAnnouncedStepStage = ""
        _state.update {
            it.copy(
                isCalculatingRoute = false,
                isRouteActive = false,
                destinationLabel = "",
                routePolyline = emptyList(),
                steps = emptyList(),
                currentStepIndex = 0,
                nextStep = null,
                distanceToNextManeuverMeters = 0,
                remainingDistanceMeters = 0,
                remainingDurationSec = 0,
                statusText = "Đã dừng dẫn đường lộ trình"
            )
        }
    }

    /**
     * Chế độ Chạy thử lộ trình trực quan ngay trên bản đồ (để kiểm tra biểu tượng xe di chuyển, đồng hồ tốc độ,
     * biển báo, đèn đỏ, rẽ trái/phải/đi thẳng và giọng đọc Tiếng Việt ngay lập tức!).
     */
    fun startDemoSimulation() {
        stopDemoSimulation()
        lastAnnouncedStepStage = ""
        lastAnnouncedStreet = ""

        val demoPoly = listOf(
            RouteLatLng(21.02850, 105.85220),
            RouteLatLng(21.02730, 105.85225),
            RouteLatLng(21.02610, 105.85230),
            RouteLatLng(21.02500, 105.85235),
            RouteLatLng(21.02495, 105.85380),
            RouteLatLng(21.02492, 105.85540),
            RouteLatLng(21.02620, 105.85545),
            RouteLatLng(21.02760, 105.85550),
            RouteLatLng(21.02880, 105.85555)
        )
        val demoSteps = listOf(
            DrivingRouteStep(0, DrivingManeuverType.DEPART, "Đinh Tiên Hoàng", 390, 21.02850, 105.85220),
            DrivingRouteStep(1, DrivingManeuverType.TURN_LEFT, "Tràng Tiền", 330, 21.02500, 105.85235),
            DrivingRouteStep(2, DrivingManeuverType.TURN_LEFT, "Ngô Quyền", 420, 21.02492, 105.85540),
            DrivingRouteStep(3, DrivingManeuverType.ARRIVE, "Nhà hát Lớn Hà Nội", 0, 21.02880, 105.85555)
        )
        val demoHazards = listOf(
            TrafficHazardPoint("demo_light_1", TrafficHazardType.TRAFFIC_LIGHT, "Ngã tư Hàng Khay – Tràng Tiền", 21.02520, 105.85234),
            TrafficHazardPoint("demo_sign_1", TrafficHazardType.PEDESTRIAN_CROSSING, "Biển người đi bộ sang đường (W.224)", 21.02640, 105.85229),
            TrafficHazardPoint("demo_cam_1", TrafficHazardType.SPEED_CAMERA, "Camera phạt nguội Tràng Tiền", 21.02493, 105.85465, 50),
            TrafficHazardPoint("demo_school_1", TrafficHazardType.SCHOOL_ZONE, "Biển khu vực trường học (W.225)", 21.02685, 105.85548, 40)
        )

        _state.value = DrivingNavigationSnapshot(
            isCalculatingRoute = false,
            isRouteActive = true,
            isDemoSimulating = true,
            destinationLabel = "Nhà hát Lớn Hà Nội (Chạy thử)",
            destinationLat = demoPoly.last().lat,
            destinationLon = demoPoly.last().lon,
            currentLat = demoPoly.first().lat,
            currentLon = demoPoly.first().lon,
            currentHeadingDeg = 178f,
            simulatedSpeedKmh = 38,
            currentStreetName = "Đinh Tiên Hoàng",
            totalDistanceMeters = 1140,
            remainingDistanceMeters = 1140,
            remainingDurationSec = 105,
            routePolyline = demoPoly,
            steps = demoSteps,
            currentStepIndex = 1,
            distanceToNextManeuverMeters = 390,
            nextStep = demoSteps[1],
            followingStep = demoSteps.getOrNull(2),
            latestVoiceCue = "Bắt đầu chạy thử lộ trình trên đường Đinh Tiên Hoàng. Đi thẳng 390 mét rồi rẽ trái vào đường Tràng Tiền.",
            voiceCueSeq = _state.value.voiceCueSeq + 1L,
            statusText = "Đang chạy thử lộ trình · Giọng đọc dẫn đường hoạt động"
        )

        simJob = scope.launch {
            val densePoints = densifyPolyline(demoPoly, stepsPerSegment = 14)
            var idx = 0
            while (isActive && idx < densePoints.size) {
                val pt = densePoints[idx]
                val nextPt = densePoints[(idx + 1).coerceAtMost(densePoints.lastIndex)]
                val heading = if (idx < densePoints.lastIndex) {
                    VietnamTrafficRadarEngine.bearingDegrees(pt.lat, pt.lon, nextPt.lat, nextPt.lon)
                } else {
                    _state.value.currentHeadingDeg
                }
                val segProgress = idx.toFloat() / densePoints.size.coerceAtLeast(1)
                val street = when {
                    segProgress < 0.36f -> "Đinh Tiên Hoàng"
                    segProgress < 0.65f -> "Tràng Tiền"
                    else -> "Ngô Quyền"
                }
                val simSpeed = when {
                    segProgress in 0.28f..0.38f -> 26
                    segProgress in 0.58f..0.68f -> 24
                    segProgress > 0.90f -> 15
                    else -> 44 + ((idx * 3) % 12)
                }
                val maxSpd = if (street == "Ngô Quyền") 40 else 50
                VietnamTrafficRadarEngine.injectSimulatedSnapshot(
                    lat = pt.lat,
                    lon = pt.lon,
                    headingDeg = heading,
                    roadName = street,
                    roadMaxSpeed = maxSpd,
                    simulatedHazards = demoHazards
                )
                advanceProgressAlongRoute(pt.lat, pt.lon, heading, street, simSpeedOverride = simSpeed)
                idx++
                delay(650L)
            }
            _state.update {
                it.copy(
                    isDemoSimulating = false,
                    simulatedSpeedKmh = 0,
                    statusText = "Hoàn tất chạy thử lộ trình!"
                )
            }
        }
    }

    fun stopDemoSimulation() {
        simJob?.cancel()
        simJob = null
        if (_state.value.isDemoSimulating) {
            _state.update { it.copy(isDemoSimulating = false, simulatedSpeedKmh = 0) }
        }
    }

    private fun advanceProgressAlongRoute(
        lat: Double,
        lon: Double,
        headingDeg: Float,
        streetName: String,
        simSpeedOverride: Int? = null,
        addedTripMeters: Double = 0.0,
        maxSpeedSample: Int = 0
    ) {
        val cur = _state.value
        val steps = cur.steps
        if (steps.isEmpty()) return

        var stepIdx = cur.currentStepIndex.coerceIn(0, steps.lastIndex)
        var targetStep = steps[stepIdx]
        var distToManeuver = VietnamTrafficRadarEngine.haversineMeters(
            lat, lon, targetStep.maneuverLat, targetStep.maneuverLon
        ).roundToInt()

        // Nếu đã đi qua điểm ngoặt hiện tại (< 28m) và còn bước kế tiếp -> chuyển sang bước tiếp theo!
        if (distToManeuver < 28 && stepIdx < steps.lastIndex) {
            stepIdx += 1
            targetStep = steps[stepIdx]
            distToManeuver = VietnamTrafficRadarEngine.haversineMeters(
                lat, lon, targetStep.maneuverLat, targetStep.maneuverLon
            ).roundToInt()
        }

        // Tính tổng quãng đường còn lại
        var remDist = distToManeuver
        for (i in (stepIdx + 1) until steps.size) {
            remDist += steps[i].distanceMeters
        }
        val remSec = (remDist / 10.5).roundToInt().coerceAtLeast(if (remDist > 0) 10 else 0)

        // Sinh giọng đọc dẫn đường theo mốc 300m -> 110m -> 40m + đọc tên đường mới!
        var cueText = cur.latestVoiceCue
        var cueSeq = cur.voiceCueSeq
        val stageTag = when {
            targetStep.maneuver == DrivingManeuverType.ARRIVE && distToManeuver <= 40 -> "step_${stepIdx}_arrived"
            distToManeuver in 1..42 -> "step_${stepIdx}_now"
            distToManeuver in 43..120 -> "step_${stepIdx}_100"
            distToManeuver in 121..320 -> "step_${stepIdx}_300"
            else -> ""
        }
        if (stageTag.isNotEmpty() && stageTag != lastAnnouncedStepStage) {
            lastAnnouncedStepStage = stageTag
            cueText = targetStep.buildVietnameseInstruction(distToManeuver)
            cueSeq += 1
        } else if (streetName.isNotBlank() && streetName != lastAnnouncedStreet &&
            System.currentTimeMillis() - lastStreetAnnounceMs > 14_000L
        ) {
            lastAnnouncedStreet = streetName
            lastStreetAnnounceMs = System.currentTimeMillis()
            cueText = "Đi thẳng theo đường $streetName."
            cueSeq += 1
        }

        val following = steps.getOrNull(stepIdx + 1)
        _state.update {
            it.copy(
                currentLat = lat,
                currentLon = lon,
                currentHeadingDeg = headingDeg,
                simulatedSpeedKmh = simSpeedOverride ?: it.simulatedSpeedKmh,
                currentStreetName = streetName.ifBlank { it.currentStreetName },
                currentStepIndex = stepIdx,
                nextStep = targetStep,
                followingStep = following,
                distanceToNextManeuverMeters = distToManeuver,
                remainingDistanceMeters = remDist,
                remainingDurationSec = remSec,
                tripDrivenMeters = it.tripDrivenMeters + addedTripMeters,
                tripMaxSpeedKmh = maxOf(it.tripMaxSpeedKmh, maxSpeedSample, simSpeedOverride ?: 0),
                latestVoiceCue = cueText,
                voiceCueSeq = cueSeq
            )
        }
    }

    private fun densifyPolyline(points: List<RouteLatLng>, stepsPerSegment: Int): List<RouteLatLng> {
        if (points.size < 2) return points
        val out = mutableListOf<RouteLatLng>()
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            for (s in 0 until stepsPerSegment) {
                val t = s.toDouble() / stepsPerSegment.toDouble()
                out.add(RouteLatLng(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t))
            }
        }
        out.add(points.last())
        return out
    }

    private fun geocodeDestination(query: String, biasLat: Double, biasLon: Double): Triple<Double, Double, String>? {
        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val viewbox = if (biasLat != 0.0 && biasLon != 0.0) {
                "&viewbox=${biasLon - 0.5},${biasLat + 0.5},${biasLon + 0.5},${biasLat - 0.5}"
            } else ""
            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=1&countrycodes=vn&accept-language=vi$viewbox"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 8000
                setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.0.9")
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return@runCatching null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val arr = JSONArray(body)
            if (arr.length() == 0) return@runCatching null
            val first = arr.getJSONObject(0)
            val lat = first.optString("lat").toDoubleOrNull() ?: return@runCatching null
            val lon = first.optString("lon").toDoubleOrNull() ?: return@runCatching null
            val displayName = first.optString("display_name", query).substringBefore(",").ifBlank { query }
            Triple(lat, lon, displayName)
        }.getOrNull()
    }

    private fun fetchOsrmRoute(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
        destLabel: String
    ): DrivingNavigationSnapshot? {
        return runCatching {
            val url = "https://router.project-osrm.org/route/v1/driving/$startLon,$startLat;$endLon,$endLat?overview=full&geometries=geojson&steps=true"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 9000
                setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.0.9")
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return@runCatching null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val root = JSONObject(body)
            val routes = root.optJSONArray("routes") ?: return@runCatching null
            if (routes.length() == 0) return@runCatching null
            val route0 = routes.getJSONObject(0)
            val totalDist = route0.optDouble("distance", 0.0).roundToInt()
            val totalDur = route0.optDouble("duration", 0.0).roundToInt()

            val geomCoords = route0.optJSONObject("geometry")?.optJSONArray("coordinates")
            val polyline = mutableListOf<RouteLatLng>()
            if (geomCoords != null) {
                for (i in 0 until geomCoords.length()) {
                    val pair = geomCoords.optJSONArray(i) ?: continue
                    if (pair.length() >= 2) {
                        polyline.add(RouteLatLng(pair.getDouble(1), pair.getDouble(0)))
                    }
                }
            }

            val parsedSteps = mutableListOf<DrivingRouteStep>()
            val legs = route0.optJSONArray("legs")
            if (legs != null && legs.length() > 0) {
                val stepsArr = legs.getJSONObject(0).optJSONArray("steps")
                if (stepsArr != null) {
                    for (i in 0 until stepsArr.length()) {
                        val sObj = stepsArr.getJSONObject(i)
                        val manObj = sObj.optJSONObject("maneuver") ?: continue
                        val locArr = manObj.optJSONArray("location") ?: continue
                        val mLon = locArr.optDouble(0, startLon)
                        val mLat = locArr.optDouble(1, startLat)
                        val typeStr = manObj.optString("type", "")
                        val modStr = manObj.optString("modifier", "")
                        val exitNum = manObj.optInt("exit", 0).takeIf { it > 0 }
                        val roadName = sObj.optString("name", "").ifBlank { sObj.optString("ref", "") }
                        val distM = sObj.optDouble("distance", 0.0).roundToInt()
                        parsedSteps.add(
                            DrivingRouteStep(
                                index = parsedSteps.size,
                                maneuver = mapOsrmManeuver(typeStr, modStr),
                                roadName = roadName.ifBlank { if (typeStr == "arrive") destLabel else "" },
                                distanceMeters = distM,
                                maneuverLat = mLat,
                                maneuverLon = mLon,
                                exitNumber = exitNum
                            )
                        )
                    }
                }
            }

            val nextIdx = if (parsedSteps.size > 1) 1 else 0
            val nextStep = parsedSteps.getOrNull(nextIdx)
            val distFirst = if (nextStep != null) {
                VietnamTrafficRadarEngine.haversineMeters(startLat, startLon, nextStep.maneuverLat, nextStep.maneuverLon).roundToInt()
            } else totalDist

            DrivingNavigationSnapshot(
                isCalculatingRoute = false,
                isRouteActive = true,
                isDemoSimulating = false,
                destinationLabel = destLabel,
                destinationLat = endLat,
                destinationLon = endLon,
                currentLat = startLat,
                currentLon = startLon,
                currentStreetName = parsedSteps.firstOrNull()?.roadName.orEmpty(),
                totalDistanceMeters = totalDist,
                remainingDistanceMeters = totalDist,
                remainingDurationSec = totalDur,
                routePolyline = polyline,
                steps = parsedSteps,
                currentStepIndex = nextIdx,
                distanceToNextManeuverMeters = distFirst,
                nextStep = nextStep,
                followingStep = parsedSteps.getOrNull(nextIdx + 1),
                statusText = "Đang dẫn đường tới $destLabel (${formatDistanceShort(totalDist)})"
            )
        }.getOrNull()
    }

    private fun mapOsrmManeuver(type: String, modifier: String): DrivingManeuverType {
        return when (type.lowercase()) {
            "depart" -> DrivingManeuverType.DEPART
            "arrive" -> DrivingManeuverType.ARRIVE
            "roundabout", "rotary", "roundabout turn" -> DrivingManeuverType.ROUNDABOUT
            else -> when (modifier.lowercase()) {
                "left" -> DrivingManeuverType.TURN_LEFT
                "slight left" -> DrivingManeuverType.SLIGHT_LEFT
                "sharp left" -> DrivingManeuverType.SHARP_LEFT
                "right" -> DrivingManeuverType.TURN_RIGHT
                "slight right" -> DrivingManeuverType.SLIGHT_RIGHT
                "sharp right" -> DrivingManeuverType.SHARP_RIGHT
                "uturn" -> DrivingManeuverType.UTURN
                else -> DrivingManeuverType.STRAIGHT
            }
        }
    }

    fun formatDistanceShort(meters: Int): String = when {
        meters < 1000 -> "${meters}m"
        else -> "${"%.1f".format(meters / 1000.0)} km"
    }

    fun formatDistanceVoice(meters: Int): String = when {
        meters < 1000 -> "$meters mét"
        else -> "${"%.1f".format(meters / 1000.0).replace('.', ',')} ki lô mét"
    }
}

/**
 * Bộ nhớ đệm tải ô bản đồ OSM / CartoDB bất đồng bộ cho Map lái xe trực tiếp (hỗ trợ cả chế độ Đêm & Ngày!).
 */
object DrivingMapTileCache {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = object : LruCache<String, Bitmap>(72) {}
    private val inFlight = HashSet<String>()
    private val _tileTick = MutableStateFlow(0L)
    val tileTick: StateFlow<Long> = _tileTick.asStateFlow()

    fun latLonToTileFloat(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
        val n = (1 shl zoom).toDouble()
        val x = (lon + 180.0) / 360.0 * n
        val latRad = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return x to y
    }

    fun getTileOrFetch(zoom: Int, x: Int, y: Int, style: DrivingMapStyle): Bitmap? {
        val maxTile = 1 shl zoom
        if (y < 0 || y >= maxTile) return null
        val wrappedX = ((x % maxTile) + maxTile) % maxTile
        val key = "${style.id}_${zoom}_${wrappedX}_$y"
        cache.get(key)?.let { return it }

        synchronized(inFlight) {
            if (!inFlight.add(key)) return null
        }
        scope.launch {
            val server = ((wrappedX + y) and 3)
            val urls = when (style) {
                DrivingMapStyle.GOOGLE_ROAD -> listOf(
                    "https://mt$server.google.com/vt/lyrs=m&hl=vi&x=$wrappedX&y=$y&z=$zoom",
                    "https://a.basemaps.cartocdn.com/rastertiles/voyager/$zoom/$wrappedX/$y.png",
                    "https://tile.openstreetmap.org/$zoom/$wrappedX/$y.png"
                )
                DrivingMapStyle.GOOGLE_HYBRID -> listOf(
                    "https://mt$server.google.com/vt/lyrs=y&hl=vi&x=$wrappedX&y=$y&z=$zoom",
                    "https://mt$server.google.com/vt/lyrs=m&hl=vi&x=$wrappedX&y=$y&z=$zoom"
                )
                DrivingMapStyle.DARK_NAV -> listOf(
                    "https://a.basemaps.cartocdn.com/dark_all/$zoom/$wrappedX/$y.png",
                    "https://b.basemaps.cartocdn.com/dark_all/$zoom/$wrappedX/$y.png",
                    "https://mt$server.google.com/vt/lyrs=m&hl=vi&x=$wrappedX&y=$y&z=$zoom"
                )
            }
            var bmp: Bitmap? = null
            for (u in urls) {
                bmp = runCatching {
                    val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 6000
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Android 15; Mobile) PixdeskNav/1.0.9")
                    }
                    if (conn.responseCode == 200) {
                        val decoded = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                        conn.disconnect()
                        decoded
                    } else {
                        conn.disconnect()
                        null
                    }
                }.getOrNull()
                if (bmp != null) break
            }
            if (bmp != null) {
                cache.put(key, bmp)
                _tileTick.value = _tileTick.value + 1L
            }
            synchronized(inFlight) {
                inFlight.remove(key)
            }
        }
        return null
    }
}
