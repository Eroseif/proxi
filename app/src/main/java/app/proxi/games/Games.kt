package app.proxi.games

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private val Mine = Color(0xFF4FC3F7)
private val Theirs = Color(0xFFFF8A65)

// ------------------------------------------------------------------ Pong

class Pong(isHost: Boolean) : Game(isHost) {
    override val title = "Pong"
    override val width = 360f
    override val height = 560f
    private val pw = 70f
    private val ph = 10f
    private val br = 7f
    private var p0 = 180f
    private var p1 = 180f
    private var bx = 180f
    private var by = 280f
    private var vx = 0f
    private var vy = 0f
    private var s0 = 0
    private var s1 = 0

    init {
        local.x = 180f
        remote.x = 180f
        reset()
    }

    override fun reset() {
        s0 = 0
        s1 = 0
        winner = -1
        serve(if (Random.nextBoolean()) 1 else -1)
    }

    private fun serve(dir: Int) {
        bx = width / 2
        by = height / 2
        vx = (Random.nextFloat() - 0.5f) * 140f
        vy = 230f * dir
    }

    override fun update(dt: Float) {
        p0 = local.x.coerceIn(pw / 2, width - pw / 2)
        p1 = remote.x.coerceIn(pw / 2, width - pw / 2)
        bx += vx * dt
        by += vy * dt
        if (bx < br) { bx = br; vx = abs(vx) } else if (bx > width - br) { bx = width - br; vx = -abs(vx) }
        val y0 = height - 30f
        val y1 = 30f
        if (vy > 0 && by + br >= y0 - ph / 2 && by - br <= y0 + ph / 2 && abs(bx - p0) <= pw / 2 + br) {
            vy = -abs(vy) * 1.05f
            vx += (bx - p0) * 6f
            by = y0 - ph / 2 - br
        }
        if (vy < 0 && by - br <= y1 + ph / 2 && by + br >= y1 - ph / 2 && abs(bx - p1) <= pw / 2 + br) {
            vy = abs(vy) * 1.05f
            vx += (bx - p1) * 6f
            by = y1 + ph / 2 + br
        }
        vx = vx.coerceIn(-420f, 420f)
        vy = vy.coerceIn(-600f, 600f)
        if (by > height + 10f) { s1++; if (s1 >= 7) winner = 1 else serve(-1) }
        if (by < -10f) { s0++; if (s0 >= 7) winner = 0 else serve(1) }
    }

    override fun write(o: Out) { o.f(p0); o.f(p1); o.f(bx); o.f(by); o.i(s0); o.i(s1) }
    override fun read(i: In) { p0 = i.f(); p1 = i.f(); bx = i.f(); by = i.f(); s0 = i.i(); s1 = i.i() }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF0B0F14), Offset.Zero, Size(width, height))
        var x = 0f
        while (x < width) {
            d.drawLine(Color(0x44FFFFFF), Offset(x, height / 2), Offset(min(x + 12f, width), height / 2), 2f)
            x += 24f
        }
        d.drawRect(if (me == 0) Mine else Theirs, Offset(p0 - pw / 2, height - 30f - ph / 2), Size(pw, ph))
        d.drawRect(if (me == 1) Mine else Theirs, Offset(p1 - pw / 2, 30f - ph / 2), Size(pw, ph))
        d.drawCircle(Color.White, br, Offset(bx, by))
    }

    override fun scoreText(me: Int) = if (me == 0) "You $s0 : $s1 Opponent" else "You $s1 : $s0 Opponent"
}

// ------------------------------------------------------------------ Air hockey

class AirHockey(isHost: Boolean) : Game(isHost) {
    override val title = "Air Hockey"
    override val width = 360f
    override val height = 600f
    private val mr = 28f
    private val pr = 16f
    private val goalHalf = 70f
    private var m0x = 180f
    private var m0y = 500f
    private var m1x = 180f
    private var m1y = 100f
    private var px = 180f
    private var py = 300f
    private var pvx = 0f
    private var pvy = 0f
    private var s0 = 0
    private var s1 = 0

    init {
        local.x = 180f
        local.y = if (isHost) 500f else 100f
        remote.x = 180f
        remote.y = if (isHost) 100f else 500f
        reset()
    }

    override fun reset() {
        s0 = 0
        s1 = 0
        winner = -1
        resetPuck(if (Random.nextBoolean()) 1f else -1f)
    }

    private fun resetPuck(dir: Float) {
        px = width / 2
        py = height / 2
        pvx = 0f
        pvy = 90f * dir
    }

