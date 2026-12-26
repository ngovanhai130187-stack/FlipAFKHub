package com.flipafk.hub.ui.driving

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.driving.Building
import com.flipafk.hub.driving.DrivingNavigationSnapshot
import com.flipafk.hub.driving.GroundPoint
import com.flipafk.hub.driving.RoadAhead
import com.flipafk.hub.driving.RoadClass
import com.flipafk.hub.driving.RoadMap
import com.flipafk.hub.driving.RoadWay
import com.flipafk.hub.driving.TrafficHazardPoint
import com.flipafk.hub.driving.TrafficHazardType
import com.flipafk.hub.driving.TrafficRadarSnapshot
import com.flipafk.hub.driving.angleBetween
import com.flipafk.hub.driving.normalizeDegrees
import com.flipafk.hub.driving.pointAlong
import com.flipafk.hub.driving.projectOnto
import com.flipafk.hub.driving.roundCorners
import com.flipafk.hub.model.DrivingVehicleType
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private class SceneColors(
    val sky: Color, val haze: Color, val ground: Color, val groundFar: Color,
    val road: Color, val mainRoad: Color, val curb: Color, val marking: Color,
    val roof: Color, val wallLight: Color, val wallDark: Color, val window: Color
)

private val NightScene = SceneColors(
    sky = Color(0xFF0B1226), haze = Color(0xFF2A3A5E), ground = Color(0xFF131C2E), groundFar = Color(0xFF1C2842),
    road = Color(0xFF364259), mainRoad = Color(0xFF414F69), curb = Color(0xFF222E45), marking = Color(0xFFC9D3E4),
    roof = Color(0xFF33425F), wallLight = Color(0xFF2A3753), wallDark = Color(0xFF202B43), window = Color(0x26FFD9A0)
)
private val DayScene = SceneColors(
    sky = Color(0xFF7DB9EE), haze = Color(0xFFE6F0F8), ground = Color(0xFFDDE6D5), groundFar = Color(0xFFE8EEE6),
    road = Color(0xFF9AA4B2), mainRoad = Color(0xFF858F9F), curb = Color(0xFFF3F2EC), marking = Color(0xFFFFFFFF),
    roof = Color(0xFFFBF8F2), wallLight = Color(0xFFEAE4D9), wallDark = Color(0xFFD8D0C3), window = Color(0x22607890)
)
private val RouteBlue = Color(0xFF3B82F6)
private val RouteEdge = Color(0xFF1D4ED8)
private val JunctionAmber = Color(0xFFFBBF24)

/** Vị trí và hướng xe trên mặt đất, dùng làm gốc cho máy quay đặt phía sau xe. */
private class Pose(val at: GroundPoint, val heading: Float)

/** Máy quay đứng sau và cao hơn xe, nhìn chếch xuống mặt đường. */
private class SceneCamera(private val pose: Pose, size: Size, topInset: Float) {
    private val headingSin = sin(Math.toRadians(pose.heading.toDouble())).toFloat()
    private val headingCos = cos(Math.toRadians(pose.heading.toDouble())).toFloat()
    // Khung dọc thì máy quay lên cao và cúi nhiều hơn, để mặt đường lấp đầy khung thay vì bầu trời.
    private val upright = size.height > size.width * 1.2f
    private val height = if (upright) 30f else 17f
    private val pitch = Math.toRadians(if (upright) 28.0 else 15.0)
    private val pitchSin = sin(pitch).toFloat()
    private val pitchCos = cos(pitch).toFloat()
    /** Tỷ lệ độ sâu của xe so với trục nhìn, để xe luôn nằm ở 80% chiều cao khung. */
    private val carDrop = (height * pitchCos - BACK * pitchSin) / (BACK * pitchCos + height * pitchSin)
    private val focal = minOf(size.height * 1.1f, size.width * 1.45f, (size.height * 0.8f - topInset) / (carDrop + pitchSin / pitchCos)).coerceAtLeast(1f)
    private val centerX = size.width / 2f
    private val centerY = size.height * 0.8f - focal * carDrop

