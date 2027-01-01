package vn.auracam.s24

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.auracam.s24.pipeline.Harmonizer
import vn.auracam.s24.pipeline.SubjectStats
import vn.auracam.s24.scene.Lut
import vn.auracam.s24.scene.Pixels
import vn.auracam.s24.scene.Rgb
import vn.auracam.s24.scene.SceneAnalyzer
import vn.auracam.s24.scene.SceneLight
import vn.auracam.s24.scene.ScenePack
import vn.auracam.s24.vision.BodyParts
import vn.auracam.s24.vision.Face
import vn.auracam.s24.vision.FaceMapper
import vn.auracam.s24.vision.SubjectMask
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.hypot

class CoreTest {
    private fun image(w: Int, h: Int, f: (Float, Float) -> Triple<Int, Int, Int>): Pixels {
        val b = ByteBuffer.allocate(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) { val (r, g, bl) = f((x + .5f) / w, (y + .5f) / h); b.put(r.toByte()).put(g.toByte()).put(bl.toByte()).put(-1) }
        b.flip(); return Pixels(w, h, b)
    }

    private fun spot(cx: Float, cy: Float, c: Triple<Int, Int, Int>) = SceneAnalyzer.analyze(image(96, 128) { u, v -> if (hypot(u - cx, v - cy) < 0.07f) c else Triple(12, 16, 30) })

    @Test fun findsWhereTheLightComesFrom() {
        val left = spot(0.2f, 0.15f, Triple(220, 235, 255)); val right = spot(0.8f, 0.15f, Triple(255, 200, 120))
        assertTrue(left.x < -0.2f); assertTrue(right.x > 0.2f); assertTrue(left.y > 0.2f)
        assertEquals(0.2f, left.u, 0.04f); assertEquals(0.15f, left.v, 0.04f)
        assertTrue("nguồn lộ trong ảnh tối là sáng từ sau lưng", left.z < 0f)
        assertEquals(1f, left.x * left.x + left.y * left.y + left.z * left.z, 0.01f)
    }

    @Test fun warmLightReadsWarmerThanMoonlight() {
        val cold = spot(0.2f, 0.15f, Triple(190, 215, 255)); val warm = spot(0.8f, 0.15f, Triple(255, 190, 110))
        assertTrue("${warm.kelvin} phải thấp hơn ${cold.kelvin}", warm.kelvin < 5000 && cold.kelvin > 7000)
        assertEquals(6500f, SceneAnalyzer.kelvin(Rgb.WHITE).toFloat(), 150f)
    }

    @Test fun plainImagesDoNotBreakTheAnalyzer() {
        for (c in listOf(0, 128, 255)) { val l = SceneAnalyzer.analyze(image(96, 128) { _, _ -> Triple(c, c, c) }); listOf(l.x, l.y, l.z, l.key, l.contrast, l.color.r, l.ambient.b, l.shadow.g).forEach { assertTrue(it.isFinite()) } }
    }

    private fun parts(w: Int, h: Int, f: (Float, Float) -> Boolean) = BodyParts(w, h, FloatArray(w * h), FloatArray(w * h), FloatArray(w * h) { if (f((it % w + .5f) / w, (it / w + .5f) / h)) 1f else 0f }, FloatArray(w * h), FloatArray(w * h))
    private val night = SceneLight(-.5f, .7f, -.3f, .2f, .1f, Rgb(.78f, 1f, 1.42f), Rgb(.34f, .5f, .86f), Rgb(0f, 0f, .01f), .035f, 1.05f, .03f, 9500)

    @Test fun personTakesTheColourAndBrightnessOfTheScene() {
        val p = parts(64, 64) { u, v -> hypot(u - .5f, v - .5f) < .25f }
        val s = SubjectStats.measure(image(64, 64) { u, v -> if (hypot(u - .5f, v - .5f) < .25f) Triple(215, 165, 140) else Triple(200, 200, 200) }, p)
        assertTrue(s.found); val m = Harmonizer.match(s, night, 1f); val after = Rgb(s.skin.r * m.gain.r, s.skin.g * m.gain.g, s.skin.b * m.gain.b)
        assertTrue("tối đi theo cảnh đêm", after.luma < s.skinLuma * 0.6f); assertTrue("vẫn nhìn rõ mặt", after.luma > 0.06f)
        assertTrue("ngả về màu trăng", Harmonizer.hueGap(after, night.color) < Harmonizer.hueGap(s.skin, night.color))
        val none = Harmonizer.match(s, night, 0f); for (g in listOf(none.gain.r, none.gain.g, none.gain.b, none.gamma, none.sat)) assertEquals(1f, g, 0.001f)
    }

    @Test fun noPersonIsReported() { assertFalse(SubjectStats.measure(image(64, 64) { _, _ -> Triple(90, 90, 90) }, parts(64, 64) { _, _ -> false }).found); assertNull(parts(64, 64) { _, _ -> false }.bounds()) }

    @Test fun boundsAndHeadCropStayInsideTheImage() {
        val b = parts(100, 100) { u, v -> u in .3f..<.6f && v in .2f..<1f }.bounds()!!
        assertEquals(.3f, b[0], .011f); assertEquals(.2f, b[1], .011f); assertEquals(.6f, b[2], .011f); assertEquals(1f, b[3], .011f)
        val f = Face(FloatArray(FaceMapper.POINTS * 3) { if (it % 3 == 0) .02f + .1f * (it % 7) / 6 else .05f + .1f * (it % 5) / 4 })
        SubjectMask.headBox(f, .75f).let { assertTrue(it[0] >= 0f && it[1] >= 0f && it[2] <= 1f && it[3] <= 1f && it[2] > it[0]) }
    }

