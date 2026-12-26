package vn.chrelay.dexbpersonal2.feature.dex.data

import kotlinx.coroutines.CancellationException

/** Các cách đưa desktop lên màn rời. */
internal enum class DesktopRoute(val label: String) {
    /** Hệ thống tự chạy desktop ngay trên màn rời; bộ điều khiển tự lùi về lớp hình khi One UI không cho. */
    DIRECT("Đường trực tiếp"),
    /** Desktop trên màn ảo, bộ điều khiển vẽ lên màn rời. */
    LAYER("Lớp hình của bộ điều khiển"),
    /** Desktop trên màn ảo, cửa sổ của Pixdesk vẽ lên màn rời. */
    WINDOW("Cửa sổ của Pixdesk");

    companion object {
        /** Thứ tự thử: cách hợp với màn này trước, rồi mới tới những cách còn lại. */
        fun order(preferWindow: Boolean, directAllowed: Boolean): List<DesktopRoute> {
            val shell = if (directAllowed) listOf(DIRECT, LAYER) else listOf(LAYER)
            return if (preferWindow) listOf(WINDOW) + shell else shell + WINDOW
        }
    }
}

/** Một cách không hiện được desktop; [layerRuledOut] khi lần thử đó đã chứng tỏ lớp hình không dùng được. */
internal class DesktopRouteException(message: String, val layerRuledOut: Boolean) : IllegalStateException(message)

/**
 * Thử lần lượt [routes] tới khi có cách mở được desktop; [onFailed] dọn dẹp sau mỗi lần hỏng.
 * Mọi cách đều hỏng thì trả về lỗi cuối cùng.
 */
internal suspend fun <T> openOnFirstWorkingRoute(
    routes: List<DesktopRoute>,
    open: suspend (DesktopRoute) -> Result<T>,
    onFailed: suspend (DesktopRoute, Throwable) -> Unit
): Result<T> {
    var lastError: Throwable = IllegalStateException("Không có cách nào để mở desktop.")
    var layerRuledOut = false
    for (route in routes) {
        if (route == DesktopRoute.LAYER && layerRuledOut) continue
        val result = try {
            open(route)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        val error = result.exceptionOrNull() ?: return result
        lastError = error
        if ((error as? DesktopRouteException)?.layerRuledOut == true && route != DesktopRoute.WINDOW) layerRuledOut = true
        onFailed(route, error)
    }
    return Result.failure(lastError)
}
