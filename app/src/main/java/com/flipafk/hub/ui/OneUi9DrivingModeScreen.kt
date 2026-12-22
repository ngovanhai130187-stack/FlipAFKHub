package com.flipafk.hub.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.driving.DrivingHudOverlayController
import com.flipafk.hub.driving.DrivingMapStyle
import com.flipafk.hub.driving.DrivingMapTileCache
import com.flipafk.hub.driving.DrivingNavigationSnapshot
import com.flipafk.hub.driving.DrivingRouteEngine
import com.flipafk.hub.driving.PlaceSearchResult
import com.flipafk.hub.driving.RouteLatLng
import com.flipafk.hub.driving.TrafficHazardPoint
import com.flipafk.hub.driving.TrafficHazardType
import com.flipafk.hub.driving.TrafficRadarSnapshot
import com.flipafk.hub.driving.VietnamTrafficRadarEngine
import com.flipafk.hub.model.DrivingVehicleType
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.driving.Cute3dVehiclePreviewBadge
import com.flipafk.hub.ui.driving.VIETNAM_QCVN_ROAD_SIGNS
import com.flipafk.hub.ui.driving.VnRoadSignGraphic
import com.flipafk.hub.ui.driving.VnRoadSignItem
import com.flipafk.hub.ui.driving.VnSignGroup
import com.flipafk.hub.ui.driving.VnSignVisualType
import com.flipafk.hub.ui.driving.buildVehicleAwareSignVoice
import com.flipafk.hub.ui.driving.drawCute3dVehicleOnMap
import com.flipafk.hub.ui.driving.mapHazardToVisual
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class TrafficLightPhase(
    val title: String,
    val shortLabel: String,
    val color: Color,
    val durationSec: Int,
    val ruleSummary: String,
    val voiceAnnouncement: String
) {
    RED(
        title = "Đèn Đỏ — Dừng lại",
        shortLabel = "Đỏ",
        color = Color(0xFFEF4444),
        durationSec = 12,
        ruleSummary = "Dừng xe trước vạch dừng. Chỉ rẽ phải khi có đèn mũi tên xanh hoặc biển phụ cho phép.",
        voiceAnnouncement = "Đèn đỏ. Vui lòng dừng lại trước vạch kẻ đường. Chỉ rẽ phải khi có biển phụ hoặc đèn mũi tên xanh cho phép."
    ),
    YELLOW(
        title = "Đèn Vàng — Giảm tốc & Dừng",
        shortLabel = "Vàng",
        color = Color(0xFFF59E0B),
        durationSec = 3,
        ruleSummary = "Phải dừng lại trước vạch dừng. Nếu đã đi quá vạch dừng thì tiếp tục di chuyển an toàn.",
        voiceAnnouncement = "Đèn vàng. Hãy giảm tốc độ và dừng lại trước vạch dừng. Nếu xe đã vượt qua vạch dừng, hãy tiếp tục đi qua giao lộ an toàn."
    ),
    GREEN(
        title = "Đèn Xanh — Được phép đi",
        shortLabel = "Xanh",
        color = Color(0xFF22C55E),
        durationSec = 15,
        ruleSummary = "Được phép di chuyển. Chú ý quan sát người đi bộ và xe rẽ tại ngã tư.",
        voiceAnnouncement = "Đèn xanh. Bạn được phép di chuyển. Hãy quan sát kỹ người đi bộ và các phương tiện cắt ngang tại giao lộ."
    )
}

private data class DrivingHudProximityAlert(
    val id: String,
    val visualType: VnSignVisualType,
    val badgeText: String,
    val code: String,
    val title: String,
    val subtitle: String,
    val distanceMeters: Int,
    val alertRadiusMeters: Int,
    val voicePrompt: String,
    val isSimulatedTest: Boolean = false
)

private data class DrivingQuickDestination(
    val id: String,
    val label: String,
    val subLabel: String,
    val icon: ImageVector,
    val accent: Color,
    val query: String,
    val isSavedPlace: Boolean = false
)

private val SPEED_LIMIT_PRESETS = listOf(40, 50, 60, 70, 80, 90, 100, 120)

/**
 * Chế độ Hỗ trợ Lái xe One UI 9 Pro (V1.0.1 — Đã bỏ hoàn toàn Trợ lý Gemini):
 * - Bảng chỉ dẫn 20 biển báo giao thông Việt Nam chuẩn QCVN (Cấm, Nguy hiểm, Tốc độ, Camera phạt nguội, Hiệu lệnh)
 * - Mô phỏng & hướng dẫn Đèn tín hiệu giao thông (Đỏ / Vàng / Xanh + đếm ngược)
 * - Người đọc giọng nói Tiếng Việt trực tiếp (Android TextToSpeech `vi-VN`) đọc cảnh báo tốc độ, biển báo & đèn giao thông!
 * - Đồng hồ tốc độ GPS thực tế + nút tăng/giảm (− / +) giới hạn tốc độ (không thanh kéo trượt)
 * - Chỉ đường nhanh Google Maps + Trình phát nhạc gọn đẹp + Gọi điện thoại rảnh tay
 * - Hoạt động mượt trên cả Màn hình trong, Màn hình ngoài Flex Window (720×748) và Màn hình rời DeX!
 */
