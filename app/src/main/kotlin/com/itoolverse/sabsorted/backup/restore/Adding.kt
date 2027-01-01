// Puts into Android's store the messages of a file that the phone does not have: SMS a few at a time, a
// picture message as a draft that is moved to its box once it is whole. Nothing here is held while the file is
// read. One the store refuses is tried once more by itself, then counted, and the rest go on.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FilePart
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
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.MOST_ADDED
import com.itoolverse.sabsorted.data.sync.WriteResult
import java.io.IOException
import java.io.OutputStream
import kotlin.random.Random

// So that a batch of long texts is not held whole.
private const val MOST_CHARS = 500_000

// With this many refused and nothing of the file on the phone, the store is not taking anything.
private const val REFUSED_AT_START = 20

/** What one run of [Adding] goes by. */
internal class AddingRun(
    val operationId: Long,
    val pairing: Pairing,
    val isStopped: () -> Boolean,
    val onAdded: (added: Int, refused: Int) -> Unit,
    /** Messages of the file passed over before any of it is added. */
    val tooLong: Int = 0,
    /** Added by earlier runs of this restore, as the phone shows them now. */
    val addedBefore: Int = 0,
)

private class Draft(
    val n: Int,
    val trId: String,
    val id: Long,
    val locations: Map<Int, String>,
) {
    val streams = HashMap<Int, OutputStream>()
    val partIds = HashMap<Int, Long>()
    var isBroken = id <= 0
}

