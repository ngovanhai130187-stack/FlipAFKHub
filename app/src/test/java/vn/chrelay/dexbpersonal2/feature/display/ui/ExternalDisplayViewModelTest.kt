package vn.chrelay.dexbpersonal2.feature.display.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.chrelay.dexbpersonal2.FakeExternalDisplayRepository
import vn.chrelay.dexbpersonal2.core.database.DisplayProfileEntity
import vn.chrelay.dexbpersonal2.core.model.DisplayConnectionType
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplaySnapshot

@OptIn(ExperimentalCoroutinesApi::class)
class ExternalDisplayViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun selectsDisplayTogglesProfilePreferencesAndDeletesProfile() = runTest {
        val d1 = ExternalDisplayInfo(2, "wired_dell", "DELL E2314H", 1920, 1080, 60, 160, DisplayConnectionType.WIRED_HDMI_USBC)
        val d2 = ExternalDisplayInfo(3, "wireless_tv", "Samsung QLED TV", 3840, 2160, 60, 320, DisplayConnectionType.WIRELESS_SMART_VIEW)
        val profile = DisplayProfileEntity("wireless_tv", "Samsung QLED TV", "wireless", 3840, 2160, 60, false, false, false, 0, 1000L)

        val repo = FakeExternalDisplayRepository(
            initial = ExternalDisplaySnapshot(connectedDisplays = listOf(d1, d2), selectedDisplayId = 2),
            profiles = listOf(profile)
        )
        val vm = ExternalDisplayViewModel(repo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.selectDisplay(3)
        vm.toggleProfilePreferVirtual("wireless_tv", true)
        vm.toggleProfileAutoLaunch("wireless_tv", true)
        vm.scanWirelessTv()
        advanceUntilIdle()

        assertEquals(3, vm.uiState.value.selectedDisplayId)
        assertTrue(vm.uiState.value.savedProfiles.first().preferVirtualPresentation)
        assertTrue(vm.uiState.value.savedProfiles.first().autoLaunchDex)
        assertEquals(1, repo.tvScanCount)

        vm.deleteProfile("wireless_tv")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.savedProfiles.isEmpty())
        job.cancel()
    }
}
