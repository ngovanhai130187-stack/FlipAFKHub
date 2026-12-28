package com.flipafk.hub.fold

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.model.DisplayProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 4 trạng thái vật lý độc lập tuyệt đối của Galaxy Z Flip 5 (tại 1 thời điểm chỉ có duy nhất 1 trạng thái):
 * - [UNFOLDED_NORMAL] là trạng thái ƯU TIÊN MẶC ĐỊNH ngay khi màn hình trong sáng / mở gập!
 * - [INNER_BROKEN_MANUAL_LOCK] MẶC ĐỊNH = false, chỉ bật khi người dùng tự kích hoạt thủ công kèm xác nhận 2 bước!
 */
enum class DeviceFoldMode {
    UNFOLDED_NORMAL,
    FOLDED_COVER_OS,
    DEX_EXTERNAL_ACTIVE,
    INNER_BROKEN_MANUAL_LOCK
}

data class FoldMachineSnapshot(
    val mode: DeviceFoldMode = DeviceFoldMode.UNFOLDED_NORMAL,
    val innerDisplayOn: Boolean = true,
    val coverDisplayId: Int? = null,
    val coverDisplayOn: Boolean = false,
    val externalDexDisplayId: Int? = null,
    val hingeAngleDeg: Float? = null,
    val foldingFeatureState: String = "UNKNOWN",
    val unfoldRestoreNonce: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val isUnfoldedNormal: Boolean get() = mode == DeviceFoldMode.UNFOLDED_NORMAL
    val isFoldedCoverOs: Boolean get() = mode == DeviceFoldMode.FOLDED_COVER_OS
    val isInnerLockedManual: Boolean get() = mode == DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK
}

/**
 * Máy trạng thái trung tâm & Bộ giám sát gập/mở phần cứng Galaxy Z Flip 5 (V1.1.4):
 * Kết hợp 3 nguồn tín hiệu thời gian thực:
 * 1. `DisplayManager.DisplayListener` (theo dõi tức thì Display #0 & Cover Display — KHÔNG debounce khi mở gập!)
 * 2. `Sensor.TYPE_HINGE_ANGLE` (cảm biến góc bản lề vật lý Z Flip 5: > 35° = mở gập ngay lập tức!)
 * 3. Jetpack WindowManager `WindowInfoTracker` (`FoldingFeature.State.FLAT` / `HALF_OPENED`)
 *
 * Ngay khi chuyển sang [DeviceFoldMode.UNFOLDED_NORMAL], kích hoạt tức thì (< 50ms) toàn bộ listener
 * `restoreInnerScreenImmediately()` để gỡ sạch 100% lớp phủ & khôi phục cảm ứng/điều khiển màn hình trong!
 */
object DeviceFoldStateMachine {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(FoldMachineSnapshot())
    val state: StateFlow<FoldMachineSnapshot> = _state.asStateFlow()

    /** Lần gần nhất người dùng mở máy sang màn trong. */
    @Volatile var lastUnfoldedAtMs: Long = 0L
        private set

    private val restoreInnerCallbacks = CopyOnWriteArrayList<() -> Unit>()
    private val modeChangeCallbacks = CopyOnWriteArrayList<(DeviceFoldMode, FoldMachineSnapshot) -> Unit>()

    @Volatile private var started = false
    @Volatile private var appCtx: Context? = null
    private var displayManager: DisplayManager? = null
    private var sensorManager: SensorManager? = null
    @Volatile private var latestHingeAngle: Float? = null
    @Volatile private var latestFoldingFeature: String = "UNKNOWN"
    @Volatile private var manualInnerBrokenConfirmed: Boolean = false
    @Volatile private var hingeSensorRegistered: Boolean = false
    private var screenReceiverRegistered: Boolean = false

