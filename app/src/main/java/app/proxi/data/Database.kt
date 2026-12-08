package app.proxi.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** The single local profile row (id = 1). No phone number, email or registration. */
@Entity(tableName = "profile")
data class ProfileEntity(
    @PrimaryKey val id: Int = 1,
    val name: String,
    val age: Int?,
    val showAge: Boolean,
    val showPicture: Boolean,
    val picturePath: String?
)

/** Someone we have met nearby. peerId is their stable random installation ID. */
@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val peerId: String,
    val name: String,
    val age: Int?,
    val lastSeen: Long,
    /** Their public key (Base64), learned from their profile or first message. */
    val publicKey: String? = null,
    @ColumnInfo(defaultValue = "0") val blocked: Boolean = false,
    @ColumnInfo(defaultValue = "0") val favourite: Boolean = false,
    /** Their profile picture, received only if they chose to share it. */
    val picturePath: String? = null,
    val avatarHash: String? = null
)

/** status: 0 = waiting to be delivered, 2 = delivered (acknowledged by the other phone). */
@Entity(tableName = "messages", indices = [Index("peerId")])
data class MessageEntity(
    @PrimaryKey val id: String,
    val peerId: String,
    val fromMe: Boolean,
    val text: String,
    val timestamp: Long,
    val status: Int,
    val read: Boolean,
    /** 0 = text, 1 = picture, 2 = voice */
    @ColumnInfo(defaultValue = "0") val kind: Int = 0,
    val filePath: String? = null,
    @ColumnInfo(defaultValue = "0") val sizeBytes: Int = 0,
    /** Bytes transferred so far (sending or receiving). */
    @ColumnInfo(defaultValue = "0") val progress: Int = 0,
    @ColumnInfo(defaultValue = "0") val durationMs: Int = 0,
    val sha256: String? = null,
    /** Base64 key that decrypts the received/sent file blob. */
    val fileKey: String? = null,
    /** Group messages: the member who wrote it (null for our own). For group messages peerId is the group ID. */
    val senderId: String? = null,
    val senderName: String? = null,
    /** Our own group messages: how many members must receive it and how many have confirmed. */
    @ColumnInfo(defaultValue = "0") val rcptTotal: Int = 0,
    @ColumnInfo(defaultValue = "0") val rcptDelivered: Int = 0
)

/** status: 0 = invited (not joined), 1 = member, 2 = left / declined / removed, 3 = blocked, 4 = closed by the administrator */
@Entity(tableName = "chat_groups")
data class GroupEntity(
    @PrimaryKey val groupId: String,
    val name: String,
    val description: String,
    val adminId: String,
    val previewAllowed: Boolean,
    val status: Int,
    /** Membership version, increased by the administrator with every change. */
    val version: Int,
    val createdAt: Long,
    val lastActivity: Long,
    /** JSON preview of recent messages that came with an invitation (only if the group allows previews). */
    val previewJson: String? = null
)

/** joined = false means invited but not yet accepted (only the administrator keeps these). */
@Entity(tableName = "group_members", primaryKeys = ["groupId", "peerId"])
data class GroupMemberEntity(
    val groupId: String,
    val peerId: String,
    val name: String,
    val pubKey: String,
    val joined: Boolean,
    val joinOrder: Int
)

/** One small group message waiting to be delivered to one member. */
@Entity(tableName = "group_outbox")
data class GroupOutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: String,
    val groupId: String,
    val recipientId: String,
    val plaintext: String
)

data class UnreadRow(val peerId: String, val count: Int)

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profile WHERE id = 1")
    fun observe(): Flow<ProfileEntity?>

    @Query("SELECT * FROM profile WHERE id = 1")
    suspend fun get(): ProfileEntity?

    @Upsert
    suspend fun upsert(profile: ProfileEntity)
}

@Dao
interface ChatDao {
    /** Returns -1 when a message with the same id already exists (duplicate protection). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Upsert
    suspend fun upsertContact(contact: ContactEntity)

    @Query("SELECT * FROM contacts WHERE peerId = :peerId")
    suspend fun contact(peerId: String): ContactEntity?

    @Query("SELECT * FROM contacts")
    fun observeContacts(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM messages WHERE peerId = :peerId AND kind < 3 ORDER BY timestamp ASC")
    fun observeChat(peerId: String): Flow<List<MessageEntity>>

    /** status 0 = waiting to be delivered, 5 = waiting to be deleted on the other phone. */
    @Query("SELECT * FROM messages WHERE fromMe = 1 AND status IN (0, 5) ORDER BY timestamp ASC")
    suspend fun pendingOutgoing(): List<MessageEntity>

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    suspend fun setStatus(id: String, status: Int)