@Composable
fun OneUi9DrivingModeScreen(
    settings: PixdeskSettings,
    quickActions: QuickActionsController,
    targetDisplayId: Int = Display.DEFAULT_DISPLAY,
    isCompactCover: Boolean = false,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onOpenLilyAi: (() -> Unit)? = null,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val toggleState by QuickActionsController.stateFlow.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val radarState by VietnamTrafficRadarEngine.state.collectAsState()
    val navState by DrivingRouteEngine.state.collectAsState()
    val tileTick by DrivingMapTileCache.tileTick.collectAsState()
    val isFloatingHudRunning by DrivingHudOverlayController.isRunningFlow.collectAsState()

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var destinationInput by remember { mutableStateOf("") }
    var btCarConnected by remember { mutableStateOf(isBluetoothAudioConnected(context)) }
    var showPlacesDialog by remember { mutableStateOf(false) }
    var drivingTab by remember { mutableIntStateOf(0) } // 0 = Bản đồ & Lộ trình, 1 = Biển báo & Đèn, 2 = Nhạc & Nhanh
    var mapZoomFloat by remember { mutableFloatStateOf(16.5f) }
    var cameraLat by remember { mutableDoubleStateOf(navState.currentLat) }
    var cameraLon by remember { mutableDoubleStateOf(navState.currentLon) }
    var followMyLocation by remember { mutableStateOf(true) }
    var isFullscreenMap by remember { mutableStateOf(false) }
    var mapViewportSize by remember { mutableStateOf(IntSize(720, 720)) }
    var mapStyle by remember { mutableStateOf(DrivingMapStyle.GOOGLE_ROAD) }
    var is3dPerspective by remember { mutableStateOf(false) }
    var headingUpMode by remember { mutableStateOf(false) }
    var showRouteSteps by remember { mutableStateOf(false) }
    var isLocationServiceEnabled by remember { mutableStateOf(isDeviceLocationEnabled(context)) }
    var hasAutoRequestedPerm by remember { mutableStateOf(false) }
    var snappedFirstRealFix by remember { mutableStateOf(false) }
    var lastHandledRouteFitVer by remember { mutableLongStateOf(0L) }

    // Trạng thái Người đọc Tiếng Việt (TextToSpeech)
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }
    var lastSpokenText by remember { mutableStateOf("Sẵn sàng dẫn đường giọng nói theo lộ trình, biển báo, đèn giao thông & tên đường.") }

    // Trạng thái Đồng hồ tốc độ GPS & Cảnh báo quá tốc độ
    var hasLocationPermission by remember {
        mutableStateOf(hasFineOrCoarseLocationPermission(context))
    }
    var gpsActive by remember { mutableStateOf(hasFineOrCoarseLocationPermission(context)) }
    var gpsSpeedKmh by remember { mutableIntStateOf(0) }
    var manualTestSpeedKmh by remember { mutableIntStateOf(0) }
    var lastOverSpeedVoiceAtMs by remember { mutableLongStateOf(0L) }

    // Trạng thái Đèn tín hiệu giao thông
    var activeLight by remember { mutableStateOf(TrafficLightPhase.GREEN) }
    var lightAutoCycle by remember { mutableStateOf(false) }
    var lightSecondsLeft by remember { mutableIntStateOf(TrafficLightPhase.GREEN.durationSec) }

    // Trạng thái Bảng chỉ dẫn 46 Biển báo giao thông đường bộ Việt Nam (QCVN 41:2019/BGTVT)
    var selectedSignGroup by remember { mutableStateOf(VnSignGroup.ALL) }
    var signSearchQuery by remember { mutableStateOf("") }
    var selectedSign by remember { mutableStateOf(VIETNAM_QCVN_ROAD_SIGNS.first()) }
    var manualPreviewAlert by remember { mutableStateOf<DrivingHudProximityAlert?>(null) }

    // Tự động tắt banner thử nghiệm cảnh báo sau 8 giây
    LaunchedEffect(manualPreviewAlert?.id) {
        if (manualPreviewAlert != null) {
            delay(8_000L)
            manualPreviewAlert = null
        }
    }

    val voiceEnabled = settings.drivingVoiceEnabled
    val voiceRate = settings.drivingVoiceRate.coerceIn(0.72f, 1.05f)
    val vehicleType = settings.drivingVehicleType
    val activeLimitKmh = radarState.detectedRoadMaxSpeedKmh ?: settings.drivingSpeedLimitKmh.coerceIn(40, 120)
    val speedLimitKmh = settings.drivingSpeedLimitKmh.coerceIn(40, 120)
    val effectiveSpeedKmh = when {
        navState.isDemoSimulating && navState.simulatedSpeedKmh > 0 -> navState.simulatedSpeedKmh
        gpsActive && gpsSpeedKmh > 0 -> gpsSpeedKmh
        else -> manualTestSpeedKmh
    }
    val isOverSpeed = effectiveSpeedKmh >= activeLimitKmh + 3

    // Đồng bộ loại xe đang di chuyển xuống Radar để lọc đúng biển báo & cự ly cảnh báo!
    LaunchedEffect(vehicleType) {
        VietnamTrafficRadarEngine.setActiveVehicleType(vehicleType)
        DrivingHudOverlayController.updateVehicleType(vehicleType)
    }
    val currentRoadLabel = navState.currentStreetName
        .ifBlank { radarState.detectedRoadName }
        .ifBlank { navState.currentAddressLabel }
    val activeHeadingDeg = if (navState.isRouteActive || navState.isDemoSimulating) navState.currentHeadingDeg else radarState.headingDegrees
    val liveUserLat = when {
        navState.isDemoSimulating -> navState.currentLat
        navState.hasRealGpsFix -> navState.currentLat
        radarState.hasGpsFix -> radarState.currentLat
        else -> navState.currentLat
    }
    val liveUserLon = when {
        navState.isDemoSimulating -> navState.currentLon
        navState.hasRealGpsFix -> navState.currentLon
        radarState.hasGpsFix -> radarState.currentLon
        else -> navState.currentLon
    }
    val hasRealLocationFix = navState.hasRealGpsFix || radarState.hasGpsFix

    fun fitFullRouteOnCamera() {
        val pts = mutableListOf<RouteLatLng>()
        pts.addAll(navState.routePolyline)
        if (pts.size < 2 && navState.destinationLat != 0.0 && navState.destinationLon != 0.0) {
            pts.add(RouteLatLng(liveUserLat, liveUserLon))
            pts.add(RouteLatLng(navState.destinationLat, navState.destinationLon))
        }
        val bounds = DrivingMapTileCache.computeRouteCameraBounds(
            points = pts,
            widthPx = mapViewportSize.width.toFloat().coerceAtLeast(320f),
            heightPx = mapViewportSize.height.toFloat().coerceAtLeast(280f)
        )
        if (bounds != null) {
            followMyLocation = false
            is3dPerspective = false
            headingUpMode = false
            cameraLat = bounds.first
            cameraLon = bounds.second
            mapZoomFloat = bounds.third
        }
    }

    // Tự động bám theo vị trí thực tế khi bật Follow, và tự động nhảy ngay khi nhận toạ độ GPS thật đầu tiên!
    LaunchedEffect(liveUserLat, liveUserLon, hasRealLocationFix, followMyLocation, navState.isDemoSimulating) {
        if (hasRealLocationFix && !snappedFirstRealFix) {
            snappedFirstRealFix = true
            cameraLat = liveUserLat
            cameraLon = liveUserLon
            mapZoomFloat = 17.0f
            followMyLocation = true
        } else if (followMyLocation && (hasRealLocationFix || navState.isDemoSimulating)) {
            cameraLat = liveUserLat
            cameraLon = liveUserLon
        }
    }

    // Khi vừa tính xong lộ trình mới -> tự căn khung nhìn thấy cả vị trí hiện tại & điểm đến như Google Maps!
    LaunchedEffect(navState.routeFitVersion) {
        if (navState.routeFitVersion > lastHandledRouteFitVer && navState.isRouteActive) {
            lastHandledRouteFitVer = navState.routeFitVersion
            if (navState.isDemoSimulating) {
                followMyLocation = true
                is3dPerspective = true
                headingUpMode = true
                cameraLat = navState.currentLat
                cameraLon = navState.currentLon
                mapZoomFloat = 17.2f
            } else {
                fitFullRouteOnCamera()
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
        gpsActive = granted
        isLocationServiceEnabled = isDeviceLocationEnabled(context)
        Toast.makeText(
            context,
            if (granted) "Đang định vị GPS vị trí hiện tại..." else "Cần cấp quyền Vị trí để định vị chính xác như Google Maps",
            Toast.LENGTH_SHORT
        ).show()
    }

    // Tự động xin quyền định vị ngay khi mở Chế độ Lái xe để không bị kẹt ở trạng thái 'Chờ GPS'!
    LaunchedEffect(Unit) {
        isLocationServiceEnabled = isDeviceLocationEnabled(context)
        if (!hasLocationPermission && !hasAutoRequestedPerm) {
            hasAutoRequestedPerm = true
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    var lastAutoVoiceSpokenMs by remember { mutableLongStateOf(0L) }
    val speakVietnamese: (String, Boolean) -> Unit = remember(ttsEngine, ttsReady, voiceEnabled, voiceRate) {
        { text, force ->
            val now = System.currentTimeMillis()
            if (force) {
                lastSpokenText = text
                lastAutoVoiceSpokenMs = now
                val engine = ttsEngine
                if (engine != null && ttsReady) {
                    runCatching {
                        engine.setSpeechRate(voiceRate)
                        engine.stop()
                        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pixdesk_drive_${now}")
                    }
                }
            } else if (voiceEnabled) {
                // Chống nói dồn/cắt ngang câu đang đọc: tối thiểu 6.5 giây giữa các cảnh báo tự động thường!
                val engine = ttsEngine
                if (engine != null && ttsReady && !isSpeaking && (now - lastAutoVoiceSpokenMs) >= 6_500L) {
                    lastSpokenText = text
                    lastAutoVoiceSpokenMs = now
                    runCatching {
                        engine.setSpeechRate(voiceRate)
                        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pixdesk_drive_${now}")
                    }
                }
            }
        }
    }

    val speakCriticalSafety: (String) -> Unit = remember(ttsEngine, ttsReady, voiceEnabled, voiceRate) {
        { text ->
            val now = System.currentTimeMillis()
            if (voiceEnabled && (now - lastAutoVoiceSpokenMs) >= 3_200L) {
                lastSpokenText = text
                lastAutoVoiceSpokenMs = now
                val engine = ttsEngine
                if (engine != null && ttsReady) {
                    runCatching {
                        engine.setSpeechRate(voiceRate)
                        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pixdesk_crit_${now}")
                    }
                }
            }
        }
    }

    // Đồng bộ ngay tốc độ giọng đọc mỗi khi tài xế đổi Chậm / Vừa / Nhanh
    LaunchedEffect(ttsEngine, ttsReady, voiceRate) {
        if (ttsReady) {
            runCatching { ttsEngine?.setSpeechRate(voiceRate) }
            DrivingHudOverlayController.updateVoiceRate(voiceRate)
        }
    }

    // Khởi tạo bộ đọc giọng nói Tiếng Việt (vi-VN) chậm rõ, dễ nghe — luôn dispatch trạng thái về Main Thread!
    val uiMainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    DisposableEffect(context) {
        var localTts: TextToSpeech? = null
        localTts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = localTts
                if (engine != null) {
                    val viLocale = Locale("vi", "VN")
                    val res = runCatching { engine.setLanguage(viLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        runCatching { engine.setLanguage(Locale.getDefault()) }
                    }
                    runCatching {
                        engine.setSpeechRate(voiceRate)
                        engine.setPitch(0.98f)
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                uiMainHandler.post { isSpeaking = true }
                            }

                            override fun onDone(utteranceId: String?) {
                                uiMainHandler.post { isSpeaking = false }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                uiMainHandler.post { isSpeaking = false }
                            }
                        })
                    }
                    uiMainHandler.post {
                        ttsEngine = engine
                        ttsReady = true
                    }
                }
            }
        }
        onDispose {
            runCatching {
                localTts?.stop()
                localTts?.shutdown()
            }
            ttsEngine = null
            ttsReady = false
            isSpeaking = false
        }
    }

    // Đọc lời chào thật gọn theo đúng loại xe khi mở Chế độ Lái xe
    LaunchedEffect(ttsReady) {
        if (ttsReady && voiceEnabled) {
            delay(380)
            speakVietnamese(
                "Chế độ lái ${vehicleType.shortLabel} sẵn sàng. Giới hạn $speedLimitKmh.",
                false
            )
        }
    }

    // Lắng nghe định vị đa tầng (Fused + GPS + Network + getCurrentLocation) chuẩn xác như Google Maps!
    DisposableEffect(context, gpsActive, hasLocationPermission, isLocationServiceEnabled) {
        if (!gpsActive || !hasLocationPermission) {
            onDispose { }
        } else {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            var bestLocation: Location? = null
            fun handleFix(location: Location) {
                if (!isBetterLocation(location, bestLocation)) return
                bestLocation = location
                val kmh = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0
                gpsSpeedKmh = kmh
                val bearing = if (location.hasBearing()) location.bearing else null
                val acc = if (location.hasAccuracy()) location.accuracy else 0f
                VietnamTrafficRadarEngine.updateLocation(location.latitude, location.longitude, bearing)
                DrivingRouteEngine.updateLiveGps(
                    lat = location.latitude,
                    lon = location.longitude,
                    bearingDeg = bearing,
                    speedKmh = kmh,
                    accuracyMeters = acc,
                    context = context
                )
            }
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) = handleFix(location)

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            val cancelSignal = startAccurateLocationTracking(context, lm, listener, ::handleFix)
            onDispose {
                runCatching { cancelSignal.cancel() }
                runCatching { lm?.removeUpdates(listener) }
            }
        }
    }

    // Tự động đọc giọng nói hướng dẫn theo lộ trình (rẽ trái, rẽ phải, đi thẳng, vòng xuyến)!
    var lastSpokenNavSeq by remember { mutableLongStateOf(0L) }
    LaunchedEffect(navState.voiceCueSeq, voiceEnabled, ttsReady) {
        if (navState.voiceCueSeq > lastSpokenNavSeq && navState.latestVoiceCue.isNotBlank() && ttsReady) {
            lastSpokenNavSeq = navState.voiceCueSeq
            speakCriticalSafety(navState.latestVoiceCue)
        }
    }

    // HỆ THỐNG CẢNH BÁO GIỌNG NÓI THÔNG MINH THEO TỪNG LOẠI XE — ĐỌC ĐÚNG 1 LẦN MỖI ĐIỂM, KHÔNG SPAM!
    val spokenHazardIds = remember { mutableStateListOf<String>() }
    LaunchedEffect(vehicleType) {
        spokenHazardIds.clear()
    }
    val liveRadarAlert = radarState.activeProximityAlert
    LaunchedEffect(liveRadarAlert?.id, liveRadarAlert?.distanceMeters, voiceEnabled, ttsReady, vehicleType) {
        val pt = liveRadarAlert ?: return@LaunchedEffect
        if (!voiceEnabled || !ttsReady) return@LaunchedEffect
        // Khi xe đang đỗ yên (< 5 km/h và không chạy thử), giữ im lặng không đọc lặp các biển đứng quanh xe!
        if (!navState.isDemoSimulating && effectiveSpeedKmh < 5) return@LaunchedEffect
        if (!VietnamTrafficRadarEngine.shouldAutoSpeakHazard(pt, vehicleType, effectiveSpeedKmh)) return@LaunchedEffect

        val triggerRadius = VietnamTrafficRadarEngine.effectiveAlertRadiusMeters(pt.type, vehicleType)
        if (pt.distanceMeters !in 12..triggerRadius) return@LaunchedEffect

        val uniqueKey = "${vehicleType.id}_${pt.id}"
        if (uniqueKey !in spokenHazardIds) {
            spokenHazardIds.add(uniqueKey)
            if (spokenHazardIds.size > 40) {
                spokenHazardIds.removeAt(0)
            }
            val prompt = VietnamTrafficRadarEngine.buildProximityVoicePrompt(pt, activeLimitKmh, vehicleType)
            if (pt.type.isCriticalSafety) {
                speakCriticalSafety(prompt)
            } else {
                speakVietnamese(prompt, false)
            }
        }
    }

    val displayedProximityAlert: DrivingHudProximityAlert? = remember(manualPreviewAlert, liveRadarAlert, activeLimitKmh, vehicleType) {
        manualPreviewAlert ?: liveRadarAlert?.let { pt ->
            val (vis, badge) = mapHazardToVisual(pt.type, pt.speedLimitKmh)
            DrivingHudProximityAlert(
                id = pt.id,
                visualType = vis,
                badgeText = badge,
                code = pt.type.badgeCode,
                title = pt.name,
                subtitle = when {
                    pt.type == TrafficHazardType.NO_TRUCKS -> "Cảnh báo riêng cho Xe tải · Chú ý chuyển hướng"
                    pt.type == TrafficHazardType.NO_MOTORBIKES -> "Cảnh báo riêng cho Xe máy · Không đi vào"
                    pt.type == TrafficHazardType.NO_CARS -> "Cảnh báo riêng cho Ô tô · Chú ý lộ trình"
                    pt.type == TrafficHazardType.HEIGHT_WEIGHT_LIMIT -> "Kiểm tra chiều cao & tải trọng ${vehicleType.shortLabel}"
                    pt.distanceMeters <= 40 -> "Tập trung lái ${vehicleType.shortLabel} · Chuẩn bị xử lý"
                    pt.type == TrafficHazardType.TRAFFIC_LIGHT -> "Quan sát pha đèn xanh / vàng / đỏ"
                    pt.type == TrafficHazardType.NO_STOP_PARK -> "Không dừng hoặc đỗ xe đoạn này"
                    pt.type == TrafficHazardType.SPEED_CAMERA -> "Giữ tốc độ ≤ ${pt.speedLimitKmh ?: activeLimitKmh} km/h"
                    else -> pt.type.label
                },
                distanceMeters = pt.distanceMeters,
                alertRadiusMeters = VietnamTrafficRadarEngine.effectiveAlertRadiusMeters(pt.type, vehicleType),
                voicePrompt = VietnamTrafficRadarEngine.buildProximityVoicePrompt(pt, activeLimitKmh, vehicleType),
                isSimulatedTest = false
            )
        }
    }

    fun trigger30mAlertPreview(sign: VnRoadSignItem, distanceMeters: Int = 30) {
        val voiceMsg = buildVehicleAwareSignVoice(sign, vehicleType, distanceMeters)
        manualPreviewAlert = DrivingHudProximityAlert(
            id = "preview_${sign.code}_${System.currentTimeMillis()}",
            visualType = sign.visualType,
            badgeText = sign.badgeText,
            code = sign.code,
            title = sign.name,
            subtitle = "${vehicleType.shortLabel} · ${sign.shortHint}",
            distanceMeters = distanceMeters,
            alertRadiusMeters = 120,
            voicePrompt = voiceMsg,
            isSimulatedTest = true
        )
        speakVietnamese(voiceMsg, true)
    }

    // Cảnh báo giọng nói quá tốc độ gọn gàng theo loại xe (vượt >= 3 km/h, giãn cách tối thiểu 20 giây)
    LaunchedEffect(effectiveSpeedKmh, activeLimitKmh, voiceEnabled, ttsReady, vehicleType) {
        if (effectiveSpeedKmh >= activeLimitKmh + 3 && voiceEnabled && ttsReady) {
            val now = System.currentTimeMillis()
            if (now - lastOverSpeedVoiceAtMs >= 20_000L) {
                lastOverSpeedVoiceAtMs = now
                speakCriticalSafety(
                    VietnamTrafficRadarEngine.buildOverspeedVoicePrompt(effectiveSpeedKmh, activeLimitKmh, vehicleType)
                )
            }
        }
    }

    // Bộ đếm chu kỳ Đèn tín hiệu giao thông (khi bật chế độ tự chạy)
    LaunchedEffect(lightAutoCycle, activeLight) {
        if (!lightAutoCycle) return@LaunchedEffect
        while (lightAutoCycle) {
            delay(1000L)
            if (lightSecondsLeft > 1) {
                lightSecondsLeft -= 1
            } else {
                val nextPhase = when (activeLight) {
                    TrafficLightPhase.RED -> TrafficLightPhase.GREEN
                    TrafficLightPhase.GREEN -> TrafficLightPhase.YELLOW
                    TrafficLightPhase.YELLOW -> TrafficLightPhase.RED
                }
                activeLight = nextPhase
                lightSecondsLeft = nextPhase.durationSec
                if (voiceEnabled) {
                    speakVietnamese(nextPhase.voiceAnnouncement, false)
                }
            }
        }
    }

    val isNight = settings.drivingNightMode
    val bgTop = if (isNight) Color(0xFF060911) else Color(0xFFF3F6FB)
    val bgBottom = if (isNight) Color(0xFF0E1627) else Color(0xFFE4ECF7)
    val cardColor = if (isNight) Color(0xFF131B2C) else Color(0xFFFFFFFF)
    val cardElevated = if (isNight) Color(0xFF1D283D) else Color(0xFFEEF3FA)
    val borderCol = if (isNight) Color(0x28FFFFFF) else Color(0x1E0F172A)
    val textMain = if (isNight) Color(0xFFFFFFFF) else Color(0xFF0F172A)
    val textSub = if (isNight) Color(0xFF94A3B8) else Color(0xFF475569)

    // Giữ màn hình luôn sáng & TỰ ĐỘNG BẬT KHÔNG LÀM PHIỀN (DND) chuẩn xác khi vào Chế độ Lái xe!
    var dndAutoActivatedByDriving by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val activity = context.findHostActivity()
        runCatching { activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        val wasDndOn = quickActions.isDndActive()
        if (settings.drivingAutoDnd && !wasDndOn) {
            val turnedOn = quickActions.setDndEnabled(true, promptPermissionIfNeeded = false)
            if (turnedOn) {
                dndAutoActivatedByDriving = true
            }
        }
        onDispose {
            runCatching { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            if (dndAutoActivatedByDriving) {
                quickActions.setDndEnabled(false, promptPermissionIfNeeded = false)
                dndAutoActivatedByDriving = false
            }
        }
    }

    // Nếu người dùng vừa quay lại sau khi cấp quyền Không làm phiền -> tự động kích hoạt DND ngay tức thì!
    LaunchedEffect(toggleState.hasDndPolicy, toggleState.wirelessAdbConnected, settings.drivingAutoDnd) {
        if (settings.drivingAutoDnd && !quickActions.isDndActive() && quickActions.hasDndDirectControl()) {
            if (quickActions.setDndEnabled(true, promptPermissionIfNeeded = false)) {
                dndAutoActivatedByDriving = true
            }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                nowMillis = System.currentTimeMillis()
                btCarConnected = isBluetoothAudioConnected(context)
                hasLocationPermission = hasFineOrCoarseLocationPermission(context)
                isLocationServiceEnabled = isDeviceLocationEnabled(context)
                if (hasLocationPermission && !gpsActive) gpsActive = true
                quickActions.readStateAsync()
                delay(4000L)
            }
        }
    }

    val timeStr = remember(nowMillis) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis)) }
    val dateStr = remember(nowMillis) { SimpleDateFormat("EEEE, dd/MM", Locale("vi", "VN")).format(Date(nowMillis)) }

    val quickDestinations = remember(settings.drivingHomeAddress, settings.drivingWorkAddress) {
        listOf(
            DrivingQuickDestination(
                id = "home",
                label = "Về nhà",
                subLabel = settings.drivingHomeAddress.ifBlank { "Chạm để đặt" },
                icon = Icons.Outlined.Home,
                accent = Color(0xFF3B82F6),
                query = settings.drivingHomeAddress,
                isSavedPlace = true
            ),
            DrivingQuickDestination(
                id = "work",
                label = "Công ty",
                subLabel = settings.drivingWorkAddress.ifBlank { "Chạm để đặt" },
                icon = Icons.Outlined.WorkOutline,
                accent = Color(0xFF8B5CF6),
                query = settings.drivingWorkAddress,
                isSavedPlace = true
            ),
            DrivingQuickDestination(
                id = "gas",
                label = "Trạm xăng",
                subLabel = "Gần nhất",
                icon = Icons.Outlined.LocalGasStation,
                accent = Color(0xFFF59E0B),
                query = "Trạm xăng gần nhất"
            ),
            DrivingQuickDestination(
                id = "parking",
                label = "Bãi đỗ xe",
                subLabel = "Gần nhất",
                icon = Icons.Outlined.LocalParking,
                accent = Color(0xFF10B981),
                query = "Bãi đỗ xe gần nhất"
            ),
            DrivingQuickDestination(
                id = "hospital",
                label = "Bệnh viện",
                subLabel = "Khẩn cấp",
                icon = Icons.Outlined.LocalHospital,
                accent = Color(0xFFEF4444),
                query = "Bệnh viện gần nhất"
            )
        )
    }

    val filteredSigns = remember(selectedSignGroup, signSearchQuery) {
        val q = signSearchQuery.trim().lowercase()
        VIETNAM_QCVN_ROAD_SIGNS.filter { item ->
            val groupMatch = selectedSignGroup == VnSignGroup.ALL || item.group == selectedSignGroup
            val queryMatch = q.isBlank() ||
                item.code.lowercase().contains(q) ||
                item.name.lowercase().contains(q) ||
                item.shortHint.lowercase().contains(q) ||
                item.detailRule.lowercase().contains(q)
            groupMatch && queryMatch
        }
    }

    val speedCardBg by animateColorAsState(
        targetValue = if (isOverSpeed) Color(0xFF450A0A) else cardColor,
        animationSpec = tween(220),
        label = "speed_card_bg"
    )
    val speedBorderColor by animateColorAsState(
        targetValue = if (isOverSpeed) Color(0xFFEF4444) else borderCol,
        animationSpec = tween(220),
        label = "speed_border"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isCompactCover) Modifier.padding(top = 2.dp)
                    else Modifier.statusBarsPadding().navigationBarsPadding()
                ),
            contentPadding = PaddingValues(
                horizontal = if (isCompactCover) 6.dp else 14.dp,
                vertical = if (isCompactCover) 4.dp else 10.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 10.dp)
        ) {
            // 1. THANH BUỒNG LÁI COCKPIT PRO: PHƯƠNG TIỆN 3D ĐANG LÁI + ĐỒNG HỒ + GIỌNG ĐỌC + ĐÊM/NGÀY + DND
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(if (isCompactCover) 18.dp else 22.dp))
                        .background(
                            Brush.horizontalGradient(
                                if (isNight) listOf(Color(0xFF0E1729), Color(0xFF16223A))
                                else listOf(Color(0xFFFFFFFF), Color(0xFFF1F5FB))
                            )
                        )
                        .border(1.dp, if (isNight) Color(0x3838BDF8) else borderCol, RoundedCornerShape(if (isCompactCover) 18.dp else 22.dp))
                        .padding(horizontal = if (isCompactCover) 8.dp else 12.dp, vertical = if (isCompactCover) 6.dp else 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isCompactCover) 32.dp else 38.dp)
                                .clip(CircleShape)
                                .background(cardElevated)
                                .clickable(onClick = onClose),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Thoát chế độ lái xe",
                                tint = textMain,
                                modifier = Modifier.size(if (isCompactCover) 18.dp else 20.dp)
                            )
                        }
                        // Hình 3D phương tiện đang chọn nhún nhảy dễ thương ngay trên thanh buồng lái!
                        Box(
                            modifier = Modifier
                                .size(if (isCompactCover) 34.dp else 40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isNight) Color(0xFF1E2D47) else Color(0xFFE6F0FF))
                                .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Cute3dVehiclePreviewBadge(
                                vehicleType = vehicleType,
                                size = if (isCompactCover) 28.dp else 34.dp,
                                animateBounce = true
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = timeStr,
                                    fontSize = if (isCompactCover) 17.sp else 21.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = textMain
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (btCarConnected) Color(0xFF10B981) else Color(0xFF0284C7))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (btCarConnected) "BT Xe" else "Lái xe Pro",
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                            Text(
                                text = "${vehicleType.shortLabel} · $dateStr · Pin ${toggleState.batteryPercent}%",
                                fontSize = if (isCompactCover) 9.sp else 10.5.sp,
                                color = textSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        // Nút Bật/Tắt Người đọc giọng nói Tiếng Việt
                        Box(
                            modifier = Modifier
                                .size(if (isCompactCover) 32.dp else 38.dp)
                                .clip(CircleShape)
                                .background(if (voiceEnabled) Color(0xFF10B981) else cardElevated)
                                .clickable {
                                    val next = !voiceEnabled
                                    onUpdateSettings(settings.copy(drivingVoiceEnabled = next))
                                    if (next) {
                                        speakVietnamese("Đã bật người đọc cảnh báo giao thông tiếng Việt.", true)
                                    } else {
                                        runCatching { ttsEngine?.stop() }
                                        isSpeaking = false
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (voiceEnabled) Icons.Outlined.RecordVoiceOver else Icons.Outlined.VoiceOverOff,
                                contentDescription = "Bật/tắt người đọc",
                                tint = if (voiceEnabled) Color.White else textSub,
                                modifier = Modifier.size(if (isCompactCover) 16.dp else 19.dp)
                            )
                        }
                        // Nút Chế độ Đêm / Ngày
                        Box(
                            modifier = Modifier
                                .size(if (isCompactCover) 32.dp else 38.dp)
                                .clip(CircleShape)
                                .background(if (isNight) Color(0xFF2563EB) else Color(0xFFF59E0B))
                                .clickable { onUpdateSettings(settings.copy(drivingNightMode = !isNight)) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isNight) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                                contentDescription = "Chế độ đêm/ngày",
                                tint = Color.White,
                                modifier = Modifier.size(if (isCompactCover) 16.dp else 19.dp)
                            )
                        }
                        // Nút mở nhanh trợ lý Lily AI Box khi lái xe (nếu có)
                        if (onOpenLilyAi != null) {
                            Box(
                                modifier = Modifier
                                    .size(if (isCompactCover) 32.dp else 38.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFEC4899))))
                                    .clickable(onClick = onOpenLilyAi),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Outlined.AutoAwesome,
                                    contentDescription = "Lily AI Box",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isCompactCover) 16.dp else 19.dp)
                                )
                            }
                        }
                        // Nút Không làm phiền (DND) — tự mở cấp quyền nếu máy chưa cấp quyền DND!
                        Box(
                            modifier = Modifier
                                .size(if (isCompactCover) 32.dp else 38.dp)
                                .clip(CircleShape)
                                .background(if (toggleState.dndEnabled) Color(0xFF8B5CF6) else cardElevated)
                                .clickable {
                                    val nowDnd = quickActions.toggleDnd()
                                    if (!nowDnd) dndAutoActivatedByDriving = false
                                    quickActions.refreshNowAsync()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Outlined.DoNotDisturbOn,
                                contentDescription = "Không làm phiền",
                                tint = if (toggleState.dndEnabled) Color.White else textMain,
                                modifier = Modifier.size(if (isCompactCover) 16.dp else 19.dp)
                            )
                        }
                    }
                }
            }

            // 1.2. NHẮC 1 CHẠM CẤP QUYỀN TỰ BẬT KHÔNG LÀM PHIỀN KHI CHƯA CÓ QUYỀN DND (HIỆN GỌN, BẤM 1 LẦN LÀ TỰ BẬT VĨNH VIỄN!)
            if (settings.drivingAutoDnd && !toggleState.dndEnabled && !toggleState.hasDndPolicy && !toggleState.wirelessAdbConnected) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0x338B5CF6))
                            .border(1.dp, Color(0x88A78BFA), RoundedCornerShape(14.dp))
                            .clickable { quickActions.openDndPolicySettings() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.DoNotDisturbOn, null, Modifier.size(16.dp), tint = Color(0xFFC4B5FD))
                            Text(
                                text = "Cấp quyền Không làm phiền 1 lần để tự bật khi mở Lái xe",
                                fontSize = if (isCompactCover) 9.5.sp else 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = textMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF7C3AED))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text("Bật ngay", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }

            // 1.5. THANH CHUYỂN TAB BUỒNG LÁI CHUYÊN NGHIỆP
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardColor)
                        .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val tabLabels = if (isCompactCover) {
                        listOf("Buồng lái 3D", "Biển báo VN", "Nhạc")
                    } else {
                        listOf("Buồng lái & Map 3D", "${VIETNAM_QCVN_ROAD_SIGNS.size} Biển báo VN", "Nhạc & Nhanh")
                    }
                    tabLabels.forEachIndexed { idx, label ->
                        val sel = drivingTab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (sel) Brush.horizontalGradient(listOf(Color(0xFF0284C7), Color(0xFF2563EB)))
                                    else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                )
                                .clickable { drivingTab = idx }
                                .padding(vertical = if (isCompactCover) 6.dp else 8.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = if (isCompactCover) 9.5.sp else 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (sel) Color.White else textSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 1.8. BANNER CẢNH BÁO ĐIỂM GIAO THÔNG SẮP TỚI TRỰC QUAN TỪNG MÉT (VD: CÒN 30m BIỂN CẤM DỪNG P.130 / ĐÈN XANH ĐÈN ĐỎ!)
            if (displayedProximityAlert != null) {
                item {
                    ProTrafficProximityAlertBanner(
                        alert = displayedProximityAlert,
                        isCompactCover = isCompactCover,
                        onSpeakReplay = { speakVietnamese(displayedProximityAlert.voicePrompt, true) },
                        onDismissPreview = if (displayedProximityAlert.isSimulatedTest) {
                            { manualPreviewAlert = null }
                        } else null
                    )
                }
            }

            // 2. BẢN ĐỒ LÁI XE CHUẨN GOOGLE MAPS (ĐỊNH VỊ CHÍNH XÁC · TÌM ĐIỂM ĐẾN GỢI Ý · CHỤM PHÓNG TO/THU NHỎ · TOÀN MÀN HÌNH!)
            if (drivingTab == 0) {
                item {
                    LiveDrivingMapCard(
                        navState = navState,
                        radarState = radarState,
                        vehicleType = vehicleType,
                        headingDeg = activeHeadingDeg,
                        speedKmh = effectiveSpeedKmh,
                        limitKmh = activeLimitKmh,
                        isOverSpeed = isOverSpeed,
                        liveUserLat = liveUserLat,
                        liveUserLon = liveUserLon,
                        hasRealLocationFix = hasRealLocationFix,
                        hasLocationPermission = hasLocationPermission,
                        isLocationServiceEnabled = isLocationServiceEnabled,
                        cameraLat = cameraLat,
                        cameraLon = cameraLon,
                        cameraZoom = mapZoomFloat,
                        followMyLocation = followMyLocation,
                        mapStyle = mapStyle,
                        is3dPerspective = is3dPerspective,
                        headingUpMode = headingUpMode,
                        isCompactCover = isCompactCover,
                        isFullscreen = false,
                        tileTick = tileTick,
                        currentRoadLabel = currentRoadLabel,
                        activeProximityAlert = displayedProximityAlert,
                        onSpeakProximityAlert = {
                            displayedProximityAlert?.let { speakVietnamese(it.voicePrompt, true) }
                        },
                        showRouteSteps = showRouteSteps,
                        destinationInput = destinationInput,
                        onDestinationInputChange = { q ->
                            destinationInput = q
                            DrivingRouteEngine.searchPlacesAsync(context, q)
                        },
                        onSubmitDestinationQuery = { q ->
                            val clean = q.trim()
                            if (clean.isNotBlank()) {
                                DrivingRouteEngine.requestRouteToQuery(context, liveUserLat, liveUserLon, clean)
                            }
                        },
                        onSelectPlaceSuggestion = { place ->
                            destinationInput = place.title
                            DrivingRouteEngine.requestRouteToCoordinate(
                                originLat = liveUserLat,
                                originLon = liveUserLon,
                                destLat = place.lat,
                                destLon = place.lon,
                                destLabel = place.title
                            )
                        },
                        onClearSearchSuggestions = { DrivingRouteEngine.clearSearchSuggestions() },
                        onCameraTransformed = { newLat, newLon, newZoom, didPan ->
                            cameraLat = newLat
                            cameraLon = newLon
                            mapZoomFloat = newZoom.coerceIn(5.0f, 19.5f)
                            if (didPan) followMyLocation = false
                        },
                        onViewportSizeChanged = { mapViewportSize = it },
                        onLongPressMap = { lat, lon ->
                            DrivingRouteEngine.dropPinOnMap(context, lat, lon)
                        },
                        onNavigateToPinned = {
                            val pLat = navState.pinnedLat
                            val pLon = navState.pinnedLon
                            if (pLat != null && pLon != null) {
                                val lbl = navState.pinnedLabel.ifBlank { "Điểm đã ghim" }
                                destinationInput = lbl
                                DrivingRouteEngine.requestRouteToCoordinate(liveUserLat, liveUserLon, pLat, pLon, lbl)
                            }
                        },
                        onClearPinned = { DrivingRouteEngine.clearPinnedPoint() },
                        onRecenterMyLocation = {
                            if (!hasLocationPermission) {
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            } else if (!isLocationServiceEnabled) {
                                openDeviceLocationSettings(context)
                            } else {
                                followMyLocation = true
                                cameraLat = liveUserLat
                                cameraLon = liveUserLon
                                if (mapZoomFloat < 16.5f) mapZoomFloat = 17.0f
                            }
                        },
                        onStartTurnByTurn = {
                            followMyLocation = true
                            is3dPerspective = true
                            headingUpMode = true
                            cameraLat = liveUserLat
                            cameraLon = liveUserLon
                            mapZoomFloat = 17.5f
                        },
                        onFitRouteOverview = { fitFullRouteOnCamera() },
                        onToggleFullscreen = { isFullscreenMap = true },
                        onCycleMapStyle = {
                            val entries = DrivingMapStyle.entries
                            mapStyle = entries[(entries.indexOf(mapStyle) + 1) % entries.size]
                        },
                        onToggleCompassAnd3d = {
                            val next3d = !is3dPerspective
                            is3dPerspective = next3d
                            headingUpMode = next3d
                        },
                        onToggleSteps = { showRouteSteps = !showRouteSteps },
                        onZoomIn = { mapZoomFloat = (mapZoomFloat + 1.0f).coerceIn(5.0f, 19.5f) },
                        onZoomOut = { mapZoomFloat = (mapZoomFloat - 1.0f).coerceIn(5.0f, 19.5f) },
                        onToggleDemo = {
                            if (navState.isDemoSimulating) {
                                DrivingRouteEngine.stopDemoSimulation()
                            } else {
                                DrivingRouteEngine.startDemoSimulation()
                            }
                        },
                        onClearRoute = {
                            showRouteSteps = false
                            DrivingRouteEngine.clearRoute()
                            followMyLocation = true
                            is3dPerspective = false
                            headingUpMode = false
                        }
                    )
                }

                // Danh sách các bước rẽ chi tiết giống Google Maps khi người dùng bấm "Lộ trình"
                if (showRouteSteps && navState.steps.isNotEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Chi tiết lộ trình (${navState.steps.size} chặng)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain
                                )
                                Text(
                                    text = "Thu gọn",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0A84FF),
                                    modifier = Modifier.clickable { showRouteSteps = false }
                                )
                            }
                            navState.steps.forEachIndexed { idx, step ->
                                val isCurrent = idx == navState.currentStepIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isCurrent) Color(0x280F9D58) else cardElevated)
                                        .clickable {
                                            speakVietnamese(step.buildVietnameseInstruction(step.distanceMeters), true)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = step.maneuver.arrowSymbol,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Black,
                                        color = if (isCurrent) Color(0xFF10B981) else Color(0xFF38BDF8)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = step.shortHeadline(),
                                            fontSize = 11.sp,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                            color = textMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (step.distanceMeters > 0) {
                                            Text(
                                                text = DrivingRouteEngine.formatDistanceShort(step.distanceMeters),
                                                fontSize = 9.5.sp,
                                                color = textSub
                                            )
                                        }
                                    }
                                    Icon(Icons.Outlined.VolumeUp, null, Modifier.size(14.dp), tint = textSub)
                                }
                            }
                        }
                    }
                }

                // 2.5. DẢI CẢNH BÁO ĐIỂM GIAO THÔNG SẮP TỚI TỪNG MÉT (LỌC CHUẨN THEO LOẠI XE ĐANG LÁI!)
                item {
                    UpcomingTrafficTimelineCard(
                        upcoming = radarState.upcomingAlerts,
                        vehicleType = vehicleType,
                        isCompactCover = isCompactCover,
                        isNight = isNight,
                        cardColor = cardColor,
                        cardElevated = cardElevated,
                        borderCol = borderCol,
                        textMain = textMain,
                        textSub = textSub,
                        onTapHazard = { pt ->
                            val (vis, badge) = mapHazardToVisual(pt.type, pt.speedLimitKmh)
                            val prompt = VietnamTrafficRadarEngine.buildProximityVoicePrompt(pt, activeLimitKmh, vehicleType)
                            manualPreviewAlert = DrivingHudProximityAlert(
                                id = "tap_${pt.id}_${System.currentTimeMillis()}",
                                visualType = vis,
                                badgeText = badge,
                                code = pt.type.badgeCode,
                                title = pt.name,
                                subtitle = "${vehicleType.shortLabel} · ${pt.type.label}",
                                distanceMeters = pt.distanceMeters,
                                alertRadiusMeters = VietnamTrafficRadarEngine.effectiveAlertRadiusMeters(pt.type, vehicleType),
                                voicePrompt = prompt,
                                isSimulatedTest = true
                            )
                            speakVietnamese(prompt, true)
                        },
                        onQuickTestSign = { sign, dist ->
                            trigger30mAlertPreview(sign, dist)
                        },
                        onOpenFullCatalog = { drivingTab = 1 }
                    )
                }

                // 3. CỤM ĐỒNG HỒ BUỒNG LÁI PRO + TỐC ĐỘ ĐI + BIỂN P.127 + PHÒNG TRƯNG BÀY PHƯƠNG TIỆN 3D NGỘ NGHĨNH!
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(speedCardBg)
                            .border(1.5.dp, speedBorderColor, RoundedCornerShape(22.dp))
                            .padding(if (isCompactCover) 9.dp else 13.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Đồng hồ tốc độ dạng cung tròn buồng lái chuyên nghiệp (Analog + Digital)
                            DrivingSpeedometerGauge(
                                speedKmh = effectiveSpeedKmh,
                                limitKmh = activeLimitKmh,
                                isOverSpeed = isOverSpeed,
                                isNight = isNight,
                                size = if (isCompactCover) 92.dp else 114.dp
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = if (isOverSpeed) "⚠ VƯỢT +${effectiveSpeedKmh - activeLimitKmh} km/h"
                                    else if (navState.isDemoSimulating) "● Chạy thử 3D · Đang đếm khoảng cách"
                                    else if (hasRealLocationFix) "● GPS Live · ${headingToCompassVi(activeHeadingDeg)}"
                                    else if (!hasLocationPermission) "Chưa cấp quyền Vị trí (bấm Bật GPS)"
                                    else if (!isLocationServiceEnabled) "Vị trí (GPS) đang tắt trên máy"
                                    else "Đang dò tín hiệu GPS...",
                                    fontSize = if (isCompactCover) 9.8.sp else 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isOverSpeed) Color(0xFFFF453A) else if (hasRealLocationFix || navState.isDemoSimulating) Color(0xFF22C55E) else Color(0xFFF59E0B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = currentRoadLabel.ifBlank { if (hasRealLocationFix) "Đã khóa vị trí hiện tại" else "Chạm nút ◎ trên bản đồ để định vị ngay" },
                                    fontSize = if (isCompactCover) 10.5.sp else 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                // Biển giới hạn tốc độ P.127 chuẩn QCVN + nút chỉnh − / +
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(if (isCompactCover) 28.dp else 32.dp)
                                            .clip(CircleShape)
                                            .background(cardElevated)
                                            .clickable {
                                                val idx = SPEED_LIMIT_PRESETS.indexOfFirst { it >= speedLimitKmh }.coerceAtLeast(0)
                                                val nextLim = SPEED_LIMIT_PRESETS[(idx - 1).coerceAtLeast(0)]
                                                onUpdateSettings(settings.copy(drivingSpeedLimitKmh = nextLim))
                                                speakVietnamese("Giới hạn tốc độ đặt thành $nextLim ki lô mét trên giờ.", false)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) { Text("−", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = textMain) }

                                    VnRoadSignGraphic(
                                        visualType = VnSignVisualType.SPEED_LIMIT,
                                        badgeText = "$activeLimitKmh",
                                        size = if (isCompactCover) 38.dp else 44.dp
                                    )

                                    Box(
                                        modifier = Modifier
                                            .size(if (isCompactCover) 28.dp else 32.dp)
                                            .clip(CircleShape)
                                            .background(cardElevated)
                                            .clickable {
                                                val idx = SPEED_LIMIT_PRESETS.indexOfFirst { it >= speedLimitKmh }.coerceAtLeast(0)
                                                val nextLim = SPEED_LIMIT_PRESETS[(idx + 1).coerceAtMost(SPEED_LIMIT_PRESETS.lastIndex)]
                                                onUpdateSettings(settings.copy(drivingSpeedLimitKmh = nextLim))
                                                speakVietnamese("Giới hạn tốc độ đặt thành $nextLim ki lô mét trên giờ.", false)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) { Text("+", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = textMain) }
                                }
                            }
                        }

                        // CHỌN PHƯƠNG TIỆN THỰC TẾ CHUẨN GOOGLE MAPS 3D (Ô TÔ · XE MÁY · XE TẢI · SUV · MŨI TÊN!)
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Phương tiện dẫn đường (Google Maps 3D)",
                                    fontSize = if (isCompactCover) 10.sp else 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain
                                )
                                Text(
                                    text = vehicleType.label,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF38BDF8)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DrivingVehicleType.entries.forEach { vt ->
                                    val selected = vehicleType == vt
                                    Column(
                                        modifier = Modifier
                                            .width(if (isCompactCover) 64.dp else 76.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                if (selected) Brush.verticalGradient(listOf(Color(0xFF0284C7), Color(0xFF1D4ED8)))
                                                else Brush.verticalGradient(listOf(cardElevated, cardElevated))
                                            )
                                            .border(
                                                width = if (selected) 1.8.dp else 1.dp,
                                                color = if (selected) Color(0xFF7DD3FC) else borderCol,
                                                shape = RoundedCornerShape(16.dp)
                                            )
                                            .clickable {
                                                onUpdateSettings(
                                                    settings.copy(
                                                        drivingVehicleType = vt,
                                                        drivingSpeedLimitKmh = vt.defaultUrbanLimitKmh
                                                    )
                                                )
                                                VietnamTrafficRadarEngine.setActiveVehicleType(vt)
                                                DrivingHudOverlayController.updateVehicleType(vt)
                                                speakVietnamese("Cảnh báo theo ${vt.label}, tốc độ gợi ý ${vt.defaultUrbanLimitKmh}.", true)
                                            }
                                            .padding(horizontal = 4.dp, vertical = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Cute3dVehiclePreviewBadge(
                                            vehicleType = vt,
                                            size = if (isCompactCover) 38.dp else 46.dp,
                                            animateBounce = false
                                        )
                                        Text(
                                            text = vt.shortLabel,
                                            fontSize = if (isCompactCover) 9.sp else 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) Color.White else textMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        // Hàng GPS + Thử tốc độ gọn
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (gpsActive) Color(0xFF10B981) else Color(0xFF2563EB))
                                    .clickable {
                                        if (!hasLocationPermission) {
                                            locationPermissionLauncher.launch(
                                                arrayOf(
                                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                                )
                                            )
                                        } else {
                                            gpsActive = !gpsActive
                                        }
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = if (gpsActive) "● GPS Bật" else "Bật GPS",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(cardElevated)
                                    .clickable { manualTestSpeedKmh = (manualTestSpeedKmh - 10).coerceAtLeast(0) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) { Text("−10", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textMain) }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(cardElevated)
                                    .clickable { manualTestSpeedKmh = (manualTestSpeedKmh + 10).coerceAtMost(140) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) { Text("+10", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = textMain) }
                        }
                    }
                }

                // 3.2. THANH NGƯỜI ĐỌC GIỌNG NÓI TIẾNG VIỆT GỌN + CHỌN TỐC ĐỘ ĐỌC CHẬM / VỪA / NHANH!
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.horizontalGradient(
                                    if (isSpeaking) listOf(Color(0xFF059669), Color(0xFF0284C7))
                                    else listOf(Color(0xFF1E3A8A), Color(0xFF0F766E))
                                )
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val nextStepText = navState.nextStep?.buildVietnameseInstruction(navState.distanceToNextManeuverMeters)
                                        ?: "Lọc cảnh báo chuẩn cho ${vehicleType.label}."
                                    speakVietnamese(
                                        "${vehicleType.label}, tốc độ $effectiveSpeedKmh, giới hạn $activeLimitKmh. $nextStepText",
                                        true
                                    )
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                if (isSpeaking) Icons.Outlined.GraphicEq else Icons.Outlined.RecordVoiceOver,
                                contentDescription = "Người đọc tiếng Việt",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = lastSpokenText,
                                fontSize = if (isCompactCover) 10.sp else 11.5.sp,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 14.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Tốc độ giọng · ${vehicleType.shortLabel}",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFBAE6FD)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                listOf("Chậm" to 0.78f, "Vừa" to 0.85f, "Nhanh" to 0.96f).forEach { (lbl, rate) ->
                                    val sel = kotlin.math.abs(voiceRate - rate) < 0.04f
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (sel) Color.White else Color(0x33000000))
                                            .clickable {
                                                onUpdateSettings(settings.copy(drivingVoiceRate = rate))
                                                runCatching { ttsEngine?.setSpeechRate(rate) }
                                                DrivingHudOverlayController.updateVoiceRate(rate)
                                                speakVietnamese("Giọng đọc mức $lbl cho ${vehicleType.label}.", true)
                                            }
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = lbl,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (sel) Color(0xFF0F172A) else Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3.5. RADAR CAMERA PHẠT NGUỘI · ĐÈN ĐỎ · BIỂN BÁO + CHẠY HUD NỔI CÙNG GOOGLE MAPS
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardColor)
                            .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                            .padding(if (isCompactCover) 9.dp else 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 3 ô tóm tắt Camera · Đèn đỏ · Biển báo gọn trong 1 hàng
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val cam = radarState.nearestCamera
                            val light = radarState.nearestTrafficLight
                            val sign = radarState.nearestRoadSign

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(cardElevated)
                                    .clickable {
                                        if (cam != null) speakVietnamese("Camera phạt nguội gần nhất cách ${cam.distanceMeters} mét: ${cam.name}.", true)
                                        else speakVietnamese("Chưa phát hiện camera phạt nguội phía trước.", true)
                                    }
                                    .padding(8.dp)
                            ) {
                                Text("Camera", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFFF9F0A))
                                Text(if (cam != null) "${cam.distanceMeters}m" else "An toàn", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = textMain)
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(cardElevated)
                                    .clickable {
                                        if (light != null) speakVietnamese("Đèn tín hiệu giao thông phía trước cách ${light.distanceMeters} mét.", true)
                                        else speakVietnamese("Chưa có đèn giao thông gần phía trước.", true)
                                    }
                                    .padding(8.dp)
                            ) {
                                Text("Đèn đỏ", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF30D158))
                                Text(if (light != null) "${light.distanceMeters}m" else "${radarState.lightsInAreaCount} điểm", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = textMain)
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(cardElevated)
                                    .clickable {
                                        if (sign != null) speakVietnamese("Biển báo phía trước ${sign.distanceMeters} mét: ${sign.name}.", true)
                                        else speakVietnamese("Đang quét biển báo thực tế dọc tuyến đường.", true)
                                    }
                                    .padding(8.dp)
                            ) {
                                Text("Biển báo", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF38BDF8))
                                Text(if (sign != null) "${sign.distanceMeters}m" else "${radarState.signsInAreaCount} biển", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = textMain)
                            }
                        }

                        // Ô nhập điểm đến dẫn đường trực tiếp trên Map + nút mở Google Maps HUD nổi
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(cardElevated)
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.Search, null, Modifier.size(16.dp), tint = textSub)
                            Box(modifier = Modifier.weight(1f)) {
                                if (destinationInput.isBlank()) {
                                    Text("Nhập địa chỉ dẫn đường giọng nói...", fontSize = 11.5.sp, color = textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                BasicTextField(
                                    value = destinationInput,
                                    onValueChange = { destinationInput = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = textMain, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    cursorBrush = SolidColor(Color(0xFF3B82F6)),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF10B981))
                                    .clickable {
                                        val q = destinationInput.trim()
                                        if (q.isNotBlank()) {
                                            DrivingRouteEngine.requestRouteToQuery(context, liveUserLat, liveUserLon, q)
                                        } else {
                                            DrivingRouteEngine.startDemoSimulation()
                                        }
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = if (navState.isCalculatingRoute) "Tìm..." else if (destinationInput.isNotBlank()) "Dẫn đường" else "Chạy thử",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }

                        // Điểm đến nhanh 1 chạm (Về nhà · Công ty · Trạm xăng · Bãi đỗ · Bệnh viện)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            quickDestinations.forEach { dest ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(cardElevated)
                                        .clickable {
                                            if (dest.isSavedPlace && dest.query.isBlank()) {
                                                showPlacesDialog = true
                                            } else {
                                                destinationInput = dest.query
                                                DrivingRouteEngine.requestRouteToQuery(context, liveUserLat, liveUserLon, dest.query)
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(dest.icon, null, Modifier.size(14.dp), tint = dest.accent)
                                    Text(dest.label, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = textMain)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(cardElevated)
                                    .clickable { showPlacesDialog = true }
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            ) {
                                Text("Sửa địa chỉ", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF38BDF8))
                            }
                        }

                        // Nút chạy song song HUD nổi trên Google Maps
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier
                                    .weight(1.35f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isFloatingHudRunning) Color(0xFF30D158) else Color(0xFF0A84FF))
                                    .clickable {
                                        if (!hasLocationPermission) {
                                            locationPermissionLauncher.launch(
                                                arrayOf(
                                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                                )
                                            )
                                        }
                                        val started = DrivingHudOverlayController.start(
                                            context = context,
                                            speedLimitKmh = activeLimitKmh,
                                            enableVoice = voiceEnabled,
                                            vehicleType = vehicleType,
                                            voiceRate = voiceRate
                                        )
                                        if (started) {
                                            val q = destinationInput.trim()
                                            if (q.isNotBlank()) launchGoogleMapsNavigation(context, q, targetDisplayId)
                                            else launchGoogleMapsApp(context, targetDisplayId)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Outlined.Navigation, null, Modifier.size(15.dp), tint = Color.White)
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (isFloatingHudRunning) "HUD Đang bật · Google Maps" else "HUD nổi cùng Google Maps",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isFloatingHudRunning) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0x33FF453A))
                                        .clickable { DrivingHudOverlayController.stop() }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Tắt HUD", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF453A))
                                }
                            }
                        }
                    }
                }
            }

            // TAB 1: ĐÈN XANH ĐÈN ĐỎ & TOÀN BỘ 46 BIỂN BÁO GIAO THÔNG ĐƯỜNG BỘ VIỆT NAM (QCVN 41:2019/BGTVT)
            if (drivingTab == 1) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardColor)
                        .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                        .padding(if (isCompactCover) 10.dp else 13.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Traffic, null, Modifier.size(18.dp), tint = activeLight.color)
                            Column {
                                Text(
                                    text = "Đèn xanh đèn đỏ giao thông",
                                    fontSize = if (isCompactCover) 11.5.sp else 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain
                                )
                                val nearestLight = radarState.nearestTrafficLight
                                Text(
                                    text = if (nearestLight != null) "Đèn thật gần nhất: còn ${nearestLight.distanceMeters}m"
                                    else "Chạm từng màu đèn hoặc bấm thử cảnh báo khoảng cách",
                                    fontSize = 9.5.sp,
                                    color = if (nearestLight != null && nearestLight.distanceMeters <= 120) Color(0xFFF59E0B) else textSub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (lightAutoCycle) Color(0xFF0EA5E9) else cardElevated)
                                    .clickable {
                                        lightAutoCycle = !lightAutoCycle
                                        lightSecondsLeft = activeLight.durationSec
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (lightAutoCycle) "● ${lightSecondsLeft}s" else "Tự chạy",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (lightAutoCycle) Color.White else textMain
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFFEF4444))
                                    .clickable {
                                        val lightSign = VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "ĐÈN" }
                                        trigger30mAlertPreview(lightSign, 30)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text("Báo 30m", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Hộp đèn giao thông 3 bóng thực tế (Đỏ / Vàng / Xanh)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF0B0F19))
                                .border(1.5.dp, Color(0x38FFFFFF), RoundedCornerShape(16.dp))
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TrafficLightPhase.entries.forEach { phase ->
                                val lit = activeLight == phase
                                Box(
                                    modifier = Modifier
                                        .size(if (isCompactCover) 28.dp else 34.dp)
                                        .clip(CircleShape)
                                        .background(if (lit) phase.color else phase.color.copy(alpha = 0.20f))
                                        .border(
                                            width = if (lit) 2.dp else 1.dp,
                                            color = if (lit) Color.White else Color(0x30FFFFFF),
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            activeLight = phase
                                            lightSecondsLeft = phase.durationSec
                                            speakVietnamese(phase.voiceAnnouncement, false)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (lit) {
                                        Text(
                                            text = if (lightAutoCycle) "$lightSecondsLeft" else phase.shortLabel.take(1),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Black,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = activeLight.title,
                                fontSize = if (isCompactCover) 11.5.sp else 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = activeLight.color
                            )
                            Text(
                                text = activeLight.ruleSummary,
                                fontSize = if (isCompactCover) 10.sp else 11.sp,
                                color = textSub,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }

            // 5. TOÀN BỘ 46 BIỂN BÁO GIAO THÔNG ĐƯỜNG BỘ VIỆT NAM (QCVN 41:2019/BGTVT) — ĐẦY ĐỦ 5 NHÓM CHÍNH THỨC!
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardColor)
                        .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                        .padding(if (isCompactCover) 10.dp else 13.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Signpost, null, Modifier.size(18.dp), tint = Color(0xFFF59E0B))
                            Column {
                                Text(
                                    text = "Biển báo giao thông đường bộ VN",
                                    fontSize = if (isCompactCover) 11.5.sp else 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain
                                )
                                Text(
                                    text = "Chuẩn QCVN 41:2019/BGTVT · Đầy đủ 5 nhóm biển",
                                    fontSize = 9.5.sp,
                                    color = textSub
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x2438BDF8))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "${filteredSigns.size}/${VIETNAM_QCVN_ROAD_SIGNS.size} biển",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF38BDF8)
                            )
                        }
                    }

                    // Ô tra cứu nhanh biển báo (VD: "cấm dừng", "P.130", "đèn", "cao tốc", "trường học")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(cardElevated)
                            .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Outlined.Search, null, Modifier.size(16.dp), tint = textSub)
                        Box(modifier = Modifier.weight(1f)) {
                            if (signSearchQuery.isBlank()) {
                                Text(
                                    text = "Tra biển báo: P.130, cấm dừng, nguy hiểm, cao tốc...",
                                    fontSize = 11.sp,
                                    color = textSub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = signSearchQuery,
                                onValueChange = { signSearchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = textMain, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                cursorBrush = SolidColor(Color(0xFF38BDF8)),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (signSearchQuery.isNotBlank()) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Xóa tìm kiếm",
                                tint = textSub,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { signSearchQuery = "" }
                            )
                        }
                    }

                    // Thẻ Hero chi tiết biển báo đang chọn + Nút Đọc luật + Nút Thử cảnh báo 30m!
                    val selBadgeColor = when (selectedSign.group) {
                        VnSignGroup.PROHIBITION -> Color(0xFFDC2626)
                        VnSignGroup.WARNING -> Color(0xFFD97706)
                        VnSignGroup.COMMAND -> Color(0xFF2563EB)
                        VnSignGroup.GUIDE -> Color(0xFF059669)
                        else -> Color(0xFF6366F1)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardElevated)
                            .border(1.2.dp, selBadgeColor.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            VnRoadSignGraphic(
                                visualType = selectedSign.visualType,
                                badgeText = selectedSign.badgeText,
                                size = if (isCompactCover) 52.dp else 62.dp
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(selBadgeColor)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(selectedSign.code, fontSize = 9.5.sp, fontWeight = FontWeight.Black, color = Color.White)
                                    }
                                    Text(
                                        text = selectedSign.name,
                                        fontSize = if (isCompactCover) 11.5.sp else 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = textMain,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = selectedSign.detailRule,
                                    fontSize = if (isCompactCover) 10.sp else 11.sp,
                                    color = textSub,
                                    lineHeight = 14.5.sp
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(Color(0xFF10B981))
                                    .clickable { speakVietnamese(selectedSign.voiceText, true) }
                                    .padding(vertical = 7.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.VolumeUp, null, Modifier.size(15.dp), tint = Color.White)
                                Spacer(Modifier.width(5.dp))
                                Text("Đọc luật biển báo", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(Color(0xFFDC2626))
                                    .clickable { trigger30mAlertPreview(selectedSign, 30) }
                                    .padding(vertical = 7.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.NotificationsActive, null, Modifier.size(15.dp), tint = Color.White)
                                Spacer(Modifier.width(5.dp))
                                Text("Thử cảnh báo 30m", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }

                    // Bộ lọc đầy đủ 5 nhóm biển báo chính thức tại Việt Nam (Cấm · Nguy hiểm · Hiệu lệnh · Chỉ dẫn · Biển phụ)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VnSignGroup.entries.forEach { grp ->
                            val selected = selectedSignGroup == grp
                            val countInGrp = if (grp == VnSignGroup.ALL) VIETNAM_QCVN_ROAD_SIGNS.size
                            else VIETNAM_QCVN_ROAD_SIGNS.count { it.group == grp }
                            val chipAccent = when (grp) {
                                VnSignGroup.PROHIBITION -> Color(0xFFDC2626)
                                VnSignGroup.WARNING -> Color(0xFFD97706)
                                VnSignGroup.COMMAND -> Color(0xFF2563EB)
                                VnSignGroup.GUIDE -> Color(0xFF059669)
                                VnSignGroup.AUXILIARY_RADAR -> Color(0xFF6366F1)
                                VnSignGroup.ALL -> Color(0xFF0284C7)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) chipAccent else cardElevated)
                                    .border(1.dp, if (selected) Color.White.copy(alpha = 0.45f) else borderCol, RoundedCornerShape(12.dp))
                                    .clickable { selectedSignGroup = grp }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = "${grp.label} ($countInGrp)",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color.White else textMain
                                )
                            }
                        }
                    }

                    // Lưới toàn bộ biển báo Việt Nam — chạm bất kỳ biển nào để xem luật & nghe đọc giọng nói!
                    if (filteredSigns.isEmpty()) {
                        Text(
                            text = "Không tìm thấy biển báo khớp \"$signSearchQuery\".",
                            fontSize = 11.5.sp,
                            color = textSub,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    } else {
                        val cols = if (isCompactCover) 3 else 4
                        val rows = remember(filteredSigns, cols) { filteredSigns.chunked(cols) }
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            rows.forEach { rowSigns ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    rowSigns.forEach { sign ->
                                        val active = selectedSign == sign
                                        val codeColor = when (sign.group) {
                                            VnSignGroup.PROHIBITION -> Color(0xFFEF4444)
                                            VnSignGroup.WARNING -> Color(0xFFF59E0B)
                                            VnSignGroup.COMMAND -> Color(0xFF3B82F6)
                                            VnSignGroup.GUIDE -> Color(0xFF10B981)
                                            else -> Color(0xFF818CF8)
                                        }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (active) codeColor.copy(alpha = 0.18f) else cardElevated)
                                                .border(
                                                    width = if (active) 1.6.dp else 1.dp,
                                                    color = if (active) codeColor else borderCol,
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                                .clickable {
                                                    selectedSign = sign
                                                    speakVietnamese(buildVehicleAwareSignVoice(sign, vehicleType), true)
                                                }
                                                .padding(horizontal = 4.dp, vertical = 7.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            VnRoadSignGraphic(
                                                visualType = sign.visualType,
                                                badgeText = sign.badgeText,
                                                size = if (isCompactCover) 38.dp else 44.dp
                                            )
                                            Text(
                                                text = sign.code,
                                                fontSize = 8.5.sp,
                                                fontWeight = FontWeight.Black,
                                                color = codeColor
                                            )
                                            Text(
                                                text = sign.name,
                                                fontSize = if (isCompactCover) 8.8.sp else 9.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = textMain,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center,
                                                lineHeight = 11.5.sp
                                            )
                                        }
                                    }
                                    repeat(cols - rowSigns.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            } // end drivingTab == 1

            // TAB 2: NHẠC LÁI XE & TÁC VỤ NHANH (GỌI ĐIỆN · GOOGLE MAPS · NHẮC AN TOÀN)
            if (drivingTab == 2) {
            item {
                DrivingCompactMediaCard(
                    media = mediaSnapshot,
                    cardColor = cardColor,
                    borderCol = borderCol,
                    textMain = textMain,
                    textSub = textSub,
                    onPrev = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                    onPlayPause = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                    onNext = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT) }
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DrivingBottomActionBtn(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Call,
                        label = "Gọi điện",
                        bg = Color(0xFF10B981),
                        onClick = { openPhoneDialer(context, targetDisplayId) }
                    )
                    DrivingBottomActionBtn(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Map,
                        label = "Google Maps",
                        bg = Color(0xFF2563EB),
                        onClick = { launchGoogleMapsApp(context, targetDisplayId) }
                    )
                    DrivingBottomActionBtn(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Campaign,
                        label = "Nhắc an toàn",
                        bg = Color(0xFFF59E0B),
                        onClick = {
                            speakVietnamese(
                                "Nhắc nhở lái xe an toàn: thắt dây an toàn, không sử dụng rượu bia, giữ khoảng cách với xe phía trước và tuân thủ đèn tín hiệu giao thông.",
                                true
                            )
                        }
                    )
                }
            }
            } // end drivingTab == 2
        }

        // CHẾ ĐỘ BẢN ĐỒ TOÀN MÀN HÌNH 100% CHUẨN GOOGLE MAPS (PHÓNG TO / THU NHỎ / KÉO THẢ / NHẤN GIỮ GHIM / DẪN ĐƯỜNG!)
        if (isFullscreenMap) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (mapStyle == DrivingMapStyle.DARK_NAV) Color(0xFF0A1120) else Color(0xFFE8EEF5))
            ) {
                LiveDrivingMapCard(
                    navState = navState,
                    radarState = radarState,
                    vehicleType = vehicleType,
                    headingDeg = activeHeadingDeg,
                    speedKmh = effectiveSpeedKmh,
                    limitKmh = activeLimitKmh,
                    isOverSpeed = isOverSpeed,
                    liveUserLat = liveUserLat,
                    liveUserLon = liveUserLon,
                    hasRealLocationFix = hasRealLocationFix,
                    hasLocationPermission = hasLocationPermission,
                    isLocationServiceEnabled = isLocationServiceEnabled,
                    cameraLat = cameraLat,
                    cameraLon = cameraLon,
                    cameraZoom = mapZoomFloat,
                    followMyLocation = followMyLocation,
                    mapStyle = mapStyle,
                    is3dPerspective = is3dPerspective,
                    headingUpMode = headingUpMode,
                    isCompactCover = isCompactCover,
                    isFullscreen = true,
                    tileTick = tileTick,
                    currentRoadLabel = currentRoadLabel,
                    activeProximityAlert = displayedProximityAlert,
                    onSpeakProximityAlert = {
                        displayedProximityAlert?.let { speakVietnamese(it.voicePrompt, true) }
                    },
                    showRouteSteps = showRouteSteps,
                    destinationInput = destinationInput,
                    onDestinationInputChange = { q ->
                        destinationInput = q
                        DrivingRouteEngine.searchPlacesAsync(context, q)
                    },
                    onSubmitDestinationQuery = { q ->
                        val clean = q.trim()
                        if (clean.isNotBlank()) {
                            DrivingRouteEngine.requestRouteToQuery(context, liveUserLat, liveUserLon, clean)
                        }
                    },
                    onSelectPlaceSuggestion = { place ->
                        destinationInput = place.title
                        DrivingRouteEngine.requestRouteToCoordinate(
                            originLat = liveUserLat,
                            originLon = liveUserLon,
                            destLat = place.lat,
                            destLon = place.lon,
                            destLabel = place.title
                        )
                    },
                    onClearSearchSuggestions = { DrivingRouteEngine.clearSearchSuggestions() },
                    onCameraTransformed = { newLat, newLon, newZoom, didPan ->
                        cameraLat = newLat
                        cameraLon = newLon
                        mapZoomFloat = newZoom.coerceIn(5.0f, 19.5f)
                        if (didPan) followMyLocation = false
                    },
                    onViewportSizeChanged = { mapViewportSize = it },
                    onLongPressMap = { lat, lon ->
                        DrivingRouteEngine.dropPinOnMap(context, lat, lon)
                    },
                    onNavigateToPinned = {
                        val pLat = navState.pinnedLat
                        val pLon = navState.pinnedLon
                        if (pLat != null && pLon != null) {
                            val lbl = navState.pinnedLabel.ifBlank { "Điểm đã ghim" }
                            destinationInput = lbl
                            DrivingRouteEngine.requestRouteToCoordinate(liveUserLat, liveUserLon, pLat, pLon, lbl)
                        }
                    },
                    onClearPinned = { DrivingRouteEngine.clearPinnedPoint() },
                    onRecenterMyLocation = {
                        if (!hasLocationPermission) {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        } else if (!isLocationServiceEnabled) {
                            openDeviceLocationSettings(context)
                        } else {
                            followMyLocation = true
                            cameraLat = liveUserLat
                            cameraLon = liveUserLon
                            if (mapZoomFloat < 16.5f) mapZoomFloat = 17.0f
                        }
                    },
                    onStartTurnByTurn = {
                        followMyLocation = true
                        is3dPerspective = true
                        headingUpMode = true
                        cameraLat = liveUserLat
                        cameraLon = liveUserLon
                        mapZoomFloat = 17.5f
                    },
                    onFitRouteOverview = { fitFullRouteOnCamera() },
                    onToggleFullscreen = { isFullscreenMap = false },
                    onCycleMapStyle = {
                        val entries = DrivingMapStyle.entries
                        mapStyle = entries[(entries.indexOf(mapStyle) + 1) % entries.size]
                    },
                    onToggleCompassAnd3d = {
                        val next3d = !is3dPerspective
                        is3dPerspective = next3d
                        headingUpMode = next3d
                    },
                    onToggleSteps = {
                        showRouteSteps = !showRouteSteps
                        if (showRouteSteps) isFullscreenMap = false
                    },
                    onZoomIn = { mapZoomFloat = (mapZoomFloat + 1.0f).coerceIn(5.0f, 19.5f) },
                    onZoomOut = { mapZoomFloat = (mapZoomFloat - 1.0f).coerceIn(5.0f, 19.5f) },
                    onToggleDemo = {
                        if (navState.isDemoSimulating) {
                            DrivingRouteEngine.stopDemoSimulation()
                        } else {
                            DrivingRouteEngine.startDemoSimulation()
                        }
                    },
                    onClearRoute = {
                        showRouteSteps = false
                        DrivingRouteEngine.clearRoute()
                        followMyLocation = true
                        is3dPerspective = false
                        headingUpMode = false
                    }
                )
            }
        }
    }

    if (showPlacesDialog) {
        DrivingSavedPlacesDialog(
            initialHome = settings.drivingHomeAddress,
            initialWork = settings.drivingWorkAddress,
            isNight = isNight,
            onDismiss = { showPlacesDialog = false },
            onSave = { home, work ->
                onUpdateSettings(
                    settings.copy(
                        drivingHomeAddress = home.trim(),
                        drivingWorkAddress = work.trim()
                    )
                )
                showPlacesDialog = false
                Toast.makeText(context, "Đã lưu địa chỉ Nhà & Công ty", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

/**
 * Banner cảnh báo điểm giao thông sắp tới trực quan từng mét (VD: Còn 30m biển Cấm dừng P.130 / Đèn xanh đèn đỏ / Camera).
 */
@Composable
private fun ProTrafficProximityAlertBanner(
    alert: DrivingHudProximityAlert,
    isCompactCover: Boolean,
    onSpeakReplay: () -> Unit,
    onDismissPreview: (() -> Unit)? = null
) {
    val isCritical = alert.distanceMeters <= 40
    val isNear = alert.distanceMeters in 41..100
    val pulseTransition = rememberInfiniteTransition(label = "prox_alert_pulse")
    val borderAlpha by pulseTransition.animateFloat(
        initialValue = if (isCritical) 0.55f else 0.70f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isCritical) 480 else 950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "prox_border_alpha"
    )

    val bgColors = when {
        isCritical -> listOf(Color(0xF57F1D1D), Color(0xF5DC2626))
        isNear -> listOf(Color(0xF578350F), Color(0xF5D97706))
        else -> listOf(Color(0xF50C4A6E), Color(0xF50284C7))
    }
    val borderColor = when {
        isCritical -> Color(0xFFFCA5A5).copy(alpha = borderAlpha)
        isNear -> Color(0xFFFDE047).copy(alpha = borderAlpha)
        else -> Color(0xFF7DD3FC).copy(alpha = 0.85f)
    }
    val progressFrac = (1f - (alert.distanceMeters.toFloat() / alert.alertRadiusMeters.coerceAtLeast(60).toFloat())).coerceIn(0.08f, 1f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (isCompactCover) 18.dp else 20.dp))
            .background(Brush.horizontalGradient(bgColors))
            .border(1.8.dp, borderColor, RoundedCornerShape(if (isCompactCover) 18.dp else 20.dp))
            .clickable(onClick = onSpeakReplay)
            .padding(horizontal = if (isCompactCover) 9.dp else 12.dp, vertical = if (isCompactCover) 7.dp else 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(if (isCompactCover) 44.dp else 54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x28FFFFFF))
                    .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                VnRoadSignGraphic(
                    visualType = alert.visualType,
                    badgeText = alert.badgeText,
                    size = if (isCompactCover) 38.dp else 46.dp
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0x40000000))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = if (isCritical) "CHÚ Ý · ${alert.code}" else alert.code,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                    }
                    if (alert.isSimulatedTest) {
                        Text(
                            text = "Thử nghiệm",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFE2E8F0)
                        )
                    }
                }
                Text(
                    text = alert.title,
                    fontSize = if (isCompactCover) 11.5.sp else 13.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = alert.subtitle,
                    fontSize = if (isCompactCover) 9.5.sp else 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFF1F5F9),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x52000000))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${alert.distanceMeters}",
                            fontSize = if (isCompactCover) 18.sp else 23.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                            lineHeight = if (isCompactCover) 18.sp else 23.sp
                        )
                        Text(
                            text = "m",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFDE68A),
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.VolumeUp, "Đọc lại", Modifier.size(15.dp), tint = Color.White)
                    if (onDismissPreview != null) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "Đóng thử nghiệm",
                            tint = Color.White,
                            modifier = Modifier
                                .size(15.dp)
                                .clickable(onClick = onDismissPreview)
                        )
                    }
                }
            }
        }

        // Thanh tiến trình khoảng cách tới điểm giao thông (càng gần càng đầy!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(Color(0x38000000))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressFrac)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(if (isCritical) Color(0xFFFEF08A) else Color.White)
            )
        }
    }
}

