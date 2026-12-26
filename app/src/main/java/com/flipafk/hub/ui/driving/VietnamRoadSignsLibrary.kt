package com.flipafk.hub.ui.driving

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.TwoWheeler
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.driving.TrafficHazardType
import com.flipafk.hub.model.DrivingVehicleType
import kotlin.math.cos
import kotlin.math.sin

/**
 * 5 nhóm biển báo chính thức theo Quy chuẩn Quốc gia Việt Nam QCVN 41:2019/BGTVT
 * + nhóm Biển phụ & Radar giao thông trực tiếp.
 */
enum class VnSignGroup(val label: String, val shortLabel: String, val accentColor: Color) {
    ALL("Tất cả", "Tất cả", Color(0xFF38BDF8)),
    PROHIBITION("Biển Cấm (P)", "Biển Cấm", Color(0xFFEF4444)),
    WARNING("Nguy hiểm (W)", "Nguy hiểm", Color(0xFFF59E0B)),
    COMMAND("Hiệu lệnh (R)", "Hiệu lệnh", Color(0xFF2563EB)),
    GUIDE("Chỉ dẫn (I)", "Chỉ dẫn", Color(0xFF10B981)),
    AUXILIARY_RADAR("Biển phụ & Radar", "Phụ & Radar", Color(0xFFA855F7))
}

enum class VnSignVisualType {
    // Nhóm P: Biển Cấm
    PROHIBIT_ALL,
    NO_ENTRY,
    NO_CARS,
    NO_MOTORBIKES,
    NO_TRUCKS,
    NO_LEFT_TURN,
    NO_RIGHT_TURN,
    NO_U_TURN,
    NO_OVERTAKING,
    SPEED_LIMIT,
    NO_STOP_PARK,
    NO_PARKING,
    END_SPEED_LIMIT,
    END_ALL_PROHIBITIONS,
    STOP_OCTAGON,

    // Nhóm W: Biển Nguy hiểm & Cảnh báo
    WARN_LEFT_BEND,
    WARN_RIGHT_BEND,
    WARN_DOUBLE_BEND,
    WARN_CROSSROAD,
    WARN_ROUNDABOUT,
    WARN_PRIORITY_INTERSECTION,
    WARN_GIVE_WAY,
    WARN_TRAFFIC_LIGHT,
    WARN_RAILWAY,
    WARN_STEEP_DESCENT,
    WARN_SPEED_BUMP,
    WARN_PEDESTRIAN,
    WARN_SCHOOL,
    WARN_ROADWORKS,

    // Nhóm R: Biển Hiệu lệnh
    CMD_STRAIGHT,
    CMD_TURN_RIGHT,
    CMD_TURN_LEFT,
    CMD_KEEP_RIGHT,
    CMD_ROUNDABOUT,
    CMD_MIN_SPEED,
    CMD_CARS_ONLY,
    CMD_LANE_GUIDE,
    CMD_URBAN_START,
    CMD_URBAN_END,

    // Nhóm I: Biển Chỉ dẫn / Hướng dẫn
    GUIDE_PRIORITY_ROAD,
    GUIDE_ONE_WAY,
    GUIDE_PARKING,
    GUIDE_PEDESTRIAN_CROSS,
    GUIDE_HOSPITAL,
    GUIDE_FUEL,
    GUIDE_BUS_STOP,
    GUIDE_HIGHWAY,

    // Nhóm S: Biển phụ & Radar
    AUX_DISTANCE,
    AUX_RANGE,
    RADAR_CAMERA,
    LIVE_TRAFFIC_SIGNAL
}

data class VnRoadSignItem(
    val code: String,
    val name: String,
    val group: VnSignGroup,
    val visualType: VnSignVisualType,
    val badgeText: String = "",
    val shortHint: String,
    val detailRule: String,
    val voiceText: String
)

/**
 * Bộ 46 biển báo giao thông đường bộ Việt Nam đầy đủ theo QCVN 41:2019/BGTVT:
 * Biển Cấm (P) · Biển Nguy hiểm (W) · Biển Hiệu lệnh (R) · Biển Chỉ dẫn (I) · Biển Phụ (S) & Radar!
 */
