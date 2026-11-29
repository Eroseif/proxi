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
                Text(GameCatalog.title(s?.gameId ?: ""), color = Color.White, style = MaterialTheme.typography.titleMedium)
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
                            if (me == 1) { lx = game.width - lx; ly = game.height - ly } // the guest's screen is rotated
                            game.local.x = lx
                            game.local.y = ly
                        }
                        set(down.position)
                        do {
                            val ev = awaitPointerEvent()
                            ev.changes.forEach { set(it.position); it.consume() }
                        } while (ev.changes.any { it.pressed })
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
                if (me == 1) rotate(180f, Offset(game.width / 2f, game.height / 2f))
            }) {
                synchronized(game) { game.draw(this, me) }
            }
            if (redraw < 0) return@Canvas
        }
        if (game.winner >= 0) {
            Box(Modifier.fillMaxSize().background(Color(0xAA000000)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(if (game.winner == me) "You won!" else "You lost", color = Color.White, style = MaterialTheme.typography.headlineMedium)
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
