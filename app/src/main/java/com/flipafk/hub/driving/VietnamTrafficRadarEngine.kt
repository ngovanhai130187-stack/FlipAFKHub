package com.flipafk.hub.driving

import com.flipafk.hub.model.DrivingVehicleType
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
    val priority: Int,
    val isCriticalSafety: Boolean = false
) {
    SPEED_CAMERA("Camera phạt nguội", "CAM", "camera phạt nguội", 280, 10, false),
    TRAFFIC_LIGHT("Đèn xanh đèn đỏ", "ĐÈN", "đèn giao thông", 150, 9, false),
    JUNCTION("Giao lộ", "W.205", "giao lộ", 130, 6, false),
    NO_CARS("Cấm xe ô tô", "P.103a", "biển cấm ô tô", 120, 10, true),
    NO_MOTORBIKES("Cấm xe máy", "P.104", "biển cấm xe máy", 100, 10, true),
    NO_TRUCKS("Cấm xe tải", "P.106a", "biển cấm xe tải", 150, 10, true),
    HEIGHT_WEIGHT_LIMIT("Giới hạn tải trọng / chiều cao", "P.115", "biển giới hạn tải trọng chiều cao", 140, 10, true),
    NO_STOP_PARK("Cấm dừng & đỗ xe", "P.130", "biển cấm dừng đỗ", 90, 8, false),
    NO_PARKING("Cấm đỗ xe", "P.131a", "biển cấm đỗ xe", 80, 6, false),
    NO_ENTRY("Cấm đi ngược chiều", "P.102", "biển cấm đi ngược chiều", 120, 10, true),
    NO_LEFT_TURN("Cấm rẽ trái", "P.123a", "biển cấm rẽ trái", 95, 8, false),
    NO_UTURN("Cấm quay đầu", "P.124a", "biển cấm quay đầu", 90, 7, false),
    NO_OVERTAKING("Cấm vượt", "P.125", "biển cấm vượt", 110, 7, false),
    SCHOOL_ZONE("Khu vực trường học", "W.225", "khu vực trường học", 130, 8, false),
    STOP_SIGN("Dừng lại STOP", "R.122", "biển dừng lại STOP", 100, 10, true),
    GIVE_WAY("Nhường đường", "W.208", "biển nhường đường", 80, 5, false),
    PEDESTRIAN_CROSSING("Người đi bộ sang đường", "W.224", "vạch người đi bộ", 80, 6, false),
    RAILWAY_CROSSING("Giao nhau đường sắt", "W.210", "đường sắt phía trước", 200, 10, true),
    SPEED_BUMP("Gờ giảm tốc", "W.221b", "gờ giảm tốc", 70, 5, false),
    SHARP_TURN("Chỗ ngoặt nguy hiểm", "W.201", "khúc cua gấp", 120, 8, false),
    STEEP_DESCENT("Dốc xuống nguy hiểm", "W.219", "dốc xuống nguy hiểm", 150, 9, true),
    ROUNDABOUT("Vòng xuyến", "R.303", "vòng xuyến", 110, 5, false),
    SPEED_LIMIT_SIGN("Giới hạn tốc độ", "P.127", "biển tốc độ tối đa", 160, 8, false),
    HOSPITAL_ZONE("Khu vực bệnh viện", "I.425", "khu vực bệnh viện", 90, 3, false),
    FUEL_STATION("Trạm xăng dầu", "I.427", "trạm xăng dầu", 100, 2, false)
}

