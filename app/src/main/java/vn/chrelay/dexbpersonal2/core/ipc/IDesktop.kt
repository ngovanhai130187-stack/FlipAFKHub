package vn.chrelay.dexbpersonal2.core.ipc

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import android.os.RemoteException
import android.view.Surface
import androidx.annotation.Keep

/**
 * Giao diện IPC Binder sạch giữa ứng dụng DexB Personal 2.0 và tiến trình đặc quyền UID 2000 (com.android.shell)
 * qua Local Wireless ADB (`app_process`) hoặc Shizuku UserService.
 */
@Keep
interface IDesktop : IInterface {

    @Throws(RemoteException::class)
    fun destroy()

    @Throws(RemoteException::class)
    fun mode(displayId: Int): String

    @Throws(RemoteException::class)
    fun openDesktop(displayId: Int): String

    @Throws(RemoteException::class)
    fun restoreDisplay(displayId: Int): String

    @Throws(RemoteException::class)
    fun present(outputId: Int, surface: Surface?, width: Int, height: Int, dpi: Int): String

    @Throws(RemoteException::class)
    fun closePresentation(outputId: Int)

    @Throws(RemoteException::class)
    fun attachOwner(owner: IBinder?)

    @Throws(RemoteException::class)
    fun endSession()

    @Throws(RemoteException::class)
    fun setSoftKeyboard(enabled: Boolean): String

    @Throws(RemoteException::class)
    fun setPhoneScreenOff(off: Boolean): String

    @Throws(RemoteException::class)
    fun getDiagnostics(displayId: Int): String

    @Throws(RemoteException::class)
    fun setDisplayScale(displayId: Int, width: Int, height: Int, dpi: Int): String

    /** Các lệnh điều khiển từ xa trả về chuỗi rỗng khi thành công, ngược lại là lý do lỗi. */
    @Throws(RemoteException::class)
    fun sendPointer(kind: Int, xNorm: Float, yNorm: Float, scrollX: Float, scrollY: Float): String

    @Throws(RemoteException::class)
    fun sendKey(keyCode: Int): String

    @Throws(RemoteException::class)
    fun sendText(text: String): String

    @Throws(RemoteException::class)
    fun launchApp(component: String, fullscreen: Boolean): String

    /** Mở desktop trên màn ảo ngay, bỏ qua bước thử trực tiếp trên màn rời. */
    @Throws(RemoteException::class)
    fun openVirtualDesktop(displayId: Int): String

    /** Nhật ký từng bước mở DeX, dùng để gửi khi báo lỗi. */
    @Throws(RemoteException::class)
    fun getSessionLog(): String

    /** Xoay riêng màn rời (0/90/180/270). Trả về chuỗi rỗng nếu đã xoay thật, ngược lại là lý do. */
    @Throws(RemoteException::class)
    fun setOutputRotation(displayId: Int, degrees: Int): String

    /** Hiện hoặc ẩn con trỏ của bàn di trên màn rời. Trả về chuỗi rỗng nếu được, ngược lại là lý do. */
    @Throws(RemoteException::class)
    fun setPointerVisible(visible: Boolean, scale: Float): String

    /** Áp dụng [DesktopSessionOptions] cho phiên đang chạy và các phiên sau. */
    @Throws(RemoteException::class)
    fun setSessionOptions(options: String): String

    /** [Stub.INPUT_ROUTED] khi chuột rời đã đi thẳng vào desktop, chuỗi rỗng khi chưa. */
    @Throws(RemoteException::class)
    fun inputState(): String

    /**
     * Chia desktop thành [count] ô (2 đến 4) và giữ như vậy khi mở thêm ứng dụng; 0 là thôi chia.
     * Trả về chuỗi rỗng khi làm được.
     */
    @Throws(RemoteException::class)
    fun arrangeWindows(count: Int): String

    /** Đặt cửa sổ [taskId] vào khung cho trước, dùng khi kéo cửa sổ. */
    @Throws(RemoteException::class)
    fun moveWindow(taskId: Int, left: Int, top: Int, right: Int, bottom: Int): String

