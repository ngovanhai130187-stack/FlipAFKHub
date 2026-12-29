package vn.thucungnoi.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Vẽ con vật và đồ chơi hoàn toàn bằng nét vector, không dùng ảnh.
 * Mỗi con vật vẽ trong ô 100×100, chân chạm đất ở y = 94, quay mặt sang phải.
 */
class PetArt {
    private enum class Eyes { OPEN, CLOSED, HAPPY, DIZZY, WIDE }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val path = Path()
    private val clip = Path()
    private val oval = RectF()

    private lateinit var c: Canvas
    private lateinit var coat: Coat

    /** Vẽ con vật có tâm tại (cx, cy) với cạnh ô là [sizePx]. */
    fun drawPet(canvas: Canvas, sim: PetSim, coat: Coat, cx: Float, cy: Float, sizePx: Float) {
        c = canvas
        this.coat = coat
        val s = sizePx / 100f
        c.save()
        c.translate(cx - sizePx / 2, cy - sizePx / 2)
        c.scale(s, s)
        c.save()
        if (sim.facing < 0) c.scale(-1f, 1f, 50f, 0f)
        if (sim.act != Act.HELD) shadow()
        if (sim.species == Species.PENGUIN) penguin(sim) else beast(sim)
        c.restore()
        extras(sim)
        c.restore()
    }

    private fun beast(sim: PetSim) {
        val sp = sim.species
        val t = sim.clock
        when (sim.act) {
            Act.WALK -> walking(sp, sim)
            Act.POUNCE -> {
                if (sim.speed > 0f) {
                    c.rotate(-10f, 50f, 60f); walking(sp, sim)
                } else {
                    // Rình: hạ thấp người, lắc mông lấy đà.
                    c.translate(sin(t * 26f) * 1.6f, 7f)
                    c.scale(1f, 0.92f, 50f, 94f)
                    walking(sp, sim)
                }
            }
            Act.SLEEP -> sleeping(sp, t)
            Act.HELD -> held(sp, t)
            Act.SIT, Act.TAP, Act.PETTED, Act.DIZZY -> sitting(sp, sim)
        }
    }

    // ---- Dáng ----

    private fun walking(sp: Species, sim: PetSim) {
        val fast = (sim.speed / sp.run).coerceIn(0f, 1f)
        val p = sim.stride * 2f * PI.toFloat() * (1.5f - 0.7f * fast)
        val swing = 6f + 9f * fast
        val bob = abs(sin(p)) * (1.5f + 3f * fast)
        val low = if (sp == Species.CAPYBARA || sp == Species.PIG) 3f else 0f
        val fat = if (sp == Species.CAPYBARA || sp == Species.PIG) 3f else 0f
        tail(sp, 19f, 60f - bob, sim.clock, fast)
        val far = shade(coat.base, 0.86f)
        leg(28f, 72f - bob, sin(p + 0.6f) * swing, far)
        leg(58f, 72f - bob, sin(p + PI.toFloat() + 0.6f) * swing, far)
        path.rewind()
        oval.set(15f, 47f - bob - fat, 72f, 84f - bob + low)
        path.addRoundRect(oval, 19f, 19f, Path.Direction.CW)
        blob(path, coat.base)
        marks(path, oval)
        ellipse(45f, 80f - bob + low, 17f, 4.5f, coat.light, outline = false)
        leg(22f, 74f - bob, sin(p + PI.toFloat()) * swing, coat.base)
        leg(63f, 74f - bob, sin(p) * swing, coat.base)
        head(sp, 70f, 43f - bob * 1.2f, 0.86f, eyes(sim.clock), sim.clock)
    }