    val horizonY = centerY - focal * pitchSin / pitchCos

    /** x sang phải xe, y về phía trước xe. */
    fun local(p: GroundPoint): GroundPoint {
        val dx = p.x - pose.at.x
        val dy = p.y - pose.at.y
        return GroundPoint(dx * headingCos - dy * headingSin, dx * headingSin + dy * headingCos)
    }

    fun depth(local: GroundPoint, z: Float = 0f): Float = (local.y + BACK) * pitchCos - (z - height) * pitchSin

    fun project(local: GroundPoint, z: Float = 0f): Offset {
        val d = depth(local, z).coerceAtLeast(NEAR * 0.5f)
        val up = (local.y + BACK) * pitchSin + (z - height) * pitchCos
        return Offset(centerX + focal * local.x / d, centerY - focal * up / d)
    }

    fun pixelsPerMeter(local: GroundPoint): Float = focal / depth(local).coerceAtLeast(NEAR)

    companion object {
        const val BACK = 30f
        const val NEAR = 4f
        const val FAR = 480f
    }
}

/**
 * Cảnh đường 3D nhìn từ sau xe. Đường, giao lộ, nhà và vị trí biển báo lấy từ OpenStreetMap;
 * chỗ nào bản đồ không có thì để trống, không vẽ thêm cho đẹp. Đèn tín hiệu luôn vẽ tắt vì app không biết đèn đang màu gì.
 */
