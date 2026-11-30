package app.proxi.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import app.proxi.games.drawLabel
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.games.Game
import app.proxi.games.GameCatalog
import app.proxi.wireless.GameManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun GameScreen(onClose: () -> Unit) {
    val session by GameManager.session.collectAsStateWithLifecycle()
    val status by GameManager.status.collectAsStateWithLifecycle()
    val tick by GameManager.frame.collectAsStateWithLifecycle()
    val s = session
    LaunchedEffect(s == null) { if (s == null) onClose() }
    DisposableEffect(Unit) { onDispose { GameManager.leave() } } // leaving the screen ends the game

    val game = GameManager.game
    val me = if (s != null && !s.isHost) 1 else 0

    Column(Modifier.fillMaxSize().background(Color(0xFF05070A)).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GameLogo(s?.gameId ?: "", 28.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(GameCatalog.title(s?.gameId ?: ""), color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
                Text(if (game != null) game.scoreText(me) else status, color = Color(0xFFB0B8C0), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { GameManager.leave() }) { Text("Quit", color = Color.White) }
        }
        if (game == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(status, color = Color.White, modifier = Modifier.padding(24.dp))
            }
        } else {
            GameField(game, me, tick, Modifier.weight(1f).fillMaxWidth())
            if (game.choices.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    game.choices.forEachIndexed { i, label ->
                        Button(onClick = { game.choose(i) }, modifier = Modifier.weight(1f)) { Text(label) }
                    }
                }
            }
            if (game.stickControls) Controls(game, me)
        }
    }
}

@Composable
private fun GameField(game: Game, me: Int, tick: Int, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(game, me) {
                if (!game.stickControls) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun set(p: Offset) {
                            val s = min(size.width / game.width, size.height / game.height)
                            val ox = (size.width - game.width * s) / 2f
                            val oy = (size.height - game.height * s) / 2f
                            var lx = (p.x - ox) / s
                            var ly = (p.y - oy) / s
                            if (me == 1 && game.rotatesForGuest) { lx = game.width - lx; ly = game.height - ly } // the guest's screen is rotated
                            game.local.x = lx
                            game.local.y = ly
                        }
                        game.local.fire = true // "finger is down": tap games and pool use it
                        set(down.position)
                        do {
                            val ev = awaitPointerEvent()
                            ev.changes.forEach { set(it.position); it.consume() }
                        } while (ev.changes.any { it.pressed })
                        scope.launch { delay(150); game.local.fire = false }
                    }
                }
            }
        ) {
            val redraw = tick // read so the field redraws on every new frame
            val s = min(size.width / game.width, size.height / game.height)
            val ox = (size.width - game.width * s) / 2f
            val oy = (size.height - game.height * s) / 2f
            withTransform({
                translate(ox, oy)
                scale(s, s, Offset.Zero)
                if (me == 1 && game.rotatesForGuest) rotate(180f, Offset(game.width / 2f, game.height / 2f))
            }) {
                synchronized(game) { game.draw(this, me) }
            }
            if (redraw < 0) return@Canvas
        }
        if (game.winner >= 0) {
            Box(Modifier.fillMaxSize().background(Color(0xAA000000)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        if (game.winner == 2) "Draw" else if (game.winner == me) "You won!" else "You lost",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Button(onClick = {
                        game.local.restart = true
                        scope.launch { delay(500); game.local.restart = false }
                    }) { Text("Rematch") }
                }
            }
        }
    }
}

/** Virtual stick on the left, fire button on the right. */
@Composable
private fun Controls(game: Game, me: Int) {
    Row(
        Modifier.fillMaxWidth().height(150.dp).padding(8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(130.dp).clip(CircleShape).background(Color(0x22FFFFFF)).pointerInput(me) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val origin = down.position
                    val radius = size.width / 2f
                    val sign = if (me == 1) -1f else 1f
                    do {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.first()
                        var dx = (c.position.x - origin.x) / radius
                        var dy = (c.position.y - origin.y) / radius
                        val m = hypot(dx, dy)
                        if (m > 1f) { dx /= m; dy /= m }
                        game.local.x = dx * sign
                        game.local.y = dy * sign
                        c.consume()
                    } while (ev.changes.any { it.pressed })
                    game.local.x = 0f
                    game.local.y = 0f
                }
            },
            contentAlignment = Alignment.Center
        ) { Text("MOVE", color = Color(0x88FFFFFF)) }
        Box(
            Modifier.size(96.dp).clip(CircleShape).background(Color(0x55FF5252)).pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    game.local.fire = true
                    do {
                        val ev = awaitPointerEvent()
                        ev.changes.forEach { it.consume() }
                    } while (ev.changes.any { it.pressed })
                    game.local.fire = false
                }
            },
            contentAlignment = Alignment.Center
        ) { Text("FIRE", color = Color.White) }
    }
}