    @Query("UPDATE messages SET read = 1 WHERE peerId = :peerId AND fromMe = 0 AND read = 0")
    suspend fun markRead(peerId: String)

    @Query(
        "SELECT m.* FROM messages m INNER JOIN " +
            "(SELECT peerId, MAX(timestamp) AS ts FROM messages WHERE kind < 3 " +
            "AND peerId NOT IN (SELECT groupId FROM chat_groups) GROUP BY peerId) x " +
            "ON m.peerId = x.peerId AND m.timestamp = x.ts WHERE m.kind < 3 GROUP BY m.peerId ORDER BY m.timestamp DESC"
    )
    fun observeLastMessages(): Flow<List<MessageEntity>>

    @Query("SELECT peerId, COUNT(*) AS count FROM messages WHERE fromMe = 0 AND read = 0 AND kind < 3 GROUP BY peerId")
    fun observeUnread(): Flow<List<UnreadRow>>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun message(id: String): MessageEntity?

    @Query("UPDATE messages SET progress = :progress WHERE id = :id")
    suspend fun setProgress(id: String, progress: Int)

    @Query("UPDATE messages SET filePath = :path, progress = sizeBytes, status = 2 WHERE id = :id")
    suspend fun completeIncoming(id: String, path: String)

    @Query("UPDATE messages SET status = 2, progress = sizeBytes WHERE id = :id")
    suspend fun completeOutgoing(id: String)

    @Query("SELECT filePath FROM messages WHERE peerId = :peerId AND filePath IS NOT NULL")
    suspend fun filesForPeer(peerId: String): List<String>

    @Query("UPDATE contacts SET blocked = :value WHERE peerId = :peerId")
    suspend fun setBlocked(peerId: String, value: Boolean)

    @Query("UPDATE contacts SET favourite = :value WHERE peerId = :peerId")
    suspend fun setFavourite(peerId: String, value: Boolean)

    @Query("SELECT * FROM messages WHERE kind = 0 AND text LIKE '%' || :q || '%' ORDER BY timestamp DESC LIMIT 50")
    fun searchMessages(q: String): Flow<List<MessageEntity>>

    @Query("DELETE FROM messages WHERE kind < 3")
    suspend fun deleteAllMessages()

    @Query("UPDATE messages SET rcptDelivered = rcptDelivered + 1 WHERE id = :id")
    suspend fun bumpDelivered(id: String)

    @Query("UPDATE messages SET rcptTotal = rcptTotal - 1 WHERE id = :id AND rcptTotal > 0")
    suspend fun dropRecipient(id: String)

    @Query("UPDATE messages SET status = 2 WHERE id = :id AND rcptDelivered >= rcptTotal")
    suspend fun markAllDelivered(id: String)

    @Query("SELECT * FROM messages WHERE peerId = :groupId AND kind = 0 ORDER BY timestamp DESC LIMIT :n")
    suspend fun lastTexts(groupId: String, n: Int): List<MessageEntity>

    /** Hidden per-member copies of a group picture or voice message still waiting to be delivered. */
    @Query("SELECT * FROM messages WHERE kind >= 11 AND peerId = :recipientId AND senderId = :groupId")
    suspend fun carriersFor(groupId: String, recipientId: String): List<MessageEntity>

    @Query("SELECT id FROM messages WHERE peerId = :peerId AND fromMe = 0 AND read = 0 AND kind < 3")
    suspend fun unreadIds(peerId: String): List<String>

    /** The other person has read these messages of ours (status 6 = read, shown as two ticks). */
    @Query("UPDATE messages SET status = 6 WHERE id IN (:ids) AND peerId = :peerId AND fromMe = 1 AND status IN (0, 2)")
    suspend fun markReadByPeer(ids: List<String>, peerId: String)

    @Query("UPDATE contacts SET picturePath = :path, avatarHash = :hash WHERE peerId = :peerId")
    suspend fun setAvatar(peerId: String, path: String, hash: String)