@Composable
internal fun RoadScene3d(
    nav: DrivingNavigationSnapshot,
    radar: TrafficRadarSnapshot,
    roadMap: RoadMap?,
    vehicle: DrivingVehicleType,
    night: Boolean,
    speedKmh: Int,
    modifier: Modifier = Modifier,
    /** Phần trên bị bảng chỉ đường che, nên đường chân trời phải nằm thấp hơn. */
    topInset: Dp = 0.dp
) {
    val colors = if (night) NightScene else DayScene
    // Khi chạy thử, xe đi theo tuyến mẫu không khớp đường thật nên chỉ vẽ tuyến mẫu.
    val map = remember(roadMap, nav.isDemoSimulating, nav.routeFitVersion) {
        roadMap?.takeIf { !nav.isDemoSimulating } ?: RoadMap(nav.currentLat, nav.currentLon, emptyList(), emptyList(), emptyList())
    }
    val route = if (nav.isRouteActive) nav.routePolyline else emptyList()
    val heading = if (nav.isRouteActive || nav.isDemoSimulating || radar.headingDegrees == 0f) nav.currentHeadingDeg else radar.headingDegrees
    val ahead = remember(map, nav.currentLat, nav.currentLon, heading, route) { map.ahead(nav.currentLat, nav.currentLon, heading, route) }
    val target = remember(map, ahead, nav.currentLat, nav.currentLon, heading, speedKmh < 3) {
        val raw = map.toGround(nav.currentLat, nav.currentLon)
        val path = ahead?.path
        // Kéo xe về đúng tim đường khi GPS chỉ lệch ít.
        val following = route.size >= 2
        if (path != null && path[0].distanceTo(raw) < if (following) 32f else 20f) {
            val toward = pointAlong(path, 12f) ?: path[1]
            Pose(pointAlong(path, 0f, if (!following && ahead.way?.oneWay == false) ahead.way.widthMeters / 4f else 0f) ?: path[0], path[0].bearingTo(toward))
        } else if (path != null && following && speedKmh < 3) {
            // Xe chưa chạy nên chưa biết hướng: quay về phía tuyến để thấy ngay đường phải đi.
            Pose(raw, raw.bearingTo(pointAlong(path, 12f) ?: path[1]))
        } else Pose(raw, heading)
    }
    val pose by rememberSmoothPose(map, target)
    val roads = remember(map) { map.ways.map(::SceneRoad) }
    val routeGround = remember(map, route) { route.map { map.toGround(it.lat, it.lon) } }
    val routeNear = remember(routeGround, ahead) { nearbyRoute(routeGround, ahead) }
    val markers = remember(map, ahead, radar.upcomingAlerts, radar.nearbyPoints) { placeMarkers(map, ahead, radar) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    Box(modifier.clipToBounds().onSizeChanged { viewport = it }) {
        Canvas(Modifier.fillMaxSize()) {
            val camera = SceneCamera(pose, this.size, topInset.toPx())
            drawSkyAndGround(camera, colors)
            drawRoads(camera, pose, roads, routeNear, colors)
            drawRoute(camera, pose, routeNear)
            drawJunctions(camera, ahead)
            drawBuildings(camera, map, colors)
            drawRect(
                Brush.verticalGradient(listOf(colors.haze, colors.haze.copy(alpha = 0f)), camera.horizonY, camera.horizonY + this.size.height * 0.13f),
                Offset(0f, camera.horizonY - 1f), Size(this.size.width, this.size.height * 0.13f)
            )
            markers.sortedByDescending { camera.local(it.at).y }.forEach { drawPole(camera, it) }
            val spot = GroundPoint(0f, 0f)
            drawVehicleFromBehind(vehicle, camera.project(spot), camera.pixelsPerMeter(spot))
        }
        if (viewport != IntSize.Zero) markers.filter { it.point.type != TrafficHazardType.TRAFFIC_LIGHT }.forEach { marker ->
            key(marker.point.id) {
                val (visual, badge) = mapHazardToVisual(marker.point.type, marker.point.speedLimitKmh)
                Box(
                    Modifier.graphicsLayer {
                        val camera = SceneCamera(pose, Size(viewport.width.toFloat(), viewport.height.toFloat()), topInset.toPx())
                        val local = camera.local(marker.at)
                        val foot = camera.project(local, SIGN_POLE_METERS)
                        val scale = (camera.pixelsPerMeter(local) * SIGN_METERS / SIGN_DP.toPx()).coerceIn(0.28f, 1.1f)
                        transformOrigin = TransformOrigin(0.5f, 1f)
                        scaleX = scale
                        scaleY = scale
                        translationX = foot.x - SIGN_DP.toPx() / 2f
                        translationY = foot.y - SIGN_DP.toPx() + 2f
                        alpha = if (local.y < -4f || local.y > MARKER_FAR) 0f else 1f
                    }
                ) { VnRoadSignGraphic(visual, badge, SIGN_DP, junctionExits = marker.point.junctionExits) }
            }
        }
        // Tên đường cắt ngang ngay tại giao lộ sắp tới.
        // Bảng chỉ đường hoặc thẻ cảnh báo đang nói về chính giao lộ này thì không ghi thêm lần nữa.
        ahead?.junctions?.firstOrNull { it.isImportant && it.distanceMeters in 15..260 }?.takeUnless { next ->
            radar.activeProximityAlert?.id == next.junction.id || nav.turnsAt(next.distanceMeters)
        }?.let { next ->
            key(next.junction.id) {
                Text(
                    listOf(next.junction.label, next.crossRoadName).filter { it.isNotBlank() }.joinToString(" · "),
                    Modifier.graphicsLayer {
                        val camera = SceneCamera(pose, Size(viewport.width.toFloat(), viewport.height.toFloat()), topInset.toPx())
                        val at = camera.project(camera.local(next.junction.center), 12f)
                        translationX = (at.x - size.width / 2f).coerceIn(8f, (viewport.width - size.width - 8f).coerceAtLeast(8f))
                        translationY = (at.y - size.height).coerceAtLeast(topInset.toPx() - 24.dp.toPx()).coerceAtLeast(0f)
                    }.clip(RoundedCornerShape(50)).background(Color(0xCC0F172A)).padding(horizontal = 14.dp, vertical = 6.dp),
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1
                )
            }
        }
        if (nav.isDemoSimulating) Text(
            "Chạy thử, biển báo không có thật",
            Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).clip(RoundedCornerShape(12.dp)).background(JunctionAmber)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1C1917)
        )
    }
}