/** Small logo for each game, drawn in code (no image files). */
@Composable
fun GameLogo(id: String, logoSize: Dp = 40.dp) {
    val bg = when (id) {
        "pong" -> Color(0xFF0B0F14)
        "hockey" -> Color(0xFF0C2B24)
        "space" -> Color(0xFF04060D)
        "tank" -> Color(0xFF1B2416)
        "pool" -> Color(0xFF0B6B3A)
        "rps" -> Color(0xFF3B2A5A)
        "chess" -> Color(0xFFEEEED2)
        "bomber" -> Color(0xFF2E7D32)
        else -> Color(0xFF333333)
    }
    val mine = Color(0xFF4FC3F7)
    val warm = Color(0xFFFF8A65)
    Canvas(Modifier.size(logoSize).clip(RoundedCornerShape(logoSize * 0.25f)).background(bg)) {
        val w = this.size.width
        val h = this.size.height
        when (id) {
            "pong" -> {
                drawRect(Color.White, Offset(w * 0.25f, h * 0.12f), Size(w * 0.5f, h * 0.09f))
                drawRect(mine, Offset(w * 0.25f, h * 0.79f), Size(w * 0.5f, h * 0.09f))
                drawCircle(Color.White, w * 0.07f, Offset(w * 0.6f, h * 0.5f))
            }
            "hockey" -> {
                drawRect(Color.White, Offset(w * 0.3f, h * 0.04f), Size(w * 0.4f, h * 0.05f))
                drawCircle(mine, w * 0.2f, Offset(w * 0.36f, h * 0.64f))
                drawCircle(Color.White, w * 0.08f, Offset(w * 0.66f, h * 0.36f))
            }
            "space" -> {
                val ship = Path().apply {
                    moveTo(w * 0.5f, h * 0.18f)
                    lineTo(w * 0.28f, h * 0.78f)
                    lineTo(w * 0.72f, h * 0.78f)
                    close()
                }
                drawPath(ship, mine)
                drawCircle(Color.White, w * 0.04f, Offset(w * 0.5f, h * 0.08f))
                drawCircle(warm, w * 0.04f, Offset(w * 0.82f, h * 0.3f))
            }
            "tank" -> {
                drawRect(mine, Offset(w * 0.18f, h * 0.34f), Size(w * 0.46f, h * 0.34f))
                drawRect(Color.White, Offset(w * 0.6f, h * 0.46f), Size(w * 0.26f, h * 0.1f))
                drawCircle(Color(0xFFFFEB3B), w * 0.04f, Offset(w * 0.92f, h * 0.51f))
            }
            "pool" -> {
                drawCircle(Color.White, w * 0.17f, Offset(w * 0.34f, h * 0.64f))
                drawCircle(Color(0xFFE53935), w * 0.14f, Offset(w * 0.66f, h * 0.38f))
                drawCircle(Color.Black, w * 0.12f, Offset(w * 0.3f, h * 0.28f))
            }
            "rps" -> {
                drawCircle(Color(0xFFB0A8C8), w * 0.14f, Offset(w * 0.24f, h * 0.55f))
                drawRect(Color.White, Offset(w * 0.42f, h * 0.38f), Size(w * 0.16f, h * 0.34f))
                drawLine(warm, Offset(w * 0.68f, h * 0.35f), Offset(w * 0.9f, h * 0.72f), w * 0.05f)
                drawLine(warm, Offset(w * 0.9f, h * 0.35f), Offset(w * 0.68f, h * 0.72f), w * 0.05f)
            }
            "bomber" -> {
                drawCircle(Color.Black, w * 0.24f, Offset(w * 0.46f, h * 0.62f))
                drawLine(Color(0xFFBCAAA4), Offset(w * 0.6f, h * 0.45f), Offset(w * 0.72f, h * 0.28f), w * 0.04f)
                drawCircle(Color(0xFFFF9800), w * 0.09f, Offset(w * 0.75f, h * 0.24f))
                drawCircle(Color(0xFFFFEB3B), w * 0.04f, Offset(w * 0.75f, h * 0.24f))
            }
            "chess" -> {
                drawRect(Color(0xFF769656), Offset(0f, h * 0.5f), Size(w * 0.5f, h * 0.5f))
                drawRect(Color(0xFF769656), Offset(w * 0.5f, 0f), Size(w * 0.5f, h * 0.5f))
                drawLabel("\u265E", w / 2f, h * 0.76f, h * 0.78f, 0xFF161616.toInt())
            }
        }
    }
}
