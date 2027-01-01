package vn.auracam.s24.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import vn.auracam.s24.camera.CameraEngine
import vn.auracam.s24.ml.SegmentationProcessor
import vn.auracam.s24.pipeline.Look
import vn.auracam.s24.render.Heat
import vn.auracam.s24.render.PhotoProcessor
import vn.auracam.s24.render.PhotoResult
import vn.auracam.s24.render.PreviewRenderer
import vn.auracam.s24.render.PreviewStatus
import vn.auracam.s24.scene.Fx
import vn.auracam.s24.scene.ScenePack
import vn.auracam.s24.storage.PackRepository
import vn.auracam.s24.storage.PhotoStore
import vn.auracam.s24.update.Updater
import java.io.File
import java.io.IOException

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("look", 0)
    private val store = PhotoStore(app); val packs = PackRepository(app)
    private val vision = SegmentationProcessor(app)
    private val photos = PhotoProcessor(app, packs, store, vision)
    private var tripped = false
    val renderer = PreviewRenderer(app, vision, { status = it }, { if (!tripped) { tripped = true; viewModelScope.launch { say("Lỗi xử lý hình: ${it.message ?: it.javaClass.simpleName}") } } })
    val camera = CameraEngine(app, store, renderer::provide)
    val updater = Updater.of(app)

    var scenes by mutableStateOf(packs.all()); private set
    var look by mutableStateOf(load()); private set
    var split by mutableFloatStateOf(0f); private set
    var status by mutableStateOf(PreviewStatus(0, false)); private set
    var heat by mutableStateOf(Heat.COOL); private set
    /** Số ảnh đang xử lý. */
    var working by mutableStateOf(0); private set
    var shooting by mutableStateOf(false); private set
    var last by mutableStateOf<PhotoResult?>(null); private set
    var message by mutableStateOf<String?>(null)
    var keepOriginal by mutableStateOf(prefs.getBoolean("keepOriginal", true)); private set

    val scene: ScenePack? get() = scenes.find { it.id == look.sceneId }

    private val power = app.getSystemService(PowerManager::class.java)
    private val thermal = PowerManager.OnThermalStatusChangedListener { s ->
        heat = when { s >= PowerManager.THERMAL_STATUS_SEVERE -> Heat.HOT; s >= PowerManager.THERMAL_STATUS_MODERATE -> Heat.WARM; else -> Heat.COOL }; renderer.setHeat(heat)
    }

    init {
        File(app.cacheDir, SHOTS).deleteRecursively() // ảnh tạm của lần trước, nếu app bị tắt ngang
        power.addThermalStatusListener(ContextCompat.getMainExecutor(app), thermal)
        renderer.setLook(look); showScene(); updater.check(quiet = true)
    }

    fun say(m: String) { message = m }

    fun start(o: LifecycleOwner) { viewModelScope.launch { try { camera.start(o) } catch (e: Exception) { Log.e(TAG, "Không mở được máy ảnh", e); say("Không mở được máy ảnh. Bạn tắt ứng dụng khác đang dùng máy ảnh rồi mở lại.") } } }

    fun change(l: Look) { val lutChanged = l.lut != look.lut; look = l; renderer.setLook(l); if (lutChanged) showLut(); save(l) }

    /** Chọn cảnh thì lấy luôn hiệu ứng và màu đi kèm; người dùng chỉnh tiếp được. */
    fun pick(p: ScenePack?) {
        change(if (p == null) look.copy(sceneId = Look.NO_SCENE, fx = emptyMap(), lut = "none") else look.copy(sceneId = p.id, fx = p.fx, lut = p.lut, lutAmount = p.lutAmount, blur = p.blur)); showScene()
    }

    private fun showScene() {
        val p = scene
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (p == null) { renderer.setScene(null, null); return@launch }
                val b = packs.image(p, if (p.video) 512 else 1920); val light = packs.light(p, b)
                if (look.sceneId != p.id) return@launch // đã chọn cảnh khác trong lúc nạp
                if (p.video) renderer.setVideoScene(packs.file(p), light) else renderer.setScene(b, light)
            } catch (e: Exception) { Log.w(TAG, "Không nạp được cảnh", e); withContext(Dispatchers.Main) { say("Không mở được cảnh “${p?.name}”.") } }
        }
        showLut()
    }

    private fun showLut() {
        val p = scene; val name = look.lut
        viewModelScope.launch(Dispatchers.IO) { runCatching { renderer.setLut(packs.lut(p, name)) }.onFailure { withContext(Dispatchers.Main) { say("Không đọc được bảng màu.") } } }
    }

    fun compare(v: Float) { split = v; renderer.setSplit(v) }
    fun rememberOriginal(on: Boolean) { keepOriginal = on; prefs.edit().putBoolean("keepOriginal", on).apply() }

    fun shoot() {
        if (shooting || !camera.state.value.ready) return
        if (working >= 3) { say("Đang ghép ảnh trước, bạn đợi một chút."); return }
        shooting = true; val l = look; val p = scene; val keep = keepOriginal
        viewModelScope.launch {
            val name = store.stamp(); val f = temp(name); val ms = withContext(Dispatchers.Default) { if (p?.video == true) renderer.videoPosition() else 0 }
            try { camera.shoot(f, name) } catch (e: Exception) { Log.w(TAG, "Chụp lỗi", e); f.delete(); say("Chưa chụp được, bạn thử lại."); return@launch } finally { shooting = false }
            finish(f, l, p, ms, keep, name)
        }
    }

    /** Ghép một ảnh có sẵn trong máy bằng đúng thiết lập đang chọn. */
    fun useExisting(uri: Uri) {
        val l = look; val p = scene
        viewModelScope.launch {
            val name = store.stamp(); val f = temp(name)
            try { withContext(Dispatchers.IO) { (getApplication<Application>().contentResolver.openInputStream(uri) ?: throw IOException()).use { i -> f.outputStream().use { i.copyTo(it) } } } }
            catch (e: Exception) { f.delete(); say("Không mở được ảnh này."); return@launch }
            finish(f, l, p, 0, false, name)
        }
    }

    private suspend fun finish(f: File, l: Look, p: ScenePack?, ms: Long, keep: Boolean, name: String) {
        working++
        try {
            val r = withContext(Dispatchers.IO) { photos.process(f, l, p, ms, keep, name) }; last = r
            Log.i(TAG, "Ghép ${r.w}×${r.h} trong ${r.ms} ms")
            if (!r.personFound && p != null) say("Không thấy người trong ảnh nên giữ nguyên nền.")
        } catch (e: Throwable) {
            Log.e(TAG, "Ghép lỗi", e)
            // Dù ghép hỏng cũng không để mất ảnh vừa chụp.
            val saved = runCatching { withContext(Dispatchers.IO) { store.saveOriginal(f, name + "_goc") } }.isSuccess
            say(if (saved) "Ghép ảnh bị lỗi, ảnh gốc vẫn được lưu." else "Ghép ảnh bị lỗi và không lưu được. Máy còn chỗ trống không?")
        } finally { working--; f.delete() }
    }

    private fun temp(name: String) = File(File(getApplication<Application>().cacheDir, SHOTS).apply { mkdirs() }, "$name.jpg")

    fun addPack(uri: Uri) {
        viewModelScope.launch {
            try { val p = withContext(Dispatchers.IO) { packs.import(uri) }; scenes = packs.all(); pick(p); say("Đã thêm cảnh “${p.name}”.") }
            catch (e: Exception) { Log.w(TAG, "Không thêm được gói", e); say(e.message?.takeIf { e is IllegalArgumentException || e is IOException } ?: "Không đọc được tệp này.") }
        }
    }

    fun exportPack(p: ScenePack, to: Uri) { viewModelScope.launch { say(runCatching { withContext(Dispatchers.IO) { packs.export(p, to) } }.fold({ "Đã lưu gói “${p.name}”." }, { "Chưa lưu được gói." })) } }
    fun deletePack(p: ScenePack) { if (look.sceneId == p.id) pick(null); packs.delete(p); scenes = packs.all() }
    suspend fun thumbnail(p: ScenePack): Bitmap? = withContext(Dispatchers.IO) { runCatching { packs.image(p, 320) }.getOrNull() }

    private fun save(l: Look) {
        val o = JSONObject().put("scene", l.sceneId).put("lut", l.lut).put("fx", JSONObject().also { j -> l.fx.forEach { (k, v) -> j.put(k.key, v.toDouble()) } })
        SLIDERS.forEach { (k, get) -> o.put(k, get(l).toDouble()) }; prefs.edit().putString("look", o.toString()).apply()
    }

    private fun load(): Look {
        val first = packs.all().first { it.id == "moonlit_lake" }.let { Look(it.id, fx = it.fx, lut = it.lut, lutAmount = it.lutAmount, blur = it.blur) }
        return runCatching {
            val o = JSONObject(prefs.getString("look", null) ?: return first); val id = o.getString("scene")
            if (id != Look.NO_SCENE && scenes.none { it.id == id }) return first
            fun n(k: String, d: Float) = o.optDouble(k, d.toDouble()).toFloat().coerceIn(0f, 1f)
            val d = Look(); val fx = o.getJSONObject("fx")
            Look(id, n("realism", d.realism), n("rim", d.rim), n("blur", d.blur), n("smooth", d.smooth), n("eyes", d.eyes), n("tone", d.tone), n("jaw", d.jaw), n("sculpt", d.sculpt),
                Fx.entries.filter { fx.has(it.key) }.associateWith { fx.getDouble(it.key).toFloat() }, o.getString("lut"), n("lutAmount", d.lutAmount), n("grain", d.grain))
        }.getOrDefault(first)
    }

    override fun onCleared() { power.removeThermalStatusListener(thermal); photos.release(); vision.release(); renderer.release() }

    private companion object {
        const val TAG = "CameraViewModel"; const val SHOTS = "shots"
        val SLIDERS: List<Pair<String, (Look) -> Float>> = listOf("realism" to Look::realism, "rim" to Look::rim, "blur" to Look::blur, "smooth" to Look::smooth, "eyes" to Look::eyes, "tone" to Look::tone, "jaw" to Look::jaw, "sculpt" to Look::sculpt, "lutAmount" to Look::lutAmount, "grain" to Look::grain)
    }
}
