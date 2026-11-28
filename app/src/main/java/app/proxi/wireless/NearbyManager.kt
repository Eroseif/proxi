package app.proxi.wireless

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.proxi.data.ChatDao
import app.proxi.data.ContactEntity
import app.proxi.data.MessageEntity
import app.proxi.data.ProxiDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class NearbyUser(val token: String, val peerId: String?, val name: String, val age: Int?, val rssi: Int, val status: String)

/**
 * App-wide owner of nearby discovery and message delivery over the Bluetooth link.
 * Messages are stored first (Room), then delivered when the recipient is nearby; a message is
 * marked Delivered only after the other phone acknowledges it has stored it.
 */
object NearbyManager {
    private data class Prof(val peerId: String, val name: String, val age: Int?)

    private const val MAX_FRAME_TEXT = 1000
    private const val MAX_ATTACHMENT = 1_500_000
    private var appContext: Context? = null
    private var engine: BleEngine? = null
    private var dao: ChatDao? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val profiles = HashMap<String, Prof>()      // token -> profile
    private val lastTry = HashMap<String, Long>()       // token -> last profile fetch attempt
    private val lastSend = HashMap<String, Long>()      // message id -> last send attempt
    private var fetching: String? = null
    private var busy = false
    private var wanted = false
    private var myId = ""
    private var myName = ""
    @Volatile private var incomingId = ""
    @Volatile private var incomingReceived = 0
    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    val log = MutableStateFlow<List<String>>(emptyList())
    val running = MutableStateFlow(false)
    val bluetoothOn = MutableStateFlow(false)
    val blePeers = MutableStateFlow<List<BlePeer>>(emptyList())
    val users = MutableStateFlow<List<NearbyUser>>(emptyList())

    fun addLog(message: String) {
        val line = "${LocalTime.now().format(fmt)} $message"
        log.update { (it + line).takeLast(300) }
    }

