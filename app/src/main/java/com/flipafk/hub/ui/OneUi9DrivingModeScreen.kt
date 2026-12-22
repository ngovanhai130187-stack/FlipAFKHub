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
import androidx.compose.animation.core.animateFloatAsState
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
import com.flipafk.hub.driving.TrafficHazardType
import com.flipafk.hub.driving.TrafficRadarSnapshot
import com.flipafk.hub.driving.VietnamTrafficRadarEngine
import com.flipafk.hub.model.DrivingVehicleType
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.PixdeskNotificationListenerService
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

private enum class DrivingSignCategory(val label: String) {
    ALL("Tất cả"),
    PROHIBITION("Biển Cấm"),
    WARNING("Nguy hiểm"),
    COMMAND_SPEED("Tốc độ & Hiệu lệnh")
}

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

private enum class RoadSignVisualType {
    NO_ENTRY,
    NO_CARS,
    NO_LEFT_TURN,
    NO_RIGHT_TURN,
    NO_U_TURN,
    NO_STOP_PARK,
    NO_PARKING,
    STOP_OCTAGON,
    SPEED_LIMIT,
    SPEED_CAMERA,
    WARN_TRAFFIC_LIGHT,
    WARN_SCHOOL,
    WARN_PEDESTRIAN,
    WARN_SHARP_BEND,
    WARN_RAILWAY,
    CMD_ROUNDABOUT,
    INFO_URBAN_ZONE,
    INFO_HIGHWAY
}

