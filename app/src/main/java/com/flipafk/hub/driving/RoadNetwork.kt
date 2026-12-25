package com.flipafk.hub.driving

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Cấp đường theo thẻ `highway` của OpenStreetMap; [rank] càng lớn thì đường càng quan trọng. */
enum class RoadClass(val rank: Int, val laneCount: Int) {
    MOTORWAY(7, 4), TRUNK(6, 4), PRIMARY(5, 4), SECONDARY(4, 3), TERTIARY(3, 2),
    UNCLASSIFIED(2, 2), RESIDENTIAL(1, 2), LIVING_STREET(0, 1);

    companion object {
        fun of(tag: String): RoadClass? = entries.firstOrNull { it.name.equals(tag.removeSuffix("_link"), ignoreCase = true) }
    }
}

/** Điểm trên mặt đường, tính bằng mét về phía đông và phía bắc so với gốc của [RoadMap]. */
data class GroundPoint(val x: Float, val y: Float) {
    fun distanceTo(o: GroundPoint) = hypot(x - o.x, y - o.y)
    fun bearingTo(o: GroundPoint): Float = normalizeDegrees(Math.toDegrees(atan2((o.x - x).toDouble(), (o.y - y).toDouble())).toFloat())
}

class RoadWay(
    val roadClass: RoadClass,
    val name: String,
    val oneWay: Boolean,
    val roundabout: Boolean,
    val maxSpeedKmh: Int?,
    val lanes: Int,
    val nodeIds: List<Long>,
    val points: List<GroundPoint>
) {
    val widthMeters: Float get() = (lanes * 3.2f).coerceIn(4f, 24f)
}

/** Nhánh đường đi ra từ một giao lộ. */
data class JunctionArm(val bearing: Float, val roadClass: RoadClass, val name: String)

class RoadJunction(
    val id: String,
    val center: GroundPoint,
    val arms: List<JunctionArm>,
    val roundabout: Boolean,
    val hasTrafficLight: Boolean
) {
    val label: String = when {
        roundabout -> "Vòng xuyến"
        arms.size == 3 -> "Ngã ba"
        arms.size == 4 -> "Ngã tư"
        arms.size == 5 -> "Ngã năm"
        arms.size == 6 -> "Ngã sáu"
        else -> "Giao lộ"
    }

    /** Các nhánh cắt ngang hướng xe đang đi tới. */
    fun crossingArms(heading: Float): List<JunctionArm> =
        arms.filter { angleBetween(it.bearing, heading) > 35f && angleBetween(it.bearing, heading + 180f) > 35f }
}

class Building(val outline: List<GroundPoint>, val heightMeters: Float)

data class JunctionAhead(val junction: RoadJunction, val distanceMeters: Int, val heading: Float) {
    val crossRoadName: String =
        junction.crossingArms(heading).filter { it.name.isNotBlank() }.maxByOrNull { it.roadClass.rank }?.name.orEmpty()

    /** Ngõ nhỏ cắt đường nhỏ thì chỉ vẽ, không báo, để người lái không bị nhắc liên tục. */
    val isImportant: Boolean =
        junction.hasTrafficLight || junction.roundabout || junction.crossingArms(heading).any { it.roadClass.rank >= RoadClass.TERTIARY.rank }
}

/** Đoạn đường xe sắp đi qua. [path] bắt đầu tại vị trí xe đã kéo về đúng tim đường. */
class RoadAhead(val path: List<GroundPoint>, val way: RoadWay?, val junctions: List<JunctionAhead>) {
    fun distanceFromPath(p: GroundPoint): Float = projectOnto(path, p)?.offset ?: Float.MAX_VALUE
}

class PathProjection(val segment: Int, val point: GroundPoint, val offset: Float, val along: Float)

