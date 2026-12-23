package com.flipafk.hub.dex

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Toán học vùng kéo cạnh / góc cửa sổ & hình dạng con trỏ chuột (chuyển ngữ từ `ResizeGeometry.java`
 * của Open Android DeX — thuần Kotlin, kiểm chứng Unit Test trên JVM):
 * - Vùng bắt chuột nằm 8dp bên ngoài viền cửa sổ + 3dp bên trong + 22dp mỗi góc để kéo chéo cực dễ.
 * - Tự động trừ vùng bị cửa sổ phía trên / Taskbar che khuất (`reachable`).
 * - Kẹp giới hạn kéo (`resized`) không nhỏ hơn `MIN_SIZE_DP` (220dp) và không tràn xuống Taskbar.
 */
object DexResizeGeometry {

    const val OUTSIDE_DP = 8f
    const val INSIDE_DP = 3f
    const val CORNER_DP = 22f
    const val MIN_SIZE_DP = 220f

    const val LEFT = 1
    const val TOP = 2
    const val RIGHT = 4
    const val BOTTOM = 8

    enum class CursorShape(val cssName: String) {
        DEFAULT("default"),
        EW_RESIZE("ew-resize"),
        NS_RESIZE("ns-resize"),
        NWSE_RESIZE("nwse-resize"),
        NESW_RESIZE("nesw-resize")
    }

    data class GrabSizes(val outside: Int, val inside: Int, val corner: Int)

    fun sizes(density: Float): GrabSizes {
        val d = if (density > 0f) density else 1f
        return GrabSizes(
            outside = max(2, (OUTSIDE_DP * d).roundToInt()),
            inside = max(1, (INSIDE_DP * d).roundToInt()),
            corner = max(4, (CORNER_DP * d).roundToInt())
        )
    }

    fun edgesAt(w: WindowBoundsPx, s: GrabSizes, x: Int, y: Int): Int {
        if (x < w.left - s.outside || x >= w.right + s.outside ||
            y < w.top - s.outside || y >= w.bottom + s.outside
        ) {
            return 0
        }
        if (x >= w.left + s.inside && x < w.right - s.inside &&
            y >= w.top + s.inside && y < w.bottom - s.inside
        ) {
            return 0
        }
        var left = x < w.left + s.inside
        var right = x >= w.right - s.inside
        var top = y < w.top + s.inside
        var bottom = y >= w.bottom - s.inside

        if (left && right) {
            if (x - w.left < w.right - x) right = false else left = false
        }
        if (top && bottom) {
            if (y - w.top < w.bottom - y) bottom = false else top = false
        }

        if ((left || right) && !top && !bottom) {
            top = y < w.top + s.corner
            bottom = y >= w.bottom - s.corner
            if (top && bottom) {
                if (y - w.top < w.bottom - y) bottom = false else top = false
            }
        } else if ((top || bottom) && !left && !right) {
            left = x < w.left + s.corner
            right = x >= w.right - s.corner
            if (left && right) {
                if (x - w.left < w.right - x) right = false else left = false
            }
        }
        return (if (left) LEFT else 0) or
            (if (top) TOP else 0) or
            (if (right) RIGHT else 0) or
            (if (bottom) BOTTOM else 0)
    }

    fun shapeFor(edges: Int): CursorShape {
        val h = (edges and (LEFT or RIGHT)) != 0
        val v = (edges and (TOP or BOTTOM)) != 0
        if (h && v) {
            return if (((edges and LEFT) != 0) == ((edges and TOP) != 0)) {
                CursorShape.NWSE_RESIZE
            } else {
                CursorShape.NESW_RESIZE
            }
        }
        if (h) return CursorShape.EW_RESIZE
        if (v) return CursorShape.NS_RESIZE
        return CursorShape.DEFAULT
    }

    fun bands(w: WindowBoundsPx, s: GrabSizes): List<WindowBoundsPx> {
        val o = s.outside
        val i = s.inside
        val midTop = w.top + i
        val midBottom = max(midTop, w.bottom - i)
        return listOf(
            WindowBoundsPx(w.left - o, w.top - o, w.right + o, midTop),
            WindowBoundsPx(w.left - o, midBottom, w.right + o, w.bottom + o),
            WindowBoundsPx(w.left - o, midTop, w.left + i, midBottom),
            WindowBoundsPx(w.right - i, midTop, w.right + o, midBottom)
        )
    }

