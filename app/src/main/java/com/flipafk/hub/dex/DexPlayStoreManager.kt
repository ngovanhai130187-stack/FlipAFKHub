package com.flipafk.hub.dex

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DexPlayStoreApp(
    val packageName: String,
    val name: String,
    val category: String,
    val description: String,
    val badge: String
)

data class PlayStoreInstallState(
    val pendingPackageName: String? = null,
    val pendingAppLabel: String? = null,
    val pendingDisplayId: Int = Display.DEFAULT_DISPLAY,
    val autoClickInstallEnabled: Boolean = true,
    val autoClickFired: Boolean = false,
    val expiresAtMs: Long = 0L,
    val statusMessage: String? = null,
    val installedNonce: Long = 0L,
    val lastInstalledPackage: String? = null
)

/**
 * Trình quản lý Kho Ứng Dụng CH Play chuẩn Samsung DeX (V1.3.2):
 * - Cung cấp danh mục 24 ứng dụng phổ biến (Giải trí, Công việc, Mạng XH, Bản đồ & AI) kiểm tra trực tiếp trạng thái đã cài từ CH Play.
 * - Mở thẳng Google Play Store (`com.android.vending`) tới đúng trang tải ứng dụng (`market://details?id=...`) hoặc tìm kiếm bất kỳ app/game nào.
 * - Hỗ trợ chế độ Tự động bấm "Cài đặt / Cập nhật" trên CH Play qua Trợ năng Pixdesk và tự động mở ứng dụng gốc ngay khi cài xong!
 */
object DexPlayStoreManager {

    const val PLAY_STORE_PACKAGE = "com.android.vending"

    private val _state = MutableStateFlow(PlayStoreInstallState())
    val state: StateFlow<PlayStoreInstallState> = _state.asStateFlow()

    val catalog: List<DexPlayStoreApp> = listOf(
        // Giải trí & Video
        DexPlayStoreApp("com.google.android.youtube", "YouTube", "Giải trí", "Xem video 4K gốc trên màn hình lớn", "YT"),
        DexPlayStoreApp("com.netflix.mediaclient", "Netflix", "Giải trí", "Phim & TV show chuẩn màn ảnh rộng", "NF"),
        DexPlayStoreApp("com.fptplay.activity", "FPT Play", "Giải trí", "Truyền hình, bóng đá & phim bản gốc", "FP"),
        DexPlayStoreApp("com.vieon.android", "VieON", "Giải trí", "Phim Việt, TV show & thể thao", "VN"),
        DexPlayStoreApp("com.viettel.tv360", "TV360", "Giải trí", "Kênh truyền hình & giải trí TV", "TV"),
        DexPlayStoreApp("com.spotify.music", "Spotify", "Giải trí", "Nghe nhạc bản quyền giao diện máy tính", "SP"),
        DexPlayStoreApp("org.videolan.vlc", "VLC Media Player", "Giải trí", "Phát mọi định dạng phim/nhạc offline", "VL"),
        DexPlayStoreApp("com.ss.android.ugc.trill", "TikTok", "Giải trí", "Video ngắn bản app gốc CH Play", "TT"),
        // Trình duyệt & Công việc
        DexPlayStoreApp("com.android.chrome", "Google Chrome", "Công việc", "Trình duyệt chuẩn PC nhiều tab", "CH"),
        DexPlayStoreApp("com.microsoft.office.officehubrow", "Microsoft 365", "Công việc", "Word, Excel, PowerPoint cho DeX", "OF"),
        DexPlayStoreApp("com.google.android.apps.docs.editors.docs", "Google Tài liệu", "Công việc", "Soạn thảo văn bản chuột & bàn phím", "GD"),
        DexPlayStoreApp("com.google.android.apps.docs.editors.sheets", "Google Trang tính", "Công việc", "Bảng tính Excel mượt trên màn lớn", "GS"),
        DexPlayStoreApp("com.google.android.apps.docs", "Google Drive", "Công việc", "Quản lý tệp đám mây trực tiếp", "DR"),
        DexPlayStoreApp("com.canva.editor", "Canva", "Công việc", "Thiết kế đồ họa chuẩn màn hình ngang", "CV"),
        DexPlayStoreApp("notion.id", "Notion", "Công việc", "Ghi chú & quản lý dự án chuyên nghiệp", "NT"),
        DexPlayStoreApp("com.lemon.lvoverseas", "CapCut", "Công việc", "Chỉnh sửa video chuyên nghiệp trên DeX", "CC"),
        // Mạng xã hội & Liên lạc
        DexPlayStoreApp("com.zing.zalo", "Zalo", "Mạng XH", "Nhắn tin, gọi video & gửi tệp lớn", "ZL"),
        DexPlayStoreApp("com.facebook.katana", "Facebook", "Mạng XH", "Ứng dụng Facebook gốc CH Play", "FB"),
        DexPlayStoreApp("com.facebook.orca", "Messenger", "Mạng XH", "Nhắn tin & gọi video toàn màn hình", "MS"),
        DexPlayStoreApp("org.telegram.messenger", "Telegram", "Mạng XH", "Nhắn tin đa cửa sổ & truyền tệp 2GB", "TG"),
        DexPlayStoreApp("com.discord", "Discord", "Mạng XH", "Chat nhóm, thoại & stream màn hình", "DC"),
        // Bản đồ & AI
        DexPlayStoreApp("com.google.android.apps.maps", "Google Maps", "Bản đồ & AI", "Bản đồ chỉ đường 3D màn hình rộng", "GM"),
        DexPlayStoreApp("com.openai.chatgpt", "ChatGPT", "Bản đồ & AI", "Trợ lý AI chính thức từ OpenAI", "AI"),
        DexPlayStoreApp("com.google.android.apps.bard", "Google Gemini", "Bản đồ & AI", "Trợ lý AI Google tích hợp giọng nói", "GE")
    )

