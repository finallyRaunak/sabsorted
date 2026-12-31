package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

private const val STEP = "sending"
private const val LATE_LIMIT_MS = 30_000L

/** The undo time while the settings have never been read: the shortest there is to choose. */
private const val UNREAD_UNDO_MS = 3_000L

/**
 * The send steps. A message goes to Android at most once, and only by a tap or by the undo timer of the process
 * that took the tap; its state is saved first. All of it runs under [lock], which comes before every other lock.
 */
@Suppress("LongParameterList", "TooManyFunctions") // Each is one thing from outside, or one act.
class Sender(
    databases: DatabaseAccess,
    private val store: SendStore,
    messages: MessageStore,
    private val port: SmsPort,
    private val access: SmsAccess,
    private val results: ResultRecorder,
    private val choices: suspend () -> SendChoices,
    private val timer: UndoTimer,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher,
    notes: DraftNotes,
    draftKeys: DraftKeys,
    internal val lock: Mutex = Mutex(),
) : Sending {
    private val records = SendRecords(databases)
    private val rows = StoreRows(store, records, messages)
    private val sendLock = SendLock(lock, io)
    private val storeDrafts = StoreDrafts(store, records, notes, draftKeys)
    val drafts =
        Drafts(databases, records, storeDrafts, DraftMoves(records, storeDrafts, draftKeys, clock), sendLock, clock)
    val sims = SimChoice(records, port, choices, io)
    private val undoing = Undo(records, rows, drafts)
    private val handOver = HandOver(records, store, port, access, results, choices, clock)
    private val batch = Batch(records, rows, handOver, undoing)
    private val retrying = Retry(records, rows, handOver, results)
    private val recovery = SendRecovery(records, rows, store, messages)
    private val owner = UUID.randomUUID().toString()

    /**
     * The operations whose undo time is counted here, oldest first. Only these can be undone
     * or handed over by the timer. Read and changed under [lock] alone, and no database is asked before one is
     * taken out.
     */
    private val waiting = LinkedHashMap<Long, Wait>()

    /** How often the app went off screen. */
    private val leaves = AtomicLong()
    private var lastUndoMs: Long? = null
    private var lastDateMs = 0L

    /** What a tap saw, taken before it waits for the lock. */
    private class Tap(
        val draftMark: Long,
        val seen: Long,
        val leaves: Long,
    )

    /** The sends of one operation in [waiting], with [leaves] as its tap saw it. */
    private class Wait(
        val sendIds: List<Long>,
        val leaves: Long,
    )

    /**
     * Sends the draft of [chatKey], which must have been saved. The screen empties its box at the tap itself, not
     * when this returns; what it does with each answer is written beside [BoxText]. [seen] is that of the draft
     * the box shows. [tappedAt] is [Drafts.boxRead] taken at the tap, which the emptied box has as its seen once
     * the draft was taken: what is given back to it later is greater, and so is put before what has been typed
     * since.
     */
    suspend fun fromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        seen: Long,
        tappedAt: Long,
    ): SendStart {
        val tap = Tap(tappedAt, seen, leaves.get())
        return locked { startFromBox(chatKey, recipients.distinct(), subId, tap) }
    }

    /**
     * Another try of a message that failed or may not have gone. [seenAttempt] is the attempt the person saw when
     * tapping: nothing is done when the send has moved on. True when Android was called.
     */
    suspend fun retry(
        sendId: Long,
        subId: Int?,
        seenAttempt: Int,
    ): Boolean =
        locked {
            val isHanded = retrying.run(sendId, subId, seenAttempt, waiting.keys)
            // A SIM named for another try is the person's choice for the chat.
            if (isHanded && subId != null) records.send(sendId)?.let { sims.remember(it.chatKey, subId) }
            isHanded
        }

    /** True when the text is back in the box. */
    suspend fun undo(sendId: Long): Boolean =
        locked {
            val operation = waitingWith(sendId)
            operation != null && takeBack(operation)
        }

    /** The whole app went off screen: nothing that still waits is sent. */
    suspend fun leftTheApp() {
        leaves.incrementAndGet()
        locked { takeBackLeft() }
    }

    suspend fun timeUp(sendId: Long): Unit =
        locked {
            val operation = waitingWith(sendId)
            when {
                operation == null -> {}

                // Left while the timer waited for the lock: what waited then is given back, not sent.
                waiting.getValue(operation).leaves != leaves.get() -> {
                    takeBackLeft()
                }

                else -> {
                    endWait(operation, sendId)
                }
            }
        }

    override suspend fun reply(reply: Reply): ReplyEnd = locked { startReply(reply) }

    override suspend fun simFor(chatKey: String): SimAnswer = sims.forChat(chatKey)

    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) {
        results.result(address, code, error)
        drafts.removeSent()
    }

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) = results.delivery(address, status)

    override suspend fun recover() {
        locked { recovery.run(waiting.keys) }
        withContext(io) { Step.running(STEP) { results.settle() } }
        drafts.removeSent()
    }

    private suspend fun <T> locked(work: suspend () -> T): T = sendLock.locked(work)

    // Later than the one before, so that no two messages of this process share a date.
    private fun nextDateMs() = maxOf(clock(), lastDateMs + 1).also { lastDateMs = it }

    private fun outgoing(
        chatKey: String,
        recipients: List<String>,
        body: String,
        subId: Int?,
        dateMs: Long = nextDateMs(),
    ) = Outgoing(
        chatKey,
        recipients,
        body,
        subId,
        port.sims()?.firstOrNull { it.subId == subId }?.slot,
        dateMs,
    )

    private fun waitingWith(sendId: Long) = waiting.entries.firstOrNull { sendId in it.value.sendIds }?.key

    private suspend fun startFromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        tap: Tap,
    ): SendStart =
        when {
            !access.isReady() -> SendStart.NoRole
            recipients.isEmpty() -> SendStart.NoDraft
            else -> sendDraft(chatKey, recipients, subId, tap)
        }

    private suspend fun sendDraft(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        tap: Tap,
    ): SendStart {
        val dateMs = nextDateMs()
        val refusal =
            when {
                drafts.isNewerThan(chatKey, tap.seen) -> SendStart.DraftChanged

                // Noted first: a draft of another app that was copied into this one must not show again.
                !drafts.sending(chatKey, dateMs) -> SendStart.NotSaved

                else -> null
            }
        return refusal ?: takeDraft(chatKey, recipients, subId, tap, dateMs)
    }

    private suspend fun takeDraft(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        tap: Tap,
        dateMs: Long,
    ): SendStart {
        val took =
            records.takeDraft(chatKey, owner) { body -> outgoing(chatKey, recipients, body, subId, dateMs) }
        return when (took) {
            is Took.Nothing -> {
                took.why
            }

            is Took.Sends -> {
                drafts.taken(chatKey, tap.draftMark)
                sims.remember(chatKey, subId)
                begin(took.sends, tap)
            }
        }
    }

    /** Writes the rows of a send from the box, then waits or hands over. */
    private suspend fun begin(
        sends: List<SendRow>,
        tap: Tap,
    ): SendStart {
        val isWritten = batch.addRows(sends)
        val undoMs = undoMs()
        return when {
            !isWritten -> batch.giveBackOrFail(sends)
            undoMs > 0 -> startWait(sends, undoMs, tap)
            else -> batch.handAll(sends)
        }
    }

    // Settings that cannot be read must not take the undo time away.
    private suspend fun undoMs(): Long {
        val read = orNull { choices() }?.undoMs
        if (read != null) lastUndoMs = read
        return read ?: lastUndoMs ?: UNREAD_UNDO_MS
    }

    private suspend fun startWait(
        sends: List<SendRow>,
        undoMs: Long,
        tap: Tap,
    ): SendStart {
        val operation = sends.first().operationId
        val until = port.elapsedMs() + undoMs
        val isSaved = records.change { it.setUndo(operation, until, port.bootCount()) } != null
        // Left since the tap: there is nobody to see the wait, or to undo.
        if (!isSaved || leaves.get() != tap.leaves) return batch.giveBackOrFail(sends)
        waiting[operation] = Wait(sends.map { it.id }, tap.leaves)
        val first = sends.first().id
        timer.start(undoMs) { timeUp(first) }
        return SendStart.Waiting(sends.map { it.id }, undoMs)
    }

    private suspend fun takeBack(operation: Long): Boolean {
        // First, so that whatever fails after this the timer cannot send it.
        waiting.remove(operation)
        val isBack = undoing.giveBack(operation)
        if (!isBack) records.failWaiting(operation)
        return isBack
    }

    // Newest first, so that the oldest text ends at the top of the box.
    private suspend fun takeBackLeft() {
        val now = leaves.get()
        waiting.keys.reversed().forEach { if (waiting.getValue(it).leaves != now) takeBack(it) }
    }

    private suspend fun endWait(
        operation: Long,
        sendId: Long,
    ) {
        val send = records.send(sendId)
        val until = send?.undoUntil
        val late = until?.let { port.elapsedMs() - it }
        val isSameBoot = send != null && send.bootCount == port.bootCount()
        if (isSameBoot && late != null && late < 0) {
            timer.start(-late) { timeUp(sendId) }
            return
        }
        // Out before anything else: without a timer it must not stay.
        waiting.remove(operation)
        val isInTime = isSameBoot && late != null && late <= LATE_LIMIT_MS
        val sends = if (isInTime) records.read { it.sendsOf(operation) } else null
        if (sends == null) records.failWaiting(operation) else batch.handAll(sends)
    }

    private suspend fun startReply(reply: Reply): ReplyEnd {
        val recipients = reply.recipients.distinct()
        if (recipients.isEmpty() || reply.body.isBlank()) return ReplyEnd.LOST
        val message = outgoing(reply.chatKey, recipients, reply.body, reply.subId)
        val sends = records.change { it.create(message, owner) }
        return if (sends == null) rows.keep(message) else handOverReply(sends)
    }

    private suspend fun handOverReply(sends: List<SendRow>): ReplyEnd {
        val end = if (batch.addRows(sends)) batch.handAll(sends) else batch.giveBackOrFail(sends)
        return if (end is SendStart.HandedOver) ReplyEnd.HANDED_ON else ReplyEnd.KEPT
    }
}