    private fun follow(cur: Float, target: Float, dt: Float): Float {
        val maxStep = 1000f * dt
        return cur + (target - cur).coerceIn(-maxStep, maxStep)
    }

    private fun collide(mx: Float, my: Float, mvx: Float, mvy: Float) {
        val dx = px - mx
        val dy = py - my
        val dist = sqrt(dx * dx + dy * dy)
        val minDist = mr + pr
        if (dist < minDist && dist > 0.001f) {
            val nx = dx / dist
            val ny = dy / dist
            px = mx + nx * minDist
            py = my + ny * minDist
            val dot = pvx * nx + pvy * ny
            if (dot < 0) { pvx -= 2 * dot * nx; pvy -= 2 * dot * ny }
            pvx += mvx * 0.5f
            pvy += mvy * 0.5f
        }
    }

    override fun update(dt: Float) {
        val n0x = follow(m0x, local.x.coerceIn(mr, width - mr), dt)
        val n0y = follow(m0y, local.y.coerceIn(height / 2 + mr, height - mr), dt)
        val n1x = follow(m1x, remote.x.coerceIn(mr, width - mr), dt)
        val n1y = follow(m1y, remote.y.coerceIn(mr, height / 2 - mr), dt)
        val v0x = (n0x - m0x) / dt
        val v0y = (n0y - m0y) / dt
        val v1x = (n1x - m1x) / dt
        val v1y = (n1y - m1y) / dt
        m0x = n0x; m0y = n0y; m1x = n1x; m1y = n1y

        px += pvx * dt
        py += pvy * dt
        val f = 1f - 0.35f * dt
        pvx *= f
        pvy *= f
        if (px < pr) { px = pr; pvx = abs(pvx) } else if (px > width - pr) { px = width - pr; pvx = -abs(pvx) }
        val inGoal = abs(px - width / 2) < goalHalf
        if (py < pr && !inGoal) { py = pr; pvy = abs(pvy) }
        if (py > height - pr && !inGoal) { py = height - pr; pvy = -abs(pvy) }
        collide(m0x, m0y, v0x, v0y)
        collide(m1x, m1y, v1x, v1y)
        val sp = hypot(pvx, pvy)
        if (sp > 800f) { pvx *= 800f / sp; pvy *= 800f / sp }
        if (py < -pr) { s0++; if (s0 >= 7) winner = 0 else resetPuck(-1f) }
        else if (py > height + pr) { s1++; if (s1 >= 7) winner = 1 else resetPuck(1f) }
    }

    override fun write(o: Out) { o.f(m0x); o.f(m0y); o.f(m1x); o.f(m1y); o.f(px); o.f(py); o.i(s0); o.i(s1) }
    override fun read(i: In) { m0x = i.f(); m0y = i.f(); m1x = i.f(); m1y = i.f(); px = i.f(); py = i.f(); s0 = i.i(); s1 = i.i() }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF0C2B24), Offset.Zero, Size(width, height))
        d.drawLine(Color(0x66FFFFFF), Offset(0f, height / 2), Offset(width, height / 2), 3f)
        d.drawCircle(Color(0x33FFFFFF), 60f, Offset(width / 2, height / 2))
        d.drawRect(Color(0xFFFFFFFF), Offset(width / 2 - goalHalf, 0f), Size(goalHalf * 2, 5f))
        d.drawRect(Color(0xFFFFFFFF), Offset(width / 2 - goalHalf, height - 5f), Size(goalHalf * 2, 5f))
        d.drawCircle(if (me == 0) Mine else Theirs, mr, Offset(m0x, m0y))
        d.drawCircle(if (me == 1) Mine else Theirs, mr, Offset(m1x, m1y))
        d.drawCircle(Color.White, pr, Offset(px, py))
    }

    override fun scoreText(me: Int) = if (me == 0) "You $s0 : $s1 Opponent" else "You $s1 : $s0 Opponent"
}

// ------------------------------------------------------------------ Space battle

class SpaceBattle(isHost: Boolean) : Game(isHost) {
    override val title = "Space Battle"
    override val width = 360f
    override val height = 600f
    override val stickControls = true

    private class Bullet(var x: Float, var y: Float, val owner: Int)

    private var x0 = 180f
    private var y0 = 540f
    private var x1 = 180f
    private var y1 = 60f
    private var hp0 = 5
    private var hp1 = 5
    private var cd0 = 0f
    private var cd1 = 0f
    private val bullets = ArrayList<Bullet>()

    init { reset() }

