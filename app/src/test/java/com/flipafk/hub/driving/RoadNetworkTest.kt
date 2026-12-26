package com.flipafk.hub.driving

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dữ liệu dựng theo định dạng `out geom` của Overpass; 0.001 độ là khoảng 111 m. */
class RoadNetworkTest {

    private fun way(tags: String, vararg nodes: Triple<Int, Double, Double>) =
        """{"type":"way","tags":{$tags},"nodes":[${nodes.joinToString { "${it.first}" }}],"geometry":[${nodes.joinToString { """{"lat":${it.second},"lon":${it.third}}""" }}]}"""

    private fun map(vararg elements: String) = RoadMap.parse("""{"elements":[${elements.joinToString()}]}""", 10.0, 106.0)!!

    private val south = Triple(1, 9.999, 106.0)
    private val center = Triple(2, 10.001, 106.0)
    private val north = Triple(3, 10.003, 106.0)
    private val main = way(""""highway":"primary","name":"Đường Chính","maxspeed":"50"""", south, center, north)
    private val signal = """{"type":"node","lat":10.0009,"lon":106.0,"tags":{"highway":"traffic_signals"}}"""
    private fun cross(kind: String) = way(""""highway":"$kind","name":"Đường Cắt"""", Triple(4, 10.001, 105.998), center, Triple(5, 10.001, 106.002))

    @Test
    fun crossroadWithLightIsAheadAtTheRightDistance() {
        val ahead = map(main, cross("secondary"), signal).ahead(10.0, 106.00003, 2f)!!
        assertEquals("Đường Chính", ahead.way?.name)
        assertEquals(50, ahead.way?.maxSpeedKmh)
        val next = ahead.junctions.single()
        assertEquals("Ngã tư", next.junction.label)
        assertTrue(next.junction.hasTrafficLight)
        assertEquals("Đường Cắt", next.crossRoadName)
        assertTrue(next.distanceMeters in 109..113)
    }

    @Test
    fun junctionBehindTheCarIsNotReported() {
        assertTrue(map(main, cross("secondary")).ahead(10.002, 106.0, 0f)!!.junctions.isEmpty())
        assertEquals(1, map(main, cross("secondary")).ahead(10.002, 106.0, 180f)!!.junctions.size)
    }

    @Test
    fun sideRoadMakesATJunctionAndSmallAlleyIsNotAnnounced() {
        val side = way(""""highway":"residential"""", center, Triple(5, 10.001, 106.002))
        val next = map(main, side).ahead(10.0, 106.0, 0f)!!.junctions.single()
        assertEquals("Ngã ba", next.junction.label)
        assertFalse(next.isImportant)
    }

    @Test
    fun dualCarriagewayCrossingIsOneJunction() {
        val other = way(""""highway":"primary","oneway":"yes"""", Triple(11, 9.999, 106.0001), Triple(12, 10.001, 106.0001), Triple(13, 10.003, 106.0001))
        val crossing = way(""""highway":"tertiary"""", Triple(4, 10.001, 105.998), center, Triple(12, 10.001, 106.0001), Triple(5, 10.001, 106.002))
        val junction = map(main, other, crossing).junctions.single()
        assertEquals("Ngã tư", junction.label)
    }

    @Test
    fun alleyDoesNotTurnAThreeWayJunctionIntoAFourWayOne() {
        val side = way(""""highway":"secondary"""", center, Triple(5, 10.001, 106.002))
        val alley = way(""""highway":"service"""", center, Triple(4, 10.001, 105.998))
        val next = map(main, side, alley).ahead(10.0, 106.0, 0f)!!.junctions.single()
        assertEquals("Ngã ba", next.junction.label)
        assertEquals(listOf(0f, 90f), next.exits)
    }

    @Test
    fun leavingAnAlleyForAMainRoadIsAnnouncedEvenWhenTheRouteTurnsThere() {
        val alley = way(""""highway":"service"""", center, Triple(4, 10.001, 105.998))
        val route = listOf(RouteLatLng(10.001, 105.999), RouteLatLng(10.001, 106.0), RouteLatLng(10.003, 106.0))
        val next = map(main, alley).ahead(10.001, 105.999, 90f, route)!!.junctions.single()
        assertTrue(next.isImportant)
        assertEquals(listOf(-90f, 90f), next.exits)
        assertFalse(map(main, alley).ahead(10.0, 106.0, 0f)!!.junctions.single().isImportant)
    }

    @Test
    fun roundedCornerStaysCloseToTheRealRoad() {
        val corner = listOf(GroundPoint(0f, 0f), GroundPoint(0f, 50f), GroundPoint(50f, 50f))
        val smooth = roundCorners(corner, 6f)
        assertEquals(corner.first(), smooth.first())
        assertEquals(corner.last(), smooth.last())
        assertTrue(smooth.all { projectOnto(corner, it)!!.offset < 2f })
        assertTrue((1 until smooth.lastIndex).all { angleBetween(smooth[it - 1].bearingTo(smooth[it]), smooth[it].bearingTo(smooth[it + 1])) < 30f })
    }

    @Test
    fun followsTheRouteThroughATurn() {
        val route = listOf(RouteLatLng(10.0, 106.0), RouteLatLng(10.001, 106.0), RouteLatLng(10.001, 106.002))
        val path = map(main, cross("secondary")).ahead(10.0, 106.0, 0f, route)!!.path
        assertEquals(90f, path[path.size - 2].bearingTo(path.last()), 1f)
    }

    @Test
    fun farFromAnyRoadThereIsNothingAhead() = assertNull(map(main).ahead(10.0, 106.01, 0f))

    @Test
    fun lightsOfOneJunctionBecomeOneAlertAndLightsOnOtherRoadsAreDropped() {
        val roads = map(main, cross("secondary"), signal)
        fun light(id: String, lat: Double, lon: Double) = TrafficHazardPoint(id, TrafficHazardType.TRAFFIC_LIGHT, "đèn", lat, lon, distanceMeters = 100)
        val merged = VietnamTrafficRadarEngine.mergeWithJunctions(
            listOf(light("a", 10.0009, 106.0), light("b", 10.001, 106.0001), light("elsewhere", 10.0015, 106.001)),
            roads.ahead(10.0, 106.0, 0f)!!, roads
        )
        val only = merged.single()
        assertEquals(TrafficHazardType.TRAFFIC_LIGHT, only.type)
        assertEquals("Phía trước 100 mét là ngã tư có đèn tín hiệu.", VietnamTrafficRadarEngine.buildProximityVoicePrompt(only))
    }

    @Test
    fun petrolimexBoardUsesVietnamDateAndFlagsOldPrices() {
        val json = """{"Objects":[
            {"Title":"DO 0,05S-II","Zone1Price":22350,"Zone2Price":22790,"LastModified":"2026-12-24T08:00:00Z","OrderIndex":2},
            {"Title":"Xăng E10 RON 95-III","Zone1Price":"18.630","Zone2Price":19000,"LastModified":"2026-12-24T18:30:00Z","OrderIndex":1}]}"""
        val board = FuelPrices.parsePetrolimex(json)!!
        assertEquals("2026-12-25", board.priceDate.toString())
        assertEquals(18630, board.prices.first().zone1)
        assertEquals("DO 0,05S-II", board.mainFor(com.flipafk.hub.model.DrivingVehicleType.TRUCK)?.name)
        val day = 86_400_000L
        val checked = java.time.Instant.parse("2026-12-25T03:00:00Z").toEpochMilli()
        assertFalse(board.copy(checkedAtMs = checked).isOld(checked + day))
        assertTrue(board.copy(checkedAtMs = checked).isOld(checked + 3 * day))
        assertTrue(board.copy(checkedAtMs = checked + 10 * day).isOld(checked + 10 * day))
        assertEquals(board, FuelPrices.decode(FuelPrices.encode(board)))
    }

    @Test
    fun boardWithoutADateIsRejected() {
        assertNull(FuelPrices.parsePetrolimex("""{"Objects":[{"Title":"Xăng","Zone1Price":18000}]}"""))
        assertNotNull(FuelPrices.parseVietFuel("""{"success":true,"data":{"priceDate":"2026-12-24","prices":[{"name":"Xăng E5 RON 92-II","region1":17900,"region2":18250}]}}"""))
    }

    @Test
    fun fuelPriceVoiceCommand() {
        assertEquals(DrivingVoiceCommand.ReadFuelPrice, DrivingVoiceCommand.parse("giá xăng hôm nay"))
        assertEquals(DrivingVoiceCommand.GoNearby(DrivingNearbyPlace.FUEL), DrivingVoiceCommand.parse("tìm trạm xăng gần nhất"))
    }
}
