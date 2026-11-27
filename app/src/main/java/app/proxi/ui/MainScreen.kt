package app.proxi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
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
import app.proxi.data.ProfileEntity

enum class Tab(val label: String, val icon: ImageVector) {
    Nearby("Nearby", Icons.Filled.NearMe),
    Messages("Messages", Icons.Filled.ChatBubble),
    Groups("Groups", Icons.Filled.Groups),
    Settings("Settings", Icons.Filled.Settings)
}

@Composable
fun MainScreen(profile: ProfileEntity, onEditProfile: () -> Unit, onDiagnostics: () -> Unit, onCredits: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.Nearby) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0A0A0A)) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color.White,
                            selectedTextColor = Color.White,
                            unselectedIconColor = Color(0xFF9E9E9E),
                            unselectedTextColor = Color(0xFF9E9E9E),
                            indicatorColor = Color(0xFF2A2A2A)
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.Nearby -> NearbyTab(profile)
                Tab.Messages -> InfoTab("Messages", "Private conversations arrive in Milestone 4, once the wireless layer is proven on real devices.")
                Tab.Groups -> InfoTab("Groups", "Groups arrive in Milestone 5.")
                Tab.Settings -> SettingsTab(profile, onEditProfile, onDiagnostics, onCredits)
            }
        }
    }
}

@Composable
private fun NearbyTab(profile: ProfileEntity) {
    val bmp by rememberProfileBitmap(profile.picturePath)
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Nearby", style = MaterialTheme.typography.headlineSmall)
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Avatar(bmp, profile.name, 56.dp)
                Column {
                    Text("You: ${profile.name}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Age ${if (profile.showAge && profile.age != null) "shown" else "hidden"} · picture ${if (profile.showPicture && profile.picturePath != null) "shown" else "hidden"}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        Text(
            "The nearby user list is built on top of the wireless layer in Milestone 3. To test discovery and direct communication between two phones now, open Settings → Wireless diagnostics.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
private fun SettingsTab(profile: ProfileEntity, onEditProfile: () -> Unit, onDiagnostics: () -> Unit, onCredits: () -> Unit) {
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