/** Lần rẽ sắp tới nằm ngay tại giao lộ cách xe [junctionMeters] mét. */
internal fun DrivingNavigationSnapshot.turnsAt(junctionMeters: Int): Boolean =
    isRouteActive && nextStep != null && abs(distanceToNextManeuverMeters - junctionMeters) <= 40

/** GPS chỉ báo mỗi giây một lần, nên cho xe trượt dần tới vị trí mới. Nhảy xa thì đặt thẳng. */
@Composable
private fun rememberSmoothPose(map: RoadMap, target: Pose) = remember(map) { PoseAnimation(target) }.let { animation ->
    LaunchedEffect(animation, target) { animation.moveTo(target) }
    remember(animation) { derivedStateOf { animation.current((animation.progress.value * POSE_STEPS).toInt() / POSE_STEPS.toFloat()) } }
}

private class PoseAnimation(start: Pose) {
    val progress = Animatable(1f)
    private var from by mutableStateOf(start)
    private var to by mutableStateOf(start)

    fun current(t: Float): Pose {
        val turn = normalizeDegrees(to.heading - from.heading + 180f) - 180f
        val a = from.at
        val b = to.at
        return Pose(GroundPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t), normalizeDegrees(from.heading + turn * min(1f, t * 1.6f)))
    }

    suspend fun moveTo(target: Pose) {
        if (target === to) return
        val now = current(progress.value)
        progress.snapTo(0f)
        from = if (now.at.distanceTo(target.at) > 90f) target else now
        to = target
        progress.animateTo(1f, tween(1_000, easing = LinearEasing))
    }
}

private class SceneMarker(val point: TrafficHazardPoint, val at: GroundPoint, val pathHeading: Float?)

private fun placeMarkers(map: RoadMap, ahead: RoadAhead?, radar: TrafficRadarSnapshot): List<SceneMarker> =
    (radar.upcomingAlerts + radar.nearbyPoints)
        .distinctBy { it.id }
        .filter { it.type != TrafficHazardType.JUNCTION && it.distanceMeters <= MARKER_FAR }
        .mapNotNull { point ->
            val at = map.toGround(point.lat, point.lon)
            val path = ahead?.path ?: return@mapNotNull SceneMarker(point, at, null)
            val on = projectOnto(path, at) ?: return@mapNotNull null
            val half = (ahead.way?.widthMeters ?: 8f) / 2f + 1.6f
            when {
                on.offset > 60f -> null
                // Bản đồ thường ghi biển ngay trên tim đường; dựng cột ra lề phải để khỏi che đường.
                on.offset < half -> SceneMarker(point, pointAlong(path, on.along, half) ?: at, path[on.segment].bearingTo(path[on.segment + 1]))
                else -> SceneMarker(point, at, null)
            }
        }
        .take(12)

private fun DrawScope.drawSkyAndGround(camera: SceneCamera, colors: SceneColors) {
    drawRect(Brush.verticalGradient(listOf(colors.sky, colors.haze), 0f, camera.horizonY.coerceAtLeast(1f)))
    val far = camera.horizonY.coerceAtLeast(0f)
    drawRect(Brush.verticalGradient(listOf(colors.groundFar, colors.ground), far, far + (size.height - far) * 0.5f), Offset(0f, camera.horizonY), Size(size.width, size.height - camera.horizonY))
}

