package com.itoolverse.sabsorted.messaging.mms

import kotlin.coroutines.cancellation.CancellationException

/**
 * What one piece of work throws stops no other: it is tried again with the next run. An Error is let through.
 */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // It may quote a message.
internal suspend fun alone(work: suspend () -> Unit) {
    try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Dropped.
    }
}
