package app.proxi.wireless

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareSession
import android.os.Handler
import android.os.Looper

/**
 * Wi-Fi Aware: publish + subscribe to the "proxi" service and exchange short discovery-channel
 * messages. (The full Aware data path for larger transfers comes in Milestone 3.)
 */
@SuppressLint("MissingPermission")
class AwareEngine(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onMessage: (String) -> Unit
) {
    private val manager = context.getSystemService(WifiAwareManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var session: WifiAwareSession? = null
    private var publishSession: PublishDiscoverySession? = null
    private var subscribeSession: SubscribeDiscoverySession? = null
    private val contacted = HashSet<Int>()

    @Volatile var profileName: String = ""
    var isRunning = false
        private set

    fun start(): Boolean {
        if (isRunning) return true
        val mgr = manager
        if (mgr == null || !mgr.isAvailable) {
            log("Wi-Fi Aware: not supported, or not available right now (is Wi-Fi on?)")
            return false
        }
        isRunning = true
        mgr.attach(object : AttachCallback() {
            override fun onAttached(s: WifiAwareSession) {
                session = s
                log("Wi-Fi Aware: attached")
                publish(s)
                subscribe(s)
            }

            override fun onAttachFailed() = log("Wi-Fi Aware: attach failed")
        }, handler)
        return true
    }

    private fun publish(s: WifiAwareSession) {
        val config = PublishConfig.Builder()
            .setServiceName("proxi")
            .setServiceSpecificInfo(profileName.take(32).toByteArray(Charsets.UTF_8))
            .build()
        s.publish(config, object : DiscoverySessionCallback() {
            override fun onPublishStarted(session: PublishDiscoverySession) {
                publishSession = session
                log("Wi-Fi Aware: publishing")
            }

            override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                val text = String(message, Charsets.UTF_8)
                onMessage("Aware: $text")
                if (!text.startsWith("ACK")) {
                    publishSession?.sendMessage(peerHandle, 2, "ACK from $profileName".toByteArray(Charsets.UTF_8))
                }
            }
        }, handler)
    }

    private fun subscribe(s: WifiAwareSession) {
        val config = SubscribeConfig.Builder().setServiceName("proxi").build()
        s.subscribe(config, object : DiscoverySessionCallback() {
            override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
                subscribeSession = session
                log("Wi-Fi Aware: subscribed")
            }

            override fun onServiceDiscovered(
                peerHandle: PeerHandle, serviceSpecificInfo: ByteArray?, matchFilter: MutableList<ByteArray>?
            ) {
                val name = serviceSpecificInfo?.toString(Charsets.UTF_8) ?: "?"
                if (contacted.add(peerHandle.hashCode())) {
                    log("Wi-Fi Aware: found peer \"$name\"")
                    subscribeSession?.sendMessage(
                        peerHandle, 1, "PROXI Aware test from $profileName".toByteArray(Charsets.UTF_8)
                    )
                }
            }

            override fun onMessageSendSucceeded(messageId: Int) = log("Wi-Fi Aware: message $messageId delivered")
            override fun onMessageSendFailed(messageId: Int) = log("Wi-Fi Aware: message $messageId failed")

            override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                onMessage("Aware reply: ${String(message, Charsets.UTF_8)}")
            }
        }, handler)
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        runCatching { publishSession?.close() }
        runCatching { subscribeSession?.close() }
        runCatching { session?.close() }
        publishSession = null
        subscribeSession = null
        session = null
        contacted.clear()
        log("Wi-Fi Aware: stopped")
    }
}
