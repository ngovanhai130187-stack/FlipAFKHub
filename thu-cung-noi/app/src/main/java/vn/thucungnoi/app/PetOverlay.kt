package vn.thucungnoi.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.roundToInt

/**
 * Hai cửa sổ nhỏ: một cho con vật, một cho đồ chơi. Cửa sổ chỉ vừa bằng hình vẽ,
 * nên mọi chỗ khác trên màn hình vẫn bấm được bình thường.
 */
class PetOverlay(private val context: Context, private var config: PetConfig) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val dp = context.resources.displayMetrics.density
    private val art = PetArt()
    private val sounds = PetSounds()
    private val sim = PetSim { if (config.sound) sounds.play(config.species, it) }
    private val pet = PetView()
    private val toy = ToyView()
    private val petLp = params("Con vật nổi")
    private val toyLp = params("Đồ chơi")
    private var toyShown = false
    private var alive = false
    private var lastFrame = 0L
    private var measuredAt = 0L

    private val frame = Choreographer.FrameCallback { tick(it) }
    private val slowTick = Runnable { if (alive) Choreographer.getInstance().postFrameCallback(frame) }

    fun show() {
        measure()
        sim.placeAt(sim.right - config.size, sim.bottom - config.size)
        configure(config)
        place(petLp, sim.x, sim.y)
        wm.addView(pet, petLp)
        alive = true
        syncToy()
        Choreographer.getInstance().postFrameCallback(frame)
    }

    fun apply(next: PetConfig) {
        if (next == config) return
        configure(next)
        place(petLp, sim.x, sim.y)
        wm.updateViewLayout(pet, petLp)
        syncToy()
        kick()
    }

    fun heardVolume() { sim.heardVolume(); kick() }

    fun remeasureSoon() {
        pet.post { if (alive) { measure(); moveWindows(); kick() } }
    }

    fun remove() {
        alive = false
        Choreographer.getInstance().removeFrameCallback(frame)
        pet.removeCallbacks(slowTick)
        if (pet.isAttachedToWindow) wm.removeViewImmediate(pet)
        if (toy.isAttachedToWindow) wm.removeViewImmediate(toy)
        sounds.close()
    }

    /** Tắt màn hình thì ngừng vẽ nhưng giữ nguyên chỗ đứng. */
    fun setPaused(paused: Boolean) {
        if (alive != paused) return
        alive = !paused
        lastFrame = 0L
        if (paused) {
            Choreographer.getInstance().removeFrameCallback(frame)
            pet.removeCallbacks(slowTick)
        } else kick()
    }

    private fun configure(next: PetConfig) {
        config = next
        sim.species = next.species
        sim.energy = next.energy
        sim.size = next.size
        petLp.width = (next.size * WIDE * dp).roundToInt()
        petLp.height = (next.size * TALL * dp).roundToInt()
        toyLp.width = (TOY_BOX * dp).roundToInt()
        toyLp.height = toyLp.width
        measure()
        sim.chooseToy(next.toy)
    }

    /** Vùng con vật được đi lại: toàn màn hình trừ thanh hệ thống và phần khuyết. */
    private fun measure() {
        val m = wm.currentWindowMetrics
        val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        sim.setBounds(
            i.left / dp, i.top / dp,
            (m.bounds.width() - i.right) / dp, (m.bounds.height() - i.bottom) / dp,
        )
    }

    private fun tick(now: Long) {
        if (!alive) return
        val dt = if (lastFrame == 0L) 0f else (now - lastFrame) / 1e9f
        lastFrame = now
        // Thanh điều hướng có thể đổi chiều cao mà cửa sổ nổi không được báo.
        if (now - measuredAt > REMEASURE_NS) { measuredAt = now; measure() }
        sim.step(dt)
        moveWindows()
        pet.invalidate()
        if (toyShown) toy.invalidate()
        when {
            sim.busy -> Choreographer.getInstance().postFrameCallback(frame)
            // Ngồi yên và ngủ thì vẽ thưa để đỡ tốn pin.
            else -> pet.postDelayed(slowTick, if (sim.act == Act.SLEEP) 125 else 50)
        }
    }

    /** Bỏ nhịp chậm đang chờ để phản hồi ngay. */
    private fun kick() {
        if (!alive) return
        pet.removeCallbacks(slowTick)
        Choreographer.getInstance().removeFrameCallback(frame)
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun moveWindows() {
        if (place(petLp, sim.x, sim.y)) wm.updateViewLayout(pet, petLp)
        if (toyShown && place(toyLp, sim.toyX, sim.toyY)) wm.updateViewLayout(toy, toyLp)
    }

    private fun syncToy() {
        val want = config.toy != Toy.NONE
        if (want) place(toyLp, sim.toyX, sim.toyY)
        if (want && !toyShown) wm.addView(toy, toyLp)
        if (!want && toyShown) wm.removeViewImmediate(toy)
        toyShown = want
    }

    /** Đặt tâm cửa sổ tại điểm (dp); trả về true nếu vị trí thật sự đổi. */
    private fun place(lp: WindowManager.LayoutParams, xDp: Float, yDp: Float): Boolean {
        val nx = (xDp * dp - lp.width / 2f).roundToInt()
        val ny = (yDp * dp - lp.height / 2f).roundToInt()
        if (nx == lp.x && ny == lp.y) return false
        lp.x = nx; lp.y = ny
        return true
    }

    private fun params(name: String) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = name
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
    }

    @SuppressLint("ViewConstructor")
    private inner class PetView : View(context) {
        private val touch = PetTouch()

        override fun onDraw(canvas: Canvas) {
            val size = config.size * dp
            art.drawPet(canvas, sim, config.coatStyle, width / 2f, height / 2f, size)
            val resting = sim.act == Act.SIT && sim.actTime in 1.5f..6f || sim.act == Act.PETTED
            if (config.showName && config.name.isNotBlank() && resting) {
                art.drawName(canvas, config.name, width / 2f, 0f, width.toFloat(), 11f * dp)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = e.rawX / dp; val y = e.rawY / dp
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> { sim.screenTouched(); return false }
                MotionEvent.ACTION_DOWN -> touch.down(x, y)
                MotionEvent.ACTION_MOVE -> when (touch.move(x, y, e.eventTime, config.size)) {
                    PetTouch.Result.STROKE -> sim.stroke()
                    PetTouch.Result.HOLD -> sim.hold(x, y)
                    else -> Unit
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> when (touch.up(e.eventTime)) {
                    PetTouch.Result.TAP -> if (e.actionMasked == MotionEvent.ACTION_UP) sim.tap()
                    PetTouch.Result.DROP -> sim.release(shaken = false)
                    PetTouch.Result.DROP_SHAKEN -> sim.release(shaken = true)
                    else -> Unit
                }
            }
            kick()
            return true
        }
    }

    @SuppressLint("ViewConstructor")
    private inner class ToyView : View(context) {
        private var tracker: VelocityTracker? = null

        override fun onDraw(canvas: Canvas) =
            art.drawToy(canvas, config.toy, sim.toySpin, width / 2f, height / 2f, PetSim.TOY_R * dp, sim.clock)

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) return false
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { tracker?.recycle(); tracker = VelocityTracker.obtain() }
            // Cửa sổ chạy theo ngón tay nên phải đo vận tốc theo tọa độ màn hình.
            val screen = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
            tracker?.addMovement(screen)
            screen.recycle()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> sim.holdToy(e.rawX / dp, e.rawY / dp)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val v = tracker
                    v?.computeCurrentVelocity(1000)
                    sim.releaseToy((v?.xVelocity ?: 0f) / dp, (v?.yVelocity ?: 0f) / dp)
                    v?.recycle(); tracker = null
                }
            }
            kick()
            return true
        }
    }

    private companion object {
        const val WIDE = 1.16f
        const val TALL = 1.36f
        const val TOY_BOX = 44f
        const val REMEASURE_NS = 5_000_000_000L
    }
}