    @Query("SELECT id FROM messages WHERE peerId = :peerId")
    suspend fun idsForPeer(peerId: String): List<String>

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: String)

    @Query("DELETE FROM messages WHERE peerId = :peerId AND kind < 3")
    suspend fun deleteConversation(peerId: String)
}

@Dao
interface GroupDao {
    @Upsert
    suspend fun upsertGroup(g: GroupEntity)

    @Query("SELECT * FROM chat_groups WHERE groupId = :id")
    suspend fun group(id: String): GroupEntity?

    @Query("SELECT * FROM chat_groups WHERE groupId = :id")
    fun observeGroup(id: String): Flow<GroupEntity?>

    @Query("SELECT * FROM chat_groups WHERE status != 3 ORDER BY lastActivity DESC")
    fun observeVisible(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM chat_groups WHERE status = 3")
    fun observeBlocked(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM chat_groups")
    fun observeAll(): Flow<List<GroupEntity>>

    @Query("UPDATE chat_groups SET lastActivity = :t WHERE groupId = :id")
    suspend fun touch(id: String, t: Long)

    @Query("UPDATE chat_groups SET status = :status WHERE groupId = :id")
    suspend fun setStatus(id: String, status: Int)

    @Query("DELETE FROM chat_groups WHERE groupId = :id")
    suspend fun deleteGroup(id: String)

    @Upsert
    suspend fun upsertMember(m: GroupMemberEntity)

    @Query("SELECT * FROM group_members WHERE groupId = :id ORDER BY joinOrder ASC")
    suspend fun members(id: String): List<GroupMemberEntity>

    @Query("SELECT * FROM group_members WHERE groupId = :id ORDER BY joinOrder ASC")
    fun observeMembers(id: String): Flow<List<GroupMemberEntity>>

    @Query("DELETE FROM group_members WHERE groupId = :id AND peerId = :peerId")
    suspend fun removeMember(id: String, peerId: String)

    @Query("DELETE FROM group_members WHERE groupId = :id")
    suspend fun clearMembers(id: String)

    @Insert
    suspend fun addOutbox(o: GroupOutboxEntity)

    @Query("SELECT * FROM group_outbox ORDER BY id ASC")
    suspend fun outbox(): List<GroupOutboxEntity>

    @Query("SELECT * FROM group_outbox WHERE groupId = :groupId AND recipientId = :recipientId")
    suspend fun outboxFor(groupId: String, recipientId: String): List<GroupOutboxEntity>

    @Query("DELETE FROM group_outbox WHERE id = :id")
    suspend fun deleteOutbox(id: Long)
}

@Database(
    entities = [
        ProfileEntity::class, ContactEntity::class, MessageEntity::class,
        GroupEntity::class, GroupMemberEntity::class, GroupOutboxEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class ProxiDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun chatDao(): ChatDao
    abstract fun groupDao(): GroupDao

    companion object {
        @Volatile
        private var instance: ProxiDatabase? = null

        fun get(context: Context): ProxiDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, ProxiDatabase::class.java, "proxi.db"
            ).addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7).fallbackToDestructiveMigration().build().also { instance = it }
        }
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN kind INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN filePath TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN sizeBytes INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN progress INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN durationMs INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN sha256 TEXT")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE contacts ADD COLUMN publicKey TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN fileKey TEXT")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE contacts ADD COLUMN blocked INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE contacts ADD COLUMN favourite INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN senderId TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN senderName TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN rcptTotal INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN rcptDelivered INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS chat_groups (groupId TEXT NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL, " +
                "adminId TEXT NOT NULL, previewAllowed INTEGER NOT NULL, status INTEGER NOT NULL, version INTEGER NOT NULL, " +
                "createdAt INTEGER NOT NULL, lastActivity INTEGER NOT NULL, previewJson TEXT, PRIMARY KEY(groupId))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS group_members (groupId TEXT NOT NULL, peerId TEXT NOT NULL, name TEXT NOT NULL, " +
                "pubKey TEXT NOT NULL, joined INTEGER NOT NULL, joinOrder INTEGER NOT NULL, PRIMARY KEY(groupId, peerId))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS group_outbox (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, messageId TEXT NOT NULL, " +
                "groupId TEXT NOT NULL, recipientId TEXT NOT NULL, plaintext TEXT NOT NULL)"
        )
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE contacts ADD COLUMN picturePath TEXT")
        db.execSQL("ALTER TABLE contacts ADD COLUMN avatarHash TEXT")
    }
}
