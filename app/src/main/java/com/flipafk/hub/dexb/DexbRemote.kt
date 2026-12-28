package com.flipafk.hub.dexb

import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTaskAction
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.ipc.PixelBox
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

    /** Nhấp, kéo, thả. Các lần di còn chờ được gửi trước, nên điểm nhấp và kéo luôn đúng chỗ con trỏ đang đứng. */
    fun pointer(kind: RemoteInputKind, x: Float, y: Float): Boolean {
        val held = pendingMove.getAndSet(null)
        val wheel = pendingScroll.getAndSet(null)
        return send { desktop ->
            held?.let { desktop.send(it) }
            wheel?.let { desktop.send(it) }
            desktop.sendPointer(kind.code, x, y, 0f, 0f)
        }
    }

    private class Move(val x: Float, val y: Float, val dragging: Boolean)
    private class Scroll(val x: Float, val y: Float, val dx: Float, val dy: Float)

    private val pendingMove = AtomicReference<Move?>()
    private val pendingScroll = AtomicReference<Scroll?>()

    private fun IDesktop.send(move: Move): String {
        val kind = if (move.dragging) RemoteInputKind.DRAG_MOVE else RemoteInputKind.MOVE
        return sendPointer(kind.code, move.x, move.y, 0f, 0f)
    }

    private fun IDesktop.send(scroll: Scroll): String =
        sendPointer(RemoteInputKind.SCROLL.code, scroll.x, scroll.y, scroll.dx, scroll.dy)

    /** Cuộn. Các nấc tới trong lúc lệnh trước chưa xong được cộng dồn, để trang không cuộn tiếp sau khi đã nhấc tay. */
    fun scroll(x: Float, y: Float, dx: Float, dy: Float): Boolean {
        if (!isRunning) return false
        while (true) {
            val before = pendingScroll.get()
            if (!pendingScroll.compareAndSet(before, Scroll(x, y, (before?.dx ?: 0f) + dx, (before?.dy ?: 0f) + dy))) continue
            if (before != null) return true
            return send { desktop -> pendingScroll.getAndSet(null)?.let { desktop.send(it) } ?: "" }
        }
    }

    /** Hỏi xem chuột rời đã đi thẳng vào desktop chưa; `null` khi chưa hỏi được. Có gọi IPC nên không chạy trên Main Thread. */
    fun mouseRouted(): Boolean? =
        controller?.remoteQuery { it.inputState() }?.getOrNull()?.let { it == IDesktop.Stub.INPUT_ROUTED }

    /**
     * Di con trỏ. Ngón tay sinh sự kiện nhanh hơn IPC nên chỉ vị trí mới nhất được gửi, để con trỏ không bị trễ dần.
     */
    fun move(x: Float, y: Float, dragging: Boolean): Boolean {
        if (!isRunning) return false
        if (pendingMove.getAndSet(Move(x, y, dragging)) != null) return true
        return send { desktop ->
            pendingMove.getAndSet(null)?.let { desktop.send(it) } ?: ""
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

    /** Chia desktop thành [count] ô, 0 là thôi chia. Trả về chuỗi rỗng khi làm được. Không chạy trên Main Thread. */
    fun arrange(count: Int): String {
        val target = controller ?: return "DeX chưa chạy."
        target.remoteControl { it.arrangeWindows(count) }.exceptionOrNull()?.message?.let { return it }
        if (count < 2) return ""
        val open = tasks().size
        return if (open >= count) "" else "Mới có $open ứng dụng đang mở. Mở thêm, Pixdesk sẽ xếp vào ô còn trống."
    }

    /**
     * Cho ba nút có sẵn của One UI hoạt động trên desktop; trả về khung của chúng khi đang chạy.
     * Có gọi IPC nên không chạy trên Main Thread.
     */
    fun coverNavKeys(wanted: Boolean): PixelBox? {
        val parts = controller?.remoteQuery { it.coverNavKeys(wanted) }?.getOrNull()?.split(' ')?.mapNotNull { it.toIntOrNull() }
        return parts?.takeIf { it.size == 4 }?.let { PixelBox(it[0], it[1], it[2], it[3]) }
    }

    /** Đặt cửa sổ vào khung mới. Không chạy trên Main Thread. */
    fun moveWindow(taskId: Int, box: PixelBox): String {
        val target = controller ?: return "DeX chưa chạy."
        return target.remoteControl { it.moveWindow(taskId, box.left, box.top, box.right, box.bottom) }
            .exceptionOrNull()?.message.orEmpty()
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
