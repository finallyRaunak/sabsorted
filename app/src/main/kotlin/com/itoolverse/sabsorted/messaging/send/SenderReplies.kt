package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import kotlin.random.Random

private val GONE = listOf(SendState.SENT, SendState.DELIVERED)

/** How far a reply got. [PARTLY]: handed over for some of the recipients, and in the chat for the others. */
enum class Replied { HANDED_ON, PARTLY, KEPT, LOST }

/**
 * [sendId] is of a send that did not go, where there is one. [isSure]: what did not go surely did not, so that it
 * may be told as "Not sent" and not as "Not sure".
 */
class ReplyOutcome(
    val end: Replied,
    val sendId: Long? = null,
    val isSure: Boolean = false,
)

/** What is saved of a reply. [Unknown]: that cannot be told now, which is not the same as [Nothing]. */
sealed interface Looked {
    data object Unknown : Looked

    data object Nothing : Looked

    class Found(
        val outcome: ReplyOutcome,
    ) : Looked
}

private val NOT_GONE = listOf(SendState.UNDO_WAIT, SendState.FAILED)

/**
 * Made once for a reply and noted with it. Its sends are the operation [id], and are found again by that alone: the
 * phone's clock can go back, and give [dateMs] to another reply.
 */
data class ReplyStamp(
    val dateMs: Long,
    val id: Long,
) {
    /**
     * False for a reply whose note says nothing of its sends: whether it went cannot be known. It is never handed
     * over, nor told as surely not sent.
     */
    val hasId get() = id > 0
}

/** This stamp for a reply of which nothing can be known: no send is saved under the id it is given. */
internal fun ReplyStamp.unknown() = ReplyStamp(dateMs, -id)

/**
 * The stamp of a note that holds no id. [note] is the note itself, so that two stay apart. No send has such an id,
 * which is below zero: what the note is of is then kept again rather than taken for another's.
 */
internal fun stampWithoutId(
    dateMs: Long,
    note: String,
) = ReplyStamp(dateMs, -1L - note.hashCode().toUInt().toLong())

/** A reply saved and handed over, with its stamp named ahead, so that it can be found again. */
interface ReplySends {
    /** A new id, and a date no other message of this process has. Waits for nothing, the send lock included. */
    suspend fun stamp(): ReplyStamp

    /** Saves and hands over. With no SIM in [reply] it is saved as "Not sent". */
    suspend fun send(
        reply: Reply,
        stamp: ReplyStamp,
    ): ReplyOutcome

    /**
     * For a reply that a process which ended may have saved, or handed over: keeps what was not saved, and hands
     * nothing to Android.
     */
    suspend fun settle(
        reply: Reply,
        stamp: ReplyStamp,
    ): ReplyOutcome

    /** How the reply saved under [stamp] stands, changing nothing. */
    suspend fun look(stamp: ReplyStamp): Looked = Looked.Unknown
}

// The one to tell of: its alert must not go with the success of another. So one that surely did not go comes
// before one in doubt, and one still being sent is not named here.
private fun toTell(sends: List<SendRow>) =
    sends.firstOrNull { it.state in NOT_GONE }
        ?: sends.firstOrNull { it.state !in GONE && it.state != SendState.SENDING }

private fun notGone(
    left: SendRow,
    sends: List<SendRow>,
): ReplyOutcome {
    val isPartly =
        left.state != SendState.SENDING && sends.any { it.state in GONE || it.state == SendState.SENDING }
    return ReplyOutcome(if (isPartly) Replied.PARTLY else Replied.KEPT, left.id, left.state in NOT_GONE)
}

