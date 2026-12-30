package com.itoolverse.sabsorted.messaging.hand

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * What the app does with an error nothing caught: lets a message in hand be saved, notes the end and ends the
 * process. It never calls Android's handler: Android skips a crashing app when it announces a message again.
 *
 * @param clock wall time in ms.
 * @param elapsed time since boot in ms, counting sleep.
 * @param end ends the process.
 * @param bootCount how often the phone has started.
 */
@Suppress("LongParameterList") // All put in from outside, so that the end can be tried without ending anything.
class OwnEnd(
    private val inHand: InHand,
    private val record: EndRecordFile,
    private val clock: () -> Long,
    private val end: () -> Unit,
    private val appVersion: Long,
    private val elapsed: () -> Long,
    private val bootCount: () -> Int,
    private val waitMs: Long = WAIT_MS,
) : Thread.UncaughtExceptionHandler {
    private val ending = AtomicBoolean()
    private val noted = CountDownLatch(1)

    override fun uncaughtException(
        thread: Thread,
        error: Throwable,
    ) {
        if (!ending.compareAndSet(false, true)) {
            // Returning would leave a dead thread in a live app. The first is given its time, then this one ends it.
            awaitFirst()
            end()
            return
        }
        // First of all: whatever blocks below, the process still ends. If no thread can be started, go on.
        runCatching { startWatchdog() }
        try {
            // Nothing here may stop the process from ending, so each part may fail on its own.
            runCatching { inHand.awaitEmpty(waitMs) }
            runCatching {
                record.add(End(clock(), elapsed(), error.javaClass.name, Step.of(error), appVersion, bootCount()))
            }
        } finally {
            noted.countDown()
            end()
        }
    }

    private fun startWatchdog() {
        thread(isDaemon = true, name = WATCHDOG) {
            waitOut(waitMs + WATCHDOG_EXTRA_MS) { left ->
                TimeUnit.NANOSECONDS.sleep(left)
                false
            }
            end()
        }
    }

    private fun awaitFirst() {
        waitOut(waitMs + SECOND_EXTRA_MS) { left -> noted.await(left, TimeUnit.NANOSECONDS) }
    }

    /** Waits [limitMs], or until [wait] says it is done. An interrupt does not cut it short. */
    private fun waitOut(
        limitMs: Long,
        wait: (leftNanos: Long) -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limitMs)
        var done = false
        while (!done && deadline - System.nanoTime() > 0) {
            done = runCatching { wait(deadline - System.nanoTime()) }.getOrDefault(false)
        }
    }

    companion object {
        const val WAIT_MS = 2_000L
        internal const val WATCHDOG = "own-end-watchdog"
        private const val SECOND_EXTRA_MS = 500L
        private const val WATCHDOG_EXTRA_MS = 1_000L
    }
}
