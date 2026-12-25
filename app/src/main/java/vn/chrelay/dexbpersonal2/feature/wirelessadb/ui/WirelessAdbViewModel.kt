package vn.chrelay.dexbpersonal2.feature.wirelessadb.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol
import vn.chrelay.dexbpersonal2.feature.settings.data.SettingsRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbSnapshot

data class WirelessAdbUiState(
    val snapshot: WirelessAdbSnapshot = WirelessAdbSnapshot(),
    val pairingPortInput: String = "",
    val pairingCodeInput: String = "",
    val manualConnectPortInput: String = "",
    val validationError: String? = null,
    val actionMessage: String? = null
)

class WirelessAdbViewModel(
    private val wirelessAdbRepository: WirelessAdbRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private data class FormInputs(
        val pairingPort: String = "",
        val pairingCode: String = "",
        val manualPort: String = "",
        val validationError: String? = null,
        val actionMessage: String? = null
    )

    private val formState = MutableStateFlow(FormInputs())

    val uiState: StateFlow<WirelessAdbUiState> = combine(
        wirelessAdbRepository.state,
        formState
    ) { snap, form ->
        WirelessAdbUiState(
            snapshot = snap,
            pairingPortInput = form.pairingPort.ifBlank {
                if (snap.discoveredPairingPort > 0) snap.discoveredPairingPort.toString() else ""
            },
            pairingCodeInput = form.pairingCode,
            manualConnectPortInput = form.manualPort.ifBlank {
                if (snap.savedManualPort > 0) snap.savedManualPort.toString() else ""
            },
            validationError = form.validationError,
            actionMessage = form.actionMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = WirelessAdbUiState()
    )

    fun onPairingPortChanged(value: String) {
        formState.update { it.copy(pairingPort = value.filter(Char::isDigit).take(5), validationError = null) }
    }

    fun onPairingCodeChanged(value: String) {
        formState.update { it.copy(pairingCode = value.filter(Char::isDigit).take(6), validationError = null) }
    }

    fun onManualConnectPortChanged(value: String) {
        formState.update { it.copy(manualPort = value.filter(Char::isDigit).take(5), validationError = null) }
    }

    fun refreshDetection() {
        wirelessAdbRepository.refreshWirelessDebuggingStatus()
        viewModelScope.launch {
            val port = wirelessAdbRepository.probeConnectPort()
            formState.update {
                it.copy(
                    validationError = null,
                    actionMessage = if (port > 0) "Phát hiện cổng Gỡ lỗi không dây: $port" else null
                )
            }
        }
    }

    fun startNotificationPairing() {
        viewModelScope.launch {
            val res = wirelessAdbRepository.startPairingNotificationService()
            formState.update {
                if (res.isSuccess) {
                    it.copy(
                        validationError = null,
                        actionMessage = "Đã bật thông báo ghép đôi. Mở Gỡ lỗi không dây → Ghép nối bằng mã và nhập vào thông báo."
                    )
                } else {
                    it.copy(validationError = res.exceptionOrNull()?.message ?: "Không bật được dịch vụ ghép đôi.")
                }
            }
        }
    }

    fun submitDirectPairing() {
        val form = formState.value
        val discovered = wirelessAdbRepository.state.value.discoveredPairingPort
        val portStr = form.pairingPort.ifBlank { if (discovered > 0) discovered.toString() else "" }
        val port = portStr.toIntOrNull() ?: 0
        val code = form.pairingCode.trim()
        if (!ShellDesktopProtocol.isValidPort(port)) {
            formState.update { it.copy(validationError = "Nhập cổng ghép đôi hợp lệ (1–65535).") }
            return
        }
        if (!ShellDesktopProtocol.isValidPairingCode(code)) {
            formState.update { it.copy(validationError = "Mã xác thực ghép đôi phải gồm đúng 6 chữ số.") }
            return
        }
        viewModelScope.launch {
            formState.update { it.copy(validationError = null, actionMessage = null) }
            val res = wirelessAdbRepository.pairWithCode(port, code)
            formState.update {
                if (res.isSuccess) {
                    it.copy(
                        pairingCode = "",
                        validationError = null,
                        actionMessage = "Ghép đôi thành công! Đang xác minh phiên UID 2000."
                    )
                } else {
                    it.copy(validationError = res.exceptionOrNull()?.message ?: "Ghép đôi không thành công.")
                }
            }
        }
    }

    fun saveManualPort() {
        val raw = formState.value.manualPort.trim()
        val port = if (raw.isEmpty()) 0 else (raw.toIntOrNull() ?: -1)
        if (port < 0 || (port != 0 && !ShellDesktopProtocol.isValidPort(port))) {
            formState.update { it.copy(validationError = "Cổng kết nối phải từ 1 đến 65535 (để trống để tự dò mDNS).") }
            return
        }
        viewModelScope.launch {
            val res = wirelessAdbRepository.saveManualPort(port)
            formState.update {
                if (res.isSuccess) {
                    it.copy(
                        validationError = null,
                        actionMessage = if (port > 0) "Đã lưu cổng dự phòng $port." else "Đã xóa cổng thủ công, dùng tự dò mDNS."
                    )
                } else {
                    it.copy(validationError = res.exceptionOrNull()?.message)
                }
            }
        }
    }

    fun connect(forceRetry: Boolean = true) {
        viewModelScope.launch {
            formState.update { it.copy(validationError = null, actionMessage = null) }
            val res = wirelessAdbRepository.connect(forceRetry = forceRetry)
            formState.update {
                if (res.isSuccess) {
                    it.copy(validationError = null, actionMessage = "Kết nối & xác minh phiên UID 2000 thành công.")
                } else {
                    it.copy(validationError = res.exceptionOrNull()?.message ?: "Kết nối thất bại.")
                }
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            wirelessAdbRepository.disconnect()
            formState.update { it.copy(validationError = null, actionMessage = "Đã ngắt phiên Wireless ADB.") }
        }
    }

    fun resetPairing() {
        viewModelScope.launch {
            wirelessAdbRepository.resetPairing()
            formState.update {
                it.copy(
                    pairingPort = "",
                    pairingCode = "",
                    manualPort = "",
                    validationError = null,
                    actionMessage = "Đã xóa trạng thái ghép đôi cục bộ."
                )
            }
        }
    }

    fun openDeveloperOptions() {
        val ok = settingsRepository.openDeveloperOptions()
        if (!ok) {
            formState.update { it.copy(validationError = "Không mở được Tùy chọn nhà phát triển trên máy.") }
        }
    }
}
