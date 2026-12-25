package vn.chrelay.dexbpersonal2.core.ipc

import androidx.annotation.Keep
import org.json.JSONObject
import vn.chrelay.dexbpersonal2.core.model.DexSessionDiagnostics
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode

sealed interface ShellOpenOutcome {
    data class DirectActive(val displayId: Int, val topComponent: String) : ShellOpenOutcome
    data class VirtualAlreadyActive(val virtualDisplayId: Int, val topComponent: String) : ShellOpenOutcome
    data class PresentationRequired(val reason: String) : ShellOpenOutcome
    data class Error(val message: String) : ShellOpenOutcome
}

sealed interface ShellPresentOutcome {
    data class VirtualActive(val virtualDisplayId: Int, val topComponent: String) : ShellPresentOutcome
    data class Error(val message: String) : ShellPresentOutcome
}

/**
 * Đặc tả giao thức & phân tích phản hồi giữa ứng dụng DexB Personal 2.0 và dịch vụ đặc quyền `UID 2000`.
 * Thuần Kotlin (không phụ thuộc Android framework nặng) để kiểm thử đơn vị 100%.
 */
@Keep
object ShellDesktopProtocol {

    const val DEFAULT_SECONDARY_LAUNCHER =
        "com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher"
    const val VIRTUAL_DISPLAY_NAME = "DexB Personal One UI"

    /**
     * Cờ dựng Trusted VirtualDisplay chuẩn Samsung One UI Desktop (`0x20541` = 132417):
     * PUBLIC (0x1) | SUPPORTS_TOUCH (0x40) | DESTROY_CONTENT_ON_REMOVAL (0x100) |
     * TRUSTED (0x400) | SHOULD_SHOW_SYSTEM_DECORATIONS (0x20000).
     */
    const val VIRTUAL_DISPLAY_FLAGS = 0x20541

    const val DIRECT_OK_PREFIX = "DESKTOP_DIRECT_OK"
    const val VIRTUAL_OK_PREFIX = "DESKTOP_VIRTUAL_OK"
    const val PRESENTATION_REQUIRED_PREFIX = "PRESENTATION_REQUIRED"

    private val TOKEN_REGEX = Regex("^[0-9a-f]{32}$")
    private val APK_PATH_REGEX = Regex("^/[A-Za-z0-9_/.=+~-]+$")

    fun isValidToken(token: String?): Boolean = !token.isNullOrEmpty() && TOKEN_REGEX.matches(token)

    fun isValidApkPath(path: String?): Boolean = !path.isNullOrEmpty() && APK_PATH_REGEX.matches(path)

    fun isValidPort(port: Int): Boolean = port in 1..65535

    fun isValidPairingCode(code: String?): Boolean =
        !code.isNullOrEmpty() && code.trim().matches(Regex("^[0-9]{6}$"))

    fun parsePairingReply(rawInput: String, discoveredPort: Int): Pair<Int, String>? {
        val parts = rawInput.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val targetPort: Int
        val code: String
        when {
            parts.size == 2 && parts[0].matches(Regex("^[0-9]{1,5}$")) -> {
                targetPort = parts[0].toIntOrNull() ?: 0
                code = parts[1]
            }
            parts.size == 1 -> {
                targetPort = discoveredPort
                code = parts[0]
            }
            else -> return null
        }
        return if (isValidPort(targetPort) && isValidPairingCode(code)) {
            targetPort to code
        } else {
            null
        }
    }

    /**
     * Nhận diện các tình huống màn hình ngoài HDMI hoặc TV Smart View / Miracast từ chối host task trực tiếp
     * (khiến hệ thống chỉ phản chiếu) để tự động chuyển ngay sang Trusted VirtualDisplay (`0x20541`).
     */
    fun shouldFallbackToPresentation(errorMessage: String?): Boolean {
        if (errorMessage.isNullOrBlank()) return false
        val lower = errorMessage.lowercase()
        return lower.contains("canhosttasks") ||
            lower.contains("chưa bật cửa sổ tự do") ||
            lower.contains("chế độ cửa sổ chưa được hỗ trợ") ||
            lower.contains("securityexception") ||
            lower.contains("not allowed") ||
            lower.contains("mirror") ||
            lower.contains("secondary_home") ||
            lower.contains("unable to resolve") ||
            lower.contains("does not support") ||
            lower.contains("cannot launch") ||
            lower.contains("display is private") ||
            lower.contains("untrusted")
    }

    private val DESKTOP_HOME_PACKAGES = setOf("com.sec.android.app.launcher", "com.sec.android.app.desktoplauncher")
    private val COMPONENT_REGEX = Regex("^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$")

