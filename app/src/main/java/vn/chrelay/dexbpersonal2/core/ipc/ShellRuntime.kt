package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint

/** Bù những thứ Android chỉ chuẩn bị cho ứng dụng thường, để dịch vụ hệ thống dùng được từ tiến trình UID 2000. */
@SuppressLint("PrivateApi")
internal object ShellRuntime {
    private const val SHARED_MEMORY = "com.android.internal.os.ApplicationSharedMemory"

    /**
     * Từ Android 16, một số dịch vụ (khóa màn hình...) đọc vùng nhớ chung mà hệ thống chỉ gắn khi ứng dụng khởi động; thiếu nó
     * thì ném "ApplicationSharedMemory not initialized". Vùng nhớ riêng còn trống nghĩa là "chưa có bản lưu tạm", nên mọi
     * câu hỏi vẫn đi thẳng tới hệ thống. Trả về lỗi để ghi nhật ký, `null` khi ổn hoặc máy không cần.
     */
    fun prepare(className: String = SHARED_MEMORY): Throwable? {
        val type = runCatching { Class.forName(className) }.getOrNull() ?: return null
        return runCatching {
            val current = type.getDeclaredField("sInstance").apply { isAccessible = true }.get(null)
            if (current == null) type.getMethod("setInstance", type).invoke(null, type.getMethod("create").invoke(null))
        }.exceptionOrNull()
    }
}