    private fun sitting(sp: Species, sim: PetSim) {
        val t = sim.clock
        val breathe = sin(t * 2.2f) * 0.7f
        val dizzy = sim.act == Act.DIZZY
        val petted = sim.act == Act.PETTED
        tail(sp, 27f, 84f, t, if (petted) 1f else 0f)
        path.rewind()
        path.moveTo(48f, 52f + breathe)
        path.cubicTo(66f, 52f + breathe, 73f, 74f, 71f, 87f)
        path.cubicTo(70f, 94f, 62f, 94f, 48f, 94f)
        path.cubicTo(34f, 94f, 26f, 94f, 25f, 87f)
        path.cubicTo(23f, 74f, 30f, 52f + breathe, 48f, 52f + breathe)
        path.close()
        blob(path, coat.base)
        oval.set(24f, 52f, 72f, 94f)
        marks(path, oval)
        ellipse(50f, 77f, 12f, 13f, coat.light, outline = false)
        ellipse(33f, 91f, 9f, 4.5f, coat.base)
        ellipse(65f, 91f, 9f, 4.5f, coat.base)
        paw(44f, 77f, 94f)
        if (sim.act == Act.TAP) {
            // Giơ một chân trước chào.
            val up = sin(min(sim.actTime / 0.7f, 1f) * PI.toFloat())
            c.save()
            c.rotate(-140f * up, 61f, 70f)
            paw(61f - 4f * (1f - up), 70f, 94f - 2f * up)
            c.restore()
        } else paw(57f, 77f, 94f)
        val sway = when {
            dizzy -> sin(t * 7f) * 6f
            petted -> sin(t * 5f) * 3f
            else -> 0f
        }
        val e = when { dizzy -> Eyes.DIZZY; petted -> Eyes.HAPPY; sim.act == Act.TAP -> Eyes.HAPPY; else -> eyes(t) }
        head(sp, 51f + sway, 37f + breathe, 1f, e, t)
    }

    private fun sleeping(sp: Species, t: Float) {
        val breathe = sin(t * 1.6f) * 1.4f
        path.rewind()
        path.moveTo(12f, 84f)
        path.cubicTo(12f, 62f - breathe, 32f, 56f - breathe, 50f, 57f - breathe)
        path.cubicTo(74f, 57f - breathe, 88f, 68f, 88f, 84f)
        path.cubicTo(88f, 94f, 78f, 94f, 50f, 94f)
        path.cubicTo(22f, 94f, 12f, 94f, 12f, 84f)
        path.close()
        blob(path, coat.base)
        oval.set(12f, 57f, 88f, 94f)
        marks(path, oval)
        head(sp, 66f, 70f - breathe * 0.4f, 0.82f, Eyes.CLOSED, t)
        // Đuôi vòng ra trước.
        if (sp.tail == Tail.LONG || sp.tail == Tail.RINGED || sp.tail == Tail.WAG) {
            path.rewind()
            path.moveTo(17f, 84f)
            path.quadTo(24f, 93f, 44f, 90f)
            thick(path, if (sp.tail == Tail.RINGED) 11f else 8f, coat.base)
            if (sp.tail == Tail.RINGED) rings(8f)
        }
    }

    private fun held(sp: Species, t: Float) {
        val sw = sin(t * 5f) * 5f
        c.rotate(sw * 0.6f, 50f, 20f)
        tail(sp, 38f, 82f, t, 0.4f)
        path.rewind()
        oval.set(33f, 44f, 67f, 89f)
        path.addRoundRect(oval, 17f, 17f, Path.Direction.CW)
        dangling(40f, 82f, sw); dangling(60f, 82f, -sw)
        blob(path, coat.base)
        marks(path, oval)
        ellipse(50f, 70f, 10f, 14f, coat.light, outline = false)
        dangling(37f, 56f, 8f + sw); dangling(63f, 56f, -8f - sw)
        head(sp, 50f, 32f, 0.95f, Eyes.WIDE, t)
    }

    // ---- Bộ phận ----

    private fun leg(x: Float, y: Float, swing: Float, color: Int) {
        line.strokeWidth = 11.5f; line.color = coat.ink
        c.drawLine(x, y, x + swing, 89f - abs(swing) * 0.15f, line)
        line.strokeWidth = 8f; line.color = color
        c.drawLine(x, y - 3f, x + swing, 89f - abs(swing) * 0.15f, line)
    }

