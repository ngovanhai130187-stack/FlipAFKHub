package com.flipafk.hub.dexb

import vn.chrelay.dexbpersonal2.core.ipc.PixelBox

/** Ba nút điều hướng của One UI. Không đụng tới Android nên test được. */
enum class NavButton(private val ids: Set<String>, private val labels: Set<String>) {
    BACK(setOf("back", "back_button"), setOf("back", "quay lại", "trở về")),
    HOME(setOf("home", "home_button"), setOf("home", "trang chủ", "màn hình chính")),
    RECENTS(
        setOf("recent_apps", "recents_button", "recent_button", "recents", "overview_button"),
        setOf("recents", "recent apps", "overview", "gần đây", "ứng dụng gần đây", "các ứng dụng gần đây")
    );

    companion object {
        fun of(viewId: String?, label: String?): NavButton? {
            val id = viewId?.substringAfterLast('/')?.lowercase()
            val text = label?.trim()?.lowercase()
            return entries.firstOrNull { id in it.ids } ?: entries.firstOrNull { text in it.labels }
        }

        /** `false` khi chưa thấy đủ, hoặc chúng nằm rải rác nên không chắc là một cụm. */
        fun isGroup(boxes: Collection<PixelBox>, taskbarWidth: Int): Boolean =
            boxes.distinct().size >= 2 && boxes.maxOf { it.right } - boxes.minOf { it.left } <= taskbarWidth / 4
    }
}
