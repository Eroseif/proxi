package app.proxi.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.data.AppearancePrefs
import app.proxi.data.SettingsStore
import app.proxi.ui.theme.contrastOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

private val palette: List<Int> = listOf(
    0xFF3A3A3A, 0xFF2A2A2A, 0xFF1E88E5, 0xFF00897B, 0xFF43A047, 0xFF8E24AA, 0xFFD81B60,
    0xFFF4511E, 0xFFFFB300, 0xFF3949AB, 0xFF6D4C41, 0xFF000000, 0xFFFFFFFF, 0xFFDCDCDC
).map { it.toInt() }

@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ap by SettingsStore.appearanceFlow(context).collectAsStateWithLifecycle(AppearancePrefs())
    val custom by rememberCustomWallpaper(ap.wallpaper)
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val wallpaperModifier = rememberWallpaperModifier()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching { ImageUtil.saveScaledJpeg(context, uri, File(context.filesDir, "wallpaper.jpg"), 1080) }.isSuccess
                if (ok) SettingsStore.setWallpaper(context, "custom")
            }
        }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Appearance", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Theme", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = ap.dark, onClick = { scope.launch { SettingsStore.setDark(context, true) } })
                Text("Dark", Modifier.clickable { scope.launch { SettingsStore.setDark(context, true) } })
                RadioButton(selected = !ap.dark, onClick = { scope.launch { SettingsStore.setDark(context, false) } }, modifier = Modifier.padding(start = 24.dp))
                Text("Light", Modifier.clickable { scope.launch { SettingsStore.setDark(context, false) } })
            }

            Text("Preview", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(wallpaperModifier).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                    SampleBubble("Hi! Are you coming?", Color(ap.receivedColor))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SampleBubble("Yes, on my way \uD83D\uDE0A", Color(ap.sentColor))
                }
            }

            Text("Colour of messages you send", style = MaterialTheme.typography.titleMedium)
            ColorRow(ap.sentColor) { scope.launch { SettingsStore.setSentColor(context, it) } }
            Text("Colour of messages you receive", style = MaterialTheme.typography.titleMedium)
            ColorRow(ap.receivedColor) { scope.launch { SettingsStore.setReceivedColor(context, it) } }

            Text("Chat wallpaper", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                builtInWallpapers.forEach { w ->
                    WallpaperTile(w.id, w.name, ap.wallpaper == w.id, dark, null) { scope.launch { SettingsStore.setWallpaper(context, w.id) } }
                }
                if (File(context.filesDir, "wallpaper.jpg").exists()) {
                    WallpaperTile("custom", "My photo", ap.wallpaper == "custom", dark, custom) { scope.launch { SettingsStore.setWallpaper(context, "custom") } }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) {
                    Box(
                        Modifier.size(width = 72.dp, height = 110.dp).clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) { Text("+", style = MaterialTheme.typography.headlineMedium) }
                    Text("Gallery", style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(
                "Built-in wallpapers are drawn by the app and take no storage. A photo you pick is resized and kept on this phone only.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun SampleBubble(text: String, color: Color) {
    Surface(color = color, contentColor = contrastOn(color), shape = RoundedCornerShape(18.dp)) {
        Text(text, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
private fun ColorRow(selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        palette.forEach { c ->
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(Color(c))
                    .border(if (c == selected) 3.dp else 1.dp, if (c == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { onPick(c) },
                contentAlignment = Alignment.Center
            ) {
                if (c == selected) Icon(Icons.Filled.Check, null, tint = contrastOn(Color(c)), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun WallpaperTile(id: String, name: String, selected: Boolean, dark: Boolean, custom: ImageBitmap?, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            Modifier.size(width = 72.dp, height = 110.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.background)
                .drawBehind { drawWallpaper(id, custom, dark) }
                .border(
                    if (selected) 3.dp else 1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    RoundedCornerShape(12.dp)
                )
        )
        Text(name, style = MaterialTheme.typography.labelSmall)
    }
}
