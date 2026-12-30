package com.itoolverse.sabsorted.messaging.hand

import java.util.Collections
import java.util.WeakHashMap

/**
 * Names the work that was running when something failed. The name stays with the error, not with a thread: by the
 * time the handler for uncaught errors runs, the work has been left, and a coroutine changes threads.
 */
object Step {
    /** Receiving is never left out, whatever ended the process. */
    const val RECEIVING = "receiving"

    private const val CAUSES_READ = 16
    private val failed: MutableMap<Throwable, String> = Collections.synchronizedMap(WeakHashMap())

    /** [name] is a fixed word from the code, never anything about a message. Inline, so that [work] may suspend. */
    inline fun <T> running(
        name: String,
        work: () -> T,
    ): T = runCatching(work).onFailure { failedIn(name, it) }.getOrThrow()

    @PublishedApi
    internal fun failedIn(
        name: String,
        error: Throwable,
    ) {
        failed.putIfAbsent(error, name)
    }

    /** The innermost step [error] came out of, also when it was wrapped on the way. Empty outside every step. */
    fun of(error: Throwable): String =
        generateSequence(error) { it.cause }
            .take(CAUSES_READ)
            .mapNotNull { failed[it] }
            .lastOrNull()
            .orEmpty()
}
