package vn.thucungnoi.app

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Phân biệt chạm, vuốt ve, nhấc và lắc trên con vật.
 * Ngón tay còn quanh quẩn trên người nó và đổi hướng là vuốt ve; kéo ra khỏi người là nhấc lên.
 * Đơn vị là dp trên toàn màn hình và mili giây.
 */
class PetTouch(private val slop: Float = 8f) {
    enum class Result { NONE, STROKE, HOLD, TAP, DROP, DROP_SHAKEN }

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var turnX = 0f
    private var dir = 0
    private var moved = false
    private var holding = false
    private var stroking = false
    private val turns = ArrayDeque<Long>()

    fun down(x: Float, y: Float) {
        downX = x; downY = y; lastX = x; turnX = x; dir = 0
        moved = false; holding = false; stroking = false; turns.clear()
    }

    fun move(x: Float, y: Float, now: Long, petSize: Float): Result {
        trackTurns(x, now, if (holding) petSize * 0.5f else petSize * 0.12f)
        if (hypot(x - downX, y - downY) > slop) moved = true
        if (holding) return Result.HOLD
        if (hypot(x - downX, y - downY) > petSize * 0.55f) {
            holding = true; turns.clear()
            return Result.HOLD
        }
        if (turns.size >= 2) stroking = true
        return if (stroking) Result.STROKE else Result.NONE
    }

    fun up(now: Long): Result = when {
        holding -> if (turns.count { now - it < 1500 } >= 4) Result.DROP_SHAKEN else Result.DROP
        moved || stroking -> Result.NONE
        else -> Result.TAP
    }

    /** Ghi lại mỗi lần ngón tay đổi chiều ngang sau khi đã đi đủ xa. */
    private fun trackTurns(x: Float, now: Long, minTravel: Float) {
        val d = x - lastX
        lastX = x
        if (abs(d) < 0.01f) return
        val nd = if (d > 0) 1 else -1
        if (dir == 0) { dir = nd; return }
        if (nd != dir) {
            if (abs((x - d) - turnX) >= minTravel) turns.addLast(now)
            turnX = x - d
            dir = nd
        }
    }
}
