package vn.chrelay.dexbpersonal2.feature.settings.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferences
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.ThemeMode
import vn.chrelay.dexbpersonal2.feature.settings.data.SettingsRepository

data class SettingsUiState(
    val preferences: DexbPreferences = DexbPreferences(),
    val exportedJson: String? = null,
    val statusMessage: String? = null,
    val isError: Boolean = false
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val extras = MutableStateFlow(Triple<String?, String?, Boolean>(null, null, false))

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.preferencesFlow,
        extras
    ) { prefs, (json, msg, err) ->
        SettingsUiState(
            preferences = prefs,
            exportedJson = json,
            statusMessage = msg,
            isError = err
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState()
    )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(mode)
            extras.value = Triple(null, "Đã chuyển giao diện: ${mode.labelVi}.", false)
        }
    }

    fun setPreferredBackend(backend: PrivilegeBackend) {
        viewModelScope.launch {
            settingsRepository.setPreferredBackend(backend)
            extras.value = Triple(null, "Đã chọn bộ điều khiển ưu tiên: ${backend.labelVi}.", false)
        }
    }

    fun setAutoRestoreOnDisconnect(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoRestoreOnDisconnect(enabled) }
    }

    fun setPreferVirtualPresentation(prefer: Boolean) {
        viewModelScope.launch { settingsRepository.setPreferVirtualPresentation(prefer) }
    }

    fun exportConfig() {
        viewModelScope.launch {
            val json = settingsRepository.exportConfigJson()
            extras.value = Triple(json, "Đã xuất cấu hình JSON.", false)
        }
    }

    fun importConfig(rawJson: String) {
        viewModelScope.launch {
            val res = settingsRepository.importConfigJson(rawJson)
            extras.value = if (res.isSuccess) {
                Triple(null, "Đã khôi phục cấu hình từ JSON thành công.", false)
            } else {
                Triple(null, "JSON cấu hình không hợp lệ: ${res.exceptionOrNull()?.message}", true)
            }
        }
    }

    fun resetDefaults() {
        viewModelScope.launch {
            settingsRepository.resetDefaults()
            extras.value = Triple(null, "Đã đặt lại tùy chọn mặc định (vẫn giữ trạng thái ghép đôi ADB).", false)
        }
    }

    fun requestAddQuickTile() {
        settingsRepository.requestAddQuickSettingsTile { msg ->
            extras.value = Triple(null, msg, false)
        }
    }

    fun openDeveloperOptions() {
        settingsRepository.openDeveloperOptions()
    }

    fun openOverlayPermission() {
        settingsRepository.openOverlayPermissionSettings()
    }

    fun openNotificationSettings() {
        settingsRepository.openNotificationSettings()
    }

    fun clearExportedJson() {
        extras.value = extras.value.copy(first = null)
    }
}
