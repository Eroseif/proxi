package app.proxi.wireless

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    val log = MutableStateFlow<List<String>>(emptyList())
    val blePeers = MutableStateFlow<List<BlePeer>>(emptyList())
    val p2pPeers = MutableStateFlow<List<P2pPeer>>(emptyList())
    val bleOn = MutableStateFlow(false)
    val p2pOn = MutableStateFlow(false)
    val awareOn = MutableStateFlow(false)
    val caps = MutableStateFlow(CapabilityChecker.check(app))

    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss")
    private var profileName = ""

    fun addLog(message: String) {
        val line = "${LocalTime.now().format(fmt)} $message"
        log.update { (it + line).takeLast(300) }
    }

    private val ble = BleEngine(app, ::addLog, { blePeers.value = it }, { addLog("BLE received: $it") })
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
        ble.profileName = name
        p2p.profileName = name
        aware.profileName = name
    }

    fun toggleBle() {
        if (bleOn.value) {
            ble.stop()
            bleOn.value = false
            blePeers.value = emptyList()
        } else {
            bleOn.value = ble.start()
        }
    }

    fun bleSend(peer: BlePeer) = ble.sendTest(peer, "PROXI BLE test from $profileName")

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
        ble.stop()
        p2p.stop()
        aware.stop()
    }
}