    override fun reset() {
        x0 = 180f; y0 = 540f; x1 = 180f; y1 = 60f
        hp0 = 5; hp1 = 5; cd0 = 0f; cd1 = 0f
        bullets.clear()
        winner = -1
    }

    override fun update(dt: Float) {
        x0 = (x0 + local.x * 220f * dt).coerceIn(20f, width - 20f)
        y0 = (y0 + local.y * 220f * dt).coerceIn(height * 0.55f, height - 20f)
        x1 = (x1 + remote.x * 220f * dt).coerceIn(20f, width - 20f)
        y1 = (y1 + remote.y * 220f * dt).coerceIn(20f, height * 0.45f)
        cd0 -= dt
        cd1 -= dt
        if (local.fire && cd0 <= 0f && bullets.size < 40) { bullets.add(Bullet(x0, y0 - 20f, 0)); cd0 = 0.28f }
        if (remote.fire && cd1 <= 0f && bullets.size < 40) { bullets.add(Bullet(x1, y1 + 20f, 1)); cd1 = 0.28f }
        val iter = bullets.iterator()
        while (iter.hasNext()) {
            val b = iter.next()
            b.y += if (b.owner == 0) -380f * dt else 380f * dt
            if (b.y < -10f || b.y > height + 10f) { iter.remove(); continue }
            if (b.owner == 0 && abs(b.x - x1) < 16f && abs(b.y - y1) < 16f) { hp1--; iter.remove() }
            else if (b.owner == 1 && abs(b.x - x0) < 16f && abs(b.y - y0) < 16f) { hp0--; iter.remove() }
        }
        if (hp0 <= 0) winner = 1 else if (hp1 <= 0) winner = 0
    }

    override fun write(o: Out) {
        o.f(x0); o.f(y0); o.f(x1); o.f(y1); o.i(hp0); o.i(hp1)
        o.i(bullets.size)
        bullets.forEach { o.f(it.x); o.f(it.y); o.i(it.owner) }
    }

    override fun read(i: In) {
        x0 = i.f(); y0 = i.f(); x1 = i.f(); y1 = i.f(); hp0 = i.i(); hp1 = i.i()
        val n = i.i().coerceIn(0, 40)
        bullets.clear()
        repeat(n) { bullets.add(Bullet(i.f(), i.f(), i.i())) }
    }

    private fun ship(d: DrawScope, x: Float, y: Float, up: Boolean, color: Color) {
        val dir = if (up) -1f else 1f
        val p = Path().apply {
            moveTo(x, y + dir * 18f)
            lineTo(x - 14f, y - dir * 14f)
            lineTo(x + 14f, y - dir * 14f)
            close()
        }
        d.drawPath(p, color)
    }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF04060D), Offset.Zero, Size(width, height))
        var s = 7
        for (k in 0 until 60) { // fixed star field
            s = (s * 1103515245 + 12345) and 0x7fffffff
            val sx = (s % 360).toFloat()
            s = (s * 1103515245 + 12345) and 0x7fffffff
            val sy = (s % 600).toFloat()
            d.drawCircle(Color(0x66FFFFFF), 1.2f, Offset(sx, sy))
        }
        ship(d, x0, y0, true, if (me == 0) Mine else Theirs)
        ship(d, x1, y1, false, if (me == 1) Mine else Theirs)
        bullets.forEach { d.drawCircle(if (it.owner == me) Mine else Theirs, 3.5f, Offset(it.x, it.y)) }
    }

    override fun scoreText(me: Int) = if (me == 0) "Your ship $hp0 : $hp1 Enemy ship" else "Your ship $hp1 : $hp0 Enemy ship"
}

// ------------------------------------------------------------------ Tank battle

class TankBattle(isHost: Boolean) : Game(isHost) {
    override val title = "Tank Battle"
    override val width = 360f
    override val height = 520f
    override val stickControls = true

    private class Tank(var x: Float, var y: Float, var a: Float, var hp: Int, var cd: Float)
    private class Shell(var x: Float, var y: Float, val vx: Float, val vy: Float, val owner: Int)

    private val half = PI.toFloat() / 2f
    private val t0 = Tank(180f, 470f, -half, 3, 0f)
    private val t1 = Tank(180f, 50f, half, 3, 0f)
    private val shells = ArrayList<Shell>()
    private val baseWalls = listOf(
        floatArrayOf(60f, 160f, 120f, 16f),
        floatArrayOf(200f, 250f, 16f, 110f),
        floatArrayOf(240f, 110f, 70f, 16f)
    )
    // The second set mirrors the first through the centre, so the arena is fair for both players.
    private val walls: List<FloatArray> = baseWalls + baseWalls.map { floatArrayOf(360f - it[0] - it[2], 520f - it[1] - it[3], it[2], it[3]) }

