package com.flipafk.hub.dexb

import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTaskAction
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.ipc.RemoteInputKind
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Điều khiển desktop đang chạy từ điện thoại. Khi desktop nằm trên màn ảo, màn rời chỉ hiện hình của nó,
 * nên chạm, phím và app phải gửi tới màn ảo chứ không phải tới id của màn rời.
 */
object DexbRemote {

    private val worker = Executors.newSingleThreadExecutor()
    private val controller get() = Dexb2Container.peek()?.dexControllerRepository
    private val session get() = controller?.state?.value?.takeIf { it.isDesktopRunning }

    val isRunning: Boolean get() = session != null

    /** Màn thật sự chứa desktop, hoặc [Display.INVALID_DISPLAY] khi DeX chưa chạy. */
    val desktopDisplayId: Int
        get() = session?.let { if (it.activeVirtualDisplayId > 0) it.activeVirtualDisplayId else it.activeOutputDisplayId }
            ?: Display.INVALID_DISPLAY

    /** `true` khi [displayId] là màn rời hoặc màn ảo của phiên đang chạy. */
    fun owns(displayId: Int): Boolean =
        session?.let { displayId == it.activeOutputDisplayId || displayId == it.activeVirtualDisplayId } == true

    /** Lúc gần nhất nút Home được gửi tới desktop, để không nhầm với Home bấm trên điện thoại. */
    @Volatile var lastHomeSentMs = 0L
        private set

    fun key(keyCode: Int, onDone: ((Boolean) -> Unit)? = null): Boolean {
        if (keyCode == KeyEvent.KEYCODE_HOME) lastHomeSentMs = SystemClock.elapsedRealtime()
        return send(onDone) { it.sendKey(keyCode) }
    }

    fun text(value: String): Boolean = send { it.sendText(value) }

    fun pointer(kind: RemoteInputKind, x: Float, y: Float, scrollX: Float = 0f, scrollY: Float = 0f): Boolean =
        send { it.sendPointer(kind.code, x, y, scrollX, scrollY) }

    private class Move(val x: Float, val y: Float, val dragging: Boolean)

    private val pendingMove = AtomicReference<Move?>()

    /**
     * Di con trỏ. Ngón tay sinh sự kiện nhanh hơn IPC nên chỉ vị trí mới nhất được gửi, để con trỏ không bị trễ dần.
     */
    fun move(x: Float, y: Float, dragging: Boolean): Boolean {
        if (!isRunning) return false
        if (pendingMove.getAndSet(Move(x, y, dragging)) != null) return true
        return send { desktop ->
            val latest = pendingMove.getAndSet(null) ?: return@send ""
            val kind = if (latest.dragging) RemoteInputKind.DRAG_MOVE else RemoteInputKind.MOVE
            desktop.sendPointer(kind.code, latest.x, latest.y, 0f, 0f)
        }
    }

    /** [onDone] nhận `false` khi máy không vẽ được con trỏ riêng, để nơi gọi dùng con trỏ dạng cửa sổ. */
    fun showPointer(visible: Boolean, scale: Float, onDone: ((Boolean) -> Unit)? = null): Boolean =
        send(onDone) { it.setPointerVisible(visible, scale) }

    /** Các ứng dụng đang mở trên desktop. Có gọi IPC nên không chạy trên Main Thread. */
    fun tasks(): List<DesktopTask> =
        controller?.remoteQuery { it.listTasks() }?.getOrNull()?.let(DesktopTask::decode).orEmpty()

    /** Trả về chuỗi rỗng khi làm được, ngược lại là lý do. Có gọi IPC nên không chạy trên Main Thread. */
    fun taskAction(taskId: Int, action: DesktopTaskAction): String {
        val target = controller ?: return "DeX chưa chạy."
        return target.remoteControl { it.runTaskAction(taskId, action.code) }.exceptionOrNull()?.message.orEmpty()
    }

    /** Trả về `false` ngay khi DeX chưa chạy, để nơi gọi dùng cách khác. */
    private fun send(onDone: ((Boolean) -> Unit)? = null, command: (IDesktop) -> String): Boolean {
        val target = controller ?: return false
        if (!isRunning) return false
        worker.execute {
            val ok = target.remoteControl(command).isSuccess
            onDone?.invoke(ok)
        }
        return true
    }
}
