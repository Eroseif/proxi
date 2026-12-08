package app.proxi.wireless

import android.util.Base64
import app.proxi.crypto.Crypto
import app.proxi.data.ChatDao
import app.proxi.data.GroupDao
import app.proxi.data.GroupEntity
import app.proxi.data.GroupMemberEntity
import app.proxi.data.GroupOutboxEntity
import app.proxi.data.MessageEntity
import app.proxi.data.ProxiDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Groups without a server. The administrator owns the member list and publishes it as numbered versions.
 * Every group message is sent to each member separately, end-to-end encrypted to that member's key, so a
 * removed member simply stops receiving and cannot read anything sent afterwards (no shared key to rotate).
 * Anything for a member who is not nearby waits in a queue on the sender's phone and is delivered when they meet.
 * Control messages (invitations, joins, member updates) travel as small hidden encrypted files (kind 3).
 * All calls here must run off the main thread.
 */
object GroupManager {
    const val ACTIVE = 1
    const val INVITED = 0
    const val LEFT = 2
    const val BLOCKED = 3
    const val CLOSED = 4

    private fun db() = ProxiDatabase.get(NearbyManager.context!!)
    private fun gd(): GroupDao = db().groupDao()
    private fun chat(): ChatDao = db().chatDao()
    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private val myId: String get() = NearbyManager.myId

    // ---------------- queueing ----------------

