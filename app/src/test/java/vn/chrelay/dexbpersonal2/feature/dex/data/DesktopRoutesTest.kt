package vn.chrelay.dexbpersonal2.feature.dex.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopRoutesTest {
    private val tried = mutableListOf<DesktopRoute>()
    private val cleaned = mutableListOf<DesktopRoute>()

    private fun run(routes: List<DesktopRoute>, open: (DesktopRoute) -> Result<String>) = runBlocking {
        openOnFirstWorkingRoute(routes, open = { tried += it; open(it) }, onFailed = { route, _ -> cleaned += route })
    }

    @Test
    fun `cable tries direct first and window last`() {
        assertEquals(
            listOf(DesktopRoute.DIRECT, DesktopRoute.LAYER, DesktopRoute.WINDOW),
            DesktopRoute.order(preferWindow = false, directAllowed = true)
        )
    }

    @Test
    fun `wireless never runs directly on the output`() {
        assertEquals(listOf(DesktopRoute.LAYER, DesktopRoute.WINDOW), DesktopRoute.order(preferWindow = false, directAllowed = false))
        assertEquals(listOf(DesktopRoute.WINDOW, DesktopRoute.LAYER), DesktopRoute.order(preferWindow = true, directAllowed = false))
    }

    @Test
    fun `stops at the first route that works`() {
        assertEquals("ok", run(DesktopRoute.entries) { Result.success("ok") }.getOrThrow())
        assertEquals(listOf(DesktopRoute.DIRECT), tried)
        assertTrue(cleaned.isEmpty())
    }

    @Test
    fun `controller error and exception both move on to the next route`() {
        val result = run(DesktopRoute.entries) {
            when (it) {
                DesktopRoute.DIRECT -> Result.failure(IllegalStateException("lỗi"))
                DesktopRoute.LAYER -> throw IllegalStateException("hỏng")
                DesktopRoute.WINDOW -> Result.success("window")
            }
        }
        assertEquals("window", result.getOrThrow())
        assertEquals(listOf(DesktopRoute.DIRECT, DesktopRoute.LAYER), cleaned)
    }

    @Test
    fun `skips the layer once it is known not to work`() {
        val result = run(DesktopRoute.entries) {
            if (it == DesktopRoute.WINDOW) Result.success("window")
            else Result.failure(DesktopRouteException("phản chiếu", layerRuledOut = true))
        }
        assertEquals("window", result.getOrThrow())
        assertEquals(listOf(DesktopRoute.DIRECT, DesktopRoute.WINDOW), tried)
    }

    @Test
    fun `window that only mirrors still lets the layer try`() {
        val result = run(DesktopRoute.order(preferWindow = true, directAllowed = false)) {
            if (it == DesktopRoute.LAYER) Result.success("layer")
            else Result.failure(DesktopRouteException("phản chiếu", layerRuledOut = true))
        }
        assertEquals("layer", result.getOrThrow())
    }

    @Test
    fun `reports the last error when nothing works`() {
        val result = run(DesktopRoute.entries) { Result.failure(IllegalStateException(it.name)) }
        assertEquals("WINDOW", result.exceptionOrNull()?.message)
        assertEquals(DesktopRoute.entries.toList(), cleaned)
    }
}