    fun init(context: Context) {
        if (appContext != null) return
        val c = context.applicationContext
        appContext = c
        dao = ProxiDatabase.get(c).chatDao()
        engine = BleEngine(c, { addLog(it) }, { onPeers(it) }, { handleFrame(it) })
        engine?.progressProvider = { "$incomingId:$incomingReceived" }
        bluetoothOn.value = c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_ON -> {
                        bluetoothOn.value = true
                        addLog("Bluetooth switched on")
                        if (wanted) startEngine()
                    }
                    BluetoothAdapter.STATE_OFF -> {
                        bluetoothOn.value = false
                        addLog("Bluetooth switched off")
                        engine?.stop()
                        clear()
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            c, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    /** installId is the stable random ID other phones use to recognise this one across rotating discovery IDs. */
    fun setProfile(installId: String, name: String, age: Int?, showAge: Boolean) {
        myId = installId
        myName = name
        engine?.profileName = name
        engine?.profilePayload = installId + "\n" + name + if (showAge && age != null) "\n$age" else ""
        pump()
    }

    fun start(): Boolean {
        wanted = true
        val c = appContext ?: return false
        if (!DiagnosticsPermissions.allGranted(c)) return false
        return startEngine()
    }

    private fun startEngine(): Boolean {
        val ok = engine?.start() == true
        running.value = ok
        return ok
    }

    fun stop() {
        wanted = false
        engine?.stop()
        clear()
    }

    private fun clear() {
        running.value = false
        fetching = null
        busy = false
        blePeers.value = emptyList()
        users.value = emptyList()
    }

    fun sendTest(peer: BlePeer, text: String) {
        engine?.sendTest(peer, text)
    }

    private fun onPeers(list: List<BlePeer>) {
        blePeers.value = list
        rebuildUsers()
        pump()
    }

    private fun rebuildUsers() {
        users.value = blePeers.value.map { p ->
            val prof = profiles[p.token]
            NearbyUser(
                token = p.token,
                peerId = prof?.peerId,
                name = prof?.name ?: "PROXI user ${p.token.takeLast(4)}",
                age = prof?.age,
                rssi = p.rssi,
                status = if (prof != null) "Discoverable" else "Connecting"
            )
        }.sortedByDescending { it.rssi }
    }

    private fun peerFor(peerId: String): BlePeer? {
        val present = blePeers.value
        val token = profiles.entries.firstOrNull { e -> e.value.peerId == peerId && present.any { it.token == e.key } }?.key
        return present.firstOrNull { it.token == token }
    }

    /** Sends the next waiting message to a present peer, otherwise reads one unknown peer's profile. One link operation at a time. */
    fun pump() {
        scope.launch {
            if (busy || !running.value) return@launch
            busy = true
            val d = dao
            val now = SystemClock.elapsedRealtime()
            val pending = if (d == null) emptyList() else withContext(Dispatchers.IO) { d.pendingOutgoing() }
            val job = pending.firstNotNullOfOrNull { m ->
                val peer = peerFor(m.peerId)
                if (peer != null && now - (lastSend[m.id] ?: 0L) > 8_000) m to peer else null
            }
            if (job != null) {
                if (job.first.kind == 0) sendOne(job.first, job.second) else sendAttachment(job.first, job.second)
                return@launch
            }
            val target = blePeers.value.firstOrNull { it.token !in profiles && now - (lastTry[it.token] ?: 0L) > 5_000 }
            if (target == null) {
                busy = false
                return@launch
            }
            lastTry[target.token] = now
            engine?.fetchProfile(target) { payload ->
                val parts = payload?.split("\n")
                if (parts != null && parts.size >= 2 && parts[0].isNotBlank()) {
                    val prof = Prof(parts[0], parts[1], parts.getOrNull(2)?.toIntOrNull())
                    profiles[target.token] = prof
                    scope.launch(Dispatchers.IO) {
                        dao?.upsertContact(ContactEntity(prof.peerId, prof.name, prof.age, System.currentTimeMillis()))
                    }
                    addLog("Nearby: ${prof.name} is nearby")
                }
                rebuildUsers()
                busy = false
                pump()
            }
        }
    }

    private fun sendOne(m: MessageEntity, peer: BlePeer) {
        lastSend[m.id] = SystemClock.elapsedRealtime()
        val frame = "M\n${m.id}\n$myId\n$myName\n${m.timestamp}\n${m.text}".toByteArray(Charsets.UTF_8)
        engine?.sendFrame(peer, frame) { ok ->
            scope.launch {
                if (ok) withContext(Dispatchers.IO) { dao?.setStatus(m.id, 2) }
                addLog(if (ok) "Message delivered to ${peer.token}" else "Message not delivered yet, will retry")
                busy = false
                pump()
            }
        }
    }

    private fun sendAttachment(m: MessageEntity, peer: BlePeer) {
        lastSend[m.id] = SystemClock.elapsedRealtime()
        val path = m.filePath
        if (path == null || !File(path).exists()) {
            scope.launch {
                withContext(Dispatchers.IO) { dao?.setStatus(m.id, 3) }
                busy = false
                pump()
            }
            return
        }
        val header = "A\n${m.id}\n$myId\n$myName\n${m.timestamp}\n${m.kind}\n${m.sizeBytes}\n${m.sha256}\n${m.durationMs}"
        addLog("Sending ${m.sizeBytes} bytes to ${peer.token}")
        engine?.sendAttachment(
            peer, header.toByteArray(Charsets.UTF_8), m.id, File(path),
            { sent -> scope.launch(Dispatchers.IO) { dao?.setProgress(m.id, sent) } },
            { ok ->
                scope.launch {
                    if (ok) withContext(Dispatchers.IO) { dao?.completeOutgoing(m.id) }
                    addLog(if (ok) "Attachment delivered" else "Attachment interrupted, will resume")
                    busy = false
                    pump()
                }
            }
        )
    }

    /** Runs on a Bluetooth thread. Returns true only once the data is safely stored (or is a harmless test). */
    private fun handleFrame(frame: ByteArray): Boolean {
        if (frame.isEmpty()) return false
        val isText = frame.size > 1 && frame[0] == 'M'.code.toByte() && frame[1] == '\n'.code.toByte()
        return when {
            isText -> handleText(String(frame, Charsets.UTF_8))
            frame[0] == 'A'.code.toByte() && frame.size > 1 && frame[1] == '\n'.code.toByte() ->
                handleHeader(String(frame, Charsets.UTF_8))
            frame[0] == 'C'.code.toByte() && frame.size > 41 -> handleChunk(frame)
            else -> {
                addLog("BLE received: ${String(frame, Charsets.UTF_8).take(100)}")
                true
            }
        }
    }

    private suspend fun ensureContact(d: ChatDao, fromId: String, fromName: String) {
        if (d.contact(fromId) == null) {
            d.upsertContact(ContactEntity(fromId, fromName, null, System.currentTimeMillis()))
        }
    }

    private fun handleText(frame: String): Boolean {
        val parts = frame.split("\n", limit = 6)
        if (parts.size < 6) return false
        val id = parts[1]
        val fromId = parts[2]
        val fromName = parts[3].take(30)
        val timestamp = parts[4].toLongOrNull() ?: System.currentTimeMillis()
        val text = parts[5]
        if (id.isBlank() || id.length > 64 || fromId.isBlank() || fromId.length > 64 || text.length > MAX_FRAME_TEXT) return false
        if (fromId == myId) return true
        val d = dao ?: return false
        return try {
            runBlocking(Dispatchers.IO) {
                ensureContact(d, fromId, fromName)
                // IGNORE on duplicate id: a retried message is never stored twice, but is still acknowledged.
                d.insertMessage(MessageEntity(id, fromId, false, text, timestamp, 2, false))
            }
            addLog("Message received from $fromName")
            true
        } catch (e: Exception) {
            addLog("Could not store received message: ${e.message}")
            false
        }
    }

    private fun handleHeader(frame: String): Boolean {
        val p = frame.split("\n")
        if (p.size < 9) return false
        val id = p[1]
        val fromId = p[2]
        val fromName = p[3].take(30)
        val timestamp = p[4].toLongOrNull() ?: System.currentTimeMillis()
        val kind = p[5].toIntOrNull() ?: return false
        val size = p[6].toIntOrNull() ?: return false
        val sha = p[7]
        val duration = p[8].toIntOrNull() ?: 0
        if (id.length != 36 || fromId.isBlank() || fromId.length > 64 || kind !in 1..2 ||
            size !in 1..MAX_ATTACHMENT || sha.length != 64
        ) return false
        if (fromId == myId) return true
        val d = dao ?: return false
        return try {
            runBlocking(Dispatchers.IO) {
                ensureContact(d, fromId, fromName)
                d.insertMessage(
                    MessageEntity(
                        id, fromId, false, "", timestamp, 1, false,
                        kind = kind, filePath = null, sizeBytes = size, progress = 0, durationMs = duration, sha256 = sha
                    )
                )
                incomingId = id
                incomingReceived = d.message(id)?.progress ?: 0
            }
            true
        } catch (e: Exception) {
            addLog("Could not accept attachment: ${e.message}")
            false
        }
    }

    private fun handleChunk(frame: ByteArray): Boolean {
        val id = String(frame, 1, 36, Charsets.US_ASCII)
        val index = ByteBuffer.wrap(frame, 37, 4).int
        val data = frame.copyOfRange(41, frame.size)
        val d = dao ?: return false
        val c = appContext ?: return false
        return try {
            runBlocking(Dispatchers.IO) {
                val m = d.message(id) ?: return@runBlocking false
                if (m.fromMe || m.filePath != null) return@runBlocking true // already complete
                val incoming = File(c.filesDir, "incoming").apply { mkdirs() }
                val part = File(incoming, "$id.part")
                RandomAccessFile(part, "rw").use { raf ->
                    raf.seek(index.toLong() * BleEngine.CHUNK)
                    raf.write(data)
                }
                val received = minOf(m.sizeBytes, index * BleEngine.CHUNK + data.size)
                incomingId = id
                incomingReceived = received
                if (received < m.sizeBytes) {
                    d.setProgress(id, received)
                    return@runBlocking true
                }
                val digest = MessageDigest.getInstance("SHA-256")
                part.inputStream().use { input ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (actual != m.sha256) {
                    part.delete()
                    incomingReceived = 0
                    d.setProgress(id, 0)
                    addLog("Received file failed verification, asking sender to retry")
                    return@runBlocking false
                }
                val media = File(c.filesDir, "media").apply { mkdirs() }
                val dest = File(media, "$id.${if (m.kind == 1) "jpg" else "ogg"}")
                part.copyTo(dest, overwrite = true)
                part.delete()
                d.completeIncoming(id, dest.absolutePath)
                addLog("Received and verified ${m.sizeBytes} bytes")
                true
            }
        } catch (e: Exception) {
            addLog("Could not store received data: ${e.message}")
            false
        }
    }
}