    private val screenPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenPowerChanged(isScreenOn = false)
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> onScreenPowerChanged(isScreenOn = true)
            }
        }
    }

    private val displayChanges = DisplayChangeFilter()

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = evaluateNow("display_added_$displayId")
        override fun onDisplayRemoved(displayId: Int) {
            displayChanges.forget(displayId)
            evaluateNow("display_removed_$displayId")
        }
        override fun onDisplayChanged(displayId: Int) {
            // KHÔNG debounce khi Display #0 (màn trong) thay đổi -> phát hiện mở gập < 16ms!
            if (displayChanges.changed(displayManager, displayId)) evaluateNow("display_changed_$displayId")
        }
    }

    private val hingeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val angle = event?.values?.firstOrNull() ?: return
            val prev = latestHingeAngle
            latestHingeAngle = angle
            // Chỉ đánh giá lại khi băng qua ngưỡng gập (<= 18°) hoặc mở (> 35°) -> tiết kiệm pin & CPU 0%
            val crossedUnfold = (prev == null || prev <= 35f) && angle > 35f
            val crossedFold = (prev == null || prev > 18f) && angle <= 18f
            if (crossedUnfold || crossedFold) {
                evaluateNow("hinge_${angle.toInt()}")
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    fun start(context: Context) {
        appCtx = context.applicationContext
        if (started) {
            evaluateNow("restart_refresh")
            return
        }
        started = true
        val ctx = context.applicationContext
        displayManager = runCatching { ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager }.getOrNull()
        sensorManager = runCatching { ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager }.getOrNull()

        runCatching { displayManager?.registerDisplayListener(displayListener, mainHandler) }
        registerHingeSensorIfNeeded()
        if (!screenReceiverRegistered) {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(screenPowerReceiver, f, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    ctx.registerReceiver(screenPowerReceiver, f)
                }
                screenReceiverRegistered = true
            }
        }
        // Đồng bộ trạng thái manual lock ban đầu từ cài đặt (đã được đảm bảo mặc định false)
        manualInnerBrokenConfirmed = AppRepository.settingsFlow.value.deadInnerScreenLockEnabled
        evaluateNow("init")
    }

    private fun registerHingeSensorIfNeeded() {
        if (hingeSensorRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val sm = sensorManager ?: return
        val hingeSensor = runCatching { sm.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) }.getOrNull() ?: return
        val ok = runCatching {
            // Batching 500ms FIFO phần cứng -> không đánh thức CPU liên tục (chống nóng máy!)
            sm.registerListener(hingeListener, hingeSensor, SensorManager.SENSOR_DELAY_NORMAL, 500_000)
        }.getOrDefault(false)
        if (ok) hingeSensorRegistered = true
    }

    private fun unregisterHingeSensorIfNeeded() {
        if (!hingeSensorRegistered) return
        runCatching { sensorManager?.unregisterListener(hingeListener) }
        hingeSensorRegistered = false
    }

    /** Dừng hoàn toàn mọi listener màn hình, cảm biến bản lề & receiver khi người dùng tắt Pixdesk. */
    fun stop() {
        if (!started) return
        started = false
        manualInnerBrokenConfirmed = false
        unregisterHingeSensorIfNeeded()
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        if (screenReceiverRegistered) {
            runCatching { appCtx?.unregisterReceiver(screenPowerReceiver) }
            screenReceiverRegistered = false
        }
        _state.value = FoldMachineSnapshot(
            mode = DeviceFoldMode.UNFOLDED_NORMAL,
            innerDisplayOn = true,
            coverDisplayId = null,
            coverDisplayOn = false,
            externalDexDisplayId = null,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    /** Tạm ngắt cảm biến bản lề khi màn hình tắt (0% tiêu hao pin/nhiệt nền) và bật lại khi mở màn hình. */
    fun onScreenPowerChanged(isScreenOn: Boolean) {
        if (isScreenOn) {
            registerHingeSensorIfNeeded()
            evaluateNow("screen_on")
        } else {
            val hasExt = _state.value.externalDexDisplayId != null
            if (!hasExt) {
                unregisterHingeSensorIfNeeded()
            }
        }
    }

    /** Theo dõi Jetpack WindowManager FoldingFeature (FLAT / HALF_OPENED) gắn với Activity đang mở */
    fun observeActivityFoldingFeature(activity: Activity): Job {
        return scope.launch {
            runCatching {
                WindowInfoTracker.getOrCreate(activity)
                    .windowLayoutInfo(activity)
                    .collect { info ->
                        val feature = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                        val nextLabel = when (feature?.state) {
                            FoldingFeature.State.FLAT -> "FLAT"
                            FoldingFeature.State.HALF_OPENED -> "HALF_OPENED"
                            else -> "NONE"
                        }
                        if (nextLabel != latestFoldingFeature) {
                            latestFoldingFeature = nextLabel
                            evaluateNow("folding_$nextLabel")
                        }
                    }
            }
        }
    }

    /** Đăng ký hàm `restoreInnerScreenImmediately()` chạy tức thì trên Main Thread mỗi khi mở gập! */
    fun registerRestoreInnerCallback(cb: () -> Unit) {
        if (!restoreInnerCallbacks.contains(cb)) {
            restoreInnerCallbacks.add(cb)
        }
    }

    fun unregisterRestoreInnerCallback(cb: () -> Unit) {
        restoreInnerCallbacks.remove(cb)
    }

    fun registerModeChangeCallback(cb: (DeviceFoldMode, FoldMachineSnapshot) -> Unit) {
        if (!modeChangeCallbacks.contains(cb)) {
            modeChangeCallbacks.add(cb)
        }
    }

    fun unregisterModeChangeCallback(cb: (DeviceFoldMode, FoldMachineSnapshot) -> Unit) {
        modeChangeCallbacks.remove(cb)
    }

    /** Chỉ cho phép bật [DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK] khi người dùng đã xác nhận 2 bước! */
    fun setManualInnerBrokenLock(enabled: Boolean) {
        manualInnerBrokenConfirmed = enabled
        evaluateNow("manual_lock_$enabled")
    }

    fun evaluateNow(reason: String = "manual") {
        val dm = displayManager ?: return
        val displays = runCatching { dm.displays }.getOrNull() ?: return

        val innerDisp = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val innerOn = innerDisp != null && innerDisp.state == Display.STATE_ON

        val coverDisp = displays.firstOrNull { DisplayProfile.isBuiltInCoverDisplay(it) }
        val coverOn = coverDisp != null && coverDisp.state == Display.STATE_ON

        val presIds = runCatching {
            dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON }
                .map { it.displayId }
                .toSet()
        }.getOrDefault(emptySet())
        val extDisp = displays.firstOrNull { DisplayProfile.isRealExternalDisplay(it, presIds) }

        // Đồng bộ cờ manual lock từ cài đặt mới nhất (mặc định LUÔN false)
        val settings = AppRepository.settingsFlow.value
        if (!settings.deadInnerScreenLockEnabled) {
            manualInnerBrokenConfirmed = false
        }

        val hinge = latestHingeAngle
        val isPhysicallyUnfolded = innerOn ||
            (hinge != null && hinge > 35f && !coverOn) ||
            (latestFoldingFeature == "FLAT" && !coverOn)

        val nextMode = when {
            manualInnerBrokenConfirmed && settings.deadInnerScreenLockEnabled -> DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK
            extDisp != null && !coverOn -> DeviceFoldMode.DEX_EXTERNAL_ACTIVE
            isPhysicallyUnfolded -> DeviceFoldMode.UNFOLDED_NORMAL
            coverOn && !innerOn -> DeviceFoldMode.FOLDED_COVER_OS
            else -> DeviceFoldMode.UNFOLDED_NORMAL
        }

        val prev = _state.value
        val modeChanged = prev.mode != nextMode
        val innerJustTurnedOn = !prev.innerDisplayOn && innerOn
        val willRestoreInner = nextMode != DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK &&
            ((nextMode == DeviceFoldMode.UNFOLDED_NORMAL && (modeChanged || innerJustTurnedOn)) || innerJustTurnedOn)
        val nextSnap = FoldMachineSnapshot(
            mode = nextMode,
            innerDisplayOn = innerOn,
            coverDisplayId = coverDisp?.displayId,
            coverDisplayOn = coverOn,
            externalDexDisplayId = extDisp?.displayId,
            hingeAngleDeg = hinge,
            foldingFeatureState = latestFoldingFeature,
            unfoldRestoreNonce = if (willRestoreInner) prev.unfoldRestoreNonce + 1L else prev.unfoldRestoreNonce,
            updatedAtMs = System.currentTimeMillis()
        )

        _state.value = nextSnap

        // BẮT BUỘC: Ngay khi mở gập (UNFOLDED_NORMAL) hoặc màn hình trong vừa sáng lên ->
        // chạy tức thì `restoreInnerScreenImmediately()` (< 50ms) gỡ sạch 100% lớp phủ & khóa chạm!
        if (willRestoreInner) {
            lastUnfoldedAtMs = System.currentTimeMillis()
            dispatchRestoreInnerImmediately(reason)
        }
        if (modeChanged) {
            mainHandler.post {
                modeChangeCallbacks.forEach { cb -> runCatching { cb(nextMode, nextSnap) } }
            }
        }
    }

    fun dispatchRestoreInnerImmediately(reason: String = "manual") {
        val cur = _state.value
        if (reason != "init") {
            _state.value = cur.copy(
                unfoldRestoreNonce = cur.unfoldRestoreNonce + 1L,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        val runRestore = Runnable {
            restoreInnerCallbacks.forEach { cb -> runCatching { cb() } }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runRestore.run()
        } else {
            mainHandler.postAtFrontOfQueue(runRestore)
        }
    }
}
