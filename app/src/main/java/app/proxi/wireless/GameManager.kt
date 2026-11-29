package app.proxi.wireless

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import app.proxi.crypto.Crypto
import app.proxi.data.ProxiDatabase
import app.proxi.games.Game
import app.proxi.games.GameCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.UUID

data class GameInvite(val sessionId: String, val peerId: String, val peerName: String, val gameId: String)
data class GameSession(val id: String, val gameId: String, val peerId: String, val peerName: String, val isHost: Boolean)

/** Live packets for a game: length-prefixed, encrypted and authenticated with a per-game key (AES-256-GCM, counter nonces). */
class GameLink(
    private val input: DataInputStream,
    private val output: DataOutputStream,
    private val key: ByteArray,
    private val isHost: Boolean
) {
    private var sendCounter = 0L
    private var recvCounter = 0L

    private fun nonce(direction: Int, counter: Long): ByteArray {
        val n = ByteArray(12)
        n[0] = direction.toByte()
        ByteBuffer.wrap(n, 4, 8).putLong(counter)
        return n
    }

    @Synchronized
    fun send(data: ByteArray) {
        val ct = Crypto.aeadSeal(key, nonce(if (isHost) 1 else 2, sendCounter++), data)
        output.writeShort(ct.size)
        output.write(ct)
        output.flush()
    }

    /** Returns null if a packet failed authentication (it is simply ignored). */
    fun receive(): ByteArray? {
        val len = input.readUnsignedShort()
        val ct = ByteArray(len)
        input.readFully(ct)
        return Crypto.aeadOpen(key, nonce(if (isHost) 2 else 1, recvCounter++), ct)
    }
}

/**
 * Two-player games over the Bluetooth fast channel. Flow: the inviter sends an encrypted invitation; the other
 * person accepts; the inviter (the host) opens an L2CAP stream, the games exchange encrypted packets until someone quits.
 */
object GameManager {
    val incomingInvite = MutableStateFlow<GameInvite?>(null)
    val session = MutableStateFlow<GameSession?>(null)
    val status = MutableStateFlow("")
    val frame = MutableStateFlow(0)

    @Volatile var game: Game? = null
    @Volatile private var running = false
    @Volatile private var closer: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Returns why a game cannot start right now, or null if it can. */
    fun canPlayWith(peerId: String): String? = when {
        session.value != null -> "You are already in a game."
        NearbyManager.peerForId(peerId) == null -> "That person must be nearby right now."
        NearbyManager.psmFor(peerId) <= 0 -> "That phone does not offer the fast Bluetooth channel games need."
        else -> null
    }

    fun invite(peerId: String, peerName: String, gameId: String) {
        if (canPlayWith(peerId) != null || GameCatalog.create(gameId, true) == null) return
        val sid = UUID.randomUUID().toString()
        game = null
        session.value = GameSession(sid, gameId, peerId, peerName, true)
        status.value = "Waiting for $peerName to accept..."
        scope.launch { NearbyManager.queueSmall(peerId, "Q\ninvite\n$sid\n$gameId") }
        main.postDelayed({ if (session.value?.id == sid && game == null) end(sid, "$peerName did not answer") }, 60_000)
    }

    fun accept() {
        val inv = incomingInvite.value ?: return
        incomingInvite.value = null
        if (session.value != null) return
        game = null
        session.value = GameSession(inv.sessionId, inv.gameId, inv.peerId, inv.peerName, false)
        status.value = "Connecting to ${inv.peerName}..."
        scope.launch { NearbyManager.queueSmall(inv.peerId, "Q\naccept\n${inv.sessionId}") }
        main.postDelayed({ if (session.value?.id == inv.sessionId && game == null) end(inv.sessionId, "Could not connect") }, 25_000)
    }

    fun decline() {
        val inv = incomingInvite.value ?: return
        incomingInvite.value = null
        scope.launch { NearbyManager.queueSmall(inv.peerId, "Q\ndecline\n${inv.sessionId}") }
    }

    /** Quit: ends the game for both sides. */
    fun leave() {
        running = false
        closer?.invoke()
        closer = null
        session.value = null
        game = null
        status.value = ""
    }

    private fun end(sid: String, message: String) {
        if (session.value?.id != sid) return
        status.value = message
        running = false
        closer?.invoke()
        main.postDelayed({
            if (session.value?.id == sid) {
                session.value = null
                game = null
                status.value = ""
            }
        }, 2500)
    }