val VIETNAM_QCVN_ROAD_SIGNS: List<VnRoadSignItem> = listOf(
    // ================= 1. BIỂN BÁO CẤM (NHÓM P) =================
    VnRoadSignItem(
        code = "P.130",
        name = "Cấm dừng xe và đỗ xe",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_STOP_PARK,
        shortHint = "Cấm cả dừng lẫn đỗ",
        detailRule = "Cấm các loại xe cơ giới dừng tạm thời và đỗ xe ở phía đường đặt biển. Phạt nặng nếu dừng xe sai quy định.",
        voiceText = "Biển báo P 130. Cấm dừng xe và đỗ xe. Tuyệt đối không dừng hoặc đỗ xe trên đoạn đường này."
    ),
    VnRoadSignItem(
        code = "P.131a",
        name = "Cấm đỗ xe",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_PARKING,
        shortHint = "Cấm đỗ (được dừng tạm)",
        detailRule = "Cấm các loại xe cơ giới đỗ ở phía đường có đặt biển; vẫn được dừng tạm thời đón trả khách nhưng không rời vị trí lái.",
        voiceText = "Biển báo P 131 a. Cấm đỗ xe. Bạn chỉ được dừng tạm thời và không được rời khỏi vị trí lái."
    ),
    VnRoadSignItem(
        code = "P.101",
        name = "Đường cấm",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.PROHIBIT_ALL,
        shortHint = "Cấm mọi phương tiện",
        detailRule = "Báo đường cấm các loại phương tiện đi lại cả hai hướng (trừ các xe ưu tiên theo luật định).",
        voiceText = "Biển báo P 101. Đường cấm tất cả phương tiện qua lại theo cả hai chiều."
    ),
    VnRoadSignItem(
        code = "P.102",
        name = "Cấm đi ngược chiều",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_ENTRY,
        shortHint = "Không được đi vào",
        detailRule = "Cấm tất cả các loại xe đi vào theo chiều đặt biển (trừ các xe ưu tiên theo quy định).",
        voiceText = "Biển báo P 102. Cấm đi ngược chiều. Không được đi vào tuyến đường phía trước."
    ),
    VnRoadSignItem(
        code = "P.103a",
        name = "Cấm xe ô tô",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_CARS,
        shortHint = "Cấm mọi loại ô tô",
        detailRule = "Cấm các loại xe cơ giới kể cả mô tô 3 bánh đi qua, trừ mô tô 2 bánh, xe gắn máy và xe ưu tiên.",
        voiceText = "Biển báo P 103 a. Cấm xe ô tô đi vào đoạn đường phía trước."
    ),
    VnRoadSignItem(
        code = "P.104",
        name = "Cấm xe máy",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_MOTORBIKES,
        shortHint = "Cấm mô tô 2 bánh",
        detailRule = "Báo đường cấm tất cả các loại xe máy đi qua, trừ xe đạp và xe ưu tiên theo quy định.",
        voiceText = "Biển báo P 104. Cấm xe máy đi vào tuyến đường này."
    ),
    VnRoadSignItem(
        code = "P.106a",
        name = "Cấm xe ô tô tải",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_TRUCKS,
        shortHint = "Cấm xe tải > 1.5 tấn",
        detailRule = "Cấm các loại xe ô tô tải có khối lượng chuyên chở lớn hơn 1,5 tấn, xe máy kéo và xe máy chuyên dùng.",
        voiceText = "Biển báo P 106 a. Cấm xe ô tô tải lưu thông qua đoạn đường này."
    ),
    VnRoadSignItem(
        code = "P.123a",
        name = "Cấm rẽ trái",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_LEFT_TURN,
        shortHint = "Cấm rẽ trái tại ngã tư",
        detailRule = "Cấm các loại xe rẽ sang phía trái tại nút giao phía trước (không cấm quay đầu nếu không có biển P.124a).",
        voiceText = "Biển báo P 123 a. Cấm rẽ trái tại nút giao phía trước."
    ),
    VnRoadSignItem(
        code = "P.123b",
        name = "Cấm rẽ phải",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_RIGHT_TURN,
        shortHint = "Cấm rẽ phải tại ngã tư",
        detailRule = "Cấm tất cả các loại xe rẽ sang phía phải tại nút giao phía trước.",
        voiceText = "Biển báo P 123 b. Cấm rẽ phải tại nút giao phía trước."
    ),
    VnRoadSignItem(
        code = "P.124a",
        name = "Cấm quay đầu xe",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_U_TURN,
        shortHint = "Cấm quay chữ U",
        detailRule = "Cấm các loại xe quay đầu theo kiểu chữ U (vẫn được rẽ trái nếu không đặt biển P.123a).",
        voiceText = "Biển báo P 124 a. Cấm quay đầu xe tại vị trí phía trước."
    ),
    VnRoadSignItem(
        code = "P.125",
        name = "Cấm vượt",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.NO_OVERTAKING,
        shortHint = "Không vượt xe cơ giới",
        detailRule = "Cấm tất cả các loại xe cơ giới vượt nhau (kể cả xe ưu tiên), trừ việc vượt xe mô tô 2 bánh, xe gắn máy.",
        voiceText = "Biển báo P 125. Cấm vượt. Vui lòng giữ làn đường và không vượt xe phía trước."
    ),
    VnRoadSignItem(
        code = "P.127",
        name = "Tốc độ tối đa 40 km/h",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.SPEED_LIMIT,
        badgeText = "40",
        shortHint = "Khu trường học / hẹp",
        detailRule = "Cấm xe cơ giới chạy quá tốc độ 40 km/h trên đoạn đường hẹp, khu vực trường học hoặc nút giao đông người.",
        voiceText = "Biển báo P 127. Giới hạn tốc độ tối đa 40 ki lô mét trên giờ."
    ),
    VnRoadSignItem(
        code = "P.127",
        name = "Tốc độ tối đa 50 km/h",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.SPEED_LIMIT,
        badgeText = "50",
        shortHint = "Đường 2 chiều đô thị",
        detailRule = "Tốc độ tối đa 50 km/h cho đường hai chiều hoặc đường một chiều 1 làn xe cơ giới trong khu đông dân cư.",
        voiceText = "Biển báo P 127. Giới hạn tốc độ tối đa 50 ki lô mét trên giờ trong khu đông dân cư."
    ),
    VnRoadSignItem(
        code = "P.127",
        name = "Tốc độ tối đa 60 km/h",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.SPEED_LIMIT,
        badgeText = "60",
        shortHint = "Đường đôi đô thị",
        detailRule = "Tốc độ tối đa 60 km/h cho đường đôi có dải phân cách giữa hoặc đường 1 chiều từ 2 làn trở lên trong đô thị.",
        voiceText = "Biển báo P 127. Giới hạn tốc độ tối đa 60 ki lô mét trên giờ."
    ),
    VnRoadSignItem(
        code = "P.127",
        name = "Tốc độ tối đa 80 km/h",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.SPEED_LIMIT,
        badgeText = "80",
        shortHint = "Quốc lộ / Vành đai",
        detailRule = "Tốc độ tối đa 80 km/h ngoài khu đông dân cư. Giữ khoảng cách an toàn tối thiểu 55 mét với xe phía trước.",
        voiceText = "Biển báo P 127. Giới hạn tốc độ tối đa 80 ki lô mét trên giờ. Giữ khoảng cách tối thiểu 55 mét."
    ),
    VnRoadSignItem(
        code = "P.134",
        name = "Hết hạn chế tốc độ",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.END_SPEED_LIMIT,
        badgeText = "50",
        shortHint = "Hết giới hạn tốc độ",
        detailRule = "Báo hết đoạn đường hạn chế tốc độ tối đa, phương tiện được chạy theo tốc độ quy định chung của tuyến đường.",
        voiceText = "Biển báo P 134. Hết hạn chế tốc độ tối đa."
    ),
    VnRoadSignItem(
        code = "P.135",
        name = "Hết tất cả lệnh cấm",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.END_ALL_PROHIBITIONS,
        shortHint = "Hủy bỏ mọi biển cấm",
        detailRule = "Báo hiệu hết hiệu lực của tất cả các biển cấm trước đó như cấm vượt, giới hạn tốc độ tối đa.",
        voiceText = "Biển báo P 135. Hết tất cả các lệnh cấm trước đó."
    ),
    VnRoadSignItem(
        code = "R.122",
        name = "Dừng lại (STOP)",
        group = VnSignGroup.PROHIBITION,
        visualType = VnSignVisualType.STOP_OCTAGON,
        badgeText = "STOP",
        shortHint = "Bắt buộc dừng hẳn xe",
        detailRule = "Mọi phương tiện bắt buộc dừng hẳn trước vạch dừng, quan sát an toàn hai phía rồi mới được tiếp tục đi.",
        voiceText = "Biển báo R 122. Dừng lại. Bắt buộc dừng hẳn xe quan sát an toàn trước khi đi tiếp."
    ),

    // ================= 2. BIỂN NGUY HIỂM & CẢNH BÁO (NHÓM W) =================
    VnRoadSignItem(
        code = "W.209",
        name = "Giao nhau có đèn tín hiệu",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_TRAFFIC_LIGHT,
        shortHint = "Sắp tới đèn xanh đèn đỏ",
        detailRule = "Báo trước nơi giao nhau có điều khiển bằng đèn tín hiệu Xanh - Vàng - Đỏ. Giảm tốc và tuân thủ pha đèn.",
        voiceText = "Biển báo W 209. Phía trước có giao lộ đèn xanh đèn đỏ. Hãy giảm tốc và chú ý tín hiệu đèn."
    ),
    VnRoadSignItem(
        code = "W.201a",
        name = "Chỗ ngoặt nguy hiểm trái",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_LEFT_BEND,
        shortHint = "Khúc cua gấp bên trái",
        detailRule = "Cảnh báo sắp đến chỗ ngoặt nguy hiểm vòng sang bên trái. Giảm tốc độ, đi đúng phần đường bên phải.",
        voiceText = "Biển báo W 201 a. Chỗ ngoặt nguy hiểm vòng sang bên trái. Vui lòng giảm tốc độ."
    ),
    VnRoadSignItem(
        code = "W.201b",
        name = "Chỗ ngoặt nguy hiểm phải",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_RIGHT_BEND,
        shortHint = "Khúc cua gấp bên phải",
        detailRule = "Cảnh báo sắp đến chỗ ngoặt nguy hiểm vòng sang bên phải. Hạn chế phanh gấp giữa cua.",
        voiceText = "Biển báo W 201 b. Chỗ ngoặt nguy hiểm vòng sang bên phải. Hãy giảm tốc trước khi vào cua."
    ),
    VnRoadSignItem(
        code = "W.202",
        name = "Nhiều chỗ ngoặt liên tiếp",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_DOUBLE_BEND,
        shortHint = "Đường cua chữ S liên tiếp",
        detailRule = "Cảnh báo đoạn đường có nhiều khúc cua gấp nối tiếp nhau, tầm nhìn hạn chế. Cấm vượt và giữ tốc độ thấp.",
        voiceText = "Biển báo W 202. Nhiều chỗ ngoặt nguy hiểm liên tiếp phía trước. Hãy giữ vững tay lái."
    ),
    VnRoadSignItem(
        code = "W.205",
        name = "Đường giao nhau (Ngã tư)",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_CROSSROAD,
        shortHint = "Giao lộ đồng cấp",
        detailRule = "Báo trước sắp đến nơi giao nhau cùng cấp với các tuyến đường khác. Chú ý nhường đường cho xe đến từ bên phải.",
        voiceText = "Biển báo W 205. Đường giao nhau phía trước. Chú ý quan sát và nhường xe từ bên phải."
    ),
    VnRoadSignItem(
        code = "W.206",
        name = "Giao nhau chạy vòng xuyến",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_ROUNDABOUT,
        shortHint = "Cảnh báo sắp vào bùng binh",
        detailRule = "Báo trước sắp đến nơi giao nhau có đảo an toàn ở giữa, các xe phải đi vòng theo chiều ngược kim đồng hồ.",
        voiceText = "Biển báo W 206. Sắp đến giao lộ vòng xuyến. Nhường đường cho xe đi từ bên trái."
    ),
    VnRoadSignItem(
        code = "W.207",
        name = "Giao với đường không ưu tiên",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_PRIORITY_INTERSECTION,
        shortHint = "Bạn đang ở đường ưu tiên",
        detailRule = "Báo trước sắp đến nơi giao nhau với đường không ưu tiên; xe trên tuyến chính được quyền đi trước nhưng vẫn cần quan sát.",
        voiceText = "Biển báo W 207. Giao nhau với đường không ưu tiên. Bạn được quyền ưu tiên đi trước."
    ),
    VnRoadSignItem(
        code = "W.208",
        name = "Giao với đường ưu tiên",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_GIVE_WAY,
        shortHint = "Bắt buộc nhường đường",
        detailRule = "Tam giác ngược viền đỏ: báo sắp giao với đường ưu tiên. Bắt buộc giảm tốc và nhường đường cho mọi xe trên đường ưu tiên.",
        voiceText = "Biển báo W 208. Giao nhau với đường ưu tiên. Bắt buộc giảm tốc và nhường đường."
    ),
    VnRoadSignItem(
        code = "W.210",
        name = "Đường sắt có rào chắn",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_RAILWAY,
        shortHint = "Giao cắt đường tàu hỏa",
        detailRule = "Báo trước sắp đến chỗ giao nhau giữa đường bộ và đường sắt có rào chắn. Dừng ngay khi chuông/đèn báo hiệu bật.",
        voiceText = "Biển báo W 210. Phía trước giao nhau với đường sắt có rào chắn. Tuyệt đối không vượt khi rào chắn hạ."
    ),
    VnRoadSignItem(
        code = "W.219",
        name = "Dốc xuống nguy hiểm",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_STEEP_DESCENT,
        badgeText = "10%",
        shortHint = "Đoạn đường đổ dốc cao",
        detailRule = "Cảnh báo đoạn đường dốc xuống dài và nguy hiểm. Chuyển sang số thấp để hãm động cơ, tránh rà phanh liên tục.",
        voiceText = "Biển báo W 219. Dốc xuống nguy hiểm phía trước. Nên chuyển về số thấp và kiểm soát tốc độ."
    ),
    VnRoadSignItem(
        code = "W.221b",
        name = "Đường có gờ giảm tốc",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_SPEED_BUMP,
        shortHint = "Giảm tốc qua gờ nổi",
        detailRule = "Cảnh báo phía trước có gờ giảm tốc hoặc mặt đường lồi lõm. Giảm tốc độ để giữ êm xe và an toàn.",
        voiceText = "Biển báo W 221 b. Phía trước có gờ giảm tốc. Vui lòng giảm nhẹ tốc độ."
    ),
    VnRoadSignItem(
        code = "W.224",
        name = "Người đi bộ cắt ngang",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_PEDESTRIAN,
        shortHint = "Nhường người sang đường",
        detailRule = "Báo trước phần đường dành cho người đi bộ sang ngang. Bắt buộc giảm tốc và nhường đường cho người đi bộ.",
        voiceText = "Biển báo W 224. Phía trước có vạch người đi bộ sang đường. Vui lòng giảm tốc và nhường đường."
    ),
    VnRoadSignItem(
        code = "W.225",
        name = "Trẻ em / Trường học",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_SCHOOL,
        shortHint = "Khu vực đông học sinh",
        detailRule = "Cảnh báo đoạn đường gần trường học, khu vui chơi có trẻ em thường xuyên qua lại. Giảm tốc độ xuống dưới 40 km/h.",
        voiceText = "Biển báo W 225. Khu vực trường học có trẻ em. Hãy giảm tốc và chú ý quan sát hai bên."
    ),
    VnRoadSignItem(
        code = "W.227",
        name = "Công trường thi công",
        group = VnSignGroup.WARNING,
        visualType = VnSignVisualType.WARN_ROADWORKS,
        shortHint = "Đoạn đường đang sửa chữa",
        detailRule = "Cảnh báo gần tới đoạn đường đang thi công, có công nhân và máy móc. Giảm tốc và tuân theo người điều tiết.",
        voiceText = "Biển báo W 227. Phía trước có công trường đang thi công. Vui lòng đi chậm và cẩn thận."
    ),

    // ================= 3. BIỂN HIỆU LỆNH (NHÓM R) =================
    VnRoadSignItem(
        code = "R.301a",
        name = "Chỉ được đi thẳng",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_STRAIGHT,
        shortHint = "Bắt buộc đi thẳng",
        detailRule = "Các phương tiện chỉ được phép đi thẳng (trừ xe ưu tiên). Không được rẽ trái hay rẽ phải.",
        voiceText = "Biển hiệu lệnh R 301 a. Các phương tiện chỉ được phép đi thẳng."
    ),
    VnRoadSignItem(
        code = "R.301b",
        name = "Chỉ được rẽ phải",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_TURN_RIGHT,
        shortHint = "Bắt buộc rẽ phải",
        detailRule = "Các phương tiện chỉ được phép rẽ sang phải tại giao lộ phía trước.",
        voiceText = "Biển hiệu lệnh R 301 b. Các phương tiện chỉ được phép rẽ phải."
    ),
    VnRoadSignItem(
        code = "R.301c",
        name = "Chỉ được rẽ trái",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_TURN_LEFT,
        shortHint = "Bắt buộc rẽ trái",
        detailRule = "Các phương tiện chỉ được phép rẽ sang trái tại giao lộ phía trước.",
        voiceText = "Biển hiệu lệnh R 301 c. Các phương tiện chỉ được phép rẽ trái."
    ),
    VnRoadSignItem(
        code = "R.302a",
        name = "Hướng vòng chướng ngại",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_KEEP_RIGHT,
        shortHint = "Đi vòng sang bên phải",
        detailRule = "Bắt buộc các loại xe đi vòng sang phía bên phải chướng ngại vật / đầu dải phân cách.",
        voiceText = "Biển hiệu lệnh R 302 a. Hướng phải đi vòng sang bên phải chướng ngại vật."
    ),
    VnRoadSignItem(
        code = "R.303",
        name = "Chạy theo vòng xuyến",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_ROUNDABOUT,
        shortHint = "Vòng ngược kim đồng hồ",
        detailRule = "Bắt buộc xe phải chạy vòng theo đảo an toàn ngược chiều kim đồng hồ và nhường xe từ bên trái.",
        voiceText = "Biển hiệu lệnh R 303. Nơi giao nhau chạy theo vòng xuyến."
    ),
    VnRoadSignItem(
        code = "R.306",
        name = "Tốc độ tối thiểu 60 km/h",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_MIN_SPEED,
        badgeText = "60",
        shortHint = "Không chạy dưới 60 km/h",
        detailRule = "Bắt buộc các xe cơ giới chạy với tốc độ không nhỏ hơn trị số ghi trên biển (thường trên cao tốc).",
        voiceText = "Biển hiệu lệnh R 306. Tốc độ tối thiểu cho phép là 60 ki lô mét trên giờ."
    ),
    VnRoadSignItem(
        code = "R.403a",
        name = "Đường dành cho ô tô",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_CARS_ONLY,
        shortHint = "Làn riêng cho ô tô",
        detailRule = "Bắt đầu đoạn đường dành riêng cho xe ô tô đi lại, các phương tiện khác không được đi vào làn này.",
        voiceText = "Biển hiệu lệnh R 403 a. Bắt đầu đường dành riêng cho xe ô tô."
    ),
    VnRoadSignItem(
        code = "R.411",
        name = "Hướng đi trên mỗi làn",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_LANE_GUIDE,
        shortHint = "Đi đúng mũi tên làn xe",
        detailRule = "Bắt buộc người lái xe chọn đúng làn đường theo mũi tên chỉ hướng trước khi tới vạch dừng ngã tư.",
        voiceText = "Biển hiệu lệnh R 411. Chú ý chọn đúng làn đường theo hướng đi mũi tên."
    ),
    VnRoadSignItem(
        code = "R.420",
        name = "Vào khu đông dân cư",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_URBAN_START,
        shortHint = "Giới hạn 50–60 km/h",
        detailRule = "Bắt đầu khu đông dân cư: ô tô con tối đa 50 km/h (đường 2 chiều) hoặc 60 km/h (đường đôi có dải phân cách).",
        voiceText = "Biển R 420. Bắt đầu khu đông dân cư. Tốc độ tối đa 50 đến 60 ki lô mét trên giờ."
    ),
    VnRoadSignItem(
        code = "R.421",
        name = "Hết khu đông dân cư",
        group = VnSignGroup.COMMAND,
        visualType = VnSignVisualType.CMD_URBAN_END,
        shortHint = "Ra ngoài đô thị (80–90 km/h)",
        detailRule = "Hết đoạn đường qua khu đông dân cư; xe con được phép chạy tối đa 80–90 km/h tùy kết cấu đường.",
        voiceText = "Biển R 421. Hết khu đông dân cư."
    ),

    // ================= 4. BIỂN CHỈ DẪN / HƯỚNG DẪN (NHÓM I) =================
    VnRoadSignItem(
        code = "I.401",
        name = "Bắt đầu đường ưu tiên",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_PRIORITY_ROAD,
        shortHint = "Được quyền đi trước",
        detailRule = "Hình thoi vàng viền trắng: chỉ dẫn bắt đầu đoạn đường ưu tiên, các xe từ đường nhánh phải nhường bạn.",
        voiceText = "Biển chỉ dẫn I 401. Bắt đầu đoạn đường ưu tiên."
    ),
    VnRoadSignItem(
        code = "I.407a",
        name = "Đường một chiều",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_ONE_WAY,
        shortHint = "Chỉ đi theo 1 chiều",
        detailRule = "Chỉ dẫn đoạn đường chỉ cho phép các loại xe đi theo chiều mũi tên, tuyệt đối không quay đầu đi ngược lại.",
        voiceText = "Biển chỉ dẫn I 407 a. Đoạn đường một chiều theo hướng mũi tên."
    ),
    VnRoadSignItem(
        code = "I.408",
        name = "Nơi đỗ xe (P)",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_PARKING,
        badgeText = "P",
        shortHint = "Bãi đỗ xe cho phép",
        detailRule = "Chỉ dẫn vị trí bãi đất trống, lề đường hoặc khu vực được phép đỗ xe an toàn đúng quy định.",
        voiceText = "Biển chỉ dẫn I 408. Khu vực được phép đỗ xe."
    ),
    VnRoadSignItem(
        code = "I.423a",
        name = "Đường người đi bộ sang ngang",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_PEDESTRIAN_CROSS,
        shortHint = "Điểm vạch kẻ sang đường",
        detailRule = "Chỉ dẫn đúng vị trí vạch kẻ dành cho người đi bộ qua đường để lái xe chủ động nhường đường.",
        voiceText = "Biển chỉ dẫn I 423 a. Vị trí người đi bộ sang ngang."
    ),
    VnRoadSignItem(
        code = "I.425",
        name = "Bệnh viện",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_HOSPITAL,
        shortHint = "Hạn chế bấm còi",
        detailRule = "Chỉ dẫn gần tới bệnh viện, cơ sở y tế. Giữ yên tĩnh, không bấm còi hơi và nhường xe cứu thương.",
        voiceText = "Biển chỉ dẫn I 425. Khu vực bệnh viện. Vui lòng giảm tốc và hạn chế bấm còi."
    ),
    VnRoadSignItem(
        code = "I.433",
        name = "Trạm xăng dầu",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_FUEL,
        shortHint = "Điểm tiếp nhiên liệu",
        detailRule = "Chỉ dẫn sắp có trạm xăng dầu phục vụ phương tiện phía trước bên đường.",
        voiceText = "Biển chỉ dẫn I 433. Phía trước có trạm xăng dầu."
    ),
    VnRoadSignItem(
        code = "I.434a",
        name = "Bến xe buýt",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_BUS_STOP,
        shortHint = "Trạm dừng đón xe buýt",
        detailRule = "Chỉ dẫn chỗ dừng đỗ đón trả khách của xe buýt; không đỗ xe che chắn khu vực nhà chờ.",
        voiceText = "Biển chỉ dẫn I 434 a. Khu vực bến dừng xe buýt."
    ),
    VnRoadSignItem(
        code = "I.437",
        name = "Đường cao tốc",
        group = VnSignGroup.GUIDE,
        visualType = VnSignVisualType.GUIDE_HIGHWAY,
        badgeText = "CT",
        shortHint = "Tốc độ cao · Cấm xe máy",
        detailRule = "Chỉ dẫn bắt đầu đường cao tốc dành riêng cho xe cơ giới tốc độ cao; cấm mô tô, xe thô sơ và người đi bộ.",
        voiceText = "Biển chỉ dẫn I 437. Bắt đầu đường cao tốc. Giữ tốc độ và khoảng cách an toàn."
    ),

    // ================= 5. BIỂN PHỤ (S) & RADAR GIAO THÔNG =================
    VnRoadSignItem(
        code = "S.502",
        name = "Khoảng cách đến biển (30m)",
        group = VnSignGroup.AUXILIARY_RADAR,
        visualType = VnSignVisualType.AUX_DISTANCE,
        badgeText = "30m",
        shortHint = "Cách đối tượng 30 mét",
        detailRule = "Biển phụ đặt dưới biển chính để thông báo khoảng cách thực tế tính từ vị trí đặt biển đến điểm áp dụng (VD: 30m).",
        voiceText = "Biển phụ S 502. Khoảng cách đến đối tượng báo hiệu phía trước là 30 mét."
    ),
    VnRoadSignItem(
        code = "S.501",
        name = "Phạm vi tác dụng (500m)",
        group = VnSignGroup.AUXILIARY_RADAR,
        visualType = VnSignVisualType.AUX_RANGE,
        badgeText = "↑500m↑",
        shortHint = "Chiều dài đoạn hiệu lực",
        detailRule = "Biển phụ chỉ chiều dài đoạn đường nguy hiểm hoặc đoạn đường áp dụng lệnh cấm/hạn chế (VD: dài 500 mét).",
        voiceText = "Biển phụ S 501. Phạm vi tác dụng kéo dài 500 mét phía trước."
    ),
    VnRoadSignItem(
        code = "CAM",
        name = "Camera phạt nguội",
        group = VnSignGroup.AUXILIARY_RADAR,
        visualType = VnSignVisualType.RADAR_CAMERA,
        badgeText = "CAM",
        shortHint = "Giám sát tốc độ & đèn đỏ",
        detailRule = "Khu vực có camera AI giám sát tốc độ, vượt đèn đỏ, sai làn và dừng đỗ sai quy định.",
        voiceText = "Cảnh báo khu vực có camera phạt nguội. Hãy đi đúng tốc độ, đúng làn và tuân thủ đèn tín hiệu."
    ),
    VnRoadSignItem(
        code = "ĐÈN",
        name = "Đèn xanh đèn đỏ",
        group = VnSignGroup.AUXILIARY_RADAR,
        visualType = VnSignVisualType.LIVE_TRAFFIC_SIGNAL,
        shortHint = "Cụm đèn tín hiệu 3 màu",
        detailRule = "Đỏ dừng trước vạch · Vàng giảm tốc dừng lại · Xanh được phép đi và chú ý quan sát giao lộ.",
        voiceText = "Đèn tín hiệu giao thông xanh vàng đỏ. Chú ý quan sát pha đèn trước khi qua giao lộ."
    )
)

