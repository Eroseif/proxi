package app.proxi.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import android.os.SystemClock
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.proxi.crypto.Crypto
import app.proxi.data.ContactEntity
import app.proxi.data.MessageEntity
import app.proxi.data.ProxiDatabase
import app.proxi.data.SettingsStore
import app.proxi.translate.TranslationService
import app.proxi.translate.TranslationUi
import app.proxi.ui.theme.LocalBubbles
import app.proxi.ui.theme.contrastOn
import app.proxi.games.GameCatalog
import app.proxi.wireless.GameManager
import app.proxi.wireless.NearbyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Largest message text (UTF-8 bytes) that fits one encrypted Bluetooth write. */
private const val MAX_TEXT_BYTES = 200

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private fun formatTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)

private fun previewText(m: MessageEntity): String = when (m.kind) {
    1 -> "\uD83D\uDCF7 Photo"
    2 -> "\uD83C\uDFA4 Voice message"
    else -> m.text
}

/** Encrypts a file for sending; returns blob size, blob SHA-256 and the Base64 key. The blob is kept in the outbox until delivered. */
private fun prepareBlob(context: Context, msgId: String, plain: ByteArray): Triple<Int, String, String> {
    val (blob, key) = Crypto.encryptFile(plain)
    val dir = File(context.filesDir, "outbox").apply { mkdirs() }
    File(dir, "$msgId.enc").writeBytes(blob)
    val sha = MessageDigest.getInstance("SHA-256").digest(blob).joinToString("") { "%02x".format(it) }
    return Triple(blob.size, sha, Base64.encodeToString(key, Base64.NO_WRAP))
}

private fun deleteOutbox(context: Context, id: String) {
    runCatching { File(File(context.filesDir, "outbox"), "$id.enc").delete() }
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

data class ConversationRow(val peerId: String, val name: String, val last: MessageEntity, val unread: Int, val favourite: Boolean)
data class MessageHit(val peerId: String, val name: String, val message: MessageEntity)

class MessagesViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ProxiDatabase.get(app).chatDao()
    val query = MutableStateFlow("")

    val rows: StateFlow<List<ConversationRow>> = combine(
        dao.observeLastMessages(), dao.observeContacts(), dao.observeUnread(), query
    ) { last, contacts, unread, q ->
        val needle = q.trim()
        last.map { m ->
            val c = contacts.firstOrNull { it.peerId == m.peerId }
            ConversationRow(
                peerId = m.peerId,
                name = c?.name ?: "Unknown",
                last = m,
                unread = unread.firstOrNull { it.peerId == m.peerId }?.count ?: 0,
                favourite = c?.favourite == true
            )
        }.filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
            .sortedWith(compareByDescending<ConversationRow> { it.favourite }.thenByDescending { it.last.timestamp })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Messages whose text contains the search words (searched on this phone only). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val hits: StateFlow<List<MessageHit>> = query.flatMapLatest { q ->
        val needle = q.trim()
        if (needle.length < 2) flowOf(emptyList())
        else combine(dao.searchMessages(needle), dao.observeContacts()) { msgs, contacts ->
            msgs.mapNotNull { m ->
                val c = contacts.firstOrNull { it.peerId == m.peerId } ?: return@mapNotNull null
                MessageHit(m.peerId, c.name, m)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun deleteConversation(peerId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            deleteFiles(dao.filesForPeer(peerId))
            dao.idsForPeer(peerId).forEach { deleteOutbox(getApplication<Application>(), it) }
            dao.deleteConversation(peerId)
        }
    }
}

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ProxiDatabase.get(app).chatDao()
    private val peer = MutableStateFlow("")
    val error = MutableStateFlow<String?>(null)
    val translation = MutableStateFlow<TranslationUi?>(null)
    private var translateJob: Job? = null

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
                val (blobSize, sha, keyB64) = prepareBlob(context, msgId, data)
                dao.insertMessage(
                    MessageEntity(
                        msgId, peerId, true, "", System.currentTimeMillis(), 0, true,
                        kind = 1, filePath = file.absolutePath, sizeBytes = blobSize, progress = 0, durationMs = 0,
                        sha256 = sha, fileKey = keyB64
                    )
                )
                NearbyManager.pump()
            } catch (e: Exception) {
                error.value = "Could not read that picture"
            }
        }
    }

    fun sendVoice(file: File, durationMs: Int) {
        val peerId = peer.value
        if (peerId.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                val data = file.readBytes()
                val (blobSize, sha, keyB64) = prepareBlob(context, file.nameWithoutExtension, data)
                dao.insertMessage(
                    MessageEntity(
                        file.nameWithoutExtension, peerId, true, "", System.currentTimeMillis(), 0, true,
                        kind = 2, filePath = file.absolutePath, sizeBytes = blobSize, progress = 0,
                        durationMs = durationMs, sha256 = sha, fileKey = keyB64
                    )
                )
                NearbyManager.pump()
            } catch (e: Exception) {
                error.value = "Could not send the voice message"
            }
        }
    }

    fun toggleFavourite() {
        val id = peer.value
        if (id.isEmpty()) return
        val now = contact.value?.favourite == true
        viewModelScope.launch(Dispatchers.IO) { dao.setFavourite(id, !now) }
    }

    fun blockUser(onDone: () -> Unit) {
        val id = peer.value
        if (id.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dao.setBlocked(id, true) }
            onDone()
        }
    }

    /** Delivered messages need an acknowledged request; undelivered ones just disappear here. */
    fun deleteForEveryone(m: MessageEntity) {
        if (m.status == 2 || m.status == 6) {
            viewModelScope.launch(Dispatchers.IO) {
                dao.setStatus(m.id, 5)
                NearbyManager.pump()
            }
        } else {
            deleteMessage(m)
        }
    }

    /** Manual translation of exactly one message; nothing else is translated and the message itself is never changed. */
    fun translate(m: MessageEntity) {
        translateJob?.cancel()
        translation.value = TranslationUi.Loading
        translateJob = viewModelScope.launch {
            val context = getApplication<Application>()
            val prefs = SettingsStore.translationFlow(context).first()
            translation.value = if (!prefs.enabled) {
                TranslationUi.Failed("Translation is turned off. You can turn it on in Settings, Translation.")
            } else {
                TranslationService.translate(context, m.text, prefs.target.ifEmpty { TranslationService.defaultTarget() })
            }
        }
    }

    fun closeTranslation() {
        translateJob?.cancel()
        translation.value = null
    }

    fun markRead() {
        val id = peer.value
        if (id.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val unread = dao.unreadIds(id)
            dao.markRead(id)
            if (unread.isNotEmpty()) NearbyManager.sendReadReceipts(id, unread) // two ticks for them (if receipts are on)
        }
    }

    fun deleteMessage(m: MessageEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            m.filePath?.let { deleteFiles(listOf(it)) }
            deleteOutbox(getApplication<Application>(), m.id)
            dao.deleteMessage(m.id)
        }
    }

    fun deleteConversation() {
        val id = peer.value
        if (id.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            deleteFiles(dao.filesForPeer(id))
            dao.idsForPeer(id).forEach { deleteOutbox(getApplication<Application>(), it) }
            dao.deleteConversation(id)
        }
    }
}

