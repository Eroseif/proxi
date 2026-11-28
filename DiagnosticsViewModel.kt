package app.proxi.wireless

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow

class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    val log = NearbyManager.log
    val blePeers = NearbyManager.blePeers
    val bleOn = NearbyManager.running
    val p2pPeers = MutableStateFlow<List<P2pPeer>>(emptyList())
    val p2pOn = MutableStateFlow(false)
    val awareOn = MutableStateFlow(false)
    val caps = MutableStateFlow(CapabilityChecker.check(app))

    private var profileName = ""

    fun addLog(message: String) = NearbyManager.addLog(message)

    private val p2p = WifiDirectEngine(app, ::addLog, { p2pPeers.value = it }, { addLog("Wi-Fi Direct received: $it") })
    private val aware = AwareEngine(app, ::addLog) { addLog(it) }

    init {
        addLog("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        refreshCaps()
    }

    fun refreshCaps() {
        val c = CapabilityChecker.check(getApplication())
        caps.value = c
        addLog("Capabilities: ${c.summary()}")
    }

    fun setProfileName(name: String) {
        profileName = name
        p2p.profileName = name
        aware.profileName = name
    }

    fun toggleBle() {
        if (bleOn.value) NearbyManager.stop() else NearbyManager.start()
    }

    fun bleSend(peer: BlePeer) = NearbyManager.sendTest(peer, "PROXI BLE test from $profileName")

    fun toggleP2p() {
        if (p2pOn.value) {
            p2p.stop()
            p2pOn.value = false
            p2pPeers.value = emptyList()
        } else {
            p2pOn.value = p2p.start()
        }
    }

    fun p2pConnect(peer: P2pPeer) = p2p.connect(peer.address)

    fun toggleAware() {
        if (awareOn.value) {
            aware.stop()
            awareOn.value = false
        } else {
            awareOn.value = aware.start()
        }
    }

    override fun onCleared() {
        p2p.stop()
        aware.stop()
    }
}
