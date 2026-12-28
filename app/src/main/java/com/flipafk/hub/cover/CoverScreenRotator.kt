package com.flipafk.hub.cover

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import android.view.OrientationEventListener
import com.flipafk.hub.data.CoverRotationPolicy
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.SystemAutoRotate
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dexb.DexbEngineManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Xoay CẢ màn ngoài theo cách cầm máy, để ứng dụng mở từ Pixdesk cũng xoay theo.
 *
 * Android không dùng cảm biến cho màn hình phụ: hướng của nó chỉ theo `user rotation` riêng, nên Pixdesk tự xoay giao diện
 * thì ứng dụng khác vẫn mở theo hướng gốc. Cửa sổ ép hướng cũng không xoay được 180° ở màn phụ, chỉ còn lệnh `wm`,
 * vì vậy cần bộ điều khiển Gỡ lỗi không dây. Không có thì mọi thứ như cũ: chỉ giao diện Pixdesk tự xoay.
 * Mọi hàm công khai gọi trên Main Thread.
 */
object CoverScreenRotator {

    private const val TAG = "CoverScreenRotator"
    private const val PREFS = "pixdesk_cover_rotation"
    private const val KEY_WORKS = "works"
    private const val KEY_CHANGED_DISPLAY = "changed_display"
    private const val SETTLE_MS = 350L
    private const val MAX_FAILURES = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val shell = Mutex()

    private val _handles = MutableStateFlow(false)
    /** `true` khi cả màn ngoài đang được xoay, giao diện Pixdesk không tự xoay thêm. */
    val handles: StateFlow<Boolean> = _handles.asStateFlow()

    private val coverId = MutableStateFlow(-1)
    private var watch: Job? = null
    private var turning: Job? = null
    private var settling: Job? = null
    private var sensor: OrientationEventListener? = null
    private var sensorDegrees = 0
    private var settlingDegrees = 0
    private var failures = 0

    private data class Wanted(val displayId: Int, val policy: CoverRotationPolicy, val dexRunning: Boolean)

