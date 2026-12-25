package vn.chrelay.dexbpersonal2.feature.dex.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepository
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerSnapshot
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository

data class DexControllerUiState(
    val snapshot: DexControllerSnapshot = DexControllerSnapshot(),
    val displays: List<ExternalDisplayInfo> = emptyList(),
    val selectedDisplay: ExternalDisplayInfo? = null,
    val bannerMessage: String? = null,
    val bannerIsError: Boolean = false
)

class DexControllerViewModel(
    private val dexControllerRepository: DexControllerRepository,
    private val displayRepository: ExternalDisplayRepository
) : ViewModel() {

    private val banner = MutableStateFlow<Pair<String?, Boolean>>(null to false)

    val uiState: StateFlow<DexControllerUiState> = combine(
        dexControllerRepository.state,
        displayRepository.state,
        banner
    ) { dex, disp, (msg, isErr) ->
        DexControllerUiState(
            snapshot = dex,
            displays = disp.connectedDisplays,
            selectedDisplay = disp.selectedDisplay,
            bannerMessage = msg,
            bannerIsError = isErr
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DexControllerUiState()
    )

    fun selectDisplay(displayId: Int) {
        displayRepository.selectDisplay(displayId)
    }

    fun startAutoMode() {
        viewModelScope.launch {
            banner.value = null to false
            val res = dexControllerRepository.startDesktop(forceVirtual = false)
            banner.value = if (res.isSuccess) {
                (res.getOrNull() to false)
            } else {
                (res.exceptionOrNull()?.message to true)
            }
        }
    }

    fun startVirtualPresentationMode() {
        viewModelScope.launch {
            banner.value = null to false
            val res = dexControllerRepository.startDesktop(forceVirtual = true)
            banner.value = if (res.isSuccess) {
                (res.getOrNull() to false)
            } else {
                (res.exceptionOrNull()?.message to true)
            }
        }
    }

    fun stopDesktop() {
        viewModelScope.launch {
            banner.value = null to false
            val res = dexControllerRepository.stopDesktop()
            banner.value = if (res.isSuccess) {
                (res.getOrNull() to false)
            } else {
                (res.exceptionOrNull()?.message to true)
            }
        }
    }

    fun setSoftKeyboard(enabled: Boolean) {
        viewModelScope.launch {
            val res = dexControllerRepository.setSoftKeyboard(enabled)
            if (res.isFailure) {
                banner.value = res.exceptionOrNull()?.message to true
            }
        }
    }

    fun setPhoneScreenOff(off: Boolean) {
        viewModelScope.launch {
            val res = dexControllerRepository.setPhoneScreenOff(off)
            if (res.isFailure) {
                banner.value = res.exceptionOrNull()?.message to true
            }
        }
    }

    fun setPreferVirtualPresentation(prefer: Boolean) {
        viewModelScope.launch {
            dexControllerRepository.setPreferVirtualPresentation(prefer)
        }
    }

    fun verifyRealState() {
        viewModelScope.launch {
            val diag = dexControllerRepository.refreshVerifiedState()
            banner.value = "Đã xác minh: mode=${diag.windowingMode} · kind=${diag.sessionKind} · vd=#${diag.virtualDisplayId}" to false
        }
    }
}
