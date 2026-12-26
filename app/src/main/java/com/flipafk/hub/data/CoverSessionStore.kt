package com.flipafk.hub.data

import com.flipafk.hub.model.WindowSessionCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CoverTab(val label: String) {
    APPS("Ứng dụng"),
    SESSIONS("Đa nhiệm"),
    OVERVIEW("Trạng thái")
}

data class CoverSharedState(
    // Mặc định mở thẳng danh sách Ứng dụng ngay khi gập máy Z Flip 5!
    val activeCoverTab: CoverTab = CoverTab.APPS,
    val isCoverServiceActive: Boolean = false,
    val isCoverPresentationShowing: Boolean = false,
    val activeCoverDisplayId: Int? = null,
    val lastSystemBlockMessage: String? = null,
    val mirrorLaunchNonce: Long = 0L,
    /** Đổi khi người dùng bấm Home: màn ngoài đóng mọi trang phụ và về danh sách ứng dụng. */
    val homeNonce: Long = 0L,
    val emergencyAlilyVoiceNonce: Long = 0L,
    val lastCoverUserAppPkg: String? = null,
    val lastCoverUserAppLaunchMs: Long = 0L,
    val lastCoverUserAppSeenMs: Long = 0L,
    val isPixdeskCoverForeground: Boolean = false,
    /** Góc giao diện Pixdesk đang tự xoay trên màn ngoài; 0 khi không hiện hoặc không xoay. */
    val coverUiRotation: Int = 0,
    val sessions: List<WindowSessionCard> = listOf(
        WindowSessionCard(
            packageName = "com.flipafk.hub",
            label = "Pixdesk",
            locationLabel = "Màn ngoài Flex"
        )
    )
)

object CoverSessionStore {

    private val _state = MutableStateFlow(CoverSharedState())
    val state: StateFlow<CoverSharedState> = _state.asStateFlow()

    fun setCoverUiRotation(degrees: Int) {
        _state.update { it.copy(coverUiRotation = degrees) }
    }

    fun selectTab(tab: CoverTab) {
        _state.update { it.copy(activeCoverTab = tab) }
    }

    fun setServiceStatus(running: Boolean, coverDisplayId: Int?, presentationShowing: Boolean) {
        _state.update {
            it.copy(
                isCoverServiceActive = running,
                activeCoverDisplayId = coverDisplayId,
                isCoverPresentationShowing = presentationShowing
            )
        }
    }

    fun setSystemBlockMessage(msg: String?) {
        _state.update { it.copy(lastSystemBlockMessage = msg) }
    }

    fun notifyMirroredAppLaunched() {
        _state.update { it.copy(mirrorLaunchNonce = System.currentTimeMillis()) }
    }

    fun returnToHomePage() {
        _state.update { it.copy(homeNonce = it.homeNonce + 1, activeCoverTab = CoverTab.APPS) }
    }

    fun triggerEmergencyAlilyVoice() {
        _state.update { it.copy(emergencyAlilyVoiceNonce = System.currentTimeMillis()) }
    }

    fun recordCoverUserAppLaunch(packageName: String) {
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                lastCoverUserAppPkg = packageName,
                lastCoverUserAppLaunchMs = now,
                lastCoverUserAppSeenMs = now,
                isPixdeskCoverForeground = false
            )
        }
    }

    fun markCoverUserAppActive(packageName: String) {
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                lastCoverUserAppPkg = packageName,
                lastCoverUserAppSeenMs = now,
                isPixdeskCoverForeground = false
            )
        }
    }

    fun markPixdeskCoverActive() {
        val now = System.currentTimeMillis()
        _state.update { current ->
            // CHỐNG LẮC LƯ / CHUYỂN CẢNH KÉP V1.2.2:
            // Nếu người dùng VỪA bấm mở một ứng dụng trên màn ngoài trong vòng 5.5 giây gần đây,
            // TUYỆT ĐỐI KHÔNG xoá `lastCoverUserAppLaunchMs` khi nhận sự kiện đuôi từ Pixdesk (làm Accessibility nhảy ngược về giao diện ngoài)!
            if (current.lastCoverUserAppLaunchMs > 0L && (now - current.lastCoverUserAppLaunchMs) < 5_500L) {
                return@update current
            }
            current.copy(
                lastCoverUserAppPkg = null,
                lastCoverUserAppLaunchMs = 0L,
                lastCoverUserAppSeenMs = 0L,
                isPixdeskCoverForeground = true
            )
        }
    }

    fun clearCoverUserAppLaunch() {
        _state.update {
            it.copy(
                lastCoverUserAppPkg = null,
                lastCoverUserAppLaunchMs = 0L,
                lastCoverUserAppSeenMs = 0L
            )
        }
    }

    fun recordSession(card: WindowSessionCard) {
        _state.update { current ->
            val next = (listOf(card) + current.sessions.filterNot { it.packageName == card.packageName }).take(12)
            current.copy(sessions = next)
        }
    }

    fun closeSession(packageName: String) {
        _state.update { current ->
            current.copy(sessions = current.sessions.filterNot { it.packageName == packageName })
        }
    }

    fun closeAllSessions() {
        _state.update { it.copy(sessions = emptyList()) }
    }
}
