package app.proxi.ui

import androidx.compose.foundation.clickable
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.data.NotifPrefs
import app.proxi.wireless.NearbyUser
import app.proxi.data.ProfileEntity
import app.proxi.data.SettingsStore
import app.proxi.wireless.NearbyManager

enum class Tab(val label: String, val icon: ImageVector) {
    Nearby("Nearby", Icons.Filled.NearMe),
    Messages("Messages", Icons.Filled.ChatBubble),
    Groups("Groups", Icons.Filled.Groups),
    Settings("Settings", Icons.Filled.Settings)
}

@Composable
fun MainScreen(
    profile: ProfileEntity,
    onEditProfile: () -> Unit,
    onDiagnostics: () -> Unit,
    onCredits: () -> Unit,
    onNotifications: () -> Unit,
    onPrivacy: () -> Unit,
    onTranslation: () -> Unit,
    onAppearance: () -> Unit,
    onHotspot: () -> Unit,
    onOpenGroup: (String) -> Unit,
    onCreateGroup: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Nearby) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onSurface,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            indicatorColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.Nearby -> NearbyTab(onOpenChat)
                Tab.Messages -> MessagesTab(onOpenChat)
                Tab.Groups -> GroupsTab(onOpenGroup, onCreateGroup)
                Tab.Settings -> SettingsTab(profile, onEditProfile, onDiagnostics, onCredits, onNotifications, onPrivacy, onTranslation, onAppearance, onHotspot)
            }
        }
    }
}

@Composable
private fun NearbyTab(onOpenChat: (String) -> Unit) {
    val contacts by contactsState()
    var profileFor by remember { mutableStateOf<NearbyUser?>(null) }
    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    val appPrefs by SettingsStore.flow(LocalContext.current).collectAsStateWithLifecycle(NotifPrefs())
    val users by NearbyManager.users.collectAsStateWithLifecycle()
    val btOn by NearbyManager.bluetoothOn.collectAsStateWithLifecycle()
    val scanning by NearbyManager.running.collectAsStateWithLifecycle()
    val lanOn by NearbyManager.lanRunning.collectAsStateWithLifecycle()
    val refreshing by NearbyManager.refreshing.collectAsStateWithLifecycle()
    val wifi by NearbyManager.wifiOn.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val shown = users.filter { it.name.contains(query.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Nearby", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            // Spinner while a refresh is running, or while the first look around has found nobody yet.
            if (refreshing || (users.isEmpty() && (scanning || lanOn))) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
            IconButton(onClick = { NearbyManager.refresh() }, enabled = !refreshing) {
                Icon(Icons.Filled.Refresh, "Refresh nearby users")
            }
        }
        profileFor?.let { u -> ProfileDialog(contacts.firstOrNull { it.peerId == u.peerId }, u.name) { profileFor = null } }
        if (appPrefs.invisible) {
            Text(
                "Invisible mode is on: other people cannot find you. You can still message people you have chatted with when they are nearby.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(
            when {
                !btOn && !wifi -> "Bluetooth and Wi-Fi are both off. Turn on either one to find people."
                !scanning && !lanOn -> "Starting discovery..."
                users.isEmpty() -> "Looking over ${listOfNotNull(if (btOn) "Bluetooth" else null, if (wifi) "Wi-Fi" else null).joinToString(" and ")}. No PROXI users found yet. PROXI must be running on the other phone. No network at all? Use Settings, Wi-Fi hotspot mode, or just Bluetooth."
                else -> "${users.size} nearby"
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!btOn) {
            OutlinedButton(onClick = { runCatching { bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } }) {
                Text("Turn on Bluetooth")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search nearby users") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.token }) { u ->
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = u.peerId != null) { u.peerId?.let(onOpenChat) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ContactAvatar(contacts.firstOrNull { it.peerId == u.peerId }, u.name, 48.dp) { profileFor = u }
                        Column(Modifier.weight(1f)) {
                            Text((if (u.favourite) "\u2605 " else "") + u.name + (u.age?.let { ", $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
                            Text(u.status, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            u.signal.ifEmpty { "Nearby" },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoTab(title: String, text: String) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsTab(
    profile: ProfileEntity,
    onEditProfile: () -> Unit,
    onDiagnostics: () -> Unit,
    onCredits: () -> Unit,
    onNotifications: () -> Unit,
    onPrivacy: () -> Unit,
    onTranslation: () -> Unit,
    onAppearance: () -> Unit,
    onHotspot: () -> Unit
) {
    val context = LocalContext.current
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    val transparent = ListItemDefaults.colors(containerColor = Color.Transparent)
    Column(Modifier.fillMaxSize()) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(20.dp))
        ListItem(
            modifier = Modifier.clickable(onClick = onEditProfile),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Person, null) },
            headlineContent = { Text("Edit profile") },
            supportingContent = { Text(profile.name) }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onNotifications),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Notifications, null) },
            headlineContent = { Text("Notifications") },
            supportingContent = { Text("Messages, sound, vibration and background mode") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onHotspot),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Wifi, null) },
            headlineContent = { Text("Wi-Fi hotspot mode") },
            supportingContent = { Text("For places with no network: one phone makes a hotspot, the other joins") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onAppearance),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Palette, null) },
            headlineContent = { Text("Appearance") },
            supportingContent = { Text("Dark or light, bubble colours, chat wallpaper") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onTranslation),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Translate, null) },
            headlineContent = { Text("Translation") },
            supportingContent = { Text("Turn on or off and choose your language") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onPrivacy),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Lock, null) },
            headlineContent = { Text("Privacy") },
            supportingContent = { Text("Invisible mode, blocked users, clear message history") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onDiagnostics),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Bluetooth, null) },
            headlineContent = { Text("Wireless diagnostics") },
            supportingContent = { Text("Test Bluetooth LE, Wi-Fi Direct and Wi-Fi Aware between two phones") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onCredits),
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Favorite, null) },
            headlineContent = { Text("Credits") },
            supportingContent = { Text("App developed by Sif-eddine Bouziane") }
        )
        ListItem(
            colors = transparent,
            leadingContent = { Icon(Icons.Filled.Info, null) },
            headlineContent = { Text("About PROXI") },
            supportingContent = { Text("Version $version · foundation + wireless proof of concept") }
        )
    }
}
