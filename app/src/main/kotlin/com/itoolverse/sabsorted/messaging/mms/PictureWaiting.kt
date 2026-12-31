// What becomes of a picture message once it is saved: its row, the undo time, the hand-over, or back to the box.
// All of it under the send lock.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.hand.Step
import com.itoolverse.sabsorted.messaging.send.Handed
import com.itoolverse.sabsorted.messaging.send.RESULT_CUT_OFF
import com.itoolverse.sabsorted.messaging.send.RESULT_SIM_GONE
import com.itoolverse.sabsorted.messaging.send.SendLock
import com.itoolverse.sabsorted.messaging.send.SendRecords
import com.itoolverse.sabsorted.messaging.send.follow
import com.itoolverse.sabsorted.messaging.send.untilWritten
import java.util.concurrent.atomic.AtomicLong

private const val LATE_LIMIT_MS = 30_000L

@Suppress("TooManyFunctions") // Each is one act, or one step of one.
internal class PictureWaiting(
    private val parts: PictureSendParts,
    private val records: SendRecords,
    private val rows: PictureRows,
    private val handOver: PictureHandOver,
    private val lock: SendLock,
    /** What the undo timer runs; it takes the lock. */
    private val onTimer: suspend (Long) -> Unit,
) {
    private val drafts = parts.sender.drafts

    /** The sends whose undo time is counted here, with the leaves their tap saw. Under the lock alone. */
    private val waiting = LinkedHashMap<Long, Long>()
    private val leaves = AtomicLong()

    val ids: Set<Long> get() = waiting.keys

    fun leaves() = leaves.get()

    /** Without the lock: a timer that gets the lock first sees it. */
    fun countLeaving() {
        leaves.incrementAndGet()
    }

    /** Step 2, then the wait or the hand-over. */
    suspend fun begin(
        send: SendRow,
        seenLeaves: Long,
        undoMs: Long,
    ): PictureStart {
        val isWritten = rows.ensure(send)
        return when {
            !isWritten -> giveBackOrFail(send)
            undoMs > 0 -> startWait(send, undoMs, seenLeaves)
            else -> hand(send.id)
        }
    }

    private suspend fun giveBackOrFail(send: SendRow): PictureStart {
        if (takeBack(send)) return PictureStart.GivenBack
        rows.ensure(send)
        fail(send)
        return PictureStart.NotSent(send.id)
    }

    private suspend fun startWait(
        send: SendRow,
        undoMs: Long,
        seenLeaves: Long,
    ): PictureStart {
        val until = parts.port.elapsedMs() + undoMs
        val isSaved = records.change { it.setUndo(send.operationId, until, parts.port.bootCount()) } != null
        // Left since the tap: there is nobody to see the wait, or to undo.
        if (!isSaved || leaves.get() != seenLeaves) return giveBackOrFail(send)
        waiting[send.id] = seenLeaves
        parts.timer.start(undoMs) { onTimer(send.id) }
        return PictureStart.Waiting(send.id, undoMs)
    }

    suspend fun undo(sendId: Long): Boolean {
        val send = records.send(sendId)
        val isWaiting = waiting.remove(sendId) != null
        val isBack = isWaiting && send != null && takeBack(send)
        if (isWaiting && !isBack) failWaiting(sendId)
        return isBack
    }

    suspend fun timeUp(sendId: Long) {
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

    suspend fun takeBackLeft() {
        val now = leaves.get()
        waiting.keys.reversed().filter { waiting.getValue(it) != now }.forEach { id ->
            // Out first, so that whatever fails after this the timer cannot send it.
            waiting.remove(id)
            val send = records.send(id)
            if (send == null || !takeBack(send)) failWaiting(id)
        }
    }

    private suspend fun endWait(sendId: Long) {
        val send = records.send(sendId)
        val late = send?.undoUntil?.let { parts.port.elapsedMs() - it }
        val isSameBoot = send != null && send.bootCount == parts.port.bootCount()
        if (isSameBoot && late != null && late < 0) {
            parts.timer.start(-late) { onTimer(sendId) }
            return
        }
        waiting.remove(sendId)
        if (isSameBoot && late != null && late <= LATE_LIMIT_MS) {
            hand(sendId)
        } else {
            failWaiting(sendId)
        }
    }

    /** Only while the send waits: the message is then in the box again and its row and encoded copy go. */
    suspend fun takeBack(send: SendRow): Boolean {
        // Where the notes of the draft cannot be settled, the message stays in the chat as "Not sent".
        val isSafe = drafts.canPutBack(send.chatKey)
        val given =
            records.change { dao ->
                val current = dao.send(send.id)
                if (!isSafe || current == null || current.state != SendState.UNDO_WAIT) return@change null
                dao.move(current.id, SendState.UNDO_WAIT, SendState.DRAFT)
                drafts.putBack(dao, listOf(current))
                current
            } ?: return false
        drafts.gaveBack(given.chatKey, given.body.orEmpty())
        records.send(given.id)?.let { rows.drop(it) }
        return true
    }

    // By its id, as the send may not have been read. Nothing is handed over from here.
    private suspend fun failWaiting(sendId: Long) =
        parts.timer.untilWritten(lock) { records.send(sendId)?.let { fail(it) } == true }

    /** False when it was not written. */
    private suspend fun fail(
        send: SendRow,
        code: Int? = null,
    ): Boolean =
        records.change { dao ->
            val isMoved = dao.move(send.id, SendState.UNDO_WAIT, SendState.FAILED) == 1
            // Kept as a part of its own, so that the reason can still be told.
            if (isMoved && code != null) dao.insertParts(listOf(SendPartRow(send.id, send.attempt, 0, code)))
            dao.follow(send.operationId)
        } != null

    /** Why it could not be handed over, where that is one of the reasons kept. */
    private fun whyNot(subId: Int?): Int? {
        val isGone = parts.access.isReady() && parts.port.sims()?.none { it.subId == subId } == true
        return when {
            isGone -> RESULT_SIM_GONE
            parts.sendPort.isCutOff() -> RESULT_CUT_OFF
            else -> null
        }
    }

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
                fail(send, whyNot(send.simSubId))
                PictureStart.NotSent(sendId)
            }
        }
    }
}
