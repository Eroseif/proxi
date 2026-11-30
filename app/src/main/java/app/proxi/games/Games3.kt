package app.proxi.games

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.abs
import kotlin.math.hypot

// ------------------------------------------------------------------ Bomberman

/**
 * Walk around the maze with the stick, drop bombs with the button (two at a time). A bomb explodes after
 * about 2.4 seconds in a cross, 2 cells long, destroying soft blocks and anything standing in the flames.
 * Bombs set off other bombs. Last player standing wins.
 */
class Bomberman(isHost: Boolean) : Game(isHost) {
    override val title = "Bomberman"
    override val width = 360f
    override val height = 420f
    override val stickControls = true

    private val cols = 11
    private val rows = 13
    private val cell = 30f
    private val ox = 15f
    private val oy = 15f
    private val range = 2
    private val g = IntArray(cols * rows) // 0 floor, 1 wall, 2 soft block

    private class P(var cx: Int, var cy: Int) {
        var tx = cx
        var ty = cy
        var prog = 0f
        var alive = true
        var bombs = 0
    }

    private class Bomb(val cell: Int, val owner: Int, var timer: Float)

    private val p0 = P(1, 11)
    private val p1 = P(9, 1)
    private val bombs = ArrayList<Bomb>()
    private val flames = HashMap<Int, Float>()
    private var prev0 = false
    private var prev1 = false

    init { reset() }

