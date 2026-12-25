package vn.chrelay.dexbpersonal2.feature.shizuku.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.feature.settings.data.SettingsRepository
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuRepository
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuSnapshot

data class ShizukuUiState(
    val snapshot: ShizukuSnapshot = ShizukuSnapshot(),
    val isSelectedAsDefaultBackend: Boolean = false,
    val feedbackMessage: String? = null
)

class ShizukuViewModel(
    private val shizukuRepository: ShizukuRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val feedback = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ShizukuUiState> = combine(
        shizukuRepository.state,
        settingsRepository.preferencesFlow,
        feedback
    ) { snap, prefs, msg ->
        ShizukuUiState(
            snapshot = snap,
            isSelectedAsDefaultBackend = prefs.preferredBackend == PrivilegeBackend.SHIZUKU,
            feedbackMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ShizukuUiState()
    )

    fun refreshStatus() {
        feedback.value = null
        shizukuRepository.refreshStatus()
    }

    fun requestPermission() {
        feedback.value = null
        shizukuRepository.requestPermission()
    }

    fun bindUserService() {
        feedback.value = null
        shizukuRepository.bindService()
    }

    fun unbindUserService() {
        shizukuRepository.unbindService()
        feedback.value = "Đã ngắt Shizuku UserService."
    }

    fun setAsPreferredBackend() {
        viewModelScope.launch {
            settingsRepository.setPreferredBackend(PrivilegeBackend.SHIZUKU)
            feedback.value = "Đã đặt Shizuku API làm bộ điều khiển ưu tiên."
            shizukuRepository.refreshStatus()
            if (shizukuRepository.state.value.isPermissionGranted) {
                shizukuRepository.bindService()
            }
        }
    }

    fun switchBackToWirelessAdb() {
        viewModelScope.launch {
            settingsRepository.setPreferredBackend(PrivilegeBackend.WIRELESS_ADB)
            feedback.value = "Đã chuyển ưu tiên về Wireless ADB cục bộ."
        }
    }

    fun openShizukuApp() {
        val opened = shizukuRepository.openShizukuApp()
        if (!opened) {
            feedback.value = "Chưa cài ứng dụng Shizuku trên thiết bị."
        }
    }
}
