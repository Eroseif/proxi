package app.proxi.wireless

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Hotspot mode for places with no network at all (no SIM, no data, no router).
 * One phone starts a "local-only" hotspot (no internet is shared or needed) and shows its name and password;
 * the other phone joins it with that name and password. Both phones then share a Wi-Fi network and PROXI finds
 * the other phone on it. (The phone's normal hotspot in Android settings works too.)
 */
object HotspotManager {
    /** Name and password of the hotspot this phone is running, or null. */
    val hosting = MutableStateFlow<Pair<String, String>?>(null)
    val hostStatus = MutableStateFlow("")
    val joinStatus = MutableStateFlow("")

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var joinCallback: ConnectivityManager.NetworkCallback? = null
    private val main = Handler(Looper.getMainLooper())

    @Suppress("DEPRECATION")
    fun startHotspot(context: Context) {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
        if (wm == null) {
            hostStatus.value = "This phone cannot create a hotspot from inside the app."
            return
        }
        hostStatus.value = "Starting hotspot..."
        try {
            wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                    reservation = r
                    var ssid: String? = null
                    var pass: String? = null
                    if (Build.VERSION.SDK_INT >= 30) {
                        val cfg = r.softApConfiguration
                        ssid = cfg.ssid
                        pass = cfg.passphrase
                    } else {
                        val cfg = r.wifiConfiguration
                        ssid = cfg?.SSID?.trim('"')
                        pass = cfg?.preSharedKey?.trim('"')
                    }
                    hosting.value = (ssid ?: "?") to (pass ?: "?")
                    hostStatus.value = "Hotspot is on. On the other phone, open PROXI, Settings, Wi-Fi hotspot mode, and join with this name and password."
                    NearbyManager.wifiNetworkChanged(null)
                }

                override fun onStopped() {
                    hosting.value = null
                    hostStatus.value = "Hotspot stopped."
                }

                override fun onFailed(reason: Int) {
                    hosting.value = null
                    hostStatus.value = when (reason) {
                        ERROR_NO_CHANNEL -> "No Wi-Fi channel available. Try again."
                        ERROR_TETHERING_DISALLOWED -> "Hotspots are not allowed on this phone."
                        ERROR_INCOMPATIBLE_MODE -> "Turn off the phone's normal hotspot or Wi-Fi Direct first, then try again."
                        else -> "Could not start the hotspot (code $reason). Use the hotspot in Android's own settings instead; PROXI works with it too."
                    }
                }
            }, main)
        } catch (e: Exception) {
            hostStatus.value = "Could not start the hotspot: ${e.message}. Check that Location is switched on, or use the hotspot in Android's own settings."
        }
    }

    fun stopHotspot() {
        runCatching { reservation?.close() }
        reservation = null
        hosting.value = null
        hostStatus.value = "Hotspot stopped."
    }

    fun join(context: Context, ssid: String, password: String) {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        if (cm == null || Build.VERSION.SDK_INT < 29) {
            joinStatus.value = "Joining from inside the app needs Android 10 or newer. Join the hotspot in Android's Wi-Fi settings instead."
            return
        }
        leave()
        joinStatus.value = "Connecting... Android will ask you to confirm."
        try {
            val spec = WifiNetworkSpecifier.Builder().setSsid(ssid.trim()).setWpa2Passphrase(password).build()
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) // this network has no internet
                .setNetworkSpecifier(spec)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    joinStatus.value = "Connected to ${ssid.trim()}. PROXI is looking for the other phone..."
                    NearbyManager.wifiNetworkChanged(network)
                }

                override fun onUnavailable() {
                    joinStatus.value = "Could not connect. Check the name and password, and that the other phone's hotspot is on."
                }

                override fun onLost(network: Network) {
                    joinStatus.value = "Disconnected from the hotspot."
                    NearbyManager.wifiNetworkChanged(null)
                }
            }
            joinCallback = callback
            cm.requestNetwork(request, callback)
        } catch (e: Exception) {
            joinStatus.value = "Could not connect: ${e.message}"
        }
    }

    fun leave() {
        // Safe to call when nothing is joined.
        joinCallback?.let { cb ->
            runCatching {
                val cm = NearbyManager.context?.getSystemService(ConnectivityManager::class.java)
                cm?.unregisterNetworkCallback(cb)
            }
        }
        joinCallback = null
        NearbyManager.wifiNetworkChanged(null)
    }
}