    private fun paw(x: Float, y0: Float, y1: Float) {
        line.strokeWidth = 11.5f; line.color = coat.ink
        c.drawLine(x, y0 + 4f, x, y1 - 5f, line)
        line.strokeWidth = 8f; line.color = coat.base
        c.drawLine(x, y0, x, y1 - 5f, line)
    }

    private fun dangling(x: Float, y: Float, dx: Float) {
        line.strokeWidth = 12f; line.color = coat.ink
        c.drawLine(x, y, x + dx * 0.4f, y + 12f, line)
        line.strokeWidth = 8.5f; line.color = coat.base
        c.drawLine(x, y, x + dx * 0.4f, y + 12f, line)
    }

    private fun tail(sp: Species, x: Float, y: Float, t: Float, excite: Float) {
        val w = sin(t * (2f + 10f * excite)) * (4f + 4f * excite)
        path.rewind()
        path.moveTo(x + 4f, y)
        when (sp.tail) {
            Tail.LONG -> {
                path.cubicTo(x - 14f, y + 2f, x - 14f + w * 0.4f, y - 16f, x - 8f + w, y - 28f)
                thick(path, 7f, coat.base)
            }
            Tail.WAG -> {
                val f = sin(t * (5f + 14f * excite)) * 7f
                path.quadTo(x - 9f, y - 4f, x - 9f + f, y - 18f)
                thick(path, 9f, coat.base)
            }
            Tail.RINGED -> {
                path.cubicTo(x - 10f, y + 3f, x - 17f, y - 10f, x - 12f + w * 0.7f, y - 24f)
                thick(path, 13f, coat.base)
                rings(10f)
            }
            Tail.CURLY -> {
                path.rewind()
                path.moveTo(x + 2f, y - 2f)
                path.cubicTo(x - 12f, y - 1f, x - 10f, y - 13f, x - 4f, y - 9f)
                path.cubicTo(x + 1f, y - 5f, x - 9f, y - 1f, x - 12f, y - 7f + w * 0.3f)
                thick(path, 2.6f, shade(coat.base, 0.85f))
            }
            Tail.STUB, Tail.NONE -> Unit
        }
    }

    /** Khoang đuôi dọc theo nét vừa đặt trong [path]. */
    private fun rings(width: Float) {
        line.strokeWidth = width
        line.color = coat.accent
        line.strokeCap = Paint.Cap.BUTT
        line.pathEffect = ringEffect
        c.drawPath(path, line)
        line.pathEffect = null
        line.strokeCap = Paint.Cap.ROUND
    }

    private fun head(sp: Species, cx: Float, cy: Float, k: Float, eyes: Eyes, t: Float) {
        c.save()
        c.translate(cx, cy)
        c.scale(k, k)
        ears(sp, t)
        path.rewind()
        when (sp) {
            Species.CAPYBARA -> {
                // Đầu vuông dài, mõm cùn.
                oval.set(-23f, -19f, 27f, 21f)
                path.addRoundRect(oval, 15f, 15f, Path.Direction.CW)
            }
            Species.DOG -> { oval.set(-24f, -20f, 25f, 21f); path.addRoundRect(oval, 21f, 20f, Path.Direction.CW) }
            else -> { oval.set(-26f, -20f, 26f, 21f); path.addOval(oval, Path.Direction.CW) }
        }
        blob(path, coat.base)
        headMarks(sp)
        muzzle(sp)
        face(sp, eyes)
        c.restore()
    }

