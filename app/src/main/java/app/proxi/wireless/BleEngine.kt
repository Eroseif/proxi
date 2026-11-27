package app.proxi.wireless

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import java.security.SecureRandom
import java.util.UUID

data class BlePeer(val token: String, val rssi: Int, val lastSeen: Long, val device: BluetoothDevice)

/**
 * BLE discovery (advertise + scan) and a tiny GATT exchange used as the Bluetooth fallback path.
 * Advertised identifier is a random 8-byte token rotated every 15 minutes (no MAC / hardware IDs).
 */
@SuppressLint("MissingPermission")
class BleEngine(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onPeers: (List<BlePeer>) -> Unit,
    private val onMessage: (String) -> Unit
) {
    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7d1f0a10-5b6e-4c3a-9f21-8a4d0c5e1b01")
        val CHAR_PROFILE: UUID = UUID.fromString("7d1f0a10-5b6e-4c3a-9f21-8a4d0c5e1b02")
        val CHAR_INBOX: UUID = UUID.fromString("7d1f0a10-5b6e-4c3a-9f21-8a4d0c5e1b03")
        const val MFG_ID = 0xFFFF
        const val ROTATE_MS = 15 * 60 * 1000L
        const val PEER_TIMEOUT_MS = 30_000L
    }

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val peers = LinkedHashMap<String, BlePeer>()
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var gattServer: BluetoothGattServer? = null
    private var token: ByteArray = newToken()

    @Volatile var profileName: String = ""
    @Volatile var profilePayload: String = ""
    var isRunning = false
        private set

    private fun newToken() = ByteArray(6).also { SecureRandom().nextBytes(it) }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    fun start(): Boolean {
        if (isRunning) return true
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            log("BLE: Bluetooth is off or unavailable")
            return false
        }
        if (Build.VERSION.SDK_INT < 31 &&
            context.getSystemService(LocationManager::class.java)?.isLocationEnabled == false
        ) log("BLE: WARNING Location is switched OFF - Android 10/11 cannot scan without it")
        isRunning = true
        token = newToken()
        startGattServer()
        startAdvertising()
        startScan()
        handler.postDelayed(rotate, ROTATE_MS)
        handler.postDelayed(prune, 5_000)
        log("BLE: started, my temporary ID ${token.hex()}")
        return true
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        handler.removeCallbacks(rotate)
        handler.removeCallbacks(prune)
        runCatching { scanner?.stopScan(scanCallback) }
        runCatching { advertiser?.stopAdvertising(advCallback) }
        runCatching { gattServer?.close() }
        gattServer = null
        peers.clear()
        log("BLE: stopped")
    }

    // ---------- advertising ----------
    private fun startAdvertising() {
        advertiser = manager?.adapter?.bluetoothLeAdvertiser
        val adv = advertiser ?: return log("BLE: advertising not supported on this phone")
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .addManufacturerData(MFG_ID, token)
            .build()
        adv.startAdvertising(settings, data, advCallback)
    }

    private val advCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) = log("BLE: advertising started")
        override fun onStartFailure(errorCode: Int) = log("BLE: advertising failed (code $errorCode)")
    }

    private val rotate = object : Runnable {
        override fun run() {
            if (!isRunning) return
            runCatching { advertiser?.stopAdvertising(advCallback) }
            token = newToken()
            startAdvertising()
            log("BLE: rotated temporary ID to ${token.hex()}")
            handler.postDelayed(this, ROTATE_MS)
        }
    }

    // ---------- scanning ----------
    private fun startScan() {
        scanner = manager?.adapter?.bluetoothLeScanner
        val sc = scanner ?: return log("BLE: scanner unavailable")
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        sc.startScan(listOf(filter), settings, scanCallback)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val peerToken = result.scanRecord?.getManufacturerSpecificData(MFG_ID)
            if (peerToken != null && peerToken.contentEquals(token)) return
            val hex = peerToken?.hex() ?: ("addr-" + result.device.address)
            val isNew = !peers.containsKey(hex)
            peers[hex] = BlePeer(hex, result.rssi, SystemClock.elapsedRealtime(), result.device)
            if (isNew) log("BLE: found peer $hex (RSSI ${result.rssi} dBm)")
            onPeers(peers.values.toList())
        }

        override fun onScanFailed(errorCode: Int) = log("BLE: scan failed (code $errorCode)")
    }

    private val prune = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val cutoff = SystemClock.elapsedRealtime() - PEER_TIMEOUT_MS
            if (peers.values.removeAll { it.lastSeen < cutoff }) onPeers(peers.values.toList())
            handler.postDelayed(this, 5_000)
        }
    }

    // ---------- GATT server (receiving side) ----------
    private fun startGattServer() {
        val server = manager?.openGattServer(context, serverCallback) ?: return log("BLE: cannot open GATT server")
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                CHAR_PROFILE, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ
            )
        )
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                CHAR_INBOX, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE
            )
        )
        server.addService(service)
        gattServer = server
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
        ) {
            val full = profilePayload.ifEmpty { profileName }.toByteArray(Charsets.UTF_8)
            val slice = if (offset >= full.size) ByteArray(0) else full.copyOfRange(offset, full.size)
            gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, offset, slice)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
        ) {
            if (characteristic.uuid == CHAR_INBOX && value != null) {
                onMessage(String(value, Charsets.UTF_8))
            }
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, 0, null)
            }
        }
    }

    // ---------- GATT client (sending side) ----------
    fun sendTest(peer: BlePeer, text: String) {
        log("BLE: connecting to ${peer.token}")
        peer.device.connectGatt(context, false, ClientCallback(text.take(100), null), BluetoothDevice.TRANSPORT_LE)
    }

    /** Reads the peer's shared profile (name, optional age) and disconnects. [done] gets null on failure. */
    fun fetchProfile(peer: BlePeer, done: (String?) -> Unit) {
        var finished = false
        fun finish(value: String?) {
            if (finished) return
            finished = true
            handler.post { done(value) }
        }
        val gatt = peer.device.connectGatt(context, false, ClientCallback(null) { finish(it) }, BluetoothDevice.TRANSPORT_LE)
        handler.postDelayed({
            if (!finished) {
                finish(null)
                runCatching { gatt.disconnect(); gatt.close() }
            }
        }, 10_000)
    }

    private inner class ClientCallback(
        private val text: String?,
        private val onProfile: ((String?) -> Unit)?
    ) : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (!gatt.requestMtu(185)) gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (status != BluetoothGatt.GATT_SUCCESS && text != null) log("BLE: disconnected with status $status")
                onProfile?.invoke(null)
                gatt.close()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            log("BLE: MTU $mtu")
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val profile = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_PROFILE)
            if (profile == null) {
                log("BLE: PROXI service not found (status $status)")
                gatt.disconnect()
                return
            }
            gatt.readCharacteristic(profile)
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val name = characteristic.value?.toString(Charsets.UTF_8)
            onProfile?.invoke(name)
            if (text == null) {
                gatt.disconnect()
                return
            }
            log("BLE: peer profile = \"${name?.replace("\n", " / ")}\"")
            val inbox = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_INBOX)
            if (inbox == null) {
                gatt.disconnect()
                return
            }
            inbox.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            inbox.value = text.toByteArray(Charsets.UTF_8)
            gatt.writeCharacteristic(inbox)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            log(if (status == BluetoothGatt.GATT_SUCCESS) "BLE: test message delivered (acknowledged)" else "BLE: write failed (status $status)")
            gatt.disconnect()
        }
    }
}
