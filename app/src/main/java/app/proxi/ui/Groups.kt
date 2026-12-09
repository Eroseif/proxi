package app.proxi.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.proxi.data.GroupEntity
import app.proxi.data.GroupMemberEntity
import app.proxi.data.MessageEntity
import app.proxi.data.ProxiDatabase
import app.proxi.data.SettingsStore
import app.proxi.translate.TranslationService
import app.proxi.translate.TranslationUi
import app.proxi.ui.theme.LocalBubbles
import app.proxi.ui.theme.contrastOn
import app.proxi.data.ContactEntity
import app.proxi.wireless.GroupManager
import app.proxi.wireless.NearbyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val MAX_GROUP_TEXT_BYTES = 200
private val groupTimeFmt = DateTimeFormatter.ofPattern("HH:mm")
private fun groupTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(groupTimeFmt)

private const val GROUP_DELETE_TEXT =
    "Messages and media stored on this device will be deleted. This will not delete messages from other participants' devices. You will stay in the group unless you also leave it."

class GroupsViewModel(app: Application) : AndroidViewModel(app) {
    private val db = ProxiDatabase.get(app)
    val query = MutableStateFlow("")

    val groups: StateFlow<List<GroupEntity>> = combine(db.groupDao().observeVisible(), query) { list, q ->
        val needle = q.trim()
        list.filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
            .sortedWith(compareBy<GroupEntity> { it.status != GroupManager.INVITED }.thenByDescending { it.lastActivity })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val unread: StateFlow<Map<String, Int>> = db.chatDao().observeUnread()
        .let { flow -> combine(flow, flowOf(Unit)) { rows, _ -> rows.associate { it.peerId to it.count } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
}

class GroupViewModel(app: Application) : AndroidViewModel(app) {
    private val db = ProxiDatabase.get(app)
    private val id = MutableStateFlow("")
    val translation = MutableStateFlow<TranslationUi?>(null)
    private var translateJob: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val group: StateFlow<GroupEntity?> = id
        .flatMapLatest { if (it.isEmpty()) flowOf(null) else db.groupDao().observeGroup(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val members: StateFlow<List<GroupMemberEntity>> = id
        .flatMapLatest { if (it.isEmpty()) flowOf(emptyList()) else db.groupDao().observeMembers(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = id
        .flatMapLatest { if (it.isEmpty()) flowOf(emptyList()) else db.chatDao().observeChat(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setGroup(groupId: String) {
        id.value = groupId
    }

    private fun run(block: suspend (String) -> Unit) {
        val gid = id.value
        if (gid.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { block(gid) }
    }

    fun send(text: String) = run { GroupManager.sendText(it, text) }
    fun accept() = run { GroupManager.acceptInvite(it) }
    fun decline() = run { GroupManager.declineInvite(it) }
    fun block() = run { GroupManager.blockGroup(it) }
    fun leave() = run { GroupManager.leaveGroup(it) }
    fun close() = run { GroupManager.closeGroup(it) }
    fun forget() = run { GroupManager.forgetGroup(it) }
    fun invite(ids: List<String>) = run { GroupManager.invite(it, ids) }
    fun edit(name: String, description: String, preview: Boolean) = run { GroupManager.editGroup(it, name, description, preview) }
    fun removeMember(peerId: String) = run { GroupManager.removeMember(it, peerId) }
    fun makeAdmin(peerId: String) = run { GroupManager.transferAdmin(it, peerId) }
    fun markRead() = run { db.chatDao().markRead(it) }

    /** Deletes the history (and its saved pictures and voice files) on this phone only; membership is not touched. */
    fun deleteHistory() = run { gid ->
        val chat = db.chatDao()
        chat.filesForPeer(gid).forEach { runCatching { File(it).delete() } }
        chat.deleteConversation(gid)
    }

    fun deleteMessage(m: MessageEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            m.filePath?.let { runCatching { File(it).delete() } }
            db.chatDao().deleteMessage(m.id)
        }
    }

    val error = MutableStateFlow<String?>(null)

    /** Resizes and compresses a picture, then sends it to every member (each gets their own encrypted copy). */
    fun sendImage(uri: Uri) = run { gid ->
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
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val file = File(dir, "${UUID.randomUUID()}.jpg")
            file.writeBytes(data)
            GroupManager.sendMedia(gid, 1, data, file, 0)
        } catch (e: Exception) {
            error.value = "Could not read that picture"
        }
    }

    fun sendVoice(file: File, durationMs: Int) = run { gid ->
        try {
            GroupManager.sendMedia(gid, 2, file.readBytes(), file, durationMs)
        } catch (e: Exception) {
            error.value = "Could not send the voice message"
        }
    }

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
}

// ---------------------------------------------------------------- Groups tab

@Composable
fun GroupsTab(onOpenGroup: (String) -> Unit, onCreate: () -> Unit, vm: GroupsViewModel = viewModel()) {
    val groups by vm.groups.collectAsStateWithLifecycle()
    val unread by vm.unread.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Groups", style = MaterialTheme.typography.headlineSmall)
            Button(onClick = onCreate) { Text("Create group") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { vm.query.value = it },
            placeholder = { Text("Search groups") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (groups.isEmpty()) {
            Text(
                if (query.isBlank()) "No groups yet. Create one and invite people who are nearby." else "Nothing found.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(groups, key = { it.groupId }) { g ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenGroup(g.groupId) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Avatar(null, g.name, 48.dp)
                    Column(Modifier.weight(1f)) {
                        Text(g.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when (g.status) {
                                GroupManager.INVITED -> "Invitation: tap to preview"
                                GroupManager.ACTIVE -> if (g.adminId == NearbyManager.myId) "You are the administrator" else "Member"
                                GroupManager.CLOSED -> "Closed by the administrator"
                                else -> "You are no longer a member"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    val n = unread[g.groupId] ?: 0
                    if (n > 0) {
                        Box(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(n.toString(), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- create group

@Composable
fun CreateGroupScreen(onBack: () -> Unit, onCreated: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val nearby by NearbyManager.users.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var preview by rememberSaveable { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    val candidates = nearby.filter { it.peerId != null && it.name.contains(query.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Create group", style = MaterialTheme.typography.headlineSmall)
        }
        OutlinedTextField(value = name, onValueChange = { if (it.length <= 40) name = it }, label = { Text("Group name (required)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = description, onValueChange = { if (it.length <= 200) description = it }, label = { Text("Description (optional)") }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Let invited people preview recent messages before joining", Modifier.weight(1f))
            Switch(checked = preview, onCheckedChange = { preview = it })
        }
        Text("Invite people nearby", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Search nearby users") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (candidates.isEmpty()) {
            Text("Nobody nearby yet. You can create the group now and invite people later from the group details.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        candidates.forEach { u ->
            val id = u.peerId ?: return@forEach
            Row(Modifier.fillMaxWidth().clickable { if (id in selected) selected.remove(id) else selected.add(id) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = id in selected, onCheckedChange = { if (it) selected.add(id) else selected.remove(id) })
                Text(u.name + (u.age?.let { ", $it" } ?: ""))
            }
        }
        Button(
            enabled = name.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val invitees = selected.toList()
                scope.launch {
                    val gid = withContext(Dispatchers.IO) { GroupManager.createGroup(name, description, preview, invitees) }
                    if (gid != null) onCreated(gid)
                    else Toast.makeText(context, "Could not create the group yet. Try again in a moment.", Toast.LENGTH_SHORT).show()
                }
            }
        ) { Text(if (selected.isEmpty()) "Create group" else "Create group and send ${selected.size} invitation(s)") }
        Text(
            "Invitations are delivered when the invited person is nearby. They see the group details first and only become a member when they press Join Group.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ---------------------------------------------------------------- one group

@Composable
fun GroupScreen(groupId: String, onBack: () -> Unit, onInfo: () -> Unit, vm: GroupViewModel = viewModel()) {
    LaunchedEffect(groupId) { vm.setGroup(groupId) }
    val group by vm.group.collectAsStateWithLifecycle()
    val g = group
    if (g == null) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("This group is not available.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else if (g.status == GroupManager.INVITED) {
        InviteView(g, vm, onBack)
    } else {
        GroupChatView(g, vm, onBack, onInfo)
    }
}

@Composable
private fun InviteView(g: GroupEntity, vm: GroupViewModel, onBack: () -> Unit) {
    val members by vm.members.collectAsStateWithLifecycle()
    var confirmBlock by remember { mutableStateOf(false) }
    val admin = members.firstOrNull { it.peerId == g.adminId }?.name ?: "Unknown"
    val preview = remember(g.previewJson) {
        val out = ArrayList<Triple<String, Long, String>>()
        try {
            val arr = JSONArray(g.previewJson ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Triple(o.optString("s"), o.optLong("ts"), o.optString("tx")))
            }
        } catch (e: Exception) {
            // no preview
        }
        out
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Group invitation", style = MaterialTheme.typography.headlineSmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Avatar(null, g.name, 64.dp)
            Column {
                Text(g.name, style = MaterialTheme.typography.titleLarge)
                Text("Administrator: $admin", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (g.description.isNotBlank()) Text(g.description)
        Text("Members (${members.size})", style = MaterialTheme.typography.titleSmall)
        Text(members.joinToString(", ") { it.name }.ifEmpty { "Only the administrator so far" }, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Text("Conversation preview", style = MaterialTheme.typography.titleSmall)
        if (!g.previewAllowed) {
            Text("The administrator has not allowed previews for this group.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (preview.isEmpty()) {
            Text("No messages yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            preview.forEach { (who, ts, text) ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
                    Text("$who  ·  ${groupTime(ts)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(text)
                }
            }
        }
        Text("Looking at this preview does not make you a member. You only join when you press Join Group.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

        Button(onClick = { vm.accept() }, modifier = Modifier.fillMaxWidth()) { Text("Join Group") }
        OutlinedButton(onClick = { vm.decline(); onBack() }, modifier = Modifier.fillMaxWidth()) { Text("Leave / Decline") }
        TextButton(onClick = { confirmBlock = true }, modifier = Modifier.fillMaxWidth()) { Text("Block Group", color = MaterialTheme.colorScheme.error) }
    }

    if (confirmBlock) {
        AlertDialog(
            onDismissRequest = { confirmBlock = false },
            title = { Text("Block this group?") },
            text = { Text("You will not get more invitations or notifications from it, and it will not come back as an active group. You can unblock it in Settings, Privacy.") },
            confirmButton = { TextButton(onClick = { confirmBlock = false; vm.block(); onBack() }) { Text("Block") } },
            dismissButton = { TextButton(onClick = { confirmBlock = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun GroupChatView(g: GroupEntity, vm: GroupViewModel, onBack: () -> Unit, onInfo: () -> Unit) {
    val context = LocalContext.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val translation by vm.translation.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var showEmoji by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val tooLong = input.toByteArray(Charsets.UTF_8).size > MAX_GROUP_TEXT_BYTES

    var previewUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var viewing by remember { mutableStateOf<MessageEntity?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) previewUri = uri }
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
    DisposableEffect(Unit) { onDispose { recorder.cancel(); VoicePlayer.stop() } }
    val vmError by vm.error.collectAsStateWithLifecycle()
    LaunchedEffect(vmError) {
        vmError?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.error.value = null
        }
    }
    val active = g.status == GroupManager.ACTIVE
    val wallpaper = rememberWallpaperModifier()
    val contacts by contactsState()
    var profileFor by remember { mutableStateOf<String?>(null) }

    DisposableEffect(g.groupId) {
        NearbyManager.activeChat = "g:${g.groupId}"
        NotificationManagerCompat.from(context).cancel("g:${g.groupId}".hashCode())
        onDispose { if (NearbyManager.activeChat == "g:${g.groupId}") NearbyManager.activeChat = null }
    }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
        vm.markRead()
    }

    Column(Modifier.fillMaxSize().then(wallpaper).keyboardSafe()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Avatar(null, g.name, 40.dp)
            Column(Modifier.weight(1f).clickable(onClick = onInfo).padding(start = 12.dp)) {
                Text(g.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${members.count { it.joined }} members", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onInfo) { Icon(Icons.Filled.Info, "Group details") }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(messages, key = { it.id }) { m ->
                GroupBubble(
                    m,
                    senderContact = contacts.firstOrNull { it.peerId == m.senderId },
                    onAvatar = { profileFor = m.senderId },
                    onCopy = { clipboard.setText(AnnotatedString(m.text)) },
                    onTranslate = { vm.translate(m) },
                    onDelete = { vm.deleteMessage(m) },
                    onOpenImage = { viewing = m }
                )
            }
        }
        profileFor?.let { id -> ProfileDialog(contacts.firstOrNull { it.peerId == id }, members.firstOrNull { it.peerId == id }?.name ?: "Member") { profileFor = null } }
        previewUri?.let { uri ->
            val bmp by produceState<Bitmap?>(null, uri) {
                value = withContext(Dispatchers.IO) { runCatching { ImageUtil.decode(context, uri, 800) }.getOrNull() }
            }
            AlertDialog(
                onDismissRequest = { previewUri = null },
                title = { Text("Send this picture to the group?") },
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
                    val fb = full
                    if (fb != null) Image(fb.asImageBitmap(), null, Modifier.weight(1f).fillMaxWidth(), contentScale = ContentScale.Fit)
                }
            }
        }
        translation?.let { TranslationPanel(it, onClose = { vm.closeTranslation() }) }
        if (showEmoji && active) EmojiPicker { input += it }
        if (tooLong) {
            Text("Too long to send over Bluetooth. Please shorten the message.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (active) {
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
                    OutlinedTextField(value = input, onValueChange = { input = it }, placeholder = { Text("Message the group") }, maxLines = 4, modifier = Modifier.weight(1f))
                }
                if (input.isBlank() || recording) {
                    HoldToRecordButton(
                        recording = recording,
                        onStart = startRecording,
                        onSlide = { willCancel = it },
                        onEnd = { cancelled -> finishRecording(!cancelled) }
                    )
                } else {
                    IconButton(enabled = !tooLong, onClick = { vm.send(input); input = "" }) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Send")
                    }
                }
            }
        } else {
            Text(
                if (g.status == GroupManager.CLOSED) "This group was closed by the administrator." else "You are no longer a member of this group.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupBubble(
    m: MessageEntity,
    senderContact: ContactEntity?,
    onAvatar: () -> Unit,
    onCopy: () -> Unit,
    onTranslate: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val bubbles = LocalBubbles.current
    val bubbleColor = if (m.fromMe) bubbles.sent else bubbles.received
    val textColor = contrastOn(bubbleColor)
    val subColor = textColor.copy(alpha = 0.7f)
    val status = when {
        !m.fromMe -> ""
        m.rcptTotal == 0 -> ""
        m.status == 2 -> "Delivered to all"
        else -> "Delivered to ${m.rcptDelivered} of ${m.rcptTotal}"
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (m.fromMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!m.fromMe) {
            ContactAvatar(senderContact, m.senderName ?: "Member", 32.dp, onAvatar)
            Spacer(Modifier.width(6.dp))
        }
        Surface(
            color = bubbleColor,
            contentColor = textColor,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.widthIn(max = 280.dp).combinedClickable(onClick = {}, onLongClick = { menu = true })
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                if (!m.fromMe) Text(m.senderName ?: "Member", style = MaterialTheme.typography.labelMedium, color = subColor)
                when (m.kind) {
                    1 -> ImageContent(m, onOpenImage)
                    2 -> VoiceContent(m)
                    else -> Text(m.text)
                }
                Text(
                    groupTime(m.timestamp) + if (status.isNotEmpty()) "  \u00B7  $status" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = subColor
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (m.kind == 0) DropdownMenuItem(text = { Text("Copy") }, onClick = { onCopy(); menu = false })
                    if (m.kind == 0) DropdownMenuItem(text = { Text("Translate") }, onClick = { onTranslate(); menu = false })
                    DropdownMenuItem(text = { Text("Delete for me") }, onClick = { onDelete(); menu = false })
                }
            }
        }
    }
}

// ---------------------------------------------------------------- group details and administration

@Composable
fun GroupInfoScreen(groupId: String, onBack: () -> Unit, onLeftOrDeleted: () -> Unit, vm: GroupViewModel = viewModel()) {
    LaunchedEffect(groupId) { vm.setGroup(groupId) }
    val group by vm.group.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val nearby by NearbyManager.users.collectAsStateWithLifecycle()
    val g = group
    var editing by remember { mutableStateOf(false) }
    val contacts by contactsState()
    var profileFor by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }

    if (g == null) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("This group is not available.")
        }
        return
    }
    val me = NearbyManager.myId
    val isAdmin = g.adminId == me && g.status == GroupManager.ACTIVE
    val active = g.status == GroupManager.ACTIVE

    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Group details", style = MaterialTheme.typography.headlineSmall)
        }
        Text(g.name, style = MaterialTheme.typography.titleLarge)
        if (g.description.isNotBlank()) Text(g.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (g.previewAllowed) "Invited people can preview recent messages." else "Previews are off for invited people.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (isAdmin) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { editing = true }) { Text("Edit group") }
                OutlinedButton(onClick = { adding = true }) { Text("Add people") }
            }
        }

        Text("Members", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        members.forEach { m ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ContactAvatar(contacts.firstOrNull { it.peerId == m.peerId }, m.name, 36.dp) { profileFor = m.peerId }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.name + if (m.peerId == me) " (you)" else "")
                    val tag = when {
                        m.peerId == g.adminId -> "Administrator"
                        !m.joined -> "Invited, not joined yet"
                        else -> ""
                    }
                    if (tag.isNotEmpty()) Text(tag, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (isAdmin && m.peerId != me) {
                    if (m.joined) TextButton(onClick = { vm.makeAdmin(m.peerId) }) { Text("Make admin") }
                    TextButton(onClick = { vm.removeMember(m.peerId) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
            }
        }

        Text("Actions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        OutlinedButton(onClick = { confirm = "history" }, modifier = Modifier.fillMaxWidth()) { Text("Delete conversation history from my device") }
        if (active) {
            OutlinedButton(onClick = { confirm = "leave" }, modifier = Modifier.fillMaxWidth()) { Text("Leave group") }
        }
        OutlinedButton(onClick = { confirm = "block" }, modifier = Modifier.fillMaxWidth()) { Text("Block group") }
        if (isAdmin) {
            OutlinedButton(onClick = { confirm = "close" }, modifier = Modifier.fillMaxWidth()) { Text("Close group for everyone") }
        }
        if (!active) {
            OutlinedButton(onClick = { confirm = "forget" }, modifier = Modifier.fillMaxWidth()) { Text("Remove this group from my list") }
        }
        Text(
            "Deleting history, leaving and blocking are separate actions. Leaving needs nobody's approval and keeps your local history until you delete it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    profileFor?.let { id -> ProfileDialog(contacts.firstOrNull { it.peerId == id }, members.firstOrNull { it.peerId == id }?.name ?: "Member") { profileFor = null } }

    if (editing) {
        var name by remember { mutableStateOf(g.name) }
        var desc by remember { mutableStateOf(g.description) }
        var preview by remember { mutableStateOf(g.previewAllowed) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Edit group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { if (it.length <= 40) name = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(value = desc, onValueChange = { if (it.length <= 200) desc = it }, label = { Text("Description") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Allow previews", Modifier.weight(1f))
                        Switch(checked = preview, onCheckedChange = { preview = it })
                    }
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.edit(name, desc, preview); editing = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
        )
    }

    if (adding) {
        val candidates = nearby.filter { u -> u.peerId != null && members.none { it.peerId == u.peerId && it.joined } }
        AlertDialog(
            onDismissRequest = { adding = false; selected.clear() },
            title = { Text("Invite people nearby") },
            text = {
                Column {
                    if (candidates.isEmpty()) Text("Nobody new is nearby right now.")
                    candidates.forEach { u ->
                        val id = u.peerId ?: return@forEach
                        Row(Modifier.fillMaxWidth().clickable { if (id in selected) selected.remove(id) else selected.add(id) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = id in selected, onCheckedChange = { if (it) selected.add(id) else selected.remove(id) })
                            Text(u.name)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = selected.isNotEmpty(), onClick = { vm.invite(selected.toList()); selected.clear(); adding = false }) { Text("Send invitations") }
            },
            dismissButton = { TextButton(onClick = { adding = false; selected.clear() }) { Text("Cancel") } }
        )
    }

    if (confirm.isNotEmpty()) {
        val (title, body, label) = when (confirm) {
            "history" -> Triple("Delete this conversation?", GROUP_DELETE_TEXT, "Delete")
            "leave" -> Triple("Leave this group?", "You will stop receiving its messages. You can keep your local history. Nobody needs to approve this.", "Leave")
            "block" -> Triple("Block this group?", "You will leave the group and stop getting invitations and notifications from it. You can unblock it in Settings, Privacy.", "Block")
            "close" -> Triple("Close this group?", "Every member will be told the group is closed and nobody can post any more.", "Close group")
            else -> Triple("Remove this group?", "It disappears from your list together with its history on this device.", "Remove")
        }
        AlertDialog(
            onDismissRequest = { confirm = "" },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = {
                    when (confirm) {
                        "history" -> vm.deleteHistory()
                        "leave" -> vm.leave()
                        "block" -> { vm.block(); onLeftOrDeleted() }
                        "close" -> vm.close()
                        "forget" -> { vm.forget(); onLeftOrDeleted() }
                    }
                    confirm = ""
                }) { Text(label) }
            },
            dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Cancel") } }
        )
    }
}
