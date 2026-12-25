package vn.chrelay.dexbpersonal2.feature.display.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.database.DisplayProfileEntity
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository

data class ExternalDisplayUiState(
    val connectedDisplays: List<ExternalDisplayInfo> = emptyList(),
    val selectedDisplayId: Int = -1,
    val savedProfiles: List<DisplayProfileEntity> = emptyList(),
    val statusBanner: String? = null
)

class ExternalDisplayViewModel(
    private val displayRepository: ExternalDisplayRepository
) : ViewModel() {

    private val banner = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ExternalDisplayUiState> = combine(
        displayRepository.state,
        displayRepository.observeSavedProfiles(),
        banner
    ) { snap, profiles, msg ->
        ExternalDisplayUiState(
            connectedDisplays = snap.connectedDisplays,
            selectedDisplayId = snap.selectedDisplayId,
            savedProfiles = profiles,
            statusBanner = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ExternalDisplayUiState()
    )

    fun refreshDisplays() {
        displayRepository.refreshDisplays()
        banner.value = "Đã quét lại danh sách màn hình từ DisplayManager."
    }

    fun selectDisplay(displayId: Int) {
        displayRepository.selectDisplay(displayId)
    }

    fun scanWirelessTv() {
        displayRepository.scanWirelessTvRoutes()
        banner.value = "Đang tìm TV Smart View / Miracast trong mạng Wi-Fi…"
    }

    fun openSmartViewPicker() {
        val opened = displayRepository.openSmartViewOrCastSettings()
        banner.value = if (opened) {
            "Đã mở Smart View / Truyền màn hình."
        } else {
            "Không mở được hộp thoại Smart View trên thiết bị."
        }
    }

    fun toggleProfileAutoLaunch(displayKey: String, enabled: Boolean) {
        viewModelScope.launch {
            displayRepository.setProfileAutoLaunch(displayKey, enabled)
        }
    }

    fun toggleProfilePreferVirtual(displayKey: String, prefer: Boolean) {
        viewModelScope.launch {
            displayRepository.setProfilePreferVirtual(displayKey, prefer)
        }
    }

    fun deleteProfile(displayKey: String) {
        viewModelScope.launch {
            displayRepository.deleteSavedProfile(displayKey)
            banner.value = "Đã xóa hồ sơ màn hình đã lưu."
        }
    }
}
