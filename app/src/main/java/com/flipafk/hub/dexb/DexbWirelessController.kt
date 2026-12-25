package com.flipafk.hub.dexb

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.Keep

/**
 * Điểm vào `/system/bin/app_process` chạy với đặc quyền `UID 2000 (com.android.shell)` qua Local Wireless ADB:
 * Khởi tạo `DexbDesktopService` rồi gửi Binder về Pixdesk thông qua `DexbWirelessProvider` (ContentProvider.call)
 * — sao chép 100% cơ chế `WirelessController.java` trong DexB Cá Nhân 1.6 (KHÔNG cần cài Shizuku!).
 */
@Keep
class DexbWirelessController {

    companion object {
        private const val TAG = "PixdeskDexbWireless"
        const val AUTHORITY = "com.flipafk.hub.dexb.wireless"
        private val TOKEN_REGEX = Regex("[0-9a-f]{32}")

        @Keep
        @JvmStatic
        @SuppressLint("PrivateApi")
        fun main(args: Array<String>) {
            if (args.size != 1 || !TOKEN_REGEX.matches(args[0])) {
                return
            }
            try {
                Looper.prepareMainLooper()
                val activityThreadClass = Class.forName("android.app.ActivityThread")
                val systemMain = activityThreadClass.getMethod("systemMain").invoke(null)
                val systemContext = activityThreadClass.getMethod("getSystemContext").invoke(systemMain) as Context
                val shellContext = systemContext.createPackageContext("com.android.shell", 0)

                val service = DexbDesktopService(shellContext)
                if (!attach(args[0], service)) {
                    System.exit(0)
                    return
                }
                Log.i(TAG, "Local desktop controller connected")
                Looper.loop()
            } catch (t: Throwable) {
                Log.e(TAG, "Local desktop controller stopped", t)
            } finally {
                System.exit(0)
            }
        }

        @SuppressLint("PrivateApi")
        @Throws(Exception::class)
        private fun attach(token: String, service: DexbDesktopService): Boolean {
            val uid = Process.myUid()
            if (uid != 2000) return false

            val amClass = Class.forName("android.app.ActivityManager")
            val currentUser = amClass.getMethod("getCurrentUser").invoke(null) as Int
            val iamClass = Class.forName("android.app.IActivityManager")
            val am = amClass.getMethod("getService").invoke(null)!!
            val holderToken = Binder()

            val getProvider = iamClass.getMethod(
                "getContentProviderExternal",
                String::class.java,
                Int::class.javaPrimitiveType,
                IBinder::class.java,
                String::class.java
            )
            val holder = getProvider.invoke(am, AUTHORITY, currentUser, holderToken, "PixdeskDexB")
                ?: return false

            try {
                val provider = holder.javaClass.getField("provider").get(holder)!!
                val extras = Bundle().apply {
                    putBinder("desktop", service)
                }
                val icpClass = Class.forName("android.content.IContentProvider")
                val result: Bundle? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val attribution = AttributionSource.Builder(uid)
                        .setPackageName("com.android.shell")
                        .build()
                    val callMethod = icpClass.getMethod(
                        "call",
                        AttributionSource::class.java,
                        String::class.java,
                        String::class.java,
                        String::class.java,
                        Bundle::class.java
                    )
                    callMethod.invoke(provider, attribution, AUTHORITY, "attach", token, extras) as? Bundle
                } else {
                    val callMethod = icpClass.getMethod(
                        "call",
                        String::class.java,
                        String::class.java,
                        String::class.java,
                        String::class.java,
                        Bundle::class.java
                    )
                    callMethod.invoke(provider, "com.android.shell", AUTHORITY, "attach", token, extras) as? Bundle
                }
                return result?.getBoolean("ok", false) == true
            } finally {
                try {
                    val removeProvider = iamClass.getMethod(
                        "removeContentProviderExternalAsUser",
                        String::class.java,
                        IBinder::class.java,
                        Int::class.javaPrimitiveType
                    )
                    removeProvider.invoke(am, AUTHORITY, holderToken, currentUser)
                } catch (_: Exception) {
                }
            }
        }
    }
}
