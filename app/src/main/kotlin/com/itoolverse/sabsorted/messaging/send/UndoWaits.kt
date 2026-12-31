package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.user.SendRow
import java.util.concurrent.atomic.AtomicLong

private const val LATE_LIMIT_MS = 30_000L

/** The undo time while the settings have never been read: the shortest there is to choose. */
private const val UNREAD_UNDO_MS = 3_000L

/** When "Not sent" is tried again after user.db took no write. After the last, it is left to the next start. */
private const val FIRST_AGAIN_MS = 2_000L
private const val TRIES = 5
private val AGAIN_MS = List(TRIES) { FIRST_AGAIN_MS shl it }

/** The sends of this process whose undo time runs: each is undone, given back or handed over. */
@Suppress("LongParameterList", "TooManyFunctions") // Each is one thing from outside, or one act.
internal class UndoWaits(
    private val records: SendRecords,
    private val undoing: Undo,
    private val batch: Batch,
    private val port: SmsPort,
    private val timer: UndoTimer,
    private val choices: suspend () -> SendChoices,
    private val lock: SendLock,
) {
    /**
     * The operations whose undo time is counted here, oldest first. Only these can be undone
     * or handed over by the timer. Read and changed under [lock] alone, and no database is asked before one is
     * taken out.
     */
    private val waiting = LinkedHashMap<Long, Wait>()

    /** How often the app went off screen. */
    private val left = AtomicLong()
    private var lastUndoMs: Long? = null

    /** The sends of one operation in [waiting], with [leaves] as its tap saw it. */
    private class Wait(
        val sendIds: List<Long>,
        val leaves: Long,
    )

    val operations: Set<Long> get() = waiting.keys

    /** How often the app has gone off screen, as a tap sees it. */
    fun leaves() = left.get()

    // Settings that cannot be read must not take the undo time away.
    suspend fun undoMs(): Long {
        val read = orNull { choices() }?.undoMs
        if (read != null) lastUndoMs = read
        return read ?: lastUndoMs ?: UNREAD_UNDO_MS
    }

    suspend fun start(
        sends: List<SendRow>,
        undoMs: Long,
        tapLeaves: Long,
    ): SendStart {
        val operation = sends.first().operationId
        val until = port.elapsedMs() + undoMs
        val isSaved = records.change { it.setUndo(operation, until, port.bootCount()) } != null
        // Left since the tap: there is nobody to see the wait, or to undo.
        if (!isSaved || left.get() != tapLeaves) return batch.giveBackOrFail(sends)
        waiting[operation] = Wait(sends.map { it.id }, tapLeaves)
        val first = sends.first().id
        timer.start(undoMs) { timeUp(first) }
        return SendStart.Waiting(sends.map { it.id }, undoMs)
    }

    /** True when the text is back in the box. */
    suspend fun undo(sendId: Long): Boolean =
        lock.locked {
            val operation = waitingWith(sendId)
            operation != null && takeBack(operation)
        }

    /** The whole app went off screen: nothing that still waits is sent. */
    suspend fun leftTheApp() {
        left.incrementAndGet()
        lock.locked { takeBackLeft() }
    }

    suspend fun timeUp(sendId: Long): Unit =
        lock.locked {
            val operation = waitingWith(sendId)
            when {
                operation == null -> {}

                // Left while the timer waited for the lock: what waited then is given back, not sent.
                waiting.getValue(operation).leaves != left.get() -> {
                    takeBackLeft()
                }

                else -> {
                    endWait(operation, sendId)
                }
            }
        }

    private fun waitingWith(sendId: Long) = waiting.entries.firstOrNull { sendId in it.value.sendIds }?.key

    private suspend fun takeBack(operation: Long): Boolean {
        // First, so that whatever fails after this the timer cannot send it.
        waiting.remove(operation)
        val isBack = undoing.giveBack(operation)
        if (!isBack) failWaiting(operation)
        return isBack
    }

    // Newest first, so that the oldest text ends at the top of the box.
    private suspend fun takeBackLeft() {
        val now = left.get()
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
        if (sends == null) failWaiting(operation) else batch.handAll(sends)
    }

    // Under [lock]. Nothing is handed over from here.
    private suspend fun failWaiting(operation: Long) = timer.untilWritten(lock) { records.failWaiting(operation) }
}

/**
 * [write] now, under [lock]; where it was not written, again by the timer after each of [again], and then it is
 * left to the next start. For marking a send as not sent: else the chat says "Sending" until that start.
 */
internal suspend fun UndoTimer.untilWritten(
    lock: SendLock,
    again: List<Long> = AGAIN_MS,
    write: suspend () -> Boolean,
) {
    if (write()) return
    val delayMs = again.firstOrNull() ?: return
    start(delayMs) { lock.locked { untilWritten(lock, again.drop(1), write) } }
}