    fun start(context: Context) {
        if (watch != null) return
        val app = context.applicationContext
        sensor = object : OrientationEventListener(app) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val next = SystemAutoRotate.snap(orientation, sensorDegrees)
                if (next == settlingDegrees && settling?.isActive == true) return
                settling?.cancel()
                settlingDegrees = next
                if (next == sensorDegrees) return
                // Giữ máy ở hướng mới một lát mới xoay, để không xoay nhầm khi lắc tay.
                settling = scope.launch {
                    delay(SETTLE_MS)
                    sensorDegrees = next
                    turn(app)
                }
            }
        }
        watch = scope.launch {
            launch {
                combine(
                    coverId, SystemAutoRotate.coverPolicyFlow,
                    DexbEngineManager.get(app).uiState.map { it.desktopDisplayId > 0 }.distinctUntilChanged(), ::Wanted
                ).distinctUntilChanged().collect {
                    failures = 0
                    listen(it.displayId > 0 && it.policy.autoSensor && !it.dexRunning)
                    turn(app)
                }
            }
            // Bộ điều khiển có thể vừa nối lại: thử lần nữa lúc mở ứng dụng.
            launch {
                CoverSessionStore.state.map { it.lastCoverUserAppLaunchMs }.distinctUntilChanged().collect { if (it > 0) turn(app) }
            }
        }
    }

    /** [displayId] là màn ngoài đang sáng lúc gập máy, `null` khi màn ngoài tắt. */
    fun onCover(context: Context, displayId: Int?, unfolded: Boolean) {
        coverId.value = displayId ?: -1
        if (unfolded) release(context)
    }

    fun stop(context: Context) {
        watch?.cancel()
        watch = null
        listen(false)
        sensor = null
        coverId.value = -1
        release(context)
    }

    private fun listen(on: Boolean) {
        if (!on) settling?.cancel()
        runCatching { if (on) sensor?.enable() else sensor?.disable() }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun displayOf(context: Context, id: Int): Display? = context.getSystemService(DisplayManager::class.java).getDisplay(id)

    /** Trả màn ngoài về hướng gốc, kể cả khi lần trước app bị tắt giữa chừng. */
    private fun release(context: Context) {
        val app = context.applicationContext
        turning?.cancel()
        _handles.value = false
        val id = prefs(app).getInt(KEY_CHANGED_DISPLAY, -1)
        if (id > 0) scope.launch { shell.withLock { reset(app, id) } }
    }

    private suspend fun reset(app: Context, id: Int) {
        val done = withContext(Dispatchers.IO) {
            WirelessAdbEngine.isConnected() && WirelessAdbEngine.execShell(CoverRotationCommands.reset(id)) != null
        }
        if (done) prefs(app).edit().remove(KEY_CHANGED_DISPLAY).apply()
    }

    private fun turn(app: Context) {
        val id = coverId.value
        if (id <= 0) return
        turning?.cancel()
        // Màn ngoài đang làm bàn điều khiển DeX thì giữ hướng gốc, Pixdesk tự xoay giao diện như trước.
        if (DexbEngineManager.get(app).uiState.value.desktopDisplayId > 0) return release(app)
        val policy = SystemAutoRotate.policyOf(com.flipafk.hub.data.AppRepository.settingsFlow.value)
        val degrees = if (policy.autoSensor) sensorDegrees else policy.manualDegrees
        turning = scope.launch { shell.withLock { apply(app, id, degrees) } }
    }

    private suspend fun apply(app: Context, id: Int, degrees: Int) {
        val prefs = prefs(app)
        val changed = prefs.getInt(KEY_CHANGED_DISPLAY, -1) == id
        if (failures >= MAX_FAILURES || !withContext(Dispatchers.IO) { WirelessAdbEngine.isConnected() }) {
            _handles.value = false
            return
        }
        if (degreesOf(app, id) == degrees && (degrees == 0 || changed)) {
            _handles.value = prefs.getBoolean(KEY_WORKS, false)
            return
        }
        // Ghi trước khi đổi, để lần chạy sau còn biết mà trả lại nếu app bị tắt ngay lúc này.
        prefs.edit().putInt(KEY_CHANGED_DISPLAY, id).apply()
        withContext(Dispatchers.IO) { WirelessAdbEngine.execShell(CoverRotationCommands.turn(id, degrees)) }
        repeat(15) {
            if (degreesOf(app, id) == degrees) {
                failures = 0
                prefs.edit().putBoolean(KEY_WORKS, true).apply()
                _handles.value = true
                return
            }
            delay(80L)
        }
        failures++
        Log.w(TAG, "Cover #$id did not turn to $degrees")
        prefs.edit().putBoolean(KEY_WORKS, false).apply()
        _handles.value = false
        reset(app, id)
    }

    private fun degreesOf(app: Context, id: Int): Int? = displayOf(app, id)?.let { it.rotation * 90 }

    /** Góc giao diện Pixdesk còn phải tự xoay trên [display] để đứng đúng hướng [desired]. */
    fun uiRotation(desired: Int, display: Display?): Int =
        if (_handles.value) 0 else SystemAutoRotate.remainingRotation(desired, (display?.rotation ?: 0) * 90)
}

internal object CoverRotationCommands {
    /** `fixed-to-user-rotation` để cả ứng dụng khóa hướng dọc cũng theo hướng cầm máy. */
    fun turn(displayId: Int, degrees: Int): String {
        require(displayId > 0 && degrees in setOf(0, 90, 180, 270)) { "#$displayId $degrees" }
        return "wm fixed-to-user-rotation -d $displayId enabled; wm user-rotation -d $displayId lock ${degrees / 90}"
    }

    fun reset(displayId: Int): String =
        "wm user-rotation -d $displayId lock 0; wm user-rotation -d $displayId free; wm fixed-to-user-rotation -d $displayId default"
}