    /**
     * Cho ba nút điều hướng có sẵn của One UI hoạt động trên desktop. Trả về khung của chúng "trái trên phải dưới"
     * khi đang chạy, chuỗi rỗng khi chưa hoặc không làm được.
     */
    @Throws(RemoteException::class)
    fun coverNavKeys(wanted: Boolean): String

    /** Danh sách ứng dụng đang mở, đọc bằng [DesktopTask.decode]. */
    @Throws(RemoteException::class)
    fun listTasks(): String

    /** [action] là mã của [DesktopTaskAction]; [taskId] có thể là [DesktopTask.TOP]. */
    @Throws(RemoteException::class)
    fun runTaskAction(taskId: Int, action: Int): String

    /** Chạy một lệnh shell dưới UID 2000 và trả về đầu ra (tối đa 32 KB). */
    @Throws(RemoteException::class)
    fun exec(command: String): String

    /** Bật/tắt Điểm truy cập di động và chờ kết quả thật. Trả về "OK" hoặc lý do lỗi. */
    @Throws(RemoteException::class)
    fun setHotspot(enabled: Boolean): String

    /** Vẽ desktop nhẹ hơn trên TV không dây. Có hiệu lực từ lần mở DeX sau. */
    @Throws(RemoteException::class)
    fun setSmoothWireless(enabled: Boolean)

    @Keep
    abstract class Stub : Binder(), IDesktop {
        init {
            attachInterface(this, DESCRIPTOR)
        }

        override fun asBinder(): IBinder = this

