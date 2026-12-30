package com.itoolverse.sabsorted.messaging.receive

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val LIMIT_MS = 1_000L

/**
 * Runs a check on another thread and waits for it for a limited time. A check that does not come back keeps its
 * own thread, and the next one gets another.
 */
class BoundedCheck(
    private val limitMs: Long = LIMIT_MS,
) {
    /** Null when the check threw or was not back in time. */
    fun <T : Any> run(check: () -> T): T? {
        // An interrupt left on this thread would end the wait before it began.
        val interrupted = Thread.interrupted()
        val answer =
            runCatching {
                val running = threads.submit(Callable(check))
                runCatching { running.get(limitMs, TimeUnit.MILLISECONDS) }
                    .onFailure { running.cancel(true) }
                    .getOrThrow()
            }
        if (interrupted || answer.exceptionOrNull() is InterruptedException) Thread.currentThread().interrupt()
        return answer.getOrNull()
    }

    private companion object {
        val threads =
            Executors.newCachedThreadPool { work ->
                Thread(work, "quick-check").apply { isDaemon = true }
            }
    }
}
