package vn.chrelay.dexbpersonal2.feature.dashboard.ui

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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.chrelay.dexbpersonal2.FakeDashboardRepository
import vn.chrelay.dexbpersonal2.FakeDexControllerRepository
import vn.chrelay.dexbpersonal2.FakeExternalDisplayRepository
import vn.chrelay.dexbpersonal2.FakeSystemMonitorRepository
import vn.chrelay.dexbpersonal2.FakeWirelessAdbRepository
import vn.chrelay.dexbpersonal2.core.model.DisplayConnectionType
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import vn.chrelay.dexbpersonal2.core.model.WirelessDebuggingStatus
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardAggregate
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardRepositoryImpl

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun mirroringDiagnosisExplainsUnpairedRootCauseAndClearsWhenDexActive() {
        val display = ExternalDisplayInfo(
            displayId = 2,
            uniqueKey = "hdmi_dell",
            name = "DELL E2314H",
            width = 1920,
            height = 1080,
            refreshHz = 60,
            densityDpi = 160,
            connectionType = DisplayConnectionType.WIRED_HDMI_USBC
        )
        val diagUnpaired = DashboardRepositoryImpl.buildMirroringDiagnosis(
            dexMode = VerifiedDexMode.MIRRORING_ONLY,
            controllerReady = false,
            isPaired = false,
            wifiDebug = WirelessDebuggingStatus.DISABLED,
            selectedDisplay = display,
            lastError = null
        )
        assertNotNull(diagUnpaired)
        assertTrue(diagUnpaired!!.contains("Wireless ADB"))

        val diagActive = DashboardRepositoryImpl.buildMirroringDiagnosis(
            dexMode = VerifiedDexMode.DEX_ACTIVE_VIRTUAL,
            controllerReady = true,
            isPaired = true,
            wifiDebug = WirelessDebuggingStatus.ENABLED,
            selectedDisplay = display,
            lastError = null
        )
        assertNull(diagActive)
    }

    @Test
    fun startDesktopVirtualForwardsForceVirtualFlagAndUpdatesFeedback() = runTest {
        val dashRepo = FakeDashboardRepository(DashboardAggregate(verifiedDexMode = VerifiedDexMode.MIRRORING_ONLY))
        val dexRepo = FakeDexControllerRepository()
        val adbRepo = FakeWirelessAdbRepository()
        val dispRepo = FakeExternalDisplayRepository()
        val monRepo = FakeSystemMonitorRepository()

        val vm = DashboardViewModel(dashRepo, dexRepo, adbRepo, dispRepo, monRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.startDesktopVirtual()
        advanceUntilIdle()

        assertEquals(true, dexRepo.lastForceVirtual)
        assertNotNull(vm.uiState.value.actionFeedback)
        assertNull(vm.uiState.value.errorMessage)
        job.cancel()
    }

    @Test
    fun autoSwitchFromMirroringToDexIsEnabledByDefaultAndToggleable() = runTest {
        val defaults = vn.chrelay.dexbpersonal2.core.datastore.DexbPreferences()
        assertTrue(defaults.autoOpenDexEnabled)
        assertTrue(defaults.preferVirtualPresentation)

        val dashRepo = FakeDashboardRepository(DashboardAggregate(autoOpenDexEnabled = true))
        val dexRepo = FakeDexControllerRepository()
        val adbRepo = FakeWirelessAdbRepository()
        val dispRepo = FakeExternalDisplayRepository()
        val monRepo = FakeSystemMonitorRepository()
        val settingsRepo = vn.chrelay.dexbpersonal2.FakeSettingsRepository()
        val autoRepo = vn.chrelay.dexbpersonal2.FakeAutomationRepository()

        val vm = DashboardViewModel(dashRepo, dexRepo, adbRepo, dispRepo, monRepo, settingsRepo, autoRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.toggleAutoOpenDex(false)
        advanceUntilIdle()
        assertEquals(false, settingsRepo.mutablePrefs.value.autoOpenDexEnabled)
        job.cancel()
    }
}