        @Throws(RemoteException::class)
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) {
                data.enforceInterface(DESCRIPTOR)
            }
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESCRIPTOR)
                return true
            }
            when (code) {
                TRANSACTION_destroy -> {
                    destroy()
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_mode -> {
                    val result = mode(data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_openDesktop -> {
                    val result = openDesktop(data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_restoreDisplay -> {
                    val result = restoreDisplay(data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_present -> {
                    val outputId = data.readInt()
                    val surface = if (data.readInt() != 0) Surface.CREATOR.createFromParcel(data) else null
                    val width = data.readInt()
                    val height = data.readInt()
                    val dpi = data.readInt()
                    val result = present(outputId, surface, width, height, dpi)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_closePresentation -> {
                    closePresentation(data.readInt())
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_attachOwner -> {
                    attachOwner(data.readStrongBinder())
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_endSession -> {
                    endSession()
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_setSoftKeyboard -> {
                    val result = setSoftKeyboard(data.readInt() != 0)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setPhoneScreenOff -> {
                    val result = setPhoneScreenOff(data.readInt() != 0)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_getDiagnostics -> {
                    val result = getDiagnostics(data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setDisplayScale -> {
                    val displayId = data.readInt()
                    val width = data.readInt()
                    val height = data.readInt()
                    val dpi = data.readInt()
                    val result = setDisplayScale(displayId, width, height, dpi)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_sendPointer -> {
                    val result = sendPointer(
                        data.readInt(), data.readFloat(), data.readFloat(), data.readFloat(), data.readFloat()
                    )
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_sendKey -> {
                    val result = sendKey(data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_sendText -> {
                    val result = sendText(data.readString().orEmpty())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_launchApp -> {
                    val result = launchApp(data.readString().orEmpty(), data.readInt() != 0)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_openVirtualDesktop -> {
                    val result = openVirtualDesktop(data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_getSessionLog -> {
                    val result = getSessionLog()
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setOutputRotation -> {
                    val displayId = data.readInt()
                    val degrees = data.readInt()
                    val result = setOutputRotation(displayId, degrees)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setPointerVisible -> {
                    val result = setPointerVisible(data.readInt() != 0, data.readFloat())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setSessionOptions -> {
                    val result = setSessionOptions(data.readString().orEmpty())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_arrangeWindows -> {
                    val result = arrangeWindows(data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_moveWindow -> {
                    val result = moveWindow(data.readInt(), data.readInt(), data.readInt(), data.readInt(), data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_coverNavKeys -> {
                    val result = coverNavKeys(data.readInt() != 0)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_inputState -> {
                    val result = inputState()
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_listTasks -> {
                    val result = listTasks()
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_runTaskAction -> {
                    val result = runTaskAction(data.readInt(), data.readInt())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_exec -> {
                    val result = exec(data.readString().orEmpty())
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setHotspot -> {
                    val result = setHotspot(data.readInt() != 0)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setSmoothWireless -> {
                    setSmoothWireless(data.readInt() != 0)
                    reply?.writeNoException()
                    return true
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
        }

        private class Proxy(private val remote: IBinder) : IDesktop {
            override fun asBinder(): IBinder = remote

            override fun destroy() {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    remote.transact(TRANSACTION_destroy, data, reply, 0)
                    reply.readException()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun mode(displayId: Int): String = transactString(TRANSACTION_mode) {
                it.writeInt(displayId)
            }

            override fun openDesktop(displayId: Int): String = transactString(TRANSACTION_openDesktop) {
                it.writeInt(displayId)
            }

            override fun restoreDisplay(displayId: Int): String = transactString(TRANSACTION_restoreDisplay) {
                it.writeInt(displayId)
            }

            override fun present(outputId: Int, surface: Surface?, width: Int, height: Int, dpi: Int): String =
                transactString(TRANSACTION_present) { data ->
                    data.writeInt(outputId)
                    if (surface != null) {
                        data.writeInt(1)
                        surface.writeToParcel(data, 0)
                    } else {
                        data.writeInt(0)
                    }
                    data.writeInt(width)
                    data.writeInt(height)
                    data.writeInt(dpi)
                }

            override fun closePresentation(outputId: Int) {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeInt(outputId)
                    remote.transact(TRANSACTION_closePresentation, data, reply, 0)
                    reply.readException()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun attachOwner(owner: IBinder?) {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeStrongBinder(owner)
                    remote.transact(TRANSACTION_attachOwner, data, reply, 0)
                    reply.readException()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun endSession() {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    remote.transact(TRANSACTION_endSession, data, reply, 0)
                    reply.readException()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun setSoftKeyboard(enabled: Boolean): String = transactString(TRANSACTION_setSoftKeyboard) {
                it.writeInt(if (enabled) 1 else 0)
            }

            override fun setPhoneScreenOff(off: Boolean): String = transactString(TRANSACTION_setPhoneScreenOff) {
                it.writeInt(if (off) 1 else 0)
            }

            override fun getDiagnostics(displayId: Int): String = transactString(TRANSACTION_getDiagnostics) {
                it.writeInt(displayId)
            }

            override fun setDisplayScale(displayId: Int, width: Int, height: Int, dpi: Int): String =
                transactString(TRANSACTION_setDisplayScale) {
                    it.writeInt(displayId)
                    it.writeInt(width)
                    it.writeInt(height)
                    it.writeInt(dpi)
                }

            override fun sendPointer(kind: Int, xNorm: Float, yNorm: Float, scrollX: Float, scrollY: Float): String =
                transactString(TRANSACTION_sendPointer) {
                    it.writeInt(kind)
                    it.writeFloat(xNorm)
                    it.writeFloat(yNorm)
                    it.writeFloat(scrollX)
                    it.writeFloat(scrollY)
                }

            override fun sendKey(keyCode: Int): String = transactString(TRANSACTION_sendKey) {
                it.writeInt(keyCode)
            }

            override fun sendText(text: String): String = transactString(TRANSACTION_sendText) {
                it.writeString(text)
            }

            override fun launchApp(component: String, fullscreen: Boolean): String =
                transactString(TRANSACTION_launchApp) {
                    it.writeString(component)
                    it.writeInt(if (fullscreen) 1 else 0)
                }

            override fun openVirtualDesktop(displayId: Int): String = transactString(TRANSACTION_openVirtualDesktop) {
                it.writeInt(displayId)
            }

            override fun getSessionLog(): String = transactString(TRANSACTION_getSessionLog) { }

            override fun setOutputRotation(displayId: Int, degrees: Int): String =
                transactString(TRANSACTION_setOutputRotation) {
                    it.writeInt(displayId)
                    it.writeInt(degrees)
                }

            override fun setPointerVisible(visible: Boolean, scale: Float): String =
                transactString(TRANSACTION_setPointerVisible) {
                    it.writeInt(if (visible) 1 else 0)
                    it.writeFloat(scale)
                }

            override fun setSessionOptions(options: String): String = transactString(TRANSACTION_setSessionOptions) {
                it.writeString(options)
            }

            override fun inputState(): String = transactString(TRANSACTION_inputState) { }

            override fun arrangeWindows(count: Int): String = transactString(TRANSACTION_arrangeWindows) { it.writeInt(count) }

            override fun moveWindow(taskId: Int, left: Int, top: Int, right: Int, bottom: Int): String =
                transactString(TRANSACTION_moveWindow) { data ->
                    intArrayOf(taskId, left, top, right, bottom).forEach(data::writeInt)
                }

            override fun coverNavKeys(wanted: Boolean): String =
                transactString(TRANSACTION_coverNavKeys) { it.writeInt(if (wanted) 1 else 0) }

            override fun listTasks(): String = transactString(TRANSACTION_listTasks) { }

            override fun runTaskAction(taskId: Int, action: Int): String = transactString(TRANSACTION_runTaskAction) {
                it.writeInt(taskId)
                it.writeInt(action)
            }

            override fun exec(command: String): String = transactString(TRANSACTION_exec) {
                it.writeString(command)
            }

            override fun setHotspot(enabled: Boolean): String = transactString(TRANSACTION_setHotspot) {
                it.writeInt(if (enabled) 1 else 0)
            }

            override fun setSmoothWireless(enabled: Boolean) {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeInt(if (enabled) 1 else 0)
                    remote.transact(TRANSACTION_setSmoothWireless, data, reply, 0)
                    reply.readException()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            private fun transactString(code: Int, writeArgs: (Parcel) -> Unit): String {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    writeArgs(data)
                    remote.transact(code, data, reply, 0)
                    reply.readException()
                    reply.readString().orEmpty()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }
        }

        companion object {
            const val DESCRIPTOR = "vn.chrelay.dexbpersonal2.core.ipc.IDesktop"
            const val TRANSACTION_destroy = 16777115 // 0xffff9b — Shizuku standard destroy code
            const val TRANSACTION_mode = 2
            const val TRANSACTION_openDesktop = 3
            const val TRANSACTION_restoreDisplay = 4
            const val TRANSACTION_present = 5
            const val TRANSACTION_closePresentation = 6
            const val TRANSACTION_attachOwner = 7
            const val TRANSACTION_endSession = 8
            const val TRANSACTION_setSoftKeyboard = 9
            const val TRANSACTION_setPhoneScreenOff = 10
            const val TRANSACTION_getDiagnostics = 11
            const val TRANSACTION_setDisplayScale = 12
            const val TRANSACTION_sendPointer = 13
            const val TRANSACTION_sendKey = 14
            const val TRANSACTION_sendText = 15
            const val TRANSACTION_launchApp = 16
            const val TRANSACTION_openVirtualDesktop = 17
            const val TRANSACTION_getSessionLog = 18
            const val TRANSACTION_setOutputRotation = 19
            const val TRANSACTION_setPointerVisible = 20
            const val TRANSACTION_listTasks = 21
            const val TRANSACTION_runTaskAction = 22
            const val TRANSACTION_exec = 23
            const val TRANSACTION_setHotspot = 24
            const val TRANSACTION_setSmoothWireless = 25
            const val TRANSACTION_setSessionOptions = 26
            const val TRANSACTION_inputState = 27
            const val TRANSACTION_arrangeWindows = 28
            const val TRANSACTION_moveWindow = 29
            const val TRANSACTION_coverNavKeys = 30
            const val INPUT_ROUTED = "routed"

            const val HOTSPOT_OK = "OK"

            fun asInterface(binder: IBinder?): IDesktop? {
                if (binder == null) return null
                val local = binder.queryLocalInterface(DESCRIPTOR)
                return if (local is IDesktop) local else Proxy(binder)
            }
        }
    }
}
