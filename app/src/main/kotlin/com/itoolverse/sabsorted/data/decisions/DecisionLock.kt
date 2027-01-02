package com.itoolverse.sabsorted.data.decisions

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The latest correction of bin times for a clock that was behind: what was binned from [steppedToMs] on counts
 * from [atMs], as of change number [change]. Kept in memory, as every Undo is.
 */
class Correction(
    val steppedToMs: Long,
    val atMs: Long,
    val change: Long,
)

/**
 * Held while a decision is saved, and by removal from its last look at a decision until Android's store has
 * answered the delete of that one message. So a decision comes wholly before a delete, or after it. One for the
 * process.
 *
 * Archive marks cleared for an arrival are saved without it: removal reads none of them, and a delete that hangs
 * must not hold up sorting.
 *
 * It is the innermost lock: what holds it takes no other lock of the app. It may be taken while the alert
 * snapshot's lock is held, and before `user { }` and `derived { }`, never inside a transaction. Not to be taken
 * again by what holds it. Receiving a message does not wait for it before the alert is out.
 */
class DecisionLock {
    private val mutex = Mutex()

    /** Whether somebody holds it now. */
    val isHeld: Boolean get() = mutex.isLocked

    @Volatile
    var correction: Correction? = null
        private set

    /** Called while the lock is held. */
    fun corrected(
        steppedToMs: Long,
        atMs: Long,
        change: Long,
    ) {
        val last = correction
        correction =
            Correction(
                minOf(steppedToMs, last?.steppedToMs ?: steppedToMs),
                maxOf(atMs, last?.atMs ?: atMs),
                maxOf(change, last?.change ?: change),
            )
    }

    suspend fun <T> withLock(work: suspend () -> T): T = mutex.withLock { work() }
}
