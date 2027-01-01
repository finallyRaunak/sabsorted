package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val STEP = "sending"

/** The send lock, which comes before every other lock, as the work of sending takes it. */
internal class SendLock(
    private val lock: Mutex,
    private val io: CoroutineDispatcher,
) {
    // A screen that is left must not stop the work half done; only the wait for the lock can be given up.
    suspend fun <T> locked(work: suspend () -> T): T =
        withContext(io) { Step.running(STEP) { lock.withLock { withContext(NonCancellable) { work() } } } }
}
