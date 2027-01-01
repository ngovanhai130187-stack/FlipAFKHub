import org.json.JSONObject
import org.lwjgl.egl.EGL
import org.lwjgl.egl.EGL15.*
import org.lwjgl.opengles.GLES
import org.lwjgl.system.MemoryStack
import vn.auracam.s24.gl.Gl
import vn.auracam.s24.gl.Tex
import vn.auracam.s24.pipeline.*
import vn.auracam.s24.scene.*
import vn.auracam.s24.vision.*
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/** host <thư mục người> <ảnh ra.png> <cảnh> [chất lượng] [khóa=giá trị...]. Thư mục người do tools/segment.py tạo. */
fun main(a: Array<String>) {
    egl()
    val gl = Gl { File("app/src/main/assets/shaders/$it").readText() }
    val dir = File(a[0]); val kv = a.drop(3).filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    val srcImg = ImageIO.read(File(dir, "photo.png")); val src = upload(gl, srcImg)
    val q = Quality.valueOf(kv["q"] ?: "PHOTO"); val pipe = CompositePipeline(gl, q)
    val whole = parts(File(dir, "parts.bin")); val crop = File(dir, "crop.bin").takeIf { it.exists() && q == Quality.PHOTO }
    val p = if (crop != null) SubjectMask.refine(whole, parts(crop), File(dir, "crop.txt").readText().trim().split(' ').map(String::toFloat).toFloatArray(), 768, 1024) else whole
    val faces = File(dir, "face.txt").takeIf { it.exists() }?.readText()?.trim()?.lines()?.filter { it.isNotBlank() }?.map { l -> Face(l.split(' ').map(String::toFloat).toFloatArray()) }.orEmpty()
    val map = FaceMapper(FaceMapper.parseTriangles(File("app/src/main/assets/models/face_mesh.txt").readText())).map(faces, srcImg.width.toFloat() / srcImg.height)
    val small = pipe.readSmall(src, "stats", 256, 256); val st = SubjectStats.measure(small, p)
    pipe.setSubject(Subject(SubjectMask.images(p), map, st, p.bounds()))
    fun f(k: String, d: Float) = kv[k]?.toFloat() ?: d
    for (id in a[2].split(",")) {
        var look = Look(sceneId = id).withBeauty(f("beauty", 0.4f)).copy(realism = f("realism", 0.75f), rim = f("rim", 0.55f))
        if (id != "none") {
            val sd = File("app/src/main/assets/scenes/$id"); val pack = ScenePack.fromJson(JSONObject(File(sd, "pack.json").readText()), id)
            val bgImg = ImageIO.read(File(kv["bgdir"] ?: sd.path, kv["bgdir"]?.let { "$id.png" } ?: "bg.png"))
            val t = upload(gl, bgImg); val auto = SceneAnalyzer.analyze(Pixels(96, 128, bytes(scale(bgImg, 96, 128))))
            val l = if (kv["auto"] == "1") auto else pack.light ?: auto; println("$id đo tự động: $auto")
            pipe.setScene(t, l); pipe.setLut(Lut.builtin(pack.lut)); look = look.copy(fx = pack.fx, lut = pack.lut, lutAmount = pack.lutAmount, blur = pack.blur)
            println("$id $st ${Harmonizer.match(st, l, look.realism)}")
        } else pipe.setScene(null, null)
        val out = gl.fbo(src.w, src.h); val t0 = System.nanoTime()
        pipe.render(src, look, f("t", 7f), f("split", 0f), out, 0, 0, out.w, out.h, 8)
        val b = ByteBuffer.allocateDirect(out.w * out.h * 4).order(ByteOrder.nativeOrder()); gl.read(out, b); println("$id ${(System.nanoTime() - t0) / 1000000} ms")
        val im = BufferedImage(out.w, out.h, BufferedImage.TYPE_INT_RGB)
        for (i in 0 until out.w * out.h) im.setRGB(i % out.w, i / out.w, ((b.get(i * 4).toInt() and 255) shl 16) or ((b.get(i * 4 + 1).toInt() and 255) shl 8) or (b.get(i * 4 + 2).toInt() and 255))
        ImageIO.write(im, "png", File(a[1].replace("%", id))); out.release()
    }
}

fun parts(f: File): BodyParts {
    val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN); val w = b.int; val h = b.int
    val p = List(5) { FloatArray(w * h) { b.float } }; return BodyParts(w, h, p[0], p[1], p[2], p[3], p[4])
}

fun scale(i: BufferedImage, w: Int, h: Int) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().drawImage(i.getScaledInstance(w, h, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null) }
fun bytes(i: BufferedImage): ByteBuffer {
    val b = ByteBuffer.allocateDirect(i.width * i.height * 4).order(ByteOrder.nativeOrder())
    for (y in 0 until i.height) for (x in 0 until i.width) { val c = i.getRGB(x, y); b.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put(-1) }
    b.flip(); return b
}
fun upload(gl: Gl, i: BufferedImage): Tex = gl.texture(i.width, i.height, pixels = bytes(i), mip = true)

fun egl() = MemoryStack.stackPush().use { s ->
    val d = eglGetDisplay(0L); val v = s.mallocInt(1); check(eglInitialize(d, v, s.mallocInt(1)))
    EGL.createDisplayCapabilities(d, 1, 5); eglBindAPI(EGL_OPENGL_ES_API); val c = s.mallocPointer(1)
    check(eglChooseConfig(d, s.ints(EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_NONE), c, v))
    val x = eglCreateContext(d, c[0], 0L, s.ints(EGL_CONTEXT_MAJOR_VERSION, 3, EGL_NONE)); val p = eglCreatePbufferSurface(d, c[0], s.ints(EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE))
    check(eglMakeCurrent(d, p, p, x)); GLES.createCapabilities(); Unit
}