/** Đường, giao lộ, đèn và nhà quanh xe, lấy nguyên từ OpenStreetMap. */
class RoadMap(
    val originLat: Double,
    val originLon: Double,
    val ways: List<RoadWay>,
    signals: List<GroundPoint>,
    val buildings: List<Building>
) {
    private val metersPerLon = METERS_PER_LAT * cos(Math.toRadians(originLat))
    private val waysByNode: Map<Long, List<Pair<RoadWay, Int>>> = buildMap<Long, MutableList<Pair<RoadWay, Int>>> {
        ways.forEach { way -> way.nodeIds.forEachIndexed { i, id -> getOrPut(id) { mutableListOf() }.add(way to i) } }
    }
    val junctions: List<RoadJunction> = findJunctions(signals)

    fun toGround(lat: Double, lon: Double) =
        GroundPoint(((lon - originLon) * metersPerLon).toFloat(), ((lat - originLat) * METERS_PER_LAT).toFloat())

    fun toLatLng(p: GroundPoint) = RouteLatLng(originLat + p.y / METERS_PER_LAT, originLon + p.x / metersPerLon)

    /** Đi theo lộ trình nếu có; nếu không thì đi thẳng theo con đường xe đang chạy. */
    fun ahead(lat: Double, lon: Double, headingDeg: Float, route: List<RouteLatLng> = emptyList()): RoadAhead? {
        val car = toGround(lat, lon)
        val match = matchRoad(car, headingDeg)
        val path = routeAhead(car, route) ?: match?.let(::followRoad) ?: return null
        if (path.size < 2) return null
        return RoadAhead(path, match?.way, junctionsOn(path))
    }

    private fun routeAhead(car: GroundPoint, route: List<RouteLatLng>): List<GroundPoint>? {
        if (route.size < 2) return null
        val points = route.map { toGround(it.lat, it.lon) }
        val at = projectOnto(points, car)?.takeIf { it.offset <= MAX_ROUTE_OFFSET } ?: return null
        return trimToLength(listOf(at.point) + points.drop(at.segment + 1))
    }

    private class RoadMatch(val way: RoadWay, val segment: Int, val point: GroundPoint, val forward: Boolean)

    private fun matchRoad(car: GroundPoint, heading: Float): RoadMatch? {
        var best: RoadMatch? = null
        var bestCost = Float.MAX_VALUE
        for (way in ways) for (i in 0 until way.points.lastIndex) {
            val a = way.points[i]
            val b = way.points[i + 1]
            val p = nearestOnSegment(a, b, car)
            val offset = p.distanceTo(car)
            if (offset > MAX_MATCH_OFFSET) continue
            val turn = angleBetween(a.bearingTo(b), heading)
            val forward = way.oneWay || turn <= 90f
            val cost = offset + (if (forward) turn else 180f - turn) * 0.35f
            if (cost < bestCost) {
                bestCost = cost
                best = RoadMatch(way, i, p, forward)
            }
        }
        return best
    }

    private fun followRoad(start: RoadMatch): List<GroundPoint> {
        val path = mutableListOf(start.point)
        var way = start.way
        var step = if (start.forward) 1 else -1
        var index = if (start.forward) start.segment + 1 else start.segment
        var length = 0f
        while (length < LOOK_AHEAD_METERS && path.size < 400) {
            val next = way.points[index]
            length += path.last().distanceTo(next)
            if (next != path.last()) path.add(next)
            if (index + step in way.points.indices) {
                index += step
                continue
            }
            // Hết đoạn này thì nối sang đoạn thẳng hướng nhất tại cùng nút.
            if (path.size < 2) break
            val heading = path[path.size - 2].bearingTo(path.last())
            val exit = waysByNode[way.nodeIds[index]].orEmpty()
                .flatMap { (w, i) -> listOf(Triple(w, i, 1), Triple(w, i, -1)) }
                .filter { (w, i, dir) -> i + dir in w.points.indices && !(dir < 0 && w.oneWay) && !(w === way && dir == -step) }
                .map { it to angleBetween(it.first.points[it.second].bearingTo(it.first.points[it.second + it.third]), heading) }
                .filter { it.second < MAX_STRAIGHT_TURN }
                .minByOrNull { (exit, turn) -> turn - if (exit.first.name.isNotBlank() && exit.first.name == way.name) 25f else 0f }
                ?.first ?: break
            way = exit.first
            step = exit.third
            index = exit.second + step
        }
        return trimToLength(path)
    }

    private fun junctionsOn(path: List<GroundPoint>): List<JunctionAhead> = junctions.mapNotNull { junction ->
        val at = projectOnto(path, junction.center) ?: return@mapNotNull null
        val reach = if (junction.roundabout) 45f else 18f
        if (at.offset > reach || at.along < 6f) return@mapNotNull null
        JunctionAhead(junction, at.along.toInt(), path[at.segment].bearingTo(path[at.segment + 1]))
    }.sortedBy { it.distanceMeters }

    private fun findJunctions(signals: List<GroundPoint>): List<RoadJunction> {
        class Node(val id: Long, val point: GroundPoint, val links: List<Pair<RoadWay, Int>>)

        val nodes = waysByNode.mapNotNull { (id, links) ->
            val degree = links.sumOf { (way, i) -> (if (i > 0) 1 else 0) + (if (i < way.points.lastIndex) 1 else 0) }
            if (degree < 3) null else Node(id, links.first().let { it.first.points[it.second] }, links)
        }
        // Đường đôi có nhiều nút cho cùng một ngã tư, nên gộp các nút sát nhau hoặc cùng một vòng xuyến.
        val group = IntArray(nodes.size) { it }
        fun root(i: Int): Int {
            var r = i
            while (group[r] != r) r = group[r]
            return r
        }
        for (i in nodes.indices) for (j in i + 1 until nodes.size) {
            val gap = nodes[i].point.distanceTo(nodes[j].point)
            if (gap > 160f) continue
            val sameRoundabout = nodes[i].links.any { (w, _) -> w.roundabout && nodes[j].links.any { it.first === w } }
            if (gap <= MERGE_NODES_METERS || sameRoundabout) group[root(i)] = root(j)
        }
        return nodes.indices.groupBy(::root).values.mapNotNull { members ->
            val cluster = members.map { nodes[it] }
            val center = GroundPoint(cluster.map { it.point.x }.average().toFloat(), cluster.map { it.point.y }.average().toFloat())
            val radius = cluster.maxOf { it.point.distanceTo(center) } + 20f
            val raw = cluster.flatMap { node -> node.links.flatMap { (way, i) -> listOfNotNull(armFrom(way, i, 1, center, radius), armFrom(way, i, -1, center, radius)) } }
            val arms = mergeArms(raw)
            if (arms.size < 3) return@mapNotNull null
            RoadJunction(
                id = "j${cluster.minOf { it.id }}",
                center = center,
                arms = arms,
                roundabout = cluster.any { node -> node.links.any { it.first.roundabout } },
                hasTrafficLight = signals.any { it.distanceTo(center) <= radius + 15f }
            )
        }
    }

    private fun armFrom(way: RoadWay, index: Int, step: Int, center: GroundPoint, radius: Float): JunctionArm? {
        if (way.roundabout) return null
        var i = index + step
        while (i in way.points.indices) {
            val p = way.points[i]
            if (p.distanceTo(center) >= radius) return JunctionArm(center.bearingTo(p), way.roadClass, way.name)
            i += step
        }
        // Nhánh ngắn hơn bán kính gộp: vẫn tính nếu nó đi ra xa tâm một đoạn đáng kể.
        val end = way.points[if (step > 0) way.points.lastIndex else 0]
        val from = way.points[index]
        return if (end.distanceTo(center) > from.distanceTo(center) + 10f) JunctionArm(center.bearingTo(end), way.roadClass, way.name) else null
    }

    private fun mergeArms(raw: List<JunctionArm>): List<JunctionArm> {
        val merged = mutableListOf<JunctionArm>()
        raw.sortedByDescending { it.roadClass.rank }.forEach { arm ->
            if (merged.none { angleBetween(it.bearing, arm.bearing) < MERGE_ARMS_DEGREES }) merged.add(arm)
        }
        return merged
    }

    companion object {
        const val METERS_PER_LAT = 111_320.0
        const val LOOK_AHEAD_METERS = 420f
        private const val MAX_MATCH_OFFSET = 28f
        private const val MAX_ROUTE_OFFSET = 45f
        private const val MAX_STRAIGHT_TURN = 55f
        private const val MERGE_NODES_METERS = 26f
        private const val MERGE_ARMS_DEGREES = 32f

        private fun trimToLength(path: List<GroundPoint>): List<GroundPoint> {
            val out = mutableListOf<GroundPoint>()
            var length = 0f
            for (p in path) {
                if (out.isNotEmpty()) length += out.last().distanceTo(p)
                out.add(p)
                if (length > LOOK_AHEAD_METERS) break
            }
            return out
        }

        /** Đọc trả lời `out geom` của Overpass. Trả về `null` khi không có con đường nào. */
        fun parse(json: String, originLat: Double, originLon: Double): RoadMap? {
            val elements = JSONObject(json).optJSONArray("elements") ?: return null
            val frame = RoadMap(originLat, originLon, emptyList(), emptyList(), emptyList())
            val ways = mutableListOf<RoadWay>()
            val signals = mutableListOf<GroundPoint>()
            val buildings = mutableListOf<Building>()
            for (i in 0 until elements.length()) {
                val element = elements.optJSONObject(i) ?: continue
                val tags = element.optJSONObject("tags") ?: JSONObject()
                if (element.optString("type") == "node") {
                    if (tags.optString("highway") == "traffic_signals") signals.add(frame.toGround(element.getDouble("lat"), element.getDouble("lon")))
                    continue
                }
                val geometry = element.optJSONArray("geometry") ?: continue
                val points = (0 until geometry.length()).mapNotNull { geometry.optJSONObject(it) }
                    .map { frame.toGround(it.getDouble("lat"), it.getDouble("lon")) }
                if (points.size < 2) continue
                if (tags.has("building")) {
                    if (points.size >= 4) buildings.add(Building(points.dropLast(1), buildingHeight(tags)))
                    continue
                }
                val roadClass = RoadClass.of(tags.optString("highway")) ?: continue
                val nodes = element.optJSONArray("nodes") ?: continue
                if (nodes.length() != points.size) continue
                val roundabout = tags.optString("junction") in setOf("roundabout", "circular")
                val oneWay = roundabout || roadClass == RoadClass.MOTORWAY || tags.optString("oneway") in setOf("yes", "1", "true", "-1")
                val ids = (0 until nodes.length()).map { nodes.getLong(it) }
                val backwards = tags.optString("oneway") == "-1"
                val defaultLanes = if (tags.optString("highway").endsWith("_link")) 1 else roadClass.laneCount
                ways.add(
                    RoadWay(
                        roadClass = roadClass,
                        name = tags.optString("name:vi").ifBlank { tags.optString("name") }.ifBlank { tags.optString("ref") },
                        oneWay = oneWay,
                        roundabout = roundabout,
                        maxSpeedKmh = tags.optString("maxspeed").trim().toIntOrNull()?.takeIf { it in 5..130 },
                        lanes = tags.optString("lanes").toIntOrNull()?.coerceIn(1, 8) ?: if (oneWay) (defaultLanes + 1) / 2 else defaultLanes,
                        nodeIds = if (backwards) ids.reversed() else ids,
                        points = if (backwards) points.reversed() else points
                    )
                )
            }
            return if (ways.isEmpty()) null else RoadMap(originLat, originLon, ways, signals, buildings)
        }

        private fun buildingHeight(tags: JSONObject): Float =
            tags.optString("height").removeSuffix("m").trim().toFloatOrNull()
                ?: tags.optString("building:levels").toFloatOrNull()?.times(3.3f)
                ?: DEFAULT_BUILDING_METERS

        private const val DEFAULT_BUILDING_METERS = 8f
    }
}

