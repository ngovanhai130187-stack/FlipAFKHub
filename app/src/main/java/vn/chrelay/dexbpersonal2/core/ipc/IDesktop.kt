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

            fun asInterface(binder: IBinder?): IDesktop? {
                if (binder == null) return null
                val local = binder.queryLocalInterface(DESCRIPTOR)
                return if (local is IDesktop) local else Proxy(binder)
            }
        }
    }
}