/**
 * Dải điểm giao thông & biển báo sắp tới ngay trong buồng lái — giúp tài xế chủ động tập trung xử lý từ xa!
 */
@Composable
private fun UpcomingTrafficTimelineCard(
    upcoming: List<TrafficHazardPoint>,
    vehicleType: DrivingVehicleType,
    isCompactCover: Boolean,
    isNight: Boolean,
    cardColor: Color,
    cardElevated: Color,
    borderCol: Color,
    textMain: Color,
    textSub: Color,
    onTapHazard: (TrafficHazardPoint) -> Unit,
    onQuickTestSign: (VnRoadSignItem, Int) -> Unit,
    onOpenFullCatalog: () -> Unit
) {
    val quickSamples = remember(vehicleType) {
        when (vehicleType) {
            DrivingVehicleType.MOTORBIKE -> listOf(
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "P.104" }, 50, "Cấm xe máy"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "ĐÈN" }, 45, "Đèn đỏ/xanh"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "CAM" }, 150, "Camera làn"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "W.225" }, 60, "Trường học")
            )
            DrivingVehicleType.TRUCK -> listOf(
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "P.106a" }, 100, "Cấm xe tải"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "W.219" }, 100, "Dốc xuống"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "ĐÈN" }, 90, "Đèn giao thông"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "CAM" }, 200, "Camera")
            )
            else -> listOf(
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "P.130" }, 40, "Cấm dừng đỗ"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "P.103a" }, 60, "Cấm ô tô"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "ĐÈN" }, 50, "Đèn đỏ/xanh"),
                Triple(VIETNAM_QCVN_ROAD_SIGNS.first { it.code == "CAM" }, 150, "Camera")
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(cardColor)
            .border(1.dp, borderCol, RoundedCornerShape(20.dp))
            .padding(if (isCompactCover) 8.dp else 11.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Outlined.Radar, null, Modifier.size(16.dp), tint = Color(0xFF38BDF8))
                Text(
                    text = if (upcoming.isNotEmpty()) "Điểm giao thông sắp tới (${upcoming.size})"
                    else "Cảnh báo biển báo & đèn sắp tới",
                    fontSize = if (isCompactCover) 10.5.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = textMain
                )
            }
            Text(
                text = "Xem ${VIETNAM_QCVN_ROAD_SIGNS.size} biển ›",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF38BDF8),
                modifier = Modifier.clickable(onClick = onOpenFullCatalog)
            )
        }

        if (upcoming.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                upcoming.take(5).forEach { pt ->
                    val (vis, badge) = mapHazardToVisual(pt.type, pt.speedLimitKmh)
                    val urgent = pt.distanceMeters <= 45
                    val pillAccent = when {
                        urgent -> Color(0xFFEF4444)
                        pt.distanceMeters <= 120 -> Color(0xFFF59E0B)
                        else -> Color(0xFF38BDF8)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (urgent) Color(0x2CEF4444) else cardElevated)
                            .border(1.dp, if (urgent) Color(0xAAEF4444) else borderCol, RoundedCornerShape(14.dp))
                            .clickable { onTapHazard(pt) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        VnRoadSignGraphic(
                            visualType = vis,
                            badgeText = badge,
                            size = if (isCompactCover) 30.dp else 34.dp
                        )
                        Column {
                            Text(
                                text = "Còn ${pt.distanceMeters}m",
                                fontSize = if (isCompactCover) 11.sp else 12.5.sp,
                                fontWeight = FontWeight.Black,
                                color = pillAccent
                            )
                            Text(
                                text = pt.type.label,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = textMain,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                quickSamples.forEach { (sign, distM, shortTitle) ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isNight) Color(0xFF192439) else cardElevated)
                            .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                            .clickable { onQuickTestSign(sign, distM) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VnRoadSignGraphic(
                            visualType = sign.visualType,
                            badgeText = sign.badgeText,
                            size = if (isCompactCover) 28.dp else 32.dp
                        )
                        Column {
                            Text(
                                text = "Thử ${distM}m",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (distM <= 35) Color(0xFFEF4444) else Color(0xFFF59E0B)
                            )
                            Text(
                                text = shortTitle,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = textMain,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Đồng hồ lái xe Analog + Digital buồng lái thể thao bằng Compose Canvas.
 */
@Composable
private fun DrivingSpeedometerGauge(
    speedKmh: Int,
    limitKmh: Int,
    isOverSpeed: Boolean,
    isNight: Boolean,
    size: Dp
) {
    val animatedSpeed by animateFloatAsState(
        targetValue = speedKmh.coerceIn(0, 160).toFloat(),
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "driving_speed_arc"
    )
    val gaugeSweep = 240f
    val startAngle = 150f
    val progressFrac = (animatedSpeed / 160f).coerceIn(0f, 1f)
    val activeColor = when {
        isOverSpeed -> Color(0xFFFF453A)
        speedKmh >= (limitKmh * 0.85f) -> Color(0xFFFF9F0A)
        else -> Color(0xFF30D158)
    }
    val trackColor = if (isNight) Color(0xFF1F2A3F) else Color(0xFFD5E0EE)
    val textColor = if (isNight) Color.White else Color(0xFF0F172A)

    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeW = this.size.minDimension * 0.105f
            val pad = strokeW * 0.7f
            val arcSize = Size(this.size.width - pad * 2, this.size.height - pad * 2)
            val topLeft = Offset(pad, pad)

            // Vòng nền cung đồng hồ
            drawArc(
                color = trackColor,
                startAngle = startAngle,
                sweepAngle = gaugeSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )

            // Vạch chia tốc độ 0..160
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val outerR = this.size.minDimension * 0.41f
            val innerR = this.size.minDimension * 0.34f
            for (tick in 0..8) {
                val deg = startAngle + (gaugeSweep * tick / 8f)
                val rad = Math.toRadians(deg.toDouble())
                val p1 = Offset(cx + (outerR * cos(rad)).toFloat(), cy + (outerR * sin(rad)).toFloat())
                val p2 = Offset(cx + (innerR * cos(rad)).toFloat(), cy + (innerR * sin(rad)).toFloat())
                drawLine(
                    color = if (isNight) Color(0x66FFFFFF) else Color(0x660F172A),
                    start = p1,
                    end = p2,
                    strokeWidth = if (tick % 2 == 0) 2.5f else 1.5f,
                    cap = StrokeCap.Round
                )
            }

            // Vòng sáng tốc độ hiện tại
            if (progressFrac > 0.005f) {
                drawArc(
                    color = activeColor,
                    startAngle = startAngle,
                    sweepAngle = gaugeSweep * progressFrac,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$speedKmh",
                fontSize = (size.value * 0.29f).sp,
                fontWeight = FontWeight.Black,
                color = if (isOverSpeed) Color(0xFFFF453A) else textColor,
                lineHeight = (size.value * 0.30f).sp
            )
            Text(
                text = "km/h",
                fontSize = (size.value * 0.095f).sp,
                fontWeight = FontWeight.Bold,
                color = if (isNight) Color(0xFF94A3B8) else Color(0xFF475569)
            )
        }
    }
}

/**
 * Bản đồ Lái xe chuẩn Google Maps Pro (V1.0.9+):
 * - Ô bản đồ Google Maps Retina (`scale=2`, Đường phố / Giao thông trực tiếp / Vệ tinh / Đêm) + tự điền ô cha chống nhấp nháy!
 * - Định vị chính xác vị trí hiện tại (chấm xanh Google + vòng chính xác + chùm sáng định hướng / biểu tượng loại xe)
 * - Ô tìm kiếm Google Maps nổi ngay trên bản đồ + danh sách gợi ý điểm đến kèm khoảng cách + nhấn giữ trên bản đồ để ghim điểm đỏ!
 * - Kéo thả tự do mọi vùng miền, chụm 2 ngón phóng to thu nhỏ (Zoom 5–19.5), nhấp đúp phóng to, nút + / − và chế độ PHÓNG TO TOÀN MÀN HÌNH!
 */
@Composable
private fun LiveDrivingMapCard(
    navState: DrivingNavigationSnapshot,
    radarState: TrafficRadarSnapshot,
    vehicleType: DrivingVehicleType,
    headingDeg: Float,
    speedKmh: Int,
    limitKmh: Int,
    isOverSpeed: Boolean,
    liveUserLat: Double,
    liveUserLon: Double,
    hasRealLocationFix: Boolean,
    hasLocationPermission: Boolean,
    isLocationServiceEnabled: Boolean,
    cameraLat: Double,
    cameraLon: Double,
    cameraZoom: Float,
    followMyLocation: Boolean,
    mapStyle: DrivingMapStyle,
    is3dPerspective: Boolean,
    headingUpMode: Boolean,
    isCompactCover: Boolean,
    isFullscreen: Boolean,
    tileTick: Long,
    currentRoadLabel: String,
    activeProximityAlert: DrivingHudProximityAlert? = null,
    onSpeakProximityAlert: () -> Unit = {},
    showRouteSteps: Boolean,
    destinationInput: String,
    onDestinationInputChange: (String) -> Unit,
    onSubmitDestinationQuery: (String) -> Unit,
    onSelectPlaceSuggestion: (PlaceSearchResult) -> Unit,
    onClearSearchSuggestions: () -> Unit,
    onCameraTransformed: (Double, Double, Float, Boolean) -> Unit,
    onViewportSizeChanged: (IntSize) -> Unit,
    onLongPressMap: (Double, Double) -> Unit,
    onNavigateToPinned: () -> Unit,
    onClearPinned: () -> Unit,
    onRecenterMyLocation: () -> Unit,
    onStartTurnByTurn: () -> Unit,
    onFitRouteOverview: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onCycleMapStyle: () -> Unit,
    onToggleCompassAnd3d: () -> Unit,
    onToggleSteps: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onToggleDemo: () -> Unit,
    onClearRoute: () -> Unit
) {
    val mapHeight = if (isCompactCover) 268.dp else 388.dp
    val smoothHeading by animateFloatAsState(
        targetValue = headingDeg,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "vehicle_map_heading"
    )
    val radarPulseTransition = rememberInfiniteTransition(label = "map_vehicle_pulse")
    val radarPulse by radarPulseTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "map_pulse_scale"
    )
    val isDarkCanvas = mapStyle == DrivingMapStyle.DARK_NAV || mapStyle == DrivingMapStyle.GOOGLE_HYBRID
    val mapRotation = if (headingUpMode) -smoothHeading else 0f

    val latestCamLat by rememberUpdatedState(cameraLat)
    val latestCamLon by rememberUpdatedState(cameraLon)
    val latestCamZoom by rememberUpdatedState(cameraZoom)
    val latestMapRot by rememberUpdatedState(mapRotation)
    val latestFollow3d by rememberUpdatedState(followMyLocation && is3dPerspective)
    var canvasPxSize by remember { mutableStateOf(IntSize(720, 720)) }

    val etaClockText = remember(navState.remainingDurationSec) {
        if (navState.remainingDurationSec <= 0) "" else {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(
                Date(System.currentTimeMillis() + navState.remainingDurationSec * 1000L)
            )
        }
    }

    val containerModifier = if (isFullscreen) {
        Modifier
            .fillMaxSize()
            .background(if (isDarkCanvas) Color(0xFF0A1120) else Color(0xFFE8EEF5))
    } else {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(if (isDarkCanvas) Color(0xFF0A1120) else Color(0xFFE8EEF5))
            .border(1.2.dp, if (isDarkCanvas) Color(0x33FFFFFF) else Color(0x280F172A), RoundedCornerShape(22.dp))
    }

    Column(modifier = containerModifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (isFullscreen) Modifier.weight(1f) else Modifier.height(mapHeight))
                .onSizeChanged { sz ->
                    canvasPxSize = sz
                    onViewportSizeChanged(sz)
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        val curZoom = latestCamZoom
                        val nextZoom = if (zoomChange != 1f && zoomChange.isFinite() && zoomChange > 0f) {
                            (curZoom + log2(zoomChange.toDouble()).toFloat()).coerceIn(5.0f, 19.5f)
                        } else {
                            curZoom
                        }
                        val didPan = kotlin.math.abs(pan.x) > 0.5f || kotlin.math.abs(pan.y) > 0.5f
                        val intZ = floor(curZoom).toInt().coerceIn(5, 19)
                        val scale = 2.0.pow((curZoom - intZ).toDouble()).toFloat()
                        val tilePx = 256f * scale

                        val rad = Math.toRadians(-latestMapRot.toDouble())
                        val cosR = cos(rad)
                        val sinR = sin(rad)
                        val worldDx = pan.x * cosR - pan.y * sinR
                        val worldDy = pan.x * sinR + pan.y * cosR

                        val (curTx, curTy) = DrivingMapTileCache.latLonToTileFloat(latestCamLat, latestCamLon, intZ)
                        val nextTx = curTx - worldDx / tilePx.toDouble()
                        val nextTy = (curTy - worldDy / tilePx.toDouble()).coerceIn(0.0, (1 shl intZ).toDouble())
                        val (newLat, newLon) = DrivingMapTileCache.tileFloatToLatLon(nextTx, nextTy, intZ)
                        onCameraTransformed(newLat, newLon, nextZoom, didPan)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            onCameraTransformed(latestCamLat, latestCamLon, (latestCamZoom + 1.0f).coerceIn(5.0f, 19.5f), false)
                        },
                        onLongPress = { tapOffset ->
                            val w = canvasPxSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasPxSize.height.toFloat().coerceAtLeast(1f)
                            val anchorX = w / 2f
                            val anchorY = if (latestFollow3d) h * 0.64f else h * 0.50f
                            val intZ = floor(latestCamZoom).toInt().coerceIn(5, 19)
                            val scale = 2.0.pow((latestCamZoom - intZ).toDouble()).toFloat()
                            val tilePx = 256f * scale

                            val dx = tapOffset.x - anchorX
                            val dy = tapOffset.y - anchorY
                            val rad = Math.toRadians(-latestMapRot.toDouble())
                            val cosR = cos(rad)
                            val sinR = sin(rad)
                            val rx = dx * cosR - dy * sinR
                            val ry = dx * sinR + dy * cosR

                            val (camTx, camTy) = DrivingMapTileCache.latLonToTileFloat(latestCamLat, latestCamLon, intZ)
                            val pinTx = camTx + rx / tilePx.toDouble()
                            val pinTy = (camTy + ry / tilePx.toDouble()).coerceIn(0.0, (1 shl intZ).toDouble())
                            val (pinLat, pinLon) = DrivingMapTileCache.tileFloatToLatLon(pinTx, pinTy, intZ)
                            onLongPressMap(pinLat, pinLon)
                        }
                    )
                }
        ) {
            // 1. CANVAS BẢN ĐỒ GOOGLE MAPS RETINA (MƯỢT MÀ ZOOM 5..19.5 + TỰ ĐIỀN Ô CHA + VỊ TRÍ THẬT + GHIM ĐỎ!)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (is3dPerspective) {
                            rotationX = 24f
                            cameraDistance = 14f * density
                            scaleX = 1.15f
                            scaleY = 1.15f
                        }
                    }
            ) {
                @Suppress("UNUSED_VARIABLE")
                val _tick = tileTick
                val w = size.width
                val h = size.height
                val anchor = Offset(w / 2f, if (followMyLocation && is3dPerspective) h * 0.64f else h * 0.50f)

                val intZoom = floor(cameraZoom).toInt().coerceIn(5, 19)
                val zoomScale = 2.0.pow((cameraZoom - intZoom).toDouble()).toFloat()
                val tileSizePx = 256f * zoomScale

                val (camTileX, camTileY) = DrivingMapTileCache.latLonToTileFloat(cameraLat, cameraLon, intZoom)
                val baseX = floor(camTileX).toInt()
                val baseY = floor(camTileY).toInt()
                val colsHalf = ((w / tileSizePx).toInt() / 2 + 2).coerceIn(2, 5)
                val rowsHalf = ((h / tileSizePx).toInt() / 2 + 2).coerceIn(2, 5)

                // Nền bản đồ Google Maps nhẹ nhàng khi chờ mạng
                drawRect(color = if (isDarkCanvas) Color(0xFF0E1726) else Color(0xFFEAECE8))

                fun latLonToMap(lat: Double, lon: Double): Offset {
                    val (tx, ty) = DrivingMapTileCache.latLonToTileFloat(lat, lon, intZoom)
                    return Offset(
                        x = anchor.x + ((tx - camTileX) * tileSizePx).toFloat(),
                        y = anchor.y + ((ty - camTileY) * tileSizePx).toFloat()
                    )
                }

                rotate(degrees = mapRotation, pivot = anchor) {
                    val maxTile = 1 shl intZoom
                    for (dx in -colsHalf..colsHalf) {
                        for (dy in -rowsHalf..rowsHalf) {
                            val tx = baseX + dx
                            val ty = baseY + dy
                            if (ty < 0 || ty >= maxTile) continue
                            val drawX = anchor.x + ((tx - camTileX) * tileSizePx).toFloat()
                            val drawY = anchor.y + ((ty - camTileY) * tileSizePx).toFloat()
                            val dstOff = IntOffset(drawX.roundToInt(), drawY.roundToInt())
                            val dstSz = IntSize(tileSizePx.roundToInt() + 1, tileSizePx.roundToInt() + 1)

                            val bmp = DrivingMapTileCache.getTileOrFetch(intZoom, tx, ty, mapStyle)
                            if (bmp != null) {
                                drawImage(
                                    image = bmp.asImageBitmap(),
                                    dstOffset = dstOff,
                                    dstSize = dstSz
                                )
                            } else if (intZoom > 5) {
                                // Tự động vẽ 1/4 ô cha đã lưu cache để zoom/kéo không bao giờ thấy ô trắng!
                                val wrappedX = ((tx % maxTile) + maxTile) % maxTile
                                val parentBmp = DrivingMapTileCache.peekCachedTile(intZoom - 1, wrappedX shr 1, ty shr 1, mapStyle)
                                if (parentBmp != null) {
                                    val halfW = parentBmp.width / 2
                                    val halfH = parentBmp.height / 2
                                    val srcX = if ((wrappedX and 1) == 1) halfW else 0
                                    val srcY = if ((ty and 1) == 1) halfH else 0
                                    drawImage(
                                        image = parentBmp.asImageBitmap(),
                                        srcOffset = IntOffset(srcX, srcY),
                                        srcSize = IntSize(halfW, halfH),
                                        dstOffset = dstOff,
                                        dstSize = dstSz
                                    )
                                }
                            }
                        }
                    }

                    // Đường lộ trình xanh chuẩn Google Maps (#1967D2 viền ngoài + #4285F4 lõi xanh)
                    val poly = navState.routePolyline
                    if (poly.size >= 2) {
                        val routePath = Path()
                        poly.forEachIndexed { i, pt ->
                            val off = latLonToMap(pt.lat, pt.lon)
                            if (i == 0) routePath.moveTo(off.x, off.y) else routePath.lineTo(off.x, off.y)
                        }
                        drawPath(
                            path = routePath,
                            color = Color(0xFF1967D2),
                            style = Stroke(width = 16f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        drawPath(
                            path = routePath,
                            color = Color(0xFF4285F4),
                            style = Stroke(width = 10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )

                        // Điểm xuất phát đầu tuyến
                        val startOff = latLonToMap(poly.first().lat, poly.first().lon)
                        drawCircle(Color(0xFF1967D2), radius = 7.5f, center = startOff)
                        drawCircle(Color.White, radius = 4.5f, center = startOff)

                        // Chấm trắng viền xanh tại điểm ngoặt kế tiếp
                        navState.nextStep?.let { ns ->
                            val turnPt = latLonToMap(ns.maneuverLat, ns.maneuverLon)
                            drawCircle(Color(0xFF0F9D58), radius = 9.5f, center = turnPt)
                            drawCircle(Color.White, radius = 5.5f, center = turnPt)
                        }
                    }

                    // Ghim Camera phạt nguội, Đèn xanh đèn đỏ & Biển báo thực tế (phân biệt màu sắc chuẩn QCVN VN!)
                    radarState.nearbyPoints.forEach { hazard ->
                        val pt = latLonToMap(hazard.lat, hazard.lon)
                        rotate(degrees = -mapRotation, pivot = pt) {
                            when (hazard.type) {
                                TrafficHazardType.TRAFFIC_LIGHT -> {
                                    // Cụm đèn xanh đèn đỏ 3 bóng mini sắc nét trên bản đồ
                                    drawRoundRect(
                                        color = Color(0xFF0F172A),
                                        topLeft = Offset(pt.x - 6f, pt.y - 13f),
                                        size = Size(12f, 26f),
                                        cornerRadius = CornerRadius(5f, 5f)
                                    )
                                    drawRoundRect(
                                        color = Color.White,
                                        topLeft = Offset(pt.x - 6f, pt.y - 13f),
                                        size = Size(12f, 26f),
                                        cornerRadius = CornerRadius(5f, 5f),
                                        style = Stroke(1.6f)
                                    )
                                    drawCircle(Color(0xFFEF4444), 2.7f, Offset(pt.x, pt.y - 7.2f))
                                    drawCircle(Color(0xFFFACC15), 2.7f, Offset(pt.x, pt.y))
                                    drawCircle(Color(0xFF22C55E), 2.7f, Offset(pt.x, pt.y + 7.2f))
                                }
                                TrafficHazardType.SPEED_CAMERA -> {
                                    drawCircle(Color(0x40EF4444), radius = 15f, center = pt)
                                    drawCircle(Color.White, radius = 10.5f, center = pt)
                                    drawCircle(Color(0xFFDC2626), radius = 8f, center = pt)
                                    drawCircle(Color.White, radius = 3.2f, center = pt)
                                }
                                TrafficHazardType.NO_CARS,
                                TrafficHazardType.NO_MOTORBIKES,
                                TrafficHazardType.NO_TRUCKS,
                                TrafficHazardType.HEIGHT_WEIGHT_LIMIT,
                                TrafficHazardType.NO_OVERTAKING,
                                TrafficHazardType.NO_STOP_PARK,
                                TrafficHazardType.NO_PARKING,
                                TrafficHazardType.NO_ENTRY,
                                TrafficHazardType.NO_LEFT_TURN,
                                TrafficHazardType.NO_UTURN,
                                TrafficHazardType.STOP_SIGN -> {
                                    // Biển cấm viền đỏ chuẩn Việt Nam
                                    drawCircle(Color.White, radius = 11f, center = pt)
                                    drawCircle(
                                        if (hazard.type == TrafficHazardType.NO_STOP_PARK || hazard.type == TrafficHazardType.NO_PARKING) Color(0xFF1D4ED8)
                                        else Color.White,
                                        radius = 8.5f,
                                        center = pt
                                    )
                                    drawCircle(Color(0xFFDC2626), radius = 8.2f, center = pt, style = Stroke(2.8f))
                                    drawLine(Color(0xFFDC2626), Offset(pt.x - 5.5f, pt.y - 5.5f), Offset(pt.x + 5.5f, pt.y + 5.5f), strokeWidth = 2.4f)
                                    if (hazard.type == TrafficHazardType.NO_STOP_PARK) {
                                        drawLine(Color(0xFFDC2626), Offset(pt.x + 5.5f, pt.y - 5.5f), Offset(pt.x - 5.5f, pt.y + 5.5f), strokeWidth = 2.4f)
                                    }
                                }
                                TrafficHazardType.SCHOOL_ZONE,
                                TrafficHazardType.PEDESTRIAN_CROSSING,
                                TrafficHazardType.RAILWAY_CROSSING,
                                TrafficHazardType.SPEED_BUMP,
                                TrafficHazardType.SHARP_TURN,
                                TrafficHazardType.STEEP_DESCENT,
                                TrafficHazardType.GIVE_WAY -> {
                                    // Biển nguy hiểm tam giác vàng viền đỏ chuẩn Việt Nam
                                    val tri = Path().apply {
                                        moveTo(pt.x, pt.y - 11f)
                                        lineTo(pt.x + 11f, pt.y + 9f)
                                        lineTo(pt.x - 11f, pt.y + 9f)
                                        close()
                                    }
                                    drawPath(tri, color = Color(0xFFFACC15))
                                    drawPath(tri, color = Color(0xFFDC2626), style = Stroke(2.5f, join = StrokeJoin.Round))
                                }
                                else -> {
                                    drawCircle(Color.White, radius = 9.5f, center = pt)
                                    drawCircle(Color(0xFF1A73E8), radius = 6.8f, center = pt)
                                    drawCircle(Color.White, radius = 2.5f, center = pt)
                                }
                            }
                        }
                    }

                    // Phương tiện 3D chibi ngộ nghĩnh xoay mượt theo hướng di chuyển ngay trên bản đồ thực tế!
                    val userPos = latLonToMap(liveUserLat, liveUserLon)
                    if (hasRealLocationFix || navState.isDemoSimulating) {
                        drawCute3dVehicleOnMap(
                            center = userPos,
                            headingDeg = smoothHeading,
                            vehicleType = vehicleType,
                            pulseScale = radarPulse
                        )
                    }

                    // Ghim giọt nước đỏ Google Maps tại ĐIỂM ĐẾN lộ trình (luôn đứng thẳng!)
                    if (navState.isRouteActive && navState.destinationLat != 0.0) {
                        val destOff = latLonToMap(navState.destinationLat, navState.destinationLon)
                        rotate(degrees = -mapRotation, pivot = destOff) {
                            drawGoogleMapsRedPin(tip = destOff, scale = 1.08f)
                        }
                    }

                    // Ghim giọt nước đỏ Google Maps khi người dùng nhấn giữ chọn bất kỳ điểm nào trên bản đồ!
                    val pinLat = navState.pinnedLat
                    val pinLon = navState.pinnedLon
                    if (pinLat != null && pinLon != null) {
                        val pinOff = latLonToMap(pinLat, pinLon)
                        rotate(degrees = -mapRotation, pivot = pinOff) {
                            drawGoogleMapsRedPin(tip = pinOff, scale = 1.15f)
                        }
                    }
                }
            }

            // 2. PHÍA TRÊN BẢN ĐỒ: THANH CHỈ ĐƯỜNG XANH LÁ (KHI ĐANG DẪN ĐƯỜNG) HOẶC THANH TÌM KIẾM GOOGLE MAPS + GỢI Ý!
            val nextStep = navState.nextStep
            val showTurnBanner = navState.isRouteActive && nextStep != null && followMyLocation
            val topInsetPad = if (isFullscreen && !isCompactCover) Modifier.statusBarsPadding() else Modifier

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .then(topInsetPad)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (showTurnBanner && nextStep != null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(
                                    RoundedCornerShape(
                                        topStart = 16.dp,
                                        topEnd = 16.dp,
                                        bottomStart = if (navState.followingStep != null) 4.dp else 16.dp,
                                        bottomEnd = if (navState.followingStep != null) 4.dp else 16.dp
                                    )
                                )
                                .background(Color(0xF50F9D58))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x2EFFFFFF)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(nextStep.maneuver.arrowSymbol, fontSize = 20.sp, fontWeight = FontWeight.Black, color = Color.White)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = DrivingRouteEngine.formatDistanceShort(navState.distanceToNextManeuverMeters),
                                    fontSize = if (isCompactCover) 13.5.sp else 17.sp,
                                    fontWeight = FontWeight.Black,
                                    color = Color.White,
                                    lineHeight = 18.sp
                                )
                                Text(
                                    text = nextStep.shortHeadline(),
                                    fontSize = if (isCompactCover) 10.5.sp else 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFE6F4EA),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        navState.followingStep?.let { follow ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))
                                    .background(Color(0xF20B8043))
                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text("Sau đó", fontSize = 9.sp, color = Color(0xFFA7F3D0), fontWeight = FontWeight.SemiBold)
                                Text(follow.maneuver.arrowSymbol, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                Text(
                                    text = follow.shortHeadline(),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else {
                    // Thanh tìm kiếm trắng bo tròn giống hệt Google Maps!
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(26.dp))
                            .background(if (isDarkCanvas) Color(0xEB1E293B) else Color(0xF5FFFFFF))
                            .border(1.dp, if (isDarkCanvas) Color(0x33FFFFFF) else Color(0x260F172A), RoundedCornerShape(26.dp))
                            .padding(horizontal = 10.dp, vertical = if (isCompactCover) 5.dp else 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Place,
                            contentDescription = null,
                            tint = Color(0xFFEA4335),
                            modifier = Modifier.size(18.dp)
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (destinationInput.isBlank()) {
                                Text(
                                    text = "Tìm kiếm điểm đến ở đây...",
                                    fontSize = if (isCompactCover) 11.sp else 12.5.sp,
                                    color = if (isDarkCanvas) Color(0xFF94A3B8) else Color(0xFF64748B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = destinationInput,
                                onValueChange = onDestinationInputChange,
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = if (isDarkCanvas) Color.White else Color(0xFF0F172A),
                                    fontSize = if (isCompactCover) 11.5.sp else 13.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                cursorBrush = SolidColor(Color(0xFF1A73E8)),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (destinationInput.isNotBlank()) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Xóa",
                                tint = if (isDarkCanvas) Color(0xFF94A3B8) else Color(0xFF64748B),
                                modifier = Modifier
                                    .size(17.dp)
                                    .clickable {
                                        onDestinationInputChange("")
                                        onClearSearchSuggestions()
                                    }
                            )
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFF1A73E8))
                                    .clickable { onSubmitDestinationQuery(destinationInput) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (navState.isCalculatingRoute) "Tìm..." else "Đi",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        } else if (navState.isSearchingPlaces) {
                            Text("...", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A73E8))
                        }
                    }

                    // Danh sách gợi ý địa điểm chuẩn Google Maps ngay dưới ô tìm kiếm!
                    if (navState.searchSuggestions.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isDarkCanvas) Color(0xF51E293B) else Color(0xFAFFFFFF))
                                .border(1.dp, if (isDarkCanvas) Color(0x33FFFFFF) else Color(0x220F172A), RoundedCornerShape(16.dp))
                                .padding(vertical = 4.dp)
                        ) {
                            navState.searchSuggestions.take(if (isCompactCover && !isFullscreen) 3 else 5).forEach { place ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectPlaceSuggestion(place) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x1F1A73E8)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.Place, null, Modifier.size(15.dp), tint = Color(0xFF1A73E8))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = place.title,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isDarkCanvas) Color.White else Color(0xFF0F172A),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (place.subtitle.isNotBlank()) {
                                            Text(
                                                text = place.subtitle,
                                                fontSize = 9.5.sp,
                                                color = if (isDarkCanvas) Color(0xFF94A3B8) else Color(0xFF64748B),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    place.distanceMeters?.let { distM ->
                                        Text(
                                            text = DrivingRouteEngine.formatDistanceShort(distM),
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF1A73E8)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Trong chế độ bản đồ toàn màn hình, luôn nổi banner cảnh báo 30m biển cấm / đèn đỏ ngay phía trên!
                if (isFullscreen && activeProximityAlert != null) {
                    ProTrafficProximityAlertBanner(
                        alert = activeProximityAlert,
                        isCompactCover = isCompactCover,
                        onSpeakReplay = onSpeakProximityAlert
                    )
                }

                // Cảnh báo 1 chạm nếu chưa cấp quyền Vị trí hoặc GPS trên máy đang tắt!
                if (!hasLocationPermission || !isLocationServiceEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xEB92400E))
                            .clickable(onClick = onRecenterMyLocation)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Outlined.LocationOff, null, Modifier.size(14.dp), tint = Color.White)
                        Text(
                            text = if (!hasLocationPermission) "Bấm để cấp quyền Vị trí định vị chính xác vị trí hiện tại"
                            else "Định vị GPS của điện thoại đang tắt — Bấm để bật ngay",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 3. CỘT NÚT TRÒN NỔI BÊN PHẢI GIỐNG GOOGLE MAPS (TOÀN MÀN HÌNH · LỚP BẢN ĐỒ · LA BÀN 3D · + / − · ĐỊNH VỊ VỊ TRÍ HIỆN TẠI!)
            val fabSize = if (isCompactCover && !isFullscreen) 32.dp else 38.dp
            val fabBg = if (isDarkCanvas) Color(0xEB1E293B) else Color(0xF5FFFFFF)
            val fabBorder = if (isDarkCanvas) Color(0x38FFFFFF) else Color(0x240F172A)
            val fabIconTint = if (isDarkCanvas) Color.White else Color(0xFF334155)

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Nút Phóng to toàn màn hình / Thu nhỏ
                Box(
                    modifier = Modifier
                        .size(fabSize)
                        .clip(CircleShape)
                        .background(if (isFullscreen) Color(0xFF1A73E8) else fabBg)
                        .border(1.dp, fabBorder, CircleShape)
                        .clickable(onClick = onToggleFullscreen),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isFullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        contentDescription = if (isFullscreen) "Thu nhỏ bản đồ" else "Phóng to toàn màn hình",
                        tint = if (isFullscreen) Color.White else fabIconTint,
                        modifier = Modifier.size(if (isCompactCover && !isFullscreen) 17.dp else 20.dp)
                    )
                }

                // Nút Lớp bản đồ (Mặc định / Giao thông / Vệ tinh / Ban đêm)
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Box(
                        modifier = Modifier
                            .size(fabSize)
                            .clip(CircleShape)
                            .background(if (mapStyle == DrivingMapStyle.GOOGLE_TRAFFIC) Color(0xFF0F9D58) else fabBg)
                            .border(1.dp, fabBorder, CircleShape)
                            .clickable(onClick = onCycleMapStyle),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Layers,
                            contentDescription = "Đổi lớp bản đồ",
                            tint = if (mapStyle == DrivingMapStyle.GOOGLE_TRAFFIC) Color.White else fabIconTint,
                            modifier = Modifier.size(if (isCompactCover && !isFullscreen) 16.dp else 19.dp)
                        )
                    }
                    Text(
                        text = mapStyle.label,
                        fontSize = 7.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xB80F172A))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }

                // Nút La bàn 3D / 2D
                Box(
                    modifier = Modifier
                        .size(fabSize)
                        .clip(CircleShape)
                        .background(if (is3dPerspective) Color(0xFF1A73E8) else fabBg)
                        .border(1.dp, fabBorder, CircleShape)
                        .clickable(onClick = onToggleCompassAnd3d),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Explore,
                        contentDescription = "Góc nhìn 3D/2D",
                        tint = if (is3dPerspective) Color.White else fabIconTint,
                        modifier = Modifier.size(if (isCompactCover && !isFullscreen) 16.dp else 19.dp)
                    )
                }

                // Cụm phóng to / thu nhỏ (+ / −) dọc gọn giống Google Maps
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(fabBg)
                        .border(1.dp, fabBorder, RoundedCornerShape(18.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = fabSize, height = if (isCompactCover && !isFullscreen) 28.dp else 33.dp)
                            .clickable(onClick = onZoomIn),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Add, "Phóng to", Modifier.size(18.dp), tint = fabIconTint)
                    }
                    Box(
                        modifier = Modifier
                            .width(fabSize * 0.65f)
                            .height(0.8.dp)
                            .background(fabBorder)
                    )
                    Box(
                        modifier = Modifier
                            .size(width = fabSize, height = if (isCompactCover && !isFullscreen) 28.dp else 33.dp)
                            .clickable(onClick = onZoomOut),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Remove, "Thu nhỏ", Modifier.size(18.dp), tint = fabIconTint)
                    }
                }

                // Nút tròn Định vị vị trí hiện tại (Google Maps My Location FAB!)
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover && !isFullscreen) 36.dp else 44.dp)
                        .clip(CircleShape)
                        .background(fabBg)
                        .border(
                            width = if (followMyLocation && hasRealLocationFix) 1.5.dp else 1.dp,
                            color = if (followMyLocation && hasRealLocationFix) Color(0xFF1A73E8) else fabBorder,
                            shape = CircleShape
                        )
                        .clickable(onClick = onRecenterMyLocation),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (followMyLocation && hasRealLocationFix) Icons.Outlined.GpsFixed else Icons.Outlined.MyLocation,
                        contentDescription = "Về vị trí hiện tại",
                        tint = if (followMyLocation && hasRealLocationFix) Color(0xFF1A73E8) else fabIconTint,
                        modifier = Modifier.size(if (isCompactCover && !isFullscreen) 18.dp else 22.dp)
                    )
                }
            }

            // 4. GÓC DƯỚI TRÁI: TỐC ĐỘ NỔI + BIỂN P.127 + ĐỊA CHỈ THẬT + CHẠY THỬ NHANH
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = 10.dp, end = 64.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    // Cụm Phương tiện 3D + Tốc độ + Biển P.127 chuẩn Buồng lái Pro
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isOverSpeed) Color(0xE6B91C1C) else Color(0xF0FFFFFF))
                            .border(1.dp, Color(0x280F172A), RoundedCornerShape(14.dp))
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Cute3dVehiclePreviewBadge(
                            vehicleType = vehicleType,
                            size = 24.dp,
                            animateBounce = false
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "$speedKmh",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black,
                                color = if (isOverSpeed) Color.White else Color(0xFF0F172A),
                                lineHeight = 15.sp
                            )
                            Text(
                                text = "km/h",
                                fontSize = 7.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isOverSpeed) Color(0xFFFECACA) else Color(0xFF64748B)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                                .border(2.5.dp, Color(0xFFDC2626), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("$limitKmh", fontSize = 9.5.sp, fontWeight = FontWeight.Black, color = Color(0xFF0F172A))
                        }
                    }

                    if (!navState.isRouteActive) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (navState.isDemoSimulating) Color(0xFFEA4335) else Color(0xD91A73E8))
                                .clickable(onClick = onToggleDemo)
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (navState.isDemoSimulating) "Dừng thử" else "Chạy thử",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                if (currentRoadLabel.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xD90F172A))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = currentRoadLabel,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 5. THẺ GHIM ĐỎ ĐIỂM CHỌN TRÊN BẢN ĐỒ (KHI NHẤN GIỮ BẤT KỲ ĐIỂM NÀO GIỐNG GOOGLE MAPS!)
        val pinLat = navState.pinnedLat
        val pinLon = navState.pinnedLon
        if (pinLat != null && pinLon != null) {
            val pinDist = if (hasRealLocationFix) {
                DrivingRouteEngine.formatDistanceShort(
                    VietnamTrafficRadarEngine.haversineMeters(liveUserLat, liveUserLon, pinLat, pinLon).roundToInt()
                )
            } else ""
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isDarkCanvas) Color(0xFF111827) else Color.White)
                    .then(if (isFullscreen && !isCompactCover) Modifier.navigationBarsPadding() else Modifier)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Place, null, Modifier.size(20.dp), tint = Color(0xFFEA4335))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = navState.pinnedLabel.ifBlank { "Điểm đã ghim trên bản đồ" },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDarkCanvas) Color.White else Color(0xFF0F172A),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (pinDist.isNotBlank()) {
                        Text(
                            text = "Cách vị trí của bạn $pinDist",
                            fontSize = 9.5.sp,
                            color = if (isDarkCanvas) Color(0xFF94A3B8) else Color(0xFF64748B)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xFF1A73E8))
                        .clickable(onClick = onNavigateToPinned)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Outlined.Directions, null, Modifier.size(14.dp), tint = Color.White)
                    Text("Chỉ đường", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "Bỏ ghim",
                    tint = if (isDarkCanvas) Color(0xFF94A3B8) else Color(0xFF64748B),
                    modifier = Modifier.size(18.dp).clickable(onClick = onClearPinned)
                )
            }
        }

        // 6. THANH ETA & ĐIỀU KHIỂN LỘ TRÌNH ĐÁY BẢN ĐỒ GIỐNG HỆT GOOGLE MAPS (Bắt đầu / Toàn tuyến / Lộ trình / Dừng)
        if (navState.isRouteActive) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isDarkCanvas) Color(0xFF111827) else Color.White)
                    .then(if (isFullscreen && !isCompactCover) Modifier.navigationBarsPadding() else Modifier)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(
                        text = "${(navState.remainingDurationSec / 60).coerceAtLeast(1)} phút (${DrivingRouteEngine.formatDistanceShort(navState.remainingDistanceMeters)})",
                        fontSize = if (isCompactCover) 12.sp else 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF0F9D58),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            if (etaClockText.isNotBlank()) append("Đến $etaClockText · ")
                            append(navState.destinationLabel.ifBlank { "Điểm đến" })
                        },
                        fontSize = 9.5.sp,
                        color = if (isDarkCanvas) Color(0xFF94A3B8) else Color(0xFF475569),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (!followMyLocation) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0xFF1A73E8))
                                .clickable(onClick = onStartTurnByTurn)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("Bắt đầu", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0x221A73E8))
                                .clickable(onClick = onFitRouteOverview)
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Text("Toàn tuyến", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A73E8))
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (showRouteSteps) Color(0xFF1A73E8) else Color(0x221A73E8))
                            .clickable(onClick = onToggleSteps)
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Lộ trình",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (showRouteSteps) Color.White else Color(0xFF1A73E8)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFFEA4335))
                            .clickable(onClick = onClearRoute)
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text("Dừng", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawGoogleBlueLocationDot(
    center: Offset,
    headingDeg: Float
) {
    // Vòng độ chính xác xanh nhạt đặc trưng Google Maps
    drawCircle(color = Color(0x2E4285F4), radius = 34f, center = center)
    drawCircle(color = Color(0x4D4285F4), radius = 34f, center = center, style = Stroke(width = 1.4f))
    // Chùm định hướng phía trước
    rotate(degrees = headingDeg, pivot = center) {
        val beam = Path().apply {
            moveTo(center.x, center.y)
            lineTo(center.x - 18f, center.y - 36f)
            lineTo(center.x + 18f, center.y - 36f)
            close()
        }
        drawPath(
            path = beam,
            brush = Brush.verticalGradient(
                colors = listOf(Color(0x004285F4), Color(0x664285F4)),
                startY = center.y - 36f,
                endY = center.y
            )
        )
    }
    // Chấm xanh dương Google Maps viền trắng sắc nét
    drawCircle(color = Color(0x33000000), radius = 12f, center = Offset(center.x, center.y + 1.5f))
    drawCircle(color = Color.White, radius = 11f, center = center)
    drawCircle(color = Color(0xFF4285F4), radius = 8f, center = center)
}

private fun DrawScope.drawGoogleMapsRedPin(
    tip: Offset,
    scale: Float = 1f
) {
    val r = 13f * scale
    val headCy = tip.y - 25f * scale
    // Bóng đổ dưới chân ghim
    drawOval(
        color = Color(0x44000000),
        topLeft = Offset(tip.x - 8f * scale, tip.y - 3f * scale),
        size = Size(16f * scale, 6f * scale)
    )
    // Hình giọt nước đỏ đặc trưng Google Maps (#EA4335)
    val pinPath = Path().apply {
        moveTo(tip.x, tip.y)
        cubicTo(
            tip.x - r * 0.45f, tip.y - 10f * scale,
            tip.x - r, headCy + r * 0.65f,
            tip.x - r, headCy
        )
        cubicTo(
            tip.x - r, headCy - r * 0.75f,
            tip.x - r * 0.55f, headCy - r,
            tip.x, headCy - r
        )
        cubicTo(
            tip.x + r * 0.55f, headCy - r,
            tip.x + r, headCy - r * 0.75f,
            tip.x + r, headCy
        )
        cubicTo(
            tip.x + r, headCy + r * 0.65f,
            tip.x + r * 0.45f, tip.y - 10f * scale,
            tip.x, tip.y
        )
        close()
    }
    drawPath(pinPath, color = Color(0xFFEA4335))
    drawPath(pinPath, color = Color.White, style = Stroke(width = 2.2f * scale, join = StrokeJoin.Round))
    drawCircle(color = Color(0xFFB31412), radius = 4.6f * scale, center = Offset(tip.x, headCy))
}

private fun headingToCompassVi(deg: Float): String {
    val norm = ((deg % 360f) + 360f) % 360f
    return when {
        norm < 22.5f || norm >= 337.5f -> "Hướng Bắc"
        norm < 67.5f -> "Đông Bắc"
        norm < 112.5f -> "Hướng Đông"
        norm < 157.5f -> "Đông Nam"
        norm < 202.5f -> "Hướng Nam"
        norm < 247.5f -> "Tây Nam"
        norm < 292.5f -> "Hướng Tây"
        else -> "Tây Bắc"
    }
}

@Composable
private fun DrivingCompactMediaCard(
    media: MediaPlaybackSnapshot,
    cardColor: Color,
    borderCol: Color,
    textMain: Color,
    textSub: Color,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val artBitmap = remember(media.artwork) { media.artwork?.asImageBitmap() }
    val accent = Color(media.accentColorHex)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cardColor)
            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            if (artBitmap != null) {
                Image(bitmap = artBitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Outlined.MusicNote, null, Modifier.size(20.dp), tint = accent)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = media.title.ifBlank { "Nhạc khi lái xe" },
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = textMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = media.artist.ifBlank { "Chưa có bài hát đang phát" },
                fontSize = 10.sp,
                color = textSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)).clickable(onClick = onPrev),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.SkipPrevious, "Bài trước", Modifier.size(18.dp), tint = textMain)
            }
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(accent).clickable(onClick = onPlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    "Phát / Tạm dừng",
                    Modifier.size(20.dp),
                    tint = Color.White
                )
            }
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)).clickable(onClick = onNext),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.SkipNext, "Bài tiếp", Modifier.size(18.dp), tint = textMain)
            }
        }
    }
}

