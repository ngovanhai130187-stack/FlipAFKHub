package com.flipafk.hub.driving

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.ColorMatrixColorFilter
import android.graphics.Canvas
import android.location.Geocoder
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
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

data class RouteLatLng(
    val lat: Double,
    val lon: Double
)

data class PlaceSearchResult(
    val title: String,
    val subtitle: String,
    val lat: Double,
    val lon: Double,
    val distanceMeters: Int? = null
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
    GOOGLE_ROAD("g_road2x", "Mặc định"),
    GOOGLE_TRAFFIC("g_traf2x", "Giao thông"),
    GOOGLE_HYBRID("g_hyb2x", "Vệ tinh"),
    DARK_NAV("dark2x", "Ban đêm")
}

data class DrivingNavigationSnapshot(
    val hasRealGpsFix: Boolean = false,
    val gpsAccuracyMeters: Float = 0f,
    val currentAddressLabel: String = "",
    val isCalculatingRoute: Boolean = false,
    val isRouteActive: Boolean = false,
    val isDemoSimulating: Boolean = false,
    val destinationLabel: String = "",
    val destinationLat: Double = 0.0,
    val destinationLon: Double = 0.0,
    val pinnedLat: Double? = null,
    val pinnedLon: Double? = null,
    val pinnedLabel: String = "",
    val isSearchingPlaces: Boolean = false,
    val searchSuggestions: List<PlaceSearchResult> = emptyList(),
    val routeFitVersion: Long = 0L,
    val currentLat: Double = 10.7769,
    val currentLon: Double = 106.7009,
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
    val statusText: String = "Đang định vị GPS hiện tại..."
)

/**
 * Động cơ Dẫn đường Lộ trình & Bản đồ Chuẩn Google Maps (Pixdesk V1.0.9+):
 * - Định vị GPS/Fused/Network chuẩn xác theo thời gian thực + giải mã địa chỉ Tiếng Việt ngay tại vị trí hiện tại.
 * - Tìm kiếm điểm đến thông minh đa tầng (Android Google Geocoder + Nominatim VN + Photon) ưu tiên gần vị trí thật,
 *   hiển thị gợi ý kèm khoảng cách thực tế giống Google Maps + hỗ trợ nhấn giữ trực tiếp trên bản đồ để ghim điểm đến.
 * - Tính lộ trình lái xe thực tế từng khúc cua (OSRM), tự tính lại khi lệch tuyến > 75m và đọc giọng Tiếng Việt từng chặng.
 * - Tích hợp bộ nhớ đệm ô bản đồ Retina `scale=2` (Google Đường phố / Google Giao thông trực tiếp / Vệ tinh / Ban đêm).
 */
object DrivingRouteEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(DrivingNavigationSnapshot())
    val state: StateFlow<DrivingNavigationSnapshot> = _state.asStateFlow()

    private var simJob: Job? = null
    private var searchJob: Job? = null
    private var reverseGeoJob: Job? = null
    private var pinGeoJob: Job? = null

    @Volatile private var lastAnnouncedStepStage: String = ""
    @Volatile private var lastAnnouncedStreet: String = ""
    @Volatile private var lastStreetAnnounceMs: Long = 0L
    @Volatile private var lastAutoRerouteMs: Long = 0L
    @Volatile private var lastReverseGeoLat: Double = 0.0
    @Volatile private var lastReverseGeoLon: Double = 0.0
    @Volatile private var lastReverseGeoMs: Long = 0L

    fun updateLiveGps(
        lat: Double,
        lon: Double,
        bearingDeg: Float?,
        speedKmh: Int,
        accuracyMeters: Float = 0f,
        context: Context? = null
    ) {
        if (lat == 0.0 && lon == 0.0) return
        val cur = _state.value
        if (cur.isDemoSimulating) return

        val wasRealFix = cur.hasRealGpsFix
        val stepDist = if (wasRealFix && cur.currentLat != 0.0) {
            VietnamTrafficRadarEngine.haversineMeters(cur.currentLat, cur.currentLon, lat, lon)
        } else 0.0
        val addedTripM = if (wasRealFix && stepDist in 2.0..180.0) stepDist else 0.0
        val nextMaxSpd = maxOf(cur.tripMaxSpeedKmh, speedKmh)

        val computedHeading = when {
            bearingDeg != null && bearingDeg.isFinite() && speedKmh >= 3 -> ((bearingDeg % 360f) + 360f) % 360f
            wasRealFix && stepDist > 4.0 -> VietnamTrafficRadarEngine.bearingDegrees(cur.currentLat, cur.currentLon, lat, lon)
            else -> cur.currentHeadingDeg
        }

        val radarRoad = VietnamTrafficRadarEngine.state.value.detectedRoadName
        val nextStreet = radarRoad.ifBlank { cur.currentStreetName }

        // Giải mã tên đường / phường / quận thực tế tại vị trí hiện tại (giống Google Maps!)
        if (context != null) {
            val now = System.currentTimeMillis()
            val movedFromLastRev = if (lastReverseGeoMs == 0L) 9999.0 else {
                VietnamTrafficRadarEngine.haversineMeters(lastReverseGeoLat, lastReverseGeoLon, lat, lon)
            }
            if (!wasRealFix || movedFromLastRev > 70.0 || (now - lastReverseGeoMs) > 30_000L) {
                lastReverseGeoLat = lat
                lastReverseGeoLon = lon
                lastReverseGeoMs = now
                triggerReverseGeocodeCurrent(context.applicationContext, lat, lon)
            }
        }

        if (!cur.isRouteActive || cur.steps.isEmpty()) {
            // Không tự đọc tên đường liên tục khi chạy tự do để tránh giọng đọc làm phiền người lái!
            _state.update {
                it.copy(
                    hasRealGpsFix = true,
                    gpsAccuracyMeters = accuracyMeters,
                    currentLat = lat,
                    currentLon = lon,
                    currentHeadingDeg = computedHeading,
                    currentStreetName = nextStreet,
                    tripDrivenMeters = it.tripDrivenMeters + addedTripM,
                    tripMaxSpeedKmh = nextMaxSpd,
                    statusText = if (it.currentAddressLabel.isNotBlank()) it.currentAddressLabel else "Đã định vị vị trí hiện tại"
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

        advanceProgressAlongRoute(
            lat = lat,
            lon = lon,
            headingDeg = computedHeading,
            streetName = nextStreet,
            addedTripMeters = addedTripM,
            maxSpeedSample = nextMaxSpd,
            accuracyMeters = accuracyMeters
        )
    }

    private fun triggerReverseGeocodeCurrent(appCtx: Context, lat: Double, lon: Double) {
        reverseGeoJob?.cancel()
        reverseGeoJob = scope.launch {
            val (street, fullAddr) = reverseGeocodeAddress(appCtx, lat, lon) ?: return@launch
            _state.update { cur ->
                if (cur.isDemoSimulating) cur
                else cur.copy(
                    currentStreetName = street.ifBlank { cur.currentStreetName },
                    currentAddressLabel = fullAddr.ifBlank { cur.currentAddressLabel },
                    statusText = if (!cur.isRouteActive && fullAddr.isNotBlank()) fullAddr else cur.statusText
                )
            }
        }
    }

    fun dropPinOnMap(context: Context, lat: Double, lon: Double) {
        val appCtx = context.applicationContext
        _state.update {
            it.copy(
                pinnedLat = lat,
                pinnedLon = lon,
                pinnedLabel = "Đang xác định địa chỉ ghim..."
            )
        }
        pinGeoJob?.cancel()
        pinGeoJob = scope.launch {
            val rev = reverseGeocodeAddress(appCtx, lat, lon)
            val label = rev?.second?.ifBlank { rev.first }
                ?: "${"%.5f".format(lat)}, ${"%.5f".format(lon)}"
            _state.update { cur ->
                if (cur.pinnedLat == lat && cur.pinnedLon == lon) {
                    cur.copy(pinnedLabel = label)
                } else cur
            }
        }
    }

    fun clearPinnedPoint() {
        pinGeoJob?.cancel()
        _state.update { it.copy(pinnedLat = null, pinnedLon = null, pinnedLabel = "") }
    }

    fun clearSearchSuggestions() {
        searchJob?.cancel()
        _state.update { it.copy(isSearchingPlaces = false, searchSuggestions = emptyList()) }
    }

    /**
     * Tìm kiếm gợi ý điểm đến trực tiếp giống Google Maps (Android Google Geocoder + Nominatim VN + Photon),
     * ưu tiên khu vực quanh vị trí GPS hiện tại và kèm khoảng cách chính xác!
     */
    fun searchPlacesAsync(context: Context, rawQuery: String) {
        val q = rawQuery.trim()
        searchJob?.cancel()
        if (q.length < 2) {
            _state.update { it.copy(isSearchingPlaces = false, searchSuggestions = emptyList()) }
            return
        }
        val appCtx = context.applicationContext
        val snap = _state.value
        val hasFix = snap.hasRealGpsFix
        val refLat = snap.currentLat
        val refLon = snap.currentLon

        _state.update { it.copy(isSearchingPlaces = true) }
        searchJob = scope.launch {
            delay(280L)
            val results = searchPlacesMultiSource(appCtx, q, hasFix, refLat, refLon)
            _state.update {
                it.copy(
                    isSearchingPlaces = false,
                    searchSuggestions = results
                )
            }
        }
    }

    fun requestRouteToCoordinate(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        destLabel: String
    ) {
        stopDemoSimulation()
        clearSearchSuggestions()
        val snap = _state.value
        val startLat = if (originLat != 0.0 || originLon != 0.0) originLat else snap.currentLat
        val startLon = if (originLat != 0.0 || originLon != 0.0) originLon else snap.currentLon

        _state.update {
            it.copy(
                isCalculatingRoute = true,
                destinationLabel = destLabel,
                destinationLat = destLat,
                destinationLon = destLon,
                pinnedLat = null,
                pinnedLon = null,
                pinnedLabel = "",
                statusText = "Đang tính lộ trình tới \"$destLabel\"..."
            )
        }

        scope.launch {
            val route = fetchOsrmRoute(startLat, startLon, destLat, destLon, destLabel)
            if (route == null) {
                _state.update {
                    it.copy(
                        isCalculatingRoute = false,
                        statusText = "Không thể tính lộ trình lúc này — kiểm tra kết nối mạng."
                    )
                }
                return@launch
            }
            applyCalculatedRoute(route, startLat, startLon)
        }
    }

    fun requestRouteToQuery(
        context: Context,
        originLat: Double,
        originLon: Double,
        destinationQuery: String
    ) {
        val trimmed = destinationQuery.trim()
        if (trimmed.isBlank()) return
        stopDemoSimulation()
        clearSearchSuggestions()

        val snap = _state.value
        val hasFix = snap.hasRealGpsFix || (originLat != 0.0 && originLon != 0.0)
        val startLat = if (originLat != 0.0 || originLon != 0.0) originLat else snap.currentLat
        val startLon = if (originLat != 0.0 || originLon != 0.0) originLon else snap.currentLon
        val appCtx = context.applicationContext

        _state.update {
            it.copy(
                isCalculatingRoute = true,
                destinationLabel = trimmed,
                pinnedLat = null,
                pinnedLon = null,
                pinnedLabel = "",
                statusText = "Đang tìm điểm đến \"$trimmed\"..."
            )
        }

        scope.launch {
            val candidates = searchPlacesMultiSource(appCtx, trimmed, hasFix, startLat, startLon)
            val best = candidates.firstOrNull()
            if (best == null) {
                _state.update {
                    it.copy(
                        isCalculatingRoute = false,
                        statusText = "Không tìm thấy địa chỉ \"$trimmed\" — hãy nhập tên đường / quận rõ hơn."
                    )
                }
                return@launch
            }
            val label = if (best.subtitle.isNotBlank() && !best.title.contains(best.subtitle.substringBefore(","))) {
                best.title
            } else {
                best.title.ifBlank { trimmed }
            }
            val route = fetchOsrmRoute(startLat, startLon, best.lat, best.lon, label)
            if (route == null) {
                _state.update {
                    it.copy(
                        isCalculatingRoute = false,
                        statusText = "Không thể tính lộ trình tới $label — thử lại."
                    )
                }
                return@launch
            }
            applyCalculatedRoute(route, startLat, startLon)
        }
    }

    private fun applyCalculatedRoute(route: DrivingNavigationSnapshot, startLat: Double, startLon: Double) {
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
        val prev = _state.value
        _state.value = route.copy(
            hasRealGpsFix = prev.hasRealGpsFix,
            gpsAccuracyMeters = prev.gpsAccuracyMeters,
            currentAddressLabel = prev.currentAddressLabel,
            currentLat = startLat,
            currentLon = startLon,
            tripDrivenMeters = prev.tripDrivenMeters,
            tripMaxSpeedKmh = prev.tripMaxSpeedKmh,
            routeFitVersion = prev.routeFitVersion + 1L,
            currentHeadingDeg = if (route.routePolyline.size >= 2) {
                VietnamTrafficRadarEngine.bearingDegrees(
                    route.routePolyline[0].lat, route.routePolyline[0].lon,
                    route.routePolyline[1].lat, route.routePolyline[1].lon
                )
            } else prev.currentHeadingDeg,
            latestVoiceCue = introCue,
            voiceCueSeq = prev.voiceCueSeq + 1L
        )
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
                val prev = _state.value
                _state.value = route.copy(
                    hasRealGpsFix = prev.hasRealGpsFix,
                    gpsAccuracyMeters = prev.gpsAccuracyMeters,
                    currentAddressLabel = prev.currentAddressLabel,
                    currentLat = originLat,
                    currentLon = originLon,
                    tripDrivenMeters = prev.tripDrivenMeters,
                    tripMaxSpeedKmh = prev.tripMaxSpeedKmh,
                    latestVoiceCue = firstStep?.buildVietnameseInstruction(firstStep.distanceMeters)
                        ?: "Đã cập nhật lộ trình mới.",
                    voiceCueSeq = prev.voiceCueSeq + 1L
                )
            } else {
                _state.update { it.copy(isCalculatingRoute = false) }
            }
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
                destinationLat = 0.0,
                destinationLon = 0.0,
                routePolyline = emptyList(),
                steps = emptyList(),
                currentStepIndex = 0,
                nextStep = null,
                followingStep = null,
                distanceToNextManeuverMeters = 0,
                remainingDistanceMeters = 0,
                remainingDurationSec = 0,
                statusText = if (it.currentAddressLabel.isNotBlank()) it.currentAddressLabel else "Đã dừng dẫn đường"
            )
        }
    }

    /**
     * Chạy thử lộ trình trực quan ngay quanh vị trí hiện tại (hoặc tuyến mẫu trung tâm nếu chưa có GPS).
     */
    fun startDemoSimulation() {
        stopDemoSimulation()
        lastAnnouncedStepStage = ""
        lastAnnouncedStreet = ""

        val cur = _state.value
        val baseLat = if (cur.hasRealGpsFix) cur.currentLat else 10.77690
        val baseLon = if (cur.hasRealGpsFix) cur.currentLon else 106.70090

        val demoPoly = listOf(
            RouteLatLng(baseLat, baseLon),
            RouteLatLng(baseLat - 0.00120, baseLon + 0.00010),
            RouteLatLng(baseLat - 0.00240, baseLon + 0.00018),
            RouteLatLng(baseLat - 0.00350, baseLon + 0.00025),
            RouteLatLng(baseLat - 0.00355, baseLon + 0.00170),
            RouteLatLng(baseLat - 0.00358, baseLon + 0.00330),
            RouteLatLng(baseLat - 0.00230, baseLon + 0.00335),
            RouteLatLng(baseLat - 0.00090, baseLon + 0.00340),
            RouteLatLng(baseLat + 0.00030, baseLon + 0.00345)
        )
        val startRoad = cur.currentStreetName.ifBlank { "Đường trung tâm" }
        val demoSteps = listOf(
            DrivingRouteStep(0, DrivingManeuverType.DEPART, startRoad, 390, demoPoly[0].lat, demoPoly[0].lon),
            DrivingRouteStep(1, DrivingManeuverType.TURN_LEFT, "Tuyến nối phía Đông", 330, demoPoly[3].lat, demoPoly[3].lon),
            DrivingRouteStep(2, DrivingManeuverType.TURN_LEFT, "Đại lộ phía Bắc", 420, demoPoly[5].lat, demoPoly[5].lon),
            DrivingRouteStep(3, DrivingManeuverType.ARRIVE, "Điểm đến mô phỏng", 0, demoPoly.last().lat, demoPoly.last().lon)
        )
        val demoHazards = listOf(
            TrafficHazardPoint("demo_p106_1", TrafficHazardType.NO_TRUCKS, "Biển Cấm xe tải (P.106a)", baseLat - 0.00080, baseLon + 0.00007),
            TrafficHazardPoint("demo_p104_1", TrafficHazardType.NO_MOTORBIKES, "Biển Cấm xe máy (P.104)", baseLat - 0.00090, baseLon + 0.00008),
            TrafficHazardPoint("demo_p130_1", TrafficHazardType.NO_STOP_PARK, "Biển Cấm dừng & đỗ xe (P.130)", baseLat - 0.00095, baseLon + 0.00008),
            TrafficHazardPoint("demo_light_1", TrafficHazardType.TRAFFIC_LIGHT, "Đèn xanh đèn đỏ — Ngã tư phía Nam", demoPoly[3].lat + 0.00018, demoPoly[3].lon),
            TrafficHazardPoint("demo_p115_1", TrafficHazardType.HEIGHT_WEIGHT_LIMIT, "Giới hạn chiều cao / tải trọng (P.115)", demoPoly[4].lat, demoPoly[4].lon - 0.00025),
            TrafficHazardPoint("demo_cam_1", TrafficHazardType.SPEED_CAMERA, "Camera phạt nguội — Tuyến phía Đông", demoPoly[4].lat, demoPoly[4].lon + 0.00085, 50),
            TrafficHazardPoint("demo_light_2", TrafficHazardType.TRAFFIC_LIGHT, "Đèn xanh đèn đỏ — Đại lộ phía Bắc", demoPoly[5].lat, demoPoly[5].lon - 0.00015),
            TrafficHazardPoint("demo_school_1", TrafficHazardType.SCHOOL_ZONE, "Khu vực trường học (W.225)", demoPoly[6].lat, demoPoly[6].lon, 40),
            TrafficHazardPoint("demo_w219_1", TrafficHazardType.STEEP_DESCENT, "Dốc xuống nguy hiểm (W.219)", demoPoly[7].lat, demoPoly[7].lon)
        )

        _state.update { prev ->
            prev.copy(
                isCalculatingRoute = false,
                isRouteActive = true,
                isDemoSimulating = true,
                destinationLabel = "Điểm đến (Chạy thử)",
                destinationLat = demoPoly.last().lat,
                destinationLon = demoPoly.last().lon,
                currentLat = demoPoly.first().lat,
                currentLon = demoPoly.first().lon,
                currentHeadingDeg = 178f,
                simulatedSpeedKmh = 38,
                currentStreetName = startRoad,
                totalDistanceMeters = 1140,
                remainingDistanceMeters = 1140,
                remainingDurationSec = 105,
                routePolyline = demoPoly,
                steps = demoSteps,
                currentStepIndex = 1,
                distanceToNextManeuverMeters = 390,
                nextStep = demoSteps[1],
                followingStep = demoSteps.getOrNull(2),
                routeFitVersion = prev.routeFitVersion + 1L,
                latestVoiceCue = "Bắt đầu chạy thử dẫn đường.",
                voiceCueSeq = prev.voiceCueSeq + 1L,
                statusText = "Đang chạy thử · Cảnh báo lọc chuẩn theo loại xe"
            )
        }

        simJob = scope.launch {
            val densePoints = densifyPolyline(demoPoly, stepsPerSegment = 18)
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
                    segProgress < 0.36f -> startRoad
                    segProgress < 0.65f -> "Tuyến nối phía Đông"
                    else -> "Đại lộ phía Bắc"
                }
                val simSpeed = when {
                    segProgress in 0.28f..0.38f -> 26
                    segProgress in 0.58f..0.68f -> 24
                    segProgress > 0.90f -> 15
                    else -> 44 + ((idx * 3) % 12)
                }
                val maxSpd = if (segProgress >= 0.65f) 40 else 50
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
                delay(520L)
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
        maxSpeedSample: Int = 0,
        accuracyMeters: Float? = null
    ) {
        val cur = _state.value
        val steps = cur.steps
        if (steps.isEmpty()) return

        var stepIdx = cur.currentStepIndex.coerceIn(0, steps.lastIndex)
        var targetStep = steps[stepIdx]
        var distToManeuver = VietnamTrafficRadarEngine.haversineMeters(
            lat, lon, targetStep.maneuverLat, targetStep.maneuverLon
        ).roundToInt()

        if (distToManeuver < 28 && stepIdx < steps.lastIndex) {
            stepIdx += 1
            targetStep = steps[stepIdx]
            distToManeuver = VietnamTrafficRadarEngine.haversineMeters(
                lat, lon, targetStep.maneuverLat, targetStep.maneuverLon
            ).roundToInt()
        }

        var remDist = distToManeuver
        for (i in (stepIdx + 1) until steps.size) {
            remDist += steps[i].distanceMeters
        }
        val remSec = (remDist / 10.5).roundToInt().coerceAtLeast(if (remDist > 0) 10 else 0)

        var cueText = cur.latestVoiceCue
        var cueSeq = cur.voiceCueSeq
        // Chỉ nhắc 2 mốc gọn gàng cho mỗi khúc cua (200m chuẩn bị + 45m thực hiện) — không nhắc lặp 3 lần hay đọc tên đường liên tục!
        val stageTag = when {
            targetStep.maneuver == DrivingManeuverType.ARRIVE && distToManeuver <= 40 -> "step_${stepIdx}_arrived"
            distToManeuver in 1..48 -> "step_${stepIdx}_now"
            distToManeuver in 120..240 -> "step_${stepIdx}_200"
            else -> ""
        }
        if (stageTag.isNotEmpty() && stageTag != lastAnnouncedStepStage) {
            lastAnnouncedStepStage = stageTag
            cueText = targetStep.buildVietnameseInstruction(distToManeuver)
            cueSeq += 1
        }

        val following = steps.getOrNull(stepIdx + 1)
        _state.update {
            it.copy(
                hasRealGpsFix = if (simSpeedOverride != null) it.hasRealGpsFix else true,
                gpsAccuracyMeters = accuracyMeters ?: it.gpsAccuracyMeters,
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

    @Suppress("DEPRECATION")
    private fun reverseGeocodeAddress(appCtx: Context, lat: Double, lon: Double): Pair<String, String>? {
        // 1. Ưu tiên Android Geocoder (trên Samsung có Google Services -> trả địa chỉ chuẩn Google Maps siêu nhanh!)
        if (Geocoder.isPresent()) {
            val geoResult = runCatching {
                val gc = Geocoder(appCtx, Locale("vi", "VN"))
                val list = gc.getFromLocation(lat, lon, 1)
                val addr = list?.firstOrNull() ?: return@runCatching null
                val road = listOfNotNull(addr.subThoroughfare, addr.thoroughfare)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                    .ifBlank { addr.featureName.orEmpty() }
                val area = listOfNotNull(addr.subLocality, addr.subAdminArea, addr.adminArea)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(2)
                    .joinToString(", ")
                val full = listOf(road, area).filter { it.isNotBlank() }.joinToString(", ")
                    .ifBlank { addr.getAddressLine(0).orEmpty() }
                val shortStreet = addr.thoroughfare?.takeIf { it.isNotBlank() } ?: road.ifBlank { area }
                if (full.isNotBlank()) shortStreet to full else null
            }.getOrNull()
            if (geoResult != null) return geoResult
        }

        // 2. Dự phòng Nominatim Reverse Geocoding Tiếng Việt
        return runCatching {
            val url = "https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lon&format=json&accept-language=vi&zoom=18"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 6000
                setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.0.9")
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return@runCatching null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val obj = JSONObject(body)
            val addr = obj.optJSONObject("address")
            val road = addr?.optString("road").orEmpty()
                .ifBlank { addr?.optString("pedestrian").orEmpty() }
                .ifBlank { addr?.optString("suburb").orEmpty() }
            val district = addr?.optString("city_district").orEmpty()
                .ifBlank { addr?.optString("county").orEmpty() }
                .ifBlank { addr?.optString("town").orEmpty() }
            val city = addr?.optString("city").orEmpty()
                .ifBlank { addr?.optString("state").orEmpty() }
            val full = listOf(road, district, city).filter { it.isNotBlank() }.distinct().joinToString(", ")
                .ifBlank { obj.optString("display_name", "").split(",").take(3).joinToString(",") }
            if (full.isNotBlank()) road.ifBlank { district } to full else null
        }.getOrNull()
    }

    /**
     * Tìm kiếm điểm đến chính xác chuẩn Google Maps tại Việt Nam:
     * - Hỗ trợ tìm nhanh gần nhất ("Trạm xăng", "Bãi đỗ xe", "Bệnh viện", "Quán cà phê", "ATM") quanh vị trí thật!
     * - Kết hợp Android Google Geocoder + Nominatim VN + Photon Komoot rồi khử trùng & sắp xếp theo độ phù hợp + khoảng cách!
     */
    @Suppress("DEPRECATION")
    private fun searchPlacesMultiSource(
        appCtx: Context,
        rawQuery: String,
        hasFix: Boolean,
        refLat: Double,
        refLon: Double
    ): List<PlaceSearchResult> {
        val cleaned = rawQuery.trim()
        val lower = cleaned.lowercase()
        val isNearbyCategory = lower.contains("gần nhất") ||
            lower == "trạm xăng" || lower == "cây xăng" ||
            lower == "bãi đỗ xe" || lower == "bãi giữ xe" ||
            lower == "bệnh viện" || lower == "atm" ||
            lower == "quán cà phê" || lower == "nhà thuốc"
        val normalizedQuery = when {
            lower.contains("trạm xăng") || lower.contains("cây xăng") -> "cây xăng"
            lower.contains("bãi đỗ xe") || lower.contains("bãi giữ xe") -> "bãi đỗ xe"
            lower.contains("bệnh viện") && lower.contains("gần nhất") -> "bệnh viện"
            else -> cleaned.replace("gần nhất", "", ignoreCase = true).trim().ifBlank { cleaned }
        }

        val combined = mutableListOf<PlaceSearchResult>()

        // 1. Tìm qua Nominatim với viewbox quanh vị trí thật (ưu tiên cực cao cho POI gần nhất & địa chỉ VN)
        runCatching {
            val encoded = URLEncoder.encode(normalizedQuery, "UTF-8")
            val delta = if (isNearbyCategory) 0.12 else 0.45
            val bounded = if (isNearbyCategory && hasFix) "&bounded=1" else ""
            val viewbox = if (hasFix) {
                "&viewbox=${refLon - delta},${refLat + delta},${refLon + delta},${refLat - delta}$bounded"
            } else ""
            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&addressdetails=1&limit=7&countrycodes=vn&accept-language=vi$viewbox"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5500
                readTimeout = 6500
                setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.0.9")
            }
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val lat = item.optString("lat").toDoubleOrNull() ?: continue
                    val lon = item.optString("lon").toDoubleOrNull() ?: continue
                    val full = item.optString("display_name", "")
                    val parts = full.split(",").map { it.trim() }.filter { it.isNotBlank() }
                    val title = item.optString("name", "").ifBlank { parts.firstOrNull().orEmpty() }.ifBlank { normalizedQuery }
                    val sub = parts.drop(1).take(3).joinToString(", ")
                    val dist = if (hasFix) VietnamTrafficRadarEngine.haversineMeters(refLat, refLon, lat, lon).roundToInt() else null
                    combined.add(PlaceSearchResult(title, sub, lat, lon, dist))
                }
            } else {
                conn.disconnect()
            }
        }

        // 2. Android Google Geocoder (cực chính xác với số nhà, hẻm, tên địa danh Việt Nam như Google Maps!)
        if (!isNearbyCategory && Geocoder.isPresent()) {
            runCatching {
                val gc = Geocoder(appCtx, Locale("vi", "VN"))
                val searchText = if (!lower.contains("việt nam") && !lower.contains("vietnam")) "$normalizedQuery, Việt Nam" else normalizedQuery
                val list = if (hasFix) {
                    gc.getFromLocationName(
                        searchText,
                        5,
                        (refLat - 1.5).coerceAtLeast(-85.0),
                        (refLon - 1.5).coerceAtLeast(-180.0),
                        (refLat + 1.5).coerceAtMost(85.0),
                        (refLon + 1.5).coerceAtMost(180.0)
                    )?.takeIf { it.isNotEmpty() } ?: gc.getFromLocationName(searchText, 5)
                } else {
                    gc.getFromLocationName(searchText, 5)
                }
                list?.forEach { addr ->
                    if (!addr.hasLatitude() || !addr.hasLongitude()) return@forEach
                    val lat = addr.latitude
                    val lon = addr.longitude
                    val line0 = addr.getAddressLine(0).orEmpty()
                    val title = addr.featureName?.takeIf { it.isNotBlank() && !it.all { c -> c.isDigit() } }
                        ?: line0.substringBefore(",").trim().ifBlank { normalizedQuery }
                    val sub = line0.substringAfter(",", "").trim().ifBlank {
                        listOfNotNull(addr.thoroughfare, addr.subAdminArea, addr.adminArea).joinToString(", ")
                    }
                    val dist = if (hasFix) VietnamTrafficRadarEngine.haversineMeters(refLat, refLon, lat, lon).roundToInt() else null
                    // Ưu tiên kết quả Google Geocoder lên đầu cho địa chỉ cụ thể!
                    combined.add(0, PlaceSearchResult(title, sub, lat, lon, dist))
                }
            }
        }

        // 3. Dự phòng Photon (Komoot) ưu tiên bias theo toạ độ GPS hiện tại nếu kết quả còn ít
        if (combined.size < 3) {
            runCatching {
                val encoded = URLEncoder.encode(normalizedQuery, "UTF-8")
                val bias = if (hasFix) "&lat=$refLat&lon=$refLon" else "&lat=10.7769&lon=106.7009"
                val url = "https://photon.komoot.io/api/?q=$encoded&limit=6$bias"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", "Pixdesk-Driving-VN/1.0.9")
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val features = JSONObject(body).optJSONArray("features")
                    if (features != null) {
                        for (i in 0 until features.length()) {
                            val feat = features.getJSONObject(i)
                            val coords = feat.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                            val lon = coords.optDouble(0, 0.0)
                            val lat = coords.optDouble(1, 0.0)
                            if (lat == 0.0 && lon == 0.0) continue
                            val props = feat.optJSONObject("properties") ?: continue
                            val title = props.optString("name", "").ifBlank { props.optString("street", normalizedQuery) }
                            val sub = listOf(
                                props.optString("street", ""),
                                props.optString("district", ""),
                                props.optString("city", ""),
                                props.optString("state", "")
                            ).filter { it.isNotBlank() && it != title }.distinct().joinToString(", ")
                            val dist = if (hasFix) VietnamTrafficRadarEngine.haversineMeters(refLat, refLon, lat, lon).roundToInt() else null
                            combined.add(PlaceSearchResult(title, sub, lat, lon, dist))
                        }
                    }
                } else {
                    conn.disconnect()
                }
            }
        }

        // Khử trùng điểm cách nhau < 80m
        val deduped = mutableListOf<PlaceSearchResult>()
        for (item in combined) {
            val dup = deduped.any {
                VietnamTrafficRadarEngine.haversineMeters(it.lat, it.lon, item.lat, item.lon) < 80.0
            }
            if (!dup) deduped.add(item)
        }

        return if (isNearbyCategory && hasFix) {
            deduped.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }.take(6)
        } else {
            deduped.take(6)
        }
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
 * Bộ nhớ đệm tải ô bản đồ Google Maps Retina (`scale=2`, Đường phố / Giao thông trực tiếp / Vệ tinh / Đêm)
 * + phép chiếu Web Mercator 2 chiều hỗ trợ kéo trượt mượt, chụm 2 ngón phóng to thu nhỏ (Zoom 5–19.5) & tự căn khung lộ trình!
 */
