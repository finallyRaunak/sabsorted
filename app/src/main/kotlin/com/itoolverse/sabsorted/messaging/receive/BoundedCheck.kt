package com.itoolverse.sabsorted.messaging.receive

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val LIMIT_MS = 1_000L
private const val MOST_HANGING = 4

private const val RUNNING = 0
private const val GIVEN_UP = 1
private const val DONE = 2

/**
 * Runs a check on another thread and waits for it for a limited time. A check that does not come back keeps its
 * own thread, and the next one gets another. While [MOST_HANGING] are still out, none is started, so that the
 * messages of a burst do not wait one after another.
 */
class BoundedCheck(
    private val limitMs: Long = LIMIT_MS,
    private val hanging: AtomicInteger = stillOut,
) {
    /** Null when the check threw, was not back in time or was not started. */
    fun <T : Any> run(check: () -> T): T? {
        if (hanging.get() >= MOST_HANGING) return null
        // An interrupt left on this thread would end the wait before it began.
        val interrupted = Thread.interrupted()
        val answer = runCatching { await(check) }
        if (interrupted || answer.exceptionOrNull() is InterruptedException) Thread.currentThread().interrupt()
        return answer.getOrNull()
    }

    private fun <T : Any> await(check: () -> T): T {
        val state = AtomicInteger(RUNNING)
        // Never cancelled: one that had not started would then never be counted back.
        val running =
            threads.submit(
                Callable {
                    try {
                        check()
                    } finally {
                        if (state.getAndSet(DONE) == GIVEN_UP) hanging.decrementAndGet()
                    }
                },
            )
        return runCatching { running.get(limitMs, TimeUnit.MILLISECONDS) }
            .onFailure { if (state.compareAndSet(RUNNING, GIVEN_UP)) hanging.incrementAndGet() }
            .getOrThrow()
    }

    private companion object {
        /** One for the process: each delivery makes its own instance. */
        val stillOut = AtomicInteger()

        val threads =
            Executors.newCachedThreadPool { work ->
                Thread(work, "quick-check").apply { isDaemon = true }
            }
    }
}