@Composable
private fun DrivingBottomActionBtn(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    bg: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(15.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = Color.White)
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun DrivingSavedPlacesDialog(
    initialHome: String,
    initialWork: String,
    isNight: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var home by remember { mutableStateOf(initialHome) }
    var work by remember { mutableStateOf(initialWork) }
    val bg = if (isNight) Color(0xFF141B2B) else Color.White
    val textMain = if (isNight) Color.White else Color(0xFF0F172A)
    val textSub = if (isNight) Color(0xFF94A3B8) else Color(0xFF475569)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(bg)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Địa chỉ dẫn đường 1 chạm", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = textMain)
            Text("Nhập địa chỉ Nhà & Công ty để bấm 1 chạm mở ngay Google Maps khi lái xe.", fontSize = 11.5.sp, color = textSub)
            OutlinedTextField(
                value = home,
                onValueChange = { home = it },
                label = { Text("Địa chỉ Nhà") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = work,
                onValueChange = { work = it },
                label = { Text("Địa chỉ Công ty") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Huỷ") }
                Spacer(Modifier.width(6.dp))
                Button(onClick = { onSave(home, work) }) { Text("Lưu địa chỉ") }
            }
        }
    }
}

private fun hasFineOrCoarseLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

private fun isDeviceLocationEnabled(context: Context): Boolean = runCatching {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@runCatching false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        lm.isLocationEnabled
    } else {
        lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }
}.getOrDefault(false)

