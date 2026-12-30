package com.itoolverse.sabsorted.messaging.receive

/**
 * Gives each message its time of arrival: now, or the next millisecond not given yet, so that two messages with
 * the same words can always be told apart, also when the clock has gone back.
 */
class ArrivalClock(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val given = HashSet<Long>()

    @Synchronized
    fun next(): Long {
        var time = clock()
        while (!given.add(time)) time++
        return time
    }

    companion object {
        /** The one for every message of this process. */
        val process = ArrivalClock()
    }
}
