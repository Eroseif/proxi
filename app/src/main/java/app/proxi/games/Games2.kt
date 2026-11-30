package app.proxi.games

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

// ------------------------------------------------------------------ Pool (8-ball for two)

/**
 * Drag back from the cue ball to aim and set the power, then lift your finger to shoot.
 * Pot your own colour to keep shooting. The host plays red, the guest yellow. Pot the black last to win;
 * potting it early, or with the white, loses. The white ball goes back to the start after a scratch.
 */
class Pool(isHost: Boolean) : Game(isHost) {
    override val title = "Pool"
    override val width = 360f
    override val height = 600f

    private val n = 16
    private val r = 9f
    private val bx = FloatArray(n)
    private val by = FloatArray(n)
    private val vx = FloatArray(n)
    private val vy = FloatArray(n)
    private val alive = BooleanArray(n)
    private val kind = IntArray(n) // 0 white, 1 red (host), 2 yellow (guest), 3 black
    private val pockets = arrayOf(
        floatArrayOf(22f, 22f), floatArrayOf(338f, 22f), floatArrayOf(22f, 578f),
        floatArrayOf(338f, 578f), floatArrayOf(18f, 300f), floatArrayOf(342f, 300f)
    )
    private var turn = 0
    private var moving = false
    private var aiming = false
    private var aimX = 0f
    private var aimY = 0f
    private var prevFire = false
    private var shooter = 0
    private var pottedOwn = false
    private var cuePotted = false
    private var eightPotted = false

    init { reset() }

    override fun reset() {
        val order = intArrayOf(1, 9, 2, 10, 8, 3, 11, 4, 12, 5, 13, 6, 14, 7, 15)
        kind[0] = 0
        bx[0] = 180f
        by[0] = 450f
        var idx = 0
        for (row in 0..4) {
            for (k in 0..row) {
                val id = order[idx++]
                bx[id] = 180f + (k - row / 2f) * (2 * r + 0.6f)
                by[id] = 150f + row * (r * 1.732f + 0.6f)
                kind[id] = if (id == 8) 3 else if (id < 8) 1 else 2
            }
        }
        for (i in 0 until n) { alive[i] = true; vx[i] = 0f; vy[i] = 0f }
        turn = 0
        moving = false
        aiming = false
        prevFire = false
        winner = -1
    }

    override fun update(dt: Float) {
        if (!moving) {
            val inp = if (turn == 0) local else remote
            val f = inp.fire
            if (f) {
                aiming = true
                aimX = inp.x
                aimY = inp.y
            } else if (prevFire && aiming) {
                shoot(inp.x, inp.y)
                aiming = false
            } else {
                aiming = false
            }
            prevFire = f
            return
        }
        physics(dt)
    }

    private fun shoot(x: Float, y: Float) {
        val dx = bx[0] - x
        val dy = by[0] - y
        val d = hypot(dx, dy)
        if (d < 12f) return
        val power = min(d, 160f) / 160f * 950f
        vx[0] = dx / d * power
        vy[0] = dy / d * power
        moving = true
        shooter = turn
        pottedOwn = false
        cuePotted = false
        eightPotted = false
    }

    private fun pot(i: Int) {
        alive[i] = false
        vx[i] = 0f
        vy[i] = 0f
        when {
            i == 0 -> cuePotted = true
            kind[i] == 3 -> eightPotted = true
            kind[i] == shooter + 1 -> pottedOwn = true
        }
    }

    private fun collide(i: Int, j: Int) {
        val dx = bx[j] - bx[i]
        val dy = by[j] - by[i]
        val d = hypot(dx, dy)
        if (d >= 2 * r || d < 0.0001f) return
        val nx = dx / d
        val ny = dy / d
        val overlap = 2 * r - d
        bx[i] -= nx * overlap / 2; by[i] -= ny * overlap / 2
        bx[j] += nx * overlap / 2; by[j] += ny * overlap / 2
        val vn = (vx[i] - vx[j]) * nx + (vy[i] - vy[j]) * ny
        if (vn > 0) {
            vx[i] -= vn * nx; vy[i] -= vn * ny
            vx[j] += vn * nx; vy[j] += vn * ny
        }
    }

