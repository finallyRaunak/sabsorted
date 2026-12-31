// The made-up time: it moves only when waited for.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertClock

/** More waits than this in one go and the worker is taken never to come to rest. */
private const val MOST_PAUSES = 20_000

class NeverAtRest : Error("the worker does not come to rest")

class FakeAlertClock : AlertClock {
    @Volatile private var time = 1_000L

    var onPause: () -> Unit = {}

    @Volatile private var isWoken = false

    /** Waits since the last [rested]. */
    private var pauses = 0

    override fun now() = time

    override fun pause(ms: Long) {
        if (++pauses > MOST_PAUSES) throw NeverAtRest()
        // A wake ends this pause, or the next one if none is under way, at once.
        if (!isWoken) time += ms
        isWoken = false
        onPause()
    }

    /** Time that goes by inside a slow call. */
    fun advance(ms: Long) {
        time += ms
    }

    override fun wake() {
        isWoken = true
    }

    fun rested() {
        pauses = 0
    }
}
