package vn.chrelay.dexbpersonal2.feature.dex.ui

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.chrelay.dexbpersonal2.FakeDexControllerRepository
import vn.chrelay.dexbpersonal2.FakeExternalDisplayRepository
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode

@OptIn(ExperimentalCoroutinesApi::class)
class DexControllerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun startVirtualPresentationAndStopUpdatesVerifiedModeAndBanner() = runTest {
        val dexRepo = FakeDexControllerRepository()
        val dispRepo = FakeExternalDisplayRepository()
        val vm = DexControllerViewModel(dexRepo, dispRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.startVirtualPresentationMode()
        advanceUntilIdle()

        assertEquals(VerifiedDexMode.DEX_ACTIVE_VIRTUAL, vm.uiState.value.snapshot.verifiedMode)
        assertFalse(vm.uiState.value.bannerIsError)

        vm.setSoftKeyboard(true)
        vm.setPhoneScreenOff(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.snapshot.softKeyboardEnabled)
        assertTrue(vm.uiState.value.snapshot.phoneScreenOffEnabled)

        vm.stopDesktop()
        advanceUntilIdle()
        assertEquals(VerifiedDexMode.MIRRORING_ONLY, vm.uiState.value.snapshot.verifiedMode)
        job.cancel()
    }

    @Test
    fun startFailureSurfacesErrorBannerAndNeverClaimsRunning() = runTest {
        val dexRepo = FakeDexControllerRepository().apply {
            nextStartResult = Result.failure(IllegalStateException("UID 2000 chưa kết nối"))
        }
        val dispRepo = FakeExternalDisplayRepository()
        val vm = DexControllerViewModel(dexRepo, dispRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.startAutoMode()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.bannerIsError)
        assertFalse(vm.uiState.value.snapshot.isDesktopRunning)
        job.cancel()
    }
}