private fun openDeviceLocationSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

private fun isBetterLocation(candidate: Location, currentBest: Location?): Boolean {
    if (currentBest == null) return true
    val timeDelta = candidate.time - currentBest.time
    val isSignificantlyNewer = timeDelta > 15_000L
    val isSignificantlyOlder = timeDelta < -15_000L
    if (isSignificantlyNewer) return true
    if (isSignificantlyOlder) return false

    val accuracyDelta = (candidate.accuracy - currentBest.accuracy).toInt()
    val isMoreAccurate = accuracyDelta < 0
    val isSignificantlyLessAccurate = accuracyDelta > 120
    if (isMoreAccurate) return true
    if (timeDelta > 0L && !isSignificantlyLessAccurate) return true
    return false
}

@SuppressLint("MissingPermission")
private fun startAccurateLocationTracking(
    context: Context,
    lm: LocationManager?,
    listener: LocationListener,
    onFix: (Location) -> Unit
): CancellationSignal {
    val signal = CancellationSignal()
    if (lm == null) return signal

    val providersToCheck = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        add(LocationManager.PASSIVE_PROVIDER)
    }

    // 1. Lấy ngay vị trí gần nhất chính xác nhất từ tất cả nguồn (Fused/GPS/Network/Passive) để bản đồ nhảy về đúng vị trí trong <50ms!
    var bestLast: Location? = null
    for (p in providersToCheck) {
        runCatching {
            val loc = lm.getLastKnownLocation(p)
            if (loc != null && isBetterLocation(loc, bestLast)) {
                bestLast = loc
            }
        }
    }
    bestLast?.let { onFix(it) }

    // 2. Gọi getCurrentLocation (Android 11+) để ép máy định vị tức thì cả trong nhà lẫn ngoài trời như Google Maps!
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val instantProviders = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        for (p in instantProviders) {
            runCatching {
                if (lm.isProviderEnabled(p)) {
                    lm.getCurrentLocation(p, signal, context.mainExecutor) { loc ->
                        if (loc != null) onFix(loc)
                    }
                }
            }
        }
    }

    // 3. Đăng ký lắng nghe liên tục trên cả FUSED_PROVIDER, GPS_PROVIDER và NETWORK_PROVIDER!
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching {
            if (lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 1000L, 1f, listener)
            }
        }
    }
    runCatching {
        if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, listener)
        }
    }
    runCatching {
        if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 3f, listener)
        }
    }
    return signal
}

