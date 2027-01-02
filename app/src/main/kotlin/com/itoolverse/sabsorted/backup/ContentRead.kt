// One reading of the store by PhoneContent.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.ContentPart
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

private const val MOST_WAITS = 40
private const val PAGE = 500

/** Whole messages held at a time. A picture message is read alone, as its texts may be large. */
private const val SMS_AT_ONCE = 100

/** More picture messages than this that the store never gives, and the reading ends. */
private const val MAX_UNREADABLE = 10

internal fun <T> StoreAnswer<T>.value(): T =
    when (this) {
        is StoreAnswer.Rows -> value
        StoreAnswer.NoAccess -> throw ContentEnded(ContentEnd.NoAccess)
        StoreAnswer.Failed -> throw ContentEnded(ContentEnd.StoreFailed)
    }

@Suppress("LongParameterList") // What one reading reads with.
internal class ContentRead(
    private val store: MessageStore,
    private val content: ContentStore,
    unsent: UnsentStates,
    private val ownNumbers: OwnNumbers,
    private val spool: File,
    /** The ids to read up to, or null for all there are now. */
    private val upTo: HighestIds?,
    /** Null to count only: no record is made and nothing is copied. */
    private val each: (suspend (ContentMessage) -> Unit)?,
    moment: suspend () -> Unit,
) {
    private val again = SecondLook(store, content, moment)
    private val moved = HashSet<MessageRef>()
    private val records = ContentRecords(content, unsent, ownNumbers, spool)
    private val seen = KINDS.associateWith { HashSet<Long>() }
    private val drafts = KINDS.associateWith { HashSet<Long>() }
    private var messages = 0
    private var leftOut = 0
    private var notDownloaded = 0
    private var unreadable = 0
    private var tooLong = 0

    suspend fun run(): ContentEnd {
        val highest = upTo ?: store.highestIds().value()
        // One that is downloaded meanwhile is a new row above the highest id, and its notice is gone.
        val notices = content.notices().value().filter { it <= highest.mms }
        KINDS.forEach { kind -> pages(kind, highest.of(kind)) { take(kind, it.map { stub -> stub.ref.id }) } }
        // What a page did not give is read once more: its id may name another message by now.
        KINDS.forEach { kind ->
            pages(kind, highest.of(kind)) { stubs -> take(kind, missed(kind, stubs)) }
        }
        // One that turns up only now has the id of one deleted since, and is taken like the rest. A message the
        // store still holds or lists after it was asked for ends the reading.
        KINDS.forEach { kind ->
            pages(kind, highest.of(kind)) { stubs ->
                val late = missed(kind, stubs)
                if (late.isEmpty()) return@pages
                take(kind, late)
                // Asked both ways: a store that contradicts itself must not lose a message in silence.
                val held = store.stubsAt(late.map { MessageRef(kind, it) }).value()
                val listed = store.stubs(kind, late.min() - 1, PAGE).value().filter { it.ref.id in late }
                if (missed(kind, held + listed).isNotEmpty()) throw ContentEnded(ContentEnd.StoreFailed)
            }
        }
        notDownloaded += notices.count { it !in seen.getValue(MessageKind.MMS) }
        return ContentEnd.Done(messages, leftOut, notDownloaded, unreadable, tooLong)
    }

    // A draft that has been sent or has failed since is a message now.
    private fun missed(
        kind: MessageKind,
        stubs: List<MessageStub>,
    ): List<Long> =
        stubs
            .filter {
                val id = it.ref.id
                id !in seen.getValue(kind) || (id in drafts.getValue(kind) && it.box != MessageBox.DRAFT)
            }.map { it.ref.id }

    // Each page starts after the last id read, never at a position, so that a removal moves nothing past us.
    private suspend fun pages(
        kind: MessageKind,
        highest: Long,
        page: suspend (List<MessageStub>) -> Unit,
    ) {
        var after = Long.MIN_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            val stubs =
                store
                    .stubs(kind, after, PAGE)
                    .value()
                    .filter { it.ref.id <= highest }
            if (stubs.isEmpty()) return
            page(stubs)
            after = stubs.maxOf { it.ref.id }
        }
    }

    private suspend fun take(
        kind: MessageKind,
        ids: List<Long>,
    ) {
        if (kind == MessageKind.MMS) {
            ids.forEach { picture(MessageRef(kind, it)) }
            return
        }
        ids.chunked(SMS_AT_ONCE).forEach { few ->
            val read = store.read(few.map { MessageRef(kind, it) }).value()
            read.sortedBy { it.ref.id }.forEach { message ->
                currentCoroutineContext().ensureActive()
                if (message.ref.id in few) handOn(message, null)
            }
        }
    }

    // Read alone, and once more when the store does not give it or its parts have changed in between.
    private suspend fun picture(ref: MessageRef) {
        currentCoroutineContext().ensureActive()
        var tried = attempt(ref)
        if (tried != Attempt.TAKEN) tried = attempt(ref)
        when (tried) {
            Attempt.TAKEN -> {
                return
            }

            // Deleted between its read and its parts is not a change.
            Attempt.CHANGED -> {
                // One that is being deleted loses its parts first, and is gone a moment later.
                if (store.isThere(ref) && again.isThere(ref)) throw ContentEnded(ContentEnd.StoreFailed)
            }

            Attempt.NOT_GIVEN -> {
                leaveOut(ref)
            }
        }
    }

    // Only while the store still answers for the message: a silent store is not a broken message.
    private suspend fun leaveOut(ref: MessageRef) {
        if (!store.isThere(ref)) return
        seen.getValue(ref.kind) += ref.id
        if (++unreadable > MAX_UNREADABLE) throw ContentEnded(ContentEnd.StoreFailed)
    }

    private suspend fun attempt(ref: MessageRef): Attempt =
        when (val answer = store.read(listOf(ref))) {
            StoreAnswer.NoAccess -> {
                throw ContentEnded(ContentEnd.NoAccess)
            }

            StoreAnswer.Failed -> {
                Attempt.NOT_GIVEN
            }

            is StoreAnswer.Rows -> {
                val message = answer.value.firstOrNull { it.ref == ref }
                if (message == null) Attempt.TAKEN else withParts(message)
            }
        }

    private suspend fun withParts(message: StoredMessage): Attempt {
        // A draft and a notice hold nothing to copy.
        if (message.box == MessageBox.DRAFT || message.notice != null) {
            handOn(message, null)
            return Attempt.TAKEN
        }
        return when (val answer = content.parts(message.ref.id)) {
            StoreAnswer.NoAccess -> {
                throw ContentEnded(ContentEnd.NoAccess)
            }

            StoreAnswer.Failed -> {
                Attempt.NOT_GIVEN
            }

            is StoreAnswer.Rows -> {
                // A message read with no part at all may have lost them to a delete: it is looked at once more.
                val rows =
                    rowsOf(message, answer.value)?.takeIf {
                        store.isStillAt(message) && (it.isNotEmpty() || again.isStillAt(message))
                    }
                if (rows == null) {
                    Attempt.CHANGED
                } else {
                    handOn(message, rows)
                    Attempt.TAKEN
                }
            }
        }
    }

    /** [rows] are the parts of a picture message, in the order of the message's own. */
    private suspend fun handOn(
        message: StoredMessage,
        rows: List<ContentPart>?,
    ) {
        val id = message.ref.id
        seen.getValue(message.ref.kind) += id
        drafts.getValue(message.ref.kind) -= id
        // A draft was never a message, and what is not downloaded yet holds nothing to keep.
        when {
            message.box == MessageBox.DRAFT -> {
                drafts.getValue(message.ref.kind) += id
            }

            message.notice != null -> {
                notDownloaded++
            }

            each == null -> {
                messages++
            }

            else -> {
                give(message, rows.orEmpty(), each)
            }
        }
    }

    private suspend fun give(
        message: StoredMessage,
        rows: List<ContentPart>,
        to: suspend (ContentMessage) -> Unit,
    ) {
        val prepared = records.of(messages + 1, message, rows)
        if (again.wentMeanwhile(prepared, message, rows)) {
            // A delete does this once to an id. Twice is a store that cannot be relied on.
            if (!moved.add(message.ref)) throw ContentEnded(ContentEnd.StoreFailed)
            // The later looks read whatever is at its id now: nothing, a newer message, or this one after all.
            seen.getValue(message.ref.kind) -= message.ref.id
        } else {
            messages++
            leftOut += prepared.leftOut
            if (prepared.isTooLong) tooLong++
            to(ContentMessage(prepared.record, prepared.parts, message, ownNumbers))
        }
        // What was set aside for this message has served.
        spool.deleteRecursively()
    }
}