/** Dải mặt đường nối các điểm; mọi mảnh cùng chiều quay để gộp chung một [Path] mà không bị thủng. */
private fun Path.addStrip(camera: SceneCamera, points: List<GroundPoint>, halfWidth: Float, maxDepth: Float = SceneCamera.FAR) {
    val local = points.map(camera::local)
    for (i in 0 until local.lastIndex) {
        val a = local[i]
        val b = local[i + 1]
        if (minOf(a.y, b.y) > maxDepth || maxOf(a.y, b.y) < -SceneCamera.BACK) continue
        val length = a.distanceTo(b)
        if (length < 0.05f) continue
        val nx = -(b.y - a.y) / length * halfWidth
        val ny = (b.x - a.x) / length * halfWidth
        addGround(camera, listOf(GroundPoint(a.x + nx, a.y + ny), GroundPoint(b.x + nx, b.y + ny), GroundPoint(b.x - nx, b.y - ny), GroundPoint(a.x - nx, a.y - ny)))
        val turn = if (i == 0) 180f else angleBetween(local[i - 1].bearingTo(a), a.bearingTo(b))
        if (halfWidth > 1f && a.y in -25f..220f) {
            if (turn > 20f) addGround(camera, disc(a, halfWidth))
            else if (turn > 0.2f) {
                // Hai mảnh tam giác nhỏ là đủ lấp khe hở ở khúc cong nhẹ.
                val p = local[i - 1]
                val before = p.distanceTo(a).coerceAtLeast(0.01f)
                val mx = -(a.y - p.y) / before * halfWidth
                val my = (a.x - p.x) / before * halfWidth
                addGround(camera, listOf(a, GroundPoint(a.x + nx, a.y + ny), GroundPoint(a.x + mx, a.y + my)))
                addGround(camera, listOf(a, GroundPoint(a.x - nx, a.y - ny), GroundPoint(a.x - mx, a.y - my)))
            }
        }
        if (halfWidth > 1f && i == local.lastIndex - 1 && b.y in -25f..220f) addGround(camera, disc(b, halfWidth))
    }
}

private fun disc(center: GroundPoint, radius: Float, corners: Int = 24): List<GroundPoint> = List(corners) {
    val angle = -2.0 * Math.PI * it / corners
    GroundPoint(center.x + (cos(angle) * radius).toFloat(), center.y + (sin(angle) * radius).toFloat())
}