@Suppress("TooManyFunctions") // Each step of both kinds.
internal class Adding(
    private val phone: RestorePhone,
    private val data: RestoreData,
    private val own: OwnNumbers,
    private val run: AddingRun,
) : PartsTaker {
    private val unsent = UnsentRecords(data.databases, phone.formatter, phone.clock, own)
    private val waiting = mutableListOf<FileMessage>()
    private var chars = 0
    private var draft: Draft? = null
    private var added = run.addedBefore

    // Refused pictures, which the next going through of the file tries once more.
    private val refusedPictures = mutableSetOf<Int>()
    private var isSecondTry = false

    // Those the store would not take.
    var refused = 0
        private set
    val skipped get() = refused + run.tooLong

    // A record that was cut is not in the pairing, and is not wanted.
    private fun isWanted(n: Int) =
        (!isSecondTry || n in refusedPictures) &&
            run.pairing.printOf(n) != null &&
            !run.pairing.isPaired(n)

    /** True when the file is to be gone through once more, for the pictures that were refused. */
    fun tryRefusedAgain(): Boolean {
        val isNeeded = !isSecondTry && refusedPictures.isNotEmpty()
        isSecondTry = true
        return isNeeded
    }

    @Suppress("ThrowsCount") // One for each reason not to go on.
    private fun check(bytes: Long) {
        if (run.isStopped()) throw Halt(RestoreProblem.ENDED)
        if (!phone.access.isReady()) throw Halt(RestoreProblem.NO_ROLE)
        if (!phone.hasRoom(bytes)) throw Halt(RestoreProblem.STORAGE_FULL)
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
        val made = Draft(record.n, trId, phone.adding.insertDraft(picture), locationsOf(record.parts))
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
        val id =
            phone.adding.addPart(
                draft.id,
                AddedPart(part.index, part.type, part.name, text, draft.locations[part.index]),
            )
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
                    ?: phone.adding.openPart(draft.partIds.getValue(index))?.also { draft.streams[index] = it }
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
        } else if (!isSecondTry && isWanted(message.n)) {
            if (!isAsBefore(message)) changed()
            waiting += message
            chars += message.message.body.length + message.message.parties.sumOf { it.address.length }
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
                val id =
                    phone.adding.addPart(
                        made.id,
                        AddedPart(part.index, part.type, part.name, text, made.locations[part.index]),
                    )
                if (id <= 0) made.isBroken = true
            }
        finish(made, message)
    }

    // Read and compared before the hold: inside it only the move, as reading hashes every part.
    private suspend fun finish(
        made: Draft,
        message: FileMessage,
    ) {
        closeStreams(made)
        val wanted = message.message
        val found =
            if (made.isBroken) {
                null
            } else {
                phone.store
                    .read(listOf(MessageRef(MessageKind.MMS, made.id)))
                    .orSilent()
                    .singleOrNull()
                    ?.takeIf { isWhole(it, wanted) }
            }
        var moved: Added? = null
        var isSilent = false
        if (found != null) {
            check(0)
            hold {
                var isMoved = phone.adding.moveToBox(made.id, made.trId, wanted.box, wanted.isRead)
                // A store can be wrong about what it did, and a second try would put the message in twice.
                if (!isMoved) {
                    val rows = (phone.adding.rowsWith(made.trId) as? StoreAnswer.Rows)?.value
                    isSilent = rows == null
                    isMoved = rows.orEmpty().any { it.id == made.id && !it.isDraft }
                }
                if (isMoved) {
                    val inBox = found.movedTo(wanted)
                    moved = Added(inBox, message.sendState, made.trId)
                }
                listOfNotNull(moved).also { unsent.write(it) }.map { it.message }
            }
        }
        draft = null
        if (isSilent) {
            // Its id stays written down. The next run finds the message, or removes the draft.
            check(0)
            throw Halt(RestoreProblem.STORE_UNREADABLE)
        }
        val done = moved
        if (done == null) {
            // Without the role or the space that is the reason, not the message.
            check(0)
            remove(made)
            refusePicture(message.n)
            return
        }
        run.pairing.added(message.n, done.message)
        unsent.followRows(listOf(done))
        setWriting(null, null)
        count(1)
    }

    // Until the store has said that the row is gone, its id stays written down.
    private suspend fun remove(made: Draft) {
        if (!phone.adding.removeDraft(made.trId)) throw Halt(RestoreProblem.STORE_UNREADABLE)
        setWriting(null, null)
    }

    private fun isWhole(
        found: StoredMessage,
        wanted: StoredMessage,
    ): Boolean {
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

    // A draft the file did not finish.
    private suspend fun discard() {
        val made = draft ?: return
        draft = null
        closeStreams(made)
        remove(made)
    }

    /** Adds what is still waiting. */
    suspend fun end() {
        discard()
        flush()
    }

    private suspend fun flush() {
        if (waiting.isEmpty()) return
        check(chars.toLong())
        val batch = waiting.toList()
        waiting.clear()
        chars = 0
        val notTaken = insert(batch)
        notTaken.forEach { one ->
            check(0)
            if (insert(listOf(one)).isNotEmpty()) refuse()
        }
    }

    // One hold. Returns those the store refused; those not asked for stay to be added at a later run.
    @Suppress("CyclomaticComplexMethod") // Each is one way a single hold can end.
    private suspend fun insert(batch: List<FileMessage>): List<FileMessage> {
        val notTaken = mutableListOf<FileMessage>()
        val inStore = LinkedHashMap<Int, Added>()
        var isSilent = false
        var asked = 0
        hold {
            // Rows above this one are written from here on.
            val mark = (phone.store.highestIds() as? StoreAnswer.Rows)?.value?.sms
            isSilent = mark == null
            val ids = LinkedHashMap<Long, FileMessage>()
            for (message in if (mark == null) emptyList() else batch) {
                if (run.isStopped() || !phone.access.isReady()) break
                asked++
                val id = phone.adding.insertSms(smsOf(message.message))
                if (id > 0) ids[id] = message else notTaken += message
            }
            val rows = HashMap<Long, StoredMessage>()
            isSilent = !readWritten(ids, notTaken, rows) || isSilent
            if (mark != null && notTaken.isNotEmpty()) isSilent = !findWritten(mark, notTaken, ids, rows) || isSilent
            ids.forEach { (id, message) ->
                // Silent: noted as inserted, so that no code of it rings and no chat leaves the archive.
                inStore[message.n] = Added(rows[id] ?: message.message.at(id), message.sendState)
            }
            unsent.write(inStore.values.toList())
            inStore.values.map { it.message }
        }
        inStore.forEach { (n, one) -> run.pairing.added(n, one.message) }
        unsent.followRows(inStore.values.toList())
        count(inStore.size)
        // The next run pairs them and gives them what the file says of them.
        if (isSilent) throw Halt(RestoreProblem.STORE_UNREADABLE)
        if (asked < batch.size) check(0)
        return notTaken
    }

    // A row under a returned id is the added one only if it holds what was meant: the id may be another message's
    // by now. One that does not moves from [ids] to [notTaken]. False where the store does not say.
    private suspend fun readWritten(
        ids: MutableMap<Long, FileMessage>,
        notTaken: MutableList<FileMessage>,
        rows: MutableMap<Long, StoredMessage>,
    ): Boolean {
        val refs = ids.keys.map { MessageRef(MessageKind.SMS, it) }
        val answer = if (refs.isEmpty()) StoreAnswer.Rows(emptyList()) else phone.store.read(refs)
        if (answer !is StoreAnswer.Rows) return false
        answer.value.forEach { rows[it.ref.id] = it }
        val others = ids.filter { (id, message) -> rows[id]?.let { isMeant(it, message.message) } != true }
        others.forEach { (id, message) ->
            ids.remove(id)
            notTaken += message
        }
        return true
    }

    // One that was written although the store said it was not, or under another id than it said: an equal row of
    // this hold that no other has. It moves from [notTaken] to [ids]. All rows written by now are looked through, a
    // page at a time, as others may have come in between. False where the store does not say.
    @Suppress("ReturnCount") // No answer at either question.
    private suspend fun findWritten(
        mark: Long,
        notTaken: MutableList<FileMessage>,
        ids: MutableMap<Long, FileMessage>,
        rows: MutableMap<Long, StoredMessage>,
    ): Boolean {
        // Fixed here, so that messages which go on arriving do not keep the look going.
        val top = (phone.store.highestIds() as? StoreAnswer.Rows)?.value?.sms ?: return false
        var after = mark
        while (notTaken.isNotEmpty() && after < top) {
            val stubs = phone.store.stubs(MessageKind.SMS, after, MOST_ADDED * 2) as? StoreAnswer.Rows ?: return false
            // An empty page is the end of the table.
            after = stubs.value
                .lastOrNull()
                ?.ref
                ?.id ?: top
            val refs = stubs.value.map { it.ref }.filter { it.id <= top && it.id !in ids }
            val page = if (refs.isEmpty()) StoreAnswer.Rows(emptyList()) else phone.store.read(refs)
            if (page !is StoreAnswer.Rows) return false
            page.value.sortedBy { it.ref.id }.forEach { row ->
                val message = notTaken.firstOrNull { isMeant(row, it.message) }
                if (message != null) {
                    ids[row.ref.id] = message
                    rows[row.ref.id] = row
                    notTaken.remove(message)
                }
            }
        }
        return true
    }

    // Sender, direction, date and text, by the exact print. An empty address is as good as none.
    private fun isMeant(
        found: StoredMessage,
        meant: StoredMessage,
    ) = found.box == meant.box && printsOf(found.bare(), own).exact == printsOf(meant.bare(), own).exact

    private suspend fun hold(insert: suspend () -> List<StoredMessage>) {
        var hasRun = false
        val result =
            data.writer.addLocked {
                hasRun = true
                insert()
            }
        // After the insert the messages are in the store, and the next pass gives them their rows.
        if (!hasRun) {
            val isNoAccess = result == WriteResult.NO_ACCESS
            throw Halt(if (isNoAccess) RestoreProblem.NO_ROLE else RestoreProblem.DATA_UNAVAILABLE)
        }
    }

    private fun refusePicture(n: Int) {
        if (isSecondTry) {
            refuse()
        } else {
            refusedPictures += n
            stopIfNothingIsTaken(refusedPictures.size + refused)
        }
    }

    private fun refuse() {
        refused++
        run.onAdded(added, refused)
        if (!isSecondTry) stopIfNothingIsTaken(refusedPictures.size + refused)
    }

    private fun stopIfNothingIsTaken(refused: Int) {
        if (refused >= REFUSED_AT_START && run.pairing.paired() == 0) throw Halt(RestoreProblem.STORE_UNREADABLE)
    }

    private suspend fun count(more: Int) {
        added += more
        data.databases.requireUser { it.restores().addAdded(run.operationId, more) }
        run.onAdded(added, refused)
    }

    private suspend fun setWriting(
        n: Int?,
        trId: String?,
    ) = data.databases.requireUser { it.restores().setWriting(run.operationId, n, trId) }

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

private fun StoredMessage.at(id: Long) =
    StoredMessage(MessageRef(ref.kind, id), box, parties, body, dateMs, dateSentMs, isRead, subId, threadId)

private fun StoredMessage.bare() =
    StoredMessage(
        ref,
        box,
        parties.filter { it.address.isNotEmpty() },
        body,
        dateMs,
        dateSentMs,
        isRead,
        subId,
        threadId,
    )

private fun StoredMessage.movedTo(wanted: StoredMessage) =
    StoredMessage(
        ref,
        wanted.box,
        parties,
        body,
        dateMs,
        dateSentMs,
        wanted.isRead,
        subId,
        threadId,
        subject,
        parts,
        notice,
    )
