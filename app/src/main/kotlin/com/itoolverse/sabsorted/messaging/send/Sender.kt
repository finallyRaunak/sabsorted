package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val lock: Mutex = Mutex(),
) : Sending {
    private val records = SendRecords(databases)
    private val rows = StoreRows(store, records, messages)
    private val drafts = Drafts(records, clock)
    private val undoing = Undo(records, rows, drafts)
    private val handOver = HandOver(records, store, port, access, results, choices, clock)
    private val batch = Batch(records, rows, handOver, undoing)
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
        val leaves: Long,
    )

    /** The sends of one operation in [waiting], with [leaves] as its tap saw it. */
    private class Wait(
        val sendIds: List<Long>,
        val leaves: Long,
    )

    /** Take it when the text is read from the box, and give it to [saveDraft] with that text. */
    fun boxRead(): Long = drafts.mark()

    suspend fun saveDraft(
        mark: Long,
        draft: DraftRow,
    ): Boolean = locked { drafts.save(mark, draft) }

    /**
     * Sends the draft of [chatKey], which must have been saved. The screen empties its box at the tap itself, not
     * when this returns, and puts the text back when the answer is [SendStart.NotSaved].
     */
    suspend fun fromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
    ): SendStart {
        val tap = Tap(drafts.mark(), leaves.get())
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
    ): Boolean = locked { tryAgain(sendId, subId, seenAttempt) }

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

    // Stands until the SIM of a chat is chosen here: the reply then opens the chat.
    override suspend fun simFor(chatKey: String): SimAnswer = SimAnswer.Ask

    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) = results.result(address, code, error)

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) = results.delivery(address, status)

    override suspend fun recover() {
        locked { recovery.run(waiting.keys) }
        withContext(io) { Step.running(STEP) { results.settle() } }
    }

    // A screen that is left must not stop the work half done; only the wait for the lock can be given up.
    private suspend fun <T> locked(work: suspend () -> T): T =
        withContext(io) { Step.running(STEP) { lock.withLock { withContext(NonCancellable) { work() } } } }

    // Later than the one before, so that no two messages of this process share a date.
    private fun nextDateMs() = maxOf(clock(), lastDateMs + 1).also { lastDateMs = it }

    private fun outgoing(
        chatKey: String,
        recipients: List<String>,
        body: String,
        subId: Int?,
    ) = Outgoing(
        chatKey,
        recipients,
        body,
        subId,
        port.sims().firstOrNull { it.subId == subId }?.slot,
        nextDateMs(),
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
        var refusal: SendStart = SendStart.NotSaved
        val sends =
            records.change { dao ->
                val draft = dao.draft(chatKey)
                when {
                    draft?.attachmentFiles != null -> {
                        refusal = SendStart.HasAttachments
                        null
                    }

                    draft == null || draft.body.isBlank() -> {
                        refusal = SendStart.NoDraft
                        null
                    }

                    else -> {
                        dao.deleteDraft(chatKey)
                        dao.create(outgoing(chatKey, recipients, draft.body, subId), owner)
                    }
                }
            }
        return if (sends == null) {
            refusal
        } else {
            drafts.taken(chatKey, tap.draftMark)
            begin(sends, tap)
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

    private suspend fun tryAgain(
        sendId: Long,
        subId: Int?,
        seenAttempt: Int,
    ): Boolean {
        results.bringUpToDate(sendId)
        val send = triable(sendId)?.takeIf { it.attempt == seenAttempt } ?: return false
        val sim = subId ?: send.simSubId
        val isReady = handOver.isAble(sim) && rows.ensure(send)
        return isReady && records.send(sendId)?.let { handOver.hand(it, sim) } == Handed.YES
    }

    private suspend fun triable(sendId: Long): SendRow? {
        val send = records.send(sendId)
        // Left waiting by a commit that failed.
        if (send?.state == SendState.UNDO_WAIT && send.operationId !in waiting) {
            records.move(sendId, SendState.UNDO_WAIT, SendState.FAILED)
        }
        return records.send(sendId)?.takeIf { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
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
