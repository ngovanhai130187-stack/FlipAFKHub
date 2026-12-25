package com.flipafk.hub.ui.ai

/** Các đoạn cử động đã dựng sẵn trong `assets/lily`. Đoạn chuyển bắt đầu từ dáng chờ. */
internal enum class LilyClip(val folder: String, val frames: Int, val hasMouth: Boolean = false) {
    IDLE("idle", 60),
    LISTEN("listen", 45),
    THINK("think", 45),
    TALK("talk", 75, hasMouth = true),
    TO_LISTEN("toListen", 6),
    TO_THINK("toThink", 9),
    TO_TALK("toTalk", 9, hasMouth = true)
}

internal data class LilyFrame(val clip: LilyClip, val index: Int, val startsNewMove: Boolean = false)

/** Mức chuyển động, giảm dần khi máy tiết kiệm pin hoặc nóng lên. */
internal enum class LilyMotion(val framesPerSecond: Float, val step: Int) {
    FULL(15f, 1),
    REDUCED(7.5f, 2),

    /** Hình tĩnh, chỉ đổi dáng khi Lily đổi việc. */
    STILL(0f, 0)
}

internal fun LilyMood.loop(): LilyClip = when (this) {
    LilyMood.IDLE -> LilyClip.IDLE
    LilyMood.LISTENING -> LilyClip.LISTEN
    LilyMood.THINKING -> LilyClip.THINK
    LilyMood.SPEAKING -> LilyClip.TALK
}

/**
 * Chọn khung hình kế tiếp. Đổi việc thì Lily trở về dáng chờ rồi mới sang dáng mới, nên tay không nhảy.
 * Chờ lâu không ai hỏi thì đứng yên để đỡ hao pin.
 */
internal class LilyTimeline(private val idleLoopsBeforeRest: Int = 75) {
    private var clip = LilyClip.IDLE
    private var index = 0
    private var direction = 1
    private var loopsAtRest = 0

    /** Lily đang đứng yên, không cần vẽ tiếp cho tới khi đổi việc. */
    val resting: Boolean get() = clip == LilyClip.IDLE && loopsAtRest >= idleLoopsBeforeRest

    fun next(mood: LilyMood, step: Int = 1): LilyFrame {
        val target = mood.loop()
        if (target != LilyClip.IDLE) loopsAtRest = 0
        val transition = transitionOf(clip)
        when {
            // Đang chuyển dáng: đi tiếp, hoặc quay lại nếu người dùng đổi ý.
            clip.isTransition() -> {
                direction = if (loopAfter(clip) == target) 1 else -1
                // Rời một dáng để sang dáng khác thì về nhanh gấp đôi.
                val pace = if (direction < 0 && target != LilyClip.IDLE) step * 2 else step
                val moved = index + direction * pace
                return when {
                    moved >= clip.frames -> enter(target, 0)
                    moved < 0 -> if (target == LilyClip.IDLE) enter(LilyClip.IDLE, 0) else enter(transitionOf(target)!!, 0)
                    else -> LilyFrame(clip, moved.also { index = it })
                }
            }
            clip == target -> {
                index += step
                if (index >= clip.frames) {
                    index = 0
                    if (clip == LilyClip.IDLE) loopsAtRest++
                }
                return LilyFrame(clip, index)
            }
            clip == LilyClip.IDLE -> return enter(transitionOf(target)!!, 0)
            else -> return enter(transition!!, transition.frames - 1)
        }
    }

    /** Hình tĩnh đại diện cho [mood], dùng khi máy nóng hoặc tắt hiệu ứng chuyển động. */
    fun still(mood: LilyMood): LilyFrame {
        loopsAtRest = 0
        val changed = clip != mood.loop()
        clip = mood.loop()
        index = 0
        return LilyFrame(clip, 0, startsNewMove = changed)
    }

    fun wake() {
        loopsAtRest = 0
    }

    private fun enter(next: LilyClip, at: Int): LilyFrame {
        clip = next
        index = at
        return LilyFrame(next, at, startsNewMove = true)
    }

    private fun LilyClip.isTransition() = this == LilyClip.TO_LISTEN || this == LilyClip.TO_THINK || this == LilyClip.TO_TALK

    private fun transitionOf(loop: LilyClip): LilyClip? = when (loop) {
        LilyClip.LISTEN -> LilyClip.TO_LISTEN
        LilyClip.THINK -> LilyClip.TO_THINK
        LilyClip.TALK -> LilyClip.TO_TALK
        else -> null
    }

    private fun loopAfter(transition: LilyClip): LilyClip = when (transition) {
        LilyClip.TO_LISTEN -> LilyClip.LISTEN
        LilyClip.TO_THINK -> LilyClip.THINK
        else -> LilyClip.TALK
    }
}
