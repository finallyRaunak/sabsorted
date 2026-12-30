package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.receive.AlertFloor

/** The floor in memory, lowered as the file is: a missing one starts at the window. */
class FakeAlertFloor(
    private val clock: () -> Long,
) : AlertFloor {
    var value: Long? = null

    override fun lowerTo(ms: Long) {
        value = minOf(ms, value ?: (clock() - DAY_MS))
    }

    override fun startAt(ms: Long) {
        if (value == null) value = ms
    }

    override fun now() = value

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1_000L
    }
}