private fun isBluetoothAudioConnected(context: Context): Boolean = runCatching {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
    am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
        dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
}.getOrDefault(false)

private fun buildDisplayLaunchBundle(displayId: Int): Bundle? {
    if (displayId == Display.DEFAULT_DISPLAY || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val opts = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        runCatching {
            opts.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            )
        }
    }
    return opts.toBundle()
}

private fun launchGoogleMapsNavigation(context: Context, destination: String, displayId: Int) {
    val encoded = Uri.encode(destination)
    val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded&mode=d")).apply {
        setPackage("com.google.android.apps.maps")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val bundle = buildDisplayLaunchBundle(displayId)
    val launched = runCatching {
        if (bundle != null) context.startActivity(navIntent, bundle) else context.startActivity(navIntent)
        true
    }.getOrDefault(false)
    if (!launched) {
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            if (bundle != null) context.startActivity(fallback, bundle) else context.startActivity(fallback)
        }.onFailure {
            Toast.makeText(context, "Chưa cài Google Maps trên thiết bị", Toast.LENGTH_SHORT).show()
        }
    }
}

private fun launchGoogleMapsApp(context: Context, displayId: Int) {
    val launch = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com"))
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val bundle = buildDisplayLaunchBundle(displayId)
    runCatching {
        if (bundle != null) context.startActivity(launch, bundle) else context.startActivity(launch)
    }.onFailure {
        Toast.makeText(context, "Không thể mở Google Maps", Toast.LENGTH_SHORT).show()
    }
}

private fun openPhoneDialer(context: Context, displayId: Int) {
    val dial = Intent(Intent.ACTION_DIAL).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    val bundle = buildDisplayLaunchBundle(displayId)
    runCatching {
        if (bundle != null) context.startActivity(dial, bundle) else context.startActivity(dial)
    }
}

private fun Context.findHostActivity(): Activity? {
    var cur: Context? = this
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur
        cur = cur.baseContext
    }
    return null
}
