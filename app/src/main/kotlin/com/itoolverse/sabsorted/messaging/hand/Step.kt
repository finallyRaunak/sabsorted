package com.itoolverse.sabsorted.messaging.hand

import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Names the work that was running when something failed. The name stays with the error, not with a thread: by the
 * time the handler for uncaught errors runs, the work has been left, and a coroutine changes threads.
 */
object Step {
    /** Receiving is never left out, whatever ended the process. */
    const val RECEIVING = "receiving"

    private const val CAUSES_READ = 16

    private class Mark(
        val name: String,
        val at: Long,
    )

    private val order = AtomicLong()
    private val failed = WeakHashMap<Throwable, Mark>()

    /** [name] is a fixed word from the code, never anything about a message. Inline, so that [work] may suspend. */
    inline fun <T> running(
        name: String,
        work: () -> T,
    ): T {
        val since = next()
        return runCatching(work).onFailure { failedIn(name, it, since) }.getOrThrow()
    }

    @PublishedApi
    internal fun next(): Long = order.incrementAndGet()

    // A mark made since this step began is from a step inside it, which wins. An older one is from an earlier
    // throw of the same object. Noting must never put another error in the place of the one on its way out.
    @PublishedApi
    internal fun failedIn(
        name: String,
        error: Throwable,
        since: Long,
    ) {
        runCatching {
            synchronized(failed) {
                val known = failed[error]
                if (known == null || known.at < since) failed[error] = Mark(name, next())
            }
        }
    }

    /** The innermost step [error] came out of, also when it was wrapped on the way. Empty outside every step. */
    fun of(error: Throwable): String =
        generateSequence(error) { it.cause }
            .take(CAUSES_READ)
            .mapNotNull { cause -> runCatching { synchronized(failed) { failed[cause]?.name } }.getOrNull() }
            .lastOrNull()
            .orEmpty()
}