    /** An authenticated small message from [senderId] ("Q\n<type>\n<session>..."). Runs on a Bluetooth thread. */
    fun onControl(senderId: String, plain: String): Boolean {
        val p = plain.split("\n")
        if (p.size < 3) return false
        val sid = p[2]
        when (p[1]) {
            "invite" -> {
                val gameId = p.getOrNull(3) ?: return false
                if (GameCatalog.all.none { it.id == gameId }) return false
                if (NearbyManager.isBlocked(senderId) || session.value != null || incomingInvite.value != null) {
                    scope.launch { NearbyManager.queueSmall(senderId, "Q\ndecline\n$sid") }
                    return true
                }
                val name = try {
                    runBlocking(Dispatchers.IO) {
                        ProxiDatabase.get(NearbyManager.context!!).chatDao().contact(senderId)?.name
                    }
                } catch (e: Exception) {
                    null
                } ?: "Someone"
                incomingInvite.value = GameInvite(sid, senderId, name, gameId)
                NearbyManager.notifyIncoming(senderId, name, "invites you to play ${GameCatalog.title(gameId)}")
            }
            "accept" -> {
                val s = session.value
                if (s != null && s.isHost && s.id == sid && s.peerId == senderId && game == null) main.post { startHost(s) }
            }
            "decline" -> {
                val s = session.value
                if (s != null && s.id == sid && s.peerId == senderId) end(sid, "${s.peerName} declined")
            }
        }
        return true
    }

    private fun startHost(s: GameSession) {
        val me = NearbyManager.identity ?: return
        val peer = NearbyManager.peerForId(s.peerId)
        val psm = NearbyManager.psmFor(s.peerId)
        val pub = NearbyManager.pubFor(s.peerId)
        if (peer == null || psm <= 0 || pub == null) {
            end(s.id, "Cannot reach ${s.peerName} right now")
            return
        }
        val key = Crypto.randomBytes(32)
        val header = Crypto.seal(me, "T\n${s.id}\n${s.gameId}\n${Base64.encodeToString(key, Base64.NO_WRAP)}".toByteArray(Charsets.UTF_8), pub)
        status.value = "Connecting..."
        NearbyManager.connectGame(peer, psm, header, { msg -> end(s.id, "Could not connect: $msg") }) { input, output, close ->
            runSession(s, key, input, output, close, true)
        }
    }

    /** Guest side: the host's stream arrives here (runs on the connection's own thread until the game ends). */
    fun onIncomingStream(senderId: String, plain: String, din: DataInputStream, dout: DataOutputStream) {
        val p = plain.split("\n")
        val s = session.value
        val key = if (p.size >= 4) try { Base64.decode(p[3], Base64.NO_WRAP) } catch (e: Exception) { null } else null
        if (s == null || s.isHost || s.id != p.getOrNull(1) || s.peerId != senderId || game != null || key == null || key.size != 32) {
            dout.writeInt(-1)
            dout.flush()
            return
        }
        dout.writeInt(1)
        dout.flush()
        runSession(s, key, din, dout, { runCatching { din.close() }; runCatching { dout.close() } }, false)
    }

    /** Blocks until the game ends. The host simulates and sends snapshots; the guest sends its controls and draws what arrives. */
    private fun runSession(
        s: GameSession, key: ByteArray, din: DataInputStream, dout: DataOutputStream, close: () -> Unit, isHost: Boolean
    ) {
        val g = GameCatalog.create(s.gameId, isHost) ?: return
        val link = GameLink(din, dout, key, isHost)
        game = g
        closer = close
        running = true
        status.value = "Connected"
        val writer = Thread {
            var last = SystemClock.elapsedRealtime()
            var ticks = 0
            try {
                while (running) {
                    val now = SystemClock.elapsedRealtime()
                    val dt = ((now - last) / 1000f).coerceIn(0.001f, 0.05f)
                    last = now
                    if (isHost) {
                        synchronized(g) { g.step(dt) }
                        ticks++
                        if (ticks % 2 == 0) link.send(synchronized(g) { g.encodeState() })
                    } else {
                        link.send(g.local.encode())
                    }
                    frame.update { it + 1 }
                    Thread.sleep(if (isHost) 16L else 33L)
                }
            } catch (e: Exception) {
                // connection lost
            } finally {
                running = false
                runCatching { close() }
            }
        }
        writer.start()
        try {
            while (running) {
                val data = link.receive() ?: continue
                synchronized(g) {
                    if (isHost) g.remote.decodeInto(data) else g.decodeState(data)
                }
                if (!isHost) frame.update { it + 1 }
            }
        } catch (e: Exception) {
            // connection lost or closed
        }
        running = false
        end(s.id, "The game ended")
    }
}