    private fun physics(dt: Float) {
        val steps = 4
        val h = dt / steps
        repeat(steps) {
            for (i in 0 until n) if (alive[i]) { bx[i] += vx[i] * h; by[i] += vy[i] * h }
            for (i in 0 until n) {
                if (!alive[i]) continue
                for (p in pockets) {
                    if (hypot(bx[i] - p[0], by[i] - p[1]) < 17f) { pot(i); break }
                }
                if (!alive[i]) continue
                if (bx[i] < 20f + r) { bx[i] = 20f + r; vx[i] = abs(vx[i]) * 0.9f }
                if (bx[i] > 340f - r) { bx[i] = 340f - r; vx[i] = -abs(vx[i]) * 0.9f }
                if (by[i] < 20f + r) { by[i] = 20f + r; vy[i] = abs(vy[i]) * 0.9f }
                if (by[i] > 580f - r) { by[i] = 580f - r; vy[i] = -abs(vy[i]) * 0.9f }
            }
            for (i in 0 until n) for (j in i + 1 until n) if (alive[i] && alive[j]) collide(i, j)
        }
        val f = 0.99f.pow(dt * 60f)
        var any = false
        for (i in 0 until n) {
            if (!alive[i]) continue
            vx[i] *= f
            vy[i] *= f
            if (hypot(vx[i], vy[i]) < 6f) { vx[i] = 0f; vy[i] = 0f } else any = true
        }
        if (!any) {
            moving = false
            resolve()
        }
    }

    private fun resolve() {
        val own = shooter + 1
        val ownLeft = (1 until n).count { alive[it] && kind[it] == own }
        if (eightPotted) {
            winner = if (!cuePotted && ownLeft == 0) shooter else 1 - shooter
            return
        }
        if (cuePotted) {
            alive[0] = true
            bx[0] = 180f
            by[0] = 450f
            vx[0] = 0f
            vy[0] = 0f
            var tries = 0
            while (tries++ < 20 && (1 until n).any { alive[it] && hypot(bx[it] - bx[0], by[it] - by[0]) < 2 * r }) by[0] -= 2 * r + 1f
            turn = 1 - shooter
        } else {
            turn = if (pottedOwn) shooter else 1 - shooter
        }
        prevFire = false
    }

    override fun write(o: Out) {
        for (i in 0 until n) { o.i(if (alive[i]) 1 else 0); o.f(bx[i]); o.f(by[i]) }
        o.i(turn)
        o.i(if (moving) 1 else 0)
        o.i(if (aiming) 1 else 0)
        o.f(aimX)
        o.f(aimY)
    }

    override fun read(i: In) {
        for (k in 0 until n) { alive[k] = i.i() == 1; bx[k] = i.f(); by[k] = i.f() }
        turn = i.i()
        moving = i.i() == 1
        aiming = i.i() == 1
        aimX = i.f()
        aimY = i.f()
    }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF3E2410), Offset.Zero, Size(width, height))
        d.drawRect(Color(0xFF0B6B3A), Offset(20f, 20f), Size(320f, 560f))
        pockets.forEach { d.drawCircle(Color.Black, 17f, Offset(it[0], it[1])) }
        if (aiming && !moving && alive[0]) {
            val dx = bx[0] - aimX
            val dy = by[0] - aimY
            val dist = hypot(dx, dy)
            if (dist > 1f) {
                val len = min(dist, 160f) * 1.6f
                d.drawLine(Color(0x99FFFFFF), Offset(bx[0], by[0]), Offset(bx[0] + dx / dist * len, by[0] + dy / dist * len), 2f)
                d.drawLine(Color(0x55FFFFFF), Offset(bx[0], by[0]), Offset(aimX, aimY), 3f)
            }
        }
        for (i in 0 until n) {
            if (!alive[i]) continue
            val c = when (kind[i]) {
                0 -> Color.White
                1 -> Color(0xFFE53935)
                2 -> Color(0xFFFDD835)
                else -> Color.Black
            }
            d.drawCircle(c, r, Offset(bx[i], by[i]))
            if (kind[i] == 3) d.drawCircle(Color.White, 3f, Offset(bx[i], by[i]))
        }
    }

    override fun scoreText(me: Int): String {
        val mine = if (me == 0) 1 else 2
        val colour = if (me == 0) "red" else "yellow"
        val left = (1 until n).count { alive[it] && kind[it] == mine }
        return "You: $colour, $left left. " + if (moving) "Balls rolling..." else if (turn == me) "Your shot" else "Opponent's shot"
    }
}

