// Puts into Android's store the messages of a file that the phone does not have: SMS a few at a time, a
// picture message as a draft that is moved to its box once it is whole. Nothing here is held while the file is
// read.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.identity.LAYOUT_TYPE
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactParties
import com.itoolverse.sabsorted.data.identity.mimeType
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.AddedPart
import com.itoolverse.sabsorted.data.store.AddedPicture
import com.itoolverse.sabsorted.data.store.AddedSms
import com.itoolverse.sabsorted.data.store.AddingStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.MOST_ADDED
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.WriteResult
import java.io.IOException
import java.io.OutputStream
import kotlin.random.Random

// So that a batch of long texts is not held whole.
private const val MOST_CHARS = 500_000

// Refused this often in a row, the store is not taking anything now.
private const val MOST_REFUSED = 3

/** What one run of [Adding] goes by. */
internal class AddingRun(
    val operationId: Long,
    val pairing: Pairing,
    val isStopped: () -> Boolean,
    val onAdded: (added: Int, skipped: Int) -> Unit,
)

private class Draft(
    val n: Int,
    val trId: String,
    val id: Long,
) {
    val streams = HashMap<Int, OutputStream>()
    val partIds = HashMap<Int, Long>()
    var isBroken = id <= 0
}

@Suppress("LongParameterList", "TooManyFunctions") // What it reads and writes, and each step of both kinds.
internal class Adding(
    private val store: MessageStore,
    private val adding: AddingStore,
    private val databases: DatabaseAccess,
    private val writer: MessageWriter,
    private val access: SmsAccess,
    private val own: OwnNumbers,
    private val hasRoom: (bytes: Long) -> Boolean,
    private val run: AddingRun,
) : PartsTaker {
    private val waiting = mutableListOf<FileMessage>()
    private var chars = 0
    private var draft: Draft? = null
    private var refused = 0
    private var added = 0
    var skipped = 0
        private set

    // A record that was cut is not in the pairing, and is not wanted.
    private fun isWanted(n: Int) = run.pairing.printOf(n) != null && run.pairing.partnerOf(n) == null

    @Suppress("ThrowsCount") // One for each reason not to go on.
    private fun check(bytes: Long) {
        if (run.isStopped()) throw Halt(RestoreProblem.ENDED)
        if (!access.isReady()) throw Halt(RestoreProblem.NO_ROLE)
        if (!hasRoom(bytes)) throw Halt(RestoreProblem.STORAGE_FULL)
    }

    // The same bytes as were gone through before give the same message.
    private fun isAsBefore(message: FileMessage) =
        printsOf(message.message, own).exact == run.pairing.printOf(message.n)

    private fun changed(): Nothing = throw Halt(RestoreProblem.FILE_UNREADABLE)

    override suspend fun start(record: BackupRecord.Mms) {
        discard()
        if (!isWanted(record.n)) return
        flush()
        val size = record.parts.filterNot { it.leftOut }.sumOf { it.size ?: it.text?.length?.toLong() ?: 0 }
        check(size)
        val header = headerOf(record)
        val trId = "restore-" + Random.nextLong(1, Long.MAX_VALUE).toString(Character.MAX_RADIX)
        setWriting(record.n, trId)
        val picture =
            AddedPicture(
                trId = trId,
                parties = header.parties,
                chat = exactParties(header, own).mapTo(LinkedHashSet()) { it.address },
                dateMs = header.dateMs,
                dateSentMs = header.dateSentMs,
                box = header.box,
                isRead = header.isRead,
                subject = header.subject,
                hasLayout = record.parts.any { it.type.startsWith(LAYOUT_TYPE, ignoreCase = true) },
                size = size,
            )
        val made = Draft(record.n, trId, adding.insertDraft(picture))
        draft = made
        record.parts.filterNot { it.leftOut }.forEach { startPart(made, it) }
    }

    // Parts whose content is here get their rows now; a long text only once it is whole.
    private fun startPart(
        draft: Draft,
        part: FilePart,
    ) {
        if (draft.isBroken) return
        val isText = isTextual(part.type)
        val inline = part.text
        if (isText && inline == null && (part.size ?: 0) > 0) return
        val text = inline.orEmpty().takeIf { isText }
        val id = adding.addPart(draft.id, AddedPart(part.index, part.type, part.name, text))
        if (id <= 0) {
            draft.isBroken = true
        } else if (!isText) {
            draft.partIds[part.index] = id
            val isWhole = inline != null || (part.size ?: 0) <= 0
            write(draft, part.index, inline.orEmpty().toByteArray(), isWhole)
        }
    }

    override suspend fun bytes(
        part: FilePart,
        bytes: ByteArray,
        isLast: Boolean,
    ) {
        val made = draft ?: return
        if (!made.isBroken && part.index in made.partIds) write(made, part.index, bytes, isLast)
    }

    @Suppress("SwallowedException") // Its message may name a file of the message.
    private fun write(
        draft: Draft,
        index: Int,
        bytes: ByteArray,
        isLast: Boolean,
    ) {
        try {
            val stream =
                draft.streams[index]
                    ?: adding.openPart(draft.partIds.getValue(index))?.also { draft.streams[index] = it }
            if (stream == null) {
                draft.isBroken = true
                return
            }
            stream.write(bytes)
            if (isLast) draft.streams.remove(index)?.close()
        } catch (unwritten: IOException) {
            draft.isBroken = true
        }
    }

    override suspend fun message(message: FileMessage) {
        if (message.message.ref.kind == MessageKind.MMS) {
            picture(message)
        } else if (isWanted(message.n)) {
            if (!isAsBefore(message)) changed()
            waiting += message
            chars += message.message.body.length
            if (waiting.size >= MOST_ADDED || chars >= MOST_CHARS) flush()
        }
    }

    private suspend fun picture(message: FileMessage) {
        val made = draft?.takeIf { it.n == message.n } ?: return
        if (!isAsBefore(message)) {
            discard()
            changed()
        }
        (message.record as BackupRecord.Mms)
            .parts
            .filter { !it.leftOut && isTextual(it.type) && it.text == null && (it.size ?: 0) > 0 }
            .forEach { part ->
                val text =
                    message.message.parts
                        .first { it.index == part.index }
                        .text
                val id = adding.addPart(made.id, AddedPart(part.index, part.type, part.name, text))
                if (id <= 0) made.isBroken = true
            }
        finish(made, message)
    }

    private suspend fun finish(
        made: Draft,
        message: FileMessage,
    ) {
        closeStreams(made)
        val ref = MessageRef(MessageKind.MMS, made.id)
        val isWhole = !made.isBroken && isWhole(store.read(listOf(ref)).orSilent().singleOrNull(), message.message)
        var moved: StoredMessage? = null
        if (isWhole) {
            check(0)
            hold {
                if (adding.moveToBox(made.id, made.trId, message.message.box, message.message.isRead)) {
                    moved = store.read(listOf(ref)).orSilentOrNull()?.singleOrNull()
                }
                listOfNotNull(moved)
            }
        }
        draft = null
        val inStore = moved
        if (inStore == null) {
            // Left half written it would never be seen: it goes, and is counted.
            if (!adding.deleteDraft(made.id, made.trId) && made.id > 0) throw Halt(RestoreProblem.STORE_UNREADABLE)
            setWriting(null, null)
            refuse()
            return
        }
        run.pairing.added(message.n, inStore)
        setWriting(null, null)
        count(1)
    }

    private fun isWhole(
        found: StoredMessage?,
        wanted: StoredMessage,
    ): Boolean {
        if (found == null) return false

        fun partsOf(message: StoredMessage) =
            message.parts.map { listOf(mimeType(it), it.text, it.sha256) }.sortedBy { it.toString() }

        fun partiesOf(message: StoredMessage) = message.parties.map { it.role to it.address }.toSet()
        return partsOf(found) == partsOf(wanted) &&
            partiesOf(found).containsAll(partiesOf(wanted)) &&
            found.subject.orEmpty() == wanted.subject.orEmpty()
    }

    private fun closeStreams(draft: Draft) {
        draft.streams.values.forEach { stream -> runCatching { stream.close() }.onFailure { draft.isBroken = true } }
        draft.streams.clear()
    }

    // A draft the file did not finish. Its row goes at once; the state still names it should that fail.
    private suspend fun discard() {
        val made = draft ?: return
        draft = null
        closeStreams(made)
        if (made.id <= 0 || adding.deleteDraft(made.id, made.trId)) setWriting(null, null)
    }

    /** Adds what is still waiting. */
    suspend fun end() {
        discard()
        flush()
    }

    private suspend fun flush() {
        if (waiting.isEmpty()) return
        check(chars.toLong())
        val ids = LinkedHashMap<Long, FileMessage>()
        var asked = 0
        var inStore = emptyList<StoredMessage>()
        hold {
            for (message in waiting) {
                if (run.isStopped() || !access.isReady()) break
                asked++
                val id = adding.insertSms(smsOf(message.message))
                if (id > 0) ids[id] = message
            }
            val refs = ids.keys.map { MessageRef(MessageKind.SMS, it) }
            inStore = if (refs.isEmpty()) emptyList() else store.read(refs).orSilentOrNull().orEmpty()
            inStore
        }
        inStore.forEach { found -> ids[found.ref.id]?.let { run.pairing.added(it.n, found) } }
        count(ids.size)
        // Those not asked for stay to be added at the next run.
        val isCut = asked < waiting.size
        val failed = asked - ids.size
        waiting.clear()
        chars = 0
        if (failed > 0) {
            check(0)
            repeat(failed) { refuse() }
        } else if (ids.isNotEmpty()) {
            refused = 0
        }
        if (isCut) check(0)
    }

    private suspend fun hold(insert: suspend () -> List<StoredMessage>) {
        var hasRun = false
        val result =
            writer.addLocked {
                hasRun = true
                insert()
            }
        // After the insert the messages are in the store, and the next pass gives them their rows.
        if (!hasRun) {
            val isNoAccess = result == WriteResult.NO_ACCESS
            throw Halt(if (isNoAccess) RestoreProblem.NO_ROLE else RestoreProblem.DATA_UNAVAILABLE)
        }
    }

    private fun refuse() {
        skipped++
        run.onAdded(added, skipped)
        if (++refused >= MOST_REFUSED) throw Halt(RestoreProblem.STORE_UNREADABLE)
    }

    private suspend fun count(more: Int) {
        added += more
        databases.requireUser { it.restores().addAdded(run.operationId, more) }
        run.onAdded(added, skipped)
    }

    private suspend fun setWriting(
        n: Int?,
        trId: String?,
    ) = databases.requireUser { it.restores().setWriting(run.operationId, n, trId) }

    private fun smsOf(message: StoredMessage) =
        AddedSms(
            address = message.parties.firstOrNull()?.address,
            body = message.body,
            dateMs = message.dateMs,
            dateSentMs = message.dateSentMs,
            box = message.box,
            isRead = message.isRead,
        )
}

// Inside a hold nothing may be thrown: what is in the store is in it.
private fun <T> StoreAnswer<T>.orSilentOrNull(): T? = (this as? StoreAnswer.Rows)?.value
