package app.proxi.ui

import android.app.Application
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.proxi.data.ContactEntity
import app.proxi.data.GroupEntity
import app.proxi.wireless.GroupManager
import app.proxi.data.NotifPrefs
import app.proxi.data.ProxiDatabase
import app.proxi.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class PrivacyViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ProxiDatabase.get(app).chatDao()

    val blocked: StateFlow<List<ContactEntity>> = dao.observeContacts()
        .map { list -> list.filter { it.blocked } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val blockedGroups: StateFlow<List<GroupEntity>> = ProxiDatabase.get(app).groupDao().observeBlocked()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun unblockGroup(groupId: String) {
        viewModelScope.launch(Dispatchers.IO) { GroupManager.unblockGroup(groupId) }
    }

    fun unblock(peerId: String) {
        viewModelScope.launch(Dispatchers.IO) { dao.setBlocked(peerId, false) }
    }

    /** Deletes every conversation and all received and sent media from this phone only. */
    fun clearHistory(onDone: () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                dao.deleteAllMessages()
                val files = getApplication<Application>().filesDir
                listOf("media", "incoming", "outbox").forEach { File(files, it).deleteRecursively() }
            }
            onDone()
        }
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit, vm: PrivacyViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by SettingsStore.flow(context).collectAsStateWithLifecycle(NotifPrefs())
    val blocked by vm.blocked.collectAsStateWithLifecycle()
    val blockedGroups by vm.blockedGroups.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Privacy", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Invisible mode", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = prefs.invisible, onCheckedChange = { scope.launch { SettingsStore.setInvisible(context, it) } })
            }
            Text(
                "While on, PROXI stops advertising this phone and stops accepting new connections, so new people cannot find you. Your conversations, groups and history stay available.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )

            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Send read receipts", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = prefs.readReceipts, onCheckedChange = { scope.launch { SettingsStore.setReadReceipts(context, it) } })
            }
            Text(
                "When on, people see two ticks once you have opened their message. Turn it off if you prefer they do not know.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )

            Text("Blocked users", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            if (blocked.isEmpty()) {
                Text("You have not blocked anyone.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            blocked.forEach { c ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(c.name, Modifier.weight(1f))
                    OutlinedButton(onClick = { vm.unblock(c.peerId) }) { Text("Unblock") }
                }
            }

            Text("Blocked groups", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            if (blockedGroups.isEmpty()) {
                Text("You have not blocked any groups.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            blockedGroups.forEach { g ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(g.name, Modifier.weight(1f))
                    OutlinedButton(onClick = { vm.unblockGroup(g.groupId) }) { Text("Unblock") }
                }
            }

            Text("Message history", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            OutlinedButton(onClick = { confirmClear = true }) { Text("Clear message history") }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all message history?") },
            text = { Text("All messages, pictures and voice messages stored on this device will be deleted. This will not delete anything from other people's devices. Pictures you saved to your gallery are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    vm.clearHistory { Toast.makeText(context, "Message history cleared", Toast.LENGTH_SHORT).show() }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}
