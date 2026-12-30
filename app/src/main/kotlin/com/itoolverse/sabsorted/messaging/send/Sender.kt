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

private const val STEP = "sending"
private const val LATE_LIMIT_MS = 30_000L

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
    private val rows = StoreRows(store, records)
    private val drafts = Drafts(records, clock)
    private val undoing = Undo(records, rows, drafts)
    private val handOver = HandOver(records, store, port, access, results, choices, clock)
    private val recovery = SendRecovery(records, rows, store, messages)
    private val owner = UUID.randomUUID().toString()

    /** The operations whose undo time is counted here. Only these can be undone or handed over by the timer. */
    private val waiting = mutableSetOf<Long>()
    private var lastDateMs = 0L

    /** Take it when the text is read from the box, and give it to [saveDraft] with that text. */
    fun boxRead(): Long = drafts.mark()

    suspend fun saveDraft(
        mark: Long,
        draft: DraftRow,
    ): Boolean = locked { drafts.save(mark, draft) }

    /** Sends the draft of [chatKey], which must have been saved. */
    suspend fun fromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
    ): SendStart = locked { startFromBox(chatKey, recipients.distinct(), subId) }

    /** Another try of a message that failed or may not have gone. True when Android was called. */
    suspend fun retry(
        sendId: Long,
        subId: Int?,
    ): Boolean = locked { tryAgain(sendId, subId) }

    /** True when the text is back in the box. */
    suspend fun undo(sendId: Long): Boolean =
        locked {
            val operation = records.send(sendId)?.operationId
            operation != null && waiting.remove(operation) && takeBack(operation)
        }

    /** The whole app went off screen: nothing that still waits is sent. */
    suspend fun leftTheApp() =
        locked {
            waiting.toList().forEach {
                waiting.remove(it)
                takeBack(it)
            }
        }

    suspend fun timeUp(sendId: Long): Unit =
        locked {
            val send = records.send(sendId)
            if (send != null && send.operationId in waiting) endWait(send)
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
        locked { recovery.run(waiting) }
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

    private suspend fun startFromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
    ): SendStart =
        when {
            !access.isReady() -> SendStart.NoRole
            recipients.isEmpty() -> SendStart.NoDraft
            else -> sendDraft(chatKey, recipients, subId)
        }

    private suspend fun sendDraft(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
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
            drafts.taken(chatKey)
            begin(sends)
        }
    }

    /** Writes the rows of a send from the box, then waits or hands over. */
    private suspend fun begin(sends: List<SendRow>): SendStart {
        val isWritten = addRows(sends)
        val undoMs = (orNull { choices() } ?: SendChoices()).undoMs
        return when {
            !isWritten -> giveBackOrFail(sends.first().operationId, sends)
            undoMs > 0 -> startWait(sends, undoMs)
            else -> handAll(sends)
        }
    }

    /** Every row is written before any send is handed over. */
    private suspend fun addRows(sends: List<SendRow>) = sends.all { rows.add(it) }

    private suspend fun giveBackOrFail(
        operation: Long,
        sends: List<SendRow>,
    ): SendStart {
        if (undoing.giveBack(operation)) return SendStart.GivenBack
        records.failWaiting(operation)
        return SendStart.NotSent(sends.map { it.id })
    }

    private suspend fun startWait(
        sends: List<SendRow>,
        undoMs: Long,
    ): SendStart {
        val operation = sends.first().operationId
        val until = port.elapsedMs() + undoMs
        val isSaved = records.change { it.setUndo(operation, until, port.bootCount()) } != null
        if (!isSaved) return giveBackOrFail(operation, sends)
        waiting += operation
        val first = sends.first().id
        timer.start(undoMs) { timeUp(first) }
        return SendStart.Waiting(sends.map { it.id }, undoMs)
    }

    private suspend fun takeBack(operation: Long): Boolean {
        val isBack = undoing.giveBack(operation)
        // The person took it back: it must not be sent, even where that cannot be saved.
        if (!isBack) records.failWaiting(operation)
        return isBack
    }

    private suspend fun endWait(send: SendRow) {
        val isSameBoot = send.bootCount == port.bootCount()
        val late = port.elapsedMs() - (send.undoUntil ?: return)
        if (isSameBoot && late < 0) {
            timer.start(-late) { timeUp(send.id) }
        } else {
            waiting -= send.operationId
            if (isSameBoot && late <= LATE_LIMIT_MS) {
                records.read { it.sendsOf(send.operationId) }?.let { handAll(it) }
            } else {
                records.failWaiting(send.operationId)
            }
        }
    }

    /** Hands over those of [sends], one message, that still wait. */
    private suspend fun handAll(sends: List<SendRow>): SendStart {
        val ids = sends.map { it.id }
        val handed = mutableListOf<Long>()
        val isSaved = ids.all { handOne(it, handed) }
        val operation = sends.first().operationId
        // With somebody handed over already, nothing is given back.
        val isBack = !isSaved && handed.isEmpty() && undoing.giveBack(operation)
        if (!isSaved && !isBack) records.failWaiting(operation)
        return when {
            isBack -> SendStart.GivenBack
            handed.isEmpty() -> SendStart.NotSent(ids)
            else -> SendStart.HandedOver(handed, isAllHandedOver = handed.size == ids.size)
        }
    }

    /** False when a commit failed, so that nothing more is to be handed over. */
    private suspend fun handOne(
        sendId: Long,
        handed: MutableList<Long>,
    ): Boolean {
        val send = records.send(sendId)
        if (send != null && send.state != SendState.UNDO_WAIT) return true
        val result = send?.let { handOver.hand(it, it.simSubId) } ?: Handed.NOT_SAVED
        if (result == Handed.YES) handed += sendId
        if (result == Handed.UNABLE) records.move(sendId, SendState.UNDO_WAIT, SendState.FAILED)
        return result != Handed.NOT_SAVED
    }

    private suspend fun tryAgain(
        sendId: Long,
        subId: Int?,
    ): Boolean {
        val send = triable(sendId) ?: return false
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
        val end = if (addRows(sends)) handAll(sends) else giveBackOrFail(sends.first().operationId, sends)
        return if (end is SendStart.HandedOver) ReplyEnd.HANDED_ON else ReplyEnd.KEPT
    }
}
