package app.proxi.wireless

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.aware.WifiAwareManager

/** Runtime capability detection. Nothing is assumed from the Android version alone. */
data class Capabilities(
    val bluetoothLe: Boolean,
    val bluetoothOn: Boolean,
    val bleAdvertising: Boolean,
    val wifiOn: Boolean,
    val wifiDirect: Boolean,
    val wifiAware: Boolean,
    val wifiAwareAvailableNow: Boolean
) {
    fun summary(): String =
        "BLE=$bluetoothLe BTon=$bluetoothOn BLEadv=$bleAdvertising WiFiOn=$wifiOn " +
            "WiFiDirect=$wifiDirect WiFiAware=$wifiAware AwareAvailableNow=$wifiAwareAvailableNow"
}

object CapabilityChecker {
    fun check(context: Context): Capabilities {
        val pm = context.packageManager
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val aware = context.getSystemService(WifiAwareManager::class.java)
        return Capabilities(
            bluetoothLe = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
            bluetoothOn = adapter?.isEnabled == true,
            bleAdvertising = adapter?.isMultipleAdvertisementSupported == true,
            wifiOn = wifi?.isWifiEnabled == true,
            wifiDirect = pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT),
            wifiAware = pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE),
            wifiAwareAvailableNow = aware?.isAvailable == true
        )
    }
}
