package app.proxi.wireless

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class NearbyUser(val token: String, val name: String, val age: Int?, val rssi: Int, val status: String)

/**
 * App-wide owner of nearby discovery. Starts automatically when the app is in the foreground,
 * restarts when Bluetooth is switched on, and reads each peer's shared profile (name, age if shared).
 */
object NearbyManager {
    private var appContext: Context? = null
    private var engine: BleEngine? = null
    private val profiles = HashMap<String, Pair<String, Int?>>()
    private val lastTry = HashMap<String, Long>()
    private var fetching: String? = null
    private var wanted = false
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
        engine = BleEngine(c, { addLog(it) }, { onPeers(it) }, { addLog("BLE received: $it") })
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

    fun setProfile(name: String, age: Int?, showAge: Boolean) {
        engine?.profileName = name
        engine?.profilePayload = name + if (showAge && age != null) "\n$age" else ""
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
        blePeers.value = emptyList()
        users.value = emptyList()
    }

    fun sendTest(peer: BlePeer, text: String) {
        engine?.sendTest(peer, text)
    }

    private fun onPeers(list: List<BlePeer>) {
        blePeers.value = list
        rebuildUsers()
        fetchNext()
    }

    private fun rebuildUsers() {
        users.value = blePeers.value.map { p ->
            val prof = profiles[p.token]
            NearbyUser(
                token = p.token,
                name = prof?.first ?: "PROXI user ${p.token.takeLast(4)}",
                age = prof?.second,
                rssi = p.rssi,
                status = if (fetching == p.token) "Connecting" else "Discoverable"
            )
        }.sortedByDescending { it.rssi }
    }

    private fun fetchNext() {
        if (fetching != null) return
        val now = SystemClock.elapsedRealtime()
        val target = blePeers.value.firstOrNull {
            it.token !in profiles && now - (lastTry[it.token] ?: 0L) > 15_000
        } ?: return
        fetching = target.token
        lastTry[target.token] = now
        rebuildUsers()
        engine?.fetchProfile(target) { payload ->
            if (payload != null) {
                val parts = payload.split("\n", limit = 2)
                profiles[target.token] = parts[0] to parts.getOrNull(1)?.toIntOrNull()
                addLog("Nearby: ${parts[0]} is nearby")
            }
            fetching = null
            rebuildUsers()
            fetchNext()
        }
    }
}
