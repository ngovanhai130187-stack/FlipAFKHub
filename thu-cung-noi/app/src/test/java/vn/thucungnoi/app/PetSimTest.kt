package vn.thucungnoi.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class PetSimTest {
    private val events = mutableListOf<PetEvent>()
    private fun sim(sp: Species = Species.CAT) = PetSim(Random(1)) { events += it }.apply {
        species = sp; setBounds(0f, 24f, 400f, 800f); placeAt(200f, 700f)
    }
    private fun PetSim.run(sec: Float, each: () -> Unit = {}) = repeat((sec * 60).toInt()) { step(1 / 60f); each() }

    @Test fun staysInsideTheScreenWhateverHappens() {
        for (sp in Species.entries) for (toy in Toy.entries) {
            val s = sim(sp); s.energy = Energy.PLAYFUL; s.chooseToy(toy)
            val r = Random(9)
            repeat(12) {
                if (toy != Toy.NONE) { s.holdToy(r.nextFloat() * 500 - 50, r.nextFloat() * 900 - 50); s.releaseToy(r.nextFloat() * 6000 - 3000, r.nextFloat() * 6000 - 3000) }
                s.run(6f) {
                    assertTrue("$sp $toy x=${s.x}", s.x in 36f..364f && s.y in 60f..764f)
                    assertTrue("$sp $toy toy=${s.toyX}", toy == Toy.NONE || s.toyX in 14f..386f && s.toyY in 38f..786f)
                }
            }
        }
    }

    @Test fun strollsWhenLeftAloneThenFallsAsleep() {
        val s = sim(); s.energy = Energy.PLAYFUL
        val seen = mutableSetOf<Act>()
        s.run(110f) { seen += s.act }
        assertTrue(seen.containsAll(listOf(Act.WALK, Act.SLEEP)))
    }

    @Test fun waitsWhileTheUserIsTouchingTheScreen() {
        val s = sim(); s.energy = Energy.PLAYFUL
        s.run(50f) { s.screenTouched(); assertEquals(Act.SIT, s.act) }
    }

    @Test fun followsTheLaserAndStopsBesideIt() {
        val s = sim(); s.chooseToy(Toy.LASER)
        s.holdToy(60f, 120f); s.releaseToy(0f, 0f)
        s.run(8f)
        assertEquals(Act.SIT, s.act)
        assertTrue(abs(s.x - 60f) > 30f && hypot(s.x - 60f, s.y - 120f) < 90f)
    }

    @Test fun dogBringsTheBallBack() {
        val s = sim(Species.DOG); s.chooseToy(Toy.BALL)
        s.holdToy(200f, 700f); s.releaseToy(0f, -1500f)
        var carried = false
        s.run(12f) { carried = carried || s.carrying }
        assertTrue(carried)
        assertFalse(s.carrying)
        assertTrue(hypot(s.toyX - 200f, s.toyY - 700f) < 60f)
    }

    @Test fun catPouncesAndEventuallyLosesInterest() {
        val s = sim(); s.chooseToy(Toy.YARN)
        s.holdToy(350f, 200f); s.releaseToy(300f, 0f)
        var pounced = false
        s.run(40f) { pounced = pounced || s.act == Act.POUNCE }
        assertTrue(pounced)
        assertFalse(s.toyMoving)
    }

    @Test fun reactsToTouch() {
        val s = sim()
        s.tap(); assertEquals(Act.TAP, s.act); assertEquals(listOf(PetEvent.CALL), events)
        s.stroke(); s.run(0.1f); assertEquals(Act.PETTED, s.act); assertTrue(PetEvent.PURR in events)
        s.run(3f); assertEquals(Act.SIT, s.act)
        s.hold(100f, 100f); assertEquals(100f, s.x, 0.01f)
        s.release(shaken = true); assertEquals(Act.DIZZY, s.act)
        s.run(3.2f); assertEquals(Act.SIT, s.act)
    }

    @Test fun survivesAScreenSmallerThanItself() {
        val s = sim(); s.chooseToy(Toy.BALL); s.setBounds(0f, 0f, 40f, 40f)
        s.run(30f)
        assertEquals(20f, s.x, 0.01f)
    }
}
