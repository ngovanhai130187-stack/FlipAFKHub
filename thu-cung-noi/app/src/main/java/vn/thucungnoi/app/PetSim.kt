package vn.thucungnoi.app

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.random.Random

enum class Act { SIT, WALK, SLEEP, TAP, HELD, PETTED, DIZZY, POUNCE }

enum class Toy(val label: String) {
    NONE("Không"), LASER("Chấm laser"), BALL("Bóng"), YARN("Cuộn len");

    val rolls get() = this == BALL || this == YARN
}

/** Mức hiếu động: nghỉ bao lâu giữa hai lần đi dạo, tính bằng giây. */
enum class Energy(val label: String, val restMin: Float, val restMax: Float) {
    CALM("Trầm", 40f, 90f), NORMAL("Vừa", 14f, 35f), PLAYFUL("Nghịch", 5f, 14f)
}

enum class PetEvent { CALL, PURR, DIZZY }

/**
 * Hành vi của con vật và đồ chơi. Đơn vị là dp và giây; (x, y) là tâm con vật.
 * Không dùng lớp nào của Android để chạy thử được trên máy tính.
 */
class PetSim(
    private val random: Random = Random.Default,
    private val onEvent: (PetEvent) -> Unit = {},
) {
    var species = Species.CAT
    var energy = Energy.NORMAL
    var size = 72f

    var left = 0f; private set
    var top = 0f; private set
    var right = 360f; private set
    var bottom = 700f; private set

    var x = 180f; private set
    var y = 500f; private set
    var act = Act.SIT; private set
    var actTime = 0f; private set
    /** 1 là nhìn sang phải, -1 là nhìn sang trái. */
    var facing = 1f; private set
    var speed = 0f; private set
    /** Pha bước chân, tăng theo quãng đường đi được. */
    var stride = 0f; private set
    var clock = 0f; private set

    var toy = Toy.NONE; private set
    var toyX = 0f; private set
    var toyY = 0f; private set
    var toySpin = 0f; private set
    var toyHeld = false; private set
    /** Chó đang ngậm đồ chơi mang về. */
    var carrying = false; private set
    private var toyVx = 0f
    private var toyVy = 0f
    private var homeX = 0f
    private var homeY = 0f
    /** Số lần con vật còn muốn vờn đồ chơi trước khi chán. */
    private var playsLeft = 0

    private var targetX = 0f
    private var targetY = 0f
    private var rest = 10f
    private var sinceCare = 0f
    private var sinceScreenTouch = 100f
    private var purrIn = 0f

    val toyMoving get() = toy.rolls && !toyHeld && !carrying && hypot(toyVx, toyVy) > 0f

    /** Đang có thứ chuyển động nên cần vẽ mượt. */
    val busy get() = act != Act.SIT && act != Act.SLEEP || toyMoving || toyHeld

    fun setBounds(l: Float, t: Float, r: Float, b: Float) {
        left = l; top = t; right = maxOf(r, l + 1f); bottom = maxOf(b, t + 1f)
        x = clampX(x); y = clampY(y)
        toyX = clampX(toyX, TOY_R); toyY = clampY(toyY, TOY_R)
        targetX = clampX(targetX); targetY = clampY(targetY)
        homeX = clampX(homeX, TOY_R); homeY = clampY(homeY, TOY_R)
    }

    fun placeAt(px: Float, py: Float) { x = clampX(px); y = clampY(py) }

    fun chooseToy(next: Toy) {
        if (next == toy) return
        toy = next
        carrying = false; toyHeld = false; toyVx = 0f; toyVy = 0f
        if (next == Toy.NONE) {
            if (act == Act.WALK || act == Act.POUNCE) enter(Act.SIT)
            return
        }
        toyX = clampX(if (x > (left + right) / 2) x - size * 1.6f else x + size * 1.6f, TOY_R)
        toyY = clampY(y, TOY_R)
        homeX = toyX; homeY = toyY
        playsLeft = PLAYS
        wake()
    }

    // ---- Người dùng chạm ----

    fun tap() {
        if (act == Act.HELD) return
        care()
        enter(Act.TAP)
        onEvent(PetEvent.CALL)
    }

    fun stroke() {
        care()
        if (act != Act.PETTED) { enter(Act.PETTED); purrIn = 0f }
        else actTime = min(actTime, 0.5f)
    }

    fun hold(px: Float, py: Float) {
        care()
        carrying = false
        if (act != Act.HELD) enter(Act.HELD)
        if (abs(px - x) > 1.5f) facing = if (px > x) 1f else -1f
        x = clampX(px); y = clampY(py)
    }

    fun release(shaken: Boolean) {
        if (act != Act.HELD) return
        if (shaken) { enter(Act.DIZZY); onEvent(PetEvent.DIZZY) } else enter(Act.SIT)
    }

    fun holdToy(px: Float, py: Float) {
        if (toy == Toy.NONE) return
        toyHeld = true; carrying = false
        toyX = clampX(px, TOY_R); toyY = clampY(py, TOY_R)
        playsLeft = PLAYS
        wake()
    }

    fun releaseToy(vx: Float, vy: Float) {
        toyHeld = false
        homeX = toyX; homeY = toyY
        playsLeft = PLAYS
        if (toy.rolls) {
            val v = hypot(vx, vy)
            val k = if (v > MAX_THROW) MAX_THROW / v else 1f
            toyVx = vx * k; toyVy = vy * k
        }
    }

    /** Có chạm ở nơi khác trên màn hình; Android chỉ cho biết lúc nào, không cho biết ở đâu. */
    fun screenTouched() { sinceScreenTouch = 0f }

    /** Âm lượng vừa đổi. */
    fun heardVolume() { if (act == Act.SIT || act == Act.SLEEP) { wake(); enter(Act.TAP) }; onEvent(PetEvent.CALL) }

    // ---- Theo thời gian ----

    fun step(dtRaw: Float) {
        val dt = dtRaw.coerceIn(0f, 0.2f)
        clock += dt; actTime += dt; sinceCare += dt; sinceScreenTouch += dt
        rollToy(dt)
        when (act) {
            Act.HELD -> speed = 0f
            Act.TAP -> if (actTime > 0.7f) enter(Act.SIT)
            Act.PETTED -> {
                purrIn -= dt
                if (purrIn <= 0f) { purrIn = 1.3f; onEvent(PetEvent.PURR) }
                if (actTime > 2.2f) enter(Act.SIT)
            }
            Act.DIZZY -> if (actTime > 3f) enter(Act.SIT)
            Act.SLEEP -> if (actTime > rest) { sinceCare = 0f; enter(Act.SIT) }
            Act.POUNCE -> pounce(dt)
            Act.SIT, Act.WALK -> think(dt)
        }
        if (carrying) { toyX = clampX(x + facing * size * 0.42f, TOY_R); toyY = clampY(y + size * 0.12f, TOY_R) }
    }

    private fun think(dt: Float) {
        if (carrying) {
            if (go(homeX, homeY, dt, size * 0.3f)) {
                carrying = false; toyVx = 0f; toyVy = 0f
                care(); enter(Act.TAP); onEvent(PetEvent.CALL)
                playsLeft = 0
            }
            return
        }
        if (toy == Toy.LASER) {
            // Đứng cạnh chấm sáng để không che chỗ đang trỏ.
            val side = if (x < toyX) -1f else 1f
            val spot = toyX + side * size * 0.75f
            val sx = if (spot < left + size / 2 || spot > right - size / 2) toyX - side * size * 0.75f else spot
            if (act == Act.WALK || hypot(clampX(sx) - x, clampY(toyY) - y) > size * 0.45f) {
                if (go(sx, toyY, dt, 3f)) { facing = if (toyX >= x) 1f else -1f; enter(Act.SIT) }
            } else idle()
            return
        }
        if (toy.rolls && (toyHeld || playsLeft > 0)) {
            val d = hypot(toyX - x, toyY - y)
            if (toyHeld) {
                // Ngồi nhìn, chỉ chạy lại khi đồ chơi ở xa.
                if (d > size * 2.2f || act == Act.WALK && d > size * 1.2f) go(toyX, toyY, dt, size)
                else { look(toyX); if (act == Act.WALK) enter(Act.SIT) }
                return
            }
            if (species == Species.CAT && d in size * 0.7f..size * 1.5f && act == Act.WALK) {
                look(toyX); enter(Act.POUNCE); return
            }
            if (go(toyX, toyY, dt, size * 0.35f)) reachToy()
            return
        }
        if (act == Act.WALK) { if (go(targetX, targetY, dt, 3f, stroll = true)) enter(Act.SIT) } else idle()
    }

    private fun idle() {
        speed = 0f
        if (sinceCare > SLEEPY_AFTER && actTime > 6f) { enter(Act.SLEEP); return }
        // Đang gõ hay đang bấm thì con vật ngồi yên, không đi lại.
        if (toy == Toy.LASER || actTime < rest || sinceScreenTouch < QUIET_AFTER_TOUCH) return
        val r = size / 2
        // Thường dạo ở mép dưới, thỉnh thoảng men theo hai bên, để ít che nội dung.
        if (random.nextFloat() < 0.7f) {
            targetX = left + r + random.nextFloat() * (right - left - size)
            targetY = bottom - r - random.nextFloat() * size * 0.8f
        } else {
            targetX = if (random.nextBoolean()) left + r else right - r
            targetY = top + (bottom - top) * (0.35f + 0.55f * random.nextFloat())
        }
        targetX = clampX(targetX); targetY = clampY(targetY)
        enter(Act.WALK)
    }

    private fun pounce(dt: Float) {
        speed = 0f
        if (!toy.rolls || toyHeld) { enter(Act.SIT); return }
        if (actTime < 0.55f) return
        val d = hypot(toyX - x, toyY - y)
        val step = 620f * dt
        if (d <= maxOf(size * 0.35f, step)) reachToy()
        else { look(toyX); x = clampX(x + (toyX - x) / d * step); y = clampY(y + (toyY - y) / d * step); speed = 620f }
        if (actTime > 1.3f && act == Act.POUNCE) enter(Act.WALK)
    }

    private fun reachToy() {
        playsLeft--
        care()
        if (species == Species.DOG && hypot(homeX - x, homeY - y) > size) {
            carrying = true; toyVx = 0f; toyVy = 0f; enter(Act.WALK); return
        }
        if (playsLeft <= 0) { enter(Act.SIT); return }
        // Hất đồ chơi đi rồi đuổi tiếp, hướng vào phía rộng hơn của màn hình.
        val dir = if (toyX > (left + right) / 2) -1f else 1f
        toyVx = dir * (180f + random.nextFloat() * 260f)
        toyVy = (random.nextFloat() - 0.5f) * 260f
        enter(Act.TAP)
    }

    /** Đi về phía (tx, ty); trả về true khi đã tới trong khoảng [near]. */
    private fun go(tx0: Float, ty0: Float, dt: Float, near: Float, stroll: Boolean = false): Boolean {
        val tx = clampX(tx0); val ty = clampY(ty0)
        val dx = tx - x; val dy = ty - y; val d = hypot(dx, dy)
        if (d <= near) { speed = 0f; return true }
        if (act != Act.WALK) enter(Act.WALK)
        val want = if (stroll) species.walk else (d * 2.4f).coerceIn(species.walk, species.run)
        speed += (want - speed) * min(1f, dt * 7f)
        if (abs(dx) > 4f) look(tx)
        val s = min(speed * dt, d)
        x += dx / d * s; y += dy / d * s
        stride += s / size
        return d - s <= near
    }

    private fun rollToy(dt: Float) {
        if (!toyMoving) return
        toyX += toyVx * dt; toyY += toyVy * dt
        toySpin += toyVx * dt / TOY_R
        if (toyX < left + TOY_R || toyX > right - TOY_R) { toyX = clampX(toyX, TOY_R); toyVx *= -0.7f }
        if (toyY < top + TOY_R || toyY > bottom - TOY_R) { toyY = clampY(toyY, TOY_R); toyVy *= -0.7f }
        val v = hypot(toyVx, toyVy)
        val next = v - (v * 1.1f + 25f) * dt
        if (next < 8f) { toyVx = 0f; toyVy = 0f } else { toyVx *= next / v; toyVy *= next / v }
    }

    private fun look(tx: Float) { facing = if (tx >= x) 1f else -1f }
    private fun care() { sinceCare = 0f }
    private fun wake() { care(); if (act == Act.SLEEP) enter(Act.SIT) }

    private fun enter(next: Act) {
        act = next; actTime = 0f
        if (next != Act.WALK) speed = 0f
        rest = when (next) {
            Act.SLEEP -> 60f + random.nextFloat() * 120f
            else -> energy.restMin + random.nextFloat() * (energy.restMax - energy.restMin)
        }
    }

    private fun clampX(v: Float, r: Float = size / 2) =
        if (right - left < 2 * r) (left + right) / 2 else v.coerceIn(left + r, right - r)
    private fun clampY(v: Float, r: Float = size / 2) =
        if (bottom - top < 2 * r) (top + bottom) / 2 else v.coerceIn(top + r, bottom - r)

    companion object {
        const val TOY_R = 14f
        const val SLEEPY_AFTER = 60f
        const val QUIET_AFTER_TOUCH = 2.5f
        private const val PLAYS = 4
        private const val MAX_THROW = 1600f
    }
}