object DrivingMapTileCache {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = object : LruCache<String, Bitmap>(140) {}
    /** Ô bản đồ không có chỗ trong suốt: 16 bit mỗi điểm chỉ tốn nửa bộ nhớ. */
    private val opaqueTile = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
    /** Đảo sáng tối, xoay màu 180° để nước vẫn xanh và cây vẫn lục, rồi hạ sáng cho đỡ chói ban đêm. */
    private val nightFilter = ColorMatrixColorFilter(
        floatArrayOf(
            0.49f, -1.22f, -0.12f, 0f, 225f,
            -0.36f, -0.37f, -0.12f, 0f, 228f,
            -0.36f, -1.22f, 0.73f, 0f, 235f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private fun nightTile(day: Bitmap): Bitmap {
        val night = Bitmap.createBitmap(day.width, day.height, Bitmap.Config.RGB_565)
        Canvas(night).drawBitmap(day, 0f, 0f, Paint().apply { colorFilter = nightFilter })
        day.recycle()
        return night
    }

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

    fun tileFloatToLatLon(tx: Double, ty: Double, zoom: Int): Pair<Double, Double> {
        val n = (1 shl zoom).toDouble()
        val lon = (tx / n) * 360.0 - 180.0
        val latRad = atan(sinh(PI * (1.0 - 2.0 * ty / n)))
        val lat = Math.toDegrees(latRad).coerceIn(-85.0, 85.0)
        return lat to lon
    }

    /**
     * Tính tâm bản đồ và mức zoom khớp toàn bộ tuyến đường từ điểm xuất phát đến điểm đến giống Google Maps!
     */
    fun computeRouteCameraBounds(
        points: List<RouteLatLng>,
        widthPx: Float,
        heightPx: Float,
        tileBasePx: Float = 256f
    ): Triple<Double, Double, Float>? {
        if (points.size < 2) return null
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        points.forEach { p ->
            if (p.lat < minLat) minLat = p.lat
            if (p.lat > maxLat) maxLat = p.lat
            if (p.lon < minLon) minLon = p.lon
            if (p.lon > maxLon) maxLon = p.lon
        }
        val centerLat = (minLat + maxLat) / 2.0
        val centerLon = (minLon + maxLon) / 2.0

        val (x1, y1) = latLonToTileFloat(maxLat, minLon, 0)
        val (x2, y2) = latLonToTileFloat(minLat, maxLon, 0)
        val dx = kotlin.math.abs(x2 - x1).coerceAtLeast(1e-7)
        val dy = kotlin.math.abs(y2 - y1).coerceAtLeast(1e-7)
        val usableW = (widthPx * 0.72f).coerceAtLeast(140f)
        val usableH = (heightPx * 0.56f).coerceAtLeast(140f)
        val zX = log2((usableW / tileBasePx) / dx)
        val zY = log2((usableH / tileBasePx) / dy)
        val bestZoom = minOf(zX, zY).toFloat().coerceIn(5.5f, 17.5f)
        return Triple(centerLat, centerLon, bestZoom)
    }

    fun peekCachedTile(zoom: Int, x: Int, y: Int, style: DrivingMapStyle): Bitmap? {
        val clampedZ = zoom.coerceIn(3, 20)
        val maxTile = 1 shl clampedZ
        if (y < 0 || y >= maxTile) return null
        val wrappedX = ((x % maxTile) + maxTile) % maxTile
        return cache.get("${style.id}_${clampedZ}_${wrappedX}_$y")
    }

    fun getTileOrFetch(zoom: Int, x: Int, y: Int, style: DrivingMapStyle): Bitmap? {
        val clampedZ = zoom.coerceIn(3, 20)
        val maxTile = 1 shl clampedZ
        if (y < 0 || y >= maxTile) return null
        val wrappedX = ((x % maxTile) + maxTile) % maxTile
        val key = "${style.id}_${clampedZ}_${wrappedX}_$y"
        cache.get(key)?.let { return it }

        synchronized(inFlight) {
            if (!inFlight.add(key)) return null
        }
        scope.launch {
            val server = ((wrappedX + y) and 3)
            val urls = when (style) {
                DrivingMapStyle.GOOGLE_ROAD -> listOf(
                    "https://mt$server.google.com/vt/lyrs=m&hl=vi&gl=vn&scale=2&x=$wrappedX&y=$y&z=$clampedZ",
                    "https://mt$server.google.com/vt/lyrs=m&hl=vi&x=$wrappedX&y=$y&z=$clampedZ"
                )
                DrivingMapStyle.GOOGLE_TRAFFIC -> listOf(
                    "https://mt$server.google.com/vt/lyrs=m,traffic&hl=vi&gl=vn&scale=2&x=$wrappedX&y=$y&z=$clampedZ",
                    "https://mt$server.google.com/vt/lyrs=m&hl=vi&gl=vn&scale=2&x=$wrappedX&y=$y&z=$clampedZ"
                )
                DrivingMapStyle.GOOGLE_HYBRID -> listOf(
                    "https://mt$server.google.com/vt/lyrs=y&hl=vi&gl=vn&scale=2&x=$wrappedX&y=$y&z=$clampedZ",
                    "https://mt$server.google.com/vt/lyrs=y&hl=vi&x=$wrappedX&y=$y&z=$clampedZ"
                )
                DrivingMapStyle.DARK_NAV -> listOf(
                    // Bản đồ tối của CARTO nay đòi khóa API, nên dùng bản đồ thường rồi đổi sang màu ban đêm.
                    "https://mt$server.google.com/vt/lyrs=m&hl=vi&scale=2&x=$wrappedX&y=$y&z=$clampedZ"
                )
            }
            var bmp: Bitmap? = null
            for (u in urls) {
                bmp = runCatching {
                    val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 6000
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15; SM-F731B) AppleWebKit/537.36 PixdeskMaps/1.0.9")
                    }
                    if (conn.responseCode == 200) {
                        val decoded = conn.inputStream.use { BitmapFactory.decodeStream(it, null, opaqueTile) }
                        conn.disconnect()
                        decoded
                    } else {
                        conn.disconnect()
                        null
                    }
                }.getOrNull()
                if (bmp != null) break
            }
            if (style == DrivingMapStyle.DARK_NAV) bmp = bmp?.let { day -> runCatching { nightTile(day) }.getOrNull() }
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
