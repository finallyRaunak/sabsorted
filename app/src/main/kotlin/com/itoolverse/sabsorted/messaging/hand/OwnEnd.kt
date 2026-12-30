package com.itoolverse.sabsorted.messaging.hand

import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the app does with an error nothing caught: lets a message in hand be saved, notes the end and ends the
 * process. It never calls Android's handler: Android skips a crashing app when it announces a message again.
 *
 * @param clock wall time in ms.
 * @param elapsed time since boot in ms, counting sleep.
 * @param end ends the process.
 */
@Suppress("LongParameterList") // All put in from outside, so that the end can be tried without ending anything.
class OwnEnd(
    private val inHand: InHand,
    private val record: EndRecordFile,
    private val clock: () -> Long,
    private val end: () -> Unit,
    private val appVersion: Long,
    private val elapsed: () -> Long,
    private val waitMs: Long = WAIT_MS,
) : Thread.UncaughtExceptionHandler {
    private val ending = AtomicBoolean()

    override fun uncaughtException(
        thread: Thread,
        error: Throwable,
    ) {
        if (!ending.compareAndSet(false, true)) return
        try {
            // Nothing here may stop the process from ending, so each part may fail on its own.
            runCatching { inHand.awaitEmpty(waitMs) }
            runCatching {
                record.add(End(clock(), elapsed(), error.javaClass.name, Step.of(error), appVersion))
            }
        } finally {
            end()
        }
    }

    companion object {
        const val WAIT_MS = 2_000L
    }
}
