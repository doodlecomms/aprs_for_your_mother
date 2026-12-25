package app.aprstext.data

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
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.michael.aprs.core.MessageStore
import com.michael.aprs.core.Msg
import com.michael.aprs.core.MsgState
import com.michael.aprs.core.Route
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "message", indices = [Index("peer"), Index("state"), Index("addressee", "wireId")])
data class MessageRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val peer: String,
    val addressee: String,
    val outgoing: Boolean,
    val text: String,
    val wireId: String?,
    val at: Long,
    val state: MsgState,
    val tries: Int,
    val nextAt: Long,
    val route: Route?,
    val gateway: String?,
    @ColumnInfo(name = "grp") val group: Long,
    val part: Int,
    val parts: Int,
    val read: Boolean,
    val sender: String? = null,
    val sentTo: String? = null,
) {
    fun msg() = Msg(id, peer, outgoing, text, wireId, at, state, tries, nextAt, route, gateway, group, part, parts, read, sender, sentTo)
}

private fun Msg.row() = MessageRow(id, peer, addressee, outgoing, text, wireId, at, state, tries, nextAt, route, gateway, group, part, parts, read, from, sentTo)

/** The exact bytes of one packet that belongs to a message: the evidence behind its result. */
@Entity(tableName = "packet", indices = [Index("messageId")])
class PacketRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val messageId: Long,
    val at: Long,
    val sent: Boolean,
    val bytes: ByteArray,
    val route: Route?,
)

/** [key] is a call sign, or "@number" for a phone. */
@Entity(tableName = "contact")
data class Contact(@PrimaryKey val key: String, val name: String)

data class Unread(val peer: String, val n: Int)

@Dao
interface MessageDao {
    @Insert fun insert(m: MessageRow): Long
    @Update fun update(m: MessageRow)
    @Query("SELECT * FROM message WHERE id = :id") fun byId(id: Long): MessageRow?
    @Query("SELECT * FROM message WHERE outgoing = 1 AND state IN ('PENDING','SENT','REPEATED') ORDER BY id") fun waiting(): List<MessageRow>
    @Query("SELECT * FROM message WHERE outgoing = 1 AND addressee = :to AND wireId = :wireId ORDER BY id DESC LIMIT 1") fun outgoing(to: String, wireId: String): MessageRow?
    @Query("SELECT * FROM message WHERE outgoing = 0 AND peer = :peer AND at >= :since") fun incomingSince(peer: String, since: Long): List<MessageRow>
    @Query("SELECT * FROM message WHERE outgoing = 1 AND state = 'POSTED' AND nextAt >= :since ORDER BY id") fun posted(since: Long): List<MessageRow>
    @Query("SELECT * FROM message WHERE outgoing = 1 AND addressee = 'SMS' AND (at >= :since OR nextAt >= :since) ORDER BY id") fun phoneTexts(since: Long): List<MessageRow>
    @Insert fun keep(p: PacketRow)

    @Query("SELECT * FROM message WHERE peer = :peer ORDER BY id") fun conversation(peer: String): Flow<List<MessageRow>>
    @Query("SELECT * FROM message WHERE id IN (SELECT MAX(id) FROM message GROUP BY peer) ORDER BY id DESC") fun latest(): Flow<List<MessageRow>>
    @Query("SELECT peer, COUNT(*) AS n FROM message WHERE read = 0 GROUP BY peer") fun unread(): Flow<List<Unread>>
    @Query("SELECT * FROM packet WHERE messageId IN (:ids) ORDER BY id") fun packets(ids: List<Long>): Flow<List<PacketRow>>
    @Query("UPDATE message SET read = 1 WHERE peer = :peer AND read = 0") suspend fun markRead(peer: String)
    @Query("UPDATE message SET read = 1 WHERE read = 0 AND (sender = :base OR sender LIKE :base || '-%')") suspend fun markSenderRead(base: String)
    @Query("DELETE FROM packet WHERE messageId IN (SELECT id FROM message WHERE peer = :peer)") suspend fun deletePackets(peer: String)
    @Query("DELETE FROM message WHERE peer = :peer") suspend fun deleteConversation(peer: String)

    @Query("SELECT * FROM contact ORDER BY name COLLATE NOCASE") fun contacts(): Flow<List<Contact>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(c: Contact)
    @Query("DELETE FROM contact WHERE `key` = :key") suspend fun deleteContact(key: String)
}

@Database(entities = [MessageRow::class, PacketRow::class, Contact::class], version = 2, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun dao(): MessageDao

    companion object {
        fun open(ctx: Context): Db = Room.databaseBuilder(ctx, Db::class.java, "messages.db").addMigrations(object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE message ADD COLUMN sender TEXT")
                db.execSQL("ALTER TABLE message ADD COLUMN sentTo TEXT")
            }
        }).build()
    }
}

/** The messenger's storage. Called off the main thread. */
class RoomStore(private val dao: MessageDao, private val settings: Settings) : MessageStore {
    override fun insert(m: Msg) = dao.insert(m.row())
    override fun update(m: Msg) {
        // The user may have opened the chat since this copy was read: don't mark it unread again.
        dao.update(m.row().copy(read = m.read || dao.byId(m.id)?.read == true))
    }
    override fun byId(id: Long) = dao.byId(id)?.msg()
    override fun waiting() = dao.waiting().map { it.msg() }
    override fun outgoing(addressee: String, wireId: String) = dao.outgoing(addressee, wireId)?.msg()
    override fun incomingSince(peer: String, since: Long) = dao.incomingSince(peer, since).map { it.msg() }
    override fun posted(since: Long) = dao.posted(since).map { it.msg() }
    override fun phoneTexts(since: Long) = dao.phoneTexts(since).map { it.msg() }
    override fun nextWireId() = settings.nextWireId()
    override fun keepPacket(messageId: Long, at: Long, sent: Boolean, bytes: ByteArray, route: Route?) =
        dao.keep(PacketRow(0, messageId, at, sent, bytes, route))
}
