package app.proxi.wireless

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap

/**
 * Wi-Fi Direct (Wi-Fi P2P): finds other PROXI phones and forms a direct Wi-Fi link with no router, hotspot or
 * shared network. Discovery uses Wi-Fi P2P service discovery (DNS-SD) with a small announcement (ID and name).
 * Android shows an "invitation" on the other phone the first time two phones connect; that cannot be skipped.
 * Once the group exists the phones have IP addresses on it, and PROXI's normal transport (encrypted frames over
 * TCP, found by [LanEngine]'s network check) runs over that link. The group is closed after a few idle minutes.
 */
@SuppressLint("MissingPermission")
class DirectEngine(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onChanged: () -> Unit
) {
    class Peer(val address: String, val deviceName: String, val peerId: String, val name: String, @Volatile var seen: Long)

    val peers = ConcurrentHashMap<String, Peer>() // by Wi-Fi Direct device address
    @Volatile var connected = false
        private set
    @Volatile var isRunning = false
        private set

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var service: WifiP2pDnsSdServiceInfo? = null
    private val handler = Handler(Looper.getMainLooper())
    private var myId = ""
    private var myName = ""
    private var visible = true
    @Volatile private var connecting = false
    @Volatile private var lastUsed = 0L

    val supported: Boolean get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    private fun action(what: String) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() {}
        override fun onFailure(reason: Int) = log("Wi-Fi Direct: $what failed (${reasonText(reason)})")
    }

    private fun reasonText(code: Int) = when (code) {
        WifiP2pManager.P2P_UNSUPPORTED -> "not supported"
        WifiP2pManager.BUSY -> "busy"
        WifiP2pManager.ERROR -> "internal error; is Wi-Fi switched on?"
        else -> "code $code"
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val mgr = manager
            val ch = channel
            if (mgr != null && ch != null) {
                val now = SystemClock.elapsedRealtime()
                peers.values.removeAll { now - it.seen > 120_000 }
                if (connected && now - lastUsed > 4 * 60_000) {
                    log("Wi-Fi Direct: closing the idle link")
                    disconnect()
                }
                if (!connected) {
                    runCatching { mgr.discoverPeers(ch, action("peer search")) }
                    runCatching { mgr.discoverServices(ch, action("service search")) }
                }
            }
            handler.postDelayed(this, 25_000)
        }
    }

    fun start(): Boolean {
        if (isRunning) return true
        val mgr = manager
        if (mgr == null || !supported) {
            log("Wi-Fi Direct: not supported on this phone")
            return false
        }
        val ch = mgr.initialize(context, Looper.getMainLooper(), null)
        if (ch == null) {
            log("Wi-Fi Direct: could not start")
            return false
        }
        channel = ch
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val on = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        log("Wi-Fi Direct: ${if (on) "available" else "switched off"}")
                    }
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> mgr.requestConnectionInfo(ch) { info -> handleConnection(info) }
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        isRunning = true
        setupDiscovery(mgr, ch)
        if (myId.isNotEmpty()) announce()
        handler.post(loop)
        log("Wi-Fi Direct: started")
        return true
    }

    private fun setupDiscovery(mgr: WifiP2pManager, ch: WifiP2pManager.Channel) {
        mgr.setDnsSdResponseListeners(
            ch,
            { _, _, _ -> },
            { _, record, device ->
                val id = record["i"]
                if (id != null && id != myId) {
                    val isNew = !peers.containsKey(device.deviceAddress)
                    peers[device.deviceAddress] = Peer(device.deviceAddress, device.deviceName ?: "", id, record["n"] ?: "PROXI user", SystemClock.elapsedRealtime())
                    if (isNew) {
                        log("Wi-Fi Direct: found ${record["n"] ?: "a PROXI phone"}")
                        onChanged()
                    }
                }
            }
        )
        mgr.clearServiceRequests(ch, null)
        mgr.addServiceRequest(ch, WifiP2pDnsSdServiceRequest.newInstance(), action("service request"))
    }

    /** What other phones see about us during Wi-Fi Direct discovery: our ID and name only. */
    fun publish(id: String, name: String) {
        myId = id
        myName = name
        if (isRunning) announce()
    }

    private fun announce() {
        val mgr = manager ?: return
        val ch = channel ?: return
        service?.let { mgr.removeLocalService(ch, it, null) }
        service = null
        if (!visible || myId.isEmpty()) return
        val info = WifiP2pDnsSdServiceInfo.newInstance("proxi", "_proxi._tcp", mapOf("i" to myId, "n" to myName.take(24)))
        service = info
        mgr.addLocalService(ch, info, action("announcement"))
    }

    /** Invisible mode: stop announcing ourselves. */
    fun applyVisibility(value: Boolean) {
        if (visible == value) return
        visible = value
        if (isRunning) announce()
    }

    fun peerFor(peerId: String): Peer? = peers.values.firstOrNull { it.peerId == peerId }

    fun touch() { lastUsed = SystemClock.elapsedRealtime() }

    /** Asks the other phone to form a Wi-Fi Direct link. Android shows them an invitation to accept. */
    fun connect(peer: Peer, preferGroupOwner: Boolean) {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (connected || connecting) return
        connecting = true
        handler.postDelayed({ connecting = false }, 45_000)
        val config = WifiP2pConfig().apply {
            deviceAddress = peer.address
            wps.setup = WpsInfo.PBC
            groupOwnerIntent = if (preferGroupOwner) 15 else 0
        }
        mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { log("Wi-Fi Direct: invitation sent, waiting for the other phone to accept") }
            override fun onFailure(reason: Int) {
                connecting = false
                log("Wi-Fi Direct: could not connect (${reasonText(reason)})")
            }
        })
    }

    fun disconnect() {
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.removeGroup(ch, action("closing the link"))
        connected = false
        onChanged()
    }

    /** Look again for phones nearby. */
    fun refresh() {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (!isRunning || connected) return
        peers.clear()
        runCatching { mgr.discoverPeers(ch, action("peer search")) }
        runCatching { mgr.discoverServices(ch, action("service search")) }
        onChanged()
    }

    private fun handleConnection(info: WifiP2pInfo) {
        val was = connected
        connected = info.groupFormed
        if (connected) {
            connecting = false
            lastUsed = SystemClock.elapsedRealtime()
        }
        if (connected != was) {
            log(if (connected) "Wi-Fi Direct: linked (${if (info.isGroupOwner) "group owner" else "client"})" else "Wi-Fi Direct: link closed")
            onChanged()
        }
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        handler.removeCallbacks(loop)
        val mgr = manager
        val ch = channel
        if (mgr != null && ch != null) {
            runCatching { service?.let { mgr.removeLocalService(ch, it, null) } }
            runCatching { mgr.clearServiceRequests(ch, null) }
            runCatching { mgr.stopPeerDiscovery(ch, null) }
            runCatching { mgr.removeGroup(ch, null) }
        }
        service = null
        runCatching { receiver?.let { context.unregisterReceiver(it) } }
        receiver = null
        runCatching { channel?.close() }
        channel = null
        peers.clear()
        connected = false
        connecting = false
        log("Wi-Fi Direct: stopped")
    }
}
