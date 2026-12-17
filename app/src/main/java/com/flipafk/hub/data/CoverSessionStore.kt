package com.flipafk.hub.data

import com.flipafk.hub.model.WindowSessionCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CoverTab {
    OVERVIEW,
    CONTROLS,
    SESSIONS,
    APPS
}

data class CoverSharedState(
    val activeCoverTab: CoverTab = CoverTab.OVERVIEW,
    val isCoverServiceActive: Boolean = false,
    val isCoverPresentationShowing: Boolean = false,
    val activeCoverDisplayId: Int? = null,
    val lastSystemBlockMessage: String? = null,
    val sessions: List<WindowSessionCard> = listOf(
        WindowSessionCard(
            packageName = "com.flipafk.hub",
            label = "Pixdesk",
            locationLabel = "Màn ngoài Flex"
        )
    )
)

/**
 * Bộ lưu trạng thái dùng chung (Single Source of Truth) giữa:
 * - MainActivity (màn trong / màn ngoài)
 * - CoverActivity (màn hình ngoài Flex Window)
 * - CoverComposePresentation (Jetpack Compose trên Presentation màn phụ)
 * - CoverWorkspaceService (ForegroundService giữ phiên liên tục khi gập/mở Z Flip 5)
 * Đảm bảo gập/mở máy KHÔNG BAO GIỜ mất tab đang dùng hay danh sách phiên cửa sổ!
 */
object CoverSessionStore {

    private val _state = MutableStateFlow(CoverSharedState())
    val state: StateFlow<CoverSharedState> = _state.asStateFlow()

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