    fun reachable(
        windowsTopFirst: List<WindowBoundsPx>,
        resizable: BooleanArray,
        display: WindowBoundsPx,
        covers: List<WindowBoundsPx>,
        s: GrabSizes
    ): List<List<List<WindowBoundsPx>>> {
        val out = ArrayList<List<List<WindowBoundsPx>>>(windowsTopFirst.size)
        val above = ArrayList<WindowBoundsPx>(covers)
        for (n in windowsTopFirst.indices) {
            val w = windowsTopFirst[n]
            val perBand = ArrayList<List<WindowBoundsPx>>()
            if (resizable.getOrElse(n) { false }) {
                for (band in bands(w, s)) {
                    var parts = listOfNotNull(intersect(band, display))
                    for (cover in above) {
                        parts = subtract(parts, cover)
                    }
                    perBand.add(parts)
                }
            }
            out.add(perBand)
            above.add(if (resizable.getOrElse(n) { false }) inflate(w, s.outside) else w)
        }
        return out
    }

    fun resized(
        start: WindowBoundsPx,
        edges: Int,
        dx: Int,
        dy: Int,
        minW: Int,
        minH: Int,
        limits: WindowBoundsPx
    ): WindowBoundsPx {
        var l = start.left
        var t = start.top
        var r = start.right
        var b = start.bottom
        val mw = min(minW, start.width)
        val mh = min(minH, start.height)

        if ((edges and LEFT) != 0) {
            val lo = min(limits.left, start.left)
            l = clamp(start.left + dx, lo, start.right - mw)
        } else if ((edges and RIGHT) != 0) {
            val hi = max(limits.right, start.right)
            r = clamp(start.right + dx, start.left + mw, hi)
        }
        if ((edges and TOP) != 0) {
            val lo = min(limits.top, start.top)
            t = clamp(start.top + dy, lo, start.bottom - mh)
        } else if ((edges and BOTTOM) != 0) {
            val hi = max(limits.bottom, start.bottom)
            b = clamp(start.bottom + dy, start.top + mh, hi)
        }

        val lastColumn = limits.right - 1
        if (l <= 4 && r >= lastColumn) {
            if ((edges and RIGHT) != 0) {
                r = lastColumn - 1
            } else if ((edges and LEFT) != 0) {
                l = 5
            }
        }
        return WindowBoundsPx(l, t, r, b)
    }

    fun inflate(r: WindowBoundsPx, by: Int): WindowBoundsPx =
        WindowBoundsPx(r.left - by, r.top - by, r.right + by, r.bottom + by)

    fun intersect(a: WindowBoundsPx, b: WindowBoundsPx): WindowBoundsPx? {
        val l = max(a.left, b.left)
        val t = max(a.top, b.top)
        val r = min(a.right, b.right)
        val bt = min(a.bottom, b.bottom)
        return if (l < r && t < bt) WindowBoundsPx(l, t, r, bt) else null
    }

    fun subtract(rects: List<WindowBoundsPx>, cut: WindowBoundsPx): List<WindowBoundsPx> {
        val out = ArrayList<WindowBoundsPx>()
        for (a in rects) {
            val x = intersect(a, cut)
            if (x == null) {
                out.add(a)
                continue
            }
            if (a.top < x.top) out.add(WindowBoundsPx(a.left, a.top, a.right, x.top))
            if (x.bottom < a.bottom) out.add(WindowBoundsPx(a.left, x.bottom, a.right, a.bottom))
            if (a.left < x.left) out.add(WindowBoundsPx(a.left, x.top, x.left, x.bottom))
            if (x.right < a.right) out.add(WindowBoundsPx(x.right, x.top, a.right, x.bottom))
        }
        return out
    }

    private fun clamp(v: Int, lo: Int, hi: Int): Int {
        if (hi < lo) return lo
        return v.coerceIn(lo, hi)
    }
}