/**
 * Ánh xạ trực tiếp điểm Radar thực tế sang biểu tượng Biển báo QCVN 41:2019/BGTVT chuẩn xác!
 */
fun mapHazardToVisual(type: TrafficHazardType, speedLimitKmh: Int? = null): Pair<VnSignVisualType, String> = when (type) {
    TrafficHazardType.SPEED_CAMERA -> VnSignVisualType.RADAR_CAMERA to "CAM"
    TrafficHazardType.TRAFFIC_LIGHT -> VnSignVisualType.LIVE_TRAFFIC_SIGNAL to ""
    TrafficHazardType.JUNCTION -> VnSignVisualType.WARN_CROSSROAD to ""
    TrafficHazardType.NO_CARS -> VnSignVisualType.NO_CARS to ""
    TrafficHazardType.NO_MOTORBIKES -> VnSignVisualType.NO_MOTORBIKES to ""
    TrafficHazardType.NO_TRUCKS -> VnSignVisualType.NO_TRUCKS to ""
    TrafficHazardType.HEIGHT_WEIGHT_LIMIT -> VnSignVisualType.PROHIBIT_ALL to "H/T"
    TrafficHazardType.NO_STOP_PARK -> VnSignVisualType.NO_STOP_PARK to ""
    TrafficHazardType.NO_PARKING -> VnSignVisualType.NO_PARKING to ""
    TrafficHazardType.NO_ENTRY -> VnSignVisualType.NO_ENTRY to ""
    TrafficHazardType.NO_LEFT_TURN -> VnSignVisualType.NO_LEFT_TURN to ""
    TrafficHazardType.NO_UTURN -> VnSignVisualType.NO_U_TURN to ""
    TrafficHazardType.NO_OVERTAKING -> VnSignVisualType.NO_OVERTAKING to ""
    TrafficHazardType.SCHOOL_ZONE -> VnSignVisualType.WARN_SCHOOL to ""
    TrafficHazardType.STOP_SIGN -> VnSignVisualType.STOP_OCTAGON to "STOP"
    TrafficHazardType.GIVE_WAY -> VnSignVisualType.WARN_GIVE_WAY to ""
    TrafficHazardType.PEDESTRIAN_CROSSING -> VnSignVisualType.WARN_PEDESTRIAN to ""
    TrafficHazardType.RAILWAY_CROSSING -> VnSignVisualType.WARN_RAILWAY to ""
    TrafficHazardType.SPEED_BUMP -> VnSignVisualType.WARN_SPEED_BUMP to ""
    TrafficHazardType.SHARP_TURN -> VnSignVisualType.WARN_RIGHT_BEND to ""
    TrafficHazardType.STEEP_DESCENT -> VnSignVisualType.WARN_STEEP_DESCENT to "10%"
    TrafficHazardType.ROUNDABOUT -> VnSignVisualType.CMD_ROUNDABOUT to ""
    TrafficHazardType.SPEED_LIMIT_SIGN -> VnSignVisualType.SPEED_LIMIT to "${speedLimitKmh ?: 50}"
    TrafficHazardType.HOSPITAL_ZONE -> VnSignVisualType.GUIDE_HOSPITAL to ""
    TrafficHazardType.FUEL_STATION -> VnSignVisualType.GUIDE_FUEL to ""
}