    fun isAppInstalled(context: Context, packageName: String): Boolean {
        return runCatching {
            context.packageManager.getLaunchIntentForPackage(packageName) != null
        }.getOrDefault(false)
    }

    fun isPlayStoreAvailable(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(PLAY_STORE_PACKAGE, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(PLAY_STORE_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun setAutoClickInstallEnabled(enabled: Boolean) {
        _state.update { it.copy(autoClickInstallEnabled = enabled) }
    }

    fun buildPlayStoreDetailsIntent(context: Context, packageName: String): Intent {
        val hasPlay = isPlayStoreAvailable(context)
        val uri = if (hasPlay) {
            Uri.parse("market://details?id=$packageName")
        } else {
            Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
        }
        return Intent(Intent.ACTION_VIEW, uri).apply {
            if (hasPlay) setPackage(PLAY_STORE_PACKAGE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
    }

    fun buildPlayStoreSearchIntent(context: Context, query: String): Intent {
        val encoded = Uri.encode(query.trim())
        val hasPlay = isPlayStoreAvailable(context)
        val uri = if (hasPlay) {
            Uri.parse("market://search?q=$encoded&c=apps")
        } else {
            Uri.parse("https://play.google.com/store/search?q=$encoded&c=apps")
        }
        return Intent(Intent.ACTION_VIEW, uri).apply {
            if (hasPlay) setPackage(PLAY_STORE_PACKAGE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
    }

    fun buildPlayStoreHomeIntent(context: Context): Intent {
        return context.packageManager.getLaunchIntentForPackage(PLAY_STORE_PACKAGE)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        } ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps")).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
    }

    /** Đăng ký phiên tải & tự động bấm nút Cài đặt trên CH Play trong 60 giây. */
    fun beginPendingAutoInstall(
        packageName: String,
        appLabel: String,
        targetDisplayId: Int
    ) {
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                pendingPackageName = packageName,
                pendingAppLabel = appLabel,
                pendingDisplayId = targetDisplayId,
                autoClickFired = false,
                expiresAtMs = now + 60_000L,
                statusMessage = if (it.autoClickInstallEnabled) {
                    "Đang mở CH Play & tự động bấm Cài đặt '$appLabel'..."
                } else {
                    "Đang mở CH Play tải '$appLabel'..."
                }
            )
        }
    }

    fun clearPendingAutoInstall() {
        _state.update {
            it.copy(
                pendingPackageName = null,
                pendingAppLabel = null,
                autoClickFired = false,
                expiresAtMs = 0L
            )
        }
    }

    /** Kiểm tra xem Trợ năng có đang cần tự bấm nút Cài đặt trên CH Play hay không. */
    fun hasActiveAutoClickWindow(nowMs: Long = System.currentTimeMillis()): Boolean {
        val s = _state.value
        return s.autoClickInstallEnabled &&
            !s.autoClickFired &&
            !s.pendingPackageName.isNullOrBlank() &&
            nowMs < s.expiresAtMs
    }

    fun markAutoClickFired() {
        _state.update {
            val lbl = it.pendingAppLabel ?: it.pendingPackageName.orEmpty()
            it.copy(
                autoClickFired = true,
                statusMessage = "Đã tự bấm Cài đặt '$lbl' trên CH Play — đang tải về máy..."
            )
        }
    }

    /**
     * Gọi khi hệ thống phát `ACTION_PACKAGE_ADDED` / `ACTION_PACKAGE_REPLACED` sau khi CH Play cài xong app.
     * Trả về `(shouldAutoLaunch, appLabel, targetDisplayId)` nếu trùng ứng dụng vừa yêu cầu tải từ DeX!
     */
    fun onPackageInstalled(installedPkg: String): Triple<Boolean, String?, Int> {
        val s = _state.value
        val matched = !s.pendingPackageName.isNullOrBlank() &&
            s.pendingPackageName.equals(installedPkg, ignoreCase = true)
        val label = if (matched) s.pendingAppLabel else null
        val targetDisp = if (matched) s.pendingDisplayId else Display.DEFAULT_DISPLAY
        _state.update {
            it.copy(
                pendingPackageName = if (matched) null else it.pendingPackageName,
                pendingAppLabel = if (matched) null else it.pendingAppLabel,
                autoClickFired = if (matched) false else it.autoClickFired,
                expiresAtMs = if (matched) 0L else it.expiresAtMs,
                lastInstalledPackage = installedPkg,
                installedNonce = System.currentTimeMillis(),
                statusMessage = if (matched) "Đã cài xong '${label ?: installedPkg}' từ CH Play!" else it.statusMessage
            )
        }
        return Triple(matched, label, targetDisp)
    }

    /** Danh sách nhãn nút chính thức trên Google Play Store (Tiếng Việt & Tiếng Anh). */
    fun isOfficialPlayStoreInstallButtonLabel(rawText: String?): Boolean {
        val t = rawText?.trim()?.lowercase() ?: return false
        return t == "cài đặt" || t == "install" || t == "cập nhật" || t == "update"
    }
}