/** The looks at a picture message after its reading, some of them after a short [moment]. */
private class SecondLook(
    private val store: MessageStore,
    private val content: ContentStore,
    private val moment: suspend () -> Unit,
) {
    private var waits = 0

    suspend fun isThere(ref: MessageRef): Boolean {
        await()
        return store.isThere(ref)
    }

    suspend fun isStillAt(message: StoredMessage): Boolean {
        await()
        return store.isStillAt(message)
    }

    // A phone may hold thousands of messages without a part: the waits must not use up a run's time.
    private suspend fun await() {
        if (++waits <= MOST_WAITS) moment()
    }

    // A part of a message that is being deleted cannot be read either. Such a message is left out whole, and is
    // not one with a part that the phone has lost. Android takes the parts away before the message, so one with
    // no part left is looked at once more. One that stays is written, with what could not be read counted.
    suspend fun wentMeanwhile(
        prepared: Prepared,
        message: StoredMessage,
        rows: List<ContentPart>,
    ): Boolean {
        val record = prepared.record as? BackupRecord.Mms
        if (record == null || record.parts.none { it.unreadable }) return false
        return !store.isStillAt(message) || (isNoneLeft(message, rows) && !isStillAt(message))
    }

    private suspend fun isNoneLeft(
        message: StoredMessage,
        rows: List<ContentPart>,
    ): Boolean {
        val now = content.parts(message.ref.id).value().mapTo(HashSet()) { it.id }
        return rows.isNotEmpty() && rows.none { it.id in now }
    }
}

private suspend fun MessageStore.isThere(ref: MessageRef) = stubsAt(listOf(ref)).value().isNotEmpty()

// The id of a deleted message is given to a newer one, whose parts are not to be taken for the old one's.
private suspend fun MessageStore.isStillAt(message: StoredMessage) =
    stubsAt(listOf(message.ref)).value().any { it.dateMs == message.dateMs }

private fun HighestIds.of(kind: MessageKind) = if (kind == MessageKind.SMS) sms else mms

private enum class Attempt { TAKEN, NOT_GIVEN, CHANGED }

// By the row of each part, and by place where a message does not say. Null when they do not fit: the message
// changed between the two reads.
private fun rowsOf(
    message: StoredMessage,
    rows: List<ContentPart>,
): List<ContentPart>? {
    if (rows.size != message.parts.size) return null
    val byId = rows.associateBy { it.id }
    return message.parts
        .mapIndexed { place, part -> part.rowId?.let(byId::get) ?: rows[place].takeIf { part.rowId == null } }
        .filterNotNull()
        .takeIf { it.size == rows.size }
}