data class TrafficHazardPoint(
    val id: String,
    val type: TrafficHazardType,
    val name: String,
    val lat: Double,
    val lon: Double,
    val speedLimitKmh: Int? = null,
    val distanceMeters: Int = 0,
    /** "Ngã ba", "Ngã tư", "Vòng xuyến"… khi điểm này nằm tại một giao lộ có trong bản đồ. */
    val junctionLabel: String = "",
    /** Góc các lối đi tiếp tại giao lộ, xem [JunctionAhead.exits]. */
    val junctionExits: List<Float> = emptyList()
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
 * - Giao lộ và đèn được đối chiếu với đường xe sắp đi ([RoadNetworkEngine]) để không báo nhầm đường khác.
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
    @Volatile private var cachedSourceLabel: String = "Đang tải dữ liệu bản đồ"
    @Volatile private var lastHeadingDeg: Float = 0f
    @Volatile private var activeVehicleType: DrivingVehicleType = DrivingVehicleType.CAR
    @Volatile private var lastSimulatedHazards: List<TrafficHazardPoint>? = null
    @Volatile private var lastKnownLat: Double = 0.0
    @Volatile private var lastKnownLon: Double = 0.0

    fun setActiveVehicleType(vehicleType: DrivingVehicleType) {
        if (activeVehicleType == vehicleType) return
        activeVehicleType = vehicleType
        val lat = lastKnownLat
        val lon = lastKnownLon
        if (lat != 0.0 || lon != 0.0) {
            val sim = lastSimulatedHazards
            if (sim != null) {
                injectSimulatedSnapshot(lat, lon, lastHeadingDeg, cachedRoadName, cachedRoadMaxSpeed, sim)
            } else {
                recomputeDistances(lat, lon)
            }
        }
    }

    /**
     * Lọc chính xác biển báo áp dụng cho từng loại xe đang di chuyển theo QCVN 41:2019/BGTVT:
     * - Xe máy: bỏ qua Cấm ô tô, Cấm xe tải, Giới hạn tải trọng/chiều cao, Cấm đỗ ô tô, Cấm ô tô vượt!
     * - Ô tô con: bỏ qua Cấm xe máy, Cấm xe tải, Tải trọng xe tải nặng.
     * - SUV gầm cao: như Ô tô con + nhắc thêm Giới hạn chiều cao cầu/hầm.
     * - Xe tải: cảnh báo đầy đủ Cấm xe tải, Tải trọng/chiều cao, Dốc xuống nguy hiểm, và bỏ qua Cấm xe máy.
     */
    fun isRelevantForVehicle(type: TrafficHazardType, vehicle: DrivingVehicleType = activeVehicleType): Boolean {
        return when (vehicle) {
            DrivingVehicleType.MOTORBIKE -> when (type) {
                TrafficHazardType.NO_CARS,
                TrafficHazardType.NO_TRUCKS,
                TrafficHazardType.HEIGHT_WEIGHT_LIMIT,
                TrafficHazardType.NO_STOP_PARK,
                TrafficHazardType.NO_PARKING,
                TrafficHazardType.NO_OVERTAKING -> false
                else -> true
            }
            DrivingVehicleType.CAR -> when (type) {
                TrafficHazardType.NO_MOTORBIKES,
                TrafficHazardType.NO_TRUCKS,
                TrafficHazardType.HEIGHT_WEIGHT_LIMIT -> false
                else -> true
            }
            DrivingVehicleType.SUV -> when (type) {
                TrafficHazardType.NO_MOTORBIKES,
                TrafficHazardType.NO_TRUCKS -> false
                else -> true
            }
            DrivingVehicleType.TRUCK -> when (type) {
                TrafficHazardType.NO_MOTORBIKES -> false
                else -> true
            }
            DrivingVehicleType.ARROW -> when (type) {
                TrafficHazardType.NO_MOTORBIKES,
                TrafficHazardType.NO_TRUCKS,
                TrafficHazardType.HEIGHT_WEIGHT_LIMIT -> false
                else -> true
            }
        }
    }

    /**
     * Chỉ đọc giọng nói tự động cho các cảnh báo THỰC SỰ QUAN TRỌNG, loại bỏ hoàn toàn rác/spam đô thị
     * (không tự đọc Trạm xăng, Bệnh viện, Nhường đường vặt, Vòng xuyến đã có dẫn đường, hay gờ/vạch khi đi chậm!).
     */
    fun shouldAutoSpeakHazard(
        pt: TrafficHazardPoint,
        vehicle: DrivingVehicleType = activeVehicleType,
        currentSpeedKmh: Int = 30
    ): Boolean {
        if (!isRelevantForVehicle(pt.type, vehicle)) return false
        return when (pt.type) {
            TrafficHazardType.FUEL_STATION,
            TrafficHazardType.HOSPITAL_ZONE,
            TrafficHazardType.GIVE_WAY,
            TrafficHazardType.ROUNDABOUT -> false
            TrafficHazardType.PEDESTRIAN_CROSSING -> currentSpeedKmh >= 30
            TrafficHazardType.JUNCTION -> currentSpeedKmh >= 20
            TrafficHazardType.SPEED_BUMP -> vehicle != DrivingVehicleType.MOTORBIKE && currentSpeedKmh >= 32
            TrafficHazardType.NO_PARKING -> currentSpeedKmh in 5..35
            else -> true
        }
    }

    /** Bán kính cảnh báo thực tế tự động điều chỉnh theo quãng phanh của từng loại xe (Xe tải báo sớm +35%, Xe máy gọn hơn!). */
    fun effectiveAlertRadiusMeters(type: TrafficHazardType, vehicle: DrivingVehicleType = activeVehicleType): Int {
        return (type.alertRadiusMeters * vehicle.alertLeadMultiplier).roundToInt().coerceIn(45, 360)
    }

    fun updateLocation(
        lat: Double,
        lon: Double,
        bearingDegrees: Float? = null,
        forceRefresh: Boolean = false
    ) {
        if (lat == 0.0 && lon == 0.0) return
        lastKnownLat = lat
        lastKnownLon = lon
        lastSimulatedHazards = null
        if (bearingDegrees != null && bearingDegrees.isFinite()) {
            lastHeadingDeg = ((bearingDegrees % 360f) + 360f) % 360f
        }
        recomputeDistances(lat, lon)
        RoadNetworkEngine.update(lat, lon) { recomputeDistances(lastKnownLat, lastKnownLon) }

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

    /**
     * Tạo câu cảnh báo Tiếng Việt NGẮN GỌN, DỄ NGHE, TÙY BIẾN THEO ĐÚNG LOẠI XE ĐANG DI CHUYỂN
     * (Ô tô con · Xe máy · Xe tải · SUV · Mũi tên) — tránh đọc dài dòng gây rối tài xế!
     */
    fun buildProximityVoicePrompt(
        pt: TrafficHazardPoint,
        fallbackLimitKmh: Int = 50,
        vehicle: DrivingVehicleType = activeVehicleType
    ): String {
        val dist = pt.distanceMeters.coerceAtLeast(15)
        val rounded = when {
            dist <= 25 -> 20
            dist <= 38 -> 30
            dist <= 58 -> 50
            dist <= 95 -> ((dist + 5) / 10) * 10
            else -> ((dist + 25) / 50) * 50
        }
        val lim = pt.speedLimitKmh ?: fallbackLimitKmh
        return when (pt.type) {
            TrafficHazardType.NO_MOTORBIKES ->
                "Xe máy chú ý, phía trước $rounded mét cấm xe máy."
            TrafficHazardType.NO_CARS -> when (vehicle) {
                DrivingVehicleType.TRUCK -> "Xe tải chú ý, phía trước $rounded mét cấm ô tô."
                else -> "Ô tô chú ý, phía trước $rounded mét cấm ô tô."
            }
            TrafficHazardType.NO_TRUCKS ->
                "Cảnh báo xe tải, phía trước $rounded mét cấm xe tải."
            TrafficHazardType.HEIGHT_WEIGHT_LIMIT -> when (vehicle) {
                DrivingVehicleType.TRUCK -> "Xe tải chú ý, $rounded mét nữa giới hạn tải trọng và chiều cao."
                DrivingVehicleType.SUV -> "Xe gầm cao chú ý chiều cao cầu phía trước $rounded mét."
                else -> "Phía trước $rounded mét có giới hạn chiều cao."
            }
            TrafficHazardType.TRAFFIC_LIGHT -> if (pt.junctionLabel.isNotBlank()) {
                "Phía trước $rounded mét là ${pt.junctionLabel.lowercase()} có đèn tín hiệu."
            } else when (vehicle) {
                DrivingVehicleType.TRUCK -> "Còn $rounded mét tới đèn giao thông, xe tải giảm tốc sớm."
                DrivingVehicleType.MOTORBIKE -> "Còn $rounded mét tới đèn giao thông, chú ý giảm ga."
                else -> "Phía trước $rounded mét tới đèn giao thông."
            }
            TrafficHazardType.JUNCTION ->
                "Phía trước $rounded mét là ${pt.junctionLabel.ifBlank { "giao lộ" }.lowercase()}, chú ý quan sát."
            TrafficHazardType.NO_STOP_PARK -> when (vehicle) {
                DrivingVehicleType.TRUCK -> "Phía trước $rounded mét cấm dừng đỗ xe tải."
                else -> "Phía trước $rounded mét cấm dừng và đỗ xe."
            }
            TrafficHazardType.NO_PARKING ->
                "Phía trước $rounded mét cấm đỗ xe."
            TrafficHazardType.NO_ENTRY ->
                "Chú ý, $rounded mét nữa cấm đi ngược chiều."
            TrafficHazardType.NO_LEFT_TURN ->
                "Phía trước $rounded mét cấm rẽ trái."
            TrafficHazardType.NO_UTURN ->
                "Phía trước $rounded mét cấm quay đầu."
            TrafficHazardType.NO_OVERTAKING -> when (vehicle) {
                DrivingVehicleType.TRUCK -> "Phía trước $rounded mét cấm vượt, xe tải giữ làn phải."
                else -> "Phía trước $rounded mét cấm vượt xe."
            }
            TrafficHazardType.SPEED_CAMERA -> when (vehicle) {
                DrivingVehicleType.MOTORBIKE -> "Phía trước $rounded mét có camera phạt nguội, đi đúng làn xe máy."
                DrivingVehicleType.TRUCK -> "Phía trước $rounded mét có camera phạt nguội, xe tải giữ dưới $lim."
                else -> "Phía trước $rounded mét có camera phạt nguội, tốc độ tối đa $lim."
            }
            TrafficHazardType.SPEED_LIMIT_SIGN -> when (vehicle) {
                DrivingVehicleType.MOTORBIKE -> "Tốc độ tối đa $lim ki lô mét trên giờ."
                DrivingVehicleType.TRUCK -> "Xe tải chú ý, giới hạn tốc độ $lim."
                else -> "Phía trước giới hạn tốc độ $lim."
            }
            TrafficHazardType.SCHOOL_ZONE ->
                "Phía trước $rounded mét khu vực trường học, giảm tốc độ."
            TrafficHazardType.PEDESTRIAN_CROSSING ->
                "Phía trước $rounded mét có người đi bộ sang đường."
            TrafficHazardType.STOP_SIGN ->
                "Phía trước $rounded mét có biển dừng lại."
            TrafficHazardType.RAILWAY_CROSSING -> when (vehicle) {
                DrivingVehicleType.TRUCK -> "Xe tải chú ý, $rounded mét nữa giao đường sắt, giảm tốc sớm."
                else -> "Phía trước $rounded mét giao nhau đường sắt, chú ý quan sát."
            }
            TrafficHazardType.SPEED_BUMP ->
                "Phía trước $rounded mét có gờ giảm tốc."
            TrafficHazardType.SHARP_TURN -> when (vehicle) {
                DrivingVehicleType.TRUCK -> "Phía trước $rounded mét cua gấp, xe tải giảm tốc trước khi vào cua."
                DrivingVehicleType.MOTORBIKE -> "Phía trước $rounded mét cua gấp, giảm ga giữ tay lái."
                else -> "Phía trước $rounded mét khúc cua gấp, giảm tốc độ."
            }
            TrafficHazardType.STEEP_DESCENT -> when (vehicle) {
                DrivingVehicleType.TRUCK -> "Xe tải chú ý, phía trước $rounded mét dốc xuống, về số thấp."
                DrivingVehicleType.MOTORBIKE -> "Phía trước dốc xuống, giữ phanh đều tay."
                else -> "Phía trước dốc xuống nguy hiểm, giảm tốc độ."
            }
            TrafficHazardType.ROUNDABOUT ->
                "Phía trước $rounded mét tới vòng xuyến."
            TrafficHazardType.GIVE_WAY ->
                "Phía trước $rounded mét cần nhường đường."
            TrafficHazardType.HOSPITAL_ZONE ->
                "Qua khu vực bệnh viện, hạn chế bấm còi."
            TrafficHazardType.FUEL_STATION ->
                "Phía trước có trạm xăng dầu."
        }
    }

    /** Câu nhắc quá tốc độ ngắn gọn, lịch sự, riêng cho từng loại phương tiện. */
    fun buildOverspeedVoicePrompt(
        speedKmh: Int,
        limitKmh: Int,
        vehicle: DrivingVehicleType = activeVehicleType
    ): String = when (vehicle) {
        DrivingVehicleType.MOTORBIKE -> "Xe máy đang chạy $speedKmh, vượt mức $limitKmh. Giảm ga nhẹ nhé."
        DrivingVehicleType.TRUCK -> "Xe tải vượt tốc độ $speedKmh trên $limitKmh. Giảm tốc an toàn."
        DrivingVehicleType.SUV -> "Xe đang chạy $speedKmh, quá giới hạn $limitKmh. Giảm tốc độ."
        else -> "Đang chạy $speedKmh, vượt giới hạn $limitKmh. Vui lòng giảm tốc."
    }

    private fun isAheadOfVehicle(lat: Double, lon: Double, headingDeg: Float, pt: TrafficHazardPoint): Boolean {
        if (pt.distanceMeters < 10) return false
        val bearingToPt = bearingDegrees(lat, lon, pt.lat, pt.lon)
        val diff = kotlin.math.abs(((bearingToPt - headingDeg + 540f) % 360f) - 180f)
        return diff <= 76f
    }

    private fun selectActiveProximityAlert(upcoming: List<TrafficHazardPoint>): TrafficHazardPoint? {
        val vehicle = activeVehicleType
        val inRange = upcoming.filter { pt ->
            val radius = effectiveAlertRadiusMeters(pt.type, vehicle)
            pt.distanceMeters in 10..radius &&
                pt.type != TrafficHazardType.FUEL_STATION &&
                pt.type != TrafficHazardType.HOSPITAL_ZONE &&
                pt.type != TrafficHazardType.GIVE_WAY &&
                isRelevantForVehicle(pt.type, vehicle)
        }
        if (inRange.isEmpty()) return null
        val urgentNear = inRange.filter { it.distanceMeters <= (48 * vehicle.alertLeadMultiplier).roundToInt() || it.type.isCriticalSafety }
        if (urgentNear.isNotEmpty()) {
            return urgentNear.minWithOrNull(compareByDescending<TrafficHazardPoint> { it.type.priority }.thenBy { it.distanceMeters })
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
        lastKnownLat = lat
        lastKnownLon = lon
        lastSimulatedHazards = simulatedHazards
        lastHeadingDeg = ((headingDeg % 360f) + 360f) % 360f
        cachedRoadName = roadName
        if (roadMaxSpeed != null) cachedRoadMaxSpeed = roadMaxSpeed
        val vehicle = activeVehicleType
        val measured = simulatedHazards
            .filter { isRelevantForVehicle(it.type, vehicle) }
            .map { pt -> pt.copy(distanceMeters = haversineMeters(lat, lon, pt.lat, pt.lon).roundToInt()) }
            .sortedBy { it.distanceMeters }
        val ahead = measured.filter { isAheadOfVehicle(lat, lon, lastHeadingDeg, it) }
        val upcoming = ahead.filter {
            it.distanceMeters <= 450 &&
                it.type != TrafficHazardType.FUEL_STATION &&
                it.type != TrafficHazardType.HOSPITAL_ZONE
        }.take(5)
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
            sourceLabel = "Mô phỏng ${vehicle.shortLabel} · Lọc biển chuẩn VN"
        )
    }

    private fun currentRoadAhead(lat: Double, lon: Double): RoadAhead? {
        val nav = DrivingRouteEngine.state.value
        val route = if (nav.isRouteActive && !nav.isDemoSimulating) nav.routePolyline else emptyList()
        return RoadNetworkEngine.map.value?.ahead(lat, lon, lastHeadingDeg, route)
    }

    /**
     * Thêm giao lộ trên đường xe sắp đi và gộp các đèn của cùng một giao lộ thành một điểm.
     * Khi đã biết đường xe sắp đi thì bỏ đèn nằm trên đường khác.
     */
    internal fun mergeWithJunctions(points: List<TrafficHazardPoint>, ahead: RoadAhead?): List<TrafficHazardPoint> {
        val map = RoadNetworkEngine.map.value
        if (ahead == null || map == null) return points
        return mergeWithJunctions(points, ahead, map)
    }

    internal fun mergeWithJunctions(points: List<TrafficHazardPoint>, ahead: RoadAhead, map: RoadMap): List<TrafficHazardPoint> {
        val junctions = ahead.junctions.filter { it.isImportant }.map {
            val at = map.toLatLng(it.junction.center)
            val light = it.junction.hasTrafficLight
            TrafficHazardPoint(
                id = it.junction.id,
                type = when {
                    light -> TrafficHazardType.TRAFFIC_LIGHT
                    it.junction.roundabout -> TrafficHazardType.ROUNDABOUT
                    else -> TrafficHazardType.JUNCTION
                },
                name = listOf(it.junction.label + if (light) " có đèn tín hiệu" else "", it.crossRoadName)
                    .filter(String::isNotBlank).joinToString(" · "),
                lat = at.lat,
                lon = at.lon,
                distanceMeters = it.distanceMeters,
                junctionLabel = it.junction.label,
                junctionExits = it.exits
            )
        }
        val others = points.filter { point ->
            if (point.type != TrafficHazardType.TRAFFIC_LIGHT) return@filter true
            val at = map.toGround(point.lat, point.lon)
            ahead.distanceFromPath(at) <= 25f && ahead.junctions.none { it.junction.hasTrafficLight && it.junction.center.distanceTo(at) <= 60f }
        }
        return (others + junctions).sortedBy { it.distanceMeters }
    }

    private fun recomputeDistances(lat: Double, lon: Double) {
        val vehicle = activeVehicleType
        val merged = cachedOsmHazards
            .filter { isRelevantForVehicle(it.type, vehicle) }
            .distinctBy { "${it.type.name}_${(it.lat * 1000).roundToInt()}_${(it.lon * 1000).roundToInt()}" }
            .map { pt -> pt.copy(distanceMeters = haversineMeters(lat, lon, pt.lat, pt.lon).roundToInt()) }
            .filter { it.distanceMeters <= 3500 }
            .sortedBy { it.distanceMeters }

        val forwardPool = if (lastHeadingDeg != 0f) {
            merged.filter { isAheadOfVehicle(lat, lon, lastHeadingDeg, it) }
        } else {
            merged
        }
        val ahead = currentRoadAhead(lat, lon)
        val upcoming = mergeWithJunctions(forwardPool, ahead).filter {
            it.distanceMeters <= 450 &&
                it.type != TrafficHazardType.FUEL_STATION &&
                it.type != TrafficHazardType.HOSPITAL_ZONE &&
                it.type != TrafficHazardType.GIVE_WAY
        }.take(5)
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
            detectedRoadName = ahead?.way?.name?.ifBlank { null } ?: cachedRoadName,
            // Đã biết đúng con đường đang chạy thì chỉ tin số liệu của con đường đó.
            detectedRoadMaxSpeedKmh = if (ahead?.way != null) ahead.way.maxSpeedKmh else cachedRoadMaxSpeed,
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
        cachedSourceLabel = "Dữ liệu đã tải trước (Offline)"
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
                val motorcarTag = tags.optString("motorcar", "").lowercase()
                val motorcycleTag = tags.optString("motorcycle", "").lowercase()
                val hgvTag = tags.optString("hgv", "").lowercase()
                val maxHeightTag = tags.optString("maxheight", "")
                val maxWeightTag = tags.optString("maxweight", "")
                val calming = tags.optString("traffic_calming", "")
                val labelName = tags.optString("name", "")
                val nodeMaxSpeed = Regex("(\\d{2,3})").find(
                    tags.optString("maxspeed", "").ifBlank { trafficSign }
                )?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 20..120 }
                val idStr = el.optLong("id", i.toLong()).toString()

                when {
                    trafficSignLower.contains("106") || hgvTag == "no" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p106_$idStr",
                                type = TrafficHazardType.NO_TRUCKS,
                                name = labelName.ifBlank { "Biển Cấm xe ô tô tải (P.106a)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("104") || motorcycleTag == "no" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p104_$idStr",
                                type = TrafficHazardType.NO_MOTORBIKES,
                                name = labelName.ifBlank { "Biển Cấm xe máy (P.104)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("103") || motorcarTag == "no" -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p103_$idStr",
                                type = TrafficHazardType.NO_CARS,
                                name = labelName.ifBlank { "Biển Cấm xe ô tô (P.103a)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("115") || trafficSignLower.contains("117") || maxHeightTag.isNotBlank() || maxWeightTag.isNotBlank() -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p115_$idStr",
                                type = TrafficHazardType.HEIGHT_WEIGHT_LIMIT,
                                name = labelName.ifBlank { "Giới hạn tải trọng / chiều cao (P.115)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("125") || trafficSignLower.contains("overtaking") -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "p125_$idStr",
                                type = TrafficHazardType.NO_OVERTAKING,
                                name = labelName.ifBlank { "Biển Cấm vượt (P.125)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
                    trafficSignLower.contains("219") -> {
                        hazards.add(
                            TrafficHazardPoint(
                                id = "w219_$idStr",
                                type = TrafficHazardType.STEEP_DESCENT,
                                name = labelName.ifBlank { "Dốc xuống nguy hiểm (W.219)" },
                                lat = nLat,
                                lon = nLon
                            )
                        )
                    }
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