/** The replies of [Sender], under its lock. */
@Suppress("LongParameterList") // Each is a part of the sender.
internal class SenderReplies(
    private val records: SendRecords,
    private val rows: StoreRows,
    private val batch: Batch,
    private val store: SendStore,
    private val lock: SendLock,
    private val owner: String,
    private val outgoing: (Reply, Long) -> Outgoing,
    private val nextDateMs: () -> Long,
) : ReplySends {
    override suspend fun stamp() = ReplyStamp(nextDateMs(), Random.nextLong(1, Long.MAX_VALUE))

    override suspend fun send(
        reply: Reply,
        stamp: ReplyStamp,
    ): ReplyOutcome =
        lock.locked {
            val recipients = reply.recipients.distinct()
            if (recipients.isEmpty() || reply.body.isBlank()) {
                ReplyOutcome(Replied.LOST)
            } else {
                saveAndHandOver(outgoing(reply, stamp.dateMs), stamp.id)
            }
        }

    override suspend fun settle(
        reply: Reply,
        stamp: ReplyStamp,
    ): ReplyOutcome =
        lock.locked {
            val message = outgoing(reply, stamp.dateMs)
            val own = records.read { it.sendsOf(stamp.id) }
            // By its print: the text of a send is cleared once it is sent.
            val saved =
                own
                    ?.filter { it.recipient in message.recipients }
                    ?.filter { it.exactPrint == message.exactPrintFor(it.recipient) }
            when {
                // What was saved cannot be told now, so no send is made beside it.
                saved == null -> keepInStore(message, isSure = false)

                saved.isEmpty() -> keep(message, stamp)

                else -> settled(saved)
            }
        }

    override suspend fun look(stamp: ReplyStamp): Looked {
        val saved = lock.locked { records.read { it.sendsOf(stamp.id) } } ?: return Looked.Unknown
        // Still being sent, it will be settled by its result, or by the wait for one.
        val left = toTell(saved)
        return when {
            saved.isEmpty() -> Looked.Nothing
            left == null -> Looked.Found(ReplyOutcome(Replied.HANDED_ON))
            else -> Looked.Found(notGone(left, saved))
        }
    }

    private suspend fun saveAndHandOver(
        message: Outgoing,
        operationId: Long,
    ): ReplyOutcome {
        val sends = records.change { it.create(message, owner, operationId) }
        if (sends == null) {
            val isKept = rows.keep(message) == ReplyEnd.KEPT
            return ReplyOutcome(if (isKept) Replied.KEPT else Replied.LOST, isSure = true)
        }
        val end = if (batch.addRows(sends)) batch.handAll(sends) else batch.giveBackOrFail(sends)
        val handed = (end as? SendStart.HandedOver)?.sendIds.orEmpty()
        val left = sends.map { it.id }.filterNot { it in handed }
        val isGivenBack = end == SendStart.GivenBack
        // The one that was tried may be in doubt, where Android threw.
        val isSure = isGivenBack || left.firstOrNull()?.let { records.send(it)?.state } == SendState.FAILED
        return when {
            left.isEmpty() -> ReplyOutcome(Replied.HANDED_ON)

            handed.isNotEmpty() -> ReplyOutcome(Replied.PARTLY, left.first(), isSure)

            // Given back to the draft, the sends are gone.
            else -> ReplyOutcome(Replied.KEPT, left.first().takeUnless { isGivenBack }, isSure)
        }
    }

    // What still waits is not sent any more. A send in doubt may not have gone, and counts as kept.
    private suspend fun settled(sends: List<SendRow>): ReplyOutcome {
        sends.filter { it.state == SendState.UNDO_WAIT || it.state == SendState.FAILED }.forEach { rows.ensure(it) }
        sends.map { it.operationId }.distinct().forEach { records.failWaiting(it) }
        val left = toTell(sends) ?: sends.firstOrNull { it.state == SendState.SENDING }
        return if (left == null) ReplyOutcome(Replied.HANDED_ON) else notGone(left, sends)
    }

    // As a send that is not handed over, so that the person can try it again. A row that is there is taken up.
    // Where it cannot be known whether it went, the send is in doubt rather than "Not sent".
    private suspend fun keep(
        message: Outgoing,
        stamp: ReplyStamp,
    ): ReplyOutcome {
        val isInDraft = isInDraft(message)
        val sends = if (isInDraft) null else records.change { it.createKept(message, owner, stamp) }
        if (sends != null) {
            sends.forEach { rows.ensure(it) }
            if (stamp.hasId) records.failWaiting(stamp.id)
        }
        return when {
            isInDraft -> ReplyOutcome(Replied.KEPT, isSure = stamp.hasId)
            sends == null -> keepInStore(message, isSure = stamp.hasId)
            else -> ReplyOutcome(Replied.KEPT, sends.first().id, isSure = stamp.hasId)
        }
    }

    // Where the store refused the reply it went before what the draft held.
    private suspend fun isInDraft(message: Outgoing): Boolean {
        val body = records.read { it.draft(message.chatKey) }?.body
        return body == message.body || body?.startsWith(message.body + "\n") == true
    }

    // A row that is there already, on whatever SIM, is not written again.
    private fun keepInStore(
        message: Outgoing,
        isSure: Boolean,
    ): ReplyOutcome {
        val isKept =
            message.recipients
                .map { recipient ->
                    val sms = OutgoingSms(recipient, message.body, message.dateMs, message.subId)
                    val found = (store.findOnAnySim(sms) as? StoreAnswer.Rows)?.value.orEmpty()
                    found.isNotEmpty() || store.insertFailed(sms) > 0
                }.all { it }
        return ReplyOutcome(if (isKept) Replied.KEPT else Replied.LOST, isSure = isSure)
    }
}

// Call inside one transaction: a send in doubt is never seen as one that waits.
private suspend fun SendDao.createKept(
    message: Outgoing,
    owner: String,
    stamp: ReplyStamp,
): List<SendRow> {
    val sends = create(message, owner, stamp.id)
    if (!stamp.hasId) {
        sends.forEach { move(it.id, SendState.UNDO_WAIT, SendState.UNKNOWN) }
        follow(stamp.id)
    }
    return sends
}