/** Tạo câu đọc ngắn gọn, phù hợp theo đúng phương tiện đang lái khi bấm xem hoặc thử cảnh báo biển báo! */
fun buildVehicleAwareSignVoice(
    sign: VnRoadSignItem,
    vehicle: DrivingVehicleType,
    distanceMeters: Int? = null
): String {
    val distPrefix = if (distanceMeters != null) "Phía trước $distanceMeters mét, " else ""
    return when {
        sign.code == "P.104" && vehicle == DrivingVehicleType.MOTORBIKE ->
            "${distPrefix}xe máy chú ý, biển cấm xe máy."
        sign.code == "P.104" ->
            "${distPrefix}biển cấm xe máy, không áp dụng cho ${vehicle.voiceLabel}."
        sign.code == "P.103a" && vehicle == DrivingVehicleType.MOTORBIKE ->
            "${distPrefix}biển cấm ô tô, xe máy vẫn được phép đi."
        sign.code == "P.103a" ->
            "${distPrefix}${vehicle.voiceLabel} chú ý, biển cấm xe ô tô."
        sign.code == "P.106a" && vehicle == DrivingVehicleType.TRUCK ->
            "${distPrefix}xe tải chú ý, biển cấm xe ô tô tải."
        sign.code == "P.106a" ->
            "${distPrefix}biển cấm xe tải, không áp dụng cho ${vehicle.voiceLabel}."
        sign.code == "P.130" && vehicle == DrivingVehicleType.MOTORBIKE ->
            "${distPrefix}khu vực cấm dừng đỗ xe cơ giới."
        sign.code == "W.219" && vehicle == DrivingVehicleType.TRUCK ->
            "${distPrefix}dốc xuống nguy hiểm, xe tải về số thấp."
        distanceMeters != null ->
            "Phía trước $distanceMeters mét có ${sign.name.lowercase()}. ${sign.shortHint}."
        else -> "${sign.name}. ${sign.shortHint}."
    }
}

