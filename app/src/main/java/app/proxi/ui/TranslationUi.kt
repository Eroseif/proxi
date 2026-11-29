package app.proxi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.data.SettingsStore
import app.proxi.data.TranslationPrefs
import app.proxi.translate.TranslationService
import app.proxi.translate.TranslationUi
import kotlinx.coroutines.launch

/** Bottom pop-up: the conversation stays visible above it; the original message is never changed. */
@Composable
fun TranslationPanel(state: TranslationUi, onClose: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Translation", style = MaterialTheme.typography.titleMedium)
        when (state) {
            TranslationUi.Loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Translating...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is TranslationUi.Done -> {
                Text("${state.from} \u2192 ${state.to}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) { Text(state.text) }
            }
            is TranslationUi.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close Translation") }
    }
}

@Composable
fun TranslationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by SettingsStore.translationFlow(context).collectAsStateWithLifecycle(TranslationPrefs())
    var picking by remember { mutableStateOf(false) }
    val languages = remember { TranslationService.allLanguages() }
    val target = prefs.target.ifEmpty { TranslationService.defaultTarget() }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Translation", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Enable translation", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = prefs.enabled, onCheckedChange = { scope.launch { SettingsStore.setTranslationEnabled(context, it) } })
            }
            Text("Translate messages into", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            OutlinedButton(onClick = { picking = true }, enabled = prefs.enabled) { Text(TranslationService.displayName(target)) }
            Text(
                "Translation is always manual: long-press one message and choose Translate. Only that message is translated, the original stays unchanged, and it is never done automatically.\n\n" +
                    "Translation runs on your phone. The first time you use a language, PROXI downloads a small language pack (about 30 MB), which needs the internet. Your messages are never sent to any server. Normal messaging never depends on translation.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Choose a language") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(languages) { tag ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                scope.launch { SettingsStore.setTranslationTarget(context, tag) }
                                picking = false
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = tag == target, onClick = null)
                            Text(TranslationService.displayName(tag), Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } }
        )
    }
}