    private fun ears(sp: Species, t: Float) {
        val twitch = if (t % 5f < 0.18f) 5f else 0f
        for (side in intArrayOf(-1, 1)) {
            c.save()
            c.scale(side.toFloat(), 1f)
            c.rotate(if (side > 0) twitch else 0f, 16f, -14f)
            when (sp.ears) {
                Ears.POINTY -> {
                    tri(7f, -17f, 21f, -34f, 25f, -8f, coat.base, true)
                    tri(13f, -18f, 20f, -28f, 22f, -13f, 0xFFF2A3A0.toInt(), false)
                }
                Ears.ROUND -> {
                    val r = if (sp == Species.CAPYBARA) 5.5f else 8.5f
                    ellipse(17f, -18f, r, r, if (sp == Species.RACCOON) coat.accent else shade(coat.base, 0.85f))
                    if (sp == Species.RACCOON) ellipse(17f, -17f, 4.5f, 4.5f, coat.light, outline = false)
                }
                Ears.FOLDED -> tri(6f, -17f, 27f, -27f, 22f, -6f, coat.accent.let { if (coat.mark == Mark.SPOTS) coat.base else it }, true)
                Ears.FLOPPY, Ears.NONE -> Unit
            }
            c.restore()
        }
    }

    private fun headMarks(sp: Species) {
        c.save()
        c.clipPath(path)
        when (coat.mark) {
            Mark.STRIPES -> {
                line.color = coat.accent; line.strokeWidth = 3.4f
                c.drawLine(3f, -20f, 3f, -11f, line)
                c.drawLine(-5f, -19f, -4f, -12f, line)
                c.drawLine(11f, -19f, 10f, -12f, line)
                c.drawLine(-27f, 3f, -19f, 3f, line)
                c.drawLine(-26f, 9f, -19f, 8f, line)
            }
            Mark.PATCHES -> {
                ellipse(-18f, -13f, 16f, 14f, coat.accent, outline = false)
                if (sp == Species.CAT) ellipse(24f, -16f, 12f, 11f, 0xFF4B4340.toInt(), outline = false)
            }
            Mark.SPOTS -> ellipse(17f, -17f, 12f, 9f, coat.accent, outline = false)
            Mark.NONE -> Unit
        }
        if (sp == Species.RACCOON) {
            ellipse(3f, -10f, 26f, 6f, coat.light, outline = false)
            ellipse(-9f, 0f, 12f, 7.5f, coat.accent, outline = false)
            ellipse(17f, 0f, 11f, 7.5f, coat.accent, outline = false)
        }
        c.restore()
        // Tai cụp phủ lên hai bên đầu nên vẽ sau.
        if (sp.ears == Ears.FLOPPY) for (side in intArrayOf(-1, 1)) {
            path.rewind()
            path.moveTo(side * 13f, -20f)
            path.cubicTo(side * 25f, -24f, side * 33f, -8f, side * 29f, 7f)
            path.cubicTo(side * 26f, 15f, side * 19f, 9f, side * 19f, -2f)
            path.cubicTo(side * 19f, -10f, side * 16f, -15f, side * 13f, -20f)
            path.close()
            blob(path, coat.accent)
        }
    }

    private fun muzzle(sp: Species) {
        when (sp) {
            Species.PIG -> {
                ellipse(5f, 7f, 10f, 7.5f, coat.light)
                ellipse(1.5f, 7f, 1.7f, 2.8f, coat.ink, outline = false)
                ellipse(8.5f, 7f, 1.7f, 2.8f, coat.ink, outline = false)
            }
            Species.CAPYBARA -> {
                oval.set(-7f, -1f, 25f, 19f)
                fill.color = coat.light
                c.drawRoundRect(oval, 9f, 9f, fill)
                ellipse(4f, 5f, 1.8f, 2.4f, coat.ink, outline = false)
                ellipse(15f, 5f, 1.8f, 2.4f, coat.ink, outline = false)
            }
            else -> {
                ellipse(4f, 10f, if (sp == Species.DOG) 13f else 11f, 8.5f, coat.light, outline = false)
                val r = if (sp == Species.DOG) 4.6f else 3f
                ellipse(4f, 5.5f, r, r * 0.72f, if (sp == Species.CAT) 0xFFDE7C78.toInt() else coat.ink, outline = false)
            }
        }
    }

