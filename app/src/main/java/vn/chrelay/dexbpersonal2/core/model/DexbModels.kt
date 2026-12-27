package vn.chrelay.dexbpersonal2.core.model

import androidx.annotation.Keep

enum class ThemeMode(val storageKey: String, val labelVi: String) {
    SYSTEM("system", "Theo Pixdesk"),
    DARK("dark", "Chế độ tối"),
    LIGHT("light", "Chế độ sáng");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

enum class PrivilegeBackend(val storageKey: String, val labelVi: String) {
    WIRELESS_ADB("wireless_adb", "Wireless ADB cục bộ"),
    SHIZUKU("shizuku", "Shizuku API");

    companion object {
        fun fromKey(key: String?): PrivilegeBackend = entries.firstOrNull { it.storageKey == key } ?: WIRELESS_ADB
    }
}

enum class WirelessDebuggingStatus(val labelVi: String) {
    ENABLED("Đang bật"),
    DISABLED("Đang tắt"),
    UNKNOWN("Chưa xác minh")
}

enum class AdbConnectionState(val labelVi: String) {
    UNPAIRED("Chưa ghép đôi"),
    PAIRED_DISCONNECTED("Đã ghép đôi · Chưa kết nối"),
    DISCOVERING_PORT("Đang dò cổng…"),
    CONNECTING("Đang kết nối phiên UID 2000…"),
    VERIFIED_CONNECTED("Đã kết nối (Xác minh)"),
    ERROR("Lỗi kết nối")
}

enum class ShizukuState(val labelVi: String) {
    NOT_INSTALLED("Chưa cài đặt Shizuku"),
    STOPPED("Shizuku chưa chạy"),
    PERMISSION_REQUIRED("Chưa cấp quyền Shizuku"),
    BINDING("Đang gắn UserService…"),
    VERIFIED_CONNECTED("Đã kết nối (Xác minh)"),
    ERROR("Lỗi Shizuku")
}

enum class VerifiedDexMode(val labelVi: String) {
    NO_DISPLAY("Chưa có màn hình ngoài"),
    MIRRORING_ONLY("Chỉ đang phản chiếu (Mirror)"),
    STARTING("Đang khởi chạy One UI Desktop…"),
    DEX_ACTIVE_DIRECT("One UI Desktop (Trực tiếp)"),
    DEX_ACTIVE_VIRTUAL("One UI Desktop (Màn ảo)"),
    DEX_ACTIVE_FALLBACK("Desktop dự phòng của Pixdesk"),
    STOPPING("Đang trả màn hình về mặc định…"),
    ERROR("Lỗi khởi chạy DeX");

    val isDesktopActive: Boolean
        get() = this == DEX_ACTIVE_DIRECT || this == DEX_ACTIVE_VIRTUAL || this == DEX_ACTIVE_FALLBACK
}

enum class DisplayConnectionType(val storageKey: String, val labelVi: String) {
    WIRED_HDMI_USBC("wired", "Cáp USB-C / HDMI"),
    WIRELESS_SMART_VIEW("wireless", "TV không dây / Smart View"),
    VIRTUAL_OVERLAY("overlay", "Màn hình phụ hệ thống");