internal fun normalizeDegrees(deg: Float): Float = ((deg % 360f) + 360f) % 360f

internal fun angleBetween(a: Float, b: Float): Float = abs(normalizeDegrees(a - b + 180f) - 180f)

internal fun nearestOnSegment(a: GroundPoint, b: GroundPoint, p: GroundPoint): GroundPoint {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len2 = dx * dx + dy * dy
    val t = if (len2 == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0f, 1f)
    return GroundPoint(a.x + dx * t, a.y + dy * t)
}

internal fun projectOnto(path: List<GroundPoint>, p: GroundPoint): PathProjection? {
    var best: PathProjection? = null
    var along = 0f
    for (i in 0 until path.lastIndex) {
        val q = nearestOnSegment(path[i], path[i + 1], p)
        val offset = q.distanceTo(p)
        if (best == null || offset < best.offset) best = PathProjection(i, q, offset, along + path[i].distanceTo(q))
        along += path[i].distanceTo(path[i + 1])
    }
    return best
}

/** Điểm cách đầu đường [meters] mét, lệch sang phải [right] mét. */
internal fun pointAlong(path: List<GroundPoint>, meters: Float, right: Float = 0f): GroundPoint? {
    var left = meters
    for (i in 0 until path.lastIndex) {
        val a = path[i]
        val b = path[i + 1]
        val length = a.distanceTo(b)
        if (length > 0f && left <= length) {
            val t = left / length
            val rad = Math.toRadians(a.bearingTo(b).toDouble() + 90.0)
            return GroundPoint(a.x + (b.x - a.x) * t + (sin(rad) * right).toFloat(), a.y + (b.y - a.y) * t + (cos(rad) * right).toFloat())
        }
        left -= length
    }
    return null
}
