package com.itoolverse.sabsorted.messaging.send

import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicLong

/** A start is below this, which leaves as much again to count up in. */
private const val HIGHEST_START = Long.MAX_VALUE / 2

/**
 * The numbers that say which state of a draft a box has read. Each process counts from a start of its own picked
 * at random, so that a number restored from before is told from one of now. The [refiled] ones are read and
 * changed under the send lock alone.
 */
internal class BoxNumbers {
    private val start = ThreadLocalRandom.current().nextLong(1, HIGHEST_START)
    private val last = AtomicLong(start)

    // When a file of the draft of a chat was last added or taken away.
    private val refiled = HashMap<String, Long>()

    fun next(): Long = last.incrementAndGet()

    /** Whether [seen] was not given out by this process. 0 is a box that has read nothing. */
    fun isForeign(seen: Long) = seen != 0L && seen !in (start + 1)..last.get()

    fun refiled(chatKey: String) {
        refiled[chatKey] = next()
    }

    fun isRefiledSince(
        chatKey: String,
        seen: Long,
    ) = (refiled[chatKey] ?: 0) > seen
}
