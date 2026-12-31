package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.receive.AlertFloor

/** The floor in memory, lowered as the file is: a missing one starts at the window. */
class FakeAlertFloor(
    private val clock: () -> Long,
) : AlertFloor {
    var value: Long? = null

    // As the file beside the real floor: there has been one, also once [value] is set back to null.
    private var wasWritten = false

    override fun lowerTo(ms: Long) {
        val known = value
        value =
            if (known == null && !wasWritten) {
                Math.floorDiv(ms, SECOND_MS) * SECOND_MS
            } else {
                minOf(ms, known ?: (clock() - DAY_MS))
            }
        wasWritten = true
    }

    override fun startAt(ms: Long) {
        if (value == null) value = ms
        wasWritten = true
    }

    override fun now() = value

    private val unchecked = mutableSetOf<Long>()

    override fun noteUnchecked(arrivedAtMs: Long) {
        unchecked.add(arrivedAtMs)
    }

    override fun isUnchecked(arrivedAtMs: Long) = arrivedAtMs in unchecked

    private companion object {
        const val SECOND_MS = 1_000L
        const val DAY_MS = 24 * 60 * 60 * SECOND_MS
    }
}