private const val DELETE_TEXT =
    "Messages and media stored on this device will be deleted. This will not delete messages from other participants' devices."

@Composable
fun MessagesTab(onOpenChat: (String) -> Unit, vm: MessagesViewModel = viewModel()) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val hits by vm.hits.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    var toDelete by remember { mutableStateOf<ConversationRow?>(null) }
    val contacts by contactsState()
    var profileFor by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Text("Messages", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 20.dp, bottom = 12.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { vm.query.value = it },
            placeholder = { Text("Search conversations and messages") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (rows.isEmpty() && hits.isEmpty()) {
            Text(
                if (query.isBlank()) "No conversations yet. Open the Nearby tab and tap someone to start chatting." else "Nothing found.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(rows, key = { it.peerId }) { r ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenChat(r.peerId) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ContactAvatar(contacts.firstOrNull { it.peerId == r.peerId }, r.name, 48.dp) { profileFor = r.peerId }
                    Column(Modifier.weight(1f)) {
                        Text((if (r.favourite) "\u2605 " else "") + r.name, style = MaterialTheme.typography.titleMedium)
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
            if (hits.isNotEmpty()) {
                item {
                    Text("Messages matching your search", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                }
                items(hits, key = { "hit-" + it.message.id }) { h ->
                    Column(Modifier.fillMaxWidth().clickable { onOpenChat(h.peerId) }.padding(vertical = 8.dp)) {
                        Text(h.name, style = MaterialTheme.typography.labelLarge)
                        Text(h.message.text, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    profileFor?.let { id -> ProfileDialog(contacts.firstOrNull { it.peerId == id }, "Profile") { profileFor = null } }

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
    // While this chat is open: no notification for it, and clear any existing one.
    DisposableEffect(peerId) {
        NearbyManager.activeChat = peerId
        NotificationManagerCompat.from(context).cancel(peerId.hashCode())
        onDispose { if (NearbyManager.activeChat == peerId) NearbyManager.activeChat = null }
    }
    val messages by vm.messages.collectAsStateWithLifecycle()
    val contact by vm.contact.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val translation by vm.translation.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var previewUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var viewing by remember { mutableStateOf<MessageEntity?>(null) }
    var showSecurity by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    var showEmoji by remember { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val name = contact?.name ?: "Chat"
    val wallpaper = rememberWallpaperModifier()
    var showGames by remember { mutableStateOf(false) }
    val tooLong = input.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES

    val recorder = remember { VoiceRecorder(context) }
    var recording by remember { mutableStateOf(false) }
    var willCancel by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableStateOf(0) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(context, "Microphone permission is needed for voice messages", Toast.LENGTH_SHORT).show()
    }
    val finishRecording: (Boolean) -> Unit = { send ->
        if (recording) {
            recording = false
            willCancel = false
            if (send) {
                val result = recorder.stop()
                if (result != null) vm.sendVoice(result.first, result.second)
                else Toast.makeText(context, "Hold the button longer to record", Toast.LENGTH_SHORT).show()
            } else {
                recorder.cancel()
            }
        }
    }
    val startRecording: () -> Boolean = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            false
        } else if (recorder.start(UUID.randomUUID().toString()) { finishRecording(true) }) {
            VoicePlayer.stop()
            recording = true
            elapsedMs = 0
            true
        } else {
            Toast.makeText(context, "Could not start recording", Toast.LENGTH_SHORT).show()
            false
        }
    }
    LaunchedEffect(recording) {
        if (recording) {
            val t0 = SystemClock.elapsedRealtime()
            while (true) {
                elapsedMs = (SystemClock.elapsedRealtime() - t0).toInt().coerceAtMost(MAX_VOICE_MS)
                delay(100)
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            recorder.cancel()
            VoicePlayer.stop()
        }
    }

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

    Column(Modifier.fillMaxSize().then(wallpaper).keyboardSafe()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            ContactAvatar(contact, name, 40.dp) { showProfile = true }
            Text(name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { showGames = true }) { Icon(Icons.Filled.SportsEsports, "Play a game") }
            IconButton(onClick = { vm.toggleFavourite() }) {
                Icon(if (contact?.favourite == true) Icons.Filled.Star else Icons.Filled.StarBorder, "Favourite")
            }
            IconButton(onClick = { showSecurity = true }) { Icon(Icons.Filled.Lock, "Encryption details") }
            Box {
                IconButton(onClick = { overflow = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                    DropdownMenuItem(text = { Text("Block user") }, onClick = { overflow = false; confirmBlock = true })
                    DropdownMenuItem(text = { Text("Delete conversation") }, onClick = { overflow = false; confirmDelete = true })
                }
            }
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
                    avatarContact = contact,
                    avatarName = name,
                    onAvatar = { showProfile = true },
                    onCopy = { clipboard.setText(AnnotatedString(m.text)) },
                    onDelete = { vm.deleteMessage(m) },
                    onDeleteEveryone = { vm.deleteForEveryone(m) },
                    onTranslate = { vm.translate(m) },
                    onOpenImage = { viewing = m }
                )
            }
        }
        translation?.let { TranslationPanel(it, onClose = { vm.closeTranslation() }) }
        if (showEmoji) EmojiPicker { input += it }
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
            IconButton(enabled = !recording, onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Icon(Icons.Filled.AddPhotoAlternate, "Send picture") }
            IconButton(enabled = !recording, onClick = { showEmoji = !showEmoji }) { Icon(Icons.Filled.EmojiEmotions, "Emoji") }
            if (recording) {
                Row(
                    Modifier.weight(1f).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                    Text("${formatDuration(elapsedMs)} / 0:30")
                    Text(
                        if (willCancel) "Release to cancel" else "\u2190 Slide left to cancel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Message") },
                    maxLines = 4,
                    modifier = Modifier.weight(1f)
                )
            }
            if (input.isBlank() || recording) {
                HoldToRecordButton(
                    recording = recording,
                    onStart = startRecording,
                    onSlide = { willCancel = it },
                    onEnd = { cancelled -> finishRecording(!cancelled) }
                )
            } else {
                IconButton(
                    enabled = !tooLong,
                    onClick = { vm.send(input); input = "" }
                ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
            }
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

    if (showSecurity) {
        fun grouped(id: String) = id.chunked(4).joinToString(" ")
        AlertDialog(
            onDismissRequest = { showSecurity = false },
            title = { Text("End-to-end encrypted") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Messages, pictures and voice messages are encrypted on your phone and can only be read by this person. To be sure you are talking to the right person, compare these codes in person.")
                    Text("Their code:", style = MaterialTheme.typography.labelMedium)
                    Text(grouped(peerId))
                    Text("Your code:", style = MaterialTheme.typography.labelMedium)
                    Text(grouped(NearbyManager.myId))
                }
            },
            confirmButton = { TextButton(onClick = { showSecurity = false }) { Text("Close") } }
        )
    }

    if (showProfile) ProfileDialog(contact, name) { showProfile = false }

    if (showGames) {
        AlertDialog(
            onDismissRequest = { showGames = false },
            title = { Text("Play a game with $name") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    GameCatalog.all.forEach { g ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                showGames = false
                                val reason = GameManager.canPlayWith(peerId)
                                if (reason != null) Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                                else GameManager.invite(peerId, name, g.id)
                            }.padding(vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                GameLogo(g.id, 40.dp)
                                Column {
                                    Text(g.title, style = MaterialTheme.typography.titleMedium)
                                    Text(g.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Text(
                        "Games run over the fast Bluetooth channel, so you both need to be nearby. They are encrypted like your messages.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showGames = false }) { Text("Close") } }
        )
    }

    if (confirmBlock) {
        AlertDialog(
            onDismissRequest = { confirmBlock = false },
            title = { Text("Block this user?") },
            text = { Text("You will not receive their messages and they will not appear in Nearby. You can unblock them in Settings, Privacy.") },
            confirmButton = { TextButton(onClick = { confirmBlock = false; vm.blockUser { onBack() } }) { Text("Block") } },
            dismissButton = { TextButton(onClick = { confirmBlock = false }) { Text("Cancel") } }
        )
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
            Modifier.width(220.dp).size(width = 220.dp, height = 120.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) { Text("Receiving picture... $pct%", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    m: MessageEntity,
    avatarContact: ContactEntity?,
    avatarName: String,
    onAvatar: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onDeleteEveryone: () -> Unit,
    onTranslate: () -> Unit,
    onOpenImage: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val bubbles = LocalBubbles.current
    val bubbleColor = if (m.fromMe) bubbles.sent else bubbles.received
    val textColor = contrastOn(bubbleColor)
    val subColor = textColor.copy(alpha = 0.7f)
    val pct = if (m.sizeBytes > 0) m.progress * 100 / m.sizeBytes else 0
    val statusText = when {
        m.fromMe && m.status == 5 -> "Deleting for everyone... waiting for them to be nearby"
        m.fromMe && (m.status == 2 || m.status == 6) -> ""
        m.fromMe && m.status == 3 -> "Failed"
        m.fromMe && m.kind != 0 && m.progress > 0 -> "Sending $pct%"
        m.fromMe -> "Waiting for them to be nearby"
        m.kind != 0 && m.filePath == null -> "Receiving $pct%"
        else -> ""
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (m.fromMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!m.fromMe) {
            // Their profile circle: tap it to see their profile (works with or without a picture).
            ContactAvatar(avatarContact, avatarName, 32.dp, onAvatar)
            Spacer(Modifier.width(6.dp))
        }
        Surface(
            color = bubbleColor,
            contentColor = textColor,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.widthIn(max = 280.dp).combinedClickable(onClick = {}, onLongClick = { menu = true })
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                when (m.kind) {
                    1 -> ImageContent(m, onOpenImage)
                    2 -> VoiceContent(m)
                    else -> Text(m.text)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTime(m.timestamp) + if (statusText.isNotEmpty()) "  \u00B7  $statusText" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = subColor
                    )
                    // One tick: delivered to their phone. Two blue ticks: they have read it.
                    if (m.fromMe && m.status == 2) {
                        Text("  \u2713", style = MaterialTheme.typography.labelMedium, color = subColor)
                    }
                    if (m.fromMe && m.status == 6) {
                        Text("  \u2713\u2713", style = MaterialTheme.typography.labelMedium, color = Color(0xFF4FC3F7))
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (m.kind == 0) DropdownMenuItem(text = { Text("Copy") }, onClick = { onCopy(); menu = false })
                    if (m.kind == 0) DropdownMenuItem(text = { Text("Translate") }, onClick = { onTranslate(); menu = false })
                    DropdownMenuItem(text = { Text("Delete for me") }, onClick = { onDelete(); menu = false })
                    if (m.fromMe && m.status != 5) {
                        DropdownMenuItem(text = { Text("Delete for everyone") }, onClick = { onDeleteEveryone(); menu = false })
                    }
                }
            }
        }
    }
}
