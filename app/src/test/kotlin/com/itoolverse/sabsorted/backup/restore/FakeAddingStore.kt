package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.store.AddedPart
import com.itoolverse.sabsorted.data.store.AddedPicture
import com.itoolverse.sabsorted.data.store.AddedRow
import com.itoolverse.sabsorted.data.store.AddedSms
import com.itoolverse.sabsorted.data.store.AddingStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

/** The process is gone. An Error, as nothing of a restore is to catch it. */
internal class Ended : Error()

internal fun shaOf(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private const val FIRST_ID = 10_000L
private const val MOST_FILE_NAME = 255

/**
 * Adds to [store] as Android's provider would. Each write counts two steps, one before and one after it, and
 * from the step numbered [dieAt] on nothing is written any more.
 */
internal class FakeAddingStore(
    private val store: FakeMessageStore,
    private val isReady: () -> Boolean,
) : AddingStore {
    var dieAt = Int.MAX_VALUE
    var steps = 0
        private set

    /** A message with this word in its text or subject is refused every time. */
    var badWord: String? = null

    /** A draft whose row is written and whose addresses are refused. */
    var halfDraft = false

    /** A write that is done and answered as failed, as a provider that is wrong about it does. */
    var lostInsert = false
    var lostMove = false

    /** The next writes of a message only, where above 0, that are done and answered as failed. */
    var loseNext = 0

    var refuseDelete = false

    private fun isLost(always: Boolean) = always || (loseNext > 0).also { if (it) loseNext-- }

    private fun isBad(text: String?) = badWord?.let { text?.contains(it) } == true

    /** Runs after each write, to let something happen in between. */
    var after: (write: String) -> Unit = {}

    /** What a provider makes of an SMS it is given, before it keeps it. */
    var rewrite: (AddedSms) -> AddedSms = { it }

    /** The next SMS gets the id of the last one again, as Android may once a message is gone. */
    var reuseId = false

    /** The next inserts that answer 0, as a full store does. */
    var refuse = 0

    private var lastId = FIRST_ID
    private var lastPart = 0L
    private val trIds = HashMap<Long, String>()
    private val parts = HashMap<Long, Pair<Long, Int>>()
    private val files = HashSet<Pair<Long, String>>()

    /** Every write that was done, by name. */
    val writes = mutableListOf<String>()

    private fun step() {
        if (++steps >= dieAt) throw Ended()
    }

    @Suppress("ReturnCount") // Each way a write does nothing.
    private fun <T> write(
        name: String,
        otherwise: T,
        work: () -> T,
    ): T {
        step()
        if (!isReady()) return otherwise
        if (name.startsWith("insert") && refuse > 0) return otherwise.also { refuse-- }
        val result = work()
        writes += name
        step()
        after(name)
        return result
    }

    private fun stored(id: Long): StoredMessage? =
        runBlocking {
            (store.read(listOf(MessageRef(MessageKind.MMS, id))) as? StoreAnswer.Rows)?.value?.singleOrNull()
        }

    override fun insertSms(sms: AddedSms): Long =
        if (isBad(sms.body)) {
            0L
        } else {
            write("insertSms", 0L) {
                val id = if (reuseId) lastId.also { reuseId = false } else ++lastId
                val kept = rewrite(sms)
                store.add(
                    com.itoolverse.sabsorted.data.fake.storedSms(
                        id = id,
                        address = kept.address,
                        body = kept.body,
                        dateMs = kept.dateMs,
                        box = kept.box,
                        dateSentMs = kept.dateSentMs,
                        isRead = kept.isRead,
                    ),
                )
                if (isLost(lostInsert)) 0L else id
            }
        }

    override fun insertDraft(picture: AddedPicture): Long =
        if (isBad(picture.subject)) {
            0L
        } else {
            write("insertDraft", 0L) {
                val id = ++lastId
                trIds[id] = picture.trId
                store.add(
                    StoredMessage(
                        MessageRef(MessageKind.MMS, id),
                        MessageBox.DRAFT,
                        picture.parties,
                        "",
                        picture.dateMs,
                        picture.dateSentMs,
                        picture.isRead,
                        null,
                        null,
                        picture.subject,
                        emptyList(),
                    ),
                )
                if (halfDraft) 0L else id
            }
        }

    // As Android, which names it PART_<time>_<last piece of the location>. All of a message may fall into one time.
    private fun makesFile(
        messageId: Long,
        part: AddedPart,
    ): Boolean {
        val piece = part.location?.let { "_" + File(it).name }.orEmpty()
        val name = "PART_1234567890123$piece"
        return name.toByteArray().size <= MOST_FILE_NAME && '\u0000' !in name && files.add(messageId to name)
    }

    override fun addPart(
        messageId: Long,
        part: AddedPart,
    ): Long =
        write("insertPart", 0L) {
            val message = stored(messageId) ?: return@write 0L
            val text = part.text
            if (text == null && !makesFile(messageId, part)) return@write 0L
            val stored =
                if (text != null) {
                    StoredPart(part.index, part.contentType, text, text.toByteArray().size.toLong(), null)
                } else {
                    StoredPart(part.index, part.contentType, null, 0, shaOf(ByteArray(0)))
                }
            replace(message, parts = (message.parts + stored).sortedBy { it.index })
            parts[++lastPart] = messageId to part.index
            lastPart
        }

    override fun openPart(partId: Long): OutputStream? {
        val (messageId, index) = parts[partId] ?: return null
        return object : ByteArrayOutputStream() {
            override fun close() {
                write("writePart", Unit) {
                    val message = stored(messageId) ?: return@write
                    val bytes = toByteArray()
                    val filled =
                        message.parts.map {
                            if (it.index != index) {
                                it
                            } else {
                                StoredPart(index, it.contentType, null, bytes.size.toLong(), shaOf(bytes))
                            }
                        }
                    replace(message, parts = filled)
                }
            }
        }
    }

    override fun rowsWith(trId: String): StoreAnswer<List<AddedRow>> {
        if (!isReady()) return StoreAnswer.NoAccess
        val rows =
            trIds
                .filterValues { it == trId }
                .keys
                .mapNotNull { id -> stored(id)?.let { AddedRow(id, it.box == MessageBox.DRAFT) } }
        return StoreAnswer.Rows(rows)
    }

    override fun moveToBox(
        id: Long,
        trId: String,
        box: MessageBox,
        isRead: Boolean,
    ): Boolean =
        write("moveToBox", false) {
            val message = stored(id)?.takeIf { it.box == MessageBox.DRAFT && trIds[id] == trId }
            if (message != null) replace(message, box = box, isRead = isRead)
            message != null && !isLost(lostMove)
        }

    override fun deleteDraft(
        id: Long,
        trId: String,
    ): Boolean =
        write("deleteDraft", false) {
            if (refuseDelete) return@write false
            val message = stored(id)
            if (message?.box == MessageBox.DRAFT && trIds[id] == trId) store.remove(message.ref)
            stored(id)?.box != MessageBox.DRAFT
        }

    private fun replace(
        message: StoredMessage,
        box: MessageBox = message.box,
        isRead: Boolean = message.isRead,
        parts: List<StoredPart> = message.parts,
    ) {
        store.replace(
            message.ref,
            StoredMessage(
                message.ref,
                box,
                message.parties,
                message.body,
                message.dateMs,
                message.dateSentMs,
                isRead,
                message.subId,
                message.threadId,
                message.subject,
                parts,
            ),
        )
    }
}
