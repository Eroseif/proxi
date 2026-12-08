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
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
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
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BlePeer(val token: String, val rssi: Int, val lastSeen: Long, val device: BluetoothDevice)

/**
 * BLE discovery (advertise + scan) and a small GATT link used for profile exchange and messages.
 * The advertised identifier is a random 6-byte token rotated every 15 minutes (no MAC / hardware IDs).
 * [onMessage] receives a frame written to our inbox and returns true once it has been safely stored;
 * only then is the write acknowledged to the sender.
 */
@SuppressLint("MissingPermission")
class BleEngine(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onPeers: (List<BlePeer>) -> Unit,
    private val onMessage: (ByteArray) -> Boolean
) {
    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7d1f0a10-5b6e-4c3a-9f21-8a4d0c5e1b01")
        val CHAR_PROFILE: UUID = UUID.fromString("7d1f0a10-5b6e-4c3a-9f21-8a4d0c5e1b02")
        val CHAR_INBOX: UUID = UUID.fromString("7d1f0a10-5b6e-4c3a-9f21-8a4d0c5e1b03")
        val CHAR_PROGRESS: UUID = UUID.fromString("7d1f0a10-5b6e-4c3a-9f21-8a4d0c5e1b04")
        /** Bytes of file data per chunk; a chunk frame is 41 header bytes + data and must stay under 512. */
        const val CHUNK = 400
        const val MFG_ID = 0xFFFF
        const val ROTATE_MS = 15 * 60 * 1000L
        const val PEER_TIMEOUT_MS = 30_000L
        const val CLIENT_TIMEOUT_MS = 15_000L
    }

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val peers = LinkedHashMap<String, BlePeer>()
    private val prepared = ConcurrentHashMap<String, ByteArrayOutputStream>()
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var gattServer: BluetoothGattServer? = null
    private var l2capServer: BluetoothServerSocket? = null
    private var token: ByteArray = newToken()

    @Volatile var profileName: String = ""
    @Volatile var profilePayload: String = ""
    /** L2CAP channel number of our fast data channel (0 = not available); shared with peers in the profile read. */
    @Volatile var psm: Int = 0
    /** False in invisible mode: we keep scanning and can send, but do not advertise or accept connections. */
    @Volatile var visible: Boolean = true
    /** Handles one incoming fast-channel connection (runs on its own thread). */
    @Volatile var streamHandler: ((InputStream, OutputStream) -> Unit)? = null
    /** Returns "messageId:bytesReceived" for the attachment currently being received. */
    @Volatile var progressProvider: () -> String = { "" }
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
        if (visible) {
            startGattServer()
            startL2capServer()
            startAdvertising()
        } else {
            log("BLE: invisible mode, not advertising")
        }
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
        runCatching { l2capServer?.close() }
        l2capServer = null
        psm = 0
        prepared.clear()
        peers.clear()
        log("BLE: stopped")
    }

    /** Starts a fresh scan: forget who we saw and look again. */
    fun rescan() {
        if (!isRunning) return
        runCatching { scanner?.stopScan(scanCallback) }
        peers.clear()
        onPeers(emptyList())
        startScan()
    }

    fun applyVisibility(value: Boolean) {
        if (visible == value) return
        visible = value
        if (isRunning) {
            stop()
            start()
        }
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
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                CHAR_PROGRESS, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ
            )
        )
        server.addService(service)
        gattServer = server
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
        ) {
            val text = if (characteristic.uuid == CHAR_PROGRESS) progressProvider() else if (profilePayload.isEmpty()) profileName else profilePayload + psm
            val full = text.toByteArray(Charsets.UTF_8)
            val slice = if (offset >= full.size) ByteArray(0) else full.copyOfRange(offset, full.size)
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
        ) {
            if (characteristic.uuid != CHAR_INBOX || value == null) {
                if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
                return
            }
            if (preparedWrite) {
                prepared.getOrPut(device.address) { ByteArrayOutputStream() }.write(value)
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                return
            }
            val ok = onMessage(value)
            if (responseNeeded) {
                gattServer?.sendResponse(
                    device, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null
                )
            }
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            val buffer = prepared.remove(device.address)
            val ok = if (execute && buffer != null) onMessage(buffer.toByteArray()) else true
            gattServer?.sendResponse(
                device, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null
            )
        }
    }

    // ---------- GATT client (sending side) ----------
    /** Reads the peer's shared profile payload. [done] gets null on failure. */
    fun fetchProfile(peer: BlePeer, done: (String?) -> Unit) =
        runClient(peer, readProfile = true, frame = null) { ok, profile -> done(if (ok) profile else null) }

    /** Writes one frame to the peer's inbox. [done] gets true only when the peer acknowledged storing it. */
    fun sendFrame(peer: BlePeer, frame: ByteArray, done: (Boolean) -> Unit) =
        runClient(peer, readProfile = false, frame = frame) { ok, _ -> done(ok) }

    fun sendTest(peer: BlePeer, text: String) {
        log("BLE: sending test to ${peer.token}")
        sendFrame(peer, text.take(100).toByteArray(Charsets.UTF_8)) { ok ->
            log(if (ok) "BLE: test message delivered (acknowledged)" else "BLE: test message failed")
        }
    }

    // ---------- L2CAP fast channel (much faster than GATT writes) ----------
    private fun startL2capServer() {
        try {
            val server = manager?.adapter?.listenUsingInsecureL2capChannel() ?: return
            l2capServer = server
            psm = server.psm
            log("BLE: fast data channel ready (PSM $psm)")
            safeThread {
                try {
                    while (isRunning) {
                        val socket = server.accept()
                        safeThread {
                            try {
                                streamHandler?.invoke(socket.inputStream, socket.outputStream)
                            } catch (e: Exception) {
                                log("BLE: fast channel handler error ${e.message}")
                            } finally {
                                runCatching { socket.close() }
                            }
                        }.start()
                    }
                } catch (e: IOException) {
                    // server closed on stop()
                }
            }.start()
        } catch (e: Exception) {
            psm = 0
            log("BLE: fast channel unavailable (${e.message}); using the slower GATT path")
        }
    }

    /**
     * Opens a live game stream: writes the encrypted header, waits for the other phone's OK, then calls
     * [onConnected] (which blocks for the whole game). [onFail] is called if the connection could not be made.
     */
    fun connectGameStream(
        peer: BlePeer, psm: Int, header: ByteArray, onFail: (String) -> Unit,
        onConnected: (DataInputStream, DataOutputStream, () -> Unit) -> Unit
    ) {
        safeThread {
            var socket: BluetoothSocket? = null
            val connected = AtomicBoolean(false)
            val watchdog = Runnable { if (!connected.get()) runCatching { socket?.close() } }
            handler.postDelayed(watchdog, 15_000)
            try {
                val s = peer.device.createInsecureL2capChannel(psm)
                socket = s
                s.connect()
                val out = DataOutputStream(s.outputStream)
                val input = DataInputStream(s.inputStream)
                out.writeInt(header.size)
                out.write(header)
                out.flush()
                if (input.readInt() != 1) throw IOException("the other phone refused")
                connected.set(true)
                handler.removeCallbacks(watchdog)
                onConnected(input, out) { runCatching { s.close() } }
            } catch (e: Exception) {
                if (!connected.get()) onFail(e.message ?: "connection failed")
            } finally {
                handler.removeCallbacks(watchdog)
                runCatching { socket?.close() }
            }
        }.start()
    }

    /**
     * Sends [header] and then the file bytes over an L2CAP channel. The receiver answers with the byte offset
     * it already has (resume), and with a final 1 once the file is stored and verified.
     */
    fun sendOverL2cap(
        peer: BlePeer, psm: Int, header: ByteArray, size: Int, file: File,
        onProgress: (Int) -> Unit, done: (Boolean) -> Unit
    ) {
        safeThread {
            var socket: BluetoothSocket? = null
            val last = AtomicLong(SystemClock.elapsedRealtime())
            val finished = AtomicBoolean(false)
            val watchdog = object : Runnable {
                override fun run() {
                    if (finished.get()) return
                    if (SystemClock.elapsedRealtime() - last.get() > 15_000) {
                        runCatching { socket?.close() }
                    } else {
                        handler.postDelayed(this, 3_000)
                    }
                }
            }
            handler.postDelayed(watchdog, 3_000)
            var ok = false
            try {
                val s = peer.device.createInsecureL2capChannel(psm)
                socket = s
                s.connect()
                last.set(SystemClock.elapsedRealtime())
                val out = DataOutputStream(s.outputStream)
                val input = DataInputStream(s.inputStream)
                out.writeInt(header.size)
                out.write(header)
                out.flush()
                val offset = input.readInt()
                if (offset < 0 || offset > size) throw IOException("receiver refused")
                last.set(SystemClock.elapsedRealtime())
                FileInputStream(file).use { f ->
                    f.channel.position(offset.toLong())
                    val buf = ByteArray(8192)
                    var sent = offset
                    var reported = offset
                    while (true) {
                        val r = f.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        sent += r
                        last.set(SystemClock.elapsedRealtime())
                        if (sent - reported >= 16_384) {
                            reported = sent
                            val p = sent
                            handler.post { onProgress(p) }
                        }
                    }
                }
                out.flush()
                ok = input.readByte().toInt() == 1
            } catch (e: Exception) {
                log("BLE: fast channel error: ${e.message}")
            } finally {
                finished.set(true)
                handler.removeCallbacks(watchdog)
                runCatching { socket?.close() }
                handler.post { done(ok) }
            }
        }.start()
    }

    /**
     * Sends [header] then [file] in numbered chunks over one connection, resuming from the progress
     * the receiver reports. [done] gets true only when every chunk was acknowledged.
     */
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    fun sendAttachment(
        peer: BlePeer, header: ByteArray, id: String, file: File,
        onProgress: (Int) -> Unit, done: (Boolean) -> Unit
    ) {
        val bytes = try { file.readBytes() } catch (e: Exception) { handler.post { done(false) }; return }
        val idBytes = id.toByteArray(Charsets.US_ASCII)
        if (idBytes.size != 36) { handler.post { done(false) }; return }
        var finished = false
        var stage = 0 // 0 = header sent, 1 = reading progress, 2 = sending chunks
        var next = 0
        var gattRef: BluetoothGatt? = null
        var watchdog: Runnable? = null

        fun finish(ok: Boolean) {
            if (finished) return
            finished = true
            watchdog?.let { handler.removeCallbacks(it) }
            handler.post { done(ok) }
        }
        fun arm() {
            watchdog?.let {
                handler.removeCallbacks(it)
                handler.postDelayed(it, 10_000)
            }
        }
        watchdog = Runnable {
            if (!finished) {
                finish(false)
                runCatching { gattRef?.disconnect(); gattRef?.close() }
            }
        }

        fun writeNext(gatt: BluetoothGatt) {
            val offset = next * CHUNK
            if (offset >= bytes.size) {
                finish(true)
                gatt.disconnect()
                return
            }
            val len = minOf(CHUNK, bytes.size - offset)
            val buf = ByteBuffer.allocate(41 + len)
            buf.put('C'.code.toByte())
            buf.put(idBytes)
            buf.putInt(next)
            buf.put(bytes, offset, len)
            val c = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_INBOX)
            if (c == null) {
                finish(false)
                gatt.disconnect()
                return
            }
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            c.value = buf.array()
            if (!gatt.writeCharacteristic(c)) {
                finish(false)
                gatt.disconnect()
            }
            arm()
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    if (!gatt.requestMtu(517)) gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    finish(false)
                    gatt.close()
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val c = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_INBOX)
                if (c == null) {
                    gatt.disconnect()
                    return
                }
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                c.value = header
                stage = 0
                arm()
                gatt.writeCharacteristic(c)
            }

            override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    finish(false)
                    gatt.disconnect()
                    return
                }
                arm()
                if (stage == 0) {
                    val p = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_PROGRESS)
                    if (p == null) {
                        finish(false)
                        gatt.disconnect()
                    } else {
                        stage = 1
                        gatt.readCharacteristic(p)
                    }
                } else if (stage == 2) {
                    next++
                    val sent = minOf(bytes.size, next * CHUNK)
                    handler.post { onProgress(sent) }
                    writeNext(gatt)
                }
            }

            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    finish(false)
                    gatt.disconnect()
                    return
                }
                val parts = (characteristic.value?.toString(Charsets.UTF_8) ?: "").split(":")
                val count = if (parts.size == 2 && parts[0] == id) parts[1].toIntOrNull() ?: 0 else 0
                next = when {
                    count == bytes.size -> (bytes.size + CHUNK - 1) / CHUNK
                    count in 0 until bytes.size && count % CHUNK == 0 -> count / CHUNK
                    else -> 0
                }
                stage = 2
                arm()
                writeNext(gatt)
            }
        }

        val gatt = peer.device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        gattRef = gatt
        arm()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private fun runClient(peer: BlePeer, readProfile: Boolean, frame: ByteArray?, done: (Boolean, String?) -> Unit) {
        var finished = false
        fun finish(ok: Boolean, profile: String?) {
            if (finished) return
            finished = true
            handler.post { done(ok, profile) }
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!gatt.requestMtu(517)) gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    finish(false, null)
                    gatt.close()
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val service = gatt.getService(SERVICE_UUID)
                if (service == null) {
                    gatt.disconnect()
                    return
                }
                if (readProfile) {
                    val c = service.getCharacteristic(CHAR_PROFILE)
                    if (c == null) gatt.disconnect() else gatt.readCharacteristic(c)
                } else {
                    val c = service.getCharacteristic(CHAR_INBOX)
                    if (c == null || frame == null) {
                        gatt.disconnect()
                    } else {
                        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        c.value = frame
                        gatt.writeCharacteristic(c)
                    }
                }
            }

            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                val value = if (status == BluetoothGatt.GATT_SUCCESS) characteristic.value?.toString(Charsets.UTF_8) else null
                finish(value != null, value)
                gatt.disconnect()
            }

            override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                finish(status == BluetoothGatt.GATT_SUCCESS, null)
                gatt.disconnect()
            }
        }

        val gatt = peer.device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        handler.postDelayed({
            if (!finished) {
                finish(false, null)
                runCatching { gatt.disconnect(); gatt.close() }
            }
        }, CLIENT_TIMEOUT_MS)
    }
}