    /**
     * Chọn launcher desktop từ kết quả `cmd package query-activities --brief`, tốt nhất đứng trước.
     * Khi máy có nhiều ứng dụng nhận `SECONDARY_HOME`, Android trả về hộp chọn `android/…ResolverActivity`;
     * mở nó sẽ để màn ảo trống và màn rời chỉ phản chiếu điện thoại, nên chỉ nhận launcher của Samsung.
     */
    fun desktopLauncherCandidates(queryOutput: String?): List<String> {
        val found = queryOutput.orEmpty().lines()
            .map { it.trim() }
            .filter { COMPONENT_REGEX.matches(it) && it.substringBefore('/') in DESKTOP_HOME_PACKAGES }
            .sortedByDescending { it.contains("SecondaryLauncher") }
        return (listOf(DEFAULT_SECONDARY_LAUNCHER) + found).distinct()
    }

    /** `true` khi [component] thật sự là màn chính desktop, không phải hộp chọn ứng dụng hay chính Pixdesk. */
    fun isDesktopHome(component: String?): Boolean =
        component?.substringBefore('/').orEmpty() in DESKTOP_HOME_PACKAGES

    fun parseOpenResult(raw: String?): ShellOpenOutcome {
        val text = raw?.trim().orEmpty()
        if (text.startsWith(PRESENTATION_REQUIRED_PREFIX)) {
            val reason = text.substringAfter(':', "canHostTasks_false").ifBlank { "canHostTasks_false" }
            return ShellOpenOutcome.PresentationRequired(reason)
        }
        if (text.startsWith(VIRTUAL_OK_PREFIX)) {
            val parts = text.split(':', limit = 3)
            val vdId = parts.getOrNull(1)?.toIntOrNull() ?: -1
            if (vdId > 0) return ShellOpenOutcome.VirtualAlreadyActive(vdId, parts.getOrNull(2).orEmpty())
        }
        if (text.startsWith(DIRECT_OK_PREFIX)) {
            val parts = text.split(':', limit = 3)
            val dispId = parts.getOrNull(1)?.toIntOrNull() ?: -1
            val topComp = parts.getOrNull(2).orEmpty()
            return ShellOpenOutcome.DirectActive(dispId, topComp)
        }
        return ShellOpenOutcome.Error(text.ifBlank { "Không nhận được phản hồi từ bộ điều khiển." })
    }

    /**
     * Chế độ thực tế của phiên, chỉ dựa trên phiên mà bộ điều khiển đang giữ.
     * Không suy ra từ `windowingMode`: One UI lưu lại `freeform` của phiên cũ nên màn hình đang phản chiếu
     * vẫn có thể báo `freeform`.
     */
    fun resolveVerifiedMode(displayId: Int, diag: DexSessionDiagnostics): VerifiedDexMode = when {
        displayId <= 0 -> VerifiedDexMode.NO_DISPLAY
        diag.sessionKind == "VIRTUAL_0x20541" && diag.virtualDisplayId > 0 -> VerifiedDexMode.DEX_ACTIVE_VIRTUAL
        diag.sessionKind == "DIRECT_FREEFORM" -> VerifiedDexMode.DEX_ACTIVE_DIRECT
        else -> VerifiedDexMode.MIRRORING_ONLY
    }

    fun parsePresentResult(raw: String?): ShellPresentOutcome {
        val text = raw?.trim().orEmpty()
        if (text.startsWith(VIRTUAL_OK_PREFIX)) {
            val parts = text.split(':', limit = 3)
            val vdId = parts.getOrNull(1)?.toIntOrNull() ?: -1
            val topComp = parts.getOrNull(2).orEmpty()
            return if (vdId > 0) {
                ShellPresentOutcome.VirtualActive(vdId, topComp)
            } else {
                ShellPresentOutcome.Error("VirtualDisplay không hợp lệ ($text).")
            }
        }
        return ShellPresentOutcome.Error(text.ifBlank { "Không thể xuất VirtualDisplay One UI." })
    }

    fun parseDiagnosticsJson(rawJson: String?): DexSessionDiagnostics {
        if (rawJson.isNullOrBlank()) return DexSessionDiagnostics()
        return runCatching {
            val obj = JSONObject(rawJson)
            val routedList = mutableListOf<String>()
            val arr = obj.optJSONArray("routedInputs")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i)
                    if (item.isNotBlank()) routedList.add(item)
                }
            }
            val canHost = if (obj.isNull("canHostTasks") || !obj.has("canHostTasks")) {
                null
            } else {
                obj.optBoolean("canHostTasks")
            }
            DexSessionDiagnostics(
                controllerUid = obj.optInt("uid", -1),
                controllerPid = obj.optInt("pid", -1),
                displayId = obj.optInt("displayId", -1),
                virtualDisplayId = obj.optInt("virtualDisplayId", -1),
                windowingMode = obj.optString("windowingMode", "unknown"),
                canHostTasks = canHost,
                sessionKind = obj.optString("sessionKind", "INACTIVE"),
                topComponent = obj.optString("topComponent", ""),
                routedInputCount = obj.optInt("routedInputCount", routedList.size),
                routedInputs = routedList,
                launcherComponent = obj.optString("launcherComponent", ""),
                freeformFlagsApplied = obj.optBoolean("freeformFlagsApplied", false),
                note = obj.optString("note", "")
            )
        }.getOrDefault(DexSessionDiagnostics(note = rawJson.take(240)))
    }
}