    companion object {
        fun fromKey(key: String?): DisplayConnectionType =
            entries.firstOrNull { it.storageKey == key } ?: WIRED_HDMI_USBC
    }
}

data class ExternalDisplayInfo(
    val displayId: Int,
    val uniqueKey: String,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshHz: Int,
    val densityDpi: Int,
    val connectionType: DisplayConnectionType,
    val canHostTasks: Boolean? = null,
    val verifiedWindowingMode: String? = null
) {
    val resolutionSummary: String
        get() = "$width × $height · $refreshHz Hz"
}

data class ControllerSessionInfo(
    val backend: PrivilegeBackend,
    val verifiedAlive: Boolean = false,
    val uid: Int = -1,
    val pid: Int = -1,
    val port: Int = 0,
    val connectedSinceMs: Long = 0L,
    val lastError: String? = null
)

@Keep
data class DexSessionDiagnostics(
    val controllerUid: Int = -1,
    val controllerPid: Int = -1,
    val displayId: Int = -1,
    val virtualDisplayId: Int = -1,
    val windowingMode: String = "unknown",
    val canHostTasks: Boolean? = null,
    val sessionKind: String = "INACTIVE",
    val topComponent: String = "",
    val routedInputCount: Int = 0,
    val routedInputs: List<String> = emptyList(),
    val launcherComponent: String = "",
    val freeformFlagsApplied: Boolean = false,
    val note: String = "",
    val desktopWidth: Int = 0,
    val desktopHeight: Int = 0,
    val desktopDpi: Int = 0,
    val outputHz: Float = 0f,
    val directPowerActive: Boolean = false
)

data class SystemHealthSnapshot(
    val batteryPercent: Int = -1,
    val batteryTempC: Float = 0f,
    val isCharging: Boolean = false,
    val thermalStatusLabel: String = "Chưa đọc",
    val thermalSeverityLevel: Int = 0,
    val memoryUsedMb: Long = 0L,
    val memoryTotalMb: Long = 0L,
    val routedInputDevices: List<String> = emptyList(),
    val controllerUid: Int = -1,
    val controllerPid: Int = -1,
    val lastSampledMs: Long = 0L
)

enum class AutomationTriggerType(val storageKey: String, val labelVi: String) {
    ON_EXTERNAL_DISPLAY_CONNECTED("display_connected", "Khi kết nối màn hình ngoài / TV"),
    ON_DEX_VERIFIED_ACTIVE("dex_active", "Khi One UI Desktop đã xác minh"),
    ON_EXTERNAL_DISPLAY_DISCONNECTED("display_disconnected", "Khi ngắt màn hình ngoài / rút cáp"),
    ON_HARDWARE_KEYBOARD_CHANGED("hw_keyboard", "Khi gắn / tháo bàn phím rời");

    companion object {
        fun fromKey(key: String?): AutomationTriggerType =
            entries.firstOrNull { it.storageKey == key } ?: ON_EXTERNAL_DISPLAY_CONNECTED
    }
}

enum class AutomationActionType(val storageKey: String, val labelVi: String) {
    START_ONEUI_DESKTOP("start_dex", "Tự mở Samsung One UI Desktop"),
    TURN_OFF_PHONE_SCREEN("phone_screen_off", "Tự tắt tấm nền màn hình điện thoại"),
    RESTORE_DEFAULT_DISPLAY("restore_display", "Tự khôi phục hiển thị & đóng phiên"),
    SYNC_SOFT_KEYBOARD("sync_soft_keyboard", "Tự bật/ẩn bàn phím ảo theo phím cứng");

    companion object {
        fun fromKey(key: String?): AutomationActionType =
            entries.firstOrNull { it.storageKey == key } ?: START_ONEUI_DESKTOP
    }
}

enum class DiagnosticSeverity(val storageKey: String, val labelVi: String) {
    INFO("INFO", "Thông tin"),
    WARN("WARN", "Cảnh báo"),
    ERROR("ERROR", "Lỗi");

    companion object {
        fun fromKey(key: String?): DiagnosticSeverity =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: INFO
    }
}

enum class DexbModuleRoute(
    val routeId: String,
    val shortTitleVi: String,
    val fullTitleVi: String,
    val moduleCode: String
) {
    DASHBOARD("dashboard", "Tổng quan", "Bảng điều khiển tổng quan", "A"),
    WIRELESS_ADB("wireless_adb", "Wireless ADB", "Gỡ lỗi không dây & Ghép đôi", "B"),
    SHIZUKU("shizuku", "Shizuku", "Quản lý Shizuku API", "C"),
    DEX_CONTROLLER("dex_controller", "Điều khiển DeX", "Samsung One UI Desktop", "D"),
    EXTERNAL_DISPLAY("external_display", "Màn hình ngoài", "Quản lý màn hình & TV", "E"),
    AUTOMATION("automation", "Tự động hóa", "Trung tâm tự động hóa", "F"),
    SYSTEM_MONITOR("system_monitor", "Giám sát", "Giám sát hệ thống & Nhật ký", "G"),
    SETTINGS("settings", "Cài đặt", "Giao diện & Cấu hình", "H")
}
