package app.proxi.wireless

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.proxi.crypto.Crypto
import app.proxi.data.ChatDao
import app.proxi.data.ContactEntity
import app.proxi.data.GroupDao
import app.proxi.data.GroupOutboxEntity
import app.proxi.data.MessageEntity
import app.proxi.data.NotifPrefs
import app.proxi.data.ProxiDatabase
import app.proxi.data.SettingsStore
import app.proxi.ui.ImageUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class NearbyUser(val token: String, val peerId: String?, val name: String, val age: Int?, val rssi: Int, val status: String, val favourite: Boolean = false, val signal: String = "")

/**
 * App-wide owner of nearby discovery and message delivery.
 * Every message and file key is end-to-end encrypted (see Crypto) before it leaves this phone.
 * Messages are stored first (Room), then delivered when the recipient is nearby; a message is marked
 * Delivered only after the other phone acknowledges it has stored it.
 */
object NearbyManager {
    private class Prof(val peerId: String, val name: String, val age: Int?, val pub: ByteArray, val psm: Int)

    /** A phone we can reach over the Wi-Fi network. */
    private class LanPeer(val prof: Prof, val host: InetAddress, val port: Int, var fails: Int = 0)

    /** Someone we can talk to right now: over Bluetooth, over Wi-Fi, or both. Wi-Fi is preferred (much faster). */
    private class Target(val peerId: String, val ble: BlePeer?, val lan: LanPeer?) {
        val label: String get() = lan?.prof?.name ?: ble?.token ?: peerId
    }