// ------------------------------------------------------------------ Rock paper scissors

class RockPaperScissors(isHost: Boolean) : Game(isHost) {
    override val title = "Rock Paper Scissors"
    override val width = 360f
    override val height = 360f
    override val rotatesForGuest = false
    override val choices = listOf("\u270A Rock", "\u270B Paper", "\u270C Scissors")

    private val symbols = listOf("", "\u270A", "\u270B", "\u270C")
    private var round = 1
    private var c0 = 0
    private var c1 = 0
    private var s0 = 0
    private var s1 = 0
    private var reveal = 0f
    private var roundWinner = -1 // 0, 1, or 2 = draw

    init { reset() }

    override fun reset() {
        round = 1; c0 = 0; c1 = 0; s0 = 0; s1 = 0; reveal = 0f; roundWinner = -1; winner = -1
        local.x = 0f; local.y = 0f; remote.x = 0f; remote.y = 0f
    }

    /** The round number travels with the choice, so a late packet from an old round is ignored. */
    override fun choose(index: Int) {
        if (winner >= 0) return
        local.x = (index + 1).toFloat()
        local.y = round.toFloat()
    }

    override fun update(dt: Float) {
        if (reveal > 0f) {
            reveal -= dt
            if (reveal <= 0f) {
                if (s0 >= 3) winner = 0
                else if (s1 >= 3) winner = 1
                else { round++; c0 = 0; c1 = 0; roundWinner = -1; local.x = 0f; remote.x = 0f }
            }
            return
        }
        if (c0 == 0 && local.x.toInt() in 1..3 && local.y.toInt() == round) c0 = local.x.toInt()
        if (c1 == 0 && remote.x.toInt() in 1..3 && remote.y.toInt() == round) c1 = remote.x.toInt()
        if (c0 != 0 && c1 != 0) {
            roundWinner = when {
                c0 == c1 -> 2
                (c0 == 1 && c1 == 3) || (c0 == 2 && c1 == 1) || (c0 == 3 && c1 == 2) -> 0
                else -> 1
            }
            if (roundWinner == 0) s0++ else if (roundWinner == 1) s1++
            reveal = 2.5f
        }
    }

    // The other player's pick is only sent once both have chosen (9 means "locked in").
    override fun write(o: Out) {
        o.i(round)
        o.i(if (reveal > 0f) c0 else if (c0 != 0) 9 else 0)
        o.i(if (reveal > 0f) c1 else if (c1 != 0) 9 else 0)
        o.i(s0); o.i(s1); o.i(roundWinner)
        o.f(reveal)
    }

    override fun read(i: In) {
        val newRound = i.i()
        if (newRound != round) { local.x = 0f }
        round = newRound
        c0 = i.i(); c1 = i.i(); s0 = i.i(); s1 = i.i(); roundWinner = i.i()
        reveal = i.f()
    }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF1B1530), Offset.Zero, Size(width, height))
        val white = 0xFFFFFFFF.toInt()
        val grey = 0xFFB0A8C8.toInt()
        d.drawLabel("Round $round", width / 2, 40f, 26f, grey)
        val mineRaw = if (me == 0) c0 else if (local.y.toInt() == round) local.x.toInt() else 0
        val theirsRaw = if (me == 0) c1 else c0
        val theirs = if (reveal > 0f) theirsRaw else if (theirsRaw != 0) 9 else 0
        d.drawLabel("You", 90f, 110f, 22f, grey)
        d.drawLabel("Opponent", 270f, 110f, 22f, grey)
        d.drawLabel(if (mineRaw in 1..3) symbols[mineRaw] else "?", 90f, 215f, 84f, white)
        d.drawLabel(if (theirs in 1..3) symbols[theirs] else if (theirs == 9) "\u2714" else "...", 270f, 215f, 84f, white)
        val msg = when {
            reveal > 0f -> if (roundWinner == 2) "Draw" else if (roundWinner == me) "You win the round!" else "Opponent wins the round"
            mineRaw != 0 -> "Waiting for your opponent..."
            else -> "Choose below"
        }
        d.drawLabel(msg, width / 2, 300f, 24f, white)
    }

    override fun scoreText(me: Int) = if (me == 0) "You $s0 : $s1 Opponent (first to 3)" else "You $s1 : $s0 Opponent (first to 3)"
}