    init { reset() }

    override fun reset() {
        t0.x = 180f; t0.y = 470f; t0.a = -half; t0.hp = 3; t0.cd = 0f
        t1.x = 180f; t1.y = 50f; t1.a = half; t1.hp = 3; t1.cd = 0f
        shells.clear()
        winner = -1
    }

    private fun pushOut(t: Tank, w: FloatArray) {
        val cx = t.x.coerceIn(w[0], w[0] + w[2])
        val cy = t.y.coerceIn(w[1], w[1] + w[3])
        val dx = t.x - cx
        val dy = t.y - cy
        val d2 = dx * dx + dy * dy
        if (d2 < 14f * 14f) {
            if (d2 > 0.0001f) {
                val dist = sqrt(d2)
                t.x = cx + dx / dist * 14f
                t.y = cy + dy / dist * 14f
            } else {
                t.y -= 14f
            }
        }
    }

    private fun drive(t: Tank, inp: Input, owner: Int, dt: Float) {
        t.cd -= dt
        val mag = hypot(inp.x, inp.y)
        if (mag > 0.2f) {
            t.a = atan2(inp.y, inp.x)
            val sp = 95f * min(mag, 1f)
            t.x += cos(t.a) * sp * dt
            t.y += sin(t.a) * sp * dt
        }
        t.x = t.x.coerceIn(16f, width - 16f)
        t.y = t.y.coerceIn(16f, height - 16f)
        walls.forEach { pushOut(t, it) }
        if (inp.fire && t.cd <= 0f && shells.size < 20) {
            shells.add(Shell(t.x + cos(t.a) * 20f, t.y + sin(t.a) * 20f, cos(t.a) * 300f, sin(t.a) * 300f, owner))
            t.cd = 0.6f
        }
    }

    override fun update(dt: Float) {
        drive(t0, local, 0, dt)
        drive(t1, remote, 1, dt)
        val iter = shells.iterator()
        while (iter.hasNext()) {
            val s = iter.next()
            s.x += s.vx * dt
            s.y += s.vy * dt
            val outside = s.x < 0f || s.x > width || s.y < 0f || s.y > height
            val inWall = walls.any { s.x >= it[0] && s.x <= it[0] + it[2] && s.y >= it[1] && s.y <= it[1] + it[3] }
            if (outside || inWall) { iter.remove(); continue }
            val target = if (s.owner == 0) t1 else t0
            if (hypot(s.x - target.x, s.y - target.y) < 15f) { target.hp--; iter.remove() }
        }
        if (t0.hp <= 0) winner = 1 else if (t1.hp <= 0) winner = 0
    }

    override fun write(o: Out) {
        for (t in listOf(t0, t1)) { o.f(t.x); o.f(t.y); o.f(t.a); o.i(t.hp) }
        o.i(shells.size)
        shells.forEach { o.f(it.x); o.f(it.y); o.f(it.vx); o.f(it.vy); o.i(it.owner) }
    }

    override fun read(i: In) {
        for (t in listOf(t0, t1)) { t.x = i.f(); t.y = i.f(); t.a = i.f(); t.hp = i.i() }
        val n = i.i().coerceIn(0, 20)
        shells.clear()
        repeat(n) { shells.add(Shell(i.f(), i.f(), i.f(), i.f(), i.i())) }
    }

    private fun tank(d: DrawScope, t: Tank, color: Color) {
        d.rotate(degrees = t.a * 180f / PI.toFloat(), pivot = Offset(t.x, t.y)) {
            drawRect(color, Offset(t.x - 14f, t.y - 10f), Size(28f, 20f))
            drawRect(Color(0xFFEEEEEE), Offset(t.x, t.y - 3f), Size(22f, 6f))
        }
    }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF1B2416), Offset.Zero, Size(width, height))
        walls.forEach { d.drawRect(Color(0xFF6B6F5A), Offset(it[0], it[1]), Size(it[2], it[3])) }
        tank(d, t0, if (me == 0) Mine else Theirs)
        tank(d, t1, if (me == 1) Mine else Theirs)
        shells.forEach { d.drawCircle(Color(0xFFFFEB3B), 3.5f, Offset(it.x, it.y)) }
    }

    override fun scoreText(me: Int) = if (me == 0) "Your armour ${t0.hp} : ${t1.hp} Enemy" else "Your armour ${t1.hp} : ${t0.hp} Enemy"
}
