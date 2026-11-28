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
    @ColumnInfo(defaultValue = "0") val favourite: Boolean = false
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
    val fileKey: String? = null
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

    @Query("SELECT * FROM messages WHERE peerId = :peerId ORDER BY timestamp ASC")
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
            "(SELECT peerId, MAX(timestamp) AS ts FROM messages GROUP BY peerId) x " +
            "ON m.peerId = x.peerId AND m.timestamp = x.ts GROUP BY m.peerId ORDER BY m.timestamp DESC"
    )
    fun observeLastMessages(): Flow<List<MessageEntity>>

    @Query("SELECT peerId, COUNT(*) AS count FROM messages WHERE fromMe = 0 AND read = 0 GROUP BY peerId")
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

    @Query("DELETE FROM messages")
    suspend fun deleteAllMessages()

    @Query("SELECT id FROM messages WHERE peerId = :peerId")
    suspend fun idsForPeer(peerId: String): List<String>

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: String)

    @Query("DELETE FROM messages WHERE peerId = :peerId")
    suspend fun deleteConversation(peerId: String)
}

@Database(
    entities = [ProfileEntity::class, ContactEntity::class, MessageEntity::class],
    version = 5,
    exportSchema = false
)
abstract class ProxiDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun chatDao(): ChatDao

    companion object {
        @Volatile
        private var instance: ProxiDatabase? = null

        fun get(context: Context): ProxiDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, ProxiDatabase::class.java, "proxi.db"
            ).addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).fallbackToDestructiveMigration().build().also { instance = it }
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