// ------------------------------------------------------------------ Chess

/**
 * Full chess rules except draws by repetition or the 50-move rule: legal moves only, check, checkmate,
 * stalemate, castling, en passant and promotion (always to a queen). The host plays white.
 * Tap a piece, then tap where it should go.
 */
class Chess(isHost: Boolean) : Game(isHost) {
    override val title = "Chess"
    override val width = 360f
    override val height = 400f
    override val rotatesForGuest = false

    private class Mv(val from: Int, val to: Int, val kind: Int) // kind: 0 normal, 1 en passant, 2 castle short, 3 castle long, 4 promotion, 5 double pawn step

    private class Pos(val board: IntArray, val castle: Int, val ep: Int)

    private var b = IntArray(64) // + white, - black; 1 pawn 2 knight 3 bishop 4 rook 5 queen 6 king; row 0 is black's back rank
    private var turn = 0 // 0 white (host), 1 black (guest)
    private var castle = 15 // 1 white short, 2 white long, 4 black short, 8 black long
    private var ep = -1
    private var sel = -1
    private var lastFrom = -1
    private var lastTo = -1
    private var checkFlag = false
    private var prev0 = false
    private var prev1 = false

    private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
        textSize = 36f
    }
    private val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
        textSize = 36f
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val glyphs = arrayOf("", "\u265F\uFE0E", "\u265E", "\u265D", "\u265C", "\u265B", "\u265A")

    init { reset() }

    override fun reset() {
        val back = intArrayOf(4, 2, 3, 5, 6, 3, 2, 4)
        b = IntArray(64)
        for (c in 0..7) {
            b[c] = -back[c]
            b[8 + c] = -1
            b[48 + c] = 1
            b[56 + c] = back[c]
        }
        turn = 0; castle = 15; ep = -1; sel = -1; lastFrom = -1; lastTo = -1; checkFlag = false
        prev0 = false; prev1 = false; winner = -1
    }

    private fun sgn(player: Int) = if (player == 0) 1 else -1

    private fun attacked(bd: IntArray, sq: Int, by: Int): Boolean {
        val r = sq / 8
        val c = sq % 8
        val pr = r + by
        for (dc in intArrayOf(-1, 1)) {
            val pc = c + dc
            if (pr in 0..7 && pc in 0..7 && bd[pr * 8 + pc] == by) return true
        }
        val kn = arrayOf(intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2), intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1))
        for (o in kn) {
            val rr = r + o[0]
            val cc = c + o[1]
            if (rr in 0..7 && cc in 0..7 && bd[rr * 8 + cc] == by * 2) return true
        }
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val rr = r + dr
            val cc = c + dc
            if (rr in 0..7 && cc in 0..7 && bd[rr * 8 + cc] == by * 6) return true
        }
        val dirs = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1), intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))
        for ((idx, dd) in dirs.withIndex()) {
            val straight = idx < 4
            var rr = r + dd[0]
            var cc = c + dd[1]
            while (rr in 0..7 && cc in 0..7) {
                val p = bd[rr * 8 + cc]
                if (p != 0) {
                    if (p == by * 5 || p == by * (if (straight) 4 else 3)) return true
                    break
                }
                rr += dd[0]
                cc += dd[1]
            }
        }
        return false
    }

    private fun pseudo(bd: IntArray, s: Int, cast: Int, e: Int): List<Mv> {
        val out = ArrayList<Mv>()
        val promoRow = if (s > 0) 0 else 7
        for (sq in 0 until 64) {
            val p = bd[sq]
            if (p * s <= 0) continue
            val t = abs(p)
            val r = sq / 8
            val c = sq % 8
            when (t) {
                1 -> {
                    val nr = r - s
                    if (nr in 0..7) {
                        val to = nr * 8 + c
                        if (bd[to] == 0) {
                            out.add(Mv(sq, to, if (nr == promoRow) 4 else 0))
                            val startRow = if (s > 0) 6 else 1
                            if (r == startRow && bd[(nr - s) * 8 + c] == 0) out.add(Mv(sq, (nr - s) * 8 + c, 5))
                        }
                        for (dc in intArrayOf(-1, 1)) {
                            val nc = c + dc
                            if (nc !in 0..7) continue
                            val t2 = nr * 8 + nc
                            if (bd[t2] * s < 0) out.add(Mv(sq, t2, if (nr == promoRow) 4 else 0))
                            else if (t2 == e && bd[t2] == 0) out.add(Mv(sq, t2, 1))
                        }
                    }
                }
                2 -> for (o in arrayOf(intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2), intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1))) {
                    val rr = r + o[0]
                    val cc = c + o[1]
                    if (rr in 0..7 && cc in 0..7 && bd[rr * 8 + cc] * s <= 0) out.add(Mv(sq, rr * 8 + cc, 0))
                }
                6 -> {
                    for (dr in -1..1) for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val rr = r + dr
                        val cc = c + dc
                        if (rr in 0..7 && cc in 0..7 && bd[rr * 8 + cc] * s <= 0) out.add(Mv(sq, rr * 8 + cc, 0))
                    }
                    val home = if (s > 0) 60 else 4
                    val enemy = -s
                    if (sq == home && !attacked(bd, home, enemy)) {
                        val shortBit = if (s > 0) 1 else 4
                        val longBit = if (s > 0) 2 else 8
                        if ((cast and shortBit) != 0 && bd[home + 1] == 0 && bd[home + 2] == 0 && bd[home + 3] == s * 4 &&
                            !attacked(bd, home + 1, enemy)
                        ) out.add(Mv(sq, home + 2, 2))
                        if ((cast and longBit) != 0 && bd[home - 1] == 0 && bd[home - 2] == 0 && bd[home - 3] == 0 && bd[home - 4] == s * 4 &&
                            !attacked(bd, home - 1, enemy)
                        ) out.add(Mv(sq, home - 2, 3))
                    }
                }
                else -> {
                    val dirs = ArrayList<IntArray>()
                    if (t == 3 || t == 5) dirs.addAll(listOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1)))
                    if (t == 4 || t == 5) dirs.addAll(listOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1)))
                    for (dd in dirs) {
                        var rr = r + dd[0]
                        var cc = c + dd[1]
                        while (rr in 0..7 && cc in 0..7) {
                            val q = bd[rr * 8 + cc]
                            if (q * s > 0) break
                            out.add(Mv(sq, rr * 8 + cc, 0))
                            if (q != 0) break
                            rr += dd[0]
                            cc += dd[1]
                        }
                    }
                }
            }
        }
        return out
    }

    private fun applyMove(bd: IntArray, m: Mv, cast: Int): Pos {
        val nb = bd.copyOf()
        val p = nb[m.from]
        val s = if (p > 0) 1 else -1
        nb[m.to] = p
        nb[m.from] = 0
        var nc = cast
        var ne = -1
        when (m.kind) {
            1 -> nb[m.to + (if (s > 0) 8 else -8)] = 0
            2 -> { nb[m.to - 1] = nb[m.to + 1]; nb[m.to + 1] = 0 }
            3 -> { nb[m.to + 1] = nb[m.to - 2]; nb[m.to - 2] = 0 }
            4 -> nb[m.to] = 5 * s
            5 -> ne = (m.from + m.to) / 2
        }
        if (m.from == 60) nc = nc and 3.inv()
        if (m.from == 4) nc = nc and 12.inv()
        if (m.from == 63 || m.to == 63) nc = nc and 1.inv()
        if (m.from == 56 || m.to == 56) nc = nc and 2.inv()
        if (m.from == 7 || m.to == 7) nc = nc and 4.inv()
        if (m.from == 0 || m.to == 0) nc = nc and 8.inv()
        return Pos(nb, nc, ne)
    }

    private fun inCheck(bd: IntArray, s: Int): Boolean {
        val k = bd.indexOf(6 * s)
        return k >= 0 && attacked(bd, k, -s)
    }

    private fun legal(s: Int): List<Mv> =
        pseudo(b, s, castle, ep).filter { !inCheck(applyMove(b, it, castle).board, s) }

    override fun update(dt: Float) {
        val f0 = local.fire
        val f1 = remote.fire
        if (f0 && !prev0 && turn == 0) tap(local.x, local.y, 0)
        if (f1 && !prev1 && turn == 1) tap(remote.x, remote.y, 1)
        prev0 = f0
        prev1 = f1
    }

    private fun tap(x: Float, y: Float, player: Int) {
        var col = (x / 45f).toInt()
        var row = ((y - 20f) / 45f).toInt()
        if (x < 0f || y < 20f || col !in 0..7 || row !in 0..7) { sel = -1; return }
        if (player == 1) { col = 7 - col; row = 7 - row } // the guest sees the board turned around
        val sq = row * 8 + col
        val s = sgn(player)
        val moves = legal(s)
        val chosen = if (sel >= 0) moves.firstOrNull { it.from == sel && it.to == sq } else null
        if (chosen != null) {
            val pos = applyMove(b, chosen, castle)
            b = pos.board
            castle = pos.castle
            ep = pos.ep
            lastFrom = chosen.from
            lastTo = chosen.to
            sel = -1
            turn = 1 - turn
            val next = sgn(turn)
            checkFlag = inCheck(b, next)
            if (legal(next).isEmpty()) winner = if (checkFlag) player else 2 // checkmate, or stalemate = draw
            return
        }
        sel = if (b[sq] * s > 0 && moves.any { it.from == sq }) sq else -1
    }

    override fun write(o: Out) {
        for (v in b) o.i(v)
        o.i(turn); o.i(castle); o.i(ep); o.i(sel); o.i(lastFrom); o.i(lastTo); o.i(if (checkFlag) 1 else 0)
    }

    override fun read(i: In) {
        for (k in 0 until 64) b[k] = i.i()
        turn = i.i(); castle = i.i(); ep = i.i(); sel = i.i(); lastFrom = i.i(); lastTo = i.i(); checkFlag = i.i() == 1
    }

    override fun draw(d: DrawScope, me: Int) {
        d.drawRect(Color(0xFF262421), Offset.Zero, Size(width, height))
        val targets = if (sel >= 0) legal(sgn(turn)).filter { it.from == sel }.map { it.to } else emptyList()
        val kingSq = if (checkFlag) b.indexOf(6 * sgn(turn)) else -1
        val canvas = d.drawContext.canvas.nativeCanvas
        for (sq in 0 until 64) {
            val r = sq / 8
            val c = sq % 8
            val dr = if (me == 1) 7 - r else r
            val dc = if (me == 1) 7 - c else c
            val x = dc * 45f
            val y = 20f + dr * 45f
            d.drawRect(if ((r + c) % 2 == 0) Color(0xFFEEEED2) else Color(0xFF769656), Offset(x, y), Size(45f, 45f))
            if (sq == lastFrom || sq == lastTo) d.drawRect(Color(0x66FFEB3B), Offset(x, y), Size(45f, 45f))
            if (sq == sel) d.drawRect(Color(0x8800B0FF), Offset(x, y), Size(45f, 45f))
            if (sq == kingSq) d.drawRect(Color(0x99FF1744), Offset(x, y), Size(45f, 45f))
            val p = b[sq]
            if (p != 0) {
                val white = p > 0
                fillPaint.color = if (white) 0xFFFFFFFF.toInt() else 0xFF161616.toInt()
                strokePaint.color = if (white) 0xFF2B2B2B.toInt() else 0xFFE0E0E0.toInt()
                val g = glyphs[abs(p)]
                canvas.drawText(g, x + 22.5f, y + 34f, fillPaint)
                canvas.drawText(g, x + 22.5f, y + 34f, strokePaint)
            }
            if (sq in targets) d.drawCircle(Color(0x88000000), 7f, Offset(x + 22.5f, y + 22.5f))
        }
    }

    override fun scoreText(me: Int): String {
        val colour = if (me == 0) "White" else "Black"
        val move = if (turn == me) "your move" else "opponent's move"
        return "$colour: $move" + if (checkFlag) " - check!" else ""
    }
}
