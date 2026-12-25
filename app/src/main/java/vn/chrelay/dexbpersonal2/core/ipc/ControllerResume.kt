package vn.chrelay.dexbpersonal2.core.ipc

import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** Yêu cầu nối lại mà ứng dụng gửi cho bộ điều khiển đang chạy sẵn. */
data class ResumeRequest(val secret: String, val token: String, val apkPath: String) {

    fun encode(): String = "$secret $token $apkPath"

    companion object {
        fun decode(line: String?): ResumeRequest? {
            val parts = line?.trim()?.split(' ', limit = 3) ?: return null
            if (parts.size != 3) return null
            val (secret, token, apkPath) = parts
            return ResumeRequest(secret, token, apkPath).takeIf {
                ShellDesktopProtocol.isValidToken(secret) && ShellDesktopProtocol.isValidToken(token) &&
                    ShellDesktopProtocol.isValidApkPath(apkPath)
            }
        }
    }
}

/**
 * Cho ứng dụng nối lại với bộ điều khiển UID 2000 còn sống mà không cần ADB hay Wi-Fi.
 *
 * Bộ điều khiển chỉ mất khi khởi động lại máy. Khi Pixdesk bị đóng hoặc được cập nhật, tiến trình mới của ứng dụng
 * gọi vào cổng nội bộ này kèm mã bí mật chỉ hai bên biết, rồi nhận lại Binder qua ContentProvider như lần đầu.
 */
class ControllerResumeServer(private val secret: String, private val onRequest: (ResumeRequest) -> Boolean) {

    private val server = ServerSocket(0, 4, InetAddress.getByAddress(LOOPBACK))
    val port: Int get() = server.localPort

    fun start() {
        Thread({
            while (!server.isClosed) {
                runCatching { server.accept().use(::serve) }.onFailure { Log.w(TAG, "Resume request failed", it) }
            }
        }, "pixdesk-resume").apply { isDaemon = true }.start()
    }

    fun close() {
        runCatching { server.close() }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 3_000
        val request = ResumeRequest.decode(socket.getInputStream().bufferedReader().readLine())
        val accepted = !server.isClosed && request?.secret == secret && onRequest(request)
        socket.getOutputStream().run { write(if (accepted) "OK\n".toByteArray() else "NO\n".toByteArray()); flush() }
    }

    companion object {
        private const val TAG = "PixdeskResume"
        private val LOOPBACK = byteArrayOf(127, 0, 0, 1)

        /** Gọi từ ứng dụng. `true` khi bộ điều khiển đã nhận yêu cầu và sẽ gửi Binder. */
        fun request(port: Int, request: ResumeRequest): Boolean = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getByAddress(LOOPBACK), port), 500)
                socket.soTimeout = 8_000
                socket.getOutputStream().run { write((request.encode() + "\n").toByteArray()); flush() }
                socket.getInputStream().bufferedReader().readLine() == "OK"
            }
        }.getOrDefault(false)
    }
}

/** Lệnh khởi chạy bộ điều khiển, dùng cho cả lần đầu qua ADB và lần tự thay bằng bản mới sau khi cập nhật. */
object ControllerLaunch {

    /**
     * Bỏ qua SIGHUP để không tắt theo luồng ADB, và rời nhóm tiến trình của adbd vì Android dọn cả nhóm đó
     * khi Gỡ lỗi không dây tắt lúc mất Wi-Fi.
     */
    fun command(apkPath: String, token: String, authority: String, secret: String): String =
        "trap '' HUP; for g in /sys/fs/cgroup/cgroup.procs /dev/cg2_bpf/cgroup.procs /acct/cgroup.procs; " +
            "do echo \$\$ > \$g; done 2>/dev/null; " +
            "export CLASSPATH='$apkPath' && exec /system/bin/app_process /system/bin " +
            "--nice-name=dexb2-shell-desktop ${WirelessShellBootstrap::class.java.name} $token $authority $secret 2>&1"
}
