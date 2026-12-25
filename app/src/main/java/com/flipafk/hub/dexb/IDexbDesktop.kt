package com.flipafk.hub.dexb

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import android.os.RemoteException
import android.view.Surface

/**
 * Giao diện IPC Binder điều khiển Samsung One UI Desktop chạy dưới đặc quyền UID 2000 (com.android.shell)
 * qua Local Wireless ADB (`app_process`) hoặc Shizuku UserService — sao chép nguyên bản kiến trúc DexB Cá Nhân 1.6.
 */
interface IDexbDesktop : IInterface {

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

    abstract class Stub : Binder(), IDexbDesktop {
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
                    val displayId = data.readInt()
                    val result = mode(displayId)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_openDesktop -> {
                    val displayId = data.readInt()
                    val result = openDesktop(displayId)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_restoreDisplay -> {
                    val displayId = data.readInt()
                    val result = restoreDisplay(displayId)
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
                    val outputId = data.readInt()
                    closePresentation(outputId)
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_attachOwner -> {
                    val owner = data.readStrongBinder()
                    attachOwner(owner)
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_endSession -> {
                    endSession()
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_setSoftKeyboard -> {
                    val enabled = data.readInt() != 0
                    val result = setSoftKeyboard(enabled)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                TRANSACTION_setPhoneScreenOff -> {
                    val off = data.readInt() != 0
                    val result = setPhoneScreenOff(off)
                    reply?.writeNoException()
                    reply?.writeString(result)
                    return true
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
        }

        private class Proxy(private val remote: IBinder) : IDexbDesktop {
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

            override fun mode(displayId: Int): String {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeInt(displayId)
                    remote.transact(TRANSACTION_mode, data, reply, 0)
                    reply.readException()
                    reply.readString().orEmpty()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun openDesktop(displayId: Int): String {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeInt(displayId)
                    remote.transact(TRANSACTION_openDesktop, data, reply, 0)
                    reply.readException()
                    reply.readString().orEmpty()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun restoreDisplay(displayId: Int): String {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeInt(displayId)
                    remote.transact(TRANSACTION_restoreDisplay, data, reply, 0)
                    reply.readException()
                    reply.readString().orEmpty()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun present(outputId: Int, surface: Surface?, width: Int, height: Int, dpi: Int): String {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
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
                    remote.transact(TRANSACTION_present, data, reply, 0)
                    reply.readException()
                    reply.readString().orEmpty()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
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

            override fun setSoftKeyboard(enabled: Boolean): String {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeInt(if (enabled) 1 else 0)
                    remote.transact(TRANSACTION_setSoftKeyboard, data, reply, 0)
                    reply.readException()
                    reply.readString().orEmpty()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            override fun setPhoneScreenOff(off: Boolean): String {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                return try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    data.writeInt(if (off) 1 else 0)
                    remote.transact(TRANSACTION_setPhoneScreenOff, data, reply, 0)
                    reply.readException()
                    reply.readString().orEmpty()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }
        }

        companion object {
            const val DESCRIPTOR = "com.flipafk.hub.dexb.IDexbDesktop"
            const val TRANSACTION_destroy = 16777115 // 0xffff9b (Shizuku standard destroy transaction)
            const val TRANSACTION_mode = 2
            const val TRANSACTION_openDesktop = 3
            const val TRANSACTION_restoreDisplay = 4
            const val TRANSACTION_present = 5
            const val TRANSACTION_closePresentation = 6
            const val TRANSACTION_attachOwner = 7
            const val TRANSACTION_endSession = 8
            const val TRANSACTION_setSoftKeyboard = 9
            const val TRANSACTION_setPhoneScreenOff = 10

            fun asInterface(obj: IBinder?): IDexbDesktop? {
                if (obj == null) return null
                val iin = obj.queryLocalInterface(DESCRIPTOR)
                if (iin is IDexbDesktop) return iin
                return Proxy(obj)
            }
        }
    }
}
