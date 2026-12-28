package vn.chrelay.dexbpersonal2.core.ipc

import android.graphics.Point
import android.hardware.input.InputManager
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent

/** Các thao tác bàn di chuột trên điện thoại gửi sang desktop. Mã số đi qua IPC nên không đổi thứ tự. */
enum class RemoteInputKind(val code: Int) {
    TAP(1),
    SECONDARY_CLICK(2),
    SCROLL(3),
    DRAG_START(4),
    DRAG_MOVE(5),
    DRAG_END(6),
    MOVE(7);

    companion object {
        fun fromCode(code: Int): RemoteInputKind? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Bơm chạm, chuột và phím vào đúng màn hình desktop từ tiến trình UID 2000 (cách scrcpy dùng).
 *
 * Màn rời chỉ hiển thị Surface của màn ảo, nên chạm gửi tới màn rời không bao giờ tới được ứng dụng DeX.
 * Tọa độ nhận vào là tỉ lệ 0..1 để không phụ thuộc độ phân giải của màn rời.
 */
class DesktopInputInjector(private val inputManager: InputManager) {

    private val injectMethod = InputManager::class.java.getMethod(
        "injectInputEvent",
        InputEvent::class.java,
        Int::class.javaPrimitiveType
    )
    private val setDisplayIdMethod = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    private val setActionButtonMethod = MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)

    private var dragDownTime = 0L

    @Synchronized
    fun pointer(display: Display, kind: RemoteInputKind, xNorm: Float, yNorm: Float, scrollX: Float, scrollY: Float): Boolean {
        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        val x = xNorm.coerceIn(0f, 1f) * (size.x - 1).coerceAtLeast(1)
        val y = yNorm.coerceIn(0f, 1f) * (size.y - 1).coerceAtLeast(1)
        val id = display.displayId
        val now = SystemClock.uptimeMillis()
        return when (kind) {
            RemoteInputKind.TAP -> {
                val down = touch(id, MotionEvent.ACTION_DOWN, now, now, x, y)
                SystemClock.sleep(TAP_MS)
                down && touch(id, MotionEvent.ACTION_UP, now, SystemClock.uptimeMillis(), x, y)
            }
            RemoteInputKind.SECONDARY_CLICK -> secondaryClick(id, now, x, y)
            RemoteInputKind.SCROLL -> mouse(id, MotionEvent.ACTION_SCROLL, now, x, y, 0, 0, scrollX, scrollY)
            RemoteInputKind.MOVE -> mouse(id, MotionEvent.ACTION_HOVER_MOVE, now, x, y, 0, 0)
            RemoteInputKind.DRAG_START -> {
                // Lần kéo trước bị cắt ngang (mất kết nối, đóng bàn di): thả nó ra trước, kẻo desktop kẹt ở trạng thái đang giữ.
                if (dragDownTime > 0L) touch(id, MotionEvent.ACTION_CANCEL, dragDownTime, now, x, y)
                dragDownTime = now
                touch(id, MotionEvent.ACTION_DOWN, now, now, x, y)
            }
            RemoteInputKind.DRAG_MOVE ->
                dragDownTime > 0L && touch(id, MotionEvent.ACTION_MOVE, dragDownTime, now, x, y)
            RemoteInputKind.DRAG_END -> {
                val start = dragDownTime
                dragDownTime = 0L
                start > 0L && touch(id, MotionEvent.ACTION_UP, start, now, x, y)
            }
        }
    }

    /** Rê chuột tới điểm [x], [y] tính bằng điểm ảnh, rồi rời đi khi [enter] là `false`. */
    @Synchronized
    fun hover(displayId: Int, x: Float, y: Float, enter: Boolean): Boolean =
        mouse(displayId, if (enter) MotionEvent.ACTION_HOVER_MOVE else MotionEvent.ACTION_HOVER_EXIT, SystemClock.uptimeMillis(), x, y, 0, 0)

    @Synchronized
    fun key(displayId: Int, keyCode: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        return send(displayId, keyEvent(now, KeyEvent.ACTION_DOWN, keyCode)) &&
            send(displayId, keyEvent(now, KeyEvent.ACTION_UP, keyCode))
    }

    /** Trả về false nếu có ký tự không gõ được bằng bàn phím ảo (ví dụ chữ tiếng Việt có dấu). */
    @Synchronized
    fun text(displayId: Int, text: String): Boolean {
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray()) ?: return false
        return events.all { source ->
            val now = SystemClock.uptimeMillis()
            send(displayId, KeyEvent.changeTimeRepeat(source, now, 0))
        }
    }

    private fun keyEvent(downTime: Long, action: Int, keyCode: Int) = KeyEvent(
        downTime, SystemClock.uptimeMillis(), action, keyCode, 0, 0,
        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD
    )

    private fun secondaryClick(displayId: Int, downTime: Long, x: Float, y: Float): Boolean {
        val button = MotionEvent.BUTTON_SECONDARY
        val pressed = mouse(displayId, MotionEvent.ACTION_DOWN, downTime, x, y, button, 0) &&
            mouse(displayId, MotionEvent.ACTION_BUTTON_PRESS, downTime, x, y, button, button)
        SystemClock.sleep(TAP_MS)
        val released = mouse(displayId, MotionEvent.ACTION_BUTTON_RELEASE, downTime, x, y, 0, button)
        return mouse(displayId, MotionEvent.ACTION_UP, downTime, x, y, 0, 0) && pressed && released
    }

    private fun touch(displayId: Int, action: Int, downTime: Long, eventTime: Long, x: Float, y: Float): Boolean {
        val pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, pressure, 1f, 0, 1f, 1f, 0, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        return try {
            send(displayId, event)
        } finally {
            event.recycle()
        }
    }

    private fun mouse(
        displayId: Int,
        action: Int,
        downTime: Long,
        x: Float,
        y: Float,
        buttonState: Int,
        actionButton: Int,
        scrollX: Float = 0f,
        scrollY: Float = 0f
    ): Boolean {
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = if (buttonState != 0) 1f else 0f
            size = 1f
            setAxisValue(MotionEvent.AXIS_HSCROLL, scrollX)
            setAxisValue(MotionEvent.AXIS_VSCROLL, scrollY)
        }
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords),
            0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
        )
        return try {
            if (actionButton != 0) setActionButtonMethod.invoke(event, actionButton)
            send(displayId, event)
        } finally {
            event.recycle()
        }
    }

    private fun send(displayId: Int, event: InputEvent): Boolean {
        setDisplayIdMethod.invoke(event, displayId)
        return injectMethod.invoke(inputManager, event, INJECT_MODE_ASYNC) as Boolean
    }

    private companion object {
        const val INJECT_MODE_ASYNC = 0
        const val TAP_MS = 40L
    }
}
