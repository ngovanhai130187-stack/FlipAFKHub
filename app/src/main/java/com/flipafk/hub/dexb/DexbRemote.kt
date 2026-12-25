package com.flipafk.hub.dexb

import android.view.Display
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.ipc.RemoteInputKind
import java.util.concurrent.Executors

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

    fun key(keyCode: Int, onDone: ((Boolean) -> Unit)? = null): Boolean = send(onDone) { it.sendKey(keyCode) }

    fun text(value: String): Boolean = send { it.sendText(value) }

    fun pointer(kind: RemoteInputKind, x: Float, y: Float, scrollX: Float = 0f, scrollY: Float = 0f): Boolean =
        send { it.sendPointer(kind.code, x, y, scrollX, scrollY) }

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