    override fun reset() {
        val rnd = kotlin.random.Random(System.nanoTime())
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                g[r * cols + c] = when {
                    r == 0 || c == 0 || r == rows - 1 || c == cols - 1 -> 1
                    r % 2 == 0 && c % 2 == 0 -> 1
                    else -> if (rnd.nextFloat() < 0.6f) 2 else 0
                }
            }
        }
        // keep both starting corners free
        for ((c, r) in listOf(1 to 11, 1 to 10, 2 to 11, 9 to 1, 9 to 2, 8 to 1)) g[r * cols + c] = 0
        p0.cx = 1; p0.cy = 11; p0.tx = 1; p0.ty = 11; p0.prog = 0f; p0.alive = true; p0.bombs = 0
        p1.cx = 9; p1.cy = 1; p1.tx = 9; p1.ty = 1; p1.prog = 0f; p1.alive = true; p1.bombs = 0
        bombs.clear()
        flames.clear()
        prev0 = false
        prev1 = false
        winner = -1
    }

    private fun cellOf(p: P) = if (p.prog < 0.5f) p.cy * cols + p.cx else p.ty * cols + p.tx

    private fun move(p: P, inp: Input, owner: Int, dt: Float, press: Boolean) {
        if (!p.alive) return
        if (p.prog > 0f) {
            p.prog += dt * 4.5f
            if (p.prog >= 1f) { p.cx = p.tx; p.cy = p.ty; p.prog = 0f }
        }
        if (p.prog == 0f && hypot(inp.x, inp.y) > 0.4f) {
            val dx: Int
            val dy: Int
            if (abs(inp.x) > abs(inp.y)) { dx = if (inp.x > 0) 1 else -1; dy = 0 } else { dx = 0; dy = if (inp.y > 0) 1 else -1 }
            val nx = p.cx + dx
            val ny = p.cy + dy
            val ni = ny * cols + nx
            if (g[ni] == 0 && bombs.none { it.cell == ni }) { p.tx = nx; p.ty = ny; p.prog = 0.0001f }
        }
        if (press && p.bombs < 2) {
            val ci = cellOf(p)
            if (bombs.none { it.cell == ci }) { bombs.add(Bomb(ci, owner, 2.4f)); p.bombs++ }
        }
    }

    private fun addFlame(i: Int, source: Bomb) {
        flames[i] = 0.5f
        bombs.forEach { if (it !== source && it.cell == i) it.timer = 0f } // chain reaction
    }

    private fun explode(b: Bomb) {
        val c0 = b.cell % cols
        val r0 = b.cell / cols
        addFlame(b.cell, b)
        for (d in arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))) {
            for (k in 1..range) {
                val i = (r0 + d[1] * k) * cols + (c0 + d[0] * k)
                if (g[i] == 1) break
                addFlame(i, b)
                if (g[i] == 2) { g[i] = 0; break }
            }
        }
    }

    override fun update(dt: Float) {
        move(p0, local, 0, dt, local.fire && !prev0)
        move(p1, remote, 1, dt, remote.fire && !prev1)
        prev0 = local.fire
        prev1 = remote.fire
        bombs.forEach { it.timer -= dt }
        var again = true
        while (again) {
            again = false
            for (b in bombs.toList()) {
                if (b.timer <= 0f) {
                    explode(b)
                    bombs.remove(b)
                    if (b.owner == 0) p0.bombs-- else p1.bombs--
                    again = true
                }
            }
        }
        val fi = flames.entries.iterator()
        while (fi.hasNext()) {
            val e = fi.next()
            e.setValue(e.value - dt)
            if (e.value <= 0f) fi.remove()
        }
        if (p0.alive && flames.containsKey(cellOf(p0))) p0.alive = false
        if (p1.alive && flames.containsKey(cellOf(p1))) p1.alive = false
        if (!p0.alive && !p1.alive) winner = 2
        else if (!p0.alive) winner = 1
        else if (!p1.alive) winner = 0
    }

    override fun write(o: Out) {
        for (k in 0 until 9) {
            var v = 0
            for (j in 0 until 16) {
                val i = k * 16 + j
                if (i < g.size) v = v or ((g[i] and 3) shl (j * 2))
            }
            o.i(v)
        }
        for (p in listOf(p0, p1)) {
            o.i(p.cx); o.i(p.cy); o.i(p.tx); o.i(p.ty); o.f(p.prog); o.i(if (p.alive) 1 else 0); o.i(p.bombs)
        }
        val bs = bombs.take(12)
        o.i(bs.size)
        bs.forEach { o.i(it.cell); o.i(it.owner); o.f(it.timer) }
        val fs = flames.keys.take(60)
        o.i(fs.size)
        fs.forEach { o.i(it) }
    }

    override fun read(i: In) {
        for (k in 0 until 9) {
            val v = i.i()
            for (j in 0 until 16) {
                val idx = k * 16 + j
                if (idx < g.size) g[idx] = (v ushr (j * 2)) and 3
            }
        }
        for (p in listOf(p0, p1)) {
            p.cx = i.i(); p.cy = i.i(); p.tx = i.i(); p.ty = i.i(); p.prog = i.f(); p.alive = i.i() == 1; p.bombs = i.i()
        }
        bombs.clear()
        repeat(i.i().coerceIn(0, 12)) { bombs.add(Bomb(i.i(), i.i(), i.f())) }
        flames.clear()
        repeat(i.i().coerceIn(0, 60)) { flames[i.i()] = 0.2f }
    }

    private fun drawPlayer(d: DrawScope, p: P, color: Color) {
        val x = ox + (p.cx + (p.tx - p.cx) * p.prog + 0.5f) * cell
        val y = oy + (p.cy + (p.ty - p.cy) * p.prog + 0.5f) * cell
        if (p.alive) {
            d.drawCircle(color, 11f, Offset(x, y))
            d.drawCircle(Color.White, 3f, Offset(x - 4f, y - 3f))
            d.drawCircle(Color.White, 3f, Offset(x + 4f, y - 3f))
        } else {
            d.drawCircle(Color(0x66FFFFFF), 8f, Offset(x, y))
        }
    }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF101510), Offset.Zero, Size(width, height))
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val x = ox + c * cell
                val y = oy + r * cell
                when (g[r * cols + c]) {
                    1 -> d.drawRect(Color(0xFF4A4F55), Offset(x, y), Size(cell, cell))
                    2 -> {
                        d.drawRect(Color(0xFF8D6E63), Offset(x, y), Size(cell, cell))
                        d.drawRect(Color(0xFFA1887F), Offset(x + 3f, y + 3f), Size(cell - 6f, cell - 6f))
                    }
                    else -> d.drawRect(if ((r + c) % 2 == 0) Color(0xFF2E7D32) else Color(0xFF388E3C), Offset(x, y), Size(cell, cell))
                }
            }
        }
        bombs.forEach {
            val x = ox + (it.cell % cols + 0.5f) * cell
            val y = oy + (it.cell / cols + 0.5f) * cell
            d.drawCircle(Color.Black, 10f, Offset(x, y))
            d.drawCircle(if ((it.timer * 5f).toInt() % 2 == 0) Color(0xFFFF5252) else Color(0xFFFFC107), 3.5f, Offset(x + 4f, y - 6f))
        }
        flames.keys.forEach {
            val x = ox + (it % cols) * cell
            val y = oy + (it / cols) * cell
            d.drawRect(Color(0xDDFF9800), Offset(x + 2f, y + 2f), Size(cell - 4f, cell - 4f))
            d.drawRect(Color(0xFFFFEB3B), Offset(x + 8f, y + 8f), Size(cell - 16f, cell - 16f))
        }
        drawPlayer(d, p0, if (me == 0) Color(0xFF4FC3F7) else Color(0xFFFF8A65))
        drawPlayer(d, p1, if (me == 1) Color(0xFF4FC3F7) else Color(0xFFFF8A65))
    }

    override fun scoreText(me: Int): String {
        val mine = if (me == 0) p0 else p1
        return "Bombs ready: ${2 - mine.bombs}. " + if (mine.alive) "Stay out of the flames!" else "You were caught in an explosion"
    }
}