    @Test fun headCropReplacesTheCentreAndKeepsTheRest() {
        val r = SubjectMask.refine(parts(32, 32) { _, _ -> false }, parts(32, 32) { _, _ -> true }, floatArrayOf(.25f, .25f, .75f, .75f), 64, 64)
        assertEquals(1f, r.person(32 * 64 + 32), .001f); assertEquals(0f, r.person(0), .001f)
        assertTrue("mép phải hòa dần", r.person(32 * 64 + 18) in .05f.. .95f)
    }

    @Test fun boxBlurKeepsFlatAreasAndSpreadsEdges() {
        assertTrue(SubjectMask.box(FloatArray(400) { .5f }, 20, 20, 3).all { kotlin.math.abs(it - .5f) < 1e-4f })
        val e = SubjectMask.box(FloatArray(400) { if (it % 20 < 10) 0f else 1f }, 20, 20, 2); assertEquals(.4f, e[205 + 4], .01f); assertEquals(0f, e[200], .001f)
    }

    @Test fun faceNormalsPointOutwardsOnARoundFace() {
        // Khuôn mặt giả hình cầu, dựng từ chính lưới tam giác của app.
        val tri = FaceMapper.parseTriangles(File("app/src/main/assets/models/face_mesh.txt").readText()); assertEquals(852 * 3, tri.size); assertTrue(tri.all { it in 0 until FaceMapper.POINTS })
        val p = FloatArray(FaceMapper.POINTS * 3); val k = 21
        for (i in 0 until FaceMapper.POINTS) { val g = minOf(i, k * k - 1); val x = (g % k - 10) / 50f; val y = (g / k - 10) / 50f; p[i * 3] = .5f + x; p[i * 3 + 1] = .5f + y; p[i * 3 + 2] = -kotlin.math.sqrt(.3f * .3f - x * x - y * y) }
        val grid = (0 until k - 1).flatMap { y -> (0 until k - 1).flatMap { x -> val a = y * k + x; listOf(a, a + 1, a + k, a + 1, a + k + 1, a + k) } }.toIntArray(); val m = FaceMapper(grid).map(listOf(Face(p)), 1f)!!
        fun at(u: Float, v: Float, c: Int): Float { val s = vn.auracam.s24.vision.FaceMap.SIZE; val i = ((v - m.box[1]) / m.box[3] * s).toInt() * s + ((u - m.box[0]) / m.box[2] * s).toInt(); return (m.normals.get(i * 4 + c).toInt() and 255) / 127.5f - 1f }
        assertTrue(at(.62f, .5f, 0) > .2f); assertTrue(at(.38f, .5f, 0) < -.2f); assertTrue(at(.5f, .62f, 1) > .2f); assertTrue(at(.5f, .5f, 2) > .8f)
        assertNull(FaceMapper(tri).map(emptyList(), 1f))
    }

    @Test fun readsCubeFilesAndRejectsBrokenOnes() {
        val body = StringBuilder("TITLE \"x\"\n# ghi chú\nLUT_3D_SIZE 2\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n"); for (b in 0..1) for (g in 0..1) for (r in 0..1) body.append("$r.0 $g.0 $b.0\n")
        val l = Lut.parseCube(body.toString().reader().buffered()); assertEquals(2, l.n); assertEquals(listOf(1f, 0f, 0f), l.rgb.slice(3..5)); assertEquals(32, l.bytes().remaining())
        for (bad in listOf("", "LUT_3D_SIZE 2\n0 0 0\n", "LUT_1D_SIZE 4\n", "LUT_3D_SIZE 999\n", "0 0 0\n")) assertThrows(bad, IllegalArgumentException::class.java) { Lut.parseCube(bad.reader().buffered()) }
    }

    @Test fun builtInColoursStayCloseToTheOriginal() {
        for (name in Lut.BUILTIN.keys) { val l = Lut.builtin(name); val n = l.n; assertTrue(l.rgb.all { it in 0f..1f }); for (i in 0 until n) { val k = (i * n * n + i * n + i) * 3; for (c in 0..2) assertEquals(name, i / (n - 1f), l.rgb[k + c], .12f) } }
    }

    @Test fun builtInPacksAreCompleteAndSurviveExport() {
        for (d in File("app/src/main/assets/scenes").listFiles()!!) {
            val p = ScenePack.fromJson(JSONObject(File(d, "pack.json").readText()), d.name, true)
            assertTrue(d.name, File(d, p.background).exists()); assertTrue(p.lut in Lut.BUILTIN); assertNotNull(p.light)
            assertEquals(p.copy(builtin = false), ScenePack.fromJson(JSONObject(p.toJson().toString()), d.name))
        }
    }

    @Test fun packsCannotReachOutsideTheirFolder() {
        for (bad in listOf("../x.jpg", "/etc/passwd", "a/b.jpg", "..", "")) assertThrows(bad, IllegalArgumentException::class.java) { ScenePack.fromJson(JSONObject().put("background", bad), "x") }
        assertThrows(IllegalArgumentException::class.java) { ScenePack.fromJson(JSONObject().put("background", "a.jpg").put("lut", "../y.cube"), "x") }
    }
}
