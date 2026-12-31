// Sending a picture message, to one person or to a group. The law is that of an SMS (see Sender): the state is
// saved first, a message goes to Android only by a tap or by the undo timer of the process that took the tap, and
// all of it runs under the one send lock. What takes long, making pictures smaller, is done before, under no lock.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.hand.Step
import com.itoolverse.sabsorted.messaging.send.Handed
import com.itoolverse.sabsorted.messaging.send.RESULT_SIM_GONE
import com.itoolverse.sabsorted.messaging.send.SendRecords
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.follow
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

private const val STEP = "sending-picture"
private const val LATE_LIMIT_MS = 30_000L
private const val UNREAD_UNDO_MS = 3_000L
private const val MILLIS_IN_SECOND = 1_000L
private const val PDU_PREFIX = "p"
private const val ID_LENGTH = 16

@Suppress("TooManyFunctions") // Each is one act, or one step of one.
class PictureSender(
    private val parts: PictureSendParts,
) {
    private val records = SendRecords(parts.databases)
    private val rows = PictureRows(parts.store, parts.databases, parts.files)
    private val drafts = parts.sender.drafts
    private val handOver =
        PictureHandOver(
            records,
            parts.store,
            parts.files,
            parts.port,
            parts.sendPort,
            parts.access,
            parts.results,
            parts.clock,
        )
    private val retrying = PictureRetry(parts, records, rows, handOver)
    private val recovery = PictureRecovery(records, rows, parts.store, parts.files, ::takeBack)
    private val owner = UUID.randomUUID().toString()

    /** The sends whose undo time is counted here, with the leaves their tap saw. Under the lock alone. */
    private val waiting = LinkedHashMap<Long, Long>()
    private val leaves = AtomicLong()
    private var lastChoices: PictureChoices? = null

    private class Tap(
        val draftMark: Long,
        val leaves: Long,
    )

    /** What a tap is about to send, made before the lock is taken. */
    private class Prepared(
        val draft: DraftRow,
        val to: List<String>,
        val sim: Sim,
        val transactionId: String,
        val file: String,
    )

    /**
     * Sends the draft of [chatKey], text and files, which must have been saved. [asGroup] is null to go by the
     * setting. [isListConfirmed]: the person has said that [recipients] holds only others, after
     * [PictureRefusal.OwnNumberUnknown] or [PictureRefusal.OwnNumberUnclear].
     */
    suspend fun fromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        asGroup: Boolean? = null,
        isListConfirmed: Boolean = false,
    ): PictureStart {
        val tap = Tap(drafts.mark(), leaves.get())
        return withContext(parts.io) {
            Step.running(STEP) {
                val draft = records.read { it.draft(chatKey) }
                val choices = choices()
                val group = asGroup ?: choices?.isGroupAsPicture
                when {
                    !parts.access.isReady() -> {
                        PictureStart.NoRole
                    }

                    draft == null || (draft.body.isBlank() && draft.attachmentFiles == null) -> {
                        PictureStart.NoDraft
                    }

                    group == null -> {
                        PictureStart.NotSaved
                    }

                    else -> {
                        val hasFiles = draft.attachmentFiles != null
                        val asked = Asked(recipients, hasFiles, group, subId, isListConfirmed)
                        prepareAndSend(draft, asked, choices?.limitKb, tap)
                    }
                }
            }
        }
    }

    @Suppress("ReturnCount") // Each thing that stops it before anything is saved.
    private suspend fun prepareAndSend(
        draft: DraftRow,
        asked: Asked,
        limitKb: Int?,
        tap: Tap,
    ): PictureStart {
        val sims = parts.port.sims() ?: return refused(PictureRefusal.SimUnknown)
        val sim = sims.firstOrNull { it.subId == asked.subId } ?: return refused(PictureRefusal.SimGone)
        val limits = parts.limits.of(sim.subId)
        val to =
            when (val plan = planSend(asked, limits, orNull { parts.ownNumbers() })) {
                is SendPlan.Sms -> return PictureStart.UseSms(plan.to)
                is SendPlan.Refused -> return refused(plan.reason)
                is SendPlan.Picture -> plan.to
            }
        val transactionId =
            "T" +
                UUID
                    .randomUUID()
                    .toString()
                    .filter { it != '-' }
                    .take(ID_LENGTH)
        val attached = attachmentsOf(draft.attachmentFiles)
        val made = parts.composer.compose(transactionId, to, draft.body, attached, limits.withLimit(limitKb))
        if (made is Composition.Refused) return refused(made.reason)
        val file = parts.files.newName(PDU_PREFIX)
        return try {
            if (parts.files.write(file, (made as Composition.Made).pdu)) {
                locked { commit(Prepared(draft, to, sim, transactionId, file), tap) }
            } else {
                PictureStart.NotSaved
            }
        } finally {
            parts.files.made(file)
        }
    }

    private fun refused(reason: PictureRefusal) = PictureStart.Refused(reason)

    /** Step 1: the send takes the draft's place in one transaction. Without it the encoded message goes. */
    private suspend fun commit(
        prepared: Prepared,
        tap: Tap,
    ): PictureStart {
        val chatKey = prepared.draft.chatKey
        var refusal: PictureStart = PictureStart.NotSaved
        val send = row(prepared)
        val isSaved =
            send != null &&
                records.change { dao ->
                    val draft = dao.draft(chatKey)
                    if (draft == null) refusal = PictureStart.NoDraft
                    // Changed while the pictures were made smaller: what was made is not what the box holds.
                    val isSame =
                        draft != null &&
                            draft.body == prepared.draft.body &&
                            draft.attachmentFiles == prepared.draft.attachmentFiles
                    if (!isSame) return@change null
                    dao.deleteDraft(chatKey)
                    dao.create(send, owner)
                } != null
        if (send == null || !isSaved) {
            parts.files.delete(prepared.file)
            return refusal
        }
        drafts.taken(chatKey, tap.draftMark)
        return begin(send, tap)
    }

    /** The send as it is saved, its prints made of the row that the store will be given. */
    private fun row(prepared: Prepared): SendRow? {
        val id = newId()
        // A picture message's date is in whole seconds.
        val dateMs = parts.clock() / MILLIS_IN_SECOND * MILLIS_IN_SECOND
        val unsaved =
            SendRow(
                id = id,
                operationId = newId(),
                chatKey = prepared.draft.chatKey,
                recipient = prepared.to.joinToString("\n"),
                kind = MessageKind.MMS,
                fingerprint = "",
                exactPrint = "",
                body = prepared.draft.body,
                attachmentFiles = prepared.draft.attachmentFiles,
                transactionId = prepared.transactionId,
                messageDateMs = dateMs,
                simSlot = prepared.sim.slot,
                simSubId = prepared.sim.subId,
                state = SendState.UNDO_WAIT,
                pduFile = prepared.file,
            )
        return rows.message(unsaved)?.let { unsaved.printed(asStored(it, dateMs)) }
    }

    /** Step 2, then the wait or the hand-over. */
    private suspend fun begin(
        send: SendRow,
        tap: Tap,
    ): PictureStart {
        val isWritten = rows.ensure(send)
        val undoMs = lastChoices?.undoMs ?: UNREAD_UNDO_MS
        return when {
            !isWritten -> giveBackOrFail(send)
            undoMs > 0 -> startWait(send, undoMs, tap)
            else -> hand(send.id)
        }
    }

    private suspend fun giveBackOrFail(send: SendRow): PictureStart {
        if (takeBack(send)) return PictureStart.GivenBack
        rows.ensure(send)
        fail(send, isSimGone = false)
        return PictureStart.NotSent(send.id)
    }

    private suspend fun startWait(
        send: SendRow,
        undoMs: Long,
        tap: Tap,
    ): PictureStart {
        val until = parts.port.elapsedMs() + undoMs
        val isSaved = records.change { it.setUndo(send.operationId, until, parts.port.bootCount()) } != null
        // Left since the tap: there is nobody to see the wait, or to undo.
        if (!isSaved || leaves.get() != tap.leaves) return giveBackOrFail(send)
        waiting[send.id] = tap.leaves
        parts.timer.start(undoMs) { timeUp(send.id) }
        return PictureStart.Waiting(send.id, undoMs)
    }

    /** True when the message is back in the box. */
    suspend fun undo(sendId: Long): Boolean =
        locked {
            val send = records.send(sendId)
            val isWaiting = waiting.remove(sendId) != null
            val isBack = isWaiting && send != null && takeBack(send)
            if (isWaiting && !isBack && send != null) fail(send, isSimGone = false)
            isBack
        }

    /** The whole app went off screen: nothing that still waits is sent. */
    suspend fun leftTheApp() {
        leaves.incrementAndGet()
        locked { takeBackLeft() }
    }

    suspend fun timeUp(sendId: Long): Unit =
        locked {
            val tapped = waiting[sendId]
            when {
                tapped == null -> {}

                tapped != leaves.get() -> {
                    takeBackLeft()
                }

                else -> {
                    endWait(sendId)
                }
            }
        }

    private suspend fun takeBackLeft() {
        val now = leaves.get()
        waiting.keys.reversed().filter { waiting.getValue(it) != now }.forEach { id ->
            // Out first, so that whatever fails after this the timer cannot send it.
            waiting.remove(id)
            val send = records.send(id)
            if (send != null && !takeBack(send)) fail(send, isSimGone = false)
        }
    }

    private suspend fun endWait(sendId: Long) {
        val send = records.send(sendId)
        val late = send?.undoUntil?.let { parts.port.elapsedMs() - it }
        val isSameBoot = send != null && send.bootCount == parts.port.bootCount()
        if (isSameBoot && late != null && late < 0) {
            parts.timer.start(-late) { timeUp(sendId) }
            return
        }
        waiting.remove(sendId)
        if (isSameBoot && late != null && late <= LATE_LIMIT_MS) {
            hand(sendId)
        } else if (send != null) {
            fail(send, isSimGone = false)
        }
    }

    /** Only while the send waits: the message is then in the box again and its row and encoded copy go. */
    private suspend fun takeBack(send: SendRow): Boolean {
        val given =
            records.change { dao ->
                val current = dao.send(send.id)
                if (current == null || current.state != SendState.UNDO_WAIT) return@change null
                dao.move(current.id, SendState.UNDO_WAIT, SendState.DRAFT)
                drafts.putBack(dao, listOf(current))
                current
            } ?: return false
        drafts.gaveBack(given.chatKey, given.body.orEmpty())
        records.send(given.id)?.let { rows.drop(it) }
        return true
    }

    private suspend fun fail(
        send: SendRow,
        isSimGone: Boolean,
    ) {
        records.change { dao ->
            val isMoved = dao.move(send.id, SendState.UNDO_WAIT, SendState.FAILED) == 1
            // Kept as a part of its own, so that the reason can still be told.
            if (isMoved && isSimGone) {
                dao.insertParts(listOf(SendPartRow(send.id, send.attempt, 0, RESULT_SIM_GONE)))
            }
            dao.follow(send.operationId)
        }
    }

    private fun isSimGone(subId: Int?) = parts.access.isReady() && parts.port.sims()?.none { it.subId == subId } == true

    /** Hands over a send that still waits. */
    private suspend fun hand(sendId: Long): PictureStart {
        val send = records.send(sendId) ?: return PictureStart.NotSent(sendId)
        return when (handOver.hand(send, send.simSubId)) {
            Handed.YES -> {
                PictureStart.HandedOver(sendId)
            }

            Handed.NOT_SAVED -> {
                giveBackOrFail(send)
            }

            Handed.NO -> {
                PictureStart.NotSent(sendId)
            }

            Handed.UNABLE -> {
                fail(send, isSimGone(send.simSubId))
                PictureStart.NotSent(sendId)
            }
        }
    }

    /**
     * Another try of a message that failed or may not have gone, on [subId] or the SIM it was on. [seenAttempt]
     * is the attempt the person saw when tapping: nothing is done when the send has moved on.
     */
    suspend fun retry(
        sendId: Long,
        subId: Int?,
        seenAttempt: Int,
    ): PictureStart = locked { retrying.run(sendId, subId, seenAttempt, waiting.keys) }

    /** At each start: settles what an ended process left, and hands nothing over. */
    suspend fun recover() {
        locked { recovery.run(waiting.keys) }
    }

    // Settings that cannot be read must not take the undo time away, nor change how a group is written to.
    private suspend fun choices(): PictureChoices? =
        (orNull { parts.choices() } ?: lastChoices).also { lastChoices = it }

    private suspend fun <T> locked(work: suspend () -> T): T =
        withContext(parts.io) {
            Step.running(STEP) { parts.sender.lock.withLock { withContext(NonCancellable) { work() } } }
        }
}
