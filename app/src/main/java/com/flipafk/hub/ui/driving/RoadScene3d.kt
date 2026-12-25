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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import com.flipafk.hub.driving.normalizeDegrees
import com.flipafk.hub.driving.pointAlong
import com.flipafk.hub.driving.projectOnto
import com.flipafk.hub.model.DrivingVehicleType
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private class SceneColors(
    val sky: Color, val haze: Color, val ground: Color,
    val road: Color, val mainRoad: Color, val edge: Color, val marking: Color,
    val roof: Color, val wallLight: Color, val wallDark: Color
)

private val NightScene = SceneColors(
    sky = Color(0xFF0B1428), haze = Color(0xFF1C2B48), ground = Color(0xFF101A2C),
    road = Color(0xFF34425C), mainRoad = Color(0xFF43536F), edge = Color(0xFF6B7D9C), marking = Color(0xFFD6DEEB),
    roof = Color(0xFF26344F), wallLight = Color(0xFF1F2B43), wallDark = Color(0xFF182238)
)
private val DayScene = SceneColors(
    sky = Color(0xFF8EC5F4), haze = Color(0xFFDDEBF7), ground = Color(0xFFE4EADF),
    road = Color(0xFF8D98A8), mainRoad = Color(0xFF768296), edge = Color(0xFFFFFFFF), marking = Color(0xFFFFFFFF),
    roof = Color(0xFFF8F6F1), wallLight = Color(0xFFE2DDD3), wallDark = Color(0xFFCCC6BA)
)
private val RouteBlue = Color(0xFF2F7DF6)
private val JunctionAmber = Color(0xFFF59E0B)

/** Vị trí và hướng xe trên mặt đất, dùng làm gốc cho máy quay đặt phía sau xe. */
private class Pose(val at: GroundPoint, val heading: Float)

/** Máy quay đứng sau và cao hơn xe, nhìn chếch xuống mặt đường. */
private class SceneCamera(private val pose: Pose, size: Size, topInset: Float) {
    private val headingSin = sin(Math.toRadians(pose.heading.toDouble())).toFloat()
    private val headingCos = cos(Math.toRadians(pose.heading.toDouble())).toFloat()
    private val focal = minOf(size.height * 1.1f, size.width * 1.35f, (size.height * 0.8f - topInset) / (CAR_DROP + PITCH_SIN / PITCH_COS)).coerceAtLeast(1f)
    private val centerX = size.width / 2f
    private val centerY = size.height * 0.8f - focal * CAR_DROP

    val horizonY = centerY - focal * PITCH_SIN / PITCH_COS

    /** x sang phải xe, y về phía trước xe. */
    fun local(p: GroundPoint): GroundPoint {
        val dx = p.x - pose.at.x
        val dy = p.y - pose.at.y
        return GroundPoint(dx * headingCos - dy * headingSin, dx * headingSin + dy * headingCos)
    }

    fun depth(local: GroundPoint, z: Float = 0f): Float = (local.y + BACK) * PITCH_COS - (z - HEIGHT) * PITCH_SIN

    fun project(local: GroundPoint, z: Float = 0f): Offset {
        val d = depth(local, z).coerceAtLeast(NEAR * 0.5f)
        val up = (local.y + BACK) * PITCH_SIN + (z - HEIGHT) * PITCH_COS
        return Offset(centerX + focal * local.x / d, centerY - focal * up / d)
    }

    fun pixelsPerMeter(local: GroundPoint): Float = focal / depth(local).coerceAtLeast(NEAR)

