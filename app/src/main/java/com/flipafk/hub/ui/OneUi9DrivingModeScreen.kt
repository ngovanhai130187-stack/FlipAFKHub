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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.driving.DrivingHudOverlayController
import com.flipafk.hub.driving.VietnamTrafficRadarEngine
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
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
    val isFloatingHudRunning by DrivingHudOverlayController.isRunningFlow.collectAsState()

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var destinationInput by remember { mutableStateOf("") }
    var btCarConnected by remember { mutableStateOf(isBluetoothAudioConnected(context)) }
    var showPlacesDialog by remember { mutableStateOf(false) }

    // Trạng thái Người đọc Tiếng Việt (TextToSpeech)
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }
    var lastSpokenText by remember { mutableStateOf("Chạm vào bất kỳ biển báo hoặc đèn giao thông để nghe người đọc hướng dẫn.") }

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
    val speedLimitKmh = settings.drivingSpeedLimitKmh.coerceIn(40, 120)
    val effectiveSpeedKmh = if (gpsActive && gpsSpeedKmh > 0) gpsSpeedKmh else manualTestSpeedKmh
    val isOverSpeed = effectiveSpeedKmh > speedLimitKmh

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
        gpsActive = granted
        Toast.makeText(
            context,
            if (granted) "Đã bật đo tốc độ GPS trực tiếp" else "Chưa cấp quyền vị trí — dùng nút thử tốc độ − / +",
            Toast.LENGTH_SHORT
        ).show()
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

    // Lắng nghe tốc độ GPS thực tế & cập nhật Radar Camera phạt nguội / Đèn đỏ / Giới hạn tốc độ trực tiếp!
    DisposableEffect(context, gpsActive, hasLocationPermission) {
        if (!gpsActive || !hasLocationPermission) {
            onDispose { }
        } else {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (location.hasSpeed()) {
                        gpsSpeedKmh = (location.speed * 3.6f).roundToInt().coerceAtLeast(0)
                    }
                    VietnamTrafficRadarEngine.updateLocation(location.latitude, location.longitude)
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            registerGpsSpeedListener(lm, listener)
            onDispose {
                runCatching { lm?.removeUpdates(listener) }
            }
        }
    }

    // Tự động đọc cảnh báo khi sắp tới Camera phạt nguội thực tế từ Radar GPS!
    var lastSpokenCamId by remember { mutableStateOf("") }
    LaunchedEffect(radarState.nearestCamera?.id, radarState.nearestCamera?.distanceMeters, voiceEnabled, ttsReady) {
        val cam = radarState.nearestCamera ?: return@LaunchedEffect
        if (cam.distanceMeters in 1..550 && cam.id != lastSpokenCamId && voiceEnabled && ttsReady) {
            lastSpokenCamId = cam.id
            val lim = cam.speedLimitKmh ?: radarState.detectedRoadMaxSpeedKmh ?: speedLimitKmh
            speakVietnamese(
                "Cảnh báo! Phía trước ${cam.distanceMeters} mét có ${cam.name}. Giới hạn tốc độ $lim ki lô mét trên giờ.",
                false
            )
        }
    }

    // Cảnh báo giọng nói tự động khi vượt quá tốc độ giới hạn (giãn cách tối thiểu 12 giây)
    LaunchedEffect(effectiveSpeedKmh, speedLimitKmh, voiceEnabled, ttsReady) {
        if (effectiveSpeedKmh > speedLimitKmh && voiceEnabled && ttsReady) {
            val now = System.currentTimeMillis()
            if (now - lastOverSpeedVoiceAtMs >= 12_000L) {
                lastOverSpeedVoiceAtMs = now
                speakVietnamese(
                    "Cảnh báo quá tốc độ! Bạn đang chạy $effectiveSpeedKmh ki lô mét trên giờ, vượt quá giới hạn $speedLimitKmh ki lô mét trên giờ. Vui lòng giảm tốc độ.",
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
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                horizontal = if (isCompactCover) 8.dp else 14.dp,
                vertical = if (isCompactCover) 6.dp else 10.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 10.dp)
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

            // 2. THANH NGƯỜI ĐỌC GIỌNG NÓI TIẾNG VIỆT TRỰC TIẾP (TTS)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            Brush.horizontalGradient(
                                if (isSpeaking) listOf(Color(0xFF059669), Color(0xFF0284C7))
                                else listOf(Color(0xFF1E3A8A), Color(0xFF0F766E))
                            )
                        )
                        .clickable {
                            speakVietnamese(
                                "Tốc độ hiện tại $effectiveSpeedKmh ki lô mét trên giờ. Giới hạn $speedLimitKmh ki lô mét trên giờ. Đèn hiện tại: ${activeLight.title}. Biển đang xem: ${selectedSign.name}.",
                                true
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = if (isCompactCover) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isCompactCover) 34.dp else 40.dp)
                            .clip(CircleShape)
                            .background(Color(0x33FFFFFF)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isSpeaking) Icons.Outlined.GraphicEq else Icons.Outlined.RecordVoiceOver,
                            contentDescription = "Người đọc tiếng Việt",
                            tint = Color.White,
                            modifier = Modifier.size(if (isCompactCover) 19.dp else 22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isSpeaking) "● Người đọc đang phát (Tiếng Việt)"
                            else if (voiceEnabled) "Người đọc Tiếng Việt đang BẬT · Chạm để đọc tóm tắt"
                            else "Người đọc đang TẮT · Chạm để đọc thử",
                            fontSize = if (isCompactCover) 10.sp else 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFD1FAE5),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = lastSpokenText,
                            fontSize = if (isCompactCover) 10.5.sp else 12.sp,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 15.sp
                        )
                    }
                }
            }

            // 3. ĐỒNG HỒ TỐC ĐỘ GPS & GIỚI HẠN TỐC ĐỘ (DÙNG NÚT − / +)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(speedCardBg)
                        .border(1.5.dp, speedBorderColor, RoundedCornerShape(20.dp))
                        .padding(if (isCompactCover) 10.dp else 13.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Số tốc độ hiện tại
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "$effectiveSpeedKmh",
                                fontSize = if (isCompactCover) 34.sp else 44.sp,
                                fontWeight = FontWeight.Black,
                                color = if (isOverSpeed) Color(0xFFFCA5A5) else textMain
                            )
                            Column(modifier = Modifier.padding(bottom = 5.dp)) {
                                Text(
                                    text = "km/h",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isOverSpeed) Color(0xFFFECACA) else textSub
                                )
                                Text(
                                    text = if (isOverSpeed) "VƯỢT +${effectiveSpeedKmh - speedLimitKmh}"
                                    else if (gpsActive) "GPS trực tiếp"
                                    else "An toàn",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isOverSpeed) Color(0xFFEF4444) else Color(0xFF22C55E)
                                )
                            }
                        }

                        // Biển tròn giới hạn tốc độ P.127 thật + nút tăng giảm (− / +) khoảng cách thoáng!
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isCompactCover) 34.dp else 38.dp)
                                    .clip(CircleShape)
                                    .background(cardElevated)
                                    .clickable {
                                        val idx = SPEED_LIMIT_PRESETS.indexOfFirst { it >= speedLimitKmh }.coerceAtLeast(0)
                                        val nextLim = SPEED_LIMIT_PRESETS[(idx - 1).coerceAtLeast(0)]
                                        onUpdateSettings(settings.copy(drivingSpeedLimitKmh = nextLim))
                                        speakVietnamese("Giới hạn tốc độ đặt thành $nextLim ki lô mét trên giờ.", false)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("−", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = textMain)
                            }
                            VnRoadSignBadge(
                                visualType = RoadSignVisualType.SPEED_LIMIT,
                                badgeText = "$speedLimitKmh",
                                size = if (isCompactCover) 44.dp else 52.dp
                            )
                            Box(
                                modifier = Modifier
                                    .size(if (isCompactCover) 34.dp else 38.dp)
                                    .clip(CircleShape)
                                    .background(cardElevated)
                                    .clickable {
                                        val idx = SPEED_LIMIT_PRESETS.indexOfFirst { it >= speedLimitKmh }.coerceAtLeast(0)
                                        val nextLim = SPEED_LIMIT_PRESETS[(idx + 1).coerceAtMost(SPEED_LIMIT_PRESETS.lastIndex)]
                                        onUpdateSettings(settings.copy(drivingSpeedLimitKmh = nextLim))
                                        speakVietnamese("Giới hạn tốc độ đặt thành $nextLim ki lô mét trên giờ.", false)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("+", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = textMain)
                            }
                        }
                    }

                    // Hàng nút GPS + Thử cảnh báo tốc độ (−5 / +5)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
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
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (gpsActive) "● GPS Đang bật" else "Bật tốc độ GPS",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text("Thử tốc độ:", fontSize = 10.sp, color = textSub)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardElevated)
                                .clickable { manualTestSpeedKmh = (manualTestSpeedKmh - 10).coerceAtLeast(0) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text("−10", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain)
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardElevated)
                                .clickable { manualTestSpeedKmh = (manualTestSpeedKmh + 10).coerceAtMost(140) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text("+10", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain)
                        }
                    }
                }
            }

            // 3.5. RADAR CAMERA PHẠT NGUỘI & ĐÈN ĐỎ TRỰC TIẾP (OSM + DỮ LIỆU VN) + HUD NỔI CHẠY CÙNG GOOGLE MAPS!
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(cardColor)
                        .border(1.dp, borderCol, RoundedCornerShape(22.dp))
                        .padding(if (isCompactCover) 10.dp else 13.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Icon(Icons.Outlined.Videocam, null, Modifier.size(18.dp), tint = Color(0xFFFF9F0A))
                            Column {
                                Text(
                                    text = "Radar Camera phạt nguội & Đèn đỏ",
                                    fontSize = if (isCompactCover) 12.sp else 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain
                                )
                                Text(
                                    text = if (radarState.detectedRoadName.isNotBlank()) {
                                        "${radarState.detectedRoadName} · ${radarState.sourceLabel}"
                                    } else {
                                        radarState.sourceLabel
                                    },
                                    fontSize = 10.sp,
                                    color = textSub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (radarState.detectedRoadMaxSpeedKmh != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x28DC2626))
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "Đường ${radarState.detectedRoadMaxSpeedKmh} km/h",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFFF453A)
                                )
                            }
                        }
                    }

                    // 2 ô tóm tắt Camera gần nhất & Đèn tín hiệu gần nhất
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val cam = radarState.nearestCamera
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(cardElevated)
                                .clickable {
                                    if (cam != null) {
                                        speakVietnamese("Camera phạt nguội gần nhất cách ${cam.distanceMeters} mét: ${cam.name}.", true)
                                    } else {
                                        speakVietnamese("Bật GPS để quét trực tiếp các điểm camera phạt nguội xung quanh bạn.", true)
                                    }
                                }
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text("Camera phạt nguội", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFFF9F0A))
                            Text(
                                text = if (cam != null) "${cam.distanceMeters}m" else if (gpsActive) "An toàn" else "Chờ GPS",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = textMain
                            )
                            Text(
                                text = cam?.name ?: "Quét bán kính 2 km",
                                fontSize = 9.5.sp,
                                color = textSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val light = radarState.nearestTrafficLight
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(cardElevated)
                                .clickable {
                                    if (light != null) {
                                        speakVietnamese("Giao lộ đèn tín hiệu giao thông gần nhất cách ${light.distanceMeters} mét.", true)
                                    } else {
                                        speakVietnamese("Bật GPS để phát hiện trước các ngã tư có đèn đỏ phía trước.", true)
                                    }
                                }
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text("Ngã tư Đèn đỏ", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF30D158))
                            Text(
                                text = if (light != null) "${light.distanceMeters}m" else if (gpsActive) "${radarState.lightsInAreaCount} điểm" else "Chờ GPS",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = textMain
                            )
                            Text(
                                text = light?.name ?: "Phát hiện tự động OSM",
                                fontSize = 9.5.sp,
                                color = textSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Nút vàng/xanh Apple: CHẠY SONG SONG HUD NỔI CÙNG GOOGLE MAPS!
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier
                                .weight(1.35f)
                                .clip(RoundedCornerShape(16.dp))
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
                                        speedLimitKmh = radarState.detectedRoadMaxSpeedKmh ?: speedLimitKmh,
                                        enableVoice = voiceEnabled
                                    )
                                    if (started) {
                                        val q = destinationInput.trim()
                                        if (q.isNotBlank()) {
                                            launchGoogleMapsNavigation(context, q, targetDisplayId)
                                        } else {
                                            launchGoogleMapsApp(context, targetDisplayId)
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Outlined.Navigation, null, Modifier.size(16.dp), tint = Color.White)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isFloatingHudRunning) "Đang bật HUD · Mở Google Maps" else "Chạy cùng Google Maps (HUD nổi)",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isFloatingHudRunning) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0x33FF453A))
                                    .clickable { DrivingHudOverlayController.stop() }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Tắt HUD", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF453A))
                            }
                        }
                    }
                }
            }

            // 4. BẢNG ĐÈN TÍN HIỆU GIAO THÔNG (ĐỎ / VÀNG / XANH + ĐẾM NGƯỢC + NGƯỜI ĐỌC)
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

            // 6. CHỈ ĐƯỜNG NHANH GOOGLE MAPS (VỀ NHÀ · CÔNG TY · TRẠM XĂNG · BÃI ĐỖ · BỆNH VIỆN)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardColor)
                        .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                        .padding(if (isCompactCover) 10.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.Navigation, null, Modifier.size(17.dp), tint = Color(0xFF10B981))
                            Text(
                                text = "Dẫn đường nhanh (Google Maps)",
                                fontSize = if (isCompactCover) 12.sp else 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = textMain
                            )
                        }
                        Text(
                            text = "Sửa địa chỉ",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF38BDF8),
                            modifier = Modifier.clickable { showPlacesDialog = true }
                        )
                    }

                    // Ô nhập điểm đến gọn
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(cardElevated)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.Search, null, Modifier.size(17.dp), tint = textSub)
                        Box(modifier = Modifier.weight(1f)) {
                            if (destinationInput.isBlank()) {
                                Text(
                                    text = "Nhập địa chỉ cần dẫn đường...",
                                    fontSize = 12.sp,
                                    color = textSub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = destinationInput,
                                onValueChange = { destinationInput = it },
                                singleLine = true,
                                textStyle = TextStyle(color = textMain, fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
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
                                        speakVietnamese("Đang mở dẫn đường đến $q.", false)
                                        launchGoogleMapsNavigation(context, q, targetDisplayId)
                                    } else {
                                        launchGoogleMapsApp(context, targetDisplayId)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("Đi ngay", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    // Hàng nút điểm đến 1 chạm
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        quickDestinations.forEach { dest ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(cardElevated)
                                    .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (dest.isSavedPlace && dest.query.isBlank()) {
                                            showPlacesDialog = true
                                        } else {
                                            speakVietnamese("Bắt đầu dẫn đường tới ${dest.label}.", false)
                                            launchGoogleMapsNavigation(context, dest.query, targetDisplayId)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(dest.accent.copy(alpha = 0.2f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(dest.icon, null, Modifier.size(16.dp), tint = dest.accent)
                                }
                                Column {
                                    Text(dest.label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = textMain)
                                    Text(dest.subLabel, fontSize = 9.5.sp, color = textSub, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // 7. TRÌNH PHÁT NHẠC LÁI XE SIÊU GỌN & THANH TÁC VỤ NHANH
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

@SuppressLint("MissingPermission")
private fun registerGpsSpeedListener(lm: LocationManager?, listener: LocationListener) {
    if (lm == null) return
    runCatching {
        if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1200L, 1f, listener)
        }
    }
    runCatching {
        if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2500L, 5f, listener)
        }
    }
    runCatching {
        val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        if (last != null) {
            VietnamTrafficRadarEngine.updateLocation(last.latitude, last.longitude)
        }
    }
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