    private fun face(sp: Species, eyes: Eyes) {
        val spread = if (sp == Species.CAPYBARA) 14f else 12.5f
        val ey = if (sp == Species.CAPYBARA) -7f else -2f
        eye(4f - spread, ey, eyes, sp); eye(4f + spread, ey, eyes, sp)
        // Má hồng.
        fill.color = 0x55F07C7C
        c.drawOval(4f - spread - 6f, ey + 6f, 4f - spread + 3f, ey + 11f, fill)
        c.drawOval(4f + spread - 1f, ey + 6f, 4f + spread + 7f, ey + 11f, fill)
        if (sp == Species.PIG) {
            mouth(5f, 14.5f, 4f)
        } else mouth(if (sp == Species.CAPYBARA) 9.5f else 4f, if (sp == Species.CAPYBARA) 11f else 9f, 4f)
        if (sp == Species.CAT) {
            line.color = coat.ink; line.strokeWidth = 0.9f
            c.drawLine(18f, 9f, 28f, 7f, line); c.drawLine(18f, 12f, 28f, 13f, line)
            c.drawLine(-11f, 9f, -21f, 7f, line); c.drawLine(-11f, 12f, -21f, 13f, line)
        }
        if (sp == Species.DOG && eyes == Eyes.HAPPY) {
            fill.color = 0xFFF08A8A.toInt()
            c.drawRoundRect(1f, 13f, 7f, 21f, 3f, 3f, fill)
        }
    }

    private fun mouth(x: Float, y: Float, w: Float) {
        line.color = coat.ink; line.strokeWidth = 1.5f
        path.rewind()
        path.moveTo(x - w, y + 1.5f)
        path.quadTo(x - w * 0.5f, y + 5f, x, y + 1f)
        path.quadTo(x + w * 0.5f, y + 5f, x + w, y + 1.5f)
        c.drawPath(path, line)
    }

    private fun eye(x: Float, y: Float, mode: Eyes, sp: Species) {
        val onMask = sp == Species.RACCOON
        line.color = if (onMask) coat.light else coat.eye.let { if (it.luma() > 140) it else coat.ink }
        line.strokeWidth = 2f
        when (mode) {
            Eyes.OPEN, Eyes.WIDE -> {
                val r = if (mode == Eyes.WIDE) 5f else if (sp == Species.CAPYBARA) 2.9f else 3.9f
                if (onMask) ellipse(x, y, r + 1.2f, r + 1.6f, coat.light, outline = false)
                ellipse(x, y, r, r * 1.15f, coat.eye, outline = false)
                if (coat.eye.luma() > 140) ellipse(x, y, r * 0.38f, r * 0.9f, coat.ink, outline = false)
                ellipse(x + r * 0.3f, y - r * 0.45f, r * 0.34f, r * 0.34f, Color.WHITE, outline = false)
            }
            Eyes.CLOSED -> c.drawArc(x - 4f, y - 4f, x + 4f, y + 3f, 20f, 140f, false, line)
            Eyes.HAPPY -> c.drawArc(x - 4f, y - 2f, x + 4f, y + 6f, 200f, 140f, false, line)
            Eyes.DIZZY -> {
                c.drawLine(x - 3f, y - 3f, x + 3f, y + 3f, line)
                c.drawLine(x - 3f, y + 3f, x + 3f, y - 3f, line)
            }
        }
    }

