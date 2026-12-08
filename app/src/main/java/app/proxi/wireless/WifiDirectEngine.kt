package app.proxi.wireless

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import androidx.core.content.ContextCompat
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

data class P2pPeer(val name: String, val address: String, val status: String)

/**
 * Wi-Fi Direct: peer discovery, connection and a TCP socket round-trip.
 * The group owner listens on [PORT]; the other side connects and exchanges one line each way.
 */
@SuppressLint("MissingPermission")
class WifiDirectEngine(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onPeers: (List<P2pPeer>) -> Unit,
    private val onMessage: (String) -> Unit
) {
    companion object {
        const val PORT = 8988
    }

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var devices: List<WifiP2pDevice> = emptyList()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSent = false

    @Volatile var profileName: String = ""
    var isRunning = false
        private set

    private fun reason(code: Int) = when (code) {
        WifiP2pManager.P2P_UNSUPPORTED -> "unsupported"
        WifiP2pManager.BUSY -> "busy"
        WifiP2pManager.ERROR -> "internal error"
        else -> "code $code"
    }

    private fun listener(what: String) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = log("Wi-Fi Direct: $what OK")
        override fun onFailure(reasonCode: Int) = log("Wi-Fi Direct: $what failed (${reason(reasonCode)})")
    }

    private fun statusText(s: Int) = when (s) {
        WifiP2pDevice.CONNECTED -> "connected"
        WifiP2pDevice.INVITED -> "invited"
        WifiP2pDevice.FAILED -> "failed"
        WifiP2pDevice.AVAILABLE -> "available"
        else -> "unavailable"
    }

    fun start(): Boolean {
        if (isRunning) return true
        val mgr = manager ?: run { log("Wi-Fi Direct: not supported on this phone"); return false }
        if (android.os.Build.VERSION.SDK_INT < 33 &&
            context.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled == false
        ) log("Wi-Fi Direct: WARNING Location is switched OFF - peer discovery needs it on this Android version")
        val ch = mgr.initialize(context, Looper.getMainLooper(), null)
            ?: run { log("Wi-Fi Direct: could not initialise"); return false }
        channel = ch
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val on = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        log("Wi-Fi Direct: ${if (on) "enabled" else "disabled"}")
                    }
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                        mgr.requestPeers(ch) { list ->
                            devices = list.deviceList.toList()
                            onPeers(devices.map { P2pPeer(it.deviceName, it.deviceAddress, statusText(it.status)) })
                        }
                    }
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        mgr.requestConnectionInfo(ch) { info -> handleConnection(info) }
                    }
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        isRunning = true
        mgr.discoverPeers(ch, listener("peer discovery"))
        return true
    }

    fun connect(address: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        val config = WifiP2pConfig().apply {
            deviceAddress = address
            wps.setup = WpsInfo.PBC
        }
        clientSent = false
        log("Wi-Fi Direct: connecting to $address (the other phone may show an invitation to accept)")
        mgr.connect(ch, config, listener("connect request"))
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        val mgr = manager
        val ch = channel
        if (mgr != null && ch != null) {
            runCatching { mgr.stopPeerDiscovery(ch, null) }
            runCatching { mgr.removeGroup(ch, null) }
        }
        runCatching { receiver?.let { context.unregisterReceiver(it) } }
        receiver = null
        stopServer()
        runCatching { channel?.close() }
        channel = null
        devices = emptyList()
        log("Wi-Fi Direct: stopped")
    }

    private fun handleConnection(info: WifiP2pInfo) {
        if (!info.groupFormed) {
            stopServer()
            clientSent = false
            return
        }
        val owner = info.groupOwnerAddress?.hostAddress ?: return
        if (info.isGroupOwner) {
            log("Wi-Fi Direct: connected, I am group owner")
            startServer()
        } else if (!clientSent) {
            clientSent = true
            log("Wi-Fi Direct: connected, group owner at $owner")
            sendToOwner(owner)
        }
    }

    private fun startServer() {
        if (serverSocket != null) return
        safeThread {
            try {
                val ss = ServerSocket(PORT)
                serverSocket = ss
                log("Wi-Fi Direct: listening on port $PORT")
                while (!ss.isClosed) {
                    ss.accept().use { s ->
                        s.soTimeout = 10_000
                        val line = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8)).readLine()
                        if (line != null) onMessage(line)
                        s.getOutputStream().write("ACK from owner ($profileName)\n".toByteArray(Charsets.UTF_8))
                        s.getOutputStream().flush()
                    }
                }
            } catch (e: Exception) {
                if (serverSocket?.isClosed != true) log("Wi-Fi Direct: server error ${e.message}")
            }
        }.start()
    }

    private fun stopServer() {
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun sendToOwner(host: String) {
        safeThread {
            repeat(8) { attempt ->
                try {
                    Socket().use { s ->
                        s.connect(InetSocketAddress(host, PORT), 5_000)
                        s.soTimeout = 5_000
                        s.getOutputStream().write("PROXI Wi-Fi Direct test from $profileName\n".toByteArray(Charsets.UTF_8))
                        s.getOutputStream().flush()
                        val ack = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8)).readLine()
                        log("Wi-Fi Direct: round trip OK, reply \"$ack\"")
                    }
                    return@safeThread
                } catch (e: Exception) {
                    log("Wi-Fi Direct: send attempt ${attempt + 1} failed (${e.message})")
                    Thread.sleep(1_000)
                }
            }
        }.start()
    }
}
