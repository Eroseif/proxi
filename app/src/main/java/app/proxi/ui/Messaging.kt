package app.proxi.ui

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.proxi.data.ContactEntity
import app.proxi.data.MessageEntity
import app.proxi.data.ProxiDatabase
import app.proxi.ui.theme.BubbleGrey
import app.proxi.wireless.NearbyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Largest message text (UTF-8 bytes) that fits one Bluetooth write. */
private const val MAX_TEXT_BYTES = 380

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private fun formatTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)

private fun previewText(m: MessageEntity): String = when (m.kind) {
    1 -> "\uD83D\uDCF7 Photo"
    2 -> "\uD83C\uDFA4 Voice message"
    else -> m.text
}

private fun deleteFiles(paths: List<String>) {
    paths.forEach { runCatching { File(it).delete() } }
}

private fun saveToGallery(context: Context, path: String): Boolean {
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "PROXI_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PROXI")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            File(path).inputStream().use { it.copyTo(out) }
        }
        true
    } catch (e: Exception) {
        false
    }
}

data class ConversationRow(val peerId: String, val name: String, val last: MessageEntity, val unread: Int)

class MessagesViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ProxiDatabase.get(app).chatDao()

    val rows: StateFlow<List<ConversationRow>> = combine(
        dao.observeLastMessages(), dao.observeContacts(), dao.observeUnread()
    ) { last, contacts, unread ->
        last.map { m ->
            ConversationRow(
                peerId = m.peerId,
                name = contacts.firstOrNull { it.peerId == m.peerId }?.name ?: "Unknown",
                last = m,
                unread = unread.firstOrNull { it.peerId == m.peerId }?.count ?: 0
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun deleteConversation(peerId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            deleteFiles(dao.filesForPeer(peerId))
            dao.deleteConversation(peerId)
        }
    }
}

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ProxiDatabase.get(app).chatDao()
    private val peer = MutableStateFlow("")
    val error = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = peer
        .flatMapLatest { if (it.isEmpty()) flowOf(emptyList()) else dao.observeChat(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val contact: StateFlow<ContactEntity?> = combine(peer, dao.observeContacts()) { id, list ->
        list.firstOrNull { it.peerId == id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setPeer(id: String) {
        peer.value = id
    }

    fun send(text: String) {
        val t = text.trim()
        val id = peer.value
        if (t.isEmpty() || id.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            dao.insertMessage(MessageEntity(UUID.randomUUID().toString(), id, true, t, System.currentTimeMillis(), 0, true))
            NearbyManager.pump()
        }
    }

    /** Resizes to at most 1024 px and compresses so the picture crosses the Bluetooth link in seconds. */
    fun sendImage(uri: Uri) {
        val peerId = peer.value
        if (peerId.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            try {
                val bmp = ImageUtil.decode(context, uri, 1024)
                var quality = 80
                var data = ByteArray(0)
                do {
                    val out = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    data = out.toByteArray()
                    quality -= 10
                } while (data.size > 600_000 && quality >= 30)
                val msgId = UUID.randomUUID().toString()
                val dir = File(context.filesDir, "media").apply { mkdirs() }
                val file = File(dir, "$msgId.jpg")
                file.writeBytes(data)
                val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
                dao.insertMessage(
                    MessageEntity(
                        msgId, peerId, true, "", System.currentTimeMillis(), 0, true,
                        kind = 1, filePath = file.absolutePath, sizeBytes = data.size, progress = 0, durationMs = 0, sha256 = sha
                    )
                )
                NearbyManager.pump()
            } catch (e: Exception) {
                error.value = "Could not read that picture"
            }
        }
    }

    fun markRead() {
        val id = peer.value
        if (id.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { dao.markRead(id) }
    }

    fun deleteMessage(m: MessageEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            m.filePath?.let { deleteFiles(listOf(it)) }
            dao.deleteMessage(m.id)
        }
    }

    fun deleteConversation() {
        val id = peer.value
        if (id.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            deleteFiles(dao.filesForPeer(id))
            dao.deleteConversation(id)
        }
    }
}

private const val DELETE_TEXT =
    "Messages and media stored on this device will be deleted. This will not delete messages from other participants' devices."

@Composable
fun MessagesTab(onOpenChat: (String) -> Unit, vm: MessagesViewModel = viewModel()) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    var toDelete by remember { mutableStateOf<ConversationRow?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Text("Messages", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 20.dp, bottom = 12.dp))
        if (rows.isEmpty()) {
            Text(
                "No conversations yet. Open the Nearby tab and tap someone to start chatting.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(rows, key = { it.peerId }) { r ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenChat(r.peerId) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Avatar(null, r.name, 48.dp)
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            (if (r.last.fromMe) "You: " else "") + previewText(r.last),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(formatTime(r.last.timestamp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (r.unread > 0) {
                            Box(
                                Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 8.dp, vertical = 2.dp)
                            ) { Text(r.unread.toString(), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    IconButton(onClick = { toDelete = r }) { Icon(Icons.Filled.Delete, "Delete conversation") }
                }
            }
        }
    }

    toDelete?.let { r ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete this conversation?") },
            text = { Text(DELETE_TEXT) },
            confirmButton = { TextButton(onClick = { vm.deleteConversation(r.peerId); toDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun ChatScreen(peerId: String, onBack: () -> Unit, vm: ChatViewModel = viewModel()) {
    LaunchedEffect(peerId) { vm.setPeer(peerId) }
    val context = LocalContext.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val contact by vm.contact.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var previewUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var viewing by remember { mutableStateOf<MessageEntity?>(null) }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val name = contact?.name ?: "Chat"
    val tooLong = input.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) previewUri = uri
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
        vm.markRead()
    }
    LaunchedEffect(error) {
        error?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.error.value = null
        }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Avatar(null, name, 40.dp)
            Text(name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete conversation") }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(messages, key = { it.id }) { m ->
                MessageBubble(
                    m,
                    onCopy = { clipboard.setText(AnnotatedString(m.text)) },
                    onDelete = { vm.deleteMessage(m) },
                    onOpenImage = { viewing = m }
                )
            }
        }
        if (tooLong) {
            Text(
                "Too long to send over Bluetooth. Please shorten the message.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Icon(Icons.Filled.AddPhotoAlternate, "Send picture") }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Message") },
                maxLines = 4,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                enabled = input.isNotBlank() && !tooLong,
                onClick = { vm.send(input); input = "" }
            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }

    previewUri?.let { uri ->
        val bmp by produceState<Bitmap?>(null, uri) {
            value = withContext(Dispatchers.IO) { runCatching { ImageUtil.decode(context, uri, 800) }.getOrNull() }
        }
        AlertDialog(
            onDismissRequest = { previewUri = null },
            title = { Text("Send this picture?") },
            text = {
                val b = bmp
                if (b != null) {
                    Image(
                        b.asImageBitmap(), null,
                        Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text("Loading preview...")
                }
            },
            confirmButton = { TextButton(onClick = { vm.sendImage(uri); previewUri = null }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { previewUri = null }) { Text("Cancel") } }
        )
    }

    viewing?.let { m ->
        Dialog(onDismissRequest = { viewing = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewing = null }) { Text("Close") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        val ok = m.filePath?.let { saveToGallery(context, it) } == true
                        Toast.makeText(context, if (ok) "Saved to Pictures/PROXI" else "Could not save", Toast.LENGTH_SHORT).show()
                    }) { Text("Save to gallery") }
                }
                val path = m.filePath
                val full by produceState<Bitmap?>(null, path) {
                    value = if (path == null) null else withContext(Dispatchers.IO) {
                        runCatching { ImageUtil.decode(context, Uri.fromFile(File(path)), 2048) }.getOrNull()
                    }
                }
                val b = full
                if (b != null) {
                    Image(b.asImageBitmap(), null, Modifier.weight(1f).fillMaxWidth(), contentScale = ContentScale.Fit)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this conversation?") },
            text = { Text(DELETE_TEXT) },
            confirmButton = {
                TextButton(onClick = { vm.deleteConversation(); confirmDelete = false; onBack() }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ImageContent(m: MessageEntity, onOpen: () -> Unit) {
    val context = LocalContext.current
    val path = m.filePath
    val bmp by produceState<Bitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching { ImageUtil.decode(context, Uri.fromFile(File(path)), 600) }.getOrNull()
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            b.asImageBitmap(), "Picture",
            Modifier.width(220.dp).heightIn(max = 300.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpen),
            contentScale = ContentScale.FillWidth
        )
    } else {
        val pct = if (m.sizeBytes > 0) m.progress * 100 / m.sizeBytes else 0
        Box(
            Modifier.width(220.dp).size(width = 220.dp, height = 120.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1A1A1A)),
            contentAlignment = Alignment.Center
        ) { Text("Receiving picture... $pct%", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(m: MessageEntity, onCopy: () -> Unit, onDelete: () -> Unit, onOpenImage: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val pct = if (m.sizeBytes > 0) m.progress * 100 / m.sizeBytes else 0
    val statusText = when {
        m.fromMe && m.status == 2 -> "Delivered"
        m.fromMe && m.status == 3 -> "Failed"
        m.fromMe && m.kind != 0 && m.progress > 0 -> "Sending $pct%"
        m.fromMe -> "Waiting for them to be nearby"
        m.kind != 0 && m.filePath == null -> "Receiving $pct%"
        else -> ""
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.fromMe) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(if (m.fromMe) Color(0xFF3A3A3A) else BubbleGrey)
                .combinedClickable(onClick = {}, onLongClick = { menu = true })
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            when (m.kind) {
                1 -> ImageContent(m, onOpenImage)
                2 -> Text("\uD83C\uDFA4 Voice message")
                else -> Text(m.text)
            }
            Text(
                formatTime(m.timestamp) + if (statusText.isNotEmpty()) "  ·  $statusText" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (m.kind == 0) DropdownMenuItem(text = { Text("Copy") }, onClick = { onCopy(); menu = false })
                DropdownMenuItem(text = { Text("Delete for me") }, onClick = { onDelete(); menu = false })
            }
        }
    }
}
