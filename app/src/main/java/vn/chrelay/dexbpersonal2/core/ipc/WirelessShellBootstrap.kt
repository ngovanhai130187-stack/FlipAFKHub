package vn.chrelay.dexbpersonal2.core.ipc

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
 * Điểm vào `/system/bin/app_process` chạy dưới đặc quyền `UID 2000 (com.android.shell)` của **DexB Personal 2.0**:
 * Khởi tạo `ShellDesktopService` rồi gửi Binder ngược về ứng dụng thông qua `WirelessBinderProvider`
 * với token phiên 32 ký tự hex dùng 1 lần.
 */
@Keep
class WirelessShellBootstrap {

    companion object {
        private const val TAG = "Dexb2ShellBootstrap"
        const val DEFAULT_AUTHORITY = "com.flipafk.hub.dexb2.wireless"

        @Keep
        @JvmStatic
        @SuppressLint("PrivateApi")
        fun main(args: Array<String>) {
            if (args.isEmpty() || !ShellDesktopProtocol.isValidToken(args[0])) {
                System.err.println("DEXB2_ERR:INVALID_TOKEN")
                return
            }
            val authority = args.getOrNull(1)?.takeIf { it.isNotBlank() } ?: DEFAULT_AUTHORITY
            try {
                Looper.prepareMainLooper()
                val activityThreadClass = Class.forName("android.app.ActivityThread")
                val systemMain = activityThreadClass.getMethod("systemMain").invoke(null)
                val systemContext = activityThreadClass.getMethod("getSystemContext").invoke(systemMain) as Context
                val shellContext = systemContext.createPackageContext("com.android.shell", 0)

                val service = ShellDesktopService(shellContext)
                val resumeServer = args.getOrNull(2)?.takeIf(ShellDesktopProtocol::isValidToken)?.let { secret ->
                    openResumeServer(secret, authority, service)
                }
                service.outlivesOwner = resumeServer != null
                if (!attachToProvider(authority, args[0], service, resumeServer?.port ?: 0)) {
                    System.err.println("DEXB2_ERR:ATTACH_REJECTED:$authority")
                    System.exit(2)
                    return
                }
                println("DEXB2_OK:ATTACHED:uid=${Process.myUid()}:pid=${Process.myPid()}")
                Log.i(TAG, "DexB Personal 2.0 UID 2000 controller attached to $authority")
                Looper.loop()
            } catch (t: Throwable) {
                System.err.println("DEXB2_ERR:${t.javaClass.simpleName}:${t.message}")
                Log.e(TAG, "DexB Personal 2.0 shell controller stopped", t)
            } finally {
                System.exit(0)
            }
        }

        private fun openResumeServer(
            secret: String,
            authority: String,
            service: ShellDesktopService
        ): ControllerResumeServer? = runCatching {
            val ownApk = System.getenv("CLASSPATH").orEmpty()
            lateinit var server: ControllerResumeServer
            server = ControllerResumeServer(secret) { request ->
                if (request.apkPath == ownApk) {
                    attachToProvider(authority, request.token, service, server.port)
                } else {
                    // Pixdesk vừa được cập nhật: thay mình bằng bộ điều khiển của bản mới.
                    server.close()
                    val command = ControllerLaunch.command(request.apkPath, request.token, authority, secret)
                    ProcessBuilder("/system/bin/sh", "-c", "($command) </dev/null >/dev/null 2>&1 &").start().waitFor()
                    Thread {
                        Thread.sleep(300L)
                        service.destroy()
                    }.start()
                    true
                }
            }
            server.also { it.start() }
        }.onFailure { Log.w(TAG, "Cannot open resume port", it) }.getOrNull()

        @SuppressLint("PrivateApi")
        @Throws(Exception::class)
        private fun attachToProvider(
            authority: String,
            token: String,
            service: ShellDesktopService,
            resumePort: Int
        ): Boolean {
            val uid = Process.myUid()
            if (uid != 2000) {
                System.err.println("DEXB2_ERR:WRONG_UID:$uid")
                return false
            }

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
            val holder = getProvider.invoke(am, authority, currentUser, holderToken, "DexBPersonal2")
                ?: return false

            try {
                val provider = holder.javaClass.getField("provider").get(holder)!!
                val extras = Bundle().apply {
                    putBinder("desktop", service)
                    putInt(WirelessBinderProvider.EXTRA_RESUME_PORT, resumePort)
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
                    callMethod.invoke(provider, attribution, authority, "attach", token, extras) as? Bundle
                } else {
                    val callMethod = icpClass.getMethod(
                        "call",
                        String::class.java,
                        String::class.java,
                        String::class.java,
                        String::class.java,
                        Bundle::class.java
                    )
                    callMethod.invoke(provider, "com.android.shell", authority, "attach", token, extras) as? Bundle
                }
                return result?.getBoolean("ok", false) == true
            } finally {
                runCatching {
                    val removeProvider = iamClass.getMethod(
                        "removeContentProviderExternalAsUser",
                        String::class.java,
                        IBinder::class.java,
                        Int::class.javaPrimitiveType
                    )
                    removeProvider.invoke(am, authority, holderToken, currentUser)
                }
            }
        }
    }
}