    private fun marks(shape: Path, b: RectF) {
        if (coat.mark == Mark.NONE) return
        c.save()
        clip.set(shape)
        c.clipPath(clip)
        val w = b.width(); val h = b.height()
        when (coat.mark) {
            Mark.STRIPES -> {
                line.color = coat.accent; line.strokeWidth = 4f
                for (i in 0..2) {
                    val x = b.left + w * (0.22f + 0.2f * i)
                    c.drawLine(x, b.top - 2f, x - 2f, b.top + h * 0.3f, line)
                }
            }
            Mark.PATCHES -> {
                ellipse(b.left + w * 0.2f, b.top + h * 0.3f, w * 0.22f, h * 0.35f, coat.accent, outline = false)
                ellipse(b.left + w * 0.86f, b.top + h * 0.55f, w * 0.16f, h * 0.25f, coat.accent, outline = false)
            }
            Mark.SPOTS -> {
                ellipse(b.left + w * 0.2f, b.top + h * 0.3f, w * 0.11f, h * 0.16f, coat.accent, outline = false)
                ellipse(b.left + w * 0.48f, b.top + h * 0.1f, w * 0.1f, h * 0.13f, coat.accent, outline = false)
                ellipse(b.left + w * 0.84f, b.top + h * 0.62f, w * 0.08f, h * 0.13f, coat.accent, outline = false)
            }
            Mark.NONE -> Unit
        }
        c.restore()
        // Nét viền bị hoa văn đè lên, vẽ lại.
        line.color = coat.ink; line.strokeWidth = OUTLINE
        c.drawPath(clip, line)
    }

    // ---- Cánh cụt ----

    private fun penguin(sim: PetSim) {
        val t = sim.clock
        val sp = sim.species
        var flap = 8f + sin(t * 2f) * 3f
        var eyes = eyes(t)
        when (sim.act) {
            Act.WALK, Act.POUNCE -> {
                if (sim.speed > sp.run * 0.45f) {
                    // Đi nhanh thì nằm trượt trên bụng.
                    c.translate(6f, 21f)
                    c.rotate(78f, 50f, 60f)
                    flap = 35f + sin(t * 20f) * 6f
                } else {
                    val p = sim.stride * 11f
                    c.rotate(sin(p) * 8f, 50f, 92f)
                    foot(41f, 91f - maxOf(0f, sin(p)) * 5f); foot(59f, 91f - maxOf(0f, -sin(p)) * 5f)
                    flap = 22f
                }
            }
            Act.TAP -> { flap = 40f + sin(sim.actTime * 22f) * 28f; eyes = Eyes.HAPPY }
            Act.PETTED -> { c.rotate(sin(t * 5f) * 5f, 50f, 92f); flap = 30f; eyes = Eyes.HAPPY }
            Act.DIZZY -> { c.rotate(sin(t * 7f) * 9f, 50f, 92f); flap = 45f; eyes = Eyes.DIZZY }
            Act.HELD -> { c.rotate(sin(t * 5f) * 6f, 50f, 15f); flap = 55f + sin(t * 18f) * 22f; eyes = Eyes.WIDE }
            Act.SLEEP -> { c.scale(1.08f, 0.88f + sin(t * 1.6f) * 0.015f, 50f, 94f); flap = 4f; eyes = Eyes.CLOSED }
            Act.SIT -> Unit
        }
        if (sim.act != Act.WALK) { foot(41f, 91f); foot(59f, 91f) }
        flipper(-1, flap)
        path.rewind()
        path.moveTo(50f, 14f)
        path.cubicTo(71f, 14f, 73f, 34f, 74f, 50f)
        path.cubicTo(79f, 74f, 72f, 91f, 50f, 91f)
        path.cubicTo(28f, 91f, 21f, 74f, 26f, 50f)
        path.cubicTo(27f, 34f, 29f, 14f, 50f, 14f)
        path.close()
        blob(path, coat.base)
        // Mặt hình trái tim và bụng trắng.
        ellipse(44f, 38f, 11f, 12f, coat.light, outline = false)
        ellipse(62f, 38f, 10f, 12f, coat.light, outline = false)
        ellipse(53f, 67f, 18f, 21f, coat.light, outline = false)
        c.save(); c.translate(49f, 39f)
        eye(-5f, -2f, eyes, sp); eye(13f, -2f, eyes, sp)
        fill.color = 0x55F07C7C
        c.drawOval(-12f, 3f, -4f, 8f, fill); c.drawOval(12f, 3f, 20f, 8f, fill)
        c.restore()
        tri(48f, 40f, 58f, 40f, 53f, 48f, coat.accent, true)
        flipper(1, flap)
    }

    private fun foot(x: Float, y: Float) = ellipse(x, y, 8f, 3.6f, coat.accent)

