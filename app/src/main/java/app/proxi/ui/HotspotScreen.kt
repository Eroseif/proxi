package app.proxi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.wireless.HotspotManager
import app.proxi.wireless.NearbyManager

@Composable
fun HotspotScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val hosting by HotspotManager.hosting.collectAsStateWithLifecycle()
    val hostStatus by HotspotManager.hostStatus.collectAsStateWithLifecycle()
    val joinStatus by HotspotManager.joinStatus.collectAsStateWithLifecycle()
    val users by NearbyManager.users.collectAsStateWithLifecycle()
    var ssid by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Wi-Fi hotspot mode", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                "For places with no signal, no data and no router. One phone makes a hotspot, the other joins it, and PROXI works over that Wi-Fi at full speed. No SIM or internet is needed. Bluetooth keeps working alongside it.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text("People found right now: ${users.size}", style = MaterialTheme.typography.titleSmall)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1. On ONE phone: create the hotspot", style = MaterialTheme.typography.titleMedium)
                    val h = hosting
                    if (h == null) {
                        Button(onClick = { HotspotManager.startHotspot(context) }) { Text("Start hotspot") }
                    } else {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Name: ${h.first}", style = MaterialTheme.typography.titleSmall)
                                Text("Password: ${h.second}", style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        OutlinedButton(onClick = { HotspotManager.stopHotspot() }) { Text("Stop hotspot") }
                    }
                    if (hostStatus.isNotEmpty()) Text(hostStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("2. On the OTHER phone: join it", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = ssid, onValueChange = { ssid = it }, label = { Text("Hotspot name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = ssid.isNotBlank() && password.length >= 8, onClick = { HotspotManager.join(context, ssid, password) }) { Text("Join") }
                        OutlinedButton(onClick = { HotspotManager.leave() }) { Text("Leave") }
                    }
                    if (joinStatus.isNotEmpty()) Text(joinStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Text("Another way", style = MaterialTheme.typography.titleMedium)
            Text(
                "You can also use the normal hotspot in Android's own settings: switch it on on one phone (mobile data is not needed) and join it from the other phone's Wi-Fi settings. If Android says the network has no internet, choose to stay connected. Then open PROXI on both phones and press refresh on the Nearby tab.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text("Bluetooth alone", style = MaterialTheme.typography.titleMedium)
            Text(
                "With no hotspot at all, PROXI still works over Bluetooth within about 10 to 20 metres: messages, voice and pictures (slower), but games need the Wi-Fi hotspot or a phone with the fast Bluetooth channel.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
