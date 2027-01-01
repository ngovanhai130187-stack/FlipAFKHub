package vn.auracam.s24.camera

import android.content.Context
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import vn.auracam.s24.storage.PhotoStore
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** Kiểu chụp. Kiểu nào máy không có thì không hiện ra. */
enum class ShotMode(val label: String) { STANDARD("Thường"), HDR("HDR"), NIGHT("Đêm"), RAW("RAW") }

data class CameraState(
    val front: Boolean = false,
    val mode: ShotMode = ShotMode.STANDARD,
    val modes: List<ShotMode> = listOf(ShotMode.STANDARD),
    /** Các mức zoom ứng với từng ống kính thật của máy. */
    val lenses: List<Float> = listOf(1f),
    val zoom: Float = 1f,
    val locked: Boolean = false,
    val exposure: Int = 0, val exposureRange: IntRange = 0..0, val exposureStep: Float = 0f,
    val flash: Boolean = false, val hasFlash: Boolean = false,
    /** Lấy từ bộ mở rộng của hãng (Samsung) chứ không phải đường chụp chuẩn. */
    val vendor: Boolean = false,
    val fast: Boolean = false, val canFast: Boolean = false,
    val ready: Boolean = false,
)

/**
 * Điều khiển máy ảnh bằng CameraX. HDR và chụp đêm đi qua CameraX Extensions, là cách Samsung mở bộ xử lý ảnh
 * của mình cho ứng dụng ngoài; máy không có thì dùng Ultra HDR hoặc đường chụp chuẩn.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraEngine(private val context: Context, private val store: PhotoStore, private val surface: (SurfaceRequest) -> Unit) {
    private val main = ContextCompat.getMainExecutor(context)
    private var provider: ProcessCameraProvider? = null; private var extensions: ExtensionsManager? = null
    private var owner: LifecycleOwner? = null; private var camera: Camera? = null; private var capture: ImageCapture? = null
    /** Máy không cho zoom dưới 1x trên camera chính thì mức 0,6x dùng hẳn camera góc rộng riêng. */
    private var wide: CameraInfo? = null; private var onWide = false

    private val _state = MutableStateFlow(CameraState())
    val state: StateFlow<CameraState> = _state

    suspend fun start(o: LifecycleOwner) {
        owner = o
        if (provider == null) {
            val p = ProcessCameraProvider.getInstance(context).await(); provider = p
            // Thiếu bộ mở rộng thì vẫn chụp thường được.
            extensions = runCatching { ExtensionsManager.getInstanceAsync(context, p).await() }.onFailure { Log.w(TAG, "Không có CameraX Extensions", it) }.getOrNull()
        }
        bind()
    }

    private fun base() = if (_state.value.front) CameraSelector.DEFAULT_FRONT_CAMERA else if (onWide) wide!!.cameraSelector else CameraSelector.DEFAULT_BACK_CAMERA

    private fun bind() {
        if (_state.value.locked) setLock(false) // khóa còn treo sẽ theo sang phiên máy ảnh mới
        val p = provider ?: return; val o = owner ?: return; var s = _state.value
        if (s.front && !p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) s = s.copy(front = false).also { _state.value = it }
        val selector = base(); val info = p.getCameraInfo(selector); val formats = ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats
        fun vendor(m: Int) = runCatching { extensions?.isExtensionAvailable(selector, m) == true }.getOrDefault(false)
        val modes = ShotMode.entries.filter {
            when (it) {
                ShotMode.STANDARD -> true
                ShotMode.HDR -> vendor(ExtensionMode.HDR) || ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR in formats
                ShotMode.NIGHT -> vendor(ExtensionMode.NIGHT)
                ShotMode.RAW -> ImageCapture.OUTPUT_FORMAT_RAW_JPEG in formats
            }
        }
        val mode = s.mode.takeIf { it in modes } ?: ShotMode.STANDARD
        val extension = when (mode) { ShotMode.HDR -> ExtensionMode.HDR; ShotMode.NIGHT -> ExtensionMode.NIGHT; else -> null }?.takeIf(::vendor)
        val rates = info.supportedFrameRateRanges; val sixty = rates.any { it.upper >= 60 }

        fun attempt(ext: Int?, format: Int, fast: Boolean): Camera {
            p.unbindAll()
            val four3 = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
            val preview = Preview.Builder().setTargetRotation(Surface.ROTATION_0)
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(four3).setResolutionStrategy(ResolutionStrategy(Size(1440, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                .apply { if (fast) setTargetFrameRate(rates.filter { it.upper >= 60 }.maxByOrNull { it.lower } ?: Range(30, 60)) }.build()
            val shot = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setTargetRotation(Surface.ROTATION_0).setJpegQuality(97)
                .setFlashMode(if (s.flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(four3).setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build())
                .apply { if (ext == null) setOutputFormat(format) }.build()
            preview.setSurfaceProvider(main) { surface(it) }
            val sel = if (ext != null) extensions!!.getExtensionEnabledCameraSelector(selector, ext) else selector
            return p.bindToLifecycle(o, sel, preview, shot).also { capture = shot }
        }

        val format = when { mode == ShotMode.RAW -> ImageCapture.OUTPUT_FORMAT_RAW_JPEG; mode == ShotMode.HDR && extension == null -> ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR; else -> ImageCapture.OUTPUT_FORMAT_JPEG }
        var used = mode; var usedExtension = extension; var fast = s.fast && sixty && extension == null
        val c = try { attempt(extension, format, fast) } catch (e: IllegalArgumentException) {
            // Tổ hợp luồng này máy không chạy được: lùi về đường chụp chuẩn.
            Log.w(TAG, "Không mở được kiểu $mode, dùng kiểu thường", e); used = ShotMode.STANDARD; usedExtension = null; fast = false; attempt(null, ImageCapture.OUTPUT_FORMAT_JPEG, false)
        }
        camera = c
        val z = c.cameraInfo.zoomState.value; val min = z?.minZoomRatio ?: 1f; val max = z?.maxZoomRatio ?: 1f
        if (!s.front && !onWide) wide = if (min < 0.95f) null else p.availableCameraInfos.filter { it.lensFacing == CameraSelector.LENS_FACING_BACK && it.intrinsicZoomRatio in 0.3f..0.9f }.minByOrNull { it.intrinsicZoomRatio }
        val lenses = if (s.front) listOf(1f) else buildList { if (min < 0.95f || wide != null) add(0.6f); add(1f); for (k in listOf(3f, 5f, 10f)) if (k <= max || onWide) add(k) }
        val e = c.cameraInfo.exposureState
        _state.value = s.copy(mode = used, modes = modes, lenses = lenses, zoom = if (onWide) 0.6f else 1f, locked = false, exposure = 0,
            exposureRange = if (e.isExposureCompensationSupported) e.exposureCompensationRange.lower..e.exposureCompensationRange.upper else 0..0, exposureStep = e.exposureCompensationStep.toFloat(),
            hasFlash = c.cameraInfo.hasFlashUnit(), vendor = usedExtension != null, fast = fast, canFast = sixty && extension == null, ready = true)
    }

    fun flip() { onWide = false; _state.value = _state.value.copy(front = !_state.value.front, mode = ShotMode.STANDARD, ready = false); bind() }
    fun setMode(m: ShotMode) { if (m != _state.value.mode) { val z = _state.value.zoom; _state.value = _state.value.copy(mode = m, ready = false); bind(); setZoom(z) } }
    fun setFast(on: Boolean) { val z = _state.value.zoom; _state.value = _state.value.copy(fast = on, ready = false); bind(); setZoom(z) }

    /** Máy tự đổi sang ống kính thật ứng với mức zoom. */
    fun setZoom(ratio: Float) {
        val s = _state.value
        if (!s.front && wide != null) {
            val needWide = ratio < 0.95f
            if (needWide != onWide) { onWide = needWide; bind() }
            if (onWide) { _state.value = _state.value.copy(zoom = 0.6f); return }
        }
        val c = camera ?: return; val z = c.cameraInfo.zoomState.value ?: return; val r = ratio.coerceIn(z.minZoomRatio, z.maxZoomRatio)
        c.cameraControl.setZoomRatio(r); _state.value = _state.value.copy(zoom = if (abs(ratio - 0.6f) < 0.01f) 0.6f else r)
    }

    fun setFlash(on: Boolean) { capture?.flashMode = if (on) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF; _state.value = _state.value.copy(flash = on) }
    fun setExposure(i: Int) { val r = _state.value.exposureRange; val v = i.coerceIn(r.first, r.last); camera?.cameraControl?.setExposureCompensationIndex(v); _state.value = _state.value.copy(exposure = v) }

    /** Chạm để lấy nét và đo sáng; [lock] giữ nguyên nét, phơi sáng và cân bằng trắng. x, y theo 0..1. */
    fun focus(x: Float, y: Float, display: Display, lock: Boolean) {
        val c = camera ?: return; setLock(false)
        val point = DisplayOrientedMeteringPointFactory(display, c.cameraInfo, 1f, 1f).createPoint(x, y, 0.15f)
        val a = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB).apply { if (lock) disableAutoCancel() }.build()
        val f = c.cameraControl.startFocusAndMetering(a)
        if (lock) f.addListener({ if (camera === c) setLock(true) }, main) // đợi đo xong mới khóa
    }

    fun unlock() { camera?.cameraControl?.cancelFocusAndMetering(); setLock(false) }

    private fun setLock(on: Boolean) {
        val c = camera ?: return; if (_state.value.locked == on) return
        runCatching {
            Camera2CameraControl.from(c.cameraControl).setCaptureRequestOptions(CaptureRequestOptions.Builder().setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, on).setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, on).build())
        }.onFailure { Log.w(TAG, "Máy không cho khóa AE", it) }
        _state.value = _state.value.copy(locked = on)
    }

    /** Chụp ra tệp JPEG tạm [to]; ở kiểu RAW thì ghi thêm DNG vào thư viện và trả về địa chỉ của nó. */
    suspend fun shoot(to: File, name: String): Uri? = suspendCancellableCoroutine { k ->
        val c = capture ?: return@suspendCancellableCoroutine k.resumeWithException(IllegalStateException("Máy ảnh chưa sẵn sàng"))
        val meta = ImageCapture.Metadata().apply { isReversedHorizontal = _state.value.front } // ảnh trước lưu giống gương, đúng như khung xem
        val jpeg = ImageCapture.OutputFileOptions.Builder(to).setMetadata(meta).build()
        val raw = _state.value.mode == ShotMode.RAW; val left = AtomicInteger(if (raw) 2 else 1); var dng: Uri? = null
        val cb = object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) { r.savedUri?.takeIf { it.scheme == "content" }?.let { dng = it }; if (left.decrementAndGet() == 0 && k.isActive) k.resume(dng) }
            override fun onError(e: ImageCaptureException) { if (k.isActive) k.resumeWithException(e) }
        }
        if (raw) c.takePicture(ImageCapture.OutputFileOptions.Builder(context.contentResolver, PhotoStore.COLLECTION, store.values("$name.dng", "image/x-adobe-dng")).build(), jpeg, main, cb)
        else c.takePicture(jpeg, main, cb)
    }

    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { k ->
        addListener({ try { k.resume(get()) } catch (e: ExecutionException) { k.resumeWithException(e.cause ?: e) } }, main)
    }

    private companion object { const val TAG = "CameraEngine" }
}
