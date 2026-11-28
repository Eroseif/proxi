package app.proxi.wireless

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

object DiagnosticsPermissions {
    fun required(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        else add(Manifest.permission.ACCESS_FINE_LOCATION)
    }.toTypedArray()

    fun allGranted(context: Context) = required().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}

@Composable
fun WirelessDiagnosticsScreen(
    profileName: String,
    onBack: () -> Unit,
    vm: DiagnosticsViewModel = viewModel()
) {
    val context = LocalContext.current
    val caps by vm.caps.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()
    val blePeers by vm.blePeers.collectAsStateWithLifecycle()
    val p2pPeers by vm.p2pPeers.collectAsStateWithLifecycle()
    val bleOn by vm.bleOn.collectAsStateWithLifecycle()
    val p2pOn by vm.p2pOn.collectAsStateWithLifecycle()
    val awareOn by vm.awareOn.collectAsStateWithLifecycle()

    var granted by remember { mutableStateOf(DiagnosticsPermissions.allGranted(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = DiagnosticsPermissions.allGranted(context)
    }
    LaunchedEffect(profileName) { vm.setProfileName(profileName) }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Wireless diagnostics", style = MaterialTheme.typography.titleLarge)
        }
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Panel {
                    Text("This phone", style = MaterialTheme.typography.titleMedium)
                    CapLine("Bluetooth LE", caps.bluetoothLe, caps.bluetoothOn, "Bluetooth is off")
                    CapLine("BLE advertising", caps.bleAdvertising, caps.bluetoothOn, "needs Bluetooth on")
                    CapLine("Wi-Fi Direct", caps.wifiDirect, caps.wifiOn, "Wi-Fi is off")
                    CapLine("Wi-Fi Aware", caps.wifiAware, caps.wifiAwareAvailableNow, "not available right now")
                    OutlinedButton(onClick = { vm.refreshCaps() }) { Text("Re-check") }
                }
            }
            if (!granted) {
                item {
                    Panel {
                        Text(
                            "Bluetooth and nearby-Wi-Fi permissions are needed to find and talk to nearby phones. Android 10–12 also needs the location permission and Location switched on for scanning. PROXI never reads your location.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = { launcher.launch(DiagnosticsPermissions.required()) }) {
                            Text("Grant permissions")
                        }
                    }
                }
            }
            item { ToggleRow("Bluetooth LE discovery + fallback", bleOn, granted) { vm.toggleBle() } }
            items(blePeers, key = { it.token }) { p ->
                PeerRow("Peer ${p.token}", "RSSI ${p.rssi} dBm", "Send test") { vm.bleSend(p) }
            }
            item { ToggleRow("Wi-Fi Direct", p2pOn, granted) { vm.toggleP2p() } }
            items(p2pPeers, key = { it.address }) { p ->
                PeerRow(p.name.ifBlank { p.address }, p.status, "Connect") { vm.p2pConnect(p) }
            }
            item { ToggleRow("Wi-Fi Aware", awareOn, granted) { vm.toggleAware() } }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Log", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, log.joinToString("\n"))
                        }
                        context.startActivity(Intent.createChooser(send, "Share log"))
                    }) { Text("Share log") }
                }
            }
            items(log.asReversed()) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun CapLine(label: String, supported: Boolean, ready: Boolean, notReadyHint: String) {
    val text = when {
        !supported -> "not supported"
        !ready -> "supported ($notReadyHint)"
        else -> "supported, ready"
    }
    Text("$label: $text", color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ToggleRow(label: String, running: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Panel {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Button(onClick = onToggle, enabled = enabled) { Text(if (running) "Stop" else "Start") }
        }
    }
}

@Composable
private fun PeerRow(title: String, subtitle: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = onClick) { Text(action) }
    }
}