/** Cắt phần nằm sau máy quay rồi chiếu lên màn hình. */
private fun Path.addGround(camera: SceneCamera, polygon: List<GroundPoint>) {
    val clipped = mutableListOf<GroundPoint>()
    polygon.forEachIndexed { i, a ->
        val b = polygon[(i + 1) % polygon.size]
        val da = camera.depth(a) - SceneCamera.NEAR
        val db = camera.depth(b) - SceneCamera.NEAR
        if (da >= 0f) clipped.add(a)
        if ((da >= 0f) != (db >= 0f)) {
            val t = da / (da - db)
            clipped.add(GroundPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
    }
    if (clipped.size >= 3) addPolygon(clipped.map { camera.project(it) })
}

private fun Path.addPolygon(points: List<Offset>) {
    var area = 0f
    points.forEachIndexed { i, p ->
        val q = points[(i + 1) % points.size]
        area += p.x * q.y - q.x * p.y
    }
    (if (area < 0f) points.asReversed() else points).forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    close()
}

/** Đường đã bo góc sẵn, kèm vùng bao để bỏ qua nhanh những con đường ở xa. */
private class SceneRoad(val way: RoadWay) {
    val points = roundCorners(way.points, 6f)
    private val center = GroundPoint(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat())
    private val radius = points.maxOf { it.distanceTo(center) }
    fun isNear(p: GroundPoint) = center.distanceTo(p) - radius < SceneCamera.FAR
}

/** Tuyến đường quanh xe, gồm cả một đoạn ngắn đã đi qua để mặt đường không bị cụt ngay sau xe. */
private fun nearbyRoute(route: List<GroundPoint>, ahead: RoadAhead?): List<GroundPoint> {
    if (route.size < 2) return emptyList()
    val path = ahead?.path ?: route
    val at = projectOnto(route, path[0]) ?: return path
    val behind = mutableListOf<GroundPoint>()
    var length = 0f
    var last = path[0]
    for (i in at.segment downTo 0) {
        length += route[i].distanceTo(last)
        last = route[i]
        if (length > 0.5f) behind.add(0, last)
        if (length > 60f) break
    }
    return roundCorners(behind + path, 9f)
}

private fun DrawScope.drawRoads(camera: SceneCamera, pose: Pose, roads: List<SceneRoad>, route: List<GroundPoint>, colors: SceneColors) {
    val near = roads.filter { it.isNear(pose.at) }
    val curbs = Path()
    val small = Path()
    val main = Path()
    near.forEach { road ->
        curbs.addStrip(camera, road.points, road.way.widthMeters / 2f + 1.3f)
        (if (road.way.roadClass.rank >= RoadClass.TERTIARY.rank) main else small).addStrip(camera, road.points, road.way.widthMeters / 2f)
    }
    // Tuyến có thể đi qua hẻm mà bản đồ vùng này chưa tải, nên dưới tuyến luôn có mặt đường.
    curbs.addStrip(camera, route, ROUTE_ROAD_HALF + 1.3f)
    small.addStrip(camera, route, ROUTE_ROAD_HALF)
    drawPath(curbs, colors.curb)
    drawPath(small, colors.road)
    drawPath(main, colors.mainRoad)

    val markings = Path()
    near.filter { it.way.lanes >= 2 && !it.way.roundabout }.forEach { markings.addDashes(camera, it.way) }
    drawPath(markings, colors.marking.copy(alpha = 0.6f))
}

private fun Path.addDashes(camera: SceneCamera, way: RoadWay) {
    // Đường hai chiều chỉ kẻ tim đường; đường một chiều kẻ vạch chia làn.
    val offsets = if (way.oneWay) (1 until way.lanes).map { (it - way.lanes / 2f) * (way.widthMeters / way.lanes) } else listOf(0f)
    var length = 0f
    for (i in 0 until way.points.lastIndex) length += way.points[i].distanceTo(way.points[i + 1])
    var at = 14f
    while (at < length - 14f) {
        val near = pointAlong(way.points, at)?.let(camera::local)
        if (near != null && near.y in -20f..150f && abs(near.x) < 120f) offsets.forEach { offset ->
            val a = pointAlong(way.points, at, offset)
            val b = pointAlong(way.points, at + 3.5f, offset)
            if (a != null && b != null) addStrip(camera, listOf(a, b), 0.14f)
        }
        at += 9f
    }
}

private fun DrawScope.drawRoute(camera: SceneCamera, pose: Pose, route: List<GroundPoint>) {
    val at = projectOnto(route, pose.at) ?: return
    val rest = listOf(at.point) + route.drop(at.segment + 1).dropWhile { it.distanceTo(at.point) < 0.3f }
    // Xe chưa ở trên tuyến: chấm tròn dẫn từ xe ra tới đường, vì đoạn này không có trong lộ trình.
    if (at.offset > 4f) {
        val dots = Path()
        val count = (at.offset / 3.5f).toInt()
        for (i in 1 until count) {
            val t = i / count.toFloat()
            dots.addGround(camera, disc(camera.local(GroundPoint(pose.at.x + (at.point.x - pose.at.x) * t, pose.at.y + (at.point.y - pose.at.y) * t)), 0.7f))
        }
        drawPath(dots, RouteBlue)
    }
    drawPath(Path().apply { addStrip(camera, rest, 1.65f) }, RouteEdge)
    val lit = Brush.verticalGradient(listOf(Color(0xFF7DB4FF), RouteBlue), camera.horizonY.coerceAtLeast(0f), size.height)
    drawPath(Path().apply { addStrip(camera, rest, 1.3f) }, lit)

    val arrows = Path()
    var along = 14f
    while (along < 130f) {
        val tip = pointAlong(rest, along + 1.5f) ?: break
        val left = pointAlong(rest, along, -0.8f) ?: break
        val right = pointAlong(rest, along, 0.8f) ?: break
        val notch = pointAlong(rest, along + 0.6f) ?: break
        arrows.addGround(camera, listOf(tip, right, notch).map(camera::local))
        arrows.addGround(camera, listOf(tip, notch, left).map(camera::local))
        along += 12f
    }
    drawPath(arrows, Color.White.copy(alpha = 0.75f))
}

private fun DrawScope.drawJunctions(camera: SceneCamera, ahead: RoadAhead?) {
    ahead?.junctions?.filter { it.isImportant && it.distanceMeters <= 260 }?.take(2)?.forEach { next ->
        val center = camera.local(next.junction.center)
        listOf(13f to 0.10f, 10.5f to 0.14f, 8f to 0.18f).forEach { (radius, alpha) ->
            drawPath(Path().apply { addGround(camera, disc(center, radius, 36)) }, JunctionAmber.copy(alpha = alpha))
        }
    }
}

private fun DrawScope.drawBuildings(camera: SceneCamera, map: RoadMap, colors: SceneColors) {
    map.buildings.mapNotNull { building ->
        val base = building.outline.map(camera::local)
        val nearest = base.minOf { it.y }
        // Nhà nằm sau xe sẽ che mất màn hình nên không vẽ.
        if (nearest < 2f || nearest > 260f || base.all { abs(it.x) > 60f + nearest * 0.8f }) null else Triple(building, base, nearest)
    }.sortedByDescending { it.third }.takeLast(MAX_BUILDINGS).forEach { (building, base, distance) -> drawBuilding(camera, building, base, distance, colors) }
}

private fun DrawScope.drawBuilding(camera: SceneCamera, building: Building, base: List<GroundPoint>, distance: Float, colors: SceneColors) {
    val height = building.heightMeters.coerceIn(3f, 24f)
    val fade = ((distance - 90f) / 170f).coerceIn(0f, 1f)
    val roof = base.map { camera.project(it, height) }
    val feet = base.map { camera.project(it) }
    val top = roof.minOf { it.y }
    val bottom = feet.maxOf { it.y }
    var turn = 0f
    base.forEachIndexed { i, p -> base[(i + 1) % base.size].let { turn += p.x * it.y - it.x * p.y } }
    // Tường tối dần xuống chân cho có khối; chỉ vẽ mặt tường quay về phía máy quay.
    fun wallBrush(color: Color) = lerp(color, colors.haze, fade).let { Brush.verticalGradient(listOf(lerp(it, colors.roof, 0.35f), lerp(it, colors.ground, 0.35f)), top, bottom) }
    val light = wallBrush(colors.wallLight)
    val dark = wallBrush(colors.wallDark)
    val windows = Path()
    base.indices.sortedByDescending { base[it].y + base[(it + 1) % base.size].y }.forEach { i ->
        val k = (i + 1) % base.size
        val a = base[i]
        val b = base[k]
        val side = (a.x * (b.y - a.y) - (a.y + SceneCamera.BACK) * (b.x - a.x)) * if (turn > 0f) 1f else -1f
        if (side >= 0f) return@forEach
        val facesUs = abs(b.x - a.x) > abs(b.y - a.y)
        drawPath(Path().apply { addPolygon(listOf(feet[i], feet[k], roof[k], roof[i])) }, if (facesUs) light else dark)
        if (distance < 110f) windows.addWindows(camera, a, b, height)
    }
    drawPath(windows, colors.window.copy(alpha = colors.window.alpha * (1f - distance / 110f).coerceAtLeast(0f)))
    val roofPath = Path().apply { addPolygon(roof) }
    drawPath(roofPath, lerp(colors.roof, colors.haze, fade))
    drawPath(roofPath, Color.White.copy(alpha = 0.10f * (1f - fade)), style = Stroke(1.5f, join = StrokeJoin.Round))
}

/** Hàng cửa sổ mờ cho mặt tường, chỉ để nhà bớt trơ; không phải số cửa thật. */
private fun Path.addWindows(camera: SceneCamera, a: GroundPoint, b: GroundPoint, height: Float) {
    val columns = (a.distanceTo(b) / 3.2f).toInt().coerceAtMost(8)
    val floors = (height / 3.3f).toInt().coerceAtMost(6)
    for (column in 0 until columns) for (floor in 0 until floors) {
        fun at(u: Float) = ((column + u) / columns).let { GroundPoint(a.x + (b.x - a.x) * it, a.y + (b.y - a.y) * it) }
        val low = floor * (height / floors) + 1f
        addPolygon(listOf(camera.project(at(0.28f), low), camera.project(at(0.72f), low), camera.project(at(0.72f), low + 1.5f), camera.project(at(0.28f), low + 1.5f)))
    }
}

private fun DrawScope.drawPole(camera: SceneCamera, marker: SceneMarker) {
    val local = camera.local(marker.at)
    if (local.y < -4f || local.y > MARKER_FAR) return
    val unit = camera.pixelsPerMeter(local)
    val foot = camera.project(local)
    if (marker.point.type == TrafficHazardType.PEDESTRIAN_CROSSING && marker.pathHeading != null) drawCrosswalk(camera, marker)
    val isLight = marker.point.type == TrafficHazardType.TRAFFIC_LIGHT
    val top = camera.project(local, if (isLight) 5.2f else SIGN_POLE_METERS)
    drawLine(Color(0xFF94A3B8), foot, top, strokeWidth = (unit * 0.24f).coerceIn(1.5f, 8f), cap = StrokeCap.Round)
    if (!isLight) return
    val boxWidth = (unit * 2.1f).coerceIn(9f, 60f)
    val boxHeight = boxWidth * 2.5f
    val corner = Offset(top.x - boxWidth / 2f, top.y - boxHeight)
    drawRoundRect(Color.White, corner - Offset(1.5f, 1.5f), Size(boxWidth + 3f, boxHeight + 3f), CornerRadius(boxWidth * 0.28f))
    drawRoundRect(Color(0xFF0F172A), corner, Size(boxWidth, boxHeight), CornerRadius(boxWidth * 0.25f))
    // Ba bóng cùng tối: có đèn ở đây, nhưng không biết đang xanh hay đỏ.
    listOf(Color(0xFF8B3A3A), Color(0xFF8A6A2B), Color(0xFF2F6B47)).forEachIndexed { i, lamp ->
        drawCircle(lamp, boxWidth * 0.31f, Offset(top.x, corner.y + boxHeight * (0.19f + 0.31f * i)))
    }
}

private fun DrawScope.drawCrosswalk(camera: SceneCamera, marker: SceneMarker) {
    val rad = Math.toRadians(marker.pathHeading!!.toDouble())
    val forward = GroundPoint(sin(rad).toFloat(), cos(rad).toFloat())
    val stripes = Path()
    for (i in 1..8) {
        // Cột biển đứng ở lề phải, vạch trải từ đó sang trái.
        val x = marker.at.x - forward.y * (1.2f + i * 1.3f)
        val y = marker.at.y + forward.x * (1.2f + i * 1.3f)
        stripes.addStrip(camera, listOf(GroundPoint(x - forward.x * 1.6f, y - forward.y * 1.6f), GroundPoint(x + forward.x * 1.6f, y + forward.y * 1.6f)), 0.35f)
    }
    drawPath(stripes, Color.White.copy(alpha = 0.9f))
}

private val SIGN_DP = 72.dp
private const val SIGN_METERS = 4.2f
private const val SIGN_POLE_METERS = 3f
private const val MARKER_FAR = 260f
/** Nửa bề rộng mặt đường vẽ dưới tuyến khi không biết đường thật rộng bao nhiêu. */
private const val ROUTE_ROAD_HALF = 2.1f
private const val MAX_BUILDINGS = 70
private const val POSE_STEPS = 30