    /** Encrypts [json] into a hidden file for [recipientId]; the normal sender delivers it when they are nearby. */
    private suspend fun queueControl(recipientId: String, json: JSONObject) {
        val context = NearbyManager.context ?: return
        val (blob, key) = Crypto.encryptFile(json.toString().toByteArray(Charsets.UTF_8))
        val id = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "outbox").apply { mkdirs() }
        File(dir, "$id.enc").writeBytes(blob)
        val sha = MessageDigest.getInstance("SHA-256").digest(blob).joinToString("") { "%02x".format(it) }
        chat().insertMessage(
            MessageEntity(
                id, recipientId, true, "", System.currentTimeMillis(), 0, true,
                kind = 3, sizeBytes = blob.size, sha256 = sha, fileKey = b64(key)
            )
        )
    }

    private fun membersJson(list: List<GroupMemberEntity>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("i", it.peerId).put("n", it.name).put("k", it.pubKey).put("o", it.joinOrder)) }
    }

    private fun parseMembers(groupId: String, arr: JSONArray?): List<GroupMemberEntity> {
        val out = ArrayList<GroupMemberEntity>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("i")
            val key = o.optString("k")
            if (id.isEmpty() || key.isEmpty()) continue
            out.add(GroupMemberEntity(groupId, id, o.optString("n").take(30), key, true, o.optInt("o")))
        }
        return out
    }

    private fun stateJson(type: String, g: GroupEntity, joined: List<GroupMemberEntity>) = JSONObject()
        .put("t", type).put("g", g.groupId).put("v", g.version).put("n", g.name).put("d", g.description)
        .put("a", g.adminId).put("p", g.previewAllowed).put("m", membersJson(joined))

    private suspend fun broadcastUpdate(g: GroupEntity) {
        val joined = gd().members(g.groupId).filter { it.joined }
        joined.filter { it.peerId != myId }.forEach { queueControl(it.peerId, stateJson("update", g, joined)) }
        NearbyManager.pump()
    }

    // ---------------- creating and inviting ----------------

    suspend fun createGroup(name: String, description: String, previewAllowed: Boolean, invitees: List<String>): String? {
        val me = NearbyManager.identity ?: return null
        val gid = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        gd().upsertGroup(GroupEntity(gid, name.trim().take(40), description.trim().take(200), me.id, previewAllowed, ACTIVE, 1, now, now))
        gd().upsertMember(GroupMemberEntity(gid, me.id, NearbyManager.displayName, b64(me.pub), true, 0))
        invite(gid, invitees)
        return gid
    }

    suspend fun invite(groupId: String, peerIds: List<String>) {
        val g = gd().group(groupId) ?: return
        if (g.adminId != myId || g.status != ACTIVE) return
        var members = gd().members(groupId)
        var order = (members.maxOfOrNull { it.joinOrder } ?: 0) + 1
        for (pid in peerIds) {
            if (members.any { it.peerId == pid && it.joined }) continue
            val contact = chat().contact(pid) ?: continue
            val key = contact.publicKey ?: continue
            val existing = members.firstOrNull { it.peerId == pid }
            gd().upsertMember(GroupMemberEntity(groupId, pid, contact.name, key, false, existing?.joinOrder ?: order++))
            members = gd().members(groupId)
            val joined = members.filter { it.joined }
            val json = stateJson("invite", g, joined)
            if (g.previewAllowed) {
                val preview = JSONArray()
                chat().lastTexts(groupId, 5).reversed().forEach { m ->
                    preview.put(JSONObject().put("s", m.senderName ?: NearbyManager.displayName).put("ts", m.timestamp).put("tx", m.text))
                }
                json.put("pv", preview)
            }
            queueControl(pid, json)
        }
        NearbyManager.pump()
    }

    // ---------------- joining, declining, leaving, blocking ----------------

    suspend fun acceptInvite(groupId: String) {
        val g = gd().group(groupId) ?: return
        if (g.status != INVITED) return
        val me = NearbyManager.identity ?: return
        gd().setStatus(groupId, ACTIVE)
        gd().upsertMember(GroupMemberEntity(groupId, me.id, NearbyManager.displayName, b64(me.pub), true, 999))
        gd().touch(groupId, System.currentTimeMillis())
        queueControl(g.adminId, JSONObject().put("t", "join").put("g", groupId))
        NearbyManager.pump()
    }

    suspend fun declineInvite(groupId: String) {
        val g = gd().group(groupId) ?: return
        if (g.status != INVITED) return
        gd().setStatus(groupId, LEFT)
        queueControl(g.adminId, JSONObject().put("t", "decline").put("g", groupId))
        NearbyManager.pump()
    }

    /** Leaving needs no approval. If the administrator leaves, the member who joined earliest becomes administrator. */
    suspend fun leaveGroup(groupId: String) {
        val g = gd().group(groupId) ?: return
        if (g.status != ACTIVE) return
        if (g.adminId == myId) {
            val others = gd().members(groupId).filter { it.joined && it.peerId != myId }
            if (others.isEmpty()) {
                gd().setStatus(groupId, CLOSED)
                return
            }
            val next = g.copy(adminId = others.first().peerId, version = g.version + 1)
            gd().upsertGroup(next)
            gd().removeMember(groupId, myId)
            others.forEach { queueControl(it.peerId, stateJson("update", next, others)) }
        } else {
            queueControl(g.adminId, JSONObject().put("t", "leave").put("g", groupId))
        }
        gd().setStatus(groupId, LEFT)
        NearbyManager.pump()
    }

    /** Blocking is separate from blocking a person: no more invitations or notifications from this group. */
    suspend fun blockGroup(groupId: String) {
        val g = gd().group(groupId) ?: return
        if (g.status == ACTIVE) leaveGroup(groupId)
        gd().setStatus(groupId, BLOCKED)
    }

    suspend fun unblockGroup(groupId: String) {
        gd().setStatus(groupId, LEFT)
    }

    /** Removes an inactive group from the list (local only). */
    suspend fun forgetGroup(groupId: String) {
        val g = gd().group(groupId) ?: return
        if (g.status == ACTIVE) return
        chat().filesForPeer(groupId).forEach { runCatching { File(it).delete() } }
        chat().deleteConversation(groupId)
        gd().clearMembers(groupId)
        gd().deleteGroup(groupId)
    }

    // ---------------- administration ----------------

    suspend fun editGroup(groupId: String, name: String, description: String, previewAllowed: Boolean) {
        val g = gd().group(groupId) ?: return
        if (g.adminId != myId || g.status != ACTIVE) return
        val next = g.copy(name = name.trim().take(40).ifEmpty { g.name }, description = description.trim().take(200), previewAllowed = previewAllowed, version = g.version + 1)
        gd().upsertGroup(next)
        broadcastUpdate(next)
    }

    suspend fun removeMember(groupId: String, peerId: String) {
        val g = gd().group(groupId) ?: return
        if (g.adminId != myId || g.status != ACTIVE || peerId == myId) return
        gd().removeMember(groupId, peerId)
        dropQueuedFor(groupId, peerId)
        val next = g.copy(version = g.version + 1)
        gd().upsertGroup(next)
        queueControl(peerId, JSONObject().put("t", "removed").put("g", groupId))
        broadcastUpdate(next)
    }

    suspend fun transferAdmin(groupId: String, newAdminId: String) {
        val g = gd().group(groupId) ?: return
        if (g.adminId != myId || g.status != ACTIVE) return
        if (gd().members(groupId).none { it.peerId == newAdminId && it.joined }) return
        val next = g.copy(adminId = newAdminId, version = g.version + 1)
        gd().upsertGroup(next)
        broadcastUpdate(next)
    }

    suspend fun closeGroup(groupId: String) {
        val g = gd().group(groupId) ?: return
        if (g.adminId != myId || g.status != ACTIVE) return
        gd().members(groupId).filter { it.joined && it.peerId != myId }.forEach {
            queueControl(it.peerId, JSONObject().put("t", "close").put("g", groupId))
        }
        gd().setStatus(groupId, CLOSED)
        NearbyManager.pump()
    }

    /** Messages still waiting for someone who is no longer a member no longer count towards "delivered to all". */
    private suspend fun dropQueuedFor(groupId: String, recipientId: String) {
        val context = NearbyManager.context
        chat().carriersFor(groupId, recipientId).forEach { c ->
            if (context != null) runCatching { File(File(context.filesDir, "outbox"), "${c.id}.enc").delete() }
            chat().dropRecipient(c.text)
            chat().markAllDelivered(c.text)
            chat().deleteMessage(c.id)
        }
        gd().outboxFor(groupId, recipientId).forEach { o ->
            gd().deleteOutbox(o.id)
            chat().dropRecipient(o.messageId)
            chat().markAllDelivered(o.messageId)
        }
    }

    // ---------------- sending messages ----------------

    suspend fun sendText(groupId: String, text: String) {
        val g = gd().group(groupId) ?: return
        if (g.status != ACTIVE) return
        val t = text.trim()
        if (t.isEmpty()) return
        val others = gd().members(groupId).filter { it.joined && it.peerId != myId }
        val msgId = UUID.randomUUID().toString()
        val ts = System.currentTimeMillis()
        chat().insertMessage(
            MessageEntity(
                msgId, groupId, true, t, ts, if (others.isEmpty()) 2 else 0, true,
                rcptTotal = others.size, rcptDelivered = 0
            )
        )
        others.forEach {
            gd().addOutbox(GroupOutboxEntity(messageId = msgId, groupId = groupId, recipientId = it.peerId, plaintext = "G\n$groupId\n$msgId\n$ts\n$t"))
        }
        gd().touch(groupId, ts)
        NearbyManager.pump()
    }

    /**
     * Sends a picture (kind 1) or voice message (kind 2) to the whole group. The file is encrypted once; every other
     * member gets their own hidden copy to deliver, sealed to their key, so each one is delivered when that member
     * is reachable and counted in "Delivered to X of Y".
     */
    suspend fun sendMedia(groupId: String, kind: Int, plain: ByteArray, plainFile: File, durationMs: Int) {
        val context = NearbyManager.context ?: return
        val g = gd().group(groupId) ?: return
        if (g.status != ACTIVE) return
        val others = gd().members(groupId).filter { it.joined && it.peerId != myId }
        val msgId = UUID.randomUUID().toString()
        val ts = System.currentTimeMillis()
        val (blob, key) = Crypto.encryptFile(plain)
        val sha = MessageDigest.getInstance("SHA-256").digest(blob).joinToString("") { "%02x".format(it) }
        val keyB64 = b64(key)
        chat().insertMessage(
            MessageEntity(
                msgId, groupId, true, "", ts, if (others.isEmpty()) 2 else 0, true,
                kind = kind, filePath = plainFile.absolutePath, sizeBytes = blob.size, progress = 0, durationMs = durationMs,
                sha256 = sha, fileKey = keyB64, rcptTotal = others.size
            )
        )
        val dir = File(context.filesDir, "outbox").apply { mkdirs() }
        others.forEach { m ->
            val carrierId = UUID.randomUUID().toString()
            File(dir, "$carrierId.enc").writeBytes(blob)
            chat().insertMessage(
                MessageEntity(
                    carrierId, m.peerId, true, msgId, ts, 0, true,
                    kind = kind + 10, sizeBytes = blob.size, durationMs = durationMs, sha256 = sha, fileKey = keyB64, senderId = groupId
                )
            )
        }
        gd().touch(groupId, ts)
        NearbyManager.pump()
    }

    // ---------------- receiving ----------------

    /** Called on a Bluetooth thread with an authenticated group message. Returns true only once it is stored. */
    fun receiveGroupTextBlocking(plain: String, opened: Crypto.Opened): Boolean = try {
        runBlocking { receiveGroupText(plain, opened) }
    } catch (e: Exception) {
        false
    }

    private suspend fun receiveGroupText(plain: String, opened: Crypto.Opened): Boolean {
        val p = plain.split("\n", limit = 5)
        if (p.size < 5 || p[4].length > 1000) return false
        val gid = p[1]
        val msgId = p[2]
        if (msgId.isBlank() || msgId.length > 64) return false
        val ts = p[3].toLongOrNull() ?: System.currentTimeMillis()
        val g = gd().group(gid) ?: return false
        if (g.status != ACTIVE) return false
        if (NearbyManager.isBlocked(opened.senderId)) return false
        val member = gd().members(gid).firstOrNull { it.peerId == opened.senderId && it.joined } ?: return false
        val rowId = chat().insertMessage(
            MessageEntity(msgId, gid, false, p[4], ts, 2, false, senderId = member.peerId, senderName = member.name)
        )
        if (rowId != -1L) {
            gd().touch(gid, ts)
            NearbyManager.notifyIncoming("g:$gid", g.name, "${member.name}: ${p[4]}")
        }
        return true
    }

    /** Handles a decrypted control message from [senderId] (already authenticated). */
    suspend fun handleControl(senderId: String, text: String) {
        val j = try { JSONObject(text) } catch (e: Exception) { return }
        val gid = j.optString("g")
        if (gid.isEmpty()) return
        when (j.optString("t")) {
            "invite" -> onInvite(senderId, gid, j)
            "join" -> onJoin(senderId, gid)
            "decline" -> onDecline(senderId, gid)
            "leave" -> onLeave(senderId, gid)
            "update" -> onUpdate(senderId, gid, j)
            "removed" -> onRemoved(senderId, gid)
            "close" -> onClose(senderId, gid)
        }
    }

    private suspend fun onInvite(sender: String, gid: String, j: JSONObject) {
        if (j.optString("a") != sender) return // only the administrator can invite
        val existing = gd().group(gid)
        if (existing != null && (existing.status == BLOCKED || existing.status == ACTIVE)) return
        val now = System.currentTimeMillis()
        gd().upsertGroup(
            GroupEntity(
                gid, j.optString("n").take(40), j.optString("d").take(200), sender, j.optBoolean("p", true),
                INVITED, j.optInt("v"), now, now, j.optJSONArray("pv")?.toString()
            )
        )
        gd().clearMembers(gid)
        parseMembers(gid, j.optJSONArray("m")).forEach { gd().upsertMember(it) }
        NearbyManager.notifyIncoming("g:$gid", "Group invitation", "You were invited to ${j.optString("n")}")
    }

    private suspend fun onJoin(sender: String, gid: String) {
        val g = gd().group(gid) ?: return
        if (g.adminId != myId || g.status != ACTIVE) return
        val members = gd().members(gid)
        val member = members.firstOrNull { it.peerId == sender } ?: return // only invited people can join
        if (member.joined) return
        val order = (members.maxOfOrNull { it.joinOrder } ?: 0) + 1
        gd().upsertMember(member.copy(joined = true, joinOrder = order))
        val next = g.copy(version = g.version + 1)
        gd().upsertGroup(next)
        broadcastUpdate(next)
    }

    private suspend fun onDecline(sender: String, gid: String) {
        val g = gd().group(gid) ?: return
        if (g.adminId != myId) return
        val member = gd().members(gid).firstOrNull { it.peerId == sender } ?: return
        if (!member.joined) gd().removeMember(gid, sender)
    }

    private suspend fun onLeave(sender: String, gid: String) {
        val g = gd().group(gid) ?: return
        if (g.adminId != myId || g.status != ACTIVE) return
        val member = gd().members(gid).firstOrNull { it.peerId == sender } ?: return
        gd().removeMember(gid, sender)
        dropQueuedFor(gid, sender)
        if (member.joined) {
            val next = g.copy(version = g.version + 1)
            gd().upsertGroup(next)
            broadcastUpdate(next)
        }
    }

    private suspend fun onUpdate(sender: String, gid: String, j: JSONObject) {
        val g = gd().group(gid) ?: return
        if (sender != g.adminId) return // only the current administrator can change a group
        val version = j.optInt("v")
        if (version <= g.version) return
        val newMembers = parseMembers(gid, j.optJSONArray("m"))
        val oldJoined = gd().members(gid).filter { it.joined }.map { it.peerId }
        val stillIn = newMembers.map { it.peerId }.toSet()
        var status = g.status
        if (g.status == ACTIVE && myId !in stillIn) status = LEFT // removed by the administrator
        gd().upsertGroup(
            g.copy(
                name = j.optString("n").take(40).ifEmpty { g.name },
                description = j.optString("d").take(200),
                adminId = j.optString("a").ifEmpty { g.adminId },
                previewAllowed = j.optBoolean("p", g.previewAllowed),
                version = version,
                status = status
            )
        )
        gd().clearMembers(gid)
        newMembers.forEach { gd().upsertMember(it) }
        oldJoined.filter { it !in stillIn }.forEach { dropQueuedFor(gid, it) }
    }

    private suspend fun onRemoved(sender: String, gid: String) {
        val g = gd().group(gid) ?: return
        if (sender == g.adminId && g.status == ACTIVE) gd().setStatus(gid, LEFT)
    }

    private suspend fun onClose(sender: String, gid: String) {
        val g = gd().group(gid) ?: return
        if (sender == g.adminId && g.status != BLOCKED) gd().setStatus(gid, CLOSED)
    }
}
