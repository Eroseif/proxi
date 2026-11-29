package app.proxi.games

import androidx.compose.ui.graphics.drawscope.DrawScope
import java.nio.ByteBuffer

/** Tiny binary writer/reader for game packets. */
class Out {
    private val b = ByteBuffer.allocate(1024)
    fun f(v: Float) { b.putFloat(v) }
    fun i(v: Int) { b.putInt(v) }
    fun bytes(): ByteArray = b.array().copyOf(b.position())
}

class In(data: ByteArray) {
    private val b = ByteBuffer.wrap(data)
    fun f(): Float = b.float
    fun i(): Int = b.int
}

/** One player's controls. For touch-position games x,y are world coordinates; for stick games they are -1..1. */
class Input {
    @Volatile var x = 0f
    @Volatile var y = 0f
    @Volatile var fire = false
    @Volatile var restart = false

    fun encode(): ByteArray {
        val o = Out()
        o.f(x)
        o.f(y)
        o.i((if (fire) 1 else 0) or (if (restart) 2 else 0))
        return o.bytes()
    }

    fun decodeInto(data: ByteArray) {
        val i = In(data)
        x = i.f()
        y = i.f()
        val flags = i.i()
        fire = (flags and 1) != 0
        restart = (flags and 2) != 0
    }
}

/**
 * A two-player game. The phone that sent the invitation is the host: it runs the simulation and sends state
 * snapshots; the guest sends its controls and draws what it receives. Everything is in world coordinates
 * (player 0 = host at the bottom, player 1 = guest at the top); the guest's screen is simply rotated 180 degrees.
 */
abstract class Game(val isHost: Boolean) {
    abstract val title: String
    abstract val width: Float
    abstract val height: Float

    /** false: touch position controls the player; true: on-screen stick plus fire button. */
    open val stickControls: Boolean = false

    val local = Input()
    val remote = Input()

    /** -1 = playing, 0 = host won, 1 = guest won. */
    @Volatile var winner = -1

    abstract fun reset()
    protected abstract fun update(dt: Float)
    protected abstract fun write(o: Out)
    protected abstract fun read(i: In)
    abstract fun draw(d: DrawScope, me: Int)
    abstract fun scoreText(me: Int): String

    /** Host only. */
    fun step(dt: Float) {
        if (winner >= 0) {
            if (local.restart || remote.restart) {
                local.restart = false
                remote.restart = false
                reset()
            }
            return
        }
        update(dt)
    }

    fun encodeState(): ByteArray {
        val o = Out()
        o.i(winner)
        write(o)
        return o.bytes()
    }

    fun decodeState(data: ByteArray) {
        val i = In(data)
        winner = i.i()
        read(i)
    }
}

data class GameInfo(val id: String, val title: String, val blurb: String)

object GameCatalog {
    val all = listOf(
        GameInfo("pong", "Pong", "Classic paddles and ball. First to 7."),
        GameInfo("hockey", "Air Hockey", "Slide your mallet, score in the other goal. First to 7."),
        GameInfo("space", "Space Battle", "Dogfight in space. Last ship flying wins."),
        GameInfo("tank", "Tank Battle", "Duel in a walled arena. Three hits wins.")
    )

    fun title(id: String): String = all.firstOrNull { it.id == id }?.title ?: "Game"

    fun create(id: String, isHost: Boolean): Game? = when (id) {
        "pong" -> Pong(isHost)
        "hockey" -> AirHockey(isHost)
        "space" -> SpaceBattle(isHost)
        "tank" -> TankBattle(isHost)
        else -> null
    }
}