    private const val MAX_FRAME_TEXT = 1000
    private const val MAX_ATTACHMENT = 1_500_000
    private var appContext: Context? = null
    private var engine: BleEngine? = null
    private var dao: ChatDao? = null
    private var groupDao: GroupDao? = null
    private var lan: LanEngine? = null
    private var direct: DirectEngine? = null
    private var aware: AwareTransport? = null
    private val lastDirectRequest = HashMap<String, Long>()
    private val lanPeers = ConcurrentHashMap<String, LanPeer>() // peerId -> peer on our Wi-Fi network
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> addLog("Error: ${e.message}") })
    private val profiles = HashMap<String, Prof>()      // discovery token -> verified profile
    private val lastTry = HashMap<String, Long>()       // token -> last profile fetch attempt
    private val lastSend = HashMap<String, Long>()      // message id -> last send attempt
    private val l2capFails = HashMap<String, Int>()     // token -> consecutive fast-channel failures
    private var busy = false
    private var wanted = false
    @Volatile private var ident: Crypto.Identity? = null
    @Volatile private var myName = ""
    @Volatile private var incomingId = ""
    @Volatile private var myAvatar: File? = null
    private val lastAvatarRequest = HashMap<String, String>()
    @Volatile private var incomingReceived = 0
    @Volatile var activeChat: String? = null
    @Volatile private var blockedIds: Set<String> = emptySet()
    @Volatile private var favouriteIds: Set<String> = emptySet()
    @Volatile private var prefs = NotifPrefs()
    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    val myId: String get() = ident?.id ?: ""
    val identity: Crypto.Identity? get() = ident
    val displayName: String get() = myName
    val context: Context? get() = appContext
    fun isBlocked(peerId: String) = peerId in blockedIds

    val log = MutableStateFlow<List<String>>(emptyList())
    val running = MutableStateFlow(false)
    val lanRunning = MutableStateFlow(false)
    val directOn = MutableStateFlow(false)
    val awareOn = MutableStateFlow(false)
    /** True for a few seconds after the user pressed refresh on the Nearby tab. */
    val refreshing = MutableStateFlow(false)
    val wifiOn = MutableStateFlow(false)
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
        app.proxi.CrashReporter.install(c)
        appContext = c
        dao = ProxiDatabase.get(c).chatDao()
        groupDao = ProxiDatabase.get(c).groupDao()
        engine = BleEngine(c, { addLog(it) }, { onPeers(it) }, { handleFrame(it) })
        scope.launch {
            SettingsStore.flow(c).collect {
                prefs = it
                if (engine?.visible == it.invisible) {
                    engine?.applyVisibility(!it.invisible)
                    lan?.applyVisibility(!it.invisible)
                    direct?.applyVisibility(!it.invisible)
                    aware?.applyVisibility(!it.invisible)
                    if (running.value) {
                        blePeers.value = emptyList()
                        users.value = emptyList()
                    }
                }
            }
        }
        scope.launch {
            dao?.observeContacts()?.collect { list ->
                blockedIds = list.filter { it.blocked }.map { it.peerId }.toSet()
                favouriteIds = list.filter { it.favourite }.map { it.peerId }.toSet()
                rebuildUsers()
            }
        }
        lan = LanEngine(c, { addLog(it) }) { syncLan() }
        lan?.streamHandler = { input, output -> handleStream(input, output) }
        lan?.profileProvider = {
            val payload = engine?.profilePayload ?: ""
            if (engine?.visible == false || payload.isEmpty()) "" else payload + "0"
        }
        direct = DirectEngine(c, { addLog(it) }) { onDirectChanged() }
        aware = AwareTransport(c, { addLog(it) }, { onDirectChanged() }) { peerId, host, port, network ->
            lan?.linkNetworks?.add(network)
            lan?.probeAt(host, port)
            addLog("Wi-Fi Aware: checking who is at the end of the link")
        }
        registerWifiWatcher(c)
        engine?.progressProvider = { "$incomingId:$incomingReceived" }
        engine?.streamHandler = { input, output -> handleStream(input, output) }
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
                        clearBle()
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            c, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    /** Publishes our name, optional age, public key and picture fingerprint to people who connect to us. */
    fun setProfile(name: String, age: Int?, showAge: Boolean, showPicture: Boolean, picturePath: String?) {
        val c = appContext ?: return
        myName = name
        engine?.profileName = name
        scope.launch {
            val i = withContext(Dispatchers.IO) { Crypto.identity(c) }
            ident = i
            val avatar = withContext(Dispatchers.IO) {
                if (showPicture && picturePath != null) makeAvatar(c, File(picturePath)) else null
            }
            myAvatar = avatar
            val hash = if (avatar == null) "" else withContext(Dispatchers.IO) { sha256Hex(avatar.readBytes()) }
            engine?.profilePayload = i.id + "\n" + name + "\n" + (if (showAge && age != null) age.toString() else "") +
                "\n" + Base64.encodeToString(i.pub, Base64.NO_WRAP) + "\n" + hash + "\n"
            lan?.publish(i.id, name, if (showAge) age else null, Base64.encodeToString(i.pub, Base64.NO_WRAP), hash)
            direct?.publish(i.id, name)
            aware?.publish(i.id, name)
            pump()
        }
    }

    /** A small (256 px) copy of the profile picture, so it crosses the link in a moment. */
    private fun makeAvatar(c: Context, src: File): File? = try {
        if (!src.exists()) {
            null
        } else {
            val bmp = ImageUtil.decode(c, Uri.fromFile(src), 256)
            val out = File(c.filesDir, "avatar_small.jpg")
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            out
        }
    } catch (e: Exception) {
        null
    }

    private fun sha256Hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    fun start(): Boolean {
        wanted = true
        val c = appContext ?: return false
        if (!DiagnosticsPermissions.allGranted(c)) return false
        ensureProfile(c)
        val wifiOk = startLan()
        val directOk = startDirect()
        aware?.localPort = lan?.port ?: 0
        awareOn.value = runCatching { aware?.start() == true }.getOrDefault(false)
        val bleOk = startEngine()
        return bleOk || wifiOk || directOk
    }

    /** Look again for people nearby, over Bluetooth and over Wi-Fi. */
    fun refresh() {
        val c = appContext ?: return
        if (refreshing.value) return
        if (!DiagnosticsPermissions.allGranted(c)) return
        refreshing.value = true
        wanted = true
        addLog("Refreshing nearby users")
        if (engine?.isRunning == true) engine?.rescan() else startEngine()
        if (lan?.isRunning == true) {
            lanPeers.clear()
            rebuildUsers()
            lan?.refresh()
        } else {
            startLan()
        }
        direct?.refresh()
        scope.launch {
            kotlinx.coroutines.delay(7_000) // also keeps within Android's limit on how often a scan may restart
            refreshing.value = false
        }
    }

    /** Hotspot mode joined or left a network: look again on it. */
    fun wifiNetworkChanged(network: Network?) {
        lan?.extraNetwork = network
        lan?.refresh()
    }

    private fun startDirect(): Boolean {
        val ok = runCatching { direct?.start() == true }.getOrDefault(false)
        directOn.value = ok
        return ok
    }

    /** Wi-Fi Direct found someone, or its link opened or closed. */
    private fun onDirectChanged() {
        scope.launch {
            val d = direct
            withContext(Dispatchers.IO) {
                // A phone seen only over Wi-Fi Direct still gets a contact entry, so a chat can be opened and messages queued.
                d?.peers?.values?.forEach { p ->
                    if (dao?.contact(p.peerId) == null) {
                        dao?.upsertContact(ContactEntity(p.peerId, p.name, null, System.currentTimeMillis(), null))
                    }
                }
                aware?.peers?.values?.forEach { p ->
                    if (dao?.contact(p.peerId) == null) {
                        dao?.upsertContact(ContactEntity(p.peerId, p.name, null, System.currentTimeMillis(), null))
                    }
                }
            }
            rebuildUsers()
            if (d?.connected == true) {
                // The link has an address a moment after it forms: look for the other phone on it a few times.
                for (wait in listOf(1_000L, 2_000L, 3_000L, 4_000L)) {
                    kotlinx.coroutines.delay(wait)
                    lan?.scan()
                }
            }
            pump()
        }
    }

    /** Something is waiting for [peerId] and we cannot reach them yet, but we saw them over Wi-Fi Direct: connect. */
    private fun requestDirect(peerId: String) {
        val d = direct ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - (lastDirectRequest[peerId] ?: 0L) < 30_000) return
        if (aware?.peerFor(peerId) == null && d.peerFor(peerId) == null) return
        lastDirectRequest[peerId] = now
        if (aware?.peerFor(peerId) != null) {
            aware?.localPort = lan?.port ?: 0
            runCatching { aware?.connect(peerId) } // Wi-Fi Aware needs no invitation, so it goes first
            return
        }
        val peer = d.peerFor(peerId) ?: return
        addLog("Wi-Fi Direct: connecting to ${peer.name}")
        runCatching { d.connect(peer, myId < peerId) }
    }

    private fun startLan(): Boolean {
        val ok = lan?.start() == true
        lanRunning.value = ok
        return ok
    }

    private fun startEngine(): Boolean {
        val ok = engine?.start() == true
        running.value = ok
        return ok
    }

    fun stop() {
        wanted = false
        engine?.stop()
        lan?.stop()
        lanRunning.value = false
        direct?.stop()
        directOn.value = false
        aware?.stop()
        awareOn.value = false
        lanPeers.clear()
        clearBle()
    }

    private fun clearBle() {
        running.value = false
        busy = false
        blePeers.value = emptyList()
        rebuildUsers()
    }

    /** Tracks whether we are on a Wi-Fi network, and restarts Wi-Fi discovery when one appears. */
    private fun registerWifiWatcher(c: Context) {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return
        wifiOn.value = cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        runCatching {
            cm.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        wifiOn.value = true
                        addLog("Wi-Fi network connected")
                        lan?.refresh()
                    }

                    override fun onLost(network: Network) {
                        wifiOn.value = false
                        addLog("Wi-Fi network lost")
                        lanPeers.clear()
                        rebuildUsers()
                    }
                }
            )
        }
    }

    /** Called (from any thread) when phones on the Wi-Fi network appear or disappear. */
    private fun syncLan() {
        val list = lan?.found?.values?.toList() ?: emptyList()
        scope.launch {
            val seen = HashSet<String>()
            for (f in list) {
                seen.add(f.peerId)
                val old = lanPeers[f.peerId]
                if (old == null || old.host != f.host || old.port != f.port) {
                    val prof = Prof(f.peerId, f.name, f.age, f.pub, 0)
                    lanPeers[f.peerId] = LanPeer(prof, f.host, f.port)
                    addLog("Wi-Fi: ${f.name} is on this network")
                    launch(Dispatchers.IO) { saveContact(prof, f.pubB64, f.avatarHash) }
                }
            }
            lanPeers.keys.retainAll(seen)
            rebuildUsers()
            pump()
        }
    }

    /** Remembers someone found over Wi-Fi (keeps their favourite/blocked flags) and asks for their picture if needed. */
    private suspend fun saveContact(prof: Prof, pubB64: String, hash: String) {
        val old = dao?.contact(prof.peerId)
        dao?.upsertContact(
            ContactEntity(
                prof.peerId, prof.name, prof.age, System.currentTimeMillis(), pubB64,
                old?.blocked == true, old?.favourite == true, old?.picturePath, old?.avatarHash
            )
        )
        if (hash.isNotEmpty() && old?.avatarHash != hash && lastAvatarRequest[prof.peerId] != hash) {
            lastAvatarRequest[prof.peerId] = hash
            groupDao?.addOutbox(GroupOutboxEntity(messageId = "", groupId = "", recipientId = prof.peerId, plaintext = "P\n$hash"))
            pump()
        }
    }

    fun sendTest(peer: BlePeer, text: String) {
        engine?.sendTest(peer, text)
    }

    private fun onPeers(list: List<BlePeer>) {
        try {
            onPeersUnsafe(list)
        } catch (e: Exception) {
            addLog("Error updating the list of people: ${e.message}")
        }
    }

    private fun onPeersUnsafe(list: List<BlePeer>) {
        blePeers.value = list
        rebuildUsers()
        pump()
    }

    private fun signalLabel(rssi: Int) = when {
        rssi > -60 -> "Very close"
        rssi > -75 -> "Near"
        else -> "Far"
    }

    private fun rebuildUsers() {
        val out = ArrayList<NearbyUser>()
        val withProfile = HashSet<String>()
        blePeers.value.forEach { p ->
            val prof = profiles[p.token]
            if (prof != null && prof.peerId in blockedIds) return@forEach
            if (prof != null) withProfile.add(prof.peerId)
            val alsoWifi = prof != null && lanPeers.containsKey(prof.peerId)
            out.add(
                NearbyUser(
                    token = p.token,
                    peerId = prof?.peerId,
                    name = prof?.name ?: "PROXI user ${p.token.takeLast(4)}",
                    age = prof?.age,
                    rssi = p.rssi,
                    status = if (prof != null) "Discoverable" else "Connecting",
                    favourite = prof != null && prof.peerId in favouriteIds,
                    signal = signalLabel(p.rssi) + if (alsoWifi) " \u00B7 Wi-Fi" else ""
                )
            )
        }
        lanPeers.values.forEach { l ->
            val id = l.prof.peerId
            if (id in withProfile || id in blockedIds) return@forEach
            out.add(
                NearbyUser(
                    token = "lan-$id", peerId = id, name = l.prof.name, age = l.prof.age, rssi = -50,
                    status = "Discoverable", favourite = id in favouriteIds, signal = "On your Wi-Fi"
                )
            )
        }
        direct?.peers?.values?.forEach { dp ->
            val id = dp.peerId
            if (id in withProfile || lanPeers.containsKey(id) || id in blockedIds) return@forEach
            out.add(
                NearbyUser(
                    token = "p2p-$id", peerId = id, name = dp.name, age = null, rssi = -65,
                    status = "Tap to chat; Wi-Fi Direct links when needed", favourite = id in favouriteIds, signal = "Wi-Fi Direct"
                )
            )
        }
        aware?.peers?.values?.forEach { ap ->
            val id = ap.peerId
            if (id in withProfile || lanPeers.containsKey(id) || id in blockedIds || out.any { it.peerId == id }) return@forEach
            out.add(
                NearbyUser(
                    token = "aware-$id", peerId = id, name = ap.name, age = null, rssi = -60,
                    status = "Tap to chat; a Wi-Fi Aware link opens when needed", favourite = id in favouriteIds, signal = "Wi-Fi Aware"
                )
            )
        }
        // One entry per person and per token: the list uses these as keys, and a repeat would crash it.
        val seenIds = HashSet<String>()
        val seenTokens = HashSet<String>()
        users.value = out.filter { u -> (u.peerId == null || seenIds.add(u.peerId)) && seenTokens.add(u.token) }
            .sortedWith(compareByDescending<NearbyUser> { it.favourite }.thenByDescending { it.rssi })
    }

    private fun profFor(peerId: String): Prof? {
        val present = blePeers.value
        return profiles.entries.firstOrNull { e -> e.value.peerId == peerId && present.any { it.token == e.key } }?.value
    }

    fun peerForId(peerId: String): BlePeer? = peerFor(peerId)
    fun psmFor(peerId: String): Int = profFor(peerId)?.psm ?: 0
    fun pubFor(peerId: String): ByteArray? = profFor(peerId)?.pub ?: lanPeers[peerId]?.prof?.pub

    private fun targetFor(peerId: String): Target? {
        val ble = peerFor(peerId)
        val l = lanPeers[peerId]
        return if (ble == null && l == null) null else Target(peerId, ble, l)
    }

    private fun profOf(t: Target): Prof? = t.lan?.prof ?: t.ble?.let { profiles[it.token] }

    /** Why a live game cannot start with [peerId] right now, or null if a fast link (Wi-Fi or fast Bluetooth) is available. */
    fun fastLinkProblem(peerId: String): String? = when {
        lanPeers.containsKey(peerId) -> null
        peerFor(peerId) != null && psmFor(peerId) > 0 -> null
        aware?.peerFor(peerId) != null || direct?.peerFor(peerId) != null -> {
            requestDirect(peerId)
            "Setting up a direct Wi-Fi link. If the other phone shows a connection request, accept it, wait a few seconds, then start the game again."
        }
        peerFor(peerId) == null -> "That person must be nearby right now."
        else -> "These phones only have the slow Bluetooth link right now and Wi-Fi Direct did not find the other phone. Check that Wi-Fi is switched on for both, or use Settings, Wi-Fi hotspot mode."
    }

    /** Sends one encrypted frame over Wi-Fi if possible, otherwise Bluetooth. */
    private fun deliverFrame(t: Target, frame: ByteArray, done: (Boolean) -> Unit) {
        direct?.touch()
        val l = t.lan
        val b = t.ble
        if (l != null) {
            lan?.sendFrame(l.host, l.port, frame) { ok ->
                if (ok) {
                    l.fails = 0
                    done(true)
                } else {
                    l.fails++
                    if (l.fails >= 2) {
                        lanPeers.remove(l.prof.peerId)
                        rebuildUsers()
                    }
                    if (b != null) engine?.sendFrame(b, frame, done) else done(false)
                }
            }
            return
        }
        if (b != null) engine?.sendFrame(b, frame, done) else done(false)
    }

    fun connectGame(
        peerId: String, header: ByteArray, onFail: (String) -> Unit,
        onConnected: (java.io.DataInputStream, java.io.DataOutputStream, () -> Unit) -> Unit
    ) {
        val l = lanPeers[peerId]
        if (l != null) {
            lan?.connectGameStream(l.host, l.port, header, onFail, onConnected)
            return
        }
        val ble = peerFor(peerId)
        val psm = psmFor(peerId)
        if (ble == null || psm <= 0) {
            onFail("no fast connection")
            return
        }
        engine?.connectGameStream(ble, psm, header, onFail, onConnected)
    }

    /** Queues a small encrypted message (read receipt, avatar request, game invitation) for [peerId]. */
    suspend fun queueSmall(peerId: String, plaintext: String) {
        val gd = groupDao ?: return
        gd.addOutbox(GroupOutboxEntity(messageId = "", groupId = "", recipientId = peerId, plaintext = plaintext))
        pump()
    }

    private fun peerFor(peerId: String): BlePeer? {
        val present = blePeers.value
        val token = profiles.entries.firstOrNull { e -> e.value.peerId == peerId && present.any { it.token == e.key } }?.key
        return present.firstOrNull { it.token == token }
    }

    /** Sends the next waiting message to a present peer, otherwise reads one unknown peer's profile. One link operation at a time. */
    fun pump() {
        scope.launch {
            if (busy || !(running.value || lanRunning.value) || ident == null) return@launch
            busy = true
            val d = dao
            val now = SystemClock.elapsedRealtime()
            val pending = if (d == null) emptyList() else withContext(Dispatchers.IO) { d.pendingOutgoing() }
            val gd = groupDao
            val boxes = if (gd == null) emptyList() else withContext(Dispatchers.IO) { gd.outbox() }
            pending.map { it.peerId }.distinct().forEach { if (targetFor(it) == null) requestDirect(it) }
            boxes.map { it.recipientId }.distinct().forEach { if (targetFor(it) == null) requestDirect(it) }
            val job = pending.firstNotNullOfOrNull { m ->
                val peer = targetFor(m.peerId)
                if (peer != null && m.peerId !in blockedIds && now - (lastSend[m.id] ?: 0L) > 8_000) m to peer else null
            }
            if (job != null) {
                when {
                    job.first.status == 5 -> sendDelete(job.first, job.second)
                    job.first.kind == 0 -> sendOne(job.first, job.second)
                    else -> sendAttachment(job.first, job.second)
                }
                return@launch
            }
            val box = boxes.firstNotNullOfOrNull { o ->
                val peer = targetFor(o.recipientId)
                if (peer != null && o.recipientId !in blockedIds && now - (lastSend["o${o.id}"] ?: 0L) > 8_000) o to peer else null
            }
            if (box != null) {
                sendGroupText(box.first, box.second)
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
                if (parts != null && parts.size >= 4) {
                    val pub = try { Base64.decode(parts[3], Base64.NO_WRAP) } catch (e: Exception) { null }
                    // The ID must be the hash of the public key, otherwise someone is claiming an ID that is not theirs.
                    if (pub != null && pub.size == 65 && Crypto.idOf(pub) == parts[0]) {
                        val prof = Prof(parts[0], parts[1].take(30), parts[2].toIntOrNull(), pub, parts.getOrNull(5)?.trim()?.toIntOrNull() ?: 0)
                        profiles[target.token] = prof
                        scope.launch(Dispatchers.IO) {
                            val old = dao?.contact(prof.peerId)
                            dao?.upsertContact(
                                ContactEntity(
                                    prof.peerId, prof.name, prof.age, System.currentTimeMillis(), parts[3],
                                    old?.blocked == true, old?.favourite == true, old?.picturePath, old?.avatarHash
                                )
                            )
                            // They share a picture we do not have (or a newer one): ask for it once.
                            val hash = parts.getOrNull(4)?.trim() ?: ""
                            if (hash.isNotEmpty() && old?.avatarHash != hash && lastAvatarRequest[prof.peerId] != hash) {
                                lastAvatarRequest[prof.peerId] = hash
                                groupDao?.addOutbox(GroupOutboxEntity(messageId = "", groupId = "", recipientId = prof.peerId, plaintext = "P\n$hash"))
                                pump()
                            }
                        }
                        addLog("Nearby: ${prof.name} is nearby")
                    } else {
                        addLog("Ignored a profile whose ID does not match its key")
                    }
                }
                rebuildUsers()
                busy = false
                pump()
            }
        }
    }

    private fun sendOne(m: MessageEntity, peer: Target) {
        lastSend[m.id] = SystemClock.elapsedRealtime()
        val me = ident
        val prof = profOf(peer)
        if (me == null || prof == null) {
            busy = false
            return
        }
        val plain = "M\n${m.id}\n${me.id}\n$myName\n${m.timestamp}\n${m.text}"
        val frame = Crypto.seal(me, plain.toByteArray(Charsets.UTF_8), prof.pub)
        deliverFrame(peer, frame) { ok ->
            scope.launch {
                if (ok) withContext(Dispatchers.IO) { dao?.setStatus(m.id, 2) }
                addLog(if (ok) "Message delivered to ${peer.label}" else "Message not delivered yet, will retry")
                busy = false
                pump()
            }
        }
    }

    private fun outboxFile(c: Context, id: String) = File(File(c.filesDir, "outbox"), "$id.enc")

    private fun sendAttachment(m: MessageEntity, peer: Target) {
        lastSend[m.id] = SystemClock.elapsedRealtime()
        val c = appContext
        val me = ident
        val prof = profOf(peer)
        val blob = c?.let { outboxFile(it, m.id) }
        if (c == null || me == null || prof == null || m.fileKey == null || blob == null || !blob.exists()) {
            scope.launch {
                withContext(Dispatchers.IO) { dao?.setStatus(m.id, 3) }
                busy = false
                pump()
            }
            return
        }
        // A hidden per-member copy of a group picture/voice message (kind 11/12) travels under the group message's ID.
        val carrier = m.kind >= 11
        val wireId = if (carrier) m.text else m.id
        val wireKind = if (carrier) m.kind - 10 else m.kind
        val groupId = if (carrier) (m.senderId ?: "") else ""
        val plainHeader = "A\n$wireId\n${me.id}\n$myName\n${m.timestamp}\n$wireKind\n${m.sizeBytes}\n${m.sha256}\n${m.durationMs}\n${m.fileKey}\n$groupId"
        val header = Crypto.seal(me, plainHeader.toByteArray(Charsets.UTF_8), prof.pub)
        val onProgress: (Int) -> Unit = { sent -> scope.launch(Dispatchers.IO) { dao?.setProgress(m.id, sent) } }
        val finish: (Boolean) -> Unit = { ok ->
            scope.launch {
                if (ok) {
                    withContext(Dispatchers.IO) {
                        dao?.completeOutgoing(m.id)
                        if (m.kind >= 3) dao?.deleteMessage(m.id) // hidden control or picture message
                        if (m.kind >= 11) {
                            dao?.bumpDelivered(m.text)
                            dao?.markAllDelivered(m.text)
                        }
                    }
                    runCatching { blob.delete() }
                }
                addLog(if (ok) "Attachment delivered" else "Attachment interrupted, will resume")
                busy = false
                pump()
            }
        }
        val lanPeer = peer.lan
        val ble = peer.ble
        fun viaBle(b: BlePeer) {
            val psm = profiles[b.token]?.psm ?: 0
            if (psm > 0 && (l2capFails[b.token] ?: 0) < 2) {
                addLog("Sending ${m.sizeBytes} bytes over the fast Bluetooth channel")
                engine?.sendOverL2cap(b, psm, header, m.sizeBytes, blob, onProgress) { ok ->
                    if (ok) {
                        l2capFails.remove(b.token)
                        finish(true)
                    } else {
                        l2capFails[b.token] = (l2capFails[b.token] ?: 0) + 1
                        addLog("Fast channel failed, trying the slower GATT path")
                        engine?.sendAttachment(b, header, wireId, blob, onProgress, finish)
                    }
                }
            } else {
                addLog("Sending ${m.sizeBytes} bytes over Bluetooth GATT (slow path)")
                engine?.sendAttachment(b, header, wireId, blob, onProgress, finish)
            }
        }
        if (lanPeer != null) {
            addLog("Sending ${m.sizeBytes} bytes over Wi-Fi")
            lan?.sendOverStream(lanPeer.host, lanPeer.port, header, m.sizeBytes, blob, onProgress) { ok ->
                if (ok) {
                    lanPeer.fails = 0
                    finish(true)
                } else {
                    lanPeer.fails++
                    if (lanPeer.fails >= 2) {
                        lanPeers.remove(lanPeer.prof.peerId)
                        rebuildUsers()
                    }
                    if (ble != null) {
                        addLog("Wi-Fi failed, trying Bluetooth")
                        viaBle(ble)
                    } else {
                        finish(false)
                    }
                }
            }
        } else if (ble != null) {
            viaBle(ble)
        } else {
            finish(false)
        }
    }

    /** Asks the other phone to delete a message we sent; our own copy is removed only after they acknowledge. */
    private fun sendDelete(m: MessageEntity, peer: Target) {
        lastSend[m.id] = SystemClock.elapsedRealtime()
        val me = ident
        val prof = profOf(peer)
        if (me == null || prof == null) {
            busy = false
            return
        }
        val frame = Crypto.seal(me, "D\n${m.id}\n${me.id}".toByteArray(Charsets.UTF_8), prof.pub)
        deliverFrame(peer, frame) { ok ->
            scope.launch {
                if (ok) {
                    withContext(Dispatchers.IO) {
                        m.filePath?.let { runCatching { File(it).delete() } }
                        appContext?.let { runCatching { outboxFile(it, m.id).delete() } }
                        dao?.deleteMessage(m.id)
                    }
                }
                addLog(if (ok) "Message deleted for everyone" else "Deletion not acknowledged yet, will retry")
                busy = false
                pump()
            }
        }
    }

    /** Only the original sender may delete their own message on this phone. */
    private fun handleDelete(frame: String, opened: Crypto.Opened): Boolean {
        val p = frame.split("\n")
        if (p.size < 3 || p[2] != opened.senderId) return false
        val d = dao ?: return false
        return try {
            runBlocking(Dispatchers.IO) {
                val m = d.message(p[1])
                if (m != null && !m.fromMe && m.peerId == opened.senderId) {
                    m.filePath?.let { runCatching { File(it).delete() } }
                    d.deleteMessage(m.id)
                    addLog("A message was deleted by its sender")
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun sendGroupText(o: GroupOutboxEntity, peer: Target) {
        lastSend["o${o.id}"] = SystemClock.elapsedRealtime()
        val me = ident
        val prof = profOf(peer)
        if (me == null || prof == null) {
            busy = false
            return
        }
        val frame = Crypto.seal(me, o.plaintext.toByteArray(Charsets.UTF_8), prof.pub)
        deliverFrame(peer, frame) { ok ->
            scope.launch {
                if (ok) {
                    withContext(Dispatchers.IO) {
                        groupDao?.deleteOutbox(o.id)
                        dao?.bumpDelivered(o.messageId)
                        dao?.markAllDelivered(o.messageId)
                    }
                }
                addLog(if (ok) "Group message delivered to ${peer.label}" else "Group message not delivered yet, will retry")
                busy = false
                pump()
            }
        }
    }

    /** Encrypts [plain] into a hidden file for [recipientId]; delivered like any attachment when they are nearby. */
    suspend fun queueHidden(recipientId: String, kind: Int, plain: ByteArray) {
        val c = appContext ?: return
        val (blob, key) = Crypto.encryptFile(plain)
        val id = java.util.UUID.randomUUID().toString()
        outboxFile(c, id).apply { parentFile?.mkdirs() }.writeBytes(blob)
        val sha = sha256Hex(blob)
        dao?.insertMessage(
            MessageEntity(
                id, recipientId, true, "", System.currentTimeMillis(), 0, true,
                kind = kind, sizeBytes = blob.size, sha256 = sha, fileKey = Base64.encodeToString(key, Base64.NO_WRAP)
            )
        )
    }

    /** Tells the sender which of their messages we have now read (two ticks). Only if read receipts are on. */
    suspend fun sendReadReceipts(peerId: String, ids: List<String>) {
        if (!prefs.readReceipts || ids.isEmpty()) return
        val gd = groupDao ?: return
        ids.chunked(6).forEach { chunk ->
            gd.addOutbox(GroupOutboxEntity(messageId = "", groupId = "", recipientId = peerId, plaintext = "R\n" + chunk.joinToString("\n")))
        }
        pump()
    }

    private fun handleReceipt(frame: String, opened: Crypto.Opened): Boolean {
        val ids = frame.split("\n").drop(1).filter { it.length in 1..64 }.take(10)
        val d = dao ?: return false
        return try {
            runBlocking(Dispatchers.IO) { d.markReadByPeer(ids, opened.senderId) } // only our messages to that person
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun handleAvatarRequest(opened: Crypto.Opened): Boolean {
        if (opened.senderId in blockedIds) return false
        val f = myAvatar ?: return true // not sharing a picture
        return try {
            runBlocking(Dispatchers.IO) { if (f.exists()) queueHidden(opened.senderId, 4, f.readBytes()) }
            pump()
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun attachmentNote(kind: Int) = if (kind == 1) "Sent you a picture" else "Sent you a voice message"

    /** Posts a local notification unless the user is already looking at that chat. */
    fun notifyIncoming(peerId: String, name: String, body: String) {
        val c = appContext ?: return
        val onScreen = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (onScreen && activeChat == peerId) return
        Notifier.notifyMessage(c, peerId, name, body, prefs)
    }

    /** After a background restart no screen has set our profile yet, so load it from storage. */
    private fun ensureProfile(c: Context) {
        if (ident != null) return
        scope.launch {
            val p = withContext(Dispatchers.IO) { ProxiDatabase.get(c).profileDao().get() }
            if (p != null && ident == null) setProfile(p.name, p.age, p.showAge, p.showPicture, p.picturePath)
        }
    }

    // ---------------- receiving (runs on Bluetooth threads) ----------------

    /** Returns true only once the data is safely stored (or is a harmless diagnostic test). */
    private fun handleFrame(frame: ByteArray): Boolean = try {
        handleFrameUnsafe(frame)
    } catch (e: Exception) {
        addLog("Error handling a frame: ${e.message}")
        false
    }

    private fun handleFrameUnsafe(frame: ByteArray): Boolean {
        if (frame.isEmpty()) return false
        return when (frame[0]) {
            'E'.code.toByte() -> {
                val me = ident ?: return false
                val opened = Crypto.open(me, frame)
                if (opened == null) {
                    addLog("Dropped a message that failed authentication")
                    return false
                }
                val plain = String(opened.plaintext, Charsets.UTF_8)
                when {
                    plain.startsWith("M\n") -> handleText(plain, opened)
                    plain.startsWith("A\n") -> handleHeader(plain, opened)
                    plain.startsWith("D\n") -> handleDelete(plain, opened)
                    plain.startsWith("G\n") -> GroupManager.receiveGroupTextBlocking(plain, opened)
                    plain.startsWith("R\n") -> handleReceipt(plain, opened)
                    plain.startsWith("P\n") -> handleAvatarRequest(opened)
                    plain.startsWith("Q\n") -> GameManager.onControl(opened.senderId, plain)
                    else -> false
                }
            }
            'C'.code.toByte() -> if (frame.size > 41) handleChunk(frame) else false
            // Plain 'M'/'A' frames from older builds are refused on purpose: they cannot be authenticated.
            'M'.code.toByte(), 'A'.code.toByte() -> {
                addLog("Refused an unencrypted message")
                false
            }
            else -> {
                addLog("BLE received: ${String(frame, Charsets.UTF_8).take(100)}")
                true
            }
        }
    }

    private suspend fun ensureContact(d: ChatDao, fromId: String, fromName: String, pub: ByteArray) {
        if (d.contact(fromId) == null) {
            d.upsertContact(
                ContactEntity(fromId, fromName, null, System.currentTimeMillis(), Base64.encodeToString(pub, Base64.NO_WRAP))
            )
        }
    }

    private fun handleText(frame: String, opened: Crypto.Opened): Boolean {
        val parts = frame.split("\n", limit = 6)
        if (parts.size < 6) return false
        val id = parts[1]
        val fromId = parts[2]
        val fromName = parts[3].take(30)
        val timestamp = parts[4].toLongOrNull() ?: System.currentTimeMillis()
        val text = parts[5]
        if (fromId != opened.senderId) return false // the sender must be who the key says
        if (fromId in blockedIds) return false
        if (id.isBlank() || id.length > 64 || text.length > MAX_FRAME_TEXT) return false
        if (fromId == myId) return true
        val d = dao ?: return false
        return try {
            val rowId = runBlocking(Dispatchers.IO) {
                ensureContact(d, fromId, fromName, opened.senderPub)
                // IGNORE on duplicate id: a retried message is never stored twice, but is still acknowledged.
                d.insertMessage(MessageEntity(id, fromId, false, text, timestamp, 2, false))
            }
            addLog("Message received from $fromName")
            if (rowId != -1L) notifyIncoming(fromId, fromName, text)
            true
        } catch (e: Exception) {
            addLog("Could not store received message: ${e.message}")
            false
        }
    }

    private fun handleHeader(frame: String, opened: Crypto.Opened): Boolean {
        val p = frame.split("\n")
        if (p.size < 10) return false
        val id = p[1]
        val fromId = p[2]
        val fromName = p[3].take(30)
        val timestamp = p[4].toLongOrNull() ?: System.currentTimeMillis()
        val kind = p[5].toIntOrNull() ?: return false
        val size = p[6].toIntOrNull() ?: return false
        val sha = p[7]
        val duration = p[8].toIntOrNull() ?: 0
        val fileKey = p[9]
        val groupId = p.getOrNull(10)?.trim() ?: ""
        if (fromId != opened.senderId) return false
        if (fromId in blockedIds) return false
        if (id.length != 36 || kind !in 1..4 || size !in 1..MAX_ATTACHMENT || sha.length != 64 || fileKey.length != 44) return false
        if (fromId == myId) return true
        val d = dao ?: return false
        return try {
            var accepted = true
            runBlocking(Dispatchers.IO) {
                ensureContact(d, fromId, fromName, opened.senderPub)
                var conversation = fromId
                var senderId: String? = null
                var senderName: String? = null
                if (groupId.isNotEmpty()) {
                    // A group picture or voice message: only from a joined member of a group we are in.
                    val gd = groupDao
                    val g = gd?.group(groupId)
                    val member = gd?.members(groupId)?.firstOrNull { it.peerId == fromId && it.joined }
                    if (g == null || g.status != GroupManager.ACTIVE || member == null) {
                        accepted = false
                        return@runBlocking
                    }
                    conversation = groupId
                    senderId = fromId
                    senderName = member.name
                }
                d.insertMessage(
                    MessageEntity(
                        id, conversation, false, "", timestamp, 1, false,
                        kind = kind, filePath = null, sizeBytes = size, progress = 0, durationMs = duration,
                        sha256 = sha, fileKey = fileKey, senderId = senderId, senderName = senderName
                    )
                )
                incomingId = id
                incomingReceived = d.message(id)?.progress ?: 0
            }
            accepted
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
                finalizeIncoming(d, c, m, part)
            }
        } catch (e: Exception) {
            addLog("Could not store received data: ${e.message}")
            false
        }
    }

    /** Verifies the encrypted blob's hash, decrypts it with the key from the (authenticated) header, and stores the file. */
    private suspend fun finalizeIncoming(d: ChatDao, c: Context, m: MessageEntity, part: File): Boolean {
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
        val key = try { Base64.decode(m.fileKey ?: "", Base64.NO_WRAP) } catch (e: Exception) { ByteArray(0) }
        val plain = if (actual == m.sha256) Crypto.decryptBlob(part.readBytes(), key) else null
        if (plain == null) {
            part.delete()
            incomingReceived = 0
            d.setProgress(m.id, 0)
            addLog("Received file failed verification, asking sender to retry")
            return false
        }
        if (m.kind == 4) {
            // A profile picture from this contact (only they can send it: the header was authenticated).
            part.delete()
            d.deleteMessage(m.id)
            val dir = File(c.filesDir, "avatars").apply { mkdirs() }
            val f = File(dir, "${m.peerId}.jpg")
            f.writeBytes(plain)
            d.setAvatar(m.peerId, f.absolutePath, sha256Hex(plain))
            return true
        }
        if (m.kind == 3) {
            // A group control message: apply it, then forget the hidden carrier row.
            part.delete()
            d.deleteMessage(m.id)
            try {
                GroupManager.handleControl(m.peerId, String(plain, Charsets.UTF_8))
            } catch (e: Exception) {
                addLog("Could not apply a group update: ${e.message}")
            }
            return true
        }
        val media = File(c.filesDir, "media").apply { mkdirs() }
        val dest = File(media, "${m.id}.${if (m.kind == 1) "jpg" else "audio"}")
        dest.writeBytes(plain)
        part.delete()
        d.completeIncoming(m.id, dest.absolutePath)
        addLog("Received, verified and decrypted ${plain.size} bytes")
        if (m.senderId != null) {
            val gname = groupDao?.group(m.peerId)?.name ?: "Group"
            notifyIncoming("g:${m.peerId}", gname, "${m.senderName ?: "Someone"}: ${attachmentNote(m.kind).removePrefix("Sent you a ")}")
        } else {
            notifyIncoming(m.peerId, d.contact(m.peerId)?.name ?: "PROXI user", attachmentNote(m.kind))
        }
        return true
    }

    /** Fast-channel receiver: encrypted header, then raw blob bytes from the resume offset, then a 1-byte verified/not answer. */
    private fun handleStream(input: InputStream, output: OutputStream) {
        val d = dao ?: return
        val c = appContext ?: return
        val me = ident ?: return
        val din = DataInputStream(input)
        val dout = DataOutputStream(output)
        direct?.touch()
        try {
            val n = din.readInt()
            if (n == 0) {
                // "Who are you?": another PROXI phone is looking for us on this network (unless we are invisible).
                val payload = engine?.profilePayload ?: ""
                dout.writeUTF(if (engine?.visible == false || payload.isEmpty()) "" else payload + "0")
                dout.flush()
                return
            }
            if (n !in 1..4096) return
            val hdr = ByteArray(n)
            din.readFully(hdr)
            val opened = Crypto.open(me, hdr)
            val plain = opened?.let { String(it.plaintext, Charsets.UTF_8) }
            if (opened != null && plain != null && plain.startsWith("T\n")) {
                GameManager.onIncomingStream(opened.senderId, plain, din, dout) // a live game connection
                return
            }
            if (opened != null && plain != null && !plain.startsWith("A\n")) {
                // A normal encrypted frame (message, receipt, invitation...) that arrived over Wi-Fi.
                val ok = handleFrame(hdr)
                dout.writeInt(if (ok) 1 else -1)
                dout.flush()
                return
            }
            if (opened == null || plain == null || !plain.startsWith("A\n") || !handleHeader(plain, opened)) {
                dout.writeInt(-1)
                dout.flush()
                return
            }
            val id = plain.split("\n")[1]
            val m = runBlocking(Dispatchers.IO) { d.message(id) }
            if (m == null) {
                dout.writeInt(-1)
                dout.flush()
                return
            }
            val incoming = File(c.filesDir, "incoming").apply { mkdirs() }
            val part = File(incoming, "$id.part")
            val complete = m.filePath != null
            val offset = if (complete) m.sizeBytes else minOf(m.progress.toLong(), part.length()).toInt()
            dout.writeInt(offset)
            dout.flush()
            if (!complete) {
                var received = offset
                try {
                    RandomAccessFile(part, "rw").use { raf ->
                        raf.seek(offset.toLong())
                        val buf = ByteArray(16384)
                        var sinceSave = 0
                        while (received < m.sizeBytes) {
                            val r = din.read(buf, 0, minOf(buf.size, m.sizeBytes - received))
                            if (r < 0) throw EOFException()
                            raf.write(buf, 0, r)
                            received += r
                            sinceSave += r
                            incomingReceived = received
                            if (sinceSave >= 32_768) {
                                sinceSave = 0
                                val snapshot = received
                                runBlocking(Dispatchers.IO) { d.setProgress(id, snapshot) }
                            }
                        }
                    }
                } finally {
                    val snapshot = received
                    runBlocking(Dispatchers.IO) { d.setProgress(id, snapshot) }
                }
            }
            val ok = complete || runBlocking(Dispatchers.IO) { finalizeIncoming(d, c, m, part) }
            dout.writeByte(if (ok) 1 else 0)
            dout.flush()
        } catch (e: Exception) {
            addLog("Fast channel interrupted: ${e.message}")
        }
    }
}
