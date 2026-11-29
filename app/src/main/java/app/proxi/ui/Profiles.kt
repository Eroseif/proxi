package app.proxi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.data.ContactEntity
import app.proxi.data.ProxiDatabase

/** All people we have met, kept up to date (names, ages and pictures they chose to share). */
@Composable
fun contactsState(): State<List<ContactEntity>> {
    val context = LocalContext.current
    val flow = remember { ProxiDatabase.get(context).chatDao().observeContacts() }
    return flow.collectAsStateWithLifecycle(emptyList())
}

/** A person's picture (or their initial). Tapping it opens their profile. */
@Composable
fun ContactAvatar(contact: ContactEntity?, name: String, size: Dp, onClick: () -> Unit) {
    val bmp by rememberProfileBitmap(contact?.picturePath)
    Avatar(bmp, name, size, Modifier.clickable(onClick = onClick))
}

@Composable
fun ProfileDialog(contact: ContactEntity?, fallbackName: String, onDismiss: () -> Unit) {
    val bmp by rememberProfileBitmap(contact?.picturePath)
    val name = contact?.name ?: fallbackName
    val age = contact?.age
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(bmp, name, 160.dp)
                Text(if (age != null) "Age: $age" else "Age not shared")
                if (contact?.picturePath == null) {
                    Text("No profile picture shared", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
