package app.proxi.wireless

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import app.proxi.crypto.Crypto
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Wi-Fi transport. Phones on the same Wi-Fi network (a router, a café, or one phone's hotspot) find each other
 * with mDNS (Android's NsdManager) and talk over plain TCP. It uses the same encrypted frames and the same
 * stream protocol as the Bluetooth fast channel, only much faster, and it works with Bluetooth switched off.
 * Nothing leaves the local network and no internet is needed.
 */
class LanEngine(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onChanged: () -> Unit
) {
    class Found(
        val serviceName: String, val peerId: String, val name: String, val age: Int?,
        val pub: ByteArray, val avatarHash: String, val pubB64: String, val host: InetAddress, val port: Int
    )

    companion object {
        const val SERVICE_TYPE = "_proxi._tcp."
    }

    val found = ConcurrentHashMap<String, Found>()
    @Volatile var streamHandler: ((InputStream, OutputStream) -> Unit)? = null
    @Volatile var myId: String = ""
    var isRunning = false
        private set

    private val nsd = context.getSystemService(NsdManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var visible = true
    private var advert: Map<String, String>? = null

    fun start(): Boolean {
        if (isRunning) return true
        val manager = nsd ?: run { log("Wi-Fi: network discovery is not available on this phone"); return false }
        return try {
            isRunning = true // the accept loop below checks this flag
            server = ServerSocket(0).also { acceptLoop(it) }
            lock = context.applicationContext.getSystemService(WifiManager::class.java)
                ?.createMulticastLock("proxi-mdns")?.apply { setReferenceCounted(false); acquire() }
            startDiscovery(manager)
            register(manager)
            log("Wi-Fi: listening on port ${server?.localPort}")
            true
        } catch (e: Exception) {
            isRunning = false
            log("Wi-Fi: could not start (${e.message})")
            false
        }
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        val manager = nsd
        if (manager != null) {
            registration?.let { runCatching { manager.unregisterService(it) } }
            discovery?.let { runCatching { manager.stopServiceDiscovery(it) } }
        }
        registration = null
        discovery = null
        runCatching { server?.close() }
        server = null
        runCatching { lock?.release() }
        lock = null
        synchronized(this) { queue.clear(); resolving = false }
        found.clear()
        log("Wi-Fi: stopped")
    }

    /** Called when a Wi-Fi network appears: restart discovery and announcements on it. */
    fun refresh() {
        if (!isRunning) return
        val manager = nsd ?: return
        discovery?.let { runCatching { manager.stopServiceDiscovery(it) } }
        discovery = null
        registration?.let { runCatching { manager.unregisterService(it) } }
        registration = null
        synchronized(this) { queue.clear(); resolving = false }
        found.clear()
        handler.postDelayed({
            if (isRunning) {
                startDiscovery(manager)
                register(manager)
            }
        }, 800)
    }

    /** What we tell other phones on the network about us (same information as the Bluetooth profile). */
    fun publish(id: String, name: String, age: Int?, pubB64: String, avatarHash: String) {
        myId = id
        val map = HashMap<String, String>()
        map["i"] = id
        map["n"] = name.take(30)
        if (age != null) map["a"] = age.toString()
        map["k"] = pubB64
        if (avatarHash.isNotEmpty()) map["h"] = avatarHash
        advert = map
        val manager = nsd ?: return
        if (isRunning && visible) {
            registration?.let { runCatching { manager.unregisterService(it) } }
            registration = null
            register(manager)
        }
    }

    /** Invisible mode: stop announcing ourselves but keep looking. */
    fun applyVisibility(value: Boolean) {
        if (visible == value) return
        visible = value
        val manager = nsd ?: return
        if (!isRunning) return
        if (value) {
            register(manager)
        } else {
            registration?.let { runCatching { manager.unregisterService(it) } }
            registration = null
        }
    }

    private fun register(manager: NsdManager) {
        val a = advert ?: return
        if (!visible || registration != null) return
        val port = server?.localPort ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "proxi-" + (a["i"] ?: "").take(8)
            serviceType = SERVICE_TYPE
            this.port = port
            a.forEach { (k, v) -> setAttribute(k, v) }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(si: NsdServiceInfo) { log("Wi-Fi: visible to others on this network") }
            override fun onRegistrationFailed(si: NsdServiceInfo, code: Int) { registration = null; log("Wi-Fi: could not announce us (code $code)") }
            override fun onServiceUnregistered(si: NsdServiceInfo) {}
            override fun onUnregistrationFailed(si: NsdServiceInfo, code: Int) {}
        }
        registration = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { registration = null; log("Wi-Fi: announce failed (${it.message})") }
    }

    private fun startDiscovery(manager: NsdManager) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) { log("Wi-Fi: looking for people on this network") }
            override fun onServiceFound(si: NsdServiceInfo) { enqueue(si) }
            override fun onServiceLost(si: NsdServiceInfo) {
                if (found.remove(si.serviceName) != null) onChanged()
            }
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { log("Wi-Fi: discovery failed (code $code); is Wi-Fi on?") }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        discovery = listener
        runCatching { manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { discovery = null; log("Wi-Fi: discovery failed (${it.message})") }
    }

    // Android resolves one service at a time, so found services wait in a queue.
    private fun enqueue(si: NsdServiceInfo) {
        synchronized(this) { queue.add(si) }
        resolveNext()
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val manager = nsd ?: return
        val next = synchronized(this) {
            if (resolving) return
            val n = queue.poll() ?: return
            resolving = true
            n
        }
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(si: NsdServiceInfo, code: Int) { finishResolve() }
            override fun onServiceResolved(si: NsdServiceInfo) {
                try { accept(si) } catch (e: Exception) { log("Wi-Fi: ignored a service (${e.message})") }
                finishResolve()
            }
        }
        runCatching { manager.resolveService(next, listener) }.onFailure { finishResolve() }
    }

    private fun finishResolve() {
        synchronized(this) { resolving = false }
        resolveNext()
    }

    @Suppress("DEPRECATION")
    private fun accept(si: NsdServiceInfo) {
        val attrs = si.attributes
        val id = attrs["i"]?.toString(Charsets.UTF_8) ?: return
        if (id == myId) return
        val pubB64 = attrs["k"]?.toString(Charsets.UTF_8) ?: return
        val pub = Base64.decode(pubB64, Base64.NO_WRAP)
        // The ID must be the hash of the public key, otherwise someone is claiming an ID that is not theirs.
        if (pub.size != 65 || Crypto.idOf(pub) != id) return
        val host = si.host ?: return
        found[si.serviceName] = Found(
            si.serviceName, id, (attrs["n"]?.toString(Charsets.UTF_8) ?: "PROXI user").take(30),
            attrs["a"]?.toString(Charsets.UTF_8)?.toIntOrNull(), pub, attrs["h"]?.toString(Charsets.UTF_8) ?: "",
            pubB64, host, si.port
        )
        onChanged()
    }

    // ---------- receiving ----------
    private fun acceptLoop(ss: ServerSocket) {
        Thread {
            try {
                while (isRunning) {
                    val s = ss.accept()
                    Thread {
                        try {
                            s.soTimeout = 20_000
                            s.tcpNoDelay = true
                            streamHandler?.invoke(s.getInputStream(), s.getOutputStream())
                        } catch (e: Exception) {
                            // connection ended
                        } finally {
                            runCatching { s.close() }
                        }
                    }.start()
                }
            } catch (e: IOException) {
                // server closed on stop()
            }
        }.start()
    }

    // ---------- sending ----------
    private fun open(host: InetAddress, port: Int): Socket =
        Socket().apply {
            tcpNoDelay = true
            connect(InetSocketAddress(host, port), 4_000)
            soTimeout = 15_000
        }

    /** One encrypted frame; [done] gets true only when the other phone confirmed it stored it. */
    fun sendFrame(host: InetAddress, port: Int, frame: ByteArray, done: (Boolean) -> Unit) {
        Thread {
            var ok = false
            try {
                open(host, port).use { s ->
                    val out = DataOutputStream(s.getOutputStream())
                    out.writeInt(frame.size)
                    out.write(frame)
                    out.flush()
                    ok = DataInputStream(s.getInputStream()).readInt() == 1
                }
            } catch (e: Exception) {
                log("Wi-Fi: send failed (${e.message})")
            }
            handler.post { done(ok) }
        }.start()
    }

    /** Header, resume offset, raw bytes, 1-byte verified answer: the same protocol as the Bluetooth fast channel. */
    fun sendOverStream(
        host: InetAddress, port: Int, header: ByteArray, size: Int, file: File,
        onProgress: (Int) -> Unit, done: (Boolean) -> Unit
    ) {
        Thread {
            var ok = false
            try {
                open(host, port).use { s ->
                    val out = DataOutputStream(s.getOutputStream())
                    val input = DataInputStream(s.getInputStream())
                    out.writeInt(header.size)
                    out.write(header)
                    out.flush()
                    val offset = input.readInt()
                    if (offset < 0 || offset > size) throw IOException("receiver refused")
                    FileInputStream(file).use { f ->
                        f.channel.position(offset.toLong())
                        val buf = ByteArray(32768)
                        var sent = offset
                        var reported = offset
                        while (true) {
                            val r = f.read(buf)
                            if (r < 0) break
                            out.write(buf, 0, r)
                            sent += r
                            if (sent - reported >= 65_536) {
                                reported = sent
                                val p = sent
                                handler.post { onProgress(p) }
                            }
                        }
                    }
                    out.flush()
                    ok = input.readByte().toInt() == 1
                }
            } catch (e: Exception) {
                log("Wi-Fi: transfer error: ${e.message}")
            }
            handler.post { done(ok) }
        }.start()
    }

    /** Live game connection over Wi-Fi (same handshake as the Bluetooth one). */
    fun connectGameStream(
        host: InetAddress, port: Int, header: ByteArray, onFail: (String) -> Unit,
        onConnected: (DataInputStream, DataOutputStream, () -> Unit) -> Unit
    ) {
        Thread {
            var socket: Socket? = null
            var connected = false
            try {
                val s = open(host, port)
                socket = s
                val out = DataOutputStream(s.getOutputStream())
                val input = DataInputStream(s.getInputStream())
                out.writeInt(header.size)
                out.write(header)
                out.flush()
                if (input.readInt() != 1) throw IOException("the other phone refused")
                connected = true
                onConnected(input, out) { runCatching { s.close() } }
            } catch (e: Exception) {
                if (!connected) onFail(e.message ?: "connection failed")
            } finally {
                runCatching { socket?.close() }
            }
        }.start()
    }
}
