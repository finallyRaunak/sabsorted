package com.itoolverse.sabsorted.data.decisions

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Held while a decision is saved, and by removal from its last look at a decision until Android's store has
 * answered the delete of that one message. So a decision comes wholly before a delete, or after it. One for the
 * process.
 *
 * It is the innermost lock: what holds it takes no other lock of the app. It may be taken while the alert
 * snapshot's lock is held, and before `user { }` and `derived { }`, never inside a transaction. Not to be taken
 * again by what holds it. Receiving a message does not wait for it before the alert is out.
 */
class DecisionLock {
    private val mutex = Mutex()

    /** Whether somebody holds it now. */
    val isHeld: Boolean get() = mutex.isLocked

    suspend fun <T> withLock(work: suspend () -> T): T = mutex.withLock { work() }
}