    private fun flipper(side: Int, angle: Float) {
        c.save()
        val px = 50f + side * 23f
        c.rotate(-side * angle, px, 46f)
        ellipse(px + side * 1.5f, 59f, 5.5f, 15f, shade(coat.base, 0.9f))
        c.restore()
    }

    // ---- Hiệu ứng ----

    private fun extras(sim: PetSim) {
        val t = sim.actTime
        when (sim.act) {
            Act.PETTED -> for (i in 0..2) {
                val f = (sim.clock * 0.7f + i / 3f) % 1f
                heart(22f + i * 28f + sin((f + i) * 6f) * 4f, 26f - f * 26f, 4.5f, ((1f - f) * 255).toInt())
            }
            Act.SLEEP -> for (i in 0..1) {
                val f = (sim.clock * 0.35f + i * 0.5f) % 1f
                text.color = coat.ink; text.alpha = ((1f - f) * 230).toInt()
                text.textSize = 9f + f * 8f
                val x = if (sim.facing > 0) 80f + f * 10f else 20f - f * 10f
                c.drawText("z", x, 44f - f * 30f, text)
            }
            Act.DIZZY -> {
                val fade = (3f - t).coerceIn(0f, 1f)
                for (i in 0..3) {
                    val a = sim.clock * 5f + i * PI.toFloat() / 2f
                    star(50f + cos(a) * 28f, 10f + sin(a) * 6f, 5f, (fade * 255).toInt())
                }
            }
            else -> Unit
        }
    }

    private fun heart(x: Float, y: Float, r: Float, alpha: Int) {
        path.rewind()
        path.moveTo(x, y + r)
        path.cubicTo(x - r * 2f, y - r * 0.4f, x - r * 0.8f, y - r * 1.5f, x, y - r * 0.4f)
        path.cubicTo(x + r * 0.8f, y - r * 1.5f, x + r * 2f, y - r * 0.4f, x, y + r)
        fill.color = 0xFFE8546A.toInt(); fill.alpha = alpha
        c.drawPath(path, fill)
    }

    private fun star(x: Float, y: Float, r: Float, alpha: Int) {
        path.rewind()
        for (i in 0 until 10) {
            val a = -PI.toFloat() / 2 + i * PI.toFloat() / 5
            val rr = if (i % 2 == 0) r else r * 0.45f
            if (i == 0) path.moveTo(x + cos(a) * rr, y + sin(a) * rr) else path.lineTo(x + cos(a) * rr, y + sin(a) * rr)
        }
        path.close()
        fill.color = 0xFFFFC83D.toInt(); fill.alpha = alpha
        c.drawPath(path, fill)
        line.color = 0xFF9A6A10.toInt(); line.alpha = alpha; line.strokeWidth = 0.9f
        c.drawPath(path, line)
    }

    // ---- Thẻ tên và đồ chơi, vẽ thẳng theo điểm ảnh ----

    fun drawName(canvas: Canvas, name: String, cx: Float, topY: Float, maxWidth: Float, textPx: Float) {
        text.alpha = 255
        text.textSize = textPx
        val pad = textPx * 0.5f
        val w = text.measureText(name)
        if (w + 2 * pad > maxWidth) text.textSize = textPx * (maxWidth - 2 * pad) / w
        val half = min(w / 2 + pad, maxWidth / 2)
        oval.set(cx - half, topY, cx + half, topY + textPx * 1.45f)
        fill.color = 0xF2FFFFFF.toInt()
        canvas.drawRoundRect(oval, oval.height() / 2, oval.height() / 2, fill)
        text.color = 0xFF2B2320.toInt()
        canvas.drawText(name, cx, oval.centerY() - (text.ascent() + text.descent()) / 2, text)
    }