private data class VietnameseRoadSign(
    val code: String,
    val name: String,
    val category: DrivingSignCategory,
    val visualType: RoadSignVisualType,
    val badgeText: String = "",
    val shortHint: String,
    val detailRule: String,
    val voiceText: String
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

private val VIETNAMESE_ROAD_SIGNS: List<VietnameseRoadSign> = listOf(
    VietnameseRoadSign(
        code = "P.127",
        name = "Tốc độ tối đa 50 km/h",
        category = DrivingSignCategory.COMMAND_SPEED,
        visualType = RoadSignVisualType.SPEED_LIMIT,
        badgeText = "50",
        shortHint = "Khu đông dân cư",
        detailRule = "Không được chạy vượt quá 50 km/h trên đoạn đường hai chiều hoặc một chiều 1 làn trong khu đông dân cư.",
        voiceText = "Biển báo P 127. Giới hạn tốc độ tối đa 50 ki lô mét trên giờ. Vui lòng giữ tốc độ an toàn trong khu đông dân cư."
    ),
    VietnameseRoadSign(
        code = "P.127",
        name = "Tốc độ tối đa 60 km/h",
        category = DrivingSignCategory.COMMAND_SPEED,
        visualType = RoadSignVisualType.SPEED_LIMIT,
        badgeText = "60",
        shortHint = "Đường đôi đô thị",
        detailRule = "Tốc độ tối đa 60 km/h áp dụng cho đường đôi có dải phân cách giữa hoặc đường 1 chiều từ 2 làn trở lên trong đô thị.",
        voiceText = "Biển báo P 127. Giới hạn tốc độ tối đa 60 ki lô mét trên giờ. Áp dụng cho đường đôi trong khu đông dân cư."
    ),
    VietnameseRoadSign(
        code = "P.127",
        name = "Tốc độ tối đa 80 km/h",
        category = DrivingSignCategory.COMMAND_SPEED,
        visualType = RoadSignVisualType.SPEED_LIMIT,
        badgeText = "80",
        shortHint = "Quốc lộ / Vành đai",
        detailRule = "Tốc độ tối đa 80 km/h trên đường ngoài khu đông dân cư. Giữ khoảng cách tối thiểu 55 mét với xe phía trước.",
        voiceText = "Biển báo P 127. Giới hạn tốc độ tối đa 80 ki lô mét trên giờ. Hãy giữ khoảng cách an toàn tối thiểu 55 mét."
    ),
    VietnameseRoadSign(
        code = "CAM",
        name = "Camera phạt nguội",
        category = DrivingSignCategory.COMMAND_SPEED,
        visualType = RoadSignVisualType.SPEED_CAMERA,
        badgeText = "CAM",
        shortHint = "Giám sát tốc độ & đèn",
        detailRule = "Khu vực có camera giám sát giao thông tự động: tuân thủ đúng tốc độ, vạch kẻ đường, làn xe và tín hiệu đèn.",
        voiceText = "Chú ý phía trước có khu vực camera phạt nguội. Vui lòng đi đúng làn đường, tuân thủ tín hiệu đèn và tốc độ quy định."
    ),
    VietnameseRoadSign(
        code = "R.122",
        name = "Dừng lại (STOP)",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.STOP_OCTAGON,
        badgeText = "STOP",
        shortHint = "Bắt buộc dừng hẳn xe",
        detailRule = "Mọi phương tiện bắt buộc phải dừng hẳn xe trước vạch dừng, quan sát an toàn hai phía rồi mới được tiếp tục đi.",
        voiceText = "Biển báo R 122. Dừng lại. Bạn bắt buộc phải dừng hẳn xe, quan sát an toàn hai hướng trước khi đi tiếp."
    ),
    VietnameseRoadSign(
        code = "P.102",
        name = "Cấm đi ngược chiều",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.NO_ENTRY,
        shortHint = "Không được đi vào",
        detailRule = "Cấm tất cả các loại xe đi vào theo chiều đặt biển (trừ xe ưu tiên đang làm nhiệm vụ theo quy định).",
        voiceText = "Biển báo P 102. Cấm đi ngược chiều. Tuyệt đối không được rẽ hoặc đi thẳng vào đường có biển này."
    ),
    VietnameseRoadSign(
        code = "P.103a",
        name = "Cấm xe ô tô",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.NO_CARS,
        shortHint = "Cấm mọi loại ô tô",
        detailRule = "Cấm tất cả các loại xe cơ giới (ô tô con, xe tải, xe khách, kể cả mô tô 3 bánh) đi qua đoạn đường này.",
        voiceText = "Biển báo P 103 a. Cấm xe ô tô. Xe ô tô không được phép đi vào tuyến đường phía trước."
    ),
    VietnameseRoadSign(
        code = "P.123a",
        name = "Cấm rẽ trái",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.NO_LEFT_TURN,
        shortHint = "Không rẽ trái (được quay đầu)",
        detailRule = "Cấm rẽ trái tại nút giao phía trước. Theo quy chuẩn mới, biển P.123a không cấm quay đầu xe nếu không có biển P.124a.",
        voiceText = "Biển báo P 123 a. Cấm rẽ trái tại nút giao phía trước."
    ),
    VietnameseRoadSign(
        code = "P.123b",
        name = "Cấm rẽ phải",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.NO_RIGHT_TURN,
        shortHint = "Không rẽ phải",
        detailRule = "Cấm tất cả các loại xe rẽ phải tại vị trí nút giao phía trước.",
        voiceText = "Biển báo P 123 b. Cấm rẽ phải tại nút giao phía trước."
    ),
    VietnameseRoadSign(
        code = "P.124a",
        name = "Cấm quay đầu xe",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.NO_U_TURN,
        shortHint = "Không quay đầu (được rẽ trái)",
        detailRule = "Cấm quay đầu xe theo kiểu chữ U tại nút giao. Biển này không cấm rẽ trái.",
        voiceText = "Biển báo P 124 a. Cấm quay đầu xe. Vui lòng tiếp tục di chuyển đến điểm cho phép quay đầu."
    ),
    VietnameseRoadSign(
        code = "P.130",
        name = "Cấm dừng và đỗ xe",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.NO_STOP_PARK,
        shortHint = "Cấm cả dừng lẫn đỗ",
        detailRule = "Cấm tất cả xe cơ giới dừng tạm thời và đỗ xe ở phía đường có đặt biển báo này.",
        voiceText = "Biển báo P 130. Cấm dừng xe và đỗ xe trên đoạn đường này."
    ),
    VietnameseRoadSign(
        code = "P.131a",
        name = "Cấm đỗ xe",
        category = DrivingSignCategory.PROHIBITION,
        visualType = RoadSignVisualType.NO_PARKING,
        shortHint = "Được dừng tạm, cấm đỗ",
        detailRule = "Cấm đỗ xe lâu dài. Bạn chỉ được dừng tạm thời khi có người lái trên xe và bật đèn báo hiệu theo quy định.",
        voiceText = "Biển báo P 131 a. Cấm đỗ xe. Không được đỗ xe rời khỏi vị trí lái trên đoạn đường này."
    ),
    VietnameseRoadSign(
        code = "W.209",
        name = "Giao nhau có đèn tín hiệu",
        category = DrivingSignCategory.WARNING,
        visualType = RoadSignVisualType.WARN_TRAFFIC_LIGHT,
        shortHint = "Chú ý đèn Đỏ/Vàng/Xanh",
        detailRule = "Báo trước sắp đến giao lộ điều khiển bằng đèn tín hiệu giao thông. Chủ động giảm tốc và chuẩn bị dừng khi đèn vàng/đỏ.",
        voiceText = "Biển cảnh báo W 209. Phía trước là giao lộ có đèn tín hiệu giao thông. Hãy giảm tốc độ và chú ý quan sát đèn."
    ),
    VietnameseRoadSign(
        code = "W.225",
        name = "Trẻ em / Trường học",
        category = DrivingSignCategory.WARNING,
        visualType = RoadSignVisualType.WARN_SCHOOL,
        shortHint = "Giảm tốc dưới 40 km/h",
        detailRule = "Báo trước gần đến đoạn đường có trẻ em, trường học, nhà trẻ thường đi ngang qua. Giảm tốc độ và sẵn sàng phanh.",
        voiceText = "Biển cảnh báo W 225. Khu vực trường học có trẻ em qua đường. Vui lòng giảm tốc độ và hết sức chú ý quan sát."
    ),
    VietnameseRoadSign(
        code = "W.224",
        name = "Người đi bộ cắt ngang",
        category = DrivingSignCategory.WARNING,
        visualType = RoadSignVisualType.WARN_PEDESTRIAN,
        shortHint = "Nhường đường vạch kẻ trắng",
        detailRule = "Báo trước sắp đến vạch kẻ đường dành cho người đi bộ sang đường. Phải giảm tốc và nhường đường cho người đi bộ.",
        voiceText = "Biển cảnh báo W 224. Có đường người đi bộ cắt ngang phía trước. Hãy giảm tốc và nhường đường cho người đi bộ."
    ),
    VietnameseRoadSign(
        code = "W.201",
        name = "Chỗ ngoặt nguy hiểm",
        category = DrivingSignCategory.WARNING,
        visualType = RoadSignVisualType.WARN_SHARP_BEND,
        shortHint = "Khúc cua gấp — không vượt",
        detailRule = "Báo trước sắp có khúc cua gấp nguy hiểm. Giảm tốc độ, đi đúng phần đường bên phải và tuyệt đối không vượt xe.",
        voiceText = "Biển cảnh báo W 201. Phía trước có chỗ ngoặt nguy hiểm. Vui lòng giảm tốc độ và không vượt xe trong khúc cua."
    ),
    VietnameseRoadSign(
        code = "W.210",
        name = "Giao nhau với đường sắt",
        category = DrivingSignCategory.WARNING,
        visualType = RoadSignVisualType.WARN_RAILWAY,
        shortHint = "Ưu tiên tàu hỏa tuyệt đối",
        detailRule = "Báo trước sắp giao cắt với đường sắt. Quan sát thanh chắn, đèn chuông và dừng cách ray tối thiểu 5 mét khi có tàu.",
        voiceText = "Biển cảnh báo W 210. Phía trước giao nhau với đường sắt. Hãy giảm tốc độ, chú ý tín hiệu chuông đèn và thanh chắn."
    ),
    VietnameseRoadSign(
        code = "R.303",
        name = "Chạy theo vòng xuyến",
        category = DrivingSignCategory.COMMAND_SPEED,
        visualType = RoadSignVisualType.CMD_ROUNDABOUT,
        shortHint = "Nhường xe bên trái",
        detailRule = "Bắt buộc đi vòng ngược chiều kim đồng hồ qua đảo an toàn. Tại nơi có biển vòng xuyến phải nhường đường cho xe đi từ bên trái.",
        voiceText = "Biển hiệu lệnh R 303. Phía trước là vòng xuyến. Hãy giảm tốc độ và nhường đường cho các phương tiện đi từ bên trái."
    ),
    VietnameseRoadSign(
        code = "R.420",
        name = "Bắt đầu khu đông dân cư",
        category = DrivingSignCategory.COMMAND_SPEED,
        visualType = RoadSignVisualType.INFO_URBAN_ZONE,
        badgeText = "ĐÔ THỊ",
        shortHint = "Tối đa 50–60 km/h",
        detailRule = "Báo hiệu bắt đầu phạm vi khu đông dân cư: tốc độ tối đa 50 km/h (đường 2 chiều) hoặc 60 km/h (đường đôi có dải phân cách).",
        voiceText = "Biển báo R 420. Bắt đầu vào khu đông dân cư. Tốc độ tối đa là 50 ki lô mét trên giờ với đường hai chiều, và 60 ki lô mét trên giờ với đường đôi."
    ),
    VietnameseRoadSign(
        code = "I.437",
        name = "Đường cao tốc",
        category = DrivingSignCategory.COMMAND_SPEED,
        visualType = RoadSignVisualType.INFO_HIGHWAY,
        badgeText = "CAO TỐC",
        shortHint = "Tốc độ 60–120 km/h",
        detailRule = "Chỉ dành cho xe cơ giới đủ điều kiện. Không dừng đỗ làn khẩn cấp trừ sự cố, giữ khoảng cách an toàn 70–100 mét.",
        voiceText = "Biển chỉ dẫn đường cao tốc. Vui lòng tuân thủ tốc độ tối thiểu và tối đa theo từng làn, giữ khoảng cách an toàn với xe phía trước."
    )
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

    // Trạng thái Bảng chỉ dẫn Biển báo giao thông VN
    var selectedCategory by remember { mutableStateOf(DrivingSignCategory.ALL) }
    var selectedSign by remember { mutableStateOf(VIETNAMESE_ROAD_SIGNS.first()) }

    val voiceEnabled = settings.drivingVoiceEnabled
    val vehicleType = settings.drivingVehicleType
    val activeLimitKmh = radarState.detectedRoadMaxSpeedKmh ?: settings.drivingSpeedLimitKmh.coerceIn(40, 120)
    val speedLimitKmh = settings.drivingSpeedLimitKmh.coerceIn(40, 120)
    val effectiveSpeedKmh = when {
        navState.isDemoSimulating && navState.simulatedSpeedKmh > 0 -> navState.simulatedSpeedKmh
        gpsActive && gpsSpeedKmh > 0 -> gpsSpeedKmh
        else -> manualTestSpeedKmh
    }
    val isOverSpeed = effectiveSpeedKmh > activeLimitKmh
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

    val speakVietnamese: (String, Boolean) -> Unit = remember(ttsEngine, ttsReady, voiceEnabled) {
        { text, force ->
            lastSpokenText = text
            if (force || voiceEnabled) {
                val engine = ttsEngine
                if (engine != null && ttsReady) {
                    runCatching {
                        engine.stop()
                        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pixdesk_drive_${System.currentTimeMillis()}")
                    }
                }
            }
        }
    }

    // Khởi tạo bộ đọc giọng nói Tiếng Việt (vi-VN)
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
                        engine.setSpeechRate(1.02f)
                        engine.setPitch(1.0f)
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                isSpeaking = true
                            }

                            override fun onDone(utteranceId: String?) {
                                isSpeaking = false
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                isSpeaking = false
                            }
                        })
                    }
                    ttsEngine = engine
                    ttsReady = true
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

    // Đọc lời chào ngắn khi mở chế độ lái xe (nếu người đọc đang bật)
    LaunchedEffect(ttsReady) {
        if (ttsReady && voiceEnabled) {
            delay(350)
            speakVietnamese(
                "Chế độ hỗ trợ lái xe đã sẵn sàng. Giới hạn tốc độ hiện tại là $speedLimitKmh ki lô mét trên giờ. Chúc bạn lái xe an toàn.",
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

    // Tự động đọc giọng nói hướng dẫn theo lộ trình (rẽ trái, rẽ phải, đi thẳng, vòng xuyến, tên đường)!
    var lastSpokenNavSeq by remember { mutableLongStateOf(0L) }
    LaunchedEffect(navState.voiceCueSeq, voiceEnabled, ttsReady) {
        if (navState.voiceCueSeq > lastSpokenNavSeq && navState.latestVoiceCue.isNotBlank() && ttsReady) {
            lastSpokenNavSeq = navState.voiceCueSeq
            speakVietnamese(navState.latestVoiceCue, false)
        }
    }

    // Tự động đọc cảnh báo khi sắp tới Camera phạt nguội / Đèn giao thông / Biển báo thực tế từ Radar GPS!
    var lastSpokenCamId by remember { mutableStateOf("") }
    var lastSpokenLightId by remember { mutableStateOf("") }
    var lastSpokenSignId by remember { mutableStateOf("") }
    LaunchedEffect(radarState.nearestCamera?.id, radarState.nearestCamera?.distanceMeters, voiceEnabled, ttsReady) {
        val cam = radarState.nearestCamera ?: return@LaunchedEffect
        if (cam.distanceMeters in 1..520 && cam.id != lastSpokenCamId && voiceEnabled && ttsReady) {
            lastSpokenCamId = cam.id
            val lim = cam.speedLimitKmh ?: radarState.detectedRoadMaxSpeedKmh ?: speedLimitKmh
            speakVietnamese(
                "Cảnh báo! Phía trước ${cam.distanceMeters} mét có ${cam.name}. Giới hạn tốc độ $lim ki lô mét trên giờ.",
                false
            )
        }
    }
    LaunchedEffect(radarState.nearestTrafficLight?.id, radarState.nearestTrafficLight?.distanceMeters, voiceEnabled, ttsReady) {
        val light = radarState.nearestTrafficLight ?: return@LaunchedEffect
        if (light.distanceMeters in 1..200 && light.id != lastSpokenLightId && voiceEnabled && ttsReady) {
            lastSpokenLightId = light.id
            speakVietnamese(
                "Phía trước ${light.distanceMeters} mét có đèn tín hiệu giao thông. Chuẩn bị giảm tốc.",
                false
            )
        }
    }
    LaunchedEffect(radarState.nearestRoadSign?.id, radarState.nearestRoadSign?.distanceMeters, voiceEnabled, ttsReady) {
        val sign = radarState.nearestRoadSign ?: return@LaunchedEffect
        if (sign.distanceMeters in 1..180 && sign.id != lastSpokenSignId && voiceEnabled && ttsReady) {
            lastSpokenSignId = sign.id
            speakVietnamese(
                "Chú ý phía trước ${sign.distanceMeters} mét có ${sign.name}.",
                false
            )
        }
    }

    // Cảnh báo giọng nói tự động khi vượt quá tốc độ giới hạn (giãn cách tối thiểu 12 giây)
    LaunchedEffect(effectiveSpeedKmh, activeLimitKmh, voiceEnabled, ttsReady) {
        if (effectiveSpeedKmh > activeLimitKmh && voiceEnabled && ttsReady) {
            val now = System.currentTimeMillis()
            if (now - lastOverSpeedVoiceAtMs >= 12_000L) {
                lastOverSpeedVoiceAtMs = now
                speakVietnamese(
                    "Cảnh báo quá tốc độ! Bạn đang chạy $effectiveSpeedKmh ki lô mét trên giờ, vượt quá giới hạn $activeLimitKmh ki lô mét trên giờ. Vui lòng giảm tốc độ.",
                    false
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

    // Giữ màn hình luôn sáng trong lúc lái xe & tự bật DND nếu người dùng chọn
    DisposableEffect(context) {
        val activity = context.findHostActivity()
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val enabledDndHere = settings.drivingAutoDnd && !QuickActionsController.lastKnownState.dndEnabled
        if (enabledDndHere) {
            runCatching { quickActions.toggleDnd() }
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (enabledDndHere && QuickActionsController.lastKnownState.dndEnabled) {
                runCatching { quickActions.toggleDnd() }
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

    val filteredSigns = remember(selectedCategory) {
        if (selectedCategory == DrivingSignCategory.ALL) VIETNAMESE_ROAD_SIGNS
        else VIETNAMESE_ROAD_SIGNS.filter { it.category == selectedCategory }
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
            // 1. THANH TIÊU ĐỀ GỌN ĐẸP: ĐỒNG HỒ + NGƯỜI ĐỌC TIẾNG VIỆT + SÁNG/TỐI + DND
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(if (isCompactCover) 18.dp else 22.dp))
                        .background(cardColor)
                        .border(1.dp, borderCol, RoundedCornerShape(if (isCompactCover) 18.dp else 22.dp))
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
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = timeStr,
                                    fontSize = if (isCompactCover) 18.sp else 23.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = textMain
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (btCarConnected) Color(0xFF10B981) else Color(0xFF2563EB))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (btCarConnected) "BT Xe" else "Lái xe",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                            Text(
                                text = "$dateStr · Pin ${toggleState.batteryPercent}%",
                                fontSize = if (isCompactCover) 9.5.sp else 11.sp,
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
                        // Nút Không làm phiền (DND)
                        Box(
                            modifier = Modifier
                                .size(if (isCompactCover) 32.dp else 38.dp)
                                .clip(CircleShape)
                                .background(if (toggleState.dndEnabled) Color(0xFF8B5CF6) else cardElevated)
                                .clickable { quickActions.toggleDnd() },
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

            // 1.5. THANH CHUYỂN TAB GỌN ĐẸP (Bản đồ & Lộ trình | Biển báo & Đèn | Nhạc & Nhanh)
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
                    listOf("Bản đồ & Lộ trình", "Biển báo & Đèn", "Nhạc & Nhanh").forEachIndexed { idx, label ->
                        val sel = drivingTab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) Color(0xFF0A84FF) else Color.Transparent)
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

                // 3. ĐỒNG HỒ LÁI XE THỂ THAO (ANALOG + DIGITAL) + TỐC ĐỘ ĐI + BIỂN GIỚI HẠN P.127 + CHỌN BIỂU TƯỢNG LOẠI XE!
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(speedCardBg)
                            .border(1.5.dp, speedBorderColor, RoundedCornerShape(20.dp))
                            .padding(if (isCompactCover) 9.dp else 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Đồng hồ tốc độ dạng cung tròn thể thao (Analog + Digital)
                            DrivingSpeedometerGauge(
                                speedKmh = effectiveSpeedKmh,
                                limitKmh = activeLimitKmh,
                                isOverSpeed = isOverSpeed,
                                isNight = isNight,
                                size = if (isCompactCover) 92.dp else 112.dp
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = if (isOverSpeed) "⚠ VƯỢT +${effectiveSpeedKmh - activeLimitKmh} km/h"
                                    else if (navState.isDemoSimulating) "● Đang chạy thử lộ trình"
                                    else if (hasRealLocationFix) "● Đã định vị GPS · ${headingToCompassVi(activeHeadingDeg)}"
                                    else if (!hasLocationPermission) "Chưa cấp quyền Vị trí (bấm Bật GPS)"
                                    else if (!isLocationServiceEnabled) "Vị trí (GPS) đang tắt trên máy"
                                    else "Đang dò tín hiệu GPS...",
                                    fontSize = if (isCompactCover) 10.sp else 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isOverSpeed) Color(0xFFFF453A) else if (hasRealLocationFix) Color(0xFF22C55E) else Color(0xFFF59E0B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = currentRoadLabel.ifBlank { if (hasRealLocationFix) "Đã khóa vị trí hiện tại" else "Chạm nút ◎ trên bản đồ để định vị ngay" },
                                    fontSize = if (isCompactCover) 10.5.sp else 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = textMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                // Biển giới hạn tốc độ P.127 + nút chỉnh − / +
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

                                    VnRoadSignBadge(
                                        visualType = RoadSignVisualType.SPEED_LIMIT,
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

                        // Chọn Biểu tượng Loại xe hiển thị trực tiếp trên Bản đồ & HUD!
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DrivingVehicleType.entries.forEach { vt ->
                                val selected = vehicleType == vt
                                val iconGlyph = when (vt) {
                                    DrivingVehicleType.CAR -> "🚗"
                                    DrivingVehicleType.SUV -> "🚙"
                                    DrivingVehicleType.MOTORBIKE -> "🏍"
                                    DrivingVehicleType.TRUCK -> "🚚"
                                    DrivingVehicleType.ARROW -> "➤"
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (selected) Color(0xFF0A84FF) else cardElevated)
                                        .clickable {
                                            onUpdateSettings(settings.copy(drivingVehicleType = vt))
                                            DrivingHudOverlayController.updateVehicleType(vt)
                                            speakVietnamese("Đã chọn biểu tượng ${vt.label} trên bản đồ.", false)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(iconGlyph, fontSize = 11.sp)
                                    Text(
                                        text = vt.shortLabel,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color.White else textMain
                                    )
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

                // 3.2. THANH NGƯỜI ĐỌC GIỌNG NÓI TIẾNG VIỆT GỌN
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.horizontalGradient(
                                    if (isSpeaking) listOf(Color(0xFF059669), Color(0xFF0284C7))
                                    else listOf(Color(0xFF1E3A8A), Color(0xFF0F766E))
                                )
                            )
                            .clickable {
                                val nextStepText = navState.nextStep?.buildVietnameseInstruction(navState.distanceToNextManeuverMeters)
                                    ?: "Chưa chọn điểm đến lộ trình."
                                speakVietnamese(
                                    "Tốc độ $effectiveSpeedKmh ki lô mét trên giờ, giới hạn $activeLimitKmh. $nextStepText",
                                    true
                                )
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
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
                                            vehicleType = vehicleType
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

            // TAB 1: BẢNG ĐÈN TÍN HIỆU GIAO THÔNG & 20 BIỂN BÁO GIAO THÔNG VIỆT NAM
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
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.Traffic, null, Modifier.size(18.dp), tint = activeLight.color)
                            Text(
                                text = "Đèn tín hiệu giao thông",
                                fontSize = if (isCompactCover) 12.sp else 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = textMain
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                    text = if (lightAutoCycle) "● Tự chạy (${lightSecondsLeft}s)" else "Chạy thử đèn",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (lightAutoCycle) Color.White else textMain
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(activeLight.color)
                                    .clickable { speakVietnamese(activeLight.voiceAnnouncement, true) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text("Đọc", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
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

            // 5. BẢNG CHỈ DẪN BIỂN BÁO GIAO THÔNG VIỆT NAM (20 BIỂN CHUẨN + NGƯỜI ĐỌC TIẾNG VIỆT)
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
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.Signpost, null, Modifier.size(18.dp), tint = Color(0xFFF59E0B))
                            Text(
                                text = "Bảng chỉ dẫn biển báo giao thông",
                                fontSize = if (isCompactCover) 12.sp else 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = textMain
                            )
                        }
                        Text(
                            text = "${filteredSigns.size} biển",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF38BDF8)
                        )
                    }

                    // Thẻ chi tiết biển báo đang chọn + nút Người đọc trực tiếp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardElevated)
                            .border(1.dp, Color(0x3038BDF8), RoundedCornerShape(16.dp))
                            .clickable { speakVietnamese(selectedSign.voiceText, true) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        VnRoadSignBadge(
                            visualType = selectedSign.visualType,
                            badgeText = selectedSign.badgeText,
                            size = if (isCompactCover) 48.dp else 56.dp
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFF2563EB))
                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                ) {
                                    Text(selectedSign.code, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                                Text(
                                    text = selectedSign.name,
                                    fontSize = if (isCompactCover) 11.5.sp else 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain,
                                    maxLines = 1,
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
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF10B981))
                                .clickable { speakVietnamese(selectedSign.voiceText, true) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.VolumeUp, "Đọc biển báo", Modifier.size(18.dp), tint = Color.White)
                        }
                    }

                    // Bộ lọc nhóm biển báo (Tất cả · Biển Cấm · Nguy hiểm · Tốc độ & Hiệu lệnh)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DrivingSignCategory.entries.forEach { cat ->
                            val selected = selectedCategory == cat
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) Color(0xFF2563EB) else cardElevated)
                                    .clickable { selectedCategory = cat }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = cat.label,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color.White else textMain
                                )
                            }
                        }
                    }

                    // Lưới biển báo trực quan — chạm bất kỳ biển nào để xem luật & nghe người đọc!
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
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (active) Color(0x283B82F6) else cardElevated)
                                            .border(
                                                width = if (active) 1.5.dp else 1.dp,
                                                color = if (active) Color(0xFF3B82F6) else borderCol,
                                                shape = RoundedCornerShape(14.dp)
                                            )
                                            .clickable {
                                                selectedSign = sign
                                                speakVietnamese(sign.voiceText, false)
                                            }
                                            .padding(horizontal = 4.dp, vertical = 7.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        VnRoadSignBadge(
                                            visualType = sign.visualType,
                                            badgeText = sign.badgeText,
                                            size = if (isCompactCover) 36.dp else 40.dp
                                        )
                                        Text(
                                            text = sign.name,
                                            fontSize = if (isCompactCover) 9.sp else 9.8.sp,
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
 * Đồng hồ lái xe Analog + Digital thể thao bằng Compose Canvas (V1.0.8).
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

                    // Ghim Camera phạt nguội, Đèn giao thông & Biển báo thực tế trên bản đồ
                    radarState.nearbyPoints.forEach { hazard ->
                        val pt = latLonToMap(hazard.lat, hazard.lon)
                        val col = when (hazard.type) {
                            TrafficHazardType.SPEED_CAMERA -> Color(0xFFEA4335)
                            TrafficHazardType.TRAFFIC_LIGHT -> Color(0xFFFBBC04)
                            TrafficHazardType.SCHOOL_ZONE -> Color(0xFFF97316)
                            else -> Color(0xFF1A73E8)
                        }
                        drawCircle(Color.White, radius = 9.5f, center = pt)
                        drawCircle(col, radius = 6.5f, center = pt)
                        drawCircle(Color.White, radius = 2.4f, center = pt)
                    }

                    // Vị trí hiện tại thực tế của người dùng (đặt ĐÚNG theo toạ độ GPS thật dù đang kéo bản đồ hay xem toàn tuyến!)
                    val userPos = latLonToMap(liveUserLat, liveUserLon)
                    if (hasRealLocationFix || navState.isDemoSimulating) {
                        if (speedKmh >= 4 || navState.isDemoSimulating || vehicleType != DrivingVehicleType.ARROW) {
                            drawVehicleIconOnMap(
                                center = userPos,
                                headingDeg = smoothHeading,
                                vehicleType = vehicleType
                            )
                        } else {
                            drawGoogleBlueLocationDot(
                                center = userPos,
                                headingDeg = smoothHeading
                            )
                        }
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
                    // Cụm Tốc độ + Biển P.127 chuẩn Google Maps
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isOverSpeed) Color(0xE6B91C1C) else Color(0xF0FFFFFF))
                            .border(1.dp, Color(0x280F172A), RoundedCornerShape(14.dp))
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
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

private fun DrawScope.drawVehicleIconOnMap(
    center: Offset,
    headingDeg: Float,
    vehicleType: DrivingVehicleType
) {
    // Vòng phát sáng GPS quanh xe
    drawCircle(
        color = Color(0x380A84FF),
        radius = 30f,
        center = center
    )
    rotate(degrees = headingDeg, pivot = center) {
        // Chùm sáng đèn pha định hướng phía trước
        val beamPath = Path().apply {
            moveTo(center.x, center.y - 8f)
            lineTo(center.x - 19f, center.y - 44f)
            lineTo(center.x + 19f, center.y - 44f)
            close()
        }
        drawPath(
            path = beamPath,
            brush = Brush.verticalGradient(
                colors = listOf(Color(0x0038BDF8), Color(0x5538BDF8)),
                startY = center.y - 44f,
                endY = center.y - 6f
            )
        )

        when (vehicleType) {
            DrivingVehicleType.CAR -> {
                // Thân ô tô con góc nhìn từ trên
                drawRoundRect(
                    color = Color(0xFF2563EB),
                    topLeft = Offset(center.x - 11f, center.y - 19f),
                    size = Size(22f, 38f),
                    cornerRadius = CornerRadius(7f, 7f)
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(center.x - 11f, center.y - 19f),
                    size = Size(22f, 38f),
                    cornerRadius = CornerRadius(7f, 7f),
                    style = Stroke(width = 2.2f)
                )
                // Kính chắn gió trước & sau
                drawRoundRect(
                    color = Color(0xFFBAE6FD),
                    topLeft = Offset(center.x - 8f, center.y - 11f),
                    size = Size(16f, 8f),
                    cornerRadius = CornerRadius(3f, 3f)
                )
                drawRoundRect(
                    color = Color(0xFF7DD3FC),
                    topLeft = Offset(center.x - 7.5f, center.y + 6f),
                    size = Size(15f, 6f),
                    cornerRadius = CornerRadius(3f, 3f)
                )
            }
            DrivingVehicleType.SUV -> {
                drawRoundRect(
                    color = Color(0xFF059669),
                    topLeft = Offset(center.x - 13f, center.y - 21f),
                    size = Size(26f, 42f),
                    cornerRadius = CornerRadius(6f, 6f)
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(center.x - 13f, center.y - 21f),
                    size = Size(26f, 42f),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = 2.4f)
                )
                drawRoundRect(
                    color = Color(0xFFA7F3D0),
                    topLeft = Offset(center.x - 9.5f, center.y - 12f),
                    size = Size(19f, 9f),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )
                drawRoundRect(
                    color = Color(0xFF6EE7B7),
                    topLeft = Offset(center.x - 9f, center.y + 6f),
                    size = Size(18f, 9f),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )
            }
            DrivingVehicleType.MOTORBIKE -> {
                // Tay lái xe máy
                drawLine(Color.White, Offset(center.x - 13f, center.y - 8f), Offset(center.x + 13f, center.y - 8f), strokeWidth = 3.5f, cap = StrokeCap.Round)
                // Thân xe máy gọn
                drawRoundRect(
                    color = Color(0xFFF59E0B),
                    topLeft = Offset(center.x - 6f, center.y - 17f),
                    size = Size(12f, 34f),
                    cornerRadius = CornerRadius(6f, 6f)
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(center.x - 6f, center.y - 17f),
                    size = Size(12f, 34f),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = 2f)
                )
                // Mũ bảo hiểm người lái
                drawCircle(Color(0xFF0F172A), radius = 5.5f, center = Offset(center.x, center.y - 1f))
                drawCircle(Color.White, radius = 5.5f, center = Offset(center.x, center.y - 1f), style = Stroke(width = 1.6f))
            }
            DrivingVehicleType.TRUCK -> {
                // Thùng xe tải
                drawRoundRect(
                    color = Color(0xFFE2E8F0),
                    topLeft = Offset(center.x - 12f, center.y - 6f),
                    size = Size(24f, 28f),
                    cornerRadius = CornerRadius(3f, 3f)
                )
                // Cabin đầu xe
                drawRoundRect(
                    color = Color(0xFFDC2626),
                    topLeft = Offset(center.x - 11.5f, center.y - 22f),
                    size = Size(23f, 14f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                drawRoundRect(
                    color = Color(0xFFBAE6FD),
                    topLeft = Offset(center.x - 9f, center.y - 19f),
                    size = Size(18f, 6f),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }
            DrivingVehicleType.ARROW -> {
                val arrow = Path().apply {
                    moveTo(center.x, center.y - 21f)
                    lineTo(center.x + 15f, center.y + 15f)
                    lineTo(center.x, center.y + 7f)
                    lineTo(center.x - 15f, center.y + 15f)
                    close()
                }
                drawPath(arrow, color = Color(0xFF0A84FF))
                drawPath(arrow, color = Color.White, style = Stroke(width = 2.6f, join = StrokeJoin.Round))
            }
        }
    }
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

/**
 * Vẽ biển báo giao thông Việt Nam chuẩn QCVN bằng Compose Canvas (sắc nét ở mọi kích thước & DPI).
 */
@Composable
private fun VnRoadSignBadge(
    visualType: RoadSignVisualType,
    badgeText: String,
    size: Dp
) {
    val red = Color(0xFFDC2626)
    val yellow = Color(0xFFFACC15)
    val blue = Color(0xFF1D4ED8)
    val green = Color(0xFF15803D)
    val dark = Color(0xFF0F172A)

    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.46f
            val ringW = r * 0.22f

            when (visualType) {
                RoadSignVisualType.NO_ENTRY -> {
                    drawCircle(color = red, radius = r, center = Offset(cx, cy))
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(cx - r * 0.62f, cy - r * 0.16f),
                        size = Size(r * 1.24f, r * 0.32f),
                        cornerRadius = CornerRadius(r * 0.08f, r * 0.08f)
                    )
                }

                RoadSignVisualType.NO_CARS -> {
                    drawCircle(color = Color.White, radius = r, center = Offset(cx, cy))
                    drawCircle(color = red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                    // Hình thân ô tô đơn giản
                    drawRoundRect(
                        color = dark,
                        topLeft = Offset(cx - r * 0.42f, cy - r * 0.05f),
                        size = Size(r * 0.84f, r * 0.28f),
                        cornerRadius = CornerRadius(r * 0.08f, r * 0.08f)
                    )
                    drawRoundRect(
                        color = dark,
                        topLeft = Offset(cx - r * 0.26f, cy - r * 0.25f),
                        size = Size(r * 0.52f, r * 0.22f),
                        cornerRadius = CornerRadius(r * 0.08f, r * 0.08f)
                    )
                    drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.85f)
                }

                RoadSignVisualType.NO_LEFT_TURN, RoadSignVisualType.NO_RIGHT_TURN -> {
                    drawCircle(color = Color.White, radius = r, center = Offset(cx, cy))
                    drawCircle(color = red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                    val dir = if (visualType == RoadSignVisualType.NO_LEFT_TURN) -1f else 1f
                    val arrowStroke = r * 0.14f
                    drawLine(dark, Offset(cx - dir * r * 0.15f, cy + r * 0.42f), Offset(cx - dir * r * 0.15f, cy - r * 0.08f), strokeWidth = arrowStroke, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx - dir * r * 0.15f, cy - r * 0.08f), Offset(cx + dir * r * 0.34f, cy - r * 0.08f), strokeWidth = arrowStroke, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx + dir * r * 0.16f, cy - r * 0.28f), Offset(cx + dir * r * 0.38f, cy - r * 0.08f), strokeWidth = arrowStroke, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx + dir * r * 0.16f, cy + r * 0.12f), Offset(cx + dir * r * 0.38f, cy - r * 0.08f), strokeWidth = arrowStroke, cap = StrokeCap.Round)
                    drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.85f)
                }

                RoadSignVisualType.NO_U_TURN -> {
                    drawCircle(color = Color.White, radius = r, center = Offset(cx, cy))
                    drawCircle(color = red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                    val arrowStroke = r * 0.13f
                    drawLine(dark, Offset(cx + r * 0.22f, cy + r * 0.42f), Offset(cx + r * 0.22f, cy - r * 0.12f), strokeWidth = arrowStroke, cap = StrokeCap.Round)
                    drawArc(
                        color = dark,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(cx - r * 0.22f, cy - r * 0.34f),
                        size = Size(r * 0.44f, r * 0.44f),
                        style = Stroke(arrowStroke, cap = StrokeCap.Round)
                    )
                    drawLine(dark, Offset(cx - r * 0.22f, cy - r * 0.12f), Offset(cx - r * 0.22f, cy + r * 0.26f), strokeWidth = arrowStroke, cap = StrokeCap.Round)
                    drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.85f)
                }

                RoadSignVisualType.NO_STOP_PARK -> {
                    drawCircle(color = blue, radius = r, center = Offset(cx, cy))
                    drawCircle(color = red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                    drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.9f)
                    drawLine(red, Offset(cx + r * 0.58f, cy - r * 0.58f), Offset(cx - r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.9f)
                }

                RoadSignVisualType.NO_PARKING -> {
                    drawCircle(color = blue, radius = r, center = Offset(cx, cy))
                    drawCircle(color = red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                    drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.9f)
                }

                RoadSignVisualType.STOP_OCTAGON -> {
                    val oct = Path()
                    for (i in 0 until 8) {
                        val angle = Math.toRadians(22.5 + i * 45.0)
                        val px = cx + (r * cos(angle)).toFloat()
                        val py = cy + (r * sin(angle)).toFloat()
                        if (i == 0) oct.moveTo(px, py) else oct.lineTo(px, py)
                    }
                    oct.close()
                    drawPath(oct, color = red)
                    drawPath(oct, color = Color.White, style = Stroke(r * 0.10f))
                }

                RoadSignVisualType.SPEED_LIMIT -> {
                    drawCircle(color = Color.White, radius = r, center = Offset(cx, cy))
                    drawCircle(color = red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                }

                RoadSignVisualType.SPEED_CAMERA -> {
                    drawRoundRect(
                        color = blue,
                        topLeft = Offset(w * 0.08f, h * 0.14f),
                        size = Size(w * 0.84f, h * 0.72f),
                        cornerRadius = CornerRadius(w * 0.16f, w * 0.16f)
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.08f, h * 0.14f),
                        size = Size(w * 0.84f, h * 0.72f),
                        cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                        style = Stroke(w * 0.05f)
                    )
                }

                RoadSignVisualType.WARN_TRAFFIC_LIGHT,
                RoadSignVisualType.WARN_SCHOOL,
                RoadSignVisualType.WARN_PEDESTRIAN,
                RoadSignVisualType.WARN_SHARP_BEND,
                RoadSignVisualType.WARN_RAILWAY -> {
                    val tri = Path().apply {
                        moveTo(cx, h * 0.10f)
                        lineTo(w * 0.90f, h * 0.86f)
                        lineTo(w * 0.10f, h * 0.86f)
                        close()
                    }
                    drawPath(tri, color = yellow)
                    drawPath(tri, color = red, style = Stroke(width = w * 0.11f, join = StrokeJoin.Round))

                    when (visualType) {
                        RoadSignVisualType.WARN_TRAFFIC_LIGHT -> {
                            drawRoundRect(
                                color = dark,
                                topLeft = Offset(cx - w * 0.09f, h * 0.34f),
                                size = Size(w * 0.18f, h * 0.40f),
                                cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
                            )
                            drawCircle(Color(0xFFEF4444), w * 0.045f, Offset(cx, h * 0.42f))
                            drawCircle(Color(0xFFF59E0B), w * 0.045f, Offset(cx, h * 0.54f))
                            drawCircle(Color(0xFF22C55E), w * 0.045f, Offset(cx, h * 0.66f))
                        }
                        RoadSignVisualType.WARN_SCHOOL -> {
                            drawCircle(dark, w * 0.06f, Offset(cx - w * 0.08f, h * 0.48f))
                            drawLine(dark, Offset(cx - w * 0.08f, h * 0.54f), Offset(cx - w * 0.08f, h * 0.74f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
                            drawCircle(dark, w * 0.048f, Offset(cx + w * 0.09f, h * 0.54f))
                            drawLine(dark, Offset(cx + w * 0.09f, h * 0.59f), Offset(cx + w * 0.09f, h * 0.74f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
                        }
                        RoadSignVisualType.WARN_PEDESTRIAN -> {
                            for (k in -2..2) {
                                drawLine(
                                    color = dark,
                                    start = Offset(cx + k * w * 0.09f, h * 0.66f),
                                    end = Offset(cx + k * w * 0.11f, h * 0.76f),
                                    strokeWidth = w * 0.045f,
                                    cap = StrokeCap.Round
                                )
                            }
                            drawCircle(dark, w * 0.05f, Offset(cx, h * 0.44f))
                            drawLine(dark, Offset(cx, h * 0.49f), Offset(cx, h * 0.62f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                        }
                        RoadSignVisualType.WARN_SHARP_BEND -> {
                            val bend = Path().apply {
                                moveTo(cx - w * 0.08f, h * 0.74f)
                                lineTo(cx - w * 0.08f, h * 0.54f)
                                lineTo(cx + w * 0.14f, h * 0.46f)
                            }
                            drawPath(bend, color = dark, style = Stroke(w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        RoadSignVisualType.WARN_RAILWAY -> {
                            drawLine(dark, Offset(cx - w * 0.20f, h * 0.56f), Offset(cx + w * 0.20f, h * 0.56f), strokeWidth = w * 0.05f)
                            drawLine(dark, Offset(cx - w * 0.20f, h * 0.68f), Offset(cx + w * 0.20f, h * 0.68f), strokeWidth = w * 0.05f)
                            for (k in -1..1) {
                                drawLine(dark, Offset(cx + k * w * 0.12f, h * 0.48f), Offset(cx + k * w * 0.12f, h * 0.75f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                            }
                        }
                        else -> Unit
                    }
                }

                RoadSignVisualType.CMD_ROUNDABOUT -> {
                    drawCircle(color = blue, radius = r, center = Offset(cx, cy))
                    drawCircle(color = Color.White, radius = r * 0.52f, center = Offset(cx, cy), style = Stroke(r * 0.15f))
                }

                RoadSignVisualType.INFO_URBAN_ZONE -> {
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.06f, h * 0.16f),
                        size = Size(w * 0.88f, h * 0.68f),
                        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
                    )
                    drawRoundRect(
                        color = dark,
                        topLeft = Offset(w * 0.06f, h * 0.16f),
                        size = Size(w * 0.88f, h * 0.68f),
                        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                        style = Stroke(w * 0.06f)
                    )
                }

                RoadSignVisualType.INFO_HIGHWAY -> {
                    drawRoundRect(
                        color = green,
                        topLeft = Offset(w * 0.06f, h * 0.16f),
                        size = Size(w * 0.88f, h * 0.68f),
                        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.06f, h * 0.16f),
                        size = Size(w * 0.88f, h * 0.68f),
                        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                        style = Stroke(w * 0.05f)
                    )
                }
            }
        }

        // Nhãn chữ cho các biển có ký tự (STOP, 50/60/80, CAM, ĐÔ THỊ, CAO TỐC)
        when (visualType) {
            RoadSignVisualType.SPEED_LIMIT -> {
                Text(
                    text = badgeText,
                    fontSize = (size.value * 0.34f).sp,
                    fontWeight = FontWeight.Black,
                    color = dark
                )
            }
            RoadSignVisualType.STOP_OCTAGON -> {
                Text(
                    text = "STOP",
                    fontSize = (size.value * 0.25f).sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White
                )
            }
            RoadSignVisualType.SPEED_CAMERA -> {
                Icon(Icons.Outlined.Videocam, null, Modifier.size(size * 0.46f), tint = Color.White)
            }
            RoadSignVisualType.INFO_URBAN_ZONE -> {
                Text(
                    text = "ĐÔ THỊ",
                    fontSize = (size.value * 0.19f).sp,
                    fontWeight = FontWeight.Black,
                    color = dark
                )
            }
            RoadSignVisualType.INFO_HIGHWAY -> {
                Text(
                    text = "CT",
                    fontSize = (size.value * 0.30f).sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White
                )
            }
            else -> Unit
        }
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
