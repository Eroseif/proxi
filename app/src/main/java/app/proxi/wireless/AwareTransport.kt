package app.proxi.wireless

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySession
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareNetworkInfo
import android.net.wifi.aware.WifiAwareNetworkSpecifier
import android.net.wifi.aware.WifiAwareSession
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.net.InetAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Wi-Fi Aware (NAN), an optional extra for phones that support it (many do not): phones find each other without any
 * router and without an invitation prompt, then open a data path (a private IPv6 link) between them. PROXI's normal
 * encrypted TCP transport then runs over that link, exactly as over any other Wi-Fi link.
 * Roles: the phone with something to send (the initiator, who subscribed) tells the other phone's publish session
 * to join a data path with a random passphrase; both request the network; the initiator connects to the responder.
 */
@SuppressLint("MissingPermission")
class AwareTransport(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onChanged: () -> Unit,
    /** A data path is up: the other phone's address and port, and the network it lives on. */
    private val onLink: (peerId: String, host: InetAddress, port: Int, network: Network) -> Unit
) {
    class Peer(val handle: PeerHandle, val peerId: String, val name: String, @Volatile var seen: Long)

    val peers = ConcurrentHashMap<String, Peer>() // by PROXI ID
    @Volatile var isRunning = false
        private set
    /** TCP port of our own PROXI server, offered to the other phone when it connects to us. */
    @Volatile var localPort = 0

    private val manager = context.getSystemService(WifiAwareManager::class.java)
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var session: WifiAwareSession? = null
    private var publishSession: PublishDiscoverySession? = null
    private var subscribeSession: SubscribeDiscoverySession? = null
    private var receiver: BroadcastReceiver? = null
    private val callbacks = ConcurrentHashMap<String, ConnectivityManager.NetworkCallback>()
    private var myId = ""
    private var myName = ""
    private var visible = true
    private var messageId = 1
    @Volatile private var lastUsed = 0L
    private val random = SecureRandom()

    val supported: Boolean get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)

    private val loop = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val now = SystemClock.elapsedRealtime()
            peers.values.removeAll { now - it.seen > 300_000 }
            if (callbacks.isNotEmpty() && now - lastUsed > 4 * 60_000) {
                log("Wi-Fi Aware: closing the idle link")
                closeLinks()
            }
            handler.postDelayed(this, 30_000)
        }
    }

    fun start(): Boolean {
        if (isRunning) return true
        val mgr = manager
        if (mgr == null || !supported) {
            log("Wi-Fi Aware: not supported on this phone (that is normal; other methods are used)")
            return false
        }
        isRunning = true
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (mgr.isAvailable && session == null) attach(mgr) else if (!mgr.isAvailable) detach()
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(WifiAwareManager.ACTION_WIFI_AWARE_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (mgr.isAvailable) attach(mgr) else log("Wi-Fi Aware: not available right now (is Wi-Fi on?)")
        handler.post(loop)
        return true
    }

    private fun attach(mgr: WifiAwareManager) {
        mgr.attach(object : AttachCallback() {
            override fun onAttached(s: WifiAwareSession) {
                session = s
                log("Wi-Fi Aware: ready")
                startPublish(s)
                startSubscribe(s)
            }

            override fun onAttachFailed() = log("Wi-Fi Aware: could not attach")
        }, handler)
    }

    private fun detach() {
        runCatching { publishSession?.close() }
        runCatching { subscribeSession?.close() }
        runCatching { session?.close() }
        publishSession = null
        subscribeSession = null
        session = null
    }

    private fun info(): ByteArray = (myId + "\n" + myName.take(24)).toByteArray(Charsets.UTF_8)

    fun publish(id: String, name: String) {
        myId = id
        myName = name
        val s = session ?: return
        runCatching { publishSession?.close() }
        publishSession = null
        if (visible) startPublish(s)
    }

    fun applyVisibility(value: Boolean) {
        if (visible == value) return
        visible = value
        val s = session ?: return
        if (value) {
            startPublish(s)
        } else {
            runCatching { publishSession?.close() }
            publishSession = null
        }
    }

    private fun startPublish(s: WifiAwareSession) {
        if (!visible || myId.isEmpty()) return
        val config = PublishConfig.Builder().setServiceName("proxi").setServiceSpecificInfo(info()).build()
        s.publish(config, object : DiscoverySessionCallback() {
            override fun onPublishStarted(p: PublishDiscoverySession) { publishSession = p }

            // The other phone wants a data path: "C\n<passphrase>"
            override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                val parts = String(message, Charsets.UTF_8).split("\n")
                val ps = publishSession
                if (parts.size >= 2 && parts[0] == "C" && ps != null && parts[1].length in 8..63) {
                    respond(ps, peerHandle, parts[1])
                }
            }
        }, handler)
    }

    private fun startSubscribe(s: WifiAwareSession) {
        val config = SubscribeConfig.Builder().setServiceName("proxi").build()
        s.subscribe(config, object : DiscoverySessionCallback() {
            override fun onSubscribeStarted(sub: SubscribeDiscoverySession) { subscribeSession = sub }

            override fun onServiceDiscovered(peerHandle: PeerHandle, serviceSpecificInfo: ByteArray?, matchFilter: MutableList<ByteArray>?) {
                val parts = serviceSpecificInfo?.toString(Charsets.UTF_8)?.split("\n") ?: return
                if (parts.size < 2 || parts[0].isEmpty() || parts[0] == myId) return
                val isNew = !peers.containsKey(parts[0])
                peers[parts[0]] = Peer(peerHandle, parts[0], parts[1].ifEmpty { "PROXI user" }, SystemClock.elapsedRealtime())
                if (isNew) {
                    log("Wi-Fi Aware: found ${parts[1]}")
                    onChanged()
                }
            }
        }, handler)
    }

    fun peerFor(peerId: String): Peer? = peers[peerId]

    fun touch() { lastUsed = SystemClock.elapsedRealtime() }

    private fun passphrase(): String {
        val chars = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..16).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    /** Responder side: join the data path the other phone asked for. */
    private fun respond(ps: PublishDiscoverySession, peerHandle: PeerHandle, pass: String) {
        val cmgr = cm ?: return
        try {
            val spec = WifiAwareNetworkSpecifier.Builder(ps as DiscoverySession, peerHandle)
                .setPskPassphrase(pass)
                .setPort(localPort)
                .build()
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                .setNetworkSpecifier(spec)
                .build()
            val key = "in-" + peerHandle.hashCode()
            callbacks[key]?.let { runCatching { cmgr.unregisterNetworkCallback(it) } }
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { log("Wi-Fi Aware: link opened by the other phone") }
            }
            callbacks[key] = cb
            lastUsed = SystemClock.elapsedRealtime()
            cmgr.requestNetwork(request, cb)
        } catch (e: Exception) {
            log("Wi-Fi Aware: could not accept a link (${e.message})")
        }
    }

    /** Initiator side: ask [peerId] for a data path and connect to it. No prompt appears on either phone. */
    fun connect(peerId: String) {
        val p = peers[peerId] ?: return
        val sub = subscribeSession ?: return
        val cmgr = cm ?: return
        if (callbacks.containsKey("out-$peerId")) return
        val pass = passphrase()
        try {
            sub.sendMessage(p.handle, messageId++, ("C\n$pass").toByteArray(Charsets.UTF_8))
            val spec = WifiAwareNetworkSpecifier.Builder(sub as DiscoverySession, p.handle).setPskPassphrase(pass).build()
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                .setNetworkSpecifier(spec)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val ni = caps.transportInfo as? WifiAwareNetworkInfo ?: return
                    val addr = ni.peerIpv6Addr ?: return
                    if (ni.port > 0) {
                        log("Wi-Fi Aware: link to ${p.name} is up")
                        onLink(peerId, addr, ni.port, network)
                    }
                }

                override fun onUnavailable() {
                    callbacks.remove("out-$peerId")
                    log("Wi-Fi Aware: could not open a link to ${p.name}")
                }

                override fun onLost(network: Network) { callbacks.remove("out-$peerId") }
            }
            callbacks["out-$peerId"] = cb
            lastUsed = SystemClock.elapsedRealtime()
            log("Wi-Fi Aware: opening a link to ${p.name}")
            cmgr.requestNetwork(request, cb, 30_000)
        } catch (e: Exception) {
            log("Wi-Fi Aware: could not open a link (${e.message})")
        }
    }

    private fun closeLinks() {
        val cmgr = cm ?: return
        callbacks.values.forEach { runCatching { cmgr.unregisterNetworkCallback(it) } }
        callbacks.clear()
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        handler.removeCallbacks(loop)
        closeLinks()
        detach()
        runCatching { receiver?.let { context.unregisterReceiver(it) } }
        receiver = null
        peers.clear()
        log("Wi-Fi Aware: stopped")
    }
}
