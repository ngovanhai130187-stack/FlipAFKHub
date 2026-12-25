package vn.chrelay.dexbpersonal2.feature.shizuku.ui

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
import vn.chrelay.dexbpersonal2.FakeSettingsRepository
import vn.chrelay.dexbpersonal2.FakeShizukuRepository
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.ShizukuState
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuSnapshot

@OptIn(ExperimentalCoroutinesApi::class)
class ShizukuViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun bindUnbindAndBackendPreferenceUpdatesCleanly() = runTest {
        val shizukuRepo = FakeShizukuRepository(
            ShizukuSnapshot(
                state = ShizukuState.STOPPED,
                isInstalled = true,
                isBinderAlive = true,
                isPermissionGranted = true,
                apiVersion = 13,
                shizukuUid = 2000
            )
        )
        val settingsRepo = FakeSettingsRepository()
        val vm = ShizukuViewModel(shizukuRepo, settingsRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSelectedAsDefaultBackend)

        vm.setAsPreferredBackend()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isSelectedAsDefaultBackend)
        assertEquals(PrivilegeBackend.SHIZUKU, settingsRepo.mutablePrefs.value.preferredBackend)
        assertEquals(ShizukuState.VERIFIED_CONNECTED, vm.uiState.value.snapshot.state)

        vm.unbindUserService()
        advanceUntilIdle()
        assertEquals(1, shizukuRepo.unbindCalls)
        assertEquals(ShizukuState.STOPPED, vm.uiState.value.snapshot.state)
        job.cancel()
    }
}
