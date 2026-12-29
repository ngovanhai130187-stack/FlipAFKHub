package vn.thucungnoi.app

import org.junit.Assert.assertEquals
import org.junit.Test
import vn.thucungnoi.app.PetTouch.Result

class PetTouchTest {
    private val t = PetTouch()
    private var now = 0L
    private fun moves(vararg xs: Float): Result { var r = Result.NONE; for (x in xs) { now += 40; r = t.move(x, 100f, now, 72f) }; return r }

    @Test fun shortTouchIsATap() { t.down(100f, 100f); moves(102f); assertEquals(Result.TAP, t.up(now)) }

    @Test fun rubbingIsAStroke() {
        t.down(100f, 100f)
        assertEquals(Result.STROKE, moves(115f, 130f, 110f, 90f, 105f, 125f))
        assertEquals(Result.NONE, t.up(now))
    }

    @Test fun pullingAwayLiftsThePet() {
        t.down(100f, 100f)
        assertEquals(Result.HOLD, moves(120f, 150f, 200f))
        assertEquals(Result.DROP, t.up(now))
    }

    @Test fun shakingWhileLiftedMakesItDizzy() {
        t.down(100f, 100f)
        moves(150f, 220f, 120f, 220f, 120f, 220f, 120f)
        assertEquals(Result.DROP_SHAKEN, t.up(now))
        // Lắc xong giữ yên một lúc rồi mới thả thì không chóng mặt.
        t.down(100f, 100f)
        moves(150f, 220f, 120f, 220f, 120f, 220f, 120f)
        assertEquals(Result.DROP, t.up(now + 3000))
    }

    @Test fun everyAnimalHasItsOwnAudibleVoice() {
        val calls = Species.entries.map { PetVoice.synth(it, PetEvent.CALL) }
        calls.forEach { pcm -> assert(pcm.size in 2000..44100 && pcm.maxOf { it.toInt() } > 3000) }
        assertEquals(calls.size, calls.map { it.contentHashCode() }.toSet().size)
    }
}
