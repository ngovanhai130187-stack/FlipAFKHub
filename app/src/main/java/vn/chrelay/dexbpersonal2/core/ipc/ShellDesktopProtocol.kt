package vn.chrelay.dexbpersonal2.core.ipc

import androidx.annotation.Keep
import org.json.JSONObject
import vn.chrelay.dexbpersonal2.core.model.DexSessionDiagnostics
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode

sealed interface ShellOpenOutcome {
    data class DirectActive(val displayId: Int, val topComponent: String) : ShellOpenOutcome
    data class VirtualAlreadyActive(val virtualDisplayId: Int, val topComponent: String) : ShellOpenOutcome
    /** Desktop của Pixdesk đang chạy vì One UI không mở màn hình chính DeX. */
    data class FallbackActive(val virtualDisplayId: Int) : ShellOpenOutcome
    data class PresentationRequired(val reason: String) : ShellOpenOutcome
    data class Error(val message: String) : ShellOpenOutcome
}

sealed interface ShellPresentOutcome {
    data class VirtualActive(
        val virtualDisplayId: Int,
        val topComponent: String,
        val isFallback: Boolean = false
    ) : ShellPresentOutcome
    data class Error(val message: String) : ShellPresentOutcome
}

/**
 * Đặc tả giao thức & phân tích phản hồi giữa ứng dụng DexB Personal 2.0 và dịch vụ đặc quyền `UID 2000`.
 * Thuần Kotlin (không phụ thuộc Android framework nặng) để kiểm thử đơn vị 100%.
 */
@Keep
object ShellDesktopProtocol {
    /** Có trong lệnh mở khi bộ điều khiển đang đưa một màn của Pixdesk lên desktop. */
    const val EXTRA_PLACED_BY_DEX = "com.flipafk.hub.extra.PLACED_BY_DEX"


    const val DEFAULT_SECONDARY_LAUNCHER =
        "com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher"
    const val VIRTUAL_DISPLAY_NAME = "DexB Personal One UI"

    /**
     * Các bộ cờ màn ảo, thử lần lượt. Bộ đầu có SHOULD_SHOW_SYSTEM_DECORATIONS (1 shl 9) nên Android tự mở màn hình
     * chính, hình nền và thanh tác vụ; OWN_CONTENT_ONLY (1 shl 3) bảo đảm không bao giờ phản chiếu điện thoại.
     */
    val VIRTUAL_DISPLAY_FLAG_SETS = listOf(
        (1 shl 0) or (1 shl 1) or (1 shl 3) or (1 shl 6) or (1 shl 9) or (1 shl 10) or
            (1 shl 11) or (1 shl 12) or (1 shl 13) or (1 shl 14) or (1 shl 15),
        // Bộ tối thiểu cho máy từ chối các cờ nhóm màn hình và luôn mở khóa.
        (1 shl 0) or (1 shl 3) or (1 shl 6) or (1 shl 9) or (1 shl 10)
    )

    const val FALLBACK_OK_PREFIX = "DESKTOP_PIXDESK_OK"
    const val KIND_FALLBACK = "PIXDESK_FALLBACK"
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

    private val DESKTOP_HOME_PACKAGES = setOf("com.sec.android.app.launcher", "com.sec.android.app.desktoplauncher")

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
        if (text.startsWith(FALLBACK_OK_PREFIX)) {
            return ShellOpenOutcome.FallbackActive(text.split(':', limit = 3).getOrNull(1)?.toIntOrNull() ?: -1)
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
        diag.sessionKind == KIND_FALLBACK && diag.virtualDisplayId > 0 -> VerifiedDexMode.DEX_ACTIVE_FALLBACK
        diag.sessionKind == "DIRECT_FREEFORM" -> VerifiedDexMode.DEX_ACTIVE_DIRECT
        else -> VerifiedDexMode.MIRRORING_ONLY
    }

    fun parsePresentResult(raw: String?): ShellPresentOutcome {
        val text = raw?.trim().orEmpty()
        val isFallback = text.startsWith(FALLBACK_OK_PREFIX)
        if (isFallback || text.startsWith(VIRTUAL_OK_PREFIX)) {
            val parts = text.split(':', limit = 3)
            val vdId = parts.getOrNull(1)?.toIntOrNull() ?: -1
            val topComp = parts.getOrNull(2).orEmpty()
            return if (vdId > 0) {
                ShellPresentOutcome.VirtualActive(vdId, topComp, isFallback)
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
                note = obj.optString("note", ""),
                desktopWidth = obj.optInt("desktopWidth", 0),
                desktopHeight = obj.optInt("desktopHeight", 0),
                desktopDpi = obj.optInt("desktopDpi", 0),
                outputHz = obj.optDouble("outputHz", 0.0).toFloat(),
                directPowerActive = obj.optBoolean("directPower", false)
            )
        }.getOrDefault(DexSessionDiagnostics(note = rawJson.take(240)))
    }
}