/**
 * Vẽ toàn bộ 46+ biển báo giao thông đường bộ Việt Nam chuẩn QCVN 41:2019/BGTVT bằng Compose Canvas sắc nét!
 */
@Composable
fun VnRoadSignGraphic(
    visualType: VnSignVisualType,
    badgeText: String = "",
    size: Dp,
    modifier: Modifier = Modifier,
    /** Góc các lối đi tiếp tại giao lộ thật; có thì hình trong biển vẽ đúng ngã ba, ngã tư đó. */
    junctionExits: List<Float> = emptyList()
) {
    val red = Color(0xFFDC2626)
    val yellow = Color(0xFFFACC15)
    val blue = Color(0xFF1D4ED8)
    val green = Color(0xFF15803D)
    val dark = Color(0xFF0F172A)

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.46f
            val ringW = r * 0.21f

            fun drawProhibitBase() {
                drawCircle(Color.White, radius = r, center = Offset(cx, cy))
                drawCircle(red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
            }

            fun drawRedSlash() {
                drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.85f)
            }

            fun drawWarnTriangle() {
                val tri = Path().apply {
                    moveTo(cx, h * 0.09f)
                    lineTo(w * 0.91f, h * 0.87f)
                    lineTo(w * 0.09f, h * 0.87f)
                    close()
                }
                drawPath(tri, color = yellow)
                drawPath(tri, color = red, style = Stroke(width = w * 0.105f, join = StrokeJoin.Round))
            }

            fun drawBlueSquare(bg: Color = blue) {
                drawRoundRect(bg, Offset(w * 0.07f, h * 0.09f), Size(w * 0.86f, h * 0.82f), CornerRadius(w * 0.14f, w * 0.14f))
                drawRoundRect(Color.White, Offset(w * 0.07f, h * 0.09f), Size(w * 0.86f, h * 0.82f), CornerRadius(w * 0.14f, w * 0.14f), style = Stroke(w * 0.048f))
            }

            when (visualType) {
                VnSignVisualType.PROHIBIT_ALL -> drawProhibitBase()

                VnSignVisualType.NO_ENTRY -> {
                    drawCircle(red, radius = r, center = Offset(cx, cy))
                    drawRoundRect(Color.White, Offset(cx - r * 0.62f, cy - r * 0.16f), Size(r * 1.24f, r * 0.32f), CornerRadius(r * 0.08f, r * 0.08f))
                }

                VnSignVisualType.NO_CARS -> {
                    drawProhibitBase()
                    drawRoundRect(dark, Offset(cx - r * 0.42f, cy - r * 0.05f), Size(r * 0.84f, r * 0.28f), CornerRadius(r * 0.08f, r * 0.08f))
                    drawRoundRect(dark, Offset(cx - r * 0.26f, cy - r * 0.25f), Size(r * 0.52f, r * 0.22f), CornerRadius(r * 0.08f, r * 0.08f))
                    drawRedSlash()
                }

                VnSignVisualType.NO_MOTORBIKES, VnSignVisualType.NO_TRUCKS -> {
                    drawProhibitBase()
                    drawRedSlash()
                }

                VnSignVisualType.NO_LEFT_TURN, VnSignVisualType.NO_RIGHT_TURN -> {
                    drawProhibitBase()
                    val dir = if (visualType == VnSignVisualType.NO_LEFT_TURN) -1f else 1f
                    val st = r * 0.14f
                    drawLine(dark, Offset(cx - dir * r * 0.14f, cy + r * 0.40f), Offset(cx - dir * r * 0.14f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx - dir * r * 0.14f, cy - r * 0.08f), Offset(cx + dir * r * 0.34f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx + dir * r * 0.15f, cy - r * 0.27f), Offset(cx + dir * r * 0.36f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx + dir * r * 0.15f, cy + r * 0.11f), Offset(cx + dir * r * 0.36f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                    drawRedSlash()
                }

                VnSignVisualType.NO_U_TURN -> {
                    drawProhibitBase()
                    val st = r * 0.13f
                    drawLine(dark, Offset(cx + r * 0.22f, cy + r * 0.40f), Offset(cx + r * 0.22f, cy - r * 0.10f), strokeWidth = st, cap = StrokeCap.Round)
                    drawArc(dark, 180f, 180f, false, Offset(cx - r * 0.22f, cy - r * 0.32f), Size(r * 0.44f, r * 0.44f), style = Stroke(st, cap = StrokeCap.Round))
                    drawLine(dark, Offset(cx - r * 0.22f, cy - r * 0.10f), Offset(cx - r * 0.22f, cy + r * 0.25f), strokeWidth = st, cap = StrokeCap.Round)
                    drawRedSlash()
                }

                VnSignVisualType.NO_OVERTAKING -> {
                    drawProhibitBase()
                    // Xe đỏ bên trái vượt xe đen bên phải
                    drawRoundRect(red, Offset(cx - r * 0.48f, cy - r * 0.16f), Size(r * 0.38f, r * 0.32f), CornerRadius(r * 0.08f, r * 0.08f))
                    drawRoundRect(dark, Offset(cx + r * 0.10f, cy - r * 0.16f), Size(r * 0.38f, r * 0.32f), CornerRadius(r * 0.08f, r * 0.08f))
                    drawRedSlash()
                }

                VnSignVisualType.SPEED_LIMIT -> drawProhibitBase()

                VnSignVisualType.NO_STOP_PARK -> {
                    drawCircle(blue, radius = r, center = Offset(cx, cy))
                    drawCircle(red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                    drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.9f)
                    drawLine(red, Offset(cx + r * 0.58f, cy - r * 0.58f), Offset(cx - r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.9f)
                }

                VnSignVisualType.NO_PARKING -> {
                    drawCircle(blue, radius = r, center = Offset(cx, cy))
                    drawCircle(red, radius = r - ringW / 2f, center = Offset(cx, cy), style = Stroke(ringW))
                    drawLine(red, Offset(cx - r * 0.58f, cy - r * 0.58f), Offset(cx + r * 0.58f, cy + r * 0.58f), strokeWidth = ringW * 0.9f)
                }

                VnSignVisualType.END_SPEED_LIMIT, VnSignVisualType.END_ALL_PROHIBITIONS -> {
                    drawCircle(Color.White, radius = r, center = Offset(cx, cy))
                    drawCircle(dark, radius = r - ringW * 0.3f, center = Offset(cx, cy), style = Stroke(ringW * 0.45f))
                    for (k in -1..1) {
                        val off = k * r * 0.13f
                        drawLine(Color(0xFF475569), Offset(cx - r * 0.52f + off, cy + r * 0.52f + off), Offset(cx + r * 0.52f + off, cy - r * 0.52f + off), strokeWidth = r * 0.07f)
                    }
                }

                VnSignVisualType.STOP_OCTAGON -> {
                    val oct = Path()
                    for (i in 0 until 8) {
                        val ang = Math.toRadians(22.5 + i * 45.0)
                        val px = cx + (r * cos(ang)).toFloat()
                        val py = cy + (r * sin(ang)).toFloat()
                        if (i == 0) oct.moveTo(px, py) else oct.lineTo(px, py)
                    }
                    oct.close()
                    drawPath(oct, color = red)
                    drawPath(oct, color = Color.White, style = Stroke(r * 0.10f))
                }

                // ================= NHÓM W: TAM GIÁC NGUY HIỂM =================
                VnSignVisualType.WARN_GIVE_WAY -> {
                    val invTri = Path().apply {
                        moveTo(w * 0.09f, h * 0.14f)
                        lineTo(w * 0.91f, h * 0.14f)
                        lineTo(cx, h * 0.90f)
                        close()
                    }
                    drawPath(invTri, color = yellow)
                    drawPath(invTri, color = red, style = Stroke(width = w * 0.11f, join = StrokeJoin.Round))
                }

                VnSignVisualType.WARN_TRAFFIC_LIGHT -> {
                    drawWarnTriangle()
                    drawRoundRect(dark, Offset(cx - w * 0.09f, h * 0.34f), Size(w * 0.18f, h * 0.41f), CornerRadius(w * 0.04f, w * 0.04f))
                    drawCircle(Color(0xFFEF4444), w * 0.044f, Offset(cx, h * 0.42f))
                    drawCircle(Color(0xFFF59E0B), w * 0.044f, Offset(cx, h * 0.54f))
                    drawCircle(Color(0xFF22C55E), w * 0.044f, Offset(cx, h * 0.66f))
                }

                VnSignVisualType.WARN_LEFT_BEND, VnSignVisualType.WARN_RIGHT_BEND -> {
                    drawWarnTriangle()
                    val dir = if (visualType == VnSignVisualType.WARN_LEFT_BEND) -1f else 1f
                    val p = Path().apply {
                        moveTo(cx - dir * w * 0.08f, h * 0.75f)
                        lineTo(cx - dir * w * 0.08f, h * 0.56f)
                        lineTo(cx + dir * w * 0.15f, h * 0.44f)
                    }
                    drawPath(p, color = dark, style = Stroke(w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }

                VnSignVisualType.WARN_DOUBLE_BEND -> {
                    drawWarnTriangle()
                    val p = Path().apply {
                        moveTo(cx - w * 0.08f, h * 0.76f)
                        lineTo(cx - w * 0.08f, h * 0.62f)
                        lineTo(cx + w * 0.10f, h * 0.52f)
                        lineTo(cx + w * 0.10f, h * 0.38f)
                    }
                    drawPath(p, color = dark, style = Stroke(w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }

                VnSignVisualType.WARN_CROSSROAD -> {
                    drawWarnTriangle()
                    val middle = Offset(cx, h * 0.58f)
                    drawLine(dark, middle, Offset(cx, h * 0.75f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
                    junctionExits.ifEmpty { listOf(-90f, 0f, 90f) }.forEach { angle ->
                        val rad = Math.toRadians(angle.toDouble())
                        val end = middle + Offset(kotlin.math.sin(rad).toFloat(), -kotlin.math.cos(rad).toFloat()) * (w * 0.18f)
                        drawLine(dark, middle, end, strokeWidth = w * 0.085f, cap = StrokeCap.Round)
                    }
                }

                VnSignVisualType.WARN_ROUNDABOUT -> {
                    drawWarnTriangle()
                    drawCircle(dark, radius = w * 0.14f, center = Offset(cx, h * 0.59f), style = Stroke(w * 0.065f))
                }

                VnSignVisualType.WARN_PRIORITY_INTERSECTION -> {
                    drawWarnTriangle()
                    drawLine(dark, Offset(cx, h * 0.36f), Offset(cx, h * 0.76f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx - w * 0.17f, h * 0.60f), Offset(cx + w * 0.17f, h * 0.60f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                }

                VnSignVisualType.WARN_RAILWAY -> {
                    drawWarnTriangle()
                    drawLine(dark, Offset(cx - w * 0.21f, h * 0.56f), Offset(cx + w * 0.21f, h * 0.56f), strokeWidth = w * 0.048f)
                    drawLine(dark, Offset(cx - w * 0.21f, h * 0.68f), Offset(cx + w * 0.21f, h * 0.68f), strokeWidth = w * 0.048f)
                    for (k in -1..1) {
                        drawLine(dark, Offset(cx + k * w * 0.12f, h * 0.47f), Offset(cx + k * w * 0.12f, h * 0.75f), strokeWidth = w * 0.052f, cap = StrokeCap.Round)
                    }
                }

                VnSignVisualType.WARN_STEEP_DESCENT -> {
                    drawWarnTriangle()
                    val slope = Path().apply {
                        moveTo(cx - w * 0.22f, h * 0.50f)
                        lineTo(cx + w * 0.22f, h * 0.75f)
                        lineTo(cx - w * 0.22f, h * 0.75f)
                        close()
                    }
                    drawPath(slope, color = dark)
                }

                VnSignVisualType.WARN_SPEED_BUMP -> {
                    drawWarnTriangle()
                    val bump = Path().apply {
                        moveTo(cx - w * 0.24f, h * 0.72f)
                        lineTo(cx - w * 0.12f, h * 0.72f)
                        quadraticTo(cx, h * 0.48f, cx + w * 0.12f, h * 0.72f)
                        lineTo(cx + w * 0.24f, h * 0.72f)
                    }
                    drawPath(bump, color = dark, style = Stroke(w * 0.075f, cap = StrokeCap.Round))
                }

                VnSignVisualType.WARN_PEDESTRIAN -> {
                    drawWarnTriangle()
                    for (k in -2..2) {
                        drawLine(dark, Offset(cx + k * w * 0.085f, h * 0.67f), Offset(cx + k * w * 0.10f, h * 0.76f), strokeWidth = w * 0.042f, cap = StrokeCap.Round)
                    }
                    drawCircle(dark, w * 0.05f, Offset(cx, h * 0.43f))
                    drawLine(dark, Offset(cx, h * 0.48f), Offset(cx, h * 0.62f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                }

                VnSignVisualType.WARN_SCHOOL -> {
                    drawWarnTriangle()
                    drawCircle(dark, w * 0.058f, Offset(cx - w * 0.08f, h * 0.47f))
                    drawLine(dark, Offset(cx - w * 0.08f, h * 0.53f), Offset(cx - w * 0.08f, h * 0.74f), strokeWidth = w * 0.068f, cap = StrokeCap.Round)
                    drawCircle(dark, w * 0.046f, Offset(cx + w * 0.09f, h * 0.53f))
                    drawLine(dark, Offset(cx + w * 0.09f, h * 0.58f), Offset(cx + w * 0.09f, h * 0.74f), strokeWidth = w * 0.058f, cap = StrokeCap.Round)
                }

                VnSignVisualType.WARN_ROADWORKS -> {
                    drawWarnTriangle()
                    drawCircle(dark, w * 0.052f, Offset(cx - w * 0.04f, h * 0.46f))
                    drawLine(dark, Offset(cx - w * 0.04f, h * 0.52f), Offset(cx - w * 0.04f, h * 0.72f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
                    drawLine(dark, Offset(cx - w * 0.04f, h * 0.58f), Offset(cx + w * 0.14f, h * 0.72f), strokeWidth = w * 0.045f, cap = StrokeCap.Round)
                    drawCircle(dark, w * 0.075f, Offset(cx + w * 0.14f, h * 0.72f))
                }

                // ================= NHÓM R: BIỂN HIỆU LỆNH =================
                VnSignVisualType.CMD_STRAIGHT -> {
                    drawCircle(blue, radius = r, center = Offset(cx, cy))
                    val st = r * 0.16f
                    drawLine(Color.White, Offset(cx, cy + r * 0.52f), Offset(cx, cy - r * 0.46f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx - r * 0.28f, cy - r * 0.16f), Offset(cx, cy - r * 0.48f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx + r * 0.28f, cy - r * 0.16f), Offset(cx, cy - r * 0.48f), strokeWidth = st, cap = StrokeCap.Round)
                }

                VnSignVisualType.CMD_TURN_RIGHT, VnSignVisualType.CMD_TURN_LEFT -> {
                    drawCircle(blue, radius = r, center = Offset(cx, cy))
                    val dir = if (visualType == VnSignVisualType.CMD_TURN_LEFT) -1f else 1f
                    val st = r * 0.15f
                    drawLine(Color.White, Offset(cx - dir * r * 0.20f, cy + r * 0.46f), Offset(cx - dir * r * 0.20f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx - dir * r * 0.20f, cy - r * 0.08f), Offset(cx + dir * r * 0.40f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx + dir * r * 0.18f, cy - r * 0.30f), Offset(cx + dir * r * 0.42f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx + dir * r * 0.18f, cy + r * 0.14f), Offset(cx + dir * r * 0.42f, cy - r * 0.08f), strokeWidth = st, cap = StrokeCap.Round)
                }

                VnSignVisualType.CMD_KEEP_RIGHT -> {
                    drawCircle(blue, radius = r, center = Offset(cx, cy))
                    val st = r * 0.16f
                    drawLine(Color.White, Offset(cx - r * 0.34f, cy - r * 0.34f), Offset(cx + r * 0.34f, cy + r * 0.34f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx + r * 0.08f, cy + r * 0.34f), Offset(cx + r * 0.36f, cy + r * 0.34f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx + r * 0.34f, cy + r * 0.08f), Offset(cx + r * 0.34f, cy + r * 0.36f), strokeWidth = st, cap = StrokeCap.Round)
                }

                VnSignVisualType.CMD_ROUNDABOUT -> {
                    drawCircle(blue, radius = r, center = Offset(cx, cy))
                    drawCircle(Color.White, radius = r * 0.50f, center = Offset(cx, cy), style = Stroke(r * 0.15f))
                }

                VnSignVisualType.CMD_MIN_SPEED -> {
                    drawCircle(blue, radius = r, center = Offset(cx, cy))
                    drawCircle(Color.White, radius = r - r * 0.06f, center = Offset(cx, cy), style = Stroke(r * 0.08f))
                }

                VnSignVisualType.CMD_CARS_ONLY -> {
                    drawBlueSquare()
                    drawRoundRect(Color.White, Offset(cx - r * 0.46f, cy - r * 0.04f), Size(r * 0.92f, r * 0.32f), CornerRadius(r * 0.08f, r * 0.08f))
                    drawRoundRect(Color.White, Offset(cx - r * 0.28f, cy - r * 0.28f), Size(r * 0.56f, r * 0.26f), CornerRadius(r * 0.08f, r * 0.08f))
                }

                VnSignVisualType.CMD_LANE_GUIDE -> {
                    drawBlueSquare()
                    val st = w * 0.065f
                    drawLine(Color.White, Offset(w * 0.30f, h * 0.72f), Offset(w * 0.30f, h * 0.30f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(w * 0.52f, h * 0.72f), Offset(w * 0.52f, h * 0.28f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(w * 0.70f, h * 0.72f), Offset(w * 0.70f, h * 0.44f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(w * 0.70f, h * 0.44f), Offset(w * 0.82f, h * 0.44f), strokeWidth = st, cap = StrokeCap.Round)
                }

                VnSignVisualType.CMD_URBAN_START, VnSignVisualType.CMD_URBAN_END -> {
                    drawRoundRect(Color.White, Offset(w * 0.06f, h * 0.16f), Size(w * 0.88f, h * 0.68f), CornerRadius(w * 0.12f, w * 0.12f))
                    drawRoundRect(dark, Offset(w * 0.06f, h * 0.16f), Size(w * 0.88f, h * 0.68f), CornerRadius(w * 0.12f, w * 0.12f), style = Stroke(w * 0.055f))
                    // Hình bóng dãy nhà đô thị
                    drawRect(dark, Offset(w * 0.18f, h * 0.46f), Size(w * 0.14f, h * 0.28f))
                    drawRect(dark, Offset(w * 0.35f, h * 0.32f), Size(w * 0.18f, h * 0.42f))
                    drawRect(dark, Offset(w * 0.56f, h * 0.42f), Size(w * 0.14f, h * 0.32f))
                    drawRect(dark, Offset(w * 0.72f, h * 0.52f), Size(w * 0.10f, h * 0.22f))
                    if (visualType == VnSignVisualType.CMD_URBAN_END) {
                        drawLine(red, Offset(w * 0.14f, h * 0.76f), Offset(w * 0.86f, h * 0.24f), strokeWidth = w * 0.095f)
                    }
                }

                // ================= NHÓM I: BIỂN CHỈ DẪN =================
                VnSignVisualType.GUIDE_PRIORITY_ROAD -> {
                    val outer = Path().apply {
                        moveTo(cx, h * 0.06f)
                        lineTo(w * 0.94f, cy)
                        lineTo(cx, h * 0.94f)
                        lineTo(w * 0.06f, cy)
                        close()
                    }
                    val inner = Path().apply {
                        moveTo(cx, h * 0.20f)
                        lineTo(w * 0.80f, cy)
                        lineTo(cx, h * 0.80f)
                        lineTo(w * 0.20f, cy)
                        close()
                    }
                    drawPath(outer, Color.White)
                    drawPath(outer, dark, style = Stroke(w * 0.045f))
                    drawPath(inner, yellow)
                }

                VnSignVisualType.GUIDE_ONE_WAY -> {
                    drawBlueSquare()
                    val st = w * 0.11f
                    drawLine(Color.White, Offset(cx, h * 0.76f), Offset(cx, h * 0.26f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx - w * 0.18f, h * 0.44f), Offset(cx, h * 0.24f), strokeWidth = st, cap = StrokeCap.Round)
                    drawLine(Color.White, Offset(cx + w * 0.18f, h * 0.44f), Offset(cx, h * 0.24f), strokeWidth = st, cap = StrokeCap.Round)
                }

                VnSignVisualType.GUIDE_PARKING,
                VnSignVisualType.GUIDE_HOSPITAL,
                VnSignVisualType.GUIDE_FUEL,
                VnSignVisualType.GUIDE_BUS_STOP -> drawBlueSquare()

                VnSignVisualType.GUIDE_PEDESTRIAN_CROSS -> {
                    drawBlueSquare()
                    val tri = Path().apply {
                        moveTo(cx, h * 0.20f)
                        lineTo(w * 0.80f, h * 0.78f)
                        lineTo(w * 0.20f, h * 0.78f)
                        close()
                    }
                    drawPath(tri, Color.White)
                    drawCircle(dark, w * 0.05f, Offset(cx, h * 0.46f))
                    drawLine(dark, Offset(cx, h * 0.51f), Offset(cx, h * 0.68f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                }

                VnSignVisualType.GUIDE_HIGHWAY -> drawBlueSquare(bg = green)

                // ================= NHÓM S: BIỂN PHỤ & RADAR =================
                VnSignVisualType.AUX_DISTANCE, VnSignVisualType.AUX_RANGE -> {
                    drawRoundRect(Color.White, Offset(w * 0.06f, h * 0.22f), Size(w * 0.88f, h * 0.56f), CornerRadius(w * 0.10f, w * 0.10f))
                    drawRoundRect(dark, Offset(w * 0.06f, h * 0.22f), Size(w * 0.88f, h * 0.56f), CornerRadius(w * 0.10f, w * 0.10f), style = Stroke(w * 0.055f))
                }

                VnSignVisualType.RADAR_CAMERA -> drawBlueSquare(bg = Color(0xFF0F172A))

                VnSignVisualType.LIVE_TRAFFIC_SIGNAL -> {
                    drawRoundRect(Color(0xFF0F172A), Offset(cx - w * 0.26f, h * 0.06f), Size(w * 0.52f, h * 0.88f), CornerRadius(w * 0.16f, w * 0.16f))
                    drawRoundRect(Color(0x66FFFFFF), Offset(cx - w * 0.26f, h * 0.06f), Size(w * 0.52f, h * 0.88f), CornerRadius(w * 0.16f, w * 0.16f), style = Stroke(w * 0.045f))
                    drawCircle(Color(0xFFEF4444), w * 0.125f, Offset(cx, h * 0.24f))
                    drawCircle(Color(0xFFF59E0B), w * 0.125f, Offset(cx, h * 0.50f))
                    drawCircle(Color(0xFF22C55E), w * 0.125f, Offset(cx, h * 0.76f))
                }
            }
        }

        // Ký tự / Biểu tượng sắc nét phủ giữa biển báo
        when (visualType) {
            VnSignVisualType.SPEED_LIMIT, VnSignVisualType.END_SPEED_LIMIT -> {
                Text(
                    text = badgeText.ifBlank { "50" },
                    fontSize = (size.value * 0.34f).sp,
                    fontWeight = FontWeight.Black,
                    color = if (visualType == VnSignVisualType.END_SPEED_LIMIT) Color(0xFF64748B) else dark
                )
            }
            VnSignVisualType.CMD_MIN_SPEED -> {
                Text(
                    text = badgeText.ifBlank { "60" },
                    fontSize = (size.value * 0.34f).sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White
                )
            }
            VnSignVisualType.STOP_OCTAGON -> {
                Text("STOP", fontSize = (size.value * 0.24f).sp, fontWeight = FontWeight.Black, color = Color.White)
            }
            VnSignVisualType.NO_MOTORBIKES -> {
                Icon(Icons.Outlined.TwoWheeler, null, Modifier.size(size * 0.46f), tint = dark)
            }
            VnSignVisualType.NO_TRUCKS -> {
                Icon(Icons.Outlined.LocalShipping, null, Modifier.size(size * 0.44f), tint = dark)
            }
            VnSignVisualType.GUIDE_PARKING -> {
                Text("P", fontSize = (size.value * 0.48f).sp, fontWeight = FontWeight.Black, color = Color.White)
            }
            VnSignVisualType.GUIDE_HOSPITAL -> {
                Icon(Icons.Outlined.LocalHospital, null, Modifier.size(size * 0.50f), tint = Color(0xFFEF4444))
            }
            VnSignVisualType.GUIDE_FUEL -> {
                Icon(Icons.Outlined.LocalGasStation, null, Modifier.size(size * 0.48f), tint = Color.White)
            }
            VnSignVisualType.GUIDE_BUS_STOP -> {
                Icon(Icons.Outlined.DirectionsBus, null, Modifier.size(size * 0.48f), tint = Color.White)
            }
            VnSignVisualType.GUIDE_HIGHWAY -> {
                Text(badgeText.ifBlank { "CT" }, fontSize = (size.value * 0.30f).sp, fontWeight = FontWeight.Black, color = Color.White)
            }
            VnSignVisualType.AUX_DISTANCE, VnSignVisualType.AUX_RANGE -> {
                Text(
                    text = badgeText.ifBlank { "30m" },
                    fontSize = (size.value * 0.22f).sp,
                    fontWeight = FontWeight.Black,
                    color = dark
                )
            }
            VnSignVisualType.RADAR_CAMERA -> {
                Icon(Icons.Outlined.Videocam, null, Modifier.size(size * 0.46f), tint = Color(0xFFF59E0B))
            }
            else -> Unit
        }
    }
}