    companion object {
        const val BACK = 30f
        const val HEIGHT = 17f
        const val NEAR = 4f
        const val PITCH_SIN = 0.2588f
        const val PITCH_COS = 0.9659f
        /** Tỷ lệ độ sâu của xe so với trục nhìn, để xe luôn nằm ở 80% chiều cao khung. */
        const val CAR_DROP = (HEIGHT * PITCH_COS - BACK * PITCH_SIN) / (BACK * PITCH_COS + HEIGHT * PITCH_SIN)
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
    val target = remember(map, ahead, nav.currentLat, nav.currentLon, heading) {
        val raw = map.toGround(nav.currentLat, nav.currentLon)
        val path = ahead?.path
        // Kéo xe về đúng tim đường khi GPS chỉ lệch ít.
        if (path != null && path[0].distanceTo(raw) < 20f) {
            val toward = pointAlong(path, 12f) ?: path[1]
            Pose(pointAlong(path, 0f, if (ahead.way?.oneWay == false) ahead.way.widthMeters / 4f else 0f) ?: path[0], path[0].bearingTo(toward))
        } else Pose(raw, heading)
    }
    val pose by rememberSmoothPose(map, target)
    val routeGround = remember(map, route) { route.map { map.toGround(it.lat, it.lon) } }
    val markers = remember(map, ahead, radar.upcomingAlerts, radar.nearbyPoints) { placeMarkers(map, ahead, radar) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    Box(modifier.clipToBounds().onSizeChanged { viewport = it }) {
        Canvas(Modifier.fillMaxSize()) {
            val camera = SceneCamera(pose, this.size, topInset.toPx())
            drawSkyAndGround(camera, colors)
            drawRoads(camera, map, ahead, colors)
            drawRoute(camera, pose, routeGround, ahead, nav.isRouteActive)
            drawJunctions(camera, ahead)
            drawBuildings(camera, map, colors)
            drawRect(
                Brush.verticalGradient(listOf(colors.haze, colors.haze.copy(alpha = 0f)), camera.horizonY, camera.horizonY + this.size.height * 0.13f),
                Offset(0f, camera.horizonY - 1f), Size(this.size.width, this.size.height * 0.13f)
            )
            markers.sortedByDescending { camera.local(it.at).y }.forEach { drawPole(camera, it) }
            drawVehicle(camera, vehicle)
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
                ) { VnRoadSignGraphic(visual, badge, SIGN_DP) }
            }
        }
        // Tên đường cắt ngang ngay tại giao lộ sắp tới.
        ahead?.junctions?.filter { it.isImportant && it.distanceMeters in 15..260 }?.take(1)?.forEach { next ->
            key(next.junction.id) {
                Text(
                    listOf(next.junction.label, next.crossRoadName).filter { it.isNotBlank() }.joinToString(" · "),
                    Modifier.graphicsLayer {
                        val camera = SceneCamera(pose, Size(viewport.width.toFloat(), viewport.height.toFloat()), topInset.toPx())
                        val at = camera.project(camera.local(next.junction.center), 12f)
                        translationX = (at.x - size.width / 2f).coerceIn(8f, (viewport.width - size.width - 8f).coerceAtLeast(8f))
                        translationY = (at.y - size.height).coerceAtLeast(topInset.toPx() - 24.dp.toPx()).coerceAtLeast(0f)
                    }.clip(RoundedCornerShape(12.dp)).background(Color(0xE60F172A)).padding(horizontal = 12.dp, vertical = 6.dp),
                    fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1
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
    drawRect(colors.ground, Offset(0f, camera.horizonY), Size(size.width, size.height - camera.horizonY))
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
        if (i > 0 && halfWidth > 1f && a.y in -20f..220f) addGround(camera, disc(a, halfWidth))
    }
}

private fun disc(center: GroundPoint, radius: Float, corners: Int = 12): List<GroundPoint> = List(corners) {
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

private fun DrawScope.drawRoads(camera: SceneCamera, map: RoadMap, ahead: RoadAhead?, colors: SceneColors) {
    val edges = Path()
    val small = Path()
    val main = Path()
    map.ways.forEach { way ->
        edges.addStrip(camera, way.points, way.widthMeters / 2f + 0.5f)
        (if (way.roadClass.rank >= RoadClass.TERTIARY.rank) main else small).addStrip(camera, way.points, way.widthMeters / 2f)
    }
    drawPath(edges, colors.edge)
    drawPath(small, colors.road)
    drawPath(main, colors.mainRoad)

    val markings = Path()
    map.ways.filter { it.lanes >= 2 && !it.roundabout }.forEach { markings.addDashes(camera, it) }
    drawPath(markings, colors.marking.copy(alpha = 0.85f))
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

private fun DrawScope.drawRoute(camera: SceneCamera, pose: Pose, route: List<GroundPoint>, ahead: RoadAhead?, active: Boolean) {
    if (!active || route.size < 2) return
    val path = ahead?.path ?: route
    val strip = Path()
    strip.addStrip(camera, listOf(pose.at) + path.drop(1), 2.1f)
    drawPath(strip, RouteBlue)
}

private fun DrawScope.drawJunctions(camera: SceneCamera, ahead: RoadAhead?) {
    ahead?.junctions?.filter { it.isImportant && it.distanceMeters <= 260 }?.take(2)?.forEach { next ->
        val area = Path().apply { addGround(camera, disc(camera.local(next.junction.center), 12f, 28)) }
        drawPath(area, JunctionAmber.copy(alpha = 0.5f))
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
    val fade = ((distance - 120f) / 140f).coerceIn(0f, 1f)
    val light = Path()
    val dark = Path()
    base.forEachIndexed { i, a ->
        val b = base[(i + 1) % base.size]
        val wall = if (abs(b.x - a.x) > abs(b.y - a.y)) light else dark
        wall.addPolygon(listOf(camera.project(a), camera.project(b), camera.project(b, height), camera.project(a, height)))
    }
    drawPath(dark, lerp(colors.wallDark, colors.haze, fade))
    drawPath(light, lerp(colors.wallLight, colors.haze, fade))
    drawPath(Path().apply { addPolygon(base.map { camera.project(it, height) }) }, lerp(colors.roof, colors.haze, fade))
}

private fun DrawScope.drawPole(camera: SceneCamera, marker: SceneMarker) {
    val local = camera.local(marker.at)
    if (local.y < -4f || local.y > MARKER_FAR) return
    val unit = camera.pixelsPerMeter(local)
    val foot = camera.project(local)
    if (marker.point.type == TrafficHazardType.PEDESTRIAN_CROSSING && marker.pathHeading != null) drawCrosswalk(camera, marker)
    val isLight = marker.point.type == TrafficHazardType.TRAFFIC_LIGHT
    val top = camera.project(local, if (isLight) 5.2f else SIGN_POLE_METERS)
    drawLine(Color(0xFF94A3B8), foot, top, strokeWidth = (unit * 0.28f).coerceIn(1.5f, 9f))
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

// region Xe nhìn từ phía sau

private fun DrawScope.drawVehicle(camera: SceneCamera, vehicle: DrivingVehicleType) {
    val shadowHalf = if (vehicle == DrivingVehicleType.MOTORBIKE) 1.1f else 2.7f
    val shadow = Path().apply { addGround(camera, disc(GroundPoint(0f, 0f), 1f, 28).map { GroundPoint(it.x * shadowHalf, it.y * 5f) }) }
    drawPath(shadow, Color.Black.copy(alpha = 0.28f))
    when (vehicle) {
        DrivingVehicleType.ARROW -> drawArrow(camera)
        DrivingVehicleType.MOTORBIKE -> drawMotorbike(camera)
        DrivingVehicleType.TRUCK -> {
            drawWheels(camera, 2.2f, -4.4f)
            drawBlock(camera, 2.2f, -4.6f, 4.8f, 0.7f, 1.5f, Color(0xFF334155))
            drawBlock(camera, 2.2f, 2.6f, 4.8f, 1.5f, 5f, Color(0xFF2563EB))
            drawBlock(camera, 2.3f, -4.8f, 2.4f, 1.4f, 6.2f, Color(0xFFF1F5F9))
            drawTailLights(camera, 2.2f, -4.8f, 0.9f, 1.4f)
        }
        else -> {
            val tall = vehicle == DrivingVehicleType.SUV
            val roof = if (tall) 3.7f else 3.1f
            drawWheels(camera, 1.95f, -3.9f)
            drawBlock(camera, 1.95f, -4f, 4f, 0.5f, if (tall) 2.1f else 1.8f, Color(0xFF2563EB), taper = 0.94f)
            drawBlock(camera, 1.75f, -3f, 1.7f, if (tall) 2.1f else 1.8f, roof, Color(0xFF1E3A5F), taper = 0.74f, topColor = Color(0xFF3B82F6))
            drawTailLights(camera, 1.95f, -4f, 1.15f, 1.6f)
            drawPlate(camera, -4f, 0.75f)
        }
    }
}

/** Khối hộp thon dần lên trên; chỉ vẽ các mặt thấy được từ phía sau. Kích thước lớn hơn xe thật để dễ nhìn. */
private fun DrawScope.drawBlock(
    camera: SceneCamera, half: Float, back: Float, front: Float, bottom: Float, top: Float, color: Color,
    taper: Float = 1f, topColor: Color = lerp(color, Color.White, 0.22f)
) {
    fun corner(x: Float, y: Float, z: Float): Offset {
        val k = if (z == top) taper else 1f
        val middle = (back + front) / 2f
        return camera.project(GroundPoint(x * k, middle + (y - middle) * k), z)
    }
    fun face(color: Color, points: List<Offset>) = drawPath(Path().apply { addPolygon(points) }, color)
    face(topColor, listOf(corner(-half, back, top), corner(half, back, top), corner(half, front, top), corner(-half, front, top)))
    face(color, listOf(corner(-half, back, bottom), corner(half, back, bottom), corner(half, back, top), corner(-half, back, top)))
}

private fun DrawScope.drawTailLights(camera: SceneCamera, half: Float, y: Float, bottom: Float, top: Float) {
    listOf(-1f, 1f).forEach { side ->
        val a = camera.project(GroundPoint(side * half * 0.95f, y), top)
        val b = camera.project(GroundPoint(side * half * 0.55f, y), bottom)
        drawRect(Color(0xFFEF4444), Offset(min(a.x, b.x), a.y), Size(abs(a.x - b.x), b.y - a.y))
    }
}

private fun DrawScope.drawWheels(camera: SceneCamera, half: Float, back: Float) = listOf(-1f, 1f).forEach { side ->
    val a = camera.project(GroundPoint(side * half, back), 0.9f)
    val b = camera.project(GroundPoint(side * half * 0.66f, back), 0f)
    drawRoundRect(Color(0xFF0B0F17), Offset(min(a.x, b.x), a.y), Size(abs(a.x - b.x), b.y - a.y), CornerRadius((b.y - a.y) * 0.25f))
}

private fun DrawScope.drawPlate(camera: SceneCamera, y: Float, z: Float) {
    val a = camera.project(GroundPoint(-0.55f, y), z + 0.45f)
    val b = camera.project(GroundPoint(0.55f, y), z)
    drawRoundRect(Color(0xFFF8FAFC), a, Size(b.x - a.x, b.y - a.y), CornerRadius((b.y - a.y) * 0.15f))
}

private fun DrawScope.drawMotorbike(camera: SceneCamera) {
    drawBlock(camera, 0.35f, -2f, 2f, 0f, 1.5f, Color(0xFF1F2937))
    drawBlock(camera, 0.55f, -1.8f, 1.6f, 1.4f, 2.1f, Color(0xFFDC2626))
    drawBlock(camera, 1.2f, 1.2f, 1.5f, 2.1f, 2.4f, Color(0xFF475569))
    drawBlock(camera, 0.85f, -0.6f, 0.5f, 2f, 4f, Color(0xFF2563EB), taper = 0.85f)
    val head = GroundPoint(0f, 0f)
    drawCircle(Color(0xFFF8FAFC), camera.pixelsPerMeter(head) * 0.68f, camera.project(head, 4.7f))
    drawTailLights(camera, 0.5f, -1.8f, 1.5f, 1.9f)
}

private fun DrawScope.drawArrow(camera: SceneCamera) {
    fun shape(grow: Float) = Path().apply {
        addPolygon(listOf(0f to 5f, 3.2f to -3.4f, 0f to -1.6f, -3.2f to -3.4f).map { (x, y) -> camera.project(GroundPoint(x * grow, y * grow), 0.6f) })
    }
    drawPath(shape(1.25f), Color.White)
    drawPath(shape(1f), RouteBlue)
}

// endregion

private val SIGN_DP = 72.dp
private const val SIGN_METERS = 4.2f
private const val SIGN_POLE_METERS = 3f
private const val MARKER_FAR = 260f
private const val MAX_BUILDINGS = 70
private const val POSE_STEPS = 30