    fun drawToy(canvas: Canvas, toy: Toy, spin: Float, cx: Float, cy: Float, r: Float, clock: Float) {
        c = canvas
        when (toy) {
            Toy.NONE -> Unit
            Toy.LASER -> {
                val k = 1f + sin(clock * 9f) * 0.06f
                for (i in 4 downTo 1) {
                    fill.color = 0xFFFF2B2B.toInt(); fill.alpha = 34
                    c.drawCircle(cx, cy, r * k * (0.45f + 0.14f * i), fill)
                }
                fill.color = 0xFFFF3030.toInt(); c.drawCircle(cx, cy, r * 0.42f, fill)
                fill.color = 0xFFFFE0E0.toInt(); c.drawCircle(cx, cy, r * 0.18f, fill)
            }
            Toy.BALL -> rolled(cx, cy, r, spin, 0xFFE9573F.toInt(), 0xFF7E2A1E.toInt()) {
                fill.color = 0xFFFFF1DC.toInt()
                c.save()
                clip.rewind(); clip.addCircle(0f, 0f, 46f, Path.Direction.CW); c.clipPath(clip)
                c.drawRect(-50f, -13f, 50f, 13f, fill)
                c.restore()
            }
            Toy.YARN -> rolled(cx, cy, r, spin, 0xFF6E9FD8.toInt(), 0xFF2E527E.toInt()) {
                line.color = 0xFFB9D3F0.toInt(); line.strokeWidth = 5f
                for (i in -1..1) c.drawArc(-40f, -30f + i * 16f, 40f, 30f + i * 16f, 200f, 140f, false, line)
                for (i in 0..1) c.drawArc(-30f + i * 22f, -38f, 10f + i * 22f, 38f, 100f, 160f, false, line)
            }
        }
    }

    private inline fun rolled(cx: Float, cy: Float, r: Float, spin: Float, color: Int, edge: Int, detail: () -> Unit) {
        c.save()
        c.translate(cx, cy)
        c.scale(r / 50f, r / 50f)
        c.rotate(spin * 180f / PI.toFloat())
        fill.color = color
        c.drawCircle(0f, 0f, 46f, fill)
        detail()
        line.color = edge; line.strokeWidth = 5f
        c.drawCircle(0f, 0f, 46f, line)
        c.restore()
    }

    // ---- Công cụ vẽ ----

    private fun shadow() {
        fill.color = 0x26000000
        c.drawOval(20f, 90f, 80f, 98f, fill)
    }

    private fun blob(p: Path, color: Int) {
        fill.color = color
        c.drawPath(p, fill)
        line.color = coat.ink; line.strokeWidth = OUTLINE
        c.drawPath(p, line)
    }

    private fun thick(p: Path, width: Float, color: Int) {
        line.color = coat.ink; line.strokeWidth = width + 3.4f
        c.drawPath(p, line)
        line.color = color; line.strokeWidth = width
        c.drawPath(p, line)
    }

    private fun ellipse(x: Float, y: Float, rx: Float, ry: Float, color: Int, outline: Boolean = true) {
        fill.color = color
        c.drawOval(x - rx, y - ry, x + rx, y + ry, fill)
        if (outline) {
            line.color = coat.ink; line.strokeWidth = OUTLINE
            c.drawOval(x - rx, y - ry, x + rx, y + ry, line)
        }
    }

    private fun tri(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, color: Int, outline: Boolean) {
        clip.rewind()
        clip.moveTo(x1, y1); clip.lineTo(x2, y2); clip.lineTo(x3, y3); clip.close()
        if (outline) blob(clip, color) else { fill.color = color; c.drawPath(clip, fill) }
    }

    private fun eyes(t: Float) = if (t % 3.7f < 0.14f) Eyes.CLOSED else Eyes.OPEN

    private fun shade(color: Int, k: Float) = Color.rgb(
        (Color.red(color) * k).toInt(), (Color.green(color) * k).toInt(), (Color.blue(color) * k).toInt(),
    )

    private fun Int.luma() = (Color.red(this) * 3 + Color.green(this) * 6 + Color.blue(this)) / 10

    private companion object {
        const val OUTLINE = 1.9f
        val ringEffect = android.graphics.DashPathEffect(floatArrayOf(5f, 5f), 2f)
    }
}
