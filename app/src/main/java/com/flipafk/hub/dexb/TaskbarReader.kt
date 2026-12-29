package com.flipafk.hub.dexb

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import vn.chrelay.dexbpersonal2.core.ipc.PixelBox

/** Ba nút điều hướng trên thanh tác vụ của One UI; rỗng khi không chắc chúng là một cụm. */
class TaskbarLayout(val nav: Map<NavButton, PixelBox>)

/** Đọc thanh tác vụ từ danh sách cửa sổ của một màn hình. Dùng chung cho dịch vụ Trợ năng và bộ điều khiển UID 2000. */
object TaskbarReader {
    private const val MAX_DP = 96
    private const val MAX_NODES = 300

    fun read(windows: List<AccessibilityWindowInfo>, screenW: Int, screenH: Int, density: Float): TaskbarLayout? {
        val limit = (MAX_DP * density).toInt()
        val all = windows.filter {
            it.type != AccessibilityWindowInfo.TYPE_APPLICATION && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
        }.map { it to Rect().also(it::getBoundsInScreen) }
        val strip = all.map { it.second }
            .filter { it.bottom >= screenH - 2 && it.height() in 1..limit && it.width() >= screenW / 2 }
            .maxByOrNull { it.width() } ?: return null
        val nav = HashMap<NavButton, PixelBox>()
        for ((window, bounds) in all) {
            if (!Rect.intersects(bounds, strip)) continue
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            window.root?.let(queue::add)
            var visited = 0
            while (queue.isNotEmpty() && visited++ < MAX_NODES) {
                val node = queue.removeFirst()
                if (node.isClickable && node.isVisibleToUser) {
                    val box = Rect().also(node::getBoundsInScreen)
                    if (Rect.intersects(box, strip)) {
                        NavButton.of(node.viewIdResourceName, node.contentDescription?.toString())?.let { nav.putIfAbsent(it, box.toBox()) }
                    }
                }
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
            }
        }
        return TaskbarLayout(if (NavButton.isGroup(nav.values, strip.width())) nav else emptyMap())
    }

    private fun Rect.toBox() = PixelBox(left, top, right, bottom)
}
